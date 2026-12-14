import io
import unittest
import json
import tempfile
from pathlib import Path
import numpy as np
from PIL import Image
from studio.pipeline import decode, cutout, iou, png, recover_confident, reference_metrics, json_ready, write_case, roi_pixels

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
    def test_recovery_bounded_confidence(self):
        raw=np.zeros((100,100),np.uint8)
        raw[20:60,20:60]=255
        baseline=raw.copy()
        baseline[20:60,20]=0
        raw[90,90]=255
        confidence=np.ones(raw.shape,np.float32)
        confidence[20,20]=.2
        result=recover_confident(raw,baseline,confidence)
        self.assertEqual(result[30,20],255)
        self.assertEqual(result[20,20],0)
        self.assertEqual(result[90,90],0)
        self.assertTrue(np.all(result[baseline>0]==255))
    def test_reference_metrics(self):
        mask=np.zeros((30,30),np.uint8)
        mask[5:20,5:20]=255
        self.assertEqual(reference_metrics(mask,mask)["boundary_f1"],1.0)
        self.assertEqual(reference_metrics(mask,mask)["dice"],1.0)
    def test_numpy_crop_and_strict_json(self):
        raw={"crop":(np.int64(2),np.int64(3),np.int64(60),np.int64(80)),
             "scores":[np.float32(.5),np.float64(float("nan"))],"ok":np.bool_(True)}
        self.assertEqual(json.loads(json.dumps(json_ready(raw),allow_nan=False)),
                         {"crop":[2,3,60,80],"scores":[.5,None],"ok":True})
        with tempfile.TemporaryDirectory() as d:
            write_case(Path(d),{"mask":np.zeros((8,8),np.uint8)},raw)
            self.assertEqual(json.loads((Path(d)/"report.json").read_text())["crop"],[2,3,60,80])
    def test_person_roi_pixel_coordinates(self):
        self.assertEqual(roi_pixels([.25,.125,.75,.875],400,240),(100,30,300,210))
        for roi in ([.8,0,.2,1],[-.1,0,.8,1],[0,0,.01,.01],[0,0,float("nan"),1]):
            with self.assertRaises(ValueError):
                roi_pixels(roi,400,240)
    def test_original_avatar_composite(self):
        from studio.avatar import avatar_base,compose,WIDTH,HEIGHT
        for name in ("male","female"):
            base=avatar_base(name)
            self.assertEqual(base.shape,(HEIGHT,WIDTH,4))
            self.assertEqual(base[0,0,3],0)
            self.assertGreater(np.count_nonzero(base[:,:,3]),100000)
            cloth=np.zeros_like(base)
            cloth[360:680,300:600]=[12,45,180,255]
            final=compose(base,cloth)
            self.assertTrue(np.array_equal(final[360:680,300:600],cloth[360:680,300:600]))
            self.assertTrue(np.array_equal(final[100:250],base[100:250]))
    def test_fit_gate_preserves_cutout_and_rejects_fragment(self):
        from studio.fit_quality import assess_mask
        m=np.zeros((200,200),np.uint8)
        m[40:160,65:135]=255
        m[40:85,35:165]=255
        self.assertEqual(assess_mask(m)["status"],"preview-only")
        damaged=m.copy();damaged[85:160,90:112]=0
        result=assess_mask(damaged)
        self.assertEqual(result["status"],"blocked")
        self.assertIn("incomplete-torso",result["reasons"])
        self.assertEqual(damaged[120,100],0)
        self.assertEqual(assess_mask(m*0)["status"],"blocked")
    def test_adaptive_fit_bounds(self):
        from studio.fit_quality import adaptive_target
        from studio.avatar import avatar_base,TARGETS
        m=np.zeros((200,200),np.uint8)
        m[40:160,65:135]=255;m[40:85,35:165]=255
        for name in TARGETS:
            t,info=adaptive_target(m,(35.,40.,165.,160.,85.),TARGETS[name],avatar_base(name))
            self.assertGreaterEqual(t[1],288)
            self.assertLessEqual(t[3],805)
            self.assertGreaterEqual(info["candidate_probe_coverage"],info["baseline_probe_coverage"])
            self.assertAlmostEqual((t[2]-t[0])/(t[3]-t[1]),130/120)
    def test_parser_diagnostic_probes_and_normalization(self):
        from studio.parser_diagnostics import normalize,measure
        bgr=np.zeros((10,10,3),np.uint8)
        bgr[:,:,2]=255
        a=normalize(bgr,(8,8),"rgb-symmetric")
        b=normalize(bgr,(8,8),"bgr-symmetric")
        self.assertEqual(a.shape,(1,3,8,8))
        self.assertEqual(float(a[0,0,0,0]),1.0)
        self.assertEqual(float(b[0,0,0,0]),-1.0)
        cls=np.zeros((20,20),np.uint8);cls[2:9,2:9]=5
        r=measure(cls,{"positive":[[5,5]],"negative":[[15,15]]})
        self.assertEqual(r["balanced_probe_score"],1.0)
    def test_unknown_preprocessing_rejected_before_inference(self):
        from studio.pipeline import run
        with self.assertRaisesRegex(ValueError,"preprocessing"):
            run(b"","worn","fp16",preprocess="unknown")
    def test_worn_frontal_evidence_separates_side_and_cropped_views(self):
        from studio.fit_quality import assess_mask,assess_frontal_view
        m=np.zeros((240,240),np.uint8)
        m[40:180,80:160]=255;m[55:100,45:195]=255
        before=m.copy()
        good=assess_frontal_view(m,assess_mask(m))
        self.assertEqual(good["status"],"preview-only")
        self.assertTrue(np.array_equal(m,before))
        side=np.zeros_like(m);side[40:180,80:160]=255
        side_result=assess_frontal_view(side,assess_mask(side))
        self.assertIn("bilateral-sleeves-not-established",side_result["reasons"])
        self.assertEqual(side_result["status"],"blocked")
        cropped=m[:170].copy()
        clipped=assess_frontal_view(cropped,assess_mask(cropped))
        self.assertIn("hem-outside-source",clipped["reasons"])
        roi=assess_frontal_view(m,assess_mask(m),[20,20,220,180])
        self.assertIn("hem-outside-source",roi["reasons"])
        self.assertEqual(assess_frontal_view(m*0,assess_mask(m*0))["status"],"blocked")
    def test_edge_matte_known_alpha_and_roi(self):
        from studio.edge_benchmark import fixture
        from studio.edge_alpha import refine_edge
        photo,hard,truth=fixture([105,52,24],[230,230,230])
        result,stats=refine_edge(photo,hard)
        band=(truth>0)&(truth<255)
        before=np.abs(hard.astype(float)-truth)[band].mean()
        after=np.abs(result[:,:,3].astype(float)-truth)[band].mean()
        self.assertLess(after,before)
        self.assertEqual(stats["core_rgb_changed_pixels"],0)
        allowed=np.ones_like(hard)*255
        allowed[:,95:]=0
        limited,_=refine_edge(photo,hard,allowed)
        self.assertFalse(limited[:,95:,3].any())
        empty,_=refine_edge(photo,hard*0)
        self.assertFalse(empty.any())
    def test_coverage_matches_plain_geometry(self):
        from studio.edge_alpha import forward_coverage_exact
        from research.warp_compare import warp_similarity
        a=np.zeros((120,120,4),np.uint8)
        a[10:100,25:95]=[100,50,20,255]
        box=(25.,10.,95.,100.,40.)
        dest=(20.,20.,80.,110.,50.)
        out,_=warp_similarity(a,box,dest,120,140,plain=True)
        self.assertGreaterEqual(forward_coverage_exact(a,box,dest,out,plain=True),.99)
    def test_reference_region_review_ignores_unmarked_pixels(self):
        from studio.edge_real_review import reference_regions,region_metrics
        spec={"size":[10,10],"positive":[[[2,2],[4,2],[4,4],[2,4]]],
              "negative":[[[6,6],[8,6],[8,8],[6,8]]]}
        pos,neg=reference_regions((10,10),spec)
        alpha=np.zeros((10,10),np.uint8);alpha[pos]=255
        before=region_metrics(alpha,pos,neg)
        alpha[0,:]=255
        self.assertEqual(before,region_metrics(alpha,pos,neg))
        self.assertEqual(before["marked_cloth_recall"],1)
        self.assertEqual(before["marked_noncloth_false_positive"],0)
    def test_bounded_torso_fit_and_anchors(self):
        from studio.torso_fit import row_gain,warp_torso
        from research.warp_compare import warp_similarity
        a=np.zeros((160,160,4),np.uint8)
        a[20:140,45:115]=[80,100,180,255]
        a[20:65,20:140]=[80,100,180,255]
        a[30:50,65:95,:3]=[15,200,70]
        box=(20.,20.,140.,140.,65.)
        target=(20.,20.,140.,140.,65.)
        baseline,_=warp_similarity(a,box,target,160,160,plain=True)
        for gain in (.92,1.,1.08):
            out,metrics=warp_torso(a,box,target,160,160,gain)
            self.assertTrue(np.array_equal(out[:79],baseline[:79]))
            self.assertTrue(np.array_equal(out[139:],baseline[139:]))
            self.assertGreaterEqual(metrics["forward_coverage"],.99)
            self.assertLessEqual(metrics["max_horizontal_strain"],.081)
        self.assertTrue(np.allclose(row_gain([0,.3,.5,.98,1],.92),1))
        with self.assertRaises(ValueError):row_gain([.75],.5)
    def test_guided_sam_conservative_boundary(self):
        from studio.guided_sam import select_candidate
        m=np.zeros((120,120),np.uint8);m[30:90,30:90]=255
        c=np.zeros_like(m);c[m>0]=5
        conf=np.zeros(m.shape,np.float32);conf[m>0]=.95
        c[30:90,90:93]=14;conf[30:90,90:93]=.99
        sam=m.copy();sam[30:90,27:30]=255;sam[30:90,90:93]=255
        result,info=select_candidate(m,c,conf,[sam,np.full_like(m,255)])
        self.assertEqual(info["status"],"comparison-only")
        self.assertGreater(info["added_pixels"],0)
        self.assertEqual(info["forbidden_added_pixels"],0)
        self.assertEqual(info["core_removed_pixels"],0)
        self.assertFalse(result[30:90,90:93].any())
        self.assertTrue(np.all(result[m>0]==255))
        rejected,info=select_candidate(m,c,conf,[np.full_like(m,255)])
        self.assertEqual(info["status"],"no-compatible-candidate")
        self.assertTrue(np.array_equal(rejected,m))
    def test_manual_mask_refit_without_inference(self):
        from studio.manual_mask import refit
        from unittest.mock import patch
        photo=np.full((240,240,3),180,np.uint8)
        m=np.zeros((240,240),np.uint8)
        m[40:180,80:160]=255;m[55:100,45:195]=255
        with patch("onnxruntime.InferenceSession",side_effect=AssertionError("model must not run")):
            stages,meta=refit(png(photo),png(m),"worn",[20,20,220,220])
        self.assertFalse(meta["neural_inference_executed"])
        self.assertEqual(meta["inference_ms"],0)
        self.assertTrue(np.array_equal(stages["06-cutout"][:,:,3],m))
        self.assertTrue(np.all(stages["06-cutout"][m>0,:3]==180))
        self.assertIsNone(meta["raw_refined_iou"])
        with self.assertRaises(ValueError):refit(png(photo),png(m),"worn",[100,20,220,220])
        with self.assertRaises(ValueError):refit(png(photo),png(m[:100]),"flat")
        with self.assertRaises(ValueError):refit(png(photo),png(photo*np.array([1,0,0],np.uint8)),"flat")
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
