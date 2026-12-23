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
import pk.offer.aiaccounts.core.AllTexts
import pk.offer.aiaccounts.core.AppData
import pk.offer.aiaccounts.core.CommandItem
import pk.offer.aiaccounts.core.CommandStatus
import pk.offer.aiaccounts.core.Logic
import pk.offer.aiaccounts.core.PaletteColors
import pk.offer.aiaccounts.core.ProjectKind
import pk.offer.aiaccounts.core.ProxyType
import pk.offer.aiaccounts.core.Services

class LogicTest {

    private val now: Long = Logic.startOfDay(1_800_000_000_000L) + 10L * 60 * 60 * 1000
    private val yesterday: Long = now - 24L * 60 * 60 * 1000

    private fun account(
        id: String, name: String = id, on: Boolean = true,
        state: AccountState = AccountState.OPEN, creditLow: Boolean = false
    ) = Account(id, name, "Claude", "https://claude.ai", on, state, "", creditLow, yesterday)

    private fun command(
        id: String, accountId: String, at: Long,
        status: CommandStatus = CommandStatus.PENDING
    ) = CommandItem(id, accountId, "task $id", status, at, at)

    @Test
    fun statsCountsEveryDashboardNumber() {
        val data = AppData(
            accounts = mutableListOf(
                account("a1"),
                account("a2", state = AccountState.PERMISSION),
                account("a3", on = false, state = AccountState.CLOSED, creditLow = true)
            ),
            commands = mutableListOf(
                command("c1", "a1", now),
                command("c2", "a1", yesterday, CommandStatus.DONE),
                command("c3", "a2", now, CommandStatus.RUNNING)
            )
        )
        val stats = Logic.stats(data, now)
        assertEquals(3, stats.totalAccounts)
        assertEquals(2, stats.onAccounts)
        assertEquals(1, stats.openAccounts)
        assertEquals(1, stats.permissionWaiting)
        assertEquals(1, stats.creditLowAccounts)
        assertEquals(2, stats.todayCommands)
        assertEquals(2, stats.activeCommands)
        assertEquals(0, stats.doneToday)
    }

    @Test
    fun emptyDataHasZeroStatsAndNoSuggestion() {
        val stats = Logic.stats(AppData(), now)
        assertEquals(0, stats.totalAccounts)
        assertEquals(0, stats.todayCommands)
        assertNull(Logic.suggestBest(AppData(), now))
    }

    @Test
    fun suggestionPicksLeastBusyOpenAccount() {
        val busy = account("busy", "Busy")
        val free = account("free", "Free")
        val data = AppData(
            accounts = mutableListOf(busy, free),
            commands = mutableListOf(
                command("c1", "busy", now, CommandStatus.RUNNING),
                command("c2", "busy", now, CommandStatus.PENDING)
            )
        )
        assertEquals("free", Logic.suggestBest(data, now)?.id)
    }

    @Test
    fun suggestionSkipsOffClosedPermissionAndCreditLow() {
        val data = AppData(
            accounts = mutableListOf(
                account("off", on = false),
                account("closed", state = AccountState.CLOSED),
                account("perm", state = AccountState.PERMISSION),
                account("low", creditLow = true)
            )
        )
        assertNull(Logic.suggestBest(data, now))
    }

    @Test
    fun suggestionPrefersFewerTodayThenLongestIdle() {
        val a = account("a", "A")
        val b = account("b", "B")
        val data = AppData(
            accounts = mutableListOf(a, b),
            commands = mutableListOf(
                command("c1", "a", now, CommandStatus.DONE),
                command("c2", "b", yesterday, CommandStatus.DONE)
            )
        )
        // Both idle now; B has fewer commands today.
        assertEquals("b", Logic.suggestBest(data, now)?.id)
    }

    @Test
    fun permissionWaitingIgnoresOffAccounts() {
        val data = AppData(
            accounts = mutableListOf(
                account("on", state = AccountState.PERMISSION),
                account("off", on = false, state = AccountState.PERMISSION)
            )
        )
        assertEquals(1, Logic.stats(data, now).permissionWaiting)
    }

    @Test
    fun perAccountCountsAndLastCommand() {
        val data = AppData(
            accounts = mutableListOf(account("a1")),
            commands = mutableListOf(
                command("c1", "a1", yesterday),
                command("c2", "a1", now, CommandStatus.DONE),
                command("c3", "other", now)
            )
        )
        assertEquals(1, Logic.todayCountFor(data, "a1", now))
        assertEquals(2, Logic.totalCountFor(data, "a1"))
        assertEquals(1, Logic.activeCountFor(data, "a1"))
        assertEquals(now, Logic.lastCommandAt(data, "a1"))
        assertNull(Logic.lastCommandAt(data, "missing"))
    }

    @Test
    fun todayBoundaryIsMidnight() {
        val midnight = Logic.startOfDay(now)
        assertTrue(Logic.isToday(midnight, now))
        assertFalse(Logic.isToday(midnight - 1, now))
        assertFalse(Logic.isToday(midnight + 24L * 60 * 60 * 1000, now))
    }

    @Test
    fun removingAccountRemovesItsCommandsOnly() {
        val data = AppData(
            accounts = mutableListOf(account("a1"), account("a2")),
            commands = mutableListOf(
                command("c1", "a1", now),
                command("c2", "a1", now),
                command("c3", "a2", now)
            )
        )
        val removed = Logic.removeAccount(data, "a1")
        assertEquals(2, removed)
        assertEquals(1, data.accounts.size)
        assertEquals(1, data.commands.size)
        assertEquals("a2", data.commands[0].accountId)
    }

    @Test
    fun activityIsNewestFirstAndCapped() {
        val data = AppData()
        repeat(Logic.MAX_ACTIVITY + 25) { i ->
            Logic.addActivity(data, "اردو $i", "english $i", now + i)
        }
        assertEquals(Logic.MAX_ACTIVITY, data.activity.size)
        assertEquals("english ${Logic.MAX_ACTIVITY + 24}", data.activity[0].english)
    }

    @Test
    fun urlNormalizationAcceptsPlainHosts() {
        assertEquals("https://claude.ai", Logic.normalizeUrl("claude.ai"))
        assertEquals("https://claude.ai/chat", Logic.normalizeUrl(" claude.ai/chat "))
        assertEquals("https://gemini.google.com", Logic.normalizeUrl("https://gemini.google.com"))
        assertEquals("", Logic.normalizeUrl("   "))
    }

    @Test
    fun urlNormalizationRejectsDangerousAndBrokenLinks() {
        assertNull(Logic.normalizeUrl("javascript:alert(1)"))
        assertNull(Logic.normalizeUrl("data:text/html,hi"))
        assertNull(Logic.normalizeUrl("file:///etc/passwd"))
        assertNull(Logic.normalizeUrl("intent://scan"))
        assertNull(Logic.normalizeUrl("ftp://example.com"))
        assertNull(Logic.normalizeUrl("not a link"))
        assertNull(Logic.normalizeUrl("https://"))
        assertNull(Logic.normalizeUrl("localhost"))
        assertNull(Logic.normalizeUrl("http://claude.ai"))
        assertNull(Logic.normalizeUrl("https://user:secret@claude.ai"))
    }

    @Test
    fun urlNormalizationCutsSpaceAtBothEndsAndKeepsFullPath() {
        // Chief, 2026-12-23: space at both ends is cut automatically and
        // a full link with its path is accepted whole.
        assertEquals(
            "https://gemini.google.com/app",
            Logic.normalizeUrl("  https://gemini.google.com/app  ")
        )
        assertEquals(
            "https://gemini.google.com/u/1/app",
            Logic.normalizeUrl("\t\n https://gemini.google.com/u/1/app \r\n")
        )
        // Invisible paste junk (non-breaking space, zero-width, BOM).
        assertEquals(
            "https://gemini.google.com/app",
            Logic.normalizeUrl("\u00A0\u200Bhttps://gemini.google.com/app\uFEFF\u00A0")
        )
        // Bare host with a path, and query + fragment kept whole.
        assertEquals(
            "https://gemini.google.com/u/1/app",
            Logic.normalizeUrl(" gemini.google.com/u/1/app ")
        )
        assertEquals(
            "https://gemini.google.com/app?hl=ur#top",
            Logic.normalizeUrl(" https://gemini.google.com/app?hl=ur#top ")
        )
        assertEquals("", Logic.normalizeUrl(" \u00A0\u200B "))
    }

    @Test
    fun urlNormalizationStillRefusesUnsafeFullLinks() {
        // Path acceptance must not weaken the old safety rules.
        assertNull(Logic.normalizeUrl(" http://gemini.google.com/app "))
        assertNull(Logic.normalizeUrl(" https://user:secret@gemini.google.com/app "))
        assertNull(Logic.normalizeUrl("not a link"))
        assertNull(Logic.normalizeUrl("https://gemini .google.com/app"))
        assertNull(Logic.normalizeUrl("javascript:alert(1)"))
        // A Gemini path on another website still warns as foreign.
        val lookAlike = account("g9").apply {
            service = "Gemini"
            url = " https://gemini.google.com.evil-example.com/app "
        }
        assertTrue(Logic.isForeignPresetLink(lookAlike))
        val real = account("g10").apply {
            service = "Gemini"
            url = " https://gemini.google.com/u/1/app "
        }
        assertFalse(Logic.isForeignPresetLink(real))
        assertEquals(
            "https://gemini.google.com/u/1/app", Logic.openUrlFor(real)
        )
    }

    @Test
    fun openUrlForOneButtonFlow() {
        val withLink = account("a1")
        assertEquals("https://claude.ai", Logic.openUrlFor(withLink))
        val noLink = account("a2").apply { url = "" }
        assertNull(Logic.openUrlFor(noLink))
        val badLink = account("a3").apply { url = "javascript:alert(1)" }
        assertNull(Logic.openUrlFor(badLink))
        val plainHost = account("a4").apply { url = "gemini.google.com" }
        assertEquals("https://gemini.google.com", Logic.openUrlFor(plainHost))
    }

    @Test
    fun urlNormalizationIsStrictAboutHostAndPort() {
        assertNull(Logic.normalizeUrl("https://#a.b"))
        assertNull(Logic.normalizeUrl("https://.a.b"))
        assertNull(Logic.normalizeUrl("https://a..b"))
        assertNull(Logic.normalizeUrl("https://claude.ai:99999"))
        assertNull(Logic.normalizeUrl("https://claude.ai:0"))
        assertNull(Logic.normalizeUrl("https://claude_ai.com"))
        assertNull(Logic.normalizeUrl("https://-claude.ai"))
        assertNull(Logic.normalizeUrl("https://127.0.0.1"))
        assertEquals("https://claude.ai", Logic.normalizeUrl("HTTPS://CLAUDE.AI"))
        assertEquals("https://claude.ai/chat", Logic.normalizeUrl("https://Claude.AI/chat"))
        assertEquals("claude.ai", Logic.hostOf("https://www.claude.ai/chat")?.removePrefix("www."))
    }

    @Test
    fun foreignPresetLinkWarnsOnlyForKnownServices() {
        val real = account("a1")
        assertFalse(Logic.isForeignPresetLink(real))
        val sub = account("a2").apply { url = "https://app.claude.ai" }
        assertFalse(Logic.isForeignPresetLink(sub))
        val lookAlike = account("a3").apply { url = "https://claude.ai.evil-example.com" }
        assertTrue(Logic.isForeignPresetLink(lookAlike))
        val other = account("a4").apply { url = "https://example.com" }
        assertTrue(Logic.isForeignPresetLink(other))
        val custom = account("a5").apply { service = "My Own Service"; url = "https://example.com" }
        assertFalse(Logic.isForeignPresetLink(custom))
        val noLink = account("a6").apply { url = "" }
        assertFalse(Logic.isForeignPresetLink(noLink))
    }

    @Test
    fun accountNameMustNotBeBlank() {
        assertFalse(Logic.isValidAccountName(""))
        assertFalse(Logic.isValidAccountName("   "))
        assertTrue(Logic.isValidAccountName("Claude 1"))
    }

    @Test
    fun everyPresetIsHttpsAndFindable() {
        assertTrue(Services.presets.size >= 4)
        // Names must be unique, else presetFor returns the wrong service.
        val names = Services.presets.map { it.name.lowercase() }
        assertEquals(names.size, names.toSet().size)
        for (preset in Services.presets) {
            assertTrue(preset.url.startsWith("https://"))
            assertEquals(preset.url, Logic.normalizeUrl(preset.url))
            assertEquals(preset, Services.presetFor(preset.name.lowercase()))
        }
        assertNull(Services.presetFor("My Own Service"))
    }

    @Test
    fun creditResetMarkClearsItselfAfterTheTime() {
        val low = account("low", creditLow = true)
        // No time set: stays low until babar unmarks it.
        assertTrue(Logic.isCreditLow(low, now))
        assertNull(Logic.creditMinutesLeft(low, now))
        // Time in the future: low, with minutes left, skipped by suggestion.
        low.creditResetAt = now + 90L * 60 * 1000
        assertTrue(Logic.isCreditLow(low, now))
        assertEquals(90L, Logic.creditMinutesLeft(low, now))
        assertNull(Logic.suggestBest(AppData(accounts = mutableListOf(low)), now))
        // Time passed: mark clears itself everywhere.
        val later = now + 91L * 60 * 1000
        assertFalse(Logic.isCreditLow(low, later))
        assertNull(Logic.creditMinutesLeft(low, later))
        assertEquals(0, Logic.stats(AppData(accounts = mutableListOf(low)), later).creditLowAccounts)
        assertEquals("low", Logic.suggestBest(AppData(accounts = mutableListOf(low)), later)?.id)
    }

    @Test
    fun creditResetTimesAreTonightAndTomorrowMorning() {
        val tonight = Logic.tonightResetAt(now)
        assertEquals(Logic.startOfDay(now) + 24L * 60 * 60 * 1000, tonight)
        assertTrue(tonight > now)
        val tomorrow = Logic.tomorrowMorningResetAt(now)
        assertEquals(tonight + 9L * 60 * 60 * 1000, tomorrow)
    }

    @Test
    fun bulkNamesNumberFromOneAndSkipExisting() {
        assertEquals(
            listOf("Claude 1", "Claude 2", "Claude 3"),
            Logic.bulkAccountNames("Claude", 3, emptyList())
        )
        // Existing names are skipped, in any letter case, never duplicated.
        assertEquals(
            listOf("Claude 2", "Claude 4", "Claude 5"),
            Logic.bulkAccountNames("Claude", 3, listOf("claude 1", "Claude 3", "Gemini 1"))
        )
        assertEquals(
            listOf("My Service 1", "My Service 2"),
            Logic.bulkAccountNames("  My Service  ", 2, emptyList())
        )
    }

    @Test
    fun bulkNamesRejectBadCountAndBlankService() {
        assertTrue(Logic.bulkAccountNames("Claude", 0, emptyList()).isEmpty())
        assertTrue(Logic.bulkAccountNames("Claude", -1, emptyList()).isEmpty())
        assertTrue(
            Logic.bulkAccountNames("Claude", Logic.MAX_BULK_ACCOUNTS + 1, emptyList()).isEmpty()
        )
        assertEquals(
            Logic.MAX_BULK_ACCOUNTS,
            Logic.bulkAccountNames("Claude", Logic.MAX_BULK_ACCOUNTS, emptyList()).size
        )
        assertTrue(Logic.bulkAccountNames("   ", 5, emptyList()).isEmpty())
    }

    @Test
    fun bulkTasksSpreadLoadAcrossFreeAccounts() {
        val data = AppData(
            accounts = mutableListOf(
                account("a1", "Claude 1"),
                account("a2", "Claude 2"),
                account("a3", "Claude 3")
            ),
            commands = mutableListOf(command("c1", "a1", now, CommandStatus.RUNNING))
        )
        val plan = Logic.distributeTasks(
            data, listOf("task one", "task two", "task three", "task four"), null, now
        )
        assertEquals(4, plan.size)
        // a1 already busy, so the first tasks go to a2/a3, then load balances.
        assertEquals("a2", plan[0].second?.id)
        assertEquals("a3", plan[1].second?.id)
        val counts = plan.mapNotNull { it.second?.id }.groupingBy { it }.eachCount()
        assertTrue(counts.values.all { it <= 2 })
        assertEquals(4, counts.values.sum())
        // Pure function: nothing was added to the data itself.
        assertEquals(1, data.commands.size)
    }

    @Test
    fun bulkTasksSkipUnreadyAndRespectService() {
        val gemini = account("g1", "Gemini 1").apply { service = "Gemini" }
        val data = AppData(
            accounts = mutableListOf(
                account("off", on = false),
                account("closed", state = AccountState.CLOSED),
                account("perm", state = AccountState.PERMISSION),
                account("low", creditLow = true),
                gemini
            )
        )
        // Only the Gemini account is ready, and only for Gemini tasks.
        val plan = Logic.distributeTasks(data, listOf("one", "two"), "gemini", now)
        assertEquals("g1", plan[0].second?.id)
        assertEquals("g1", plan[1].second?.id)
        val claudePlan = Logic.distributeTasks(data, listOf("one"), "Claude", now)
        assertNull(claudePlan[0].second)
    }

    @Test
    fun taskLinesDropBlanksAndCapCount() {
        assertEquals(
            listOf("first", "second"),
            Logic.parseTaskLines("  first  \n\nsecond\n   \n")
        )
        val many = (1..50).joinToString("\n") { "task $it" }
        assertEquals(Logic.MAX_BULK_TASKS, Logic.parseTaskLines(many).size)
        assertTrue(Logic.parseTaskLines("  \n\n").isEmpty())
    }

    @Test
    fun taskLinesResultCountsDroppedBeyondCap() {
        val many = (1..25).joinToString("\n") { "task $it" }
        val result = Logic.parseTaskLinesResult(many)
        assertEquals(Logic.MAX_BULK_TASKS, result.tasks.size)
        assertEquals(5, result.droppedCount)
        assertEquals(0, Logic.parseTaskLinesResult("one\ntwo").droppedCount)
        assertEquals(0, Logic.parseTaskLinesResult("  \n\n").droppedCount)
    }

    @Test
    fun naturalNameOrderPutsTwoBeforeTen() {
        val names = listOf("Claude 10", "Claude 2", "Claude 1", "Claude 17", "Gemini 1")
        assertEquals(
            listOf("Claude 1", "Claude 2", "Claude 10", "Claude 17", "Gemini 1"),
            names.sortedBy { Logic.naturalNameKey(it) }
        )
    }

    @Test
    fun lastCommandUsesLatestUpdateTime() {
        val data = AppData(
            accounts = mutableListOf(account("a1")),
            commands = mutableListOf(
                CommandItem("c1", "a1", "old task", CommandStatus.DONE, yesterday, now)
            )
        )
        assertEquals(now, Logic.lastCommandAt(data, "a1"))
    }

    @Test
    fun urduAndEnglishTextsAreCompleteAndDifferent() {
        val urduFields = AllTexts.urdu.javaClass.declaredFields
            .filter { it.type == String::class.java }
        assertTrue(urduFields.size >= 60)
        for (field in urduFields) {
            field.isAccessible = true
            val urduValue = field.get(AllTexts.urdu) as String
            val englishValue = field.get(AllTexts.english) as String
            assertTrue("blank urdu: ${field.name}", urduValue.isNotBlank())
            assertTrue("blank english: ${field.name}", englishValue.isNotBlank())
        }
        // The honesty note must exist in both languages.
        assertTrue(AllTexts.urdu.honestyBody.contains("پاس ورڈ"))
        assertTrue(AllTexts.english.honestyBody.contains("password"))
        assertTrue(AllTexts.english.honestyBody.contains("cannot read"))
    }

    @Test
    fun nextAccountNameSkipsExistingNumbers() {
        assertEquals(
            "Claude 2",
            Logic.nextAccountName("Claude", listOf("Claude 1", "Claude 3", "Gemini 1"))
        )
        assertEquals("Claude 1", Logic.nextAccountName("Claude", emptyList()))
        assertEquals(
            "Claude 2",
            Logic.nextAccountName("Claude", listOf(" claude 1 "))
        )
    }

    @Test
    fun accountWarningsAndBestSuggestionSkipsNoLink() {
        val noLink = account("nolink", "NoLink").apply { url = "" }
        val closed = account("closed", "Closed", state = AccountState.CLOSED)
        val low = account("low", "Low", creditLow = true)
        val busy = account("busy", "Busy")
        val data = AppData(
            accounts = mutableListOf(noLink, closed, low, busy),
            commands = mutableListOf(
                command("c1", "busy", now), command("c2", "busy", now),
                command("c3", "busy", now)
            )
        )
        assertTrue(
            Logic.accountWarnings(data, noLink, now)
                .contains(Logic.AccountWarning.NO_LINK)
        )
        assertTrue(
            Logic.accountWarnings(data, closed, now)
                .contains(Logic.AccountWarning.CLOSED)
        )
        assertTrue(
            Logic.accountWarnings(data, low, now)
                .contains(Logic.AccountWarning.CREDIT_LOW)
        )
        assertTrue(
            Logic.accountWarnings(data, busy, now)
                .contains(Logic.AccountWarning.BUSY)
        )
        val ready = account("ready", "Ready")
        assertTrue(Logic.accountWarnings(data, ready, now).isEmpty())
        // A no-link account is never the best suggestion or a bulk-task pick.
        val onlyNoLink = AppData(accounts = mutableListOf(noLink))
        assertNull(Logic.suggestBest(onlyNoLink, now))
        assertNull(Logic.distributeTasks(onlyNoLink, listOf("task"), null, now)[0].second)
    }

    @Test
    fun copyOpenAlwaysStartsTheCommandAgain() {
        assertEquals(
            CommandStatus.RUNNING,
            Logic.statusAfterCopyOpen(CommandStatus.PENDING)
        )
        assertEquals(
            CommandStatus.RUNNING,
            Logic.statusAfterCopyOpen(CommandStatus.RUNNING)
        )
        assertEquals(
            CommandStatus.RUNNING,
            Logic.statusAfterCopyOpen(CommandStatus.DONE)
        )
    }

    @Test
    fun themeChoiceDarkLightOrFollowPhone() {
        assertTrue(Logic.isDark("dark", systemNight = false))
        assertFalse(Logic.isDark("light", systemNight = true))
        assertTrue(Logic.isDark("system", systemNight = true))
        assertFalse(Logic.isDark("system", systemNight = false))
    }

    @Test
    fun commandSearchMatchesTextAccountAndService() {
        val acc = account("a1", "Claude 1")
        val cmd = CommandItem("c1", "a1", "رپورٹ بناؤ", CommandStatus.DONE, now, now)
        assertTrue(Logic.commandMatches(cmd, acc, ""))
        assertTrue(Logic.commandMatches(cmd, acc, "رپورٹ"))
        assertTrue(Logic.commandMatches(cmd, acc, "claude 1"))
        assertTrue(Logic.commandMatches(cmd, acc, "CLAUDE"))
        assertFalse(Logic.commandMatches(cmd, acc, "gemini"))
        // Reassign keeps the status: only the account changes.
        cmd.accountId = "a2"
        assertEquals(CommandStatus.DONE, cmd.status)
    }

    @Test
    fun restoreDeletedAccountBringsBackCommands() {
        val deleted = AppData(
            accounts = mutableListOf(account("a1", "Claude 1")),
            commands = mutableListOf(
                command("c1", "a1", yesterday, CommandStatus.DONE),
                command("c2", "a1", now),
                command("c3", "other", now)
            )
        )
        val data = AppData(accounts = mutableListOf(account("a9", "Gemini 1")))
        val restored = Logic.restoreDeletedAccount(data, deleted)!!
        assertEquals("Claude 1", restored.name)
        assertEquals(2, data.accounts.size)
        // Only this account's commands come back, in order, status kept.
        assertEquals(listOf("c1", "c2"), data.commands.map { it.id })
        assertEquals(CommandStatus.DONE, data.commands[0].status)
        // Restoring the same copy again never duplicates the account.
        Logic.restoreDeletedAccount(data, deleted)
        assertEquals(2, data.accounts.size)
        assertEquals(2, data.commands.size)
        assertNull(Logic.restoreDeletedAccount(data, AppData()))
    }

    @Test
    fun restoreDeletedAccountRenamesOnDuplicate() {
        val data = AppData(
            accounts = mutableListOf(
                account("a2", "Claude 1"), account("a3", "claude 2")
            )
        )
        val deleted = AppData(
            accounts = mutableListOf(account("a1", "Claude 1")),
            commands = mutableListOf(command("c1", "a1", now))
        )
        val restored = Logic.restoreDeletedAccount(data, deleted)!!
        assertEquals("Claude 3", restored.name)
        assertEquals(3, data.accounts.size)
        assertEquals("a1", data.commands[0].accountId)
    }

    @Test
    fun restoreDeletedCommandNeedsAccount() {
        val data = AppData(accounts = mutableListOf(account("a1", "Claude 1")))
        assertTrue(Logic.restoreDeletedCommand(data, command("c1", "a1", now)))
        assertEquals(1, data.commands.size)
        // Already back: no duplicate.
        assertFalse(Logic.restoreDeletedCommand(data, command("c1", "a1", now)))
        // Account gone: clear refusal, data unchanged.
        assertFalse(Logic.restoreDeletedCommand(data, command("c2", "gone", now)))
        assertEquals(1, data.commands.size)
    }

    @Test
    fun backupReminderAndUndoWindowRules() {
        val day = 24L * 60 * 60 * 1000
        assertTrue(Logic.backupReminderDue(0L, now, accountCount = 1, snoozeUntil = 0L))
        assertFalse(Logic.backupReminderDue(now - 6 * day, now, 1, 0L))
        assertTrue(Logic.backupReminderDue(now - 7 * day, now, 1, 0L))
        assertFalse(Logic.backupReminderDue(0L, now, 1, snoozeUntil = now + day))
        assertFalse(Logic.backupReminderDue(0L, now, accountCount = 0, snoozeUntil = 0L))
        assertFalse(Logic.undoSlotExpired(now - 29 * day, now))
        assertTrue(Logic.undoSlotExpired(now - 31 * day, now))
        assertTrue(Logic.undoSlotExpired(0L, now))
    }

    @Test
    fun everyTextColourPairIsReadable() {
        // v1.9 shape batch: every text colour on every surface it sits on
        // must reach the 4.5 readability line, dark and light both.
        for (pal in listOf(PaletteColors.dark, PaletteColors.light)) {
            val foregrounds = listOf(pal.text, pal.muted, pal.green, pal.amber, pal.red)
            val backgrounds = listOf(pal.bg, pal.card, pal.chipBg)
            for (fg in foregrounds) {
                for (bg in backgrounds) {
                    assertTrue(
                        "contrast " + Logic.contrastRatio(fg, bg),
                        Logic.contrastRatio(fg, bg) >= 4.5
                    )
                }
            }
            assertTrue(Logic.contrastRatio(pal.onAccent, pal.accent) >= 4.5)
        }
        assertEquals(21.0, Logic.contrastRatio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
    }

    @Test
    fun resumeSignatureChangesOnlyWhenScreenMustRepaint() {
        val day = 24L * 60 * 60 * 1000
        val account = account("a1", "Claude 1", creditLow = true)
            .copy(creditResetAt = now + 60L * 60 * 1000)
        val data = AppData(accounts = mutableListOf(account))
        val before = Logic.resumeSignature(data, now, now, 0L, 0L, 0L)
        // Same state at the same moment: no repaint, search focus kept.
        assertEquals(
            before,
            Logic.resumeSignature(data, now, now, 0L, 0L, 0L)
        )
        // Opening a service updates last-opened/activity: repaint.
        val opened = AppData(
            accounts = mutableListOf(account.copy(lastOpenedAt = now))
        )
        assertTrue(
            before != Logic.resumeSignature(opened, now, now, 0L, 0L, 0L)
        )
        // Credit time passed while away: repaint so the mark clears.
        assertTrue(
            before != Logic.resumeSignature(
                data, now + 2L * 60 * 60 * 1000, now, 0L, 0L, 0L
            )
        )
        // Backup reminder becomes due, and an undo slot expires.
        assertTrue(
            before != Logic.resumeSignature(data, now, now - 8 * day, 0L, 0L, 0L)
        )
        assertTrue(
            Logic.resumeSignature(data, now, now, 0L, now - day, 0L) !=
                Logic.resumeSignature(data, now, now, 0L, now - 31 * day, 0L)
        )
        // A new day changes today's numbers.
        assertTrue(
            before != Logic.resumeSignature(data, now + day, now + day, 0L, 0L, 0L)
        )
    }

    @Test
    fun shortLabelsStayShortForSmallScreen() {
        // Filter, nav and stat labels must fit 360px without breaking
        // unevenly; card action labels stay one short phrase.
        for (t in listOf(AllTexts.urdu, AllTexts.english)) {
            val filters = listOf(
                t.filterAll, t.filterOn, t.filterOpen,
                t.filterPermission, t.filterCreditLow
            )
            assertTrue(filters.all { it.length <= 12 })
            val nav = listOf(t.dashboard, t.commands, t.activity, t.settings)
            assertTrue(nav.all { it.length <= 10 })
            val stats = listOf(
                t.totalAccounts, t.onAccounts, t.openAccounts,
                t.permissionWaiting, t.todayCommands, t.creditLowCount
            )
            assertTrue(stats.all { it.length <= 18 })
            assertTrue(t.creditLowMark.length <= 12)
            assertTrue(t.creditOkMark.length <= 12)
            assertTrue(t.openService.length <= 12)
        }
    }

    @Test
    fun urduAndEnglishTextsStayInStep() {
        val urduFields = AllTexts.urdu.javaClass.declaredFields
            .filter { it.type == String::class.java }
        val englishFields = AllTexts.english.javaClass.declaredFields
            .filter { it.type == String::class.java }
        assertEquals(urduFields.size, englishFields.size)
        assertTrue(urduFields.size > 100)
        var urduLetters = 0
        var latinLetters = 0
        for (field in urduFields) {
            field.isAccessible = true
            val value = field.get(AllTexts.urdu) as String
            assertTrue(field.name, value.isNotBlank())
            urduLetters += value.count { it in '\u0600'..'\u06FF' }
            latinLetters += value.count { it in 'a'..'z' || it in 'A'..'Z' }
        }
        for (field in englishFields) {
            field.isAccessible = true
            assertTrue(field.name, (field.get(AllTexts.english) as String).isNotBlank())
        }
        // Salees Urdu: the Urdu set really is Urdu script, not Roman.
        assertTrue(urduLetters > latinLetters * 4)
        // One term, one meaning (v1.10 wording fixes).
        assertEquals(AllTexts.urdu.filterPermission, AllTexts.urdu.permissionWaiting)
        assertEquals(AllTexts.urdu.statePermission, AllTexts.urdu.permissionWaiting)
        assertEquals("تمام سروسز", AllTexts.urdu.allServices)
    }

    @Test
    fun versionLineUsesInstalledVersionAndNeverGuesses() {
        assertEquals(
            "ورژن 1.10  ·  کل اکاؤنٹس: 17  ·  کمانڈ: 42",
            Logic.versionLine("ورژن", "1.10", "کل اکاؤنٹس", 17, "کمانڈ", 42)
        )
        assertEquals(
            "Version  ·  Total accounts: 0  ·  Commands: 0",
            Logic.versionLine("Version", null, "Total accounts", 0, "Commands", 0)
        )
        assertEquals(
            "Version  ·  Total accounts: 0  ·  Commands: 0",
            Logic.versionLine("Version", "  ", "Total accounts", 0, "Commands", 0)
        )
    }

    @Test
    fun linkInvalidTextMatchesWhatTheAppAccepts() {
        // A bare website name is accepted, so the message must say so
        // instead of demanding a full https link.
        assertEquals("https://claude.ai", Logic.normalizeUrl("claude.ai"))
        assertTrue(AllTexts.urdu.linkInvalid.contains("ویب سائٹ کا نام"))
        assertTrue(AllTexts.english.linkInvalid.contains("website name"))
        assertTrue(AllTexts.urdu.deleteAllBody.contains("واپس لانے والی نقلیں"))
        assertTrue(AllTexts.english.deleteAllBody.contains("undo copies"))
    }

    // ---------- v1.11 data limits + single-pass counts ----------

    @Test
    fun accountCountsMatchHelpersAndSkipOrphans() {
        val data = AppData(
            accounts = mutableListOf(account("a1"), account("a2")),
            commands = mutableListOf(
                command("c1", "a1", now),
                CommandItem(
                    "c2", "a1", "old", CommandStatus.DONE, yesterday, now
                ),
                command("c3", "a2", now, CommandStatus.RUNNING),
                command("c4", "missing", now)
            )
        )
        val counts = Logic.accountCounts(data, now)
        assertEquals(2, counts.size)
        assertFalse(counts.containsKey("missing"))
        val a1 = counts["a1"]!!
        assertEquals(1, a1.today)
        assertEquals(2, a1.total)
        assertEquals(1, a1.active)
        assertEquals(now, a1.lastAt)
        // The one-pass map agrees with the single-account helpers.
        assertEquals(Logic.todayCountFor(data, "a1", now), a1.today)
        assertEquals(Logic.totalCountFor(data, "a1"), a1.total)
        assertEquals(Logic.activeCountFor(data, "a1"), a1.active)
        assertEquals(Logic.lastCommandAt(data, "a1"), a1.lastAt)
        assertEquals(1, counts["a2"]!!.today)
        // An account with no commands counts zero, never missing.
        val empty = Logic.accountCounts(
            AppData(accounts = mutableListOf(account("a9"))), now
        )["a9"]!!
        assertEquals(0, empty.total)
        assertNull(empty.lastAt)
    }

    @Test
    fun statsDayBoundaryExactAndOrphansNotCounted() {
        val dayStart = Logic.startOfDay(now)
        val dayEnd = Logic.tonightResetAt(now)
        val data = AppData(
            accounts = mutableListOf(account("a1")),
            commands = mutableListOf(
                command("c1", "a1", dayStart),
                command("c2", "a1", dayStart - 1),
                command("c3", "a1", dayEnd),
                command("c4", "missing", dayStart + 1000),
                CommandItem(
                    "c5", "a1", "done", CommandStatus.DONE,
                    yesterday, dayStart + 1000
                )
            )
        )
        val stats = Logic.stats(data, now)
        assertEquals(1, stats.todayCommands)
        assertEquals(3, stats.activeCommands)
        assertEquals(1, stats.doneToday)
    }

    @Test
    fun suggestBestTieBreaksByIdleThenNaturalName() {
        // Same active/today/last time: natural name decides, 2 before 10.
        val data = AppData(
            accounts = mutableListOf(
                account("a10", "Claude 10"), account("a2", "Claude 2")
            ),
            commands = mutableListOf(
                command("c1", "a10", yesterday, CommandStatus.DONE),
                command("c2", "a2", yesterday, CommandStatus.DONE)
            )
        )
        assertEquals("a2", Logic.suggestBest(data, now)?.id)
        // Longest idle wins before the name is even looked at.
        val idle = AppData(
            accounts = mutableListOf(
                account("x", "Claude 1"), account("y", "Claude 9")
            ),
            commands = mutableListOf(
                command("c1", "x", yesterday, CommandStatus.DONE),
                command(
                    "c2", "y", yesterday - 24L * 60 * 60 * 1000,
                    CommandStatus.DONE
                )
            )
        )
        assertEquals("y", Logic.suggestBest(idle, now)?.id)
    }

    @Test
    fun distributeExtraLoadTieBreaksStayStable() {
        val free = AppData(
            accounts = mutableListOf(
                account("a1", "Claude 1"), account("a2", "Claude 2")
            )
        )
        val plan = Logic.distributeTasks(
            free, listOf("one", "two", "three", "four"), null, now
        )
        assertEquals(
            listOf("a1", "a2", "a1", "a2"), plan.map { it.second?.id }
        )
        // a1 already busy from yesterday: first task to a2, then the
        // extra load makes a1 the lighter one for today.
        val busy = AppData(
            accounts = mutableListOf(
                account("a1", "Claude 1"), account("a2", "Claude 2")
            ),
            commands = mutableListOf(command("c1", "a1", yesterday))
        )
        val plan2 = Logic.distributeTasks(busy, listOf("one", "two"), null, now)
        assertEquals(listOf("a2", "a1"), plan2.map { it.second?.id })
    }

    @Test
    fun limitsAreOrderedAndBackupFitsImportCap() {
        assertTrue(Logic.MAX_ACCOUNTS < Logic.MAX_IMPORT_ACCOUNTS)
        assertTrue(Logic.MAX_COMMANDS < Logic.MAX_IMPORT_COMMANDS)
        assertTrue(Logic.MAX_NAME_CHARS < Logic.MAX_IMPORT_NAME_CHARS)
        assertTrue(Logic.MAX_SERVICE_CHARS < Logic.MAX_IMPORT_SERVICE_CHARS)
        assertTrue(Logic.MAX_LINK_CHARS < Logic.MAX_IMPORT_LINK_CHARS)
        assertTrue(
            Logic.MAX_CREDIT_NOTE_CHARS < Logic.MAX_IMPORT_CREDIT_NOTE_CHARS
        )
        assertTrue(Logic.MAX_COMMAND_CHARS < Logic.MAX_IMPORT_COMMAND_CHARS)
        assertEquals(50, Logic.PAGE_SIZE)
        // New records stop at 4.5 MB so the backup fits the 5 MB import.
        assertTrue(Logic.MAX_BACKUP_BYTES_FOR_NEW < 5 * 1024 * 1024)
        assertFalse(
            Logic.backupTooLargeForNew(Logic.MAX_BACKUP_BYTES_FOR_NEW)
        )
        assertTrue(
            Logic.backupTooLargeForNew(Logic.MAX_BACKUP_BYTES_FOR_NEW + 1)
        )
        assertEquals("512 B", Logic.formatDataSize(512))
        assertEquals("2 KB", Logic.formatDataSize(2048))
        assertEquals("1.5 MB", Logic.formatDataSize(1536 * 1024))
        assertEquals(120, Logic.fieldLimit(Logic.FieldKind.NAME))
        assertEquals(8000, Logic.fieldLimit(Logic.FieldKind.COMMAND_TEXT))
    }

    @Test
    fun grandfatherFieldRuleKeepsOrShortensNeverLengthens() {
        val kind = Logic.FieldKind.NAME
        assertFalse(Logic.fieldTooLong(kind, "x".repeat(120), null))
        assertTrue(Logic.fieldTooLong(kind, "x".repeat(121), null))
        // Already longer than the limit: unchanged or shorter is fine,
        // even with different words; one character longer is refused.
        val old = "a".repeat(200)
        assertFalse(Logic.fieldTooLong(kind, "b".repeat(200), old))
        assertFalse(Logic.fieldTooLong(kind, "b".repeat(199), old))
        assertFalse(Logic.fieldTooLong(kind, "Claude 1", old))
        assertTrue(Logic.fieldTooLong(kind, "b".repeat(201), old))
        assertTrue(
            Logic.fieldTooLong(
                Logic.FieldKind.COMMAND_TEXT, "x".repeat(8001), null
            )
        )
    }

    @Test
    fun capacityRemainingIsExactAndNeverNegative() {
        assertEquals(1000, Logic.remainingAccounts(0))
        assertEquals(1, Logic.remainingAccounts(999))
        assertEquals(0, Logic.remainingAccounts(1000))
        // Imported over the limit: nothing new, old data untouched.
        assertEquals(0, Logic.remainingAccounts(1500))
        assertEquals(10000, Logic.remainingCommands(0))
        assertEquals(1, Logic.remainingCommands(9999))
        assertEquals(0, Logic.remainingCommands(30000))
    }

    @Test
    fun bulkTaskTooLongLinesCountedSeparately() {
        val raw = (listOf("one", "x".repeat(1001)) +
            (1..21).map { "task $it" }).joinToString("\n")
        val result = Logic.parseTaskLinesResult(raw)
        assertEquals(Logic.MAX_BULK_TASKS, result.tasks.size)
        assertEquals(2, result.droppedCount)
        assertEquals(1, result.tooLongCount)
        assertEquals(1001, result.tooLongLines[0].length)
        // Exactly at the limit is a normal task.
        val atLimit = Logic.parseTaskLinesResult("y".repeat(1000))
        assertEquals(1, atLimit.tasks.size)
        assertEquals(0, atLimit.tooLongCount)
        // Too-long lines never eat the 20-task allowance.
        val mixed = Logic.parseTaskLinesResult(
            "z".repeat(1001) + "\n" + (1..20).joinToString("\n") { "t$it" }
        )
        assertEquals(20, mixed.tasks.size)
        assertEquals(0, mixed.droppedCount)
        assertEquals(1, mixed.tooLongCount)
    }

    @Test
    fun accountsByIdFirstWinsAndNameKeyNormalises() {
        val first = account("a1", "Claude 1")
        val second = account("a1", "Claude 2")
        val byId = Logic.accountsById(
            AppData(accounts = mutableListOf(first, second, account("a2")))
        )
        assertEquals(2, byId.size)
        assertEquals("Claude 1", byId["a1"]?.name)
        assertEquals("claude 1", Logic.nameKey("  Claude   1 "))
        assertEquals(Logic.nameKey("Claude 1"), Logic.nameKey("claude  1"))
    }

    @Test
    fun normalizedSearchAndPageWindowExact() {
        assertEquals("claude", Logic.normalizedQuery("  CLAUDE "))
        val acc = account("a1", "Claude 1")
        assertTrue(Logic.accountMatchesSearch(acc, "claude"))
        assertTrue(Logic.accountMatchesSearch(acc, ""))
        assertFalse(Logic.accountMatchesSearch(acc, "gemini"))
        val cmd = CommandItem(
            "c1", "a1", "Report banao", CommandStatus.PENDING, now, now
        )
        assertTrue(Logic.commandMatchesNormalized(cmd, acc, "report"))
        assertTrue(Logic.commandMatchesNormalized(cmd, acc, "claude 1"))
        assertFalse(Logic.commandMatchesNormalized(cmd, acc, "gemini"))
        val window = Logic.pageWindow(213, 50)
        assertEquals(50, window.shown)
        assertEquals(213, window.total)
        assertTrue(window.hasMore)
        assertEquals(213, Logic.pageWindow(213, 999).shown)
        assertFalse(Logic.pageWindow(213, 999).hasMore)
        assertEquals(0, Logic.pageWindow(0, 50).shown)
        assertEquals(100, Logic.nextPageShown(50, 213))
        assertEquals(213, Logic.nextPageShown(200, 213))
    }

    // ---------- v1.12: service summary, credit queue, work split ----------

    private fun svcAccount(
        id: String, name: String, service: String,
        on: Boolean = true, state: AccountState = AccountState.OPEN,
        creditLow: Boolean = false, creditResetAt: Long = 0L
    ) = Account(
        id, name, service, "https://claude.ai", on, state, "",
        creditLow, yesterday, creditResetAt = creditResetAt
    )

    @Test
    fun serviceSummariesGroupCaseInsensitivelyAndAddUp() {
        val data = AppData(
            accounts = mutableListOf(
                svcAccount("a1", "Claude 1", "Claude"),
                svcAccount("a2", "Claude 2", " claude ",
                    state = AccountState.PERMISSION),
                svcAccount("a3", "Claude 3", "CLAUDE", on = false,
                    state = AccountState.CLOSED, creditLow = true),
                svcAccount("g1", "Gemini 1", "Gemini", creditLow = true),
                svcAccount("x1", "Bina service", "")
            ),
            commands = mutableListOf(
                command("c1", "a1", now),
                command("c2", "a2", now, CommandStatus.RUNNING),
                command("c3", "g1", yesterday),
                command("c4", "missing", now)
            )
        )
        val summaries = Logic.serviceSummaries(data, now)
        assertEquals(3, summaries.size)
        val claude = summaries.first { it.key == "claude" }
        assertEquals("Claude", claude.name)
        assertEquals(3, claude.total)
        assertEquals(2, claude.on)
        assertEquals(1, claude.open)
        assertEquals(1, claude.permission)
        assertEquals(1, claude.creditLow)
        assertEquals(2, claude.todayCommands)
        assertEquals(2, claude.activeCommands)
        // Parts add up to the dashboard totals, orphan counted nowhere.
        val stats = Logic.stats(data, now)
        assertEquals(stats.totalAccounts, summaries.sumOf { it.total })
        assertEquals(stats.onAccounts, summaries.sumOf { it.on })
        assertEquals(stats.openAccounts, summaries.sumOf { it.open })
        assertEquals(stats.creditLowAccounts, summaries.sumOf { it.creditLow })
        assertEquals(stats.todayCommands, summaries.sumOf { it.todayCommands })
        assertEquals(stats.activeCommands, summaries.sumOf { it.activeCommands })
        // No-service group is last, biggest service first.
        assertEquals("claude", summaries.first().key)
        assertEquals("", summaries.last().key)
    }

    @Test
    fun serviceSummariesEmptyAndCustomNameKept() {
        assertTrue(Logic.serviceSummaries(AppData(), now).isEmpty())
        val data = AppData(
            accounts = mutableListOf(
                svcAccount("a1", "Mera 1", "Meri Service"),
                svcAccount("a2", "Mera 2", "meri  service")
            )
        )
        val summaries = Logic.serviceSummaries(data, now)
        assertEquals(1, summaries.size)
        assertEquals("Meri Service", summaries[0].name)
        assertEquals(2, summaries[0].total)
        assertEquals(
            Logic.serviceKey("Meri Service"),
            Logic.serviceKey(" meri   SERVICE ")
        )
    }

    @Test
    fun creditLowQueueOrdersByReturnTimeNoTimeLast() {
        val data = AppData(
            accounts = mutableListOf(
                svcAccount("a1", "Claude 10", "Claude", creditLow = true),
                svcAccount("a2", "Claude 2", "Claude", creditLow = true,
                    creditResetAt = now + 3L * 60 * 60 * 1000),
                svcAccount("a3", "Claude 1", "Claude", creditLow = true,
                    creditResetAt = now + 60L * 60 * 1000),
                // Time passed: mark already cleared, never in the queue.
                svcAccount("a4", "Claude 3", "Claude", creditLow = true,
                    creditResetAt = now - 1000L),
                svcAccount("a5", "Claude 4", "Claude")
            )
        )
        val queue = Logic.creditLowQueue(data, now)
        assertEquals(listOf("a3", "a2", "a1"), queue.map { it.id })
        assertTrue(Logic.creditLowQueue(AppData(), now).isEmpty())
    }

    @Test
    fun statsAndCountsSplitPendingRunningDone() {
        val data = AppData(
            accounts = mutableListOf(account("a1"), account("a2")),
            commands = mutableListOf(
                command("c1", "a1", now, CommandStatus.PENDING),
                command("c2", "a1", now, CommandStatus.RUNNING),
                command("c3", "a1", yesterday, CommandStatus.DONE)
                    .apply { updatedAt = now },
                command("c4", "a2", yesterday, CommandStatus.DONE),
                command("c5", "missing", now, CommandStatus.PENDING)
            )
        )
        val stats = Logic.stats(data, now)
        assertEquals(1, stats.pendingCommands)
        assertEquals(1, stats.runningCommands)
        assertEquals(2, stats.activeCommands)
        assertEquals(2, stats.doneCommands)
        assertEquals(1, stats.doneToday)
        val counts = Logic.accountCounts(data, now)
        assertEquals(1, counts["a1"]?.pending)
        assertEquals(1, counts["a1"]?.running)
        assertEquals(1, counts["a1"]?.doneToday)
        assertEquals(0, counts["a2"]?.pending)
        assertEquals(0, counts["a2"]?.doneToday)
        assertEquals(
            stats.pendingCommands,
            counts.values.sumOf { it.pending }
        )
        assertEquals(
            stats.runningCommands,
            counts.values.sumOf { it.running }
        )
    }

    @Test
    fun bulkNamesToCreateIsIdempotentForDoubleTap() {
        val names = listOf("Claude 1", "Claude 2", "Claude 3")
        assertEquals(
            names, Logic.bulkNamesToCreate(names, emptyList())
        )
        // Second save tap: everything already exists, nothing created.
        assertTrue(
            Logic.bulkNamesToCreate(names, names).isEmpty()
        )
        // Any letter case counts as existing; repeats inside the list too.
        assertEquals(
            listOf("Claude 2"),
            Logic.bulkNamesToCreate(
                listOf("claude 1", "Claude 2", "CLAUDE 2"),
                listOf("Claude 1")
            )
        )
        assertEquals(listOf(5, 10, 17), Logic.QUICK_BULK_COUNTS)
        assertTrue(
            Logic.QUICK_BULK_COUNTS.all { it in 1..Logic.MAX_BULK_ACCOUNTS }
        )
    }

    @Test
    fun bestAccountReasonNumbersMatchCounts() {
        val data = AppData(
            accounts = mutableListOf(
                account("a1", "Claude 1"),
                account("a2", "Claude 2")
            ),
            commands = mutableListOf(
                command("c1", "a1", now, CommandStatus.RUNNING),
                command("c2", "a1", now, CommandStatus.PENDING)
            )
        )
        val best = Logic.suggestBest(data, now)
        assertEquals("a2", best?.id)
        val counts = Logic.accountCounts(data, now)
        assertEquals(0, counts[best!!.id]?.running)
        assertEquals(0, counts[best.id]?.pending)
        assertEquals(0, counts[best.id]?.today)
    }

    @Test
    fun v112TextsExistInBothLanguages() {
        val ur = AllTexts.urdu
        val en = AllTexts.english
        val pairs = listOf(
            ur.serviceSummaryTitle to en.serviceSummaryTitle,
            ur.serviceSummaryHint to en.serviceSummaryHint,
            ur.noService to en.noService,
            ur.moreServices to en.moreServices,
            ur.creditQueueTitle to en.creditQueueTitle,
            ur.creditNoTime to en.creditNoTime,
            ur.creditOkDone to en.creditOkDone,
            ur.pendingShort to en.pendingShort,
            ur.runningShort to en.runningShort,
            ur.doneTotal to en.doneTotal,
            ur.bulkQuickCount to en.bulkQuickCount,
            ur.moreAccounts to en.moreAccounts
        )
        for ((urduText, englishText) in pairs) {
            assertTrue(urduText.isNotBlank())
            assertTrue(englishText.isNotBlank())
            assertTrue(urduText != englishText)
        }
    }

    // ---------- Muse Army Command Center (v1.20) ----------

    private fun agent(
        id: String, role: AgentRole, project: ProjectKind = ProjectKind.GENERAL,
        on: Boolean = true, state: AccountState = AccountState.OPEN,
        creditLow: Boolean = false, url: String = "https://claude.ai"
    ) = Account(
        id, id, "Claude", url, on, state, "", creditLow, yesterday,
        role = role, project = project
    )

    @Test
    fun museIsFirstPreset() {
        assertEquals("Muse", Services.presets.first().name)
        assertEquals("https://muse.ai", Services.presets.first().url)
        assertEquals(
            listOf("Muse", "Claude", "Gemini", "ChatGPT"),
            Services.presets.take(4).map { it.name }
        )
    }

    @Test
    fun railStatusColours() {
        assertEquals(
            Logic.RailStatus.READY,
            Logic.railStatus(agent("a", AgentRole.ISP), now)
        )
        assertEquals(
            Logic.RailStatus.CREDIT_LOW,
            Logic.railStatus(agent("b", AgentRole.ISP, creditLow = true), now)
        )
        assertEquals(
            Logic.RailStatus.RESTING,
            Logic.railStatus(agent("c", AgentRole.ISP, on = false), now)
        )
        assertEquals(
            Logic.RailStatus.RESTING,
            Logic.railStatus(
                agent("d", AgentRole.ISP, state = AccountState.CLOSED), now
            )
        )
        assertEquals(
            Logic.RailStatus.RESTING,
            Logic.railStatus(
                agent("e", AgentRole.ISP, state = AccountState.PERMISSION), now
            )
        )
        // OFF and credit-low together is resting, not yellow.
        assertEquals(
            Logic.RailStatus.RESTING,
            Logic.railStatus(
                agent("f", AgentRole.ISP, on = false, creditLow = true), now
            )
        )
        // A credit mark whose return time passed is ready again.
        val back = agent("g", AgentRole.ISP, creditLow = true)
            .copy(creditResetAt = now - 1000L)
        assertEquals(Logic.RailStatus.READY, Logic.railStatus(back, now))
        assertEquals("C", Logic.initialFor("claude 1"))
        assertEquals("م", Logic.initialFor("میوزک والا"))
        assertEquals("?", Logic.initialFor("   "))
    }

    @Test
    fun autoPickSquadReadyRoleVarietyAndProject() {
        val data = AppData(
            accounts = mutableListOf(
                agent("isp1", AgentRole.ISP, ProjectKind.ISP),
                agent("isp2", AgentRole.ISP, ProjectKind.GENERAL),
                agent("cmd", AgentRole.COMMANDER, ProjectKind.ISP),
                agent("qa", AgentRole.QA, ProjectKind.ISP),
                agent("mus", AgentRole.MUSIC, ProjectKind.MUSIC),
                agent("scr", AgentRole.SCRAPER, ProjectKind.SCRAPER),
                agent("res", AgentRole.RESEARCHER, ProjectKind.ISP),
                agent("low", AgentRole.ISP, ProjectKind.ISP, creditLow = true),
                agent("off", AgentRole.QA, ProjectKind.ISP, on = false),
                agent("nolink", AgentRole.ISP, ProjectKind.ISP, url = "")
            ),
            commands = mutableListOf(
                command("c1", "isp1", now, CommandStatus.RUNNING),
                command("c2", "isp1", now, CommandStatus.PENDING)
            )
        )
        val squad = Logic.autoPickSquad(data, ProjectKind.ISP, now)
        assertEquals(Logic.MAX_SQUAD, squad.size)
        val ids = squad.map { it.account.id }
        // Ready only: credit-low, OFF and link-less never picked.
        assertFalse("low" in ids)
        assertFalse("off" in ids)
        assertFalse("nolink" in ids)
        // Role variety for ISP: specialist, commander, QA present.
        assertTrue("cmd" in ids)
        assertTrue("qa" in ids)
        assertTrue(ids.any { it == "isp1" || it == "isp2" })
        // ISP specialist comes first in display order.
        assertEquals(AgentRole.ISP, squad.first().account.role)
        // Reasons are stated, project match only where true.
        val cmdPick = squad.first { it.account.id == "cmd" }
        assertTrue(Logic.SquadReason.READY in cmdPick.reasons)
        assertTrue(Logic.SquadReason.PROJECT_MATCH in cmdPick.reasons)
        assertTrue(Logic.SquadReason.LIGHT_LOAD in cmdPick.reasons)
        val busyPick = squad.firstOrNull { it.account.id == "isp1" }
        if (busyPick != null) {
            assertFalse(Logic.SquadReason.LIGHT_LOAD in busyPick.reasons)
        }
    }

    @Test
    fun autoPickSquadEmptyWhenNobodyReadyAndCapsSize() {
        val none = AppData(
            accounts = mutableListOf(
                agent("a", AgentRole.ISP, on = false),
                agent("b", AgentRole.QA, creditLow = true)
            )
        )
        assertTrue(Logic.autoPickSquad(none, ProjectKind.ISP, now).isEmpty())
        val many = AppData(
            accounts = (1..9).map {
                agent("a$it", AgentRole.ISP, ProjectKind.ISP)
            }.toMutableList()
        )
        assertEquals(5, Logic.autoPickSquad(many, ProjectKind.ISP, now).size)
        assertEquals(
            2, Logic.autoPickSquad(many, ProjectKind.ISP, now, maxAgents = 2).size
        )
        assertTrue(
            Logic.autoPickSquad(many, ProjectKind.ISP, now, maxAgents = 0).isEmpty()
        )
    }

    @Test
    fun missionPromptPerRoleBothLanguages() {
        val isp = agent("Claude 1", AgentRole.ISP, ProjectKind.ISP)
        val qa = agent("Gemini 1", AgentRole.QA, ProjectKind.ISP)
        val urduPrompt = Logic.missionPrompt(
            isp, "بل یاد دہانی بناؤ", ProjectKind.ISP, urdu = true
        )
        assertTrue(urduPrompt.contains("چیف کا مشن"))
        assertTrue(urduPrompt.contains("آئی ایس پی"))
        assertTrue(urduPrompt.contains("بل یاد دہانی بناؤ"))
        assertTrue(urduPrompt.contains("پاس ورڈ"))
        val englishPrompt = Logic.missionPrompt(
            qa, "Check the reminder", ProjectKind.ISP, urdu = false
        )
        assertTrue(englishPrompt.contains("You are QA"))
        assertTrue(englishPrompt.contains("Check the reminder"))
        assertTrue(englishPrompt.contains("password"))
        assertTrue(englishPrompt != urduPrompt)
        // Every role gets its own instruction, blank mission is empty.
        val instructions = AgentRole.values()
            .map { Logic.roleInstruction(it, false) }
        assertEquals(instructions.size, instructions.toSet().size)
        assertEquals("", Logic.missionPrompt(isp, "   ", ProjectKind.ISP, true))
    }

    @Test
    fun handoffPromptKeepsReplyVerbatim() {
        val from = agent("Claude 1", AgentRole.ISP)
        val to = agent("Gemini 1", AgentRole.QA)
        val reply = "کام مکمل ہوا۔\nPR نمبر 13، ٹیسٹ 75/75۔"
        val prompt = Logic.handoffPrompt(
            from, to, ProjectKind.ISP, reply, urdu = true
        )
        assertTrue(prompt.contains(reply))
        assertTrue(prompt.contains("Claude 1"))
        assertTrue(prompt.contains("Gemini 1"))
        assertTrue(prompt.contains("حوالگی"))
        val english = Logic.handoffPrompt(
            from, to, ProjectKind.MUSIC, "Done, tests pass.", urdu = false
        )
        assertTrue(english.contains("Done, tests pass."))
        assertTrue(english.contains("Music"))
        assertEquals(
            "", Logic.handoffPrompt(from, to, ProjectKind.ISP, "  ", true)
        )
    }

    @Test
    fun activityFeedProjectFilterAndOrder() {
        val data = AppData()
        Logic.addActivity(data, "پرانا", "old general", now - 3000L)
        Logic.addActivity(
            data, "مشن", "isp mission", now - 1000L,
            ProjectKind.ISP, ActivityKind.MISSION
        )
        Logic.addActivity(
            data, "حوالگی", "music handoff", now - 2000L,
            ProjectKind.MUSIC, ActivityKind.HANDOFF
        )
        Logic.addActivity(
            data, "مکمل", "isp done", now,
            ProjectKind.ISP, ActivityKind.DONE
        )
        val all = Logic.activityFeed(data, null)
        assertEquals(
            listOf("isp done", "isp mission", "music handoff", "old general"),
            all.map { it.english }
        )
        assertEquals(
            listOf("isp done", "isp mission"),
            Logic.activityFeed(data, ProjectKind.ISP).map { it.english }
        )
        // Old line without a project shows under General only.
        assertEquals(
            listOf("old general"),
            Logic.activityFeed(data, ProjectKind.GENERAL).map { it.english }
        )
        assertTrue(Logic.activityFeed(data, ProjectKind.SCRAPER).isEmpty())
        // Stored order untouched by the feed sort.
        assertEquals("isp done", data.activity.first().english)
    }

    @Test
    fun roleAndProjectSafeParsing() {
        assertEquals(AgentRole.ISP, Logic.roleFromName(null))
        assertEquals(AgentRole.ISP, Logic.roleFromName(""))
        assertEquals(AgentRole.ISP, Logic.roleFromName("CODER"))
        assertEquals(AgentRole.QA, Logic.roleFromName(" qa "))
        assertEquals(AgentRole.COMMANDER, Logic.roleFromName("COMMANDER"))
        assertEquals(ProjectKind.GENERAL, Logic.projectFromName("nope"))
        assertEquals(ProjectKind.MUSIC, Logic.projectFromName("music"))
        assertEquals(ActivityKind.WORK, Logic.activityKindFromName(null))
        assertEquals(ActivityKind.CREDIT, Logic.activityKindFromName("CREDIT"))
    }

    @Test
    fun bulkSquadShareByRoleAndLoad() {
        assertEquals(AgentRole.ISP, Logic.roleForTask("Fix the ISP bill list"))
        assertEquals(AgentRole.MUSIC, Logic.roleForTask("گانا ڈاؤن لوڈ ٹھیک کرو"))
        assertEquals(AgentRole.QA, Logic.roleForTask("Test the new screen"))
        assertEquals(null, Logic.roleForTask("Do the thing"))
        val isp = agent("isp", AgentRole.ISP, ProjectKind.ISP)
        val qa = agent("qa", AgentRole.QA, ProjectKind.ISP)
        val data = AppData(accounts = mutableListOf(isp, qa))
        val plan = Logic.distributeToSquad(
            data,
            listOf("Fix ISP dues", "Check and test it", "Another job"),
            listOf(isp, qa), now
        )
        assertEquals("isp", plan[0].second?.id)
        assertEquals("qa", plan[1].second?.id)
        assertTrue(plan[2].second != null)
        // Empty squad: every task unassigned, none dropped.
        val none = Logic.distributeToSquad(data, listOf("x", "y"), emptyList(), now)
        assertEquals(2, none.size)
        assertTrue(none.all { it.second == null })
    }

    @Test
    fun headerColoursReadableOnDeepBlack() {
        for (pal in listOf(PaletteColors.dark, PaletteColors.light)) {
            // Same deep-black header in both themes.
            assertEquals(PaletteColors.dark.headerBg, pal.headerBg)
            for (fg in listOf(
                pal.headerText, pal.headerMuted, pal.headerGreen,
                pal.headerAmber, pal.headerRed
            )) {
                assertTrue(
                    "header contrast " + Logic.contrastRatio(fg, pal.headerBg),
                    Logic.contrastRatio(fg, pal.headerBg) >= 4.5
                )
            }
        }
    }

    @Test
    fun v120TextsExistInBothLanguages() {
        val ur = AllTexts.urdu
        val en = AllTexts.english
        val pairs = listOf(
            ur.addAgent to en.addAgent,
            ur.missionTitle to en.missionTitle,
            ur.missionBody to en.missionBody,
            ur.autoPick to en.autoPick,
            ur.handoffTitle to en.handoffTitle,
            ur.handoffBody to en.handoffBody,
            ur.handoffTooLong to en.handoffTooLong,
            ur.bulkModeSquad to en.bulkModeSquad,
            ur.bulkModeOld to en.bulkModeOld,
            ur.feedTitle to en.feedTitle,
            ur.agentReady to en.agentReady,
            ur.agentResting to en.agentResting
        )
        for ((urduText, englishText) in pairs) {
            assertTrue(urduText.isNotBlank())
            assertTrue(englishText.isNotBlank())
            assertTrue(urduText != englishText)
        }
        assertTrue(en.appName.contains("Army Command Center"))
        // Every army text exists in both languages, none blank. The
        // army set is its own class so no constructor passes the JVM
        // 255-argument limit (the v1.20 first CI failure).
        val armyFields = ur.army.javaClass.declaredFields
            .filter { it.type == String::class.java }
        assertTrue(armyFields.size >= 50)
        for (field in armyFields) {
            field.isAccessible = true
            assertTrue(field.name, (field.get(ur.army) as String).isNotBlank())
            assertTrue(field.name, (field.get(en.army) as String).isNotBlank())
        }
    }
    // ---------- workspace (v1.30) ----------

    @Test
    fun profileNameStableUniqueAndSanitised() {
        val id = "3f9a1c2e-1111-4222-8333-444455556666"
        // Same id, same profile every time: rename keeps the login
        // because the name comes from the id, never the display name.
        assertEquals(Logic.profileNameFor(id), Logic.profileNameFor(id))
        assertTrue(Logic.profileNameFor(id).startsWith("acct_"))
        // Sanitised: only letters, digits and underscore.
        assertTrue(
            Logic.profileNameFor(id).all { it.isLetterOrDigit() || it == '_' }
        )
        assertTrue(
            Logic.profileNameFor("a b/c:d.e").all {
                it.isLetterOrDigit() || it == '_'
            }
        )
        // Different accounts never share a profile, even when their
        // ids sanitise to the same text.
        assertTrue(Logic.profileNameFor("a-b") != Logic.profileNameFor("a_b"))
        assertTrue(Logic.profileNameFor("a1") != Logic.profileNameFor("a2"))
        assertTrue(Logic.profileNameFor("") != Logic.profileNameFor("x"))
        // Very long ids stay a sane profile-name length.
        assertTrue(Logic.profileNameFor("x".repeat(256)).length <= 64)
    }

    @Test
    fun workspaceStartAccountOrder() {
        val data = AppData(
            accounts = mutableListOf(account("a1"), account("a2"), account("a3"))
        )
        // Picked agent first, then last workspace account, then first.
        assertEquals("a2", Logic.workspaceStartAccount(data, "a2", "a3")?.id)
        assertEquals("a3", Logic.workspaceStartAccount(data, null, "a3")?.id)
        assertEquals("a1", Logic.workspaceStartAccount(data, null, null)?.id)
        // A deleted pick/last never sticks: fall through honestly.
        assertEquals("a3", Logic.workspaceStartAccount(data, "gone", "a3")?.id)
        assertEquals("a1", Logic.workspaceStartAccount(data, "gone", "gone")?.id)
        assertNull(Logic.workspaceStartAccount(AppData(), "a1", "a1"))
    }

    @Test
    fun workspaceLastPageRestoresOwnServicePageOnly() {
        val service = "https://muse.ai"
        // Apna aakhri chat page wapas, switch ke baad wohi jagah.
        assertEquals(
            "https://muse.ai/chat/abc",
            Logic.workspaceLastPage("https://muse.ai/chat/abc", service)
        )
        assertEquals(
            "https://www.muse.ai/chat/abc",
            Logic.workspaceLastPage("https://www.muse.ai/chat/abc", service)
        )
        // Login/auth page doosray host par kabhi restore nahi.
        assertEquals(
            service,
            Logic.workspaceLastPage(
                "https://accounts.google.com/signin", service
            )
        )
        // Look-alike host bhi nahi, http bhi nahi, khaali bhi nahi.
        assertEquals(
            service,
            Logic.workspaceLastPage("https://muse.ai.evil.com/x", service)
        )
        assertEquals(
            service,
            Logic.workspaceLastPage("http://muse.ai/chat/abc", service)
        )
        assertEquals(service, Logic.workspaceLastPage(null, service))
        assertEquals(service, Logic.workspaceLastPage("  ", service))
        // Yaad rakhnay ke qabil sirf apna https service page hai.
        assertTrue(
            Logic.isRememberablePage("https://muse.ai/chat/abc", service)
        )
        assertTrue(
            !Logic.isRememberablePage(
                "https://accounts.google.com/signin", service
            )
        )
        assertTrue(!Logic.isRememberablePage(null, service))
    }

    @Test
    fun pendingPromptPicksFreshestPendingOnly() {
        val data = AppData(
            accounts = mutableListOf(account("a1"), account("a2")),
            commands = mutableListOf(
                command("c1", "a1", now - 3000),
                command("c2", "a1", now - 1000),
                command("c3", "a1", now, CommandStatus.RUNNING),
                command("c4", "a2", now + 1000)
            )
        )
        // Freshest PENDING of this account; running and other
        // accounts' work never copied by mistake.
        assertEquals("c2", Logic.pendingPromptFor(data, "a1")?.id)
        assertEquals("c4", Logic.pendingPromptFor(data, "a2")?.id)
        assertNull(Logic.pendingPromptFor(data, "nobody"))
        val doneOnly = AppData(
            commands = mutableListOf(
                command("c9", "a1", now, CommandStatus.DONE)
            )
        )
        assertNull(Logic.pendingPromptFor(doneOnly, "a1"))
    }

    @Test
    fun downloadFileNameGuessesLikeABrowser() {
        // Content-Disposition wins, quoted and RFC 5987 forms.
        assertEquals(
            "report.pdf",
            Logic.downloadFileName(
                "https://example.com/files/123",
                "attachment; filename=\"report.pdf\"", "application/pdf"
            )
        )
        assertEquals(
            "my report.pdf",
            Logic.downloadFileName(
                "https://example.com/files/123",
                "attachment; filename*=UTF-8''my%20report.pdf",
                "application/pdf"
            )
        )
        // Else the last part of the link, query cut, escapes decoded.
        assertEquals(
            "sheet 1.xlsx",
            Logic.downloadFileName(
                "https://example.com/a/sheet%201.xlsx?token=abc#x",
                null, null
            )
        )
        // No name anywhere: honest fallback with a mime extension.
        assertEquals(
            "download.pdf",
            Logic.downloadFileName(
                "https://example.com/", null, "application/pdf"
            )
        )
        assertEquals(
            "download",
            Logic.downloadFileName(
                "https://example.com/", null, "application/octet-stream"
            )
        )
        // Extension added from mime only when the name has none.
        assertEquals(
            "photo.jpg",
            Logic.downloadFileName(
                "https://example.com/photo", null, "image/jpeg"
            )
        )
        assertEquals(
            "photo.png",
            Logic.downloadFileName(
                "https://example.com/photo.png", null, "image/jpeg"
            )
        )
    }

    @Test
    fun downloadFileNameRefusesBlobDataAndStripsPaths() {
        // blob:/data: cannot go to DownloadManager: null, so the
        // workspace says so instead of faking a download.
        assertNull(Logic.downloadFileName("blob:https://x/1", null, null))
        assertNull(Logic.downloadFileName("data:text/plain,hi", null, null))
        assertNull(Logic.downloadFileName("", null, null))
        assertNull(Logic.downloadFileName("file:///sdcard/x", null, null))
        // A hostile name cannot escape the Downloads folder.
        assertEquals(
            "passwd",
            Logic.downloadFileName(
                "https://example.com/x",
                "attachment; filename=\"../../etc/passwd\"", null
            )
        )
        assertEquals(
            "evil.txt",
            Logic.downloadFileName(
                "https://example.com/x",
                "attachment; filename=\"..\\..\\evil.txt\"", null
            )
        )
    }

    @Test
    fun updateUrlIsLatestGitHubRelease() {
        assertEquals(
            "https://github.com/OfferPk/ai-accounts-control/releases/latest",
            Logic.UPDATE_URL
        )
        // The update link itself passes the app's own link rules.
        assertEquals(Logic.UPDATE_URL, Logic.normalizeUrl(Logic.UPDATE_URL))
    }

    @Test
    fun v130WorkspaceTextsExistInBothLanguages() {
        val ur = AllTexts.urdu
        val en = AllTexts.english
        val pairs = listOf(
            ur.workspaceTitle to en.workspaceTitle,
            ur.workspaceLogoutBody to en.workspaceLogoutBody,
            ur.workspaceOldWebViewBody to en.workspaceOldWebViewBody,
            ur.workspaceNoPending to en.workspaceNoPending,
            ur.checkForUpdates to en.checkForUpdates
        )
        for ((urduText, englishText) in pairs) {
            assertTrue(urduText.isNotBlank())
            assertTrue(englishText.isNotBlank())
            assertTrue(urduText != englishText)
        }
        // Every workspace text exists in both languages, none blank.
        // Its own class, like ArmyTexts, for the JVM argument limit.
        val fields = ur.workspace.javaClass.declaredFields
            .filter { it.type == String::class.java }
        assertEquals(24, fields.size)
        for (field in fields) {
            field.isAccessible = true
            assertTrue(field.name, (field.get(ur.workspace) as String).isNotBlank())
            assertTrue(field.name, (field.get(en.workspace) as String).isNotBlank())
        }
    }
    // ---------- in-app update (v1.31) ----------

    private fun releaseJson(
        tag: String = "v1.31",
        assetName: String = "ai-accounts-control-v1.31.apk",
        url: String = "https://github.com/OfferPk/ai-accounts-control" +
            "/releases/download/v1.31/ai-accounts-control-v1.31.apk",
        size: Long = 1132779L,
        digest: String? = "sha256:" + "a".repeat(64),
        draft: Boolean = false,
        prerelease: Boolean = false
    ): String {
        val digestField = if (digest == null) "" else
            ""","digest":"$digest""""
        return """{"tag_name":"$tag","draft":$draft,""" +
            """"prerelease":$prerelease,"assets":[{"name":"$assetName",""" +
            """"browser_download_url":"$url","size":$size$digestField}]}"""
    }

    @Test
    fun parseLatestReleaseAcceptsOwnReleaseOnly() {
        val release = Logic.parseLatestRelease(releaseJson())
        assertEquals("v1.31", release?.tag)
        assertEquals("1.31", release?.versionName)
        assertEquals("ai-accounts-control-v1.31.apk", release?.assetName)
        assertEquals(1132779L, release?.sizeBytes)
        assertEquals("a".repeat(64), release?.sha256)
        assertEquals(
            "https://api.github.com/repos/OfferPk/" +
                "ai-accounts-control/releases/latest",
            Logic.UPDATE_API_URL
        )
        // A second, unrelated asset beside ours does not confuse it.
        val withExtra = releaseJson().replace(
            "\"assets\":[",
            "\"assets\":[{\"name\":\"notes.txt\"," +
                "\"browser_download_url\":\"https://example.com/n\"," +
                "\"size\":10},"
        )
        assertEquals("1.31", Logic.parseLatestRelease(withExtra)?.versionName)
    }

    @Test
    fun parseLatestReleaseRefusesForeignOrBroken() {
        // Another server, another repo, another file name: refused.
        assertNull(Logic.parseLatestRelease(releaseJson(
            url = "https://example.com/ai-accounts-control-v1.31.apk"
        )))
        assertNull(Logic.parseLatestRelease(releaseJson(
            url = "https://github.com/SomeoneElse/ai-accounts-control" +
                "/releases/download/v1.31/ai-accounts-control-v1.31.apk"
        )))
        assertNull(Logic.parseLatestRelease(releaseJson(
            assetName = "other-app-v1.31.apk"
        )))
        // Tag and asset version must agree.
        assertNull(Logic.parseLatestRelease(releaseJson(tag = "v1.32")))
        assertNull(Logic.parseLatestRelease(releaseJson(tag = "release-1")))
        assertNull(Logic.parseLatestRelease(releaseJson(tag = "1.31")))
        // Draft and pre-release never install.
        assertNull(Logic.parseLatestRelease(releaseJson(draft = true)))
        assertNull(Logic.parseLatestRelease(releaseJson(prerelease = true)))
        // Digest must be present and a real SHA-256.
        assertNull(Logic.parseLatestRelease(releaseJson(digest = null)))
        assertNull(Logic.parseLatestRelease(releaseJson(
            digest = "sha256:xyz"
        )))
        assertNull(Logic.parseLatestRelease(releaseJson(
            digest = "md5:" + "a".repeat(32)
        )))
        // Size must be sane.
        assertNull(Logic.parseLatestRelease(releaseJson(size = 0L)))
        assertNull(Logic.parseLatestRelease(releaseJson(
            size = Logic.MAX_UPDATE_APK_BYTES + 1
        )))
        // Broken answers are refused, never guessed.
        assertNull(Logic.parseLatestRelease("not json"))
        assertNull(Logic.parseLatestRelease("{}"))
        assertNull(Logic.parseLatestRelease(""))
    }

    @Test
    fun compareVersionsAndIsNewer() {
        assertTrue((Logic.compareVersions("1.31", "1.30") ?: 0) > 0)
        assertTrue((Logic.compareVersions("1.30", "1.31") ?: 0) < 0)
        assertEquals(0, Logic.compareVersions("1.31", "1.31.0"))
        assertEquals(0, Logic.compareVersions("v1.31", "1.31"))
        assertTrue((Logic.compareVersions("2.0", "1.99") ?: 0) > 0)
        assertNull(Logic.compareVersions("1.x", "1.30"))
        assertNull(Logic.compareVersions("1.31", ""))
        assertTrue(Logic.isNewerVersion("1.31", "1.30"))
        assertFalse(Logic.isNewerVersion("1.30", "1.30"))
        assertFalse(Logic.isNewerVersion("1.29", "1.30"))
        assertFalse(Logic.isNewerVersion("1.31", null))
        assertFalse(Logic.isNewerVersion("junk", "1.30"))
    }

    @Test
    fun updateStateMachineSingleFlight() {
        val s = Logic.UpdateState.values().toSet()
        assertTrue(s.contains(Logic.UpdateState.INSTALLING))
        fun next(
            state: Logic.UpdateState, event: Logic.UpdateEvent
        ) = Logic.nextUpdateState(state, event)
        // Happy path, one step at a time.
        var state = Logic.UpdateState.IDLE
        state = next(state, Logic.UpdateEvent.CHECK_TAPPED)
        assertEquals(Logic.UpdateState.CHECKING, state)
        // Double-tap while checking: nothing starts twice.
        assertEquals(state, next(state, Logic.UpdateEvent.CHECK_TAPPED))
        assertEquals(state, next(state, Logic.UpdateEvent.DOWNLOAD_TAPPED))
        assertEquals(state, next(state, Logic.UpdateEvent.INSTALL_TAPPED))
        state = next(state, Logic.UpdateEvent.CHECK_FOUND_NEW)
        assertEquals(Logic.UpdateState.UPDATE_AVAILABLE, state)
        state = next(state, Logic.UpdateEvent.DOWNLOAD_TAPPED)
        assertEquals(Logic.UpdateState.DOWNLOADING, state)
        assertEquals(state, next(state, Logic.UpdateEvent.DOWNLOAD_TAPPED))
        assertEquals(state, next(state, Logic.UpdateEvent.CHECK_TAPPED))
        assertEquals(state, next(state, Logic.UpdateEvent.INSTALL_TAPPED))
        state = next(state, Logic.UpdateEvent.DOWNLOAD_DONE)
        assertEquals(Logic.UpdateState.VERIFYING, state)
        assertEquals(state, next(state, Logic.UpdateEvent.INSTALL_TAPPED))
        state = next(state, Logic.UpdateEvent.VERIFY_OK)
        assertEquals(Logic.UpdateState.READY_TO_INSTALL, state)
        state = next(state, Logic.UpdateEvent.INSTALL_TAPPED)
        assertEquals(Logic.UpdateState.INSTALLING, state)
        // Installing: a second installer can never start, by tap or
        // by any other event except the plain return result.
        for (event in Logic.UpdateEvent.values()) {
            if (event == Logic.UpdateEvent.RETURNED_NOT_INSTALLED) continue
            assertEquals(event.name, state, next(state, event))
        }
        state = next(state, Logic.UpdateEvent.RETURNED_NOT_INSTALLED)
        assertEquals(Logic.UpdateState.INSTALL_NOT_DONE, state)
        // Retry uses the same file: straight back to installing.
        assertEquals(
            Logic.UpdateState.INSTALLING,
            next(state, Logic.UpdateEvent.INSTALL_TAPPED)
        )
        // Permission path: ready -> need permission -> ready again.
        var perm = Logic.UpdateState.READY_TO_INSTALL
        perm = next(perm, Logic.UpdateEvent.PERMISSION_MISSING)
        assertEquals(Logic.UpdateState.NEED_PERMISSION, perm)
        assertEquals(perm, next(perm, Logic.UpdateEvent.INSTALL_TAPPED))
        perm = next(perm, Logic.UpdateEvent.PERMISSION_GRANTED)
        assertEquals(Logic.UpdateState.READY_TO_INSTALL, perm)
        // Cancel keeps the known release; failure can retry.
        assertEquals(
            Logic.UpdateState.UPDATE_AVAILABLE,
            next(
                Logic.UpdateState.DOWNLOADING,
                Logic.UpdateEvent.DOWNLOAD_CANCELLED
            )
        )
        assertEquals(
            Logic.UpdateState.FAILED,
            next(
                Logic.UpdateState.DOWNLOADING,
                Logic.UpdateEvent.DOWNLOAD_FAILED
            )
        )
        assertEquals(
            Logic.UpdateState.DOWNLOADING,
            next(
                Logic.UpdateState.FAILED,
                Logic.UpdateEvent.DOWNLOAD_TAPPED
            )
        )
        assertEquals(
            Logic.UpdateState.CHECKING,
            next(Logic.UpdateState.FAILED, Logic.UpdateEvent.CHECK_TAPPED)
        )
        assertEquals(
            Logic.UpdateState.UP_TO_DATE,
            next(
                Logic.UpdateState.CHECKING,
                Logic.UpdateEvent.CHECK_UP_TO_DATE
            )
        )
        assertTrue(Logic.updateBusy(Logic.UpdateState.DOWNLOADING))
        assertTrue(Logic.updateBusy(Logic.UpdateState.INSTALLING))
        assertFalse(Logic.updateBusy(Logic.UpdateState.IDLE))
        assertFalse(Logic.updateBusy(Logic.UpdateState.READY_TO_INSTALL))
    }

    @Test
    fun updateRedirectAllowlist() {
        assertTrue(Logic.isAllowedUpdateRedirect(
            "https://github.com/OfferPk/ai-accounts-control/releases/" +
                "download/v1.31/ai-accounts-control-v1.31.apk"
        ))
        assertTrue(Logic.isAllowedUpdateRedirect(
            "https://release-assets.githubusercontent.com/github-" +
                "production-release-asset/1/2?sig=abc"
        ))
        assertTrue(Logic.isAllowedUpdateRedirect(
            "https://objects.githubusercontent.com/x"
        ))
        assertFalse(Logic.isAllowedUpdateRedirect(
            "http://github.com/x"
        ))
        assertFalse(Logic.isAllowedUpdateRedirect(
            "https://example.com/x.apk"
        ))
        assertFalse(Logic.isAllowedUpdateRedirect(
            "https://github.com.example.com/x"
        ))
        assertFalse(Logic.isAllowedUpdateRedirect(
            "https://user@github.com/x"
        ))
        assertFalse(Logic.isAllowedUpdateRedirect(""))
    }

    @Test
    fun downloadedFileAndArchiveChecks() {
        val sha = "b".repeat(64)
        assertNull(Logic.checkDownloadedFile(100L, 100L, sha, sha))
        assertNull(Logic.checkDownloadedFile(
            100L, 100L, sha, sha.uppercase()
        ))
        assertEquals(
            Logic.UpdateFailure.SIZE_MISMATCH,
            Logic.checkDownloadedFile(100L, 99L, sha, sha)
        )
        assertEquals(
            Logic.UpdateFailure.HASH_MISMATCH,
            Logic.checkDownloadedFile(100L, 100L, sha, "c".repeat(64))
        )
        assertNull(Logic.checkArchiveApk(
            "pk.offer.aiaccounts", 31L, 30L, true
        ))
        assertEquals(
            Logic.UpdateFailure.WRONG_PACKAGE,
            Logic.checkArchiveApk("pk.other.app", 31L, 30L, true)
        )
        assertEquals(
            Logic.UpdateFailure.WRONG_PACKAGE,
            Logic.checkArchiveApk(null, 31L, 30L, true)
        )
        assertEquals(
            Logic.UpdateFailure.VERSION_NOT_NEWER,
            Logic.checkArchiveApk("pk.offer.aiaccounts", 30L, 30L, true)
        )
        assertEquals(
            Logic.UpdateFailure.VERSION_NOT_NEWER,
            Logic.checkArchiveApk("pk.offer.aiaccounts", 29L, 30L, true)
        )
        assertEquals(
            Logic.UpdateFailure.SIGNING_MISMATCH,
            Logic.checkArchiveApk("pk.offer.aiaccounts", 31L, 30L, false)
        )
    }

    @Test
    fun downloadPercentAndFormatSize() {
        assertEquals(0, Logic.downloadPercent(0L, 100L))
        assertEquals(50, Logic.downloadPercent(50L, 100L))
        assertEquals(100, Logic.downloadPercent(100L, 100L))
        assertEquals(100, Logic.downloadPercent(150L, 100L))
        assertEquals(0, Logic.downloadPercent(10L, 0L))
        assertEquals("1.1 MB", Logic.formatUpdateSize(1132779L))
        assertEquals("1.0 MB", Logic.formatUpdateSize(1024L * 1024L))
        assertEquals("512 KB", Logic.formatUpdateSize(512L * 1024L))
        assertEquals("900 B", Logic.formatUpdateSize(900L))
    }

    @Test
    fun v131UpdateTextsExistInBothLanguages() {
        val ur = AllTexts.urdu
        val en = AllTexts.english
        val pairs = listOf(
            ur.updateUpToDate to en.updateUpToDate,
            ur.updateAvailableTitle to en.updateAvailableTitle,
            ur.updateInstallNotDone to en.updateInstallNotDone,
            ur.updatePermissionBody to en.updatePermissionBody,
            ur.updateErrorHash to en.updateErrorHash,
            ur.checkForUpdatesBody to en.checkForUpdatesBody
        )
        for ((urduText, englishText) in pairs) {
            assertTrue(urduText.isNotBlank())
            assertTrue(englishText.isNotBlank())
            assertTrue(urduText != englishText)
        }
        // Every update text exists in both languages, none blank.
        // Its own class, like ArmyTexts, for the JVM argument limit.
        val fields = ur.update.javaClass.declaredFields
            .filter { it.type == String::class.java }
        assertEquals(35, fields.size)
        for (field in fields) {
            field.isAccessible = true
            assertTrue(field.name, (field.get(ur.update) as String).isNotBlank())
            assertTrue(field.name, (field.get(en.update) as String).isNotBlank())
        }
    }

    // ---------- per-account proxy (v1.32) ----------

    @Test
    fun proxyValidationAcceptsHostIpv4Ipv6AndCutsPasteSpace() {
        val http = Logic.validateProxy(
            ProxyType.HTTP, "  Proxy.Example.COM. ", " 8080 "
        )
        assertEquals(
            Logic.ProxySetting(ProxyType.HTTP, "proxy.example.com", 8080),
            http.setting
        )
        assertNull(http.problem)
        assertEquals(
            "1.2.3.4",
            Logic.validateProxy(ProxyType.SOCKS, "1.2.3.4", "1080")
                .setting?.host
        )
        assertEquals(
            "2001:db8::1",
            Logic.validateProxy(ProxyType.SOCKS, "[2001:DB8::1]", "1080")
                .setting?.host
        )
        // No proxy is always fine, whatever the fields hold.
        assertEquals(
            ProxyType.NONE,
            Logic.validateProxy(ProxyType.NONE, "junk", "junk")
                .setting?.type
        )
    }

    @Test
    fun proxyValidationRefusesBadHostAndPortPlainly() {
        assertEquals(
            Logic.ProxyProblem.HOST_EMPTY,
            Logic.validateProxy(ProxyType.HTTP, "  ", "8080").problem
        )
        for (bad in listOf(
            "http://proxy.example.com", "proxy.example.com/path",
            "user:secret@proxy.example.com", "proxy_example.com",
            "-proxy.example.com", "proxy..example.com",
            "999.1.1.1", "01.2.3.4", "2001:::1", "12345::1",
            "proxy example.com"
        )) {
            assertEquals(
                bad, Logic.ProxyProblem.HOST_INVALID,
                Logic.validateProxy(ProxyType.HTTP, bad, "8080").problem
            )
        }
        for (badPort in listOf("", "0", "65536", "-1", "80a", "999999")) {
            assertEquals(
                badPort, Logic.ProxyProblem.PORT_INVALID,
                Logic.validateProxy(
                    ProxyType.HTTP, "proxy.example.com", badPort
                ).problem
            )
        }
        assertEquals(
            65535,
            Logic.validateProxy(
                ProxyType.HTTP, "proxy.example.com", "65535"
            ).setting?.port
        )
    }

    @Test
    fun proxyRuleAndDisplayAreExact() {
        assertEquals(
            "http://proxy.example.com:8080",
            Logic.proxyRule(
                Logic.ProxySetting(ProxyType.HTTP, "proxy.example.com", 8080)
            )
        )
        assertEquals(
            "socks://[2001:db8::1]:1080",
            Logic.proxyRule(
                Logic.ProxySetting(ProxyType.SOCKS, "2001:db8::1", 1080)
            )
        )
        assertEquals(
            "SOCKS 1.2.3.4:1080",
            Logic.proxyDisplay(
                Logic.ProxySetting(ProxyType.SOCKS, "1.2.3.4", 1080)
            )
        )
    }

    @Test
    fun proxyDecisionIsFailClosed() {
        val direct = account("d1")
        assertEquals(
            Logic.ProxyDecision.LOAD_DIRECT,
            Logic.proxyDecision(direct, proxyOverrideSupported = true)
        )
        assertEquals(
            Logic.ProxyDecision.LOAD_DIRECT,
            Logic.proxyDecision(direct, proxyOverrideSupported = false)
        )
        val proxied = account("p1").apply {
            proxyType = ProxyType.HTTP
            proxyHost = "proxy.example.com"
            proxyPort = 8080
        }
        assertEquals(
            Logic.ProxyDecision.APPLY_THEN_LOAD,
            Logic.proxyDecision(proxied, proxyOverrideSupported = true)
        )
        // Unsupported never becomes a quiet direct load.
        assertEquals(
            Logic.ProxyDecision.BLOCK_UNSUPPORTED,
            Logic.proxyDecision(proxied, proxyOverrideSupported = false)
        )
        val invalid = account("p2").apply {
            proxyType = ProxyType.SOCKS
            proxyHost = "bad host"
            proxyPort = 1080
        }
        assertTrue(Logic.proxySettingInvalid(invalid))
        assertEquals(
            Logic.ProxyDecision.BLOCK_INVALID,
            Logic.proxyDecision(invalid, proxyOverrideSupported = true)
        )
        assertEquals(
            Logic.ProxyDecision.BLOCK_INVALID,
            Logic.proxyDecision(invalid, proxyOverrideSupported = false)
        )
    }

    /** One-shot local server answering [reply] to whatever arrives. */
    private fun proxyTestAgainst(reply: ByteArray): Logic.ProxyTestResult {
        val server = java.net.ServerSocket(0)
        val thread = Thread {
            try {
                server.accept().use { socket ->
                    socket.soTimeout = 3000
                    val input = socket.getInputStream()
                    val buffer = ByteArray(1024)
                    input.read(buffer)
                    socket.getOutputStream().write(reply)
                    socket.getOutputStream().flush()
                }
            } catch (e: Exception) {
                // Test server closing is not a failure.
            }
        }
        thread.isDaemon = true
        thread.start()
        return try {
            Logic.testProxySocket(
                Logic.ProxySetting(
                    ProxyType.HTTP, "127.0.0.1", server.localPort
                ),
                timeoutMs = 3000
            )
        } finally {
            server.close()
        }
    }

    @Test
    fun proxySocketTestHttpOkAuthAndRefused() {
        val ok = proxyTestAgainst(
            "HTTP/1.0 200 OK\r\nContent-Length: 0\r\n\r\n"
                .toByteArray(Charsets.US_ASCII)
        )
        assertTrue(ok.ok)
        assertTrue(ok.millis >= 0L)
        assertFalse(ok.authRequired)

        val auth = proxyTestAgainst(
            "HTTP/1.0 407 Proxy Authentication Required\r\n\r\n"
                .toByteArray(Charsets.US_ASCII)
        )
        assertFalse(auth.ok)
        assertTrue(auth.authRequired)

        val garbage = proxyTestAgainst(
            "hello\r\n".toByteArray(Charsets.US_ASCII)
        )
        assertFalse(garbage.ok)
        assertFalse(garbage.authRequired)

        // A closed port is unreachable, never reported working.
        val closed = java.net.ServerSocket(0)
        val port = closed.localPort
        closed.close()
        val refused = Logic.testProxySocket(
            Logic.ProxySetting(ProxyType.HTTP, "127.0.0.1", port),
            timeoutMs = 2000
        )
        assertFalse(refused.ok)
        assertTrue(refused.unreachable)
    }

    @Test
    fun proxySocketTestSocksGreeting() {
        fun socksAgainst(reply: ByteArray): Logic.ProxyTestResult {
            val server = java.net.ServerSocket(0)
            val thread = Thread {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 3000
                        val greeting = ByteArray(3)
                        var read = 0
                        while (read < 3) {
                            val n = socket.getInputStream()
                                .read(greeting, read, 3 - read)
                            if (n == -1) break
                            read += n
                        }
                        socket.getOutputStream().write(reply)
                        socket.getOutputStream().flush()
                    }
                } catch (e: Exception) {
                    // Test server closing is not a failure.
                }
            }
            thread.isDaemon = true
            thread.start()
            return try {
                Logic.testProxySocket(
                    Logic.ProxySetting(
                        ProxyType.SOCKS, "127.0.0.1", server.localPort
                    ),
                    timeoutMs = 3000
                )
            } finally {
                server.close()
            }
        }
        assertTrue(socksAgainst(byteArrayOf(0x05, 0x00)).ok)
        val noMethod = socksAgainst(byteArrayOf(0x05, 0xFF.toByte()))
        assertFalse(noMethod.ok)
        assertTrue(noMethod.authRequired)
    }

    @Test
    fun v132ProxyTextsExistInBothLanguages() {
        val ur = AllTexts.urdu
        val en = AllTexts.english
        val pairs = listOf(
            ur.proxyTitle to en.proxyTitle,
            ur.proxyNote to en.proxyNote,
            ur.proxyBlockedUnsupported to en.proxyBlockedUnsupported,
            ur.proxyOpenWithoutBody to en.proxyOpenWithoutBody,
            ur.proxyDownloadBlocked to en.proxyDownloadBlocked,
            ur.proxyTestAuth to en.proxyTestAuth
        )
        for ((urduText, englishText) in pairs) {
            assertTrue(urduText.isNotBlank())
            assertTrue(englishText.isNotBlank())
            assertTrue(urduText != englishText)
        }
        val fields = ur.proxy.javaClass.declaredFields
            .filter { it.type == String::class.java }
        assertEquals(42, fields.size)
        for (field in fields) {
            field.isAccessible = true
            assertTrue(field.name, (field.get(ur.proxy) as String).isNotBlank())
            assertTrue(field.name, (field.get(en.proxy) as String).isNotBlank())
        }
    }
}
