# Blast API 수정 계획

[코드 검토 보고서](review-b16154c8.md)의 5건을 수정하고 [6단계 통합 시험](integration-b6f2a0a3.md)에서 확인한 동기 작업 실패 누락과 엔티티 등록 문제를 7·8단계에서 해결했다. 최종 로컬 검증은 전체 API 649건 성공 집계, 시작·종료 34건 통과로 완료했다. 실제 운영 환경의 부하 및 외부 플러그인 조합은 검증하지 않았다.

## 작업 순서

| 순서 | 보고서 항목 | 우선순위 | 완료 조건 |
|---|---|---|---|
| 1 | Spec 1 · 청크 티켓 | 높음 | 실패·취소·종료 후 요청별 보유 티켓 0개 |
| 2 | Spec 3 · 모루 승인값 | 높음 | 승인 뒤 이름이 바뀌어도 승인한 문자열 반환 |
| 3 | Spec 2 · 메뉴 종료 | 높음 | 종료 후 대기 메뉴, 미완료 입력, 잔여 뷰 및 새 클릭 실행 0건 |
| 4 | Standards 1 · 예약 실패 | 중간 | 예외 직후 등록 수가 호출 전과 동일 |
| 5 | Standards 2 · 가상 블록 | 낮음 | 조회 중복을 줄이고 플레이어별 표시 순서 유지 |

각 항목의 재현 시험을 먼저 작성하고 수정과 함께 독립된 커밋으로 남긴다. 2번에서 입력 결과 규칙을 확정한 뒤 3번에서 같은 파일의 메뉴 종료 처리를 변경한다. 5번은 독립적으로 되돌릴 수 있게 분리한다. 공개 API 시그니처는 유지한다.

## 구현과 회귀 시험

### 1. 청크 보유 중 오류가 나면 획득분을 반환한다

- [x] [Chunks.java](../src/main/java/blast/impl/Chunks.java#L64)에서 객체 생성과 티켓 발급을 분리했다. 티켓 관리자가 삽입 후에도 예외를 던질 수 있어 발급 직전에 유효한 좌표를 기록한다. 중복 좌표는 한 번만 처리하며 반환 시 요청 ID가 일치하는 티켓만 제거한다.
- [x] 소유자 등록 전 실패하면 직접 해제하고 등록 후 실패하면 등록을 취소한다. 정리 중 발생한 예외는 원래 예외에 첨부한다. 로드 취소 후 추가 예약과 늦게 도착한 완료 처리를 건너뛴다.
- [x] [ToolChecks.chunks](../bench/api/plugin/apitest/ToolChecks.java#L147)에 네 가지 회귀 시험을 추가했다. 기존 정상 로드, 두 번 닫기, 여러 region 및 취소 시험도 유지했다.

#### 1단계 시험 기록

JDK 25.0.4.1에서 `.\gradlew.bat youerJar` 빌드에 성공했다. [ApiBench](../bench/README.md#L82)에 `-Donly=ToolChecks`를 지정해 매번 새 로컬 서버와 봇 2대로 실행했다. 수정 전 서버는 `b16154c8`, 수정 후 서버는 `6fccfa68` 위에 이번 변경을 적용한 커밋 전 빌드다. 전체 API 및 시작·종료 시험은 통합 검증 단계에 남아 있다.

| 설정 | 통과 | 실패 | 로컬 로그 |
|---|---:|---:|---|
| 수정 전 기본 | 18 | 3 | `run/stage1check/before/logs/latest.log` |
| 수정 후 기본 | 21 | 0 | `run/stage1check/after/logs/latest.log` |
| 수정 후 ApiTest·ApiSecond 병렬 | 21 | 0 | `run/stage1check/parallel/logs/latest.log` |
| 수정 후 안전 모드 | 21 | 0 | `run/stage1check/safe/logs/latest.log` |

| 재현 조건 | 수정 전 기본 | 수정 후 세 설정 |
|---|---|---|
| 첫 발급 후 두 번째 좌표가 null | ID 5 잔류 | 잔여 0개 |
| 첫 예약 후 로컬 스케줄러가 재귀 예약 거부 | ID 6 잔류 | 양쪽 좌표 모두 0개 |
| 두 번째 좌표의 티켓 잠금을 잡아 발급을 멈추고 ApiSecond를 끈 뒤 잠금 해제 | 공유 좌표에 기존 ID 7과 종료된 ID 8 잔류 | 기존 ID만 유지, 종료된 요청은 두 좌표 모두 0개 |
| 두 작업에서 동시에 취소 또는 완료된 핸들 닫기 | 통과 | 잔여 0개 |

위 수치는 Blast의 HOLD 티켓만 센 결과다. 네 실행 모두 평지 월드 생성 중 `No key layers in MapLike[{}]` 오류와 ApiSecond 재활성화 시 `unregistered ConfiguredPluginClassLoader` 경고가 기록됐다. 시험은 끝까지 실행됐으며 이 두 메시지의 원인은 이번 단계에서 조사하지 않았다.

### 2. 모루에서 검사한 값을 그대로 반환한다

- [x] [MenusImpl.Input](../src/main/java/blast/impl/MenusImpl.java#L495)에서 클릭 시점의 문자열로 검사하고 통과한 문자열을 저장한다. 미승인 상태는 `null`로 표시한다.
- [x] 승인 후 이름 변경과 중복 승인을 무시한다. 닫을 때 승인한 빈 문자열은 `Optional.of("")`, 승인 전 닫기는 `Optional.empty()`로 반환한다.
- [x] [모루 시험](../bench/api/plugin/apitest/ToolChecks.java#L400)에 승인값 보존과 빈 문자열 승인을 추가했다. 기존 시험으로 잘못된 입력 후 재시도와 승인 전 닫기도 확인했다.

#### 2단계 시험 기록

1단계 커밋 `fcd1f29f`의 서버 코드와 이번 수정본을 같은 시험 플러그인으로 비교했다. JDK 25.0.4.1에서 `.\gradlew.bat youerJar` 빌드에 성공했다. 매번 별도 서버와 봇 2대로 `ApiBench`의 `ToolChecks`만 실행했다.

| 설정 | 통과 | 실패 | 로컬 로그 |
|---|---:|---:|---|
| 수정 전 기본 | 22 | 1 | `run/stage2check/baseline/logs/latest.log` |
| 수정 후 기본 | 23 | 0 | `run/stage2check/after/logs/latest.log` |
| 수정 후 ApiTest·ApiSecond 병렬 | 23 | 0 | `run/stage2check/parallel/logs/latest.log` |
| 수정 후 안전 모드 | 23 | 0 | `run/stage2check/safe/logs/latest.log` |

봇이 모루를 연 뒤 플레이어의 같은 틱에서 서버 메뉴 메서드를 직접 호출해 승인, 중복 클릭, 이름 변경 순서를 고정했다. 수정 전에는 `right`만 허용한 검사에서 `Optional[wrong]`이 반환됐다. 수정 후 세 설정 모두 승인 검사는 한 번만 실행됐고 이름 변경은 거부됐으며 `Optional[right]`가 반환됐다. 빈 문자열 승인과 재시도·취소 시험은 봇 패킷으로 실행했다. 1단계에서 기록한 평지 생성 오류와 ApiSecond 재활성화 경고는 수정 전후 모두 관찰됐다.

### 3. 플러그인 종료와 메뉴 열기 사이의 경합을 없앤다

- [x] [MenusImpl.openInRegion](../src/main/java/blast/impl/MenusImpl.java#L76)은 상자·페이지·모루를 예약하기 전에 정리 작업을 등록한다. 열기가 끝나면 대기 요청 취소에서 해당 뷰 닫기로 정리 작업을 교체한다. 도중에 종료된 경우 방금 연 뷰를 즉시 정리한다.
- [x] 플레이어 소유 region에서 같은 뷰인지 검사한 뒤 닫는다. 새 버튼 동작과 입력 검사를 차단하고 열린 메뉴의 `onClose`는 정리를 위해 한 번만 호출한다. 모루는 미승인 시 빈 결과로 완료하고 승인된 문자열은 유지한다.
- [x] [기존 종료 시험](../bench/api/plugin/apitest/ToolChecks.java#L450)을 유지하고 [메뉴 종료 시험](../bench/api/plugin/apitest/ToolChecks.java#L472) 6건을 추가했다. 봇 화면, 서버 뷰 목록, 콜백 횟수, 모루 반환값을 검사한다.

#### 3단계 시험 기록

수정 전 2단계 서버에서 열기 이벤트 중 ApiSecond를 끄면 `Owner.register`가 예외를 던졌다. 클릭 중 끈 뒤에도 다음 버튼 동작이 1회 실행됐다. 예약된 상자가 다음 틱에 열리면서 같은 예외로 region 틱이 실패해 격리 서버가 종료됐다. `run/stage3check/original/logs/latest.log`에 실패 2건과 종료 스택이 기록됐고 완료 집계는 없다. 이후 다른 region에서의 호출, 재활성화, 정리 콜백 횟수 검사까지 확장했다.

JDK 25.0.4.1에서 `.\gradlew.bat youerJar`로 빌드한 뒤 매번 별도 서버와 봇 두 대로 `ApiBench`의 `ToolChecks`를 실행했다.

| 수정 후 설정 | 통과 | 실패 | 원격 좌표 작업이 플레이어를 소유함 | 로컬 로그 |
|---|---:|---:|---|---|
| 기본 | 29 | 0 | 아니요 | `run/stage3check/verified-default/logs/latest.log` |
| ApiTest·ApiSecond 병렬 | 29 | 0 | 아니요 | `run/stage3check/verified-parallel/logs/latest.log` |
| 안전 모드 | 29 | 0 | 예 | `run/stage3check/verified-safe/logs/latest.log` |

세 설정 모두 종료 뒤 추가 클릭 0회, 기존 뷰 0개, 정리 콜백 1회, 다른 플러그인의 교체 메뉴 1개를 확인했다. 상자·페이지·모루 예약 직후 같은 클릭 안에서 플러그인을 껐다 켜도 이전 요청은 실행되지 않았다. 기존 평지 생성 오류와 ApiSecond 재활성화 경고는 남아 있다. 전체 API 및 시작·종료 시험은 통합 검증 단계에서 진행한다.

### 4. 작업 예약 예외가 발생하면 등록을 취소한다

- [x] [Tasks.submit](../src/main/java/blast/impl/Tasks.java#L93)에서 예약 중 예외가 발생하면 해당 등록을 취소하고 원래 예외를 다시 던진다. 위치의 월드와 엔티티 스케줄러는 등록 전 확인한다. 위치와 엔티티 반복 작업은 같은 예약·취소 처리 경로를 사용한다.
- [x] [ToolChecks.rejectedTasks](../bench/api/plugin/apitest/ToolChecks.java#L154)에서 예약 도중 취소, 원본 예외 객체 보존, 월드 누락, 실제 스케줄러의 거부를 검사했다. 기존 정상 반복, 명시적 취소, 엔티티 이동·제거, 전역 실행 시험도 통과했다.

#### 4단계 시험 기록

JDK 25.0.4.1과 `.\gradlew.bat youerJar`로 빌드했다. 3단계 서버 코드와 수정본에 동일한 시험 플러그인을 사용했다. 각 실행은 격리된 로컬 서버와 봇 두 대로 진행한 `ApiBench`의 `ToolChecks` 결과다.

| 설정 | 통과 | 실패 | 실패 경로 시험 후 잔여 등록 | 로컬 로그 |
|---|---:|---:|---:|---|
| 수정 전 기본 | 30 | 3 | 68 | `run/stage4check/baseline/logs/latest.log` |
| 수정 후 기본 | 33 | 0 | 0 | `run/stage4check/after/logs/latest.log` |
| 수정 후 ApiTest·ApiSecond 병렬 | 33 | 0 | 0 | `run/stage4check/parallel/logs/latest.log` |
| 수정 후 안전 모드 | 33 | 0 | 0 | `run/stage4check/safe/logs/latest.log` |

다른 작업이 없는 ApiSecond의 등록 집합을 직접 측정했다. 수정 전에는 좌표 조회 예외로 1개, 월드가 없는 위치로 `callLater`와 `repeat`를 각각 32회 호출해 64개, 유효한 위치의 일회성·반복 작업과 플레이어 반복 작업을 스케줄러가 거부해 3개가 남았다. 거부를 재현하려고 시험 서버에서 각 호출 동안만 내부 예약용 플러그인의 활성 상태를 껐다가 `finally`에서 복원했다.

수정 후에는 각 실패 경로에서 등록 수가 증가하지 않았고 사용자 코드 실행 횟수는 0회였다. 예약이 끝나기 전에 등록을 취소한 경우도 4틱 후 실행 0회였다. 기존 평지 생성 오류와 ApiSecond 재활성화 경고는 수정 전후 모두 기록됐다. 전체 API 및 시작·종료 시험은 통합 검증 단계에 남아 있다.

### 5. 가상 블록 조회를 한곳에서 처리한다

- [x] [PlayerViews.java](../src/main/java/blast/impl/PlayerViews.java#L172)의 `positions`가 차원과 청크를 조회하고 `fakes`가 해당 블록의 표시 목록을 찾는다. 기존 잠금 범위와 빈 맵 정리는 유지했다. 청크 전송 시 가상 블록이 있는 경우에만 전송용 맵을 만든다.
- [x] [ViewChecks.java](../bench/api/plugin/apitest/ViewChecks.java#L91)에서 플러그인 두 개의 표시를 두 순서로 해제하고, 다른 플레이어의 표시와 원본 복원을 확인했다. 같은 좌표에 오버월드는 다이아몬드 블록, 네더는 금 블록을 설정하고 봇이 두 차원을 왕복할 때 받은 블록 갱신 패킷을 검사했다.

#### 5단계 시험 기록

수정 전 4단계 서버 코드에 보강한 `ViewChecks`를 먼저 실행해 기본 설정에서 15건 모두 통과했다. 비교 로그는 `run/stage5check/baseline/logs/latest.log`에 있다. 수정 후 JDK 25.0.4.1에서 `.\gradlew.bat youerJar` 빌드에 성공했다.

가상 블록이 없는 32개 청크에서 조회와 해제를 반복한 뒤 해당 플레이어의 차원별 저장 맵에 남은 항목은 0개였다. 4,096개 블록 일괄 표시·해제, 청크 재전송, 재접속, 플러그인 종료 시험도 통과했다. 할당량과 처리 속도는 별도로 측정하지 않았다.

| 수정 후 설정 | ViewChecks 통과 | ToolChecks 통과 | 실패 | 로컬 로그 폴더명 순서 |
|---|---:|---:|---:|---|
| 기본 | 15 | 33 | 0 | `after`, `tasks-after` |
| ApiTest·ApiSecond 병렬 | 15 | 33 | 0 | `parallel`, `tasks-parallel` |
| 안전 모드 | 15 | 33 | 0 | `safe`, `tasks-safe` |

서로 다른 48개 시험을 세 설정에서 실행해 144회 모두 통과했다. 각 시험 묶음은 별도 로컬 서버와 봇 두 대로 실행했다. 로그 경로는 `run/stage5check/<폴더명>/logs/latest.log`다. 기존 평지 생성 오류는 여섯 실행 모두에서, ApiSecond 재활성화 경고는 ToolChecks에서 기록됐다.

## 검증 및 완료 판정

1. 시험 전용 코드로 종료와 예약의 순서를 제어한다. 실제 틱 스레드에서 다른 region의 완료를 기다리지 않는다. 재현에 임의의 대기 시간만 사용하지 않는다. 각 실패 경로는 수정 전 관찰값과 수정 후 기댓값을 기록하고 재현되지 않은 가설은 별도로 표시한다.
2. JDK 25에서 `저장소 루트`를 작업 폴더로 사용해 `.\gradlew.bat youerJar`를 실행한다. [API 시험 안내](../bench/README.md#L82)에 따라 시험 플러그인을 다시 빌드하고 격리된 서버에서 `ToolChecks`와 `ViewChecks`를 먼저 실행한다.
3. 기본 설정, 시험 플러그인의 `parallel` 설정, 안전 모드에서 각각 전체 ApiBench를 실행한다. 모든 설정에서 신규 시험이 실제 실행됐는지 확인하고 `APITEST DONE passed N, failed 0`과 종료 로그를 보관한다. 병렬 실행에만 해당하는 조건은 해당 설정에서 확인한다.
4. 별도 새 월드에 `api-lifecycle.jar`만 설치해 두 번 시작하고 매번 `LIFE DONE` 이후 정상 종료한다. 두 로그 모두 `LIFE FAIL`이 없고 서버가 멈추지 않아야 한다.
5. 항목별 커밋, 실행 설정, 통과·실패 수, 잔여 리소스 수와 로그 위치를 이 문서에 추가한다. 높은 우선순위의 재현 시험이 남거나 전체 시험에 실패하면 운영 투입 보류를 유지한다.

### 6단계 판정

청크 티켓 `fcd1f29f`, 모루 `cd5b2eb2`, 메뉴 종료 `78a86a11`, 예약 실패 `716ba656`, 가상 블록 `b6f2a0a3`을 포함한 서버에서 신규 회귀 시험 57회와 시작·종료 시험 34회가 통과했다. 전체 ApiBench에서는 기본·안전 모드의 기존 엔티티 시험이 실패해도 성공으로 집계됐다. [재현 절차와 로그 위치](integration-b6f2a0a3.md)를 참고해 오류 전달과 엔티티 생성 조건을 확인한 뒤 전체 시험을 다시 판정한다.

### 7단계 동기 작업 실패 전달

[CraftFuture](../src/main/java/org/bukkit/craftbukkit/scheduler/CraftFuture.java)는 호출 중 발생한 Throwable을 보관해 get()에서 ExecutionException의 원인으로 전달한다. Error는 스케줄러에도 다시 던져 기존 경고와 ServerExceptionEvent 경로를 유지한다. 직접 취소할 때도 cancel0()을 통해 대기자를 모두 깨운다. 무기한 대기와 제한 시간 대기를 분리하고 System.nanoTime()으로 남은 시간을 계산한다.

JDK 25에서 `.\gradlew.bat youerJar`로 빌드했다. 수정 전은 6단계 서버 JAR, 수정 후는 `1d9522b1`에 7단계 변경을 적용한 커밋 전 빌드다. 동일한 시험 플러그인과 봇 두 대로 ApiBench의 `-Donly=ParityChecks`를 실행했다.

| 서버 | 신규 5건 통과 | ParityChecks 전체 통과 / 실패 | 기존 엔티티 이동 시험 |
|---|---:|---:|---|
| 수정 전 기본 | 3 | 20 / 2 | 실패를 성공으로 집계 |
| 수정 후 기본 | 5 | 21 / 1 | 실패로 집계 |
| 수정 후 병렬 | 5 | 12 / 0 | 조건에 따라 제외 |
| 수정 후 안전 | 5 | 21 / 1 | 실패로 집계 |

[신규 시험](../bench/api/plugin/apitest/ParityChecks.java#L123)은 반환값과 null, 일반 예외, 단언 오류의 원인 보존과 반복 조회, 실행 전 취소, 1나노초 시간 초과 후 정상 완료를 검사한다. 수정 전에는 단언 오류와 시간 초과 검사가 실패했다. 수정 후 로그의 `expected sync assertion`은 의도한 오류다. 기존 엔티티 시험의 `AssertionError: refused`는 실제 실패이며 해당 시험과 엔티티 코드는 유지했다.

독립 시험에서 get() 대기자 두 명을 확인한 뒤 cancel(false)를 호출했다. CancellationException을 받은 대기자는 수정 전 0명, 수정 후 2명이었다. 수정 후 미완료 작업에서 0·음수·1나노초·1밀리초 제한 시간이 모두 만료됐고, 완료 후에는 시간 제한 0으로도 결과를 받았다.

로컬 기록은 `run/stage7check/` 아래 `build.log`, `before/api-gated/logs/latest.log`, `after/api-{gated,parallel,safe}/logs/latest.log`, `wait-{baseline,after}/WaitCheck.java` 및 같은 폴더의 `result.txt`에 있다. 전체 API와 재부팅 시험은 엔티티 문제를 처리한 뒤 다시 검증한다.

### 8단계 미로드 청크의 엔티티 등록

호환 모드에서 영역을 빌려도 청크가 엔티티를 추적할 수 있는 상태까지 로드된다는 보장은 없다. [EntityLookup](../src/main/java/ca/spottedleaf/moonrise/patches/chunk_system/level/entity/EntityLookup.java#L275)은 엔티티가 접근 가능한 상태로 바뀔 때 추적을 시작하고 [ServerLevel](../patches/net/minecraft/server/level/ServerLevel.java.patch#L2840)이 유효 상태를 설정한다. 추적이 시작되지 않으면 생성 직후의 순간이동도 거절된다.

[CraftWorld.addEntityWithPassengers](../src/main/java/org/bukkit/craftbukkit/CraftWorld.java#L1025)에서 호환 게이트를 보유하고 아직 로드되지 않은 청크에 엔티티를 추가할 때 기존 getChunkAt 경로를 사용한다. 각 탑승자의 실제 위치를 기준으로 처리한다. 이미 유효한 엔티티는 건너뛰고 제거된 엔티티를 위해 청크를 불러오지 않는다. 병렬 플러그인의 영역 소유 규칙과 월드 생성용 CraftLimitedRegion은 유지했다. 처음 방문하는 청크에서는 동기 로드 비용이 발생할 수 있다.

[회귀 시험](../bench/api/plugin/apitest/ParityChecks.java#L275)에서 갑옷 거치대를 생성만 한 뒤 출발 청크가 미로드 상태인지 확인한다. addEntity 직후 유효성과 주변 조회 결과를 검사하고 제거 후 사라지는지 확인한다. 기존 좀비 시험에도 spawn 직후 유효성 검사를 추가했다. 두 시험 모두 청크를 미리 불러오지 않는다.

7단계 서버에서 보강한 ParityChecks를 기본 모드로 실행한 결과 21건 통과, 2건 실패였다. 갑옷 거치대에서 `not tracked after add`, 좀비에서 `not tracked after spawn`이 발생했다. 수정 후에는 JDK 25로 `.\gradlew.bat youerJar`를 실행했다. 시험 JAR는 `325a0f14`에 8단계 변경을 적용한 커밋 전 빌드이며 SHA-256은 `0FF426780C1B0CD8F064FFFDC2475DA26078B7CEF8152FE62D3CBA3A7ED3CC9A`이다.

기본·안전 모드별로 일반 월드를 두 번 열었다. 첫 실행 각 8건, 같은 월드 재시작 각 9건으로 총 34건을 통과했고 네 번 모두 종료 코드가 0이었다. 블록·상자 저장, 갑옷 거치대 생성 및 이동 후의 저장 위치와 원래 위치에서의 제거를 확인했다.

#### 전체 ApiBench 재검증

6단계와 동일하게 설정별 새 로컬 서버와 봇 두 대를 사용했다. 시험 필터 없이 실행하고 성공 항목 이름을 6단계와 대조했다. 모드별 누락과 중복은 0건이었다.

| 설정 | 성공 집계 | 실패 | 동기 작업의 갑옷 거치대 등록 / 좀비 이동 |
|---|---:|---:|---|
| 기본 | 220 | 0 | 통과 / 통과 |
| 병렬 | 209 | 0 | 두 검사 모두 병렬 분기에서 제외 |
| 안전 | 220 | 0 | 통과 / 통과 |

기본·안전에서 좀비 생성 직후 유효성, 같은 월드 내 이동과 출발·도착 위치 조회, 네더 이동과 제거를 모두 확인했다. 병렬에서는 영역을 직접 구분해야 하므로 [기존 분기](../bench/api/plugin/apitest/ParityChecks.java#L213)를 유지했다. 성공 집계에는 조건에 따라 일찍 반환하는 항목도 포함된다.

서버 로그에서 단언 오류는 모드별로 7단계 시험이 의도한 `expected sync assertion` 한 건씩만 확인했다. 이전의 `refused`는 재발하지 않았다. [6단계에서 분석한 로그](integration-b6f2a0a3.md)는 별도로 남아 있다. 평지 생성 설정 오류는 모드별 1회, ApiSecond 재활성화 경고는 모드별 8회, 봇 재접속 시점의 연결 중단 IOException은 기본·안전 각 1회였다. 재접속 검사는 통과했다.

로컬 `run/stage8check/` 아래에 `build.log`, `before/api-gated/logs/latest.log`, `after/api-{gated,parallel,safe}/logs/latest.log`와 각 서버의 `bench-result.txt`, `life-{gated,safe}/`의 `life1.log`, `life2.log`, `result.txt`를 보관했다.
