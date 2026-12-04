package br.com.lembrei.domain
import kotlin.test.*
class TutorialTest {
    @Test fun onlyThreeTopicsAndSixMessageFlows() {
        assertEquals(setOf("Pix Banrisul", "Videochamadas WhatsApp", "Mensagens WhatsApp"), tutorials.map { it.topic }.toSet())
        assertEquals(6, tutorials.count { it.topic == "Mensagens WhatsApp" })
    }
    @Test fun unverifiedExternalGuidesAreNeverMarkedValidated() {
        assertTrue(tutorials.all { it.verifiedVersion == null })
        assertTrue(tutorials.all { it.steps.isNotEmpty() })
    }
    @Test fun pixRequiresStoppingShareAndRecipientCheck() {
        val pix = tutorials.first { it.id == "pix" }
        assertTrue(pix.steps.any { it.contains("Encerre") })
        assertTrue(pix.steps.any { it.contains("não pague") })
    }
}
