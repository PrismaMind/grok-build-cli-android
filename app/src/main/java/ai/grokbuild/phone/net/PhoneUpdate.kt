package ai.grokbuild.phone.net

data class UpdateOffer(
    val newer: Boolean,
    val notice: String,
)

data class UpdateStep(
    val phase: String,
    val fraction: Float,
    val label: String,
)

/** Keep the further position. A late earlier step does not pull the bar back. */
fun mergeUpdateFraction(current: Float, incoming: Float): Float {
    if (incoming.isNaN()) return current
    val next = incoming.coerceIn(0f, 1f)
    if (current < 0f) return next
    return maxOf(current, next)
}

/** While the APK upload has no byte count, creep toward the install step. */
fun pushCreepFraction(start: Float, step: Int, steps: Int, cap: Float = 0.74f): Float {
    if (steps <= 0) return start.coerceIn(0f, cap)
    val done = step.coerceIn(0, steps).toFloat() / steps.toFloat()
    val from = start.coerceIn(0f, cap)
    return (from + (cap - from) * done).coerceIn(from, cap)
}

/**
 * The settings button installs only when the drop versionCode is higher.
 * The notice stays off the connection status line.
 */
fun updateOffer(
    installedCode: Int,
    installedName: String,
    available: Boolean,
    remoteCode: Int,
    remoteName: String,
    error: String,
): UpdateOffer {
    if (!available) {
        val why = error.trim().ifBlank { "Update package unavailable on PC." }
        return UpdateOffer(false, why)
    }
    if (remoteCode > installedCode) {
        return UpdateOffer(
            true,
            "PC has $remoteName ($remoteCode). Installed is $installedName ($installedCode).",
        )
    }
    if (remoteCode == installedCode) {
        return UpdateOffer(false, "Version $installedName is up to date.")
    }
    return UpdateOffer(false, "PC has an older version $remoteName ($remoteCode).")
}
