"""Run after a stopped C/D matrix case, using the isolated NeoForge development client."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import uuid

import ctypes as ct

u = ct.WinDLL("user32")
u.GetThreadDesktop.restype = ct.c_void_p
desktop = ct.c_void_p(u.GetThreadDesktop(ct.windll.kernel32.GetCurrentThreadId()))
title = ct.create_unicode_buffer(256)
if (not u.GetUserObjectInformationW(desktop, 2, title, ct.sizeof(title), None)
        or not title.value.startswith("BlastTrial") or title.value != sys.argv[5]):
    raise RuntimeError("Separate desktop required")

jar = Path(sys.argv[1]).resolve(strict=True)
base = Path(os.environ.get("BLAST_MATRIX_ROOT", "run/stage13check")).resolve()
case, name = sys.argv[2:4]
if case not in ("B", "C", "D", "E", "F") or Path(name).name != name or name in ("", ".", ".."):
    raise ValueError(case)
directory = base / case / "server"
out = base / case / name
out.mkdir(exist_ok=False)
sys.stdout = sys.stderr = (out / "run.log").open("w", encoding="utf8", buffering=1)
print("Isolated desktop verified")
template = base / "client2"
port = {"B": 29302, "C": 29303, "D": 29304, "E": 29305, "F": 29306}[case]
serverlog = out / "server.log"


def start(folder, args, log):
    with log.open("wb") as stream:
        return subprocess.Popen(["java", *args], cwd=folder, stdin=subprocess.PIPE, stdout=stream,
                                stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW)


def launch(user):
    path = out / user
    if case in ("B", "F"):
        (path / "mods").mkdir(parents=True)
    else:
        shutil.copytree(directory / "mods", path / "mods")
    (path / "options.txt").write_text("version:0\nonboardAccessibility:false\nrenderDistance:4\nmaxFps:30\n"
                                      "pauseOnLostFocus:false\nsoundCategory_master:0.0\n")
    args = json.loads((template / "client.json").read_text())["args"]
    args[args.index("-cp") + 1] = (template / "cp.txt").read_text().strip()
    program = (template / "build/moddev/clientRunProgramArgs.txt").read_text().split("# User Supplied")[0]
    ident = uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + user).encode()).digest(), version=3)
    (path / "play.txt").write_text(program + f"""
--username
{user}
--uuid
{ident}
--width
640
--height
400
--quickPlayMultiplayer
127.0.0.1:{port}
""")
    args[-1] = "@play.txt"
    (path / "tmp").mkdir()
    return start(path, ["-Xmx3G", "-Djava.io.tmpdir=" + str(path / "tmp"), *args], out / (user + ".log"))


def cmd(command, delay=1):
    if command.startswith("0 ") or command.startswith("1 "):
        signal = out / ("Bot0" + command[0]) / "cmd.signal"
        signal.with_suffix(".tmp").write_text(command[2:])
        signal.with_suffix(".tmp").rename(signal)
    else:
        server.stdin.write((command + "\n").encode())
        server.stdin.flush()
    time.sleep(delay)


def contains(log, text):
    return text in log.read_text(encoding="utf8", errors="replace")


clients = {}
server = start(directory, ["-Xmx5G", "-XX:ActiveProcessorCount=8", "-jar", jar, "nogui"], serverlog)
try:
    for _ in range(150):
        if contains(serverlog, "Done ("):
            break
        if server.poll() is not None:
            raise RuntimeError(serverlog)
        time.sleep(1)
    else:
        raise TimeoutError(serverlog)
    for user in ("Bot00", "Bot01"):
        clients[user] = launch(user)
    for _ in range(140):
        if all(contains(out / (u + ".log"), "MATRIX READY") for u in clients):
            break
        if any(p.poll() is not None for p in clients.values()):
            raise RuntimeError(out)
        time.sleep(1)
    else:
        raise TimeoutError(out)
    window_pids = set()

    @ct.WINFUNCTYPE(ct.c_bool, ct.c_void_p, ct.c_void_p)
    def collect(hwnd, unused):
        pid = ct.c_ulong()
        u.GetWindowThreadProcessId(ct.c_void_p(hwnd), ct.byref(pid))
        window_pids.add(pid.value)
        return True

    u.EnumDesktopWindows(desktop, collect, None)
    if not all(p.pid in window_pids for p in clients.values()):
        raise RuntimeError("Missing client windows on isolated desktop")
    print("Both client windows on trial desktop")
    print("READY", case, name)
    cmd("list")
    if sys.argv[4] == "seed":
        cmd("0 minecraft:give @s diamond 77")
        cmd("1 minecraft:give Bot00 emerald 12")
        cmd("minecraft:give Bot00 ae2:quartz_block 3")
        cmd("minecraft:give Bot00 sophisticatedbackpacks:backpack 1")
        cmd("minecraft:tp Bot00 640.5 201 640.5", 3)
        cmd("execute as Bot00 at @s in minecraft:the_nether run minecraft:tp @s 80.5 100 80.5", 5)
        cmd("minecraft:data get entity Bot00 Dimension")
        cmd("execute as Bot00 at @s in minecraft:overworld run minecraft:tp @s 640.5 201 640.5", 5)
        if case == "D":
            cmd("lp user Bot00 permission set essentials.pay true", 2)
            cmd("eco set Bot00 100")
            cmd("eco set Bot01 10")
            cmd("0 pay Bot01 25", 3)
    if case == "D":
        cmd("essentials:balance Bot00")
        cmd("essentials:balance Bot01")
        cmd("lp user Bot00 permission check essentials.pay")
    for key in ["Inventory", "Pos", "Dimension"]:
        cmd("minecraft:data get entity Bot00 " + key)
    cmd("list")
    if sys.argv[4] in ("persist", "drive", "phone", "cut", "resume"):
        if case != "D":
            raise ValueError("Project features require the D clone")
        from features import exercise
        exercise(cmd, out, sys.argv[4])
    if case == "D" and sys.argv[4] == "seed":
        cmd("1 /pos1 641,200,641")
        cmd("1 /pos2 642,205,643")
        cmd("1 rg define matrix13 Bot01", 3)
        cmd("1 rg info matrix13")
        cmd("minecraft:fill 638 200 641 642 200 643 minecraft:stone")
        for z, block in [(641, "minecraft:gold_block"), (642, "ae2:quartz_block")]:
            cmd(f"minecraft:item replace entity Bot00 weapon.mainhand with {block} 12")
            for x in (639, 641):
                cmd(f"0 place {x} {z}", 2)
                cmd(f"execute if block {x} 201 {z} {block} run say PLACED_{x}_{z}")
                cmd(f"execute if block {x} 201 {z} minecraft:air run say EMPTY_{x}_{z}")
                if x == 641:
                    cmd(f"minecraft:setblock {x} 201 {z} {block}")
                cmd(f"0 break {x} {z}", 2)
                cmd(f"execute if block {x} 201 {z} {block} run say KEPT_{x}_{z}")
                cmd(f"execute if block {x} 201 {z} minecraft:air run say BROKEN_{x}_{z}")
        cmd("minecraft:item replace entity Bot00 weapon.mainhand with minecraft:emerald 12")
        cmd("minecraft:tp Bot01 640.5 201 640.5", 2)
        cmd("1 co lookup u:Bot00 t:5m r:10 a:block", 3)
    if sys.argv[4] == "extra":
        cmd("execute as Bot00 at @s in minecraft:the_nether run minecraft:tp @s 80.5 100 80.5", 6)
        cmd("minecraft:data get entity Bot00 Dimension")
        cmd("execute as Bot00 at @s in minecraft:overworld run minecraft:tp @s 640.5 201 640.5", 5)
        cmd("minecraft:data get entity Bot00 Dimension")
        cmd("minecraft:gamerule keep_inventory true")
        cmd("minecraft:gamerule immediate_respawn true")
        cmd("minecraft:spawnpoint Bot00 640 201 640")
        cmd("minecraft:kill Bot00", 5)
        cmd("minecraft:data get entity Bot00 Health")
        cmd("minecraft:data get entity Bot00 Inventory")
        cmd("minecraft:setblock 640 199 638 minecraft:chest")
        cmd("minecraft:setblock 639 199 638 minecraft:crafter[orientation=east_up]")
        cmd("minecraft:item replace block 639 199 638 container.0 with minecraft:oak_log 1")
        cmd("minecraft:setblock 638 199 638 minecraft:redstone_block", 3)
        cmd("minecraft:data get block 640 199 638")
        cmd("minecraft:data get block 639 199 638")
    if sys.argv[4] == "control":
        cmd("minecraft:gamemode creative Bot01")
        if case != "F":
            cmd("1 ignoreclaims")
        cmd("minecraft:tp Bot01 640.5 201 640.5", 3)
        for z, block in [(641, "minecraft:gold_block"), (642, "ae2:quartz_block")]:
            cmd(f"minecraft:item replace entity Bot01 weapon.mainhand with {block} 12")
            cmd(f"1 place 639 {z}", 2)
            cmd(f"execute if block 639 201 {z} {block} run say ADMIN_PLACED_{z}")
            cmd(f"1 break 639 {z}", 2)
            cmd(f"execute if block 639 201 {z} minecraft:air run say ADMIN_BROKEN_{z}")
            cmd(f"1 place 639 {z}", 2)
            cmd(f"execute if block 639 201 {z} {block} run say BEFORE_ROLLBACK_{z}")
        cmd("1 co lookup u:Bot01 t:2m r:8 a:block", 4)
        cmd("1 co rollback u:Bot01 t:2m r:8 a:block", 7)
        for z in [641, 642]:
            cmd(f"execute if block 639 201 {z} minecraft:air run say AFTER_ROLLBACK_{z}")
        if case != "F":
            cmd("1 ignoreclaims")
    if sys.argv[4] in ("bag", "final", "rollback"):
        for z, block in [(641, "minecraft:gold_block"), (642, "ae2:quartz_block")]:
            for expected in ("minecraft:air", block):
                cmd(f"execute if block 639 201 {z} {expected} run say CHECK_OLD_{z}_{expected}")
    if sys.argv[4] == "snapshot" and case == "F":
        cmd("minecraft:tp Bot01 640.5 201 640.5", 3)
        cmd("minecraft:fill 638 200 640 638 200 643 grass_block")
        cmd("minecraft:fill 638 201 640 638 202 643 air")
        cmd("minecraft:gamemode creative Bot01")
        cmd("1 snapshotcheck")
        cmd("execute if block 638 201 640 barrel run say LIVE_BARREL")
        cmd("minecraft:setblock 638 201 641 short_grass")
        cmd("minecraft:item replace entity Bot01 weapon.offhand with gold_block 3")
        cmd("1 place 638 641 off", 2)
        cmd("execute if block 638 201 641 gold_block run say OFFHAND_GOLD")
        cmd("minecraft:item replace entity Bot01 weapon.mainhand with oak_door 2")
        cmd("1 place 638 643", 2)
        cmd("execute if block 638 201 643 oak_door[half=lower] if block 638 202 643 oak_door[half=upper] run say DOOR_BOTH")
        cmd("minecraft:gamemode survival Bot01")
        cmd("minecraft:item replace entity Bot01 weapon.mainhand with diamond_block 3")
        cmd("1 place 638 642", 2)
        cmd("execute if block 638 201 642 air run say CANCEL_AIR")
        cmd("execute if items entity Bot01 weapon.mainhand minecraft:diamond_block[count=3] run say CANCEL_STACK")
        cmd("minecraft:data get entity Bot01 SelectedItem")
    if sys.argv[4] == "mixed":
        if case == "F":
            cmd("forceload add 640 640", 3)
            cmd("minecraft:setblock 640 200 640 minecraft:diamond_block")
        cmd("minecraft:gamemode creative Bot01")
        cmd("minecraft:tp Bot01 640.5 201 640.5", 3)
        if case != "F":
            cmd("1 ignoreclaims")
        cmd("minecraft:fill 638 200 641 640 200 642 stone")
        cmd("minecraft:fill 639 201 641 639 201 642 air")
        materials = [(641, "minecraft:gold_block")]
        if case not in ("B", "F"):
            materials.append((642, "ae2:quartz_block"))
        for i in range(3):
            for z, block in materials:
                cmd(f"minecraft:setblock 639 201 {z} air")
                cmd(f"execute if block 639 201 {z} air run say START_{i}_{z}")
                cmd(f"minecraft:item replace entity Bot01 weapon.mainhand with {block} 12")
                for action, expected, marker in [("place", block, "SET"), ("break", "air", "BROKE"), ("place", block, "RESET")]:
                    cmd(f"1 {action} 639 {z}", 2)
                    cmd(f"execute if block 639 201 {z} {expected} run say {marker}_{i}_{z}")
            cmd("1 co lookup u:Bot01 t:25s r:8 a:block", 3)
            cmd("1 co rollback u:Bot01 t:25s r:8 a:block", 5)
            for z, block in materials:
                cmd(f"execute if block 639 201 {z} air run say REVERTED_{i}_{z}")
                cmd(f"execute if block 639 201 {z} {block} run say REMAINS_{i}_{z}")
        if case != "F":
            cmd("1 ignoreclaims")
    if sys.argv[4] == "rollback":
        if case != "F":
            cmd("1 ignoreclaims")
        cmd("minecraft:tp Bot01 640.5 201 640.5", 3)
        for i in range(3):
            cmd("minecraft:fill 638 200 639 641 200 639 stone")
            for x, block in [(639, "minecraft:gold_block"), (640, "ae2:quartz_block")]:
                cmd(f"minecraft:setblock {x} 201 639 minecraft:air")
                cmd(f"minecraft:item replace entity Bot01 weapon.mainhand with {block} 12")
                cmd(f"1 place {x} 639", 2)
                cmd(f"execute if block {x} 201 639 {block} run say SET_{i}_{x}")
            cmd("1 co lookup u:Bot01 t:15s r:5 a:+block", 3)
            cmd("1 co rollback u:Bot01 t:15s r:5 a:+block", 5)
            for x, block in [(639, "minecraft:gold_block"), (640, "ae2:quartz_block")]:
                cmd(f"execute if block {x} 201 639 air run say REVERTED_{i}_{x}")
                cmd(f"execute if block {x} 201 639 {block} run say REMAINS_{i}_{x}")
        if case != "F":
            cmd("1 ignoreclaims")
    if sys.argv[4] == "bag":
        cmd("minecraft:gamemode creative Bot00")
        for dim, x, y, z in [("overworld", 648, 200, 648), ("the_nether", 80, 99, 81)]:
            prefix = f"execute in minecraft:{dim} run minecraft:"
            cmd(prefix + f"fill {x} {y} {z} {x+3} {y+4} {z} obsidian")
            cmd(prefix + f"fill {x+1} {y+1} {z} {x+2} {y+3} {z} nether_portal[axis=x]")
        cmd("minecraft:tp Bot00 649.5 201 648.5", 7)
        cmd("minecraft:data get entity Bot00 Dimension")
        cmd("execute as Bot00 at @s if dimension minecraft:the_nether run minecraft:tp @s 80.5 100 80.5", 16)
        cmd("execute as Bot00 at @s if dimension minecraft:the_nether run minecraft:tp @s 81.5 100 81.5", 7)
        cmd("minecraft:data get entity Bot00 Dimension")
        cmd("execute as Bot00 at @s in minecraft:overworld run minecraft:tp @s 640.5 201 640.5", 4)
        cmd("minecraft:gamemode survival Bot00")
        cmd("0 openBag", 3)
        cmd("0 swapFirst", 2)
        cmd("0 menuState")
        cmd("minecraft:data get entity Bot00 Inventory")
    if sys.argv[4] == "final":
        cmd("0 openBag", 3)
        cmd("0 menuState")
        cmd("0 swapFirst", 2)
        cmd("0 menuState")
        cmd("0 closeMenu")
        cmd("minecraft:data get entity Bot00 Inventory")
        cmd("minecraft:data get block 640 199 638")
        cmd("minecraft:data get block 639 199 638")
        cmd("1 rg info matrix13")
    cmd("save-all flush", 4)
finally:
    for user in clients:
        (out / user / "close.signal").touch()
    for p in clients.values():
        try:
            p.wait(timeout=25)
        except subprocess.TimeoutExpired:
            p.terminate()
            p.wait()
        print("client exit", p.returncode)
    if server.poll() is None:
        try:
            server.communicate(b"stop\n", timeout=90)
        except subprocess.TimeoutExpired:
            server.kill()
            server.wait()
            raise
    print("server exit", server.returncode)
