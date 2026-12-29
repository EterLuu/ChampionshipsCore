# 无人测试游戏矩阵

矩阵记录客户端动作、掉线与重连、机制反馈和积分的验证要求。Harness 负责发送输入和记录服务端反馈，Core 或 Worker 负责玩法和结算。

阶段通常按 `WAITING → VOTING → PREPARATION → COUNTDOWN → PROGRESS → END` 推进。`harness/protocol-client` 优先记录 [`cc:test_telemetry`](01-game-test-research.md#结构化遥测) 的阶段、轮次和角色，未收到有效帧时才从标题、ActionBar、系统消息和窗口信号推断。部分玩法会跳过投票或准备。死亡、重生和换服另记连接与世界状态。实体、计分板和队伍资料用于核实实际反馈。

## 观察会话和分阶段故障注入

用 `OBSERVE` 验收正式赛时，先核对签名租约和 AuthMe 登录确认，再用普通命令建队、开赛。单局用 `/cc game start`，赛程用 `/cc event start`。旁观者另行执行 `/cc spectate`。观察会话不代替正式队伍，也不会撤销实际写入的积分，隔离环境需要独立的数据库和 Redis 实例。

`CC_TEST_DISCONNECT_PHASES`、`CC_TEST_VOID_PHASES` 和 `CC_TEST_DEATH_PHASES` 均可指定 `LOADING`、`INTRODUCTION` 和 `PREPARATION`。其中 `INTRODUCTION` 对应遥测中带有 `ruleIntroduction=true` 的准备阶段，`PREPARATION` 只匹配普通准备。没有介绍环节的场次不会触发 `INTRODUCTION`。短暂阶段要核对注入回执与服务端 tick，不能只看客户端收到的阶段名。

`CC_TEST_VERIFY_UX_PROBES=true` 时，倒计时和轮间留场使用短程试走，避免一直向前越过起点。查看 `movementProbes` 时按阶段和轮次核对实际样本数，旁观身份不产生选手试走样本。汇总报告的 `timerAnomalies` 按玩家保留异常原因。用服务端 tick 差验证时长，加速时另记实际墙钟耗时。

## Profile 和运行方式

`src/matrix.js` 声明每个游戏的阶段动作、特征动作、掉线点、恢复要求、服务端证据和生命周期检查。`src/profiles/index.js` 组合并执行动作。`src/packets.js` 提供发包方法。`actions` 定义合法词汇，`signatureActions` 是启用进行阶段校验时默认要求的子集。

目标取自服务端给出的实体、方块和背包。交互先核对距离与目标位置。方块挖掘或放置需要明确允许修改世界。Bingo 在交互间持续走动，隔一段时间使用物品。仅在没有合适实体、已获许可且目标方块在 4.5 格内时尝试挖掘。

CI 的单次连接测试使用 `window`；需要真实比赛生命周期时使用自动 Core session。阶段掉线回归通过 `CC_TEST_DISCONNECT_PHASE` 注入一次断线，Harness 使用既有 reconnect 逻辑重新登录，并在报告中记录 `phaseTransitions`、`injectedDisconnects`、`deaths`、`respawnPackets` 和 `mechanismPackets`。

每个玩家报告还会写入 `reconnectHistory`：每次注入断线记录断线时阶段、断线前后 UUID、重连后的世界就绪状态，以及重连后收到的队伍/模式资料。死亡和复活包也进入阶段历史与重生计数，便于区分“死亡后重连”和普通网络重连。`CC_TEST_EXPECT_RECONNECT_PHASES` 要求指定阶段均有记录，且其中每次重连都观察到相同的 UUID 和就绪的世界。全员注入时另逐人检查实际次数、队伍与恢复状态，参见[三阶段重连](../05-validation/07-bingo-regression.md#三阶段重连)。

需要覆盖多个阶段时使用逗号分隔的 `CC_TEST_DISCONNECT_PHASES=PREPARATION,PROGRESS,END`；每个阶段只注入一次，Bot 会在每次重连后保留最近观察到的比赛阶段。

```text
CC_TEST_MODE=window \
CC_TEST_ACTION=game \
CC_TEST_GAME=bingo \
CC_TEST_DISCONNECT_PHASE=PROGRESS \
CC_TEST_RECONNECT_ATTEMPTS=1 \
CC_TEST_EXPECT_RECONNECT_PHASES=PROGRESS \
CC_TEST_EXPECT_PHASES=WAITING,PROGRESS,END \
CC_TEST_EXPECT_SERVER_EVIDENCE=item,scoreboard \
npm run connect
```

以上是已配置好登录和测试窗口的手工示例。选择 `game` 并锁定游戏后，要求 `PROGRESS` 默认校验矩阵机制和特征动作。手工窗口另用 `CC_TEST_EXPECT_SERVER_EVIDENCE` 指定需要检查的反馈。[受管运行](../../harness/protocol-client/README.md#core-受管运行)使用固定游戏时默认补入该项、阶段、动作、机制和至少一个计分板包，可逐项覆盖。

先检查各分片名册和每人最终状态，再合并逐人证据。`CC_TEST_EXPECT_*` 以全场为单位校验一次。要求 `PROGRESS` 时，在该阶段逐项检查动作、机制和指定反馈计数大于零。固定游戏的矩阵校验要求 `END` 时，至少要有一条该阶段的 `scoreboard_score`。计分板目标创建和移除都不满足这一条。逐人逐轮可见性和实际入账另外核对，详见[报告断言与复核](../../harness/protocol-client/README.md#断言与复核)。

契约中的 `phaseActions` 固定等待/投票/准备/倒计时/进行/结束各阶段的动作边界；`reconnect` 为矩阵中的每个掉线阶段声明重连后必须保留的身份、队伍、世界、模式、回合或结算状态。实际报告仍需由服务端队伍包、模式包、世界位置、回合状态和积分结果完成断言。

管理员手动测试使用 resident，默认按比赛标题和开赛提示选择玩法，也可指定 `CC_TEST_GAME` 固定游戏。Bot 会根据服务端当前阶段自动在等待、投票、倒计时和游戏阶段切换动作；管理员仍通过 Core 的正常开赛、旁观和结束命令控制流程。

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=<token> \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/<token>.finished \
npm run connect
```

每个游戏至少执行以下五个检查：

1. `WAITING/VOTING/COUNTDOWN`：Bot 保持在线、完成投票窗口交互（如存在），进入正确出生点和模式。
2. `PROGRESS`：profile 的动作触发该游戏的真实机制，检查实体、物品、世界变化和玩法事件。
3. `PROGRESS` 掉线：分别在准备结束前、比赛进行中、死亡/淘汰后注入断线；重连后核对身份、队伍、模式、装备和当前回合。
4. `END`：核对结算状态、玩家/队伍积分和广播，确保只结算一次。
5. 第二场：检查地图、临时队伍、装备、计分和 Worker/world slot 已恢复，上一场的延迟回调没有改动新场。

## 游戏矩阵

| 游戏 | token / 拓扑 | resident profile 动作 | 阶段与机制验证 | 掉线/重连场景 | 积分与结束断言 | 当前证据 |
| --- | --- | --- | --- | --- | --- | --- |
| 速通猎人 | `minehunt` | 行走、使用服务端下发的指南针 | `hunter-tracking`，物品与计分板反馈 | PROGRESS 断线后复核相同阵营与世界 | 核对胜方、时间、战斗统计和三维度交还 | DAILY 单独验证，不通过正式赛程启动 |
| Bingo | `bingo` / 远程 Worker，16×4 | 走动、使用物品、实体交互，按许可采集 | `task-progress`，物品与计分板反馈，任务去重、连线、死亡与重生 | PREPARATION、PROGRESS、END 分阶段注入，另测转服途中撤销 | 测试积分独立、逐人结算分数、三维度全换、`RELEASED`、`workerReleased` 和再次准入 | [单局、双轮及三阶段重连验收](03-game-test-progress.md#bingo-原生验收范围)。真实身份服务与生产容量另验 |
| TNTRun | `tntrun` / 多队单实例 | 移动、sprint、周期跳跃、挥手 | 地板破坏、坠落淘汰、旁观 | COUNTDOWN、PROGRESS、END（淘汰/第二场前） | 淘汰顺序、队伍排名、结算只发生一次、第二场可启动 | 可执行 profile；原生行为待验收 |
| ParkourTag | `parkourtag` / 双队副本 | 移动、sprint、跳跃、追击/视角、道具使用、右键追逐按钮 | 追逐者分配、触碰淘汰、轮间恢复 | PREPARATION（分配后）、PROGRESS（追逐中）、END | 生存时间、追逐者得分、轮间累计和队伍恢复 | 可执行 profile；原生行为待验收 |
| BattleBox | `battlebox` / 双队副本 | 视角、跳跃、冲刺、选武器、攻击、物品使用、右键套件告示牌 | 武器使用、伤害、回合结束、装备清理 | COUNTDOWN、PROGRESS（战斗中）、END（回合结束后） | 回合胜负、击杀/队伍分、复位后第二回合 | 可执行 profile；原生行为待验收 |
| LaserShowdown | `lasershowdown` / 多队实例 | 视角、挥手左键射击、右键使用/瞄准 | 激光发射、命中、死亡保护、旁观 | PROGRESS、END | 命中/淘汰分、结算排名和旁观恢复 | 可执行 profile；原生行为待验收 |
| SkyWars | `skywars` / 多队实例 | 移动、sprint、跳跃、投掷物使用、近战 | 连续缩圈、资源拾取、战斗、虚空/淘汰、重置 | PREPARATION、PROGRESS（资源/战斗中）、END | 淘汰分、队伍排名、地图恢复和第二场 | 可执行 profile；原生行为待验收 |
| SkyBlockle | `skyblockle` / 多队实例 | 移动、sprint、跳跃、投掷物使用、近战 | 分段缩圈、乐魂、战斗、虚空/淘汰、重置 | PREPARATION、PROGRESS（资源/战斗中）、END | 淘汰分、队伍排名、地图恢复和第二场 | 可执行 profile；原生行为待验收 |
| TGTTOS | `tgttos` / 多队实例 | sprint、跳跃、跑图移动、终点视角 | 完成顺序、终点检测、传送和轮间切图 | COUNTDOWN、PROGRESS（跑图中）、END（终点后） | 完成顺序分、轮间累计、地图切换 | 可执行 profile；原生行为待验收 |
| DragonEggCarnival | `dragoneggcarnival` / 决赛拓扑 | 移动、跳跃、走近目标交互 | 前二队伍准入、目标拾取/提交、观众恢复 | PREPARATION（准入前）、PROGRESS、END | 目标分、决赛胜负、非准入队伍不能进入 | 可执行 profile；原生行为待验收 |
| ParkourWarrior | `parkourwarrior` / 分区实例 | sprint、跳跃、检查点方向 | 房间进入、检查点、完成顺序 | PREPARATION（房间分配后）、PROGRESS、END | 检查点和完成顺序分、房间清理 | 可执行 profile；原生行为待验收 |
| 人机验证 | `iamnotarobot` / 多队分区 | 第三关按白块选择灰块，换位或走叉车楼梯后用刻刀挖掘 | 工地轮次看板、刻刀、灰块更新 | PROGRESS | 关卡积分 | 隔离 Paper 26.3 已确认车顶挖掘，并用一组随机题验证三轮分别挖除 21、31、44 块后均可通过 |
| HotyCodyDusky | `hotycodydusky` / 多队分区 | 按身份逃跑、追人与传鱼，识别补给、使用道具与技能、攻击替身 | 持鱼切换、背包两格、替身、淘汰 | PREPARATION、PROGRESS、END | 生存分、队伍累计、重连后持鱼身份 | 已在隔离 Paper 26.3 验证拾取、技能切换、传鱼与原版投掷 |
| CraftingFeast | `craftingfeast` / 多队分区 | 按顾客名牌寻找正在点餐的顾客，走近后右键接单。提供菜单后还会备料、制作、上菜和交外卖 | 顾客状态、接单交互、开采、上菜、外卖架 | PREPARATION、PROGRESS、END | 营业分、订单 | 客户端场景已覆盖 |
| BuildMart | `buildmart` / 多队实例 | 移动观察、就近材料采集/摆放、提交动作 | 材料采集、摆放、提交、独立补货、订单结算 | PREPARATION、PROGRESS、END | 蓝图匹配分、订单完成顺序、补货不重复、第二场清理 | 可执行 profile；原生行为待验收 |
| Dodgebolt | `dodgebolt` / 决赛固定两队 | 视角、弓右键蓄力/放箭、箭矢交互 | 队伍准入、取箭、射击、回合结束 | PREPARATION（准入后）、PROGRESS（回合中）、END | 每回合胜负、总胜负、箭矢和队伍恢复 | 可执行 profile；原生行为待验收 |
| AceRace | `acerace` / 多队实例 | sprint、跳跃、跑图、检查点视角 | 检查点、排名、重生、地图恢复 | COUNTDOWN、PROGRESS（检查点间）、END | 检查点/完成排名分、第二场路线恢复 | 可执行 profile；原生行为待验收 |
| RiptideRush | `riptide` / 多队实例 | 阶段移动、sprint、跳跃 | 五阶段、木筏、离筏淘汰、落水规则 | PREPARATION、PROGRESS（木筏中）、END | 生存/前三名分、阶段结算、重连后回合状态 | 可执行 profile；原生行为待验收 |
| 冰霜猎手 | `frosthunter` / 多队单实例 | 和平期在出生点附近走动，按指南针追踪、侧栏认队，冰镐优先救人再补刀，预瞄射箭、缩圈回撤 | 冻结、解冻、淘汰、边界包、误射、圈外停留和加时收镐 | PREPARATION、PROGRESS（和平期、追猎期、冻结中）、END | 冻结归因、补刀、存活、准度、并列名次分 | 可执行 profile，已在临时场地跑通多队对局，正式地图发布后复验 |
| FrostbiteConquest | `frostbite-conquest` / 多队实例 | 寻路至开放据点、分人拿补给、近身普攻与救援 | 据点领先、团队道具、失温淘汰 | PREPARATION、PROGRESS、END | 据点分、阶段与重生 | 可执行 profile |
| FrostbiteShowdown | `frostbite-showdown` / 多队实例 | 视角、使用物品、冻结周期观察 | 冻结/解冻、装备清理、死亡恢复 | PREPARATION、PROGRESS（冻结中）、END | 生存/淘汰分、靴子清理、轮间装备恢复 | 可执行 profile；原生行为待验收 |
| LaserBox | `laserbox` / 双队副本 | 视角、挥手左键射击、右键使用/瞄准 | 副本配对、射击、最多两名目标、复位 | PREPARATION（配对后）、PROGRESS（射击中）、END | 命中/淘汰分、两目标上限、第二场副本恢复 | 可执行 profile；原生行为待验收 |
| SulfurSoccer | `sulfursoccer` / 决赛或双队 | 移动、sprint、跳跃、踢球与珍珠 | 试踢、开球、珍珠冷却、击球、得分/点球 | PREPARATION（试踢/开球）、PROGRESS、END | 进球、点球、胜负和珍珠冷却；第二场清理 | 可执行 profile；原生行为待验收 |

## CI 结果判定

先执行 `npm run test:scenarios` 检查全部 profile 的合成场景。再用实际客户端、服务端与存储核对以下各项，区分直接报告和需要另外取证的结果。

- 名册与预期 Bot 完全一致，每个 Bot 在窗口终点已登录、在线、存活、世界就绪。死亡后复活须有独立记录。核对测试身份唯一且重连后不变。
- `phaseTransitions` 包含目标阶段，`injectedDisconnects` 符合本轮设置，重连后能恢复世界、队伍和回合。区分正常换服、注入掉线和意外断开。
- 逐阶段核对动作与反馈。通过 Core 或 Worker 的比赛事件、交易、世界和 Redis 核对实际机制及结算。
- Test Event 要先完成下一轮并核对结果。会话完成后执行 `stop --confirm`，等到无会话，再检查临时队伍、有效租约、世界占用与旧任务清理。

表中注明客户端场景与已核对的原生范围。原生机制、阶段掉线、计分和第二场须在对应地图上实际开局后补齐。

## 23 项游戏的断线、死亡与落空恢复

下表细化[恢复裁定](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)。22 项手动或正式游戏与 DAILY 速通猎人分别执行。按[阶段验证记录](03-game-test-progress.md#阶段验证记录)区分目标和实测。分别注入断线、落空、死亡、死亡同刻退出和隐藏后退出。边界救回与实际死亡分开记录。

- 开场排程 `SCHEDULE_COUNTDOWN` 保留登记名册。`LOADING` 期间允许等待世界挂载，世界就绪后必须完成准入。介绍 `INTRODUCTION` 使用游戏介绍位置与教学装备，介绍结束转入本行准备点。三阶段均不得因故障提前淘汰。普通比赛按名册准入，决赛首场仍遵守双方在线校验。
- 下表的准备与倒计时分别对应 `PREPARATION`、`COUNTDOWN`，两列均要求重连和自动重生能恢复参赛。比赛中两列仅指 `PROGRESS`。短暂死亡旁观须等冷却结束再测。淘汰表示只结算一次，在本轮场内真实旁观，不得继续参与玩法。冰霜猎手须单独复核出局后结算的既有冻结和准度奖励。
- 所有行的 `END` 保留结算与场内活动，`HELD_INTERMISSION` 按赛程留场。跨轮离线不能阻塞已登记队伍，新一轮同时解除在线及离线的上一轮参赛旁观身份。下一轮重新核对出生点、装备、得分资格与实际输入。最后一轮释放后允许回大厅。没有相应阶段时记录跳过。

| 游戏 | 准备 | 倒计时 | 比赛中断线重连 | 比赛中死亡或落空 | 续玩装备或状态 |
| --- | --- | --- | --- | --- | --- |
| AceRace | 准备点 | 起点 | 当前检查点 | 检查点 | 队甲和当前路段的三叉戟或鞘翅 |
| BattleBox | 选装区 | 队伍笼 | 脱战回笼并保留血量上限和剩余物品，战斗掉线淘汰 | 越界回笼，死亡淘汰 | 剑、弓、队伍装备与选装；敌方伤害后 200 tick 内或仍受伤时核对击杀 |
| Bingo | 等待或准备点 | 队伍落点 | 返回登记的比赛世界 | 有效重生点或本局落点 | 卡片、指南针和工具，分别验 LOCAL 与 REMOTE |
| BuildMart | 队伍基地 | 基地 | 恢复基地或工作区域 | 枢纽传送点 | 采集工具、鞘翅、地图，枢纽禁飞 |
| CraftingFeast | 厨房 | 厨房 | 自队厨房 | 自队厨房 | 工具、配方与队伍进度 |
| Dodgebolt | 本队半场 | 本队半场 | 存活者暂停并回原位，裁判恢复 | 暂停中存活者回暂停点，正常比赛死亡淘汰 | 已发放的弓，保留箭权 |
| DragonEggCarnival | 队伍平台 | 队伍平台 | 等待原冷却或回平台 | 首死 5 秒、第二次 10 秒，每次增加 5 秒，上限 30 秒 | 生存模式、剑、弓、镐、护甲及已得水晶奖励 |
| FrostHunter | 队伍出生点 | 队伍出生点 | 和平期回队伍出生点，追猎开始后离线则本轮旁观 | 死亡或跌出下界限淘汰，冻结中出局核对归因 | 下轮重新准入，追猎时发弓、冰镐、地图、指南针与队甲，加时收镐 |
| FrostbiteConquest | 队伍出生点 | 队伍出生点 | 保留冷却及终局返回限制 | 按本轮返回次数和冷却复活 | 队甲与地图 |
| FrostbiteShowdown | 队伍出生点 | 队伍出生点 | 各模式允许续玩 | 冻结时结算一次击杀，保留热量 | 头盔、护腿，不刷新保护 |
| HotyCodyDusky | 分盆出生点 | 原盆出生点 | 仅开赛时仍离线者排除，赛中掉线淘汰 | 边界救回或死亡淘汰 | 队甲、持鱼资格和原盆编号 |
| IAmNotARobot | 自队赛道 | 当前房间 | 恢复当前房间 | 恢复当前房间 | 道具与操作权按房间恢复，不能跨队复制 |
| LaserBox | 教学本道或本队出生点 | 本队出生点 | 正赛、教学分别续原冷却 | 验证正赛 80 tick 与教学独立等待 | 激光武器、弹药及队甲，教学禁跨对命中 |
| MineHunt | DAILY 阵营落点 | 速通者出发、猎人等待 | 宽限内恢复原阵营和本场世界 | 猎人重生，速通者死亡旁观 | 猎人指南针、冻结期限与阵营状态 |
| LaserShowdown | 分区出生点 | 分区出生点 | 续用原死亡截止 tick | 冷却后回出生点 | 武器、弹药、选择状态 |
| ParkourTag | 选人区 | 追逐或逃生笼 | 追逐者续玩，逃生者淘汰 | 追逐者回起点，逃生者死亡淘汰且不虚构捕获者 | 羽毛或追踪道具、发光关系 |
| ParkourWarrior | 起点 | 起点 | 当前检查点 | 当前检查点，已完成者旁观 | 队靴、分支返回工具、显隐 |
| RiptideRush | 教学或起点 | 赛道起点 | 淘汰 | 救回或淘汰 | 当前关卡道具与木筏，现行实现没有统一发三叉戟的阶段 |
| SkyBlockle | 队伍岛 | 队伍笼 | 淘汰 | 淘汰 | 生存模式、队靴与原物品 |
| SkyWars | 队伍岛 | 队伍笼 | 淘汰 | 淘汰 | 生存模式、队靴与原物品 |
| SulfurSoccer | 队伍位置 | 队伍位置 | 回场或暂停位置 | 同重连 | 常规珍珠，点球阶段按门将身份恢复 |
| TGTTOS | 准备点 | 赛道起点 | 未到达者回起点 | 未到达者回起点，已到达者旁观 | BOAT 船、ROAD 镐与方块、ELYTRA 鞘翅、NONE 队甲 |
| TNTRun | 准备点 | 本轮起点 | 淘汰 | 淘汰 | 非介绍阶段鞘翅、队靴和胸甲 |

`faultRecoveries` 分别保留首次安全落点、同轮旁观、同轮续玩和下一轮续玩。要求存活、坐标有限、Y 不低于世界下界、场地与轮次一致。续玩需要 `PLAYER`、对应装备、至少一格连续水平位移和新增动作。遇到位置修正或换世界重新取位移原点。客户端物理预测还需对照服务端坐标，尤其是笼门、半砖、击退与暂停。只有已注入的 -70 高度落点及同世界紧随的一次救援可从重复传送检查中排除。

### 统一断言

- 死亡事件已同步裁定。载入活体后再传送、设模式和发装备。冷却期间不能推进玩法，恢复后必须能实际操作。
- 同世界三格以上传送检查 Blink-Cut，冷却复活检查先隐藏后装备。按角色核对 Tab、隐身、装备与观众视角。
- 隐藏离线并跨过终局后重连，`dirtyLobby` 为零。区分服务器临时免伤和显式无敌。旧回调不能重新隐藏新连接。

## 队伍规模与轮空回归

在隔离服运行 `four-teams`、`eight-teams` 和 `sixteen-teams`。三组均保持 68 个客户端在线，分别核对 16、32、64 票和四名外部旁观者。三项配对各跑 3、7、15 轮，每轮并发 2、4、8 场。只有隔离服启用 `-Dcc.test.suite=true` 且十六队各四人均通过有效测试租约与身份校验时，才按抽签顺序轮转完整十五轮，每项核对 120 个不同对手组合。常规正式赛仍按九轮上限和后半程积分配对。多队游戏核对赛道、餐厅、分区和远端 Bingo，十六队空岛乱斗默认使用 `sample_large`。八队另在激光乱斗注入故障。三项总榜前二决赛后，各组通过 DAILY 排队验证 16 人速通猎人。

`extreme-rosters` 依次使用五支满员队、五支人数为 4、3、2、1、4 的队伍，以及两组 4、3、2、1 的八队追击赛。五队手动配对拒绝后立即核对副本空闲，正式赛逐轮比对实测队籍、旁观模式、积分和交手记录。缺员决赛指定单人队对三人队。速通猎人单独通过 DAILY 排队验证 2、3、5、7 人。

重建观察器，按[运行说明](../../harness/protocol-client/README.md#多场回归套件)准备 68 个签名连接。组间重新导入测试队伍会清空隔离服成绩。人机验证由测试观察器注入关卡输入，包括拼合完成回调。该项验证房间推进和缺席搭档处理，真实操作、客户端显示和关卡物理仍须在原生服验收。

## 多场套件与旁观矩阵

冰霜猎手没有默认发布图。仅在 `--maps` 文件指定 `frosthunter` 的地图名后，`all-games`、`faults` 和队伍规模套件才安排 `game-frosthunter`。核对租赁地图通道全帧，并将[六种动作与四种服务端反馈](../../harness/protocol-client/src/profiles/README.md#游戏行为脚本)分开计数。

按 [Harness 多场回归套件](../../harness/protocol-client/README.md#多场回归套件) 准备专用 Paper、测试观察器、空赛事库和签名账号。在 `harness/protocol-client` 运行 `npm run suite -- --suite=spectator --host=127.0.0.1 --port=35565 --rcon-port=35575 --report-dir="$(mktemp -d /tmp/cc-spec.XXXXXXXX)"`。套件名可换成 `ux`、`all-games`、`faults` 或 `championship`。后者会重置并撤销正式成绩，只在隔离环境使用。

| 选择器 | 必查证据 |
| --- | --- |
| game-battlebox | 普通场严格拒绝、菜单与命令、夜视、速度、选人、换副本、重连、退出、库存与 Tab |
| game-lasershowdown、game-buildmart | 两次打开场地选择器，分别检查分区和基地坐标 |
| game-skyblockle | 外部观众与淘汰者同站乐魂背部、怪物目标、同线箭雪球珍珠、近战客户端追踪与服务端受击 |
| game-laserbox、game-bingo | 激光穿透与本地 Bingo 怪物仇恨 |
| event-tntrun、event-tgttos、event-battlebox | 首轮一次准入，轮间保护、自动换场和最终释放。BattleBox 同时测淘汰者指南针与次轮恢复 |
| game-dodgebolt | 严格规则下 8 名决赛选手、56 名其他队员、观众与三局清理 |

普通观众只允许在准备、倒计时和进行中主动进入。介绍使用准备阶段的介绍标志。加载、结算和留场检查已有身份与自动接续，不能通过提升管理员权限制造普通观众的准入样本。
