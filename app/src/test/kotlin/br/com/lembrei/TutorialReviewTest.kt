package br.com.lembrei

import br.com.lembrei.domain.*
import org.junit.Assert.*
import org.junit.Test

class TutorialReviewTest {
    private val guide = tutorials.first { it.id == "text" }
    private val review = ReviewedTutorialImage(guide.id, guide.version, 1, "com.whatsapp", 42, 7, "Imagem de teste", "Passo de teste")
    private fun match(step: Int = 1, packageId: String = "com.whatsapp", build: Long? = 42,
                      revision: Int = guide.version, reviews: List<ReviewedTutorialImage> = listOf(review)) =
        guide.copy(version = revision).reviewedImage(step, packageId, build, reviews)

    @Test fun exactReviewShowsOnlyItsOwnStep() {
        assertEquals(review, match())
        assertNull(match(step = 0))
        assertNull(tutorials.first { it.id == "voice" }.reviewedImage(1, "com.whatsapp", 42, listOf(review)))
    }
    @Test fun unknownChangedOrAmbiguousReviewSuppressesImage() {
        assertNull(match(build = null))
        assertNull(match(build = 43))
        assertNull(match(revision = guide.version + 1))
        assertNull(match(packageId = "other.test.app"))
        assertNull(match(reviews = emptyList()))
        assertNull(match(reviews = listOf(review, review.copy(drawable = 8))))
    }
}
