package com.freshtrack.ocr

import android.content.res.Configuration
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class ScreenInsetsTest {
    private val layouts = listOf(
        R.layout.activity_welcome, R.layout.activity_login, R.layout.activity_signup,
        R.layout.activity_reset_password, R.layout.activity_main, R.layout.activity_profile,
        R.layout.activity_product_list, R.layout.activity_shopping_list, R.layout.activity_add_product,
        R.layout.activity_add_options, R.layout.activity_manual_entry, R.layout.activity_product_details,
        R.layout.activity_product_result, R.layout.activity_result, R.layout.activity_chat,
        R.layout.activity_household, R.layout.activity_diet_profile, R.layout.activity_camera_scan,
        R.layout.activity_barcode_scan, R.layout.activity_crop_confirm, R.layout.activity_your_products
    )
    private val backIds = listOf(
        R.id.btnBack, R.id.btnScreenBack, R.id.backButton,
        R.id.dietBack, R.id.btnShoppingBack, R.id.btnChatBack
    )

    private fun onMain(action: () -> Unit) {
        var failure: Throwable? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            try { action() } catch (error: Throwable) { failure = error }
        }
        failure?.let { throw it }
    }

    private fun inflate(layout: Int, dark: Boolean = false, fontScale: Float = 1f): View {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = Configuration(base.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            this.fontScale = fontScale
        }
        val context = ContextThemeWrapper(base.createConfigurationContext(configuration), R.style.Theme_OcrTest)
        val root = LayoutInflater.from(context).inflate(layout, null)
        if (layout == R.layout.activity_diet_profile) {
            listOf(
                R.id.chipsAllergens to DietOptions.ALLERGENS,
                R.id.chipsDiet to DietOptions.DIETS,
                R.id.chipsConditions to DietOptions.CONDITIONS
            ).forEach { (id, options) ->
                val group = root.findViewById<ChipGroup>(id)
                options.forEach { option ->
                    val chip = LayoutInflater.from(context).inflate(R.layout.item_diet_chip, group, false) as Chip
                    chip.id = View.generateViewId()
                    chip.text = option.label
                    group.addView(chip)
                }
            }
        }
        ScreenInsets.applyToView(root)
        return root
    }

    private fun dp(view: View, value: Int) = (value * view.resources.displayMetrics.density).roundToInt()

    private fun insets(top: Int, bottom: Int, left: Int = 0, keyboard: Int = 0): WindowInsetsCompat =
        WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, top, 0, bottom))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(left, top, 0, 0))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
            .build()

    private fun measure(root: View, width: Int, height: Int) {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(dp(root, width), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dp(root, height), View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
    }

    private fun bounds(root: View, child: View): Rect = Rect().also {
        child.getDrawingRect(it)
        (root as ViewGroup).offsetDescendantRectToMyCoords(child, it)
    }

    @Test fun allScreenHeadersAndNavigationRespectSystemBarsAndCutouts() = onMain {
        for (dark in listOf(false, true)) {
            for ((width, height, bottom) in listOf(Triple(360, 640, 48), Triple(393, 852, 24), Triple(412, 915, 48))) {
                for (layout in layouts) {
                    val root = inflate(layout, dark)
                    val top = dp(root, 40)
                    val side = if (width == 412) dp(root, 24) else 0
                    ViewCompat.dispatchApplyWindowInsets(root, insets(top, dp(root, bottom), side))
                    measure(root, width, height)
                    val name = root.resources.getResourceEntryName(layout)
                    val scan = root.findViewById<View>(R.id.btnNavScan)
                    if (scan != null) {
                        val bar = scan.parent as View
                        val rect = bounds(root, bar)
                        assertEquals("$name: bottom bar expanded over the screen", dp(root, 88), bar.height)
                        assertEquals("$name: bottom bar is not anchored at the bottom",
                            root.height - root.paddingBottom, rect.bottom)
                        assertTrue("$name: bottom bar covers the main content",
                            rect.top > root.paddingTop + dp(root, 200))
                        assertTrue("$name: screen content collapsed",
                            (root as ViewGroup).getChildAt(0).height > dp(root, 200))
                    }
                    for (id in backIds) {
                        val back = root.findViewById<View>(id) ?: continue
                        val rect = bounds(root, back)
                        assertTrue("$name: back overlaps status bar", rect.top >= top)
                        assertTrue("$name: back overlaps cutout", rect.left >= side)
                        assertTrue("$name: back outside right edge", rect.right <= root.width)
                        assertTrue("$name: back not reachable", rect.bottom <= root.height - root.paddingBottom)
                    }
                    for (id in listOf(R.id.navHome, R.id.navProducts, R.id.navList, R.id.navProfile, R.id.btnNavScan)) {
                        val nav = root.findViewById<View>(id) ?: continue
                        val rect = bounds(root, nav)
                        assertTrue("$name: nav under system buttons", rect.bottom <= root.height - root.paddingBottom)
                        assertTrue("$name: nav outside safe width", rect.left >= side && rect.right <= root.width)
                    }
                }
            }
        }
    }

    @Test fun repeatedInsetsAndScreenRestartsDoNotAddExtraPadding() = onMain {
        for (layout in layouts) {
            val root = inflate(layout)
            val original = listOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
            val bars = insets(80, 100, 20)
            repeat(4) {
                ScreenInsets.applyToView(root)
                ViewCompat.dispatchApplyWindowInsets(root, bars)
                assertEquals(listOf(original[0] + 20, original[1] + 80, original[2], original[3] + 100),
                    listOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom))
            }
        }
    }

    @Test fun keyboardReplacesBottomInsetAndHidingItRestoresTheScreen() = onMain {
        for (layout in listOf(R.layout.activity_chat, R.layout.activity_login, R.layout.activity_add_product, R.layout.activity_product_list)) {
            val root = inflate(layout)
            val original = root.paddingBottom
            ViewCompat.dispatchApplyWindowInsets(root, insets(60, 100, keyboard = 550))
            assertEquals(original + 550, root.paddingBottom)
            ViewCompat.dispatchApplyWindowInsets(root, insets(60, 100))
            assertEquals(original + 100, root.paddingBottom)
        }
    }

    @Test fun formBottomsRemainReachableOnSmallScreensWithLargeText() = onMain {
        for (scale in listOf(1.3f, 1.6f)) {
            for (layout in listOf(
                R.layout.activity_welcome, R.layout.activity_login, R.layout.activity_signup,
                R.layout.activity_reset_password, R.layout.activity_add_product, R.layout.activity_add_options,
                R.layout.activity_manual_entry, R.layout.activity_diet_profile
            )) {
                val root = inflate(layout, fontScale = scale)
                ViewCompat.dispatchApplyWindowInsets(root, insets(dp(root, 40), dp(root, 48)))
                measure(root, 320, 568)
                val scroll = when (layout) {
                    R.layout.activity_diet_profile -> (root as ViewGroup).getChildAt(1) as ViewGroup
                    R.layout.activity_add_product -> root.findViewById<ViewGroup>(R.id.addProductScroll)
                    else -> root as ViewGroup
                }
                val fixedSave = if (layout == R.layout.activity_add_product) {
                    bounds(root, root.findViewById(R.id.btnSaveProduct)).also { rect ->
                        assertTrue("Save product overlaps phone navigation",
                            rect.bottom <= root.height - root.paddingBottom)
                        assertTrue("Save product is outside the usable screen", rect.top >= root.paddingTop)
                    }
                } else null
                scroll.scrollTo(0, Int.MAX_VALUE)
                if (fixedSave != null) {
                    assertEquals("Save product moved with the scrolling form",
                        fixedSave, bounds(root, root.findViewById(R.id.btnSaveProduct)))
                }
                val child = scroll.getChildAt(0)
                val rect = Rect().also {
                    child.getDrawingRect(it)
                    scroll.offsetDescendantRectToMyCoords(child, it)
                    // Descendant coordinates are in the scroll container's content space.
                    it.offset(-scroll.scrollX, -scroll.scrollY)
                }
                assertTrue(root.resources.getResourceEntryName(layout) + ": bottom content unreachable",
                    rect.bottom <= scroll.height - scroll.paddingBottom + 1)
            }
        }
    }
}
