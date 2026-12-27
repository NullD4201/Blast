"""Run only on disposable loopback servers. Requires the same fixtures as bench/load."""
import argparse
from pathlib import Path
import queue
import re
import shutil
import subprocess
import threading
import time

ROOT = Path("run/stage15-2")
SEED = Path("run/bench/api-gated")


def launch(jar, folder, step, commands):
    lines = queue.Queue()
    with (folder / f"{step}.txt").open("wb") as log, subprocess.Popen(
        ["java", "-Xms1G", "-Xmx6G", "-Dblast.test.poi=true", "-jar", str(jar), "nogui"],
        cwd=folder, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT
    ) as proc:
        def read():
            for line in proc.stdout:
                log.write(line)
                log.flush()
                lines.put(line)
            lines.put(None)

        def wait_for(marker):
            end = time.monotonic() + 120
            while time.monotonic() < end:
                line = lines.get(timeout=max(1, end - time.monotonic()))
                if line is None:
                    raise RuntimeError("Unexpected server exit")
                if marker in line:
                    return line
            raise TimeoutError(marker)

        reader = threading.Thread(target=read, daemon=True)
        reader.start()
        passed = True
        try:
            wait_for(b"Done (")
            for command in commands:
                proc.stdin.write(f"poiprobe {command}\n".encode())
                proc.stdin.flush()
                result = wait_for(b"POITEST ")
                print(result.decode("ascii", "replace").strip(), flush=True)
                passed &= f"POITEST PASS {command} ".encode() in result
        finally:
            if proc.poll() is None:
                try:
                    proc.stdin.write(b"stop\n")
                    proc.stdin.flush()
                    proc.wait(timeout=90)
                except (BrokenPipeError, subprocess.TimeoutExpired):
                    proc.kill()
                    proc.wait()
            reader.join()
    output = re.sub(rb"\x1b\[[\d;]*m", b"", (folder / f"{step}.txt").read_bytes())
    errors = re.findall(rb"POI data mismatch|Failed to save|OutOfMemoryError| ERROR\]|/ERROR\]", output)
    print(step, "errors", len(errors), "exit", proc.returncode, flush=True)
    return passed and not errors and proc.returncode == 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("jar", type=Path)
    parser.add_argument("name")
    parser.add_argument("--saved", action="store_true")
    args = parser.parse_args()
    if not re.fullmatch("[a-zA-Z0-9-]+", args.name):
        parser.error("Invalid run name")
    jar = args.jar.resolve(strict=True)
    folder = ROOT / args.name
    folder.mkdir(parents=True, exist_ok=False)
    shutil.copy2(SEED / "eula.txt", folder)
    shutil.copytree(SEED / "libraries", folder / "libraries")
    (folder / "plugins").mkdir()
    shutil.copy2(ROOT / "poiprobe.jar", folder / "plugins")
    if args.saved:
        shutil.copytree(Path("run/stage15/newS60-1/world"), folder / "world",
                        ignore=shutil.ignore_patterns("players", "session.lock"))
    (folder / "server.properties").write_text(
        "server-ip=127.0.0.1\nserver-port=29716\nonline-mode=false\nlevel-seed=20261222\n"
        "enable-rcon=false\nenable-query=false\nspawn-protection=0\n", encoding="ascii")
    ok = launch(jar, folder, "write", ["cycle", "frame", "nested", "deferred"])
    ok &= launch(jar, folder, "restart", ["reload"])
    raise SystemExit(0 if ok else 1)
