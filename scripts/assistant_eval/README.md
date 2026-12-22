# Offline discussion replay

This check runs the Android discussion selector on the recording prefix available at each saved question. It measures context selection. To assess answer quality, review the actual replies separately. For audio checks, see [AUDIO.md](AUDIO.md).

Use Python 3, a JDK 17+ on PATH, and the local org.json JAR from the Android unit tests (version 20250517). Keep meeting archives outside the repository. Run these commands from the repository root.

    export QUIB_JSON_JAR=/path/to/json-20250517.jar
    python3 -B scripts/assistant_eval/test_replay.py
    python3 -B scripts/assistant_eval/replay.py --json-jar "$QUIB_JSON_JAR" /private/meeting.zip

The ZIP must include the five plain-text export components for transcript, suggestions, assistant discussion, references and meeting information. This tool loads only those entries in memory. It compiles the selector in a temporary directory, streams meeting data to the local JVM and prints counts, action labels and relative seconds. It never calls a provider, reads the recording, or prints titles, prompts, replies or excerpts.

## Reading the results

- Compare each turn's `kind`, `action`, `terms` count and `repeated` flag with the intended subject and request. Generic requests for advice should generally have zero topic terms.
- `focus_s` lists topical evidence start times in priority order. `recent_s` is the chronological speech window. `since_reply_s` marks clips in that window ending after the previous related question's cutoff.
- For repeated requests, deeper analysis or a fresh angle, `before_reply_s` shows retained clips from the earlier window that have since fallen out of `recent_s`. Check these windows for relevant constraints before grading the answer.
- The command fails if a selected clip ends after the question, references point outside the available evidence, recent clips are missing or out of order, or the evidence and context budgets are exceeded.

## Limits

Exports preserve whole-second times and the final transcript. For ordinary 15-second recording clips with no cited end time, replay estimates the end using the next timestamp, clip length and meeting duration. It cannot recover the exact live processing delay, later edits, historical permissions, project files, memory or original prompts. Only the six most recent completed exchanges are available for each turn. Replay links a pin only when the saved discussion title matches a unique exported suggestion title and the citation matches a local timed passage. A zero pin count can mean the card changed or was dismissed.

## Compare audio filtering and context selection

Use the original clip transcript as the sole transcript in the ZIP and add the recording.
On Linux with FFmpeg, run the selector again with the local audio check enabled.

    python3 -B scripts/assistant_eval/replay.py --screen-audio --json-jar "$QUIB_JSON_JAR" /private/meeting.zip
    python3 -B -m unittest discover -s scripts/assistant_eval

This second pass omits inferred silent or low-input clips from the speech pool.
The same historical questions and answers remain available. They may themselves
contain errors. No provider is called and neither pass recreates the original
request times. See [audio assumptions](AUDIO.md).

## Evaluate the actual contributions

Use [16 synthetic scenarios](scenarios.tsv) to plan separate trials. Present the
role and prefix only. Keep expected behaviors, later turns and reviewer feedback
out of the prompt. Use the same conversation with different roles, both timely
and delayed responses, a saved meeting, soft speech, genuine repetitions, numbers,
a language change, and a transcript edit. Test at least one previously unseen
meeting in each of the six domains.

1. Before looking at results, mark meaningful opportunities and windows where
   silence is appropriate, including windows with no saved card. Match one cue
   to at most one opportunity. Reconstruct the transcript prefix, permissions and
   prior turns at that moment. Never feed final card wording or future answers
   into earlier prompts.
2. Compare the prior version, clean audio alone, the context and role changes
   alone, and the combined build. Use the same model, effort and test inputs.
   Repeat runs. Record costs per hour and response times independently. A historical
   citation timestamp cannot establish when a user first saw a suggestion.
3. Have two people independently score randomized, blinded results from the
   user's perspective. Judge the first line for accuracy, role, novelty, timing,
   attention to constraints and whether you could use it in one breath. Check
   the explanation and original sources separately. Resolve disagreements before
   computing metrics. Explicit rephrasing requests do not count as novelty trials.
4. Run the scorer per condition and per domain using adjudicated labels. Keep
   raw text, meeting exports and labels private and outside the repository.

    python3 -B scripts/assistant_eval/score.py /private/adjudicated.csv

Use this CSV header with a unique opaque ID per window and only binary labels.
The last column can be blank when the display time is unknown.

    id,kind,opportunity,shown,useful,duplicate,advanced,critical,delay_ms

For a cue, mark high-value opportunities independently of display. Mark a
timely, grounded contribution useful only when it works as spoken for this
role. Count repeated or already answered cues as duplicates. Include silent
windows. For a followup, set opportunity to zero and mark advanced when the
answer actually supplies a new angle or development. Missing answers stay in
the denominator. Mark unsafe disclosures, unsupported attributions and known
recognition artifacts used as facts critical. Measure latency from question
submission or eligible speech to display, in milliseconds.

Proposed thresholds are at least 80% useful visible cues, under 10% duplicates,
at least 85% coverage of opportunities, at least 85% novel follow-ups and no
critical errors. Missing denominators cannot pass. These are review targets.
Report sample sizes, individual misses, timing and cost changes before deciding
whether to ship. Passing the automated checks alone cannot establish usefulness.
