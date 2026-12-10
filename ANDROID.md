# quib27 for Android

A standalone personal meeting assistant for in-person meetings and saved recordings.
It runs on the phone and uses your OpenAI API account directly. A laptop and a
Quib27 server are not required. This is a separate Android preview of the meeting
assistant, not a mobile edition of the desktop reading library.

## Install on your Samsung S24

1. Transfer `quib27-android-0.1.0.apk` to the phone, for example using LocalSend or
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
4. Read occasional suggestions and explanations, or type a question. The three
   shortcuts are **What should I ask next?**, **Explain that** and **How does this
   affect us?** Replies show the transcript timestamp they used.
5. Tap a supporting passage to inspect its source or play the recording clip.
   Confirm a proposed personal commitment only if it is yours. Dismiss unhelpful
   notes. Tap **Stop** to end microphone listening; saved audio finishes processing.

The assistant is silent and selective: an empty suggestion feed is valid. It does
not speak over the meeting, identify speakers from their voices, send messages or
execute tasks. This version does not capture phone calls or other apps' audio.

## Timing, recordings and context

- Microphone audio is saved in approximately 15-second WAV clips. Proactive reviews
  normally follow about 30 seconds of transcribed speech. Network/model time adds
  latency; the UI displays transcription progress and pending segments.
- Asking a question flushes the current microphone clip and waits for that audio
  to be transcribed. The question stays anchored to that point when retried.
- **Import a saved recording** copies the file into private app storage first.
  Tap **Analyse saved audio** to begin. Android decodes it into 90-second clips;
  processing can be paused and resumed. Supported formats depend on Android's
  codecs, including M4A/AAC, MP3 and PCM WAV. Limits: 300 MB and six hours.
- PDFs: up to 50 MB / 300 pages. Bundled Latin OCR reads text on the phone, including
  scanned slides. Charts, diagrams, layout and handwritten material are not
  interpreted. Check extracted numbers against the original.
- Public ChatGPT links can be unavailable, revoked or blocked by ChatGPT. If a
  direct import fails, import saved HTML/JSON or paste the conversation. Page
  scripts are parsed as data and never executed. User/assistant messages retain
  their roles; prior AI answers remain unverified material.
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

Use JDK 17, Android SDK platform 36 with build-tools 35.0.0, Python 3.11+ and
Node.js 22.19+ (the desktop repository's bundled Node 24 also works).

```sh
cd agent
npm ci --ignore-scripts
cd ..
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
export QUIB27_NODE=/path/to/node
python3 build_android.py
```

The builder runs the agent tests, Android unit tests and release lint, then creates
`dist/quib27-android-0.1.0.apk` and its SHA-256 file. Use `--debug` for development.
The Gradle wrapper is pinned to Gradle 8.13 with its distribution checksum. Build
products, generated agent assets, API keys and signing files are excluded from Git.

Release signing material is created locally in
`~/.config/quib27/android-signing/`. Back up that directory securely: losing the
key prevents compatible updates to existing installations. The builder refuses
to silently replace a missing key/configuration. Never commit these files.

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

The signed APK was installed and exercised from a clean Android 16 emulator.
All 60 agent checks, 22 JVM validation/parser checks and release lint passed.
Emulator checks covered actual microphone input from a saved recording, locked
screen processing, cited replies and audio playback, microphone privacy gaps,
process interruption/recovery, dark mode, navigation and the final installer.

A full 92-minute M4A was decoded into 62 continuous clips across interruption and
resume; its first six minutes were transcribed and reviewed. A scanned 23-page
PDF and a complete 445-message conversation were imported on Android. The tested
public ChatGPT link returned HTTP 503 on both Android and the laptop; the saved
HTML/file and paste paths are available. Physical Samsung S24 validation remains
the next step, especially room acoustics, calls and long background listening.
