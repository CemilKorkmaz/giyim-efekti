#!/usr/bin/env python3
"""Can the mask be repaired without re-classifying it? — measurement, not a hunch.

v0.5.0 lost fabric in two *independent* ways, and the v0.6.0 device report shows both:

  A. **warp loss** (fixed): the 11-triangle mesh never painted fabric outside its control points.
     See `warp_compare.py`.
  B. **mask loss** (this script): the parser classes the fabric correctly but the *component rule*
     throws real shirt pixels away. Measured on `cb307baa91`: raw upper-clothes 86,492 px, refined
     71,358 px → **15,134 px (17.5 %) deleted**, and the bottom-left histogram of that photo says the
     deleted band is `upper-clothes` (20,297 px) next to `right-arm` (16,964 px). The arm touches the
     shirt, the two blobs merge, and the "keep the biggest component" style rule drops the merged part.

This script answers one question per photo: *if the mask were left alone (or only repaired), how much
more of the real shirt would survive?* It compares four mask variants against the **parser's own
upper-clothes probability field**, which is the closest thing to a reference this data set has:

  raw        upper-clothes pixels, no morphology at all
  current    what v0.5.0 ships (component + morphology + hole filling)
  bounded    raw ∪ (component ∩ dilate(raw)):
             keeps every confident raw pixel, and only lets the component rules ADD pixels that sit
             next to confident fabric — so a rule can never delete fabric again
  prob       bounded ∪ {p(upper-clothes) > 0.5 inside the dilated person torso}

Metrics per variant: area, how much of the raw fabric is retained, how many pixels are outside the
person (leakage), and the distribution of upper-clothes probability inside the added region (a rule
that adds background has low p).

Usage:
    python mask_recovery.py --model parsing_lip_qdq.onnx --images ../test_images --out out/masks
"""
from __future__ import annotations

import argparse
import json
import os
import sys

import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from human_parsing.engine import HumanParser, build_garment_mask  # noqa: E402

UPPER = 5
LIP = ["background", "hat", "hair", "sunglasses", "upper-clothes", "skirt", "pants", "dress",
       "belt", "left-shoe", "right-shoe", "face", "left-leg", "right-leg", "left-arm", "right-arm",
       "bag", "scarf"]


def person_mask(classes: np.ndarray) -> np.ndarray:
    """Everything that is not background — the shape the shirt has to live inside."""
    return (classes != 0).astype(np.uint8) * 255


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--images", required=True)
    ap.add_argument("--out", required=True)
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    parser = HumanParser(args.model, "lip")
    rows = []
    for name in sorted(os.listdir(args.images)):
        if not name.lower().endswith((".jpg", ".jpeg", ".png")):
            continue
        bgr = cv2.imread(os.path.join(args.images, name))
        if bgr is None:
            continue
        p1 = parser.run(bgr)
        classes1, probs1 = p1.class_map, p1.probs
        h, w = classes1.shape

        # two passes, same as the app
        body = classes1 != 0
        crop = None
        if body.mean() >= 0.005:
            ys, xs = np.where(body)
            py, px = int((ys.max() - ys.min()) * 0.08) + 4, int((xs.max() - xs.min()) * 0.08) + 4
            y0, y1 = max(0, ys.min() - py), min(h, ys.max() + py + 1)
            x0, x1 = max(0, xs.min() - px), min(w, xs.max() + px + 1)
            if (y1 - y0) * (x1 - x0) <= 0.92 * h * w:
                crop = (x0, y0, x1, y1)
        if crop:
            p2 = parser.run_cropped(bgr)
            classes, probs = p2.class_map, p2.probs
        else:
            classes, probs = classes1, probs1

        gm = build_garment_mask(type(p1)(classes, probs, p1.labels, p1.output_index, p1.output_shapes, None), "lip")
        current = gm.mask
        raw = ((classes == UPPER) * 255).astype(np.uint8)

        # ---- bounded repair: rules may add, never delete
        k3 = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3))
        k9 = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (9, 9))
        near_raw = cv2.dilate(raw, k9) > 0
        bounded = np.where(near_raw, np.maximum(raw, current), raw).astype(np.uint8)

        # ---- probability completion inside the torso, next to fabric
        torso = cv2.dilate(person_mask(classes), k9)
        prob_fill = ((probs > 0.50) & (near_raw > 0) & (torso > 0)).astype(np.uint8) * 255
        prob = np.maximum(bounded, prob_fill)
        # close only the gaps this created, do not smooth the whole shape
        prob = np.where(cv2.morphologyEx(prob, cv2.MORPH_CLOSE, k3) > 127, prob, 0).astype(np.uint8)

        conf_raw = probs[(raw > 0)].mean() if (raw > 0).any() else 0.0
        def leak(m):
            outside = (m > 0) & (torso == 0)
            return float(outside.sum()) / max(1, (m > 0).sum())
        def keep(m):
            return float(((raw > 0) & (m > 0)).sum()) / max(1, (raw > 0).sum())

        row = {
            "image": name,
            "raw_px": int((raw > 0).sum()),
            "current_px": int((current > 0).sum()),
            "bounded_px": int((bounded > 0).sum()),
            "prob_px": int((prob > 0).sum()),
            "current_keeps_raw": round(keep(current), 4),
            "bounded_keeps_raw": round(keep(bounded), 4),
            "prob_keeps_raw": round(keep(prob), 4),
            "current_leak": round(leak(current), 4),
            "bounded_leak": round(leak(bounded), 4),
            "prob_leak": round(leak(prob), 4),
            "mean_p_inside_raw": round(float(conf_raw), 4),
        }
        rows.append(row)
        print(f"{name:32s} raw {row['raw_px']:7d} current {row['current_px']:7d} "
              f"({row['current_keeps_raw']:6.1%} kept)  bounded {row['bounded_px']:7d} "
              f"({row['bounded_keeps_raw']:6.1%} kept, leak {row['bounded_leak']:5.1%})  "
              f"prob {row['prob_px']:7d} ({row['prob_keeps_raw']:6.1%}, leak {row['prob_leak']:5.1%})")

        # visual: original | current | raw | bounded | prob
        panels = []
        for m in (current, raw, bounded, prob):
            ov = bgr.copy()
            ov[m > 0] = (0.35 * ov[m > 0] + 0.65 * np.array([0, 220, 0])).astype(np.uint8)
            panels.append(ov)
        panels.insert(0, bgr)
        small = [cv2.resize(x, (320, int(320 * h / w))) for x in panels]
        cv2.imwrite(os.path.join(args.out, f"{os.path.splitext(name)[0]}_masks.png"), np.hstack(small))

    with open(os.path.join(args.out, "mask_recovery.json"), "w") as f:
        json.dump(rows, f, indent=2)
    if rows:
        print(f"\nmean raw retained: current {np.mean([r['current_keeps_raw'] for r in rows]):.1%}  "
              f"bounded {np.mean([r['bounded_keeps_raw'] for r in rows]):.1%}  "
              f"prob {np.mean([r['prob_keeps_raw'] for r in rows]):.1%}")
        print(f"mean leakage:      current {np.mean([r['current_leak'] for r in rows]):.1%}  "
              f"bounded {np.mean([r['bounded_leak'] for r in rows]):.1%}  "
              f"prob {np.mean([r['prob_leak'] for r in rows]):.1%}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
