#!/usr/bin/env python3
"""Quantise the parser to INT8 in **QDQ** form, which Android ONNX Runtime can actually run.

Why this file exists: `quantize_dynamic()` produces `ConvInteger` nodes. Desktop onnxruntime
implements them, the Android build does **not** — the emulator self test failed with

    ORT_NOT_IMPLEMENTED: Could not find an implementation for ConvInteger(10) node '/conv1/Conv_quant'

QDQ quantisation keeps every convolution in float and stores the weights as INT8 behind
`DequantizeLinear`, so the kernels the phone needs are plain `Conv` + `DequantizeLinear`. Same
model size class (≈67 MB instead of 267 MB), no unsupported operators.

Calibration uses the real photos already in `TShirtLab/test_images` (preprocessed exactly like the
app), because a random-input calibration puts the activation ranges in the wrong place.

Usage:
    python quantize_qdq.py --model parsing_lip.onnx --images ../test_images --out parsing_lip_qdq.onnx
"""
from __future__ import annotations

import argparse
import glob
import os
import sys

import cv2
import numpy as np
from onnxruntime.quantization import (CalibrationDataReader, CalibrationMethod, QuantFormat,
                                      QuantType, quantize_static)
from onnxruntime.quantization.shape_inference import quant_pre_process

INPUT_SIZE = 473


def preprocess_array(bgr: np.ndarray) -> np.ndarray:
    """Exactly the app's preprocessing: RGB, squash-resize to 473, x/127.5-1, NCHW."""
    rgb = cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB).astype(np.float32)
    x = cv2.resize(rgb, (INPUT_SIZE, INPUT_SIZE), interpolation=cv2.INTER_LINEAR) / 127.5 - 1.0
    return np.ascontiguousarray(x.transpose(2, 0, 1)[None, ...])


def preprocess(path: str) -> np.ndarray:
    return preprocess_array(cv2.imread(path))


class Photos(CalibrationDataReader):
    """
    Calibration inputs, optionally enlarged with photometric/geometric variants.

    The v0.5.0 model was calibrated on 12 photos only. `--augment` multiplies that by 4 (horizontal
    flip + two brightness shifts), which is the cheap way to test whether the calibration set was the
    reason the quantised model disagreed with FP32 on some photos.
    """

    def __init__(self, images: str, input_name: str, limit: int = 12, augment: bool = False):
        paths = sorted(p for p in glob.glob(os.path.join(images, "*"))
                       if p.lower().endswith((".jpg", ".jpeg", ".png")))[:limit]
        self.items = []
        for path in paths:
            bgr = cv2.imread(path)
            if bgr is None:
                continue
            self.items.append(preprocess_array(bgr))
            if augment:
                self.items.append(preprocess_array(cv2.flip(bgr, 1)))
                self.items.append(preprocess_array(np.clip(bgr.astype(np.int16) + 28, 0, 255).astype(np.uint8)))
                self.items.append(preprocess_array(np.clip(bgr.astype(np.int16) - 28, 0, 255).astype(np.uint8)))
        self.input_name = input_name
        self.i = 0
        print(f"calibration: {len(self.items)} samples from {len(paths)} photos (augment={augment})")

    def get_next(self):
        if self.i >= len(self.items):
            return None
        item = {self.input_name: self.items[self.i]}
        self.i += 1
        return item

    def rewind(self):
        self.i = 0


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--images", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--calibrate", default="minmax")
    ap.add_argument("--per-tensor", action="store_true",
                    help="per-tensor weight scales (the v0.5.0 model is per-tensor)")
    ap.add_argument("--augment", action="store_true",
                    help="flip + brightness variants in the calibration set (4x samples)")
    args = ap.parse_args()

    import onnxruntime as ort
    sess = ort.InferenceSession(args.model, providers=["CPUExecutionProvider"])
    input_name = sess.get_inputs()[0].name

    tmp = args.model.replace(".onnx", "_pre.onnx")
    quant_pre_process(args.model, tmp, skip_symbolic_shape=True)
    reader = Photos(args.images, input_name, augment=args.augment)
    method = {"minmax": CalibrationMethod.MinMax,
              "percentile": CalibrationMethod.Percentile,
              "entropy": CalibrationMethod.Entropy}[args.calibrate]
    quantize_static(
        tmp,
        args.out,
        reader,
        quant_format=QuantFormat.QDQ,
        activation_type=QuantType.QUInt8,
        weight_type=QuantType.QInt8,
        per_channel=not args.per_tensor,
        calibrate_method=method,
        extra_options={"ActivationSymmetric": False, "WeightSymmetric": True},
    )
    print("fp32 MB", round(os.path.getsize(args.model) / 1e6, 1),
          "qdq MB", round(os.path.getsize(args.out) / 1e6, 1),
          "per_channel", not args.per_tensor, "augment", args.augment)

    # Which operators does the quantised graph need? Anything outside this set is a red flag for
    # the Android build, so it is printed rather than assumed.
    import onnx
    m = onnx.load(args.out, load_external_data=False)
    ops = sorted({n.op_type for n in m.graph.node})
    print("ops:", ", ".join(ops))
    assert "ConvInteger" not in ops, "QDQ quantisation must not emit ConvInteger"

    # Agreement with fp32 on the same photos
    s2 = ort.InferenceSession(args.out, providers=["CPUExecutionProvider"])
    ious = []
    for path in sorted(glob.glob(os.path.join(args.images, "*.jpg")))[:6]:
        x = preprocess(path)
        a = sess.run(None, {input_name: x})[0][0].argmax(0)
        b = s2.run(None, {s2.get_inputs()[0].name: x})[0][0].argmax(0)
        agree = float((a == b).mean())
        print(f"{os.path.basename(path)}: class agreement {agree:.4f}")
        ious.append(agree)
    print("mean class agreement", round(float(np.mean(ious)), 4))
    return 0


if __name__ == "__main__":
    sys.exit(main())
