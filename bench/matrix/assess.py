"""Summarize the controlled rollback comparison. A nonzero exit means a failed or missing check."""
import os
import re
import sys
from pathlib import Path

base = Path(os.environ.get("BLAST_MATRIX_ROOT", "run/stage13check"))
failed = False
for case in sys.argv[1:] or ("B", "D", "E", "F"):
    root = base / case / ("probe" if case == "F" else "mixed")
    process = (root / "run.log").read_text()
    server = (root / "server.log").read_text(encoding="utf8", errors="replace")
    client = (root / "Bot01.log").read_text(encoding="utf8", errors="replace")
    markers = set(re.findall(r"\b(?:START|SET|BROKE|RESET|REVERTED|REMAINS)_\d_64[12]\b", server))
    clean = ("Both client windows on trial desktop" in process and process.count("client exit 0") == 2
             and "server exit 0" in process)
    complete = client.count('Rollback completed for "Bot01"')
    print(case, "clean exits", clean, "reported rollbacks", complete)
    failed |= not clean or complete != 3
    for z in ([641, 642] if case in ("D", "E") else [641]):
        outcomes = []
        for i in range(3):
            observed = {m.split("_")[0] for m in markers if m.endswith(f"_{i}_{z}")}
            expected = {"START", "SET", "BROKE", "RESET"}
            if observed == expected | {"REVERTED"}:
                outcomes.append("pass")
            elif observed == expected | {"REMAINS"}:
                outcomes.append("block remains")
            else:
                outcomes.append("inconclusive")
        print("  z", z, outcomes)
        failed |= outcomes != ["pass"] * 3
    if case == "F":
        events = re.findall(r"PROBE placed=GOLD_BLOCK replaced=(\w+)", server)
        print("  placement events", events, "break events", server.count("PROBE broken=GOLD_BLOCK"))
        failed |= events != ["AIR"] * 6 or server.count("PROBE broken=GOLD_BLOCK") != 3
sys.exit(int(failed))
