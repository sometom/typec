package com.example

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight ViewHolder-backed BaseAdapter for smooth scrolling through up to 5,000 events.
 */
class EventLogAdapter(private val context: Context) : BaseAdapter() {

    private var items: List<DiagnosticEvent> = emptyList()
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    fun submitList(newItems: List<DiagnosticEvent>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): DiagnosticEvent = items[position]
    override fun getItemId(position: Int): Long = items[position].id

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val holder: ViewHolder
        val root: LinearLayout

        if (convertView == null) {
            val h = createRowView()
            root = h.root
            root.tag = h
            holder = h
        } else {
            root = convertView as LinearLayout
            holder = root.tag as ViewHolder
        }

        val event = items[position]
        val sevColor = UiStyle.severityColor(event.severity)
        val catColor = UiStyle.categoryColor(event.category)

        holder.accentBar.setBackgroundColor(sevColor)
        holder.timeView.text = timeFormat.get()?.format(Date(event.timestampMs)) ?: ""
        holder.tagView.text = event.tag
        holder.tagView.setTextColor(catColor)
        holder.tagView.background = UiStyle.pillBg(
            context,
            UiStyle.withAlpha(catColor, 34),
            UiStyle.withAlpha(catColor, 110),
            6
        )

        holder.sevView.text = event.severity.label
        holder.sevView.setTextColor(sevColor)

        holder.titleView.text = event.title
        holder.titleView.setTextColor(
            if (event.severity == EventSeverity.DROP) UiStyle.ACCENT_DROP else UiStyle.TEXT_PRIMARY
        )

        if (event.detail.isNotBlank()) {
            holder.detailView.visibility = View.VISIBLE
            holder.detailView.text = event.detail
        } else {
            holder.detailView.visibility = View.GONE
        }

        // Subtle tint on rapid drops so they pop instantly when scrolling history
        if (event.severity == EventSeverity.DROP) {
            root.setBackgroundColor(UiStyle.withAlpha(UiStyle.ACCENT_DROP, 18))
        } else {
            root.setBackgroundColor(UiStyle.BG_CANVAS)
        }

        return root
    }

    private fun createRowView(): ViewHolder {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = UiStyle.dp(context, 48)
            val vp = UiStyle.dp(context, 8)
            val rp = UiStyle.dp(context, 12)
            setPadding(0, vp, rp, vp)
        }

        val accentBar = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                UiStyle.dp(context, 3),
                LinearLayout.LayoutParams.MATCH_PARENT
            ).apply {
                rightMargin = UiStyle.dp(context, 10)
            }
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val timeView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(UiStyle.TEXT_MUTED)
            typeface = Typeface.MONOSPACE
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = UiStyle.dp(context, 8)
            }
        }

        val tagView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            includeFontPadding = false
            val hp = UiStyle.dp(context, 6)
            val vp = UiStyle.dp(context, 2)
            setPadding(hp, vp, hp, vp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = UiStyle.dp(context, 6)
            }
        }

        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val sevView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            includeFontPadding = false
        }

        topRow.addView(timeView)
        topRow.addView(tagView)
        topRow.addView(spacer)
        topRow.addView(sevView)

        val titleView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, UiStyle.dp(context, 3), 0, 0)
        }

        val detailView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(UiStyle.TEXT_SECONDARY)
            typeface = Typeface.MONOSPACE
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, UiStyle.dp(context, 2), 0, 0)
        }

        content.addView(topRow)
        content.addView(titleView)
        content.addView(detailView)

        root.addView(accentBar)
        root.addView(content)

        return ViewHolder(root, accentBar, timeView, tagView, sevView, titleView, detailView)
    }

    private class ViewHolder(
        val root: LinearLayout,
        val accentBar: View,
        val timeView: TextView,
        val tagView: TextView,
        val sevView: TextView,
        val titleView: TextView,
        val detailView: TextView
    )
}
