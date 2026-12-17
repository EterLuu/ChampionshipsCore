# 配置参考

下表路径相对于 `plugins/ChampionshipsCore/`。各文件用独立的 `dont-edit-this.version` 记录结构版本。编辑前先按用途找到文件，保留现有版本头和无关的自定义值。

| 要做的事 | 文件 | 版本与入口 |
| --- | --- | --- |
| 切换大厅模式、连接数据库、Redis 或远端 Worker | `config.yml` | v2，`mode`、`database`、`redis`、`bingo` |
| 开放游戏、指定正式赛地图、调计分和日常队列 | `config/games.yml` | v2，`games.<PascalCase>` |
| 改赛前介绍、下轮提示和计分公告 | `config/rules.yml` | v2，`titles`、`schedule`、`games` |
| 改大厅、地图编辑、地图状态和游戏侧栏 | `config/scoreboards.yml` | v2，`settings`、`style`、`values`、`presentation`、`boards` |
| 改菜单和通用文案 | `config/gui.yml`、`config/message.yml` | 均为 v2 |
| 调场地空间、点位和机关 | 各图 `map.yml` 或 `games/bingo/areas/<地图>.yml` | v2，按[地图编辑流程](../02-games/03-map-editing.md)保存 |

## 服务器和游戏

数据库连接只使用 `database.ssl-mode` 选择加密模式，默认 `disable`。`ssl-root-cert` 默认为空，PostgreSQL 的 `schema` 默认为 `public`。连接和读取超时分别为 20 秒和 30 秒。

主配置还保留身份、队伍限制、大厅位置、聊天、轮次倍率、榜单连接、测试准入和世界虚拟化。逐项开关、地图池与玩法参数集中在 [games.yml 默认资源](../../core/core-runtime/src/main/resources/games.yml)。21 个游戏必须各有一项，键名与 [游戏指南](../02-games/01-games.md)第三列一致。例如激流勇进的配置名为 `RiptideRush`，命令为 `riptide`，模板目录为 `riptiderush`。

| 每个游戏下的键 | 用法 |
| --- | --- |
| `enabled` | 控制该游戏是否启用 |
| `formal-maps` | 按注册名列出正式赛地图顺序，空列表通常取登记地图。烫手鳕鱼须先配置地图池 |
| `leaderboard-sync` | 选择日常榜单同步项目，连接与总开关在主配置 |
| `daily` | 控制日常开放、人数、队伍容量、倒计时与并发，须有对应适配器 |
| `rules` | 存放游戏参数及默认时长。跑酷追击的追击次数上限为 `games.ParkourTag.rules.max-chaser-times` |
| `scoring` | 存放玩法分值与计分系数。正式赛轮次倍率另由赛事或主配置提供 |

`games.Bingo.rules` 下的 `prefix` 默认为空，`cards.tierlist` 默认为 `default`，`filters.exclude` 和 `filters.caps` 分别为空列表和空映射。Bingo 的卡池选择、难度权重、筛选、语言、投票和奇遇参数已并入 `games.Bingo.rules`，名次与连线分归 `games.Bingo.scoring`。例如把 `games.Bingo.rules.cards.selected` 设为 `default` 会选取 `games/bingo/cards/default.yml`。实际卡片、语言、标签、难度表与地图仍在 `games/bingo/`。本地或远端执行由主配置的 `bingo.execution-mode` 选择。

## 介绍、公告和侧栏

[rules.yml 默认资源](../../core/core-runtime/src/main/resources/rules.yml)的 `titles` 定义四节标题。`games.<PascalCase>` 下的 `goal`、`play`、`score`、`tips` 是纯文本说明。`announcement.introduction` 与 `announcement.points` 是两组带色公告。下轮提示由 `schedule.next-round-soon` 提供，`schedule.border` 统一添加边框。计分说明应与实际分值一同更新，详见[介绍格式](../04-development/06-game-integration.md#游戏介绍的统一格式)。

赛程时长按游戏秒计，每秒 20 tick。以下三项在 v2 中显式配置。

| `schedule` 下的键 | 默认秒数 | 生效范围 |
| --- | ---: | --- |
| `opening-countdown-seconds` | 10 | 首轮和决赛开场，须为正整数。开始时播报介绍，剩 5 秒播报计分或决赛规则。短于 5 秒时两条同时播报 |
| `inter-round-countdown-seconds` | 5 | 后续轮，须为正整数。开始时播报下轮提示，同时等待场地就绪 |
| `arena-preparation-seconds` | 12 | 本地入场未完成介绍且没有独立准备计时时，在最后 5 秒前预留的最短时间。设为 0 沿用玩法原倒计时 |

[scoreboards.yml 默认资源](../../core/core-runtime/src/main/resources/scoreboards.yml)的大厅和全部 21 个游戏只使用原生 `{...}` 字段。赛事大厅按查看者读取积分与排名，游戏按当前会话填值。每板最多 15 行。自定义地图覆盖写在 `boards.games.<PascalCase>.maps.<地图>`。Core 默认启用 `settings.papi-fallback: true`，供自定义模板中的外部表达式使用。现有 PlaceholderAPI 扩展继续供其他插件调用。远程 Bingo 由 Worker 按开局时收到的模板与本场数据渲染。字段见[侧栏记分板](../02-games/05-presentation.md#侧栏记分板)。

游戏菜单使用 `config/message.yml` 的 `catalog.games.<PascalCase>` 作为展示目录。修改通用卡片请编辑 `config/gui.yml` 顶部的 `buttons`，只修改单个游戏时可按[卡片覆盖规则](../04-development/09-presentation-resources.md#大厅组队和排行榜)保留其他默认值。

## 地图与蓝图

[Map Studio](../02-games/03-map-editing.md) 不要求玩家绑定世界。`config/gui.yml` v2 的 `map-editor.menus` 下，`studio-hub` 定义入口，`step-list` 定义四页检查器，`prepare-toolbar.items` 只提供指南针和画笔外观。`config/message.yml` v2 提供 `studio.session` 和 `studio.template` 等提示。修改菜单前核对[展示资源契约](../04-development/09-presentation-resources.md#地图编辑和输入)。

地图 `timer` 为可选秒数。留空时，`BaseGameConfig.getTimer()` 读取 `config/games.yml` 的对应玩法规则，通常为 `default-timer`。霜冻纷争、合成盛宴、龙蛋狂欢和硫方足球分别读取 `round-limit-seconds`、`default-service-seconds`、`default-round-timer` 和 `regulation-seconds`。在“地图参数覆盖”用 Shift + 右键清除本图时限覆盖。切勿把继承值抄回全部地图。

21 个游戏的内置默认资源均为 `<game_slug>/map.yml`。按玩法使用 `bounds.min`、`bounds.max`、`spawns.spectator`、`spawns.introduction`、`spawns.introduction-game-mode` 和 `replication.*`。向量仅有 `{x, y, z}`，禁止 Bukkit 类型标记。只有 TGTTOS 使用 `countdown-block-disappearance`。

位置只接受有序 YAML 映射，列表元素和嵌套点位采用相同格式。坐标按四舍五入最多保存四位小数，朝向最多两位，零不带负号。`lobby.location` 和 Bingo 的 `spawns.spectator` 在首位写 `world`，使用 Bukkit 世界名。

```yaml
# 大厅
lobby:
  location: {world: world, x: 0.5, y: 80, z: 0.5, yaw: 0, pitch: 0}
# Bingo 区域文件
spawns:
  spectator: {world: bingo, x: 0, y: 128, z: 0, yaw: 90, pitch: 0}
# 本地地图
spawn-points:
  - {x: 43.5, y: 115, z: 186.5, yaw: -178.64, pitch: -2.25}
```

硫方足球换色方块、合成盛宴资源与工作站、选区端点和副本向量仅写三轴。边界收缩时间和药水效果仍使用原有规则字符串。

20 个本地游戏只在模板草稿和新发布版保存局部坐标，已发布版保持只读。Bingo 在 `REMOTE` 与 `LOCAL` 下均从大厅编辑 `games/bingo/areas/<地图>.yml`，保存会将该图标为待发布。BuildMart 作者维护 `games/buildmart/blueprints/*.yml`，程序把同名编译缓存写入 `state/cache/buildmart-blueprints/*.ccbp`。请保留只有二进制文件的旧蓝图。详见[地图模板与世界虚拟化](../04-development/05-world-templates-and-virtualization.md)。

## 统一版本基线

`dont-edit-this.version: 2` 同时适用于上表、`games/bingo/lang/*.yml`、教学配置、地图草稿和发布版、`manifest.yml`、`revision.yml`、BuildMart 的 `assets/material-manifest.yml` 和配套插件。内容修订 `rev_<N>` 由发布与回滚维护。`world` 下的 `format-version`、`min-data-version`、`max-data-version`、`server-data-version`、`paper-world-version` 用于[世界兼容性检查](../04-development/05-world-templates-and-virtualization.md#模板版本与兼容性)。

## 配套插件

三个插件在各自服务器的 `plugins/` 下读取独立文件，版本头均为 `dont-edit-this.version: 2`。各自的 `migrateIfNeeded` 在合并默认值前核验版本。当前文件保持原样。版本缺失、非整数或超出支持范围时拒绝加载。

| 文件 | 本机配置 |
| --- | --- |
| `ChampionshipsAuthBridge/config.yml` | 资料同步、Bot 策略、准入归属、首次同步前策略和转发凭据验证 |
| `ChampionshipsAuthProxy/config.yml` | 代理准入、Bot 策略、离线缓存、后端路由和转发凭据签发 |
| `ChampionshipsBingoWorker/config.yml` | Worker 身份、Redis、返回路由、世界槽、种子筛选、测试和转发凭据验证 |

两端认证消息共用 `messages.unbound`、`messages.banned`、`messages.revoked`、`messages.maintenance`、`messages.unavailable`。Bridge 另有 `messages.uuid-mismatch` 和 `messages.username-updated`。封禁日期及缺省值归 `ban-presentation`，后端转发拒绝文案归 `forwarding-ticket.rejected-message`。接口地址和密钥按[认证部署](../01-getting-started/01-auth-deployment.md)配置。Worker 不另设游戏规则和侧栏文件。

## 升级核对

1. 在隔离目录保存旧配置副本，核对服务器版本、游戏名、地图池和对应资产。不要先手工提高版本。
2. Core 启动时由 `PluginLayoutMigrator` 在服务装配前核验上表基线，激流教学配置同为 v2。后续版本通过 `ConfigUpgrade` 逐版转换，在同目录原子替换可写配置。已发布地图只读。低于基线或高于支持版本时停止加载对应配置，恢复匹配的备份后再检查。
3. 逐项对照自定义值，核对 21 个游戏键、地图版本、侧栏标题与队伍视角。认证与 Worker 配置应核对地址、密钥和超时，避免将密钥写入日志。再次启动确认迁移没有重复改写。
