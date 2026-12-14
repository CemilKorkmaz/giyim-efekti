"""Opt-in local research model preparation. No model files are added to Git or artifacts."""
from __future__ import annotations
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import urllib.request
from studio.pipeline import MODELS

# Exact byte count and digest from existing repository's verified model inventory/release.
SOURCES = {
    "parsing_lip.onnx": ("https://huggingface.co/basso4/humanparsing/resolve/main/parsing_lip.onnx",
                        266863411,"8436e1dae96e2601c373d1ace29c8f0978b16357d9038c17a8ba756cca376dbc"),
    "parsing_lip_qdq.onnx": ("https://github.com/CemilKorkmaz/giyim-efekti/releases/download/models-v0.5.0/parsing_lip_qdq.onnx",
                            67247236,"3edc6f37e70692cb3c5cf69fdc099e6dba7f19cc7de5e4602ddbe690560763e0"),
}

def digest(path):
    with path.open("rb") as f: return hashlib.file_digest(f,"sha256").hexdigest()

def fetch(name):
    url,size,expected=SOURCES[name]
    target=MODELS/name
    if target.is_file() and target.stat().st_size==size and digest(target)==expected:
        print(name,"already verified",flush=True);return target
    tmp=target.with_suffix(".partial")
    try:
        req=urllib.request.Request(url,headers={"User-Agent":"TShirtLab-Studio-research"})
        with urllib.request.urlopen(req,timeout=90) as response,tmp.open("wb") as out:
            h=hashlib.sha256();count=0
            while True:
                data=response.read(1024*1024)
                if not data:break
                count+=len(data)
                if count>size:raise ValueError("Model size exceeds pinned size")
                h.update(data);out.write(data)
            if count!=size or h.hexdigest()!=expected:raise ValueError("Model checksum/size mismatch: "+name)
        os.replace(tmp,target)
    finally:
        tmp.unlink(missing_ok=True)
    print(name,"verified",flush=True);return target

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--research-only",action="store_true",help="Acknowledge experimental use; no commercial/re-distribution permission is asserted")
    p.add_argument("--with-int8",action="store_true")
    p.add_argument("--fp16",action="store_true")
    args=p.parse_args()
    if not args.research_only:
        p.error("Use only with appropriate permission; review docs/model-verification.md and acknowledge --research-only.")
    MODELS.mkdir(parents=True,exist_ok=True)
    fp32=fetch("parsing_lip.onnx")
    if args.with_int8:fetch("parsing_lip_qdq.onnx")
    if args.fp16:
        out=MODELS/"parsing_lip_fp16.onnx"
        tmp=MODELS/"parsing_lip_fp16.build.onnx"
        tmp.unlink(missing_ok=True)
        subprocess.run([sys.executable,"research/make_fp16.py","--model",str(fp32),"--out",str(tmp)],check=True)
        if not tmp.is_file():raise RuntimeError("FP16 conversion or runtime validation failed")
        os.replace(tmp,out)
        print("FP16 validated by converter smoke test; SHA256:",digest(out),flush=True)
    print("Model rights remain unverified for commercial use. Do not publish weights.")
if __name__=="__main__":main()
