"""Aggregate adjudicated, blinded labels without ingesting meeting content."""
import argparse
import csv
import json
import math

FIELDS = "id kind opportunity shown useful duplicate advanced critical delay_ms".split()


def score(rows):
    seen, delays = set(), []
    visible = useful = duplicates = opportunities = covered = followups = novel = failures = 0
    for row in rows:
        if not row["id"] or row["id"] in seen or row["kind"] not in ("cue", "followup"):
            raise ValueError("Each window needs a unique ID and a valid kind.")
        seen.add(row["id"])
        flags = [row[key] for key in FIELDS[2:-1]]
        if any(x not in ("0", "1") for x in flags):
            raise ValueError("Labels must be 0 or 1.")
        opportunity, shown, helpful, duplicate, advanced, critical = map(int, flags)
        if (not shown and (helpful or duplicate or advanced)) or (helpful and (critical or duplicate)):
            raise ValueError("Inconsistent visible or quality labels.")
        if row["kind"] == "cue":
            if advanced:
                raise ValueError("Advanced applies only to follow-ups.")
            visible += shown
            useful += helpful
            duplicates += duplicate
            opportunities += opportunity
            covered += opportunity * helpful
        else:
            if opportunity or advanced and (duplicate or critical):
                raise ValueError("Inconsistent follow-up labels.")
            followups += 1
            novel += advanced
        failures += critical
        if row["delay_ms"]:
            ms = int(row["delay_ms"])
            if ms < 0 or not shown:
                raise ValueError("Only displayed items have latency.")
            delays.append(ms)

    def ratio(n, d):
        return n / d if d else None

    delays.sort()
    return dict(windows=len(seen), visible_cues=visible, useful_rate=ratio(useful, visible),
                duplicate_rate=ratio(duplicates, visible), opportunities=opportunities,
                coverage=ratio(covered, opportunities), followups=followups,
                novelty=ratio(novel, followups), critical_errors=failures, timed=len(delays),
                p95_ms=delays[math.ceil(.95 * len(delays)) - 1] if delays else None,
                meets_targets=bool(visible and opportunities and followups and not failures
                                   and useful / visible >= .80 and duplicates / visible < .10
                                   and covered / opportunities >= .85 and novel / followups >= .85))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("labels", type=argparse.FileType("r", encoding="utf-8"))
    args = parser.parse_args()
    reader = csv.DictReader(args.labels)
    if reader.fieldnames != FIELDS:
        parser.error("Expected " + ",".join(FIELDS))
    try:
        print(json.dumps(score(reader), indent=2))
    except (ValueError, TypeError):
        parser.error("Incomplete or inconsistent labels.")
