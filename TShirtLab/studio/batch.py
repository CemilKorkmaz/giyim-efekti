"""Local batch reports. No public publishing or claimed accuracy without reference masks."""
import argparse
import html
import json
import shutil
import statistics
import cv2
from pathlib import Path
from studio.pipeline import run, write_case, iou, reference_metrics, json_ready

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--images",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True)
    p.add_argument("--models",nargs="+",default=["fp32","fp16","int8"])
    p.add_argument("--manifest",type=Path,help="JSON keyed by filename: mode, point, negative; normalized coordinates")
    p.add_argument("--reference",type=Path,help="Manually verified binary masks, <stem>_mask.png")
    p.add_argument("--allow-empty",action="store_true",help="Report empty masks without failing infrastructure CI")
    p.add_argument("--only-manifest",action="store_true",help="Only evaluate named manifest entries")
    p.add_argument("--preprocess",choices=("rgb-symmetric","bgr-symmetric"),default="bgr-symmetric")
    args=p.parse_args()
    if args.only_manifest and not args.manifest: p.error("--only-manifest requires --manifest")
    args.out.mkdir(parents=True,exist_ok=True)
    manifest=json.loads(args.manifest.read_text()) if args.manifest else {}
    rows=[]
    for idx,image in enumerate(sorted(args.images.iterdir())):
        if not image.is_file() or image.suffix.lower() not in {".jpg",".jpeg",".png",".webp"}:
            continue
        if args.only_manifest and image.name not in manifest:
            continue
        cfg=manifest.get(image.name,{})
        mode=cfg.get("mode","worn")
        masks={}
        cases=[]
        for model in (["sam"] if mode=="flat" else args.models):
            key=f"{idx:03d}-{model}"
            row={"image":image.name,"model":model,"directory":key}
            try:
                stages,meta=run(image.read_bytes(),mode,model,cfg.get("point"),cfg.get("negative"),roi=cfg.get("roi"),preprocess=args.preprocess)
                if args.reference:
                    rp=args.reference/(image.stem+"_mask.png")
                    if rp.is_file():
                        ref=cv2.imread(str(rp),cv2.IMREAD_GRAYSCALE)
                        if ref is None:
                            raise ValueError("Unreadable reference: "+rp.name)
                        w,h=meta["working_size"]
                        ow,oh=meta["original_size"]
                        if ref.shape not in ((h,w),(oh,ow)):
                            raise ValueError("Reference must match oriented source or working size")
                        ref=cv2.resize(ref,(w,h),interpolation=cv2.INTER_NEAREST)
                        meta["ground_truth_metrics"]=reference_metrics(stages["04-refined-mask"],ref)
                        meta["reference_file"]=rp.name
                write_case(args.out/key,stages,meta)
                row.update(meta)
                row["model"]=model
                masks[model]=stages["04-refined-mask"]
                row["images"]=list(stages)
                row["status"]="needs visual review" if meta["mask_pixels"] else "empty mask"
            except Exception as exc:
                row["status"]="failed"
                row["error"]=str(exc)
            cases.append(row)
        for row in cases:
            model=row["model"]
            if model in masks and "fp32" in masks:
                row["iou_vs_fp32_not_accuracy"]=iou(masks[model],masks["fp32"])
            rows.append(row)
            print(f"{row['image']} / {model}: {row['status']}; "
                  f"inference_ms={row.get('inference_ms')} "
                  f"iou_vs_fp32={row.get('iou_vs_fp32_not_accuracy')} "
                  f"coverage={row.get('forward_coverage')} "
                  f"error={row.get('error','')}",flush=True)
    license_file=args.images/"LICENSES.md"
    if license_file.is_file():
        shutil.copyfile(license_file,args.out/"LICENSES.md")
    rows=json_ready(rows)
    (args.out/"summary.json").write_text(json.dumps(rows,ensure_ascii=False,indent=2,allow_nan=False),encoding="utf-8")
    aggregate={}
    for name in sorted({row["model"] for row in rows}):
        group=[r for r in rows if r["model"]==name]
        valid=[r for r in group if r["status"]!="failed"]
        def values(key):
            return [r[key] for r in valid if r.get(key) is not None]
        scores=values("iou_vs_fp32_not_accuracy")
        times=values("inference_ms")
        cover=values("forward_coverage")
        aggregate[name]={"cases":len(group),"execution_failures":len(group)-len(valid),
                         "empty_masks":sum(r["status"]=="empty mask" for r in valid),
                         "avatar_blocked":sum(r.get("fit_quality",{}).get("status")=="blocked" for r in valid),
                         "avatar_previews":sum(bool(r.get("avatar_previews")) for r in valid),
                         "visible_cloth_candidates":sum(r.get("extraction_status")=="visible-cloth-candidate" for r in valid),
                         "fit_rejection_reasons":{reason:sum(reason in r.get("fit_quality",{}).get("reasons",[]) for r in valid) for reason in sorted({reason for r in valid for reason in r.get("fit_quality",{}).get("reasons",[])})},
                         "full_frame_masks":sum(r.get("mask_pixels")==r["working_size"][0]*r["working_size"][1] for r in valid),
                         "median_inference_ms":statistics.median(times) if times else None,
                         "mean_iou_vs_fp32_not_accuracy":statistics.mean(scores) if scores else None,
                         "minimum_iou_vs_fp32":min(scores) if scores else None,
                         "iou_pairs":len(scores),"minimum_forward_coverage":min(cover) if cover else None}
    (args.out/"aggregate.json").write_text(json.dumps(aggregate,indent=2,allow_nan=False),encoding="utf-8")
    print("MODEL_AGGREGATE "+json.dumps(aggregate,allow_nan=False),flush=True)
    cards=[]
    for row in rows:
        cards.append("<section><h2>"+html.escape(row["image"]+" / "+row["model"])+"</h2><p>"+html.escape(row["status"])+"</p>")
        for stage in row.get("images",[]):
            src=html.escape(row["directory"]+"/"+stage+".png",quote=True)
            cards.append(f'<figure><img loading="lazy" src="{src}"><figcaption>{html.escape(stage)}</figcaption></figure>')
        cards.append("<pre>"+html.escape(json.dumps({k:v for k,v in row.items() if k!="images"},ensure_ascii=False,indent=2))+"</pre></section>")
    (args.out/"index.html").write_text('<!doctype html><meta charset=utf-8><title>TShirtLab batch</title><style>body{font:15px system-ui}section{border-top:1px solid #ccc}figure{display:inline-block;margin:8px}img{width:200px;height:240px;object-fit:contain;background:#eee}pre{white-space:pre-wrap}</style><h1>Batch report — visual review required</h1><p>FP32 similarity is not ground truth accuracy. Keep this report local unless image and model permissions allow sharing.</p>'+"".join(cards),encoding="utf-8")
    print(f"{len(rows)} model/image cases; report: {args.out/'index.html'}")
    print(json.dumps({"cases":len(rows),"failed":sum(r["status"]=="failed" for r in rows),
        "empty":sum(r["status"]=="empty mask" for r in rows),
        "needs_visual_review":sum(r["status"]=="needs visual review" for r in rows)}))
    return 1 if not rows or any(r["status"]=="failed" or
        (r["status"]=="empty mask" and not args.allow_empty) for r in rows) else 0

if __name__=="__main__":
    raise SystemExit(main())
