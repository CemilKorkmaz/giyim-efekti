"""Reference fixtures for the Kotlin <-> Python parity test (raw binary + JSON metadata)."""
import sys, json, os; sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import cv2, numpy as np, onnx
from onnx import helper, TensorProto, numpy_helper
D="app/src/test/resources/masks"
os.makedirs(D,exist_ok=True)
rng=np.random.default_rng(7)

# ---- 1. a tiny deterministic "parser" graph: 1x1 conv producing 20 class logits at 1/4 res
C=20
w=rng.normal(0,1,(C,3,1,1)).astype(np.float32)
b=rng.normal(0,0.1,(C,)).astype(np.float32)
graph=helper.make_graph(
    [helper.make_node("Conv",["input.1","w","b"],["logits"],kernel_shape=[1,1])],
    "fake_parser",
    [helper.make_tensor_value_info("input.1",TensorProto.FLOAT,[1,3,473,473])],
    [helper.make_tensor_value_info("logits",TensorProto.FLOAT,[1,C,473,473]),
     helper.make_tensor_value_info("edge",TensorProto.FLOAT,[1,2,473,473])],
    [numpy_helper.from_array(w,"w"), numpy_helper.from_array(b,"b")])
# second output: reuse the same logits sliced -> keeps the graph trivial while exposing 2 outputs
graph.node.append(helper.make_node("Slice",["logits","starts","ends","axes"],["edge"]))
graph.initializer.extend([
    numpy_helper.from_array(np.array([0],dtype=np.int64),"starts"),
    numpy_helper.from_array(np.array([2],dtype=np.int64),"ends"),
    numpy_helper.from_array(np.array([1],dtype=np.int64),"axes")])
m=helper.make_model(graph, opset_imports=[helper.make_opsetid("",13)])
m.ir_version=7
onnx.save(m,f"{D}/fake_parser.onnx")

# ---- 2. synthetic photo -> fake logits, so the Kotlin preprocessing/upsample/argmax path can be
#         compared bit-for-bit without shipping a 67 MB model in the test resources
h,w=120,160
yy,xx=np.mgrid[0:h,0:w]
img=np.stack([(xx*255//w),(yy*255//h),((xx+yy)*255//(w+h))],axis=2).astype(np.uint8)  # RGB
img[30:90,40:120]=[210,150,120]     # "skin" patch
img[50:80,60:100]=[240,240,235]     # "white tee" patch
cv2.imwrite(f"{D}/parity_input.png",cv2.cvtColor(img,cv2.COLOR_RGB2BGR))
sess=onnxruntime=None
import onnxruntime as ort
sess=ort.InferenceSession(f"{D}/fake_parser.onnx",providers=["CPUExecutionProvider"])
x=cv2.resize(img,(473,473),interpolation=cv2.INTER_LINEAR).astype(np.float32)/127.5-1.0
tensor=np.ascontiguousarray(x.transpose(2,0,1)[None])
logits=sess.run(None,{"input.1":tensor})[0][0]           # (20,473,473)
# downsample to the real graph's 1/4 grid so the fixture is small AND realistic in shape
low=np.stack([cv2.resize(logits[c],(119,119),interpolation=cv2.INTER_AREA) for c in range(logits.shape[0])])
low=np.ascontiguousarray(low.astype(np.float32))
low.astype(np.float32).tofile(f"{D}/parity_logits.bin")
cls=low.argmax(0).astype(np.uint8)
cls.tofile(f"{D}/parity_classes.bin")
json.dump({"image":{"file":"parity_input.png","w":w,"h":h},
           "logits":{"file":"parity_logits.bin","c":int(low.shape[0]),"h":int(low.shape[1]),"w":int(low.shape[2])},
           "classes":{"file":"parity_classes.bin","h":int(cls.shape[0]),"w":int(cls.shape[1])}},
          open(f"{D}/parity.json","w"),indent=2)

# ---- 3. class maps from the real model over real photos (downscaled 4x) -> mask parity fixture
from human_parsing.engine import HumanParser, build_garment_mask
p=HumanParser('/tmp/lip_int8.onnx','lip')
for s in ["3a896173f5","492dd2a8a6","cb307baa91"]:
    bgr=cv2.imread(f"../test_images/{s}.jpg")
    r=p.run_cropped(bgr)
    gm=build_garment_mask(r,"lip")
    ch,cw=r.class_map.shape
    k=4
    small=cv2.resize(r.class_map,(cw//k,ch//k),interpolation=cv2.INTER_NEAREST)
    conf=cv2.resize(r.probs.astype(np.float32),(cw//k,ch//k),interpolation=cv2.INTER_AREA)
    small.tofile(f"{D}/real_{s}_classes.bin")
    conf.astype(np.float32).tofile(f"{D}/real_{s}_conf.bin")
    mask=build_garment_mask(type(r)(small,conf,r.labels,r.output_index,[],r.crop),"lip").mask
    mask.tofile(f"{D}/real_{s}_mask.bin")
    meta=json.load(open(f"{D}/mask_fixtures.json")) if os.path.exists(f"{D}/mask_fixtures.json") else {}
    meta[s]={"w":int(small.shape[1]),"h":int(small.shape[0]),"area":float((mask>0).mean())}
    json.dump(meta,open(f"{D}/mask_fixtures.json","w"),indent=2)
    print(s, small.shape, "area", round(float((mask>0).mean()),4))
