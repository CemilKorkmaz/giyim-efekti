#!/usr/bin/env python3
"""Run the reference engine over a folder of photos and write a contact sheet per image.

Outputs per photo (into --out/<stem>/):
    original.png          the input, downscaled to a max side of 1000 for the repo
    raw-mask.png          argmax mask straight from the model (before refinement)
    semantic-classes.png  colour-coded class map
    refined-mask.png      after morphology / component / hole filling
    cutout.png            RGBA, checkerboard-free (alpha only)
    preview.png           cutout composited on a checkerboard, for human inspection
    overlay.png           refined mask drawn on the original, to judge alignment exactly

Plus `report.md` / `report.json` summarising area, confidence and warnings per image.
Nothing is retried or auto-corrected silently: every warning is written down.
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import sys
import time

import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from human_parsing.engine import (PALETTE, HumanParser, build_garment_mask,  # noqa: E402
                                  cutout)


def checker(h: int, w: int, s: int = 16) -> np.ndarray:
    y, x = np.mgrid[0:h, 0:w]
    v = (((x // s) + (y // s)) % 2) * 40 + 195
    return cv2.cvtColor(v.astype(np.uint8), cv2.COLOR_GRAY2BGR)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--images", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--dataset", default="lip", choices=["lip", "atr"])
    ap.add_argument("--max-side", type=int, default=1000)
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--two-pass", action="store_true",
                    help="crop to the person and re-parse at full resolution")
    args = ap.parse_args()

    os.makedirs(args.out, exist_ok=True)
    parser = HumanParser(args.model, args.dataset)
    files = sorted(p for p in glob.glob(os.path.join(args.images, "*"))
                   if p.lower().endswith((".jpg", ".jpeg", ".png")))
    if args.limit:
        files = files[: args.limit]
    if not files:
        print("no input images found", file=sys.stderr)
        return 1

    rows = []
    for path in files:
        bgr = cv2.imread(path)
        if bgr is None:
            continue
        stem = os.path.splitext(os.path.basename(path))[0]
        d = os.path.join(args.out, stem)
        os.makedirs(d, exist_ok=True)

        t0 = time.perf_counter()
        parse = parser.run_cropped(bgr) if args.two_pass else parser.run(bgr)
        gm = build_garment_mask(parse, args.dataset)
        ms = (time.perf_counter() - t0) * 1000

        raw = np.isin(parse.class_map, [5] if args.dataset == "lip" else [4]).astype(np.uint8) * 255
        rgba = cutout(bgr, gm)

        def shrink(img, keep_alpha=False):
            h, w = img.shape[:2]
            k = min(1.0, args.max_side / max(h, w))
            if k >= 1.0:
                return img
            size = (int(w * k), int(h * k))
            interp = cv2.INTER_AREA
            return cv2.resize(img, size, interpolation=interp)

        orig_s = shrink(bgr)
        cv2.imwrite(os.path.join(d, "original.png"), orig_s)
        cv2.imwrite(os.path.join(d, "raw-mask.png"), shrink(raw))
        cmap = PALETTE[np.clip(parse.class_map, 0, len(PALETTE) - 1)][..., ::-1]
        cv2.imwrite(os.path.join(d, "semantic-classes.png"), shrink(cmap))
        m = shrink(gm.mask)
        cv2.imwrite(os.path.join(d, "refined-mask.png"), m)
        cv2.imwrite(os.path.join(d, "cutout.png"), shrink(rgba))

        cut = orig_s.copy()
        a = (m.astype(np.float32) / 255)[..., None]
        small_rgba = shrink(rgba)
        cut_rgba = small_rgba.copy()
        cut_rgba[..., :3] = (small_rgba[..., :3] * (small_rgba[..., 3:] / 255)).astype(np.uint8)
        comp = (cut_rgba[..., :3].astype(np.float32)
                + checker(*orig_s.shape[:2]) * (1 - small_rgba[..., 3:] / 255)).astype(np.uint8)
        cv2.imwrite(os.path.join(d, "preview.png"), comp)

        ov = orig_s.copy()
        ov[m > 127] = (0.45 * ov[m > 127] + 0.55 * np.array([0, 220, 0])).astype(np.uint8)
        cv2.imwrite(os.path.join(d, "overlay.png"), ov)

        rows.append({
            "image": stem,
            "size": [int(bgr.shape[1]), int(bgr.shape[0])],
            "engine_ms": round(ms, 1),
            "area": round(gm.area_fraction, 4),
            "confidence": round(gm.confidence, 3),
            "garment_type": gm.garment_type,
            "classes": gm.classes_present,
            "warnings": gm.warnings,
            "outputs": parse.output_shapes,
        })
        print(f"{stem:24s} {bgr.shape[1]}x{bgr.shape[0]} {ms:6.0f} ms area={gm.area_fraction:.3f} "
              f"conf={gm.confidence:.2f} {gm.garment_type} warn={len(gm.warnings)}")

    with open(os.path.join(args.out, "report.json"), "w") as f:
        json.dump(rows, f, indent=2)
    with open(os.path.join(args.out, "report.md"), "w") as f:
        f.write("# Human parsing reference run\n\n")
        f.write("| image | size | area | conf | type | warnings |\n|---|---|---|---|---|---|\n")
        for r in rows:
            f.write(f"| {r['image']} | {r['size'][0]}x{r['size'][1]} | {r['area']:.1%} | "
                    f"{r['confidence']:.2f} | {r['garment_type']} | "
                    f"{'; '.join(r['warnings']) or '—'} |\n")
    print(f"\n{len(rows)} images processed -> {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
