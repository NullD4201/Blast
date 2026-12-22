# Blast API 안내서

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

API는 서버에 들어 있으므로 플러그인 jar에 포함하지 않습니다.

```java
BlastApi api = BlastApi.of(plugin);      // 플러그인. 활성화된 뒤에 호출
BlastApi api = BlastApi.ofMod("mymod");  // 모드. 모드 로드가 끝난 뒤에 호출
```

## 공통 규칙

- 플러그인이 꺼지면 이 API로 등록한 작업, 메뉴, 표시, 구독, 청크, 몹 정의를 모두 해제합니다. 직접 해제할 때는 반환된 `Registration`의 `cancel()`을 호출합니다.
- 게임을 처리하는 스레드에서 끝나지 않은 결과를 `join()`이나 `get()`으로 기다리면 `IllegalStateException`이 발생합니다. 다른 region이 이 스레드를 기다리고 있으면 서버가 멈출 수 있기 때문입니다. `thenAccept`나 `thenCompose`를 사용합니다.
- `World.spawn`처럼 월드를 직접 사용하는 메서드는 해당 위치의 region에서 호출해야 합니다. 설명에 이 조건이 없는 메서드는 어느 스레드에서나 호출할 수 있습니다.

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

청크를 다시 받거나 재접속해도 유지되며, 실제 월드는 바뀌지 않습니다. 서버를 다시 시작하면 사라집니다.

### 다른 region에서 실행하기

```java
api.tasks().call(location, () -> location.getBlock().getType())
    .thenAccept(type -> player.sendMessage("블록: " + type));

api.tasks().repeat(mob, 20, 20, () -> mob.heal(1), () -> getLogger().info("몹이 사라짐"));
```

현재 스레드가 이미 그 위치를 담당하면 바로 실행합니다. 엔티티에 지정한 작업은 엔티티를 따라 이동합니다. 엔티티가 제거되거나 언로드되면 `CancellationException`으로 끝납니다.

### 데미지 바꾸기

```java
api.damage().on(DamageStage.ARMOR, context -> context.setDamage(context.damage() / 2));
```

단계는 `BASE`, `INVULNERABILITY`, `ARMOR`, `EFFECTS`, `ENCHANTMENTS`, `ABSORPTION`, `FINAL` 순서로 적용됩니다.

### 청크 사용하기

```java
api.chunks().load(center, 3, ChunkAccess.Priority.NORMAL).thenAccept(chunks ->
    chunks.forEach(chunk -> count(chunk)).whenComplete((done, error) -> chunks.close()));
```

`forEach`는 각 청크를 담당하는 region에서 실행되므로, 작업이 끝나기 전에 `close()`를 호출하면 남은 작업이 취소됩니다. 호출한 스레드에서 바로 끝나지 않으므로 `try-with-resources` 대신 위와 같이 완료된 뒤에 닫습니다. 비동기 스레드에서 결과를 기다리는 경우에는 `try-with-resources`를 사용할 수 있습니다.

### 모드의 저장소 사용하기

```java
ItemStack wrench = api.mods().item(NamespacedKey.fromString("create:wrench"), 1);
api.mods().items(block, BlockFace.UP).ifPresent(items -> items.insert(wrench, false));
```

마지막 인수를 `true`로 지정하면 실제로 옮기지 않고 가능한 양만 계산합니다. 양동이처럼 채우면 다른 아이템으로 바뀌는 아이템은 읽기만 가능합니다.

### 메뉴 만들기

```java
api.menus().chest(Component.text("상점"), 3)
    .button(13, new ItemStack(Material.DIAMOND), click -> buy(click.player()))
    .open(player);

api.menus().input(player, Component.text("이름"), "", text -> text.isBlank() ? Component.text("비어 있음") : null)
    .thenAccept(text -> text.ifPresent(name -> rename(player, name)));
```

### 이벤트 기다리기

```java
api.on(BlockBreakEvent.class).where(event -> event.getPlayer().equals(player))
    .limit(3).expire(Duration.ofMinutes(1)).run(event -> event.setDropItems(false));
```

### 많은 블록 바꾸기

```java
BlockBatch.Run run = api.blocks(world).fill(x1, y1, z1, x2, y2, z2, data).undoable().start();
run.result().thenAccept(result -> player.sendMessage(result.changed() + "개 변경"));
```

기본적으로 region마다 틱당 5ms까지만 사용합니다. `undoable()`은 이전 블록과 상자 내용물을 메모리에 보관합니다.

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

## 원인 확인하기

`EventCause.current()`는 "누가"와 "무엇으로"를 순서대로 담고 있습니다. 예를 들어 플레이어가 부싯돌로 불을 붙인 TNT가 폭발하면 `PLAYER → ITEM → ENTITY` 순서로 나옵니다. 원인을 알 수 없으면 추측하지 않고 비어 있는 결과를 반환합니다.
