package com.cemil.tshirtlab

import com.cemil.tshirtlab.image.GarmentWarper
import org.junit.Assert.*
import org.junit.Test

class WarpCoverageTest {
    @Test fun identityAndClippingAreMeasuredFromActualSupport() {
        val box=GarmentWarper.Box(0f,0f,20f,20f,5f)
        val pixels=IntArray(400){-1}
        val plan=GarmentWarper.Plan(box,box,1f,1f)
        val result=GarmentWarper.measureCoverage(pixels,20,20,pixels,20,20,plan)
        assertEquals(1f,result.fraction,1e-6f)
        assertEquals(400.0,result.expectedArea,1e-6)
        assertEquals(0f,GarmentWarper.measureCoverage(pixels,20,20,IntArray(400),20,20,plan).fraction,1e-6f)
        val shifted=GarmentWarper.Plan(box,box.copy(left=10f,right=30f),1f,1f)
        assertEquals(.5f,GarmentWarper.measureCoverage(pixels,20,20,pixels,20,20,shifted).fraction,1e-6f)
    }
    @Test fun squeezeUsesLocalAreaWithoutReportingFabricLoss() {
        val box=GarmentWarper.Box(0f,0f,40f,40f,10f)
        val plan=GarmentWarper.Plan(box,box,1f,.88f)
        val pixels=IntArray(1600){-1}
        val result=GarmentWarper.measureCoverage(pixels,40,40,pixels,40,40,plan)
        assertEquals(1f,result.fraction,1e-6f)
        assertTrue(result.expectedArea<1600 && result.expectedArea>1400)
    }
}
