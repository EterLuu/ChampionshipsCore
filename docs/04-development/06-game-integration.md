# 游戏接入、机制组合与地图开发

给现有游戏加机制时，先在下表找到对应入口，再沿着地图、开局、运行和结算检查受影响的调用方。新增游戏还要补注册、资源、文档与测试。运营指令见[比赛启动](../02-games/02-game-start.md)，运行约束见[比赛生命周期](07-match-lifecycle.md)。

## 游戏接入表

23 项游戏在 `config/games.yml` v2 和 `config/rules.yml` v2 的 `games` 下统一使用 `GameTypeEnum.configurationName()` 返回的 PascalCase 枚举名。`GamesConfig` 读取各项的 `enabled`、`formal-maps`、`leaderboard-sync`、`daily`、`rules`、`scoring`。例如跑酷追击次数上限从 `games.ParkourTag.rules.max-chaser-times` 读取。命令与补全用 `commandName()`，模板目录由 `MapTemplateId.gameDirectory` 决定。显示名称见[游戏指南](../02-games/01-games.md)。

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

按序项目每图一轮。首图三轮只用第一张。循环三轮按顺序取满三轮。配对项目的对阵轮数为偶数队 `min(9, 队数 - 1)`、奇数队 `min(9, 队数)`。奇数队每轮一队轮空。前半程向上取整预排轮转，随后按成绩与交手记录排对阵。管理员点名容量不足的副本时，计划还要展开实际批次。决赛由 `FinaleStart` 单独启动。

表内的 DAILY 表示已有程序入口。实际开放还要满足游戏开关、`daily.enabled`、模式、排队条件和可用场地，见[自由游玩](../02-games/04-daily-mode.md)。`FormalEventMapResolverTest` 对照枚举、命令、启动类型、分区、两图轮换和日常适配器检查此表。

## 二十三项游戏场地与会话架构矩阵

按 `GameTypeEnum` 顺序列出本地装配。场地列写实际构造的类型，含匿名覆写。布局列写会话使用的几何与分区策略。`BoutFlow` 只管一次准入内的推进，和上表的正式轮次分别选取。

| 游戏枚举 | Manager 与 Slot | VenueLayout 与 SubArenaPolicy | BoutFlow | Session 与 Events | Sidebar 与展示 |
| --- | --- | --- | --- | --- | --- |
| `Bingo` | `BingoManager`、`BingoSlot`。远端 `RemoteWorldManager`、`RemoteBingoSlot` | `BingoVenue` 或远端 `RemoteClusterVenue` / `NONE` | `SingleBoutFlow`（仅本地） | `BingoSession`、`BingoEvents`。远端 `WorkerMatchSession`、`WorkerListener` | `BingoSidebar`，查看者任务。远端 `WorkerSidebar` |
| `ParkourTag` | `ParkourTagManager`、`ArenaSlot` | `DualTrackPairedVenue` / `NONE` | `PairedDuelBoutFlow` | `ParkourTagSession`、`ParkourTagEvents` | `ParkourTagSidebar`，双方对阵 |
| `BattleBox` | `BattleBoxManager`、`ArenaSlot` | `PairedCopyVenue` / `NONE` | `PairedDuelBoutFlow` | `BattleBoxSession`、`BattleBoxEvents` | `BattleBoxSidebar`，双方对阵 |
| `TNTRun` | `TNTRunManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `TNTRunSession`、`TNTRunEvents` | `TNTRunSidebar`，存活人数、降雨倒计时 |
| `LaserShowdown` | `LaserShowdownManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `LaserShowdownSession`、`LaserShowdownEvents` | `LaserShowdownSidebar`，击杀数 |
| `SkyWars` | `SkyIslandManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `SkyIslandSession`、`SkyIslandEvents` | `SkyIslandSidebar`，存活人数与队数 |
| `SkyBlockle` | `SkyIslandManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `SkyIslandSession`、`SkyIslandEvents` | `SkyIslandSidebar`，存活人数与队数 |
| `TGTTOS` | `TGTTOSManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `TGTTOSSession`、`TGTTOSEvents` | `TGTTOSSidebar`，抵达人数 |
| `DragonEggCarnival` | `DragonEggCarnivalManager`、`DragonEggCarnivalSlot` | `SingleArenaVenue` / `NONE` | `PairedDuelBoutFlow` | `DragonEggCarnivalSession`、`DragonEggCarnivalEvents` | `DragonEggCarnivalSidebar`，双方积分 |
| `ParkourWarrior` | `ParkourWarriorManager`、`ArenaSlot` | `MultiplexedTrackVenue` / `NONE` | `SingleBoutFlow` | `ParkourWarriorSession`、`ParkourWarriorEvents` | `ParkourWarriorSidebar`，主线、支线 |
| `HotyCodyDusky` | `HotyCodyDuskyManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `HotyCodyDuskySession`、`HotyCodyDuskyEvents` | `HotyCodyDuskySidebar`，波次状态、持鱼者 |
| `BuildMart` | `BuildMartManager`、`ArenaSlot` | `HubAndTeamPlotsVenue` / `NONE` | `SingleBoutFlow` | `BuildMartSession`、`BuildMartEvents` | `BuildMartSidebar`，星级、金色蓝图 |
| `Dodgebolt` | `DodgeboltManager`、`DodgeboltSlot` | `SingleArenaVenue` / `NONE` | `MultiBoutMatchFlow` | `DodgeboltSession`、`DodgeboltEvents` | `DodgeboltSidebar`，局号、双方胜场 |
| `AceRace` | `AceRaceManager`、`ArenaSlot` | `MultiplexedTrackVenue` / `NONE` | `SingleBoutFlow` | `AceRaceSession`、`AceRaceEvents` | `AceRaceSidebar`，圈速、检查点 |
| `RiptideRush` | `RiptideRushManager`、`RiptideRushSlot` | `ProceduralCourseVenue` / `NONE` | `MultiBoutMatchFlow` | `RiptideRushSession`、`RiptideRushEvents`、`RiptideIntroductionSession` | `RiptideRushSidebar`，进度、存活、挑战 |
| `FrostbiteShowdown` | `FrostbiteManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `FrostbiteSession`、`FrostbiteEvents` | `FrostbiteSidebar`，击杀、冻结状态 |
| `FrostbiteConquest` | `ConquestManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `ConquestSession`、`ConquestEvents` | `ConquestSidebar`，分数、状态、轮号 |
| `FrostHunter` | `FrostHunterManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `FrostHunterSession`、`FrostHunterEvents` | `FrostHunterSidebar`，追猎目标、热量、存活、追猎环 |
| `LaserBox` | `LaserBoxManager`、`ArenaSlot` | `PairedCopyVenue` / `NONE` | `PairedDuelBoutFlow` | `LaserBoxSession`、`LaserBoxEvents`、`LaserBoxIntroductionSession` | `LaserBoxSidebar`，双方进度、击杀 |
| `SulfurSoccer` | `SulfurSoccerManager`、`SulfurSoccerSlot` | `SingleArenaVenue` / `NONE` | `MultiBoutMatchFlow` | `SulfurSoccerSession`、`SulfurSoccerEvents` | `SulfurSoccerSidebar`，进球数、目标和状态 |
| `CraftingFeast` | `CraftingFeastManager`、`ArenaSlot` | `TeamLaneVenue` / `TEAM_LANE` | `SingleBoutFlow` | `CraftingFeastSession`、`CraftingFeastEvents`、`FeastLesson` | `CraftingFeastSidebar`，订单、评价、连击 |
| `IAmNotARobot` | `RobotManager`、`ArenaSlot` | `TeamLaneVenue` / `TEAM_LANE` | `SingleBoutFlow` | `RobotSession`、`RobotEvents` | `RobotSidebar`，房间、剩余时间 |
| `MineHunt` | `MineHuntManager`、`MineHuntSlot`，远端 `RemoteMineHuntSlot` | `SingleArenaVenue` / `NONE`，绑定本场三维度 | 单局正计时 | `MineHuntSession`、`MineHuntMatch`，远端 `MineHuntWorkerRuntime` | 存活人数、猎人等待和经过时间 |

速通猎人从 `DailyStarts` 进入阵营偏好阶段，`MineHuntFactionPlanner` 结合小队分配两支临时队伍，确定名册后才冻结开局清单。`MineHuntSession` 和 `RemoteMineHuntSlot` 共用 `MineHuntResult`，由 `DailyMatchProgress` 收集战绩。速通猎人使用 `ManagedWorldService` 维护同种子的主世界、下界和末地。仅在当前场次开放传送门。轮换时先创建并预热新代，整组切换后再等待旧代排空。计时从开赛起累计，胜负与个人击杀通过 `MineHuntReplayEngine` 统一计算。详见[速通猎人参数](../03-operations/01-configuration-reference.md#速通猎人参数)。

`BingoSlot` 在 LOCAL 模式运行 `BingoSession`。REMOTE 使用一次性的 `RemoteBingoSlot` 和 `MatchDriver.Remote`，Core 只跟踪名册、执行与结算，不创建本地会话、事件或赛制。远端由 `WorkerMatchSession` 协调场次，`BingoWorkerRuntime` 执行玩法，`WorkerListener` 订阅事件，`WorkerEvents` 分配消息序号，`WorkerSidebar` 生成侧栏，见[资源交还](10-bingo-development.md#远端提交与资源交还)。两种空岛共用一套类，按枚举分别实例化。双队多分局仍保留 `PairedDuelBoutFlow` 的对手快照。

## 容量与恢复接口

新增游戏要同时定义配置容量、场地安全性、恢复策略和测试名册。`FormalCapacityCheck` 比较队数、最大队伍人数和总人数。`FormalMapAudit` 为加载期诊断，实际自动准入必须拒绝不足。只有管理员显式传入地图注册名才允许覆盖容量警告。

| 场地 | 满编测试 | 不能省略的反例 |
| --- | --- | --- |
| 配对 | 16 队、8 个物理副本，同批预热后共同放行 | 少一副本、同 tick 抢占、部分启动失败 |
| 独占位置 | 十六道或十六间，按队序匹配四人席位 | 空道、重复编号、选区数量不足 |
| 网格 | 四区对应 64 席，逐区查可用出生点和观战目标 | 禁用区仍被扫描、缩区后容量误报 |
| 单图 | 64 个实际安全席位，决赛按双方上限 | 净空不足、落地无支撑、重复使用同格 |

校验方法见[场地几何验收](../02-games/03-map-editing.md#场地几何验收)。同步更新[逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表)，包括死亡同刻离线、隐藏离线、重新入场、释放与跨轮失效。

## 从注册到首局

1. **先定义游戏身份。** 能独立进入命令、投票、地图池、计分和展示的玩法分开注册。检查 `GameTypeEnum` 的名称、解析、补全与展示映射，补齐 `GameModule` 的类型化构造项。新增静态字段后检查定义表确实能反查这个枚举。已知类型使用 `manager(GameModule.ACE_RACE)`，运行时选择使用 `getAreaManager(game)`。
2. **选对承载方式。** 常驻场地用 `ArenaSlot<C>`，按局构造 `MultiTeamMatchSession<C>` 或 `PairedMatchSession<C>`。新增决赛先接入 `FinaleGameRegistry`，普通赛程由 `FormalScheduleRegistry` 从全部枚举扣除决赛后构造。双队批量开局接入 `GameStartRules` 的 `PAIRED_COPIES` 分支。玩法只需要特殊轮间准备时，参考 `RiptideRushScheduleManager` 覆写对应钩子。
3. **建立地图定义。** 在 `core/core-games/src/main/resources/` 下添加 `<game_slug>/map.yml` v2，按[地图配置结构](05-world-templates-and-virtualization.md#地图配置结构)组织空间参数。根包的 Manager 处理扫描、注册和编辑入口。`config/` 读取持久参数，`runtime/` 管理实际场地和事件，`mechanics/` 与 `geometry/` 负责可独立测试的规则和几何，`model/` 存放领域模型。仅在有职责时建包。接入 [Map Studio](../02-games/03-map-editing.md) 时，由 `PrepareSessionManager` 管理会话，`PrepareFlowDefinition` 提供适用步骤与校验，复用局部坐标转换。禁止要求玩家选择或确认世界。检查创建、载入、草稿保存、发布、改名重建和删除。
4. **接入所有启动方式。** 通过 `GameStartArguments` 解析选择，在 `GameStartRules` 和 `GameAdmission` 写入共享约束。手动局与正式赛都要支持注册地图和明确队伍。测试入口从 `TestSessionManager` 带入测试名册，DAILY 只为实际支持的游戏接入。避免在命令、菜单和监听器中复制人数条件或创建第二份场地列表。
5. **建立局内行为。** 把出生点、可见策略、装备、事件、计时、得分和清理挂进[场地生命周期](07-match-lifecycle.md#场地阶段)。把同一玩家的关联状态放在同一个对象。退出、换局和重连分别验证。所有直接调用、定时扫描、交互和延迟动作都重新验证游戏资格。
6. **补全公开入口。** 核对默认游戏开关、`formal-maps`、投票、命令补全与权限、规则介绍、语言、GUI、`config/scoreboards.yml` v2 的原生侧栏字段、外部 PAPI、正式排名和统计。游戏名称、队名、分数和角色显示按[旁观契约](03-spectator-visibility-contract.md)逐端核对。更新[游戏指南](../02-games/01-games.md)、本表及[无人测试支持范围](../06-unattended-testing/03-game-test-progress.md)。测试覆盖范围写实际能力。
7. **建立可失败的验证。** 先验证纯规则、坏配置和容量拒绝，再检查所有启动模式、延迟完成、中止与复用。执行[比赛启动检查](../05-validation/01-game-start-validation.md)及[隔离服回归](../05-validation/06-lifecycle-regression.md)。包移动后用干净构建排除残留类。

### 新游戏的配置与展示验收

- [ ] 各受管文件从相同的 v2 块头开始。按 `GameTypeEnum.configurationName()` 在 `games.yml`、`rules.yml` 和 `scoreboards.yml` 注册。独立测试默认值、非法游戏名、缺失字段和原生侧栏，明确每个 `{...}` 值的会话来源。
- [ ] `message.yml` 在 `catalog.games.<PascalCase>` 登记中英文名、物品、颜色、分类与简介。`GameDisplayCatalog` 提供卡片资料。分别补齐局内、编辑和日志文案，使用语义键和 `ThemePalette` 的 MiniMessage 标签，禁止数字尾缀及按 Java 方法命名。`%...%` 只展开一次。
- [ ] `gui.yml` 的按钮以 `use:` 引用 `buttons.*`，按游戏覆写差异，槽位写作 `[0, 1, 2]`。检查日常、投票、战绩、观战和工作室对同一目录的读取，覆盖空列表与分页。
- [ ] 本地点位按 `{x, y, z, yaw, pitch}`，向量按 `{x, y, z}`，位置和角度最多保留四位、两位小数。仅大厅位置在首位写 `world`。验证结构版本、`current-revision` 对应的 `rev_<N>` 和 `TemplateWorldFormat` 互相独立，世界落后时禁用硬链接并可在隔离副本升级。
- [ ] 同步更新枚举数量断言、默认资源、三列游戏指南、七列接入表与此页架构矩阵。执行[开发检查](../../scripts/README.md#开发检查)，含共享行为时验证 Core 与 Worker。

## 玩法能力接口

公共入口通过 `spi/game/` 调用玩法能力。`scripts/check-source-layout.py` 检查公共代码对具体运行类的引用。新增玩法时按职责接入以下接口。

- `MatchDriver` 提供执行方式和远端停止、释放等操作。远程 Bingo 和速通猎人使用无本地监听器的构造入口，Core 只保留本次名册、执行上下文和结算。区块预热、地图还原和倒计时方块由实际运行世界的一端管理。
- `GameTypeEnum` 记录副本与内部分区类型。`SubArenaCapable` 提供分区数量和校验，`CustomAdmissionRules` 补充开局检查和日常容量判断。决赛仍由 `FinaleGameRegistry` 认定，`FinaleGameAdapter` 处理公告、首轮种子、开局与管理操作。
- `SidebarContributor` 为当前查看者填写模板值和多行内容。各项本地玩法都委托专用侧栏贡献数据。游戏专用 PAPI 实现在各自的 `presentation/` 包中，原扩展类和标识保留。
- `SpectateMenuDescriptor` 提供场地显示名和目的地，`LocatorBarProvider` 提供定位栏范围，`InteractiveArenaListener` 声明玩法是否接管配方书。编辑器的操作拦截、退出和卸载由 `PrepareFlowDefinition` 分发。

## 四个组合维度

| 维度 | 选择依据 | 所有权 |
| --- | --- | --- |
| 场地 | 同一注册地图能否并发多局 | `ArenaSlotManager<C, S>` 按地图管理 `ArenaSlot<C>`。每个常驻副本保存配置、物理编号、布局工厂、`SessionFactory` 和至多一个活动会话 |
| 会话 | 本局有哪些人、如何归属成绩 | `MatchSession<C>` 持有本局名册、实际分区和玩法进度。`MultiTeamMatchSession<C>` 面向多队，`PairedMatchSession<C>` 固定左右队与参赛者的对手。重开必须重新构造 |
| 布局 | 哪些空间可用，按什么顺序分配 | `VenueLayout` 提供可用区、边界、落点和旁观位置。`SubArenaScalingPolicy` 在准入时解析选择。世界就绪后 `createVenue()` 可按名册或关卡计划生成几何 |
| 赛制 | 何时结束本局或继续下一分局 | `SingleBoutFlow` 直接结算，`PairedDuelBoutFlow` 加入对手归属，`MultiBoutMatchFlow` 按终局条件推进。正式赛换图、配对和轮号归赛程 |

独立副本各有 `GameRun` 和会话，即便 `MultiplexedTrackVenue` 共用物理坐标也要隔离进度和显隐。多个分区可以同属一个场地。`DualTrackPairedVenue` 的两侧和 `HubAndTeamPlotsVenue` 的各队地块都没有独立的 `--arena` 选项。展示通过 `ArenaSlot.contributeSidebar` 转给活动会话，后者调用 `<Game>Sidebar` 读取当前查看者所需的值，不另存比赛状态。

## 阶段图、事件作用域与机制组合

`PhaseGraph` 在所属线程上管理进入、逐刻、退出和清理。激活前用 `phase` 配置各阶段、用 `attach` 加入 `MechanicTrait`，阶段资源在 `onPhaseExit` 或 `onCleanup` 释放，重置和最终释放分别走 `onReset` 与 `onDispose`。异步回调用 `guard` 核对代次。使用 `RoundTasks` 或会话的 `eachGameTick`、`laterInGame` 调度，禁止在场地和会话直接调用 Bukkit 的 `runTask*`。

- `session.attach()` 先把 `MatchProtectionTrait` 挂到图上。它通过 `EventScope.protect` 保护旁观者、介绍、倒计时和赛后等待者，交互教学只能按需放行世界操作。
- `onOpen()` 中用 `events.on` 注册单项回调，`events.listen` 发现事件对象的注解方法，`events.onMove` 按优先级接收有目标且位置变化的移动。`ScopedEventRouter` 复用 Bukkit 订阅，按玩家归属或世界分发。扫描、延迟动作和直接入口仍要核对 `isGameplayParticipant`。
- `phaseEvents(stage)` 只允许在当前阶段创建子作用域，离开阶段关闭。父作用域关闭会递归撤销订阅，旧分发快照也失效。局内调用 `finishBout()`，由赛制决定是否结算，详见[场地阶段](07-match-lifecycle.md#场地阶段)。

### 新游戏接入骨架

示例假设已注册枚举 `Example`、地图配置和侧栏字段。每图一个副本，布局工厂传入 `SingleArenaVenue::from`，会话工厂使用示例会话的构造方法引用。下列类省略包名和导入，实际按职责分文件。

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

### 位移和反作弊边界

物理位移统一经平台 `MovementAuthority` 执行。按动作选择 `setVelocity`、`launch`、`knockback` 或激流入口，速度、跳跃、传送及临时飞行按类型授予有限 tick 的豁免。`VulcanExemptionBridge` 只在软依赖 Vulcan 启用时接入事件。豁免只覆盖对应动作，发起动作前仍要核对原连接和游戏资格。

`VulcanBotExemptionBridge` 的正式 Bot 资格由服务端验证。跨仓库的 CCAntiCheat 也要核验当前身份，禁止只凭账号名称或队伍标签绕过。客户端仍需遵守登录、传送确认与载具所有权。详见[正式 Bot 预算](11-engineering-constraints-and-standards.md#七正式-bot-与运行预算)。

## 地图、副本与动态分区缩放

`RoundMap.copies` 固定独立副本，`RoundMap.arenas` 保留原始选区。预检和每轮实际准入都按本轮登记队数解析，最终编号进入 `SessionContext.activeSubArenas()`。同一场地内的区共用时钟、成绩、观赛归属和释放流程。

| `ArenaSelection.Mode` | 输入 | 局内分区的解析 |
| --- | --- | --- |
| `AUTO` | 省略或 `--arena auto` | 网格按可用顺序取前 K 区，队道按队序分配 |
| `ALL` | `--arena all` | 选择并校验全部物理区，任何空区都会使请求失败 |
| `EXPLICIT` | `--arena 2,4` | 从 1 起，转成索引 1、3。保留输入顺序，拒绝空项、重复、越界和不可用区。容量覆盖须由点名地图的启动路径传入 |

`SubArenaSupport.resolve` 调用 `SubArenaScalingPolicy`，再由场地的 `validateSubArenas` 校验。`NONE` 按一个区解析。`PARTITIONED_GRID` 取 `K = clamp(ceilDiv(teams * playable, 16), 1, playable)`。零个可用区直接拒绝，稀疏布局保留物理编号。

`TEAM_LANE` 默认按队序一队一条。若管理员点名超额图，`GameStartService` 将 `capacityOverride` 传给分区选择，`TeamLaneVenue` 可按 `active[i % active.size()]` 循环分配。不得由游戏自行提升权限。

| 本轮队数（四区可用） | K | 每队四人的分席示例 |
| --- | --- | --- |
| 1–4 | 1 | 4 队共 16 席 |
| 5–8 | 2 | 8 队 `16+16` |
| 9–12 | 3 | 12 队 `16+16+16` |
| 13–16 | 4 | 16 队 `16+16+16+16` |

表中队数仅用于计算，仍要满足各游戏准入条件。四种网格玩法分别处理同队拆分和跨队余数。

- `LaserShowdown` 的 `LaserArenaAssignments` 在每队分配前打乱池顺序，再按已用席位升序稳定排序。先让队员各进不同区，用完一轮再循环，最终区间总人数差不超过 1。`AUTO` 跳过无出生点区，`ALL` 或显式选中空区时拒绝。`DAILY` 随机选一个可玩区。
- `FrostbiteShowdown` 先由 `FrostbiteSession` 按队伍 ID 排序，正式赛轮号减一，其他模式取 0。`FrostbiteRound` 按 UUID 确定队内序号。有未满员队伍时，按轮次轮转队内次序，跨队连续循环分席，保证每区至少有两队。满员时，队、成员和轮次均从 0 起，`multiply` 是 GF(4) 乘法，`^` 是异或。K 为 1、2、4 时取 `(member ^ multiply(team % 4, round)) % K`。K 为 3 时取 `((member ^ multiply(team % 4, round)) + team) % K`，按队轮转多出的一席，再查选区列表取物理编号。12 支四人队在算法支持的四个轮次索引中均为 `16+16+16`，正式赛仍循环三轮。
- `HotyCodyDusky` 在缩放后由 `CodyWave.allocate` 用 `StartAllocation.spread` 按 `(team + member) % K` 分盆。先限制盆数不超过人数的一半，若有盆不足两人，逐次缩短列表前缀重算，最少保留一盆。即使 `all` 也只把实际分到人的盆写入会话，保证有追逐对手。
- `TNTRun` 的 `assignSpawns()` 沿启用塔楼轮流发放出生点。队间延续偏移，累计人数恰好整除塔数时额外轮转一塔，避免每队首席总在同一塔。每轮重新打乱队内次序，避免同一批对手整场同塔。

### 运行时只使用活动区

以会话最终的 `activeSubArenas` 为准。`preloadLocations()` 只提交活动区落点，`inside` 与玩家专用边界检查排除未启用区。拾取点、传鱼、地板、TNT 雨、陨石和流沙按各自玩法限制在活动区。`SpectateMenu` 从 `namedSpectatorLocations()`（激光乱斗）或 `spectatorArenaLocations()`（其余网格）读取目的地，不补齐未启用区。菜单过滤不限制观众自由飞行。

### 地图与副本

`ArenaSlotManager` 统一注册、查询、调整与释放副本。子类不得另建副本索引。模板模式、运行坐标、迁移与发布见[地图模板与世界虚拟化](05-world-templates-and-virtualization.md)。

- 在管理器的 `load()` 中调用 `loadTemplateDefinitions` 发现并注册本地模板。Bingo 和速通猎人使用目录配置与生成世界。初始世界恢复由 `GameMapLifecycle` 跟踪，启动流程通过 `GameManager.whenInitialMapsLoaded()` 异步等待。副本使用 `createMapInstances` 创建，已构造完整的一组实例用 `registerMapInstances` 发布。只有整组构造成功才注册。`getArea` 返回代表实例，`getMapInstances` 返回该图的副本，`getRuntimeInstances` 枚举所有常驻实例。
- 调整数量沿用 `resizeMapInstances`。缩减时让活动副本完成自己的释放。删除、改名及卸载沿用基类的注销与 `onAreaDetached`，逐个释放所属副本及仍附着的会话。
- `--arena` 输入从 1 起，`ArenaSelection` 内部从 0 起。`auto` 和 `all` 由启动类型解释。复制场地先按物理编号检查占用，自动分配取足够的空闲副本。内部分区在同一局内分配，各区共享计时、结果、旁观和清理。`SubArenaSupport` 委托场地校验实际数量与出生点，`StartAllocation` 提供公共分配算法。
- 使用 `MapSetupTarget` 操作登记定义，编辑会话通过 `StudioTarget` 隔离工作副本。模板游戏使用 `TemplateEditorTarget`。配置对象或注册实例已替换时，旧的保存、编辑预览和重载回调都失效。同名重建也要做对象身份检查。`PrepareWrites` 跟踪未完成写入。比赛准入检查已发布的配置，沙盒中的未发布修改不影响现有发布版。
- 在 `StudioInspectorGui` 按空间、复制、参数和校验职责接入。点位和选区的读取复用 `StudioGeometry`，采点复用单槽画笔。复制玩法在 `StudioReplication` 覆盖源区、数量、旧范围清理和同步失败，参数在 `MapSettingsTab` 注册。测试继承与覆盖、保存留场、两种发布及放弃后的还原。
- 编辑检查玩家归属和地图锁。删除与改名还需检查全部副本、正式赛程已经选中的地图和启动中的任务。改名另外要求该游戏没有正在运行的正式赛，详见[地图改名契约](05-world-templates-and-virtualization.md#地图重命名契约)。加载或保存失败保留诊断和可恢复的数据，不能用默认地图覆盖未知版本。

例子中同一张 `trial` 有两个王牌竞速副本。正式赛指定红队和第二个副本，蓝队手动开局时用 `auto` 选图可取得第一个副本。若把游戏改成激光乱斗，`--arena 2,4` 表示一个运行实例内选两个分区，另一个队伍不能再以 `--arena 1` 抢同一个实例。

```text
/cc event start acerace trial Red --arena 2
/cc game start acerace auto Blue
```

## 交互教学的并发准入

`GamePreparation.startIntroduction()` 和重连路径先把当前连接传到教学落点，再设置模式和装备。`FeastLesson` 使用本队餐厅，`RiptideIntroductionRun` 使用独立教学模板，`LaserBoxIntroductionRun` 通过 `LaserBoxIntroductionSession` 共享四道。未成功进入目标世界时不能在大厅进入教学状态。

激光方盒按 `ArenaSlot` 登记各对的教学准入。四道均衡分配，按其他准入的实际占位选择出生点。事件按 `participants()` 校验攻击者和目标，冷却、弹药、提示和关闭只作用本对。验证八对同时进入、单对提前退出、同一副本再次准入及其余七对继续练习。

## 游戏介绍的统一格式

`config/rules.yml` v2 使用 `titles`、`schedule`、`games` 三个业务节点。`titles` 的每个标题为 1 至 10 个 Unicode 码点。`games.<PascalCase>` 下的 `goal`、`play`、`score`、`tips` 各为 1 至 4 行纯文本，每行 1 至 30 个码点，添加项目符号后须符合聊天单行宽度。标题与正文不写首尾空白、控制符、颜色代码或装饰分隔线。

每个游戏另需 `announcement.introduction` 与 `announcement.points` 两组非空公告，各至少包含一次 `<accent>` 高亮。`schedule.next-round-soon` 保存下轮提示。`GameIntroductions` 为这些行统一添加 `schedule.border`，正文中勿重复放置边框。

下面仅示范单个游戏的结构。编辑时保留同文件中其他游戏及四个公共标题。填入的规则和数值要核对当前玩法与运营配置。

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

`ConfigurationManager` 加载消息主题后校验整份介绍，待相关配置成功后发布新快照。缺少整个文件时会从资源复制。已有文件新增游戏要显式补齐，未知键、漏节、多节、空行和越界都应拒绝。地图 YAML 只保存地图和机制参数，禁止再写按图显示的 `rules` 介绍。远程场次在创建 manifest 时冻结介绍。测试入口为 `GameIntroductionsTest`。

## 现有玩法的扩展示例

### 两个空岛游戏

`GameModule.SKY_WARS` 与 `GameModule.SKY_BLOCKLE` 分别创建 `SkyIslandManager`。共用 `SkyIslandSession`、几何与边界算法，独立选择游戏目录、地图池、计分、介绍和显示名。机制从 `SkyIslandRules` 与地图读取，禁止按 `test_first`、`test_second` 猜玩法。用 `SkyIslandBoundaryRules` 对同一剩余秒数计算上下界和半径。预警、伤害、粒子和侧栏使用同一结果。检查分段首尾、相接区间、出生高度与最终中心高度。`SkyIslandBorder` 绘制粒子，`SkyBlockleMounts` 管理队伍坐骑、速度、淘汰归属和回收。挽具按队色解析，测试小写和带下划线的颜色。

### 采集、制作与教学

`FeastVanillaRecipes.validate` 在世界未挂载时按资源点、补给桶和工作站检查配方可达性。优先从 Paper 26.3 自带的 `data/minecraft/loot_table/blocks/` 读取方块掉落，计算普通工具多次采集可获得的材料。无内置表的环境使用回退规则。`validateMounted` 另查高度、实际资源方块、工作站及补给桶，再执行配方校验。

`BuildMartResources` 按局管理材料区与跳板，采集只更新最后采集刻，空闲 400 tick 后补给一次。`RiptideNotices` 在侧墙到来前同时停止选手和观众的题目预览，清除到期护盾提示。数学进度按人保存，停船关卡按赛道计划驱动。人机验证遵守[地图版本](../02-games/03-map-editing.md#人机验证地图版本)，注册失败、提交失败或卸载时释放事件绑定和工作队列。

### 竞速与跑酷

`AceRacePresentation` 管理计时、名牌、碰撞和显隐请求。`RacerProximity` 沿水平跨度较大的轴筛选候选，按同世界、三维距离不超过 8 格判定。每局按 UUID 分配稳定索引，复用查看者位集，只更新变化方向。激流仅影响发起者视角。退场解除关系，整局清空索引。下一圈重新过线才计时，折返只计总成绩，完赛计时条停在最后一圈。

`AceRaceCourseLoader` 和 `ParkourCourseLoader` 让编辑与运行采用同一排序和绑定规则。运行副本开局取得当前路线，独立保存跑者状态。`RaceCompletion` 以仍在本局的参赛者判断完成。离场后重新判定，DAILY 排除离线玩家，全部离线不能制造正常完赛。`ParkourTally` 统一主线、支线、星级和展示。验证高速跨越多个检查点、最后一人退出、断线重连、终点重复触发和同图并发。

- `AceRaceEditorPreview` 按预览持有任务、实体和原始配置行号。点击只接受当前编辑会话持有的实体。连接替换、新会话、重建同名地图和刷新重入时，旧请求只能清理自己的资源。调度或生成失败也要回收。
- `AceRaceCourse` 保存检查点与复活点绑定。非法行保留原始索引和诊断，意外运行异常终止构建。完整构建后再换快照，不暴露可修改的集合、向量或位置。
- `AceRaceLaunchPads` 同时管理待起跳请求和飞行预算。离开跳板只撤销待起跳，红色加速站和激流只释放飞行预算。落地或跨世界结束校正，死亡、完赛、重生、退出及清场释放对应状态。延时起跳和周期校正复查原连接、当前局和游戏资格。

### 分区与跨轮记录

`LaserArenaAssignments` 使用物理分区编号分配席位。即使两个出生点坐标相同，也按席位判定归属。`LaserRoundPlayer` 保存回合状态，`LaserShowdownScores` 为计分、实时榜与 DAILY 提供同一来源。枪械公共机制的现有边界见[共享机制说明](../03-reference/02-laser-weapons.md)。

激光类游戏跨轮选择及 `ParkourTagRotation` 的追击额度由正式赛登记持有，手动局、测试和 DAILY 只读写各自的局内状态。追击赛要先核对每队的可用次数能覆盖轮数，双方人选确认后才消费额度。烫手鳕鱼的持鱼者按分区管理，生存奖励和并列顺序按整个实例计算。任何分区或副本调整都要验证第一轮、换轮、停赛重开和迟到回调。

## 接入 DAILY

`DailyTeamAllocator` 按人数状态搜索并回放最优分配。激光乱斗的同行小队共享排队和退出归属，入场后各自比赛。`DailyStarts` 标识启动请求，`DailyTeams` 拥有临时队伍，`DailyLobbyDisplay` 发布大厅快照。取得场地后按原条目整组出队，失败保留排位并仅释放本次队伍。离线计时和结算标记归 `DailySession`，旧回调不得接管新会话。

1. 在 `DailyGameRegistry` 登记创建适配器的方法和最低排队组数。构造函数只绑定插件与游戏，实际场地按启动时的注册表查询。`DailyGameSettings` 从同一注册表读取 `games.<枚举名>.daily`。默认提供配置与默认开放是两项决定，逐项设置 `daily.enabled`。
2. 通过 `DailyRules` 定义人数、队伍尺寸、队数与倒计时。排队组数和人数各自校验一次，筛选能放入本局的小队后再复核实际入选集合。王牌竞速和跑路战士支持单人。激光乱斗允许一个排队组，仍须至少两名玩家。其他现有游戏至少两个排队组。
3. `DailyGameAdapter.availableSlots` 和 `start` 使用相同的可用条件。本地候选走 `GameAdmission.isDailyCandidate`，按游戏再检查可用分区或场地要求。异步启动前后都核对 `DailyGameAdapter.Attempt`，取消后返回的实例由原请求清理。不要修改正式队伍来凑临时队伍。
4. 接入 `DailySession`、进度、战绩及菜单。核对地图名、版本、规则版本、指标方向与排序。需要保存新纪录时同时检查数据库迁移、地图改名、PAPI、网页快照和失败重试。详细约束见[数据与交付](08-data-and-delivery.md#日常战绩)。
