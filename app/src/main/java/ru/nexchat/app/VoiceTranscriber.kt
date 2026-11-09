package ru.nexchat.app

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Fully on-device Russian speech transcription.
 * The compact INT8 Zipformer model is downloaded once and kept in private app storage.
 * Audio is decoded locally and is never sent to a transcription API.
 */
object VoiceTranscriber {
    private const val MODEL_DIR = "nexchat-small-zipformer-ru-2024-09-18"
    private const val MODEL_ARCHIVE =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-small-zipformer-ru-2024-09-18.tar.bz2"
    private const val TARGET_SAMPLE_RATE = 16000
    private const val MAX_AUDIO_BYTES = 30L * 1024L * 1024L

    // Keep the native recognizer alive between voice messages.
    private val recognizerMutex = Mutex()
    private val modelMutex = Mutex()
    @Volatile private var cachedRecognizer: OfflineRecognizer? = null
    @Volatile private var cachedRecognizerPath: String? = null

    suspend fun transcribe(
        context: Context,
        signedAudioUrl: String,
        onProgress: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        require(signedAudioUrl.startsWith("https://")) { "Небезопасная ссылка на аудио." }
        val model = modelMutex.withLock { ensureModel(context, onProgress) }
        report(onProgress, "Загружаю голосовое сообщение…")
        val audioFile = downloadAudio(signedAudioUrl)
        try {
            report(onProgress, "Подготавливаю аудио…")
            val samples = decodeToMono16k(audioFile)
            if (samples.isEmpty()) throw IllegalStateException("В голосовом сообщении не найден звук.")
            report(onProgress, "Распознаю русскую речь…")
            recognizerMutex.withLock {
                val recognizer = getOrCreateRecognizer(model)
                val stream = recognizer.createStream()
                try {
                    stream.acceptWaveform(samples, TARGET_SAMPLE_RATE)
                    recognizer.decode(stream)
                    val text = recognizer.getResult(stream).text.trim()
                    if (text.isBlank()) {
                        throw IllegalStateException("Не удалось разобрать речь. Попробуй запись с более чётким звуком.")
                    }
                    text
                } finally {
                    stream.release()
                }
            }
        } finally {
            audioFile.delete()
        }
    }

    private fun getOrCreateRecognizer(model: File): OfflineRecognizer {
        val modelPath = model.absolutePath
        cachedRecognizer?.let { if (cachedRecognizerPath == modelPath) return it }

        val modelConfig = OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = File(model, "encoder.int8.onnx").absolutePath,
                decoder = File(model, "decoder.onnx").absolutePath,
                joiner = File(model, "joiner.int8.onnx").absolutePath
            ),
            tokens = File(model, "tokens.txt").absolutePath,
            numThreads = min(4, Runtime.getRuntime().availableProcessors()).coerceAtLeast(1),
        )
        val recognizer = OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = modelConfig))
        cachedRecognizer = recognizer
        cachedRecognizerPath = modelPath
        return recognizer
    }

    private suspend fun report(callback: (String) -> Unit, message: String) {
        withContext(Dispatchers.Main) { callback(message) }
    }

    private suspend fun ensureModel(context: Context, onProgress: (String) -> Unit): File {
        val finalDir = File(context.filesDir, MODEL_DIR)
        val required = listOf("encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx", "tokens.txt")
        if (required.all { File(finalDir, it).length() > 100L }) return finalDir

        report(onProgress, "Первый запуск: загружаю русскую модель (~26 МБ)…")
        val archive = File(context.cacheDir, "nexchat-asr-model.tar.bz2")
        val staging = File(context.filesDir, "$MODEL_DIR.tmp")
        staging.deleteRecursively()
        staging.mkdirs()
        return try {
            val connection = (URL(MODEL_ARCHIVE).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30000
                readTimeout = 180000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "NEXCHAT-Android")
            }
            try {
                if (connection.responseCode !in 200..299) {
                    throw java.io.IOException("Не удалось скачать модель распознавания (" + connection.responseCode + ").")
                }
                connection.inputStream.use { input ->
                    FileOutputStream(archive).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 100L * 1024L * 1024L) {
                                throw java.io.IOException("Архив модели превышает допустимый размер.")
                            }
                            output.write(buffer, 0, count)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }

            report(onProgress, "Устанавливаю модель распознавания…")
            val allowed = required.toSet() + "LICENSE"
            BufferedInputStream(archive.inputStream()).use { buffered ->
                BZip2CompressorInputStream(buffered).use { bzip ->
                    TarArchiveInputStream(bzip).use { tar ->
                        while (true) {
                            val entry = tar.nextTarEntry ?: break
                            if (!entry.isFile) continue
                            val name = entry.name.substringAfterLast('/')
                            if (name !in allowed) continue
                            val target = File(staging, name)
                            FileOutputStream(target).use { output ->
                                tar.copyTo(output, 64 * 1024)
                            }
                        }
                    }
                }
            }
            if (!required.all { File(staging, it).length() > 100L }) {
                throw java.io.IOException("Архив модели неполный. Попробуй ещё раз.")
            }
            finalDir.deleteRecursively()
            if (!staging.renameTo(finalDir)) {
                staging.copyRecursively(finalDir, overwrite = true)
                staging.deleteRecursively()
            }
            report(onProgress, "Модель готова.")
            finalDir
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        } finally {
            archive.delete()
        }
    }

    private fun downloadAudio(signedUrl: String): File {
        val file = File.createTempFile("nexchat-voice-", ".audio")
        try {
            val connection = (URL(signedUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 120000
                instanceFollowRedirects = true
                requestMethod = "GET"
            }
            try {
                if (connection.responseCode !in 200..299) {
                    throw java.io.IOException("Не удалось загрузить голосовое сообщение (" + connection.responseCode + ").")
                }
                val length = connection.contentLengthLong
                if (length > MAX_AUDIO_BYTES) throw java.io.IOException("Голосовое сообщение слишком большое для расшифровки.")
                connection.inputStream.use { input ->
                    FileOutputStream(file).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_AUDIO_BYTES) throw java.io.IOException("Голосовое сообщение превышает 30 МБ.")
                            output.write(buffer, 0, count)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    private fun decodeToMono16k(file: File): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val pcm = ByteArrayOutputStream()
        var outputRate = 0
        var outputChannels = 0
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        try {
            extractor.setDataSource(file.absolutePath)
            var audioTrack = -1
            var audioFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrack = index
                    audioFormat = format
                    break
                }
            }
            if (audioTrack < 0 || audioFormat == null) throw java.io.IOException("Формат голосового сообщения не поддерживается.")
            extractor.selectTrack(audioTrack)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME)
                ?: throw java.io.IOException("Неизвестный аудиоформат.")
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            var idleLoops = 0
            while (!outputEnded) {
                if (!inputEnded) {
                    val inputIndex = codec.dequeueInputBuffer(10000)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)
                            ?: throw java.io.IOException("Не удалось прочитать аудиоданные.")
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                when (val outputIndex = codec.dequeueOutputBuffer(info, 10000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = codec.outputFormat
                        outputRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        outputChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING))
                            format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        idleLoops++
                        if (idleLoops > 1000) throw java.io.IOException("Не удалось декодировать аудио.")
                    }
                    else -> if (outputIndex >= 0) {
                        idleLoops = 0
                        val buffer = codec.getOutputBuffer(outputIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val chunk = ByteArray(info.size)
                            buffer.get(chunk)
                            pcm.write(chunk)
                        }
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
        if (outputRate <= 0 || outputChannels <= 0 || pcm.size() == 0) {
            throw java.io.IOException("Не удалось получить звук из голосового сообщения.")
        }

        val bytes = pcm.toByteArray()
        val bytesPerSample = if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
        val frameSize = bytesPerSample * outputChannels
        val frames = bytes.size / frameSize
        if (frames <= 0) throw java.io.IOException("Голосовое сообщение пустое.")
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val mono = FloatArray(frames)
        for (frame in 0 until frames) {
            var sum = 0f
            repeat(outputChannels) {
                sum += if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                    input.float.coerceIn(-1f, 1f)
                } else {
                    input.short / 32768f
                }
            }
            mono[frame] = (sum / outputChannels).coerceIn(-1f, 1f)
        }
        if (outputRate == TARGET_SAMPLE_RATE) return mono
        val outputFrames = (mono.size.toDouble() * TARGET_SAMPLE_RATE / outputRate).toInt().coerceAtLeast(1)
        val resampled = FloatArray(outputFrames)
        val ratio = outputRate.toDouble() / TARGET_SAMPLE_RATE
        for (index in resampled.indices) {
            val sourcePosition = index * ratio
            val left = floor(sourcePosition).toInt().coerceIn(0, mono.lastIndex)
            val right = min(left + 1, mono.lastIndex)
            val fraction = (sourcePosition - left).toFloat()
            resampled[index] = mono[left] * (1f - fraction) + mono[right] * fraction
        }
        return resampled
    }
}

/** Device-local cache: transcripts are not uploaded to the server. */
object VoiceTranscriptStore {
    private const val PREFS = "nexchat_voice_transcripts_v1"

    fun get(context: Context, messageId: String): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(messageId, null)

    fun save(context: Context, messageId: String, transcript: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(messageId, transcript).apply()
    }
}
