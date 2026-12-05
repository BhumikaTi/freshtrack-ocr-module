package com.freshtrack.ocr

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowCompat
import com.freshtrack.ocr.ui.Barcodescanactivity
import com.freshtrack.ocr.ui.CameraScanActivity

object AppTheme {
    private const val PREFS = "freshtrack_appearance"
    private const val DARK = "dark_theme"

    fun isDarkSelected(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DARK, false)

    fun isDark(context: Context): Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    fun setDark(context: Context, dark: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DARK, dark).apply()
        applySavedTheme(context)
    }

    fun applySavedTheme(context: Context) {
        val mode = if (isDarkSelected(context)) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(UiModeManager::class.java).setApplicationNightMode(mode)
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    @Suppress("DEPRECATION")
    fun applySystemBars(activity: Activity) {
        // Camera previews remain dark in either theme.
        val cameraPreview = activity is CameraScanActivity || activity is Barcodescanactivity
        if (cameraPreview) {
            activity.window.statusBarColor = Color.BLACK
            activity.window.navigationBarColor = Color.BLACK
        }
        val light = !isDark(activity) && !cameraPreview
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
}
