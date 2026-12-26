# 13-1단계 · 로그인 정원 집계

[13단계 조합 시험](stage13-matrix-3595667d.md)에서 발견한 동시 로그인 거절을 대상으로 한다. 기준 커밋은 `84af9acb`다.

## 원인과 수정

[로그인 확인](../patches/net/minecraft/server/network/ServerLoginPacketListenerImpl.java.patch#L186)과 [구성 완료](../patches/net/minecraft/server/network/ServerConfigurationPacketListenerImpl.java.patch#L205)가 같은 연결에 대해 canPlayerLogin을 호출한다. 첫 호출에서 마지막 자리를 예약하면 다음 호출에서 집합 크기가 정원과 같아진다. 기존 구현은 연결의 예약 여부를 살피기 전에 정원 초과로 처리했다. 집합에 같은 연결이 두 번 저장되는 문제는 아니었다.

[PlayerList.countConnection](../patches/net/minecraft/server/players/PlayerList.java.patch#L139)에서 기존 잠금을 유지하면서 동일 Connection 객체가 이미 집합에 있는 경우 해당 검사를 통과시킨다. 새 연결은 기존 한도 검사를 거친다. 이름이나 UUID만 같은 다른 연결은 예약을 공유하지 않는다. 모드의 null 조회는 자리를 차지하지 않는다. 허용 목록·차단·정원 우회 권한과 [연결 해제](../patches/net/minecraft/network/Connection.java.patch#L735) 처리는 변경하지 않았다.

## 재현

JDK 25.0.4.1, Minecraft 26.3, NeoForge 26.3.0.119. `gradlew.bat --console=plain youerJar`로 변경 전후를 빌드했다. 기존 작업 트리에서는 생성된 소스가 자동 갱신되지 않아 동일한 변경을 생성본에 적용하고 패치의 변경 구간 106행이 컴파일 대상과 일치하는지 확인했다. 새 작업 트리는 README의 setup 절차를 먼저 거친다.

| 서버 | SHA-256 |
|---|---|
| 변경 전 | `ca2668722973ec1dab601433254c4ffbac97b7d3a4c73f720325f98f9864ac8d` |
| 변경 후 | `0aa82af81a3488214e146c5d8f5266a38e32e76da966add2381959a5d197e96e` |

저장소 루트에서 JDK 25, Python 3.11 이상, 로컬 벤치의 run/gen/cp.txt와 run/bench/api-gated 아래 libraries 및 기존 eula.txt를 사용한다. 각 회차에 새 출력 폴더와 비어 있는 루프백 포트를 지정한다.

~~~powershell
$jar = "projects/youer/build/libs/blast-26.3-84af9acb-server.jar"
python bench/capacity.py $jar run/stage13-1/replay2 2 29512
python bench/capacity.py $jar run/stage13-1/replay20 20 29513
~~~

[실행 도구](../bench/capacity.py)는 정원보다 한 명 많은 합성 계정을 허용 목록에 등록한다. 전원 비관리자이며 추가 모드·플러그인은 없다. 127.0.0.1, 오프라인 인증, 힙 최대 4 GiB, 논리 프로세서 설정 8, 시야·시뮬레이션 거리 6을 사용했다. [클라이언트](../bench/CapacityClient.java)는 정원만큼 동시에 접속을 시작하고 실제 플레이 상태까지 진입했는지 확인한다.

1. 정원이 찬 상태에서 추가 계정의 server_full 거절과 기존 접속 유지를 확인한다.
2. 한 명이 정상 퇴장한 뒤 그 계정의 새 연결을 로그인 승인 응답 직전에 대기시킨다. 이때도 추가 계정은 거절돼야 한다.
3. 대기 연결을 중단한 뒤 같은 계정이 새 연결로 재접속한다. 위 과정을 3회 반복한다.
4. 전원 퇴장 후 앞서 거절됐던 추가 계정의 입장을 확인한다. 정상 종료 후 같은 월드로 다시 실행한다.

서버가 한 번의 거절에 Disconnecting과 lost connection을 모두 기록하므로 후자만 집계한다. 클라이언트에서도 거절 사유를 확인한다.

## 결과

수정 전 첫 입장에서 정원 2명은 0/2, 정원 20명은 17/20이었다. 두 경우 모두 정원 이내에서 server_full이 발생해 첫 검사가 실패했다. 동시 접속 순서에 따라 실패 인원은 달라질 수 있다.

| 수정 후 | 정원까지 첫 입장 | 정상 입장·퇴장 합계 | 정원 초과 거절 | 예약 중 거절 | 중단 후 재접속 | 서버 종료 코드 |
|---|---:|---:|---:|---:|---:|---:|
| 2명 최초 | 2/2 | 6·6 | 3/3 | 3/3 | 3/3 | 0 |
| 2명 재시작 | 2/2 | 6·6 | 3/3 | 3/3 | 3/3 | 0 |
| 20명 최초 | 20/20 | 24·24 | 3/3 | 3/3 | 3/3 | 0 |
| 20명 재시작 | 20/20 | 24·24 | 3/3 | 3/3 | 3/3 | 0 |

**정원 회귀 시험 통과.** 최종 4회에서 정상 입장 60건과 퇴장 60건이 일치했다. 초과 시도 24건이 모두 거절됐고, 예약 중단 후 재접속 12건과 전원 퇴장 후 추가 계정 입장 4건이 성공했다.

예비 시험 중 20명이 함께 퇴장할 때 닫힌 채널로 시스템 채팅을 전송하려는 경고가 1회 있었다. 최종 4회에서 해당 경고는 재현되지 않았다. 예비 시험의 중복 로그 집계 오류는 시험 도구에서 수정했다. 외부 인증, 운영팩, 100명 수용 여부와 블록 되돌리기는 이 단계의 검증 범위에 포함하지 않았다.
