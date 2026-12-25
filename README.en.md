<div align="center">

# Blast

**A multithreaded Minecraft server that runs NeoForge mods and Paper plugins together**

Minecraft 26.3 · NeoForge 26.3.0.119 · Java 25

[한국어](README.md) | **English**

</div>

> [!WARNING]
> Blast is in early development. There is no release jar yet, and real-world plugins and mods have only been tested for server startup and a few features ([test list](docs/compatibility-test-list.md), Korean).
> Do not use it on a production server.

## At a glance

```mermaid
flowchart TB
    MOD["NeoForge mods"] --> GATE
    PLUGIN["Paper · Bukkit · NMS plugins"] --> GATE
    API["Blast API"] --> GATE
    GATE["Compatibility gate<br/>serializes code that is not parallel-safe"] --> REGION

    subgraph CORE["Blast server"]
        REGION["Region threads<br/>tick parts of the world in parallel"]
        CHUNK["Chunk workers<br/>generate the nearest chunks first"]
        SEND["Chunk sending<br/>serialize once, share with everyone"]
        CHUNK --> REGION --> SEND
    end

    SEND --> PLAYER["Players"]
```

| Area | Typical hybrid server | Goal for Blast |
|---|---|---|
| Game tick | One thread handles every world | Worlds are split into regions ticked by several threads |
| Chunk generation | Uses some of the cores | Physical core count − 1 threads, nearest chunks first |
| Chunk sending | Serialized for each player | Serialized once and shared between players |
| Lighting | Fixed method | Choose between region threads and a separate thread |
| Existing plugins and mods | Run on the main thread | Serialized automatically |
| Events called off-thread | Throw an exception | Handled without errors |

## Progress

| Stage | Work | Status |
|:---:|---|:---:|
| 0 | Project setup, [baseline benchmarks](docs/benchmarks/2026-12-22-baseline.md) (Korean) | Done |
| 1 | Move to Blast; chunk generation, sending and lighting ([results](docs/benchmarks/2026-12-22-stage1.md), Korean) | Done |
| 2 | Region threading port ([results](docs/benchmarks/2026-12-22-stage2.md), Korean) | Done |
| 3 | Compatibility gate, Mixin control, off-thread events ([results](docs/benchmarks/2026-12-22-stage3.md), Korean) | Done |
| 4 | NMS custom mobs and GUIs, Blast API ([results](docs/benchmarks/2026-12-23-stage4.md), Korean) | Done |
| 5 | Real-world testing, optimization ([results and recommended JVM options](docs/benchmarks/2026-12-24-stage5-performance.md), Korean), release | In progress |

## Blast API

These features are available without using NMS. See the [API guide](docs/api/blast-api.md) (Korean) and the [examples](examples).

| API | Purpose |
|---|---|
| `PlayerView` | Show different blocks, outlines, names and equipment to each player, hide entities, add holograms |
| `MobAI` | Change mob goals, brains and pathfinding |
| `DamagePipeline` | Change values at each step of damage calculation |
| `EventCause` | Find out who caused an event, and with what |
| `RegionTasks`, `RegionInfo` | Run work on the region that owns a location or entity, and inspect regions |
| `ChunkAccess`, `BlockBatch` | Load chunks asynchronously, change blocks in bulk |
| `ModBridge` | Use mod items, blocks and energy from plugins |
| `Menus`, `EventFlow`, `CustomMobs` | Build menus, event subscriptions and custom mobs with little code |
| `blast-mixin-api` | Control other mods' Mixins and write region-safe code |

## Repository layout

```text
Blast
├─ patches/          Patches applied to the Minecraft sources
├─ src/main/         NeoForge, Bukkit, Paper and Blast code
├─ blast-api/        API for plugins and mods
├─ blast-mixin-api/  API for controlling Mixins
├─ examples/         Example plugin and mods for the APIs
├─ projects/         Minecraft decompilation and server build setup
├─ youerlauncher/    Server launcher
├─ bench/            Bot-based benchmark tool
├─ buildSrc/         Gradle build logic
└─ docs/             Design documents and guides (Korean)
```

## Building

You need JDK 25 and Git.

```shell
./gradlew setup
./gradlew youerJar
```

On Windows, use `.\gradlew.bat` instead of `./gradlew`.

## Documentation

The documents below are in Korean.

- [Design and implementation plan](docs/superpowers/specs/2026-12-22-blast-design.md)
- [Configuration guide](docs/configuration.md)
- [Blast API guide](docs/api/blast-api.md)
- [Mixin compatibility guide](docs/mixin-compatibility-guide.md)

## Upstream projects and license

Blast is derived from [Youer](https://github.com/MohistMC/Youer) 26.3 and includes or builds on code from these projects.

| Project | Role |
|---|---|
| [Youer](https://github.com/MohistMC/Youer) | Base code that combines NeoForge and Paper |
| [NeoForge](https://github.com/neoforged/NeoForge) | Mod support |
| [Paper](https://github.com/PaperMC/Paper) · [Purpur](https://github.com/PurpurMC/Purpur) | Plugin support |
| [Folia](https://github.com/PaperMC/Folia) | Region threading design |

Blast is distributed under the [GNU GPL v3](LICENSE.md). It is not affiliated with or endorsed by Mojang, Microsoft or the projects above.

---

<div align="center">

*Developed with assistance from Claude Opus 5.6.*

</div>
