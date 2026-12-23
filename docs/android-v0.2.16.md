# The Quib 0.2.16

Android meeting assistant · Version code 18 · `com.arbi11.quib27`

Finish any active recording, make a private [library backup](../ANDROID.md#back-up-and-restore-the-library)
and install the publisher-signed APK over the existing app. Choose **Update** and keep app storage.
Existing meetings retain their access switches. No desktop or reader update is required.

## Files and search

1. New recordings, imports and drafts start with meeting and project context enabled.
   The two switches cover files and imported chats. Web access remains separate for every question.
2. Existing meetings keep their saved choices. Expand **Project context → Review meeting access**.
   Select the meetings to change, then enable both groups. Nothing starts selected.
3. **Files** counts distinct library items. The Meeting, Project and Chats sections show
   scope and import status. A meeting attachment follows the meeting switch even when listed in the project.
4. A correction like “look in the slides” carries forward the underlying question.
   Search considers the requested source, title, author and locator. If a broad shortlist misses
   the requested material, the app tries a narrower local search before asking the model.
5. Open a source to inspect text, coverage, warnings, import date and available message locators.
   Page through the passages, save Markdown or a retained original, refresh a public link or reprocess
   a file. Changed text gets a new version. Existing citations keep their targets.
6. Answer prompts separate permission, import coverage and the retrieved excerpts. Open the cited
   passage to verify the source. **Follow up → Search again** reloads the question for editing and resending.

The app normalizes Word, PowerPoint, Excel, HTML, PDF, image, text, CSV, Markdown and conversation
inputs into searchable text passages with structure and source locations. It searches those passages
locally with SQLite FTS4 and can export them as Markdown. A pending source remains searchable during
indexing. A selected set of excerpts can go to your configured assistant provider. Importing a shared
chat stores a snapshot. It cannot retrieve private turns or automatically fetch referenced documents.

## Timeline and conversations

7. **All** keeps the original wording and time of every suggestion until **Dismiss**.
8. Private questions and replies appear in **Assistant**. **Transcript** focuses on speech and gaps.
   There are no unread badges.
9. **Discuss** reopens that idea's conversation and sources. **New question** leaves the thread.
10. Explicit new subjects can override the selected idea. Corrections about where to look keep the subject.
11. **Updated** and **Resolved** open later advice and its sources while the original stays on the timeline.
12. Scroll up to load older speech, ideas and replies. Late text and new events preserve your place.
    Tap **Jump to live** to resume following the conversation.

## Recording and recovery

13. Scheduled retries include the next attempt time and distinguish saved audio from capture errors.
14. A bounded retry queue allows later clips to transcribe. Recovery fills the original interval.
15. Answers record the available speech and missing intervals. Automatic review works in recording
    order and suppresses stale interventions after backfill.
16. A blank recognition result with audio activity gets a distinct review label. Listen, retry with
    preceding audio or select an optional second recognizer. Check the result before accepting it.
17. Eligible clips carry up to 400 ms of preceding audio. Boundary checks remove repeated words.
    The overlap can add about 2.7% to a 15-second transcription request. No recording is extended.
18. Completion and transcript review distinguish signal problems, likely silence, uncertain words
    and retry outcomes. Select diagnostics in Export to include retry history and answer coverage.

## Advice and review

19. Set **⋯ → My role and goal**. Presenters get cues for contributions, evaluators can ask for
    evidence and uncertain roles call for neutral language. A mixed recording cannot identify the user.
20. Review compares the question with the kind of answer supplied. Local English-language hints
    flag possible mismatches for the model to check against subsequent speech.
21. Earlier constraints, objections and decisions retain source references. The assistant sees a
    limited selection of active notes, together with recent speech and relevant supporting evidence.
22. Prioritize clarifications and consequential risks, suppress repeats and allow a silent review.
23. Follow-ups aim for one practical consequence or a fresh angle. Use **Read more** on a long
    response with separate paragraphs, or **Go deeper** for another question.
24. **⋯ → Decisions & next steps** groups draft proposals, commitments, open issues and constraints.
    Read the passage and review the wording and status. A proposed date can remain tentative.
    Notes and edits stay on this device and are excluded from v3 library backups. Review corrected
    notes again after changing the transcript. Older meetings may have incomplete working notes.

## Verification

- Android unit tests cover access, thread identity, source corrections, evidence validation, extraction,
  recognition boundaries, queue selection, estimates, backup compatibility and reviewed note status.
- The host SQLite tests exercise migration to a populated index, pending sources, scoped search,
  locator ranges, query planning and cleanup. The index is disposable. Source IDs stay stable.
- The offline WebView replay includes 28 ideas and nine exchanges, with seven attached to ideas.
  Additional cases cover more than 40 questions, retry completion, dismissal, reopening and late speech.
- The offline agent checks verify the requests, permitted tools, citation IDs and web permission.
  A simulated provider cannot measure the quality of live model output.
- Check a physical upgrade, background recording, an interrupted connection, low-volume speech
  and OCR on the target handset. For a repeatable check, import a deck, a table and a conversation
  under the same project. Ask a question, correct the source, verify the cited passage and switch
  the group off. Confirm a second project cannot supply the first project's passages.
