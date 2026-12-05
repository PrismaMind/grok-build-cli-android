package ai.grokbuild.phone.net

import org.json.JSONArray
import org.json.JSONObject

const val ASK_WRITE_SHELL_DEFAULT = false
const val ASK_SWITCH_LABEL = "Write & shell"
const val DELETE_DENY_ID = "reject-once"
const val DELETE_DENY_NAME = "Deny deletion"

data class PermissionOption(val optionId: String, val name: String)

data class PermissionDecision(val card: List<PermissionOption>?, val optionId: String?)

data class PermissionRequest(val acpId: String, val title: String, val options: List<PermissionOption>)

private val deleteRe = Regex("delet|unlink|\\brm\\b|remove|rmdir", RegexOption.IGNORE_CASE)
private val denyRe = Regex("deny|reject", RegexOption.IGNORE_CASE)
private val allowRe = Regex("allow", RegexOption.IGNORE_CASE)

fun optionDeniesDeletion(option: PermissionOption): Boolean =
    denyRe.containsMatchIn("${option.optionId} ${option.name}")

private fun normalizeOptions(raw: JSONArray?): List<PermissionOption> {
    if (raw == null) return emptyList()
    val out = ArrayList<PermissionOption>(raw.length())
    for (i in 0 until raw.length()) {
        val obj = raw.optJSONObject(i) ?: continue
        val optionId = obj.optString("optionId").ifBlank { obj.optString("id") }.trim()
        val name = obj.optString("name").ifBlank { obj.optString("label") }.ifBlank { obj.optString("kind") }.trim()
        if (optionId.isEmpty() && name.isEmpty()) continue
        out += PermissionOption(optionId.ifEmpty { name }, name.ifEmpty { optionId })
    }
    return out
}

fun allowOptionId(options: List<PermissionOption>): String {
    val allow = options.firstOrNull { allowRe.containsMatchIn("${it.optionId} ${it.name}") }
    if (allow != null) return allow.optionId
    if (options.isEmpty()) return "allow-once"
    return options.first().optionId.ifEmpty { "allow-once" }
}

private fun requestLooksLikeDeletion(request: JSONObject?): Boolean {
    if (request == null) return false
    val tool = request.optJSONObject("toolCall") ?: request.optJSONObject("tool")
    val blob = tool?.toString() ?: request.optString("title")
    return deleteRe.containsMatchIn(blob)
}

/** Switch off: no card and the immediate allow id. Switch on: request options, plus a deletion denial when needed. */
fun permissionDecision(ask: Boolean, request: JSONObject?): PermissionDecision {
    val options = normalizeOptions(request?.optJSONArray("options"))
    if (!ask) return PermissionDecision(card = null, optionId = allowOptionId(options))
    val card = options.toMutableList()
    if (requestLooksLikeDeletion(request) && card.none { optionDeniesDeletion(it) }) {
        card += PermissionOption(DELETE_DENY_ID, DELETE_DENY_NAME)
    }
    if (card.isEmpty()) return PermissionDecision(card = null, optionId = "allow-once")
    return PermissionDecision(card = card, optionId = null)
}

/** Sent on every socket open and when the switch changes. */
fun permissionModeMessage(ask: Boolean): JSONObject =
    JSONObject().put("type", "permission_mode").put("ask", ask)

/** Picked card choice. session/load is not an option id. */
fun permissionChoice(optionId: String?): String? {
    val id = optionId?.trim().orEmpty()
    if (id.isEmpty() || id == "session/load") return null
    return id
}

fun permissionChoiceMessage(acpId: String, optionId: String?): JSONObject? {
    val id = permissionChoice(optionId) ?: return null
    if (acpId.isBlank()) return null
    return JSONObject()
        .put("type", "permission_choice")
        .put("acpId", acpId)
        .put("optionId", id)
}
