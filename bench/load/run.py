"""Windows 9950X3D local comparison. Use only disposable, newly created directories."""
import argparse
from datetime import datetime
import json
from pathlib import Path
import re
import shutil
import subprocess
import time
from typing import NamedTuple

import psutil

ROOT = Path("run/stage15")
ROUTE = Path("run/stage15-3")


class Route(NamedTuple):
    prepared: bool = True
    view: int = 10
    grid: int = 4
    load_rate: int = 100
    concurrent: int = 0
    separate: bool = False

    def settings(self):
        return ("_version: 31\n"
                f"chunk-loading-basic:\n  player-max-chunk-load-rate: {self.load_rate}.0\n"
                f"chunk-loading-advanced:\n  player-max-concurrent-chunk-loads: {self.concurrent}\n"
                f"threaded-regions:\n  grid-exponent: {self.grid}\n")


ROUTES = {
    "fresh": Route(prepared=False),
    "prepared": Route(),
    "paced": Route(True, 10, 4, 35, 6),
    "grid": Route(grid=3),
    "combined": Route(True, 10, 3, 35, 6),
    "fine": Route(True, 10, 2, 35, 6),
    "compact": Route(view=7, grid=2),
    "balanced": Route(True, 7, 2, 35, 6),
    "short": Route(True, 5, 2, 35, 6),
    "steady": Route(True, 5, 2, 25, 2),
    "apart": Route(True, 5, 2, 25, 2, separate=True),
    "fullview": Route(True, 10, 2, 35, 6, separate=True),
}

SEED = Path("run/bench/api-gated")
FLAGS = ["-XX:+UnlockExperimentalVMOptions", "-XX:G1ReservePercent=20",
         "-XX:InitiatingHeapOccupancyPercent=15", "-XX:G1MixedGCLiveThresholdPercent=90",
         "-Xlog:gc:file=gc.log"]


def slow(data):
    series = [data["tps_by_10s"]]
    for scope in ("global", "busy"):
        if scope in data:
            readings = data[scope]
            series.append([(a[0]+b[0])/2 for a, b in zip(readings[::2], readings[1::2])])
    return any(max(values[i:i+3]) < 15 for values in series for i in range(len(values)-2))


def reconnect_ms(console, expected_mode=None):
    pending = {}
    delays = []
    for action, bot, mode, stamp in re.findall(rb"\b(CUT|BACK) (Bot\d+) (?:(\w+) )?(\S+Z)", console):
        instant = datetime.fromisoformat(stamp.decode("ascii").replace("Z", "+00:00"))
        if action == b"CUT":
            if expected_mode is not None and mode != expected_mode.encode("ascii"):
                raise ValueError("Unexpected disconnect mode")
            if bot in pending:
                raise ValueError("Duplicate disconnect")
            pending[bot] = instant
        elif bot not in pending or instant < pending[bot]:
            raise ValueError("Unexpected reconnect")
        else:
            delays.append(round((instant - pending.pop(bot)).total_seconds() * 1000))
    if pending:
        raise ValueError("Missing reconnect")
    return delays


def run(jar, name, *, study=None, study_root=Path("run/stage15-1")):
    match = re.fullmatch(r"(new|replay|verify|dense|spread|saved|heap12|replay12)([IRLMST])(10|25|50|60|100)-[1-9]", name)
    if not match:
        raise ValueError(name)
    terrain, scenario, count = match.groups()
    if (scenario == "T") != (terrain in ("dense", "spread", "saved")) or (terrain == "verify" and scenario != "M"):
        raise ValueError(name)
    count = int(count)
    heap = 12 if terrain.endswith("12") else 8
    cpu = "16"
    options = []
    extra = []
    root = ROOT
    route = None
    if study:
        layout, heap, tag = study
        route = ROUTES.get(tag)
        if (layout not in ("cache", "wide", "plain") or heap not in (8, 12, 16, 24, 32)
                or (not route and tag not in ("base", "profile", "fin", "reset")) or terrain.endswith("12")
                or (route and (terrain != "spread" or count not in (25, 50, 60, 100)))
                or (tag in ("fin", "reset") and scenario not in ("S", "T"))):
            raise ValueError(study)
        cpu, bot_mask = {"cache": ("16", "0xffff0000"), "plain": ("0xffff0000", "0xffff"),
                         "wide": ("0xfffffff0", "0xf")}[layout]
        options.append("-Dblast.bench.botMask=" + bot_mask)
        if tag == "profile":
            extra.append("-XX:StartFlightRecording=filename=server.jfr,settings=profile,dumponexit=true")
        if tag in ("fin", "reset"):
            options.append("-Dblast.bench.disconnect=" + tag)
        if route:
            options.append(f"-Dblast.bench.view={route.view}")
            if route.separate:
                options.append("-Dblast.bench.separate=true")
            extra += ["-Dblast.bench.traceChunkWaits=true",
                      "-XX:StartFlightRecording=filename=waits.jfr,settings=waits.jfc,dumponexit=true"]
        root = ROUTE / "load" if route else study_root
        name = f"{layout}{heap}-{tag}-{name}"
    if psutil.virtual_memory().available < (heap + 6) * 2**30 or shutil.disk_usage(".").free < 20 * 2**30:
        raise RuntimeError("Insufficient free memory or disk")
    folder = root / name
    folder.mkdir(parents=True, exist_ok=False)
    if route:
        shutil.copy2(Path(__file__).with_name("waits.jfc"), folder)
        if route.prepared:
            source = ROUTE / ("separate" if route.separate else "terrain")
            if (source / "complete").read_text().strip() != "20261222":
                raise ValueError("Run prepare.py first")
            shutil.copytree(source / "world", folder / "world", ignore=shutil.ignore_patterns("players", "session.lock"))
            options.append("-Dblast.bench.replay=true")
        if route.settings() != Route().settings():
            (folder / "config").mkdir()
            (folder / "config/paper-global.yml").write_text(route.settings())
    print(time.strftime("%H:%M:%S"), name, flush=True)
    shutil.copy2(SEED / "eula.txt", folder)
    shutil.copytree(SEED / "libraries", folder / "libraries")
    result = folder / "sample.json"
    cmd = ["java", "--enable-native-access=ALL-UNNAMED", *options]
    if scenario == "T":
        (folder / "plugins").mkdir()
        shutil.copy2(ROOT / "loadprobe.jar", folder / "plugins")
        if terrain in ("spread", "saved"):
            cmd.append("-Dblast.bench.distributed=true")
    if terrain in ("replay", "replay12", "saved"):
        prefix = "spread" if terrain == "saved" else "new"
        source = ROOT / f"{prefix}{scenario}{count}-1"
        if not (source / "metrics.json").exists():
            raise ValueError("Finish the fresh run first")
        shutil.copytree(source / "world", folder / "world", ignore=shutil.ignore_patterns("players", "session.lock"))
        cmd.append("-Dblast.bench.replay=true")
    cmd += ["-cp", Path("run/gen/cp.txt").read_text().strip(), "bench/BlastBench.java",
            "--label=" + name, "--dir=" + str(folder), "--jar=" + str(jar),
            "--scenario=" + scenario, "--bots=" + str(count), "--cpu=" + cpu,
            f"--heap={heap}G", "--seconds=60", "--port=29715", "--result=" + str(result)]
    cmd += ["--jvm=" + flag for flag in FLAGS + extra]
    if terrain == "verify":
        cmd += ["--jvm=-Dblast.verifyChunkPackets=true", "--end-command=blast chunks"]
    start = time.monotonic()
    with (folder / "console.txt").open("xb") as out:
        with subprocess.Popen(cmd, stdout=out, stderr=subprocess.STDOUT) as proc:
            driver = psutil.Process(proc.pid)
            peak = 0
            samples = []
            driver.cpu_percent()
            while proc.poll() is None:
                time.sleep(1)
                try:
                    peak = max(peak, driver.memory_info().rss)
                    samples.append(driver.cpu_percent())
                except psutil.NoSuchProcess:
                    break
                if time.monotonic() - start > 420 and proc.poll() is None:
                    children = driver.children()
                    proc.kill()
                    for child in children:
                        if child.is_running():
                            child.kill()
                    raise TimeoutError(name)
            if proc.wait():
                raise RuntimeError(f"{name} exit {proc.returncode}")
    data = json.loads(result.read_text())
    log = (folder / f"bench-{scenario}-{cpu}.log").read_text(encoding="utf8", errors="replace")
    log = re.sub(r"\x1b\[[\d;]*m", "", log)
    data["log_errors"] = len(re.findall(r"(?: ERROR\]|/ERROR\])", log))
    console = (folder / "console.txt").read_bytes()
    gc = (folder / "gc.log").read_text()
    pauses = [float(v) for v in re.findall(r"Pause .*? ([\d.]+)ms", gc)]
    data.update(driver_peak_mb=round(peak / 2**20), driver_peak_pct=max(samples, default=0),
                max_gc_ms=max(pauses, default=0), full_gc=gc.count("Pause Full"),
                heap_mb=max(map(int, re.findall(r"->(\d+)M", gc)), default=0))
    if terrain == "verify":
        data["mismatch"] = [int(x) for x in re.findall(r"mismatched=(\d+)", log)]
    if scenario == "T":
        for kind in ("global", "busy"):
            samples = re.findall(rf"LOAD {kind} tps=([\d.]+) p95=([\d.]+) ticks=(\d+)", log)
            if len(samples) != 12:
                raise RuntimeError(f"{name} missing {kind} tick reports")
            data[kind] = [[float(tps), float(ms), int(n)] for tps, ms, n in samples]
    windows = data["tps_by_10s"]
    data["slow"] = slow(data)
    print(name, data["tps"], windows, data["lost"], data["log_errors"], flush=True)
    data["connection_errors"] = log.count("Exception caught in connection")
    if study:
        data["reconnect_ms"] = reconnect_ms(console, tag if tag in ("fin", "reset") else "close")
    data["review"] = bool(not data["alive"] or data["joined"] != count or data["lost"] or data["playing"] != count
            or data["entries"] != count + (3 if scenario in ("S", "T") else 0)
            or data["log_errors"] or b"Bot shutdown" in console
            or (study is not None and len(data["reconnect_ms"]) != data["entries"] - count)
            or re.search("OutOfMemoryError|Exception caught in connection|Failed to save", log)
            or data.get("mismatch", [0]) != [0] or len(windows) < 6)
    (folder / "metrics.json").write_text(json.dumps(data, indent=2))
    if data["review"]:
        raise RuntimeError(f"Review {name}")
    if data["slow"]:
        raise RuntimeError(f"Do not increase load after {name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    parser.add_argument("runs", nargs="+")
    args = parser.parse_args()
    if psutil.cpu_count() != 32:
        raise ValueError("Check CPU masks for this host")
    for label in args.runs:
        run(args.jar.resolve(strict=True), label)
