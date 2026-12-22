"""Local, content-free diagnostics for Android plain-text meeting exports."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile


HERE = Path(__file__).resolve().parent
ANDROID = HERE.parents[1] / "android/app/src/main/java/com/arbi11/quib27"
STAMP = r"\d+:[0-5]\d"


def seconds(value):
    minutes, remainder = value.split(":")
    return int(minutes) * 60 + int(remainder)


def read_text(archive, name):
    # Do not extract, scan attachments, or load the recording.
    if archive.getinfo(name).file_size > 16 * 1024 * 1024:
        raise ValueError()
    return archive.read(name).decode("utf-8").replace("\r\n", "\n").strip()


def blocks(archive, name, labels):
    body = read_text(archive, name + ".txt")
    for block in re.split(r"\n\n(?=" + labels + r")", body)[1:]:
        label, content = block.split("\n", 1)
        yield label, content.strip()


def extract(archive, excluded=()):
    meta = json.loads(read_text(archive, "Meeting information.json"))
    clips = []
    for stamp, text in blocks(archive, "Transcript", STAMP + r"\n"):
        start = seconds(stamp)
        if clips:
            if start <= clips[-1]["start"]:
                raise ValueError()
            clips[-1]["end"] = min(clips[-1]["end"], start)
        clips.append(dict(id=f"c{len(clips)}", ordinal=len(clips), text=text, start=start,
                          end=min(start + 15, meta["duration_seconds"]), role="meeting", meeting_id="m"))
    by_time = {row["start"]: row for row in clips if row["text"] != "[Not transcribed]" and row["start"] not in excluded}
    labels = {}
    for label, text in blocks(archive, "Suggestions & insights", r"Suggestion \d+ · "):
        labels.setdefault(text.splitlines()[0], []).append(label.split(" · ")[0])

    references = {}
    source = re.escape(" ".join(meta["title"].split()))
    locator = rf"((?:Question|Suggestion) \d+) · {source} · Recording ({STAMP})–({STAMP})"
    for label, quote in blocks(archive, "References & citations", r"(?:Question|Suggestion) \d+ · "):
        match = re.fullmatch(locator, label)
        if not match:
            continue
        key, start, end = match.groups()
        clip = by_time.get(seconds(start))
        if clip and " ".join(quote.split()) in " ".join(clip["text"].split()):
            clip["end"] = seconds(end)
            references.setdefault(key, []).append(clip)

    turns = []
    for label, body in blocks(archive, "Assistant discussion", r"Question \d+ · " + STAMP):
        key, stamp, *topic = label.split(" · ", 2)
        question, answer = body.split("\n\nAnswer\n", 1)
        elapsed = seconds(stamp)
        if answer == "[No saved answer]":
            continue
        row = dict(question=question, answer=answer[:3000], elapsed=elapsed)
        row["citations"] = json.dumps([dict(id=c["id"], quote="reference")
                                       for c in references.get(key, []) if c["end"] <= elapsed])
        if topic:
            candidates = labels.get(topic[0], [])
            pins = references.get(candidates[0], []) if len(candidates) == 1 else []
            row["discussion"] = json.dumps(dict(title=topic[0], text="", untrusted=True,
                                                citation_ids=[c["id"] for c in pins if c["end"] <= elapsed]))
        turns.append(row)
    if not turns or not by_time:
        raise ValueError()
    return dict(clips=list(by_time.values()), turns=turns, suggestions=sum(map(len, labels.values())))


def replay(path, jar, screen_audio=False):
    excluded = set()
    if screen_audio:
        from replay_audio import replay_audio
        replay_audio(path, excluded)
    with zipfile.ZipFile(path) as archive:
        if screen_audio and any(n.startswith(("Original transcript", "Primary transcript")) for n in archive.namelist()):
            raise ValueError("Requires one original transcript.")
        data = extract(archive, excluded)
    sources = [ANDROID / f"{name}.java" for name in ("J", "MeetingNotes", "DiscussionMemory", "AttachmentRanking")]
    with tempfile.TemporaryDirectory() as classes:
        subprocess.run(["javac", "-proc:none", "-cp", str(jar), "-d", classes, *sources, HERE / "DiscussionReplay.java"],
                       check=True, capture_output=True)
        # The meeting travels only through a pipe. Never echo child diagnostics,
        # since parsing/validation errors can include user content.
        result = subprocess.run(["java", "-cp", classes + os.pathsep + str(jar),
                                 "com.arbi11.quib27.DiscussionReplay"],
                                input=json.dumps(data).encode(), check=True, capture_output=True)
    report = json.loads(result.stdout)
    if screen_audio:
        report["filtered_windows"] = len(excluded)
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--json-jar", type=Path, required=True, help="Local org.json JAR used by Android unit tests")
    parser.add_argument("--screen-audio", action="store_true", help="Omit low / silent windows before selecting passages")
    args = parser.parse_args()
    try:
        print(json.dumps(replay(args.archive, args.json_jar, args.screen_audio), indent=2))
    except subprocess.CalledProcessError as error:
        parser.exit(1, "Java compilation failed.\n" if error.cmd[0] == "javac" else "Replay or invariant check failed.\n")
    except (StopIteration, OSError, ValueError, KeyError, TypeError, RuntimeError, zipfile.BadZipFile):
        parser.exit(1, "Check the plain-text export contents, JDK and JSON library.\n")
