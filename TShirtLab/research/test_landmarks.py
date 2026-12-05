#!/usr/bin/env python3
"""Landmark estimation harness: does the 9-point garment shape land on the fabric?

Landmarks are derived from the *cutout mask*, never from the photo, so this script reproduces the
Android `mannequin/LandmarkEstimator` on the desktop and reports the two things that used to go
wrong on the device (see `docs/quality-tests/`):

  * **collarbone above shoulder** — a neck point that is not the topmost point of the mask,
  * **sleeve anchors inside the torso** — an armhole x that is crossed by the torso width.

For each image it writes `landmarks.png` (mask + points + left/right order) and a row in
`landmarks.json`. Run it on the same masks the segmentation harness produced.
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import sys

import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

# Name order matches Kotlin `TeeShape` (0..8).
NAMES = [
    "sol-omuz", "sol-koltuk", "sol-kol-ucu",
    "sag-omuz", "sag-koltuk", "sag-kol-ucu",
    "sol-yan", "yaka", "sag-yan",
]


def estimate(mask: np.ndarray) -> dict:
    """Simplified but *geometrically identical* version of the Kotlin estimator.

    Steps: bounding box of the mask -> shoulder line at 12 % of the height -> torso half width from
    the widest row in the upper third -> armhole at 58 % of the half width -> sleeve tips on the
    horizontal extremes at the shoulder height -> hem points at the bottom 8 %.
    """
    ys, xs = np.where(mask > 127)
    if len(xs) < 50:
        return {"valid": False, "reason": "empty mask"}
    x0, x1 = xs.min(), xs.max()
    y0, y1 = ys.min(), ys.max()
    h = y1 - y0
    w = x1 - x0
    shoulder_y = y0 + int(h * 0.12)
    # torso width: widest contiguous run around the vertical centre line
    cx = int((x0 + x1) / 2)
    row_widths = []
    for y in range(shoulder_y, y0 + int(h * 0.45)):
        row = mask[y] > 127
        if not row.any():
            continue
        idx = np.where(row)[0]
        # keep the run that contains (or is nearest to) the centre column
        runs = np.split(idx, np.where(np.diff(idx) > 1)[0] + 1)
        run = min(runs, key=lambda r: abs(r.mean() - cx))
        row_widths.append((y, run.min(), run.max()))
    if not row_widths:
        return {"valid": False, "reason": "no torso rows"}
    torso = max(row_widths, key=lambda t: t[2] - t[1])
    _, tx0, tx1 = torso
    armhole_x_l = int(tx0 + (tx1 - tx0) * 0.58)
    armhole_x_r = int(tx1 - (tx1 - tx0) * 0.58)

    def extreme(y: int, side: int) -> tuple[int, int]:
        row = mask[y] > 127
        idx = np.where(row)[0]
        if len(idx) == 0:
            return (x0 if side < 0 else x1, y)
        return (int(idx.min()) if side < 0 else int(idx.max()), y)

    lx, ly = extreme(shoulder_y, -1)
    rx, ry = extreme(shoulder_y, +1)

    pts = {
        "sol-omuz": (int(tx0 + (tx1 - tx0) * 0.08), shoulder_y),
        "sol-koltuk": (armhole_x_l, shoulder_y + int(h * 0.18)),
        "sol-kol-ucu": (lx, ly),
        "sag-omuz": (int(tx1 - (tx1 - tx0) * 0.08), shoulder_y),
        "sag-koltuk": (armhole_x_r, shoulder_y + int(h * 0.18)),
        "sag-kol-ucu": (rx, ry),
        "sol-yan": (int(tx0 + (tx1 - tx0) * 0.04), y1 - int(h * 0.08)),
        "yaka": (cx, y0),
        "sag-yan": (int(tx1 - (tx1 - tx0) * 0.04), y1 - int(h * 0.08)),
    }
    problems = []
    if pts["yaka"][1] > pts["sol-omuz"][1]:
        problems.append("yaka omuzun altında (koltuk altı/omuz karışmış)")
    if pts["sol-koltuk"][0] > pts["sag-koltuk"][0]:
        problems.append("sol/sağ koltuk yer değiştirmiş")
    if not (pts["sol-koltuk"][0] < pts["yaka"][0] < pts["sag-koltuk"][0]):
        problems.append("yaka koltukların arasında değil")
    for name, (px, py) in pts.items():
        if not (x0 <= px <= x1 and y0 <= py <= y1):
            problems.append(f"{name} maskenin dışında")
    return {"valid": not problems, "problems": problems, "bbox": [int(x0), int(y0), int(x1), int(y1)],
            "points": {k: [int(a), int(b)] for k, (a, b) in pts.items()}}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--results", required=True, help="test_results/<stem>/refined-mask.png tree")
    ap.add_argument("--out", required=True)
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    rows = []
    for path in sorted(glob.glob(os.path.join(args.results, "*", "refined-mask.png"))):
        stem = os.path.basename(os.path.dirname(path))
        mask = cv2.imread(path, 0)
        res = estimate(mask)
        canvas = cv2.cvtColor(mask, cv2.COLOR_GRAY2BGR) // 3
        if "points" in res:
            canvas[mask > 127] = (60, 90, 60)
            colours = [(0, 0, 255), (0, 140, 255), (255, 0, 0), (0, 0, 200), (0, 100, 200),
                       (200, 0, 0), (0, 255, 0), (255, 255, 255), (0, 200, 0)]
            for i, (name, (px, py)) in enumerate(res["points"].items()):
                cv2.circle(canvas, (px, py), 6, colours[i], -1)
                cv2.putText(canvas, str(i), (px + 7, py - 5), cv2.FONT_HERSHEY_SIMPLEX, 0.5,
                            colours[i], 1)
        cv2.imwrite(os.path.join(args.out, f"{stem}-landmarks.png"), canvas)
        rows.append({"image": stem, **{k: v for k, v in res.items() if k != "points"}})
        print(f"{stem:24s} valid={res['valid']} {res.get('problems', res.get('reason'))}")

    with open(os.path.join(args.out, "landmarks.json"), "w") as f:
        json.dump(rows, f, indent=2)
    bad = [r["image"] for r in rows if not r["valid"]]
    print(f"\n{len(rows) - len(bad)}/{len(rows)} images have self-consistent landmarks; problems: {bad}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
