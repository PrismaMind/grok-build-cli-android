package ai.grokbuild.phone.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ai.grokbuild.phone.net.SpeakableText
import ai.grokbuild.phone.tts.TtsManager

@Composable
fun BubbleActionRow(text: String, tint: Color = TextSec) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CopyButton(text = text, tint = tint)
        SpeakButton(rawText = text, tint = tint)
    }
}

@Composable
fun SpeakButton(
    rawText: String,
    tint: Color = TextSec,
    enabled: Boolean = true,
    prepared: Boolean = false,
    armed: Boolean = false,
    onClickOverride: (() -> Unit)? = null,
) {
    val speakable = remember(rawText, prepared) {
        if (prepared) rawText.trim() else SpeakableText.toSpeakable(rawText)
    }
    val state by TtsManager.state.collectAsState()
    val isMePlaying = speakable.isNotBlank() && state.text == speakable && state.isPlaying
    val showPause = isMePlaying || armed
    IconButton(
        onClick = {
            if (!enabled) return@IconButton
            if (onClickOverride != null) {
                onClickOverride()
                return@IconButton
            }
            if (speakable.isBlank()) return@IconButton
            if (isMePlaying) {
                TtsManager.pause()
            } else {
                TtsManager.speak(speakable)
            }
        },
        enabled = enabled,
        modifier = Modifier
            .size(28.dp)
            .semantics { contentDescription = if (showPause) "Pause reading" else "Read aloud" },
    ) {
        if (showPause) {
            PauseIcon(tint = tint)
        } else {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = "Read aloud",
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun CopyButton(text: String, tint: Color) {
    val context = LocalContext.current
    IconButton(
        onClick = { copyPlainText(context, text, "grok chat", "Copied") },
        modifier = Modifier
            .size(28.dp)
            .semantics { contentDescription = "Copy" },
    ) {
        CopyIcon(tint = tint)
    }
}

@Composable
fun CopyBlockButton(text: String, tint: Color = Accent) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { copyPlainText(context, text, "grok block", "Block copied") }
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .semantics { contentDescription = "Copy block" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CopyIcon(tint)
        Text("Copy", color = tint, fontSize = 13.sp)
    }
}

private fun copyPlainText(context: Context, text: String, label: String, toast: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
}

@Composable
private fun PauseIcon(tint: Color) {
    Row(
        modifier = Modifier.size(18.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(14.dp).background(tint))
        Box(Modifier.width(4.dp).height(14.dp).background(tint))
    }
}

@Composable
private fun CopyIcon(tint: Color) {
    Box(modifier = Modifier.size(18.dp)) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(width = 10.dp, height = 12.dp)
                .border(1.5.dp, tint, RoundedCornerShape(1.dp)),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(width = 10.dp, height = 12.dp)
                .border(1.5.dp, tint, RoundedCornerShape(1.dp)),
        )
    }
}
