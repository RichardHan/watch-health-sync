package dev.watchhealth.sync

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.runBlocking

/**
 * The phone's built-in model (Gemini Nano through Android AICore and ML Kit's Prompt API).
 * Nothing leaves the phone and there is no key or cost, but only some phones have it, answers
 * are shorter, and Android may only let it run while the app is on screen.
 */
object OnDeviceModel {
    const val AVAILABLE = 0
    const val DOWNLOADABLE = 1
    const val DOWNLOADING = 2
    const val UNAVAILABLE = 3

    /** Receives download progress; total is 0 when unknown. Called on a background thread. */
    fun interface Progress {
        fun bytes(done: Long, total: Long)
    }

    /** Whether this phone can run the model now, can download it, or not at all. Blocks briefly. */
    @JvmStatic
    fun status(): Int = runBlocking {
        try {
            when (Generation.getClient().checkStatus()) {
                FeatureStatus.AVAILABLE -> AVAILABLE
                FeatureStatus.DOWNLOADABLE -> DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> DOWNLOADING
                else -> UNAVAILABLE
            }
        } catch (e: Exception) {
            UNAVAILABLE
        }
    }

    /** Downloads the model, reporting progress; throws with the reason when it fails. Blocks. */
    @JvmStatic
    fun download(progress: Progress): Unit = runBlocking {
        var failure: Throwable? = null
        var total = 0L
        Generation.getClient().download().collect { status ->
            when (status) {
                is DownloadStatus.DownloadStarted -> {
                    total = status.bytesToDownload
                    progress.bytes(0, total)
                }
                is DownloadStatus.DownloadProgress -> progress.bytes(status.totalBytesDownloaded, total)
                is DownloadStatus.DownloadFailed -> failure = status.e
                else -> {}
            }
        }
        val problem = failure
        if (problem != null) throw problem
    }

    /** One answer for the instructions and the prompt. Throws UserMessage when the model is not ready. */
    @JvmStatic
    fun generate(system: String, prompt: String): String = runBlocking {
        val client = Generation.getClient()
        if (client.checkStatus() != FeatureStatus.AVAILABLE) throw UserMessage(R.string.device_not_ready)
        val request = generateContentRequest(SystemInstruction(system), TextPart(prompt)) {
            temperature = 0.3f
            maxOutputTokens = 1024
        }
        val text = client.generateContent(request).candidates.firstOrNull()?.text?.trim().orEmpty()
        if (text.isEmpty()) throw UserMessage(R.string.ai_empty_answer)
        text
    }
}
