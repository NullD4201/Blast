# Furnace 변경 추적 · 15-16 완료본 보완

Blast 26.3의 기준은 [698ae6fe](https://github.com/NullD4201/Blast/commit/698ae6fe)다. 15-17의 좌표·이동 경로 시험은 수행하지 않았다. 다음 승인 단계 시작 시 [Furnace main](https://github.com/Furnace-MC/Furnace/commits/main/)에서 마지막 확인 SHA 이후의 변경과 보류 항목을 함께 검토한다.

마지막 확인 SHA는 `f43689f87a1c8f9551ba74326ae0880d1f394077`이다. 이번 [비교 범위](https://github.com/Furnace-MC/Furnace/compare/5a2a666f...f43689f8)는 1.21.1 Ember.2 이후 3개 커밋이다. 기존 [호환성 검증](compatibility-test-list.md)과 같은 방식으로 회귀 상황과 요구 동작을 참고해 Blast에서 독립 구현했다.

## 적용 판단

|Furnace 변경|Blast에서 확인한 동작과 조치|
|---|---|
|[d0b959c](https://github.com/Furnace-MC/Furnace/commit/d0b959c) 실행 문서 및 Ember.3 실행 옵션|[JVM 설정 예시](../server_files/user_jvm_args.txt)에 G1 전용 두 인수를 주석으로 추가했다. JDK 25에서 MaxTenuringThreshold=1, MaxGCPauseMillis=50 적용을 확인했다. 현재 업무 부하에서 GC 및 TPS 개선은 미검증이다.|
|[d81cd71](https://github.com/Furnace-MC/Furnace/commit/d81cd71) 저장 분산과 백그라운드 작업|월드별 자동 저장 예산을 선택 사항으로 추가했다. 기존 [대기열 이전](../src/main/java/ca/spottedleaf/moonrise/patches/chunk_system/scheduling/ChunkHolderManager.java)은 유지했다. [Moonrise 공용 워커](../src/main/java/ca/spottedleaf/moonrise/common/util/MoonriseCommon.java)는 이미 일반 우선순위보다 한 단계 낮다. 전체 스레드의 OS 우선순위는 바꾸지 않았다.|
|[f43689f](https://github.com/Furnace-MC/Furnace/commit/f43689f) 접속 종료와 뒤늦은 등록|[설정 단계에서 리전으로 넘긴 스폰 작업](../patches/net/minecraft/server/network/ServerConfigurationPacketListenerImpl.java.patch)이 실행 직전에 연결을 확인한다. 이미 종료됐다면 volatile 필드를 통해 전역 틱에 정리를 돌려준다. 등록 시작 후의 종료는 기존 지역 처리 절차를 따른다.|

Furnace 고유 플러그인 로더, 호환 계층과 바닐라 재구현에 대한 패치는 일괄 이식하지 않았다. 블록 엔티티 데이터, 탈것, 폭발·포션 이벤트 등의 동작은 버전 차이 때문에 별도 재현 전까지 보류한다. 전체 275개 변경 파일의 동작 동등성을 검증한 범위는 아니다.

## 자동 저장 옵션

`-Dblast.region.paceAutosave=true`를 지정한 경우에만 [월드별 예산](../src/main/java/blast/region/WorldSaveBudget.java)을 사용한다. 50ms마다 최소 8개, 또는 월드 전체 청크 홀더 수를 분산 기간(저장 주기의 1/4, 최소 1틱·최대 1,200틱)으로 나눈 올림값 중 큰 만큼 검사한다. 변경이 없는 청크도 검사 수에 포함된다. 대기 시간이 분산 기간 이상이면 지역별 기존 제한만 적용해 밀린 작업이 계속 배제되지 않도록 한다. 따라서 절대적인 I/O 상한은 아니다. 수동 저장과 종료 저장은 이 예산을 거치지 않는다.

## 재현

Windows, JDK 25, 기존 로컬 시험용 라이브러리와 EULA 설정, run/gate.args 및 run/gen/cp.txt가 필요하다. Gradle 소스 생성과 패키징은 별도 명령으로 실행한다. 각 실행에는 새 출력 경로를 사용한다.

~~~powershell
.\gradlew.bat --no-configuration-cache setup
.\gradlew.bat --no-configuration-cache youerJar
javac -d run/furnace-unit src/main/java/blast/region/WorldSaveBudget.java bench/WorldSaveBudgetTest.java
java -cp run/furnace-unit WorldSaveBudgetTest
python -B -m unittest discover -s bench/load
$jar = "projects/youer/build/libs/blast-26.3-9c2bd80e-server.jar" # 재빌드 시 경로 갱신
python -B bench/recovery/check.py $jar run/furnace-handoff handoff
python -B bench/recovery/check.py $jar run/furnace-autosave autosave
~~~

시험 JAR SHA-256은 `9eab0222f3ddd80c42d9858cae268721cfc8d07009ee9cc14839e9d50370cdac`다. 파일 이름은 빌드 시점의 HEAD를 사용하며 자동 저장 변경도 포함한다.

## 2026-12-31 확인 결과

- [접속 처리 9c2bd80e](https://github.com/NullD4201/Blast/commit/9c2bd80e)에서 설정 완료 응답 후 0·25·45·55·70·90ms에 각각 연결을 닫고 1초 후 같은 계정으로 들어왔다. 기존 15-16 JAR은 정상 재접속 6건을 포함해 총 12번 입장 처리했다. 최종 JAR은 3건을 입장 전에 정리하고 총 9번 입장·퇴장 처리했다. 두 빌드 모두 정상 재접속 6건을 통과했다. 패킷 처리 시점에 따라 입장 건수가 달라질 수 있다. 재접속 무한 대기는 재현되지 않았다.
- [저장 처리 859d0786](https://github.com/NullD4201/Blast/commit/859d0786)에서 동시 요청 60개 스레드, 월드 간 격리, 시계 오버플로, 유휴 시간, 처리량 조절, 장기 대기 예외 시험을 통과했다. Python 회귀 시험도 34건 통과했다.
- 40틱 간격의 로컬 서버에서 원본과 복원본 모두 실제 자동 저장 예산 사용을 확인했다. [검증 플러그인](../bench/recovery/probe/SaveQueueCheck.java)이 각각 실제 청크 홀더 2개를 별도 대기열에 넣어 병합과 분할 후 누락·중복 여부를 검사했다. 실제 리전 경계를 이동시키는 부하 시험과 틱 오프셋 변경 검증은 제외했다.
- 정상 종료 후 101개 파일을 복원하고 해시를 대조했다. 인벤토리, 레벨, 영속 데이터, SQLite와 권한 검사를 통과했다. 플러그인 생명주기 검사는 원본 8건, 복원본 9건을 통과했다. 강제 종료 내구성이나 100명 성능은 이번 시험으로 판단할 수 없다.
