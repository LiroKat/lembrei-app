package br.com.lembrei
import androidx.test.platform.app.InstrumentationRegistry
import br.com.lembrei.memories.OfflineAudio
import br.com.lembrei.domain.matchesMemory
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.Assert.*
import java.io.File
class OfflineSpeechTest {
    @Test fun bundledModelIndexesSyntheticPortugueseRecording() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val assets = instrumentation.context.assets
        assumeTrue(
            "PCM sintético ausente. Execute scripts/New-SpeechFixture.ps1 e reconstrua o APK de testes.",
            "oculos.pcm" in assets.list("").orEmpty()
        )
        val file=File(File(context.filesDir,"audio").apply {mkdirs()},"synthetic-test.pcm")
        try {
            assets.open("oculos.pcm").use { input -> file.outputStream().use { input.copyTo(it) } }
            OfflineAudio(context).use { audio ->
                val transcript = audio.transcribe(file)
                assertTrue("Reconhecimento de óculos", matchesMemory(transcript, "óculos"))
                assertTrue("Reconhecimento de gaveta", matchesMemory(transcript, "gaveta"))
            }
        } finally {
            file.delete()
        }
    }
}
