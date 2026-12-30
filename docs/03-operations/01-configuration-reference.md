# 配置参考

本页说明每个配置文件管什么、常用字段怎么填，以及修改后什么时候生效。完整的字段和默认值以首次启动生成的文件为准，文件里也带有注释。

## 先找到要改的文件

Core 的配置都在 `plugins/ChampionshipsCore/` 下：

| 想改的内容 | 文件 |
| --- | --- |
| 数据库、身份模式、大厅、队伍人数、轮次权重、Redis 和跨服连接 | `config.yml` |
| 某个游戏的开关、地图池、自由游玩人数、玩法参数和分值 | `config/games.yml` |
| 规则介绍、赛程公告、倒计时和投票时长 | `config/rules.yml` |
| 游戏名称、图标、颜色、提示文字和日志文字 | `config/message.yml` |
| 菜单布局、按钮和快捷栏物品 | `config/gui.yml` |
| 大厅、投票、地图编辑和游戏侧栏 | `config/scoreboards.yml` |
| [激流勇进教学场地](../02-games/08-riptide-introduction.md#安装与配置) | `templates/riptiderush/_introduction/revisions/rev_<N>/map.yml`，读取当前发布版 |
| 某张地图的出生点、边界和专属参数 | 在 [地图工作室](../02-games/03-map-editing.md) 中修改，不直接编辑文件 |

其他插件的配置在各自服务器的 `plugins/` 目录下：

| 插件 | 文件 | 内容 |
| --- | --- | --- |
| AuthBridge | `ChampionshipsAuthBridge/config.yml` | 账号同步、准入方式、Bot 网段和转发凭据验证 |
| AuthProxy | `ChampionshipsAuthProxy/config.yml` | 代理准入、离线缓存、后端地址解析和转发凭据签发 |
| World Worker | `ChampionshipsWorldWorker/config.yml` | Worker 编号、Redis、返回服务器、世界参数和种子筛选 |

每份受管 YAML 的开头都有两行版本头：

```yaml
dont-edit-this:
  version: 2
```

它由程序维护，用来判断文件结构是否需要升级，不要手动修改或删除。宾果题库、标签、难度表和建筑蓝图使用自己的格式，不需要添加版本头。

地图模板目录里还有 `manifest.yml`、`revision.yml`、`draft-meta.yml` 和 BuildMart 的 `material-manifest.yml`，都由工作室和发布流程写入，各自的作用见 [本地模板的目录结构](01-deployment-and-migration.md#本地模板的目录结构)。

### 修改后什么时候生效

在没有比赛和地图编辑的时候，执行 `/cc admin reload --confirm`。这条命令会停止正在进行的赛程和比赛，重新读取配置，然后检查正式地图池。有人正在编辑地图时，命令会拒绝执行。

下面这些内容只在启动时读取，修改后要重启 Core。除身份设置外，命令结束时会列出已经改动但尚未生效的项目：

- 全部数据库和 Redis 设置
- `identity.mode`
- 两款世界游戏的执行模式，以及 Worker 编号、服务名和代理通道
- 王牌竞速与跑酷战士的自由游玩并发副本数

只改了速通猎人的世界边界或预生成半径时，可以执行 `/cc admin reload minehunt`。它不会中断比赛。

## 服务器配置

`config.yml` 管理整台服务器的行为。跨服相关的 `world-games` 在 [世界游戏执行与调参](#世界游戏执行与调参) 中单独说明。

### 运行模式、身份和人数

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `mode` | `CHAMPIONSHIP` | 大厅提供的公共功能，可选 `CHAMPIONSHIP` 或 `DAILY`。它不会改变已经开始的比赛 |
| `identity.mode` | `OFFLINE` | 添加离线玩家时怎样取得 UUID。`OFFLINE` 按离线规则计算，`PROFILE_UUID` 查询档案接口。在线玩家始终使用登录时的 UUID |
| `identity.profile-api-base-url` | Mojang 接口 | `PROFILE_UUID` 使用的查询地址，返回的 UUID 必须与代理登录时一致 |
| `max-players` | 100 | 普通玩家的在线人数上限 |
| `whitelist` | 空 | 满员时仍可进入的玩家名。已加入队伍的玩家同样不受人数上限限制 |
| `team.max-members` | 4 | 一支队伍平时最多有多少人 |
| `team.max-event-roster-members` | 16 | 赛事名册的单队人数上限，可以包含替补 |
| `lobby.location` | 主世界 `0, 60, 0` | 大厅位置，写法见 [坐标、时限与资产](#坐标时限与资产) |
| `weighted-score.enabled` | `false` | 正式赛是否按轮次给分数加权 |
| `weighted-score.round-multipliers` | 1.0、1.2、1.2、1.5、1.5、1.8 | 每轮的倍率。轮次超出列表长度时，该轮的加权分为 0 |
| `strict-spectator-rule` | `false` | 开启后，参赛队员在完成六轮之前不能观看其他比赛，决赛除外。`cc.admin` 和 `cc.refuge` 不受限制，自由游玩大厅不启用这条规则 |
| `test.enabled` | `false` | 是否允许自动化测试。测试会使用当前的数据库和世界，只在需要时打开 |

### 数据库

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `database.type` | `MARIADB` | 可选 `MARIADB`、`MYSQL`、`POSTGRESQL` 或 `SQLITE` |
| `database.sqlite-file` | `state/championships.db` | SQLite 文件，相对于插件数据目录，也可以写绝对路径 |
| `database.schema` | `public` | 只用于 PostgreSQL，需要提前创建 |
| `database.ssl-mode` | `disable` | 可选 `disable`、`prefer`、`require`、`verify-ca` 或 `verify-full` |
| `database.ssl-root-cert` | 空 | PostgreSQL 和 MariaDB 填写 CA 证书，MySQL 填写 PKCS12 信任库 |
| `database.connect-timeout-seconds` | 20 | 建立连接的等待时间 |
| `database.socket-timeout-seconds` | 30 | 读取数据的等待时间 |
| `database.pool-size` | 12 | 连接池大小 |

地址、端口、库名、用户名和密码也在 `database` 段。端口默认是 3306，使用 PostgreSQL 时要改成 5432。启动时程序会自动升级表结构，所以账号除了读写权限，还要能修改表结构。更换数据库之前，先读 [部署、世界升级与回滚](01-deployment-and-migration.md)。

### Redis

只有把世界游戏放到远端，或者多个 Core 共用数据库时，才需要打开 `redis.enabled`。

- `redis.uri` 和 `redis.namespace` 要与 World Worker 保持一致。
- `redis.instance-id` 默认是 `auto`，会在数据目录里保存一个唯一编号。复制目录搭建第二台 Core 时，必须改成不同的值。
- 其余的积压长度、重试次数和对账间隔一般保持默认。

### 地图世界的加载方式

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `world-virtualization.lazy-arena-loading` | `false` | 关闭时启动就加载场地。打开后用到时才加载，可以节省内存，但首次开局要多等一会儿 |
| `world-virtualization.idle-unload-seconds` | 300 | 按需加载的世界和比赛用的临时副本，空闲多少秒后卸载 |
| `world-virtualization.ephemeral-cow-cloning` | `true` | 创建一次性世界时，用硬链接复用没有变化的区块文件，减少复制时间 |

## 游戏设置

`config/games.yml` 和 `config/rules.yml` 按游戏分组，键名使用 [游戏指南](../02-games/01-games.md) 第三列的名称，大小写必须一致。同一个游戏在不同地方的写法可能不一样，例如激流勇进：

| 使用位置 | 写法 |
| --- | --- |
| 配置文件 | `RiptideRush` |
| 命令 | `riptide` |
| 模板目录 | `riptiderush` |

每个游戏在 `games.<PascalCase>` 下有这些设置：

| 子项 | 作用 |
| --- | --- |
| `enabled` | 是否启用这个游戏 |
| `formal-maps` | 正式赛使用的地图和先后顺序。留空时使用全部已登记的地图，但烫手鳕鱼必须填写 |
| `leaderboard-sync` | 日常成绩是否上传到网页排行榜 |
| `daily` | 自由游玩的开关、人数、队伍规模、倒计时和同时进行的场数 |
| `rules` | 玩法参数和默认时长，例如 `games.ParkourTag.rules.max-chaser-times` |
| `scoring` | 分值和系数。轮次倍率在 `config.yml` 中另行设置 |

宾果飞速的 `games.Bingo.rules` 还可以选择题库、难度权重、过滤条件、日常投票和奇遇概率。`cards.selected` 设为 `default` 时，读取 `games/bingo/cards/default.yml`。修改分值后，要一并检查规则介绍里的数字，两处不会自动同步。

### 调整正式赛地图池

1. 在 `games.<PascalCase>.formal-maps` 中填写地图的注册名。本地地图必须已经发布，宾果填写预设名称。
2. 确认地图能容纳 16 队、每队 4 人。分别检查能放下多少支队伍、每队最多多少人，以及总席位数。决赛按两队检查，速通猎人不参加正式赛。
3. 执行 `/cc admin reload --confirm`，处理控制台里关于地图缺失、未发布和容量不足的警告。

已经登记队伍时，这项检查按当前名册计算；没有队伍时，才按 16 队满编计算。所以小规模名册下没有警告，不代表地图能承载满编比赛，仍要单独做一次 [满编启动验证](../05-validation/01-game-start-validation.md)。

自动选图会跳过容量不足的地图。管理员写明地图名时可以超额使用，具体限制见 [比赛启动指南](../02-games/02-game-start.md)。

## 世界游戏执行与调参

宾果飞速和速通猎人可以分别在 Core 本地或远端 Folia 上运行。远端部署的完整步骤和样例见 [配置示例](../01-getting-started/02-world-remote-architecture.md#配置示例)。

### 执行位置和超时

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `world-games.bingo.execution-mode` | `LOCAL` | 宾果飞速的运行位置，可选 `LOCAL` 或 `REMOTE` |
| `world-games.minehunt.execution-mode` | `LOCAL` | 速通猎人的运行位置，可选 `LOCAL` 或 `REMOTE` |
| `world-games.worker-id` | `world-1` | 必须与 Worker 的 `worker-id` 相同 |
| `world-games.worker-server` | `world` | Worker 在 BungeeCord 中登记的服务名 |
| `world-games.proxy-channel` | `BungeeCord` | 转服使用的插件消息通道 |
| `world-games.ready-timeout-seconds` | 30 | 等待 Worker 准备世界的时间 |
| `world-games.arrival-timeout-seconds` | 45 | 自由游玩和测试局等待玩家到齐的时间 |
| `world-games.heartbeat-timeout-seconds` | 20 | 比赛中多久收不到 Worker 的消息就中止 |

任意一项设为 `REMOTE` 都需要启用 Redis。切换之前，先等两个槽位的比赛结束，再按 [三服滚动升级](01-deployment-and-migration.md#三服滚动升级) 重启 Core。服务器目录名、面板名称和代理服务名是三个独立的设置，不要因为名字相似就一起修改。

### 正式名册的转服节奏

手动局和正式赛按队分批转服，下面的设置都在 `world-games.formal-transfer` 下。开局条件的完整说明见 [跨服架构](../01-getting-started/02-world-remote-architecture.md)。

| 子项 | 默认值 | 允许范围 | 说明 |
| --- | --- | --- | --- |
| `max-in-flight` | 8 | 1 至 64 | 同时处于转服途中的人数。代理或 Worker 登录较慢时可以调小 |
| `attempt-timeout-seconds` | 35 | 5 至 300 | 每次尝试等待多久。要大于代理的读取超时，BungeeCord 默认是 30 秒 |
| `max-attempts` | 3 | 1 至 10 | 每名玩家最多尝试几次 |
| `stall-timeout-seconds` | 45 | 大于单次尝试的等待时间 | 连续多久没有新玩家到场就停止等待 |
| `hard-timeout-seconds` | 240 | 不小于上一项，最多 1800 | 整个转服过程的最长时间 |
| `min-arrival-share` | 0.9 | 大于 0，最多 1 | 人没到齐也能开局的最低到场率，同时每支队伍至少要有一人到场 |

### 世界边界和预生成

推荐直接用命令调整，参数会检查后保存：

```text
/cc admin world border minehunt 6000 2000 4000 384 192 0
/cc admin world border bingo 16000 16000 16000 384 192 0
```

前三个数字依次是主世界、下界和末地的边界直径，后三个是同样顺序的预生成半径，单位都是格。后面的参数可以省略，省略的部分保持原值。

- 边界直径必须是正整数，最大 59999968。末地至少为 206，要留出落地平台的空间。
- 预生成半径不能超过对应直径的一半。设为 0 时，仍会加载中心区块。
- 缩小边界时，如果原来的预生成半径超出范围，要在同一条命令里给出新的半径。
- 调小之前，先确认出生点散布、要塞位置和剩余磁盘空间仍然合适。

新的边界从下一场比赛开始使用，新的预生成半径从下一代世界开始使用。正在进行的比赛和已经开始的预生成不受影响。

这些参数保存在 Core 的 `games.Bingo.world` 和 `games.MineHunt.world` 中。Worker 的 `slots.bingo.world` 和 `slots.minehunt.world` 结构相同，只在预热第一代世界时使用，正式开局以 Core 发来的参数为准。

### 宾果预设

预设决定一场宾果的时长和出生方式。正式赛的 `formal-maps` 填写预设名称，可以准备多个预设，它们共用同一个槽位：

```yaml
games:
  Bingo:
    formal-maps: [bingo]
    presets:
      bingo:
        timer: 900
        scatter-radius: 6
        scatter-jitter: 0
        scatter-max-tries: 32
        permanent-effects: ["night_vision:1"]
```

## 速通猎人参数

速通猎人只在自由游玩模式开放，不参加正式赛和决赛，也不使用地图工作室。下面的参数都在 `config/games.yml` 的 `games.MineHunt.rules` 下：

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `preference-seconds` | 15 | 排队倒计时结束后，玩家选择阵营偏好的时间 |
| `hunters-per-runner` | 3 | 每名速通者对应几名猎人 |
| `hunter-freeze-seconds` | 30 | 开局时猎人原地等待的时间 |
| `disconnect-grace-seconds` | 60 | 掉线后保留席位的时间 |
| `runner-ring-radius` | 180 | 速通者出生环的半径 |
| `runner-ring-jitter` | 24 | 出生环半径的随机波动范围 |
| `hunter-center-scatter-radius` | 8 | 猎人在中心集合时的分散范围 |
| `compass-interval-ticks` | 20 | 指南针的更新间隔 |
| `vertical-threshold` | 12 | 高度相差多少格时提示目标在上方或下方 |
| `bed-explosion-multiplier` | 0.3 | 床和重生锚的爆炸伤害倍率 |
| `lava-damage-multiplier` | 0.7 | 接触岩浆的伤害倍率 |
| `piglin-pearl-chance` | 0.15 | 与猪灵交易时，得到 2 至 4 颗末影珍珠的概率 |

出生点优先选择干燥的陆地。连续 40 次找不到时，可以在上方有足够空间的水面放一块石头作为落脚点。

世界参数在同级的 `games.MineHunt.world`，主世界、下界和末地的默认边界直径依次为 6000、2000 和 4000 格，默认预生成半径为 384、192 和 0 格。只改世界参数时，使用 `/cc admin reload minehunt`；改了其他玩法参数时，要执行完整重载。

远端比赛使用开局时固定的参数。在 Worker 上执行 `/cc world reload`，只会更新 Worker 本地的设置和空闲世界的边界，见 [Worker 配置说明](../../world/world-worker/README.md#配置)。

## 介绍、公告和侧栏

### 规则介绍

[rules.yml](../../core/core-runtime/src/main/resources/rules.yml) 为每个游戏提供目标、玩法、计分和提示四节介绍，键名依次是 `goal`、`play`、`score` 和 `tips`。

- 每节写 1 至 4 行纯文本，每行不超过 30 个字符。
- `announcement.introduction` 和 `announcement.points` 是聊天栏公告，可以使用颜色标签，每项至少包含一个 `<accent>`。
- 公告上下的分隔线由 `schedule.border` 统一添加，不用自己写。

写作要求和示例见 [游戏介绍的统一格式](../04-development/06-game-integration.md#游戏介绍的统一格式)。

### 赛程和投票时间

| 配置项 | 默认秒数 | 说明 |
| --- | ---: | --- |
| `schedule.opening-countdown-seconds` | 10 | 首轮和决赛的开场倒计时。开始时播报介绍，剩 5 秒时播报计分规则。总时长不足 5 秒时一起播报 |
| `schedule.inter-round-countdown-seconds` | 5 | 后续每轮的倒计时，同时等待下一块场地准备好 |
| `schedule.arena-preparation-seconds` | 12 | 游戏自己没有准备阶段时，给规则介绍预留的时间。设为 0 则使用玩法默认值 |
| `voting.duration-seconds` | 90 | 正式赛投票时长，至少 5 秒 |
| `voting.blind-final-seconds` | 15 | 最后多少秒隐藏票数，设为 0 可以关闭 |

两个倒计时都必须是正整数。投票设置填写错误时，会使用默认值。

隐藏票数期间，玩家仍然可以改票，也能看到自己的选择和总投票人数，只是各游戏的票数显示为问号。投票结束 50 tick 后公布结果，出现平票时，只在并列第一的游戏中抽选。

### 侧栏

[scoreboards.yml](../../core/core-runtime/src/main/resources/scoreboards.yml) 用 `boards` 定义各场景的侧栏，用 `settings` 控制刷新方式。每个侧栏最多 15 行，默认模板使用 `{...}` 占位符。

- **单独设置某张地图**：写在 `boards.games.<PascalCase>.maps.<地图>` 下。
- **给观众单独的内容**：填写 `spectator-lines`。不填时，观众和选手看到相同的模板。
- **投票侧栏**：投票和公布结果期间，大厅会改用 `boards.voting`。正在比赛、编辑地图或处于自由游玩大厅的玩家，仍看原来的侧栏。
- **会展开成多行的内容**：`{vote.top-entries}` 最多展开 4 行，`{spectator.leaders}` 最多展开 3 行。它们以及 `{ranking}` 和 `{hoty.holders}` 都要独占一行，投票侧栏会按最大行数检查是否超出 15 行。
- **使用其他插件的变量**：`settings.papi-fallback` 默认开启，可以在自定义模板中使用 PlaceholderAPI。Core 提供的变量见 [PlaceholderAPI](../02-games/05-presentation.md#placeholderapi)。

`{game.score-line}` 会显示选手本局的个人和队伍得分，观众看到的则是当前观看对象的得分。远端宾果使用开局时保存的模板，中途修改侧栏从下一场开始生效。

## 消息、色板与游戏目录

[message.yml](../../core/core-runtime/src/main/resources/message.yml) 按使用场景分组，找文字时先看它出现在哪里：

| 分组 | 内容 |
| --- | --- |
| `dont-edit-this` | 文件版本，由程序维护 |
| `palette` | 九种主题颜色 |
| `brand` | 品牌名称和渐变色 |
| `prefixes` | 聊天消息前缀 |
| `catalog` | 每个游戏的名称、图标、颜色和简介 |
| `presentation` | 身份标签、聊天格式、时长和悬浮文字 |
| `server` | 登录、权限和通用提示 |
| `admin` | 管理命令的结果 |
| `event` | 赛程、投票、结算和决赛 |
| `team` | 队伍创建、成员变动和队内聊天 |
| `daily` | 自由游玩排队、小队和日常投票 |
| `spectator` | 观战切换和传送 |
| `studio` | 地图工作室和各游戏的采点提示 |
| `games` | 各游戏的局内提示，公用文字在 `common` 下 |
| `logs` | 控制台日志 |

### 修改颜色

文字使用含义明确的标签，不直接写死颜色。修改 `palette` 中的一种颜色，所有使用它的地方都会一起变化：

| 用途 | 标签 |
| --- | --- |
| 正文、次要文字、辅助文字 | `<primary>`、`<muted>`、`<subtle>` |
| 重点、强调 | `<highlight>`、`<accent>` |
| 成功、信息、危险、特殊 | `<success>`、`<info>`、`<danger>`、`<special>` |

还可以使用 `<bold>`、`<brand>` 和 `<prefix:cc>` 一类的前缀标签，可用的前缀有 `cc`、`admin`、`daily`、`team`、`spectator`、`event` 和 `studio`。颜色值写成带引号的 `"#RRGGBB"`，悬浮文字背景写成 `"#AARRGGBB"` 或 `native`。传统颜色码不受支持。

### 使用参数

`%player%`、`%arg1%` 一类的参数会被替换成实际内容。替换只进行一次，玩家输入的文字按原样显示，所以玩家无法借名字或聊天内容插入颜色和指令。

新增消息键时，按含义命名，使用小写字母和连字符，例如 `studio.session.start-failure.unpublished`。任何一级都不要以数字结尾。

### 修改游戏资料

`catalog.games.<PascalCase>` 中的资料会用于投票、自由游玩、战绩、观战和地图工作室。可以只写要改的字段，其余沿用默认值：

```yaml
catalog:
  games:
    AceRace:
      name: "王牌竞速"
      english-name: "Ace Race"
      material: ELYTRA
      color: "#31e061"
      category: "<subtle>竞速，个人赛</subtle>"
      summary: "<muted>用鞘翅和三叉戟跑完多圈赛道</muted>"
```

中英文名称不能为空，`material` 必须是可以拿在手里的物品，`color` 只接受 `"#RRGGBB"` 格式。分类和简介可以使用主题标签。

## 菜单与覆盖

[gui.yml](../../core/core-runtime/src/main/resources/gui.yml) 把常用按钮放在 `buttons` 下，菜单通过 `use` 引用，再覆盖自己需要的字段。写上 `lore: []`，可以去掉原来的说明文字。槽位从 0 开始编号：

```yaml
items:
  map: {use: daily-record, lore: ["%records%"]}
layout:
  content: [0, 1, 2, 3, 4, 5, 6, 7, 8]
```

游戏卡片的图标、名称和颜色默认来自游戏目录。通常只要修改目录，就能更新所有菜单。需要单独调整某个菜单里的某个游戏时，使用下面的位置：

| 菜单 | 公共按钮 | 单个游戏的覆盖位置 |
| --- | --- | --- |
| 自由游玩选择 | `daily-game-card` | `daily.menus.game-selection-screen.items.games.<PascalCase>` |
| 正式赛投票 | `voting-game-card` | `voting.menus.ballot.items.games.<PascalCase>` |
| 日常战绩和排行榜 | `daily-record` | `buttons.daily-record.states.<PascalCase>` |

前两种卡片会自动使用对应的公共按钮，可以只覆盖某个状态的标题或说明。其他按钮的 `use` 必须指向已经存在的模板。四分区地图共用 `map-editor.games.FourArena` 中的编辑布局。

修改后重载配置，检查翻页、空列表和按钮点击是否正常。菜单的完整写法见 [声明式菜单](../04-development/09-presentation-resources.md#声明式菜单)。

## 坐标、时限与资产

坐标写成有顺序的映射。位置最多保留 4 位小数，角度最多 2 位：

```yaml
# config.yml 中的大厅位置
lobby:
  location: {world: world, x: 0.5, y: 80, z: 0.5, yaw: 0, pitch: 0}
```

```yaml
# 地图配置中的位置和边界
spawn-points:
  - {x: 43.1234, y: 115, z: 186.5, yaw: -178.64, pitch: -2.25}
bounds:
  min: {x: 0, y: 64, z: 0}
  max: {x: 63, y: 128, z: 63}
```

- **只有大厅位置填写世界名。** 地图每次开局都可能加载到不同的世界和位置，所以地图里只保存相对坐标，由 Core 在开局时换算。
- 方块和边界只写 `x`、`y`、`z`，不写朝向。
- 不要使用字符串坐标，也不要粘贴 Bukkit 自动生成的位置格式。

地图配置没有写 `timer` 时，会使用游戏的默认时长。大多数游戏对应 `rules.default-timer`，下面四个游戏的键名不同：

| 游戏 | 默认时长 |
| --- | --- |
| 霜冻纷争 | `round-limit-seconds` |
| 合成盛宴 | `default-service-seconds` |
| 龙蛋狂欢 | `default-round-timer` |
| 硫方足球 | `regulation-seconds` |

在地图工作室的 [地图参数覆盖](../02-games/03-map-editing.md#地图参数覆盖) 页，按 Shift 加右键可以清除单张地图的设置，恢复默认值。

BuildMart 蓝图放在 `games/buildmart/blueprints/`，编译缓存放在 `state/cache/buildmart-blueprints/`。清理缓存前要先检查蓝图是否都有对应的源文件，只有二进制版本的蓝图必须保留。

## 签名密钥

接入 cc-web 时，不同用途使用不同的密钥。即使其中一把泄露，也不能冒充其他服务。三把密钥都要随机生成，互不相同，去掉首尾空格后至少 32 个 UTF-8 字节：

| 密钥 | 使用者 | 填写位置 | 固定的请求身份 |
| --- | --- | --- | --- |
| AUTH | AuthProxy | `api.hmac-secret` | `auth-proxy` |
| AUTH | AuthBridge | `api.hmac-secret` | `auth-bridge` |
| AUTH | World Worker | `forwarding-ticket.hmac-secret`，只在验证转发凭据时填写 | 不发送 HTTP 请求 |
| CORE | Core | `leaderboard-sync.hmac-secret` | `cc-core` |
| BOT | 正式 Bot 和 cc-web 测试客户端 | 环境变量 `CC_BOT_HMAC_SECRET` | `cc-bot` |

cc-web 一侧对应的环境变量是 `AUTH_HMAC_SECRET`、`CORE_HMAC_SECRET` 和 `BOT_HMAC_SECRET`，值要与上表一致。请求身份由程序固定，不需要设置。真实密钥只放在部署环境中，不要写进仓库、日志或工单。

### Core 与 cc-web 的连接

赛事阵容、冠军上报、日常榜和测试租约都使用 `leaderboard-sync.base-url` 与 CORE 密钥。`leaderboard-sync.enabled` 只控制日常榜是否定时上传，关闭它不会影响阵容和冠军同步。

测试租约还需要打开 `test.enabled`。`test.identity.base-url` 留空时，沿用 `leaderboard-sync` 的地址和内网 HTTP 设置。单独填写地址后，改由 `test.identity.allow-insecure-private-http` 决定能否使用明文 HTTP。两个超时设为 0，表示沿用 `leaderboard-sync` 的值。

### 测试租约的签名

Core 不需要另外配置租约密钥。它用 CORE 密钥对字符串 `cc-test-lease-v1` 计算 HMAC-SHA256，得到 64 位小写十六进制文本，用来验证租约。离线测试只要给协调进程设置隔离环境的 `CC_CORE_HMAC_SECRET`，就能得到相同的结果，见 [无人测试运行配置](../06-unattended-testing/01-game-test-research.md#运行模式与数据)。

### 代理转发凭据

转发凭据默认关闭。AuthProxy 和 AuthBridge 直接使用自己的 `api.hmac-secret`，只有 World Worker 需要单独填写密钥。启用顺序见 [可选认证组件部署](../01-getting-started/01-auth-deployment.md)，Bot 主机的部署方法见 [主机部署](../../harness/protocol-client/README.md#主机部署)。

## 配套插件

AuthProxy 和 AuthBridge 有相同的一组玩家提示：

| 配置项 | 什么时候显示 |
| --- | --- |
| `messages.unbound` | 账号没有绑定或还没有取得资格 |
| `messages.banned` | 账号被封禁 |
| `messages.revoked` | 资格已被撤销 |
| `messages.maintenance` | 正在维护账号资料 |
| `messages.unavailable` | 身份平台暂时不可用 |

AuthBridge 另外提供两条：`messages.uuid-mismatch` 用于身份不一致，`messages.username-updated` 用于玩家改名。

封禁提示可以使用 `%reason%` 和 `%expires%`，默认原因、时间格式和时区在 `ban-presentation` 中设置。转发凭据验证失败时，显示 `forwarding-ticket.rejected-message`。默认提示里的群号只是示例，上线前要替换。

World Worker 没有自己的游戏文案。菜单、侧栏和题目文字都随开局清单从 Core 发来，所以修改文字只需要在 Core 上进行。

## 配置升级与原子落盘

更新插件后，配置文件的结构可能需要跟着变化。Core 和三个配套插件都会在启动时自动处理，不需要手动搬动字段：

1. **检查版本。** 读取 `dont-edit-this.version`。缺少版本头、内容不是整数，或者版本超出支持范围时，插件会拒绝加载并报错。
2. **逐步转换。** `ConfigUpgrade` 在内存里按 `v -> v+1` 的顺序转换，保留管理员设置的数值、文字和密钥。
3. **一次替换。** 全部步骤都成功后，才写入同目录的临时文件，再用它替换原文件。中途失败时，原文件保持不变。

Core 会在加载其他服务之前，由 `PluginLayoutMigrator` 完成检查。每个文件单独替换，因此一个文件出错，不会损坏另一个。配置升级不会改写地图草稿或已发布的修订。加载地图时，`TemplateConfigNormalizer` 在内存中整理坐标和修订号。

升级后建议做三件事：核对自定义的参数、文字和菜单；检查规则介绍与侧栏；再重启一次，确认文件没有被重复改写。

如果遇到版本错误，应恢复与当前插件匹配的配置备份。不要通过修改版本号绕过检查，这样程序会按错误的结构读取文件，可能丢失设置。地图修订和世界区块另有自己的版本，见 [部署、世界升级与回滚](01-deployment-and-migration.md)。
