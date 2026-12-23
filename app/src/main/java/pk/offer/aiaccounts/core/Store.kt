package pk.offer.aiaccounts.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON backup format (schema 1). The same JSON is used for on-phone storage,
 * export/share and import, so a backup restores exactly what was saved.
 * It never contains a password — the app has none to store.
 */
object Store {

    const val SCHEMA = 1
    const val APP_TAG = "ai-accounts-control"

    /**
     * [pretty] is for the backup file babar keeps and shares, so it stays
     * readable. The phone's own copy, undo slots and snapshots use the
     * compact form: same schema 1, roughly a quarter smaller, faster to
     * write on every change.
     */
    fun toJson(
        data: AppData, exportedAt: Long, pretty: Boolean = true,
        includeProxyTest: Boolean = false
    ): String {
        val root = JSONObject()
        root.put("app", APP_TAG)
        root.put("schema", SCHEMA)
        root.put("exportedAt", exportedAt)

        val accounts = JSONArray()
        for (a in data.accounts) {
            val o = JSONObject()
            o.put("id", a.id)
            o.put("name", a.name)
            o.put("service", a.service)
            o.put("url", a.url)
            o.put("isOn", a.isOn)
            o.put("state", a.state.name)
            o.put("creditNote", a.creditNote)
            o.put("creditLow", a.creditLow)
            o.put("creditResetAt", a.creditResetAt)
            o.put("lastOpenedAt", a.lastOpenedAt)
            o.put("stateSince", a.stateSince)
            // Army fields (v1.20, additive): old apps ignore them,
            // old backups without them read as ISP / General.
            o.put("role", a.role.name)
            o.put("project", a.project.name)
            // Proxy (v1.32): a backup carries only type/host/port.
            // There is no proxy password field anywhere to leak.
            o.put("proxyType", a.proxyType.name)
            o.put("proxyHost", a.proxyHost)
            o.put("proxyPort", a.proxyPort)
            // The last proxy test result stays on this phone only;
            // the backup file never carries it.
            if (includeProxyTest) {
                o.put("proxyTestAt", a.proxyTestAt)
                o.put("proxyTestOk", a.proxyTestOk)
                o.put("proxyTestMs", a.proxyTestMs)
            }
            o.put("createdAt", a.createdAt)
            accounts.put(o)
        }
        root.put("accounts", accounts)

        val commands = JSONArray()
        for (c in data.commands) {
            val o = JSONObject()
            o.put("id", c.id)
            o.put("accountId", c.accountId)
            o.put("text", c.text)
            o.put("status", c.status.name)
            o.put("createdAt", c.createdAt)
            o.put("updatedAt", c.updatedAt)
            o.put("project", c.project.name)
            commands.put(o)
        }
        root.put("commands", commands)

        val activity = JSONArray()
        for (item in data.activity) {
            val o = JSONObject()
            o.put("id", item.id)
            o.put("urdu", item.urdu)
            o.put("english", item.english)
            o.put("at", item.at)
            o.put("project", item.project.name)
            o.put("kind", item.kind.name)
            activity.put(o)
        }
        root.put("activity", activity)

        return if (pretty) root.toString(2) else root.toString()
    }

    /**
     * Undo copy of one deleted account with all its commands, in the same
     * backup format, so it round-trips through [fromJson] exactly.
     */
    fun deletedAccountJson(data: AppData, account: Account, deletedAt: Long): String =
        toJson(
            AppData(
                accounts = mutableListOf(account),
                commands = data.commands.filter { it.accountId == account.id }
                    .toMutableList()
            ),
            deletedAt,
            pretty = false,
            includeProxyTest = true
        )

    /**
     * Undo copy of one deleted command. Its account snapshot rides along
     * only so the copy parses; restoring checks the live data for the
     * account and never brings the snapshot account back.
     */
    fun deletedCommandJson(data: AppData, command: CommandItem, deletedAt: Long): String {
        val account = data.accountById(command.accountId)
        return toJson(
            AppData(
                accounts = if (account == null) mutableListOf()
                else mutableListOf(account),
                commands = mutableListOf(command)
            ),
            deletedAt,
            pretty = false,
            includeProxyTest = true
        )
    }

    /**
     * What a backup parse kept and what it had to skip, counted exactly.
     *
     * [oversizeTotal] counts records and fields beyond the import hard
     * ceiling. The parsed data is still returned in full, so the load and
     * undo paths can never lose the app's own data; only the import flow
     * refuses the whole file, with this exact count, before any snapshot
     * is taken. [overUiLimit] means the counts are above the new-record
     * limit but inside the hard ceiling: import is allowed and the
     * preview warns that new records wait until the count comes down.
     */
    data class ParseReport(
        val data: AppData,
        val exportedAt: Long,
        val droppedAccounts: Int,
        val droppedCommands: Int,
        val droppedActivity: Int,
        val duplicateNames: Int,
        val oversizeAccounts: Int = 0,
        val oversizeCommands: Int = 0,
        val oversizeFields: Int = 0,
        /** Accounts kept, but their written proxy was invalid and
         *  was dropped to no-proxy on import (v1.32). Counted so the
         *  import preview can say so plainly; nothing else is lost. */
        val invalidProxies: Int = 0
    ) {
        val droppedTotal: Int get() = droppedAccounts + droppedCommands + droppedActivity
        val oversizeTotal: Int get() = oversizeAccounts + oversizeCommands + oversizeFields
        val overUiLimit: Boolean
            get() = data.accounts.size > Logic.MAX_ACCOUNTS ||
                data.commands.size > Logic.MAX_COMMANDS
    }

    /**
     * Parses a backup. Returns null when the text is not a valid backup of
     * this app, so a wrong file can never wipe the phone's data.
     * Individual broken rows are skipped; commands pointing at a missing
     * account are dropped.
     */
    fun fromJson(text: String): AppData? = parseReport(text)?.data

    /**
     * Like [fromJson] but counts every skipped row, so an import can tell
     * babar exactly what did not come back instead of dropping it silently.
     * A section present with the wrong type (e.g. "commands" not a list)
     * rejects the whole backup — it must never read as an empty list.
     */
    fun parseReport(text: String): ParseReport? {
        val root = try {
            JSONObject(text.trim())
        } catch (e: Exception) {
            return null
        }
        if (root.optString("app") != APP_TAG) return null
        val schema = root.optInt("schema", -1)
        if (schema < 1 || schema > SCHEMA) return null
        val accountsJson = root.optJSONArray("accounts") ?: return null
        if (root.has("commands") && root.optJSONArray("commands") == null) return null
        if (root.has("activity") && root.optJSONArray("activity") == null) return null
        val commandsJson = root.optJSONArray("commands") ?: JSONArray()
        val activityJson = root.optJSONArray("activity") ?: JSONArray()
        var droppedAccounts = 0
        var droppedCommands = 0
        var droppedActivity = 0
        var invalidProxies = 0
        // Hard-ceiling counts only; parsing itself never drops a record
        // for size, so load/undo always get the full data back.
        val oversizeAccounts =
            (accountsJson.length() - Logic.MAX_IMPORT_ACCOUNTS).coerceAtLeast(0)
        val oversizeCommands =
            (commandsJson.length() - Logic.MAX_IMPORT_COMMANDS).coerceAtLeast(0)
        var oversizeFields = 0

        val data = AppData()
        val seenAccountIds = mutableSetOf<String>()
        for (i in 0 until accountsJson.length()) {
            val o = accountsJson.optJSONObject(i)
            if (o == null) { droppedAccounts++; continue }
            val id = o.optString("id").trim()
            val name = o.optString("name").trim()
            if (id.length > Logic.MAX_IMPORT_ID_CHARS) oversizeFields++
            if (name.length > Logic.MAX_IMPORT_NAME_CHARS) oversizeFields++
            if (o.optString("service").trim().length >
                Logic.MAX_IMPORT_SERVICE_CHARS
            ) oversizeFields++
            if (o.optString("url").length > Logic.MAX_IMPORT_LINK_CHARS) {
                oversizeFields++
            }
            if (o.optString("creditNote").length >
                Logic.MAX_IMPORT_CREDIT_NOTE_CHARS
            ) oversizeFields++
            if (id.isEmpty() || name.isEmpty() || !seenAccountIds.add(id)) {
                droppedAccounts++; continue
            }
            val state = try {
                AccountState.valueOf(o.optString("state"))
            } catch (e: Exception) {
                AccountState.CLOSED
            }
            // Proxy on import (v1.32): the same validation as the
            // form. An unknown type, bad host or bad port never drops
            // the account — only its proxy is dropped, and counted.
            // Any proxy password a hand-edited file may carry is
            // simply never read.
            val rawProxyType = o.optString("proxyType").trim()
            val proxyCheck = Logic.validateProxy(
                Logic.proxyTypeFromName(rawProxyType),
                o.optString("proxyHost"),
                if (o.has("proxyPort")) o.optInt("proxyPort", 0).toString()
                else ""
            )
            val proxySetting = proxyCheck.setting
            val proxyInvalid = rawProxyType.isNotEmpty() &&
                !rawProxyType.equals("NONE", ignoreCase = true) &&
                (proxySetting == null ||
                    proxySetting.type == ProxyType.NONE)
            if (proxyInvalid) invalidProxies++
            data.accounts.add(
                Account(
                    id = id,
                    name = name,
                    service = o.optString("service").trim(),
                    url = Logic.normalizeUrl(o.optString("url")) ?: "",
                    isOn = o.optBoolean("isOn", true),
                    state = state,
                    creditNote = o.optString("creditNote"),
                    creditLow = o.optBoolean("creditLow", false),
                    // Every timestamp is kept inside 1970..2100, so an
                    // absurd hand-edited value cannot overflow time math.
                    createdAt = Logic.coerceTimestamp(o.optLong("createdAt", 0L)),
                    // Additive field: old backups without it read as 0 (no time set).
                    creditResetAt = Logic.coerceTimestamp(
                        o.optLong("creditResetAt", 0L)
                    ),
                    // Additive fields: old backups without them read as 0.
                    lastOpenedAt = Logic.coerceTimestamp(
                        o.optLong("lastOpenedAt", 0L)
                    ),
                    stateSince = Logic.coerceTimestamp(
                        o.optLong("stateSince", 0L)
                    ),
                    // Additive army fields: missing or unknown values
                    // fall back safely, never drop the account.
                    role = Logic.roleFromName(o.optString("role")),
                    project = Logic.projectFromName(o.optString("project")),
                    proxyType = proxySetting?.type ?: ProxyType.NONE,
                    proxyHost = proxySetting?.host ?: "",
                    proxyPort = proxySetting?.port ?: 0,
                    // Phone-copy test result; a backup has none, so
                    // an imported account honestly shows untested.
                    proxyTestAt = Logic.coerceTimestamp(
                        o.optLong("proxyTestAt", 0L)
                    ),
                    proxyTestOk = o.optBoolean("proxyTestOk", false),
                    proxyTestMs = o.optLong("proxyTestMs", -1L)
                        .coerceIn(-1L, 600_000L)
                )
            )
        }

        val seenCommandIds = mutableSetOf<String>()
        for (i in 0 until commandsJson.length()) {
            val o = commandsJson.optJSONObject(i)
            if (o == null) { droppedCommands++; continue }
            val id = o.optString("id").trim()
            val accountId = o.optString("accountId").trim()
            val commandText = o.optString("text")
            if (id.length > Logic.MAX_IMPORT_ID_CHARS) oversizeFields++
            if (accountId.length > Logic.MAX_IMPORT_ID_CHARS) oversizeFields++
            if (commandText.length > Logic.MAX_IMPORT_COMMAND_CHARS) {
                oversizeFields++
            }
            if (id.isEmpty() || commandText.isBlank() || !seenCommandIds.add(id)) {
                droppedCommands++; continue
            }
            // Orphan check against the accepted-id set, not a fresh scan
            // of every account for every command.
            if (accountId !in seenAccountIds) { droppedCommands++; continue }
            val status = try {
                CommandStatus.valueOf(o.optString("status"))
            } catch (e: Exception) {
                CommandStatus.PENDING
            }
            data.commands.add(
                CommandItem(
                    id = id,
                    accountId = accountId,
                    text = commandText,
                    status = status,
                    createdAt = Logic.coerceTimestamp(o.optLong("createdAt", 0L)),
                    updatedAt = Logic.coerceTimestamp(
                        o.optLong("updatedAt", o.optLong("createdAt", 0L))
                    ),
                    project = Logic.projectFromName(o.optString("project"))
                )
            )
        }

        for (i in 0 until activityJson.length()) {
            val o = activityJson.optJSONObject(i)
            if (o == null) { droppedActivity++; continue }
            val urdu = o.optString("urdu")
            val english = o.optString("english")
            if (o.optString("id").length > Logic.MAX_IMPORT_ID_CHARS) {
                oversizeFields++
            }
            if (urdu.length > Logic.MAX_IMPORT_ACTIVITY_CHARS) oversizeFields++
            if (english.length > Logic.MAX_IMPORT_ACTIVITY_CHARS) oversizeFields++
            // Activity beyond the kept 200 is dropped and counted, as
            // before; the loop still finishes so oversize fields in the
            // dropped tail are counted exactly too.
            if (data.activity.size >= Logic.MAX_ACTIVITY) {
                droppedActivity++; continue
            }
            if (urdu.isBlank() && english.isBlank()) { droppedActivity++; continue }
            data.activity.add(
                ActivityItem(
                    id = o.optString("id").ifBlank { Logic.newId() },
                    urdu = urdu,
                    english = english,
                    at = Logic.coerceTimestamp(o.optLong("at", 0L)),
                    project = Logic.projectFromName(o.optString("project")),
                    kind = Logic.activityKindFromName(o.optString("kind"))
                )
            )
        }
        val nameCounts = data.accounts.groupingBy { Logic.nameKey(it.name) }.eachCount()
        return ParseReport(
            data = data,
            exportedAt = Logic.coerceTimestamp(root.optLong("exportedAt", 0L)),
            droppedAccounts = droppedAccounts,
            droppedCommands = droppedCommands,
            droppedActivity = droppedActivity,
            duplicateNames = nameCounts.values.sumOf { it - 1 },
            oversizeAccounts = oversizeAccounts,
            oversizeCommands = oversizeCommands,
            oversizeFields = oversizeFields,
            invalidProxies = invalidProxies
        )
    }
}
