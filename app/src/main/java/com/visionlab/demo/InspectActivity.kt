package com.visionlab.demo

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors

class InspectActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var overlay: InspectOverlay
    private lateinit var banner: TextView
    private lateinit var hint: TextView
    private lateinit var addBtn: Button
    private lateinit var trainBtn: Button
    private lateinit var freezeBtn: Button
    private lateinit var teachRow: LinearLayout
    private lateinit var inspectRow: LinearLayout
    private lateinit var sensRow: LinearLayout
    private lateinit var sensLabel: TextView
    private lateinit var torchBtn: Button

    private var camera: CameraHelper? = null
    private val worker = Executors.newSingleThreadExecutor()

    @Volatile private var model: DefectDetector? = null
    @Volatile private var teaching = true
    @Volatile private var frozen = false
    @Volatile private var busy = false
    @Volatile private var latestSquare: Bitmap? = null
    @Volatile private var sensitivity = 1.0f   // multiplier on the learned threshold (lower = stricter)
    private val samples = ArrayList<FloatArray>()
    private val recent = ArrayDeque<Float>()

    private val bankFile by lazy { File(filesDir, "defect-bank.bin") }

    private val askCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera()
        else showBanner("Kamera izni gerekli", Ui.RED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.BG
        buildUi()
        setTeachingUi(true)
        showBanner("Model yükleniyor…", Ui.CARD)
        worker.execute {
            try {
                val m = DefectDetector(this)
                model = m
                val restored = m.load(bankFile)
                runOnUiThread {
                    if (restored) {
                        setTeachingUi(false)
                        hint.text = "Önceki öğrenme yüklendi (${m.bank?.samples ?: 0} sağlam örnek). Parçayı karenin içine getirin."
                    } else {
                        showBanner("ÖĞRENME: sağlam parça gösterin", Ui.AMBER)
                    }
                }
            } catch (t: Throwable) {
                showBanner("Kusur modeli yüklenemedi", Ui.RED)
                runOnUiThread { hint.text = "${t.javaClass.simpleName}: ${t.message}" }
            }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    private fun buildUi() {
        val pad = Ui.dp(this, 8f)
        val m = Ui.dp(this, 4f)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
        }
        val top = Ui.row(this).apply { setPadding(pad, pad, pad, pad) }
        top.addView(Ui.button(this, "←", Ui.CARD, Ui.TEXT) { finish() },
            LinearLayout.LayoutParams(Ui.dp(this, 52f), -2))
        top.addView(Ui.text(this, "Kusur Tespiti", 18f, Ui.TEXT, true).apply {
            setPadding(Ui.dp(this@InspectActivity, 10f), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        torchBtn = Ui.button(this, "Işık", Ui.CARD, Ui.TEXT) {
            val on = camera?.toggleTorch() ?: false
            torchBtn.background = Ui.rounded(if (on) Ui.AMBER else Ui.CARD, Ui.dp(this, 12f).toFloat())
            torchBtn.setTextColor(if (on) Color.BLACK else Ui.TEXT)
        }
        top.addView(torchBtn, LinearLayout.LayoutParams(Ui.dp(this, 72f), -2))
        root.addView(top)

        banner = Ui.text(this, "", 20f, Color.BLACK, true).apply {
            gravity = Gravity.CENTER
            setPadding(pad, Ui.dp(this@InspectActivity, 10f), pad, Ui.dp(this@InspectActivity, 10f))
        }
        root.addView(banner, Ui.fullWidth(pad))

        val stage = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        previewView = PreviewView(this)
        overlay = InspectOverlay(this)
        stage.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        stage.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Ui.PANEL)
        }
        hint = Ui.text(this, "", 14f, Ui.TEXT).apply { setPadding(m, m, m, m) }
        bottom.addView(hint)

        // teaching controls
        teachRow = Ui.row(this)
        addBtn = Ui.button(this, "+ Sağlam örnek ekle (0/${DefectDetector.MAX_SAMPLES})", Ui.AMBER, Color.BLACK) { addSample() }
        teachRow.addView(addBtn, Ui.weighted(m))
        trainBtn = Ui.button(this, "Öğren ✓", Ui.ACCENT, Color.BLACK) { train() }
        teachRow.addView(trainBtn, LinearLayout.LayoutParams(Ui.dp(this, 120f), -2).apply { setMargins(m, m, m, m) })
        bottom.addView(teachRow)

        // inspection controls
        sensRow = Ui.row(this)
        sensLabel = Ui.text(this, "Hassasiyet: orta", 13f, Ui.TEXT)
        sensRow.addView(sensLabel, LinearLayout.LayoutParams(Ui.dp(this, 130f), -2))
        val seek = SeekBar(this).apply {
            max = 100
            progress = 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    // 0 -> threshold x1.6 (relaxed), 100 -> x0.6 (strict)
                    sensitivity = 1.6f - p / 100f
                    sensLabel.text = "Hassasiyet: " + when {
                        p < 25 -> "düşük"
                        p < 60 -> "orta"
                        p < 85 -> "yüksek"
                        else -> "çok yüksek"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        sensRow.addView(seek, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(sensRow)

        inspectRow = Ui.row(this)
        freezeBtn = Ui.button(this, "⏸ Dondur", Ui.CARD, Ui.TEXT) { toggleFreeze() }
        inspectRow.addView(freezeBtn, Ui.weighted(m))
        inspectRow.addView(Ui.button(this, "Yeniden öğret", Ui.CARD, Ui.TEXT) { confirmReset() }, Ui.weighted(m))
        bottom.addView(inspectRow)

        root.addView(bottom)
        setContentView(root)
    }

    private fun showBanner(text: String, bg: Int) {
        runOnUiThread {
            banner.text = text
            banner.background = Ui.rounded(bg, Ui.dp(this, 12f).toFloat())
            banner.setTextColor(if (bg == Ui.CARD) Ui.TEXT else Color.BLACK)
        }
    }

    private fun setTeachingUi(t: Boolean) {
        teaching = t
        teachRow.visibility = if (t) LinearLayout.VISIBLE else LinearLayout.GONE
        inspectRow.visibility = if (t) LinearLayout.GONE else LinearLayout.VISIBLE
        sensRow.visibility = if (t) LinearLayout.GONE else LinearLayout.VISIBLE
        overlay.state = if (t) InspectOverlay.TEACH else InspectOverlay.NONE
        overlay.setHeat(null)
        if (t) {
            showBanner("ÖĞRENME: sağlam parça gösterin", Ui.AMBER)
            hint.text = "1) Kusursuz bir parçayı sarı çerçevenin içine yerleştirin.\n" +
                "2) “Sağlam örnek ekle”ye basın. Parçayı biraz kaydırıp/çevirip ${DefectDetector.MIN_SAMPLES}–${DefectDetector.MAX_SAMPLES} örnek ekleyin.\n" +
                "3) “Öğren”e basın. Arka plan ve ışık sabit kalsın."
            updateAddButton()
        } else {
            showBanner("Parçayı çerçeveye getirin", Ui.CARD)
            hint.text = "Yapay zekâ yalnızca sağlam örneklerden öğrendi. Normalden farklı her bölge kırmızı ile işaretlenir."
        }
    }

    private fun updateAddButton() {
        addBtn.text = "+ Sağlam örnek ekle (${samples.size}/${DefectDetector.MAX_SAMPLES})"
        trainBtn.isEnabled = samples.size >= DefectDetector.MIN_SAMPLES
        trainBtn.alpha = if (trainBtn.isEnabled) 1f else 0.4f
    }

    private fun startCamera() {
        val cam = CameraHelper(this, previewView, ::onFrame) { msg ->
            runOnUiThread { hint.text = msg }
        }
        camera = cam
        cam.start()
        cam.attachPinchZoom(overlay)
    }

    private fun onFrame(frame: Bitmap) {
        val r = overlay.cropRect(frame.width, frame.height)
        val square = Bitmap.createBitmap(frame, r.left, r.top, r.width(), r.height())
        runOnUiThread { overlay.setImageSize(frame.width, frame.height) }
        if (frozen) return
        latestSquare = square
        if (teaching || busy) return
        val m = model ?: return
        val bank = m.bank ?: return
        try {
            val f = m.features(square)
            val res = m.score(f) ?: return
            val thr = bank.threshold * sensitivity
            val avg = synchronized(recent) {
                recent.addLast(res.maxScore)
                while (recent.size > 3) recent.removeFirst()
                recent.sum() / recent.size
            }
            val ratio = avg / thr
            val heat = heatmap(res.map, res.grid, thr)
            runOnUiThread {
                if (frozen) return@runOnUiThread
                overlay.setHeat(heat)
                val pct = (ratio * 100).toInt()
                if (ratio >= 1f) {
                    overlay.state = InspectOverlay.BAD
                    showBanner("✗  KUSUR TESPİT EDİLDİ  ($pct)", Ui.RED)
                } else {
                    overlay.state = InspectOverlay.OK
                    showBanner("✓  SAĞLAM  ($pct)", Ui.GREEN)
                }
                hint.text = "Anomali skoru $pct  (100 ve üzeri = kusur) • analiz ${res.ms} ms\n" +
                    "Kırmızı bölgeler, öğrenilen sağlam parçadan en çok farklı olan yerlerdir."
            }
        } catch (t: Throwable) {
            runOnUiThread { hint.text = "Analiz hatası: ${t.javaClass.simpleName}: ${t.message}" }
        }
    }

    private fun heatmap(map: FloatArray, g: Int, thr: Float): Bitmap {
        val px = IntArray(g * g)
        for (i in px.indices) {
            val v = map[i] / thr
            px[i] = if (v < 0.7f) Color.TRANSPARENT else {
                val t = ((v - 0.7f) / 0.6f).coerceIn(0f, 1f)
                val a = (70 + 150 * t).toInt()
                val gr = (220 * (1f - t)).toInt()
                Color.argb(a, 255, gr, 0)
            }
        }
        return Bitmap.createBitmap(px, g, g, Bitmap.Config.ARGB_8888)
    }

    private fun addSample() {
        val m = model
        val sq = latestSquare
        if (m == null || sq == null) {
            hint.text = "Kamera veya model henüz hazır değil, bir saniye sonra tekrar deneyin."
            return
        }
        if (samples.size >= DefectDetector.MAX_SAMPLES) {
            hint.text = "En fazla ${DefectDetector.MAX_SAMPLES} örnek. Şimdi “Öğren”e basın."
            return
        }
        addBtn.isEnabled = false
        worker.execute {
            try {
                val f = m.features(sq)
                runOnUiThread {
                    samples.add(f)
                    addBtn.isEnabled = true
                    updateAddButton()
                    hint.text = "Örnek ${samples.size} eklendi. " +
                        if (samples.size < DefectDetector.MIN_SAMPLES) "En az ${DefectDetector.MIN_SAMPLES - samples.size} örnek daha ekleyin (parçayı hafifçe kaydırın)."
                        else "İsterseniz birkaç örnek daha ekleyin ya da “Öğren”e basın."
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    addBtn.isEnabled = true
                    hint.text = "Örnek alınamadı: ${t.javaClass.simpleName}: ${t.message}"
                }
            }
        }
    }

    private fun train() {
        val m = model ?: return
        if (samples.size < DefectDetector.MIN_SAMPLES) return
        busy = true
        trainBtn.isEnabled = false
        addBtn.isEnabled = false
        showBanner("Öğreniyor…", Ui.AMBER)
        val copy = ArrayList(samples)
        worker.execute {
            try {
                val t0 = System.currentTimeMillis()
                m.train(copy) { msg -> runOnUiThread { hint.text = msg } }
                runCatching { m.save(bankFile) }
                val secs = (System.currentTimeMillis() - t0) / 1000.0
                runOnUiThread {
                    samples.clear()
                    synchronized(recent) { recent.clear() }
                    busy = false
                    addBtn.isEnabled = true
                    setTeachingUi(false)
                    hint.text = "Öğrenme tamam (${"%.1f".format(secs)} sn, ${m.bank?.count ?: 0} doku parçası hafızada). " +
                        "Şimdi parçaları çerçeveye getirin."
                }
            } catch (t: Throwable) {
                busy = false
                runOnUiThread {
                    addBtn.isEnabled = true
                    updateAddButton()
                    showBanner("Öğrenme başarısız", Ui.RED)
                    hint.text = "${t.javaClass.simpleName}: ${t.message}"
                }
            }
        }
    }

    private fun toggleFreeze() {
        frozen = !frozen
        if (frozen) {
            overlay.setFrozen(latestSquare)
            freezeBtn.text = "▶ Canlı"
        } else {
            overlay.setFrozen(null)
            freezeBtn.text = "⏸ Dondur"
        }
    }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setTitle("Yeniden öğret")
            .setMessage("Öğrenilen sağlam parça silinecek ve baştan örnek toplanacak. Devam edilsin mi?")
            .setPositiveButton("Evet") { _, _ ->
                model?.bank = null
                runCatching { bankFile.delete() }
                samples.clear()
                synchronized(recent) { recent.clear() }
                frozen = false
                overlay.setFrozen(null)
                freezeBtn.text = "⏸ Dondur"
                setTeachingUi(true)
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        camera?.shutdown()
        worker.execute { model?.close() }
        worker.shutdown()
    }
}
