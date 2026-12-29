"""Build an isolated stage 15-3 world, without any bots or activity fixtures."""
from pathlib import Path
import re
import shutil
import subprocess
import argparse
import threading
import psutil
from run import SEED, FLAGS, ROUTE, TERRAIN, BOUNDARY_STRIDES

root = ROUTE
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("jar", type=Path)
parser.add_argument("--heap", type=int, choices=(12, 16), default=16, help="Preparation heap limit in GiB")
spacing = parser.add_mutually_exclusive_group()
spacing.add_argument("--separate", action="store_true")
spacing.add_argument("--middle", action="store_true")
spacing.add_argument("--close", action="store_true")
spacing.add_argument("--boundary", type=int, choices=BOUNDARY_STRIDES)
parser.add_argument("--crossing", action="store_true")
args = parser.parse_args()
if (args.close or args.middle or args.boundary) and not args.crossing:
    parser.error("--close/--middle/--boundary require --crossing")
if args.crossing:
    root = Path("run/stage15-4")
stride = 60 if args.middle else 20 if args.close else 80 if args.separate else 40
if args.boundary:
    stride = BOUNDARY_STRIDES[args.boundary]
folder = root / TERRAIN[stride]
jar = args.jar.resolve(strict=True)
if psutil.virtual_memory().available < (args.heap + 6) * 2**30 or shutil.disk_usage(".").free < 30 * 2**30:
    raise RuntimeError("Insufficient memory or disk")
folder.mkdir(parents=True, exist_ok=False)
shutil.copy2(SEED / "eula.txt", folder)
shutil.copytree(SEED / "libraries", folder / "libraries")
(folder / "plugins").mkdir()
shutil.copy2(root / "terrain.jar", folder / "plugins")
(folder / "server.properties").write_text(
    "server-ip=127.0.0.1\nserver-port=29718\nonline-mode=false\nlevel-seed=20261222\n"
    "pause-when-empty-seconds=-1\nview-distance=10\nsimulation-distance=10\ngamemode=creative\n")
ready = False
with (folder / "console.txt").open("wb") as log, subprocess.Popen(
    ["java", "-Xms1G", f"-Xmx{args.heap}G", "-XX:ActiveProcessorCount=24", *FLAGS,
     "-Dblast.bench.prepare=true", f"-Dblast.bench.stride={stride}",
     f"-Dblast.bench.crossing={str(args.crossing).lower()}",
     "-jar", str(jar), "nogui"], cwd=folder,
    stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT
) as proc:
    timer = threading.Timer(3600, proc.kill)
    timer.start()
    try:
        for line in proc.stdout:
            log.write(line)
            log.flush()
            line = re.sub(rb"\x1b\[[\d;]*m", b"", line)
            if b"Done (" in line:
                proc.stdin.write(b"prepareterrain\n")
                proc.stdin.flush()
            if b"TERRAIN " in line:
                print(line.strip(), flush=True)
            if b"TERRAIN ready " in line or b"TERRAIN failed " in line:
                ready = b"TERRAIN ready " in line
                proc.stdin.write(b"stop\n")
                proc.stdin.flush()
        status = proc.wait()
    finally:
        timer.cancel()
        if proc.poll() is None:
            proc.kill()
output = re.sub(rb"\x1b\[[\d;]*m", b"", (folder / "console.txt").read_bytes())
if not ready or status or re.search(rb" ERROR\]|/ERROR\]|Failed to save|OutOfMemoryError", output):
    raise RuntimeError("Inspect terrain/console.txt")
(folder / "complete").write_text("20261222\n")
