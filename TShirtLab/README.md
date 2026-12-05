# TShirtLab

![Android build](https://github.com/CemilKorkmaz/giyim-efekti/actions/workflows/tshirtlab-android.yml/badge.svg?branch=arena/9ae0140b-giyim-efekti)
![Device test](https://github.com/CemilKorkmaz/giyim-efekti/actions/workflows/tshirtlab-device.yml/badge.svg?branch=arena/9ae0140b-giyim-efekti)

## 📲 Kurulabilir APK (indirmek için)

**[TShirtLab-v0.5.0-debug.apk](https://github.com/CemilKorkmaz/giyim-efekti/releases/download/tshirtlab-v0.5.0/TShirtLab-v0.5.0-debug.apk)** — `arm64-v8a`, Android 8.0+,
debug imzalı. Modeller **APK'nın içinde** (ilk açılışta indirme yok, tamamen çevrimdışı):
`parsing_lip_qdq.onnx` (67.2 MB, gerçek insan ayrıştırma) + MobileSAM (44.5 MB, düz ürün fotoğrafı için).
APK 169,618,381 B, sha256 `0d667d0618961aa380eeb5ef64779da996b1a1148971caa942fd7ac323ca68d8`.
Yayınlanan dosyadan `unzip -l` ile doğrulandı: `assets/models/parsing_lip_qdq.onnx` 67,247,236 B,
`mobilesam_encoder.onnx` 28,016,965 B, `mobilesam_decoder.onnx` 16,541,200 B, `lib/arm64-v8a/libonnxruntime.so`.

**v0.5.0 neyi değiştirdi:** artık giyilmiş tişörtü **yüzde/sezgi ile değil, 20 sınıflı gerçek bir
insan ayrıştırma modeliyle** ayırıyor. Model kumaşı, teni, saçı, yüzü, kolları, pantolonu ayrı
sınıflar olarak tanıyor; cutout'a yalnızca `upper-clothes` sınıfı giriyor. "Tişörtün üzerine dokun"
adımı kalktı: **"Tişörtü otomatik ayır"** düğmesi yeterli.
Cihazda (emülatör) üretilen gerçek cutout ve ölçümler:
[`docs/quality-tests/worn-facebook-tee/`](docs/quality-tests/worn-facebook-tee/report.md).

> ⚠️ Dürüst sınırlar: (1) APK emülatörde test edildi, **gerçek Galaxy S25'te henüz denenmedi**;
> (2) yalnızca **bir** giyilmiş fotoğraf uçtan uca doğrulandı — 20 fotoğraflı kalite matrisi ve elle
> doğrulanmış referans maskeler **henüz yok**, bu yüzden hiçbir yerde IoU/doğruluk iddiası
> yazmıyor; (3) emülatörde iki geçişli ayrıştırma ~15–18 s (XNNPACK bu modelde kullanılamıyor),
> telefonda yeniden ölçülmeli.

Eski sürümler (karşılaştırma için duruyor):
[v0.4.0](https://github.com/CemilKorkmaz/giyim-efekti/releases/download/tshirtlab-v0.4.0/TShirtLab-v0.4.0-debug.apk),
[v0.3.0](https://github.com/CemilKorkmaz/giyim-efekti/releases/download/tshirtlab-v0.3.0/TShirtLab-v0.3.0-debug.apk)
(102,213,694 B, sha256 `dd83f113ef80407b6868a0a26ec3dcf4643ccfbd9415e491dba2ea802c32561c`).

> ⚠️ Bu APK bir **emülatörde/CI'da** derlenip test edildi. **Gerçek Galaxy S25'te henüz denenmedi** —
> bu ortamda fiziksel cihaz yok. Kurulum ve akış testini kendinizin yapması gerekiyor.
> Debug imzalı olduğu için Play Store'a yüklenmez.

Telefonda, tamamen çevrimdışı çalışan **tişört kesme** prototipi.
Galeriden seçilen fotoğraftaki tişörtü **gerçek bir insan ayrıştırma modeliyle** (SCHP/LIP, 20 sınıf)
ayırır, bileşen/delik düzeltmesinden geçirir ve yalnızca kumaşı içeren **şeffaf PNG** üretir.
Düz ürün fotoğrafları için promptable segmentasyon (MobileSAM) yolu korunuyor.

İki motor birbirinden bağımsız ve UI bilmiyor (`engine/`):
`GarmentExtractionEngine` (fotoğraf → cutout + maske + bbox + kalite) ve `GarmentFittingEngine`
(girdisi **yalnızca** onaylanmış cutout; orijinal insan fotoğrafını alması API düzeyinde imkânsız).

> Bu proje bağımsız bir Android uygulamasıdır (`com.cemil.tshirtlab`).
> Mevcut React Native + Expo uygulamasının hiçbir dosyasına dokunulmadı; ileride o uygulamaya
> gömülmek üzere ayrı bir modül olarak tasarlandı.
> Aynı depoda yaşaması yalnızca teslim kolaylığı içindir; `TShirtLab/` klasörünü başka bir repoya
> taşımak yeterlidir.

| | |
|---|---|
| Dil / UI | Kotlin 2.0.21 · Jetpack Compose (BOM 2024.10.01) · Material 3 |
| AI | **SCHP/LIP insan ayrıştırma** (INT8 QDQ ONNX, 20 sınıf) + düz ürün için **MobileSAM** · **ONNX Runtime Mobile 1.19.2** |
| Görüntü işleme | **OpenCV 4.10.0** (`org.opencv:opencv`, Maven Central AAR) |
| minSdk / target / compile | 26 / 34 / 35 |
| ABI | `arm64-v8a` (Galaxy S25) |
| Ağ | **Yok.** `INTERNET` izni bilinçli olarak eklenmedi, hiçbir API/analitik yok. |

---

## Durum: Aşama 1–6 tamam, Aşama 7 planlı

| Aşama | İçerik | Durum |
|---|---|---|
| 1 | Photo Picker, EXIF yönü, büyük fotoğraf güvenliği, küçük önizleme | ✅ |
| 2 | Gerçek MobileSAM çıkarımı, dokunuşla maske, çoklu aday seçimi, şeffaf PNG | ✅ |
| 3 | OpenCV maske temizleme + kenar yumuşatma + fırça (ekle/sil) düzeltme | ✅ |
| — | Negatif nokta (arka plan) ile düzeltme, iteratif `mask_input` iyileştirme | ✅ |
| 4 | **6 gövde tipi 2D manken** (3 erkek / 3 kadın), vektörel, ek doku dosyası yok | ✅ `mannequin/` |
| 5 | **Parça-bazlı afin warp**: 11 köşe / 9 üçgen mesh, gövde ve iki kol ayrı | ✅ `image/MeshWarper` |
| 6 | **Manken + tişört birleştirme** (kollar önde katman), PNG/JPEG dışa aktarım | ✅ `ui/FitScreen` |
| 7 | İnsan üzerindeki tişörtler (human parsing) | ✅ v0.5.0: gerçek parser, iki geçişli çıkarım, cihazda doğrulandı |

### Aşama 4–6: mankene yerleştirme

1. Kesimi beğendikten sonra editörün altındaki **“Mankene yerleştir →”** düğmesi.
2. **Manken seç** (6 gövde tipi; vektörel olarak çizilir, `MannequinRenderer`).
3. Ekranda 9 referans noktası var: sol/sağ omuz, sol/sağ koltukaltı, boyun, etek, iki kol ucu.
   Bunlar **otomatik olarak** kesimin alfa siluetinden tahmin edilir (`LandmarkEstimator`) ama
   hepsi parmakla sürüklenebilir — doğru sonuç için asıl kontrol sizde.
4. Hedef (manken) noktaları da ayrı sekmede düzenlenebilir; “sıfırla” ilk tahmine döner.
5. `MeshWarper` her üçgeni ayrı afin dönüşümle eşler; dikişler yumuşak alfa maskesiyle
   gizlenir (desen/kalıp korunur, orijinal görüntü **hiç değiştirilmez** — tüm dönüşümler
   kopyalar üzerinde).
6. Kollar gövdenin **önünde** çizilir (`MannequinRenderer.renderForeground`), tişört arkasında
   kalması gereken kısımlar gövde katmanında.
7. **PNG (şeffaf) / JPEG** olarak galeriye kaydedilir.

#### Gerçek çıktılar (emülatörde üretildi, uydurma değil)

Aşağıdaki PNG'ler CI emülatöründe **uygulamanın kendisi tarafından** üretildi
(`.tools.PreviewToolActivity`, gerçek MobileSAM kesimi + gerçek warp) ve
[`docs/device-preview/`](docs/device-preview) altına alındı:

| | |
|---|---|
| ![kesim](docs/device-preview/cutout_sample.png) | Gerçek segmentasyon çıktısı (şeffaf PNG) |
| ![şablon](docs/device-preview/fit_m_regular_template.png) | Tişört şablon noktalarıyla warped |
| ![tahmin](docs/device-preview/fit_m_regular_estimated.png) | Alfadan **otomatik tahmin edilen** noktalarla warped |

Görüldüğü gibi otomatik tahmin koltuk altında dikiş artığı bırakıyor — bu yüzden 9 nokta
sürüklenebilir; şablon sonucu düzgün. 6 mankenin tamamı: `docs/device-preview/mannequin_*.png`.

Ayrıntılı plan ve gerekçeler: [`docs/architecture.md`](docs/architecture.md).

---

## Model dosyaları

**İki model** kullanılıyor:

| dosya | boyut | ne için | lisans |
|---|---|---|---|
| `parsing_lip_qdq.onnx` | 67.2 MB | **giyilmiş** tişört: SCHP/LIP insan ayrıştırma, 20 sınıf, INT8 QDQ | kod MIT (Peike Li); ağırlıkların LIP veri seti akademik amaçlı — [`docs/model-verification.md`](docs/model-verification.md) |
| `mobilesam_encoder.onnx` + `mobilesam_decoder.onnx` | 28.0 + 16.5 MB | **düz/askıdaki** ürün: promptable segmentasyon | Apache-2.0 |

Ayrıştırma modeli depoya **commit edilmez** (67 MB): CI onu `models-v0.5.0` release'inden indirip
APK'ya gömer. Yerelde derlemek için:

```bash
curl -L -o TShirtLab/app/src/main/assets/models/parsing_lip_qdq.onnx \
  https://github.com/CemilKorkmaz/giyim-efekti/releases/download/models-v0.5.0/parsing_lip_qdq.onnx
# sha256: 3edc6f37e70692cb3c5cf69fdc099e6dba7f19cc7de5e4602ddbe690560763e0
```

Yeniden üretmek için `research/quantize_qdq.py` (gerçek fotoğraflarla kalibrasyon, QDQ biçimi —
`quantize_dynamic` **kullanılamaz**, Android'de `ConvInteger` desteklenmiyor) ve
`research/human_parsing/dump_reference.py` (Kotlin↔Python eşdeğerlik fiksleri).

MobileSAM ağırlıkları **`app/src/main/assets/models/`** altında hazır geliyor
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
| Kotlin/Compose kodu derleniyor | GitHub Actions (JDK 17 + Android SDK, `:app:processDebugResources` + `:app:testDebugUnitTest` + `:app:assembleDebug`) | ✅ yeşil |
| APK gerçekten kurulabilir | emülatörde `adb install` + `SelfTestActivity` (gerçek MobileSAM → alfa → warp → kompozit → bellek) | raporda, bkz. aşağıdaki tablo |
| APK offline çalışır | APK içeriği denetlenir: `assets/models/*.onnx` + `lib/arm64-v8a/libonnxruntime.so` + `libopencv_java4.so` | ✅ yayınlanan APK'da mevcut |
| ONNX grafikleri PyTorch ile aynı | `exporter/export_mobilesam.py` içindeki otomatik doğrulama | embedding 9.5e-07, iou 3.0e-07, logits 1.9e-05 |
| Segmentasyon gerçekten çalışıyor | aynı ONNX dosyaları + aynı ön/son işleme, masaüstü ikizi | beyaz tişört → temiz maske, `docs/images/cutout_white_tee.png` |
| Geometri (letterbox, bilinear, eşik) | JVM birim testleri (`GeometryTest`) | ✅ |
| Warp mesh matematiği | `MeshTest` (11 JVM testi: mesh alanları, tepe kullanımı, afin çözüm, dejenere üçgen) | ✅ |
| Gerçek cihaz (S25) | **bu ortamda fiziksel cihaz yok** (emülatör ≠ S25) | sizde bir kez çalıştırılmalı |
| Emülatör (x86_64, API 33) | `adb install` + `SelfTestActivity` | ✅ `TAMAM`: model 44 MB yüklendi, maske %49.4 saydam, warp+kompozisyon 30–92 ms |
| Aynı APK'nın Release'e yüklenmesi | `gh release view` + SHA256 | ✅ 102 MB APK + `.sha256` yayında |

Emülatörde ölçülen süreler **bilgi amaçlıdır**: yazılım GPU'lu emülatörde encoder ~12.5 s
sürüyor; S25'te NPU/CPU ile çok daha hızlı olması beklenir ama bu **ölçülmedi**.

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

**Giyilmiş tişört akışı (v0.5.0, dokunuş yok):**

1. Fotoğrafı seç → **"Giymiş (üzerinde)"** modu zaten seçili.
2. **"Tişörtü otomatik ayır"**. Model önce tüm fotoğrafı ayrıştırıp kişiyi bulur, sonra kişiyi
   kırpıp 473×473 girişte yeniden ayrıştırır (iki geçiş).
3. Yalnızca `upper-clothes` sınıfı cutout'a girer; bileşenler gövde üzerinden seçilir (arkadaki
   kanepe/poster gibi benzer lekeler atılır), kumaş içindeki delikler doldurulur.
4. Kalite raporu dürüst: alan çok küçük/büyük, güven <0.55, maskede yüz baskın, elbise, ceket
   katmanı → uyarı; uyarı varsa **manken adımına geçilmez**.
5. Gerekirse fırça ile küçük düzeltme → **Mankene yerleştir**.

---

## Paket yapısı

```
com.cemil.tshirtlab
├── MainActivity.kt              # ekran yönlendirme + Photo Picker
├── TShirtLabApp.kt              # OpenCV init, ModelRepository
├── core/WorkProgress.kt         # ilerleme / hata tipleri
├── engine/
│   ├── GarmentExtractionEngine.kt  # AŞAMA 1 (UI'siz): foto → cutout + maske + bbox + kalite
│   └── GarmentFittingEngine.kt     # AŞAMA 2 (UI'siz): YALNIZCA onaylı cutout → manken
├── ai/
│   ├── SegmentationEngine.kt    # ARAYÜZ + ortak geometri (fit, bilinear)
│   ├── HumanParsingEngine.kt    # SCHP/LIP ONNX: iki geçişli insan ayrıştırma
│   ├── GarmentMaskBuilder.kt    # maske son işleme (JVM testli, Android tipi yok)
│   ├── MobileSamEngine.kt       # ONNX Runtime ile MobileSAM (encoder + decoder)
│   └── ModelRepository.kt       # ağırlık dosyası çözümleme / doğrulama bilgileri
├── image/
│   ├── ImageLoader.kt           # güvenli decode, EXIF, inSampleSize, meta veri
│   ├── MaskProcessor.kt         # OpenCV: ölçekleme, morfoloji, delik, feather, fırça
│   ├── CutoutComposer.kt        # alfa kanalı uygulama → şeffaf Bitmap
│   ├── AffineSolver.kt          # 3 noktadan afin matris (saf Kotlin, JVM testli)
│   ├── MeshWarper.kt            # parça-bazlı warp: üçgen crop → afin → dikilen alfa
│   ├── ImageComposer.kt         # gövde + tişört + ön plan katmanları, gölge
│   └── GallerySaver.kt          # MediaStore PNG/JPEG
├── mannequin/
│   ├── Mannequin.kt             # 9 referans noktası, 6 gövde profili
│   ├── MannequinRenderer.kt     # özgün vektör manken çizimi (gövde / ön plan)
│   ├── TeeShape.kt              # 9 kullanıcı noktası + etiketler
│   ├── GarmentShape.kt          # 13 kontrol noktası (9 açık + kol ağzı/bel türetilmiş)
│   ├── GarmentPlacer.kt         # dokuyu bozmayan benzerlik yerleştirmesi
│   ├── LandmarkEstimator.kt     # siluetten geometri tabanlı otomatik noktalar
│   ├── TeeMesh.kt               # 11 köşe, 9 üçgen (gövde 5, her kol 2)
│   ├── LandmarkEstimator.kt     # alfadan otomatik başlangıç tahmini
│   └── MannequinPreview.kt      # galeri küçük resimleri
├── ui/
│   ├── EditorScreen.kt / ImageCanvas.kt / BrushCanvas(HandleCanvas).kt
│   ├── FitScreen.kt             # manken seçimi + 9 noktalı düzenleyici + warp
│   ├── HandleCanvas.kt          # dokunmatik nokta sürükleme (34dp hedef)
│   ├── MannequinGalleryScreen.kt# 6 mankeni gösteren galeri
│   └── …                        # HomeScreen, InfoScreens, ViewModel'ler
└── SelfTestActivity.kt          # cihazda uçtan uca öz test (adb ile)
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

> **Test dürüstlüğü:** bu geliştirme sandbox'ında ne fiziksel telefon ne de yerel Android SDK var.
> Derleme ve emülatör testleri **GitHub Actions** üzerinde koşuyor (`.github/workflows/tshirtlab-*.yml`).
> Emülatör sonucu "APK kuruluyor, native kütüphaneler yükleniyor, tüm çevrimdışı boru hattı
> çalışıyor" demek — **Galaxy S25'te doğrulama değildir**. Gerçek cihaz ölçümlerini (süre, RAM,
> ısınma) sizin yapmanız gerekiyor.
>
> **Cihazda öz test (elle):**
> ```
> adb shell am start -n com.cemil.tshirtlab/.SelfTestActivity
> adb logcat -s TShirtLabSelfTest    # TAMAM / HATA satırları
> ```
> Kendi fotoğrafınızla: `--es photo /sdcard/Pictures/tisort.jpg`.
>
> **Önizleme görselleri (debug yapı):**
> ```
> adb shell am start -n com.cemil.tshirtlab/.tools.PreviewToolActivity
> adb pull /sdcard/Android/data/com.cemil.tshirtlab/files/preview .
> ```
> 6 manken + kesim + şablon/tahmini yerleşim PNG'leri bu klasöre yazılır.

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

1. **Gerçek S25 ölçümü:** süre/RAM/ısınma — `SelfTestActivity` çıktısını buraya işleyeceğiz.
2. **Landmark iyileştirme:** kullanıcı düzeltmelerinden öğrenme (manken başına hatırlama).
3. **Doku (texture) warp:** mevcut parça-bazlı afin warp kırışık/kıvrım üretmez; kumaş
   kıvrımları için ince üçgen ağı (subdivision) sonraki adım.
4. **Aşama 7:** human parsing modeli kararı (lisans + boyut + cihaz hızı ölçümü sonrası).

### Bilinen sınırlar (dürüst liste)

* Warp **parça-bazlı afindir** (13 kontrol noktası, 11 üçgen, kapalı topoloji). Kumaş
  kıvrımı/kırışıklığı simüle edilmez. Varsayılan yerleştirme düzgün benzerlik dönüşümüdür
  (genişlik düzeltmesi ±%12), yani baskı/doku gerilmez; 9 noktayı sürükleyerek ince ayar yapılır.
* İnsan üzerindeki tişörtte ten/pantolon ayrımı **klasik CV** ile yapılır (bu ortamda ayrıştırma
  modeli ağırlığı indirilemedi). Elbise/uzun kollu gömlek gibi durumlarda yanılabilir.
* Görünmeyen (arkada kalan) kumaş **geri kazanılmaz**; kesim yalnızca fotoğrafta görünen pikselleri
  taşır.
* Otomatik nokta tahmini sezgiseldir (alfa silueti); asıl doğruluk kullanıcı düzeltmesinden gelir.
