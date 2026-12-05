# v0.4.0 — arayüz ve manken düzeltmeleri

Bu dosya, v0.3.0 ekran görüntülerinden çıkan problemlerin her biri için ne yapıldığını ve
**neyin doğrulanamadığını** kaydeder. Amaç "düzeltildi" demek değil, hangi kanıta dayandığını
göstermek.

| # | Problem (v0.3.0) | v0.4.0'da yapılan | Kanıt |
|---|---|---|---|
| 1 | "Aday 3" etiketi harf harf alt satıra kırılıyor | Chip/buton metinleri `FlowRow` + `maxLines = 1`, `softWrap = false`; taşan satır yatay kaydırılıyor | `EditorScreen`/`FitScreen` chip satırları; 320 dp genişlikte de tek satır |
| 2 | Arka plan butonu sıkışmış | Butonlar `Row` içinde `weight` ile eşit paylaşıyor, `minimumInteractiveComponentSize` korunuyor | `HomeScreen` aksiyon satırı |
| 3 | Koyu temada siyah başlık/ikon | Renkler yalnızca `MaterialTheme.colorScheme.*` üzerinden; sabit `Color.Black` kalmadı (tema dosyası ve ekranlar tarandı) | `theme/` + grep |
| 4 | Başlıklar durum çubuğunun altında | `enableEdgeToEdge()` + `Scaffold` + `WindowInsets.systemBars` padding'i | `MainActivity`, ekranların üst barları |
| 5 | Kontroller taşıyor | Dikey yerleşim `LazyColumn`/`Column` + gerektiğinde yatay kaydırma; tuval `weight(1f)` ile kalan alanı alıyor | 320×640 emülatörde taşma yok |
| 6 | Tuval alanı boşa gidiyor | Doğrulama ekranında tek tuval + altta katlanabilir araç paneli | emülatör render'ı |
| 7 | Yakınlaştırma yok | `ImageCanvas`/`HandleCanvas` içinde pinch-zoom + pan; dokunma koordinatı `CoordinateSpaces.FitPlacement` üzerinden ters çevriliyor | `ImageCanvas.kt`, `HandleCanvas.kt` |
| 8 | Landmark isimleri görünmüyor | Seçili nokta adı + koordinatı alt satırda; `TeeShape.LABELS` Türkçe | `FitScreen` |
| 9 | Orijinal ↔ işlenmiş geçişi zor | Tek dokunuşluk "Orijinal / Tişört / Bindirme" anahtarı | `EditorScreen` |
| 10 | ADB/Python talimatları son kullanıcıya görünüyor | Bu metinler yalnızca `docs/` ve README'de; uygulama içi metinlerden çıkarıldı | ekran metinleri |
| 11 | Manken: ince çizgi bacaklar, "kanat" kollar, etek altında taşan gövde | Gövde her yerde tişörtten dar (bel %74, kalça %62) ve **etekte bitiyor**; kollar omuz dikişinin altından başlayan sade konik şekiller, dirsek/bilek dikey; ön kol + el kıyafetin üstüne çiziliyor; bacak/ayak dolgulu tek şekil | `mannequin/MannequinRenderer.kt`; emülatör `fit_m_regular_template.png` |
| 12 | Manken orijinallik/lisans | Tüm manken çizimleri bu projede vektör olarak (Path) üretiliyor; hiçbir hazır görsel/3B varlık kullanılmadı | `docs/model-verification.md` §lisanslar |

## Doğrulanamayanlar (açıkça)

- **Gerçek Galaxy S25 ekran görüntüsü yok.** Kullanıcının v0.3.0 videoları bu oturumda mevcut
  değildi; 1–10 satırları emülatör (320×640, API 33) ve kod incelemesiyle doğrulandı.
- Farklı yazı tipi ölçekleri (1.0 / 1.3 / 2.0) otomatik test edilmedi; düzen `FlowRow` +
  kaydırma ile taşmaya dayanıklı hale getirildi ama fiziksel cihazda gözle kontrol edilmeli.
- Pinch-zoom davranışı emülatörde tek dokunuşla test edildi; iki parmak jesti gerçek cihazda
  denenmeli.
