"""Run The Quib's input checks locally on a single private plain-text ZIP export."""
import argparse
import base64
import json
import os
import shutil
import struct
import subprocess
import tempfile
import zipfile
from contextlib import closing
from pathlib import Path

from replay import ANDROID, HERE, STAMP, blocks, read_text, seconds


def windows(archive):
    duration = json.loads(read_text(archive, "Meeting information.json"))["duration_seconds"]
    if not 0 < duration <= 21601:
        raise ValueError()
    name = next(n for n in ("Original transcript", "Primary transcript · Original", "Transcript")
                if n + ".txt" in archive.namelist())
    length = round(duration * 16000)
    starts = {}
    last = -1
    for label, body in blocks(archive, name, STAMP + r"\n"):
        frame = seconds(label) * 16000
        if frame >= length or frame <= last:
            raise ValueError()
        starts[frame] = bool(body and body != "[Not transcribed]")
        last = frame
    if not starts:
        raise ValueError()
    # Exports omit empty clips. Split unlabelled intervals at most every
    # 15 seconds. End earlier when a question flushed the next clip early.
    here = 0
    for boundary in [*starts, length]:
        while here < boundary:
            stop = min(here + 15 * 16000, boundary)
            yield 2 * (stop - here), starts.get(here, False)
            here = stop


def measure(fd, fmt, chunks, classes):
    decode = ["ffmpeg", "-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "file",
              "-f", fmt, "-i", f"/proc/self/fd/{fd}", "-map", "0:a:0", "-ac", "1", "-ar", "16000",
              "-f", "s16le", "pipe:1"]
    probe = ["java", "-cp", classes, "com.arbi11.quib27.AudioReplay"]
    with subprocess.Popen(decode, pass_fds=[fd], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as audio, \
         closing(audio.stdout), \
         subprocess.Popen(probe, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as app:
        with app.stdin:
            for size, present in chunks:
                data = audio.stdout.read(size)
                if len(data) != size:
                    raise ValueError()
                app.stdin.write(struct.pack(">i?", size, present))
                app.stdin.write(data)
            app.stdin.write(struct.pack(">i", 0))
        # AAC encoders can add padding at the end of a recording.
        if len(audio.stdout.read(32001)) > 32000 or audio.wait() or app.wait():
            raise ValueError()
        return json.loads(app.stdout.read())


def replay_audio(path, excluded_starts=None):
    if not hasattr(os, "memfd_create"):
        raise OSError()
    with zipfile.ZipFile(path) as archive, tempfile.TemporaryDirectory() as classes:
        chunks = list(windows(archive))
        fmt = "mov" if "Recording.m4a" in archive.namelist() else "wav"
        source = archive.getinfo("Recording.m4a" if fmt == "mov" else "Recording.wav")
        if source.file_size > 1024 ** 3:
            raise ValueError()
        subprocess.run(["javac", "-proc:none", "-d", classes, ANDROID / "PcmActivity.java",
                        HERE / "AudioReplay.java"], check=True, capture_output=True)
        # Android M4A can require seeking. An anonymous RAM file keeps the
        # recording out of the checkout and temporary directories.
        with os.fdopen(os.memfd_create("audio"), "w+b") as audio, archive.open(source) as stream:
            shutil.copyfileobj(stream, audio)
            audio.seek(0)
            report = measure(audio.fileno(), fmt, chunks, classes)
            excluded = int.from_bytes(base64.b64decode(report.pop("excluded")), "little")
            if excluded_starts is not None:
                position = 0
                for i, (size, _) in enumerate(chunks):
                    if excluded & (1 << i):
                        excluded_starts.add(position // 32000)
                    position += size
            return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    args = parser.parse_args()
    try:
        print(json.dumps(replay_audio(args.archive), indent=2))
    except (StopIteration, OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.CalledProcessError,
            zipfile.BadZipFile):
        parser.exit(1, "Check Linux, JDK, FFmpeg and the single-meeting audio and text export.\n")
