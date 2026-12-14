"""Research-only test of input normalization and output head sensitivity.

Hand-picked interior point probes are NOT pixel-accurate masks or a validation dataset.
They diagnose obvious class confusion without rewarding reconstructed/hidden fabric.
Never select a shipping configuration from this small development set alone.
"""
from __future__ import annotations
import argparse
import json
from pathlib import Path
import time
import cv2
import numpy as np
from studio.pipeline import decode, model_path, roi_pixels, png, json_ready
from research.human_parsing.engine import HumanParser, PALETTE

CONFIGS=("rgb-symmetric","rgb-imagenet","bgr-symmetric","bgr-imagenet")

def normalize(bgr, hw, config):
    if config not in CONFIGS: raise ValueError("Unknown normalization")
    h,w=hw
    rgb=config.startswith("rgb")
    x=cv2.cvtColor(bgr,cv2.COLOR_BGR2RGB) if rgb else bgr
    x=cv2.resize(x,(w,h),interpolation=cv2.INTER_LINEAR).astype(np.float32)/255.
    if config.endswith("symmetric"):
        x=x*2-1
    else:
        mean=np.array([.485,.456,.406],np.float32)
        std=np.array([.229,.224,.225],np.float32)
        if not rgb: mean,std=mean[::-1],std[::-1]
        x=(x-mean)/std
    return np.ascontiguousarray(x.transpose(2,0,1)[None,...],dtype=np.float32)

def measure(classes, spec, label=5):
    points={}
    for group in ("positive","negative"):
        observations=[]
        for x,y in spec[group]:
            if not (0<=x<classes.shape[1] and 0<=y<classes.shape[0]):
                raise ValueError("Probe outside image")
            patch=classes[max(0,y-2):y+3,max(0,x-2):x+3]
            hit=float((patch==label).mean())
            counts=np.bincount(patch.ravel(),minlength=20)
            observations.append({"xy":[x,y],"majority_class":int(counts.argmax()),
                                 "upper_fraction":hit})
        points[group]=observations
    pos=float(np.mean([v["upper_fraction"] for v in points["positive"]]))
    neg=float(np.mean([v["upper_fraction"] for v in points["negative"]]))
    return {"visible_cloth_probe_recall":pos,"noncloth_probe_false_positive":neg,
            "balanced_probe_score":(pos+1-neg)/2,"points":points}

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--out",type=Path,required=True)
    p.add_argument("--images",type=Path,default=Path("test_images"))
    p.add_argument("--model",choices=("fp16","fp32"),default="fp16")
    args=p.parse_args()
    specs=json.loads(Path(__file__).with_name("visible-probes.json").read_text())
    args.out.mkdir(parents=True,exist_ok=True)
    parser=HumanParser(str(model_path(args.model)),"lip")
    heads=[i for i,o in enumerate(parser.sess.get_outputs()) if len(o.shape)==4 and o.shape[1]==20]
    if not heads: raise RuntimeError("No 20-class output")
    baseline_head=heads[-1]
    rows=[]
    for name,spec in specs.items():
        bgr,_=decode((args.images/name).read_bytes())
        h,w=bgr.shape[:2]
        if spec["size"]!=[w,h]:raise ValueError("Probe/source size mismatch: "+name)
        marked=bgr.copy()
        for group,color in (("positive",(0,220,0)),("negative",(0,0,240))):
            for x,y in spec[group]:cv2.circle(marked,(x,y),5,color,2)
        (args.out/(Path(name).stem+"-probes.png")).write_bytes(png(marked))
        boxes=[("full",None)]
        if spec["roi"] is not None:boxes.append(("roi",roi_pixels(spec["roi"],w,h)))
        for scope,box in boxes:
            for config in CONFIGS:
                parser.preprocess=lambda image,c=config:normalize(image,parser.input_hw,c)
                for head in heads:
                    parser.output_index=head
                    start=time.perf_counter()
                    if box:
                        x0,y0,x1,y1=box
                        result=parser.run_cropped(bgr[y0:y1,x0:x1])
                        classes=np.zeros((h,w),np.uint8)
                        classes[y0:y1,x0:x1]=result.class_map
                    else:
                        result=parser.run_cropped(bgr)
                        classes=result.class_map
                    elapsed=round((time.perf_counter()-start)*1000)
                    metrics=measure(classes,spec)
                    tag=f"{Path(name).stem}-{scope}-{config}-head{head}"
                    semantic=PALETTE[classes][...,::-1].copy()
                    mask=(classes==5).astype(np.uint8)*255
                    (args.out/(tag+"-classes.png")).write_bytes(png(semantic))
                    (args.out/(tag+"-mask.png")).write_bytes(png(mask))
                    row={"image":name,"scope":scope,"config":config,"head":head,
                         "baseline":config=="rgb-symmetric" and head==baseline_head,
                         "inference_ms":elapsed,"upper_pixels":int((classes==5).sum()),
                         "coat_pixels":int((classes==7).sum()),**metrics}
                    rows.append(row)
                    print("PROBE_RESULT "+json.dumps({k:v for k,v in row.items() if k!="points"}),flush=True)
    (args.out/"results.json").write_text(json.dumps(json_ready(rows),indent=2,allow_nan=False))
    print("PROBE_EXPERIMENT_COMPLETE",len(rows),"cases. Development probes only; no accuracy or deployment claim.")
if __name__=="__main__":main()
