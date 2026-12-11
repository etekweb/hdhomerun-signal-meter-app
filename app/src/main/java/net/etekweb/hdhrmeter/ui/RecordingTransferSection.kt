package net.etekweb.hdhrmeter.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.etekweb.hdhrmeter.data.DvrTransfers
import net.etekweb.hdhrmeter.data.HdhrException
import net.etekweb.hdhrmeter.data.Recording
import net.etekweb.hdhrmeter.data.RecordingTransfer
import net.etekweb.hdhrmeter.data.TransferEta
import net.etekweb.hdhrmeter.data.TransferStatus
import net.etekweb.hdhrmeter.data.formatStorageAmount
import net.etekweb.hdhrmeter.data.transferReference

@Composable
internal fun RecordingTransferSection(address: String, recording: Recording, enabled: Boolean) {
    val reference = recording.transferReference()
    val client = remember(address, reference) { reference?.let { DvrTransfers(address, it) } }
    var transfer by remember(client) { mutableStateOf<RecordingTransfer?>(null) }
    var remainingSeconds by remember(client) { mutableStateOf<Long?>(null) }
    var submitting by remember(client) { mutableStateOf(false) }
    var statusUnavailable by remember(client) { mutableStateOf(false) }
    var submitError by remember(client) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(client, lifecycle, submitting) {
        if (client == null || submitting) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val eta = TransferEta()
            try {
                while (true) {
                    try {
                        val latest = client.status()
                        transfer = latest
                        remainingSeconds = eta.remainingSeconds(latest, SystemClock.elapsedRealtime())
                        statusUnavailable = false
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        eta.reset()
                        remainingSeconds = null
                        statusUnavailable = true
                    }
                    delay(if (transfer?.active == true) 1_500L else 5_000L)
                }
            } finally {
                remainingSeconds = null
            }
        }
    }

    Button(
        onClick = {
            if (client != null && !submitting) {
                submitting = true
                submitError = null
                scope.launch {
                    try {
                        transfer = client.copy()
                        statusUnavailable = false
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        submitError = (error as? HdhrException)?.message
                            ?: "Could not reach the transfer server to start the copy."
                    } finally {
                        submitting = false
                    }
                }
            }
        },
        enabled = enabled && client != null && !recording.stillRecording && !submitting &&
            transfer?.active != true && transfer?.status != TransferStatus.Completed,
        modifier = Modifier.tvFocusBorder(),
    ) {
        Text(if (transfer?.status == TransferStatus.Failed) "Retry copy to server" else "Copy to server")
    }

    val current = transfer
    when {
        submitting -> Text("Starting transfer…", color = Muted)
        current?.status == TransferStatus.Queued -> {
            Text("Transfer queued", color = Paper)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        current?.status == TransferStatus.Downloading -> {
            val total = current.totalBytes
            val downloaded = formatStorageAmount(current.bytesDownloaded)
            if (total == null) {
                Text("Copying to server · $downloaded", color = Paper)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                Text("Copying to server · $downloaded / ${formatStorageAmount(total)}", color = Paper)
                LinearProgressIndicator(
                    progress = { (current.bytesDownloaded.toDouble() / total).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                remainingSeconds?.let { seconds ->
                    Text(
                        "About ${formatShortDuration(seconds)} remaining",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        current?.status == TransferStatus.Completed ->
            Text("Copied to server", color = Paper, style = MaterialTheme.typography.bodyMedium)
        current?.status == TransferStatus.Failed ->
            Text("Copy failed. ${current.error.orEmpty()}".trimEnd(), color = Bad)
        recording.stillRecording ->
            Text("Copy is available after recording finishes.", color = Muted)
        client == null ->
            Text("The DVR did not provide identifiers for this recording.", color = Muted)
    }
    if (statusUnavailable) Text("Could not check transfer status. Retrying…", color = Bad)
    if (submitError != null && current?.active != true && current?.status != TransferStatus.Completed) {
        Text(submitError.orEmpty(), color = Bad)
    }
}
