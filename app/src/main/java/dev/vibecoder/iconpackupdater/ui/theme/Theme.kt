package dev.vibecoder.iconpackupdater.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val FallbackLightColors = lightColorScheme(
    primary = Color(0xFF355CA8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E2FF),
    onPrimaryContainer = Color(0xFF001945),
    secondary = Color(0xFF1F6A5C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFA9F1DF),
    onSecondaryContainer = Color(0xFF00201A),
    tertiary = Color(0xFF6B538C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEDDCFF),
    onTertiaryContainer = Color(0xFF250E44),
)

private val FallbackDarkColors = darkColorScheme(
    primary = Color(0xFFB0C6FF),
    onPrimary = Color(0xFF002D6F),
    primaryContainer = Color(0xFF17448F),
    onPrimaryContainer = Color(0xFFD9E2FF),
    secondary = Color(0xFF8DD5C3),
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF005145),
    onSecondaryContainer = Color(0xFFA9F1DF),
    tertiary = Color(0xFFD6BBFC),
    onTertiary = Color(0xFF3B255B),
    tertiaryContainer = Color(0xFF523C73),
    onTertiaryContainer = Color(0xFFEDDCFF),
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UpdaterTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> FallbackDarkColors
        else -> FallbackLightColors
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        content = content,
    )
}
