# Model comparison — what was tried, what was rejected, and why

Every candidate below was checked for **real trained weights** (not just a family name), the actual
class labels, on-device viability and the licence chain. A model that only exists as a paper or a
Colab link is not on this list.

| model | weights | input | labels | size | licence | verdict |
|---|---|---|---|---|---|---|
| **SCHP (LIP)** `basso4/humanparsing` → `parsing_lip.onnx` | ONNX, 266 MB fp32 / **67 MB INT8** | 473×473 | 20 (LIP) incl. upper-clothes, pants, face, arms | 67 MB INT8 in APK | model card says apache-2.0; upstream SCHP code/weights not stated — see `docs/model-verification.md` | **chosen**, best masks on real photos |
| SCHP (ATR) `parsing_atr.onnx` | same repo | 512×512 | 18 (ATR) | 67 MB INT8 | same | rejected: on the same photos it under-segments the shirt badly (see `test_results_atr/`) |
| SegFormer-B2 clothes `mattmdjaga/segformer_b2_clothes` | pytorch, 27.4 M params | 512×512 | 18 (ATR) | ~110 MB fp32 | its own licence not stated; only the SegFormer backbone is BSD-3 | fallback only, slower and no better labels |
| FASHN Human Parser | — | — | — | — | commercial, unverified | **excluded by the brief** |
| MobileSAM (bundled) | 28 + 16 MB ONNX | 1024×1024 | 1 (foreground) | 43 MB | apache-2.0 | kept for **standalone/flat** garments only |
| U²-Net cloth, BiSeNet, DeepLabV3+ variants | no maintained ONNX weights with LIP/ATR labels found | — | — | — | — | not used |

## How the choice was verified

1. `inspect.txt` (from the prep workflow): graph IR, opset, real input/output shapes, param count,
   and that the 20-class output exists (`[1,20,119,119]`).
2. `quantize.txt`: INT8 dynamic quantisation, **100 % class agreement** with fp32 on random inputs,
   mean refined-mask IoU 0.83 on real photos (the disagreements are on images where the fp32 model
   itself finds almost nothing).
3. Visual inspection of `semantic-classes.png`, `refined-mask.png` and `preview.png` for every test
   photo — the only check that actually matters (see `docs/quality-tests/`).
4. Speed: ~0.45 s per image on a GitHub CPU runner for the single pass, ~0.9 s with the two-pass
   refinement. A Galaxy S25 should land in the 2–5 s range; that number must come from
   `SelfTestActivity` on the phone, not from this table.

## Rejected failure modes worth remembering

* **ATR head**: labels the shirt as `dress`/`coat` on real people, and on several photos returns a
  mask that covers trousers and background. LIP won on 6 of 8 photos.
* **One pass only**: a person occupying 20 % of the frame is parsed at ~90 px tall; hems and sleeves
  turn to mush. The two-pass crop fixes it visibly (`preview.png` single vs two-pass sheets).
* **Argmax before upsampling**: produces 119×119 stair-steps at photo resolution. Upsample the
  *logits*, then softmax/argmax.
* **"Keep the largest component"**: keeps background look-alikes (sofa, poster, a second person).
  Score components by confidence × body overlap instead.
