package com.visionlab.demo

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class Detection(val box: RectF, val cls: Int, val score: Float)

/**
 * Runs a YOLO (v8 / 11 / World) ONNX model exported by Ultralytics.
 * Output layout [1, 4 + classes, anchors] (or transposed), boxes as cx, cy, w, h in input pixels.
 */
class YoloDetector(ctx: Context, val modelName: String) : AutoCloseable {
    private val meta = ModelStore.meta(ctx, modelName)
    val size: Int = meta.optInt("imgsz", 640)
    val names: List<String>
    val display: List<String>
    val defaultConf: Float = meta.optDouble("defaultConf", 0.3).toFloat()
    private val session: OrtSession = ModelStore.session(ctx, modelName)
    private val inputName: String = session.inputNames.iterator().next()

    private val pixels = IntArray(size * size)
    private val input = FloatArray(3 * size * size)
    private val letterbox: Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(letterbox)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var closed = false

    @Volatile var lastInferenceMs: Long = 0
        private set

    init {
        val n = meta.optJSONArray("names")
        val d = meta.optJSONArray("display")
        val nl = ArrayList<String>()
        val dl = ArrayList<String>()
        if (n != null) {
            for (i in 0 until n.length()) {
                val en = n.optString(i, "class $i")
                nl.add(en)
                dl.add(d?.optString(i, en) ?: en)
            }
        }
        names = nl
        display = dl
    }

    fun label(cls: Int): String = display.getOrNull(cls) ?: names.getOrNull(cls) ?: "Sınıf $cls"

    /**
     * @param allowed classes to report (null = all)
     */
    @Synchronized
    fun detect(src: Bitmap, conf: Float, allowed: BooleanArray?): List<Detection> {
        if (closed) return emptyList()
        val scale = min(size.toFloat() / src.width, size.toFloat() / src.height)
        val nw = (src.width * scale).roundToInt()
        val nh = (src.height * scale).roundToInt()
        val padX = (size - nw) / 2f
        val padY = (size - nh) / 2f
        canvas.drawColor(Color.rgb(114, 114, 114))
        canvas.drawBitmap(src, null, RectF(padX, padY, padX + nw, padY + nh), paint)
        letterbox.getPixels(pixels, 0, size, 0, 0, size, size)
        val plane = size * size
        for (i in 0 until plane) {
            val p = pixels[i]
            input[i] = ((p shr 16) and 0xFF) / 255f
            input[plane + i] = ((p shr 8) and 0xFF) / 255f
            input[2 * plane + i] = (p and 0xFF) / 255f
        }

        val t0 = SystemClock.elapsedRealtime()
        val output: Pair<FloatArray, LongArray> =
            OnnxTensor.createTensor(ModelStore.env, FloatBuffer.wrap(input), longArrayOf(1, 3, size.toLong(), size.toLong()))
                .use { tensor ->
                    session.run(mapOf(inputName to tensor)).use { result ->
                        val out = result.get(0) as OnnxTensor
                        val shape = out.info.shape
                        val fb = out.floatBuffer
                        val arr = FloatArray(fb.remaining())
                        fb.get(arr)
                        Pair(arr, shape)
                    }
                }
        lastInferenceMs = SystemClock.elapsedRealtime() - t0

        val raw = output.first
        val shape = output.second
        if (shape.size != 3) throw IllegalStateException("Beklenmeyen model çıktısı: ${shape.contentToString()}")
        val d1 = shape[1].toInt()
        val d2 = shape[2].toInt()
        val channelsFirst = d1 < d2
        val ch = if (channelsFirst) d1 else d2
        val anchors = if (channelsFirst) d2 else d1
        val nc = ch - 4

        val candidates = ArrayList<Detection>()
        for (a in 0 until anchors) {
            var best = -1
            var bestScore = conf
            for (c in 0 until nc) {
                if (allowed != null && c < allowed.size && !allowed[c]) continue
                val s = if (channelsFirst) raw[(4 + c) * anchors + a] else raw[a * ch + 4 + c]
                if (s > bestScore) {
                    bestScore = s
                    best = c
                }
            }
            if (best < 0) continue
            val cx: Float
            val cy: Float
            val w: Float
            val h: Float
            if (channelsFirst) {
                cx = raw[a]; cy = raw[anchors + a]; w = raw[2 * anchors + a]; h = raw[3 * anchors + a]
            } else {
                val o = a * ch
                cx = raw[o]; cy = raw[o + 1]; w = raw[o + 2]; h = raw[o + 3]
            }
            val l = ((cx - w / 2f - padX) / scale).coerceIn(0f, src.width.toFloat())
            val t = ((cy - h / 2f - padY) / scale).coerceIn(0f, src.height.toFloat())
            val r = ((cx + w / 2f - padX) / scale).coerceIn(0f, src.width.toFloat())
            val b = ((cy + h / 2f - padY) / scale).coerceIn(0f, src.height.toFloat())
            if (r - l < 2f || b - t < 2f) continue
            candidates.add(Detection(RectF(l, t, r, b), best, bestScore))
        }
        return nms(candidates)
    }

    private fun nms(list: List<Detection>): List<Detection> {
        val sorted = list.sortedByDescending { it.score }.take(3000)
        val keep = ArrayList<Detection>()
        for (d in sorted) {
            if (keep.size >= 300) break
            var ok = true
            for (k in keep) {
                val iou = iou(d.box, k.box)
                if ((k.cls == d.cls && iou > 0.45f) || iou > 0.8f) {
                    ok = false
                    break
                }
            }
            if (ok) keep.add(d)
        }
        return keep
    }

    private fun iou(a: RectF, b: RectF): Float {
        val iw = min(a.right, b.right) - max(a.left, b.left)
        val ih = min(a.bottom, b.bottom) - max(a.top, b.top)
        if (iw <= 0f || ih <= 0f) return 0f
        val inter = iw * ih
        val union = a.width() * a.height() + b.width() * b.height() - inter
        return if (union <= 0f) 0f else inter / union
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { session.close() }
    }
}
