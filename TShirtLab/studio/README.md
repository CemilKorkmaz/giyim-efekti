# TShirtLab Studio — ilk bağımsız masaüstü laboratuvarı

Android/Expo kodu değiştirilmedi. Bu araç mevcut Python SCHP ve MobileSAM araştırma kodunu gerçek ONNX modellerle çalıştırır. Python mask builder, Android v0.6'nın son bounded recovery değişikliklerini tam yansıtmıyor. Android piksel eşitliği henüz test edilmedi; burada elde edilen sonuçlar mobil doğrulama değildir.

## Mac mini M2

```bash
cd TShirtLab
bash start-studio.sh
```

Python 3.11 yoksa `brew install python@3.11`. Tarayıcı: http://127.0.0.1:8765. İlk kurulum pip paketlerini internetten alır; fotoğraflar yalnızca localhost üzerinde işlenir. Fotoğraf 20 MiB/32 MP sınırı içinde olmalıdır; çalışma çözünürlüğü en fazla 1400 px. Bağımsız tişört için repodaki MobileSAM ONNX encoder/decoder kullanılır; fotoğraf üzerinde tıklayın, gerekirse Shift+tıklama ile arka plan işaretleyin.

Giyilmiş tişört için **yerel ve kullanımına izin verilen** ağırlıklarınızı `studio/models/` içine koyun:

- `parsing_lip.onnx` (FP32)
- `parsing_lip_fp16.onnx` (FP16; CPU gerçek FP16 çekirdeği garanti edilmez)
- `parsing_lip_qdq.onnx` (INT8)

Ağırlıklar otomatik indirilmez ve git'e eklenmez. Mevcut modelin akademik veri seti/yeniden dağıtım lisansı belirsiz; kaynaklar ve lisans durumları için `docs/model-verification.md` ve önceki precision workflow'una bakın. Yetkili FP32 dosyanız varsa FP16 üretmek için:

```bash
studio/.venv/bin/python -m pip install onnx onnxconverter-common
studio/.venv/bin/python research/make_fp16.py --model studio/models/parsing_lip.onnx --out studio/models/parsing_lip_fp16.onnx
```

## Test

```bash
studio/.venv/bin/python -m unittest studio.test_pipeline -v
studio/.venv/bin/python -m studio.batch --images test_images --out studio/reports/current --models fp32 fp16 int8
open studio/reports/current/index.html
```

Batch varsayılan olarak giyilmiş tişört modunu kullanır. Bağımsız kıyafetler için `--manifest` JSON verin: ör. `{"tee.png":{"mode":"flat","point":[0.5,0.4],"negative":[0.05,0.05]}}`. 8 mevcut lisans kayıtlı fotoğraf kullanılır; 20 fotoğraflık elle maskelenmiş set henüz yoktur. Kaynak fotoğraf lisansları: `test_images/LICENSES.md`. Raporları izinsiz yayımlamayın. Başarısız/boş sonuçlar batch exit code 1 üretir. FP32 benzerliği doğruluk değildir.

## Sınırlar

- Yalnızca referans hedef kutusu/yerleşim önizlemesi vardır, gerçek Android manken kompozisyonu değildir.
- Landmark tahmini ve warp mevcut Python araştırma kodunu kullanır; Android uyumluluğu ayrıca ölçülmeli.
- Web arayüzünde PNG ve JSON indirme, toplu testte HTML raporu vardır; ZIP ve önceki commit rapor karşılaştırması sonraki adım.
- Bu dal yeni APK üretmez. İlk commit model dağıtmaz; test CI yalnızca sentetik geometri ve repo içindeki modelin bağımsız tişört duman testi için hazırlanmıştır.
