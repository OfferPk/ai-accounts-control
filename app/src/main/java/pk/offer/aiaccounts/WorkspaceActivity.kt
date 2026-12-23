package pk.offer.aiaccounts

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PersistableBundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import pk.offer.aiaccounts.core.Account
import pk.offer.aiaccounts.core.AccountState
import pk.offer.aiaccounts.core.AllTexts
import pk.offer.aiaccounts.core.AppData
import pk.offer.aiaccounts.core.Logic
import pk.offer.aiaccounts.core.PaletteColors
import pk.offer.aiaccounts.core.Store
import pk.offer.aiaccounts.core.Texts

/**
 * Workspace (v1.30): every account logs in once inside the app, in
 * its own WebView profile, so Muse 1 / Muse 2 / Muse 3 never mix
 * and never log each other out, and the login is still there after
 * the app is closed and opened again. One tap on the top rail
 * switches account.
 *
 * Hard rules:
 * - The app never reads, writes or backs up a password or a session
 *   cookie. Profile storage belongs to the WebView system; the app
 *   only names the profile (from the stable account id) and, on the
 *   explicit logout button, deletes that one profile.
 * - No auto-login, no scraping: pages load exactly as the service
 *   serves them and babar logs in himself.
 * - If the phone WebView is too old for separate profiles, a clear
 *   notice says to update Android System WebView from the Play
 *   Store, with a browser fallback. There is never a silent shared
 *   profile, because that would mix logins.
 * - Proxy (v1.32): AndroidX ProxyController is process-wide, so
 *   the one open account's proxy is applied (or cleared) and the
 *   page loads only after the applied callback. Fail-closed: a
 *   proxy that is invalid, unsupported or fails to apply blocks
 *   the page; it never loads directly unless babar explicitly
 *   chooses that on the warning screen. Downloads are stopped for
 *   a proxy account because DownloadManager bypasses the proxy.
 */
class WorkspaceActivity : Activity() {

    private var data = AppData()
    private var urdu = true
    private var themeChoice = "system"
    private val systemNight: Boolean
        get() = (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    private val dark: Boolean get() = Logic.isDark(themeChoice, systemNight)
    private val t: Texts get() = if (urdu) AllTexts.urdu else AllTexts.english
    private val pal: PaletteColors
        get() = if (dark) PaletteColors.dark else PaletteColors.light

    private lateinit var root: LinearLayout
    private var railBox: LinearLayout? = null
    private var proxyBanner: TextView? = null
    private var webHolder: LinearLayout? = null
    private var webView: WebView? = null
    private var currentAccountId: String? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    /** Account whose foreign-link warning babar already accepted here. */
    private var foreignAcceptedId: String? = null
    private var destroyed = false
    /**
     * Bumped on every account load and on destroy. A proxy
     * callback from an older tap sees a stale generation and does
     * nothing, so a slow apply can never load the wrong account
     * or load after the screen closed. This plus destroying the
     * old WebView first guarantees one active WebView.
     */
    private var loadGeneration = 0
    private val mainExecutor = java.util.concurrent.Executor { command ->
        android.os.Handler(android.os.Looper.getMainLooper())
            .post(command)
    }

    private fun prefs() =
        getSharedPreferences("ai_accounts_control", Context.MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadPrefs()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(root)
        val startId = savedInstanceState?.getString(EXTRA_ACCOUNT_ID)
            ?: intent?.getStringExtra(EXTRA_ACCOUNT_ID)
        val start = startId?.let { data.accountById(it) }
            ?: Logic.workspaceStartAccount(
                data, null, prefs().getString("last_workspace_account", null)
            )
        if (start == null) {
            toast(t.workspaceNoAccount)
            finish()
            return
        }
        buildChrome()
        openAccount(start, firstOpen = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_ACCOUNT_ID, currentAccountId)
    }

    override fun onResume() {
        super.onResume()
        // The account may have been deleted (or renamed) while the
        // workspace was away: re-read the shared data honestly.
        loadPrefs()
        val current = currentAccountId?.let { data.accountById(it) }
        if (currentAccountId != null && current == null && !destroyed) {
            toast(t.workspaceAccountGone)
            finish()
            return
        }
        webView?.onResume()
        refreshRail()
    }

    override fun onPause() {
        // Login barqarar (v1.33): cookies disk par likh do, taake
        // app band ya kill honay par bhi har account ka login
        // mehfooz rahe. App cookie parhta nahi, sirf flush kehta hai.
        flushCookies()
        webView?.onPause()
        super.onPause()
    }

    private fun flushCookies() {
        try {
            CookieManager.getInstance().flush()
        } catch (e: Exception) {
            // Flush must never crash leaving the screen.
        }
    }

    override fun onDestroy() {
        destroyed = true
        loadGeneration++
        // Leaving the Workspace clears the proxy override, so no
        // later WebView in this process inherits this account's
        // proxy. Nothing loads after this; the callback is empty.
        clearProxyOverrideQuietly()
        // A pending file chooser must never be left hanging.
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        destroyWebView()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val view = webView
        if (view != null && view.canGoBack()) {
            view.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onActivityResult(
        requestCode: Int, resultCode: Int, result: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, result)
        if (requestCode != REQUEST_FILE) return
        val callback = fileCallback ?: return
        fileCallback = null
        if (resultCode != RESULT_OK || result == null) {
            // Cancelled: tell the page, so it is not stuck waiting.
            callback.onReceiveValue(null)
            return
        }
        val uris = mutableListOf<Uri>()
        val clip = result.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        }
        if (uris.isEmpty()) result.data?.let { uris.add(it) }
        callback.onReceiveValue(
            if (uris.isEmpty()) null else uris.toTypedArray()
        )
    }

    // ---------- shared data (same prefs file as MainActivity) ----------

    private fun loadPrefs() {
        val p = prefs()
        urdu = p.getString("lang", "ur") != "en"
        themeChoice = p.getString("theme", null)
            ?: if (p.contains("dark")) {
                if (p.getBoolean("dark", true)) "dark" else "light"
            } else "system"
        val json = p.getString("data", null)
        data = if (json.isNullOrBlank()) {
            AppData()
        } else {
            Store.parseReport(json)?.data ?: AppData()
        }
    }

    /** Saves the shared data; a failed save is told, never hidden. */
    private fun save(): Boolean {
        val ok = try {
            prefs().edit()
                .putString(
                    "data",
                    Store.toJson(
                        data, System.currentTimeMillis(), pretty = false,
                        includeProxyTest = true
                    )
                )
                .commit()
        } catch (e: Exception) {
            false
        }
        if (!ok) toast(t.saveFailed)
        return ok
    }

    private fun currentAccount(): Account? =
        currentAccountId?.let { data.accountById(it) }

    // ---------- screen ----------

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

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
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun button(
        label: String, primary: Boolean = false, danger: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        textSize = 13.5f
        isAllCaps = false
        minHeight = dp(48)
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(8), dp(6), dp(8), dp(6))
        when {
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
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        setOnClickListener { onClick() }
    }

    private fun dialogBuilder(): AlertDialog.Builder = AlertDialog.Builder(
        this,
        if (dark) android.R.style.Theme_Material_Dialog
        else android.R.style.Theme_Material_Light_Dialog
    )

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun railStatusColor(status: Logic.RailStatus): Int = when (status) {
        Logic.RailStatus.READY -> pal.headerGreen
        Logic.RailStatus.CREDIT_LOW -> pal.headerAmber
        Logic.RailStatus.RESTING -> pal.headerRed
    }

    /**
     * Top switcher rail + two control rows + the WebView holder.
     * Controls wrap to two rows so 360px screens never collide, and
     * every control is at least 48dp tall for one-hand use.
     */
    private fun buildChrome() {
        root.removeAllViews()
        root.setBackgroundColor(pal.bg)
        root.layoutDirection =
            if (urdu) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        window.statusBarColor = pal.headerBg
        window.navigationBarColor = pal.bg

        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.headerBg)
            setPadding(dp(10), dp(10), dp(10), dp(8))
        }
        strip.addView(text(t.workspaceTitle, 16f, pal.headerText, bold = true))
        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        railBox = rail
        strip.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(rail)
        })
        root.addView(strip)

        // Proxy banner (v1.32): always says whether this page is
        // direct, applying a proxy, through a proxy, or held back.
        val banner = text(t.proxyBannerDirect, 13.5f, pal.text, bold = true)
        banner.setPadding(dp(12), dp(8), dp(12), dp(8))
        banner.setBackgroundColor(pal.chipBg)
        proxyBanner = banner
        root.addView(banner)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.card)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        controls.addView(controlRow(
            button(t.workspaceBack) { onBackPressed() },
            button(t.workspaceReload) {
                val view = webView
                if (view != null) {
                    view.reload()
                } else {
                    // Blocked or still applying: reload retries the
                    // whole fail-closed flow for this account.
                    val account = currentAccount()
                    val url = account?.let { Logic.openUrlFor(it) }
                    if (account != null && url != null) {
                        loadAccount(account, url)
                    }
                }
            },
            button(t.workspaceCopyPending) { copyPendingPrompt() }
        ))
        val second = controlRow(
            button(t.workspaceOpenBrowser) { openInBrowser() },
            button(t.workspaceLogout, danger = true) { confirmLogout() },
            button(t.close) { finish() }
        )
        (second.layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
        controls.addView(second)
        root.addView(controls)

        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        webHolder = holder
        root.addView(
            holder,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        refreshRail()
    }

    private fun controlRow(vararg views: View): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            for (v in views) {
                val lp = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
                )
                lp.marginEnd = dp(6)
                addView(v, lp)
            }
            if (childCount > 0) {
                (getChildAt(childCount - 1).layoutParams
                    as LinearLayout.LayoutParams).marginEnd = 0
            }
        }

    /** One tap switches account; the current one is highlighted. */
    private fun refreshRail() {
        val rail = railBox ?: return
        rail.removeAllViews()
        // Add tile pehle (v1.33): naya Muse account yahin se jodo,
        // dashboard wapas janay ki zaroorat nahi. Form Muse par
        // khulta hai, naam Muse 1/2/3 khud agla khaali number.
        val addTile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(6), dp(4), dp(6))
            isClickable = true
            isFocusable = true
            contentDescription = t.addAgent
            setOnClickListener {
                flushCookies()
                startActivity(
                    Intent(this@WorkspaceActivity, MainActivity::class.java)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                        .putExtra(MainActivity.EXTRA_OPEN_ADD, true)
                )
                finish()
            }
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(96))
        }
        addTile.addView(TextView(this).apply {
            text = "+"
            textSize = 26f
            setTextColor(pal.headerText)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(pal.headerChipBg)
                setStroke(dp(3), pal.headerGreen)
            }
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
        })
        addTile.addView(text(
            t.addAgent, 12f, pal.headerText, bold = true,
            gravity = Gravity.CENTER
        ).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        rail.addView(addTile)
        val now = System.currentTimeMillis()
        for (account in data.accounts.take(120)) {
            val status = Logic.railStatus(account, now)
            val selected = account.id == currentAccountId
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(6), dp(4), dp(6))
                if (selected) {
                    background = rounded(
                        pal.headerChipBg, railStatusColor(status), 14
                    )
                }
                isClickable = true
                isFocusable = true
                contentDescription = account.name + " · " +
                    Logic.roleLabel(account.role, urdu)
                // Double-tap / current-account guard: tapping the
                // account already open does nothing, so a stray tap
                // never reloads the page or loses typed text.
                setOnClickListener {
                    if (account.id != currentAccountId) {
                        openAccount(account, firstOpen = false)
                    }
                }
                layoutParams = LinearLayout.LayoutParams(dp(76), dp(96))
            }
            tile.addView(TextView(this).apply {
                text = Logic.initialFor(account.name)
                textSize = 20f
                setTextColor(pal.headerText)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(pal.headerChipBg)
                    setStroke(dp(3), railStatusColor(status))
                }
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
            })
            tile.addView(text(
                account.name, 12f, pal.headerText, bold = true,
                gravity = Gravity.CENTER
            ).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            rail.addView(tile)
        }
    }

    // ---------- opening an account ----------

    private fun openAccount(account: Account, firstOpen: Boolean) {
        val url = Logic.openUrlFor(account)
        if (url == null) {
            toast(t.noLink)
            if (firstOpen) finish()
            return
        }
        // Same look-alike warning as the browser flow, before load.
        if (Logic.isForeignPresetLink(account) &&
            foreignAcceptedId != account.id
        ) {
            dialogBuilder()
                .setTitle(t.foreignLinkTitle)
                .setMessage(
                    t.foreignLinkBody + "\n" + (Logic.hostOf(url) ?: url)
                )
                .setPositiveButton(t.openAnyway) { _, _ ->
                    foreignAcceptedId = account.id
                    loadAccount(account, url)
                }
                .setNegativeButton(t.cancel) { _, _ ->
                    if (firstOpen && currentAccountId == null) finish()
                }
                .setOnCancelListener {
                    if (firstOpen && currentAccountId == null) finish()
                }
                .show()
            return
        }
        loadAccount(account, url)
    }

    private fun setProxyBanner(message: String, color: Int) {
        proxyBanner?.text = message
        proxyBanner?.setTextColor(color)
    }

    private fun proxySupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)

    private fun clearProxyOverrideQuietly() {
        if (!proxySupported()) return
        try {
            ProxyController.getInstance()
                .clearProxyOverride(mainExecutor) { }
        } catch (e: Exception) {
            // Nothing loads after leaving; a failed clear here
            // cannot leak a page, and the next open clears first.
        }
    }

    private fun loadAccount(account: Account, url: String) {
        if (destroyed) return
        val generation = ++loadGeneration
        currentAccountId = account.id
        prefs().edit()
            .putString("last_workspace_account", account.id)
            .apply()
        refreshRail()
        // One active WebView: the old page is gone before any
        // proxy change, so it can never load under the new proxy.
        destroyWebView()

        if (!WebViewFeature.isFeatureSupported(
                WebViewFeature.MULTI_PROFILE
            )
        ) {
            setProxyBanner(t.proxyBannerBlocked, pal.red)
            showOldWebViewNotice(account, url)
            return
        }

        when (Logic.proxyDecision(account, proxySupported())) {
            Logic.ProxyDecision.BLOCK_INVALID -> {
                setProxyBanner(t.proxyBannerBlocked, pal.red)
                showProxyBlocked(
                    account, url, t.proxyBlockedInvalid,
                    canOpenWithout = true
                )
            }
            Logic.ProxyDecision.BLOCK_UNSUPPORTED -> {
                setProxyBanner(t.proxyBannerBlocked, pal.red)
                showProxyBlocked(
                    account, url, t.proxyBlockedUnsupported,
                    canOpenWithout = true
                )
            }
            Logic.ProxyDecision.APPLY_THEN_LOAD -> {
                val setting = Logic.proxySettingOf(account)
                if (setting == null) {
                    // Defensive: decision said apply, setting gone.
                    setProxyBanner(t.proxyBannerBlocked, pal.red)
                    showProxyBlocked(
                        account, url, t.proxyBlockedInvalid,
                        canOpenWithout = true
                    )
                    return
                }
                setProxyBanner(
                    t.proxyBannerApplying + " " +
                        Logic.proxyDisplay(setting),
                    pal.amber
                )
                showApplyingPlaceholder(setting)
                try {
                    val config = ProxyConfig.Builder()
                        .removeImplicitRules()
                        .addProxyRule(Logic.proxyRule(setting))
                        .build()
                    ProxyController.getInstance().setProxyOverride(
                        config, mainExecutor
                    ) {
                        // Load only now, after the proxy is live,
                        // and only if this tap is still the latest.
                        if (destroyed || generation != loadGeneration) {
                            return@setProxyOverride
                        }
                        setProxyBanner(
                            t.proxyBannerActive + " " +
                                Logic.proxyDisplay(setting),
                            pal.green
                        )
                        createAndLoad(account, url)
                    }
                } catch (e: Exception) {
                    if (generation == loadGeneration && !destroyed) {
                        setProxyBanner(t.proxyBannerBlocked, pal.red)
                        showProxyBlocked(
                            account, url, t.proxyBlockedApplyFailed,
                            canOpenWithout = true
                        )
                    }
                }
            }
            Logic.ProxyDecision.LOAD_DIRECT ->
                clearProxyThenLoad(account, url, generation)
        }
    }

    /**
     * Direct load, but only after any previous account's proxy
     * override is cleared and the clear callback has run. If the
     * clear fails, the page is held back rather than risk opening
     * this account through the previous account's proxy.
     */
    private fun clearProxyThenLoad(
        account: Account, url: String, generation: Int
    ) {
        if (!proxySupported()) {
            // No override can be active if the feature is absent.
            setProxyBanner(t.proxyBannerDirect, pal.text)
            createAndLoad(account, url)
            return
        }
        setProxyBanner(t.proxyBannerDirect, pal.text)
        try {
            ProxyController.getInstance()
                .clearProxyOverride(mainExecutor) {
                    if (destroyed || generation != loadGeneration) {
                        return@clearProxyOverride
                    }
                    createAndLoad(account, url)
                }
        } catch (e: Exception) {
            if (generation == loadGeneration && !destroyed) {
                setProxyBanner(t.proxyBannerBlocked, pal.red)
                showProxyBlocked(
                    account, url, t.proxyBlockedClearFailed,
                    canOpenWithout = false
                )
            }
        }
    }

    /** Babar's explicit one-time choice: open without the proxy. */
    private fun confirmOpenWithoutProxy(account: Account, url: String) {
        dialogBuilder()
            .setTitle(t.proxyOpenWithoutTitle)
            .setMessage(t.proxyOpenWithoutBody)
            .setPositiveButton(t.proxyOpenWithout) { _, _ ->
                val generation = ++loadGeneration
                destroyWebView()
                clearProxyThenLoad(account, url, generation)
            }
            .setNegativeButton(t.cancel, null)
            .show()
    }

    private fun showApplyingPlaceholder(setting: Logic.ProxySetting) {
        val holder = webHolder ?: return
        holder.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(20))
        }
        box.addView(
            text(
                t.proxyBannerApplying + " " +
                    Logic.proxyDisplay(setting),
                15f, pal.amber, bold = true
            )
        )
        holder.addView(box)
    }

    /**
     * Fail-closed screen: the page did not load. Babar chooses —
     * retry, fix the setting in Edit, explicitly open without the
     * proxy (where that is offered), or close. Nothing here loads
     * a page by itself.
     */
    private fun showProxyBlocked(
        account: Account, url: String, body: String,
        canOpenWithout: Boolean
    ) {
        destroyWebView()
        val holder = webHolder ?: return
        holder.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(20))
        }
        box.addView(text(t.proxyBlockedTitle, 18f, pal.red, bold = true))
        box.addView(text(body, 15f, pal.text))
        val retry = button(t.proxyRetry, primary = true) {
            loadAccount(account, url)
        }
        (retry.layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
        box.addView(retry)
        val fix = button(t.proxyFixSetting) { finish() }
        (fix.layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        box.addView(fix)
        if (canOpenWithout) {
            val without = button(t.proxyOpenWithout, danger = true) {
                confirmOpenWithoutProxy(account, url)
            }
            (without.layoutParams as LinearLayout.LayoutParams).topMargin =
                dp(8)
            box.addView(without)
        }
        val close = button(t.close) { finish() }
        (close.layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        box.addView(close)
        holder.addView(box)
    }

    /** Creates the one WebView and loads, proxy state already set. */
    private fun createAndLoad(account: Account, url: String) {
        if (destroyed) return
        val view = try {
            WebView(this)
        } catch (e: Exception) {
            // WebView provider missing/broken: notice, never a crash.
            showOldWebViewNotice(account, url)
            return
        }
        webView = view
        try {
            // Profile first, before any load: this account's cookies
            // and storage stay separate from every other account.
            ProfileStore.getInstance()
                .getOrCreateProfile(Logic.profileNameFor(account.id))
            WebViewCompat.setProfile(
                view, Logic.profileNameFor(account.id)
            )
        } catch (e: Exception) {
            destroyWebView()
            showOldWebViewNotice(account, url)
            return
        }
        configureWebView(view)
        webHolder?.removeAllViews()
        webHolder?.addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Honest bookkeeping: last opened + activity line only. The
        // login state is never faked OPEN; babar marks state himself.
        account.lastOpenedAt = System.currentTimeMillis()
        Logic.addActivity(
            data,
            AllTexts.urdu.workspaceActOpened + ": " + account.name,
            AllTexts.english.workspaceActOpened + ": " + account.name,
            System.currentTimeMillis(), account.project
        )
        save()
        // Wapas wohi page (v1.33): is account ka aakhri service
        // page, warna service link. Doosray account ka page kabhi
        // nahi, har account ki apni yaad alag hai.
        view.loadUrl(
            Logic.workspaceLastPage(
                prefs().getString("ws_last_url_" + account.id, null), url
            )
        )
    }

    private fun configureWebView(view: WebView) {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Login flows cross sites (e.g. Google sign-in): third
            // party cookies on, inside this account's profile only.
            // The app itself never reads any cookie.
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance()
                .setAcceptThirdPartyCookies(view, true)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // Safe defaults: no direct file access from pages, no
            // password saving by the app, zoom like a browser.
            // Content access stays on (the browser default) so the
            // file-upload chooser can hand the picked file to the
            // page; the page still cannot browse the phone.
            allowFileAccess = false
            allowContentAccess = true
            @Suppress("DEPRECATION")
            savePassword = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        if (WebViewFeature.isFeatureSupported(
                WebViewFeature.SAFE_BROWSING_ENABLE
            )
        ) {
            view.settings.setSafeBrowsingEnabled(true)
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?, request: WebResourceRequest?
            ): Boolean {
                val target = request?.url ?: return false
                val scheme = target.scheme?.lowercase()
                if (scheme == "https" || scheme == "http" ||
                    scheme == "about" || scheme == "data" ||
                    scheme == "blob"
                ) {
                    return false // load inside the workspace
                }
                // tel:, mailto:, intent: and friends go to their app.
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, target))
                    true
                } catch (e: Exception) {
                    true
                }
            }

            override fun onPageFinished(view: WebView?, pageUrl: String?) {
                // Login just completed may live only in memory:
                // flush cookies to disk now (v1.33), and remember
                // this account's own last service page so a switch
                // back returns to the same chat, not the home page.
                flushCookies()
                val account = currentAccount()
                val serviceUrl = account?.let { Logic.openUrlFor(it) }
                if (account != null && serviceUrl != null &&
                    Logic.isRememberablePage(pageUrl, serviceUrl)
                ) {
                    prefs().edit()
                        .putString(
                            "ws_last_url_" + account.id, pageUrl!!.trim()
                        )
                        .apply()
                }
            }

            override fun onReceivedError(
                view: WebView?, request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                // Only the main page failing is worth a message;
                // a broken image must not nag.
                if (request?.isForMainFrame == true && !destroyed) {
                    toast(t.workspaceLoadFailed)
                }
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: WebChromeClient.FileChooserParams?
            ): Boolean {
                // A second chooser replaces the first honestly.
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                val intent = try {
                    fileChooserParams?.createIntent()
                } catch (e: Exception) {
                    null
                } ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                    type = "*/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }
                if (fileChooserParams?.mode ==
                    WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
                ) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQUEST_FILE)
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    filePathCallback?.onReceiveValue(null)
                    false
                }
            }
        }
        view.setDownloadListener(DownloadListener {
                url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        })
    }

    private fun destroyWebView() {
        val view = webView ?: return
        webView = null
        // Switch se pehle cookies disk par (v1.33): is account ka
        // login doosray account khulnay se pehle mehfooz ho jaye.
        flushCookies()
        try {
            view.stopLoading()
            (view.parent as? ViewGroup)?.removeView(view)
            view.webViewClient = WebViewClient()
            view.destroy()
        } catch (e: Exception) {
            // Destroying must never crash the switch.
        }
    }

    /** Old WebView: clear notice + Play Store update + browser fallback. */
    private fun showOldWebViewNotice(account: Account, url: String) {
        destroyWebView()
        val holder = webHolder ?: return
        holder.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(20))
        }
        box.addView(text(
            t.workspaceOldWebViewTitle, 18f, pal.amber, bold = true
        ))
        box.addView(text(t.workspaceOldWebViewBody, 15f, pal.text))
        val update = button(t.workspaceUpdateWebView, primary = true) {
            openExternal(
                "https://play.google.com/store/apps/details" +
                    "?id=com.google.android.webview"
            )
        }
        (update.layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
        box.addView(update)
        val browser = button(t.workspaceOpenBrowser) {
            // Even on the old-WebView fallback, a proxy account
            // gets the browser warning first, never a silent
            // direct open.
            if (account.proxyType !=
                pk.offer.aiaccounts.core.ProxyType.NONE
            ) {
                dialogBuilder()
                    .setTitle(t.proxyBrowserWarnTitle)
                    .setMessage(t.proxyBrowserWarnBody)
                    .setPositiveButton(t.workspaceOpenBrowser) { _, _ ->
                        openExternal(url)
                    }
                    .setNegativeButton(t.cancel, null)
                    .show()
            } else {
                openExternal(url)
            }
        }
        (browser.layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        box.addView(browser)
        holder.addView(box)
    }

    // ---------- controls ----------

    private fun copyPendingPrompt() {
        val account = currentAccount()
        if (account == null) {
            toast(t.workspaceNoAccount)
            return
        }
        val pending = Logic.pendingPromptFor(data, account.id)
        if (pending == null) {
            toast(t.workspaceNoPending)
            return
        }
        val clipboard =
            getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("command", pending.text)
        if (Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        clipboard.setPrimaryClip(clip)
        toast(t.workspacePromptCopied)
    }

    private fun openInBrowser() {
        val account = currentAccount()
        val url = webView?.url?.takeIf {
            it.startsWith("https://") || it.startsWith("http://")
        } ?: account?.let { Logic.openUrlFor(it) }
        if (url == null) {
            toast(t.noLink)
            return
        }
        // The browser does not use this account's proxy; say so
        // before handing the page over, never silently.
        if (account != null && account.proxyType !=
            pk.offer.aiaccounts.core.ProxyType.NONE
        ) {
            dialogBuilder()
                .setTitle(t.proxyBrowserWarnTitle)
                .setMessage(t.proxyBrowserWarnBody)
                .setPositiveButton(t.workspaceOpenBrowser) { _, _ ->
                    openExternal(url)
                }
                .setNegativeButton(t.cancel, null)
                .show()
            return
        }
        openExternal(url)
    }

    private fun openExternal(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast(t.cannotOpen)
        }
    }

    /**
     * Logout only this account: delete only its profile, keep every
     * other login untouched, mark the state CLOSED honestly, then
     * reload the service page so babar can log in again himself.
     */
    private fun confirmLogout() {
        val account = currentAccount()
        if (account == null) {
            toast(t.workspaceNoAccount)
            return
        }
        dialogBuilder()
            .setTitle(t.workspaceLogoutTitle)
            .setMessage(t.workspaceLogoutBody + "\n\n" + account.name)
            .setPositiveButton(t.workspaceLogout) { _, _ ->
                logout(account)
            }
            .setNegativeButton(t.cancel, null)
            .show()
    }

    private fun logout(account: Account) {
        destroyWebView()
        if (WebViewFeature.isFeatureSupported(
                WebViewFeature.MULTI_PROFILE
            )
        ) {
            try {
                ProfileStore.getInstance()
                    .deleteProfile(Logic.profileNameFor(account.id))
            } catch (e: Exception) {
                // Deleting a profile that is already gone is fine.
            }
        }
        prefs().edit().remove("ws_last_url_" + account.id).apply()
        account.state = AccountState.CLOSED
        account.stateSince = System.currentTimeMillis()
        Logic.addActivity(
            data,
            AllTexts.urdu.workspaceActLogout + ": " + account.name,
            AllTexts.english.workspaceActLogout + ": " + account.name,
            System.currentTimeMillis(), account.project
        )
        save()
        toast(t.workspaceLoggedOut)
        val url = Logic.openUrlFor(account)
        if (url != null) {
            // Fresh profile, fresh login page for this account only.
            loadAccount(account, url)
        }
    }

    // ---------- downloads ----------

    private fun startDownload(
        url: String?, userAgent: String?,
        contentDisposition: String?, mimeType: String?
    ) {
        // DownloadManager does not go through the WebView proxy,
        // so a proxy account's download would leak direct. Stop it
        // plainly instead (fail-closed, like the page itself).
        val account = currentAccount()
        if (account != null && account.proxyType !=
            pk.offer.aiaccounts.core.ProxyType.NONE
        ) {
            toast(t.proxyDownloadBlocked)
            return
        }
        val name = url?.let {
            Logic.downloadFileName(it, contentDisposition, mimeType)
        }
        if (url.isNullOrBlank() || name == null) {
            // blob:/data: files live inside the page; DownloadManager
            // cannot fetch them. Say so, never fake a download.
            toast(t.workspaceDownloadUnsupported)
            return
        }
        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(name)
                setDescription(t.workspaceTitle)
                if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                if (!userAgent.isNullOrBlank()) {
                    addRequestHeader("User-Agent", userAgent)
                }
                // NOTE: no cookie header is added. The app never
                // reads cookies, so a download that needs the login
                // may land on a login page instead — honest limit,
                // the browser fallback stays one tap away.
                setNotificationVisibility(
                    DownloadManager.Request
                        .VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, name
                )
            }
            val manager =
                getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            toast(t.workspaceDownloadStarted)
        } catch (e: Exception) {
            toast(t.workspaceDownloadFailed)
        }
    }

    companion object {
        const val EXTRA_ACCOUNT_ID = "account_id"
        private const val REQUEST_FILE = 2001
    }
}
