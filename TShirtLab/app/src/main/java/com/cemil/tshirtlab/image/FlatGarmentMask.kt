package com.cemil.tshirtlab.image

import com.cemil.tshirtlab.ai.SegmentationResult
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** Flat product photos: resize logits before threshold, as in desktop MobileSAM.
 * Never apply human skin or hip heuristics. Caller owns the returned mask.
 */
object FlatGarmentMask {
    fun fromCandidate(result: SegmentationResult,index:Int,width:Int,height:Int):GarmentRefiner.Result {
        require(width>0 && height>0 && index in result.candidates.indices)
        val logits=result.candidates[index]
        val frame=result.frame.size
        val fit=SegmentationResult.fit(width,height,result.frame)
        val up=SegmentationResult.bilinear(logits.values,logits.size,logits.size,frame,frame)
        val cropped=FloatArray(fit.width*fit.height)
        for(y in 0 until fit.height) up.copyInto(cropped,y*fit.width,y*frame,y*frame+fit.width)
        val full=SegmentationResult.bilinear(cropped,fit.width,fit.height,width,height)
        val bytes=ByteArray(full.size){if(full[it]>0f)255.toByte() else 0}
        val mask=Mat(height,width,CvType.CV_8UC1)
        mask.put(0,0,bytes)
        val kernel=Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE,Size(3.0,3.0))
        try {
            Imgproc.morphologyEx(mask,mask,Imgproc.MORPH_CLOSE,kernel,Point(-1.0,-1.0),2)
            Imgproc.morphologyEx(mask,mask,Imgproc.MORPH_OPEN,kernel)
            MaskProcessor.removeSmallComponents(mask,.02)
            val coverage=Core.countNonZero(mask).toDouble()/bytes.size
            return GarmentRefiner.Result(mask,coverage,false,false,0,
                if(coverage in 0.01..0.75) emptyList() else listOf("Düz ürün maskesi kontrol edilmeli."))
        } catch(t:Throwable) { mask.release(); throw t }
        finally {kernel.release()}
    }
}
