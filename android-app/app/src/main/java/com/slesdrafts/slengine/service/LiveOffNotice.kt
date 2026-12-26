package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.model.tx

/** The strip over the game: what is off, one button to change that, one to put it away. [compact] = a narrow screen: only the words that count. */
@SuppressLint("ViewConstructor")
class LiveOffNotice(context: Context, compact: Boolean, onStart: () -> Unit, onClose: () -> Unit) : LinearLayout(context) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = shape(0xF20C0C0C.toInt(), 28, 0x2EFFFFFF)
        setPadding(dp(16), dp(10), dp(6), dp(10))
        if (!compact) addView(ImageView(context).apply { setImageResource(R.drawable.ic_stat_slengine) }, LayoutParams(dp(26), dp(26)))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(label(tx("Live ist aus", "Live is off"), 15f, 0xFFFAFAFA.toInt(), R.font.inter_700))
            if (!compact) addView(label(tx("Ohne Live keine Vorschläge.", "No suggestions until you start it."), 12.5f, 0xFFA1A1AA.toInt(), R.font.inter_500))
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = if (compact) dp(2) else dp(12); marginEnd = dp(10) })
        addView(label(tx("Live starten", "Start live"), 13.5f, Color.BLACK, R.font.inter_700).apply {
            gravity = Gravity.CENTER
            background = shape(0xFFFAFAFA.toInt(), 22, 0)
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { onStart() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)))
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_close)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(13), dp(13), dp(13), dp(13))
            contentDescription = tx("Schließen", "Close")
            setOnClickListener { onClose() }
        }, LayoutParams(dp(44), dp(44)))
    }

    fun enter() {
        alpha = 0f
        translationY = -dp(16).toFloat()
        animate().alpha(1f).translationY(0f).setDuration(180).start()
    }

    fun dp(v: Int) = Math.round(v * resources.displayMetrics.density)

    private fun shape(fill: Int, corner: Int, line: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(corner).toFloat()
        if (line != 0) setStroke(dp(1), line)
    }

    private fun label(text: String, size: Float, color: Int, font: Int) = TextView(context).apply {
        this.text = text
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = ResourcesCompat.getFont(context, font)
        includeFontPadding = false
        setLineSpacing(dp(2).toFloat(), 1f)
    }
}
