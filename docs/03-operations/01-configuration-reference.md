# 配置参考

修改配置前先按生效范围找文件：服务器连接和模式写在 `config.yml`，各游戏规则与计分写在 `config/games.yml`，场地坐标和结构随地图模板发布，远程世界局则沿用开局时冻结的展示快照。

## 配置文件归属

所有受管 YAML 文件开头固定为两行整数结构版本：

```yaml
dont-edit-this:
  version: 2
```

下表中 Core 文件路径均相对于 `plugins/ChampionshipsCore/`；`T` 表示本地模板目录 `templates/<game-slug>/<map>/`，`R` 表示其下的发布修订目录 `revisions/rev_<N>/`。配套插件配置位于各自服务器的 `plugins/` 下。

| 节点 | 插件 | 配置文件 | 管理内容 |
| --- | --- | --- | --- |
| `paper` | Core | `config.yml` | 运行模式、数据库、玩家身份、队伍、大厅、轮次权重、Redis、远端路由和世界策略 |
| `paper` | Core | `config/games.yml` | 23 项游戏的开关、正式地图池、榜单同步、日常游玩、玩法规则和计分 |
| `paper` | Core | `config/rules.yml` | 四节规则介绍、赛程与投票时长、规则公告和计分简报 |
| `paper` | Core | `config/scoreboards.yml` | 大厅、地图状态、地图编辑和 23 项游戏的侧栏模板 |
| `paper` | Core | `config/message.yml` | 语义色板、品牌、前缀、游戏展示目录、领域文案、展示样式和运维日志 |
| `paper` | Core | `config/gui.yml` | 共享按钮、菜单布局、物品模板、快捷栏和交互状态 |
| `paper` | Core | `config/message.yml`（`games.Bingo`） | Bingo 题面、胜利条件与投票文案 |
| `paper` | Core | `config/games.yml`（`games.Bingo.presets`） | 本地与远程共用的具名 Bingo 比赛预设 |
| `paper` | Core | `games/riptiderush/introduction.yml` | 激流勇进教学参数与局部点位 |
| `paper` | Core | `T/manifest.yml`、`R/revision.yml` | 当前/上一修订指针、世界格式指纹和消费模式 |
| `paper` | Core | `T/draft/map.yml`、`R/map.yml` | 可编辑草稿配置与只读发布配置 |
| `paper` | Core | `T/draft/draft-meta.yml` | 草稿基准修订号与保存时间 |
| `paper` | Core | `draft` 或 `R` 下的 `assets/material-manifest.yml` | BuildMart 资源大厅材料清单 |
| `paper` | AuthBridge | `ChampionshipsAuthBridge/config.yml` | 账号同步、后端准入、Bot 策略与代理转发票据验签 |
| `worker` | World Worker | `ChampionshipsWorldWorker/config.yml` | Worker 身份、Redis、回程服务名、双槽世界配置、种子筛选与票据验签 |
| `proxy` | AuthProxy | `ChampionshipsAuthProxy/config.yml` | 前端准入、离线缓存、动态后端解析与转发票据签发 |

插件内置的本地游戏模板 `<game_slug>/map.yml` 和 `riptiderush/introduction.yml` 同样受统一版本头管理；而插件描述文件、Bingo 题库/标签/难度表和 BuildMart 蓝图源文件各自独立，不加 `dont-edit-this` 版本头。

## 签名密钥

与 cc-web 联调时，AUTH、CORE、BOT 三个域各用一把独立的随机密钥（至少 32 个 UTF-8 字节）。每个组件只填自己所属域的密钥，客户端 ID 由代码固定补齐。真实密钥只保存在运行环境，不进仓库和日志：

| 域 | 组件 | 配置项或环境变量 | 固定客户端 ID |
| --- | --- | --- | --- |
| AUTH | AuthProxy | `api.hmac-secret` | `auth-proxy` |
| AUTH | AuthBridge | `api.hmac-secret` | `auth-bridge` |
| AUTH | World Worker | `forwarding-ticket.hmac-secret`（仅启用验票时） | 不发 HTTP 请求 |
| CORE | ChampionshipsCore | `leaderboard-sync.hmac-secret` | `cc-core` |
| BOT | 正式 Bot 守护进程与 cc-web 测试客户端 | 环境变量 `CC_BOT_HMAC_SECRET` | `cc-bot` |

补充说明：

- **代理转发票据**：默认关闭。AuthProxy 开启 `forwarding-ticket.enabled: true`、AuthBridge 设 `forwarding-ticket.mode` 为 `OPTIONAL` 或 `REQUIRED` 时，均自动复用各自的 `api.hmac-secret`；World Worker 从自己的 `forwarding-ticket.hmac-secret` 读取同一把 AUTH 密钥。
- **赛事、日常榜与测试租约**：三者共用 Core 的 `leaderboard-sync.base-url` 和 `leaderboard-sync.hmac-secret`（`leaderboard-sync.enabled` 仅控制日常榜定时推送）。开启 `test.enabled` 后，Core 以固定身份 `cc-core` 申请并校验租约。如果 `test.identity.base-url` 留空，则沿用榜单地址和内网 HTTP 策略；指定独立地址时改由 `test.identity.allow-insecure-private-http` 控制，超时设为 0 时继承榜单超时。
- **租约验签密钥派生**：由 CORE 密钥对 UTF-8 字符串 `cc-test-lease-v1` 做 HMAC-SHA256，取 64 位小写十六进制结果。离线隔离测试套件可注入 `CC_CORE_HMAC_SECRET` 派生同一把密钥，详见 [无人测试运行配置](../06-unattended-testing/01-game-test-research.md#运行模式与数据)。

## 服务器配置与游戏总表

`config.yml` 管理进程级设置。数据库连接支持 `database.ssl-mode`（默认 `disable`）、`ssl-root-cert`（默认空）、PostgreSQL `database.schema`（默认 `public`），连接和读取超时默认 20 秒和 30 秒。变更数据库连接后需要重启。

在 [games.yml](../../core/core-runtime/src/main/resources/games.yml) 和 [rules.yml](../../core/core-runtime/src/main/resources/rules.yml) 中，每个游戏的键名严格使用 `GameTypeEnum.configurationName()` 的 PascalCase 写法（保留 `TGTTOS`、`TNTRun` 等大写缩写），对应关系见 [游戏指南](../02-games/01-games.md) 第三列。例如激流勇进在配置里是 `RiptideRush`，命令里是 `riptide`，模板目录里是 `riptiderush`。

`games.<PascalCase>` 下常用子键：

| 子键 | 作用 |
| --- | --- |
| `enabled` | 是否允许该游戏进入可用目录 |
| `formal-maps` | 正式赛地图注册名顺序（空列表通常回退到已登记地图，烫手鳕鱼必须显式配置） |
| `leaderboard-sync` | 该游戏哪些指标参与网页日常榜同步（总开关和地址在 `config.yml`） |
| `daily` | 自由游玩开关、最小/最大人数、队容量、倒计时与并发副本数 |
| `rules` | 玩法参数和默认局时长，例如 `games.ParkourTag.rules.max-chaser-times` |
| `scoring` | 基础分值与系数（赛事轮次倍率单独计算） |

`games.Bingo.rules` 控制卡池（`cards.selected: default` 对应 `games/bingo/cards/default.yml`）、难度权重、过滤、日常投票和奇遇；`games.Bingo.scoring` 控制单格名次和连线奖励。

### 调整正式赛地图池

1. 编辑 `config/games.yml` 中 `games.<PascalCase>.formal-maps`，填入已发布地图的注册名（Bingo 填预设名），确保 `current-revision` 指向的发布版可读。
2. 常规正式地图的满编容量为 16 队 × 4 人（64 席），需分别核对队伍上限、单队人数上限和总席位；决赛按两队，速通猎人不进正式池。
3. 在空闲窗口运行 `/cc admin reload --confirm`，查看控制台 `FormalMapAudit` 输出。若当前已登记队伍，按实际名册诊断；空名册时自动按 16×4 模拟。出现缺失、未发布或容量不足告警时先修正地图，再做 [启动验证](../05-validation/01-game-start-validation.md)。

## 世界游戏执行与调参

| 配置项 | 位置与说明 |
| --- | --- |
| 执行位置 | `config.yml` 中的 `world-games.bingo.execution-mode` 和 `world-games.minehunt.execution-mode`，分别选 `LOCAL`（默认）或 `REMOTE` |
| 远端路由 | `REMOTE` 需要开启 Redis；`world-games.worker-id` 默认 `world-1`（须与 Worker 一致），`world-games.worker-server` 默认 `world`（填 BungeeCord 注册名），`world-games.proxy-channel` 默认 `BungeeCord` |
| 生效方式 | 切换执行模式前先排空两槽，再按 [三服滚动升级](01-deployment-and-migration.md#三服滚动升级) 重启 Core；详细示例见 [跨服配置](../01-getting-started/02-world-remote-architecture.md#配置示例) |

管理员可以通过以下命令在 Core 直接调整并保存 Bingo 或速通猎人的三维度边界直径和预生成半径（依次为主世界、下界、末地，单位均为格，省略尾部参数保持原值）：

```text
/cc admin world border minehunt 6000 2000 4000 384 192 0
/cc admin world border bingo 16000 16000 16000 384 192 0
```

参数约束：边界直径为正整数（最大 `59999968`，末地至少 `206` 以容纳落地平台）；预生成半径为非负整数且不能超过对应直径的一半（`0` 仍会预热中心区块）。调整后，新边界从下一场开局生效，新预生成半径从下一次新建世界代次生效，进行中的比赛和已排队的预热任务不受影响。

Core 的 `games.Bingo.world`、`games.MineHunt.world` 与 Worker 的 `slots.bingo.world`、`slots.minehunt.world` 使用相同的三维度结构（Worker 启动挂载时读本地值，开赛时以 Core 下发的清单为准）。以下是 `config/games.yml` 中 Bingo 的预设结构示例（多个预设共用一个 Bingo 槽）：

```yaml
games:
  Bingo:
    formal-maps: [bingo]
    world:
      overworld: {border: 16000, pregen-radius: 384}
      nether: {border: 16000, pregen-radius: 192}
      end: {border: 16000, pregen-radius: 0}
    presets:
      bingo:
        timer: 900
        scatter-radius: 6
        scatter-jitter: 0
        scatter-max-tries: 32
        permanent-effects: ["night_vision:1"]
```

## 速通猎人参数

速通猎人仅支持自由游玩，不进 Map Studio 也不参与正式赛。规则参数在 `config/games.yml` 的 `games.MineHunt.rules`，世界参数在同级的 `games.MineHunt.world`。

只改三维度边界或预生成半径时，可执行 `/cc admin reload minehunt` 单独重载这六项数值（不影响正在进行的比赛）；修改其他玩法参数在空闲时执行 `/cc admin reload --confirm`；切换 `LOCAL` / `REMOTE` 则重启 Core。

| 配置键 | 默认值 | 说明 |
| --- | --- | --- |
| `preference-seconds` | 15 | 日常排队倒计时结束后的阵营偏好选择时长（秒） |
| `world.{overworld,nether,end}.border` | 6000、2000、4000 | 三维度世界边界直径（以原点为中心） |
| `world.{overworld,nether,end}.pregen-radius` | 384、192、0 | 三维度预生成半径（上限为对应直径一半） |
| `hunters-per-runner` | 3 | 每名速通者对应的猎人数 |
| `hunter-freeze-seconds`、`disconnect-grace-seconds` | 30、60 | 开局猎人原地等待时长和断线重连宽限时长（秒） |
| `runner-ring-radius`、`runner-ring-jitter`、`hunter-center-scatter-radius` | 180、24、8 | 速通者出生环半径、抖动范围和猎人出生分散半径（优先选干燥陆地，连续 40 次找不到时允许在净空水面放一块石头落脚） |
| `compass-interval-ticks`、`vertical-threshold` | 20、12 | 猎人指南针刷新周期（tick）和高低差提示阈值（格） |
| `bed-explosion-multiplier`、`lava-damage-multiplier` | 0.3、0.7 | 床/重生锚爆炸伤害倍率与岩浆伤害倍率 |
| `piglin-pearl-chance` | 0.15 | 猪灵交易改为掉落 2 到 4 颗末影珍珠的概率 |

Worker 侧可执行 `/cc world reload` 校验并立即更新空闲槽位边界，预热半径在下一次建代时生效。

## 介绍、公告和侧栏

[rules.yml](../../core/core-runtime/src/main/resources/rules.yml) 的 `titles` 定义 `goal`、`play`、`score`、`tips` 四个固定标题，每个游戏在对应段落写 1 到 4 行纯文本（单行不超过 30 个 Unicode 码点）。`announcement.introduction` 和 `announcement.points` 各至少包含一个 `<accent>` 高亮标签，`schedule.border` 自动包在公告和 `schedule.next-round-soon` 上下。详见 [游戏介绍的统一格式](../04-development/06-game-integration.md#游戏介绍的统一格式)。

赛程和投票时钟配置：

| 配置键 | 默认秒数 | 规则与触发时机 |
| --- | ---: | --- |
| `schedule.opening-countdown-seconds` | 10 | 正整数；首轮和决赛开场播报介绍，剩余 5 秒播报计分或决赛规则（总长不足 5 秒时合并播报） |
| `schedule.inter-round-countdown-seconds` | 5 | 正整数；后续轮次播报下一轮提示并等待场地就绪 |
| `schedule.arena-preparation-seconds` | 12 | 本地入场没有独立准备计时时，在最后 5 秒倒计时前为规则介绍预留的时间（设为 0 沿用玩法默认倒计时） |
| `voting.duration-seconds` | 90 | 正式投票总时长（最少 5 秒，非法值回退默认） |
| `voting.blind-final-seconds` | 15 | 投票末段封盘时长（0 表示关闭封盘）；封盘期间仍可改票，各游戏票数显示为问号，截止后经 50 tick 揭晓，平票只在并列第一间抽选 |

[scoreboards.yml](../../core/core-runtime/src/main/resources/scoreboards.yml) 管理全部内置 FastBoard 侧栏，默认模板全部使用原生 `{...}` 占位符，单板上限 15 行（投票期间 `boards.voting` 替换大厅与地图状态侧栏，其中 `{vote.top-entries}` 独占一行最多展开 4 行）。游戏和地图覆盖支持可选的 `spectator-lines`（缺省沿用 `lines`），其中 `{ranking}`、`{hoty.holders}` 和 `{spectator.leaders}`（最多 3 队）各自独占一行按剩余空间展开。`settings.papi-fallback` 默认开启，供自定义模板继续引用外部 [PlaceholderAPI 变量](../02-games/05-presentation.md#placeholderapi)。

## 消息、色板与游戏目录

[message.yml](../../core/core-runtime/src/main/resources/message.yml) 顶层固定 15 个分区：

| 顶层键 | 职责 |
| --- | --- |
| `dont-edit-this` | 配置结构版本 |
| `palette`、`brand`、`prefixes` | 九种语义色、品牌渐变和各场景前缀 |
| `catalog` | 23 项游戏的展示资料（供菜单、投票、战绩、观战和工作室共用） |
| `presentation` | 身份、聊天、时长、世界文字和材料展示样式 |
| `server`、`admin` | 服务器通用通知与管理反馈 |
| `event`、`team`、`daily`、`spectator` | 赛事、队伍、自由游玩和观战文案 |
| `studio`、`games` | 地图工作室提示、共享玩法文案和逐游戏局内文案 |
| `logs` | 运维诊断日志模板 |

色板与安全插值规则：

- `ThemePalette` 提供 `<primary>`、`<muted>`、`<subtle>`、`<highlight>`、`<accent>`、`<success>`、`<info>`、`<danger>`、`<special>` 九种语义色，以及 `<brand>` 和 `<prefix:cc|admin|daily|team|spectator|event|studio>`。色板值写带引号的 `"#RRGGBB"`，世界文字背景写 `"#AARRGGBB"` 或 `native`。YAML 和 Java 代码均不使用传统颜色码。
- 所有 `%player%`、`%arg1%` 参数均按原模板单次替换，外部玩家输入作为纯文本组件插入，避免模板注入，也不要使用位置格式串。
- 消息键按业务语义使用小写连字符命名（如 `studio.session.start-failure.unpublished`），不要用数字尾缀或类名/方法名命名。

`GameDisplayCatalog` 从 `catalog.games.<PascalCase>` 读取六项基础资料（单字段覆盖时其余沿用内置默认）：

```yaml
catalog:
  games:
    AceRace:
      name: "王牌竞速"
      english-name: "Ace Race"
      material: ELYTRA
      color: "<success>"
      category: "<subtle>竞速 个人赛</subtle>"
      summary: "<muted>用鞘翅和三叉戟跑完多圈赛道</muted>"
```

## 菜单与覆盖

[gui.yml](../../core/core-runtime/src/main/resources/gui.yml) 通过 `use:` 复用 `buttons.*` 公共按钮，按字段覆盖差异，写 `lore: []` 可显式清空说明；槽位下标从 0 开始，使用紧凑数组写法：

```yaml
items:
  map: {use: daily-record, lore: ["%records%"]}
layout:
  content: [0, 1, 2, 3, 4, 5, 6, 7, 8]
```

常用共享模板与逐游戏覆盖入口：

| 界面 | 共享模板 | 逐游戏覆盖路径 |
| --- | --- | --- |
| 自由游玩游戏选择 | `daily-game-card` | `daily.menus.game-selection-screen.items.games.<PascalCase>` |
| 正式赛投票菜单 | `voting-game-card` | `voting.menus.ballot.items.games.<PascalCase>` |
| 日常战绩与榜单 | `daily-record` | `buttons.daily-record.states.<PascalCase>` |

图标、显示名和颜色默认取自 `catalog.games.<PascalCase>`。`map-editor.games.FourArena` 是四分区类地图共用的编辑布局。更多菜单开发规则见 [声明式菜单](../04-development/09-presentation-resources.md#声明式菜单)。

## 坐标、时限与资产

所有坐标均写为有序 YAML 映射，位置最多保留 4 位小数，角度最多保留 2 位，不带负零，不使用字符串拼接或 Bukkit 序列化类型标签：

```yaml
# config.yml 中的大厅位置（唯一包含 world 字段的配置位置）
lobby:
  location: {world: world, x: 0.5, y: 80, z: 0.5, yaw: 0, pitch: 0}

# 本地地图模板中的局部位置与方块向量
spawn-points:
  - {x: 43.1234, y: 115, z: 186.5, yaw: -178.64, pitch: -2.25}
bounds:
  min: {x: 0, y: 64, z: 0}
  max: {x: 63, y: 128, z: 63}
```

- 21 个本地游戏的模板、教学点和 BuildMart 材料清单均省略世界名，运行时由 Core 绑定目标世界并平移一次 X/Z；玩家返厅返回点由 `LobbyReturnLocations` 保存在 PDC 中。
- 地图按需声明 `bounds`、`spawns`、`replication`（只有 TGTTOS 使用 `countdown-block-disappearance`）。地图里省略 `timer` 时继承 `config/games.yml` 中的规则默认值（常见为 `default-timer`，霜冻纷争、合成盛宴、龙蛋狂欢和硫方足球分别对应 `round-limit-seconds`、`default-service-seconds`、`default-round-timer` 和 `regulation-seconds`），在工作室用 Shift + 右键即可清除地图覆盖恢复继承。
- BuildMart 蓝图源文件位于 `games/buildmart/blueprints/`，编译缓存位于 `state/cache/buildmart-blueprints/`。

## 配套插件

AuthBridge 和 AuthProxy 共用 `messages.unbound`、`messages.banned`、`messages.revoked`、`messages.maintenance` 和 `messages.unavailable`（Bridge 另含 `messages.uuid-mismatch` 和 `messages.username-updated`），封禁文案由 `ban-presentation` 控制，转发票据拒签提示归 `forwarding-ticket.rejected-message`。具体参数见 [可选认证组件部署](../01-getting-started/01-auth-deployment.md)。World Worker 只消费 Core 每局冻结的展示与任务资源。

## 配置升级与原子落盘

1. `PluginLayoutMigrator` 在插件装配前预检可写目录与配置，模板配置在内存中由 `TemplateConfigNormalizer` 规范化。
2. `ConfigUpgrade` 以版本 2 为基线，按 `v -> v+1` 顺序在内存中执行迁移步骤，保留管理员自定义值和密钥；缺失版本头、非整数或越界版本会直接拒绝加载。
3. 整份文件全部步骤完成后，`ConfigUpgrade.replace` 在同目录写临时文件再原子替换原文件，失败时清理临时文件并保持原件不动。不要手动篡改 `dont-edit-this.version` 来跳过迁移。
4. 地图内容修订与世界格式升级由独立机制管理，详见 [部署、世界升级与回滚](01-deployment-and-migration.md)。
