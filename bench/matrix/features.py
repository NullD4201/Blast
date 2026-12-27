"""Only for the disposable stage 13 D clone, with both synthetic clients."""
import re
import time


def exercise(cmd, out, mode):
    def both(action, delay=1):
        for i in (0, 1):
            cmd(f"{i} project {action}", delay)

    both("dismiss")
    if mode in ("cut", "resume"):
        if mode == "cut":
            cmd("minecraft:forceload add 634 640", 3)
            cmd("minecraft:fill 633 200 638 637 200 641 stone")
            for i in (0, 1):
                cmd(f"minecraft:ride Bot0{i} dismount")
                cmd(f"minecraft:tp Bot0{i} 636.5 201 640.5", 2)
            cmd("minecraft:forceload remove 634 640")
            cmd("minecraft:item replace entity Bot00 hotbar.2 with sophisticatedbackpacks:backpack")
            cmd("minecraft:item replace entity Bot00 hotbar.0 with minecraft:emerald 12")
        cmd("0 openBag", 3)
        cmd("0 menuState")
        cmd("0 swapFirst", 0.4)
        if mode == "cut":
            cmd("minecraft:kick Bot00 matrix_disconnect", 3)
        else:
            cmd("0 menuState")
            cmd("0 closeMenu")
            cmd("minecraft:data get entity Bot00 Inventory")
    if mode in ("persist", "phone"):
        cmd("minecraft:gamemode creative Bot01")
        cmd("minecraft:forceload add 634 640", 3)
        cmd("minecraft:fill 633 200 638 637 200 641 stone")
        for i in (0, 1):
            cmd(f"minecraft:tp Bot0{i} 636.5 201 640.5", 2)
        if mode != "persist":
            cmd("minecraft:setblock 634 201 640 stone")
            cmd("execute if block 634 201 640 stone run say EDIT_BEFORE")
            cmd("1 ignoreclaims")
            cmd("1 project edit", 2)
            cmd("1 ignoreclaims")
        both("block")
        cmd("execute if block 634 201 640 lapis_block run say EDIT_OK")
        for z in (641, 642):
            cmd(f"execute if block 639 201 {z} air run say RESTORED_{z}")
        if mode != "persist":
            for i in (0, 1):
                cmd(f"minecraft:item replace entity Bot0{i} weapon.mainhand with neophone:smartphone")
        cmd("minecraft:gamemode survival Bot01")
        both("dismiss")
        both("open", 2)
        if mode != "persist":
            both("activate", 2)
        both("device")
        peers = [re.findall(r"PHONE_NUMBER (\d+)", (out / f"Bot0{i}.log").read_text(
            encoding="utf8", errors="replace")) for i in (0, 1)]
        token = out.parent / "message.txt"
        if all(peers):
            peer = peers[1][-1]
            if mode != "persist":
                token.write_text(f"BLAST{time.time_ns()}")
                cmd(f"0 project text {peer} {token.read_text()}", 2)
                cmd(f"0 project dial {peer}", 2)
                both("state")
                cmd("1 project ANSWER", 2)
                both("state")
                cmd("0 project HANG_UP", 2)
                both("state")
            cmd(f"1 project thread {peers[0][-1]}", 2)
            cmd(f"1 project read {peers[0][-1]} {token.read_text()}")
            both("close")
        else:
            print("Missing device")
        cmd("minecraft:forceload remove 634 640")
    if mode == "drive":
        cmd("minecraft:gamemode creative Bot01")
        cmd("minecraft:forceload add 1050 1000 1062 1152", 3)
        cmd("minecraft:fill 1050 200 1000 1062 200 1152 stone")
        for i in (1, 0):
            cmd(f"minecraft:tp Bot0{i} {1057-i}.5 201 1016.5 0 0", 2)
        cmd('minecraft:item replace entity Bot01 weapon.mainhand with neotransit:automobile['
            'neotransit:automobile_data={prefab_id:"neotransit:city_tourer",frame:"neotransit:city_tourer",'
            'wheels:"neotransit:touring",engine:"neotransit:iron"}]')
        cmd("1 place 1056 1019", 3)
        for i in (1, 0):
            cmd(f"minecraft:item replace entity Bot0{i} weapon.mainhand with air")
            cmd(f"{i} project mount")
        both("car")
        cmd("1 project start")
        cmd("1 project go", 3)
        both("car")
        cmd("1 project stop")
        for i in (0, 1):
            cmd(f"minecraft:data get entity Bot0{i} Pos")
        cmd("minecraft:forceload remove 1050 1000 1062 1152")
