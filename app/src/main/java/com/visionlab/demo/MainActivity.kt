package com.visionlab.demo

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity

class MainActivity : ComponentActivity() {

    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.BG
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@MainActivity, 18f)
            setPadding(p, Ui.dp(this@MainActivity, 28f), p, p)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            addView(content)
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        content.removeAllViews()
        val gap = Ui.dp(this, 6f)

        content.addView(Ui.text(this, "VisionLab AI", 30f, Ui.TEXT, true))
        content.addView(Ui.text(this, "Telefonda çalışan derin öğrenme ile görüntü işleme", 15f, Ui.ACCENT))
        content.addView(Ui.text(this,
            "İnternet gerekmez • Görüntü cihazdan çıkmaz • ONNX Runtime ile cihaz üzerinde çıkarım",
            12f, Ui.SUB).apply { setPadding(0, gap, 0, Ui.dp(this@MainActivity, 18f)) })

        CrashReporter.read(this)?.let { crash ->
            val box = card(Ui.RED)
            box.addView(Ui.text(this, "Son çalıştırmada uygulama kapandı", 15f, Color.WHITE, true))
            box.addView(Ui.text(this, crash.take(1800), 11f, Color.WHITE).apply { setTextIsSelectable(true) })
            box.addView(Ui.button(this, "Temizle", Color.WHITE, Color.BLACK) {
                CrashReporter.clear(this); render()
            }, Ui.fullWidth(gap))
            content.addView(box, Ui.fullWidth(0).apply { bottomMargin = Ui.dp(this@MainActivity, 14f) })
        }

        val hasGeneral = ModelStore.exists(this, ModelStore.GENERAL)
        val hasIndustrial = ModelStore.exists(this, ModelStore.INDUSTRIAL)
        val hasDefect = ModelStore.exists(this, ModelStore.DEFECT)

        feature(
            "1 • Nesne Tespiti ve Sayım",
            "Kameradaki nesneleri bulur, kutular ve sayar. 80 günlük nesne türü (insan, şişe, bardak, telefon, araç…).",
            Ui.ACCENT, hasGeneral
        ) { openDetect(ModelStore.GENERAL) }

        feature(
            "2 • Endüstriyel Parça Sayımı",
            "Madeni para, vida, somun, pul, dişli, kutu, palet, baret… Listeyi siz belirlersiniz (models/vocabulary.txt).",
            Ui.BLUE, hasIndustrial
        ) { openDetect(ModelStore.INDUSTRIAL) }

        feature(
            "3 • Kusur Tespiti (Anomali)",
            "3–6 sağlam parça gösterin; yapay zekâ çizik, leke, eksik veya fazla parçayı kırmızı ile işaretler. Kusurlu örnek gerekmez.",
            Ui.AMBER, hasDefect
        ) { startActivity(Intent(this, InspectActivity::class.java)) }

        content.addView(Ui.button(this, "Sunum rehberi — müşteriye ne gösterilir?", Ui.CARD, Ui.TEXT) {
            showGuide()
        }, Ui.fullWidth(0).apply { topMargin = Ui.dp(this@MainActivity, 10f) })

        // model status
        val st = card(Ui.PANEL)
        st.addView(Ui.text(this, "Yüklü yapay zekâ modelleri", 14f, Ui.TEXT, true))
        st.addView(modelLine(ModelStore.GENERAL, "YOLO11n — genel nesne tespiti"))
        st.addView(modelLine(ModelStore.INDUSTRIAL, "YOLO-World v2 — açık sözlüklü tespit"))
        st.addView(modelLine(ModelStore.DEFECT, "ResNet18 + PatchCore — denetimsiz kusur tespiti"))
        st.addView(Ui.text(this, "İşlemci çekirdeği: ${Runtime.getRuntime().availableProcessors()} • çıkarım iş parçacığı: ${ModelStore.threads()}",
            11f, Ui.SUB).apply { setPadding(0, gap, 0, 0) })
        content.addView(st, Ui.fullWidth(0).apply { topMargin = Ui.dp(this@MainActivity, 14f) })
    }

    private fun card(bg: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this@MainActivity, 14f)
        setPadding(p, p, p, p)
        background = Ui.rounded(bg, Ui.dp(this@MainActivity, 16f).toFloat())
    }

    private fun feature(title: String, body: String, color: Int, available: Boolean, open: () -> Unit) {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@MainActivity, 16f)
            setPadding(p, p, p, p)
            background = Ui.rounded(Ui.CARD, Ui.dp(this@MainActivity, 16f).toFloat(), Ui.dp(this@MainActivity, 2f), color)
            alpha = if (available) 1f else 0.5f
            isClickable = true
            setOnClickListener {
                if (available) open() else AlertDialog.Builder(this@MainActivity)
                    .setTitle("Model bu sürümde yok")
                    .setMessage("Bu model derleme sırasında üretilemedi. GitHub Actions kaydında ilgili “Export … model” adımının çıktısını kopyalayıp gönderin.")
                    .setPositiveButton("Tamam", null).show()
            }
        }
        c.addView(Ui.text(this, title, 18f, color, true))
        c.addView(Ui.text(this, body, 14f, Ui.TEXT).apply { setPadding(0, Ui.dp(this@MainActivity, 6f), 0, 0) })
        if (!available) c.addView(Ui.text(this, "Model bulunamadı", 12f, Ui.RED))
        content.addView(c, Ui.fullWidth(0).apply { bottomMargin = Ui.dp(this@MainActivity, 12f) })
    }

    private fun modelLine(name: String, title: String): TextView {
        val ok = ModelStore.exists(this, name)
        val meta = ModelStore.metaOrNull(this, name)
        val classes = meta?.optJSONArray("names")?.length()
        val extra = listOfNotNull(
            ModelStore.sizeMb(this, name).takeIf { ok && it.isNotEmpty() },
            classes?.let { "$it sınıf" }
        ).joinToString(" • ")
        return Ui.text(this, (if (ok) "✓ " else "✗ ") + title + (if (extra.isNotEmpty()) "  ($extra)" else ""),
            13f, if (ok) Ui.TEXT else Ui.RED).apply {
            setPadding(0, Ui.dp(this@MainActivity, 6f), 0, 0)
        }
    }

    private fun openDetect(model: String) {
        startActivity(Intent(this, DetectActivity::class.java).putExtra(DetectActivity.EXTRA_MODEL, model))
    }

    private fun showGuide() {
        val text = """
SUNUM AKIŞI (10 dakika)

1) Açılış cümlesi
“Bu uygulamadaki yapay zekâ tamamen telefonun içinde çalışıyor. İnternet yok, bulut yok, görüntü hiçbir yere gönderilmiyor. Aynı yazılım hattaki bir endüstriyel kamerada veya küçük bir PC'de de çalışır.”

2) Nesne Tespiti (genel model)
• Masaya bardak, şişe, telefon, makas gibi birkaç nesne koyun.
• Kamerayı tutun: her nesne kutulanır, sağ üstte toplam sayı görünür.
• “Nesne seç” ile sadece şişeleri seçin → sadece şişeler sayılır.
• “Etiketler” moduna geçin → her kutuda nesne adı ve güven yüzdesi görünür.

3) Parça Sayımı (endüstriyel model)
• Masaya 10–30 madeni para veya vida/somun dökün, düz ve iyi ışıklı bir zemin seçin.
• “Nesne seç” → yalnızca “Madeni para” işaretleyin.
• “Dondur ve say”a basın: her parça numaralanır. Elle saymaya göre hızı gösterin.
• Sayı eksikse “Güven eşiği”ni biraz düşürün; fazla ise yükseltin. Kamera 25–40 cm yukarıda olsun.
• Konuşma noktası: “Listeye yeni bir parça adı yazmak yeterli; yeniden eğitim gerekmiyor.”

4) Kusur Tespiti — en etkileyici kısım
• Düz bir zemin üzerine sağlam bir parça koyun (ör. temiz bir kart, metal pul, kapak, beyaz kâğıt).
• 3–6 kez “Sağlam örnek ekle” (her seferinde parçayı hafifçe kaydırın), sonra “Öğren”.
• Şimdi kusurlu hâlini gösterin: kâğıda kalemle çizik/leke yapın, parçaya bant yapıştırın, yanına bir vida koyun.
• Kusurlu bölge kırmızı yanar, üstte “KUSUR TESPİT EDİLDİ” yazar.
• Konuşma noktası: “Model hiç kusurlu örnek görmedi. Sadece sağlam ürünü öğrendi ve normalden sapan her şeyi yakalıyor. Fabrikada kusurlu numune toplamak zor olduğu için bu yaklaşım çok değerli.”

PÜF NOKTALARI
• Işık sabit olsun; gerekirse üstteki “Işık” düğmesiyle flaşı açın.
• Kusur testinde arka plan ve mesafe, öğrenme sırasındakiyle aynı kalsın.
• İki parmakla yakınlaştırabilirsiniz.
• Sağlam parça yanlışlıkla kırmızı çıkıyorsa “Hassasiyet”i düşürün.

TEKNİK ÖZET (soru gelirse)
• Nesne tespiti: YOLO11n (COCO veri seti, 80 sınıf), 640×640 giriş.
• Açık sözlüklü tespit: YOLO-World v2 — metinle tarif edilen nesneleri bulur; sınıf listesi derleme sırasında CLIP metin kodlayıcısıyla modele gömülür.
• Kusur tespiti: ImageNet ile eğitilmiş ResNet18'in ara katman öznitelikleri + PatchCore tarzı en yakın komşu hafıza bankası (denetimsiz anomali tespiti). Eşik, sağlam örneklerle otomatik kalibre edilir.
• Çalışma ortamı: ONNX Runtime (Android, CPU). Aynı ONNX modelleri Windows/Linux sunucuda, Jetson'da veya endüstriyel PC'de değişmeden çalışır.
• Gerçek projede: müşterinin kendi parçalarıyla birkaç yüz etiketli görüntü toplanıp model ince ayarlanır; doğruluk bu demodakinden belirgin şekilde yükselir.
""".trimIndent()
        val tv = Ui.text(this, text, 14f, Ui.TEXT).apply {
            val p = Ui.dp(this@MainActivity, 18f)
            setPadding(p, p, p, p)
            setTextIsSelectable(true)
        }
        val sv = ScrollView(this).apply { addView(tv) }
        AlertDialog.Builder(this)
            .setTitle("Sunum rehberi")
            .setView(sv)
            .setPositiveButton("Kapat", null)
            .show()
    }
}
