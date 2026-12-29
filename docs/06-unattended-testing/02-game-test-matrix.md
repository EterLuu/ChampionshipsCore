# 无人测试游戏矩阵

本页定义 23 项游戏在协议客户端（`harness/protocol-client`）中的动作契约、断线重连恢复预期、队伍规模回归以及多场套件验收项。客户端负责发送真实输入和记录服务端反馈包，玩法判定、胜负与计分始终归 Core 和 Worker。

## 运行模式与阶段故障注入

客户端默认按 [`cc:test_telemetry`](01-game-test-research.md#结构化遥测) 识别阶段（`WAITING → VOTING → PREPARATION → COUNTDOWN → PROGRESS → END`），无遥测时才从标题、ActionBar、聊天和窗口推断：

- `src/matrix.js` 声明每个游戏的阶段动作（`actions`）、默认必测特征动作（`signatureActions`）、掉线阶段、重连保留项和服务端证据类型；`src/profiles/index.js` 执行动作，`src/packets.js` 构造发包。
- `CC_TEST_DISCONNECT_PHASES`、`CC_TEST_VOID_PHASES` 和 `CC_TEST_DEATH_PHASES` 支持逗号分隔多阶段（含 `LOADING`、`INTRODUCTION`、`PREPARATION`、`COUNTDOWN`、`PROGRESS`、`HELD_INTERMISSION`、`END`），每个目标阶段每名 Bot 注入一次，并在 `reconnectHistory` 记录断线前后 UUID、世界就绪与队伍/模式恢复。
- `CC_TEST_VERIFY_UX_PROBES=true` 启用倒计时和轮间移动挑战探针与计时异常检测（`movementProbes`、`timerAnomalies`）。

单窗口带断线断言示例：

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

管理员手工联调可使用常驻模式：

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=<token> \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/<token>.finished \
npm run connect
```

每个游戏完整验收覆盖五个关口：`WAITING/VOTING/COUNTDOWN` 正常入场 → `PROGRESS` 触发真实机制 → `PROGRESS` 断线重连恢复角色与进度 → `END` 唯一结算与计分板更新 → 第二场干净重启且无旧回调干扰。

## 23 项游戏动作与断言矩阵

| 游戏 | 命令标识 | 拓扑 | 客户端动作要点 | 机制与服务端反馈 | 掉线重连阶段 | 积分与结束断言 |
| --- | --- | --- | --- | --- | --- | --- |
| 速通猎人 | `minehunt` | DAILY 远程/本地 | 行走、使用绑定指南针追踪 | `hunter-tracking`、物品与计分板 | `PROGRESS` | 胜方、耗时、战斗统计与三维度交还 |
| Bingo | `bingo` | 远程/本地 16×4 | 走动、用物品、实体交互、按许可挖掘 | `task-progress`、去重、连线、死亡重生 | `PREPARATION`、`PROGRESS`、`END` | 测试积分独立、三维度换新与 `RELEASED` |
| TNTRun | `tntrun` | 多队分区 | 移动、疾跑、周期跳跃、挥手 | 地板消失、坠落淘汰、旁观 | `COUNTDOWN`、`PROGRESS`、`END` | 淘汰顺序、队伍排名与第二场重启 |
| ParkourTag | `parkourtag` | 双队副本 | 移动、疾跑、跳跃、追击视角、道具与选人按钮 | 追逐分配、触碰淘汰、轮间恢复 | `PREPARATION`、`PROGRESS`、`END` | 存活与抓捕分、轮间累计与恢复 |
| BattleBox | `battlebox` | 双队副本 | 选装告示牌、选武器、攻击、拆放羊毛 | 武器伤害、填满羊毛、回合重置 | `COUNTDOWN`、`PROGRESS`、`END` | 回合胜负、击杀分与次轮恢复 |
| LaserShowdown | `lasershowdown` | 多队分区 | 选枪、瞄准左键射击、右键开镜/技能 | 激光命中、重生保护、旁观 | `PROGRESS`、`END` | 命中/击杀排名与旁观恢复 |
| SkyWars | `skywars` | 多队单实例 | 移动、开箱、近战与投掷物 | 连续缩圈、战斗淘汰与重置 | `PREPARATION`、`PROGRESS`、`END` | 淘汰/存活分、地图恢复与次场 |
| SkyBlockle | `skyblockle` | 多队单实例 | 移动、开箱、近战与投掷物 | 分段缩圈、乐魂、淘汰与重置 | `PREPARATION`、`PROGRESS`、`END` | 淘汰/存活分、实体清理与次场 |
| TGTTOS | `tgttos` | 多队单实例 | 疾跑、跳跃、跑图与击打终点鸡 | 完赛顺序、传送与轮间切图 | `COUNTDOWN`、`PROGRESS`、`END` | 个人与团队完赛分、地图切换 |
| DragonEggCarnival | `dragoneggcarnival` | 决赛两队 | 移动、跳跃、走近目标交互与折跃珍珠 | 前二准入、目标推进、观众恢复 | `PREPARATION`、`PROGRESS`、`END` | 决赛胜负、非准入队拒绝 |
| ParkourWarrior | `parkourwarrior` | 多队副本 | 疾跑、跳跃、面向检查点跑酷 | 房间进入、检查点与完赛 | `PREPARATION`、`PROGRESS`、`END` | 星级与完赛分、房间清理 |
| 人机验证 | `iamnotarobot` | 多队赛道 | 仓库采掘投桶、工地沿叉车楼梯登顶用刻刀挖灰块 | 看板轮次、刻刀、灰块更新 | `PROGRESS` | 逐关耗时排名与冲线分 |
| HotyCodyDusky | `hotycodydusky` | 多队分盆 | 逃跑/追人传鱼、拾取两格道具、用第 5 格技能、打替身 | 持鱼切换、替身、淘汰 | `PREPARATION`、`PROGRESS`、`END` | 生存与并列奖、重连持鱼身份 |
| CraftingFeast | `craftingfeast` | 多队餐厅 | 寻点餐顾客右键接单，带菜单时完整备料、制作、上菜与交外卖 | 顾客状态、接单、制作、外卖架 | `PREPARATION`、`PROGRESS`、`END` | 营业分、口碑与订单对账 |
| BuildMart | `buildmart` | 多队单实例 | 寻传送门采集、摆放方块与提交 | 蓝图匹配、独立补货与订单结算 | `PREPARATION`、`PROGRESS`、`END` | 星级与部分分、次场清理 |
| Dodgebolt | `dodgebolt` | 决赛两队 | 取箭、拉弓瞄准与放箭 | 队伍准入、射箭缩台与回合结算 | `PREPARATION`、`PROGRESS`、`END` | 五局三胜、箭权与场地恢复 |
| AceRace | `acerace` | 多队副本 | 疾跑、跳跃、按检查点跑圈 | 检查点、圈速、重生与地图恢复 | `COUNTDOWN`、`PROGRESS`、`END` | 分段与完赛分、次场路线恢复 |
| RiptideRush | `riptide` | 多队单实例 | 随木筏移动、疾跑与跳跃过关 | 穿越、解题、停顿、节奏与离筏淘汰 | `PREPARATION`、`PROGRESS`、`END` | 生存与前三名分、轮间恢复 |
| 冰霜猎手 | `frosthunter` | 多队单实例 | 和平走动、按侧栏与指南针追猎、冰镐先救再补刀、缩圈回撤 | 冻结、解冻、淘汰、边界与加时收镐 | `PREPARATION`、`PROGRESS`、`END` | 冻结/补刀/存活/准度与名次分 |
| FrostbiteConquest | `frostbite-conquest` | 多队单实例 | 寻开放热点、分人拿补给、普攻救援与用道具 | 据点占领、双槽道具与波次返场 | `PREPARATION`、`PROGRESS`、`END` | 半区据点分与个人高光分 |
| FrostbiteShowdown | `frostbite-showdown` | 多队分区 | 瞄准射击、使用道具与冻结观察 | 冻结/解冻、直接重生与装备清理 | `PREPARATION`、`PROGRESS`、`END` | 击杀排名、轮间装备恢复 |
| LaserBox | `laserbox` | 双队副本 | 选枪、瞄准射击、使用补给与近战 | 副本配对、激光命中与两目标上限 | `PREPARATION`、`PROGRESS`、`END` | 击杀/胜局分、次轮副本恢复 |
| SulfurSoccer | `sulfursoccer` | 决赛两队 | 移动踢球、投掷珍珠与点球守门 | 试踢、开球、珍珠冷却、进球与点球 | `PREPARATION`、`PROGRESS`、`END` | 进球/点球胜负与珍珠冷却清理 |

## 23 项游戏的断线、死亡与落空恢复细则

下表细化 [逐游戏重连表](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)。其中 `SCHEDULE_COUNTDOWN`、`LOADING`、`INTRODUCTION` 三阶段均不得因断线提前淘汰；`END` 与 `HELD_INTERMISSION` 留场至终局释放；新轮开赛统一解除上一轮离场旁观身份：

| 游戏 | `PREPARATION` | `COUNTDOWN` | `PROGRESS` 断线重连 | `PROGRESS` 死亡或落空 | 续玩装备与状态 |
| --- | --- | --- | --- | --- | --- |
| AceRace | 准备点 | 起点 | 当前检查点 | 检查点 | 队甲、当前路段三叉戟或鞘翅 |
| BattleBox | 选装区 | 队伍笼 | 脱战回笼保留血量与余物，战斗掉线淘汰 | 越界回笼，死亡淘汰 | 剑、弓、队甲与选装（受击 200 tick 内核对击杀） |
| Bingo | 等待/准备点 | 队伍落点 | 返回本场世界 | 有效床/锚或本局落点 | 卡片、指南针与工具（分别验 LOCAL 与 REMOTE） |
| BuildMart | 队伍基地 | 基地 | 恢复基地或工作区 | 资源大厅传送点 | 采集工具、鞘翅、地图（大厅禁飞） |
| CraftingFeast | 厨房 | 厨房 | 本队厨房 | 本队厨房 | 不可破坏工具、配方与队伍订单进度 |
| Dodgebolt | 本队半场 | 本队半场 | 存活者暂停并回原位待裁判恢复 | 暂停回暂停点，正赛死亡淘汰 | 弓与箭权 |
| DragonEggCarnival | 队伍平台 | 队伍平台 | 续原冷却或回平台 | 首死 5 秒每次 +5 秒上限 30 秒 | 生存模式、武器装备与水晶增益 |
| FrostHunter | 队伍出生点 | 队伍出生点 | 和平期回出生点，追猎开始后离线旁观 | 死亡或落界淘汰，冻结中出局计归因 | 追猎弓、冰镐、地图、指南针与队甲（加时收镐） |
| FrostbiteConquest | 队伍出生点 | 队伍出生点 | 续波次冷却与终局限制 | 按波次返场 | 队甲与战术图 |
| FrostbiteShowdown | 队伍出生点 | 队伍出生点 | 允许续玩 | 冻结只结一次击杀、保留热量 | 头盔、护腿（不刷保护） |
| HotyCodyDusky | 分盆出生点 | 原盆出生点 | 开赛仍离线排除，赛中掉线淘汰 | 边界救回或死亡淘汰 | 队甲、持鱼资格与原盆号 |
| IAmNotARobot | 本队赛道 | 当前房间 | 恢复当前房间 | 恢复当前房间 | 当前关道具与操作权 |
| LaserBox | 教学本道或出生点 | 本队出生点 | 正赛与教学各续原冷却 | 正赛 80 tick 与教学独立冷却 | 枪械、弹药与队甲（教学禁跨对命中） |
| MineHunt | DAILY 阵营落点 | 速通者出发/猎人等待 | 60 秒宽限内恢复阵营与世界 | 猎人重生，速通者死亡旁观 | 猎人指南针、冻结期限与阵营 |
| LaserShowdown | 分区出生点 | 分区出生点 | 续原死亡截止 tick | 冷却后回分区出生点 | 枪械、弹药与选枪状态 |
| ParkourTag | 选人区 | 追逐/逃生笼 | 追逐者续玩，逃生者淘汰 | 追逐回起点，逃生死亡淘汰不造假抓捕 | 羽毛/追踪道具与发光关系 |
| ParkourWarrior | 起点 | 起点 | 当前检查点 | 当前检查点（完赛者旁观） | 队靴、分支返回工具与显隐 |
| RiptideRush | 教学或起点 | 赛道起点 | 淘汰留观 | 教学救回或正赛淘汰 | 当前关道具与木筏状态 |
| SkyBlockle | 队伍岛 | 队伍笼 | 淘汰留观 | 淘汰留观 | 生存模式、队靴与原物品 |
| SkyWars | 队伍岛 | 队伍笼 | 淘汰留观 | 淘汰留观 | 生存模式、队靴与原物品 |
| SulfurSoccer | 队伍位置 | 队伍位置 | 回场或暂停点 | 同重连 | 珍珠冷却，点球按门将身份恢复 |
| TGTTOS | 准备点 | 赛道起点 | 未到回起点 | 未到回起点，已到旁观 | 按模式恢复船/镐方块/鞘翅/队甲 |
| TNTRun | 准备点 | 本轮起点 | 淘汰留观 | 淘汰留观 | 非介绍阶段鞘翅与队甲 |

故障恢复报告 `faultRecoveries` 需确保存活、坐标有限、场次轮次匹配且续玩后有连续位移和新增动作；死亡同步记账、3 格 Blink-Cut、隐藏复活和 `dirtyLobby=0` 为全局统一红线。

## 队伍规模与轮空回归

隔离服内置四组队伍规模套件（均保持 68 连接在线：64 参赛位 + 4 名外部观众）：

- `four-teams` / `eight-teams` / `sixteen-teams`：分别检验 16 / 32 / 64 票、配对项目 3 / 7 / 15 轮（并发 2 / 4 / 8 场；隔离服带 `-Dcc.test.suite=true` 且 16×4 全过租约时验证完整 15 轮 120 组对手）、全多队游戏（16 队空岛乱斗默认 `sample_large`）、三项决赛和 16 人 DAILY 速通猎人。
- `extreme-rosters`：覆盖 5 队满员轮空、5 队与 8 队非满员（4/3/2/1）阵容、手动奇数队拒签后副本空闲、单人对三人决赛，以及 2 / 3 / 5 / 7 人 DAILY 速通猎人。

## 多场回归套件与旁观矩阵

按 [多场回归套件](../../harness/protocol-client/README.md#多场回归套件) 准备好隔离 Paper、测试观察器和签名身份后，从 `harness/protocol-client` 执行：

```bash
npm run suite -- --suite=spectator --host=127.0.0.1 --port=35565 --rcon-port=35575 --report-dir="$(mktemp -d /tmp/cc-spec.XXXXXXXX)"
```

`--suite` 支持 `spectator`、`ux`、`all-games`、`faults`、`championship` 及上述四组队伍规模套件（冰霜猎手需通过 `--maps` 指定已发布地图名）。旁观套件核心覆盖：

| 选择器 | 重点核对项 |
| --- | --- |
| `game-battlebox` | 严格观战拒绝、菜单与命令、夜视、速度、选人、换副本、重连、退出、背包与 Tab |
| `game-lasershowdown`、`game-buildmart` | 二次打开选择器核对分区与基地坐标 |
| `game-skyblockle` | 外部观众与淘汰者同站乐魂背、怪物仇恨、投射物穿透和近战追踪隔离 |
| `game-laserbox`、`game-bingo` | 激光穿透旁观者、本地 Bingo 怪物不索敌旁观者 |
| `event-tntrun`、`event-tgttos`、`event-battlebox` | 首轮准入、轮间保护、自动续轮与终局释放（含淘汰者指南针与次轮复出） |
| `game-dodgebolt` | 严格规则下 8 名决赛选手、56 名其他队员、观众与三局清理 |
