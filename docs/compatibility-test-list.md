# 5단계 호환성 시험 목록

- 조사일: 2026-12-23
- 조건: Minecraft 26.3, 플러그인은 Paper, 모드는 NeoForge 26.3.0.119
- 상태: 파일 37개 내려받기, 서버 시작 시험, 포털 모드의 이동 시험 완료. 그 밖의 기능과 봇 시험은 아직 진행하지 않았습니다.

표의 26.3 지원 여부는 배포처의 표기와 변경 기록을 기준으로 합니다. 실제로 실행한 결과는 "서버 시작 시험 결과"에 있습니다. 크기의 1MB는 1,000,000바이트입니다.

## 1차 플러그인(10개, 약 51MB)

| 플러그인 | 버전 | 크기 | 출처 | 시험하는 이유 |
|---|---|---:|---|---|
| LuckPerms | 5.5.95 | 1.5MB | [Modrinth](https://modrinth.com/plugin/luckperms) | 비동기 이벤트, 권한 주입 |
| EssentialsX | 2.22.1 | 4.8MB | [Modrinth](https://modrinth.com/plugin/essentialsx) | 텔레포트, 많은 명령어. Folia 미지원이므로 자동 직렬화 시험에 적합 |
| VaultUnlocked | 2.21.1 | 0.2MB | [Modrinth](https://modrinth.com/plugin/vaultunlocked) | 플러그인 사이의 서비스 연결. 26.3 표기가 없는 Vault를 대체 |
| PlaceholderAPI | 2.12.3 | 1.2MB | [Modrinth](https://modrinth.com/plugin/placeholderapi) | 여러 플러그인의 공통 의존성 |
| WorldEdit | 7.4.7-beta-01(베타) | 8.0MB | [Modrinth](https://modrinth.com/plugin/worldedit) | NMS로 많은 블록 변경 |
| WorldGuard | 7.0.22 | 1.2MB | [Modrinth](https://modrinth.com/plugin/worldguard) | 대부분의 월드 이벤트 처리 |
| CoreProtect | 25.0 | 14.2MB | [Modrinth](https://modrinth.com/plugin/coreprotect) | 블록 기록과 되돌리기, 데이터베이스 스레드 |
| Multiverse-Core | 5.9.0 | 4.7MB | [Modrinth](https://modrinth.com/plugin/multiverse-core) | 월드 생성·언로드·이동. Folia 미지원 |
| ProtocolLib | 개발 빌드 781 | 10.6MB | [공식 Jenkins](https://ci.dmulloy2.net/job/ProtocolLib/) | 패킷 가로채기. 정식 버전 5.4.0은 26.3 미지원 |
| Citizens | 2.0.45 빌드 4287 | 4.4MB | [공식 Jenkins](https://ci.citizensnpcs.co/job/citizens2/) | NMS를 상속한 엔티티 |

ProtocolLib과 Citizens는 26.4.1까지 갱신된 개발 빌드입니다. 26.3에서 문제가 생기면 26.3용으로 만들어진 이전 빌드를 찾아야 합니다.

## 2차 플러그인(5개, 약 23MB)

| 플러그인 | 버전 | 크기 | 출처 | 시험하는 이유 |
|---|---|---:|---|---|
| FancyNpcs | 2.13.0+390(베타) | 7.5MB | [Modrinth](https://modrinth.com/plugin/fancynpcs) | 패킷으로 만드는 NPC |
| TAB | 6.3.0 | 8.3MB | [Modrinth](https://modrinth.com/plugin/tab-was-taken) | scoreboard와 패킷 |
| PacketEvents | 2.15.1 | 6.0MB | [Modrinth](https://modrinth.com/plugin/packetevents) | Netty 파이프라인 수정. ProtocolLib과 함께 실행 |
| GriefPrevention | 16.18.8 | 0.4MB | [Modrinth](https://modrinth.com/plugin/griefprevention) | Folia 미지원 보호 플러그인 |
| Chunky | 1.5.123 | 0.4MB | [Modrinth](https://modrinth.com/plugin/chunky) | 청크 대량 생성 |

## 모드(의존성 포함 13개, 약 50MB)

| 모드 | 버전 | 크기 | 출처 | 시험하는 이유 |
|---|---|---:|---|---|
| Lithium | 0.26.6 | 0.9MB | [Modrinth](https://modrinth.com/mod/lithium) | 바닐라 코드를 고치는 Mixin 모드 |
| spark | 1.10.199 | 5.0MB | [Modrinth](https://modrinth.com/mod/spark) | 성능 분석 도구 |
| Curios | 17.0.2 | 0.4MB | [Modrinth](https://modrinth.com/mod/curios) | 플레이어 데이터와 capability |
| Sophisticated Backpacks | 3.26.30.2302 | 1.4MB | [Modrinth](https://modrinth.com/mod/sophisticated-backpacks) | 모드 메뉴와 저장소 |
| └ Sophisticated Core | 1.5.53.2547 | 2.0MB | [Modrinth](https://modrinth.com/mod/sophisticated-core) | 의존성 |
| Waystones | 26.3.0.4 | 1.2MB | [Modrinth](https://modrinth.com/mod/waystones) | 먼 region과 다른 차원으로 이동 |
| └ Balm | 26.3.0.4 | 1.2MB | [Modrinth](https://modrinth.com/mod/balm) | 의존성 |
| └ Shogi | 26.3.0.3 | 0.5MB | [Modrinth](https://modrinth.com/mod/shogi) | 의존성 |
| Applied Energistics 2 | 26.3.3-alpha(알파) | 8.4MB | [Modrinth](https://modrinth.com/mod/ae2) | 여러 청크에 걸친 네트워크, 에너지·아이템 capability |
| └ GuideME | 26.3.7-alpha(알파) | 5.3MB | [Modrinth](https://modrinth.com/mod/guideme) | 의존성 |
| Biomes O' Plenty | 26.3.0.0.21(베타) | 23.0MB | [Modrinth](https://modrinth.com/mod/biomes-o-plenty) | 병렬 월드 생성 |
| └ TerraBlender | 26.3.0.0.9(베타) | 0.1MB | [Modrinth](https://modrinth.com/mod/terrablender) | 의존성 |
| └ GlitchCore | 26.3.0.0.5(베타) | 0.1MB | [Modrinth](https://modrinth.com/mod/glitchcore) | 의존성 |

## 포털 모드(의존성 포함 9개, 약 7MB)

포털 지원을 실제 모드로 확인하기 위해 추가했습니다.

| 모드 | 버전 | 크기 | 출처 | 시험하는 이유 |
|---|---|---:|---|---|
| NetherPortalFix | 26.3.0.1 | 0.2MB | [Modrinth](https://modrinth.com/mod/netherportalfix) | 돌아갈 네더 포털을 바꾸는 Mixin. Balm 필요 |
| WorldPortal | 0.0.14 | 0.4MB | [Modrinth](https://modrinth.com/mod/worldportal) | 네더 포털을 다른 차원에 연결하는 Mixin |
| Server-Sided Portals | 2.2.1 | 1.5MB | [Modrinth](https://modrinth.com/mod/server-sided-portals) | 다른 모드와 데이터 팩이 포털을 만드는 라이브러리 |
| └ Cobweb | 2.2.0 | 0.5MB | [Modrinth](https://modrinth.com/mod/server-sided-portals) | 의존성 |
| Colored Nether Portals | 1.1 | 0.1MB | [Modrinth](https://modrinth.com/mod/colored-nether-portals) | 새로 만든 포털에 색을 이어 주는 Mixin |
| Wormhole | 1.1.18 | 0.9MB | [Modrinth](https://modrinth.com/mod/wormhole) | 자체 순간이동 |
| └ supermartijn642's Core Lib | 1.1.29 | 0.6MB | [Modrinth](https://modrinth.com/mod/wormhole) | 의존성 |
| └ supermartijn642's Config Lib | 1.1.8 | 0.2MB | [Modrinth](https://modrinth.com/mod/wormhole) | 의존성 |
| Heaven Dimension | 1.3 | 2.1MB | [Modrinth](https://modrinth.com/mod/heaven-dimension-fabric) | 명령어로 이동하는 차원 |

의존성의 출처는 해당 파일을 요구하는 모드의 페이지로 표시했습니다.

## 개발 PC에 있는 파일

내려받지 않고 복사해서 사용하며, 원본은 수정하지 않습니다.

| 파일 | 서버에 적용되는 Mixin | 비고 |
|---|---:|---|
| NeoTransit 0.1.21 | 6개 | 계획서에 포함 |
| Axiom 6.2.1-neoforge.1 | 20개 | 계획서에 포함 |
| NeoPhone 1.0.0, NeoPhone-Bridge 1.0.0 | 0개 | 추가 제안. 모드와 플러그인을 연결하므로 하이브리드 시험에 적합 |
| NeoVoice 0.1.0 | 0개 | 추가 제안 |

Mixin 수는 설정 파일의 `mixins`와 `server` 항목을 센 것으로, 조건에 따라 적용되지 않는 항목도 포함할 수 있습니다.

## 제외한 항목

| 항목 | 이유 |
|---|---|
| Create, Mekanism, Farmer's Delight, Supplementaries, Refined Storage, Immersive Engineering, KubeJS, ModernFix | Modrinth에 26.3용 NeoForge 파일이 없음 |
| Dynmap | Modrinth에 26.3용 파일이 없음 |
| FastAsyncWorldEdit | WorldEdit을 대체하는 플러그인이므로 함께 설치할 수 없음 |
| C2ME | Blast가 교체한 청크 처리 코드를 함께 수정하므로 충돌할 것으로 예상 |
| Sodium, ImmediatelyFast, JEI, Jade | 주로 클라이언트에서 동작 |

## 서버 시작 시험 결과

2026-12-23에 서버를 시작하고, 모든 Mixin 대상 클래스를 불러온 뒤(`/blast mixins check`) 정상적으로 종료되는지 확인했습니다. 게임 안에서 각 기능이 동작하는지는 아직 확인하지 않았습니다.

| 구성 | 결과 |
|---|---|
| 플러그인 15개 | 시작·종료 성공 |
| 모드 전체(Lithium 제외) | 시작·종료 성공, Mixin 적용 오류 없음 |
| 플러그인과 모드 전체(Lithium 제외) | 시작·종료 성공, Mixin 적용 오류 없음 |
| 모드를 하나씩 설치한 구성 10개 | 모두 시작 성공, Mixin 적용 오류 없음 |

- 내려받은 파일 28개 중 27개는 배포처의 해시와 일치합니다. ProtocolLib은 배포처가 해시를 제공하지 않아 크기만 확인했습니다.
- **Lithium은 시험하지 못했습니다.** Blast가 사용하는 Youer 실행기가 같은 코드를 고치는 최적화 모드를 `mods/`에서 `delete/`로 옮기기 때문입니다.
- 자동 직렬화 대상이 된 플러그인은 Multiverse-Core, EssentialsX, GriefPrevention입니다.

### 시험에서 발견해 수정한 문제

| 문제 | 영향을 받은 모드 |
|---|---|
| `ServerStoppingEvent`, `LevelEvent.Load/Save/Unload`, 리스폰, 엔더 진주, 슬라임 분열, 앵무새 길들이기 이벤트가 NeoForge 모드에 전달되지 않음 | 해당 이벤트를 사용하는 모든 모드 |
| region 스레드를 서버 스레드로 인식하지 못함 | AE2 |
| 모드가 월드를 만드는 `createLevels`와 `ServerLevel` 생성자가 없음 | AE2 |
| 가마솥, 게임 규칙, 난이도, 날씨 메서드의 형식이 다름 | AE2, Balm, Axiom |
| 엔티티 저장소 필드(`ServerLevel.entityManager`, `ChunkMap.entityMap`)가 없음 | AE2, spark, Balm, Waystones |
| `EntityReference.matches`의 형식이 다름 | Waystones |
| `Entity.removePassenger`를 재정의해도 호출되지 않음, 블록 선택 메서드의 형식이 다름 | NeoTransit |
| 네트워크 스레드 메서드의 형식이 다름, 모드 jar에 포함된 서버 라이브러리가 중복됨 | Axiom |

NeoForge 원본과 Blast의 클래스를 비교해 시험 대상 모드가 사용하는데 없는 멤버도 확인했습니다. 남은 것은 `Level` 생성자 하나입니다. Lithium과 Axiom에서는 Mixin 클래스에 형식상 들어 있는 호출이므로 실행되지 않습니다. GuideME에서는 안내서 장면을 만드는 `GuidebookLevel`이 사용하므로, 서버에서 이 클래스를 만들면 오류가 발생합니다. 서버를 시작하고 종료하는 동안에는 사용되지 않았습니다.

### 포털 모드 시험

모드를 하나씩 설치한 서버에서 봇과 돼지를 포털에 넣어, 이동한 차원과 도착 위치를 확인했습니다. 6개 모두 통과했고 서버 로그에 스레드 오류가 없습니다. 시험은 [`bench/compat`](../bench/compat)에 있습니다.

| 모드 | 확인한 기능 |
|---|---|
| NetherPortalFix | 네더에서 돌아올 때 가까운 다른 포털이 아니라 처음 이용한 포털에 도착 |
| WorldPortal | 데이터 팩으로 설정한 포털을 이용해 시험용 차원을 왕복(돼지, 플레이어) |
| Server-Sided Portals | 데이터 팩의 태그로 설정한 포털을 이용해 시험용 차원을 왕복(돼지, 플레이어) |
| Colored Nether Portals | 네더에 새로 생긴 포털이 이용한 포털의 색을 유지 |
| Wormhole | 모드의 순간이동 기능으로 같은 차원의 먼 곳과 다른 차원에 도착(돼지) |
| Heaven Dimension | 높이에 따라 천국 차원으로 이동하고, 떨어지면 오버월드로 복귀 |

모든 구성에서 바닐라 네더 포털도 왕복했습니다. 바닐라 엔드 포털은 플레이어로 시험했으며, 블록을 추가하는 Wormhole 구성에는 시험용 봇이 접속할 수 없어 제외했습니다. 같은 이유로 Wormhole의 포털 블록에 직접 들어가는 동작은 확인하지 못했습니다.

발견해 수정한 문제는 [포털 시험 결과](benchmarks/2026-12-23-stage5-portal.md)에 정리했습니다.

### 누락된 메서드 보완

NeoForge 원본과 Blast의 Minecraft 클래스를 [`MissingMembers.java`](../bench/compat/MissingMembers.java)로 비교해, 모드가 사용할 수 있는데 없거나 형식이 다른 메서드를 보완했습니다.

| 문제 | 처리 |
|---|---|
| 모드가 원래 형태로 재정의한 메서드를 서버가 호출하지 않음 | 모드 클래스를 불러올 때 133개 메서드를 [자동으로 연결](mixin-compatibility-guide.md#모드가-재정의한-메서드의-자동-연결) |
| 원래 형태의 메서드와 생성자가 없어 호출하면 오류가 발생함 | 원래 형태를 다시 추가 |
| `Level`의 블록 스냅샷 필드가 region 데이터로 옮겨짐 | 모드가 필드에 접근하는 코드를 현재 region의 데이터로 연결 |

순정 NeoForge로 컴파일한 시험 모드 [`bench/compat/mod`](../bench/compat/mod)로 18개 항목을 확인했습니다. 수정하기 전에는 처음 작성한 15개 중 10개가 실패했습니다.

보완한 뒤 포털 모드 6개와 다른 모드 10개를 다시 시험했고, API 시험은 세 설정에서 127개씩 모두 통과했습니다. 봇 60명 게이트 시험에서는 접속 유실이 없었으며 평균 15.86 TPS를 기록했습니다.

다음은 보완하지 않았습니다.

- `MinecraftServer`, `ServerChunkCache`, `ChunkMap`, 암호화 처리기 등 서버 내부 객체의 생성자
- `Level`의 8인자 생성자(서버에서 가짜 월드를 만드는 모드가 사용)
- `Level.neighborUpdater`, `Level.blockEntityTickers`, `ChunkAccess.skyLightSources`, `StackedContents.amounts`, `BanListEntry.DATE_FORMAT` 필드

### 실제 클라이언트 시험

플러그인 15개와 모드 16개를 함께 설치한 서버에 실제 클라이언트로 접속해 기능을 확인했습니다. 확인한 동작과 직접 확인할 항목은 [실제 클라이언트 확인 목록](client-checklist.md)에 있습니다. 시험에서 발견해 수정한 문제는 다음과 같습니다.

| 문제 | 원인 | 영향 |
|---|---|---|
| 플러그인의 `switch` 문이 배열 범위 오류로 실패함 | 모드의 아이템을 `Material`에 추가해도 JIT 컴파일러가 이전 상수 목록을 계속 사용했고, 플러그인에 제공하는 목록에 모드 상수가 빠져 있었음 | WorldGuard의 보호 기능 전체 |
| 플레이어의 명령으로 월드를 만들면 오류가 발생함 | 명령을 실행한 region이 다른 월드의 청크 상태를 처리하려고 함 | Multiverse-Core의 월드 생성 |
| 순간이동 직후 바뀐 블록과 시뮬레이션 거리 밖에서 바뀐 블록이 클라이언트에 보이지 않음 | 청크를 틱하기 전에 플레이어에게 보내면서, 블록 변경은 틱하는 청크만 알림 | 모든 플레이어 |
| 서버를 시작하는 동안 입력한 콘솔 명령이 실패함 | 명령의 실행 위치를 아직 없는 월드로 정함 | `stop` 등 콘솔 명령 |
| 콘솔 창에서 서버를 종료하면 예외가 기록됨 | 종료 과정이 입력을 기다리는 터미널을 닫음 | 기록에만 영향(월드는 정상 저장) |

### Furnace 참고 검증

15-16 완료 이후의 추가 검증은 [Furnace 변경 추적](furnace-tracking.md)에 기록했습니다.

[Furnace](https://github.com/Furnace-MC/Furnace)(1.21.1, 커밋 `5a2a666f`)는 region 멀티스레드 서버를 처음부터 새로 구현한 프로젝트입니다. 구조가 달라 코드를 줄 단위로 비교하지 않고, Furnace의 회귀 시험이 다루는 상황 가운데 Blast에서도 생길 수 있는 것을 골라 독자적으로 시험을 작성했습니다. 코드는 가져오지 않았습니다.

시험에서 발견해 수정한 문제는 다음과 같습니다.

| 문제 | 원인 | 영향 |
|---|---|---|
| `PlayerQuitEvent`에서 플레이어를 다른 월드로 순간이동하면 서버가 종료됨 | 이동하기 전의 월드와 region에서 플레이어를 제거함 | 퇴장할 때 로비 등으로 보내는 플러그인 |
| 다른 region에 있는 플레이어가 처치한 것으로 기록된 몹이 죽을 때 서버가 종료될 수 있음 | 전리품을 계산하면서 플레이어의 행운 속성을 잠금 없이 읽음 | 모든 서버(부하 시험에서 읽기 예외 재현) |
| 비동기 스레드에서 블록, 생물 군계, 청크를 읽으면 예외가 발생함 | Folia의 스레드 검사를 그대로 적용함 | 안전한 위치 탐색 등 Paper에서 허용되는 읽기 |
| 언로드한 월드가 메모리에 남을 수 있음 | 월드 생성 스레드가 마지막으로 처리한 청크를 계속 참조함 | 월드를 자주 만들고 지우는 서버 |

다음 상황은 수정 없이 통과했습니다.

- 비동기 채팅 처리기에서 동기 작업의 결과를 기다리는 경우
- 접속·퇴장·리스폰 이벤트에서 블록과 인벤토리를 바꾸는 경우
- 동기 작업에서 로드되지 않은 청크와 먼 엔티티를 바로 바꾸는 경우
- 여러 region에 걸친 연속 명령과 함수의 실행 순서
- `WorldUnloadEvent`에서 월드를 만드는 경우, 엔드 포털에 떨어지는 블록의 복제 여부, 나간 플레이어의 메모리 해제
- 틱 간격(중앙값 50ms), 월드보다 먼저 켜지는 플러그인, `onDisable`에서 바꾼 블록과 엔티티의 저장

비동기 스레드에서는 읽기만 허용합니다. 블록 변경은 Paper와 마찬가지로 예외가 발생합니다. Furnace의 시험 전체를 대조한 것은 아니며, 바닐라 기능을 다시 구현한 부분의 시험은 제외했습니다.

### 남은 제한

- 리스폰할 때 같은 플레이어 엔티티를 계속 사용하므로 `PlayerEvent.Clone`이 발생하지 않습니다. Waystones의 목록과 Sophisticated Backpacks의 내용물은 사망 후에도 유지되었습니다. 이 이벤트로 데이터를 옮기는 다른 모드는 확인이 필요합니다.
- `Level`의 블록 스냅샷 필드에 리플렉션이나 Mixin으로 접근하는 코드는 연결되지 않습니다.
- `ServerLevel.entityManager`는 조회와 추가만 지원합니다. 저장과 언로드는 청크 시스템이 담당합니다.
- Curios와 Waystones의 Mixin에는 여러 region이 공유하는 정적 상태가 있고, AE2의 Mixin은 Blast에서 다르게 동작하는 `ChunkMap`을 수정합니다. 한 명이 접속한 기능 시험에서는 문제가 없었습니다. 여러 region에서 동시에 사용하는 경우는 확인하지 않았습니다.

### 기존 기능 확인

| 시험 | 결과 |
|---|---|
| API 시험(이벤트 전달과 바닐라 메서드 10개 추가) | 세 설정에서 92개씩 모두 통과 |
| 봇 60명 게이트 시험 | 통과, 접속 유실 0, 평균 15.17 TPS(4단계 14.75) |
| 안전 모드 게이트 시험 | 통과, 접속 유실 0, 평균 11.75 TPS |
| region 분할·병합 시험 | 두 설정 모두 통과 |
| 실제 클라이언트 접속 | 예제 화면 20장 저장 완료 |

## 진행 순서

1. (완료) 파일을 `run/downloads/`에 내려받고, 배포처가 해시를 제공하면 대조합니다. 이 폴더는 저장소에 포함되지 않습니다.
2. 하나씩 설치해 서버 시작, 기본 기능, 종료를 확인합니다. 모드의 시작과 플러그인 전체 구성의 시작·종료까지 완료했습니다.
3. 플러그인만, 모드만, 전체를 함께 설치한 세 구성으로 봇을 접속시켜 시험합니다.
4. 문제는 Blast에서 수정하고, 결과는 호환성 목록으로 정리합니다.
