# 游戏接入、机制组合与地图开发

本页是维护现有游戏和开发新游戏的核心索引：包含全部 23 项游戏的注册总表、场地与会话架构矩阵、新游戏接入骨架、动态分区算法以及规则介绍和 DAILY 接入规范。运营开局命令见 [比赛启动指南](../02-games/02-game-start.md)，生命周期与并发准则见 [比赛生命周期](07-match-lifecycle.md)。

## 游戏接入表

23 项游戏在 `config/games.yml` v2 和 `config/rules.yml` v2 的 `games` 下统一使用 `GameTypeEnum.configurationName()` 的 PascalCase 名称，命令使用 `commandName()`，模板目录由 `MapTemplateId.gameDirectory` 决定，中文显示名见 [游戏指南](../02-games/01-games.md)。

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

正式轮次说明：按序为每图一轮；首图三轮连打首图三轮；循环三轮按池顺序取满三轮；配对按偶数队 `min(9, 队数 - 1)`、奇数队 `min(9, 队数)`（每轮一队轮空）排赛；决赛由 `FinaleStart` 单独启动。表内“有”仅表示已实现 DAILY 适配器，是否向玩家开放还取决于 `enabled` 和 `daily.enabled`。该七列表由 `FormalEventMapResolverTest` 和 `check-docs.py` 自动核验。

## 二十三项游戏场地与会话架构矩阵

| 游戏枚举 | Manager 与 Slot | VenueLayout 与 SubArenaPolicy | BoutFlow | Session 与 Events | Sidebar 与展示 |
| --- | --- | --- | --- | --- | --- |
| `Bingo` | `BingoManager`、`BingoSlot`（远端 `RemoteWorldManager`、`RemoteBingoSlot`） | `BingoVenue` 或 `RemoteClusterVenue` / `NONE` | `SingleBoutFlow`（本地） | `BingoSession`、`BingoEvents`（远端 `WorkerMatchSession`、`WorkerListener`） | `BingoSidebar`（远端 `WorkerSidebar`） |
| `ParkourTag` | `ParkourTagManager`、`ArenaSlot` | `DualTrackPairedVenue` / `NONE` | `PairedDuelBoutFlow` | `ParkourTagSession`、`ParkourTagEvents` | `ParkourTagSidebar` |
| `BattleBox` | `BattleBoxManager`、`ArenaSlot` | `PairedCopyVenue` / `NONE` | `PairedDuelBoutFlow` | `BattleBoxSession`、`BattleBoxEvents` | `BattleBoxSidebar` |
| `TNTRun` | `TNTRunManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `TNTRunSession`、`TNTRunEvents` | `TNTRunSidebar` |
| `LaserShowdown` | `LaserShowdownManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `LaserShowdownSession`、`LaserShowdownEvents` | `LaserShowdownSidebar` |
| `SkyWars` | `SkyIslandManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `SkyIslandSession`、`SkyIslandEvents` | `SkyIslandSidebar` |
| `SkyBlockle` | `SkyIslandManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `SkyIslandSession`、`SkyIslandEvents` | `SkyIslandSidebar` |
| `TGTTOS` | `TGTTOSManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `TGTTOSSession`、`TGTTOSEvents` | `TGTTOSSidebar` |
| `DragonEggCarnival` | `DragonEggCarnivalManager`、`DragonEggCarnivalSlot` | `SingleArenaVenue` / `NONE` | `PairedDuelBoutFlow` | `DragonEggCarnivalSession`、`DragonEggCarnivalEvents` | `DragonEggCarnivalSidebar` |
| `ParkourWarrior` | `ParkourWarriorManager`、`ArenaSlot` | `MultiplexedTrackVenue` / `NONE` | `SingleBoutFlow` | `ParkourWarriorSession`、`ParkourWarriorEvents` | `ParkourWarriorSidebar` |
| `HotyCodyDusky` | `HotyCodyDuskyManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `HotyCodyDuskySession`、`HotyCodyDuskyEvents` | `HotyCodyDuskySidebar` |
| `BuildMart` | `BuildMartManager`、`ArenaSlot` | `HubAndTeamPlotsVenue` / `NONE` | `SingleBoutFlow` | `BuildMartSession`、`BuildMartEvents` | `BuildMartSidebar` |
| `Dodgebolt` | `DodgeboltManager`、`DodgeboltSlot` | `SingleArenaVenue` / `NONE` | `MultiBoutMatchFlow` | `DodgeboltSession`、`DodgeboltEvents` | `DodgeboltSidebar` |
| `AceRace` | `AceRaceManager`、`ArenaSlot` | `MultiplexedTrackVenue` / `NONE` | `SingleBoutFlow` | `AceRaceSession`、`AceRaceEvents` | `AceRaceSidebar` |
| `RiptideRush` | `RiptideRushManager`、`RiptideRushSlot` | `ProceduralCourseVenue` / `NONE` | `MultiBoutMatchFlow` | `RiptideRushSession`、`RiptideRushEvents`、`RiptideIntroductionSession` | `RiptideRushSidebar` |
| `FrostbiteShowdown` | `FrostbiteManager`、`ArenaSlot` | `PartitionedGridVenue` / `PARTITIONED_GRID` | `SingleBoutFlow` | `FrostbiteSession`、`FrostbiteEvents` | `FrostbiteSidebar` |
| `FrostbiteConquest` | `ConquestManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `ConquestSession`、`ConquestEvents` | `ConquestSidebar` |
| `FrostHunter` | `FrostHunterManager`、`ArenaSlot` | `SingleArenaVenue` / `NONE` | `SingleBoutFlow` | `FrostHunterSession`、`FrostHunterEvents` | `FrostHunterSidebar` |
| `LaserBox` | `LaserBoxManager`、`ArenaSlot` | `PairedCopyVenue` / `NONE` | `PairedDuelBoutFlow` | `LaserBoxSession`、`LaserBoxEvents`、`LaserBoxIntroductionSession` | `LaserBoxSidebar` |
| `SulfurSoccer` | `SulfurSoccerManager`、`SulfurSoccerSlot` | `SingleArenaVenue` / `NONE` | `MultiBoutMatchFlow` | `SulfurSoccerSession`、`SulfurSoccerEvents` | `SulfurSoccerSidebar` |
| `CraftingFeast` | `CraftingFeastManager`、`ArenaSlot` | `TeamLaneVenue` / `TEAM_LANE` | `SingleBoutFlow` | `CraftingFeastSession`、`CraftingFeastEvents`、`FeastLesson` | `CraftingFeastSidebar` |
| `IAmNotARobot` | `RobotManager`、`ArenaSlot` | `TeamLaneVenue` / `TEAM_LANE` | `SingleBoutFlow` | `RobotSession`、`RobotEvents` | `RobotSidebar` |
| `MineHunt` | `MineHuntManager`、`MineHuntSlot`（远端 `RemoteMineHuntSlot`） | `SingleArenaVenue` / `NONE` | 单局正计时 | `MineHuntSession`、`MineHuntMatch`（远端 `MineHuntWorkerRuntime`） | 存活人数、猎人等待与计时 |

补充说明：速通猎人由 `DailyStarts` 与 `MineHuntFactionPlanner` 分队后冻结清单，结算经 `MineHuntResult`、`MineHuntReplayEngine` 和 `DailyMatchProgress` 写入日常战绩；远程 Bingo 使用 `MatchDriver.Remote` 和 Worker 侧的 `BingoWorkerRuntime`、`WorkerEvents`；两种空岛共用 `SkyIslandManager` / `SkyIslandSession`，按枚举各自实例化。

## 新增游戏的完整步骤

1. **定义枚举与模块**：在 `GameTypeEnum` 注册新项（确定命令名、配置名和拓扑类型），在 `GameModule` 添加类型化构造项；如果是决赛接入 `FinaleGameRegistry`，双队并发接入 `GameStartRules` 的 `PAIRED_COPIES`。
2. **创建地图定义与包结构**：在 `core/core-games/src/main/resources/` 添加 `<game_slug>/map.yml` v2，按 `games/<game>/` 根 Manager + `config/`、`runtime/`、`mechanics/`、`geometry/`、`model/`、`presentation/` 拆包，接入 `PrepareFlowDefinition` 与 Map Studio 四页检查器。
3. **接入开局、生命周期与能力接口**：复用 `GameStartArguments`、`GameStartRules`、`GameAdmission`；按需实现 `spi/game/` 下的 `MatchDriver`、`SubArenaCapable`、`CustomAdmissionRules`、`FinaleGameAdapter`、`SidebarContributor`、`SpectateMenuDescriptor`、`LocatorBarProvider`、`InteractiveArenaListener`。
4. **完善配置、展示、文档与测试**：补齐 `games.yml`、`rules.yml`、`scoreboards.yml`、`message.yml`（含 `catalog.games.<PascalCase>`）和 `gui.yml`；更新 [游戏指南](../02-games/01-games.md)、本页两张表、[逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) 以及 [无人测试能力边界](../06-unattended-testing/03-game-test-progress.md)，最后跑通 [开发检查](../../scripts/README.md#开发检查) 和启动验证。

### 新游戏的配置与展示验收

- 所有新增或修改的受管 YAML 均以 `dont-edit-this.version: 2` 开头，游戏键严格匹配 `GameTypeEnum.configurationName()`。
- `message.yml` 补全 `catalog.games.<PascalCase>` 六项资料、局内/编辑/日志文案（全部语义键、无数字尾缀、无传统颜色码、`%...%` 单次替换）。
- `gui.yml` 通过 `use:` 复用 `buttons.*`，槽位写紧凑数组 `[0, 1, 2]`。
- 模板坐标均为局部有序映射，位置 4 位小数、角度 2 位；验证满编容量（`FormalCapacityCheck`）、安全几何和管理员点名例外反例。

## 核心组合模型与新游戏接入骨架

一场本地比赛由四个维度组合而成：`ArenaSlotManager<C, S>` 管常驻副本 `ArenaSlot<C>`，`MatchSession<C>`（`MultiTeamMatchSession<C>` 或 `PairedMatchSession<C>`）管单局状态，`VenueLayout` 与 `SubArenaScalingPolicy` 管空间与选区，`BoutFlow`（`SingleBoutFlow`、`PairedDuelBoutFlow`、`MultiBoutMatchFlow`）管局内分局推进。

局内阶段与事件由 `PhaseGraph` 和 `EventScope` 管理：`session.attach()` 自动挂上 `MatchProtectionTrait`，`onOpen()` 用 `events.on` / `events.listen` / `events.onMove` 绑定玩法回调，`phaseEvents(stage)` 创建随阶段退出自动注销的子作用域，延迟和周期任务交给 `eachGameTick`、`laterInGame` 或 `RoundTasks`（禁止在会话里直接调 Bukkit `runTask*`）。

### 新游戏接入骨架

下面演示一个最小单副本多队游戏的标准结构（省略包名与导入）：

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
    @Override protected void onWorldsReady() { /* 读取已挂载世界 */ }
    @Override public void prepareArena() { /* 规则介绍前的场地准备 */ }
    @Override public void prepareBout(int index) { countdownToBout(index, 5); }

    @Override
    protected void onProgress(int index) {
        laterInGame(1200L, this::finishBout);
    }

    @Override protected void beforeSettlement() { /* 结清待结算分数 */ }
    @Override public void onSettlementStarted() { /* 恢复选手状态 */ }
    @Override protected void onClose() { /* 清理会话资源 */ }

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
        // 核对目标归属本局后再推进玩法
    }
}

public final class ExampleSidebar {
    public static void contribute(ExampleSession session, SidebarContribution sidebar) {
        sidebar.put("example.players", Integer.toString(session.participants().size()));
    }
}
```

### 物理位移与反作弊豁免

玩法施加的速度、弹射、击退和激流位移统一经平台层 `MovementAuthority` 执行（`setVelocity`、`launch`、`knockback`），按动作授予有限 tick 豁免，`VulcanExemptionBridge` 在软依赖 Vulcan 存在时自动衔接。正式 Bot 豁免通过 `VulcanBotExemptionBridge` 核验服务端权威身份，不靠用户名或队标放行。

## 地图、副本与动态分区缩放

`RoundMap.copies` 确定独立运行副本，`RoundMap.arenas` 保存原始分区请求，每轮准入经 `SubArenaSupport.resolve` 调用 `SubArenaScalingPolicy` 并写入 `SessionContext.activeSubArenas()`：

| `ArenaSelection.Mode` | 输入 | 解析逻辑 |
| --- | --- | --- |
| `AUTO` | 省略或 `--arena auto` | 网格取前 `K = clamp(ceilDiv(teams * playable, 16), 1, playable)` 个可用区；`TEAM_LANE` 按队序一队一道 |
| `ALL` | `--arena all` | 选中并校验全部物理区，任何空区即拒绝 |
| `EXPLICIT` | `--arena 2,4` | 1 起转为 0 起索引（1、3），保留输入顺序，拒绝空项、重复、越界与不可用区；`capacityOverride` 仅由管理员点名地图传入 |

四款网格游戏的具体分席算法：

- **LaserShowdown（`LaserArenaAssignments`）**：每队分配前打乱池序再按已用席位升序稳定排序，尽量把同队拆到不同区且各区人数差 ≤ 1；日常局随机挑一可用区。
- **FrostbiteShowdown（`FrostbiteRound`）**：按队伍 ID 排序，未满员队伍跨队循环保每区至少两队；满员 4 人队按 GF(4) 乘法与异或 `(member ^ multiply(team % 4, round)) % K`（K=3 时再 `+ team`）在三轮中正交交叉分席。
- **HotyCodyDusky（`CodyWave.allocate` + `StartAllocation.spread`）**：按 `(team + member) % K` 分盆，且限制盆数不超过总人数一半，避免出现不足 2 人的空追逐盆。
- **TNTRun（`assignSpawns()`）**：沿启用塔楼轮流分配并每轮洗牌队内顺序，避免同批对手整场同塔。

运行期所有落点预热（`preloadLocations()`）、边界检测、道具刷新、地板/TNT 雨/流沙机制和 `SpectateMenu` 目的地均严格限定在 `activeSubArenas` 内。副本的注册、调整（`resizeMapInstances`）和释放统一由 `ArenaSlotManager` 管理，编辑通过 `MapSetupTarget`、`StudioTarget`、`StudioGeometry`、`StudioReplication`、`MapSettingsTab` 和 `PrepareWrites` 接入。

## 交互教学的并发准入

`GamePreparation.startIntroduction()` 和重连路径始终先将玩家传送进教学世界，再应用模式和装备（防止大厅 WorldGuard 区域覆盖模式）。`FeastLesson` 用本队餐厅，`RiptideIntroductionRun` 用教学模板，`LaserBoxIntroductionRun` 经 `LaserBoxIntroductionSession` 允许最多八对并发共用四道（出生占位跨会话统计，事件、冷却与弹药严格按本对 `participants()` 隔离）。

## 游戏介绍的统一格式

`config/rules.yml` v2 由 `titles`（每标题 1–10 码点）、`schedule`（含 `border` 与 `next-round-soon`）和 `games.<PascalCase>` 组成。每个游戏写 `goal`、`play`、`score`、`tips`（每节 1–4 行纯文本，单行 1–30 码点，不写颜色码或装饰线），加上各含至少一个 `<accent>` 的 `announcement.introduction` 和 `announcement.points`：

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

`ConfigurationManager` 在主题加载后用 `GameIntroductions` 整份校验（单测见 `GameIntroductionsTest`），缺项、多节、空行或超宽均拒绝发布。

## 常见玩法的专项实现参考

### 空岛、采集、制作与教学

- **空岛共用与边界**：`GameModule.SKY_WARS` 与 `GameModule.SKY_BLOCKLE` 共用 `SkyIslandSession`、`SkyIslandRules`、`SkyIslandBoundaryRules`（同剩余秒数统一算上下界与半径）和 `SkyIslandBorder`，按枚举独立选地图池与计分；乐魂坐骑归 `SkyBlockleMounts`。
- **合成盛宴与匹配赛建**：`FeastVanillaRecipes.validate` / `validateMounted` 结合 Paper 内置方块掉落表校验可达原版配方；`BuildMartResources` 管材料区 400 tick 空闲补货和跳板；`RiptideNotices` 在侧墙前统一收起选手与观众题目预览。

### 竞速、跑酷与跨轮记录

- **竞速与跑酷**：`AceRacePresentation` 配合 `RacerProximity` 做 8 格近距显隐与激流视角隔离；`AceRaceCourseLoader` / `AceRaceCourse` / `ParkourCourseLoader` 统一编辑和运行路线解析，`RaceCompletion` 判完赛，`ParkourTally` 计星级，`AceRaceLaunchPads` 管跳板与飞行预算，`AceRaceEditorPreview` 绑定编辑会话实体防旧回调污染。
- **跨轮记录**：`LaserRoundPlayer` / `LaserShowdownScores` 管回合与榜单；激光选枪偏好和 `ParkourTagRotation` 追击额度归正式赛登记持有，手动/测试/日常互不干扰。

## 接入 DAILY

`DailyTeamAllocator` 负责带同行小队约束的均衡分队，`DailyStarts`、`DailyTeams` 和 `DailyLobbyDisplay` 管理开局和大厅快照：

1. 在 `DailyGameRegistry` 注册适配器工厂和最低排队组数，并在 `config/games.yml` 配 `games.<PascalCase>.daily`（`DailyGameSettings` 读取）。
2. 用 `DailyRules` 声明人数、队容、队数和倒计时（王牌竞速和跑路战士支持单人，激光乱斗允许 1 组但需 ≥ 2 人，其余至少 2 组）。
3. `DailyGameAdapter.availableSlots` 和 `start` 共用 `GameAdmission.isDailyCandidate` 校验，异步启动前后核对 `DailyGameAdapter.Attempt`，绝不挪用正式队伍。
4. 接入 `DailySession`、`DailyMatchProgress`、菜单、PAPI 和 [日常战绩](08-data-and-delivery.md#日常战绩)（如需新指标同步检查地图改名和数据库迁移）。
