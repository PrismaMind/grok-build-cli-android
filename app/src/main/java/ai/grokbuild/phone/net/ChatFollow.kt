package ai.grokbuild.phone.net

/** True when the last row is on screen, with a few pixels of slack. */
fun chatIsAtEnd(
    totalItems: Int,
    lastVisibleIndex: Int?,
    lastVisibleBottom: Int,
    viewportEnd: Int,
    slopPx: Int = 48,
): Boolean {
    if (totalItems <= 0) return true
    if (lastVisibleIndex == null || lastVisibleIndex < totalItems - 1) return false
    return lastVisibleBottom <= viewportEnd + slopPx
}

/**
 * Stay at the end only while the reader is already there.
 * A scroll the app itself started does not count as leaving the history.
 */
fun nextChatStick(atEnd: Boolean, scrolling: Boolean, programmatic: Boolean, stick: Boolean): Boolean {
    if (atEnd) return true
    if (programmatic) return stick
    if (scrolling) return false
    return stick
}

/** Last LazyColumn index, including the working-status row when it is shown. */
fun chatScrollTarget(chatSize: Int, showStatusRow: Boolean): Int {
    val extra = if (showStatusRow) 1 else 0
    return chatSize + extra - 1
}

fun chatTailMark(item: ChatItem?): Int = when (item) {
    null -> 0
    is ChatItem.User -> item.text.length
    is ChatItem.Assistant -> item.text.length + item.footer.length
    is ChatItem.Thought -> item.text.length
    is ChatItem.Tool -> item.output.length + item.status.length
    is ChatItem.System -> item.text.length
}
