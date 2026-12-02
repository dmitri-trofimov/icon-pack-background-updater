import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.util.Base64

plugins {
    alias(libs.plugins.android.application)
}

abstract class GeneratePackSlotsTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val blankPngBytes = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
        )
        val root = outputDir.get().asFile
        val nodpiDir = File(root, "drawable-nodpi").apply { mkdirs() }
        val xxhdpiDir = File(root, "drawable-xxhdpi").apply { mkdirs() }
        val xxxhdpiDir = File(root, "drawable-xxxhdpi").apply { mkdirs() }

        for (i in 0 until 1500) {
            val file = File(nodpiDir, "ic_%04d.png".format(i))
            if (!file.exists()) {
                file.writeBytes(blankPngBytes)
            }
        }
        File(xxhdpiDir, "ic_launcher.png").apply { if (!exists()) writeBytes(blankPngBytes) }
        File(xxxhdpiDir, "ic_launcher.png").apply { if (!exists()) writeBytes(blankPngBytes) }
    }
}

android {
    namespace = "dev.vibecoder.iconpackupdater.pack"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.vibecoder.iconpackupdater.pack"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        debug {
            // Keep exact un-shortened resource paths (res/drawable-nodpi-v4/ic_XXXX.png, res/raw/appfilter.xml)
            // without running optimizeReleaseResources, while keeping the generated pack non-debuggable.
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants { variant ->
        val taskProvider = tasks.register<GeneratePackSlotsTask>(
            "generate${variant.name.replaceFirstChar { it.uppercase() }}PackSlots",
        )
        variant.sources.res?.addGeneratedSourceDirectory(
            taskProvider,
            GeneratePackSlotsTask::outputDir,
        )
    }
}
