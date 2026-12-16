package com.cemil.tshirtlab

import com.cemil.tshirtlab.mannequin.*
import com.cemil.tshirtlab.image.GarmentWarper
import org.junit.Assert.*
import org.junit.Test

class MannequinPlacementTest {
    @Test fun armsExtendOutwardForAllSixBodies() {
        for(m in Mannequins.ALL) for(left in listOf(true,false)) {
            val j=MannequinRenderer.armJoints(m,left)
            val armpit=if(left)m.anchors.leftArmpit else m.anchors.rightArmpit
            val sleeve=if(left)m.anchors.leftSleeveEnd else m.anchors.rightSleeveEnd
            assertTrue((j.elbow.x-armpit.x)*j.sign>0)
            assertTrue((j.wrist.x-j.elbow.x)*j.sign>0)
            assertTrue((sleeve.x-j.elbow.x)*j.sign>0)
            assertTrue(j.wrist.y>j.elbow.y)
        }
    }

    @Test fun collarAnchoredFitDoesNotExtendPastHem() {
        val source=GarmentShape.derive(TeeShape(
            collar=FloatPoint(200f,45f),
            leftShoulder=FloatPoint(115f,25f),rightShoulder=FloatPoint(285f,25f),
            leftSleeveEnd=FloatPoint(20f,120f),rightSleeveEnd=FloatPoint(380f,120f),
            leftArmpit=FloatPoint(120f,140f),rightArmpit=FloatPoint(280f,140f),
            leftHem=FloatPoint(120f,390f),rightHem=FloatPoint(280f,390f)))
        for(m in Mannequins.ALL){
            val p=GarmentPlacer.place(source,m)
            assertEquals(m.anchors.collar.y,p.target.collar.y,0.01f)
            assertTrue(maxOf(p.target.leftHem.y,p.target.rightHem.y)<=maxOf(m.anchors.leftHem.y,m.anchors.rightHem.y)+.01f)
            val box=GarmentWarper.targetBoxOf(GarmentShape.derive(p.target))
            assertTrue(box.top<=p.target.collar.y)
            assertTrue(box.top<=p.target.leftShoulder.y+.01f)
            assertTrue(p.scale>0f && p.scale.isFinite())
        }
    }
}
