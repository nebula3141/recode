# ReCode

**Pick up exactly where you left off in Claude Code.** · [Website](https://nebula3141.github.io/recode/)

![ReCode home screen](docs/img/home.png)

A Windows desktop app for picking up Claude Code work. It lists every Claude Code session on this PC, shows what each one was doing and when, and resumes any of them in a terminal with one click.

## What it does

- **Home** — the session you most recently left (with Claude's "where it left off" recap and your last message), sessions running right now, recent sessions, quick-start folders, presets, and today's activity.
- **Sessions** — every session, grouped by day. Search titles, prompts, edited files and your notes. Filter by running/resumable/archived, time range and project. The detail pane shows the recap, stats (active time, prompts, tool calls, tokens, model, lines changed, compactions), the full conversation, every prompt, and every file Claude edited.
- **Running** — live Claude Code processes with their state (working, needs you, idle), refreshed every few seconds. **Go to terminal** (also on any running session, or Enter / double-click) brings that session's exact Windows Terminal tab to the front.
- **Timeline** — a year heatmap, plus a per-day chart of which sessions were active at what time, plus that day's prompts.
- **Projects** — every folder you've used Claude Code in, with New session / Resume latest.
- **Prompt history** — every prompt you've typed, including sessions whose transcripts Claude Code has since cleaned up.
- **Insights** — active hours per day, when you work, where your time went, tools and models used.
- **Answer Claude from ReCode** — when a session ReCode started asks for permission, has a question or wants a plan approved, ReCode shows the exact command, edit or plan with **Allow once** and **Deny**. The prompt in the terminal keeps working; whichever you answer first counts.
- **Reply in ReCode** — send a message to any session that isn't open in a terminal and watch the answer arrive. It runs in the background on this PC.
- **Changes** — every file Claude edited in a session as a diff, plus the folder's git branch and uncommitted changes. Read-only.
- **Tasks** — line up prompts to run one after another, at a set time, or when another session finishes. A task that fails pauses the rest. ReCode has to be running.
- **Usage** — tokens and estimated cost per day, model and project, at Anthropic's public API prices (Claude plans don't bill this way).
- **Attention bubble** — a small floating bubble (always on top, never steals focus) that lights up amber when a session is waiting on you and green when one has finished its work. Click it to jump straight to that session's Windows Terminal tab; with several, it opens a short list. Drag it anywhere; it snaps to the screen edge. Optional Windows notifications, tray icon, keep-running-in-background and start-with-Windows.
- **Crash recovery** — if Claude Code, the terminal, ReCode or the PC goes down, ReCode offers to resume the sessions that were open (Resume all, pick some, or dismiss). It uses the session files Claude Code leaves behind plus ReCode's own snapshot of what was running.
- **Updates** — checks GitHub Releases (stable, or release candidates too), shows the release notes, and updates itself in place after verifying the download's SHA-256.

**Resume** opens Windows Terminal (or a PowerShell window) in the session's folder and runs `claude --resume <id>`. **Fork** runs `claude --resume <id> --fork-session`. **Options…** lets you choose the model, permission mode, effort, a message to send, Remote Control, extra directories and raw CLI flags, with a live preview of the exact command. The folder box autocompletes: known projects first, then real folders as you type a path (`Tab` completes and steps into a folder). Double-click any session to resume it.

Keyboard: `Ctrl K` search everything · `N` new session · `/` search · `J`/`K` move · `Enter` resume · `F` fork · `P` pin · `O` open folder · `Esc` close.

## Phone access (Android)

<p>
  <img src="docs/img/phone-inbox.webp" width="200" alt="Inbox with a request waiting">
  <img src="docs/img/phone-approve.webp" width="200" alt="Reviewing an edit before allowing it">
  <img src="docs/img/phone-changes.webp" width="200" alt="Diffs on the phone">
  <img src="docs/img/phone-usage.webp" width="200" alt="Usage and cost">
</p>

The ReCode Android app (in [`android/`](android/)) does from your phone what ReCode does on the PC: browse and search every session, read conversations, start, resume, fork or stop them, and see changes, usage, the timeline and insights. Sessions still run on the PC. With **Phones can approve and reply** on, you can also:

- **allow or deny** what Claude asks, from the notification or the inbox, after seeing the full command, edit or plan
- **reply** by typing, dictating or attaching a picture, and watch the answer arrive
- **queue tasks**, and **share** text, links or screenshots from other apps to a session
- **browse your projects folder** and make folders for new projects in it, at any level. You choose that folder on the PC in Settings → Phone access; phones can't reach anything outside it
- glance at a **home-screen widget** or **Quick Settings tile**, and pair with **several PCs**

A session that's open in a terminal on the PC can't be replied to from ReCode, so that two copies never write to it. Start those with **Remote Control** and the app opens them in the Claude app instead. A session is only ever opened in one terminal: resuming one that's already open takes you to it. If the Claude app says a session has stopped or that another connection took over, tap **Reconnect** in ReCode, which closes its terminal and opens it again with Remote Control on.

Get `ReCode-<version>-android.apk` from [Releases](https://github.com/nebula3141/recode/releases) on your phone, open it, and allow installing from your browser or file manager. Later versions install by themselves from GitHub Releases while you aren't using the app, after checking the SHA-256 and the signing key. Android asks once whether ReCode may install its own updates (Android 11 asks for each version). You can turn this off in Settings → Updates.

To set it up, turn on **Settings → Phone access → Let paired phones connect** on the PC, click **Pair a phone**, and scan the QR code with the app. To approve and reply from the phone, also turn on **Phones can approve and reply** there. Windows will ask once whether ReCode may accept connections on private networks.

How it's kept safe:

- **Off by default.** Nothing listens until you turn it on. It only accepts connections from your local network (private addresses) and from Tailscale (100.64.0.0/10), never from the open internet, and each can be turned off.
- **Pinned, encrypted connection.** TLS 1.3 only, with a certificate ReCode makes for this PC. The QR code carries the fingerprint of its key, so the phone talks only to this PC and a look-alike on the network gets nowhere. The private key is encrypted with Windows DPAPI.
- **Pairing.** Each QR code is single-use, expires after two minutes and allows five tries. Each phone gets its own 256-bit key. The PC keeps only a hash of it, and you can remove any phone, or make a new certificate (which removes them all), in Settings. After repeated bad keys an address is locked out for 15 minutes.
- **Approving is a separate switch, off by default.** Allowing a request needs your fingerprint or screen lock every time: the phone signs that exact request with a key the Android Keystore only unlocks for you, and the PC checks the signature. Each approval works once, for one request, and requests expire after 30 minutes. Hidden characters are made visible, and a request too long to show in full can only be allowed on the PC. A stolen connection key alone can't approve anything. Replying, queueing tasks and denying need the switch but no fingerprint.
- **The phone can do less than the PC.** It can't change settings, run raw CLI flags, open files or folders on the PC, install updates or quit ReCode. Modes that skip permission prompts (Auto, Don't ask, Bypass) are refused unless you allow them for phones. Fields are checked so nothing can be passed to Claude Code as a flag.
- **On the phone:** the pairing is stored encrypted with a key held in the Android Keystore and is left out of backups. An optional fingerprint or screen-lock prompt opens the app, and an optional setting keeps transcripts out of screenshots. While the phone is locked, notifications only say that Claude needs you.
- Every phone request is logged in **Recent phone activity** on the PC.

Remote Control needs the session's first message to have reached claude.ai before the link exists, so a brand-new session sent with no message takes a moment to show up in the Claude app.

## Where the data comes from

Read-only, from `%USERPROFILE%\.claude`:

| Source | Used for |
|---|---|
| `projects\*\<session-id>.jsonl` | transcripts: titles, prompts, recaps, tokens, tools, files, timing |
| `sessions\<pid>.json` | which sessions are running now and their status (cross-checked with the process list) |
| `history.jsonl` | prompt history, including sessions whose transcripts were deleted ("archived") |
| `%USERPROFILE%\.claude.json` | the list of known project folders |

The launcher never writes into `.claude`. To answer permission prompts, sessions ReCode starts get `--settings` with a file in ReCode's own data folder; it adds one hook that asks ReCode through a password-protected port on this PC only. Sessions you start yourself in a terminal don't have it, so ReCode can show that they need you but can't answer for you. If ReCode isn't running, Claude Code asks in the terminal as usual. Its own state (pins, notes, tags, renames, presets, settings, index cache, and the phone-access certificate and paired phones) lives in `%APPDATA%\ReCode\data` (or `%APPDATA%\Claude Launcher\data` if you used the app under its earlier name). Transcripts are indexed incrementally, so only new lines are read after the first run.

## Install

**Installer:** download `ReCode-Setup-<version>.exe` from [Releases](https://github.com/nebula3141/recode/releases). It installs for your user only (no admin), adds Start menu and Desktop shortcuts, and registers an uninstaller in Settings > Apps.

**PowerShell, one line:**

```powershell
irm https://raw.githubusercontent.com/nebula3141/recode/main/install.ps1 | iex
```

This downloads the portable zip from the newest release, checks its SHA-256 against `SHA256SUMS.txt`, installs to `%LOCALAPPDATA%\Programs\ReCode`, and adds shortcuts and a Settings > Apps entry. Options: `-Version 1.0.0-rc.1`, `-Prerelease`, `-NoDesktopShortcut`. To remove it: Settings > Apps > ReCode, or `uninstall.ps1` (add `-RemoveData` to also delete your pins, notes and settings).

**Portable:** unzip `ReCode-<version>-win-x64.zip` anywhere and run `ReCode.exe`.

Builds are not code-signed yet, so Windows SmartScreen may warn on first run (More info → Run anyway).

## Build from source

```powershell
npm install
npm start                 # run from source
npm test                  # unit tests
npm run release           # installer, zip, install scripts and SHA256SUMS.txt in release\<version>\
npm run package           # quick local build: dist\ReCode-win32-x64\ReCode.exe
npm run shortcuts         # Start menu + Desktop shortcuts to that local build
```

Requires Node.js to build, and Claude Code (`claude`) on PATH (or set its full path in Settings). Windows Terminal is used when installed; otherwise sessions open in a PowerShell window.

## Layout

```
electron/main.js      window, IPC, live-update ticker
electron/preload.js   narrow bridge exposed to the UI as window.launcher
electron/bubble.js    the floating attention bubble window
lib/indexer.js        incremental transcript + history indexer
lib/service.js        derived views (sessions, projects, activity, search) and request router
lib/launch.js         terminal launching (argument-exact via -EncodedCommand), OS actions
lib/live.js           running-session detection (and session files left behind by crashes)
lib/focus.js          brings a session's terminal tab to the front (UI Automation)
lib/complete.js       folder autocomplete
lib/update.js         GitHub release check, download, verify, self-update
lib/store.js          launcher settings, pins/notes/tags, presets
lib/approvals.js      permission prompts, questions and plans (local hook server)
lib/jobs.js           background runs: replies and tasks
lib/queue.js          the task queue
lib/changes.js        what Claude edited, and git status and diffs
lib/usage.js          token and cost totals
lib/diff.js           line diff, and making hidden characters visible
lib/remote.js         phone access: pinned TLS server, pairing, per-phone keys, request policy
lib/x509.js           self-signed certificate generation (no dependencies)
lib/qr.js             QR code encoder for the pairing code (no dependencies)
public/               the UI (plain HTML/CSS/JS, no build step)
test/                 unit tests (node --test)
scripts/              icon generation, packaging, shortcut installer, demo data
docs/                 the project website (GitHub Pages)
android/              the Android app (Kotlin, Jetpack Compose); see android/README.md
```

Debug: `npm start -- --shot=out.png --route=sessions` renders a view to a PNG and exits (`--js-file=check.js` runs a script in the page first). `F12` opens DevTools, `Ctrl R` reloads.

Demo data: `node scripts/demo-data.js <folder> [--live]` writes a fictional `.claude` folder; run the app with `CLAUDE_CONFIG_DIR=<folder>\.claude` to see it. The screenshots here were made that way.

## License

MIT. An independent project, not affiliated with Anthropic.
