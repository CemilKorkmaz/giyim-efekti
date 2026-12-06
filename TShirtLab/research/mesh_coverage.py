#!/usr/bin/env python3
"""How much of the garment does the 13-point / 11-triangle mesh actually cover?

The v0.5.0 device report was: "a large piece of fabric is missing at the bottom-left of the shirt"
and "the left and right hems are not the same length". Both are *warp* symptoms, and the warp only
ever paints the 11 triangles. Anything the mask contains outside those triangles is silently dropped.

This script reproduces `mannequin/LandmarkEstimator` + `GarmentShape.derive` + `TeeMesh` on the
desktop and measures, per photo:

  * mask area vs. mesh area (fabric the mesh never covers),
  * where the uncovered fabric is (left/right × top/middle/bottom of the garment bbox),
  * whether the mesh's hem edge is horizontal when the estimated hem points disagree,
  * whether the mesh covers the *bottom-left* of the mask specifically.

Usage:
    python mesh_coverage.py --model parsing_lip_qdq.onnx --images ../test_images --out out/mesh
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

# --- vertex ids, same as TeeMesh.kt
C, LS, RS, LE, RE, LA, RA, LH, RH, LEB, REB, LW, RW = range(13)
TRIANGLES = [(C, LS, LA), (C, LA, RA), (C, RA, RS), (LA, LW, RW), (LA, RW, RA),
             (LW, LH, RH), (LW, RH, RW), (LS, LE, LEB), (LS, LEB, LA), (RS, REB, RE), (RS, REB, RA)]


def outline(mask: np.ndarray):
    h, w = mask.shape
    left = np.full(h, -1)
    right = np.full(h, -1)
    for y in range(h):
        xs = np.where(mask[y] > 127)[0]
        if len(xs):
            left[y], right[y] = xs.min(), xs.max()
    return left, right


def estimate(mask: np.ndarray) -> dict:
    """Python port of LandmarkEstimator.estimate (geometry part) — good enough for coverage tests."""
    left, right = outline(mask)
    h, w = mask.shape
    rows = np.where(left >= 0)[0]
    if len(rows) < 10:
        return {}
    y0, y1 = int(rows.min()), int(rows.max())
    bodyH = max(1, y1 - y0)

    # armpit: biggest sustained inward step of the left outline (same rule as Kotlin)
    armpit = y0 + int(0.35 * bodyH)
    best = 0
    for y in range(y0 + 3, min(y1 - 3, y0 + int(0.80 * bodyH))):
        if left[y - 3] < 0 or left[y + 3] < 0:
            continue
        jump = int(left[y] - left[y - 3])
        sustained = abs(int(left[y + 3]) - int(left[y])) <= max(2, jump // 2)
        if jump > best and sustained:
            best, armpit = jump, y
    ay = int(np.clip(armpit, y0, y1 - 1))
    lx, rx = int(left[ay]), int(right[ay])
    if lx < 0:
        lx, rx = int(left[y0 + int(0.4 * bodyH)]), int(right[y0 + int(0.4 * bodyH)])
    cx = (lx + rx) // 2
    shoulder_y = y0 + int(0.10 * bodyH)
    if left[shoulder_y] < 0:
        shoulder_y = y0 + int(0.15 * bodyH)

    # hem: bottom of the mask, taken at the left and right thirds (where the fabric really ends)
    hem_y = y1
    left_hem_x = int(left[min(h - 1, hem_y)] if left[min(h - 1, hem_y)] >= 0 else lx)
    right_hem_x = int(right[min(h - 1, hem_y)] if right[min(h - 1, hem_y)] >= 0 else rx)

    # sleeve ends: extreme columns at sleeve height
    sleeve_y = y0 + int(0.28 * bodyH)
    if left[sleeve_y] < 0:
        sleeve_y = y0 + int(0.20 * bodyH)
    pts = {
        C: (cx, y0 + int(0.03 * bodyH)),
        LS: (int(lx + (rx - lx) * 0.06), shoulder_y),
        RS: (int(rx - (rx - lx) * 0.06), shoulder_y),
        LE: (int(left[sleeve_y]) if left[sleeve_y] >= 0 else lx, sleeve_y),
        RE: (int(right[sleeve_y]) if right[sleeve_y] >= 0 else rx, sleeve_y),
        LA: (lx, ay),
        RA: (rx, ay),
        LH: (left_hem_x, hem_y),
        RH: (right_hem_x, hem_y),
    }
    # derive(): cuff corner + waist on the garment's own side line
    def lerp(a, b, t):
        return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)

    waist_y = int(minOf(pts[LS][1], pts[RS][1]) + (maxOf(pts[LH][1], pts[RH][1]) - minOf(pts[LS][1], pts[RS][1])) * 0.72)
    lc = lerp(pts[LE], pts[LA], 0.34)
    rc = lerp(pts[RE], pts[RA], 0.34)
    pts[LEB] = (int(lc[0]), int(lc[1] + (pts[LA][1] - pts[LE][1]) * 0.45))
    pts[REB] = (int(rc[0]), int(rc[1] + (pts[RA][1] - pts[RE][1]) * 0.45))
    pts[LW] = (int(pts[LA][0] + (pts[LH][0] - pts[LA][0]) * 0.85), waist_y)
    pts[RW] = (int(pts[RA][0] + (pts[RH][0] - pts[RA][0]) * 0.85), waist_y)
    return pts


def minOf(a, b):
    return a if a < b else b


def maxOf(a, b):
    return a if a > b else b


def mesh_mask(pts: dict, shape) -> np.ndarray:
    canvas = np.zeros(shape, np.uint8)
    poly = np.array([[pts[t[0]][0], pts[t[0]][1]] for t in TRIANGLES]
                    + [[pts[t[1]][0], pts[t[1]][1]] for t in TRIANGLES]
                    + [[pts[t[2]][0], pts[t[2]][1]] for t in TRIANGLES], np.int32)
    for a, b, c in TRIANGLES:
        tri = np.array([pts[a], pts[b], pts[c]], np.int32)
        cv2.fillPoly(canvas, [tri], 255)
    return canvas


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
        parse = parser.run_cropped(bgr)
        gm = build_garment_mask(parse, "lip")
        mask = gm.mask
        pts = estimate(mask)
        if not pts:
            continue
        mm = mesh_mask(pts, mask.shape)
        mask_b = mask > 127
        mm_b = mm > 127
        covered = (mask_b & mm_b).sum()
        total = mask_b.sum()
        lost = total - covered
        # where is the loss?
        ys, xs = np.where(mask_b)
        bx0, bx1, by0, by1 = xs.min(), xs.max(), ys.min(), ys.max()
        midx = (bx0 + bx1) // 2
        thirds = np.linspace(by0, by1, 4).astype(int)
        grid = {}
        for i, (yy0, yy1) in enumerate(zip(thirds[:-1], thirds[1:])):
            for j, (xx0, xx1) in enumerate([(bx0, midx), (midx, bx1)]):
                sub = mask_b[yy0:yy1, xx0:xx1]
                if sub.sum() == 0:
                    continue
                lost_sub = (sub & ~mm_b[yy0:yy1, xx0:xx1]).sum()
                grid[f"{'L' if j == 0 else 'R'}{i + 1}"] = round(float(lost_sub / sub.sum()), 3)
        row = {
            "image": name,
            "mask_px": int(total),
            "mesh_px": int(mm_b.sum()),
            "covered_px": int(covered),
            "lost_fraction_of_mask": round(float(lost / max(1, total)), 4),
            "loss_by_region": grid,
            "hem_left_y": pts[LH][1], "hem_right_y": pts[RH][1],
            "hem_skew_px": abs(pts[LH][1] - pts[RH][1]),
        }
        rows.append(row)
        print(f"{name:34s} lost {row['lost_fraction_of_mask']*100:5.1f}% of mask  "
              f"regions {grid}  hem skew {row['hem_skew_px']}px")

    with open(os.path.join(args.out, "mesh_coverage.json"), "w") as f:
        json.dump(rows, f, indent=2)
    if rows:
        worst = max(rows, key=lambda r: r["lost_fraction_of_mask"])
        print(f"\nworst: {worst['image']} loses {worst['lost_fraction_of_mask']*100:.1f}% of the fabric")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
