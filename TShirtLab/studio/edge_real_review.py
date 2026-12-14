"""Evaluate real cutout candidates on hand-marked, conservative reference regions.

Unmarked pixels (especially the exact garment boundary) are ignored. This is
not full-mask IoU or ground-truth alpha. Never use region scores as an edge
matting accuracy claim.
"""
import argparse
import json
from pathlib import Path
import cv2
import numpy as np
from studio.pipeline import run,write_case,png

def reference_regions(shape,spec):
    h,w=shape
    if spec["size"]!=[w,h]:raise ValueError("Reference/source dimensions differ")
    masks=[]
    for group in ("positive","negative"):
        mask=np.zeros((h,w),np.uint8)
        for polygon in spec[group]:
            pts=np.asarray(polygon,np.int32)
            if pts.ndim!=2 or pts.shape[1]!=2 or len(pts)<3 or (pts<0).any() or (pts[:,0]>=w).any() or (pts[:,1]>=h).any():
                raise ValueError("Invalid reference polygon")
            cv2.fillPoly(mask,[pts],1)
        masks.append(mask.astype(bool))
    if (masks[0]&masks[1]).any() or not all(m.any() for m in masks):
        raise ValueError("Overlapping or empty reference regions")
    return masks

def region_metrics(alpha,pos,neg):
    if alpha.shape!=pos.shape or pos.shape!=neg.shape:raise ValueError("Region shape mismatch")
    a=alpha.astype(np.float64)/255
    return {"marked_cloth_pixels":int(pos.sum()),"marked_noncloth_pixels":int(neg.sum()),
            "marked_cloth_alpha_mae":float((1-a[pos]).mean()),
            "marked_noncloth_alpha_mae":float(a[neg].mean()),
            "marked_cloth_recall":float((a[pos]>=.5).mean()),
            "marked_noncloth_false_positive":float((a[neg]>=.5).mean())}

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--mode",choices=("flat","worn"),required=True)
    p.add_argument("--out",type=Path,required=True)
    args=p.parse_args()
    specs=json.loads(Path(__file__).with_name("edge_reference_regions.json").read_text())
    rows=[]
    for name,spec in specs.items():
        if spec["mode"]!=args.mode:continue
        source=Path("app/src/main/assets/sample")/name
        stages,meta=run(source.read_bytes(),args.mode,"fp16" if args.mode=="worn" else "sam",
                        point=[.5,.5] if args.mode=="flat" else None,
                        negative=[.02,.02] if args.mode=="flat" else None, guided=args.mode=="worn")
        photo=stages["01-original"]
        pos,neg=reference_regions(photo.shape[:2],spec)
        marked=photo.copy()
        for mask,color in ((pos,[40,220,40]),(neg,[40,40,240])):
            marked[mask]=np.rint(.6*photo[mask]+.4*np.asarray(color)).astype(np.uint8)
        stages["12-reference-regions"]=marked
        row={"source":name,"mode":args.mode,"note":spec["note"],
             "binary":region_metrics(stages["06-cutout"][:,:,3],pos,neg),
             "candidate":region_metrics(stages["06b-edge-preview"][:,:,3],pos,neg),
             "edge_diagnostics":meta["edge_matte_experiment"],
             "fit_status":meta["avatar_status"]}
        if args.mode=="worn":
            guided=meta["guided_sam_experiment"]
            row["guided_sam_diagnostics"]=guided
            assert "06c-guided-sam-cutout" in stages
            row["guided_sam_regions"]=region_metrics(stages["06c-guided-sam-cutout"][:,:,3],pos,neg)
            for metric in ("forbidden_added_pixels","core_removed_pixels","outside_support_pixels"):
                assert guided.get(metric,0)==0
        rows.append(row)
        meta["manual_region_review"]=row
        write_case(args.out/source.stem,stages,meta)
        print("REAL_EDGE_REVIEW "+json.dumps(row,allow_nan=False),flush=True)
        assert row["edge_diagnostics"]["core_rgb_changed_pixels"]==0
        assert row["edge_diagnostics"]["outside_support_alpha_pixels"]==0
    if not rows:raise RuntimeError("No matching reference fixture")
    (args.out/"summary.json").write_text(json.dumps(rows,indent=2),encoding="utf-8")
if __name__=="__main__":main()
