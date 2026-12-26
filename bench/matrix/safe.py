"""Copy the stopped, synthetic D case for a single-threaded comparison."""
from pathlib import Path
import shutil

base = Path("run/stage13check")
source = base / "D/server"
target = base / "E/server"
if "server exit 0" not in (base / "D/rollback/run.log").read_text():
    raise RuntimeError("Expected a stopped D case after the placement test")
shutil.copytree(source, target, ignore=shutil.ignore_patterns("logs", "crash-reports"))


def change(name, old, new):
    path = target / name
    text = path.read_text(encoding="utf8")
    if text.count(old) != 1:
        raise RuntimeError(name)
    path.write_text(text.replace(old, new), encoding="utf8")


change("server.properties", "server-port=29304", "server-port=29305")
change("config/neovoice-server.properties", "udpPort=29404", "udpPort=29405")
path = target / "blast-config/blast.yml"
text = path.read_text(encoding="utf8")
prefix, section = text.split("\nregion-threading:\n")
if "  enabled: true" not in section.split("  threads:")[0]:
    raise RuntimeError("Unexpected threading configuration")
path.write_text(prefix + "\nregion-threading:\n" + section.replace("  enabled: true", "  enabled: false", 1),
                encoding="utf8")
