package ai.grokbuild.phone.net

fun phoneHost(saved: String?, builtIn: String): String {
    val host = saved?.trim().orEmpty()
    if (host.isEmpty()) return builtIn
    return host
}

/** IPv6 literals need brackets in an http URL. A hostname or IPv4 does not. */
fun hostInUrl(host: String): String {
    val h = host.trim()
    if (h.isEmpty()) return h
    if (h.startsWith("[") && h.endsWith("]")) return h
    if (':' in h) return "[$h]"
    return h
}
