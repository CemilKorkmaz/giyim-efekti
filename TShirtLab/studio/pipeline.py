"""Local, real inference. Desktop research implementation, not Android parity certification."""
from __future__ import annotations
import hashlib
import io
import json
import time
import resource
import math
import sys
import subprocess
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

def json_ready(value):
    """Convert numerical metadata to strict JSON-native types for both API and disk."""
    if isinstance(value, np.generic):
        return json_ready(value.item())
    if isinstance(value, np.ndarray):
        return json_ready(value.tolist())
    if isinstance(value, dict):
        return {str(k): json_ready(v) for k,v in value.items()}
    if isinstance(value, (tuple,list)):
        return [json_ready(v) for v in value]
    if isinstance(value,float) and not math.isfinite(value):
        return None
    return value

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

def mask_metrics(raw, refined):
    a, b = raw > 127, refined > 127
    return {"raw_pixels": int(a.sum()), "refined_pixels": int(b.sum()),
            "removed_raw_pixels": int((a & ~b).sum()),
            "added_pixels": int((~a & b).sum()),
            "raw_retention": float((a & b).sum()/a.sum()) if a.any() else None}

def recover_confident(raw, baseline, confidence):
    # Match the bounded square-neighbourhood recovery in Android v0.6.
    # Only restore confident pixels already classified as upper-clothes; no colour heuristics.
    radius = max(2, int(min(raw.shape)*.02 + .5))
    near = cv2.dilate(baseline, np.ones((2*radius+1,2*radius+1),np.uint8)) > 0
    restore = (raw > 127) & (baseline == 0) & near & (confidence >= .60)
    out = baseline.copy()
    out[restore] = 255
    return out

def reference_metrics(mask, reference, tolerance=2):
    a, b = mask > 127, reference > 127
    if a.shape != b.shape:
        raise ValueError("Reference dimensions do not match working mask")
    inter, total = int((a & b).sum()), int(a.sum()+b.sum())
    kernel = np.ones((3,3),np.uint8)
    ae = a & ~(cv2.erode(a.astype(np.uint8),kernel,borderType=cv2.BORDER_CONSTANT,borderValue=0)>0)
    be = b & ~(cv2.erode(b.astype(np.uint8),kernel,borderType=cv2.BORDER_CONSTANT,borderValue=0)>0)
    tol = np.ones((2*tolerance+1,2*tolerance+1),np.uint8)
    precision = float((ae & (cv2.dilate(be.astype(np.uint8),tol)>0)).sum()/ae.sum()) if ae.any() else None
    recall = float((be & (cv2.dilate(ae.astype(np.uint8),tol)>0)).sum()/be.sum()) if be.any() else None
    f1 = None if precision is None or recall is None else (2*precision*recall/(precision+recall) if precision+recall else 0.0)
    return {"iou":iou(mask,reference),"dice":2*inter/total if total else None,
            "boundary_f1":f1,"boundary_tolerance_px":tolerance,
            "false_negative_fraction":float((b & ~a).sum()/b.sum()) if b.any() else None,
            "false_positive_fraction":float((a & ~b).sum()/a.sum()) if a.any() else None}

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

def roi_pixels(roi, w, h):
    """Normalized rectangle on oriented photo; convert to an exclusive pixel bbox."""
    if not isinstance(roi,(list,tuple)) or len(roi)!=4 or any(
        not isinstance(v,(int,float)) or isinstance(v,bool) or not math.isfinite(v) or not 0<=v<=1
        for v in roi):
        raise ValueError("Kişi bölgesi [x0,y0,x1,y1] olarak 0-1 aralığında olmalı.")
    x0,y0,x1,y1=roi
    if x1<=x0 or y1<=y0:
        raise ValueError("Kişi bölgesi ters veya boş.")
    box=(math.floor(x0*w),math.floor(y0*h),math.ceil(x1*w),math.ceil(y1*h))
    if box[2]-box[0]<32 or box[3]-box[1]<32:
        raise ValueError("Kişi bölgesi en az 32×32 piksel olmalı.")
    return box

PARSER_PREPROCESS = ("rgb-symmetric", "bgr-symmetric")

def run(data, mode, model, point=None, negative=None, candidate=0, roi=None,
        preprocess="bgr-symmetric", guided=False):
    if preprocess not in PARSER_PREPROCESS:
        raise ValueError("Unknown parser preprocessing configuration")
    start = time.perf_counter()
    bgr, original_size = decode(data)
    h, w = bgr.shape[:2]
    stages = {"01-original": bgr}
    meta = {"mode": mode, "model": model, "original_size": original_size,
            "working_size": [w, h], "warnings": [], "provider": "CPUExecutionProvider",
            "parity": "Desktop research path; Android pixel parity not yet verified."}
    t = time.perf_counter()
    if roi is not None and mode!="worn":
        raise ValueError("Kişi bölgesi yalnızca giyilmiş tişört modunda kullanılabilir.")
    if mode == "worn":
        from research.human_parsing.engine import HumanParser, PALETTE, build_garment_mask, ParseResult
        path = model_path(model)
        if not path.is_file():
            raise ValueError("Seçilen parser yok. studio/README.md içindeki yerel model kurulumuna bakın.")
        parser = HumanParser(str(path), "lip")
        from studio.parser_diagnostics import normalize
        parser.preprocess = lambda image: normalize(image,parser.input_hw,preprocess)
        meta["parser_preprocess"] = preprocess
        meta["parser_preprocess_status"] = "experimental desktop configuration; not Android verified"
        meta["model_sha256"] = sha(path)
        meta["model_bytes"] = path.stat().st_size
        meta["load_ms"] = round((time.perf_counter() - t) * 1000)
        t = time.perf_counter()
        if roi is None:
            parsed = parser.run_cropped(bgr)
            meta["selected_person_roi"] = None
        else:
            x0,y0,x1,y1=roi_pixels(roi,w,h)
            local = parser.run_cropped(bgr[y0:y1,x0:x1])
            parsed = ParseResult(np.zeros((h,w),np.uint8),np.zeros((h,w),np.float32),
                                 local.labels,local.output_index,local.output_shapes)
            parsed.class_map[y0:y1,x0:x1]=local.class_map
            parsed.probs[y0:y1,x0:x1]=local.probs
            if local.crop is not None:
                a,b,c,d=local.crop
                parsed.crop=(x0+a,y0+b,x0+c,y0+d)
            meta["selected_person_roi"]=[x0,y0,x1,y1]
            stages["01b-person-roi"]=bgr[y0:y1,x0:x1].copy()
        meta["inference_ms"] = round((time.perf_counter() - t) * 1000)
        meta["crop"] = [int(v) for v in parsed.crop] if parsed.crop is not None else None
        stages["02-classes"] = PALETTE[parsed.class_map][..., ::-1].copy()
        raw = (parsed.class_map == 5).astype(np.uint8) * 255
        meta["semantic_class_counts"] = {name:int((parsed.class_map==idx).sum()) for idx,name in enumerate(parsed.labels)}
        gm = build_garment_mask(parsed, "lip")
        baseline = gm.mask
        refined = recover_confident(raw, baseline, parsed.probs)
        if roi is not None:
            limit=np.zeros_like(refined)
            limit[y0:y1,x0:x1]=255
            baseline=cv2.bitwise_and(baseline,limit)
            refined=cv2.bitwise_and(refined,limit)
        stages["03b-baseline-mask"] = baseline
        stages["03c-recovered-pixels"] = ((refined > 0) & (baseline == 0)).astype(np.uint8)*255
        meta["baseline_mask_metrics"] = mask_metrics(raw,baseline)
        meta["recovery_mask_metrics"] = mask_metrics(raw,refined)
        meta["semantic_overlap_pixels"] = {name:int(((refined>127)&(parsed.class_map==idx)).sum())
            for idx,name in enumerate(parsed.labels) if idx in (0,2,9,13,14,15)}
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
    if mode=="worn" and guided:
        from studio.guided_sam import run_guided
        if available()["sam"]:
            candidate_mask,meta["guided_sam_experiment"]=run_guided(
                bgr,refined,parsed.class_map,parsed.probs,ASSETS,limit if roi is not None else None)
            stages["04b-guided-sam-mask"]=candidate_mask
            stages["06c-guided-sam-cutout"]=cutout(bgr,candidate_mask)
        else:
            meta["guided_sam_experiment"]={"status":"sam-models-unavailable"}
        meta["warnings"].append("Çift model sonucu deneysel karşılaştırmadır; ana maske ve giydirme değişmedi.")
    render_mask(bgr,refined,raw,mode,stages,meta,limit if mode=="worn" and roi is not None else None)
    return finish_report(stages,meta,start)

def render_mask(bgr,refined,raw,mode,stages,meta,edge_allowed=None):
    """Render from a validated visible-cloth mask, independent of neural inference."""
    h,w=bgr.shape[:2]
    stages["04-refined-mask"]=refined
    stages["05-overlay"]=overlay(bgr,refined)
    garment=cutout(bgr,refined)
    stages["06-cutout"]=garment
    from studio.edge_alpha import refine_edge,forward_coverage_exact
    edge_preview,meta["edge_matte_experiment"]=refine_edge(bgr,refined,edge_allowed)
    stages["06b-edge-preview"]=edge_preview
    meta["edge_matte_note"]="Experimental edge-only preview; binary cutout and fitting remain unchanged."
    meta["mask_pixels"] = int(np.count_nonzero(refined > 127))
    meta["raw_refined_iou"] = iou(raw, refined) if raw is not None else None
    from studio.fit_quality import assess_mask,assess_frontal_view
    meta["fit_quality"]=assess_mask(refined,meta.get("garment_type","tshirt"))
    if mode=="worn":
        meta["fit_quality"]=assess_frontal_view(refined,meta["fit_quality"],meta.get("selected_person_roi"))
    meta["extraction_status"]="visible-cloth-candidate" if meta["mask_pixels"] else "no-cloth-detected"
    meta["avatar_status"]="preview-candidate" if meta["fit_quality"]["status"]=="preview-only" else "not-suitable-for-frontal-preview"
    meta["extraction_status_note"]="Nonempty mask is not proof of correct extraction. Hidden cloth is not reconstructed."
    if not meta["mask_pixels"]:
        meta["warnings"].append("Boş maske; yerleştirme yapılmadı. Giyilmiş tişörtte kişiyi seçerek yeniden deneyin.")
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
                meta["forward_coverage"] = forward_coverage_exact(garment,box,target,warped,plain=False)
                # A neutral target guide, NOT the Android mannequin renderer.
                guide = np.full((1500,900,3),245,np.uint8)
                cv2.rectangle(guide,(225,330),(675,945),(180,180,180),2)
                cv2.line(guide,(450,200),(450,1200),(210,210,210),2)
                a = warped[:,:,3:4].astype(np.float32)/255
                stages["10-fit-guide"] = (warped[:,:,:3]*a+guide*(1-a)).astype(np.uint8)
        # Actual rasterized original avatars, separate from the existing geometry guide.
        # Do not invent cloth or force a tiny/unsupported mask onto an avatar.
        from studio.avatar import avatar_base, compose, TARGETS, WIDTH, HEIGHT
        from studio.fit_quality import adaptive_target, shoulder_coverage
        eligible=meta["fit_quality"]["status"]=="preview-only"
        if eligible:
            from studio.torso_fit import choose_gain,warp_torso
            meta["avatar_previews"]={}
            meta["torso_fit_experiment"]={}
            for name,legacy_target in TARGETS.items():
                body=avatar_base(name)
                target,alignment=adaptive_target(refined,box,legacy_target,body)
                fitted,info=warp_similarity(garment,box,target,WIDTH,HEIGHT,plain=True)
                stages["11-"+name+"-avatar"]=compose(body,fitted)
                opaque=fitted[:,:,3]==255
                final=stages["11-"+name+"-avatar"]
                meta["avatar_previews"][name]={**info,
                    "target_box":list(target),"alignment":alignment,
                    "actual_shoulder_probe_coverage":shoulder_coverage(fitted[:,:,3],body),
                    "forward_coverage":forward_coverage_exact(garment,box,target,fitted,plain=True),
                    "opaque_garment_pixels_changed":int(np.any(final[opaque]!=fitted[opaque],axis=1).sum()),
                    "status":"visual review required"}
                gain,diagnostics=choose_gain(refined,box,target,body)
                shaped,metrics=warp_torso(garment,box,target,WIDTH,HEIGHT,gain)
                old_shoulder=meta["avatar_previews"][name]["actual_shoulder_probe_coverage"]
                new_shoulder=shoulder_coverage(shaped[:,:,3],body)
                acceptable=(metrics["forward_coverage"] is not None and metrics["forward_coverage"]>=.99
                            and (old_shoulder is None or (new_shoulder is not None and new_shoulder>=old_shoulder-.005)))
                record={**diagnostics,**metrics,"shoulder_coverage":new_shoulder,
                        "status":"comparison-only" if acceptable else "rejected-by-geometry-check"}
                if acceptable:
                    composed=compose(body,shaped)
                    stages["11-"+name+"-torso-fit"]=composed
                    opaque=shaped[:,:,3]==255
                    record["opaque_garment_pixels_changed_by_composite"]=int(np.any(composed[opaque]!=shaped[opaque],axis=1).sum())
                meta["torso_fit_experiment"][name]=record
            meta["warnings"].append("Avatarlar deneysel; yan poz ve örtülmüş kumaş yeniden oluşturulmaz. Bel uyumu yalnızca geometrik karşılaştırmadır.")
        else:
            meta["warnings"].append("Ön giydirme kontrolü: avatar oluşturulmadı ("+", ".join(meta["fit_quality"]["reasons"])+"). Kesilmiş görsel korunuyor.")

def finish_report(stages,meta,start):
    meta["total_ms"] = round((time.perf_counter()-start)*1000)
    rss=resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    meta["process_peak_rss_mib"] = round(rss/(1024**2 if sys.platform=="darwin" else 1024),1)
    meta["memory_note"] = "Process high-water mark, not per-model allocation or phone RAM."
    try:
        meta["git_commit"] = subprocess.check_output(["git","rev-parse","HEAD"],cwd=ROOT,text=True,stderr=subprocess.DEVNULL).strip()
    except (OSError,subprocess.SubprocessError):
        meta["git_commit"] = None
    return stages, json_ready(meta)

def write_case(path, stages, meta):
    report = json.dumps(json_ready(meta),ensure_ascii=False,indent=2,allow_nan=False)
    path.mkdir(parents=True,exist_ok=True)
    for name, im in stages.items():
        (path / (name+".png")).write_bytes(png(im))
    (path / "report.json").write_text(report,encoding="utf-8")
