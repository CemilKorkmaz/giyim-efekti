# Quality tests — index and honest status

The rule for this folder: **never delete a failure**. A folder that only contains good results is a
folder that is lying about something.

| folder | source | engine | state |
|---|---|---|---|
| `worn-facebook-tee/` | real worn photo, CC-BY-SA | human parser (device) | ✅ verified on the emulator: cutout contains only fabric, 0 face/hair/pants pixels in the mask |
| `tee-flat-white/` | flat product photo | MobileSAM + refiner | ⚠️ v0.4.0 leftovers — produced by the old per-tap SAM path before the parser existed; kept as a record |
| `12-photo-review.md` | 12 licence-filtered photos, desktop reference | human parser | ✅ inspected by eye: 6/12 clean, 5 documented failures, 1 ambiguous — see the file |
| `worn-<n>/` (20-photo matrix) | Openverse/Commons, licence-filtered | human parser (desktop reference) | ⏳ **not done yet.** The pipeline exists (`research/test_segmentation.py` writes exactly this layout) but the 20-photo matrix the brief asks for has not been produced, and no hand-verified reference masks exist, so **no IoU/Dice number is claimed anywhere.** |

## What "verified" means here

1. The image was produced by the app running on a device (here: emulator), not by a desktop script.
2. A human opened the file and looked at it. Numbers like mask coverage or predicted IoU are not
   evidence of anything and are not presented as accuracy.
3. The report states which engine version produced it and what was *not* tested.

## Known limitations of the current results

* Only **one** worn photo has been verified end to end on the device so far.
* The 20-photo matrix (10 flat, 10 worn; white/black/beige/printed/logo tees, several skin tones,
  male + female, complex backgrounds, collars, body types) is still outstanding.
* No hand-made reference masks → no IoU/Dice. Mask area % is reported only as a sanity signal.
* The user's own light-blue worn t-shirt has **not** been added as a regression image yet: it is not
  in the repository, and it is the single most valuable test case because it is the photo the bug
  reports came from.
* Emulator timings (≈15–18 s per two-pass parse) are not phone timings. Nothing has been measured
  on the Galaxy S25 yet.

## Reproducing

```bash
# desktop reference (same preprocessing as the app)
python TShirtLab/research/test_segmentation.py \
    --model parsing_lip_qdq.onnx --images TShirtLab/test_images \
    --out TShirtLab/test_results --dataset lip --two-pass

# device: push any photo as worn_sample.jpg and run the self test
adb push my_photo.jpg /sdcard/Android/data/com.cemil.tshirtlab/files/worn_sample.jpg
adb shell am start -n com.cemil.tshirtlab/.SelfTestActivity
adb pull /sdcard/Android/data/com.cemil.tshirtlab/files/parse ./parse-out
```
