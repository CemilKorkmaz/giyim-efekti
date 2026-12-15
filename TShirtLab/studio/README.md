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
- Web arayüzünde PNG ve JSON indirme, toplu testte HTML raporu vardır; ZIP indirme eklendi; önceki commit rapor karşılaştırması sonraki adım.
- Bu dal yeni APK üretmez. İlk commit model dağıtmaz; test CI yalnızca sentetik geometri ve repo içindeki modelin bağımsız tişört duman testi için hazırlanmıştır.

## Araştırma modelleri ve ikinci kontrol noktası

Ağırlıkları kullanmaya yetkili olduğunuz deneysel araştırma ortamında, mevcut kaynak ve sabit SHA256 doğrulamasıyla yerel kurulum yapabilirsiniz:

```bash
studio/.venv/bin/python -m pip install -r studio/requirements-models.txt
studio/.venv/bin/python -m studio.prepare_models --research-only --with-int8 --fp16
```

FP32 ve INT8 dosyaları tam byte sayısı ve SHA256 ile doğrulanır; FP16 çalışma kontrolünden geçmeden seçilmez. Ağırlıklar git'e veya CI artifact'lerine yüklenmez; ticari kullanım izni doğrulanmamıştır. Yeni sayfada sonuçların tamamı tarayıcı içinde ZIP olarak indirilebilir. Batch raporu piksel kaybını ve eklenen pikselleri raporlar; elle kontrol edilmiş referans maskeler varsa `--reference <dizin>` ile IoU, Dice ve 2 px toleranslı Boundary F1 ölçer. Referansın yönü ve boyutu kaynak fotoğrafla uyumlu olmalıdır. Ham maskenin korunması gerçek doğruluk değildir.

Studio'da Android v0.6'nın 2% komşuluk ve 0.60 güven eşiğine dayanan sınırlı kumaş geri kazanımı deneysel olarak eklendi; önceki maske ve geri kazanılan pikseller ayrı gösterilir. Morfoloji ve warp hâlâ Python araştırma portudur; Android ile tam piksel eşitliği iddiası yoktur.

CI: sentetik MobileSAM, mevcut bağımsız tişört örneği, ZIP doğrulaması ve ayrı araştırma işi ile 8 fotoğraf × 3 model; boş maskeler kalite başarısızlığı olarak raporlanır, yalnızca çalıştırma hataları CI altyapı testini başarısız kılar. Raporlar 7 gün saklanır. Bu test 20 fotoğraflık elle etiketlenmiş kalite matrisi değildir.

## Üçüncü kontrol noktası: gerçek fotoğraf raporu regresyonu

İlk 24 senaryolu çalıştırmada modeller hazırlandı, fakat 23 örnekte kişi kırpma koordinatları NumPy int64 olduğu için JSON yazımı başarısız oldu. Bu görüntü doğruluğu sonucu değildi. Kırpma koordinatları Python int'e çevrilir, raporlar hem API hem dosya sınırında strict JSON'a dönüştürülür. Testlerde NumPy türleri ve gerçek multipart HTTP yüklemesi kontrol edilir. Batch ayrıca aggregate.json ve MODEL_AGGREGATE log satırı üretir; FP32 benzerliği gerçek doğruluk değildir.

## Kişi bölgesi deneyi

14 Aralık 2026, commit 6acb9b6: 24/24 teknik çalıştırma tamamlandı; 5 boş maske, 19 görsel inceleme gerektiren sonuç. FP16, FP32 ile altı dolu eşleşmede ortalama 0.999738 IoU; INT8 yedi eşleşmede 0.609499. Bunlar gerçek doğruluk değildir. Medyan çıkarım FP32 1087 ms, FP16 1419.5 ms, INT8 555 ms. FP16 CPU'da FP32 operatörlerine yükseltilebilir. Önceki rapor: https://github.com/CemilKorkmaz/giyim-efekti/actions/runs/49279879317

Yeni isteğe bağlı kişi dikdörtgeni yalnızca giyilmiş tişört modunda kullanılır. Kullanıcı iki köşe seçer; parser bu bölgeyi işler ve sınıf haritasını orijinal çalışma çözünürlüğüne geri taşır. Bölge dışında alfa sıfırdır. Otomatik kişi dedektörü değildir. Üç zor fotoğraf için manuel seçilmiş sabit ROI'ler ayrı deney olarak raporlanır; kalabalık kolsuz örnek kısa kollu tişört kabul testi değildir. Bölge seçimi sonuçlarının doğruluğu gerçek referans maske olmadan iddia edilmez.

## Dördüncü kontrol noktası — kişi bölgesi ve avatar önizlemesi

Commit 640c2be, CI 49281344898: 8 birim testi, gerçek HTTP ROI testi ve 30 senaryo teknik olarak geçti. 24 tam kadraj örneğinde 5 boş maske; 6 ROI örneğinde 4 boş maske. Manuel kırpma, iki zor fotoğraftaki FP32/FP16 boş maskelerini gidermedi. Kişi seçimi otomatik doğruluk garantisi değildir. FP16 ile devam etmek deneysel tercih; model lisansı ve gerçek doğruluk hâlâ doğrulanmamıştır.

Yeni `studio/avatars/{male,female}.svg` dosyaları özgün, düzenlenebilir stilize varlıklardır. `avatar.py` yerel olarak bunları rasterize eder ve gerçek warp edilmiş BGRA tişörtü üzerine source-over kompozisyonla ekler. Tam opak kumaş piksellerinin renk değerleri aynen korunur. Hedef kutular avatar bazlıdır; küçük veya üst kıyafet olmayan wore maskelerde avatar atlanır. Önceki geometri kılavuzu da korunmuştur. Bu bir görsel kalite prototipidir, gerçekçi kumaş simülasyonu veya Android renderer eşitliği değildir. Test raporunda iki avatar ve kumaş koruma metrikleri bulunur.

## Beşinci kontrol noktası — gerçek görsel inceleme ve ön giydirme kontrolü

Commit 3a2d35b, CI 49283010626: 9 birim testi ve 30 senaryolu model çalıştırma teknik olarak geçti. Gerçek PNG'ler incelendi: beyaz düz tişörtte omuz üstünde ten rengi şerit, önden baskılı tişörtte kullanılabilir fakat eksik kol/etek, gitar ve kol ile örtülen fotoğraflarda parçalı kumaşın mankene taşınması görüldü. 5/8 FP16 tam kadraj örneğinde avatar üretildi; yalnızca 1'i önden çekilmiş makul bir önizlemeydi. Bu gözle değerlendirme gerçek doğruluk ölçümü değildir.

Yeni fit_quality.py, maskeyi değiştirmeden küçük, parçalı, aşırı asimetrik veya gövde merkezinde büyük açıklığı olan maskelerde avatar üretimini durdurur; tüm kesilmiş ve tanı görselleri saklanır. Bu eşikler mevcut 8 fotoğrafın görsel tanısına dayanır; genelleme ve yanlış ret oranı ölçülmedi. Normal önden çekim hedeflenir. Örtülü kumaş geri oluşturulmaz.

Yeni avatar yerleşimi gerçek alfa maskesinin merkez üst kenarını yaklaşık yaka referansı alır, eski kutuya göre en fazla %16 ek ölçek ve sınırlı yaka yüksekliği seçeneklerini omuz anatomisindeki piksellerle karşılaştırır. Uniform ölçek kullanır; kumaşın oranlarını değiştirmez. Omuz probu kapsamı estetik puan değil, yalnızca bu iki SVG'de omuz alanı örtüşme tanısıdır. Sonuçlar rapora yazılır; Android eşitliği ve görsel kalite henüz doğrulanmamıştır.

## Altıncı kontrol noktası — hizalama doğrulaması ve model tanısı

CI 49284675941, commit 001c3df: 11 birim testi ve 30 çıkarım senaryosu geçti. Gerçek düz beyaz tişörtte omuz probu kapsamı erkek %89.92 -> %100, kadın %94.57 -> %99.98 (raster sonrası). Bu estetik doğruluk değil, bu iki avatarın omuz probu ölçümüdür. FP16 tam kadraj 8 örnekte 7 engelleme (2 boş), yalnız 1 avatar önizlemesi. Fotoğrafların çoğu yan poz, gitar, eller veya kadraj nedeniyle tamamlanmış ön görünüm değildir; bunlar görünür kumaş segmentasyonu ile tam tişört giydirme kabulünü birbirine karıştırmamak için ayrı ele alınmalıdır.

Yeni `visible-probes.json`, üç mevcut fotoğraf üzerinde elle seçilen 21 görünür kumaş ve 21 kumaş dışı nokta içerir. `parser_diagnostics.py` mevcut FP16 ağırlığında RGB/BGR, simetrik ve ImageNet normalizasyon seçeneklerini, iki semantik çıktı başlığını ve iki zor fotoğrafta kişi bölgesini kontrollü olarak karşılaştırır. Üretim ön işlemi değiştirilmedi. Ölçümler 5x5 iç bölge problarıdır, tam referans maske veya IoU değildir. Deneysel sonuçlar model seçimi için tek başına yeterli değildir. Görünmeyen kumaş üretilmez. Görsel sınıf haritaları ve JSON raporu CI artifact'inde saklanır; model ağırlıkları saklanmaz.

Yerel tekrar: `studio/.venv/bin/python -m studio.parser_diagnostics --out studio/reports/parser-diagnostics`

## Yedinci kontrol noktası — renk kanalı düzeltmesi adayı

CI 49285911269: 40 tanı senaryosu ve 12 birim testi geçti. Üç geliştirme fotoğrafında, son semantik başlık ile tam kadraj dengeli kontrol noktası puanı RGB simetrik 0.6667, RGB ImageNet 0.8333, BGR ImageNet 0.8086, BGR simetrik 0.9762. Bunlar yalnızca 42 elle seçilmiş iç bölge noktasıdır. Motosikletli kişinin RGB'de coat olarak sınıflanan tişörtü BGR'de büyük ölçüde upper-clothes olarak çıktı. Modelin asıl eğitim ön işleme sözleşmesi bağımsız olarak doğrulanmadı.

Studio'da BGR simetrik yeni deneysel varsayılan olarak seçildi; RGB seçeneği korunuyor. Android/Kotlin değişmedi. Aynı sekiz fotoğraf için FP16 RGB/BGR uçtan uca karşılaştırması, ham/temiz maske, sınıf sayımları, avatar kontrolü ve görsel yan yana rapor üretiyor. Seçim için bağımsız test verisi ve elle doğrulanmış tam maskeler hâlâ gerekli. Bu değişiklik ticari sürüm onayı değildir. `--preprocess rgb-symmetric` ile eski davranış yeniden üretilebilir.

## Sekizinci kontrol noktası — görünür kumaş ve tam ön görünüm ayrımı

CI 49289659586 (f1cc669): 13 birim testi; 16 eşleştirilmiş RGB/BGR senaryosu tamamlandı. FP16 tam kadrajda boş maske 2 -> 1; BGR ile FP32 benzerliği 0.999596, INT8 ile FP32 benzerliği 0.930266 (eski RGB 0.609499). Bu ölçümler tam elle etiketlenmiş referans doğruluğu değildir. Motosiklet örneğinde 0 -> 19.587 temizlenmiş maske pikseli; yandan beyaz tişörtte 121 -> 27.357 piksel. Ancak yandan çekilmiş beyaz tişörtün giydirme kontrolünü geçmesi yanlış kabul riski gösterdi. Diğer fotoğraflarda daha büyük maske daha iyi anlamına gelmez.

Yeni worn ön görünüm kontrolü, iki kolun görünür olduğuna ilişkin kaba siluet kanıtı ile etek/yan/üst fotoğraf veya ROI sınırını ölçer; eksik görünümde avatarı engeller. Kesilmiş kumaş ve tanı görüntüleri aynen korunur. Bu bir poz modeli değildir ve dar/alışılmadık kısa kollu tişörtleri yanlış reddedebilir. Düz tişört yoluna dokunulmadı. Arayüzde kaynak, kesilmiş PNG ve varsa avatar önde; teknik çıktılar açılır bölümde. Batch raporunda görünür kumaş adayları ile avatar önizlemeleri ve engelleme nedenleri ayrıdır.

Daha önceki 40 tanı ve 16 renk karşılaştırması her push'ta tekrar çalıştırılmaz; workflow_dispatch ile extended_research=true seçildiğinde yeniden koşar. Normal push'larda gerçek model testleri ve temel 24+6 senaryo sürer. Ticari model izni, gerçek tam maske referansları, bağımsız tam önden çekilmiş insan fotoğrafları ve Android eşitliği hâlâ açık.

## Dokuzuncu kontrol noktası — alfa kenarları ve warp ölçümü

CI 49291843386 (82fecce): 14 birim testi ve 30 senaryo tamamlandı. FP16 tam kadrajda 7/8 görünür kumaş adayı; 0/8 tam ön görünüm adayı. ROI deneyi 3/3 dolu maske, 1/3 önizleme. Bunlar kabul veya doğruluk ölçümü değildir. Referans fotoğraf eksiği sürüyor.

Yeni edge_alpha.py yalnızca ikili maske kenarındaki 2 px komşuluğunda yakın güvenilir iç/dış RGB renklerinden alfa tahmin eder. Düşük kontrast veya yüksek renk kalıntısında ikili maske korunur. Çekirdek kumaş RGB değerleri değişmez; ROI dışında alfa sıfır. Ham ve işlenmiş ikili maske ile mevcut giydirme aynı kalır; 06b-edge-preview yalnızca deneysel karşılaştırmadır. Dört sentetik, alfa referansı tam bilinen örnekle ölçülür. Gerçek fotoğrafta başarı veya örtülü kumaş rekonstrüksiyonu iddia edilmez.

Ayrıca önceki forward_coverage fonksiyonu plain warp için body squeeze planını kullanıyordu. Studio'nun yeni ölçümü gerçek plain/shaped seçimini ve +0.5 piksel merkezini kullanır. Önceki metriklerle fark çıkabilir. Android kodu değiştirilmedi.

## Onuncu kontrol noktası — gerçek örneklerde bölgesel değerlendirme

CI 49302382643 (b8a2d76): 16 birim testi, 30 gerçek çıkarım senaryosu ve dört bilinen alfa sentetik testi teknik olarak geçti. Sentetik sınır MAE 0.281156 -> lacivert 0.000465, beyaz 0, kırmızı 0.002211, düşük kontrast 0.281156 (değişmedi). Bu değerler düz sentetik renklere aittir, gerçek fotoğraf doğruluğu değildir.

Yeni edge_reference_regions.json dosyası mevcut iki gerçek örneğin (beyaz düz tişört/beyaz fon ve insan üzerindeki beyaz baskılı tişört) elle seçilmiş yaklaşık güvenilir iç/dış poligonlarını içerir. Belirsiz kenarlar ve diğer işaretlenmemiş alanlar değerlendirmeye katılmaz. edge_real_review.py gerçek ONNX sonuçlarında ikili ve deneysel alfa için bu bölgelerde hata ve yanlış seçim ölçer, işaretli görüntüyü ve her iki PNG'yi kaydeder. Bu değerlendirme tam maske IoU veya gerçek alfa sınır doğruluğu değildir; kullanıcı fotoğrafları eklenmedi ve yeni fotoğraf dağıtılmadı. Deneysel kenar çıktısı web arayüzünde ikili kesimin yanında gösterilir, giydirme motoru hâlâ ikili sonucu kullanır.

Modelin ticari izni, gerçek sınır referansları ve tam önden çekilmiş giyilmiş tişört kabul seti açık kalmaktadır.

## On birinci kontrol noktası — sınırlı gövde uyumu

CI 49316387328 (248c6f5) iki işaretli gerçek örnek ve 17 birim testi ile başarılı. Düz beyaz tişörtte işaretlenen 137730 kumaş ve 91769 kumaş dışı pikselde hem ikili hem deneysel alfa doğru sınıfta. İnsan örneğinde işaretli 83209 kumaş pikselinde eşik recall 0.999399 -> 0.999579; 342280 işaretli kumaş dışı pikselde yanlış pozitif yok. Kenar bandının tamamı elle etiketli değildir. Tam maske doğruluğu iddia edilmez.

Yeni torso_fit.py, yalnızca mevcut avatar kabul kontrolünden geçen maskelerde, orijinal BGRA'dan tek ters örnekleme ile bel çevresini en fazla %8 daraltır/genişletir. Üst yarı ve etek sabittir. Mankenin merkez bağlantılı gövde genişliği ve %8 geometrik bolluk payı aday kazancı belirler; ölçüm güvenilir değilse 1 kullanılır. Adayın kendi ileri geometrik kapsamı %99 altında veya omuz probu düşüşü 0.5 yüzde puanı üstündeyse önizleme oluşturulmaz. Önceki uniform avatar, ikili PNG, deneysel alfa ayrı korunur. Fiziksel kumaş simülasyonu veya görünmeyen kumaşı tamamlamak değildir. Gerçek kıyafet üzerindeki estetik yararı ve Android eşitliği henüz doğrulanmamıştır.

## On ikinci kontrol noktası — iki modelle sınır deneyi

CI 49317171536 masaüstü işi: 18 birim testi geçti; düz beyaz tişörtte erkek bel kazancı 1.08, kadın 0.97738; her iki deneysel görsel üretildi, ileri kapsam >=0.99. Görsel karşılaştırma küçük bir geometrik değişim gösteriyor; fiziksel kumaş simülasyonu değildir.

Yeni guided_sam.py, giyilmiş tişörtün semantik maskesinden otomatik pozitif/negatif noktalar seçip mevcut MobileSAM ile aday üretir. Semantik maskenin güvenilir çekirdeği korunur; yakın sınır bölgesi dışında yeni piksel yoktur ve güvenilir kumaş dışı sınıflara ekleme yapılmaz. Tüm insanı seçen adaylar elenir. Yeterli başlangıç maskesi yoksa eski maske döner. Web arayüzünde isteğe bağlı, ayrı PNG olarak gösterilir; varsayılan semantik kesim ve avatar değişmez. Gerçek beyaz baskılı fotoğrafta işaretli bölgeler ve koruma metrikleri CI'da ölçülür. Tam sınır doğruluğu, gizli kumaş veya ticari/Android kullanımı henüz doğrulanmamıştır.

## On üçüncü kontrol noktası — yerel maske düzenleme ve yeniden giydirme

CI 49318041213: 19 birim testi ve 30 fotoğraf/model senaryosu teknik olarak başarılı. Beyaz baskılı örnekte işaretli kumaş recall 0.999399 -> alfa 0.999579 -> çift model 0.999712. Çift model 263 piksel ekledi, 656 çıkardı; güvenilir çekirdek kaybı, yasaklı ekleme ve destek bölgesi dışında ekleme 0. Tek işaretli örneğe dayanır; varsayılan yöntem değişmedi.

Yeni tarayıcı editörü her sonuç için otomatik maskeyi yeşil örtüyle gösterir, ekleme/silme fırçası, boyut, tek adım geri alma ve sıfırlama sunar. Düzenleme sonucu /api/refit'e yalnızca localhost üzerinden gönderilir. Orijinal çalışma PNG'si kullanılır; model çalıştırılmaz. Maske boyutu, gri kanal, ROI ve yükleme sınırları doğrulanır. Görünür kumaş dışında veri üretilmez, ön görünüm kontrolü tekrar uygulanır. Önceki sonuç silinmez. Ortak render_mask fonksiyonu hem otomatik hem elle düzenlenen sonuçları işler. Yeni HTTP testi gerçek ONNX çıktısını model oturumu oluşturmadan tekrar giydirir ve PNG'nin eşitliğini kontrol eder. Bu bir isteğe bağlı düzeltme aracı; kullanıcıdan yeni test yapması istenmez. Gerçek tarayıcı etkileşimi ve Android eşitliği henüz doğrulanmadı. Modelin ticari izin zinciri hâlâ açık.

## On dördüncü kontrol noktası — gerçek tarayıcı uçtan uca kontrolü

CI 49366761464 (85ae1ea): 20 birim testi ve 30 fotoğraf/model senaryosu teknik olarak geçti. Gerçek flat/worn HTTP tekrar giydirme testlerinde 185243 ve 104803 piksel maske, model oturumu oluşturmadan aynı PNG olarak döndü. ROI sınırı kontrolü de geçti.

Yeni browser_smoke.py gerçek Chromium tarayıcısını localhost FastAPI sunucusuna bağlar; mevcut düz beyaz tişörtü yükler, gerçek MobileSAM'i çalıştırır, silme/ekleme fırçası, geri alma ve sıfırlama işlemlerini gerçek pointer etkileşimleriyle sınar. Yeniden giydirme sonucu model çıkarımı yapılmadan oluşmalı, ilk sonuç korunmalı, iki avatar üretilebilmeli ve tarayıcıdan indirilen ZIP'in CRC ve PNG içeriği doğrulanmalıdır. Harici HTTP istekleri ve JavaScript sayfa hataları kontrol edilir. Ekran görüntüleri, rapor ve sunucu logu CI artifact'ine eklenir. Playwright yalnızca test bağımlılığıdır. Yeni tarayıcı testi henüz çalıştırılarak doğrulanmadı; bu test Android cihaz veya nihai görsel kalite kabul testi değildir.

Tam önden insan üzerindeki tişörtlerden bağımsız kabul seti ve ticari model lisansı hâlâ eksiktir. Kullanıcıya ait yeni fotoğraf kullanılmadı.

## Tarayıcı CI ortamı düzeltmesi

CI 49520581469 (333ad91): 20 birim testi ve worn-research işi başarılı; desktop işi Playwright 1.51.0 kurulumu sırasında Ubuntu 26.04-x64 desteklenmediği için başarısız. Chromium başlatılmadı, arayüz etkileşimi henüz test edilmedi. Desktop runner ubuntu-24.04 olarak sabitlendi; Playwright sürümü ve gerçek tarayıcı testinin kontrolleri korundu. Kurulum öncesinde işletim sistemi sürümü loglanır. Worn-research runner ve mobil uygulama değiştirilmedi. Yeni exact-SHA CI sonucu beklenmektedir.
