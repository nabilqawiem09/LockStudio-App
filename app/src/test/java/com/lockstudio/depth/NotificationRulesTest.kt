package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class NotificationRulesTest {
    private val rules = NotificationRules(NotificationRules.FIRST, setOf("a.mail"), setOf("Mak"))
    private data class N(val pkg: String, val who: String = "", val category: String = "")
    private fun arrange(mode: String, vararg items: N) = NotificationRulesPolicy.arrange(items.toList(), rules.copy(mode = mode),
        { NotificationRulesPolicy.important(rules, it.pkg, it.category, listOf(it.who)) }, { it.category == "call" })
    private val chat = N("chat", "Ali"); private val mum = N("chat", " mak "); private val mail = N("a.mail"); private val call = N("dialer", category = "call")

    @Test fun importantOnesComeFirstAndKeepTheirOrder() =
        assertEquals(listOf(mum, mail, chat), arrange(NotificationRules.FIRST, chat, mum, mail))
    @Test fun onlyImportantOnes() = assertEquals(listOf(mail, call), arrange(NotificationRules.ONLY, chat, mail, call))
    @Test fun noneStillShowsACall() = assertEquals(listOf(call), arrange(NotificationRules.NONE, chat, mail, call))
    @Test fun nothingChangesByDefault() = assertEquals(listOf(chat, mum, call), arrange(NotificationRules.ALL, chat, mum, call))
    @Test fun aHiddenNameNeverMatches() = assertFalse(NotificationRulesPolicy.important(rules, "chat", "", emptyList()))

    private fun past(key: String, at: Long, body: String = "") = PastNotification(key, at, "p", "App", "T", body)
    @Test fun theHistoryIsBoundedAndForgets() {
        val one = NotificationHistoryPolicy.add(emptyList(), past("k", 1, "a"))
        assertEquals(1, NotificationHistoryPolicy.add(one, past("k", 2, "a")).size)
        assertEquals(2, NotificationHistoryPolicy.add(one, past("k", 2, "b")).size)
        var many = emptyList<PastNotification>()
        repeat(600) { many = NotificationHistoryPolicy.add(many, past("k$it", it.toLong())) }
        assertEquals(NotificationHistoryPolicy.LIMIT, many.size)
        val day = 86_400_000L
        assertEquals(listOf(day * 5), NotificationHistoryPolicy.keep(listOf(past("a", day * 5), past("b", day)), day * 6, 3).map { it.at })
        assertTrue(NotificationHistoryPolicy.keep(one, 2, 0).isEmpty())
    }
    @Test fun historyStaysOutOfBackups() = assertFalse(BackupFormat.file("notification_history.json"))

    @Test fun nowBarOrder() {
        val natural = NowBarActivities.list.map { it.first }
        assertEquals(natural, NowBarActivities.order(null))
        val order = NowBarActivities.order("media,charging")
        assertEquals(natural.toSet(), order.toSet())
        assertTrue(order.indexOf("media") < order.indexOf("charging"))
        assertEquals(listOf("call", "media", "focus"), NowBarActivities.sort(listOf("focus", "call", "media"), "media,focus") { it })
        assertEquals(listOf("focus", "media"), NowBarActivities.sort(listOf("focus", "media"), null) { it })
        assertEquals(.5f, NowBarActivities.percent(50, 100, false), 0f)
        assertEquals(-1f, NowBarActivities.percent(0, 0, false), 0f)
        assertEquals(-1f, NowBarActivities.percent(5, 10, true), 0f)
    }
}
