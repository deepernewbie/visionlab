package com.visionlab.demo

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

class DetectActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var overlay: DetectionOverlay
    private lateinit var status: TextView
    private lateinit var modelBtn: Button
    private lateinit var freezeBtn: Button
    private lateinit var countBtn: Button
    private lateinit var confLabel: TextView
    private lateinit var confSeek: SeekBar
    private lateinit var torchBtn: Button

    private var camera: CameraHelper? = null
    private val worker = Executors.newSingleThreadExecutor()

    @Volatile private var detector: YoloDetector? = null
    @Volatile private var frozen = false
    @Volatile private var conf = 0.35f
    private val allowedByModel = HashMap<String, BooleanArray>()
    private var currentModel = ModelStore.GENERAL
    private var lastFps = 0f
    private var lastFrameAt = 0L

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera()
        else setStatus("Kamera izni verilmedi. Galeriden fotoğraf seçerek yine de deneyebilirsiniz.", Ui.AMBER)
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) analyzeGalleryImage(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.BG
        buildUi()
        currentModel = intent.getStringExtra(EXTRA_MODEL) ?: ModelStore.GENERAL
        if (!ModelStore.exists(this, currentModel)) currentModel = ModelStore.GENERAL
        loadModel(currentModel)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    private fun buildUi() {
        val pad = Ui.dp(this, 8f)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
        }

        // top bar
        val top = Ui.row(this).apply { setPadding(pad, pad, pad, pad) }
        top.addView(Ui.button(this, "←", Ui.CARD, Ui.TEXT) { finish() },
            LinearLayout.LayoutParams(Ui.dp(this, 52f), LinearLayout.LayoutParams.WRAP_CONTENT))
        modelBtn = Ui.button(this, "Model", Ui.CARD, Ui.TEXT) { chooseModel() }
        top.addView(modelBtn, Ui.weighted(Ui.dp(this, 4f)))
        torchBtn = Ui.button(this, "Işık", Ui.CARD, Ui.TEXT) {
            val on = camera?.toggleTorch() ?: false
            torchBtn.background = Ui.rounded(if (on) Ui.AMBER else Ui.CARD, Ui.dp(this, 12f).toFloat())
            torchBtn.setTextColor(if (on) Color.BLACK else Ui.TEXT)
        }
        top.addView(torchBtn, LinearLayout.LayoutParams(Ui.dp(this, 72f), LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(top)

        status = Ui.text(this, "Model yükleniyor…", 13f, Ui.SUB).apply {
            setPadding(Ui.dp(this@DetectActivity, 14f), 0, pad, Ui.dp(this@DetectActivity, 4f))
        }
        root.addView(status)

        // camera area
        val stage = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        previewView = PreviewView(this)
        overlay = DetectionOverlay(this)
        stage.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        stage.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        // bottom panel
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Ui.PANEL)
        }
        val confRow = Ui.row(this)
        confLabel = Ui.text(this, "Güven eşiği: %35", 13f, Ui.TEXT)
        confRow.addView(confLabel, LinearLayout.LayoutParams(Ui.dp(this, 130f), -2))
        confSeek = SeekBar(this).apply {
            max = 90
            progress = 30
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    conf = (p + 5) / 100f
                    confLabel.text = "Güven eşiği: %${p + 5}"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    if (frozen) rerunFrozen()
                }
            })
        }
        confRow.addView(confSeek, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(confRow)

        val row1 = Ui.row(this)
        val m = Ui.dp(this, 4f)
        row1.addView(Ui.button(this, "Nesne seç", Ui.CARD, Ui.TEXT) { chooseClasses() }, Ui.weighted(m))
        countBtn = Ui.button(this, "Numaralar: Açık", Ui.CARD, Ui.TEXT) {
            overlay.countMode = !overlay.countMode
            countBtn.text = if (overlay.countMode) "Numaralar: Açık" else "Etiketler: Açık"
        }
        row1.addView(countBtn, Ui.weighted(m))
        row1.addView(Ui.button(this, "Galeriden", Ui.CARD, Ui.TEXT) {
            runCatching { pickImage.launch("image/*") }
                .onFailure { setStatus("Galeri açılamadı: ${it.message}", Ui.RED) }
        }, Ui.weighted(m))
        bottom.addView(row1)

        freezeBtn = Ui.button(this, "⏸  Dondur ve say", Ui.ACCENT, Color.BLACK) { toggleFreeze() }
        bottom.addView(freezeBtn, Ui.fullWidth(m))
        root.addView(bottom)

        setContentView(root)
    }

    private fun setStatus(msg: String, color: Int = Ui.SUB) {
        runOnUiThread {
            status.text = msg
            status.setTextColor(color)
        }
    }

    private fun modelTitle(name: String) = when (name) {
        ModelStore.INDUSTRIAL -> "Endüstriyel (YOLO-World)"
        else -> "Genel (YOLO11, 80 nesne)"
    }

    private fun loadModel(name: String) {
        modelBtn.text = "Model: ${modelTitle(name)}"
        setStatus("Model yükleniyor…")
        worker.execute {
            try {
                val t0 = SystemClock.elapsedRealtime()
                val det = YoloDetector(this, name)
                val old = detector
                detector = det
                currentModel = name
                old?.close()
                conf = det.defaultConf
                runOnUiThread {
                    confSeek.progress = ((det.defaultConf * 100).roundToInt() - 5).coerceIn(0, 90)
                    confLabel.text = "Güven eşiği: %${(det.defaultConf * 100).roundToInt()}"
                    overlay.clear()
                    if (frozen) rerunFrozen()
                }
                setStatus("Hazır • ${det.names.size} nesne türü • yükleme ${SystemClock.elapsedRealtime() - t0} ms", Ui.ACCENT)
            } catch (t: Throwable) {
                setStatus("Model yüklenemedi ($name): ${t.javaClass.simpleName}: ${t.message}", Ui.RED)
            }
        }
    }

    private fun chooseModel() {
        val options = ArrayList<String>()
        val keys = ArrayList<String>()
        for (k in listOf(ModelStore.GENERAL, ModelStore.INDUSTRIAL)) {
            if (ModelStore.exists(this, k)) {
                keys.add(k)
                options.add(modelTitle(k))
            }
        }
        if (keys.size < 2) {
            AlertDialog.Builder(this)
                .setTitle("Model")
                .setMessage("Bu sürümde yalnızca genel model var. Endüstriyel model derleme sırasında üretilemedi; GitHub Actions kaydındaki “Export industrial model” adımına bakın.")
                .setPositiveButton("Tamam", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Hangi yapay zekâ modeli?")
            .setItems(options.toTypedArray()) { _, which ->
                if (keys[which] != currentModel) loadModel(keys[which])
            }
            .show()
    }

    private fun chooseClasses() {
        val det = detector ?: return
        val labels = Array(det.names.size) { det.label(it) }
        val allowed = allowedByModel.getOrPut(det.modelName) { BooleanArray(labels.size) { true } }
        val working = allowed.copyOf()
        val dialog = AlertDialog.Builder(this)
            .setTitle("Hangi nesneler gösterilsin?")
            .setMultiChoiceItems(labels, working) { _, which, checked -> working[which] = checked }
            .setPositiveButton("Uygula") { _, _ ->
                System.arraycopy(working, 0, allowed, 0, allowed.size)
                val n = allowed.count { it }
                setStatus(if (n == allowed.size) "Tüm nesneler gösteriliyor" else "$n nesne türü seçili", Ui.ACCENT)
                if (frozen) rerunFrozen()
            }
            .setNeutralButton("Hepsi / Hiçbiri") { _, _ ->
                val all = !allowed.all { it }
                for (i in allowed.indices) allowed[i] = all
                setStatus(if (all) "Tüm nesneler gösteriliyor" else "Hiçbir nesne seçili değil — “Nesne seç” ile seçin", Ui.AMBER)
                if (frozen) rerunFrozen()
            }
            .setNegativeButton("Vazgeç", null)
            .create()
        dialog.show()
    }

    private fun allowedFor(det: YoloDetector): BooleanArray? {
        val a = allowedByModel[det.modelName] ?: return null
        return if (a.all { it }) null else a
    }

    // ---- camera loop ----

    private var frozenFrame: Bitmap? = null

    private fun startCamera() {
        val cam = CameraHelper(this, previewView, ::onFrame) { msg -> setStatus(msg, Ui.RED) }
        camera = cam
        cam.start()
        cam.attachPinchZoom(overlay)
    }

    private fun onFrame(frame: Bitmap) {
        if (frozen) return
        val det = detector ?: return
        val dets = try {
            det.detect(frame, conf, allowedFor(det))
        } catch (t: Throwable) {
            setStatus("Çıkarım hatası: ${t.javaClass.simpleName}: ${t.message}", Ui.RED)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (lastFrameAt > 0) {
            val inst = 1000f / max(1L, now - lastFrameAt)
            lastFps = if (lastFps == 0f) inst else lastFps * 0.8f + inst * 0.2f
        }
        lastFrameAt = now
        val ms = det.lastInferenceMs
        runOnUiThread {
            if (frozen) return@runOnUiThread
            frozenFrame = frame
            overlay.show(frame.width, frame.height, dets, det::label, null)
            status.setTextColor(Ui.SUB)
            status.text = "Canlı • ${dets.size} nesne • çıkarım $ms ms • ${"%.1f".format(lastFps)} FPS • yakınlaştırmak için iki parmak"
        }
    }

    private fun toggleFreeze() {
        if (!frozen) {
            val f = frozenFrame
            if (f == null) {
                setStatus("Henüz kamera görüntüsü yok", Ui.AMBER)
                return
            }
            frozen = true
            freezeBtn.text = "▶  Canlıya dön"
            rerunFrozen()
        } else {
            frozen = false
            freezeBtn.text = "⏸  Dondur ve say"
            overlay.clear()
        }
    }

    /** Runs the model again on the frozen frame (after a threshold/class change or a gallery pick). */
    private fun rerunFrozen() {
        val f = frozenFrame ?: return
        val det = detector ?: return
        val c = conf
        worker.execute {
            try {
                val dets = det.detect(f, c, allowedFor(det))
                runOnUiThread {
                    if (!frozen) return@runOnUiThread
                    overlay.show(f.width, f.height, dets, det::label, f)
                    status.setTextColor(Ui.ACCENT)
                    status.text = "Donduruldu • ${dets.size} nesne sayıldı • çıkarım ${det.lastInferenceMs} ms"
                }
            } catch (t: Throwable) {
                setStatus("Çıkarım hatası: ${t.javaClass.simpleName}: ${t.message}", Ui.RED)
            }
        }
    }

    private fun analyzeGalleryImage(uri: Uri) {
        setStatus("Fotoğraf okunuyor…")
        worker.execute {
            try {
                val bmp = decode(uri)
                frozenFrame = bmp
                frozen = true
                runOnUiThread {
                    freezeBtn.text = "▶  Canlıya dön"
                    rerunFrozen()
                }
            } catch (t: Throwable) {
                setStatus("Fotoğraf açılamadı: ${t.javaClass.simpleName}: ${t.message}", Ui.RED)
            }
        }
    }

    private fun decode(uri: Uri): Bitmap {
        val maxSide = 1600
        if (Build.VERSION.SDK_INT >= 28) {
            val src = ImageDecoder.createSource(contentResolver, uri)
            return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val s = maxSide.toFloat() / max(w, h)
                if (s < 1f) decoder.setTargetSize((w * s).roundToInt().coerceAtLeast(1), (h * s).roundToInt().coerceAtLeast(1))
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxSide * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IllegalStateException("görüntü çözülemedi")
    }

    override fun onDestroy() {
        super.onDestroy()
        camera?.shutdown()
        worker.execute { detector?.close() }
        worker.shutdown()
    }

    companion object {
        const val EXTRA_MODEL = "model"
    }
}
