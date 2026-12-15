# 游戏接入、机制组合与地图开发

给现有游戏加机制时，先在下表找到对应入口，再沿着地图、开局、运行和结算检查受影响的调用方。新增游戏还要补注册、资源、文档与测试。运营指令见[比赛启动](../02-games/02-game-start.md)，运行约束见[比赛生命周期](07-match-lifecycle.md)。

## 游戏接入表

21 项游戏在 `config.yml` 统一使用 `GameTypeEnum.configurationName()` 返回的 PascalCase 枚举名，包括 `FrostbiteConquest` 和 `FrostbiteFrenzy`。命令、补全及 `config/rules.yml` 使用 `commandName()`，这两项分别为 `frostbite-conquest`、`frostbite-showdown`。`CCConfig` 读取 `formal-events.<游戏>.maps` 时优先取枚举键，仅缺失时回退到命令键。模板目录由 `MapTemplateId.gameDirectory` 决定。显示名称见[游戏指南](../02-games/01-games.md)。

| 枚举 | 命令 | 启动类型 | 内部分区 | 正式轮次 | DAILY 适配器 | 主要入口与注意事项 |
| --- | --- | --- | --- | --- | --- | --- |
| `Bingo` | `bingo` | 多队 | 否 | 按序 | 有 | `BingoManager` 经执行路由启动，`RemoteBingoSlots` 管理一次性场地，轮间交接与世界释放按[Bingo 准则](10-bingo-development.md#远端提交与资源交还)执行 |
| `ParkourTag` | `parkourtag` | 双队副本 | 否 | 配对 | 无 | `ParkourTagManager`，按参赛名册校验整场追击次数 |
| `BattleBox` | `battlebox` | 双队副本 | 否 | 配对 | 无 | `BattleBoxManager`，每对队伍独占副本，整批预热 |
| `TNTRun` | `tntrun` | 多队 | 是 | 首图三轮 | 无 | `TNTRunManager`，消失方块及边界只影响所选区 |
| `LaserShowdown` | `lasershowdown` | 多队 | 是 | 首图三轮 | 有 | `LaserShowdownManager`，按编号分配席位，自动选择跳过空区 |
| `SkyWars` | `skywars` | 多队 | 否 | 按序 | 无 | `SkyIslandManager`，独立注册乱斗规则与地图 |
| `SkyBlockle` | `skyblockle` | 多队 | 否 | 按序 | 无 | `SkyIslandManager`，独立注册生存战规则与地图 |
| `TGTTOS` | `tgttos` | 多队 | 否 | 按序 | 无 | `TGTTOSManager`，方块动画绑定本次地形快照 |
| `DragonEggCarnival` | `dragoneggcarnival` | 决赛 | 否 | 决赛 | 有 | `DragonEggCarnivalManager`，DAILY 由两支临时队伍进入 |
| `ParkourWarrior` | `parkourwarrior` | 多队 | 否 | 按序 | 有 | `ParkourWarriorManager`，同图可开多个独立副本，日常可单人 |
| `HotyCodyDusky` | `hotycodydusky` | 多队 | 是 | 循环三轮 | 无 | `HotyCodyDuskyManager`，正式赛仅选配置池内的地图，各区独立传鱼 |
| `BuildMart` | `buildmart` | 多队 | 否 | 按序 | 无 | `BuildMartManager`，区分地图材料资产与全局蓝图 |
| `Dodgebolt` | `dodgebolt` | 决赛 | 否 | 决赛 | 无 | `DodgeboltManager`，强制到场例外限专用决赛入口 |
| `AceRace` | `acerace` | 多队 | 否 | 按序 | 有 | `AceRaceManager`，同图各副本有独立进度、跳板及显隐，日常可单人 |
| `RiptideRush` | `riptide` | 多队 | 否 | 循环三轮 | 无 | `RiptideRushManager`，预建的赛道仅由对应赛程和轮次接管 |
| `FrostbiteFrenzy` | `frostbite-showdown` | 多队 | 是 | 循环三轮 | 无 | `FrostbiteManager`，四个物理区共用比赛结果 |
| `FrostbiteConquest` | `frostbite-conquest` | 多队 | 否 | 循环三轮 | 无 | `ConquestManager`，每队最多四个登记席位 |
| `LaserBox` | `laserbox` | 双队副本 | 否 | 配对 | 无 | `LaserBoxManager`，按赛程保留选择，换副本仍可读取 |
| `SulfurSoccer` | `sulfursoccer` | 决赛 | 否 | 决赛 | 无 | `SulfurSoccerManager`，每队一至四人 |
| `CraftingFeast` | `craftingfeast` | 多队 | 是 | 按序 | 有 | `CraftingFeastManager`，每队一间餐厅，首轮可有教学 |
| `IAmNotARobot` | `iamnotarobot` | 多队 | 是 | 按序 | 无 | `RobotManager`，每队四席，每队一条赛道 |

“按序”使用本次选中的完整地图序列，每张图开一轮。“首图三轮”只用第一张。“循环三轮”按顺序重复至三轮，超出的地图不参与本次赛程。指定单图会相应地重复该图。配对使用首图，轮数为 `min(9, 队数 - 1)`，前半段向上取整用预排轮转，随后按成绩与交手记录排对阵。决赛由 `FinaleStart` 单独启动，局内分局按对应玩法处理。

表内的 DAILY 表示已有程序入口。实际开放还要满足游戏开关、`daily.enabled-games`、模式、排队条件和可用场地，见[自由游玩](../02-games/04-daily-mode.md)。`FormalEventMapResolverTest` 对照枚举、命令、启动类型、分区、两图轮换和日常适配器检查此表。

## 从注册到首局

1. **先定义游戏身份。** 能独立进入命令、投票、地图池、计分和展示的玩法分开注册。检查 `GameTypeEnum` 的名称、解析、补全与展示映射，补齐 `GameModule` 的类型化构造项。新增静态字段后检查定义表确实能反查这个枚举。已知类型使用 `manager(GameModule.ACE_RACE)`，运行时选择使用 `getAreaManager(game)`。
2. **选对承载方式。** 常驻场地用 `ArenaSlot<C>`，按局构造 `MultiTeamMatchSession<C>` 或 `PairedMatchSession<C>`。新增决赛先接入 `FinaleGameRegistry`，普通赛程由 `FormalScheduleRegistry` 从全部枚举扣除决赛后构造。双队批量开局接入 `GameStartRules` 的 `PAIRED_COPIES` 分支。玩法只需要特殊轮间准备时，参考 `RiptideRushScheduleManager` 覆写对应钩子。
3. **建立地图定义。** 根包的 Manager 处理扫描、注册和编辑入口。`config/` 读取持久参数，`runtime/` 管理实际场地和事件，`mechanics/` 与 `geometry/` 负责可独立测试的规则和几何，`model/` 存放领域模型。仅在有职责时建包。编辑器使用 `PrepareSessionManager`、`PrepareFlowDefinition` 与现有步骤，复用坐标转换。检查创建、载入、草稿保存、发布、改名重建和删除。
4. **接入所有启动方式。** 通过 `GameStartArguments` 解析选择，在 `GameStartRules` 和 `GameAdmission` 写入共享约束。手动局与正式赛都要支持注册地图和明确队伍。测试入口从 `TestSessionManager` 带入测试名册，DAILY 只为实际支持的游戏接入。避免在命令、菜单和监听器中复制人数条件或创建第二份场地列表。
5. **建立局内行为。** 把出生点、可见策略、装备、事件、计时、得分和清理挂进[场地生命周期](07-match-lifecycle.md#场地阶段)。把同一玩家的关联状态放在同一个对象。退出、换局和重连分别验证。所有直接调用、定时扫描、交互和延迟动作都重新验证游戏资格。
6. **补全公开入口。** 核对默认游戏开关、`formal-events`、投票、命令补全与权限、规则介绍、语言、GUI、侧栏、PAPI、正式排名和统计。游戏名称、队名、分数和角色显示按[旁观契约](03-spectator-visibility-contract.md)逐端核对。更新[游戏指南](../02-games/01-games.md)、本表及[无人测试支持范围](../06-unattended-testing/03-game-test-progress.md)。测试覆盖范围写实际能力。
7. **建立可失败的验证。** 先验证纯规则、坏配置和容量拒绝，再检查所有启动模式、延迟完成、中止与复用。执行[比赛启动检查](../05-validation/01-game-start-validation.md)及[隔离服回归](../05-validation/06-lifecycle-regression.md)。包移动后用干净构建排除残留类。

## 玩法能力接口

公共入口通过 `spi/game/` 调用玩法能力。`scripts/check-source-layout.py` 检查公共代码对具体运行类的引用。新增玩法时按职责接入以下接口。

- `MatchDriver` 提供执行方式和远端停止、释放等操作。远程 Bingo 使用无本地监听器的构造入口，Core 只保留本次名册、执行上下文和结算。区块预热、地图还原和倒计时方块由实际运行世界的一端管理。
- `GameTypeEnum` 记录副本与内部分区类型。`SubArenaCapable` 提供分区数量和校验，`CustomAdmissionRules` 补充开局检查和日常容量判断。决赛仍由 `FinaleGameRegistry` 认定，`FinaleGameAdapter` 处理公告、首轮种子、开局与管理操作。
- `SidebarContributor` 为当前查看者填写模板值和多行内容。只使用通用字段的游戏沿用默认实现。游戏专用 PAPI 实现在各自的 `presentation/` 包中，原扩展类和标识保留。
- `SpectateMenuDescriptor` 提供场地显示名和目的地，`LocatorBarProvider` 提供定位栏范围，`InteractiveArenaListener` 声明玩法是否接管配方书。编辑器的操作拦截、退出和卸载由 `PrepareFlowDefinition` 分发。

## 四个组合维度

| 维度 | 接入点 | 生命周期与边界 |
| --- | --- | --- |
| 场地身份 | `ArenaSlotManager<C, S>`、`ArenaSlot<C>` | 管理器注册地图与副本，场地保存配置、物理编号和当前局引用。服务之间传递场地，异步动作另行捕获原局 |
| 本局玩法 | `MatchSession<C>` | `SessionFactory` 为本次准入创建 `<Game>Session`，保存队伍、参赛者、选区与玩法进度，释放后不复用 |
| 空间布局 | `VenueLayout`、`SubArenaScalingPolicy` | 描述边界、落点、预热和可选分区。几何对象不持有计分、计时和旁观身份 |
| 局内赛制 | `BoutFlow` | `SingleBoutFlow` 执行单局，`PairedDuelBoutFlow` 固定对手归属，`MultiBoutMatchFlow` 按胜负条件推进局内分局。正式赛跨轮推进仍归赛程 |

本地布局按用途分为以下七类。专用子类沿用对应布局的契约。

| 布局 | 用途与示例 |
| --- | --- |
| `SingleArenaVenue` | 单一边界和落点。本地 `BingoVenue` 将主世界、下界和末地纳入同一局 |
| `PairedCopyVenue` | 两队独占平移后的副本。跑酷追击用 `DualTrackPairedVenue` 管理两侧边界 |
| `MultiplexedTrackVenue` | 王牌竞速和跑路战士的独立副本共用物理赛道，隔离进度、方块视图及显隐 |
| `PartitionedGridVenue` | TNT 飞跃等玩法在一局中选择多个物理区，空区保留原编号 |
| `TeamLaneVenue` | 合成盛宴与人机验证按队序分配独占位置 |
| `HubAndTeamPlotsVenue` | 建筑玩法共用中心区，按本局名册生成队伍地块 |
| `ProceduralCourseVenue` | 激流勇进在世界就绪后按本局计划生成赛段 |

跨服执行使用 `RemoteClusterVenue`，Core 端没有可供本地预热的区域。事件与展示也按会话组合。用 `EventScope` 挂接玩法事件，用 `MatchProtectionTrait` 处理被动保护。`ArenaSlot.contributeSidebar` 将当前查看者的贡献请求转给活动会话，后者调用 `<Game>Sidebar`，例如 `TNTRunSidebar.contribute(this, sidebar)`。侧栏只读取本局状态，关闭后不保留会话引用。

## 阶段图与机制组合

`PhaseGraph` 在单一所属线程驱动玩法阶段。激活前用 `phase` 声明进入、逐刻和退出动作，按需限制合法转换，用 `attach` 组合 `MechanicTrait`。机制用 `onPhaseEnter`、`onPhaseExit` 管理阶段资源，`onReset` 重置可复用状态，`onDispose` 释放最终资源。迟到回调用 `guard` 核对代次。场地准入、正式轮次与唯一终态仍归 [GameRun](07-match-lifecycle.md#场地阶段)。

`SessionFactory` 收到的 `SessionContext` 保留本轮名册和已解析的物理编号。世界就绪后才读取落点与边界。通过 `VenueLayout` 定义可用区、区块预热及旁观落点。网格使用 `PARTITIONED_GRID`，独占餐厅或赛道使用 `TEAM_LANE`，单区使用 `NONE`。`RoundMap` 只固定运行副本及原选择，各轮由 `GameAdmission` 重新解析 `AUTO`。

在 `onOpen` 通过 `events.on` 或 `events.listen` 订阅整局事件。只在当前阶段生效的订阅用 `phaseEvents(stage)`，阶段退出自动关闭。所有本地场次都挂载 `MatchProtectionTrait`。移动用 `events.onMove` 指定优先级，过滤纯视角变化。调用 `finishBout()` 后由胜负条件决定进入下一次倒计时或结算。结算展示结束或中止后，场地解除对本局的引用。

物理位移统一经平台 `MovementAuthority` 执行。按动作选择 `setVelocity`、`launch`、`knockback` 或激流入口，速度、跳跃、传送及临时飞行按类型授予有限 tick 的豁免。`VulcanExemptionBridge` 只在软依赖 Vulcan 启用时接入事件。豁免只覆盖对应动作，发起动作前仍要核对原连接和游戏资格。

## 地图与副本

`--arena auto|all|1,3` 的动态缩放只影响局内分区。省略时使用 `auto`。网格取前 `ceil(队数 × 可用区数 / 16)` 个可用区，结果限制在 1 到可用区数之间。四区可用时，五队开启前两区。激光乱斗自动跳过缺少出生点的区，`all` 则校验每个物理区，任一区不可用就拒绝。独占赛道按队序每队一条。`1,3` 保留指定顺序并转成索引 0、2，重复、越界或容量不足时拒绝开局。

`ArenaSlotManager` 统一注册、查询、调整与释放副本。子类不得另建副本索引。模板模式、运行坐标、迁移与发布见[地图模板与世界虚拟化](05-world-templates-and-virtualization.md)。

- 在管理器的 `load()` 中调用 `loadTemplateDefinitions` 发现并注册本地模板。只有 Bingo 使用 `loadMapDefinitions` 读取 `games/bingo/areas/` 的 YAML。初始世界恢复由 `GameMapLifecycle` 跟踪，启动流程通过 `GameManager.whenInitialMapsLoaded()` 异步等待。副本使用 `createMapInstances` 创建，已构造完整的一组实例用 `registerMapInstances` 发布。只有整组构造成功才注册。`getArea` 返回代表实例，`getMapInstances` 返回该图的副本，`getRuntimeInstances` 枚举所有常驻实例。
- 调整数量沿用 `resizeMapInstances`。缩减时让活动副本完成自己的释放。删除、改名及卸载沿用基类的注销与 `onAreaDetached`，避免另存副本表、重复注销监听器或只清理代表实例。
- `--arena` 输入从 1 起，`ArenaSelection` 内部从 0 起。`auto` 和 `all` 由启动类型解释。复制场地先按物理编号检查占用，自动分配取足够的空闲副本。内部分区在同一局内分配，各区共享计时、结果、旁观和清理。`SubArenaSupport` 校验实际数量与出生点，`StartAllocation` 提供公共分配算法。
- 使用 `MapSetupTarget` 操作定义。配置对象或注册实例已替换时，旧的保存、编辑预览和重载回调都失效。同名重建也要做对象身份检查。`PrepareWrites` 跟踪未完成写入。比赛准入检查已发布的配置，沙盒中的未发布修改不影响现有发布版。
- 编辑检查玩家归属和地图锁。删除与改名还需检查全部副本、正式赛程已经选中的地图和启动中的任务。改名另外要求该游戏没有正在运行的正式赛，详见[地图改名契约](05-world-templates-and-virtualization.md#地图重命名契约)。加载或保存失败保留诊断和可恢复的数据，不能用默认地图覆盖未知版本。

例子中同一张 `trial` 有两个王牌竞速副本。正式赛指定红队和第二个副本，蓝队手动自动选图可以使用第一个。若把游戏改成激光乱斗，`--arena 2,4` 表示一个运行实例内选两个分区，另一个队伍不能再以 `--arena 1` 抢同一个实例。

```text
/cc event start acerace trial Red --arena 2
/cc game start acerace auto Blue
```

## 游戏介绍的统一格式

`config/rules.yml` 使用 `dont-edit-this.version` 版本 1。除版本节外，顶层为 `titles` 和每个游戏各自的命令名。每项都正好包含 `goal`、`play`、`score`、`tips`。标题是 1 至 10 个 Unicode 码点的纯文本。游戏每节是 1 至 4 行列表，每行 1 至 32 个码点。所有内容不留首尾空白，不写控制符、颜色代码、装饰分隔线。项目符号、颜色、标题及节次由 `GameIntroductions` 统一生成。

下面仅示范单个游戏的结构。编辑时保留同文件中其他游戏及四个公共标题。填入的规则和数值要核对当前玩法与运营配置。

```yaml
acerace:
  goal:
    - 按顺序通过检查点，尽快到达终点。
  play:
    - 跟随赛道标记，利用跳板通过障碍。
  score:
    - 完赛名次影响本局得分。
  tips:
    - 漏过检查点时先回到赛道。
```

`ConfigurationManager` 先校验整份介绍，待相关配置成功后发布新快照。缺少整个文件时会从资源复制。已有文件新增游戏要显式补齐，未知键、漏节、多节、空行和越界都应拒绝。地图 YAML 只保存地图和机制参数，禁止再写按图显示的 `rules` 介绍。远程场次在创建 manifest 时冻结介绍。测试入口为 `GameIntroductionsTest`。

## 现有玩法的扩展示例

### 两个空岛游戏

`GameModule.SKY_WARS` 与 `GameModule.SKY_BLOCKLE` 分别创建 `SkyIslandManager`。共用 `SkyIslandSession`、几何与边界算法，独立选择游戏目录、地图池、计分、介绍和显示名。机制从 `SkyIslandRules` 与地图读取，禁止按 `test_first`、`test_second` 猜玩法。用 `SkyIslandBoundaryRules` 对同一剩余秒数计算上下界和半径。预警、伤害、粒子和侧栏使用同一结果。检查分段首尾、相接区间、出生高度与最终中心高度。`SkyIslandBorder` 绘制粒子，`SkyBlockleMounts` 管理队伍坐骑、速度、淘汰归属和回收。挽具按队色解析，测试小写和带下划线的颜色。

### 采集、制作与教学

`FeastVanillaRecipes.validate` 在世界未挂载时按资源点、补给桶和工作站检查配方可达性。优先从 Paper 26.3 自带的 `data/minecraft/loot_table/blocks/` 读取方块掉落，计算普通工具多次采集可获得的材料。无内置表的环境使用回退规则。`validateMounted` 另查高度、实际资源方块、工作站及补给桶，再执行配方校验。

`BuildMartResources` 按局管理材料区与跳板，采集只更新最后采集刻，空闲 400 tick 后补给一次。`RiptideNotices` 在侧墙到来前同时停止选手和观众的题目预览，清除到期护盾提示。数学进度按人保存，停船关卡按赛道计划驱动。人机验证遵守[地图版本](../02-games/03-map-editing.md#人机验证地图版本)，注册、提交失败或卸载时释放监听器和工作队列。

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

1. 在 `DailyGameRegistry` 登记创建适配器的方法和最低排队组数。构造函数只绑定插件与游戏，实际场地按启动时的注册表查询。`DailyGameSettings` 从同一注册表读取 `daily.games.<枚举名>`。默认提供配置与默认开放是两项决定，`daily.enabled-games` 可以只取子集。
2. 通过 `DailyRules` 定义人数、队伍尺寸、队数与倒计时。排队组数和人数各自校验一次，筛选能放入本局的小队后再复核实际入选集合。王牌竞速和跑路战士支持单人。激光乱斗允许一个排队组，仍须至少两名玩家。其他现有游戏至少两个排队组。
3. `DailyGameAdapter.availableSlots` 和 `start` 使用相同的可用条件。本地候选走 `GameAdmission.isDailyCandidate`，按游戏再检查可用分区或场地要求。异步启动前后都核对 `DailyGameAdapter.Attempt`，取消后返回的实例由原请求清理。不要修改正式队伍来凑临时队伍。
4. 接入 `DailySession`、进度、战绩及菜单。核对地图名、版本、规则版本、指标方向与排序。需要保存新纪录时同时检查数据库迁移、地图改名、PAPI、网页快照和失败重试。详细约束见[数据与交付](08-data-and-delivery.md#日常战绩)。
