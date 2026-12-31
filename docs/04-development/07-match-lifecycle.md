# 比赛生命周期、阶段任务与并发准则

修改开局流程、轮间交接、退场清理或断线恢复前，先搞清楚三件事：每份可变状态由谁持有、什么时候失效、失败后由谁收尾。生命周期里最常见的故障，几乎都是跨 tick 或异步回调在旧局结束后继续修改新局状态。

游戏拓扑与轮次规则见 [游戏接入指南](06-game-integration.md#游戏接入表)，数据库事务与积分预写日志见 [数据一致性与交付](08-data-and-delivery.md)。

开局阶段会按 `config/games.yml` 中的 `games.<PascalCase>.formal-maps` 选图，从对应发布修订的 `map.yml` 绑定运行空间，从 `config/rules.yml` 读取介绍与公告，再由 `config/scoreboards.yml` 结合当前会话渲染侧栏。远程 Bingo 在准备阶段就会冻结展示模板和比赛参数，后续重载配置不会改写已经发往 Worker 的清单。

## 状态所有权与核心对象

| 对象 | 持有范围 | 应从这里获取的事实 |
| --- | --- | --- |
| `GameManager` | 全部游戏管理器与共享游戏服务 | 游戏启用状态、类型化管理器、参赛归属与旁观入口 |
| `ArenaSlotManager<C, S>` | 单个游戏的注册地图与常驻物理副本 | 注册身份、编辑资格、代表实例、全部副本与注销操作 |
| `ScheduleManager` | 正式赛程、决赛请求、计分登记、轮间结算与撤销 | 正在进行的赛事，已被预留的队伍、玩家、地图和副本 |
| `RoundSchedule`、`PairedSchedule` | 普通正式赛程的轮号、倒计时、开局结果与轮间推进 | 普通赛如何切轮，配对赛如何编排并记录交手历史 |
| `EventStartSelection` | 一份正式赛启动计划 | `EventRoster` 保存队伍顺序与成员快照，`RoundMap` 保存每轮地图、具体副本与原始分区选择 |
| `GameAdmission`、`ParticipantRegistry` | 队伍与场次的准入凭据、名册和轮间暂留快照 | 哪一次准入有权释放席位，以及回滚时要恢复哪份暂留归属 |
| `ActorPresenceRegistry` | 每个 UUID 当前唯一的角色与归属 | 排队中的游戏、编辑会话、轮间暂留、参赛场地或观赛场地 |
| `ArenaSlot<C>`、`SlotLifecycle` | 常驻的本地物理副本 | 物理身份、配置投影、世界租约、阶段流转、`activeSession` 与恢复操作 |
| `SessionContext<C>` | 单次准入的不可变输入 | 场地、运行配置、执行上下文、队伍与玩家快照、已解析分区及介绍开关 |
| `MatchSession<C>` | 一局本地玩法的运行实例 | 可缩减的名册、`VenueLayout`、`BoutFlow`、玩法进度、事件与侧栏委托 |
| `ScopedEventRouter`、`EventScope` | 服务级共享订阅与单局事件作用域 | 路由器按场地和世界索引当前局；会话作用域持有玩法与 `MatchProtectionTrait` 订阅，阶段子作用域随阶段退出关闭 |
| `GameRun` | 单次准入的运行身份 | 准备流程、时钟、阶段任务、成绩、`GameSettlement`、唯一终态和独立的恢复信号 |
| `RemoteBingoSlot` | 一次跨服远程执行 | 场次、代次、名册与回执；实际玩法会话与世界状态归 Worker |
| `DailySession`、`TestSessionManager` | 日常自由游玩场次或受管测试会话 | 队列选择、临时队伍、测试租约、失效判定和专属结算 |
| `SpectatorManager`、`PlayerVisibilityManager` | Core 侧的观赛身份与实体显隐 | 参赛资格、受管观众状态、正常玩家可见范围与显隐重算 |

物理副本长期存在，会先后承载多局比赛；同名的地图也可能在删除后重新创建。因此，跨 tick 或异步回调不能只拿地图名找回场地去清理，也不能只拿 UUID 查在线玩家就认定是发起操作时的那条连接。执行前必须核对原始 `GameRun`、请求代次和具体连接对象。

## 玩家角色与运行模式

查询玩家当前全局状态时，统一从 `GameManager.presence().presenceOf(id)` 取一份不可变快照。

| 角色或状态 | 含义 | 断线时的处理边界 |
| --- | --- | --- |
| `LOBBY_IDLE` | 空闲状态 | 无需比赛清理 |
| `DAILY_QUEUED` | 日常排队中 | 按个人或同行小队规则移出队列 |
| `EDITOR` | 正在地图编辑沙盒中 | 立即退出编辑并恢复原先快照 |
| `COMPETITOR_ALIVE` | 局内活跃选手 | 由比赛逻辑决定保留名册还是淘汰，绝不在断线瞬间盲目清空席位 |
| `COMPETITOR_SPECTATING` | 已淘汰或已完赛的局内选手 | 保留原场地与名册归属，并记录 [离场原因](03-spectator-visibility-contract.md#离场原因) |
| `EXTERNAL_SPECTATOR` | 外部观众 | 普通观众直接退场；允许重连、轮间和等待结算的观众保留归属 |
| `HELD_INTERMISSION` | 正式赛轮间停留在原世界的选手 | 由 `SpectatorManager` 维持旁观保护，`activeMatchOf` 返回空 |

尚未真正进入场地的正式赛预留和测试名册由各自会话维护。玩家进入地图编辑器前必须同时核对这些预留，避免编辑期间与已排定的赛程冲突。轮间暂留的接管和回滚严格按准入凭据判定，旧局回调无权释放已经被下一轮接管的席位。

比赛流程与结算去向由 `GameExecutionContext` 明确声明。业务分支只查 `flow()`、`settlement()` 和 `writesSettlement()` 等属性，不要靠有没有队伍、是否开启介绍、当前在哪个世界或大厅模式去反推场次类型。

| `GameRunMode` | 适用入口 | 结算策略与数据隔离 |
| --- | --- | --- |
| `GAME` | 管理员单局（`/cc game start`） | 正常算分并展示，不写入正式总榜 |
| `EVENT` | 正式赛程（`/cc event start`）与决赛 | 普通正式局走计分登记与积分 WAL；决赛走专属裁定，不写普通积分 |
| `DAILY` | 自由游玩（`/cc play`） | 使用临时队伍并写入独立日常战绩，不写入正式总榜 |
| `TEST` | 独立受管测试 | 使用测试结算策略，测试数据与正式榜隔离 |
| `TEST_EVENT` | 模拟正式赛流程的测试 | 归测试会话持有，不占用正式名册、计分登记、跨轮记录或正式预建场地 |

不同业务线各自使用独立的身份标识防止串局：

- 普通正式赛每次启动分配新的 `ownerSessionId`。同一计分项目重开时可以复用 `scoringRunId`，但计分 ID 相同不代表旧赛程的定时任务还有效。
- `ScheduleManager.Registration` 把本次赛程与异步计分登记绑定起来。`formalRound(game)` 只在登记有效且轮号已确定时返回上下文。激光选枪、追击额度等跨轮状态统一通过 `roundHistory` 按当前上下文和类型存取，退赛或开新赛程后旧上下文立刻失效。
- 测试会话带有会话 ID、代次和轮号，即使回调来自同一张图也要逐项核对。远程世界游戏则用比赛 ID、epoch 和连续消息序号隔离，见 [世界服架构](../01-getting-started/02-world-remote-architecture.md)。

## 普通正式赛主流程

下图展示本地普通正式赛的成功路径与局内分局分支。赛程管理器负责推进条件，各个场地只负责报告本局终态与恢复结果。整轮推进必须收齐同赛程、同轮次下全部副本的确认，任意一个副本失败就转入 [停赛与撤销](#停赛与撤销)。

```mermaid
flowchart TD
    A[保留名册与场地] --> B[首轮倒计时与计分登记均完成]
    B --> C[ArenaSlot.tryStartGame]
    C --> D[SubArenaSupport.resolve 与 validateSubArenas]
    D --> E[beginLoading 取得世界租约并投影配置]
    E --> F[SessionContext 创建 MatchSession 并 attach 被动保护]
    F --> G[LOADING → onLoading → open → onOpen]
    G --> H[世界就绪 → prepareMountedRun → createVenue → 预热落点]
    H --> I[PREPARATION → prepareArena → 可选规则介绍]
    I --> J[startFormalPreparation → prepare → flow.prepare → prepareBout 0]
    J --> K[COUNTDOWN → PROGRESS]
    K --> L{finishBout 是否终局}
    L -->|分局重开| M[STOPPING → prepareBout 下一分局]
    M --> K
    L -->|连续赛段| N[维持 PROGRESS 并准备下一赛段]
    N --> L
    L -->|是| O[settle → END → 封存积分并等 WAL 确认]
    O --> P[publishResult → 结束事件 → 收齐本轮终态]
    P --> Q[展示 200 tick 结束 → onPostGameSettlement → 交接名册]
    Q --> R[resetArena → releaseSession → 等待全部原局 restoration 成功]
    R --> S{还有下一轮}
    S -->|是| T[轮间倒计时与轮前准备均完成]
    T --> C
    S -->|否| U[结束赛程并释放轮间暂留]
```

排查“卡在开局前”或“轮间切不过去”时，按卡住的位置查对应信号：首轮倒计时归零后未开局，先查异步计分登记；后续轮倒计时归零后停住，先查玩法自己的轮前准备；赛后展示完排名却不进下一轮，逐个检查原局 `restoration()` 的结果。数据库后台落盘与排行榜刷新是独立时点，不要把界面出分当成数据库已经写完，见 [正式积分与撤销](08-data-and-delivery.md#正式积分与撤销)。

## 从开局请求到批次准入

一次开局从命令解析到场地真正接手，要依次通过八道关口：

1. **解析参数与队伍**：`GameStartArguments` 解析引号参数、`auto`、`all`、显式队名与 `--arena`，`GameStartService` 按队名或 `#ID` 查找队伍。`all` 按队伍 ID 升序排列，显式点名保留输入顺序。重复队伍、成员重叠、空队、忙碌中或正在修改的队伍都会被拒绝。
2. **校验队数与人数**：`GameStartRules` 校验开赛拓扑，普通局始终使用登记名册，不会把离线队员悄悄剔除。具体限制由 `TeamLimits` 统一检查：`FrostHunter`、`FrostbiteConquest` 和 `FrostbiteShowdown` 要求 2 至 16 队且每队最多 4 人，`SulfurSoccer` 和 `IAmNotARobot` 要求每队最多 4 人。决赛要求恰好两队，常规情况下双方全员须在 Core 在线；只有躲避箭专用命令显式带 `--force` 时，才允许双方各至少 1 人在线并按获准子名册登记。`DAILY` 与测试会话还会核对排队与认证就绪状态。
3. **选图与容量过滤**：手动传入 `auto` 时忽略大小写按注册名顺序找可用图。正式赛由 `FormalEventMapResolver` 先过滤容量不足的图，再按赛制展开各轮。未配置正式池且使用自动选图时，双队副本、合成盛宴和人机验证可以按序尝试可用地图，烫手鳕鱼必须显式配进正式池。管理员点名指定地图时只检查这张图。
4. **分配副本号与局内分区**：`StartTargets` 检查副本编号、空闲状态、预留和容量。自动分配跳过不可用副本，显式指定的副本若越界、忙碌或已被预留则直接拒绝。`RoundMap.copies` 保存具体物理副本编号，`RoundMap.arenas` 保存局内分区选择。预检和每轮实际准入都会经 `SubArenaScalingPolicy` 计算分区并写入 `SessionContext`，细则见 [地图、副本与动态分区缩放](06-game-integration.md#地图副本与动态分区缩放)。正式赛计划受理后，即使之前忙碌的较小副本号提前空闲，也不会临时换号。
5. **预留保护**：普通正式赛从计划受理起，就会锁定涉及的队伍、队员 UUID、地图和目标副本，保护期覆盖首轮倒计时和轮间空档。空档期查询具体参赛场地可能返回空，判断玩家是否被比赛占用必须用 `hasParticipantAssignment`。其他队伍仍可使用同图未被预留的空闲副本，但进入地图编辑必须要求整张图所有副本空闲。
6. **决赛锁榜与复核**：`FinaleStart` 依据最新总榜决定对阵。显式点名队伍时立即预留双方，自动选队在确认前两名后预留，再检查可用场地、在线状态和队伍空闲。开赛倒计时结束时重新核对当前决赛请求、原场地和选手状态，防止迟到的异步查询结果接管新的决赛请求。
7. **本地准入与失败回滚**：`GameAdmission.LocalStart` 落地前再次复核注册实例、阶段、预留、准备资格和当前占用，通过后再应用模式、选区和上下文，向 `ParticipantRegistry` 登记实际参赛 UUID，交接轮间暂留并同步刷新旁观、显隐和展示。中途任意一步失败，都要恢复玩家原归属并撤回本次预置状态。
8. **双队多副本整批开局**：`PairedGameStart` 为同一批双队副本设好共同放行条件，并在主线程一起开赛，整批共用一条计分登记。只要任意一个副本失败，或者中途计分登记变化，就必须撤销整批已尝试的副本、预热任务和放行门槛。单个副本清理抛错时，也要继续清理其余副本，并同时记录原始错误与清理错误。每批只接受完整不重复的对阵，奇数队正式赛先排轮空。管理员点名容量不足的图时，手动局由 `GameStartService` 等前一批全部恢复后再开下一批，正式赛则由赛程计划展开批次。

需要多轮复用消耗型地形的正式赛，由 `ScheduleWorlds` 在开局前拼好 [多轮空间网格](05-world-templates-and-virtualization.md#多轮空间网格)，等待挂载并在轮间保留世界租约，同时预热下一轮区块。`StartReadiness` 遇到任意准备失败立即中止等待。迟到的区块预热回调必须核对原租约和代次，避免影响新局。

## 场地阶段

所有阶段切换都必须经过 `transitionTo` 并满足 `GameStageEnum.allows` 的合法边，禁止直接修改阶段字段。状态机允许原地保持同一阶段，是否允许重入由调用方控制。

| 当前阶段 | 允许迁移到的其他阶段 | 阶段职责与维护重点 |
| --- | --- | --- |
| `WAITING` | `LOADING`、`PREPARATION`、`END` | 物理副本空闲；准入前仍须核对发布状态、编辑占用、赛程预留、待准备请求和注册身份 |
| `LOADING` | `PREPARATION`、`END`、`WAITING` | 申请世界租约、打开会话、构建布局并异步预热区块；回调可能跨线程、跨 tick 到达 |
| `PREPARATION` | `COUNTDOWN`、`END` | 布置场地、播放规则介绍、运行交互教学、选角与安置出生点 |
| `COUNTDOWN` | `PROGRESS`、`STOPPING`、`END` | 区分首次开赛倒计时与多分局的局内重开倒计时 |
| `PROGRESS` | `COUNTDOWN`、`STOPPING`、`END` | 正式玩法推进、计时、计分、资格校验与触发下一分局 |
| `STOPPING` | `COUNTDOWN`、`END` | 多分局之间的短暂停顿，准备重开或转入终局结算 |
| `END` | `LOADING`、`WAITING` | 封存积分、展示排名、释放会话并恢复场地 |

### 从准入到开赛

1. **前置校验**：`ArenaSlot.tryStartGame` 检查会话工厂、空闲状态、上下文、队伍与成员唯一性和双队限制，再由 `SubArenaSupport.resolve` 与 `validateSubArenas` 解析并校验分区。这一步失败时还没创建会话，无需复杂清理。
2. **挂载租约与被动保护**：`SlotLifecycle.beginLoading` 申请主世界和辅助世界租约，配置投影就绪后进入构造回调。`newSessionResources()` 准备阶段图等资源，`SessionContext` 复制不可变名册，`SessionFactory.create` 创建 `MatchSession`。再次确认场地、当前 `GameRun`、未关闭状态和双队类型后，设置 `activeSession = session` 并执行 `session.attach()`，此时 `MatchProtectionTrait` 通过 `onAttach` 挂载被动保护。
3. **注册玩法逻辑**：切入 `LOADING` 后，`startGamePreparationAfterPreload()` 依次执行 `onLoading()`、`session.open()` 和 `onOpen()`。注意此时目标世界可能尚未挂载，不要在 `onOpen()` 里读方块或实体。如果回调里同步中止了本局，后续不得继续预热区块。
4. **世界就绪与区块预热**：`GamePreload.begin()` 等待 `worldReadiness()`，就绪后复核请求、原局和阶段，再经 `prepareMountedRun()` 调用 `session.worldsReady()`。会话执行 `onWorldsReady()` 并经 `createVenue()` 固定本局几何。随后 `ArenaChunkPreloader` 按 `session.preloadLocations()` 预热区块，重叠票据按引用计数管理；双队整批开局还会等待共同放行条件。
5. **解除托管旁观与赛前准备**：`prepareAfterPreload()` 解除在线选手的托管旁观并关闭飞行，重置基础状态后，由 `startGamePreparation()` 切入 `PREPARATION` 并调用 `session.prepareArena()`。复核阶段与代次后进入可选规则介绍：`GamePreparation` 控制展示与跳过，开始和停止时分别回调 `onIntroductionStarted()` 与 `onIntroductionStopped()`。交互教学委托给 `LaserBoxIntroductionSession`、`RiptideIntroductionSession` 或 `FeastLesson`，不会另开比赛局。
6. **准备首局与开赛倒计时**：`startFormalPreparation()` 依次调用 `session.prepare()`、`flow.prepare(session)` 和 `prepareBout(0)`。标准玩法调用 `countdownToBout(index, seconds)` 走 `startFinalCountdown`，进入 `COUNTDOWN`，归零转入 `PROGRESS` 后调用 `onProgress(index)`。需要自定义准备流程的玩法可以先完成选人、布场或传送，再传入开赛回调。准备阶段任意一步失败都按无成绩中止。
7. **开赛倒计时节奏**：首次入场且没有经过规则介绍、独立准备时钟或热身时，`GamePreparation` 会把正数开赛倒计时拉齐到至少 `schedule.arena-preparation-seconds + 5` 秒（配置默认 `12 + 5 = 17` 秒）。前段只显示准备计时条，剩余 5 秒撤下计时条、启动 TGTTOS 等起跑格方块消失并逐秒显示倒计时标题。提示音只在最后 3 秒响起，三声音高一致，开赛瞬间响一声高八度。后续分局重开使用玩法自己的时长，其中龙蛋狂欢后续分局等末影龙就绪后再倒计时 15 秒。

### 先传送后设模式

大厅通常带有 WorldGuard 的 `game-mode` 区域规则。如果先在大厅切换玩家的游戏模式再跨世界传送，离开区域的那一刻就会被区域退出规则改回原模式。因此所有入场与恢复路径都必须先传送到目标世界，确认抵达后再设模式、发装备：

- `GamePreparation.startIntroduction()` 先调用 `teleportIntroductionParticipants`，再执行 `introduce()`。`SpectatorManager.protectViewerMode()` 在 `PREPARATION` 阶段保护受管介绍旁观。
- `ParticipantRecovery.beforeStart()` 与 Folia Worker 的 `WorkerPlayerRecovery` 都在抵达目标世界并复核当前连接后，才调用 `applyMode()` 或应用角色。
- 三项交互教学遵守同样顺序，激光方盒的并发教学规则见 [交互教学的并发准入](06-game-integration.md#交互教学的并发准入)。

### 局内分局

一个小回合结束时，玩法调用 `finishBout()` 交由 `BoutFlow` 决定下一步。单局玩法和常规双队玩法会在 `PROGRESS` 直接转入结算。多分局玩法由 `MultiBoutMatchFlow` 校验会话、阶段和防重入标记：满足终局条件时默认调用 `settle()`（躲避箭会先展示胜分）；未到终局则递增分局号，并按配置走两条分支之一：

- **停顿重开（躲避箭、硫方足球）**：调用 `intermission()` 进入 `STOPPING`，确认仍属原局后再调用 `prepareBout(nextIndex)` 安排下一分局倒计时；使用固定间隔构造时则执行重置回调并直接调用 `countdownToBout`。
- **连续赛段（激流勇进）**：停留在 `PROGRESS` 直接调用 `prepareBout(nextIndex)` 进入下一赛段，沿用同一比赛时钟。

两条分支都复用同一个 `MatchSession`，不重走准入，也不会中途触发整局结束事件。`GameRun.hasStarted()` 专门记录本局是否进入过 `PROGRESS`，即使局内重开暂时退回 `COUNTDOWN` 也不会清零。判断中途停赛该无分撤回还是正常结算，必须以 `hasStarted()` 为准。

## 时钟、阶段任务与异步安全

`GameRun` 持有本局的 `RoundClock` 与 `RoundTasks`。每个阶段任务都绑定了局次、代次和允许运行的阶段集合。哪怕后来因为分局重开再次进入同名阶段，已经注销的旧任务也不会复活。一次性任务在执行回调前注销，周期任务抛异常时自动注销。跨阶段存活的复活回调交给 `ParticipantCallbacks`（执行前复核原连接、名册和代次），最终开赛倒计时由 `GamePreparation` 持有。

| 玩法场景 | 清理与防重入边界 |
| --- | --- |
| 准备与开赛倒计时 | 龙蛋狂欢等末影龙生成、激光方盒教学和硫方足球热身归 `PREPARATION`；足球进球展示和重开继续扣常规时间，进入点球阶段会撤销旧开球任务；跑酷追击选人立即显示 20 秒并满时推进 |
| 死亡冷却与补给 | `DragonRespawns` 首死 5 秒，之后每次加 5 秒至 30 秒上限，离线继续计时，重连沿用原截止时间，水晶奖励延迟确认时复核资格；`LaserBoxSupplies` 同步回收掉落物、展示实体、刷新点和补给池 |
| 局内定时与赛后特效 | Bingo 保护期与换题、斗战方框羊毛判定、跑酷追击描边和周期扫描随阶段切换自动撤销；躲避箭固定开场名册，分开回收平台、颜色和胜利特效，重开与冠军展示按各自阶段登记 |
| 离场与豁免回收 | `CountdownBlockDisappearance.releaseViewer` 及时恢复该玩家的方块视图；回大厅和 Worker 释放角色时调用 `MovementAuthority.clear`，退服和卸载时清光剩余豁免 |

编写时钟和异步逻辑时，必须守住以下六条准则：

1. **赛程并行等待**：普通正式赛首轮并行等待 `RoundPresentation` 的 10 秒倒计时与异步计分登记，两项都完成才开局。后续轮并行等待默认 5 秒的轮间倒计时与 `prepareNextRound()`。登记失败、轮前准备失败或赛程被替换时，一律停止推进。
2. **游戏时间与真实时间分开**：`ServerTickClock` 以 20 tick 折算 1 游戏秒，Paper 读主线程 tick，Folia Worker 的跨区域计时共用全局定时任务。圈速、复活冷却、方块消失和药水剩余时间都跟游戏时间走；网络超时、帧预算和世界租约使用系统时钟。
3. **检查时钟启动返回值**：玩法计时调用 `roundClock().start(seconds, display, end)`，只在 `PREPARATION` 或 `PROGRESS` 生效。调用时会立刻执行一次初始展示，之后每 20 tick 减 1。初始展示可能直接触发结束，0 秒会立刻到期，旧时钟也可能被替换。**只有返回 `true` 时，才继续注册依赖该时钟的后续任务。** `getTimer()` 返回剩余秒数，时钟取消后仍保留最后读数供结算使用。
4. **阶段任务托管**：`PROGRESS` 阶段的定时任务用 `eachGameTick` 和 `laterInGame`，其他阶段或自定义周期用 `roundTasks().later`、`roundTasks().repeat` 并声明允许阶段集合，离段即撤销。需要手动提前取消时保存返回的 `Handle`。跨阶段的复活与重连统一交给 `ParticipantRecovery`。
5. **异步回调防串局与防同步重入**：发起异步任务前，先在原线程捕获不可变参数、请求身份和 `currentRunGuard()`。切回目标线程后依次复核插件有效、请求未过期、局次与阶段一致。涉及玩家时再核对原连接对象、场地归属、角色和游戏资格，并且发起传送前就要先检查，不能等到传送回调才查。外部回调也可能同步触发重入（例如介绍停止立刻开启下一段，或初始展示直接结束本局），调用外部方法后再写状态必须重新检查当前状态，且只允许当前请求清理自己的句柄。
6. **平台线程纪律**：Paper 的世界与玩家变更回到主线程；Folia 在目标实体线程采位置，在查看者实体线程处理显隐和发包。调度拒绝、实体退休和关服都要让原请求干净收尾。严禁在 tick 线程或实体线程阻塞等待网络、数据库或未来 tick，也要合并多人刷新，避免单人变动引发全服两两扫描。

## 移动路由与高频任务

`ScopedEventRouter` 在场地激活时绑定当前 `GameRun`，通过 `ActorPresenceRegistry` 的 UUID 索引以 O(1) 定位玩家所属场次。没有玩家参与的世界事件只遍历对应世界的活动绑定。场地进入等待、重置或释放时立刻解绑。

- `GameManagerHandler.onLobbyFall` 在 `LOWEST` 优先级统一处理轮间暂留与大厅防坠。各玩法经 `EventScope.onMove` 按需订阅移动，框架自动跳过无目标或纯视角旋转的移动。`ScopedEventRouter` 对每种事件和优先级只向 Bukkit 注册一次共享监听器再按局分发。处理器执行前复核作用域与当前绑定，主动玩法再查参赛资格；淘汰选手继续保留 `MatchProtectionTrait` 保护。单阶段监听挂在 `phaseEvents(stage)` 下，退出阶段自动注销。
- 高频回调要尽早按本局、世界、阶段和资格返回。只关心方块位置变化的玩法先比较方块坐标；竞速过线等连续判定不能粗略按方块去重。每 tick 任务只遍历相关参与者，避免重复排队同一延迟动作，切局时清去重表。
- 可复用的配方、键和不可变模板按所属配置周期缓存，物品和可变位置按需复制。排行榜定时刷新复用整份积分快照，不要按队或按人循环查库。`AsyncChatEvent`、异步预登录和各级异步回调只读不可变快照或并发安全结构，沿 `thenApply`、`thenCompose`、`whenComplete` 链路要逐段确认执行线程。
- 已有热点按满编负载做了专门拆分：`SkyIslandBorder` 在服务器线程按范围发粒子；`TNTRunFloorTracker` 通过 `TNTRunBlockProbe` 只检查已加载区块，不触发区块加载；`TNTRunRain` 每批只保留一个异步采样任务和一个主线程跟踪任务，采样只读坐标与边界快照，主线程复核场地、代次和批次后再生成实体并在换批时释放旧实体。改动热点逻辑时，必须在 64 人多轮或等价负载下对比每 tick 耗时、任务积压与玩法正确性。

## 登录、断线重连与旁观资格

玩家登录时，`PlayerListener` 先消费与当前连接精确匹配的 `PendingLogins` 一次性记录。正式玩家经 `PlayerManager.acceptIdentity` 接受身份后进入 `GameManager.initializeOnlinePlayer(Player)`；测试 Bot 必须先等 AuthBridge 确认 AuthMe 登录成功，再准备临时身份。预登录缺失、过期、已撤销、被新连接替换或存在缓存冲突时，一律不得恢复比赛。插件启动阶段恢复已在线玩家也走同一个 `Player` 入口。

进入比赛恢复链后遵循以下规则：

1. `GameManagerHandler` 按“轮间保留、外部旁观、参赛归属、大厅”的顺序分发。未被受管系统接管的原版管理员旁观保留自己的返回策略。
2. `ArenaSlot.handlePlayerJoin(Player)` 与 `handleSpectatorJoin(Player)` 只接收已准入的当前连接对象。不要在具体玩法里再写独立的玩家加入监听器去触发恢复或转服，也不要为重连伪造合成事件。延迟配方恢复和状态补发仍须复核所在场地。
3. 玩家退出时，旧连接的清理不能撤销同一 UUID 后来新建的预登录记录。异步回调执行前必须同时检查插件、监听器、当前连接对象和本次比赛归属。受管测试席位的认证与转服见 [受管会话与正式轮次](10-bingo-development.md#受管会话与正式轮次)。

### 死亡与断线同刻处理

| 关键时点 | 必须完成的操作 |
| --- | --- |
| `PlayerDeathEvent` 返回前 | 同步且幂等地记录死亡归因、淘汰结论或复活冷却截止点，不能把首次记账推迟到下一 tick |
| 玩家退出清理 | 保存合法的回场依据，严禁把尸体坐标写进回场点；显隐网关在最后按旧连接对象退休连接 |
| Core 登录或 Worker 到达 | `GameManagerHandler.initializeOnlinePlayer`、`ParticipantRecovery` 和 Worker 到达链先检查 `player.isDead() \|\| player.getHealth() <= 0`，完成原生重生后再复核活体、连接与归属 |
| 所属轮次仍在进行 | 按 [逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) 沿用原冷却截止点与淘汰结论；复活回场依次执行“保持隐藏、清速度、传送、设模式发装备、显身” |
| 所属轮次已经释放 | 先核对是否已归属下一轮或其他场地；确实无归属时清理飞行、隐身、无敌与受管标记并送回干净大厅，保留未受管的管理员手动旁观 |

### 参与者、主动退赛与旁观边界

`ParticipantRecovery` 负责赛前介绍、断线重连、死亡复活、结算等待和退场清理，`GameAudience` 决定消息与音效受众，`GameTimerBar` 按当前连接维护计时条。普通断线会保留玩法允许的名册与回场依据。只有玩家主动永久退出多队实例时，才调用 `removeRuntimePlayers` 并通过 `onRuntimePlayerRemoved` 释放其专属进度与视觉资源，再按剩余名册判断是否完赛，不要把意外掉线当成主动退赛。

比赛旁观者在服务端一律使用真实 `GameMode.SPECTATOR`，在协议层向自己和其他客户端投影为 `ADVENTURE`。参赛者看不到旁观者实体，旁观者能看到隐身选手，其他观众按个人偏好和距离显示。Tab 列表始终保留全部在线玩家和签名头像，只在真实离线时移除。管理员手动 `/gamemode spectator` 不会加入观赛会话。所有玩法入口统一用 `isGameplayParticipant` 检查参赛资格，绝不凭存活、手持物品、客户端模式或队籍去猜。实体显隐由 `PlayerVisibilityManager` 在重连、转旁观、轮间交接、复活和退场时双向重算，完整规则见 [旁观、实体显隐与 Tab 契约](03-spectator-visibility-contract.md)。

## 结算、展示结束与会话释放

`GameRun.result()` 和 `GameRun.restoration()` 是两份不同的完成信号，迟到的订阅者也能读取。前者只说明本局已进入唯一终态，后者才说明名册释放和场地恢复全部完成。**复用场地或推进下一轮时，必须等待原局 `restoration()` 返回 `true`**，不能看到阶段回到 `WAITING` 就开新局。

| `GameRun` 终态 | 普通正式赛的处理方式 |
| --- | --- |
| `FINISHED` | 仅接收仍属当前局的结果，记录完赛副本与配对赛胜负 |
| `WITHDRAWN` | 已准入但在开赛前撤回，跳过计分与平局统计，等待原局恢复，恢复失败按本轮失败处理 |
| `ABORTED` | 停止推进当前轮次，释放本次赛程占用的其余资源 |
| `FAILED` | 拒绝继续推进，保留错误原因并执行清理 |

从触发结算到展示结束依次经过四步：

1. **封存局内分数**：`MatchSession.settle()` 过滤过期、重入和已在结算中的调用，趁会话仍活跃调用 `beforeSettlement()` 完成终局算分，复核后再调用 `slot.settle(this, result(), this::publishResult)`。`GameSettlement.begin` 切入 `END` 并注销参赛回调，场地执行 `onSettlementStarted()` 和 `settleLocalGame`。
2. **写积分 WAL 与发结束事件**：`GameSettlement.submit` 封存 `RunScores`。需要写入正式积分且非决赛时，进入 `JOURNALING` 等待整批积分 WAL 完成 `FileChannel.force(true)` 刷盘；刷盘被拒则标记 `FAILED` 并释放。确认落盘后切回主线程复核原局、代次和阶段（无需写库的局直接进入展示，远程 Bingo 走已持久化结果路径），先执行 `publishResult()`，再派发 `SingleGameEndEvent` 或 `TeamGameEndEvent`，事件通过 `getArenaSlot()` 返回对应场地。只有完整走完这条路径才报告 `FINISHED`，数据库异步落盘另行确认。
3. **收齐整轮确认**：`RoundSchedule` 以 `GameRun` 为键收集本批全部准入副本的结果，空批、重复、迟到或已失效的登记都不能算成功。配对赛胜负由 `PairedSchedule` 汇总。受管测试轮只要任意一个副本失败、中止或撤回，整轮就立即终止。
4. **200 tick 展示与轮间暂留**：`EventRoundSettlement` 持有原局和代次。普通正式赛每轮统一展示 200 tick（激流勇进同样遵守），到期后逐一释放并等待所有副本恢复完成；单个副本同步抛错也不能阻断其余副本清理。展示期间淘汰者保持托管旁观，幸存者以冒险模式飞行。进入轮间后，本地选手转为托管旁观并可在原世界自由移动，同世界且未坠落最低高度时留在原地，跨世界重连或坠入虚空时拉回等待点。轮间禁止卸载仍有选手滞留的世界，霜冻类游戏轮间清理临时实体和运行状态，空岛类恢复地形快照。整场结束或中止时统一释放暂留、路由、时钟、计划和登记。

展示结束后，会话释放与场地恢复按四步收尾：

1. **释放入口**：`GameSettlement.release` 切入 `RELEASING`，关闭展示任务并调用 `onPostGameSettlement(nextEventRound)`，此时名册仍可读。接着 `releaseRun` 释放玩家或把名册交接给轮间暂留，再进入 `resetGame()`。
2. **解绑与地形复位**：`resetGame()` 先解绑事件、让玩家回调失效、恢复默认选区并取消介绍与倒计时。只有已经越过世界就绪阶段的局，才会由 `ArenaSlot.resetArea()` 调用 `session.resetArena()`；仍在等待挂载的局跳过地形清理。无论地形重置是否抛错，`finally` 块都必然清理计时条并调用 `releaseSession()`。
3. **销毁旧会话**：`releaseSession()` 先暂存旧会话引用，再依次执行 `activeSession = null`、`detachGraph()` 和 `previous.close()`。脱离场地后的会话经 `ResourceCleanup` 依次关闭 `events`、`phases`、`clock`、`timerBar` 并回调 `onClose()`，重复关闭幂等无效。如果外部直接对仍挂载的会话调用 `close()`，会自动转成请求中止与重置。释放完成后，菜单、任务和缓存都不能继续持有旧会话引用。
4. **恢复场地与释放租约**：`GameMapLifecycle` 追踪地图恢复流程。`finishRelease` 换入新的空闲 `GameRun`，等恢复真正完成后，只释放仍匹配原租约的世界租约（是否卸载世界还受其他租约和跨轮保留约束）。如果恢复失败需要重试，重试只针对该次释放留下的空闲局，不会误触后来新开的会话。

## 停赛与撤销

精确停止单局使用 `/cc game stop <游戏> <地图> <实例> --confirm`。本地实例填从 1 开始的副本号，远程实例填比赛 UUID 前八位，命令只接受唯一匹配且仍可停止的目标。单局内的子分区没有独立停止入口。

`GameManager.stopGameInstance` 切回服务器线程核对目标与原局：还没进入 `PROGRESS` 的局调用 `withdrawBeforeStart()` 无分撤回；已经进入过 `PROGRESS` 的局调用玩法的 `endGame()`，即使正处于分局重开倒计时也保留正常结算和结束事件；`endGameFinally()` 只做紧急兜底清理。远程实例只停止目标比赛并等待结果。精确停单局不会直接取消整个正式赛程，后续是否推进由赛程管理器按各局终态决定。

| 场景或入口 | 执行动作 | 验收重点 |
| --- | --- | --- |
| 开局前取消或准备失败 | 释放本次占用、区块票据、分区选择和预置模式 | 不产生新成绩，旧准备任务完成后无法把比赛拉起 |
| `/cc event stop <游戏>` | `FormalArenas.stop()` 让已开赛的局正常结算，未开赛的局中止并恢复 | 同图的手动局和日常局继续运行，命令返回后继续跟踪异步恢复 |
| 轮次失败或撤销要求中止 | `FormalArenas.abort()` 阻断后续结算 | 不推进下一轮，已入库的历史分走正式撤销 |
| `/cc event undo --confirm` | `EventUndo` 查最近正式登记，主线程停局并等释放完成后再做数据库撤销 | 游戏、状态行 ID 与 `scoringRunId` 三者同时匹配，事务提交后反馈 |
| 赛程重置或阵容导入 | `ScheduleManager` 互斥排斥冲突中的变更、撤销与开赛 | 严格区分重置登记、同届换人、跨届导入与撤销 |
| 热重载或禁用游戏 | 先让旧代次失效，再结束原请求，等待本地恢复和远端停止完成 | 旧回调不得重新发布对象、重挂监听器或误清已开的新局 |

执行停止前务必先捕获目标局引用，再撤销赛程归属，每一步释放都要重新核对当前局、游戏类型、正式模式和阶段。`EventUndo` 一次性撤销最近一条正式登记下的全部轮次和副本：查询最近登记后先在主线程停局，如果释放失败或授权前插件卸载就立刻终止；接着在数据库事务内锁定并核对游戏、状态行 ID 与 `scoringRunId`，把待写积分事务 ID 登记进失效集合并使对应正式分数失效；最后在数据库提交成功后再清理本地 WAL。即使数据库提交与 WAL 清理之间发生崩溃，重启重放也不会让已撤销的分数重新生效。

## 热重载与卸载

1. **前置门禁与失败回滚**：`/cc admin reload --confirm` 由 `AdminReloadSubCommand` 处理。存在活动地图编辑会话时直接拒绝，存在受管测试会话时先等它清理完毕，同时拒绝重叠的重载请求。重载会停止当前赛程并处理活动场地，应在空闲窗口执行。配置解析失败时会保留原配置快照，但已经停止的比赛不会自动续赛。
2. **增量复用**：`GameManager.hotReload` 对比已加载和新启用的游戏集合生成增量计划，尽可能复用空闲场地、已挂载世界和共享事件路由，但已关闭的会话及其事件绑定绝不复用。`GameHotReload` 按配置对象身份去重，避免对与活动副本共享的配置提前重读，同时保留地图编辑器单独加载的禁用游戏。不要为了改一个配置键就重建所有地图。
3. **等恢复完成再卸载**：活动场地在重载期间统一中止并恢复，不发正式分也不派发完赛事件。必须等待原场地恢复与远程停止结果全部返回后，再卸载停用的游戏，不要提前取消底层恢复。加载失败时先回滚部分注册；如果清理也抛错，保留可追踪的注册关系并同时报告两项错误。命令返回后要核对复用、重置、加载、卸载和失败计数，不能把“配置文件读通”当成全部资源已经切换。
4. **需要重启生效的配置**：数据库连接、Redis 连接、远端执行模式、目标 Worker、代理通道，以及王牌竞速和跑路战士的日常并发副本数改动，都必须重启服务端生效。新增配置项时要写明能否热应用，并补齐差异检查和测试。
5. **卸载与防泄漏**：逐一核对每个监听器、定时任务、菜单窗口、网络连接、Redis 消费者、线程池和缓存的创建、正常结束、退出、重载和卸载路径。注册必须幂等并在替换前先注销旧对象。旧窗口关闭只释放自己的回调，玩家断线、界面关闭和插件停用后绝不能留下对 `Player` 的强引用。连续热重载后，单次事件仍只触发一次，插件卸载后不能再收到残留回调。

## 排查与调试顺序

排查生命周期故障时，按四步收窄范围：

1. **固定现场身份**：从日志确认游戏类型、地图注册名、物理副本号、运行模式、轮号和赛程代次。涉及计分再查计分登记 UUID，涉及重连再核对当次连接对象。诊断输出不要附带密钥或会话令牌。
2. **逐关核对信号**：依次检查赛程计划是否受理、场地是否真正准入、当前 `GameRun` 是否有效、终态是否到达以及 `restoration()` 是否成功，并把“WAL 刷盘确认”“内存缓存发布”和“数据库最终提交”三个时点分开记录。
3. **构造隔离对照**：复现故障时在同服保留一个无关副本或无关队伍，确认故障不横向扩散；再人为制造旧请求晚于新局完成的竞态，确认新局的名册、时钟、世界、显隐和成绩不受污染。
4. **真机复核平台特性**：涉及协议发包、反射或 Folia 区域线程的改动，必须在对应版本的原生服务端上验证，并对照 [比赛生命周期隔离回归](../05-validation/06-lifecycle-regression.md) 和 [旁观验证](../05-validation/02-spectator-visibility-validation.md) 记录验收范围。

## 远程执行的生命周期补充

Bingo 和速通猎人共用 `RemoteWorldManager`，按 Worker 节点和游戏槽独立管理准入、跟踪与恢复。一个槽位正在交还世界时，另一个槽位可以照常开赛。跨服消息格式与运维排障见 [世界服架构](../01-getting-started/02-world-remote-architecture.md)，修改跨服共享行为时务必同步核对 Core、Worker、共享模块和两端默认资源。

### 计分与有序消息

远程 Bingo 在异步写库前先登记唯一运行对象，再把清单和 `PREPARE` 按序发往目标 Worker 命令流。只有确定还没发出 `PREPARE` 的预留可以直接取消；一旦发出，就必须持续追踪直到收到对应的交还事件。Core 按命名空间维护事件订阅，严格核对来源、所有者、场次、代次和连续序号。

Worker 对同一场次和代次的事件先按序写入本地 outbox 再投递。临时写盘失败时保留原事件 ID 和序号最多重试 4 次；持续失败就停止该场并记录失败序号，不影响另一个槽位。所有模式在预留好最后一条释放事件后就停止接收新事件，等待此前事件全部落盘。Core 侧的 `RemoteWorldInbox` 把“已应用的业务动作”和“SQL 确认”分开重试，绝不为了补一次数据库确认而重放玩法逻辑。

本地 `BingoRound`、Worker 和 Core 重放全部复用 `BingoScoringEngine`，日常负编号临时队由 `BingoTeamAdapter` 映射成本局计分 ID。奖励完全由冻结名册、逻辑格位和完成 tick 决定，远端 `SETTLING` 核对结果摘要与最后完成序号，并等待同一批积分 WAL 确认。心跳超时只在倒计时和进行中生效，不会覆盖已封存的结果，详见 [Bingo 计分与战绩](10-bingo-development.md#计分与战绩)。

### 到场、准备与传送

收到 Worker 的 `READY` 后进入 `ROUTING` 并启动必到者等待计时，两端统一用 `MatchManifest.requiresArrival` 判定必到名单（日常局先把移除指令写入有序命令流，再确认剩余席位）。发送转服请求成功不等于玩家已经到达。

Worker 内部按职责拆成清晰的协作链：

- `WorkerManifestValidation` 在准入期校验开局快照，`WorkerWorldController` 管理三维度、边界和各阶段世界规则。
- `WorkerMatchSession` 协调状态与恢复，`WorkerRoster` 保存本次准入的角色快照，`WorkerArrivals` 在放置成功后登记到场，`WorkerPlayerRecovery` 管理离线回场点、原生重生与重连，角色释放时一并清理。
- `WorkerPreparation` 持有规则介绍、准备时钟、散布接续和最终倒计时的当前请求，`WorkerPreparationEffects` 适配平台调度与玩家操作，`WorkerMatchClock` 负责局内计时、PvP 保护、换题和倒计时条。阶段切换、终止或关闭都会让旧的全局与实体回调失效，散布传送在实体线程提交前也要复核原准备请求。
- `WorkerTeamProjection` 在每个查看者的实体线程上通过 PacketEvents 发送本局队色（Folia 26.3 不支持直接写主计分板队伍），重连重发，离场与结束时撤回。队聊发收前核对当前名册，不看客户端显示颜色。
- `WorkerTravel` 和 `WorkerSpectatorTeleports` 按原连接和角色快照管理观众传送。`WorkerBoard.finish` 冻结赛果后，由 `WorkerMatchSession` 经 `WorkerEvents` 分配序号并按序入队，展示期保持旁观保护且不再计分。

### 进度与展示

`WorkerProgress` 在实体线程采集进度，并核对当前连接、角色快照、真实游戏模式和题面。共享事件计数更新与换题共用会话锁，保证完成记录和消息在结算前按序登记。`BingoRound.LayoutProgress` 和 Worker 题面状态随换题重建，但整场累计的事件计数保留不变。两端共用 `BingoBlockActions` 按玩家和世界记录刷子、篝火等短期方块交互，玩家退出时清理。

`WorkerCards` 持有队伍卡、旁观汇总卡和个人差异卡的地图视图与物品绑定，所有视图都创建成功才发布，失败时卸载本次渲染器，重试不跳过缺失视图。`WorkerSidebar` 组合查看者专属的不可变侧栏帧，并沿用平台 `SharedSidebar` 发包。二者只消费冻结清单和比赛结果，不另存计分或旁观资格状态。

### 回服与释放

`WorkerDeparture` 负责状态清理、回程转服和轮间交接。`WorkerRelease` 统一管理所有模式的单次释放、失败重试和固定释放事件身份，必须先清状态并等目标玩家真实离服后再继续推进。Core 登录入口就绪后，由 `RemoteWorldLobby` 持续续期回程心跳，`WorkerReturnRouter` 批量读取就绪信号并在发送前复核当前连接，防止旧请求把新席位误转走。

正式赛相邻两轮由 `WorkerRoundHandoff` 接续，双方任一匹配的中止命令都能打断交接。前任交还凭据会明确记录后继场次和代次，清理失败则退回完整退场，避免无关开局抢占轮间独占。`WorkerMatchJournal` 在修改世界前落盘占用记录，进程重启时先重放待发事件再处理遗留占用。常规换代由同进程确认该槽三个新维度与旧 UUID 集合毫无交集后才发 `RELEASED`。无论正式、测试还是中止，`FINISHED` 和 `ABORTED` 都只代表比赛终态，槽位释放一律以真实 `RELEASED` 为准，详见 [远端提交与资源交还](10-bingo-development.md#远端提交与资源交还) 和 [故障矩阵](../05-validation/07-bingo-regression.md#故障矩阵)。
