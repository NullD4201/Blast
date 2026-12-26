# 성능 측정 도구

봇을 접속시켜 서버의 틱 속도와 청크 처리량을 측정합니다. Windows 전용입니다.

## 준비

1. `run/jars/`에 측정할 서버 jar와 바닐라 서버 jar(`vanilla-26.3.jar`)를 둡니다. 봇은 바닐라 서버의 패킷 코덱을 사용합니다.
2. `run/bench/<이름>/eula.txt`에 [Minecraft EULA](https://aka.ms/MinecraftEULA) 동의 내용을 저장합니다.
3. `JAVA_HOME`을 JDK 25로 지정합니다.

## 실행

```powershell
./bench/run.ps1 -Servers 'youer=run/jars/youer.jar','paper=run/jars/paper.jar' -Scenarios R,L -Cpu 16 -Repeat 3
```

결과는 `run/bench/results.jsonl`에 한 줄씩 추가되고, 서버 로그는 `run/bench/<이름>/bench-*.log`에 저장됩니다.
측정할 때마다 해당 폴더의 월드를 삭제하고 같은 시드로 새로 생성합니다.

## 시나리오

| 이름 | 내용 |
|---|---|
| I | 봇이 스폰 위 200블록 높이에 정지 |
| R | 스폰에서 출발해 사방으로 초당 20블록씩 이동 |
| L | 3,000블록 간격의 새 지역으로 순간이동한 뒤 초당 5.6블록씩 이동 |
| M | 스폰 주변의 블록과 생물 군계를 계속 변경하면서 봇 절반씩 번갈아 이동 |
| S | 흩어진 봇이 블록 설치·파괴, 텔레포트, 네더 이동, 사망, 재접속을 반복. 성능보다 안정성을 확인하는 시나리오 |

I와 R은 접속 후 15초를 기다린 뒤 측정하고, L은 순간이동 시점부터 측정합니다.

## 측정값

| 항목 | 의미 |
|---|---|
| `tps` | 봇이 받은 시간 패킷(20틱마다 1개)으로 계산한 평균 TPS. 멈춘 시간과 끊긴 봇도 포함 |
| `tps_by_10s` | 10초 구간별 TPS |
| `tps_min_100t` | 연속된 100틱 중 가장 느린 구간의 TPS |
| `max_time_gap_ms` | 시간 패킷 사이의 최대 간격. 정상값은 약 1000 |
| `chunks_per_s` | 모든 봇이 받은 청크 수의 합 / 초 |
| `view_fill`, `foot_fill` | 반지름 10청크 시야와 발밑 청크가 채워진 비율(1초마다 확인한 평균) |
| `corrections` | 서버가 봇의 위치를 되돌린 횟수 |
| `cpu_pct` | 측정 구간의 서버 CPU 사용률(논리 프로세서 1개 = 100%) |
| `peak_mem_gb` | 서버 프로세스의 최대 메모리 |

`-Cpu 4`는 물리 코어 4개, `-Cpu 16`은 첫 번째 CCD의 논리 프로세서 16개를 서버에 배정합니다.
봇은 두 번째 CCD에서 실행합니다. 이 배정은 Ryzen 9 9950X3D 기준이므로, 다른 CPU에서는 `BlastBench.java`의 마스크를 수정해야 합니다.

## 공유 패킷 검증

서버에 `-Dblast.verifyChunkPackets=true`를 지정하면, 재사용하는 청크 패킷을 매번 새로 만든 패킷과 바이트 단위로 비교합니다.
`BlastBench`를 `--scenario=M --jvm=-Dblast.verifyChunkPackets=true "--end-command=blast chunks"`로 실행하면 서버 로그 끝에 `mismatched=` 값이 기록됩니다.

## region 분할·병합 시험

`RegionTest.java`는 여러 스레드에서 청크를 추가하고 제거하면서, region이 동시에 두 스레드에서 실행되거나 데이터가 유실되지 않는지 확인합니다. 호환 게이트처럼 여러 region을 함께 점유했다가 놓는 동작도 포함합니다. 서버를 실행하지 않습니다.

```powershell
java -cp <서버 클래스패스> bench/RegionTest.java 25 false
```

마지막 인수를 `true`로 지정하면 월드를 나누지 않는 안전 모드를 시험합니다.

## 호환 게이트 시험

`gate/`에는 다른 region에 일부러 접근하는 플러그인과 모드가 있습니다. 아이템 유실, 직렬 대상 코드의 동시 실행, Mixin 규칙 적용 여부를 검사합니다.

| 결과물 | 내용 |
|---|---|
| `gate-plugin.jar` | 월드 생성·언로드, 텔레포트, 틱 중인 플레이어의 월드 이동, scoreboard, 비동기 이벤트를 region을 구분하지 않고 사용. 플레이어가 추방되면 실패 |
| `gate-parallel.jar` | Folia 지원을 선언한 플러그인. 동시에 실행되고 다른 region 접근은 거부되어야 함. 게이트를 점유한 스레드에서 허용된 접근은 `gated`로 따로 집계. 블록을 캐던 플레이어가 먼 곳으로 이동한 상황도 검사 |
| `gate-mod.jar` | 삽입 메서드별로 비활성화, 직렬, 병렬 규칙을 적용하는 모드. 인자가 바뀐 바닐라 메서드에 Mixin이 자동으로 맞춰지는지도 검사. 자주 언로드되는 청크도 여러 플레이어가 번갈아 사용 |

1. `bash bench/gate/build.sh <JDK 25 bin 폴더> <클래스 경로 인자 파일> <출력 폴더>`로 빌드합니다.
2. 플러그인 두 개는 `plugins/`, 모드는 `mods/`, `gate/mixins.yml`은 `blast-config/`에 복사합니다.
3. `BlastBench`를 `--scenario=S "--end-command=gatetest;gateparallel;gatemod;blast threads"`로 실행합니다. `;`로 구분한 명령어를 차례로 실행합니다.

서버 로그 끝에 `GATETEST plugin OK`, `GATETEST parallel OK`, `GATETEST mod OK`가 모두 기록되어야 통과입니다. `gate-parallel.jar`가 일부러 만드는 스레드 검사 오류는 정상입니다.

## Blast API 시험

`ApiBench.java`는 서버와 봇 2명을 실행하고, 시험 플러그인 `api/`가 API와 NMS 상속 몹·GUI를 검사합니다. 플러그인은 서버의 상태와 봇이 실제로 받은 패킷을 함께 확인합니다.

1. `bash bench/api/build.sh <JDK 25 bin 폴더> <클래스 경로 인자 파일> <출력 폴더>`로 빌드하고, `api-plugin.jar`와 `api-second.jar`를 `plugins/`에 복사합니다.
2. `java -cp <바닐라 클래스패스> bench/ApiBench.java <서버 폴더> <서버 jar> <포트>`로 실행합니다.

로그 끝에 `APITEST DONE passed N, failed 0`이 기록되어야 통과입니다. 기본 설정, 시험 플러그인을 `parallel`로 지정한 설정, 안전 모드에서 각각 실행합니다. 정지 시험(`FreezeChecks`)은 봇 근처와 멀리 떨어진 region에서 물, 몹, 게임 시간이 멈추는지와 `tick` 명령어를 확인합니다. 함수 시험(`FunctionChecks`)은 데이터 팩의 `minecraft:tick`, `minecraft:load` 함수가 region 수와 관계없이 서버 틱마다 한 번만 실행되는지 확인합니다. `ParityChecks`는 region을 모르는 플러그인이 Paper에서와 같은 결과를 얻는지 확인합니다. `-Donly=ParityChecks`처럼 클래스 이름을 지정하면 그 시험만 실행합니다.

`ToolChecks`를 실행할 때는 같은 빌드의 `api-plugin.jar`와 `api-second.jar`를 함께 사용합니다. 종료 검사마다 `plugins/ApiTest/`에 임시 JAR를 만들어 독립된 플러그인으로 로드하고 비활성화 후 파일을 지웁니다. 서버가 보관하는 비활성 플러그인 목록은 종료할 때까지 남습니다. 같은 인스턴스를 다음 틱 전에 다시 켜는 검사는 로더를 열어 둔 채 Blast API 소유자만 교체하는 시험 전용 경로입니다. 이 검사로 운영 중 플러그인 재로딩의 안전성을 판단할 수 없습니다.

봇 재접속을 반복하려면 내장 명령어를 활성화한 시험 서버에서 `java -Donly=SettingsChecks -DreconnectPairs=20 -cp <바닐라 클래스패스> bench/ApiBench.java <서버 폴더> <서버 jar> <포트>`를 실행합니다. 현재 소스와 함께 빌드한 시험 플러그인을 사용합니다. 한 쌍은 입장·퇴장 메시지를 끈 상태와 켠 상태에서 한 번씩 재접속합니다. 기본값은 1쌍입니다. 반복 횟수와 관계없이 집계에는 `settings: events.join_message, quit_message` 한 건으로 표시됩니다. 이 항목의 실행 여부와 서버 로그의 퇴장·로그인 횟수를 함께 확인합니다. 정상 실행에서 `Exception caught in connection`이나 `Bot shutdown timeout`, `Bot shutdown failed`가 나오면 원인을 확인합니다.

`api-lifecycle.jar`는 서버가 켜지고 꺼지는 동안의 동작을 확인합니다. 새 월드에서 이 플러그인만 설치해 서버를 두 번 실행하고, `LIFE DONE`이 기록되면 `stop`으로 종료합니다. 두 로그에 `LIFE FAIL`이 없어야 통과입니다.

## 모드 포털 시험

`compat/plugin/`은 실제 포털 모드를 설치한 서버에서 봇과 돼지를 이동시키고, 설치된 모드에 맞는 시험만 실행합니다. `compat/datapack/`에는 시험용 차원과 포털 설정이 있습니다.

1. `compat/plugin/apitest/ModPortalTest.java`를 `api/plugin/apitest/Checks.java`와 함께 컴파일하고, `compat/plugin/plugin.yml`을 포함한 jar를 `plugins/`에 복사합니다.
2. 시험할 모드와 의존성을 `mods/`에 복사합니다.
3. `java -cp <바닐라 클래스패스> bench/ApiBench.java <서버 폴더> <서버 jar> <포트> bench/compat/datapack`으로 실행합니다. 블록을 추가하는 모드에는 바닐라 봇이 접속할 수 없으므로 `-DnoBots=true`를 추가합니다.

통과 기준은 Blast API 시험과 같습니다.

## 메서드 재정의 시험

`compat/mod/`는 인자가 추가된 바닐라 메서드를 원래 형태로 재정의하는 모드입니다. 서버가 모드의 코드를 실행하는지, `super` 호출에서 추가 인자가 유지되는지 확인합니다.

1. **순정 NeoForge의 Minecraft jar를 클래스 경로의 맨 앞에 두고** `compat/mod/overridetest/`를 컴파일합니다. Blast의 클래스로 컴파일하면 실제 모드와 형태가 달라집니다.
2. `compat/mod/META-INF`를 포함한 jar를 `mods/`에 복사합니다.
3. `java -DnoBots=true -cp <바닐라 클래스패스> bench/ApiBench.java <서버 폴더> <서버 jar> <포트>`로 실행합니다. 통과 기준은 Blast API 시험과 같습니다.

## 옮겨진 메서드 목록 생성

`compat/MovedMethods.java`는 NeoForge와 Blast의 Minecraft jar를 비교해, 패치가 인자를 바꾼 메서드의 목록을 만듭니다. Mixin 자동 조정에 사용합니다. 모드가 재정의하는 메서드와 서버가 호출하는 메서드의 대응표도 함께 만듭니다.

```powershell
java -cp <asm;asm-tree> bench/compat/MovedMethods.java <NeoForge의 Minecraft jar> <Blast의 Minecraft jar> coremods/src/main/resources/blast/moved-methods.txt coremods/src/main/resources/blast/overridden-methods.txt
```

`is not called`로 출력되는 항목은 바닐라 하위 클래스가 원래 형태만 재정의한 경우입니다. 서버가 원래 형태를 호출하는지 확인해야 합니다.

`compat/MissingMembers.java`는 NeoForge에는 있지만 Blast에는 없는 메서드와 필드를 출력합니다. jar만 비교하므로 실행 중에 추가되는 메서드(`VanillaBridges`)도 누락으로 표시됩니다.

```powershell
java -cp <asm;asm-tree> bench/compat/MissingMembers.java <NeoForge의 Minecraft jar> <Blast의 Minecraft jar>
```

## 월드 생성 시험

`WorldGenTest.java`는 플레이어 없이 청크를 강제로 생성해 속도를 재고, 저장된 두 월드를 비교합니다. `<클래스패스>`는 `run/vanilla` 아래의 jar 전체입니다.

```powershell
java -cp <클래스패스> bench/WorldGenTest.java gen blast run/gen/blast run/jars/blast.jar 32
java -cp <클래스패스> bench/WorldGenTest.java compare run/gen/vanilla run/gen/blast
```

`32`는 청크 반지름이며 오버월드 4,096청크를 생성합니다. 바닐라도 장식(나무, 광물 등)은 생성 순서에 따라 결과가 달라지므로,
지형을 정확히 비교하려면 `gen` 명령 끝에 `-DMC_DEBUG_ENABLED=true -DMC_DEBUG_DISABLE_FEATURES=true`를 추가합니다.

`worldgen/`은 월드 생성 시험을 돕는 플러그인입니다. Paper API로 컴파일하고 `plugin.yml`을 포함한 jar를 `plugins/`에 복사합니다.

- 청크를 불러온 시각을 서버 로그에 `GENTIME <청크 수> <밀리초> <스레드 종류별 CPU 시간(밀리초)>`로 기록합니다. CPU 시간은 다른 프로그램이 실행 중일 때도 경과 시간보다 편차가 작습니다. `gen`이 출력하는 속도와 이 기록은 콘솔 명령어의 처리 시간을 포함하므로, 서버끼리 속도를 비교할 때는 아래의 `-Dgentime.run`을 사용합니다. 반지름이 32가 아니면 `-Dgentime.radius=<반지름>`을 추가합니다.
- `-Dgentime.run=<반지름>`을 추가하면 플러그인이 청크를 직접 요청해 속도를 재고 서버를 종료합니다. 새 월드에서 `WorldGenTest` 없이 서버만 실행합니다. `GENRUN cold`는 서버 시작 직후의 1,024청크, `GENRUN warm`은 그 뒤에 생성한 `4 × 반지름²`청크의 결과입니다.
- `-Dgentime.order=<반지름>`을 추가하면 차원마다 청크를 하나씩 차례로 생성하고 서버를 종료합니다. `paper-global.yml`의 `worker-threads`를 1로 설정하면 생성 순서가 고정되어 장식까지 비교할 수 있습니다.
- `-Dgentime.freeze=true`를 추가하면 서버가 시작될 때 `ServerTickManager#setFrozen`으로 틱을 정지합니다. `gen`은 `tick freeze`를 직접 실행하므로 필요하지 않습니다. 다른 방법으로 생성한 월드를 비교할 때 추가하지 않으면, 생성이 끝난 뒤에 흐른 물이 차이로 나타납니다.

## 콘솔 번역 검사

`translate/TranslatorCheck.java`는 콘솔 번역 목록의 형식과 중복을 검사합니다. 로그 파일을 함께 지정하면 번역된 줄의 수와 줄마다 걸리는 시간도 측정하고, `-Dunknown=true`를 추가하면 번역이 없는 문장을 출력합니다. 서버를 실행하지 않습니다.

```powershell
javac -encoding UTF-8 -d <출력 폴더> youerlauncher/src/main/java/blast/launcher/LogTranslator.java bench/translate/TranslatorCheck.java
java "-Dstdout.encoding=UTF-8" -cp <출력 폴더> TranslatorCheck youerlauncher/src/main/resources/lang/console_ko_KR.txt <로그 파일>
```
