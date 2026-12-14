"""Local batch reports. No public publishing or claimed accuracy without reference masks."""
import argparse
import html
import json
from pathlib import Path
from studio.pipeline import run, write_case, iou

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--images",type=Path,required=True)
    p.add_argument("--out",type=Path,required=True)
    p.add_argument("--models",nargs="+",default=["fp32","fp16","int8"])
    p.add_argument("--manifest",type=Path,help="JSON keyed by filename: mode, point, negative; normalized coordinates")
    args=p.parse_args()
    args.out.mkdir(parents=True,exist_ok=True)
    manifest=json.loads(args.manifest.read_text()) if args.manifest else {}
    rows=[]
    for idx,image in enumerate(sorted(args.images.iterdir())):
        if not image.is_file() or image.suffix.lower() not in {".jpg",".jpeg",".png",".webp"}:
            continue
        cfg=manifest.get(image.name,{})
        mode=cfg.get("mode","worn")
        masks={}
        cases=[]
        for model in (["sam"] if mode=="flat" else args.models):
            key=f"{idx:03d}-{model}"
            row={"image":image.name,"model":model,"directory":key}
            try:
                stages,meta=run(image.read_bytes(),mode,model,cfg.get("point"),cfg.get("negative"))
                write_case(args.out/key,stages,meta)
                row.update(meta)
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
    (args.out/"summary.json").write_text(json.dumps(rows,ensure_ascii=False,indent=2),encoding="utf-8")
    cards=[]
    for row in rows:
        cards.append("<section><h2>"+html.escape(row["image"]+" / "+row["model"])+"</h2><p>"+html.escape(row["status"])+"</p>")
        for stage in row.get("images",[]):
            src=html.escape(row["directory"]+"/"+stage+".png",quote=True)
            cards.append(f'<figure><img loading="lazy" src="{src}"><figcaption>{html.escape(stage)}</figcaption></figure>')
        cards.append("<pre>"+html.escape(json.dumps({k:v for k,v in row.items() if k!="images"},ensure_ascii=False,indent=2))+"</pre></section>")
    (args.out/"index.html").write_text('<!doctype html><meta charset=utf-8><title>TShirtLab batch</title><style>body{font:15px system-ui}section{border-top:1px solid #ccc}figure{display:inline-block;margin:8px}img{width:200px;height:240px;object-fit:contain;background:#eee}pre{white-space:pre-wrap}</style><h1>Batch report — visual review required</h1><p>FP32 similarity is not ground truth accuracy. Keep this report local unless image and model permissions allow sharing.</p>'+"".join(cards),encoding="utf-8")
    print(f"{len(rows)} model/image cases; report: {args.out/'index.html'}")
    return 1 if not rows or any(r["status"] in ("failed","empty mask") for r in rows) else 0

if __name__=="__main__":
    raise SystemExit(main())
