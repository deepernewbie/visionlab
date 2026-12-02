package com.visionlab.demo

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Random
import java.util.stream.IntStream
import kotlin.math.sqrt

/**
 * Unsupervised defect detection in the spirit of PatchCore (Roth et al., CVPR 2022):
 * a CNN turns the image into a 32x32 grid of patch descriptors; patches of known-good parts
 * form a memory bank; a patch far from every good patch is an anomaly.
 * Needs only good samples — no defect examples, no training on the phone beyond a few seconds.
 */
class DefectDetector(ctx: Context) : AutoCloseable {

    class Bank(val data: FloatArray, val count: Int, val dim: Int, val threshold: Float, val samples: Int)

    class Result(val map: FloatArray, val grid: Int, val maxScore: Float, val ms: Long)

    private val meta = ModelStore.meta(ctx, ModelStore.DEFECT)
    val size: Int = meta.optInt("imgsz", 256)
    private val session: OrtSession = ModelStore.session(ctx, ModelStore.DEFECT)
    private val inputName: String = session.inputNames.iterator().next()
    private val pixels = IntArray(size * size)
    private val input = FloatArray(3 * size * size)
    private var closed = false

    var grid = meta.optInt("grid", 32)
        private set
    var dim = meta.optInt("dim", 128)
        private set

    @Volatile var bank: Bank? = null

    /** Returns patch features laid out as [patch * dim + d]. */
    @Synchronized
    fun features(square: Bitmap): FloatArray {
        if (closed) throw IllegalStateException("model kapalı")
        val scaled = Bitmap.createScaledBitmap(square, size, size, true)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        val plane = size * size
        for (i in 0 until plane) {
            val p = pixels[i]
            input[i] = ((p shr 16) and 0xFF) / 255f
            input[plane + i] = ((p shr 8) and 0xFF) / 255f
            input[2 * plane + i] = (p and 0xFF) / 255f
        }
        return OnnxTensor.createTensor(ModelStore.env, FloatBuffer.wrap(input), longArrayOf(1, 3, size.toLong(), size.toLong()))
            .use { tensor ->
                session.run(mapOf(inputName to tensor)).use { result ->
                    val out = result.get(0) as OnnxTensor
                    val shape = out.info.shape
                    val fb = out.floatBuffer
                    val raw = FloatArray(fb.remaining())
                    fb.get(raw)
                    dim = shape[1].toInt()
                    grid = shape[2].toInt()
                    val p = grid * grid
                    val f = FloatArray(p * dim)
                    for (d in 0 until dim) {
                        val base = d * p
                        for (i in 0 until p) f[i * dim + d] = raw[base + i]
                    }
                    f
                }
            }
    }

    /** Distance of every query patch to its nearest neighbour in the bank. */
    private fun nearest(q: FloatArray, data: FloatArray, count: Int, d: Int): FloatArray {
        val patches = q.size / d
        val out = FloatArray(patches)
        IntStream.range(0, patches).parallel().forEach { p ->
            val qo = p * d
            var best = Float.MAX_VALUE
            var bo = 0
            for (j in 0 until count) {
                var s = 0f
                var k = 0
                while (k < d) {
                    val diff = q[qo + k] - data[bo + k]
                    s += diff * diff
                    if (s >= best) break
                    k++
                }
                if (s < best) best = s
                bo += d
            }
            out[p] = sqrt(best)
        }
        return out
    }

    private fun smooth(map: FloatArray, g: Int): FloatArray {
        val out = FloatArray(map.size)
        for (y in 0 until g) for (x in 0 until g) {
            var s = 0f
            var n = 0
            for (dy in -1..1) for (dx in -1..1) {
                val yy = y + dy
                val xx = x + dx
                if (yy in 0 until g && xx in 0 until g) {
                    val w = if (dx == 0 && dy == 0) 4 else if (dx == 0 || dy == 0) 2 else 1
                    s += map[yy * g + xx] * w
                    n += w
                }
            }
            out[y * g + x] = s / n
        }
        return out
    }

    private fun maxOf(a: FloatArray): Float {
        var m = 0f
        for (v in a) if (v > m) m = v
        return m
    }

    private fun buildBank(samples: List<FloatArray>, cap: Int, seed: Long, d: Int): Pair<FloatArray, Int> {
        val perSample = samples.first().size / d
        val total = perSample * samples.size
        val idx = IntArray(total) { it }
        val take = minOf(cap, total)
        if (take < total) {
            val rnd = Random(seed)
            for (i in 0 until take) {
                val j = i + rnd.nextInt(total - i)
                val t = idx[i]; idx[i] = idx[j]; idx[j] = t
            }
        }
        val data = FloatArray(take * d)
        for (i in 0 until take) {
            val g = idx[i]
            val s = samples[g / perSample]
            System.arraycopy(s, (g % perSample) * d, data, i * d, d)
        }
        return Pair(data, take)
    }

    /** Learns "normal" from the given good samples and calibrates the decision threshold. */
    fun train(samples: List<FloatArray>, progress: (String) -> Unit): Bank {
        require(samples.size >= 2) { "En az 2 sağlam örnek gerekli" }
        val d = dim
        val loo = FloatArray(samples.size)
        for (i in samples.indices) {
            progress("Kalibrasyon ${i + 1}/${samples.size}…")
            val others = samples.filterIndexed { j, _ -> j != i }
            val (data, count) = buildBank(others, BANK_CAP, 17L + i, d)
            loo[i] = maxOf(smooth(nearest(samples[i], data, count, d), grid))
        }
        progress("Hafıza bankası oluşturuluyor…")
        val (data, count) = buildBank(samples, BANK_CAP, 99L, d)
        val b = Bank(data, count, d, maxOf(loo) * 1.05f, samples.size)
        bank = b
        return b
    }

    fun score(f: FloatArray): Result? {
        val b = bank ?: return null
        val t0 = SystemClock.elapsedRealtime()
        val map = smooth(nearest(f, b.data, b.count, b.dim), grid)
        return Result(map, grid, maxOf(map), SystemClock.elapsedRealtime() - t0)
    }

    fun save(file: File) {
        val b = bank ?: return
        DataOutputStream(file.outputStream().buffered()).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(b.count)
            out.writeInt(b.dim)
            out.writeFloat(b.threshold)
            out.writeInt(b.samples)
            val bb = ByteBuffer.allocate(b.data.size * 4).order(ByteOrder.BIG_ENDIAN)
            bb.asFloatBuffer().put(b.data)
            out.write(bb.array())
        }
    }

    fun load(file: File): Boolean {
        if (!file.exists()) return false
        return runCatching {
            DataInputStream(file.inputStream().buffered()).use { inp ->
                if (inp.readInt() != MAGIC) return false
                val count = inp.readInt()
                val d = inp.readInt()
                val thr = inp.readFloat()
                val samples = inp.readInt()
                val bytes = ByteArray(count * d * 4)
                inp.readFully(bytes)
                val data = FloatArray(count * d)
                ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).asFloatBuffer().get(data)
                bank = Bank(data, count, d, thr, samples)
            }
            true
        }.getOrDefault(false)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { session.close() }
    }

    companion object {
        const val BANK_CAP = 6144
        const val MAX_SAMPLES = 6
        const val MIN_SAMPLES = 3
        private const val MAGIC = 0x56495331
    }
}
