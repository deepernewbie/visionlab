package com.visionlab.demo

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

object Ui {
    val BG = Color.rgb(11, 15, 20)
    val PANEL = Color.rgb(22, 28, 36)
    val CARD = Color.rgb(28, 35, 45)
    val ACCENT = Color.rgb(0, 200, 170)
    val TEXT = Color.rgb(232, 237, 242)
    val SUB = Color.rgb(150, 162, 175)
    val RED = Color.rgb(255, 77, 79)
    val GREEN = Color.rgb(46, 204, 113)
    val AMBER = Color.rgb(255, 176, 32)
    val BLUE = Color.rgb(64, 156, 255)

    val PALETTE = intArrayOf(
        Color.rgb(0, 220, 180), Color.rgb(255, 176, 32), Color.rgb(64, 156, 255),
        Color.rgb(255, 92, 140), Color.rgb(160, 110, 255), Color.rgb(120, 220, 60),
        Color.rgb(255, 120, 50), Color.rgb(40, 210, 240), Color.rgb(250, 230, 60),
        Color.rgb(255, 255, 255), Color.rgb(200, 140, 90), Color.rgb(255, 60, 60)
    )

    fun color(cls: Int): Int = PALETTE[((cls % PALETTE.size) + PALETTE.size) % PALETTE.size]

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density).roundToInt()

    fun rounded(fill: Int, radiusPx: Float, strokePx: Int = 0, strokeColor: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    fun text(ctx: Context, s: String, sizeSp: Float = 15f, color: Int = TEXT, bold: Boolean = false): TextView =
        TextView(ctx).apply {
            text = s
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    fun button(
        ctx: Context, label: String, fill: Int = ACCENT, textColor: Int = Color.BLACK,
        onClick: () -> Unit
    ): Button = Button(ctx).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(textColor)
        setTypeface(typeface, Typeface.BOLD)
        background = rounded(fill, dp(ctx, 12f).toFloat())
        val p = dp(ctx, 10f)
        setPadding(p, p, p, p)
        minHeight = dp(ctx, 48f)
        minimumHeight = dp(ctx, 48f)
        stateListAnimator = null
        setOnClickListener { onClick() }
    }

    fun row(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun weighted(marginPx: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            setMargins(marginPx, marginPx, marginPx, marginPx)
        }

    fun fullWidth(marginPx: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            setMargins(marginPx, marginPx, marginPx, marginPx)
        }
}
