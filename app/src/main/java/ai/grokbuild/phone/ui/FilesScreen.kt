package ai.grokbuild.phone.ui

import androidx.compose.foundation.background
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.viewinterop.AndroidView
import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.grokbuild.phone.AppViewModel
import ai.grokbuild.phone.Screen
import ai.grokbuild.phone.net.FileSortKey
import ai.grokbuild.phone.net.FileSortOrder
import ai.grokbuild.phone.net.FsEntry
import ai.grokbuild.phone.net.formatFileSize
import ai.grokbuild.phone.net.formatFileStamp
import ai.grokbuild.phone.net.sortDirEntries
import ai.grokbuild.phone.net.canPreviewInWebView
import ai.grokbuild.phone.net.FileLabel
import ai.grokbuild.phone.net.fileLabel
import ai.grokbuild.phone.net.isHtmlFile
import ai.grokbuild.phone.net.isMdFile
import ai.grokbuild.phone.net.isTxtFile
import ai.grokbuild.phone.net.previewLoadsOverview
import ai.grokbuild.phone.net.viewerCanSpeak
import ai.grokbuild.phone.tts.TtsManager

@Composable
internal fun Files(vm: AppViewModel) {
    val s by vm.state.collectAsState()
    val listing = s.listing
    val context = LocalContext.current
    val selecting = s.selectedFiles.isNotEmpty()
    var askFolder by remember { mutableStateOf(false) }
    val folderReady = listing != null && listing.error.isNullOrBlank()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        vm.copySelectedTo(uri)
    }
    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        vm.uploadPhoneFiles(uris)
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Files", onBack = { vm.closeFiles() }) {
            TextButton(
                onClick = vm::toggleFilesByTime,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(
                    if (s.filesByTime) "Time" else "A–Z",
                    color = Accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            TextButton(
                onClick = vm::toggleFilesSortDesc,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(
                    if (s.filesSortDesc) "↓" else "↑",
                    color = Accent,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            IconButton(onClick = { listing?.path?.let { vm.browse(it) } }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = Accent)
            }
        }
        Text(
            listing?.path ?: s.filesPath,
            color = TextSec,
            fontSize = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (listing != null && listing.parent != listing.path) {
            TextButton(onClick = { vm.browse(listing.parent) }) {
                Text("↑ ${listing.parent.substringAfterLast('\\').substringAfterLast('/')}", color = TextSec)
            }
        }
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = { uploadPicker.launch(arrayOf("*/*")) },
                enabled = !s.copyBusy && !s.folderBusy,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
            ) { Text("Upload from phone") }
            TextButton(
                onClick = { askFolder = true },
                enabled = folderReady && !s.copyBusy && !s.folderBusy,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            ) { Text(if (s.folderBusy) "Creating…" else "New folder", color = Accent) }
        }
        if (s.folderNotice.isNotBlank()) {
            Text(
                s.folderNotice,
                color = if (s.folderFailed) Danger else Ok,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        if (s.copyNotice.isNotBlank()) {
            Text(
                s.copyNotice,
                color = TextSec,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        if (selecting) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { folderPicker.launch(null) },
                    enabled = !s.copyBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
                ) { Text("Copy to phone (${s.selectedFiles.size})") }
                TextButton(onClick = { vm.clearFileSelection() }, enabled = !s.copyBusy) {
                    Text("Clear selection", color = TextSec)
                }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (listing != null) {
                val shown = sortDirEntries(
                    listing.entries,
                    if (s.filesByTime) FileSortKey.Time else FileSortKey.Name,
                    if (s.filesSortDesc) FileSortOrder.Desc else FileSortOrder.Asc,
                )
                items(shown, key = { it.path }) { e ->
                    val picked = e.path in s.selectedFiles
                    FileRow(
                        entry = e,
                        selected = picked,
                        onClick = {
                            if (e.dir) vm.openPreview(e)
                            else if (selecting) vm.toggleFileSelect(e)
                            else vm.openPreview(e)
                        },
                        onLongClick = if (e.dir) null else ({ vm.toggleFileSelect(e) }),
                    )
                }
            }
        }
    }
    if (askFolder) {
        NewFolderDialog(
            onDismiss = { askFolder = false },
            onSave = { name ->
                askFolder = false
                vm.makeFolderInOpenDir(name)
            },
        )
    }
}

@Composable
private fun FileRow(
    entry: FsEntry,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val preview = canPreviewInWebView(entry.path)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Card else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (entry.dir) Icons.Filled.Folder else Icons.Filled.InsertDriveFile,
            contentDescription = null,
            tint = if (entry.dir || preview) Accent else TextSec,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            FileName(entry.name, showExtension = !entry.dir, extensionBadge = preview)
            val kind = when {
                entry.dir -> ""
                isHtmlFile(entry.path) -> "HTML preview"
                isMdFile(entry.path) -> "Markdown preview"
                isTxtFile(entry.path) -> "Text preview"
                preview -> "image"
                else -> "file"
            }
            val stamp = formatFileStamp(entry.mtimeMs)
            val meta = listOf(kind, stamp).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, color = TextSec, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val sizeLabel = if (entry.dir) "" else formatFileSize(entry.sizeBytes)
        if (sizeLabel.isNotEmpty()) {
            Text(
                sizeLabel,
                color = TextSec,
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (!entry.dir) {
            Icon(
                if (selected) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                contentDescription = if (selected) "Selected" else "Select",
                tint = if (selected) Accent else TextSec,
            )
        }
    }
}

@Composable
private fun FileName(name: String, showExtension: Boolean, extensionBadge: Boolean) {
    val label = if (showExtension) fileLabel(name) else FileLabel(name, "")
    if (label.extension.isEmpty()) {
        Text(label.stem, color = TextPri, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label.stem,
            color = TextPri,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        val extensionStyle = if (extensionBadge) {
            Modifier
                .padding(start = 6.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Accent)
                .padding(horizontal = 5.dp, vertical = 1.dp)
        } else {
            Modifier.padding(start = 2.dp)
        }
        Text(
            label.extension,
            color = if (extensionBadge) Bg else TextSec,
            fontSize = if (extensionBadge) 12.sp else 14.sp,
            fontWeight = if (extensionBadge) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            modifier = extensionStyle,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun Preview(vm: AppViewModel, screen: Screen.Preview) {
    val s by vm.state.collectAsState()
    val url = s.previewUrl
    Column(Modifier.fillMaxSize()) {
        TopBar(screen.title, onBack = { vm.closePreview() }) {
            if (viewerCanSpeak(screen.path)) {
                SpeakButton(
                    rawText = s.previewSpeakable,
                    prepared = true,
                    armed = s.previewSpeakArmed && s.previewSpeakable.isBlank(),
                    onClickOverride = vm::requestPreviewSpeech,
                )
            }
        }
        val spoken = TtsManager.state.collectAsState()
        val speakNote = spoken.value.error?.takeIf { it.isNotBlank() } ?: s.previewSpeakNote
        Text(
            screen.path,
            color = TextSec,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
        if (speakNote.isNotBlank()) {
            Text(
                speakNote,
                color = TextSec,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    // wrap_content leaves the CSS viewport at 0, so vh/svh and canvas collapse to 0 height.
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = previewLoadsOverview(screen.path)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)
                    cm.setCookie(vm.prefs.httpBase, "grok_token=${vm.prefs.token}; Path=/")
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, finishedUrl: String) {
                            nudgePreviewViewport(view)
                        }
                    }
                    webChromeClient = WebChromeClient()
                    if (url.isNotBlank()) loadPreviewWhenMeasured(this, url)
                }
            },
            update = { /* load once in factory — view.url vs token query would reload forever */ },
        )
    }
}

private val PREVIEW_VIEWPORT_JS = """
(function(){
  var vh = window.innerHeight || window.__grokPreviewH || 0;
  var list = document.querySelectorAll('canvas');
  for (var i = 0; i < list.length; i++) {
    var c = list[i];
    if (c.getBoundingClientRect().height >= 2) continue;
    if (vh >= 2) c.style.height = Math.max(320, Math.round(vh * 0.55)) + 'px';
  }
  window.dispatchEvent(new Event('resize'));
})();
""".trimIndent()

private fun loadPreviewWhenMeasured(view: WebView, url: String, attempt: Int = 0) {
    if (attempt > 0 && !view.isAttachedToWindow) return
    if (view.width >= 2 && view.height >= 2) {
        view.loadUrl(url)
        return
    }
    if (attempt >= 30) {
        if (view.isAttachedToWindow) view.loadUrl(url)
        return
    }
    view.post { loadPreviewWhenMeasured(view, url, attempt + 1) }
}

private fun nudgePreviewViewport(view: WebView, attempt: Int = 0) {
    if (!view.isAttachedToWindow) return
    if (view.width < 2 || view.height < 2) {
        if (attempt >= 30) return
        view.post { nudgePreviewViewport(view, attempt + 1) }
        return
    }
    val cssH = (view.height / view.resources.displayMetrics.density).toInt().coerceAtLeast(1)
    view.evaluateJavascript("window.__grokPreviewH=$cssH;$PREVIEW_VIEWPORT_JS", null)
}

