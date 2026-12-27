"""Run only on a new, stopped, disposable D copy with CraftProbe installed."""
from pathlib import Path
import subprocess
import sys
import time

jar, root = (Path(p).resolve(strict=True) for p in sys.argv[1:])
server = root / "server"
if "server-ip=127.0.0.1" not in (server / "server.properties").read_text().splitlines():
    raise ValueError("Loopback required")
if not (server / "mods/craftprobe.jar").exists():
    raise ValueError("Missing CraftProbe")


def run(phase):
    path = root / (phase + ".log")
    with path.open("xb") as stream:
        proc = subprocess.Popen(["java", "-Xmx4G", "-XX:ActiveProcessorCount=8", "-jar", jar, "nogui"],
                                cwd=server, stdin=subprocess.PIPE, stdout=stream, stderr=subprocess.STDOUT)

        def command(line, wait=1):
            proc.stdin.write((line + "\n").encode())
            proc.stdin.flush()
            time.sleep(wait)

        try:
            for _ in range(120):
                if b"Done (" in path.read_bytes():
                    break
                if proc.poll() is not None:
                    raise RuntimeError(path)
                time.sleep(1)
            else:
                raise TimeoutError(path)
            command("minecraft:forceload add 1022 645 1025 645", 5)
            if phase == "make":
                for x, z, block in [(1022, 645, "creative_energy_cell"), (1023, 645, "drive"),
                                    (1024, 645, "pattern_provider"), (1025, 645, "molecular_assembler"),
                                    (1023, 646, "1k_crafting_storage")]:
                    command(f"minecraft:setblock {x} 201 {z} ae2:{block}")
                time.sleep(4)
                command("craftprobe prepare", 4)
                command("craftprobe seed", 3)
                command("craftprobe plan", 3)
                command("craftprobe submit", 8)
            command("craftprobe read")
            command("save-all flush", 3)
        finally:
            if proc.poll() is None:
                try:
                    proc.communicate(b"stop\n", timeout=90)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()
                    raise
        data = path.read_bytes()
        required = [b"CRAFT read active=true", b"CRAFT emerald=4 block=1"]
        if phase == "make":
            required += [b"CRAFT inserted=13", b"CRAFT submitted=true"]
        if proc.returncode or any(marker not in data for marker in required):
            raise RuntimeError(path)
        print(phase, "passed")


run("make")
run("restart")
