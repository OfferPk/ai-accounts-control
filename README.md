# Muse Army Command Center — میوز آرمی کمانڈ سینٹر

(AI Accounts Control — same app, same signing key, installs over the old version.)

سارے ایجنٹ ایک جگہ: اوپر کالی پٹی میں ہر ایجنٹ، مشن کنٹرول، حوالگی، اور سرگرمی کی فہرست۔
All your agents in one place: every agent on the dark rail at the top,
Mission Control, Handoff, and the activity feed.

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
  permission yourself.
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

- **Passwords are never stored.** The app never asks for one. You log in
  yourself in the service's own website or app.
- **The app cannot read a website's credit or limit.** The credit note and
  the "credit low" mark and its return time are written by you, by hand.
- **No hosting, no server.** Code and APK come from GitHub; all data stays
  only on your phone. The app does not even request the INTERNET
  permission — CI fails the build if it ever appears.
- **Deleting the app or changing phone erases the data**, because it lives
  only on this phone. Keep a backup file somewhere else too.

## Build

Native Kotlin, framework only (no AndroidX/Compose), minSdk 26.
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
