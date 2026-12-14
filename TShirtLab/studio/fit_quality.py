"""Conservative frontal-preview gate and bounded, alpha-driven placement.

These checks are shape heuristics, not a clothing classifier or a calibrated accuracy score.
All rejected cutouts remain available. Hidden fabric is never generated or filled.
"""
import numpy as np
import cv2

def assess_mask(mask, garment_type="tshirt"):
    a=mask>127
    count=int(a.sum())
    if not count:
        return {"status":"blocked","reasons":["empty-mask"],"metrics":{}}
    ys,xs=np.where(a)
    x0,x1,y0,y1=int(xs.min()),int(xs.max()+1),int(ys.min()),int(ys.max()+1)
    crop=a[y0:y1,x0:x1]; h,w=crop.shape
    def fill(y0,y1,x0,x1):
        v=crop[int(h*y0):max(int(h*y0)+1,int(h*y1)),int(w*x0):max(int(w*x0)+1,int(w*x1))]
        return float(v.mean())
    _,_,stats,_=cv2.connectedComponentsWithStats(crop.astype(np.uint8),connectivity=8)
    largest=float(stats[1:,cv2.CC_STAT_AREA].max()/count)
    symmetry=float((crop&crop[:,::-1]).sum()/max(1,(crop|crop[:,::-1]).sum()))
    m={"frame_fraction":count/a.size,"bbox":[x0,y0,x1,y1],"bbox_aspect":w/h,
       "center_fill":fill(.35,.85,.30,.70),"lower_center_fill":fill(.70,.95,.30,.70),
       "mirror_iou":symmetry,"largest_component_fraction":largest}
    reasons=[]
    if garment_type!="tshirt": reasons.append("unsupported-garment")
    if m["frame_fraction"]<.015 or min(h,w)<32: reasons.append("tiny-mask")
    if m["frame_fraction"]>.85: reasons.append("almost-full-frame")
    if not .45<=w/h<=2.2: reasons.append("unusual-aspect")
    if m["center_fill"]<.80 or m["lower_center_fill"]<.70: reasons.append("incomplete-torso")
    if symmetry<.50: reasons.append("strong-asymmetry")
    if largest<.90: reasons.append("fragmented-mask")
    warnings=[]
    if x0==0 or y0==0 or x1==a.shape[1] or y1==a.shape[0]: warnings.append("touches-image-border")
    return {"status":"blocked" if reasons else "preview-only","reasons":reasons,"warnings":warnings,"metrics":m}

def assess_frontal_view(mask, quality, source_bounds=None):
    """Additional conservative *worn* short-sleeve preview check, not a pose classifier.

    Separates visible-cloth extraction from evidence for a complete frontal T-shirt.
    Uses only the observed silhouette; never adds, removes or synthesizes textile pixels.
    """
    if quality["status"]=="blocked" and not quality.get("metrics"):
        return quality
    result={**quality,"reasons":list(quality["reasons"]),
            "warnings":list(quality["warnings"]),"metrics":dict(quality["metrics"])}
    x0,y0,x1,y1=result["metrics"]["bbox"]
    a=mask[y0:y1,x0:x1]>127
    h,w=a.shape
    def row_bounds(start,end):
        subset=a[int(h*start):max(int(h*start)+1,int(h*end))]
        left=[];right=[]
        for row in subset:
            xs=np.flatnonzero(row)
            if xs.size:
                left.append(xs[0]);right.append(xs[-1]+1)
        return np.asarray(left),np.asarray(right)
    ul,ur=row_bounds(.12,.48)
    tl,tr=row_bounds(.52,.82)
    if ul.size and tl.size:
        # Compare sustained outer sleeve silhouette to the typical lower torso.
        left=max(0.,float(np.median(tl)-np.percentile(ul,20)))/w
        right=max(0.,float(np.percentile(ur,80)-np.median(tr)))/w
    else:
        left=right=0.
    result["metrics"].update({"left_sleeve_extension_fraction":left,
                               "right_sleeve_extension_fraction":right})
    if min(left,right)<.035:
        result["reasons"].append("bilateral-sleeves-not-established")
    bx0,by0,bx1,by1=source_bounds or (0,0,mask.shape[1],mask.shape[0])
    tolerance=2
    if y1>=by1-tolerance:
        result["reasons"].append("hem-outside-source")
    if x0<=bx0+tolerance or x1>=bx1-tolerance or y0<=by0+tolerance:
        result["reasons"].append("garment-touches-source-boundary")
    result["status"]="blocked" if result["reasons"] else "preview-only"
    return result

def shoulder_probes(base):
    # Probe the actual colored shoulder anatomy, not the background or neck.
    # BGRA palette belongs to the two original SVG assets.
    b,g,r,a=base.astype(np.int16).transpose(2,0,1)
    yy,xx=np.indices(a.shape)
    keep=(a>220)&(r>140)&(r-g>10)&(g-b>10)&(yy>=315)&(yy<420)&(
          ((xx>=270)&(xx<400))|((xx>500)&(xx<=630)))
    y,x=np.where(keep)
    return x[::3],y[::3]

def shoulder_coverage(alpha, base):
    x,y=shoulder_probes(base)
    return float((alpha[y,x]>=127).mean()) if len(x) else None

def adaptive_target(mask, source, legacy, base):
    """Search a small set of uniform scales and collar heights; never clip the source bbox."""
    x0,y0,x1,y1,ay=source
    w,h=x1-x0,y1-y0
    dw,dh=legacy[2]-legacy[0],legacy[3]-legacy[1]
    scale=dh/h
    if w*scale>dw*1.15: scale=dw/w
    cx=(legacy[0]+legacy[2])/2
    src_cx=(x0+x1)/2
    # First foreground pixel in the central neckline band, in source pixel-edge coordinates.
    cols=range(max(0,int(x0+w*.43)),min(mask.shape[1],int(x0+w*.57)+1))
    top_hits=[int(np.flatnonzero(mask[:,x]>127)[0]) for x in cols if (mask[:,x]>127).any()]
    collar=float(np.median(top_hits)) if top_hits else y0
    collar=float(np.clip(collar,y0,y0+h*.12))
    px,py=shoulder_probes(base)
    def target(s,t):
        return (cx-w*s/2,t,cx+w*s/2,t+h*s,t+(ay-y0)*s)
    def coverage(s,t):
        if not len(px):return 0.0
        xs=np.floor((px+.5-cx)/s+src_cx).astype(int)
        ys=np.floor((py+.5-t)/s+y0).astype(int)
        valid=(xs>=0)&(ys>=0)&(xs<mask.shape[1])&(ys<mask.shape[0])
        hit=np.zeros(len(px),bool);hit[valid]=mask[ys[valid],xs[valid]]>127
        return float(hit.mean())
    # Legacy top, uniform transform; all candidates stay inside the canvas.
    old_top=legacy[1]
    baseline=coverage(scale,old_top)
    best=(baseline,scale,old_top,baseline)
    for factor in (1.,1.04,1.08,1.12,1.16):
        s=scale*factor
        for collar_y in (297.,305.,313.,321.):
            t=collar_y-(collar-y0)*s
            box=target(s,t)
            if box[0]<0 or box[2]>base.shape[1] or t<288 or box[3]>805:continue
            c=coverage(s,t)
            score=c-.06*(factor-1)-.0004*abs(collar_y-305.)
            if c>=baseline and score>best[0]:best=(score,s,t,c)
    _,s,t,c=best
    return target(s,t),{"source_collar_y":collar,"target_collar_y":t+(collar-y0)*s,
                        "baseline_probe_coverage":baseline,"candidate_probe_coverage":c,
                        "scale_relative_to_legacy":s/scale,"method":"bounded uniform scale and collar alignment"}
