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
| CraftingFeast | `craftingfeast` / 多队分区 | 按顾客名牌寻找正在点餐的顾客，走近后右键接单 | 顾客状态、接单交互 | PREPARATION、PROGRESS、END | 营业分、订单 | 客户端场景已覆盖 |
| BuildMart | `buildmart` / 多队实例 | 移动观察、就近材料采集/摆放、提交动作 | 材料采集、摆放、提交、独立补货、订单结算 | PREPARATION、PROGRESS、END | 蓝图匹配分、订单完成顺序、补货不重复、第二场清理 | 可执行 profile；原生行为待验收 |
| Dodgebolt | `dodgebolt` / 决赛固定两队 | 视角、弓右键蓄力/放箭、箭矢交互 | 队伍准入、取箭、射击、回合结束 | PREPARATION（准入后）、PROGRESS（回合中）、END | 每回合胜负、总胜负、箭矢和队伍恢复 | 可执行 profile；原生行为待验收 |
| AceRace | `acerace` / 多队实例 | sprint、跳跃、跑图、检查点视角 | 检查点、排名、重生、地图恢复 | COUNTDOWN、PROGRESS（检查点间）、END | 检查点/完成排名分、第二场路线恢复 | 可执行 profile；原生行为待验收 |
| RiptideRush | `riptide` / 多队实例 | 阶段移动、sprint、跳跃 | 五阶段、木筏、离筏淘汰、落水规则 | PREPARATION、PROGRESS（木筏中）、END | 生存/前三名分、阶段结算、重连后回合状态 | 可执行 profile；原生行为待验收 |
| FrostbiteConquest | `frostbite-conquest` / 多队实例 | 寻路至开放据点、分人拿补给、近身普攻与救援 | 据点领先、团队道具、失温淘汰 | PREPARATION、PROGRESS、END | 据点分、阶段与重生 | 可执行 profile |
| FrostbiteFrenzy | `frostbite-showdown` / 多队实例 | 视角、使用物品、冻结周期观察 | 冻结/解冻、装备清理、死亡恢复 | PREPARATION、PROGRESS（冻结中）、END | 生存/淘汰分、靴子清理、轮间装备恢复 | 可执行 profile；原生行为待验收 |
| LaserBox | `laserbox` / 双队副本 | 视角、挥手左键射击、右键使用/瞄准 | 副本配对、射击、最多两名目标、复位 | PREPARATION（配对后）、PROGRESS（射击中）、END | 命中/淘汰分、两目标上限、第二场副本恢复 | 可执行 profile；原生行为待验收 |
| SulfurSoccer | `sulfursoccer` / 决赛或双队 | 移动、sprint、跳跃、踢球与珍珠 | 试踢、开球、珍珠冷却、击球、得分/点球 | PREPARATION（试踢/开球）、PROGRESS、END | 进球、点球、胜负和珍珠冷却；第二场清理 | 可执行 profile；原生行为待验收 |

## CI 结果判定

先执行 `npm run test:scenarios` 检查全部 profile 的合成场景。再用实际客户端、服务端与存储核对以下各项，区分直接报告和需要另外取证的结果。

- 名册与预期 Bot 完全一致，每个 Bot 在窗口终点已登录、在线、存活、世界就绪。死亡后复活须有独立记录。核对测试身份唯一且重连后不变。
- `phaseTransitions` 包含目标阶段，`injectedDisconnects` 符合本轮设置，重连后能恢复世界、队伍和回合。区分正常换服、注入掉线和意外断开。
- 逐阶段核对动作与反馈。通过 Core 或 Worker 的比赛事件、交易、世界和 Redis 核对实际机制及结算。
- Test Event 要先完成下一轮并核对结果。会话完成后执行 `stop --confirm`，等到无会话，再检查临时队伍、有效租约、世界占用与旧任务清理。

表中注明客户端场景与已核对的原生范围。原生机制、阶段掉线、计分和第二场须在对应地图上实际开局后补齐。
