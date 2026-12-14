"""Real MobileSAM smoke; synthetic fixture, not a real-photo benchmark."""
import io
import json
from pathlib import Path
from PIL import Image, ImageDraw
from studio.pipeline import run, write_case, iou
import numpy as np

def main():
    image=Image.new("RGB",(400,400),"#e9e8e5")
    shape=[(150,55),(110,63),(40,135),(90,190),(122,155),(122,345),(278,345),(278,155),(310,190),(360,135),(290,63),(250,55),(230,80),(170,80)]
    ImageDraw.Draw(image).polygon(shape,fill="#245585")
    ref=Image.new("L",image.size)
    ImageDraw.Draw(ref).polygon(shape,fill=255)
    buf=io.BytesIO()
    image.save(buf,format="PNG")
    stages,meta=run(buf.getvalue(),"flat","sam",point=[.5,.55],negative=[.03,.03])
    meta["synthetic_reference_iou"]=iou(stages["04-refined-mask"],np.asarray(ref))
    meta["fixture"]="Synthetic polygon; not a real garment benchmark"
    target=Path("studio/reports/smoke")
    write_case(target,stages,meta)
    ref.save(target/"reference.png")
    print(json.dumps(meta,indent=2))
    assert 0 < meta["mask_pixels"] < 400*400, "Empty or full image mask"
    assert stages["06-cutout"].shape==(400,400,4)
    assert "09-shaped-fit" in stages
    # This threshold is only a synthetic smoke criterion, not real-photo accuracy.
    assert meta["synthetic_reference_iou"] is not None and meta["synthetic_reference_iou"] >= .50
if __name__=="__main__":
    main()
