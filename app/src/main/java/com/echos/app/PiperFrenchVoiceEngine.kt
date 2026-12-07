package com.echos.app

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * French Piper voice. Unlike a raw multilingual grapheme TTS route, this model
 * uses the French eSpeak NG phonemizer bundled in its model archive.
 */
internal object PiperFrenchVoicePack {
    const val ID = "piper_fr_siwi"
    const val LABEL = "Français · Siwis (phonétique)"
    const val APPROXIMATE_SIZE = "~65 Mo"
    private const val ARCHIVE = "vits-piper-fr_FR-siwis-medium.tar.bz2"
    private const val BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"
    private const val MODEL_DIR = "piper-fr-siwi"

    fun directory(context: Context) = File(context.filesDir, "neural-voices/$MODEL_DIR")

    fun isInstalled(context: Context): Boolean {
        val dir = directory(context)
        return File(dir, "fr_FR-siwis-medium.onnx").let { it.isFile && it.length() > 0L } &&
            File(dir, "tokens.txt").let { it.isFile && it.length() > 0L } &&
            File(dir, "espeak-ng-data").isDirectory
    }

    fun downloadAndInstall(context: Context, progress: (Int) -> Unit) {
        val base = File(context.filesDir, "neural-voices")
        if (!base.exists() && !base.mkdirs()) error("Impossible de créer le dossier des voix.")
        val archive = File(base, ARCHIVE)
        val temp = File(base, "piper-fr-siwi-extract-tmp")
        val staging = File(base, "piper-fr-siwi-install-stage")
        var connection: HttpURLConnection? = null
        try {
            progress(0)
            connection = (URL(BASE + ARCHIVE).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000
                readTimeout = 120000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "ECHOS-Android")
                setRequestProperty("Accept-Encoding", "identity")
            }
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) error("Téléchargement du modèle impossible (HTTP $code).")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(archive).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var countTotal = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException("Téléchargement interrompu")
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        output.write(buffer, 0, count)
                        countTotal += count
                        if (total > 0L) progress((countTotal * 48L / total).toInt().coerceIn(0, 48))
                    }
                    output.fd.sync()
                    if (total > 0L && countTotal != total) error("Téléchargement incomplet : $countTotal / $total octets.")
                }
            }
            if (!archive.isFile || archive.length() < 1024L) error("Archive vocale vide ou invalide.")
            temp.deleteRecursively()
            staging.deleteRecursively()
            if (!temp.mkdirs()) error("Impossible de préparer l'extraction.")
            progress(50)
            BZip2CompressorInputStream(FileInputStream(archive)).use { bz ->
                TarArchiveInputStream(bz).use { tar ->
                    var entry = tar.nextTarEntry
                    var extracted = 0L
                    val expected = 100L * 1024L * 1024L
                    while (entry != null) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException("Extraction interrompue")
                        val name = entry.name.replace('\\', '/').trimStart('/')
                        if (name.split('/').any { it == ".." }) throw SecurityException("Chemin invalide dans l'archive.")
                        val output = File(temp, name)
                        val canonicalRoot = temp.canonicalPath + File.separator
                        if (output.canonicalPath != temp.canonicalPath && !output.canonicalPath.startsWith(canonicalRoot)) {
                            throw SecurityException("Chemin d'extraction interdit.")
                        }
                        if (entry.isDirectory) {
                            output.mkdirs()
                        } else if (entry.isFile) {
                            output.parentFile?.mkdirs()
                            FileOutputStream(output).use { out ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val n = tar.read(buffer)
                                    if (n < 0) break
                                    out.write(buffer, 0, n)
                                    extracted += n
                                    progress((50 + extracted * 38L / expected).toInt().coerceIn(50, 88))
                                }
                            }
                        }
                        entry = tar.nextTarEntry
                    }
                }
            }
            progress(90)
            val root = File(temp, "vits-piper-fr_FR-siwis-medium").takeIf { it.isDirectory }
                ?: temp.listFiles()?.singleOrNull()?.takeIf { it.isDirectory }
                ?: temp
            val required = listOf("fr_FR-siwis-medium.onnx", "tokens.txt")
            val missing = required.filter { !File(root, it).isFile || File(root, it).length() <= 0L }
            if (missing.isNotEmpty() || !File(root, "espeak-ng-data").isDirectory) {
                error("Le pack français est incomplet : " + (missing + if (!File(root, "espeak-ng-data").isDirectory) listOf("espeak-ng-data") else emptyList()).joinToString())
            }
            if (!staging.mkdirs()) error("Impossible de préparer l'installation du modèle.")
            root.listFiles()?.forEach { item ->
                val target = File(staging, item.name)
                if (item.isDirectory) item.copyRecursively(target, overwrite = true)
                else item.copyTo(target, overwrite = true)
            }
            directory(context).deleteRecursively()
            val finalDir = directory(context)
            if (!staging.renameTo(finalDir)) staging.copyRecursively(finalDir, overwrite = true)
            if (!isInstalled(context)) error("La validation du modèle vocal français a échoué.")
            progress(100)
            archive.delete()
        } finally {
            connection?.disconnect()
            temp.deleteRecursively()
            staging.deleteRecursively()
        }
    }
}

internal class PiperFrenchVoiceEngine(private val context: Context) {
    private var tts: OfflineTts? = null
    private val stopRequested = AtomicBoolean(false)
    @Volatile private var activeTrack: AudioTrack? = null

    @Synchronized
    private fun ensureLoaded(): OfflineTts {
        tts?.let { return it }
        val dir = PiperFrenchVoicePack.directory(context)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = File(dir, "fr_FR-siwis-medium.onnx").absolutePath,
                    tokens = File(dir, "tokens.txt").absolutePath,
                    dataDir = File(dir, "espeak-ng-data").absolutePath
                ),
                numThreads = 1,
                debug = false,
                provider = "cpu"
            ),
            maxNumSentences = 1
        )
        return OfflineTts(config = config).also { tts = it }
    }

    fun stop() {
        stopRequested.set(true)
        try {
            activeTrack?.pause()
            activeTrack?.flush()
        } catch (_: Exception) { }
    }

    @Synchronized
    fun speak(
        text: String,
        speed: Float,
        pitch: Float,
        whisper: Boolean,
        transformWhisper: ((FloatArray) -> FloatArray)?
    ) {
        stopRequested.set(false)
        check(PiperFrenchVoicePack.isInstalled(context)) { "Le pack vocal Piper français n'est pas installé." }
        val audio = ensureLoaded().generateWithConfig(
            text,
            GenerationConfig(sid = 0, speed = speed.coerceIn(0.82f, 1.18f), silenceScale = 0.18f)
        )
        if (stopRequested.get()) return
        require(audio.sampleRate in 8000..48000 && audio.samples.isNotEmpty()) { "Audio Piper invalide." }
        val rendered = if (whisper && transformWhisper != null) transformWhisper(audio.samples) else audio.samples
        val peak = rendered.maxOfOrNull { kotlin.math.abs(it) }?.coerceAtLeast(0.0001f) ?: 1f
        val gain = if (whisper) (0.82f / peak).coerceAtMost(1.8f) else (0.96f / peak).coerceAtMost(1.35f)
        val pcm = ShortArray(rendered.size) {
            (rendered[it] * gain * 32767f).coerceIn(-32767f, 32767f).toInt().toShort()
        }
        val bytes = pcm.size * 2
        val minBuffer = AudioTrack.getMinBufferSize(
            audio.sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        require(minBuffer > 0) { "Taille de tampon audio Piper invalide : $minBuffer" }
        val track = AudioTrack(
            AudioManager.STREAM_MUSIC,
            audio.sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(bytes, minBuffer, 4096),
            AudioTrack.MODE_STATIC
        )
        require(track.state == AudioTrack.STATE_INITIALIZED) { "AudioTrack Piper non initialisé." }
        activeTrack = track
        try {
            track.playbackRate = (audio.sampleRate * pitch.coerceIn(0.84f, 1.16f)).toInt()
            var offset = 0
            while (offset < pcm.size && !stopRequested.get()) {
                val written = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                if (written < 0) error("Écriture audio impossible : $written")
                if (written == 0) Thread.sleep(5L) else offset += written
            }
            if (!stopRequested.get() && offset == pcm.size) track.play()
            val deadline = android.os.SystemClock.elapsedRealtime() + maxOf(5000L, pcm.size * 1000L / audio.sampleRate + 4000L)
            while (!stopRequested.get() &&
                (track.playbackHeadPosition.toLong() and 0xffffffffL) < pcm.size.toLong() &&
                android.os.SystemClock.elapsedRealtime() < deadline
            ) Thread.sleep(12L)
            if (!stopRequested.get() && (track.playbackHeadPosition.toLong() and 0xffffffffL) < pcm.size.toLong()) {
                Log.w("ECHOS_PIPER", "Lecture Piper interrompue par expiration du délai.")
            }
        } finally {
            activeTrack = null
            try { track.pause(); track.flush() } catch (_: Exception) { }
            track.release()
        }
    }

    @Synchronized
    fun release() {
        try { tts?.release() } catch (e: Exception) { Log.w("ECHOS_PIPER", "Release Piper", e) }
        tts = null
    }
}
