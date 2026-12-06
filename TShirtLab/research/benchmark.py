#!/usr/bin/env python3
"""Benchmark the parser on every photo in a folder and print a table the release notes can quote.

Rows: total engine time, mask refinement time, peak memory of the process, garment area, warnings.
The phone is slower than a GitHub runner, so treat the `*_desktop` columns as a *lower bound* and
compare them with `SelfTestActivity` output from the actual Galaxy S25.
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import resource
import sys
import time

import cv2

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from human_parsing.engine import build_garment_mask  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--images", required=True)
    ap.add_argument("--out", default="benchmark.json")
    ap.add_argument("--runs", type=int, default=2)
    args = ap.parse_args()

    from human_parsing.engine import HumanParser
    parser = HumanParser(args.model, "lip")
    rows = []
    for path in sorted(glob.glob(os.path.join(args.images, "*"))):
        if not path.lower().endswith((".jpg", ".jpeg", ".png")):
            continue
        bgr = cv2.imread(path)
        if bgr is None:
            continue
        best = None
        for _ in range(args.runs):
            t0 = time.perf_counter()
            parse = parser.run_cropped(bgr)
            t1 = time.perf_counter()
            gm = build_garment_mask(parse, "lip")
            t2 = time.perf_counter()
            row = {
                "image": os.path.basename(path),
                "size": [int(bgr.shape[1]), int(bgr.shape[0])],
                "parse_ms": round((t1 - t0) * 1000, 1),
                "mask_ms": round((t2 - t1) * 1000, 1),
                "passes": 2 if parse.crop else 1,
                "area": round(gm.area_fraction, 4),
                "warnings": gm.warnings,
            }
            if best is None or row["parse_ms"] < best["parse_ms"]:
                best = row
        rows.append(best)
        print(f"{best['image']:24s} parse {best['parse_ms']:7.1f} ms  mask {best['mask_ms']:5.1f} ms "
              f"passes={best['passes']} area={best['area']:.3f}")

    peak_mb = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024
    summary = {
        "rows": rows,
        "mean_parse_ms": round(sum(r["parse_ms"] for r in rows) / len(rows), 1) if rows else None,
        "mean_mask_ms": round(sum(r["mask_ms"] for r in rows) / len(rows), 1) if rows else None,
        "peak_rss_mb": round(peak_mb, 1),
    }
    with open(args.out, "w") as f:
        json.dump(summary, f, indent=2)
    print(f"\nmean parse {summary['mean_parse_ms']} ms, mask {summary['mean_mask_ms']} ms, "
          f"peak RSS {summary['peak_rss_mb']} MB -> {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
