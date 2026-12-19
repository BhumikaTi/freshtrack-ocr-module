package com.freshtrack.ocr.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.content.res.ColorStateList
import com.google.android.material.button.MaterialButton
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.freshtrack.ocr.R
import com.freshtrack.ocr.data.ChatMessage
import com.freshtrack.ocr.data.ChatRole

class ChatAdapter(
    private val onMenuClick: () -> Unit = {},
    private val onChoiceClick: (Long, Int) -> Unit = { _, _ -> }
) : ListAdapter<ChatMessage, ChatAdapter.Holder>(Diff) {
    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val bubble: TextView = view.findViewById(R.id.tvBubble)
        val column: View = view.findViewById(R.id.bubbleColumn)
        val menu: TextView = view.findViewById(R.id.tvMenu)
        val choices: LinearLayout = view.findViewById(R.id.choiceColumn)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(
            LayoutInflater.from(parent.context)
                .inflate(R.layout.item_chat_message, parent, false)
        )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val message = getItem(position)
        val context = holder.itemView.context
        val isUser = message.role == ChatRole.USER
        val bubble = holder.bubble

        bubble.text = message.text

        val background = GradientDrawable().apply {
            cornerRadius = 18f * context.resources.displayMetrics.density

            when {
                isUser -> setColor(context.getColor(R.color.green_primary))

                message.isError -> {
                    setColor(context.getColor(R.color.card_dark))
                    setStroke(dp(context, 1), context.getColor(R.color.error_bright))
                }

                else -> {
                    setColor(context.getColor(R.color.card_dark))
                    setStroke(dp(context, 1), context.getColor(R.color.border_light))
                }
            }
        }
        bubble.background = background

        bubble.setTextColor(
            when {
                isUser -> context.getColor(R.color.on_primary)
                message.isError -> context.getColor(R.color.error_bright)
                message.isLoading -> context.getColor(R.color.text_secondary)
                else -> context.getColor(R.color.text_primary)
            }
        )

        bubble.setTypeface(
            null,
            if (message.isLoading) Typeface.ITALIC else Typeface.NORMAL
        )

        val params = holder.column.layoutParams as FrameLayout.LayoutParams
        params.gravity = if (isUser) Gravity.END else Gravity.START
        holder.column.layoutParams = params

        holder.menu.visibility = if (message.showMenu) View.VISIBLE else View.GONE
        if (message.showMenu) {
            holder.menu.background = GradientDrawable().apply {
                cornerRadius = 18f * context.resources.displayMetrics.density
                setColor(context.getColor(R.color.card_dark))
                setStroke(dp(context, 1), context.getColor(R.color.border_light))
            }
            holder.menu.setOnClickListener { onMenuClick() }
        }

        holder.choices.removeAllViews()
        holder.choices.visibility = if (message.choices.isEmpty()) View.GONE else View.VISIBLE
        message.choices.forEachIndexed { index, label ->
            val button = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = label
                isAllCaps = false
                textSize = 14f
                setTextColor(context.getColor(R.color.green_primary))
                strokeColor = ColorStateList.valueOf(context.getColor(R.color.border_light))
                cornerRadius = dp(context, 18)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(context, 6) }
                setOnClickListener { onChoiceClick(message.id, index) }
            }
            holder.choices.addView(button)
        }

        bubble.setOnLongClickListener {
            if (!message.isLoading) {
                val clipboard =
                    context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("FreshTrack chat", message.text))
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            }
            true
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private object Diff : DiffUtil.ItemCallback<ChatMessage>() {
        override fun areItemsTheSame(old: ChatMessage, new: ChatMessage) = old.id == new.id
        override fun areContentsTheSame(old: ChatMessage, new: ChatMessage) = old == new
    }
}