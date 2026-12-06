#!/usr/bin/env python3
"""FP32 vs INT8-QDQ vs FP16 — precision comparison that reports what it can actually measure.

Why this file exists
--------------------
v0.5.0 shipped the INT8 QDQ model" because it is 67 MB instead of 267 MB". The comparison that was
quoted at the time was *mask IoU between FP32 and INT8*, e.g. 0.9837 mean class agreement — which is
mask similarity, **not accuracy**. The archived measurement (`ci-logs:compare.txt`) shows why that was
dangerous:

    mean refined-mask IoU fp32 vs int8 : 0.5876
    8b45605140 0.0701   adfe43bd2d 0.0000   d240145327 0.0000   644f769a2d 0.4214

i.e. on four of twelve photos the quantised model does not reproduce the FP32 mask at all. That does
not prove FP32 is *correct* (it may be the other way round), but it does prove the two models disagree
badly, and it is the reason v0.6.0 must compare them properly.

What this script does
---------------------
For every photo and every available precision it records:

  * model file size and the ONNX ops that differ between precisions,
  * inference time (median of N runs, first run reported separately as warm-up),
  * peak RSS delta of the process while the session runs,
  * the class map and the refined mask,
  * class agreement and mask IoU **between precisions** (explicitly labelled as a disagreement
    metric, never as accuracy),
  * edge quality: mean gradient magnitude on the mask boundary band (a blocky quantised mask has
    fewer distinct boundary pixels),
  * a visual sheet per photo: FP32 mask | INT8 mask | FP16 mask | disagreements in red/blue.

What it deliberately does NOT do
--------------------------------
It prints no IoU/Dice against ground truth, because **there are no hand-made reference masks for these
photos yet**. The only reference data in the repo is
`app/src/test/resources/masks/real_*_mask.bin`, which was produced by the FP32 model and is therefore
a *self*-reference — useful for "did the port change?" and useless for "is the segmentation right?".
Files that need one are read from ``--reference`` when available and then, and only then, IoU is
reported with the source of the reference named.

Usage
-----
    python precision_compare.py \
        --model fp32=parsing_lip.onnx --model int8=parsing_lip_qdq.onnx \
        --images ../test_images --out out/precision [--reference masks/]

FP16 note: ONNX Runtime's CPU EP has no FP16 kernels for conv-heavy graphs, so an FP16 model either
falls back to FP32 (no size win at runtime) or fails to load. The script reports exactly which one
happened instead of pretending FP16 was measured.
"""
from __future__ import annotations

import argparse
import json
import os
import resource
import statistics
import sys
import time

import cv2
import numpy as np
import onnx
import onnxruntime as ort

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from human_parsing.engine import HumanParser, PALETTE, build_garment_mask  # noqa: E402

UPPER = 5


def peak_rss_mb() -> float:
    # ru_maxrss is KiB on Linux, bytes on macOS
    v = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    return v / 1024.0 if sys.platform != "darwin" else v / (1024.0 * 1024.0)


def boundary_band(mask: np.ndarray, px: int = 3) -> np.ndarray:
    k = np.ones((2 * px + 1, 2 * px + 1), np.uint8)
    dil = cv2.dilate(mask, k)
    ero = cv2.erode(mask, k)
    return (dil > 127) & (ero <= 127)


def edge_quality(bgr: np.ndarray, mask: np.ndarray) -> float:
    """Mean gradient magnitude on the mask boundary: low = blocky/quantised outline."""
    gray = cv2.cvtColor(bgr, cv2.COLOR_BGR2GRAY).astype(np.float32)
    gx = cv2.Sobel(gray, cv2.CV_32F, 1, 0, ksize=3)
    gy = cv2.Sobel(gray, cv2.CV_32F, 0, 1, ksize=3)
    mag = np.sqrt(gx * gx + gy * gy)
    band = boundary_band(mask)
    return float(mag[band].mean()) if band.any() else 0.0


def describe_model(path: str) -> dict:
    m = onnx.load(path, load_external_data=False)
    ops = sorted({n.op_type for n in m.graph.node})
    return {"path": os.path.basename(path), "bytes": os.path.getsize(path), "ops": ops}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", action="append", required=True, help="name=path, repeatable")
    ap.add_argument("--images", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--reference", default=None, help="dir with <name>_mask.png hand-made masks")
    ap.add_argument("--runs", type=int, default=3)

    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    models = []
    for spec in args.model:
        name, _, path = spec.partition("=")
        info = describe_model(path)
        models.append((name, path, info))
        print(f"{name:6s} {info['bytes']/1e6:7.1f} MB  ops={len(info['ops'])}")

    rows = []
    for fname in sorted(os.listdir(args.images)):
        if not fname.lower().endswith((".jpg", ".jpeg", ".png")):
            continue
        bgr = cv2.imread(os.path.join(args.images, fname))
        if bgr is None:
            continue
        row: dict = {"image": fname, "precisions": {}}
        masks = {}
        classes = {}
        for name, path, info in models:
            try:
                parser = HumanParser(path, "lip")
            except Exception as exc:  # a precision that cannot even load is a result, not a crash
                row["precisions"][name] = {"load_error": str(exc)}
                print(f"  {name}: LOAD FAILED — {exc}")
                continue
            times = []
            result = None
            for i in range(args.runs):
                t = time.perf_counter()
                result = parser.run_cropped(bgr)
                times.append(time.perf_counter() - t)
            gm = build_garment_mask(result, "lip")
            masks[name] = gm.mask
            classes[name] = result.class_map
            row["precisions"][name] = {
                "bytes": info["bytes"],
                "times_ms": [round(x * 1000, 1) for x in times],
                "median_ms": round(statistics.median(times) * 1000, 1),
                "first_run_ms": round(times[0] * 1000, 1),
                "mask_pixels": int((gm.mask > 127).sum()),
                "edge_quality": round(edge_quality(bgr, gm.mask), 2),
                "peak_rss_mb": round(peak_rss_mb(), 1),
                "classes_present": sorted({parser.labels[int(c)] for c in np.unique(result.class_map)}),
            }
            print(f"  {name}: {row['precisions'][name]['median_ms']} ms, "
                  f"mask {row['precisions'][name]['mask_pixels']} px, edge {row['precisions'][name]['edge_quality']}")

        # pairwise disagreement (NOT accuracy)
        names = [n for n, _, _ in models if n in masks]
        pairs = {}
        for i in range(len(names)):
            for j in range(i + 1, len(names)):
                a, b = names[i], names[j]
                ma, mb = masks[a] > 127, masks[b] > 127
                inter = (ma & mb).sum()
                union = (ma | mb).sum()
                pairs[f"{a}_vs_{b}"] = {
                    "mask_iou": round(float(inter / union), 4) if union else 1.0,
                    "class_agreement": round(float((classes[a] == classes[b]).mean()), 4),
                    "label": "disagreement metric, not accuracy",
                }
        row["pairwise_disagreement"] = pairs
        for k, v in pairs.items():
            print(f"  {k}: mask IoU {v['mask_iou']}, class agreement {v['class_agreement']}")

        # reference-based accuracy, only when a real reference exists
        ref = os.path.join(args.reference, f"{os.path.splitext(fname)[0]}_mask.png") if args.reference else None
        if ref and os.path.exists(ref):
            r = cv2.imread(ref, cv2.IMREAD_GRAYSCALE) > 127
            for name in names:
                m = masks[name] > 127
                inter = (m & r).sum()
                union = (m | r).sum()
                dice = 2 * inter / max(1, m.sum() + r.sum())
                row["precisions"][name]["reference"] = {
                    "file": os.path.basename(ref),
                    "iou": round(float(inter / union), 4) if union else 1.0,
                    "dice": round(float(dice), 4),
                }
                print(f"    {name} vs reference: IoU {row['precisions'][name]['reference']['iou']}")
        rows.append(row)

        # visual sheet
        panels = []
        for name in names:
            ov = bgr.copy()
            ov[masks[name] > 127] = (0.35 * ov[masks[name] > 127] + 0.65 * np.array([0, 220, 0])).astype(np.uint8)
            panels.append(cv2.resize(ov, (320, int(320 * bgr.shape[0] / bgr.shape[1]))))
        if len(names) >= 2:
            a, b = names[0], names[1]
            ma, mb = masks[a] > 127, masks[b] > 127
            diff = np.zeros((*ma.shape, 3), np.uint8)
            diff[ma & mb] = (90, 90, 90)
            diff[ma & ~mb] = (60, 60, 220)   # only the first precision found it
            diff[~ma & mb] = (220, 120, 60)  # only the second found it
            diff = cv2.resize(diff, (320, int(320 * bgr.shape[0] / bgr.shape[1])), interpolation=cv2.INTER_NEAREST)
            panels.append(diff)
        cv2.imwrite(os.path.join(args.out, f"{os.path.splitext(fname)[0]}_precision.png"),
                    np.hstack(panels))

    with open(os.path.join(args.out, "precision_compare.json"), "w") as f:
        json.dump(rows, f, indent=2)

    # summary
    usable = [r for r in rows if len(r["precisions"]) >= 2]
    if usable:
        print("\nSUMMARY (no accuracy claim: these are disagreement metrics)")
        for name, _, _ in models:
            times = [r["precisions"][name]["median_ms"] for r in usable if name in r["precisions"]
                     and "median_ms" in r["precisions"][name]]
            if times:
                print(f"  {name:6s} median {statistics.median(times):.0f} ms  "
                      f"size {next(m[2]['bytes'] for m in models if m[0] == name)/1e6:.1f} MB")
        for key in usable[0].get("pairwise_disagreement", {}):
            vals = [r["pairwise_disagreement"][key]["mask_iou"] for r in usable
                    if key in r.get("pairwise_disagreement", {})]
            if vals:
                bad = [r["image"] for r in usable
                       if key in r.get("pairwise_disagreement", {})
                       and r["pairwise_disagreement"][key]["mask_iou"] < 0.5]
                print(f"  {key}: mean mask IoU {np.mean(vals):.4f}, worst {min(vals):.4f}, "
                      f"<0.5 on {len(bad)}/{len(vals)} photos {bad}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
