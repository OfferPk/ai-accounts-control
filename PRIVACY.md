# Privacy

Muse Army Command Center (AI Accounts Control) stores everything only on your phone:

- Account names, services, links, roles and projects that you write yourself.
- Commands/tasks and missions you assign, their status and times.
- A mission draft you typed, until you create the mission or clear it.
  A pasted handoff reply is used only to build the prompt you copy;
  it is never stored.
- Credit notes and "credit low" marks that you write yourself.
- A recent-activity list (last 200 entries).
- An optional proxy per account (v1.32): only its type (HTTP or
  SOCKS), host and port, written by you, plus the last proxy test
  result and time on this phone. There is no proxy username or
  password field anywhere: Android gives no way to pass one, so a
  password proxy cannot be used in this version and the app never
  asks for one. A backup carries only the type, host and port,
  never the test result. When a proxy account's Workspace page
  loads, its traffic goes through that proxy; if the proxy cannot
  be applied the page is held back instead of loading direct,
  unless you explicitly choose to open it without the proxy. The
  proxy test button connects to the proxy host and port you wrote
  and sends only a plain proxy greeting (HTTP OPTIONS or a SOCKS5
  hello) — no account, cookie or password is involved.
- Workspace logins (v1.30): when you log in to an account inside the
  app, that login is kept by the phone's WebView system in a
  separate profile per account, only on this phone, so accounts
  never mix and the login survives closing the app. The app itself
  never reads, writes or backs up a password or a session cookie.
  Logging out an account deletes only that account's profile;
  deleting all data in Settings deletes every workspace login too.

What it never does:

- It never asks for, sees, or stores a password, cookie or token.
  Login and permission approval happen on the service's own page —
  inside the Workspace or in your browser — by you. There is no
  auto-login and no scraping.
- It cannot read any website's credit, quota or limit. Credit information
  is only your own manual note.
- It has no server and no hosting. It requests exactly two
  permissions: INTERNET (v1.30, so Workspace pages can load and the
  in-app update can download) and REQUEST_INSTALL_PACKAGES (v1.31,
  so the verified update APK can be handed to the system
  installer); no other permission is requested, and CI fails the
  build if that changes. Your account names, commands and notes are
  never sent anywhere by the app; Workspace pages talk only to the
  service you open, and the update check talks only to this app's
  own GitHub repository.
- Backup files contain account names, commands and notes (never a
  password, cookie or Workspace login). A backup leaves the phone
  only when you share/save it yourself — keep it somewhere safe.
  Restoring a backup on the same phone reconnects each account with
  its workspace login already on that phone; on a new phone you log
  in again yourself.
- The most recently deleted account and the most recently deleted
  command are each kept on the phone for 30 days so they can be brought
  back from the dashboard; deleting all data clears these undo copies
  too. Deleting the app or changing phone erases everything, so keep a
  backup file somewhere else.

Official releases only: install this app only from
https://github.com/OfferPk/ai-accounts-control/releases — signing certificate
SHA-256 `1F:79:7B:E1:E6:37:38:FC:87:C6:78:99:F0:42:A8:25:A8:3E:52:74:3D:18:81:80:8C:3B:AE:01:C5:C8:0C:B9`.
