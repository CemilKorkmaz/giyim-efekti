# Mimari ve sonraki aşamalar

## Katmanlar

```
┌──────────────────────────── UI (Compose) ────────────────────────────┐
│ HomeScreen   EditorScreen (+ImageCanvas)   ModelDownloads   Benchmark│
└───────────────────────────────┬──────────────────────────────────────┘
                                │ StateFlow<EditorUiState> / fun çağrıları
┌───────────────────────────────▼──────────────────────────────────────┐
│ EditorViewModel                                                      │
│  • pickImage (Dispatchers.IO: kopyala, EXIF, decode)                 │
│  • segmentWithPoint (Dispatchers.Default: engine.prepare + segment)  │
│  • applyCandidate → MaskProcessor → CutoutComposer → Bitmap          │
│  • brush / selectCandidate / export   (hepsi iptal edilebilir job)   │
└──────────┬──────────────────────────────────┬────────────────────────┘
           │ SegmentationEngine (arayüz)      │ image/* (OpenCV + Bitmap)
┌──────────▼──────────────┐        ┌──────────▼─────────────────────────┐
│ MobileSamEngine         │        │ ImageLoader   (decode/EXIF/OOM)    │
│  encoder.onnx           │        │ MaskProcessor (morfoloji, feather)  │
│  decoder.onnx           │        │ CutoutComposer (alfa)              │
│  → ONNX Runtime Mobile  │        │ GallerySaver   (MediaStore)        │
└─────────────────────────┘        └────────────────────────────────────┘
```

* **UI hiçbir model sınıfını tanımaz.** Yeni bir model eklemek = `SegmentationEngine`
  implementasyonu + `EditorViewModel.ensureEngine()` içinde seçim.
* Tüm ağır işler coroutine; ana thread’de yalnızca Compose çizimi var. Uzun iş tek `Job`’da,
  yeni dokunuş gelirse “işlem bitmeden” uyarısı verilir (yarış koşulu yok).
* Maske düzenlemeleri `Mutex` altında; bitmap’ler UI’a immutable snapshot olarak gider.
* Bellek: `MaskProcessor` ara `Mat`’ları `release()` eder; bitmapi tek örnek tutulur
  (`MAX_FULL_EDGE = 4096`), önizleme `inSampleSize` ile küçültülür, OOM yakalanır ve
  bir kademe daha küçültülerek yeniden denenir.

## Aşama 5 için hazırlık (parça-bazlı warp)

`mannequin/Mannequin.kt` dokuz noktayı (`leftShoulder … rightHem`) manken koordinatında tutar.
Tişörtün kendi noktaları (kullanıcı tarafından veya otomatik: maske dışbükey zarfından) aynı
isimlerle çıkarılacak, sonra:

1. **Üçgenleme:** gövde dikdörtgeni 4 üçgen, her kol 2 üçgen (koltuk altı–kol ucu–omuz).
   Böylece kollar gövdeden bağımsız şekillenir; sadece “genişlet/sıkıştır” olmaz.
2. **Piecewise affine:** her üçgen çifti için 2×3 afin matris (`Imgproc.getAffineTransform`),
   `Imgproc.warpAffine` + üçgen maskesi ile harmanlama (OpenCV `Subdiv2D` ile de ince ayar).
3. **Kenar kalitesi:** alfa kanalı 8-bit tutulur, warp sırasında `INTER_LINEAR`,
   birleştirmede önceden çarpılmış alfa (premultiplied) ile hale önlenir.
4. **Katman sırası:** manken gövdesi → tişört → manken ön plan katmanı (`foregroundLayerId`).

Bunlar için sınıf iskeletleri ayrı dosyalarda planlandı: `image/ImageWarper.kt`,
`image/ImageComposer.kt` (Aşama 5–6’da eklenecek; mevcut kesim akışı bozulmayacak).

## Aşama 7 kararı

`docs/model-verification.md` §3. Özet: FASHN Human Parser **ticari kullanıma uygun değil**,
SegFormer-B2 clothes lisansı çelişkili; ticari hedef için kendi ince ayarınız veya
MobileSAM + çoklu nokta akışı önerilir.

## Test stratejisi

* **JVM testleri** (`./gradlew test`): SAM geometrisi (fit, bilinear, eşik) — Android gerektirmez.
* **Masaüstü ikizi** (`scripts/run_onnx_pipeline.py`): Android ile aynı ön/son işleme, aynı ONNX
  dosyaları → maskeyi telefonsuz doğrulama, süre ölçümü.
* **Cihaz testi**: README’deki 6 senaryo; her senaryoda maske kalitesi, süre, bellek
  (Performans ekranı + `adb shell dumpsys meminfo com.cemil.tshirtlab`).
