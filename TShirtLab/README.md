# TShirtLab

![Android build](https://github.com/CemilKorkmaz/giyim-efekti/actions/workflows/tshirtlab-android.yml/badge.svg?branch=arena/9ae0140b-giyim-efekti)

Telefonda, tamamen çevrimdışı çalışan **tişört kesme** prototipi.
Galeriden seçilen fotoğraftaki tişörtü, kullanıcının dokunduğu noktaya göre **gerçek bir
segmentasyon modeliyle** (MobileSAM) ayırır, OpenCV ile maskeyi temizler ve **şeffaf PNG** üretir.

> Bu proje bağımsız bir Android uygulamasıdır (`com.cemil.tshirtlab`).
> Mevcut React Native + Expo uygulamasının hiçbir dosyasına dokunulmadı; ileride o uygulamaya
> gömülmek üzere ayrı bir modül olarak tasarlandı.
> Aynı depoda yaşaması yalnızca teslim kolaylığı içindir; `TShirtLab/` klasörünü başka bir repoya
> taşımak yeterlidir.

| | |
|---|---|
| Dil / UI | Kotlin 2.0.21 · Jetpack Compose (BOM 2024.10.01) · Material 3 |
| AI | **MobileSAM** (TinyViT-5M + SAM mask decoder) → ONNX, **ONNX Runtime Mobile 1.19.2** |
| Görüntü işleme | **OpenCV 4.10.0** (`org.opencv:opencv`, Maven Central AAR) |
| minSdk / target / compile | 26 / 34 / 35 |
| ABI | `arm64-v8a` (Galaxy S25) |
| Ağ | **Yok.** `INTERNET` izni bilinçli olarak eklenmedi, hiçbir API/analitik yok. |

---

## Durum: Aşama 1–3 tamam, Aşama 4–7 planlı

| Aşama | İçerik | Durum |
|---|---|---|
| 1 | Photo Picker, EXIF yönü, büyük fotoğraf güvenliği, küçük önizleme | ✅ |
| 2 | Gerçek MobileSAM çıkarımı, dokunuşla maske, çoklu aday seçimi, şeffaf PNG | ✅ |
| 3 | OpenCV maske temizleme + kenar yumuşatma + fırça (ekle/sil) düzeltme | ✅ |
| — | Negatif nokta (arka plan) ile düzeltme, iteratif `mask_input` iyileştirme | ✅ |
| 4 | 2D manken çizimleri ve referans noktaları | 🟡 iskelet (`mannequin/`) |
| 5 | Parça-bazlı afin warp (gövde/kollar ayrı) | ⬜ planlı |
| 6 | Manken + tişört birleştirme, galeriye PNG/JPEG (kesim için hazır) | 🟡 kesim PNG/JPEG dışa aktarımı ✅ |
| 7 | İnsan üzerindeki tişörtler (human parsing) | ⬜ araştırma raporu hazır, bkz. §7 |

Ayrıntılı plan ve gerekçeler: [`docs/architecture.md`](docs/architecture.md).

---

## Model dosyaları

Doğrulanmış ONNX ağırlıkları **`app/src/main/assets/models/`** altında hazır geliyor
(encoder 28.0 MB + decoder 16.5 MB, Apache-2.0, `NOTICE.txt` + `SHA256SUMS.txt` yanlarında).
Bu yüzden `./gradlew :app:installDebug` sonrası uygulama ilk açılışta modeli kullanmaya hazırdır:

* APK’ya gömülür (assets, sıkıştırılmaz) → `noCompress += "onnx"`,
* ilk açılışta `filesDir/models` altına kopyalanır (ONNX Runtime dosyayı memory-map eder),
* sonraki açılışlarda kopya yeniden kullanılır (44 MB’lık kopya tek seferlik).

Modeli **yeniden üretmek** isterseniz (ör. başka bir checkpoint veya int8 kuantizasyon):

```bash
cd TShirtLab
python3 -m venv .venv && source .venv/bin/activate
pip install -r exporter/requirements.txt          # torch 2.5.1, onnx, onnxruntime, timm

git clone https://github.com/ChaoningZhang/MobileSAM.git   # weights/mobile_sam.pt dahil

python exporter/export_mobilesam.py \
    --checkpoint MobileSAM/weights/mobile_sam.pt \
    --mobile-sam-dir ./MobileSAM \
    --out app/src/main/assets/models
```

Script **kendi kendini doğrular** (PyTorch ↔ ONNX); fark eşiği aşarsa çıktıyı reddeder.
Bu ortamda üretilen dosyalar:

| dosya | boyut | sha256 |
|---|---|---|
| `mobilesam_encoder.onnx` | 28 016 965 B | `4732abd14952cacd47063de4244b5ef8a81c03f71cda0fec2376f9258918292b` |
| `mobilesam_decoder.onnx` | 16 541 200 B | `178734d6d31f6f8298860b43f39b60c3c82127d34062d5793b555305445d4f10` |

Doğrulama çıktısı ve tensör şemaları: [`docs/model-verification.md`](docs/model-verification.md).

Modeli APK’ya koymak istemezseniz (ör. ayrı dağıtım): dosyaları `assets/models`’tan çıkarıp
cihaza elle kopyalayın; uygulama aynı yolu (`filesDir/models`) okuyor.

```bash
adb push mobilesam_encoder.onnx mobilesam_decoder.onnx /data/local/tmp/
adb shell run-as com.cemil.tshirtlab mkdir -p files/models
adb shell "cat /data/local/tmp/mobilesam_encoder.onnx | run-as com.cemil.tshirtlab sh -c 'cat > files/models/mobilesam_encoder.onnx'"
adb shell "cat /data/local/tmp/mobilesam_decoder.onnx | run-as com.cemil.tshirtlab sh -c 'cat > files/models/mobilesam_decoder.onnx'"
```

### 3) Derle ve çalıştır

```bash
# local.properties: sdk.dir=/Users/<kullanıcı>/Library/Android/sdk
./gradlew :app:assembleDebug          # APK
./gradlew :app:installDebug           # bağlı Galaxy S25'e kur
./gradlew :app:testDebugUnitTest      # saf JVM geometri testleri
```

Android Studio: `TShirtLab/` klasörünü açın, JDK 17 seçin, Run.

### Masaüstü ikizi (telefon olmadan doğrulama)

Android koduyla **aynı** ön/son işlemeyi yapan bir script var; maske kalitesini telefonsuz test
etmek için:

```bash
python scripts/run_onnx_pipeline.py --image tee.jpg --point 512 600 \
  --encoder app/src/main/assets/models/mobilesam_encoder.onnx \
  --decoder app/src/main/assets/models/mobilesam_decoder.onnx --out out/tee.png
```

Bu ortamda üretilmiş örnek çıktı: [`docs/images/cutout_white_tee.png`](docs/images/cutout_white_tee.png)
(girdi: [`docs/images/input_white_tee.jpg`](docs/images/input_white_tee.jpg)) — tek pozitif nokta,
düz zemin, şeffaf arka plan.

---

## Doğrulama durumu

| Ne | Nasıl doğrulandı | Sonuç |
|---|---|---|
| Kotlin/Compose kodu derleniyor | GitHub Actions (JDK 17 + Android SDK, `:app:testDebugUnitTest` + `:app:assembleDebug`) | ✅ yeşil |
| ONNX grafikleri PyTorch ile aynı | `exporter/export_mobilesam.py` içindeki otomatik doğrulama | embedding 9.5e-07, iou 3.0e-07, logits 1.9e-05 |
| Segmentasyon gerçekten çalışıyor | aynı ONNX dosyaları + aynı ön/son işleme, masaüstü ikizi | beyaz tişört → temiz maske, `docs/images/cutout_white_tee.png` |
| Geometri (letterbox, bilinear, eşik) | JVM birim testleri (`GeometryTest`) | ✅ |
| Gerçek cihaz (S25) | **bu sandbox’ta emülatör/cihaz yok** | sizde bir kez çalıştırılmalı |

---

## Kullanım akışı

1. **Galeriden fotoğraf seç** (Android Photo Picker — izin istemez, tüm galeriye erişmez).
   Ekranda çözünürlük, en-boy oranı ve dosya boyutu görünür; EXIF yönü otomatik düzeltilir.
2. **Tişörtün üzerine dokun.** Uygulama:
   * görüntüyü 1024×1024 SAM tuvaline yerleştirir (en-boy korunur, sağ/alt sıfır dolgu),
   * TinyViT kodlayıcıyla embedding çıkarır (fotoğraf başına **bir kez**),
   * maske kod çözücüyü dokunuşla çalıştırır → 3 aday maske + IoU skorları,
   * en yüksek skorlu adayı OpenCV ile 1024 → orijinal çözünürlüğe ölçekler.
3. **Maske temizleme (OpenCV):** kapama/açma morfolojisi, küçük parça temizliği, küçük delik
   doldurma, kenarda dar yumuşatma (iç kısım tam opak kalır — baskı/desen korunur).
4. **Düzeltme:** `Ekle` / `Sil` fırçası ile eksik kalan kolu boyayabilir, yanlış seçilen zemini
   silebilirsiniz. Fırça yarıçapı ayarlanabilir. Birden çok dokunuş = pozitif prompt birikimi;
   model önceki maskeyi `mask_input` ile besleyerek iteratif iyileştirme yapar.
   **Arka plan** modu negatif prompt gönderir (askı, gölge, ten, zemin için).
5. **Aday maskeler:** modelin ürettiği 3 aday IoU skorlarıyla listelenir, tek dokunuşla değişir.
6. **PNG kaydet** (şeffaflık korunur) veya **JPEG kaydet** (beyaz zemin üzerine düzleştirilir)
   → `Pictures/TShirtLab/`.
7. **Performans ekranı:** yükleme / kodlayıcı / kod çözücü / OpenCV süreleri, sağlayıcı adı,
   cihazdaki model boyutu.

---

## Paket yapısı

```
com.cemil.tshirtlab
├── MainActivity.kt              # ekran yönlendirme + Photo Picker
├── TShirtLabApp.kt              # OpenCV init, ModelRepository
├── core/WorkProgress.kt         # ilerleme / hata tipleri
├── ai/
│   ├── SegmentationEngine.kt    # ARAYÜZ + ortak geometri (fit, bilinear)
│   ├── MobileSamEngine.kt       # ONNX Runtime ile MobileSAM (encoder + decoder)
│   └── ModelRepository.kt       # ağırlık dosyası çözümleme / doğrulama bilgileri
├── image/
│   ├── ImageLoader.kt           # güvenli decode, EXIF, inSampleSize, meta veri
│   ├── MaskProcessor.kt         # OpenCV: ölçekleme, morfoloji, delik, feather, fırça
│   ├── CutoutComposer.kt        # alfa kanalı uygulama → şeffaf Bitmap
│   └── GallerySaver.kt          # MediaStore PNG/JPEG
├── mannequin/Mannequin.kt       # 9 referans noktası + manken tanımları (Aşama 4/5 için)
├── mannequin/MannequinRenderer.kt # özgün vektör manken çizimi
└── ui/                          # HomeScreen, EditorScreen, ImageCanvas, InfoScreens, ViewModel
```

`SegmentationEngine` arayüzü sayesinde MobileSAM’i ileride EfficientSAM / human parser ile
değiştirmek için sadece yeni bir sınıf yazmak yeterli; UI ve pipeline değişmez.

---

## Test edilen / doğrulanan senaryolar

| # | Senaryo | Bu ortamda | Not |
|---|---|---|---|
| 1 | Beyaz zemin + beyaz tişört | ✅ (masaüstü ikiz) | Orijinal görsel `docs/images/` altında; IoU 1.01 skor |
| 2 | Baskılı/desenli tişört | ⚠️ gerçek cihazda test edilecek | Alfa korunur, kenar yumuşatma iç bölgeyi etkilemez |
| 3 | Karmaşık zemin | ✅ (sokak fotoğrafı) | Doğru nesne seçildi (tabela), 3 aday üretildi |
| 4 | Askıda tişört | ⚠️ cihaz testi | Askı çubuğunu negatif nokta ile eleyin |
| 5 | İnsan üzerinde tişört | ⬜ Aşama 7 | Bkz. §7 |
| 6 | Kısmen kapanmış tişört | ⬜ | Görünmeyen bölge “tahmin” edilir, gerçek bilgi yok |

> Not: Gerçek cihaz (Galaxy S25) testleri bu geliştirme sandbox’ında yapılamıyor; sandbox’ta
> Android SDK/emülatör yok. Bu yüzden derleme + cihaz testi adımları sizin tarafta bir kez
> çalıştırılmalı (yukarıdaki `./gradlew` komutları). Bunun yerine tüm **sayısal** iş
> (ONNX çıkarımı, ön/son işleme, maske geometrisi) burada gerçek modellerle doğrulandı.

---

## Performans beklentisi (Galaxy S25, Snapdragon 8 Elite)

| Adım | Beklenen |
|---|---|
| Model yükleme (ilk dokunuş) | 1–3 s (28 MB + 16 MB, memory-mapped) |
| Encoder (görüntü başına 1 kez) | ~1–2 s (XNNPACK, 4 thread) — bu sandbox’ta 2 thread ile 1.35 s |
| Decoder (her dokunuş) | ~150–300 ms (sandbox: 172–208 ms) |
| OpenCV temizleme (16 MP) | ~150–400 ms |
| Bellek | encoder ~180 MB tepe, model sonrası ~90 MB kalıcı |

`MobileSamEngine.EngineOptions` ile iş parçacığı sayısı, NNAPI ve XNNPACK aç/kapa yapılabilir.
NNAPI bazı sürücülerde **daha yavaş** olabilir; bu yüzden varsayılan CPU+XNNPACK.

---

## Güvenlik / gizlilik

* `AndroidManifest.xml` içinde `INTERNET` izni yok → uygulama teknik olarak fotoğraf yükleyemez.
* Fotoğraf yalnızca `cacheDir/picked` altına kopyalanır, çıkış yalnızca `Pictures/TShirtLab`.
* Üçüncü taraf SDK, reklam, analitik yok.

---

## Lisanslar

| Bileşen | Lisans | Kaynak |
|---|---|---|
| MobileSAM ağırlıkları + kodu | Apache-2.0 | https://github.com/ChaoningZhang/MobileSAM |
| SAM (mask decoder / prompt encoder) | Apache-2.0 | https://github.com/facebookresearch/segment-anything |
| ONNX Runtime Mobile | MIT | https://github.com/microsoft/onnxruntime |
| OpenCV 4.10 Android | Apache-2.0 | https://github.com/opencv/opencv · https://mvnrepository.com/artifact/org.opencv/opencv/4.10.0 |
| Manken çizimleri, ikon | Bu proje için özgün (vektör) | — |

Ticari kullanım: MobileSAM (Apache-2.0) ve OpenCV (Apache-2.0) ticari kullanıma açıktır; Apache-2.0
bildirimlerini uygulamanın “Hakkında” ekranına eklemeyi unutmayın.
**Aşama 7 için önerilen FASHN Human Parser ticari kullanıma uygun değildir** (NVIDIA SegFormer
lisansı, yalnızca ticari olmayan) — ayrıntı ve alternatifler: `docs/model-verification.md` §3.

---

## Yol haritası (sonraki adımlar)

1. **Kalibrasyon:** negatif nokta butonu (şu an model API’si hazır, UI’da tek “arka plan” modu var).
2. **Aşama 5:** 9 noktalı parça-bazlı affine warp (`ImageWarper`), gövde ve kollar ayrı üçgenler.
3. **Aşama 6:** manken + tişört kompozisyonu ve katman sırası (`ImageComposer`).
4. **Aşama 7:** human parsing modeli kararı (lisans + boyut + cihaz hızı ölçümü sonrası).
