"""Run from repository root with JDK 25, Python 3.11+ and the local bench prerequisites."""
import hashlib
import json
import os
import shutil
import subprocess
import sys
import time
import uuid
import zipfile
from pathlib import Path

jar = Path(sys.argv[1]).resolve(strict=True)
root = Path(sys.argv[2]).resolve()
root.mkdir(exist_ok=False)
port = 29201
seed, restored = root / "seed", root / "restored"
cache = Path("run/bench/api-gated")
cp = Path("run/gen/cp.txt").read_text().strip()
bot = uuid.UUID(bytes=hashlib.md5(b"OfflinePlayer:Bot00").digest(), version=3)
plugins = seed / "plugins"
plugins.mkdir(parents=True)
if sys.argv[3:] not in ([], ["handoff"], ["autosave"], ["pressure"]):
    raise ValueError("Expected handoff, autosave, pressure or no mode")
handoff = sys.argv[3:] == ["handoff"]
pressure = sys.argv[3:] == ["pressure"]
autosave = pressure or sys.argv[3:] == ["autosave"]
if autosave:
    (seed / "config").mkdir()
    (seed / "config/paper-world-defaults.yml").write_text("_version: 31\nchunks:\n  auto-save-interval: 40\n")
subprocess.run(["javac", "-proc:none", "-encoding", "UTF-8", "-cp", cp, "-d", root,
                "bench/BlastBench.java", "bench/RecoveryClient.java"], check=True)
probes = [] if handoff else [("bench/api/lifecycle", "ApiLife"), ("bench/recovery", "RecoveryProbe")]
for src, name in probes:
    classes = root / name
    subprocess.run(["javac", "-proc:none", "--release", "25", "-encoding", "UTF-8", "@run/gate.args",
                    "-d", classes, *Path(src).rglob("*.java")], check=True)
    shutil.copy(Path(src) / "plugin.yml", classes)
    subprocess.run(["jar", "cf", plugins / (name + ".jar"), "-C", classes, "."], check=True)
shutil.copy(cache / "eula.txt", seed)
(seed / "whitelist.json").write_text(json.dumps([{"name": "Bot00", "uuid": str(bot)}]))
(seed / "server.properties").write_text(f"""server-ip=127.0.0.1
server-port={port}
online-mode=false
white-list=true
enforce-secure-profile=false
enable-query=false
enable-rcon=false
level-seed=1
generate-structures=false
gamemode=creative
difficulty=peaceful
allow-flight=true
view-distance=8
simulation-distance=10
max-players=2
pause-when-empty-seconds=-1
""")


def boot(directory, mode, expected):
    log = root / (mode + ".log")
    start = time.monotonic()
    with log.open("wb") as out:
        server = subprocess.Popen(["java", "-Xmx3G", "-XX:ActiveProcessorCount=8",
                                   *(["-Dblast.region.paceAutosave=true"] if autosave else []),
                                   *(["-Dblast.bench.traceAutosave=true", "-Dblast.bench.savePressure=true"] if pressure else []),
                                   "-Drecovery.mode=" + mode, "-jar", jar, "nogui"],
                                  cwd=directory, stdin=subprocess.PIPE, stdout=out, stderr=subprocess.STDOUT)
        try:
            while True:
                output = log.read_text(encoding="utf-8", errors="replace")
                if (handoff or "LIFE DONE" in output) and "Done (" in output:
                    break
                if server.poll() is not None or time.monotonic() - start > 150:
                    raise RuntimeError(log)
                time.sleep(0.2)
            print(mode, "ready", time.monotonic() - start)
            with (root / (mode + "-client.log")).open("wb") as client:
                client_args = ["-cp", str(root) + os.pathsep + cp, "RecoveryClient", str(port)]
                if handoff:
                    client_args.append("handoff")
                if pressure:
                    client_args.append("pressure")
                subprocess.run(["java", "--enable-native-access=ALL-UNNAMED", *client_args], check=True, timeout=100,
                               stdout=client, stderr=subprocess.STDOUT)
            print(mode, "client finished", time.monotonic() - start)
        finally:
            if server.poll() is None:
                try:
                    server.communicate(b"stop\n", timeout=90)
                except subprocess.TimeoutExpired:
                    server.kill()
                    server.wait()
                    raise
    output = log.read_text(encoding="utf-8", errors="replace")
    if handoff:
        joins = output.count("Bot00 joined the game")
        if (server.returncode or "Exception caught in connection" in output or "Bot00 is already" in output
                or not 6 <= joins < 12 or joins != output.count("Bot00 left the game")
                or output.count(f"Bot00 ({bot}) lost connection") + joins != 12):
            raise RuntimeError(log)
        print("PASS: six same-account rejoins,", 12 - joins, "closed before play")
        return
    if autosave and (output.count("SAVE QUEUE OK") != 1 or output.count("SAVE WINDOW OK") != 1):
        raise RuntimeError(log)
    if pressure and output.count("SAVE RESUMED") != 1:
        raise RuntimeError(log)
    if (server.returncode or output.count("LIFE ok") != expected or "LIFE FAIL" in output
            or output.count("RECOVERY OK " + mode) != 1):
        raise RuntimeError(log)
    print(mode, "clean exit", time.monotonic() - start, "LIFE", expected)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def manifest(directory):
    return {p.relative_to(directory): digest(p) if p.is_file() else None for p in directory.rglob("*")
            if p.relative_to(directory).parts[0] not in
            {"libraries", "logs", ".cache", ".paper", "YouerBackups"}}


shutil.copytree(cache / "libraries", seed / "libraries")
if handoff:
    boot(seed, "handoff", 0)
    sys.exit()
boot(seed, "seed", 8)
start = time.monotonic()
files = manifest(seed)
if not any(p.name == str(bot) + ".dat" for p in files):
    raise RuntimeError("Missing player data")
archive = root / "snapshot.zip"
with zipfile.ZipFile(archive, "x", zipfile.ZIP_DEFLATED) as z:
    for p in files:
        z.write(seed / p, p)
checksum = digest(archive)
print("snapshot", sum(v is not None for v in files.values()), "files", len(files), "entries", archive.stat().st_size, checksum, time.monotonic() - start)
start = time.monotonic()
shutil.copytree(cache / "libraries", restored / "libraries")
with zipfile.ZipFile(archive) as z:
    z.extractall(restored)
if manifest(restored) != files:
    raise RuntimeError("Restore mismatch")
print("restore + libraries + verify", time.monotonic() - start)
boot(restored, "verify", 9)
if manifest(seed) != files or digest(archive) != checksum:
    raise RuntimeError("Original changed")
print("PASS")
