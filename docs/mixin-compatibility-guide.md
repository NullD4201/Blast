# Mixin 호환 작업 안내서

Blast의 자동 직렬화로 보호하기 어려운 모드 Mixin을 찾아 분석하고, 비활성화하거나 수정하는 절차입니다.

- 작성일: 2026-12-22
- 확인 환경: Minecraft 26.3, FML 12.0.17, Mixin 0.17.5+mixin.0.8.7, MixinSquared 0.3.9
- 시험 대상: `neotransit-0.1.21.jar`의 사본

> **현재 상태**
> 분석 절차(2~3절)는 실제 jar로, 규칙 파일(5절)은 시험용 모드로, API(6절)는 예제 모드로 서버에서 실행해 확인했습니다. 4절의 MixinSquared 방식은 Blast가 아닌 서버에서 사용하기 위한 참고 자료이며, 26.3 서버에서 실행해 보지는 않았습니다.

## 1. 어떤 방법을 사용할지 결정하기

원본 모드 jar는 수정하지 않는 것이 원칙입니다. 위쪽에 있는 방법부터 검토합니다.

| 순서 | 방법 | 적합한 경우 |
|---|---|---|
| 1 | 자동 직렬화에 맡김 | 일반적인 `@Inject`, `@Redirect` 등 |
| 2 | 삽입 메서드 하나만 비활성화 | 문제가 되는 기능 하나를 포기해도 되는 경우 |
| 3 | Mixin 클래스 전체를 비활성화 | 클래스 전체가 같은 부가 기능을 담당하는 경우 |
| 4 | 보조 모드에서 대체 코드 작성 | 기능은 필요하지만 스레드에 안전하지 않은 경우 |
| 5 | 모드 소스를 수정하고 다시 빌드 | 직접 개발한 모드이거나 라이선스가 허용하는 경우 |
| 6 | 안전 모드(`region-threading.enabled: false`) | 위 방법으로 해결되지 않는 경우 |

## 2. 도구별 역할

REA만으로는 Mixin 코드를 읽을 수 없습니다. 도구마다 다음과 같이 역할을 나눕니다.

| 작업 | 도구 | 확인 결과 |
|---|---|---|
| jar의 SHA-256과 파일 목록 확인 | REA `open_binary` → `inspect_artifact` | 성공 |
| jar 내용 추출 | REA `extract_artifact` | 성공(파일 886개) |
| 모드 버전 사이의 파일 비교 | REA `compare_artifacts` | 시험하지 않음 |
| `.class` 분석 | REA `open_binary` | **지원하지 않음** |
| jar의 클래스 분석 | REA `inspect_android_class` | **지원하지 않음**(APK 전용) |
| 클래스 디컴파일 | Vineflower | 성공 |
| 어노테이션과 바이트코드 확인 | JDK의 `javap` | 성공 |

REA의 `managed` 도구는 .NET용이므로 Java 모드에는 사용하지 않습니다.

## 3. 분석 절차

### 3.1 사본 준비

원본이 바뀌지 않도록 jar를 빈 작업 폴더에 복사합니다. 이후의 명령은 그 폴더에서 `target.jar`라는 이름으로 실행한다고 가정합니다.

### 3.2 Mixin 목록 확인

`META-INF/neoforge.mods.toml`의 `[[mixins]]` 항목에 설정 파일 이름이 있습니다.

```powershell
tar -xOf target.jar META-INF/neoforge.mods.toml | Select-String -Pattern 'config\s*='
```

출력된 이름의 설정 파일을 읽습니다.

```powershell
tar -xOf target.jar neotransit.mixins.json
```

| 설정 항목 | 의미 |
|---|---|
| `mixins` | 클라이언트와 서버에 모두 적용됨. **우선 확인할 대상** |
| `server` | 전용 서버에만 적용됨. **우선 확인할 대상** |
| `client` | 클라이언트에만 적용됨. 서버에서는 무시해도 됨 |
| `plugin` | 조건에 따라 Mixin을 켜고 끄는 클래스. 모드 설정으로 끌 수 있는지 먼저 확인 |
| `required` | 적용에 실패하면 실행을 중단할지 여부 |

시험한 NeoTransit에서는 Mixin 20개 중 6개만 `mixins`에 있었고, 나머지 14개는 `client`에 있었습니다.

jar 안에 다른 jar가 포함된 경우(`META-INF/jarjar/`)에는 내부 jar에도 같은 절차를 적용합니다.

### 3.3 디컴파일

먼저 클래스를 추출한 뒤 필요한 Mixin만 디컴파일합니다.

```powershell
New-Item -ItemType Directory -Force classes, decompiled; tar -xf target.jar -C classes
```

```powershell
java -jar F:\Minecraft\NEOProject\Axiom\tools\vineflower-1.12.0.jar classes\live\neocity\mixin\EntityMixin.class decompiled
```

디컴파일 결과의 어노테이션이 의심스러우면 `javap`으로 대조합니다. 이 PC에서는 `javap`이 Git Bash의 PATH에 없으므로 전체 경로를 사용합니다.

```powershell
& "C:\Program Files\Java\jdk-25.0.4.1\bin\javap.exe" -v -p classes\live\neocity\mixin\EntityMixin.class
```

### 3.4 위험 판정

| 확인할 코드 | 위험 | 권장 조치 |
|---|---|---|
| `isClientSide()`일 때만 실행됨 | 낮음 | 그대로 사용 |
| 자신의 엔티티나 블록만 읽고 씀 | 낮음 | 자동 직렬화, 검토 후 병렬 허용 |
| `static` 컬렉션을 변경함 | 중간 | 자동 직렬화 |
| 한 삽입 지점에서 `static`에 저장하고 다른 지점에서 읽음 | **높음** | `ThreadLocal`을 사용하는 대체 코드 |
| `@Accessor`로 얻은 다른 위치의 필드를 변경함 | **높음** | 해당 region에서 실행하는 대체 코드 |
| 청크 시스템·틱 루프의 내부를 수정함 | **높음** | 비활성화 또는 대체. 대상 코드가 없어 적용에 실패할 수도 있음 |
| 자주 호출되는 메서드를 `@Overwrite`함 | 성능 저하 | 측정 후 대체 |

예를 들어 NeoTransit의 `EntityMixin`은 `Entity.stopRiding`에 코드를 삽입하지만, 전체 내용이 `isClientSide()` 조건 안에 있습니다. 따라서 서버에서는 상태를 변경하지 않으며 비활성화할 필요가 없습니다.

### 3.5 비활성화하기 전 확인

다음 중 하나라도 해당하면 MixinSquared 등으로 Mixin 클래스 전체를 비활성화하지 않습니다. 모드의 다른 코드가 이 Mixin에 의존하므로 `ClassCastException`이나 `AbstractMethodError`가 발생할 수 있습니다. Blast의 `disable`은 앞의 세 항목을 그대로 남기므로 뒤의 두 항목만 확인하면 됩니다(5절).

- `@Accessor` 또는 `@Invoker`가 있습니다.
- Mixin 클래스가 인터페이스를 구현합니다(`implements`, `@Implements`).
- 다른 Mixin이나 모드 코드가 이 Mixin이 추가한 필드·메서드를 사용합니다.
- 저장 데이터나 네트워크 패킷의 형식을 변경합니다. 비활성화하면 월드 데이터가 유실되거나 클라이언트와 통신하지 못할 수 있습니다.
- 권한, 보호 구역, 아이템 복제 방지처럼 보안에 관련된 검사를 수행합니다.

## 4. Blast가 아닌 서버에서 사용할 수 있는 방법: MixinSquared

[MixinSquared](https://github.com/Bawnorton/MixinSquared)(MIT 라이선스)는 다른 모드의 Mixin을 취소하거나 수정하는 라이브러리입니다. NeoForge용 모듈이 있으며, 보조 모드를 제작해 사용합니다.

### 의존성

NeoGradle 기준의 공식 예시입니다. ModDevGradle에서는 버전 범위 지정 문법이 다를 수 있습니다.

```gradle
repositories {
    maven { url = "https://maven.bawnorton.com/releases" }
}

dependencies {
    compileOnly(annotationProcessor("com.github.bawnorton.mixinsquared:mixinsquared-common:0.3.9"))
    implementation(jarJar("com.github.bawnorton.mixinsquared:mixinsquared-neoforge:0.3.9")) {
        jarJar.ranged(it, "[0.3.9,)")
    }
}
```

### Mixin 클래스 전체를 비활성화

```java
package com.example.compat;

import com.bawnorton.mixinsquared.api.MixinCanceller;
import java.util.List;

public final class ExampleCanceller implements MixinCanceller {
    @Override
    public boolean shouldCancel(List<String> targetClassNames, String mixinClassName) {
        return mixinClassName.equals("com.example.othermod.mixin.UnsafeMixin");
    }
}
```

`META-INF/services/com.bawnorton.mixinsquared.api.MixinCanceller` 파일에 구현 클래스의 이름을 적습니다.

```text
com.example.compat.ExampleCanceller
```

### 삽입 메서드 하나만 비활성화

`MixinAnnotationAdjuster`를 구현하고, 대상 메서드에서 `null`을 반환합니다. 서비스 파일 이름은 `META-INF/services/com.bawnorton.mixinsquared.api.MixinAnnotationAdjuster`입니다.

```java
@Override
public AdjustableAnnotationNode adjust(List<String> targets, String mixin,
                                       MethodNode handler, AdjustableAnnotationNode annotation) {
    boolean match = mixin.equals("com.example.othermod.mixin.UnsafeMixin")
        && handler.name.equals("othermod$onTick");
    return match ? null : annotation;
}
```

## 5. Blast 규칙 파일

코드를 작성하지 않고 서버 관리자가 사용하는 방법입니다. 파일 위치는 `blast-config/mixins.yml`이며, 없으면 서버를 시작할 때 예시가 포함된 파일이 만들어집니다.

```yaml
rules:
  - mod: othermod
    mod-version: "[2.1.0,2.2.0)"   # 생략하면 모든 버전에 적용
    mixin: com.example.othermod.mixin.UnsafeMixin
    handler: othermod$onTick   # 생략하면 Mixin 클래스 전체에 적용
    action: disable            # disable | serialize | parallel
    reason: "틱마다 static 변수를 공유함"
```

- `disable`: 바닐라 코드에 삽입하는 메서드와 `@Overwrite`를 적용하지 않습니다. `@Accessor`, `@Invoker`, 인터페이스, 새로 추가한 필드와 메서드는 그대로 남으므로 모드의 다른 코드에서 오류가 발생하지 않습니다.
- `serialize`: 호환 게이트 안에서 실행합니다. region 지원을 선언하지 않은 모드의 기본값이며, 규칙으로 지정하면 region 지원을 선언한 모드에도 적용됩니다.
- `parallel`: 직렬화하지 않습니다. 안전성을 확인한 코드에만 사용합니다.
- `mod-version`이 맞지 않으면 규칙을 적용하지 않고 경고합니다. 모드가 갱신되면 다시 분석해야 하기 때문입니다.
- 규칙에 잘못된 항목이 있으면 해당 규칙만 무시하고 파일의 줄 번호를 로그에 남깁니다.
- 게이트를 점유한 코드가 이 스레드를 기다리는 것으로 보이면(같은 위치에서 10초 동안 멈춤), 교착 상태를 피하기 위해 게이트 없이 실행하고 경고합니다.
- Mixin은 클래스를 로드할 때 적용되므로, 규칙을 변경한 뒤에는 서버를 다시 시작해야 합니다.

서버는 다음과 같은 Mixin을 발견하면 시작할 때 경고합니다. 경고가 있어도 적용은 하므로, 3.4절의 기준으로 직접 판단해야 합니다.

- 메서드 전체를 바꾸는 `@Overwrite`
- `static` 변수나 컬렉션에 상태를 저장하는 삽입 메서드
- Blast가 교체한 부분(청크 시스템, 틱 루프, 접속 처리)을 수정하는 Mixin

### 인자가 달라진 메서드의 자동 조정

Paper, Folia, Blast의 패치는 바닐라 메서드 373개의 인자를 바꿨습니다. 바닐라의 형태로 작성한 Mixin은 이런 메서드를 찾지 못해 서버 시작이 중단되거나, 실제 코드로 이어 주기만 하는 메서드에 적용됩니다. Blast는 Mixin을 적용하기 전에 다음 항목을 자동으로 맞춥니다.

- 어노테이션의 `method`가 가리키는 메서드
- `@Inject` 삽입 메서드의 인자 순서와 개수
- `@Inject`, `@ModifyExpressionValue`, `@ModifyArg`의 삽입 지점이 되는 호출

다음은 조정하지 않습니다.

- `@WrapMethod`, 삽입 지점이나 대상 메서드가 여러 개인 삽입 메서드
- `method`에 이름을 여러 개 지정한 Mixin(이미 여러 버전을 지원하는 것으로 판단)
- 메서드의 이름이나 클래스가 바뀐 경우, 코드의 내용이 달라져 삽입 지점이 없는 경우

대상 메서드 목록은 [`MovedMethods.java`](../bench/compat/MovedMethods.java)가 NeoForge와 Blast의 jar를 비교해 만듭니다. 바닐라 패치를 바꿔 메서드의 인자가 달라지면 다시 생성해야 합니다.

### 모드가 재정의한 메서드의 자동 연결

Mixin과 별개로, 모드의 클래스가 바닐라 클래스를 상속해 메서드를 재정의하는 경우도 처리합니다. 서버는 `addEffect`, `remove`, `knockback`, `setTarget`, `playerDestroy` 같은 메서드를 인자가 추가된 형태로 호출하므로, 처리하지 않으면 모드의 코드가 오류 없이 무시됩니다.

- Blast는 모드 클래스를 불러올 때 추가된 형태도 재정의해 모드의 메서드로 연결합니다. 대상은 133개 메서드이며, 하위 클래스에도 적용됩니다.
- 모드가 `super`를 호출하면 서버가 전달한 추가 인자(이벤트 원인 등)가 유지됩니다. `super`를 호출하지 않으면 바닐라 동작이 취소됩니다.
- 모드 jar는 바꾸지 않으며, 규칙을 설정할 필요가 없습니다.

Mixin이 바닐라 하위 클래스에 재정의 메서드를 새로 추가하는 경우는 연결하지 않습니다. `ChunkMap.anyPlayerCloseEnoughForSpawning`, `ServerGamePacketListenerImpl.markClientLoaded`, `LivingEntity.travelInFluid`는 서버가 호출하는 형태를 재정의할 수 없으므로 연결되지 않습니다.

### 상태 확인

| 명령어 | 내용 |
|---|---|
| `/blast mixins` | 모드별 Mixin, 삽입 메서드, 경고의 개수와 규칙 목록 |
| `/blast mixins <모드 id>` | 대상 클래스, 삽입 메서드별 실행 방식(비활성화, 직렬, 병렬), 경고 내용 |
| `/blast threads` | 플러그인·모드별 게이트 점유 비율, 대기 시간, 다른 region을 사용한 횟수 |

Mixin은 대상 클래스를 로드할 때 적용되므로, 아직 사용하지 않은 클래스의 Mixin은 목록에 나타나지 않습니다.

## 6. Blast Mixin API

모드 개발자가 의존성을 추가해 규칙을 코드로 등록하고, 대체 코드를 region에 안전하게 작성하는 방법입니다. 전체 예제는 [`examples/mixin`](../examples/mixin)에 있습니다.

### 의존성

아직 공개 저장소에 배포하지 않았습니다. Blast 폴더에서 `./gradlew publishBlastApis`를 실행하면 로컬 Maven 저장소에 배포됩니다.

```gradle
repositories {
    mavenLocal()
}

dependencies {
    compileOnly "dev.blast:blast-mixin-api:26.3-0.1.0"
}
```

API는 Blast 서버에 들어 있으므로 모드 jar에 포함하지 않습니다. 일반 NeoForge에는 API 클래스가 없으므로 다음과 같이 사용합니다.

- `BlastMixinPolicy` 구현 클래스는 Blast만 읽으므로 그대로 두어도 됩니다. `@BlastParallel` 표시도 무시됩니다.
- `BlastThreads`와 `RegionLocal`을 사용하는 코드는 별도 클래스로 분리하고, Blast에서 실행 중일 때만 그 클래스를 사용합니다.
- 대체 Mixin은 `IMixinConfigPlugin`의 `shouldApplyMixin`에서 Blast에만 적용되도록 합니다.

```java
public static final boolean ACTIVE = OnlyOnBlast.class.getClassLoader().getResource("blast/threads/RegionLocal.class") != null;
```

### 규칙 등록

```java
public final class ExamplePolicy implements BlastMixinPolicy {
    @Override
    public void configure(MixinRules rules) {
        rules.mod("othermod", "[2.1.0,2.2.0)")
             .mixin("com.example.othermod.mixin.UnsafeMixin")
             .handler("othermod$onTick")
             .disable("static 변수를 공유하므로 대체 Mixin을 사용함");
    }
}
```

`META-INF/services/blast.mixin.api.BlastMixinPolicy` 파일에 클래스 이름을 적으면 Blast가 Mixin을 적용하기 전에 읽습니다. 이 시점에는 Minecraft와 다른 모드의 클래스를 사용할 수 없습니다.

`handler`를 생략하면 Mixin 클래스 전체에 적용됩니다. `disable` 대신 `serialize`나 `parallel`을 사용할 수도 있습니다.

규칙은 다음 순서로 적용합니다.

1. 관리자가 작성한 `mixins.yml`
2. API로 등록한 규칙. 여러 모드의 규칙이 겹치면 `disable`, `serialize`, `parallel` 순서로 우선
3. `@BlastParallel` 표시
4. 자동 분류

모드 버전이 지정한 범위를 벗어나면 규칙을 적용하지 않고 로그에 경고합니다. 어떤 규칙이 적용되었는지는 `/blast mixins <모드 id>`로 확인합니다.

### 자신의 Mixin에 실행 방식 표시

```java
@BlastParallel   // 스레드에 안전하므로 직렬화하지 않음
@Inject(method = "tick", at = @At("HEAD"))
private void example$tick(CallbackInfo ci) { }
```

### 대체 코드에서 사용할 기능

| 기능 | 용도 |
|---|---|
| `BlastThreads.runAt(level, pos, task)` | 해당 위치를 소유한 region에서 실행 |
| `BlastThreads.runFor(entity, task)` | 해당 엔티티를 소유한 region에서 실행. 엔티티가 사라지면 실행하지 않음 |
| `BlastThreads.isOwned(level, pos)` | 현재 스레드가 접근할 수 있는지 확인 |
| `RegionLocal<T>` | region별로 분리된 값 저장. `static` 변수를 대체 |

`static` 변수를 `RegionLocal`로 바꾸는 예입니다. 첫 번째 인수는 새 region의 초기값, 두 번째 인수는 두 region이 합쳐질 때 값을 합치는 방법입니다.

```java
private static final RegionLocal<Integer> TICKS = RegionLocal.create(() -> 0, Integer::sum);
```

region이 나뉘면 나뉜 region이 모두 기존 값을 이어받습니다. 목록처럼 내용이 바뀌는 값은 세 번째 인수로 복사하는 방법을 지정해야 합니다. 값은 저장되지 않으므로 서버를 다시 시작하면 초기화됩니다.

### 플러그인의 제한

Bukkit 플러그인은 Mixin 적용이 끝난 뒤에 로드되므로 규칙을 등록할 수 없습니다.

## 7. 적용 후 검증

1. 월드를 백업하고, 백업한 사본으로 시험합니다.
2. 시작 로그에서 대상 Mixin이 의도대로 처리되었는지, 다른 Mixin의 적용 오류가 없는지 확인합니다.
3. 해당 모드의 기능을 클라이언트로 접속해 확인합니다.
4. 서로 멀리 떨어진 플레이어 두 명 이상으로 같은 기능을 동시에 실행합니다. region이 나뉘어야 스레드 문제가 드러납니다.
5. 서버를 종료하고 다시 시작해 저장 데이터가 유지되는지 확인합니다.
6. 아래 기록을 남깁니다.

```text
모드 / 버전 / jar SHA-256:
Mixin / 삽입 메서드 / 대상 메서드:
증상과 로그:
원인:
조치(disable, serialize, parallel, 대체):
포기한 기능:
검증 결과:
```

## 8. Claude에 작업을 요청하는 예시

```text
docs/mixin-compatibility-guide.md 절차에 따라 <모드 jar 경로>를 분석해줘.
서버에 적용되는 Mixin만 위험도를 판정하고,
비활성화가 필요한 항목은 포기하게 되는 기능과 함께 제안해줘.
원본 jar는 수정하지 마.
```

## 9. 라이선스와 배포

- 분석 결과로 얻은 디컴파일 코드는 저장소에 올리거나 배포하지 않습니다.
- 수정한 모드 jar는 해당 모드의 라이선스가 허용할 때만 배포합니다.
- 규칙 파일과 직접 작성한 대체 코드는 원본 코드를 포함하지 않도록 작성합니다.
- 문제가 확인되면 모드 개발자에게 알리는 것이 가장 오래 유지되는 해결 방법입니다.
