"""Research-only Android emulator vs desktop comparison on existing licensed fixtures."""
import argparse
import json
from pathlib import Path
import cv2
import numpy as np
from studio.pipeline import decode, png, recover_confident, iou, sha, MODELS
from studio.prepare_models import fetch
from studio.parser_diagnostics import normalize, measure
from studio.fit_quality import assess_mask, assess_frontal_view
from research.human_parsing.engine import HumanParser, build_garment_mask

ROOT=Path(__file__).resolve().parents[1]
NAMES=("3a896173f5","8b45605140","adfe43bd2d")
CONFIGS=("rgb-legacy","rgb-half","bgr-half")
WORK=ROOT/"app/build/runtime-parity"
EXPECTED="3edc6f37e70692cb3c5cf69fdc099e6dba7f19cc7de5e4602ddbe690560763e0"

def prepare():
    WORK.mkdir(parents=True,exist_ok=True)
    MODELS.mkdir(parents=True,exist_ok=True)
    model=fetch("parsing_lip_qdq.onnx")
    assert sha(model)==EXPECTED
    for stem in NAMES:
        bgr,_=decode((ROOT/"test_images"/(stem+".jpg")).read_bytes())
        assert bgr.shape[:2]==(683,1024)
        (WORK/(stem+".png")).write_bytes(png(bgr))
    # Same real flat sample and MobileSAM prompts used by the desktop HTTP smoke.
    from studio.pipeline import run
    source=ROOT/"app/src/main/assets/sample/tee_sample.jpg"
    stages,meta=run(source.read_bytes(),"flat","sam",point=[.5,.5],negative=[.02,.02])
    cut=stages["06-cutout"]
    assert cut.shape[2]==4 and (cut[:,:,3]>127).any()
    (WORK/"flat-cutout.png").write_bytes(png(cut))

def compare():
    out=WORK/"parity-output"
    rows=json.loads((out/"android-summary.json").read_text())
    assert len(rows)==9
    assert {(r["image"],r["config"]) for r in rows}=={(n+".jpg",c) for n in NAMES for c in CONFIGS}
    specs=json.loads((ROOT/"studio/visible-probes.json").read_text())
    path=MODELS/"parsing_lip_qdq.onnx"
    assert sha(path)==EXPECTED
    parser=HumanParser(str(path),"lip")
    report=[]
    for stem in NAMES:
        bgr=cv2.imread(str(WORK/(stem+".png")))
        assert bgr is not None and bgr.shape[:2]==(683,1024)
        for mode in ("rgb","bgr"):
            parser.preprocess=lambda image, m=mode:normalize(image,parser.input_hw,m+"-symmetric")
            parsed=parser.run_cropped(bgr)
            raw=(parsed.class_map==5).astype(np.uint8)*255
            mask=recover_confident(raw,build_garment_mask(parsed,"lip").mask,parsed.probs)
            for config in (("rgb-legacy","rgb-half") if mode=="rgb" else ("bgr-half",)):
                row=next(r for r in rows if r["image"]==stem+".jpg" and r["config"]==config)
                assert row["model_sha256"]==EXPECTED and row["input_sha256"]==sha(WORK/(stem+".png"))
                assert [row["width"],row["height"]]==[1024,683]
                prefix=out/(stem+"-"+config)
                ac=np.fromfile(str(prefix)+"-classes.bin",np.uint8).reshape(683,1024)
                am=np.fromfile(str(prefix)+"-mask.bin",np.uint8).reshape(683,1024)
                assert ac.max()<20 and np.isin(am,[0,255]).all()
                assert int((am>127).sum())==row["mask_pixels"]
                assert int((ac==5).sum())==row["raw_upper_pixels"]
                # Compare the shape rule on identical Android binary masks, not different inference outputs.
                gate=assess_frontal_view(am,assess_mask(am))
                assert sorted(gate["reasons"])==sorted(row["fit_gate_reasons"]), (stem,config,gate,row)
                assert row["fit_gate_allowed"]==(gate["status"]!="blocked")
                print("ANDROID_FIT_GATE",stem,config,row["fit_gate_allowed"],row["fit_gate_reasons"],flush=True)
                cut=cv2.imread(str(prefix)+"-cutout.png",cv2.IMREAD_UNCHANGED)
                assert cut is not None and cut.shape==(683,1024,4) and np.array_equal(cut[:,:,3],am)
                item={**row,"desktop_crop":list(parsed.crop) if parsed.crop is not None else None,
                      "class_agreement":float((ac==parsed.class_map).mean()),
                      "raw_upper_iou":iou((ac==5).astype(np.uint8)*255,raw),
                      "refined_mask_iou":iou(am,mask),
                      "android_probes":measure(ac,specs[stem+".jpg"]),
                      "desktop_probes":measure(parsed.class_map,specs[stem+".jpg"])}
                report.append(item)
                (out/(stem+"-"+config+"-desktop-mask.png")).write_bytes(png(mask))
                print("RUNTIME_PARITY",stem,config,"class",item["class_agreement"],"raw",item["raw_upper_iou"],"mask",item["refined_mask_iou"],"probe",item["android_probes"]["balanced_probe_score"],flush=True)
    (out/"comparison.json").write_text(json.dumps(report,indent=2,default=lambda o:o.item() if isinstance(o,np.generic) else list(o),allow_nan=False))
    # Verify the connected garment base across all six actual Android renders.
    for body_id in ("m_slim","m_regular","m_built","f_slim","f_regular","f_curvy"):
        body=cv2.imread(str(out/f"body-{body_id}.png"),cv2.IMREAD_UNCHANGED)
        assert body is not None and body.shape==(1500,900,4),body_id
        b,g,r,a=body.astype(np.int16).transpose(2,0,1)
        yy=np.arange(1500)[:,None]
        # Include the navy fabric and its seams, exclude the light shoes and skin.
        trousers=((a>220)&(b-r>12)&(r<100)&(g<120)&(yy>720)&(yy<1410)).astype(np.uint8)
        n,_,stats,_=cv2.connectedComponentsWithStats(trousers,connectivity=8)
        pixels=int(trousers.sum())
        assert n>1 and pixels>40000, (body_id,pixels)
        connected=float(stats[1:,cv2.CC_STAT_AREA].max()/pixels)
        assert connected>=.97,(body_id,connected)
        print("ANDROID_BODY_CONNECTED",body_id,pixels,connected,flush=True)
    sam=json.loads((out/"flat-android-sam.json").read_text())
    ref=cv2.imread(str(WORK/"flat-cutout.png"),cv2.IMREAD_UNCHANGED)
    assert ref is not None and ref.shape[:2]==(sam["height"],sam["width"])
    mask=np.fromfile(out/"flat-android-mask.bin",np.uint8).reshape(ref.shape[:2])
    assert np.isin(mask,[0,255]).all() and int((mask>127).sum())==sam["mask_pixels"]
    agreement=iou(mask,ref[:,:,3])
    assert agreement is not None and agreement>=.90,(agreement,sam)
    sam["desktop_mask_iou"]=agreement
    (out/"flat-android-sam.json").write_text(json.dumps(sam,indent=2))
    print("ANDROID_NATIVE_SAM_PARITY",json.dumps(sam),flush=True)
    fits=json.loads((out/"flat-fit-summary.json").read_text())
    assert {(x["mannequin"],x["mode"]) for x in fits}=={(m,k) for m in ("m_regular","f_regular") for k in ("uniform","shaped")}
    assert len(fits)==4
    for row in fits:
        prefix=out/("flat-"+row["mannequin"]+"-"+row["mode"])
        warp=cv2.imread(str(prefix)+"-warp.png",cv2.IMREAD_UNCHANGED)
        fit=cv2.imread(str(prefix)+"-fit.png",cv2.IMREAD_UNCHANGED)
        assert warp is not None and fit is not None and warp.shape==fit.shape==(1500,900,4)
        assert int((warp[:,:,3]>127).sum())==row["painted_pixels"]
        assert row["forward_coverage"]>=.99
    print("ANDROID_FLAT_FIT_REPORT",json.dumps(fits),flush=True)
    print("RUNTIME_COMPARISON_COMPLETE cases=9; agreement is not ground-truth accuracy",flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("command",choices=["prepare","compare"])
    p.add_argument("--research-only",action="store_true",required=True)
    args=p.parse_args()
    (prepare if args.command=="prepare" else compare)()
