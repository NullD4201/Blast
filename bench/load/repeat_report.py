"""Repeat-trial report. Global scheduling, hot region and traveller evidence stay distinct."""
import csv
import json
import math
import re
import argparse

from crossing_report import instant, link_times
from route_report import summarize
from run import DENSE, REPEAT, ROUTES, hopper_results, repeat_samples


def timing(rows, pauses):
    if not rows:
        raise ValueError("Missing global ticks")
    result = {"ticks": len(rows), "missed": sum(r["periods"] - 1 for r in rows)}
    for key in ("late", "work", "intermediate"):
        values = sorted(r[key] for r in rows)
        result[key + "_p95_ms"] = round(values[math.ceil(.95 * len(values)) - 1] / 1e6, 3)
        result[key + "_max_ms"] = round(values[-1] / 1e6, 3)
    delayed = [r for r in rows if r["late"] >= 10_000_000]
    result["late10"] = len(delayed)
    result["gc_overlap"] = sum(any(b > r["end"] - r["work"] - r["late"] and a < r["end"] - r["work"]
                                   for a, b in pauses) for r in delayed)
    return result


def report(folder):
    summary, waits = summarize(folder)
    data = json.loads((folder / "metrics.json").read_text())
    start = instant(re.search(r"MEASURE START (\S+Z)", (folder / "console.txt").read_text(errors="replace"))[1])
    with (folder / "changes.csv").open() as stream:
        changes = sorted(csv.DictReader(stream), key=lambda row: int(row["time_ms"]))
    if not changes:
        raise ValueError("No region changes recorded")
    with (folder / "global.csv").open() as stream:
        ticks = [dict((k, int(v)) for k, v in r.items()) for r in csv.DictReader(stream)]
    with (folder / "pauses.csv").open() as stream:
        pauses = [(int(r["start"]), int(r["end"])) for r in csv.DictReader(stream)]
    summary.update(timing(ticks, pauses))
    log = (folder / f"bench-T-{data['cpu']}.log").read_text(errors="replace")
    route = ROUTES[data["label"].split("-")[1]]
    count = data["bots"]
    for key in ("bots", "joined", "lost", "connection_errors", "log_errors"):
        summary[key] = data[key]
    summary["reconnects"] = len(data["reconnect_ms"])
    if "socket_trace" in data:
        summary["fault_matches"] = len(data["socket_trace"]["matches"])
        summary["mode"] = route.disconnect
        summary["early"] = route.early
        summary["phases"] = route.phases
    summary["container_errors"] = log.count("not a container")
    check = hopper_results(log, count) if route.local_hoppers else {}
    summary["hopper_done"] = check.get("hopper_done", "")
    summary["review"] |= bool(summary["container_errors"] or check.get("hopper_failed"))
    summary["long_work"] = sum(r["work"] > 50_000_000 for r in ticks)
    summary["start_missed"] = sum(r["periods"] - 1 for r in ticks if r["end"] < 20_000_000_000)
    summary["reconnect_max_ms"] = max(data["reconnect_ms"], default="")
    summary["paced"] = sum(int(w["count"]) for w in waits if w["phase"] == "paced" and w["region"] == "all")
    travel = repeat_samples(log, route.stride * 16, 1 + (count * 3 + 99) // 100)
    summary["travel"] = travel["valid"]
    summary["review"] |= not travel["valid"]
    previous = None
    for path in travel["paths"]:
        if path["traveller"] != 0:
            continue
        lap = path["lap"]
        points = [dict(p, seconds=(instant(p["time"]) - start).total_seconds()) for p in path["samples"]]
        # The reverse teleport can reconnect the hubs before the first return sample.
        if previous and previous["left"] != previous["right"]:
            points.insert(0, previous)
        previous = points[-1]
        joined, split = link_times(points, [c for c in changes if int(c["time_ms"]) <= 60000 * (lap + 1)])
        summary[f"join{lap + 1}_ms"] = joined
        summary[f"split{lap + 1}_ms"] = split
    windows = []
    for i in range(12):
        block = [r for r in ticks if i == min(11, r["end"] // 10_000_000_000)]
        row = dict(label=data["label"], second=i * 10, **timing(block, pauses))
        for scope in ("global", "busy"):
            a, b = data[scope][i*2:i*2+2]
            row[scope] = round((a[0] + b[0]) / 2, 3)
        windows.append(row)
    return summary, windows


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--dense", action="store_true")
    root = DENSE if parser.parse_args().dense else REPEAT
    summaries, windows = [], []
    for f in sorted((root / "load").glob("*/metrics.json")):
        row, parts = report(f.parent)
        summaries.append(row)
        windows.extend(parts)
    dest = root / "report"
    dest.mkdir(parents=True, exist_ok=True)
    for name, rows in (("repeat", summaries), ("scheduler", windows)):
        if not rows:
            raise ValueError("No trials")
        with (dest / (name + ".csv")).open("w", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(rows)
