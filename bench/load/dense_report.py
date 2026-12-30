"""Stage 15-13. Inclusive JFR samples can overlap. Keep all 15-11/12 exports unchanged."""
import json
import re
from cluster_report import export
from run import DENSE_PROFILE
from topology_report import topology


def dense(row, series, log, folder):
    engine = json.loads((folder / "engine.json").read_text())
    if type(engine.get("dense_ticks")) is not bool or any(
            engine[k] for k in ("fast_caps", "fast_goals", "split_gaps")):
        raise ValueError("Missing or mixed dense tick settings")
    topology(row, series, log, folder)
    row["dense_ticks"] = engine["dense_ticks"]
    profile = (folder / "profile.txt").read_text(encoding="utf-8-sig")
    for key, method in (("ai", "Mob.serverAiStep"), ("collision", "Entity.collide"),
                        ("push", "LivingEntity.pushEntities"), ("chunk", "ServerChunkCache.tickChunks"),
                        ("random_tick", "ServerLevel.optimiseRandomTick"),
                        ("nearest", "NaturalSpawner.nearestPlayer"), ("biome", "BiomeManager.getBiome")):
        match = re.search(rf"^{re.escape(method)} (\d+) (\d+)$", profile, re.M)
        if not match:
            raise ValueError(f"Missing CPU samples for {method}")
        row[key + "_samples"] = sum(map(int, match.groups()))


if __name__ == "__main__":
    export(DENSE_PROFILE, dense)
