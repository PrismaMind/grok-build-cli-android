package ai.grokbuild.phone.net

import ai.grokbuild.phone.data.Prefs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class HistorySnapshot(
    val items: List<ChatItem>,
    val turnUpdates: JSONArray = JSONArray(),
    val updatedAt: String = "",
    val otherWindow: Boolean = false,
    val leaderShared: Boolean = false,
    val sessionTotal: String = MISSING_USAGE,
    val planLines: List<String> = emptyList(),
    val planState: String = "",
    val planAwaiting: Boolean = false,
    val waiting: List<WaitingText> = emptyList(),
    val queueRev: Int = -1,
)

class BridgeClient(private val prefs: Prefs) {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private fun authed(url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${prefs.token}")
            .header("X-Grok-Token", prefs.token)

    private fun get(path: String): JSONObject = execute(authed("${prefs.httpBase}$path").get().build())

    private fun post(path: String, body: JSONObject): JSONObject {
        val req = authed("${prefs.httpBase}$path")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return execute(req)
    }

    private fun execute(req: Request): JSONObject {
        http.newCall(req).execute().use { res ->
            val body = res.body.string()
            if (!res.isSuccessful) throw RuntimeException("HTTP ${res.code}: ${body.take(300)}")
            return JSONObject(body.ifBlank { "{}" })
        }
    }

    fun health(): JSONObject = get("/health")

    fun updateLatest(): JSONObject = get("/api/update/latest")

    fun downloadUpdateApk(dest: java.io.File, onProgress: (read: Long, total: Long) -> Unit) {
        val req = authed("${prefs.httpBase}/api/update/apk").get().build()
        apkHttp.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                val body = res.body.string()
                throw RuntimeException("HTTP ${res.code}: ${body.take(300)}")
            }
            val total = res.body.contentLength()
            res.body.byteStream().use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    var read = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        onProgress(read, total)
                    }
                }
            }
        }
    }

    private val apkHttp: OkHttpClient = http.newBuilder()
        .readTimeout(300, TimeUnit.SECONDS)
        .callTimeout(360, TimeUnit.SECONDS)
        .build()

    /** Voices the TTS API offers right now. The Grok login stays on the bridge. */
    fun speechVoices(): List<SpeechVoice> = speechVoicesFromJson(get("/api/tts/voices").toString())

    /**
     * PCM from the PC, delivered as it arrives. The whole text is one request.
     * [onChunk] returns false to stop. The Grok login stays on the bridge.
     */
    fun speechPcm(text: String, voiceId: String, onChunk: (ByteArray) -> Boolean) {
        val body = JSONObject().put("text", text).put("voiceId", voiceId)
        val req = authed("${prefs.httpBase}/api/tts")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val call = speechHttp.newCall(req)
        call.execute().use { res ->
            val type = res.header("Content-Type").orEmpty().substringBefore(';').trim()
            if (!res.isSuccessful || !type.startsWith("audio/")) {
                throw java.io.IOException("HTTP ${res.code}")
            }
            res.body.byteStream().use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) return
                    if (n == 0) continue
                    if (!onChunk(buf.copyOf(n))) {
                        call.cancel()
                        return
                    }
                }
            }
        }
    }

    private val speechHttp: OkHttpClient = http.newBuilder()
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun updateInstall(): JSONObject {
        val req = authed("${prefs.httpBase}/api/update/install")
            .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        updateHttp.newCall(req).execute().use { res ->
            val body = res.body.string()
            if (!res.isSuccessful) throw RuntimeException("HTTP ${res.code}: ${body.take(300)}")
            return JSONObject(body.ifBlank { "{}" })
        }
    }

    private val updateHttp: OkHttpClient = http.newBuilder()
        .readTimeout(180, TimeUnit.SECONDS)
        .callTimeout(200, TimeUnit.SECONDS)
        .build()

    fun writeRawFile(remotePath: String, out: java.io.OutputStream) {
        openRaw(remotePath).use { res ->
            res.body.byteStream().use { it.copyTo(out) }
        }
    }

    fun readRawText(remotePath: String, maxBytes: Int = VIEWER_SPEECH_MAX_BYTES): String {
        openRaw(remotePath).use { res ->
            val input = res.body.byteStream()
            val buf = java.io.ByteArrayOutputStream()
            val tmp = ByteArray(8192)
            var total = 0
            while (total < maxBytes) {
                val n = input.read(tmp, 0, minOf(tmp.size, maxBytes - total))
                if (n < 0) break
                buf.write(tmp, 0, n)
                total += n
            }
            return buf.toString(Charsets.UTF_8.name())
        }
    }

    private fun openRaw(remotePath: String): okhttp3.Response {
        val enc = java.net.URLEncoder.encode(remotePath, "UTF-8")
        val req = authed("${prefs.httpBase}/api/fs/raw?path=$enc").get().build()
        val res = updateHttp.newCall(req).execute()
        if (!res.isSuccessful) {
            val body = res.body.string()
            res.close()
            throw RuntimeException("HTTP ${res.code}: ${body.take(200)}")
        }
        return res
    }

    fun sessions(): List<SessionInfo> {
        val arr = get("/api/sessions?limit=80").optJSONArray("sessions") ?: JSONArray()
        return arr.mapObj().map {
            SessionInfo(
                id = it.str("id"),
                cwd = it.str("cwd"),
                title = it.str("title").ifBlank { it.str("id").take(8) },
                summary = it.str("summary"),
                model = it.str("model"),
                updatedAt = it.str("updatedAt"),
                messages = it.int("messages"),
                folder = it.str("folder"),
                active = it.optBoolean("active"),
                working = it.optBoolean("working"),
                createdAt = it.str("createdAt"),
                lastActionAt = it.str("lastActionAt"),
                lastTurnSummary = it.str("lastTurnSummary"),
                effort = it.str("effort"),
                parentSessionId = it.str("parentSessionId"),
                parentTitle = it.str("parentTitle"),
            )
        }
    }

    fun renameSession(id: String, title: String): JSONObject {
        val enc = java.net.URLEncoder.encode(id, "UTF-8")
        return post("/api/sessions/$enc/rename", JSONObject().put("title", title))
    }

    fun deleteSession(id: String, confirm: Boolean): JSONObject {
        val enc = java.net.URLEncoder.encode(id, "UTF-8")
        return post("/api/sessions/$enc/delete", JSONObject().put("confirm", confirm))
    }

    fun projects(): List<ProjectInfo> {
        val arr = get("/api/projects").optJSONArray("projects") ?: JSONArray()
        return arr.mapObj().map { ProjectInfo(it.str("name"), it.str("path")) }
    }

    fun mkdir(path: String): JSONObject =
        post("/api/fs/mkdir", JSONObject().put("path", path))

    fun uploadFile(dir: String, name: String, input: java.io.InputStream): JSONObject {
        val dirEnc = java.net.URLEncoder.encode(dir, "UTF-8")
        val nameEnc = java.net.URLEncoder.encode(name, "UTF-8")
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun writeTo(sink: BufferedSink) {
                input.source().use { sink.writeAll(it) }
            }
        }
        val req = authed("${prefs.httpBase}/api/fs/upload?dir=$dirEnc&name=$nameEnc").post(body).build()
        uploadHttp.newCall(req).execute().use { res ->
            val text = res.body.string()
            if (!res.isSuccessful) throw RuntimeException("HTTP ${res.code}: ${text.take(300)}")
            return JSONObject(text.ifBlank { "{}" })
        }
    }

    private val uploadHttp: OkHttpClient = http.newBuilder()
        .writeTimeout(180, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(240, TimeUnit.SECONDS)
        .build()

    fun listDir(path: String, order: String? = null): DirListing {
        val enc = java.net.URLEncoder.encode(path, "UTF-8")
        val extra = if (order.isNullOrBlank()) "" else "&order=${java.net.URLEncoder.encode(order, "UTF-8")}"
        val obj = get("/api/fs?path=$enc$extra")
        val entries = (obj.optJSONArray("entries") ?: JSONArray()).mapObj().map {
            FsEntry(
                name = it.str("name"),
                path = it.str("path"),
                dir = if (it.has("dir")) it.optBoolean("dir") else true,
                mtimeMs = it.optLong("mtimeMs", 0L),
                sizeBytes = if (it.has("size")) it.optLong("size", -1L) else -1L,
            )
        }
        return DirListing(
            path = obj.str("path"),
            parent = obj.str("parent"),
            entries = entries,
            error = obj.optString("error").ifBlank { null },
        )
    }

    fun viewUrl(absPath: String): String {
        val slash = absPath.replace('\\', '/')
        val encoded = slash.split('/').joinToString("/") { seg ->
            if (seg.isEmpty()) "" else java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }
        val tok = java.net.URLEncoder.encode(prefs.token, "UTF-8")
        return "${prefs.httpBase}/view/$encoded?token=$tok"
    }

    fun history(id: String, cwd: String): HistorySnapshot {
        val enc = java.net.URLEncoder.encode(id, "UTF-8")
        val cwdEnc = java.net.URLEncoder.encode(cwd, "UTF-8")
        val obj = get("/api/sessions/$enc/history?cwd=$cwdEnc")
        val arr = obj.optJSONArray("items") ?: JSONArray()
        val plan = planView(obj.optJSONArray("plan"), obj.optJSONObject("planMode"))
        return HistorySnapshot(
            items = arr.mapObj().mapNotNull { historyItem(it) },
            turnUpdates = obj.optJSONArray("turnUpdates") ?: JSONArray(),
            updatedAt = obj.str("updatedAt"),
            otherWindow = obj.optBoolean("otherWindow"),
            leaderShared = obj.optBoolean("leaderShared"),
            sessionTotal = obj.str("sessionTotal").ifBlank { MISSING_USAGE },
            planLines = plan.lines,
            planState = plan.state,
            planAwaiting = plan.awaiting,
            waiting = waitingFromQueued(obj.optJSONArray("waiting")),
            queueRev = if (obj.has("queueRev")) obj.optInt("queueRev") else -1,
        )
    }

    fun openSocket(listener: WebSocketListener): WebSocket {
        val req = Request.Builder().url(prefs.wsUrl).build()
        return http.newWebSocket(req, listener)
    }

    fun send(ws: WebSocket?, obj: JSONObject) {
        ws?.send(obj.toString())
    }

    /**
     * Bytes for one device transfer. Read and write follow the request limit, at most five minutes.
     * The chat socket and [uploadFile] keep their own clients.
     */
    fun putDeviceBytes(id: String, bytes: ByteArray, limitSeconds: Int) {
        val body = bytes.toRequestBody("application/octet-stream".toMediaType())
        val req = authed("${prefs.httpBase}/api/device-bytes/$id").put(body).build()
        deviceBytesHttp(limitSeconds).newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                val text = res.body.string()
                if (res.code == 413) throw DeviceBytesTooBig()
                throw RuntimeException("HTTP ${res.code}: ${text.take(300)}")
            }
        }
    }

    fun getDeviceBytes(
        id: String,
        limitSeconds: Int,
        maxBytes: Long,
        capAtFiveMinutes: Boolean = true,
    ): ByteArray {
        val req = authed("${prefs.httpBase}/api/device-bytes/$id").get().build()
        deviceBytesHttp(limitSeconds, capAtFiveMinutes).newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                val text = res.body.string()
                if (res.code == 413) throw DeviceBytesTooBig()
                throw RuntimeException("HTTP ${res.code}: ${text.take(300)}")
            }
            val declared = res.body.contentLength()
            if (declared > maxBytes) throw DeviceBytesTooBig()
            val out = java.io.ByteArrayOutputStream()
            res.body.byteStream().use { input ->
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw DeviceBytesTooBig()
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        }
    }

    private fun deviceBytesHttp(limitSeconds: Int, capAtFiveMinutes: Boolean = true): OkHttpClient {
        val seconds = ai.grokbuild.phone.device.byteReadSeconds(limitSeconds, capAtFiveMinutes).toLong()
        return http.newBuilder()
            .writeTimeout(seconds, TimeUnit.SECONDS)
            .readTimeout(seconds, TimeUnit.SECONDS)
            .callTimeout(seconds, TimeUnit.SECONDS)
            .build()
    }
}

class DeviceBytesTooBig : RuntimeException()
