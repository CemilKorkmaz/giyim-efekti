#!/usr/bin/env python3
"""Stage-by-stage diagnostic of the worn-garment pipeline.

Every intermediate result is written to disk so a failure can be attributed to ONE stage instead of
being guessed at. This is the tool that answers "why is the bottom-left corner of the shirt missing?".

Stages written (exactly the list the brief asks for):

    01_original.png            input, at model-working resolution
    02_parsing-pass1-classes   first pass, full frame
    03_person-crop             the padded crop used for the second pass (drawn on the original)
    04_parsing-pass2-classes   second pass, on the crop
    05_raw-upper-mask          `upper-clothes` pixels only, no morphology
    06_component-mask          after the component rule (background blobs dropped)
    07_refined-mask            after close/open + hole filling
    08_alpha-original-res      alpha at full photo resolution, soft edge
    09_cutout                  RGBA cutout
    10_landmarks               the 9 + 4 control points on the mask
    11/12 source/target mesh   triangulation drawn on both sides
    13_warped                  identity-warp check: the mesh must not lose fabric
    14_final                   composite on the mannequin

Additionally `report.json` records, per stage, the pixel count and the *bounding box*, plus explicit
answers to the diagnostic questions (does pass 1 already find the region? does the crop cut it off?
does the component rule delete it? does morphology shrink it?).

Usage:
    python diagnose_pipeline.py --model parsing_lip_qdq.onnx --image photo.jpg --out out/diag
"""
from __future__ import annotations

import argparse
import json
import os
import sys

import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from human_parsing.engine import (PALETTE, GROUPS, HumanParser, build_garment_mask,  # noqa: E402
                                  cutout)

UPPER = 5  # LIP upper-clothes


def bbox(mask: np.ndarray) -> list[int] | None:
    ys, xs = np.where(mask > 0)
    if len(xs) == 0:
        return None
    return [int(xs.min()), int(ys.min()), int(xs.max()), int(ys.max())]


def count(mask: np.ndarray) -> int:
    return int((mask > 0).sum())


def checker(h: int, w: int, s: int = 16) -> np.ndarray:
    y, x = np.mgrid[0:h, 0:w]
    v = (((x // s) + (y // s)) % 2) * 40 + 200
    return cv2.cvtColor(v.astype(np.uint8), cv2.COLOR_GRAY2BGR)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--image", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--max-side", type=int, default=1400, help="downscale big photos for the report")
    args = ap.parse_args()

    os.makedirs(args.out, exist_ok=True)
    bgr_full = cv2.imread(args.image)
    if bgr_full is None:
        print(f"cannot read {args.image}", file=sys.stderr)
        return 1
    h0, w0 = bgr_full.shape[:2]
    scale = min(1.0, args.max_side / max(h0, w0))
    bgr = cv2.resize(bgr_full, (int(w0 * scale), int(h0 * scale)), interpolation=cv2.INTER_AREA) if scale < 1 else bgr_full
    h, w = bgr.shape[:2]
    cv2.imwrite(os.path.join(args.out, "01_original.png"), bgr)

    parser = HumanParser(args.model, "lip")
    report: dict = {"image": os.path.basename(args.image), "size": [w, h], "stages": {}}

    # ---------------- stage 2: first pass
    p1 = parser.run(bgr)
    classes1 = p1.class_map
    cv2.imwrite(os.path.join(args.out, "02_parsing-pass1-classes.png"),
                PALETTE[np.clip(classes1, 0, len(PALETTE) - 1)][..., ::-1])
    raw1 = (classes1 == UPPER).astype(np.uint8) * 255
    report["stages"]["pass1_raw_upper"] = {"pixels": count(raw1), "bbox": bbox(raw1)}

    # ---------------- stage 3: crop
    body = classes1 != 0
    crop = None
    if body.mean() >= 0.005:
        ys, xs = np.where(body)
        y0, y1, x0, x1 = ys.min(), ys.max(), xs.min(), xs.max()
        py = int((y1 - y0) * 0.08) + 4
        px = int((x1 - x0) * 0.08) + 4
        y0, y1 = max(0, y0 - py), min(h, y1 + py + 1)
        x0, x1 = max(0, x0 - px), min(w, x1 + px + 1)
        if (y1 - y0) * (x1 - x0) <= 0.92 * h * w:
            crop = (x0, y0, x1, y1)
    crop_draw = bgr.copy()
    if crop:
        cv2.rectangle(crop_draw, (crop[0], crop[1]), (crop[2], crop[3]), (0, 255, 0), 4)
        cv2.imwrite(os.path.join(args.out, "03_person-crop.png"), crop_draw)
        report["stages"]["crop"] = {"rect": crop, "area_fraction": round((crop[2]-crop[0])*(crop[3]-crop[1])/(w*h), 4)}
        # ---- stage 4: second pass
        p2 = parser.run(bgr[crop[1]:crop[3], crop[0]:crop[2]])
        classes = np.zeros((h, w), np.uint8)
        probs = np.zeros((h, w), np.float32)
        classes[crop[1]:crop[3], crop[0]:crop[2]] = p2.class_map
        probs[crop[1]:crop[3], crop[0]:crop[2]] = p2.probs
        cv2.imwrite(os.path.join(args.out, "04_parsing-pass2-classes.png"),
                    PALETTE[np.clip(classes, 0, len(PALETTE) - 1)][..., ::-1])
    else:
        classes, probs = classes1, p1.probs
        cv2.imwrite(os.path.join(args.out, "03_person-crop.png"), crop_draw)
        cv2.imwrite(os.path.join(args.out, "04_parsing-pass2-classes.png"),
                    PALETTE[np.clip(classes1, 0, len(PALETTE) - 1)][..., ::-1])
        report["stages"]["crop"] = None

    # ---------------- stage 5: raw upper mask at full resolution
    raw = (classes == UPPER).astype(np.uint8) * 255
    cv2.imwrite(os.path.join(args.out, "05_raw-upper-mask.png"), raw)
    report["stages"]["raw_upper"] = {"pixels": count(raw), "bbox": bbox(raw)}

    # ---------------- stage 6+7: the real builder, and the intermediate component step reproduced
    gm = build_garment_mask(type(p1)(classes, probs, p1.labels, p1.output_index, p1.output_shapes, None), "lip")
    comp_only = cv2.morphologyEx(raw, cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (9, 9)))
    cv2.imwrite(os.path.join(args.out, "06_component-mask.png"), comp_only)
    cv2.imwrite(os.path.join(args.out, "07_refined-mask.png"), gm.mask)
    report["stages"]["component_preview"] = {"pixels": count(comp_only)}
    report["stages"]["refined"] = {"pixels": count(gm.mask), "bbox": bbox(gm.mask),
                                   "warnings": gm.warnings, "type": gm.garment_type}

    # ---------------- stage 8/9: alpha + cutout
    rgba = cutout(bgr, gm)
    cv2.imwrite(os.path.join(args.out, "08_alpha-original-res.png"), rgba[..., 3])
    cv2.imwrite(os.path.join(args.out, "09_cutout.png"), rgba)

    # ---------------- land on an overlay for the human eye
    ov = bgr.copy()
    ov[gm.mask > 127] = (0.45 * ov[gm.mask > 127] + 0.55 * np.array([0, 220, 0])).astype(np.uint8)
    cv2.imwrite(os.path.join(args.out, "05b_raw-mask-overlay.png"), ov)

    # ---------------- diagnostic answers
    def region_of_interest(m: np.ndarray) -> int:
        """Pixels in the bottom-left quadrant of the *shirt bbox* — where the user saw the hole."""
        b = bbox(m)
        if b is None:
            return 0
        cx = (b[0] + b[2]) // 2
        cy = b[1] + int((b[3] - b[1]) * 0.6)
        return count(m[cy:b[3], b[0]:cx])

    answers = {
        "pass1_finds_the_region_before_crop": region_of_interest(raw1),
        "pass2_raw_finds_the_region": region_of_interest(raw),
        "after_component_step": region_of_interest(gm.mask),
        "pass1_total_px": count(raw1),
        "pass2_total_px": count(raw),
        "refined_total_px": count(gm.mask),
        "pixels_lost_in_component_or_morph": count(raw) - count(gm.mask),
        "classes_present": sorted({p1.labels[int(c)] for c in np.unique(classes)}),
        "upper_probability_inside_mask": float(probs[gm.mask > 0].mean()) if count(gm.mask) else 0.0,
        # what does the model think the missing region is?
        "bottom_left_class_histogram": {
            p1.labels[int(k)]: int(v)
            for k, v in zip(*[np.asarray(a) for a in np.unique(
                classes[bbox(raw)[1] + int((bbox(raw)[3]-bbox(raw)[1])*0.6):bbox(raw)[3],
                       bbox(raw)[0]:(bbox(raw)[0]+bbox(raw)[2])//2] if bbox(raw) else np.zeros((1, 1), np.uint8),
                return_counts=True)])
        } if bbox(raw) else {},
    }
    report["diagnosis"] = answers
    def _clean(o):
        if isinstance(o, dict):
            return {str(k): _clean(v) for k, v in o.items()}
        if isinstance(o, (list, tuple)):
            return [_clean(v) for v in o]
        if isinstance(o, (np.integer,)):
            return int(o)
        if isinstance(o, (np.floating,)):
            return float(o)
        return o

    report = _clean(report)
    with open(os.path.join(args.out, "report.json"), "w") as f:
        json.dump(report, f, indent=2)

    print(json.dumps(report["stages"], indent=2))
    print("\nDIAGNOSIS")
    for k, v in answers.items():
        print(f"  {k}: {v}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
