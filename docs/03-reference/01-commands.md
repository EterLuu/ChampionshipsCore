# 命令参考

本文档整理了 ChampionshipsCore 的全部玩家命令、队伍管理命令、管理员命令、Map Studio 命令与正式赛事命令。命令可由服务端控制台或具备相应权限的玩家执行；语法中 `<参数>` 表示必填项，`[参数]` 表示可选项，示例中的队伍、玩家和地图均须提前存在。

## 权限说明

系统按声明的权限节点检查命令访问。持有 `cc.admin` 的管理员自动具备全部玩家命令权限，无需额外授予 `cc.player`。

| 权限节点 | 用途与适用范围 |
| --- | --- |
| `cc.player` | `/cc spawn`、`vote`、`spectate`、`rank`、`play`、`party` 等常规玩家功能 |
| `cc.admin` | 队伍管理、单局测试、正式赛程、Map Studio、世界管理、禁言与裁判操作（含全部玩家功能） |
| `cc.test` | 常驻 Bot 测试队伍重建（`/cc team test`）与管理员手工测试准备，`cc.admin` 可用 |
| `cc.test.automation` | 自动化测试会话、租约登记、运行与 `--json` 控制入口，不随 `cc.admin` 继承，控制台也须具备 |
| `cc.refuge` | 开启严格观战规则时，允许参赛队员以裁判或替补身份观战 |

建议在权限插件中按职责分组：普通选手授予 `cc.player`，赛事管理员授予 `cc.admin`，需要观战的裁判或替补再单独补充 `cc.refuge`。

Core 与 World Worker 的 `test.enabled` 默认均为 `false`，任何权限节点（包括 `cc.test`、`cc.admin` 和 OP）都不能绕过该开关。自动化测试写入使用当前部署的数据库、Redis、世界和事件日志，因此涉及重置、名册导入或故障注入的测试套件只应在隔离环境执行；正式 Bot 参赛不需要开启测试模式。

## 常见命令约定

在操作地图、世界和赛程前，先明确各类变更对应的唯一受管入口：

| 任务 | 正确入口与操作边界 |
| --- | --- |
| 修改地图内容 | 通过 `/cc map edit` 进入独立沙盒，保存草稿后再发布，严禁直接修改已发布修订目录 |
| 批量扩容专用图 | 在 Core 控制台依次执行 `cc admin map-upgrade --status` 和 `cc admin map-upgrade <目标> --audit`，确认无误后发布 |
| 升级世界格式 | 先运行 `/cc map upgrade-world --all --dry-run` 预检，再按地图串行升级为新修订 |
| 重载配置与检查池 | `/cc admin reload --confirm` 会停止活动赛程，请在空闲窗口执行并核对 `FormalMapAudit` 告警 |
| 启动试赛或正式赛 | 自动选图要求地图容量满足本轮人数；仅管理员显式点名地图可覆盖容量告警，`--force` 只用于躲避箭到场例外 |
| 管理正式 Bot | 在 `bot` 使用 [cc-botctl](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor)，严禁在正式赛期间重置测试名册 |

日常输入时注意以下细节：

- `<队伍>` 使用建队时的内部名称；大多数名称匹配区分大小写，建议队伍名、地图名和蓝图名统一使用小写英文字母、数字和下划线。含空格的参数请用英文双引号包裹。
- 涉及坐标采点、角色朝向或 WorldEdit 选区的命令必须在游戏内由玩家执行，无法在控制台运行。
- 输入到任意中间命令节点（例如 `/cc game start` 或 `/cc event`）时，插件会自动输出当前节点下的用法说明。

## 玩家与通用命令

| 命令 | 说明 |
| --- | --- |
| `/cc spawn` | 传送回大厅位置 `lobby.location` |
| `/cc vote [配置名称]` | 打开投票菜单，或在投票开放期间直接为指定游戏投票 |
| `/cc spectate <游戏> <场地> [实例]` | 观战指定游戏；一级补全覆盖全部已启用游戏（含 Bingo），TNT 飞跃与激光乱斗可在菜单内继续选择具体分区 |
| `/cc spectate leave` | 退出观战并返回大厅，远程 Bingo 同样支持 |
| `/cc rank playerboard` | 查看个人前 10 名总积分榜 |
| `/cc rank teamboard` | 查看队伍总积分榜 |
| `/cc rank info` | 查看各游戏的动态归一化积分权重 |
| `/cc rank recap` | 重新查看最近一次结算与总榜 |
| `/cc play [join <game>\|leave\|leaderboard]` | 打开自由游玩菜单；`join` 按游戏命令名排队，`leave` 退出自由游玩匹配、对局或观战，`leaderboard` 打开日常排行榜 |
| `/cc party <invite\|accept\|leave\|disband\|info> [玩家]` | 管理自由游玩模式的临时同行小队 |
| `/cc daily <leave\|stats> [游戏]` | 兼容入口：退出自由游玩对局或查看个人日常统计 |

使用 `/cc vote <配置名称>` 时，参数对应 [游戏指南](../02-games/01-games.md) 第三列的配置名称，匹配不区分大小写，且只接受当前 [投票池](../02-games/05-presentation.md#投票与计分) 内尚未进行的计分项目（速通猎人和决赛项目不参与投票）。

`/cc spectate` 的游戏参数同样使用配置名称，Tab 补全会自动隐藏 `config/games.yml` 中 `games.<PascalCase>.enabled` 为 `false` 的项目。

关于自由游玩的匹配、小队、战绩与排行榜机制，详见 [自由游玩模式](../02-games/04-daily-mode.md)。需要注意的是，`/cc play leave` 只能退出自由游玩，不能退出正式赛事或手动测试赛；比赛观众退出观战统一使用 `/cc spectate leave`，参赛选手不能借此退赛。

## 队伍与成员管理

游戏内持有 `cc.admin` 权限的管理员可直接输入 `/cc team` 打开图形界面，完成队伍总览、建队、删队、查看成员在线状态、增删在线或历史离线成员以及批量传送。总览中的“快速调队”支持先选在线玩家再选目标队伍；若玩家已在其他队伍中，经二次确认后会在同一数据库事务内原子迁移，保留替补标记。以下子命令同样适用于控制台和自动化脚本。

### 创建队伍与增删成员

建队与成员管理语法如下：

```text
/cc team add <内部队伍名> <颜色名> <聊天颜色代码>
/cc team member add <队伍名> <玩家名>
/cc team member delete <队伍名> <玩家名>
```

示例：

```text
/cc team add red_rabbits red #ff5555
/cc team add aqua_axolotls light_blue #55ffff
/cc team member add red_rabbits Steve
/cc team member add red_rabbits Alex
```

建队时第二个参数必须是以下 16 种标准 Minecraft 羊毛颜色之一，第三个参数填写六位十六进制 RGB 颜色代码用于聊天和队伍显示。队伍内部名称和颜色名均应保持唯一，避免与计分板队伍冲突；数据库数字 ID 由系统自动生成，无需手动指定。

```text
white orange magenta light_blue yellow lime pink gray
light_gray cyan purple blue brown green red black
```

每名玩家只能加入一支队伍，单队人数受 `team.max-members` 限制。添加在线成员时，Core 直接使用 Bukkit 或代理提供的 UUID；添加离线成员时，UUID 解析方式由 `identity.mode` 决定：

- `OFFLINE` 模式按 Minecraft 离线规则计算 `OfflinePlayer:<玩家名>` 的 UUID。
- `PROFILE_UUID` 模式请求 `identity.profile-api-base-url` 对应的档案接口，且要求返回值与玩家登录链路一致。若档案不存在、服务不可达、返回格式异常或存在同名异 UUID 冲突，操作会直接报错终止，绝不静默回退到离线 UUID。完整规则见 [玩家身份、登录链路与 UUID 契约](../04-development/04-player-uuid-contract.md)。

### 测试队伍重建与常规查询

在隔离测试环境中，当常驻测试 Bot 全部上线后，可执行以下命令将 `autobot00` 至 `autobot63` 重建为 16 支、每支 4 人的测试队伍（`test01` 至 `test16`）：

```text
/cc team test --confirm
```

该命令会替换当前全部正式队伍并清空旧积分，因此只能在没有正式赛占用的测试环境中执行；建队完成后即可按 `test01` 至 `test16` 使用普通 `/cc game start` 发起单局测试。

| 命令 | 说明 |
| --- | --- |
| `/cc team list` | 列出全部正式队伍 |
| `/cc team info <队伍名>` | 查看指定队伍的成员名单 |
| `/cc team tphere <队伍名>` | 将指定队伍的全部在线成员传送到管理员所在位置 |
| `/cc team tphere all` | 将全部队伍的在线成员传送到管理员所在位置 |
| `/cc team delete <队伍名>` | 删除指定队伍及其成员关系 |

正式赛从受理开始直至整场释放（含首轮倒计时、轮间等待和成员暂时离线期间），所有参赛队伍及成员都会处于受保护状态，禁止删除队伍、增删成员或跨队迁移；未参与当前赛程的队伍不受影响。正式建队后建议用 `/cc team info` 核对名单，并让队员上线确认队色、聊天频道与侧栏显示。

## 管理员操作

### 比赛启动命令

速通猎人仅通过 [自由游玩](../02-games/04-daily-mode.md#速通猎人日常局) 启动，其余 22 项游戏均使用以下统一入口（完整示例与边界见 [比赛启动指南](../02-games/02-game-start.md)）：

```text
/cc game start <游戏> <地图|auto> [all|队伍...] [--arena auto|all|编号]
/cc event start <游戏> [地图|auto] [all|队伍...] [--arena auto|all|编号]
```

手动测试赛与正式赛都可以显式指定地图和参赛队伍，具体准入规则如下：

- 普通项目按登记名册开局；躲避箭、龙蛋狂欢和硫方足球按 [最终对决规则](../02-games/02-game-start.md#最终对决) 校验到场人数。
- 手动双队副本局按输入顺序两两配对，要求队伍数为偶数；正式赛允许奇数队参赛（每轮安排一队轮空）。
- 自动选图（`auto` 或省略地图）要求地图容量满足当前全部参赛人数；只有管理员显式点名具体地图时才允许覆盖容量警告分批执行，但已经被其他比赛占用的副本不能抢用。
- `--arena` 编号一律从 1 开始：王牌竞速、斗战方框等独立副本类游戏用它选择物理副本（预留不改变编号）；TNT 飞跃、烫手鳕鱼、霜冻决斗和激光乱斗用它选择单局内的物理分区（全分区共用时钟、成绩与结算）。

下表以四区可用、每队 4 人的典型网格地图为例说明 `--arena` 的分区选择结果（实际仍须满足各游戏的准入人数条件）：

| 参数 | 登记队数 | 启用的活动分区与席位分配 |
| --- | --- | --- |
| 省略或 `--arena auto` | 1 至 4 | 启用第 1 区 |
| `--arena auto` | 5 至 8 | 启用前 2 区（8 队按 16+16 分配） |
| `--arena auto` | 9 至 12 | 启用前 3 区（12 队按 16+16+16 分配） |
| `--arena auto` | 13 至 16 | 启用全部 4 区 |
| `--arena all` | 8 | 强制选中全部 4 个物理区并逐区校验，若存在无出生点的空区则报错 |
| `--arena 2,4` | 8 | 仅启用第 2 区和第 4 区，并严格按输入顺序分配 |

队伍参数位置填写 `all` 表示全选当前正式队伍。烫手鳕鱼在缩放后还会确保每个启用盆内至少有 2 名玩家，避免出现无人可追的空盆；`SpectateMenu` 只展示本次实际启用的分区入口。合成盛宴与人机验证默认按队伍顺序一队分配一间餐厅或一条赛道，管理员点名超额地图时的处理见 [容量告警与点名例外](../02-games/02-game-start.md#容量告警与点名例外)。

正式赛省略地图和队伍参数时，自动读取 `games.<PascalCase>.formal-maps` 的配置地图池与全部注册队伍；正式决赛默认选取总积分榜前两名。发出开局命令的管理员不会自动进入参赛名册，如需观战可自行使用 `/cc spectate`。

### 常用管理、测试、投票池与世界命令

| 命令 | 说明 |
| --- | --- |
| `/cc game stop <游戏> <场地> <实例> --confirm` | 精确结束单个运行实例：已开赛按当前进度结算，未开赛无分撤回，不影响同赛程其他实例 |
| `/cc game test single start <游戏> <地图> [profile] [difficulty] [remix]` | 创建单局无人测试会话；Bingo 可选难度（如 `EASY`、`LITE`、`NORMAL`、`HARD`、`EXTREME`）与奇遇（如 `NONE`、`NETHER`），其余游戏忽略变体参数 |
| `/cc game test event start <event-profile> [difficulty] [remix]` | 按测试赛程 YAML 创建多轮测试会话；命令行传入的难度或奇遇会覆盖全部轮次（远程 Bingo 需 Worker 开启测试入口且世界槽空闲） |
| `/cc game test lease <signed-token\|web>` | 校验并登记单个签名测试租约；传 `web` 时由 Core 用 CORE 密钥向 cc-web 为当前缺席测试 Bot 批量申请并登记租约 |
| `/cc game test status` | 查看当前测试会话、认证名册、临时队伍与轮次状态 |
| `/cc game test --json <操作>` | 自动化控制端专用的 [受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)；创建与查询直接返回 JSON，签发、开赛和停止须携带本次会话 ID |
| `/cc game test run` | 核对全部测试席位在线就绪后，以 `GameRunMode.TEST` 启动单局或以隔离的 `GameRunMode.TEST_EVENT` 按序推进测试赛程 |
| `/cc game test join <队伍编号>` | 准备阶段让管理员替补进指定测试队（替换该队一个 Bot 席位） |
| `/cc game test leave` | 准备阶段归还管理员当前占用的测试席位 |
| `/cc game test spectate [leave]` | 通过统一 `SpectatorManager` 观战运行中的测试赛或退出观战，不占用 64 个参赛席位 |
| `/cc game test stop --confirm` | 撤销租约、停止本会话持有的比赛，等待场地恢复和远程世界交还后清理临时身份与队伍 |
| `/cc admin world border <bingo\|minehunt> <主世界直径> [下界直径] [末地直径] [主世界预生成半径] [下界预生成半径] [末地预生成半径]` | 按格设置后续世界游戏的三维度边界与预热半径，支持 Tab 补全，详见 [世界游戏执行与调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参) |
| `/cc admin reload minehunt` | 仅重载速通猎人的三维度边界与预生成半径，对新比赛与新建世界生效，不影响正在进行的对局 |
| `/cc admin reload --confirm` | 在空闲窗口增量重载配置并停止活动赛程；数据库连接、Redis、远程执行开关及部分并发副本数变更仍需重启，见 [热重载与卸载](../04-development/07-match-lifecycle.md#热重载与卸载) |
| `/cc admin map-upgrade <目标> [--status\|--audit]` | Core 控制台专用批量扩容命令：`--status` 查看状态，`--audit` 在独立世界改建刷盘并复验，省略标志即发布；单传标志表示检查全部目标，单图目标 `test_kitchen` 专用于外卖抢单调整，见 [正式赛九图扩容](../02-games/03-map-editing.md#正式赛九图扩容) |
| `/cc admin set-max-player <数量>` | 动态调整服务器最大在线人数上限 |
| `/cc admin mute <玩家> [原因...]` | 永久禁言玩家的公共聊天 |
| `/cc admin tempmute <玩家> <时长> [原因...]` | 限时禁言公共聊天，时长支持 `s`、`m`、`h`、`d`、`w` 及组合写法（如 `30m`、`2h`、`1d`、`1h30m`） |
| `/cc admin unmute <玩家>` | 解除玩家的公共聊天禁言 |
| `/cc admin sudo <队伍名\|all> <命令...>` | 让指定队伍或全部在线参赛者执行命令 |
| `/cc admin teleport <gameplayers\|spectators>` | 将全部在赛选手或全部观众传送到管理员所在位置 |
| `/cc admin vote start` | 按 `voting.duration-seconds`（默认 90 秒）开启正式投票 |
| `/cc admin vote end` | 提前结束投票并公布结果 |
| `/cc admin vote pool [list]` | 查看投票池模式、项目顺序、可投状态、已玩标记、地图容量问题、全局禁用状态及当前赛事的固定决赛 |
| `/cc admin vote pool set <游戏> [游戏...]` | 按输入顺序设置计分投票池并自动去重（例如 `/cc admin vote pool set tntrun laserbox riptide`） |
| `/cc admin vote pool add <游戏> [游戏...]` | 在当前候选池末尾追加计分游戏，并切换为指定投票池模式 |
| `/cc admin vote pool remove <游戏> [游戏...]` | 从当前候选池移除游戏并撤销相关选票（至少保留 1 项；从全开放模式移除时会自动保存剩余启用项目为指定池） |
| `/cc admin vote pool sync` | 从本地已载入且未归档的 cc-web 赛事恢复投票池，不重新拉取队员名单 |
| `/cc admin vote pool all` | 持续开放全部全局已启用的计分项目，同时保留赛事记录与全局开关 |
| `/cc admin world list` | 列出所有已加载世界及磁盘上未加载的世界目录 |
| `/cc admin world create <世界> [normal\|nether\|the_end]` | 创建新世界或加载磁盘上已有世界（默认 `normal` 环境） |
| `/cc admin world rename <旧世界> <新世界> [normal\|nether\|the_end]` | 重命名独立世界（未加载世界须指定原环境）；模板地图的注册名请使用 `/cc map rename` |
| `/cc admin world delete <世界> confirm` | 永久删除未被地图引用的独立世界 |
| `/cc admin world teleport <世界>` | 按需加载并传送到已注册世界（优先使用地图传送点，否则取世界出生点；可用 `/cc world tp <世界>` 简写） |
| `/cc admin world unload <世界>` | 保存并卸载世界，保留磁盘文件 |
| `/cc admin visibility [玩家]` | 查看玩家当前的实体显隐状态与离场原因 |
| `/cc switch <championship\|daily>` | 在正式赛事与自由游玩大厅模式之间切换 |

以下是使用测试会话、世界管理和公共禁言时需要特别留意的运行边界：

- **测试权限与租约核验**：`/cc game test` 与 `--json` 控制入口统一要求 `cc.test.automation`（控制台同样核验），不随 `cc.admin` 自动授予；`/cc team test` 归 `cc.test`（`cc.admin` 可用）。测试身份只能通过签名租约登记：`/cc game test lease <signed-token>` 校验按当前会话、代次、用户名和 UUID 签发的短期令牌，`/cc game test lease web` 则由 Core 使用 CORE 密钥向 cc-web 为缺席测试 Bot 补签（客户端 ID 与服务器名默认均为 `cc-core`，租约密钥自动派生，详见 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥)）。Core 会把租约与 Paper 实测 UUID、AuthMe 登录状态和 AuthProxy 档案一并核对，拒绝任何客户端自报或裸 UUID。
- **测试状态持久化与清理**：已消费 nonce 持久化在 `plugins/ChampionshipsCore/state/test/lease-nonces.tsv`，测试名称与历史 UUID 预留记录在同目录的 `identity-reservations.tsv`，重启、重载和停止会话都会保留这两份文件。准备阶段若有 Bot 掉线会自动撤销就绪态，重连后必须重新通过 AuthMe 登录；管理员通过 `leave` 归还席位后也需为对应 Bot 补签租约再登录。开赛后名册冻结；测试积分按测试会话 UUID 独立标记，不进入正式排行榜、撤销或归档。远程 Bingo 执行 `stop --confirm` 时会等待 Worker 反馈 `RELEASED`，清理失败时会话保留所有权供排障后对原会话重试，已被撤销但仍在切服途中的 Bot 抵达后会被立即断开。
- **独立世界保护**：主大厅世界以及执行端托管的 Bingo、速通猎人三维度世界均受保护。`/cc admin world delete` 的 Tab 补全会列出所有已加载和磁盘上的世界（含受保护世界），但实际执行时必须显式附加 `confirm`，且会拒绝删除主大厅、托管世界及任何仍被地图引用的世界。重命名世界时名称只允许字母、数字、下划线和连字符。
- **公共聊天禁言**：禁言命令支持控制台和离线玩家，多次禁言以后一次覆盖为准，到期自动解除且离线期间照常计时。记录按 UUID 持久化在 Core 的 `cc_public_chat_mutes` 表中，重启和配置重载后继续生效。Core 会同时拦截本服公共聊天和经跨服通道收到的该玩家公共聊天，但不影响 `/teammsg` 队伍聊天。

## Map Studio

以下全部命令均要求 `cc.admin`。表格中的“玩家”指必须在线的游戏内玩家，“编辑者”要求当前正持有编辑会话，“均可”表示玩家与控制台均可执行。游戏参数填写 [命令名](../02-games/01-games.md)（例如 `riptide` 对应 `config/gui.yml` 的 `map-editor.games.RiptideRush`），地图参数填写注册名。完整界面操作与快捷键见 [Map Studio 指南](../02-games/03-map-editing.md)，命令反馈文案归 `config/message.yml` 的 `studio.command`、`studio.session` 与 `studio.template`。

| 命令 | 执行者 | 行为 |
| --- | --- | --- |
| `/cc map` | 玩家 | 打开 20 项模板游戏的 Studio Hub；如果正在编辑则重新打开当前四页检查器 |
| `/cc map edit <游戏> [地图]` | 玩家 | 省略地图时打开该游戏的地图列表；指定地图时直接进入编辑沙盒（优先恢复未发布草稿） |
| `/cc map create <游戏> <地图> [--clone <源地图> \| --from-world <世界目录>]` | 均可 | 注册新地图名（游戏内执行会自动进入编辑）。空白本地图首次打开自动生成 5×1×5 起始平台；`--clone` 克隆同游戏已保存草稿或当前发布版，`--from-world` 从未加载的独立维度复制地形 |
| `/cc map save` 或 `/cc map draft save` | 编辑者 | 保存当前草稿并留在沙盒内继续编辑，不影响正在运行的发布版 |
| `/cc map publish [--stay]` | 编辑者 | 自动同步待更新的生成副本、校验配置与地形并发布新修订；默认成功后退出沙盒，加 `--stay` 留场继续编辑 |
| `/cc map exit` | 编辑者 | 保存草稿、退出编辑沙盒并恢复玩家原有状态 |
| `/cc map tool` | 编辑者 | 向背包空槽补发缺失的工作室指南针，本地沙盒同时补发木斧 |
| `/cc map discard` | 编辑者 | 放弃本次未发布修改并退出沙盒，同时删除本地草稿（命令立即生效） |
| `/cc map discard <游戏> <地图>` 或 `/cc map draft discard <游戏> <地图>` | 均可 | 删除指定地图的本地草稿（本人正在编辑时一并退出，不能抢占他人编辑锁；尚未首次发布时会一并清理登记） |
| `/cc map upgrade-world <游戏> <地图> [--dry-run]` | 均可 | 比对单图布局、区块 DataVersion 范围与 Paper 版本；`--dry-run` 只输出 `UP_TO_DATE` 或 `NEEDS_UPGRADE`，省略标志则在隔离副本升级并发布新修订 |
| `/cc map upgrade-world --all [--dry-run]` | 均可 | 按序预检或升级全部已发布本地模板（含教学图），详见 [升级 Paper 世界](../03-operations/01-deployment-and-migration.md#升级-paper-世界) |
| `/cc map rollback <游戏> <地图>` | 均可 | 在无人编辑时交换当前发布版与上一发布版，恢复对应世界、配置和资产，保留独立草稿 |
| `/cc map import <游戏> <地图> <世界目录>` | 均可 | 将未加载且空闲的世界维度复制到新图或无人编辑的已有图草稿（覆盖草稿地形），导入后需用 `edit` 复核并发布 |
| `/cc map rename <游戏> <旧名> <新名>` | 均可 | 按 [地图重命名契约](../04-development/05-world-templates-and-virtualization.md#地图重命名契约) 迁移模板、配置和数据库历史（要求无编辑占用、地图空闲且该游戏无进行中的正式赛） |

`/cc map save` 和 `/cc map publish` 均按照 [统一坐标配置](../04-development/01-development.md#坐标配置) 写入局部单点和点位列表。Map Studio 服务于本地模板游戏；Bingo 与速通猎人由 `config/games.yml` 配置并在运行端动态生成自然世界，不进入工作室。

### 世界升级示例

升级 Paper 服务端后，建议按以下顺序在游戏内或控制台执行离线模板升级：

1. 先运行 `/cc map upgrade-world --all --dry-run` 扫描全部已发布模板，确认哪些地图返回 `NEEDS_UPGRADE`。
2. 针对需要升级的地图，确认没有未处理的草稿、编辑会话和运行占用后，先用 `/cc map upgrade-world <游戏> <地图> --dry-run` 复核（`--dry-run` 必须放在命令末尾），再去掉 `--dry-run` 正式执行。
3. 升级按地图串行进行，`--all` 与单图参数互斥，Bingo 和速通猎人不参与。升级完成后再次试运行核对结果；若需要撤回内容变更，使用 `/cc map rollback <游戏> <地图>` 切回上一修订。在升级完成前，落后于当前服务端版本的地图会自动禁用区域文件硬链接而改用全量复制，保证安全运行。

### 匹配赛建蓝图

`/cc map blueprints` 与 `/cc map blueprint` 完全等价。`audit` 和 `preview` 均支持在控制台执行：前者会把完整校验结果写入 `state/audits/buildmart/latest.json`，后者只向执行者展示摘要。省略 `[地图]` 时按地图名忽略大小写排序取第一张已登记地图。

| 命令 | 用途 |
| --- | --- |
| `/cc map blueprints create <蓝图名> [星级]` | 玩家使用 WorldEdit 选区导出建筑蓝图；省略星级时自动评定，也可显式指定 1 至 5 |
| `/cc map blueprints audit <蓝图名> [地图]` | 校验单张蓝图在目标地图材料清单下的可达性，并更新审计报告文件 |
| `/cc map blueprints preview <蓝图名> [地图]` | 仅向执行者展示单张蓝图的材料覆盖摘要 |
| `/cc map blueprints audit all [地图] [页码]` | 校验全部蓝图并写入报告；页码从 1 开始、每页 10 项，可省略地图直接填页码 |
| `/cc map blueprints preview all [地图] [页码]` | 仅向执行者分页展示全部蓝图的校验摘要 |

在 [小建筑工作台](../02-games/03-map-editing.md#匹配赛建蓝图) 内编辑蓝图时，`/cc map save` 负责提交当前小建筑，菜单中的取消按钮仅放弃本次施工；直接执行 `/cc map exit` 则会先取消施工，再保存地图草稿并退出工作室。

## 比赛流程

### 手动测试赛

手动测试模式用于验收新地图和单局机制，不计入正式总榜：

1. 确认参赛队伍名册有效：普通项目按登记人数核验，最终对决项目按到场规则另行核对。
2. 确认目标地图已有发布版，所需副本处于空闲状态，没有准备任务或正式赛预留，且参赛队伍与队员未被其他对局占用。
3. 执行 `/cc game start ...` 开局；待比赛进入可观战状态后，观众可执行 `/cc spectate <游戏> <场地> [实例]` 或打开 `/cc spectate` 菜单入场。
4. 验收倒计时、出生位置、装备与药水效果、计分逻辑和结算流程，并在结束后确认全员回大厅、场地恢复空闲。

若需中途精确结束单个副本，请使用 `/cc game stop <游戏> <场地> <实例> --confirm`（按 Tab 补全填写实例标识：本地游戏是从 1 开始的运行副本号，远程游戏是比赛 UUID 前 8 位）。同一运行实例内的所有分区共用一次结束流程，分区号不能当作独立实例号；要整体停止一项正式赛程，请使用 `/cc event stop <游戏>`。

在 World Worker 侧，管理员或控制台可执行 `/cc game stop bingo --confirm` 或 `/cc game stop minehunt --confirm` 精确停止指定槽（当两个槽同时运行时，控制台或不在任一场次内的管理员必须显式指定槽名）。运行中的 Bingo 按当前进度结算，准备中的对局直接取消；收到结束反馈后仍需等待世界清理与资源交还，再发起下一场。

同一支队伍或同一名玩家不能同时处于多个对局中。如果启动命令没有生效，优先检查地图是否已发布、副本是否空闲、队伍名拼写是否正确以及成员是否仍被其他比赛占用。

### 正式赛事建议流程

使用 cc-web 同步阵容和上传成绩前，先在 Core 的 `config.yml` 中配置 `leaderboard-sync.base-url`（Core 可直连的 cc-web 地址，推荐 HTTPS；若在 Docker 或 WireGuard 等受信任内网使用非回环 HTTP，须显式设置 `leaderboard-sync.allow-insecure-private-http: true`）和 `leaderboard-sync.hmac-secret`（至少 32 个 UTF-8 字节的 CORE 域密钥，客户端 ID 固定为 `cc-core`）。注意 `leaderboard-sync.enabled` 仅控制日常榜定时推送，不影响正式赛事导入与成绩上传。导入链接支持完整 HTTP(S) 地址（路径必须为 `/api/internal/championships/team-import/<令牌>`，不能附带查询串或片段）或 40 至 80 位令牌（仅含字母、数字、下划线和连字符）。

1. **在 cc-web 准备赛事**：确认固定羊毛色队伍、已注册成员、无序计分游戏池、轮次倍率（倍率数量即计分轮数，须在 1 到游戏池大小之间，按实际轮次顺序取用，不绑定具体游戏）以及最多一个决赛游戏，生成导入链接。空队伍不会包含在导出数据中。
2. **导入或同步阵容**：执行 `/cc event teams import <链接或令牌> --confirm`。该命令根据赛事 ID 自动判断行为：切换到新赛事（或首次导入）时，在同一数据库事务内使上一届有效积分失效、清空旧轮次并整体重建队伍；同届赛事重复导入则只更新名单和投票池，保留全部积分与已玩轮次（已有羊毛色保留原队伍 ID 并原地更新队名与色值，新颜色新增，消失的颜色删除但保留历史积分日志）。赛事未归档期间若只需拉取最新名单或替补变更，可在赛程空闲时执行 `/cc event sync`。
3. **组织投票**：每轮开赛前用 `/cc admin vote start` 开放投票，选手通过 `/cc vote` 投票后，用 `/cc admin vote end` 公布当轮获选项目。
4. **启动正式赛程**：执行 `/cc event start <游戏>`。未导入外部赛事时直接使用服务器现有队伍；已导入赛事时，即便启动不在当前投票池中的项目也会放行，仅向管理员提示导出前先到网页补全池配置。只有已经归档的赛事才会拒绝继续开赛。赛程顺序完全按实际启动顺序记录。
5. **跟进轮次交接**：普通正式赛首轮会将计分登记与 10 秒倒计时并行推进，两者全部完成才开局；轮末收齐各副本结算后保留 200 tick 展示，等待全部副本恢复后再用 5 秒倒计时进入下一轮（无介绍且无独立准备计时的本地场次默认留出 12 秒准备加 5 秒开赛倒计时）。
6. **核对榜单**：全部轮次结束并确认场地释放后，使用 `/cc rank playerboard` 与 `/cc rank teamboard` 核对个人与团队总分。
7. **导出与归档**：全部项目结算且无赛程运行后，执行 `/cc event export [冠军队伍]` 将结果写入 `plugins/ChampionshipsCore/state/exports/<赛事标识>-results.json`。省略冠军时只生成本地预览文件，不上传也不归档；传入冠军且配置了 CORE 签名凭据时，会自动上传到 cc-web 并在成功后归档当前赛事。若网络中断导致上传失败，本地文件会保留，恢复后重新执行同一导出命令即可安全重试。

正式赛结算时，除实际得分玩家外，开赛或结算瞬间在线的参赛队员也会写入一条 0 分参赛记录（手动局和日常局不写 0 分记录），以便导出文件准确反映所有上场选手。导出 JSON 的核心字段如下：

| 字段 | 含义与计算规则 |
| --- | --- |
| `eventId`、`eventSlug`、`championTeamName` | 赛事标识、短名与指定的冠军队名（仅预览时冠军为 `null`） |
| `games` | 实际启动的计分项目列表 `{gameKey, sortOrder}`，按启动顺序从 1 连续编号，不含决赛 |
| `teams` | 全部当前正式队伍的 `name`、`rank`、`totalScore` 以及每个已启动项目的 `gameScores`（汇总该队名下全部有效记录，含已被换下的队员；在导入游戏池内时附带 `variantKey`） |
| `players` | 至少有一条有效记录（含 0 分）的实际参赛玩家集合。`teamName` 取最近一场所属队伍，`isSubstitute` 仅在玩家仍属于该队时沿用替补标记，`gameScores` 只列其实际参与的项目 |

所有积分均为已加权分值。若历史记录指向的队伍 ID 已被替换，导出逻辑会按队名兜底匹配，仍无法匹配时跳过并记录日志。网页端按赛事游戏池决定具体游戏版本；若因游戏池漏配导致上传校验拒绝，在网页补齐游戏池后重新上传同一导出文件即可。

## 正式赛事命令

| 命令 | 行为说明 |
| --- | --- |
| `/cc event teams import <链接或令牌> --confirm` | 校验并导入 cc-web 已确认的赛事游戏池、轮次倍率、固定羊毛色队伍和注册成员；跨届清空旧分重建队伍，同届保留积分更新名单与投票池 |
| `/cc event sync` | 赛程空闲时经 [跨主机赛事同步](../04-development/08-data-and-delivery.md#跨主机赛事同步) 拉取当前未归档赛事的最新名单、替补与投票池，保留积分与轮次 |
| `/cc event start <游戏> [地图\|auto] [all\|队伍...] [--arena auto\|all\|编号]` | 启动正式赛程；同一项目进行中再次执行则触发紧急停止 |
| `/cc event export [冠军队伍]` | 导出整届加权成绩到 `plugins/ChampionshipsCore/state/exports/<赛事标识>-results.json`；传冠军且有凭据时自动上传并归档 |
| `/cc finale dragoneggcarnival start <场地> [队伍1 队伍2]` | 在指定场地启动龙蛋狂欢决赛，省略队伍时自动取总积分榜前两名 |
| `/cc finale dodgebolt start <场地> [队伍1 队伍2] [--force]` | 启动躲避箭决赛；省略队伍取前两名，`--force` 允许仅用在线子阵容开赛（双方至少各 1 人在线） |
| `/cc finale sulfursoccer start <场地> [队伍1 队伍2]` | 在指定场地启动硫方足球决赛，省略队伍时自动取总积分榜前两名 |
| `/cc finale <游戏> cancel` | 取消决赛准备阶段，或中止正在进行的正式决赛 |
| `/cc event stop <游戏>` | 停止目标正式赛程：已开赛副本正常结算，未开赛副本无分撤回，不撤销历史分也不影响手动局和自由游玩 |
| `/cc event reset --confirm` | 空闲时重置正式赛程轮次与游戏顺序（旧积分保留在库中，不再计入新榜与归档） |
| `/cc event undo --confirm` | 停止最近一次正式登记的比赛并撤销该次登记下的全部轮次积分，等待场地释放与数据库提交后反馈 |

针对斗战方框、跑酷追击和激光方盒三项双队副本正式赛：参赛队伍至少 2 支，常规并发每轮需要 ⌊队数 / 2⌋ 个空闲副本，最多进行 9 轮（管理员点名容量不足的地图时按批次顺序执行，详见 [双队副本比赛](../02-games/02-game-start.md#双队副本比赛)）。这三项 1v1 配对项目采用两阶段排阵：前半程（总轮数向上取整的一半）按洗牌后的循环赛预先排阵，后半程每轮结束后根据截至上一轮的累计胜负分（胜 1 分、平 0.5 分）重新生成强强与弱弱对阵，并结合历史交手记录避免重复配对。其余项目的正式轮次规则见 [游戏接入表](../04-development/06-game-integration.md#游戏接入表)。
