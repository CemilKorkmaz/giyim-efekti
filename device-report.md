# TShirtLab device test report

Run: https://github.com/CemilKorkmaz/giyim-efekti/actions/runs/47523244455
Commit: ec161bf4b1dcb18cb7ebd7c052388c33a6aa6b58

This is an **Android emulator** (x86_64, API 33), not a Galaxy S25. It verifies
installation, native library loading and the full on-device pipeline.

## emulator
```
4K4AlMuEZTZ+G92uPXvseU2K69HfTmExJUNId26YnvaecYuWuwp0mw0lpQG7vnK+Vw37n4qHhlEz2y6fccm/Y+mfehr4w4guvofIyb00A3S9mvS0ORBrpP+HdRuzlk05PLpkREIRTnYw8ERZiq7btCwYvQc+b+2otr9Sr19IKBJpEyMyPhZIR/T1zu0jGEL7IhBPvhkgA6Ds2Efh3w8v6ta6SspOhIWAVRr8MMPuX+wCGWQ6ZwRLY/qTz1hAhSxOPS9PhBAEAAQA= runner@unknown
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
WARNING: cannnot unmap ptr 0x79c3ca401000 as it is in the protected range from 0x79c34a400000 to 0x79c3ca600000
INFO         | Monitoring duration of emulator setup.
WARNING      | The emulator now requires a signed jwt token for gRPC access! Use the -grpc flag if you really want an open unprotected grpc port
INFO         | Using security allow list from: /usr/local/lib/android/sdk/emulator/lib/emulator_access.json
INFO         | The active JSON Web Key Sets can be found here: /run/user/1001/avd/running/3336/jwks/6c5f04a6-9f31-42ff-b341-7a6eb0f5fa3a/active.jwk
INFO         | Scanning /run/user/1001/avd/running/3336/jwks/6c5f04a6-9f31-42ff-b341-7a6eb0f5fa3a for jwk keys.
INFO         | Started GRPC server at 127.0.0.1:8554, security: Local, auth: +token
INFO         | Advertising in: /run/user/1001/avd/running/pid_3336.ini
INFO         | Successfully initialized netsim WiFi
INFO         | Activated packet streamer for bluetooth emulation
INFO         | Setting display: 0 configuration to: 320x640, dpi: 160x160 
INFO         | setDisplayActiveConfig: id:0, 320x640
INFO         | emulatorSetupEnvironment: Environment scene is not required
USER_INFO    | Emulator is performing a full startup. This may take upto two minutes, or more.
WARNING      | Failed to process .ini file /home/runner/.android/emu-update-last-check.ini for reading.
WARNING      | Failed to process .ini file /home/runner/.android/emu-update-last-check.ini for reading.
INFO         | Boot completed in 42430 ms
INFO         | Increasing screen off timeout, logcat buffer size to 2M.
ERROR        | Failed to find ColorBuffer: 162
ERROR        | Failed to bind to texture: invalid color buffer.
```
## install / launch
```
total 241144
drwxr-xr-x 2 runner runner      4096 Dec  5 13:10 .
drwxr-xr-x 3 runner runner      4096 Dec  5 13:10 ..
-rw-r--r-- 1 runner runner 246917640 Dec  5 13:10 app-debug.apk
-rw-r--r-- 1 runner runner       403 Dec  5 13:10 output-metadata.json
app/build/outputs:
total 16
drwxr-xr-x 4 runner runner 4096 Dec  5 13:10 .
drwxr-xr-x 7 runner runner 4096 Dec  5 13:09 ..
drwxr-xr-x 3 runner runner 4096 Dec  5 13:10 apk
drwxr-xr-x 2 runner runner 4096 Dec  5 13:08 logs

app/build/outputs/apk:
total 12
drwxr-xr-x 3 runner runner 4096 Dec  5 13:10 .
drwxr-xr-x 4 runner runner 4096 Dec  5 13:10 ..
drwxr-xr-x 2 runner runner 4096 Dec  5 13:10 debug

app/build/outputs/apk/debug:
total 241144
drwxr-xr-x 2 runner runner      4096 Dec  5 13:10 .
drwxr-xr-x 3 runner runner      4096 Dec  5 13:10 ..
-rw-r--r-- 1 runner runner 246917640 Dec  5 13:10 app-debug.apk
-rw-r--r-- 1 runner runner       403 Dec  5 13:10 output-metadata.json

app/build/outputs/logs:
total 64
drwxr-xr-x 2 runner runner  4096 Dec  5 13:08 .
drwxr-xr-x 4 runner runner  4096 Dec  5 13:10 ..
-rw-r--r-- 1 runner runner 55084 Dec  5 13:08 manifest-merger-debug-report.txt
Performing Streamed Install
Success
adb: error: cannot stat 'TShirtLab/app/src/main/assets/sample/worn_sample.jpg': No such file or directory
Starting: Intent { cmp=com.cemil.tshirtlab/.SelfTestActivity }
Starting: Intent { cmp=com.cemil.tshirtlab/.tools.PreviewToolActivity }
```
## self test (logcat)
```
--------- beginning of main
12-05 13:12:09.244  3384  3469 I TShirtLabSelfTest: ayrıştırma modeli: parsing_lip_qdq.onnx 67 MB
12-05 13:12:09.373  3384  3469 I TShirtLabSelfTest: ayrıştırma fotoğrafı: 1024×683
12-05 13:12:12.125  3384  3506 I TShirtLabSelfTest: ayrıştırma model yükleme: 2748 ms
12-05 13:12:32.770  3384  3506 I TShirtLabSelfTest: ayrıştırma: 20611 ms, geçiş=2
12-05 13:12:32.779  3384  3506 I TShirtLabSelfTest: sınıf oranları: tişört=0.151 yüz=0.034 saç=0.009 pantolon=0.000
12-05 13:12:32.779  3384  3506 I TShirtLabSelfTest: maske: 0.156 kapsama, güven=0.98, tür=tshirt
12-05 13:12:32.779  3384  3506 I TShirtLabSelfTest: maske pikselleri: 109235 / 699392
12-05 13:12:32.780  3384  3506 I TShirtLabSelfTest: uyarılar: yok
12-05 13:12:32.780  3384  3506 I TShirtLabSelfTest: bulunan sınıflar: background,hair,upper-clothes,face,left-arm,right-arm
12-05 13:12:32.869  3384  3506 I TShirtLabSelfTest: maske içi yabancı: yüz=0 saç=0 pantolon=0
12-05 13:12:32.877  3384  3506 I TShirtLabSelfTest: KONTROL: maskede yüz/saç/pantolon YOK
12-05 13:12:33.507  3384  3506 I TShirtLabSelfTest: cutout: 590157 saydam piksel (84.4%)
12-05 13:12:33.789  3384  3506 I TShirtLabSelfTest: çıktı dosyaları: /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/parse
12-05 13:12:34.026  3384  3506 I TShirtLabSelfTest: model dosyaları: 44 MB
12-05 13:12:34.026  3384  3506 I TShirtLabSelfTest: encoder=mobilesam_encoder.onnx decoder=mobilesam_decoder.onnx
12-05 13:12:34.037  3384  3506 I TShirtLabSelfTest: fotoğraf: 612×612
12-05 13:12:35.424  3384  3506 I TShirtLabSelfTest: model yükleme: 1386 ms
12-05 13:12:48.022  3384  3506 I TShirtLabSelfTest: encoder: 12324 ms
12-05 13:12:48.101  3384  3506 I TShirtLabSelfTest: içerik kırpma: 519×563 (tam kare 612×612)
12-05 13:12:49.508  3384  3506 I TShirtLabSelfTest: decoder: 1388 ms, adaylar=0.61, 1.01, 1.01 seçilen=1
12-05 13:12:49.803  3384  3506 I TShirtLabSelfTest: maske: kapsama 0.536 → temizlik sonrası 0.536 (295 ms)
12-05 13:12:49.874  3384  3506 I TShirtLabSelfTest: tişört arıtma: kapsama 0.537, ten=yok, pantolon=yok, makul, 365 ms
12-05 13:12:49.954  3384  3506 I TShirtLabSelfTest: şeffaf PNG: 131251/292197 piksel saydam (44.9%) — alpha kanalı DOĞRULANDI
12-05 13:12:49.980  3384  3506 I TShirtLabSelfTest: landmark: yaka=328,29 omuz=118..452 kol=56,238 etek=180,531
12-05 13:12:49.981  3384  3506 I TShirtLabSelfTest: kaynak landmark: [328.0, 29.0, 118.0, 78.0, 452.0, 76.0, 56.0, 238.0, 508.0, 232.0, 153.0, 259.0, 415.0, 259.0, 180.0, 531.0, 377.0, 531.0]
12-05 13:12:49.981  3384  3506 I TShirtLabSelfTest: hedef landmark: [497.93503, 321.0, 279.10123, 379.0241, 627.1512, 376.6558, 214.49315, 568.4906, 685.50684, 561.3856, 315.57355, 593.3581, 588.5947, 593.3581, 343.7093, 915.4512, 548.9962, 915.4512]
12-05 13:12:49.982  3384  3506 I TShirtLabSelfTest: otomatik yerleşim: ölçek ×1.18, genişlik ×0.88, sapma %d (17)
12-05 13:12:51.163  3384  3506 I TShirtLabSelfTest: warp + kompozisyon: 983 ms (11 üçgen, 0 katlanmış), toplam 1205 ms
12-05 13:12:51.310  3384  3506 I TShirtLabSelfTest: warped tişört: 170122 opak piksel (12.6% tuval), katmanlı çıktı 900×1500
12-05 13:12:51.323  3384  3506 I TShirtLabSelfTest: bellek: 3840 px kenar → 612×612, Δ 0 MB (heap max 537 MB)
12-05 13:12:51.324  3384  3506 I TShirtLabSelfTest: bellek: 2048 px kenar → 612×612, Δ 0 MB (heap max 537 MB)
12-05 13:12:51.329  3384  3506 I TShirtLabSelfTest: bellek: 1024 px kenar → 612×612, Δ 0 MB (heap max 537 MB)
12-05 13:12:51.507  3384  3506 I TShirtLabSelfTest: TAMAM: uçtan uca akış cihazda tamamlandı.
12-05 13:12:51.508  3384  3506 I TShirtLabSelfTest: Bitti.
```
## preview log
```
--------- beginning of main
12-05 13:12:54.862  3384  3506 I TShirtLabPreview: output: /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview
12-05 13:12:55.193  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_m_slim.png 67027 bytes
12-05 13:12:55.358  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_m_regular.png 68013 bytes
12-05 13:12:55.532  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_m_built.png 68233 bytes
12-05 13:12:55.716  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_f_slim.png 65755 bytes
12-05 13:12:55.853  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_f_regular.png 65939 bytes
12-05 13:12:56.089  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/mannequin_f_curvy.png 67817 bytes
12-05 13:13:09.151  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/cutout_sample.png 40932 bytes
12-05 13:13:09.160  3384  3506 I TShirtLabPreview: placement m_regular: scale=1.0858644 width=0.88 distortion=0.169969
12-05 13:13:09.161  3384  3506 I TShirtLabPreview: source m_regular: [354.0, 32.0, 130.0, 83.0, 487.0, 80.0, 61.0, 258.0, 552.0, 252.0, 166.0, 281.0, 450.0, 281.0, 186.0, 577.0, 413.0, 577.0]
12-05 13:13:09.161  3384  3506 I TShirtLabPreview: target m_regular: [495.38913, 321.0, 281.34354, 376.3791, 622.4787, 373.12152, 215.40985, 566.4054, 684.59015, 559.8902, 315.7437, 591.38025, 587.1229, 591.38025, 334.85492, 912.79614, 551.7672, 912.79614]
12-05 13:13:09.605  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/fit_m_regular_template.png 95401 bytes
12-05 13:13:09.605  3384  3506 I TShirtLabPreview: fit_m_regular template warp 276 ms
12-05 13:13:09.609  3384  3506 I TShirtLabPreview: placement f_regular: scale=1.0568092 width=0.88 distortion=0.20041266
12-05 13:13:09.609  3384  3506 I TShirtLabPreview: source f_regular: [354.0, 32.0, 130.0, 83.0, 487.0, 80.0, 61.0, 258.0, 552.0, 252.0, 166.0, 281.0, 450.0, 281.0, 186.0, 577.0, 413.0, 577.0]
12-05 13:13:09.609  3384  3506 I TShirtLabPreview: target f_regular: [494.17462, 345.0, 285.85638, 398.89728, 617.8636, 395.72684, 221.68695, 583.83887, 678.31305, 577.49805, 319.33612, 608.1455, 583.45386, 608.1455, 337.93597, 920.96106, 549.0442, 920.96106]
12-05 13:13:10.214  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/fit_f_regular_template.png 92265 bytes
12-05 13:13:10.218  3384  3506 I TShirtLabPreview: fit_f_regular template warp 190 ms
12-05 13:13:10.827  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/debug_warp_only.png 44022 bytes
12-05 13:13:11.001  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/debug_shadow_only.png 19729 bytes
12-05 13:13:11.104  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/debug_body_only.png 56993 bytes
12-05 13:13:11.614  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/fit_m_regular_estimated.png 95401 bytes
12-05 13:13:11.614  3384  3506 I TShirtLabPreview: fit_m_regular estimated warp 215 ms
12-05 13:13:12.836  3384  3506 I TShirtLabPreview: saved /storage/emulated/0/Android/data/com.cemil.tshirtlab/files/preview/fit_f_regular_estimated.png 92265 bytes
12-05 13:13:12.836  3384  3506 I TShirtLabPreview: fit_f_regular estimated warp 716 ms
12-05 13:13:12.836  3384  3506 I TShirtLabPreview: done — Bitti
```
## preview files
```
total 952
drwxr-xr-x  2 runner runner  4096 Dec  5 13:13 .
drwxr-xr-x 13 runner runner  4096 Dec  5 13:13 ..
-rw-r--r--  1 runner runner 40932 Dec  5 13:13 cutout_sample.png
-rw-r--r--  1 runner runner 56993 Dec  5 13:13 debug_body_only.png
-rw-r--r--  1 runner runner 19729 Dec  5 13:13 debug_shadow_only.png
-rw-r--r--  1 runner runner 44022 Dec  5 13:13 debug_warp_only.png
-rw-r--r--  1 runner runner 92265 Dec  5 13:13 fit_f_regular_estimated.png
-rw-r--r--  1 runner runner 92265 Dec  5 13:13 fit_f_regular_template.png
-rw-r--r--  1 runner runner 95401 Dec  5 13:13 fit_m_regular_estimated.png
-rw-r--r--  1 runner runner 95401 Dec  5 13:13 fit_m_regular_template.png
-rw-r--r--  1 runner runner 67817 Dec  5 13:13 mannequin_f_curvy.png
-rw-r--r--  1 runner runner 65939 Dec  5 13:13 mannequin_f_regular.png
-rw-r--r--  1 runner runner 65755 Dec  5 13:13 mannequin_f_slim.png
-rw-r--r--  1 runner runner 68233 Dec  5 13:13 mannequin_m_built.png
-rw-r--r--  1 runner runner 68013 Dec  5 13:13 mannequin_m_regular.png
-rw-r--r--  1 runner runner 67027 Dec  5 13:13 mannequin_m_slim.png
```
