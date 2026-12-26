# Blast 26.3 · 12단계 구성과 복구 시험

2026-12-27 · [운영 검증 계획](production-validation-plan-70c3419f.md)

**격리 복구 통과, 운영 구성 판정 보류.** 사용자가 정한 목표는 동시 접속 100명이다. 기존 호환성 목록을 임시 후보로 채택했다. 이번 시험은 봇 1대와 시험 플러그인 2개로 수행했다. 100명 수용 여부는 15~16단계에서 평가한다.

## 빌드와 환경

- 깨끗한 main `5cf12b9b4de1d96c6773565678c9a2f3fb18ddf8`에서 `gradlew.bat --console=plain youerJar` 성공(33초). Minecraft 26.3, NeoForge 26.3.0.119, JDK 25.0.4.1.
- `blast-26.3-5cf12b9b-server.jar` SHA-256 `8f6527ec2b73d3a26c0640a52bff72c808f0bbe76c65ea2ec179514fff9fc82f`.
- Windows, Ryzen 9 9950X3D 16코어 32스레드, OS 인식 RAM 61.56 GiB, SOLIDIGM SSDPFKKW020X7 NVMe. 유선 어댑터 링크 2.5 Gbps. WAN 대역폭과 프록시 구성은 미확인.
- 복구 JVM은 `-Xmx3G -XX:ActiveProcessorCount=8`과 회차별 `-Drecovery.mode=seed` 또는 `verify`를 사용했다. CPU 고정은 하지 않았다. 시야 8, 시뮬레이션 10, 스레딩 auto(예외 없음), Bukkit 자동 저장 6000틱, Paper 월드 자동 저장 default는 임시 후보와 같다.
- 임시 후보는 정원 20, 화이트리스트 해제 상태였다. 복구용은 정원 2, 화이트리스트 Bot00, 루프백 전용 29201, 오프라인 인증, RCON·쿼리 해제, 시드 1, 구조물 생성 해제다. 외부 공개에 사용할 설정이 아니다. 온라인 인증과 프록시는 별도 검증한다.

## 복구 절차와 결과

전용 새 월드에서 ApiLife와 RecoveryProbe만 사용했다. 운영 월드·DB·플러그인 설정·결제·웹훅·메시지 대상은 가져오지 않았다. 봇 퇴장 후 stop을 보내고 정상 종료를 기다렸다. 월드와 플레이어, 설정, 플러그인, Blast DB와 시험 DB를 한 ZIP에 담았다. 별도 경로에 라이브러리를 복사하고 ZIP을 풀었다. 기동 전에 모든 파일의 SHA-256과 디렉터리 목록을 비교했다. 복원본 종료 후 원본의 백업 대상과 ZIP 해시도 다시 일치했다.

| 검사 | 결과 |
|---|---|
| 첫 시도 | 파일만 담아 빈 ApiLife 폴더 누락. 복원본이 초기화 경로를 반복해 기대한 9건 대신 8건을 기록했다. 검사 도구가 실패로 판정했다. |
| 수정 후 새 시험 | 디렉터리까지 보존. 파일 101개와 디렉터리 42개 일치. ZIP 3,130,681바이트 |
| ApiLife | 최초 8/8, 복원 9/9. 근거리 다이아몬드 블록, 원거리 금 블록, 상자 3번 칸 에메랄드 12개, 갑옷 거치대 생성·이동·기존 위치 부재 확인 |
| Bot00 | 재접속 후 7번 칸 금괴 9개, 레벨 12, PDC A1, 구역 A1 소유 UUID, 잔액 12,500 일치. DB의 recovery.use 권한을 다시 적용해 허용 확인 |
| SQLite | 종료 후 원본과 복원본의 blast.db 및 fixture.sqlite 모두 읽기 전용 integrity_check 정상(4/4) |
| 경과 시간 | 백업 0.26초, 라이브러리 복사·복원·대조 0.35초. 복원 서버 실행 후 기동 및 월드 검사까지 15.93초, 봇 검사 및 퇴장까지 누적 23.16초, 종료까지 누적 23.76초 |

최종 ZIP SHA-256은 `668f5525f6ac2227db139f92660c9de63bc6c0f5e8d2aeb59c7db2c398d455ea`다. 소규모 합성 데이터 1회 측정이다. 운영 DB와 권한 플러그인의 복구 시간·일관성은 미측정이다. SIMD 미설정과 로컬 오프라인 모드 경고가 있었다.

### 재실행

저장소 루트에서 JDK 25의 java, javac, jar를 PATH에 두고 Python 3.11 이상을 사용한다. 로컬 벤치의 `run/gate.args`(Bukkit API 컴파일 경로), `run/gen/cp.txt`(클라이언트 클래스 경로), `run/bench/api-gated`의 libraries와 기존 eula.txt가 필요하다. 새 출력 폴더명을 사용한다.

```powershell
python bench/recovery/check.py projects/youer/build/libs/blast-26.3-5cf12b9b-server.jar run/stage12check/replay
```

[시험 도구](../bench/recovery/check.py)는 seed와 restored를 분리한다. libraries, logs, .cache, .paper, YouerBackups는 스냅샷에서 제외한다. SQLite 무결성 검사는 별도로 수행했다. 로그·백업·JAR는 로컬에 둔다.

## 임시 후보와 다음 확인 사항

[호환성 목록](compatibility-test-list.md)과 관련된 과거 c-a 및 tr-g13 서버 폴더에서 아래 32개 JAR의 SHA-256이 각각 같았다. c-a 과거 로그의 모드 발견 목록과 플러그인 Enabling 16건을 대조했다. 당시 NeoVoIce UDP 24454 바인딩 실패로 음성이 꺼졌고 Windows Perflib 카운터 오류도 있었다. 13단계에서 격리된 음성 포트와 계측 상태를 확인한다. 실제 음성은 [NEO 런처](client-checklist.md)로 별도 확인한다.

- 별도 26.2 서버와 NeoPhone 1.1.1·NeoVoIce 0.3.0-alpha.1 배포 자료는 섞지 않았다. 임시 후보의 Bukkit 데이터팩은 pack.mcmeta만 존재한다(형식 121.0, SHA-256 `53fade4c40cc0a1470ef6b1e6915c79b694f5b2b58b38ae99c121c24b94f1091`).
- 개발 클라이언트의 mods와 resourcepacks 폴더는 비어 있다. 최종 서버·클라이언트 팩, 설정 차이, 익명화한 운영 월드, 전용 DB 및 외부 연동 분리 여부는 배포본 확정 후 대조한다. 실제 조합 비교용 스냅샷은 해당 구성으로 새로 만든다.
- 평시·행사 접속 속도, 집중 지역과 행동 비율, 허용 지연과 복구 시간은 미정이다. 15단계는 10→25→50→60→100명 순으로 측정한다. 시험 정원과 장비 여유를 먼저 확인한다.

### 후보 파일 명세

앞 16개는 모드, 뒤 16개는 플러그인이다. 의존성은 최상위 neoforge.mods.toml의 required 및 plugin.yml의 depend 기준이다. —는 해당 선언을 추출하지 못한 경우도 포함한다. 내장·선택 의존성과 실제 기능 활성화는 13단계에서 확인한다.

| 파일 | 과거 로그 표시 | 필수 의존성 | SHA-256 |
|---|---|---|---|
| appliedenergistics2-26.3.3-alpha.jar | Applied Energistics 2 26.3.3-alpha (ae2) | — | 04979b77d65dbd957c59f21b0cc77a1998b7675f6c3fda04ca6638753654c672 |
| axiom-neoforge-6.2.1-neoforge.1.jar | Axiom (NeoForge port) 6.2.1-neoforge.1 (axiom) | neoforge[26.3.0.119,26.4), minecraft[26.3,26.4) | 3fc91890f5d0ec1e646a4572e7798995ace0452d81f95b8d32ade6f7b4ff40a9 |
| balm-neoforge-26.3-26.3.0.4.jar | Balm 26.3.0.4 (balm) | neoforge[26.3.0.37-beta,), minecraft[26.3-,26.4) | 25ddb7c650746380bd7f76eb6b04afe9e144d4d7c0f7e53756e2874c25daf5b0 |
| BiomesOPlenty-neoforge-26.3-26.3.0.0.21.jar | Biomes O' Plenty 26.3.0.0.21 (biomesoplenty) | neoforge[26.3,), glitchcore[26.3.0.0.1,), terrablender[26.3.0.0.6,) | 5c66cb0dba9c02d03d39b4ea9ee76ab4f789813258fb306db7b3e8800bc6768a |
| curios-neoforge-17.0.2+26.3.jar | Curios API 17.0.2+26.3 (curios) | neoforge[26.3.0.97,27), minecraft[26.3,) | fe3579152ce3d281fcb309132ef7145b1c5c59f4dd5ac72715d169c015a77f1f |
| GlitchCore-neoforge-26.3-26.3.0.0.5.jar | GlitchCore 26.3.0.0.5 (glitchcore) | neoforge[26.3,) | a0459020efb2df6da15a6c86a8dd6b9a5e0f86ca7abd29f2b69bad07a14e09b5 |
| guideme-26.3.7-alpha.jar | GuideME 26.3.7-alpha (guideme) | — | e116421294e4d16489bb008f24cb04cf0dc2319461f64fe1773f1d7d53aaa802 |
| neophone-1.0.0.jar | NeoPhone 1.0.0 (neophone) | neoforge[26.3.0.119,26.4), minecraft[26.3,26.4) | 90a841868e0c192b3f426905fbf18a9f5b507b2e7f81fd3a023d4b44e9916d87 |
| neotransit-0.1.21.jar | NeoTransit 0.1.21 (neotransit) | neoforge[26.3.0.119,26.4), minecraft[26.3] | cfbf355efd1328b062f72e2e308ab695f72b66b68af5733c6ac99f64582f6c34 |
| neovoice-0.1.0.jar | NeoVoIce 0.1.0 (neovoice) | neoforge[26.3.0.119,26.4), minecraft[26.3,26.4) | 2a273b9130500b9e58b5b8ba82d2da2afaf70f2b2b4be0d302e9fe2cccfd5574 |
| shogi-neoforge-26.3-26.3.0.3.jar | Shogi 26.3.0.3 (shogi) | neoforge[26.3.0.0-beta,), minecraft[26.3-,26.4) | 840231483f126d9f4cd090486d5308ff621590390c1a188eab019a758c669dcf |
| sophisticatedbackpacks-26.3-3.26.30.2302.jar | Sophisticated Backpacks 3.26.30 (sophisticatedbackpacks) | sophisticatedcore[1.5.51,), neoforge[26.3.0.47-beta,26.4.0), minecraft[26.3,26.4) | 3d11c659429af8c626443d156afcf54230d5b4ada4de909d4f6c95c4371b1582 |
| sophisticatedcore-26.3-1.5.53.2547.jar | Sophisticated Core 1.5.53 (sophisticatedcore) | neoforge[26.3.0.47-beta,26.4.0), minecraft[26.3,26.4) | f4a5b603051202da7026cc0efcd3c4adcfcb26c5af3464751548e4ff2a71f13a |
| spark-1.10.199-neoforge.jar | spark 1.10.199 (spark) | neoforge[20,) | 306060cd888ee35ba9de72c4daa7a2a31c475a72f4812b3e3c15c7fc2472d35e |
| TerraBlender-neoforge-26.3-26.3.0.0.9.jar | TerraBlender 26.3.0.0.9 (terrablender) | neoforge[26.3,) | c6ad9bcc08fa40c1097d026d25e5f851bbb70d9d87ab201f7426514c741e0190 |
| waystones-neoforge-26.3-26.3.0.4.jar | Waystones 26.3.0.4 (waystones) | neoforge[26.3.0.0-beta,), minecraft[26.3-,26.4), balm[26.3.0.3,), shogi[26.3.0.3,) | a5df3262d4e0849c1df27ce407c6bccc7b4bd13f6dc1dc6e29d89422f15620ab |
| Chunky-Paper-1.5.123.jar | Chunky v1.5.123 | — | 3666cb5fe003a977db0d4acc3519584d3a08f3ddb2d0dd9f92e99ca54e58dc3b |
| Citizens-2.0.45-b4287.jar | Citizens v2.0.45-SNAPSHOT (build 4287) | — | 35cbb4c4e987c149f7db4b38ef56452cf3887081d0475f275ac217e79555c3ce |
| CoreProtect-CE-25.0.jar | CoreProtect v25.0 | — | 830ae2ed497dd9859444bc7ac675b1c23f064bfdb5edeae19a5d319279c06fed |
| EssentialsX-2.22.1.jar | Essentials v2.22.1 | — | 0ca91cd8bdc0f05cdfa38f3d891bb51638f499ed02448259d5d677f566e0347f |
| FancyNpcs-2.13.0+390.jar | FancyNpcs v2.13.0+390 | — | 60dfb651c6ba58613f40e45e265c71885c15145772b795af9c9a9b3cc39cbf93 |
| GriefPrevention.jar | GriefPrevention v16.18.8 | — | 83d199575808ddbab49de36990b99ed1e5549a8c4e844a9906ac30e90fe51701 |
| LuckPerms-Bukkit-5.5.95.jar | LuckPerms v5.5.95 | — | f559bad1effa0eaa00f44191d13512dcce962f271186043ed7ee1c10f39f36cf |
| multiverse-core-5.9.0.jar | Multiverse-Core v5.9.0 | — | 5eef63454113aa9a0fe1b2e7a624c24b6020b0cbd16f9b2575b102a8f719de1c |
| NeoPhone-Bridge-1.0.0.jar | NeoPhone-Bridge v1.0.0 | — | 0d1c43206b555f53ecd64d5e816bf8d4193f0d68197a877fda018634e935696c |
| packetevents-spigot-2.15.1.jar | packetevents v2.15.1 | — | 7574f06ce5bbe2fc6c342c220465eeba4bae95b1aa9765d7ae2c636f370ddd53 |
| PlaceholderAPI-2.12.3.jar | PlaceholderAPI v2.12.3 | — | fde03259f5af6938f3c33eeb4d814000a1adabf1d2304ce14970be81f609a437 |
| ProtocolLib.jar | ProtocolLib v5.5.0-SNAPSHOT | — | 0798e2bebc30364f8d984b4de507c63cbceee02f09e0174ae45bc547e5bc2613 |
| TAB v6.3.0.jar | TAB v6.3.0 | — | cc3abae189503a34d4d70aa869a9d9e85f9b6328b55588d26c0fbb52bf2a2000 |
| VaultUnlocked-2.21.1.jar | Vault v2.21.1 | — | df0c0199554bdc93d76aa957ae037f62c0f57584db205f81f0050b6f7b15961d |
| worldedit-bukkit-7.4.7-beta-01.jar | WorldEdit v7.4.7-beta-01+113916974 | — | 2c93b35abf43251dc82f07cdf22fc1c9496498228359a31267b797970ad0883e |
| worldguard-bukkit-7.0.22.jar | WorldGuard v7.0.22+2435-44efcc1 | [WorldEdit] | 63cd44720f57312dc23bdeddab8996c4a9453f977ed7fece546fedb916e42291 |
