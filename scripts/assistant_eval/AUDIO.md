# Offline audio replay

Use this optional check to compare input detection across builds. It runs the Android PCM meter and 30-second low-input warning on the same audio. It calls no transcription service or model.

## Run locally

Use Linux with `/proc`, Python 3.10+, JDK 17 and FFmpeg on your path. Export one meeting with its recording, Original transcript in plain text, and meeting information. Keep the ZIP outside the checkout. Use an export you trust and are authorized to process.

    python3 -B scripts/assistant_eval/test_replay_audio.py
    python3 -B scripts/assistant_eval/replay_audio.py "/private/path/to/export.zip"

The script reads the audio into an anonymous memory file for seekable decoding and streams mono 16 kHz PCM to Java. Budget RAM for the full compressed recording or WAV, up to 1 GiB. Only aggregate counts are printed. The script writes compiled classes to a temporary directory, keeps the meeting out of the checkout and sends no data over the network.

## Read the counts

- `text_windows` counts original timestamped entries with text. It equals the sum of the next three counts.
- `passed_input_check` counts windows whose signal could support the text. The words may still be wrong.
- `held_for_low_input` counts windows where a candidate would require review before use as evidence.
- `skipped_short_or_silent` counts windows under 100 ms or below the existing near-silence gate.
- `windows_without_text` counts inferred intervals omitted from the transcript or labelled untranscribed.
- `low_input_alerts` counts simulated transitions into a sustained low-input warning across all windows.

## Limits

Plain-text timestamps are rounded to whole seconds. The replay uses up to 15 seconds per entry, stopping at the next timestamp or the recording end. Empty intervals are split into windows of up to 15 seconds. Recordings with many interrupted clips, sub-second boundaries, merged passages or AAC compression can differ from the original PCM. Use the original transcript with one timestamp per clip. Whole-recording passes and speaker turns have different boundaries.

Compare counts on identical exports. Listen privately to held clips and sample passing clips, especially quiet voices and short replies. Track true speech incorrectly held and noise incorrectly passed on separate recordings. This replay cannot assess recognition accuracy, prompt echoes, speaker identity, live device routing or the quality of the assistant's advice.
