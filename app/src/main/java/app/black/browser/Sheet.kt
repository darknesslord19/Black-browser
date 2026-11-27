package app.black.browser

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object Palette {
    val BG = Color.parseColor("#0E0F14")
    val PANEL = Color.parseColor("#15161E")
    val CARD = Color.parseColor("#1D1F2A")
    val LINE = Color.parseColor("#2C2F3D")
    val INK = Color.parseColor("#EEF0F6")
    val MUTED = Color.parseColor("#8A8FA3")
    val ACCENT = Color.parseColor("#7C6CFF")
    val GOOD = Color.parseColor("#37D399")
    val BAD = Color.parseColor("#FF6B6B")
}

/** Alttan açılan panel: uygulamadaki tüm popup'ların ortak görünümü. */
class Sheet(private val activity: Activity, title: String, subtitle: String = "") {
    private val dialog = Dialog(activity, R.style.Sheet)
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    private fun shape(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun ripple(content: Drawable) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null)

    private fun label(value: String, size: Float, color: Int) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun icon(res: Int, tint: Int) = ImageView(activity).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(tint)
    }

    init {
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(16))
            background = GradientDrawable().apply {
                setColor(Palette.PANEL)
                val r = dp(24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1), Palette.LINE)
            }
        }
        panel.addView(View(activity).apply { background = shape(Palette.LINE, 3) },
            LinearLayout.LayoutParams(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
        panel.addView(label(title, 18f, Palette.INK).apply {
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(4), 0, dp(4), 0)
        })
        if (subtitle.isNotEmpty()) panel.addView(label(subtitle, 13f, Palette.MUTED).apply {
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(4), dp(4), 0)
        })
        panel.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        dialog.setContentView(ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(panel)
        })
    }

    /** Yan yana büyük kısayol düğmeleri. */
    fun tiles(vararg items: Triple<Int, String, () -> Unit>): Sheet {
        val line = LinearLayout(activity)
        items.forEachIndexed { i, (res, text, onClick) ->
            val tile = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = ripple(shape(Palette.CARD, 16))
                setPadding(dp(4), dp(14), dp(4), dp(12))
                setOnClickListener { dialog.dismiss(); onClick() }
            }
            tile.addView(icon(res, Palette.INK), LinearLayout.LayoutParams(dp(24), dp(24)))
            tile.addView(label(text, 12f, Palette.MUTED).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, dp(8), 0, 0)
            })
            line.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        body.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        return this
    }

    fun item(res: Int, title: String, sub: String = "", tint: Int = Palette.ACCENT, onClick: () -> Unit): Sheet {
        val line = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(58)
            background = ripple(shape(Palette.CARD, 14))
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener { dialog.dismiss(); onClick() }
        }
        line.addView(icon(res, tint).apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = shape((tint and 0x00FFFFFF) or 0x22000000, 12)
        }, LinearLayout.LayoutParams(dp(38), dp(38)))
        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title, 15f, Palette.INK).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE })
        if (sub.isNotEmpty()) texts.addView(label(sub, 12f, Palette.MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        line.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        body.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        return this
    }

    /** Panele eklenen koyu temalı metin kutusu. */
    fun input(hint: String, value: String = "", code: Boolean = false): EditText {
        val box = EditText(activity).apply {
            this.hint = hint
            setText(value)
            setHintTextColor(Palette.MUTED)
            setTextColor(Palette.INK)
            textSize = if (code) 12f else 14f
            background = shape(Palette.BG, 14, Palette.LINE)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            if (code) {
                typeface = android.graphics.Typeface.MONOSPACE
                gravity = Gravity.TOP
                minLines = 10
                maxLines = 14
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            } else setSingleLine(true)
        }
        body.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        return box
    }

    /** Alt düğme satırı: solda ikincil (isteğe bağlı), sağda ana düğme. */
    fun buttons(primary: String, secondary: String? = "Vazgeç", onSecondary: () -> Unit = {}, onPrimary: () -> Unit): Sheet {
        val line = LinearLayout(activity)
        fun add(text: String, color: Int, action: () -> Unit) {
            line.addView(label(text, 15f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = ripple(shape(color, 24))
                setOnClickListener { dialog.dismiss(); action() }
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { if (line.childCount > 0) marginStart = dp(10) })
        }
        if (secondary != null) add(secondary, Palette.CARD, onSecondary)
        add(primary, Palette.ACCENT, onPrimary)
        body.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        return this
    }

    fun show() {
        dialog.show()
        dialog.window?.let { w ->
            w.setGravity(Gravity.BOTTOM)
            w.decorView.setPadding(0, 0, 0, 0)
            w.setLayout(-1, -2)
            w.setWindowAnimations(android.R.style.Animation_InputMethod)
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }
}
