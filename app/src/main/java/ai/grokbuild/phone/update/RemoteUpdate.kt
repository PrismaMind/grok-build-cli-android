package ai.grokbuild.phone.update

/** Shell: am start -n ai.grokbuild.phone/.MainActivity -a ai.grokbuild.phone.DEV_UPDATE */
const val REMOTE_UPDATE_ACTION = "ai.grokbuild.phone.DEV_UPDATE"

const val REMOTE_UPDATE_LOG = "GrokBuild.Update"

/** Release builds ignore the action. A normal launcher open is not an update. */
fun remoteUpdateRequested(debug: Boolean, action: String?): Boolean =
    debug && action == REMOTE_UPDATE_ACTION

/**
 * A second remote start must not restart an install that is already on the bar.
 * A version check uses fraction -1, so a remote start may replace that check.
 */
fun remoteInstallBlocked(updateBusy: Boolean, updateFraction: Float): Boolean =
    updateBusy && updateFraction >= 0f
