package ai.grokbuild.phone.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import ai.grokbuild.phone.net.webUrl

private const val CHROME = "com.android.chrome"

/** Opens an http(s) address in Chrome, then in the default browser. */
fun Context.openWebPage(raw: String) {
    val url = webUrl(raw) ?: return
    val uri = Uri.parse(url)
    if (uri.scheme != "http" && uri.scheme != "https") return
    val view = Intent(Intent.ACTION_VIEW, uri)
    try {
        startActivity(Intent(view).setPackage(CHROME))
    } catch (_: ActivityNotFoundException) {
        try {
            startActivity(view)
        } catch (_: ActivityNotFoundException) {
            // No browser can take the address.
        }
    }
}
