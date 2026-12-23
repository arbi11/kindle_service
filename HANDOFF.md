# Continue Quib27 on another computer

Development handoff for **20 December 2026**. Start with this file and [AGENTS.md](AGENTS.md).
The repository is public and proprietary. Keep personal data and credentials private.

## Get the current work

```sh
git clone --branch main https://github.com/arbi11/kindle_service.git
cd kindle_service
git status --short --branch
```

For an existing checkout, use `git pull --ff-only`. **Work on `main` only.** Do not
create branches unless the owner explicitly asks. Preserve agreed milestones with
tags on `main`. Authenticate GitHub as the owner before pushing.

Open this folder in Codex and use this prompt.

> Read AGENTS.md and HANDOFF.md, inspect git status and the recent commits, and
> continue Quib27 from the latest milestone on main. Discuss new features and
> design changes with me before implementing them.

This file supplies the working context for a new chat. The Git checkout contains
the implementation and documentation. Original chat history, private
recordings, API keys and installed app databases stay outside the repository.

## Current state

**The Quib for Android 0.2.12 (version code 14)** is the signed meeting-assistant milestone.
Keep meeting-assistant updates on **0.2.x**. Reserve **0.3.x** for the combined
app with Reading, Meeting and Library.
The [milestone record](docs/android-v0.2.12.md) identifies the signed build,
its checks and the remaining device tests. Keep `android-v0.2.12` on the
shipped source. The current release is [**0.2.17 (version code 19)**](docs/android-v0.2.17.md).
Verify capture and upgrade behavior on a physical device. The desktop
reader has its own version history.

- **Android updates** must install over the existing phone app. Keep
  `com.arbi11.quib27`, increment the version code and use the original
  publisher certificate via the Android APK workflow on main. Do not create
  another app or send a separately installed build unless explicitly requested.

- **SQLite schema 11** adds per-source Markdown state, a disposable Markdown
  cache and a view of current passages. The Android job processes one source
  per turn on the file executor. Keep earlier evidence IDs and source links.
  Use `knowledge_current` for ordinary retrieval and resolve exact citations
  against authorized evidence. Revision starts travel in the v3 source detail.
  Restore selects the active revision before rebuilding the cache and index.
- **SQLite schema 10** adds a disposable FTS4 passage index, advice priorities,
  clip retries, attempts and per-answer coverage. Rebuild search after restore.
  The portable archive remains v3. New meetings enable both file groups.
  Preserve saved exclusions and require selection for bulk changes.
  The agenda review edits are local and excluded from backups.
- **SQLite schema 9** adds indexed meeting history, an automatic title flag
  and nullable meeting IDs on usage. Keep legacy amounts unassigned. Scope
  each new provider request to its source meeting except connection tests.
  Opening speech can supply a display title from the active transcript.
  Limit it to in-app views. The stored name supplies the export name.
  Preserve the existing backup format and the exclusion of usage records.
- **Capture recovery** checks the next contiguous clip. WAV finalization and
  database insertion can be interrupted separately. Bind both notification
  and in-app controls to the recording ID and Stop or Pause intent.
- **Meeting conversation links** use the existing share reader and attachment
  grants. Public URLs and pasted text must target the requested meeting and
  project even when downloads finish after a route change.
- **SQLite schema 8** adds meeting role and goal, a transcript change cutoff,
  clip flags and a bounded cache of cited working notes. Consult [Live advice](ANDROID.md#live-advice)
  and the [offline replay instructions](scripts/assistant_eval/README.md).
  Preserve the Android-only review schema, the evidence and file access checks
  for both request types and the unchanged single-channel recording path.
  Keep real meeting data and human labels out of the repository.
- **SQLite schema 7** migrates the previous Scribe copy into version history.
  Never modify recorded audio or rewrite original speech during [manual recovery](ANDROID.md#enhance-a-saved-transcript).
  `current_evidence` exposes only the primary version for reading and future
  questions. Whole passes are previews until activated. Corrections use a
  reversible overlay. Keep past citations and their quotes intact.
- **Network recovery** distinguishes a quiet clip, empty result, failed
  request and older unclassified blank. Initial transcription can retry
  temporary failures after Stop. Never repeat a confirmed manual request
  automatically. Check the final partial clip as well as whole missing ranges.
- **Selective export** works at meeting, project and library level. Count
  output files after deduplication. Save or share one or two separately
  and package three or more as a ZIP. Only a [library backup](ANDROID.md#back-up-and-restore-the-library)
  can restore a library. Write backup v3 and preserve v1 and v2 imports. Rebuild
  the derived transcript lines on restore.

## Android behavior to preserve

- **v0.2.11 (version code 13)** lists Astra, Sol, Terra
  and Luna in that order for both roles. Keep Sol and Instant as defaults.
  **Medium** maps to `medium` throughout the Android client and agent.
  The six ⚡ shortcuts include inline descriptions and insert editable drafts.
- **v0.2.10 (version code 12)** adds
  **Start listening → Add files first** for drafts and a [Files tab](ANDROID.md#meeting-files).
  Attachments also appear in **Project context** with their meeting names.
- **SQLite schema 5** introduced source links through `meeting_files`. Each session
  saves `meeting_context` and `project_context` independently.
  Meeting membership takes priority over project access. Other project
  imports include files from past meetings. Apply the switches to suggestions
  and chat, leaving the brief, current transcript and prior speech unchanged.
  Preserve `file_scope` on questions and cards. Exclude earlier outputs that
  could contain a disabled source from future requests, including legacy
  answers without citations. Web permission remains per question.
- **Discussion threads in 0.2.16** build on the saved selection from 0.2.9.
  **Discuss** opens **Assistant** with the original sources and that card’s
  replies. Key threads by card ID. **New question**, Back and sending from
  another tab exit the thread. Keep all private exchanges in **Assistant**.
  Page questions by creation time and row ID, including older turns in a
  reopened thread. Treat previous assistant text as unverified context.
- **Suggestion timing** keeps each original idea once in **All** until
  dismissal. Project the first accepted `ai_suggestion` event onto the
  current card for wording, citations and placement. Retain the latest status
  and expose revisions separately. Fall back to saved card data when history
  is missing. The age and topic heuristics in `SuggestionTiming.java` affect
  the **Earlier suggestions** shortcut only. Preserve scroll anchors across
  paging and transcript backfills. See the synthetic replay in
  `tests/android_meeting_ui.py`.
- **Web search** remains **On request** or **Off** per project. Off locks the
  switch. **⚡ → Allow web search** permits a proposal for one question and
  resets after a successful send or leaving the meeting. Require confirmation of
  the editable public query (300 characters). **Skip search** retains the
  first answer. Only the approved query goes to the separate lookup. Keep
  validated provider links separate from local evidence when combining
  results. See [web search](ANDROID.md#web-search) for privacy and billing.
- **SQLite schema 4** adds `sessions.focus_card`, `questions.web_allowed`,
  `web_query`, `web_approved` and `web_links`. Preserve existing v0.2.8
  web answers and their original citations on upgrade.
- **v0.2.8 (version code 10)** separated the model and
  reasoning effort for **Live suggestions** and **Discussion**. Preserve the
  previous model and low effort on upgrade. See [models and effort](ANDROID.md#models-and-effort)
  for Instant mappings and the local price estimates. Keep the native choices,
  bundled agent, connection tests and usage rates in sync.
  SQLite schema 3 added `projects.web_mode` and `questions.web_search`. Earlier
  combined assistant usage stays in its original category.
- **Meeting processing** runs transcription, reviews and discussion independently.
  Reviews use elapsed audio and speech boundaries, including clips shortened
  by a question. Preserve the six-clip review limit and near-silence filter.
  Keep open questions and connections concise, with deeper detail via **Discuss**.
  Run the [packaged UI checks](ANDROID.md#check-the-packaged-meeting-screens)
  for meeting, settings, web, files, export, library and recovery on local and signed
  APKs. On a device, test an in-place upgrade from 0.2.12, the Android
  picker, OCR, audio encoding and sharing. Test restore on an empty install.

- **v0.2.7 (version code 9)** introduced one timeline with
  permanent **All**, **Transcript** and **Assistant** tabs. All opens first.
  Keep replies free of bylines, put source counts inline and keep quick
  prompts behind the lightning button.

- **v0.2.6 (version code 8)** changed the Android display name to **The Quib**
  and kept the v0.2.5 meeting interface.

- **v0.2.5 (version code 7)** added compact project rows, Claude public snapshots,
  saved conversations, ZIP/JSON export selection and Android sharing. See
  `ClaudeChat.java`, `ClaudeArchive.java` and `ClaudeImportTest.java` alongside
  the existing ChatGPT reader. The Java importer matched the visible messages
  in a live snapshot. Public Claude retrieval remains best effort.
  **Angular** is the chosen logo. The horizontal crossbar through the 7
  extends into a straight, flat-ended Q tail. Curved, Goofy and Halloween
  are future options kept separately from the app in the Quib27 brand archive.
  Keep the two copies of `icon.svg` and
  both Android vector drawables in sync when changing the mark.
  The v0.2.5 update kept the previous database schema.

- **Meeting deletion is deferred.** If added later, show **Delete** only
  after a long press on a saved meeting row. A normal tap opens the meeting.
  Keep the confirmation step so a long press alone never deletes anything.

- **Android v0.2.4 (version code 6)** used a curved Q tail. See
  `android-v0.2.4` for that milestone.
- **Full ChatGPT conversation import:** v0.2.3 added Android Share-sheet support,
  a project picker and a durable import inbox. It tries anonymous conversation
  JSON, the other share JSON interface, then saved HTML. A live owner-supplied
  share imported 534 user/assistant messages as 698 passages, matching the
  independent reference exactly. Attachment bytes are separate from chat text.
  These ChatGPT interfaces are internal and can change.
- **Meeting workflow:** phone microphone listening, saved recordings, project
  briefs, PDF/text/chat context, citations and local API-usage estimates.
  Multiple PDFs and text/chat files can be selected together. See [ANDROID.md](ANDROID.md).
- **Pi scope:** the Android agent gets only `propose_meeting_updates` or
  `answer_meeting_question` for its current operation. Native code owns credentials,
  network access, recording and storage. Keep this limited tool surface.

## Other products in this repository

- **Desktop reader:** the separate v0.4.0 preview has Today, Library, connections,
  reading views, editions and optional email/Kindle delivery. See [DESKTOP.md](DESKTOP.md).
  Changing the development computer does not move its library automatically.
- **Original Kindle services:** run independently on the original laptop.
  The reader's historical import was a one-time operation; do not reconnect it to
  those services or start another delivery scheduler while setting up development.
  If the old laptop is retired, moving those jobs requires their private
  configuration and delivery history, as described in [SERVICES.md](SERVICES.md).

## Android releases from any computer

The owner uses a Samsung S24. Check upgrade retention, room audio, long locked
meetings and Samsung battery handling on that phone. Offline tests use simulated
API responses. Check live model access, search and opening citations separately.

Use [GitHub Actions → Android APK](https://github.com/arbi11/kindle_service/actions/workflows/android-build.yml)
to produce signed updates. Select **Run workflow → main**. The existing publisher
key is held in the private `android-release` GitHub environment, supplied to the
runner for signing and removed from temporary storage afterward. That environment
permits only `main`; the workflow is manually started and has read-only repository
permissions. The key and its password are excluded from source and build artifacts.

After the run succeeds, download its **quib27-android** artifact. It contains the
APK, SHA-256 checksum and a build record identifying the source commit and signing
certificate. The workflow keeps artifacts for 30 days and does not publish
a GitHub Release. Keep a private copy of the signed files. Check the
[`0.2.12` verification steps](docs/android-v0.2.12.md#verify-the-signed-apk)
with the new release's metadata before delivery.

The first [verified hosted build](https://github.com/arbi11/kindle_service/actions/runs/48753153441)
ran from a fresh GitHub runner on 11 December 2026. It passed the signing, agent,
JVM and lint checks, signed the APK with the original certificate, uploaded the
artifact and completed temporary-key cleanup. The separate repository tests also
passed for that source commit (`20b238b`).

**No signing-folder transfer or local Android SDK is needed for this release
route.** Log into GitHub as the owner or an authorized maintainer from the new
computer. With GitHub CLI, start the same build using:

```sh
gh workflow run android-build.yml --ref main
gh run list --workflow android-build.yml --limit 1
gh run download RUN_ID --name quib27-android --dir dist
```

Wait for that run to succeed before downloading. GitHub build secrets remain with
the repository; `git clone` retrieves the source and build instructions.

The existing release certificate's SHA-256 fingerprint is
`bf04c8a9cd43f06b873245660ea00cc5c2d526008ccc0552b4e616e8f86feeb5`.
The builder checks the keystore and the finished APK against this fingerprint and
refuses to silently generate a different publisher identity on a fresh computer.

Optional local signed builds still use the original files under
`~/.config/quib27/android-signing/` (`quib27-release.jks` and `signing.json`), or
explicit `QUIB27_SIGNING_STORE` and `QUIB27_SIGNING_PASSWORD` environment variables.
Keep any local signing backup private and outside the checkout. Local debug
builds use a development key and need no publisher credentials.

## Personal data and test fixtures

Changing development computers requires no transfer of the phone library.
To change phones, use **Settings → Data → Back up library** and restore
into an empty project library. The backup is unencrypted. Keep it private.
Re-enter provider keys and set preferences on the new phone. Usage counters
and pending shared imports stay on the old phone.

Other private material is optional, depending on what you need to run:

| Local item on the current Linux laptop | When to transfer it |
| --- | --- |
| `~/.local/share/daily-edition-preview/` | To keep the owner's desktop preview library, settings and context |
| `~/.local/share/daily-edition/` | To keep the older default desktop library |
| `~/.config/raindrop-kindle/openai_api_key` | If live development tests need the existing OpenAI key; entering a project key again also works |
| `~/.config/raindrop-kindle/` and `~/.config/youtube-kindle/` | Only if deliberately migrating the original services |
| `~/.local/state/raindrop-kindle/` and `~/.local/state/youtube-kindle/` | Delivery history, transcripts and books if deliberately migrating those services |
| Owner-supplied recordings, PDFs and transcript files | If further tests need those private fixtures |

Close the desktop reader before copying its whole data directory. Filesystem
copies do not move OS credential-store entries; re-enter those keys on the new
computer. For a different host OS, use the data locations in [INSTALL.md](INSTALL.md)
or open the copied library with `--data-dir`. None of these private items belongs
in GitHub. Build caches and virtual environments can be recreated.

## Build locally for Android development

Install Git, Python 3.11+, JDK 17, Android SDK **platform 36**, **build-tools 35.0.0**
and platform-tools. Set `JAVA_HOME` and `ANDROID_HOME` to those installations.
Android Studio's SDK manager can install the SDK packages.

The following commands use a Unix shell; in PowerShell use `python` and set the
environment variables with `$env:JAVA_HOME` and `$env:ANDROID_HOME` instead.

```sh
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
python3 build_agent.py
python3 build_android.py --debug
```

`build_agent.py` installs the pinned Node runtime and npm dependencies for the
current host. `build_android.py` bundles the agent, runs the offline agent/JVM
checks and release lint, and builds and verifies the APK. A local signed release
needs the optional publisher credentials above; the GitHub build supplies them
automatically. No model API key is required for these build checks. The Gradle
wrapper downloads its pinned distribution on first
use. These commands build the emulator development APK. Use the signed GitHub
build for updating the app on the S24. A debug APK has a different signing identity.

The 0.2.17 local debug output is `dist/quib27-android-0.2.17-debug.apk`.
A signed build of this version produces `dist/quib27-android-0.2.17.apk` with
`.apk.sha256` and `.build.json` files.
Keep installers out of the source tree. Install the signed update over the
current phone app without uninstalling.

Do not copy the old laptop's `agent/runtime`, `node_modules`, Python virtual
environments or SDK as a substitute for setting up a different OS/architecture.

## Run desktop development if needed

After building the agent, create a Python virtual environment and install the
desktop dependencies. On Linux/macOS:

```sh
python3 -m venv .desktop-venv
.desktop-venv/bin/python -m pip install -r requirements-desktop.txt
.desktop-venv/bin/python daily_edition.py --data-dir artifacts/dev-reader --no-keyring --no-scheduler
```

On Windows the interpreter is `.desktop-venv\Scripts\python.exe`. This creates
an isolated reader profile. Use the privately copied library path only when you
intend to open your own reading data. The original Kindle jobs do not need to be
installed or started to develop the Android app or reader.

## Files to start with

| Area | Source |
| --- | --- |
| Android release/version and dependencies | `android/app/build.gradle`, `build_android.py` |
| Android native app, persistence and import | `android/app/src/main/java/com/arbi11/quib27/` |
| Android UI in `android/app/src/main/assets/` | `index.html`, `app.js`, `app.css`, `exports.js`, `exports.css`, `library.js`, `library.css` |
| Packaged Android UI checks | `tests/android_meeting_ui.py`, `tests/android_settings_ui.py`, `tests/android_web_ui.py`, `tests/android_files_ui.py`, `tests/android_export_ui.py`, `tests/android_library_ui.py` |
| Transcript recovery and history | `recovery.js`, `TranscriptStore.java`, `TranscriptRecovery.java`, `TranscriptionPass.java`, `RetryPolicy.java` |
| Scribe and speaker labels | `Enhancement.java`, `Scribe.java`, `ScribeResponse.java`, `KeyStore.java` |
| Recording assembly and encoding | `MeetingAudio.java`, `MeetingAac.java` |
| Selective exports and sharing | `ExportPlan.java`, `ExportText.java`, `ExportFiles.java`, `Transfers.java` |
| Library backup and restore | `Backup.java`, `BackupArchive.java`, `Store.java` |
| Android attachments and evidence | `MeetingFile.java`, `OfficeFiles.java`, `Documents.java`, `FileAccess.java`, `AttachmentRanking.java`, `Store.java` |
| Android model settings, web search and estimates | `AssistantSettings.java`, `QuestionWeb.java`, `WebResearch.java`, `Usage.java` |
| Android discussion focus and suggestion timing | `Store.java`, `MeetingNotes.java`, `SuggestionTiming.java` |
| Android recording and review timing | `ListeningService.java`, `MeetingLanes.java`, `ReviewWindow.java`, `PcmActivity.java` |
| Android launcher/notification artwork | `android/app/src/main/res/` |
| Shared brand artwork | `android/app/src/main/assets/icon.svg`, `desktop/ui/icon.svg` |
| Android Pi runtime and tests | `agent/android.mjs`, `agent/android.test.mjs` |
| ChatGPT share retrieval | `ChatShares.java`, `SharedImports.java`, `Documents.java` in the native source directory |
| Desktop reading UI/backend | `desktop/ui/`, `desktop/` |

Private test captures under the old checkout's ignored `artifacts/` directory are
not distributed. Durable behavior, limitations and validation results are recorded
in [ANDROID.md](ANDROID.md), [DESKTOP.md](DESKTOP.md) and the release notes.

Before leaving a session, commit completed authorized work, push `main`, and update
this handoff when the project status or next step changes. Check the remote commit
matches the local commit. Keep incomplete or private test material out of commits.
