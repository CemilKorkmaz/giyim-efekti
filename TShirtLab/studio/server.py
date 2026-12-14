"""Loopback-only web lab. No photo uploads to external services."""
import base64
import io
import json
import threading
import zipfile
from pathlib import Path
from fastapi import FastAPI, File, Form, HTTPException, Request, UploadFile
from fastapi.responses import HTMLResponse, JSONResponse
from PIL import UnidentifiedImageError
from studio.pipeline import available, run, png, MAX_BYTES, json_ready
from fastapi.responses import Response

app = FastAPI(title="TShirtLab Studio")
LOCK = threading.Lock()

@app.middleware("http")
async def local_only(request: Request, call_next):
    # Reject cross-origin browser requests including DNS rebinding.
    allowed = {"127.0.0.1:8765", "localhost:8765", "127.0.0.1", "localhost"}
    if request.headers.get("host") not in allowed:
        return JSONResponse({"detail":"Localhost only"},status_code=403)
    origin = request.headers.get("origin")
    if origin and origin not in {"http://127.0.0.1:8765","http://localhost:8765"}:
        return JSONResponse({"detail":"Cross-origin request rejected"},status_code=403)
    limit=MAX_BYTES+65536+(4*1024*1024 if request.url.path=="/api/refit" else 0)
    if request.method=="POST" and int(request.headers.get("content-length","0") or "0") > limit:
        return JSONResponse({"detail":"Upload too large"},status_code=413)
    return await call_next(request)

@app.get("/",response_class=HTMLResponse)
def home():
    return Path(__file__).with_name("index.html").read_text(encoding="utf-8")

@app.get("/zip.js")
def zip_script():
    return Response(Path(__file__).with_name("zip.js").read_text(encoding="utf-8"),
                    media_type="application/javascript")

@app.get("/mask-editor.js")
def editor_script():
    return Response(Path(__file__).with_name("mask-editor.js").read_text(encoding="utf-8"),media_type="application/javascript")

@app.get("/api/models")
def models():
    return available()

@app.post("/api/run")
def process(file: UploadFile=File(...), mode: str=Form("worn"), model: str=Form("fp16"),
            point: str=Form("null"), negative: str=Form("null"), candidate: int=Form(0), roi: str=Form("null"), preprocess: str=Form("bgr-symmetric"), guided: bool=Form(False)):
    data=file.file.read(MAX_BYTES+1)
    try:
        p,n=json.loads(point),json.loads(negative)
        with LOCK:
            stages,meta=run(data,mode,model,p,n,candidate,roi=json.loads(roi),preprocess=preprocess,guided=guided)
        output={name:base64.b64encode(png(im)).decode("ascii") for name,im in stages.items()}
        return {"images":output,"report":json_ready(meta)}
    except (ValueError,TypeError,UnidentifiedImageError) as exc:
        raise HTTPException(400,str(exc)) from exc
    except Exception as exc:
        raise HTTPException(500,f"Model/pipeline failed: {exc}") from exc

@app.post("/api/refit")
def refit_mask(file: UploadFile=File(...), mask: UploadFile=File(...),
               mode: str=Form("worn"), bounds: str=Form("null")):
    from studio.manual_mask import refit,MAX_MASK_BYTES
    try:
        with LOCK:
            stages,meta=refit(file.file.read(MAX_BYTES+1),mask.file.read(MAX_MASK_BYTES+1),
                              mode,json.loads(bounds))
        return {"images":{name:base64.b64encode(png(im)).decode("ascii") for name,im in stages.items()},
                "report":json_ready(meta)}
    except (ValueError,TypeError,UnidentifiedImageError) as exc:
        raise HTTPException(400,str(exc)) from exc
    except Exception as exc:
        raise HTTPException(500,f"Refit failed: {exc}") from exc
