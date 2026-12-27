"""Stage 15-1. Use only after verifying the CPU layout and stage 15 fixtures."""
import sys
from pathlib import Path
import psutil
from run import run

if __name__ == "__main__":
    if psutil.cpu_count() != 32:
        raise ValueError("Check CPU topology")
    jar = Path(sys.argv[1]).resolve(strict=True)
    for spec in sys.argv[2:]:
        layout, heap, tag, name = spec.split(":")
        run(jar, name, study=(layout, int(heap), tag))
