# 예제

각 폴더는 Blast와 분리된 Gradle 프로젝트입니다. 먼저 Blast 폴더에서 `./gradlew publishBlastApis`를 실행해 API를 로컬 Maven 저장소에 배포합니다.

| 폴더 | 내용 |
|---|---|
| `plugin` | Blast API의 기능을 `/demo <기능>`으로 실행하는 플러그인 |
| `mixin/counter` | Blast를 고려하지 않은 모드. 모든 닭이 `static` 값을 공유해, 합계 100틱마다 깃털을 떨어뜨림 |
| `mixin/counter-blast` | Blast에서만 `counter`의 Mixin을 비활성화하고 region별로 세는 Mixin으로 대체하는 모드 |

폴더 안에서 `./gradlew build`로 빌드합니다. `counter-blast`는 일반 NeoForge 서버에서도 오류 없이 로드되며, 이때는 아무것도 바꾸지 않습니다.
