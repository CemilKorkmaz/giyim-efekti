# worn-facebook-tee — device verification (v0.5.0)

Photo: woman in a white printed t-shirt, pink background.
Source: Wikimedia/Openverse, CC-BY-SA (see `TShirtLab/test_images/LICENSES.md`);
also bundled in the APK as `assets/sample/worn_sample.jpg` and used by `SelfTestActivity`.

Everything below was produced **on the Android emulator (x86_64, API 33)** by the real app, not by
a desktop script. It is not a Galaxy S25 measurement; the timings are slower than the phone will be.

| step | file | what it shows |
|---|---|---|
| original | `01_original.jpg` | 1024×683 input |
| semantic classes | `04_semantic-classes-device.png` | 20-class parser output: orange = upper-clothes, green = face, red = hair, blue = right arm, lime = left arm |
| mask overlay | `05_overlay-device.png` | where the extracted mask sits on the photo |
| cutout (opaque copy) | `06_cutout-device.png` | the cutout with alpha composited on white |
| cutout (RGBA) | `07_cutout-rgba.png` | the real deliverable: alpha channel, 84 % transparent |

## Verdict: the cutout contains only fabric

Looking at `07_cutout-rgba.png`: the collar opening is a real opening (the neck is not filled with
skin), the sleeve ends at the arm, the printed logo is intact, and there is **no** face, hair, neck,
arm, hand, leg, trousers or background inside the alpha.

## Measured on the device (`SelfTestActivity` logcat)

```
ayrıştırma model yükleme: 2325 ms          (67 MB QDQ model, cold start)
ayrıştırma: 18314 ms, geçiş=2              (two passes, emulator CPU without XNNPACK)
sınıf oranları: tişört=0.151 yüz=0.034 saç=0.009 pantolon=0.000
maske: 0.156 kapsama, güven=0.98, tür=tshirt
uyarılar: yok
maske içi yabancı: yüz=0 saç=0 pantolon=0
KONTROL: maskede yüz/saç/pantolon YOK
cutout: 590157 saydam piksel (84.4%)
```

The 15–18 s figure is the emulator (software CPU, no XNNPACK for QDQ graphs). On a Galaxy S25 the
INT8 model runs with 8 cores; this must be re-measured on the phone before any speed claim is made.

## Two device-only bugs this test caught (and fixed)

1. `quantize_dynamic()` produced `ConvInteger` nodes → `ORT_NOT_IMPLEMENTED` on Android. Switched to
   QDQ quantisation (`research/quantize_qdq.py`); the emulator then loaded the model.
2. QDQ graphs are rejected by the XNNPACK provider (`FusedNodeAndGraph is not implemented`). The
   parser session is now created on the plain CPU provider with a fallback session if that fails.

A third bug was in the test itself: `Bitmap.copy()` inherits `hasAlpha=false` from the decoded JPEG,
so the first "cutout" PNG was silently 100 % opaque; and `createBitmap` starts blank, so the first
fix produced an empty image. Both were caught by opening the file, which is the only check that
counts.
