import unittest
import json
from tempfile import TemporaryDirectory
from pathlib import Path

from run import ROUTES, crossing_samples, fault_summary, hopper_results, repeat_samples, reconnect_ms, run, slow
from repeat_report import timing
from route_report import summarize
from crossing_report import link_times
from soak_report import instant, gc_rows, ground, farms, recovery


class GuardTests(unittest.TestCase):
    def test_profile_routing(self):
        from unittest.mock import patch
        from run import OWNERSHIP_PROFILE, SAVE_PROFILE
        for mode in (None, False, True):
            with TemporaryDirectory() as tmp:
                root = Path(tmp)
                jar = root / "sample.jar"
                jar.write_bytes(b"test")
                source = root / "gap896"
                (source / "world").mkdir(parents=True)
                (source / "complete").write_text("20261222")
                (root / "eula.txt").touch()
                target = OWNERSHIP_PROFILE if mode is None else SAVE_PROFILE
                with (patch("run.OWNERSHIP_PROFILE", root / OWNERSHIP_PROFILE),
                      patch("run.SAVE_PROFILE", root / SAVE_PROFILE), patch("run.CROSSING", root),
                      patch("run.SEED", root), patch("run.psutil.virtual_memory") as mem,
                      patch("run.shutil.disk_usage") as disk):
                    mem.return_value.available = disk.return_value.free = 64 * 2**30
                    with self.assertRaises(FileNotFoundError) as exc:
                        run(jar, "spreadT100-1", study=("wide", 8, "gap896path"), trace_hubs=True,
                            census=True, ownership_grid=1, split_gaps=True, focus_ticks=False, pace_autosave=mode)
                    self.assertIn("libraries", str(exc.exception))
                folder = root / target / "load/wide8-gap896path-spreadT100-1"
                self.assertIn("grid-exponent: 1", (folder / "config/paper-global.yml").read_text())
                self.assertIs(json.loads((folder / "engine.json").read_text())["pace_autosave"], mode)
                self.assertEqual((folder / "config/paper-world-defaults.yml").exists(), mode is not None)

    def test_save_counters(self):
        from entity_report import save_samples
        log = "\n".join(f"SAVES {i} true true true 1200 {i*5} {i*4} {i*3} {i} 0 {i*100} 90"
                        for i in range(60, 181))
        row = {"grid": 1}
        series = [{"sample": n} for n in range(61, 181)]
        save_samples(row, series, log, True)
        self.assertEqual((row["save_saved"], row["save_peak_5s"], row["save_deferred"]), (360, 3, 120))
        for bad in (log.split("\n",1)[1], log+"\n"+log, log.replace("1200 ", "6000 "),
                    log.replace("true", "false"), log.replace(" 900 720", " 0 720")):
            with self.assertRaises(ValueError):
                save_samples(row, series, bad, True)
        with self.assertRaisesRegex(ValueError, "Shifted autosave"):
            run(Path("unused"), "spreadT100-1", study=("wide",8,"townpath"), pace_autosave=True)

    def test_ownership_grid(self):
        from entity_report import check_grid
        log = "\n".join(f"OWNERSHIP {n} 1 true" for n in range(60, 181, 6))
        check_grid(log, 1)
        for bad in (log.split("\n", 1)[1], log+"\n"+log, log.replace("true", "false"), log.replace("1 true", "2 true")):
            with self.assertRaises(ValueError):
                check_grid(bad, 1)
        for grid, split, focus in ((3, True, False), (1, False, False), (1, True, True), (2, True, None)):
            with self.assertRaisesRegex(ValueError, "Ownership trials"):
                run(Path("unused"), "spreadT100-1", study=("wide", 8, "citypath"), trace_hubs=True,
                    census=True, ownership_grid=grid, split_gaps=split, focus_ticks=focus)

    def test_fixed_mob_evidence(self):
        from entity_report import fixed_checks
        light = {n:(18000, "false") for n in range(60,181,6)}
        log = "\n".join(f"FIXED_MOBS {n} {hub} 20 20 20" for n in light for hub in range(55,75))
        self.assertEqual(fixed_checks(log, light), 420)
        for bad in (log.split("\n",1)[1], log+"\n"+log, log.replace("20 20 20", "20 20 19")):
            with self.assertRaises(ValueError):
                fixed_checks(bad, light)
        with self.assertRaises(ValueError):
            fixed_checks(log, {**light, 120:(18001, "false")})

    def test_fixed_mob_isolation(self):
        for mode in (False, True):
            for args in ({}, dict(census=True, omit_zombie_wave=True),
                         dict(census=True, prune_despawn=True), dict(census=True, dense_ticks=False),
                         dict(census=True, fast_goals=True), dict(census=True, split_gaps=True)):
                with self.assertRaises(ValueError):
                    run(Path("unused"), "spreadT100-1", study=("wide", 8, "citypath"),
                        trace_hubs=True, focus_ticks=mode, **args)

    def test_entity_census(self):
        from entity_report import snapshots
        log = "\n".join(f"CENSUS {i} 3 10 7 minecraft:zombie/COMMAND/tick=3\n"
                        f"LIFECYCLE {i} spawn:ZOMBIE:COMMAND={i}" for i in range(60,181,6))
        points = list(snapshots(log))
        self.assertEqual(len(points), 21)
        self.assertEqual(points[1][-1]["spawn:ZOMBIE:COMMAND"], 6)
        for bad in (log.replace("tick=3", "tick=2"), log.replace("CENSUS 72", "MISSING"),
                    log.replace("COMMAND=72", "COMMAND=1"), log+"\n"+log):
            with self.assertRaises(ValueError):
                list(snapshots(bad))

    def test_entity_profile_isolation(self):
        for flags in (dict(omit_zombie_wave=True), dict(prune_despawn=True),
                      dict(census=True, omit_zombie_wave=True, prune_despawn=True)):
            with self.assertRaises(ValueError):
                run(Path("unused"), "spreadT100-1", study=("wide",8,"citypath"),
                    trace_hubs=True, **flags)
        for flags in (dict(dense_ticks=False), dict(split_gaps=True), dict(fast_goals=True)):
            with self.assertRaises(ValueError):
                run(Path("unused"), "spreadT100-1", study=("wide",8,"citypath"),
                    trace_hubs=True, census=True, **flags)

    def test_dense_tick_isolation(self):
        for enabled in (False, True):
            for layout, heap, tag, flags in (
                    ("wide", 8, "citypath", dict(split_gaps=True)),
                    ("wide", 8, "townpath", dict(fast_caps=True)),
                    ("wide", 8, "farpath", {}),
                    ("wide", 12, "middlepath", {}),
                    ("plain", 8, "gap896path", {})):
                with self.assertRaisesRegex(ValueError, "Dense tick"):
                    run(Path("unused"), "spreadT100-1", study=(layout, heap, tag),
                        trace_hubs=True, dense_ticks=enabled, **flags)

    def test_boundary_routes(self):
        from run import BOUNDARY_STRIDES, TERRAIN
        self.assertEqual(BOUNDARY_STRIDES, {704: 44, 768: 48, 832: 52, 896: 56})
        for blocks, stride in BOUNDARY_STRIDES.items():
            tag = f"gap{blocks}path"
            self.assertEqual(TERRAIN[stride], f"gap{blocks}")
            self.assertEqual(ROUTES[tag], ROUTES["towncompact"]._replace(stride=stride))
            with self.assertRaisesRegex(ValueError, "topology"):
                run(Path("unused"), "spreadT100-1", study=("wide", 8, tag))

    def test_experimental_options_require_hub_trace(self):
        for options in (dict(fast_caps=True), dict(fast_goals=True)):
            with self.assertRaisesRegex(ValueError, "require --trace-hubs"):
                run(Path("unused"), "spreadT100-1", study=("wide", 8, "citycompact"), **options)
        with self.assertRaisesRegex(ValueError, "multi-hub"):
            run(Path("unused"), "spreadT100-1", study=("wide", 8, "spreadload"), trace_hubs=True)

    def test_topology_routes(self):
        for name, stride in (("city",20), ("town",40), ("middle",60), ("far",80)):
            self.assertEqual(ROUTES[name + "path"], ROUTES["towncompact"]._replace(stride=stride))

        with self.assertRaisesRegex(ValueError, "topology"):
            run(Path("unused"), "spreadT100-1", study=("wide", 8, "townpath"))
        with self.assertRaisesRegex(ValueError, "topology"):
            run(Path("unused"), "spreadT100-1", study=("wide", 8, "towncompact"), trace_hubs=True, split_gaps=True)

    def test_worker_and_corridor_samples(self):
        from topology_report import topology
        log = "\n".join(f"WORKERS {i} 120 " + ",".join(["15"] * 12) for i in range(61,181))
        log += "\n" + "\n".join(f"PATHROW {i} {hub} {hub} CSE.." for i in range(72,181,12)
                                 for hub in (80,81))
        row = dict(spacing=64)
        series = [dict(sample=i, regions=2, largest=32) for i in range(61,181)]
        topology(row, series, log, None)
        self.assertEqual((row["cpu_cores"], row["paired"], series[-1]["left"]), (1.5,0,"CSE.."))
        for bad in (log.replace("WORKERS 61 ", "WORKERS 60 "), log.replace("CSE..", "CSE."),
                    log.replace("15,15", "-1,15"), log.rsplit("\n",1)[0]):
            with self.assertRaises(ValueError):
                topology(row, series, bad, None)

    def test_separation_before_next_teleport(self):
        from topology_report import topology
        log = "\n".join(f"WORKERS {i} 120 " + ",".join(["10"] * 12) for i in range(61,181))
        log += "\n" + "\n".join(f"PATHROW {i} {h} {h} CSEU." for i in range(66,181,6)
                                 for h in ([30,31,80,81] if i % 12 == 0 else [30,31]))
        log += "\n" + "\n".join(f"HUB {i} {h} {h if i % 12 == 11 else 1} 100 1 2"
                                 for i in range(61,181) for h in (30,31))
        with TemporaryDirectory() as tmp:
            folder = Path(tmp)
            (folder / "profile.txt").write_text("region_changes 15 10\n")
            (folder / "engine.json").write_text('{"split_gaps":true}')
            paths = [dict(traveller=0, lap=i, samples=[dict(n=11, left=1, right=2),
                                                       dict(n=12, left=1, right=1)]) for i in range(5,15)]
            (folder / "metrics.json").write_text(json.dumps(dict(crossing=dict(paths=paths))))
            row = dict(spacing=64)
            series = [dict(sample=i, regions=2, largest=32) for i in range(61,181)]
            topology(row, series, log, folder)
            self.assertEqual((row["separated_55s"], row["agree_55s"], row["separated_at_end"]), (10,10,0))
            self.assertEqual(series[-1]["crossing_left"], "CSEU.")
            with self.assertRaises(ValueError):
                topology(row, series, log.replace("PATHROW 66 30", "REMOVED"), folder)

    def test_hub_owners(self):
        from cluster_report import snapshots
        log = "\n".join(f"HUB {s} {h} {int(h == 89)} 100 60 43000000"
                        for s in range(60, 181) for h in range(30, 90))
        rows = list(snapshots(log))
        self.assertEqual(len(rows), 120)
        self.assertEqual(rows[0], dict(sample=61, regions=2, largest=59,
                                       entities=100, players=60, p95_ms=43))
        for bad in (log.rsplit("\n", 1)[0], log + "\nHUB 61 30 0 1 1 1"):
            with self.assertRaises(ValueError):
                list(snapshots(bad))

    def test_hub_pairs(self):
        for prefix, stride in (("city", 20), ("town", 40)):
            baseline = ROUTES["spreadload"]._replace(stride=stride)
            self.assertEqual(ROUTES[prefix + "hub"], baseline)
            self.assertEqual(ROUTES[prefix + "stagger"], baseline._replace(phases=True))
            self.assertEqual(ROUTES[prefix + "finehub"], baseline._replace(phases=True, grid=1))
            self.assertEqual(ROUTES[prefix + "hubfour"], baseline._replace(phases=True, simulation=4))
            self.assertEqual(ROUTES[prefix + "compact"], baseline._replace(phases=True, simulation=4, view=5))
            self.assertEqual(ROUTES[prefix + "compactthree"], baseline._replace(phases=True, simulation=3, view=5))
            self.assertEqual(ROUTES[prefix + "minview"], baseline._replace(phases=True, simulation=4, view=4))

    def test_hub_profile(self):
        from hub_report import add_profile
        with TemporaryDirectory() as tmp:
            profile = Path(tmp) / "profile.txt"
            row = dict(label="run1")
            add_profile(row, profile)
            self.assertEqual(row["samples_first"], "")
            profile.write_text("run1\nall 101 102\nNaturalSpawner.spawnForChunk 21 23\n")
            add_profile(row, profile)
            self.assertEqual((row["samples_first"], row["spawn_last"]), (101, 23))
            with self.assertRaises(ValueError):
                add_profile(dict(label="run2"), profile)

    def test_hub_thresholds(self):
        from hub_report import tick_pass
        row = dict(global_pass=57, busy_pass=57, global_p95_max=50, busy_p95_max=50,
                   review=False, slow=False)
        self.assertTrue(tick_pass(row))
        for key in row:
            bad = True if key in ("review", "slow") else 56 if key.endswith("pass") else 50.001
            self.assertFalse(tick_pass({**row, key: bad}))

    def test_plaza_coverage(self):
        from run import plaza_results
        log = "\n".join(f"PLAZA {n} 100 35" for n in range(1,181))
        self.assertTrue(plaza_results(log)[1])
        for bad in (log.replace("61 100", "61 99"), log + "\nPLAZA 1 100 35", log.split("\n", 1)[1]):
            self.assertFalse(plaza_results(bad)[1])

    def test_profile_pairs(self):
        for prefix in ("plaza", "spread"):
            base = ROUTES[prefix + "base"]
            self.assertEqual(base.simulation, 5)
            self.assertEqual(base._replace(monsters=48), ROUTES[prefix + "track"])
            self.assertEqual(base._replace(load_rate=16, concurrent=2), ROUTES[prefix + "load"])
            self.assertEqual(ROUTES[prefix + "load"]._replace(monsters=48), ROUTES[prefix + "tuned"])

    def test_recovery_after_last_gap(self):
        log = "\n".join(f"SETTLE {n} {int(n in (1,7))} 0 0" for n in range(1,61))
        self.assertEqual(recovery(log)["settle_s"], 8)
        self.assertEqual(recovery(log.replace("60 0 0 0", "60 0 0 1"))["settle_s"], ">60")
        with self.assertRaises(ValueError):
            recovery(log.split("\n", 1)[1])

    def test_soak_boundaries(self):
        start, end = (instant(f"2026-12-28T00:{m}:00Z") for m in ("00", "10"))
        log = "\n".join(f"[2026-12-28T09:{m}:00.000+0900][info][gc] GC(1) Pause Young 456M->123M(1024M) 1.25ms"
                        for m in ("00", "10"))
        self.assertEqual(gc_rows(log, start, end), [(0, 456, 123, 1.25)])
        rows = "\n".join(f"GROUND {i} 600 1 1 1 0 2 1" for i in range(100))
        self.assertEqual(ground(rows)["stationary_end_partial"], 60)
        with self.assertRaises(ValueError):
            ground(rows + "\n" + rows)

    def test_farm_coverage(self):
        log = "\n".join(f"FARM {d} {n} 100 16 0 64 {(n-1)%2}" for d in (1,4) for n in range(60,181))
        self.assertEqual([r["lamp_ok"] for r in farms(log, "test")], [120,120])
        self.assertFalse(list(farms(log.replace("FARM 4 61 ", "missing "), "test"))[1]["complete"])

    def test_fault_correlation(self):
        cuts = b"BENCH_CUT 1133 2026-12-25T10:00:01.250Z"
        faults = "\n".join(f"BENCH_FAULT {port} 2026-12-25T10:00:{time}Z java.io.IOException"
                           for port, time in [(1133, "01.251"), (1134, "01.251"), (1133, "03.251"), (1133, "01.249")])
        self.assertEqual(fault_summary(cuts, faults), dict(cuts=1, faults=4, matches=[["java.io.IOException", 1.0]]))

    def test_dense_controls(self):
        for name in ("city", "town", "far"):
            base = ROUTES[name + "fin"]
            self.assertEqual(base._replace(disconnect="close"), ROUTES[name + "close"])
            self.assertEqual(base._replace(early=True), ROUTES[name + "early"])
            self.assertEqual(base._replace(phases=True), ROUTES[name + "phase"])
            self.assertEqual(base._replace(early=True, phases=True), ROUTES[name + "dual"])

    def test_hopper_coverage(self):
        for count, first, last in [(25, 19, 22), (50, 38, 44), (60, 45, 53), (100, 75, 89)]:
            lines = [f"HOPPER_OK {s} {i}" for s in range(7, 120, 10) for i in range(first, last+1)]
            self.assertFalse(hopper_results("\n".join(reversed(lines)), count)["hopper_failed"])
            for bad in [lines[:-1], lines[:-1] + lines[:1], lines + ["not a container"]]:
                self.assertTrue(hopper_results("\n".join(bad), count)["hopper_failed"])

    def test_scheduling_overlap(self):
        ticks = [dict(end=end, work=1000000, late=late, intermediate=0, periods=periods)
                 for end, late, periods in [(11000000, 10000000, 1), (90000000, 9999999, 1),
                                            (160000000, 55000000, 2)]]
        stats = timing(ticks, [(1, 10), (9999999, 12000000), (159000000, 161000000)])
        self.assertEqual((stats["late10"], stats["gc_overlap"], stats["missed"]), (2, 1, 1))
        with self.assertRaises(ValueError):
            timing([], [])

    def test_reverse_and_return(self):
        for gap in (320, 640, 1280):
            lines = []
            shifted = []
            for bot in range(3):
                for i in range(24):
                    n = i % 12
                    x = gap + (100*n if i < 12 else 640-100*n) if n < 7 else 8
                    z = 2*gap+6+bot if n < 7 else bot
                    lines.append(f"CROSS tZ x={x} z={z} region=1 left=1 right=2 traveller={bot} sample={i+1}")
                    sx = 2*gap+640-x if n < 7 else 8
                    shifted.append(f"CROSS tZ x={sx+16} z={z+16} region=1 left=1 right=2 traveller={bot} sample={i+1}")
            log = "\n".join(lines)
            self.assertTrue(repeat_samples("\n".join(shifted), gap, 2, shift_route=True)["valid"])
            self.assertFalse(repeat_samples(log, gap, 2, shift_route=True)["valid"])
            self.assertTrue(repeat_samples(log, gap, 2)["valid"])
            for bad in (log + "\n" + lines[-1], "\n".join(lines[:-5]), log.replace("traveller=1", "other"),
                        log.replace(f"x={gap+40} ", "x=8 ")):
                self.assertFalse(repeat_samples(bad, gap, 2)["valid"])

    def test_split_needs_distinct_hub_observations(self):
        points = [dict(seconds=5, left=1, right=2), dict(seconds=20, left=3, right=3)]
        events = [dict(time_ms=t, action=action, source=a, target=b)
                  for t, action, a, b in [(5100, "merge", 1, 3), (15000, "merge", 2, 3),
                                          (16000, "split", 5, 6), (54000, "split", 3, 7),
                                          (54000, "split", 3, 8)]]
        self.assertEqual(link_times(points, events), (15000, ""))
        points.append(dict(seconds=55, left=7, right=8))
        self.assertEqual(link_times(points, events), (15000, 54000))

    def test_crossing_requires_progress_and_return(self):
        def position(x, z):
            return f"CROSS 2026-12-27T10:00:00Z x={x} z={z} region=0 left=1 right=2\n"
        path = "".join(position(640 + x, 1286) for x in range(0, 601, 100))
        returned = position(8, 0) * 4
        self.assertTrue(crossing_samples(path + returned, 640, 2)["valid"])
        for log in (path, "", position(640, 1286) * 7 + returned, path * 2):
            self.assertFalse(crossing_samples(log, 640, 2)["valid"])
        self.assertFalse(crossing_samples(path + returned, 640, 3)["valid"])

    def test_route_scope(self):
        for name in ("newS60-1", "savedT25-1", "denseT25-1", "spreadT10-1"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                run(Path("unused"), name, study=("wide", 24, "prepared"))
        self.assertEqual(ROUTES["fresh"].settings(), ROUTES["prepared"].settings())
        self.assertFalse(ROUTES["fresh"].prepared)
        self.assertTrue(ROUTES["prepared"].prepared)
        for left, right in (("steady", "apart"), ("fine", "fullview")):
            self.assertEqual(ROUTES[left]._replace(stride=80), ROUTES[right])
        self.assertEqual(ROUTES["adaptive"]._replace(stride=20), ROUTES["close"])

    def test_request_region_totals(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            data = dict(label="fixture", tps=20, view_fill=1, foot_fill=1, max_gc_ms=5,
                        full_gc=0, entries=28, playing=25, slow=False, review=False)
            data["busy"] = data["global"] = [[20, 20, 100]] * 12
            (folder / "metrics.json").write_text(json.dumps(data))
            waits = folder / "waits.csv"
            sample = ("phase,region,count,p50_ms,p95_ms,max_ms\n"
                      "load,1,100,10,40,60\nload,2,1,200,200,200\nload,all,101,10,42,200\n")
            waits.write_text(sample)
            result, _ = summarize(folder)
            self.assertEqual(result["busy_pass10"], 6)
            self.assertEqual(result["load_worst100"], 40)
            self.assertEqual(result["generate_count"], 0)
            waits.write_text(sample.replace("all,101", "all,110"))
            with self.assertRaises(ValueError):
                summarize(folder)

    def test_reconnect_timing(self):
        cut = b"[STDOUT]: CUT Bot21 fin 2026-12-27T06:43:05.583168200Z\n"
        back = b"[STDOUT]: BACK Bot21 2026-12-27T06:43:07.020538200Z\n"
        self.assertEqual(reconnect_ms(cut + back, "fin"), [1437])
        with self.assertRaises(ValueError):
            reconnect_ms(cut + back, "reset")
        for invalid in (cut, back, cut + cut, cut + back.replace(b"21", b"22")):
            with self.assertRaises(ValueError):
                reconnect_ms(invalid)

    def test_study_rejects_invalid_parameters_before_launch(self):
        for settings in (("wide", 128, "base"), ("cache", 16, "unknown"), ("bad", 16, "profile")):
            with self.subTest(settings=settings), self.assertRaises(ValueError):
                run(Path("unused"), "replayL60-1", study=settings)

    def test_three_consecutive(self):
        self.assertTrue(slow({"tps_by_10s": [20, 20, 20, 14.9, 14, 10]}))
        self.assertFalse(slow({"tps_by_10s": [14, 14, 15, 14, 14, 20]}))

    def test_scope_independent_of_bot_tps(self):
        for scope in ("busy", "global"):
            with self.subTest(scope=scope):
                readings = [[v, 10, 100] for v in [20, 20, 14, 16, 13, 16, 15, 14, 13, 16, 20, 20]]
                data = {"tps_by_10s": [20]*6, scope: readings}
                self.assertTrue(slow(data))
                readings[6][0] = 16
                self.assertFalse(slow(data))

    def test_reject_paths_and_invalid_modes_before_launch(self):
        for name in ("../world", "newI200-1", "verifyS10-1", "denseR10-1", "newT60-1"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                run(Path("unused"), name)
