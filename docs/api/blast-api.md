# Blast API 안내서

모드·플러그인 개발 기준은 **Blast 15-17 / API 26.3-0.1.0**입니다. [시험 결과 및 하위 호환성 정책](compatibility-26.3-0.1.0.md)을 참고하세요.

NMS를 사용하지 않고 플러그인과 모드에서 Blast의 기능을 사용하는 방법입니다. 다른 모드의 Mixin을 제어하는 API는 [Mixin 호환 작업 안내서](../mixin-compatibility-guide.md#6-blast-mixin-api)를 참고하세요.

아래 기능을 모두 사용하는 예제는 [`examples/plugin`](../../examples/plugin)에 있습니다. 게임에서 `/demo <기능>`으로 실행합니다.

## 준비

아직 공개 저장소에 배포하지 않았으므로, Blast 폴더에서 로컬 Maven 저장소에 배포한 뒤 사용합니다.

```shell
./gradlew publishBlastApis
```

```gradle
repositories {
    mavenLocal()
    maven { url = 'https://repo.papermc.io/repository/maven-public/' }
}

dependencies {
    compileOnly 'io.papermc.paper:paper-api:26.3.build.273-stable'
    compileOnly 'dev.blast:blast-api:26.3-0.1.0'
}
```

API는 서버에 들어 있으므로 플러그인 jar에 포함하지 않습니다. 다른 서버에는 이 API가 없으므로, Blast가 아닌 서버도 지원하는 플러그인은 클래스가 있는지 먼저 확인합니다.

```java
static boolean isBlast() {
    try {
        Class.forName("blast.api.BlastApi");
        return true;
    } catch (ClassNotFoundException ex) {
        return false;
    }
}
```

API를 사용하는 코드는 별도 클래스로 분리하고, 이 메서드가 `true`를 반환할 때만 호출합니다.

```java
BlastApi api = BlastApi.of(plugin);      // 플러그인. 활성화된 뒤에 호출
BlastApi api = BlastApi.ofMod("mymod");  // 모드. 모드 로드가 끝난 뒤에 호출
```

## 공통 규칙

- 플러그인이 꺼지면 이 API로 등록한 작업, 메뉴, 표시, 구독, 청크, 몹 정의를 모두 해제합니다. 직접 해제할 때는 반환된 `Registration`의 `cancel()`을 호출합니다.
- 게임을 처리하는 스레드에서 끝나지 않은 결과를 `join()`이나 `get()`으로 기다리면 `IllegalStateException`이 발생합니다. 다른 region이 이 스레드를 기다리고 있으면 서버가 멈출 수 있기 때문입니다. `thenAccept`나 `thenCompose`를 사용합니다.
- `World.spawn`처럼 월드를 직접 사용하는 메서드는 해당 위치의 region에서 호출해야 합니다. 설명에 이 조건이 없는 메서드는 어느 스레드에서나 호출할 수 있습니다.
- 호출한 스레드에서 바로 바꿀 수 없는 내용은 플레이어나 엔티티를 담당하는 region이 보통 다음 틱에 처리합니다.

### 여러 region에서 동시에 실행하기

플러그인은 기본적으로 [호환 게이트](../configuration.md#threadingyml-플러그인과-모드의-실행-방식) 안에서 한 번에 하나씩 실행됩니다. 이 API만 사용해도 자동으로 동시에 실행되지는 않습니다. 코드를 여러 스레드에서 안전하게 작성했다면 다음과 같이 선언합니다.

- 플러그인: `plugin.yml`에 `folia-supported: true`
- 모드: `neoforge.mods.toml`의 `[modproperties.<모드 id>]`에 `blastParallel = true`

선언하면 이벤트 처리기와 `forEach` 같은 작업이 여러 region에서 동시에 실행됩니다. 여러 region이 함께 쓰는 값은 `ConcurrentHashMap`이나 `AtomicInteger` 등으로 보호해야 하며, 다른 위치의 블록이나 엔티티는 `api.tasks()`를 통해 접근해야 합니다.

### 자주 발생하는 예외

| 예외 | 원인과 해결 방법 |
|---|---|
| `IllegalStateException: <이름> is not enabled` | 플러그인이 켜지기 전에 `BlastApi.of`를 호출함. `onEnable`에서 호출 |
| `IllegalStateException: <이름> is disabled` | 꺼진 플러그인의 API 객체를 사용함. 다시 켠 뒤에는 새 객체를 받아야 함 |
| 결과를 기다릴 때 `IllegalStateException` | 게임을 처리하는 스레드에서 `join()`이나 `get()`을 호출함. `thenAccept` 사용 |
| `CancellationException` | 대상 엔티티가 사라졌거나, 작업이 취소되었거나, 플러그인이 꺼짐 |
| `IllegalStateException: The Blast API is only available on Blast…` | 다른 서버에서 실행했거나, API 클래스를 jar에 포함함 |

`CompletableFuture`에서 발생한 예외는 자동으로 표시되지 않으므로, `exceptionally`나 `whenComplete`로 처리하는 것이 좋습니다.

## 기능

| 호출 | API | 용도 |
|---|---|---|
| `api.view(player)` | `PlayerView` | 한 플레이어에게만 보이는 블록, 엔티티 숨기기, 발광·이름·장비, 홀로그램 |
| `api.ai(mob)` | `MobAI` | 몹의 목표, 두뇌, 길찾기 변경 |
| `api.damage()` | `DamagePipeline` | 데미지 계산 단계별 값 변경 |
| `EventCause.current()` | `EventCause` | 현재 실행 중인 코드나 이벤트의 원인 |
| `api.tasks()` | `RegionTasks` | 위치나 엔티티를 담당하는 region에서 실행 |
| `api.regions()` | `RegionInfo` | region의 TPS, 틱 시간, 플레이어 수 조회 |
| `api.chunks()` | `ChunkAccess` | 청크를 비동기로 불러와 사용하는 동안 유지 |
| `api.mods()` | `ModBridge` | 모드의 아이템·블록·엔티티와 저장소(아이템, 유체, 에너지) 사용 |
| `api.menus()` | `Menus` | 상자 메뉴, 페이지, 텍스트 입력 |
| `api.on(이벤트)` | `EventFlow` | 조건, 횟수, 만료 시간을 지정한 이벤트 구독 |
| `api.blocks(world)` | `BlockBatch` | 많은 블록을 서버를 멈추지 않고 변경, 되돌리기 |
| `api.mobs()` | `CustomMobs` | 능력치, 장비, AI, 전리품을 묶은 몹 |

### 플레이어마다 다르게 보이기

```java
PlayerView view = api.view(player);
view.setBlock(location, Material.DIAMOND_BLOCK.createBlockData());
view.hide(entity);
view.glow(entity, true);
view.name(entity, Component.text("표적"));
view.hologram(location, Component.text("안내문"));
view.reset();
```

| 메서드 | 설명 |
|---|---|
| `setBlock`, `setBlocks`, `resetBlock`, `resetBlocks` | 보이는 블록을 바꾸거나 되돌림. 여러 블록은 `setBlocks`가 패킷을 적게 사용 |
| `hide`, `show`, `isHidden` | 엔티티나 다른 플레이어 숨기기 |
| `glow`, `name`, `equipment` | 발광, 이름, 장비 바꾸기. 값에 `null`을 넣으면 실제 상태로 표시 |
| `resetEntity`, `reset` | 엔티티 하나 또는 전체를 원래대로 되돌림 |
| `hologram` | 공중에 떠 있는 글자. `text`, `move`, `remove`로 변경 |

- 청크를 다시 받거나 재접속해도 유지되며, 실제 월드는 바뀌지 않습니다. 서버를 다시 시작하면 사라집니다.
- 클라이언트는 보이는 블록을 기준으로 움직입니다. 없는 블록을 보여 주면 통과할 수 없고, 있는 블록을 공기로 보여 주면 서버가 플레이어를 원래 위치로 되돌립니다.
- 여러 플러그인이 같은 블록을 바꾸면 마지막에 바꾼 내용이 보이고, 그것을 해제하면 이전 내용이 다시 보입니다.
- 플레이어의 이름은 `name`으로 바꿀 수 없습니다.

### 몹의 행동 바꾸기

```java
MobAI ai = api.ai(mob);
ai.removeGoals(goal -> goal.target());        // 공격 대상을 찾지 않음
ai.addGoal(1, myGoal);                        // Paper의 Goal. 숫자가 작을수록 우선
ai.setPathCost(PathKind.WATER, -1.0F);        // 물을 지나지 않음. null이면 기본값
ai.modifyPaths(path -> path.size() > 20 ? List.of() : path);   // 새 경로를 바꿈. 빈 목록이면 취소
```

주민, 피글린, 워든처럼 두뇌를 사용하는 몹은 활동과 기억을 바꿉니다. `hasBrain()`으로 구분할 수 있습니다.

```java
ai.addBehavior(NamespacedKey.minecraft("idle"), 0, myBehavior);   // MobBehavior 구현
ai.activate(NamespacedKey.minecraft("panic"));
ai.setMemory(NamespacedKey.minecraft("home"), location, null);
```

- `goals()`, `memory()`처럼 값을 반환하는 메서드는 몹을 담당하는 region에서 호출해야 합니다.
- 변경한 내용은 저장되지 않으며, 몹이 언로드되면 사라집니다. 계속 유지하려면 [커스텀 몹](#커스텀-몹-만들기)을 사용합니다.
- 주민은 직업이 바뀌거나 자라면 두뇌를 새로 만들므로 변경한 내용이 사라집니다.

### 다른 region에서 실행하기

```java
api.tasks().call(location, () -> location.getBlock().getType())
    .thenAccept(type -> player.sendMessage("블록: " + type));

api.tasks().repeat(mob, 20, 20, () -> mob.heal(1), () -> getLogger().info("몹이 사라짐"));
```

현재 스레드가 이미 그 위치를 담당하면 바로 실행합니다. 엔티티에 지정한 작업은 엔티티를 따라 이동합니다. 엔티티가 제거되거나 언로드되면 `CancellationException`으로 끝납니다.

| 메서드 | 설명 |
|---|---|
| `run`, `call` | 실행. `call`은 값을 반환 |
| `runLater`, `callLater` | 지정한 틱 뒤에 실행. 바로 실행되는 경우는 없음 |
| `repeat` | 취소할 때까지 반복 |
| `runGlobal`, `callGlobal` | 시간, 날씨, 게임 규칙, 월드 경계를 바꾸는 코드 실행 |

- 위치에 지정한 작업은 청크를 불러오지 않습니다. 언로드된 청크를 사용할 때는 [`ChunkAccess`](#청크-사용하기)를 사용합니다.
- 월드가 없는 위치로 `callLater`나 `repeat`를 호출하면 등록 전에 `NullPointerException`이 발생합니다. 스케줄러가 예약 중 예외를 던지면 Blast는 해당 작업의 등록을 해제하고 원래 예외를 호출자에게 전달합니다.
- `thenAccept`에 넣은 코드는 작업을 실행한 region에서 이어서 실행됩니다.

### region 상태 확인하기

```java
api.regions().at(location).ifPresent(region ->
    getLogger().info(region.tps() + " TPS, " + region.tickMillis() + "ms, 플레이어 " + region.players() + "명"));

if (api.regions().isOwned(location)) {
    location.getBlock().setType(Material.STONE);
}
```

TPS와 틱 시간은 최근 5초의 값입니다. region은 플레이어가 움직이면 합쳐지거나 나뉘므로, 결과를 오래 보관하지 않습니다.

### 데미지 바꾸기

```java
api.damage().on(DamageStage.ARMOR, context -> context.setDamage(context.damage() / 2));
```

단계는 다음 순서로 적용됩니다.

| 단계 | 줄어드는 이유 |
|---|---|
| `BASE` | 줄어들기 전의 데미지. `EntityDamageEvent`보다 먼저 호출 |
| `INVULNERABILITY` | 조금 전에 맞은 데미지. 최근 0.5초 안에 맞은 경우에만 호출 |
| `ARMOR` | 방어구 |
| `EFFECTS` | 저항 효과 |
| `ENCHANTMENTS` | 보호 등의 마법부여 |
| `ABSORPTION` | 흡수 효과의 추가 체력 |
| `FINAL` | 체력에서 실제로 빠지는 데미지 |

- `incoming()`은 단계 전, `damage()`는 단계 후의 데미지이고, `reduction()`은 이 단계가 줄인 양입니다.
- `setInvulnerabilityTicks(ticks)`로 맞은 뒤의 무적 시간을 바꿉니다. `ignoreInvulnerability()`는 `BASE`에서만 호출할 수 있습니다.
- `context`는 처리기가 실행되는 동안에만 사용할 수 있으므로 보관하지 않습니다.
- 모드가 바꾼 값도 반영됩니다. 취소된 공격에는 호출되지 않습니다.

### 청크 사용하기

```java
api.chunks().load(center, 3, ChunkAccess.Priority.NORMAL).thenAccept(chunks ->
    chunks.forEach(chunk -> count(chunk)).whenComplete((done, error) -> chunks.close()));
```

`forEach`는 각 청크를 담당하는 region에서 실행되므로, 작업이 끝나기 전에 `close()`를 호출하면 남은 작업이 취소됩니다. 호출한 스레드에서 바로 끝나지 않으므로 `try-with-resources` 대신 위와 같이 완료된 뒤에 닫습니다. 비동기 스레드에서 결과를 기다리는 경우에는 `try-with-resources`를 사용할 수 있습니다.

- 반지름 0은 청크 1개, 3은 7×7개입니다. 가까운 청크부터 불러오며, 없는 청크는 생성합니다.
- 우선순위는 `LOW`, `NORMAL`, `HIGH`, `URGENT`입니다. `LOW`는 플레이어에게 필요한 청크보다 나중에 처리합니다.
- `close()`를 호출하지 않으면 플러그인이 꺼질 때까지 청크가 메모리에 남습니다. 이렇게 유지한 청크는 틱을 처리하지 않습니다.

### 모드의 저장소 사용하기

```java
ItemStack wrench = api.mods().item(NamespacedKey.fromString("create:wrench"), 1);
api.mods().items(block, BlockFace.UP).ifPresent(items -> items.insert(wrench, false));
```

마지막 인수를 `true`로 지정하면 실제로 옮기지 않고 가능한 양만 계산합니다. 양동이처럼 채우면 다른 아이템으로 바뀌는 아이템은 읽기만 가능합니다.

| 메서드 | 설명 |
|---|---|
| `isLoaded`, `version`, `mods` | 모드 확인 |
| `items()`, `blocks()`, `entities()`, `fluids()` | 등록된 id 목록 |
| `item`, `block`, `spawn` | id로 아이템, 블록, 엔티티 만들기. 없는 id이면 `IllegalArgumentException` |
| `items(…)`, `fluids(…)`, `energy(…)` | 블록, 엔티티, 아이템의 저장소. 유체 단위는 mB, 에너지 단위는 FE |

저장소는 사본이 아니라 모드의 실제 저장소입니다. 블록이나 엔티티를 담당하는 region에서만 사용하고, 블록이 바뀔 수 있으므로 다음 틱에는 다시 가져와야 합니다.

### 메뉴 만들기

```java
api.menus().chest(Component.text("상점"), 3)
    .button(13, new ItemStack(Material.DIAMOND), click -> buy(click.player()))
    .open(player);

api.menus().input(player, Component.text("이름"), "", text -> text.isBlank() ? Component.text("비어 있음") : null)
    .thenAccept(text -> text.ifPresent(name -> rename(player, name)));
```

페이지가 있는 메뉴는 버튼 목록만 전달합니다.

```java
List<Menus.Button> buttons = homes.stream()
    .map(home -> new Menus.Button(icon(home), click -> click.player().teleportAsync(home)))
    .toList();
api.menus().paged(Component.text("집 목록"), 6).content(buttons).open(player);
```

- 플레이어는 메뉴에서 아이템을 꺼내거나 넣을 수 없습니다.
- 일반 메뉴는 1~6줄, 페이지 메뉴는 2~6줄입니다. 페이지 메뉴의 마지막 줄에는 이전·다음 버튼이 표시됩니다.
- 메뉴 하나를 여러 플레이어에게 보여 줄 수 있으며, 바꾼 내용은 모두에게 표시됩니다.
- 플러그인이 꺼지면 대기 중인 메뉴 열기 요청을 취소하고 해당 플러그인의 메뉴만 닫습니다. 새 버튼 동작은 차단하고 이미 열린 메뉴의 `onClose`는 정리를 위해 한 번 호출합니다. 플러그인을 다시 켜도 이전 요청은 실행되지 않습니다.
- `input`은 최대 50자를 입력받습니다. 결과 슬롯을 클릭했을 때 검사 함수가 `null`을 반환하면 그 문자열이 확정됩니다. 메뉴가 닫히기 전의 추가 입력과 중복 클릭은 무시합니다.
- 빈 문자열을 승인하면 `Optional.of("")`를 반환합니다. 승인 전에 메뉴를 닫으면 `Optional.empty()`를 반환합니다.
- 입력을 요청한 플러그인이 꺼질 때도 같은 규칙을 적용합니다. 아직 열리지 않은 입력 요청은 `Optional.empty()`로 끝납니다.

### 이벤트 기다리기

```java
api.on(BlockBreakEvent.class).where(event -> event.getPlayer().equals(player))
    .limit(3).expire(Duration.ofMinutes(1)).run(event -> event.setDropItems(false));
```

- `where`를 여러 번 호출하면 모든 조건을 만족해야 합니다. `cause`로 이벤트의 원인도 검사할 수 있습니다.
- `next()`는 이벤트 하나를 기다려 `CompletableFuture`로 반환합니다. `expire`로 지정한 시간이 지나면 `TimeoutException`으로 끝납니다.
- 각 메서드는 새 객체를 반환하므로, 공통 조건을 만들어 두고 여러 구독에 사용할 수 있습니다.

### 많은 블록 바꾸기

```java
BlockBatch.Run run = api.blocks(world).fill(x1, y1, z1, x2, y2, z2, data).undoable().start();
run.result().thenAccept(result -> player.sendMessage(result.changed() + "개 변경"));
```

기본적으로 region마다 틱당 5ms까지만 사용합니다. `undoable()`은 이전 블록과 상자 내용물을 메모리에 보관합니다.

- 필요한 청크는 자동으로 불러옵니다. 같은 블록을 여러 번 지정하면 마지막 값을 사용합니다.
- `run.progress()`는 0~1의 진행률을 반환하고, `run.cancel()`은 남은 작업을 중단합니다. 이미 바꾼 블록은 그대로 남습니다.
- 작업이 끝난 뒤 `run.undo()`로 한 번만 되돌릴 수 있습니다. 그동안 다른 플레이어가 같은 블록을 바꿨다면 그 내용은 사라집니다.
- 옆 블록의 물이나 레드스톤까지 갱신하려면 `physics(true)`를 지정합니다.

### 커스텀 몹 만들기

```java
CustomMobs.CustomMob<Zombie> guard = api.mobs().create(new NamespacedKey(plugin, "guard"), Zombie.class)
    .attribute(Attribute.MAX_HEALTH, 40)
    .ai((mob, ai) -> ai.removeGoals(goal -> goal.target()))
    .drops((mob, drops) -> drops.add(new ItemStack(Material.EMERALD)))
    .register();
guard.spawn(location);
```

몹은 월드와 함께 저장됩니다. 서버를 다시 시작한 뒤 같은 id로 등록하면 AI와 전리품이 다시 적용됩니다. 등록하지 않으면 일반 몹처럼 동작합니다.

- `setup`은 몹을 처음 만들 때 한 번, `ai`는 만들 때와 다시 불러올 때마다 호출됩니다.
- `spawn`은 해당 위치를 담당하는 region에서 호출해야 합니다.
- `guard.is(entity)`로 이 종류의 몹인지 확인하고, `guard.loaded()`로 현재 불러온 몹을 가져옵니다.
- 이미 사용 중인 id로 등록하면 `IllegalArgumentException`이 발생합니다.

## 원인 확인하기

`EventCause.current()`는 "누가"와 "무엇으로"를 순서대로 담고 있습니다. 예를 들어 플레이어가 부싯돌로 불을 붙인 TNT가 폭발하면 `PLAYER → ITEM → ENTITY` 순서로 나옵니다. 원인을 알 수 없으면 추측하지 않고 비어 있는 결과를 반환합니다.

```java
@EventHandler
public void onExplode(EntityExplodeEvent event) {
    EventCause cause = EventCause.current();
    cause.player().ifPresent(player -> getLogger().info(player.getName() + "의 폭발"));
    cause.last(Cause.Kind.ITEM).ifPresent(item -> getLogger().info("사용한 아이템: " + item.id()));
}
```

| 메서드 | 설명 |
|---|---|
| `all()` | 처음 원인부터 순서대로 모두 반환 |
| `root()`, `direct()` | 맨 처음 원인, 이벤트와 가장 가까운 원인 |
| `player()` | 이벤트와 가장 가까운 접속 중인 플레이어 |
| `last(종류)`, `has(종류)` | `PLAYER`, `ENTITY`, `BLOCK`, `ITEM`, `COMMAND`, `PLUGIN`, `MOD` 가운데 지정한 종류 찾기 |

예약한 작업 안에서는 그 작업을 예약한 코드의 원인이 이어집니다. 서버를 다시 시작하면 이전 원인은 남지 않습니다.
