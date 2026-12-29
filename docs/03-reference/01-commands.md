# 命令参考

命令由服务端控制台或具有相应权限的玩家执行。`<参数>` 为必填，`[参数]` 为可选；示例中的队伍、玩家和地图均需先创建。

## 目录

- [权限](#权限)
- [命令约定](#命令约定)
- [玩家命令](#玩家与通用命令)
- [队伍与成员](#队伍与成员管理)
- [管理员操作](#管理员操作)
- [Map Studio](#map-studio)
- [比赛流程](#比赛流程)
- [正式赛事命令](#正式赛事命令)

## 权限

命令按声明的权限检查访问。拥有 `cc.admin` 的管理员也可使用玩家命令。

| 权限 | 可用功能 |
| --- | --- |
| `cc.player` | `/cc spawn`、`vote`、`spectate`、`rank` 等玩家功能 |
| `cc.admin` | 队伍、单局、正式赛事、地图、世界和裁判管理；同时可用玩家功能 |
| `cc.test` | resident Bot 测试队伍重建和管理员手动测试准备；`cc.admin` 可使用这些入口 |
| `cc.test.automation` | 自动化 Core test session、lease、运行和清理；不由 `cc.admin` 继承 |
| `cc.refuge` | 严格观战规则开启时，允许参赛队员以裁判/替补身份观战 |

建议使用权限插件分组：普通选手授予 `cc.player`，赛事管理员授予 `cc.admin`；裁判或替补按需增加 `cc.refuge`。

Core 与 Worker 的 `test.enabled` 分别默认关闭。`cc.test`、`cc.admin` 和 OP 均不能越过开关。测试写入使用当前部署的数据库、Redis、世界和事件日志。涉及重置、名册导入或故障注入的套件只在隔离环境执行。正式 Bot 无需开启测试模式。

## 命令约定

| 任务 | 命令与操作边界 |
| --- | --- |
| 改地图内容 | `/cc map edit` 进入沙盒，保存草稿后再发布。禁止原地修改修订 |
| 扩容专用图 | 控制台先执行 `cc admin map-upgrade --status` 和 `cc admin map-upgrade <目标> --audit`，确认后按目标发布 |
| 升级世界格式 | `/cc map upgrade-world --all --dry-run` 预检，按地图升级独立副本 |
| 刷新正式池 | `/cc admin reload --confirm` 会影响活动赛程。在空闲窗口检查 `FormalMapAudit` 告警 |
| 试赛或正式开赛 | 自动选择要求容量足够。只有管理员显式指定地图可覆盖容量警告，`--force` 仅处理躲避箭到场例外 |
| 管理正式 Bot | 登录 `bot` 使用 [cc-botctl](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor)，不得在正式赛执行测试名册重置 |

- `<参数>` 表示必填参数，`[参数]` 表示可选参数。
- `<队伍>` 使用创建队伍时的内部名称。
- 场地设置、WorldEdit 选区和当前位置相关命令必须由游戏内玩家执行。
- 多数名称匹配区分大小写，推荐队伍名、场地名和蓝图名统一使用小写英文、数字和下划线。
- 输入到中间命令节点时，插件会显示当前节点下的帮助列表，例如 `/cc game start` 或 `/cc event`。

## 玩家与通用命令

| 命令 | 说明 |
| --- | --- |
| `/cc spawn` | 传送回 `lobby.location` |
| `/cc vote [配置名称]` | 打开投票菜单，或在投票开放期间直接投票 |
| `/cc spectate <游戏> <场地> [实例]` | 观战指定游戏；一级补全包含所有已启用游戏（含 Bingo），TNTRun/激光乱斗可在菜单继续选择具体子场地 |
| `/cc spectate leave` | 退出观战并返回大厅，远程 Bingo 同样支持 |
| `/cc rank playerboard` | 查看个人积分榜 |
| `/cc rank teamboard` | 查看队伍积分榜 |
| `/cc rank info` | 查看各游戏的积分权重 |
| `/cc rank recap` | 重看最近一次游戏结算和总榜 |
| `/cc play [join <game>\|leave\|leaderboard]` | 打开自由游玩菜单；`join` 按游戏命令名匹配；`leave` 退出自由游玩匹配、对局或其观战，`leaderboard` 打开排行榜 |
| `/cc party <invite\|accept\|leave\|disband\|info> [玩家]` | 管理自由游玩的临时同行小队 |
| `/cc daily <leave\|stats> [游戏]` | 兼容入口：退出游玩或查看个人统计 |

`/cc vote <配置名称>` 使用 [游戏指南](../02-games/01-games.md) 的“配置名称”一列中的值，匹配不区分大小写，仅接受[投票池](../02-games/05-presentation.md#投票与计分)内的可投游戏。速通猎人和决赛游戏不参与投票。

观战命令使用启用游戏的配置名称，Tab 补全会自动隐藏 `config/games.yml` 中 `games.<PascalCase>.enabled` 为 `false` 的游戏。

`/cc play`、`/cc party`、`/cc daily` 的匹配、小队、统计与排行榜详见 [自由游玩模式](../02-games/04-daily-mode.md)。`/cc play leave` 只适用于自由游玩，不能退出正式赛事或手动开设的对局。比赛观众可以使用独立的 `/cc spectate leave` 结束观战，该命令不允许参赛者退赛。

## 队伍与成员管理

游戏内拥有 `cc.admin` 权限的管理员可直接输入 `/cc team` 打开原生队伍管理界面。界面支持队伍总览、创建与删除、成员在线状态、在线或历史离线成员添加、成员移除，以及将单支/全部队伍传送到管理员当前位置；总览的“快速调队”可先选在线玩家再选目标队伍，已有队伍时经二次确认并以数据库事务原子迁移。以下子命令也可用于控制台和自动化。

### 创建队伍

命令格式：

```text
/cc team add <内部队伍名> <颜色名> <聊天颜色代码>
```

例如：

```text
/cc team add red_rabbits red #ff5555
/cc team add aqua_axolotls light_blue #55ffff
```

第二个参数必须是以下 Minecraft 颜色之一：

```text
white orange magenta light_blue yellow lime pink gray
light_gray cyan purple blue brown green red black
```

第三个参数用于生成队伍彩色名称和消息，示例使用六位 RGB 值。队伍内部名称和颜色名都应保持唯一，否则可能与主计分板队伍冲突。

数据库数字 ID 会自动生成，不需要手工输入。

### 添加队员

```text
/cc team member add <队伍名> <玩家名>
/cc team member delete <队伍名> <玩家名>
```

示例：

```text
/cc team member add red_rabbits Steve
/cc team member add red_rabbits Alex
```

每名玩家只能属于一支队伍，人数受 `team.max-members` 限制。在线成员直接使用 Bukkit/代理提供的 UUID；离线成员的 UUID 由 `identity.mode` 决定：`OFFLINE` 按 Minecraft 的 `OfflinePlayer:<玩家名>` 规则计算，`PROFILE_UUID` 调用 `identity.profile-api-base-url` 的标准档案接口，并要求返回值与登录链路一致。档案缺失、服务异常、响应格式错误或本地身份冲突会终止该次操作并提示管理员。完整边界见 [player-uuid-contract.md](../04-development/04-player-uuid-contract.md)。

### Resident 测试队伍

resident Bot 全部上线后，可用以下命令把 `autobot00`–`autobot63` 重建为 16 支、每支 4 人的正式测试队伍：

```text
/cc team test --confirm
```

该命令会替换当前正式队伍和旧积分，必须确认没有正式比赛占用队伍；随后可以按 `test01`–`test16` 使用普通 `/cc game start` 手动测试。

### 查询、传送和删除

| 命令 | 说明 |
| --- | --- |
| `/cc team list` | 列出全部队伍 |
| `/cc team info <队伍名>` | 查看队伍成员 |
| `/cc team tphere <队伍名>` | 将指定队伍传送到命令执行者的位置 |
| `/cc team tphere all` | 将全部队伍传送到命令执行者的位置 |
| `/cc team delete <队伍名>` | 删除队伍及成员关系 |

正式赛从受理到完成释放都保护所选队伍和成员，含首轮倒计时、轮间等待和暂时离线的队员。不能删除受保护的队伍、增删成员或转队。无关队伍仍可独立管理。正式建队后建议依次执行 `team info`，并让所有成员上线确认队伍颜色、聊天频道和计分板状态。

## 管理员操作

### 比赛启动

速通猎人仅支持[自由游玩](../02-games/04-daily-mode.md#速通猎人日常局)。其余 22 项游戏使用以下格式。

```text
/cc game start <游戏> <地图|auto> [all|队伍...] [--arena auto|all|编号]
/cc event start <游戏> [地图|auto] [all|队伍...] [--arena auto|all|编号]
```

手动局与正式赛都可指定地图和参赛队伍。普通游戏按登记名册开局。躲避箭、龙蛋狂欢和硫方足球按[决赛到场规则](../02-games/02-game-start.md#最终对决)执行。手动双队局按相邻顺序配对，要求偶数队。正式赛允许奇数队轮空。自动选图须满足容量，管理员点名超额图可分批，已占用副本不能抢用。

`--arena auto|all|编号` 的编号从 1 起。王牌竞速等选独立运行副本，预留不会改变编号。TNT 飞跃、烫手鳕鱼、霜冻决斗和激光乱斗选局内分区，整局共用时钟和结算。下表按四区可用、每队四人举例，仍须满足各游戏准入条件。

| 参数 | 登记队数 | 活动分区与席位 |
| --- | --- | --- |
| 省略或 `--arena auto` | 1–4 | 1 区 |
| `--arena auto` | 5–8 | 前两区，8 队 `16+16` |
| `--arena auto` | 9–12 | 前三区，12 队 `16+16+16` |
| `--arena auto` | 13–16 | 全部四区 |
| `--arena all` | 8 | 强制选择全部物理区，逐区校验 |
| `--arena 2,4` | 8 | 只选第 2、4 区，按输入顺序分配 |

`all` 放在队伍位置表示全选队伍。`--arena all` 选中空区会报错。烫手鳕鱼按每盆至少两人收缩追逐范围。`SpectateMenu` 只提供活动分区的传送入口。合成盛宴和人机验证默认按队序各用一间餐厅或一条赛道。点名超额时见[容量例外](../02-games/02-game-start.md#容量告警与点名例外)。

普通正式赛按实际轮次预检并保留名册与运行副本，省略参数时使用 `games.<PascalCase>.formal-maps` 的地图安排和注册队伍。正式决赛默认选总榜前二。管理员不会仅因发出指令就加入参赛名册，观众自行选择比赛。完整示例与分区语义见 [比赛启动指南](../02-games/02-game-start.md)。

### 管理员命令

| 命令 | 说明 |
| --- | --- |
| `/cc game stop <游戏> <场地> <实例> --confirm` | 精确结束一个实例。已开赛则正常结算，未开赛则无分撤回。不会直接取消整项赛程 |
| `/cc game test single start <游戏> <地图> [profile] [difficulty] [remix]` | 创建单局无人测试 session；Bingo TEST 可选 `EASY`、`LITE`、`NORMAL`、`HARD`、`EXTREME` 等难度与 `NONE`、`NETHER` 等变体，其他游戏忽略变体参数 |
| `/cc game test event start <event-profile> [difficulty] [remix]` | 创建 Test Event session；profile 回合可在 YAML 中写 `difficulty`/`remix`，命令参数会覆盖所有回合；远程 Bingo 仍需 Worker 已开启测试入口且自然世界 slot 可用 |
| `/cc game test lease <signed-token\|web>` | 校验单个签名 lease。`web` 仅为当前缺少租约的 Bot 申请签发，整批校验成功后登记 |
| `/cc game test status` | 查看会话、认证名册、临时队伍与轮次状态 |
| `/cc game test --json <操作>` | 自动控制端的[受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)。创建和查询直接返回 JSON。签发、开赛和停止必须携带本次创建的会话 ID |
| `/cc game test run` | 核对全部席位在线后，对已 READY 的单局执行 `GameRunMode.TEST`，对 Test Event 执行隔离的 `GameRunMode.TEST_EVENT`；Event 按 profile 顺序推进轮次 |
| `/cc game test join <队伍编号>` | 准备阶段用管理员当前玩家替换该队一个 Bot 席位 |
| `/cc game test leave` | 准备阶段释放当前管理员占用的测试席位 |
| `/cc game test spectate` | 运行中的测试游戏中，使用统一 `SpectatorManager` 进入旁观；不占用 64 个 roster 席位 |
| `/cc game test spectate leave` | 通过统一旁观释放路径退出测试游戏旁观 |
| `/cc game test stop --confirm` | 撤销租约，停止本会话持有的比赛，等场地恢复和远程交还后清理身份及临时队伍 |
| `/cc admin world border <bingo\|minehunt> <主世界直径> [下界直径] [末地直径] [主世界预生成半径] [下界预生成半径] [末地预生成半径]` | 按格设置后续比赛的边界和预热范围，支持补全。参见[例子与校验](../03-operations/01-configuration-reference.md#世界游戏执行与调参) |
| `/cc admin reload minehunt` | 只重载速通猎人三维度边界和预生成半径，对新比赛与新建世界生效，已开局的比赛继续运行 |
| `/cc admin reload --confirm` | 在空闲时增量重载。活动赛程会停止，数据库、Redis、远程执行及部分并发副本数变化需重启，详见[热重载](../04-development/07-match-lifecycle.md#热重载与卸载) |
| `/cc admin map-upgrade <目标> [--status\|--audit]` | 仅本服管理控制台。`--status` 查状态，`--audit` 在独立世界改建、刷盘和复验，省略标志即发布。单独传标志等于检查全部目标。单图目标 `test_kitchen` 用于第 9 版到第 10 版的外卖抢单调整。见[正式赛九图扩容](../02-games/03-map-editing.md#正式赛九图扩容) |
| `/cc admin set-max-player <数量>` | 修改最大玩家数 |
| `/cc admin mute <玩家> [原因...]` | 永久禁言玩家的公共聊天 |
| `/cc admin tempmute <玩家> <时长> [原因...]` | 限时禁言公共聊天，例如 `30m`、`2h`、`1d`、`1h30m` |
| `/cc admin unmute <玩家>` | 解除公共聊天禁言 |
| `/cc admin sudo <队伍名> <命令...>` | 让一支队伍的在线成员执行命令 |
| `/cc admin sudo all <命令...>` | 让所有在线参赛者执行命令 |
| `/cc admin teleport gameplayers` | 将正在比赛的玩家传送到管理员位置 |
| `/cc admin teleport spectators` | 将观众传送到管理员位置 |
| `/cc admin vote start` | 按 `voting.duration-seconds` 开始投票，默认 90 秒 |
| `/cc admin vote end` | 提前结束投票并公布结果 |
| `/cc admin vote pool` 或 `/cc admin vote pool list` | 查看模式、游戏顺序、可投状态、已进行、地图未发布或容量不足、全局禁用，以及当前赛事的固定决赛 |
| `/cc admin vote pool set <游戏> [游戏...]` | 按输入顺序指定计分游戏，自动去重。例如 `/cc admin vote pool set tntrun laserbox riptide` |
| `/cc admin vote pool add <游戏> [游戏...]` | 在当前有效候选列表末尾追加计分游戏，保存为指定投票池 |
| `/cc admin vote pool remove <游戏> [游戏...]` | 从当前有效候选中移除游戏并撤销相应选票。至少保留一项。从全部模式移除时，将剩余已启用的计分游戏保存为指定投票池 |
| `/cc admin vote pool sync` | 从本地已载入且未归档的 cc-web 赛事恢复投票池，无需重新拉取阵容 |
| `/cc admin vote pool all` | 持续开放全部全局已启用的计分游戏，保留赛事记录与全局开关 |
| `/cc admin world list` | 查看已加载及磁盘上尚未加载的世界 |
| `/cc admin world create <世界> [normal\|nether\|the_end]` | 创建世界，或加载已有世界 |
| `/cc admin world rename <旧世界> <新世界> [normal\|nether\|the_end]` | 重命名独立世界。版本化地图的登记名使用 `/cc map rename` 修改，历史版本保持原样 |
| `/cc admin world delete <世界> confirm` | 永久删除未被地图配置引用的世界 |
| `/cc admin world teleport <世界>` 或 `/cc world tp <世界>` | 按需加载已注册世界，优先使用地图传送点，否则使用世界出生点 |
| `/cc admin world unload <世界>` | 保存并卸载世界，不删除世界文件 |
| `/cc admin visibility [玩家]` | 查看玩家实体显隐状态与原因 |
| `/cc switch <championship\|daily>` | 切换大厅为正式赛事或自由游玩 |

自动化 `/cc game test` 命令和 `--json` 入口都要求 `cc.test.automation`，控制台同样检查该权限，服务器管理员不会因为拥有 `cc.admin` 而获得该入口。`/cc team test` 属于 resident 手动测试准备，使用 `cc.test`，`cc.admin` 可用；普通 `/cc game start` 和 `/cc game stop` 仍使用 `cc.admin`。Core 和 Worker 的 `test.enabled` 默认都是 `false`，生产调试部署需要分别打开。

测试身份通过签名 lease 登记。`/cc game test lease <signed-token>` 接收身份服务按当前 session、generation、用户名和 UUID 签发的短期 token；`/cc game test lease web` 由 Core 用 CORE 密钥向 cc-web 申请缺席 Bot 的当前 UUID 和租约。客户端 ID 和租约服务器名默认均为 `cc-core`，租约密钥由 Core 自动派生。离线签发及旧版覆盖见[签名密钥](../03-operations/01-configuration-reference.md#签名密钥)。命令受理后等待签发完成，不能用旧会话的成功回执继续。Core 会将 lease 与 Paper 实际观察到的 UUID、AuthMe 登录和 AuthProxy profile 一起核对，不接受裸 UUID 或客户端自报 UUID。

`plugins/ChampionshipsCore/state/test/lease-nonces.tsv` 保存已消费 nonce，同目录的 `identity-reservations.tsv` 保存测试名称和历史 UUID。两份文件属于测试身份状态，重启、重载和 stop 都会保留。准备阶段 Bot 掉线会撤销 READY，重新连接必须再次通过 AuthMe；开发者归还席位后须补签该 Bot 的租约并重新登录。开赛后名册冻结。

测试会话使用 transient 队伍和独立 ownership，但数据库、Redis namespace、世界、测试结果、Rank 和事件写入当前部署的数据域。测试积分按测试会话 UUID 单独标记，不参与正式排名、撤销与归档。生产调试开启时，管理员必须把测试 Bot、地图、调试时间窗和正式赛程资源冲突纳入排班；Core 会话结束仍由统一释放流程清理身份和临时队伍。远程 Bingo 的 `stop --confirm` 会等待 Worker `RELEASED`。清理失败时原会话保留所有权，排障后只对该会话重试。已被撤销且仍在转服途中的 Bot 到达后直接断开。Worker 同时只提供一组三维度世界，上一场未交还时无法复用。

主大厅和执行端管理的 Bingo、速通猎人世界受保护。删除必须显式附加 `confirm`，且不能删除地图引用的世界。重命名未加载世界时需给出原环境，世界名只允许字母、数字、下划线和连字符。`create` 默认使用 `normal` 环境。两款生存游戏由执行端自动创建原版地形。

`world delete` 的世界名 Tab 补全会展示所有已加载或已存储世界，包含受保护世界；实际执行删除时仍会拒绝主大厅、托管世界以及被地图配置引用的世界。

禁言命令需要 `cc.admin`，支持控制台和离线玩家。时长支持 `s/m/h/d/w` 及组合写法，到期自动恢复公共聊天；后一次禁言覆盖先前记录。记录按 UUID 保存在 Core 的 `cc_public_chat_mutes` 表，重启与配置重载后继续生效，离线期间仍计时。Core 会拦截本服公共聊天以及收到的该玩家跨服公共聊天；`/teammsg` 队伍聊天不受影响。

## Map Studio

整组命令要求 `cc.admin`。下表的“玩家”要求在线玩家，“编辑者”还需持有当前编辑会话，“均可”包括控制台。游戏使用[命令名](../02-games/01-games.md)，地图使用登记名。例如命令参数 `riptide` 对应 `config/gui.yml` 的 `map-editor.games.RiptideRush`。建图流程与按键见 [Map Studio 指南](../02-games/03-map-editing.md)。命令用法与反馈由 `config/message.yml` 的 `studio.command`、`studio.session` 和 `studio.template` 管理。

| 命令 | 执行者 | 行为 |
| --- | --- | --- |
| `/cc map` | 玩家 | 显示 20 游戏 Studio Hub。正在编辑时重新打开当前检查器 |
| `/cc map edit <游戏> [地图]` | 玩家 | 省略地图打开该游戏列表，指定地图直接进入，优先恢复草稿 |
| `/cc map create <游戏> <地图> [--clone <源地图> \| --from-world <世界目录>]` | 均可 | 只接受新名称。玩家自动进入。空白本地图首次打开生成 5×1×5 平台。可选来源二选一，克隆同游戏已保存草稿或当前版，或从未加载的独立维度复制地形 |
| `/cc map save` 或 `/cc map draft save` | 编辑者 | 保存当前草稿，继续编辑 |
| `/cc map publish [--stay]` | 编辑者 | 有需要时先同步生成副本，完整校验后发布。默认成功后退出，`--stay` 留场 |
| `/cc map exit` | 编辑者 | 保存草稿并退出，恢复原状态 |
| `/cc map tool` | 编辑者 | 向空槽补发缺失的工作室指南针，本地沙盒另补木斧 |
| `/cc map discard` | 编辑者 | 放弃当前编辑并退出。本地模板同时删除已保存草稿，命令直接生效 |
| `/cc map discard <游戏> <地图>` 或 `/cc map draft discard <游戏> <地图>` | 均可 | 删除指定本地草稿。本人正在编辑时一并退出，不能夺取他人的锁。未首次发布时会尝试移除登记 |
| `/cc map upgrade-world <游戏> <地图> [--dry-run]` | 均可 | 比对布局、DataVersion 范围与 Paper 版本。试运行只报告 `UP_TO_DATE` 或 `NEEDS_UPGRADE`。升级成功后发布新修订 |
| `/cc map upgrade-world --all [--dry-run]` | 均可 | 按顺序检查或升级全部已发布本地模板，含教学图。操作前处理草稿、编辑和挂载占用，详见[升级流程](../03-operations/01-deployment-and-migration.md#升级-paper-世界) |
| `/cc map rollback <游戏> <地图>` | 均可 | 无人编辑时交换当前与上一发布版，恢复对应世界、配置和资产，保留独立草稿 |
| `/cc map import <游戏> <地图> <世界目录>` | 均可 | 复制未加载且空闲的维度到新图或无人编辑的已有图草稿，会替换草稿地形。导入后另用 `edit` 复核并发布 |
| `/cc map rename <游戏> <旧名> <新名>` | 均可 | 按[改名契约](../04-development/05-world-templates-and-virtualization.md#地图重命名契约)迁移登记、资产及历史记录。要求无编辑占用、地图空闲且该游戏没有运行中的正式赛 |

`/cc map save` 与 `/cc map publish` 都按[统一坐标格式](../03-operations/01-configuration-reference.md)写入单点和点位列表。

工作室命令适用于 20 个模板游戏。Bingo 和速通猎人在 `config/games.yml` 中配置，使用[世界管理命令](../03-operations/01-configuration-reference.md#世界游戏执行与调参)调整边界和预生成范围。

### 世界升级示例

管理员可在游戏内或控制台执行。先运行 `/cc map upgrade-world --all --dry-run`，再对目标图执行 `/cc map upgrade-world <游戏> <地图> --dry-run`。`--dry-run` 只能放在末尾。确认需要升级且没有草稿、编辑和运行占用后，去掉该参数。`--all` 与单图参数互斥，Bingo 和速通猎人均不参加。

升级按地图串行执行，完成后再次试运行并核对新修订。世界落后时运行副本自动禁用区域硬链接。需要恢复内容时使用 `/cc map rollback <游戏> <地图>`，详见[验收与回滚](../03-operations/01-deployment-and-migration.md#升级-paper-世界)。

### 匹配赛建蓝图

`/cc map blueprints` 与 `/cc map blueprint` 等价。`audit` 和 `preview` 均可由控制台执行，前者另写 `state/audits/buildmart/latest.json`，后者只向执行者展示。省略地图时按名称忽略大小写排序，取第一张登记图。

| 命令 | 用途 |
| --- | --- |
| `/cc map blueprints create <蓝图名> [星级]` | 玩家用 WorldEdit 选取建筑后导出。省略星级自动评定，可指定 1–5 |
| `/cc map blueprints audit <蓝图名> [地图]` 或 `/cc map blueprints preview <蓝图名> [地图]` | 检查单张蓝图，可指定材料清单所属地图 |
| `/cc map blueprints audit all [地图] [页码]` 或 `/cc map blueprints preview all [地图] [页码]` | 检查全部，页码从 1 开始，每页 10 项，可省略地图直接填页码 |

在[小建筑工作台](../02-games/03-map-editing.md#匹配赛建蓝图)内，`/cc map save` 提交小建筑，菜单的取消按钮仅取消施工。`/cc map exit` 会取消施工、保存地图草稿并退出工作室。

## 比赛流程

### 手动测试赛

手动模式适合验图和单场测试。

1. 确认参赛名册有效。普通项目按登记人数校验，最终对决按到场规则另行核对。
2. 确认地图有可用的发布版，所需副本空闲、没有准备任务或赛程预留，队伍和成员没有其他占用。
3. 用 `/cc game start ...` 启动。等比赛可观战后，让观众执行 `/cc spectate <游戏> <场地> [实例]`，或打开 `/cc spectate` 菜单选择。
4. 检查倒计时、出生位置、物品和效果、计时、胜负与局内计分。
5. 结束后确认玩家回大厅、场地恢复可用。手动局不写正式榜。

精确结束某局用 `/cc game stop <游戏> <场地> <实例> --confirm`，使用补全显示的实例标识。本地按从 1 开始的运行副本号，远程按比赛 UUID 前八个字符。同一实例内的分区共享结束流程，分区号不能用作独立的实例号。正式赛整体停赛另用 `/cc event stop <游戏>`。

World Worker 管理员可执行 `/cc game stop bingo --confirm` 或 `/cc game stop minehunt --confirm` 指定槽。两场同时运行时，控制台或无场次归属的管理员必须指定槽。运行中的 Bingo 按当前进度结算，准备中取消。收到结束消息后还要等待清理和交还，连续正式轮次由 Core 接续。排查第二局无法进入的情况见[交还与回程](../01-getting-started/02-world-remote-architecture.md#交还与回程)。

同一支队伍或玩家不能同时进入多个场地。如果开始命令没有生效，应优先检查场地状态、队伍名称、队伍是否已在其他游戏中，以及地图必需点位是否完整。

### 正式赛事建议流程

在 Core 的 `config.yml` 中将 `leaderboard-sync.base-url` 设为 Core 可达的 cc-web 地址。推荐使用 HTTPS。Docker 或 WireGuard 等受信任内网若使用非回环 HTTP，须显式设置 `leaderboard-sync.allow-insecure-private-http: true`。令牌导入、同步当前阵容和上传成绩均需在 `leaderboard-sync.hmac-secret` 填写至少 32 个 UTF-8 字节的 CORE 密钥，客户端 ID 固定为 `cc-core`。`leaderboard-sync.enabled` 只控制 DAILY 榜单发布。Core 只访问配置的地址，网页公开域名可与该地址不同。导入可使用路径为 `/api/internal/championships/team-import/<令牌>` 的完整 HTTP(S) 链接或 40 至 80 位令牌（英文字母、数字、下划线和连字符），链接不能带查询串或片段。

1. 准备一份比赛就绪的赛事配置，包含固定羊毛色队伍、注册玩家、无序计分游戏池、轮次倍率（数量即计分轮数，须在 1 到游戏池计分游戏数之间，按轮次序号取用，不绑定具体游戏）和最多一个决赛游戏（无倍率），并获取 Core 导入链接。没有成员的队伍不会出现在导入数据中。
2. 执行 `/cc event teams import <赛事配置链接或令牌> --confirm` 导入阵容。导入只是辅助操作，不限制后续开赛：赛事 ID 与当前已保存赛事不同（或首次导入）时，在同一事务内结束上一届有效积分、清除轮次并整体重建队伍；同一赛事重复导入更新阵容和投票池，保留全部积分和游戏顺序，队伍按固定羊毛色保留原 ID 并原地更新队名与色值，新颜色新增，消失的颜色删除（其积分记录保留并写日志）。完成提示会说明积分是保留还是重置，并列出同步的投票池与固定决赛。已载入且未归档的赛事可在赛程空闲时执行 `/cc event sync`，使用 HMAC 获取同届最新名单和替补，保留积分及轮次。
3. `/cc admin vote start` 开放下一项目投票；玩家使用 `/cc vote` 投票，随后 `/cc admin vote end` 公布结果。
4. 管理员执行 `/cc event start <游戏>` 启动正式赛程；未导入赛事时直接使用服务器现有队伍，已导入赛事时不在游戏池中的项目也会正常启动，仅向管理员提示导出前在网页补充游戏池；只有已归档赛事拒绝开赛，需先导入下一届。比赛顺序按实际启动顺序决定。Tab 补全会列出全部已启用且支持赛事的游戏，无需先导入赛事。`riptide`、`frostbite-showdown`、`frostbite-conquest` 和 `laserbox` 均支持此入口；`sulfursoccer` 等决赛游戏沿用总榜前二的决赛流程，也可使用 `/cc finale <游戏> start <场地>` 指定场地。
5. 普通正式赛首轮的计分登记与 10 秒倒计时并行，两者都完成才开局。轮末收齐各副本结果后展示 200 tick，再等全部副本恢复。下一轮默认倒计时 5 秒，准备完成才再次入场。没有介绍和独立准备计时的本地场次默认留出 12 秒准备，再进行 5 秒开赛倒计时。
6. 全部轮次结束后检查选手与观众退场、场地恢复和赛程释放。普通正式局等待成绩写入后，用 `/cc rank playerboard` 与 `/cc rank teamboard` 核对个人和团队榜。
7. 全部项目结算且无正式赛程运行后，执行 `/cc event export [冠军队伍]`。JSON 写入 `plugins/ChampionshipsCore/state/exports/<赛事标识>-results.json`。未填写冠军时仅生成本地预览，不上传、不归档。指定冠军且配置了 HMAC 凭据时自动上传，成功后归档当前赛事。上传失败会提示本地路径和原因，恢复连接后可重新执行 `/cc event export <冠军队伍>` 安全重试。没有凭据时只保存本地文件。

正式赛结算时，除得分玩家外，开赛或结算时在线的参赛队员也会写入 0 分参赛记录，导出据此反映实际上场的玩家；日常和普通比赛不写 0 分记录。导出文件结构：

| 字段 | 内容 |
| --- | --- |
| `eventId`、`eventSlug`、`championTeamName` | 赛事标识与指定冠军（可为 `null`） |
| `games` | 实际启动的计分游戏 `{gameKey, sortOrder}`，按启动顺序连续编号为 1..n，不含决赛 |
| `teams` | 全部当前正式队伍的 `name`、`rank`、`totalScore` 和每个已启动游戏的 `gameScores`（未得分为 0）。队伍积分汇总所有归属该队的有效记录，包括已被换下的队员；游戏在导入游戏池中时附带 `variantKey`，否则省略 |
| `players` | 至少有一条有效记录（含 0 分）的玩家，而非当前名单。`teamName` 取其最近一场所属队伍，`isSubstitute` 仅在仍属该队时沿用替补标记，`gameScores` 只列其实际参加的游戏 |

`gameKey` 为固定游戏键，积分为已加权值。记录的队伍 ID 已不存在时按队名匹配，仍无法匹配的记录跳过并写日志。上传时游戏版本由网页按赛事游戏池选择；游戏池有误时可在网页修正后重新上传同一文件。

## 正式赛事命令

| 命令 | 行为 |
| --- | --- |
| `/cc event teams import <赛事配置链接或令牌> --confirm` | 校验并导入比赛就绪的赛事游戏池、轮次倍率、固定羊毛色队伍和注册玩家；新赛事在同一数据库事务内使旧有效积分失效并清除轮次和队伍，同一赛事更新阵容和投票池并保留积分与游戏顺序 |
| `/cc event sync` | 赛程空闲时通过[签名接口](../04-development/08-data-and-delivery.md#跨主机赛事同步)同步当前未归档赛事的阵容、替补和投票池，保留积分和比赛顺序 |
| `/cc event start <游戏> [地图\|auto] [all\|队伍...] [--arena auto\|all\|编号]` | 启动正式赛程，不受导入游戏池限制；同一项目运行中再次执行会紧急停止 |
| `/cc event export [冠军队伍]` | 导出实际启动的游戏顺序、团队/个人逐游戏积分与 UUID；无冠军时只预览，指定冠军并配置凭据时上传并归档。文件位于 `plugins/ChampionshipsCore/state/exports/<赛事标识>-results.json` |
| `/cc finale dragoneggcarnival start <场地> [队伍1 队伍2]` | 在指定场地启动龙蛋狂欢决赛；未指定队伍时按总榜选择前二 |
| `/cc finale dodgebolt start <场地> [队伍1 队伍2] [--force]` | 在指定场地启动躲避箭决赛；未指定队伍时按总榜选择前二，`--force` 仅用在线子阵容，双方至少各一人在线 |
| `/cc finale sulfursoccer start <场地> [队伍1 队伍2]` | 启动硫方足球决赛；未指定队伍时按总榜选择前二 |
| `/cc finale <游戏> cancel` | 取消决赛准备，或强制结束正在进行的正式决赛 |
| `/cc event stop <游戏>` | 停止目标正式赛，已开赛的局进入结算，未开始的局中止。不会撤销历史成绩，也不停止手动局和 DAILY |
| `/cc event reset --confirm` | 空闲时重置正式比赛轮次和游戏顺序。旧登记的积分保留在数据库，不再进入新榜或归档 |
| `/cc event undo --confirm` | 停止最近登记的正式比赛并撤销该次登记下全部轮次成绩，等待场地释放和数据库提交后反馈结果 |

速通猎人仅参加自由游玩。斗战方框、跑酷追击和激光方盒的正式赛至少两队，正常并发每轮需要 ⌊队数 / 2⌋ 个空闲副本，最多九轮对阵。管理员明确点名容量不足的图时可分批执行。详见[双队副本比赛](../02-games/02-game-start.md#双队副本比赛)。三种 1v1 匹配项目的前半程使用随机后的循环赛抽签，轮数为总轮数向上取整的一半；从下一轮开始，每轮结束后按截至上一轮的累计胜负（胜 1 分、平 0.5 分）重新生成强强、弱弱配对，并通过历史对手记录避免重复交手。去到另一边按选定的地图序列开赛。其他规则见[逐游戏轮次表](../04-development/06-game-integration.md#游戏接入表)。
