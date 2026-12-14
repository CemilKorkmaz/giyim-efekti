"""Local, real inference. Desktop research implementation, not Android parity certification."""
from __future__ import annotations
import hashlib
import io
import json
import time
from pathlib import Path
import cv2
import numpy as np
from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[1]
MODELS = ROOT / "studio" / "models"
ASSETS = ROOT / "app/src/main/assets/models"
PARSERS = {"fp32": "parsing_lip.onnx", "fp16": "parsing_lip_fp16.onnx",
           "int8": "parsing_lip_qdq.onnx"}
MAX_BYTES = 20 * 1024 * 1024
MAX_PIXELS = 32_000_000

def decode(data: bytes):
    if not data or len(data) > MAX_BYTES:
        raise ValueError("Dosya boş veya 20 MiB sınırını aşıyor.")
    with Image.open(io.BytesIO(data)) as im:
        if im.format not in ("JPEG", "PNG", "WEBP"):
            raise ValueError("JPEG, PNG veya WebP seçin.")
        if im.width * im.height > MAX_PIXELS:
            raise ValueError("Fotoğraf 32 megapiksel sınırını aşıyor.")
        im = ImageOps.exif_transpose(im).convert("RGB")
        size = list(im.size)
        im.thumbnail((1400, 1400), Image.Resampling.LANCZOS)
        return cv2.cvtColor(np.array(im), cv2.COLOR_RGB2BGR), size

def model_path(name):
    if name not in PARSERS:
        raise ValueError("Bilinmeyen model.")
    return MODELS / PARSERS[name]

def available():
    return {**{k: model_path(k).is_file() for k in PARSERS},
            "sam": all((ASSETS / f"mobilesam_{p}.onnx").is_file()
                       for p in ("encoder", "decoder"))}

def iou(a, b):
    a, b = a > 127, b > 127
    union = np.count_nonzero(a | b)
    return float(np.count_nonzero(a & b) / union) if union else None

def sha(path):
    with open(path, "rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()

def cutout(bgr, mask):
    bgra = cv2.cvtColor(bgr, cv2.COLOR_BGR2BGRA)
    bgra[:, :, 3] = mask
    bgra[mask == 0, :3] = 0
    return bgra

def png(im):
    ok, encoded = cv2.imencode(".png", im)
    if not ok:
        raise RuntimeError("PNG encoding failed")
    return encoded.tobytes()

def overlay(bgr, mask):
    o = bgr.copy()
    m = mask > 127
    o[m] = (0.45 * o[m] + 0.55 * np.array([50, 200, 50])).astype(np.uint8)
    return o

def run(data, mode, model, point=None, negative=None, candidate=0):
    start = time.perf_counter()
    bgr, original_size = decode(data)
    h, w = bgr.shape[:2]
    stages = {"01-original": bgr}
    meta = {"mode": mode, "model": model, "original_size": original_size,
            "working_size": [w, h], "warnings": [], "provider": "CPUExecutionProvider",
            "parity": "Desktop research path; Android pixel parity not yet verified."}
    t = time.perf_counter()
    if mode == "worn":
        from research.human_parsing.engine import HumanParser, PALETTE, build_garment_mask
        path = model_path(model)
        if not path.is_file():
            raise ValueError("Seçilen parser yok. studio/README.md içindeki yerel model kurulumuna bakın.")
        parser = HumanParser(str(path), "lip")
        meta["model_sha256"] = sha(path)
        meta["model_bytes"] = path.stat().st_size
        meta["load_ms"] = round((time.perf_counter() - t) * 1000)
        t = time.perf_counter()
        parsed = parser.run_cropped(bgr)
        meta["inference_ms"] = round((time.perf_counter() - t) * 1000)
        meta["crop"] = parsed.crop
        stages["02-classes"] = PALETTE[parsed.class_map][..., ::-1].copy()
        raw = (parsed.class_map == 5).astype(np.uint8) * 255
        gm = build_garment_mask(parsed, "lip")
        refined = gm.mask
        meta["warnings"].extend(gm.warnings)
        meta["garment_type"] = gm.garment_type
        meta["confidence"] = gm.confidence
        if gm.garment_type != "tshirt":
            meta["warnings"].append("Model üst kıyafet türünü desteklemiyor; sonucu doğrulayın.")
    elif mode == "flat":
        import onnxruntime as ort
        from scripts.run_onnx_pipeline import letterbox, bilinear, clean_mask, SAM, LOW
        if not available()["sam"]:
            raise ValueError("MobileSAM encoder/decoder eksik.")
        if point is None or len(point) != 2 or not all(0 <= v <= 1 for v in point):
            raise ValueError("Tişörtün üzerine tıklayın.")
        if negative is not None and (len(negative) != 2 or not all(0 <= v <= 1 for v in negative)):
            raise ValueError("Geçersiz arka plan noktası.")
        encoder, decoder = [ort.InferenceSession(str(ASSETS / f"mobilesam_{p}.onnx"),
                            providers=["CPUExecutionProvider"]) for p in ("encoder", "decoder")]
        meta["model"] = "MobileSAM"
        meta["load_ms"] = round((time.perf_counter() - t) * 1000)
        t = time.perf_counter()
        rgb = Image.fromarray(cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB))
        emb = encoder.run(None, {"image": letterbox(rgb)})[0]
        scale = SAM / max(w, h)
        pts = [[min(w-1, point[0]*w)*scale, min(h-1, point[1]*h)*scale]]
        labels = [1.0]
        if negative is not None:
            pts.append([min(w-1, negative[0]*w)*scale, min(h-1, negative[1]*h)*scale])
            labels.append(0.0)
        scores, low = decoder.run(None, {"image_embeddings": emb,
            "point_coords": np.array([pts], np.float32),
            "point_labels": np.array([labels], np.float32),
            "mask_input": np.zeros((1,1,LOW,LOW), np.float32),
            "has_mask_input": np.zeros((1,), np.float32)})
        order = np.argsort(scores[0])[::-1]
        if not 0 <= candidate < len(order):
            raise ValueError("Geçersiz maske adayı.")
        best = int(order[candidate])
        logits = bilinear(low[0,best], LOW, LOW, SAM, SAM)
        cw, ch = max(1,int(w*scale)), max(1,int(h*scale))
        raw = (bilinear(logits[:ch,:cw],cw,ch,w,h)>0).astype(np.uint8)*255
        refined = clean_mask(raw, 0.02)
        meta["inference_ms"] = round((time.perf_counter()-t)*1000)
        meta["sam_scores"] = [float(scores[0,i]) for i in order]
        meta["candidate_rank"] = candidate
        meta["warnings"].append("SAM skorları tahmini maske kalitesidir; tişört doğruluğu değildir.")
    else:
        raise ValueError("Geçersiz fotoğraf türü.")
    stages["03-raw-mask"] = raw
    stages["04-refined-mask"] = refined
    stages["05-overlay"] = overlay(bgr, refined)
    garment = cutout(bgr, refined)
    stages["06-cutout"] = garment
    meta["mask_pixels"] = int(np.count_nonzero(refined > 127))
    meta["raw_refined_iou"] = iou(raw, refined)
    if not meta["mask_pixels"]:
        meta["warnings"].append("Boş maske; yerleştirme yapılmadı.")
    elif meta["mask_pixels"] / (w*h) > .60:
        meta["warnings"].append("Maske çok geniş; insan/arka plan seçilmiş olabilir.")
    if meta["mask_pixels"]:
        from research.warp_compare import mask_box, warp_similarity, forward_coverage
        from research import mesh_coverage as mc
        landmarks = mc.estimate(refined)
        lm = overlay(bgr, refined)
        for i, xy in landmarks.items():
            x,y = map(int,xy)
            cv2.circle(lm,(x,y),5,(255,0,255),-1)
            cv2.putText(lm,str(i),(x+6,y),cv2.FONT_HERSHEY_SIMPLEX,.45,(255,255,255),1)
        stages["07-landmarks"] = lm
        ys, xs = np.where(refined>127)
        ay = (landmarks[mc.LA][1]+landmarks[mc.RA][1])/2 if landmarks else float(ys.min()+.35*(ys.max()-ys.min()))
        box = mask_box(garment, ay)
        target = (225.,330.,675.,945.,480.)
        for name, plain in (("08-plain-fit", True), ("09-shaped-fit",False)):
            warped, info = warp_similarity(garment,box,target,900,1500,plain=plain)
            stages[name] = warped
            meta[name] = info
            if not plain:
                meta["forward_coverage"] = forward_coverage(garment,box,target,warped,900,1500)
                # A neutral target guide, NOT the Android mannequin renderer.
                guide = np.full((1500,900,3),245,np.uint8)
                cv2.rectangle(guide,(225,330),(675,945),(180,180,180),2)
                cv2.line(guide,(450,200),(450,1200),(210,210,210),2)
                a = warped[:,:,3:4].astype(np.float32)/255
                stages["10-fit-guide"] = (warped[:,:,:3]*a+guide*(1-a)).astype(np.uint8)
    meta["total_ms"] = round((time.perf_counter()-start)*1000)
    return stages, meta

def write_case(path, stages, meta):
    path.mkdir(parents=True,exist_ok=True)
    for name, im in stages.items():
        (path / (name+".png")).write_bytes(png(im))
    (path / "report.json").write_text(json.dumps(meta,ensure_ascii=False,indent=2),encoding="utf-8")
