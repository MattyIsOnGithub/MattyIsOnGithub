package com.matty.signalmapper

import android.app.AlertDialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

fun Context.px(dp: Int) = (dp * resources.displayMetrics.density).toInt()
fun Context.store() = SurveyStore(File(filesDir, "surveys"))

fun Context.column(vararg views: View) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; views.forEach { addView(it) } }

fun Context.label(text: String, size: Float = 14f, color: Int = Palette.INK) = TextView(this).apply {
    this.text = text; textSize = size; setTextColor(color); setPadding(px(16), px(6), px(16), px(6))
}

fun Context.button(text: String, primary: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
    this.text = text; textSize = 15f; gravity = Gravity.CENTER
    minHeight = px(48); setPadding(px(12), px(8), px(12), px(8))
    isClickable = true; isFocusable = true
    paint(this, primary)
    setOnClickListener { onClick() }
}

private fun paint(v: TextView, on: Boolean) {
    val shape = GradientDrawable().apply { cornerRadius = v.context.px(10).toFloat(); setColor(if (on) Palette.INK else Palette.GRID) }
    v.background = RippleDrawable(ColorStateList.valueOf(0x40808080), shape, null)
    v.setTextColor(if (on) Palette.PLANE else Palette.INK)
}

/** Buttons side by side, equal widths. */
fun Context.row(vararg views: View) = LinearLayout(this).apply {
    setPadding(px(12), px(4), px(12), px(4))
    views.forEach { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(px(4), 0, px(4), 0) }) }
}

/** Heat map picker. */
fun Context.layerPicker(initial: Layer, onPick: (Layer) -> Unit): View {
    val strip = LinearLayout(this).apply { setPadding(px(12), px(4), px(12), px(4)) }
    val chips = Layer.entries.associateWith { l -> button(l.title) {} }
    fun select(l: Layer) { chips.forEach { (k, v) -> paint(v, k == l); v.isSelected = k == l } }
    chips.forEach { (l, v) ->
        v.textSize = 13f
        v.setOnClickListener { select(l); onPick(l) }
        strip.addView(v, LinearLayout.LayoutParams(-2, -2).apply { setMargins(px(4), 0, px(4), 0) })
    }
    select(initial)
    return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }
}

fun Context.askText(title: String, initial: String, number: Boolean = false, onOk: (String) -> Unit) {
    val input = EditText(this).apply {
        setText(initial); selectAll(); setSingleLine()
        inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    }
    val box = FrameLayout(this).apply { setPadding(px(20), px(8), px(20), 0); addView(input) }
    AlertDialog.Builder(this).setTitle(title).setView(box)
        .setPositiveButton("Save") { _, _ -> onOk(input.text.toString().trim()) }
        .setNegativeButton("Cancel", null).show()
}
