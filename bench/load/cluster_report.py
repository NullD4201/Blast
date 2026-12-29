"""Aggregate owner-thread hub samples without counting shared regions per player."""
import csv
import json
from pathlib import Path
import re
from statistics import mean

from hub_report import summarize

ROOT = Path("run/stage15-10")


def snapshots(log):
    groups = {}
    for match in re.finditer(r"HUB (\d+) (\d+) (\d+) (\d+) (\d+) (-?\d+)", log):
        sample, hub, region, entities, players, p95 = map(int, match.groups())
        if sample <= 60:
            continue
        group = groups.setdefault(sample, {})
        if hub in group or hub not in range(30, 90):
            raise ValueError(f"Unexpected hub {sample}/{hub}")
        group[hub] = region, entities, players, p95
    if set(groups) != set(range(61, 181)):
        raise ValueError("Incomplete measurement")
    for sample, group in sorted(groups.items()):
        if len(group) != 60:
            raise ValueError(f"Missing hub at {sample}")
        regions = {}
        for region, entities, players, p95 in group.values():
            regions.setdefault(region, []).append((entities, players, p95))
        # The busiest cluster by number of fixed hubs. Values are not simultaneous.
        cluster = max(regions.values(), key=len)
        times = [t for _, _, t in cluster if t >= 0]
        yield dict(sample=sample, regions=len(regions), largest=len(cluster),
                   entities=max(e for e, _, _ in cluster), players=max(p for _, p, _ in cluster),
                   p95_ms=round(max(times) / 1e6, 3) if times else "")


def export(root, enrich=None):
    out = root / "report"
    out.mkdir(parents=True, exist_ok=True)
    trials, points, farms = [], [], []
    for path in sorted((root / "load").glob("*/metrics.json")):
        folder = path.parent
        row, devices = summarize(folder)
        log = next(folder.glob("bench-T-*.log")).read_text(errors="replace")
        series = list(snapshots(log))
        manifest = folder / "engine.json"
        engine = json.loads(manifest.read_text()) if manifest.exists() else {}
        row.update(sha256=engine.get("sha256", ""), fast_caps=engine.get("fast_caps", ""),
                   fast_goals=engine.get("fast_goals", ""))
        metrics = json.loads(path.read_text())
        row.update(over50=sum(ms > 50 for _, ms, _ in metrics["busy"]),
                   over100=sum(ms > 100 for _, ms, _ in metrics["busy"]),
                   shared=sum(p["regions"] == 1 for p in series),
                   regions_max=max(p["regions"] for p in series),
                   missing_p95=sum(p["p95_ms"] == "" for p in series),
                   entities_first=round(mean(p["entities"] for p in series[:60]), 1),
                   entities_last=round(mean(p["entities"] for p in series[60:]), 1))
        if enrich:
            enrich(row, series, log, folder)
        trials.append(row)
        points.extend(dict(label=folder.name, **p) for p in series)
        farms.extend(devices)
    if not trials:
        raise ValueError("No trials")
    for name, rows in (("trials", trials), ("samples", points), ("farms", farms)):
        with (out / (name + ".csv")).open("w", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(rows)


if __name__ == "__main__":
    export(ROOT)
