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
CROSSING = Path("run/stage15-4")
REPEAT = Path("run/stage15-5")
DENSE = Path("run/stage15-6")
SOAK = Path("run/stage15-7")
SQUARE = Path("run/stage15-8")
HUBS = Path("run/stage15-9")


class Route(NamedTuple):
    prepared: bool = True
    view: int = 10
    grid: int = 4
    load_rate: int = 100
    concurrent: int = 0
    stride: int = 40
    simulation: int | None = None
    pace: bool = False
    recheck: bool = False
    repeat: bool = False
    workers: int = -1
    local_hoppers: bool = False
    disconnect: str = ""
    early: bool = False
    phases: bool = False
    frequent: bool = False
    soak: bool = False
    profile: bool = False
    plaza: bool = False
    monsters: int = 96

    def settings(self):
        return ("_version: 31\n"
                f"chunk-loading-basic:\n  player-max-chunk-load-rate: {self.load_rate}.0\n"
                f"chunk-loading-advanced:\n  player-max-concurrent-chunk-loads: {self.concurrent}\n"
                f"threaded-regions:\n  grid-exponent: {self.grid}\n  threads: {self.workers}\n")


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
    "apart": Route(True, 5, 2, 25, 2, stride=80),
    "fullview": Route(True, 10, 2, 35, 6, stride=80),
    "cross": Route(True, 10, 2, 35, 6, simulation=10),
    "bridge": Route(True, 10, 2, 35, 6, stride=80, simulation=10),
    "near": Route(True, 10, 2, 35, 6, simulation=3),
    "limited": Route(True, 10, 2, 25, 2, simulation=3),
    "recheck": Route(True, 10, 2, 35, 6, stride=80, simulation=10, recheck=True),
    "adaptive": Route(True, 10, 2, 35, 6, simulation=3, pace=True),
    "close": Route(True, 10, 2, 35, 6, stride=20, simulation=3, pace=True),
}
for key, stride, simulation in (("city", 20, 3), ("town", 40, 3), ("far", 80, 10)):
    base = Route(True, 10, 2, 35, 6, stride=stride, simulation=simulation, repeat=True)
    ROUTES[key] = base
    ROUTES[key + "pace"] = base._replace(pace=True)
    ROUTES[key + "split"] = base._replace(recheck=True)
    ROUTES[key + "both"] = base._replace(pace=True, recheck=True)
    ROUTES[key + "pool"] = ROUTES[key + "both"]._replace(workers=12)
    for suffix in ("", "pace", "split", "both", "pool"):
        ROUTES[key + "local" + suffix] = ROUTES[key + suffix]._replace(local_hoppers=True)
    if simulation == 3:
        ROUTES[key + "short"] = ROUTES[key + "localboth"]._replace(view=5)
        ROUTES[key + "smooth"] = ROUTES[key + "localboth"]._replace(load_rate=12, concurrent=1)
        ROUTES[key + "light"] = ROUTES[key + "smooth"]._replace(view=7, load_rate=8)
        ROUTES[key + "small"] = ROUTES[key + "localboth"]._replace(grid=1)
    control = ROUTES[key + ("localpool" if key == "far" else "localboth")]
    ROUTES[key + "close"] = control._replace(disconnect="close")
    ROUTES[key + "fin"] = control._replace(disconnect="fin")
    ROUTES[key + "early"] = control._replace(disconnect="fin", early=True)
    ROUTES[key + "phase"] = control._replace(disconnect="fin", phases=True)
    ROUTES[key + "dual"] = control._replace(disconnect="fin", early=True, phases=True)
    for mode in ("close", "fin"):
        ROUTES[key + "cycle" + mode] = control._replace(disconnect=mode, frequent=True)
    if key == "far":
        # Positive control for the loopback fault probe. Run alone, expect a review stop.
        ROUTES["farreset"] = control._replace(disconnect="reset")
        ROUTES["farsoak"] = ROUTES["farfin"]._replace(soak=True, view=7, simulation=2, load_rate=10, concurrent=1)
        ROUTES["farrange"] = ROUTES["farsoak"]._replace(simulation=5)
        ROUTES["spreadbase"] = ROUTES["farrange"]._replace(profile=True)
        ROUTES["plazabase"] = ROUTES["spreadbase"]._replace(plaza=True)
        for prefix in ("plaza", "spread"):
            reference = ROUTES[prefix + "base"]
            ROUTES[prefix + "track"] = reference._replace(monsters=48)
            ROUTES[prefix + "load"] = reference._replace(load_rate=16, concurrent=2)
            ROUTES[prefix + "tuned"] = ROUTES[prefix + "load"]._replace(monsters=48)
    if simulation == 3:
        ROUTES[key + "hub"] = ROUTES[key + "fin"]._replace(
            workers=12, soak=True, profile=True, view=7, simulation=5, load_rate=16, concurrent=2)
        ROUTES[key + "stagger"] = ROUTES[key + "hub"]._replace(phases=True)
        ROUTES[key + "finehub"] = ROUTES[key + "stagger"]._replace(grid=1)
        ROUTES[key + "hubfour"] = ROUTES[key + "stagger"]._replace(simulation=4)
        ROUTES[key + "compact"] = ROUTES[key + "hubfour"]._replace(view=5)
        ROUTES[key + "compactthree"] = ROUTES[key + "compact"]._replace(simulation=3)
        ROUTES[key + "minview"] = ROUTES[key + "hubfour"]._replace(view=4)
        ROUTES[key + "nearby"] = ROUTES[key + "dual"]._replace(simulation=2)
        ROUTES[key + "balanced"] = ROUTES[key + "dual"]._replace(view=7, load_rate=18, concurrent=2)
        ROUTES[key + "reduced"] = ROUTES[key + "balanced"]._replace(simulation=2)
        ROUTES[key + "steady"] = ROUTES[key + "reduced"]._replace(load_rate=10, concurrent=1)
        ROUTES[key + "steadybase"] = ROUTES[key + "steady"]._replace(early=False, phases=False)
        ROUTES[key + "wide"] = ROUTES[key + "steady"]._replace(view=10)
        ROUTES[key + "soak"] = ROUTES[key + "steadybase"]._replace(soak=True)
        ROUTES[key + "range"] = ROUTES[key + "soak"]._replace(simulation=5)
        ROUTES[key + "rotate"] = ROUTES[key + "soak"]._replace(phases=True)

TOPOLOGY = Path("run/stage15-11")
BOUNDARY = Path("run/stage15-12")
DENSE_PROFILE = Path("run/stage15-13")
ENTITY_PROFILE = Path("run/stage15-14")
FOCUS_PROFILE = Path("run/stage15-15")
OWNERSHIP_PROFILE = Path("run/stage15-16")
SAVE_PROFILE = Path("run/stage15-17")
BOUNDARY_STRIDES = {blocks: blocks // 16 for blocks in (704, 768, 832, 896)}
TERRAIN = {20: "close", 40: "terrain", 60: "middle", 80: "separate"}
for blocks, stride in BOUNDARY_STRIDES.items():
    TERRAIN[stride] = f"gap{blocks}"
    ROUTES[f"gap{blocks}path"] = ROUTES["towncompact"]._replace(stride=stride)
for prefix, spacing in (("city", 20), ("town", 40), ("middle", 60), ("far", 80)):
    ROUTES[prefix + "path"] = ROUTES["towncompact"]._replace(stride=spacing)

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


def crossing_samples(log, spacing, row):
    samples = []
    for stamp, x, z, region, left, right in re.findall(
            r"CROSS (\S+Z) x=(-?\d+) z=(-?\d+) region=(-?\d+) left=(-?\d+) right=(-?\d+)", log):
        samples.append(dict(time=stamp, x=int(x), z=int(z), region=int(region), left=int(left), right=int(right)))
    path = [s["x"] - spacing for s in samples if abs(s["z"] - (row * spacing + 6)) <= 2]
    returned = bool(samples and abs(samples[-1]["x"] - 8) <= 2 and abs(samples[-1]["z"]) <= 2)
    return dict(samples=samples, distance=max(path, default=0), returned=returned,
                valid=len(samples) >= 10 and len(path) >= 5 and min(path) <= 60 and max(path) >= 500 and returned)


def repeat_samples(log, spacing, row, laps=2, shift_route=False):
    offset = 16 if shift_route else 0
    paths = []
    for index in range(3):
        for lap in range(laps):
            samples = []
            for stamp, x, z, region, left, right, tick in re.findall(
                    rf"CROSS (\S+Z) x=(-?\d+) z=(-?\d+) region=(-?\d+) left=(-?\d+) right=(-?\d+) traveller={index} sample=(\d+)", log):
                n = int(tick) - lap * 12
                if 1 <= n <= 12:
                    samples.append(dict(time=stamp, n=n, x=int(x), z=int(z), region=int(region),
                                        left=int(left), right=int(right)))
            samples.sort(key=lambda s: s["n"])
            progress = [s["x"] - spacing - offset if (lap % 2 == 0) != shift_route
                        else spacing + offset + 640 - s["x"] for s in samples
                        if s["n"] <= 7 and abs(s["z"] - row * spacing - offset - 6 - index) <= 2]
            returned = any(s["n"] >= 8 and abs(s["x"] - offset - 8) <= 2 and abs(s["z"] - offset - index) <= 2 for s in samples)
            valid = (len(samples) == len({s["n"] for s in samples}) >= 10 and len(progress) >= 5
                     and abs(progress[0]) <= 60 and 500 <= progress[-1] <= 642
                     and progress == sorted(progress) and returned)
            paths.append(dict(traveller=index, lap=lap, samples=samples, valid=valid))
    return dict(paths=paths, valid=all(p["valid"] for p in paths))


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


def fault_summary(console, log):
    def stamp(value):
        return datetime.fromisoformat(value.replace("Z", "+00:00"))

    cuts = re.findall(r"BENCH_CUT (\d+) (\S+Z)", console.decode(errors="replace"))
    faults = re.findall(r"BENCH_FAULT (\d+) (\S+Z) ([\w.$]+)", log)
    matches = []
    for port, when, kind in faults:
        delays = [(stamp(when) - stamp(t)).total_seconds() for p, t in cuts if port == p]
        for delay in delays:
            if 0 <= delay <= 2:
                matches.append([kind, round(delay * 1000, 3)])
                break
    return dict(cuts=len(cuts), faults=len(faults), matches=matches)


def plaza_results(log):
    points = sorted(tuple(map(int, m)) for m in re.findall(r"PLAZA (\d+) (\d+) (\d+)", log))
    valid = [n for n, p, z in points] == list(range(1, 181)) and all(p == 100 for n, p, z in points if n > 60)
    return points, valid


def hopper_results(log, count, duration=120):
    expected = [(second, i) for second in range(7, duration, 10)
                for i in range(count) if 75 <= i * 100 // count < 90]
    completed = sorted((int(s), int(i)) for s, i in re.findall(r"HOPPER_OK (\d+) (\d+)", log))
    return dict(hopper_done=len(completed), hopper_failed=completed != expected or "not a container" in log)


def run(jar, name, *, study=None, study_root=Path("run/stage15-1"), trace_hubs=False,
        fast_caps=False, fast_goals=False, split_gaps=False, dense_ticks=None, census=False,
        omit_zombie_wave=False, prune_despawn=False, focus_ticks=None, ownership_grid=None, pace_autosave=None):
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
    crossing = False
    repeat = False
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
            repeat = route.repeat
            crossing = route.simulation is not None
            stride = route.stride
            options.append(f"-Dblast.bench.stride={stride}")
            if crossing:
                options.extend(["-Dblast.bench.crossing=true", f"-Dblast.bench.simulation={route.simulation}"])
                extra.extend(["-Dblast.bench.traceRegionChanges=true", f"-Dblast.bench.stride={stride}",
                              f"-Dblast.bench.row={1 + (count * 3 + 99) // 100}"])
                if route.pace:
                    extra.append("-Dblast.region.paceDistantLoads=true")
                if route.recheck:
                    extra.append("-Dblast.region.recheckLinks=true")
                if repeat:
                    if route.disconnect:
                        if route.frequent:
                            options.append("-Dblast.bench.frequentReconnect=true")
                        options.extend(["-Dblast.bench.traceDisconnect=true", "-Dblast.bench.disconnect=" + route.disconnect])
                        extra.append("-Dblast.bench.traceDisconnect=true")
                        if route.early:
                            extra.append("-Dblast.region.earlyPacing=true")
                        if route.phases:
                            extra.append("-Dblast.region.phaseSpawns=true")
                    if route.local_hoppers:
                        options.append("-Dblast.bench.localHoppers=true")
                    options.append("-Dblast.bench.travellers=3")
                    extra.extend(["-Dblast.bench.travellers=3", "-Dblast.bench.traceGlobal=true"])
            options.append(f"-Dblast.bench.view={route.view}")
            extra += ["-Dblast.bench.traceChunkWaits=true",
                      "-XX:StartFlightRecording=filename=waits.jfr,settings=waits.jfc,dumponexit=true"]
        root = (REPEAT if repeat else CROSSING if crossing else ROUTE) / "load" if route else study_root
        if route and route.disconnect:
            root = DENSE / "load"
        name = f"{layout}{heap}-{tag}-{name}"
    soak = bool(route and route.soak)
    if soak:
        if count != 100:
            raise ValueError("Soak fixtures require 100 bots")
        root = SOAK / "load"
        options.append("-Dblast.bench.soak=true")
        extra = ["-Dblast.bench.soak=true"] + [flag for flag in extra if not flag.startswith(("-XX:StartFlightRecording", "-Dblast.bench.traceChunk", "-Dblast.bench.traceRegion", "-Dblast.bench.traceGlobal"))]
        if route.profile:
            root = (HUBS if route.stride in (20, 40) else SQUARE) / "load"
            extra.append("-XX:StartFlightRecording=filename=waits.jfr,settings=waits.jfc,dumponexit=true")
            if route.plaza:
                options.append("-Dblast.bench.plaza=true")
                extra.append("-Dblast.bench.plaza=true")
    topology = bool(study and route and tag.endswith("path"))
    if pace_autosave is not None and (type(pace_autosave) is not bool or ownership_grid != 1):
        raise ValueError("Shifted autosave trials require grid 1")
    if ownership_grid is not None and (type(ownership_grid) is not int or ownership_grid not in (1, 2)
            or not split_gaps or focus_ticks is not False):
        raise ValueError("Ownership trials require split gaps and focus ticks off")
    if focus_ticks is not None and (not census or omit_zombie_wave or prune_despawn):
        raise ValueError("Fixed mob trials require an isolated census")
    if (omit_zombie_wave or prune_despawn) and not census:
        raise ValueError("Entity comparisons require --census")
    if omit_zombie_wave and (prune_despawn or tag != "citypath"):
        raise ValueError("Zombie control requires the unmodified citypath baseline")
    if census and dense_ticks is not None:
        raise ValueError("Do not combine census and dense tick trials")
    if (census or dense_ticks is not None) and (not topology or not trace_hubs or tag not in
            ("citypath", "townpath", "gap896path", "middlepath") or layout != "wide" or heap != 8
            or (split_gaps and ownership_grid is None) or fast_caps or fast_goals):
        raise ValueError("Dense tick profiles require isolated wide:8 hub routes")
    if (topology and not trace_hubs) or (split_gaps and not topology):
        raise ValueError("Path comparisons require --trace-hubs and a topology route")
    if (fast_caps or fast_goals) and not trace_hubs:
        raise ValueError("Experimental engine options require --trace-hubs")
    if trace_hubs:
        if (not topology and root != HUBS / "load") or scenario != "T":
            raise ValueError("Hub tracing requires a 100-player multi-hub profile")
        root = Path("run/stage15-10/load")
        if topology:
            root = (BOUNDARY if stride in BOUNDARY_STRIDES.values() else TOPOLOGY) / "load"
            if dense_ticks is not None:
                root = DENSE_PROFILE / "load"
                extra.append(f"-Dblast.region.denseTicks={str(dense_ticks).lower()}")
            if census:
                root = ENTITY_PROFILE / "load"
                extra.append("-Dblast.bench.census=true")
                if focus_ticks is not None:
                    root = FOCUS_PROFILE / "load"
                    if ownership_grid is not None:
                        root = (OWNERSHIP_PROFILE if pace_autosave is None else SAVE_PROFILE) / "load"
                        if pace_autosave is not None:
                            options.append("-Dblast.bench.shiftRoute=true")
                            extra.extend(["-Dblast.bench.shiftRoute=true", "-Dblast.bench.traceAutosave=true",
                                          f"-Dblast.region.paceAutosave={str(pace_autosave).lower()}"])
                        route = route._replace(grid=ownership_grid)
                    options.append("-Dblast.bench.fixedMobs=true")
                    extra.extend(["-Dblast.bench.fixedMobs=true",
                                  f"-Dblast.region.focusTicks={str(focus_ticks).lower()}"])
                if omit_zombie_wave:
                    options.append("-Dblast.bench.omitZombieWave=true")
                if prune_despawn:
                    extra.append("-Dblast.region.pruneDespawn=true")
            extra.extend(["-Dblast.bench.topology=true", "-Dblast.bench.traceRegionChanges=true"])
            if split_gaps:
                extra.append("-Dblast.region.splitGaps=true")
        extra.append("-Dblast.bench.traceHubs=true")
        if fast_caps:
            extra.append("-Dblast.region.fastSpawnCaps=true")
        if fast_goals:
            extra.append("-Dblast.region.fastGoalCleanup=true")
    if psutil.virtual_memory().available < (heap + 6) * 2**30 or shutil.disk_usage(".").free < 20 * 2**30:
        raise RuntimeError("Insufficient free memory or disk")
    folder = root / name
    folder.mkdir(parents=True, exist_ok=False)
    if trace_hubs:
        import hashlib
        with jar.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        (folder / "engine.json").write_text(json.dumps(dict(sha256=digest, fast_caps=fast_caps,
                fast_goals=fast_goals, split_gaps=split_gaps, dense_ticks=dense_ticks, census=census,
                omit_zombie_wave=omit_zombie_wave, prune_despawn=prune_despawn, focus_ticks=focus_ticks,
                ownership_grid=ownership_grid, pace_autosave=pace_autosave)))
    if route:
        if route.monsters != 96:
            (folder / "spigot.yml").write_text(
                "config-version: 13\nworld-settings:\n  default:\n    entity-tracking-range:\n"
                f"      monsters: {route.monsters}\n")
        settings_file = "repeat.jfc" if repeat else "crossing.jfc" if crossing else "waits.jfc"
        shutil.copy2(Path(__file__).with_name(settings_file), folder / "waits.jfc")
        if route.prepared:
            source = (CROSSING if crossing else ROUTE) / TERRAIN[stride]
            if (source / "complete").read_text().strip() != "20261222":
                raise ValueError("Run prepare.py first")
            shutil.copytree(source / "world", folder / "world", ignore=shutil.ignore_patterns("players", "session.lock"))
            options.append("-Dblast.bench.replay=true")
        if route.settings() != Route().settings():
            (folder / "config").mkdir()
            (folder / "config/paper-global.yml").write_text(route.settings())
            if pace_autosave is not None:
                (folder / "config/paper-world-defaults.yml").write_text(
                    "_version: 31\nchunks:\n  auto-save-interval: 1200\n")
    print(time.strftime("%H:%M:%S"), name, flush=True)
    shutil.copy2(SEED / "eula.txt", folder)
    shutil.copytree(SEED / "libraries", folder / "libraries")
    result = folder / "sample.json"
    cmd = ["java", "--enable-native-access=ALL-UNNAMED", *options]
    if scenario == "T":
        (folder / "plugins").mkdir()
        probe_root = DENSE if route and route.disconnect else REPEAT if repeat else CROSSING if crossing else ROOT
        shutil.copy2((root.parent if soak else probe_root) / "loadprobe.jar", folder / "plugins")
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
            f"--heap={heap}G", f"--seconds={600 if soak else 120 if repeat else 60}", "--port=29715", "--result=" + str(result)]
    cmd += ["--jvm=" + flag + (":time,uptime,level,tags" if soak and flag.startswith("-Xlog:gc:") else "") for flag in FLAGS + extra]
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
                if time.monotonic() - start > (1200 if soak else 420) and proc.poll() is None:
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
            if len(samples) != (180 if soak else 24 if repeat else 12):
                raise RuntimeError(f"{name} missing {kind} tick reports")
            if soak:
                samples = samples[60:]
            data[kind] = [[float(tps), float(ms), int(n)] for tps, ms, n in samples]
    windows = data["tps_by_10s"]
    data["slow"] = slow(data)
    print(name, data["tps"], windows, data["lost"], data["log_errors"], flush=True)
    data["connection_errors"] = log.count("Exception caught in connection")
    expected_cuts = 45 if soak else 56 if route and route.frequent else 6 if repeat else 3 if scenario in ("S", "T") else 0
    if study:
        mode = route.disconnect if route and route.disconnect else tag if tag in ("fin", "reset") else "close"
        data["reconnect_ms"] = reconnect_ms(console, mode)
        if route and route.disconnect:
            data["socket_trace"] = fault_summary(console, log)
            if data["socket_trace"]["cuts"] != expected_cuts:
                raise ValueError("Incomplete disconnect trace")
    if route and route.plaza:
        data["plaza"], valid = plaza_results(log)
        data["crossing"] = dict(valid=valid)
    elif crossing:
        data["crossing"] = (repeat_samples if repeat else crossing_samples)(log, stride * 16, 1 + (count * 3 + 99) // 100, **({"laps": 15, "shift_route": pace_autosave is not None} if soak else {}))
    data["windows"] = 60 if soak else 12 if repeat else 6
    if repeat:
        data["container_errors"] = log.count("not a container")
        if route.local_hoppers:
            data.update(hopper_results(log, count, 900 if soak else 120))
    data["review"] = bool(data.get("hopper_failed") or not data["alive"] or data["joined"] != count or data["lost"] or data["playing"] != count
            or data["entries"] != count + expected_cuts
            or data["log_errors"] or b"Bot shutdown" in console
            or (crossing and not data["crossing"]["valid"])
            or (study is not None and len(data["reconnect_ms"]) != data["entries"] - count)
            or re.search("OutOfMemoryError|Exception caught in connection|Failed to save", log)
            or data.get("mismatch", [0]) != [0] or len(windows) != data["windows"])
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
