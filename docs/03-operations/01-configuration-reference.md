# CC 2.0 配置参考

先按生效范围选文件。服务器连接影响整个进程，玩法与计分按游戏生效，空间数据随地图发布，远端比赛沿用开局时冻结的展示。修改一个游戏的图标只需改展示目录，调整倒计时则要先分清赛程时钟与本图时限。

## 文件与所有者

所有受管配置用 `dont-edit-this.version: 2` 表示结构版本。文件开头固定为两行，版本值是整数。

```yaml
dont-edit-this:
  version: 2
```

下表各行均为 v2。Core 路径相对于 `cc-core` 的 `plugins/ChampionshipsCore/`，模板根目录 T 表示 `templates/<game-slug>/<map>/`，R 表示其下的 `revisions/rev_<N>/`。其他插件从本服 `plugins/` 读取。

| 实例和插件 | 文件 | 管理内容 |
| --- | --- | --- |
| cc-core · Core | `config.yml` | 运行模式、数据库、身份、队伍、大厅、权重、Redis、远端路由和世界策略 |
| cc-core · Core | `config/games.yml` | 21 项游戏的开放范围、地图池、日常、榜单、玩法与计分 |
| cc-core · Core | `config/rules.yml` | 四节介绍、赛程与投票时长、规则公告与计分简报 |
| cc-core · Core | `config/scoreboards.yml` | 大厅、地图状态、编辑与游戏侧栏 |
| cc-core · Core | `config/message.yml` | 色板、品牌、前缀、游戏目录、消息、展示样式与日志 |
| cc-core · Core | `config/gui.yml` | 共享按钮、菜单布局、物品、热栏和交互状态 |
| cc-core · Core | `games/bingo/lang/zh_CN.yml`、`games/bingo/lang/en_US.yml` | 题面、胜利条件与投票语言 |
| cc-core · Core | `games/bingo/areas/<map>.yml` | Bingo 本地及远端共用的区域登记 |
| cc-core · Core | `games/riptiderush/introduction.yml` | 激流教学参数和局部点位 |
| cc-core · Core | T 下的 `manifest.yml`、R 下的 `revision.yml` | 当前与上一修订、世界格式和消费方式 |
| cc-core · Core | T 下的 `draft/map.yml`、R 下的 `map.yml` | 可编辑草稿与只读发布配置 |
| cc-core · Core | T 下的 `draft/draft-meta.yml` | 保存草稿的基准修订和保存时间 |
| cc-core · Core | 草稿或发布版的 `assets/material-manifest.yml` | BuildMart 材料审查结果 |
| cc-core · AuthBridge | `ChampionshipsAuthBridge/config.yml` | 资料同步、后端准入、Bot 策略与转发验证 |
| cc-bingo · Worker | `ChampionshipsBingoWorker/config.yml` | 执行端身份、Redis、返回路由、世界槽、筛种和转发验证 |
| cc-bungeecord · AuthProxy | `ChampionshipsAuthProxy/config.yml` | 前端准入、缓存、路由和转发签发 |

JAR 中的 21 份 `<game_slug>/map.yml` 和 `riptiderush/introduction.yml` 同样使用 v2。插件描述、测试场景、卡池、标签、难度表和蓝图源文件按各自格式读取。不要给这些文件批量加版本头。

## 服务器和游戏

`config.yml` 控制进程行为。数据库用 `database.ssl-mode` 选择连接模式，默认 `disable`，`ssl-root-cert` 默认空，PostgreSQL 默认 schema 为 `public`，连接和读取超时默认分别为 20 秒和 30 秒。`bingo.execution-mode` 选择 `LOCAL` 或 `REMOTE`。更改连接前先核对[部署步骤](01-deployment-and-migration.md)。

[游戏目录](../02-games/01-games.md)第三列是 `GameTypeEnum.configurationName()` 的精确值。所有游戏分组都用这个 PascalCase 名称，保留 `TGTTOS` 和 `TNTRun` 等缩写。以激流勇进为例，配置用 `RiptideRush`，命令用 `riptide`，模板目录用 `riptiderush`。

| [games.yml](../../core/core-runtime/src/main/resources/games.yml) 中 `games.<PascalCase>` 的子项 | 修改依据 |
| --- | --- |
| `enabled` | 是否允许该游戏进入可用目录 |
| `formal-maps` | 正式赛地图注册名与顺序。默认空列表通常使用已登记地图，烫手鳕鱼需指定地图池 |
| `leaderboard-sync` | 各游戏的同步项目，连接和总开关仍在主配置 |
| `daily` | 日常开放、入场人数、队伍容量、倒计时与并发，须有日常适配器 |
| `rules` | 玩法参数和默认局长，例如 `games.ParkourTag.rules.max-chaser-times` |
| `scoring` | 分值和系数，赛事轮次倍率独立计算 |

`games.Bingo.rules` 选择卡池、难度、筛选、语言、投票和奇遇。`cards.selected` 取 `default` 时读取 `games/bingo/cards/default.yml`。名次与连线奖励归 `games.Bingo.scoring`。题库文件、区域登记和显示语言均由 Core 管理。

## 介绍、公告和侧栏

[rules.yml](../../core/core-runtime/src/main/resources/rules.yml) 用 `titles` 定义 `goal`、`play`、`score`、`tips` 四个标题。每个游戏的同名段落各写 1 至 4 行纯文本，单行最多 30 个码点。`announcement.introduction` 和 `announcement.points` 各至少包含一个 `<accent>`。`schedule.border` 自动包围公告与 `schedule.next-round-soon`。调整分值时同时复核[介绍文字和单行宽度](../04-development/06-game-integration.md#游戏介绍的统一格式)。

| `schedule` 下的时钟 | 默认游戏秒数 | 约束与触发点 |
| --- | ---: | --- |
| `opening-countdown-seconds` | 10 | 正整数。首轮和决赛开场播介绍，剩 5 秒播计分或决赛规则，短于 5 秒时一并播报 |
| `inter-round-countdown-seconds` | 5 | 正整数。后续轮播下轮提示并等待场地 |
| `arena-preparation-seconds` | 12 | 本地入场没有独立准备计时时，在最后 5 秒前为介绍预留时间。0 沿用玩法倒计时 |

正式投票开始时读取 `rules.yml` 的 `voting.duration-seconds` 和 `voting.blind-final-seconds`。投票时长至少 5 秒，默认 90 秒。封盘时长至少 0 秒，默认 15 秒，填 0 关闭封盘。缺失或不合法的值分别回退到默认值。封盘期间仍能改票，菜单和侧栏保留投票人数与个人选择，各游戏票数显示为问号。计时结束时确定结果，有效投票经过 50 刻揭晓，平票只在并列第一的游戏中抽选。

`boards.voting` 在投票及揭晓期间代替大厅与地图状态侧栏。游戏、地图编辑与日常大厅沿用原面板。`{vote.top-entries}` 独占一行，按 `boards.voting.entry` 展开至多四行。配置加载时按展开后的最大行数检查 15 行上限。已有 v2 文件缺少投票板时继承内置模板。

游戏模板与地图覆盖可选填 `spectator-lines`，未填写时沿用 `lines`。参赛者的 `{game.score-line}` 组合本局 `{score.personal}` 与 `{score.team}`，观众看到所选选手或队伍的得分。总览中的 `{spectator.leaders}` 最多显示三队。`{ranking}`、`{hoty.holders}` 与榜首列表分别独占一行，按剩余空间展开。远端 Bingo 使用本局清单冻结的两套模板。

[scoreboards.yml](../../core/core-runtime/src/main/resources/scoreboards.yml) 的 `boards` 选择模板，`settings` 控制刷新，`style`、`presentation` 和 `values` 管理公共样式与取值。默认侧栏只填原生 `{...}`，每板最多 15 行。游戏按 `boards.games.<PascalCase>.maps.<地图>` 覆盖。Core 的 `settings.papi-fallback` 默认开启，供自定义外部表达式使用。其他插件可继续查询 [PlaceholderAPI 扩展](../02-games/05-presentation.md#placeholderapi)。

## 消息、色板与游戏目录

[message.yml](../../core/core-runtime/src/main/resources/message.yml) 顶层固定 15 项，含版本元数据。先找使用场景，再定消息名。

| 顶层键 | 职责 |
| --- | --- |
| `dont-edit-this` | 结构版本 |
| `palette` | 九种语义颜色 |
| `brand` | 品牌组件 |
| `prefixes` | 各场景的完整前缀与间距 |
| `catalog` | 各游戏的展示资料 |
| `presentation` | 身份、聊天、时长、世界文字和材料布局 |
| `server` | 服务器、登录和通用通知 |
| `admin` | 管理命令、权限与反馈 |
| `event` | 赛事、投票与决赛 |
| `team` | 队伍和成员操作 |
| `daily` | 排队、小队和日常投票 |
| `spectator` | 观战和传送反馈 |
| `studio` | 工作室会话、模板、校验与逐游戏采点 |
| `games` | `common` 共享文案及各游戏局内提示 |
| `logs` | 运维诊断，按服务和游戏分组 |

`ThemePalette` 的正文、次要和辅助文字用 `<primary>`、`<muted>`、`<subtle>`，重点与强调用 `<highlight>`、`<accent>`，结果和提示用 `<success>`、`<info>`、`<danger>`、`<special>`。`palette` 和 `catalog.games.<PascalCase>.color` 使用带引号的 `"#RRGGBB"`，`brand` 显式定义渐变。世界文字背景使用带引号的 `"#AARRGGBB"` 或 `native`。MiniMessage 支持 `<bold>` 和 `<brand>`。`<prefix:cc>` 中的标识也可选 `admin`、`daily`、`team`、`spectator`、`event` 或 `studio`。资源与业务 Java 统一禁用传统颜色码。

消息和菜单按原模板单次展开 `%player%`、`%arg1%` 等参数。参数里的占位符保持原文，玩家输入按普通组件处理。禁止 MessageFormat 位置参数。语义键使用小写连字符，如 `studio.session.start-failure.unpublished`。任何层级不得以数字结尾，包括 `-1`、`-2`，不得用类名、方法名或调用次序代替含义。

`GameDisplayCatalog` 从 `catalog.games.<PascalCase>` 加载六项资料。中英文名须非空，材质必须是有效非空气物品，分类和简介支持受信任的主题标签。以下片段展示一项完整记录，运行文件可以仅覆盖一个字段。

```yaml
catalog:
  games:
    AceRace:
      name: "王牌竞速"
      english-name: "Ace Race"
      material: ELYTRA
      color: "<success>"
      category: "<subtle>竞速 • 个人赛</subtle>"
      summary: "<muted>驾驭鞘翅与三叉戟完成多圈障碍赛道</muted>"
```

## 菜单与覆盖

[gui.yml](../../core/core-runtime/src/main/resources/gui.yml) 从 `buttons.*` 复用物品。`use: daily-record` 引用 `buttons.daily-record`，局部值按字段覆盖，显式 `lore: []` 清空说明。槽位从 0 起，数组按渲染顺序写成紧凑形式。下例分别展示物品和布局节点的写法。

```yaml
items:
  map: {use: daily-record, lore: ["%records%"]}
layout:
  content: [0, 1, 2, 3, 4, 5, 6, 7, 8]
```

| 要改变的界面 | 共享模板 | 单项覆盖入口 |
| --- | --- | --- |
| 日常选择 | `daily-game-card` | `daily.menus.game-selection-screen.items.games.<PascalCase>` |
| 赛事投票 | `voting-game-card` | `voting.menus.ballot.items.games.<PascalCase>` |
| 统计与榜单 | `daily-record` | `buttons.daily-record.states.<PascalCase>` |

图标、名称和颜色默认来自展示目录。前两种卡片自动继承模板，可仅覆盖某个状态的标题或说明。普通按钮须引用已有模板。`map-editor.games.FourArena` 是共享编辑布局。工作室和观战菜单也复用游戏目录。修改后检查重载结果、分页、空态和点击目标，详见[菜单开发契约](../04-development/09-presentation-resources.md#声明式菜单)。

## 坐标、时限与资产

按下列顺序写 YAML 映射，列表和嵌套点位遵守相同规则。位置四舍五入到最多四位小数，角度最多两位，零不带负号。禁止字符串位置与 Bukkit 序列化标记。

```yaml
# 主配置
lobby:
  location: {world: world, x: 0.5, y: 80, z: 0.5, yaw: 0, pitch: 0}
# Bingo 区域
spawns:
  spectator: {world: bingo, x: 0, y: 128, z: 0, yaw: 90, pitch: 0}
# 本地模板中的位置与向量
spawn-points:
  - {x: 43.1234, y: 115, z: 186.5, yaw: -178.64, pitch: -2.25}
bounds:
  min: {x: 0, y: 64, z: 0}
  max: {x: 63, y: 128, z: 63}
```

只有大厅和 Bingo 区域位置在首位写 Bukkit 世界名。20 个本地游戏的模板、教学场地和材料清单省略世界名，运行时才绑定场地并平移一次。方块和向量只写三轴。`LobbyReturnLocations` 独立管理玩家 PDC 返回点。

地图可按需声明 `bounds`、`spawns`、`replication`，仅 TGTTOS 使用 `countdown-block-disappearance`。`timer` 省略时继承游戏规则，通常取 `default-timer`。霜冻纷争、合成盛宴、龙蛋狂欢、硫方足球分别取 `round-limit-seconds`、`default-service-seconds`、`default-round-timer`、`regulation-seconds`。在[地图参数覆盖](../02-games/03-map-editing.md#地图参数覆盖)用 Shift + 右键清除覆盖。蓝图源文件归 `games/buildmart/blueprints/`，编译缓存归 `state/cache/buildmart-blueprints/`，保留仅有二进制的蓝图。

## 配套插件

AuthBridge 与 AuthProxy 共用 `messages.unbound`、`messages.banned`、`messages.revoked`、`messages.maintenance`、`messages.unavailable`。Bridge 另有 `messages.uuid-mismatch` 和 `messages.username-updated`。封禁时间与缺省值由 `ban-presentation` 决定，后端转发拒绝使用 `forwarding-ticket.rejected-message`。按[认证部署](../01-getting-started/01-auth-deployment.md)分别配置读写凭据。Worker 只接收每局冻结的语言、任务、主题、控件与侧栏。

## 版本演进与原子写入

1. `PluginLayoutMigrator` 在服务装配前检查可写配置、语言、Bingo 区域、教学与草稿。地图由 `TemplateConfigNormalizer` 在内存规范化。配套插件各自执行 `migrateIfNeeded`，先核验版本再套用默认值。
2. `ConfigUpgrade` 固定基线 2。为每个文件依次追加 `v -> v+1` 步骤，最新版本等于基线加步骤数。拒绝缺失、非整数、低于基线或高于上限的版本。当前版无需重复升级。
3. 每步在内存中迁移明确的键并保留自定义值和凭据，成功才递增。全部完成后，`ConfigUpgrade.replace` 在目标同目录写临时文件并原子替换，失败清理临时文件。原子性以单个文件为单位。
4. 核对自定义值、菜单继承、介绍与侧栏，重复启动检查幂等性。版本错误时恢复匹配的配置，禁止手改版本跳过转换。发布版始终只读，结构变化通过草稿和新修订落盘。内容修订及世界格式按[部署指南](01-deployment-and-migration.md)另行验收。
