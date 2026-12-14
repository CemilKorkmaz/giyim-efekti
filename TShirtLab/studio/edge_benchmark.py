"""Known alpha, generated geometry and colors; no actual model-accuracy claim."""
import json
from pathlib import Path
import cv2
import numpy as np
from studio.edge_alpha import refine_edge
from studio.pipeline import cutout,png

def fixture(fg,bg):
    shape=np.array([(74,23),(49,28),(16,64),(40,85),(55,70),(55,146),(137,146),(137,70),(152,85),(176,64),(143,28),(118,23),(110,37),(82,37)],np.int32)
    hi=np.zeros((160*4,192*4),np.uint8)
    cv2.fillPoly(hi,[shape*4+np.array([1,2])],255)
    alpha=cv2.resize(hi,(192,160),interpolation=cv2.INTER_AREA)
    a=alpha.astype(np.float32)[:,:,None]/255
    image=np.rint(np.asarray(fg)*a+np.asarray(bg)*(1-a)).astype(np.uint8)
    hard=(alpha>=128).astype(np.uint8)*255
    return image,hard,alpha

def benchmark(out):
    out.mkdir(parents=True,exist_ok=True)
    rows=[]
    for name,fg,bg in (("navy-light",[105,52,24],[230,230,230]),
                       ("white-dark",[240,240,240],[36,40,45]),
                       ("red-green",[35,55,195],[54,170,45]),
                       ("low-contrast",[218,218,218],[229,229,229])):
        photo,hard,truth=fixture(fg,bg)
        result,stats=refine_edge(photo,hard)
        original=cutout(photo,hard)
        band=(truth>0)&(truth<255)
        def mae(alpha):return float(np.abs(alpha.astype(float)-truth)[band].mean()/255)
        old,new=mae(hard),mae(result[:,:,3])
        row={"case":name,"binary_edge_mae":old,"candidate_edge_mae":new,**stats}
        rows.append(row)
        for k,v in (("photo",photo),("reference",truth),("binary",original),("candidate",result)):
            (out/(name+"-"+k+".png")).write_bytes(png(v))
        print("EDGE_RESULT "+json.dumps(row),flush=True)
        assert stats["core_rgb_changed_pixels"]==0 and stats["outside_support_alpha_pixels"]==0
        if name!="low-contrast":assert new<old
        else:assert stats["alpha_changed_pixels"]==0
    (out/"summary.json").write_text(json.dumps(rows,indent=2))
    return rows
if __name__=="__main__":benchmark(Path("studio/reports/edge-benchmark"))
