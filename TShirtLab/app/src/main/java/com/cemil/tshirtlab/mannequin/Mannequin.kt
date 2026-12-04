package com.cemil.tshirtlab.mannequin

/**
 * A mannequin is a *drawing* (original vector paths, see [MannequinRenderer]) plus the nine
 * t-shirt landmarks expressed in the drawing's own coordinate system. Those landmarks are the
 * destination of the piecewise-affine warp of the cut-out garment.
 */
enum class Gender { MALE, FEMALE }

enum class Build { SLIM, REGULAR, BUILT, CURVY }

data class Mannequin(
    val id: String,
    val displayName: String,
    val gender: Gender,
    val build: Build,
    /** Canvas the landmarks refer to (and the size of the composed preview). */
    val canvasWidth: Int,
    val canvasHeight: Int,
    /** Longest sleeve end for this cut (short sleeves expose more forearm). */
    val sleeveLength: Float,
    val anchors: TeeShape,
)

/**
 * Built-in catalogue. Six bodies (3 male, 3 female) drawn from original paths, so nothing here
 * carries a licence question — no photo, no stock illustration, no third-party asset.
 *
 * Landmarks are generated from a small body profile instead of being hand-copied 54 numbers:
 * shoulder width, torso length and hem width differ per build, which is exactly what the warp
 * needs to look right.
 */
object Mannequins {

    const val CANVAS_WIDTH = 900
    const val CANVAS_HEIGHT = 1500

    internal data class Profile(
        val shoulderHalf: Float, // fraction of canvas width, centre -> shoulder seam
        val shoulderY: Float,    // fraction of canvas height
        val chestHalf: Float,
        val hemHalf: Float,
        val hemY: Float,
        val sleeveLength: Float, // fraction of canvas height below the shoulder
        val neckDrop: Float,
    )

    internal val MALE_SLIM = Profile(0.150f, 0.240f, 0.130f, 0.120f, 0.615f, 0.115f, 0.020f)
    private val MALE_REGULAR = Profile(0.165f, 0.235f, 0.145f, 0.137f, 0.625f, 0.120f, 0.021f)
    private val MALE_BUILT = Profile(0.180f, 0.230f, 0.160f, 0.155f, 0.640f, 0.130f, 0.022f)
    private val FEMALE_SLIM = Profile(0.140f, 0.250f, 0.120f, 0.110f, 0.630f, 0.105f, 0.019f)
    private val FEMALE_REGULAR = Profile(0.150f, 0.250f, 0.133f, 0.124f, 0.635f, 0.110f, 0.020f)
    private val FEMALE_CURVY = Profile(0.165f, 0.255f, 0.155f, 0.150f, 0.655f, 0.118f, 0.022f)

    internal fun shape(profile: Profile): TeeShape {
        val w = CANVAS_WIDTH.toFloat()
        val h = CANVAS_HEIGHT.toFloat()
        val cx = w / 2f
        val shoulderY = h * profile.shoulderY
        val armpitY = shoulderY + h * 0.085f
        val sleeveY = shoulderY + h * profile.sleeveLength
        return TeeShape(
            collar = FloatPoint(cx, shoulderY - h * profile.neckDrop),
            leftShoulder = FloatPoint(cx - w * profile.shoulderHalf, shoulderY),
            rightShoulder = FloatPoint(cx + w * profile.shoulderHalf, shoulderY),
            leftSleeveEnd = FloatPoint(cx - w * (profile.shoulderHalf + 0.085f), sleeveY),
            rightSleeveEnd = FloatPoint(cx + w * (profile.shoulderHalf + 0.085f), sleeveY),
            leftArmpit = FloatPoint(cx - w * profile.chestHalf, armpitY),
            rightArmpit = FloatPoint(cx + w * profile.chestHalf, armpitY),
            leftHem = FloatPoint(cx - w * profile.hemHalf, h * profile.hemY),
            rightHem = FloatPoint(cx + w * profile.hemHalf, h * profile.hemY),
        )
    }

    val ALL: List<Mannequin> = listOf(
        Mannequin(
            id = "m_slim", displayName = "Erkek · Slim", gender = Gender.MALE, build = Build.SLIM,
            canvasWidth = CANVAS_WIDTH, canvasHeight = CANVAS_HEIGHT,
            sleeveLength = MALE_SLIM.sleeveLength, anchors = shape(MALE_SLIM),
        ),
        Mannequin(
            id = "m_regular", displayName = "Erkek · Regular", gender = Gender.MALE, build = Build.REGULAR,
            canvasWidth = CANVAS_WIDTH, canvasHeight = CANVAS_HEIGHT,
            sleeveLength = MALE_REGULAR.sleeveLength, anchors = shape(MALE_REGULAR),
        ),
        Mannequin(
            id = "m_built", displayName = "Erkek · Yapılı", gender = Gender.MALE, build = Build.BUILT,
            canvasWidth = CANVAS_WIDTH, canvasHeight = CANVAS_HEIGHT,
            sleeveLength = MALE_BUILT.sleeveLength, anchors = shape(MALE_BUILT),
        ),
        Mannequin(
            id = "f_slim", displayName = "Kadın · Slim", gender = Gender.FEMALE, build = Build.SLIM,
            canvasWidth = CANVAS_WIDTH, canvasHeight = CANVAS_HEIGHT,
            sleeveLength = FEMALE_SLIM.sleeveLength, anchors = shape(FEMALE_SLIM),
        ),
        Mannequin(
            id = "f_regular", displayName = "Kadın · Regular", gender = Gender.FEMALE, build = Build.REGULAR,
            canvasWidth = CANVAS_WIDTH, canvasHeight = CANVAS_HEIGHT,
            sleeveLength = FEMALE_REGULAR.sleeveLength, anchors = shape(FEMALE_REGULAR),
        ),
        Mannequin(
            id = "f_curvy", displayName = "Kadın · Curvy", gender = Gender.FEMALE, build = Build.CURVY,
            canvasWidth = CANVAS_WIDTH, canvasHeight = CANVAS_HEIGHT,
            sleeveLength = FEMALE_CURVY.sleeveLength, anchors = shape(FEMALE_CURVY),
        ),
    )

    fun byId(id: String): Mannequin = ALL.firstOrNull { it.id == id } ?: ALL[0]
}
