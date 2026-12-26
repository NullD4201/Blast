# Blast 코드 검토 · b16154c8

**판정은 운영 투입 보류다.** 서버 JAR 생성과 콘솔 번역 검사는 통과했다. 플러그인 종료 시 청크와 메뉴 정리, 모루 입력값 확정에서 API 계약을 어길 수 있는 경로가 있다. 세 경로를 먼저 수정하고 서버에서 회귀 시험을 권장한다.

## 범위와 검증 기록

- 검토 대상은 `main`의 `b16154c876357bf9c9d066d6574c5dddbe05e3fd`다. `youer/26.3`과의 공통 조상 `33dc0844` 이후 70개 커밋, 837개 변경 파일 중 Blast API의 작업 예약, 청크 보유, 메뉴와 플레이어 표시 구현을 집중 검토했다.
- Windows, Oracle JDK 25.0.4.1, Gradle 9.8.1, Minecraft 26.3, NeoForge 26.3.0.119 환경이다. 기존에 setup을 마친 작업 폴더에서 증분 빌드했다.
- 아래 코드는 저장소 루트에서 실행한다. 서버 기동, 실제 플러그인 비활성화, 클라이언트 조작, 부하 시험은 수행하지 않았다. 아래 지적 사항은 정적 분석 결과이며 각 시험은 수정 후 확인할 절차다.

| 실행 항목 | 관찰 결과 |
|---|---|
| `.\gradlew.bat --offline youerJar` | 실패. `:neoforge:downloadMinecraftJar` 실행 중 설정 캐시가 `Task.project` 접근을 거부했다. [다운로드 작업](../projects/youer/build.gradle#L631)과 [기본 설정](../gradle.properties#L7)을 함께 확인할 필요가 있다. |
| `.\gradlew.bat --no-configuration-cache youerJar` | 온라인 성공, 39초. 40개 중 7개 작업 실행 |
| `.\gradlew.bat youerJar` | 온라인 기본 설정 성공, 8초. 40개 중 3개 작업 실행, 설정 캐시 저장. 오프라인 실패의 원인을 캐시 하나로 단정할 수 없다. |
| JAR 검사 | 855개 항목을 끝까지 읽었다. 매니페스트, 내장 서버 JAR, 번역 클래스와 한국어 사전을 확인했다. |
| [TranslatorCheck](../bench/translate/TranslatorCheck.java) | `329 translations, failed 0`. 로그 표본 없이 사전과 내장 검사만 실행했다. |

검사한 파일은 `projects/youer/build/libs/blast-26.3-b16154c8-server.jar`이며 SHA-256은 `8D03630ABDA142F757F410E22A132F85E6DF85F02C3AF7EE42B2E70021A0E399`이다.

```powershell
javac -encoding UTF-8 -d build/review-b16154check youerlauncher/src/main/java/blast/launcher/LogTranslator.java bench/translate/TranslatorCheck.java
java -cp build/review-b16154check TranslatorCheck youerlauncher/src/main/resources/lang/console_ko_KR.txt
```

## Standards

[포매터 설정](../codeformat/formatter-config.xml)과 [헤더](../codeformat/HEADER.txt)를 확인했다. 자동 검사 대상 외에 명시적인 규칙 위반은 발견하지 못했다. 다음 두 건은 중복 코드가 유지보수에 미치는 영향에 대한 판단이다.

### 1. 중간 · 예약 실패 시 등록이 남는다

[Tasks.java 37–41행](../src/main/java/blast/impl/Tasks.java#L37)에서 일회성 작업은 생성과 동시에 취소 콜백을 등록한다. [106–118행](../src/main/java/blast/impl/Tasks.java#L106)과 [142–157행](../src/main/java/blast/impl/Tasks.java#L142)의 반복 작업도 `this.owner.register(() -> cancel(task))`를 예약보다 먼저 수행한다. 월드가 없는 위치를 전달하면 [스케줄러](../src/main/java/io/papermc/paper/threadedregions/scheduler/FoliaRegionScheduler.java#L83)가 예외를 던진다. 호출자는 취소 핸들을 받지 못하고 [등록 집합](../src/main/java/blast/impl/Owner.java#L54)에 콜백이 남는다. 일회성 콜백은 사용자 작업도 참조한다.

예약 실패 시 등록을 취소한 뒤 원래 예외를 다시 던지는 처리를 공통화한다. 월드 없는 위치로 `callLater`와 `repeat`를 반복 호출하고 예외 처리 직후 등록 수가 시작값과 같은지 확인한다.

### 2. 낮음 · 가상 블록 조회가 세 곳에 중복된다

[PlayerViews.java 172–176행](../src/main/java/blast/impl/PlayerViews.java#L172), [188–191행](../src/main/java/blast/impl/PlayerViews.java#L188), [207–210행](../src/main/java/blast/impl/PlayerViews.java#L207)에서 `chunks.get(ChunkPos.pack(pos))`와 `positions.get(pos.asLong())`를 반복한다. 키 계산을 바꿀 때 조회와 삭제가 어긋날 수 있다. 동기화 범위와 빈 맵 정리를 유지하면서 조회를 공통화한다. 같은 위치에 두 플러그인이 차례로 블록을 표시한 뒤 역순으로 해제해 이전 표시와 원본이 복원되는지 확인한다.

## Spec

[설계 문서](superpowers/specs/2026-12-22-blast-design.md)와 [Blast API 안내서](api/blast-api.md)를 기준으로 검토했다. 아래 두 종료 경로의 공통 요구사항은 [안내서 49행](api/blast-api.md#L49)의 “플러그인이 꺼지면 이 API로 등록한 작업, 메뉴, 표시, 구독, 청크, 몹 정의를 모두 해제합니다.”이다.

### 1. 높음 · 청크 보유 티켓을 발급한 뒤 정리 등록에 실패할 수 있다

[Chunks.java 111–119행](../src/main/java/blast/impl/Chunks.java#L111)의 생성자는 소유자 상태를 한 번 확인하고 모든 좌표에 [만료 시간 0인 HOLD 티켓](../src/main/java/blast/impl/Chunks.java#L31)을 발급한다. [65–77행](../src/main/java/blast/impl/Chunks.java#L65)에서 그 후에야 `owner.register(held::release)`를 호출한다. 두 검사 사이에 소유자가 닫히면 [Owner.register](../src/main/java/blast/impl/Owner.java#L44)가 예외를 던진다. 호출자에게 핸들이 반환되지 않고 [티켓 제거](../src/main/java/blast/impl/Chunks.java#L177)도 실행되지 않아 청크가 계속 메모리에 남을 수 있다.

- **수정** 지역별 티켓 획득 내역을 추적하고 등록 또는 예약 실패 시 이미 획득한 티켓을 모두 반환한다. 정상 해제와 실패 처리가 겹쳐도 한 번만 제거한다.
- **시험** 마지막 티켓 발급 직후 등록 전에 실행을 일시 정지하고 다른 스레드에서 소유자를 닫는다. 실행 재개 후 해당 요청 ID의 티켓이 0개인지 확인한다. 중간 좌표에서 발급이 실패하는 경우도 포함한다.

### 2. 높음 · 대기 중인 메뉴가 플러그인 종료 뒤 열릴 수 있다

[MenusImpl.inRegion](../src/main/java/blast/impl/MenusImpl.java#L69)은 다른 region에서 호출하면 실행을 한 틱 미룬다. [상자](../src/main/java/blast/impl/MenusImpl.java#L158)와 [모루](../src/main/java/blast/impl/MenusImpl.java#L54)는 실제 메뉴를 연 뒤 닫기 콜백을 등록한다. 대기 중 플러그인이 꺼지면 등록이 실패한다. 특히 [상자 등록](../src/main/java/blast/impl/MenusImpl.java#L228)은 이미 views에 추가한 상태다. [클릭 처리](../src/main/java/blast/impl/MenusImpl.java#L274)가 사용하는 [Owner.call](../src/main/java/blast/impl/Owner.java#L82)도 종료 여부를 검사하지 않는다.

- **수정** 대기 중 요청도 소유자에 연결해 취소하고 열기 직전에 상태를 재확인한다. 등록 실패 시 방금 연 메뉴만 닫고 views에서 제거하며 입력 결과도 종료한다.
- **시험** 다른 region에서 메뉴를 요청한 직후 다음 틱 전에 플러그인을 끈다. 상자와 모루 모두 열리지 않고 클릭 콜백과 잔여 뷰가 없으며 입력 future가 종료되는지 확인한다.

### 3. 높음 · 모루가 검사한 문자열과 다른 값을 반환할 수 있다

[안내서 250행](api/blast-api.md#L250)은 “검사 함수가 `null`을 반환하면 입력을 받아들이고”라고 명시한다. [클릭 처리](../src/main/java/blast/impl/MenusImpl.java#L495)는 승인 여부만 저장하고 클릭 처리 중이므로 닫기를 다음 틱으로 미룬다. 그 사이 [setItemName](../src/main/java/blast/impl/MenusImpl.java#L471)이 문자열을 변경하면 새 값에 대한 검사 결과는 화면에만 반영된다. [removed](../src/main/java/blast/impl/MenusImpl.java#L533)는 승인 당시 값 대신 닫힐 때의 `this.text`를 반환한다.

- **수정** 검사에 통과한 문자열 자체를 저장해 결과로 반환하고 승인 후 변경은 무시한다.
- **시험** A만 허용하는 검사로 A를 승인한 직후 닫기 작업 전에 B로 이름을 변경한다. 결과는 A여야 한다. 승인 없이 닫은 경우에는 빈 결과인지도 확인한다.

**요약** Standards 2건 중 예약 실패 후 등록 잔류가 가장 중요하다. Spec 3건은 모두 높음이며 청크 티켓 누수와 메뉴 종료 처리, 승인값 보존을 우선 검증한다.
