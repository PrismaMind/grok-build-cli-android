package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskNoticeTest {
    @Test
    fun finishedTurnIsOneThatWasNotStoppedAndHasNoQueue() {
        assertTrue(taskDone(stopped = false, queueLeft = 0))
        assertFalse(taskDone(stopped = true, queueLeft = 0))
        assertFalse(taskDone(stopped = false, queueLeft = 2))
    }

    @Test
    fun noticeStaysOffTheOpenChatAndShowsEverywhereElse() {
        assertFalse(showTaskNotice(inForeground = true, openSessionId = "a", finishedSessionId = "a"))
        assertTrue(showTaskNotice(inForeground = true, openSessionId = "b", finishedSessionId = "a"))
        assertTrue(showTaskNotice(inForeground = true, openSessionId = null, finishedSessionId = "a"))
        assertTrue(showTaskNotice(inForeground = false, openSessionId = "a", finishedSessionId = "a"))
        assertFalse(showTaskNotice(inForeground = false, openSessionId = null, finishedSessionId = ""))
    }

    @Test
    fun listenerStopWaitsUntilTheServiceHasPromoted() {
        assertFalse(listenerMayStop(promoted = false))
        assertTrue(listenerMayStop(promoted = true))
    }

    @Test
    fun listenerStaysWhileAQueueOrAnotherSessionRemains() {
        assertFalse(keepListener(queueLeft = 0, othersWorking = false))
        assertTrue(keepListener(queueLeft = 1, othersWorking = false))
        assertTrue(keepListener(queueLeft = 0, othersWorking = true))
        assertTrue(keepListener(queueLeft = 0, othersWorking = false, holding = true))
        assertFalse(listenerNeeded(sessionBusy = false, holding = false))
        assertTrue(listenerNeeded(sessionBusy = false, holding = true))
        assertTrue(listenerNeeded(sessionBusy = true, holding = false))
    }

    @Test
    fun permissionAskIsOnceThenTheSystemOrTheAppSettings() {
        assertFalse(askNotificationPermission(sdk = 32, granted = false, askedBefore = false))
        assertTrue(askNotificationPermission(sdk = 33, granted = false, askedBefore = false))
        assertFalse(askNotificationPermission(sdk = 33, granted = true, askedBefore = false))
        assertFalse(askNotificationPermission(sdk = 33, granted = false, askedBefore = true))
        assertEquals(NotificationAsk.None, notificationAsk(32, granted = false, askedBefore = false, showRationale = false))
        assertEquals(NotificationAsk.None, notificationAsk(33, granted = true, askedBefore = false, showRationale = false))
        assertEquals(NotificationAsk.System, notificationAsk(33, granted = false, askedBefore = false, showRationale = false))
        assertEquals(NotificationAsk.System, notificationAsk(33, granted = false, askedBefore = true, showRationale = true))
        assertEquals(NotificationAsk.AppSettings, notificationAsk(33, granted = false, askedBefore = true, showRationale = false))
    }

    @Test
    fun dismissedCardStartsOverAndAPostedCardAppends() {
        val first = TaskNotice("a", "Alfa", "hotovo a")
        val second = TaskNotice("b", "Beta", "")
        val posted = nextTaskNotices(stillPosted = true, posted = listOf(first), next = second)
        assertEquals(listOf(first, second), posted)
        val fresh = nextTaskNotices(stillPosted = false, posted = listOf(first), next = second)
        assertEquals(listOf(second), fresh)
        val many = (1..TASK_NOTICE_LIMIT).map { TaskNotice("s$it", "S$it", "") }
        val trimmed = nextTaskNotices(stillPosted = true, posted = many, next = TaskNotice("z", "Zed", "poslední"))
        assertEquals(TASK_NOTICE_LIMIT, trimmed.size)
        assertEquals("z", trimmed.last().sessionId)
        assertEquals("s2", trimmed.first().sessionId)
    }

    @Test
    fun tapCarriesTheSessionAndABlankIdOpensTheList() {
        assertEquals("grokbuild://open?session=abc", taskOpenData("abc"))
        assertEquals("grokbuild://open?session=", taskOpenData("  "))
        assertEquals("abc", taskSessionFromOpen(hasExtra = true, extra = "abc", data = null))
        assertEquals("", taskSessionFromOpen(hasExtra = true, extra = "", data = "grokbuild://open?session=abc"))
        assertEquals("abc", taskSessionFromOpen(hasExtra = false, extra = null, data = taskOpenData("abc")))
        assertEquals("", taskSessionFromOpen(hasExtra = false, extra = null, data = taskOpenData("")))
        assertEquals(null, taskSessionFromOpen(hasExtra = false, extra = null, data = null))
    }

    @Test
    fun oneSessionOpensThatChatAndSeveralOpenTheList() {
        val one = taskNoticeCopy(listOf(TaskNotice("a", "Alfa", "řádka\nvýsledku")))
        assertEquals("Alfa", one.title)
        assertEquals("řádka výsledku", one.text)
        assertEquals("a", one.openSessionId)
        assertEquals(listOf("Alfa — řádka výsledku"), one.lines)
        val bare = taskNoticeCopy(listOf(TaskNotice("b", "Beta", "")))
        assertEquals("Done", bare.text)
        assertEquals(listOf("Beta"), bare.lines)
        val two = taskNoticeCopy(
            listOf(
                TaskNotice("a", "Alfa", "první"),
                TaskNotice("b", "  ", "druhá"),
            ),
        )
        assertEquals("Completed · 2", two.title)
        assertEquals("", two.openSessionId)
        assertEquals("Session — druhá", two.lines.last())
    }

    @Test
    fun snippetUsesTheLastFinishedAssistantLine() {
        val items = listOf(
            ChatItem.Assistant("starší"),
            ChatItem.Assistant("ještě píšu", streaming = true),
            ChatItem.User("doplnění"),
            ChatItem.Assistant("  hotovo\nna dvou řádcích  "),
        )
        assertEquals("hotovo na dvou řádcích", assistantSnippet(items))
        assertEquals("", assistantSnippet(listOf(ChatItem.Assistant("píšu", streaming = true))))
    }
}
