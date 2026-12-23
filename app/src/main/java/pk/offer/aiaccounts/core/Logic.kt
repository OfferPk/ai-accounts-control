package pk.offer.aiaccounts.core

import java.util.Calendar
import java.util.UUID

/** Pure logic: dashboard numbers, suggestion, validation. Fully unit-tested. */
object Logic {

    const val MAX_ACTIVITY = 200

    // ---------- data limits (v1.11) ----------
    // Two tiers. The UI tier stops NEW records long before daily use is
    // affected; the import hard ceiling is far above it. Existing data is
    // never deleted or refused by either tier (grandfather rule): a value
    // that is already longer than the UI limit may be saved unchanged or
    // shortened, never lengthened, and load/undo paths never reject the
    // app's own data.

    /** New accounts stop here; existing accounts always stay. */
    const val MAX_ACCOUNTS = 1000

    /** New commands stop here; existing commands always stay. */
    const val MAX_COMMANDS = 10000

    const val MAX_NAME_CHARS = 120
    const val MAX_SERVICE_CHARS = 80
    const val MAX_LINK_CHARS = 2048
    const val MAX_CREDIT_NOTE_CHARS = 500
    const val MAX_COMMAND_CHARS = 8000

    /** One bulk-task line; longer lines are kept and shown again. */
    const val MAX_BULK_TASK_CHARS = 1000

    /**
     * New records stop when the backup file would pass this size, so the
     * app's own backup always fits back through the 5 MB import cap.
     * Editing, deleting and opening always keep working.
     */
    const val MAX_BACKUP_BYTES_FOR_NEW = 4_718_592 // 4.5 MB

    /** Import hard ceiling: above it the whole file is refused, counted. */
    const val MAX_IMPORT_ACCOUNTS = 5000
    const val MAX_IMPORT_COMMANDS = 30000
    const val MAX_IMPORT_NAME_CHARS = 500
    const val MAX_IMPORT_SERVICE_CHARS = 300
    const val MAX_IMPORT_LINK_CHARS = 4096
    const val MAX_IMPORT_CREDIT_NOTE_CHARS = 2000
    const val MAX_IMPORT_COMMAND_CHARS = 20000
    const val MAX_IMPORT_ACTIVITY_CHARS = 1000
    const val MAX_IMPORT_ID_CHARS = 256

    /** Cards built at once on dashboard, commands and activity. */
    const val PAGE_SIZE = 50

    /** Timestamps are kept inside 1970..2100 so time math cannot overflow. */
    const val MAX_TIMESTAMP_MS = 4_102_444_800_000L

    fun coerceTimestamp(millis: Long): Long = millis.coerceIn(0L, MAX_TIMESTAMP_MS)

    /** Fields with a UI length limit, checked at save time. */
    enum class FieldKind { NAME, SERVICE, LINK, CREDIT_NOTE, COMMAND_TEXT }

    fun fieldLimit(kind: FieldKind): Int = when (kind) {
        FieldKind.NAME -> MAX_NAME_CHARS
        FieldKind.SERVICE -> MAX_SERVICE_CHARS
        FieldKind.LINK -> MAX_LINK_CHARS
        FieldKind.CREDIT_NOTE -> MAX_CREDIT_NOTE_CHARS
        FieldKind.COMMAND_TEXT -> MAX_COMMAND_CHARS
    }

    /**
     * True when [newValue] is longer than the UI limit for [kind] and may
     * not be saved. Grandfather rule: when the stored [oldValue] is
     * already longer than the limit, saving it unchanged or shortened is
     * allowed — only making it longer than it already is is refused.
     * Nothing is ever silently cut.
     */
    fun fieldTooLong(kind: FieldKind, newValue: String, oldValue: String?): Boolean {
        if (newValue.length <= fieldLimit(kind)) return false
        return oldValue == null || newValue.length > oldValue.length
    }

    /** How many more accounts may be added before the UI limit. */
    fun remainingAccounts(current: Int): Int =
        (MAX_ACCOUNTS - current).coerceAtLeast(0)

    /** How many more commands may be added before the UI limit. */
    fun remainingCommands(current: Int): Int =
        (MAX_COMMANDS - current).coerceAtLeast(0)

    /** True when the backup is too large for NEW records (edit/delete/open stay). */
    fun backupTooLargeForNew(backupBytes: Int): Boolean =
        backupBytes > MAX_BACKUP_BYTES_FOR_NEW

    /** Short size for Settings, e.g. "812 KB" or "1.2 MB". */
    fun formatDataSize(bytes: Int): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${(bytes + 1023) / 1024} KB"
        else -> String.format(
            java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0)
        )
    }

    /** One compiled whitespace pattern for name/search keys. */
    private val WHITESPACE = Regex("\\s+")

    /** Duplicate-check key: trimmed, single spaces, any letter case. */
    fun nameKey(name: String): String =
        name.trim().replace(WHITESPACE, " ").lowercase()

    /** Search query normalised once per render, not once per record. */
    fun normalizedQuery(query: String): String = query.trim().lowercase()

    /** Account search against an already-normalised [queryKey]. */
    fun accountMatchesSearch(account: Account, queryKey: String): Boolean =
        queryKey.isEmpty() ||
            account.name.lowercase().contains(queryKey) ||
            account.service.lowercase().contains(queryKey)

    /** Accounts by id, first one wins when an id repeats in old data. */
    fun accountsById(data: AppData): Map<String, Account> {
        val byId = LinkedHashMap<String, Account>()
        for (account in data.accounts) {
            if (!byId.containsKey(account.id)) byId[account.id] = account
        }
        return byId
    }

    /** How much of a list is shown, with the exact total beside it. */
    data class PageWindow(val shown: Int, val total: Int) {
        val hasMore: Boolean get() = shown < total
    }

    /** [requestedShown] clamped into the list, so nothing looks hidden. */
    fun pageWindow(total: Int, requestedShown: Int): PageWindow =
        PageWindow(requestedShown.coerceIn(0, total.coerceAtLeast(0)), total.coerceAtLeast(0))

    /** Shown count after one "show more" tap. */
    fun nextPageShown(currentShown: Int, total: Int): Int =
        minOf(total.coerceAtLeast(0), currentShown.coerceAtLeast(0) + PAGE_SIZE)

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

    /** Start of the day after [dayStart] (calendar day, DST-safe). */
    private fun startOfNextDay(dayStart: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = dayStart
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    fun isToday(millis: Long, now: Long): Boolean {
        val start = startOfDay(now)
        return millis >= start && millis < startOfNextDay(start)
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
        val doneToday: Int,
        /** Work split (v1.12): waiting, running, and done in total. */
        val pendingCommands: Int = 0,
        val runningCommands: Int = 0,
        val doneCommands: Int = 0
    )

    /**
     * Dashboard numbers in one pass over accounts and one over commands,
     * with the day boundary worked out once. Commands pointing at a
     * missing account are not counted.
     */
    fun stats(data: AppData, now: Long): Stats {
        var on = 0
        var open = 0
        var permission = 0
        var creditLow = 0
        val knownIds = HashSet<String>()
        for (account in data.accounts) {
            knownIds.add(account.id)
            if (account.isOn) {
                on++
                when (account.state) {
                    AccountState.OPEN -> open++
                    AccountState.PERMISSION -> permission++
                    AccountState.CLOSED -> {}
                }
            }
            if (isCreditLow(account, now)) creditLow++
        }
        val dayStart = startOfDay(now)
        val dayEnd = startOfNextDay(dayStart)
        var today = 0
        var active = 0
        var doneToday = 0
        var pending = 0
        var running = 0
        var done = 0
        for (command in data.commands) {
            if (command.accountId !in knownIds) continue
            if (command.createdAt >= dayStart && command.createdAt < dayEnd) today++
            when (command.status) {
                CommandStatus.PENDING -> { active++; pending++ }
                CommandStatus.RUNNING -> { active++; running++ }
                CommandStatus.DONE -> {
                    done++
                    if (command.updatedAt >= dayStart &&
                        command.updatedAt < dayEnd
                    ) doneToday++
                }
            }
        }
        return Stats(
            totalAccounts = data.accounts.size,
            onAccounts = on,
            openAccounts = open,
            permissionWaiting = permission,
            creditLowAccounts = creditLow,
            todayCommands = today,
            activeCommands = active,
            doneToday = doneToday,
            pendingCommands = pending,
            runningCommands = running,
            doneCommands = done
        )
    }

    /** Per-account command numbers, counted in a single pass. */
    data class AccountCounts(
        val today: Int,
        val total: Int,
        val active: Int,
        val lastAt: Long?,
        /** Work split (v1.12): waiting, running, done today. */
        val pending: Int = 0,
        val running: Int = 0,
        val doneToday: Int = 0
    )

    private class CountsBuilder {
        var today = 0
        var total = 0
        var active = 0
        var lastAt: Long? = null
        var pending = 0
        var running = 0
        var doneToday = 0
    }

    /**
     * Counts for every account from ONE pass over the commands, so a
     * dashboard render is accounts + commands, never accounts x commands.
     * Orphan commands (missing account) are counted nowhere. The map is
     * built fresh per render and never cached across a change, so a
     * number on screen can never be stale.
     */
    fun accountCounts(data: AppData, now: Long): Map<String, AccountCounts> {
        val builders = LinkedHashMap<String, CountsBuilder>()
        for (account in data.accounts) {
            if (!builders.containsKey(account.id)) {
                builders[account.id] = CountsBuilder()
            }
        }
        val dayStart = startOfDay(now)
        val dayEnd = startOfNextDay(dayStart)
        for (command in data.commands) {
            val builder = builders[command.accountId] ?: continue
            builder.total++
            if (command.createdAt >= dayStart && command.createdAt < dayEnd) {
                builder.today++
            }
            when (command.status) {
                CommandStatus.PENDING -> { builder.active++; builder.pending++ }
                CommandStatus.RUNNING -> { builder.active++; builder.running++ }
                CommandStatus.DONE -> {
                    if (command.updatedAt >= dayStart &&
                        command.updatedAt < dayEnd
                    ) builder.doneToday++
                }
            }
            val at = maxOf(command.createdAt, command.updatedAt)
            if (builder.lastAt == null || at > builder.lastAt!!) builder.lastAt = at
        }
        val counts = LinkedHashMap<String, AccountCounts>()
        for ((id, builder) in builders) {
            counts[id] = AccountCounts(
                builder.today, builder.total, builder.active, builder.lastAt,
                builder.pending, builder.running, builder.doneToday
            )
        }
        return counts
    }

    fun commandsFor(data: AppData, accountId: String): List<CommandItem> =
        data.commands.filter { it.accountId == accountId }

    // Single-account helpers kept for compatibility; each is one plain
    // loop with no filtered copy of the commands list.
    fun todayCountFor(data: AppData, accountId: String, now: Long): Int {
        val dayStart = startOfDay(now)
        val dayEnd = startOfNextDay(dayStart)
        var count = 0
        for (command in data.commands) {
            if (command.accountId == accountId &&
                command.createdAt >= dayStart && command.createdAt < dayEnd
            ) count++
        }
        return count
    }

    fun totalCountFor(data: AppData, accountId: String): Int {
        var count = 0
        for (command in data.commands) {
            if (command.accountId == accountId) count++
        }
        return count
    }

    fun activeCountFor(data: AppData, accountId: String): Int {
        var count = 0
        for (command in data.commands) {
            if (command.accountId == accountId &&
                command.status != CommandStatus.DONE
            ) count++
        }
        return count
    }

    /** Last activity on an account: newest of command created/updated times. */
    fun lastCommandAt(data: AppData, accountId: String): Long? {
        var last: Long? = null
        for (command in data.commands) {
            if (command.accountId != accountId) continue
            val at = maxOf(command.createdAt, command.updatedAt)
            if (last == null || at > last) last = at
        }
        return last
    }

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
        val counts = accountCounts(data, now)
        // Candidates and their sort keys are worked out once; the old
        // comparator rescanned every command on every comparison.
        val candidates = data.accounts.filter {
            it.isOn && it.state == AccountState.OPEN && !isCreditLow(it, now) &&
                openUrlFor(it) != null
        }.map { it to naturalNameKey(it.name) }
        if (candidates.isEmpty()) return null
        return candidates.minWith(
            compareBy<Pair<Account, String>> { counts[it.first.id]?.active ?: 0 }
                .thenBy { counts[it.first.id]?.today ?: 0 }
                .thenBy { counts[it.first.id]?.lastAt ?: 0L }
                .thenBy { it.second }
        ).first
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
    fun tonightResetAt(now: Long): Long = startOfNextDay(startOfDay(now))

    /** Tomorrow morning 9 o'clock. */
    fun tomorrowMorningResetAt(now: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = tonightResetAt(now)
        cal.set(Calendar.HOUR_OF_DAY, 9)
        return cal.timeInMillis
    }

    // ---------- service summary + credit queue (v1.12) ----------
    // Derived views only: no new stored field, so the backup schema is
    // unchanged and an old backup restores exactly as before.

    /** Service rows shown on the dashboard before the "+N more" line. */
    const val MAX_SERVICE_ROWS = 10

    /** Quick counts in bulk-add; 17 is babar's usual Muse batch. */
    val QUICK_BULK_COUNTS: List<Int> = listOf(5, 10, 17)

    /**
     * Grouping key for a service name: trimmed, single spaces, any letter
     * case, so "Claude", " claude " and "CLAUDE" are one service. A blank
     * service keys to "" and is shown as "no service written".
     */
    fun serviceKey(service: String): String = nameKey(service)

    /** One service's numbers for the dashboard summary card. */
    data class ServiceSummary(
        /** Grouping key; "" means no service written. */
        val key: String,
        /** Display name: the preset's own spelling, else as first written. */
        val name: String,
        val total: Int,
        val on: Int,
        val open: Int,
        val permission: Int,
        val creditLow: Int,
        val todayCommands: Int,
        val activeCommands: Int
    )

    private class ServiceBuilder(val key: String, var name: String) {
        var total = 0
        var on = 0
        var open = 0
        var permission = 0
        var creditLow = 0
        var todayCommands = 0
        var activeCommands = 0
    }

    /**
     * Per-service numbers in one pass over accounts and one over
     * commands. Open/permission count ON accounts only, exactly like the
     * dashboard stat boxes, so the parts always add up to the totals.
     * Commands pointing at a missing account are counted nowhere.
     * Sorted by most accounts first, then name; the no-service group
     * always comes last so real services stay on top.
     */
    fun serviceSummaries(data: AppData, now: Long): List<ServiceSummary> {
        val builders = LinkedHashMap<String, ServiceBuilder>()
        val keyByAccountId = HashMap<String, String>()
        for (account in data.accounts) {
            val key = serviceKey(account.service)
            keyByAccountId[account.id] = key
            val builder = builders.getOrPut(key) {
                ServiceBuilder(
                    key,
                    Services.presetFor(account.service)?.name
                        ?: account.service.trim()
                )
            }
            builder.total++
            if (account.isOn) {
                builder.on++
                when (account.state) {
                    AccountState.OPEN -> builder.open++
                    AccountState.PERMISSION -> builder.permission++
                    AccountState.CLOSED -> {}
                }
            }
            if (isCreditLow(account, now)) builder.creditLow++
        }
        val dayStart = startOfDay(now)
        val dayEnd = startOfNextDay(dayStart)
        for (command in data.commands) {
            val key = keyByAccountId[command.accountId] ?: continue
            val builder = builders[key] ?: continue
            if (command.createdAt >= dayStart && command.createdAt < dayEnd) {
                builder.todayCommands++
            }
            if (command.status != CommandStatus.DONE) builder.activeCommands++
        }
        return builders.values.map { b ->
            ServiceSummary(
                b.key, b.name, b.total, b.on, b.open, b.permission,
                b.creditLow, b.todayCommands, b.activeCommands
            )
        }.sortedWith(
            compareBy<ServiceSummary> { it.key.isEmpty() }
                .thenByDescending { it.total }
                .thenBy { naturalNameKey(it.name) }
        )
    }

    /**
     * Credit-low accounts in the order their credit is expected back:
     * soonest return time first, accounts with no time set last, then
     * name. A mark whose time has passed is already cleared and never
     * appears here.
     */
    fun creditLowQueue(data: AppData, now: Long): List<Account> =
        data.accounts.filter { isCreditLow(it, now) }
            .sortedWith(
                compareBy<Account> { it.creditResetAt <= 0L }
                    .thenBy { it.creditResetAt }
                    .thenBy { naturalNameKey(it.name) }
            )

    /**
     * Bulk-add names that still need creating. A name that already
     * exists (any letter case) is skipped, so a double tap on the
     * preview's save button can never create the same account twice.
     */
    fun bulkNamesToCreate(
        names: List<String>, existingNames: Collection<String>
    ): List<String> {
        val taken = existingNames.map { nameKey(it) }.toMutableSet()
        return names.filter { taken.add(nameKey(it)) }
    }

    // ---------- mutations ----------

    /** Deleting an account also deletes its commands. Returns removed command count. */
    fun removeAccount(data: AppData, accountId: String): Int {
        val before = data.commands.size
        data.commands.removeAll { it.accountId == accountId }
        data.accounts.removeAll { it.id == accountId }
        return before - data.commands.size
    }

    fun addActivity(
        data: AppData, urdu: String, english: String, now: Long,
        project: ProjectKind = ProjectKind.GENERAL,
        kind: ActivityKind = ActivityKind.WORK
    ) {
        data.activity.add(0, ActivityItem(newId(), urdu, english, now, project, kind))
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
        val taken = existingNames.map { nameKey(it) }.toMutableSet()
        val names = mutableListOf<String>()
        var number = 1
        while (names.size < count) {
            val candidate = "$base $number"
            if (taken.add(nameKey(candidate))) names.add(candidate)
            number++
        }
        return names
    }

    // ---------- bulk task distribution ----------

    const val MAX_BULK_TASKS = 20

    /** One task per line; blank lines are dropped, at most [MAX_BULK_TASKS]. */
    fun parseTaskLines(raw: String): List<String> = parseTaskLinesResult(raw).tasks

    /**
     * Parsed tasks plus exactly which written lines were left out: those
     * beyond the count cap ([droppedLines]) and, counted separately,
     * lines longer than [MAX_BULK_TASK_CHARS] ([tooLongLines]). Nothing
     * is silently cut; the app shows every left-out line again.
     */
    data class TaskLinesResult(
        val tasks: List<String>,
        val droppedCount: Int,
        val droppedLines: List<String> = emptyList(),
        val tooLongCount: Int = 0,
        val tooLongLines: List<String> = emptyList()
    )

    /**
     * Like [parseTaskLines] but also counts the lines beyond the cap, so the
     * app can tell babar exactly how many tasks were not taken instead of
     * silently cutting them.
     */
    fun parseTaskLinesResult(raw: String): TaskLinesResult {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val tooLong = lines.filter { it.length > MAX_BULK_TASK_CHARS }
        val usable = lines.filter { it.length <= MAX_BULK_TASK_CHARS }
        return TaskLinesResult(
            tasks = usable.take(MAX_BULK_TASKS),
            droppedCount = (usable.size - MAX_BULK_TASKS).coerceAtLeast(0),
            droppedLines = usable.drop(MAX_BULK_TASKS),
            tooLongCount = tooLong.size,
            tooLongLines = tooLong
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
        // Candidates, sort keys and counts are worked out once for the
        // whole round; only the extra load changes from task to task, so
        // spreading and tie-breaking stay exactly as before.
        val counts = accountCounts(data, now)
        val wantedService = service?.trim()
        val candidates = data.accounts.filter { account ->
            account.isOn && account.state == AccountState.OPEN &&
                !isCreditLow(account, now) && openUrlFor(account) != null &&
                (wantedService.isNullOrBlank() ||
                    account.service.equals(wantedService, ignoreCase = true))
        }.map { it to naturalNameKey(it.name) }
        val extraLoad = mutableMapOf<String, Int>()
        return tasks.map { task ->
            val chosen = candidates.minWithOrNull(
                compareBy<Pair<Account, String>> {
                    (counts[it.first.id]?.active ?: 0) + (extraLoad[it.first.id] ?: 0)
                }
                    .thenBy {
                        (counts[it.first.id]?.today ?: 0) + (extraLoad[it.first.id] ?: 0)
                    }
                    .thenBy { counts[it.first.id]?.lastAt ?: 0L }
                    .thenBy { it.second }
            )?.first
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
     * allowed; opening it then explains). A full link with its path is
     * kept whole, e.g. https://gemini.google.com/u/1/app, query and
     * fragment included. Only https links are accepted,
     * so a pasted "javascript:" or similar can never be opened by the app.
     * Returns null for an invalid link.
     */
    fun normalizeUrl(raw: String): String? {
        // Chief, 2026-12-23: pasting a link often brings empty space with
        // it, so space at both ends is cut automatically. That includes
        // the invisible paste junk a plain trim misses (non-breaking
        // space, zero-width marks, byte-order mark). Junk INSIDE the
        // link still refuses it: "not a link" must never slip through.
        val trimmed = raw.trim { it.isLinkPasteJunk() }
        if (trimmed.isEmpty()) return ""
        if (trimmed.any { it.isLinkPasteJunk() }) return null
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

    /** Space and invisible marks that ride along when a link is pasted. */
    private fun Char.isLinkPasteJunk(): Boolean =
        isWhitespace() || this == '\u00A0' || this == '\u200B' ||
            this == '\u200C' || this == '\u200D' || this == '\u2060' ||
            this == '\uFEFF' || category == CharCategory.SPACE_SEPARATOR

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
    fun accountWarnings(data: AppData, account: Account, now: Long): List<AccountWarning> =
        accountWarnings(account, now, activeCountFor(data, account.id))

    /**
     * Same warnings from a counts map built once for the whole dialog,
     * so changing the account picker never rescans the commands.
     */
    fun accountWarnings(
        account: Account, now: Long, counts: Map<String, AccountCounts>
    ): List<AccountWarning> =
        accountWarnings(account, now, counts[account.id]?.active ?: 0)

    private fun accountWarnings(
        account: Account, now: Long, activeCount: Int
    ): List<AccountWarning> {
        val warnings = mutableListOf<AccountWarning>()
        if (openUrlFor(account) == null) warnings.add(AccountWarning.NO_LINK)
        if (!account.isOn) warnings.add(AccountWarning.OFF)
        when (account.state) {
            AccountState.CLOSED -> warnings.add(AccountWarning.CLOSED)
            AccountState.PERMISSION -> warnings.add(AccountWarning.PERMISSION)
            AccountState.OPEN -> {}
        }
        if (isCreditLow(account, now)) warnings.add(AccountWarning.CREDIT_LOW)
        if (activeCount >= 3) warnings.add(AccountWarning.BUSY)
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
    fun commandMatches(command: CommandItem, account: Account?, query: String): Boolean =
        commandMatchesNormalized(command, account, normalizedQuery(query))

    /**
     * Command search against a query normalised once per render, so each
     * keystroke does not redo the same trimming and lowercasing.
     */
    fun commandMatchesNormalized(
        command: CommandItem, account: Account?, queryKey: String
    ): Boolean {
        if (queryKey.isEmpty()) return true
        return command.text.lowercase().contains(queryKey) ||
            (account?.name?.lowercase()?.contains(queryKey) == true) ||
            (account?.service?.lowercase()?.contains(queryKey) == true)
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
        val takenNames = data.accounts.map { nameKey(it.name) }
        val ownKey = nameKey(account.name)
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


    // ---------- Muse Army Command Center (v1.20) ----------
    // Roles, projects, rail status, Auto-Pick squad, mission and
    // handoff prompts, activity feed. Pure logic, fully unit-tested.
    // Hard lines: no password/cookie/token is ever asked for, saved or
    // put in a prompt; opening a service is a link hand-off and babar
    // logs in himself. A pasted handoff reply is used only to build
    // the prompt text the caller copies; it is never stored here.

    /** Most agents Auto-Pick puts on one mission. */
    const val MAX_SQUAD = 5

    /** One mission text; prompt overhead still fits the command ceiling. */
    const val MAX_MISSION_CHARS = 7000

    /**
     * Pasted handoff reply ceiling. Longer text is refused with the
     * exact count and kept on screen, never silently cut.
     */
    const val MAX_HANDOFF_CHARS = 20000

    /**
     * Safe role parse for backup import; unknown/missing = ISP, and a
     * hand-written "CODER" from an early draft also reads as ISP, so
     * no account is ever dropped over its role word.
     */
    fun roleFromName(raw: String?): AgentRole {
        val key = raw?.trim()?.uppercase()
        if (key == "CODER") return AgentRole.ISP
        return AgentRole.values().firstOrNull { it.name == key }
            ?: AgentRole.ISP
    }

    /** Safe project parse for backup import; unknown/missing = General. */
    fun projectFromName(raw: String?): ProjectKind =
        ProjectKind.values().firstOrNull { it.name == raw?.trim()?.uppercase() }
            ?: ProjectKind.GENERAL

    /** Safe activity-kind parse; unknown/missing = Work. */
    fun activityKindFromName(raw: String?): ActivityKind =
        ActivityKind.values().firstOrNull { it.name == raw?.trim()?.uppercase() }
            ?: ActivityKind.WORK

    /** Role name in the chosen language, one wording everywhere. */
    fun roleLabel(role: AgentRole, urdu: Boolean): String = if (urdu) {
        when (role) {
            AgentRole.COMMANDER -> "کمانڈر"
            AgentRole.ISP -> "آئی ایس پی"
            AgentRole.MUSIC -> "میوزک"
            AgentRole.SCRAPER -> "اسکریپر"
            AgentRole.QA -> "جانچ"
            AgentRole.RESEARCHER -> "محقق"
        }
    } else {
        when (role) {
            AgentRole.COMMANDER -> "Commander"
            AgentRole.ISP -> "ISP"
            AgentRole.MUSIC -> "Music"
            AgentRole.SCRAPER -> "Scraper"
            AgentRole.QA -> "QA"
            AgentRole.RESEARCHER -> "Researcher"
        }
    }

    /** Project name in the chosen language, one wording everywhere. */
    fun projectLabel(project: ProjectKind, urdu: Boolean): String = if (urdu) {
        when (project) {
            ProjectKind.ISP -> "آئی ایس پی"
            ProjectKind.MUSIC -> "میوزک"
            ProjectKind.SCRAPER -> "اسکریپر"
            ProjectKind.GENERAL -> "عام"
        }
    } else {
        when (project) {
            ProjectKind.ISP -> "ISP"
            ProjectKind.MUSIC -> "Music"
            ProjectKind.SCRAPER -> "Scraper"
            ProjectKind.GENERAL -> "General"
        }
    }

    /** Rail colour state: green ready, yellow credit low, red resting. */
    enum class RailStatus { READY, CREDIT_LOW, RESTING }

    /**
     * Green only when ON, open and credit fine. OFF, closed or
     * permission-waiting is red resting even if credit is also low,
     * because that agent cannot take work at all. Credit-low on an
     * otherwise open agent is yellow.
     */
    fun railStatus(account: Account, now: Long): RailStatus = when {
        !account.isOn || account.state != AccountState.OPEN ->
            RailStatus.RESTING
        isCreditLow(account, now) -> RailStatus.CREDIT_LOW
        else -> RailStatus.READY
    }

    /** Round rail initial: first letter/digit of the name, else "?". */
    fun initialFor(name: String): String {
        val first = name.trim().firstOrNull { it.isLetterOrDigit() }
            ?: return "?"
        return first.uppercaseChar().toString()
    }

    /** Why Auto-Pick chose an agent; the screen words it in Urdu/English. */
    enum class SquadReason { READY, CREDIT_OK, PROJECT_MATCH, ROLE_FIT, LIGHT_LOAD }

    data class SquadPick(val account: Account, val reasons: List<SquadReason>)

    /**
     * Role order for a project: the project's own specialist first,
     * then Commander and QA, then the rest. General work wants the
     * Commander first. Roles and projects stay separate lists; this
     * is only where they are joined for Auto-Pick.
     */
    fun squadRoleOrder(project: ProjectKind): List<AgentRole> = when (project) {
        ProjectKind.ISP -> listOf(
            AgentRole.ISP, AgentRole.COMMANDER, AgentRole.QA,
            AgentRole.RESEARCHER, AgentRole.MUSIC, AgentRole.SCRAPER
        )
        ProjectKind.MUSIC -> listOf(
            AgentRole.MUSIC, AgentRole.COMMANDER, AgentRole.QA,
            AgentRole.RESEARCHER, AgentRole.ISP, AgentRole.SCRAPER
        )
        ProjectKind.SCRAPER -> listOf(
            AgentRole.SCRAPER, AgentRole.COMMANDER, AgentRole.QA,
            AgentRole.RESEARCHER, AgentRole.ISP, AgentRole.MUSIC
        )
        ProjectKind.GENERAL -> listOf(
            AgentRole.COMMANDER, AgentRole.ISP, AgentRole.MUSIC,
            AgentRole.SCRAPER, AgentRole.QA, AgentRole.RESEARCHER
        )
    }

    /**
     * Best squad for one mission, from babar's own manual state only.
     * Only ready agents count: ON, open, credit not low, link written.
     * Role variety first (one of each wanted role), then the best
     * remaining agents fill up to [MAX_SQUAD]. Inside a role the order
     * is project match, least active work, least work today, longest
     * idle, then name. Counts come from one pass over the commands.
     * Empty when nobody is ready; the screen says so plainly and
     * manual picking still works with its warnings.
     */
    fun autoPickSquad(
        data: AppData, project: ProjectKind, now: Long,
        maxAgents: Int = MAX_SQUAD
    ): List<SquadPick> {
        val limit = maxAgents.coerceIn(0, MAX_SQUAD)
        if (limit == 0) return emptyList()
        val counts = accountCounts(data, now)
        val roleOrder = squadRoleOrder(project)
        fun projectRank(account: Account): Int = when {
            account.project == project -> 0
            account.project == ProjectKind.GENERAL -> 1
            else -> 2
        }
        val bestFirst = compareBy<Account> { projectRank(it) }
            .thenBy { counts[it.id]?.active ?: 0 }
            .thenBy { counts[it.id]?.today ?: 0 }
            .thenBy { counts[it.id]?.lastAt ?: 0L }
            .thenBy { naturalNameKey(it.name) }
        val ready = data.accounts.filter {
            railStatus(it, now) == RailStatus.READY && openUrlFor(it) != null
        }.sortedWith(bestFirst)
        if (ready.isEmpty()) return emptyList()
        val chosen = mutableListOf<Account>()
        // One of each wanted role first, so the squad can plan, build
        // and check instead of five of the same kind.
        for (role in roleOrder) {
            if (chosen.size >= limit) break
            ready.firstOrNull { it.role == role && it !in chosen }
                ?.let { chosen.add(it) }
        }
        // Then fill with the best remaining, in role order.
        val fillOrder = ready.sortedWith(
            compareBy<Account> { roleOrder.indexOf(it.role) }.then(bestFirst)
        )
        for (account in fillOrder) {
            if (chosen.size >= limit) break
            if (account !in chosen) chosen.add(account)
        }
        return chosen
            .sortedWith(
                compareBy<Account> { roleOrder.indexOf(it.role) }
                    .thenBy { naturalNameKey(it.name) }
            )
            .map { account ->
                val reasons = mutableListOf(
                    SquadReason.READY, SquadReason.CREDIT_OK
                )
                if (account.project == project &&
                    project != ProjectKind.GENERAL
                ) {
                    reasons.add(SquadReason.PROJECT_MATCH)
                }
                if (roleOrder.indexOf(account.role) < 3) {
                    reasons.add(SquadReason.ROLE_FIT)
                }
                if ((counts[account.id]?.active ?: 0) == 0) {
                    reasons.add(SquadReason.LIGHT_LOAD)
                }
                SquadPick(account, reasons)
            }
    }


    /**
     * Role a written task line points at, from plain words in English
     * or Urdu, or null when the line names no kind of work. Used only
     * to prefer a matching squad member; load still spreads, and a
     * line with no match goes to the least busy agent as before.
     */
    fun roleForTask(task: String): AgentRole? {
        val text = task.lowercase()
        fun has(vararg words: String) = words.any { text.contains(it) }
        return when {
            has("isp", "bill", "package", "fiber", "customer", "dues",
                "آئی ایس پی", "بل", "پیکیج", "فائبر", "گاہک") -> AgentRole.ISP
            has("music", "song", "download", "naat", "qawwali", "player",
                "میوزک", "گانا", "نعت", "قوالی", "ڈاؤن لوڈ") -> AgentRole.MUSIC
            has("scrap", "collect", "list of", "directory", "data entry",
                "اسکریپ", "ڈیٹا جمع", "فہرست") -> AgentRole.SCRAPER
            has("test", "check", "bug", "verify", "qa ",
                "جانچ", "ٹیسٹ", "غلطی") -> AgentRole.QA
            has("research", "search", "find out", "compare",
                "تحقیق", "تلاش", "موازنہ") -> AgentRole.RESEARCHER
            has("plan", "report", "coordinate", "summary",
                "منصوبہ", "رپورٹ", "خلاصہ") -> AgentRole.COMMANDER
            else -> null
        }
    }

    /**
     * Shares written task lines among a chosen squad (manual picks or
     * the Auto-Pick squad): a line that names a kind of work prefers
     * that role in the squad, otherwise the least busy agent takes
     * it, counting lines already handed out in this round so the
     * load spreads. Pure: does not mutate [data]. An empty squad
     * leaves every task unassigned (null), never dropped.
     */
    fun distributeToSquad(
        data: AppData, tasks: List<String>, squad: List<Account>,
        now: Long
    ): List<Pair<String, Account?>> {
        if (squad.isEmpty()) return tasks.map { it to null }
        val counts = accountCounts(data, now)
        val extraLoad = mutableMapOf<String, Int>()
        fun load(account: Account): Int =
            (counts[account.id]?.active ?: 0) + (extraLoad[account.id] ?: 0)
        val leastBusy = compareBy<Account> { load(it) }
            .thenBy { counts[it.id]?.today ?: 0 }
            .thenBy { counts[it.id]?.lastAt ?: 0L }
            .thenBy { naturalNameKey(it.name) }
        return tasks.map { task ->
            val wanted = roleForTask(task)
            val matching = if (wanted == null) emptyList()
                else squad.filter { it.role == wanted }
            val chosen = (matching.ifEmpty { squad }).minWith(leastBusy)
            extraLoad[chosen.id] = (extraLoad[chosen.id] ?: 0) + 1
            task to chosen
        }
    }

    /** What each role is told to do on a mission, in both languages. */
    fun roleInstruction(role: AgentRole, urdu: Boolean): String = if (urdu) {
        when (role) {
            AgentRole.COMMANDER ->
                "آپ کمانڈر ہیں: کام کو حصوں میں بانٹیں، ترتیب طے کریں، ہر حصے کی ذمہ داری صاف لکھیں اور آخر میں ساری رپورٹ اکٹھی کر کے دیں۔"
            AgentRole.ISP ->
                "آپ آئی ایس پی والے ہیں: پہلے متعلقہ کوڈ اور موجودہ حالت دیکھیں، گاہک کا اصل ڈیٹا کبھی استعمال نہ کریں، مکمل کام کر کے ٹیسٹ چلائیں اور نتیجہ ثبوت کے ساتھ لکھیں۔"
            AgentRole.MUSIC ->
                "آپ میوزک والے ہیں: ڈاؤن لوڈ، اپڈیٹ اور لائبریری کا چلتا ہوا طریقہ نہ توڑیں، گانے، نعت اور قوالی کبھی آپس میں نہ ملائیں، مکمل کام کر کے ٹیسٹ چلائیں اور نتیجہ ثبوت کے ساتھ لکھیں۔"
            AgentRole.QA ->
                "آپ جانچ والے ہیں: کام کو خود آزما کر دیکھیں، غلطیاں اور کمزوریاں ثبوت کے ساتھ لکھیں، اور ہر غلطی کے ساتھ اس کا حل بھی بتائیں۔"
            AgentRole.SCRAPER ->
                "آپ ڈیٹا جمع کرنے والے ہیں: صرف عام اور سرکاری معلومات جمع کریں، ہر ریکارڈ کی قسم الگ رکھیں، گنتی پوری اور درست لکھیں، ذاتی معلومات شامل نہ کریں۔"
            AgentRole.RESEARCHER ->
                "آپ محقق ہیں: پہلے اصل ذرائع سے معلومات کی تصدیق کریں، جو بات ثابت نہ ہو اسے صاف لکھیں، اور آخر میں مختصر نتیجہ اور اگلا قدم بتائیں۔"
        }
    } else {
        when (role) {
            AgentRole.COMMANDER ->
                "You are the Commander: split the work into parts, set the order, name who owns each part, and give one combined report at the end."
            AgentRole.ISP ->
                "You are the ISP agent: read the related code and current state first, never use real customer data, do the complete work, run the tests, and report with exact proof."
            AgentRole.MUSIC ->
                "You are the Music agent: never break the working download, update or library path, never mix songs, naat and qawwali, do the complete work, run the tests, and report with exact proof."
            AgentRole.QA ->
                "You are QA: try the work yourself, list every fault and weakness with proof, and give the fix plan beside each finding."
            AgentRole.SCRAPER ->
                "You are the Scraper: collect only public and official information, keep every record in its own category, report exact counts, and never include personal information."
            AgentRole.RESEARCHER ->
                "You are the Researcher: verify from original sources first, mark anything unproven plainly, and end with a short conclusion and the next step."
        }
    }

    /**
     * Ready-to-paste prompt for one agent on one mission. Empty when
     * the mission is blank. The prompt never asks for a password,
     * cookie or token; login stays with babar himself.
     */
    fun missionPrompt(
        account: Account, mission: String, project: ProjectKind,
        urdu: Boolean
    ): String {
        val task = mission.trim()
        if (task.isEmpty()) return ""
        return if (urdu) {
            buildString {
                append("چیف کا مشن — منصوبہ: ")
                append(projectLabel(project, true))
                append("\nآپ کا نام: ").append(account.name)
                append("  ·  کام: ").append(roleLabel(account.role, true))
                if (account.service.isNotBlank()) {
                    append("  ·  سروس: ").append(account.service)
                }
                append("\n\n").append(roleInstruction(account.role, true))
                append("\n\nاصل کام:\n").append(task)
                append("\n\nقاعدے: کوئی چیز حذف نہ کریں، موجودہ سہولت نہ توڑیں، ")
                append("رپورٹ میں درست گنتی اور ثبوت لکھیں، اندازہ نہ لگائیں۔ ")
                append("پاس ورڈ، کوکی یا ٹوکن نہ مانگیں اور نہ استعمال کریں؛ ")
                append("لاگ اِن چیف خود کریں گے۔")
                append("\nآخر میں مختصر حوالگی خلاصہ دیں: کیا مکمل ہوا، ")
                append("کون سی فائل یا PR، ٹیسٹ کا نتیجہ، اگلا قدم، اور کوئی رکاوٹ ہو تو وہ۔")
            }
        } else {
            buildString {
                append("Chief's mission — project: ")
                append(projectLabel(project, false))
                append("\nYour name: ").append(account.name)
                append("  ·  Role: ").append(roleLabel(account.role, false))
                if (account.service.isNotBlank()) {
                    append("  ·  Service: ").append(account.service)
                }
                append("\n\n").append(roleInstruction(account.role, false))
                append("\n\nThe task:\n").append(task)
                append("\n\nRules: delete nothing, break no existing feature, ")
                append("report exact counts with proof, never guess. ")
                append("Do not ask for or use any password, cookie or token; ")
                append("Chief logs in himself.")
                append("\nEnd with a short handoff summary: what is done, ")
                append("which files or PR, test result, next step, and any blocker.")
            }
        }
    }

    /**
     * Ready-to-paste handoff prompt: one agent's reply, passed to the
     * next agent with the project and both names/roles. The reply is
     * copied verbatim between clear markers. Empty when the reply is
     * blank. The caller copies this text; nothing here is stored.
     */
    fun handoffPrompt(
        from: Account, to: Account, project: ProjectKind,
        reply: String, urdu: Boolean
    ): String {
        val pasted = reply.trim()
        if (pasted.isEmpty()) return ""
        return if (urdu) {
            buildString {
                append("چیف کی حوالگی — منصوبہ: ")
                append(projectLabel(project, true))
                append("\nبھیجنے والا: ").append(from.name)
                append(" (").append(roleLabel(from.role, true)).append(")")
                append("\nلینے والا: ").append(to.name)
                append(" (").append(roleLabel(to.role, true)).append(")")
                append("\n\n").append(roleInstruction(to.role, true))
                append("\n\nپچھلے ایجنٹ کا جواب، جیسا آیا ویسا:\n")
                append("----- جواب شروع -----\n").append(pasted)
                append("\n----- جواب ختم -----")
                append("\n\nاس جواب کو بنیاد بنا کر کام آگے بڑھائیں۔ ")
                append("جو بات ثابت نہ ہو اسے پہلے جانچیں، کوئی چیز حذف نہ کریں، ")
                append("موجودہ سہولت نہ توڑیں، اور رپورٹ میں درست گنتی اور ثبوت لکھیں۔ ")
                append("پاس ورڈ، کوکی یا ٹوکن نہ مانگیں اور نہ استعمال کریں؛ ")
                append("لاگ اِن چیف خود کریں گے۔")
                append("\nآخر میں مختصر حوالگی خلاصہ دیں: کیا مکمل ہوا، ")
                append("کون سی فائل یا PR، ٹیسٹ کا نتیجہ، اگلا قدم، اور کوئی رکاوٹ ہو تو وہ۔")
            }
        } else {
            buildString {
                append("Chief's handoff — project: ")
                append(projectLabel(project, false))
                append("\nFrom: ").append(from.name)
                append(" (").append(roleLabel(from.role, false)).append(")")
                append("\nTo: ").append(to.name)
                append(" (").append(roleLabel(to.role, false)).append(")")
                append("\n\n").append(roleInstruction(to.role, false))
                append("\n\nThe previous agent's reply, exactly as received:\n")
                append("----- reply start -----\n").append(pasted)
                append("\n----- reply end -----")
                append("\n\nContinue the work from this reply. ")
                append("Check anything unproven first, delete nothing, ")
                append("break no existing feature, and report exact counts with proof. ")
                append("Do not ask for or use any password, cookie or token; ")
                append("Chief logs in himself.")
                append("\nEnd with a short handoff summary: what is done, ")
                append("which files or PR, test result, next step, and any blocker.")
            }
        }
    }

    /**
     * Activity feed in time order, newest first. [project] null means
     * all projects; old lines without a project are General, so they
     * show under All and General and nowhere else. One filter pass
     * plus one stable sort of the kept lines; stored order untouched.
     */
    fun activityFeed(
        data: AppData, project: ProjectKind?
    ): List<ActivityItem> =
        data.activity
            .filter { project == null || it.project == project }
            .sortedByDescending { it.at }

    // ---------- workspace (v1.30) ----------

    /**
     * Settings "Check for Updates" fallback: the latest GitHub release
     * page in the browser. Since v1.31 the same button first checks,
     * downloads and installs inside the app; this page stays as the
     * secondary way if anything fails.
     */
    const val UPDATE_URL =
        "https://github.com/OfferPk/ai-accounts-control/releases/latest"

    /**
     * Stable WebView profile name for one account, from its id only —
     * never the display name, so renaming an account keeps its login.
     * The id is sanitised to letters/digits/underscore and a hash of
     * the full id is appended, so two ids that sanitise to the same
     * text ("a-b" and "a_b") still get different profiles and their
     * logins can never mix. The app never reads what is inside a
     * profile (cookies/session stay with the WebView system).
     */
    fun profileNameFor(accountId: String): String {
        val clean = accountId.map { ch ->
            if (ch.isLetterOrDigit() || ch == '_') ch else '_'
        }.joinToString("").take(40)
        // FNV-1a 64-bit over the full id: stable across runs and
        // versions, so the same account always finds its own profile.
        var hash = -3750763034362895579L // FNV offset basis
        for (ch in accountId) {
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L // FNV prime
        }
        val suffix = java.lang.Long.toUnsignedString(hash, 16)
            .padStart(16, '0')
        val base = clean.ifEmpty { "account" }
        return "acct_" + base + "_" + suffix
    }

    /**
     * Which account the Workspace opens first: the agent picked on
     * the rail, else the last workspace account, else the first
     * account. Null only when there are no accounts at all.
     */
    fun workspaceStartAccount(
        data: AppData, selectedId: String?, lastWorkspaceId: String?
    ): Account? =
        selectedId?.let { data.accountById(it) }
            ?: lastWorkspaceId?.let { data.accountById(it) }
            ?: data.accounts.firstOrNull()

    /**
     * The page to reopen for an account (v1.33): its own last page
     * on the service itself, so switching Muse 1 -> Muse 2 -> back
     * returns to the same chat instead of the service home. Only an
     * https page on the service host (or its subdomain) is restored;
     * a login/auth page on another host is never restored, and a
     * missing or foreign saved page falls back to the service link.
     * The saved page lives only on the phone, never in backup.
     */
    fun workspaceLastPage(savedUrl: String?, serviceUrl: String): String {
        val saved = savedUrl?.trim().orEmpty()
        if (!saved.startsWith("https://")) return serviceUrl
        val savedHost = hostOf(saved) ?: return serviceUrl
        val serviceHost = hostOf(serviceUrl) ?: return serviceUrl
        val bareService = serviceHost.removePrefix("www.")
        val bareSaved = savedHost.removePrefix("www.")
        return if (bareSaved == bareService ||
            bareSaved.endsWith("." + bareService)
        ) {
            saved
        } else {
            serviceUrl
        }
    }

    /** True when a finished page is worth remembering for reopen. */
    fun isRememberablePage(pageUrl: String?, serviceUrl: String): Boolean {
        val page = pageUrl?.trim().orEmpty()
        return page.startsWith("https://") &&
            workspaceLastPage(page, serviceUrl) == page
    }

    /**
     * The freshest PENDING command for an account — the prompt the
     * workspace "copy pending" button copies. Newest created wins;
     * ties go to the most recently updated. Null when none is pending
     * (the button then says so honestly instead of copying old work).
     */
    fun pendingPromptFor(data: AppData, accountId: String): CommandItem? =
        data.commands
            .filter {
                it.accountId == accountId &&
                    it.status == CommandStatus.PENDING
            }
            .maxWithOrNull(
                compareBy<CommandItem> { it.createdAt }
                    .thenBy { it.updatedAt }
            )

    /**
     * File name for a workspace download, guessed the way a browser
     * does: Content-Disposition name first, then the last part of the
     * link, then "download", with an extension from the mime type
     * when the name has none. Path pieces and control characters are
     * stripped so a hostile name cannot escape the Downloads folder.
     * Null for blob:/data:/other non-web links: those cannot be
     * handed to DownloadManager, and the caller must say so honestly
     * instead of pretending a download started.
     */
    fun downloadFileName(
        url: String, contentDisposition: String?, mimeType: String?
    ): String? {
        val lower = url.trim().lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return null
        }
        var name = dispositionFileName(contentDisposition)
        if (name.isNullOrBlank()) {
            val path = url.substringBefore('?').substringBefore('#')
            name = path.substringAfterLast('/').takeIf { it.isNotBlank() }
                ?.let { percentDecode(it) }
        }
        var clean = (name ?: "download")
            .substringAfterLast('/').substringAfterLast('\\')
            .filter { it.code >= 32 && it != '"' }
            .trim().trimStart('.').trim()
        if (clean.isEmpty()) clean = "download"
        if (!clean.contains('.')) {
            extensionForMime(mimeType)?.let { clean += "." + it }
        }
        // Keep the name a sane length for the Downloads folder.
        if (clean.length > 120) {
            val dot = clean.lastIndexOf('.')
            clean = if (dot > 0 && clean.length - dot <= 10) {
                clean.take(120 - (clean.length - dot)) + clean.substring(dot)
            } else {
                clean.take(120)
            }
        }
        return clean
    }

    /** filename / filename* value from a Content-Disposition header. */
    private fun dispositionFileName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        // RFC 5987 form first: filename*=UTF-8''name%20here.pdf
        val star = Regex(
            "filename\\*\\s*=\\s*[^']*'[^']*'([^;]+)",
            RegexOption.IGNORE_CASE
        ).find(header)?.groupValues?.get(1)?.trim()
        if (!star.isNullOrBlank()) return percentDecode(star.trim('"'))
        val plain = Regex(
            "filename\\s*=\\s*\"([^\"]*)\"|filename\\s*=\\s*([^;]+)",
            RegexOption.IGNORE_CASE
        ).find(header)
        val value = plain?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
            ?: plain?.groupValues?.get(2)?.trim()
        return value?.takeIf { it.isNotBlank() }
    }

    /** Percent-decodes a file name; broken escapes stay as written. */
    private fun percentDecode(value: String): String {
        if (!value.contains('%')) return value
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    bytes.write(hex)
                    i += 3
                    continue
                }
            }
            bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    private fun extensionForMime(mimeType: String?): String? =
        when (mimeType?.substringBefore(';')?.trim()?.lowercase()) {
            "application/pdf" -> "pdf"
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "text/plain" -> "txt"
            "text/csv" -> "csv"
            "text/markdown" -> "md"
            "application/json" -> "json"
            "application/zip" -> "zip"
            "audio/mpeg" -> "mp3"
            "video/mp4" -> "mp4"
            "application/msword" -> "doc"
            "application/vnd.openxmlformats-officedocument" +
                ".wordprocessingml.document" -> "docx"
            "application/vnd.ms-excel" -> "xls"
            "application/vnd.openxmlformats-officedocument" +
                ".spreadsheetml.sheet" -> "xlsx"
            else -> null
        }

    // ---------- per-account proxy (v1.32) ----------
    // AndroidX ProxyController is process-wide: every WebView in the
    // app shares one proxy. The Workspace keeps exactly one active
    // WebView, applies the open account's proxy (or clears it) and
    // loads the page only after the applied callback. Fail-closed:
    // when a proxy is set but cannot be applied, the page must never
    // load directly behind babar's back — he chooses what happens.
    // ProxyConfig has no username/password field, so an
    // authenticated proxy cannot be used in this version and no
    // proxy password is ever asked for or stored.

    /** One checked proxy setting; [ProxyType.NONE] means direct. */
    data class ProxySetting(
        val type: ProxyType,
        val host: String,
        val port: Int
    ) {
        val isProxy: Boolean get() = type != ProxyType.NONE
    }

    /** Why a written proxy was refused, told plainly in the form. */
    enum class ProxyProblem { HOST_EMPTY, HOST_INVALID, PORT_INVALID }

    data class ProxyCheck(
        val setting: ProxySetting?,
        val problem: ProxyProblem?
    )

    fun proxyTypeFromName(raw: String?): ProxyType =
        try {
            ProxyType.valueOf((raw ?: "").trim().uppercase())
        } catch (e: Exception) {
            ProxyType.NONE
        }

    /**
     * Checks a proxy exactly as written in the form or a backup.
     * No proxy is always fine. A proxy needs a real host (hostname,
     * IPv4 or IPv6) and a port in 1..65535. A scheme, a path or a
     * user:password@ part is refused, so a password can never ride
     * into storage inside the host text.
     */
    fun validateProxy(
        type: ProxyType, hostRaw: String, portRaw: String
    ): ProxyCheck {
        if (type == ProxyType.NONE) {
            return ProxyCheck(ProxySetting(ProxyType.NONE, "", 0), null)
        }
        val hostText = hostRaw.trim { it.isLinkPasteJunk() }
        if (hostText.isEmpty()) {
            return ProxyCheck(null, ProxyProblem.HOST_EMPTY)
        }
        val host = normalizeProxyHost(hostText)
            ?: return ProxyCheck(null, ProxyProblem.HOST_INVALID)
        val portText = portRaw.trim { it.isLinkPasteJunk() }
        if (portText.isEmpty() || portText.length > 5 ||
            !portText.all { it.isDigit() }
        ) {
            return ProxyCheck(null, ProxyProblem.PORT_INVALID)
        }
        val port = portText.toIntOrNull()
        if (port == null || port !in 1..65535) {
            return ProxyCheck(null, ProxyProblem.PORT_INVALID)
        }
        return ProxyCheck(ProxySetting(type, host, port), null)
    }

    /**
     * A clean proxy host, or null. Hostnames are lowercased, one
     * trailing dot is cut, IPv6 brackets are removed (the rule adds
     * them back). Underscores, spaces and empty labels are refused.
     */
    fun normalizeProxyHost(raw: String): String? {
        var host = raw.trim { it.isLinkPasteJunk() }.lowercase()
        if (host.isEmpty() || host.length > 253) return null
        if (host.any { it.isLinkPasteJunk() }) return null
        if (host.contains("://") || host.contains("/") ||
            host.contains("@") || host.contains("?") ||
            host.contains("#")
        ) {
            return null
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length - 1)
        }
        if (host.contains(":")) {
            return if (isValidIpv6(host)) host else null
        }
        host = host.removeSuffix(".")
        if (host.isEmpty() || host.length > 253) return null
        val labels = host.split(".")
        if (labels.any { it.isEmpty() || it.length > 63 }) return null
        if (labels.any { label ->
                label.startsWith("-") || label.endsWith("-") ||
                    !label.all { it.isLetterOrDigit() || it == '-' }
            }
        ) {
            return null
        }
        // Four number labels must be a real IPv4 address, so
        // 999.1.1.1 is refused instead of being treated as a name.
        if (labels.size == 4 && labels.all { l -> l.all { it.isDigit() } }) {
            val ok = labels.all { label ->
                val value = label.toIntOrNull()
                value != null && value in 0..255 &&
                    !(label.length > 1 && label.startsWith("0"))
            }
            return if (ok) host else null
        }
        return host
    }

    private fun isValidIpv6(host: String): Boolean {
        if (host.count { it == ':' } < 2) return false
        if (host.contains(":::")) return false
        val halves = host.split("::")
        if (halves.size > 2) return false
        fun groups(part: String): List<String> =
            if (part.isEmpty()) emptyList() else part.split(":")
        val all = groups(halves[0]) +
            (if (halves.size == 2) groups(halves[1]) else emptyList())
        if (halves.size == 1 && all.size != 8) return false
        if (halves.size == 2 && all.size > 7) return false
        return all.all { group ->
            group.length in 1..4 &&
                group.all { ch ->
                    ch.isDigit() || ch in 'a'..'f'
                }
        }
    }

    /** The account's checked proxy, or null for direct/invalid. */
    fun proxySettingOf(account: Account): ProxySetting? {
        if (account.proxyType == ProxyType.NONE) return null
        val check = validateProxy(
            account.proxyType, account.proxyHost,
            account.proxyPort.toString()
        )
        return check.setting?.takeIf { it.isProxy }
    }

    /** True when a proxy is written but no longer passes checks. */
    fun proxySettingInvalid(account: Account): Boolean =
        account.proxyType != ProxyType.NONE &&
            proxySettingOf(account) == null

    /** The exact rule handed to ProxyConfig, e.g. socks://1.2.3.4:1080. */
    fun proxyRule(setting: ProxySetting): String {
        val scheme = when (setting.type) {
            ProxyType.HTTP -> "http"
            ProxyType.SOCKS -> "socks"
            ProxyType.NONE -> return ""
        }
        val host = if (setting.host.contains(":")) {
            "[" + setting.host + "]"
        } else {
            setting.host
        }
        return scheme + "://" + host + ":" + setting.port
    }

    /** Short display for cards and the banner, e.g. HTTP 1.2.3.4:8080. */
    fun proxyDisplay(setting: ProxySetting): String {
        val host = if (setting.host.contains(":")) {
            "[" + setting.host + "]"
        } else {
            setting.host
        }
        return setting.type.name + " " + host + ":" + setting.port
    }

    /**
     * What opening an account may do about its proxy. This is the
     * fail-closed rule in one tested place: a written proxy that is
     * invalid or unsupported BLOCKS the load; it never quietly
     * becomes a direct load. Only babar's explicit choice on the
     * warning screen may open that one page without the proxy.
     */
    enum class ProxyDecision {
        LOAD_DIRECT, APPLY_THEN_LOAD, BLOCK_INVALID, BLOCK_UNSUPPORTED
    }

    fun proxyDecision(
        account: Account, proxyOverrideSupported: Boolean
    ): ProxyDecision = when {
        account.proxyType == ProxyType.NONE ->
            ProxyDecision.LOAD_DIRECT
        proxySettingInvalid(account) -> ProxyDecision.BLOCK_INVALID
        !proxyOverrideSupported -> ProxyDecision.BLOCK_UNSUPPORTED
        else -> ProxyDecision.APPLY_THEN_LOAD
    }

    /** Outcome of one socket proxy test. [millis] is round-trip. */
    data class ProxyTestResult(
        val ok: Boolean,
        val millis: Long,
        val authRequired: Boolean,
        val unreachable: Boolean
    )

    /**
     * Tests a proxy with our own socket: TCP connect, then for
     * HTTP an OPTIONS request whose answer must be an HTTP status
     * line (407 means it wants a password, which this version
     * cannot give — said plainly, never faked as working), and for
     * SOCKS a SOCKS5 greeting whose answer must accept no-auth.
     * No account page, cookie or password is involved. Blocking:
     * call from a worker thread. Pure JVM, unit-tested against a
     * local server socket.
     */
    fun testProxySocket(
        setting: ProxySetting, timeoutMs: Int = 5000
    ): ProxyTestResult {
        if (!setting.isProxy) {
            return ProxyTestResult(false, -1L, false, true)
        }
        val started = System.nanoTime()
        var socket: java.net.Socket? = null
        return try {
            val address = java.net.InetSocketAddress(
                setting.host, setting.port
            )
            if (address.isUnresolved) {
                return ProxyTestResult(false, -1L, false, true)
            }
            socket = java.net.Socket()
            socket.connect(address, timeoutMs)
            socket.soTimeout = timeoutMs
            val out = socket.getOutputStream()
            val input = socket.getInputStream()
            val ok: Boolean
            var auth = false
            if (setting.type == ProxyType.SOCKS) {
                // SOCKS5 greeting: version 5, one method, no-auth.
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                val version = input.read()
                val method = input.read()
                auth = version == 0x05 && method != 0x00 && method != -1
                ok = version == 0x05 && method == 0x00
            } else {
                out.write(
                    ("OPTIONS * HTTP/1.0\r\n" +
                        "Host: " + setting.host + "\r\n\r\n")
                        .toByteArray(Charsets.US_ASCII)
                )
                out.flush()
                val line = readSocketLine(input)
                auth = line != null &&
                    line.startsWith("HTTP/") &&
                    line.split(" ").getOrNull(1) == "407"
                ok = line != null && line.startsWith("HTTP/") && !auth
            }
            val millis =
                (System.nanoTime() - started) / 1_000_000L
            ProxyTestResult(ok, millis, auth, false)
        } catch (e: Exception) {
            ProxyTestResult(false, -1L, false, true)
        } finally {
            try {
                socket?.close()
            } catch (e: Exception) {
                // Closing a test socket must never crash the test.
            }
        }
    }

    private fun readSocketLine(input: java.io.InputStream): String? {
        val bytes = StringBuilder()
        var count = 0
        while (count < 512) {
            val b = input.read()
            if (b == -1) break
            if (b == '\n'.code) break
            if (b != '\r'.code) bytes.append(b.toChar())
            count++
        }
        return if (bytes.isEmpty()) null else bytes.toString()
    }

    // ---------- in-app update (v1.31) ----------
    // The update comes only from this app's own GitHub repository.
    // Everything here is pure and unit-tested: release parsing, the
    // version compare, the download/install checks and the
    // single-flight state machine. MainActivity only does the
    // network, file and installer work around it. A file that fails
    // any check is never handed to the installer.

    /** The one and only place the app asks for a newer version. */
    const val UPDATE_API_URL =
        "https://api.github.com/repos/OfferPk/ai-accounts-control/releases/latest"

    /** Package the downloaded APK must carry, or it is refused. */
    const val UPDATE_PACKAGE = "pk.offer.aiaccounts"

    /** A release asset bigger than this is refused before download. */
    const val MAX_UPDATE_APK_BYTES = 100L * 1024L * 1024L

    /** One verified-shape release from the GitHub API. */
    data class UpdateRelease(
        val tag: String,
        val versionName: String,
        val assetName: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val sha256: String
    )

    /** Why an update step stopped, told to babar in his language. */
    enum class UpdateFailure {
        NO_INTERNET, BAD_RELEASE, SIZE_MISMATCH, HASH_MISMATCH,
        WRONG_PACKAGE, VERSION_NOT_NEWER, SIGNING_MISMATCH, GENERIC
    }

    /**
     * Single-flight update state. While CHECKING, DOWNLOADING,
     * VERIFYING or INSTALLING, taps that would start a second check,
     * download or installer change nothing — one installer at a
     * time, and never a second automatic installer after Installing
     * (the Music Downloader lesson). Retry after a stopped install
     * uses the same already-downloaded file.
     */
    enum class UpdateState {
        IDLE, CHECKING, UPDATE_AVAILABLE, UP_TO_DATE, DOWNLOADING,
        VERIFYING, READY_TO_INSTALL, NEED_PERMISSION, INSTALLING,
        INSTALL_NOT_DONE, FAILED
    }

    enum class UpdateEvent {
        CHECK_TAPPED, CHECK_FOUND_NEW, CHECK_UP_TO_DATE, CHECK_FAILED,
        DOWNLOAD_TAPPED, DOWNLOAD_DONE, DOWNLOAD_CANCELLED,
        DOWNLOAD_FAILED, VERIFY_OK, VERIFY_FAILED, INSTALL_TAPPED,
        PERMISSION_MISSING, PERMISSION_GRANTED, RETURNED_NOT_INSTALLED,
        RESET
    }

    /** Next state for [event]; an event that does not fit stays put. */
    fun nextUpdateState(state: UpdateState, event: UpdateEvent): UpdateState =
        when (state) {
            UpdateState.IDLE -> when (event) {
                UpdateEvent.CHECK_TAPPED -> UpdateState.CHECKING
                else -> state
            }
            UpdateState.CHECKING -> when (event) {
                UpdateEvent.CHECK_FOUND_NEW -> UpdateState.UPDATE_AVAILABLE
                UpdateEvent.CHECK_UP_TO_DATE -> UpdateState.UP_TO_DATE
                UpdateEvent.CHECK_FAILED -> UpdateState.FAILED
                else -> state
            }
            UpdateState.UPDATE_AVAILABLE -> when (event) {
                UpdateEvent.DOWNLOAD_TAPPED -> UpdateState.DOWNLOADING
                UpdateEvent.CHECK_TAPPED -> UpdateState.CHECKING
                UpdateEvent.RESET -> UpdateState.IDLE
                else -> state
            }
            UpdateState.UP_TO_DATE -> when (event) {
                UpdateEvent.CHECK_TAPPED -> UpdateState.CHECKING
                UpdateEvent.RESET -> UpdateState.IDLE
                else -> state
            }
            UpdateState.DOWNLOADING -> when (event) {
                UpdateEvent.DOWNLOAD_DONE -> UpdateState.VERIFYING
                // Cancel keeps the known release, so babar can start
                // the download again without checking again.
                UpdateEvent.DOWNLOAD_CANCELLED -> UpdateState.UPDATE_AVAILABLE
                UpdateEvent.DOWNLOAD_FAILED -> UpdateState.FAILED
                else -> state
            }
            UpdateState.VERIFYING -> when (event) {
                UpdateEvent.VERIFY_OK -> UpdateState.READY_TO_INSTALL
                UpdateEvent.VERIFY_FAILED -> UpdateState.FAILED
                else -> state
            }
            UpdateState.READY_TO_INSTALL -> when (event) {
                UpdateEvent.INSTALL_TAPPED -> UpdateState.INSTALLING
                UpdateEvent.PERMISSION_MISSING -> UpdateState.NEED_PERMISSION
                UpdateEvent.CHECK_TAPPED -> UpdateState.CHECKING
                UpdateEvent.RESET -> UpdateState.IDLE
                else -> state
            }
            UpdateState.NEED_PERMISSION -> when (event) {
                // Back from the system setting with permission: the
                // same verified file goes ahead, no new download.
                UpdateEvent.PERMISSION_GRANTED -> UpdateState.READY_TO_INSTALL
                UpdateEvent.RESET -> UpdateState.IDLE
                else -> state
            }
            UpdateState.INSTALLING -> when (event) {
                // Came back and the version did not rise: say so
                // plainly and offer the same file again. Nothing
                // here ever launches a second installer by itself.
                UpdateEvent.RETURNED_NOT_INSTALLED ->
                    UpdateState.INSTALL_NOT_DONE
                else -> state
            }
            UpdateState.INSTALL_NOT_DONE -> when (event) {
                UpdateEvent.INSTALL_TAPPED -> UpdateState.INSTALLING
                UpdateEvent.PERMISSION_MISSING -> UpdateState.NEED_PERMISSION
                UpdateEvent.CHECK_TAPPED -> UpdateState.CHECKING
                UpdateEvent.RESET -> UpdateState.IDLE
                else -> state
            }
            UpdateState.FAILED -> when (event) {
                UpdateEvent.CHECK_TAPPED -> UpdateState.CHECKING
                UpdateEvent.DOWNLOAD_TAPPED -> UpdateState.DOWNLOADING
                UpdateEvent.RESET -> UpdateState.IDLE
                else -> state
            }
        }

    /** True while work is running and extra taps must do nothing. */
    fun updateBusy(state: UpdateState): Boolean = when (state) {
        UpdateState.CHECKING, UpdateState.DOWNLOADING,
        UpdateState.VERIFYING, UpdateState.INSTALLING -> true
        else -> false
    }

    /** The exact asset name a release of [versionName] must carry. */
    fun updateAssetName(versionName: String): String =
        "ai-accounts-control-v$versionName.apk"

    /** The exact download link a release of [versionName] must carry. */
    fun updateDownloadUrl(versionName: String): String =
        "https://github.com/OfferPk/ai-accounts-control/releases/download/" +
            "v$versionName/" + updateAssetName(versionName)

    /**
     * "1.31" -> [1, 31]; a leading v is allowed. Null for anything
     * that is not two or three plain numbers, so a strange tag can
     * never be treated as a version.
     */
    fun versionParts(version: String): List<Int>? {
        val match = Regex("""v?(\d+)\.(\d+)(?:\.(\d+))?""")
            .matchEntire(version.trim()) ?: return null
        val parts = mutableListOf(
            match.groupValues[1].toIntOrNull() ?: return null,
            match.groupValues[2].toIntOrNull() ?: return null
        )
        if (match.groupValues[3].isNotEmpty()) {
            parts.add(match.groupValues[3].toIntOrNull() ?: return null)
        }
        return parts
    }

    /**
     * Negative/zero/positive like a compare, or null when either
     * side is not a plain version. Missing parts count as zero, so
     * 1.31 and 1.31.0 are the same version.
     */
    fun compareVersions(first: String, second: String): Int? {
        val a = versionParts(first) ?: return null
        val b = versionParts(second) ?: return null
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        return 0
    }

    /** True only when [latest] is a plain version above [current]. */
    fun isNewerVersion(latest: String, current: String?): Boolean {
        if (current.isNullOrBlank()) return false
        return (compareVersions(latest, current) ?: 0) > 0
    }

    /**
     * Parses the GitHub latest-release answer. Anything that is not
     * exactly this app's own release shape is refused (null): a
     * draft or pre-release, a tag that is not a plain version, no
     * asset with the exact expected name, a download link that is
     * not the exact expected link for that version, a missing or
     * malformed SHA-256 digest, or a size outside sane bounds.
     */
    fun parseLatestRelease(json: String): UpdateRelease? {
        val root = try {
            org.json.JSONObject(json)
        } catch (e: Exception) {
            return null
        }
        if (root.optBoolean("draft", false)) return null
        if (root.optBoolean("prerelease", false)) return null
        val tag = root.optString("tag_name").trim()
        val parts = versionParts(tag) ?: return null
        if (!tag.startsWith("v")) return null
        val versionName = parts.joinToString(".")
        if (tag != "v$versionName") return null
        val assets = root.optJSONArray("assets") ?: return null
        val expectedName = updateAssetName(versionName)
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name") != expectedName) continue
            val url = asset.optString("browser_download_url").trim()
            if (url != updateDownloadUrl(versionName)) return null
            val size = asset.optLong("size", -1L)
            if (size <= 0L || size > MAX_UPDATE_APK_BYTES) return null
            val digest = asset.optString("digest").trim().lowercase()
            if (!digest.startsWith("sha256:")) return null
            val sha = digest.removePrefix("sha256:")
            if (sha.length != 64 || !sha.all { it in '0'..'9' || it in 'a'..'f' }) {
                return null
            }
            return UpdateRelease(tag, versionName, expectedName, url, size, sha)
        }
        return null
    }

    /**
     * The download link redirects to GitHub's file host. Only https
     * links on GitHub's own hosts may be followed; anything else
     * stops the download instead of wandering to another server.
     */
    fun isAllowedUpdateRedirect(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val authority = url.removePrefix("https://")
            .substringBefore('/').substringBefore('?')
        if (authority.isEmpty() || authority.contains('@')) return false
        val host = authority.substringBefore(':').lowercase()
        return host == "github.com" ||
            host == "objects.githubusercontent.com" ||
            host == "release-assets.githubusercontent.com"
    }

    /** Size and SHA-256 of the downloaded file, exact or refused. */
    fun checkDownloadedFile(
        expectedSize: Long, actualSize: Long,
        expectedSha256: String, actualSha256: String
    ): UpdateFailure? = when {
        actualSize != expectedSize -> UpdateFailure.SIZE_MISMATCH
        !actualSha256.equals(expectedSha256, ignoreCase = true) ->
            UpdateFailure.HASH_MISMATCH
        else -> null
    }

    /**
     * The downloaded APK itself: this app's package, a versionCode
     * above the installed one, and the same signing certificate as
     * the installed app. Any miss refuses the install.
     */
    fun checkArchiveApk(
        packageName: String?, archiveVersionCode: Long,
        installedVersionCode: Long, signingMatches: Boolean
    ): UpdateFailure? = when {
        packageName != UPDATE_PACKAGE -> UpdateFailure.WRONG_PACKAGE
        archiveVersionCode <= installedVersionCode ->
            UpdateFailure.VERSION_NOT_NEWER
        !signingMatches -> UpdateFailure.SIGNING_MISMATCH
        else -> null
    }

    /** Download progress percent, always inside 0..100. */
    fun downloadPercent(downloadedBytes: Long, totalBytes: Long): Int {
        if (totalBytes <= 0L) return 0
        val percent = downloadedBytes * 100L / totalBytes
        return percent.coerceIn(0L, 100L).toInt()
    }

    /** "1.1 MB" / "512 KB" / "900 B", same in both languages. */
    fun formatUpdateSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> {
            val tenths = (bytes * 10L + 512L * 1024L) / (1024L * 1024L)
            "${tenths / 10}.${tenths % 10} MB"
        }
        bytes >= 1024L -> "${(bytes + 512L) / 1024L} KB"
        else -> "$bytes B"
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
    val amber: Int, val red: Int, val chipBg: Int,
    // Army header (v1.20): deep black in BOTH themes, with its own
    // bright text/status colours so the rail stays readable on black
    // even when the rest of the app is in the light theme.
    val headerBg: Int = 0xFF050807.toInt(),
    val headerText: Int = 0xFFF5F8F6.toInt(),
    val headerMuted: Int = 0xFFB9C4BE.toInt(),
    val headerGreen: Int = 0xFF2FBF7F.toInt(),
    val headerAmber: Int = 0xFFF2B544.toInt(),
    val headerRed: Int = 0xFFF26D6D.toInt(),
    val headerChipBg: Int = 0xFF16201C.toInt()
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
