"""Local stage 13 matrix. Run once per fresh directory. Inspect logs for scenario results."""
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
case = sys.argv[3]
limit = int(sys.argv[4]) if len(sys.argv) > 4 else 20
if limit not in (2, 20):
    raise ValueError(limit)
if case not in ("A", "B", "C", "D"):
    raise ValueError(case)
plugins, mods = case in "BD", case in "CD"
candidate = Path("run/bench/c-a")
port = 29301 + "ABCD".index(case)
voice = port + 100
cp = Path("run/gen/cp.txt").read_text().strip()
manifest = Path("docs/stage12-recovery-5cf12b9b.md").read_text(encoding="utf8")
if hashlib.sha256(jar.read_bytes()).hexdigest() not in manifest:
    raise ValueError(jar)
root.mkdir(exist_ok=False)
directory = root / "server"
shutil.copytree(candidate / "libraries", directory / "libraries")
shutil.copy(candidate / "eula.txt", directory)
for group, use in (("plugins", plugins), ("mods", mods)):
    if not use:
        continue
    dest = directory / group
    dest.mkdir()
    files = list((candidate / group).glob("*.jar"))
    if len(files) != 16:
        raise ValueError(group)
    for f in files:
        if not any(line.startswith("| " + f.name + " |") and hashlib.sha256(f.read_bytes()).hexdigest() in line
                   for line in manifest.splitlines()):
            raise ValueError(f)
        shutil.copy(f, dest)
if plugins:
    for lib in ["Citizens/lib", "LuckPerms/libs"]:
        shutil.copytree(candidate / "plugins" / lib, directory / "plugins" / lib)
    for name, value in {"bStats/config.yml": "enabled: false", "faststats/config.properties": "enabled=false",
                        "FancyAnalytics/config.json": '{"disable_logging":true}'}.items():
        p = directory / "plugins" / name
        p.parent.mkdir(exist_ok=True)
        p.write_text(value + "\n")
if mods:
    (directory / "config").mkdir()
    (directory / "config/neovoice-server.properties").write_text(
        f"udpPort={voice}\nbindAddress=127.0.0.1\nvoiceHost=127.0.0.1\n")
users = [{"name": name, "uuid": str(uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + name).encode()).digest(),
                                              version=3))} for name in ["Bot00", "Bot01"]]
(directory / "whitelist.json").write_text(json.dumps(users))
(directory / "ops.json").write_text(json.dumps([dict(users[1], level=4, bypassesPlayerLimit=False)]))
(directory / "server.properties").write_text(f"""server-ip=127.0.0.1
server-port={port}
online-mode=false
white-list=true
enforce-secure-profile=false
enable-query=false
enable-rcon=false
level-seed=1
gamemode=creative
difficulty=peaceful
allow-flight=true
view-distance=8
simulation-distance=10
max-players={limit}
pause-when-empty-seconds=-1
""")


def wait_for(proc, log, text, timeout):
    end = time.monotonic() + timeout
    while time.monotonic() < end and proc.poll() is None:
        if text in log.read_text(encoding="utf8", errors="replace"):
            return True
        time.sleep(0.4)
    return False


def send(proc, line, delay=0.7):
    proc.stdin.write((line + "\n").encode())
    proc.stdin.flush()
    time.sleep(delay)


def run(phase):
    log = root / (phase + ".log")
    start = time.monotonic()
    with log.open("wb") as stream:
        proc = subprocess.Popen(["java", "-Xmx5G", "-XX:ActiveProcessorCount=8", "-Dneovoice.udpPort=" + str(voice),
                                 "-jar", jar, "nogui"], cwd=directory, stdin=subprocess.PIPE,
                                stdout=stream, stderr=subprocess.STDOUT)
    try:
        if not wait_for(proc, log, "Done (", 180):
            raise RuntimeError(log)
        print(case, phase, "ready", round(time.monotonic() - start, 2))
        if mods:
            rows = subprocess.check_output(["netstat", "-ano", "-p", "udp"]).decode(errors="replace").splitlines()
            binds = [r.strip() for r in rows if r.split() and r.split()[-1] == str(proc.pid)]
            print("UDP", binds)
            (root / (phase + ".udp")).write_text("\n".join(binds))
        if plugins:
            send(proc, "plugins")
        send(proc, "forceload add 640 640", 3)
        blocks = [(640, "minecraft:diamond_block")]
        if mods:
            blocks += [(641, "ae2:quartz_block"), (642, "biomesoplenty:fir_planks")]
        for x, block in blocks:
            if phase == "seed":
                send(proc, f"setblock {x} 200 640 {block}")
            send(proc, f"execute if block {x} 200 640 {block} run say CHECK_{x}")
        if phase == "seed":
            send(proc, "execute in minecraft:the_nether run forceload add 80 80", 3)
            send(proc, "execute in minecraft:the_nether run setblock 80 99 80 minecraft:emerald_block")
        send(proc, "execute in minecraft:the_nether if block 80 99 80 minecraft:emerald_block run say CHECK_NETHER")
        client_log = root / (phase + "-client.log")
        with client_log.open("wb") as stream:
            client = subprocess.Popen(["java", "--enable-native-access=ALL-UNNAMED", "-cp", cp,
                                       "bench/MatrixClient.java", str(port)], stdin=subprocess.PIPE,
                                      stdout=stream, stderr=subprocess.STDOUT)
        try:
            joined = wait_for(client, client_log, "JOINED", 45)
            print(case, phase, "joined", joined)
            if joined:
                send(proc, "list")
                if phase == "seed":
                    send(client, "0 minecraft:give @s diamond 77")
                    send(client, "1 minecraft:give Bot00 emerald 12")
                    send(proc, "minecraft:tp Bot00 640.5 201 640.5", 2)
                    send(proc, "execute positioned 640.5 201 640.5 if entity @a[name=Bot00,distance=..2] run say CHECK_MOVE")
                    if plugins:
                        send(proc, "lp user Bot00 permission set essentials.pay true", 2)
                        send(proc, "eco set Bot00 100")
                        send(proc, "eco set Bot01 10")
                        send(client, "0 pay Bot01 25", 3)
                for user in ["Bot00", "Bot01"]:
                    if plugins:
                        send(proc, "essentials:balance " + user)
                if plugins:
                    send(proc, "lp user Bot00 permission check essentials.pay")
                send(proc, "minecraft:data get entity Bot00 Inventory")
                send(proc, "minecraft:data get entity Bot00 Pos")
                send(proc, "list")
        finally:
            try:
                client.communicate(timeout=15)
            except subprocess.TimeoutExpired:
                client.kill()
                client.wait()
                raise
        time.sleep(2)
        send(proc, "save-all flush", 3)
    finally:
        if proc.poll() is None:
            try:
                proc.communicate(b"stop\n", timeout=100)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
                raise
    text = log.read_text(encoding="utf8", errors="replace")
    print(case, phase, "exit", proc.returncode, sorted(set(re.findall(r"CHECK_[A-Z0-9]+", text))))
    if not joined and not mods and limit == 20:
        raise RuntimeError(client_log)
    if proc.returncode or re.search(r"(?i)watchdog timeout|failed to save|thread failed main thread check|asynchronous .*!", text):
        raise RuntimeError(log)


run("seed")
run("verify")
