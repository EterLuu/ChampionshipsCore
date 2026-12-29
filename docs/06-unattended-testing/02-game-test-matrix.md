# 无人测试游戏矩阵

本页定义全部 23 项游戏在协议客户端（`harness/protocol-client`）中的动作契约、服务端反馈证据、断线与死亡恢复细则、队伍规模回归以及多场套件验收标准。协议客户端只负责发送真实输入并记录收到的网络包，玩法判定、胜负与计分始终归 Core 和 World Worker。

## 运行模式、观察会话与阶段故障注入

比赛阶段通常按 `WAITING → VOTING → PREPARATION → COUNTDOWN → PROGRESS → END` 推进。客户端默认优先读取 [`cc:test_telemetry`](01-game-test-research.md#结构化遥测) 的阶段、轮次与角色，只有在尚未收到有效遥测帧时，才根据标题、ActionBar、聊天和窗口信号进行推断。部分游戏会跳过投票或准备环节；死亡、重生与跨服切换会单独记录连接和世界状态，实体、计分板与队伍资料用于核对真实服务端反馈。

- **观察会话（OBSERVE）**：用 `OBSERVE` 验收正式赛流程时，先完成签名租约与 AuthMe 登录确认，再使用普通管理命令建队和开赛（单局用 `/cc game start`，正式赛程用 `/cc event start`，观众另行执行 `/cc spectate`）。观察会话不代替正式队伍，也不会撤销已写入的积分，因此必须在配备独立数据库和 Redis 的隔离环境中运行。
- **阶段故障注入**：`CC_TEST_DISCONNECT_PHASES`、`CC_TEST_VOID_PHASES` 和 `CC_TEST_DEATH_PHASES` 支持逗号分隔多阶段，包含 `LOADING`、`INTRODUCTION`、`PREPARATION`、`COUNTDOWN`、`PROGRESS`、`HELD_INTERMISSION` 和 `END`。其中 `INTRODUCTION` 仅匹配遥测里 `ruleIntroduction=true` 的规则介绍准备阶段，`PREPARATION` 仅匹配普通准备阶段；没有介绍环节的游戏不会触发 `INTRODUCTION`。对于较短的阶段，验收时要核对注入回执和服务端 tick，不能只看客户端记录到的阶段名。
- **体验探针与计时检测**：开启 `CC_TEST_VERIFY_UX_PROBES=true` 后，客户端会在倒计时和轮间留场阶段做短程试走（避免一路前冲越过起点），并将结果写入 `movementProbes`（按阶段与轮次核对样本数，旁观者不产生选手试走样本）。计时异常记录在 `timerAnomalies` 中，时长一律按服务端 tick 差核验，开启调速时另外记录墙钟耗时。

## Profile 契约与执行方式

`harness/protocol-client/src/matrix.js` 声明了每项游戏的合法动作词表（`actions`）、进行阶段默认必测的特征动作（`signatureActions`）、掉线阶段、重连保留项、服务端证据类型和生命周期检查点；`src/profiles/index.js` 负责组合并驱动动作，`src/packets.js` 负责构造协议包。

所有交互目标都来自服务端下发的实体、方块和背包状态：交互前先核对距离与目标位置，挖掘或放置方块需显式开启允许修改世界。以 Bingo 为例，Bot 会在交互间隙保持走动并按节拍使用物品，只有在附近没有合适实体、已获得改世界许可且服务端给出 4.5 格内可达方块时才尝试挖掘。

- **单窗口与阶段重连断言**：CI 的单次连接校验使用 `CC_TEST_MODE=window`，完整比赛生命周期则配合自动 Core 会话。通过 `CC_TEST_DISCONNECT_PHASE`（单阶段）或 `CC_TEST_DISCONNECT_PHASES=PREPARATION,PROGRESS,END`（多阶段，每个阶段每名 Bot 仅注入一次）触发断线重连后，每名玩家报告都会写入 `phaseTransitions`、`injectedDisconnects`、`deaths`、`respawnPackets`、`mechanismPackets` 和 `reconnectHistory`（记录断线阶段、前后 UUID、世界就绪状态以及队伍和模式资料）。设置 `CC_TEST_EXPECT_RECONNECT_PHASES` 会校验指定阶段均有记录且前后 UUID 一致、世界就绪（全员注入验收见 [三阶段重连](../05-validation/07-bingo-regression.md#三阶段重连)）。

单窗口带断线和证据断言的示例：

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

- **全场聚合断言**：先检查各分片名册和每人的终态，再合并全场证据对 `CC_TEST_EXPECT_*` 做一次总校验。锁定单游戏并要求 `PROGRESS` 时，默认校验矩阵机制和特征动作计数均大于 0；手工窗口需显式传入 `CC_TEST_EXPECT_SERVER_EVIDENCE`，而 [Core 受管运行](../../harness/protocol-client/README.md#core-受管运行) 会自动补齐阶段、动作、机制、服务端反馈和至少一条 `END` 阶段的真实 `scoreboard_score`（计分板目标创建或移除不满足该条）。逐人逐轮可见性与真实入账另按 [断言与复核](../../harness/protocol-client/README.md#断言与复核) 检查。
- **管理员手工常驻联调**：使用 `resident` 模式，默认按遥测或开赛提示自动切换玩法，也可传 `CC_TEST_GAME` 锁定单游戏，管理员继续使用 Core 正常命令控制开赛与观战：

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=<token> \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/<token>.finished \
npm run connect
```

每项游戏的完整原生验收都必须覆盖以下五个关口：

1. **入场阶段（`WAITING` / `VOTING` / `COUNTDOWN`）**：全员保持在线，如有投票窗口则完成交互，并准确落入目标出生点与模式。
2. **玩法机制（`PROGRESS`）**：脚本动作真实触发该游戏核心机制，服务端返回预期的实体、物品、方块和玩法事件反馈。
3. **赛中掉线重连（`PROGRESS`）**：覆盖准备末期、赛中以及死亡或淘汰后的断线重连，核对身份、队伍、模式、装备和当前回合恢复正确。
4. **终局结算（`END`）**：核对结算状态、个人与队伍积分以及终局广播，确保同一局只结算一次。
5. **第二场洁净重启**：验证地图、临时队伍、装备、计分和 Worker 世界槽位全部恢复干净，上一场的延迟回调不会干扰新局。

## 23 项游戏动作与断言矩阵

下表与 `harness/protocol-client/src/matrix.js` 保持一一对应，列出全部 23 项游戏的命令标识、拓扑、客户端动作要点、服务端反馈、掉线阶段和终局断言：

| 游戏 | 命令标识 | 拓扑 | 客户端动作要点 | 机制与服务端反馈 | 掉线重连阶段 | 积分与结束断言 |
| --- | --- | --- | --- | --- | --- | --- |
| 速通猎人 | `minehunt` | DAILY 远程/本地 | 行走、使用绑定指南针追踪目标 | `hunter-tracking`、物品与计分板反馈 | `PROGRESS` | 胜方、耗时、战斗统计与三维度交还 |
| Bingo | `bingo` | 远程/本地 16×4 | 走动、使用物品、实体交互、按许可采集 | `task-progress`、物品与计分板、去重、连线与重生 | `PREPARATION`、`PROGRESS`、`END` | 测试积分独立、逐人结算、三维度换新与 `RELEASED` |
| TNTRun | `tntrun` | 多队分区 | 移动、疾跑、周期跳跃、挥手 | 地板消失、坠落淘汰、旁观 | `COUNTDOWN`、`PROGRESS`、`END` | 淘汰顺序、队伍排名、唯一结算与第二场重启 |
| ParkourTag | `parkourtag` | 双队副本 | 移动、疾跑、跳跃、追击视角、用道具与右键选人按钮 | 追击者分配、触碰淘汰、轮间恢复 | `PREPARATION`、`PROGRESS`、`END` | 存活与抓捕分、轮间累计与队伍恢复 |
| BattleBox | `battlebox` | 双队副本 | 右键套件告示牌、选武器、攻击、拆放羊毛 | 武器伤害、填满羊毛、回合结束与装备清理 | `COUNTDOWN`、`PROGRESS`、`END` | 回合胜负、击杀与队伍分、次轮复位 |
| LaserShowdown | `lasershowdown` | 多队分区 | 菜单选枪、瞄准左键射击、右键开镜或用技能 | 激光命中、死亡保护、旁观 | `PROGRESS`、`END` | 命中与淘汰排名、旁观恢复 |
| SkyWars | `skywars` | 多队单实例 | 移动、开箱、近战攻击与投掷物 | 连续缩圈、资源拾取、战斗淘汰与场地重置 | `PREPARATION`、`PROGRESS`、`END` | 淘汰与存活分、地图恢复与第二场 |
| SkyBlockle | `skyblockle` | 多队单实例 | 移动、开箱、近战攻击与投掷物 | 分段缩圈、乐魂骑乘、淘汰与实体清理 | `PREPARATION`、`PROGRESS`、`END` | 淘汰与存活分、实体清理与第二场 |
| TGTTOS | `tgttos` | 多队单实例 | 疾跑、跳跃、跑图移动与终点击鸡 | 完赛顺序、终点传送与轮间切图 | `COUNTDOWN`、`PROGRESS`、`END` | 个人与团队完赛分、轮间累计与切图 |
| DragonEggCarnival | `dragoneggcarnival` | 决赛两队 | 移动、跳跃、走近目标交互与折跃珍珠 | 前二准入、目标拾取提交、观众恢复 | `PREPARATION`、`PROGRESS`、`END` | 目标分与决赛胜负、非准入队拒绝 |
| ParkourWarrior | `parkourwarrior` | 分区副本 | 疾跑、跳跃、面向检查点跑酷 | 房间进入、检查点、完赛顺序 | `PREPARATION`、`PROGRESS`、`END` | 星级与完赛排名分、房间清理 |
| 人机验证 | `iamnotarobot` | 多队赛道 | 仓库采掘投桶、工地沿叉车楼梯登顶用刻刀挖灰块 | 工地看板轮次、刻刀、灰块更新 | `PROGRESS` | 逐关耗时排名与冲线分 |
| HotyCodyDusky | `hotycodydusky` | 多队分盆 | 按持鱼身份逃跑或追人传鱼、拾取两格道具、放技能、打替身 | 持鱼切换、两格补给、替身与淘汰 | `PREPARATION`、`PROGRESS`、`END` | 生存与并列奖、重连持鱼身份保留 |
| CraftingFeast | `craftingfeast` | 多队餐厅 | 按名牌找点餐顾客右键接单，配菜单后完整备料、制作、上菜与交外卖 | 顾客状态、接单、开采、上菜与外卖架 | `PREPARATION`、`PROGRESS`、`END` | 营业分、口碑与订单对账 |
| BuildMart | `buildmart` | 多队单实例 | 分批搜缓存传送门、采集材料、摆放方块与提交 | 蓝图匹配、独立补货与订单结算 | `PREPARATION`、`PROGRESS`、`END` | 星级与部分分、补货不重复与次场清理 |
| Dodgebolt | `dodgebolt` | 决赛两队 | 寻箭取箭、拉弓蓄力瞄准并放箭 | 队伍准入、箭权、缩台与回合结算 | `PREPARATION`、`PROGRESS`、`END` | 五局三胜、箭矢与场地恢复 |
| AceRace | `acerace` | 多队副本 | 疾跑、跳跃、按检查点跑圈 | 检查点、圈速排名、重生与路线恢复 | `COUNTDOWN`、`PROGRESS`、`END` | 分段与完赛排名分、次场路线恢复 |
| RiptideRush | `riptide` | 多队单实例 | 随木筏移动、疾跑与跳跃过五阶段 | 五阶段切换、木筏、落水与离筏淘汰 | `PREPARATION`、`PROGRESS`、`END` | 生存与前三名分、重连回合状态恢复 |
| 冰霜猎手 | `frosthunter` | 多队单实例 | 和平走动、按侧栏与指南针追猎、冰镐先救再补刀、预瞄射箭、缩圈回撤 | 冻结、解冻、淘汰、边界、误射、圈外停留与加时收镐 | `PREPARATION`、`PROGRESS`、`END` | 冻结归因、补刀、存活、准度与并列名次分 |
| FrostbiteConquest | `frostbite-conquest` | 多队单实例 | 寻路至开放热点、分人领补给、普攻救援与用道具 | 据点占领、双槽团队道具与失温波次返场 | `PREPARATION`、`PROGRESS`、`END` | 半区据点分、高光分与阶段重生 |
| FrostbiteShowdown | `frostbite-showdown` | 多队分区 | 瞄准射击、使用道具与冻结观察 | 冻结与解冻、直接重生、装备清理 | `PREPARATION`、`PROGRESS`、`END` | 生存与击杀排名、轮间装备恢复 |
| LaserBox | `laserbox` | 双队副本 | 菜单选枪、瞄准射击、补给与近战 | 副本配对、激光命中、两目标上限与复位 | `PREPARATION`、`PROGRESS`、`END` | 击杀与胜局分、次轮副本恢复 |
| SulfurSoccer | `sulfursoccer` | 决赛或双队 | 移动踢球、投掷珍珠与点球守门 | 试踢、开球、珍珠冷却、进球与点球 | `PREPARATION`、`PROGRESS`、`END` | 进球与点球胜负、珍珠冷却与次场清理 |

## CI 与真机结果判定

离线阶段先执行 `npm run test:scenarios` 对全部 23 项游戏的合成场景做快速回归，再结合真实客户端、服务端与数据库核对以下四项：

1. **名册与存活终态**：实际接入名册与预期 Bot 完全一致，窗口结束时全员在线、存活、世界就绪；死亡后重生必须有独立记录，测试 UUID 唯一且重连前后不变。
2. **阶段与断线区分**：`phaseTransitions` 覆盖全部目标阶段，`injectedDisconnects` 与配置一致，重连后世界、队伍和回合恢复正确；报告中明确区分正常跨服、主动注入断线和意外掉线。
3. **双向机制核对**：逐阶段核对客户端动作与服务端反馈，并对照 Core 与 Worker 的比赛事件、交易表、世界状态与 Redis 流验证真实机制和结算。
4. **赛程推进与收尾**：测试赛程需跑完后续轮次再核对累计成绩；会话结束后执行 `stop --confirm` 直到 `status` 回到 `none`，确认临时队、有效租约、世界占用和旧定时任务全部清除。

## 23 项游戏的断线、死亡与落空恢复细则

下表细化 [逐游戏重连表](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)，22 项手动或正式项目与 DAILY 速通猎人分别验证，验收时分开记录断线、落空、死亡、死亡同 tick 退出、隐身后退出，以及边界救回与真实死亡：

- **赛前与介绍**：`SCHEDULE_COUNTDOWN` 保留登记名册，`LOADING` 等待世界挂载完成后完成准入，`INTRODUCTION` 使用介绍位置与教学装备并在结束时切入准备点；三个阶段均不得因断线提前淘汰（普通项目按名册准入，决赛首场仍核验双方全员在线）。
- **准备、倒计时与进行中**：下表 `PREPARATION` 与 `COUNTDOWN` 两列均要求重连和自动重生恢复参赛；`PROGRESS` 含冷却的项目需等冷却到期后再核对复活；“淘汰”表示只结算一次并在本轮场内转为真实旁观、禁止继续交互（冰霜猎手另需复核出局后仍正常结算既有冻结和准度奖励）。
- **结算与轮间**：所有游戏的 `END` 均保留结算与场内状态，`HELD_INTERMISSION` 按赛程留场。跨轮离线不能阻塞已登记队伍，新一轮开赛同时解除在线与离线成员的上一轮参赛旁观身份，并重新核对出生点、装备、得分资格和真实输入；末轮释放后允许回厅。

| 游戏 | `PREPARATION` | `COUNTDOWN` | `PROGRESS` 断线重连 | `PROGRESS` 死亡或落空 | 续玩装备与状态 |
| --- | --- | --- | --- | --- | --- |
| AceRace | 准备点 | 起点 | 当前检查点 | 检查点 | 队甲以及当前路段的三叉戟或鞘翅 |
| BattleBox | 选装区 | 队伍笼 | 脱战回笼保留血量上限与余物，战斗中掉线淘汰 | 越界回笼，死亡淘汰 | 剑、弓、队甲与选装（受击 200 tick 内或仍受伤时核对击杀） |
| Bingo | 等待或准备点 | 队伍落点 | 返回登记的本场世界 | 有效床或重生锚，否则回本局落点 | 卡片、指南针与工具（分别验 LOCAL 与 REMOTE） |
| BuildMart | 队伍基地 | 基地 | 恢复基地或工作区 | 资源枢纽传送点 | 采集工具、鞘翅、地图（资源枢纽禁飞） |
| CraftingFeast | 厨房 | 厨房 | 本队厨房 | 本队厨房 | 不可破坏工具、配方与队伍订单进度 |
| Dodgebolt | 本队半场 | 本队半场 | 存活者暂停并回原位待裁判恢复 | 暂停中回暂停点，正赛死亡淘汰 | 已发放的弓并保留箭权 |
| DragonEggCarnival | 队伍平台 | 队伍平台 | 续原冷却或回平台 | 首死 5 秒，之后每次加 5 秒上限 30 秒 | 生存模式、剑、弓、镐、护甲及已得水晶增益 |
| FrostHunter | 队伍出生点 | 队伍出生点 | 和平期回出生点，追猎开始后离线则本轮旁观 | 死亡或跌出下界限淘汰，冻结中出局核对归因 | 追猎期发弓、冰镐、地图、指南针与队甲，加时收镐，下轮重新准入 |
| FrostbiteConquest | 队伍出生点 | 队伍出生点 | 续波次冷却与终局返场限制 | 按本轮返场次数与冷却复活 | 队甲与战术地图 |
| FrostbiteShowdown | 队伍出生点 | 队伍出生点 | 各模式允许续玩 | 冻结时结算一次击杀并保留热量 | 头盔与护腿（不刷新保护） |
| HotyCodyDusky | 分盆出生点 | 原盆出生点 | 开赛时仍离线排除，赛中掉线淘汰 | 边界救回或死亡淘汰 | 队甲、持鱼资格与原盆编号 |
| IAmNotARobot | 本队赛道 | 当前房间 | 恢复当前房间 | 恢复当前房间 | 按房间恢复道具与操作权，不跨队复制 |
| LaserBox | 教学本道或本队出生点 | 本队出生点 | 正赛与教学各续原冷却 | 正赛 80 tick 与教学独立冷却 | 激光武器、弹药与队甲（教学禁跨对命中） |
| MineHunt | DAILY 阵营落点 | 速通者出发、猎人等待 | 60 秒宽限内恢复原阵营与本场世界 | 猎人重生，速通者死亡旁观 | 猎人指南针、冻结期限与阵营状态 |
| LaserShowdown | 分区出生点 | 分区出生点 | 续用原死亡截止 tick | 冷却后回分区出生点 | 枪械、弹药与选枪状态 |
| ParkourTag | 选人区 | 追逐或逃生笼 | 追逐者续玩，逃生者淘汰 | 追逐者回起点，逃生者死亡淘汰不虚构抓捕者 | 羽毛或追踪道具与发光关系 |
| ParkourWarrior | 起点 | 起点 | 当前检查点 | 当前检查点（完赛者旁观） | 队靴、分支返回工具与显隐 |
| RiptideRush | 教学或起点 | 赛道起点 | 淘汰留观 | 教学救回或正赛淘汰 | 当前关道具与木筏状态 |
| SkyBlockle | 队伍岛 | 队伍笼 | 淘汰留观 | 淘汰留观 | 生存模式、队靴与原物品 |
| SkyWars | 队伍岛 | 队伍笼 | 淘汰留观 | 淘汰留观 | 生存模式、队靴与原物品 |
| SulfurSoccer | 队伍位置 | 队伍位置 | 回场或暂停位置 | 同重连 | 常规珍珠冷却，点球按门将身份恢复 |
| TGTTOS | 准备点 | 赛道起点 | 未到达回起点 | 未到达回起点，已到达旁观 | 按模式恢复船、镐与方块、鞘翅或队甲 |
| TNTRun | 准备点 | 本轮起点 | 淘汰留观 | 淘汰留观 | 非介绍阶段鞘翅、队靴与胸甲 |

`faultRecoveries` 分别记录首次安全落点、同轮旁观、同轮续玩和下一轮续玩，要求全部存活、坐标有限、Y 不低于世界下界且场次与轮次匹配；续玩者必须恢复 `PLAYER` 身份、对应装备、至少 1 格连续水平位移和新增动作（遇到位置修正或换世界重新取位移原点；仅主动注入的 `-70` 虚空落点及紧随的同世界单次救援可排除在重复传送告警之外）。同时满足三条全局红线：

- 死亡事件同步裁定，重连先完成活体原生复活再传送、设模式和发装备；冷却期内禁止推进玩法，复活后可正常操作。
- 同世界达到 3 格的传送触发 Blink-Cut，冷却复活保持先隐藏、落地给装备再显身，并按角色核对 Tab、隐身与观众视角。
- 隐身或旁观中离线并跨过终局后重连回厅时 `dirtyLobby` 严格为 0，区分跨维临时保护与永久无敌，迟到旧回调不能重新隐藏新连接。

## 队伍规模与轮空回归

隔离套件内置四组队伍规模场景，全程保持 68 个签名连接在线（64 个参赛席位加 4 名外部观众）：

- **`four-teams`、`eight-teams` 与 `sixteen-teams`**：分别校验 16 票、32 票和 64 票的正式投票与 4 名观众，三项双队配对游戏依次跑 3 轮（并发 2 场）、7 轮（并发 4 场）和 15 轮（并发 8 场）。仅当隔离服带 `-Dcc.test.suite=true` 且 16 队 64 人全部通过有效测试租约与身份校验时，才按抽签顺序完整跑满 15 轮并核对每项 120 组不重复对手（常规正式赛仍遵守 9 轮上限与后半程积分配对）。多队游戏核对赛道、餐厅、分区与远端 Bingo（16 队空岛乱斗默认选图 `sample_large`），8 队套件另在激光乱斗叠加故障注入；三项总榜前二决赛后，每组都执行 16 人 DAILY 速通猎人。
- **`extreme-rosters`**：依次验证 5 支满员队、5 支人数为 4/3/2/1/4 的非满员队以及两组 4/3/2/1 的 8 队跑酷追击赛。5 队手动配对被拒后立即验证副本空闲，正式赛逐轮比对队籍、轮空旁观模式、积分和交手记录；缺员决赛指定单人队对三人队；速通猎人单独通过 DAILY 排队验证 2、3、5、7 人分队。

运行前按 [多场回归套件](../../harness/protocol-client/README.md#多场回归套件) 重建测试观察器并准备 68 个签名连接。注意套件在组间重新导入测试队伍时会清空隔离服积分，切勿在生产环境执行；人机验证在套件中由测试观察器注入关卡输入与拼合完成回调以验证房间推进和缺席搭档处理，真实操作手感与关卡物理仍需在原生服单独验收。

## 多场回归套件与旁观矩阵

冰霜猎手没有默认发布地图，只有通过 `--maps` 指定 `{"frosthunter":"<已发布地图名>"}` 后，`all-games`、`faults` 和四组队伍规模套件才会安排 `game-frosthunter`（验收时核对租赁地图通道全帧，并将 [冰霜猎手六种动作与四种服务端反馈](../../harness/protocol-client/src/profiles/README.md#游戏行为脚本) 分开计数）。

准备好专用隔离 Paper、测试观察器、空赛事库和签名身份后，从 `harness/protocol-client` 执行：

```bash
npm run suite -- --suite=spectator --host=127.0.0.1 --port=35565 --rcon-port=35575 --report-dir="$(mktemp -d /tmp/cc-spec.XXXXXXXX)"
```

`--suite` 可替换为 `ux`、`all-games`、`faults`、`championship` 以及上述四组队伍规模套件（其中 `championship` 会重置和撤销正式成绩，仅限隔离环境）。旁观套件核心选择器如下：

| 选择器 | 重点核对项 |
| --- | --- |
| `game-battlebox` | 严格观战拒绝、观战菜单与命令、夜视、速度调节、选人传送、换副本、断线重连、退出观赛、背包清理与完整 Tab |
| `game-lasershowdown`、`game-buildmart` | 两次打开场地选择器，分别核对分区坐标与队伍基地坐标 |
| `game-skyblockle` | 外部观众与淘汰者同站乐魂背部、怪物仇恨隔离、同线箭矢/雪球/珍珠穿透，以及近战客户端追踪与服务端受击隔离 |
| `game-laserbox`、`game-bingo` | 激光束穿透旁观者、本地 Bingo 怪物不索敌旁观者 |
| `event-tntrun`、`event-tgttos`、`event-battlebox` | 首轮单次准入、轮间保护、自动跟轮换场与终局释放（BattleBox 同步验证淘汰者指南针与次轮复出） |
| `game-dodgebolt` | 严格规则下的 8 名决赛选手、56 名其他队员、外部观众以及三局完整清理 |

验收普通观众准入时需确保权限真实：普通观众仅允许在准备、倒计时和进行中主动加入（介绍使用准备阶段的介绍标记），加载、结算和轮间留场阶段则核对已有身份的自动接续，严禁通过临时提升管理员权限来伪造普通观众的准入样本。
