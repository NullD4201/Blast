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

`RegionTest.java`는 여러 스레드에서 청크를 추가하고 제거하면서, region이 동시에 두 스레드에서 실행되거나 데이터가 유실되지 않는지 확인합니다. 서버를 실행하지 않습니다.

```powershell
java -cp <서버 클래스패스> bench/RegionTest.java 25 false
```

마지막 인수를 `true`로 지정하면 월드를 나누지 않는 안전 모드를 시험합니다.

## 월드 생성 시험

`WorldGenTest.java`는 플레이어 없이 청크를 강제로 생성해 속도를 재고, 저장된 두 월드를 비교합니다. `<클래스패스>`는 `run/vanilla` 아래의 jar 전체입니다.

```powershell
java -cp <클래스패스> bench/WorldGenTest.java gen blast run/gen/blast run/jars/blast.jar 32
java -cp <클래스패스> bench/WorldGenTest.java compare run/gen/vanilla run/gen/blast
```

`32`는 청크 반지름이며 오버월드 4,096청크를 생성합니다. 바닐라도 장식(나무, 광물 등)은 생성 순서에 따라 결과가 달라지므로,
지형을 정확히 비교하려면 `gen` 명령 끝에 `-DMC_DEBUG_ENABLED=true -DMC_DEBUG_DISABLE_FEATURES=true`를 추가합니다.
