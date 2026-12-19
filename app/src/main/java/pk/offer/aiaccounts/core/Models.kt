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
    var stateSince: Long = 0L
)

data class CommandItem(
    val id: String,
    var accountId: String,
    var text: String,
    var status: CommandStatus,
    val createdAt: Long,
    var updatedAt: Long
)

/** One recent-activity line, kept in both languages so switching is instant. */
data class ActivityItem(
    val id: String,
    val urdu: String,
    val english: String,
    val at: Long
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
        ServicePreset("Claude", "https://claude.ai"),
        ServicePreset("Gemini", "https://gemini.google.com"),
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
