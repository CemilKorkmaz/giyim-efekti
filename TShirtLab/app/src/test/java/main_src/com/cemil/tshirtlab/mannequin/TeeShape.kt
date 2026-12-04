package com.cemil.tshirtlab.mannequin

/**
 * The nine t-shirt landmarks from the brief, in one coordinate system. The same structure is used
 * twice: for the *source* (the cut-out t-shirt, dragged by the user) and for the *destination*
 * (the mannequin). Keeping one type makes the mesh builder trivial and testable.
 */
data class TeeShape(
    /** 1 · collar centre (the highest point of the neckline). */
    val collar: FloatPoint,
    /** 2 · left shoulder (viewer's left = garment's right). */
    val leftShoulder: FloatPoint,
    /** 3 · right shoulder. */
    val rightShoulder: FloatPoint,
    /** 4 · left sleeve end. */
    val leftSleeveEnd: FloatPoint,
    /** 5 · right sleeve end. */
    val rightSleeveEnd: FloatPoint,
    /** 6 · left armpit (where the sleeve seam meets the body). */
    val leftArmpit: FloatPoint,
    /** 7 · right armpit. */
    val rightArmpit: FloatPoint,
    /** 8 · left hem corner. */
    val leftHem: FloatPoint,
    /** 9 · right hem corner. */
    val rightHem: FloatPoint,
) {
    companion object {
        const val COUNT = 9
        val LABELS = listOf(
            "Yaka merkezi",
            "Sol omuz",
            "Sağ omuz",
            "Sol kol ucu",
            "Sağ kol ucu",
            "Sol koltuk altı",
            "Sağ koltuk altı",
            "Sol etek ucu",
            "Sağ etek ucu",
        )
    }

    fun get(index: Int): FloatPoint = when (index) {
        0 -> collar
        1 -> leftShoulder
        2 -> rightShoulder
        3 -> leftSleeveEnd
        4 -> rightSleeveEnd
        5 -> leftArmpit
        6 -> rightArmpit
        7 -> leftHem
        8 -> rightHem
        else -> error("index $index")
    }

    fun with(index: Int, point: FloatPoint): TeeShape = when (index) {
        0 -> copy(collar = point)
        1 -> copy(leftShoulder = point)
        2 -> copy(rightShoulder = point)
        3 -> copy(leftSleeveEnd = point)
        4 -> copy(rightSleeveEnd = point)
        5 -> copy(leftArmpit = point)
        6 -> copy(rightArmpit = point)
        7 -> copy(leftHem = point)
        8 -> copy(rightHem = point)
        else -> this
    }

    /** (x0,y0,x1,y1,…) with the nine points in [LABELS] order. */
    fun toArray(): FloatArray = FloatArray(COUNT * 2).also { out ->
        for (i in 0 until COUNT) {
            out[i * 2] = get(i).x
            out[i * 2 + 1] = get(i).y
        }
    }

    fun scaled(factor: Float): TeeShape = TeeShape(
        collar * factor, leftShoulder * factor, rightShoulder * factor,
        leftSleeveEnd * factor, rightSleeveEnd * factor,
        leftArmpit * factor, rightArmpit * factor,
        leftHem * factor, rightHem * factor,
    )

    fun moved(dx: Float, dy: Float): TeeShape {
        val d = FloatPoint(dx, dy)
        return TeeShape(
            collar + d, leftShoulder + d, rightShoulder + d,
            leftSleeveEnd + d, rightSleeveEnd + d,
            leftArmpit + d, rightArmpit + d, leftHem + d, rightHem + d,
        )
    }

    /** Rough validation so the UI can warn instead of producing a torn warp. */
    fun warnings(): List<String> = buildList {
        if (collar.y > leftShoulder.y + 4f || collar.y > rightShoulder.y + 4f) {
            add("Yaka omuzların altında görünüyor; yaka noktasını yukarı taşıyın.")
        }
        if (leftArmpit.y < leftShoulder.y) add("Sol koltuk altı omuzun üstünde.")
        if (rightArmpit.y < rightShoulder.y) add("Sağ koltuk altı omuzun üstünde.")
        if (leftHem.y < leftArmpit.y) add("Sol etek ucu koltuk altının üstünde.")
        if (rightHem.y < rightArmpit.y) add("Sağ etek ucu koltuk altının üstünde.")
        if (leftSleeveEnd.x > leftArmpit.x) add("Sol kol ucu gövdenin içinde kalmış.")
        if (rightSleeveEnd.x < rightArmpit.x) add("Sağ kol ucu gövdenin içinde kalmış.")
    }
}

data class FloatPoint(val x: Float, val y: Float) {
    operator fun plus(other: FloatPoint) = FloatPoint(x + other.x, y + other.y)
    operator fun times(factor: Float) = FloatPoint(x * factor, y * factor)
    fun distanceTo(other: FloatPoint) = kotlin.math.hypot(x - other.x, y - other.y)
}
