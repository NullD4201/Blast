# Flame에서 Plexus Mod Loader를 지원할 수 있는가

2026-12-27 · Blast `ee51c81f` 소스와 `f7b38528` 서버 산출물, [Plexus v3.0.0, 5f40fb0a](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/README.ko.md) 기준

**조건부 구현 가능.** Flame을 Blast 파생 서버로 유지하면서 Plexus의 NeoForge 호스트가 Blast의 게임·플랫폼 파일을 사용하도록 연동하는 시제품을 권한다. 현재 두 배포본을 합쳐서 실행할 수 있다는 근거는 없다. 실제 Flame 빌드, 혼합 서버 기동, 클라이언트 접속은 수행하지 않았다. 이번 검토는 소스와 기존 서버 바이트코드에 한정했다.

## 확인한 호환 지점

| 항목 | 확인 결과 | 의미 |
|---|---|---|
| 게임·Java | 양쪽 Minecraft 26.3, Java 25 | 첫 시제품을 이 조합으로 고정할 수 있다. |
| NeoForge·FML | 26.3.0.119 / 12.0.17 일치 | Blast 기동 로그와 [Blast 버전](../gradle.properties), [Plexus 빌드 설정](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/gradle/libs.versions.toml#L82-L96), [호스트 버전 목록](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/plexus-bridge-forge/src/main/resources/dev/plexusmodloader/compat/forge/neoforge-releases.properties#L14)을 대조했다. |
| Mixin | Blast 0.17.5+mixin.0.8.7, [Plexus](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/gradle/libs.versions.toml#L18-L20) 0.17.4+mixin.0.8.7. MixinExtras 0.5.5 일치 | 배포 라이브러리 차이가 있다. 공유 Mixin 서비스 하나로 접근 변경과 주입 순서를 검사해야 한다. |
| 전용 서버 초기화 | [Plexus 규칙](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/plexus-bridge-forge/src/main/java/dev/plexusmodloader/compat/forge/NeoForgeServerModInitialization.java#L34-L56)이 요구하는 `ServerModLoader.load(Z)V` 안의 `begin(Ljava/lang/Runnable;Z)V` 호출을 Blast universal JAR에서 확인했다. | 주입 후보 한 곳은 존재한다. 실제 변환 성공과 다른 Mixin의 호환 여부는 별도 검증 대상이다. |
| 모드 조합 | [배포본 지원표](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/README.ko.md#L13-L27)는 Fabric·Quilt, 네이티브 Plexus 모드, Forge·NeoForge 지원 범위를 구분한다. 26.3의 Forge-on-NeoForge는 실험 기능이다. | Forge 단독 실행 성공을 Flame의 Forge 호환으로 간주할 수 없다. 같은 프로세스에서 네 계열과 Bukkit이 함께 동작하는지는 모드별로 판정한다. |

## 배포 JAR 두 개만으로 해결되지 않는 이유

1. **시작점이 다르다.** [Blast Main](../youerlauncher/src/main/java/com/mohistmc/launcher/youer/Main.java#L44-L78)은 라이브러리를 준비하고 [Action.start](../youerlauncher/src/main/java/com/mohistmc/launcher/youer/action/Action.java#L205-L232)가 FML의 전용 서버 진입점을 실행한다. [PlexusRuntime](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/plexus-runtime-impl/src/main/java/dev/plexusmodloader/runtime/PlexusRuntime.java#L214-L253)은 발견한 모드에 따라 호스트를 선택한다. [NeoForge 호스트 조건](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/plexus-runtime-impl/src/main/java/dev/plexusmodloader/runtime/PlexusRuntime.java#L1437-L1451)에는 NeoForge 모드가 실제로 발견됐는지 검사하는 분기가 있다. 빈 폴더, Fabric 전용, Forge 전용에서도 Flame의 기반 서버를 유지할 경로가 필요하다.
2. **같은 버전 좌표에 다른 내용이 있다.** [NeoForgeGameHost.create](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/plexus-bridge-forge/src/main/java/dev/plexusmodloader/compat/forge/NeoForgeGameHost.java#L152-L170)는 Java 에이전트와 원본 게임 파일을 전제로 [NeoForgeInstallation](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/plexus-bridge-forge/src/main/java/dev/plexusmodloader/compat/forge/NeoForgeInstallation.java#L97-L129)을 호출한다. [실행 파일 선택](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/plexus-bridge-forge/src/main/java/dev/plexusmodloader/compat/forge/NeoForgeGameHost.java#L363-L388)은 이 과정에서 준비한 patched game과 universal을 사용한다. Blast에서 `jar tf`로 검사한 결과 MinecraftServer는 patched JAR에, Bukkit·CraftServer·CompatGate·ServerModLoader는 universal JAR에 있었다. 한쪽만 바꾸면 Blast 동작을 보존할 수 없다. 정식 캐시를 덮어쓰거나 바닐라 패치를 이미 패치된 JAR에 다시 적용하지 않는다.
3. **이벤트와 스레드의 소유권을 보장해야 한다.** Blast의 [NeoForge 이벤트 버스](../src/main/java/net/neoforged/neoforge/common/NeoForge.java#L17)와 [네트워크 처리](../src/main/java/net/neoforged/neoforge/network/handling/MainThreadPayloadHandler.java#L16)는 호환 게이트를 사용한다. Fabric·Quilt 진입점과 직접 주입된 Mixin은 이 경로를 자동으로 거친다고 볼 수 없다. [GateOwners](../src/main/java/blast/gate/GateOwners.java)에서 실제 콜백의 소유 모드를 추적하고, 확인되지 않은 모드의 병렬 실행은 보류한다. 단순 직렬화만으로 타 리전 접근까지 안전해지지는 않는다.

## 권장 설계

- **Flame 전용 서버 호스트를 추가한다.** Plexus의 검색·의존성 해석·변환 기능을 활용하되 전용 서버에서 Flame 호스트를 명시적으로 선택한다. Forge 단독 호스트로 자동 전환하거나 기본 게임으로 뒤바뀌면 시작을 중지한다. Flame의 설치 단계와 FML 실행 단계를 분리해 FML을 한 번만 초기화한다.
- **배포 파일 공급 경로를 분리한다.** 기존 Blast 빌드의 [youerJar](../projects/youer/build.gradle#L651-L700)와 설치 단계에서 나온 두 JAR 및 추가 런타임 의존성을 별도 버전 디렉터리에 고정한다. Plexus 설치기의 호스트 준비 인터페이스에 Flame용 공급자를 추가하고 빌드 ID와 해시를 확인한다. 일반 NeoForge 설치 경로는 유지한다.
- **클래스와 생명주기를 확인한다.** [Plexus의 게임 클래스 로더 구조](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/ARCHITECTURE.md#L46-L65)에서 Bukkit·NMS·NeoForge 클래스가 한 번씩 정의되는지 확인한다. 플러그인별 클래스 로더와 서비스 검색을 보존한다. 서버 레지스트리 등록, 모드 초기화, Bukkit 플러그인 활성화와 월드 로드 순서를 계측한다.
- **대안의 범위를 구분한다.** 클라이언트 쪽 Plexus가 기존 Blast에 접속하는 시험은 독립적으로 가능하다. 성공해도 서버 측 Fabric·Quilt 코드 실행을 입증하지 않는다. Plexus 설치 JAR를 mods 또는 plugins에 넣는 방식은 위 부팅 경로를 제공하지 않는다.

## 시제품 판정 순서

| 순서 | 시험 | 다음 단계로 넘어갈 근거 |
|---|---|---|
| F0 | 정식 Plexus 전용 서버와 기존 Blast를 각각 격리 기동한다. | 같은 26.3용 기준 모드의 서버 지원 여부와 각 기동 로그 확보 |
| F1 | Flame 호스트로 빈 서버, Bukkit 플러그인 하나, NeoForge 모드 하나를 순서대로 확인한다. | FML 1회, CraftServer와 CompatGate 노출, 월드 생성·저장·재시작, 이벤트 중복 0건 |
| F2 | Fabric 서버 모드와 Quilt 서버 모드를 각각 추가한 뒤 함께 실행한다. | API 의존성, Mixin 주입, 명령어·레지스트리·패킷·영속 데이터 일치. 로더가 제외한 필수 모드는 실패 처리 |
| F3 | Forge-on-NeoForge 어댑터에서 Forge 모드를 추가한다. | 등록·취소 이벤트, 인벤토리·블록 변경, 재접속을 네 계열과 Bukkit이 함께 있는 상태에서 검증 |
| F4 | 실제 후보팩과 두 클라이언트로 안전 모드부터 리전 병렬 모드까지 비교한다. | CoreProtect 되돌리기, 보호 구역, NeoTransit 동승, NeoPhone, AE2 자동 제작, 데이터 보존 및 스레드 회귀 시험 통과 |

**첫 개발 범위는 F0~F1을 권한다.** 이 단계에서 Blast 클래스가 유실되거나 초기화 순서가 달라지면 호스트부터 다시 설계한다. 기존 Blast의 계정·월드·플러그인 DB는 시제품과 분리한다. Blast의 성능 수치와 지원 모드 목록은 Flame이 별도로 재검증한다.

## 재현과 배포 전 확인

아래는 이미 설치된 Blast 서버의 libraries 디렉터리에서 실행하는 읽기 전용 확인이다. 첫 줄의 출력에 Bukkit, CraftServer, CompatGate가 존재하고 두 번째 줄에서 위 메서드 호출을 확인했다.

~~~powershell
$universal = "net/neoforged/neoforge/26.3.0.119/neoforge-26.3.0.119-universal.jar"
jar tf $universal | Select-String 'Bukkit.class|CraftServer.class|CompatGate.class'
javap -p -c -s -cp $universal net.neoforged.neoforge.server.loading.ServerModLoader
~~~

배포 시 [Blast의 LICENSE.md](../LICENSE.md), [Plexus의 MPL-2.0](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/LICENSE), [제3자 고지](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/THIRD_PARTY_NOTICES.md), [상표 지침](https://github.com/rigelx2b/Plexus-Mod-Loader/blob/5f40fb0a6a91eefcd6d43afaacc90708d97b7109/TRADEMARKS.md)을 함께 검토한다. 수정 파일과 재배포 라이브러리, 별도 다운로드하는 게임 파일을 구분해 목록화한다. Flame은 가칭이며 공식 Plexus 배포판으로 표시하지 않는다. 명칭 사용 가능 여부와 최종 배포 조건은 이번 기술 검토에서 판정하지 않았다.
