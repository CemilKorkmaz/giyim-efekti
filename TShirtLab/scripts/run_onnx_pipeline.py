#!/usr/bin/env python3
"""
Desktop twin of the Android pipeline. Same pre/post-processing, same ONNX files, same order of
operations — so a mask that looks wrong on a laptop will look wrong on the phone, and vice versa.

    python scripts/run_onnx_pipeline.py --image tee.jpg --point 640 480 \
        --encoder app/src/main/assets/models/mobilesam_encoder.onnx \
        --decoder app/src/main/assets/models/mobilesam_decoder.onnx \
        --out out/tee.png
"""
import argparse
import time

import numpy as np
import onnxruntime as ort
from PIL import Image

SAM = 1024
LOW = 256


def letterbox(image: Image.Image) -> np.ndarray:
    """Aspect preserving, top-left aligned, zero padded — identical to MobileSamEngine.letterbox."""
    w, h = image.size
    scale = SAM / max(w, h)
    nw, nh = max(1, int(w * scale)), max(1, int(h * scale))
    small = np.asarray(image.resize((nw, nh), Image.BILINEAR), dtype=np.float32)
    canvas = np.zeros((SAM, SAM, 3), np.float32)
    canvas[:nh, :nw] = small
    return canvas.transpose(2, 0, 1)[None]


def bilinear(src, sw, sh, dw, dh):
    out = np.empty((dh, dw), np.float32)
    xs = (np.arange(dw) + 0.5) * (sw / dw) - 0.5
    ys = (np.arange(dh) + 0.5) * (sh / dh) - 0.5
    xs = np.clip(xs, 0, sw - 1)
    ys = np.clip(ys, 0, sh - 1)
    x0 = xs.astype(np.int32)
    y0 = ys.astype(np.int32)
    x1 = np.minimum(x0 + 1, sw - 1)
    y1 = np.minimum(y0 + 1, sh - 1)
    wx = xs - x0
    wy = ys - y0
    src = src.reshape(sh, sw)
    top = src[y0][:, x0] * (1 - wx) + src[y0][:, x1] * wx
    bottom = src[y1][:, x0] * (1 - wx) + src[y1][:, x1] * wx
    out = top * (1 - wy)[:, None] + bottom * wy[:, None]
    return out


def clean_mask(alpha, min_ratio):
    import cv2
    kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3))
    mask = cv2.morphologyEx(alpha, cv2.MORPH_CLOSE, kernel, iterations=2)
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, kernel)
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    if contours:
        total = sum(cv2.contourArea(c) for c in contours)
        keep = [c for c in contours if cv2.contourArea(c) >= total * min_ratio]
        if keep and len(keep) != len(contours):
            mask = np.zeros_like(mask)
            cv2.drawContours(mask, keep, -1, 255, -1)
    return mask


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--image", required=True)
    ap.add_argument("--point", nargs=2, type=float, action="append", required=True,
                    help="x y (repeatable); first point is positive")
    ap.add_argument("--negative", nargs=2, type=float, action="append", default=[],
                    help="background point x y")
    ap.add_argument("--encoder", default="app/src/main/assets/models/mobilesam_encoder.onnx")
    ap.add_argument("--decoder", default="app/src/main/assets/models/mobilesam_decoder.onnx")
    ap.add_argument("--threads", type=int, default=4)
    ap.add_argument("--min-component", type=float, default=0.02,
                    help="drop contours smaller than this fraction of the mask (MaskProcessor)")
    ap.add_argument("--out", default="out/cutout.png")
    args = ap.parse_args()

    image = Image.open(args.image).convert("RGB")
    w, h = image.size
    so = ort.SessionOptions()
    so.intra_op_num_threads = args.threads
    encoder = ort.InferenceSession(args.encoder, so)
    decoder = ort.InferenceSession(args.decoder, so)

    t0 = time.time()
    emb = encoder.run(None, {"image": letterbox(image)})[0]
    t1 = time.time()

    scale = SAM / max(w, h)
    pts = [np.array([p[0] * scale, p[1] * scale]) for p in args.point]
    pts += [np.array([p[0] * scale, p[1] * scale]) for p in args.negative]
    labels = [1.0] * len(args.point) + [0.0] * len(args.negative)
    iou, low = decoder.run(None, {
        "image_embeddings": emb,
        "point_coords": np.array([pts], np.float32),
        "point_labels": np.array([labels], np.float32),
        "mask_input": np.zeros((1, 1, LOW, LOW), np.float32),
        "has_mask_input": np.zeros((1,), np.float32),
    })
    t2 = time.time()
    best = int(np.argmax(iou[0]))
    logits = bilinear(low[0, best], LOW, LOW, SAM, SAM)

    cw = int(round(w * scale))
    ch = int(round(h * scale))
    crop = bilinear(logits[:ch, :cw], cw, ch, w, h)
    alpha = (crop > 0).astype(np.uint8) * 255

    # Same clean-up as MaskProcessor.clean(): drop specks, fill small holes.
    alpha = clean_mask(alpha, args.min_component)

    rgba = np.dstack([np.asarray(image), alpha])
    Image.fromarray(rgba, "RGBA").save(args.out)
    print(f"encoder {1000 * (t1 - t0):.0f} ms | decoder {1000 * (t2 - t1):.0f} ms | "
          f"iou={np.round(iou[0], 3).tolist()} best={best} coverage={alpha.mean() / 255:.3f} | {args.out}")


if __name__ == "__main__":
    main()
