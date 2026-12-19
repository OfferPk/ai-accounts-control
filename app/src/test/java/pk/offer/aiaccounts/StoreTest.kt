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
    fun parseReportCountsDroppedRowsAndDuplicateNames() {
        val json = """
            {"app":"ai-accounts-control","schema":1,"exportedAt":12345,
             "accounts":[
               {"id":"a1","name":"Claude 1","service":"Claude"},
               {"id":"a2","name":"claude 1","service":"Claude"},
               {"id":"a3","name":"CLAUDE 1","service":"Claude"},
               {"id":"","name":"No id"},
               "broken"
             ],
             "commands":[
               {"id":"c1","accountId":"a1","text":"real"},
               {"id":"c2","accountId":"missing","text":"orphan"}
             ],
             "activity":[
               {"id":"x1","urdu":"ا","english":"a","at":1},
               {"id":"x2","urdu":"","english":"","at":2}
             ]}
        """.trimIndent()
        val report = Store.parseReport(json)!!
        assertEquals(12345L, report.exportedAt)
        assertEquals(3, report.data.accounts.size)
        assertEquals(2, report.droppedAccounts)
        assertEquals(1, report.droppedCommands)
        assertEquals(1, report.droppedActivity)
        assertEquals(4, report.droppedTotal)
        assertEquals(2, report.duplicateNames)
    }

    @Test
    fun wrongTypeSectionsRejectWholeBackup() {
        // "commands" as an object must never read as an empty command list.
        val badCommands = """{"app":"ai-accounts-control","schema":1,
            "accounts":[],"commands":{"c1":{}}}"""
        assertEquals(null, Store.parseReport(badCommands))
        assertEquals(null, Store.fromJson(badCommands))
        val badActivity = """{"app":"ai-accounts-control","schema":1,
            "accounts":[],"commands":[],"activity":"nope"}"""
        assertEquals(null, Store.parseReport(badActivity))
        // Missing sections stay valid (old backups).
        val ok = """{"app":"ai-accounts-control","schema":1,"accounts":[]}"""
        assertTrue(Store.parseReport(ok) != null)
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

    @Test
    fun lastOpenedAndStateSinceRoundTripAndOldBackupReadsZero() {
        val data = sample()
        data.accounts[0].lastOpenedAt = 111222333L
        data.accounts[0].stateSince = 444555666L
        val restored = Store.fromJson(Store.toJson(data, 9999L))!!
        assertEquals(111222333L, restored.accounts[0].lastOpenedAt)
        assertEquals(444555666L, restored.accounts[0].stateSince)
        assertEquals(0L, restored.accounts[1].lastOpenedAt)
        // Old backup without the new fields still imports, as 0.
        val old = """{"app":"ai-accounts-control","schema":1,
            "accounts":[{"id":"a1","name":"Claude 1","service":"Claude"}],
            "commands":[]}"""
        val oldRestored = Store.fromJson(old)!!
        assertEquals(0L, oldRestored.accounts[0].lastOpenedAt)
        assertEquals(0L, oldRestored.accounts[0].stateSince)
    }

    @Test
    fun deletedSlotRoundTrip() {
        val data = sample()
        // Account undo copy: only that account and its commands.
        val accountCopy = Store.fromJson(
            Store.deletedAccountJson(data, data.accounts[0], 8888L)
        )!!
        assertEquals(1, accountCopy.accounts.size)
        assertEquals("Claude 1", accountCopy.accounts[0].name)
        assertEquals(1, accountCopy.commands.size)
        assertEquals("رپورٹ بناؤ", accountCopy.commands[0].text)
        // Command undo copy parses exactly, account snapshot included.
        val commandCopy = Store.fromJson(
            Store.deletedCommandJson(data, data.commands[1], 8888L)
        )!!
        assertEquals(1, commandCopy.commands.size)
        assertEquals("c2", commandCopy.commands[0].id)
        assertEquals("a2", commandCopy.commands[0].accountId)
        assertEquals(CommandStatus.DONE, commandCopy.commands[0].status)
        // A normal backup still imports after undo copies exist.
        assertEquals(2, Store.fromJson(Store.toJson(data, 9999L))!!.accounts.size)
    }
}
