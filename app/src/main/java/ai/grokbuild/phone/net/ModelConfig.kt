package ai.grokbuild.phone.net

data class CatalogModel(
    val id: String,
    val name: String,
    val efforts: List<String>,
    val windows: List<String> = emptyList(),
)

data class HeaderControl(
    val id: String,
    val choices: List<String>,
)

data class ConfigCall(
    val method: String,
    val sessionId: String,
    val configId: String,
    val value: String,
    val modelId: String = "",
    val contextWindow: Long = 0,
)

private fun asMap(value: Any?): Map<*, *>? = value as? Map<*, *>

private fun asList(value: Any?): List<*>? = value as? List<*>

fun modelStateOf(payload: Any?): Map<*, *>? {
    val root = asMap(payload) ?: return null
    if (asList(root["availableModels"]) != null || asList(root["available_models"]) != null) return root
    val meta = asMap(root["_meta"]) ?: asMap(root["meta"])
    val nested = meta?.let { asMap(it["modelState"]) }
    if (nested != null) return nested
    return asMap(root["modelState"])
}

private fun modelMeta(model: Map<*, *>): Map<*, *> =
    asMap(model["_meta"]) ?: asMap(model["meta"]) ?: emptyMap<String, Any>()

private fun effortId(item: Any?): String {
    if (item is String) return item.trim()
    val obj = asMap(item) ?: return ""
    val id = obj["id"] ?: obj["value"]
    return if (id is String) id.trim() else ""
}

private fun effortsOf(model: Map<*, *>): List<String> {
    val meta = modelMeta(model)
    if (meta["supportsReasoningEffort"] == false) return emptyList()
    val raw = asList(meta["reasoningEfforts"]) ?: asList(meta["reasoning_efforts"]) ?: return emptyList()
    val out = ArrayList<String>()
    for (item in raw) {
        val id = effortId(item)
        if (id.isEmpty() || id.startsWith("/")) continue
        if (!out.contains(id)) out.add(id)
    }
    return out
}

private fun windowToken(item: Any?): String {
    val text = when (item) {
        is String -> item.trim()
        is Number -> {
            val whole = item.toLong()
            if (item.toDouble() != whole.toDouble() || whole <= 0) return ""
            whole.toString()
        }
        else -> return ""
    }
    if (text.isEmpty() || text.startsWith("/") || text.any { !it.isDigit() } || text.startsWith("0")) return ""
    return text.toLongOrNull()?.takeIf { it > 0 }?.toString() ?: ""
}

private fun windowsOf(model: Map<*, *>): List<String> {
    val meta = modelMeta(model)
    val raw = asList(meta["contextWindows"]) ?: asList(meta["context_windows"]) ?: return emptyList()
    val out = ArrayList<String>()
    for (item in raw) {
        val token = windowToken(item)
        if (token.isEmpty() || out.contains(token)) continue
        out.add(token)
    }
    return out
}

/** Short label for a token count. 500000 is 500k, 1000000 is 1m. */
fun windowLabel(tokens: String): String {
    val n = tokens.toLongOrNull() ?: return tokens
    if (n <= 0) return tokens
    if (n % 1_000_000L == 0L) return "${n / 1_000_000L}m"
    if (n % 1_000L == 0L) return "${n / 1_000L}k"
    return n.toString()
}

/** Models, the efforts each model reports, and the windows it offers. */
fun readModelOffers(payload: Any?): List<CatalogModel> {
    val state = modelStateOf(payload) ?: return emptyList()
    val entries = asList(state["availableModels"]) ?: asList(state["available_models"]) ?: return emptyList()
    val offers = ArrayList<CatalogModel>()
    for (entry in entries) {
        val model = asMap(entry) ?: continue
        val id = (model["modelId"] as? String ?: model["model_id"] as? String ?: model["id"] as? String)
            ?.trim()
            .orEmpty()
        if (id.isEmpty()) continue
        val name = (model["name"] as? String)?.trim().orEmpty().ifEmpty { id }
        offers.add(CatalogModel(id = id, name = name, efforts = effortsOf(model), windows = windowsOf(model)))
    }
    return offers
}

/** Model, effort, and a window control when the selected model offers more than one size. */
fun headerControls(models: List<CatalogModel>, selectedModelId: String): List<HeaderControl> {
    val selected = models.find { it.id == selectedModelId }
    val controls = mutableListOf(
        HeaderControl(id = "model", choices = models.map { it.id }),
        HeaderControl(id = "reasoning_effort", choices = selected?.efforts ?: emptyList()),
    )
    val windows = selected?.windows ?: emptyList()
    if (windows.size > 1) controls.add(HeaderControl(id = "context_window", choices = windows))
    return controls
}

fun configCall(sessionId: String, configId: String, value: String, modelId: String = ""): ConfigCall {
    val picked = value.trim()
    if (picked.isEmpty() || picked.startsWith("/")) throw IllegalArgumentException("bad config value")
    if (configId == "model" || configId == "reasoning_effort") {
        return ConfigCall(
            method = "session/set_config_option",
            sessionId = sessionId,
            configId = configId,
            value = picked,
        )
    }
    if (configId == "context_window") {
        val model = modelId.trim()
        if (model.isEmpty() || model.startsWith("/")) throw IllegalArgumentException("modelId required")
        val window = picked.toLongOrNull()
        if (window == null || window <= 0 || picked.startsWith("0") || picked.any { !it.isDigit() }) {
            throw IllegalArgumentException("bad config value")
        }
        return ConfigCall(
            method = "session/set_model",
            sessionId = sessionId,
            configId = configId,
            value = picked,
            modelId = model,
            contextWindow = window,
        )
    }
    throw IllegalArgumentException("unsupported configId")
}

fun ConfigCall.isPrompt(): Boolean =
    method.contains("prompt") || value.startsWith("/") || configId.startsWith("/") ||
        value.contains("/model") || value.contains("/effort")
