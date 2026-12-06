#!/usr/bin/env python3
"""Convert the SCHP ONNX graph to FP16 — and be honest when the CPU runtime cannot use it.

FP16 is *not* a free win on a phone: ONNX Runtime's CPU execution provider has few FP16 kernels for
convolution-heavy graphs. Depending on the opset and the converter this either

  * produces a file the CPU EP refuses to load (error is captured and reported), or
  * produces a file that runs but silently falls back to FP32 per node, so it is *slower and bigger*
    than the INT8 QDQ model while being nominally "FP16".

This script therefore only writes the file and prints what happened; whether FP16 is worth using is
decided by `precision_compare.py` on the measured numbers, not by the label on the file.

Usage:
    python make_fp16.py --model parsing_lip.onnx --out parsing_lip_fp16.onnx
"""
from __future__ import annotations

import argparse
import os
import sys


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--out", required=True)
    args = ap.parse_args()

    try:
        import onnx
        from onnxconverter_common import float16
    except Exception as exc:  # converter missing is a result, not a crash
        print(f"FP16: converter unavailable ({exc})")
        return 0

    model = onnx.load(args.model)
    # keep the input/output in FP32: the app feeds float32 tensors and reads float32 logits, so only
    # the internal graph should become FP16. This is also what makes the comparison fair: the only
    # difference between the models is the arithmetic precision inside the network.
    try:
        converted = float16.convert_float_to_float16(
            model,
            keep_io_types=True,
            disable_shape_infer=True,
        )
    except Exception as exc:
        print(f"FP16: conversion failed ({exc})")
        return 0
    onnx.save(converted, args.out)
    print(f"FP16: wrote {args.out} ({os.path.getsize(args.out)/1e6:.1f} MB, was {os.path.getsize(args.model)/1e6:.1f} MB)")

    # Can the CPU EP actually run it? Measured, not assumed.
    try:
        import numpy as np
        import onnxruntime as ort
        sess = ort.InferenceSession(args.out, providers=["CPUExecutionProvider"])
        name = sess.get_inputs()[0].name
        x = np.random.rand(1, 3, 473, 473).astype(np.float32)
        y = sess.run(None, {name: x})[0]
        print(f"FP16: CPU EP ran it, output {y.shape} {y.dtype}")
        print("FP16: NOTE — running does not prove the kernels are FP16; ORT may up-cast per node.")
        # a cheap honesty check: if the file got *smaller* but runs at the same speed as fp32 it is
        # almost certainly falling back. The timing comparison happens in precision_compare.py.
    except Exception as exc:
        print(f"FP16: CPU EP CANNOT run this graph: {exc}")
        # a file the phone cannot load must not be shipped or compared as if it were a variant
        os.replace(args.out, args.out + ".unusable")
        print(f"FP16: kept {args.out}.unusable for the record; it will not be compared")
    return 0


if __name__ == "__main__":
    sys.exit(main())
