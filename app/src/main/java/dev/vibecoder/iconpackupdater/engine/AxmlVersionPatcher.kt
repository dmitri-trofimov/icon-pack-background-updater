package dev.vibecoder.iconpackupdater.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Patches `android:versionCode` (resource ID 0x0101021b) in-place inside a compiled
 * Android binary XML (`AndroidManifest.xml`) buffer without changing chunk sizes or offsets.
 */
object AxmlVersionPatcher {

    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102

    private const val ATTR_VERSION_CODE_RES_ID = 0x0101021b
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11

    fun patchVersionCode(manifestBytes: ByteArray, newVersionCode: Int): ByteArray {
        require(newVersionCode > 0) { "versionCode must be positive, got $newVersionCode" }
        val result = manifestBytes.copyOf()
        val buf = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN)

        val rootType = buf.getShort(0).toInt() and 0xFFFF
        val rootHeaderSize = buf.getShort(2).toInt() and 0xFFFF
        val rootChunkSize = buf.getInt(4)
        require(rootType == RES_XML_TYPE && rootChunkSize <= result.size) {
            "Invalid AXML root chunk: type=0x${rootType.toString(16)}, size=$rootChunkSize"
        }

        var versionCodeStringIndex = -1
        var offset = rootHeaderSize

        while (offset + 8 <= rootChunkSize) {
            val chunkType = buf.getShort(offset).toInt() and 0xFFFF
            val headerSize = buf.getShort(offset + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize < 8 || offset + chunkSize > rootChunkSize) {
                break
            }

            when (chunkType) {
                RES_XML_RESOURCE_MAP_TYPE -> {
                    val count = (chunkSize - headerSize) / 4
                    for (i in 0 until count) {
                        val resId = buf.getInt(offset + headerSize + i * 4)
                        if (resId == ATTR_VERSION_CODE_RES_ID) {
                            versionCodeStringIndex = i
                            break
                        }
                    }
                }

                RES_XML_START_ELEMENT_TYPE -> {
                    if (versionCodeStringIndex >= 0) {
                        val attrExtOffset = offset + headerSize
                        // ResXMLTree_attrExt: ns(4), name(4), attributeStart(2), attributeSize(2), attributeCount(2), ...
                        val attrStart = buf.getShort(attrExtOffset + 8).toInt() and 0xFFFF
                        val attrSize = buf.getShort(attrExtOffset + 10).toInt() and 0xFFFF
                        val attrCount = buf.getShort(attrExtOffset + 12).toInt() and 0xFFFF

                        val firstAttrOffset = attrExtOffset + attrStart
                        for (i in 0 until attrCount) {
                            val attrOffset = firstAttrOffset + i * attrSize
                            val attrNameIdx = buf.getInt(attrOffset + 4)
                            if (attrNameIdx == versionCodeStringIndex) {
                                // Res_value starts at +12: size(2), res0(1), dataType(1), data(4)
                                val dataType = buf.get(attrOffset + 15).toInt() and 0xFF
                                require(dataType == TYPE_INT_DEC || dataType == TYPE_INT_HEX) {
                                    "Unexpected android:versionCode dataType=0x${dataType.toString(16)}"
                                }
                                buf.putInt(attrOffset + 16, newVersionCode)
                                return result
                            }
                        }
                    }
                }
            }

            offset += chunkSize
        }

        error("Could not find android:versionCode attribute in binary AndroidManifest.xml")
    }

    fun readVersionCode(manifestBytes: ByteArray): Int {
        val buf = ByteBuffer.wrap(manifestBytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootHeaderSize = buf.getShort(2).toInt() and 0xFFFF
        val rootChunkSize = buf.getInt(4)
        var versionCodeStringIndex = -1
        var offset = rootHeaderSize

        while (offset + 8 <= rootChunkSize) {
            val chunkType = buf.getShort(offset).toInt() and 0xFFFF
            val headerSize = buf.getShort(offset + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize < 8 || offset + chunkSize > rootChunkSize) break

            when (chunkType) {
                RES_XML_RESOURCE_MAP_TYPE -> {
                    val count = (chunkSize - headerSize) / 4
                    for (i in 0 until count) {
                        if (buf.getInt(offset + headerSize + i * 4) == ATTR_VERSION_CODE_RES_ID) {
                            versionCodeStringIndex = i
                            break
                        }
                    }
                }
                RES_XML_START_ELEMENT_TYPE -> {
                    if (versionCodeStringIndex >= 0) {
                        val attrExtOffset = offset + headerSize
                        val attrStart = buf.getShort(attrExtOffset + 8).toInt() and 0xFFFF
                        val attrSize = buf.getShort(attrExtOffset + 10).toInt() and 0xFFFF
                        val attrCount = buf.getShort(attrExtOffset + 12).toInt() and 0xFFFF
                        val firstAttrOffset = attrExtOffset + attrStart
                        for (i in 0 until attrCount) {
                            val attrOffset = firstAttrOffset + i * attrSize
                            if (buf.getInt(attrOffset + 4) == versionCodeStringIndex) {
                                return buf.getInt(attrOffset + 16)
                            }
                        }
                    }
                }
            }
            offset += chunkSize
        }
        error("Could not read android:versionCode from binary AndroidManifest.xml")
    }
}
