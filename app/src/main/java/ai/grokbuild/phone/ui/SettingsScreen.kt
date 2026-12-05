package ai.grokbuild.phone.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.grokbuild.phone.AppViewModel
import ai.grokbuild.phone.BuildConfig
import ai.grokbuild.phone.net.SPEECH_ENGINE_ANDROID
import ai.grokbuild.phone.net.SPEECH_ENGINE_GROK
import ai.grokbuild.phone.net.SPEECH_SPEEDS
import ai.grokbuild.phone.net.speechSpeedId
import ai.grokbuild.phone.net.speechSpeedLabel
import ai.grokbuild.phone.tts.TtsManager

@Composable
internal fun Settings(vm: AppViewModel, onAskNotifications: () -> Unit = {}) {
    val s by vm.state.collectAsState()
    var host by remember { mutableStateOf(s.host) }
    var port by remember { mutableStateOf(s.port) }
    var token by remember { mutableStateOf(s.token) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        TopBar("Connection", onBack = { vm.openSessions() })
        Text("Tailscale IP of this PC. Works over 5G.", color = TextSec, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(host, { host = it }, label = { Text("Host") }, modifier = Modifier.fillMaxWidth(), colors = fieldColors(), singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(port, { port = it }, label = { Text("Port") }, modifier = Modifier.fillMaxWidth(), colors = fieldColors(), singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(token, { token = it }, label = { Text("Token") }, modifier = Modifier.fillMaxWidth(), colors = fieldColors(), singleLine = true)
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { vm.saveSettings(host, port, token) },
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
        ) { Text("Save & connect") }
        Spacer(Modifier.height(16.dp))
        Text("Speech", color = TextPri, fontSize = 16.sp)
        Text(
            "Grok synthesizes speech on the PC with the selected voice and streams audio to the phone. Speed applies to Grok; Android uses the phone's system rate. Falls back to Android if the PC is unreachable.",
            color = TextSec,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))
        val grok = s.speechEngine == SPEECH_ENGINE_GROK
        val phoneVoices by TtsManager.androidVoices.collectAsState()
        SpeechMenu(
            label = "Engine",
            shown = if (grok) "Grok" else "Android",
            items = listOf(SPEECH_ENGINE_ANDROID to "Android", SPEECH_ENGINE_GROK to "Grok"),
            current = s.speechEngine,
            onPick = vm::setSpeechEngine,
        )
        SpeechMenu(
            label = "Speed",
            shown = speechSpeedLabel(s.speechSpeed),
            items = SPEECH_SPEEDS.map { speechSpeedId(it) to speechSpeedLabel(it) },
            current = speechSpeedId(s.speechSpeed),
            onPick = vm::setSpeechSpeed,
        )
        val voiceItems = if (grok) {
            if (s.grokVoices.isEmpty()) listOf(s.grokVoice to s.grokVoice)
            else s.grokVoices.map { it.id to it.name }
        } else {
            listOf("" to "Default") + phoneVoices.map { it.id to it.name }
        }
        val voiceShown = if (grok) {
            s.grokVoices.firstOrNull { it.id == s.grokVoice }?.name ?: s.grokVoice
        } else {
            when {
                s.androidVoice.isBlank() -> "Default"
                else -> phoneVoices.firstOrNull { it.id == s.androidVoice }?.name ?: s.androidVoice
            }
        }
        SpeechMenu(
            label = "Voice",
            shown = voiceShown,
            items = voiceItems,
            current = if (grok) s.grokVoice else s.androidVoice,
            onPick = vm::setSpeechVoice,
            onOpen = {
                if (grok) vm.refreshGrokVoices() else TtsManager.refreshAndroidVoices()
            },
        )
        if (grok && s.grokVoicesLoading) {
            Text("Loading voices…", color = TextSec, fontSize = 13.sp)
        } else if (grok && s.grokVoicesFailed) {
            Text("Failed to load voices.", color = TextSec, fontSize = 13.sp)
        }
        Spacer(Modifier.height(16.dp))
        Text("Notifications", color = TextPri, fontSize = 16.sp)
        Text(
            "Shows a notification when a session finishes a task while you're not in its chat. Additional finished sessions append to it until dismissed.",
            color = TextSec,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))
        if (s.notificationsGranted) {
            Text("Notifications are enabled.", color = TextSec, fontSize = 13.sp)
        } else {
            Button(
                onClick = onAskNotifications,
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
            ) { Text("Enable notifications") }
        }
        Spacer(Modifier.height(16.dp))
        Text("Update", color = TextPri, fontSize = 16.sp)
        Text(
            "Installed ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            color = TextSec,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))
        if (s.updateFraction >= 0f) {
            val pct = (s.updateFraction * 100f).toInt().coerceIn(0, 100)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    s.updateNotice,
                    color = if (s.updateFailed) Danger else TextPri,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                Text("$pct%", color = TextSec, fontSize = 13.sp)
            }
            if (s.updateDetail.isNotBlank()) {
                Text(s.updateDetail, color = TextSec, fontSize = 12.sp)
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { s.updateFraction.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(8.dp)),
                color = if (s.updateFailed) Danger else Accent,
                trackColor = Color(0xFF3A3228),
            )
            Spacer(Modifier.height(8.dp))
        } else if (s.updateNotice.isNotBlank()) {
            Text(s.updateNotice, color = if (s.updateNewer) Ok else TextSec, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { vm.checkUpdate() },
                enabled = !s.updateBusy,
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
            ) { Text("Check") }
            if (s.updateNewer) {
                Button(
                    onClick = { vm.installUpdate() },
                    enabled = !s.updateBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
                ) { Text("Update") }
            }
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { vm.openDiagnostics() }) { Text("Diagnostics", color = Accent) }
    }
}

@Composable
private fun SpeechMenu(
    label: String,
    shown: String,
    items: List<Pair<String, String>>,
    current: String,
    onPick: (String) -> Unit,
    onOpen: () -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = {
            onOpen()
            open = true
        }) {
            Text("$label $shown", color = TextPri, fontSize = 14.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((id, title) in items) {
                DropdownMenuItem(
                    text = { Text(title) },
                    onClick = {
                        open = false
                        if (id != current) onPick(id)
                    },
                )
            }
        }
    }
}

@Composable
internal fun Diagnostics(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    val clipboard = LocalClipboardManager.current
    val wsState = if (s.connected) "WebSocket Online" else "WebSocket Offline"
    val header = "Version ${BuildConfig.VERSION_NAME}\nHost ${s.host}\n$wsState"
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        TopBar("Diagnostics", onBack = { vm.openSettings() })
        Text(header, color = TextPri, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { clipboard.setText(AnnotatedString((listOf(header) + s.diagLines).joinToString("\n"))) },
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
        ) { Text("Copy") }
        Spacer(Modifier.height(8.dp))
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (s.diagLines.isEmpty()) {
                Text("No entries", color = TextSec, fontSize = 12.sp)
            } else {
                Text(
                    s.diagLines.joinToString("\n"),
                    color = TextSec,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

