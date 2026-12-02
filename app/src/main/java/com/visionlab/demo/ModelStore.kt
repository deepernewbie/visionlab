package com.visionlab.demo

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import org.json.JSONObject
import java.io.File

/** Bundled ONNX models live in assets/models/<name>.onnx with a <name>.json description. */
object ModelStore {
    const val GENERAL = "general"
    const val INDUSTRIAL = "industrial"
    const val DEFECT = "defect"

    val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    fun threads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

    fun exists(ctx: Context, name: String): Boolean =
        runCatching { ctx.assets.open("models/$name.onnx").close(); true }.getOrDefault(false)

    fun meta(ctx: Context, name: String): JSONObject {
        val txt = ctx.assets.open("models/$name.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        return JSONObject(txt)
    }

    fun metaOrNull(ctx: Context, name: String): JSONObject? = runCatching { meta(ctx, name) }.getOrNull()

    /** Copies the model out of the APK once per installed version, so ORT can map it from disk. */
    @Synchronized
    fun file(ctx: Context, name: String): File {
        val dir = File(ctx.filesDir, "models").apply { mkdirs() }
        val f = File(dir, "$name.onnx")
        val stamp = File(dir, "$name.stamp")
        val version = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime.toString()
        }.getOrDefault("0")
        val current = runCatching { stamp.readText() }.getOrNull()
        if (!f.exists() || f.length() == 0L || current != version) {
            val tmp = File(dir, "$name.tmp")
            ctx.assets.open("models/$name.onnx").use { input ->
                tmp.outputStream().use { out -> input.copyTo(out, 1 shl 16) }
            }
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) throw IllegalStateException("Model dosyası kopyalanamadı: $name")
            stamp.writeText(version)
        }
        return f
    }

    fun session(ctx: Context, name: String): OrtSession {
        val opts = OrtSession.SessionOptions()
        opts.setIntraOpNumThreads(threads())
        opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        return env.createSession(file(ctx, name).absolutePath, opts)
    }

    fun sizeMb(ctx: Context, name: String): String = runCatching {
        val fd = ctx.assets.openFd("models/$name.onnx")
        val mb = fd.length / 1_000_000.0
        fd.close()
        String.format("%.1f MB", mb)
    }.getOrDefault("")
}
