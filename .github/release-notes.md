## TShirtLab — kurulabilir test APK'sı

Debug imzalı, Galaxy S25'e doğrudan kurulabilir. MobileSAM ONNX ağırlıkları APK'nın **içinde**;
ilk açılışta indirme yok, uygulama tamamen çevrimdışı çalışır.

| | |
|---|---|
| Paket | `com.cemil.tshirtlab` |
| Sürüm | 0.3.0 (versionCode 3) |
| SHA256 | `dd83f113ef80407b6868a0a26ec3dcf4643ccfbd9415e491dba2ea802c32561c` |
| Android | 8.0+ (API 26+), `targetSdk 34` |
| Mimari | `arm64-v8a` (Galaxy S25) |
| İmza | debug anahtarı — Play'e yüklenmez, sadece test içindir |

### Kurulum
1. `TShirtLab-v0.3.0-debug.apk` dosyasını telefona indirin.
2. "Bilinmeyen kaynaklara izin ver" uyarısını onaylayın (debug imza yüzünden normaldir).
3. Akış: galeriden fotoğraf → tişörtün üzerine dokun → maske düzelt → **Mankene yerleştir** →
   9 noktayı sürükleyip oturt → PNG/JPEG kaydet.

### Doğrulama
`shasum -a 256 -c TShirtLab-v0.3.0-debug.apk.sha256`

### Notlar
- Debug imzalıdır; Play Store'a yüklenemez (release keystore + `bundleRelease` gerekir).
- Cihaz içi öz test: `adb shell am start -n com.cemil.tshirtlab/.SelfTestActivity`
  (gerçek model + warp + bellek ölçümü; sonuç ekranda ve logcat'te).
- Bu APK bir emülatörde ve CI'da derlenip test edildi; **gerçek Galaxy S25'te denenmedi**.
