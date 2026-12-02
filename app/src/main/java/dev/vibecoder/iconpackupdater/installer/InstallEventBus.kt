package dev.vibecoder.iconpackupdater.installer

import android.content.Intent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface BuildProgress {
    data object Idle : BuildProgress

    data class Scanning(val message: String = "Scanning installed apps…") : BuildProgress

    data class RenderingIcons(
        val completed: Int,
        val total: Int,
        val cachedCount: Int,
    ) : BuildProgress {
        val fraction: Float
            get() = if (total > 0) completed.toFloat() / total.toFloat() else 0f
    }

    data class Packaging(val message: String = "Assembling & signing APK…") : BuildProgress

    data class Installing(val silentExpected: Boolean) : BuildProgress
}

sealed interface InstallUiEvent {
    data class UserConfirmationRequired(val confirmIntent: Intent) : InstallUiEvent
    data class Completed(val versionCode: Int, val silent: Boolean, val iconCount: Int) : InstallUiEvent
    data class Failed(val message: String) : InstallUiEvent
}

object InstallEventBus {
    private val _progress = MutableStateFlow<BuildProgress>(BuildProgress.Idle)
    val progress: StateFlow<BuildProgress> = _progress.asStateFlow()

    private val _events = MutableSharedFlow<InstallUiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<InstallUiEvent> = _events.asSharedFlow()

    @Volatile
    var isUiForeground: Boolean = false

    fun updateProgress(state: BuildProgress) {
        _progress.value = state
    }

    fun emitEvent(event: InstallUiEvent) {
        _events.tryEmit(event)
    }
}
