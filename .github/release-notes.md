## TShirtLab v0.5.0 — giyilmiş tişörtü artık gerçek bir insan ayrıştırma modeli ayırıyor

v0.4.0'da giyilmiş tişört, MobileSAM + sezgi kurallarıyla (ten rengi, kalça kesme, yüzdeler)
çıkarılıyordu. Cihazdaki sonuç buydu: maskeye pantolon, yüz, kollar giriyordu; landmark'lar
kayıyordu. **Bu sürüm o yaklaşımı tamamen bıraktı.**

### Ne değişti

* **Gerçek model**: SCHP/LIP insan ayrıştırma (20 sınıf: arka plan, saç, yüz, `upper-clothes`,
  elbise, ceket, pantolon, etek, kol, bacak, ayakkabı…). APK'nın içinde, INT8 QDQ, 67 MB.
  Cutout'a **yalnızca `upper-clothes`** sınıfı giriyor — ten rengi silme, yüzde tahmini, kalça
  kesme yok. Modelin gerçek olduğunun doğrulaması: [`docs/model-verification.md`](https://github.com/CemilKorkmaz/giyim-efekti/blob/arena/9ae0140b-giyim-efekti/TShirtLab/docs/model-verification.md).
* **Dokunuş kalktı**: "Tişörtü otomatik ayır" düğmesi. Giyilmiş modda nokta koymak gerekmiyor.
* **İki geçişli çıkarım**: model önce tüm fotoğrafta kişiyi bulur, sonra kişiyi kırpıp yeniden
  ayrıştırır. Küçük insanlarda yaka/kol/etek kenarları artık kaybolmuyor.
* **Logit uzayında büyütme**: 119×119 çıktı fotoğraf çözünürlüğünde bilineer büyütülüp *sonra*
  argmax alınıyor — v0.4'ün bloklu kenarları gitti.
* **Bileşen seçimi**: arkada benzer renkli bir leke (kanepe, poster, ikinci kişi) varsa atılıyor;
  gövdeye ait kopmuş kol korunuyor; kumaş içindeki delikler dolduruluyor.
* **İki bağımsız motor** (`engine/`, UI'siz): `GarmentExtractionEngine` (fotoğraf → cutout + maske
  + bbox + kalite) ve `GarmentFittingEngine` (girdisi **yalnızca** onaylanmış cutout; orijinal
  insan fotoğrafını alması API düzeyinde imkânsız).
* **Kalite kapısı**: alan çok küçük/büyük, güven <0.55, maskede yüz baskın, elbise, ceket katmanı →
  uyarı ve **manken adımına geçilmiyor**.

### Cihazda doğrulama (emülatör, API 33)

Gerçek bir giyilmiş fotoğrafta (yaka açık beyaz tişört, pembe zemin) uygulamanın kendisi tarafından
üretilen cutout — [`docs/quality-tests/worn-facebook-tee/`](https://github.com/CemilKorkmaz/giyim-efekti/tree/arena/9ae0140b-giyim-efekti/TShirtLab/docs/quality-tests/worn-facebook-tee):
cutout'ta **yalnızca kumaş** var; yaka gerçek bir açıklık, kol kolda bitiyor, baskı sağlam.

```
sınıf oranları: tişört=0.151 yüz=0.034 saç=0.009 pantolon=0.000
maske: 0.156 kapsama, güven=0.98, tür=tshirt
maske içi yabancı: yüz=0 saç=0 pantolon=0
cutout: 590157 saydam piksel (84.4%)
```

Bu test cihazda **üç gerçek hata** yakaladı ve düzelttik: `quantize_dynamic`'in ürettiği
`ConvInteger` düğümleri Android ONNX Runtime'da çalışmıyor (QDQ'ya geçildi); QDQ grafikleri XNNPACK
ile kurulamıyor (düz CPU + yedek oturum); test PNG'sinin alfa kanalı sessizce düşüyordu.

### Dürüst sınırlar — lütfen okuyun

1. **Gerçek Galaxy S25'te test edilmedi.** Derleme ve akış emülatörde doğrulandı; bu ortamda fiziksel
   cihaz yok. Kurulum ve akış testini sizin yapmanız gerekiyor.
2. **Yalnızca bir giyilmiş fotoğraf uçtan uca doğrulandı.** 20 fotoğraflı kalite matrisi (10 düz,
   10 giyilmiş; beyaz/siyah/bej/baskılı, farklı ten renkleri, karmaşık zeminler) ve elle doğrulanmış
   referans maskeler **henüz yok** — bu yüzden hiçbir yerde IoU/doğruluk yüzdesi iddia etmiyoruz.
   Maskenin fotoğrafın yüzde kaçını kapladığı bir kanıt değildir; kanıt, yukarıdaki gibi gözle
   bakılmış cutout'tur.
3. **Hız**: emülatörde iki geçişli ayrıştırma ~15–18 s (XNNPACK bu modelde kullanılamıyor). Telefonda
   8 çekirdekle belirgin şekilde hızlı olması beklenir ama **ölçülmedi**.
4. **Lisans**: ayrıştırma kodunun lisansı MIT; ağırlıkların eğitildiği LIP veri seti akademik
   amaçlı dağıtılıyor. Ticari satış planı varsa bu ağırlıkların değiştirilmesi gerekir — ayrıntı
   `docs/model-verification.md` §3.
5. **Sizin fotoğrafınız (açık mavi tişört) repoda yok**, bu yüzden regresyon görseli olarak
   eklenemedi. Repoya eklerseniz aynı öz test ile saniyeler içinde doğrularız.

### Teknik

* `versionCode 5`, `versionName 0.5.0`. APK: `TShirtLab-v0.5.0-debug.apk` + `.sha256`.
* Modeller APK'nın içinde: `parsing_lip_qdq.onnx` 67.2 MB (INT8 QDQ), MobileSAM 44.5 MB.
  İlk açılışta indirme yok, `INTERNET` izni yok, tamamen çevrimdışı.
* Kotlin↔Python eşdeğerliği test ediliyor: `HumanParsingEngineTest` (logit büyütme/argmax %95+,
  gerçek fotoğraflarda maske IoU ≥0.90) ve `GarmentMaskBuilderTest` (arka plan lekesi, kopmuş kol,
  delik doldurma).
