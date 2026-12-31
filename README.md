<div align="center">

# Blast

**NeoForge 모드와 Paper 플러그인을 함께 실행하는 멀티스레드 Minecraft 서버**

Minecraft 26.3 · NeoForge 26.3.0.119 · Java 25

**한국어** | [English](README.en.md)

</div>

> [!WARNING]
> 개발 초기 단계입니다. 아직 배포용 jar가 없으며, 공개된 플러그인과 모드는 서버 시작과 일부 기능만 확인했습니다([시험 목록](docs/compatibility-test-list.md)).
> 실제 운영 중인 서버에는 사용하지 마세요.

## 한눈에 보기

```mermaid
flowchart TB
    MOD["NeoForge 모드"] --> GATE
    PLUGIN["Paper · Bukkit · NMS 플러그인"] --> GATE
    API["Blast API"] --> GATE
    GATE["호환 게이트<br/>병렬 미지원 코드를 직렬화"] --> REGION

    subgraph CORE["Blast 서버"]
        REGION["region 스레드<br/>월드를 나누어 동시에 틱 처리"]
        CHUNK["청크 워커<br/>가까운 청크부터 생성"]
        SEND["청크 전송<br/>한 번 직렬화해 공유"]
        CHUNK --> REGION --> SEND
    end

    SEND --> PLAYER["플레이어"]
```

| 구분 | 일반적인 하이브리드 서버 | Blast의 목표 |
|---|---|---|
| 게임 틱 | 스레드 하나가 모든 월드를 처리 | 월드를 region으로 나누어 여러 스레드가 동시에 처리 |
| 청크 생성 | 일부 코어만 사용 | 물리 코어 수 − 1개 스레드가 가까운 청크부터 처리 |
| 청크 전송 | 플레이어마다 직렬화 | 한 번 직렬화해 여러 플레이어가 공유 |
| 빛 계산 | 방식 고정 | region 스레드 또는 별도 스레드 중 선택 |
| 기존 플러그인·모드 | 메인 스레드에서 실행 | 자동으로 직렬화해 실행 |
| 비동기 이벤트 호출 | 예외 발생 | 오류 없이 처리 |

## 진행 상황

| 단계 | 내용 | 상태 |
|:---:|---|:---:|
| 0 | 기반 구축, [기준 성능 측정](docs/benchmarks/2026-12-22-baseline.md) | 완료 |
| 1 | Blast 전환, 청크 생성·전송·빛 처리 개선 ([측정 결과](docs/benchmarks/2026-12-22-stage1.md)) | 완료 |
| 2 | region 스레딩 이식 ([측정 결과](docs/benchmarks/2026-12-22-stage2.md)) | 완료 |
| 3 | 호환 게이트, Mixin 제어, 비동기 이벤트 ([시험 결과](docs/benchmarks/2026-12-22-stage3.md)) | 완료 |
| 4 | NMS 커스텀 몹·GUI 검증, Blast API ([시험 결과](docs/benchmarks/2026-12-23-stage4.md)) | 완료 |
| 5 | 실사용 검증, 최적화([측정 결과와 권장 JVM 옵션](docs/benchmarks/2026-12-24-stage5-performance.md)), 배포 | 진행 중 |

## Blast API

모드·플러그인 개발 기준은 [15-17 완료본 · API 26.3-0.1.0](docs/api/compatibility-26.3-0.1.0.md)입니다. 서버 운영 부하 검증은 별도로 진행합니다.

NMS를 사용하지 않고 다음 기능을 제공합니다. 사용법은 [API 안내서](docs/api/blast-api.md)와 [예제](examples)를 참고하세요.

| API | 기능 |
|---|---|
| `PlayerView` | 플레이어마다 다르게 보이는 블록·발광·이름·장비, 엔티티 숨기기, 홀로그램 |
| `MobAI` | 몹의 목표, 두뇌, 길찾기 변경 |
| `DamagePipeline` | 데미지 계산 단계별 값 변경 |
| `EventCause` | 이벤트를 누가, 무엇으로 일으켰는지 확인 |
| `RegionTasks`, `RegionInfo` | 위치·엔티티를 담당하는 region에서 작업 실행, region 상태 조회 |
| `ChunkAccess`, `BlockBatch` | 비동기 청크 사용, 대량 블록 변경 |
| `ModBridge` | 플러그인에서 모드의 아이템·블록·에너지 사용 |
| `Menus`, `EventFlow`, `CustomMobs` | 메뉴, 이벤트 구독, 커스텀 몹을 간단하게 제작 |
| `blast-mixin-api` | 다른 모드의 Mixin 제어, region에 안전한 코드 작성 |

## 저장소 구조

```text
Blast
├─ patches/          Minecraft 소스에 적용하는 패치
├─ src/main/         NeoForge · Bukkit · Paper · Blast 구현 코드
├─ blast-api/        플러그인·모드용 API
├─ blast-mixin-api/  Mixin 제어 API
├─ examples/         API 예제 플러그인과 모드
├─ projects/         Minecraft 디컴파일과 서버 빌드 구성
├─ youerlauncher/    서버 실행기
├─ bench/            봇을 이용한 성능 측정 도구
├─ buildSrc/         Gradle 빌드 로직
└─ docs/             설계 문서와 안내서
```

## 빌드

JDK 25와 Git이 필요합니다.

```shell
./gradlew setup
./gradlew youerJar
```

Windows에서는 `./gradlew` 대신 `.\gradlew.bat`을 사용합니다.

## 문서

- [설계 및 구현 계획](docs/superpowers/specs/2026-12-22-blast-design.md)
- [설정 설명서](docs/configuration.md)
- [Blast API 안내서](docs/api/blast-api.md)
- [Mixin 호환 작업 안내서](docs/mixin-compatibility-guide.md)

## 기반 프로젝트와 라이선스

Blast는 [Youer](https://github.com/MohistMC/Youer) 26.3에서 파생되었으며, 다음 프로젝트의 코드를 포함하거나 참고합니다.

| 프로젝트 | 역할 |
|---|---|
| [Youer](https://github.com/MohistMC/Youer) | NeoForge와 Paper를 통합한 기반 코드 |
| [NeoForge](https://github.com/neoforged/NeoForge) | 모드 지원 |
| [Paper](https://github.com/PaperMC/Paper) · [Purpur](https://github.com/PurpurMC/Purpur) | 플러그인 지원 |
| [Folia](https://github.com/PaperMC/Folia) | region 스레딩 구조 |

[GNU GPL v3](LICENSE.md)에 따라 배포합니다. Mojang, Microsoft 및 위 프로젝트와 제휴하거나 승인을 받은 프로젝트가 아닙니다.

---

<div align="center">

*Developed with assistance from Claude Opus 5.6.*

</div>
