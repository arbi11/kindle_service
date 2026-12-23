# The Quib 0.2.17 · Automatic Markdown conversion

Version code 19 updates the existing Android app `com.arbi11.quib27`.
This release builds on [0.2.16](android-v0.2.16.md).

## Updating your library

1. Finish any active meeting. Install the signed APK with **Update** and
   open The Quib once. Keep the app installed and retain its storage.
2. Continue using the app. Android schedules local conversion across all
   projects, including meeting attachments and earlier imports. No re-upload
   or API key is needed. A file linked to several meetings is processed once.
3. Open **Files** in a meeting or **Project context** in a project. Open an
   item to check its text or save its Markdown and any stored original.

| File status | What it means |
| --- | --- |
| Preparing Markdown | Saved text is still available. Android can defer work during low battery or storage. The app checks for an active recording or enhancement before starting the next file. |
| Markdown ready | The conversion and full-text index are ready. |
| Markdown · basic search | The text is ready. The device is using basic search for this item. |
| Markdown from saved text | The original could not be read again. The app used its saved passages. |
| Conversion failed | Conversion could not finish after retries. Existing passages and citations stay available. |

For either of the last two states, open the file and choose **Retry conversion**
after addressing the cause. If a file was already missing, conversion cannot
recreate the original bytes or recover text that was never saved. Check
scanned pages and spreadsheet values against the original. The existing
[format and size limits](../ANDROID.md#file-formats-and-limits) still apply.

## What stays private and intact

- Conversion runs on the phone. Imported chats use their saved turns. Only a
  manual **Refresh link** requests a newer public conversation.
- Project and meeting links and assistant access switches stay as configured.
  Conversion leaves project briefs, recordings and transcripts alone.
- File contents and earlier quoted passages remain available. When extraction
  changes, ordinary searches use the latest passages. An older citation opens
  the original text with **Open current version** for comparison.
- Each file is published in one database transaction. Interrupted work can
  resume with the previous text intact. Stored Markdown, the search index
  and earlier passages use additional device storage.
- Library backups retain format v3. Restore on this version to carry over
  passage history and rebuild local Markdown and search data.

## Upgrade checks

Use a test library with a document linked to two meetings, a restricted file,
a shared chat and an answer citing a passage. Check file counts and access
before and after the upgrade. Compare exported originals byte for byte.
Confirm that a changed passage is searchable and that the old citation still
opens the earlier wording. Test a restart mid-conversion and a backup restore.
On a phone, also check OCR, deferred work and resumption after reboot.
