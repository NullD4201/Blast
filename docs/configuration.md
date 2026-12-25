# 설정 설명서

Blast 서버의 설정 파일과 상태 확인 명령어를 설명합니다. 2026-12-26 기준의 소스 코드와 대조해 작성했습니다.

- [설정 파일](#설정-파일)
- [자주 사용하는 설정](#자주-사용하는-설정)
- [blast.yml: 성능과 스레드](#blastyml-성능과-스레드)
- [threading.yml: 플러그인과 모드의 실행 방식](#threadingyml-플러그인과-모드의-실행-방식)
- [mixins.yml: 모드의 Mixin 제어](#mixinsyml-모드의-mixin-제어)
- [blast.yml: 부가 기능](#blastyml-부가-기능)
- [콘솔 로그 번역](#콘솔-로그-번역)
- [commands.yml과 database.yml](#commandsyml과-databaseyml)
- [상태 확인 명령어](#상태-확인-명령어)
- [권장 JVM 옵션](#권장-jvm-옵션)
- [다른 서버와 다른 점](#다른-서버와-다른-점)

## 설정 파일

Blast의 설정 파일은 서버 폴더의 `blast-config`에 있으며, 파일이 없으면 서버를 시작할 때 기본값으로 만들어집니다.

| 파일 | 내용 | 변경한 값을 적용하는 방법 |
|---|---|---|
| `blast.yml` | 스레드, 청크, 빛, 부가 기능 | 항목마다 다름. 아래 표 참고 |
| `threading.yml` | 플러그인·모드를 직렬로 실행할지 여부 | `/blast reload` |
| `mixins.yml` | 모드의 Mixin 비활성화·직렬화 규칙 | 재시작 |
| `commands.yml` | 내장 명령어 사용 여부 | 재시작 |
| `database.yml` | 내장 기능의 저장 방식 | 재시작 |
| `console-translations.txt` | 직접 추가한 콘솔 번역. `console.translate`를 켜면 만들어짐 | 재시작 |

`server.properties`, `bukkit.yml`, `spigot.yml`, `purpur.yml`, `config/`의 Paper·NeoForge 설정은 원래 위치에서 그대로 사용합니다. 서버 폴더에 있는 `commands.yml`은 Bukkit의 명령어 별칭 파일이며, `blast-config/commands.yml`과 다른 파일입니다.

## 자주 사용하는 설정

| 상황 | 방법 |
|---|---|
| 플러그인이나 모드가 멀티스레드 때문에 문제를 일으키는지 확인 | `region-threading.enabled: false`로 바꾸고 재시작 |
| 특정 플러그인만 항상 직렬로 실행 | `threading.yml`에 `이름: serial` 추가 |
| 특정 모드의 Mixin이 문제를 일으킴 | `mixins.yml`에 규칙 추가 |
| TPS보다 먼 시야를 빨리 채우는 것이 중요 | `chunk-generation.slow-down-when-behind: false` |
| 청크 패킷을 수정하는 플러그인이 일부 플레이어에게만 적용되지 않음 | `chunk-packets.share: off` |
| 시야가 넓고 플레이어가 많아 멈춤이 생김 | [권장 JVM 옵션](#권장-jvm-옵션) 사용 |

## blast.yml: 성능과 스레드

| 설정 | 기본값 | 적용 | 설명 |
|---|---|:---:|---|
| `region-threading.enabled` | `true` | 재시작 | 월드를 region으로 나누어 여러 스레드가 동시에 틱을 처리합니다. `false`는 스레드 하나로 처리하는 안전 모드입니다. |
| `region-threading.threads` | `0` | 재시작 | 틱을 처리하는 스레드 수입니다. `0`이면 프로세서 수의 1/4(최소 1개)을 사용합니다. |
| `chunk-generation.nearest-player-first` | `true` | reload | 플레이어에게 가까운 청크부터 생성합니다. |
| `chunk-generation.slow-down-when-behind` | `true` | reload | region의 틱이 50ms를 넘는 동안, 플레이어에게서 3청크보다 먼 새 청크를 천천히 생성합니다. `false`이면 항상 최대 속도로 생성합니다. |
| `light.mode` | `vanilla` | 재시작 | 블록을 바꿨을 때의 빛 계산 방식입니다. `vanilla`는 별도 스레드에서, `region`은 틱을 처리하는 스레드에서 바로 계산합니다. `region`은 틱 시간을 더 사용합니다. |
| `chunk-packets.share` | `auto` | reload | 같은 청크를 받는 플레이어에게 직렬화한 패킷을 공유합니다. `auto`는 ProtocolLib이 있으면 공유하지 않습니다. `on`은 항상 공유하고, `off`는 공유하지 않습니다. |
| `chunk-packets.cache-megabytes` | `256` | reload | 공유할 패킷을 보관하는 메모리의 상한입니다. `0`이면 공유하지 않습니다. 60초 동안 사용하지 않은 패킷은 제거합니다. |

- `reload`로 표시한 설정은 `/blast reload`로 적용할 수 있습니다.
- Paper 전역 설정의 `threaded-regions.threads`가 1 이상이면 `region-threading.threads`보다 우선합니다. 안전 모드에서는 두 값을 모두 무시하고 스레드 하나를 사용합니다.
- region은 서로 떨어져 있는 플레이어 무리마다 만들어집니다. 모든 플레이어가 한곳에 모여 있으면 스레드를 늘려도 빨라지지 않습니다.
- Paper의 Anti-Xray를 켠 월드에서는 `chunk-packets.share` 값과 관계없이 패킷을 공유하지 않습니다. 플레이어마다 내용이 다를 수 있기 때문입니다.
- `chunk-packets.share: on`은 ProtocolLib이 있어도 공유합니다. 플레이어마다 청크 내용을 다르게 바꾸는 플러그인이 있으면 사용하지 마세요.

## threading.yml: 플러그인과 모드의 실행 방식

기존 플러그인과 모드는 대부분 스레드 하나에서 실행된다고 가정하고 작성되었습니다. Blast는 이런 코드를 **호환 게이트** 안에서 한 번에 하나씩 실행합니다. 게이트가 실행 중이어도 플러그인과 모드를 호출하지 않는 region은 계속 동시에 틱을 처리합니다.

```yaml
default: auto
plugins:
  MyPlugin: parallel
  OldPlugin: serial
mods:
  examplemod: serial
```

| 값 | 설명 |
|---|---|
| `auto` | region 지원을 선언한 플러그인과 모드만 동시에 실행하고, 나머지는 직렬로 실행합니다. |
| `serial` | 지원을 선언했더라도 항상 직렬로 실행합니다. |
| `parallel` | 항상 동시에 실행합니다. |

> [!CAUTION]
> `parallel`은 개발자가 멀티스레드 지원을 확인한 경우에만 사용하세요. 지원하지 않는 코드를 동시에 실행하면 아이템 복사나 데이터 손상이 발생할 수 있습니다.

- 플러그인은 이름, 모드는 모드 id로 적습니다. 대소문자는 구분하지 않습니다.
- `plugins`나 `mods`에 적은 값은 `default`보다 우선합니다.
- 개발자는 플러그인의 `plugin.yml`에 `folia-supported: true`를, 모드의 `neoforge.mods.toml`에 다음 내용을 넣어 지원을 선언합니다.

```toml
[modproperties.examplemod]
blastParallel = true
```

## mixins.yml: 모드의 Mixin 제어

바닐라 코드를 직접 수정하는 모드의 코드를 끄거나 직렬화합니다. 원본 모드 jar는 바뀌지 않습니다.

```yaml
rules:
  - mod: othermod
    mod-version: "[2.1.0,2.2.0)"
    mixin: com.example.othermod.mixin.UnsafeMixin
    handler: othermod$onTick
    action: disable
    reason: "틱마다 static 변수를 공유함"
```

`mod-version`과 `handler`는 생략할 수 있고, `action`에는 `disable`, `serialize`, `parallel` 중 하나를 지정합니다. 각 항목의 의미와 문제가 되는 Mixin을 찾는 방법은 [Mixin 호환 작업 안내서](mixin-compatibility-guide.md#5-blast-규칙-파일)를 참고하세요.

## blast.yml: 부가 기능

기반 프로젝트인 Youer에서 가져온 기능입니다. 금지 목록과 게임 관련 설정은 자동 시험으로 동작을 확인합니다. 따로 표시한 항목을 제외하면 `/blast reload`로 적용할 수 있습니다.

### 실행과 모드 검사

이 표의 설정은 재시작해야 적용됩니다.

| 설정 | 기본값 | 설명 |
|---|---|---|
| `blast.lang` | 운영 체제의 언어 | 서버 메시지의 언어입니다. 번역이 없으면 영어로 표시하며, 한국어 번역은 아직 없습니다. |
| `blast.show_logo` | `true` | 시작할 때 로고를 표시합니다. |
| `blast.libraries.check` | `true` | 시작할 때 라이브러리 파일을 검사합니다. |
| `blast.auto_delete_mods` | `true` | 클라이언트 전용 모드와, Blast의 기능과 중복되거나 충돌하는 모드를 `mods` 폴더에서 빼고 `delete/mods` 폴더에 보관합니다. |
| `message.require_neoforge` | 영어 안내문 | 모드가 필요한 서버에 일반 클라이언트가 접속했을 때 표시할 문구입니다. `%s`는 필요한 NeoForge 버전으로 바뀝니다. |
| `neoforge.bukkitpermissionshandler` | `true` | LuckPerms 같은 플러그인에서 지정한 권한을 모드에도 적용합니다. 지정하지 않은 권한은 모드의 기본값을 따릅니다. |
| `networkmanager.debug` | `false` | 서버가 접속하는 외부 주소를 로그에 표시합니다. |
| `networkmanager.intercept` | `[]` | 접속을 막을 외부 주소의 목록입니다. 주소에 적은 문자열이 포함되면 막습니다. |

> [!WARNING]
> `blast.auto_delete_mods`는 기본으로 켜져 있습니다. Lithium, C2ME, Moonrise, Krypton, ScalableLux, Async처럼 서버 구조를 바꾸는 모드와 OptiFine 같은 클라이언트 모드가 대상입니다. `mods` 폴더에 넣은 모드가 사라졌다면 `delete/mods`를 확인하세요.

### 금지 목록

`/bans`로 금지할 대상을 관리합니다. 해당 설정을 `true`로 바꿔야 검사합니다.

| 설정 | 기본값 | 설명 |
|---|---|---|
| `bans.item` | `false` | 아이템의 사용과 제작을 막습니다. |
| `bans.block` | `false` | 금지한 블록을 설치하면 공기로 바꿉니다. |
| `bans.enchantment` | `false` | 금지한 마법부여를 적용하지 않습니다. |
| `bans.entity.enable` | `false` | 금지한 생물이 월드에 추가되지 않게 합니다. 플레이어, 갑옷 거치대, NPC는 제외합니다. |
| `bans.entity.vanilla_entity.enable` | `false` | 바닐라 생물을 `whitelist`에 적은 것만 허용합니다. `bans.entity.enable`도 `true`여야 하며, `whitelist`가 비어 있으면 아무것도 막지 않습니다. |

| `bans.recipe` | `false` | 금지한 제작법으로 만들 수 없게 합니다. `/bans add recipe <제작법 id>`로 추가합니다. 조합법을 직접 검색하는 일부 모드 기계에는 적용되지 않을 수 있습니다. |
| `bans.world` | `false` | 플레이어가 금지한 월드로 이동하지 못하게 합니다. `/bans add world <월드 id>`로 추가합니다. 이미 그 월드에 있는 플레이어는 내보내지 않습니다. |

### 자동 청소

| 설정 | 기본값 | 설명 |
|---|---|---|
| `entity.clear.item.enable` | `false` | 떨어진 아이템을 정해진 시간마다 제거합니다(재시작 필요). |
| `entity.clear.monster.enable` | `false` | 이름이 없는 몬스터를 정해진 시간마다 제거합니다(재시작 필요). |
| `entity.clear.*.time` | `1800` | 실행 간격(초)입니다. 첫 실행은 서버를 시작하고 60초 뒤입니다(재시작 필요). |
| `entity.clear.*.whitelist` | `[]` | 제거하지 않을 종류입니다. `DIAMOND`나 `ZOMBIE`처럼 Bukkit 이름으로 적습니다. |
| `entity.clear.*.msg` | 영어 안내문 | 실행한 뒤 모두에게 표시할 문구입니다. `%size%`는 제거한 수로 바뀌며, 비워 두면 표시하지 않습니다. |

### 죽었을 때 아이템과 경험치 유지

게임 규칙 `keep_inventory`를 켜면 항상 유지합니다. 끈 상태에서는 다음 설정을 사용합니다.

| 설정 | 기본값 | 설명 |
|---|---|---|
| `keepinventory.global.enable` | `false` | 모든 월드에 `global.inventory`와 `global.exp`를 적용합니다. |
| `keepinventory.global.inventory`, `keepinventory.global.exp` | `true` | 아이템과 경험치를 유지할지 각각 정합니다. |
| `keepinventory.<월드 이름>.inventory`, `keepinventory.<월드 이름>.exp` | `false` | `global.enable`이 `false`일 때 월드별로 정합니다. |
| `keepinventory.permission.enable` | `false` | 권한이 있는 플레이어의 아이템과 경험치를 유지합니다. OP도 기본으로 권한이 있습니다. |
| `keepinventory.permission.inventory`, `keepinventory.permission.exp` | `blast.keepinventory.*` | 검사할 권한의 이름입니다. |

모드가 추가한 장비 칸은 게임 규칙만 확인하는 경우가 있어 이 설정이 적용되지 않을 수 있습니다.

### 게임 규칙과 백업

| 설정 | 기본값 | 설명 |
|---|---|---|
| `anvilfix.enchantment_fix` | `false` | 모루에서 같은 레벨의 마법부여를 합치면 일반 최대 레벨을 넘어도 1레벨 올립니다. |
| `anvilfix.max_enchantment_level` | `32767` | 위 기능을 사용할 때의 최대 레벨입니다. |
| `events.explosion` | `false` | `true`이면 폭발이 블록을 부수거나 불을 붙이지 않습니다. 생물이 받는 피해는 그대로입니다. |
| `events.join_message`, `events.quit_message` | `true` | `false`이면 기본 접속·퇴장 메시지를 표시하지 않습니다. 플러그인이 지정한 메시지는 표시합니다. |
| `custom.no_villager` | `false` | 주민이 월드에 추가되지 않게 합니다. |
| `custom.disabled_spawner` | `false` | 스포너를 설치하면 공기로 바꿉니다. |
| `fakeplayer.callbukkitevent` | `false` | 모드가 만든 가짜 플레이어의 플레이어 이벤트를 플러그인에 전달합니다. |
| `backup_world.enable` | `false` | 월드 폴더를 정해진 시간마다 `YouerBackups` 폴더에 압축해 저장합니다(재시작 필요). |
| `backup_world.interval` | `3600` | 백업 간격(초)입니다(재시작 필요). |
| `backup_world.max_backups` | `5` | 보관할 개수입니다. 넘으면 오래된 백업부터 삭제하고, `0`이면 삭제하지 않습니다. |
| `backup_world.use_zstd` | `false` | `.zip` 대신 `.tar.zst`로 저장합니다. |

백업을 시작할 때 월드를 먼저 저장하고, 복사하는 동안에는 월드를 저장하지 않습니다. 기본 월드 폴더만 백업하며, 플러그인과 설정 파일은 포함하지 않습니다.

### 삭제된 설정

Youer의 설정 가운데 동작하지 않거나 다른 설정과 중복되던 항목은 삭제했습니다. 이전 `blast.yml`에 남아 있으면 서버를 시작할 때 자동으로 지웁니다.

| 삭제된 설정 | 대신 사용할 방법 |
|---|---|
| `events.fire_tick` | `/gamerule fire_spread_radius_around_player 0` |
| `events.farmlandTrample` | `purpur.yml`의 `blocks.farmland.disable-trampling` |
| `max-bees-in-hive` | `purpur.yml`의 `settings.blocks.beehive.max-bees-inside` |
| `custom.lava_speed.*` | `purpur.yml`의 `blocks.lava.speed.*` |
| `custom.entity_tp_end`, `custom.entity_tp_nether` | `purpur.yml`의 `gameplay-mechanics.entities-can-use-portals` |
| `settings.messages.ping-command-output` | `purpur.yml`의 같은 설정 |
| `threadpriority.server_thread` | `region-threading.threads`로 틱 스레드 수 조절 |
| `anvilfix.maximumrepaircost`, `enchantment-table-book-animation-tick`, `recipe.warn`, `permissions.debug.*`, `pluginchannel.debug`, `player_modlist_blacklist.*`, 나머지 `custom.*` | 없음 |

## 콘솔 로그 번역

`blast.yml`에서 `console.translate`를 `true`로 바꾸고 재시작하면 콘솔 로그를 `blast.lang`의 언어로 표시합니다. 기본값은 `false`이며, 현재 한국어(`ko_KR`) 번역만 포함되어 있습니다.

```yaml
blast:
  lang: ko_KR
console:
  translate: true
```

- 콘솔에 표시되는 내용만 번역합니다. `logs/latest.log`에는 원문이 기록되므로 오류를 검색하거나 다른 사람에게 보낼 때 사용할 수 있습니다.
- Minecraft, NeoForge, Paper, Blast에서 자주 나오는 문장과 일부 모드·플러그인의 문장을 번역합니다. 목록에 없는 문장과 오류의 상세 내용은 원문으로 표시됩니다.
- 채팅은 번역하지 않습니다. 콘솔에 표시되는 명령어 실행 결과는 번역하지만, 게임 안의 메시지는 바뀌지 않습니다.
- 서버 관리 패널이나 스크립트가 `Done (...)! For help` 같은 영어 문장으로 서버 상태를 확인한다면 켜지 마세요.
- 한글이 깨져 보이면 JVM 옵션에 `-Dstdout.encoding=UTF-8`을 추가하고, Windows에서는 서버를 시작하기 전에 `chcp 65001`을 실행하세요.

번역을 추가하거나 바꾸려면 `blast-config/console-translations.txt`에 한 줄씩 적습니다. 포함된 번역보다 우선합니다.

```text
[MyPlugin] Loaded {} homes for {w} => [MyPlugin] {2}: 집 {1}개를 불러왔습니다.
```

| 표시 | 설명 |
|---|---|
| `{}` | 원문에서는 임의의 내용을 뜻합니다. 번역문에서는 원문에 나온 순서대로 들어갑니다. |
| `{w}` | 플레이어 이름처럼 공백이 없는 내용입니다. |
| `{1}`, `{2}` | 번역문에서 순서를 바꿀 때 사용합니다. 숫자는 원문에 나온 순서입니다. |

원문은 시간과 `INFO` 같은 표시를 제외한 한 줄 전체와 일치해야 합니다. 형식이 잘못된 줄은 서버를 시작할 때 줄 번호와 함께 표시됩니다.

## commands.yml과 database.yml

`blast-config/commands.yml`에서 내장 명령어를 켤 수 있으며, 기본값은 모두 `false`입니다. 같은 기능의 플러그인을 사용하면 끈 상태로 두세요.

| 항목 | 명령어 | 기능 |
|---|---|---|
| `worlds` | `/worlds` | 월드 생성, 삭제, 이동 |
| `warps` | `/warps` | 지정한 위치로 이동 |
| `tpa` | `/tpa`, `/tpaccept`, `/tpadeny` | 다른 플레이어에게 이동 요청 |
| `back` | `/back` | 이동하거나 죽기 전의 위치로 돌아가기 |
| `menus` | `/menus` | `blast-config/menu`의 파일로 만든 메뉴 열기 |
| `hide`, `hideall`, `vanish` | 이름과 같음 | 플레이어 숨기기 |
| `hat` | `/hat` | 보조 손의 아이템을 머리에 착용 |
| `openinv` | `/openinv` | 다른 플레이어의 인벤토리와 엔더 상자 열기 |
| `entitylimits` | `/entitylimits` | 엔티티 수 제한 |

- 이동 명령어는 다른 region이나 월드로도 이동할 수 있습니다.
- `/hide`는 다른 플레이어를 자신에게만 숨기고, `/hideall`은 서로 보이지 않게 하며, `/vanish`는 자신을 모두에게서 숨깁니다. 나중에 접속한 플레이어에게는 적용되지 않습니다.
- `/entitylimits add <수>`는 손에 든 생성 알의 생물을 현재 월드에서 지정한 수까지만 생성하게 합니다. 이미 있는 생물은 제거하지 않습니다.
- `/worlds`로 만든 월드는 `blast-config/worlds.yml`에 기록되며, 서버를 시작할 때 자동으로 불러옵니다.

내장 기능의 데이터는 기본적으로 `blast-config/database/blast.db`(SQLite)에 저장합니다. MySQL을 사용하려면 `database.yml`에 접속 정보를 적고 `features` 아래의 기능별 값을 `mysql`로 바꿉니다. 기능별 값이 `default`보다 우선하므로 `default`만 바꾸면 적용되지 않습니다. 기존 데이터는 `/blast migratedb <기능|all> <sqlite|mysql>`로 옮깁니다. MySQL 저장과 데이터 이전은 아직 시험하지 않았습니다.

## 상태 확인 명령어

`/blast` 명령어에는 `blast.command.blast` 권한이 필요하며, OP는 기본으로 사용할 수 있습니다.

| 명령어 | 내용 |
|---|---|
| `/blast threads` | 플러그인·모드별 실행 방식과 게이트 사용량. 점유율이 높은 순서로 표시 |
| `/blast threads reset` | 게이트 통계 초기화 |
| `/blast mixins` | 모드별 Mixin 개수, 경고, 적용된 규칙 |
| `/blast mixins <모드 id>` | 모드의 Mixin별 실행 방식과 경고 |
| `/blast mixins check` | 아직 불러오지 않은 클래스까지 모두 불러와 적용되지 않는 Mixin을 확인 |
| `/blast chunks` | 만든 청크 패킷과 공유한 패킷의 수, 사용 중인 메모리 |
| `/blast reload` | 설정 다시 읽기 |
| `/blast mods` | 서버의 모드 목록 |
| `/blast packetstats <start\|stop\|status>` | 패킷 종류별 전송량 측정 |
| `/blast printthreadcost` | 스레드별 CPU 사용 시간을 파일로 저장 |

`/blast threads`는 다음 형식으로 표시합니다.

```text
plugin 이름 버전 [직렬, not declared] 점유 12.3% (최대 4.5ms), 호출 1000회, 대기 6.7ms, 다른 region 사용 8회, 게이트 없이 접근 0회
```

- **점유**: 측정 시간 중 이 플러그인이 게이트를 사용한 비율입니다. 합계가 100%에 가까우면 직렬로 실행하는 코드가 병목입니다.
- **최대**: 게이트를 한 번에 가장 오래 사용한 시간입니다. 50ms를 넘으면 틱이 밀릴 수 있습니다.
- **대기**: 다른 플러그인이나 region을 기다린 시간의 합계입니다.
- **다른 region 사용**: 다른 region의 블록이나 엔티티에 접근한 횟수입니다. 이때 대상 region의 틱이 잠시 멈춥니다.
- 대괄호의 두 번째 값은 실행 방식을 정한 근거입니다. `not declared`는 region 지원을 선언하지 않았다는 뜻이고, `threading.yml`은 설정 파일에서 지정했다는 뜻입니다.

## 권장 JVM 옵션

힙 8GB, 플레이어 60명이 흩어져 이동하는 시험에서 서버 전체가 멈추는 현상(Full GC)을 없앤 옵션입니다.

```text
-Xms8G -Xmx8G --add-modules=jdk.incubator.vector -XX:+UnlockExperimentalVMOptions -XX:G1ReservePercent=20 -XX:InitiatingHeapOccupancyPercent=15 -XX:G1MixedGCLiveThresholdPercent=90
```

옵션은 `-jar` 앞에 적고, 힙 크기는 서버의 메모리에 맞게 조절합니다. `--add-modules=jdk.incubator.vector`는 서버가 시작할 때 권장하는 SIMD 옵션이며, 나머지 옵션의 효과는 [측정 결과](benchmarks/2026-12-24-stage5-performance.md#권장-jvm-옵션)에 있습니다.

## 다른 서버와 다른 점

- `server.properties`의 `spawn-monsters`는 Minecraft 26.3에서 사용되지 않습니다. `/gamerule spawn_monsters false`를 사용하세요.
- `/tick rate`와 `/tick sprint`는 지원하지 않습니다. `/tick freeze`, `unfreeze`, `step`, `query`는 사용할 수 있습니다.
