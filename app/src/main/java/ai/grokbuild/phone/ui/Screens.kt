package ai.grokbuild.phone.ui

import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import ai.grokbuild.phone.net.MISSING_USAGE
import ai.grokbuild.phone.net.usageScrollText
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.grokbuild.phone.AppViewModel
import ai.grokbuild.phone.Screen
import ai.grokbuild.phone.UiState
import ai.grokbuild.phone.statusHeadline
import ai.grokbuild.phone.workPhase

@Composable
fun AppRoot(vm: AppViewModel, onAskNotifications: () -> Unit = {}) {
    BackHandler { vm.systemBack() }
    val s by vm.state.collectAsState()
    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime)),
    ) {
        StatusBar(s, onAutoSpeak = vm::toggleAutoSpeak)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val screen = s.screen) {
                Screen.Sessions -> SessionList(vm)
                Screen.NewSession -> NewSession(vm)
                Screen.Settings -> Settings(vm, onAskNotifications)
                Screen.Diagnostics -> Diagnostics(vm)
                Screen.Files -> Files(vm)
                is Screen.Chat -> Chat(vm, screen)
                is Screen.Preview -> Preview(vm, screen)
            }
        }
    }
}

@Composable
private fun StatusBar(s: UiState, onAutoSpeak: () -> Unit) {
    val online = s.connected
    val pct = s.contextPercent.coerceIn(0, 100)
    val nearCompact = pct >= (s.compactAt - 10).coerceAtLeast(0)
    val atCompact = pct >= s.compactAt
    val inChat = s.screen is Screen.Chat
    val barColor = when {
        !online -> Danger
        inChat && s.stopping -> Danger
        inChat && s.compacting -> Color(0xFFE0B04A)
        inChat && s.busy -> Accent
        inChat && atCompact -> Danger
        inChat && nearCompact -> Color(0xFFE0B04A)
        else -> Ok
    }
    val usedK = formatTokens(s.contextUsed)
    val winK = formatTokens(s.contextWindow)
    val compactHint = when {
        s.compacting -> " · compacting…"
        atCompact -> " · compact now"
        else -> " · auto-compact ${s.compactAt}%"
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF221C12))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(barColor),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = statusHeadline(
                    online,
                    s.host,
                    s.status,
                    s.busy,
                    workPhase(s.stopping, s.compacting, s.busy),
                ),
                color = TextPri,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val usage = s.subscriptionPercent
            if (usage != null) {
                Text(
                    "$usage%",
                    color = TextPri,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(end = 2.dp)
                        .semantics { contentDescription = "Subscription usage $usage percent" },
                )
            }
            IconButton(
                onClick = onAutoSpeak,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = if (s.autoSpeak) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                    contentDescription = if (s.autoSpeak) {
                        "Auto-read enabled"
                    } else {
                        "Auto-read disabled"
                    },
                    tint = if (s.autoSpeak) Accent else TextSec,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        if (inChat) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    "$pct%",
                    color = barColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (s.contextWindow > 0) "context $usedK / $winK$compactHint" else "context $usedK",
                        color = TextPri,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    UsageScroller(s.sessionTotal.ifBlank { MISSING_USAGE })
                }
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { (pct / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(8.dp)),
                color = barColor,
                trackColor = Color(0xFF3A3228),
            )
        }
    }
}

@Composable
internal fun UsageScroller(text: String, modifier: Modifier = Modifier) {
    val line = usageScrollText(text)
    if (line.isEmpty()) return
    Text(
        line,
        color = TextSec,
        fontSize = 11.sp,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
    )
}

private fun formatTokens(n: Long): String {
    if (n >= 1_000_000) return "${"%.1f".format(n / 1_000_000.0)}M"
    if (n >= 1000) return "${n / 1000}k"
    return n.toString()
}

@Composable
internal fun TopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = TextPri)
            }
        }
        Text(
            title,
            color = TextPri,
            fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

@Composable
internal fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPri,
    unfocusedTextColor = TextPri,
    focusedBorderColor = Accent,
    unfocusedBorderColor = AccentDim,
    focusedLabelColor = Accent,
    unfocusedLabelColor = TextSec,
    cursorColor = Accent,
)
