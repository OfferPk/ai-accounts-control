package pk.offer.aiaccounts

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import pk.offer.aiaccounts.core.Account
import pk.offer.aiaccounts.core.ActivityKind
import pk.offer.aiaccounts.core.AgentRole
import pk.offer.aiaccounts.core.AccountState
import pk.offer.aiaccounts.core.AllTexts
import pk.offer.aiaccounts.core.AppData
import pk.offer.aiaccounts.core.CommandItem
import pk.offer.aiaccounts.core.CommandStatus
import pk.offer.aiaccounts.core.Logic
import pk.offer.aiaccounts.core.PaletteColors
import pk.offer.aiaccounts.core.ProjectKind
import pk.offer.aiaccounts.core.ProxyType
import pk.offer.aiaccounts.core.Services
import pk.offer.aiaccounts.core.Store
import pk.offer.aiaccounts.core.Texts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AI Accounts Control — one place for all of babar's AI accounts.
 *
 * No hosting and no server. Since v1.30 the app holds INTERNET for
 * the Workspace: each account logs in once inside the app in its own
 * WebView profile and the login stays only on this phone. Since
 * v1.31 it also holds REQUEST_INSTALL_PACKAGES for the in-app
 * update: Settings checks this app's own GitHub release, downloads
 * it inside the app, verifies size, SHA-256, package, versionCode
 * and signing certificate, and only then hands it to the system
 * installer over the old app. The app never reads, writes or backs
 * up a password or a session cookie; babar logs in and approves
 * permission himself. Opening a service in the phone browser/app
 * works exactly as before. Credit is a manual note; the app cannot
 * read a website's quota.
 */
class MainActivity : Activity() {

    private enum class Tab { DASHBOARD, COMMANDS, ACTIVITY, SETTINGS }

    /** Dashboard row with search/sort keys worked out once per render. */
    private data class AccountRow(
        val account: Account, val nameLower: String,
        val serviceLower: String, val sortKey: String,
        val serviceKey: String
    )

    /** Commands row with account and search text ready once per render. */
    private data class CommandRow(
        val command: CommandItem, val account: Account?,
        val textLower: String, val accountLower: String
    )
    private enum class Filter { ALL, ON, OPEN, PERMISSION, CREDIT_LOW }

    private var data = AppData()
    private var urdu = true
    /** "system" follows the phone theme; "dark"/"light" is babar's own pick. */
    private var themeChoice = "system"
    private val systemNight: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    private val dark: Boolean get() = Logic.isDark(themeChoice, systemNight)
    private var tab = Tab.DASHBOARD
    private var filter = Filter.ALL
    /** Service picked on the summary card (Logic.serviceKey), null = all. */
    private var serviceFilter: String? = null
    /** Double-tap guard: last account opened and when (memory only). */
    private var lastOpenAccountId: String? = null
    private var lastOpenAtMs = 0L
    private var commandFilter: CommandStatus? = null
    private var search = ""
    private var commandSearch = ""
    // Page limits: at most this many cards are built at once, with the
    // exact shown/total on the "show more" button. Tab, filter or
    // search changes go back to the first page.
    /** Agent picked on the rail (v1.20); its card shows under the rail. */
    private var selectedAgentId: String? = null
    /** Activity feed project filter (v1.20); null = all projects. */
    private var activityProject: ProjectKind? = null
    private var dashboardShown = Logic.PAGE_SIZE
    private var commandsShown = Logic.PAGE_SIZE
    private var activityShown = Logic.PAGE_SIZE

    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private var scrollView: ScrollView? = null

    private val t: Texts get() = if (urdu) AllTexts.urdu else AllTexts.english

    private val pal: PaletteColors
        get() = if (dark) PaletteColors.dark else PaletteColors.light

    /** Search box currently on screen, so focus survives a repaint. */
    private var activeSearchBox: EditText? = null
    private var lastResumeSignature: String? = null
    /** Exact data JSON this screen last loaded or saved, so a change
     *  made by the Workspace while this screen was away is reloaded
     *  instead of being overwritten by the next save here. */
    private var lastKnownDataJson: String? = null
    /** Double-tap guard for launching the Workspace (memory only). */
    private var lastWorkspaceLaunchAtMs = 0L

    // ---------- in-app update state (v1.31) ----------
    // One state machine (Logic.nextUpdateState) guards every tap:
    // while checking, downloading, verifying or installing, a second
    // check, download or installer can never start.
    private var updateState = Logic.UpdateState.IDLE
    private var updateRelease: Logic.UpdateRelease? = null
    private var updateFailure: Logic.UpdateFailure? = null
    /** True when the last failure was in download, so retry resumes there. */
    private var updateFailedInDownload = false
    @Volatile private var updateDownloadedBytes = 0L
    private var updateReadyVersionCode = 0L
    private var updateReadyFileFound = false
    @Volatile private var updateCancelRequested = false
    @Volatile private var updateConnection: HttpURLConnection? = null
    /** Set only while the system installer is on screen. */
    private var updateInstallerLaunched = false
    /** Set only while the install-permission setting is on screen. */
    private var updateAwaitingPermission = false
    private var updateStatusView: TextView? = null
    private var updateProgressView: ProgressBar? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadPrefs()
        if (savedInstanceState != null) {
            tab = Tab.values().getOrElse(savedInstanceState.getInt("tab", 0)) { Tab.DASHBOARD }
            filter = Filter.values().getOrElse(savedInstanceState.getInt("filter", 0)) { Filter.ALL }
            serviceFilter = savedInstanceState.getString("serviceFilter")
            search = savedInstanceState.getString("search", "") ?: ""
            val cf = savedInstanceState.getInt("commandFilter", -1)
            commandFilter = if (cf < 0) null else CommandStatus.values().getOrNull(cf)
            commandSearch = savedInstanceState.getString("commandSearch", "") ?: ""
            selectedAgentId = savedInstanceState.getString("selectedAgentId")
            val ap = savedInstanceState.getInt("activityProject", -1)
            activityProject = if (ap < 0) null else ProjectKind.values().getOrNull(ap)
        }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(root)
        render()
        handleUpdateOnStart()
        // Workspace rail ka Add tile (v1.33): naya Muse account
        // form seedha khulay, naam agla khaali Muse number.
        if (intent?.getBooleanExtra(EXTRA_OPEN_ADD, false) == true) {
            intent.removeExtra(EXTRA_OPEN_ADD)
            showAccountDialog(null, Services.presets[0].name)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent?.getBooleanExtra(EXTRA_OPEN_ADD, false) == true) {
            intent.removeExtra(EXTRA_OPEN_ADD)
            loadPrefs()
            render()
            showAccountDialog(null, Services.presets[0].name)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::root.isInitialized) return
        // Back from the system installer or the install-permission
        // setting: settle the update state first, plainly.
        if (handleUpdateOnResume()) {
            render(restoreKeyboard = true)
            return
        }
        // The Workspace (v1.30) writes the same shared data: last
        // opened, activity, logout state. Reload it here so this
        // screen shows the truth and never overwrites it on save.
        val storedJson = prefs().getString("data", null)
        if (storedJson != lastKnownDataJson) {
            val parsed = storedJson?.let { Store.parseReport(it)?.data }
            if (parsed != null) {
                data = parsed
                lastKnownDataJson = storedJson
                render(restoreKeyboard = true)
                return
            }
        }
        // Repaint only when something changed by itself while away (a
        // credit mark whose time passed, the backup reminder, an undo
        // slot expiring, a new day). Otherwise coming back from the
        // browser keeps the search box, its focus and the keyboard.
        val signature = resumeSignatureNow()
        if (signature != lastResumeSignature) {
            lastResumeSignature = signature
            render(restoreKeyboard = true)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Phone theme changed: when following the phone, repaint at once,
        // keeping search focus and keyboard.
        if (::root.isInitialized) render(restoreKeyboard = true)
    }

    private fun resumeSignatureNow(): String {
        val p = prefs()
        return Logic.resumeSignature(
            data, System.currentTimeMillis(),
            p.getLong("last_backup_at", 0L),
            p.getLong("backup_reminder_snooze_until", 0L),
            p.getLong("deleted_account_at", 0L),
            p.getLong("deleted_command_at", 0L)
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab.ordinal)
        outState.putInt("filter", filter.ordinal)
        outState.putString("serviceFilter", serviceFilter)
        outState.putString("search", search)
        outState.putInt("commandFilter", commandFilter?.ordinal ?: -1)
        outState.putString("commandSearch", commandSearch)
        outState.putString("selectedAgentId", selectedAgentId)
        outState.putInt("activityProject", activityProject?.ordinal ?: -1)
    }

    // ---------- storage ----------

    private fun prefs() = getSharedPreferences("ai_accounts_control", Context.MODE_PRIVATE)

    private fun loadPrefs() {
        val p = prefs()
        urdu = p.getString("lang", "ur") != "en"
        themeChoice = p.getString("theme", null)
            // Older versions stored only dark/light: keep that pick.
            ?: if (p.contains("dark")) {
                if (p.getBoolean("dark", true)) "dark" else "light"
            } else "system"
        val json = p.getString("data", null)
        lastKnownDataJson = json
        data = if (json.isNullOrBlank()) {
            AppData()
        } else {
            val report = Store.parseReport(json)
            if (report == null || report.droppedTotal > 0) {
                // Never silently lose a corrupt or partly broken copy: keep
                // the newest original aside with its time, for recovery
                // from Settings, before any later save overwrites it.
                if (p.getString("data_corrupt_backup", null) != json) {
                    p.edit()
                        .putString("data_corrupt_backup", json)
                        .putLong("data_corrupt_at", System.currentTimeMillis())
                        .commit()
                }
            }
            report?.data ?: AppData()
        }
    }

    /**
     * Saves everything; a failed save is told to babar, never hidden.
     * The phone's own copy is compact JSON (same schema, smaller and
     * faster to write); only the backup file babar keeps is pretty.
     */
    private fun save(): Boolean {
        val json = Store.toJson(
            data, System.currentTimeMillis(), pretty = false,
            includeProxyTest = true
        )
        val ok = try {
            prefs().edit()
                .putString("data", json)
                .putString("lang", if (urdu) "ur" else "en")
                .putString("theme", themeChoice)
                .putBoolean("dark", dark)
                .commit()
        } catch (e: Exception) {
            false
        }
        if (ok) lastKnownDataJson = json else toast(t.saveFailed)
        return ok
    }

    /** Language/theme change only: the whole data is not rewritten. */
    private fun savePrefsOnly() {
        val ok = try {
            prefs().edit()
                .putString("lang", if (urdu) "ur" else "en")
                .putString("theme", themeChoice)
                .putBoolean("dark", dark)
                .commit()
        } catch (e: Exception) {
            false
        }
        if (!ok) toast(t.saveFailed)
    }

    /** Size of the backup file as export/share would write it. */
    private fun backupBytes(): Int =
        backupJson().toByteArray(Charsets.UTF_8).size

    /**
     * True (with the reason told) when the data is too large for a NEW
     * record, so the app's own backup always fits back through the
     * import cap. Editing, deleting and opening never call this.
     */
    private fun newRecordBlockedBySize(): Boolean {
        if (!Logic.backupTooLargeForNew(backupBytes())) return false
        toast(t.dataSizeWarn)
        return true
    }

    /** Tells babar exactly which field is too long and its limit. */
    private fun fieldTooLongToast(label: String, kind: Logic.FieldKind) {
        toast(label + " — " + t.fieldTooLong + " " + Logic.fieldLimit(kind))
    }

    /** "Show more (50 / 213)" — exact shown and total, 48dp tall. */
    private fun showMoreButton(shown: Int, total: Int, onMore: () -> Unit): Button =
        button(t.showMore + " (" + shown + " / " + total + ")") { onMore() }

    private fun act(
        urduLabel: String, englishLabel: String, accountName: String,
        project: ProjectKind = ProjectKind.GENERAL,
        kind: ActivityKind = ActivityKind.WORK
    ) {
        Logic.addActivity(
            data,
            "$urduLabel: $accountName",
            "$englishLabel: $accountName",
            System.currentTimeMillis(), project, kind
        )
    }

    /** Activity line for one account, filed under its own project. */
    private fun actFor(
        account: Account, urduLabel: String, englishLabel: String,
        kind: ActivityKind = ActivityKind.WORK
    ) = act(urduLabel, englishLabel, account.name, account.project, kind)

    // ---------- undo delete + backup reminder (v1.8) ----------

    /**
     * Parsed undo copies, keyed by slot with (deleted-at, length, hash).
     * The banner renders on every repaint; without this the undo JSON
     * was parsed again each time. Expiry is still checked on every
     * read, and every write, restore, dismiss or clear drops the entry.
     * Restoring copies records out of the cached data, never mutates it.
     */
    private data class UndoCacheEntry(
        val at: Long, val length: Int, val hash: Int, val data: AppData
    )

    private val undoCache = mutableMapOf<String, UndoCacheEntry>()

    private fun clearUndoSlot(jsonKey: String, atKey: String) {
        undoCache.remove(jsonKey)
        prefs().edit().remove(jsonKey).remove(atKey).commit()
    }

    private fun clearUndoSlots() {
        undoCache.clear()
        prefs().edit()
            .remove("deleted_account_undo").remove("deleted_account_at")
            .remove("deleted_command_undo").remove("deleted_command_at")
            .commit()
    }

    /** Reads one undo slot; an expired or broken copy is cleared, never stuck. */
    private fun undoSlot(jsonKey: String, atKey: String): AppData? {
        val json = prefs().getString(jsonKey, null) ?: run {
            undoCache.remove(jsonKey)
            return null
        }
        val at = prefs().getLong(atKey, 0L)
        if (Logic.undoSlotExpired(at, System.currentTimeMillis())) {
            clearUndoSlot(jsonKey, atKey)
            return null
        }
        val cached = undoCache[jsonKey]
        if (cached != null && cached.at == at &&
            cached.length == json.length && cached.hash == json.hashCode()
        ) {
            return cached.data
        }
        val parsed = Store.fromJson(json)?.takeIf {
            it.accounts.isNotEmpty() || it.commands.isNotEmpty()
        }
        if (parsed == null) {
            clearUndoSlot(jsonKey, atKey)
        } else {
            undoCache[jsonKey] = UndoCacheEntry(at, json.length, json.hashCode(), parsed)
        }
        return parsed
    }

    private fun undoBanners(): List<LinearLayout> {
        val banners = mutableListOf<LinearLayout>()
        val deletedAccount = undoSlot("deleted_account_undo", "deleted_account_at")
        val account = deletedAccount?.accounts?.firstOrNull()
        if (deletedAccount != null && account != null) {
            val banner = card()
            banner.addView(text(t.undoDeletedAccount, 15f, pal.amber, bold = true))
            banner.addView(spacer(4))
            banner.addView(
                text(
                    account.name + "  ·  " + t.commands + ": " +
                        deletedAccount.commands.size,
                    14f, pal.text
                )
            )
            banner.addView(spacer(8))
            banner.addView(row(
                button(t.undoRestore, primary = true) {
                    val alreadyBack = data.accountById(account.id) != null
                    val restored = Logic.restoreDeletedAccount(data, deletedAccount)
                    if (restored != null && !alreadyBack) {
                        actFor(
                            restored, AllTexts.urdu.actRestored,
                            AllTexts.english.actRestored
                        )
                    }
                    if (save()) {
                        clearUndoSlot("deleted_account_undo", "deleted_account_at")
                        toast(t.undoRestored)
                    }
                    render()
                },
                button(t.undoDismiss) {
                    clearUndoSlot("deleted_account_undo", "deleted_account_at")
                    render()
                }
            ))
            banners.add(banner)
        }
        val deletedCommand = undoSlot("deleted_command_undo", "deleted_command_at")
        val command = deletedCommand?.commands?.firstOrNull()
        if (command != null) {
            val banner = card()
            banner.addView(text(t.undoDeletedCommand, 15f, pal.amber, bold = true))
            banner.addView(spacer(4))
            banner.addView(text(command.text, 14f, pal.text).apply {
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            banner.addView(spacer(8))
            banner.addView(row(
                button(t.undoRestore, primary = true) {
                    val alreadyBack = data.commands.any { it.id == command.id }
                    if (alreadyBack) {
                        // Restored earlier but the save failed: save again
                        // before clearing the only undo copy.
                        if (save()) {
                            clearUndoSlot(
                                "deleted_command_undo", "deleted_command_at"
                            )
                            toast(t.undoRestored)
                        }
                    } else if (Logic.restoreDeletedCommand(data, command)) {
                        act(
                            AllTexts.urdu.actRestored, AllTexts.english.actRestored,
                            data.accountById(command.accountId)?.name ?: "—",
                            command.project
                        )
                        if (save()) {
                            clearUndoSlot(
                                "deleted_command_undo", "deleted_command_at"
                            )
                            toast(t.undoRestored)
                        }
                    } else if (account != null && account.id == command.accountId) {
                        // The account itself is waiting in the undo slot:
                        // keep this command copy, restore the account first.
                        toast(t.undoAccountFirst)
                    } else {
                        // Account truly gone: clear the slot so no dead
                        // button stays on screen.
                        clearUndoSlot("deleted_command_undo", "deleted_command_at")
                        toast(t.undoAccountGone)
                    }
                    render()
                },
                button(t.undoDismiss) {
                    clearUndoSlot("deleted_command_undo", "deleted_command_at")
                    render()
                }
            ))
            banners.add(banner)
        }
        return banners
    }

    private fun backupReminderDueNow(): Boolean = Logic.backupReminderDue(
        prefs().getLong("last_backup_at", 0L),
        System.currentTimeMillis(),
        data.accounts.size,
        prefs().getLong("backup_reminder_snooze_until", 0L)
    )

    /** One quiet line, never a popup, so it informs without nagging. */
    private fun backupReminderCard(): LinearLayout? {
        if (!backupReminderDueNow()) return null
        val card = card()
        card.addView(text(t.backupReminder, 14f, pal.amber))
        card.addView(spacer(8))
        card.addView(row(
            button(t.backupMakeNow, primary = true) { exportToFile() },
            button(t.backupReminderLater) {
                prefs().edit().putLong(
                    "backup_reminder_snooze_until",
                    System.currentTimeMillis() + Logic.BACKUP_REMINDER_MS
                ).commit()
                render()
            }
        ))
        return card
    }

    // ---------- small view helpers ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(fill: Int, edge: Int, radiusDp: Int = 14): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            setStroke(dp(1), edge)
        }

    private fun text(
        value: String, sizeSp: Float = 15f, color: Int = pal.text,
        bold: Boolean = false, gravity: Int = Gravity.START
    ): TextView = TextView(this).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        this.gravity = gravity
        if (bold) setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun button(
        label: String, primary: Boolean = false, danger: Boolean = false,
        onHeader: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        minHeight = dp(48)
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(10), dp(6), dp(10), dp(6))
        when {
            onHeader -> {
                // Deep-black header in both themes: dark chip, white text.
                background = rounded(pal.headerChipBg, pal.headerMuted)
                setTextColor(pal.headerText)
            }
            primary -> {
                background = rounded(pal.accent, pal.accent)
                setTextColor(pal.onAccent)
                setTypeface(typeface, Typeface.BOLD)
            }
            danger -> {
                background = rounded(pal.card, pal.cardEdge)
                setTextColor(pal.red)
            }
            else -> {
                background = rounded(pal.chipBg, pal.cardEdge)
                setTextColor(pal.text)
            }
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setOnClickListener { onClick() }
    }

    /** Dialog theme must follow the app theme, else form text turns invisible. */
    private fun dialogBuilder(): AlertDialog.Builder = AlertDialog.Builder(
        this,
        if (dark) android.R.style.Theme_Material_Dialog
        else android.R.style.Theme_Material_Light_Dialog
    )

    private fun row(vararg views: View, weights: Boolean = true): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            for (v in views) {
                // Equal heights: one long label never makes the row uneven.
                val lp = if (weights) LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
                )
                else LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                lp.marginEnd = dp(6)
                addView(v, lp)
            }
            if (childCount > 0) {
                (getChildAt(childCount - 1).layoutParams as LinearLayout.LayoutParams).marginEnd = 0
            }
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(pal.card, pal.cardEdge, 16)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.bottomMargin = dp(10)
        layoutParams = lp
    }

    private fun chip(label: String, color: Int): TextView = TextView(this).apply {
        text = label
        textSize = 12.5f
        setTextColor(color)
        setTypeface(typeface, Typeface.BOLD)
        background = rounded(pal.chipBg, pal.cardEdge, 20)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        gravity = Gravity.CENTER
    }

    private fun spacer(heightDp: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(heightDp))
    }

    /** Version of the installed package; null when it cannot be read. */
    private fun installedVersionName(): String? = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName
    } catch (e: Exception) {
        null
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun stateLabel(state: AccountState): String = when (state) {
        AccountState.OPEN -> t.stateOpen
        AccountState.CLOSED -> t.stateClosed
        AccountState.PERMISSION -> t.statePermission
    }

    private fun stateColor(state: AccountState): Int = when (state) {
        AccountState.OPEN -> pal.green
        AccountState.CLOSED -> pal.muted
        AccountState.PERMISSION -> pal.amber
    }

    private fun statusLabel(status: CommandStatus): String = when (status) {
        CommandStatus.PENDING -> t.statusPending
        CommandStatus.RUNNING -> t.statusRunning
        CommandStatus.DONE -> t.statusDone
    }

    private fun formatTime(millis: Long): String {
        if (millis <= 0L) return t.never
        val now = System.currentTimeMillis()
        return if (Logic.isToday(millis, now)) {
            t.today + " " + SimpleDateFormat("hh:mm a", Locale.US).format(Date(millis))
        } else {
            SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date(millis))
        }
    }

    // ---------- main layout ----------

    private fun render(
        resetScroll: Boolean = false, restoreKeyboard: Boolean = false
    ) {
        val keepScrollY = if (resetScroll) 0 else (scrollView?.scrollY ?: 0)
        // Keyboard comes back only after resume/theme change, never after
        // a tap on filter/tab/save (babar may have closed it on purpose).
        val searchHadFocus = restoreKeyboard &&
            activeSearchBox?.hasFocus() == true
        val searchSelection = activeSearchBox?.selectionStart ?: -1
        activeSearchBox = null
        lastResumeSignature = resumeSignatureNow()
        root.removeAllViews()
        root.setBackgroundColor(pal.bg)
        root.layoutDirection = if (urdu) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        // Status bar matches the deep-black header in both themes, so
        // its icons stay light; only the navigation bar follows theme.
        window.statusBarColor = pal.headerBg
        window.navigationBarColor = pal.bg
        if (Build.VERSION.SDK_INT >= 30) {
            val appearance = if (dark) 0 else
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(
                appearance,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (dark) 0 else
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }

        // Army header: deep black in BOTH themes (v1.20), white text,
        // so the command center looks the same day and night.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(pal.headerBg)
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(text(t.appName, 19f, pal.headerText, bold = true))
        titles.addView(text(t.tagline, 13f, pal.headerMuted))
        header.addView(
            titles,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(button(if (urdu) "EN" else "اردو", onHeader = true) {
            urdu = !urdu; savePrefsOnly(); render()
        }.apply {
            minWidth = dp(48)
            minimumWidth = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        header.addView(spacer(6).apply {
            layoutParams = LinearLayout.LayoutParams(dp(6), 1)
        })
        header.addView(button(if (dark) t.light else t.dark, onHeader = true) {
            themeChoice = if (dark) "light" else "dark"; savePrefsOnly(); render()
        }.apply {
            minWidth = dp(48)
            minimumWidth = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        root.addView(header)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        scrollView = scroll
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        scroll.addView(content)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(pal.card)
            setPadding(dp(8), dp(8), dp(8), dp(10))
        }
        root.addView(bottomBar)
        addNavButton(t.dashboard, Tab.DASHBOARD)
        addNavButton(t.commands, Tab.COMMANDS)
        addWorkspaceNavButton()
        addNavButton(t.activity, Tab.ACTIVITY)
        addNavButton(t.settings, Tab.SETTINGS)

        when (tab) {
            Tab.DASHBOARD -> renderDashboard()
            Tab.COMMANDS -> renderCommands()
            Tab.ACTIVITY -> renderActivity()
            Tab.SETTINGS -> renderSettings()
        }
        if (keepScrollY > 0) {
            scroll.post { scroll.scrollTo(0, keepScrollY) }
        }
        if (searchHadFocus) {
            val box = activeSearchBox
            if (box != null) {
                box.post {
                    box.requestFocus()
                    box.setSelection(
                        if (searchSelection in 0..box.text.length) {
                            searchSelection
                        } else box.text.length
                    )
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE)
                        as InputMethodManager
                    imm.showSoftInput(box, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
    }

    private fun addNavButton(label: String, target: Tab) {
        val selected = tab == target
        val b = Button(this).apply {
            text = label
            textSize = 12.5f
            isAllCaps = false
            minHeight = dp(52)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(2), dp(4), dp(2), dp(4))
            background = rounded(if (selected) pal.accent else pal.card, pal.cardEdge)
            setTextColor(if (selected) pal.onAccent else pal.text)
            if (selected) setTypeface(typeface, Typeface.BOLD)
            setOnClickListener {
                tab = target
                dashboardShown = Logic.PAGE_SIZE
                commandsShown = Logic.PAGE_SIZE
                activityShown = Logic.PAGE_SIZE
                render(resetScroll = true)
            }
        }
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.marginEnd = dp(6)
        bottomBar.addView(b, lp)
    }

    /**
     * Bottom-nav Workspace (v1.30): opens the picked agent, else the
     * last workspace account, else the first account. No account at
     * all is told honestly instead of opening an empty screen.
     */
    private fun addWorkspaceNavButton() {
        val b = Button(this).apply {
            text = t.workspaceTitle
            textSize = 12.5f
            isAllCaps = false
            minHeight = dp(52)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(2), dp(4), dp(2), dp(4))
            background = rounded(pal.card, pal.cardEdge)
            setTextColor(pal.text)
            setOnClickListener {
                val account = Logic.workspaceStartAccount(
                    data, selectedAgentId,
                    prefs().getString("last_workspace_account", null)
                )
                if (account == null) toast(t.workspaceNoAccount)
                else openWorkspace(account)
            }
        }
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.marginEnd = dp(6)
        bottomBar.addView(b, lp)
    }

    /**
     * Opens one account in the Workspace. A missing link is told
     * here so the workspace never opens blank; the foreign-preset
     * warning is shown inside the workspace before load, same rule
     * as the browser flow, which itself is unchanged.
     */
    private fun openWorkspace(account: Account) {
        if (Logic.openUrlFor(account) == null) {
            toast(t.noLink)
            return
        }
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastWorkspaceLaunchAtMs < 1200L) return
        lastWorkspaceLaunchAtMs = nowMs
        try {
            startActivity(
                Intent(this, WorkspaceActivity::class.java).putExtra(
                    WorkspaceActivity.EXTRA_ACCOUNT_ID, account.id
                )
            )
        } catch (e: Exception) {
            lastWorkspaceLaunchAtMs = 0L
            toast(t.cannotOpen)
        }
    }

    // ---------- dashboard ----------

    private fun statBox(value: Int, label: String, color: Int): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = rounded(pal.card, pal.cardEdge, 16)
            setPadding(dp(6), dp(12), dp(6), dp(12))
        }
        box.addView(text(value.toString(), 26f, color, bold = true, gravity = Gravity.CENTER))
        box.addView(text(label, 12f, pal.muted, gravity = Gravity.CENTER).apply {
            minLines = 2
        })
        return box
    }


    // ---------- Muse Army rail (v1.20) ----------

    private fun railStatusLabel(status: Logic.RailStatus): String = when (status) {
        Logic.RailStatus.READY -> t.agentReady
        Logic.RailStatus.CREDIT_LOW -> t.agentCreditLow
        Logic.RailStatus.RESTING -> t.agentResting
    }

    private fun railStatusColor(status: Logic.RailStatus): Int = when (status) {
        Logic.RailStatus.READY -> pal.headerGreen
        Logic.RailStatus.CREDIT_LOW -> pal.headerAmber
        Logic.RailStatus.RESTING -> pal.headerRed
    }

    private fun kindLabel(kind: ActivityKind): String = when (kind) {
        ActivityKind.WORK -> t.kindWork
        ActivityKind.MISSION -> t.kindMission
        ActivityKind.HANDOFF -> t.kindHandoff
        ActivityKind.DONE -> t.kindDone
        ActivityKind.CREDIT -> t.kindCredit
    }

    private fun reasonText(reasons: List<Logic.SquadReason>): String =
        reasons.joinToString(" · ") { reason ->
            when (reason) {
                Logic.SquadReason.READY -> t.reasonReady
                Logic.SquadReason.CREDIT_OK -> t.reasonCreditOk
                Logic.SquadReason.PROJECT_MATCH -> t.reasonProject
                Logic.SquadReason.ROLE_FIT -> t.reasonRole
                Logic.SquadReason.LIGHT_LOAD -> t.reasonLight
            }
        }

    /** Accounts in dashboard order: ON first, open first, then name. */
    private fun orderedAccounts(): List<Account> =
        data.accounts
            .map { it to Logic.naturalNameKey(it.name) }
            .sortedWith(
                compareByDescending<Pair<Account, String>> { it.first.isOn }
                    .thenBy {
                        when (it.first.state) {
                            AccountState.OPEN -> 0
                            AccountState.PERMISSION -> 1
                            AccountState.CLOSED -> 2
                        }
                    }
                    .thenBy { it.second }
            )
            .map { it.first }

    private fun roleSpinner(selected: AgentRole): Spinner = spinnerOf(
        AgentRole.values().map { Logic.roleLabel(it, urdu) }, selected.ordinal
    )

    private fun projectSpinner(selected: ProjectKind): Spinner = spinnerOf(
        ProjectKind.values().map { Logic.projectLabel(it, urdu) },
        selected.ordinal
    )

    /**
     * Horizontal agent rail on a deep-black strip: Add Agent first,
     * then every agent as a round initial with a green/yellow/red
     * ring, name and role under it. Tap picks the agent; its card
     * with Open / Give task / Edit shows right under the rail, and
     * the normal account cards below stay exactly as they were.
     */
    private fun agentRail(now: Long): LinearLayout {
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(pal.headerBg, pal.headerBg, 16)
            setPadding(dp(10), dp(12), dp(10), dp(10))
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.bottomMargin = dp(12)
            layoutParams = lp
        }
        val rowBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        fun tile(
            initial: String, name: String, sub: String, ring: Int,
            selected: Boolean, description: String, onTap: () -> Unit
        ): LinearLayout {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(6), dp(4), dp(6))
                if (selected) {
                    background = rounded(pal.headerChipBg, ring, 14)
                }
                isClickable = true
                isFocusable = true
                contentDescription = description
                setOnClickListener { onTap() }
                layoutParams = LinearLayout.LayoutParams(dp(76), dp(104))
            }
            val circle = TextView(this).apply {
                text = initial
                textSize = 20f
                setTextColor(pal.headerText)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(pal.headerChipBg)
                    setStroke(dp(3), ring)
                }
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
            }
            tile.addView(circle)
            tile.addView(spacer(4))
            tile.addView(text(name, 12f, pal.headerText, bold = true,
                gravity = Gravity.CENTER).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            tile.addView(text(sub, 11f, ring, gravity = Gravity.CENTER).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            return tile
        }
        rowBox.addView(tile(
            "+", t.addAgent, Logic.roleLabel(AgentRole.COMMANDER, urdu),
            pal.headerGreen, false, t.addAgent
        ) { showAccountDialog(null, null) })
        val railAgents = orderedAccounts()
        for (account in railAgents.take(120)) {
            val status = Logic.railStatus(account, now)
            rowBox.addView(tile(
                Logic.initialFor(account.name), account.name,
                Logic.roleLabel(account.role, urdu),
                railStatusColor(status),
                selectedAgentId == account.id,
                account.name + " · " +
                    Logic.roleLabel(account.role, urdu) + " · " +
                    railStatusLabel(status)
            ) {
                selectedAgentId =
                    if (selectedAgentId == account.id) null else account.id
                render()
            })
        }
        if (railAgents.size > 120) {
            // Rail stays fast with very many accounts; the rest are
            // still in the account list below, nothing is hidden there.
            rowBox.addView(tile(
                "+", t.moreAccounts + " " + (railAgents.size - 120),
                t.totalAccounts + ": " + railAgents.size,
                pal.headerMuted, false,
                t.moreAccounts + " " + (railAgents.size - 120)
            ) { toast(t.moreAccounts + " " + (railAgents.size - 120)) })
        }
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(rowBox)
        }
        strip.addView(scroll)
        return strip
    }

    /** Picked agent from the rail: status, role, project, quick actions. */
    private fun selectedAgentCard(now: Long): LinearLayout? {
        val account = selectedAgentId?.let { data.accountById(it) }
        if (account == null) {
            selectedAgentId = null
            return null
        }
        val status = Logic.railStatus(account, now)
        val card = card()
        card.addView(text(account.name, 17f, pal.text, bold = true))
        card.addView(spacer(4))
        card.addView(text(
            Logic.roleLabel(account.role, urdu) + "  ·  " +
                Logic.projectLabel(account.project, urdu) + "  ·  " +
                railStatusLabel(status) +
                if (account.service.isNotBlank()) {
                    "  ·  " + account.service
                } else "",
            13.5f, pal.muted
        ))
        card.addView(spacer(10))
        card.addView(row(
            button(t.openService, primary = true) { openAccount(account) },
            button(t.workspaceTitle) { openWorkspace(account) }
        ))
        card.addView(spacer(6))
        card.addView(row(
            button(t.command) { showCommandDialog(account) },
            button(t.edit) { showAccountDialog(account, null) }
        ))
        return card
    }

    private fun renderDashboard() {
        val now = System.currentTimeMillis()
        val stats = Logic.stats(data, now)

        content.addView(agentRail(now))
        selectedAgentCard(now)?.let { content.addView(it) }
        content.addView(row(
            button(t.missionTitle, primary = true) {
                if (data.accounts.isEmpty()) toast(t.noAccountsTitle)
                else showMissionDialog()
            },
            button(t.handoffTitle) {
                if (data.accounts.isEmpty()) toast(t.noAccountsTitle)
                else showHandoffDialog()
            }
        ))
        content.addView(spacer(12))
        for (banner in undoBanners()) content.addView(banner)
        backupReminderCard()?.let { content.addView(it) }

        content.addView(
            row(
                statBox(stats.totalAccounts, t.totalAccounts, pal.text),
                statBox(stats.onAccounts, t.onAccounts, pal.green),
                statBox(stats.openAccounts, t.openAccounts, pal.green)
            )
        )
        content.addView(spacer(8))
        content.addView(
            row(
                statBox(stats.permissionWaiting, t.permissionWaiting, pal.amber),
                statBox(stats.todayCommands, t.todayCommands, pal.text),
                statBox(stats.creditLowAccounts, t.creditLowCount, pal.red)
            )
        )
        content.addView(spacer(8))
        // Work hisaab in full: today, waiting, running, done today and
        // done in total — the same single-pass numbers as the boxes.
        content.addView(
            text(
                t.pendingShort + ": " + stats.pendingCommands +
                    "   ·   " + t.runningShort + ": " + stats.runningCommands +
                    "   ·   " + t.doneToday + ": " + stats.doneToday +
                    "   ·   " + t.doneTotal + ": " + stats.doneCommands,
                13.5f, pal.muted, gravity = Gravity.CENTER
            )
        )
        content.addView(spacer(12))
        // Per-account counts once for the whole dashboard render: the
        // best card, the credit queue and the account list all share
        // this one map, so no number can disagree with another.
        val counts = Logic.accountCounts(data, now)

        // Best free account, from babar's own manual state only.
        val bestCard = card()
        bestCard.addView(text(t.bestAccountTitle, 16f, pal.text, bold = true))
        val best = Logic.suggestBest(data, now)
        if (best == null) {
            bestCard.addView(spacer(4))
            bestCard.addView(text(t.noBestAccount, 14f, pal.muted))
        } else {
            bestCard.addView(spacer(4))
            bestCard.addView(
                text(
                    best.name + if (best.service.isNotBlank()) "  ·  " + best.service else "",
                    18f, pal.green, bold = true
                )
            )
            // The reason with this account's own exact numbers, so the
            // pick is never a mystery: open, credit OK, work running,
            // work given today.
            val bestCounts = counts[best.id]
            bestCard.addView(
                text(
                    t.stateOpen + "  ·  " + t.creditOkMark +
                        "  ·  " + t.runningShort + ": " +
                        (bestCounts?.running ?: 0) +
                        "  ·  " + t.pendingShort + ": " +
                        (bestCounts?.pending ?: 0) +
                        "  ·  " + t.todayCommands + ": " +
                        (bestCounts?.today ?: 0),
                    14f, pal.green, bold = true
                )
            )
            bestCard.addView(spacer(4))
            bestCard.addView(text(t.bestAccountWhy, 13f, pal.muted))
            bestCard.addView(spacer(8))
            bestCard.addView(row(
                button(t.giveCommand, primary = true) { showCommandDialog(best) },
                button(t.openService) { openAccount(best) }
            ))
        }
        content.addView(bestCard)

        // Credit-low queue, soonest return first. Only shown when a
        // mark is actually standing, so a clean dashboard stays short.
        val creditQueue = Logic.creditLowQueue(data, now)
        if (creditQueue.isNotEmpty()) {
            val queueCard = card()
            queueCard.addView(text(t.creditQueueTitle, 16f, pal.text, bold = true))
            for (account in creditQueue.take(Logic.MAX_SERVICE_ROWS)) {
                queueCard.addView(spacer(8))
                val minutes = Logic.creditMinutesLeft(account, now)
                val whenText = if (minutes != null) {
                    t.creditBackAt + ": " + formatTime(account.creditResetAt) +
                        "  (" + creditLeftLabel(minutes) + " " + t.creditLeft + ")"
                } else {
                    t.creditNoTime
                }
                queueCard.addView(
                    text(
                        account.name +
                            if (account.service.isNotBlank()) {
                                "  ·  " + account.service
                            } else "",
                        15f, pal.text, bold = true
                    )
                )
                queueCard.addView(text(whenText, 13.5f, pal.red))
                queueCard.addView(spacer(6))
                queueCard.addView(row(
                    button(t.creditOkMark, primary = true) {
                        // One tap clears the mark; marking again is the
                        // same one tap on the account card, so a mistaken
                        // tap is easy to undo. Activity keeps the record.
                        account.creditLow = false
                        account.creditResetAt = 0L
                        actFor(
                            account, AllTexts.urdu.actCreditLow,
                            AllTexts.english.actCreditLow, ActivityKind.CREDIT
                        )
                        val saved = save(); render()
                        if (saved) toast(t.creditOkDone)
                    },
                    button(t.openService) { openAccount(account) }
                ))
            }
            if (creditQueue.size > Logic.MAX_SERVICE_ROWS) {
                queueCard.addView(spacer(8))
                queueCard.addView(
                    text(
                        t.moreAccounts + " " +
                            (creditQueue.size - Logic.MAX_SERVICE_ROWS),
                        13.5f, pal.muted
                    )
                )
            }
            content.addView(queueCard)
        }

        // Service-wise hisaab. Tapping a service filters the account
        // list below to that service; search and the state filters
        // keep working on top of it, exactly as before.
        if (data.accounts.isNotEmpty()) {
            val summaries = Logic.serviceSummaries(data, now)
            val serviceCard = card()
            serviceCard.addView(
                text(t.serviceSummaryTitle, 16f, pal.text, bold = true)
            )
            serviceCard.addView(spacer(4))
            serviceCard.addView(text(t.serviceSummaryHint, 13f, pal.muted))
            for (summary in summaries.take(Logic.MAX_SERVICE_ROWS)) {
                serviceCard.addView(spacer(8))
                val selected = serviceFilter == summary.key
                val displayName =
                    if (summary.key.isEmpty()) t.noService else summary.name
                val line = displayName + "  ·  " + t.total + ": " +
                    summary.total + "  ·  " + t.on + ": " + summary.on +
                    "  ·  " + t.filterOpen + ": " + summary.open +
                    "  ·  " + t.permissionWaiting + ": " + summary.permission +
                    "  ·  " + t.creditLowCount + ": " + summary.creditLow +
                    "  ·  " + t.todayCommands + ": " + summary.todayCommands
                serviceCard.addView(
                    button(line, primary = selected) {
                        serviceFilter =
                            if (selected) null else summary.key
                        dashboardShown = Logic.PAGE_SIZE
                        render()
                    }.apply {
                        // Counts wrap to a second line on a 360px phone
                        // instead of shrinking or cutting the numbers.
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    }
                )
            }
            if (summaries.size > Logic.MAX_SERVICE_ROWS) {
                val rest = summaries.drop(Logic.MAX_SERVICE_ROWS)
                serviceCard.addView(spacer(8))
                serviceCard.addView(
                    text(
                        t.moreServices + " " + rest.size + "  ·  " +
                            t.totalAccounts + ": " +
                            rest.sumOf { it.total },
                        13.5f, pal.muted
                    )
                )
            }
            if (serviceFilter != null) {
                serviceCard.addView(spacer(8))
                serviceCard.addView(button(t.allServices) {
                    serviceFilter = null
                    dashboardShown = Logic.PAGE_SIZE
                    render()
                })
            }
            content.addView(serviceCard)
        }

        content.addView(row(
            button("+ " + t.addAccount, primary = true) { showAccountDialog(null, null) },
            button("+ " + t.addCommand) {
                if (data.accounts.isEmpty()) toast(t.noAccountsTitle) else showCommandDialog(null)
            }
        ))
        content.addView(spacer(8))
        content.addView(button("+ " + t.bulkAdd) { showBulkAddDialog() })
        content.addView(spacer(8))
        content.addView(button(t.bulkTasks, primary = true) {
            if (data.accounts.isEmpty()) toast(t.noAccountsTitle) else showBulkTasksDialog()
        })
        content.addView(spacer(12))

        if (data.accounts.isEmpty()) {
            val empty = card()
            empty.addView(text(t.noAccountsTitle, 17f, pal.text, bold = true))
            empty.addView(spacer(4))
            empty.addView(text(t.noAccountsBody, 14f, pal.muted))
            empty.addView(spacer(10))
            empty.addView(text(t.quickAdd, 14f, pal.text, bold = true))
            empty.addView(spacer(6))
            val presets = Services.presets.take(4)
            empty.addView(row(
                button(presets[0].name) { showAccountDialog(null, presets[0].name) },
                button(presets[1].name) { showAccountDialog(null, presets[1].name) }
            ))
            empty.addView(spacer(6))
            empty.addView(row(
                button(presets[2].name) { showAccountDialog(null, presets[2].name) },
                button(presets[3].name) { showAccountDialog(null, presets[3].name) }
            ))
            content.addView(empty)
        } else {
            val searchBox = EditText(this).apply {
                hint = t.searchHint
                setText(search)
                setSelection(search.length)
                textSize = 15f
                setTextColor(pal.text)
                setHintTextColor(pal.muted)
                background = rounded(pal.card, pal.cardEdge)
                minHeight = dp(48)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                inputType = InputType.TYPE_CLASS_TEXT
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            activeSearchBox = searchBox
            content.addView(searchBox)
            content.addView(spacer(8))

            // Two rows (3 + 2): five in one row squeezed each button to
            // about 62dp and labels broke unevenly; a hidden scrolling
            // row would make a filter easy to forget.
            val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val filterRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            content.addView(filterRow)
            content.addView(spacer(6))
            content.addView(filterRow2)
            var filterCount = 0
            fun addFilter(label: String, value: Filter) {
                val selected = filter == value
                val b = Button(this).apply {
                    text = label
                    textSize = 13f
                    isAllCaps = false
                    minHeight = dp(48)
                    minWidth = 0
                    minimumWidth = 0
                    setPadding(dp(2), dp(4), dp(2), dp(4))
                    background = rounded(if (selected) pal.accent else pal.chipBg, pal.cardEdge, 20)
                    setTextColor(if (selected) pal.onAccent else pal.text)
                    setOnClickListener {
                        filter = value
                        dashboardShown = Logic.PAGE_SIZE
                        render()
                    }
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.marginEnd = if (filterCount == 2 || filterCount == 4) 0 else dp(5)
                if (filterCount < 3) filterRow.addView(b, lp)
                else filterRow2.addView(b, lp)
                filterCount++
            }
            addFilter(t.filterAll, Filter.ALL)
            addFilter(t.filterOn, Filter.ON)
            addFilter(t.filterOpen, Filter.OPEN)
            addFilter(t.filterPermission, Filter.PERMISSION)
            addFilter(t.filterCreditLow, Filter.CREDIT_LOW)
            content.addView(spacer(10))

            val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            content.addView(listBox)
            // Search/sort keys are worked out once for this render;
            // each search keystroke only filters the ready rows and
            // builds one page of cards.
            val rows = data.accounts.map { account ->
                AccountRow(
                    account, account.name.lowercase(),
                    account.service.lowercase(), Logic.naturalNameKey(account.name),
                    Logic.serviceKey(account.service)
                )
            }.sortedWith(
                compareByDescending<AccountRow> { it.account.isOn }
                    .thenBy {
                        when (it.account.state) {
                            AccountState.OPEN -> 0
                            AccountState.PERMISSION -> 1
                            AccountState.CLOSED -> 2
                        }
                    }
                    .thenBy { it.sortKey }
            )
            fun fillList() {
                listBox.removeAllViews()
                val q = Logic.normalizedQuery(search)
                val shown = rows.filter { row ->
                    val account = row.account
                    val matchesFilter = when (filter) {
                        Filter.ALL -> true
                        Filter.ON -> account.isOn
                        Filter.OPEN -> account.isOn && account.state == AccountState.OPEN
                        Filter.PERMISSION -> account.isOn && account.state == AccountState.PERMISSION
                        Filter.CREDIT_LOW -> Logic.isCreditLow(account, now)
                    }
                    val matchesSearch = q.isEmpty() ||
                        row.nameLower.contains(q) || row.serviceLower.contains(q)
                    val matchesService = serviceFilter == null ||
                        row.serviceKey == serviceFilter
                    matchesFilter && matchesSearch && matchesService
                }
                if (shown.isEmpty()) {
                    listBox.addView(text(t.noMatch, 14f, pal.muted))
                    return
                }
                val window = Logic.pageWindow(shown.size, dashboardShown)
                dashboardShown = window.shown
                for (row in shown.take(window.shown)) {
                    listBox.addView(
                        accountCard(row.account, counts[row.account.id], now)
                    )
                }
                if (window.hasMore) {
                    listBox.addView(showMoreButton(window.shown, window.total) {
                        dashboardShown =
                            Logic.nextPageShown(dashboardShown, window.total)
                        fillList()
                    })
                }
            }
            fillList()
            searchBox.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    search = s?.toString() ?: ""
                    dashboardShown = Logic.PAGE_SIZE
                    fillList()
                }
            })
        }

        content.addView(spacer(6))
        content.addView(text(t.recentActivity, 16f, pal.text, bold = true))
        content.addView(spacer(6))
        if (data.activity.isEmpty()) {
            content.addView(text(t.noActivity, 14f, pal.muted))
        } else {
            val recent = card()
            for (item in Logic.activityFeed(data, null).take(5)) {
                recent.addView(text(if (urdu) item.urdu else item.english, 14f, pal.text))
                recent.addView(text(
                    kindLabel(item.kind) + "  ·  " +
                        Logic.projectLabel(item.project, urdu) + "  ·  " +
                        formatTime(item.at),
                    12f, pal.muted
                ))
                recent.addView(spacer(6))
            }
            content.addView(recent)
        }
    }

    /** "2 گھنٹہ 15 منٹ" / "2h 15m" — one wording for card and queue. */
    private fun creditLeftLabel(minutes: Long): String =
        if (urdu) {
            if (minutes >= 60) {
                (minutes / 60).toString() + " گھنٹہ " +
                    (minutes % 60).toString() + " منٹ"
            } else {
                minutes.toString() + " منٹ"
            }
        } else if (minutes >= 60) {
            (minutes / 60).toString() + "h " + (minutes % 60).toString() + "m"
        } else {
            minutes.toString() + "m"
        }

    private fun accountCard(
        account: Account, counts: Logic.AccountCounts?, now: Long
    ): LinearLayout {
        val card = card()

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(text(account.name, 17f, pal.text, bold = true))
        if (account.service.isNotBlank()) {
            titleBox.addView(text(account.service, 13f, pal.muted))
        }
        titleRow.addView(
            titleBox,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val toggle = Switch(this).apply {
            minHeight = dp(48)
            isChecked = account.isOn
            text = if (account.isOn) t.on else t.off
            textSize = 13f
            setTextColor(if (account.isOn) pal.green else pal.muted)
            thumbTintList = ColorStateList.valueOf(
                if (account.isOn) pal.accent else pal.muted
            )
            trackTintList = ColorStateList.valueOf(pal.chipBg)
        }
        toggle.setOnCheckedChangeListener { _, checked ->
            account.isOn = checked
            actFor(
                account,
                AllTexts.urdu.actOnOff + " (" + (if (checked) AllTexts.urdu.on else AllTexts.urdu.off) + ")",
                AllTexts.english.actOnOff + " (" + (if (checked) AllTexts.english.on else AllTexts.english.off) + ")"
            )
            save(); render()
        }
        titleRow.addView(toggle)
        card.addView(titleRow)
        card.addView(spacer(6))

        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipRow.addView(chip(stateLabel(account.state), stateColor(account.state)))
        val creditLowNow = Logic.isCreditLow(account, now)
        if (creditLowNow) {
            chipRow.addView(spacer(6).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), 1)
            })
            chipRow.addView(chip(t.creditLowBadge, pal.red))
        }
        card.addView(chipRow)
        card.addView(spacer(6))
        val armyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        armyRow.addView(chip(Logic.roleLabel(account.role, urdu), pal.text))
        armyRow.addView(spacer(6).apply {
            layoutParams = LinearLayout.LayoutParams(dp(6), 1)
        })
        armyRow.addView(
            chip(Logic.projectLabel(account.project, urdu), pal.muted)
        )
        card.addView(armyRow)
        // Proxy mark (v1.32): a proxy account is visible at a
        // glance, with its last test result and time under it.
        val proxySetting = Logic.proxySettingOf(account)
        if (proxySetting != null) {
            card.addView(spacer(6))
            val proxyRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            proxyRow.addView(
                chip(
                    t.proxyCardLabel + " " +
                        Logic.proxyDisplay(proxySetting),
                    pal.amber
                ).apply {
                    // A long proxy host wraps inside the card on a
                    // 360px screen instead of pushing off the edge.
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                }
            )
            card.addView(proxyRow)
            card.addView(spacer(4))
            card.addView(
                text(
                    proxyTestLine(account), 13.5f,
                    if (account.proxyTestAt > 0L && account.proxyTestOk) {
                        pal.green
                    } else {
                        pal.muted
                    }
                )
            )
        } else if (Logic.proxySettingInvalid(account)) {
            card.addView(spacer(6))
            card.addView(
                text(t.proxyBlockedInvalid, 13.5f, pal.red)
            )
        }
        card.addView(spacer(6))

        val last = counts?.lastAt
        // Per-account work hisaab: today, waiting, running, total.
        card.addView(
            text(
                t.todayCommands + ": " + (counts?.today ?: 0) +
                    "   ·   " + t.pendingShort + ": " + (counts?.pending ?: 0) +
                    "   ·   " + t.runningShort + ": " + (counts?.running ?: 0) +
                    "   ·   " + t.total + ": " + (counts?.total ?: 0),
                13.5f, pal.muted
            )
        )
        card.addView(
            text(
                t.lastCommand + ": " + if (last == null) t.never else formatTime(last),
                13.5f, pal.muted
            )
        )
        if (account.lastOpenedAt > 0L) {
            card.addView(
                text(
                    t.lastOpened + ": " + formatTime(account.lastOpenedAt),
                    13.5f, pal.muted
                )
            )
        }
        if (account.stateSince > 0L) {
            card.addView(
                text(
                    t.stateSince + ": " + formatTime(account.stateSince),
                    13.5f, pal.muted
                )
            )
        }
        if (account.creditNote.isNotBlank()) {
            card.addView(spacer(4))
            card.addView(text(t.creditNoteLabel + ": " + account.creditNote, 13.5f, pal.amber))
        }
        val creditMinutes = Logic.creditMinutesLeft(account, now)
        if (creditLowNow && creditMinutes != null) {
            card.addView(spacer(4))
            card.addView(
                text(
                    t.creditBackAt + ": " + formatTime(account.creditResetAt) +
                        "  (" + creditLeftLabel(creditMinutes) + " " +
                        t.creditLeft + ")",
                    13.5f, pal.red
                )
            )
        }
        card.addView(spacer(10))
        card.addView(row(
            button(t.openService, primary = true) { openAccount(account) },
            button(t.workspaceTitle) { openWorkspace(account) },
            button(t.command) { showCommandDialog(account) }
        ))
        if (proxySetting != null) {
            card.addView(spacer(6))
            card.addView(row(
                button(t.proxyTest) {
                    runProxyTest(account, proxySetting) { render() }
                }
            ))
        }
        card.addView(spacer(6))
        card.addView(row(
            button(t.changeState) { showStateDialog(account) },
            button(t.edit) { showAccountDialog(account, null) }
        ))
        card.addView(spacer(6))
        card.addView(row(
            button(if (creditLowNow) t.creditOkMark else t.creditLowMark, danger = creditLowNow) {
                if (creditLowNow) {
                    account.creditLow = false
                    account.creditResetAt = 0L
                    actFor(account, AllTexts.urdu.actCreditLow, AllTexts.english.actCreditLow, ActivityKind.CREDIT)
                    val saved = save(); render()
                    if (saved) toast(t.creditOkDone)
                } else {
                    showCreditResetDialog(account)
                }
            },
            button(t.delete, danger = true) { confirmDeleteAccount(account) }
        ))
        return card
    }

    /** Accounts whose proxy test is running; a second tap does nothing. */
    private val proxyTestingIds = mutableSetOf<String>()

    /** Last proxy test in words for the card; honest when untested. */
    private fun proxyTestLine(account: Account): String = when {
        account.proxyTestAt <= 0L -> t.proxyTestNever
        account.proxyTestOk -> t.proxyLastTest + " " +
            formatTime(account.proxyTestAt) + " · " +
            t.proxyTestOk + " " + account.proxyTestMs + " ms"
        else -> t.proxyLastTest + " " +
            formatTime(account.proxyTestAt) + " · " + t.proxyTestFailed
    }

    /**
     * Runs one proxy socket test on a worker thread and stores the
     * result and time on the account (phone copy only). Double-tap
     * guard: while a test for this account runs, taps do nothing.
     */
    private fun runProxyTest(
        account: Account, setting: Logic.ProxySetting,
        onDone: (Logic.ProxyTestResult) -> Unit
    ) {
        if (!proxyTestingIds.add(account.id)) return
        toast(t.proxyTesting)
        Thread {
            val result = Logic.testProxySocket(setting)
            runOnUiThread {
                proxyTestingIds.remove(account.id)
                // The account may have been edited while testing;
                // only store the result for the setting it tested.
                if (Logic.proxySettingOf(account) == setting) {
                    account.proxyTestAt = System.currentTimeMillis()
                    account.proxyTestOk = result.ok
                    account.proxyTestMs = result.millis
                    save()
                }
                toast(
                    when {
                        result.ok -> t.proxyTestOk + " " +
                            result.millis + " ms"
                        result.authRequired -> t.proxyTestAuth
                        else -> t.proxyTestFailed
                    }
                )
                onDone(result)
            }
        }.start()
    }

    private fun openAccount(account: Account, showToast: Boolean = true): Boolean {
        val url = Logic.openUrlFor(account)
        if (url == null) {
            if (showToast) toast(t.noLink)
            return false
        }
        // A known service pointing at a different website may be a
        // look-alike login page: warn with the real host, open only on yes.
        if (Logic.isForeignPresetLink(account)) {
            dialogBuilder()
                .setTitle(t.foreignLinkTitle)
                .setMessage(t.foreignLinkBody + "\n" + (Logic.hostOf(url) ?: url))
                .setPositiveButton(t.openAnyway) { _, _ -> doOpen(account, url, showToast) }
                .setNegativeButton(t.cancel, null)
                .show()
            return true
        }
        return doOpen(account, url, showToast)
    }

    private fun doOpen(account: Account, url: String, showToast: Boolean): Boolean {
        // Double-tap guard: a second tap on the same account within a
        // moment must not launch the browser twice or write the
        // activity twice. Coming back and opening again still works.
        val nowMs = System.currentTimeMillis()
        if (lastOpenAccountId == account.id && nowMs - lastOpenAtMs < 1200L) {
            return true
        }
        lastOpenAccountId = account.id
        lastOpenAtMs = nowMs
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            account.lastOpenedAt = System.currentTimeMillis()
            actFor(account, AllTexts.urdu.actOpened, AllTexts.english.actOpened)
            save()
            if (showToast) toast(t.openedNote)
            true
        } catch (e: Exception) {
            // A failed open never blocks the next try.
            lastOpenAccountId = null
            lastOpenAtMs = 0L
            if (showToast) toast(t.cannotOpen)
            false
        }
    }

    /** Mark credit low and optionally pick when it comes back; the mark then clears itself. */
    private fun showCreditResetDialog(account: Account) {
        val now = System.currentTimeMillis()
        val labels = arrayOf(
            t.creditResetNone, t.creditReset1h, t.creditReset3h,
            t.creditResetTonight, t.creditResetTomorrow
        )
        val resetTimes = longArrayOf(
            0L,
            now + 60L * 60 * 1000,
            now + 3L * 60 * 60 * 1000,
            Logic.tonightResetAt(now),
            Logic.tomorrowMorningResetAt(now)
        )
        dialogBuilder()
            .setTitle(account.name + " — " + t.creditResetTitle)
            .setItems(labels) { _, which ->
                account.creditLow = true
                account.creditResetAt = resetTimes[which]
                actFor(account, AllTexts.urdu.actCreditLow, AllTexts.english.actCreditLow, ActivityKind.CREDIT)
                save(); render()
            }
            .setNegativeButton(t.cancel, null)
            .show()
    }

    private fun showStateDialog(account: Account) {
        val states = listOf(AccountState.OPEN, AccountState.PERMISSION, AccountState.CLOSED)
        val labels = states.map { stateLabel(it) }.toTypedArray()
        dialogBuilder()
            .setTitle(account.name + " — " + t.state)
            .setSingleChoiceItems(labels, states.indexOf(account.state)) { dialog, which ->
                dialog.dismiss()
                if (account.state != states[which]) {
                    account.stateSince = System.currentTimeMillis()
                }
                account.state = states[which]
                actFor(
                    account,
                    AllTexts.urdu.actStateChanged + " (" +
                        (when (account.state) {
                            AccountState.OPEN -> AllTexts.urdu.stateOpen
                            AccountState.CLOSED -> AllTexts.urdu.stateClosed
                            AccountState.PERMISSION -> AllTexts.urdu.statePermission
                        }) + ")",
                    AllTexts.english.actStateChanged + " (" +
                        (when (account.state) {
                            AccountState.OPEN -> AllTexts.english.stateOpen
                            AccountState.CLOSED -> AllTexts.english.stateClosed
                            AccountState.PERMISSION -> AllTexts.english.statePermission
                        }) + ")"
                )
                save(); render()
            }
            .setNegativeButton(t.cancel, null)
            .show()
    }

    private fun confirmDeleteAccount(account: Account) {
        dialogBuilder()
            .setTitle(t.deleteAccountTitle)
            .setMessage(account.name + "\n" + t.deleteAccountBody)
            .setPositiveButton(t.delete) { _, _ ->
                // Undo copy first: if it cannot be saved, do not delete.
                undoCache.remove("deleted_account_undo")
                val slotOk = prefs().edit()
                    .putString(
                        "deleted_account_undo",
                        Store.deletedAccountJson(
                            data, account, System.currentTimeMillis()
                        )
                    )
                    .putLong("deleted_account_at", System.currentTimeMillis())
                    .commit()
                if (!slotOk) {
                    toast(t.saveFailed)
                } else {
                    Logic.removeAccount(data, account.id)
                    actFor(
                        account, AllTexts.urdu.actAccountDeleted,
                        AllTexts.english.actAccountDeleted
                    )
                    val saved = save(); render()
                    if (saved) toast(t.accountDeleted)
                }
            }
            .setNegativeButton(t.cancel, null)
            .show()
    }

    // ---------- account form ----------

    private fun formField(label: String, hint: String, value: String, multi: Boolean = false): Pair<LinearLayout, EditText> {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(text(label, 14f, pal.text, bold = true))
        val field = EditText(this).apply {
            this.hint = hint
            setText(value)
            textSize = 15f
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            background = rounded(pal.card, pal.cardEdge)
            minHeight = dp(48)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = if (multi) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            } else {
                InputType.TYPE_CLASS_TEXT
            }
            if (multi) minLines = 3
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        box.addView(field)
        box.addView(spacer(10))
        return Pair(box, field)
    }

    private fun spinnerOf(
        labels: List<String>, selected: Int, wrap: Boolean = false
    ): Spinner {
        val spinner = Spinner(this)
        // Own item views in app colours always: the system layout takes
        // its text colour from the phone theme, so a light app theme on
        // a dark phone could hide the label on the white card. Long
        // labels wrap instead of clipping.
        val adapter = object : ArrayAdapter<String>(
            this, android.R.layout.simple_spinner_item, labels
        ) {
            override fun getView(
                position: Int, convertView: View?, parent: ViewGroup
            ): View = labelView(position, convertView, false)

            override fun getDropDownView(
                position: Int, convertView: View?, parent: ViewGroup
            ): View = labelView(position, convertView, true)

            private fun labelView(
                position: Int, convertView: View?, dropdown: Boolean
            ): View {
                val view = (convertView as? TextView) ?: TextView(context)
                view.text = getItem(position)
                view.textSize = 15f
                view.setTextColor(if (spinner.isEnabled) pal.text else pal.muted)
                view.setBackgroundColor(pal.card)
                view.ellipsize = TextUtils.TruncateAt.END
                view.minHeight = dp(48)
                view.gravity = Gravity.CENTER_VERTICAL
                view.setPadding(dp(10), dp(10), dp(10), dp(10))
                view.maxLines = if (wrap || dropdown) 2 else 1
                return view
            }
        }
        spinner.adapter = adapter
        if (selected in labels.indices) spinner.setSelection(selected)
        spinner.background = rounded(pal.card, pal.cardEdge)
        spinner.minimumHeight = dp(48)
        spinner.setPadding(dp(8), 0, dp(8), 0)
        spinner.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        return spinner
    }

    private fun showAccountDialog(existing: Account?, presetService: String?) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(6))
            setBackgroundColor(pal.bg)
            layoutDirection = if (urdu) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val startService = existing?.service ?: presetService ?: Services.presets[0].name
        val presetNames = Services.presets.map { it.name } + t.customService
        val startIndex = Services.presets.indexOfFirst {
            it.name.equals(startService, ignoreCase = true)
        }.let { if (it >= 0) it else presetNames.size - 1 }

        val (nameBox, nameField) = formField(
            t.accountName, t.accountNameHint,
            existing?.name ?: Logic.nextAccountName(
                presetService ?: Services.presets[0].name,
                data.accounts.map { it.name }
            )
        )
        form.addView(nameBox)

        form.addView(text(t.service, 14f, pal.text, bold = true))
        val serviceSpinner = spinnerOf(presetNames, startIndex)
        form.addView(serviceSpinner)
        form.addView(spacer(10))

        val (customBox, customField) = formField(
            t.customService, t.customServiceHint,
            if (startIndex == presetNames.size - 1) startService else ""
        )
        customBox.visibility =
            if (startIndex == presetNames.size - 1) View.VISIBLE else View.GONE
        form.addView(customBox)

        val startUrl = existing?.url ?: Services.presetFor(startService)?.url ?: ""
        val (urlBox, urlField) = formField(t.serviceLink, t.serviceLinkHint, startUrl)
        urlField.textDirection = View.TEXT_DIRECTION_LTR
        form.addView(urlBox)

        var firstCallback = true
        serviceSpinner.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long
                ) {
                    // Android fires this once on layout; ignore it so an edit
                    // never silently refills a link babar left empty.
                    if (firstCallback) {
                        firstCallback = false
                        return
                    }
                    customBox.visibility =
                        if (pos >= Services.presets.size) View.VISIBLE else View.GONE
                    if (pos < Services.presets.size) {
                        val preset = Services.presets[pos]
                        val current = urlField.text.toString().trim()
                        val isPresetUrl = Services.presets.any { it.url == current }
                        if (current.isEmpty() || isPresetUrl) urlField.setText(preset.url)
                        val currentName = nameField.text.toString().trim()
                        val isAutoName = currentName.isBlank() ||
                            Services.presets.any { p ->
                                currentName.matches(
                                    Regex("(?i)" + Regex.escape(p.name) + " \\d+")
                                )
                            }
                        if (isAutoName && currentName != existing?.name) {
                            nameField.setText(
                                Logic.nextAccountName(
                                    preset.name,
                                    data.accounts
                                        .filter { it.id != existing?.id }
                                        .map { it.name }
                                )
                            )
                        }
                    }
                }

                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }

        val (creditBox, creditField) = formField(
            t.creditNoteLabel, t.creditNoteHint, existing?.creditNote ?: "", multi = true
        )
        form.addView(creditBox)

        val creditLowCheck = CheckBox(this).apply {
            text = t.creditLowCheck
            textSize = 14f
            setTextColor(pal.text)
            minHeight = dp(48)
            buttonTintList = ColorStateList.valueOf(pal.accent)
            isChecked = existing?.let { Logic.isCreditLow(it, System.currentTimeMillis()) } ?: false
        }
        form.addView(creditLowCheck)
        // Credit return time can be set/changed right here in the form.
        form.addView(spacer(6))
        form.addView(text(t.creditBackAt, 14f, pal.text, bold = true))
        val keepReset = existing != null &&
            existing.creditResetAt > System.currentTimeMillis()
        val resetLabels = mutableListOf<String>()
        if (keepReset) {
            resetLabels.add(
                t.creditResetKeep + " (" + formatTime(existing!!.creditResetAt) + ")"
            )
        }
        resetLabels.addAll(
            listOf(
                t.creditResetNone, t.creditReset1h, t.creditReset3h,
                t.creditResetTonight, t.creditResetTomorrow
            )
        )
        val creditResetSpinner = spinnerOf(resetLabels, 0)
        creditResetSpinner.isEnabled = creditLowCheck.isChecked
        creditLowCheck.setOnCheckedChangeListener { _, checked ->
            creditResetSpinner.isEnabled = checked
        }
        form.addView(creditResetSpinner)
        form.addView(spacer(8))
        val onCheck = CheckBox(this).apply {
            text = t.accountOnCheck
            textSize = 14f
            setTextColor(pal.text)
            minHeight = dp(48)
            buttonTintList = ColorStateList.valueOf(pal.accent)
            isChecked = existing?.isOn ?: true
        }
        form.addView(onCheck)
        form.addView(spacer(8))

        form.addView(text(t.state, 14f, pal.text, bold = true))
        val states = listOf(AccountState.OPEN, AccountState.PERMISSION, AccountState.CLOSED)
        val stateSpinner = spinnerOf(
            states.map { stateLabel(it) },
            states.indexOf(existing?.state ?: AccountState.CLOSED)
        )
        form.addView(stateSpinner)
        form.addView(spacer(10))
        // Army role and project (v1.20). Old accounts open with the
        // safe defaults (ISP role, General project) until changed.
        form.addView(text(t.agentRole, 14f, pal.text, bold = true))
        val rolePick = roleSpinner(existing?.role ?: AgentRole.ISP)
        form.addView(rolePick)
        form.addView(spacer(10))
        form.addView(text(t.project, 14f, pal.text, bold = true))
        val projectPick = projectSpinner(existing?.project ?: ProjectKind.GENERAL)
        form.addView(projectPick)
        form.addView(spacer(14))

        // Per-account proxy (v1.32), optional. Type, host and port
        // only — there is no password field, by design. The note
        // says plainly that a password proxy cannot work here.
        form.addView(text(t.proxyTitle, 14f, pal.text, bold = true))
        val proxyTypes = listOf(
            ProxyType.NONE, ProxyType.HTTP, ProxyType.SOCKS
        )
        val proxyPick = spinnerOf(
            listOf(t.proxyNone, "HTTP", "SOCKS"),
            proxyTypes.indexOf(existing?.proxyType ?: ProxyType.NONE)
                .coerceAtLeast(0)
        )
        form.addView(proxyPick)
        form.addView(spacer(8))
        val (proxyHostBox, proxyHostField) = formField(
            t.proxyHost, t.proxyHostHint, existing?.proxyHost ?: ""
        )
        proxyHostField.textDirection = View.TEXT_DIRECTION_LTR
        form.addView(proxyHostBox)
        val (proxyPortBox, proxyPortField) = formField(
            t.proxyPort, t.proxyPortHint,
            if ((existing?.proxyPort ?: 0) > 0) {
                existing!!.proxyPort.toString()
            } else {
                ""
            }
        )
        proxyPortField.textDirection = View.TEXT_DIRECTION_LTR
        proxyPortField.inputType = InputType.TYPE_CLASS_NUMBER
        form.addView(proxyPortBox)
        form.addView(text(t.proxyNote, 13f, pal.muted))
        form.addView(spacer(8))
        val proxyTestResult = text("", 13.5f, pal.muted)
        // A test run inside the form is kept here and stored on
        // the account at Save, only if the setting still matches
        // what was tested.
        var pendingProxyTest: Pair<Logic.ProxySetting, Logic.ProxyTestResult>? =
            null
        var formProxyTesting = false
        val proxyTestButton = button(t.proxyTest) {
            if (formProxyTesting) return@button
            val check = Logic.validateProxy(
                proxyTypes[proxyPick.selectedItemPosition],
                proxyHostField.text.toString(),
                proxyPortField.text.toString()
            )
            val setting = check.setting
            if (setting == null || !setting.isProxy) {
                toast(
                    when (check.problem) {
                        Logic.ProxyProblem.HOST_EMPTY -> t.proxyHostEmpty
                        Logic.ProxyProblem.HOST_INVALID -> t.proxyHostInvalid
                        Logic.ProxyProblem.PORT_INVALID -> t.proxyPortInvalid
                        null -> t.proxyNone
                    }
                )
                return@button
            }
            formProxyTesting = true
            proxyTestResult.text = t.proxyTesting
            Thread {
                val result = Logic.testProxySocket(setting)
                runOnUiThread {
                    formProxyTesting = false
                    pendingProxyTest = setting to result
                    proxyTestResult.text = when {
                        result.ok -> t.proxyTestOk + " " +
                            result.millis + " ms"
                        result.authRequired -> t.proxyTestAuth
                        else -> t.proxyTestFailed
                    }
                    proxyTestResult.setTextColor(
                        if (result.ok) pal.green else pal.red
                    )
                }
            }.start()
        }
        form.addView(proxyTestButton)
        form.addView(spacer(6))
        form.addView(proxyTestResult)
        form.addView(spacer(6))
        // Clear with confirmation and feedback; Save keeps it.
        form.addView(button(t.proxyClear, danger = true) {
            val hasProxy =
                proxyTypes[proxyPick.selectedItemPosition] !=
                    ProxyType.NONE ||
                    proxyHostField.text.isNotBlank() ||
                    proxyPortField.text.isNotBlank()
            if (!hasProxy) {
                toast(t.proxyNone)
                return@button
            }
            dialogBuilder()
                .setTitle(t.proxyClearTitle)
                .setMessage(t.proxyClearBody)
                .setPositiveButton(t.proxyClear) { _, _ ->
                    proxyPick.setSelection(0)
                    proxyHostField.setText("")
                    proxyPortField.setText("")
                    pendingProxyTest = null
                    proxyTestResult.text = ""
                    toast(t.proxyCleared)
                }
                .setNegativeButton(t.cancel, null)
                .show()
        })

        val scroll = ScrollView(this).apply { addView(form) }
        val dialog = dialogBuilder()
            .setTitle(if (existing == null) t.addAccount else t.edit + " — " + existing.name)
            .setView(scroll)
            .setPositiveButton(t.save, null)
            .setNegativeButton(t.cancel, null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = nameField.text.toString().trim()
            if (!Logic.isValidAccountName(name)) {
                toast(t.nameRequired)
                return@setOnClickListener
            }
            val duplicate = data.accounts.any { other ->
                other.id != existing?.id &&
                    Logic.nameKey(other.name) == Logic.nameKey(name)
            }
            if (duplicate) {
                toast(t.nameTaken)
                return@setOnClickListener
            }
            val url = Logic.normalizeUrl(urlField.text.toString())
            if (url == null) {
                toast(t.linkInvalid)
                return@setOnClickListener
            }
            val chosen = serviceSpinner.selectedItemPosition
            val typedService = if (chosen < Services.presets.size) {
                Services.presets[chosen].name
            } else {
                customField.text.toString().trim()
            }
            if (typedService.isEmpty()) {
                toast(t.customRequired)
                return@setOnClickListener
            }
            // "claude" typed by hand becomes the preset's own name "Claude".
            val service = Services.presetFor(typedService)?.name ?: typedService
            // Length limits, grandfather rule: an already-longer stored
            // value may be saved unchanged or shortened, never lengthened,
            // and nothing is silently cut. The dialog stays open with the
            // typed text exactly as written.
            val creditNote = creditField.text.toString().trim()
            when {
                Logic.fieldTooLong(Logic.FieldKind.NAME, name, existing?.name) -> {
                    fieldTooLongToast(t.accountName, Logic.FieldKind.NAME)
                    return@setOnClickListener
                }
                Logic.fieldTooLong(
                    Logic.FieldKind.SERVICE, service, existing?.service
                ) -> {
                    fieldTooLongToast(t.service, Logic.FieldKind.SERVICE)
                    return@setOnClickListener
                }
                Logic.fieldTooLong(Logic.FieldKind.LINK, url, existing?.url) -> {
                    fieldTooLongToast(t.serviceLink, Logic.FieldKind.LINK)
                    return@setOnClickListener
                }
                Logic.fieldTooLong(
                    Logic.FieldKind.CREDIT_NOTE, creditNote, existing?.creditNote
                ) -> {
                    fieldTooLongToast(
                        t.creditNoteLabel, Logic.FieldKind.CREDIT_NOTE
                    )
                    return@setOnClickListener
                }
            }
            val proxyCheck = Logic.validateProxy(
                proxyTypes[proxyPick.selectedItemPosition],
                proxyHostField.text.toString(),
                proxyPortField.text.toString()
            )
            val chosenProxy = proxyCheck.setting
            if (chosenProxy == null) {
                toast(
                    when (proxyCheck.problem) {
                        Logic.ProxyProblem.HOST_EMPTY -> t.proxyHostEmpty
                        Logic.ProxyProblem.HOST_INVALID -> t.proxyHostInvalid
                        else -> t.proxyPortInvalid
                    }
                )
                return@setOnClickListener
            }
            if (existing == null) {
                // Only a NEW account can be stopped by the limits;
                // editing an existing one always works.
                if (Logic.remainingAccounts(data.accounts.size) < 1) {
                    toast(
                        t.accountLimitReached + " " + Logic.MAX_ACCOUNTS +
                            "\n" + t.totalAccounts + ": " + data.accounts.size
                    )
                    return@setOnClickListener
                }
                if (newRecordBlockedBySize()) return@setOnClickListener
            }
            val state = states[stateSpinner.selectedItemPosition]
            val chosenRole = AgentRole.values()[rolePick.selectedItemPosition]
            val chosenProject =
                ProjectKind.values()[projectPick.selectedItemPosition]
            val nowSave = System.currentTimeMillis()
            // -1 = keep current future time, 0 = no time, else epoch millis.
            val resetChoice = creditResetSpinner.selectedItemPosition -
                (if (keepReset) 1 else 0)
            val chosenResetAt: Long = when {
                !creditLowCheck.isChecked -> 0L
                resetChoice < 0 -> existing?.creditResetAt ?: 0L
                resetChoice == 1 -> nowSave + 60L * 60 * 1000
                resetChoice == 2 -> nowSave + 3L * 60 * 60 * 1000
                resetChoice == 3 -> Logic.tonightResetAt(nowSave)
                resetChoice == 4 -> Logic.tomorrowMorningResetAt(nowSave)
                else -> 0L
            }
            if (existing == null) {
                val account = Account(
                    id = Logic.newId(), name = name, service = service, url = url,
                    isOn = onCheck.isChecked, state = state,
                    creditNote = creditNote,
                    creditLow = creditLowCheck.isChecked,
                    createdAt = nowSave,
                    creditResetAt = chosenResetAt,
                    stateSince = nowSave,
                    role = chosenRole, project = chosenProject,
                    proxyType = chosenProxy.type,
                    proxyHost = chosenProxy.host,
                    proxyPort = chosenProxy.port
                )
                pendingProxyTest?.takeIf { it.first == chosenProxy }
                    ?.let { (_, result) ->
                        account.proxyTestAt = nowSave
                        account.proxyTestOk = result.ok
                        account.proxyTestMs = result.millis
                    }
                data.accounts.add(account)
                act(
                    AllTexts.urdu.actAccountAdded,
                    AllTexts.english.actAccountAdded, name, chosenProject
                )
            } else {
                if (existing.state != state) existing.stateSince = nowSave
                existing.name = name
                existing.service = service
                existing.url = url
                existing.isOn = onCheck.isChecked
                existing.state = state
                existing.creditNote = creditNote
                existing.creditLow = creditLowCheck.isChecked
                existing.creditResetAt = chosenResetAt
                existing.role = chosenRole
                existing.project = chosenProject
                val oldProxy = Logic.proxySettingOf(existing)
                val proxyChanged =
                    (oldProxy ?: Logic.ProxySetting(
                        ProxyType.NONE, "", 0
                    )) != chosenProxy ||
                        Logic.proxySettingInvalid(existing)
                existing.proxyType = chosenProxy.type
                existing.proxyHost = chosenProxy.host
                existing.proxyPort = chosenProxy.port
                if (proxyChanged) {
                    // A changed proxy starts untested; a test run
                    // in this form for the new setting counts.
                    existing.proxyTestAt = 0L
                    existing.proxyTestOk = false
                    existing.proxyTestMs = -1L
                    pendingProxyTest?.takeIf { it.first == chosenProxy }
                        ?.let { (_, result) ->
                            existing.proxyTestAt = nowSave
                            existing.proxyTestOk = result.ok
                            existing.proxyTestMs = result.millis
                        }
                    actFor(
                        existing,
                        if (chosenProxy.isProxy) {
                            AllTexts.urdu.actProxySet
                        } else {
                            AllTexts.urdu.actProxyCleared
                        },
                        if (chosenProxy.isProxy) {
                            AllTexts.english.actProxySet
                        } else {
                            AllTexts.english.actProxyCleared
                        }
                    )
                }
                act(
                    AllTexts.urdu.actAccountEdited,
                    AllTexts.english.actAccountEdited, name, chosenProject
                )
            }
            val saved = save()
            dialog.dismiss()
            render()
            if (saved) toast(t.accountSaved)
        }
    }

    /** Add many accounts of one service at once, e.g. Claude 1..17. */
    private fun showBulkAddDialog(prefillService: Int = -1, prefillCustom: String = "",
        prefillUrl: String? = null, prefillCount: String = "") {
        // A fresh open remembers the last service and count babar used
        // (phone-only preference, never part of the backup), so adding
        // the next Muse batch is two taps. Reopening after a cancelled
        // preview passes explicit values and is never overridden.
        // Remembered by service NAME, not position: Muse joined the
        // preset list at the front in v1.20, so an old remembered
        // position would point at the wrong service. An old position
        // is shifted by one exactly once through this read.
        val rememberedName = prefs().getString("bulk_last_service_name", null)
        val startService = when {
            prefillService >= 0 -> prefillService
            rememberedName != null -> Services.presets.indexOfFirst {
                it.name.equals(rememberedName, ignoreCase = true)
            }.let { if (it >= 0) it else Services.presets.size }
            prefs().contains("bulk_last_service") ->
                (prefs().getInt("bulk_last_service", 0) + 1)
                    .coerceIn(0, Services.presets.size)
            else -> 0
        }
        val startCount = if (prefillCount.isNotEmpty()) prefillCount
            else prefs().getInt("bulk_last_count", 0)
                .takeIf { it in 1..Logic.MAX_BULK_ACCOUNTS }
                ?.toString() ?: ""
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(6))
            setBackgroundColor(pal.bg)
            layoutDirection = if (urdu) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        form.addView(text(t.bulkAddBody, 14f, pal.muted))
        form.addView(spacer(10))
        form.addView(text(t.service, 14f, pal.text, bold = true))
        val presetNames = Services.presets.map { it.name } + t.customService
        val serviceSpinner = spinnerOf(presetNames, startService.coerceIn(0, presetNames.size - 1))
        form.addView(serviceSpinner)
        form.addView(spacer(10))
        val (customBox, customField) = formField(
            t.customService, t.customServiceHint, prefillCustom
        )
        customBox.visibility =
            if (startService >= Services.presets.size) View.VISIBLE else View.GONE
        form.addView(customBox)
        val (urlBox, urlField) = formField(
            t.serviceLink, t.serviceLinkHint,
            prefillUrl ?: Services.presets[startService.coerceIn(0, Services.presets.size - 1)].url
        )
        urlField.textDirection = View.TEXT_DIRECTION_LTR
        form.addView(urlBox)
        var firstCallback = true
        serviceSpinner.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long
                ) {
                    if (firstCallback) {
                        firstCallback = false
                        return
                    }
                    customBox.visibility =
                        if (pos >= Services.presets.size) View.VISIBLE else View.GONE
                    if (pos < Services.presets.size) {
                        val current = urlField.text.toString().trim()
                        val isPresetUrl = Services.presets.any { it.url == current }
                        if (current.isEmpty() || isPresetUrl) {
                            urlField.setText(Services.presets[pos].url)
                        }
                    }
                }

                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }
        val (countBox, countField) = formField(t.bulkCount, t.bulkCountHint, startCount)
        countField.inputType = InputType.TYPE_CLASS_NUMBER
        form.addView(countBox)
        form.addView(text(t.agentRole, 14f, pal.text, bold = true))
        val bulkRolePick = roleSpinner(AgentRole.ISP)
        form.addView(bulkRolePick)
        form.addView(spacer(10))
        form.addView(text(t.project, 14f, pal.text, bold = true))
        val bulkProjectPick = projectSpinner(ProjectKind.GENERAL)
        form.addView(bulkProjectPick)
        form.addView(spacer(10))
        // Quick counts (5 / 10 / 17): one tap fills the count field,
        // which stays editable for any other number 1..50.
        form.addView(text(t.bulkQuickCount, 14f, pal.text, bold = true))
        form.addView(spacer(6))
        form.addView(row(
            *Logic.QUICK_BULK_COUNTS.map { quick ->
                button(quick.toString()) {
                    countField.setText(quick.toString())
                    countField.setSelection(countField.text.length)
                }
            }.toTypedArray()
        ))

        val scroll = ScrollView(this).apply { addView(form) }
        val dialog = dialogBuilder()
            .setTitle(t.bulkAdd)
            .setView(scroll)
            .setPositiveButton(t.save, null)
            .setNegativeButton(t.cancel, null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val chosen = serviceSpinner.selectedItemPosition
            val typedService = if (chosen < Services.presets.size) {
                Services.presets[chosen].name
            } else {
                customField.text.toString().trim()
            }
            if (typedService.isEmpty()) {
                toast(t.customRequired)
                return@setOnClickListener
            }
            // "claude" typed by hand becomes the preset's own name "Claude".
            val service = Services.presetFor(typedService)?.name ?: typedService
            val url = Logic.normalizeUrl(urlField.text.toString())
            if (url == null) {
                toast(t.linkInvalid)
                return@setOnClickListener
            }
            if (Logic.fieldTooLong(Logic.FieldKind.SERVICE, service, null)) {
                fieldTooLongToast(t.service, Logic.FieldKind.SERVICE)
                return@setOnClickListener
            }
            if (Logic.fieldTooLong(Logic.FieldKind.LINK, url, null)) {
                fieldTooLongToast(t.serviceLink, Logic.FieldKind.LINK)
                return@setOnClickListener
            }
            val count = countField.text.toString().trim().toIntOrNull() ?: 0
            val names = Logic.bulkAccountNames(
                service, count, data.accounts.map { it.name }
            )
            if (names.isEmpty()) {
                toast(t.bulkInvalid)
                return@setOnClickListener
            }
            // All or nothing: a bulk add that would pass the account
            // limit adds none of them, with the exact remaining count,
            // instead of silently adding only part of the list.
            val remaining = Logic.remainingAccounts(data.accounts.size)
            if (names.size > remaining) {
                toast(
                    t.accountLimitReached + " " + Logic.MAX_ACCOUNTS +
                        "\n" + t.totalAccounts + ": " + data.accounts.size +
                        "  ·  " + names.size + " > " + remaining
                )
                return@setOnClickListener
            }
            if (newRecordBlockedBySize()) return@setOnClickListener
            // Preview first, so a mistyped 50 instead of 5 is caught here.
            val preview = if (names.size <= 4) {
                names.joinToString(", ")
            } else {
                names.take(3).joinToString(", ") + ", ... , " + names.last()
            }
            dialogBuilder()
                .setTitle(t.bulkAdd)
                .setCancelable(false)
                .setMessage(service + " × " + names.size + "\n" + preview)
                .setPositiveButton(t.save) { _, _ ->
                    // Remember this service (by name) and count.
                    prefs().edit()
                        .putString("bulk_last_service_name", service)
                        .remove("bulk_last_service")
                        .putInt("bulk_last_count", count)
                        .apply()
                    createBulkAccounts(
                        service, url, names,
                        AgentRole.values()[bulkRolePick.selectedItemPosition],
                        ProjectKind.values()[bulkProjectPick.selectedItemPosition]
                    )
                }
                .setNegativeButton(t.cancel) { _, _ ->
                    // Cancel keeps everything typed: reopen the form as it was.
                    showBulkAddDialog(
                        chosen, customField.text.toString(),
                        urlField.text.toString(), countField.text.toString()
                    )
                }
                .show()
            dialog.dismiss()
        }
    }

    private fun createBulkAccounts(
        service: String, url: String, names: List<String>,
        role: AgentRole = AgentRole.ISP,
        project: ProjectKind = ProjectKind.GENERAL
    ) {
        // Idempotent: a double tap on save creates each account once.
        val toCreate = Logic.bulkNamesToCreate(
            names, data.accounts.map { it.name }
        )
        if (toCreate.isEmpty()) return
        val now = System.currentTimeMillis()
        for (name in toCreate) {
            data.accounts.add(
                Account(
                    id = Logic.newId(), name = name, service = service, url = url,
                    // ON but Closed: babar has not logged in yet, so the
                    // state stays honest until he marks it Open himself.
                    isOn = true, state = AccountState.CLOSED,
                    creditNote = "", creditLow = false, createdAt = now,
                    stateSince = now, role = role, project = project
                )
            )
        }
        act(
            AllTexts.urdu.actBulkAdded, AllTexts.english.actBulkAdded,
            service + " × " + toCreate.size, project
        )
        val saved = save()
        render()
        if (saved) toast(t.bulkDone + " " + toCreate.size)
    }


    // ---------- Mission Control + Handoff (v1.20) ----------

    private fun armyForm(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(14), dp(18), dp(6))
        setBackgroundColor(pal.bg)
        layoutDirection =
            if (urdu) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
    }

    /** Account picker label: name, role, and honest state. */
    private fun agentLabel(account: Account, now: Long): String =
        account.name + " · " + Logic.roleLabel(account.role, urdu) +
            " · " + railStatusLabel(Logic.railStatus(account, now))

    /**
     * Mission Control: one big task, a project, and either the
     * Auto-Pick squad (ready agents, role variety, reason shown) or
     * agents ticked by hand. Creating the mission writes one command
     * per agent with that agent's role prompt, then offers copy and
     * copy-and-open per agent. The draft text and project survive
     * closing the dialog or the app; Clear removes the draft.
     */
    private fun showMissionDialog() {
        val form = armyForm()
        form.addView(text(t.missionBody, 14f, pal.muted))
        form.addView(spacer(10))
        val draft = prefs().getString("mission_draft", "") ?: ""
        val (missionBox, missionField) =
            formField(t.missionText, t.missionHint, draft, multi = true)
        missionField.minLines = 5
        form.addView(missionBox)
        form.addView(text(t.project, 14f, pal.text, bold = true))
        val startProject = Logic.projectFromName(
            prefs().getString("mission_draft_project", null)
        )
        val projectPick = projectSpinner(startProject)
        form.addView(projectPick)
        form.addView(spacer(10))

        var autoMode = true
        val ordered = orderedAccounts()
        val ticked = mutableSetOf<String>()
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        form.addView(modeRow)
        form.addView(spacer(8))
        val squadBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        form.addView(squadBox)

        fun currentSquad(): List<Logic.SquadPick> {
            val project = ProjectKind.values()[projectPick.selectedItemPosition]
            return if (autoMode) {
                Logic.autoPickSquad(data, project, System.currentTimeMillis())
            } else {
                ordered.filter { it.id in ticked }
                    .map { Logic.SquadPick(it, emptyList()) }
            }
        }

        fun refreshSquad() {
            modeRow.removeAllViews()
            val autoButton = button(t.autoPick, primary = autoMode) {
                autoMode = true; refreshSquad()
            }
            val pickButton = button(t.pickAgents, primary = !autoMode) {
                autoMode = false; refreshSquad()
            }
            modeRow.addView(
                autoButton,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = dp(6) }
            )
            modeRow.addView(
                pickButton,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            squadBox.removeAllViews()
            val now = System.currentTimeMillis()
            if (!autoMode) {
                squadBox.addView(text(t.manualPickHint, 13f, pal.muted))
                squadBox.addView(spacer(6))
                for (account in ordered) {
                    val check = CheckBox(this).apply {
                        text = agentLabel(account, now)
                        textSize = 14f
                        setTextColor(pal.text)
                        minHeight = dp(48)
                        buttonTintList = ColorStateList.valueOf(pal.accent)
                        isChecked = account.id in ticked
                    }
                    check.setOnCheckedChangeListener { _, checked ->
                        if (checked) ticked.add(account.id)
                        else ticked.remove(account.id)
                        refreshSquadListOnly(squadBox, currentSquad(), now)
                    }
                    squadBox.addView(check)
                }
            }
            refreshSquadListOnly(squadBox, currentSquad(), now)
        }
        refreshSquad()

        var firstProjectCallback = true
        projectPick.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?, view: View?,
                    pos: Int, id: Long
                ) {
                    prefs().edit().putString(
                        "mission_draft_project",
                        ProjectKind.values()[pos].name
                    ).apply()
                    if (firstProjectCallback) {
                        firstProjectCallback = false
                        return
                    }
                    refreshSquad()
                }

                override fun onNothingSelected(
                    parent: android.widget.AdapterView<*>?
                ) {}
            }
        missionField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                // Draft survives closing the dialog or the app.
                prefs().edit()
                    .putString("mission_draft", s?.toString() ?: "")
                    .apply()
            }
        })
        form.addView(spacer(8))
        form.addView(button(t.clearDraft) {
            missionField.setText("")
            prefs().edit().remove("mission_draft").apply()
        })

        val dialog = dialogBuilder()
            .setTitle(t.missionTitle)
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(t.missionCreate, null)
            .setNegativeButton(t.cancel, null)
            .create()
        dialog.show()
        var previewShown = false
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (previewShown) return@setOnClickListener
            val mission = missionField.text.toString().trim()
            if (mission.isEmpty()) {
                toast(t.missionRequired)
                return@setOnClickListener
            }
            if (mission.length > Logic.MAX_MISSION_CHARS) {
                toast(
                    t.missionTooLong + " " + Logic.MAX_MISSION_CHARS +
                        "  ·  " + mission.length
                )
                return@setOnClickListener
            }
            val squad = currentSquad()
            if (squad.isEmpty()) {
                toast(if (autoMode) t.missionNoSquad else t.pickAgents)
                return@setOnClickListener
            }
            if (squad.size > Logic.remainingCommands(data.commands.size)) {
                toast(
                    t.commandLimitReached + " " + Logic.MAX_COMMANDS +
                        "\n" + t.commands + ": " + data.commands.size
                )
                return@setOnClickListener
            }
            if (newRecordBlockedBySize()) return@setOnClickListener
            val project = ProjectKind.values()[projectPick.selectedItemPosition]
            val preview = squad.joinToString("\n") { pick ->
                "• " + pick.account.name + " (" +
                    Logic.roleLabel(pick.account.role, urdu) + ")" +
                    if (pick.reasons.isEmpty()) {
                        " — " + railStatusLabel(
                            Logic.railStatus(
                                pick.account, System.currentTimeMillis()
                            )
                        )
                    } else {
                        " — " + reasonText(pick.reasons)
                    }
            }
            previewShown = true
            var submitted = false
            dialogBuilder()
                .setTitle(t.missionTitle)
                .setCancelable(false)
                .setMessage(
                    t.squadTitle + " · " +
                        Logic.projectLabel(project, urdu) + "\n" + preview +
                        "\n\n" + mission
                )
                .setPositiveButton(t.missionCreate) { _, _ ->
                    // Double-tap guard: the mission is created once.
                    if (submitted) return@setPositiveButton
                    submitted = true
                    val now = System.currentTimeMillis()
                    val prompts = squad.map { pick ->
                        val prompt = Logic.missionPrompt(
                            pick.account, mission, project, urdu
                        )
                        data.commands.add(
                            CommandItem(
                                id = Logic.newId(),
                                accountId = pick.account.id,
                                text = prompt,
                                status = CommandStatus.PENDING,
                                createdAt = now, updatedAt = now,
                                project = project
                            )
                        )
                        pick.account to prompt
                    }
                    act(
                        AllTexts.urdu.actMission, AllTexts.english.actMission,
                        Logic.projectLabel(project, false) + " × " + squad.size,
                        project, ActivityKind.MISSION
                    )
                    prefs().edit().remove("mission_draft").apply()
                    val saved = save()
                    dialog.dismiss()
                    render()
                    if (saved) toast(t.missionDone + " " + squad.size)
                    showPromptActions(t.missionTitle, prompts)
                }
                .setNegativeButton(t.cancel) { _, _ ->
                    // Draft and picks stay exactly as written.
                    previewShown = false
                }
                .show()
        }
    }

    /** Squad list under the mode buttons, rebuilt without the ticks. */
    private fun refreshSquadListOnly(
        squadBox: LinearLayout, squad: List<Logic.SquadPick>, now: Long
    ) {
        // Remove only the previous list views (tagged), keep any
        // manual tick boxes above them.
        val stale = mutableListOf<View>()
        for (i in 0 until squadBox.childCount) {
            val child = squadBox.getChildAt(i)
            if (child.tag == "squad-list") stale.add(child)
        }
        for (child in stale) squadBox.removeView(child)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "squad-list"
        }
        list.addView(spacer(8))
        list.addView(text(t.squadTitle, 14f, pal.text, bold = true))
        if (squad.isEmpty()) {
            list.addView(text(t.missionNoSquad, 13.5f, pal.amber))
        } else {
            for (pick in squad) {
                list.addView(text(
                    "• " + pick.account.name + " (" +
                        Logic.roleLabel(pick.account.role, urdu) + ")" +
                        if (pick.reasons.isEmpty()) {
                            " — " + railStatusLabel(
                                Logic.railStatus(pick.account, now)
                            )
                        } else {
                            " — " + reasonText(pick.reasons)
                        },
                    13.5f, pal.text
                ))
            }
        }
        squadBox.addView(list)
    }

    /**
     * After a mission or handoff: one row per agent with Copy prompt
     * and Copy-and-open. Copying always happens first; opening hands
     * the link to the browser/app and babar logs in himself.
     */
    private fun showPromptActions(
        title: String, prompts: List<Pair<Account, String>>
    ) {
        if (prompts.isEmpty()) return
        val form = armyForm()
        for ((account, prompt) in prompts) {
            form.addView(text(
                account.name + " · " + Logic.roleLabel(account.role, urdu),
                15f, pal.text, bold = true
            ))
            form.addView(spacer(6))
            form.addView(row(
                button(t.copyPrompt) {
                    copyText(prompt, showToast = false)
                    toast(t.promptCopied)
                },
                button(t.copyPromptOpen, primary = true) {
                    copyAndOpen(account, prompt)
                }
            ))
            form.addView(spacer(12))
        }
        dialogBuilder()
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(t.close, null)
            .show()
    }

    /**
     * Handoff: paste one agent's reply, pick sender and receiver and
     * the project. The clean prompt is copied at once and the
     * receiving agent can be opened with one tap. The pasted reply
     * itself is never stored, drafted or put in the activity feed;
     * only the two names and the project are recorded.
     */
    private fun showHandoffDialog() {
        val ordered = orderedAccounts()
        if (ordered.isEmpty()) {
            toast(t.noAccountsTitle)
            return
        }
        val now = System.currentTimeMillis()
        val form = armyForm()
        form.addView(text(t.handoffBody, 14f, pal.muted))
        form.addView(spacer(10))
        form.addView(text(t.handoffFrom, 14f, pal.text, bold = true))
        val fromPick = spinnerOf(
            ordered.map { agentLabel(it, now) }, 0, wrap = true
        )
        form.addView(fromPick)
        form.addView(spacer(10))
        form.addView(text(t.handoffTo, 14f, pal.text, bold = true))
        val toPick = spinnerOf(
            ordered.map { agentLabel(it, now) },
            if (ordered.size > 1) 1 else 0, wrap = true
        )
        form.addView(toPick)
        form.addView(spacer(10))
        form.addView(text(t.project, 14f, pal.text, bold = true))
        val projectPick = projectSpinner(ProjectKind.GENERAL)
        form.addView(projectPick)
        form.addView(spacer(10))
        val (replyBox, replyField) =
            formField(t.handoffReply, t.handoffReplyHint, "", multi = true)
        replyField.minLines = 6
        form.addView(replyBox)

        val dialog = dialogBuilder()
            .setTitle(t.handoffTitle)
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(t.handoffMake, null)
            .setNegativeButton(t.cancel, null)
            .create()
        dialog.show()
        var submitted = false
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (submitted) return@setOnClickListener
            val reply = replyField.text.toString()
            if (reply.isBlank()) {
                toast(t.handoffRequired)
                return@setOnClickListener
            }
            if (reply.length > Logic.MAX_HANDOFF_CHARS) {
                // Exact refusal, text kept on screen, never cut.
                toast(
                    t.handoffTooLong + " " + Logic.MAX_HANDOFF_CHARS +
                        "  ·  " + reply.length
                )
                return@setOnClickListener
            }
            val from = ordered[fromPick.selectedItemPosition]
            val to = ordered[toPick.selectedItemPosition]
            if (from.id == to.id) {
                toast(t.handoffSameAgent)
                return@setOnClickListener
            }
            val project = ProjectKind.values()[projectPick.selectedItemPosition]
            val prompt = Logic.handoffPrompt(from, to, project, reply, urdu)
            submitted = true
            copyText(prompt, showToast = false)
            act(
                AllTexts.urdu.actHandoff, AllTexts.english.actHandoff,
                from.name + " → " + to.name, project, ActivityKind.HANDOFF
            )
            val saved = save()
            dialog.dismiss()
            render()
            if (saved) toast(t.handoffDone)
            showPromptActions(t.handoffTitle, listOf(to to prompt))
        }
    }


    /**
     * Share many tasks out at once, one per line. Three ways, none
     * deleted: Auto-Pick squad or hand-picked agents share the lines
     * by role (each line becomes that agent's role prompt), and the
     * old way shares them among all ready accounts exactly as before.
     */
    private fun showBulkTasksDialog(
        prefillLines: String = "", prefillService: Int = 0,
        prefillMode: Int = 0, prefillProject: ProjectKind = ProjectKind.GENERAL,
        prefillPicked: Set<String> = emptySet()
    ) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(6))
            setBackgroundColor(pal.bg)
            layoutDirection = if (urdu) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        form.addView(text(t.bulkTasksBody, 14f, pal.muted))
        form.addView(spacer(10))
        form.addView(text(t.service, 14f, pal.text, bold = true))
        val services = data.accounts.map { it.service }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
        val serviceSpinner = spinnerOf(listOf(t.allServices) + services,
            prefillService.coerceIn(0, services.size))
        form.addView(serviceSpinner)
        form.addView(spacer(10))
        form.addView(text(t.bulkModeTitle, 14f, pal.text, bold = true))
        val modePick = spinnerOf(
            listOf(t.bulkModeSquad, t.bulkModePick, t.bulkModeOld),
            prefillMode.coerceIn(0, 2), wrap = true
        )
        form.addView(modePick)
        form.addView(spacer(6))
        form.addView(text(t.bulkSquadHint, 13f, pal.muted))
        form.addView(spacer(10))
        form.addView(text(t.project, 14f, pal.text, bold = true))
        val bulkProjectPick = projectSpinner(prefillProject)
        form.addView(bulkProjectPick)
        form.addView(spacer(10))
        // Hand-picked squad ticks, shown only in pick mode.
        val picked = prefillPicked.toMutableSet()
        val pickBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (prefillMode == 1) View.VISIBLE else View.GONE
        }
        // Tick boxes are built only when pick mode is first shown,
        // so opening this dialog stays fast with many accounts.
        var pickBoxBuilt = false
        fun buildPickBox() {
            if (pickBoxBuilt) return
            pickBoxBuilt = true
            val pickNow = System.currentTimeMillis()
            for (account in orderedAccounts()) {
                val check = CheckBox(this).apply {
                    text = agentLabel(account, pickNow)
                    textSize = 14f
                    setTextColor(pal.text)
                    minHeight = dp(48)
                    buttonTintList = ColorStateList.valueOf(pal.accent)
                    isChecked = account.id in picked
                }
                check.setOnCheckedChangeListener { _, checked ->
                    if (checked) picked.add(account.id)
                    else picked.remove(account.id)
                }
                pickBox.addView(check)
            }
        }
        if (prefillMode == 1) buildPickBox()
        form.addView(pickBox)
        var firstModeCallback = true
        modePick.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?, view: View?,
                    pos: Int, id: Long
                ) {
                    if (firstModeCallback) {
                        firstModeCallback = false
                        return
                    }
                    if (pos == 1) buildPickBox()
                    pickBox.visibility =
                        if (pos == 1) View.VISIBLE else View.GONE
                }

                override fun onNothingSelected(
                    parent: android.widget.AdapterView<*>?
                ) {}
            }
        form.addView(spacer(10))
        val (linesBox, linesField) = formField(t.taskLines, t.taskLinesHint, prefillLines, multi = true)
        linesField.minLines = 5
        form.addView(linesBox)

        val dialog = dialogBuilder()
            .setTitle(t.bulkTasks)
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(t.save, null)
            .setNegativeButton(t.cancel, null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val parsed = Logic.parseTaskLinesResult(linesField.text.toString())
            val tasks = parsed.tasks
            if (tasks.isEmpty()) {
                // Every line too long: say so exactly; the typed text
                // stays in the open dialog, nothing is lost.
                if (parsed.tooLongCount > 0) {
                    toast(
                        t.bulkTasksTooLong + " " + Logic.MAX_BULK_TASK_CHARS +
                            "  ·  " + parsed.tooLongCount
                    )
                } else {
                    toast(t.commandRequired)
                }
                return@setOnClickListener
            }
            val chosen = serviceSpinner.selectedItemPosition
            val service = if (chosen == 0) null else services[chosen - 1]
            val mode = modePick.selectedItemPosition
            val bulkProject =
                ProjectKind.values()[bulkProjectPick.selectedItemPosition]
            if (mode == 1 && picked.isEmpty()) {
                toast(t.pickAgents)
                return@setOnClickListener
            }
            // Only as many new commands as the limit (and data size)
            // allows are planned; the rest come back through the same
            // kept-lines path as unassigned and over-cap tasks, counted
            // exactly in the preview. Nothing is silently dropped.
            val sizeBlocked = Logic.backupTooLargeForNew(backupBytes())
            val capacity = if (sizeBlocked) 0
                else Logic.remainingCommands(data.commands.size)
            val plannedTasks = tasks.take(capacity)
            val overCapacity = tasks.drop(capacity)
            val planNow = System.currentTimeMillis()
            val plan = when (mode) {
                0 -> Logic.distributeToSquad(
                    data, plannedTasks,
                    Logic.autoPickSquad(data, bulkProject, planNow)
                        .map { it.account },
                    planNow
                )
                1 -> Logic.distributeToSquad(
                    data, plannedTasks,
                    orderedAccounts().filter { it.id in picked },
                    planNow
                )
                else -> Logic.distributeTasks(
                    data, plannedTasks, service, planNow
                )
            }
            val preview = plan.joinToString("\n") { (task, account) ->
                "• " + task + "  —  " + (account?.name ?: t.bulkTasksNoAccount) +
                    if (account != null && mode != 2) {
                        " (" + Logic.roleLabel(account.role, urdu) + ")"
                    } else ""
            }
            val assigned = plan.count { it.second != null }
            val notes = StringBuilder()
            if (parsed.droppedCount > 0) {
                notes.append("\n\n").append(t.bulkTasksTooMany)
                    .append(" ").append(parsed.droppedCount)
            }
            if (parsed.tooLongCount > 0) {
                notes.append("\n\n").append(t.bulkTasksTooLong)
                    .append(" ").append(Logic.MAX_BULK_TASK_CHARS)
                    .append("  ·  ").append(parsed.tooLongCount)
            }
            if (overCapacity.isNotEmpty()) {
                notes.append("\n\n")
                    .append(
                        if (sizeBlocked) t.dataSizeWarn
                        else t.commandLimitReached + " " + Logic.MAX_COMMANDS
                    )
                    .append("  ·  ").append(overCapacity.size)
            }
            var submitted = false
            dialogBuilder()
                .setTitle(t.bulkTasks)
                .setCancelable(false)
                .setMessage(
                    t.bulkTasksPreview + "\n" + preview + notes.toString()
                )
                .setPositiveButton(t.save) { _, _ ->
                    // Double-tap guard: the plan is saved once only.
                    if (submitted) return@setPositiveButton
                    submitted = true
                    val now = System.currentTimeMillis()
                    for ((task, account) in plan) {
                        if (account == null) continue
                        data.commands.add(
                            CommandItem(
                                id = Logic.newId(), accountId = account.id,
                                // Squad modes: the line becomes that
                                // agent's role prompt. Old way: the
                                // plain line, exactly as before.
                                text = if (mode == 2) task else
                                    Logic.missionPrompt(
                                        account, task, bulkProject, urdu
                                    ),
                                status = CommandStatus.PENDING,
                                createdAt = now, updatedAt = now,
                                project = if (mode == 2) {
                                    ProjectKind.GENERAL
                                } else bulkProject
                            )
                        )
                    }
                    var saved = true
                    if (assigned > 0) {
                        act(
                            AllTexts.urdu.actBulkTasks,
                            AllTexts.english.actBulkTasks,
                            assigned.toString(),
                            if (mode == 2) ProjectKind.GENERAL else bulkProject,
                            if (mode == 2) ActivityKind.WORK
                            else ActivityKind.MISSION
                        )
                        saved = save()
                    }
                    render()
                    if (saved) toast(t.bulkTasksDone + " " + assigned + " / " + tasks.size)
                    val kept = plan.filter { it.second == null }.map { it.first } +
                        overCapacity + parsed.droppedLines + parsed.tooLongLines
                    if (kept.isNotEmpty()) {
                        // Unassigned, over-cap, over-limit and too-long
                        // tasks are never lost: show them again so babar
                        // can retry when an account frees or space opens.
                        toast(t.bulkTasksUnassignedKept)
                        showBulkTasksDialog(
                            kept.joinToString("\n"), chosen, mode,
                            bulkProject, picked
                        )
                    }
                }
                .setNegativeButton(t.cancel) { _, _ ->
                    // Cancel keeps everything typed: reopen the form as it was.
                    showBulkTasksDialog(
                        linesField.text.toString(), chosen, mode,
                        bulkProject, picked
                    )
                }
                .show()
            dialog.dismiss()
        }
    }

    // ---------- command form ----------

    private fun warningText(
        account: Account, counts: Map<String, Logic.AccountCounts>
    ): String =
        Logic.accountWarnings(account, System.currentTimeMillis(), counts)
            .joinToString("\n") { warning ->
                "⚠ " + when (warning) {
                    Logic.AccountWarning.NO_LINK -> t.warnNoLink
                    Logic.AccountWarning.OFF -> t.warnOff
                    Logic.AccountWarning.CLOSED -> t.warnClosed
                    Logic.AccountWarning.PERMISSION -> t.warnPermission
                    Logic.AccountWarning.CREDIT_LOW -> t.warnCreditLow
                    Logic.AccountWarning.BUSY -> t.warnBusy
                }
            }

    /**
     * Give a command, or edit/reassign an existing one ([editing]).
     * The account list shows state and credit mark, and a warning line
     * explains any problem — but saving is never blocked: babar may queue
     * work for a closed account on purpose. Information, not a lock.
     */
    private fun showCommandDialog(fixedAccount: Account?, editing: CommandItem? = null) {
        if (data.accounts.isEmpty()) {
            toast(t.noAccountsTitle)
            return
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(6))
            setBackgroundColor(pal.bg)
            layoutDirection = if (urdu) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        val now = System.currentTimeMillis()
        // Counts once for the whole dialog; picker changes only look up.
        val counts = Logic.accountCounts(data, now)
        val ordered = data.accounts
            .map { it to Logic.naturalNameKey(it.name) }
            .sortedWith(
                compareByDescending<Pair<Account, String>> { it.first.isOn }
                    .thenBy { it.second }
            )
            .map { it.first }
        val warningView = text("", 13f, pal.amber)
        fun refreshWarning(account: Account) {
            val warning = warningText(account, counts)
            warningView.text = warning
            warningView.visibility = if (warning.isEmpty()) View.GONE else View.VISIBLE
        }
        var accountSpinner: Spinner? = null
        if (fixedAccount == null) {
            form.addView(text(t.chooseAccount, 14f, pal.text, bold = true))
            val best = Logic.suggestBest(data, now)
            val labels = ordered.map { account ->
                account.name +
                    (if (best != null && account.id == best.id) " ★" else "") +
                    (if (account.service.isNotBlank() &&
                        !account.name.contains(account.service, ignoreCase = true)
                    ) " · " + account.service else "") +
                    " · " + stateLabel(account.state) +
                    (if (!account.isOn) " · " + t.off else "") +
                    (if (Logic.isCreditLow(account, now)) " · " + t.creditLowBadge else "")
            }
            val startAccount = editing?.let { data.accountById(it.accountId) } ?: best
            val start = if (startAccount == null) 0
                else ordered.indexOfFirst { it.id == startAccount.id }
            accountSpinner = spinnerOf(labels, if (start >= 0) start else 0, wrap = true)
            form.addView(accountSpinner)
            form.addView(spacer(6))
            form.addView(warningView)
            refreshWarning(ordered[if (start >= 0) start else 0])
            accountSpinner.onItemSelectedListener =
                object : android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: android.widget.AdapterView<*>?, view: View?,
                        pos: Int, id: Long
                    ) {
                        refreshWarning(ordered[pos])
                    }

                    override fun onNothingSelected(
                        parent: android.widget.AdapterView<*>?
                    ) {}
                }
            form.addView(spacer(10))
        } else {
            form.addView(text(fixedAccount.name, 16f, pal.text, bold = true))
            form.addView(
                text(
                    stateLabel(fixedAccount.state) +
                        (if (!fixedAccount.isOn) " · " + t.off else "") +
                        (if (Logic.isCreditLow(fixedAccount, now)) {
                            " · " + t.creditLowBadge
                        } else ""),
                    13f, pal.muted
                )
            )
            form.addView(spacer(6))
            form.addView(warningView)
            refreshWarning(fixedAccount)
            form.addView(spacer(8))
        }
        val (textBox, textField) = formField(
            t.commandText, t.commandHint, editing?.text ?: "", multi = true
        )
        form.addView(textBox)

        val builder = dialogBuilder()
            .setTitle(if (editing == null) t.addCommand else t.editCommand)
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(t.save, null)
            .setNegativeButton(t.cancel, null)
        if (editing == null) builder.setNeutralButton(t.saveCopyOpen, null)
        val dialog = builder.create()
        dialog.show()
        fun saveCommand(copyAndOpenService: Boolean) {
            val commandText = textField.text.toString().trim()
            if (commandText.isEmpty()) {
                toast(t.commandRequired)
                return
            }
            // Length limit, grandfather rule on edit: an already-longer
            // command may be saved unchanged or shortened, never
            // lengthened. Dialog stays open, typed text kept.
            if (Logic.fieldTooLong(
                    Logic.FieldKind.COMMAND_TEXT, commandText, editing?.text
                )
            ) {
                fieldTooLongToast(t.commandText, Logic.FieldKind.COMMAND_TEXT)
                return
            }
            if (editing == null) {
                // Only a NEW command can be stopped by the limits.
                if (Logic.remainingCommands(data.commands.size) < 1) {
                    toast(
                        t.commandLimitReached + " " + Logic.MAX_COMMANDS +
                            "\n" + t.commands + ": " + data.commands.size
                    )
                    return
                }
                if (newRecordBlockedBySize()) return
            }
            val account = fixedAccount ?: ordered[accountSpinner!!.selectedItemPosition]
            val saveNow = System.currentTimeMillis()
            if (editing != null) {
                // Edit/reassign: text and account change, status stays.
                editing.text = commandText
                editing.accountId = account.id
                editing.updatedAt = saveNow
                actFor(
                    account, AllTexts.urdu.actCommandEdited,
                    AllTexts.english.actCommandEdited
                )
                val saved = save()
                dialog.dismiss()
                render()
                if (saved) toast(t.commandSaved)
                return
            }
            data.commands.add(
                CommandItem(
                    id = Logic.newId(), accountId = account.id, text = commandText,
                    // Copied and opened at once means the work has started.
                    status = if (copyAndOpenService) {
                        CommandStatus.RUNNING
                    } else {
                        CommandStatus.PENDING
                    },
                    createdAt = saveNow, updatedAt = saveNow
                )
            )
            actFor(account, AllTexts.urdu.actCommandAdded, AllTexts.english.actCommandAdded)
            val saved = save()
            dialog.dismiss()
            render()
            if (copyAndOpenService) {
                copyAndOpen(account, commandText)
            } else if (saved) {
                toast(t.commandSaved)
            }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener { saveCommand(false) }
        if (editing == null) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener { saveCommand(true) }
        }
    }

    // ---------- commands tab ----------

    private fun renderCommands() {
        for (banner in undoBanners()) content.addView(banner)
        // The same work hisaab as the dashboard, where the work is.
        val stats = Logic.stats(data, System.currentTimeMillis())
        content.addView(
            text(
                t.todayCommands + ": " + stats.todayCommands +
                    "   ·   " + t.pendingShort + ": " + stats.pendingCommands +
                    "   ·   " + t.runningShort + ": " + stats.runningCommands +
                    "   ·   " + t.doneToday + ": " + stats.doneToday +
                    "   ·   " + t.doneTotal + ": " + stats.doneCommands,
                13.5f, pal.muted, gravity = Gravity.CENTER
            )
        )
        content.addView(spacer(10))
        content.addView(button("+ " + t.addCommand, primary = true) {
            if (data.accounts.isEmpty()) toast(t.noAccountsTitle) else showCommandDialog(null)
        })
        content.addView(spacer(8))
        content.addView(button(t.bulkTasks) {
            if (data.accounts.isEmpty()) toast(t.noAccountsTitle) else showBulkTasksDialog()
        })
        content.addView(spacer(10))

        val searchBox = EditText(this).apply {
            hint = t.commandSearchHint
            setText(commandSearch)
            setSelection(commandSearch.length)
            textSize = 15f
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            background = rounded(pal.card, pal.cardEdge)
            minHeight = dp(48)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            inputType = InputType.TYPE_CLASS_TEXT
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        activeSearchBox = searchBox
        content.addView(searchBox)
        content.addView(spacer(8))

        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        content.addView(filterRow)
        fun addFilter(label: String, value: CommandStatus?) {
            val selected = commandFilter == value
            val b = Button(this).apply {
                text = label
                textSize = 12.5f
                isAllCaps = false
                minHeight = dp(48)
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(2), dp(4), dp(2), dp(4))
                background = rounded(if (selected) pal.accent else pal.chipBg, pal.cardEdge, 20)
                setTextColor(if (selected) pal.onAccent else pal.text)
                setOnClickListener {
                    commandFilter = value
                    commandsShown = Logic.PAGE_SIZE
                    render()
                }
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginEnd = dp(5)
            filterRow.addView(b, lp)
        }
        addFilter(t.filterAll, null)
        addFilter(t.statusPending, CommandStatus.PENDING)
        addFilter(t.statusRunning, CommandStatus.RUNNING)
        addFilter(t.statusDone, CommandStatus.DONE)
        content.addView(spacer(10))

        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listBox)
        // Account lookup is a map, search text is lowered once per
        // render, and rows are sorted once; each keystroke only filters
        // ready rows and builds one page of cards.
        val accountsById = Logic.accountsById(data)
        val rows = data.commands.map { command ->
            val account = accountsById[command.accountId]
            CommandRow(
                command, account, command.text.lowercase(),
                ((account?.name ?: "") + "\n" + (account?.service ?: ""))
                    .lowercase()
            )
        }.sortedWith(
            compareBy<CommandRow> { it.command.status.ordinal }
                .thenByDescending { it.command.createdAt }
        )
        fun fillList() {
            listBox.removeAllViews()
            val q = Logic.normalizedQuery(commandSearch)
            val shown = rows.filter { row ->
                (commandFilter == null || row.command.status == commandFilter) &&
                    (q.isEmpty() || row.textLower.contains(q) ||
                        row.accountLower.contains(q))
            }
            if (shown.isEmpty()) {
                listBox.addView(
                    text(
                        if (commandSearch.isNotBlank() || commandFilter != null) {
                            t.noMatch
                        } else t.noCommands,
                        14f, pal.muted
                    )
                )
                return
            }
            val window = Logic.pageWindow(shown.size, commandsShown)
            commandsShown = window.shown
            for (row in shown.take(window.shown)) {
                val command = row.command
                val account = row.account
                val card = card()
                // Card shows at most 8 lines; the full text is in Edit,
                // Copy and the delete confirmation, never cut in data.
                card.addView(text(command.text, 15.5f, pal.text).apply {
                    maxLines = 8
                    ellipsize = TextUtils.TruncateAt.END
                })
                card.addView(spacer(4))
                val meta = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                meta.addView(
                    chip(
                        statusLabel(command.status),
                        when (command.status) {
                            CommandStatus.PENDING -> pal.amber
                            CommandStatus.RUNNING -> pal.green
                            CommandStatus.DONE -> pal.muted
                        }
                    )
                )
                meta.addView(spacer(6).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(6), 1)
                })
                meta.addView(
                    text(
                        (account?.name ?: "—") +
                            if (command.project != ProjectKind.GENERAL) {
                                "  ·  " +
                                    Logic.projectLabel(command.project, urdu)
                            } else "" +
                            "  ·  " + formatTime(command.createdAt),
                        13f, pal.muted
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        )
                    }
                )
                card.addView(meta)
                card.addView(spacer(10))
                val nextAction = when (command.status) {
                    CommandStatus.PENDING -> t.start
                    CommandStatus.RUNNING -> t.markDone
                    CommandStatus.DONE -> t.reopen
                }
                card.addView(row(
                    button(t.copy) { copyText(command.text) },
                    button(nextAction, primary = command.status != CommandStatus.DONE) {
                        command.status = when (command.status) {
                            CommandStatus.PENDING -> CommandStatus.RUNNING
                            CommandStatus.RUNNING -> CommandStatus.DONE
                            CommandStatus.DONE -> CommandStatus.PENDING
                        }
                        command.updatedAt = System.currentTimeMillis()
                        val accountName = account?.name ?: "—"
                        when (command.status) {
                            CommandStatus.RUNNING -> act(
                                AllTexts.urdu.actCommandStarted,
                                AllTexts.english.actCommandStarted, accountName,
                                command.project
                            )
                            CommandStatus.DONE -> act(
                                AllTexts.urdu.actCommandDone,
                                AllTexts.english.actCommandDone, accountName,
                                command.project, ActivityKind.DONE
                            )
                            CommandStatus.PENDING -> act(
                                AllTexts.urdu.actCommandReopened,
                                AllTexts.english.actCommandReopened, accountName,
                                command.project
                            )
                        }
                        save(); render()
                    },
                    button(t.delete, danger = true) {
                        dialogBuilder()
                            .setTitle(t.deleteCommandTitle)
                            .setMessage(command.text + "\n" + t.deleteCommandBody)
                            .setPositiveButton(t.delete) { _, _ ->
                                // Undo copy first, in its own slot so an
                                // account undo is never erased by this.
                                undoCache.remove("deleted_command_undo")
                                val slotOk = prefs().edit()
                                    .putString(
                                        "deleted_command_undo",
                                        Store.deletedCommandJson(
                                            data, command,
                                            System.currentTimeMillis()
                                        )
                                    )
                                    .putLong(
                                        "deleted_command_at",
                                        System.currentTimeMillis()
                                    )
                                    .commit()
                                if (!slotOk) {
                                    toast(t.saveFailed)
                                } else {
                                    data.commands.removeAll { it.id == command.id }
                                    act(
                                        AllTexts.urdu.actCommandDeleted,
                                        AllTexts.english.actCommandDeleted,
                                        account?.name ?: "—", command.project
                                    )
                                    val saved = save(); render()
                                    if (saved) toast(t.deleted)
                                }
                            }
                            .setNegativeButton(t.cancel, null)
                            .show()
                    }
                ))
                card.addView(spacer(6))
                if (account != null) {
                    card.addView(row(
                        button(t.copyAndOpen, primary = true) {
                            // Copy-and-open starts the work again, even
                            // when the command was already marked done.
                            if (command.status != CommandStatus.RUNNING &&
                                Logic.openUrlFor(account) != null
                            ) {
                                command.status =
                                    Logic.statusAfterCopyOpen(command.status)
                                command.updatedAt = System.currentTimeMillis()
                                actFor(
                                    account, AllTexts.urdu.actCommandStarted,
                                    AllTexts.english.actCommandStarted
                                )
                                save()
                            }
                            copyAndOpen(account, command.text)
                            render()
                        },
                        button(t.edit) { showCommandDialog(null, editing = command) },
                        button(t.openService) {
                            openAccount(account)
                        }
                    ))
                } else {
                    card.addView(row(
                        button(t.edit) { showCommandDialog(null, editing = command) }
                    ))
                }
                listBox.addView(card)
            }
            if (window.hasMore) {
                listBox.addView(showMoreButton(window.shown, window.total) {
                    commandsShown = Logic.nextPageShown(commandsShown, window.total)
                    fillList()
                })
            }
        }
        fillList()
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                commandSearch = s?.toString() ?: ""
                commandsShown = Logic.PAGE_SIZE
                fillList()
            }
        })
    }

    private fun copyText(value: String, showToast: Boolean = true) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("command", value)
        // Hide the copied command from the clipboard preview on Android 13+.
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        clipboard.setPrimaryClip(clip)
        if (showToast) toast(t.copied)
    }

    /** One button: copy the command, then open the account's service. */
    private fun copyAndOpen(account: Account, commandText: String) {
        copyText(commandText, showToast = false)
        if (Logic.openUrlFor(account) == null) {
            toast(t.copied)
            return
        }
        if (Logic.isForeignPresetLink(account)) {
            toast(t.copied)
            openAccount(account, showToast = true)
            return
        }
        // One message only: success or failure, never both.
        if (openAccount(account, showToast = false)) {
            toast(t.copiedAndOpened)
        } else {
            toast(t.copiedButNotOpened)
        }
    }

    // ---------- activity tab ----------

    /**
     * Activity Feed (v1.20): missions, handoffs, done work, credit
     * returns and plain work in time order, newest first, with a
     * project filter (All / ISP / Music / Scraper / General). Old
     * lines without a project are General. One page at a time with
     * exact shown/total, as before.
     */
    private fun renderActivity() {
        content.addView(text(t.feedTitle, 16f, pal.text, bold = true))
        content.addView(spacer(8))
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val filterRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        content.addView(filterRow)
        content.addView(spacer(6))
        content.addView(filterRow2)
        var filterCount = 0
        fun addFeedFilter(label: String, value: ProjectKind?) {
            val selected = activityProject == value
            val b = Button(this).apply {
                text = label
                textSize = 13f
                isAllCaps = false
                minHeight = dp(48)
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(2), dp(4), dp(2), dp(4))
                background = rounded(
                    if (selected) pal.accent else pal.chipBg,
                    pal.cardEdge, 20
                )
                setTextColor(if (selected) pal.onAccent else pal.text)
                setOnClickListener {
                    activityProject = value
                    activityShown = Logic.PAGE_SIZE
                    render()
                }
            }
            val lp = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
            lp.marginEnd = if (filterCount == 2 || filterCount == 4) 0 else dp(5)
            if (filterCount < 3) filterRow.addView(b, lp)
            else filterRow2.addView(b, lp)
            filterCount++
        }
        addFeedFilter(t.filterAll, null)
        addFeedFilter(Logic.projectLabel(ProjectKind.ISP, urdu), ProjectKind.ISP)
        addFeedFilter(Logic.projectLabel(ProjectKind.MUSIC, urdu), ProjectKind.MUSIC)
        addFeedFilter(
            Logic.projectLabel(ProjectKind.SCRAPER, urdu), ProjectKind.SCRAPER
        )
        addFeedFilter(
            Logic.projectLabel(ProjectKind.GENERAL, urdu), ProjectKind.GENERAL
        )
        content.addView(spacer(12))
        val feed = Logic.activityFeed(data, activityProject)
        if (feed.isEmpty()) {
            content.addView(text(
                if (data.activity.isEmpty()) t.noActivity else t.noMatch,
                14f, pal.muted
            ))
            return
        }
        val window = Logic.pageWindow(feed.size, activityShown)
        activityShown = window.shown
        val card = card()
        for (item in feed.take(window.shown)) {
            card.addView(text(if (urdu) item.urdu else item.english, 14.5f, pal.text))
            card.addView(text(
                kindLabel(item.kind) + "  ·  " +
                    Logic.projectLabel(item.project, urdu) + "  ·  " +
                    formatTime(item.at),
                12f, pal.muted
            ))
            card.addView(spacer(8))
        }
        content.addView(card)
        if (window.hasMore) {
            content.addView(showMoreButton(window.shown, window.total) {
                activityShown = Logic.nextPageShown(activityShown, window.total)
                render()
            })
            content.addView(spacer(8))
        }
        content.addView(button(t.clearActivity, danger = true) {
            dialogBuilder()
                .setTitle(t.clearActivity)
                .setPositiveButton(t.delete) { _, _ ->
                    data.activity.clear()
                    save(); render()
                }
                .setNegativeButton(t.cancel, null)
                .show()
        })
    }

    // ---------- in-app update (v1.31) ----------
    // Settings button -> check this app's own GitHub release ->
    // confirm version + size -> download inside the app with
    // progress and cancel -> verify size, SHA-256, package,
    // versionCode and signing certificate -> one system installer
    // over the old app. Any failed check stops the install with a
    // plain reason. Data and Workspace logins are never touched,
    // and uninstalling is never suggested.

    private fun installedVersionCode(): Long = try {
        @Suppress("DEPRECATION")
        val info = packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else info.versionCode.toLong()
    } catch (e: Exception) {
        0L
    }

    private fun updateDir(): File = File(cacheDir, UpdateFileProvider.UPDATE_DIR)

    private fun updateFileFor(release: Logic.UpdateRelease): File =
        File(updateDir(), release.assetName)

    private fun updateErrorText(failure: Logic.UpdateFailure?): String =
        when (failure) {
            Logic.UpdateFailure.NO_INTERNET -> t.updateErrorNoInternet
            Logic.UpdateFailure.BAD_RELEASE -> t.updateErrorBadRelease
            Logic.UpdateFailure.SIZE_MISMATCH -> t.updateErrorSize
            Logic.UpdateFailure.HASH_MISMATCH -> t.updateErrorHash
            Logic.UpdateFailure.WRONG_PACKAGE -> t.updateErrorPackage
            Logic.UpdateFailure.VERSION_NOT_NEWER -> t.updateErrorVersion
            Logic.UpdateFailure.SIGNING_MISMATCH -> t.updateErrorSigning
            else -> t.updateErrorGeneric
        }

    private fun updateOnUi(action: () -> Unit) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) action()
        }
    }

    /** The update part of the Settings about card, by state. */
    private fun renderUpdateSection(about: LinearLayout) {
        updateStatusView = null
        updateProgressView = null
        val release = updateRelease
        fun versionSizeLine(): String =
            t.versionLabel + ": " + (release?.versionName ?: "") +
                " • " + t.updateSizeLabel + " " +
                Logic.formatUpdateSize(release?.sizeBytes ?: 0L)
        about.addView(spacer(10))
        when (updateState) {
            Logic.UpdateState.IDLE -> {
                about.addView(button(t.checkForUpdates, primary = true) {
                    startUpdateCheck()
                })
            }
            Logic.UpdateState.CHECKING -> {
                about.addView(text(t.updateChecking, 14f, pal.muted))
                about.addView(spacer(8))
                about.addView(button(t.checkForUpdates, primary = true) {
                    startUpdateCheck()
                }.apply { isEnabled = false; alpha = 0.55f })
            }
            Logic.UpdateState.UPDATE_AVAILABLE -> {
                about.addView(
                    text(
                        t.updateAvailableTitle + " — v" +
                            (release?.versionName ?: ""),
                        15f, pal.green, bold = true
                    )
                )
                about.addView(spacer(4))
                about.addView(text(versionSizeLine(), 13.5f, pal.muted))
                about.addView(spacer(4))
                about.addView(text(t.updateAvailableBody, 13.5f, pal.text))
                about.addView(spacer(8))
                about.addView(button(t.updateDownload, primary = true) {
                    startUpdateDownload()
                })
            }
            Logic.UpdateState.UP_TO_DATE -> {
                about.addView(
                    text(
                        t.updateUpToDate + " " +
                            (installedVersionName() ?: ""),
                        14f, pal.green, bold = true
                    )
                )
                about.addView(spacer(8))
                about.addView(button(t.checkForUpdates, primary = true) {
                    startUpdateCheck()
                })
            }
            Logic.UpdateState.DOWNLOADING -> {
                val total = release?.sizeBytes ?: 0L
                val status = text(
                    updateProgressLine(total), 14f, pal.text, bold = true
                )
                updateStatusView = status
                about.addView(status)
                about.addView(spacer(8))
                val bar = ProgressBar(
                    this, null, android.R.attr.progressBarStyleHorizontal
                ).apply {
                    max = 100
                    progress = Logic.downloadPercent(
                        updateDownloadedBytes, total
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(10)
                    )
                }
                updateProgressView = bar
                about.addView(bar)
                about.addView(spacer(8))
                about.addView(button(t.updateCancelDownload, danger = true) {
                    cancelUpdateDownload()
                })
            }
            Logic.UpdateState.VERIFYING -> {
                about.addView(text(t.updateVerifying, 14f, pal.muted))
                about.addView(spacer(8))
                about.addView(button(t.updateDownload, primary = true) {
                    startUpdateDownload()
                }.apply { isEnabled = false; alpha = 0.55f })
            }
            Logic.UpdateState.READY_TO_INSTALL -> {
                about.addView(
                    text(t.updateReadyTitle, 15f, pal.green, bold = true)
                )
                if (updateReadyFileFound) {
                    about.addView(spacer(4))
                    about.addView(
                        text(t.updateReadyFileFound, 13.5f, pal.muted)
                    )
                }
                about.addView(spacer(4))
                about.addView(text(versionSizeLine(), 13.5f, pal.muted))
                about.addView(spacer(4))
                about.addView(text(t.updateReadyBody, 13.5f, pal.text))
                about.addView(spacer(8))
                about.addView(button(t.updateInstall, primary = true) {
                    startUpdateInstall()
                })
            }
            Logic.UpdateState.NEED_PERMISSION -> {
                about.addView(
                    text(t.updatePermissionTitle, 15f, pal.amber, bold = true)
                )
                about.addView(spacer(4))
                about.addView(text(t.updatePermissionBody, 13.5f, pal.text))
                about.addView(spacer(8))
                about.addView(
                    button(t.updatePermissionOpenSettings, primary = true) {
                        openInstallPermissionSettings()
                    }
                )
                about.addView(spacer(8))
                about.addView(button(t.updateInstall) { startUpdateInstall() })
            }
            Logic.UpdateState.INSTALLING -> {
                about.addView(text(t.updateInstalling, 14f, pal.muted))
                about.addView(spacer(8))
                about.addView(button(t.updateInstall, primary = true) {
                    startUpdateInstall()
                }.apply { isEnabled = false; alpha = 0.55f })
            }
            Logic.UpdateState.INSTALL_NOT_DONE -> {
                about.addView(
                    text(t.updateInstallNotDone, 14f, pal.amber)
                )
                about.addView(spacer(8))
                about.addView(button(t.updateRetryInstall, primary = true) {
                    startUpdateInstall()
                })
                about.addView(spacer(8))
                about.addView(button(t.checkForUpdates) { startUpdateCheck() })
            }
            Logic.UpdateState.FAILED -> {
                about.addView(
                    text(t.updateFailedTitle, 15f, pal.red, bold = true)
                )
                about.addView(spacer(4))
                about.addView(
                    text(updateErrorText(updateFailure), 13.5f, pal.text)
                )
                about.addView(spacer(8))
                about.addView(button(t.updateRetry, primary = true) {
                    if (updateFailedInDownload && updateRelease != null) {
                        startUpdateDownload()
                    } else {
                        startUpdateCheck()
                    }
                })
                if (updateFailedInDownload) {
                    about.addView(spacer(8))
                    about.addView(button(t.checkForUpdates) {
                        startUpdateCheck()
                    })
                }
            }
        }
        // The release page stays as the secondary way, always.
        about.addView(spacer(8))
        about.addView(button(t.updateOpenReleasePage) {
            try {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(Logic.UPDATE_URL))
                )
            } catch (e: Exception) {
                toast(t.cannotOpen)
            }
        })
    }

    private fun updateProgressLine(totalBytes: Long): String =
        t.updateDownloading + " " +
            Logic.downloadPercent(updateDownloadedBytes, totalBytes) +
            "% • " + Logic.formatUpdateSize(updateDownloadedBytes) +
            " / " + Logic.formatUpdateSize(totalBytes)

    /** Step 1: ask GitHub for the latest release of this app only. */
    private fun startUpdateCheck() {
        val next = Logic.nextUpdateState(
            updateState, Logic.UpdateEvent.CHECK_TAPPED
        )
        if (next == updateState) return // busy: second tap does nothing
        updateState = next
        updateFailure = null
        updateFailedInDownload = false
        render()
        Thread {
            var failure: Logic.UpdateFailure? = null
            var release: Logic.UpdateRelease? = null
            try {
                val json = fetchUpdateText(Logic.UPDATE_API_URL)
                release = Logic.parseLatestRelease(json)
                if (release == null) failure = Logic.UpdateFailure.BAD_RELEASE
            } catch (e: IOException) {
                failure = Logic.UpdateFailure.NO_INTERNET
            } catch (e: Exception) {
                failure = Logic.UpdateFailure.GENERIC
            }
            val found = release
            val failed = failure
            updateOnUi {
                if (updateState != Logic.UpdateState.CHECKING) return@updateOnUi
                when {
                    failed != null || found == null -> {
                        updateFailure = failed ?: Logic.UpdateFailure.GENERIC
                        updateState = Logic.nextUpdateState(
                            updateState, Logic.UpdateEvent.CHECK_FAILED
                        )
                        render()
                        toast(updateErrorText(updateFailure))
                    }
                    Logic.isNewerVersion(
                        found.versionName, installedVersionName()
                    ) -> {
                        updateRelease = found
                        updateReadyFileFound = false
                        updateState = Logic.nextUpdateState(
                            updateState, Logic.UpdateEvent.CHECK_FOUND_NEW
                        )
                        render()
                        confirmUpdateDownload(found)
                    }
                    else -> {
                        updateState = Logic.nextUpdateState(
                            updateState, Logic.UpdateEvent.CHECK_UP_TO_DATE
                        )
                        render()
                        toast(
                            t.updateUpToDate + " " +
                                (installedVersionName() ?: "")
                        )
                    }
                }
            }
        }.start()
    }

    /** Version + size confirmation before any download starts. */
    private fun confirmUpdateDownload(release: Logic.UpdateRelease) {
        dialogBuilder()
            .setTitle(t.updateAvailableTitle + " — v" + release.versionName)
            .setMessage(
                t.versionLabel + ": " + release.versionName + "\n" +
                    t.updateSizeLabel + " " +
                    Logic.formatUpdateSize(release.sizeBytes) + "\n\n" +
                    t.updateAvailableBody
            )
            .setPositiveButton(t.updateDownload) { _, _ ->
                startUpdateDownload()
            }
            .setNegativeButton(t.cancel, null)
            .show()
    }

    private fun openUpdateConnection(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty(
            "User-Agent",
            "AI-Accounts-Control/" + (installedVersionName() ?: "1")
        )
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        return connection
    }

    /** Small text answer (the release JSON), size-capped. */
    private fun fetchUpdateText(url: String): String {
        val connection = openUpdateConnection(url)
        updateConnection = connection
        try {
            if (connection.responseCode != 200) {
                throw IOException("HTTP " + connection.responseCode)
            }
            val bytes = connection.inputStream.use { input ->
                val buffer = ByteArray(16384)
                val out = java.io.ByteArrayOutputStream()
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > 1024 * 1024) {
                        throw IOException("Answer too large")
                    }
                }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            connection.disconnect()
            if (updateConnection === connection) updateConnection = null
        }
    }

    /** Step 2: download inside the app, progress + cancel. */
    private fun startUpdateDownload() {
        val release = updateRelease ?: return
        val next = Logic.nextUpdateState(
            updateState, Logic.UpdateEvent.DOWNLOAD_TAPPED
        )
        if (next == updateState) return // busy: second tap does nothing
        updateState = next
        updateFailure = null
        updateFailedInDownload = true
        updateCancelRequested = false
        updateDownloadedBytes = 0L
        render()
        Thread { downloadUpdateFile(release) }.start()
    }

    private fun cancelUpdateDownload() {
        if (updateState != Logic.UpdateState.DOWNLOADING) return
        updateCancelRequested = true
        try {
            updateConnection?.disconnect()
        } catch (e: Exception) {
            // The download thread settles the state either way.
        }
    }

    private fun downloadUpdateFile(release: Logic.UpdateRelease) {
        val dir = updateDir()
        val partFile = File(dir, release.assetName + ".part")
        val finalFile = updateFileFor(release)
        var failure: Logic.UpdateFailure? = null
        try {
            if (!dir.exists()) dir.mkdirs()
            var url = release.downloadUrl
            var redirects = 0
            var done = false
            while (!done) {
                val connection = openUpdateConnection(url)
                updateConnection = connection
                try {
                    val code = connection.responseCode
                    if (code == 301 || code == 302 || code == 303 ||
                        code == 307 || code == 308
                    ) {
                        val location = connection.getHeaderField("Location")
                        if (location == null ||
                            !Logic.isAllowedUpdateRedirect(location) ||
                            ++redirects > 5
                        ) {
                            throw IOException("Redirect refused")
                        }
                        url = location
                        continue
                    }
                    if (code != 200) throw IOException("HTTP $code")
                    val declared = connection.contentLengthLong
                    if (declared > 0L && declared != release.sizeBytes) {
                        failure = Logic.UpdateFailure.SIZE_MISMATCH
                        break
                    }
                    connection.inputStream.use { input ->
                        partFile.outputStream().use { output ->
                            val buffer = ByteArray(16384)
                            var total = 0L
                            var lastPercent = -1
                            while (true) {
                                if (updateCancelRequested) {
                                    throw IOException("Cancelled")
                                }
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > release.sizeBytes) {
                                    failure =
                                        Logic.UpdateFailure.SIZE_MISMATCH
                                    break
                                }
                                output.write(buffer, 0, read)
                                updateDownloadedBytes = total
                                val percent = Logic.downloadPercent(
                                    total, release.sizeBytes
                                )
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    updateOnUi {
                                        updateStatusView?.text =
                                            updateProgressLine(
                                                release.sizeBytes
                                            )
                                        updateProgressView?.progress = percent
                                    }
                                }
                            }
                            output.flush()
                        }
                    }
                    done = true
                } finally {
                    connection.disconnect()
                    if (updateConnection === connection) {
                        updateConnection = null
                    }
                }
            }
            if (failure == null && !updateCancelRequested) {
                // Step 3: verify before the file may install.
                updateOnUi {
                    if (updateState == Logic.UpdateState.DOWNLOADING) {
                        updateState = Logic.nextUpdateState(
                            updateState, Logic.UpdateEvent.DOWNLOAD_DONE
                        )
                        render()
                    }
                }
                failure = verifyUpdateFile(partFile, release)
            }
        } catch (e: IOException) {
            if (!updateCancelRequested && failure == null) {
                failure = Logic.UpdateFailure.NO_INTERNET
            }
        } catch (e: Exception) {
            if (!updateCancelRequested && failure == null) {
                failure = Logic.UpdateFailure.GENERIC
            }
        }
        if (failure == null && !updateCancelRequested) {
            if (finalFile.exists()) finalFile.delete()
            if (partFile.renameTo(finalFile)) {
                // Only the newest verified file stays in cache.
                dir.listFiles()?.forEach { old ->
                    if (old.name != finalFile.name &&
                        old.name.endsWith(".apk")
                    ) {
                        old.delete()
                    }
                }
                saveReadyUpdateMetadata(release)
            } else {
                failure = Logic.UpdateFailure.GENERIC
            }
        }
        if (failure != null || updateCancelRequested) {
            // A file that failed a check is never kept for install
            // and never handed to the installer.
            partFile.delete()
        }
        val failed = failure
        updateOnUi {
            when {
                updateCancelRequested -> {
                    updateState = Logic.nextUpdateState(
                        Logic.UpdateState.DOWNLOADING,
                        Logic.UpdateEvent.DOWNLOAD_CANCELLED
                    )
                    render()
                    toast(t.updateDownloadCancelled)
                }
                failed != null -> {
                    updateFailure = failed
                    updateState = Logic.nextUpdateState(
                        Logic.UpdateState.VERIFYING,
                        Logic.UpdateEvent.VERIFY_FAILED
                    )
                    render()
                    toast(updateErrorText(failed))
                }
                else -> {
                    act(
                        AllTexts.urdu.updateActDownloaded,
                        AllTexts.english.updateActDownloaded,
                        "v" + release.versionName
                    )
                    save()
                    updateState = Logic.nextUpdateState(
                        Logic.UpdateState.VERIFYING,
                        Logic.UpdateEvent.VERIFY_OK
                    )
                    render()
                    toast(t.updateReadyTitle + " — v" + release.versionName)
                }
            }
        }
    }

    /**
     * Every check on a downloaded file: exact size, SHA-256 digest,
     * this app's package, versionCode above the installed one, and
     * the same signing certificate as the installed app.
     */
    private fun verifyUpdateFile(
        file: File, release: Logic.UpdateRelease
    ): Logic.UpdateFailure? {
        val actualSha = try {
            sha256OfFile(file)
        } catch (e: Exception) {
            return Logic.UpdateFailure.GENERIC
        }
        Logic.checkDownloadedFile(
            release.sizeBytes, file.length(), release.sha256, actualSha
        )?.let { return it }
        return verifyArchiveApk(file)
    }

    /** Package / versionCode / signing check of an APK file. */
    private fun verifyArchiveApk(file: File): Logic.UpdateFailure? {
        val archive = archivePackageInfo(file)
            ?: return Logic.UpdateFailure.GENERIC
        val archiveCode = if (Build.VERSION.SDK_INT >= 28) {
            archive.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archive.versionCode.toLong()
        }
        val failure = Logic.checkArchiveApk(
            archive.packageName, archiveCode, installedVersionCode(),
            signingDigests(archive) == installedSigningDigests() &&
                signingDigests(archive).isNotEmpty()
        )
        if (failure == null) updateReadyVersionCode = archiveCode
        return failure
    }

    private fun archivePackageInfo(file: File): PackageInfo? = try {
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        packageManager.getPackageArchiveInfo(file.absolutePath, flags)
    } catch (e: Exception) {
        null
    }

    private fun installedSigningDigests(): Set<String> = try {
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        signingDigests(packageManager.getPackageInfo(packageName, flags))
    } catch (e: Exception) {
        emptySet()
    }

    /** SHA-256 of each signing certificate, as lowercase hex. */
    private fun signingDigests(info: PackageInfo): Set<String> {
        val certs: List<ByteArray> = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
                ?.map { it.toByteArray() } ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.map { it.toByteArray() } ?: emptyList()
        }
        return certs.map { bytes ->
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }.toSet()
    }

    private fun sha256OfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16384)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest()
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun saveReadyUpdateMetadata(release: Logic.UpdateRelease) {
        prefs().edit()
            .putString("update_ready_version", release.versionName)
            .putLong("update_ready_size", release.sizeBytes)
            .putString("update_ready_sha256", release.sha256)
            .putLong("update_ready_code", updateReadyVersionCode)
            .commit()
    }

    private fun clearReadyUpdateMetadata() {
        prefs().edit()
            .remove("update_ready_version")
            .remove("update_ready_size")
            .remove("update_ready_sha256")
            .remove("update_ready_code")
            .commit()
    }

    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    /** Step 4: one system installer, over the old app. */
    private fun startUpdateInstall() {
        val release = updateRelease ?: return
        if (updateState != Logic.UpdateState.READY_TO_INSTALL &&
            updateState != Logic.UpdateState.INSTALL_NOT_DONE &&
            updateState != Logic.UpdateState.NEED_PERMISSION
        ) {
            return // busy or nothing ready: second tap does nothing
        }
        val file = updateFileFor(release)
        if (!file.isFile) {
            updateFailure = Logic.UpdateFailure.GENERIC
            updateFailedInDownload = false
            updateState = Logic.UpdateState.FAILED
            render()
            toast(updateErrorText(updateFailure))
            return
        }
        if (!canInstallPackages()) {
            updateState = Logic.nextUpdateState(
                updateState, Logic.UpdateEvent.PERMISSION_MISSING
            )
            render()
            dialogBuilder()
                .setTitle(t.updatePermissionTitle)
                .setMessage(t.updatePermissionBody)
                .setPositiveButton(t.updatePermissionOpenSettings) { _, _ ->
                    openInstallPermissionSettings()
                }
                .setNegativeButton(t.cancel, null)
                .show()
            return
        }
        val next = Logic.nextUpdateState(
            updateState, Logic.UpdateEvent.INSTALL_TAPPED
        )
        if (next != Logic.UpdateState.INSTALLING) {
            // From NEED_PERMISSION with permission now granted, the
            // same verified file goes ahead in this one tap.
            updateState = Logic.UpdateState.READY_TO_INSTALL
            startUpdateInstall()
            return
        }
        updateState = next
        prefs().edit()
            .putLong("update_pending_code", updateReadyVersionCode)
            .putString("update_pending_version", release.versionName)
            .commit()
        act(
            AllTexts.urdu.updateActInstallStarted,
            AllTexts.english.updateActInstallStarted,
            "v" + release.versionName
        )
        save()
        render()
        val uri = Uri.Builder()
            .scheme("content")
            .authority(UpdateFileProvider.AUTHORITY)
            .appendPath(release.assetName)
            .build()
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, UpdateFileProvider.APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri(release.assetName, uri)
        }
        try {
            updateInstallerLaunched = true
            startActivity(intent)
        } catch (e: Exception) {
            updateInstallerLaunched = false
            updateState = Logic.nextUpdateState(
                updateState, Logic.UpdateEvent.RETURNED_NOT_INSTALLED
            )
            render()
            toast(updateErrorText(Logic.UpdateFailure.GENERIC))
        }
    }

    private fun openInstallPermissionSettings() {
        updateAwaitingPermission = true
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (e: Exception) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                )
            } catch (e2: Exception) {
                updateAwaitingPermission = false
                toast(t.cannotOpen)
            }
        }
    }

    /**
     * Back from the installer or the permission setting. True when
     * the update state was settled here and the screen repainted.
     * A second automatic installer is never launched from here,
     * except the one install babar already asked for once the
     * permission he just granted makes it possible.
     */
    private fun handleUpdateOnResume(): Boolean {
        if (updateState == Logic.UpdateState.INSTALLING &&
            updateInstallerLaunched
        ) {
            updateInstallerLaunched = false
            // Still this same old version running: the install did
            // not finish. Say so plainly; retry uses the same file.
            updateState = Logic.nextUpdateState(
                updateState, Logic.UpdateEvent.RETURNED_NOT_INSTALLED
            )
            return true
        }
        if (updateState == Logic.UpdateState.NEED_PERMISSION &&
            updateAwaitingPermission
        ) {
            updateAwaitingPermission = false
            if (canInstallPackages()) {
                updateState = Logic.nextUpdateState(
                    updateState, Logic.UpdateEvent.PERMISSION_GRANTED
                )
                render(restoreKeyboard = true)
                startUpdateInstall()
            }
            return true
        }
        return false
    }

    /**
     * Fresh start: if the pending install really landed, say so and
     * clean the cache file; else recognise a verified ready file
     * from before (version + hash checked again) so babar can
     * install without downloading again.
     */
    private fun handleUpdateOnStart() {
        val p = prefs()
        val pendingCode = p.getLong("update_pending_code", 0L)
        val pendingVersion = p.getString("update_pending_version", null)
        if (pendingCode > 0L && installedVersionCode() >= pendingCode) {
            p.edit().remove("update_pending_code")
                .remove("update_pending_version").commit()
            val readyVersion = p.getString("update_ready_version", null)
            if (readyVersion != null) {
                File(updateDir(), Logic.updateAssetName(readyVersion))
                    .delete()
            }
            clearReadyUpdateMetadata()
            updateState = Logic.UpdateState.UP_TO_DATE
            act(
                AllTexts.urdu.updateActDone,
                AllTexts.english.updateActDone,
                "v" + (pendingVersion ?: installedVersionName() ?: "")
            )
            save()
            toast(
                t.updateSuccess + " " + (installedVersionName() ?: "")
            )
            if (tab == Tab.SETTINGS) render()
            return
        }
        val readyVersion = p.getString("update_ready_version", null)
            ?: return
        val readySize = p.getLong("update_ready_size", 0L)
        val readySha = p.getString("update_ready_sha256", null) ?: return
        if (Logic.versionParts(readyVersion) == null || readySize <= 0L) {
            clearReadyUpdateMetadata()
            return
        }
        val release = Logic.UpdateRelease(
            tag = "v$readyVersion",
            versionName = readyVersion,
            assetName = Logic.updateAssetName(readyVersion),
            downloadUrl = Logic.updateDownloadUrl(readyVersion),
            sizeBytes = readySize,
            sha256 = readySha
        )
        Thread {
            val file = updateFileFor(release)
            val failure = if (file.isFile) {
                verifyUpdateFile(file, release)
            } else {
                Logic.UpdateFailure.GENERIC
            }
            updateOnUi {
                if (updateState != Logic.UpdateState.IDLE) {
                    return@updateOnUi
                }
                if (failure == null) {
                    updateRelease = release
                    updateReadyFileFound = true
                    updateState = if (pendingCode > 0L) {
                        Logic.UpdateState.INSTALL_NOT_DONE
                    } else {
                        Logic.UpdateState.READY_TO_INSTALL
                    }
                    if (tab == Tab.SETTINGS) render()
                } else {
                    // Stale or broken cache file: never offered.
                    file.delete()
                    clearReadyUpdateMetadata()
                    if (pendingCode > 0L) {
                        prefs().edit().remove("update_pending_code")
                            .remove("update_pending_version").commit()
                    }
                }
            }
        }.start()
    }

    // ---------- settings / backup ----------

    private fun renderSettings() {
        val langCard = card()
        langCard.addView(text(t.language, 16f, pal.text, bold = true))
        langCard.addView(spacer(8))
        langCard.addView(row(
            button("اردو", primary = urdu) { urdu = true; savePrefsOnly(); render() },
            button("English", primary = !urdu) { urdu = false; savePrefsOnly(); render() }
        ))
        langCard.addView(spacer(12))
        langCard.addView(text(t.theme, 16f, pal.text, bold = true))
        langCard.addView(spacer(8))
        langCard.addView(row(
            button(t.themeSystem, primary = themeChoice == "system") {
                themeChoice = "system"; savePrefsOnly(); render()
            },
            button(t.dark, primary = themeChoice == "dark") {
                themeChoice = "dark"; savePrefsOnly(); render()
            },
            button(t.light, primary = themeChoice == "light") {
                themeChoice = "light"; savePrefsOnly(); render()
            }
        ))
        content.addView(langCard)

        val backupCard = card()
        backupCard.addView(text(t.backupTitle, 16f, pal.text, bold = true))
        backupCard.addView(spacer(4))
        backupCard.addView(text(t.backupBody, 13.5f, pal.muted))
        backupCard.addView(spacer(6))
        val lastBackupAt = prefs().getLong("last_backup_at", 0L)
        backupCard.addView(
            text(
                if (lastBackupAt > 0L) {
                    t.lastBackupAt + " " + formatTime(lastBackupAt)
                } else t.backupNever,
                13.5f, if (backupReminderDueNow()) pal.amber else pal.muted
            )
        )
        backupCard.addView(spacer(6))
        backupCard.addView(text(t.backupUninstallWarning, 13.5f, pal.amber))
        backupCard.addView(spacer(6))
        // Data size once per Settings render: counts and the backup
        // file size, with a clear warning before it can grow past the
        // size that still fits back through import.
        val dataBytes = backupBytes()
        val dataTooLarge = Logic.backupTooLargeForNew(dataBytes)
        backupCard.addView(
            text(
                t.dataSize + ": " + Logic.formatDataSize(dataBytes) +
                    "  ·  " + t.totalAccounts + ": " + data.accounts.size +
                    "  ·  " + t.commands + ": " + data.commands.size,
                13.5f, if (dataTooLarge) pal.amber else pal.muted
            )
        )
        if (dataTooLarge) {
            backupCard.addView(spacer(4))
            backupCard.addView(text(t.dataSizeWarn, 13.5f, pal.amber))
        }
        backupCard.addView(spacer(10))
        backupCard.addView(button(t.exportShare, primary = true) { shareBackup() })
        backupCard.addView(spacer(6))
        backupCard.addView(button(t.exportFile) { exportToFile() })
        backupCard.addView(spacer(6))
        backupCard.addView(button(t.importFile) { importFromFile() })
        if (prefs().contains("data_before_import")) {
            backupCard.addView(spacer(6))
            val snapshotAt = prefs().getLong("data_before_import_at", 0L)
            val undoLabel = t.undoImport +
                if (snapshotAt > 0L) "\n" + formatTime(snapshotAt) else ""
            backupCard.addView(button(undoLabel) {
                val snapshot = prefs().getString("data_before_import", null)
                val restored = snapshot?.let { Store.fromJson(it) }
                if (restored == null) {
                    // A broken snapshot must not leave a stuck button forever.
                    prefs().edit().remove("data_before_import")
                        .remove("data_before_import_at").commit()
                    render()
                    toast(t.importInvalid)
                } else {
                    dialogBuilder()
                        .setTitle(t.undoImport)
                        .setMessage(
                            t.totalAccounts + ": " + restored.accounts.size +
                                "  ·  " + t.commands + ": " + restored.commands.size +
                                if (snapshotAt > 0L) "\n" + formatTime(snapshotAt) else ""
                        )
                        .setPositiveButton(t.save) { _, _ ->
                            data = restored
                            search = ""; commandSearch = ""; filter = Filter.ALL; commandFilter = null
                            // Remove the snapshot only after the save succeeds.
                            if (save()) {
                                prefs().edit().remove("data_before_import")
                                    .remove("data_before_import_at").commit()
                                clearUndoSlots()
                                toast(t.undoImportDone)
                            }
                            render()
                        }
                        .setNegativeButton(t.cancel, null)
                        .show()
                }
            })
        }
        content.addView(backupCard)

        val corruptJson = prefs().getString("data_corrupt_backup", null)
        if (!corruptJson.isNullOrBlank()) {
            val corruptCard = card()
            corruptCard.addView(text(t.corruptTitle, 16f, pal.amber, bold = true))
            corruptCard.addView(spacer(4))
            val corruptAt = prefs().getLong("data_corrupt_at", 0L)
            corruptCard.addView(text(
                t.corruptBody +
                    if (corruptAt > 0L) "\n" + formatTime(corruptAt) else "",
                13.5f, pal.muted
            ))
            corruptCard.addView(spacer(10))
            corruptCard.addView(button(t.corruptShare) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "ai-accounts-control-broken-copy.json")
                    putExtra(Intent.EXTRA_TEXT, corruptJson)
                }
                try {
                    startActivity(Intent.createChooser(intent, t.corruptShare))
                } catch (e: Exception) {
                    toast(t.cannotOpen)
                }
            })
            corruptCard.addView(spacer(6))
            corruptCard.addView(button(t.corruptRestore) {
                val restored = Store.fromJson(corruptJson)
                if (restored == null) {
                    toast(t.corruptStillBroken)
                } else {
                    dialogBuilder()
                        .setTitle(t.corruptRestore)
                        .setMessage(
                            t.totalAccounts + ": " + restored.accounts.size +
                                "  ·  " + t.commands + ": " + restored.commands.size
                        )
                        .setPositiveButton(t.save) { _, _ ->
                            // Snapshot current data first, so this restore
                            // can itself be undone from Settings.
                            val snapshotOk = prefs().edit()
                                .putString(
                                    "data_before_import",
                                    Store.toJson(
                                        data, System.currentTimeMillis(),
                                        pretty = false,
                                    includeProxyTest = true
                                    )
                                )
                                .putLong(
                                    "data_before_import_at",
                                    System.currentTimeMillis()
                                )
                                .commit()
                            if (!snapshotOk) {
                                toast(t.saveFailed)
                            } else {
                                data = restored
                                search = ""; commandSearch = ""; filter = Filter.ALL; commandFilter = null
                                if (save()) {
                                    prefs().edit().remove("data_corrupt_backup")
                                        .remove("data_corrupt_at").commit()
                                    clearUndoSlots()
                                    toast(t.corruptRestored)
                                }
                                render()
                            }
                        }
                        .setNegativeButton(t.cancel, null)
                        .show()
                }
            })
            corruptCard.addView(spacer(6))
            corruptCard.addView(button(t.corruptDelete, danger = true) {
                dialogBuilder()
                    .setTitle(t.corruptDelete)
                    .setMessage(t.corruptBody)
                    .setPositiveButton(t.delete) { _, _ ->
                        prefs().edit().remove("data_corrupt_backup")
                            .remove("data_corrupt_at").commit()
                        render()
                        toast(t.corruptDeleted)
                    }
                    .setNegativeButton(t.cancel, null)
                    .show()
            })
            content.addView(corruptCard)
        }

        val honesty = card()
        honesty.addView(text(t.honestyTitle, 16f, pal.amber, bold = true))
        honesty.addView(spacer(4))
        honesty.addView(text(t.honestyBody, 14f, pal.text))
        content.addView(honesty)

        val about = card()
        val stats = Logic.stats(data, System.currentTimeMillis())
        about.addView(text(t.appName, 16f, pal.text, bold = true))
        about.addView(
            text(
                Logic.versionLine(
                    t.versionLabel, installedVersionName(),
                    t.totalAccounts, stats.totalAccounts,
                    t.commands, data.commands.size
                ),
                13.5f, pal.muted
            )
        )
        about.addView(spacer(6))
        about.addView(text(t.checkForUpdatesBody, 13.5f, pal.muted))
        renderUpdateSection(about)
        content.addView(about)

        content.addView(button(t.deleteAll, danger = true) {
            dialogBuilder()
                .setTitle(t.deleteAllTitle)
                .setMessage(t.deleteAllBody)
                .setPositiveButton(t.delete) { _, _ ->
                    // Workspace logins belong to these accounts: an
                    // explicit delete-all removes their profiles too,
                    // so no login is left behind on the phone.
                    val profileNames = data.accounts.map {
                        Logic.profileNameFor(it.id)
                    }
                    data = AppData()
                    search = ""
                    commandSearch = ""
                    filter = Filter.ALL
                    commandFilter = null
                    // Save the empty data first; only then remove the
                    // broken copy and snapshot, so a failed save cannot
                    // destroy the only recovery copies.
                    if (save()) {
                        // Undo copies and backup times go too: erased data
                        // must not come back, and an old backup time would
                        // hide the reminder for the new data.
                        undoCache.clear()
                        if (WebViewFeature.isFeatureSupported(
                                WebViewFeature.MULTI_PROFILE
                            )
                        ) {
                            try {
                                val store = ProfileStore.getInstance()
                                for (name in profileNames) {
                                    try {
                                        store.deleteProfile(name)
                                    } catch (e: Exception) {
                                        // Already gone is fine.
                                    }
                                }
                            } catch (e: Exception) {
                                // Data is already erased; a profile
                                // failure must not crash Settings.
                            }
                        }
                        selectedAgentId = null
                        activityProject = null
                        prefs().edit()
                            .remove("mission_draft")
                            .remove("mission_draft_project")
                            .remove("data_corrupt_backup").remove("data_corrupt_at")
                            .remove("data_before_import").remove("data_before_import_at")
                            .remove("deleted_account_undo").remove("deleted_account_at")
                            .remove("deleted_command_undo").remove("deleted_command_at")
                            .remove("last_backup_at")
                            .remove("last_workspace_account")
                            .remove("backup_reminder_snooze_until")
                            .commit()
                        toast(t.deleted)
                    }
                    render()
                }
                .setNegativeButton(t.cancel, null)
                .show()
        })
    }

    private fun backupJson(): String = Store.toJson(data, System.currentTimeMillis())

    private fun shareBackup() {
        // Send a real file, not long text: other apps can cut long text off
        // and silently break the backup.
        try {
            val file = File(cacheDir, BackupFileProvider.BACKUP_NAME)
            file.writeText(backupJson())
            val uri = Uri.parse(
                "content://${BackupFileProvider.AUTHORITY}/${BackupFileProvider.BACKUP_NAME}"
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_SUBJECT, BackupFileProvider.BACKUP_NAME)
                putExtra(Intent.EXTRA_STREAM, uri)
                // Chooser receivers that read the URI from ClipData need the
                // grant there too, or the share fails with SecurityException.
                clipData = ClipData.newUri(contentResolver, BackupFileProvider.BACKUP_NAME, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, t.exportShare))
            // The chooser may still be cancelled, so sharing does not
            // count as a backup and never silences the reminder. Only a
            // file export that really wrote the file records the time.
        } catch (e: Exception) {
            toast(t.cannotOpen)
        }
    }

    private fun exportToFile() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "ai-accounts-control-backup.json")
        }
        try {
            startActivityForResult(intent, REQUEST_EXPORT)
        } catch (e: Exception) {
            toast(t.cannotOpen)
        }
    }

    private fun importFromFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(intent, REQUEST_IMPORT)
        } catch (e: Exception) {
            toast(t.cannotOpen)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, result: Intent?) {
        super.onActivityResult(requestCode, resultCode, result)
        if (resultCode != RESULT_OK) return
        val uri = result?.data ?: return
        when (requestCode) {
            REQUEST_EXPORT -> {
                try {
                    val stream = contentResolver.openOutputStream(uri)
                    if (stream == null) {
                        toast(t.cannotOpen)
                    } else {
                        stream.use { out ->
                            out.write(backupJson().toByteArray(Charsets.UTF_8))
                        }
                        prefs().edit()
                            .putLong("last_backup_at", System.currentTimeMillis())
                            .commit()
                        toast(t.exportDone)
                        render()
                    }
                } catch (e: Exception) {
                    toast(t.cannotOpen)
                }
            }
            REQUEST_IMPORT -> {
                var fileTooBig = false
                val text = try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        // Cap the read so a huge wrong file cannot kill the
                        // app. Too big gets its own clear message, apart
                        // from a file that is simply not this app's backup.
                        val limit = 5 * 1024 * 1024
                        val buffer = ByteArray(limit + 1)
                        var read = 0
                        while (read <= limit) {
                            val n = input.read(buffer, read, buffer.size - read)
                            if (n < 0) break
                            read += n
                        }
                        if (read > limit) {
                            fileTooBig = true
                            null
                        } else String(buffer, 0, read, Charsets.UTF_8)
                    }
                } catch (e: Exception) {
                    null
                }
                if (fileTooBig) {
                    toast(t.importTooBig)
                    return
                }
                val report = if (text.isNullOrBlank()) null else Store.parseReport(text)
                if (report == null) {
                    toast(t.importInvalid)
                    return
                }
                if (report.oversizeTotal > 0) {
                    // Hard ceiling: the whole file is refused with the
                    // exact over-limit count, before any snapshot, so
                    // current data and the file both stay safe. A partial
                    // import would strand records inside the file.
                    dialogBuilder()
                        .setTitle(t.importTitle)
                        .setMessage(
                            t.importTooMany + " " + report.oversizeTotal +
                                "\n" + t.totalAccounts + ": " +
                                report.data.accounts.size +
                                "  ·  " + t.commands + ": " +
                                report.data.commands.size
                        )
                        .setPositiveButton("OK", null)
                        .show()
                    return
                }
                val parsed = report.data
                val details = StringBuilder()
                details.append(t.importBody)
                if (report.exportedAt > 0L) {
                    details.append("\n").append(t.importExportedAt).append(" ")
                        .append(formatTime(report.exportedAt))
                }
                details.append("\n").append(t.totalAccounts).append(": ")
                    .append(parsed.accounts.size)
                    .append("  ·  ").append(t.commands).append(": ")
                    .append(parsed.commands.size)
                if (report.droppedTotal > 0) {
                    details.append("\n").append(t.importDropped).append(" ")
                        .append(report.droppedTotal)
                }
                if (report.duplicateNames > 0) {
                    details.append("\n").append(t.importDuplicateNames).append(" ")
                        .append(report.duplicateNames)
                }
                if (report.invalidProxies > 0) {
                    details.append("\n").append(t.importInvalidProxies)
                        .append(" ").append(report.invalidProxies)
                }
                // Above the new-record limit but inside the hard ceiling
                // the import is allowed; warn plainly that new records
                // wait until the count or size comes down.
                val importBytes = text?.toByteArray(Charsets.UTF_8)?.size ?: 0
                if (report.overUiLimit ||
                    Logic.backupTooLargeForNew(importBytes)
                ) {
                    details.append("\n\n").append(t.importOverLimit)
                }
                dialogBuilder()
                    .setTitle(t.importTitle)
                    .setMessage(details.toString())
                    .setPositiveButton(t.importFile) { _, _ ->
                        // Snapshot current data first, so a wrong restore
                        // can be undone from Settings.
                        val snapshotOk = prefs().edit()
                            .putString(
                                "data_before_import",
                                Store.toJson(
                                    data, System.currentTimeMillis(),
                                    pretty = false,
                                includeProxyTest = true
                                )
                            )
                            .putLong("data_before_import_at", System.currentTimeMillis())
                            .commit()
                        if (!snapshotOk) {
                            toast(t.saveFailed)
                            return@setPositiveButton
                        }
                        data = parsed
                        search = ""
                        commandSearch = ""
                        filter = Filter.ALL
                        commandFilter = null
                        act(AllTexts.urdu.actImported, AllTexts.english.actImported, t.appName)
                        val saved = save()
                        if (saved) {
                            clearUndoSlots()
                            toast(t.importDone)
                        }
                        render()
                    }
                    .setNegativeButton(t.cancel, null)
                    .show()
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_ADD = "open_add_account"
        private const val REQUEST_EXPORT = 1001
        private const val REQUEST_IMPORT = 1002
    }
}
