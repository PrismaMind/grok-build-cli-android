package ai.grokbuild.phone.net

import org.json.JSONArray
import org.json.JSONObject

fun JSONObject.str(key: String, fallback: String = ""): String =
    if (has(key) && !isNull(key)) optString(key, fallback) else fallback

fun JSONObject.int(key: String, fallback: Int = 0): Int =
    if (has(key) && !isNull(key)) optInt(key, fallback) else fallback

fun JSONArray.mapObj(): List<JSONObject> = buildList {
    for (i in 0 until length()) {
        val v = optJSONObject(i) ?: continue
        add(v)
    }
}

fun historyItem(obj: JSONObject): ChatItem? {
    return when (obj.str("kind")) {
        "user" -> ChatItem.User(obj.str("text"), at = obj.str("at"))
        "assistant" -> ChatItem.Assistant(obj.str("text"), footer = obj.str("footer"), at = obj.str("at"))
        "thought" -> ChatItem.Thought(obj.str("text"), at = obj.str("at"))
        "tool" -> ChatItem.Tool(
            id = obj.str("toolCallId"),
            title = obj.str("title"),
            status = obj.str("status"),
            input = obj.str("input"),
            output = obj.str("output"),
            at = obj.str("at"),
        )
        "plan" -> null
        "system" -> ChatItem.System(obj.str("text"), at = obj.str("at"))
        else -> null
    }
}

fun applyAcpUpdate(items: MutableList<ChatItem>, update: JSONObject, at: String = "") {
    val retry = retryFromUpdate(update)
    if (retry != null) {
        val last = items.lastOrNull()
        if (last !is ChatItem.System || last.text != retry) items += ChatItem.System(retry, at = at)
        val kind = update.str("sessionUpdate")
        if (kind.isEmpty() || kind == "retry_state") return
    }
    when (update.str("sessionUpdate")) {
        "user_message_chunk" -> placeLiveUserChunk(items, acpChunkText(update), mutableListOf())
        "agent_message_chunk" -> {
            val text = acpChunkText(update)
            if (text.isEmpty()) return
            val last = items.lastOrNull()
            if (last is ChatItem.Assistant && last.streaming) {
                items[items.lastIndex] = last.copy(text = last.text + text, streaming = true)
            } else {
                items += ChatItem.Assistant(text, streaming = true, at = at)
            }
        }
        "agent_thought_chunk" -> {
            val text = acpChunkText(update)
            if (text.isEmpty()) return
            val last = items.lastOrNull()
            if (last is ChatItem.Thought) {
                items[items.lastIndex] = last.copy(text = (last.text + text).take(4000))
            } else {
                items += ChatItem.Thought(text.take(4000), at = at)
            }
        }
        "tool_call" -> {
            val id = update.str("toolCallId")
            items += ChatItem.Tool(
                id = id,
                title = update.str("title").ifBlank { "tool" },
                status = update.str("status").ifBlank { "pending" },
                input = update.optJSONObject("rawInput")?.toString() ?: "",
                output = "",
                at = at,
            )
        }
        "tool_call_update" -> {
            val id = update.str("toolCallId")
            val idx = items.indexOfLast { it is ChatItem.Tool && it.id == id }
            if (idx >= 0) {
                val cur = items[idx] as ChatItem.Tool
                val content = update.optJSONArray("content")
                val outBits = buildString {
                    if (content != null) {
                        for (i in 0 until content.length()) {
                            val c = content.optJSONObject(i)
                            val t = c?.optJSONObject("content")?.str("text") ?: c?.str("text")
                            if (!t.isNullOrBlank()) append(t)
                        }
                    }
                }
                items[idx] = cur.copy(
                    title = update.str("title").ifBlank { cur.title },
                    status = update.str("status").ifBlank { cur.status },
                    output = outBits.ifBlank { cur.output }.take(1500),
                )
            }
        }
        "auto_compact_started" -> {
            val text = compactNotice(started = true, percentage = update.optInt("percentage"))
            val last = items.lastOrNull()
            if (last !is ChatItem.System || last.text != text) items += ChatItem.System(text, at = at)
        }
        "auto_compact_completed" -> {
            items += ChatItem.System(
                compactNotice(
                    started = false,
                    before = update.optLong("tokens_before"),
                    after = update.optLong("tokens_after"),
                ),
                at = at,
            )
        }
        "plan" -> Unit // entries go to the plan card, not into the chat list
        "available_commands" -> { /* chips come from hello */ }
    }
}

fun acpChunkText(update: JSONObject): String {
    val obj = update.optJSONObject("content")
    if (obj != null) {
        val t = obj.str("text")
        if (t.isNotEmpty()) return t
    }
    val arr = update.optJSONArray("content") ?: return ""
    return buildString {
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val t = c.optJSONObject("content")?.str("text") ?: c.str("text")
            if (t.isNotEmpty()) append(t)
        }
    }
}

fun mergeFetchedChat(current: List<ChatItem>, fetched: List<ChatItem>): List<ChatItem> {
    if (fetched.isEmpty()) return current
    val curLast = current.lastOrNull { it is ChatItem.Assistant && it.text.isNotBlank() } as? ChatItem.Assistant
        ?: return retainOutgoingTail(fetched, current)
    val fetchLast = fetched.lastOrNull { it is ChatItem.Assistant && it.text.isNotBlank() } as? ChatItem.Assistant
    val picked = if (fetchLast != null && fetchLast.text.length >= curLast.text.length) fetched else fetched + curLast
    return retainOutgoingTail(picked, current)
}

/** The bubble shown the moment Send is tapped, before the agent echoes it. */
fun withOutgoingUser(
    items: List<ChatItem>,
    text: String,
    at: String = "",
    startsTurn: Boolean = true,
): List<ChatItem> {
    val body = text.trim()
    if (body.isEmpty()) return items
    return items + ChatItem.User(body, at = at, startsTurn = startsTurn)
}

private fun promoteStarterAt(items: MutableList<ChatItem>, text: String) {
    val idx = items.indexOfLast { it is ChatItem.User && it.text == text && !it.startsTurn }
    if (idx < 0) return
    val user = items[idx] as ChatItem.User
    items[idx] = user.copy(startsTurn = true)
}

/** A queued follow-up becomes the turn starter once Hned or the agent echo runs it. */
fun promoteOutgoingStarter(items: List<ChatItem>, text: String): List<ChatItem> {
    val body = text.trim()
    if (body.isEmpty()) return items
    val idx = items.indexOfLast { it is ChatItem.User && it.text == body && !it.startsTurn }
    if (idx < 0) return items
    return items.mapIndexed { i, item ->
        if (i == idx && item is ChatItem.User) item.copy(startsTurn = true) else item
    }
}

/**
 * Fold one live user chunk.
 * Text still in [pending] is already on screen, so its echo is not added again.
 * A different chunk that arrives first is inserted before that bubble.
 */
/** Returns the pending text this chunk belongs to, once the agent has echoed it. */
fun placeLiveUserChunk(
    items: MutableList<ChatItem>,
    chunk: String,
    pending: MutableList<String>,
    at: String = "",
): String? {
    if (chunk.isEmpty()) return null
    val head = pending.firstOrNull()
    if (head != null) {
        if (head.startsWith(chunk)) {
            val rest = head.removePrefix(chunk)
            pending.removeAt(0)
            if (rest.isNotEmpty()) pending.add(0, rest)
            promoteStarterAt(items, head)
            return head
        }
        if (chunk.startsWith(head)) {
            pending.removeAt(0)
            val extra = chunk.removePrefix(head)
            val idx = items.indexOfLast { it is ChatItem.User && it.text == head }
            if (idx >= 0) {
                val user = items[idx] as ChatItem.User
                items[idx] = user.copy(text = user.text + extra, startsTurn = true)
            } else if (extra.isNotEmpty()) {
                items += ChatItem.User(extra, at = at)
            }
            return head
        }
        val last = items.lastOrNull()
        if (last is ChatItem.User) {
            items.add(items.lastIndex, ChatItem.User(chunk, at = at))
            return null
        }
    }
    val last = items.lastOrNull()
    if (last is ChatItem.User) {
        if (last.text == chunk) return null
        items[items.lastIndex] = last.copy(text = last.text + chunk)
    } else {
        items += ChatItem.User(chunk, at = at)
    }
    return null
}

/** Keep a user bubble history does not contain yet. A trimmed window must not wipe it. */
fun retainOutgoingTail(merged: List<ChatItem>, current: List<ChatItem>): List<ChatItem> {
    val have = merged.filterIsInstance<ChatItem.User>().map { it.text }
    fun known(text: String) = have.any { it == text || (text.isNotEmpty() && it.startsWith(text)) }
    val localUsers = current.filterIsInstance<ChatItem.User>()
    val lastKnown = localUsers.indexOfLast { known(it.text) }
    val missing = when {
        lastKnown >= 0 -> localUsers.drop(lastKnown + 1).filter { !known(it.text) }
        have.isEmpty() -> localUsers
        else -> emptyList()
    }
    if (missing.isEmpty()) return merged
    return merged + missing
}

/** Drop one not-yet-echoed bubble, for example when its queue entry is discarded. */
fun dropOutgoingUser(items: List<ChatItem>, pending: MutableList<String>, text: String): List<ChatItem> {
    val body = text.trim()
    if (body.isEmpty()) return items
    val pendingAt = pending.indexOf(body)
    if (pendingAt < 0) return items
    pending.removeAt(pendingAt)
    val idx = items.indexOfLast { it is ChatItem.User && it.text == body }
    if (idx < 0) return items
    if (items.drop(idx + 1).any { it !is ChatItem.User }) return items
    return items.filterIndexed { i, _ -> i != idx }
}

fun retitleOutgoingUser(
    items: List<ChatItem>,
    pending: MutableList<String>,
    from: String,
    to: String,
): List<ChatItem> {
    val old = from.trim()
    val body = to.trim()
    if (old.isEmpty() || body.isEmpty()) return items
    val pendingAt = pending.indexOf(old)
    if (pendingAt < 0) return items
    pending[pendingAt] = body
    val idx = items.indexOfLast { it is ChatItem.User && it.text == old }
    if (idx < 0) return items
    if (items.drop(idx + 1).any { it !is ChatItem.User }) return items
    return items.mapIndexed { i, item ->
        if (i == idx && item is ChatItem.User) item.copy(text = body) else item
    }
}

fun finishStreaming(items: MutableList<ChatItem>) {
    val last = items.lastOrNull()
    if (last is ChatItem.Assistant && last.streaming) {
        items[items.lastIndex] = last.copy(streaming = false)
    }
}
