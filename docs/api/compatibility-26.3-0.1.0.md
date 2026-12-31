# Blast 15-17 모드·플러그인 개발 기준

2027-01-01 KST 기준으로 [15-17 완료본 58150592](https://github.com/NullD4201/Blast/commit/581505927c1def02b77585554bc3e4fbb975ad6c)를 개발 기준으로 지정했다. Git 태그는 `blast-api-26.3-0.1.0`이다. Java 25, Minecraft 26.3, NeoForge 26.3.0.119, Paper API 26.3.build.273-stable 조합이다. [100명 운영 판정](../benchmarks/stage15-17-autosave.md)은 별도다.

## 로컬 Maven에서 사용하기

|용도|compileOnly 좌표|예제|
|---|---|---|
|플러그인·모드 공통 API|`dev.blast:blast-api:26.3-0.1.0`|[플러그인](../../examples/plugin)|
|모드의 Mixin·리전 제어|`dev.blast:blast-mixin-api:26.3-0.1.0`|[모드](../../examples/mixin/counter-blast)|

이 버전은 로컬 Maven에 배포했다. 다른 개발 PC에서는 [소스 빌드 준비](../../README.md)를 마치고 저장소 루트에서 `./gradlew publishBlastApis`를 실행한다. 의존성 저장소에 `mavenLocal()`을 추가한다. 런타임 클래스는 Blast가 제공하므로 배포 JAR에 API를 넣지 않는다. [사용 안내서](blast-api.md)와 [Mixin 안내서](../mixin-compatibility-guide.md)를 참고한다.

## 검증 결과

15-17에서 사용한 서버 파일은 `blast-26.3-57297337-server.jar`다. 파일명의 커밋은 계측 코드 커밋 전 빌드 시점의 HEAD다. [당시 보고서](../benchmarks/stage15-17-autosave.md)의 SHA-256과 일치하는 파일로 시험했다. 15-17 이후 이 검증에서 서버·공개 API 코드는 바꾸지 않았다.

|검사|통과|실패|
|---|---:|---:|
|기본 호환 모드|221|0|
|병렬 플러그인 모드|210|0|
|단일 리전 안전 모드|221|0|
|서버 최초 실행 및 종료|8|0|
|동일 월드 재시작 및 종료|9|0|

첫 실행은 기본 모드 220/221, 병렬 210/210, 안전 221/221이었다. 기본 모드에서 스켈레톤이 생성된 뒤 8초 안에 좀비 피해 이벤트가 관측되지 않았다. 이전 레드스톤 시험의 돌 블록이 사격 경로에 남고 다른 좀비도 감지될 수 있었다. 최초 불발의 단일 원인은 확정하지 못했다. [시험 수정 d09dca6b](https://github.com/NullD4201/Blast/commit/d09dca6b)에서 두 개체를 공중에 고정하고 활과 피해 대상을 명시했다. 실제 AI 공격, 8초 제한, 플러그인 → 스켈레톤 → 화살 원인 체인과 발사자 검증은 유지했다. 위 표의 세 API 결과는 새 월드에서 수정된 시험 플러그인으로 전 항목을 다시 실행한 값이다.

별도 시나리오 S에서 24봇으로 일반 플러그인, 병렬 플러그인, Mixin 모드 게이트를 모두 통과했다. 다른 리전의 블록 변경 시도 540건이 거부됐고 무단 허용은 없었다. 의도한 거부 로그는 정상이다. 24명 이탈은 없었으며 다른 시험과 함께 실행한 이 회차의 평균 17.44 TPS는 운영 성능 기준으로 사용하지 않는다. 재현 방법은 [API 및 게이트 시험](../../bench/README.md)에 있다.

로컬 Maven의 JAR·소스·POM·Gradle 메타데이터를 확인했다. 실제 서버의 universal 및 coremods에서 해당 API 클래스를 추출해 같은 선언인지 확인했다. 예제 blast-demo, counter, counter-blast를 다시 빌드했고 세 JAR 모두 API 클래스가 중복 포함되지 않았다.

|산출물|SHA-256|
|---|---|
|서버|`aa82833329e04c437a94ad7d8e28a1bdb22fe88f7d44dc85b0e3c2459830c8fd`|
|blast-api|`4b0a313fb3cb94166639ad6bde2ac7d26e5f4f548220b470b851edfb91fd608f`|
|blast-mixin-api|`20d54fb964ce8384c4aeb3500bb56265f7042e175008b9f52b9b3e98de90a107`|

## 최적화 시 하위 호환성 유지

1. JDK 25에서 `./gradlew checkBlastApiCompatibility`로 [기준 선언](baseline)을 비교한다. [검사기](../../bench/CheckBlastApi.java)는 javap의 공개·보호 선언, 상수와 JVM 디스크립터를 정렬해 두 아티팩트의 361개와 25개 항목을 비교한다. 기준에서 선언을 하나 더 요구하는 음성 시험도 실패로 검출했다.
2. 기준 지정 후의 Gradle 빌드에서는 루트 check, youerJar 및 두 API의 로컬 Maven 게시 전에 검사를 실행한다. 이 버전은 같은 좌표의 추가·삭제·수정 모두 차단한다. 새 기능은 버전을 올리고 이전 호출의 호환성을 검토한 뒤 별도 기준을 둔다. 기존 기준을 덮어쓰지 않는다.
3. 선언 검사만으로 동작, 어노테이션 의미, 실행 순서를 검증할 수 없다. 최적화 후 세 모드의 전체 API 시험과 재시작 시험을 실행한다. 이벤트 원인·취소·정리 순서, 소유 리전과 스레드 규칙을 보존한다. Mixin이나 스레드 변경 시 게이트 시험을 추가한다.
4. 공개 API를 사용하는 기존 모드와 플러그인이 수정 없이 동작하는 것을 목표로 한다. NMS 내부 클래스, 개별 외부 모드의 Mixin 대상과 운영팩 전체는 이 검증 범위에 포함되지 않는다.
