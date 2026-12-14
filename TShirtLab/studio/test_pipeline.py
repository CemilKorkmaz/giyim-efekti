import io
import unittest
import numpy as np
from PIL import Image
from studio.pipeline import decode, cutout, iou, png

class StudioTests(unittest.TestCase):
    def test_decode_and_alpha(self):
        buf=io.BytesIO()
        Image.new("RGB",(20,10),(180,60,20)).save(buf,format="PNG")
        bgr,size=decode(buf.getvalue())
        self.assertEqual(size,[20,10])
        mask=np.zeros((10,20),np.uint8)
        mask[2:8,3:17]=255
        out=cutout(bgr,mask)
        self.assertTrue(np.array_equal(out[:,:,3],mask))
        self.assertTrue(np.all(out[mask==0,:3]==0))
        self.assertTrue(np.all(out[mask>0,:3]==[20,60,180]))
        self.assertEqual(Image.open(io.BytesIO(png(out))).mode,"RGBA")
    def test_iou(self):
        a=np.array([[0,255],[255,0]],np.uint8)
        b=np.array([[0,255],[0,255]],np.uint8)
        self.assertAlmostEqual(iou(a,b),1/3)
        self.assertIsNone(iou(a*0,b*0))
    def test_invalid_input(self):
        with self.assertRaises(ValueError):
            decode(b"")
    def test_real_warp_identity_geometry(self):
        from research.warp_compare import warp_similarity, forward_coverage
        a=np.zeros((100,100,4),np.uint8)
        a[20:80,30:70]=[50,100,150,255]
        box=(30.,20.,70.,80.,40.)
        out,_=warp_similarity(a,box,box,100,100,plain=True)
        self.assertGreaterEqual(iou(a[:,:,3],out[:,:,3]),.98)
        self.assertGreaterEqual(forward_coverage(a,box,box,out,100,100),.99)
if __name__=="__main__":
    unittest.main()
