# 15단계 로컬 부하 시험

Windows 32논리 CPU 시험기용이다. JDK 25, Python 3, psutil(시험 버전 7.2.2)을 사용한다. 저장소 루트에서 실행한다. 0~15는 서버, 16~31은 봇에 배정한다. 다른 CPU 토폴로지에서는 [BlastBench](../BlastBench.java)의 affinity와 실행기 검사를 먼저 조정한다.

실행기는 `run/stage15/<회차>`를 새로 만든다. 기존 폴더를 재사용하지 않는다. 봇은 127.0.0.1:29715에만 접속한다. 서버는 오프라인 인증 및 화이트리스트 해제 상태이므로 외부에 노출하지 않는다. 기본 실행에 사용하는 `run/bench/api-gated/libraries`와 사용자가 동의한 eula.txt, 바닐라 26.3 클래스 경로 `run/gen/cp.txt`, 플러그인 컴파일용 `run/gate.args`는 [기존 시험 안내](../README.md)를 따라 준비한다. 운영 월드, 로그인 정보 또는 외부 서버 주소를 입력하지 않는다.

~~~powershell
$jar = "projects/youer/build/libs/blast-26.3-f7b38528-server.jar"
$root = "run/stage15"
python -B -m unittest discover -s bench/load -v
python -B bench/load/run.py $jar newI10-1 newI25-1
# T 측정에만 사용하는 플러그인
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$root/probe" bench/load/probe/LoadProbe.java
jar cf "$root/loadprobe.jar" -C "$root/probe" . -C bench/load/probe plugin.yml
python -B bench/load/run.py $jar denseT10-1 spreadT10-1
# 전체 시험을 종료한 뒤 수치만 추출
python -B bench/load/export.py $root "$root/report"
~~~

회차명은 조건, 시나리오, 인원(10·25·50·60·100), 하이픈과 회차 번호를 붙인다. 예를 들어 `newL60-1`을 먼저 실행하고 `replayL60-1`로 같은 경로를 다시 측정한다. 각 호출에서 인수 순서대로 실행하며 서버 기동과 종료를 포함한다. 출력을 확인하고 중단된 경우 상태 점검 전에는 다음 구간으로 넘어가지 않는다.

| 조건 | 내용 |
|---|---|
| new, heap12 | 새 월드 8GiB 또는 12GiB. I 정지, R 한 지점에서 확산, L 분산 탐험, M 블록·청크 변경, S 복합 안정성 |
| replay, replay12 | 같은 시나리오·인원의 new 1회차에서 저장한 월드의 복사본. 플레이어 저장 파일과 세션 잠금은 복사하지 않는다. 생성된 영역 밖에서는 새 청크가 생성될 수 있다. |
| verify | M에서만 캐시 패킷 대조를 켜고 종료 직전 blast chunks 결과를 검사한다. |
| dense, spread | T 혼합 모의 시험. 고정 작업 지점을 12블록 또는 640블록 간격으로 배치한다. |
| saved | T의 spread 1회차 월드 사본을 640블록 간격으로 다시 측정한다. |

T는 100명 기준 30명이 초당 5.6블록씩 방사형으로 이동하고 25명은 블록 상호작용, 20명은 몹 생성, 15명은 호퍼·상자 작업을 수행한다. 마지막 10명 그룹에서 10·30·50초에 한 명씩 강제 재접속한다. 작은 집단은 인덱스 비율에 따라 반올림 차이가 있다. 동일 위치에 상자와 호퍼를 다시 설치하면 기존 블록과 같아 설치가 생략될 수 있다. 몹 생성은 실제 PvP, 호퍼는 거래·모드 제작, 블록 동작은 보호 플러그인 시험을 대체하지 않는다.

T에서만 LoadProbe가 콘솔 명령으로 5초마다 전역 스케줄러와 Blast의 대표 리전 통계를 읽는다. 같은 리전을 고정 추적하지 않는다. 각 표본은 직전 약 5초의 TPS, 틱 시간 p95(ms), 틱 수다. 봇 기준 10초 구간과 별도로 인접한 두 5초 TPS의 산술평균도 중단 판단에 사용한다. 어느 한 지표든 15 미만이 세 구간 연속이면 해당 회차를 저장하고 다음 자동 실행을 중단한다. 접속·복귀 불일치, 서버 오류, 비정상 종료 및 패킷 불일치도 확인한다. 새로 실행할 때 이전 회차의 중단 이력을 직접 검토한다.

`disk.ps1 -Samples 55`는 별도 PowerShell에서 시험 중 실행하는 선택 계측이다. 10초 간격으로 호스트 볼륨의 읽기·쓰기 평균 지연(ms)을 수집한다. 작업이 없던 구간은 빈칸이다. latest_gc는 가장 최근 갱신된 GC 로그로, 해당 구간의 전속 작업을 보장하지 않는다. 원본 로그와 월드는 로컬에만 둔다.

## 15-1단계 · 힙과 프로파일 비교

[결과와 시험 배치](../../docs/benchmarks/stage15-1-profile.md)를 먼저 확인한다. 32개 논리 CPU의 번호와 캐시 배치가 같은 호스트용이다. 위와 같은 준비 파일에 더해 저장 시험에는 15단계 newL60-1, newS60-1, spreadT25-1 중 해당하는 원본 월드와 metrics.json이 필요하다. 실행 형식은 `배치:힙GiB:방식:회차`다. 새 회차 번호를 사용하고 동시에 실행하지 않는다.

~~~powershell
python -B bench/load/study.py $jar wide:16:base:replayL60-1 wide:16:base:replayS60-1
python -B bench/load/study.py $jar wide:16:profile:spreadT25-1 wide:16:profile:savedT25-1
$study = "run/stage15-1"
javac -d "$study/jfrtool" bench/load/JfrSummary.java
java -cp "$study/jfrtool" JfrSummary "$study/wide16-profile-spreadT25-1"
python -B bench/load/export.py $study "$study/report"
~~~

배치는 cache, plain, wide를 쓴다. 힙은 8·12·16·24·32 중 하나이며 실행 전 가용 RAM이 힙보다 6GiB 이상 많아야 한다. base는 기본 종료, profile은 서버 JFR 기록이다. S·T에서만 fin으로 송신 종료 후 EOF 수신, reset으로 로컬 시험 소켓 강제 리셋을 선택할 수 있다. reset에서 연결 오류가 나면 정상적으로 검토 대기 상태로 중단한다. CUT부터 동일 봇 BACK까지의 경과 시간은 재접속 대기를 포함한다. 분석용 로그와 JFR은 외부에 올리지 않는다.

## 15-3단계 · 분산 활동용 지형 준비와 청크 대기 계측

이 절은 위와 같은 JDK 25, 32개 논리 CPU 배치, LoadProbe와 라이브러리를 쓴다. $jar는 blast.ChunkWait 이벤트를 포함한 시험용 빌드로 지정한다. 격리된 서버를 한 번에 하나씩 실행한다. 640블록과 1,280블록 배치의 월드를 따로 생성한다. 두 월드는 모두 시드 20261222에서 시작한다.

~~~powershell
$dir = "run/stage15-3"
New-Item -Type Directory -Force $dir
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$dir/classes" bench/load/terrain/TerrainPrep.java
jar cf "$dir/terrain.jar" -C "$dir/classes" . -C bench/load/terrain plugin.yml
python -B bench/load/prepare.py $jar
python -B bench/load/prepare.py $jar --separate
python -B bench/load/study.py $jar wide:24:fresh:spreadT25-1 wide:24:prepared:spreadT25-1
python -B bench/load/study.py $jar wide:24:steady:spreadT25-1 wide:24:apart:spreadT25-1
javac -d "$dir/jfrtool" bench/load/JfrSummary.java bench/load/ChunkWaitSummary.java
Get-ChildItem "$dir/load/*/metrics.json" | ForEach-Object {
    java -cp "$dir/jfrtool" ChunkWaitSummary $_.Directory.FullName
}
python -B bench/load/route_report.py
python -B bench/load/export.py "$dir/load" "$dir/report"
~~~

- 준비 서버는 127.0.0.1:29718에서 비동기로 최대 256개씩 요청한다. 원점 반경 34청크의 정사각형과 25·50·60·100명 시나리오의 거점별 반경 12청크 정사각형을 합친다. 정상 종료와 로그 검사를 거친 복제 원본만 사용한다. 실제 부하 서버에는 준비 플러그인을 설치하지 않는다.
- [run.py](run.py)의 ROUTES에 배치별 시야·시뮬레이션 거리, 구획 크기, 로드 한도가 있다. fresh는 신규, prepared는 사전 생성 후 기본 설정, steady와 apart는 동일한 설정으로 거점 간격을 달리한다. 25→50→60→100명 순서로 이전 회차의 중단 여부를 확인하고 확대한다. 같은 조건을 반복하려면 끝 번호를 바꾼다.
- 계측은 서버 JVM의 `-Dblast.bench.traceChunkWaits=true`와 [waits.jfc](waits.jfc)를 함께 사용한다. 데이터를 수집하지 않을 때는 두 옵션을 모두 뺀다. JFR 원본은 공유하지 않는다.
- 활동 구간 안에서 시작·완료된 플레이어별 청크 요청만 집계한다. load는 로드 요청부터 로드 확인까지, stored와 generate는 다음 단계 요청부터 완전한 청크 확인까지다. 두 번째 단계 요청 시 저장 상태가 FULL이면 stored, 나머지는 generate다. 실제 계산, 큐 순서와 다음 틱에서의 확인 지연이 포함된다. 요청 전 속도 제한 대기, 취소된 요청, 구간 경계에 걸친 요청은 빠진다. 단계별 p95를 합산하지 않는다.
- regions.csv는 요청 시점의 리전 ID별 통계와 전체(all)를 포함한다. ID는 회차 간 비교할 수 없고 -1은 리전 미확인이다. routes.csv의 worst100은 해당 단계 요청 100건 이상인 리전별 p95 중 최댓값이다. busy는 LoadProbe 대표 리전으로 요청 리전 ID와 일치한다고 가정하지 않는다.

## 15-4단계 · 이동에 따른 리전 병합과 분리

[15-3단계](#15-3단계--분산-활동용-지형-준비와-청크-대기-계측)와 같은 준비 파일을 사용한다. 이전 단계의 월드와 플러그인을 덮어쓰지 않는다. $jar에 15-4단계 서버 빌드를 지정한다. 검증 대상 설정은 [run.py](run.py)의 ROUTES에 정의한다.

~~~powershell
$dir = "run/stage15-4"
New-Item -Type Directory -Force $dir
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$dir/classes" bench/load/terrain/TerrainPrep.java
jar cf "$dir/terrain.jar" -C "$dir/classes" . -C bench/load/terrain plugin.yml
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$dir/probe" bench/load/probe/LoadProbe.java
jar cf "$dir/loadprobe.jar" -C "$dir/probe" . -C bench/load/probe plugin.yml
python -B bench/load/prepare.py $jar --crossing
python -B bench/load/prepare.py $jar --crossing --separate
python -B bench/load/prepare.py $jar --crossing --close
python -B bench/load/study.py $jar wide:24:bridge:spreadT25-1 wide:24:recheck:spreadT25-1
python -B bench/load/study.py $jar wide:24:near:spreadT25-1 wide:24:adaptive:spreadT25-1
javac -d "$dir/jfrtool" bench/load/JfrSummary.java bench/load/ChunkWaitSummary.java
Get-ChildItem "$dir/load/*/metrics.json" | ForEach-Object {
    java -cp "$dir/jfrtool" ChunkWaitSummary $_.Directory.FullName
}
python -B bench/load/crossing_report.py
python -B bench/load/export.py "$dir/load" "$dir/report"
~~~

모든 조건에서 시야 거리 10, 구획 지수 2를 유지한다. 배치에 따라 거점 간 이동 구간을 포함한 원본을 별도로 준비한다. 부하 시험 인원은 25, 50, 60, 100 순서로 이전 회차의 중단 기준을 확인하고 늘린다. 동일 조건 재실행 시 회차 번호를 변경한다.

| 이름 | 거점 간격 | 시뮬레이션 거리 | 플레이어당 초당 / 동시 로드 | 시험 옵션 |
|---|---:|---:|---:|---|
| cross | 640 | 10 | 35 / 6 | 없음 |
| near | 640 | 3 | 35 / 6 | 없음 |
| limited | 640 | 3 | 25 / 2 | 없음 |
| adaptive | 640 | 3 | 35 / 6 | paceDistantLoads |
| close | 320 | 3 | 35 / 6 | paceDistantLoads |
| bridge | 1,280 | 10 | 35 / 6 | 없음 |
| recheck | 1,280 | 10 | 35 / 6 | recheckLinks |

- 지형 준비 시 각각 320, 640, 1,280블록에 해당하는 20, 40, 80청크 간격을 사용한다. 이동 봇은 첫 거점의 Z축에서 6블록 떨어진 곳에서 출발한다. 5~37초 동안 +X 방향으로 초당 20블록 이동을 요청하고 39초에 원점 근처로 돌아온다. 1,280블록 배치에서는 중간 지점까지 이동한다.
- LoadProbe는 5초마다 플레이어 스케줄러에서 서버 좌표와 두 거점 ID를 조회한다. 두 ID는 원자적 스냅샷이 아니므로 JFR 기록과 대조한다. 서버 표본 10개 이상, 경로 표본 5개 이상, 시작점 부근·500블록 이상 이동·원점 복귀를 검사한다.
- [crossing_report.py](crossing_report.py)는 positions.csv와 crossings.csv를 만든다. changes.csv는 회차별 폴더에 둔다. 분리 한 번에 대상별 여러 행이 생기므로 원본 리전 ID별로 묶는다. 전체 병합 횟수에는 플레이어가 없는 임시 리전도 포함된다. pair_merge_ms와 pair_split_ms는 최초 관측한 두 거점의 ID 변화를 추적한다. 분리 후 별개 ID를 관측하지 못한 경우 분리 시각을 비워 둔다.
- 대기 시간 표의 paced는 load 중 한 번에 한 건으로 제한한 경우를 따로 집계한 부분집합이다. 합산하지 않는다. [crossing.jfc](crossing.jfc)는 20ms 간격의 실행 표본도 기록한다. JfrSummary에 두 번째 인자로 waits.jfr을 주면 분석할 수 있다. 이 설정에서 GC와 객체 할당은 기록하지 않으므로 GC는 gc.log에서 확인한다.

## 15-5 전역 틱과 반복 이동

15-4의 준비 지형 3종과 동일한 CPU 배치를 사용한다. 변경된 LoadProbe를 다시 빌드해 run/stage15-5/loadprobe.jar에 두고 JDK 25로 실행한다. 서버의 traceGlobal 계측은 기본으로 꺼져 있다.

```powershell
$b = "run/stage15-5"
python -B bench/load/study.py $jar wide:24:farboth:spreadT25-1
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/ChunkWaitSummary.java bench/load/GlobalSummary.java
Get-ChildItem "$b/load/*/metrics.json" | ForEach-Object {
    java -cp "$b/jfrtool" ChunkWaitSummary $_.Directory.FullName
    java -cp "$b/jfrtool" GlobalSummary $_.Directory.FullName
}
python -B bench/load/repeat_report.py
python -B bench/load/export.py "$b/load" "$b/report"
```

- city, town, far는 각각 320/3, 640/3, 1280/10(블록 간격/시뮬레이션 거리)이다. 시야 10, 리전 격자 지수 2, 로드 35/6이다. 접미사 없음은 두 옵션을 끈 상태, pace는 원거리 로드 제한만, split은 연결 재검사만, both는 둘 다 적용한다. pool은 both에서 리전 틱 스레드를 12개로 지정한다.
- 세 명이 15-4 이동을 함께 수행하고 60초에 반대편 출발점으로 순간이동한 뒤 65~97초에 역방향으로 움직인다. 99초에 다시 원점으로 복귀한다. 두 이동 모두 세 명의 위치를 검사한다. 대표 거점 쌍은 첫 이동자의 표본을 사용한다. 첫 표본부터 합쳐져 있거나 분리를 확인할 수 없으면 해당 시각은 빈칸이다.
- repeat.csv는 회차별, scheduler.csv는 10초별 통계다. late는 예정 시각 대비 전역 틱 시작 지연, work는 틱 내 경과 시간, missed는 한 번에 추가로 넘긴 주기 수다. gc_overlap은 시작 지연 10ms 이상인 틱 중 추정 대기 구간과 GC 정지가 겹친 수다. JFR 이벤트 기록 시점을 틱 종료로 근사하므로 인과관계를 단정할 수 없다.

### 호퍼 작업 순서 검증

15-5 판정에는 citylocal, townlocal, farlocal에 위 접미사를 붙인다. 예를 들어 wide:24:townlocalboth:spreadT100-1로 실행한다. cityshort, townshort는 각각 localboth에서 시야만 5로 줄인다. view_fill의 분모도 달라진다.

- 기존의 setblock 두 건과 item replace 명령 한 건은 콘솔에서 요청한 순서대로 완료되지 않을 수 있다. 기존 조건은 진단용으로 남겼다. repeat.csv는 로그에 not a container가 있으면 review로 표시한다. 과거 metrics.json의 review에는 이 검사가 없다.
- local 조건은 콘솔 전용 LoadProbe가 시험 월드의 담당 리전에서 상자·호퍼를 준비한 뒤 슬롯 0에 돌 16개를 넣고 즉시 확인한다. 7초부터 10초마다 작업하며 시각·봇 번호 쌍을 모두 대조한다. 100명일 때 15명 × 12번이다. 누락·중복 시 다음 시험을 중단한다. 상자로의 최종 이송량이나 실제 운영 플러그인의 동작은 검사하지 않는다. 시험 전용 서버에서만 사용한다.

### 고밀도 비교

city와 town에서 아래 접미사는 모두 localboth 기준으로 호퍼 검증과 두 옵션을 유지한다. 한 번에 한 서버만 실행하며 서로 다른 회차 번호를 쓴다.

| 접미사 | 시야 | 격자 지수 | 플레이어별 초당 로드 / 동시 로드 |
|---|---:|---:|---:|
| localboth | 10 | 2 | 35 / 6 |
| short | 5 | 2 | 35 / 6 |
| small | 10 | 1 | 35 / 6 |
| smooth | 10 | 2 | 12 / 1 |
| light | 7 | 2 | 8 / 1 |

[15-5 결과](../../docs/benchmarks/stage15-5-global.md)에서 100명 회차별 비교와 시험 한계를 확인할 수 있다.

## 15-6 고밀도와 재접속

15-5와 동일한 지형·CPU 배치·JDK를 사용한다. 아래 명령은 새 시험 폴더에서 실행한다. 기존 폴더는 덮어쓰지 않는다. $jar에는 15-6 서버 경로를 지정한다.

```powershell
$b = "run/stage15-6"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
python -B bench/load/study.py $jar wide:24:cityfin:spreadT100-1 wide:24:citydual:spreadT100-1
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/GlobalSummary.java bench/load/ChunkWaitSummary.java bench/load/DenseSamples.java
Get-ChildItem "$b/load/*/metrics.json" | ForEach-Object {
    java -cp "$b/jfrtool" ChunkWaitSummary $_.Directory.FullName
    java -cp "$b/jfrtool" GlobalSummary $_.Directory.FullName
    java -cp "$b/jfrtool" DenseSamples $_.Directory.FullName
}
python -B bench/load/repeat_report.py --dense
python -B -m unittest discover -s bench/load
javac -d "$b/jfrtool" src/main/java/blast/region/SpawnPhases.java bench/load/SpawnPhasesTest.java
java -cp "$b/jfrtool" SpawnPhasesTest false
java "-Dblast.region.phaseSpawns=true" -cp "$b/jfrtool" SpawnPhasesTest true
```

city·town은 15-5 localboth, far는 localpool을 기반으로 한다. fin은 FIN 후 EOF까지 읽는 대조군이다. early는 earlyPacing, phase는 phaseSpawns, dual은 둘 다 켠다. 아래 변경도 FIN으로 종료한다.

| 접미사 | 시야 | 시뮬레이션 | 로드 / 동시 | 새 옵션 |
|---|---:|---:|---:|---|
| nearby | 10 | 2 | 35 / 6 | 둘 다 |
| balanced | 7 | 3 | 18 / 2 | 둘 다 |
| reduced | 7 | 2 | 18 / 2 | 둘 다 |
| steady | 7 | 2 | 10 / 1 | 둘 다 |
| steadybase | 7 | 2 | 10 / 1 | 끔 |
| wide | 10 | 2 | 10 / 1 | 둘 다 |

cyclefin·cycleclose는 4~114초 사이 2초마다 한 명씩 56번 재접속한다. farreset은 강제 리셋을 6번 요청하는 계측 검사용이다. 별도로 실행하고 오류 중단 및 포트 대조를 확인한다. traceDisconnect는 로컬 시험용으로만 사용한다. fault_matches는 동일 루프백 포트에서 종료 요청 후 2초 내 발생한 예외 건수다. DenseSamples는 측정 첫 30초와 나머지를 구분하며 호출 경로가 중첩되므로 항목을 합산하지 않는다.

## 15-7 안정화 후 10분 측정

15-6 준비 월드와 동일한 환경에서 시험용 플러그인을 다시 빌드한다. 월드를 변경하는 콘솔 전용 플러그인이므로 복제한 로컬 서버에서만 실행한다. 한 번에 한 서버만 실행하고 이전 실행의 오류나 중단 사유를 먼저 확인한다.

```powershell
$b = "run/stage15-7"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
python -B bench/load/study.py $jar wide:24:citysoak:spreadT100-1 wide:24:townsoak:spreadT100-1
python -B bench/load/study.py $jar wide:12:farsoak:spreadT100-1 wide:12:farrange:spreadT100-1
python -B bench/load/soak_report.py
python -B -m unittest discover -s bench/load
```

- city·town·far는 320·640·1,280블록 간격이며 틱 스레드는 각각 기본 7·7·지정 12개다. 시야 7, 로드 10/1, 시뮬레이션 거리 2가 기준이다. range는 거리 5로 변경한다. cityrotate와 townrotate는 시뮬레이션 거리 2에서 phaseSpawns를 켠다. 안정화 300초 및 측정 600초 후 이동을 멈춰 60초간 수신 회복을 확인한다. JFR은 사용하지 않는다.
- 초기 60개 틱 보고를 제외한다. 100명 중 세 명은 60초마다 방향을 바꿔 순간이동과 640블록 이동을 반복하고 일반 이동 봇은 60초마다 속도를 반전한다. 위치 표본으로 15회 이동·복귀를 확인한다. 전체 재접속은 45회, 호퍼 투입 검사는 1,350건이다. 측정 구간의 재접속 최대 시간은 앞의 15회를 제외한다.
- 접속 중인 봇이 1초마다 받은 청크 좌표로 현재 발밑과 반경 7청크 원판을 확인한다. longest는 발밑 청크가 비었던 최장 연속 표본 수다. settle_s는 정지 후 전원의 시야가 마지막 표본까지 계속 채워진 첫 초다. 서버 전송과 실제 클라이언트 렌더링은 다를 수 있다.
- Bot80 거점에서 X축으로 1·4청크 떨어진 곳에 양, 밀 16포기, 돌 64개가 든 호퍼와 상자, 램프를 둔다. 5초마다 전원을 전환하기 직전에 직전 요청 상태와 비교한다. 양의 생존 틱, 작물 성장 단계 합, 상자로 옮긴 돌의 누계를 확인한다. 측정 전부터 설치하므로 시작 시점에 이미 이송이 끝날 수 있다.
- soak.csv의 before_max와 after_first·after_last는 측정 중 GC 직전 최대 힙 및 처음·마지막 120초의 GC 직후 힙 중앙값(MiB)이다. peak_mem_gb는 서버 프로세스의 최대 작업 집합(GiB)이다. farms.csv는 두 거리의 측정 구간 120개 표본을 집계한다.

## 15-8 중앙 광장과 분산 거점

15-7의 farrange 환경에서 JFR 실행 표본을 기록한다. 최신 LoadProbe를 아래처럼 빌드한다. $jar는 시험할 서버 경로다. 기존 결과를 보존하려면 새 회차 번호를 쓴다.

```powershell
$b = "run/stage15-8"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
python -B bench/load/study.py $jar wide:12:plazabase:spreadT100-1 wide:12:spreadbase:spreadT100-1
python -B bench/load/plaza_report.py
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
Get-ChildItem "$b/load/*/metrics.json" | ForEach-Object {
    java -cp "$b/jfrtool" PlazaSamples $_.Directory.FullName
}
```

plaza는 중앙 광장, spread는 1,280블록 분산이다. 두 배치 모두 이름 끝에 base(96블록·로드 10/1), track(48·10/1), load(96·16/2), tuned(48·16/2)를 붙인다. 광장은 이동 경로 대신 서버의 광장 인원 표본을 검증하고 재접속을 매 20초의 12초 지점에 진행한다. [결과](../../docs/benchmarks/stage15-8-plaza.md)와 [설정 예시](../../docs/benchmarks/stage15-8-settings.md)를 참고한다.

## 15-9 다중 거점

15-8과 같은 15-6 서버 JAR 및 15-4 준비 월드를 쓴다. 루프백 시험 복제본에서만 실행한다. 각 회차마다 가용 RAM은 최대 힙보다 6GiB 이상 많고 디스크는 20GiB 이상 남아 있어야 한다. 성능 보호 조건으로 멈추면 해당 회차의 metrics.json과 로그를 검토하고 부하를 늘리지 않는다.

~~~powershell
$b = "run/stage15-9"
$jar = "projects/youer/build/libs/blast-26.3-4d959d70-server.jar"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
python -B -m unittest discover -s bench/load
python -B bench/load/study.py $jar wide:12:townstagger:spreadT100-1
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
Get-ChildItem "$b/load/*/metrics.json" | ForEach-Object {
    $d = $_.Directory.FullName
    java -cp "$b/jfrtool" PlazaSamples $d | Set-Content "$d/profile.txt" -Encoding utf8
}
python -B bench/load/hub_report.py
~~~

회차 이름의 city는 320블록, town은 640블록이다. wide 다음 숫자는 최대 힙(GiB), 마지막 숫자는 반복 번호다. 같은 폴더를 재사용할 수 없다. 시야/시뮬레이션 거리 7/5, 격자 지수 2, 리전 스레드 12개, 로드 16/2가 기준이다.

| 접미사 | 변경점 |
|---|---|
| hub | 15-8 spreadload에서 간격만 변경 |
| stagger | hub에서 phaseSpawns 켬 |
| finehub | stagger에서 격자 지수 1 |
| hubfour | stagger에서 거리 7/4 |
| compact | stagger에서 거리 5/4 |
| compactthree | stagger에서 거리 5/3 |
| minview | stagger에서 거리 4/4 |

report/trials.csv에는 측정 중 GC 정지 합계(ms), 첫 번째 이동 봇이 관측한 두 지점의 유효 표본 수와 리전 ID 일치 횟수, JFR 전·후반 실행 표본 수가 들어간다. profile.txt가 없으면 JFR 열이 빈다. report/farms.csv에는 1·4청크 장치 결과를 기록한다. 이전 단계와 같은 판정 기준을 사용한다.

## 15-10 거점별 소속 리전과 개체 수

[15-9](#15-9-다중-거점)의 월드와 같은 준비 절차를 사용한다. 아래 예시는 최종 빌드의 320블록 기준 회차다. 시험 전 메모리와 로그를 확인하고 하나씩 실행한다. 같은 폴더가 있으면 새 반복 번호를 쓴다.

~~~powershell
$b = "run/stage15-10"
$jar = "projects/youer/build/libs/blast-26.3-e6f92ab7-server.jar"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
python -B -m unittest discover -s bench/load
python -B bench/load/study.py --trace-hubs $jar wide:8:citycompact:spreadT100-5
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
Get-ChildItem "$b/load/*/metrics.json" | ForEach-Object {
    $d = $_.Directory.FullName
    java -cp "$b/jfrtool" PlazaSamples $d | Set-Content "$d/profile.txt" -Encoding utf8
}
python -B bench/load/cluster_report.py
~~~

- citycompact는 320블록, towncompact는 640블록이다. 5번은 기본 경로, 6번은 --fast-caps, 7번은 --fast-goals, 8번은 두 플래그를 모두 --trace-hubs 뒤에 추가한다. 번호는 저장용이다. 실제 옵션은 명령으로 지정한다. 옵션을 지원하는 빌드에서만 사용한다.
- --trace-hubs는 100명 T 시험의 고정 거점 60곳에 리전 소유 스레드 작업을 예약한다. 5초마다 각 거점의 리전 ID와 그 리전 전체의 개체 수, 플레이어 수, 직전 5초 처리 시간 p95(ns)를 기록한다. 비동기 작업이라 같은 번호의 관측 시각에도 차이가 있을 수 있다.
- samples.csv의 regions는 고정 거점들이 속한 서로 다른 리전 수, largest는 가장 많은 고정 거점을 포함한 리전의 거점 수다. 같은 리전의 수치를 더하지 않고 해당 리전 표본의 항목별 최댓값을 기록한다. p95가 없는 경우 빈칸으로 둔다. trials.csv의 busy는 기존 대표 리전이고 over50과 over100은 5초별 대표 p95가 각각 50·100ms를 초과한 횟수다.
- engine.json은 입력 JAR 해시와 요청 옵션을 기록한다. 기록 기능을 추가하기 전의 회차는 해당 열이 비어 있다. 시험 JAR 자체가 옵션을 지원하는지는 별도로 확인한다.

## 15-11 · 거점 간격과 이동 후 리전 재분리

[측정 결과와 판정](../../docs/benchmarks/stage15-11-topology.md). JDK 25, 앞에서 만든 gate.args와 15-4의 terrain.jar, close·terrain·separate 월드를 사용한다. middle 월드가 없을 때만 prepare를 실행한다. 결과 폴더는 매회 새로 만든다. 아래는 동일한 서버 빌드로 960블록의 두 조건을 비교하는 예다.

~~~powershell
$b = "run/stage15-11"
$base = "projects/youer/build/libs/blast-26.3-e6f92ab7-server.jar"
$jar = "projects/youer/build/libs/blast-26.3-0e6189d6-server.jar"
if (!(Test-Path run/stage15-4/middle)) { python -B bench/load/prepare.py --crossing --middle $base }
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
python -B -m unittest discover -s bench/load
python -B bench/load/study.py --trace-hubs $jar wide:8:middlepath:spreadT100-3
python -B bench/load/study.py --trace-hubs --split-gaps $jar wide:8:middlepath:spreadT100-4
Get-ChildItem "$b/load/*/metrics.json" | ForEach-Object {
    $d = $_.Directory.FullName
    java -cp "$b/jfrtool" PlazaSamples $d | Set-Content "$d/profile.txt" -Encoding utf8
}
python -B bench/load/topology_report.py
~~~

citypath·townpath·middlepath·farpath는 각각 320·640·960·1,280블록이다. 번호는 결과 구분용이며 옵션은 --split-gaps로 직접 지정한다. 1번은 기존 서버, 2번은 신규 서버에 옵션을 켠 조건이다. 당시 1·2번은 18b1caf1의 LoadProbe로 측정했다. 현재 프로브는 3·4번과 같이 이동 경로도 기록한다. 집계 결과는 run/stage15-11/report에 저장한다.

## 15-12 · 704~896블록 경계 시험

[결과와 해석](../../docs/benchmarks/stage15-12-topology.md). 15-11과 같은 준비물과 서버 JAR을 사용한다. 15-4에 해당 gap 월드가 없을 때만 준비한다. --heap은 월드 생성 프로세스의 최대 힙이며 부하 시험은 wide:8로 고정한다. 1·4번은 기본값, 2·3번은 옵션을 켜고 실행한다. 중단 시 기존 결과를 보존하고 미실행 조건만 선택한다.

~~~powershell
$b = "run/stage15-12"
$jar = "projects/youer/build/libs/blast-26.3-0e6189d6-server.jar"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
foreach ($d in 704,768,832,896) {
    if (Test-Path "run/stage15-4/gap$d/complete") { continue }
    $heap = if ($d -eq 704) {16} else {12}
    python -B bench/load/prepare.py --crossing --boundary $d --heap $heap $jar
    if ($LASTEXITCODE) { throw "World $d" }
}
foreach($n in 1,2,3,4){
    $distances = if($n -in 1,3){704,768,832,896}else{896,832,768,704}
    $opt = @()
    if($n -in 2,3){$opt += '--split-gaps'}
    foreach($d in $distances){
        $label="wide8-gap${d}path-spreadT100-$n"
        $dir="$b/load/$label"
        python -B bench/load/study.py --trace-hubs @opt $jar "wide:8:gap${d}path:spreadT100-$n"
        if($LASTEXITCODE){throw "Check $label"}
        java -cp "$b/jfrtool" PlazaSamples $dir | Set-Content "$dir/profile.txt" -Encoding utf8
        if($LASTEXITCODE){throw "Check $label"}
        python -B bench/load/topology_report.py --boundary
        if($LASTEXITCODE){throw "Check $label"}
        Import-Csv "$b/report/trials.csv"|Where-Object label -eq $label|Format-Table label,tps,busy_pass,busy_p95_max,regions_mean,splits,separated_55s,agree_55s,tick_pass|Out-String -Width 200
    }
}
~~~

run/stage15-12/report에 매회 누적 집계한다. 15-11 결과는 --boundary 없이 별도로 집계한다.

## 15-13 · 고밀도 거점 틱 비용

[결과와 한계](../../docs/benchmarks/stage15-13-dense.md). 패치가 적용된 소스와 서버 JAR, 15-11·12의 월드, gate.args가 필요하다. 엔진 변경 뒤에는 README의 setup 절차로 생성 소스를 갱신하고 youerJar를 빌드한다. 아래 JAR 경로는 실제 시험 파일이며 재빌드 시 새 경로로 바꾼다. 시험용 API 플러그인은 현재 소스의 bench/api/build.sh로 다시 만든다.

~~~powershell
$b = "run/stage15-13"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
python -B -m unittest discover -s bench/load
python -B bench/load/check_dense.py
$ErrorActionPreference='Stop'
$jar="projects/youer/build/libs/blast-26.3-5cdd7a06-server.jar"
foreach($n in 1,2,3,4){
    $routes = if($n -in 1,3){'citypath','townpath','gap896path','middlepath'}else{'middlepath','gap896path','townpath','citypath'}
    $opt = if($n -in 2,3){'--dense-ticks'}else{'--no-dense-ticks'}
    foreach($tag in $routes){
        $label="wide8-$tag-spreadT100-$n"
        $dir="$b/load/$label"
        python -B bench/load/study.py --trace-hubs $opt $jar "wide:8:${tag}:spreadT100-$n"
        if($LASTEXITCODE){throw "Check $label"}
        java -cp "$b/jfrtool" PlazaSamples $dir | Set-Content "$dir/profile.txt" -Encoding utf8
        if($LASTEXITCODE){throw "Check $label"}
        python -B bench/load/dense_report.py
        if($LASTEXITCODE){throw "Check $label"}
        Import-Csv "$b/report/trials.csv"|Where-Object label -eq $label|Format-Table label,dense_ticks,tps,busy_pass,busy_p95_max,regions_mean,over50,worker_peak_mean,tick_pass|Out-String -Width 200
    }
}
~~~

--no-dense-ticks와 --dense-ticks 모두 15-13 폴더에 기록한다. 이 옵션을 생략하면 기존 간격 시험 경로를 사용한다. 최신 JFR 도구에서 nearest 키는 nearestPlayer와 nearestPlayerDistance를 모두 포함한다. 결과는 run/stage15-13/report에 누적한다. 같은 번호의 기존 결과는 덮어쓰지 않는다.

## 15-14 · 엔티티와 디스폰 검색

[시험 결과와 적용 범위](../../docs/benchmarks/stage15-14-entities.md). 15-13과 같은 월드와 빌드 준비가 필요하다. setup으로 생성한 소스에 DespawnSearch 호출이 있는지 확인한 후 서버를 빌드한다. 예시 JAR 경로는 이번 시험 파일이다. 재빌드할 때는 새 파일로 교체한다. 새 폴더에서 정식 1~4번과 소환 생략 7·8번을 재현한다.

~~~powershell
$b = "run/stage15-14"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
python -B -m unittest discover -s bench/load
python -B bench/load/check_despawn.py
$ErrorActionPreference='Stop'
$jar="projects/youer/build/libs/blast-26.3-c9035852-server.jar"
foreach($n in 1,2,3,4){
    $routes = if($n -in 1,3){'citypath','townpath','gap896path','middlepath'}else{'middlepath','gap896path','townpath','citypath'}
    $opt = @()
    if($n -in 2,3){$opt += '--prune-despawn'}
    foreach($tag in $routes){
        $label="wide8-$tag-spreadT100-$n"
        $dir="$b/load/$label"
        python -B bench/load/study.py --trace-hubs --census @opt $jar "wide:8:${tag}:spreadT100-$n"
        if($LASTEXITCODE){throw "Check $label"}
        java -cp "$b/jfrtool" PlazaSamples $dir | Set-Content "$dir/profile.txt" -Encoding utf8
        if($LASTEXITCODE){throw "Check $label"}
        python -B bench/load/entity_report.py
        if($LASTEXITCODE){throw "Check $label"}
        Import-Csv "$b/report/trials.csv"|Where-Object label -eq $label|Format-Table label,prune_despawn,tps,busy_pass,busy_p95_max,regions_mean,over50,worker_peak_mean,tick_pass|Out-String -Width 200
    }
}
foreach($n in 7,8){
    $dir="$b/load/wide8-citypath-spreadT100-$n"
    python -B bench/load/study.py --trace-hubs --census --omit-zombie-wave $jar "wide:8:citypath:spreadT100-$n"
    if($LASTEXITCODE){throw "Check $dir"}
    java -cp "$b/jfrtool" PlazaSamples $dir | Set-Content "$dir/profile.txt" -Encoding utf8
    if($LASTEXITCODE){throw "Check $dir"}
    python -B bench/load/entity_report.py
    if($LASTEXITCODE){throw "Check $dir"}
}
~~~

--census는 거점 80의 30초별 지역 집계와 전 서버 이벤트를 수집한다. --prune-despawn은 서버의 검색 옵션만 켠다. --omit-zombie-wave는 320블록 기본값에서만 허용하며 명령 소환을 생략한다. run/stage15-14/report의 entities.csv는 표본 60~180의 개체 스냅샷이다. 각 표본의 total과 chunks 및 ticking_chunks는 유형마다 반복하므로 합산하지 않는다. events.csv는 표본 66~180의 직전 30초 이벤트 증가량이다. 과거 JAR 탐색용 5·6번은 정식 비교에서 제외한다.

## 15-15 · 자정과 시험 좀비 수를 고정한 AI·자연 스폰 비교

[결과와 한계](../../docs/benchmarks/stage15-15-focus.md). 앞선 시험의 준비 월드와 JDK 25, gate.args가 필요하다. 패치를 적용한 생성 소스에서 서버를 다시 빌드한 후 JAR 경로를 맞춘다. 1번은 기본, 2번은 옵션이며 두 조건 모두 fixedMobs를 사용한다. 각 거점의 좀비 20마리를 재생성하지 않고 30초마다 검사한다.

~~~powershell
$b = "run/stage15-15"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
python -B -m unittest discover -s bench/load
python -B bench/load/check_focus_ai.py
python -B bench/load/check_focus_spawn.py
$ErrorActionPreference='Stop'
$jar="projects/youer/build/libs/blast-26.3-8fd70c2b-server.jar"
foreach($pair in 'citypath:1','citypath:2','townpath:2','townpath:1','gap896path:1','gap896path:2','middlepath:2','middlepath:1'){
    $tag,$n=$pair.Split(':')
    $opt=if($n -eq '2'){'--focus-ticks'}else{'--no-focus-ticks'}
    $label="wide8-$tag-spreadT100-$n"
    $dir="$b/load/$label"
    python -B bench/load/study.py --trace-hubs --census $opt $jar "wide:8:${tag}:spreadT100-$n"
    if($LASTEXITCODE){
        if(!(Test-Path "$dir/metrics.json")){throw "Check $label"}
        $m=Get-Content "$dir/metrics.json" -Raw | ConvertFrom-Json
        if($m.review -or !$m.slow -or $m.label -ne $label){throw "Check $label"}
        Write-Output "No increase: $label flagged slow"
    }
    java -cp "$b/jfrtool" PlazaSamples $dir | Set-Content "$dir/profile.txt" -Encoding utf8
    if($LASTEXITCODE){throw "Check $label"}
    python -B bench/load/entity_report.py --focus
    if($LASTEXITCODE){throw "Check $label"}
    Import-Csv "$b/report/trials.csv"|Where-Object label -eq $label|Format-Table label,focus_ticks,tps,busy_pass,busy_p95_max,regions_mean,over50,worker_peak_mean,tick_pass|Out-String -Width 200
}
~~~

--focus-ticks와 --no-focus-ticks를 생략하면 기존 15-14 경로가 사용된다. slow 조건에 걸린 회차는 실패로 집계한다. 인원은 100명으로 유지하고 review 또는 실행 오류가 있으면 중단한다. 점검 후 다시 실행할 때는 완료된 회차를 목록에서 제외한다. 결과는 run/stage15-15/report에 누적된다.

## 15-16 · 소유권 구획 비교

[측정 결과](../../docs/benchmarks/stage15-16-ownership.md). 15-15와 같은 JDK 25, 서버 JAR, 준비 월드, gate.args 환경에서 실행한다. 회차 번호 1은 격자 지수 2, 회차 번호 2는 지수 1이다. 완료된 회차는 목록에서 제외한다. 서버는 하나씩 실행한다.

~~~powershell
$b="run/stage15-16"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java;if($LASTEXITCODE){exit 1};jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml;if($LASTEXITCODE){exit 1};javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
if($LASTEXITCODE){exit 1}
python -B -m unittest discover -s bench/load
if($LASTEXITCODE){exit 1}
$ErrorActionPreference='Stop'
$jar="projects/youer/build/libs/blast-26.3-8fd70c2b-server.jar"
foreach($pair in 'gap896path:1','gap896path:2','middlepath:2','middlepath:1','townpath:1','townpath:2','citypath:2','citypath:1'){
    $tag,$n=$pair.Split(':')
    $grid=if($n -eq '2'){1}else{2}
    $label="wide8-$tag-spreadT100-$n"
    $dir="$b/load/$label"
    python -B bench/load/study.py --trace-hubs --census --no-focus-ticks --split-gaps --ownership-grid $grid $jar "wide:8:${tag}:spreadT100-$n"
    if($LASTEXITCODE){
        if(!(Test-Path "$dir/metrics.json")){exit 1}
        $m=Get-Content "$dir/metrics.json" -Raw | ConvertFrom-Json
        if($m.review -or !$m.slow -or $m.label -ne $label){exit 1}
        Write-Output "No increase: $label flagged slow"
    }
    java -cp "$b/jfrtool" PlazaSamples $dir | Set-Content "$dir/profile.txt" -Encoding utf8
    if($LASTEXITCODE){exit 1}
    python -B bench/load/entity_report.py --ownership
    if($LASTEXITCODE){exit 1}
    Import-Csv "$b/report/trials.csv"|Where-Object label -eq $label|Format-Table label,grid,separated_55s,tps,busy_pass,busy_p95_max,regions_mean,over50,worker_peak_mean,tick_pass|Out-String -Width 200
}
~~~

run/stage15-16/report에 결과가 누적된다. --ownership-grid는 --trace-hubs --census --no-focus-ticks --split-gaps와 함께 사용한다. 거점 80에서 측정한 격자 지수와 요청값이 다르거나 21개 관측값이 누락되면 집계가 중단된다.

## 15-17 · 좌표·진행 방향 변경 및 자동 저장 비교

[결과](../../docs/benchmarks/stage15-17-autosave.md). 15-16의 준비 월드, JDK 25와 gate.args 환경을 사용한다. 계측 코드가 들어간 소스에서 youerJar를 빌드하고 실제 JAR 경로로 바꾼다. 회차 1은 저장 분산 끔, 2는 켬이다. 양쪽 모두 격자 지수 1과 1,200틱 저장 주기를 사용한다. 완료한 회차는 실행 목록에서 제외한다.

~~~powershell
$b="run/stage15-17"
New-Item -ItemType Directory "$b/probe" -Force
javac -proc:none --release 25 -encoding UTF-8 '@run/gate.args' -d "$b/probe" bench/load/probe/LoadProbe.java
if($LASTEXITCODE){exit 1}
jar cf "$b/loadprobe.jar" -C "$b/probe" . -C bench/load/probe plugin.yml
if($LASTEXITCODE){exit 1}
javac -d "$b/jfrtool" bench/load/JfrSummary.java bench/load/PlazaSamples.java
if($LASTEXITCODE){exit 1}
python -B -m unittest discover -s bench/load
if($LASTEXITCODE){exit 1}
$ErrorActionPreference='Stop'
$jar="projects/youer/build/libs/blast-26.3-57297337-server.jar"
foreach($pair in 'gap896path:1','gap896path:2','middlepath:2','middlepath:1','townpath:1','townpath:2','citypath:2','citypath:1'){
    $tag,$n=$pair.Split(':')
    $opt=if($n -eq '2'){'--pace-autosave'}else{'--no-pace-autosave'}
    $label="wide8-$tag-spreadT100-$n"
    $dir="$b/load/$label"
    python -B bench/load/study.py --trace-hubs --census --no-focus-ticks --split-gaps --ownership-grid 1 $opt $jar "wide:8:${tag}:spreadT100-$n"
    if($LASTEXITCODE){
        if(!(Test-Path "$dir/metrics.json")){exit 1}
        $m=Get-Content "$dir/metrics.json" -Raw | ConvertFrom-Json
        if($m.review -or !$m.slow -or $m.label -ne $label){exit 1}
        Write-Output "No increase: $label flagged slow"
    }
    java -cp "$b/jfrtool" PlazaSamples $dir | Set-Content "$dir/profile.txt" -Encoding utf8
    if($LASTEXITCODE){exit 1}
    python -B bench/load/entity_report.py --saves
    if($LASTEXITCODE){exit 1}
    Import-Csv "$b/report/trials.csv"|Where-Object label -eq $label|Format-Table label,separated_55s,tps,busy_pass,busy_p95_max,regions_mean,over50,save_saved,save_deferred,save_overdue,tick_pass|Out-String -Width 200
}
~~~

본시험이 끝나면 별도 1봇 복구 시험으로 실제 연기와 재개를 확인한다. 이 시험은 테스트 서버의 저장 예산을 의도적으로 소진한다. 새 출력 폴더와 기존 복구 시험용 캐시가 필요하다.

~~~powershell
python -B bench/recovery/check.py $jar "$b/pressure" pressure
~~~
