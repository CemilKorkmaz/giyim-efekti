#!/usr/bin/env python3
"""Desktop harness for the *real* human-parsing engine (SCHP / LIP or ATR heads).

The point of this file is to be the **reference implementation**: whatever the Android app does must
reproduce these numbers, so a mask that looks wrong on a phone can be attributed either to the model
(this script) or to the Android integration.

Pre-processing intentionally mirrors what `ai/HumanParsingEngine.kt` does:

    BGR photo -> RGB -> bilinear resize to 473x473 (aspect *not* preserved, LIP/SCHP convention)
    -> (x/255 - mean)/std with mean=std=0.5 -> CHW float32 batch of 1

Post-processing:

    argmax over the 20 class logits at 473x473 -> bilinear resize of the **class map** back to the
    photo size -> upper-garment mask from the selected class ids.

Usage:
    python test_segmentation.py --model parsing_lip.onnx --images test_images --out test_results
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import time

import cv2
import numpy as np
import onnxruntime as ort

# LIP (20 classes + background) — SCHP recipe
LIP_LABELS = [
    "background", "hat", "hair", "glove", "sunglasses", "upper-clothes", "dress", "coat",
    "socks", "pants", "jumpsuits", "scarf", "skirt", "face", "left-arm", "right-arm",
    "left-leg", "right-leg", "left-shoe", "right-shoe",
]
# ATR (18 classes)
ATR_LABELS = [
    "background", "hat", "hair", "sunglasses", "upper-clothes", "skirt", "pants", "dress",
    "belt", "left-shoe", "right-shoe", "face", "left-leg", "right-leg", "left-arm", "right-arm",
    "bag", "scarf",
]

# Classes that make up "the t-shirt we can cut out". `dress` and `coat` are excluded on purpose:
# they are not t-shirts, and including them was the old pipeline's "dress" failure mode.
UPPER_WEAR = {"lip": [5], "atr": [4]}
EXCLUDED_WEAR = {"lip": [6, 7], "atr": [5, 7]}  # dress, coat

INPUT_SIZE = 473
MEAN = 0.5
STD = 0.5

PALETTE = np.array([
    [0, 0, 0], [128, 0, 0], [255, 0, 0], [0, 85, 0], [170, 0, 51], [255, 85, 0],
    [0, 170, 0], [85, 0, 170], [0, 255, 0], [170, 85, 0], [0, 0, 85], [255, 170, 0],
    [0, 85, 85], [85, 170, 0], [0, 0, 255], [170, 255, 0], [0, 170, 170], [255, 255, 0],
    [0, 255, 255], [255, 255, 255], [85, 85, 255],
], dtype=np.uint8)


def preprocess(bgr: np.ndarray) -> np.ndarray:
    rgb = cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)
    resized = cv2.resize(rgb, (INPUT_SIZE, INPUT_SIZE), interpolation=cv2.INTER_LINEAR)
    x = resized.astype(np.float32) / 255.0
    x = (x - MEAN) / STD
    return np.ascontiguousarray(x.transpose(2, 0, 1)[None, ...])


def postprocess(logits: np.ndarray, size: tuple[int, int]) -> np.ndarray:
    """logits: (1, C, 473, 473) -> class map at (h, w)."""
    logits = logits[0]
    cls = logits.argmax(0).astype(np.uint8)
    h, w = size
    # nearest keeps class ids integral; the model was trained with nearest for the label map
    return cv2.resize(cls, (w, h), interpolation=cv2.INTER_NEAREST)


def upper_garment_mask(class_map: np.ndarray, dataset: str) -> np.ndarray:
    ids = UPPER_WEAR[dataset]
    return np.isin(class_map, ids).astype(np.uint8) * 255


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--images", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--dataset", default="lip", choices=["lip", "atr"])
    ap.add_argument("--limit", type=int, default=0)
    args = ap.parse_args()

    os.makedirs(args.out, exist_ok=True)
    labels = LIP_LABELS if args.dataset == "lip" else ATR_LABELS
    sess = ort.InferenceSession(args.model, providers=["CPUExecutionProvider"])
    in_name = sess.get_inputs()[0].name

    files = sorted(
        p for p in glob.glob(os.path.join(args.images, "*"))
        if p.lower().endswith((".jpg", ".jpeg", ".png"))
    )
    if args.limit:
        files = files[: args.limit]

    rows = []
    for path in files:
        bgr = cv2.imread(path)
        if bgr is None:
            continue
        h, w = bgr.shape[:2]
        t0 = time.perf_counter()
        logits = sess.run(None, {in_name: preprocess(bgr)})[0]
        infer_ms = (time.perf_counter() - t0) * 1000
        cls = postprocess(logits, (h, w))
        mask = upper_garment_mask(cls, args.dataset)

        stem = os.path.splitext(os.path.basename(path))[0]
        cv2.imwrite(os.path.join(args.out, f"{stem}_classes.png"),
                    PALETTE[np.clip(cls, 0, len(PALETTE) - 1)])
        cv2.imwrite(os.path.join(args.out, f"{stem}_mask.png"), mask)

        cut = bgr.copy()
        cut[mask == 0] = 0
        rgba = cv2.cvtColor(bgr, cv2.COLOR_BGR2BGRA)
        rgba[..., 3] = mask
        cv2.imwrite(os.path.join(args.out, f"{stem}_cutout.png"), rgba)

        # simple hard quality signals the Android engine also computes
        fraction = float((mask > 0).mean())
        present = sorted({labels[int(c)] for c in np.unique(cls)} & set(labels))
        rows.append({
            "file": os.path.basename(path),
            "size": [w, h],
            "infer_ms": round(infer_ms, 1),
            "upper_fraction": round(fraction, 4),
            "classes": present,
            "flag_too_small": fraction < 0.02,
            "flag_too_large": fraction > 0.70,
        })
        print(f"{os.path.basename(path):50s} {w}x{h} {infer_ms:6.1f} ms  upper={fraction:.3f}  "
              f"classes={','.join(present)}")

    with open(os.path.join(args.out, "report.json"), "w") as f:
        json.dump({"model": args.model, "dataset": args.dataset, "rows": rows}, f, indent=2)
    if rows:
        mean_ms = sum(r["infer_ms"] for r in rows) / len(rows)
        bad = [r["file"] for r in rows if r["flag_too_small"] or r["flag_too_large"]]
        print(f"\nmean inference {mean_ms:.1f} ms on CPU; flagged {len(bad)}/{len(rows)} images: {bad}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
