"""Stage 15-7. Export only aggregated measurements, never socket or player identifiers."""
import csv
import json
import math
import re
from datetime import datetime
from statistics import median
from run import SOAK


def instant(value):
    return datetime.fromisoformat(value.replace("Z", "+00:00"))


def gc_rows(log, start, end):
    events = []
    for stamp, before, after, ms in re.findall(
            r"^\[([^]]+)\].*?Pause .*? (\d+)M->(\d+)M\(\d+M\) ([\d.]+)ms", log, re.M):
        t = instant(stamp)
        if start <= t < end:
            events.append(((t-start).total_seconds(), int(before), int(after), float(ms)))
    return events


def ground(console):
    rows = [list(map(int, m)) for m in re.findall(r"GROUND (\d+) (\d+) (\d+) (\d+) (\d+) (\d+) (\d+) (\d+)", console)]
    if sorted(r[0] for r in rows) != list(range(100)):
        raise ValueError("Missing or duplicate bot ground samples")
    return dict(observations=sum(r[1] for r in rows), missing=sum(r[2] for r in rows),
                gaps=sum(r[3] for r in rows), longest=max(r[4] for r in rows),
                end_missing=sum(r[5] > 0 for r in rows), end_partial=sum(r[7] > 0 for r in rows),
                moving_end_partial=sum(r[7] > 0 for r in rows if r[0] < 30),
                stationary_end_partial=sum(r[7] > 0 for r in rows if 30 <= r[0] < 90))


def recovery(console):
    rows = [tuple(map(int, m)) for m in re.findall(r"SETTLE (\d+) (\d+) (\d+) (\d+)", console)]
    if not rows:
        return dict(settle_s="", partial60="", offline60="")
    if [r[0] for r in rows] != list(range(1,61)):
        raise ValueError("Incomplete recovery")
    last = max((r[0] for r in rows if any(r[1:])), default=0)
    return dict(settle_s=last+1 if last < 60 else ">60", partial60=rows[-1][1], offline60=rows[-1][3])


def farms(log, label):
    for distance in (1, 4):
        rows = sorted(tuple(map(int, r)) for r in re.findall(
            rf"FARM {distance} (\d+) (-?\d+) (\d+) (\d+) (\d+) (\d+)", log))
        measured = [r for r in rows if 60 < r[0] <= 180]
        if not measured:
            raise ValueError(f"No farm samples at {distance}")
        yield dict(label=label, distance=distance, samples=len(measured),
                   complete=[r[0] for r in measured] == list(range(61,181)),
                   sheep_start=measured[0][1], sheep_end=measured[-1][1],
                   sheep_invalid=sum(r[1] < 0 for r in measured),
                   plants_min=min(r[2] for r in measured), growth_start=measured[0][3],
                   growth_end=measured[-1][3], hopper_start=measured[0][4], hopper_end=measured[-1][4],
                   lamp_ok=sum(r[5] == (r[0]-1) % 2 for r in measured))


def trial(folder, *, include_costs=False):
    data = json.loads((folder / "metrics.json").read_text())
    console = (folder / "console.txt").read_text(errors="replace")
    log = (folder / f"bench-T-{data['cpu']}.log").read_text(errors="replace")
    warm, start, end = [instant(re.search(key + r" (\S+Z)", console)[1])
                        for key in ("WARMUP START", "MEASURE START", "MEASURE END")]
    if (start-warm).total_seconds() < 300 or (end-start).total_seconds() < 600:
        raise ValueError("Short trial")
    row = {k:data[k] for k in "label tps view_fill foot_fill seconds cpu_pct peak_mem_gb joined playing lost entries full_gc log_errors hopper_done review slow".split()}
    row.update(ground(console))
    row.update(recovery(console))
    row["travel"] = data["crossing"]["valid"]
    row["warm_s"] = round((start-warm).total_seconds(), 1)
    row["reconnect_max_ms"] = max(data["reconnect_ms"][15:])
    for scope in ("global", "busy"):
        samples = data[scope]
        if len(samples) != 120:
            raise ValueError("Short tick series")
        bins = [(x[0]+y[0])/2 for x,y in zip(samples[::2],samples[1::2])]
        row[scope+"_pass"] = sum(v >= 19.5 for v in bins)
        row[scope+"_min"] = round(min(bins),3)
        row[scope+"_p95_max"] = max(x[1] for x in samples)
        row[scope+"_first"] = round(sum(bins[:30])/30,3)
        row[scope+"_last"] = round(sum(bins[30:])/30,3)
    events = gc_rows((folder / "gc.log").read_text(), start, end)
    pauses = sorted(r[3] for r in events)
    row.update(gc_count=len(pauses), pause95=pauses[math.ceil(.95*len(pauses))-1],
               pause_max=max(pauses), before_max=max(r[1] for r in events),
               after_first=median(r[2] for r in events if r[0]<120),
               after_last=median(r[2] for r in events if r[0]>=(end-start).total_seconds()-120))
    if include_costs:
        row.update(pause_total_ms=round(sum(pauses), 3), reconnects=len(data["reconnect_ms"]),
                   hopper_failed=data["hopper_failed"], rx_mib=round(data["rx_bytes"] / 2**20, 1))
        pairs = [(s["left"], s["right"]) for path in data["crossing"]["paths"]
                 if path["traveller"] == 0 and path["lap"] >= 5 for s in path["samples"]
                 if min(s["left"], s["right"]) >= 0]
        row.update(endpoint_samples=len(pairs), same_region=sum(a == b for a, b in pairs))
    return row, [] if "plaza" in data else list(farms(log, data["label"]))


if __name__ == "__main__":
    dest = SOAK / "report"
    dest.mkdir(parents=True, exist_ok=True)
    trials, fixtures = [], []
    for f in sorted((SOAK / "load").glob("*/metrics.json")):
        row, farm = trial(f.parent)
        trials.append(row)
        fixtures.extend(farm)
    for key, rows in (("soak", trials), ("farms", fixtures)):
        with (dest / (key + ".csv")).open("w", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(rows)
