"""Stage 15-11. Aggregate server-worker CPU time and a stationary hub transect."""
import json
import re
from statistics import mean
from cluster_report import export
from run import TOPOLOGY


def topology(row, series, log, folder):
    if folder:
        row["split_gaps"] = json.loads((folder / "engine.json").read_text()).get("split_gaps", False)
        profile = (folder / "profile.txt").read_text(encoding="utf-8-sig")
        changes = re.search(r"^region_changes (\d+) (\d+)$", profile, re.M)
        if not changes:
            raise ValueError("Missing region change counters")
        row["merges"], row["splits"] = map(int, changes.groups())
    workers = {}
    loads = {}
    for n, elapsed, ticks in re.findall(r"WORKERS (\d+) (\d+) ([\d,-]+)", log):
        n = int(n)
        if n <= 60:
            continue
        cpu = list(map(int, ticks.split(",")))
        if len(cpu) != 12 or min(cpu) < 0 or not int(elapsed) or n in workers:
            raise ValueError(f"Invalid worker interval {n}")
        loads[n] = [v / int(elapsed) for v in cpu]
        workers[n] = sum(loads[n])
    if set(workers) != set(range(61, 181)):
        raise ValueError("Missing CPU measurements")
    paths = {}
    for n, hub, owner, line in re.findall(r"PATHROW (\d+) (80|81) (\d+) ([CSE.]+)", log):
        n = int(n)
        if n <= 60:
            continue
        pair = paths.setdefault(n, {})
        if len(line) != row["spacing"] // 16 + 1 or hub in pair:
            raise ValueError(f"Invalid transect {n}")
        pair[hub] = owner, line
    if set(paths) != set(range(72,181,12)) or any(len(pair) != 2 for pair in paths.values()):
        raise ValueError("Missing transects")
    for p in series:
        n = p["sample"]
        p.update(cpu_cores=round(workers[n], 4), paired="", left="", right="")
        p.update(worker_peak=round(max(loads[n]), 4),
                 active_workers=sum(value >= .01 for value in loads[n]))
        if n in paths:
            (a, left), (b, right) = paths[n]["80"], paths[n]["81"]
            p.update(paired=a == b, left=left, right=right)
    row.update(cpu_cores=round(mean(workers.values()), 3), cpu_peak=round(max(workers.values()), 3),
               regions_mean=round(mean(p["regions"] for p in series), 2),
               largest_mean=round(mean(p["largest"] for p in series), 2),
               worker_peak_mean=round(mean(max(t) for t in loads.values()), 3),
               active_workers_mean=round(mean(p["active_workers"] for p in series), 2),
               parallel_intervals=sum(v > 1.05 for v in workers.values()),
               paired=sum(p["paired"] is True for p in series))


if __name__ == "__main__":
    export(TOPOLOGY, topology)
