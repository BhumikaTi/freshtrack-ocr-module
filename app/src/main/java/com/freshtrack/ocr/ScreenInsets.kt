package com.freshtrack.ocr

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach

/** One owner for safe-area and keyboard spacing on every app screen. */
object ScreenInsets {
    private data class Padding(val left: Int, val top: Int, val right: Int, val bottom: Int)

    @Suppress("DEPRECATION")
    fun prepare(activity: Activity) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val mode = activity.window.attributes.softInputMode
        activity.window.setSoftInputMode(
            (mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()) or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
    }

    fun apply(activity: Activity) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val root = content.getChildAt(0) ?: return
        applyToView(root)
        root.findViewById<View>(R.id.btnScreenBack)?.setOnClickListener { activity.finish() }
    }

    fun applyToView(root: View) {
        // Keep the original design padding; never add another inset on resume or rotation.
        if (root.getTag(R.id.screen_initial_padding) != null) return
        val padding = Padding(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
        root.setTag(R.id.screen_initial_padding, padding)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(
                padding.left + safe.left,
                padding.top + safe.top,
                padding.right + safe.right,
                padding.bottom + safe.bottom
            )
            insets
        }
        root.doOnAttach { ViewCompat.requestApplyInsets(it) }
    }
}
