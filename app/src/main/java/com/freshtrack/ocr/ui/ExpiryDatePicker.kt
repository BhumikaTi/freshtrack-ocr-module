package com.freshtrack.ocr.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.freshtrack.ocr.R
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Calendar
import java.util.Locale

/**
 * Shared green expiry-date picker. Type a date in any normal way, or pick it
 * from the calendar. Used by Add Product and the Shopping List.
 */
object ExpiryDatePicker {

    private val displayFormat = SimpleDateFormat("dd/MM/yyyy", Locale.US)

    /**
     * @param title        Shown at the top, e.g. "Expiry date for bread"
     * @param initialText  Current value of the field, or null
     * @param onPicked     Called with the text to save when OK is tapped
     * @param onCancelled  Called when the user cancels, taps outside, or presses back
     */
    fun show(
        context: Context,
        title: String,
        initialText: String?,
        onPicked: (String) -> Unit,
        onCancelled: () -> Unit = {}
    ) {
        val monthFormat = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

        val green = ContextCompat.getColor(context, R.color.green_primary)
        val cardColor = ContextCompat.getColor(context, R.color.card_dark)
        val textPrimary = ContextCompat.getColor(context, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(context, R.color.text_secondary)
        val borderColor = ContextCompat.getColor(context, R.color.border_light)

        fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        // Reads the text in any supported format into a Calendar, or null.
        fun toCalendar(text: String): Calendar? {
            val date: LocalDate = ExpiryStatus.parse(text) ?: return null
            return Calendar.getInstance().apply {
                clear()
                set(date.year, date.monthValue - 1, date.dayOfMonth)
            }
        }

        var displayed: Calendar =
            toCalendar(initialText.orEmpty().trim()) ?: Calendar.getInstance()

        val dialog = Dialog(context)
        dialog.setCancelable(true)
        dialog.setOnCancelListener { onCancelled() }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(12))
            background = GradientDrawable().apply {
                setColor(cardColor)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), borderColor)
            }
        }

        // -------------------------
        // Title
        // -------------------------

        val titleView = TextView(context).apply {
            text = title
            textSize = 20f
            setTextColor(textPrimary)
            maxLines = 2
        }
        root.addView(titleView, LinearLayout.LayoutParams(match, wrap))

        val divider = View(context).apply {
            setBackgroundColor(borderColor)
        }
        root.addView(
            divider,
            LinearLayout.LayoutParams(match, dp(1)).apply { topMargin = dp(12) }
        )

        // -------------------------
        // Typing box + calendar icon
        // -------------------------

        val typeInput = EditText(context).apply {
            textSize = 16f
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
            backgroundTintList = ColorStateList.valueOf(green)
            // Plain text keyboard, so the date can be typed any way the user likes.
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setText(initialText.orEmpty().trim())
        }

        val calendarIcon = ImageView(context).apply {
            setImageResource(android.R.drawable.ic_menu_my_calendar)
            setColorFilter(green)
            contentDescription = "Pick date from calendar"
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        val fieldRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fieldRow.addView(typeInput, LinearLayout.LayoutParams(0, wrap, 1f))
        fieldRow.addView(calendarIcon, LinearLayout.LayoutParams(dp(44), dp(44)))

        root.addView(
            fieldRow,
            LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(16) }
        )

        // -------------------------
        // Calendar (hidden until the icon is tapped)
        // -------------------------

        val calendarSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }

        val monthRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val previousMonth = TextView(context).apply {
            text = "‹"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(textPrimary)
        }

        val monthText = TextView(context).apply {
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(textPrimary)
        }

        val nextMonth = TextView(context).apply {
            text = "›"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(textPrimary)
        }

        monthRow.addView(previousMonth, LinearLayout.LayoutParams(dp(32), dp(34)))
        monthRow.addView(monthText, LinearLayout.LayoutParams(0, dp(34), 1f))
        monthRow.addView(nextMonth, LinearLayout.LayoutParams(dp(32), dp(34)))
        calendarSection.addView(monthRow, LinearLayout.LayoutParams(match, dp(38)))

        val calendarGrid = GridLayout(context).apply {
            columnCount = 7
            alignmentMode = GridLayout.ALIGN_BOUNDS
            useDefaultMargins = false
        }
        calendarSection.addView(calendarGrid, LinearLayout.LayoutParams(match, wrap))

        root.addView(calendarSection, LinearLayout.LayoutParams(match, wrap))

        fun cellParams(heightDp: Int) = GridLayout.LayoutParams().apply {
            width = 0
            height = dp(heightDp)
            columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
        }

        fun updateCalendar() {
            calendarGrid.removeAllViews()

            // Highlight whatever is in the box right now, if it can be read as a date.
            val sel = toCalendar(typeInput.text.toString().trim())

            monthText.text = monthFormat.format(displayed.time)

            listOf("S", "M", "T", "W", "T", "F", "S").forEach { day ->
                val tv = TextView(context).apply {
                    text = day
                    textSize = 9f
                    gravity = Gravity.CENTER
                    setTextColor(textSecondary)
                }
                calendarGrid.addView(tv, cellParams(24))
            }

            val firstDay = displayed.clone() as Calendar
            firstDay.set(Calendar.DAY_OF_MONTH, 1)
            val startDay = firstDay.get(Calendar.DAY_OF_WEEK) - 1
            val daysInMonth = displayed.getActualMaximum(Calendar.DAY_OF_MONTH)

            repeat(startDay) {
                calendarGrid.addView(TextView(context), cellParams(27))
            }

            for (day in 1..daysInMonth) {
                val dayView = TextView(context).apply {
                    text = day.toString()
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(textPrimary)

                    val isSelected = sel != null &&
                            sel.get(Calendar.YEAR) == displayed.get(Calendar.YEAR) &&
                            sel.get(Calendar.MONTH) == displayed.get(Calendar.MONTH) &&
                            sel.get(Calendar.DAY_OF_MONTH) == day

                    if (isSelected) {
                        setTextColor(ContextCompat.getColor(context, R.color.on_primary))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(green)
                        }
                    }

                    setOnClickListener {
                        val chosen = displayed.clone() as Calendar
                        chosen.set(Calendar.DAY_OF_MONTH, day)

                        typeInput.setText(displayFormat.format(chosen.time))
                        typeInput.setSelection(typeInput.text?.length ?: 0)
                        calendarSection.visibility = View.GONE
                        imm.hideSoftInputFromWindow(typeInput.windowToken, 0)
                    }
                }
                calendarGrid.addView(dayView, cellParams(27))
            }
        }

        // -------------------------
        // Buttons
        // -------------------------

        val cancelButton = TextView(context).apply {
            text = "Cancel"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(green)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val okButton = TextView(context).apply {
            text = "OK"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(green)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(16), 0, 0)
        }
        buttonRow.addView(cancelButton)
        buttonRow.addView(okButton)
        root.addView(buttonRow, LinearLayout.LayoutParams(match, wrap))

        // -------------------------
        // Actions
        // -------------------------

        calendarIcon.setOnClickListener {
            if (calendarSection.visibility == View.VISIBLE) {
                calendarSection.visibility = View.GONE
            } else {
                // Open the calendar on the month of the typed date, if there is one.
                displayed = toCalendar(typeInput.text.toString().trim()) ?: Calendar.getInstance()
                updateCalendar()
                calendarSection.visibility = View.VISIBLE
                imm.hideSoftInputFromWindow(typeInput.windowToken, 0)
            }
        }

        previousMonth.setOnClickListener {
            displayed.add(Calendar.MONTH, -1)
            updateCalendar()
        }

        nextMonth.setOnClickListener {
            displayed.add(Calendar.MONTH, 1)
            updateCalendar()
        }

        cancelButton.setOnClickListener {
            imm.hideSoftInputFromWindow(typeInput.windowToken, 0)
            dialog.cancel() // Triggers onCancelled
        }

        okButton.setOnClickListener {
            val typed = typeInput.text.toString().trim()

            when {
                typed.isEmpty() -> {
                    Toast.makeText(context, "Type a date first", Toast.LENGTH_SHORT).show()
                }

                ExpiryStatus.parse(typed) == null -> {
                    Toast.makeText(
                        context,
                        "Couldn't read that date. Try 15/08/2029 or Aug 2029",
                        Toast.LENGTH_LONG
                    ).show()
                }

                else -> {
                    imm.hideSoftInputFromWindow(typeInput.windowToken, 0)
                    dialog.dismiss() // dismiss does not call onCancelled
                    onPicked(typed)
                }
            }
        }

        // A small display or the keyboard can leave less height than the calendar needs.
        val scroll = ScrollView(context).apply { addView(root) }
        dialog.setContentView(scroll)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        dialog.show()
        dialog.window?.setLayout(
            minOf(dp(300), context.resources.displayMetrics.widthPixels - dp(32)),
            WindowManager.LayoutParams.WRAP_CONTENT
        )

        // Open the keyboard straight away, since typing is the default.
        typeInput.post {
            typeInput.requestFocus()
            typeInput.setSelection(typeInput.text?.length ?: 0)
            imm.showSoftInput(typeInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }
}
