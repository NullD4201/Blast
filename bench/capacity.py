"""Run from the repo root with the local Blast bench libraries, classpath and JDK 25."""
import hashlib
import json
import re
import shutil
import subprocess
import sys
import time
import uuid
from pathlib import Path

jar = Path(sys.argv[1]).resolve(strict=True)
root = Path(sys.argv[2]).resolve()
limit = int(sys.argv[3])
if limit not in (2, 20):
    raise ValueError(limit)
port = int(sys.argv[4])
cache = Path("run/bench/api-gated")
cp = Path("run/gen/cp.txt").read_text().strip()
root.mkdir(exist_ok=False)
server = root / "server"
shutil.copytree(cache / "libraries", server / "libraries")
shutil.copy(cache / "eula.txt", server)
users = []
for i in range(limit + 1):
    name = f"Bot{i:02d}"
    ident = uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + name).encode()).digest(), version=3)
    users.append({"name": name, "uuid": str(ident)})
(server / "whitelist.json").write_text(json.dumps(users))
(server / "server.properties").write_text(f"""server-ip=127.0.0.1
server-port={port}
online-mode=false
enforce-secure-profile=false
white-list=true
enable-query=false
enable-rcon=false
level-seed=1
gamemode=creative
difficulty=peaceful
allow-flight=true
view-distance=6
simulation-distance=6
max-players={limit}
pause-when-empty-seconds=-1
""")


def test(phase):
    log = root / (phase + ".log")
    with log.open("wb") as stream:
        proc = subprocess.Popen(["java", "-Xmx4G", "-XX:ActiveProcessorCount=8", "-jar", jar, "nogui"],
                                cwd=server, stdin=subprocess.PIPE, stdout=stream, stderr=subprocess.STDOUT)
    try:
        for _ in range(600):
            if proc.poll() is not None:
                raise RuntimeError(log)
            if "Done (" in log.read_text(encoding="utf8", errors="replace"):
                break
            time.sleep(0.25)
        else:
            raise TimeoutError(log)
        client = root / (phase + "-client.log")
        with client.open("wb") as stream:
            result = subprocess.run(["java", "--enable-native-access=ALL-UNNAMED", "-cp", cp,
                                     "bench/CapacityClient.java", str(port), str(limit)],
                                    stdout=stream, stderr=subprocess.STDOUT, timeout=150)
        if result.returncode or f"CAPACITY PASS {limit}" not in client.read_text(encoding="utf8", errors="replace"):
            raise RuntimeError(client)
    finally:
        if proc.poll() is None:
            try:
                proc.communicate(b"stop\n", timeout=90)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
                raise
    text = (server / "logs/latest.log").read_text(encoding="utf8")
    joins = len(re.findall(r"Bot\d+ joined the game", text))
    leaves = len(re.findall(r"Bot\d+ left the game", text))
    full = text.count("lost connection: multiplayer.disconnect.server_full")
    print(phase, "limit", limit, "joined", joins, "left", leaves, "full", full, "exit", proc.returncode)
    if (proc.returncode or joins != limit + 4 or leaves != joins or full != 6
            or "/ERROR]" in text or "Stopping server" not in text):
        raise RuntimeError(log)


test("initial")
test("restart")
