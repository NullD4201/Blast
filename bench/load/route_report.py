"""Export a row per measured trial and per request region, without player data."""
import csv
import json
from pathlib import Path
from run import ROUTE


def summarize(directory):
    metrics = json.loads((directory / "metrics.json").read_text())
    if any(len(metrics[k]) != 2 * metrics.get("windows", 6) for k in ("busy", "global")):
        raise ValueError("Missing tick samples")
    result = {key: metrics[key] for key in ("label", "tps", "view_fill", "foot_fill", "max_gc_ms",
                                            "full_gc", "entries", "playing", "slow", "review")}
    for scope in ("global", "busy"):
        samples = metrics[scope]
        windows = [(a[0] + b[0]) / 2 for a, b in zip(samples[::2], samples[1::2])]
        result[scope + "_min10"] = round(min(windows), 3)
        result[scope + "_pass10"] = sum(t >= 19.5 for t in windows)
        result[scope + "_peak_p95"] = max(s[1] for s in samples)
    with (directory / "waits.csv").open() as stream:
        rows = list(csv.DictReader(stream))
    totals = {r["phase"]: r for r in rows if r["region"] == "all"}
    if "load" not in totals:
        raise ValueError("Missing load events")
    for phase in ("load", "stored", "generate"):
        parts = [r for r in rows if r["phase"] == phase and r["region"] != "all"]
        count = int(totals.get(phase, {}).get("count", 0))
        if sum(int(r["count"]) for r in parts) != count:
            raise ValueError("Inconsistent region totals")
        result[phase + "_count"] = count
        result[phase + "_p95"] = totals.get(phase, {}).get("p95_ms", "")
        result[phase + "_worst100"] = max((float(r["p95_ms"]) for r in parts
            if int(r["count"]) >= 100 and r["region"] != "-1"), default="")
    return result, [{"label": metrics["label"], **row} for row in rows]


if __name__ == "__main__":
    summary, regions = [], []
    for path in sorted((ROUTE / "load").glob("*/metrics.json")):
        data, records = summarize(path.parent)
        summary.append(data)
        regions.extend(records)
    dest = ROUTE / "report"
    dest.mkdir(parents=True, exist_ok=True)
    for name, rows in (("routes", summary), ("regions", regions)):
        if not rows:
            raise ValueError("No trials")
        with (dest / (name + ".csv")).open("w", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(rows)
        print(name, len(rows))
