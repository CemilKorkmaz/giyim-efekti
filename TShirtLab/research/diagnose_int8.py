#!/usr/bin/env python3
"""Why does the INT8 QDQ model disagree with FP32 on some photos and not others?

`precision_compare.py` measured the *size* of the disagreement. This script measures its *cause*.
Four hypotheses, each with a number attached, run on the same photos:

H1 **The two-pass crop is a feedback loop.** `run_cropped` uses the model's own first-pass silhouette
   to choose the crop box. If INT8's first pass is slightly different, the crop moves, and a small
   logit error becomes a large mask error. Test: run INT8 on the *FP32 crop* and on *its own crop*.
   If "same box" agreement is much higher, the crop loop — not precision — is responsible.

H2 **Global logit drift.** A systematic shift in one class's logits flips many borderline pixels.
   Test: mean/median per-class logit delta over the whole photo, and the argmax-confusion pairs of
   the disagreeing pixels.

H3 **Preprocessing/geometry mismatch.** Test: identical input tensor to both sessions, compare the
   473x473 argmax directly (no resize, no crop). Any disagreement here is pure arithmetic.

H4 **Input-scale sensitivity.** Quantisation error is largest where activations are. Test: correlate
   the per-photo disagreement rate with the photo's mean brightness / contrast.

Usage:
    python diagnose_int8.py --fp32 parsing_lip.onnx --int8 parsing_lip_qdq.onnx --images photos --out diag
"""
from __future__ import annotations

import argparse
import glob
import json
import os
import sys

import cv2
import numpy as np
import onnxruntime as ort

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from human_parsing.engine import HumanParser, LIP_LABELS, build_garment_mask  # noqa: E402


def iou(a: np.ndarray, b: np.ndarray) -> float:
    a, b = a > 127, b > 127
    u = np.logical_or(a, b).sum()
    return 1.0 if u == 0 else float(np.logical_and(a, b).sum() / u)


def raw_logits(sess: ort.InferenceSession, x: np.ndarray) -> np.ndarray:
    outs = sess.run(None, {sess.get_inputs()[0].name: x})
    for o in outs:
        if o.ndim == 4 and o.shape[1] == len(LIP_LABELS):
            return o[0]
    raise RuntimeError("no parsing head")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--fp32", required=True)
    ap.add_argument("--int8", required=True)
    ap.add_argument("--images", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--limit", type=int, default=12)
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    fp = HumanParser(args.fp32, "lip")
    iq = HumanParser(args.int8, "lip")
    s_fp = ort.InferenceSession(args.fp32, providers=["CPUExecutionProvider"])
    s_iq = ort.InferenceSession(args.int8, providers=["CPUExecutionProvider"])

    paths = [p for p in sorted(glob.glob(os.path.join(args.images, "*")))
             if p.lower().endswith((".jpg", ".jpeg", ".png"))][:args.limit]

    rows = []
    for path in paths:
        name = os.path.basename(path)
        bgr = cv2.imread(path)
        x = fp.preprocess(bgr)

        # ---------------- H3: identical input tensor, no crop, no resize
        lf = raw_logits(s_fp, x)
        li = raw_logits(s_iq, x)
        diff_tensor = float(np.abs(lf - li).mean())
        same_tensor = float((lf.argmax(0) == li.argmax(0)).mean())

        # ---------------- H1: crop feedback
        fp_crop = fp.run_cropped(bgr)
        iq_crop = iq.run_cropped(bgr)
        m_fp = build_garment_mask(fp_crop, "lip").mask
        m_iq = build_garment_mask(iq_crop, "lip").mask

        # INT8 forced through the FP32 crop box
        if fp_crop.crop is not None:
            x0, y0, x1, y1 = fp_crop.crop
        else:
            x0, y0, x1, y1 = 0, 0, bgr.shape[1], bgr.shape[0]
        crop_img = bgr[y0:y1, x0:x1]
        iq_same_box = iq._run_once(crop_img, full=False)
        m_same = np.zeros(bgr.shape[:2], np.uint8)
        p_same = np.zeros(bgr.shape[:2], np.float32)
        m_same[y0:y1, x0:x1] = iq_same_box.class_map
        p_same[y0:y1, x0:x1] = iq_same_box.probs
        from human_parsing.engine import ParseResult
        m_same_mask = build_garment_mask(
            ParseResult(m_same, p_same, iq_same_box.labels, iq_same_box.output_index, iq_same_box.output_shapes),
            "lip").mask

        # ---------------- H2: logit drift on the same tensor
        # class-wise mean delta, and the confusion pairs of the pixels that flip
        cls_delta = (li - lf).mean(axis=(1, 2))
        a = lf.argmax(0)
        b = li.argmax(0)
        flip = a != b
        pairs: dict[str, int] = {}
        if flip.any():
            av, bv = a[flip], b[flip]
            order = np.argsort(av.astype(np.int32) * 100 + bv)
            av, bv = av[order], bv[order]
            change = np.r_[True, (av[1:] != av[:-1]) | (bv[1:] != bv[:-1])]
            idx = np.where(change)[0]
            starts = idx
            ends = np.r_[idx[1:], len(av)]
            for s, e in zip(starts, ends):
                key = f"{LIP_LABELS[int(av[s])]}→{LIP_LABELS[int(bv[s])]}"
                pairs[key] = pairs.get(key, 0) + int(e - s)
            pairs = dict(sorted(pairs.items(), key=lambda kv: -kv[1])[:6])

        # ---------------- H4: is disagreement explained by the photo or by the model
        gray = cv2.cvtColor(bgr, cv2.COLOR_BGR2GRAY).astype(np.float32)

        row = {
            "image": name,
            "mean_brightness": round(float(gray.mean()), 1),
            "contrast": round(float(gray.std()), 1),
            "tensor_mean_abs_logit_delta": round(diff_tensor, 4),
            "tensor_class_agreement": round(same_tensor, 5),
            "mask_iou_own_crops": round(iou(m_fp, m_iq), 4),
            "mask_iou_same_crop_box": round(iou(m_fp, m_same_mask), 4),
            "mask_pixels_fp32": int((m_fp > 127).sum()),
            "mask_pixels_int8_own_crop": int((m_iq > 127).sum()),
            "mask_pixels_int8_same_box": int((m_same_mask > 127).sum()),
            "crop_fp32": [int(x0), int(y0), int(x1), int(y1)],
            "crop_int8": [int(v) for v in (iq_crop.crop or (0, 0, bgr.shape[1], bgr.shape[0]))],
            "largest_class_deltas": {
                LIP_LABELS[i]: round(float(cls_delta[i]), 4)
                for i in np.argsort(-np.abs(cls_delta))[:5]
            },
            "top_confusions": pairs,
        }
        rows.append(row)
        print(f"{name}: tensor-agree {same_tensor:.4f} | IoU own-crops {row['mask_iou_own_crops']:.4f} "
              f"| IoU same-box {row['mask_iou_same_crop_box']:.4f}")

    with open(os.path.join(args.out, "diagnose_int8.json"), "w") as f:
        json.dump(rows, f, indent=2, ensure_ascii=False)

    # ---------------- verdicts, computed not asserted
    own = np.array([r["mask_iou_own_crops"] for r in rows])
    same = np.array([r["mask_iou_same_crop_box"] for r in rows])
    tens = np.array([r["tensor_class_agreement"] for r in rows])
    bright = np.array([r["mean_brightness"] for r in rows])

    def corr(a: np.ndarray, b: np.ndarray) -> float:
        if a.std() == 0 or b.std() == 0:
            return float("nan")
        return float(np.corrcoef(a, b)[0, 1])

    lines = []
    lines.append("INT8 vs FP32 — cause analysis")
    lines.append("=" * 60)
    lines.append(f"photos: {len(rows)}")
    lines.append("")
    lines.append(f"H3 arithmetic only (identical 473x473 tensor): class agreement "
                 f"min {tens.min():.5f} / mean {tens.mean():.5f} / max {tens.max():.5f}")
    lines.append(f"   mean |logit delta| across photos: "
                 f"{np.mean([r['tensor_mean_abs_logit_delta'] for r in rows]):.4f}")
    lines.append("")
    lines.append(f"H1 crop feedback: refined-mask IoU with own crops mean {own.mean():.4f}, "
                 f"with the FP32 crop box forced on INT8 mean {same.mean():.4f}")
    delta = same - own
    lines.append(f"   IoU gain from removing the crop feedback: mean {delta.mean():+.4f}, "
                 f"max {delta.max():+.4f} ({rows[int(delta.argmax())]['image']})")
    lines.append("")
    lines.append(f"H4 brightness correlation with same-box IoU: {corr(bright, same):+.3f} "
                 f"(n={len(rows)}; no causal claim on such a small n)")
    lines.append("")
    lines.append("Per-photo table (all values measured):")
    for r in rows:
        lines.append(f"  {r['image']:18s} bright {r['mean_brightness']:5.1f} "
                     f"tensor {r['tensor_class_agreement']:.5f} "
                     f"own-crop IoU {r['mask_iou_own_crops']:.4f} "
                     f"same-box IoU {r['mask_iou_same_crop_box']:.4f} "
                     f"px fp32 {r['mask_pixels_fp32']:6d} int8 {r['mask_pixels_int8_own_crop']:6d}")
        if r["top_confusions"]:
            lines.append(f"      flips: " + ", ".join(f"{k} {v}" for k, v in r["top_confusions"].items()))
        lines.append(f"      largest logit deltas: " +
                     ", ".join(f"{k} {v:+.3f}" for k, v in r["largest_class_deltas"].items()))

    text = "\n".join(lines)
    with open(os.path.join(args.out, "diagnose_int8.txt"), "w") as f:
        f.write(text + "\n")
    print("\n" + text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
