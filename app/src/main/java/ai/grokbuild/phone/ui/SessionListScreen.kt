package ai.grokbuild.phone.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.grokbuild.phone.AppViewModel
import ai.grokbuild.phone.net.PROJECT_PREVIEW
import ai.grokbuild.phone.net.ProjectSection
import ai.grokbuild.phone.net.archiveCount
import ai.grokbuild.phone.net.folderNameProblem
import ai.grokbuild.phone.net.formatLocalStamp
import ai.grokbuild.phone.net.missingFolderNote
import ai.grokbuild.phone.net.RowGesture
import ai.grokbuild.phone.net.SessionInfo
import ai.grokbuild.phone.net.forkMenu
import ai.grokbuild.phone.net.projectSections
import ai.grokbuild.phone.net.rowAction
import ai.grokbuild.phone.net.sessionActivity
import ai.grokbuild.phone.net.sessionMeta
import ai.grokbuild.phone.net.SelectionGate
import ai.grokbuild.phone.net.gatedSelection
import ai.grokbuild.phone.net.sessionRowLine
import ai.grokbuild.phone.net.visibleSessions
import android.os.SystemClock
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun SessionList(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    var renameTarget by remember { mutableStateOf<SessionInfo?>(null) }
    var deleteTarget by remember { mutableStateOf<SessionInfo?>(null) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var gate by remember { mutableStateOf(SelectionGate("", -1L)) }
    val picking = picked.isNotEmpty() && !s.archiveOpen
    fun clearMarks() {
        picked = emptySet()
        gate = SelectionGate("", -1L)
    }
    fun markSession(session: SessionInfo, longPress: Boolean) {
        val marked = gatedSelection(picked, session.id, longPress, gate, SystemClock.uptimeMillis())
        gate = marked.gate
        if (!longPress && marked.step.open && rowAction(RowGesture.Tap).open) vm.resume(session)
        else picked = marked.step.ids
    }
    BackHandler(enabled = picking) { clearMarks() }
    val listed = visibleSessions(s.sessions, s.archivedIds, s.archiveOpen)
    val archived = archiveCount(s.sessions, s.archivedIds)
    @Composable
    fun ListedSession(session: SessionInfo) {
        SessionRow(
            session,
            forkAvailable = s.forkAvailable,
            picked = session.id in picked && picking,
            onOpen = {
                if (s.archiveOpen) {
                    if (rowAction(RowGesture.Tap).open) vm.resume(session)
                } else {
                    markSession(session, longPress = false)
                }
            },
            onLongPress = {
                if (s.archiveOpen) renameTarget = session
                else if (rowAction(RowGesture.LongPress).select) markSession(session, longPress = true)
            },
            onRename = { renameTarget = session },
            onDelete = { deleteTarget = session },
            onArchive = if (s.archiveOpen) null else ({ vm.archiveSession(session.id) }),
            onFork = { choice -> vm.forkSession(session.id, session.cwd, choice) },
        )
    }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        TopBar(
            if (s.archiveOpen) "Archive" else "Grok Build",
            onBack = if (s.archiveOpen) vm::closeArchive else null,
        ) {
            IconButton(onClick = { vm.openFiles() }) {
                Icon(Icons.Filled.Folder, contentDescription = "Files", tint = Accent)
            }
            IconButton(onClick = { vm.refreshSessions() }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = Accent)
            }
            IconButton(onClick = { vm.openSettings() }) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = TextSec)
            }
            FilledIconButton(
                onClick = { vm.openNewSession() },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Accent, contentColor = Bg),
            ) {
                Icon(Icons.Filled.Add, contentDescription = "New session")
            }
        }
        Text(
            if (s.archiveOpen) "Archive · $archived" else "Sessions on PC · ${listed.size}",
            color = TextSec,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (!s.archiveOpen) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArchiveFolder(archived, vm::openArchive, Modifier.weight(1f))
                ListModeSwitch(
                    byProject = s.sessionsByProject,
                    onList = { vm.setSessionsByProject(false) },
                    onProjects = { vm.setSessionsByProject(true) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (picking) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = {
                    vm.archiveSessions(picked)
                    clearMarks()
                }) { Text("Archive ${picked.size}", color = Accent) }
                TextButton(onClick = { clearMarks() }) { Text("Cancel", color = TextSec) }
            }
        }
        if (s.forkNotice.isNotBlank()) {
            Text(
                s.forkNotice,
                color = Danger,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (s.archiveOpen && listed.isEmpty()) {
                item {
                    Text(
                        "Archive is empty.",
                        color = TextSec,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    )
                }
            }
            if (s.sessionsByProject && !s.archiveOpen) {
                projectSections(listed, s.expandedProjects).forEach { section ->
                    item(key = "project:${section.key}") {
                        ProjectHeader(section) {
                            if (section.count > PROJECT_PREVIEW) vm.toggleProject(section.key)
                        }
                    }
                    items(section.shown, key = { it.id }) { session ->
                        ListedSession(session)
                    }
                    if (section.hiddenCount > 0) {
                        item(key = "more:${section.key}") {
                            ProjectFold("${section.hiddenCount} more", Accent) {
                                vm.toggleProject(section.key)
                            }
                        }
                    } else if (section.expanded) {
                        item(key = "hide:${section.key}") {
                            ProjectFold("Hide", TextSec) {
                                vm.toggleProject(section.key)
                            }
                        }
                    }
                }
            } else {
                items(listed, key = { it.id }) { session ->
                    ListedSession(session)
                }
            }
        }
    }
    val renaming = renameTarget
    if (renaming != null) {
        RenameSessionDialog(
            session = renaming,
            onDismiss = { renameTarget = null },
            onSave = { title ->
                renameTarget = null
                vm.renameSession(renaming.id, title)
            },
        )
    }
    val deleting = deleteTarget
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete session?") },
            text = { Text(deleting.title, color = TextPri) },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    val action = rowAction(RowGesture.Delete)
                    if (action.confirmDelete) vm.deleteSession(deleting.id, confirm = true)
                }) { Text("Delete permanently", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel", color = TextSec) }
            },
        )
    }
    }
}

@Composable
private fun RenameSessionDialog(
    session: SessionInfo,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember(session.id) {
        mutableStateOf(TextFieldValue(session.title, TextRange(0, session.title.length)))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("New name") },
                colors = fieldColors(),
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                if (draft.text.isNotBlank()) onSave(draft.text)
            }) { Text("Save name", color = Accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextSec) }
        },
    )
}

@Composable
private fun ArchiveFolder(count: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(14.dp),
        color = Card,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.Folder, contentDescription = null, tint = Accent)
            Text(
                "Archive",
                color = TextPri,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text("$count", color = TextSec, fontSize = 13.sp)
        }
    }
}

@Composable
private fun ListModeSwitch(
    byProject: Boolean,
    onList: () -> Unit,
    onProjects: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Card,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModeLabel("List", selected = !byProject, onClick = onList, Modifier.weight(1f))
            Text("·", color = TextSec, fontSize = 13.sp)
            ModeLabel("Projects", selected = byProject, onClick = onProjects, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ModeLabel(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Accent else TextSec,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ProjectHeader(section: ProjectSection, onToggle: () -> Unit) {
    val activity = sessionActivity(section.working, onDesktop = false, compacting = section.compacting)
    val whenText = formatLocalStamp(section.lastActionAt)
    val meta = if (whenText.isBlank()) "${section.count}" else "${section.count} · $whenText"
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                section.title,
                color = TextPri,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (activity.isNotBlank()) {
                Text(
                    activity,
                    color = if (section.compacting) Color(0xFFE0B04A) else Ok,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Text(
            meta,
            color = TextSec,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ProjectFold(label: String, color: Color, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = color)
    }
}

@Composable
private fun SessionRow(
    session: SessionInfo,
    forkAvailable: Boolean,
    picked: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onArchive: (() -> Unit)?,
    onFork: (String) -> Unit,
) {
    val openGesture = rememberUpdatedState(onOpen)
    val longGesture = rememberUpdatedState(onLongPress)
    var menuOpen by remember(session.id) { mutableStateOf(false) }
    var forkOpen by remember(session.id) { mutableStateOf(false) }
    val fork = forkMenu(if (forkAvailable) null else -32601)
    val line = sessionRowLine(
        title = session.title,
        createdAt = session.createdAt,
        updatedAt = session.updatedAt,
        lastActionAt = session.lastActionAt,
        lastTurnSummary = session.lastTurnSummary,
        sessionSummary = session.summary,
        lastRecap = "",
        zone = ZoneId.systemDefault(),
        working = session.working,
        onDesktop = session.active,
        compacting = session.compacting,
        parentTitle = session.parentTitle,
        parentSessionId = session.parentSessionId,
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (picked) Modifier.border(1.dp, Accent, RoundedCornerShape(14.dp)) else Modifier,
            ),
        shape = RoundedCornerShape(14.dp),
        color = Card,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Column(
                Modifier.pointerInput(session.id) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val slop = viewConfiguration.touchSlop
                    val start = down.position
                    var horizontal = false
                    var vertical = false
                    var cancelled = false
                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                cancelled = true
                                return@withTimeoutOrNull null
                            }
                            val delta = change.position - start
                            if (delta.getDistance() > slop) {
                                if (abs(delta.x) > abs(delta.y)) horizontal = true else vertical = true
                                break
                            }
                            if (change.changedToUp()) return@withTimeoutOrNull change
                        }
                        null
                    }
                    when {
                        cancelled -> Unit
                        vertical -> Unit
                        horizontal -> {
                            // Swipe is not a tap and not a delete. rowAction().remove stays false.
                            if (rowAction(RowGesture.Swipe).remove) onDelete()
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                                if (event.changes.all { it.changedToUp() }) break
                            }
                        }
                        up == null -> {
                            if (rowAction(RowGesture.LongPress).select) longGesture.value.invoke()
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                                if (event.changes.all { it.changedToUp() }) break
                            }
                        }
                        else -> {
                            up.consume()
                            openGesture.value.invoke()
                        }
                    }
                }
            }
            ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    line.title,
                    color = TextPri,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    modifier = Modifier.weight(1f),
                )
                if (line.activity.isNotBlank()) {
                    Text(
                        line.activity,
                        color = when {
                            session.compacting -> Color(0xFFE0B04A)
                            session.working -> Ok
                            else -> Accent
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Text(
                sessionMeta(
                    place = session.folder.ifBlank { session.cwd },
                    messages = session.messages,
                    founded = line.founded,
                    lastAction = line.lastAction,
                ),
                color = TextSec,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (line.parentLine.isNotBlank()) {
                Text(
                    line.parentLine,
                    color = Accent,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (line.shortLine.isNotBlank()) {
                Text(
                    line.shortLine,
                    color = TextSec,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            }
            Row {
                TextButton(onClick = { menuOpen = true }) { Text("Menu", color = TextPri) }
                if (onArchive != null) {
                    TextButton(onClick = onArchive) { Text("Archive", color = TextSec) }
                }
                TextButton(onClick = {
                    val action = rowAction(RowGesture.Delete)
                    if (action.confirmDelete && !action.remove) onDelete()
                }) { Text("Delete", color = Danger) }
            }
        }
    }
    if (menuOpen) {
        AlertDialog(
            onDismissRequest = { menuOpen = false },
            title = { Text("Menu") },
            text = {
                Column {
                    TextButton(onClick = {
                        menuOpen = false
                        onRename()
                    }) { Text("Rename", color = TextPri) }
                    if (fork.show) {
                        TextButton(onClick = {
                            menuOpen = false
                            forkOpen = true
                        }) { Text(fork.label, color = TextPri) }
                    } else {
                        Text("This action is unavailable on this PC.", color = TextSec)
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { menuOpen = false }) { Text("Close", color = TextSec) }
            },
        )
    }
    if (forkOpen && fork.show) {
        AlertDialog(
            onDismissRequest = { forkOpen = false },
            title = { Text(fork.label) },
            text = {
                Column {
                    fork.choices.forEach { choice ->
                        TextButton(onClick = {
                            forkOpen = false
                            onFork(choice.id)
                        }) { Text(choice.label, color = TextPri) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { forkOpen = false }) { Text("Cancel", color = TextSec) }
            },
        )
    }
}

@Composable
internal fun NewSession(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    var custom by remember { mutableStateOf(s.listing?.path.orEmpty()) }
    LaunchedEffect(s.listing?.path) {
        val listed = s.listing?.path.orEmpty()
        if (custom.isBlank() && listed.isNotBlank()) custom = listed
    }
    var askParent by remember { mutableStateOf<String?>(null) }
    val folderBusy = s.folderBusy || s.busy
    Column(Modifier.fillMaxSize()) {
        TopBar("New session", onBack = { vm.openSessions() })
        Text(
            "Pick a folder on the PC, or create one using the button or path field.",
            color = TextSec,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        OutlinedTextField(
            value = custom,
            onValueChange = {
                custom = it
                vm.clearFolderNotice()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            label = { Text("Path") },
            colors = fieldColors(),
            singleLine = true,
        )
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { vm.createSession(custom) },
                enabled = custom.isNotBlank() && !folderBusy,
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
            ) {
                Text(
                    when {
                        s.busy -> "Creating…"
                        s.folderBusy -> "Creating folder…"
                        else -> "Create here"
                    },
                )
            }
            TextButton(
                onClick = { vm.browse(custom) },
                enabled = !folderBusy,
            ) { Text("Open", color = Accent) }
        }
        TextButton(
            onClick = {
                vm.requestNewFolder(
                    custom,
                    onAsk = { askParent = it },
                    onMade = { custom = it },
                )
            },
            enabled = !folderBusy,
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text(if (s.folderBusy) "Creating…" else "New folder", color = Accent) }
        val note = s.folderNotice.ifBlank { missingFolderNote(s.listing?.error) }
        if (note.isNotBlank()) {
            Text(
                note,
                color = if (s.folderFailed || s.folderNotice.isBlank()) Danger else Ok,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        val listing = s.listing
        if (listing != null) {
            TextButton(onClick = {
                custom = listing.parent
                vm.browse(listing.parent)
            }) { Text("↑ ${listing.parent}", color = TextSec) }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
                items(listing.entries.filter { it.dir }, key = { it.path }) { e ->
                    Text(
                        e.name,
                        color = TextPri,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                custom = e.path
                                vm.browse(e.path)
                            }
                            .padding(12.dp),
                    )
                }
            }
        }
    }
    val parent = askParent
    if (parent != null) {
        NewFolderDialog(
            onDismiss = { askParent = null },
            onSave = { name ->
                askParent = null
                vm.makeNamedFolder(parent, name) { custom = it }
            },
        )
    }
}

@Composable
internal fun NewFolderDialog(
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val problem = if (name.isBlank()) null else folderNameProblem(name.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New folder") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Name") },
                    colors = fieldColors(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (problem == null && name.isNotBlank()) onSave(name.trim())
                        },
                    ),
                )
                if (problem != null) {
                    Text(problem, color = Danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim()) },
                enabled = name.isNotBlank() && problem == null,
            ) { Text("Create", color = Accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextSec) }
        },
    )
}

