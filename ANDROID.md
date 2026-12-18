# quib27 for Android

A standalone personal meeting assistant for in-person meetings and saved recordings.
It runs on the phone and uses your OpenAI API account directly. A laptop and a
Quib27 server are not required. This is a separate Android preview of the meeting
assistant, not a mobile edition of the desktop reading library.

## Codex memory preview on Android

This branch builds **Quib27 Capture** as a separate app with its own empty
database. The existing Quib27 installation and its API key stay separate.
Capture and local review work without an API key. Use a harmless test chat for
the first trial. Nothing needs to be installed or configured on a work computer.

### Try a short conversation

1. Create a project. Open **Project context → Codex memory**.
2. Enter the title exactly as it appears above the conversation. Paste the full
   value from **Copy thread ID**. Quib27 uses the ID to group imports locally.
   It cannot fetch the chat or verify the ID against the screen.
3. Choose one of the capture methods below. Review the result on your phone.
   Remove sensitive text, code and anything you cannot store. Check numbers,
   names, ordering, repeated lines and both ends of the capture.
4. Leave **Include this thread in meetings** off for a local test. Confirm the
   destination, save and tap the saved thread to inspect the passages.
5. Add a harmless follow-up to your test chat, then repeat capture. The same
   thread should occupy one context slot. Compare new and matched counts and
   verify the last follow-up appears once.

### Capture methods

- **Selected text.** Select a reply and choose **Save to Quib27** if the
  Android app offers that action. Otherwise copy and paste it in Codex memory.
  This path transfers the selected text only.
- **Scroll capture.** Optional Android Accessibility access allows a service to
  read screen content. This service is limited to the ChatGPT package and
  requires a separate start for each run. Open Accessibility settings from the
  capture page and enable **Quib27 · Codex capture** only if you want this
  access. Return, tap **Arm scroll capture**, then open the target chat at the
  latest reply within 90 seconds. Check the title and tap **Start** on the bar.
  Keep the chat in the foreground. **Stop** keeps the partial result for review.
  **Discard** clears it. Reopen Quib27 to review. You can disable the service
  afterward. If access is unavailable or Android blocks it, use paste or OCR.
- **Scrolling screenshot.** Choose one cropped, permitted long screenshot. OCR
  runs on the phone in overlapping sections. The app keeps no extra image
  copy. The original remains with the provider. Use PNG, JPEG or WebP up to
  16 MB, 4,096 × 65,535 pixels and 100 megapixels. As with PDF imports,
  Google ML Kit may send diagnostics. Latin text works best.

The screen reader checks the visible title, foreground package and window,
skips controls and editable fields, and only requests backward scrolling.
It never clicks a conversation control or sends a prompt. Two chats can have
the same title. The screen may omit content, flatten tables, hide labels or
scroll in a different order. Capture stops if it cannot identify a suitable
header and list. A view count is not a message count. Android and Codex
versions can expose different accessibility information. Confirm coverage
on the target device before relying on it.

### Updates and use during meetings

- One project can hold the same ID independently of another project. A thread
  takes one slot even after repeated saves. Adjacent screen overlaps are
  matched in sequence. On later imports, each existing matching passage
  accounts for one occurrence. Matching ignores whitespace. Edits, differing
  boundaries or OCR changes can produce separate passages.
- **Stop at a match** looks for three substantial, distinct, consecutive
  passages at the end of the previous import. Repeated text can cause an
  early stop. Turn this off to check older edits. **Replace all active
  passages** is for an intentional replacement after a full review. Older
  evidence remains readable through prior citations.
- Only enabled threads participate in meeting retrieval. With permission,
  the existing assistant may send selected excerpts, source titles and
  meeting material to OpenAI. The local grouping ID is excluded from source
  metadata sent to the model. Review the text itself for identifiers. Pause
  stops future retrieval of the thread. Earlier answers and cards may still
  include quoted material. Codex text has unknown speakers and is treated as
  unverified background. The assistant can compare it with current speech
  and cite both sources. A newer import alone does not establish a decision.
- A scan stops at 200 views, three minutes, eight unchanged views, 2,000
  blocks or 240,000 characters. Drafts stay in memory and expire after 30
  minutes or process loss. A thread holds up to 3,000 active passages.

### Build the isolated preview

The preview workflow runs on pushes to `feature/android-codex-memory`.
It needs no publisher secrets. The artifact `quib27-capture-preview` contains
the test APK, checksum and build record. Each fresh runner uses a disposable
debug certificate. A later preview with a different certificate may require
removing **only the preview**, which deletes its local data. Keep the main
Quib27 app installed. Use synthetic data in preview builds.

For a local build with the Android SDK configured as in [HANDOFF.md](HANDOFF.md),
run `python build_agent.py`, `node --test tests/capture.test.cjs` and
`python build_android.py --debug`. The instructions below cover the earlier
release builds.

## Install on your Samsung S24

1. Transfer `quib27-android-0.2.4.apk` to the phone, for example using LocalSend or
   a USB cable. Open the APK in Samsung My Files.
2. If Android asks, allow that file-opening app to install this APK. Complete the
   installation. Samsung's Auto Blocker may also need to permit this installation.
3. Open **quib27 → Settings**, paste your OpenAI **API** key, save and tap
   **Test connection**. ChatGPT subscriptions and API billing are separate. The
   default assistant model is `gpt-6.2-sol`; transcription uses `gpt-transcribe`.

Requires Android 14 or later, internet access for transcription/assistance and
sufficient local storage for recordings. The supplied APK is signed for direct
installation; it is not a Google Play release. Keep the same signing key for
future updates, which Android can install over this version without clearing data.

## v0.2.4 — Refined identity

The approved Q/27 mark now uses balanced numerals, a curved Q tail and forest
green. The app header and desktop logo use the same artwork. Android has separate
foreground/background layers for launcher masks and a monochrome themed-icon
layer, following the [Android adaptive-icon guidance](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive).
The recording notification uses a transparent white mark.

Install over the existing app to keep its data and API key. This visual update
does not change recording, conversation importing or the database.

For moving development to another computer, read [HANDOFF.md](HANDOFF.md). Signed
updates can be built in GitHub Actions using the existing private publisher key;
there is no signing-folder transfer to perform for that workflow.

## v0.2.3 — Share directly from ChatGPT

1. In ChatGPT, open the conversation and choose **Share**.
2. Select **quib27** in Android’s Share sheet.
3. Tap the destination project, or create a project there.

Quib27 downloads the shared conversation, saves its user/assistant text as project
context and shows the imported message count. An OpenAI API key is not needed for
importing. The existing link field uses the same conversation reader.

Retrieval tries ChatGPT’s anonymous conversation JSON, its other share JSON path,
and the saved-page parser. This fixes shares whose normal page returns an error
while conversation JSON remains available. These are internal ChatGPT interfaces
and can change. A private `/c/…` address is not a share link; use ChatGPT’s Share
command. The selected sharing snapshot determines which messages are available.
Referenced attachment bytes are separate from the conversation text; PDFs, text
files and recordings can also be shared directly into Quib27.

Shared imports appear under **Shared imports** until finished. Downloads continue
when navigating within the app, survive activity/theme changes, and can be retried
from the saved inbox after a process interruption. Re-sharing identical content
keeps one context source. Incoming data is copied/stored on the phone; Quib27 does
not upload it to a hosted Quib27 service. Importing a recording saves it for the
existing **Analyse recording** action.

The update includes the text-file, batch-import and interface fixes below. Install
it over the existing app to keep projects, recordings, context and the saved key.

## v0.2.2 import fixes

**Project context → Text / chat files** accepts plain `.txt` transcripts and
Markdown, alongside single-conversation JSON and saved ChatGPT HTML. UTF-8 and
UTF-16 files are supported, including byte-order marks. Plain text keeps the
filename and is available as project evidence without inventing speaker roles.
**Paste text** accepts notes, transcripts and conversation text directly.

You can select several PDFs or text/chat files in one Android file-picker visit
(long-press a file to start selecting). Files are processed in order. If one fails,
the others are kept and the failed filenames are shown. Unsaved pasted text and
links remain in place during attachment refresh. Up to 20 context files can
be attached to a project. Recordings are still selected one at a time.

Shared-link failures now report unavailable content or the actual HTTP error and
expand **Paste text**. A shared page that ChatGPT does not serve cannot be imported;
a text file or pasted transcript works independently of that link.

This version includes the quieter copy and section shading below. Install over the
existing app with the same signing key; the database format is unchanged.

## v0.2.1 interface update

Meeting actions, project context and saved meetings use muted sage, slate and warm
grey surfaces in both light and dark mode. File rows show the filename and page or
message count. General import limits, OCR notes and data information live in
**Settings → Data & app info**. Actionable import errors stay visible. Short success
messages clear automatically.

Install over the existing app to keep your projects, recordings, context and API
key. This update does not change the database format.

## Your first meeting

1. Create a project. In its brief, explain your role, what the project is about,
   the names/terms to recognize, and what matters to you in meetings.
2. Expand **Project context** to attach PDF slides/documents, import a public
   ChatGPT shared-conversation link, or import/paste conversation text. Context is
   kept inside that project. Earlier recordings in the same project can also be
   selected as background evidence by the assistant.
3. Enter a meeting title and tap **Start listening**. Allow microphone access
   while using the app and allow notifications. Place the phone where the room's
   speech is audible. Start this from the open app; recording has a visible
   Android notification and microphone indicator.
4. The shaded **Transcript** strip shows the speech being transcribed and its
   progress. It scrolls separately and can be collapsed. The larger **Assistant**
   area below holds suggestions, questions and replies, with the question box at
   its bottom. Use **Ask next**, **Explain** or **Impact**, or type your own question.
   Replies show the transcript timestamp they used.
5. Tap a supporting passage to inspect its source or play the recording clip.
   Confirm a proposed personal commitment only if it is yours. Dismiss unhelpful
   notes. Tap **Stop** to end microphone listening; saved audio finishes processing.

The assistant is silent and selective: an empty suggestion feed is valid. It does
not speak over the meeting, identify speakers from their voices, send messages or
execute tasks. This version does not capture phone calls or other apps' audio.

## OpenAI usage in Settings

**Settings → API usage** shows this month's estimated spending on this phone,
with separate Assistant/token and transcription/audio-minute totals. It also shows
the total tracked since this update was first opened. Counters persist across
restarts and include connection tests and repeated requests, even if an AI result
is subsequently rejected by the app's evidence checks.

This is a local estimate, not an account-wide billing report or your remaining
$100 credit. Earlier v0.1 usage and other devices are excluded. Requests without
billing counters are marked unknown; models or service tiers without a known
price stay unpriced. The local price table currently covers standard
[`gpt-6.2-sol`](https://developers.openai.com/api/docs/models/gpt-6.2-sol)
(including dated snapshots, cached reads and cache writes) and
[`gpt-transcribe`](https://developers.openai.com/api/docs/models/gpt-transcribe),
checked on 10 December 2026. Transcription uses OpenAI's returned duration when
available and the submitted clip's duration otherwise. Provider rounding, discounts
and pricing changes can affect the final charge.

Use **Account usage** and **Credit balance** to open the official OpenAI pages in
your phone's browser. OpenAI's [organization Costs API](https://developers.openai.com/api/reference/resources/admin/subresources/organization/subresources/usage/methods/costs)
requires a separate Admin API key; the ordinary model key does not grant access to
that account report. This app does not request an Admin key. Cost totals also do
not establish the remaining balance of grants or credits.

Install v0.2 over v0.1 using the same signing key. The database migration adds the
usage ledger without deleting projects, context, recordings, transcripts or notes.
Do not uninstall the previous app to update it.

## Timing, recordings and context

- Microphone audio is saved in approximately 15-second WAV clips. Proactive reviews
  normally follow about 30 seconds of transcribed speech. Network/model time adds
  latency; the UI displays transcription progress and pending segments.
- Asking a question flushes the current microphone clip and waits for that audio
  to be transcribed. The question stays anchored to that point when retried.
- **Import a recording** copies the file into private app storage first.
  Tap **Analyse recording** to begin. Android decodes it into 90-second clips;
  processing can be paused and resumed. Supported formats depend on Android's
  codecs, including M4A/AAC, MP3 and PCM WAV. Limits: 300 MB and six hours.
- PDFs: up to 50 MB / 300 pages. Bundled Latin OCR reads text on the phone, including
  scanned slides. Charts, diagrams, layout and handwritten material are not
  interpreted. Check extracted numbers against the original.
- Public ChatGPT links use the conversation JSON readers first, with a saved-page
  reader available afterward. An unavailable shared import remains in the inbox
  for retry. Page scripts are parsed as data and never executed. User/assistant
  messages retain their roles; prior AI answers remain unverified material.
- The model receives a bounded selection of recent speech, relevant project
  passages and existing notes. Attaching a large document does not mean every
  page is sent on every request.

## On-device data and interruptions

Projects, context, copied recordings, transcripts and notes live in private Android
app storage. The API key is encrypted using Android Keystore; it is not returned
to the reading UI or the Pi agent. Automatic backup/device-transfer of this app's
data is disabled. There is no Quib27 account, hosted database or desktop sync.

Audio clips go directly to OpenAI for transcription. Selected transcript, project
context and chat history go directly to OpenAI for assistance, using the saved API
key. Model requests set `store: false`; the provider's own API data policies still
apply. PDF OCR itself is local. Google's ML Kit SDK may send device/app diagnostics and usage metrics to Google; it does not send PDF images or extracted text to Google. See [ML Kit privacy](https://developers.google.com/ml-kit/terms). Shared-link import contacts ChatGPT.

If AI/network access fails, microphone capture continues and the backlog remains
available. If Android silences the microphone, the app reports the gap. If the app
process stops, completed and partial microphone clips are recovered on next launch;
resume analysis from the saved meeting. It does not restart recording secretly.

For an S24 audit, also test a real room, screen locking for a long meeting, an
incoming call, the microphone privacy switch and Samsung battery management.
If One UI stops background listening, set quib27's battery use to **Unrestricted**.
Emulator checks cannot establish physical microphone quality or Samsung's behavior.
Uninstalling/clearing app storage deletes this local data; this preview has no
cross-device sync or backup/export workflow.

## Build from source

### Signed APK through GitHub

Open [Actions → Android APK](https://github.com/arbi11/kindle_service/actions/workflows/android-build.yml)
and select **Run workflow → main**. When the run succeeds, download the
**quib27-android** artifact. It includes the APK, checksum and source/certificate
record. The workflow uses the existing key from GitHub's private `android-release`
environment; only `main` can use it. This is a manual build and does not publish or
overwrite a GitHub Release automatically.

The publisher key remains outside the public source. The runner creates a private
temporary keystore, verifies its identity, builds and tests the APK, checks the
finished signature and removes the temporary key. Only APKs, checksums and public
build records are uploaded as artifacts. The new computer needs GitHub access to
run this build, with no local signing-file transfer.

### Local development

Use JDK 17, Android SDK platform 36 with build-tools 35.0.0, Python 3.11+ and
Node.js 22.19+ (the desktop repository's bundled Node 24 also works).

```sh
cd agent
npm ci --ignore-scripts
cd ..
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
export QUIB27_NODE=/path/to/node
python3 build_android.py --debug
```

The builder runs the signing checks, agent tests, Android unit tests and release
lint, then creates `dist/quib27-android-0.2.4-debug.apk`, its SHA-256 file and a build
record. This development APK is intended for an emulator. Use the signed GitHub
APK to update the existing phone app. A local signed build with the original
publisher credentials omits `--debug` and produces `quib27-android-0.2.4.apk`.
The Gradle wrapper is pinned to Gradle 8.13 with its distribution checksum. Build
products, generated agent assets, API keys and signing files are excluded from Git.

Local release signing can use the original files in
`~/.config/quib27/android-signing/`, or `QUIB27_SIGNING_STORE` and
`QUIB27_SIGNING_PASSWORD`. A fresh computer should use the GitHub build for signed
updates, or `--debug` for local development. The builder checks the public
certificate fingerprint in `android/release-certificate.sha256` and refuses to
generate a replacement key. Signing files remain private.

## Implementation

Native Java handles microphone capture, foreground services, codecs, SQLite,
Android Keystore, HTTP and document selection/OCR. The functional HTML UI and a
separate, service-owned Pi runtime are packaged in the APK. There is no Python,
Node executable, web server or remote UI in the phone app.

Pi gets one tool per operation: `propose_meeting_updates` for proactive notes, or
`answer_meeting_question` for a direct question. Its native broker permits only
the configured OpenAI model endpoint. It has no browser, shell, filesystem,
credentials, email or task-execution tools. Native code validates source IDs,
exact quotes, update states and personal-commitment rules before saving output.

See [third-party notices](android/THIRD_PARTY_NOTICES.md). This Android preview
uses the repository's proprietary license.

## Validation for this preview

Portable signing was verified on a fresh GitHub runner in
[Android APK run 48753153441](https://github.com/arbi11/kindle_service/actions/runs/48753153441).
Nine signing checks, 60 agent checks, 52 JVM tests and release lint passed. The
keystore and finished APK matched the original publisher certificate, the artifact
was uploaded, and temporary-key cleanup completed. GitHub's artifact archive
digest matched the uploader's digest. The repository's separate test workflow also
passed for source commit `20b238b`. Local builds produced the existing published
APK unchanged and confirmed that private signing material was absent from its
packaged files.

For v0.2.4, all 60 agent checks, 52 JVM tests and release lint passed in a clean
build (zero lint errors). Both header SVGs match the approved artwork and render
through the desktop icon generator. The APK uses the same release certificate as
v0.2.3, and an update installation over v0.2.3 succeeded on the Android 16 emulator.
The APK's embedded logo matches the source; signing material and personal data are
excluded from its packaged files.

For v0.2.3, all 60 agent checks, 52 JVM tests and release lint passed. A disposable
Android sender exercised the real system Share sheet and its content-URI grants
on an Android 16 emulator. Quib27 appeared as a target for text and multiple files.
Both an already-running app and a cold launch imported the live supplied ChatGPT
link: 534 user/assistant text messages, saved as 698 passages. Every saved passage,
role and locator matched the independently parsed reference. Re-sharing kept one
source. Importing used no model API calls and required no API key or ChatGPT login.

An activity/theme recreation during downloading did not interrupt the import. A
forced process stop left a retryable inbox item; Retry completed without adding a
duplicate. The final signed APK repeated the live-link import and exact-content
check. Shared transcript files and fresh-install project creation without an API
key also passed. A private chat address was rejected rather than saved as an
imported conversation. Upgrading over v0.2.2 retained the project, context,
recording and encrypted key. Test data and the test sender were removed afterward.

For v0.2.2, 60 agent checks, 43 JVM tests and release lint passed. The signed APK
was installed over v0.2.0; projects, context, a recording and the encrypted API key
were retained. The supplied 21 KB transcript was selected through Android’s actual
file picker. All 12 saved passages matched its normalized text, including after an
app restart. No model API calls were made for these import checks.

Native checks also covered two PDFs selected together, a three-file batch with one
invalid JSON export (two saved, one reported), failed and successful imports with
unsaved drafts, duplicate detection, and a second picker request leaving the first
request intact. Short pasted notes, success/error notices, both themes and the
composer with Android’s keyboard were checked. The supplied shared link still
returned HTTP 503; the app displayed that error, kept the link and opened the paste
fallback without creating a source.

For v0.2.1, all 60 agent checks, 35 JVM checks and release lint passed. Interface
checks cover the project page, meeting workspace and Settings in light/dark mode,
legacy PDF notes, temporary success messages, readable text and upgrade retention.
The new installer uses the same signing key.

The signed v0.2 APK was installed over v0.1 on an Android 16 emulator. The update
preserved the project, attached conversation, imported recording and encrypted API
key. All 60 agent checks, 35 JVM checks and release lint passed. Live OpenAI checks
covered connection testing, a 90-second recording, a cited direct reply, source
audio playback and persistent usage counters. The import test also covered a
sub-100ms trailing fragment: its audio stays local and does not trigger a separate
transcription request.

UI checks covered light/dark appearance, independent transcript and Assistant
scrolling, keeping the reading position when more speech arrives, collapsing the
strip and using the composer with Android's keyboard open. The final APK was
signature-verified and checked for absence of the owner's API key.

The earlier v0.1 baseline also covered actual microphone input, locked-screen
processing, microphone privacy gaps and process interruption/recovery. A complete
92-minute M4A was decoded across interruption/resume; its first six minutes were
transcribed and reviewed. A scanned 23-page PDF and a complete 445-message
conversation were imported. The tested public ChatGPT link returned HTTP 503 on
both Android and the laptop; saved-file and paste fallbacks are available.

Physical Samsung S24 testing remains necessary for room acoustics, incoming calls
and long background listening. The emulator does not reproduce Samsung battery
management or establish physical microphone quality.
