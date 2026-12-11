package net.etekweb.hdhrmeter.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlin.math.ceil

internal fun normalizeTransferAddress(input: String): String? {
    val trimmed = input.trim()
    val uri = runCatching { URI(if ("://" in trimmed) trimmed else "http://$trimmed") }.getOrNull()
        ?: return null
    val scheme = uri.scheme?.lowercase()
    if (scheme !in listOf("http", "https") || uri.host == null || uri.rawUserInfo != null ||
        uri.rawQuery != null || uri.rawFragment != null || uri.rawAuthority.endsWith(':') ||
        (uri.port != -1 && uri.port !in 1..65535)
    ) return null
    return "$scheme://${uri.rawAuthority}${uri.rawPath.orEmpty().trimEnd('/')}"
}

internal data class TransferServerLibrary(val addresses: List<String>, val activeAddress: String)

internal fun resolveTransferServers(storedAddresses: String?, storedActive: String): TransferServerLibrary {
    val active = normalizeTransferAddress(storedActive)
    // Older installs stored just the active address.
    val addresses = (storedAddresses ?: active.orEmpty()).lineSequence()
        .mapNotNull(::normalizeTransferAddress)
        .distinct()
        .toList()
    return TransferServerLibrary(addresses, active?.takeIf { it in addresses }.orEmpty())
}

internal enum class TransferStatus {
    Queued, Downloading, Completed, Failed,
}

internal data class RecordingTransfer(
    val status: TransferStatus,
    val bytesDownloaded: Long,
    val totalBytes: Long?,
    val error: String?,
) {
    val active: Boolean get() = status == TransferStatus.Queued || status == TransferStatus.Downloading
}

/** Estimates time remaining from the byte counts seen during the latest polling window. */
internal class TransferEta {
    private data class Sample(val elapsedMs: Long, val bytes: Long)

    private val samples = ArrayDeque<Sample>()

    fun reset() {
        samples.clear()
    }

    fun remainingSeconds(transfer: RecordingTransfer?, elapsedMs: Long): Long? {
        if (transfer?.status != TransferStatus.Downloading) {
            reset()
            return null
        }

        val bytes = transfer.bytesDownloaded
        val previous = samples.lastOrNull()
        if (previous != null && (bytes < previous.bytes || elapsedMs <= previous.elapsedMs)) reset()
        // Average over recent polls so a single burst or a stalled response does not set the rate.
        while (samples.firstOrNull()?.let { elapsedMs - it.elapsedMs > 10_000L } == true) {
            samples.removeFirst()
        }
        val first = samples.firstOrNull()
        samples.addLast(Sample(elapsedMs, bytes))

        val total = transfer.totalBytes ?: return null
        if (first == null || bytes <= first.bytes || bytes >= total) return null
        val elapsedSeconds = (elapsedMs - first.elapsedMs) / 1_000.0
        return ceil((total - bytes).toDouble() * elapsedSeconds / (bytes - first.bytes))
            .toLong().coerceAtLeast(1L)
    }
}

internal data class RecordingReference(
    val programId: String?,
    val seriesId: String?,
    val recordStartTime: Long,
)

internal fun Recording.transferReference(): RecordingReference? {
    if (programId.isNullOrBlank() && seriesId.isNullOrBlank()) return null
    val start = (recordStartEpochMs ?: startEpochMs)?.div(1_000L)?.takeIf { it > 0 } ?: return null
    return RecordingReference(programId, seriesId, start)
}

internal class DvrTransfers(address: String, private val recording: RecordingReference) {
    private val endpoint = "$address/transfers"
    private val query = buildList {
        add("recordStartTime=${recording.recordStartTime}")
        recording.programId?.let { add("programId=" + URLEncoder.encode(it, "UTF-8")) }
        recording.seriesId?.let { add("seriesId=" + URLEncoder.encode(it, "UTF-8")) }
    }.joinToString("&")

    suspend fun status(): RecordingTransfer? = request("$endpoint?$query")

    suspend fun copy(): RecordingTransfer {
        val body = JSONObject()
            .put("programId", recording.programId)
            .put("seriesId", recording.seriesId)
            .put("recordStartTime", recording.recordStartTime)
        return checkNotNull(request(endpoint, body))
    }

    private suspend fun request(url: String, body: JSONObject? = null): RecordingTransfer? =
        withContext(Dispatchers.IO) {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 5_000
                instanceFollowRedirects = false
            }
            try {
                if (body != null) {
                    val bytes = body.toString().toByteArray()
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                }
                val code = connection.responseCode
                if (code == 404 && body == null) return@withContext null
                if (code !in 200..299) {
                    val detail = connection.errorStream?.bufferedReader()?.use { input ->
                        runCatching { JSONObject(input.readText()).optString("error") }.getOrNull()
                    }
                    throw HdhrException(detail?.takeIf { it.isNotBlank() }
                        ?: "Transfer server returned HTTP $code.")
                }
                val result = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                val status = when (result.getString("status")) {
                    "queued" -> TransferStatus.Queued
                    "downloading" -> TransferStatus.Downloading
                    "completed" -> TransferStatus.Completed
                    "failed" -> TransferStatus.Failed
                    else -> throw HdhrException("The transfer server returned an unknown status.")
                }
                RecordingTransfer(
                    status = status,
                    bytesDownloaded = result.optLong("bytesDownloaded").coerceAtLeast(0),
                    totalBytes = result.optLong("totalBytes").takeIf { it > 0 },
                    error = result.optString("error").takeUnless { result.isNull("error") || it.isBlank() },
                )
            } finally {
                connection.disconnect()
            }
        }
}
