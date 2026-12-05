package ai.grokbuild.phone.update

/**
 * Android `pm grant` does not fill Shizuku's own allow list.
 * Ask only when the binder is up, the list still says no, and the user has not chosen "don't ask again".
 */
fun shouldAskShizuku(ping: Boolean, permitted: Boolean, permanentlyDenied: Boolean): Boolean =
    ping && !permitted && !permanentlyDenied

/** One line the probe writes. The update button uses the same ping and permission checks. */
fun shizukuProbeText(
    versionName: String,
    versionCode: Int,
    ping: Boolean,
    permitted: Boolean,
    exec: Boolean,
): String {
    val ready = ping && permitted
    return "version=$versionName code=$versionCode ping=$ping permitted=$permitted ready=$ready exec=$exec"
}
