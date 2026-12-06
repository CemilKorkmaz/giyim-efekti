"""Reference implementation of TShirtLab's worn-garment extraction.

This is the *desktop twin* of `ai/HumanParsingEngine.kt`. Every preprocessing, postprocessing and
refinement step here has a one-to-one counterpart in Kotlin, so a mask that looks wrong on the phone
can be attributed either to the model or to the Android port by comparing the two outputs.

Model: SCHP-style human parser exported to ONNX (LIP 20-class or ATR 18-class head).
Input 473x473 (LIP) / 512x512 (ATR), ImageNet-free normalisation (mean=std=0.5, i.e. /255*2-1),
output = per-class logits at 1/4 resolution. The low resolution is why we upsample the **logits**
bilinearly before taking the argmax: taking the argmax first produces the blocky 119x119 stair-steps
seen in the first CI run.
"""
from __future__ import annotations

from dataclasses import dataclass, field

import cv2
import numpy as np

LIP_LABELS = [
    "background", "hat", "hair", "glove", "sunglasses", "upper-clothes", "dress", "coat",
    "socks", "pants", "jumpsuits", "scarf", "skirt", "face", "left-arm", "right-arm",
    "left-leg", "right-leg", "left-shoe", "right-shoe",
]
ATR_LABELS = [
    "background", "hat", "hair", "sunglasses", "upper-clothes", "skirt", "pants", "dress",
    "belt", "left-shoe", "right-shoe", "face", "left-leg", "right-leg", "left-arm", "right-arm",
    "bag", "scarf",
]

# Class groups per dataset. A worn t-shirt is `upper-clothes`; `coat`/`dress`/`jumpsuit` are not
# t-shirts and must not be silently merged into the cutout (that was the v0.4 "dress" failure).
GROUPS = {
    "lip": {
        "upper": [5],
        # Only a *dress* replaces a t-shirt. A coat/cardigan worn over a tee is normal (photo
        # 1176417b87 is exactly that) and must not veto a perfectly good cutout; it is reported as
        # a note instead. This distinction was added after the first 12-photo review, where the
        # old `dress|coat|jumpsuit` rule rejected 4 of 8 good masks.
        "not_tshirt": [6],               # dress
        "outer": [7, 10],                # coat, jumpsuit -> note only
        "head": [13, 2, 1],              # face, hair, hat
        "arms": [14, 15, 3],             # arms, gloves
        "lower": [9, 12, 8, 16, 17, 18, 19],
    },
    "atr": {
        "upper": [4],
        "not_tshirt": [7],               # dress
        "outer": [],
        "head": [11, 2, 1],
        "arms": [14, 15],
        "lower": [5, 6, 12, 13, 9, 10],
    },
}

PALETTE = np.array([
    [0, 0, 0], [128, 0, 0], [255, 0, 0], [0, 85, 0], [170, 0, 51], [255, 85, 0],
    [0, 170, 0], [85, 0, 170], [0, 255, 0], [170, 85, 0], [0, 0, 85], [255, 170, 0],
    [0, 85, 85], [85, 170, 0], [0, 0, 255], [170, 255, 0], [0, 170, 170], [255, 255, 0],
    [0, 255, 255], [255, 255, 255], [85, 85, 255],
], dtype=np.uint8)


@dataclass
class ParseResult:
    class_map: np.ndarray            # HxW uint8 class ids
    probs: np.ndarray                # HxW float32 confidence of the winning class
    labels: list[str]
    output_index: int
    output_shapes: list[tuple] = field(default_factory=list)
    crop: tuple[int, int, int, int] | None = None   # (x0, y0, x1, y1) of the second pass, if any


@dataclass
class GarmentMask:
    mask: np.ndarray                  # HxW uint8 0/255
    confidence: float                # mean winning-class prob inside the mask
    area_fraction: float
    classes_present: list[str]
    warnings: list[str]
    garment_type: str = "tshirt"     # or "not-tshirt"


class HumanParser:
    """Wraps an ONNX session; deterministic and free of UI concerns."""

    def __init__(self, model_path: str, dataset: str = "lip", output_index: int | None = None):
        import onnxruntime as ort

        self.dataset = dataset
        self.labels = LIP_LABELS if dataset == "lip" else ATR_LABELS
        self.sess = ort.InferenceSession(model_path, providers=["CPUExecutionProvider"])
        self.input_name = self.sess.get_inputs()[0].name
        shape = self.sess.get_inputs()[0].shape
        # models export a fixed square input; fall back to the dataset default if dynamic
        self.input_hw = (int(shape[2]) if isinstance(shape[2], int) else 473,
                         int(shape[3]) if isinstance(shape[3], int) else 473)
        self.output_index = output_index

    # ------------------------------------------------------------------ preprocessing
    def preprocess(self, bgr: np.ndarray) -> np.ndarray:
        h, w = self.input_hw
        rgb = cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)
        x = cv2.resize(rgb, (w, h), interpolation=cv2.INTER_LINEAR).astype(np.float32)
        x = x / 127.5 - 1.0                      # == (x/255 - 0.5) / 0.5
        return np.ascontiguousarray(x.transpose(2, 0, 1)[None, ...])

    def run(self, bgr: np.ndarray) -> ParseResult:
        return self._run_once(bgr, full=True)

    def run_cropped(self, bgr: np.ndarray, pad: float = 0.08) -> ParseResult:
        """Two-pass inference: find the person, then re-parse a padded crop.

        The parser sees a 473x473 squash of the whole photo, so a person occupying 20 % of the
        frame is parsed at ~90 px tall and loses fingers, hems and sleeve edges. Real SCHP
        deployments run a person detector first; we reuse the first pass as that detector, crop
        to the human silhouette, and parse the crop at full model resolution before mapping the
        result back. No detector weights needed, and it stays one model on the phone.
        """
        first = self._run_once(bgr, full=True)
        body = first.class_map != 0
        if body.mean() < 0.005:
            return first
        ys, xs = np.where(body)
        h, w = bgr.shape[:2]
        y0, y1 = ys.min(), ys.max()
        x0, x1 = xs.min(), xs.max()
        py = int((y1 - y0) * pad) + 4
        px = int((x1 - x0) * pad) + 4
        y0, y1 = max(0, y0 - py), min(h, y1 + py + 1)
        x0, x1 = max(0, x0 - px), min(w, x1 + px + 1)
        # nothing to gain if the crop is basically the whole frame
        if (y1 - y0) * (x1 - x0) > 0.92 * h * w:
            return first
        second = self._run_once(bgr[y0:y1, x0:x1], full=False)
        full = ParseResult(
            class_map=np.zeros((h, w), np.uint8),
            probs=np.zeros((h, w), np.float32),
            labels=second.labels,
            output_index=second.output_index,
            output_shapes=second.output_shapes,
        )
        full.class_map[y0:y1, x0:x1] = second.class_map
        full.probs[y0:y1, x0:x1] = second.probs
        full.crop = (x0, y0, x1, y1)
        return full

    # ------------------------------------------------------------------ inference
    def _run_once(self, bgr: np.ndarray, full: bool = True) -> ParseResult:
        outs = self.sess.run(None, {self.input_name: self.preprocess(bgr)})
        shapes = [tuple(o.shape) for o in outs]
        # parsing logits are 4-D with C == number of classes; the edge head has C == 2
        cands = [i for i, o in enumerate(outs)
                 if o.ndim == 4 and o.shape[1] == len(self.labels)]
        if not cands:
            raise RuntimeError(f"no {len(self.labels)}-class output in {shapes}")
        idx = self.output_index if self.output_index is not None else cands[-1]
        logits = outs[idx][0]                    # (C, h, w)

        h, w = bgr.shape[:2]
        # bilinear upsample of every class map to the photo resolution, *then* argmax
        up = cv2.resize(logits.transpose(1, 2, 0), (w, h), interpolation=cv2.INTER_LINEAR)
        probs = _softmax_map(up)
        class_map = probs.argmax(2).astype(np.uint8)
        conf = probs.max(2)
        return ParseResult(class_map, conf, self.labels, idx, shapes)


def _softmax_map(x: np.ndarray) -> np.ndarray:
    x = x - x.max(axis=2, keepdims=True)
    e = np.exp(x)
    return e / e.sum(axis=2, keepdims=True)


# ---------------------------------------------------------------------- mask building
def build_garment_mask(parse: ParseResult, dataset: str, min_area: float = 0.015) -> GarmentMask:
    """Turn a class map into a cutout mask plus honest quality signals."""
    g = GROUPS[dataset]
    h, w = parse.class_map.shape
    k = max(3, int(round(min(h, w) * 0.012)) | 1)     # odd kernel, ~1.2 % of the short side

    mask = np.isin(parse.class_map, g["upper"]).astype(np.uint8)
    warnings: list[str] = []
    garment_type = "tshirt"

    dress = np.isin(parse.class_map, g["not_tshirt"]).sum()
    if dress > max(mask.sum() * 0.6, h * w * 0.03):
        warnings.append("garment looks like a dress, not a t-shirt")
        garment_type = "not-tshirt"
    outer = np.isin(parse.class_map, g.get("outer", [])).sum() if g.get("outer") else 0
    if outer > max(mask.sum() * 0.5, h * w * 0.02):
        warnings.append("a coat/jacket layer was also detected — the cutout keeps only the t-shirt")

    # 1. close small gaps (prints, folds), open to drop speckle
    mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (k, k)))
    mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (max(3, k // 2),) * 2))

    # 2. keep the components that really are the shirt
    #
    # Two failure modes were seen on real photos: (a) a second blob of `upper-clothes` in the
    # background (a sofa, a poster, another person) sitting next to the shirt, (b) a sleeve that the
    # parser split off with low confidence. So each component is scored by *confidence x area* and
    # has to overlap the body silhouette, instead of "keep whatever is big".
    n, lab, stats, _ = cv2.connectedComponentsWithStats(mask, 8)
    if n > 1:
        body = (parse.class_map != 0).astype(np.uint8)
        body = cv2.morphologyEx(body, cv2.MORPH_CLOSE,
                                cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (k * 3, k * 3)))
        comps = []
        for i in range(1, n):
            area = int(stats[i, cv2.CC_STAT_AREA])
            if area < mask.size * 0.0015:
                continue
            sel = lab == i
            conf = float(parse.probs[sel].mean())
            on_body = float(body[sel].mean()) if body[sel].size else 0.0
            comps.append((i, area, conf, on_body))
        if comps:
            biggest = max(c[1] for c in comps)
            keep = np.zeros_like(mask, bool)
            for i, area, conf, on_body in comps:
                if on_body < 0.60:
                    continue          # not on the person -> background look-alike
                if conf < 0.75 and area < biggest * 0.5:
                    continue          # uncertain and small -> sleeve crumbs / noise
                keep |= lab == i
            if not keep.any():        # never return an empty mask because of thresholds
                keep = lab == max(comps, key=lambda c: c[1])[0]
            mask = keep.astype(np.uint8)

    # 3. fill enclosed holes (fold shadows / print details read as background)
    inv = (1 - mask).astype(np.uint8)
    n2, lab2, stats2, _ = cv2.connectedComponentsWithStats(inv, 4)
    for i in range(1, n2):
        x, y, ww, hh, area = stats2[i]
        touches_border = x == 0 or y == 0 or x + ww >= w or y + hh >= h
        if not touches_border and area < mask.size * 0.02:
            mask[lab2 == i] = 1

    mask *= 255
    area = float((mask > 0).mean())
    conf = float(parse.probs[mask > 0].mean()) if (mask > 0).any() else 0.0
    present = sorted({parse.labels[int(c)] for c in np.unique(parse.class_map)})

    if area < min_area:
        warnings.append(f"shirt area only {area:.1%} of the photo — shirt probably not found")
    if area > 0.60:
        warnings.append(f"mask covers {area:.0%} of the photo — too much, likely background merged")
    if (mask > 0).any() and (parse.probs[mask > 0].mean() < 0.55):
        warnings.append("low model confidence (<0.55) inside the mask")
    if np.isin(parse.class_map, g["head"]).sum() and \
            np.logical_and(mask > 0, np.isin(parse.class_map, [13] if dataset == "lip" else [11])).sum() > mask.sum() * 0.25:
        warnings.append("face pixels dominate the mask")

    return GarmentMask(mask, conf, area, present, warnings, garment_type)


def cutout(bgr: np.ndarray, gm: GarmentMask, feather: int = 2) -> np.ndarray:
    """RGBA cutout with a slightly feathered alpha so it composites without a hard jaggies edge."""
    h, w = bgr.shape[:2]
    alpha = gm.mask
    if feather > 0:
        alpha = cv2.GaussianBlur(alpha, (feather * 2 + 1,) * 2, 0)
        alpha = np.where(gm.mask > 0, np.maximum(alpha, gm.mask // 2), alpha)
    rgba = cv2.cvtColor(bgr, cv2.COLOR_BGR2BGRA)
    rgba[..., 3] = alpha
    return rgba
