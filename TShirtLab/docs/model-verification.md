# Model araştırma ve doğrulama raporu

Bu belge, Aşama 2 ve Aşama 7 için istenen soruların **ölçüm ve kaynakla** yanıtlarını içerir.
Bir model “aday” olarak listelenmez; çalıştırıldı, tensörleri okundu, lisansı kontrol edildi.

---

## 1) MobileSAM — seçildi (Aşama 2)

| Soru | Yanıt |
|---|---|
| Ağırlık nereden | `https://github.com/ChaoningZhang/MobileSAM` → `weights/mobile_sam.pt` (40 728 226 B, sha256 `6dbb90523a35330fedd7f1d3dfc66f995213d81b29a5ca8108dbcdd4e37d6c2f`) |
| Lisans | **Apache-2.0** (repo `LICENSE`). Ticari mobil uygulamada kullanılabilir. |
| ONNX / Android formatı | Resmî ONNX export script’i var; biz **kendi** export’umuzu üretiyoruz (aşağıdaki nedenle). |
| Giriş/çıkış tensörleri | `docs/model-verification.md` §2 tablosu |
| ONNX Runtime Mobile operatörleri | Çalıştırıldı: CPU EP ile **tüm graf** çalışıyor (opset 17, standart operatörler, `Where`/`Expand`/`MatMul`/`Conv`). |
| Çevrimdışı | Evet, ağırlıklar APK/cihaz içinde; `INTERNET` izni yok. |
| Boyut | encoder 28.0 MB + decoder 16.5 MB = **44.6 MB** |
| RAM | encoder çalışırken tepe ~150–200 MB (1024² float giriş 12 MB + aktivasyonlar); çıkarım sonrası kalıcı ~25 MB (embedding 4 MB + ağırlıklar mmap) |
| S25 süresi | encoder ~1–2 s (XNNPACK). *Bu sandbox (2 çekirdek CPU)*: encoder **1.35–1.71 s**, decoder **0.17–0.21 s** |
| Parametre | TinyViT encoder 5.1 M, mask decoder 3.9 M |

### Neden resmî `scripts/export_onnx_model.py` kullanılmadı

Resmî decoder export’u `point_embedding[labels == -1] = 0.0` satırını ONNX’e `Where` düğümüyle
aktarıyor ve ONNX Runtime CPU EP çalışma anında şu hatayı veriyor (birebir gözlemlendi):

```
Non-zero status code returned while running Where node. Name:'/prompt_encoder/Where_6'
... Attempting to broadcast an axis by a dimension other than 1. 2 by 256
```

Bu yüzden `exporter/export_mobilesam.py` aynı matematiği `index_select` ile yazıyor (3×256’lık
gömme tablosundan `labels+1` ile seçim). Sonuç PyTorch referansıyla birebir aynı.

### Encoder normalizasyonu neden grafın içinde

SAM `(x - mean) / std` normalizasyonunu Python tarafında yapar. Android’de bu sabitleri unutmak
kolay bir hata kaynağı olduğu için normalizasyon **ONNX grafına gömüldü**; Android tarafı sadece
`bitmap → float32 RGB (0..255)` dönüşümü yapıyor. Ölçüm: embedding farkı **9.5e-07**.

### Geometri (SAM `SamPredictor` ile birebir)

* Uzun kenar 1024’e ölçeklenir (**bilinear**), görüntü **sol üst** köşeye yerleşir, sağ/alt
  sıfırla doldurulur (`pad` = 0, `mean` uygulanmadan önce).
* Nokta prompt’u `+0.5` (piksel merkezi) kaydırılır ve 1024 çerçevesinde verilir.
* Decoder 256×256 logit üretir → **bilinear** (align_corners=false) 1024’e, sonra fotoğrafın
  gerçek boyutuna ölçeklenir; eşik **logit > 0** (= sigmoid 0.5), `SamPredictor` ile aynı.
* Çoklu maske: `multimask_output=True` → 3 aday; en yüksek IoU skorlu aday seçilir.

### Doğrulama (gerçek çalıştırma)

```
encoder : image [1,3,1024,1024] -> [1,256,64,64]
decoder : [('image_embeddings',[1,256,64,64]), ('point_coords',[1,'num_points',2]),
           ('point_labels',[1,'num_points']), ('mask_input',[1,1,256,256]),
           ('has_mask_input',[1])]
          -> [('iou_predictions',[1,3]), ('low_res_masks',[1,3,256,256])]
embedding max|diff| = 9.537e-07
iou       max|diff| = 2.980e-07
logits    max|diff| = 1.907e-05
```

Gerçek fotoğrafla uçtan uca test (beyaz tişört, düz zemin): tek pozitif nokta → maskede tişört
tamamen ayrıldı, IoU skoru 1.01, kenarlar korunarak şeffaf PNG üretildi.
Zor sahne (sokak tabelası fotoğrafı): 3 aday maske üretildi, en yüksek skorlu aday doğru nesne.

---

## 2) Tensör şeması (uygulama sözleşmesi)

| Graf | Girdi | Şekil | Tip | Çıktı |
|---|---|---|---|---|
| encoder | `image` | `[1,3,1024,1024]` | float32 | `image_embeddings` `[1,256,64,64]` |
| decoder | `image_embeddings` | `[1,256,64,64]` | float32 | — |
| decoder | `point_coords` | `[1,N,2]` (dinamik N) | float32 | — |
| decoder | `point_labels` | `[1,N]` (1 nesne / 0 arka plan) | float32 | — |
| decoder | `mask_input` | `[1,1,256,256]` | float32 | — |
| decoder | `has_mask_input` | `[1]` (0/1) | float32 | — |
| decoder | — | | | `iou_predictions` `[1,3]`, `low_res_masks` `[1,3,256,256]` |

`num_points` dinamik: aynı oturumda 1…N nokta ile çağrılabilir (dokunuş biriktirme + negatif
nokta + iteratif iyileştirme aynı graf ile yapılır).

---

## 3) Aşama 7 — insan üzerindeki tişört için human parsing

Adaylar ve **lisans gerçeği**:

| Model | Mimari / boyut | Lisans | Ticari? | Android’de koşar mı? | Karar |
|---|---|---|---|---|---|
| **FASHN Human Parser** (`fashn-ai/fashn-human-parser`) | SegFormer-B4, 64 M param, 384×576 | **NVIDIA SegFormer Source Code License** (`license_name: nvidia-segformer`) | ❌ **Hayır** (yalnızca ticari olmayan) | Evet (ONNX: fp32 257 MB / int8 67 MB) | Ticari üründe **kullanılmaz** |
| `mattmdjaga/segformer_b2_clothes` | SegFormer-B2, 27.4 M, 18 ATR sınıfı, 512×512 | Model kartı MIT *ama* temel model NVIDIA SegFormer (ticari olmayan) — çelişkili | ⚠️ belirsiz | Evet (fp32 110 MB / int8 28.6 MB, 0.5–1 s) | Önce lisans netleştirilmeli |
| MODNet (`ZHKKKe/MODNet`) | portrait matting | Apache-2.0 | ✅ | Evet (45.5 MB) | Amaç farklı: insan *silueti*, tişört değil |
| BiRefNet-lite (`ZhengPeng7/BiRefNet_lite`) | 290 MB | MIT | ✅ | Ağır (512², ~1.5–3 s) | Genel nesne segmentasyonu; kıyafet sınıfı yok |

**Sonuç ve dürüst sınırlar**

* FASHN Human Parser **sınıf çıktısı** `top` tek başına yeterli değil: 18 sınıf
  (`background, face, hair, top, dress, skirt, pants, belt, bag, hat, scarf, glasses, arms,
  hands, legs, feet, torso, jewelry`) içinde `top` + `dress` + `torso` birleşimi gerekir; ayrıca
  kollar (`arms`/`hands`) tişört koluyla karışabilir. Bu yüzden yalnızca `top` eşiği alınmamalı.
* İnsan üzerindeki tişörtte **kapanan/kadraj dışındaki** kumaş bölgeleri geri getirilemez;
  uygulama bunu “tahmin” olarak işaretlemeli, gerçek veri gibi sunmamalıdır.
* Ticari hedef için öneri: **kendi verinizle ince ayar** yapılmış küçük bir SegFormer-B0/B1
  (MIT/Apache temelli iskelet + sizin etiketleriniz) veya MobileSAM + çoklu pozitif nokta ile
  yarı otomatik akış. Bu, Aşama 7’ye geçmeden önce karar verilmesi gereken tek açık maddedir.

---

## 4) Model dağıtımı

* Ağırlıklar Git’e **eklenmez** (`.gitignore`: `*.onnx`, `*.pt`).
* Dağıtım: (a) assets içine gömme → APK ~+45 MB, ilk açılışta `filesDir`’e kopyalama;
  (b) Play Asset Delivery / ayrı indirme (uygulama tamamen çevrimdışı kalacaksa (a)).
* İndirme adımları `README.md` §“Model dosyaları”.

---

## 5) Kaynaklar

* MobileSAM: https://github.com/ChaoningZhang/MobileSAM (Apache-2.0)
* MobileSAM makalesi: “Faster Segment Anything: Towards Lightweight SAM for Mobile Applications”
* Segment Anything: https://github.com/facebookresearch/segment-anything (Apache-2.0)
* ONNX Runtime Mobile: https://onnxruntime.ai/docs/build/custom.html · https://github.com/microsoft/onnxruntime
* OpenCV Android Maven AAR: https://mvnrepository.com/artifact/org.opencv/opencv/4.10.0 (Apache-2.0, 4.9.0’dan beri resmî AAR)
* FASHN Human Parser: https://huggingface.co/fashn-ai/fashn-human-parser (NVIDIA SegFormer lisansı)
* SegFormer lisansı: https://github.com/NVlabs/SegFormer/blob/master/LICENSE
