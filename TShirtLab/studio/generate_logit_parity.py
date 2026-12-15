"""Independent OpenCV references from an existing stored model logit cube.

No weight downloads or neural execution. Little-endian floats, CHW logits.
Generated artifacts stay in build/; no private photos.
"""
from pathlib import Path
import cv2
import numpy as np

def main():
    root=Path(__file__).resolve().parents[1]
    source=root/"app/src/test/resources/masks/parity_logits.bin"
    cube=np.fromfile(source,dtype="<f4").reshape(20,119,119)
    assert np.isfinite(cube).all()
    out=root/"app/build/parity-fixtures"
    out.mkdir(parents=True,exist_ok=True)
    for w,h in ((160,120),(43,77),(1,1),(1,59),(173,1)):
        logits=cv2.resize(cube.transpose(1,2,0),(w,h),interpolation=cv2.INTER_LINEAR)
        shifted=logits-logits.max(axis=2,keepdims=True)
        ex=np.exp(shifted)
        probs=ex/ex.sum(axis=2,keepdims=True)
        classes=probs.argmax(axis=2).astype(np.uint8)
        confidence=probs.max(axis=2).astype("<f4")
        classes.tofile(out/f"classes-{w}x{h}.bin")
        confidence.tofile(out/f"confidence-{w}x{h}.bin")
        print("OPENCV_LOGIT_REFERENCE",w,h,classes.size,flush=True)
if __name__=="__main__":main()
