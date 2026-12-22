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
