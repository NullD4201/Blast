"""30-second census of hub 80's region and server-wide entity event deltas."""
import csv
import json
import re
from collections import Counter
from cluster_report import export
from run import ENTITY_PROFILE, FOCUS_PROFILE, OWNERSHIP_PROFILE, SAVE_PROFILE
from topology_report import topology


def snapshots(log):
    census, totals = {}, {}
    for kind, n, payload in re.findall(r"\b(CENSUS|LIFECYCLE) (\d+) ([^\r\n]+)", log):
        n = int(n)
        if n < 60:
            continue
        target = census if kind == "CENSUS" else totals
        if n in target:
            raise ValueError(f"Duplicate {kind} {n}")
        parts = payload.split()
        if kind == "CENSUS":
            size, chunks, ticking = map(int, parts[:3])
            parts = parts[3:]
        counts = Counter()
        for token in parts:
            key, value = token.split("=")
            if key in counts or not value.isdecimal():
                raise ValueError(token)
            counts[key] = int(value)
        if kind == "CENSUS":
            if counts.total() != size or not 0 <= ticking <= chunks:
                raise ValueError(f"Invalid census at {n}")
            census[n] = size, chunks, ticking, counts
        else:
            totals[n] = counts
    if set(census) != set(totals) or set(census) != set(range(60, 181, 6)):
        raise ValueError("Incomplete entity measurements")
    for n in sorted(census):
        events = totals[n] if n == 60 else totals[n] - totals[n-6]
        if n > 60 and not totals[n-6] <= totals[n]:
            raise ValueError("Event counter decreased")
        yield n, *census[n], events


def fixed_checks(log, light):
    samples = range(60, 181, 6)
    if any(light.get(n) != (18000, "false") for n in samples):
        raise ValueError("Expected a fixed midnight clock")
    seen = set()
    for record in re.findall(r"FIXED_MOBS (\d+) (\d+) (\d+) (\d+) (\d+)", log):
        n, hub, valid, ticking, advanced = map(int, record)
        if n < 60:
            continue
        if (n, hub) in seen or (valid, ticking, advanced) != (20, 20, 20):
            raise ValueError(f"Invalid fixed mobs {record}")
        seen.add((n, hub))
    if seen != {(n, h) for n in samples for h in range(55, 75)}:
        raise ValueError("Missing fixed mob checks")
    return len(seen)


def check_grid(log, grid):
    samples = re.findall(r"OWNERSHIP (\d+) (\d+) (true|false)", log)
    if (type(grid) is not int or grid not in (1, 2) or
            sorted((int(n), int(g), flag) for n, g, flag in samples if 60 <= int(n) <= 180)
            != [(n, grid, "true") for n in range(60, 181, 6)]):
        raise ValueError("Missing or inconsistent ownership observations")


def save_samples(row, series, log, enabled):
    if type(enabled) is not bool or row["grid"] != 1:
        raise ValueError("Invalid autosave trial")
    points = {}
    for n, flag, values in re.findall(r"SAVES (\d+) (true|false) true true 1200 ((?:\d+ ){6}\d+)(?!\d)", log):
        n = int(n)
        if not 60 <= n <= 180:
            continue
        if n in points or flag != str(enabled).lower():
            raise ValueError("Inconsistent autosave settings")
        points[n] = list(map(int, values.split()))
    if set(points) != set(range(60, 181)):
        raise ValueError("Incomplete autosave observations")
    keys = "calls inspected saved deferred overdue elapsed_ns".split()
    row["pace_autosave"] = enabled
    for p in series:
        n = p["sample"]
        delta = [a-b for a, b in zip(points[n], points[n-1])]
        if min(delta) < 0:
            raise ValueError("Autosave counters decreased")
        p.update({"save_"+k: v for k, v in zip(keys, delta)})
    for k in keys:
        row["save_"+k] = sum(p["save_"+k] for p in series)
    if not row["save_saved"] or (not enabled and row["save_deferred"]):
        raise ValueError("Unexpected autosave activity")
    row["save_peak_5s"] = max(p["save_saved"] for p in series)
    row["save_elapsed_peak_ms"] = round(max(p["save_elapsed_ns"] for p in series)/1e6, 3)


def report(root):
    ownership = root in (OWNERSHIP_PROFILE, SAVE_PROFILE)
    details, changes = [], []

    def entities(row, series, log, folder):
        engine = json.loads((folder / "engine.json").read_text())
        if engine["split_gaps"] is not ownership or (not ownership and engine.get("ownership_grid") is not None):
            raise ValueError("Mixed ownership flags")
        if not engine.get("census") or engine.get("dense_ticks") is not None or any(
                engine[k] for k in ("fast_caps", "fast_goals")):
            raise ValueError("Mixed entity settings")
        topology(row, series, log, folder)
        row["prune_despawn"] = engine.get("prune_despawn", False)
        row["omit_zombie_wave"] = engine.get("omit_zombie_wave", False)
        light = {int(n): (int(clock), bright) for n, clock, bright in
                 re.findall(r"DAYLIGHT (\d+) (-?\d+) (true|false)", log)}
        if "omit_zombie_wave" in engine and not set(range(60,181,6)) <= light.keys():
            raise ValueError("Incomplete daylight observations")
        profile = (folder / "profile.txt").read_text(encoding="utf-8-sig")
        fixed = ownership or root == FOCUS_PROFILE
        if ownership:
            if engine.get("focus_ticks") is not False:
                raise ValueError("Ownership trials require focus ticks off")
            row["grid"] = engine.get("ownership_grid")
            check_grid(log, row["grid"])
            if root == SAVE_PROFILE:
                save_samples(row, series, log, engine.get("pace_autosave"))
            elif engine.get("pace_autosave") is not None:
                raise ValueError("Mixed save profiles")
        if fixed:
            if (type(engine.get("focus_ticks")) is not bool or row["prune_despawn"]
                    or row["omit_zombie_wave"]):
                raise ValueError("Mixed focus flags")
            row["focus_ticks"] = engine["focus_ticks"]
            row["fixed_checks"] = fixed_checks(log, light)
            for k, name in (("biome", "BiomeManager.getBiome"), ("noise", "Level.getNoiseBiome"),
                            ("spawn_pos", "NaturalSpawner.spawnCategoryForPosition"),
                            ("spawn_pick", "NaturalSpawner.getRandomSpawnMobAt"),
                            ("spawn_list", "ChunkGenerator.getMobsAt"),
                            ("tempt", "TemptGoal.canUse"), ("remove_block", "RemoveBlockGoal.canUse"),
                            ("goal_flags", "GoalSelector.goalCanBeReplacedForAllFlags")):
                m = re.search(rf"^{re.escape(name)} (\d+) (\d+)$", profile, re.M)
                row[k+"_samples"] = sum(map(int, m.groups())) if m else 0
        for k, name in (("ai", "Mob.serverAiStep"), ("goal", "GoalSelector.tick"),
                        ("path", "PathFinder.findPath"), ("navigate", "PathNavigation.tick"),
                        ("collide", "Entity.collide"), ("push", "LivingEntity.pushEntities"),
                        ("despawn", "Mob.checkDespawn"), ("nearest", "EntityGetter.getNearestPlayer"),
                        ("zombie", "Zombie.tick"), ("item", "ItemEntity.tick")):
            m = re.search(rf"^{re.escape(name)} (\d+) (\d+)$", profile, re.M)
            row[k+"_first"], row[k+"_last"] = map(int, m.groups()) if m else (0, 0)
        anchor = {int(n): int(count) for n, count in re.findall(r"HUB (\d+) 80 \d+ (\d+)", log)}
        commands = 0
        for n, size, chunks, ticking, counts, events in snapshots(log):
            if anchor[n] != size:
                raise ValueError(f"Hub 80 count mismatch at {n}")
            for key, count in sorted(counts.items()):
                kind, reason, state = key.split("/")
                details.append((folder.name, n, size, chunks, ticking, kind, reason, state, count,
                                *light.get(n, ("", ""))))
            if n > 60:
                commands += events["spawn:ZOMBIE:COMMAND"]
                for key, count in sorted(events.items()):
                    action, kind, reason = key.split(":")
                    changes.append((folder.name, n, action, kind, reason, count))
        row["command_zombies"] = commands
        if commands != (0 if fixed or row["omit_zombie_wave"] else 1200):
            raise ValueError(f"Check zombie wave count for {folder.name}: {commands}")

    export(root, entities)
    for name, header, rows in (
            ("entities", "label sample total chunks ticking_chunks type reason state count clock bright", details),
            ("events", "label sample action type reason count", changes)):
        with (root / "report" / (name + ".csv")).open("w", newline="") as stream:
            writer = csv.writer(stream, lineterminator="\n")
            writer.writerow(header.split())
            writer.writerows(rows)


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--focus", action="store_true")
    group.add_argument("--ownership", action="store_true")
    group.add_argument("--saves", action="store_true")
    args = parser.parse_args()
    report(SAVE_PROFILE if args.saves else OWNERSHIP_PROFILE if args.ownership else
           FOCUS_PROFILE if args.focus else ENTITY_PROFILE)
