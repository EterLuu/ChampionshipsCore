# 命令参考

本文列出 Core 的全部 `/cc` 命令，按玩家、队伍、管理员、Map Studio 和正式赛事分组。`<参数>` 必填，`[参数]` 可选。示例中的队伍、玩家和地图需要提前存在。

在游戏内输入 `/cc` 或 `/cc help`，可以查看自己有权使用的命令。命令停在中间一级时，例如 `/cc event`，插件会提示这一级的用法。

## 权限说明

| 权限节点 | 默认授予 | 用途 |
| --- | --- | --- |
| `cc.player` | 无 | 大厅、投票、观战、积分榜、规则、自由游玩和小队等玩家功能 |
| `cc.admin` | OP | 全部玩家功能，以及队伍、比赛、赛事、地图、世界和禁言管理 |
| `cc.test` | 无 | 用在线测试 Bot 重建测试队伍，管理员同样可用 |
| `cc.test.automation` | 无 | 自动化测试会话和 `--json` 控制接口 |
| `cc.refuge` | 无 | 严格观战规则开启时，允许参赛队员以裁判或替补身份观战 |

建议在权限插件中给选手授予 `cc.player`，给赛事管理员授予 `cc.admin`，再给需要观战的裁判或替补单独补充 `cc.refuge`。

`cc.test.automation` 不随 `cc.admin` 授予，控制台使用时也要检查。除此之外，测试入口还受 `test.enabled` 控制。Core 和 World Worker 的这个开关默认都是 `false`，任何权限和 OP 身份都不能绕过它。

测试会话直接写入当前部署的数据库、Redis、世界和事件日志，所以只应在隔离环境开启。正式比赛中的 Bot 参赛不需要测试模式。

## 输入约定

- **游戏名**使用 [游戏指南](../02-games/01-games.md) 中的命令标识，不区分大小写，也会忽略连字符和下划线。配置名称同样可以识别，例如 `tntrun` 和 `TNTRun` 指同一项游戏。
- **队伍名**使用建队时的内部名称。队伍名、地图名和蓝图名建议只用小写英文字母、数字和下划线，避免大小写不一致造成找不到目标。
- **含空格的参数**用英文双引号包裹。
- **需要位置、朝向或 WorldEdit 选区的命令**只能由游戏内玩家执行，控制台无法代替。
- **带 `--confirm` 的命令**会停止比赛、改写数据或替换名单。执行前先核对目标，不要把它写进会自动重复执行的脚本。

下面几类操作各有固定入口，不要用其他方式代替：

| 任务 | 入口与边界 |
| --- | --- |
| 修改地图 | 用 `/cc map edit` 进入沙盒，保存草稿后发布。不要直接改动已发布的修订目录 |
| 扩容正式赛专用图 | 在 Core 控制台先查看 `cc admin map-upgrade --status`，再对目标执行 `--audit`，通过后发布 |
| 升级世界格式 | 先执行 `/cc map upgrade-world --all --dry-run`，再逐图升级 |
| 重载配置 | `/cc admin reload --confirm` 会停止活动赛程，只在空闲时执行 |
| 管理正式参赛 Bot | 在 `bot` 使用 [cc-botctl](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor)，不要用测试名册代替 |

## 玩家与通用命令

| 命令 | 说明 |
| --- | --- |
| `/cc help` | 按当前权限列出可用命令 |
| `/cc spawn` | 返回大厅 |
| `/cc rules [游戏]` | 查看游戏规则。省略游戏时，依次取正在参加、正在观战和自由游玩排队中的项目，控制台必须指定 |
| `/cc vote [游戏]` | 打开投票菜单，或直接投给指定游戏 |
| `/cc spectate` | 打开观战菜单，观战中再次执行则打开观战控制菜单 |
| `/cc spectate <游戏> <场地> [实例]` | 直接观战指定场地。省略实例时进入第一个可观战的副本 |
| `/cc spectate leave` | 退出观战并返回大厅，远程 Bingo 同样适用 |
| `/cc rank playerboard` | 查看个人总积分榜前 10 名 |
| `/cc rank teamboard` | 查看队伍总积分榜 |
| `/cc rank info` | 查看各游戏当前的积分权重 |
| `/cc rank recap` | 重看最近一次结算和总榜 |
| `/cc play` | 打开自由游玩菜单 |
| `/cc play join <游戏>` | 加入指定游戏的自由游玩队列 |
| `/cc play leave` | 退出自由游玩的队列、对局或观战 |
| `/cc play leaderboard` | 打开日常排行榜 |
| `/cc party <invite\|accept\|leave\|disband\|info> [玩家]` | 管理自由游玩的临时小队 |
| `/cc daily <leave\|stats> [游戏]` | 退出自由游玩，或查看个人日常统计 |

投票只在管理员开启投票后有效，且只接受 [投票池](../02-games/05-presentation.md#投票与计分) 中尚未进行的计分项目。速通猎人和三项决赛不参与投票，持有 `cc.admin` 的玩家也不能投票。

`/cc play leave` 只处理自由游玩，不能用来退出正式赛或手动测试赛。`/cc spectate leave` 只处理观众身份，参赛选手不能借它退赛。匹配、小队、战绩和排行榜的规则见 [自由游玩模式](../02-games/04-daily-mode.md)。

玩家位于 World Worker 时，可以使用 `/cc play leave` 和 `/cc spectate leave`。其余玩家命令需要回到 Core 后执行。

## 队伍与成员管理

持有 `cc.admin` 的玩家输入 `/cc team` 会打开队伍管理界面。界面支持建队、删队、查看在线状态、增删在线或离线成员，以及批量传送。

界面中的“快速调队”先选在线玩家，再选目标队伍。玩家已有队伍时需要二次确认，确认后在同一个数据库事务内换队，并保留替补标记。

以下子命令也可以在控制台执行：

| 命令 | 说明 |
| --- | --- |
| `/cc team add <队伍名> <颜色名> <颜色代码>` | 创建队伍 |
| `/cc team delete <队伍名>` | 删除队伍及其成员关系 |
| `/cc team member add <队伍名> <玩家名>` | 添加成员 |
| `/cc team member delete <队伍名> <玩家名>` | 移除成员 |
| `/cc team list` | 列出全部队伍 |
| `/cc team info <队伍名>` | 查看队伍成员 |
| `/cc team tphere <队伍名\|all>` | 把指定队伍或全部队伍的在线成员传送到自己身边，只能由玩家执行 |
| `/cc team test --confirm` | 用在线测试 Bot 重建 16 支测试队伍 |

### 创建队伍与增删成员

下面的示例创建两支队伍，并为红队添加两名成员：

```text
/cc team add red_rabbits red #ff5555
/cc team add aqua_axolotls light_blue #55ffff
/cc team member add red_rabbits Steve
/cc team member add red_rabbits Alex
```

颜色名必须是下列 16 种羊毛颜色之一，颜色代码填写六位十六进制 RGB，用于聊天和队伍显示。队伍名和颜色名都不能重复。

```text
white orange magenta light_blue yellow lime pink gray
light_gray cyan purple blue brown green red black
```

每名玩家只能属于一支队伍，单队人数上限由 `team.max-members` 决定。在线成员直接使用当前连接的 UUID，离线成员的 UUID 按 `identity.mode` 解析：

| 模式 | 离线成员的 UUID 来源 |
| --- | --- |
| `OFFLINE` | 按 Minecraft 离线算法，由玩家名计算 |
| `PROFILE_UUID` | 请求 `identity.profile-api-base-url` 指向的档案接口 |

档案不存在、服务不可达、返回格式错误或同名玩家的 UUID 冲突时，添加操作会直接失败，不会改用离线 UUID。完整规则见 [玩家 UUID 契约](../04-development/04-player-uuid-contract.md)。

建队后先用 `/cc team info` 核对名单，再让队员上线确认队伍颜色、聊天频道和侧栏。

### 名单保护

正式赛从受理到整场释放期间，参赛队伍和成员都受保护。首轮倒计时、轮间等待和成员暂时离线也包含在内。这段时间不能删除参赛队伍、增删其成员或把成员调往别队。没有参加当前赛程的队伍不受影响。

### 测试队伍重建

隔离环境中的 `autobot00` 至 `autobot63` 全部上线后，执行 `/cc team test --confirm`，会得到 `test01` 至 `test16` 共 16 支四人队伍。随后可以用普通的 `/cc game start` 发起测试。

这条命令会替换当前全部队伍并清空旧积分，绝不能在正式赛事环境中执行。

## 管理员操作

### 比赛启动命令

除速通猎人外，其余 22 项游戏都使用下面两个入口。速通猎人只能从 [自由游玩](../02-games/04-daily-mode.md#速通猎人日常局) 开局。

```text
/cc game start <游戏> <地图|auto> [all|队伍...] [--arena auto|all|编号]
/cc event start <游戏> [地图|auto] [all|队伍...] [--arena auto|all|编号]
```

`/cc game start` 启动一场手动测试赛，不计入正式总榜。`/cc event start` 启动正式赛程，会登记轮次并写入积分。

| 参数 | 规则 |
| --- | --- |
| 地图 | `auto` 只选择容量满足本次人数的地图。正式赛省略地图时，从 `games.<PascalCase>.formal-maps` 的地图池中选择 |
| 队伍 | `all` 表示全部已登记队伍。正式赛省略时等同于 `all`，决赛省略时取总积分榜前两名 |
| `--arena` | 编号从 1 开始。省略等同于 `auto`，多个编号用英文逗号分隔 |

开赛时还要注意以下几点：

- 普通项目按登记名册开局，不要求全员在线。三项决赛会检查到场人数，规则见 [最终对决](../02-games/02-game-start.md#最终对决)。
- 手动进行双队副本比赛时，队伍按输入顺序两两配对，数量必须是偶数。正式赛允许奇数队，每轮有一队轮空。
- 管理员明确写出地图名时，可以越过容量告警。被其他比赛占用的副本仍然不能使用。
- 执行命令的管理员不会自动进入名册，需要观看时使用 `/cc spectate`。

`--arena` 的含义取决于游戏。王牌竞速、斗战方框等游戏用它选择独立副本。TNT 飞跃、烫手鳕鱼、霜冻决斗和激光乱斗用它选择同一局内的物理分区，这些分区共用时钟、成绩和结算。

以一张四个分区都可用、每队 4 人的地图为例：

| 参数 | 队伍数 | 启用的分区 |
| --- | --- | --- |
| 省略或 `auto` | 1 至 4 | 第 1 区 |
| 省略或 `auto` | 5 至 8 | 第 1、2 区 |
| 省略或 `auto` | 9 至 12 | 第 1、2、3 区 |
| 省略或 `auto` | 13 至 16 | 全部 4 区 |
| `all` | 8 | 全部 4 区，任何一区不可用都会拒绝开局 |
| `2,4` | 8 | 第 2、4 区 |

烫手鳕鱼会进一步减少分区，保证每个盆里至少有两名来自不同队伍的玩家。合成盛宴和人机验证按队伍顺序，每队占用一间餐厅或一条赛道。更多示例见 [比赛启动指南](../02-games/02-game-start.md)。

### 比赛控制

| 命令 | 说明 |
| --- | --- |
| `/cc game stop <游戏> <场地> <实例> --confirm` | 结束单个运行实例。已开赛的按当前进度结算，未开赛的直接撤回 |
| `/cc admin match skip-intro` | 跳过正式赛当前的规则介绍 |
| `/cc admin match skip-countdown` | 跳过正式赛当前的倒计时，优先处理赛程倒计时 |
| `/cc admin match timer set <秒>` | 设置正式赛当前阶段的剩余时间，可以填 0 |
| `/cc admin match end-round --confirm` | 立即结束正式赛中正在进行的回合 |
| `/cc switch [championship\|daily]` | 切换正式赛事与自由游玩的大厅模式，省略参数时在两者之间切换 |

`/cc admin match` 只作用于正在运行的正式赛，不影响手动局和自由游玩，每次操作都会写入日志。正式赛进行中、投票期间或正式 Bot 在线时，Core 会拦截原版的 `/tick rate` 和 `/tick sprint`。需要调整比赛进度时，请使用这组命令。

`/cc game stop` 的实例参数可以用 Tab 补全。本地游戏填写从 1 开始的副本编号，远程游戏填写比赛 UUID 的前 8 位。同一实例内的多个分区共用一次结算，不能只停止其中一个分区。

在 World Worker 上，管理员可以执行 `/cc game stop bingo --confirm` 或 `/cc game stop minehunt --confirm`。只有一场比赛或自己正在场内时可以省略游戏名，两场同时运行时控制台必须写明。

### 服务器与玩家管理

| 命令 | 说明 |
| --- | --- |
| `/cc admin reload --confirm` | 停止活动赛程并重载配置 |
| `/cc admin reload minehunt` | 只重载速通猎人的世界边界和预生成半径，对之后的比赛生效 |
| `/cc admin set-max-player <数量>` | 调整服务器最大在线人数 |
| `/cc admin teleport <队伍\|gameplayers\|spectators>` | 把指定队伍、全部已登记队伍的在线成员或全部观众传送到自己身边 |
| `/cc admin visibility [玩家]` | 查看玩家的显隐状态和离场原因，控制台必须指定玩家 |
| `/cc admin sudo <队伍名\|all> <命令...>` | 让指定队伍的在线成员或全部在线玩家执行命令。`all` 包含管理员和观众 |
| `/cc admin mute <玩家> [原因...]` | 永久禁止玩家在公共频道发言 |
| `/cc admin tempmute <玩家> <时长> [原因...]` | 限时禁言，时长支持 `s`、`m`、`h`、`d`、`w` 及组合，例如 `1h30m` |
| `/cc admin unmute <玩家>` | 解除禁言 |

数据库连接、Redis、远程执行开关和部分副本数量需要重启才能生效，范围见 [热重载与卸载](../04-development/07-match-lifecycle.md#热重载与卸载)。重载后请查看日志中的正式地图池检查结果，处理缺图、未发布和容量不足的告警。

禁言可以作用于离线玩家。再次禁言会覆盖上一次的设置，离线期间照常计时，到期自动解除。记录按 UUID 存入数据库，重启后继续有效。禁言同时拦截本服和跨服公共聊天，不影响队伍频道 `/teammsg`。

### 投票池

| 命令 | 说明 |
| --- | --- |
| `/cc admin vote start` | 开启投票，时长取 `voting.duration-seconds`，默认 90 秒 |
| `/cc admin vote end` | 提前结束投票并公布结果 |
| `/cc admin vote pool [list]` | 查看投票池、可投状态、已玩项目、容量问题和本届决赛项目 |
| `/cc admin vote pool set <游戏> [游戏...]` | 按输入顺序重设投票池，重复项自动去除 |
| `/cc admin vote pool add <游戏> [游戏...]` | 在投票池末尾追加项目 |
| `/cc admin vote pool remove <游戏> [游戏...]` | 移除项目并撤销对应选票，至少保留一项 |
| `/cc admin vote pool sync` | 从 Core 已载入且未归档的赛事恢复投票池，不更新队员名单 |
| `/cc admin vote pool all` | 开放全部已启用的计分项目 |

例如，`/cc admin vote pool set tntrun laserbox riptide` 把投票池设为三项游戏。投票池处于全部开放状态时执行 `remove`，剩余的启用项目会保存为一份指定名单。

### 世界管理

| 命令 | 说明 |
| --- | --- |
| `/cc admin world list` | 列出已加载的世界和磁盘上未加载的世界目录 |
| `/cc admin world create <世界> [normal\|nether\|the_end]` | 创建世界或加载磁盘上已有的世界，默认使用主世界环境 |
| `/cc admin world rename <旧世界> <新世界> [normal\|nether\|the_end]` | 重命名独立世界，未加载的世界需要写明原环境 |
| `/cc admin world delete <世界> confirm` | 永久删除没有被地图引用的独立世界 |
| `/cc admin world teleport <世界>` | 按需加载并传送，可以简写为 `/cc world tp <世界>` |
| `/cc admin world unload <世界>` | 保存并卸载世界，保留磁盘文件 |
| `/cc admin world border <bingo\|minehunt> <主世界直径> [下界直径] [末地直径] [主世界预生成半径] [下界预生成半径] [末地预生成半径]` | 设置之后创建的比赛世界的边界和预生成范围，单位为格 |

世界名只能包含字母、数字、下划线和连字符。主大厅、Bingo 与速通猎人的托管世界，以及仍被地图引用的世界都不能删除。其中，被地图引用的世界会出现在 Tab 补全里，但执行时会拒绝。

重命名地图请使用 `/cc map rename`，不要直接重命名地图所用的世界。边界参数的含义见 [世界游戏执行与调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参)。在 World Worker 上修改配置后，执行 `/cc world reload` 重新读取边界。

### 正式赛专用图扩容

`/cc admin map-upgrade <目标> [--status|--audit]` 只能在 Core 控制台执行：

| 写法 | 行为 |
| --- | --- |
| `--status` | 查看目标状态，不改动文件 |
| `--audit` | 在独立世界中改建、写盘并复验，不发布 |
| 不带标志 | 改建、复验并发布新修订 |

只写标志而不写目标时，检查全部目标。`test_kitchen` 目标专用于外卖抢单地图。完整步骤见 [正式赛九图扩容](../02-games/03-map-editing.md#正式赛九图扩容)。

### 自动化测试会话

以下命令要求 `cc.test.automation` 并开启 `test.enabled`，只在隔离环境使用。

| 命令 | 说明 |
| --- | --- |
| `/cc game test single start <游戏> <地图> [profile] [difficulty] [remix]` | 创建单局测试会话。难度和奇遇只对 Bingo 生效，其余游戏忽略 |
| `/cc game test event start <event-profile> [difficulty] [remix]` | 按测试赛程创建多轮会话。命令中的难度和奇遇覆盖全部轮次 |
| `/cc game test observe start [count] [prefix] [start-index]` | 只管理测试连接的认证，不创建队伍或比赛。默认 64 个席位、前缀 `autobot`、从 0 编号 |
| `/cc game test lease <signed-token\|web>` | 登记一份签名租约，或由 Core 向 cc-web 为缺席的 Bot 申请 |
| `/cc game test status` | 查看会话、名册、临时队伍和轮次状态 |
| `/cc game test run` | 确认全部席位就绪后开赛 |
| `/cc game test join <队伍编号>` | 准备阶段由管理员替换该队的一个 Bot 席位 |
| `/cc game test leave` | 准备阶段归还自己占用的席位 |
| `/cc game test spectate [leave]` | 观看测试比赛或退出观看，不占参赛席位 |
| `/cc game test stop --confirm` | 停止会话中的比赛，等待场地恢复后清理临时身份和队伍 |
| `/cc game test --json <操作>` | 供自动化程序使用的 [受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议) |

使用测试会话时需要了解以下规则：

- **身份只能来自签名租约。** Core 会把租约与玩家的实际 UUID、AuthMe 登录状态和代理档案一起核对，不接受客户端自报的身份。cc-web 签发所需的密钥见 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥)。
- **准备阶段掉线会撤销就绪状态。** Bot 重连后必须重新完成 AuthMe 登录。管理员归还席位后，也要为对应的 Bot 补签租约。
- **开赛后名册冻结。** 测试积分按会话单独标记，不进入正式排行榜、撤销或归档。
- **停止远程 Bingo 时要等待世界交还。** 清理失败的会话会保留所有权，排除故障后对同一会话再次执行停止命令。
- **使用过的租约不能重放。** 记录保存在 `plugins/ChampionshipsCore/state/test/`，重启、重载和停止会话都不会删除。

## Map Studio

本节命令都要求 `cc.admin`。“玩家”表示必须在游戏内执行，“编辑者”表示必须正在编辑该地图，“均可”表示控制台也能执行。界面操作和快捷键见 [Map Studio 指南](../02-games/03-map-editing.md)。

| 命令 | 执行者 | 行为 |
| --- | --- | --- |
| `/cc map` | 玩家 | 打开 21 项模板游戏的入口。正在编辑时，重新打开当前地图的检查器 |
| `/cc map edit <游戏> [地图]` | 玩家 | 打开地图列表，或直接进入指定地图的沙盒。有未发布草稿时从草稿继续 |
| `/cc map create <游戏> <地图> [--clone <源地图> \| --from-world <世界目录>]` | 均可 | 登记新地图，可以克隆同游戏的地图，或从未加载的世界复制地形 |
| `/cc map save` | 编辑者 | 保存草稿并继续编辑，也可以写成 `/cc map draft save` |
| `/cc map publish [--stay]` | 编辑者 | 校验并发布新修订，然后退出沙盒。加 `--stay` 则留在沙盒 |
| `/cc map exit` | 编辑者 | 保存草稿，退出沙盒并恢复原有状态 |
| `/cc map tool` | 编辑者 | 补发缺失的编辑工具 |
| `/cc map discard` | 编辑者 | 立即放弃未发布的修改，删除草稿并退出 |
| `/cc map discard <游戏> <地图>` | 均可 | 删除指定地图的草稿，也可以写成 `/cc map draft discard <游戏> <地图>` |
| `/cc map rollback <游戏> <地图>` | 均可 | 在无人编辑时，切换到上一个发布版本，草稿不受影响 |
| `/cc map import <游戏> <地图> <世界目录>` | 均可 | 把未加载的世界复制为地图草稿，会覆盖草稿地形 |
| `/cc map rename <游戏> <旧名> <新名>` | 均可 | 重命名地图，并迁移模板、配置和历史成绩 |
| `/cc map upgrade-world <游戏> <地图> [--dry-run]` | 均可 | 检查或升级一张地图的世界格式 |
| `/cc map upgrade-world --all [--dry-run]` | 均可 | 按顺序检查或升级全部已发布模板，包括教学图 |

保存草稿不会影响正在使用的发布版本，只有发布后，新比赛才会使用修改内容。

放弃草稿时，不能操作他人正在编辑的地图。从未发布过的地图被放弃后，登记信息也会一并清理。

重命名要求当前没有任何编辑会话、目标地图空闲，并且该游戏没有进行中的正式赛。完整条件见 [地图重命名契约](../04-development/05-world-templates-and-virtualization.md#地图重命名契约)。

Bingo 和速通猎人使用自然生成的世界，由 `config/games.yml` 配置，不进入 Map Studio。

### 世界升级示例

更换 Paper 版本后，按以下顺序升级模板：

1. 执行 `/cc map upgrade-world --all --dry-run`，找出结果为 `NEEDS_UPGRADE` 的地图。
2. 确认目标地图没有待处理的草稿、编辑会话或运行中的比赛。
3. 执行 `/cc map upgrade-world <游戏> <地图> --dry-run` 复核。`--dry-run` 必须放在末尾。
4. 去掉 `--dry-run` 再次执行。Core 会在隔离副本中升级，并发布为新修订。
5. 重新执行第 1 步，确认结果变为 `UP_TO_DATE`。

升级按地图逐一进行，`--all` 不能与单图参数同时使用。尚未升级的地图仍能开赛，但 Core 会完整复制世界文件，准备时间更长。需要撤回时使用 `/cc map rollback`。更换服务端的整体步骤见 [升级 Paper 世界](../03-operations/01-deployment-and-migration.md#升级-paper-世界)。

### 匹配赛建蓝图

`blueprints` 也可以写成 `blueprint`。省略地图时，使用按名称排序的第一张匹配赛建地图。

| 命令 | 用途 |
| --- | --- |
| `/cc map blueprints create <蓝图名> [星级]` | 把 WorldEdit 选区保存为蓝图。星级为 1 至 5，省略时自动评定 |
| `/cc map blueprints audit <蓝图名> [地图]` | 检查蓝图所需材料能否在地图中取得，并写入审计报告 |
| `/cc map blueprints audit all [地图] [页码]` | 检查全部蓝图并写入报告，每页显示 10 项 |
| `/cc map blueprints preview <蓝图名> [地图]` | 只显示单张蓝图的检查摘要 |
| `/cc map blueprints preview all [地图] [页码]` | 分页显示全部蓝图的检查摘要 |

审计报告位于插件数据目录的 `state/audits/buildmart/latest.json`。`audit all` 和 `preview all` 可以省略地图，直接填写页码。

在小建筑工作台中，`/cc map save` 提交当前建筑，菜单里的取消按钮只放弃本次施工。`/cc map exit` 会先取消施工，再保存地图草稿并退出。操作说明见 [匹配赛建蓝图](../02-games/03-map-editing.md#匹配赛建蓝图)。

## 比赛流程

### 手动测试赛

手动测试赛用于验收地图和单局流程，不计入正式总榜。

1. 确认地图已经发布，所需副本空闲，参赛队伍没有参加其他比赛。
2. 执行 `/cc game start <游戏> <地图> [队伍...]`。
3. 比赛进入可观战状态后，用 `/cc spectate` 入场观察。
4. 检查倒计时、出生点、装备、计分和结算。
5. 结束后确认全员返回大厅，场地恢复空闲。

需要中途结束时使用 `/cc game stop`。命令没有启动比赛时，依次检查地图是否发布、副本是否空闲、队伍名是否正确，以及队员是否仍在其他比赛中。

### 正式赛事建议流程

不使用 cc-web 时，可以跳过第 1、2 步，直接使用服务器中已有的队伍。

1. **准备赛事。** 在 cc-web 中确认队伍、已注册成员、计分游戏池、轮次倍率和决赛项目，然后生成导入链接。倍率数量就是计分轮数，按实际进行顺序使用，不绑定具体游戏。
2. **导入阵容。** 执行 `/cc event teams import <链接或令牌> --confirm`。之后如有换人，在赛程空闲时执行 `/cc event sync`。
3. **组织投票。** 执行 `/cc admin vote start`，选手投票后执行 `/cc admin vote end` 公布结果。
4. **开始比赛。** 执行 `/cc event start <游戏>`。首轮倒计时为 10 秒，多轮项目会自动衔接后续轮次。
5. **核对榜单。** 场地释放后，用 `/cc rank playerboard` 和 `/cc rank teamboard` 检查总分。重复第 3 至 5 步，直到计分项目全部结束。
6. **进行决赛。** 使用 `/cc event start <决赛项目>` 或 [决赛命令](#决赛命令)。
7. **导出成绩。** 先执行 `/cc event export` 检查本地文件，再执行 `/cc event export <冠军队伍>` 上传并归档。

连接 cc-web 需要在 Core 的 `config.yml` 中设置 `leaderboard-sync.base-url` 和 `leaderboard-sync.hmac-secret`。密钥至少为 32 个 UTF-8 字节。地址建议使用 HTTPS，受信任内网中的 HTTP 地址还要设置 `leaderboard-sync.allow-insecure-private-http: true`。`leaderboard-sync.enabled` 只控制日常排行榜推送，不影响赛事导入和成绩上传。

### 导入时如何处理旧数据

导入参数可以是 cc-web 生成的完整链接，也可以只填其中的令牌。空队伍不会包含在导入内容中。

| 情况 | 处理方式 |
| --- | --- |
| 首次导入或换到另一届赛事 | 上一届积分失效，轮次清空，队伍整体重建 |
| 再次导入同一届赛事 | 保留积分和已玩轮次，只更新名单与投票池 |

更新同一届赛事时，Core 按羊毛颜色对应队伍。颜色仍在的队伍保留原有积分，并更新队名和色值。新颜色会建立新队伍，消失的颜色会删除队伍，但保留历史积分记录。

启动投票池之外的项目不会被拒绝，Core 只提示管理员在导出前到 cc-web 补充游戏池。赛事归档后不能再启动正式赛程。

### 成绩导出

导出文件位于 `plugins/ChampionshipsCore/state/exports/<赛事标识>-results.json`。导出要求已有赛事、至少完成一轮，且没有正式赛程正在运行。

| 写法 | 结果 |
| --- | --- |
| 不带冠军 | 只生成本地文件，供核对使用 |
| 带冠军，已配置签名密钥 | 生成文件并上传到 cc-web，成功后归档赛事 |
| 带冠军，未配置签名密钥 | 只生成本地文件 |

`--resolution played|force-win` 用来手动指定决赛的结束方式，必须和冠军一起填写。填写的冠军与已记录的决赛胜者不同，又没有提供这个参数时，导出文件会省略决赛结束方式，并在日志中警告。

上传失败时，处理方法取决于原因：

- **网络中断**：本地文件仍在，恢复后重新执行同一条命令。
- **游戏池缺少项目**：在 cc-web 补齐后重新执行。
- **HTTP 409**：cc-web 已经发布该赛事的成绩，重试不能覆盖，需要先在网页端核对。

导出文件包含以下内容，积分均已乘倍率：

| 字段 | 内容 |
| --- | --- |
| `eventId`、`eventSlug`、`championTeamName` | 赛事标识、短名和冠军队伍。预览文件的冠军为 `null` |
| `games` | 实际进行的计分项目，按启动顺序从 1 编号，不含决赛 |
| `teams` | 每支队伍的名次、总分和各项目得分，包含已换下队员取得的分数 |
| `players` | 实际参赛的玩家、最近所属队伍、替补标记和各项目得分 |

正式赛会为没有得分的参赛者写入一条 0 分记录，因此他们也会出现在 `players` 中。记录对象是开赛或结算时在线的队员，手动局和自由游玩不写这类记录。

## 正式赛事命令

| 命令 | 说明 |
| --- | --- |
| `/cc event teams import <链接或令牌> --confirm` | 导入 cc-web 赛事的队伍、成员、游戏池和倍率 |
| `/cc event sync` | 在赛程空闲时，更新当前赛事的名单、替补和投票池，见 [跨主机赛事同步](../04-development/08-data-and-delivery.md#跨主机赛事同步) |
| `/cc event start <游戏> [地图\|auto] [all\|队伍...] [--arena auto\|all\|编号]` | 启动正式赛程 |
| `/cc event stop <游戏>` | 停止正式赛程。已开赛的副本按当前进度结算，未开赛的撤回 |
| `/cc event undo --confirm` | 撤销最近一次正式登记的全部轮次积分，仍在进行时先停止比赛 |
| `/cc event reset --confirm` | 在赛程空闲时重置轮次和游戏顺序。旧积分留在数据库中，但不再计入榜单 |
| `/cc event export [冠军队伍] [--resolution played\|force-win]` | 导出成绩，填写冠军时上传并归档 |

> [!WARNING]
> 某个项目正在进行时，再次执行它的 `/cc event start` 会触发紧急停止。查看进度请用观战菜单，不要重复执行启动命令。

`/cc event stop` 不会撤销已经写入的积分，也不影响手动局和自由游玩。需要退回成绩时，等待停止完成后再执行 `/cc event undo --confirm`。撤销命令只针对最近一次登记，不能指定更早的比赛。

### 双队副本项目的赛程

斗战方框、跑酷追击和激光方盒每场由两支队伍对阵，至少需要两队，最多进行 9 轮。偶数队进行 `min(9, 队数 - 1)` 轮，奇数队进行 `min(9, 队数)` 轮且每轮有一队轮空。每轮需要 `⌊队数 / 2⌋` 个空闲副本。

- **前半程**的对阵在开赛时抽定，轮数为奇数时向上取整。
- **后半程**在每轮结束后按累计胜负重新配对。胜 1 分，平 0.5 分，战绩接近的队伍优先相遇，并尽量避免重复交手。

地图副本不足时，自动选图会拒绝开赛。管理员写明地图名后，同一轮会分批进行，详见 [双队副本比赛](../02-games/02-game-start.md#双队副本比赛)。其他项目的轮次规则见 [游戏接入表](../04-development/06-game-integration.md#游戏接入表)。

### 决赛命令

三项决赛是躲避箭、龙蛋狂欢和硫方足球，命令中的游戏名依次为 `dodgebolt`、`dragoneggcarnival` 和 `sulfursoccer`。

| 命令 | 适用项目 | 说明 |
| --- | --- | --- |
| `/cc finale <游戏> start <场地> [队伍1 队伍2]` | 全部 | 启动正式决赛，省略队伍时取总积分榜前两名 |
| `/cc finale <游戏> start-direct <场地> <队伍1> <队伍2>` | 全部 | 立即开始一场手动决赛，不登记正式赛程 |
| `/cc finale <游戏> cancel` | 全部 | 取消准备阶段，或中止正在进行的正式决赛 |
| `/cc finale <游戏> stop <场地>` | 全部 | 结束场上的决赛，不产生冠军 |
| `/cc finale <游戏> force-win <场地> <队伍>` | 全部 | 判定指定队伍获胜 |
| `/cc finale <游戏> pause <场地>` | 躲避箭、硫方足球 | 暂停比赛 |
| `/cc finale <游戏> resume <场地>` | 躲避箭、硫方足球 | 恢复比赛 |
| `/cc finale <游戏> restart-round <场地>` | 躲避箭、硫方足球 | 重开当前局 |
| `/cc finale dodgebolt eliminate <场地> <玩家>` | 躲避箭 | 淘汰一名在线玩家 |

三项决赛默认要求双方全员在线。只有躲避箭的 `start` 和 `start-direct` 可以加 `--force`，以在线阵容开赛，此时双方仍至少各有一人在线。

躲避箭恢复比赛时，所有存活玩家必须在线，插件会先把他们送回暂停时的位置。硫方足球进入点球大战后不能重开当前局。
