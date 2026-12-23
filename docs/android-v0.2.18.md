# The Quib 0.2.18 · Meeting controls and Google Drive sync

**Android 0.2.18, version code 20.** Install the signed update over 0.2.17. Drive sync requires a configured Android OAuth client and one consent step on the phone. Live sign-in and uploads still need testing on a device.

## Choose what happens in each meeting

The two switches are independent. Choose them before starting or importing a recording, or open **⋯** in any meeting to change them later. Both default to on. Drive uploads require a separate connection in Settings.

| Assistant | Sync to Google Drive | Result once Drive is connected |
| --- | --- | --- |
| On | On | Transcribe, generate suggestions and answer questions. Sync both files. |
| Off | On | Keep transcribing and syncing. Use the Drive links to ask ChatGPT separately. |
| On | Off | Use The Quib’s assistant without uploading that meeting to Drive. |
| Off | Off | Keep transcribing without new assistant activity or Drive uploads for this meeting. |

With **Assistant** off, the question box is hidden and previous replies stay readable. Queued work stops. Requests already sent may still incur charges. Transcription still uses OpenAI. The Quib also skips this meeting when looking up previous transcripts for another meeting. Existing references in saved replies remain intact.

Turning the assistant back on resumes automatic review with new clips. Earlier speech is available as context and you can ask about the full transcript. Interrupted questions can be retried manually and interrupted searches need fresh approval. The Drive switch still controls both files, including previously saved assistant history.

## Connect Google Drive

You can change the Drive switch even while disconnected.

- **Existing meeting** — open its **⋯** menu and turn off **Sync to Google Drive** before connecting if you want to exclude it from the first sync.
- **New meeting** — set the switch before **Start listening** or **Add files first**. A prepared meeting keeps its choice when you start recording. Each new meeting starts with the switch on.
- **Recording import** — clear the Drive checkbox before confirming the import. For recordings shared from another app, set the switch before choosing a project. The choice applies to all new meetings in that batch.

Choose **Settings → Google Drive → Connect Google Drive**. Read the confirmation, choose the Google account, then select the private folder named exactly **meeting notes** directly under **My Drive**. The Android picker grants access to the folder. A ChatGPT Drive connection cannot provide this Android permission.

The first sync reads all projects and included meetings from the phone, including older pages, drafts, imports and projects without meetings. The layout for an example project is

```text
My Drive
└── meeting notes
    └── Product
        └── Launch review
            ├── Transcript     (Google Doc)
            └── Assistant.json (JSON file)
```

The project and meeting folders follow the names displayed in The Quib. An automatic meeting label can change from a local time to a topic once a call ends. A manual rename takes precedence. Updating either name keeps the same folder and both file links. Two meetings called “Launch review” remain separate. Open the right one from the meeting menu if names repeat.

Each included meeting folder contains **two private files**. The meeting menu has a separate shortcut to open each one. Each link becomes available after its first successful sync. Empty meetings start with a transcript status and valid JSON containing two empty lists. Both links stay the same when content arrives.

- **Transcript** contains the active transcript with timestamps, audio coverage, gaps and a revision marker. New speech, late retries, accepted corrections and changes of the primary transcript update this file.
- **Assistant.json** contains retained suggestions and their updates, followed by your questions and The Quib’s replies. It labels topics and times where available, marks items based on an earlier transcript, and connects follow-ups to the relevant visible suggestion. Pending questions show a status until a reply arrives. Dismissed suggestions, provisional web replies, legacy search-only queries, diagnostic errors and hidden source metadata are excluded. Dismissing a suggestion leaves your saved discussion in place. A previous copy may remain in Google Drive version history.

Project and meeting names, speech and private assistant conversations can contain sensitive information, including references to project files. Sync excludes recordings, attachments, separate project briefs, private role settings, source passages and alternate transcript files. Check recording and storage permissions before connecting. Existing transcript-only development connections must reconnect to authorize both files.

The two files update independently. A blocked Assistant file does not prevent the transcript from updating. Both live files take priority over older meetings. Network conditions, Android background restrictions and Drive processing can delay updates.

## Reading incremental changes

Each meeting has one UTF-8 JSON file with schema `quib.assistant.v1`. Each sync sends a complete snapshot to the same Drive file ID. The Quib groups rapid edits together and skips unchanged content during ordinary sync. Drive uploads the whole file whenever it changes. A reader comparing two copies can process just the changes.

- Compare the top-level `revision` for equality. Revisions identify content and have no chronological order.
- Match entries in `suggestions` and `interactions` by `id` within the same meeting. Process new IDs and changed revisions. Remove missing entries from the current view. An interaction can change from `pending` to `answered` with the same ID.
- A suggestion keeps its original title and its latest status. Its `updates` list contains later proposals. A follow-up links to the retained suggestion through `suggestion_id`. Dismissal removes the suggestion and this link while preserving the follow-up.
- When present, `created_at` is in UTC. Use `audio_through_seconds` to identify how much audio was available. The reply may have arrived later. An `earlier_transcript` flag indicates that the underlying transcript has since changed.

## Ask ChatGPT

1. Open **Meeting menu → Open in ChatGPT**. Review the selectable message. Once both files have synced, it labels the transcript as meeting speech and Assistant.json as private suggestions and Q&A. It asks ChatGPT to distinguish speech from advice, report the latest speech timestamp, cite times and flag gaps or inaccessible files.
2. Select **Copy prompt**, paste it in ChatGPT with the same Drive account connected and add your question. For example, “Which suggested actions did the client actually agree to? Cite the transcript.” **Copy links** copies both labeled links without the instructions. Nothing is sent automatically. The links do not change sharing permissions.
3. If only the transcript has synced, the prompt shows one link. Reopen it when the Assistant file is ready to include both. An open preview never silently adds a private link. **Sync pending** means recent changes may be missing. ChatGPT may have an older copy or lack access to a JSON file. Verify the latest timestamp in Drive. If needed, download the current JSON and attach it to the chat.

The Quib does not collect your ChatGPT conversations. To compare answers with the built-in assistant or Granola, save the exact question, the transcript revision each assistant saw, and the answer you preferred. Keep private replies separate from the managed transcript.

## Control and recovery

- **Turn off for one meeting** to cancel pending uploads and stop future changes to the meeting folder, transcript and assistant file. An already sent request may finish. Existing Drive copies remain. The app hides the meeting’s Drive links and ChatGPT prompt while the switch is off. The meeting stays on the phone, other meetings keep their own settings and the project folder still syncs.
- **Turn on again** to sync the full current meeting, including changes made while off, using the same Drive IDs for the same destination. Sync now and reconnect both respect exclusions.
- Library backups in format v4 preserve both per-meeting switches. Older v1–v3 backups restore with both switches on. Drive authorization, remote IDs and pending uploads stay on the original phone.
- **Sync now** checks the library again. **Reconnect** renews consent for the same account and folder. To switch accounts, disconnect first. The new destination will receive the projects and included meetings.
- **Disconnect** stops future uploads. A request already sent may finish. Drive copies remain in place. To remove the Google authorization as well, use the Google account's third-party connections page.
- Keep personal notes in another document. The next update to either managed file can replace edits made in Drive. Removing local data does not delete remote copies. Keep using the existing library backup for full restoration.
- Leave the managed folders and files in their original locations and keep them private. When a linked item is shared, moved, trashed or unavailable, the app stops updating that item. Check Settings, restore the original item and use **Sync now**. The app does not delete or adopt unrelated same-name items.
- The transcript limit is 1,020,000 UTF-16 units. Each upload is capped at 5,000,000 bytes including multipart headers and metadata. An oversized file is flagged. Its full content remains on the phone. The phone retains the queue when offline. Temporary failures retry with increasing delays.

## Developer setup before signing and device verification

1. In the intended Google Cloud project, enable the [Google Drive API](https://console.cloud.google.com/apis/library/drive.googleapis.com) and [Google Picker API](https://console.cloud.google.com/apis/library/picker.googleapis.com). Configure the Google Auth Platform consent screen and audience. Include the phone's account as a test user if the app is in testing.
2. Register an **Android** OAuth client for `com.arbi11.quib27` and the signing certificate of the update. The publisher SHA-1 verified from the signed 0.2.17 APK is `FB:08:30:5C:AE:D9:86:45:0F:67:60:5E:AD:75:42:2B:3B:B1:97:2D`. A debug certificate needs a separate registration. Never ship client secrets or access tokens in the APK.
3. Use only `https://www.googleapis.com/auth/drive.file`. See [Android authorization](https://developer.android.com/identity/authorization) and the [Google Picker Android flow](https://developers.google.com/workspace/drive/picker/guides/desktop-mobile-picker). Google Play services handles tokens. The app checks the Drive account and selected folder before accepting the connection.
4. Use the existing signing workflow for an in-place update when approved. The folder ID and private account data are never hardcoded into the app. Authorization and queue state stay out of portable library backups.

### Device acceptance checks

Use a test library with invented speech before authorizing a production library. Verify the following on a Play services device.

- Record with Assistant off and Drive on. Confirm transcription continues and usage shows no new suggestion, discussion or web requests. Switch on, ask a question, then switch off during a reply. Verify no late reply appears and Stop completes. Restart and check both preferences. Repeat with a prepared meeting and an imported recording.
- Cancel once. No sync should start. Pick a shared or nested folder. It should be rejected. Select an owned, unshared **meeting notes** under My Drive.
- Exclude an existing meeting before connecting. Create a private live meeting, a draft and an imported recording with sync off. Confirm that no meeting folder or file appears after Sync now, offline edits, restart or reconnect. Turn off a previously synced meeting, edit both files locally and verify that existing Drive copies remain unchanged. Turn it back on and check both updates at the original IDs.
- Check one empty project, two same-name meetings, a saved recording, and an older meeting beyond the first history page. Count folders and open their separate files.
- Record a test call during the first sync. Check the document revision as text arrives and after stopping. Disconnect the network briefly. Confirm a late correction updates the same Doc. Open the ChatGPT prompt. Compare the visible message with the pasted message and verify the Google Docs link and the JSON file link. Check the latest speech timestamp in Drive against the answer in ChatGPT. Ask a follow-up on a suggestion and check that the JSON links the follow-up to the suggestion. Compare the pending and answered records if both states synced. Their IDs should match. Dismiss the suggestion and check the private conversation remains. Confirm that the transcript contains no chat entries.
- Rename the meeting and project, change the active transcript and try reconnecting after an offline edit. Confirm the folder IDs and both file IDs stay stable and that no extra files appear.
- Check a blocked item's status and recovery. Disconnect, edit again and ensure both files stop updating. Confirm audio and file attachments are absent and private discussions appear only in Assistant.json.

## Implementation notes

SQLite schema 15 stores the Drive preference in sessions.drive_sync and includes independent work items for the transcript and assistant. An opt-out clears both work items and blocks new ones in the same transaction. The uploader checks the meeting choice again before each Drive request. Upgrading the earlier schema 12 development build keeps the remote IDs and disables the old transcript-only connection until the user reconnects. Triggers coalesce changes in the same transaction as local edits. Acknowledgements apply to one generation so a rename or correction during an upload remains queued. Initial scans are restartable. The worker reads a separate SQLite snapshot for each file and releases it before upload. A network-constrained Android job helps resume work after interruptions.

The assistant switch uses sessions.assistant_enabled. A local counter changes with each toggle so stale requests cannot publish results after an off/on cycle. The counter and active requests stay on the original device. Skipping reviews advances the review cursor independently of transcription.

Remote identity uses the parent, type and local ID in app-private Drive properties. Known IDs are checked before updates. An uncertain write invalidates the saved content fingerprint until success is verified. A lost creation response triggers identity lookup on retry. Drive imports the transcript as a native Google Doc. The assistant file uses the MIME type `application/json` and a separate identity. If an earlier development build created an Assistant Google Doc, that old copy is left untouched. The new build syncs Assistant.json separately. No server or laptop is required.
