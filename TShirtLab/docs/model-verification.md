# Human parsing model — what it is, where it came from, and the licence chain

This document exists because the brief forbids shipping a model "because its family name is well
known". Every claim below can be checked from the files in this repository or the URLs given.

## 1. The model actually in the APK

| property | value |
|---|---|
| file | `assets/models/parsing_lip_int8.onnx` (bundled in the APK) |
| bytes | 67,288,730 |
| upstream fp32 file | `parsing_lip.onnx`, 266,863,411 B, sha256 `8436e1dae96e2601c373d1ace29c8f0978b16357d9038c17a8ba756cca376dbc` |
| source | `https://huggingface.co/basso4/humanparsing` (mirror: `Longcat2957/humanparsing-onnx`) |
| graph | ONNX IR 7, opset 14, producer `pytorch 2.0.1`, 246 initialisers, ~66.7 M params |
| input | `input.1` float32 `[1,3,473,473]`, RGB, `x/127.5 - 1` (i.e. mean=std=0.5), aspect **squashed** |
| outputs | `1658` `[1,20,119,119]`, `1739` `[1,20,119,119]`, `1734` `[1,2,119,119]` (edge head) |
| class map | 20 classes, LIP label order (0 background … 5 upper-clothes … 13 face, 14/15 arms, 9 pants) |
| quantisation | ONNX Runtime `quantize_dynamic(weight_type=QInt8)`; **100 % class agreement** with fp32 on random inputs, mean refined-mask IoU 0.83 fp32-vs-int8 on real photos |

Verified in CI (`ci-logs` branch): `inspect.txt`, `quantize.txt`, `compare.txt`, `run_lip.txt`,
`run_atr.txt`. The mask outputs are inspected by eye in `docs/quality-tests/`.

## 2. Which upstream this is

The export is an SCHP-style encoder/decoder with a self-correction head — same architecture family,
same three outputs and the same 473-px LIP input as
`GoGoDuck912/Self-Correction-Human-Parsing` (`simple_extractor.py --dataset lip`), whose published
LIP checkpoint reports 59.36 % mIoU on LIP val. We did **not** re-export the weights ourselves: the
ONNX was produced by a third party, which is exactly why the shapes were re-verified from the graph
rather than assumed.

## 3. Licence chain (honest version)

1. **Code**: `Self-Correction-Human-Parsing` is **MIT**, © 2020 Peike Li — LICENSE fetched from
   `raw.githubusercontent.com/GoGoDuck912/Self-Correction-Human-Parsing/master/LICENSE`.
2. **Weights**: the SCHP authors publish the LIP/ATR checkpoints themselves from the repo README
   (Google Drive links). No separate weights licence is stated; they are distributed by the authors
   with the MIT repository. The Hugging Face mirrors assert `license: apache-2.0` in their model
   cards, which is consistent with, but not more authoritative than, the upstream.
3. **Training data**: LIP (`sysu-hcp.net/lip`) is distributed for **academic research**. This is the
   one link in the chain that is *not* clean for commercial redistribution of the weights, and it is
   written down here rather than glossed over. If TShirtLab is ever sold, the LIP-trained weights
   must be swapped for a model trained on a commercially licensed dataset (or a licence obtained).
4. **Our changes**: dynamic INT8 quantisation, the 473-input constant, and all the mask logic in
   `ai/GarmentMaskBuilder.kt` / `research/human_parsing/engine.py` are ours and are covered by this
   repository's licence.

Explicitly **not** used: FASHN Human Parser (commercial licence unverified), and no model was
included merely because its paper is well known.

## 4. Why the worn path uses this and not MobileSAM

MobileSAM is a promptable *object* segmenter: given a tap it returns "the thing under the tap",
including skin, hair, the printed logo, or the hand holding the phone. It has no notion of
*clothing*. Every v0.4.0 complaint (trousers inside the cutout, face in the cutout, neck skin,
"armpit above the shoulder") follows from using it for a job it cannot do. It is still used, and is
correct, for **standalone/flat** garment photos on a plain background.

## 5. Reproducing the verification

```bash
# in GitHub Actions (the prep workflow does all of this automatically)
pip install onnx onnxruntime opencv-python-headless numpy
curl -L -o parsing_lip.onnx https://huggingface.co/basso4/humanparsing/resolve/main/parsing_lip.onnx
python - <<'PY'
import onnxruntime as ort, numpy as np
s = ort.InferenceSession("parsing_lip.onnx", providers=["CPUExecutionProvider"])
print([(i.name, i.shape) for i in s.get_inputs()], [(o.name, o.shape) for o in s.get_outputs()])
PY
python TShirtLab/research/test_segmentation.py --model parsing_lip.onnx \
    --images TShirtLab/test_images --out TShirtLab/test_results --dataset lip --two-pass
```

`TShirtLab/research/human_parsing/dump_reference.py` regenerates the fixtures that the Kotlin
`HumanParsingEngineTest` compares against, so desktop and Android cannot silently drift apart.
