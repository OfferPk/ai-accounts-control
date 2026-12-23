package pk.offer.aiaccounts.core

/**
 * Core data for AI Accounts Control.
 *
 * Hard rules baked into the model:
 * - There is deliberately NO password field anywhere. Babar logs in himself
 *   in the service's own website/app; this app never sees or stores a password.
 * - Credit/limit is a manual note written by babar ([Account.creditNote])
 *   plus a manual "credit low" flag. The app cannot read a website's quota
 *   and never claims to.
 * - Everything lives only on the phone. No server, no hosting.
 */

enum class AccountState { OPEN, CLOSED, PERMISSION }

enum class CommandStatus { PENDING, RUNNING, DONE }

/**
 * Army role of an agent account (v1.20). Additive: accounts and backups
 * from before v1.20 read as [ISP], Chief's main work, until babar picks
 * another role in Edit. The role only shapes the mission prompt and the
 * Auto-Pick squad; it never changes login, credit or command behaviour.
 */
enum class AgentRole { COMMANDER, ISP, MUSIC, SCRAPER, QA, RESEARCHER }

/**
 * Project an account, command or activity line belongs to (v1.20).
 * Additive: old data reads as [GENERAL] and shows under General and All.
 */
enum class ProjectKind { ISP, MUSIC, SCRAPER, GENERAL }

/** What an activity line is about (v1.20); old lines read as [WORK]. */
enum class ActivityKind { WORK, MISSION, HANDOFF, DONE, CREDIT }

/**
 * Per-account proxy kind (v1.32). Android's ProxyController is
 * process-wide, so only the one open Workspace account's proxy is
 * applied at a time; switching applies the next account's proxy (or
 * clears it) before that page loads. There is deliberately NO proxy
 * username/password field: AndroidX ProxyConfig has no such field,
 * so an authenticated proxy cannot be used in this version, and a
 * password is never stored anywhere in this app.
 */
enum class ProxyType { NONE, HTTP, SOCKS }

data class Account(
    val id: String,
    var name: String,
    var service: String,
    var url: String,
    var isOn: Boolean,
    var state: AccountState,
    var creditNote: String,
    var creditLow: Boolean,
    val createdAt: Long,
    /** When babar expects the credit back (epoch millis), 0 = no time set.
     *  Manual only: the app cannot read a website's quota or reset time. */
    var creditResetAt: Long = 0L,
    /** Last time babar opened this account's service from the app, 0 = never. */
    var lastOpenedAt: Long = 0L,
    /** Since when the account is in its current state, 0 = not recorded. */
    var stateSince: Long = 0L,
    /** Army role (v1.20, additive); old accounts read as ISP. */
    var role: AgentRole = AgentRole.ISP,
    /** Main project (v1.20, additive); old accounts read as General. */
    var project: ProjectKind = ProjectKind.GENERAL,
    /** Proxy for this account's Workspace page (v1.32, additive);
     *  old accounts and old backups read as no proxy. Only the type,
     *  host and port exist — never a proxy password. */
    var proxyType: ProxyType = ProxyType.NONE,
    var proxyHost: String = "",
    var proxyPort: Int = 0,
    /** Last proxy test on this phone (v1.32): when, ok or not, and
     *  round-trip milliseconds (-1 = not measured). Phone copy only;
     *  never written into a backup file. */
    var proxyTestAt: Long = 0L,
    var proxyTestOk: Boolean = false,
    var proxyTestMs: Long = -1L
)

data class CommandItem(
    val id: String,
    var accountId: String,
    var text: String,
    var status: CommandStatus,
    val createdAt: Long,
    var updatedAt: Long,
    /** Project this work belongs to (v1.20, additive); old = General. */
    var project: ProjectKind = ProjectKind.GENERAL
)

/** One recent-activity line, kept in both languages so switching is instant. */
data class ActivityItem(
    val id: String,
    val urdu: String,
    val english: String,
    val at: Long,
    /** Project for the feed filter (v1.20, additive); old = General. */
    val project: ProjectKind = ProjectKind.GENERAL,
    /** Mission/handoff/done/credit/work (v1.20, additive); old = Work. */
    val kind: ActivityKind = ActivityKind.WORK
)

class AppData(
    val accounts: MutableList<Account> = mutableListOf(),
    val commands: MutableList<CommandItem> = mutableListOf(),
    val activity: MutableList<ActivityItem> = mutableListOf()
) {
    fun accountById(id: String): Account? = accounts.firstOrNull { it.id == id }
}

/** Known services babar can pick in one tap. He can also add any custom service. */
data class ServicePreset(val name: String, val url: String)

object Services {
    val presets: List<ServicePreset> = listOf(
        // Muse first (Chief, 2026-12-23): quick-add, the account form
        // and bulk-add all default to the first preset.
        ServicePreset("Muse", "https://muse.ai"),
        ServicePreset("Claude", "https://claude.ai"),
        ServicePreset("Gemini", "https://gemini.google.com/app"),
        ServicePreset("ChatGPT", "https://chatgpt.com"),
        ServicePreset("Copilot", "https://github.com/copilot"),
        ServicePreset("Perplexity", "https://www.perplexity.ai"),
        ServicePreset("DeepSeek", "https://chat.deepseek.com"),
        ServicePreset("Grok", "https://grok.com"),
        ServicePreset("Meta AI", "https://www.meta.ai")
    )

    fun presetFor(service: String): ServicePreset? =
        presets.firstOrNull { it.name.equals(service.trim(), ignoreCase = true) }
}
