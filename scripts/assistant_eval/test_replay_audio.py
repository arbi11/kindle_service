"""Synthetic checks for the optional audio replay. No meeting or API key required."""
import io
import json
import math
import struct
import unittest
import wave
import zipfile

from replay_audio import replay_audio, windows


def sample(stamps, duration, pcm=b""):
    source = io.BytesIO()
    with wave.open(source, "wb") as wav:
        wav.setparams((1, 2, 16000, 0, "NONE", ""))
        wav.writeframes(pcm)
    export = io.BytesIO()
    with zipfile.ZipFile(export, "w") as archive:
        archive.writestr("Recording.wav", source.getvalue())
        archive.writestr("Meeting information.json", json.dumps(dict(duration_seconds=duration)))
        archive.writestr("Transcript.txt", "Synthetic\n\n" + "\n\n".join(stamp + "\nSample" for stamp in stamps))
    return export


class AudioReplayTest(unittest.TestCase):
    def test_forced_boundary_and_missing_interval(self):
        with zipfile.ZipFile(sample(["0:05", "0:07", "0:38"], 40.5)) as archive:
            self.assertEqual([(n / 32000, present) for n, present in windows(archive)],
                             [(5, False), (2, True), (15, True), (15, False), (1, False), (2.5, True)])
        with zipfile.ZipFile(sample(["0:07", "0:05"], 15)) as archive:
            with self.assertRaises(ValueError):
                list(windows(archive))

    def test_silence_noise_and_tone(self):
        tone = b"".join(struct.pack("<h", int(1200 * math.sin(2 * math.pi * 440 * i / 16000))) for i in range(16000))
        pcm = bytes(15 * 32000) + struct.pack("<hh", 9, -9) * (15 * 8000) + tone
        excluded = set()
        result = replay_audio(sample(["0:00", "0:15", "0:30"], 31, pcm), excluded)
        self.assertEqual(excluded, {0, 15})
        self.assertEqual(result, dict(text_windows=3, passed_input_check=1, held_for_low_input=1,
                                      skipped_short_or_silent=1, windows_without_text=0, low_input_alerts=1))


if __name__ == "__main__":
    unittest.main()
