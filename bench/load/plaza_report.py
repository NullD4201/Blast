"""Stage 15-8. Keep rejected observations for audit, separate from valid comparisons."""
import csv
import json
from statistics import mean
from run import SQUARE, ROUTES
from soak_report import trial


def summarize(folder):
    row, _ = trial(folder)
    data = json.loads((folder / "metrics.json").read_text())
    route = ROUTES[data["label"].split("-")[1]]
    row.update(layout="plaza" if route.plaza else "spread", monsters=route.monsters,
               rate=route.load_rate, concurrent=route.concurrent,
               rx_mib=round(data["rx_bytes"] / 2**20, 1),
               tx_mib=round(data["tx_bytes"] / 2**20, 1),
               chunks_per_s=data["chunks_per_s"])
    points = data.get("plaza", [])[60:]
    row["headcounts100"] = sum(p == 100 for n,p,z in points) if points else ""
    windows = []
    for i in range(10):
        ticks = data["busy"][12*i:12*(i+1)]
        group = points[12*i:12*(i+1)]
        windows.append(dict(label=row["label"], minute=i+1,
                            busy_tps=round(mean(t[0] for t in ticks), 3),
                            peak_ms=max(t[1] for t in ticks),
                            min_players=min((p for n,p,z in group), default=""),
                            zombies=round(mean(z for n,p,z in group), 1) if group else ""))
    for name, start in (("first",0),("last",60)):
        ticks = data["busy"][start:start+60]
        row[name+"_avg_p95"] = round(mean(t[1] for t in ticks), 3)
        group = points[start:start+60]
        row[name+"_zombies"] = round(mean(z for n,p,z in group),1) if group else ""
    row["tick_pass"] = not (row["review"] or row["slow"]) and all(
        row[s + "_pass"] >= 57 and row[s + "_p95_max"] <= 50 for s in ("global", "busy"))
    return row, windows


if __name__ == "__main__":
    out = SQUARE / "report"
    out.mkdir(exist_ok=True)
    trials, minutes = [], []
    for path in sorted((SQUARE / "load").glob("*/metrics.json")):
        summary, windows = summarize(path.parent)
        trials.append(summary)
        minutes.extend(windows)
    for name, rows in (("trials",trials),("minutes",minutes)):
        if not rows:
            raise ValueError("No completed measurements")
        with (out / (name + ".csv")).open("w", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=list(rows[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(rows)
