package pk.offer.aiaccounts.core

import java.util.Calendar
import java.util.UUID

/** Pure logic: dashboard numbers, suggestion, validation. Fully unit-tested. */
object Logic {

    const val MAX_ACTIVITY = 200

    fun newId(): String = UUID.randomUUID().toString()

    // ---------- dates ----------

    fun startOfDay(millis: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = millis
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun isToday(millis: Long, now: Long): Boolean {
        val start = startOfDay(now)
        val cal = Calendar.getInstance()
        cal.timeInMillis = start
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return millis >= start && millis < cal.timeInMillis
    }

    // ---------- dashboard numbers ----------

    data class Stats(
        val totalAccounts: Int,
        val onAccounts: Int,
        val openAccounts: Int,
        val permissionWaiting: Int,
        val creditLowAccounts: Int,
        val todayCommands: Int,
        val activeCommands: Int,
        val doneToday: Int
    )

    fun stats(data: AppData, now: Long): Stats = Stats(
        totalAccounts = data.accounts.size,
        onAccounts = data.accounts.count { it.isOn },
        openAccounts = data.accounts.count { it.isOn && it.state == AccountState.OPEN },
        permissionWaiting = data.accounts.count { it.isOn && it.state == AccountState.PERMISSION },
        creditLowAccounts = data.accounts.count { isCreditLow(it, now) },
        todayCommands = data.commands.count { isToday(it.createdAt, now) },
        activeCommands = data.commands.count { it.status != CommandStatus.DONE },
        doneToday = data.commands.count {
            it.status == CommandStatus.DONE && isToday(it.updatedAt, now)
        }
    )

    fun commandsFor(data: AppData, accountId: String): List<CommandItem> =
        data.commands.filter { it.accountId == accountId }

    fun todayCountFor(data: AppData, accountId: String, now: Long): Int =
        commandsFor(data, accountId).count { isToday(it.createdAt, now) }

    fun totalCountFor(data: AppData, accountId: String): Int =
        commandsFor(data, accountId).size

    fun activeCountFor(data: AppData, accountId: String): Int =
        commandsFor(data, accountId).count { it.status != CommandStatus.DONE }

    /** Last activity on an account: newest of command created/updated times. */
    fun lastCommandAt(data: AppData, accountId: String): Long? =
        commandsFor(data, accountId).maxOfOrNull { maxOf(it.createdAt, it.updatedAt) }

    /**
     * Sort key so "Claude 2" comes before "Claude 10": the trailing number
     * is padded, the rest compares as text. Names without a number sort
     * by their full text.
     */
    fun naturalNameKey(name: String): String {
        val trimmed = name.trim().lowercase()
        val digits = trimmed.takeLastWhile { it.isDigit() }
        if (digits.isEmpty()) return trimmed
        val base = trimmed.dropLast(digits.length)
        return base + digits.padStart(10, '0')
    }

    /**
     * "Best free account" for the next task, computed ONLY from babar's own
     * manual data: ON, state open, credit not marked low. Among those, the
     * one with fewest active commands, then fewest today, then longest idle.
     * Returns null when no account qualifies — the app says so plainly.
     */
    fun suggestBest(data: AppData, now: Long): Account? {
        val candidates = data.accounts.filter {
            it.isOn && it.state == AccountState.OPEN && !isCreditLow(it, now) &&
                openUrlFor(it) != null
        }
        if (candidates.isEmpty()) return null
        return candidates.sortedWith(
            compareBy<Account> { activeCountFor(data, it.id) }
                .thenBy { todayCountFor(data, it.id, now) }
                .thenBy { lastCommandAt(data, it.id) ?: 0L }
                .thenBy { naturalNameKey(it.name) }
        ).first()
    }

    // ---------- credit reset time (manual, babar's own estimate) ----------

    /**
     * True while the account counts as credit-low. When babar set a time for
     * the credit to come back and that time has passed, the mark clears
     * itself — no need to remember to unmark it.
     */
    fun isCreditLow(account: Account, now: Long): Boolean =
        account.creditLow && (account.creditResetAt <= 0L || account.creditResetAt > now)

    /** Minutes until the credit is expected back, or null when no future time is set. */
    fun creditMinutesLeft(account: Account, now: Long): Long? {
        if (!isCreditLow(account, now) || account.creditResetAt <= now) return null
        return (account.creditResetAt - now + 59_999L) / 60_000L
    }

    /** Tonight at midnight (start of tomorrow). */
    fun tonightResetAt(now: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = startOfDay(now)
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    /** Tomorrow morning 9 o'clock. */
    fun tomorrowMorningResetAt(now: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = tonightResetAt(now)
        cal.set(Calendar.HOUR_OF_DAY, 9)
        return cal.timeInMillis
    }

    // ---------- mutations ----------

    /** Deleting an account also deletes its commands. Returns removed command count. */
    fun removeAccount(data: AppData, accountId: String): Int {
        val before = data.commands.size
        data.commands.removeAll { it.accountId == accountId }
        data.accounts.removeAll { it.id == accountId }
        return before - data.commands.size
    }

    fun addActivity(data: AppData, urdu: String, english: String, now: Long) {
        data.activity.add(0, ActivityItem(newId(), urdu, english, now))
        while (data.activity.size > MAX_ACTIVITY) {
            data.activity.removeAt(data.activity.size - 1)
        }
    }

    // ---------- bulk add ----------

    const val MAX_BULK_ACCOUNTS = 50

    /**
     * Names for bulk-adding accounts of one service: "Claude 1", "Claude 2",
     * ... skipping any name that already exists (any letter case), so adding
     * 17 accounts never overwrites or duplicates an earlier one. Returns an
     * empty list for a blank service or a count outside 1..MAX_BULK_ACCOUNTS.
     */
    fun bulkAccountNames(
        service: String,
        count: Int,
        existingNames: Collection<String>
    ): List<String> {
        val base = service.trim()
        if (base.isEmpty() || count !in 1..MAX_BULK_ACCOUNTS) return emptyList()
        val taken = existingNames.map {
            it.trim().replace(Regex("\\s+"), " ").lowercase()
        }.toMutableSet()
        val names = mutableListOf<String>()
        var number = 1
        while (names.size < count) {
            val candidate = "$base $number"
            if (taken.add(candidate.lowercase())) names.add(candidate)
            number++
        }
        return names
    }

    // ---------- bulk task distribution ----------

    const val MAX_BULK_TASKS = 20

    /** One task per line; blank lines are dropped, at most [MAX_BULK_TASKS]. */
    fun parseTaskLines(raw: String): List<String> = parseTaskLinesResult(raw).tasks

    /** Parsed tasks plus how many written lines were left out by the cap. */
    data class TaskLinesResult(
        val tasks: List<String>,
        val droppedCount: Int,
        val droppedLines: List<String> = emptyList()
    )

    /**
     * Like [parseTaskLines] but also counts the lines beyond the cap, so the
     * app can tell babar exactly how many tasks were not taken instead of
     * silently cutting them.
     */
    fun parseTaskLinesResult(raw: String): TaskLinesResult {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return TaskLinesResult(
            tasks = lines.take(MAX_BULK_TASKS),
            droppedCount = (lines.size - MAX_BULK_TASKS).coerceAtLeast(0),
            droppedLines = lines.drop(MAX_BULK_TASKS)
        )
    }

    /**
     * Hands each task to the best free account, one by one, counting the
     * tasks already handed out in this round so the load spreads instead of
     * piling onto one account. Only ON, open, credit-not-low accounts count,
     * optionally of one service. A task with no free account gets null —
     * it is never silently dropped or forced onto a busy/closed account.
     * Pure: does not mutate [data]; the caller saves the previewed result.
     */
    fun distributeTasks(
        data: AppData,
        tasks: List<String>,
        service: String?,
        now: Long
    ): List<Pair<String, Account?>> {
        val extraLoad = mutableMapOf<String, Int>()
        return tasks.map { task ->
            val candidates = data.accounts.filter { account ->
                account.isOn && account.state == AccountState.OPEN &&
                    !isCreditLow(account, now) && openUrlFor(account) != null &&
                    (service.isNullOrBlank() ||
                        account.service.equals(service.trim(), ignoreCase = true))
            }
            val chosen = candidates.sortedWith(
                compareBy<Account> {
                    activeCountFor(data, it.id) + (extraLoad[it.id] ?: 0)
                }
                    .thenBy { todayCountFor(data, it.id, now) + (extraLoad[it.id] ?: 0) }
                    .thenBy { lastCommandAt(data, it.id) ?: 0L }
                    .thenBy { naturalNameKey(it.name) }
            ).firstOrNull()
            if (chosen != null) {
                extraLoad[chosen.id] = (extraLoad[chosen.id] ?: 0) + 1
            }
            task to chosen
        }
    }

    // ---------- validation ----------

    fun isValidAccountName(name: String): Boolean = name.trim().isNotEmpty()

    /**
     * Settings "about" line. The version number comes from the installed
     * package, never a hand-written copy that can go stale; when it cannot
     * be read the number is left out rather than guessed.
     */
    fun versionLine(
        versionLabel: String, versionName: String?,
        totalLabel: String, totalAccounts: Int,
        commandsLabel: String, commandCount: Int
    ): String {
        val version = versionName?.trim().orEmpty()
        val head = if (version.isEmpty()) versionLabel else "$versionLabel $version"
        return "$head  ·  $totalLabel: $totalAccounts  ·  $commandsLabel: $commandCount"
    }

    /**
     * The link to open for an account, or null when it has no usable link.
     * Used by the one-button "write command, copy, open service" flow.
     */
    fun openUrlFor(account: Account): String? =
        normalizeUrl(account.url)?.takeIf { it.isNotEmpty() }

    /**
     * Normalises a service link. Empty stays empty (account without a link is
     * allowed; opening it then explains). Only http/https links are accepted,
     * so a pasted "javascript:" or similar can never be opened by the app.
     * Returns null for an invalid link.
     */
    fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.any { it.isWhitespace() }) return null
        val lower = trimmed.lowercase()
        val withScheme = when {
            lower.startsWith("https://") -> trimmed
            // Plain http is rejected: login pages must be https.
            lower.startsWith("http://") -> return null
            lower.contains("://") -> return null
            lower.startsWith("javascript:") || lower.startsWith("data:") ||
                lower.startsWith("file:") || lower.startsWith("intent:") -> return null
            else -> "https://$trimmed"
        }
        // Strict parse: a real host, a sane port, and no user:password@host,
        // so a password can never be stored in a URL and a look-alike or
        // broken link (https://#a.b, .a.b, bad port) is refused up front.
        val uri = try {
            java.net.URI(withScheme)
        } catch (e: Exception) {
            return null
        }
        if (uri.scheme?.lowercase() != "https") return null
        if (!uri.userInfo.isNullOrEmpty()) return null
        val host = uri.host?.lowercase()?.removeSuffix(".") ?: return null
        if (!isValidHost(host)) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        val portPart = if (uri.port == -1) "" else ":${uri.port}"
        val path = uri.rawPath ?: ""
        val query = uri.rawQuery?.let { "?$it" } ?: ""
        val fragment = uri.rawFragment?.let { "#$it" } ?: ""
        return "https://$host$portPart$path$query$fragment"
    }

    private fun isValidHost(host: String): Boolean {
        if (host.length !in 4..253 || !host.contains(".")) return false
        val labels = host.split(".")
        if (labels.any { it.isEmpty() || it.length > 63 }) return false
        if (labels.any { label ->
                label.startsWith("-") || label.endsWith("-") ||
                    !label.all { it.isLetterOrDigit() || it == '-' }
            }
        ) return false
        // Last part must look like a real ending (letters, at least two),
        // which also refuses raw number addresses for login pages.
        val last = labels.last()
        return last.length >= 2 && last.all { it.isLetter() }
    }

    /** Host of a normalised link, or null when there is no usable link. */
    fun hostOf(url: String): String? {
        val normalised = normalizeUrl(url)?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            java.net.URI(normalised).host?.lowercase()
        } catch (e: Exception) {
            null
        }
    }

    /**
     * True when a known service (Claude, Gemini, ...) points at a different
     * website than its own — a possible look-alike login page. Subdomains of
     * the real site and the www form are fine. Custom services never warn.
     */
    fun isForeignPresetLink(account: Account): Boolean {
        val preset = Services.presetFor(account.service) ?: return false
        val host = hostOf(account.url) ?: return false
        val presetHost = hostOf(preset.url) ?: return false
        fun bare(h: String) = h.removePrefix("www.")
        val a = bare(host)
        val b = bare(presetHost)
        return a != b && !a.endsWith(".$b") && !b.endsWith(".$a")
    }

    // ---------- daily-use helpers (v1.7) ----------

    /** Next free numbered name for a service, e.g. "Claude 2" when 1 and 3 exist. */
    fun nextAccountName(service: String, existingNames: Collection<String>): String =
        bulkAccountNames(service, 1, existingNames).firstOrNull()
            ?: (service.trim() + " 1")

    /** Things babar should know before giving a command to an account. */
    enum class AccountWarning { NO_LINK, OFF, CLOSED, PERMISSION, CREDIT_LOW, BUSY }

    /**
     * Warnings for the command dialog. Information only — babar may still
     * save on purpose (for example queue work for a closed account).
     */
    fun accountWarnings(data: AppData, account: Account, now: Long): List<AccountWarning> {
        val warnings = mutableListOf<AccountWarning>()
        if (openUrlFor(account) == null) warnings.add(AccountWarning.NO_LINK)
        if (!account.isOn) warnings.add(AccountWarning.OFF)
        when (account.state) {
            AccountState.CLOSED -> warnings.add(AccountWarning.CLOSED)
            AccountState.PERMISSION -> warnings.add(AccountWarning.PERMISSION)
            AccountState.OPEN -> {}
        }
        if (isCreditLow(account, now)) warnings.add(AccountWarning.CREDIT_LOW)
        if (activeCountFor(data, account.id) >= 3) warnings.add(AccountWarning.BUSY)
        return warnings
    }

    /** Copy-and-open means the work starts again, even from DONE. */
    fun statusAfterCopyOpen(status: CommandStatus): CommandStatus = CommandStatus.RUNNING

    /** Dark or not: "dark"/"light" are babar's own pick, anything else follows the phone. */
    fun isDark(themeChoice: String, systemNight: Boolean): Boolean = when (themeChoice) {
        "dark" -> true
        "light" -> false
        else -> systemNight
    }

    /** Command search: matches the task text or the account name, any case. */
    fun commandMatches(command: CommandItem, account: Account?, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return command.text.lowercase().contains(q) ||
            (account?.name?.lowercase()?.contains(q) == true) ||
            (account?.service?.lowercase()?.contains(q) == true)
    }

    // ---------- undo delete + backup reminder (v1.8) ----------

    /** A deleted account/command can be brought back for this long. */
    const val UNDO_WINDOW_MS = 30L * 24 * 60 * 60 * 1000

    /** Backup reminder after this long without a backup. */
    const val BACKUP_REMINDER_MS = 7L * 24 * 60 * 60 * 1000

    /** True when an undo slot is too old (or has no time) and must be cleared. */
    fun undoSlotExpired(deletedAt: Long, now: Long): Boolean =
        deletedAt <= 0L || now - deletedAt > UNDO_WINDOW_MS

    /**
     * Brings a deleted account back with all its commands. [deleted] is the
     * saved undo copy (one account plus its commands). A name that now
     * exists gets the next free numbered name; an account id that is
     * already back returns the live account, and colliding command ids
     * are replaced, so restoring never overwrites or duplicates a record.
     * Returns the restored account, or null when the copy holds no account.
     */
    fun restoreDeletedAccount(data: AppData, deleted: AppData): Account? {
        val source = deleted.accounts.firstOrNull() ?: return null
        val account = source.copy()
        if (data.accountById(account.id) != null) {
            // Already back (for example a save failed after restoring):
            // never add a second copy of the same account.
            return data.accountById(account.id)
        }
        val takenNames = data.accounts.map {
            it.name.trim().replace(Regex("\\s+"), " ").lowercase()
        }
        val ownKey = account.name.trim().replace(Regex("\\s+"), " ").lowercase()
        if (ownKey in takenNames) {
            val base = account.name.trim().replace(Regex("\\s*\\d+$"), "")
                .ifBlank { account.name.trim() }
            account.name = bulkAccountNames(base, 1, data.accounts.map { it.name })
                .firstOrNull() ?: (base + " 1")
        }
        data.accounts.add(account)
        val liveCommandIds = data.commands.map { it.id }.toMutableSet()
        for (command in deleted.commands) {
            if (command.accountId != source.id) continue
            val restored = command.copy(accountId = account.id)
            if (!liveCommandIds.add(restored.id)) {
                data.commands.add(restored.copy(id = newId()))
            } else {
                data.commands.add(restored)
            }
        }
        return account
    }

    /**
     * Brings one deleted command back. False (and no change) when its
     * account no longer exists or the command is already back.
     */
    fun restoreDeletedCommand(data: AppData, command: CommandItem): Boolean {
        if (data.accountById(command.accountId) == null) return false
        if (data.commands.any { it.id == command.id }) return false
        data.commands.add(command.copy())
        return true
    }

    /**
     * Backup reminder is due when there is data worth keeping, the last
     * backup is missing or at least a week old, and babar has not asked
     * to be reminded later. Shown as one line, never a popup.
     */
    fun backupReminderDue(
        lastBackupAt: Long, now: Long, accountCount: Int, snoozeUntil: Long
    ): Boolean {
        if (accountCount < 1) return false
        if (now < snoozeUntil) return false
        return lastBackupAt <= 0L || now - lastBackupAt >= BACKUP_REMINDER_MS
    }

    // ---------- shape / one-hand helpers (v1.9) ----------

    /** WCAG contrast ratio between two ARGB colours, 1.0 to 21.0. */
    fun contrastRatio(first: Int, second: Int): Double {
        fun luminance(color: Int): Double {
            fun channel(value: Int): Double {
                val c = value / 255.0
                return if (c <= 0.03928) c / 12.92
                else Math.pow((c + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel((color shr 16) and 0xFF) +
                0.7152 * channel((color shr 8) and 0xFF) +
                0.0722 * channel(color and 0xFF)
        }
        val a = luminance(first)
        val b = luminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    /**
     * What the screen shows that can change by itself while babar is away:
     * effective credit-low marks, the backup reminder, undo slot expiry,
     * and today's numbers. onResume repaints only when this changes, so
     * coming back from the browser keeps search focus and keyboard.
     */
    fun resumeSignature(
        data: AppData, now: Long,
        lastBackupAt: Long, snoozeUntil: Long,
        deletedAccountAt: Long, deletedCommandAt: Long
    ): String {
        // Credit state plus the minutes-left shown on the card, the
        // newest activity and last-opened times: opening a service and
        // coming back must show fresh numbers, not yesterday's card.
        val credit = data.accounts.joinToString(",") {
            if (isCreditLow(it, now)) {
                "1:" + (creditMinutesLeft(it, now) ?: -1L)
            } else "0"
        } + "|" + (data.activity.firstOrNull()?.at ?: 0L) +
            "|" + (data.accounts.maxOfOrNull { it.lastOpenedAt } ?: 0L)
        val reminder = backupReminderDue(
            lastBackupAt, now, data.accounts.size, snoozeUntil
        )
        val undoAccount = deletedAccountAt > 0L &&
            !undoSlotExpired(deletedAccountAt, now)
        val undoCommand = deletedCommandAt > 0L &&
            !undoSlotExpired(deletedCommandAt, now)
        return credit + "|" + reminder + "|" + undoAccount + "|" +
            undoCommand + "|" + startOfDay(now)
    }
}

/** App colours in one place so tests can prove every text pair is readable. */
data class PaletteColors(
    val bg: Int, val card: Int, val cardEdge: Int, val text: Int,
    val muted: Int, val accent: Int, val onAccent: Int, val green: Int,
    val amber: Int, val red: Int, val chipBg: Int
) {
    companion object {
        val dark = PaletteColors(
            bg = 0xFF0C1210.toInt(), card = 0xFF16201C.toInt(),
            cardEdge = 0xFF26352E.toInt(), text = 0xFFF2F5F3.toInt(),
            muted = 0xFFA7B5AE.toInt(), accent = 0xFF17875C.toInt(),
            onAccent = 0xFFFFFFFF.toInt(), green = 0xFF2FBF7F.toInt(),
            amber = 0xFFF2B544.toInt(), red = 0xFFF26D6D.toInt(),
            chipBg = 0xFF22312A.toInt()
        )
        val light = PaletteColors(
            bg = 0xFFF4F7F5.toInt(), card = 0xFFFFFFFF.toInt(),
            cardEdge = 0xFFD8E2DC.toInt(), text = 0xFF14201A.toInt(),
            muted = 0xFF5A6B62.toInt(), accent = 0xFF0D764C.toInt(),
            onAccent = 0xFFFFFFFF.toInt(), green = 0xFF0D764C.toInt(),
            amber = 0xFF8F5E00.toInt(), red = 0xFFC0392B.toInt(),
            chipBg = 0xFFE4EDE8.toInt()
        )
    }
}
