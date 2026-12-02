# Meetings recording preview

Open **Meetings** in the left navigation. This first version tests a meeting
assistant with a saved recording; microphone and call capture are not implemented.

1. Create a project. In its brief, identify yourself, your role, objectives and
   what you need to understand during the discussion.
2. Attach PDFs of slides or documents. Text is saved with page references. Up to
   300 pages / 25 MB per PDF are supported. Image-only PDFs need OCR beforehand;
   charts, diagrams and slide images are not interpreted by this preview.
3. Paste a public ChatGPT share link and select **Import conversation**. The title
   is optional; the page title is used automatically. The importer reads the
   selected conversation branch and preserves user and assistant roles, including
   visible progress messages. Hidden/internal messages and tool calls are excluded.
   Shared pages and saved conversation files support up to 32 MB of page data and
   one million characters of conversation text. Attached images and files are not
   downloaded with the conversation; attach relevant PDFs separately.
   A preview, sign-in page or unavailable conversation is
   an error, not a successful import. If the shared page is unavailable, use
   **Import conversation file** with a saved HTML page or a single-conversation
   JSON export. A whole-account archive is rejected rather than mixing projects.
   Use **Paste conversation** when needed.
   Pasted text is labelled as pasted context, without guessed speaker roles.
4. Attach the saved recording (audio or video, up to 300 MB / six hours). This
   stores a local copy; attaching it makes no AI request. FFmpeg and ffprobe must
   be installed separately. Supported extensions: MP3, M4A, MP4, WAV, WebM, Ogg,
   FLAC and AAC.
5. Set up OpenAI in Preferences. Select **Start test** to process through the
   chosen minute, initially five. Tests support 1–120 minutes per run. The app
   transcribes 90-second segments with `gpt-transcribe` and uses your configured
   OpenAI model for assistance. The replay processes chronologically without
   waiting in real time. It never gives a later transcript segment to an earlier
   review. Adjacent audio segments overlap by two seconds; name spellings in the
   brief and the previous transcript ending help transcription continuity.
   There is no speaker diarization in this version. Identify yourself in the
   brief; unlabelled first-person speech is not automatically assigned to you.

The assistant can propose important explanations, connections to your project,
clarification questions, possible discrepancies, commitments and missing task
details. It can update an existing question when later discussion answers it.
Every suggestion must cite an exact passage from the discussion. Connections
and discrepancies also need a project-context citation.

Transcript text remains behind an expander. Recording citations identify their
recording segment, rather than an exact word timestamp. Source buttons show the
original saved passage and its page/message/recording locator. Recording passages
include audio playback so you can check the automatic transcript.

## State and control

A request is shown separately from an apparent agreement. Both are AI suggestions;
**Confirm my commitment** records your explicit confirmation. Confirmed and
dismissed cards cannot be overwritten by the agent. Suggestions do not execute
tasks, email anyone or write to external task managers. Changes retain a local
history. Up to 400 cards can be retained per recording. The model sees a bounded
working set of at most 40 cards, prioritizing open and relevant subjects.

**Stop test** takes effect after the current in-flight request. Completed reviews
and transcribed segments are retained. Continuing resumes the saved checkpoint;
a failed review reuses its saved transcription. If an unreviewed retained segment
ends beyond a shorter new test limit, the app asks for a limit that includes it.

PDFs and shared/pasted conversations are immutable local snapshots. Attach or
import a newer copy to add context; no account-wide or automatic conversation
sync is implied. Up to 20 context sources are supported per project.

Context selection is lexical: matching passages and source openings are supplied
with the current and recent recording segments. It is not semantic retrieval
over the whole reading library. Projects remain separate from each other and
from the Library and delivery pipeline. A meeting project does not automatically
gain access to your existing articles or knowledge pilot.

## Data and tools

The existing local database holds projects, evidence, recordings, cards and review
receipts. Uploaded files live in owner-only `meeting-files/` under the app profile.
The app requires no ChatGPT password or stored ChatGPT login. Share-link retrieval
contacts ChatGPT; starting a replay sends audio and selected context to OpenAI and
incurs the provider's charges. The preview uses OpenAI for both transcription and
assistance, with no automatic provider fallback.

Each Pi review receives only host-selected project evidence, elapsed discussion
and existing cards. It has exactly one tool:

- `propose_meeting_updates` returns at most six proposed card changes.

There are no browser, shell, filesystem, login, general HTTP or delivery tools.
The Python host validates the tool receipt, allowed card IDs, state transitions
and verbatim evidence quotes before atomically saving cards and the replay
checkpoint. Model prose cannot approve a change. Prior assistant messages are
labelled source material, not verified facts.

A failed model review or a proposal rejected by host validation gets one retry
with the failure reason. Rejected receipts are retained; they do not advance the
replay or write cards. A second failure retains the transcript for a later resume.
Stopping prevents the retry. The model is required to call the proposal tool,
including an empty proposal when there is nothing useful to add.

API keys use the existing credential mechanism and pass to Pi over stdin. They
are absent from tool arguments and persisted review receipts. Input text can
still contain sensitive information supplied by the user, so select project
context with the intended model processing in mind.
