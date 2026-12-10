package mo.dev.ctrus.theme

import androidx.compose.ui.graphics.Color
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

private const val PREFS_NAME = "mo.dev.ctrus.theme"
private const val KEY_THEME_COLOR_NAME = "CtrusThemeColorName"

/**
 * Equivalent of ThemeManager on iOS (Ctrus/Utils/ThemeManager.swift): holds the
 * selected theme color, persisted like the iOS @AppStorage-backed property.
 */
class ThemeManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var selectedColorOption by mutableStateOf(loadSavedOption())
        private set

    fun select(option: ThemeColorOption) {
        selectedColorOption = option
        prefs.edit().putString(KEY_THEME_COLOR_NAME, option.name).apply()
        // The widget shows the Ctrus in the theme colour (iOS 48ba661).
        mo.dev.ctrus.widget.CtrusWidgetProvider.updateAll(appContext)
    }

    private fun loadSavedOption(): ThemeColorOption {
        val savedName = prefs.getString(KEY_THEME_COLOR_NAME, null) ?: return DefaultThemeColorOption
        return ThemeColorOption.entries.firstOrNull { it.name == savedName } ?: DefaultThemeColorOption
    }

    companion object {
        @Volatile private var instance: ThemeManager? = null

        fun getInstance(context: Context): ThemeManager =
            instance ?: synchronized(this) {
                instance ?: ThemeManager(context).also { instance = it }
            }
    }
}

val LocalThemeManager = staticCompositionLocalOf<ThemeManager> {
    error("No ThemeManager provided — wrap content in CtrusTheme")
}

// iOS never forces a color scheme (SwiftUI's default Form/List already follows the
// system's light/dark setting) — Settings, Manage Profiles, the profile form and Insights
// do the same here. Home and Intro are the only screens that stay fixed regardless of
// system mode, matching iOS's fixedLightPrimaryText/fixedLightSecondaryText (see Color.kt).
@Composable
fun CtrusTheme(themeManager: ThemeManager, content: @Composable () -> Unit) {
    val themeColor = themeManager.selectedColorOption.color
    val colorScheme = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = themeColor,
            secondary = themeColor,
            tertiary = themeColor,
            background = CtrusSystemColors.backgroundDark,
            surface = CtrusSystemColors.backgroundDark,
            surfaceVariant = CtrusSystemColors.surfaceVariantDark,
            onBackground = CtrusSystemColors.onBackgroundDark,
            onSurface = CtrusSystemColors.onBackgroundDark,
            onSurfaceVariant = CtrusSystemColors.onSurfaceVariantDark,
            // Neutral greys for every container role (see CtrusSystemColors.elevated*).
            surfaceTint = Color.Transparent,
            surfaceBright = CtrusSystemColors.elevatedDark,
            surfaceDim = CtrusSystemColors.backgroundDark,
            surfaceContainerLowest = CtrusSystemColors.backgroundDark,
            surfaceContainerLow = CtrusSystemColors.backgroundDark,
            surfaceContainer = CtrusSystemColors.elevatedDark,
            surfaceContainerHigh = CtrusSystemColors.elevatedDark,
            surfaceContainerHighest = CtrusSystemColors.fillDark,
            primaryContainer = CtrusSystemColors.fillDark,
            onPrimaryContainer = CtrusSystemColors.onBackgroundDark,
            secondaryContainer = CtrusSystemColors.fillDark,
            onSecondaryContainer = CtrusSystemColors.onBackgroundDark,
            tertiaryContainer = CtrusSystemColors.fillDark,
            onTertiaryContainer = CtrusSystemColors.onBackgroundDark,
            outline = CtrusSystemColors.outlineDark,
            outlineVariant = CtrusSystemColors.outlineVariantDark,
        )
    } else {
        lightColorScheme(
            primary = themeColor,
            secondary = themeColor,
            tertiary = themeColor,
            background = CtrusSystemColors.backgroundLight,
            surface = CtrusSystemColors.backgroundLight,
            surfaceVariant = CtrusSystemColors.surfaceVariantLight,
            onBackground = CtrusSystemColors.onBackgroundLight,
            onSurface = CtrusSystemColors.onBackgroundLight,
            onSurfaceVariant = CtrusSystemColors.onSurfaceVariantLight,
            // Neutral greys for every container role (see CtrusSystemColors.elevated*).
            surfaceTint = Color.Transparent,
            surfaceBright = CtrusSystemColors.elevatedLight,
            surfaceDim = CtrusSystemColors.backgroundLight,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = CtrusSystemColors.backgroundLight,
            surfaceContainer = CtrusSystemColors.elevatedLight,
            surfaceContainerHigh = CtrusSystemColors.elevatedLight,
            surfaceContainerHighest = CtrusSystemColors.fillLight,
            primaryContainer = CtrusSystemColors.fillLight,
            onPrimaryContainer = CtrusSystemColors.onBackgroundLight,
            secondaryContainer = CtrusSystemColors.fillLight,
            onSecondaryContainer = CtrusSystemColors.onBackgroundLight,
            tertiaryContainer = CtrusSystemColors.fillLight,
            onTertiaryContainer = CtrusSystemColors.onBackgroundLight,
            outline = CtrusSystemColors.outlineLight,
            outlineVariant = CtrusSystemColors.outlineVariantLight,
        )
    }

    CompositionLocalProvider(LocalThemeManager provides themeManager) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CtrusTypography,
            content = content
        )
    }
}
