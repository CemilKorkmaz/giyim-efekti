package com.cemil.tshirtlab

import com.cemil.tshirtlab.engine.FrontalFitGate
import org.junit.Assert.*
import org.junit.Test

class FrontalFitGateTest {
    private val w=200
    private val h=220
    private fun tee():ByteArray {
        val a=ByteArray(w*h)
        for(y in 30 until 190) for(x in 55 until 145) a[y*w+x]=255.toByte()
        for(y in 40 until 85) for(x in 25 until 175) a[y*w+x]=255.toByte()
        return a
    }
    @Test fun completeTeePassesAndDoesNotMutate() {
        val a=tee();val before=a.copyOf()
        assertTrue(FrontalFitGate.assess(a,w,h).allowed)
        assertArrayEquals(before,a)
    }
    @Test fun emptyAndUnsupportedAreBlocked() {
        assertEquals(listOf("empty-mask"),FrontalFitGate.assess(ByteArray(w*h),w,h).reasons)
        assertTrue("unsupported-garment" in FrontalFitGate.assess(tee(),w,h,"not-tshirt").reasons)
    }
    @Test fun croppedHemIsBlocked() {
        val a=tee()
        for(y in 190 until h) for(x in 55 until 145) a[y*w+x]=255.toByte()
        assertTrue("hem-outside-source" in FrontalFitGate.assess(a,w,h).reasons)
    }
    @Test fun missingSleeveIsBlocked() {
        val a=tee()
        for(y in 40 until 85) for(x in 145 until 175) a[y*w+x]=0
        assertTrue("bilateral-sleeves-not-established" in FrontalFitGate.assess(a,w,h).reasons)
    }
    @Test fun disconnectedAndHollowTorsoAreBlocked() {
        val a=tee()
        for(y in 105 until 135) for(x in 0 until w) a[y*w+x]=0
        val result=FrontalFitGate.assess(a,w,h)
        assertFalse(result.allowed)
        assertTrue("fragmented-mask" in result.reasons)
        assertTrue("incomplete-torso" in result.reasons)
    }
}
