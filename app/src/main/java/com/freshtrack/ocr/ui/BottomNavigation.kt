package com.freshtrack.ocr.ui

import android.content.Intent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.freshtrack.ocr.R

internal object BottomNavigation {
    fun setup(activity: AppCompatActivity, selectedId: Int) {
        val destinations = mapOf(
            R.id.navHome to MainActivity::class.java,
            R.id.navProducts to ProductListActivity::class.java,
            R.id.navList to ShoppingListActivity::class.java,
            R.id.navProfile to ProfileActivity::class.java
        )
        destinations.forEach { (id, destination) ->
            val item = activity.findViewById<LinearLayout>(id)
            val selected = id == selectedId
            val color = activity.getColor(
                if (selected) R.color.green_primary else R.color.text_secondary
            )
            (item.getChildAt(0) as ImageView).setColorFilter(color)
            (item.getChildAt(1) as TextView).setTextColor(color)
            item.isSelected = selected
            item.setOnClickListener {
                if (!selected) {
                    activity.startActivity(Intent(activity, destination).apply {
                        addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    })
                }
            }
        }
        activity.findViewById<View>(R.id.btnNavScan).setOnClickListener {
            activity.startActivity(Intent(activity, Barcodescanactivity::class.java))
        }
    }
}
