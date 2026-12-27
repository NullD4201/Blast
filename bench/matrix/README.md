# 13단계 조합 재현

Windows PowerShell에서 저장소 루트를 사용한다. 격리용 새 출력 경로만 사용한다. 시험에 쓰는 계정 두 개는 합성 계정이다. 운영 서버 또는 실제 팩 폴더에 설치하지 않는다. 운영자 역할의 Bot01은 월드 변경 권한이 있다.

## 준비

- JDK 25, Python 3.11 이상, 로컬 Gradle 및 NeoForge 26.3.0.119 개발 캐시, 서버 빌드와 [12단계 후보](../../docs/stage12-recovery-5cf12b9b.md)가 필요하다. 배포 JAR, 사용자 자료, EULA 동의 파일은 저장소에 포함하지 않는다.
- 로컬에 run/bench/c-a 아래 mods, plugins(시민 NPC와 LuckPerms의 라이브러리 포함), libraries, eula.txt를 준비한다. run/gen/cp.txt는 일반 봇의 Minecraft 클래스 경로, run/gate.args는 Bukkit 플러그인 컴파일 인수다.
- check.py는 12단계의 JAR 및 조합별 파일 해시를 검사한다. 일반 봇을 포함한 각 기동 로그를 별도로 남긴다. 서버 정원은 기본 20이며 마지막 인수로 2를 전달하면 정원 경계 시험이다. C·D는 일반 봇의 NeoForge 요구 거절을 확인한 뒤 전용 클라이언트로 진행한다.
- prepare.ps1은 개발 클라이언트의 실행 인수만 내보낸다. 개발 자산 캐시 상태에 따라 Gradle의 자산 준비 작업이 원격 메타데이터를 확인할 수 있다. 게임은 desktop.py에서 매번 새로 만든 비활성 Windows 데스크톱에서만 실행한다. 클라이언트별 임시 폴더를 분리하고 NoCapture로 마우스 캡처를 취소한다. 게임 내부 API로만 조작한다.
- 한 조합의 서버가 종료된 다음 그 조합의 다음 회차를 실행한다. 각 출력 폴더의 run.log, server.log 및 Bot00.log, Bot01.log를 확인한다. 프로세스 종료 코드만으로 시나리오를 통과 처리하지 않는다. 크래시, 스레드 위반, 권한 우회나 데이터 유실이 발생하면 확대를 멈추고 재현 자료를 보존한다.

## 실행 순서

아래 명령은 새 환경에서 각 회차를 개별 실행하는 예시다. 이미 사용한 출력 폴더가 있으면 중단한다. B와 F에서는 금 블록만 검사한다. E는 D의 설치 단독 시험 직후에 복제한다.

~~~powershell
$jar = "projects/youer/build/libs/blast-26.3-5cf12b9b-server.jar"
$base = "run/stage13check"
python bench/matrix/check.py $jar "$base/cap2" A 2
python bench/matrix/check.py $jar "$base/A20" A
python bench/matrix/check.py $jar "$base/B" B
python bench/matrix/check.py $jar "$base/C" C
python bench/matrix/check.py $jar "$base/D" D
.\bench\matrix\prepare.ps1
python bench/matrix/desktop.py $jar C seed seed
python bench/matrix/desktop.py $jar C verify verify
python bench/matrix/desktop.py $jar D seed seed
python bench/matrix/desktop.py $jar D extra extra
python bench/matrix/desktop.py $jar D control control
python bench/matrix/desktop.py $jar D rollback rollback
python bench/matrix/safe.py
python bench/matrix/desktop.py $jar B mixed mixed
python bench/matrix/desktop.py $jar D mixed mixed
python bench/matrix/desktop.py $jar E mixed mixed
.\bench\matrix\probe.ps1
python bench/matrix/desktop.py $jar F probe mixed
python bench/matrix/assess.py
~~~

mixed는 같은 좌표에서 공기 확인 → 설치 → 파괴 → 재설치 → 기록 조회 → 되돌리기 → 실제 블록 대조 순서를 3회 반복한다. assess.py는 조합별 완료 로그와 상태 표식을 검사한다. 표식이 없으면 미판정으로 남기며, 불일치나 미판정이 있으면 종료 코드 1을 반환한다. 시험 대상 빌드에는 알려진 실패가 있다.

동일 조합에서 포털과 가방을 확인하는 별도 회차는 아래 순서로 실행한다. 첫 회차의 메뉴 상태를 확인한 뒤 다음 회차로 넘어간다.

~~~powershell
python bench/matrix/desktop.py $jar D bag bag
python bench/matrix/desktop.py $jar D final final
~~~

## 13-2단계 회귀 시험

정상 종료된 13단계 시험 전용 B·D·E·F 서버에서 새 폴더로 각각 복사한다. 기존 13단계 결과와 비교할 수 있게 원본 서버와 로그는 변경하지 않는다. PowerShell에서 아래 예시처럼 사용한다. 각 회차가 끝난 후 종료 코드와 로그를 확인한다. SnapshotProbe는 시험 좌표의 블록을 직접 바꾸는 전용 플러그인이다. F 복제본에서만 사용한다.

~~~powershell
$jar = "projects/youer/build/libs/blast-26.3-f0090511-server.jar"
$env:BLAST_MATRIX_ROOT = "run/stage13-2-replay"
if (Test-Path $env:BLAST_MATRIX_ROOT) { throw "Use a new test directory" }
foreach ($case in "B","D","E","F") {
    $dest = "$env:BLAST_MATRIX_ROOT/$case/server"
    New-Item -ItemType Directory $dest | Out-Null
    Get-ChildItem -Force "run/stage13check/$case/server" |
        Where-Object { $_.Name -notin "logs","crash-reports","YouerBackups" } |
        Copy-Item -Destination $dest -Recurse -Force
}
.\bench\matrix\prepare.ps1 -Target "$env:BLAST_MATRIX_ROOT/client2"
python bench/matrix/desktop.py $jar B mixed mixed
python bench/matrix/desktop.py $jar D mixed mixed
python bench/matrix/desktop.py $jar E mixed mixed
python bench/matrix/desktop.py $jar F probe mixed
python bench/matrix/assess.py
.\bench\matrix\snapshot.ps1
python bench/matrix/desktop.py $jar F snapshot snapshot
python bench/matrix/reload.py $jar
Remove-Item Env:BLAST_MATRIX_ROOT
~~~

assess.py는 혼합 롤백 및 F의 설치·파괴 이벤트를 검사한다. reload.py는 F에서 교체 전 상자 내용, 보조 손, 두 칸짜리 문, 설치 취소를 검사한다. 이어 각 서버를 재시작하고 시험 청크를 로드해 블록이 저장됐는지 대조한다. 출력 폴더가 이미 있으면 새 폴더로 시작한다.

## 13-3단계 기능 회귀

JDK 25의 java, javac, jar를 PATH에 둔다. 정지된 13-2단계 D 서버를 새 시험 루트의 D/server와 AE/server로 각각 복제한다. 동일한 월드·권한·합성 계정이 필요하다. 두 서버는 순차 실행하며 TCP와 NeoVoIce UDP 모두 127.0.0.1로 제한한다. CraftProbe는 AE 복제본에서만 사용한다. 시험에서는 블록, 소지품과 게임 모드를 바꾸며 Bot00의 연결을 한 번 끊는다.

~~~powershell
$jar = (Resolve-Path projects/youer/build/libs/blast-26.3-f7b38528-server.jar).Path
$root = (Resolve-Path run/stage13-3-repeat).Path
$env:BLAST_MATRIX_ROOT = $root
.\bench\matrix\prepare.ps1 -Target "$root/client2" -ProjectFeatures
foreach ($mode in "mixed","drive","cut","resume","phone","persist") {
    python bench/matrix/desktop.py $jar D $mode $mode
    if ($LASTEXITCODE -ne 0) { throw $mode }
}
python bench/matrix/assess.py D
if ($LASTEXITCODE -ne 0) { throw "rollback" }
python bench/matrix/verify_features.py "$root/D" drive cut resume phone persist
if ($LASTEXITCODE -ne 0) { throw "features" }
Copy-Item "$root/craftprobe.jar" "$root/AE/server/mods"
python bench/matrix/craft.py $jar "$root/AE"
if ($LASTEXITCODE -ne 0) { throw "craft" }
Remove-Item Env:BLAST_MATRIX_ROOT
~~~

drive는 차량 충돌 판정 엔티티와 상호작용한다. cut과 resume은 가방 첫 칸과 단축바를 교환한다. phone과 persist는 같은 합성 번호와 실행별 고유 문자를 대조하므로 순서를 지킨다. 두 계정의 기존 잔액은 각각 75와 35다. verify_features.py의 마지막 다섯 인수는 각 실행의 결과 폴더명이다. 시험 로그에는 합성 기기 정보가 있어 저장소에 올리지 않는다. 실시간 음성은 판정하지 않는다.

API 시험은 [기존 안내](../README.md)에 따라 실행한다. 모드별 서버의 마지막 경로명은 반드시 api-gated, api-parallel, api-safe로 지정한다. 시험 플러그인이 그 이름으로 게이트와 리전 분리 기대값을 선택한다. 11단계와 같은 blast.yml, threading.yml, commands.yml, worlds.yml을 사용한다. 내장 명령을 켜고 worlds.blastkept에 youer=true, environment=NORMAL, flat=true를 지정한다. 기본 설정만으로 실행하면 SettingsChecks 또는 월드 로드 항목이 빠진다.
