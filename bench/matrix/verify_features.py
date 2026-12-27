"""Check D-clone evidence. Inputs: D path, then drive, cut, resume, phone, persist run names."""
from pathlib import Path
import re
import sys


def require(ok, what):
    if not ok:
        raise SystemExit("Missing or inconsistent evidence: " + what)


def read(path):
    return re.sub(r"\x1b\[[\d;]*m", "", path.read_text(encoding="utf8", errors="replace"))


root = Path(sys.argv[1])
drive, cut, resume, phone, persist = runs = sys.argv[2:]
require(len(set(runs)) == 5, "distinct runs")
logs = {}
for run, mode in zip(runs, ("drive", "cut", "resume", "phone", "persist")):
    path = root / run
    result = read(path / "run.log")
    require(f"READY D {run}" in result and "Both client windows on trial desktop" in result
            and result.count("client exit 0") == 2
            and "server exit 0" in result, run + " isolation and exits")
    server, a, b = logs[run] = [read(path / (name + ".log")) for name in ("server", "Bot00", "Bot01")]
    require("PROJECT ERROR" not in a + b, run + " actions")
    if mode == "persist":
        require("EDIT_BEFORE" not in server and "PHONE " not in a, "read-only recheck")
    require("$75" in server and "$35" in server, run + " balances")

server, a, b = logs[drive]
vehicles = set()
for i, log in enumerate((a, b)):
    samples = re.findall(r"^CAR (\d+) 2 ([\d.]+) (true|false) ", log, re.M)
    require(len(samples) == 2 and float(samples[0][1]) < 1024 < float(samples[1][1])
            and samples[1][2] == "true", "two riders across Z=1024")
    vehicles.update(s[0] for s in samples)
    positions = re.findall(rf"Bot0{i} has the following entity data: \[[\d.]+d, [\d.]+d, ([\d.]+)d\]", server)
    require(positions and float(positions[-1]) > 1024, "server position")
require(len(vehicles) == 1, "same vehicle")

empty = "BackpackContainer first=0 minecraft:air hotbar=12 minecraft:emerald"
full = "BackpackContainer first=12 minecraft:emerald hotbar=0 minecraft:air"
require(empty in logs[cut][1] and "Bot00 lost connection: matrix_disconnect" in logs[cut][0], "kick")
require(0 <= logs[resume][1].find(full) < logs[resume][1].find(empty), "bag after reconnect")

require("EDIT_BEFORE" in logs[phone][0], "stone before edit")
for name in (phone, persist):
    server, a, b = logs[name]
    require(all(k in server for k in ("EDIT_OK", "RESTORED_641", "RESTORED_642")), name + " server blocks")
    require(all("EDIT Block{minecraft:lapis_block}" in log for log in (a, b)), name + " client blocks")
    require("THREAD true" in b, name + " message history")
for i in (1, 2):
    numbers = [re.search(r"PHONE_NUMBER (\d+)", logs[name][i]) for name in (phone, persist)]
    require(all(numbers) and numbers[0][1] == numbers[1][1], "phone number after restart")
token = (root / "message.txt").read_text()
_, caller, receiver = logs[phone]
require(token and "incoming=" + token in receiver and "result=OK" in caller, "message delivery")
calls = [re.findall(r"^PHONE (\d+) (\w+) ", log, re.M) for log in (caller, receiver)]
require(calls[0] == calls[1] and len({i for i, _ in calls[0]}) == 1
        and [s for _, s in calls[0]] == ["RINGING", "ACTIVE", "ENDED"], "call state")
print("PASS: ride, bag reconnect, edit, rollback persistence, text and call signaling. Audio untested.")
