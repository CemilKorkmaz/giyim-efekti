"""Rasterize the project's own editable SVG silhouettes; composite the actual warped pixels.
Only the deliberately small absolute M/L/C/Z path subset is accepted. No remote assets.
"""
from pathlib import Path
from functools import lru_cache
import re
import numpy as np
from PIL import Image, ImageDraw
import xml.etree.ElementTree as ET

WIDTH,HEIGHT=900,1500
TARGETS={"male":(210.,310.,690.,735.,510.),"female":(224.,310.,676.,735.,510.)}

def path_points(d):
    tokens=re.findall(r"[MLCZ]|-?\d+(?:\.\d+)?",d)
    points=[]; i=0; current=None
    while i<len(tokens):
        op=tokens[i];i+=1
        if op in ("M","L"):
            current=np.array([float(v) for v in tokens[i:i+2]])
            i+=2;points.append(tuple(current))
        elif op=="C":
            p1,p2,p3=np.array([float(v) for v in tokens[i:i+6]]).reshape(3,2)
            i+=6; p0=current
            for t in np.linspace(0,1,25)[1:]:
                p=(1-t)**3*p0+3*(1-t)**2*t*p1+3*(1-t)*t*t*p2+t**3*p3
                points.append(tuple(p))
            current=p3
        elif op=="Z":
            if i!=len(tokens):raise ValueError("Only one closed subpath supported")
        else:raise ValueError("Unsupported SVG command: "+op)
    return points

@lru_cache(maxsize=2)
def avatar_base(name):
    if name not in TARGETS:raise ValueError("Unknown avatar")
    root=ET.parse(Path(__file__).with_name("avatars")/(name+".svg")).getroot()
    ss=2
    im=Image.new("RGBA",(WIDTH*ss,HEIGHT*ss),(0,0,0,0))
    draw=ImageDraw.Draw(im)
    for element in root:
        if not element.tag.endswith("}path"):continue
        points=[(round(x*ss),round(y*ss)) for x,y in path_points(element.attrib["d"])]
        draw.polygon(points,fill=element.attrib["fill"])
    arr=np.asarray(im.resize((WIDTH,HEIGHT),Image.Resampling.LANCZOS))[:,:,[2,1,0,3]].copy()
    arr.flags.writeable=False
    return arr

def compose(base, garment):
    """Straight-alpha BGRA source-over; opaque textile RGB stays byte-identical."""
    if base.shape!=garment.shape:raise ValueError("Avatar and garment dimensions mismatch")
    b=base.astype(np.float32)/255; g=garment.astype(np.float32)/255
    ga,ba=g[:,:,3:4],b[:,:,3:4]
    a=ga+ba*(1-ga)
    rgb=np.divide(g[:,:,:3]*ga+b[:,:,:3]*ba*(1-ga),a,out=np.zeros_like(g[:,:,:3]),where=a>0)
    result=np.clip(np.rint(np.concatenate([rgb,a],axis=2)*255),0,255).astype(np.uint8)
    result[garment[:,:,3]==255]=garment[garment[:,:,3]==255]
    return result
