package ai.grokbuild.phone.net

import org.json.JSONObject

/** Whole-number subscription usage from a bridge event. Missing or out of range stays hidden. */
fun subscriptionUsagePercent(obj: JSONObject): Int? {
    if (!obj.has("usagePercent") || obj.isNull("usagePercent")) return null
    val percent = obj.optInt("usagePercent", -1)
    if (percent !in 0..100) return null
    return percent
}
