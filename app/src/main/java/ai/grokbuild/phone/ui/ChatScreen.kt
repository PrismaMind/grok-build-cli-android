package ai.grokbuild.phone.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import ai.grokbuild.phone.net.ASK_SWITCH_LABEL
import ai.grokbuild.phone.net.LEADER_WINDOW_TEXT
import ai.grokbuild.phone.net.OTHER_WINDOW_TEXT
import ai.grokbuild.phone.net.PermissionOption
import ai.grokbuild.phone.net.optionDeniesDeletion
import ai.grokbuild.phone.net.HeaderControl
import ai.grokbuild.phone.net.headerControls
import ai.grokbuild.phone.net.windowLabel
import ai.grokbuild.phone.net.WaitingText
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.grokbuild.phone.AppViewModel
import ai.grokbuild.phone.Screen
import ai.grokbuild.phone.UiState
import ai.grokbuild.phone.net.ChatItem
import ai.grokbuild.phone.net.ChatRow
import ai.grokbuild.phone.net.foldChat
import ai.grokbuild.phone.net.summaryIdentity
import ai.grokbuild.phone.net.summaryLabel
import ai.grokbuild.phone.net.toolStatusActive
import ai.grokbuild.phone.net.userIdentity
import ai.grokbuild.phone.net.chatIsAtEnd
import ai.grokbuild.phone.net.chatScrollTarget
import ai.grokbuild.phone.net.chatTailMark
import ai.grokbuild.phone.net.nextChatStick
import ai.grokbuild.phone.net.formatBubbleStamp
import ai.grokbuild.phone.net.formatLocalStamp
import ai.grokbuild.phone.net.rewindGesture
import ai.grokbuild.phone.net.planCardVisible

@Composable
private fun PlanCard(state: String, lines: List<String>, sessionId: String, showBody: Boolean = true) {
    var open by remember(sessionId) { mutableStateOf(false) }
    Column(
        Modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Surface)
            .padding(horizontal = 10.dp, vertical = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Plan",
                color = Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (open && showBody) "Hide" else "Show",
                color = Accent,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { open = !open }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        if (open && showBody) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 168.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (state.isNotBlank()) {
                    Text(state, color = TextSec, fontSize = 12.sp)
                }
                lines.forEach { line ->
                    Text("• $line", color = TextPri, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun PermissionChoices(
    vm: AppViewModel,
    title: String,
    options: List<PermissionOption>,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Surface)
            .padding(8.dp),
    ) {
        Text(title.ifBlank { "Permission" }, color = TextPri, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        options.forEach { option ->
            TextButton(onClick = { vm.choosePermission(option.optionId) }) {
                Text(
                    option.name,
                    color = if (optionDeniesDeletion(option)) Danger else Accent,
                )
            }
        }
    }
}

@Composable
private fun PlanApproval(vm: AppViewModel) {
    var note by remember { mutableStateOf("") }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { vm.approvePlan() }) {
                Text("Approve", color = Accent)
            }
            TextButton(onClick = { vm.rejectPlan() }) {
                Text("Discard", color = Danger)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Note on the plan", color = TextSec) },
                colors = fieldColors(),
                maxLines = 2,
            )
            TextButton(
                onClick = { vm.returnPlan(note) },
                enabled = note.isNotBlank(),
            ) {
                Text("Revise", color = Accent)
            }
        }
    }
}

@Composable
private fun HeaderConfigRow(vm: AppViewModel, s: UiState) {
    val controls = headerControls(s.modelOffers, s.currentModel)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (control in controls) {
                val current = when (control.id) {
                    "reasoning_effort" -> s.currentEffort
                    "context_window" -> if (s.contextWindow > 0) s.contextWindow.toString() else ""
                    else -> s.currentModel
                }
                HeaderChoice(control, current) { choice -> vm.setSessionConfig(control.id, choice) }
            }
        }
        Text(
            ASK_SWITCH_LABEL,
            color = TextSec,
            fontSize = 13.sp,
            maxLines = 1,
            softWrap = false,
        )
        Switch(
            checked = s.askWriteShell,
            onCheckedChange = vm::setAskWriteShell,
        )
    }
    if (s.configNotice.isNotBlank()) {
        Text(
            s.configNotice,
            color = Danger,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun HeaderChoice(control: HeaderControl, current: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = when (control.id) {
        "reasoning_effort" -> "Effort"
        "context_window" -> "Window"
        else -> "Model"
    }
    val shown = if (control.id == "context_window") windowLabel(current) else current
    Box {
        TextButton(onClick = { open = true }) {
            Text(
                if (shown.isBlank()) "$label —" else "$label $shown",
                color = TextPri,
                fontSize = 13.sp,
                maxLines = 1,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (control.choices.isEmpty()) {
                DropdownMenuItem(
                    text = { Text("none") },
                    onClick = { open = false },
                    enabled = false,
                )
            }
            for (choice in control.choices) {
                val item = if (control.id == "context_window") windowLabel(choice) else choice
                DropdownMenuItem(
                    text = { Text(item) },
                    onClick = {
                        open = false
                        if (choice != current) onPick(choice)
                    },
                )
            }
        }
    }
}

@Composable
internal fun Chat(vm: AppViewModel, screen: Screen.Chat) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = remember(screen.sessionId) { LazyListState() }
    var stick by remember(screen.sessionId) { mutableStateOf(true) }
    val scrollingByUs = remember(screen.sessionId) { mutableStateOf(false) }
    val folded = foldChat(s.chat)
    val openRows = remember(screen.sessionId) { mutableStateMapOf<String, Boolean>() }
    var pinOpen by remember(screen.sessionId, folded.pin?.text) { mutableStateOf(false) }
    val statusRow = s.busy || s.compacting || s.stopping
    val scrollTarget = chatScrollTarget(folded.rows.size, statusRow)
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            val atEnd = chatIsAtEnd(
                totalItems = info.totalItemsCount,
                lastVisibleIndex = last?.index,
                lastVisibleBottom = if (last == null) 0 else last.offset + last.size,
                viewportEnd = info.viewportEndOffset,
            )
            Triple(atEnd, listState.isScrollInProgress, scrollingByUs.value)
        }.collect { (atEnd, scrolling, byUs) ->
            stick = nextChatStick(atEnd, scrolling, byUs, stick)
        }
    }
    LaunchedEffect(scrollTarget, chatTailMark(s.chat.lastOrNull())) {
        if (!stick || scrollTarget < 0) return@LaunchedEffect
        scrollingByUs.value = true
        try {
            listState.animateScrollToItem(scrollTarget)
        } finally {
            scrollingByUs.value = false
        }
    }
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Column(Modifier.fillMaxSize()) {
        TopBar(screen.title, onBack = { vm.openSessions() }) {
            IconButton(onClick = { vm.openFiles(screen.cwd) }) {
                Icon(Icons.Filled.Folder, contentDescription = "Project files", tint = Accent)
            }
            IconButton(onClick = { vm.cancel() }) {
                Icon(Icons.Filled.Close, contentDescription = "Stop", tint = Danger)
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth()) {
        if (!imeOpen) {
        Text(
            screen.cwd,
            color = TextSec,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        HeaderConfigRow(vm, s)
        }
        if (planCardVisible(s.planLines, s.planState, s.planAwaiting)) {
            PlanCard(s.planState, s.planLines, screen.sessionId, showBody = !imeOpen)
        }
        if (s.rewindNotice.isNotBlank()) {
            Text(
                s.rewindNotice,
                color = Danger,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        folded.pin?.let { pin ->
            PinnedTurn(
                pin,
                expanded = pinOpen && !imeOpen,
                onToggle = { pinOpen = !pinOpen },
                rewindAvailable = s.rewindAvailable,
                onRewind = { vm.rewindSession(screen.sessionId, screen.cwd) },
            )
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(
                folded.rows,
                key = { _, row ->
                    when (row) {
                        is ChatRow.Summary -> summaryIdentity(row)
                        is ChatRow.Item -> "${row.item::class.simpleName}:${row.index}"
                    }
                },
            ) { _, row ->
                when (row) {
                    is ChatRow.Summary -> StepSummary(
                        row,
                        open = openRows[summaryIdentity(row)] == true,
                        onToggle = {
                            val key = summaryIdentity(row)
                            openRows[key] = openRows[key] != true
                        },
                        projectRoot = screen.cwd,
                        onOpenFile = vm::openChatFile,
                        onOpenUrl = { context.openWebPage(it) },
                    )
                    is ChatRow.Item -> {
                        val item = row.item
                        if (item is ChatItem.User) {
                            val key = userIdentity(row)
                            ListedUser(
                                item,
                                followUp = !item.startsTurn,
                                expanded = openRows[key] == true,
                                onToggle = { openRows[key] = openRows[key] != true },
                                rewindAvailable = s.rewindAvailable,
                                onRewind = { vm.rewindSession(screen.sessionId, screen.cwd) },
                            )
                        } else {
                            ChatBubble(
                                item,
                                rewindAvailable = s.rewindAvailable,
                                onRewind = { vm.rewindSession(screen.sessionId, screen.cwd) },
                                projectRoot = screen.cwd,
                                onOpenFile = vm::openChatFile,
                                onOpenUrl = { context.openWebPage(it) },
                            )
                        }
                    }
                }
            }
            if (s.busy || s.compacting || s.stopping) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            Modifier.size(16.dp),
                            color = if (s.compacting) Color(0xFFE0B04A) else Accent,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                s.stopping -> "Stopping… if Grok doesn't stop, bridge will terminate it shortly"
                                s.compacting -> "Compacting context… message will wait until done"
                                else -> "Grok is working… Stop at top right"
                            },
                            color = TextSec,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
        if (!stick && scrollTarget >= 0) {
            TextButton(
                onClick = {
                    stick = true
                    scope.launch {
                        scrollingByUs.value = true
                        try {
                            listState.animateScrollToItem(scrollTarget)
                        } finally {
                            scrollingByUs.value = false
                        }
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp),
            ) {
                Text("To bottom", color = Accent, fontWeight = FontWeight.Medium)
            }
        }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = if (imeOpen) 112.dp else 240.dp)
                .verticalScroll(rememberScrollState()),
        ) {
        if (s.waiting.isNotEmpty()) {
            WaitingQueue(vm, s.waiting)
        }
        val permit = s.permission
        if (s.askWriteShell && permit != null) {
            PermissionChoices(vm, permit.title, permit.options)
        }
        if (s.planAwaiting) {
            PlanApproval(vm)
        }
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            s.commands.forEach { cmd ->
                Text(
                    cmd.name,
                    color = Accent,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Card)
                        .clickable { vm.sendSlash(cmd.name) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
        val bar = s.unfinished
        if (bar != null && bar.show) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Card)
                    .padding(10.dp),
            ) {
                Text(
                    if (bar.updatedAt.isBlank()) "Unfinished turn" else "Unfinished turn · ${formatLocalStamp(bar.updatedAt)}",
                    color = TextPri,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (bar.notice.isNotBlank()) {
                    Text(bar.notice, color = Danger, fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (bar.readDefault) {
                        Button(
                            onClick = vm::readUnfinished,
                            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
                        ) { Text("Read only") }
                        TextButton(
                            onClick = vm::continueUnfinished,
                            enabled = !bar.otherWindow,
                        ) { Text("Continue") }
                    } else {
                        Button(
                            onClick = vm::continueUnfinished,
                            enabled = !bar.otherWindow,
                            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
                        ) { Text("Continue") }
                        TextButton(onClick = vm::readUnfinished) { Text("Read only") }
                    }
                }
            }
        }
        }
        }
        if (s.leaderShared) {
            Text(
                LEADER_WINDOW_TEXT,
                color = Accent,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
            )
        } else if (s.onDesktop) {
            Text(
                OTHER_WINDOW_TEXT,
                color = Accent,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }
        if (s.desktopAsk.isNotBlank()) {
            AlertDialog(
                onDismissRequest = vm::dismissDesktopAsk,
                title = { Text("Open on PC") },
                text = {
                    Text(
                        "Cannot send a message to this session. Start a new session with the same message, or cancel?",
                    )
                },
                confirmButton = {
                    TextButton(onClick = vm::acceptDesktopNewSession) {
                        Text("New session", color = Accent)
                    }
                },
                dismissButton = {
                    TextButton(onClick = vm::dismissDesktopAsk) {
                        Text("Cancel")
                    }
                },
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                value = s.draft,
                onValueChange = vm::setDraft,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Write a prompt or /command", color = TextSec) },
                colors = fieldColors(),
                minLines = 2,
                maxLines = 6,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(onSend = { vm.send() }),
            )
            if (s.busy && s.draft.isNotBlank()) {
                Spacer(Modifier.width(4.dp))
                TextButton(
                    onClick = { vm.sendNow() },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text("Now", color = Danger, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = { vm.send() },
                enabled = s.draft.isNotBlank(),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Accent, contentColor = Bg),
            ) {
                Icon(Icons.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
private fun WaitingQueue(vm: AppViewModel, items: List<WaitingText>) {
    var editingId by remember { mutableStateOf<String?>(null) }
    var editingText by remember { mutableStateOf("") }
    LaunchedEffect(items, editingId) {
        if (editingId != null && items.none { it.id == editingId }) editingId = null
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Card)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            "Queued to send",
            color = TextPri,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        items.forEach { item ->
            if (editingId == item.id) {
                OutlinedTextField(
                    value = editingText,
                    onValueChange = { editingText = it },
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors(),
                    maxLines = 2,
                )
                TextButton(
                    onClick = {
                        if (vm.editWaiting(item.id, editingText)) editingId = null
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) { Text("Save", fontSize = 12.sp) }
            } else {
                Text(
                    item.text,
                    color = TextPri,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row {
                    TextButton(
                        onClick = {
                            editingId = item.id
                            editingText = item.text
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) { Text("Edit", fontSize = 12.sp) }
                    TextButton(
                        onClick = { vm.sendWaitingNow(item.id) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) { Text("Now", color = Danger, fontSize = 12.sp) }
                    TextButton(
                        onClick = { vm.discardWaiting(item.id) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) { Text("Discard", color = Danger, fontSize = 12.sp) }
                }
            }
        }
    }
}

@Composable
private fun PinnedTurn(
    item: ChatItem.User,
    expanded: Boolean,
    onToggle: () -> Unit,
    rewindAvailable: Boolean,
    onRewind: () -> Unit,
) {
    var ask by remember { mutableStateOf(false) }
    val gesture = rewindGesture(if (rewindAvailable) null else -32601)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Surface)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Current turn", color = AccentDim, fontSize = 11.sp)
            if (!expanded) {
                Text(
                    item.text,
                    color = TextPri,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 13.sp,
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text(if (expanded) "▾" else "▸", color = Accent, fontSize = 12.sp)
        }
        if (expanded) {
            SelectionContainer {
                Text(
                    item.text,
                    color = TextPri,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .heightIn(max = 140.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 4.dp),
                )
            }
            if (gesture.show) {
                TextButton(
                    onClick = { ask = true },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                ) { Text(gesture.label, color = TextSec, fontSize = 12.sp) }
            }
        }
    }
    RewindConfirm(ask, rewindAvailable, onDismiss = { ask = false }, onRewind = onRewind)
}

@Composable
private fun ListedUser(
    item: ChatItem.User,
    followUp: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    rewindAvailable: Boolean,
    onRewind: () -> Unit,
) {
    var ask by remember { mutableStateOf(false) }
    val gesture = rewindGesture(if (rewindAvailable) null else -32601)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Column(
            Modifier
                .widthIn(max = 640.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(UserBg)
                .then(if (expanded) Modifier else Modifier.clickable(onClick = onToggle))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(if (expanded) Modifier.clickable(onClick = onToggle) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (followUp) "Follow-up" else "Prompt",
                    color = AccentDim,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(if (expanded) "▾" else "▸", color = Accent, fontSize = 12.sp)
            }
            if (expanded) {
                SelectionContainer {
                    Text(item.text, color = TextPri, fontSize = 14.sp)
                }
            } else {
                Text(
                    item.text,
                    color = TextPri,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BubbleStamp(item.at, Alignment.End)
        }
        if (gesture.show) {
            TextButton(
                onClick = { ask = true },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) { Text(gesture.label, color = TextSec, fontSize = 12.sp) }
        }
    }
    RewindConfirm(ask, rewindAvailable, onDismiss = { ask = false }, onRewind = onRewind)
}

@Composable
private fun StepSummary(
    row: ChatRow.Summary,
    open: Boolean,
    onToggle: () -> Unit,
    projectRoot: String,
    onOpenFile: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val live = row.steps.any { it is ChatItem.Tool && toolStatusActive(it.status) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(if (live) ToolBg else Surface)
                .clickable(onClick = onToggle)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (open) "▾" else "▸", color = Accent, fontSize = 12.sp)
            Text(
                summaryLabel(row.steps),
                color = TextSec,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
        }
        if (open) {
            Column(
                Modifier.padding(start = 8.dp, top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.steps.forEach { step ->
                    ChatBubble(
                        step,
                        rewindAvailable = false,
                        projectRoot = projectRoot,
                        onOpenFile = onOpenFile,
                        onOpenUrl = onOpenUrl,
                    )
                }
            }
        }
    }
}

@Composable
private fun RewindConfirm(
    open: Boolean,
    available: Boolean,
    onDismiss: () -> Unit,
    onRewind: () -> Unit,
) {
    val gesture = rewindGesture(if (available) null else -32601)
    if (!open || !gesture.show) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(gesture.label) },
        text = { Text(gesture.dialog) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onRewind()
            }) { Text("Rewind", color = TextPri) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextSec) }
        },
    )
}

@Composable
private fun ChatBubble(
    item: ChatItem,
    rewindAvailable: Boolean = true,
    onRewind: () -> Unit = {},
    projectRoot: String = "",
    onOpenFile: (String) -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
) {
    when (item) {
        is ChatItem.User -> UserRewindBubble(item.text, item.at, rewindAvailable, onRewind)
        is ChatItem.Assistant -> Column(Modifier.fillMaxWidth()) {
            Bubble(
                item.text,
                Card,
                Alignment.Start,
                markdown = true,
                projectRoot = projectRoot,
                onOpenFile = onOpenFile,
                onOpenUrl = onOpenUrl,
            )
            BubbleStamp(item.at, Alignment.Start)
            if (item.footer.isNotBlank()) {
                UsageScroller(
                    item.footer,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
                )
            }
        }
        is ChatItem.Thought -> {
            var open by remember { mutableStateOf(false) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Surface)
                    .clickable { open = !open }
                    .padding(10.dp),
            ) {
                Text(
                    if (open) "Thinking ▾" else "Thinking ▸",
                    color = AccentDim,
                    fontSize = 12.sp,
                )
                BubbleStamp(item.at, Alignment.Start)
                if (open) {
                    Text(item.text, color = TextSec, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        is ChatItem.Tool -> {
            var open by remember { mutableStateOf(false) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ToolBg)
                    .clickable { open = !open }
                    .padding(10.dp),
            ) {
                Text(
                    "${if (open) "▾" else "▸"} ${item.title} · ${item.status}",
                    color = Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BubbleStamp(item.at, Alignment.Start)
                if (open) {
                    if (item.input.isNotBlank()) {
                        Text(item.input.take(300), color = TextSec, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 4)
                    }
                    if (item.output.isNotBlank()) {
                        SelectionContainer {
                            Text(item.output.take(800), color = TextPri, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 12)
                        }
                    }
                }
            }
        }
        is ChatItem.System -> Column(Modifier.fillMaxWidth()) {
            if (item.text.contains('\n')) {
                UsageScroller(item.text)
            } else {
                Text(item.text, color = TextSec, fontSize = 12.sp)
            }
            BubbleStamp(item.at, Alignment.Start)
        }
    }
}

@Composable
private fun UserRewindBubble(text: String, at: String, rewindAvailable: Boolean, onRewind: () -> Unit) {
    val gesture = rewindGesture(if (rewindAvailable) null else -32601)
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Bubble(text, UserBg, Alignment.End)
        BubbleStamp(at, Alignment.End)
        if (gesture.show) {
            TextButton(
                onClick = { open = true },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(gesture.label, color = TextSec, fontSize = 12.sp)
            }
        }
    }
    if (open && gesture.show) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(gesture.label) },
            text = { Text(gesture.dialog) },
            confirmButton = {
                TextButton(onClick = {
                    open = false
                    onRewind()
                }) { Text("Rewind", color = TextPri) }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text("Cancel", color = TextSec) }
            },
        )
    }
}

@Composable
private fun BubbleStamp(at: String, align: Alignment.Horizontal) {
    val stamp = formatBubbleStamp(at)
    if (stamp.isEmpty()) return
    Column(Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Text(
            stamp,
            color = TextSec,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun Bubble(
    text: String,
    bg: Color,
    align: Alignment.Horizontal,
    markdown: Boolean = false,
    projectRoot: String = "",
    onOpenFile: ((String) -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = align) {
        Surface(
            color = bg,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.widthIn(max = 640.dp),
        ) {
            Column(Modifier.padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 12.dp)) {
                if (text.isNotBlank()) {
                    BubbleActionRow(text)
                }
                // One SelectionContainer for the whole bubble so Android
                // "Select all" / TTS covers every markdown block together.
                SelectionContainer {
                    if (markdown && text.isNotBlank()) {
                        MarkdownView(
                            text,
                            projectRoot = projectRoot,
                            onOpenFile = onOpenFile,
                            onOpenUrl = onOpenUrl,
                        )
                    } else if (text.isNotBlank()) {
                        Text(
                            text = text,
                            color = TextPri,
                            fontSize = 15.sp,
                        )
                    }
                }
            }
        }
    }
}

