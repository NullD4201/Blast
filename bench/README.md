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
