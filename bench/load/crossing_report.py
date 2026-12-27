"""Combine timed JFR edges with the server's sampled crossing. Split edges share one source."""
import csv
from datetime import datetime
import json
import re

from route_report import summarize
from run import CROSSING


def instant(stamp):
    return datetime.fromisoformat(stamp.replace("Z", "+00:00"))


def link_times(points, changes):
    """Trace the initial pair until its first split, not unrelated merges elsewhere."""
    if not points or min(points[0]["left"], points[0]["right"]) < 0:
        return "", ""
    left, right = points[0]["left"], points[0]["right"]
    joined = ""
    for event in changes:
        t = int(event["time_ms"])
        if t < points[0]["seconds"] * 1000:
            continue
        src, dst = int(event["source"]), int(event["target"])
        if event["action"] == "split" and src in (left, right):
            # A split of an ancestor alone does not prove the two hubs separated.
            confirmed = any(p["seconds"] * 1000 >= t and min(p["left"], p["right"]) >= 0
                            and p["left"] != p["right"] for p in points)
            return joined, t if left == right and confirmed else ""
        if event["action"] == "merge":
            distinct = left != right
            left = dst if src == left else left
            right = dst if src == right else right
            if distinct and left == right:
                joined = t
    return joined, ""


def crossing(directory):
    summary, waits = summarize(directory)
    data = json.loads((directory / "metrics.json").read_text())
    travel = data["crossing"]
    raw = (directory / "console.txt").read_text(errors="replace")
    start = instant(re.search(r"MEASURE START (\S+Z)", raw)[1])
    points = []
    for s in travel["samples"]:
        elapsed = round((instant(s["time"]) - start).total_seconds(), 3)
        points.append(dict(label=data["label"], seconds=elapsed, **s))
    with (directory / "changes.csv").open() as stream:
        changes = sorted(csv.DictReader(stream), key=lambda c: int(c["time_ms"]))
    # An empty trace cannot establish whether the hubs merged in this scenario.
    trace_ok = bool(changes) and "blast.RegionChange" in (directory / "waits.jfc").read_text()
    if not trace_ok:
        summary["review"] = True
        print("Missing region trace, exclude from comparison:", data["label"])
    paced = sum(int(r["count"]) for r in waits if r["phase"] == "paced" and r["region"] == "all")
    joined, separated = link_times(points, changes)
    summary.update(distance=travel["distance"], valid=travel["valid"] and trace_ok, paced=paced,
                   pair_merge_ms=joined, pair_split_ms=separated,
                   merges=sum(c["action"] == "merge" for c in changes),
                   splits=len({c["source"] for c in changes if c["action"] == "split"}),
                   joined_samples=sum(p["left"] == p["right"] >= 0 for p in points),
                   separate_at_end=min(points[-1]["left"], points[-1]["right"]) >= 0
                       and points[-1]["left"] != points[-1]["right"] if points else False)
    return summary, points


if __name__ == "__main__":
    summaries, points = [], []
    for file in sorted((CROSSING / "load").glob("*/metrics.json")):
        summary, path = crossing(file.parent)
        summaries.append(summary)
        points.extend(path)
    dest = CROSSING / "report"
    dest.mkdir(parents=True, exist_ok=True)
    for name, rows in (("crossings", summaries), ("positions", points)):
        if not rows:
            raise ValueError("No " + name)
        with (dest / (name + ".csv")).open("w", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(rows)
        print(name, len(rows))
