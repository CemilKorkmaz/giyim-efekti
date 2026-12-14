"""Optional semantic-guided MobileSAM experiment.

The semantic baseline remains the primary extraction. SAM may suggest changes
only in a small boundary band; strong non-clothing labels veto additions.
This is not a method for recovering invisible textile.
"""
import time
import cv2
import numpy as np

def zones(mask, classes, confidence, allowed=None):
    baseline=mask>127
    radius=max(2,min(20,round(min(mask.shape)*.025)))
    kernel=cv2.getStructuringElement(cv2.MORPH_ELLIPSE,(radius*2+1,radius*2+1))
    support=cv2.dilate(baseline.astype(np.uint8),kernel)>0
    if allowed is not None:support &= allowed>0
    core=cv2.erode(baseline.astype(np.uint8),kernel,borderType=cv2.BORDER_CONSTANT,borderValue=0)>0
    core |= baseline & (classes==5) & (confidence>=.75)
    # Never expand into confidently labeled skin, hair, hands, pants, legs or other non-upper classes.
    forbidden=(classes!=5)&(confidence>=.70)
    core &= support
    return baseline,core,support,forbidden,radius

def select_candidate(mask,classes,confidence,candidates,allowed=None):
    base,core,support,forbidden,radius=zones(mask,classes,confidence,allowed)
    info={"radius_px":radius,"baseline_pixels":int(base.sum()),"status":"no-compatible-candidate","candidates":[]}
    if not core.any():return mask.copy(),info
    best=None
    for i,candidate in enumerate(candidates):
        c=candidate>127
        if c.shape!=base.shape:raise ValueError("SAM shape mismatch")
        union=(c|base).sum()
        overlap=float((c&base).sum()/max(1,union))
        keep=float((c&core).sum()/core.sum())
        outside=float((c&~support).sum()/max(1,c.sum()))
        entry={"index":i,"agreement_iou":overlap,"core_coverage":keep,"outside_support_fraction":outside}
        info["candidates"].append(entry)
        if keep>=.90 and overlap>=.45 and outside<=.25:
            score=overlap+.25*keep-.25*outside
            if best is None or score>best[0]:best=(score,i,c)
    if best is None:return mask.copy(),info
    _,idx,c=best
    # Remove only uncertain boundary pixels. Preserve all core pixels.
    result=(base & (core|c)) | (c&support&~forbidden)
    result &= support
    info.update({"status":"comparison-only","selected_candidate":idx,
                 "added_pixels":int((result&~base).sum()),"removed_pixels":int((base&~result).sum()),
                 "core_removed_pixels":int((core&~result).sum()),
                 "forbidden_added_pixels":int((result&~base&forbidden).sum()),
                 "outside_support_pixels":int((result&~support).sum())})
    return result.astype(np.uint8)*255,info

def pick_points(region,count):
    """Spatially separated interior points; deterministic and no manual labels."""
    if not region.any():return []
    dist=cv2.distanceTransform(region.astype(np.uint8),cv2.DIST_L2,5)
    points=[]
    suppress=max(8,round(min(region.shape)*.06))
    for _ in range(count):
        _,v,_,(x,y)=cv2.minMaxLoc(dist)
        if v<1:break
        points.append([x+.5,y+.5])
        cv2.circle(dist,(x,y),suppress,0.,-1)
    return points

def run_guided(bgr,mask,classes,confidence,assets,allowed=None):
    start=time.perf_counter()
    base,core,support,forbidden,radius=zones(mask,classes,confidence,allowed)
    positive=pick_points(core,3)
    if not positive or base.mean()<.002:
        return mask.copy(),{"status":"insufficient-semantic-seed","radius_px":radius}
    neighborhood=cv2.dilate(support.astype(np.uint8),np.ones((radius*2+1,radius*2+1),np.uint8))>0
    negative=pick_points(neighborhood & ~base & (forbidden|~support),4)
    if not negative:return mask.copy(),{"status":"insufficient-negative-seed","radius_px":radius}
    import onnxruntime as ort
    from PIL import Image
    from scripts.run_onnx_pipeline import letterbox,bilinear,SAM,LOW
    h,w=mask.shape
    sessions=[ort.InferenceSession(str(assets/f"mobilesam_{part}.onnx"),providers=["CPUExecutionProvider"]) for part in ("encoder","decoder")]
    emb=sessions[0].run(None,{"image":letterbox(Image.fromarray(cv2.cvtColor(bgr,cv2.COLOR_BGR2RGB)))})[0]
    scale=SAM/max(w,h)
    coords=np.array([positive+negative],np.float32)*scale
    scores,low=sessions[1].run(None,{"image_embeddings":emb,"point_coords":coords,
        "point_labels":np.array([[1.]*len(positive)+[0.]*len(negative)],np.float32),
        "mask_input":np.zeros((1,1,LOW,LOW),np.float32),"has_mask_input":np.zeros((1,),np.float32)})
    cw,ch=max(1,int(w*scale)),max(1,int(h*scale))
    candidates=[]
    for logit in low[0]:
        up=bilinear(logit,LOW,LOW,SAM,SAM)
        candidates.append((bilinear(up[:ch,:cw],cw,ch,w,h)>0).astype(np.uint8)*255)
    result,info=select_candidate(mask,classes,confidence,candidates,allowed)
    info.update({"positive_points":positive,"negative_points":negative,
                 "sam_scores_not_accuracy":scores[0].tolist(),"elapsed_ms":round((time.perf_counter()-start)*1000)})
    return result,info
