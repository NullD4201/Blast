# Blast 6단계 통합 검증

2026-12-27 · 기준 커밋 `b6f2a0a3` · **6단계 당시 운영 투입 보류**

이 문서는 수정 전 기록이다. 후속 수정과 재검증 결과는 [7·8단계 기록](fix-plan-b16154c8.md)을 참고한다.

[1~5단계 수정](fix-plan-b16154c8.md)의 신규 회귀 시험 19건은 세 설정에서 모두 통과했다. 같은 월드를 다시 여는 시험도 통과했다. 그러나 기존 동기 작업 시험에서 좀비 순간이동이 거절됐고, 기본·안전 모드 모두 이 실패를 성공으로 집계했다. 원본 시험의 실패 0건 표시는 신뢰할 수 없다.

## 실행 조건

- Windows, JDK 25.0.4.1, Minecraft 26.3, NeoForge 26.3.0.119. 저장소 루트에서 `.\gradlew.bat youerJar` 성공. [시험 안내](../bench/README.md#L82)에 따라 ApiTest, ApiSecond, ApiLife를 다시 컴파일했다. PortalEventChecks에서 Unsafe 경고 2건이 발생했다.
- 서버 파일은 `projects/youer/build/libs/blast-26.3-b6f2a0a3-server.jar`이며 SHA-256은 `203C1ACF08620590208BA176F4DC2E6DC8BAC2707E9A7649D09424E841041160`이다.
- 전체 [ApiBench](../bench/ApiBench.java)는 시험 필터 없이 설정별 새 서버에서 실행했다. 127.0.0.1에 봇 두 대를 연결하고 내장 명령어와 평지 월드 blastkept를 활성화했다. 병렬 설정은 ApiTest와 ApiSecond에 적용했다.

## 전체 API 결과

| 설정 | 원본 집계 성공 / 실패 | 성공으로 집계된 단언 실패 | 신규 회귀 통과 | 저장 / 언로드 이벤트 |
|---|---:|---:|---:|---:|
| 기본 (gated) | 214 / 0 | 1 | 19 / 19 | 4 / 9 |
| 병렬 (parallel) | 204 / 0 | 해당 시험 제외 | 19 / 19 | 4 / 7 |
| 안전 (safe) | 214 / 0 | 1 | 19 / 19 | 4 / 9 |

신규 시험은 청크 티켓 4건, 모루 2건, 메뉴 종료 6건, 예약 실패 4건, 가상 블록 3건이다. 설정·명령어 검사도 모드별로 38건 기록됐다. 세 서버 모두 정상 종료했다. [APISTOP](../bench/api/plugin/apitest/EventChecks.java#L321)은 표준 오류로 출력해 ERROR로 표시된다. 언로드 수에는 종료 전 이벤트도 포함된다.

[병렬 분기](https://github.com/NullD4201/Blast/blob/b6f2a0a329a169d90a1e14d431bfbcfddafa65eb/bench/api/plugin/apitest/ParityChecks.java#L149)에서 퇴장·리스폰·동기 및 비동기 작업·명령어·함수·월드 관련 10건을 제외한다. [월드 생성 검사](../bench/api/plugin/apitest/EventChecks.java#L125)처럼 조건에 따라 일찍 반환하는 경우도 있어 성공 표시 632건을 모두 검증된 통과로 간주하지 않았다.

틱 간격 120개에서 중앙값과 95백분위수는 기본 50.1 / 50.6ms, 병렬 50.0 / 51.1ms, 안전 50.0 / 51.2ms였다. 이 수치로 다수 접속 환경의 처리량을 판단할 수 없다.

## 실패 재현과 원인 구분

원본 `api-gated/logs/latest.log` 603~605행과 `api-safe/logs/latest.log` 594~596행에서 같은 작업의 성공 표시와 스케줄러 경고가 연이어 나왔다.

~~~text
APITEST ok   sync task: entities show changes at once
Task #21 for ApiTest v1.0 generated an exception
java.lang.AssertionError: refused
~~~

1. [ParityChecks](https://github.com/NullD4201/Blast/blob/b6f2a0a329a169d90a1e14d431bfbcfddafa65eb/bench/api/plugin/apitest/ParityChecks.java#L210)는 홈에서 X축으로 12,000블록 떨어진 곳에 좀비를 생성하고 체력을 확인한다. 같은 월드의 15,000블록 지점으로 보내는 첫 순간이동이 거절돼 이후 위치와 네더 이동, 제거 검사는 실행되지 않았다.
2. [sync 호출](https://github.com/NullD4201/Blast/blob/b6f2a0a329a169d90a1e14d431bfbcfddafa65eb/bench/api/plugin/apitest/ParityChecks.java#L51)은 Future의 결과를 기다린다. [CraftFuture.run](https://github.com/NullD4201/Blast/blob/b6f2a0a329a169d90a1e14d431bfbcfddafa65eb/src/main/java/org/bukkit/craftbukkit/scheduler/CraftFuture.java#L88)은 Exception만 저장하고 finally에서 작업을 완료 처리한다. AssertionError는 Error이므로 스케줄러에 경고가 남지만 [get](https://github.com/NullD4201/Blast/blob/b6f2a0a329a169d90a1e14d431bfbcfddafa65eb/src/main/java/org/bukkit/craftbukkit/scheduler/CraftFuture.java#L68)은 저장된 예외가 없어 null을 반환한다. 이 시험의 정상 반환값도 null이다.

서버 JAR은 유지하고 임시 플러그인 두 종류로 `-Donly=ParityChecks`를 실행했다. 첫 실험은 sync에 전달하는 Callable에서 AssertionError를 원인으로 보존한 IllegalStateException을 던지고 이동 직전 상태를 기록했다. 두 번째는 여기에 생성 직전 `at.getChunk()` 한 줄을 추가했다.

| 실험 | 출발 / 목적지 청크 로드 | 좀비 isValid / isDead | 기본 성공 / 실패 | 안전 성공 / 실패 |
|---|---|---|---:|---:|
| 오류 전달 및 상태 기록 | 아니요 / 아니요 | false / false | 16 / 1 | 16 / 1 |
| 출발 청크 선로드 추가 | 예 / 아니요 | true / false | 17 / 0 | 17 / 0 |

[CraftEntity](../src/main/java/org/bukkit/craftbukkit/entity/CraftEntity.java#L358)는 유효하지 않은 엔티티의 순간이동을 거절한다. 이번 재현에서는 출발 청크 로드 여부에 따라 생성된 좀비의 유효성이 달라졌다. 미로드 청크에서 생성할 때 서버가 보장할 동작을 확인하기 전까지 시험에 선로드만 추가해 문제를 종결하지 않는다.

## 시작·종료 및 저장 검증

설정별 새 일반 월드에 api-lifecycle.jar만 설치했다. 매번 LIFE DONE 이후 stop을 입력하고 두 번째 부팅에서 같은 월드를 사용했다. 가까운 블록과 먼 블록, 상자 슬롯, 이동하거나 새로 생성한 갑옷 거치대의 저장 상태를 확인했다.

| 설정 | 첫 부팅 통과 | 재부팅 통과 | LIFE FAIL | 종료 코드 |
|---|---:|---:|---:|---|
| 기본 | 8 | 9 | 0 | 0, 0 |
| 안전 | 8 | 9 | 0 | 0, 0 |

## 기타 로그 분석

- **평지 설정** — 전체 시험마다 한 번씩 `No key layers in MapLike[{}]`가 기록됐다. [ApiBench](../bench/ApiBench.java#L255)는 평지를 지정하지만 생성 설정은 기본값인 빈 객체로 남긴다. 별도 기본 모드 첫 부팅에서 빈 객체로 재현했고, 평원 생물군계와 기반암 1층·흙 2층·잔디 블록 1층을 명시하자 오류가 사라졌다. 두 실행 모두 8건 통과했으며 위 34건에서 제외했다.
- **ApiSecond 재활성화** — 설정마다 활성화 9회 중 최초를 제외한 8회에 미등록 클래스 로더 경고가 발생했다. [ToolChecks](../bench/api/plugin/apitest/ToolChecks.java#L347)가 같은 인스턴스를 다시 켠다. [플러그인 관리자](../src/main/java/io/papermc/paper/plugin/manager/PaperPluginInstanceManager.java#L248)는 비활성화 시 로더를 닫고 등록을 해제하며 [활성화 시](../src/main/java/io/papermc/paper/plugin/manager/PaperPluginInstanceManager.java#L195) 다시 등록하면서 경고한다. 실제 재로딩 안전성은 별도 인스턴스로 확인해야 한다.
- **봇 연결 종료** — 기본·안전에서 각각 한 번 Netty 연결 중단 IOException이 기록됐다. [연속 재접속 검사](../bench/api/plugin/apitest/SettingsChecks.java#L284) 중 봇 소켓을 닫는 시점과 겹쳤고 이후 재접속과 검사는 성공했다. 인과관계는 확정하지 않았다.

## 증거 위치와 재검증 조건

로컬 `run/stage6check/` 아래에 빌드 기록과 원본 로그를 보관했다. 서버 월드와 임시 플러그인, 로그는 커밋에서 제외했다.

- `build.log`, `api-{gated,parallel,safe}/` 아래의 `logs/latest.log`, `api.log`, `bench-result.txt`
- `diagnostic/`, `preload/` 각각의 `ParityChecks.java` 및 `api-{gated,safe}/logs/latest.log`
- `life-{gated,safe}/`의 `life1.log`, `life2.log`, `result.txt` 및 평지 대조군 `flat-empty/`, `flat-explicit/`

후속 작업에서는 동기 작업의 단언 실패가 Future 호출자와 시험 집계에 전달되는지 먼저 검증한다. 이후 미로드 청크의 생성 계약과 로드된 청크의 이동 동작을 독립적으로 검사한다. 세 설정의 전체 시험과 재부팅 시험을 다시 실행해 성공 집계와 서버 예외 로그가 일치하는지 확인한 뒤 운영 투입을 재판정한다.
