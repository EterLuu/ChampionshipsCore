# 游戏接入、机制组合与地图开发

本文是维护现有玩法和接入新游戏的核心开发索引。给已有游戏新增机制时，先在下方两张总表定位对应的 Manager、Slot、VenueLayout、BoutFlow 与 Session，再沿地图、开局、运行和结算核对全部调用方；接入全新游戏时，按文中的注册骨架、分区算法、规则介绍与 DAILY 规范补齐代码、配置、文档和测试。运营开局说明见 [比赛启动指南](../02-games/02-game-start.md)，运行时状态机与并发边界见 [比赛生命周期](07-match-lifecycle.md)。

## 游戏接入表

全部 23 项游戏在 `config/games.yml` 和 `config/rules.yml` 的 `games` 节点下，统一使用 `GameTypeEnum.configurationName()` 返回的 PascalCase 枚举名。`GamesConfig` 按此键读取 `enabled`、`formal-maps`、`leaderboard-sync`、`daily`、`rules` 和 `scoring`（例如跑酷追击次数上限位于 `games.ParkourTag.rules.max-chaser-times`）。命令与补全统一取 `commandName()`，模板目录由 `MapTemplateId.gameDirectory` 决定，中文显示名见 [游戏指南](../02-games/01-games.md)。

| 枚举 | 命令 | 启动类型 | 内部分区 | 正式轮次 | DAILY 适配器 | 主要入口与注意事项 |
| --- | --- | --- | --- | --- | --- | --- |
| `Bingo` | `bingo` | 多队 | 否 | 按序 | 有 | `BingoManager`、`BingoSession`。三维度共用题卡和计分，远端由执行路由分派 |
| `ParkourTag` | `parkourtag` | 双队副本 | 否 | 配对 | 无 | `ParkourTagManager`、`ParkourTagSession`。每副本两条追击路线，核对整场追击次数 |
| `BattleBox` | `battlebox` | 双队副本 | 否 | 配对 | 无 | `BattleBoxManager`、`BattleBoxSession`。每对独占平移副本，同批预热后放行 |
| `TNTRun` | `tntrun` | 多队 | 是 | 首图三轮 | 无 | `TNTRunManager`、`TNTRunSession`。按启用塔楼轮转出生点，限制地板扫描与 TNT 雨 |
| `LaserShowdown` | `lasershowdown` | 多队 | 是 | 首图三轮 | 有 | `LaserShowdownManager`、`LaserShowdownSession`。按出生池负载分席，日常随机一区 |
| `SkyWars` | `skywars` | 多队 | 否 | 按序 | 无 | `SkyIslandManager`、`SkyIslandSession`。共用空岛实现，独立加载乱斗规则与地图池 |
| `SkyBlockle` | `skyblockle` | 多队 | 否 | 按序 | 无 | `SkyIslandManager`、`SkyIslandSession`。独立加载生存战规则、坐骑与地图池 |
| `TGTTOS` | `tgttos` | 多队 | 否 | 按序 | 无 | `TGTTOSManager`、`TGTTOSSession`。方块动画绑定本次地形快照 |
| `DragonEggCarnival` | `dragoneggcarnival` | 决赛 | 否 | 决赛 | 有 | `DragonEggCarnivalManager`、`DragonEggCarnivalSession`。日常由两支临时队伍进入，准备阶段等待龙生成 |
| `ParkourWarrior` | `parkourwarrior` | 多队 | 否 | 按序 | 有 | `ParkourWarriorManager`、`ParkourWarriorSession`。同图副本隔离路线进度，日常可单人 |
| `HotyCodyDusky` | `hotycodydusky` | 多队 | 是 | 循环三轮 | 无 | `HotyCodyDuskyManager`、`HotyCodyDuskySession`。正式赛限配置池，分盆传鱼、全局计分 |
| `BuildMart` | `buildmart` | 多队 | 否 | 按序 | 无 | `BuildMartManager`、`BuildMartSession`。按本局队数生成地块，共用材料区 |
| `Dodgebolt` | `dodgebolt` | 决赛 | 否 | 决赛 | 无 | `DodgeboltManager`、`DodgeboltSession`。多局累计胜场，胜方展示后结算 |
| `AceRace` | `acerace` | 多队 | 否 | 按序 | 有 | `AceRaceManager`、`AceRaceSession`。同图副本独立计圈、跳板和显隐，日常可单人 |
| `RiptideRush` | `riptide` | 多队 | 否 | 循环三轮 | 无 | `RiptideRushManager`、`RiptideRushSession`。按赛程和轮次接管预建赛道，连续过段 |
| `FrostbiteShowdown` | `frostbite-showdown` | 多队 | 是 | 循环三轮 | 无 | `FrostbiteManager`、`FrostbiteSession`。按轮次交叉分席，各区共用结果 |
| `FrostHunter` | `frosthunter` | 多队 | 否 | 循环三轮 | 无 | `FrostHunterManager`、`FrostHunterSession`。2 至 16 队同场，按存活人数与出局时刻排名，并列均分 |
| `FrostbiteConquest` | `frostbite-conquest` | 多队 | 否 | 循环三轮 | 无 | `ConquestManager`、`ConquestSession`。2 至 16 队，每队至多四个登记席位 |
| `LaserBox` | `laserbox` | 双队副本 | 否 | 配对 | 无 | `LaserBoxManager`、`LaserBoxSession`。赛程内保留选择，换副本仍可读取 |
| `SulfurSoccer` | `sulfursoccer` | 决赛 | 否 | 决赛 | 无 | `SulfurSoccerManager`、`SulfurSoccerSession`。每队一至四人，按冠军判定推进 |
| `CraftingFeast` | `craftingfeast` | 多队 | 是 | 按序 | 有 | `CraftingFeastManager`、`CraftingFeastSession`。每队一间餐厅，首轮可用 `FeastLesson` 教学 |
| `IAmNotARobot` | `iamnotarobot` | 多队 | 是 | 按序 | 无 | `RobotManager`、`RobotSession`。每队四席，按队序独占赛道 |
| `MineHunt` | `minehunt` | 多队 | 否 | 仅日常 | 有 | `MineHuntManager` 按阵营冻结名册和运行参数，两个阵营使用本场独立的三维度 |

正式轮次规则说明：“按序”表示每张配置图各打一轮；“首图三轮”表示连续打满第一张图三轮；“循环三轮”按配置池顺序循环取满三轮；“配对”的总轮数在偶数队时为 `min(9, 队数 - 1)`、奇数队时为 `min(9, 队数)`（每轮一队轮空），前半程向上取整预排循环赛、后半程按累计胜负与历史交手重排（管理员点名容量不足的图时展开批次）；“决赛”由 `FinaleStart` 单独启动。表内 DAILY 列的“有”仅代表已实现程序适配器，是否对玩家开放还取决于游戏总开关、`daily.enabled`、大厅模式与可用场地，详见 [自由游玩模式](../02-games/04-daily-mode.md)。

本节的七列表直接由 `FormalEventMapResolverTest` 与 `scripts/check-docs.py` 自动解析校验，修改或新增游戏时必须保持列名、枚举名和取值严格同步，其他补充表格请放在独立的二级标题下。

## 二十三项游戏场地与会话架构矩阵

下表按 `GameTypeEnum` 顺序列出全部 23 项游戏的本地和远程装配结构。“Manager 与 Slot”列标明实际构造的槽位类型，“VenueLayout 与 SubArenaPolicy”列标明空间几何与分区策略，“BoutFlow”仅负责单次准入内的局内推进，与上表的正式赛程轮次相互独立。

| 游戏枚举 | Manager 与 Slot | VenueLayout 与 SubArenaPolicy | BoutFlow | Session 与 Events | Sidebar 与展示 |
| --- | --- | --- | --- | --- | --- |
| `Bingo` | `BingoManager`、`BingoSlot`（远端 `RemoteWorldManager`、`RemoteBingoSlot`） | `BingoVenue` 或远端 `RemoteClusterVenue` / `NONE` | `SingleBoutFlow`（仅本地） | `BingoSession`、`BingoEvents`（远端 `WorkerMatchSession`、`WorkerListener`） | `BingoSidebar`（远端 `WorkerSidebar`） |
| `ParkourTag` | `ParkourTagManager`、`ArenaSlot` | `DualTrackPairedVenue` / `NONE` | `PairedDuelBoutFlow` | `ParkourTagSession`、`ParkourTagEvents` | `ParkourTagSidebar`（双方对阵） |
| `BattleBox` | `BattleBoxManager`、`ArenaSlot` | `PairedCopyVenue` / `NONE` | `PairedDuelBoutFlow` | `BattleBoxSession`、`BattleBoxEvents` | `BattleBoxSidebar`（双方对阵） |
| `TNTRun` | `TNTRunManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `TNTRunSession`、`TNTRunEvents` | `TNTRunSidebar`（存活人数与降雨倒计时） |
| `LaserShowdown` | `LaserShowdownManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `LaserShowdownSession`、`LaserShowdownEvents` | `LaserShowdownSidebar`（击杀数） |
| `SkyWars` | `SkyIslandManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `SkyIslandSession`、`SkyIslandEvents` | `SkyIslandSidebar`（存活人数与队数） |
| `SkyBlockle` | `SkyIslandManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `SkyIslandSession`、`SkyIslandEvents` | `SkyIslandSidebar`（存活人数与队数） |
| `TGTTOS` | `TGTTOSManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `TGTTOSSession`、`TGTTOSEvents` | `TGTTOSSidebar`（抵达人数） |
| `DragonEggCarnival` | `DragonEggCarnivalManager`、`DragonEggCarnivalSlot` | `SingleArenaVenue` / `NONE` | `PairedDuelBoutFlow` | `DragonEggCarnivalSession`、`DragonEggCarnivalEvents` | `DragonEggCarnivalSidebar`（双方积分） |
| `ParkourWarrior` | `ParkourWarriorManager`、`ArenaSlot` | `MultiplexedTrackVenue` / `NONE` | `SingleBoutFlow` | `ParkourWarriorSession`、`ParkourWarriorEvents` | `ParkourWarriorSidebar`（主线与支线） |
| `HotyCodyDusky` | `HotyCodyDuskyManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `HotyCodyDuskySession`、`HotyCodyDuskyEvents` | `HotyCodyDuskySidebar`（波次状态与持鱼者） |
| `BuildMart` | `BuildMartManager`、`ArenaSlot` | `HubAndTeamPlotsVenue` / `NONE` | `SingleBoutFlow` | `BuildMartSession`、`BuildMartEvents` | `BuildMartSidebar`（星级与金色蓝图） |
| `Dodgebolt` | `DodgeboltManager`、`DodgeboltSlot` | `SingleArenaVenue` / `NONE` | `MultiBoutMatchFlow` | `DodgeboltSession`、`DodgeboltEvents` | `DodgeboltSidebar`（局号与双方胜场） |
| `AceRace` | `AceRaceManager`、`ArenaSlot` | `MultiplexedTrackVenue` / `NONE` | `SingleBoutFlow` | `AceRaceSession`、`AceRaceEvents` | `AceRaceSidebar`（圈速与检查点） |
| `RiptideRush` | `RiptideRushManager`、`RiptideRushSlot` | `ProceduralCourseVenue` / `NONE` | `MultiBoutMatchFlow` | `RiptideRushSession`、`RiptideRushEvents`、`RiptideIntroductionSession` | `RiptideRushSidebar`（进度、存活与挑战） |
| `FrostbiteShowdown` | `FrostbiteManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `FrostbiteSession`、`FrostbiteEvents` | `FrostbiteSidebar`（击杀与冻结状态） |
| `FrostbiteConquest` | `ConquestManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `ConquestSession`、`ConquestEvents` | `ConquestSidebar`（分数、状态与轮号） |
| `FrostHunter` | `FrostHunterManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `FrostHunterSession`、`FrostHunterEvents` | `FrostHunterSidebar`（追猎目标、热量、存活与追猎环） |
| `LaserBox` | `LaserBoxManager`、`ArenaSlot` | `PairedCopyVenue` / `NONE` | `PairedDuelBoutFlow` | `LaserBoxSession`、`LaserBoxEvents`、`LaserBoxIntroductionSession` | `LaserBoxSidebar`（双方进度与击杀） |
| `SulfurSoccer` | `SulfurSoccerManager`、`SulfurSoccerSlot` | `SingleArenaVenue` / `NONE` | `MultiBoutMatchFlow` | `SulfurSoccerSession`、`SulfurSoccerEvents` | `SulfurSoccerSidebar`（进球数、目标与状态） |
| `CraftingFeast` | `CraftingFeastManager`、`ArenaSlot` | `TeamLaneVenue` / `TEAM_LANE` | `SingleBoutFlow` | `CraftingFeastSession`、`CraftingFeastEvents`、`FeastLesson` | `CraftingFeastSidebar`（订单、评价与连击） |
| `IAmNotARobot` | `RobotManager`、`ArenaSlot` | `TeamLaneVenue` / `TEAM_LANE` | `SingleBoutFlow` | `RobotSession`、`RobotEvents` | `RobotSidebar`（房间与剩余时间） |
| `MineHunt` | `MineHuntManager`、`MineHuntSlot`（远端 `RemoteMineHuntSlot`） | `SingleArenaVenue` / `NONE`（绑定本场三维度） | 单局正计时 | `MineHuntSession`、`MineHuntMatch`（远端 `MineHuntWorkerRuntime`） | 存活人数、猎人等待与经过时间 |

两款世界游戏的特殊路径需要额外留意：

- **速通猎人**：由 `DailyStarts` 进入阵营偏好阶段，`MineHuntFactionPlanner` 结合同行小队划分两支临时队伍后冻结开局清单；本地 `MineHuntSession` 与远程 `RemoteMineHuntSlot` 共用 `MineHuntResult` 和 `MineHuntReplayEngine`，战绩由 `DailyMatchProgress` 统一归集，三维度由 `ManagedWorldService` 按代轮换（详见 [速通猎人参数](../03-operations/01-configuration-reference.md#速通猎人参数)）。
- **Bingo**：本地模式由 `BingoSlot` 驱动 `BingoSession`；远程模式使用一次性 `RemoteBingoSlot` 和 `MatchDriver.Remote`，Core 侧只跟踪名册、执行上下文与结算，不创建本地会话或监听器，实际玩法在 Worker 侧由 `WorkerMatchSession`、`BingoWorkerRuntime`、`WorkerListener`、`WorkerEvents` 和 `WorkerSidebar` 协同完成（详见 [远端提交与资源交还](10-bingo-development.md#远端提交与资源交还)）。

## 容量校验与新增游戏全流程

### 满编容量与反例矩阵

新增游戏时必须同步定义配置容量、安全几何与重连策略。`FormalCapacityCheck` 核对队数、单队上限与总人数，`FormalMapAudit` 在加载期输出诊断告警，而自动选图准入必须严格拒绝容量不足的地图（只有管理员显式点名地图注册名才允许覆盖容量告警）。

| 场地拓扑 | 满编验证目标 | 不可省略的反例测试 |
| --- | --- | --- |
| 双队副本（配对） | 16 队对应 8 个物理副本，同批预热后统一放行 | 少一个可用副本、同 tick 并发抢占、部分副本启动失败 |
| 独占队道 / 餐厅 | 16 条赛道或 16 间餐厅，按队序匹配 4 人席位 | 空道、重复编号、选区数量不足 |
| 多区网格 | 4 区覆盖 64 席，逐区核对出生点与观赛点 | 禁用区仍被机制扫描、缩区后容量误报 |
| 单图多队 / 决赛 | 64 个实际安全席位（决赛按双方上限） | 净空不足、落地无支撑方块、多人复用同一格 |

场地几何验收标准见 [场地几何验收](../02-games/03-map-editing.md#场地几何验收)；同时必须更新 [逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表)，覆盖死亡同刻掉线、隐藏状态下掉线、重连恢复与跨轮失效。

### 从注册到首局的七个步骤

1. **定义游戏枚举与模块**：能独立进入命令、投票、地图池和计分的玩法单独注册。在 `GameTypeEnum` 补全枚举、命令名、拓扑和显示映射，在 `GameModule` 添加类型化构造项（确保定义表能反查枚举；业务代码已知类型用 `manager(GameModule.ACE_RACE)`，动态查找用 `getAreaManager(game)`）。
2. **选定承载结构与赛程**：常驻场地用 `ArenaSlot<C>`，按局新建 `MultiTeamMatchSession<C>` 或 `PairedMatchSession<C>`。决赛接入 `FinaleGameRegistry`，普通赛程由 `FormalScheduleRegistry` 自动归集，双队批量开局接入 `GameStartRules` 的 `PAIRED_COPIES` 分支；需要特殊轮间准备时参考 `RiptideRushScheduleManager` 覆写对应钩子。
3. **建立地图配置与包结构**：在 `core/core-games/src/main/resources/` 新增 `<game_slug>/map.yml`；代码按 `games/<game>/` 根 Manager 加 `config/`、`runtime/`、`mechanics/`、`geometry/`、`model/`、`presentation/` 按需拆包。接入 Map Studio 时由 `PrepareSessionManager` 和 `PrepareFlowDefinition` 提供编辑步骤与局部坐标校验（禁止出现“选择或绑定世界”步骤），测通创建、加载、保存草稿、发布、改名和删除。
4. **复用统一启动与准入入口**：通过 `GameStartArguments` 解析参数，把共享约束写入 `GameStartRules` 与 `GameAdmission`，统一服务手动局、正式赛、`TestSessionManager` 测试赛以及按需接入的 DAILY，禁止在命令、菜单或监听器里复制人数条件。
5. **实现玩法生命周期与能力接口**：按需实现 `spi/game/` 下的 `MatchDriver`、`SubArenaCapable`、`CustomAdmissionRules`、`FinaleGameAdapter`、`SidebarContributor`、`SpectateMenuDescriptor`、`LocatorBarProvider` 和 `InteractiveArenaListener`。将同一玩家的关联状态收口在同一个模型对象内，所有直接调用、周期扫描和延迟回调均复核 `isGameplayParticipant`。
6. **补齐配置、展示与文档**：补全 `games.yml`、`rules.yml`、`scoreboards.yml`、`message.yml`（含 `catalog.games.<PascalCase>` 六项资料、局内/编辑/日志语义键，禁用数字尾缀与传统颜色码、`%...%` 单次替换）和 `gui.yml`（通过 `use:` 复用 `buttons.*`、槽位写 `[0, 1, 2]`）；同步更新 [游戏指南](../02-games/01-games.md)、本页两张总表、[逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) 以及 [无人测试支持范围](../06-unattended-testing/03-game-test-progress.md)。
7. **跑通契约测试与隔离回归**：先写纯规则、非法配置和容量拒绝单测，再验证全部启动模式、中止与复用，最后跑完 [开发检查](../../scripts/README.md#开发检查)、[比赛启动验证](../05-validation/01-game-start-validation.md) 与 [生命周期回归](../05-validation/06-lifecycle-regression.md)（移动包后做干净构建）。

### 新游戏的配置与展示验收

新增游戏合并前，请逐项核对以下配置与资源要求：

- 所有受管 YAML 均以 `dont-edit-this.version: 2` 开头，并在 `games.yml`、`rules.yml` 和 `scoreboards.yml` 中按 `GameTypeEnum.configurationName()` 注册；单测覆盖默认值、非法游戏名、缺失字段以及原生侧栏每个 `{...}` 变量的会话来源。
- `config/message.yml` 在 `catalog.games.<PascalCase>` 登记完整的中英文名称、图标物品、主题色、分类与简介供 `GameDisplayCatalog` 复用；局内、编辑和日志文案全部采用语义键与 `ThemePalette` 标签，无数字尾缀、无传统颜色码，占位符 `%...%` 仅展开一次。
- `config/gui.yml` 的菜单按钮使用 `use:` 引用 `buttons.*` 并只覆写差异字段，槽位写成紧凑数组 `[0, 1, 2]`；确认投票、日常、战绩、观战与 Map Studio 在空列表和分页下的表现。
- 本地模板坐标统一使用局部映射 `{x, y, z, yaw, pitch}` 和向量 `{x, y, z}`（位置最多 4 位小数、角度最多 2 位小数），只有大厅位置带 `world` 字段；验证结构版本、内容修订号与 `TemplateWorldFormat` 互相独立，旧世界自动禁用硬链接并支持离线升级。
- 同步更新枚举数量断言、默认资源、三列游戏指南、七列游戏接入表与架构矩阵，并跑通 [开发检查](../../scripts/README.md#开发检查)（涉及跨服行为时同时核对 Core 与 Worker）。

## 核心组合维度与新游戏接入骨架

一场本地比赛由四个正交维度组合而成：

| 组合维度 | 决定什么 | 权威所有者与契约 |
| --- | --- | --- |
| 场地（Slot） | 同一注册地图能否并发多局 | `ArenaSlotManager<C, S>` 按地图管理 `ArenaSlot<C>`；每个常驻副本保存配置、物理编号、布局工厂、`SessionFactory` 和至多一个活动会话 |
| 会话（Session） | 本局有哪些参与者以及如何归属成绩 | `MatchSession<C>` 持有本局名册、活动分区与进度；`MultiTeamMatchSession<C>` 面向多队，`PairedMatchSession<C>` 固定左右队与对手快照；每局必须新建实例 |
| 布局（Venue） | 哪些空间可用以及按何顺序分配 | `VenueLayout` 提供活动区、边界、落点与观赛位；`SubArenaScalingPolicy` 在准入时解析选区；世界就绪后 `createVenue()` 可按名册或关卡计划生成动态几何 |
| 赛制（BoutFlow） | 单次准入内何时结束或推进下一分局 | `SingleBoutFlow` 单局结算，`PairedDuelBoutFlow` 叠加对手归属，`MultiBoutMatchFlow` 按终局条件多分局推进；正式赛跨轮换图与配对由赛程负责 |

需要注意，独立副本各有独立的 `GameRun` 与会话（即便是共享物理坐标的 `MultiplexedTrackVenue` 也要严格隔离进度与显隐）；而一个场地内的多个分区共享同一局时钟与结算（`DualTrackPairedVenue` 的两侧和 `HubAndTeamPlotsVenue` 的各队地块不暴露独立 `--arena` 选项）。侧栏展示通过 `ArenaSlot.contributeSidebar` 委托给活动会话再交由 `<Game>Sidebar` 读取，绝不在展示层另存比赛状态。

局内阶段与事件由 `PhaseGraph` 和 `EventScope` 统一管理：

- 激活前通过 `phase` 注册阶段钩子、通过 `attach` 挂载 `MechanicTrait`（`session.attach()` 会自动挂上 `MatchProtectionTrait` 通过 `EventScope.protect` 保护旁观、介绍、倒计时和赛后等待者）。
- `onOpen()` 内使用 `events.on`、`events.listen`、`events.onMove` 绑定玩法监听器，由 `ScopedEventRouter` 复用 Bukkit 订阅并按归属分发；`phaseEvents(stage)` 创建的子作用域会在退出阶段时自动注销。
- 所有延迟和周期任务交给 `RoundTasks` 或会话的 `eachGameTick`、`laterInGame`（异步回调使用 `guard` 核对代次），严禁在场地或会话中直接调用 Bukkit 的 `runTask*`。局内结束当前分局调用 `finishBout()`，由赛制决定继续下一分局还是进入结算。

### 新游戏接入骨架

以下示例展示了单副本多队游戏的标准最小接入骨架（假设已注册 `Example` 枚举、配置类和侧栏字段；省略包名与导入，实际代码按职责分文件存放）：

```java
public final class ExampleManager extends ArenaSlotManager<ExampleConfig, ArenaSlot<ExampleConfig>> {
    private static final GameTypeEnum GAME = GameTypeEnum.Example;

    public ExampleManager(RuntimePlugin plugin) {
        super(plugin);
    }

    @Override
    public void load() {
        loadTemplateDefinitions(GAME, this::loadMap);
    }

    private boolean loadMap(String name) {
        if (areas.containsKey(name)) return false;
        var config = new ExampleConfig(plugin, name);
        config.initializeActiveTemplate(GAME);
        if (!loadConfiguredWorld(GAME, config)) return false;
        register(name, config);
        return true;
    }

    @Override
    protected boolean loadAreaAfterRename(String name, String world) {
        return loadMap(name);
    }

    @Override
    protected boolean createAreaDraft(String name, String world) {
        if (areas.containsKey(name)) return false;
        var config = new ExampleConfig(plugin, name);
        if (!createTemplateDraft(GAME, config, world)) return false;
        register(name, config);
        return true;
    }

    private void register(String name, ExampleConfig config) {
        config.setAreaName(name);
        createMapInstances(
                name, 1,
                index -> new ArenaSlot<>(
                        plugin, GAME, config, index,
                        SingleArenaVenue::from, ExampleSession::new));
    }
}

public final class ExampleSession extends MultiTeamMatchSession<ExampleConfig> {
    public ExampleSession(SessionContext<ExampleConfig> request) {
        super(request);
    }

    @Override protected void onOpen() { events.listen(new ExampleEvents(this)); }
    @Override protected void onWorldsReady() { /* Read mounted worlds here. */ }
    @Override public void prepareArena() { /* Set up the venue before the introduction. */ }
    @Override public void prepareBout(int index) { countdownToBout(index, 5); }

    @Override
    protected void onProgress(int index) {
        laterInGame(1200L, this::finishBout);
    }

    @Override protected void beforeSettlement() { /* Finalize outstanding scores. */ }
    @Override public void onSettlementStarted() { /* Restore participant state. */ }
    @Override protected void onClose() { /* Release session resources. */ }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        ExampleSidebar.contribute(this, sidebar);
    }
}

record ExampleEvents(ExampleSession session) {
    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (session.stage() != GameStageEnum.PROGRESS
                || !session.isGameplayParticipant(event.getPlayer())) return;
        // Check that the target belongs to this session before updating progress.
    }
}

public final class ExampleSidebar {
    public static void contribute(ExampleSession session, SidebarContribution sidebar) {
        sidebar.put("example.players", Integer.toString(session.participants().size()));
    }
}
```

### 物理位移与反作弊边界

玩法向玩家施加的速度、弹射、击退或激流位移统一通过平台层 `MovementAuthority` 执行（`setVelocity`、`launch`、`knockback` 等），按动作类型授予有限 tick 豁免，并在软依赖 Vulcan 存在时经 `VulcanExemptionBridge` 自动衔接；发起位移前仍需核对当前连接与游戏资格。正式参赛 Bot 的反作弊豁免由 `VulcanBotExemptionBridge` 和跨仓库的 CCAntiCheat 共同核验服务端权威身份，严禁仅凭用户名或队标放行（详见 [正式 Bot 与运行预算](11-engineering-constraints-and-standards.md#七正式-bot-与运行预算)）。

## 地图、副本与动态分区缩放

开局计划中的 `RoundMap.copies` 指定独立物理副本，`RoundMap.arenas` 保存原始 `--arena` 请求。预检与每轮实际准入均由 `SubArenaSupport.resolve` 调用 `SubArenaScalingPolicy` 并经场地 `validateSubArenas` 校验，最终活动区编号写入 `SessionContext.activeSubArenas()`。命令输入编号从 1 开始，`ArenaSelection` 内部统一转为 0 起索引。

| `ArenaSelection.Mode` | 命令写法 | 解析逻辑与校验边界 |
| --- | --- | --- |
| `AUTO` | 省略或 `--arena auto` | `NONE` 按单区解析；`PARTITIONED_GRID` 按可用顺序取前 `K = clamp(ceilDiv(teams * playable, 16), 1, playable)` 区（零可用区拒绝，稀疏布局保留物理编号）；`TEAM_LANE` 按队序一队一道 |
| `ALL` | `--arena all` | 选中并校验全部物理区，只要存在无出生点的空区即拒绝请求 |
| `EXPLICIT` | `--arena 2,4` | 1 起转为 0 起索引（如 1、3）并严格保留输入顺序；拒绝空项、重复编号、越界或不可用区。仅管理员点名超额地图时由 `GameStartService` 传入 `capacityOverride`，允许 `TeamLaneVenue` 按 `active[i % active.size()]` 循环分配 |

以四区可用、每队 4 人的网格地图为例，自动缩放分席如下（实际仍须满足各游戏最低开局条件）：

| 本轮登记队数 | 启用区数 K | 每队 4 人的分席分布 |
| --- | --- | --- |
| 1 至 4 | 1 | 4 队共 16 席 |
| 5 至 8 | 2 | 8 队按 16+16 分配 |
| 9 至 12 | 3 | 12 队按 16+16+16 分配 |
| 13 至 16 | 4 | 16 队按 16+16+16+16 分配 |

四款多区网格游戏的具体分席算法如下：

- **激光乱斗（`LaserArenaAssignments`）**：每队分配前打乱出生池顺序，再按当前已用席位升序稳定排序，优先把同队成员分散到不同区，用完一轮再循环，确保各区总人数差不超过 1。`AUTO` 自动跳过无出生点区，`ALL` 或显式选中空区则拒绝；日常局随机选取一个可用区。
- **霜冻决斗（`FrostbiteRound`）**：`FrostbiteSession` 先按队伍 ID 排序，正式赛取 `轮号 - 1`、其余模式取 0，队内按 UUID 确定成员序号。遇到未满员队伍时按轮次轮转队内次序并跨队连续循环，保证每区至少两队；全员满编（4 人队）时按 GF(4) 乘法与异或正交交叉分席——K 为 1、2、4 时取 `(member ^ multiply(team % 4, round)) % K`，K 为 3 时取 `((member ^ multiply(team % 4, round)) + team) % K` 轮转余席，再映射回物理区号，保证 12 支满编队在所有轮次下均精确保持 16+16+16。
- **烫手鳕鱼（`CodyWave.allocate` + `StartAllocation.spread`）**：按 `(team + member) % K` 分盆，但先将最大盆数限制在总人数的一半以内；若仍有盆不足 2 人，则逐次缩短列表前缀重算（最少保留 1 盆），确保即使使用 `--arena all` 也不会出现无人可追的空盆。
- **TNT 飞跃（`assignSpawns()`）**：沿启用塔楼轮流分配出生点，队间延续偏移；当累计人数恰好整除塔数时额外多转一塔避免每队首席老在同一塔，并且每轮重新打乱队内次序，防止同一批对手整场同塔。

运行期一切操作均严格收口在 `activeSubArenas` 内：`preloadLocations()` 只预热活动区落点，`inside` 与玩家边界检查排除未启用区，道具刷新、传鱼、地板消融、TNT 雨、陨石和流沙机制均不触碰禁用区，`SpectateMenu` 只读取 `namedSpectatorLocations()`（激光乱斗）或 `spectatorArenaLocations()`（其余网格）的活动目的地（但不限制观众自由飞行）。

关于副本与地图的统一管理：子类不得另建副本索引，必须通过 `ArenaSlotManager` 的 `loadTemplateDefinitions`、`createMapInstances`、`registerMapInstances`、`resizeMapInstances`、`getArea`、`getMapInstances`、`getRuntimeInstances` 和 `onAreaDetached` 管理生命周期（初始加载进度由 `GameMapLifecycle` 跟踪并通过 `GameManager.whenInitialMapsLoaded()` 暴露）。地图编辑通过 `MapSetupTarget`、`StudioTarget`、`StudioInspectorGui`、`StudioGeometry`、`StudioReplication`、`MapSettingsTab` 与 `PrepareWrites` 接入，未发布草稿不影响正在使用的发布版。

例如同图 `trial` 拥有 2 个王牌竞速副本时，正式赛指定红队占用第 2 副本，蓝队仍可同时用自动选图启动第 1 副本；而若换作单实例多区游戏（如激光乱斗），`--arena 2,4` 代表该实例同时启用第 2、4 两个分区，其他队伍无法再用 `--arena 1` 抢占同一实例：

```text
/cc event start acerace trial Red --arena 2
/cc game start acerace auto Blue
```

## 交互教学的并发准入

`GamePreparation.startIntroduction()` 与重连恢复路径必须始终遵守“先传送至教学世界，再切换游戏模式并发放教学装备”的顺序，防止大厅区域保护覆盖教学模式；传送失败时绝不能让玩家在大厅进入教学状态。

不同游戏的教学承载各具特点：`FeastLesson` 直接使用本队餐厅，`RiptideIntroductionRun` 使用独立教学模板，而 `LaserBoxIntroductionRun` 借助 `LaserBoxIntroductionSession` 允许最多八对选手并发共用激光方盒教学区的四条赛道。四道负载与出生点占位跨会话统一统计，攻击者与目标校验、换弹、冷却和关闭清理严格隔离在各自 `participants()` 内，修改时务必验证八对并发、单对提前离场与同副本再次准入。

## 游戏介绍的统一格式

`config/rules.yml` 包含 `titles`、`schedule` 和 `games` 三个业务节点：`titles` 中每个标题限制 1 至 10 个 Unicode 码点；`games.<PascalCase>` 下的 `goal`、`play`、`score`、`tips` 每节填写 1 至 4 行纯文本，每行 1 至 30 个码点以适应聊天单行宽度（严禁首尾空白、控制符、颜色码或手写装饰线）；`announcement.introduction` 和 `announcement.points` 两组非空公告须各包含至少一个 `<accent>` 高亮；下轮提示归 `schedule.next-round-soon`，边框由 `GameIntroductions` 依据 `schedule.border` 统一包裹，正文不要重复画线。

```yaml
dont-edit-this:
  version: 2
games:
  AceRace:
    goal: [按顺序通过检查点，尽快到达终点。]
    play: [跟随赛道标记，利用跳板通过障碍。]
    score: [完赛名次影响本局得分。]
    tips: [漏过检查点时先回到赛道。]
    announcement:
      introduction: ['<accent>王牌竞速 <primary>按顺序通过检查点。']
      points: ['<accent>计分 <primary>完赛名次影响得分。']
```

`ConfigurationManager` 在主题加载完成后使用 `GameIntroductions` 整份校验 `rules.yml`（单测为 `GameIntroductionsTest`），未知游戏键、缺节、多节、空行或超宽均拒绝发布。地图 `map.yml` 只保存地图与机制参数，严禁再写按图展示的规则文案；远程场次则在构造开局清单时冻结规则介绍。

## 常见玩法的专项实现参考

### 空岛、采集、制作与教学

- **空岛共用架构**：`GameModule.SKY_WARS` 和 `GameModule.SKY_BLOCKLE` 分别创建独立的 `SkyIslandManager`，共用 `SkyIslandSession`、几何模型和边界计算，各自选择目录、地图池、计分和介绍（玩法差异从 `SkyIslandRules` 与地图读取，严禁靠地图名猜测）。`SkyIslandBoundaryRules` 基于同一剩余秒数统一计算上下界与半径，保证预警、扣血、粒子（`SkyIslandBorder`）和侧栏完全一致；空岛生存战的坐骑归 `SkyBlockleMounts` 管理（挽具按队色解析，测试小写和带下划线颜色名）。
- **配方校验与补货**：`FeastVanillaRecipes.validate` 在未挂载时根据资源点、补给桶与工作站校验可达原版配方，优先读取 Paper 26.3 内置的 `data/minecraft/loot_table/blocks/` 方块掉落表计算可采集材料（无内置表时使用回退规则），`validateMounted` 另行校验真实方块与高度。匹配赛建的 `BuildMartResources` 按局管理材料区与跳板，采集仅刷新最后采集刻并在空闲 400 tick 后补货一次。
- **激流与人机验证**：`RiptideNotices` 在侧墙逼近前同步关闭选手与观众的题目预览并清理过期护盾提示，数学进度按人维护、停船关卡按赛道计划推进。人机验证遵循 [人机验证地图版本](../02-games/03-map-editing.md#人机验证地图版本)，注册失败、提交失败或卸载时必须完整释放事件绑定与工作队列。

### 竞速、跑酷与跨轮记录

- **竞速与跑酷**：`AceRacePresentation` 配合 `RacerProximity` 沿水平跨度较大轴筛选 8 格内同世界选手并复用位集增量更新显隐，激流加速仅影响发起者视角；`AceRaceCourseLoader` 与 `ParkourCourseLoader` 统一编辑和运行的检查点排序与绑定规则，`RaceCompletion` 依据仍在局内的选手判完赛（日常局排除离线玩家，全员离线不得判作正常完赛），`ParkourTally` 统一主线、支线和星级统计。
- **编辑器预览与跳板预算**：`AceRaceEditorPreview` 持有预览任务、实体与原始配置行号，只接受当前编辑会话持有的实体点击并在连接替换、重建同名图或刷新重入时清理旧资源；`AceRaceCourse` 构建完整后一次性发布不可变快照；`AceRaceLaunchPads` 分开管理待起跳请求与飞行预算（离开跳板只撤待起跳，加速站与激流释放飞行预算，落地、跨世界、死亡、完赛或退场清状态）。
- **跨轮状态归属**：`LaserRoundPlayer` 与 `LaserShowdownScores` 统一服务计分、实时榜与日常统计（枪械公共机制见 [Laser 枪械系统](../03-reference/02-laser-weapons.md)）。激光跨轮选枪偏好与 `ParkourTagRotation` 追击额度由正式赛登记持有，手动局、测试赛和日常局只读写各自局内状态；跑酷追击先校验每队剩余追击次数能覆盖总轮数并在双方确认人选后才扣减额度；烫手鳕鱼的持鱼状态按盆维护，生存奖励和并列排名按整场实例统一计算。

## 接入 DAILY

自由游玩模式的排队分队由 `DailyTeamAllocator` 按小队人数状态搜索最优分配（激光乱斗的同行小队共享排队与退出归属，入场后各自独立作战）；`DailyStarts` 标识启动请求，`DailyTeams` 管理临时队伍，`DailyLobbyDisplay` 发布大厅快照，离线倒计时与结算标记归 `DailySession`（旧回调不得接管新会话）。获取场地后按原条目整组出队，启动失败则保留排位并仅释放本次临时队伍。

为新游戏接入 DAILY 需完成四步：

1. **注册适配器与配置**：在 `DailyGameRegistry` 注册适配器工厂和最低排队组数（构造器只绑定插件与游戏，实际场地在启动时从注册表查询），并在 `config/games.yml` 配置 `games.<PascalCase>.daily`（由 `DailyGameSettings` 读取，是否默认开放通过 `daily.enabled` 单独控制）。
2. **声明匹配规则**：通过 `DailyRules` 定义人数范围、单队上限、队数和倒计时，分别校验排队组数与入选人数（王牌竞速和跑路战士支持单人，激光乱斗允许 1 组但至少 2 人，其余游戏至少 2 组）。
3. **统一候选场地校验**：`DailyGameAdapter.availableSlots` 与 `start` 共用 `GameAdmission.isDailyCandidate` 并叠加玩法分区或容量检查；异步启动前后都核对 `DailyGameAdapter.Attempt`，请求取消后才返回的实例由原请求负责清理，绝不挪用正式队伍凑临时队。
4. **接入进度、战绩与榜单**：接入 `DailySession`、`DailyMatchProgress`、菜单、PAPI 与 [日常战绩](08-data-and-delivery.md#日常战绩)；如新增排行榜指标，同步检查数据库迁移、地图重命名合并规则、网页快照上报和失败重试。
