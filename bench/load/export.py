"""Export only measurement fields, never chat, file paths or player identifiers."""
import csv
import json
import re
from pathlib import Path
import sys
from run import slow


def export(root, dest):
    fields = ("label bots joined playing entries lost seconds start_s tps tps_min_100t "
              "max_time_gap_ms chunks_per_s view_fill foot_fill corrections cpu_pct driver_cpu_pct "
              "peak_mem_gb driver_peak_mb max_gc_ms full_gc heap_mb rx_bytes tx_bytes "
              "log_errors alive slow").split()
    rows = []
    windows = []
    for file in sorted(root.glob("*/sample.json")):
        stats = file.with_name("metrics.json")
        data = json.loads((stats if stats.exists() else file).read_text())
        # An early monitor stopped on a connection exception before writing metrics.
        # Keep the original result, deriving only observable values from its logs.
        if not stats.exists():
            gc = file.with_name("gc.log").read_text()
            pauses = re.findall(r"Pause .*? ([\d.]+)ms", gc)
            data.update(driver_peak_mb="", max_gc_ms=max(map(float, pauses), default=0),
                        heap_mb=max(map(int, re.findall(r"->(\d+)M", gc)), default=0),
                        full_gc=gc.count("Pause Full"), review=True)
        log = file.with_name(f"bench-{data['scenario']}-{data['cpu']}.log").read_text(encoding="utf8", errors="replace")
        log = re.sub(r"\x1b\[[\d;]*m", "", log)
        data["log_errors"] = len(re.findall(r"(?: ERROR\]|/ERROR\])", log))
        data["slow"] = slow(data)
        name = data["label"]
        if file.parent.name != name or len(data["tps_by_10s"]) != data.get("windows", 6):
            raise ValueError(name)
        row = {key: data[key] for key in fields}
        row["connection_errors"] = log.count("Exception caught in connection")
        row["review"] = bool(data.get("review") or row["log_errors"] or row["connection_errors"])
        row["mismatched"] = ",".join(map(str, data.get("mismatch", [])))
        row.update({f"bot_tps_{i}": v for i, v in enumerate(data["tps_by_10s"], 1)})
        rows.append(row)
        for scope in ("global", "busy"):
            for i, (tps, mspt, ticks) in enumerate(data.get(scope, []), 1):
                windows.append([name, scope, i, tps, mspt, ticks])
    if not rows:
        raise ValueError("No completed trials")
    dest.mkdir(parents=True, exist_ok=True)
    with (dest / "trials.csv").open("w", newline="", encoding="utf8") as output:
        writer = csv.DictWriter(output, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    with (dest / "ticks.csv").open("w", newline="", encoding="utf8") as output:
        writer = csv.writer(output, lineterminator="\n")
        writer.writerow(["label", "scope", "window_5s", "tps", "p95_ms", "ticks"])
        writer.writerows(windows)
    print(len(rows), "trials,", len(windows), "tick reports")


if __name__ == "__main__":
    export(Path(sys.argv[1]), Path(sys.argv[2]))
