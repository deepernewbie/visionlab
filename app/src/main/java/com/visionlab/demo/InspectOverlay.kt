package com.visionlab.demo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.min

/** Inspection frame, dimmed surroundings and the anomaly heat map. */
class InspectOverlay(ctx: Context) : View(ctx) {
    companion object {
        const val GUIDE = 0.82f
        const val NONE = 0
        const val OK = 1
        const val BAD = 2
        const val TEACH = 3
    }

    private var imgW = 0
    private var imgH = 0
    private var heat: Bitmap? = null
    private var frozen: Bitmap? = null
    var state = TEACH
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val dim = Paint().apply { color = Color.argb(120, 0, 0, 0) }
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f * d }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun setImageSize(w: Int, h: Int) {
        if (w != imgW || h != imgH) {
            imgW = w
            imgH = h
            invalidate()
        }
    }

    fun setHeat(map: Bitmap?) {
        heat = map
        invalidate()
    }

    fun setFrozen(bmp: Bitmap?) {
        frozen = bmp
        invalidate()
    }

    /** Square crop of the frame that the model sees. */
    fun cropRect(w: Int, h: Int): android.graphics.Rect {
        val side = (min(w, h) * GUIDE).toInt()
        val l = (w - side) / 2
        val t = (h - side) / 2
        return android.graphics.Rect(l, t, l + side, t + side)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imgW == 0 || imgH == 0) return
        val s = min(width / imgW.toFloat(), height / imgH.toFloat())
        val dx = (width - imgW * s) / 2f
        val dy = (height - imgH * s) / 2f
        val cr = cropRect(imgW, imgH)
        val g = RectF(dx + cr.left * s, dy + cr.top * s, dx + cr.right * s, dy + cr.bottom * s)

        frozen?.let {
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(it, null, g, bmpPaint)
        }

        // dim everything outside the inspection square
        val path = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            addRect(g, Path.Direction.CW)
        }
        canvas.drawPath(path, dim)

        heat?.let { canvas.drawBitmap(it, null, g, bmpPaint) }

        frame.color = when (state) {
            OK -> Ui.GREEN
            BAD -> Ui.RED
            TEACH -> Ui.AMBER
            else -> Color.WHITE
        }
        val c = 28 * d
        // corner brackets
        canvas.drawLine(g.left, g.top, g.left + c, g.top, frame)
        canvas.drawLine(g.left, g.top, g.left, g.top + c, frame)
        canvas.drawLine(g.right, g.top, g.right - c, g.top, frame)
        canvas.drawLine(g.right, g.top, g.right, g.top + c, frame)
        canvas.drawLine(g.left, g.bottom, g.left + c, g.bottom, frame)
        canvas.drawLine(g.left, g.bottom, g.left, g.bottom - c, frame)
        canvas.drawLine(g.right, g.bottom, g.right - c, g.bottom, frame)
        canvas.drawLine(g.right, g.bottom, g.right, g.bottom - c, frame)
        if (state == BAD) {
            frame.alpha = 120
            canvas.drawRect(g, frame)
            frame.alpha = 255
        }
    }
}
