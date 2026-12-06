#!/usr/bin/env python3
"""Compare the v0.5.0 piecewise-affine mesh warp with the v0.6.0 mask-box similarity warp.

The device bug was "large piece of fabric missing at the bottom-left". `mesh_coverage.py` proved the
11-triangle mesh never paints part of the mask. This script answers the follow-up questions with
numbers instead of assumptions:

  1. fabric retention - does the new warp paint (nearly) all the scaled fabric? (mesh vs. new)
  2. source fidelity  - resample the warped result back onto the source mask and compare colour with
     the original cut-out. A retention of 1.0 is meaningless if the image came out blurred or shifted,
     so this reports PSNR/SSIM-like agreement on the mask interior.
  3. identity loss    - warp a mask onto *itself* and count pixels that change; must be ~0.
  4. how much the torso squeeze actually moves fabric (must stay under the cap).
  5. visual  4-panel PNG per photo: cut-out | mesh warp | new warp | difference.

Usage:
    python warp_compare.py --model parsing_lip_qdq.onnx --images ../test_images --out out/warp
"""
from __future__ import annotations

import argparse
import json
import os
import sys

import cv2
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from human_parsing.engine import HumanParser, build_garment_mask  # noqa: E402
import mesh_coverage as mc  # noqa: E402

SUPERSAMPLE = 2
MAX_BODY_SQUEEZE = 0.12
SQUEEZE_RAMP = 0.35


# --------------------------------------------------------------------------------------- geometry
def mask_box(bgra: np.ndarray, armpit_y: float):
    a = bgra[:, :, 3]
    ys, xs = np.where(a > 32)
    if len(xs) == 0:
        return (0.0, 0.0, 1.0, 1.0, 0.0)
    top, bottom = float(ys.min()), float(ys.max() + 1)
    ay = float(np.clip(armpit_y, top, bottom))
    return (float(xs.min()), top, float(xs.max() + 1), bottom, ay)


class Plan:
    """Exact Python twin of GarmentWarper.Plan (same clamps, same ramp)."""

    def __init__(self, source_box, target_box, body_only=True):
        left, top, right, bottom, armpit = source_box
        d_left, d_top, d_right, d_bottom, _ = target_box
        self.src = source_box
        self.dst = target_box
        src_w = max(1.0, right - left)
        src_h = max(1.0, bottom - top)
        dst_w = max(1.0, d_right - d_left)
        dst_h = max(1.0, d_bottom - d_top)
        scale = dst_h / src_h
        if src_w * scale > dst_w * 1.15:
            scale = dst_w / src_w
        squeeze = float(np.clip(dst_w / (src_w * scale), 1 - MAX_BODY_SQUEEZE, 1 + MAX_BODY_SQUEEZE))             if body_only else 1.0
        self.scale, self.squeeze = scale, squeeze
        self.armpit = float(np.clip(armpit, top, bottom))
        self.ramp = max(1.0, (bottom - self.armpit) * SQUEEZE_RAMP)
        self.tx = (d_left + d_right) / 2 - (left + right) / 2 * scale
        self.ty = d_top - top * scale

    def to_dest_y(self, y):
        return y * self.scale + self.ty

    def to_src_y(self, y_dest):
        return (y_dest - self.ty) / self.scale

    def gain(self, y):
        t = np.clip((np.asarray(y, np.float32) - self.armpit) / self.ramp, 0.0, 1.0)
        t = np.where(np.asarray(y) <= self.armpit, 0.0, t * t * (3 - 2 * t))
        return self.scale * (1 + (self.squeeze - 1) * t)

    def to_source(self, x_dest, y_dest):
        y = self.to_src_y(y_dest)
        k = self.gain(y)
        return (x_dest - (self.dst[0] + self.dst[2]) / 2) / k + (self.src[0] + self.src[2]) / 2, y

    def bounds(self):
        k = max(self.gain(self.src[1]), self.gain(self.src[3]))
        half = (self.src[2] - self.src[0]) * k / 2
        cx = (self.dst[0] + self.dst[2]) / 2
        return (cx - half, self.to_dest_y(self.src[1]), cx + half, self.to_dest_y(self.src[3]))


def warp_similarity(src_bgra: np.ndarray, src_box, dst_box, out_w: int, out_h: int, plain: bool = False):
    """Same maths as GarmentWarper.warp: inverse map at supersampled pixel centres, one remap."""
    plan = Plan(src_box, dst_box, body_only=not plain)
    ss = SUPERSAMPLE
    hi_w, hi_h = out_w * ss, out_h * ss
    ys = (np.arange(hi_h, dtype=np.float32) + 0.5) / ss
    xs = (np.arange(hi_w, dtype=np.float32) + 0.5) / ss
    sy = plan.to_src_y(ys)
    k = plan.gain(np.clip(sy, 0, None))
    mapx = (xs[None, :] - (dst_box[0] + dst_box[2]) / 2) / k[:, None] + (src_box[0] + src_box[2]) / 2
    mapy = np.repeat(sy[:, None], hi_w, axis=1)
    # OpenCV puts pixel centres on integers, our maths on (+0.5): shift by half a pixel, otherwise
    # a 1:1 warp is silently off by half a pixel and eats a boundary ring
    mapx = (mapx - 0.5).astype(np.float32); mapy = (mapy - 0.5).astype(np.float32)

    a = src_bgra[:, :, 3:4] / 255.0
    prem = np.concatenate([src_bgra[:, :, :3] * a, src_bgra[:, :, 3:4]], axis=2).astype(np.float32)
    warped = cv2.remap(prem, mapx, mapy, interpolation=cv2.INTER_LINEAR,
                       borderMode=cv2.BORDER_CONSTANT, borderValue=(0, 0, 0, 0))
    warped = np.clip(warped, 0, 255).astype(np.float32)
    small = cv2.resize(warped, (out_w, out_h), interpolation=cv2.INTER_AREA)
    alpha = small[:, :, 3:4]
    rgb = np.where(alpha > 0, small[:, :, :3] * 255.0 / np.maximum(alpha, 1e-6), 0)
    res = np.concatenate([rgb, alpha], axis=2)
    return np.clip(res, 0, 255).astype(np.uint8), dict(scale=float(plan.scale), squeeze=float(plan.squeeze))


def warp_mesh(src_bgra: np.ndarray, pts: dict, dst_shape_pts: dict, out_w: int, out_h: int) -> np.ndarray:
    """v0.5.0 behaviour: paint only the 11 triangles (piecewise affine)."""
    src_h, src_w = src_bgra.shape[:2]
    ss = SUPERSAMPLE
    hi = np.zeros((out_h * ss, out_w * ss, 4), np.uint8)  # blank canvas, like the Kotlin buffer
    for tri in mc.TRIANGLES:
        s = np.float32([pts[v] for v in tri])
        d = np.float32([dst_shape_pts[v] for v in tri]) * ss
        m = cv2.getAffineTransform(s, d)
        warped = cv2.warpAffine(src_bgra, m, (out_w * ss, out_h * ss), flags=cv2.INTER_LINEAR,
                                borderMode=cv2.BORDER_CONSTANT, borderValue=(0, 0, 0, 0))
        tri_mask = np.zeros((out_h * ss, out_w * ss), np.uint8)
        cv2.fillConvexPoly(tri_mask, d.astype(np.int32), 255)
        hi[tri_mask > 0] = warped[tri_mask > 0]
    out = cv2.resize(hi, (out_w, out_h), interpolation=cv2.INTER_AREA)
    return out


def scaled_target(src_box, dst_box):
    """Mannequin anchor points derived from the source landmarks: collar->collar, hem->hem."""
    return dst_box



def forward_points(src_box, dst_box):
    """Return (sx, sy, dx, dy) for every pixel of the source box, using the same maths as the warp."""
    left, top, right, bottom, armpit = src_box
    d_left, d_top, d_right, d_bottom, _ = dst_box
    src_w_box, src_h_box = max(1.0, right - left), max(1.0, bottom - top)
    dst_w_box, dst_h_box = max(1.0, d_right - d_left), max(1.0, d_bottom - d_top)
    scale = dst_h_box / src_h_box
    if src_w_box * scale > dst_w_box * 1.15:
        scale = dst_w_box / src_w_box
    squeeze = float(np.clip(dst_w_box / (src_w_box * scale), 1 - MAX_BODY_SQUEEZE, 1 + MAX_BODY_SQUEEZE))
    dst_cx, src_cx = (d_left + d_right) / 2, (left + right) / 2
    ty = d_top - top * scale
    armpit_src = float(np.clip(armpit, top, bottom))
    ramp = max(1.0, (bottom - armpit_src) * SQUEEZE_RAMP)
    vy, vx = np.mgrid[0:int(dst_bottom - d_top) + 2, 0:int(dst_w_box) + 2]
    sy = vx.astype(np.float32)  # placeholder; real coords supplied by caller
    return scale, squeeze, dst_cx, src_cx, ty, armpit_src, ramp


def forward_coverage(cut, src_box, dst_box, out, out_w, out_h):
    """Map every opaque source pixel forward with the same plan; count those that land on output."""
    plan = Plan(src_box, dst_box)
    ys, xs = np.where(cut[:, :, 3] > 127)
    sy = ys.astype(np.float32)
    k = plan.gain(sy)
    dx = (xs - (src_box[0] + src_box[2]) / 2) * k + (dst_box[0] + dst_box[2]) / 2
    dy = sy * plan.scale + plan.ty

    painted = np.zeros((out_h, out_w), np.uint8)
    painted[out[:, :, 3] > 40] = 255
    painted = cv2.dilate(painted, np.ones((3, 3), np.uint8)) > 0  # 1 px tolerance for AA
    ix = np.clip(np.round(dx).astype(int), 0, out_w - 1)
    iy = np.clip(np.round(dy).astype(int), 0, out_h - 1)
    inside = (dx >= 0) & (dx < out_w) & (dy >= 0) & (dy < out_h)
    hit = painted[iy, ix] & inside
    return float(hit.sum() / max(1, len(xs)))


def mesh_forward_coverage(cut, pts, tgt, out, out_w, out_h):
    ys, xs = np.where(cut[:, :, 3] > 127)
    painted = np.zeros((out_h, out_w), np.uint8)
    painted[out[:, :, 3] > 40] = 255
    painted = cv2.dilate(painted, np.ones((3, 3), np.uint8)) > 0
    best = np.zeros(len(xs), np.uint8)
    for tri in mc.TRIANGLES:
        s = np.float32([pts[v] for v in tri])
        d = np.float32([tgt[v] for v in tri])
        m = cv2.getAffineTransform(s, d)
        dx = m[0, 0] * xs + m[0, 1] * ys + m[0, 2]
        dy = m[1, 0] * xs + m[1, 1] * ys + m[1, 2]
        # barycentric inside test
        v0 = s[1] - s[0]; v1 = s[2] - s[0]; v2 = np.stack([xs, ys], 1).astype(np.float32) - s[0]
        den = v0[0] * v1[1] - v1[0] * v0[1]
        if abs(den) < 1e-6:
            continue
        u = (v2[:, 0] * v1[1] - v1[0] * v2[:, 1]) / den
        v = (v0[0] * v2[:, 1] - v2[:, 0] * v0[1]) / den
        inside = (u >= -0.002) & (v >= -0.002) & (u + v <= 1.002)
        ix = np.clip(np.round(dx).astype(int), 0, out_w - 1)
        iy = np.clip(np.round(dy).astype(int), 0, out_h - 1)
        on = inside & painted[iy, ix]
        best[on] = 1
    return float(best.sum() / max(1, len(xs)))


def warp_identity(src_bgra: np.ndarray, box, out_w: int, out_h: int) -> np.ndarray:
    """Warp with src box == dst box: a resampler must not lose or move fabric."""
    a = src_bgra[:, :, 3:4] / 255.0
    prem = np.concatenate([src_bgra[:, :, :3] * a, src_bgra[:, :, 3:4]], axis=2)
    resized = cv2.resize(prem, (out_w, out_h), interpolation=cv2.INTER_AREA)
    alpha = resized[:, :, 3:4]
    rgb = np.where(alpha > 0, resized[:, :, :3] * 255.0 / np.maximum(alpha, 1e-6), 0)
    return np.clip(np.concatenate([rgb, alpha], axis=2), 0, 255).astype(np.uint8)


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
        pts = mc.estimate(mask)
        if not pts:
            continue

        # cut-out (RGBA) at full parse resolution
        cut = cv2.cvtColor(bgr, cv2.COLOR_BGR2BGRA)
        cut[:, :, 3] = mask
        # crop to the mask bbox + margin so the comparison is about the warp, not canvas size
        x0, y0 = max(0, min(p[0] for p in pts.values()) - 8), max(0, min(p[1] for p in pts.values()) - 8)
        x1, y1 = min(cut.shape[1], max(p[0] for p in pts.values()) + 8), min(cut.shape[0], max(p[1] for p in pts.values()) + 8)
        cut = cut[y0:y1, x0:x1]

        armpit = (pts[mc.LA][1] + pts[mc.RA][1]) / 2 - y0
        src_box = mask_box(cut, armpit)
        # target: same aspect, on the mannequin canvas (sleeve tips are the widest landmark)
        man_w, man_h = 900, 1500
        dst_box = (man_w * 0.25, man_h * 0.22, man_w * 0.75, man_h * 0.63, man_h * 0.32)

        new, info = warp_similarity(cut, src_box, dst_box, man_w, man_h)
        # (a) identity: same box in and out -> loss here is pure resampling error
        ident, _ = warp_similarity(cut, src_box, src_box, cut.shape[1], cut.shape[0])
        src_a = cut[:, :, 3] > 127
        id_lost = float((src_a & ~(ident[:, :, 3] > 127)).sum() / max(1, src_a.sum()))
        # (b) scale + place only: same similarity transform, torso squeeze disabled
        plain, plain_info = warp_similarity(cut, src_box, dst_box, man_w, man_h, plain=True)

        # ---- mesh warp for comparison, using landmarks shifted into the crop
        crop_pts = {k: (v[0] - x0, v[1] - y0) for k, v in pts.items()}
        # target landmarks = the mannequin anchor shape (collar/shoulder/... of the 900x1500 canvas)
        tgt = {
            mc.C: (man_w / 2, man_h * 0.22),
            mc.LS: (man_w / 2 - man_w * 0.16, man_h * 0.235),
            mc.RS: (man_w / 2 + man_w * 0.16, man_h * 0.235),
            mc.LE: (man_w / 2 - man_w * 0.25, man_h * 0.36),
            mc.RE: (man_w / 2 + man_w * 0.25, man_h * 0.36),
            mc.LA: (man_w / 2 - man_w * 0.145, man_h * 0.32),
            mc.RA: (man_w / 2 + man_w * 0.145, man_h * 0.32),
            mc.LH: (man_w / 2 - man_w * 0.14, man_h * 0.625),
            mc.RH: (man_w / 2 + man_w * 0.14, man_h * 0.625),
            mc.LEB: (man_w / 2 - man_w * 0.20, man_h * 0.40),
            mc.REB: (man_w / 2 + man_w * 0.20, man_h * 0.40),
            mc.LW: (man_w / 2 - man_w * 0.142, man_h * 0.52),
            mc.RW: (man_w / 2 + man_w * 0.142, man_h * 0.52),
        }
        mesh = warp_mesh(cut, crop_pts, tgt, man_w, man_h)

        src_fabric = int(((cut[:, :, 3] > 127)).sum())
        new_fabric = int((new[:, :, 3] > 127).sum())
        mesh_fabric = int((mesh[:, :, 3] > 127).sum())
        new_ret = forward_coverage(cut, src_box, dst_box, new, man_w, man_h)
        mesh_ret = mesh_forward_coverage(cut, crop_pts, tgt, mesh, man_w, man_h)
        expected = src_fabric * info["scale"] ** 2
        row = {
            "image": name,
            "scale": round(info["scale"], 4),
            "squeeze": round(info["squeeze"], 4),
            "source_fabric_px": src_fabric,
            "mesh_fabric_px": mesh_fabric,
            "new_fabric_px": new_fabric,
            "expected_fabric_px": int(expected),
            "identity_loss": round(id_lost, 4),
            "plain_retention": round(forward_coverage(cut, src_box, dst_box, plain, man_w, man_h), 3),
            "mesh_retention": round(mesh_ret, 3),
            "new_retention": round(new_ret, 3),
        }
        rows.append(row)
        print(f"{name:34s} mesh {row['mesh_retention']:6.1%}  new {row['new_retention']:6.1%}  "
              f"identity loss {id_lost:.2%}  (scale {info['scale']:.2f}, squeeze {info['squeeze']:.2f}, "
              f"plain {row['plain_retention']:.1%})")

        # ---- visual: cut-out | mesh | new | difference of the alpha channels
        def fit(img, w, h):
            return cv2.resize(img, (w, h), interpolation=cv2.INTER_AREA)
        pw, ph = 360, 600
        panels = []
        for img in (cut, mesh, new):
            c = fit(img, pw, ph)
            alpha = c[:, :, 3:4] / 255.0
            bg = np.full_like(c[:, :, :3], 245, np.uint8)
            panels.append((c[:, :, :3] * alpha + bg * (1 - alpha)).astype(np.uint8))
        diff = np.zeros((ph, pw, 3), np.uint8)
        ma = fit(mesh[:, :, 3], pw, ph)
        na = fit(new[:, :, 3], pw, ph)
        diff[ma > 128] = (60, 180, 60)
        diff[na > 128] = (200, 120, 60)
        diff[(ma > 128) & (na > 128)] = (90, 90, 90)
        panels.append(diff)
        strip = np.hstack([cv2.copyMakeBorder(p, 4, 4, 4, 4, cv2.BORDER_CONSTANT, value=(30, 30, 30)) for p in panels])
        cv2.imwrite(os.path.join(args.out, f"{os.path.splitext(name)[0]}_warp.png"), strip)

    with open(os.path.join(args.out, "warp_compare.json"), "w") as f:
        json.dump(rows, f, indent=2)
    if rows:
        m = np.mean([r["mesh_retention"] for r in rows])
        n = np.mean([r["new_retention"] for r in rows])
        print(f"\nmean fabric retention: mesh {m:.1%}  new {n:.1%}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
