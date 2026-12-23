# The Quib for Android

A personal assistant for in-person meetings and saved recordings. The Quib
stores your library on this phone. It uses your OpenAI API account for the
original transcript and assistant.

**v0.2.18 (version code 20)** adds independent [Assistant controls](#transcription-only-meetings)
and optional [Google Drive meeting sync](docs/android-v0.2.18.md) for existing
and new meetings. Turning off the assistant keeps earlier conversations readable.
Drive sync requires Google Cloud setup and consent on the phone.

**v0.2.17 (version code 19)** automatically converts existing project and
meeting files to Markdown and rebuilds their search index on this phone.
Read the [upgrade guide](docs/android-v0.2.17.md), review the
[24 changes in 0.2.16](docs/android-v0.2.16.md) or jump to
[Files](#meeting-files), [Live advice](#live-advice) or [Transcript review](#enhance-a-saved-transcript).
The [0.2.12 milestone](docs/android-v0.2.12.md) documents the original upgrade path.
[Selective exports](#export-selected-data) and [library backups](#back-up-and-restore-the-library)
work without an API key.

## Update The Quib on your Samsung S24

1. Finish any active meeting before opening the signed 0.2.18 update.
   Keep the existing app installed and open the signed APK from My Files. The Android name
   changed from **quib27** to **The Quib** in v0.2.6.
2. Choose **Update**. The signed build uses the original package ID
   `com.arbi11.quib27` and publisher certificate. If Android offers a new
   installation when the app is already installed, cancel and verify the APK.
   Do not uninstall the app or clear storage to resolve a conflict.
3. Your projects, recordings and settings should carry over. The upgrade
   keeps saved audio and migrates any previous Scribe copy into transcript
   history. An existing primary transcript stays selected. For a first installation, open
   **The Quib → Settings**, paste your OpenAI **API** key,
   save and tap **Test connection**. ChatGPT subscriptions and API billing are
   separate. New installations use **GPT-6.2 Sol** with **Instant** effort
   for both text roles. [Choose models and effort](#models-and-effort) in Settings.

Requires Android 14 or later, internet access for transcription/assistance and
sufficient local storage for recordings. Use the same signing key for future
updates so Android can install them without clearing data.

## Meeting screens

Projects show a single row with the name, call count and last meeting date.
Open a project and tap **Edit** to change its brief or [web search setting](#web-search).
**Start listening** opens the optional title prompt. **Import** selects an
existing recording.

Live and saved meetings open on **All**. Switching tabs keeps your draft.

| Tab | Contents |
| --- | --- |
| **All** (default) | Speech and each original suggestion in recording order. **Review gaps** opens missing clips after recording. |
| **Transcript** | Read versions, listen to saved clips and correct text. Tap a grouped gap to see individual clips. |
| **Assistant** | All private questions and replies, including separate discussions linked to suggestions. |
| **Files** | Attach files or a ChatGPT or Claude conversation. Review Meeting, Project and Chats, including disabled groups. Tap an item for a preview. |

Tap the source count beside a suggestion or at the end of a reply to see
supporting quotes. Open a passage to inspect the project text or play a
recording clip. Scroll up to load older items. The app keeps your place as late
speech arrives. Tap **Jump to live** to return to the ongoing conversation.

### Transcription-only meetings

In version 0.2.18, **Assistant** and **Sync to Google Drive** are separate switches.
Both default to on in **New meeting**, **Import recording** and the **⋯** menu.
A draft keeps its choices when recording starts. Drive requires a separate account connection.

Switch **Assistant** off to stop suggestions, questions, answers and web searches
for this meeting. The question box disappears. Your current thread stays open.
You can still read earlier suggestions and replies, open their sources,
correct the transcript and export the meeting.
Recording and transcription continue, including normal transcription charges.
An assistant request already sent may still incur a charge.
Turning Assistant off also excludes this transcript from automatic lookup as
background for other meetings. Earlier replies and their references are retained.

Turn it back on to ask about the full transcript and resume suggestions on new clips.
The app skips the review backlog and leaves interrupted questions for you to retry.
A pending web search needs fresh confirmation. If Drive sync is on, the transcript
and saved assistant history still sync, and **Open in ChatGPT** remains available.

### Find and name a meeting

On **Projects**, tap the history clock next to **New** to open **All meetings**.
Search by name, project, date (including YYYY-MM-DD) or duration. Search
includes earlier pages. Each result shows its project, date, local time and
recorded length. Imported files show when you added them. **Show older meetings**
loads the next page in either a project or All meetings.

Open any meeting and choose **⋯ → Rename meeting**. A name you enter takes
priority. If you leave a microphone recording unnamed, its start time appears
immediately. After capture the app looks locally for a short, explicitly
stated topic in the first twelve segments of the selected transcript.
It recognizes a few English introductions such as “Let's review the launch
schedule.” Marking a clip unreliable removes it from consideration. This costs
no API calls. Older default date labels also get a time or topic. Imported
filenames stay intact. Automatic topic labels appear in the app only. Use
**Rename meeting** to include the name in exports.

Leaving a meeting does not stop capture. While recording or processing,
tap the active row on **Projects** to return. **Stop** ends recording for
that meeting. **Pause** pauses processing. An interrupted meeting remains
in its project. Tap **Analyse** to continue processing the saved audio.

## Live advice

In a meeting, open **⋯ → My role and goal**. Either field can be blank.
A presenter might enter “Presenting the pilot” and “Agree on a test the client can run.”
These preferences apply to this meeting only. Edit them when your role changes.
They take priority over the general project brief. They cannot identify who is
speaking or recover your side of a call if your audio source omits it.

**Ask this** gives a question,
**Say this** a line or demonstration cue, and **Observe** an implication.
**Challenge** tests an assumption and **Clarify** points out an ambiguity.
**Explain**, **Connect** and **Remember** cover concepts, related evidence
and commitments. Older **Check** cards still work. A review can record what
changed without displaying anything.

Use **⋯ → Decisions & next steps** to review proposals, open questions,
constraints and commitments during or after a call. Tap a source to check
the original passage. Choose **Review** to edit the summary and status.
A date mentioned as a target can remain **Proposed**. Reviewing a note
never changes the transcript. These notes are local to this installation.
A transcript change sets reviewed items aside until you review them again.
An older meeting may have few notes because earlier releases retained only
recent working notes. No background model call reconstructs missing notes.

Tap **Discuss** beside an idea to open its thread in **Assistant**, including
the original sources and earlier replies. **New question** or Back leaves
the thread. Sending from another tab opens a standalone question in
**Assistant**. Your questions and replies stay out of **All**.

Choose **⚡ Quick prompts** for **Ask next**, **What to say**, **Explain**,
**Challenge**, **Clarify** or **Impact**. Each inserts an editable draft.
Review it before tapping Send.

The latest eligible reply offers **Follow up → Go deeper**, **Another angle**
and **Search again**. Search again copies the question into an empty draft
so you can adjust the wording or file access before sending. Use **Read more**
to expand a long reply. A clearly named new subject can override an older
selection for that answer.

Suggestions stay beside the speech they cite after topic changes and after
the meeting ends. Tap **Updated** or **Resolved** to see the original,
revisions and supporting passages. **⋯ → Earlier suggestions** is a shortcut
to older ideas. **Dismiss** hides an idea and briefly offers **Undo**.
Saved exchanges remain in **Assistant**.

Tap anywhere on a meeting row to open it. This version does not offer
meeting deletion.

## Enhance a saved transcript

Once the recording is saved or an import is prepared and paused or finished,
open **Transcript**. Play the audio first. If the missing speech is audible,
try a new transcription. No model can recover sound the microphone never captured.

| What you want to check | Where to tap |
| --- | --- |
| One passage, even if it already has text | Tap a row under **Original** or **Corrected**, then **Retranscribe**. |
| Several clips | Tap a row and **Select multiple**, check the desired clips, then **Retranscribe**. |
| A gap | Tap **Review gaps** on **All**, or expand a time range on **Transcript**. Play individual clips, check any subset or choose **Retranscribe group**. |
| Every remaining gap | **Enhance → Missing sections**. This skips clips with accepted corrections. |
| The whole recording | **Enhance → Entire meeting**, also available from **⋯ → Enhance transcript**. |

Live clips normally last 15 seconds. Imports and interrupted or final clips can
have different lengths. Clips shorter than 0.1 seconds can only be processed
as part of a longer recording. A completed meeting can still have gaps.
**Review gaps** shows their combined duration and opens the saved clips by
time range. **Transcript versions** shows how many original clips contain words.

| Clip label | What it means |
| --- | --- |
| **No signal** | The local check found near-silence or an isolated click and skipped recognition. |
| **Likely silence** | Recognition returned no words and the local activity check found little evidence of speech. |
| **Possible speech · no words** | Recognition returned nothing despite significant audio activity. Listen before deciding whether to retry. |
| **No words returned** | The provider returned a blank result with no further classification. |
| **Very low input** or **Possible echo** | The proposed wording is held for review. |
| **Retrying transcription** | The app has scheduled another attempt on the saved audio. |
| **Retries exhausted** | This clip used its automatic attempts. Play it or choose **Retranscribe**. |
| **Transcription stopped** or **Retry paused** | Check the meeting status, resolve any reported problem and use **Analyse** to continue. |

An older blank with no recorded reason shows **No transcript**. The app
doesn't infer what happened to that clip from later results.

### Review questionable speech

A **Very low input** warning after roughly 30 seconds means you should check
the audio source. The app measures the signal and cannot tell who was speaking.
It can miss a quiet voice or mistake background sound for speech.

During initial recognition the app holds back unusually low-level results
and likely echoes of recognition instructions or overlapping words. Open **Review gaps** or tap
the clip in **Transcript** to listen. **Accept text** puts the held text into
Corrected and makes that version primary. **Retranscribe** requests a new pass.
You can also mark a clip **Unreliable** or **No speech**. Both hide its wording
from Original and Corrected, including transcript exports. Only Unreliable
counts as a gap. **Undo mark** restores the prior state. Full recording passes
have separate timelines. Audio stays intact. Existing meetings are never
silently reprocessed.

Changing the active transcript clears the pinned suggestion and resets working
notes. Earlier replies and suggestions remain readable with the label
**Earlier transcript**, including their historical quotes. To avoid carrying
an error forward, the app starts a new conversation context even if only one
clip changed. This also applies to meetings that cited the changed recording.
A new question can still retrieve relevant speech across the entire active transcript.

### Choose the service and confirm

Review the duration, selection, destination and estimated cost. Tap
**Retranscribe** to send the audio. Keep The Quib open during processing and
review. Playback is local. A manual pass bypasses the quiet-audio filter and
sends no project files, chat, brief or earlier transcript. Each selected clip
is a separate request. Manual requests never retry or change providers automatically.

- **ElevenLabs Scribe v3** requires an ElevenLabs speech-to-text key saved
  in **Settings** or at confirmation. For the whole meeting, the app encodes
  one temporary M4A and sends it to [Scribe](https://elevenlabs.io/docs/api-reference/speech-to-text/convert).
  Leave **Identify speakers** on to separate voices. Use **Speakers** to
  rename labels when available. Check the assignments against the recording.
  [ElevenLabs retains audio by default](https://elevenlabs.io/docs/eleven-api/resources/zero-retention-mode).
- **OpenAI GPT-Transcribe** uses your saved OpenAI key and the same speech
  model used for the first pass. A full pass gives the model longer audio
  intervals, up to about five minutes each, shortened for higher sample rates
  to keep each upload below 25 MB. Timestamps cover the submitted intervals.
  The discussion model's reasoning effort does not apply to audio transcription.
  For selected clips or gaps, **Include up to 1 s of preceding audio** is
  off by default. It can help recover a phrase that crossed a clip boundary.
  The preceding clip must have recognized, unmarked original speech and no
  correction. The added audio is capped at half the target clip's length.
  The confirmation includes the extra time in the estimate. Check the
  proposed text for repeated words before applying it.

### Review, apply or undo

- **Selected clips and gaps** show the original and proposed text. Check
  only the changes to keep and tap **Apply** to make **Corrected** primary,
  or **Keep current** to discard the proposals. A failed request stops the
  batch so you can review any earlier successes. Pending clip results are
  temporary. Finish review before leaving the meeting. Tap a corrected row
  and **Undo correction** to restore the original wording for that clip.
- **Entire meeting** saves a new version for preview. Open the version menu
  at the top of **Transcript** to compare it with earlier passes. **Use as
  primary** selects the preview for **All**, future answers and primary
  transcript exports. You can switch back to **Original** at any time.
  Past answers and citation quotes stay as written.

The original audio stays on the phone. Check provider usage before retrying
a timeout. A full pass needs complete audio, free temporary storage and,
for Scribe, Android AAC encoding. The app can save up to 1,500,000 bytes of
text and turn data per version. Scribe responses support up to 32 speaker
labels and 32 MiB. Missing speaker names or timestamps stay unassigned.

## Export selected data

| Open | Choose |
| --- | --- |
| A saved meeting → **⋯ → Export meeting** | That meeting's content and individual attachments under **Meeting files** |
| A project → **⋯ → Export project** | Selected meetings and **Project context**, including the brief, documents and imported chat text |
| **Settings → Data → Export data** | Projects, meetings and files across the library |

Start with **Select all**, check a group or expand it to pick individual
files. In project and library exports, use **By type** to select, for
example, only transcripts across many meetings. Nothing is selected initially.
These choices are independent of the file access switches in **⚡**.
The picker flags unavailable files and partial transcripts. Project and
library exports skip busy meetings. Finish or pause processing and reopen
the picker to include those meetings.

| Selection | Output |
| --- | --- |
| Audio recording | One M4A by default, or a WAV assembled from the saved clips |
| Transcript | Choose the primary transcript, original, corrections or saved full passes. Each selected version is a separate file. |
| Assistant discussion, Suggestions & insights | Saved questions and answers, or suggestions excluding dismissed items |
| References & citations | Saved quotes, source locations and eligible web links |
| Meeting information | JSON with the title, creation time, duration, recording source and status |
| Transcript diagnostics | Optional JSON with original clip times and outcomes, correction models, automatic attempt history, and gaps and supplied speech ranges for each completed answer. Excludes spoken words, messages, audio, paths and raw errors. |
| Meeting files and project documents | Original attachments in their saved formats |

Choose **Plain text** (TXT) or **Markdown** (MD) for text outputs. Selecting
references does not automatically add the cited documents. Quotes and
answers can contain sensitive material even when the originals are omitted.
Review your choices before sharing.

Diagnostics cover processing on this device from 0.2.16 onward. Older clips
may have an outcome without an attempt history. Backups retain the original
audio, transcripts, basic outcomes and corrections. The local retry schedule,
detailed attempt history and reply coverage stay on this installation.
Export diagnostics separately if you want to keep them when moving phones.

The count reflects **output files**. An attachment linked to several
meetings in one project counts once. Sizes are estimates before compression.

| Selected files | **Save to device** | **Share** |
| --- | --- | --- |
| 1 | Pick a filename and location | Send the file |
| 2 | Choose a writable folder for both files | Send two separate files to an app that supports multiple attachments |
| 3 or more | Pick a location for a single ZIP | Send the ZIP |

Android opens the destination picker or share sheet. Keep the app open
while it prepares the files. If M4A encoding fails, try WAV. WAV files
must fit the standard 4 GiB container. Exporting uses local data and makes no model
requests. A cloud destination or receiving app can transfer the files
off this phone.

## Back up and restore the library

For a phone move, use **Settings → Data → Back up library → Save backup**.
Finish recording and processing first. Save the ZIP somewhere accessible
from the destination phone. **The backup is unencrypted.** Keep it private.

The backup contains projects, briefs, context, meeting links, recordings,
files, original transcripts, accepted corrections, saved versions, the primary
selection, speaker names, discussions, suggestion history, role and goal,
and held or manually marked clips. Version 0.2.18 writes backup format v4 with
each meeting’s Assistant and Google Drive choices. It also reads v1–v3 backups,
which default both switches to on for each meeting. Signing in and connecting a Drive folder stays
a separate step on a new phone. Versions 0.2.14 through 0.2.17 write backup format v3,
read v2 from 0.2.13 and read v1 from 0.2.12. The search index rebuilds on restore. Decisions & next steps, including your edits,
and detailed retry and coverage records stay on the source phone. API keys, app preferences, usage counters and pending
shared imports stay on the source device. A missing referenced file stops
the backup. The archive supports up to 32 GiB of uncompressed library
data, 100,000 media files and 1,000,000 database rows.

1. On the new phone, open **Settings → Data → Restore from backup** with
   an **empty project library**. Restore cannot merge with or replace
   existing projects. Allow space for the ZIP and its extracted contents.
2. Tap **Choose backup to restore** and select a trusted, unmodified ZIP
   created with **Back up library**. A ZIP from **Export data** is for
   reading or sharing and cannot be used to restore the app.
3. Keep the app open. The Quib validates the archive, checksum and project
   links before committing the restored library. A failed validation rolls
   back the import. The checksum detects corruption and cannot verify who
   made the backup.
4. Check representative meetings, recordings and files before retiring
   the original phone. Enter API keys and choose model preferences on the
   new phone as needed.

## Meeting files

Choose **Start listening → Add files first** to
open a draft on **Files**. Tap **Add files**, then **Start** when ready to
record. You can also use **Files → Add files** during a meeting or in a saved
or imported meeting. Each attachment also appears under **Project context**
with its meeting name. Use **Project context → Add files** for project-wide
material.

Choose **Files → ChatGPT link** in a draft, live or saved meeting.
Paste the public URL from **Share → Copy link** in ChatGPT or Claude, then
choose **Add to meeting**. Anyone with that URL may be able to read the chat.
For private conversations choose **Paste text instead** and include only what
you need. A private chat address cannot grant the app access. The app saves
a copy at import time and lists it under **Project context**. A conversation
already stored in the same project can be linked without copying its text again.

Tap **⚡** to control what automatic suggestions and chat can use. Both
file switches are saved separately for each meeting. Both start on for new
meetings. Older meetings retain their choices. In the project, expand
**Project context → Review meeting access** to select the exceptions that
should use both groups. Check the list before applying the change.
**Files → Manage access** edits a single meeting. **Follow up → Search again**
lets you resend the question under the current permissions.

| Switch | Default | Includes |
| --- | --- | --- |
| **Add meeting context** | On | Files attached to this meeting, even if they also appear in the project. |
| **Add project context** | On | Other project imports, including chats, pasted notes and files from earlier meetings. |

If you turn meeting context off, project context cannot re-enable those
same attachments. Both switches leave the project brief, current transcript
and earlier speech in this project available. **Allow web search** still
applies to one question only.

Turning off access keeps saved answers and suggestions visible. Future
requests exclude those that may contain restricted file material, including
older items without an explicit file citation. Affected **Discuss** selections
are cleared. A change cannot recall information already sent.

### Check a source

Open the updated app once. Android schedules conversion across all projects
and meetings in the background, including files you have turned off for the
assistant. Your access choices stay in effect. You can use the saved text
during **Preparing Markdown**. Check for **Markdown ready** in Files.
If an original is unreadable, **Markdown from saved text** means the app
indexed its previously saved passages. Open the file for **Retry conversion**.
Earlier citations open the passage originally used. Choose **Open current
version** to see updated text. Imported chats use their saved turns.

Files shows the total library size for this project. Each file appears once.
Chats show which switch applies. A visible file can still be off for the
assistant. Open a row to page through text, check the extraction method
and coverage, and save Markdown or the stored original where available.
The app searches a local full-text index of passages. It sends selected
excerpts to your configured model, subject to your file switches.

**Refresh link** fetches the current public snapshot. It cannot see later
private turns. **Reprocess** extracts text again from a saved original.
For images, PDFs and supported slide images it can run on-device OCR.
Changed text creates a version so existing citations still open. An unchanged
refresh reuses the source. Older files remain searchable during indexing.

### File formats and limits

Select up to 20 files at a time. Each project holds up to 150 distinct
sources across all meetings and project imports. A file linked to multiple
meetings counts once. **Add files** extracts text on the phone, up to
500,000 characters and 10,000 passages per file.

For a comparison, the app selects up to 12 passages from up to 12 files.
Name the files and locations to narrow the search, for example “Compare
slide 3 in Review.pptx with rows 8–12 in Balances.xlsx.”

| Format | What to check |
| --- | --- |
| PDF, still JPEG, PNG, WebP | Embedded PDF text where supported and on-device Latin OCR. Check numbers against the original. PDF citations include page numbers. Charts and diagrams need a text explanation. |
| DOCX, PPTX | Use unencrypted files. Citations point to paragraphs or slides. OCR can read supported embedded slide images. Notes, hidden slides and unsupported media can be absent. |
| XLSX | Citations identify the sheet and rows. Values include cell addresses. Formula results come from the saved file and may be stale or missing. |
| TXT, Markdown, HTML, CSV | Use UTF-8 or UTF-16 with a byte order mark. CSV citations identify rows. |

PDFs are limited to 50 MB and 300 pages. Other documents are limited to
32 MB each. Large Office files can also exceed internal extraction limits.
For chat exports, keep using **Project context → Text / chat files**.

## Web search

Each project defaults to **On request**. Choose **Edit → Web search → Off**
and **Save project** to lock the search switch for that project. Existing
answers and citations, including web results saved in v0.2.8, remain available.

1. In the meeting, tap **⚡** and enable **Allow web search** for this
   question. The switch resets after a successful send or when you leave
   the meeting.
2. Ask normally. The assistant answers from available context and knowledge.
   If public information would help, it can propose a standalone query.
   Enabling the switch alone never starts a search.
3. Choose **Review search** to edit the single-line query (up to 300 characters).
   Remove private names, identifiers, internal figures and other sensitive
   details. Confirm to search, or choose **Skip search** to keep the original
   answer.
4. After a successful lookup, **Web searched** identifies the researched
   reply. Tap a source domain to open a validated HTTPS citation from the
   search provider. The source count opens meeting and project passages
   separately.

The initial discussion and final answer can use selected meeting and project
context. The separate OpenAI web lookup receives only your confirmed query.
Opening a citation contacts that site. Your OpenAI project and Discussion
model must support web search. A researched answer can incur charges for
the initial discussion, the lookup and a further model request to combine
the findings with your meeting context.

## Claude conversations (introduced in v0.2.5)

Use **Project context** in the project that should receive the chat. Importing
does not require a model key. The assistant can later use selected passages in
OpenAI requests under the same rules as your other project context.

- **Export** — In Claude on the web or desktop, [export your data](https://support.claude.com/en/articles/9450526-export-your-claude-data).
  In The Quib choose **Text / chat files** and select the ZIP or its
  `conversations.json`. For multiple chats, choose one by title, date and
  position. Larger lists have a search field. Repeat for another chat.
  The picker reads the index locally. A pending import keeps its temporary
  copy in private storage until you finish or remove it under **Shared imports**.
  Only the chosen conversation becomes a project source. The original export
  in your Downloads folder is unchanged.
- **Public link** — Share a `https://claude.ai/share/…` link to The Quib or
  paste it in **ChatGPT or Claude share link**. Check the destination project
  and the resulting message count. Public links contact Claude without your
  account credentials. The snapshot endpoint and saved-page markup are
  unofficial and can change. If the link is unavailable, private, team-only or
  incomplete, use the export or paste the relevant text. Avoid making a
  confidential chat public just to import it.
- **Saved conversation** — A single Claude conversation JSON object, some
  saved HTML pages with recognizable message data, and Android-shared files
  work too. Plain text and Markdown remain notes, without invented roles.

Claude user and assistant turns have distinct roles and message numbers.
Assistant replies remain unverified context. The reader uses visible text
blocks and skips reasoning, tool payloads and attachments. It follows an
explicit selected branch if present and rejects ambiguous branches.
Identical normalized Claude messages in one project reuse the same source.
[Claude share links](https://support.claude.com/en/articles/10593882-share-and-unshare-chats)
are snapshots. Later messages, uploaded files and some content may be absent.

The file and link download limit is 32 MB. The ZIP reader looks only for
one `conversations.json` (up to 64 MB uncompressed) and never extracts archive
paths. An export can list up to 10,000 conversations. Each selected chat must
have both user and assistant text, up to 1,000,000 characters and 10,000
passages. The existing limit of 150 context sources per project applies.

## Q27 icon

Since v0.2.5 the horizontal crossbar through the 7 forms the angular tail of the Q.
The app header and desktop logo use the same cream and forest green artwork.
Android has separate foreground and background layers for launcher masks and a monochrome themed-icon
layer, following the [Android adaptive-icon guidance](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive).
The recording notification uses a transparent white mark.

For moving development to another computer, read [HANDOFF.md](HANDOFF.md).
GitHub Actions can sign updates with the existing private publisher key
without transferring signing files to the new computer.

## Share directly from ChatGPT (introduced in v0.2.3)

1. In ChatGPT, open the conversation and choose **Share**.
2. Select **The Quib** in Android’s Share sheet.
3. Tap the destination project, or create a project there.

The app downloads the shared conversation, saves its user/assistant text as project
context and shows the imported message count. An OpenAI API key is not needed for
importing. The existing link field uses the same conversation reader.

Retrieval tries ChatGPT’s anonymous conversation JSON, its other share JSON path,
and the saved-page parser. This fixes shares whose normal page returns an error
while conversation JSON remains available. These are internal ChatGPT interfaces
and can change. A private `/c/…` address is not a share link; use ChatGPT’s Share
command. The selected sharing snapshot determines which messages are available.
Referenced attachment bytes are separate from the conversation text; PDFs, text
files and recordings can also be shared directly into The Quib.

Shared imports appear under **Shared imports** until finished. Downloads continue
when navigating within the app, survive activity/theme changes, and can be retried
from the saved inbox after a process interruption. Re-sharing identical content
keeps one context source. The app stores incoming data on the phone.
Open an imported recording and tap **Analyse** to start processing it.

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
links remain in place during attachment refresh. Up to 150 context files can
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
2. Expand **Project context** to attach documents, import a public ChatGPT or
   Claude share link, or paste conversation text. Check **Files → Manage access**
   before asking a question that uses project material.
3. Tap **Start listening**, optionally enter a title and confirm. Allow
   microphone access while using the app and allow notifications.
   Place the phone where the room's
   speech is audible. Start this from the open app. Recording has a visible
   Android notification and microphone indicator.
4. Follow **All** or switch to **Transcript** or **Assistant**. Type your
   question at the bottom or tap **Discuss** beside a suggestion.
5. Review the supporting passages. Confirm a proposed personal commitment
   only if it is yours. Tap **Stop** to end microphone listening. Saved audio
   finishes processing.

The assistant may stay silent if it has no relevant suggestions. Speaker
labels are available only through optional enhancement after recording.
The assistant does not speak over a meeting, send messages or execute tasks.
This version does not capture phone calls or other apps' audio.

## Models and effort

In **Settings**, choose a model and effort independently for **Live suggestions**
(automatic reviews of live and imported audio) and **Discussion** (questions,
follow-ups and web research). **Transcription** shows the fixed `gpt-transcribe`
model for microphone and import transcription. **ElevenLabs Scribe v3**
has a separate key and runs only on manual confirmation.

Both menus show Astra, Sol, Terra and Luna in that order. Your saved
selection stays in place. The last two columns show the app's base
estimates in USD per million tokens.

| Model | API ID | Instant effort | Uncached input | Output |
| --- | --- | --- | ---: | ---: |
| [GPT-6.3 Astra](https://developers.openai.com/api/docs/models/gpt-6.3-astra) | `gpt-6.3-astra` | `low` | $8 | $40 |
| [GPT-6.2 Sol](https://developers.openai.com/api/docs/models/gpt-6.2-sol) | `gpt-6.2-sol` | `low` | $2 | $10 |
| [GPT-6.1 Terra](https://developers.openai.com/api/docs/models/gpt-6.1-terra) | `gpt-6.1-terra` | `none` | $1 | $5 |
| [GPT-6 Luna](https://developers.openai.com/api/docs/models/gpt-6-luna) | `gpt-6-luna` | `none` | $0.10 | $0.50 |

**Instant** favors speed. **Medium**, **High** and **Max** request `medium`,
`high` and `max` reasoning effort. Higher effort can increase latency and
token use. The existing meeting timeouts and
output limits still apply, so a high-effort request can time out or finish
without an answer. Model and effort availability depend on your OpenAI project.

Upgrading from a single model keeps that model and its low effort for both
roles. If low differs from Instant, the saved choice appears as **Low**.
Each role can keep a custom ID saved in an older version until you replace
it. The dropdowns accept only the listed models for new selections. Leave
the API key field blank to retain a saved key.

Tap **Save settings** to apply the choices to subsequent requests. **Test connection**
then sends one small Responses API request per distinct saved combination, using
only a test prompt. These requests can incur charges. The test checks text
generation only. Transcription, web search and Scribe enhancement require
their own requests.

## Meeting costs

Choose **⋯ → Meeting costs** in a live or saved meeting. The estimate covers
requests made for this meeting on this phone since the 0.2.15 update. It
refreshes while open. Rows appear after use and separate original transcription,
OpenAI retranscription, Scribe, live suggestions, discussion and web research.
Audio rows show minutes submitted. Text rows show input and output tokens.
Pending and unpriced requests are flagged. The estimate includes priced
requests only. Connection tests stay in Settings.

Earlier requests lack a meeting ID. Their amounts remain in Settings.
Older meetings show only new activity, with a partial estimate when applicable.
Library backups omit billing records. Check the providers for final charges.

## API usage in Settings

**Settings → API usage** shows estimated spending on this phone for the current
month and since tracking began. Monthly rows separate **Transcription**,
**Live suggestions**, **Discussion**, **Web research** and **Connection tests**.
**OpenAI retranscription** and **Scribe v3 · ElevenLabs** appear after use. Its estimate uses the
[ElevenLabs base rate](https://elevenlabs.io/pricing/api) of $0.20 per
audio hour, rounded up to whole seconds before credits. A 43-minute,
40-second recording adds about $0.15 on top of the original transcription.
The monthly total includes estimates from both providers.
**Earlier assistant** combines reviews and answers recorded before the app
tracked those roles separately. Counts persist across restarts. Repeat requests
and answers rejected by evidence checks can still incur charges.

The local price table uses [standard pricing](https://developers.openai.com/api/docs/pricing)
for the four text models above, including dated snapshots, cached reads and
cache writes (19 December 2026). **Web research** adds $0.01 per billable
search reported by OpenAI to the model's token cost. One request may involve
several searches. [Transcription](https://developers.openai.com/api/docs/models/gpt-transcribe)
uses $0.0045 per minute of returned audio duration or, when unavailable,
submitted clip duration.

Missing billing counters, unknown prices and unsupported service tiers leave
requests unpriced. A dash means the row has requests but no available price.
Partial totals include only priced requests. Earlier v0.1 usage and other
devices are excluded. Rounding, discounts and price changes can affect your
actual bill.

Use **Account usage** and **Credit balance** to open the official OpenAI pages in
your phone's browser. OpenAI's [organization Costs API](https://developers.openai.com/api/reference/resources/admin/subresources/organization/subresources/usage/methods/costs)
requires a separate Admin API key; the ordinary model key does not grant access to
that account report. This app does not request an Admin key. Cost totals also do
not establish the remaining balance of grants or credits.

Install v0.2 over v0.1 using the same signing key. The database migration adds the
usage ledger without deleting projects, context, recordings, transcripts or notes.
Do not uninstall the previous app to update it.

## Timing, recordings and context

- Microphone audio is saved in roughly 15-second WAV clips. The timer shows
  elapsed recording time. Text arrives in batches after transcription. Network
  and model time add latency.
- Asking a question closes the current clip early. The assistant allows about
  four seconds for that clip to arrive, then can use available speech and
  permitted files. A deferred clip can release the question sooner. The
  question stays anchored to the recording position where you asked it.
  Open **Incomplete transcript at reply** to see which recent spans were
  missing at the time. Recovering those words later preserves the original
  answer. Ask again if the new information matters.
- Reviews normally run after 28 seconds of consecutive transcribed clips with
  speech. A question mark at a clip boundary can trigger a review after 15
  seconds. If the next spoken clip is already ready, the review includes it.
  A pause, six short clips or stopping can also trigger an earlier
  review. Short clips from asking questions count toward the next review.
- A local audio filter skips near-silence and isolated clicks in standard
  microphone and import clips. It measures signal energy. Quiet speech may
  be missed and background noise can still reach transcription. The original
  clips remain on the phone. Blank transcripts skip automatic review.
- An eligible clip can include up to 400 ms of the preceding recorded audio
  to preserve word boundaries. This adds up to about 2.7% to a typical
  15-second upload. The app compares overlapping words and keeps the saved
  audio and its timestamps intact.
- After a temporary connection failure, **Audio saved · Retrying** shows the
  next scheduled time. New clips can proceed while a separate worker retries
  up to three queued gaps. Recovered text returns to its original position.
  Reviews proceed in order and wait for earlier clips to finish or exhaust
  their attempts before reviewing later speech.
- Each clip has two automatic retries. Delays are 15 then 30 seconds while
  listening, or 3 then 10 seconds when scheduling after capture. Stopping
  preserves the remaining retry budget. Eight consecutive connection failures
  pause further attempts. Certificate or account errors also require
  attention. Check the error and tap **Analyse** to resume the backlog.
  Manual enhancement has no automatic retries.
- **Import** copies the recording into private app storage first.
  Tap **Analyse** to begin. Android decodes it into 90-second clips.
  Processing can be paused and resumed. Supported formats depend on Android's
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
app storage. The app encrypts API keys using Android Keystore and keeps saved
keys out of the reading UI and Pi agent. Automatic Android backup and device
transfer are disabled. There is no Quib27 account, hosted database or desktop sync.
Google Drive sync is optional. Existing and new
meetings are included by default once you connect. To exclude a meeting before
the first upload, turn off **Sync to Google Drive** in the meeting’s **⋯** menu
before connecting, or in **New meeting** before starting. This choice persists
across reconnects. The project and included meeting names become folder names.
Each meeting has a **Transcript** Google Doc and a private **Assistant.json**
file. The JSON keeps suggestions, questions and replies linked by stable IDs.
These records may quote sensitive information. Sync excludes audio and
attachments. Disconnecting leaves existing Drive copies in place.

Initial transcription sends the audio clip and a short instruction directly
to OpenAI. A clip may include the short audio overlap described above.
Neither earlier transcript text nor project prose is included. To opt into spelling
hints, write a separate line in the project brief such as `Vocabulary: Ada, Nori`.
`Terms` also works. Separate up to eight one- or two-word terms with commas or
semicolons, up to 96 characters together. Manual
retranscription sends only the confirmed audio to the provider you choose.
Selected transcript, project
context, role, goal, recent discussion and working notes go directly to OpenAI for assistance, using the saved API
key. Model requests set `store: false`. The provider's own API data policies still
apply. PDF and image OCR run locally. Google's ML Kit SDK may send device/app
diagnostics and usage metrics to Google. Images and extracted text stay out of those reports.
See [ML Kit privacy](https://developers.google.com/ml-kit/terms). Shared-link
import contacts ChatGPT or Claude, depending on the link.

If AI/network access fails, microphone capture continues and the backlog remains
available. If Android silences the microphone, the app reports the gap. If the app
process stops mid-save, the app looks for the next unindexed clip of an
interrupted meeting at launch or on **Analyse**. It can finish a valid partial
WAV or link a completed WAV. Invalid data stays on the phone with a warning.
Recovery requires the meeting record and a usable audio file. The microphone
stays off until you explicitly start another recording.

For an S24 audit, also test a real room, screen locking for a long meeting, an
incoming call, the microphone privacy switch and Samsung battery management.
If One UI stops background listening, set battery use for **The Quib** to **Unrestricted**.
Emulator checks cannot establish physical microphone quality or Samsung's behavior.
Uninstalling or clearing app storage deletes the local library. Keep a
[manual backup](#back-up-and-restore-the-library) off the phone before moving devices.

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
lint, then creates `dist/quib27-android-0.2.18-debug.apk`, its SHA-256 file and a build
record. This development APK is intended for an emulator. Use the signed GitHub
APK to update the existing phone app. A local signed build with the original
publisher credentials omits `--debug` and produces `dist/quib27-android-0.2.18.apk`.
The Gradle wrapper is pinned to Gradle 8.13 with its distribution checksum. Build
products, generated agent assets, API keys and signing files are excluded from Git.

Local release signing can use the original files in
`~/.config/quib27/android-signing/`, or `QUIB27_SIGNING_STORE` and
`QUIB27_SIGNING_PASSWORD`. A fresh computer should use the GitHub build for signed
updates, or `--debug` for local development. The builder checks the public
certificate fingerprint in `android/release-certificate.sha256` and refuses to
generate a replacement key. Signing files remain private.

### Check the packaged meeting screens

Install Python Playwright and Chromium. Run the offline UI checks against the
local development APK, then repeat on any signed build before delivery.
Use the actual APK path and your Chromium executable.

```sh
apk=dist/quib27-android-0.2.18-debug.apk
for screen in meeting history settings web files export library recovery; do
  python3 "tests/android_${screen}_ui.py" --apk "$apk" \
    --chromium /usr/bin/chromium --screens "artifacts/android-${screen}" || exit 1
done
```

These checks load the packaged interface in Chromium with sample data and
a simulated Android bridge. They cover cross-project history, delayed Stop,
renaming, cost estimates, chat links, meeting tabs, model and effort
controls, search confirmation, draft preparation, attachments, file
switches, export selection, speaker renaming, backup controls, gap selection,
partial failure, applying or undoing corrections and version switching.
On Android, separately check upgrade retention,
file selection, OCR, microphone capture, playback, live API access and
opening citations. Verify M4A encoding and a two-file save and share on the
target phone. Exercise restore on an empty test installation. For a live
Scribe test use an approved recording and check the resulting provider charge.

## Implementation

Native Java handles microphone capture, foreground services, codecs, SQLite,
Android Keystore, HTTP and document selection/OCR. The APK includes the HTML UI
and separate Pi runtimes for suggestions and discussion. There is no Python,
Node executable, web server or remote UI in the phone app.

Pi uses `propose_meeting_updates` for proactive notes and
`answer_meeting_question` for a direct question. Its native broker enforces
the OpenAI endpoint, selected model, effort and single tool for each request.
It has no browser, shell, filesystem, credentials, email or task-execution tools.
Native code validates source IDs, exact quotes, update states and commitment
rules. The discussion tool may propose a public query for user review.
Only a separate, confirmed native request can perform the lookup. It requires
a completed search and at least one valid HTTPS citation.

See [third-party notices](android/THIRD_PARTY_NOTICES.md). This Android app
uses the repository's proprietary license.

The Android review tool can also propose up to four short, cited changes to a
24-item local working memory in the same request. File grants, transcript changes
and recording cutoffs limit reuse. The review can resolve outstanding questions
silently. The native filter removes close lexical repeats and checks for new speech
before publishing a live suggestion. These checks cannot prove whether a question
adds value. See the [offline replay and review protocol](scripts/assistant_eval/README.md).

## Validation history

For 0.2.15, the local unsigned build passed 243 Android unit tests and
release lint with three warnings. Eight offline UI suites ran at three
screen sizes. Synthetic SQLite tests covered upgrades from schemas 6, 7
and 8, backup formats 1–3, 128 meetings with tied timestamps, recovery of
the final clip in a simulated six-hour recording, chat permissions and
cost attribution. These tests used a simulated Android environment.
The signed update, physical microphone and live provider links still need
verification on a device.

The 0.2.14 development checks include synthetic agent and Android tests, an
unsigned release build, release lint, SQLite upgrades from schemas 6 and 7,
backup formats 1–3, and seven browser UI suites on three layouts. The SQLite
and browser tests simulate the Android APIs. Confirm the signed update, microphone
behavior and assistant quality on a phone before release.

The [v0.2.12 signed build](https://github.com/arbi11/kindle_service/actions/runs/50639046774)
matches the `android-v0.2.12` source commit and the original publisher
certificate. All six [packaged screen checks](#check-the-packaged-meeting-screens)
passed against that APK in Chromium with a simulated Android bridge.

For v0.2.12, host tests exercised backup and restore with SQLite, including
the schema upgrade, rebased audio paths, discussions, shared documents and
enhanced transcripts. Tests also covered refusal to restore over existing
projects and rollback after checksum damage. These checks ran with a simulated
Android environment. They do not establish physical phone behavior, Android
picker compatibility, live provider accuracy or billing.

The first portable signing check ran on a fresh GitHub runner in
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
