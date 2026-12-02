package dev.vibecoder.iconpackupdater.data

import android.content.Context
import android.os.Process
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight structured logger writing to both Android Logcat (`IPBU` tag)
 * and a rolling app-external file (`/sdcard/Android/data/<pkg>/files/debug.log`)
 * so full background history can be pulled via ADB without root or an in-app UI.
 */
object AppLogger {

    private const val LOGCAT_TAG = "IPBU"
    private const val MAX_LOG_BYTES = 512L * 1024L // 512 KB active + 512 KB previous

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        if (logFile != null) return
        synchronized(lock) {
            if (logFile != null) return
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            dir.mkdirs()
            logFile = File(dir, "debug.log")
        }
    }

    fun i(component: String, message: String) {
        Log.i(LOGCAT_TAG, "[$component] $message")
        append("I", component, message, null)
    }

    fun w(component: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.w(LOGCAT_TAG, "[$component] $message", throwable)
        } else {
            Log.w(LOGCAT_TAG, "[$component] $message")
        }
        append("W", component, message, throwable)
    }

    fun e(component: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.e(LOGCAT_TAG, "[$component] $message", throwable)
        } else {
            Log.e(LOGCAT_TAG, "[$component] $message")
        }
        append("E", component, message, throwable)
    }

    private fun append(level: String, component: String, message: String, throwable: Throwable?) {
        val file = logFile ?: return
        val timestamp = synchronized(lock) { timeFormat.format(Date()) }
        val pid = Process.myPid()
        val tid = Process.myTid()

        val line = buildString {
            append(timestamp)
            append(' ')
            append(pid).append('/').append(tid)
            append(' ')
            append(level)
            append(" [").append(component).append("] ")
            append(message)
            append('\n')
            if (throwable != null) {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                append(sw.toString())
                if (!endsWith('\n')) append('\n')
            }
        }

        synchronized(lock) {
            runCatching {
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val prev = File(file.parentFile, "debug.prev.log")
                    if (prev.exists()) prev.delete()
                    file.renameTo(prev)
                }
                FileOutputStream(file, true).use { fos ->
                    fos.write(line.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }
}
