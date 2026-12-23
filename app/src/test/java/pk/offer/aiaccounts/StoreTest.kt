package pk.offer.aiaccounts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pk.offer.aiaccounts.core.Account
import pk.offer.aiaccounts.core.AccountState
import pk.offer.aiaccounts.core.ActivityKind
import pk.offer.aiaccounts.core.AgentRole
import pk.offer.aiaccounts.core.AppData
import pk.offer.aiaccounts.core.CommandItem
import pk.offer.aiaccounts.core.CommandStatus
import pk.offer.aiaccounts.core.Logic
import pk.offer.aiaccounts.core.ProjectKind
import pk.offer.aiaccounts.core.ProxyType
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
    fun importCutsSpaceAroundLinkAndKeepsFullPath() {
        // Same link rule on import as in the form (Chief, 2026-12-23).
        val data = sample()
        data.accounts[1].url = "  https://gemini.google.com/u/1/app  "
        val restored = Store.fromJson(Store.toJson(data, 9999L))
        assertTrue(restored != null)
        assertEquals(
            "https://gemini.google.com/u/1/app", restored!!.accounts[1].url
        )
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

    // ---------- v1.11 data limits + compact storage ----------

    @Test
    fun oversizeCountedExactlyButDataReturnedInFull() {
        // Beyond the hard ceiling the count is exact, yet the parsed
        // data still comes back whole: load/undo never lose records,
        // only the import flow refuses the file.
        val json = "{\"app\":\"ai-accounts-control\",\"schema\":1," +
            "\"accounts\":[{\"id\":\"a1\",\"name\":\"" + "n".repeat(501) +
            "\",\"service\":\"Claude\"}]," +
            "\"commands\":[{\"id\":\"" + "c".repeat(257) +
            "\",\"accountId\":\"a1\",\"text\":\"" + "t".repeat(20001) +
            "\"}]," +
            "\"activity\":[{\"id\":\"x1\",\"urdu\":\"" + "u".repeat(1001) +
            "\",\"english\":\"a\",\"at\":1}]}"
        val report = Store.parseReport(json)!!
        // name + command id + command text + activity text.
        assertEquals(4, report.oversizeFields)
        assertEquals(4, report.oversizeTotal)
        assertEquals(1, report.data.accounts.size)
        assertEquals(501, report.data.accounts[0].name.length)
        assertEquals(1, report.data.commands.size)
        assertEquals(20001, report.data.commands[0].text.length)
        assertEquals(1, report.data.activity.size)
        assertTrue(Store.fromJson(json) != null)
        // Record-count ceiling counted the same way, data still whole.
        val many = StringBuilder(
            "{\"app\":\"ai-accounts-control\",\"schema\":1,\"accounts\":["
        )
        for (i in 1..5001) {
            if (i > 1) many.append(",")
            many.append("{\"id\":\"a").append(i)
                .append("\",\"name\":\"Claude ").append(i).append("\"}")
        }
        many.append("],\"commands\":[]}")
        val bigReport = Store.parseReport(many.toString())!!
        assertEquals(1, bigReport.oversizeAccounts)
        assertEquals(5001, bigReport.data.accounts.size)
    }

    @Test
    fun overUiLimitInsideHardCeilingRoundTrips() {
        // 1001 accounts and a 200-char name: above the new-record limit,
        // inside the hard ceiling, so import is allowed with a warning
        // and nothing is cut.
        val data = AppData()
        for (i in 1..1001) {
            data.accounts.add(
                Account(
                    "a$i", if (i == 1) "n".repeat(200) else "Claude $i",
                    "Claude", "https://claude.ai", true,
                    AccountState.CLOSED, "", false, 1000L
                )
            )
        }
        val report = Store.parseReport(
            Store.toJson(data, 9999L, pretty = false)
        )!!
        assertEquals(0, report.oversizeTotal)
        assertTrue(report.overUiLimit)
        assertEquals(1001, report.data.accounts.size)
        assertEquals(200, report.data.accounts[0].name.length)
        // A normal backup is not over the limit.
        assertFalse(Store.parseReport(Store.toJson(sample(), 1L))!!.overUiLimit)
    }

    @Test
    fun compactJsonRoundTripsAndIsSmaller() {
        val pretty = Store.toJson(sample(), 9999L)
        val compact = Store.toJson(sample(), 9999L, pretty = false)
        assertTrue(compact.length < pretty.length)
        val restored = Store.fromJson(compact)!!
        assertEquals(2, restored.accounts.size)
        assertEquals("کریڈٹ آدھا رہ گیا", restored.accounts[0].creditNote)
        assertEquals(2, restored.commands.size)
        assertEquals(1, restored.activity.size)
        // Same schema either way; pretty stays the readable backup.
        assertTrue(pretty.contains("\n"))
        assertFalse(compact.contains("\n"))
    }

    @Test
    fun absurdTimestampsAreCoercedIntoRange() {
        val json = """
            {"app":"ai-accounts-control","schema":1,"exportedAt":-5,
             "accounts":[{"id":"a1","name":"A","createdAt":99999999999999,
               "creditResetAt":-1,"lastOpenedAt":99999999999999,
               "stateSince":-9}],
             "commands":[{"id":"c1","accountId":"a1","text":"x",
               "createdAt":-100,"updatedAt":99999999999999}],
             "activity":[{"id":"x1","urdu":"ا","english":"a",
               "at":99999999999999}]}
        """.trimIndent()
        val report = Store.parseReport(json)!!
        assertEquals(0L, report.exportedAt)
        assertEquals(Logic.MAX_TIMESTAMP_MS, report.data.accounts[0].createdAt)
        assertEquals(0L, report.data.accounts[0].creditResetAt)
        assertEquals(
            Logic.MAX_TIMESTAMP_MS, report.data.accounts[0].lastOpenedAt
        )
        assertEquals(0L, report.data.accounts[0].stateSince)
        assertEquals(0L, report.data.commands[0].createdAt)
        assertEquals(Logic.MAX_TIMESTAMP_MS, report.data.commands[0].updatedAt)
        assertEquals(Logic.MAX_TIMESTAMP_MS, report.data.activity[0].at)
        assertEquals(
            Logic.MAX_TIMESTAMP_MS, Logic.coerceTimestamp(Long.MAX_VALUE)
        )
        assertEquals(0L, Logic.coerceTimestamp(-1L))
    }

    @Test
    fun activity201Keeps200AndCountsOneDropped() {
        val json = StringBuilder(
            "{\"app\":\"ai-accounts-control\",\"schema\":1," +
                "\"accounts\":[],\"commands\":[],\"activity\":["
        )
        for (i in 0..200) {
            if (i > 0) json.append(",")
            json.append("{\"id\":\"x").append(i)
                .append("\",\"urdu\":\"u").append(i)
                .append("\",\"english\":\"e").append(i)
                .append("\",\"at\":").append(i).append("}")
        }
        json.append("]}")
        val report = Store.parseReport(json.toString())!!
        assertEquals(200, report.data.activity.size)
        assertEquals(1, report.droppedActivity)
        assertEquals("e0", report.data.activity.first().english)
        assertEquals("e199", report.data.activity.last().english)
    }

    @Test
    fun armyFieldsRoundTripThroughBackup() {
        val data = AppData(
            accounts = mutableListOf(
                Account(
                    "a1", "Muse 1", "Muse", "https://muse.ai", true,
                    AccountState.OPEN, "", false, 1000L,
                    role = AgentRole.COMMANDER, project = ProjectKind.ISP
                ),
                Account(
                    "a2", "Claude 1", "Claude", "https://claude.ai", true,
                    AccountState.OPEN, "", false, 2000L,
                    role = AgentRole.MUSIC, project = ProjectKind.MUSIC
                )
            ),
            commands = mutableListOf(
                CommandItem(
                    "c1", "a1", "mission prompt", CommandStatus.PENDING,
                    3000L, 3000L, project = ProjectKind.ISP
                )
            )
        )
        Logic.addActivity(
            data, "مشن بنایا گیا", "Mission created", 4000L,
            ProjectKind.ISP, ActivityKind.MISSION
        )
        val restored = Store.fromJson(Store.toJson(data, 9999L))!!
        assertEquals(AgentRole.COMMANDER, restored.accounts[0].role)
        assertEquals(ProjectKind.ISP, restored.accounts[0].project)
        assertEquals(AgentRole.MUSIC, restored.accounts[1].role)
        assertEquals(ProjectKind.MUSIC, restored.accounts[1].project)
        assertEquals(ProjectKind.ISP, restored.commands[0].project)
        assertEquals(ProjectKind.ISP, restored.activity[0].project)
        assertEquals(ActivityKind.MISSION, restored.activity[0].kind)
    }

    @Test
    fun oldBackupWithoutArmyFieldsReadsSafeDefaults() {
        // A v1.12 backup: no role/project/kind anywhere.
        val json = """
            {"app":"ai-accounts-control","schema":1,"exportedAt":12345,
             "accounts":[
               {"id":"a1","name":"Claude 1","service":"Claude",
                "url":"https://claude.ai","isOn":true,"state":"OPEN",
                "creditNote":"","creditLow":false,"createdAt":1}
             ],
             "commands":[
               {"id":"c1","accountId":"a1","text":"old task",
                "status":"PENDING","createdAt":2,"updatedAt":2}
             ],
             "activity":[
               {"id":"x1","urdu":"پرانا","english":"old line","at":3}
             ]}
        """.trimIndent()
        val restored = Store.fromJson(json)!!
        assertEquals(1, restored.accounts.size)
        assertEquals(AgentRole.ISP, restored.accounts[0].role)
        assertEquals(ProjectKind.GENERAL, restored.accounts[0].project)
        assertEquals(ProjectKind.GENERAL, restored.commands[0].project)
        assertEquals(ProjectKind.GENERAL, restored.activity[0].project)
        assertEquals(ActivityKind.WORK, restored.activity[0].kind)
    }

    @Test
    fun unknownArmyWordsNeverDropRecords() {
        val json = """
            {"app":"ai-accounts-control","schema":1,
             "accounts":[
               {"id":"a1","name":"Odd 1","service":"Claude",
                "role":"WIZARD","project":"MOON"}
             ],
             "commands":[
               {"id":"c1","accountId":"a1","text":"task","project":"MOON"}
             ],
             "activity":[
               {"id":"x1","urdu":"u","english":"e","at":3,
                "project":"MOON","kind":"PARTY"}
             ]}
        """.trimIndent()
        val report = Store.parseReport(json)!!
        assertEquals(0, report.droppedTotal)
        assertEquals(AgentRole.ISP, report.data.accounts[0].role)
        assertEquals(ProjectKind.GENERAL, report.data.accounts[0].project)
        assertEquals(ProjectKind.GENERAL, report.data.commands[0].project)
        assertEquals(ActivityKind.WORK, report.data.activity[0].kind)
    }
    @Test
    fun backupJsonHasNoLoginSecrets() {
        // v1.30 Workspace logins live in WebView profiles on the
        // phone only. The backup (same JSON as on-phone storage)
        // must never carry a cookie, password, session or profile:
        // schema unchanged, info and prompts only.
        val json = Store.toJson(sample(), 9999L).lowercase()
        for (word in listOf(
            "cookie", "password", "session", "token", "profile"
        )) {
            assertFalse("backup must not contain " + word, json.contains(word))
        }
        assertTrue(json.contains("\"schema\": 1") || json.contains("\"schema\":1"))
        // And it still round-trips exactly as before.
        val restored = Store.fromJson(Store.toJson(sample(), 9999L))!!
        assertEquals(2, restored.accounts.size)
        assertEquals(2, restored.commands.size)
    }

    @Test
    fun backupCarriesProxyTypeHostPortOnlyNeverPasswordOrTest() {
        val data = sample()
        data.accounts[0].proxyType = ProxyType.SOCKS
        data.accounts[0].proxyHost = "proxy.example.com"
        data.accounts[0].proxyPort = 1080
        data.accounts[0].proxyTestAt = 123456L
        data.accounts[0].proxyTestOk = true
        data.accounts[0].proxyTestMs = 42L
        val backup = Store.toJson(data, 9999L)
        assertTrue(backup.contains("\"proxyType\": \"SOCKS\""))
        assertTrue(backup.contains("proxy.example.com"))
        assertFalse(backup.lowercase().contains("password"))
        // The test result stays on the phone, out of the backup.
        assertFalse(backup.contains("proxyTestAt"))
        val restored = Store.fromJson(backup)!!
        assertEquals(ProxyType.SOCKS, restored.accounts[0].proxyType)
        assertEquals("proxy.example.com", restored.accounts[0].proxyHost)
        assertEquals(1080, restored.accounts[0].proxyPort)
        assertEquals(0L, restored.accounts[0].proxyTestAt)
        assertEquals(ProxyType.NONE, restored.accounts[1].proxyType)
        // The phone copy does keep the test result and time.
        val phone = Store.toJson(
            data, 9999L, pretty = false, includeProxyTest = true
        )
        val phoneRestored = Store.fromJson(phone)!!
        assertEquals(123456L, phoneRestored.accounts[0].proxyTestAt)
        assertTrue(phoneRestored.accounts[0].proxyTestOk)
        assertEquals(42L, phoneRestored.accounts[0].proxyTestMs)
    }

    @Test
    fun importDropsInvalidProxyButKeepsAccountAndCountsIt() {
        val json = """
            {"app":"ai-accounts-control","schema":1,"exportedAt":1,
             "accounts":[
              {"id":"a1","name":"Claude 1","service":"Claude",
               "url":"https://claude.ai","proxyType":"HTTP",
               "proxyHost":"user:secret@bad.example.com",
               "proxyPort":8080,"proxyPassword":"never-read"},
              {"id":"a2","name":"Claude 2","service":"Claude",
               "url":"https://claude.ai","proxyType":"SOCKS",
               "proxyHost":"1.2.3.4","proxyPort":70000},
              {"id":"a3","name":"Claude 3","service":"Claude",
               "url":"https://claude.ai","proxyType":"WIREGUARD",
               "proxyHost":"1.2.3.4","proxyPort":1080},
              {"id":"a4","name":"Claude 4","service":"Claude",
               "url":"https://claude.ai","proxyType":"HTTP",
               "proxyHost":"proxy.example.com","proxyPort":3128}
             ],"commands":[],"activity":[]}
        """.trimIndent()
        val report = Store.parseReport(json)!!
        // Zero deletion: every account survives; only bad proxies go.
        assertEquals(4, report.data.accounts.size)
        assertEquals(3, report.invalidProxies)
        assertEquals(ProxyType.NONE, report.data.accounts[0].proxyType)
        assertEquals("", report.data.accounts[0].proxyHost)
        assertEquals(ProxyType.NONE, report.data.accounts[1].proxyType)
        assertEquals(ProxyType.NONE, report.data.accounts[2].proxyType)
        assertEquals(ProxyType.HTTP, report.data.accounts[3].proxyType)
        assertEquals(3128, report.data.accounts[3].proxyPort)
        // Re-exporting never resurrects a proxy password.
        val again = Store.toJson(report.data, 2L)
        assertFalse(again.contains("never-read"))
        assertFalse(again.lowercase().contains("password"))
    }

    @Test
    fun oldBackupWithoutProxyFieldsReadsAsNoProxy() {
        val restored = Store.fromJson(Store.toJson(sample(), 1L))!!
        assertTrue(
            restored.accounts.all { it.proxyType == ProxyType.NONE }
        )
    }
}
