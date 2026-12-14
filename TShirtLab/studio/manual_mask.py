"""Local editing of the observed mask, never reconstructing occluded textile."""
import io
import time
import cv2
import numpy as np
from PIL import Image
from studio.pipeline import decode,render_mask,finish_report

MAX_MASK_BYTES=4*1024*1024

def decode_mask(data,shape):
    if not data or len(data)>MAX_MASK_BYTES:raise ValueError("Mask file missing or too large")
    h,w=shape
    with Image.open(io.BytesIO(data)) as im:
        if im.format!="PNG" or im.size!=(w,h):
            raise ValueError("Mask must be a PNG matching the working image dimensions")
        if im.mode not in ("1","L","RGB","RGBA"):
            raise ValueError("Mask must be grayscale or black/white")
        if im.mode=="RGBA" and np.any(np.asarray(im)[:,:,3]!=255):
            raise ValueError("Mask canvas must be opaque")
        rgb=np.asarray(im.convert("RGB"))
        if np.any(rgb[:,:,0]!=rgb[:,:,1]) or np.any(rgb[:,:,1]!=rgb[:,:,2]):
            raise ValueError("Mask must be grayscale")
        return (rgb[:,:,0]>=128).astype(np.uint8)*255

def validate_bounds(bounds,w,h):
    if bounds is None:return None
    if not isinstance(bounds,list) or len(bounds)!=4 or any(type(v) is not int for v in bounds):
        raise ValueError("ROI must be four integer pixel coordinates")
    x0,y0,x1,y1=bounds
    if not (0<=x0<x1<=w and 0<=y0<y1<=h) or min(x1-x0,y1-y0)<32:
        raise ValueError("ROI is outside the working image")
    return bounds

def refit(photo_data,mask_data,mode,bounds=None):
    start=time.perf_counter()
    if mode not in ("worn","flat"):raise ValueError("Invalid photo mode")
    bgr,original_size=decode(photo_data)
    h,w=bgr.shape[:2]
    mask=decode_mask(mask_data,(h,w))
    bounds=validate_bounds(bounds,w,h)
    allowed=None
    if bounds is not None:
        if mode!="worn":raise ValueError("Person ROI is only supported in worn mode")
        x0,y0,x1,y1=bounds
        allowed=np.zeros_like(mask);allowed[y0:y1,x0:x1]=255
        if np.any((mask>0)&(allowed==0)):
            raise ValueError("Paint must remain within the selected person region")
    stages={"01-original":bgr}
    meta={"mode":mode,"model":"manual-mask","mask_origin":"user-edited-visible-pixels",
          "original_size":original_size,"working_size":[w,h],"selected_person_roi":bounds,
          "garment_type":"tshirt","warnings":["Kullanıcı düzenlemesi; görünmeyen kumaş üretilmez."],
          "provider":None,"inference_ms":0,"neural_inference_executed":False,
          "parity":"Desktop research path; Android pixel parity not yet verified."}
    render_mask(bgr,mask,None,mode,stages,meta,allowed)
    return finish_report(stages,meta,start)
