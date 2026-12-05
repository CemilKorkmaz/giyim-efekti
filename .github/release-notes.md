## TShirtLab — kurulabilir test APK'sı

## 📲 Indirmek için (v0.4.0)

**[TShirtLab-v0.4.0-debug.apk](https://github.com/CemilKorkmaz/giyim-efekti/releases/download/tshirtlab-v0.4.0/TShirtLab-v0.4.0-debug.apk)** — debug imzalı, `arm64-v8a`, Android 8.0+, MobileSAM ağırlıkları **APK'nın içinde** (ilk açılışta indirme yok, tamamen çevrimdışı). SHA256 için yanındaki `.sha256` dosyasına bakın.

Bu bir **kalite düzeltme sürümü** (v0.3.0'ın üzerine). Yeni özellik eklenmedi; var olan hattın yanlış çalışan yerleri gerçek fotoğraflarla ölçülüp düzeltildi.

## Neler düzeldi

**1. Artık vücut değil, tişört ayrılıyor.**
v0.3.0'da segmente edilen şey fotoğraftaki insandı: kollar, eller, saç ve pantolon maskeye giriyordu; üstelik kolonlar tekrar tişörtün üstüne çiziliyordu. v0.4.0'a yeni bir **tişört arıtıcı katman** eklendi (`image/GarmentRefiner`):
- en büyük bağlı bileşen korunur (arka plan/askı artıkları gider),
- **ten rengi** bölgeler yalnızca siluetin dış bandına değiyorsa çıkarılır → kollar/eller/ense gider, tişörtün üstündeki ten renkli baskı kalır,
- **kalça/pantolon kesimi**: gövde genişliği referans alınarak eteğin altı atılır,
- yaka korunur, küçük delikler (baskı kenarları) doldurulur, tek bileşene indirilir.
Gerçek fotoğrafta ölçüm: kapsama %22–23, yalnızca kumaş kalıyor.

**2. Tek koordinat yardımcısı.**
Yedi koordinat sistemi (orijinal / model girişi 1024² / maske / kırpılmış kıyafet / editör tuvali / manken / çıktı) tek bir `core/CoordinateSpaces` dosyasında toplandı. `ContentScale.Fit` letterbox'ı, SAM'in sağ/alt dolgusu, alfa kırpma ve cutout↔manken dönüşümü aynı yerden geçiyor. Dokunulan nokta artık gerçekten tişörtün o pikseline gidiyor; ekran boyutu veya en-boy oranı değişince landmark kaymıyor (bunun için regresyon testleri var: `CoordinateSpacesTest`).

**3. Doğrulama ekranı ve açık uyarı.**
Maske hazır olduğunda ekranda ne yapıldığı yazıyor (kapsama, ten çıkarıldı mı, pantolon kesildi mi). Maske güvenilir değilse (boş/aşırı küçük/aşırı büyük) mankene geçiş **engelleniyor** ve "Yine de mankende dene" seçeneği ayrı bir düğme olarak sunuluyor. Başarısız bir maskeyi başarı gibi göstermiyoruz.

**4. Landmark'lar siluetten, şablonla değil.**
Eski kural "üst %35'in en geniş satırı" idi — bu, bir tişörtte kol ağzının **alt köşesi**; omuz çizgisi eğiliyor, etek beline kadar uzuyordu. Yeni kurallar gerçek fotoğraflarda ölçülerek yazıldı:
- koltuk altı = siluetin en büyük **sürdürülebilir** içeri adımı (kırışıklık tek satırlık çentik üretir, kol üretmez),
- omuz köşesi = üst kenarın düzleştiği yer (eğim ≤ 0.6 px/px),
- kol ucu = dış %12 bandın en alt noktası, **gövde kolonları hariç** (gövde konturu asla kol sayılmıyor),
- etek = gövde genişliğinin ≥%72'sini koruyan en alt satır (bilek/el daha aşağıda olsa bile).

**5. Kumaşı bozmayan yerleştirme.**
Dokuz noktayı mankenin dokuz noktasına birebir eşlemek, kıyafetin kendi oranlarını mesh'e sıkıştırıyordu: geniş kollu tişört trapez gövdeye, ince tişört kum saatine dönüşüyordu. Artık varsayılan yerleştirme **düzgün benzerlik dönüşümü** (tek ölçek + öteleme, dönme/shear yok) ve genişlik düzeltmesi ±%12 ile sınırlı: baskı ve doku geriliyor değil, sadece ölçekleniyor. Sapma oranı ekranda yazıyor.

**6. Warp yeniden yazıldı.**
13 kontrol noktalı, 11 üçgenli **kapalı** mesh (kol ağzı köşesi + bel noktaları eklendi). Hedef tuval 2× supersample ile tek geçişte taranıyor, her piksel **tek** üçgen tarafından yazılıyor (çift harmanlama yok), RGB ve alfa **aynı** afinle örnekleniyor, sonda bir kez küçültülüyor. Eski sürümdeki "yatay bantlar", "yırtık kol" ve 1 px basamaklar bu yüzden gitti. Sınırlayıcı kutu hatası (x/y karışması) düzeltildi.

**7. Manken ve arayüz.**
- Gövde her yerde tişörtten **dar** (bel %74, kalça %62), gövde etekte bitiyor → etek altında taşma/gri bant yok.
- Kollar omuz dikişinin altından başlayan sade konik şekiller; dirsek/bilek dikey; ön kol + el kıyafetin üstüne çiziliyor (kısa kolun altından doğal kol).
- Bacaklar ve ayaklar **dolgulu** çizim (çizgi değil), aralarında açıklık var.
- Karanlık temada siyah başlık/ikon yok, başlıklar durum çubuğunun altında kalmıyor, buton yazıları harf harf kırılmıyor, `FlowRow`/`LazyRow` kullanılıyor (ayrıntı: `docs/ui-fixes.md`).
- Fotoğraf seçici cihazda yoksa "Dosyalar"dan seçme yoluna düşüyor (ActivityNotFound çökmesi yok).

## Doğrulama (bu sürümde gerçekten çalıştırılanlar)

- `:app:testDebugUnitTest` — geometri, mesh (kapalı yüzey, katlanma, kimlik/öteleme), koordinat dönüşümleri, landmark kuralları (sentetik siluetler).
- `:app:assembleDebug` + x86_64 emülatörde uçtan uca öz test ve önizleme render'ı (aşağıdaki sayılar emülatörden).
- Emülatör ölçümü (x86_64, API 33, **Galaxy S25 değil**): model yükleme ~2.5 s, encoder ~15 s, decoder ~1.5 s, tişört arıtma ~0.24 s, warp + kompozisyon ~0.4 s, 11 üçgen / 0 katlanmış.
- APK içeriği: `assets/models/mobilesam_encoder.onnx`, `assets/models/mobilesam_decoder.onnx`, `lib/arm64-v8a/libonnxruntime.so`, `libopencv_java4.so`.

## Dürüst sınırlar (bu sürümde çözülmeyenler)

- **Gerçek Galaxy S25'te denenmedi** — bu ortamda fiziksel cihaz yok; süre/RAM ölçümleri emülatörden.
- **İnsan üzerindeki kıyafette (Mod B) ayrıştırma hâlâ klasik CV'ye dayanıyor.** Bu ortamda hiçbir ayrıştırma modeli ağırlığı indirilemedi (yalnızca PyPI erişimi var). Tişört/ten/pantolon ayrımı yukarıdaki arıtıcı katmanla yapılıyor; elbise/uzun kollu gömlek gibi durumlarda yanılabilir.
- Warp kumaş kıvrımı/kırışıklığı **simüle etmiyor**; görünmeyen (arkada kalan) kumaş geri kazanılmıyor.
- Çok düşük kontrastlı (beyaz tişört + beyaz zemin) fotoğraflarda maske sınırı tam oturmayabilir; manuel düzeltme (fırça + noktalar) hâlâ gerekli olabilir.
- Manken hâlâ **stilize bir illüstrasyon**, foto-gerçekçi değil.
- 10 kategorili kalite test setinin yalnızca bir bölümü tamamlandı; `docs/quality-tests/` altındaki tablo hangi karelerin üretildiğini ve hangilerinin eksik olduğunu açıkça listeliyor.

## Doğrulama

```
shasum -a 256 -c TShirtLab-v0.4.0-debug.apk.sha256
```

- Debug imzalıdır; Play Store'a yüklenemez (release keystore + `bundleRelease` gerekir).
- Cihaz içi öz test: `adb shell am start -n com.cemil.tshirtlab/.SelfTestActivity` (gerçek model + arıtma + warp + bellek ölçümü; sonuç ekranda ve logcat'te).
- v0.3.0 sürümü silinmedi; karşılaştırma için duruyor.
