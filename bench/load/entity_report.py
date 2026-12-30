"""30-second census of hub 80's region and server-wide entity event deltas."""
import csv
import json
import re
from collections import Counter
from cluster_report import export
from run import ENTITY_PROFILE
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


def report(root):
    details, changes = [], []

    def entities(row, series, log, folder):
        engine = json.loads((folder / "engine.json").read_text())
        if not engine.get("census") or engine.get("dense_ticks") is not None or any(
                engine[k] for k in ("fast_caps", "fast_goals", "split_gaps")):
            raise ValueError("Mixed entity settings")
        topology(row, series, log, folder)
        row["prune_despawn"] = engine.get("prune_despawn", False)
        row["omit_zombie_wave"] = engine.get("omit_zombie_wave", False)
        light = {int(n): (int(clock), bright) for n, clock, bright in
                 re.findall(r"DAYLIGHT (\d+) (-?\d+) (true|false)", log)}
        if "omit_zombie_wave" in engine and not set(range(60,181,6)) <= light.keys():
            raise ValueError("Incomplete daylight observations")
        profile = (folder / "profile.txt").read_text(encoding="utf-8-sig")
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
        if commands != (0 if row["omit_zombie_wave"] else 1200):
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
    report(ENTITY_PROFILE)
