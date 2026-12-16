package com.cemil.tshirtlab.engine

import com.cemil.tshirtlab.mannequin.Mannequins
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** UI-independent, local two-stage integration boundary. The caller owns the input cutout
 * and may reuse it for many mannequins, without loading or invoking an inference model.
 * A Blocked outcome never contains a composed image. This is a conservative 2D preview,
 * not size prediction, occluded-cloth reconstruction, or a production release endorsement.
 */
class GarmentPreviewEngine {
    sealed interface Outcome {
        data class Blocked(val reasons:List<String>):Outcome
        data class Ready(val fit:GarmentFittingEngine.Fit):Outcome
    }

    suspend fun preview(
        cutout:GarmentExtractionEngine.Cutout,
        mannequinId:String,
        bodyOnlyCorrection:Boolean=true,
        shadow:Boolean=true,
        showForeground:Boolean=true,
    ):Outcome = withContext(Dispatchers.Default) {
        val mannequin=requireNotNull(Mannequins.ALL.find { it.id==mannequinId }) { "Unknown mannequin ID" }
        val bitmap=cutout.bitmap
        val w=bitmap.width;val h=bitmap.height
        require(w==cutout.width && h==cutout.height && cutout.mask.size.toLong()==w.toLong()*h)
        val alpha=ByteArray(w*h)
        val row=IntArray(w)
        for(y in 0 until h){
            bitmap.getPixels(row,0,w,0,y,w,1)
            for(x in 0 until w) alpha[y*w+x]=(row[x] ushr 24).toByte()
        }
        val reasons=FrontalFitGate.assess(alpha,w,h,cutout.garmentType).reasons.toMutableList()
        if(!cutout.quality.acceptable) reasons.add("extraction-quality-unconfirmed")
        if(reasons.isNotEmpty()) return@withContext Outcome.Blocked(reasons)
        val fit=GarmentFittingEngine().fit(cutout,mannequin,shadow=shadow,
            showForeground=showForeground,bodyOnlyCorrection=bodyOnlyCorrection)
        if(fit.fabricRetention<.99f){
            fit.warped.recycle();fit.composed.recycle()
            return@withContext Outcome.Blocked(listOf("insufficient-fabric-coverage"))
        }
        Outcome.Ready(fit)
    }
}
