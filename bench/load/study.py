"""Stage 15-1. Use only after verifying the CPU layout and stage 15 fixtures."""
import argparse
from pathlib import Path
import psutil
from run import run

if __name__ == "__main__":
    if psutil.cpu_count() != 32:
        raise ValueError("Check CPU topology")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--regression", action="store_true", help="Keep 15-2 runs separate from 15-1")
    parser.add_argument("--trace-hubs", action="store_true")
    parser.add_argument("--pace-autosave", action=argparse.BooleanOptionalAction, default=None)
    parser.add_argument("--ownership-grid", type=int, choices=(1, 2))
    parser.add_argument("--census", action="store_true")
    parser.add_argument("--omit-zombie-wave", action="store_true")
    parser.add_argument("--prune-despawn", action="store_true")
    parser.add_argument("--focus-ticks", action=argparse.BooleanOptionalAction, default=None)
    parser.add_argument("--dense-ticks", action=argparse.BooleanOptionalAction, default=None)
    parser.add_argument("--split-gaps", action="store_true")
    parser.add_argument("--fast-caps", action="store_true")
    parser.add_argument("--fast-goals", action="store_true")
    parser.add_argument("jar", type=Path)
    parser.add_argument("runs", nargs="+")
    args = parser.parse_args()
    root = Path("run/stage15-2/load" if args.regression else "run/stage15-1")
    jar = args.jar.resolve(strict=True)
    for spec in args.runs:
        layout, heap, tag, name = spec.split(":")
        run(jar, name, study=(layout, int(heap), tag), study_root=root, trace_hubs=args.trace_hubs,
            fast_caps=args.fast_caps, fast_goals=args.fast_goals, split_gaps=args.split_gaps,
            dense_ticks=args.dense_ticks, census=args.census, omit_zombie_wave=args.omit_zombie_wave,
            prune_despawn=args.prune_despawn, focus_ticks=args.focus_ticks, ownership_grid=args.ownership_grid,
            pace_autosave=args.pace_autosave)
