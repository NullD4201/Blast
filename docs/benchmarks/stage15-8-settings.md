# 15-8 · 운영팩 리허설 설정

시험 월드를 복제한 환경에서 기존 파일의 해당 키만 바꾼다. 여기에 없는 운영 설정은 유지한다. 온라인 인증 설정, 오프라인 봇 설정, 시험 플러그인, JFR 옵션은 이 설정에 포함하지 않는다. 각 파일의 기존 값을 저장하고 서버를 정상 종료한 후 적용한다.

## 공통 후보

**server.properties**

```properties
view-distance=7
simulation-distance=5
```

**config/paper-global.yml**

```yaml
chunk-loading-basic:
  player-max-chunk-load-rate: 16.0
chunk-loading-advanced:
  player-max-concurrent-chunk-loads: 2
threaded-regions:
  grid-exponent: 2
  threads: 12
```

서버 JVM 옵션은 `-Dblast.region.paceDistantLoads=true`와 `-Dblast.region.recheckLinks=true`를 사용했다. earlyPacing과 phaseSpawns는 꺼 두었다. 12스레드는 서버가 논리 CPU 28개를 쓴 시험 조건이다. 같은 호스트의 다른 서비스와 운영팩을 포함해 다시 측정한다.

## 몬스터 표시 거리

**spigot.yml**에서 기본 시험값을 유지하는 예다.

```yaml
world-settings:
  default:
    entity-tracking-range:
      monsters: 96
```

광장 전용 월드에서 수신량 절감이 필요하면 그 월드의 `entity-tracking-range.monsters`만 48로 시험한다. 실제 시험에서는 격리 서버의 default에 48을 적용했다. 이 키의 적용 단위는 월드이므로 같은 월드 안의 광장 좌표에만 한정할 수 없다. 전투·원거리 공격·보스 표시와 모드 엔티티가 체감상 허용되는지 확인한다. 플레이어 표시 거리와 몬스터 활성화 범위, 생성 빈도는 변경 대상에서 제외한다.

## 확인과 복구

1. 재시작 후 로그에서 EDF 스케줄러가 12스레드로 시작했는지 확인한다. 월드별 재정의와 플러그인의 거리 변경 여부를 기록한다.
2. 광장과 분산 거점에서 각각 5분 안정화 후 10분 측정한다. 10초 TPS 19.5 이상인 구간이 전역·대표 리전 각각 57/60 이상이고 틱 처리 p95 최대가 50ms 이하인지 확인한다. 화면의 청크 표시와 엔티티가 보이기 시작하는 거리는 실제 클라이언트로 별도 확인한다.
3. 지형 수신량이나 틱 비용이 악화되면 시험 기준값인 초당 로드 10개·동시 1개로 재비교한다. 몬스터 표시가 늦으면 96으로 복원한다. 리허설을 끝낼 때는 저장해 둔 기존 설정을 복원하고 정상 재시작한다.
