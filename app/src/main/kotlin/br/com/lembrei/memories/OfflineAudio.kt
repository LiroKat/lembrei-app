package br.com.lembrei.memories

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import org.vosk.Model
import org.vosk.Recognizer
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future

class OfflineAudio(private val context: Context) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var recording = false
    private var task: Future<*>? = null
    private var recorder: AudioRecord? = null
    private var player: AudioTrack? = null
    private var file: File? = null
    @Volatile private var failure: Exception? = null
    private var model: Model? = null
    private val audioDir = File(context.filesDir, "audio").apply { mkdirs() }
    fun start(): File {
        check(!recording) { "Já está gravando" }
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { "Permissão de microfone necessária" }
        check(audioDir.usableSpace > 8 * 1024 * 1024) { "Pouco espaço para gravar" }
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0) { "Microfone indisponível" }
        val input = AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192))
        if (input.state != AudioRecord.STATE_INITIALIZED) { input.release(); error("Microfone indisponível") }
        val target = File(audioDir, "${UUID.randomUUID()}.pcm")
        try { input.startRecording() } catch (e: Exception) { input.release(); throw e }
        recorder = input; file = target; failure = null; recording = true
        task = worker.submit {
            try {
                target.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (recording && total < 16000 * 2 * 120) {
                        val read = input.read(buffer, 0, buffer.size)
                        if (read < 0) error("Gravação interrompida")
                        if (read > 0) { output.write(buffer, 0, read); total += read }
                    }
                }
            } catch (e: Exception) { failure = e } finally { recording = false }
        }
        return target
    }
    fun stop(): File {
        recording = false
        task?.get()
        recorder?.let { try { it.stop() } finally { it.release() } }; recorder = null; task = null
        failure?.let { throw it }
        return checkNotNull(file).also { check(it.length() > 0) { "Nenhum áudio gravado" } }
    }
    @Synchronized fun transcribe(file: File): String {
        check(file.canonicalFile.parentFile == audioDir.canonicalFile && file.length() <= 4_000_000) { "Gravação inválida" }
        if (model == null) {
            val target = File(context.filesDir, "vosk-pt-v03")
            if (!File(target, ".ready").exists()) {
                target.mkdirs()
                copyAsset("vosk-model-small-pt-0.3", target)
                File(target, ".ready").writeText("1")
            }
            model = Model(target.absolutePath)
        }
        Recognizer(model, 16000f).use { recognizer ->
            val parts = mutableListOf<String>()
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer); if (n < 0) break
                    if (recognizer.acceptWaveForm(buffer, n)) parts += JSONObject(recognizer.result).optString("text")
                }
            }
            parts += JSONObject(recognizer.finalResult).optString("text")
            return parts.filter { it.isNotBlank() }.joinToString(" ")
        }
    }
    private fun copyAsset(path: String, target: File) {
        val children = context.assets.list(path).orEmpty()
        if (children.isEmpty()) context.assets.open(path).use { input -> target.outputStream().use(input::copyTo) }
        else { target.mkdirs(); children.forEach { copyAsset("$path/$it", File(target, it)) } }
    }
    fun play(file: File) {
        check(file.canonicalFile.parentFile == audioDir.canonicalFile && file.length() in 1..4_000_000) { "Áudio indisponível" }
        player?.release()
        val bytes = file.readBytes()
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(bytes.size).setTransferMode(AudioTrack.MODE_STATIC).build()
        player = track
        track.write(bytes, 0, bytes.size); track.play()
    }
    override fun close() {
        if (recorder != null) runCatching { stop() }
        player?.release(); player = null
        worker.shutdown()
        synchronized(this) { model?.close(); model = null }
    }
}

class OfflineNarrator(context: Context) : AutoCloseable {
    private var ready = false
    private var tts: TextToSpeech? = null
    init {
        tts = TextToSpeech(context) { status ->
            val engine = tts
            if (status == TextToSpeech.SUCCESS && engine != null) {
                val voice = engine.voices?.firstOrNull { it.locale.language == "pt" && it.locale.country == "BR" && !it.isNetworkConnectionRequired }
                if (voice != null) { engine.voice = voice; engine.setSpeechRate(0.85f); ready = true }
            }
        }
    }
    fun speak(text: String): Boolean = ready && tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString()) == TextToSpeech.SUCCESS
    override fun close() { tts?.stop(); tts?.shutdown(); ready = false }
}
