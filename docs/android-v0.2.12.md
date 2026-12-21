# The Quib for Android 0.2.12

**20 December 2026 · Android meeting-assistant milestone**

The Quib can now produce a second transcript for a saved meeting, export
selected material and move a library to a new phone. Existing recordings
and original transcripts stay in place. Meeting-assistant updates continue
on **0.2.x**. The combined app with Reading, Meeting and Library will use **0.3.x**.

## Working with saved meetings

| Goal | Where to go | What to expect |
| --- | --- | --- |
| Identify speakers | [Meeting → ⋯ → Enhance transcript](../ANDROID.md#enhance-a-saved-transcript) | Review the cost and confirm before sending that recording to ElevenLabs Scribe v3. Compare Original and Enhanced and edit speaker names in Transcript. |
| Share part of a meeting | [Meeting → ⋯ → Export meeting](../ANDROID.md#export-selected-data) | Choose audio, transcripts, discussion, suggestions, references, details or individual attachments. |
| Export across meetings | [Project → ⋯ → Export project or Settings → Data → Export data](../ANDROID.md#export-selected-data) | Select items by meeting or type. Shared attachments count once within a project. One or two output files stay separate. Three or more become one ZIP. |
| Move to a new phone | [Settings → Data → Back up library](../ANDROID.md#back-up-and-restore-the-library) | Keep the unencrypted backup private. Restore it into an empty library. Enter provider keys and preferences again. Usage and pending shares stay on the old phone. |

**Only a library backup can restore the app's data.** An export ZIP is for
reading or sharing. Both operations run locally without model calls. Choosing
a cloud destination can transfer the files off the phone.

## Meeting behavior to preserve

- [All](../ANDROID.md#meeting-screens) combines speech, suggestions and discussion.
  Transcript and Assistant filter the conversation. Files groups the meeting's
  attachments. Discuss keeps a suggestion in focus for follow-up questions.
- OpenAI handles the original transcription. [Live suggestions and Discussion](../ANDROID.md#models-and-effort)
  have independent model and effort settings. The original transcript supplies
  evidence for both, even when an enhanced copy exists.
- Enhancement is optional and manual. A successful rerun replaces the enhanced
  copy and speaker names. A failed run preserves them. Check provider usage
  before retrying a timeout.
- [Meeting files](../ANDROID.md#meeting-files) also appear in project context.
  In ⚡, meeting files start enabled and other project files start disabled.
  These choices persist per meeting. [Web search](../ANDROID.md#web-search)
  requires project permission, opt-in for that question and confirmation of
  the exact public query.

## Verify the signed APK

| Release record | Value |
| --- | --- |
| Tagged Android source | [`android-v0.2.12`](https://github.com/arbi11/kindle_service/tree/android-v0.2.12) at [`8868555a7cc6b4601b9adc59ef513bbd5a33fc50`](https://github.com/arbi11/kindle_service/commit/8868555a7cc6b4601b9adc59ef513bbd5a33fc50) |
| Build | [Android APK](https://github.com/arbi11/kindle_service/actions/runs/50639046774) · [Repository tests](https://github.com/arbi11/kindle_service/actions/runs/50639032451) |
| App | The Quib · `com.arbi11.quib27` · Android 14 or later |
| Version | `0.2.12` · version code `14` |
| Data | SQLite schema 6 · library backup format 1 |
| Signed APK size | 51,453,066 bytes |
| Signed APK SHA-256 | `d526299f7af6a4078a00d24a9d371ddb933fd2e3e1cb70363035d816281f4d2e` |
| Publisher certificate SHA-256 | [`bf04c8a9cd43f06b873245660ea00cc5c2d526008ccc0552b4e616e8f86feeb5`](../android/release-certificate.sha256) |

The tag preserves the shipped source. GitHub retains the build artifact for
30 days. Keep the APK, checksum and build record together. To verify the
original APK from the extracted artifact, use Android SDK Build Tools and run

```sh
apk=quib27-android-0.2.12.apk
sha256sum "$apk"
apksigner verify --verbose --print-certs "$apk"
cat quib27-android-0.2.12.build.json
```

Compare the APK digest and signer certificate digest separately against the
table. The APK digest identifies this exact build. For each future release,
check its own `sha256`, `version`, `version_code` and `source_commit` in the
build record. Require `source_dirty` to be false and compare
`signing_certificate_sha256` with the pinned publisher certificate.

## Validation

- The signed workflow and repository tests passed. All 187 JVM tests,
  71 agent tests and 9 signing and build tests passed locally. Release
  lint reported zero errors and three warnings covering the AndroidX Core
  version, cursor type handling in `Store.java` and JavaScript in the
  local WebView in `LocalContent.java`.
- The signed APK matched the recorded source, package, publisher, launcher
  artwork and bundled interface. All six [screen suites](../ANDROID.md#check-the-packaged-meeting-screens)
  passed in three layouts each using Chromium and a simulated Android bridge.
- Host tests covered a schema 5 to 6 upgrade, a library with 61 clips and
  47 questions, export selection and packaging, backup to a new location,
  refusal to overwrite projects and rollback after checksum damage.
  The enhancement test used simulated ElevenLabs responses and a host audio
  encoder.

## Checking the upgrade from 0.2.12

1. Verify version name `0.2.13` and code `15` in [the Android build](../android/app/build.gradle).
   Keep the same package and publisher. Build from `main` using the
   [existing signing workflow](../ANDROID.md#signed-apk-through-github).
2. On a phone, [update in place](../ANDROID.md#update-the-quib-on-your-samsung-s24)
   from 0.2.12. Check recordings, attachments, speaker names, discussions,
   permissions, saved keys and settings. Exercise recording with the screen locked.
3. Check the Android file picker, AAC encoding, playback, sharing two files
   and saving a three-file ZIP. Restore a 0.2.12 backup on a separate empty
   installation and compare the recordings and linked files.
4. Use an approved sample to check live transcription, web consent and links,
   speaker labels and actual ElevenLabs billing. These device and provider
   checks remain open.
5. Tag the verified source `android-v0.2.13` when it ships.

See the [development handoff](../HANDOFF.md) for source files and setup.
