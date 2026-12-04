package com.cemil.tshirtlab.mannequin

/**
 * Stage 4-5 skeleton: a mannequin is a *drawing* (vector path or transparent PNG) plus a set of
 * anchor points in the drawing's own coordinate system. The warper (stage 5) will use these
 * anchors as the destination of the piecewise-affine transform of the cut-out t-shirt.
 *
 * Nothing here is downloaded: the art is drawn from original vector paths (see
 * [MannequinRenderer]) so there is no licence risk.
 */
data class Anchor(val x: Float, val y: Float)

/** The nine t-shirt landmarks from the brief, in mannequin pixels. */
data class MannequinAnchors(
    val leftShoulder: Anchor,
    val rightShoulder: Anchor,
    val collarCenter: Anchor,
    val leftSleeveEnd: Anchor,
    val rightSleeveEnd: Anchor,
    val leftArmpit: Anchor,
    val rightArmpit: Anchor,
    val leftHem: Anchor,
    val rightHem: Anchor,
)

enum class MannequinBody { SLIM, REGULAR, CURVY }

data class Mannequin(
    val id: String,
    val displayName: String,
    /** Canvas the anchors refer to. */
    val canvasWidth: Int,
    val canvasHeight: Int,
    val body: MannequinBody,
    val anchors: MannequinAnchors,
    /** Optional overlay drawn in front of the t-shirt (forearms, hands). */
    val foregroundLayerId: String? = null,
)

/** Built-in, original vector mannequins (proportions only, no third-party artwork). */
object Mannequins {

    private fun anchors(w: Int, h: Int, shoulderY: Float = 0.235f, hemY: Float = 0.62f) = MannequinAnchors(
        leftShoulder = Anchor(w * 0.33f, h * shoulderY),
        rightShoulder = Anchor(w * 0.67f, h * shoulderY),
        collarCenter = Anchor(w * 0.50f, h * (shoulderY - 0.02f)),
        leftSleeveEnd = Anchor(w * 0.20f, h * (shoulderY + 0.10f)),
        rightSleeveEnd = Anchor(w * 0.80f, h * (shoulderY + 0.10f)),
        leftArmpit = Anchor(w * 0.36f, h * (shoulderY + 0.115f)),
        rightArmpit = Anchor(w * 0.64f, h * (shoulderY + 0.115f)),
        leftHem = Anchor(w * 0.36f, h * hemY),
        rightHem = Anchor(w * 0.64f, h * hemY),
    )

    val ALL: List<Mannequin> = listOf(
        Mannequin("m_regular", "Erkek · Regular", 900, 1500, MannequinBody.REGULAR, anchors(900, 1500)),
        Mannequin("m_slim", "Erkek · Slim", 900, 1500, MannequinBody.SLIM, anchors(900, 1500, 0.23f, 0.60f)),
        Mannequin("f_regular", "Kadın · Regular", 900, 1500, MannequinBody.REGULAR, anchors(900, 1500, 0.245f, 0.63f)),
        Mannequin("f_curvy", "Kadın · Curvy", 900, 1500, MannequinBody.CURVY, anchors(900, 1500, 0.25f, 0.64f)),
    )
}
