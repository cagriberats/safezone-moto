package com.example.myapplication.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.myapplication.R
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.ride.MarkEvent
import com.example.myapplication.data.ride.RideMark
import com.example.myapplication.data.voice.VoiceStatus
import com.example.myapplication.ui.theme.SzAmber
import com.example.myapplication.ui.theme.SzGreen
import com.example.myapplication.ui.theme.SzRed
import com.example.myapplication.ui.theme.SzTextSecondary
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val BANNER_MS = 3_000L

/** "Bildir" algılanınca hangi ekranda olunursa olsun birkaç saniye üstte görünür. */
@Composable
fun MarkBanner(event: MarkEvent?, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf<MarkEvent?>(null) }
    LaunchedEffect(event) {
        shown = event
        delay(BANNER_MS)
        shown = null
    }
    val current = shown ?: return
    val placed = current is MarkEvent.Placed
    Surface(
        modifier = modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
        color = if (placed) SzGreen else SzRed,
        contentColor = if (placed) Color.Black else Color.White,
        shape = MaterialTheme.shapes.medium,
    ) {
        Text(
            text = when (current) {
                is MarkEvent.Placed -> stringResource(R.string.mark_placed, current.count)
                is MarkEvent.NoLocation -> stringResource(R.string.mark_no_location)
                is MarkEvent.OutsideRegion -> stringResource(R.string.mark_outside_region)
            },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(16.dp),
        )
    }
}

/** Sürüş bitince her işaret için sorulur. Sadece iki cevap var; "Sonra" yalnızca kayıt başarısızsa çıkar. */
@Composable
fun MarkQuestionDialog(
    mark: RideMark,
    remaining: Int,
    sending: Boolean,
    error: String?,
    onAnswer: (HazardType) -> Unit,
    onPostpone: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.mark_question_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val time = remember(mark.atMillis) {
                    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(mark.atMillis))
                }
                Text(stringResource(R.string.mark_question_text, time, remaining))
                error?.let { Text(stringResource(R.string.mark_save_failed, it), color = SzRed) }
                AnswerButton(HazardType.POTHOLE, SzRed, Color.White, !sending, onAnswer)
                AnswerButton(HazardType.OTHER, SzAmber, Color.Black, !sending, onAnswer)
            }
        },
        confirmButton = {
            if (error != null) TextButton(onClick = onPostpone) { Text(stringResource(R.string.mark_later)) }
        },
    )
}

@Composable
private fun AnswerButton(type: HazardType, color: Color, content: Color, enabled: Boolean, onAnswer: (HazardType) -> Unit) {
    Button(
        onClick = { onAnswer(type) },
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = content),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
        Text(type.label(), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun VoiceStatus.label(): String = stringResource(
    when (this) {
        VoiceStatus.OFF -> R.string.voice_off
        VoiceStatus.STARTING -> R.string.voice_starting
        VoiceStatus.LISTENING -> R.string.voice_listening
        VoiceStatus.NO_PERMISSION -> R.string.status_no_permission
        VoiceStatus.UNAVAILABLE -> R.string.voice_unavailable
        VoiceStatus.NO_TURKISH -> R.string.voice_no_turkish
        VoiceStatus.NETWORK_ERROR -> R.string.voice_network_error
    }
)

fun VoiceStatus.color(): Color = when (this) {
    VoiceStatus.OFF -> SzTextSecondary
    VoiceStatus.STARTING, VoiceStatus.NETWORK_ERROR -> SzAmber
    VoiceStatus.LISTENING -> SzGreen
    VoiceStatus.NO_PERMISSION, VoiceStatus.UNAVAILABLE, VoiceStatus.NO_TURKISH -> SzRed
}
