Model ağırlıkları bu klasöre konur (Git'e eklenmez):

  mobilesam_encoder.onnx   28,016,965 B  sha256 4732abd14952cacd47063de4244b5ef8a81c03f71cda0fec2376f9258918292b
  mobilesam_decoder.onnx   16,541,200 B  sha256 178734d6d31f6f8298860b43f39b60c3c82127d34062d5793b555305445d4f10

Üretmek için:
  python exporter/export_mobilesam.py --checkpoint MobileSAM/weights/mobile_sam.pt \
      --mobile-sam-dir ./MobileSAM --out app/src/main/assets/models

Alternatif: dosyaları cihaza doğrudan `filesDir/models/` altına adb ile kopyalayın
(README → Model dosyaları → 2. yöntem). Uygulama modeli bulamazsa bu ekranda anlaşılır
bir hata gösterir.
