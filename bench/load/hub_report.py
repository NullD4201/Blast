"""Stage 15-9: compare matched 100-player routes and measured GC costs."""
import csv
import re

from run import HUBS, ROUTES
from soak_report import trial


def tick_pass(row):
    return not (row["review"] or row["slow"]) and all(
        row[scope + "_pass"] >= 57 and row[scope + "_p95_max"] <= 50
        for scope in ("global", "busy"))


def summarize(folder):
    row, farms = trial(folder, include_costs=True)
    label = row["label"]
    layout, tag, scenario, _ = label.split("-")
    route = ROUTES.get(tag)
    if (label != folder.name or not re.fullmatch("wide(8|12|16|24|32)", layout)
            or scenario != "spreadT100" or not route or not route.profile or (route.stride not in (20, 40) and not tag.endswith("path"))):
        raise ValueError(label)
    row.update(spacing=route.stride * 16, heap_gib=int(layout[4:]), grid=route.grid, view=route.view,
               simulation=route.simulation, phases=route.phases,
               tick_pass=tick_pass(row))
    add_profile(row, folder / "profile.txt")
    return row, farms


def add_profile(row, profile):
    text = profile.read_text(encoding="utf-8-sig") if profile.exists() else ""
    if text and text.splitlines()[0] != row["label"]:
        raise ValueError("Mismatched JFR profile")
    for key, method in (("samples", "all"), ("spawn", "NaturalSpawner.spawnForChunk"),
                        ("entity", "ServerLevel.tickNonPassenger")):
        match = re.search(rf"^{re.escape(method)} (\d+) (\d+)$", text, re.M)
        row[key + "_first"], row[key + "_last"] = map(int, match.groups()) if match else ("", "")


if __name__ == "__main__":
    out = HUBS / "report"
    out.mkdir(parents=True, exist_ok=True)
    trials, farms = [], []
    for path in sorted((HUBS / "load").glob("*/metrics.json")):
        row, devices = summarize(path.parent)
        trials.append(row)
        farms.extend(devices)
    if not trials:
        raise ValueError("No completed measurements")
    for name, rows in (("trials", trials), ("farms", farms)):
        with (out / (name + ".csv")).open("w", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(rows)
