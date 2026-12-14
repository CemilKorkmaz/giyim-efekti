"""Exercise the actual FastAPI multipart endpoint with real model weights, no mocks."""
import argparse
import base64
import io
from pathlib import Path
from fastapi.testclient import TestClient
from PIL import Image
from studio.server import app

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--worn",action="store_true")
    args=p.parse_args()
    with TestClient(app,base_url="http://127.0.0.1:8765") as client:
        assert client.get("/").status_code==200
        assert client.get("/api/models").status_code==200
        assert client.get("/api/models",headers={"Host":"external.example"}).status_code==403
        assert client.post("/api/run",headers={"Origin":"https://external.example"}).status_code==403
        source=Path("app/src/main/assets/sample/worn_sample.jpg" if args.worn else "app/src/main/assets/sample/tee_sample.jpg")
        data={"mode":"worn" if args.worn else "flat","model":"fp16" if args.worn else "sam",
              "point":"[0.5,0.5]","negative":"[0.02,0.02]"}
        res=client.post("/api/run",data=data,files={"file":(source.name,source.read_bytes(),"image/jpeg")})
        assert res.status_code==200,res.text[:1000]
        result=res.json()
        assert result["report"]["mask_pixels"]>0
        assert Image.open(io.BytesIO(base64.b64decode(result["images"]["06-cutout"]))).mode=="RGBA"
        files={"file":("source.png",base64.b64decode(result["images"]["01-original"]),"image/png"),
               "mask":("mask.png",base64.b64decode(result["images"]["04-refined-mask"]),"image/png")}
        from unittest.mock import patch
        with patch("onnxruntime.InferenceSession",side_effect=AssertionError("unexpected model reload")):
            edited=client.post("/api/refit",files=files,data={"mode":data["mode"],"bounds":"null"})
        assert edited.status_code==200,edited.text[:1000]
        payload=edited.json()
        assert payload["report"]["neural_inference_executed"] is False
        assert payload["images"]["06-cutout"]==result["images"]["06-cutout"]
        assert client.get("/mask-editor.js").status_code==200
        assert client.post("/api/refit",files=files,data={"mode":"invalid"}).status_code==400
        assert client.post("/api/refit",headers={"Origin":"https://external.example"},files=files).status_code==403
        print("MANUAL_REFIT_HTTP_OK",payload["report"]["mask_pixels"])
        if args.worn:
            assert result["report"]["parser_preprocess"]=="bgr-symmetric"
            data["roi"]="[0.0,0.0,0.95,1.0]"
            cropped=client.post("/api/run",data=data,files={"file":(source.name,source.read_bytes(),"image/jpeg")})
            assert cropped.status_code==200,cropped.text[:1000]
            report=cropped.json()["report"]
            assert report["selected_person_roi"] is not None
            import numpy as np
            alpha=np.array(Image.open(io.BytesIO(base64.b64decode(cropped.json()["images"]["06-cutout"]))))[:,:,3]
            x0,y0,x1,y1=report["selected_person_roi"]
            alpha[y0:y1,x0:x1]=0
            assert not alpha.any(),"ROI alpha leakage"
            print("ROI_HTTP_SMOKE_OK",report["selected_person_roi"],"mask_pixels",report["mask_pixels"])
        print("HTTP_SMOKE_OK",result["report"]["model"],"crop",result["report"].get("crop"),
              "mask_pixels",result["report"]["mask_pixels"])
if __name__=="__main__":main()
