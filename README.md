# Muse Army Command Center — میوز آرمی کمانڈ سینٹر

(AI Accounts Control — same app, same signing key, installs over the old version.)

سارے ایجنٹ ایک جگہ: اوپر کالی پٹی میں ہر ایجنٹ، مشن کنٹرول، حوالگی، سرگرمی کی فہرست اور ورک اسپیس — ہر اکاؤنٹ کی لاگ اِن حالت الگ، صرف اسی فون میں، ایک دباؤ سے اکاؤنٹ بدلیں۔
All your agents in one place: every agent on the dark rail at the top,
Mission Control, Handoff, the activity feed, and the Workspace — each
account keeps its own separate login, only on this phone, and one tap
switches account.

Android app for keeping track of many AI service accounts (Claude, Gemini,
ChatGPT, or any service you add yourself): which are ON, which are open,
which are waiting for permission, what task each one was given, and whose
credit is running low — so the next task goes to a free account without
thinking twice.

## Download

APK releases are published on GitHub Releases:
https://github.com/OfferPk/ai-accounts-control/releases

Download the APK and install it. Every version is signed with the same key,
so a new version installs over the old one and your data stays.

## What it does

- Workspace (v1.30): log in to each account once inside the app.
  Every account has its own separate WebView profile, so Muse 1,
  Muse 2 and Muse 3 never mix and never log each other out, and the
  login is still there after the app is closed and opened again.
  One tap on the top rail switches account. Back, reload, copy the
  pending task, log out only this account, open in the browser, file
  upload, download to Downloads and paste all work inside. The app
  never reads, writes or backs up a password or a session cookie;
  the login stays only on this phone and is never in a backup. If
  the phone's Android System WebView is too old for separate
  profiles, the app says so clearly and asks you to update it from
  the Play Store, with a browser fallback — it never silently mixes
  logins in one shared profile. Renaming an account keeps its login.
  Deleting all data in Settings also deletes the workspace logins.
- Army rail: Add Agent first (Muse is the first service), then every
  agent as a round initial with a green (ready), yellow (credit low) or
  red (resting) ring, name and role (Commander, ISP, Music, Scraper, QA,
  Researcher) under it. Tap an agent for Open / Give task / Edit.
- Mission Control: write one big task, pick the project (ISP, Music,
  Scraper, General), then tick agents yourself or let Auto-Pick build
  the best ready squad (role variety, project match, credit, load —
  reason shown). Each agent gets a command with a prompt written for
  its role, ready to copy and open with one tap.
- Handoff: paste one agent's reply, pick sender, receiver and project;
  the app builds a clean handoff prompt, copies it, and opens the next
  agent with one tap. The pasted reply is never stored.
- Activity feed: missions, handoffs, done work, credit returns and
  plain work in time order, with a project filter.
- Dashboard: total accounts, ON, open, permission waiting, today's commands,
  credit-low count — big numbers, one glance. Work totals (pending, running,
  done today, done in total) sit under them, and a service-wise summary
  (total / ON / open / permission / credit-low / today's work per service)
  filters the account list with one tap. Credit-low accounts also appear
  as a queue in return-time order with a countdown and a one-tap
  "credit is OK" button.
- "Best free account" suggestion for the next task, computed only from the
  state you wrote yourself (ON, open, link written, credit not marked low, least work),
  with the reason shown in that account's own numbers.
- Account cards: name, service, state (open / closed / permission needed),
  ON/OFF, today's and total commands, last command time, credit note.
- Add many accounts at once: pick a service and a count (quick buttons for
  5 / 10 / 17, last choice remembered) and the names are made for you
  (Claude 1, Claude 2, ...), skipping existing names. New accounts arrive
  ON but Closed until you log in yourself.
- Add / edit / delete accounts. Services: Muse (first), Claude, Gemini, ChatGPT, Copilot,
  Perplexity, DeepSeek, Grok, Meta AI — or write your own service and link.
- Service links: space at both ends is cut automatically when you paste,
  and a full link with its path is kept whole, e.g.
  https://gemini.google.com/u/1/app. Only https links are accepted.
- Share out many tasks at once: write one task per line and share them
  with the Auto-Pick squad or hand-picked agents by role (each line
  becomes that agent's role prompt), or use the old way among all ready
  accounts, load spread, preview first. The old flow still works.
- Commands: write a task, assign it to an account, mark it running / done,
  copy it to paste into the service. One button saves the command, copies
  it and opens the service. Commands can be searched, edited and moved to
  another account; the account picker shows state and credit mark and
  warns about a closed, credit-low or link-less account (it never blocks
  saving — the choice stays yours). Account cards show when the service
  was last opened and since when the account is in its current state.
- Credit-low mark with a return time: pick when the credit comes back
  (1 hour, 3 hours, tonight, tomorrow morning) and the mark clears itself
  when that time passes. The card shows how long is left.
- One tap opens the service website/app so you log in and approve
  permission yourself. This browser flow is unchanged beside the
  Workspace.
- Many Muse accounts, pakka (v1.33): add Muse 1, Muse 2, Muse 3
  from the dashboard or the + tile on the Workspace rail, log in
  once in each account's own separate profile, switch with one tap
  and land back on that account's own last page. Cookies are
  flushed to disk when a page finishes, when you switch and when
  you leave, so a login survives closing the app. The app never
  reads a cookie; the last-page note stays on the phone and is
  never in a backup.
- Per-account proxy (v1.32): in Edit account you may write an
  optional HTTP or SOCKS proxy (host and port only) for that
  account's Workspace page, and test it with one tap; the result
  and time stay on the account card. Android's proxy control is
  process-wide, so the one open account's proxy is applied (or
  cleared) before its page loads, and a banner in the Workspace
  always says whether the page is direct or through which proxy.
  Fail-closed: if the proxy is invalid, the phone WebView does not
  support it, or applying it fails, the page is held back and you
  choose — retry, fix the setting, explicitly open without the
  proxy, or close. It never quietly opens direct. Downloads for a
  proxy account are stopped because the phone's download system
  bypasses the proxy, and opening in the browser warns first that
  the browser will not use the proxy. A proxy that needs a
  username/password cannot work in this version: AndroidX
  ProxyConfig has no such field, so the app never asks for or
  stores a proxy password. A backup carries only the proxy type,
  host and port; the test result stays on the phone.
- In-app update (v1.31): Settings has a Check for Updates button.
  One tap checks this app's own GitHub release, shows the new
  version and size, downloads it inside the app with progress and
  cancel, and verifies the exact size, SHA-256 digest, package,
  versionCode and signing certificate before the system installer
  installs it over the old app. A file that fails any check is
  never installed, and the reason is shown plainly. Your data and
  workspace logins stay; uninstalling is never needed. The GitHub
  releases page stays as a secondary way.
- Recent activity list, search and filters, salees Urdu + English,
  dark/light, one-hand use, laid out by code measurement for small
  (360px) screens — phone test still pending, so no clean-screen claim yet.
- Backup: export/share or save a JSON file, and restore it later. A restore
  first shows the backup date and exactly how many broken rows will be
  skipped, keeps a snapshot of the current data so the restore can be
  undone from Settings, and a failed save is always reported — data is
  never lost silently. Settings shows when the last backup was saved to
  a file, and when a backup is due a quiet one-line reminder appears
  (never a popup; sharing alone does not silence it, because a cancelled
  share leaves no backup).
- Deleted by mistake? The most recently deleted account (with its
  commands) and the most recently deleted command can each be brought
  back from the dashboard within 30 days. Deleting all data also clears
  these undo copies, so erased data stays erased.
- Long lists stay fast: dashboard, commands and activity show one page
  of 50 cards at a time with the exact shown/total on the "Show more"
  button, and every count is worked out in a single pass.
- Safety limits stop only NEW records, never old data: at most 1000
  accounts and 10000 commands, field length limits with a clear message
  (an already-longer old value can be kept or shortened, never silently
  cut), and new records pause when the backup file would pass 4.5 MB so
  it always fits back through the 5 MB import cap. A backup beyond the
  hard ceiling (5000 accounts / 30000 commands) is refused as a whole
  file with the exact over-limit count; current data stays safe.
  Settings shows the data size and counts.

## Honest limits — اہم اطلاع

- **Passwords are never seen or stored.** The app never asks for one
  and never reads a session cookie. In the Workspace you log in
  yourself on the service's own page; that login is kept by the
  phone's WebView system, separately per account, only on this
  phone, and never goes into a backup.
- **The app cannot read a website's credit or limit.** The credit note and
  the "credit low" mark and its return time are written by you, by hand.
- **No hosting, no server.** Code and APK come from GitHub; all data
  stays only on your phone. The app requests exactly two
  permissions: INTERNET (v1.30, so Workspace pages can load and the
  update can download) and REQUEST_INSTALL_PACKAGES (v1.31, so the
  verified update can be handed to the system installer) — CI fails
  the build if any other permission appears, or if either goes
  missing. The update check talks only to this app's own GitHub
  repository; no account data is sent.
  A download that needs your login may land on a login page instead,
  because the app never reads cookies to attach them; open that file
  in the browser instead.
- **Deleting the app or changing phone erases the data**, because it lives
  only on this phone. Keep a backup file somewhere else too.

## Build

Native Kotlin, framework UI (no Compose) plus one AndroidX library,
androidx.webkit, for per-account WebView profiles; minSdk 26.
GitHub Actions runs the unit tests and builds the signed APK on every PR;
a `v*` tag publishes the release.

```
./gradlew testDebugUnitTest
./gradlew assembleRelease
```

Signing: `app/debug.keystore` (PKCS12, alias `androiddebugkey`) is committed
on purpose and must never be replaced, or update-over-install breaks.
Signing certificate SHA-256 fingerprint:
`1F:79:7B:E1:E6:37:38:FC:87:C6:78:99:F0:42:A8:25:A8:3E:52:74:3D:18:81:80:8C:3B:AE:01:C5:C8:0C:B9`

Only install APKs from this repository's official Releases page. If an APK
from anywhere else asks to install over this app, refuse it — a different
signing key means it is not this app.

## License

MIT
