"""Check placement fixtures and persisted rollback results after the matrix has stopped."""
import os
import re
import subprocess
import sys
import time
from pathlib import Path

base = Path(os.environ["BLAST_MATRIX_ROOT"]).resolve()
jar = Path(sys.argv[1]).resolve(strict=True)


def read(path):
    return path.read_text(encoding="utf8", errors="replace")


def stopped(folder):
    status = read(folder / "run.log")
    if ("Both client windows on trial desktop" not in status or status.count("client exit 0") != 2
            or "server exit 0" not in status or "/ERROR]" in read(folder / "server.log")):
        raise RuntimeError(folder)


def check_snapshot():
    folder = base / "F/snapshot"
    stopped(folder)
    log = read(folder / "server.log")
    expected = [
        "SNAP z=640 placed=BARREL old=CHEST hand=HAND cancelled=false chest=EMERALDx7",
        "SNAP z=641 placed=GOLD_BLOCK old=SHORT_GRASS hand=OFF_HAND cancelled=false",
        "SNAP z=643 placed=OAK_DOOR old=AIR hand=HAND cancelled=false multi=[201:AIR, 202:AIR]",
        "SNAP z=642 placed=DIAMOND_BLOCK old=AIR hand=HAND cancelled=true",
        "LIVE_BARREL", "OFFHAND_GOLD", "DOOR_BOTH", "CANCEL_AIR", "CANCEL_STACK",
    ]
    if log.count("SNAP z=") != 4 or any(log.count(marker) != 1 for marker in expected):
        raise RuntimeError(folder)
    print("Snapshot events and outcomes PASS")


def restart(case):
    if case not in ("B", "D", "E", "F"):
        raise ValueError(case)
    root = base / case
    stopped(root / ("probe" if case == "F" else "mixed"))
    directory = root / "server"
    if "server-ip=127.0.0.1" not in read(directory / "server.properties").splitlines():
        raise RuntimeError("Expected a loopback server")
    checks = {(639, 201, 641): "air"}
    if case in ("D", "E"):
        checks[639, 201, 642] = "air"
    if case == "F":
        check_snapshot()
        checks.update({(638, 201, 640): "barrel", (638, 201, 641): "gold_block",
                       (638, 201, 642): "air", (638, 201, 643): "oak_door[half=lower]",
                       (638, 202, 643): "oak_door[half=upper]"})
    log = root / "reload.log"
    with log.open("xb") as stream:
        proc = subprocess.Popen(["java", "-Xmx5G", "-XX:ActiveProcessorCount=8", "-jar", jar, "nogui"],
                                cwd=directory, stdin=subprocess.PIPE, stdout=stream, stderr=subprocess.STDOUT)
    try:
        for _ in range(180):
            if proc.poll() is not None:
                raise RuntimeError(log)
            if "Done (" in read(log):
                break
            time.sleep(1)
        else:
            raise TimeoutError(log)
        proc.stdin.write(b"forceload add 639 641\n")
        proc.stdin.flush()
        time.sleep(5)
        for (x, y, z), block in checks.items():
            proc.stdin.write(f"execute if block {x} {y} {z} minecraft:{block} run say SAVED_{x}_{y}_{z}\n".encode())
            proc.stdin.flush()
            time.sleep(0.5)
        proc.stdin.write(b"forceload remove 639 641\n")
        proc.stdin.flush()
        time.sleep(1)
    finally:
        if proc.poll() is None:
            try:
                proc.communicate(b"stop\n", timeout=100)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
                raise
    text = read(directory / "logs/latest.log")
    actual = {tuple(map(int, match)) for match in re.findall(r"SAVED_(\d+)_(\d+)_(\d+)", text)}
    print(case, "missing", checks.keys() - actual, "matched", len(actual), "exit", proc.returncode)
    if proc.returncode or actual != checks.keys() or "/ERROR]" in text or "Stopping server" not in text:
        raise RuntimeError(log)


for item in sys.argv[2:] or ("B", "F", "D", "E"):
    restart(item)
