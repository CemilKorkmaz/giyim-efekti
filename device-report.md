# TShirtLab device test report

Run: https://github.com/CemilKorkmaz/giyim-efekti/actions/runs/47650012664
Commit: 2942c97d22937c520b90bb1ce670b4ba840359bd

This is an **Android emulator** (x86_64, API 33), not a Galaxy S25. It verifies
installation, native library loading and the full on-device pipeline.

## emulator
```
u0e5WFzQFbTseGEEzlPHFxC7doZyIR85vQgRT9jL/E89rJv0WKllNtZcPFa+Coub4qM2Mn9VPik06ln404TiY2dwuIPnxa2Z3fjVWHwCkSN/QSecIuothID88hOeSFa2AQE2hNlgE286I5u9YZBYZ76R7yI3skBgdEBn6Fgv8oGB31oyflxnLY5johBTkD0ohnhuoHlVDqRwj7uPgDb4pSQtdGhJBjuTuYOPMVphsHNwM9Q+ykiwZg8MCW5VyEv2f2c7uFQEAAQA= runner@unknown
INFO         |   androidboot.qemu.avd_name=ci33
INFO         |   androidboot.qemu.camera_hq_edge_processing=0
INFO         |   androidboot.qemu.camera_protocol_ver=1
INFO         |   androidboot.qemu.cpuvulkan.version=4202496
INFO         |   androidboot.qemu.gltransport.drawFlushInterval=800
INFO         |   androidboot.qemu.gltransport.name=pipe
INFO         |   androidboot.qemu.hwcodec.avcdec=2
INFO         |   androidboot.qemu.hwcodec.hevcdec=2
INFO         |   androidboot.qemu.hwcodec.vpxdec=2
INFO         |   androidboot.qemu.settings.system.screen_off_timeout=2147483647
INFO         |   androidboot.qemu.skin=320x640
INFO         |   androidboot.qemu.virtiowifi=1
INFO         |   androidboot.qemu.vsync=60
INFO         |   androidboot.serialno=EMULATOR37X3X10X0
INFO         |   androidboot.vbmeta.digest=cc2acf6c582b63336b71fe51ed136e1a7a577e9e868ae7ba916ef6b3965324e5
INFO         |   androidboot.vbmeta.hash_alg=sha256
INFO         |   androidboot.vbmeta.size=6592
INFO         |   androidboot.veritymode=enforcing
WARNING: cannnot unmap ptr 0x7c6719001000 as it is in the protected range from 0x7c6699000000 to 0x7c6719200000
INFO         | Monitoring duration of emulator setup.
WARNING      | The emulator now requires a signed jwt token for gRPC access! Use the -grpc flag if you really want an open unprotected grpc port
INFO         | Using security allow list from: /usr/local/lib/android/sdk/emulator/lib/emulator_access.json
INFO         | The active JSON Web Key Sets can be found here: /run/user/1001/avd/running/3970/jwks/8a9e89b7-45b2-44bf-9969-4dabc40afe19/active.jwk
INFO         | Scanning /run/user/1001/avd/running/3970/jwks/8a9e89b7-45b2-44bf-9969-4dabc40afe19 for jwk keys.
INFO         | Started GRPC server at 127.0.0.1:8554, security: Local, auth: +token
INFO         | Advertising in: /run/user/1001/avd/running/pid_3970.ini
INFO         | Successfully initialized netsim WiFi
INFO         | Activated packet streamer for bluetooth emulation
INFO         | Setting display: 0 configuration to: 320x640, dpi: 160x160 
INFO         | setDisplayActiveConfig: id:0, 320x640
INFO         | emulatorSetupEnvironment: Environment scene is not required
USER_INFO    | Emulator is performing a full startup. This may take upto two minutes, or more.
WARNING      | Failed to process .ini file /home/runner/.android/emu-update-last-check.ini for reading.
WARNING      | Failed to process .ini file /home/runner/.android/emu-update-last-check.ini for reading.
INFO         | Boot completed in 47378 ms
INFO         | Increasing screen off timeout, logcat buffer size to 2M.
ERROR        | Failed to find ColorBuffer: 165
ERROR        | Failed to bind to texture: invalid color buffer.
```
## install / launch
```
total 241208
drwxr-xr-x 2 runner runner      4096 Dec  6 12:38 .
drwxr-xr-x 3 runner runner      4096 Dec  6 12:38 ..
-rw-r--r-- 1 runner runner 246983800 Dec  6 12:38 app-debug.apk
-rw-r--r-- 1 runner runner       403 Dec  6 12:38 output-metadata.json
app/build/outputs:
total 16
drwxr-xr-x 4 runner runner 4096 Dec  6 12:38 .
drwxr-xr-x 7 runner runner 4096 Dec  6 12:36 ..
drwxr-xr-x 3 runner runner 4096 Dec  6 12:38 apk
drwxr-xr-x 2 runner runner 4096 Dec  6 12:36 logs

app/build/outputs/apk:
total 12
drwxr-xr-x 3 runner runner 4096 Dec  6 12:38 .
drwxr-xr-x 4 runner runner 4096 Dec  6 12:38 ..
drwxr-xr-x 2 runner runner 4096 Dec  6 12:38 debug

app/build/outputs/apk/debug:
total 241208
drwxr-xr-x 2 runner runner      4096 Dec  6 12:38 .
drwxr-xr-x 3 runner runner      4096 Dec  6 12:38 ..
-rw-r--r-- 1 runner runner 246983800 Dec  6 12:38 app-debug.apk
-rw-r--r-- 1 runner runner       403 Dec  6 12:38 output-metadata.json

app/build/outputs/logs:
total 64
drwxr-xr-x 2 runner runner  4096 Dec  6 12:36 .
drwxr-xr-x 4 runner runner  4096 Dec  6 12:38 ..
-rw-r--r-- 1 runner runner 56028 Dec  6 12:36 manifest-merger-debug-report.txt
Performing Streamed Install
Success
adb: error: cannot stat 'TShirtLab/app/src/main/assets/sample/worn_sample.jpg': No such file or directory
Starting: Intent { cmp=com.cemil.tshirtlab/.SelfTestActivity }
Starting: Intent { cmp=com.cemil.tshirtlab/.tools.PreviewToolActivity }
```
## self test (logcat)
```
--------- beginning of main
12-06 12:39:33.120  3890  4040 I TShirtLabSelfTest: ayrıştırma modeli: parsing_lip_qdq.onnx 67 MB
12-06 12:39:33.396  3890  4040 I TShirtLabSelfTest: ayrıştırma fotoğrafı: 1024×683
12-06 12:39:35.660  3890  4083 I TShirtLabSelfTest: ayrıştırma model yükleme: 2261 ms
12-06 12:39:55.148  3890  4083 I TShirtLabSelfTest: ayrıştırma: 19440 ms, geçiş=2
12-06 12:39:55.165  3890  4083 I TShirtLabSelfTest: sınıf oranları: tişört=0.151 yüz=0.034 saç=0.009 pantolon=0.000
12-06 12:39:55.166  3890  4083 I TShirtLabSelfTest: maske: 0.156 kapsama, güven=0.98, tür=tshirt
12-06 12:39:55.183  3890  4083 I TShirtLabSelfTest: maske pikselleri: 109238 / 699392
12-06 12:39:55.184  3890  4083 I TShirtLabSelfTest: uyarılar: yok
12-06 12:39:55.184  3890  4083 I TShirtLabSelfTest: bulunan sınıflar: background,hair,upper-clothes,face,left-arm,right-arm
12-06 12:39:55.210  3890  4083 I TShirtLabSelfTest: maske içi yabancı: yüz=0 saç=0 pantolon=0
12-06 12:39:55.210  3890  4083 I TShirtLabSelfTest: KONTROL: maskede yüz/saç/pantolon YOK
12-06 12:39:55.562  3890  4083 I TShirtLabSelfTest: cutout: 590154 saydam piksel (84.4%)
12-06 12:39:55.657  3890  4083 I TShirtLabSelfTest: çıktı dosyaları: /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/parse
12-06 12:39:55.894  3890  4083 I TShirtLabSelfTest: model dosyaları: 44 MB
12-06 12:39:55.898  3890  4083 I TShirtLabSelfTest: encoder=mobilesam_encoder.onnx decoder=mobilesam_decoder.onnx
12-06 12:39:55.925  3890  4083 I TShirtLabSelfTest: fotoğraf: 612×612
12-06 12:39:57.042  3890  4039 I TShirtLabSelfTest: model yükleme: 1116 ms
12-06 12:40:07.853  3890  4039 I TShirtLabSelfTest: encoder: 10540 ms
12-06 12:40:07.875  3890  4039 I TShirtLabSelfTest: içerik kırpma: 519×563 (tam kare 612×612)
12-06 12:40:08.721  3890  4039 I TShirtLabSelfTest: decoder: 836 ms, adaylar=0.61, 1.01, 1.01 seçilen=1
12-06 12:40:08.807  3890  4039 I TShirtLabSelfTest: maske: kapsama 0.536 → temizlik sonrası 0.536 (85 ms)
12-06 12:40:08.849  3890  4039 I TShirtLabSelfTest: tişört arıtma: kapsama 0.537, ten=yok, pantolon=yok, makul, 127 ms
12-06 12:40:08.873  3890  4039 I TShirtLabSelfTest: şeffaf PNG: 131251/292197 piksel saydam (44.9%) — alpha kanalı DOĞRULANDI
12-06 12:40:08.893  3890  4039 I TShirtLabSelfTest: landmark: yaka=328,29 omuz=118..452 kol=56,238 etek=180,531
12-06 12:40:08.894  3890  4039 I TShirtLabSelfTest: kaynak landmark: [328.0, 29.0, 118.0, 78.0, 452.0, 76.0, 56.0, 238.0, 508.0, 232.0, 153.0, 259.0, 415.0, 259.0, 180.0, 531.0, 377.0, 531.0]
12-06 12:40:08.894  3890  4039 I TShirtLabSelfTest: hedef landmark: [497.93503, 321.0, 279.10123, 379.0241, 627.1512, 376.6558, 214.49315, 568.4906, 685.50684, 561.3856, 315.57355, 593.3581, 588.5947, 593.3581, 343.7093, 915.4512, 548.9962, 915.4512]
12-06 12:40:08.895  3890  4039 I TShirtLabSelfTest: otomatik yerleşim: ölçek ×1.18, genişlik ×0.88, sapma 17% (makul)
12-06 12:40:09.447  3890  4039 I TShirtLabSelfTest: warp + kompozisyon: 445 ms (ölçek ×1.17, gövde daraltma ×1.04), kumaş korunumu 101.6% (217197/213859 px beklenen), tuval 900×1500
12-06 12:40:09.525  3890  4039 I TShirtLabSelfTest: warped tişört: 217180 opak piksel (16.1% tuval), katmanlı çıktı 900×1500
12-06 12:40:09.595  3890  4039 I TShirtLabSelfTest: bellek: 3840 px kenar → 612×612, Δ 0 MB (heap max 537 MB)
12-06 12:40:09.596  3890  4039 I TShirtLabSelfTest: bellek: 2048 px kenar → 612×612, Δ 0 MB (heap max 537 MB)
12-06 12:40:09.597  3890  4039 I TShirtLabSelfTest: bellek: 1024 px kenar → 612×612, Δ 0 MB (heap max 537 MB)
12-06 12:40:09.684  3890  4039 I TShirtLabSelfTest: TAMAM: uçtan uca akış cihazda tamamlandı.
12-06 12:40:09.693  3890  4039 I TShirtLabSelfTest: Bitti.
```
## preview log
```
rtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_m_slim.png 52078 bytes
12-06 12:40:12.570  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_m_regular.png 52880 bytes
12-06 12:40:12.677  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_m_built.png 54170 bytes
12-06 12:40:12.875  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_f_slim.png 51132 bytes
12-06 12:40:13.045  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_f_regular.png 52323 bytes
12-06 12:40:13.147  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_f_curvy.png 53378 bytes
12-06 12:40:25.648  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/cutout_sample.png 40932 bytes
12-06 12:40:25.671  3890  4039 I TShirtLabPreview: placement m_regular: scale=1.0858644 width=0.88 distortion=0.169969
12-06 12:40:25.672  3890  4039 I TShirtLabPreview: source m_regular: [354.0, 32.0, 130.0, 83.0, 487.0, 80.0, 61.0, 258.0, 552.0, 252.0, 166.0, 281.0, 450.0, 281.0, 186.0, 577.0, 413.0, 577.0]
12-06 12:40:25.672  3890  4039 I TShirtLabPreview: target m_regular: [495.38913, 321.0, 281.34354, 376.3791, 622.4787, 373.12152, 215.40985, 566.4054, 684.59015, 559.8902, 315.7437, 591.38025, 587.1229, 591.38025, 334.85492, 912.79614, 551.7672, 912.79614]
12-06 12:40:26.677  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/fit_m_regular_template.png 105629 bytes
12-06 12:40:26.685  3890  4039 I TShirtLabPreview: fit_m_regular template warp 408 ms
12-06 12:40:26.704  3890  4039 I TShirtLabPreview: placement f_regular: scale=1.0568092 width=0.88 distortion=0.20041266
12-06 12:40:26.705  3890  4039 I TShirtLabPreview: source f_regular: [354.0, 32.0, 130.0, 83.0, 487.0, 80.0, 61.0, 258.0, 552.0, 252.0, 166.0, 281.0, 450.0, 281.0, 186.0, 577.0, 413.0, 577.0]
12-06 12:40:26.705  3890  4039 I TShirtLabPreview: target f_regular: [494.17462, 345.0, 285.85638, 398.89728, 617.8636, 395.72684, 221.68695, 583.83887, 678.31305, 577.49805, 319.33612, 608.1455, 583.45386, 608.1455, 337.93597, 920.96106, 549.0442, 920.96106]
12-06 12:40:27.976  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/fit_f_regular_template.png 102719 bytes
12-06 12:40:27.977  3890  4039 I TShirtLabPreview: fit_f_regular template warp 528 ms
12-06 12:40:29.642  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/debug_warp_v050_mesh.png 44022 bytes
12-06 12:40:29.894  3890  4039 I TShirtLabPreview: fit warp 244 ms, fabric retention 1.012
12-06 12:40:30.053  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/debug_warp_only.png 63805 bytes
12-06 12:40:30.231  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/debug_shadow_only.png 20891 bytes
12-06 12:40:30.342  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/debug_body_only.png 52117 bytes
12-06 12:40:30.855  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/fit_m_regular_estimated.png 105629 bytes
12-06 12:40:30.855  3890  4039 I TShirtLabPreview: fit_m_regular estimated warp 251 ms
12-06 12:40:31.632  3890  4039 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/fit_f_regular_estimated.png 102719 bytes
12-06 12:40:31.632  3890  4039 I TShirtLabPreview: fit_f_regular estimated warp 447 ms
12-06 12:40:31.632  3890  4039 I TShirtLabPreview: done — Bitti
```
## preview files
```
total 968
drwxr-xr-x  2 runner runner   4096 Dec  6 12:40 .
drwxr-xr-x 13 runner runner   4096 Dec  6 12:40 ..
-rw-r--r--  1 runner runner  40932 Dec  6 12:40 cutout_sample.png
-rw-r--r--  1 runner runner  52117 Dec  6 12:40 debug_body_only.png
-rw-r--r--  1 runner runner  20891 Dec  6 12:40 debug_shadow_only.png
-rw-r--r--  1 runner runner  63805 Dec  6 12:40 debug_warp_only.png
-rw-r--r--  1 runner runner  44022 Dec  6 12:40 debug_warp_v050_mesh.png
-rw-r--r--  1 runner runner 102719 Dec  6 12:40 fit_f_regular_estimated.png
-rw-r--r--  1 runner runner 102719 Dec  6 12:40 fit_f_regular_template.png
-rw-r--r--  1 runner runner 105629 Dec  6 12:40 fit_m_regular_estimated.png
-rw-r--r--  1 runner runner 105629 Dec  6 12:40 fit_m_regular_template.png
-rw-r--r--  1 runner runner  53378 Dec  6 12:40 mannequin_f_curvy.png
-rw-r--r--  1 runner runner  52323 Dec  6 12:40 mannequin_f_regular.png
-rw-r--r--  1 runner runner  51132 Dec  6 12:40 mannequin_f_slim.png
-rw-r--r--  1 runner runner  54170 Dec  6 12:40 mannequin_m_built.png
-rw-r--r--  1 runner runner  52880 Dec  6 12:40 mannequin_m_regular.png
-rw-r--r--  1 runner runner  52078 Dec  6 12:40 mannequin_m_slim.png
```
