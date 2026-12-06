# 12-photo review — what the parser gets right, and where it still fails

These are the desktop reference runs (`research/test_segmentation.py --two-pass`) on the
licence-filtered photo set in `TShirtLab/test_images/`, inspected **by eye** sheet by sheet
(`ci-logs` → `test_results/<id>/original|semantic-classes|overlay|preview`).
Six photos contain a person wearing a t-shirt; the others are hard negatives on purpose.

## Works

| photo | garment | result |
|---|---|---|
| `3a896173f5` | white printed tee, pink background | clean cutout: collar opening real, sleeve ends on the arm, print intact, **no face/hair/arm/pants** |
| `2063070612` | navy tee, mirror selfie, full body | clean tee, trousers and legs correctly excluded |
| `492dd2a8a6` | black tee, pool table | correct tee silhouette, no skin from the hands/arms |
| `66975580f0` | black knotted tee, mirror | tee correct; a second blob (another garment on a chair) is dropped by the component rule |
| `cb307baa91` | dark tee with sunglasses | tee correct; a hand in front of the chest is excluded (it is `left-arm`, not fabric) |
| `d32a83f75b` | dark tee, guitarist, thin strap | tee found (4.8 % of the frame) with correct edges |

## Still fails — written down, not hidden

| photo | problem | cause |
|---|---|---|
| `644f769a2d` | only ~60 % of the shirt, split into two islands | busy stage background; the parser labels the Hawaiian print as `coat` in patches and the confidence filter drops the low-confidence parts |
| `8b45605140` | almost nothing | person is ~8 % of the frame and turned away; the padded crop still leaves the shirt ~40 px tall |
| `adfe43bd2d` | almost nothing (white tee) | white shirt on a bright background + small subject; LIP confuses it with `coat` |
| `d240145327` | nothing | a group photo: several people, the parser is single-person and picks the wrong one |
| `1176417b87` | thin sliver | cardigan worn **over** the tee; `upper-clothes` is mostly the visible tee sliver — the area gate correctly flags it |

## What this review changed

1. **`coat` no longer disqualifies a cutout.** The old rule (`dress|coat|jumpsuit`) rejected 1 of the
   6 good masks. Now only `dress` does; a coat layer is reported as a note.
2. Nothing else was "tuned". The remaining failures are model-capability limits (small subjects,
   flat white fabric, multiple people), not threshold bugs, and pretending otherwise by nudging
   numbers would only move the failure around.

## Next step (not done yet)

These five failures need the 20-photo matrix plus **hand-made reference masks** before any
IoU/Dice number can be quoted. The gate that matters today is stricter and honest: when the parser
is not confident, `GarmentExtractionEngine.Cutout.quality.acceptable` is false and the app sends the
user back to correct the mask instead of fitting a wrong shirt.
