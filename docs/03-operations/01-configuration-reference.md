# 配置参考

修改配置前，先按生效范围找对文件可以省去很多排查成本：数据库连接、运行模式和跨服路由影响整个进程，写在 `config.yml`；单个游戏的开关、正式地图池、玩法规则和分值写在 `config/games.yml`；场地坐标、边界和结构随地图模板发布；远程世界对局则沿用开局时冻结的展示与规则快照。例如只想换一个游戏的图标，改 `config/message.yml` 的展示目录即可；如果要调倒计时，则要先分清它是赛程公共倒计时还是某张地图的局内时限。

## 配置文件归属

所有受管 YAML 配置文件都在文件开头固定使用两行整数结构版本头：

```yaml
dont-edit-this:
  version: 2
```

下表中 Core 的文件路径均相对于 `paper` 上的 `plugins/ChampionshipsCore/`；`T` 代表本地模板根目录 `templates/<game-slug>/<map>/`，`R` 代表其下的只读发布修订目录 `revisions/rev_<N>/`。AuthBridge、World Worker 和 AuthProxy 的配置文件位于各自服务端的 `plugins/` 下：

| 节点 | 插件 | 配置文件 | 管理内容 |
| --- | --- | --- | --- |
| `paper` | Core | `config.yml` | 运行模式、数据库、玩家身份、队伍容量、大厅位置、轮次权重、Redis、远端路由和世界策略 |
| `paper` | Core | `config/games.yml` | 23 项游戏的开关、正式地图池、日常榜同步、自由游玩参数、玩法规则和分值 |
| `paper` | Core | `config/rules.yml` | 四节规则介绍、开场与轮间倒计时、正式投票时长、规则公告和计分简报 |
| `paper` | Core | `config/scoreboards.yml` | 大厅、地图状态、地图工作室和 23 项游戏的内置侧栏模板 |
| `paper` | Core | `config/message.yml` | 九种语义色板、品牌渐变、场景前缀、游戏展示目录、领域文案、展示样式和运维日志 |
| `paper` | Core | `config/gui.yml` | 共享按钮模板、声明式菜单布局、物品配置、快捷栏和交互状态 |
| `paper` | Core | `config/message.yml`（`games.Bingo`） | Bingo 题面、胜利条件与日常投票文案 |
| `paper` | Core | `config/games.yml`（`games.Bingo.presets`） | 本地与远程共用的具名 Bingo 比赛预设 |
| `paper` | Core | `games/riptiderush/introduction.yml` | 激流勇进教学航线参数与局部点位 |
| `paper` | Core | `T/manifest.yml`、`R/revision.yml` | 当前与上一修订指针、世界格式指纹和消费模式 |
| `paper` | Core | `T/draft/map.yml`、`R/map.yml` | 可编辑地图草稿配置与只读发布配置 |
| `paper` | Core | `T/draft/draft-meta.yml` | 草稿基于的修订号和最近保存时间 |
| `paper` | Core | `draft` 或 `R` 下的 `assets/material-manifest.yml` | BuildMart 资源大厅材料清单与审查结果 |
| `paper` | AuthBridge | `ChampionshipsAuthBridge/config.yml` | 账号同步、后端准入模式、Bot 网段策略和代理转发票据验签 |
| `worker` | World Worker | `ChampionshipsWorldWorker/config.yml` | Worker 身份、Redis 连接、回程服务名、双槽世界参数、种子筛选和票据验签 |
| `proxy` | AuthProxy | `ChampionshipsAuthProxy/config.yml` | 前端准入控制、离线缓存、容器动态后端解析和转发票据签发 |

插件 JAR 内置的 21 份本地模板 `<game_slug>/map.yml` 和 `riptiderush/introduction.yml` 同样采用这套结构版本头。至于插件描述文件、测试场景文件、Bingo 题库、标签、难度表以及 BuildMart 蓝图源文件，它们按各自专用格式读取，不要给它们批量添加 `dont-edit-this` 版本头。

## 签名密钥

与 cc-web 联调时，系统划分了 AUTH、CORE、BOT 三个彼此隔离的安全域，每个域各使用一把独立的随机密钥（去掉首尾空白后至少 32 个 UTF-8 字节）。部署时只给每个组件填写它所属域的那一把密钥，对应的客户端 ID 由程序固定补齐。真实密钥只保存在部署环境配置或环境变量里，绝不写进仓库、日志或工单：

| 安全域 | 使用组件 | 密钥配置项或环境变量 | 固定客户端 ID |
| --- | --- | --- | --- |
| AUTH | AuthProxy | `api.hmac-secret` | `auth-proxy` |
| AUTH | AuthBridge | `api.hmac-secret` | `auth-bridge` |
| AUTH | World Worker | `forwarding-ticket.hmac-secret`（仅启用验票时填写） | 不发起 HTTP 请求 |
| CORE | ChampionshipsCore | `leaderboard-sync.hmac-secret` | `cc-core` |
| BOT | 正式 Bot 守护进程与 cc-web 测试客户端 | 环境变量 `CC_BOT_HMAC_SECRET` | `cc-bot` |

几条需要留意的跨组件密钥约定：

- **代理转发票据**：默认关闭。AuthProxy 打开 `forwarding-ticket.enabled: true` 时直接复用自身的 `api.hmac-secret` 签发票据；AuthBridge 将 `forwarding-ticket.mode` 设为 `OPTIONAL` 或 `REQUIRED` 时同样复用自身的 `api.hmac-secret` 验票；World Worker 因为不直接请求身份平台 HTTP 接口，所以在自己的 `forwarding-ticket.hmac-secret` 中单独填入同一把 AUTH 密钥。
- **赛事同步、日常榜与测试租约**：这三项功能共用 Core 的 `leaderboard-sync.base-url` 和 `leaderboard-sync.hmac-secret`，其中 `leaderboard-sync.enabled` 开关只控制日常榜的定时上报，不影响手动同步赛事阵容或上报冠军。开启 `test.enabled` 后，Core 以固定身份 `cc-core` 申请并校验测试租约。如果 `test.identity.base-url` 留空，则直接继承榜单同步的地址和内网 HTTP 策略；指定了独立地址后，改由 `test.identity.allow-insecure-private-http` 控制，连接与请求超时设为 0 时各自继承榜单同步的超时值。
- **租约验签密钥派生**：Core 使用 CORE 密钥对 UTF-8 字符串 `cc-test-lease-v1` 计算 HMAC-SHA256，取 64 位小写十六进制结果作为测试租约的验签密钥。离线隔离沙箱测试套件只需向协调进程注入隔离环境的 `CC_CORE_HMAC_SECRET` 即可派生出同一把密钥，详见 [无人测试运行配置](../06-unattended-testing/01-game-test-research.md#运行模式与数据)。
- **Web 端环境变量对照**：cc-web 侧对应的环境变量分别为 `AUTH_HMAC_SECRET`、`CORE_HMAC_SECRET` 和 `BOT_HMAC_SECRET`。Bot 运行端的密钥必须与 Web 的 `BOT_HMAC_SECRET` 保持一致，Bot 独立主机部署见 [协议客户端主机部署](../../harness/protocol-client/README.md#主机部署)。

## 服务器配置与游戏总表

`config.yml` 控制整个 Core 进程的运行行为。数据库连接支持通过 `database.ssl-mode` 指定 TLS 策略（默认 `disable`），必要时通过 `ssl-root-cert` 指定证书或信任库，PostgreSQL 支持 `database.schema`（默认 `public`），连接和读取超时默认分别为 20 秒和 30 秒。任何数据库连接参数变更都需要重启 Core 生效，操作前建议对照 [部署、世界升级与回滚](01-deployment-and-migration.md)。

在 [games.yml](../../core/core-runtime/src/main/resources/games.yml) 和 [rules.yml](../../core/core-runtime/src/main/resources/rules.yml) 中，所有按游戏分组的配置键都严格使用 `GameTypeEnum.configurationName()` 的 PascalCase 写法（保留 `TGTTOS`、`TNTRun` 等大写缩写），完整对照表见 [游戏指南](../02-games/01-games.md) 第三列。以激流勇进为例，配置文件里写 `RiptideRush`，聊天命令里写 `riptide`，模板目录名则是 `riptiderush`。

`games.<PascalCase>` 下的主要子键含义如下：

| 子键 | 作用说明 |
| --- | --- |
| `enabled` | 是否允许该游戏进入可用游戏目录 |
| `formal-maps` | 正式赛地图注册名列表与候选顺序。默认空列表通常回退到全部已登记地图，但烫手鳕鱼必须显式指定地图池 |
| `leaderboard-sync` | 该游戏哪些战绩指标参与网页日常榜同步（连接地址、密钥和总开关仍在 `config.yml` 中配置） |
| `daily` | 自由游玩开关、最小和最大开赛人数、单队人数、排队倒计时与并发副本数（需要该游戏支持日常适配器） |
| `rules` | 玩法规则参数和默认局时长，例如 `games.ParkourTag.rules.max-chaser-times` |
| `scoring` | 基础分值与系数（正式赛的轮次权重倍率在 `config.yml` 中单独配置和计算） |

其中 `games.Bingo.rules` 控制卡池选择（例如 `cards.selected: default` 对应读取 `games/bingo/cards/default.yml`）、难度权重、过滤条件、日常投票和奇遇设置；`games.Bingo.scoring` 控制单格名次分和连线奖励。题库文件、具名预设和题面文案均由 Core 统一管理。

### 调整正式赛地图池

变更正式赛候选地图池时，按下面三步操作可以提前发现容量不足或未发布的问题：

1. 在 `config/games.yml` 的 `games.<PascalCase>.formal-maps` 中填入已发布地图的注册名（Bingo 填写 `presets` 中的具名预设）。本地模板要先确认 `current-revision` 指向的发布目录完整可读；严禁通过手工修改已发布目录来硬凑容量。
2. 常规正式赛地图的满编验收标准是 16 队 × 4 人（共 64 席），需分别核对可容纳队数（按副本数、独占赛道数或启用分区的安全点计算）、单队人数上限和总席位。决赛项目按 2 队核对，速通猎人不进入正式地图池。
3. 在空闲窗口执行 `/cc admin reload --confirm`，观察控制台 `FormalMapAudit` 输出的诊断结果。如果服务器里已经登记了正式名册，诊断会按实际名册规模核查；如果名册为空，系统会自动按 16×4 模拟校验。逐项处理缺失、未发布或容量不足的告警；当前名册较小时，上线前还应另做一次 [满编启动验证](../05-validation/01-game-start-validation.md)。自动选图绝不会选用容量不足的地图，管理员显式点名地图的覆盖例外见 [比赛启动指南](../02-games/02-game-start.md)。

## 世界游戏执行与调参

宾果飞速和速通猎人两款动态世界游戏可以独立决定在本地还是在远端 Folia 节点运行：

| 配置项 | 位置与生效说明 |
| --- | --- |
| 执行模式 | 在 `config.yml` 中分别设置 `world-games.bingo.execution-mode` 和 `world-games.minehunt.execution-mode`，可选 `LOCAL`（默认）或 `REMOTE` |
| 远端路由 | 任一项设为 `REMOTE` 都必须开启 Redis。`world-games.worker-id` 默认 `world-1`（必须与 Worker 一致），`world-games.worker-server` 默认 `world`（按 BungeeCord 实际注册名填写），`world-games.proxy-channel` 默认 `BungeeCord` |
| 变更与重启 | 切换执行模式前先排空两个槽位，再按 [三服滚动升级](01-deployment-and-migration.md#三服滚动升级) 重启 Core。服务器目录名、control panel 昵称和代理后端名彼此独立，修改时不要误改现有代理路由名；完整跨服样例见 [配置示例](../01-getting-started/02-world-remote-architecture.md#配置示例) |

管理员可以直接在 Core 控制台或游戏内通过命令调整并持久化两款世界游戏的三维度世界边界直径和预生成半径。六个数字依次对应主世界、下界、末地的边界直径，以及主世界、下界、末地的预生成半径，单位均为格；省略尾部参数则保留原有配置：

```text
/cc admin world border minehunt 6000 2000 4000 384 192 0
/cc admin world border bingo 16000 16000 16000 384 192 0
```

参数校验规则如下：边界直径必须是正整数，上限为 `59999968`，末地直径至少为 `206` 以容纳末地落地平台；预生成半径必须是非负整数且不能超过对应维度边界直径的一半（设为 `0` 仍会预热中心区块）。调小边界前请一并检查出生散布范围、要塞可达性和磁盘空间，如果缩小边界导致旧预生成半径超限，必须同时传入新的预生成半径。保存后，新边界从下一场开局生效，新预生成半径从下一次新建世界代次生效，正在进行的比赛和已经排队的预热任务保持原参数不变。

Core 中的 `games.Bingo.world`、`games.MineHunt.world` 与 Worker 中的 `slots.bingo.world`、`slots.minehunt.world` 采用完全相同的三维度结构。Worker 启动预热默认世界时读取自己的本地配置，接到新对局后则以 Core 清单下发的参数为准。下面是 `config/games.yml` 中 Bingo 预设与世界参数的配置示例（正式赛 `formal-maps` 填写预设名，可以在 `presets` 下增加多个具名预设，它们共用同一个 Bingo 槽位）：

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

速通猎人仅在自由游玩模式（DAILY）开放，不进入正式赛程与决赛，也不使用 `/cc map` 创建或发布本地模板。玩法规则写在 `config/games.yml` 的 `games.MineHunt.rules`，三维度世界参数写在同级的 `games.MineHunt.world`。

重载时可以按改动范围选择不同的命令：如果只修改了三维度边界或预生成半径，执行 `/cc admin reload minehunt` 即可只校验并重载这六项数值，不会打断正在进行的比赛（新边界下局生效，新预热半径下次建代生效）；如果修改了其他玩法参数，在空闲窗口执行完整重载 `/cc admin reload --confirm`（注意完整重载会重置活动比赛）；如果切换 `LOCAL` 和 `REMOTE`，则需要重启 Core。

| 配置键 | 默认值 | 说明 |
| --- | --- | --- |
| `preference-seconds` | 15 | 日常排队倒计时结束之后、正式分组之前留给玩家的阵营偏好选择时长（秒） |
| `world.{overworld,nether,end}.border` | 6000、2000、4000 | 主世界、下界和末地以原点为中心的世界边界直径（格） |
| `world.{overworld,nether,end}.pregen-radius` | 384、192、0 | 三维度预生成半径（格），上限为对应边界直径的一半，`0` 仍会预热中心区块 |
| `hunters-per-runner` | 3 | 每名速通者对应的猎人数量 |
| `hunter-freeze-seconds`、`disconnect-grace-seconds` | 30、60 | 开局猎人原地等待时长和赛中断线重连宽限时长（秒） |
| `runner-ring-radius`、`runner-ring-jitter`、`hunter-center-scatter-radius` | 180、24、8 | 速通者出生环半径、抖动范围以及猎人中心集结散布半径。选点优先干燥陆地，连续 40 次找不到合适陆地时允许在上方净空的水面放置单块石头作为落脚点 |
| `compass-interval-ticks`、`vertical-threshold` | 20、12 | 猎人指南针的刷新周期（tick）和垂直高低差提示阈值（格） |
| `bed-explosion-multiplier`、`lava-damage-multiplier` | 0.3、0.7 | 床与重生锚爆炸伤害倍率以及岩浆接触伤害倍率 |
| `piglin-pearl-chance` | 0.15 | 猪灵以物易物改为掉落 2 至 4 颗末影珍珠的概率 |

远端运行状态下，对局参数由 Core 在开局清单中冻结。在 Worker 侧执行 `/cc world reload` 会校验配置并立即更新空闲槽位的世界边界，预热半径从下一次新建世界代次生效，开赛时仍以 Core 清单为准（详见 [Worker 配置说明](../../world/world-worker/README.md#配置)）。

## 介绍、公告和侧栏

[rules.yml](../../core/core-runtime/src/main/resources/rules.yml) 的 `titles` 定义了 `goal`、`play`、`score`、`tips` 四个固定小节标题，每项游戏在各自条目下为这四个小节各写 1 至 4 行纯文本，单行不超过 30 个 Unicode 码点。`announcement.introduction` 和 `announcement.points` 各至少要包含一个 `<accent>` 高亮标签，`schedule.border` 会自动包裹在公告和 `schedule.next-round-soon` 的上下两端。如果调整了游戏分值，记得同步核对规则介绍里的数值和行宽，详见 [游戏介绍的统一格式](../04-development/06-game-integration.md#游戏介绍的统一格式)。

赛程与投票时钟参数如下：

| 配置键 | 默认秒数 | 规则与触发时机 |
| --- | ---: | --- |
| `schedule.opening-countdown-seconds` | 10 | 正整数。首轮和决赛开场时播报游戏介绍，倒计时剩余 5 秒时播报计分或决赛规则；如果总时长短于 5 秒则合并播报 |
| `schedule.inter-round-countdown-seconds` | 5 | 正整数。后续轮次播报下一轮提示并等待目标场地准备就绪 |
| `schedule.arena-preparation-seconds` | 12 | 本地游戏入场没有独立准备计时阶段时，在最后 5 秒倒计时前为规则介绍预留的时间；设为 `0` 表示沿用玩法默认倒计时 |
| `voting.duration-seconds` | 90 | 正式赛投票总时长，至少 5 秒，缺失或非法值自动回退到默认值 |
| `voting.blind-final-seconds` | 15 | 投票末段封盘时长，至少 0 秒（`0` 表示关闭封盘），非法值回退默认值。封盘期间玩家仍可改票，菜单和侧栏保留已投票人数与本人选择，各游戏得票数显示为问号；截止后经过 50 tick 揭晓结果，出现平票只在并列第一的游戏间抽选 |

[scoreboards.yml](../../core/core-runtime/src/main/resources/scoreboards.yml) 负责管理全部内置 FastBoard 侧栏：`boards` 选择对应场景模板，`settings` 控制刷新策略，`style`、`presentation` 和 `values` 管理公共样式与格式化取值。默认模板全部采用原生 `{...}` 占位符，每个面板上限为 15 行，支持通过 `boards.games.<PascalCase>.maps.<地图>` 为单张地图覆盖侧栏。

- **投票期间侧栏**：正式投票与揭晓期间，`boards.voting` 会临时替换大厅和地图状态侧栏（进行中的游戏、地图工作室和日常大厅保持原侧栏）。模板里的 `{vote.top-entries}` 独占一行，按 `boards.voting.entry` 最多展开 4 行；配置加载时会按展开后的最大行数检验是否超出 15 行上限。
- **选手与观战双视图**：游戏模板和地图覆盖都可以选填 `spectator-lines`，未填写时默认沿用 `lines`。选手视图里的 `{game.score-line}` 组合展示本局 `{score.personal}` 和 `{score.team}`，观战视图则展示所选选手或队伍的得分。总览中的 `{spectator.leaders}` 最多显示前三名队伍；`{ranking}`、`{hoty.holders}` 和榜首列表各自独占一行，按剩余行数动态展开。远端 Bingo 会在开局清单里一并冻结这两套模板。
- **PAPI 回退**：Core 的 `settings.papi-fallback` 默认开启，方便运营方在自定义侧栏模板里继续引用外部表达式；其他插件也可以照常查询 Core 暴露的 [PlaceholderAPI 扩展](../02-games/05-presentation.md#placeholderapi)。

## 消息、色板与游戏目录

[message.yml](../../core/core-runtime/src/main/resources/message.yml) 的顶层固定包含 15 个分区。调整文案时先按使用场景确定顶层分区，再找具体消息键：

| 顶层键 | 职责范围 |
| --- | --- |
| `dont-edit-this` | 配置文件结构版本头 |
| `palette` | 九种语义主题色定义 |
| `brand` | 站点或赛事品牌渐变组件 |
| `prefixes` | 各场景的完整聊天前缀与间距 |
| `catalog` | 23 项游戏的统一展示资料 |
| `presentation` | 身份标签、聊天格式、时长、世界悬浮文字和材料展示样式 |
| `server` | 服务器通用提示、登录和全局通知 |
| `admin` | 管理命令执行结果、权限拦截和审计反馈 |
| `event` | 正式赛程、投票、轮次结算和决赛通知 |
| `team` | 队伍创建、成员变动和队内聊天文案 |
| `daily` | 自由游玩队列、同行小队和日常投票提示 |
| `spectator` | 观战切换、焦点跟随和传送反馈 |
| `studio` | Map Studio 会话、模板管理、校验与逐游戏采点提示 |
| `games` | `common` 共享玩法文案以及 23 项游戏各自的局内提示 |
| `logs` | 按服务和游戏分组的运维诊断日志模板 |

样式与文案编写需要遵守三条约定：

- **语义色板与 MiniMessage**：`ThemePalette` 提供九种语义标签——正文、次要和辅助文字使用 `<primary>`、`<muted>`、`<subtle>`，重点和强调使用 `<highlight>`、`<accent>`，状态与提示使用 `<success>`、`<info>`、`<danger>`、`<special>`。`palette` 和 `catalog.games.<PascalCase>.color` 中的自定义颜色写带引号的 `"#RRGGBB"`，`brand` 显式定义渐变，世界文字背景写带引号的 `"#AARRGGBB"` 或 `native`。同时支持 `<bold>`、`<brand>` 以及 `<prefix:cc|admin|daily|team|spectator|event|studio>`。配置文件和生产 Java 代码一律禁用传统颜色码。
- **单次安全插值**：所有消息和菜单模板中的 `%player%`、`%arg1%` 参数都按原始模板执行单次替换，参数内容本身不会再被二次解析，外部玩家输入一律作为普通文本组件插入，杜绝模板注入，也不要使用位置格式串。
- **语义化消息键**：消息键统一使用小写连字符表达业务含义（例如 `studio.session.start-failure.unpublished`），任何层级都不要以数字结尾（例如 `-1`、`-2`），也不要用类名、方法名或调用顺序来命名。

`GameDisplayCatalog` 从 `catalog.games.<PascalCase>` 读取每项游戏的六项基础展示资料，供投票、自由游玩选择、日常战绩、观战菜单和 Map Studio 共同引用。中英文名必须非空，材质必须是有效的非空气物品，分类和简介支持受信任的主题标签。运行配置中可以只覆盖想改的单个字段，其余字段自动继承内置默认值：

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

[gui.yml](../../core/core-runtime/src/main/resources/gui.yml) 采用声明式菜单配置，通过 `use:` 复用 `buttons.*` 中的公共按钮模板。引用后只需覆写差异字段，如果需要彻底隐藏某个按钮的说明行，显式写 `lore: []` 即可。槽位编号从 0 开始，按渲染顺序写成紧凑数组：

```yaml
items:
  map: {use: daily-record, lore: ["%records%"]}
layout:
  content: [0, 1, 2, 3, 4, 5, 6, 7, 8]
```

三类高频定制界面的共享模板与逐游戏覆盖路径如下：

| 界面场景 | 共享按钮模板 | 逐游戏覆盖路径 |
| --- | --- | --- |
| 自由游玩游戏选择 | `daily-game-card` | `daily.menus.game-selection-screen.items.games.<PascalCase>` |
| 正式赛投票选图 | `voting-game-card` | `voting.menus.ballot.items.games.<PascalCase>` |
| 日常战绩与榜单 | `daily-record` | `buttons.daily-record.states.<PascalCase>` |

游戏卡片的图标、名称和颜色默认继承自 `catalog.games.<PascalCase>`。前两种卡片会自动继承对应模板，可以只覆盖某个状态下的标题或说明；普通按钮则必须引用已经存在的模板。`map-editor.games.FourArena` 是四分区类地图共用的编辑界面布局，工作室和观战菜单同样复用游戏目录。修改完菜单配置后，建议实际检查热重载日志、分页切换、空列表状态和按钮点击目标是否准确，详见 [声明式菜单](../04-development/09-presentation-resources.md#声明式菜单)。

## 坐标、时限与资产

所有坐标和向量都必须写成有序的 YAML 映射，列表和嵌套点位遵守同样格式。坐标数值最多保留 4 位小数，朝向角度（`yaw`、`pitch`）最多保留 2 位小数，不出现 `-0`，严禁使用冒号拼接的字符串坐标或 Bukkit 自动序列化类型标签：

```yaml
# config.yml 中的大厅位置（唯一包含 world 字段的配置位置）
lobby:
  location: {world: world, x: 0.5, y: 80, z: 0.5, yaw: 0, pitch: 0}

# 本地地图模板中的局部点位与方块向量
spawn-points:
  - {x: 43.1234, y: 115, z: 186.5, yaw: -178.64, pitch: -2.25}
bounds:
  min: {x: 0, y: 64, z: 0}
  max: {x: 63, y: 128, z: 63}
```

- **世界名省略规则**：只有主配置 `config.yml` 中的 `lobby.location` 在首位保存 Bukkit 世界名。21 个本地模板游戏的地图配置、激流教学场地和 BuildMart 材料清单均不写世界名，由 Core 在运行时绑定实际场地世界并一次性平移 X/Z 网格偏移；方块边界和向量只写三轴坐标。玩家返厅返回点由 `LobbyReturnLocations` 独立保存在玩家 PDC 中。
- **按需声明与时限继承**：本地地图可以按需声明 `bounds`、`spawns` 和 `replication`（其中只有 TGTTOS 使用 `countdown-block-disappearance`）。地图里省略 `timer` 时会自动继承 `config/games.yml` 中的游戏默认时长——大多数游戏取 `default-timer`，霜冻纷争、合成盛宴、龙蛋狂欢和硫方足球分别对应 `round-limit-seconds`、`default-service-seconds`、`default-round-timer` 和 `regulation-seconds`。在 Map Studio 的 [地图参数覆盖](../02-games/03-map-editing.md#地图参数覆盖) 中用 Shift + 右键即可清除地图自定义覆盖，恢复继承游戏规则默认值。
- **BuildMart 蓝图资产**：蓝图源文件存放在 `games/buildmart/blueprints/`，编译后的缓存存放在 `state/cache/buildmart-blueprints/`，保留仅含二进制格式的蓝图资产。

## 配套插件

AuthBridge 和 AuthProxy 共用 `messages.unbound`、`messages.banned`、`messages.revoked`、`messages.maintenance` 和 `messages.unavailable` 五条基础提示文案，AuthBridge 另外提供 `messages.uuid-mismatch` 和 `messages.username-updated`。封禁默认原因、到期时间格式与时区由 `ban-presentation` 控制，代理转发票据验签失败的提示文案位于 `forwarding-ticket.rejected-message`。AUTH 密钥与转发模式的分步启用方式见 [可选认证组件部署](../01-getting-started/01-auth-deployment.md)。World Worker 不维护独立的游戏文案库，每局直接消费 Core 随清单冻结下发的主题、题面、控件和侧栏快照。

## 配置升级与原子落盘

Core 和配套插件通过统一机制保证配置结构平顺演进，避免出现半截写入或静默覆盖管理员自定义项的情况：

1. **启动预检与目录规整**：`PluginLayoutMigrator` 在服务装配前预检可写目录与关键文件，本地模板配置由 `TemplateConfigNormalizer` 在内存中完成规范化。
2. **按版本步进转换**：`ConfigUpgrade` 以整数版本 2 为基线，通过 `dont-edit-this.version` 识别当前文件结构，在内存中按 `v -> v+1` 依次执行每一步迁移，完整保留管理员自定义的业务数值、文案和密钥。如果文件缺少版本头、版本号不是整数，或者低于基线、高于程序支持的上限，插件会直接拒绝加载并报错。
3. **单文件原子替换**：整份文件的全部迁移步骤在内存中都成功后，`ConfigUpgrade.replace` 才会在目标文件同目录下先写临时文件，再执行原子重命名替换原文件；如果落盘过程中发生错误，会清理临时文件并保持原配置完好无损。原子性以单个文件为单位。
4. **验证与边界**：升级完成后建议核对自定义参数、菜单继承、规则介绍和侧栏显示，并再重启一次确认重复启动幂等且不会产生多余改写。遇到版本报错时应恢复匹配版本的配置，严禁手工篡改 `dont-edit-this.version` 来绕过转换。已发布的地图修订始终只读，结构或内容变更都通过草稿和新修订落盘，具体见 [部署、世界升级与回滚](01-deployment-and-migration.md)。
