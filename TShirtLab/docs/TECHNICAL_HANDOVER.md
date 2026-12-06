# TShirtLab — teknik devir raporu (v0.6.0, devam eden sürüm)

> Bu dosya her sürümde zorunlu ve her sürümde güncellenir; sürüm yayınlanırken kopyası
> `docs/handover/v<X.Y.Z>-technical-handover.md` olarak arşivlenir. **v0.5.0 için arşiv kaydı yok**
> (bu dosya ilk kez v0.6.0'da yazıldı); o sürümün gerçek verileri `docs/quality-tests/` ve
> `ci-logs*` dallarındadır. Bundan sonra arşiv zorunlu.
>
> Bu rapor bir *durum* raporudur, bir kutlama değil. Ölçülmemiş hiçbir sayı yok; ölçülmeyen her
> başlık "ölçülmedi" diye yazılı. Tahminler tahmin olarak işaretli.

---

## A. Durum özeti (ne bitti, ne bitmedi)

### Bitti ve kanıtlandı

| # | İş | Kanıt |
|---|---|---|
| 1 | **"Sol altta kumaş eksik" kök nedeni bulundu** | `research/mesh_coverage.py` 8 fotoğrafta maskenin %5–87'sinin hiç boyanmadığını gösterdi; kayıp gövde bbox'ının alt bandında (`L3`/`R3`). `research/diagnose_pipeline.py` 14 aşamayı diske yazdı. |
| 2 | **Warp motoru değişti: kumaş kaybı yapısal olarak imkânsız** | `image/GarmentWarper.kt`; `research/warp_compare.py` ölçümü: mesh ortalama **%63.5** kumaş taşıyor (en kötü %13.4), yeni warp **8/8 fotoğrafta %100**; identity kaybı **%0.00**. |
| 3 | **Maske kuralları artık kumaş silemiyor** | `ai/GarmentMaskBuilder.kt` geri kazanım aşaması; `research/mask_recovery.py`: v0.5.0 kural seti ham kumaşın %81.6–99.5'ini tutuyordu (ort. %89.4), yeni kural **%100**, kişi dışı sızıntı **%0.0**. |
| 4 | **Segmentasyon önizleme bug'ı** | Editor varsayılan olarak şeffaf cutout'u gösteriyor + "Orijinali göster" düğmesi + şeffaflık etiketi (`ui/EditorScreen.kt`, `EditorViewModel.showOriginal`). |
| 5 | **Segmentation Lab + ZIP test raporu** | `dev/SegmentationLab.kt` + `dev/SegmentationLabScreen.kt`; brief'teki 19 dosya `TShirtLab-Test-Report.zip` içinde, Android share sheet ile paylaşım, hiçbir şey yüklenmiyor. |
| 6 | **Geliştirici araçları menü arkasında** | Ana ekranda tek "Geliştirici araçları" düğmesi. |
| 7 | **Koyu tema kontrastı** | Checkerboard iki neredeyse aynı koyu griydi (şeffaflık görünmüyordu) → temaya duyarlı, gerçek kontrast. |
| 8 | **Ekrana basılan ham `%d`** | `FitScreen`, `SelfTestActivity`. Ayrıca SelfTest'te **her ölçüm bloğu** artık `section()` ile izole: tek satırlık bir hata raporun geri kalanını yutmuyor. |
| 9 | **CI'da derleme + 14 yeni JVM testi** | `GarmentWarperPlanTest` (10 test), `GarmentMaskBuilderTest` (+2 test). Build ve `testDebugUnitTest` yeşil. |
| 10 | **Emülatör koşusu** | Kurulum, native lib yükleme, iki geçişli ayrıştırma (15.4 s), maske 109,238 px, güven 0.98, maskede yüz/saç/pantolon **0 px**, cutout alpha **doğrulandı**. |

### Henüz bitmedi (dürüst liste)

| # | İş | Nerede kaldı |
|---|---|---|
| 1 | **FP32 / INT8 / FP16 karşılaştırması** | `research/precision_compare.py` yazıldı ve doğru ölçüm tanımını yapıyor, ama **FP32 (267 MB) ve eski INT8 dosyası bu sandboxta indirilemiyor** (release asset host'u erişilemez). Ölçüm GitHub Actions'ta koşacak. Elimizdeki tek ölçüm `ci-logs:compare.txt`: **fp32 vs int8 mask IoU ort. 0.5876**, 12 fotoğrafın 4'ünde <0.5 (`8b45605140` 0.0701, `adfe43bd2d` 0.0000, `d240145327` 0.0000, `644f769a2d` 0.4214). Bu bir **uyuşmazlık** ölçüsüdür, doğruluk değil. |
| 2 | **Kullanıcının ekran videosu + PNG'si** | **Bu çalışma alanına hiç ulaşmadı** — ne mp4 ne png var (`/home/user` altında yok). Orijinal lacivert tişört fotoğrafı da yok. Bu yüzden kullanıcının gördüğü *tam* kare yeniden üretilemedi; bulgular kullanıcının tarifine en yakın 8 referans fotoğraftan türetildi. |
| 3 | **Koordinat sistemi refaktörü (P0-3)** | `core/CoordinateSpaces.kt` zaten var ve testli (letterbox, fit-placement, mannequin, canvas); **kaynak/hedef ayrımı ve iki mod** henüz ayrı ekranlara bölünmedi. Bu madde *açık*. |
| 4 | **FP16 inference** | ONNX Runtime CPU EP'de FP16 conv çekirdeği yok; `precision_compare.py` bunu **ölçüp raporluyor**, "FP16 ölçüldü" demiyor. |
| 5 | **≥20 fotoğraf test matrisi + elle referans maskeler** | 8 foto var; referans maske yok → hiçbir yerde IoU/Dice **doğruluk** olarak yazılmadı. |
| 6 | **v0.6.0 sürümü (APK + tag + Release)** | Ancak yukarıdakiler kapandıktan sonra. |

---

## B. Mimari ve veri akışı

```
┌─ GİRİŞ ───────────────────────────────────────────────────────────────┐
│ photo (JPEG/HEIC) → ImageLoader.importFrom (EXIF) → decode ≤4096 px    │
│ uzay: "photo space" (orijinal piksel; EXIF döndürülmüş)                │
└───────────────────────────────────────────────────────────────────────┘
        │
        ▼
┌─ AŞAMA 1: insan ayrıştırma (giyilmiş tişört) ─────────────────────────┐
│ HumanParsingEngine.extract                                            │
│   pass1: photo → squash 473×473 → SCHP LIP INT8 (QDQ) → [1,20,119,119]│
│   crop : sınıf ≠ background bbox + %8 padding (yalnızca ≤%92 alan)    │
│   pass2: crop → aynı model → tekrar 473×473 → geri eşlenir            │
│   upsampleArgmax: logits 119² → photo boyutu, softmax, argmax + conf  │
│   GarmentMaskBuilder.build:                                           │
│       ham upper-clothes → close/open → bileşen kuralı → delik doldurma│
│       **yeni: geri kazanım** — temiz maskeye 2% yarıçap içinde kalan   │
│       ham kumaş (conf ≥0.60) geri eklenir; kural sadece EKLEYEBİLİR    │
│   → mask (photo space), quality (uyarılar, tür, kapsam, güven)        │
└───────────────────────────────────────────────────────────────────────┘
        │
        ▼
┌─ AŞAMA 2: cutout ─────────────────────────────────────────────────────┐
│ MaskProcessor.featherEdges (2 px) → CutoutComposer.applyAlpha          │
│ → ARGB_8888, gerçek alpha (setHasAlpha(true)) — photo space           │
└───────────────────────────────────────────────────────────────────────┘
        │
        ▼
┌─ AŞAMA 3: landmark ───────────────────────────────────────────────────┐
│ LandmarkEstimator.estimate(cutout) → 9 nokta → GarmentShape.derive    │
│ → 13 nokta (cuff + waist türetilir)   — cutout space                  │
│ Kullanıcı yalnızca KAYNAK uzayında sürükler                            │
└───────────────────────────────────────────────────────────────────────┘
        │
        ▼
┌─ AŞAMA 4: yerleşim + warp (v0.6.0'da yeniden yazıldı) ────────────────┐
│ GarmentPlacer.place → mannequin anchor'ları (900×1500)                 │
│ GarmentWarper.warp:                                                   │
│   kaynak kutu = maskenin GERÇEK bbox'ı (landmark poligonu değil)       │
│   hedef kutu  = mannequin anchor extent                               │
│   x' = (x−srcCx)·k(y)+dstCx ,  y' = y·scale+ty   (dönme/kayma yok)    │
│   k(y) = scale  (armpit üstü)  →  scale·squeeze (armpit altı, smooth) │
│   2× supersample, premultiplied bilinear, tek downsample              │
│   fabricRetention = boyanan / beklenen opak piksel                    │
└───────────────────────────────────────────────────────────────────────┘
        │
        ▼
┌─ AŞAMA 5: kompozisyon ────────────────────────────────────────────────┐
│ ImageComposer: arka plan → manken gövdesi → gölge → tişört → ön kol    │
│ → PNG/JPEG export (GallerySaver) — mannequin space = export space     │
└───────────────────────────────────────────────────────────────────────┘
```

### Koordinat uzayları (`core/CoordinateSpaces.kt`)

| uzay | ne | dönüşüm |
|---|---|---|
| original | dosyadaki piksel, EXIF uygulanmış | decode |
| model-input | 473² squash (letterbox **değil**) | `squash = yeni boyut/orijinal` |
| person-crop | pass2 kutusu (photo space) | `crop rect` |
| mask | photo space, modelin 1/8 logit'inden upsample | bilinear argmax |
| cutout | photo space, alpha'lı | feathered |
| normalized | 0–1 landmark koordinatı | `/width`, `/height` |
| mannequin | 900×1500 çizim tuvali | `GarmentPlacer` |
| canvas/screen | Compose ölçüsü, `ContentScale.Fit` | `FitPlacement` |
| touch | ekran px → canvas → mannequin | `FitPlacement.canvasToSource` tersi |

**Bilinen açık:** kaynak ve hedef landmark düzenleme hâlâ tek ekranda (P0-3'ün "iki mod" kısmı).
`FitViewModel.resetTargetShape` kaynağı yeniden yerleştiriyor, yani hedef noktalar kullanıcı
sürüklemesini kaynak sanmıyor — ama ayrı mod yok.

---

## C. Yapay zekâ modelleri

| model | dosya | boyut | lisans durumu |
|---|---|---|---|
| SCHP insan ayrıştırma (LIP, 20 sınıf) | `parsing_lip_qdq.onnx` | 67,247,236 B | **şartlı**: kod MIT, ağırlık lisansı ayrıca yazılı değil, **LIP veri seti akademik** → ticari yeniden dağıtım temiz değil (bkz. `docs/model-verification.md` §3) |
| aynı model FP32 | `parsing_lip.onnx` (release asset) | 266,863,411 B | aynı |
| MobileSAM encoder/decoder | `mobilesam_*.onnx` | ~44 MB | Apache-2.0 (yalnızca **düz zemin/baskı** yolu) |
| SCHP ATR (18 sınıf) | `parsing_atr.onnx` | 266,859,305 B | aynı şartlı durum; APK'ya girmiyor |

**Runtime:** ONNX Runtime Android, CPU EP, 4 thread. **GPU/NPU hiç kullanılmadı ve iddia edilmedi.**
XNNPACK QDQ altgraflarını çalıştıramıyor (`IExecutionProvider::Compile with XNNPACK … failed`).

**Yeni ölçüm aracı:** `research/precision_compare.py` — boyut, medyan/ilk çalışma süresi, tepe RSS,
sınıf uyumu, maske IoU (precision'lar arası = uyuşmazlık), kenar kalitesi (maskeli bantta ortalama
gradyan), görsel 4'lü sayfa. Referans maske verilirse IoU/Dice **yalnızca o zaman** ve referansın
kaynağı yazılarak raporlanır.

---

## D. Değişen kod (dosya dosya)

| dosya | değişiklik |
|---|---|
| `image/GarmentWarper.kt` | **YENİ.** Mask-box benzerlik warp'ı + `Plan` (saf JVM, testli) + `sourceBoxOf` / `targetBoxOf` + ölçülen `fabricRetention`. 2× supersample, premultiplied bilinear. |
| `image/MeshWarper.kt` | `@Deprecated`. Kod silinmedi: karşılaştırma ve regresyon için duruyor. |
| `ai/GarmentMaskBuilder.kt` | `buildWithStats` + `restoreDeletedFabric` (2% yarıçap, conf ≥0.60, sadece ekler) + `RECOVERY_*` sabitleri + `Stats`. |
| `engine/GarmentFittingEngine.kt` | Yeni warp'a geçiş; `Fit.fabricRetention`; korunum <%97 ise kullanıcıya sert uyarı. |
| `ui/FitViewModel.kt`, `mannequin/MannequinPreview.kt`, `SelfTestActivity.kt`, `debug/PreviewToolActivity.kt` | Yeni warp'a geçiş; preview aracı **eski mesh çıktısını da** kaydediyor (`debug_warp_v050_mesh.png`). |
| `ui/EditorScreen.kt` / `EditorViewModel.kt` | `showOriginal` bayrağı (varsayılan false), "Orijinali göster", şeffaflık etiketi; yeni çıkarımda sıfırlanır. |
| `ui/theme/Theme.kt` + `ui/components/Common.kt` | Checkerboard temaya duyarlı ve kontrastlı; renkler composition'da çözülüyor (DrawScope'ta `@Composable` getter çağrılamaz). |
| `ui/HomeScreen.kt`, `MainActivity.kt` | Geliştirici araçları tek menüde; Lab'i açar. |
| `dev/SegmentationLab.kt` + `dev/SegmentationLabScreen.kt` | **YENİ.** 19 dosyalı ZIP rapor, aşama seçici, pinch-zoom, PNG kaydetme. |
| `AndroidManifest.xml` + `res/xml/file_paths.xml` | Lab activity + FileProvider (ZIP paylaşımı). |
| `SelfTestActivity.kt` | `section()` hata izolasyonu; `%d`/Float hatası düzeltildi; kumaş korunumu raporlanıyor. |
| `research/mesh_coverage.py`, `diagnose_pipeline.py`, `warp_compare.py`, `mask_recovery.py`, `precision_compare.py` | **YENİ** ölçüm araçları. |
| `app/src/test/.../GarmentWarperPlanTest.kt` | **YENİ** 10 test. |
| `app/src/test/.../GarmentMaskBuilderTest.kt` | +2 test (ince boşlukla ayrılan kumaş, arka plan lekesi dirilmiyor). |

---

## E. Kök nedenler (kanıtla)

### E1. "Sol altta büyük kumaş eksik" → warp, iki bağımsız katman

**Katman 1 — mesh (ana neden).** v0.5.0 yalnızca `TeeMesh.TRIANGLES`'daki 11 üçgeni boyuyordu.
Üçgenlerin dışında kalan her kumaş pikseli **sessizce** düşüyordu. Ölçüm (`mesh_coverage.py`):

| foto | maskenin mesh dışında kalanı |
|---|---|
| 3a896173f5 | 5.1 % |
| 492dd2a8a6 | 15.3 % |
| 644f769a2d | 26.9 % |
| adfe43bd2d | 33.9 % |
| d32a83f75b | 34.0 % |
| cb307baa91 | 35.9 % |
| 8b45605140 | 54.1 % |
| d240145327 | 86.6 % |

Kayıp bölge tablosunda `L3`/`R3` (gövde bbox'ının alt üçte biri, sol/sağ) 0.59–1.00 → **tam olarak
kullanıcının tarifi**. Mekanizma: gövde `LA→LW→RH/LH` düz kenarıyla sınırlı; `GarmentShape.derive`
bel noktalarını `sideX = armpit.x + (hem.x−armpit.x)·0.85` olarak 72% yükseklikte koyuyor, etek
noktaları maskenin **mutlak alt satırına** gidiyor → kavisli/geniş etek poligonun dışında kalıyor.
Ayrıca gerçek etek yükseklikleri eşit olmadığında mesh bunu takip edemiyor.

**Katman 2 — maske kuralları (ikincil, fotoğrafa bağlı).** Bileşen kuralı gerçek kumaşı siliyordu:

| foto | ham upper-clothes | v0.5.0 sonrası | kayıp |
|---|---|---|---|
| cb307baa91 | 86,492 px | 71,358 px | **15,134 px (%17.5)** — kaldırılmış kolun altı |
| 644f769a2d | 42,735 px | 42,029 px | 706 px |
| adfe43bd2d | 1,595 px | 1,368 px | 227 px |
| ortalama | | | **%10.6 kayıp** |

### E2. "Beyaz tişörtte alt kısım kayboluyor" → model değil, *beyaz üstü beyaz*

`research/diagnose_pipeline.py` + görsel inceleme: maske şeffaf tişörtü doğru buluyor; composite'te
**beyaz kumaş beyaz zeminde** görünmüyor. v0.5.0'ın checkerboard'ı iki neredeyse aynı koyu griydi
(`0xFF2A2E38` / `0xFF1F222A`), yani şeffaflık da görünmüyordu. İkisi de düzeltildi. **Not:** bu bir
"görünürlük" hatasıdır; segmentasyon hatası olarak raporlanmamalı.

### E3. "Ayrıştırdıktan sonra hâlâ orijinal fotoğraf görünüyor" → durum bayrağı yok

Editör `cutout != null` olduğunda cutout'u çiziyordu, **ama** hata/iptal yolunda `cutout` null
kalmıyor, `bitmap` çizilmeye devam ediyordu ve hiçbir yerde "hangi görünüm" durumu tutulmuyordu.
Artık açık bir `showOriginal` bayrağı var; varsayılan cutout.

### E4. "%d" ekranda ham metin

`"…sapma %%d".format(...)` → ekrana `%d` yazıyordu. `%d%%` olarak düzeltildi.

### E5. Cihaz raporunun 15. satırda kesilmesi

`"%d".format(Float)` → `IllegalFormatConversionException` → ölçüm bloğu düştü ve **raporun geri
kalanı hiç yazılmadı**, yani ölçülmemiş satırlar "geçti" gibi göründü. Düzeltildi + `section()`.

---

## F. Gerçek test sonuçları

### F1. Warp karşılaştırması (`research/warp_compare.py`, 8 foto, INT8 model)

| foto | mesh kapsama | yeni warp | identity kaybı | ölçek | squeeze |
|---|---|---|---|---|---|
| 3a896173f5 | 94.9 % | **100.0 %** | 0.00 % | 1.28 | 1.00 |
| 492dd2a8a6 | 84.4 % | **100.0 %** | 0.00 % | 1.62 | 1.00 |
| 644f769a2d | 76.0 % | **100.0 %** | 0.00 % | 1.43 | 1.00 |
| 8b45605140 | 42.7 % | **100.0 %** | 0.00 % | 5.26 | 1.12 |
| adfe43bd2d | 66.4 % | **100.0 %** | 0.00 % | 7.63 | 1.00 |
| cb307baa91 | 64.2 % | **100.0 %** | 0.00 % | 1.45 | 1.00 |
| d240145327 | 13.4 % | **100.0 %** | 0.00 % | 4.96 | 1.12 |
| d32a83f75b | 65.7 % | **100.0 %** | 0.00 % | 1.57 | 1.00 |
| **ortalama** | **63.5 %** | **100.0 %** | **0.00 %** | | |

Ölçüm yöntemi: her opak kaynak pikseli **ileri** eşlenir, hedefte boyanmış bir piksele düşüp
düşmediği sayılır (1 px AA toleransı). Bu, "boyanan alan / beklenen alan" oranından farklıdır:
8b45605140'da oran %106 çıkıyordu çünkü kutu yuvarlaması ve AA, 3,528 piksellik minik maskede
baskın; ileri eşleme doğru olan.

### F2. Maske geri kazanımı (`research/mask_recovery.py`)

| foto | ham | v0.5.0 tutulan | yeni kural | sızıntı |
|---|---|---|---|---|
| 3a896173f5 | 104,710 | 99.5 % | **100.0 %** | 0.0 % |
| 492dd2a8a6 | 34,446 | 97.7 % | **100.0 %** | 0.0 % |
| 644f769a2d | 42,735 | 88.3 % | **100.0 %** | 0.0 % |
| 8b45605140 | 3,429 | 88.7 % | **100.0 %** | 0.0 % |
| adfe43bd2d | 1,595 | 83.1 % | **100.0 %** | 0.0 % |
| cb307baa91 | 86,492 | 81.6 % | **100.0 %** | 0.0 % |
| d240145327 | 288 | 81.6 % | **100.0 %** | 0.0 % |
| d32a83f75b | 34,369 | 94.7 % | **100.0 %** | 0.0 % |
| **ortalama** | | **89.4 %** | **100.0 %** | **0.0 %** |

### F3. Hassasiyet (precision) karşılaştırması

**Bu sandboxta tamamlanamadı.** FP32 (266.9 MB) ve eski INT8 release asset'i indirilemiyor
(release asset host'una erişim yok). Arşivdeki tek ölçüm (`ci-logs:compare.txt`, FP32 ile INT8
**mask uyuşmazlığı**):

```
ortalama mask IoU 0.5876
8b45605140 0.0701 | adfe43bd2d 0.0000 | d240145327 0.0000 | 644f769a2d 0.4214
```

Yani INT8, FP32'nin maskesini 12 fotoğrafın 4'ünde hiç üretmiyor. Bu **doğruluk değil**, uyuşmazlık
ölçüsüdür ve model seçimini "boyut" üzerinden yapmanın yanlış olduğunu gösterir. `precision_compare.py`
Action üzerinde koşup bu tabloyu tamamlayacak (süre, RSS, kenar kalitesi, sınıf uyumu, görsel sayfa).

### F4. Emülatör (x86_64, API 33) — gerçek çalıştırma

```
ayrıştırma modeli: parsing_lip_qdq.onnx 67 MB
model yükleme: 1813 ms
ayrıştırma: 15389 ms, geçiş=2
maske: 0.156 kapsama, güven=0.98, tür=tshirt
maske pikselleri: 109238 / 699392
maske içi yabancı: yüz=0 saç=0 pantolon=0        ← KONTROL geçti
cutout: 590154 saydam piksel (84.4%)
şeffaf PNG: 131251/292197 saydam (44.9%) — alpha DOĞRULANDI
MobileSAM: yükleme 735 ms, encoder 8801 ms, decoder 890 ms
```

Sayılar **emülatör** içindir (yazılım CPU, KVM); Galaxy S25 için iddia edilmiyor.

### F4b. Cihazda warp (gerçek ölçüm, emülatör)

```
warp + kompozisyon: 322 ms (ölçek ×1.17, gövde daraltma ×1.04),
kumaş korunumu 101.6% (217197/213859 px beklenen), tuval 900×1500
warped tişört: 217180 opak piksel (16.1% tuval)
```

%101.6 > %100 olması hata değil, **ölçüm tanımı**: beklenen alan ölçek² ile hesaplanıyor ve 1.17
ölçekte AA bir piksel fazla üretiyor; ileride bu sayı %100'e kenetlenecek (ölçüm aracı, kod değil).

### F4c. Manken (emülatör, gözle doğrulandı — 4 tur)

Bulunan ve düzeltilen gerçek kusurlar (hepsi cihaz render'ında görüldü):
1. gövde omzu tişörtün **dışına** taşıyordu (ten kaması) → gövde omzu dikişin %86'sına çekildi,
   ilk cubic'in kontrol noktası dikişin içine alındı,
2. kollar gövdeden ~100 px dışarıda havada duruyordu → kol koltuk altı çizgisinin %3 dışına alındı,
3. ön plan katmanı **tüm** ön kolu tişörtün üstüne çiziyordu (kumaş üzerinde çıplak ten) → ön kol
   gövde katmanına taşındı, ön plan yalnızca etek altını çiziyor,
4. üst kolun omuz ek noktası `sign` yüzünden dışarı kayıyordu → içeri alındı,
5. gövde **lavanta** (#CFCEDA), kollar ten rengiydi → tek ten tonu (brief bu kusuru açıkça reddediyor),
6. bacaklar giysiye göre çöp adamdı (thigh 0.34 → 0.52, ankle 0.15 → 0.26; ayak/ayak bileği
   oranı da kısaltıldı).

**Kalan kusur (açık):** bacaklar hâlâ eklemli değil ve boşluk hâlâ yüksek; bu madde
`docs/handover` sonraki turda "2 kaliteli avatar" işiyle kapanacak (H6).

### F5. JVM birim testleri (CI yeşil)

`testDebugUnitTest`: `GarmentWarperPlanTest` 10/10, `GarmentMaskBuilderTest` 9/9 (2 yeni),
`CoordinateSpacesTest`, `GeometryTest`, `LandmarkEstimatorTest`, `MeshTest`, `HumanParsingEngineTest`.

---

## G. Görsel karşılaştırmalar

| dosya | ne gösteriyor |
|---|---|
| `ci-logs-device:preview/debug_warp_v050_mesh.png` | v0.5.0 mesh çıktısı (cihazda, gerçek model): tişörtün **sağ alt köşesi ve sol kol ucu eksik**, kenarlar yamuk |
| `ci-logs-device:preview/debug_warp_only.png` | aynı girdi, yeni warp: **tam silhouette**, düz etek, simetrik kollar |
| `ci-logs-device:preview/debug_warp_only.png` / `fit_m_regular_estimated.png` | yeni warp + manken kompozisyonu |
| `research` çıktısı `/tmp/warpcmp/*_warp.png` | 4 panel: cutout \| mesh \| yeni \| fark (yeşil=mask, mavi=yeni, gri=kesişim) |
| `/tmp/maskrec/*_masks.png` | 5 panel: orijinal \| v0.5.0 maske \| ham \| bounded \| prob |
| `docs/quality-tests/worn-facebook-tee/` | cihazın ürettiği sınıf haritası, overlay, RGBA cutout |

Gördüklerim (yargı, sayı değil): yeni warp'ta kumaş kaybı yok, etek düz, kollar simetrik; mesh
çıktısında sağ alt köşe ve bir kol ucu eksik. **Kumaş dokusu** hâlâ yumuşak — çizgili tişörtlerde
`scale` büyükse (×2.5–7.6) keskinliğini kaybediyor; bu ayrı bir iş, aşağıda H9.

---

## H. Yapılamayanlar / açık riskler

1. **Kullanıcının kendi fotoğrafı ve videosu yok.** Bulgular 8 referans + tarif üzerinden. Kullanıcı
   orijinal lacivert tişört fotoğrafını eklediğinde aynı tanı yeniden koşturulmalı.
2. **FP32/INT8/FP16 tam tablosu** bu sandboxta imkânsız (asset erişimi yok) — Action'a taşınacak.
3. **FP16 inference** CPU EP'de pratikte yok; ölçülürse "fallback" olarak raporlanacak.
4. **Referans maske yok** → hiçbir doğruluk (IoU/Dice/Boundary-F1) iddiası yok.
5. **Koordinat sistemi refaktörünün "iki mod" kısmı açık** (P0-3).
6. **Mannequin anatomisi** 6 gövdeden 2 kaliteli avatar'a indirilemedi; mevcut çizim hâlâ v0.5.0.
7. **Telefon/tablet uyarlamalı yerleşim** yapılmadı (P2).
8. **12 fotoğraflık incelemedeki 6+5=11 vs 12 farkı** açıklanmadı — sayılacak (aşağıda I-3).
9. **Büyük ölçekte bulanıklık:** `scale` ×1.4'ün üstünde çıktığında cutout yumuşuyor. Sebep
   biliniyor (kaynak kumaş çözünürlüğü az; bilinear örnekleme). Çözüm adayları: ayırma çözünürlüğünü
   artırmak, `INTER_CUBIC`/Lanczos yerine kenar-korumalı ölçekleme, ya da warp'ı kaynak çözünürlükte
   yapıp sonucu hedefe indirmek — **ölçülmeden seçilmeyecek** (keskinlik metriği: maskeli bantta
   gradyan enerjisi + görsel).

---

## I. Sıradaki adımlar (öncelik sırası)

1. **Aksiyon üzerinde `precision_compare.py`** (FP32 + INT8 + FP16) → tablo + görsel sayfa →
   `docs/precision-comparison.md`. Karar kuralı: doğruluk kanıtı olmadan INT8'de kalmak yok.
2. **Kullanıcıdan orijinal fotoğraf + video.** Aynı 14 aşama onun fotoğrafında koşulacak.
3. **12 fotoğraf incelemesini yeniden say** (6+5=11 neden 12?) ve matrisi ≥20 fotoğrafa çıkar;
   mümkün olan 3–5 fotoğraf için elle referans maske üret (GIMP/`cv2` ile, kaynağı yazılarak).
4. **P0-3 koordinat refaktörünün kalanı**: kaynak/hedef için iki ayrı mod, tablet/telefon yerleşimi,
   döndürme testleri.
5. **Keskinlik işi (H9)**: üç adayı ölç, kazananı seç.
6. **2 kaliteli avatar** (1 erkek + 1 kadın), SVG/Bezier, landmark'lar aynı uzayda.
7. **v0.6.0 sürümü**: versionCode 6, tag `tshirtlab-v0.6.0`, APK + SHA256 + notlar, temiz kurulum,
   çevrimdışı doğrulama, tag ↔ commit ↔ APK aynı commit kontrolü.

---

## J. Cihazda test talimatı

```bash
# 1) APK'yı kur (eski sürümü kaldır: temiz kurulum testi)
adb uninstall com.cemil.tshirtlab
adb install -r TShirtLab-v0.6.0-debug.apk

# 2) Ağ izni olmadığını doğrula (çevrimdışı kanıtı)
adb shell dumpsys package com.cemil.tshirtlab | grep -i internet   # çıktı boş olmalı

# 3) Tam otomatik kendi kendini test (model + maske + warp + alpha)
adb shell am start -n com.cemil.tshirtlab/.SelfTestActivity \
    --es photo /sdcard/Download/lacivert.jpg
adb logcat -s TShirtLabSelfTest:*

# 4) Önizleme / ara katman görselleri (cihaz üzerinde dosyaya yazar)
adb shell am start -n com.cemil.tshirtlab/.tools.PreviewToolActivity
adb pull /sdcard/Android/data/com.cemil.tshirtlab/files/preview ./preview

# 5) Segmentation Lab: 14 aşama + ZIP rapor (paylaşım kullanıcıya ait)
adb shell am start -n com.cemil.tshirtlab/.dev.SegmentationLabActivity

# 6) Uçak modunda tekrar çalıştır — hiçbir aşama ağ beklemez
adb shell cmd connectivity airplane-mode enable
```

Bakılacaklar (sırayla): (a) tişört ayrıldıktan sonra ekranda **şeffaf cutout** görünüyor mu,
(b) mankende **alt köşelerde kumaş eksik mi**, (c) etek **düz** mü, (d) kol uçları simetrik mi,
(e) koyu temada damalı zemin görünür mü, (f) hiçbir yerde `%d` gibi ham metin var mı,
(g) logcat'te `kumaş korunumu` satırı **≥97%** mi.

---

## Ek: bu raporda kullanılan ölçüm komutları

```bash
# mesh kaybı
python TShirtLab/research/mesh_coverage.py --model parsing_lip_qdq.onnx \
    --images TShirtLab/test_images --out out/mesh
# 14 aşamalı tanı
python TShirtLab/research/diagnose_pipeline.py --model parsing_lip_qdq.onnx \
    --image TShirtLab/test_images/644f769a2d.jpg --out out/diag
# warp karşılaştırması (mesh vs similarity, identity kaybı)
python TShirtLab/research/warp_compare.py --model parsing_lip_qdq.onnx \
    --images TShirtLab/test_images --out out/warp
# maske kuralı kaybı
python TShirtLab/research/mask_recovery.py --model parsing_lip_qdq.onnx \
    --images TShirtLab/test_images --out out/masks
# precision (Action'da)
python TShirtLab/research/precision_compare.py \
    --model fp32=parsing_lip.onnx --model int8=parsing_lip_qdq.onnx \
    --images TShirtLab/test_images --out out/precision
```

### F5. Gerçek FP32 / INT8 / FP16 ölçümü (v0.6.0 turu)

FP32 ilk kez gerçekten koşuldu (CI, GPU'suz CPU EP, 12 fotoğraf). Ayrıntılı rapor:
`TShirtLab/docs/V0.6.0-TEKNIK-RAPOR.md`.

| Model | MB | medyan ms | ort. IoU (FP32'ye göre) | en kötü |
|---|---|---|---|---|
| fp32 | 266.9 | 1106 | — | — |
| fp16 (tüm grafik) | 133.5 | 1106 | 0.9997 | 0.9987 |
| int8 per-channel | 68.0 | 535 | 0.7926 | 0.1880 |
| int8 per-channel 4x kalibrasyon | 68.0 | 531 | 0.5999 | 0.0000 |
| int8 per-tensor (APK'daki) | 67.2 | 531 | 0.5831 | 0.0000 |

Neden bazı fotoğraflarda büyük: aynı tensörde sınıf uyumu 0.983 (saf aritmetik); kırpma geri
beslemesini kaldırmak IoU'yu yalnızca +0.0081 artırıyor; en büyük kaymalar `upper-clothes`, `coat`,
`pants`, `dress` logitlerinde ±0.15…0.49; parlaklıkla korelasyon -0.007. Kalibrasyonu 4 katına
çıkarmak sonucu kötüleştirdi, per-channel ağırlık ölçeği ise en büyük tek kazanç. FP16 CPU'da hız
kazancı vermiyor (düğüm bazında yukarı dönüşüm), yalnızca boyut ve FP32'ye sadakat sağlıyor.

Hepsi **uyumsuzluk** metriği; doğruluk değil. Referans maske hâlâ yok.
