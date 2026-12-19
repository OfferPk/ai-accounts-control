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

    fun toJson(data: AppData, exportedAt: Long): String {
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
            activity.put(o)
        }
        root.put("activity", activity)

        return root.toString(2)
    }

    /**
     * Parses a backup. Returns null when the text is not a valid backup of
     * this app, so a wrong file can never wipe the phone's data.
     * Individual broken rows are skipped; commands pointing at a missing
     * account are dropped.
     */
    fun fromJson(text: String): AppData? {
        val root = try {
            JSONObject(text.trim())
        } catch (e: Exception) {
            return null
        }
        if (root.optString("app") != APP_TAG) return null
        val schema = root.optInt("schema", -1)
        if (schema < 1 || schema > SCHEMA) return null
        val accountsJson = root.optJSONArray("accounts") ?: return null
        val commandsJson = root.optJSONArray("commands") ?: JSONArray()
        val activityJson = root.optJSONArray("activity") ?: JSONArray()

        val data = AppData()
        val seenAccountIds = mutableSetOf<String>()
        for (i in 0 until accountsJson.length()) {
            val o = accountsJson.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val name = o.optString("name").trim()
            if (id.isEmpty() || name.isEmpty() || !seenAccountIds.add(id)) continue
            val state = try {
                AccountState.valueOf(o.optString("state"))
            } catch (e: Exception) {
                AccountState.CLOSED
            }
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
                    createdAt = o.optLong("createdAt", 0L),
                    // Additive field: old backups without it read as 0 (no time set).
                    // Cap absurd hand-edited values so time-left math cannot overflow.
                    creditResetAt = o.optLong("creditResetAt", 0L)
                        .coerceIn(0L, 4_102_444_800_000L)
                )
            )
        }

        val seenCommandIds = mutableSetOf<String>()
        for (i in 0 until commandsJson.length()) {
            val o = commandsJson.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val accountId = o.optString("accountId").trim()
            val commandText = o.optString("text")
            if (id.isEmpty() || commandText.isBlank() || !seenCommandIds.add(id)) continue
            if (data.accountById(accountId) == null) continue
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
                    createdAt = o.optLong("createdAt", 0L),
                    updatedAt = o.optLong("updatedAt", o.optLong("createdAt", 0L))
                )
            )
        }

        for (i in 0 until activityJson.length()) {
            if (data.activity.size >= Logic.MAX_ACTIVITY) break
            val o = activityJson.optJSONObject(i) ?: continue
            val urdu = o.optString("urdu")
            val english = o.optString("english")
            if (urdu.isBlank() && english.isBlank()) continue
            data.activity.add(
                ActivityItem(
                    id = o.optString("id").ifBlank { Logic.newId() },
                    urdu = urdu,
                    english = english,
                    at = o.optLong("at", 0L)
                )
            )
        }
        return data
    }
}
