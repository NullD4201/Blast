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
