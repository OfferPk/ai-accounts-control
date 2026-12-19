package pk.offer.aiaccounts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pk.offer.aiaccounts.core.Account
import pk.offer.aiaccounts.core.AccountState
import pk.offer.aiaccounts.core.AppData
import pk.offer.aiaccounts.core.CommandItem
import pk.offer.aiaccounts.core.CommandStatus
import pk.offer.aiaccounts.core.Logic
import pk.offer.aiaccounts.core.Store

class StoreTest {

    private fun sample(): AppData {
        val data = AppData(
            accounts = mutableListOf(
                Account(
                    "a1", "Claude 1", "Claude", "https://claude.ai", true,
                    AccountState.OPEN, "کریڈٹ آدھا رہ گیا", false, 1000L
                ),
                Account(
                    "a2", "Gemini گھر والا", "Gemini", "https://gemini.google.com", false,
                    AccountState.PERMISSION, "", true, 2000L, creditResetAt = 123456789L
                )
            ),
            commands = mutableListOf(
                CommandItem("c1", "a1", "رپورٹ بناؤ", CommandStatus.RUNNING, 3000L, 4000L),
                CommandItem("c2", "a2", "Check the sheet", CommandStatus.DONE, 5000L, 6000L)
            )
        )
        Logic.addActivity(data, "اکاؤنٹ شامل ہوا: Claude 1", "Account added: Claude 1", 7000L)
        return data
    }

    @Test
    fun backupRoundTripKeepsEverythingIncludingUrdu() {
        val json = Store.toJson(sample(), 9999L)
        val restored = Store.fromJson(json)
        assertTrue(restored != null)
        restored!!
        assertEquals(2, restored.accounts.size)
        assertEquals("Claude 1", restored.accounts[0].name)
        assertEquals("کریڈٹ آدھا رہ گیا", restored.accounts[0].creditNote)
        assertEquals(AccountState.PERMISSION, restored.accounts[1].state)
        assertFalse(restored.accounts[1].isOn)
        assertTrue(restored.accounts[1].creditLow)
        assertEquals(123456789L, restored.accounts[1].creditResetAt)
        assertEquals(0L, restored.accounts[0].creditResetAt)
        assertEquals(2, restored.commands.size)
        assertEquals("رپورٹ بناؤ", restored.commands[0].text)
        assertEquals(CommandStatus.DONE, restored.commands[1].status)
        assertEquals(1, restored.activity.size)
        assertEquals(7000L, restored.activity[0].at)
    }

    @Test
    fun backupNeverContainsPasswordField() {
        val json = Store.toJson(sample(), 1L).lowercase()
        assertFalse(json.contains("password"))
        assertFalse(json.contains("پاس ورڈ"))
    }

    @Test
    fun wrongOrBrokenBackupIsRejected() {
        assertNull(Store.fromJson(""))
        assertNull(Store.fromJson("not json"))
        assertNull(Store.fromJson("{}"))
        assertNull(Store.fromJson("""{"app":"other-app","schema":1,"accounts":[]}"""))
        assertNull(Store.fromJson("""{"app":"ai-accounts-control","schema":99,"accounts":[]}"""))
        assertNull(Store.fromJson("""{"app":"ai-accounts-control","schema":1}"""))
    }

    @Test
    fun emptyBackupIsValid() {
        val restored = Store.fromJson(
            """{"app":"ai-accounts-control","schema":1,"accounts":[],"commands":[]}"""
        )
        assertTrue(restored != null)
        assertEquals(0, restored!!.accounts.size)
    }

    @Test
    fun brokenRowsAndOrphanCommandsAreSkipped() {
        val json = """
            {"app":"ai-accounts-control","schema":1,
             "accounts":[
               {"id":"a1","name":"Good","service":"Claude","url":"https://claude.ai",
                "isOn":true,"state":"OPEN","creditNote":"","creditLow":false,"createdAt":1},
               {"id":"","name":"No id"},
               {"id":"a1","name":"Duplicate id"},
               {"id":"a2","name":"  "}
             ],
             "commands":[
               {"id":"c1","accountId":"a1","text":"real","status":"PENDING",
                "createdAt":2,"updatedAt":2},
               {"id":"c2","accountId":"missing","text":"orphan","status":"PENDING",
                "createdAt":3,"updatedAt":3},
               {"id":"c3","accountId":"a1","text":"  ","status":"PENDING",
                "createdAt":4,"updatedAt":4}
             ]}
        """.trimIndent()
        val restored = Store.fromJson(json)!!
        assertEquals(1, restored.accounts.size)
        assertEquals("Good", restored.accounts[0].name)
        assertEquals(1, restored.commands.size)
        assertEquals("real", restored.commands[0].text)
    }

    @Test
    fun unknownStateAndStatusFallBackSafely() {
        val json = """
            {"app":"ai-accounts-control","schema":1,
             "accounts":[{"id":"a1","name":"A","state":"WEIRD","url":"javascript:alert(1)"}],
             "commands":[{"id":"c1","accountId":"a1","text":"x","status":"WEIRD"}]}
        """.trimIndent()
        val restored = Store.fromJson(json)!!
        assertEquals(AccountState.CLOSED, restored.accounts[0].state)
        assertEquals("", restored.accounts[0].url)
        assertEquals(CommandStatus.PENDING, restored.commands[0].status)
    }
}
