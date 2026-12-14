"""Paired comparison of the previous and candidate desktop parser preparation.
No automatic accuracy claims from mask size or model confidence.
"""
import argparse
import html
import json
from pathlib import Path
import numpy as np
from studio.pipeline import run,write_case,iou,json_ready

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--images",type=Path,default=Path("test_images"))
    p.add_argument("--out",type=Path,required=True)
    args=p.parse_args()
    args.out.mkdir(parents=True,exist_ok=True)
    rows=[]
    for path in sorted(args.images.glob("*.jpg")):
        pair={}
        masks={}
        for config in ("rgb-symmetric","bgr-symmetric"):
            stages,meta=run(path.read_bytes(),"worn","fp16",preprocess=config)
            folder=path.stem+"-"+config
            write_case(args.out/folder,stages,meta)
            masks[config]=stages["04-refined-mask"]
            pair[config]={"folder":folder,"pixels":meta["mask_pixels"],
                          "raw_pixels":int(np.count_nonzero(stages["03-raw-mask"])),
                          "coat_pixels":meta["semantic_class_counts"].get("coat"),
                          "fit_quality":meta["fit_quality"],"inference_ms":meta["inference_ms"],
                          "avatar":bool(meta.get("avatar_previews"))}
        row={"image":path.name,"pair":pair,"mask_iou_between_methods_not_accuracy":iou(*masks.values())}
        rows.append(row)
        print("COLOR_PAIR "+json.dumps(json_ready(row),allow_nan=False),flush=True)
    if not rows:raise RuntimeError("No test photos")
    (args.out/"comparison.json").write_text(json.dumps(json_ready(rows),indent=2,allow_nan=False),encoding="utf-8")
    sections=[]
    for row in rows:
        section=["<h2>"+html.escape(row["image"])+"</h2>"]
        for config,value in row["pair"].items():
            folder=html.escape(value["folder"],quote=True)
            section.append("<h3>"+html.escape(config)+"</h3>")
            for stage in ("01-original","02-classes","03-raw-mask","06-cutout","11-male-avatar"):
                if (args.out/value["folder"]/(stage+".png")).exists():
                    section.append(f'<figure><img src="{folder}/{stage}.png"><figcaption>{stage}</figcaption></figure>')
        section.append("<pre>"+html.escape(json.dumps(row,indent=2))+"</pre>")
        sections.append("".join(section))
    (args.out/"index.html").write_text('<!doctype html><meta charset=utf-8><title>Paired color preparation</title><style>body{font:15px system-ui;margin:24px}figure{display:inline-block;margin:6px}img{width:210px;height:240px;object-fit:contain;background:#ddd}pre{white-space:pre-wrap}</style><h1>RGB versus BGR — visual review required</h1>'+"".join(sections),encoding="utf-8")
    print("COLOR_COMPARE_COMPLETE",len(rows),"pairs",flush=True)
if __name__=="__main__":main()
