package com.visionlab.demo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Draws detection boxes, numbers and per-class counts on top of the camera preview. */
class DetectionOverlay(ctx: Context) : View(ctx) {
    private var imgW = 0
    private var imgH = 0
    private var dets: List<Detection> = emptyList()
    private var labeler: (Int) -> String = { "Sınıf $it" }
    private var frozen: Bitmap? = null
    var countMode = true
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; textSize = 13f * d; typeface = Typeface.DEFAULT_BOLD
    }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; textSize = 12f * d; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    private val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(185, 10, 14, 20) }
    private val panelTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 14f * d }
    private val bigTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 34f * d; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.RIGHT
    }
    private val smallRight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.SUB; textSize = 12f * d; textAlign = Paint.Align.RIGHT
    }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun show(w: Int, h: Int, detections: List<Detection>, label: (Int) -> String, frozenFrame: Bitmap?) {
        imgW = w
        imgH = h
        // reading order: top-to-bottom rows, then left-to-right
        val rowH = max(1f, h / 12f)
        dets = detections.sortedWith(compareBy({ (it.box.centerY() / rowH).toInt() }, { it.box.centerX() }))
        labeler = label
        frozen = frozenFrame
        invalidate()
    }

    fun clear() {
        dets = emptyList()
        frozen = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imgW == 0 || imgH == 0) return
        val s = min(width / imgW.toFloat(), height / imgH.toFloat())
        val dx = (width - imgW * s) / 2f
        val dy = (height - imgH * s) / 2f
        val area = RectF(dx, dy, dx + imgW * s, dy + imgH * s)

        frozen?.let {
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(it, null, area, bmpPaint)
        }

        val counts = LinkedHashMap<Int, Int>()
        dets.forEachIndexed { i, det ->
            counts[det.cls] = (counts[det.cls] ?: 0) + 1
            val c = Ui.color(det.cls)
            val r = RectF(dx + det.box.left * s, dy + det.box.top * s, dx + det.box.right * s, dy + det.box.bottom * s)
            box.color = c
            canvas.drawRoundRect(r, 6 * d, 6 * d, box)
            if (countMode) {
                val rad = 11f * d
                fill.color = c
                canvas.drawCircle(r.centerX(), r.centerY(), rad, fill)
                canvas.drawText("${i + 1}", r.centerX(), r.centerY() + 4.3f * d, num)
            } else {
                val label = "${labeler(det.cls)} ${(det.score * 100).toInt()}%"
                val tw = txt.measureText(label) + 10 * d
                val th = 19 * d
                val top = if (r.top - th < area.top) r.top else r.top - th
                fill.color = c
                canvas.drawRoundRect(RectF(r.left, top, r.left + tw, top + th), 4 * d, 4 * d, fill)
                canvas.drawText(label, r.left + 5 * d, top + th - 5 * d, txt)
            }
        }

        // total, top right
        val total = dets.size
        val boxW = 120 * d
        canvas.drawRoundRect(RectF(area.right - boxW - 8 * d, area.top + 8 * d, area.right - 8 * d, area.top + 70 * d), 12 * d, 12 * d, panel)
        canvas.drawText("$total", area.right - 18 * d, area.top + 46 * d, bigTxt)
        canvas.drawText("TOPLAM", area.right - 18 * d, area.top + 62 * d, smallRight)

        // per-class counts, top left
        if (counts.isNotEmpty()) {
            val lines = counts.entries.sortedByDescending { it.value }.take(8)
            val lh = 22 * d
            var maxW = 0f
            for (e in lines) maxW = max(maxW, panelTxt.measureText("${labeler(e.key)}   ${e.value}"))
            val pw = maxW + 34 * d
            canvas.drawRoundRect(
                RectF(area.left + 8 * d, area.top + 8 * d, area.left + 8 * d + pw, area.top + 16 * d + lh * lines.size),
                12 * d, 12 * d, panel
            )
            var y = area.top + 12 * d + lh - 6 * d
            for (e in lines) {
                fill.color = Ui.color(e.key)
                canvas.drawCircle(area.left + 22 * d, y - 5 * d, 5 * d, fill)
                canvas.drawText("${labeler(e.key)}   ${e.value}", area.left + 34 * d, y, panelTxt)
                y += lh
            }
        }
    }
}
