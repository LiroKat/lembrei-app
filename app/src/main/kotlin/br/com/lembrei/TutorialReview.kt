package br.com.lembrei

import br.com.lembrei.domain.Tutorial

internal data class ReviewedTutorialImage(val guideId: String, val revision: Int, val step: Int,
    val packageId: String, val build: Long, val drawable: Int, val description: String, val instruction: String)

internal val tutorialImages = emptyList<ReviewedTutorialImage>()

internal val Tutorial.externalPackage: String
    get() = when (topic) {
        "Pix Banrisul" -> "br.com.banrisul"
        "Videochamadas WhatsApp", "Mensagens WhatsApp" -> "com.whatsapp"
        else -> ""
    }

internal fun Tutorial.reviewedImage(step: Int, packageId: String, build: Long?,
    catalog: List<ReviewedTutorialImage> = tutorialImages): ReviewedTutorialImage? {
    if (build == null || packageId.isEmpty() || packageId != externalPackage || step !in steps.indices) return null
    return catalog.singleOrNull { it.guideId == id && it.revision == version && it.step == step &&
        it.packageId == packageId && it.build == build && it.drawable != 0 && it.description.isNotBlank() &&
        it.instruction.isNotBlank() }
}
