package ai.grokbuild.phone

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.util.Log
import java.io.File
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ai.grokbuild.phone.data.Prefs
import ai.grokbuild.phone.net.BridgeClient
import ai.grokbuild.phone.net.ChatItem
import ai.grokbuild.phone.net.DirListing
import ai.grokbuild.phone.net.FsEntry
import ai.grokbuild.phone.net.AppPlace
import ai.grokbuild.phone.net.SystemBack
import ai.grokbuild.phone.net.canPreviewInWebView
import ai.grokbuild.phone.net.phoneDocumentName
import ai.grokbuild.phone.net.uploadFailureText
import ai.grokbuild.phone.net.uploadResultNotice
import ai.grokbuild.phone.net.isInsideFsPath
import ai.grokbuild.phone.net.FolderPlan
import ai.grokbuild.phone.net.bridgeFailureText
import ai.grokbuild.phone.net.filesNewFolder
import ai.grokbuild.phone.net.planNamedFolder
import ai.grokbuild.phone.net.planNewFolder
import ai.grokbuild.phone.net.planSessionFolder
import ai.grokbuild.phone.net.sameFsPath
import ai.grokbuild.phone.net.systemBack
import ai.grokbuild.phone.net.ProjectInfo
import ai.grokbuild.phone.net.SessionInfo
import ai.grokbuild.phone.net.archivedAfterAdd
import ai.grokbuild.phone.net.archivedAfterAddAll
import ai.grokbuild.phone.net.archivedAfterOpen
import ai.grokbuild.phone.net.orderSessions
import ai.grokbuild.phone.net.sessionsKeepingCompact
import ai.grokbuild.phone.net.sessionsWithCompact
import ai.grokbuild.phone.net.askNotificationPermission
import ai.grokbuild.phone.net.assistantSnippet
import ai.grokbuild.phone.net.keepListener
import ai.grokbuild.phone.net.listenerNeeded
import ai.grokbuild.phone.net.showTaskNotice
import ai.grokbuild.phone.net.taskDone
import ai.grokbuild.phone.net.TaskNotice
import ai.grokbuild.phone.net.sessionsWithWork
import ai.grokbuild.phone.net.SlashCommand
import ai.grokbuild.phone.net.applyAcpUpdate
import ai.grokbuild.phone.net.assistantTexts
import ai.grokbuild.phone.net.assistantTailOpen
import ai.grokbuild.phone.net.SPEECH_ENGINE_ANDROID
import ai.grokbuild.phone.net.SPEECH_ENGINE_GROK
import ai.grokbuild.phone.net.SpeechVoice
import ai.grokbuild.phone.net.androidVoiceId
import ai.grokbuild.phone.net.autoSpeakDue
import ai.grokbuild.phone.net.chosenGrokVoice
import ai.grokbuild.phone.net.grokVoiceId
import ai.grokbuild.phone.net.speechEngineId
import ai.grokbuild.phone.net.speechSpeed
import ai.grokbuild.phone.net.subscriptionUsagePercent
import ai.grokbuild.phone.net.autoSpeakMarkFromHistory
import ai.grokbuild.phone.net.sessionDraft
import ai.grokbuild.phone.net.storeSessionDraft
import ai.grokbuild.phone.net.compactingFromHistory
import ai.grokbuild.phone.net.finishStreaming
import ai.grokbuild.phone.net.historyItem
import ai.grokbuild.phone.net.dropOutgoingUser
import ai.grokbuild.phone.net.mergeFetchedChat
import ai.grokbuild.phone.net.placeLiveUserChunk
import ai.grokbuild.phone.net.retainOutgoingTail
import ai.grokbuild.phone.net.retitleOutgoingUser
import ai.grokbuild.phone.net.bubbleNow
import ai.grokbuild.phone.net.promoteOutgoingStarter
import ai.grokbuild.phone.net.withOutgoingUser
import ai.grokbuild.phone.net.acpChunkText
import ai.grokbuild.phone.net.markTurnCancelled
import ai.grokbuild.phone.net.continueBlocks
import ai.grokbuild.phone.net.promptMessage
import ai.grokbuild.phone.net.str
import ai.grokbuild.phone.net.toTurnEvents
import ai.grokbuild.phone.net.chatBusyAfterUpdate
import ai.grokbuild.phone.net.chatBusyFromSnapshot
import ai.grokbuild.phone.net.chatTurnLive
import ai.grokbuild.phone.net.turnLooksActive
import ai.grokbuild.phone.net.unfinishedBar
import ai.grokbuild.phone.net.DesktopSend
import ai.grokbuild.phone.net.desktopSendPlan
import ai.grokbuild.phone.net.isDesktopRefusal
import ai.grokbuild.phone.net.UnfinishedBar
import ai.grokbuild.phone.net.AppDiag
import ai.grokbuild.phone.net.LOG_TAG
import ai.grokbuild.phone.net.compactLogLine
import ai.grokbuild.phone.net.connectionLogLine
import ai.grokbuild.phone.net.connectionStatusAfterError
import ai.grokbuild.phone.net.CatalogModel
import ai.grokbuild.phone.net.chatOpenPlan
import ai.grokbuild.phone.net.configCall
import ai.grokbuild.phone.net.forkCall
import ai.grokbuild.phone.net.rewindCall
import ai.grokbuild.phone.net.isPrompt
import ai.grokbuild.phone.net.isRewindPrompt
import ai.grokbuild.phone.net.readModelOffers
import ai.grokbuild.phone.net.droppedSocketPlan
import ai.grokbuild.phone.net.backgroundHoldReconnect
import ai.grokbuild.phone.net.reconnectAfterDrop
import ai.grokbuild.phone.net.incomingLogLine
import ai.grokbuild.phone.net.infoLogLine
import ai.grokbuild.phone.net.logEnvelope
import ai.grokbuild.phone.net.redactLine
import ai.grokbuild.phone.net.stopNotice
import ai.grokbuild.phone.net.turnErrorText
import ai.grokbuild.phone.net.turnLogLine
import ai.grokbuild.phone.net.MISSING_USAGE
import ai.grokbuild.phone.net.ASK_WRITE_SHELL_DEFAULT
import ai.grokbuild.phone.net.PermissionOption
import ai.grokbuild.phone.net.PermissionRequest
import ai.grokbuild.phone.net.permissionChoiceMessage
import ai.grokbuild.phone.net.permissionModeMessage
import ai.grokbuild.phone.net.holdPlanBox
import ai.grokbuild.phone.net.planBoxVisible
import ai.grokbuild.phone.net.planChoice
import ai.grokbuild.phone.net.planChoiceMessage
import ai.grokbuild.phone.net.planNoteText
import ai.grokbuild.phone.net.planSlashSend
import ai.grokbuild.phone.net.planStateSettled
import ai.grokbuild.phone.net.planView
import ai.grokbuild.phone.net.releasePlanBox
import ai.grokbuild.phone.net.mergeUpdateFraction
import ai.grokbuild.phone.net.pushCreepFraction
import ai.grokbuild.phone.net.updateOffer
import ai.grokbuild.phone.update.REMOTE_UPDATE_LOG
import ai.grokbuild.phone.device.DEVICE_HOLD_MS
import ai.grokbuild.phone.device.InstalaceCommand
import ai.grokbuild.phone.device.InstalaceFetch
import ai.grokbuild.phone.device.InstalaceIo
import ai.grokbuild.phone.device.InstalaceRequest
import ai.grokbuild.phone.device.applicationLabel
import ai.grokbuild.phone.device.byteReadSeconds
import ai.grokbuild.phone.device.instalaceWire
import ai.grokbuild.phone.device.runInstalace
import ai.grokbuild.phone.device.sleepArgv
import ai.grokbuild.phone.device.prikazSentences
import ai.grokbuild.phone.device.prikazWire
import ai.grokbuild.phone.device.runPrikaz
import ai.grokbuild.phone.device.SnimekBytes
import ai.grokbuild.phone.device.runSkript
import ai.grokbuild.phone.device.runSnimek
import ai.grokbuild.phone.device.runStav
import ai.grokbuild.phone.device.snimekWire
import ai.grokbuild.phone.device.IoBytes
import ai.grokbuild.phone.device.ShellBytes
import ai.grokbuild.phone.device.ShellText
import ai.grokbuild.phone.device.SouborRequest
import ai.grokbuild.phone.device.WriteResult
import ai.grokbuild.phone.device.baseName
import ai.grokbuild.phone.device.mkdirArgv
import ai.grokbuild.phone.device.shellTransfer
import ai.grokbuild.phone.device.souborWire
import ai.grokbuild.phone.device.transfer
import ai.grokbuild.phone.net.DeviceBytesTooBig
import ai.grokbuild.phone.device.scriptBody
import ai.grokbuild.phone.device.scriptRunArgv
import ai.grokbuild.phone.device.scriptWorkDir
import ai.grokbuild.phone.device.skriptSentences
import ai.grokbuild.phone.device.skriptWire
import ai.grokbuild.phone.device.ovladaniWire
import ai.grokbuild.phone.device.runOvladani
import ai.grokbuild.phone.device.screenControlOn
import ai.grokbuild.phone.device.screenControlRemember
import ai.grokbuild.phone.device.uiDumpReadable
import ai.grokbuild.phone.device.OvladaniRequest
import ai.grokbuild.phone.device.stavSentences
import ai.grokbuild.phone.update.ShizukuShell
import ai.grokbuild.phone.update.ShizukuUpdate
import ai.grokbuild.phone.update.remoteInstallBlocked
import ai.grokbuild.phone.net.copyResultNotice
import ai.grokbuild.phone.net.fileSelectionAfterToggle
import ai.grokbuild.phone.net.PreviewSpeechStep
import ai.grokbuild.phone.net.previewSpeechStep
import ai.grokbuild.phone.net.viewerCanSpeak
import ai.grokbuild.phone.net.viewerSpeechOrPlain
import ai.grokbuild.phone.net.VIEWER_SPEECH_MAX_BYTES
import kotlinx.coroutines.flow.update
import ai.grokbuild.phone.net.writeDownloadedFile
import ai.grokbuild.phone.net.SpeakableText
import ai.grokbuild.phone.tts.TtsManager
import android.net.Uri
import ai.grokbuild.phone.net.attachTurnFooter
import ai.grokbuild.phone.net.describeTurn
import ai.grokbuild.phone.net.WaitingText
import ai.grokbuild.phone.net.acceptWaitingText
import ai.grokbuild.phone.net.applyQueue
import ai.grokbuild.phone.net.classifySend
import ai.grokbuild.phone.net.discardWaitingList
import ai.grokbuild.phone.net.editWaitingList
import ai.grokbuild.phone.net.queueDiscardMessage
import ai.grokbuild.phone.net.queueEditMessage
import ai.grokbuild.phone.net.QueueView
import ai.grokbuild.phone.net.queueNowMessage
import ai.grokbuild.phone.net.waitingFromQueued
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

private val TURN_KINDS = setOf(
    "user_message_chunk",
    "tool_call",
    "tool_call_update",
    "turn_completed",
    "session_recap",
)

sealed class Screen {
    data object Sessions : Screen()
    data object NewSession : Screen()
    data object Settings : Screen()
    data object Diagnostics : Screen()
    data object Files : Screen()
    data class Chat(val sessionId: String, val cwd: String, val title: String) : Screen()
    data class Preview(val path: String, val title: String) : Screen()
}

data class UiState(
    val screen: Screen = Screen.Sessions,
    val connected: Boolean = false,
    val status: String = "Disconnected",
    val sessions: List<SessionInfo> = emptyList(),
    val projects: List<ProjectInfo> = emptyList(),
    val listing: DirListing? = null,
    val filesPath: String = "",
    val filesByTime: Boolean = true,
    val filesSortDesc: Boolean = true,
    val previewUrl: String = "",
    val chat: List<ChatItem> = emptyList(),
    val draft: String = "",
    val busy: Boolean = false,
    val commands: List<SlashCommand> = emptyList(),
    val error: String? = null,
    val host: String = "",
    val port: String = "",
    val token: String = "",
    val contextUsed: Long = 0,
    val contextWindow: Long = 0,
    val contextPercent: Int = 0,
    val compactAt: Int = 85,
    val compactionCount: Int = 0,
    val compacting: Boolean = false,
    val stopping: Boolean = false,
    val waiting: List<WaitingText> = emptyList(),
    val waitingRev: Int = -1,
    val unfinished: UnfinishedBar? = null,
    val diagLines: List<String> = emptyList(),
    val sessionTotal: String = MISSING_USAGE,
    val planLines: List<String> = emptyList(),
    val planState: String = "",
    val planAwaiting: Boolean = false,
    val planAcpId: String = "",
    val askWriteShell: Boolean = ASK_WRITE_SHELL_DEFAULT,
    val permission: PermissionRequest? = null,
    val modelOffers: List<CatalogModel> = emptyList(),
    val currentModel: String = "",
    val currentEffort: String = "",
    val configNotice: String = "",
    val forkAvailable: Boolean = true,
    val forkNotice: String = "",
    val rewindAvailable: Boolean = true,
    val rewindNotice: String = "",
    val updateBusy: Boolean = false,
    val updateNotice: String = "",
    val updateNewer: Boolean = false,
    val updateFraction: Float = -1f,
    val updatePhase: String = "",
    val updateDetail: String = "",
    val updateFailed: Boolean = false,
    val selectedFiles: Set<String> = emptySet(),
    val copyBusy: Boolean = false,
    val copyNotice: String = "",
    val previewSpeakable: String = "",
    val previewSpeakNote: String = "",
    val previewSpeakArmed: Boolean = false,
    val autoSpeak: Boolean = false,
    val speechEngine: String = SPEECH_ENGINE_ANDROID,
    val grokVoice: String = "eve",
    val androidVoice: String = "",
    val grokVoices: List<SpeechVoice> = emptyList(),
    val grokVoicesFailed: Boolean = false,
    val grokVoicesLoading: Boolean = false,
    val speechSpeed: Float = 1f,
    val subscriptionPercent: Int? = null,
    val folderNotice: String = "",
    val folderFailed: Boolean = false,
    val folderBusy: Boolean = false,
    val onDesktop: Boolean = false,
    val leaderShared: Boolean = false,
    val desktopAsk: String = "",
    val archivedIds: Set<String> = emptySet(),
    val archiveOpen: Boolean = false,
    val sessionsByProject: Boolean = false,
    val expandedProjects: Set<String> = emptySet(),
    val notificationsGranted: Boolean = true,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    private val bridge = BridgeClient(prefs)
    private val _state = MutableStateFlow(
        UiState(
            host = prefs.host,
            port = prefs.port.toString(),
            token = prefs.token,
            autoSpeak = prefs.autoSpeak,
            speechEngine = prefs.speechEngine,
            grokVoice = prefs.grokVoice,
            androidVoice = prefs.androidVoice,
            speechSpeed = prefs.speechSpeed,
            archivedIds = prefs.archivedSessions(),
            sessionsByProject = prefs.sessionsByProject,
            notificationsGranted = notificationsAllowed(app),
        ),
    )
    val state: StateFlow<UiState> = _state
    private var sessionDrafts: Map<String, String> = prefs.sessionDrafts()
    private var planHolds: Set<String> = prefs.planHolds()
    private var planWaits: Map<String, String> = emptyMap()

    private var ws: WebSocket? = null
    private var reconnect: Job? = null
    private var connGen = 0
    private var inForeground = false
    @Volatile private var deviceHoldUntilMs = 0L
    @Volatile private var deviceHoldReconnectLeft = false
    private var req = 0
    private var ignoreUpdates = false
    /** Session ids whose bridge turn is open. A later update must not turn the chat row back on. */
    private val openTurns = mutableSetOf<String>()
    private var historyGen = 0
    private var filesReturn: Screen = Screen.Sessions
    private var filesProjectRoot: String? = null
    private var previewReturn: Screen = Screen.Files
    private val turnBuffer = JSONArray()
    private var barDismissed = false
    private var previewSpeechGen = 0
    private var previewSpeechLoading = false
    private var barSignature = ""
    private var lastOutboundText = ""
    /** User texts already drawn, waiting for the agent echo so they are not drawn twice. */
    private val outgoingEcho = mutableListOf<String>()
    /** Waiting ids the agent already accepted. A stale queue snapshot cannot show them again. */
    private var acceptedWaitIds: Set<String> = emptySet()
    /** Assistant texts on screen when the live turn started. Null means do not auto-read. */
    private var autoSpeakBaseline: List<String>? = null
    private var autoSpeakSession: String? = null
    private var autoSpeakSpoken: Int = 0
    private var turnStartedAt = 0L
    private var carryPrompt = ""
    private var updateJob: Job? = null
    private var updateCreep: Job? = null
    /** Session to open when its row arrives after a tap on the completion notification. */
    private var pendingTaskSession = ""

    private var grokVoiceJob: Job? = null

    init {
        bindSpeech(prefs.speechEngine)
        connect()
        refreshSessions()
    }

    private fun bindSpeech(engineId: String) {
        TtsManager.configure(engineId, prefs.grokVoice, prefs.androidVoice, prefs.speechSpeed) { text, voiceId, onChunk ->
            bridge.speechPcm(text, voiceId, onChunk)
        }
    }

    /** Current Grok voices from the PC. A failure keeps the list already on screen. */
    fun refreshGrokVoices() {
        grokVoiceJob?.cancel()
        set { copy(grokVoicesLoading = true, grokVoicesFailed = false) }
        grokVoiceJob = viewModelScope.launch(Dispatchers.IO) {
            val voices = runCatching { bridge.speechVoices() }.getOrNull()
            withContext(Dispatchers.Main) {
                if (voices == null) {
                    set { copy(grokVoicesFailed = true, grokVoicesLoading = false) }
                    return@withContext
                }
                val picked = chosenGrokVoice(prefs.grokVoice, voices)
                if (voices.isNotEmpty() && picked != prefs.grokVoice) {
                    prefs.grokVoice = picked
                    if (_state.value.speechEngine == SPEECH_ENGINE_GROK) {
                        TtsManager.stop()
                        bindSpeech(SPEECH_ENGINE_GROK)
                    }
                }
                set { copy(grokVoices = voices, grokVoicesFailed = false, grokVoicesLoading = false, grokVoice = picked) }
            }
        }
    }

    private fun set(block: UiState.() -> UiState) {
        _state.update { it.block() }
    }

    fun connect(quiet: Boolean = false) {
        reconnect?.cancel()
        val gen = ++connGen
        val previous = ws
        ws = null
        previous?.close(1000, "reconnect")
        if (!quiet) {
            set { copy(status = "Connecting to ${prefs.host}:${prefs.port}…", connected = false) }
        }
        ws = bridge.openSocket(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != connGen) return
                emit(webSocket, permissionModeMessage(_state.value.askWriteShell))
                set { copy(connected = true, status = "Online · ${prefs.host}", error = null) }
                note(connectionLogLine(gen, "open", 0))
                pushLog()
                refreshSessions()
                val plan = droppedSocketPlan(_state.value.screen is Screen.Chat)
                if (plan.resyncHttp) resyncChat()
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen != connGen) return
                handleWs(text)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen != connGen) return
                ws = null
                note(connectionLogLine(gen, "close", 0))
                onSocketDrop(t.message)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen != connGen) return
                ws = null
                note(connectionLogLine(gen, "close", code))
                onSocketDrop(reason)
            }
        })
    }

    private fun onSocketDrop(detail: String?) {
        val alive = _state.value.connected || _state.value.screen is Screen.Chat
        val plan = droppedSocketPlan(alive)
        if (alive) {
            set { copy(connected = false) }
        } else {
            val reason = detail?.take(80)?.let { redactLine(it, _state.value.token, lastOutboundText) } ?: "connection"
            set { copy(connected = false, status = "Offline: $reason") }
        }
        if (plan.sessionLoad) return
        val holdReconnect = backgroundHoldReconnect(inForeground, deviceHolding(), deviceHoldReconnectLeft)
        if (holdReconnect) deviceHoldReconnectLeft = false
        if (reconnectAfterDrop(inForeground, holdReconnect)) scheduleReconnect(quiet = alive)
    }

    private fun deviceHolding(): Boolean = System.currentTimeMillis() < deviceHoldUntilMs

    private fun extendDeviceHold() {
        deviceHoldUntilMs = System.currentTimeMillis() + DEVICE_HOLD_MS
        deviceHoldReconnectLeft = true
    }

    /** One phone action at a time. A timed-out request must not share the pid file with the next one. */
    private val deviceTurn = Mutex()

    private fun handleDevice(obj: JSONObject) {
        val akce = obj.optString("akce")
        val screen = akce == "prvky" || akce == "klepnout" || akce == "psat" || akce == "klavesa" || akce == "gesto" || akce == "cekat"
        if (akce != "stav" && akce != "prikaz" && akce != "skript" && akce != "snimek" && akce != "stahnout" && akce != "nahrat" && akce != "instalace" && !screen) return
        val id = obj.optString("id")
        if (id.isBlank()) return
        if (screen) {
            handleOvladani(obj, id)
            return
        }
        if (akce == "instalace") {
            handleInstalace(obj, id)
            return
        }
        if (akce == "stahnout" || akce == "nahrat") {
            handlePrenos(obj, id, akce)
            return
        }
        if (akce == "skript") {
            handleSkript(obj, id)
            return
        }
        if (akce == "prikaz") {
            handlePrikaz(obj, id)
            return
        }
        if (akce == "snimek") {
            handleSnimek(obj, id)
            return
        }
        val sentences = stavSentences(obj.optJSONObject("sentences")) ?: return
        val limitSeconds = obj.optInt("casSekund").takeIf { it > 0 } ?: 15
        val limitLabel = obj.optString("limitLabel").ifBlank { return }
        emitDevice(JSONObject().put("type", "device_started").put("id", id))
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            deviceTurn.withLock {
            val binder = ShizukuShell.binderState(app)
            val binderUp = binder.ping && binder.permitted
            val exec = { argv: Array<String>, timeoutMs: Long ->
                ShizukuShell.exec(app, argv, timeoutMs = timeoutMs)
            }
            val cached = binderUp && screenControlOn(System.currentTimeMillis())
            val text = runStav(
                sentences = sentences,
                limitSeconds = limitSeconds,
                limitLabel = limitLabel,
                binderUp = binderUp,
                exec = exec,
                controlOn = cached,
                context = app,
                readControl = if (cached || !binderUp) {
                    null
                } else {
                    { timeoutMs ->
                        val ok = uiDumpReadable(timeoutMs, exec)
                        screenControlRemember(ok, System.currentTimeMillis())
                        ok
                    }
                },
            )
            emitDevice(JSONObject().put("type", "device_result").put("id", id).put("text", text))
            extendDeviceHold()
            }
        }
    }

    private fun handleOvladani(obj: JSONObject, id: String) {
        val akce = obj.optString("akce")
        val limitSeconds = obj.optInt("casSekund").takeIf { it > 0 } ?: if (akce == "cekat") 10 else 30
        val waitSeconds = obj.optInt("zkouskaCekatSekund").takeIf { it > 0 } ?: 0
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            deviceTurn.withLock {
                val binder = ShizukuShell.binderState(app)
                emitDevice(JSONObject().put("type", "device_started").put("id", id))
                val run = runOvladani(
                    OvladaniRequest(
                        akce = akce,
                        binderUp = binder.ping && binder.permitted,
                        limitSeconds = limitSeconds,
                        waitSeconds = waitSeconds,
                        text = obj.optString("text"),
                        prvekId = obj.optString("prvekId"),
                        poradi = obj.optString("poradi"),
                        misto = obj.optString("misto"),
                        cil = obj.optString("cil"),
                        pole = obj.optString("pole"),
                        klavesa = obj.optString("klavesa"),
                        gesto = obj.optString("gesto"),
                        wholeTree = obj.optBoolean("celyStrom"),
                        onlyPackage = obj.optString("jenVAplikaci"),
                        shadeAllowed = obj.optBoolean("vcetneOznamovaciListy"),
                        nahradit = obj.optBoolean("nahradit"),
                    ),
                    exec = { argv, timeoutMs -> ShizukuShell.exec(app, argv, timeoutMs = timeoutMs) },
                    resolve = { packageName -> applicationLabel(app, packageName) },
                    clip = { value ->
                        val clipboard = app.getSystemService(ClipboardManager::class.java)
                        clipboard.setPrimaryClip(ClipData.newPlainText("grok", value))
                    },
                )
                emitDevice(ovladaniWire(id, run))
                extendDeviceHold()
            }
        }
    }

    private fun handleInstalace(obj: JSONObject, id: String) {
        val limitSeconds = obj.optInt("casSekund").takeIf { it > 0 } ?: 300
        val waitSeconds = obj.optInt("zkouskaCekatSekund").takeIf { it > 0 } ?: 0
        val packageId = obj.optString("packageId")
        val otevrit = obj.optBoolean("otevrit")
        val velikost = obj.optLong("velikost")
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            deviceTurn.withLock {
                val binder = ShizukuShell.binderState(app)
                val startedAt = System.nanoTime()
                emitDevice(JSONObject().put("type", "device_started").put("id", id))
                val run = runInstalace(
                    InstalaceRequest(
                        id = id,
                        binderUp = binder.ping && binder.permitted,
                        limitSeconds = limitSeconds,
                        waitSeconds = waitSeconds,
                        packageId = packageId,
                        otevrit = otevrit,
                    ),
                    io = object : InstalaceIo {
                        override fun sleep(seconds: Int, limitMs: Long): Boolean {
                            val result = ShizukuShell.exec(app, sleepArgv(seconds), timeoutMs = limitMs)
                            return result.timedOut
                        }

                        override fun download(timeoutMs: Long): InstalaceFetch {
                            val seconds = byteReadSeconds((timeoutMs / 1000L).toInt(), capAtFiveMinutes = false)
                            return try {
                                InstalaceFetch(
                                    bytes = bridge.getDeviceBytes(id, seconds, velikost, capAtFiveMinutes = false),
                                )
                            } catch (t: Throwable) {
                                val message = t.message ?: "download failed"
                                InstalaceFetch(
                                    timedOut = message.contains("timeout", ignoreCase = true),
                                    error = message,
                                )
                            }
                        }

                        override fun write(path: String, bytes: ByteArray, timeoutMs: Long): InstalaceCommand {
                            val cache = File(app.cacheDir, "grokbuild-install-$id.apk")
                            return try {
                                cache.writeBytes(bytes)
                                val result = ShizukuShell.writeFile(app, path, cache, timeoutMs)
                                InstalaceCommand(
                                    ok = result.ok && !result.timedOut,
                                    exitCode = result.exitCode,
                                    stdout = result.stdout,
                                    stderr = result.stderr,
                                    timedOut = result.timedOut,
                                )
                            } catch (t: Throwable) {
                                InstalaceCommand(ok = false, exitCode = 1, stderr = t.message ?: "write failed")
                            } finally {
                                cache.delete()
                            }
                        }

                        override fun exec(argv: Array<String>, timeoutMs: Long): InstalaceCommand {
                            val result = ShizukuShell.exec(app, argv, timeoutMs = timeoutMs)
                            return InstalaceCommand(
                                ok = result.ok && !result.timedOut,
                                exitCode = result.exitCode,
                                stdout = result.stdout,
                                stderr = result.stderr,
                                timedOut = result.timedOut,
                            )
                        }

                        override fun label(packageName: String): String? = applicationLabel(app, packageName)
                    },
                    startedAtNs = startedAt,
                )
                emitDevice(instalaceWire(id, run))
                extendDeviceHold()
            }
        }
    }

    private fun handleSnimek(obj: JSONObject, id: String) {
        val limitSeconds = obj.optInt("casSekund").takeIf { it > 0 } ?: 30
        val waitSeconds = obj.optInt("zkouskaCekatSekund").takeIf { it > 0 } ?: 0
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            deviceTurn.withLock {
                val binder = ShizukuShell.binderState(app)
                emitDevice(JSONObject().put("type", "device_started").put("id", id))
                val run = runSnimek(
                    binderUp = binder.ping && binder.permitted,
                    limitSeconds = limitSeconds,
                    waitSeconds = waitSeconds,
                    exec = { argv, timeoutMs ->
                        val shot = ShizukuShell.execBytes(app, argv, timeoutMs)
                        SnimekBytes(shot.exitCode, shot.stdout, shot.stderr, shot.timedOut)
                    },
                )
                emitDevice(snimekWire(id, run))
                extendDeviceHold()
            }
        }
    }

    private fun handlePrenos(obj: JSONObject, id: String, akce: String) {
        val download = akce == "stahnout"
        val limitSeconds = obj.optInt("casSekund").takeIf { it > 0 } ?: 300
        val waitSeconds = obj.optInt("zkouskaCekatSekund").takeIf { it > 0 } ?: 0
        val maxBytes = obj.optLong("maxBytes")
        val blocked = blockedExt(obj.optJSONArray("blockedExt"))
        val cesta = obj.optString("cesta")
        val slozka = obj.optString("slozka")
        val jmeno = obj.optString("jmeno").ifBlank { baseName(cesta) }
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            deviceTurn.withLock {
                val binder = ShizukuShell.binderState(app)
                emitDevice(JSONObject().put("type", "device_started").put("id", id))
                val limitMs = limitSeconds.coerceAtLeast(1) * 1000L
                val io = shellTransfer(
                    limitMs = limitMs,
                    exec = { argv, timeout ->
                        val result = ShizukuShell.exec(app, argv, timeoutMs = timeout)
                        ShellText(result.stdout, result.timedOut, result.ok)
                    },
                    readBytes = { argv, timeout ->
                        val result = ShizukuShell.execBytes(app, argv, timeout)
                        ShellBytes(result.stdout, result.timedOut, result.ok)
                    },
                    writeBytes = { path, bytes, timeout ->
                        val cache = File(app.cacheDir, "grokbuild-prenos-$id.part")
                        try {
                            cache.writeBytes(bytes)
                            val result = ShizukuShell.writeFile(app, path, cache, timeout)
                            WriteResult(
                                ok = result.ok && !result.timedOut,
                                timedOut = result.timedOut,
                                startedDest = false,
                            )
                        } finally {
                            cache.delete()
                        }
                    },
                    sendBytes = { bytes ->
                        try {
                            bridge.putDeviceBytes(id, bytes, limitSeconds)
                            true
                        } catch (_: Throwable) {
                            false
                        }
                    },
                    receiveBytes = { max ->
                        try {
                            IoBytes(bytes = bridge.getDeviceBytes(id, limitSeconds, max))
                        } catch (_: DeviceBytesTooBig) {
                            IoBytes(tooBig = true)
                        } catch (t: Throwable) {
                            IoBytes(timedOut = t.message?.contains("timeout", ignoreCase = true) == true)
                        }
                    },
                    mkdir = { path, timeout ->
                        val result = ShizukuShell.exec(app, mkdirArgv(path), timeoutMs = timeout)
                        result.ok && !result.timedOut
                    },
                )
                val run = transfer(
                    SouborRequest(
                        download = download,
                        binderUp = binder.ping && binder.permitted,
                        limitSeconds = limitSeconds,
                        waitSeconds = waitSeconds,
                        maxBytes = maxBytes,
                        blockedExt = blocked,
                        phonePath = cesta,
                        fileName = jmeno,
                        folderPath = slozka,
                    ),
                    io,
                )
                emitDevice(souborWire(id, run))
                extendDeviceHold()
            }
        }
    }

    private fun blockedExt(array: JSONArray?): Set<String> {
        if (array == null) return emptySet()
        val out = LinkedHashSet<String>()
        for (i in 0 until array.length()) {
            val ext = array.optString(i).trim()
            if (ext.isNotEmpty()) out.add(ext)
        }
        return out
    }

    private fun handlePrikaz(obj: JSONObject, id: String) {
        val sentences = prikazSentences(obj.optJSONObject("sentences")) ?: return
        val limitSeconds = obj.optInt("casSekund").takeIf { it > 0 } ?: 60
        val limitLabel = obj.optString("limitLabel").ifBlank { return }
        val command = obj.optString("text")
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            deviceTurn.withLock {
            emitDevice(JSONObject().put("type", "device_started").put("id", id))
            ShizukuShell.prepareOrderCapture(app)
            val binder = ShizukuShell.binderState(app)
            val run = runPrikaz(
                sentences = sentences,
                text = command,
                limitSeconds = limitSeconds,
                limitLabel = limitLabel,
                binderUp = binder.ping && binder.permitted,
                onStart = { emitDevice(JSONObject().put("type", "device_started").put("id", id)) },
                exec = { argv, timeoutMs, cwd ->
                    ShizukuShell.exec(
                        app,
                        argv,
                        timeoutMs = timeoutMs,
                        beforeKill = { ShizukuShell.killCommandGroup() },
                        cwd = cwd,
                        captureOrder = true,
                    )
                },
                stopGroup = { ShizukuShell.killCommandGroup() },
            )
            emitDevice(prikazWire(id, run))
            extendDeviceHold()
            }
        }
    }

    private fun handleSkript(obj: JSONObject, id: String) {
        val sentences = skriptSentences(obj.optJSONObject("sentences")) ?: return
        val limitSeconds = obj.optInt("casSekund").takeIf { it > 0 } ?: 60
        val limitLabel = obj.optString("limitLabel").ifBlank { return }
        val text = obj.optString("text")
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            deviceTurn.withLock {
            emitDevice(JSONObject().put("type", "device_started").put("id", id))
            ShizukuShell.prepareOrderCapture(app)
            val binder = ShizukuShell.binderState(app)
            val run = runSkript(
                sentences = sentences,
                text = text,
                limitSeconds = limitSeconds,
                limitLabel = limitLabel,
                binderUp = binder.ping && binder.permitted,
                onStart = { emitDevice(JSONObject().put("type", "device_started").put("id", id)) },
                exec = { argv, timeoutMs, stdin, cwd ->
                    val group = cwd != null
                    ShizukuShell.exec(
                        app,
                        argv,
                        stdin = stdin,
                        timeoutMs = timeoutMs,
                        beforeKill = { if (group) ShizukuShell.killCommandGroup() },
                        cwd = cwd,
                        captureOrder = group,
                        readOrder = false,
                    )
                },
                stopGroup = { ShizukuShell.killCommandGroup() },
                workId = id,
                strict = obj.optBoolean("strict"),
                stage = File(app.cacheDir, "grokbuild-phone-agent.sh"),
            )
            emitDevice(skriptWire(id, run))
            extendDeviceHold()
            }
        }
    }

    private fun emitDevice(obj: JSONObject) {
        note(infoLogLine(connGen, obj.optString("type"), "", _state.value.token))
        bridge.send(ws, obj)
    }

    private fun scheduleReconnect(quiet: Boolean = false) {
        reconnect?.cancel()
        reconnect = viewModelScope.launch {
            delay(2000)
            if (isActive) connect(quiet = quiet)
        }
    }

    private fun handleWs(text: String) {
        val obj = JSONObject(text)
        note(incomingLogLine(connGen, obj.optString("type"), obj.optString("sessionId")))
        when (obj.optString("type")) {
            "device" -> handleDevice(obj)
            "hello" -> {
                acceptedWaitIds = emptySet()
                val cmds = obj.optJSONArray("commands") ?: JSONArray()
                val list = (0 until cmds.length()).mapNotNull { i ->
                    val c = cmds.optJSONObject(i) ?: return@mapNotNull null
                    SlashCommand(c.optString("name"), c.optString("hint"))
                }
                val announced = if (obj.has("contextWindow")) obj.optLong("contextWindow") else 0L
                set {
                    copy(
                        commands = list,
                        connected = true,
                        compactAt = if (obj.has("compactAt")) obj.optInt("compactAt") else compactAt,
                        contextWindow = if (screen is Screen.Chat && contextWindow > 0) contextWindow
                        else if (announced > 0) announced
                        else contextWindow,
                        forkAvailable = if (obj.has("forkAvailable")) obj.optBoolean("forkAvailable") else forkAvailable,
                        rewindAvailable = if (obj.has("rewindAvailable")) obj.optBoolean("rewindAvailable") else rewindAvailable,
                        waitingRev = -1,
                    )
                }
                applyModelState(obj.optJSONObject("modelState"))
                applySubscription(obj)
                requestContext()
            }
            "usage" -> applySubscription(obj)
            "models" -> applyModelState(obj.optJSONObject("modelState"))
            "config_applied" -> {
                val sid = obj.optString("sessionId")
                val open = _state.value.screen as? Screen.Chat
                if (open != null && sid.isNotBlank() && open.sessionId != sid) return
                val configId = obj.optString("configId")
                val value = obj.optString("value")
                val nextWindow = if (configId == "context_window") {
                    value.toLongOrNull()?.takeIf { it > 0 } ?: _state.value.contextWindow
                } else {
                    _state.value.contextWindow
                }
                val used = _state.value.contextUsed
                val nextPercent = if (configId == "context_window" && nextWindow > 0 && used > 0) {
                    ((used * 100) / nextWindow).toInt()
                } else {
                    _state.value.contextPercent
                }
                set {
                    copy(
                        currentModel = if (configId == "model") value else currentModel,
                        currentEffort = if (configId == "reasoning_effort") value else currentEffort,
                        contextWindow = nextWindow,
                        contextPercent = nextPercent,
                        configNotice = "",
                    )
                }
                if (configId == "context_window") requestContext()
            }
            "fork_created" -> {
                set { copy(forkNotice = "", forkAvailable = true) }
                refreshSessions()
            }
            "fork_unavailable" -> set { copy(forkAvailable = false, forkNotice = "") }
            "fork_error" -> {
                val message = obj.optString("message").ifBlank { "Fork failed" }
                set { copy(forkNotice = message) }
            }
            "rewind_done" -> {
                val sid = obj.optString("sessionId")
                val open = _state.value.screen as? Screen.Chat
                if (open != null && sid.isNotBlank() && open.sessionId != sid) return
                set { copy(rewindNotice = "") }
                resyncChat(replace = true)
            }
            "rewind_unavailable" -> set { copy(rewindAvailable = false, rewindNotice = "") }
            "rewind_error" -> {
                val sid = obj.optString("sessionId")
                val open = _state.value.screen as? Screen.Chat
                if (open != null && sid.isNotBlank() && open.sessionId != sid) return
                val message = obj.optString("message").ifBlank { "Rewind failed" }
                set { copy(rewindNotice = message) }
            }
            "config_error" -> {
                val sid = obj.optString("sessionId")
                val open = _state.value.screen as? Screen.Chat
                if (open != null && sid.isNotBlank() && open.sessionId != sid) return
                val message = obj.optString("message").ifBlank { "Switch failed" }
                set { copy(configNotice = message) }
            }
            "history" -> {
                val arr = obj.optJSONArray("items") ?: JSONArray()
                val items = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { historyItem(it) }
                }
                ignoreUpdates = true
                val compactingNow = items.compactingFromHistory()
                val plan = planView(obj.optJSONArray("plan"), obj.optJSONObject("planMode"))
                val announced = obj.optString("sessionId")
                val openChat = _state.value.screen as? Screen.Chat
                val forOpen = openChat != null && (announced.isBlank() || announced == openChat.sessionId)
                val sid = announced.ifBlank { openChat?.sessionId.orEmpty() }
                val shown = planUi(sid, plan.lines, plan.state, plan.awaiting)
                val rowListed = _state.value.sessions.any { it.id == sid }
                val rowWorking = _state.value.sessions.any { it.id == sid && it.working }
                set {
                    copy(
                        chat = items,
                        busy = if (!forOpen) {
                            busy
                        } else {
                            chatBusyFromSnapshot(
                                chatTurnLive(sid, openTurns, rowListed, rowWorking),
                                stopping,
                                waiting.isNotEmpty(),
                            )
                        },
                        compacting = compactingNow,
                        sessionTotal = obj.str("sessionTotal").ifBlank { MISSING_USAGE },
                        planLines = shown.lines,
                        planState = shown.state,
                        planAwaiting = shown.awaiting,
                        planAcpId = shown.acpId,
                        onDesktop = if (forOpen) obj.optBoolean("otherWindow") else onDesktop,
                        leaderShared = if (forOpen) obj.optBoolean("leaderShared") else leaderShared,
                        sessions = sessionsWithCompact(sessions, sid, compactingNow),
                    )
                }
                val turns = obj.optJSONArray("turnUpdates") ?: JSONArray()
                replaceTurnBuffer(turns)
                offerBar(turns, obj.optString("updatedAt"), obj.optBoolean("otherWindow"))
                val open = _state.value.screen as? Screen.Chat
                if (open != null && (announced.isBlank() || announced == open.sessionId)) {
                    noteHistoryAutoSpeak(open.sessionId, items)
                }
            }
            "permission" -> {
                if (!_state.value.askWriteShell) return
                val sid = obj.optString("sessionId")
                val chat = _state.value.screen as? Screen.Chat
                if (chat != null && sid.isNotBlank() && chat.sessionId != sid) return
                val arr = obj.optJSONArray("options") ?: JSONArray()
                val options = ArrayList<PermissionOption>(arr.length())
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val optionId = item.optString("optionId").trim()
                    if (optionId.isEmpty()) continue
                    options += PermissionOption(optionId, item.optString("name").ifBlank { optionId })
                }
                if (options.isEmpty()) return
                set {
                    copy(
                        permission = PermissionRequest(
                            acpId = obj.opt("acpId")?.toString().orEmpty(),
                            title = obj.optString("title"),
                            options = options,
                        ),
                    )
                }
            }
            "permission_clear" -> set { copy(permission = null) }
            "update_progress" -> {
                if (!_state.value.updateBusy) return
                noteUpdateProgress(
                    obj.optDouble("fraction", 0.0).toFloat(),
                    obj.optString("label"),
                    obj.optString("phase"),
                )
            }
            "plan_approval" -> {
                val sid = obj.optString("sessionId")
                val acpId = obj.opt("acpId")?.toString().orEmpty()
                if (sid.isBlank() || acpId.isBlank()) return
                planWaits = planWaits + (sid to acpId)
                if (sid in planHolds) {
                    planHolds = releasePlanBox(planHolds, sid)
                    prefs.savePlanHolds(planHolds)
                }
                val chat = _state.value.screen as? Screen.Chat ?: return
                if (chat.sessionId != sid) return
                set { copy(planAwaiting = true, planAcpId = acpId) }
            }
            "plan_approval_clear" -> {
                val sid = obj.optString("sessionId")
                if (sid.isBlank()) return
                planWaits = planWaits - sid
                val chat = _state.value.screen as? Screen.Chat ?: return
                if (chat.sessionId != sid || _state.value.planAcpId.isBlank()) return
                set { copy(planAcpId = "") }
            }
            "plan_mode" -> {
                val sid = obj.optString("sessionId")
                val chat = _state.value.screen as? Screen.Chat ?: return
                if (sid.isNotBlank() && chat.sessionId != sid) return
                val plan = planView(null, obj.optJSONObject("planMode"))
                val shown = planUi(chat.sessionId, _state.value.planLines, plan.state, plan.awaiting)
                set {
                    copy(
                        planState = shown.state,
                        planAwaiting = shown.awaiting,
                        planAcpId = shown.acpId,
                    )
                }
            }
            "ready" -> {
                ignoreUpdates = false
                val id = obj.optString("sessionId")
                val cwd = obj.optString("cwd")
                val mode = obj.optString("mode")
                val carried = if (mode == "new") carryPrompt.trim() else ""
                if (carried.isNotEmpty()) carryPrompt = ""
                val title = if (mode == "new") "New session" else _state.value.let {
                    (it.screen as? Screen.Chat)?.title ?: "Session"
                }
                set {
                    val nextChat = if (mode == "new") emptyList() else chat
                    val same = (screen as? Screen.Chat)?.sessionId == id
                    val listed = sessions.any { it.id == id }
                    val live = mode != "new" && chatTurnLive(
                        id,
                        openTurns,
                        listed,
                        sessions.any { it.id == id && it.working },
                    )
                    copy(
                        screen = Screen.Chat(id, cwd, title),
                        busy = if (mode == "new") false else chatBusyFromSnapshot(live, stopping, waiting.isNotEmpty()),
                        error = null,
                        chat = nextChat,
                        draft = when {
                            carried.isNotEmpty() -> carried
                            same -> draft
                            else -> sessionDraft(sessionDrafts, id)
                        },
                        onDesktop = if (mode == "new") false else onDesktop,
                        leaderShared = if (mode == "new") false else leaderShared,
                        desktopAsk = if (carried.isNotEmpty()) "" else desktopAsk,
                        contextUsed = if (mode == "new") 0 else contextUsed,
                        contextPercent = if (mode == "new") 0 else contextPercent,
                    )
                }
                refreshSessions()
                if (carried.isNotEmpty()) send()
            }
            "update" -> {
                val update = obj.optJSONObject("update") ?: return
                val kindEarly = update.optString("sessionUpdate")
                val sid = obj.optString("sessionId")
                if (kindEarly == "auto_compact_started" || kindEarly == "auto_compact_completed") {
                    set {
                        copy(
                            sessions = sessionsWithCompact(
                                sessions,
                                sid,
                                kindEarly == "auto_compact_started",
                            ),
                        )
                    }
                }
                if (ignoreUpdates) return
                if (kindEarly == "auto_compact_started" || kindEarly == "auto_compact_completed") {
                    val before = if (update.has("tokens_before")) update.optLong("tokens_before") else null
                    val after = if (update.has("tokens_after")) update.optLong("tokens_after") else null
                    val phase = if (kindEarly == "auto_compact_started") "started" else "completed"
                    note(compactLogLine(connGen, phase, before, after))
                }
                val at = obj.optString("at").ifBlank { bubbleNow() }
                val chat = _state.value.screen as? Screen.Chat ?: return
                if (sid.isNotBlank() && chat.sessionId != sid) return
                if (kindEarly == "agent_message_chunk") {
                    armAutoSpeak(chat.sessionId, _state.value.chat, force = false)
                }
                noteTurnUpdate(update)
                val items = _state.value.chat.toMutableList()
                val acceptedQueue = if (kindEarly == "user_message_chunk") {
                    synchronized(outgoingEcho) {
                        placeLiveUserChunk(items, acpChunkText(update), outgoingEcho, at)
                    }
                } else {
                    applyAcpUpdate(items, update, at)
                    null
                }
                val delivered = acceptWaitingText(_state.value.waiting, acceptedQueue, acceptedWaitIds)
                if (delivered != null) acceptedWaitIds = delivered.accepted
                val waitingNow = delivered?.items ?: _state.value.waiting
                val meta = update.optJSONObject("_meta")
                val liveTokens = meta?.optLong("totalTokens") ?: 0L
                val kind = update.optString("sessionUpdate")
                val window = _state.value.contextWindow
                val livePct = if (liveTokens > 0 && window > 0) {
                    ((liveTokens * 100) / window).toInt()
                } else {
                    _state.value.contextPercent
                }
                if (kind == "auto_compact_started") {
                    val used = update.optLong("tokens_used")
                    val announced = update.optLong("context_window")
                    val window = if (announced > 0) announced else _state.value.contextWindow
                    val pct = update.optInt("percentage")
                    val live = turnIsLive(sid.ifBlank { chat.sessionId })
                    set {
                        copy(
                            chat = items.toList(),
                            waiting = waitingNow,
                            busy = chatBusyAfterUpdate(live, commandUpdate = false, itemsLookActive = true, queued = waitingNow.isNotEmpty()),
                            compacting = true,
                            contextUsed = if (used > 0) used else contextUsed,
                            contextWindow = window,
                            contextPercent = if (pct > 0) pct else if (window > 0 && used > 0) {
                                ((used * 100) / window).toInt()
                            } else {
                                contextPercent
                            },
                        )
                    }
                    return
                }
                if (kind == "auto_compact_completed") {
                    val after = update.optLong("tokens_after")
                    val window = _state.value.contextWindow
                    val live = turnIsLive(sid.ifBlank { chat.sessionId })
                    set {
                        copy(
                            chat = items.toList(),
                            waiting = waitingNow,
                            compacting = false,
                            busy = chatBusyAfterUpdate(live, commandUpdate = false, itemsLookActive = true, queued = waitingNow.isNotEmpty()),
                            contextUsed = if (after > 0) after else contextUsed,
                            contextPercent = if (window > 0 && after > 0) {
                                ((after * 100) / window).toInt()
                            } else {
                                contextPercent
                            },
                        )
                    }
                    resyncChat(replace = true)
                    return
                }
                val commandUpdate = kind == "available_commands" || kind == "available_commands_update"
                if (commandUpdate) finishStreaming(items)
                val live = turnIsLive(sid.ifBlank { chat.sessionId })
                val stillBusy = chatBusyAfterUpdate(
                    live,
                    commandUpdate,
                    items.turnLooksActive(),
                    waitingNow.isNotEmpty(),
                )
                val nextPlan = if (kind == "plan") planView(update.optJSONArray("entries"), null).lines else null
                set {
                    copy(
                        chat = items.toList(),
                        waiting = waitingNow,
                        busy = stillBusy,
                        contextUsed = if (liveTokens > 0) liveTokens else contextUsed,
                        contextPercent = livePct,
                        planLines = nextPlan ?: planLines,
                    )
                }
                maybeAutoSpeak(chat.sessionId, items, stopped = false, tailOpen = assistantTailOpen(items), finish = false)
            }
            "turn_start" -> {
                turnStartedAt = System.currentTimeMillis()
                note(turnLogLine(connGen, "start", turnStartedAt, -1))
                val sid = obj.optString("sessionId")
                rememberTurn(sid.ifBlank { (_state.value.screen as? Screen.Chat)?.sessionId.orEmpty() })
                set { copy(sessions = sessionsWithWork(sessions, sid, true)) }
                if (!inForeground) ListenService.start(getApplication())
                val chat = _state.value.screen as? Screen.Chat ?: return
                if (sid.isNotBlank() && chat.sessionId != sid) return
                armAutoSpeak(chat.sessionId, _state.value.chat, force = true)
                set { copy(busy = true, stopping = false) }
            }
            "turn_end" -> {
                val sid = obj.optString("sessionId")
                val stopped = obj.optBoolean("stopped")
                val queueLeft = obj.optInt("queueLeft", 0)
                forgetTurn(sid)
                set {
                    copy(
                        sessions = sessionsWithCompact(sessionsWithWork(sessions, sid, false), sid, false),
                    )
                }
                val chat = _state.value.screen as? Screen.Chat
                if (chat != null && sid.isNotBlank() && chat.sessionId != sid) {
                    onTurnFinished(sid, stopped, queueLeft)
                    refreshSessions()
                    return
                }
                val items = _state.value.chat.toMutableList()
                note(turnLogLine(connGen, "end", turnStartedAt, System.currentTimeMillis() - turnStartedAt))
                if (stopped) items.markTurnCancelled()
                appendSystemOnce(items, obj.optString("notice").ifBlank { stopNotice(obj.optString("stop")) })
                attachTurnFooter(items, turnFooterFrom(obj))
                finishStreaming(items)
                set {
                    copy(
                        chat = items.toList(),
                        busy = false,
                        compacting = false,
                        stopping = false,
                    )
                }
                if (chat != null) maybeAutoSpeak(chat.sessionId, items, stopped, tailOpen = false, finish = true)
                else clearAutoSpeak()
                onTurnFinished(sid, stopped, queueLeft)
                refreshSessions()
            }
            "prompt_queued" -> {
                val sid = obj.optString("sessionId")
                val chat = _state.value.screen as? Screen.Chat ?: return
                if (sid.isNotBlank() && chat.sessionId != sid) return
                val rev = if (obj.has("queueRev")) obj.optInt("queueRev") else -1
                val queue = takeQueue(rev, waitingFromQueued(obj.optJSONArray("items"))) ?: return
                set {
                    copy(
                        waiting = queue.items,
                        waitingRev = queue.rev,
                        busy = if (queue.items.isNotEmpty()) true else busy,
                    )
                }
            }
            "stopping" -> {
                val sid = obj.optString("sessionId")
                val chat = _state.value.screen as? Screen.Chat ?: return
                if (sid.isNotBlank() && chat.sessionId != sid) return
                set { copy(stopping = true, busy = true, error = null) }
            }
            "turn_replaced" -> {
                val sid = obj.optString("sessionId")
                rememberTurn(sid.ifBlank { (_state.value.screen as? Screen.Chat)?.sessionId.orEmpty() })
                val chat = _state.value.screen as? Screen.Chat
                if (chat != null && sid.isNotBlank() && chat.sessionId != sid) return
                val items = _state.value.chat.toMutableList()
                items.markTurnCancelled()
                clearAutoSpeak()
                set { copy(chat = items.toList(), busy = true, error = null) }
            }
            "context" -> {
                val sid = obj.optString("sessionId")
                val chat = _state.value.screen as? Screen.Chat ?: return
                if (sid.isNotBlank() && chat.sessionId != sid) return
                val used = obj.optLong("used")
                val window = obj.optLong("window").let { if (it > 0) it else _state.value.contextWindow }
                val percent = if (obj.has("percent")) obj.optInt("percent") else
                    if (window > 0) ((used * 100) / window).toInt() else 0
                val queue = if (obj.has("queueRev")) {
                    takeQueue(obj.optInt("queueRev"), waitingFromQueued(obj.optJSONArray("waiting")))
                } else {
                    null
                }
                set {
                    copy(
                        contextUsed = used,
                        contextWindow = window,
                        contextPercent = percent,
                        compactAt = if (obj.has("compactAt")) obj.optInt("compactAt") else compactAt,
                        compactionCount = if (obj.has("compactionCount")) obj.optInt("compactionCount") else compactionCount,
                        waiting = queue?.items ?: waiting,
                        waitingRev = queue?.rev ?: waitingRev,
                    )
                }
            }
            "error" -> {
                val sid = obj.optString("sessionId")
                val open = _state.value.screen as? Screen.Chat
                if (open != null && sid.isNotBlank() && open.sessionId != sid) return
                forgetTurn(sid)
                val message = turnErrorText(obj.optString("message"))
                val carried = carryPrompt.trim()
                if (carried.isNotEmpty()) {
                    carryPrompt = ""
                    val where = _state.value.screen as? Screen.Chat
                    if (where != null) rememberDraft(where.sessionId, carried)
                    val refusal = isDesktopRefusal(message)
                    val items = _state.value.chat.toMutableList()
                    if (message.isNotBlank() && where != null && !refusal) {
                        items += ChatItem.System(message, at = bubbleNow())
                    }
                    set {
                        copy(
                            chat = if (where != null && message.isNotBlank() && !refusal) items.toList() else chat,
                            draft = if (where != null) carried else draft,
                            busy = false,
                            compacting = false,
                            stopping = false,
                            onDesktop = if (refusal) true else onDesktop,
                            leaderShared = if (refusal) false else leaderShared,
                            desktopAsk = if (refusal) carried else "",
                            error = null,
                            status = connectionStatusAfterError(connected, host),
                        )
                    }
                    return
                }
                if (_state.value.stopping) {
                    set { copy(busy = false, stopping = false, compacting = false, waiting = emptyList(), error = null) }
                    return
                }
                if (open != null && isDesktopRefusal(message)) {
                    val pending = synchronized(outgoingEcho) { outgoingEcho.lastOrNull().orEmpty() }
                    val shown = if (pending.isBlank()) {
                        _state.value.chat
                    } else {
                        synchronized(outgoingEcho) { dropOutgoingUser(_state.value.chat, outgoingEcho, pending) }
                    }
                    if (pending.isNotBlank()) rememberDraft(open.sessionId, pending)
                    set {
                        copy(
                            chat = shown,
                            draft = if (pending.isNotBlank()) pending else draft,
                            onDesktop = true,
                            leaderShared = false,
                            desktopAsk = if (pending.isNotBlank()) pending else desktopAsk,
                            busy = false,
                            compacting = false,
                            stopping = false,
                            error = null,
                            status = connectionStatusAfterError(connected, host),
                        )
                    }
                    return
                }
                if (_state.value.screen is Screen.NewSession && message.isNotBlank()) {
                    set {
                        copy(
                            busy = false,
                            compacting = false,
                            stopping = false,
                            folderNotice = message,
                            folderFailed = true,
                            error = null,
                            status = connectionStatusAfterError(connected, host),
                        )
                    }
                    return
                }
                val items = _state.value.chat.toMutableList()
                if (message.isNotBlank() && open != null) items += ChatItem.System(message, at = bubbleNow())
                set {
                    copy(
                        chat = if (open != null) items.toList() else chat,
                        busy = false,
                        compacting = false,
                        error = null,
                        status = connectionStatusAfterError(connected, host),
                    )
                }
            }
            "cancelled" -> {
                val sid = obj.optString("sessionId")
                forgetTurn(sid)
                set {
                    copy(
                        sessions = sessionsWithCompact(sessionsWithWork(sessions, sid, false), sid, false),
                    )
                }
                val chat = _state.value.screen as? Screen.Chat
                if (chat != null && sid.isNotBlank() && chat.sessionId != sid) {
                    refreshSessions()
                    return
                }
                val items = _state.value.chat.toMutableList()
                items.markTurnCancelled()
                appendSystemOnce(items, obj.optString("notice").ifBlank { stopNotice(obj.optString("stop")) })
                clearAutoSpeak()
                set {
                    copy(
                        chat = items.toList(),
                        busy = false,
                        compacting = false,
                        stopping = false,
                        waiting = emptyList(),
                    )
                }
            }
        }
    }

    private fun rememberTurn(sessionId: String) {
        if (sessionId.isNotBlank()) openTurns.add(sessionId)
    }

    private fun forgetTurn(sessionId: String) {
        if (sessionId.isNotBlank()) {
            openTurns.remove(sessionId)
            return
        }
        val open = (_state.value.screen as? Screen.Chat)?.sessionId.orEmpty()
        if (open.isNotBlank()) openTurns.remove(open)
    }

    private fun turnIsLive(sessionId: String): Boolean {
        if (sessionId.isBlank()) return false
        val row = _state.value.sessions.firstOrNull { it.id == sessionId }
        return chatTurnLive(sessionId, openTurns, listed = row != null, listedWorking = row?.working == true)
    }

    fun refreshSessions() {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { bridge.sessions() }
            }.onSuccess { list ->
                val idle = list.asSequence().filter { !it.working }.map { it.id }.toSet()
                val dropped = openTurns.filter { it in idle }.toSet()
                openTurns.removeAll(dropped)
                val pending = pendingTaskSession
                val pendingRow = if (pending.isBlank()) null else list.firstOrNull { it.id == pending }
                if (pending.isNotBlank()) pendingTaskSession = ""
                set {
                    val chat = screen as? Screen.Chat
                    val row = if (chat == null) null else list.firstOrNull { it.id == chat.sessionId }
                    val dropBusy = chat != null && chat.sessionId in dropped && !stopping
                    copy(
                        sessions = orderSessions(sessionsKeepingCompact(sessions, list)),
                        error = null,
                        onDesktop = if (row != null && !row.active) false else onDesktop,
                        leaderShared = if (row != null && !row.active) false else leaderShared,
                        busy = if (dropBusy) false else busy,
                    )
                }
                if (pendingRow != null) resume(pendingRow)
                else if (pending.isNotBlank()) openSessions()
            }.onFailure { e ->
                set { copy(error = e.message) }
            }
        }
    }

    /** Writes generated_title and title_is_manual. Does not open the chat or load the session. */
    fun renameSession(id: String, title: String) {
        val next = title.trim()
        if (next.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { bridge.renameSession(id, next) }
            }.onSuccess {
                refreshSessions()
            }.onFailure { e ->
                set { copy(error = e.message) }
            }
        }
    }

    /** Rewinds through the rewind family. Does not send a slash rewind or undo. */
    fun rewindSession(sessionId: String, cwd: String) {
        val call = rewindCall(sessionId)
        if (!call.method.startsWith("rewind/") || call.isRewindPrompt()) return
        emit(
            ws,
            JSONObject()
                .put("type", "rewind")
                .put("sessionId", call.sessionId)
                .put("cwd", cwd)
                .put("requestId", (++req).toString()),
        )
    }

    /** Forks through x.ai/session/fork. Does not send /fork or open the chat. */
    fun forkSession(sessionId: String, cwd: String, choice: String) {
        val call = forkCall(sessionId, choice)
        if (call.method != "x.ai/session/fork" || call.isPrompt()) return
        emit(
            ws,
            JSONObject()
                .put("type", "fork")
                .put("sessionId", call.sessionId)
                .put("cwd", cwd)
                .put("choice", call.choice)
                .put("requestId", (++req).toString()),
        )
    }

    /** Removes the session directory only when confirm is true. */
    fun deleteSession(id: String, confirm: Boolean) {
        if (!confirm) return
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { bridge.deleteSession(id, confirm = true) }
            }.onSuccess {
                rememberDraft(id, "")
                storeArchived(archivedAfterOpen(_state.value.archivedIds, id))
                val open = _state.value.screen as? Screen.Chat
                if (open?.sessionId == id) openSessions() else refreshSessions()
            }.onFailure { e ->
                set { copy(error = e.message) }
            }
        }
    }

    /**
     * Reload chat from disk history. Used after the app returns from background:
     * WS `turn_end` / final assistant chunks are often dropped while Android freezes
     * the process, so the UI stays on "Grok is working" until the user re-opens the session.
     * HTTP only — do not ACP session/load (that would fight a still-running agent).
     * A finished bridge turn stays idle even when a tool in the snapshot is still pending.
     */
    fun resyncChat(replace: Boolean = false) {
        val chat = _state.value.screen as? Screen.Chat ?: return
        requestContext()
        val sid = chat.sessionId
        val cwd = chat.cwd
        val gen = ++historyGen
        viewModelScope.launch {
            val snap = runCatching {
                withContext(Dispatchers.IO) { bridge.history(sid, cwd) }
            }.getOrElse { return@launch }
            if (gen != historyGen) return@launch
            val current = _state.value.screen as? Screen.Chat ?: return@launch
            if (current.sessionId != sid) return@launch
            ignoreUpdates = false
            val still = _state.value
            val picked = if (replace) snap.items else mergeFetchedChat(still.chat, snap.items)
            val merged = retainOutgoingTail(picked, still.chat)
            val compactingNow = merged.compactingFromHistory()
            val shown = planUi(sid, snap.planLines, snap.planState, snap.planAwaiting)
            val queue = takeQueue(snap.queueRev, snap.waiting)
            set {
                val row = sessions.firstOrNull { it.id == sid }
                if (row != null && !row.working) openTurns.remove(sid)
                val live = chatTurnLive(sid, openTurns, listed = row != null, listedWorking = row?.working == true)
                val nextWaiting = queue?.items ?: waiting
                copy(
                    chat = merged,
                    compacting = if (replace) still.compacting else compactingNow || still.compacting,
                    stopping = still.stopping,
                    waiting = nextWaiting,
                    waitingRev = queue?.rev ?: still.waitingRev,
                    busy = chatBusyFromSnapshot(live, still.stopping, nextWaiting.isNotEmpty()),
                    sessionTotal = snap.sessionTotal.ifBlank { MISSING_USAGE },
                    planLines = shown.lines,
                    planState = shown.state,
                    planAwaiting = shown.awaiting,
                    planAcpId = shown.acpId,
                    onDesktop = snap.otherWindow,
                    leaderShared = snap.leaderShared,
                    sessions = sessionsWithCompact(sessions, sid, compactingNow || still.compacting),
                )
            }
            replaceTurnBuffer(snap.turnUpdates)
            val stamp = snap.updatedAt.ifBlank {
                still.sessions.firstOrNull { it.id == sid }?.updatedAt.orEmpty()
            }
            offerBar(snap.turnUpdates, stamp, snap.otherWindow)
            noteHistoryAutoSpeak(sid, merged)
        }
    }

    /** Disk read of the open session's model window. Does not ACP session/load. */
    private fun requestContext() {
        val chat = _state.value.screen as? Screen.Chat ?: return
        val id = (++req).toString()
        emit(
            ws,
            JSONObject()
                .put("type", "context")
                .put("sessionId", chat.sessionId)
                .put("cwd", chat.cwd)
                .put("requestId", id),
        )
    }

    fun onAppForeground() {
        inForeground = true
        ListenService.stop(getApplication())
        refreshNotificationGrant()
        if (!_state.value.connected && ws == null) connect()
        refreshSessions()
        resyncChat()
    }

    fun onAppBackground() {
        inForeground = false
        reconnect?.cancel()
        if (sessionsNeedListener()) ListenService.start(getApplication())
    }

    fun refreshNotificationGrant() {
        val granted = notificationsAllowed(getApplication())
        if (_state.value.notificationsGranted == granted) return
        set { copy(notificationsGranted = granted) }
    }

    /** True when this open should show the system notification dialog. */
    fun consumeNotificationPrompt(sdk: Int): Boolean {
        if (!askNotificationPermission(sdk, notificationsAllowed(getApplication()), prefs.notificationAsked)) {
            return false
        }
        prefs.notificationAsked = true
        return true
    }

    fun markNotificationAsked() {
        prefs.notificationAsked = true
    }

    /** Opens the session named by the completion notification, or the list when several finished. */
    fun openTaskNotice(sessionId: String) {
        if (sessionId.isBlank()) {
            pendingTaskSession = ""
            openSessions()
            return
        }
        val row = _state.value.sessions.firstOrNull { it.id == sessionId }
        if (row != null) {
            pendingTaskSession = ""
            resume(row)
            return
        }
        pendingTaskSession = sessionId
        refreshSessions()
    }

    private fun sessionsNeedListener(): Boolean {
        val state = _state.value
        val sessionBusy = openTurns.isNotEmpty() ||
            state.busy ||
            state.waiting.isNotEmpty() ||
            state.sessions.any { it.working }
        return listenerNeeded(sessionBusy, deviceHolding())
    }

    private fun onTurnFinished(sessionId: String, stopped: Boolean, queueLeft: Int) {
        if (taskDone(stopped, queueLeft)) publishTaskNotice(sessionId)
        if (inForeground) {
            ListenService.stop(getApplication())
            return
        }
        val others = openTurns.isNotEmpty() ||
            _state.value.sessions.any { it.working && it.id != sessionId }
        if (keepListener(queueLeft, others, deviceHolding())) ListenService.start(getApplication())
        else ListenService.stop(getApplication())
    }

    private fun publishTaskNotice(sessionId: String) {
        if (sessionId.isBlank()) return
        val state = _state.value
        val open = state.screen as? Screen.Chat
        if (!showTaskNotice(inForeground, open?.sessionId, sessionId)) return
        val listed = state.sessions.firstOrNull { it.id == sessionId }?.title.orEmpty()
        val title = listed.trim().ifBlank {
            if (open != null && open.sessionId == sessionId) open.title else ""
        }
        val detail = if (open?.sessionId == sessionId) assistantSnippet(state.chat) else ""
        TaskAlerts.post(getApplication(), TaskNotice(sessionId, title, detail))
    }

    /** Android or Grok. A failed Grok read still uses Android for that text. */
    fun setSpeechEngine(raw: String) {
        val id = speechEngineId(raw)
        if (id == _state.value.speechEngine) return
        prefs.speechEngine = id
        TtsManager.stop()
        bindSpeech(id)
        set { copy(speechEngine = id) }
    }

    /** Grok playback pace. Android keeps the rate from the phone settings. */
    fun setSpeechSpeed(raw: String) {
        val speed = speechSpeed(raw)
        if (speed == _state.value.speechSpeed) return
        prefs.speechSpeed = speed
        TtsManager.applyPlaybackSpeed(speed)
        set { copy(speechSpeed = speed) }
    }

    fun setSpeechVoice(raw: String) {
        if (_state.value.speechEngine == SPEECH_ENGINE_GROK) {
            val id = grokVoiceId(raw)
            if (id == _state.value.grokVoice) return
            prefs.grokVoice = id
            TtsManager.stop()
            bindSpeech(SPEECH_ENGINE_GROK)
            set { copy(grokVoice = id) }
            return
        }
        val id = androidVoiceId(raw)
        if (id == _state.value.androidVoice) return
        prefs.androidVoice = id
        TtsManager.stop()
        bindSpeech(SPEECH_ENGINE_ANDROID)
        set { copy(androidVoice = id) }
    }

    /** Speaker on the Online row. Off leaves reading to the button on each bubble. */
    fun toggleAutoSpeak() {
        val next = !_state.value.autoSpeak
        prefs.autoSpeak = next
        set { copy(autoSpeak = next) }
    }

    /** Disk history is already on screen. Do not read it, including after an earlier empty baseline. */
    private fun noteHistoryAutoSpeak(sessionId: String, items: List<ChatItem>) {
        if (sessionId.isBlank()) {
            clearAutoSpeak()
            return
        }
        autoSpeakSession = sessionId
        autoSpeakBaseline = autoSpeakMarkFromHistory(items)
        autoSpeakSpoken = 0
    }

    private fun armAutoSpeak(sessionId: String, items: List<ChatItem>, force: Boolean) {
        if (!force && autoSpeakBaseline != null && autoSpeakSession == sessionId) return
        autoSpeakSession = sessionId
        autoSpeakBaseline = assistantTexts(items)
        autoSpeakSpoken = 0
    }

    private fun clearAutoSpeak() {
        autoSpeakBaseline = null
        autoSpeakSession = null
        autoSpeakSpoken = 0
    }

    private fun maybeAutoSpeak(
        sessionId: String,
        items: List<ChatItem>,
        stopped: Boolean,
        tailOpen: Boolean,
        finish: Boolean,
    ) {
        val before = if (autoSpeakSession == sessionId) autoSpeakBaseline else null
        val due = autoSpeakDue(before, assistantTexts(items), tailOpen, _state.value.autoSpeak, stopped, autoSpeakSpoken)
        autoSpeakSpoken = due.spoken
        if (finish || stopped) clearAutoSpeak()
        val raw = due.text ?: return
        val speakable = SpeakableText.toSpeakable(raw)
        if (speakable.isBlank()) return
        viewModelScope.launch { TtsManager.enqueue(speakable) }
    }

    fun openSettings() {
        set { atSettings() }
        checkUpdate()
    }

    private fun UiState.atSettings(): UiState =
        copy(screen = Screen.Settings, host = prefs.host, port = prefs.port.toString(), token = prefs.token)

    /** Installs when the drop is newer. Leaves the open screen as it is. */
    fun startRemoteUpdate() {
        if (remoteInstallBlocked(_state.value.updateBusy, _state.value.updateFraction)) {
            Log.i(REMOTE_UPDATE_LOG, "remote skip")
            return
        }
        updateJob?.cancel()
        updateCreep?.cancel()
        set {
            copy(
                updateBusy = true,
                updateFailed = false,
                updateFraction = -1f,
                updatePhase = "",
                updateDetail = "",
                updateNotice = "Checking version on PC…",
            )
        }
        updateJob = viewModelScope.launch {
            val offer = loadUpdateOffer()
            if (!offer.newer) {
                set {
                    copy(
                        updateBusy = false,
                        updateNewer = false,
                        updateNotice = offer.notice,
                        updateFraction = -1f,
                        updatePhase = "",
                        updateDetail = "",
                    )
                }
                Log.i(REMOTE_UPDATE_LOG, "remote current")
                return@launch
            }
            set { copy(updateNewer = true, updateNotice = offer.notice) }
            Log.i(REMOTE_UPDATE_LOG, "remote install")
            runInstall()
        }
    }

    fun checkUpdate() {
        if (_state.value.updateBusy) return
        updateJob?.cancel()
        updateJob = viewModelScope.launch {
            set {
                copy(
                    updateBusy = true,
                    updateNotice = "Checking version on PC…",
                    updateFraction = -1f,
                    updatePhase = "",
                    updateDetail = "",
                    updateFailed = false,
                )
            }
            val offer = loadUpdateOffer()
            set {
                copy(
                    updateBusy = false,
                    updateNewer = offer.newer,
                    updateNotice = offer.notice,
                    updateFraction = -1f,
                    updatePhase = "",
                    updateDetail = "",
                )
            }
        }
    }

    fun installUpdate() {
        if (!_state.value.updateNewer || _state.value.updateBusy) return
        updateJob?.cancel()
        updateCreep?.cancel()
        updateJob = viewModelScope.launch { runInstall() }
    }

    private suspend fun loadUpdateOffer() = withContext(Dispatchers.IO) {
        try {
            val obj = bridge.updateLatest()
            updateOffer(
                installedCode = BuildConfig.VERSION_CODE,
                installedName = BuildConfig.VERSION_NAME,
                available = obj.optBoolean("available"),
                remoteCode = obj.optInt("versionCode"),
                remoteName = obj.optString("versionName"),
                error = obj.optString("error"),
            )
        } catch (t: Throwable) {
            updateOffer(
                installedCode = BuildConfig.VERSION_CODE,
                installedName = BuildConfig.VERSION_NAME,
                available = false,
                remoteCode = 0,
                remoteName = "",
                error = t.message ?: "check failed",
            )
        }
    }

    private suspend fun runInstall() {
        set {
            copy(
                updateBusy = true,
                updateFailed = false,
                updateFraction = 0.04f,
                updatePhase = "prepare",
                updateDetail = "",
                updateNotice = "Preparing update",
            )
        }
        val result = withContext(Dispatchers.IO) {
                noteUpdateProgress(0.06f, "Confirm Shizuku permission", "shizuku")
                val shizuku = try {
                    ShizukuShell.ensurePermitted(getApplication<Application>(), 60_000)
                } catch (t: Throwable) {
                    Log.w(LOG_TAG, "shizuku", t)
                    false
                }
                if (shizuku) {
                    try {
                        installWithShizuku()
                    } catch (t: Throwable) {
                        Log.w(LOG_TAG, "shizuku install", t)
                        Pair(false, t.message ?: "install failed")
                    }
                } else {
                    noteUpdateProgress(0.08f, "Shizuku unavailable, installing via ADB", "check")
                    val adb = installWithAdb()
                    if (adb.first) adb else Pair(false, "Shizuku unavailable. ${adb.second}")
                }
            }
            updateCreep?.cancel()
            set {
                copy(
                    updateBusy = false,
                    updateFailed = !result.first,
                    updateFraction = if (result.first) 1f else updateFraction,
                    updatePhase = if (result.first) "done" else "error",
                    updateDetail = "",
                    updateNotice = result.second,
                    updateNewer = if (result.first) false else updateNewer,
                )
            }
    }

    private suspend fun installWithShizuku(): Pair<Boolean, String> {
        val latest = bridge.updateLatest()
        if (!latest.optBoolean("available")) {
            return Pair(false, latest.optString("error").ifBlank { "update package unavailable" })
        }
        val expectedSize = latest.optLong("size")
        val expectedSha = latest.optString("sha256")
        val versionName = latest.optString("versionName").ifBlank { "new version" }
        val file = File(getApplication<Application>().cacheDir, "grok-build-phone-update.apk")
        try {
            val downloadAt = android.os.SystemClock.elapsedRealtime()
            noteUpdateProgress(
                0.12f,
                "Downloading package",
                "download",
                ShizukuUpdate.downloadDetail(0L, expectedSize, 0L),
            )
            bridge.downloadUpdateApk(file) { read, total ->
                val known = if (total > 0L) total else expectedSize
                noteUpdateProgress(
                    ShizukuUpdate.downloadFraction(read, known),
                    "Downloading package",
                    "download",
                    ShizukuUpdate.downloadDetail(read, known, android.os.SystemClock.elapsedRealtime() - downloadAt),
                )
            }
            if (expectedSize > 0L && file.length() != expectedSize) {
                return Pair(false, "downloaded package size mismatch")
            }
            val digest = ShizukuUpdate.sha256Hex(file)
            if (!ShizukuUpdate.sameDigest(digest, expectedSha)) {
                return Pair(false, "downloaded package checksum mismatch")
            }
            noteUpdateProgress(0.78f, "Staging package", "stage", ShizukuUpdate.formatByteSize(file.length()))
            val app = getApplication<Application>()
            val copy = ShizukuShell.exec(app, ShizukuUpdate.copyArgv(), stdin = file, timeoutMs = 120_000)
            if (!copy.ok) return Pair(false, copy.message ?: "failed to stage package")
            val sized = ShizukuShell.exec(app, ShizukuUpdate.sizeArgv(), timeoutMs = 15_000)
            if (!sized.ok || ShizukuUpdate.parseByteCount(sized.stdout) != file.length()) {
                return Pair(false, sized.message ?: "staged package is incomplete")
            }
            noteUpdateProgress(0.90f, "Installing package", "install")
            val started = ShizukuShell.exec(app, ShizukuUpdate.installArgv(), timeoutMs = 15_000)
            if (!started.ok) return Pair(false, started.message ?: "failed to start install")
            val deadline = System.currentTimeMillis() + 180_000
            var last = ""
            while (System.currentTimeMillis() < deadline) {
                delay(1000)
                val log = ShizukuShell.exec(app, ShizukuUpdate.logArgv(), timeoutMs = 10_000)
                last = log.stdout
                when (val outcome = ShizukuUpdate.installOutcome(last)) {
                    is ShizukuUpdate.InstallOutcome.Success -> {
                        val notice = "Installed $versionName. Reopening app."
                        noteUpdateProgress(1f, notice, "done")
                        return Pair(true, notice)
                    }
                    is ShizukuUpdate.InstallOutcome.Failure -> return Pair(false, outcome.text)
                    ShizukuUpdate.InstallOutcome.Pending -> Unit
                }
            }
            return Pair(false, "install timed out")
        } finally {
            file.delete()
        }
    }

    private fun installWithAdb(): Pair<Boolean, String> {
        return try {
            val obj = bridge.updateInstall()
            if (obj.optBoolean("ok")) {
                val name = obj.optString("versionName")
                Pair(true, "Installed $name. Reopening app.")
            } else {
                Pair(false, obj.optString("error").ifBlank { "install failed" })
            }
        } catch (t: Throwable) {
            Pair(false, t.message ?: "install failed")
        }
    }

    private fun noteUpdateProgress(
        fraction: Float,
        notice: String,
        phase: String,
        detail: String = "",
    ) {
        val merged = mergeUpdateFraction(_state.value.updateFraction, fraction)
        val phaseChanged = phase.isNotBlank() && phase != _state.value.updatePhase
        set {
            copy(
                updateFraction = merged,
                updatePhase = phase.ifBlank { updatePhase },
                updateNotice = notice.ifBlank { updateNotice },
                updateDetail = when {
                    phase == "done" || phase == "error" -> ""
                    detail.isNotBlank() -> detail
                    else -> updateDetail
                },
                updateFailed = phase == "error",
            )
        }
        if (phase == "push" && phaseChanged) startPushCreep(merged)
        else if (phase.isNotBlank() && phase != "push") updateCreep?.cancel()
    }

    private fun startPushCreep(start: Float) {
        updateCreep?.cancel()
        updateCreep = viewModelScope.launch {
            val steps = 45
            for (step in 1..steps) {
                delay(1000)
                if (_state.value.updatePhase != "push") return@launch
                val next = pushCreepFraction(start, step, steps)
                set { copy(updateFraction = mergeUpdateFraction(updateFraction, next)) }
            }
        }
    }

    fun openSessions() {
        resetBar()
        acceptedWaitIds = emptySet()
        set {
            copy(
                screen = Screen.Sessions,
                busy = false,
                compacting = false,
                stopping = false,
                waiting = emptyList(),
                waitingRev = -1,
                error = null,
                contextUsed = 0,
                contextPercent = 0,
                onDesktop = false,
                leaderShared = false,
                desktopAsk = "",
                status = if (connected) "Online · $host" else status,
            )
        }
        refreshSessions()
    }

    fun openNewSession() {
        viewModelScope.launch {
            val projects = runCatching { withContext(Dispatchers.IO) { bridge.projects() } }.getOrDefault(emptyList())
            val listing = runCatching {
                withContext(Dispatchers.IO) { bridge.listDir("", "activity") }
            }.getOrNull()
            set {
                copy(
                    screen = Screen.NewSession,
                    projects = projects,
                    listing = listing,
                    folderNotice = "",
                    folderFailed = false,
                    folderBusy = false,
                )
            }
        }
    }

    private fun folderListOrder(): String? =
        if (_state.value.screen is Screen.NewSession) "activity" else null

    fun browse(path: String) {
        val order = folderListOrder()
        viewModelScope.launch {
            val listing = runCatching { withContext(Dispatchers.IO) { bridge.listDir(path, order) } }.getOrNull()
            set {
                copy(
                    listing = listing,
                    filesPath = listing?.path ?: path,
                    folderNotice = "",
                    folderFailed = false,
                )
            }
        }
    }

    fun clearFolderNotice() {
        if (_state.value.folderNotice.isEmpty() && !_state.value.folderFailed) return
        set { copy(folderNotice = "", folderFailed = false) }
    }

    fun requestNewFolder(typed: String, onAsk: (String) -> Unit, onMade: (String) -> Unit) {
        if (_state.value.folderBusy || _state.value.busy) return
        val listing = _state.value.listing
        val current = listing?.path ?: _state.value.filesPath
        val exists = listing != null && listing.error.isNullOrBlank()
        when (val plan = planNewFolder(current, typed, exists)) {
            is FolderPlan.AskName -> onAsk(plan.parent)
            is FolderPlan.Make -> makeFolder(plan.path, announce = true, onMade = onMade)
            is FolderPlan.Invalid -> set { copy(folderNotice = plan.message, folderFailed = true) }
            is FolderPlan.Ready -> onMade(plan.path)
        }
    }

    fun makeNamedFolder(parent: String, name: String, onMade: (String) -> Unit) {
        if (_state.value.folderBusy || _state.value.busy) return
        when (val plan = planNamedFolder(parent, name)) {
            is FolderPlan.Make -> makeFolder(plan.path, announce = true, onMade = onMade)
            is FolderPlan.Invalid -> set { copy(folderNotice = plan.message, folderFailed = true) }
            else -> set { copy(folderNotice = "Invalid folder name", folderFailed = true) }
        }
    }

    /** Files. Creates the folder in the open directory and stays there. Agent work does not block it. */
    fun makeFolderInOpenDir(name: String) {
        if (_state.value.folderBusy || _state.value.copyBusy) return
        val listing = _state.value.listing
        when (val plan = filesNewFolder(listing?.path, listing?.error, name)) {
            is FolderPlan.Make -> makeFolder(plan.path, announce = true, openCreated = false) {}
            is FolderPlan.Invalid -> set { copy(folderNotice = plan.message, folderFailed = true) }
            else -> set { copy(folderNotice = "Invalid folder name", folderFailed = true) }
        }
    }

    private fun makeFolder(
        path: String,
        announce: Boolean,
        openCreated: Boolean = true,
        onMade: (String) -> Unit,
    ) {
        if (_state.value.folderBusy) return
        val stay = if (openCreated) {
            ""
        } else {
            _state.value.listing?.path?.takeIf { it.isNotBlank() } ?: _state.value.filesPath
        }
        set { copy(folderBusy = true, folderNotice = "", folderFailed = false) }
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { bridge.mkdir(path) } }
            result.fold(
                onSuccess = { obj ->
                    val made = obj.optString("path").ifBlank { path }
                    val created = obj.optBoolean("created", true)
                    val order = folderListOrder()
                    val shown = stay.ifBlank { made }
                    val listing = runCatching { withContext(Dispatchers.IO) { bridge.listDir(shown, order) } }.getOrNull()
                    set {
                        copy(
                            folderBusy = false,
                            folderFailed = false,
                            folderNotice = if (!announce) {
                                ""
                            } else if (created) {
                                "Folder created"
                            } else {
                                "Folder already exists"
                            },
                            listing = listing ?: this.listing,
                            filesPath = listing?.path ?: shown,
                        )
                    }
                    val opened = listing?.path?.ifBlank { shown } ?: shown
                    onMade(if (openCreated) opened else made)
                },
                onFailure = { err ->
                    set {
                        copy(
                            folderBusy = false,
                            folderFailed = true,
                            folderNotice = bridgeFailureText(err.message, "Failed to create folder"),
                        )
                    }
                },
            )
        }
    }

    fun toggleFilesByTime() {
        set { copy(filesByTime = !filesByTime) }
    }

    fun toggleFilesSortDesc() {
        set { copy(filesSortDesc = !filesSortDesc) }
    }

    fun openFiles(start: String? = null) {
        val current = _state.value.screen
        if (current is Screen.Chat) {
            filesReturn = current
            filesProjectRoot = current.cwd
        } else if (current !is Screen.Files && current !is Screen.Preview) {
            filesReturn = Screen.Sessions
            filesProjectRoot = null
        }
        val chat = current as? Screen.Chat
        val path = start
            ?: chat?.cwd
            ?: _state.value.filesPath
        set {
            copy(
                screen = Screen.Files,
                filesPath = path,
                listing = listing?.takeIf { sameFsPath(it.path, path) },
                error = null,
                selectedFiles = emptySet(),
                copyBusy = false,
                copyNotice = "",
                folderNotice = "",
                folderFailed = false,
            )
        }
        browse(path)
    }

    fun systemBack() {
        val s = _state.value
        val place = when (s.screen) {
            Screen.Sessions -> AppPlace.Sessions
            Screen.NewSession -> AppPlace.NewSession
            Screen.Settings -> AppPlace.Settings
            Screen.Diagnostics -> AppPlace.Diagnostics
            Screen.Files -> AppPlace.Files
            is Screen.Chat -> AppPlace.Chat
            is Screen.Preview -> AppPlace.Preview
        }
        when (
            val step = systemBack(
                place,
                s.listing?.path ?: s.filesPath,
                s.listing?.parent,
                filesProjectRoot,
                s.archiveOpen,
            )
        ) {
            SystemBack.Stay -> Unit
            SystemBack.CloseArchive -> closeArchive()
            SystemBack.Sessions -> openSessions()
            SystemBack.Settings -> openSettings()
            SystemBack.LeaveFiles -> closeFiles()
            SystemBack.ClosePreview -> closePreview()
            is SystemBack.Folder -> browse(step.path)
        }
    }

    fun toggleFileSelect(entry: FsEntry) {
        if (_state.value.copyBusy) return
        set { copy(selectedFiles = fileSelectionAfterToggle(selectedFiles, entry)) }
    }

    fun clearFileSelection() {
        if (_state.value.copyBusy) return
        set { copy(selectedFiles = emptySet(), copyNotice = "") }
    }

    fun copySelectedTo(treeUri: Uri) {
        val paths = _state.value.selectedFiles.toList()
        if (paths.isEmpty() || _state.value.copyBusy) return
        viewModelScope.launch {
            set { copy(copyBusy = true, copyNotice = "Copying…") }
            val failed = mutableListOf<String>()
            var copied = 0
            for ((index, remote) in paths.withIndex()) {
                val name = remote.replace('\\', '/').substringAfterLast('/')
                set { copy(copyNotice = "Copying ${index + 1}/${paths.size} $name") }
                val wrote = withContext(Dispatchers.IO) {
                    runCatching {
                        writeDownloadedFile(getApplication(), bridge, treeUri, remote)
                    }.getOrDefault(false)
                }
                if (wrote) copied += 1 else failed += name
            }
            set {
                copy(
                    copyBusy = false,
                    copyNotice = copyResultNotice(copied, failed),
                    selectedFiles = if (failed.isEmpty()) emptySet() else selectedFiles,
                )
            }
        }
    }

    fun uploadPhoneFiles(uris: List<Uri>) {
        val dir = _state.value.listing?.path?.takeIf { it.isNotBlank() } ?: _state.value.filesPath
        if (dir.isBlank() || uris.isEmpty() || _state.value.copyBusy) return
        viewModelScope.launch {
            set { copy(copyBusy = true, copyNotice = "Uploading…") }
            val failed = mutableListOf<String>()
            var saved = 0
            val resolver = getApplication<Application>().contentResolver
            for ((index, uri) in uris.withIndex()) {
                val name = phoneDocumentName(resolver, uri)
                if (name == null) {
                    failed += "unnamed"
                    continue
                }
                set { copy(copyNotice = "Uploading ${index + 1}/${uris.size} $name") }
                val outcome = withContext(Dispatchers.IO) {
                    runCatching {
                        resolver.openInputStream(uri)?.use { input ->
                            bridge.uploadFile(dir, name, input)
                        } ?: error("unreadable")
                    }
                }
                if (outcome.isSuccess) saved += 1
                else failed += "$name: ${uploadFailureText(outcome.exceptionOrNull()?.message)}"
            }
            val listing = runCatching { withContext(Dispatchers.IO) { bridge.listDir(dir) } }.getOrNull()
            set {
                copy(
                    copyBusy = false,
                    copyNotice = uploadResultNotice(saved, failed),
                    listing = listing ?: this.listing,
                    filesPath = listing?.path ?: filesPath,
                )
            }
        }
    }

    fun closeFiles() {
        val back = filesReturn
        filesReturn = Screen.Sessions
        filesProjectRoot = null
        set { copy(screen = back, selectedFiles = emptySet(), copyBusy = false, copyNotice = "") }
    }

    fun openPreview(entry: FsEntry) {
        if (entry.dir) {
            browse(entry.path)
            return
        }
        if (!canPreviewInWebView(entry.path)) {
            set { copy(error = "Preview supports HTML, Markdown, text, or images — ${entry.name}") }
            return
        }
        previewReturn = Screen.Files
        showPreview(entry.path, entry.name)
    }

    fun openChatFile(path: String) {
        val chat = _state.value.screen as? Screen.Chat ?: return
        if (!isInsideFsPath(path, chat.cwd) || !canPreviewInWebView(path)) return
        previewReturn = chat
        val name = path.trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/')
        showPreview(path, name.ifBlank { path })
    }

    fun requestPreviewSpeech() {
        val screen = _state.value.screen as? Screen.Preview ?: return
        if (!viewerCanSpeak(screen.path)) return
        val text = _state.value.previewSpeakable
        val playing = TtsManager.state.value
        when (previewSpeechStep(text, playing.text, playing.isPlaying)) {
            PreviewSpeechStep.Pause -> {
                TtsManager.pause()
                set { copy(previewSpeakArmed = false) }
            }
            PreviewSpeechStep.Speak -> {
                set { copy(previewSpeakArmed = false, previewSpeakNote = "") }
                TtsManager.speak(text)
            }
            PreviewSpeechStep.Prepare -> {
                set { copy(previewSpeakArmed = true, previewSpeakNote = "Preparing speech…") }
                loadPreviewSpeech(screen.path, previewSpeechGen)
            }
        }
    }

    private fun showPreview(path: String, title: String) {
        stopPreviewSpeech()
        TtsManager.dismissError()
        val gen = ++previewSpeechGen
        previewSpeechLoading = false
        val speak = viewerCanSpeak(path)
        set {
            copy(
                screen = Screen.Preview(path, title),
                previewUrl = bridge.viewUrl(path),
                previewSpeakable = "",
                previewSpeakNote = "",
                previewSpeakArmed = false,
                error = null,
            )
        }
        if (speak) loadPreviewSpeech(path, gen)
    }

    private fun loadPreviewSpeech(path: String, gen: Int) {
        if (previewSpeechLoading) return
        previewSpeechLoading = true
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    viewerSpeechOrPlain(path, bridge.readRawText(path, VIEWER_SPEECH_MAX_BYTES))
                }
            }
            if (gen == previewSpeechGen) previewSpeechLoading = false
            if (gen != previewSpeechGen) return@launch
            val screen = _state.value.screen
            if (screen !is Screen.Preview || screen.path != path) return@launch
            loaded.onSuccess { text ->
                val arm = _state.value.previewSpeakArmed
                set {
                    copy(
                        previewSpeakable = text,
                        previewSpeakArmed = false,
                        previewSpeakNote = if (text.isBlank()) "No readable text in this file." else "",
                    )
                }
                if (arm && text.isNotBlank()) TtsManager.speak(text)
            }.onFailure {
                set {
                    copy(
                        previewSpeakArmed = false,
                        previewSpeakNote = "Failed to load text for reading.",
                    )
                }
            }
        }
    }

    fun closePreview() {
        stopPreviewSpeech()
        previewSpeechGen += 1
        val back = previewReturn
        previewReturn = Screen.Files
        set {
            copy(
                screen = back,
                previewUrl = "",
                previewSpeakable = "",
                previewSpeakNote = "",
                previewSpeakArmed = false,
            )
        }
        if (back == Screen.Files) browse(_state.value.filesPath)
    }

    private fun stopPreviewSpeech() {
        val spoken = _state.value.previewSpeakable
        if (spoken.isBlank()) return
        val playing = TtsManager.state.value.text
        if (playing == spoken || playing == SpeakableText.toSpeakable(spoken)) {
            TtsManager.stop()
        }
    }

    fun createSession(typed: String) {
        if (_state.value.folderBusy || _state.value.busy) return
        val listing = _state.value.listing
        val current = listing?.path ?: _state.value.filesPath
        val exists = listing != null && listing.error.isNullOrBlank()
        when (val plan = planSessionFolder(current, typed, exists)) {
            is FolderPlan.Ready -> startCreatedSession(plan.path)
            is FolderPlan.Make -> makeFolder(plan.path, announce = false) { startCreatedSession(it) }
            is FolderPlan.Invalid -> set { copy(folderNotice = plan.message, folderFailed = true) }
            is FolderPlan.AskName -> set { copy(folderNotice = "Enter a path", folderFailed = true) }
        }
    }

    private fun startCreatedSession(cwd: String, keepChat: Boolean = false) {
        resetBar()
        clearAutoSpeak()
        acceptedWaitIds = emptySet()
        set {
            copy(
                busy = true,
                error = null,
                chat = if (keepChat) chat else emptyList(),
                contextUsed = 0,
                contextPercent = 0,
                waiting = emptyList(),
                waitingRev = -1,
                folderNotice = "",
                folderFailed = false,
            )
        }
        val id = (++req).toString()
        emit(ws, JSONObject().put("type", "create").put("cwd", cwd).put("requestId", id))
    }

    fun openArchive() {
        set { copy(archiveOpen = true) }
    }

    fun closeArchive() {
        set { copy(archiveOpen = false) }
    }

    fun setSessionsByProject(byProject: Boolean) {
        if (byProject == _state.value.sessionsByProject) return
        prefs.sessionsByProject = byProject
        set { copy(sessionsByProject = byProject) }
    }

    /** Opens or closes one project in the grouped list. Forgotten when the process ends. */
    fun toggleProject(key: String) {
        val current = _state.value.expandedProjects
        val next = if (key in current) current - key else current + key
        set { copy(expandedProjects = next) }
    }

    /** Hides the session in the archive folder. Does not move its directory. */
    fun archiveSession(id: String) {
        storeArchived(archivedAfterAdd(_state.value.archivedIds, id))
    }

    fun archiveSessions(ids: Set<String>) {
        storeArchived(archivedAfterAddAll(_state.value.archivedIds, ids))
    }

    private fun storeArchived(ids: Set<String>) {
        if (ids === _state.value.archivedIds) return
        prefs.saveArchivedSessions(ids)
        set { copy(archivedIds = ids) }
    }

    fun resume(session: SessionInfo) {
        resetBar()
        clearAutoSpeak()
        acceptedWaitIds = emptySet()
        val archived = archivedAfterOpen(_state.value.archivedIds, session.id)
        if (archived !== _state.value.archivedIds) prefs.saveArchivedSessions(archived)
        set {
            copy(
                screen = Screen.Chat(session.id, session.cwd, session.title),
                chat = emptyList(),
                busy = false,
                error = null,
                archivedIds = archived,
                archiveOpen = false,
                contextUsed = 0,
                contextPercent = 0,
                sessionTotal = MISSING_USAGE,
                planLines = emptyList(),
                planState = "",
                planAwaiting = false,
                planAcpId = "",
                permission = null,
                waiting = emptyList(),
                waitingRev = -1,
                status = if (connected) "Online · $host" else status,
                currentModel = session.model,
                currentEffort = session.effort,
                configNotice = "",
                draft = sessionDraft(sessionDrafts, session.id),
                onDesktop = false,
                leaderShared = false,
                desktopAsk = "",
            )
        }
        val plan = chatOpenPlan()
        if (plan.sessionLoad) {
            val id = (++req).toString()
            emit(
                ws,
                JSONObject()
                    .put("type", "resume")
                    .put("sessionId", session.id)
                    .put("cwd", session.cwd)
                    .put("requestId", id),
            )
            return
        }
        if (plan.resyncHttp) resyncChat(replace = true)
    }

    fun readUnfinished() {
        barDismissed = true
        val bar = _state.value.unfinished ?: return
        set { copy(unfinished = bar.copy(show = false)) }
    }

    fun continueUnfinished() {
        val state = _state.value
        val bar = state.unfinished ?: return
        val chat = state.screen as? Screen.Chat ?: return
        if (!bar.show || bar.otherWindow) return
        val blocks = continueBlocks(
            read = false,
            otherWindow = bar.otherWindow,
            toolLines = bar.toolLines,
        ) ?: return
        val prompt = JSONArray()
        for (block in blocks) {
            prompt.put(JSONObject().put("type", block.type).put("text", block.text))
        }
        val payload = JSONObject()
            .put("type", "prompt")
            .put("immediate", false)
            .put("sessionId", chat.sessionId)
            .put("cwd", chat.cwd)
            .put("text", blocks.last().text)
            .put("prompt", prompt)
            .put("requestId", (++req).toString())
        barDismissed = true
        val sent = blocks.last().text
        synchronized(outgoingEcho) { outgoingEcho.add(sent) }
        set {
            copy(
                busy = true,
                chat = withOutgoingUser(this.chat, sent, bubbleNow()),
                unfinished = bar.copy(show = false),
            )
        }
        emit(ws, payload)
    }

    fun setDraft(text: String) {
        val chat = _state.value.screen as? Screen.Chat
        if (chat != null) rememberDraft(chat.sessionId, text)
        set { copy(draft = text) }
    }

    private fun rememberDraft(sessionId: String, text: String) {
        sessionDrafts = storeSessionDraft(sessionDrafts, sessionId, text)
        prefs.saveSessionDrafts(sessionDrafts)
    }

    fun send() = sendPrompt(immediate = false)

    /** CLI send-now: stop the running turn and send this text as the next one. */
    fun sendNow() = sendPrompt(immediate = true)

    /** Stop the running turn and send this waiting text now. The other waiting texts stay. */
    fun sendWaitingNow(id: String) {
        val state = _state.value
        val chat = state.screen as? Screen.Chat ?: return
        val item = state.waiting.firstOrNull { it.id == id } ?: return
        if (askIfDesktop(chat.sessionId, item.text)) return
        val next = discardWaitingList(state.waiting, id) ?: return
        val message = queueNowMessage(id) ?: return
        message.put("sessionId", chat.sessionId)
        message.put("cwd", chat.cwd)
        message.put("requestId", (++req).toString())
        set { copy(waiting = next, busy = true, chat = promoteOutgoingStarter(this.chat, item.text)) }
        emit(ws, message)
    }

    private fun takeQueue(rev: Int, items: List<WaitingText>): QueueView? {
        val view = applyQueue(_state.value.waitingRev, rev, items, acceptedWaitIds) ?: return null
        acceptedWaitIds = view.accepted
        return view
    }

    fun editWaiting(id: String, text: String): Boolean {
        val previous = _state.value.waiting.firstOrNull { it.id == id }?.text.orEmpty()
        val next = editWaitingList(_state.value.waiting, id, text) ?: return false
        val message = queueEditMessage(id, text) ?: return false
        val chat = _state.value.screen as? Screen.Chat
        if (chat != null) message.put("sessionId", chat.sessionId)
        val shown = synchronized(outgoingEcho) {
            retitleOutgoingUser(_state.value.chat, outgoingEcho, previous, text)
        }
        set { copy(waiting = next, chat = shown) }
        emit(ws, message)
        return true
    }

    fun discardWaiting(id: String) {
        val removed = _state.value.waiting.firstOrNull { it.id == id }?.text.orEmpty()
        val next = discardWaitingList(_state.value.waiting, id) ?: return
        val message = queueDiscardMessage(id) ?: return
        val chat = _state.value.screen as? Screen.Chat
        if (chat != null) message.put("sessionId", chat.sessionId)
        val shown = synchronized(outgoingEcho) {
            dropOutgoingUser(_state.value.chat, outgoingEcho, removed)
        }
        set { copy(waiting = next, chat = shown) }
        emit(ws, message)
    }

    private fun sendPrompt(immediate: Boolean) {
        val state = _state.value
        val chat = state.screen as? Screen.Chat ?: return
        val decision = classifySend(state.busy, immediate, state.draft)
        val text = decision.text
        if (text.isEmpty()) return
        if (text.equals("/stop", ignoreCase = true) || text.equals("/cancel", ignoreCase = true)) {
            rememberDraft(chat.sessionId, "")
            set { copy(draft = "") }
            cancel()
            return
        }
        if (askIfDesktop(chat.sessionId, text)) return
        val payload = promptMessage(chat.sessionId, chat.cwd, text, decision.cancel) ?: return
        payload.put("requestId", (++req).toString())
        synchronized(outgoingEcho) { outgoingEcho.add(text) }
        rememberDraft(chat.sessionId, "")
        set {
            copy(
                draft = "",
                busy = true,
                chat = withOutgoingUser(this.chat, text, bubbleNow(), startsTurn = !decision.store),
            )
        }
        emit(ws, payload)
    }

    /** Desktop window: keep the draft and ask before a prompt leaves the phone. */
    private fun askIfDesktop(sessionId: String, text: String): Boolean {
        val state = _state.value
        val open = (state.screen as? Screen.Chat)?.sessionId == sessionId
        val held = open && state.onDesktop && !state.leaderShared
        if (desktopSendPlan(held, text, state.leaderShared) != DesktopSend.Ask) return false
        set { copy(onDesktop = true, desktopAsk = text.trim()) }
        return true
    }

    fun dismissDesktopAsk() {
        if (_state.value.desktopAsk.isEmpty()) return
        set { copy(desktopAsk = "") }
    }

    /** Same folder, same text, as the first prompt of a session the desktop window does not hold. */
    fun acceptDesktopNewSession() {
        val state = _state.value
        val chat = state.screen as? Screen.Chat
        val text = state.desktopAsk.trim()
        if (chat == null || text.isEmpty() || chat.cwd.isBlank() || carryPrompt.isNotBlank()) {
            if (state.desktopAsk.isNotEmpty() && carryPrompt.isBlank()) set { copy(desktopAsk = "") }
            return
        }
        carryPrompt = text
        rememberDraft(chat.sessionId, "")
        set { copy(desktopAsk = "", draft = "") }
        startCreatedSession(chat.cwd, keepChat = true)
    }

    private fun resetBar() {
        barDismissed = false
        barSignature = ""
        while (turnBuffer.length() > 0) turnBuffer.remove(0)
        set { copy(unfinished = null) }
    }

    private fun replaceTurnBuffer(updates: JSONArray) {
        while (turnBuffer.length() > 0) turnBuffer.remove(0)
        for (i in 0 until updates.length()) {
            val obj = updates.optJSONObject(i) ?: continue
            turnBuffer.put(obj)
        }
    }

    private fun noteTurnUpdate(update: JSONObject) {
        val kind = update.str("sessionUpdate")
        if (kind !in TURN_KINDS) return
        val slim = JSONObject().put("sessionUpdate", kind)
        for (key in listOf("toolCallId", "title", "status", "name")) {
            if (update.has(key) && !update.isNull(key)) slim.put(key, update.get(key))
        }
        val raw = update.optJSONObject("rawInput")
        val command = raw?.str("command").orEmpty().ifBlank { raw?.str("cmd").orEmpty() }
        if (command.isNotBlank()) slim.put("command", command)
        val metaName = update.optJSONObject("_meta")?.optJSONObject("x.ai/tool")?.str("name").orEmpty()
        if (metaName.isNotBlank()) slim.put("name", metaName)
        if (kind == "user_message_chunk") {
            val text = update.optJSONObject("content")?.str("text").orEmpty()
            if (text.isNotBlank()) slim.put("text", text)
        }
        turnBuffer.put(slim)
        while (turnBuffer.length() > 250) turnBuffer.remove(0)
        val sid = (_state.value.screen as? Screen.Chat)?.sessionId
        val known = _state.value.unfinished
        val stamp = known?.updatedAt?.takeIf { it.isNotBlank() }
            ?: _state.value.sessions.firstOrNull { it.id == sid }?.updatedAt.orEmpty()
        val blocking = _state.value.onDesktop && !_state.value.leaderShared
        offerBar(turnBuffer, stamp, blocking)
    }

    private fun offerBar(updates: JSONArray, updatedAt: String, otherWindow: Boolean) {
        val bar = unfinishedBar(updates.toTurnEvents(), updatedAt, otherWindow)
        val signature = "${bar.updatedAt}|${bar.toolLines}|${bar.otherWindow}|${bar.readDefault}|${bar.show}"
        if (signature != barSignature) barDismissed = false
        barSignature = signature
        set { copy(unfinished = if (barDismissed) bar.copy(show = false) else bar) }
    }

    fun sendSlash(cmd: String) {
        val text = planSlashSend(cmd) ?: return
        setDraft(text)
        send()
    }

    fun setAskWriteShell(ask: Boolean) {
        set { copy(askWriteShell = ask, permission = if (ask) permission else null) }
        emit(ws, permissionModeMessage(ask))
    }

    fun choosePermission(optionId: String) {
        val card = _state.value.permission ?: return
        if (!_state.value.askWriteShell) return
        val payload = permissionChoiceMessage(card.acpId, optionId) ?: return
        emit(ws, payload)
        set { copy(permission = null) }
    }

    fun approvePlan() = answerPlan("approved", null)

    fun rejectPlan() = answerPlan("abandoned", null)

    fun returnPlan(note: String) = answerPlan("cancelled", planNoteText(note))

    /**
     * A live exit_plan_mode request is answered in place.
     * A box left behind by a dead request only hides, and history must not open it again.
     */
    private fun answerPlan(outcome: String, feedback: String?) {
        val choice = planChoice(outcome, feedback) ?: return
        val state = _state.value
        if (!state.planAwaiting) return
        val chat = state.screen as? Screen.Chat ?: return
        val acpId = state.planAcpId.ifBlank { planWaits[chat.sessionId].orEmpty() }
        if (acpId.isNotBlank()) {
            val payload = planChoiceMessage(chat.sessionId, acpId, choice.outcome, choice.feedback) ?: return
            emit(ws, payload)
            planWaits = planWaits - chat.sessionId
        }
        planHolds = holdPlanBox(planHolds, chat.sessionId)
        prefs.savePlanHolds(planHolds)
        set { copy(planAwaiting = false, planAcpId = "", planState = planStateSettled(planState)) }
    }

    private data class PlanUi(
        val lines: List<String>,
        val state: String,
        val awaiting: Boolean,
        val acpId: String,
    )

    private fun planUi(sessionId: String, lines: List<String>, state: String, fileAwaiting: Boolean): PlanUi {
        val liveId = planWaits[sessionId].orEmpty()
        val live = liveId.isNotBlank()
        if (!fileAwaiting && !live && sessionId in planHolds) {
            planHolds = releasePlanBox(planHolds, sessionId)
            prefs.savePlanHolds(planHolds)
        }
        val show = planBoxVisible(fileAwaiting, sessionId in planHolds, live)
        return PlanUi(
            lines,
            if (fileAwaiting && !show) planStateSettled(state) else state,
            show,
            if (show) liveId else "",
        )
    }

    fun cancel() {
        val chat = _state.value.screen as? Screen.Chat ?: return
        if (ws == null) {
            set { copy(stopping = false, busy = false, compacting = false, error = "Not connected") }
            return
        }
        set { copy(stopping = true, busy = true, error = null) }
        emit(ws, JSONObject().put("type", "cancel").put("sessionId", chat.sessionId))
    }

    private fun turnFooterFrom(obj: JSONObject): String {
        return describeTurn(
            acceptedAt = if (obj.has("acceptedAt") && !obj.isNull("acceptedAt")) obj.optLong("acceptedAt") else null,
            endedAt = if (obj.has("endedAt") && !obj.isNull("endedAt")) obj.optLong("endedAt") else null,
            killed = obj.optBoolean("interrupted"),
            usage = if (obj.has("usage") && !obj.isNull("usage")) obj.optJSONObject("usage") else null,
            elapsedMs = if (obj.has("elapsed_ms") && !obj.isNull("elapsed_ms")) obj.optLong("elapsed_ms") else null,
            apiDurationMs = if (obj.has("apiDurationMs") && !obj.isNull("apiDurationMs")) obj.optLong("apiDurationMs") else null,
            usageError = obj.str("usageError"),
        )
    }

    private fun appendSystemOnce(items: MutableList<ChatItem>, text: String) {
        if (text.isBlank()) return
        val last = items.lastOrNull()
        if (last is ChatItem.System && last.text == text) return
        items += ChatItem.System(text, at = bubbleNow())
    }

    fun openDiagnostics() {
        set { copy(screen = Screen.Diagnostics, diagLines = AppDiag.log.snapshot()) }
    }

    fun setSessionConfig(configId: String, value: String) {
        val chat = _state.value.screen as? Screen.Chat ?: return
        val call = try {
            configCall(chat.sessionId, configId, value, _state.value.currentModel)
        } catch (err: IllegalArgumentException) {
            set { copy(configNotice = err.message ?: "Switch failed") }
            return
        }
        if (call.isPrompt()) return
        if (call.method != "session/set_config_option" && call.method != "session/set_model") return
        val payload = JSONObject()
            .put("type", "set_config")
            .put("sessionId", chat.sessionId)
            .put("cwd", chat.cwd)
            .put("configId", call.configId)
            .put("value", call.value)
            .put("requestId", (++req).toString())
        if (call.modelId.isNotBlank()) payload.put("modelId", call.modelId)
        emit(ws, payload)
    }

    private fun applyModelState(raw: JSONObject?) {
        if (raw == null) return
        val offers = readModelOffers(mapOf("modelState" to jsonTree(raw)))
        if (offers.isEmpty()) return
        set { copy(modelOffers = offers) }
    }

    private fun applySubscription(obj: JSONObject) {
        val percent = subscriptionUsagePercent(obj) ?: return
        set { copy(subscriptionPercent = percent) }
    }

    private fun jsonTree(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> {
            val map = linkedMapOf<String, Any?>()
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = jsonTree(value.opt(key))
            }
            map
        }
        is JSONArray -> (0 until value.length()).map { jsonTree(value.opt(it)) }
        else -> value
    }

    private fun emit(socket: WebSocket?, obj: JSONObject) {
        val text = obj.optString("text")
        if (text.isNotBlank()) lastOutboundText = text
        note(infoLogLine(connGen, obj.optString("type"), text, _state.value.token))
        bridge.send(socket, obj)
    }

    private fun note(line: String) {
        val safe = redactLine(line, _state.value.token, lastOutboundText)
        AppDiag.log.add(safe)
        try {
            Log.i(LOG_TAG, safe)
        } catch (_: Throwable) {
            /* unit hosts without android.util.Log still keep the ring */
        }
        if (_state.value.screen is Screen.Diagnostics) {
            set { copy(diagLines = AppDiag.log.snapshot()) }
        }
    }

    private fun pushLog() {
        val env = logEnvelope(connGen, AppDiag.log.snapshot(), _state.value.token, lastOutboundText)
        val lines = JSONArray()
        for (line in env.lines) lines.put(line)
        bridge.send(
            ws,
            JSONObject().put("type", env.type).put("connGen", env.connGen).put("lines", lines),
        )
    }

    fun saveSettings(host: String, port: String, token: String) {
        prefs.host = host
        prefs.port = port.toIntOrNull() ?: 8787
        prefs.token = token
        set { copy(host = prefs.host, port = prefs.port.toString(), token = prefs.token, screen = Screen.Sessions) }
        connect()
    }

    override fun onCleared() {
        reconnect?.cancel()
        ws?.close(1000, "bye")
        super.onCleared()
    }
}
