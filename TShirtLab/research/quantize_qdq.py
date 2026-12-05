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


def preprocess(path: str) -> np.ndarray:
    bgr = cv2.imread(path)
    rgb = cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB).astype(np.float32)
    x = cv2.resize(rgb, (INPUT_SIZE, INPUT_SIZE), interpolation=cv2.INTER_LINEAR) / 127.5 - 1.0
    return np.ascontiguousarray(x.transpose(2, 0, 1)[None, ...])


class Photos(CalibrationDataReader):
    def __init__(self, images: str, input_name: str, limit: int = 12):
        paths = sorted(p for p in glob.glob(os.path.join(images, "*"))
                       if p.lower().endswith((".jpg", ".jpeg", ".png")))[:limit]
        self.items = [preprocess(p) for p in paths]
        self.input_name = input_name
        self.i = 0
        print(f"calibration: {len(self.items)} photos")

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
    args = ap.parse_args()

    import onnxruntime as ort
    sess = ort.InferenceSession(args.model, providers=["CPUExecutionProvider"])
    input_name = sess.get_inputs()[0].name

    tmp = args.model.replace(".onnx", "_pre.onnx")
    quant_pre_process(args.model, tmp, skip_symbolic_shape=True)
    reader = Photos(args.images, input_name)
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
        per_channel=False,
        calibrate_method=method,
        extra_options={"ActivationSymmetric": False, "WeightSymmetric": True},
    )
    print("fp32 MB", round(os.path.getsize(args.model) / 1e6, 1),
          "qdq MB", round(os.path.getsize(args.out) / 1e6, 1))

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
