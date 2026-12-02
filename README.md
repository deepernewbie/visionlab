# VisionLab AI — telefonda derin öğrenme demosu

Üç mod:
1. **Nesne Tespiti ve Sayım** — YOLO11n, 80 günlük nesne türü.
2. **Endüstriyel Parça Sayımı** — YOLO-World; nesne listesi `models/vocabulary.txt` dosyasından gelir.
3. **Kusur Tespiti** — ResNet18 + PatchCore; yalnızca sağlam örneklerden öğrenir.

Modeller her derlemede GitHub Actions tarafından üretilir (`tools/export_models.py`) ve APK'nın içine gömülür.
Uygulama internetsiz çalışır.

## Kendi nesnelerinizi eklemek
`models/vocabulary.txt` dosyasına bir satır ekleyin, örn. `blue plastic cap = Mavi kapak`,
`app/build.gradle` içindeki `versionCode` değerini 1 artırın ve yeniden Push yapın.
