# 游戏接入、机制组合与地图开发

维护现有玩法时，先确认这项游戏使用哪种场地、会话和赛制，再沿着开局、运行和结算排查调用链。接入新游戏时，按本文的注册步骤、代码骨架、动态分区和自由游玩规范补齐代码、配置、文档与测试。

运营开局方式见 [比赛启动指南](../02-games/02-game-start.md)，阶段流转与并发边界见 [比赛生命周期](07-match-lifecycle.md)。

## 游戏接入表

全部 23 项游戏在 `config/games.yml` 与 `config/rules.yml` 的 `games` 节点下，统一使用 `GameTypeEnum.configurationName()` 返回的 PascalCase 枚举名。`GamesConfig` 按这个键读取 `enabled`、`formal-maps`、`leaderboard-sync`、`daily`、`rules` 和 `scoring`。例如跑酷追击的追击次数上限写在 `games.ParkourTag.rules.max-chaser-times`。

命令与补全统一取 `commandName()`，本地模板目录由 `MapTemplateId.gameDirectory` 决定，中文显示名见 [游戏指南](../02-games/01-games.md)。

| 枚举 | 命令 | 启动类型 | 内部分区 | 正式轮次 | DAILY 适配器 | 主要入口与注意事项 |
| --- | --- | --- | --- | --- | --- | --- |
| `Bingo` | `bingo` | 多队 | 否 | 按序 | 有 | `BingoManager`、`BingoSession`。三维度共用题卡与计分，远程模式走执行路由 |
| `ParkourTag` | `parkourtag` | 双队副本 | 否 | 配对 | 无 | `ParkourTagManager`、`ParkourTagSession`。每个副本两条追击路线，按整场核对追击额度 |
| `BattleBox` | `battlebox` | 双队副本 | 否 | 配对 | 无 | `BattleBoxManager`、`BattleBoxSession`。每对独占平移副本，整批预热后统一放行 |
| `TNTRun` | `tntrun` | 多队 | 是 | 首图三轮 | 无 | `TNTRunManager`、`TNTRunSession`。按启用塔楼轮转出生点，只扫描已加载地板并限制 TNT 雨 |
| `LaserShowdown` | `lasershowdown` | 多队 | 是 | 首图三轮 | 有 | `LaserShowdownManager`、`LaserShowdownSession`。按出生池负载分席，日常局随机启用一区 |
| `SkyWars` | `skywars` | 多队 | 否 | 按序 | 无 | `SkyIslandManager`、`SkyIslandSession`。共用空岛框架，独立读取乱斗规则与地图池 |
| `SkyBlockle` | `skyblockle` | 多队 | 否 | 按序 | 无 | `SkyIslandManager`、`SkyIslandSession`。独立读取生存战规则、坐骑与地图池 |
| `TGTTOS` | `tgttos` | 多队 | 否 | 按序 | 无 | `TGTTOSManager`、`TGTTOSSession`。起跑格方块消失绑定本局地形快照 |
| `DragonEggCarnival` | `dragoneggcarnival` | 决赛 | 否 | 决赛 | 有 | `DragonEggCarnivalManager`、`DragonEggCarnivalSession`。日常由两支临时队进入，准备阶段等待末影龙生成 |
| `ParkourWarrior` | `parkourwarrior` | 多队 | 否 | 按序 | 有 | `ParkourWarriorManager`、`ParkourWarriorSession`。同图副本隔离路线进度，日常支持单人 |
| `HotyCodyDusky` | `hotycodydusky` | 多队 | 是 | 循环三轮 | 无 | `HotyCodyDuskyManager`、`HotyCodyDuskySession`。正式赛只用配置池，分盆传鱼、全局计分 |
| `BuildMart` | `buildmart` | 多队 | 否 | 按序 | 无 | `BuildMartManager`、`BuildMartSession`。按本局队数分配地块，各队共用材料中心 |
| `Dodgebolt` | `dodgebolt` | 决赛 | 否 | 决赛 | 无 | `DodgeboltManager`、`DodgeboltSession`。多分局累计胜场，胜方展示后再结算 |
| `AceRace` | `acerace` | 多队 | 否 | 按序 | 有 | `AceRaceManager`、`AceRaceSession`。同图副本独立计圈、跳板和显隐，日常支持单人 |
| `RiptideRush` | `riptide` | 多队 | 否 | 循环三轮 | 无 | `RiptideRushManager`、`RiptideRushSession`。按赛程与轮次接管预建赛道，连续通过赛段 |
| `FrostbiteShowdown` | `frostbite-showdown` | 多队 | 是 | 循环三轮 | 无 | `FrostbiteManager`、`FrostbiteSession`。按轮次正交交叉分席，各区汇总结算 |
| `FrostHunter` | `frosthunter` | 多队 | 否 | 循环三轮 | 无 | `FrostHunterManager`、`FrostHunterSession`。2 至 16 队同场，每队至多 4 人，按存活与出局时刻排名 |
| `FrostbiteConquest` | `frostbite-conquest` | 多队 | 否 | 循环三轮 | 无 | `ConquestManager`、`ConquestSession`。2 至 16 队同场，每队至多 4 个登记席位 |
| `LaserBox` | `laserbox` | 双队副本 | 否 | 配对 | 无 | `LaserBoxManager`、`LaserBoxSession`。正式赛程内保留选枪偏好，换副本仍可读取 |
| `SulfurSoccer` | `sulfursoccer` | 决赛 | 否 | 决赛 | 无 | `SulfurSoccerManager`、`SulfurSoccerSession`。每队 1 至 4 人，按冠军条件推进 |
| `CraftingFeast` | `craftingfeast` | 多队 | 是 | 按序 | 有 | `CraftingFeastManager`、`CraftingFeastSession`。每队一间餐厅，首轮支持 `FeastLesson` 交互教学 |
| `IAmNotARobot` | `iamnotarobot` | 多队 | 是 | 按序 | 无 | `RobotManager`、`RobotSession`。每队至多 4 席，按队序独占赛道 |
| `MineHunt` | `minehunt` | 多队 | 否 | 仅日常 | 有 | `MineHuntManager`。按阵营冻结名册与参数，两阵营使用本场独立三维度世界 |

正式轮次列含义如下：

- **按序**：配置的每张正式图各打一轮。
- **首图三轮**：使用第一张可用正式图连续打满三轮。
- **循环三轮**：按配置池顺序循环取满三轮。
- **配对**：偶数队总轮数为 `min(9, 队数 - 1)`，奇数队为 `min(9, 队数)` 且每轮一队轮空。前半程向上取整做循环赛预排，后半程按累计胜负和历史交手重排。管理员点名副本容量不足的图时，按批次展开。
- **决赛**：由 `FinaleStart` 单独启动。
- **仅日常**：不进入正式赛程，只在自由游玩模式开放。

表内的 DAILY 列只说明代码是否实现了适配器。玩家能否在界面里看到并加入，还取决于游戏总开关、`daily.enabled`、服务器大厅模式和可用场地，见 [自由游玩模式](../02-games/04-daily-mode.md)。

> [!IMPORTANT]
> 本节的七列表会被 `FormalEventMapResolverTest` 和 `scripts/check-docs.py` 直接解析校验。不要在本节内增加其他表格，增删游戏时必须同步更新枚举名、命令名和全部列的取值。

## 二十三项游戏场地与会话架构矩阵

下表按 `GameTypeEnum` 顺序列出 23 项游戏的运行时装配结构。其中 `BoutFlow` 只管单次准入内的局内推进，与上表的正式赛跨轮赛制彼此独立。

| 游戏枚举 | Manager 与 Slot | VenueLayout 与 SubArenaPolicy | BoutFlow | Session 与 Events | Sidebar 与展示 |
| --- | --- | --- | --- | --- | --- |
| `Bingo` | `BingoManager`、`BingoSlot`，远端用 `RemoteWorldManager`、`RemoteBingoSlot` | `BingoVenue` 或远端 `RemoteClusterVenue`，策略 `NONE` | `SingleBoutFlow`，仅本地使用 | `BingoSession`、`BingoEvents`，远端用 `WorkerMatchSession`、`WorkerListener` | `BingoSidebar`，远端用 `WorkerSidebar` |
| `ParkourTag` | `ParkourTagManager`、`ArenaSlot` | `DualTrackPairedVenue`，策略 `NONE` | `PairedDuelBoutFlow` | `ParkourTagSession`、`ParkourTagEvents` | `ParkourTagSidebar`，显示双方对阵 |
| `BattleBox` | `BattleBoxManager`、`ArenaSlot` | `PairedCopyVenue`，策略 `NONE` | `PairedDuelBoutFlow` | `BattleBoxSession`、`BattleBoxEvents` | `BattleBoxSidebar`，显示双方对阵 |
| `TNTRun` | `TNTRunManager`、`ArenaSlot` | `PartitionedGridVenue`，策略 `PARTITIONED_GRID` | `SingleBoutFlow` | `TNTRunSession`、`TNTRunEvents` | `TNTRunSidebar`，显示存活人数与降雨倒计时 |
| `LaserShowdown` | `LaserShowdownManager`、`ArenaSlot` | `PartitionedGridVenue`，策略 `PARTITIONED_GRID` | `SingleBoutFlow` | `LaserShowdownSession`、`LaserShowdownEvents` | `LaserShowdownSidebar`，显示击杀数 |
| `SkyWars` | `SkyIslandManager`、`ArenaSlot` | `SingleArenaVenue`，策略 `NONE` | `SingleBoutFlow` | `SkyIslandSession`、`SkyIslandEvents` | `SkyIslandSidebar`，显示存活人数与队数 |
| `SkyBlockle` | `SkyIslandManager`、`ArenaSlot` | `SingleArenaVenue`，策略 `NONE` | `SingleBoutFlow` | `SkyIslandSession`、`SkyIslandEvents` | `SkyIslandSidebar`，显示存活人数与队数 |
| `TGTTOS` | `TGTTOSManager`、`ArenaSlot` | `SingleArenaVenue`，策略 `NONE` | `SingleBoutFlow` | `TGTTOSSession`、`TGTTOSEvents` | `TGTTOSSidebar`，显示抵达人数 |
| `DragonEggCarnival` | `DragonEggCarnivalManager`、`DragonEggCarnivalSlot` | `SingleArenaVenue`，策略 `NONE` | `PairedDuelBoutFlow` | `DragonEggCarnivalSession`、`DragonEggCarnivalEvents` | `DragonEggCarnivalSidebar`，显示双方积分 |
| `ParkourWarrior` | `ParkourWarriorManager`、`ArenaSlot` | `MultiplexedTrackVenue`，策略 `NONE` | `SingleBoutFlow` | `ParkourWarriorSession`、`ParkourWarriorEvents` | `ParkourWarriorSidebar`，显示主线与支线 |
| `HotyCodyDusky` | `HotyCodyDuskyManager`、`ArenaSlot` | `PartitionedGridVenue`，策略 `PARTITIONED_GRID` | `SingleBoutFlow` | `HotyCodyDuskySession`、`HotyCodyDuskyEvents` | `HotyCodyDuskySidebar`，显示波次与持鱼者 |
| `BuildMart` | `BuildMartManager`、`ArenaSlot` | `HubAndTeamPlotsVenue`，策略 `NONE` | `SingleBoutFlow` | `BuildMartSession`、`BuildMartEvents` | `BuildMartSidebar`，显示星级与金色蓝图 |
| `Dodgebolt` | `DodgeboltManager`、`DodgeboltSlot` | `SingleArenaVenue`，策略 `NONE` | `MultiBoutMatchFlow` | `DodgeboltSession`、`DodgeboltEvents` | `DodgeboltSidebar`，显示局号与双方胜场 |
| `AceRace` | `AceRaceManager`、`ArenaSlot` | `MultiplexedTrackVenue`，策略 `NONE` | `SingleBoutFlow` | `AceRaceSession`、`AceRaceEvents` | `AceRaceSidebar`，显示圈速与检查点 |
| `RiptideRush` | `RiptideRushManager`、`RiptideRushSlot` | `ProceduralCourseVenue`，策略 `NONE` | `MultiBoutMatchFlow` | `RiptideRushSession`、`RiptideRushEvents`、`RiptideIntroductionSession` | `RiptideRushSidebar`，显示进度、存活与挑战 |
| `FrostbiteShowdown` | `FrostbiteManager`、`ArenaSlot` | `PartitionedGridVenue`，策略 `PARTITIONED_GRID` | `SingleBoutFlow` | `FrostbiteSession`、`FrostbiteEvents` | `FrostbiteSidebar`，显示击杀与冻结状态 |
| `FrostHunter` | `FrostHunterManager`、`ArenaSlot` | `SingleArenaVenue`，策略 `NONE` | `SingleBoutFlow` | `FrostHunterSession`、`FrostHunterEvents` | `FrostHunterSidebar`，显示目标、热量、存活与追猎环 |
| `FrostbiteConquest` | `ConquestManager`、`ArenaSlot` | `SingleArenaVenue`，策略 `NONE` | `SingleBoutFlow` | `ConquestSession`、`ConquestEvents` | `ConquestSidebar`，显示分数、状态与轮号 |
| `LaserBox` | `LaserBoxManager`、`ArenaSlot` | `PairedCopyVenue`，策略 `NONE` | `PairedDuelBoutFlow` | `LaserBoxSession`、`LaserBoxEvents`、`LaserBoxIntroductionSession` | `LaserBoxSidebar`，显示双方进度与击杀 |
| `SulfurSoccer` | `SulfurSoccerManager`、`SulfurSoccerSlot` | `SingleArenaVenue`，策略 `NONE` | `MultiBoutMatchFlow` | `SulfurSoccerSession`、`SulfurSoccerEvents` | `SulfurSoccerSidebar`，显示进球数、目标与状态 |
| `CraftingFeast` | `CraftingFeastManager`、`ArenaSlot` | `TeamLaneVenue`，策略 `TEAM_LANE` | `SingleBoutFlow` | `CraftingFeastSession`、`CraftingFeastEvents`、`FeastLesson` | `CraftingFeastSidebar`，显示订单、评价与连击 |
| `IAmNotARobot` | `RobotManager`、`ArenaSlot` | `TeamLaneVenue`，策略 `TEAM_LANE` | `SingleBoutFlow` | `RobotSession`、`RobotEvents` | `RobotSidebar`，显示房间与剩余时间 |
| `MineHunt` | `MineHuntManager`、`MineHuntSlot`，远端用 `RemoteMineHuntSlot` | `SingleArenaVenue`，策略 `NONE`，绑定本场三维度 | 单局正计时 | `MineHuntSession`、`MineHuntMatch`，远端用 `MineHuntWorkerRuntime` | 显示存活人数、猎人等待与经过时间 |

两款自然世界游戏的执行链路与模板游戏不同：

- **速通猎人**：`DailyStarts` 先开启阵营偏好窗口，`MineHuntFactionPlanner` 结合同行小队把玩家分成两支临时队，再冻结开局清单。本地 `MineHuntSession` 与远程 `RemoteMineHuntSlot` 共用 `MineHuntResult` 和 `MineHuntReplayEngine`，战绩统一由 `DailyMatchProgress` 汇总，三维度世界由 `ManagedWorldService` 按代轮换。参数见 [速通猎人参数](../03-operations/01-configuration-reference.md#速通猎人参数)。
- **Bingo**：本地模式用 `BingoSlot` 驱动 `BingoSession`。远程模式每次开局创建一次性 `RemoteBingoSlot` 并使用 `MatchDriver.Remote`，Core 只负责名册、执行上下文和结算，不创建本地会话或监听器。实际玩法在 Worker 侧由 `WorkerMatchSession`、`BingoWorkerRuntime`、`WorkerListener`、`WorkerEvents` 和 `WorkerSidebar` 完成，见 [远端提交与资源交还](10-bingo-development.md#远端提交与资源交还)。

## 核心组合维度与新游戏接入骨架

一场本地比赛由四个互相正交的维度拼装而成。把职责分清，新玩法才能直接复用准入、保护、结算和地图恢复逻辑，不用重复写状态机。

| 维度 | 决定什么 | 核心类型与边界 |
| --- | --- | --- |
| 场地（Slot） | 同一张地图能否同时开多局 | `ArenaSlotManager<C, S>` 管理每张图的常驻 `ArenaSlot<C>`。副本持有配置、物理编号、布局工厂、`SessionFactory` 和至多一个活动会话 |
| 会话（Session） | 本局有哪些人，成绩记到谁头上 | `MatchSession<C>` 保存本局名册、启用分区和玩法进度。多队用 `MultiTeamMatchSession<C>`，双队对阵用 `PairedMatchSession<C>`。每局必须新建实例 |
| 布局（Venue） | 哪些空间可用，按什么顺序分配 | `VenueLayout` 提供活动区、边界、落点和观赛位。`SubArenaScalingPolicy` 在准入时计算分区，世界挂载后 `createVenue()` 可以按本局名册生成动态几何 |
| 赛制（BoutFlow） | 单次准入内何时结束或进入下一分局 | `SingleBoutFlow` 一局定胜负，`PairedDuelBoutFlow` 叠加双方对手关系，`MultiBoutMatchFlow` 驱动多分局推进。正式赛跨轮换图和配对交给赛程管理 |

不要把“多副本”和“多分区”混为一谈。独立副本各自有独立的 `GameRun`、会话和计时，哪怕像 `MultiplexedTrackVenue` 这样共用同一片物理赛道，也要严格隔离进度与玩家显隐。相反，一个场地内的多个分区共享同一局时钟和结算，因此 `DualTrackPairedVenue` 的两侧和 `HubAndTeamPlotsVenue` 的各队地块不会暴露 `--arena` 选区。侧栏数据通过 `ArenaSlot.contributeSidebar` 委托给当前会话，再交由 `<Game>Sidebar` 读取，展示层不能另存一份比赛状态。

阶段钩子、事件监听和定时任务也统一收口在框架里：

- 会话激活前用 `phase` 注册阶段钩子，用 `attach` 挂载 `MechanicTrait`。`session.attach()` 会自动挂上 `MatchProtectionTrait`，用 `EventScope.protect` 保护旁观、介绍、倒计时和赛后等待状态的玩家。
- 在 `onOpen()` 内使用 `events.on`、`events.listen` 和 `events.onMove` 注册玩法监听器。`ScopedEventRouter` 复用 Bukkit 订阅并按场地分发。只在单个阶段生效的监听器放进 `phaseEvents(stage)`，离开阶段就会自动注销。
- 定时与延迟任务一律交给 `RoundTasks` 或会话的 `eachGameTick`、`laterInGame`，异步回调使用 `guard` 核对代次。不要在场地或会话中直接调用 Bukkit 的 `runTask*`。
- 当前分局结束时调用 `finishBout()`，由 `BoutFlow` 判断进入下一分局还是转入终局结算。

### 新游戏接入骨架

下面是一份单副本多队游戏的最小接入骨架，省略包名和导入，实际项目按职责拆到对应子包中：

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

玩法向玩家施加弹射、击退、速度脉冲或激流位移时，统一通过平台层的 `MovementAuthority` 执行（例如 `setVelocity`、`launch`、`knockback`）。它会按动作类型授予有限 tick 的反作弊豁免，并在检测到可选插件 Vulcan 时经 `VulcanExemptionBridge` 自动放行。

发起位移前仍要先核对玩家连接与参赛资格。正式参赛 Bot 的豁免由 `VulcanBotExemptionBridge` 与外部 CCAntiCheat 依据服务端权威身份校验，不能靠用户名或队标放行，详见 [正式 Bot 与运行预算](11-engineering-constraints-and-standards.md#七正式-bot-与运行预算)。

## 容量校验与新增游戏全流程

### 满编容量与反例矩阵

新增游戏时必须同时定义配置容量、场地几何和重连规则。`FormalCapacityCheck` 按队数、单队上限和总人数把关，`FormalMapAudit` 在加载期输出告警。自动选图会严格拒绝容量不足的地图，只有管理员显式点名地图注册名时才允许覆盖告警。

| 场地拓扑 | 满编验收目标 | 必须覆盖的反例测试 |
| --- | --- | --- |
| 双队副本（配对） | 16 队对应 8 个物理副本，同批预热后一起放行 | 缺少 1 个可用副本、同 tick 并发抢占、部分副本启动失败 |
| 独占队道或餐厅 | 16 条赛道或 16 间餐厅，每道满足 4 人席位 | 空道、重复编号、选区数量不足 |
| 多区网格 | 4 区覆盖 64 席，逐区检查出生点与观赛点 | 禁用区仍被机关扫描、缩区后容量判断出错 |
| 单图多队或决赛 | 64 个安全席位，决赛按双方上限验收 | 净空不足、下方无实心支撑、多人挤在同一格 |

几何验收细则见 [场地几何验收](../02-games/03-map-editing.md#场地几何验收)。新增游戏还必须同步补齐 [逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表)，覆盖死亡同刻掉线、隐藏状态掉线、重连恢复和跨轮失效。

### 从注册到首局的七个步骤

1. **注册枚举与模块**：能独立进入命令、投票、地图池和计分的玩法单独建项。在 `GameTypeEnum` 补齐枚举、命令名、布局和显示映射，在 `GameModule` 注册类型化条目并确保可反查枚举。代码已知类型时用 `manager(GameModule.ACE_RACE)`，只有动态枚举时用 `getAreaManager(game)`。
2. **选定场地与赛程**：常驻副本用 `ArenaSlot<C>`，每局新建 `MultiTeamMatchSession<C>` 或 `PairedMatchSession<C>`。决赛接入 `FinaleGameRegistry`，普通赛程由 `FormalScheduleRegistry` 自动归集，双队批量开局接入 `GameStartRules` 的 `PAIRED_COPIES` 分支。需要特殊轮间准备时参考 `RiptideRushScheduleManager` 覆写对应钩子。
3. **搭建配置、包结构与编辑流程**：在 `core/core-games/src/main/resources/` 新增 `<game_slug>/map.yml`。代码按 `games/<game>/` 根 Manager 加 `config/`、`runtime/`、`mechanics/`、`geometry/`、`model/`、`presentation/` 按需拆包。通过 `PrepareSessionManager` 和 `PrepareFlowDefinition` 接入 Map Studio，只采集局部坐标，不要设计“选择或绑定世界”步骤，测通创建、编辑、保存草稿、发布、改名和删除。
4. **复用统一启动与准入入口**：用 `GameStartArguments` 解析命令参数，把共享校验写进 `GameStartRules` 和 `GameAdmission`，同时服务手动局、正式赛、`TestSessionManager` 和自由游玩。不要在命令、菜单或监听器里复制人数判断。
5. **实现玩法接口与状态收敛**：按需实现 `spi/game/` 下的 `MatchDriver`、`SubArenaCapable`、`CustomAdmissionRules`、`FinaleGameAdapter`、`SidebarContributor`、`SpectateMenuDescriptor`、`LocatorBarProvider` 和 `InteractiveArenaListener`。把同一玩家的关联字段收进同一个模型对象，每次事件回调、周期扫描和延迟任务都要复核 `isGameplayParticipant`。
6. **补齐配置、展示与文档**：补全 `games.yml`、`rules.yml`、`scoreboards.yml`、`message.yml` 和 `gui.yml`，同步更新 [游戏指南](../02-games/01-games.md)、本文两张总表、[逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) 和 [无人测试支持范围](../06-unattended-testing/03-game-test-progress.md)。
7. **跑通契约测试与隔离回归**：先写纯规则、非法配置和容量拒绝单测，再测通各种启动模式、停赛和立即复用，最后跑完 [开发检查](../../scripts/README.md#开发检查)、[比赛启动验证](../05-validation/01-game-start-validation.md) 和 [生命周期回归](../05-validation/06-lifecycle-regression.md)。移动过类路径后执行一次 clean 构建。

### 合并前的配置与展示核对

- 受管 YAML 统一以 `dont-edit-this.version: 2` 开头，并在 `games.yml`、`rules.yml` 和 `scoreboards.yml` 中使用 `GameTypeEnum.configurationName()` 注册。单测覆盖默认值、未知游戏名、缺字段，以及原生侧栏每个 `{...}` 变量的来源。
- `config/message.yml` 在 `catalog.games.<PascalCase>` 填全中英文名、图标材质、主题色、分类和简介供 `GameDisplayCatalog` 复用。局内、编辑和日志文案统一用语义键和 `ThemePalette` 标签，不用数字尾缀和传统颜色码，占位符 `%...%` 只替换一次。
- `config/gui.yml` 用 `use:` 引用 `buttons.*` 并只写差异字段，槽位写成 `[0, 1, 2]`。核对投票、日常、战绩、观战和 Map Studio 在空列表和分页时的表现。
- 模板坐标使用局部映射 `{x, y, z, yaw, pitch}` 和向量 `{x, y, z}`，位置最多 4 位小数、角度最多 2 位小数，只有大厅位置带 `world`。结构版本、内容修订号和 `TemplateWorldFormat` 各自独立。
- 同步更新枚举数量断言、默认资源、三列游戏指南、七列游戏接入表与架构矩阵，跑通 [开发检查](../../scripts/README.md#开发检查)。涉及跨服逻辑时两端一起核对。

## 地图、副本与动态分区缩放

开局计划里的 `RoundMap.copies` 指定具体物理副本，`RoundMap.arenas` 保存原始 `--arena` 参数。预检和每轮实际准入都会由 `SubArenaSupport.resolve` 调用 `SubArenaScalingPolicy`，再经场地 `validateSubArenas` 校验，结果写入 `SessionContext.activeSubArenas()`。命令输入从 1 开始编号，`ArenaSelection` 内部统一转为从 0 开始。

| `ArenaSelection.Mode` | 命令写法 | 解析与校验规则 |
| --- | --- | --- |
| `AUTO` | 省略或 `--arena auto` | `NONE` 按单区解析；`PARTITIONED_GRID` 按可用顺序取前 `K = clamp(ceilDiv(teams * playable, 16), 1, playable)` 区，无可用区直接拒绝，稀疏网格保留原物理编号；`TEAM_LANE` 按队序一队一道 |
| `ALL` | `--arena all` | 选中全部物理区并逐一校验，只要存在无出生点的空区就拒绝 |
| `EXPLICIT` | `--arena 2,4` | 转为 0 起索引（例如 1、3）并保持输入顺序；拒绝空项、重复编号、越界或不可用区。管理员显式点名超额地图时，`GameStartService` 传入 `capacityOverride`，允许 `TeamLaneVenue` 按 `active[i % active.size()]` 循环分配 |

以四区全可用、每队 4 人的网格图为例，自动缩放的分席结果如下（实际开赛仍需满足各游戏最低人数和队数限制）：

| 本轮登记队数 | 启用区数 K | 每队 4 人的分席分布 |
| --- | --- | --- |
| 1 至 4 | 1 | 4 队共 16 席 |
| 5 至 8 | 2 | 8 队按 16+16 分配 |
| 9 至 12 | 3 | 12 队按 16+16+16 分配 |
| 13 至 16 | 4 | 16 队按 16+16+16+16 分配 |

四款多区网格游戏的分席策略各有侧重：

- **激光乱斗（`LaserArenaAssignments`）**：为每支队伍分配前先打乱出生池顺序，再按当前已用席位升序稳定排序。这样会优先把同队成员分散到不同分区，用完一轮后再循环，保证各区总人数差不超过 1。`AUTO` 会跳过无出生点的区，`ALL` 或显式选中空区则拒绝；日常局随机启用一个可用区。
- **霜冻决斗（`FrostbiteRound`）**：`FrostbiteSession` 先按队伍 ID 排序，正式赛取 `轮号 - 1`，其余模式取 0，队内按 UUID 排定成员序号。存在未满编队伍时，按轮次轮转队内顺序并跨队连续循环，确保每区至少两支队伍。全员 4 人满编时，采用 GF(4) 乘法与异或做正交交叉分席：K 为 1、2、4 时取 `(member ^ multiply(team % 4, round)) % K`，K 为 3 时取 `((member ^ multiply(team % 4, round)) + team) % K` 轮转余席，最后映射回物理区号，保证 12 支满编队在所有轮次下都精确保持 16+16+16。
- **烫手鳕鱼（`CodyWave.allocate` 与 `StartAllocation.spread`）**：按 `(team + member) % K` 分盆，但先将最大盆数限制在总人数的一半以内。如果仍有盆不足 2 人，就逐步缩短列表前缀重算，最少保留 1 盆。这样即使使用 `--arena all`，也不会出现无人可追的空盆。
- **TNT 飞跃（`assignSpawns()`）**：沿启用塔楼轮流分配出生点，并在队间延续偏移。如果累计人数恰好整除塔楼数，就额外多转一塔，避免每队第一位成员总落在同一座塔。每轮还会重新打乱队内次序，防止同一批对手整场撞在同一座塔里。

比赛运行期的一切操作都必须收口在 `activeSubArenas` 内：`preloadLocations()` 只预热活动区落点，`inside` 和边界检查排除禁用区，道具刷新、传鱼、地板消融、TNT 雨、陨石和流沙都不触碰禁用区。`SpectateMenu` 只展示 `namedSpectatorLocations()`（激光乱斗）或 `spectatorArenaLocations()`（其余网格）中的活动区，但不限制观众自由飞行。

副本生命周期必须统一交给 `ArenaSlotManager`。子类不要另建副本索引，而是使用 `loadTemplateDefinitions`、`createMapInstances`、`registerMapInstances`、`resizeMapInstances`、`getArea`、`getMapInstances`、`getRuntimeInstances` 和 `onAreaDetached`。初始加载进度由 `GameMapLifecycle` 跟踪，并通过 `GameManager.whenInitialMapsLoaded()` 暴露。地图编辑接入 `MapSetupTarget`、`TemplateEditorTarget`、`StudioInspectorGui`、`StudioGeometry`、`StudioReplication`、`MapSettingsTab` 和 `PrepareWrites`，草稿不会影响正在使用的已发布修订。

注意区分“副本编号”和“分区编号”。例如同图 `trial` 拥有 2 个王牌竞速副本时，红队占用了第 2 副本，蓝队仍可用自动选图启动第 1 副本：

```text
/cc event start acerace trial Red --arena 2
/cc game start acerace auto Blue
```

但如果是单副本多区游戏（例如激光乱斗），`--arena 2,4` 表示这一个副本同时启用第 2 和第 4 分区，此时整张副本已被占用，其他队伍不能再用 `--arena 1` 抢占同一个副本。

## 交互教学的并发准入

`GamePreparation.startIntroduction()` 和重连恢复路径都必须遵守同一顺序：先把玩家传送到教学世界，确认抵达后再切换游戏模式并发放教学装备。这样可以避免离开大厅区域时被 WorldGuard 规则覆盖掉教学模式。传送失败时，绝不能让玩家留在大厅却进入教学状态。

三项交互教学的承载方式如下：

| 教学入口 | 使用空间 | 隔离与并发要点 |
| --- | --- | --- |
| `FeastLesson` | 本队餐厅 | 挂在当前合成盛宴会话内，教学期间不记正式分 |
| `RiptideIntroductionRun` | 独立教学模板 | 与正式赛段共享通知与提示规范，不另开比赛局 |
| `LaserBoxIntroductionRun` | 共享教学世界的 4 条赛道 | 借助 `LaserBoxIntroductionSession` 允许最多 8 对选手并发共用 |

激光方盒教学虽然共用同一个教学世界，但四条赛道的负载与出生点占位跨会话统一统计，攻击者与目标校验、换弹、冷却和关闭清理严格隔离在各自 `participants()` 内。修改这部分逻辑时，必须验证 8 对并发、单对提前离场和同副本立即再次准入。

## 游戏介绍的统一格式

`config/rules.yml` 包含四个业务节点：`titles`、`voting`、`schedule` 和 `games`。其中规则介绍由 `titles`、`schedule` 和 `games` 共同驱动：

- `titles` 下每个标题长度限制为 1 至 10 个 Unicode 码点。
- `games.<PascalCase>` 下的 `goal`、`play`、`score`、`tips` 四节，每节写 1 至 4 行纯文本，每行 1 至 30 个码点以适应聊天栏单行宽度。严禁首尾空白、控制字符、颜色码或手写装饰线。
- `announcement.introduction` 和 `announcement.points` 不能为空，且每组至少包含一个 `<accent>` 高亮标签。
- 下轮提示写在 `schedule.next-round-soon`。边框由 `GameIntroductions` 按 `schedule.border` 统一包裹，正文不要自己画线。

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

`ConfigurationManager` 在主题色板就绪后，使用 `GameIntroductions` 整份校验 `rules.yml`（对应单测 `GameIntroductionsTest`）。遇到未知游戏键、缺节、多节、空行或超宽行会直接拒绝加载。地图自身的 `map.yml` 只保存空间与机制参数，不要在里面写按图展示的规则文案。远程场次会在构造开局清单时冻结整份规则介绍。

## 常见玩法的专项实现参考

### 空岛、采集、制作与教学

- **空岛共用框架**：`GameModule.SKY_WARS` 和 `GameModule.SKY_BLOCKLE` 分别创建独立的 `SkyIslandManager`，共用 `SkyIslandSession`、几何模型和边界计算，但各自读取对应的目录、地图池、计分和规则介绍。玩法差异一律读 `SkyIslandRules` 与地图配置，不要靠地图名猜测。`SkyIslandBoundaryRules` 基于同一个剩余秒数计算上下界与水平半径，保证预警、扣血、粒子（`SkyIslandBorder`）和侧栏完全一致。空岛生存战的坐骑归 `SkyBlockleMounts` 管理，挽具按队色解析，测试要覆盖小写和带下划线的颜色名。
- **配方校验与材料补货**：`FeastVanillaRecipes.validate` 在世界未挂载时，根据资源点、补给桶和工作站推导可达的原版配方。它优先读取 Paper 26.3 内置的 `data/minecraft/loot_table/blocks/` 方块掉落表来计算可采集材料，无内置表时再走回退规则。世界挂载后由 `validateMounted` 进一步校验真实方块与高度。匹配赛建的 `BuildMartResources` 按局管理材料区与跳板，采集只刷新最后采集刻，在空闲 400 tick 后统一补货一次。
- **激流与人机验证**：`RiptideNotices` 在侧墙逼近前同步关闭选手与观众的题目预览，并清理过期护盾提示。数学关卡按人维护进度，停船关卡按赛道计划推进。人机验证遵循 [人机验证地图版本](../02-games/03-map-editing.md#人机验证地图版本)，注册失败、提交失败或卸载时必须释放全部事件绑定和工作队列。

### 竞速、跑酷与跨轮记录

- **竞速显隐与完赛**：`AceRacePresentation` 配合 `RacerProximity` 沿水平跨度较大轴筛选 8 格内的同世界选手，复用位集做增量显隐，激流加速视觉只影响发起者。`AceRaceCourseLoader` 与 `ParkourCourseLoader` 统一编辑和运行期的检查点排序与绑定规则。`RaceCompletion` 只依据仍在局内的选手判断完赛，日常局会排除离线玩家，全员离线不能算作正常完赛。`ParkourTally` 统一计算主线、支线和星级。
- **预览快照与跳板预算**：`AceRaceEditorPreview` 持有预览任务、展示实体和原始配置行号，只接受当前编辑会话持有的实体点击，并在连接替换、重建同名图或刷新重入时清理旧资源。`AceRaceCourse` 构建完成后一次性发布不可变快照。`AceRaceLaunchPads` 把待起跳请求与飞行预算分开管理：离开跳板只撤待起跳，加速站与激流释放飞行预算，落地、跨世界、死亡、完赛或退场时清空状态。
- **跨轮状态归属**：`LaserRoundPlayer` 和 `LaserShowdownScores` 统一服务计分、实时榜与日常统计，枪械公共机制见 [Laser 枪械系统](../03-reference/02-laser-weapons.md)。激光方盒的选枪偏好和 `ParkourTagRotation` 的追击额度都归正式赛程登记持有，手动局、测试局和日常局只读写自己的局内状态。跑酷追击开赛前先校验每队剩余追击次数能覆盖总轮数，且在双方确认人选后才扣减额度。烫手鳕鱼的持鱼状态按盆维护，生存奖励和并列排名按整场统一计算。

## 接入 DAILY

自由游玩模式的排队分队由 `DailyTeamAllocator` 按小队人数状态搜索最优分配。激光乱斗的同行小队共享排队与退出归属，入场后各自独立作战。`DailyStarts` 标识启动请求，`DailyTeams` 管理临时队伍，`DailyLobbyDisplay` 发布大厅快照，离线倒计时与结算标记归 `DailySession`，旧回调不能接管新会话。拿到场地后按原条目整组出队；启动失败则保留排位，只释放这次创建的临时队伍。

为新游戏接入 DAILY 需要完成四步：

1. **注册适配器与配置**：在 `DailyGameRegistry` 注册适配器工厂和最低排队组数。适配器构造器只绑定插件和游戏，真正启动时再从注册表查询可用场地。在 `config/games.yml` 配置 `games.<PascalCase>.daily`，由 `DailyGameSettings` 读取，是否对玩家开放由 `daily.enabled` 单独控制。
2. **声明匹配规则**：通过 `DailyRules` 定义人数上下限、单队上限、队数和倒计时，分别校验排队组数与入选人数。王牌竞速和跑路战士支持 1 组且允许单人，激光乱斗和速通猎人允许 1 组但至少 2 人，其余支持 DAILY 的游戏至少需要 2 组。
3. **统一候选场地校验**：`DailyGameAdapter.availableSlots` 和 `start` 共用 `GameAdmission.isDailyCandidate`，再叠加玩法自身的分区或容量检查。异步启动前后都要核对 `DailyGameAdapter.Attempt`。如果请求已经被取消，延迟返回的实例必须由原请求清理，绝不能挪用正式队伍来凑临时队。
4. **接入进度、战绩与榜单**：接入 `DailySession`、`DailyMatchProgress`、菜单、PAPI 和 [日常战绩](08-data-and-delivery.md#日常战绩)。新增排行榜指标时，同步检查数据库迁移、地图重命名合并规则、网页快照上报和失败重试。
