# 比赛生命周期、阶段任务与并发准则

修改开局流程、轮间交接、退场清理或断线恢复前，先通过本文理清每份状态由谁持有、何时失效以及失败后由谁收尾。游戏类型、场地模型与轮次规则见 [游戏接入指南](06-game-integration.md#游戏接入表)，数据库持久化与积分预写日志见 [数据一致性与交付](08-data-and-delivery.md)。

开局阶段会按 `config/games.yml` 中的 `games.<PascalCase>.formal-maps` 解析正式赛地图，并从对应发布修订的 `map.yml` 绑定运行空间；赛前介绍与公告来自 `config/rules.yml`，侧栏由 `config/scoreboards.yml` 结合当前会话动态渲染。远程执行的 Bingo 在准备阶段就会冻结展示模板和比赛参数，后续配置重载不会改写已经发往 Worker 的清单。

## 状态所有权与核心对象

| 对象 | 持有范围 | 应从这里获取的事实 |
| --- | --- | --- |
| `GameManager` | 全部游戏管理器与共享游戏服务 | 游戏启用状态、类型化管理器、参赛归属与旁观入口 |
| `ArenaSlotManager<C, S>` | 单个游戏的注册地图及其常驻物理副本 | 注册身份、编辑资格、代表实例、全部副本与注销操作 |
| `ScheduleManager` | 当前正式赛程、决赛请求、计分登记、轮间结算与撤销 | 正在进行的赛事、已被保留的队伍、玩家、地图和副本 |
| `RoundSchedule`、`PairedSchedule` | 一次普通正式赛程的轮号、倒计时、开局结果与轮间推进 | 普通赛如何切轮、配对赛如何编排与记录交手历史 |
| `EventStartSelection` | 一份正式赛启动计划 | `EventRoster` 保存队伍顺序与成员快照，`RoundMap` 保存每轮地图名、具体副本和原始分区选择 |
| `GameAdmission`、`ParticipantRegistry` | 队伍与场次的准入凭据、名册和轮间暂留快照 | 哪一次准入有权释放席位，以及回滚时要恢复哪份暂留归属 |
| `ActorPresenceRegistry` | 每个 UUID 当前唯一的角色与归属 | 排队中的游戏、编辑会话、轮间暂留、参赛场地或观赛场地 |
| `ArenaSlot<C>`、`SlotLifecycle` | 常驻的本地物理副本 | 物理身份、配置投影、世界租约、阶段流转、`activeSession` 与恢复操作 |
| `SessionContext<C>` | 单次准入的不可变输入 | 场地、运行配置、执行上下文、队伍与玩家快照、已解析分区及介绍开关 |
| `MatchSession<C>` | 一局本地玩法的运行实例 | 可缩减的名册、`VenueLayout`、`BoutFlow`、玩法进度、事件与侧栏委托 |
| `ScopedEventRouter`、`EventScope` | 服务级共享订阅与单局事件作用域 | 路由器按场地和世界索引当前局；会话作用域持有玩法与 `MatchProtectionTrait` 订阅，阶段子作用域随阶段退出自动关闭 |
| `GameRun` | 单次准入的运行身份 | 准备流程、时钟、阶段任务、成绩、`GameSettlement`、唯一终态和独立的恢复信号 |
| `RemoteBingoSlot` | 一次跨服远程执行 | 场次、代次、名册与回执；实际玩法会话与世界状态归 Worker |
| `DailySession`、`TestSessionManager` | 日常自由游玩场次或受管测试会话 | 队列选择、临时队伍、测试租约、失效判定和专属结算 |
| `SpectatorManager`、`PlayerVisibilityManager` | Core 侧的观赛身份与玩家间实体显隐 | 比赛资格、受管观众状态、正常玩家可见范围与显隐重算 |

需要特别留意对象复用带来的并发陷阱：同一个常驻物理副本会先后承载多局比赛，同一名称的地图也可能在删除后重新创建。任何跨 tick 或异步执行的任务都必须持有原始 `GameRun` 或请求代次，并在真正执行时再次核对身份。只凭地图名找回场地直接清理，很容易误伤已经开始的新局；只凭 UUID 查到在线玩家，也不能证明他还是发起操作时的那一条连接。

## 玩家角色与运行模式

查询玩家当前所处的全局身份时，统一从 `GameManager.presence().presenceOf(id)` 读取一次不可变快照。空闲玩家处于 `LOBBY_IDLE`，日常排队和地图编辑分别为 `DAILY_QUEUED` 与 `EDITOR`。尚未真正进入场地的正式赛预留和测试名册仍由各自会话维护，玩家进入地图编辑器前也必须同时核对这些预留，避免编辑期间与已排定的赛程撞车。

参赛选手淘汰或完赛后，角色从 `COMPETITOR_ALIVE` 转为 `COMPETITOR_SPECTATING`，此时仍保留原场地与名册归属，并记录具体的 [离场原因](03-spectator-visibility-contract.md#离场原因)。外部观众为 `EXTERNAL_SPECTATOR`，切换场地时同步更新观赛凭据。正式赛轮间停留在原世界的选手处于 `HELD_INTERMISSION`，继续由 `SpectatorManager` 维持旁观保护；暂留期间 `activeMatchOf` 返回空，下一轮接管或异常回滚严格以准入凭据为准，旧局回调无权释放已经被新局接管的席位。

不同角色在断线时的清理策略各有分工：编辑者断线会立即退出编辑并恢复原先快照；日常队列按个人或小队规则移出；普通外部观众直接退场，但允许重连的观众、轮间观众和等待结算的观众会保留归属。参赛席位一律由比赛逻辑决定何时释放，切忌在玩家断线瞬间盲目清空，否则代理切服或跨服转场时会把远程席位提前删掉。

玩法流程与结算去向通过 `GameExecutionContext` 解耦。代码分支只需询问 `flow()`、`settlement()` 和 `writesSettlement()` 等明确事实，绝不能靠“有没有队伍”“是否开启规则介绍”“当前在哪个世界”或服务器大厅模式去反推场次归属。

| `GameRunMode` | 适用入口 | 结算策略与数据隔离 |
| --- | --- | --- |
| `GAME` | 管理员单局（`/cc game start`） | 正常执行局内算分与展示，不写入正式总榜 |
| `EVENT` | 正式赛程（`/cc event start`）与决赛 | 普通正式局走计分登记与积分 WAL；决赛走专属裁定，跳过普通积分提交 |
| `DAILY` | 自由游玩（`/cc play`） | 使用临时队伍并写入独立日常战绩，不写入正式总榜 |
| `TEST` | 独立受管测试 | 使用测试结算策略，测试数据与正式榜严格隔离 |
| `TEST_EVENT` | 模拟正式赛流程的测试 | 仍归测试会话持有，绝不占用正式名册、计分登记、跨轮记录或正式预建场地 |

为了避免异步回调在多轮或重启之间串局，各条线都有独立的身份标识：

- 普通正式赛每次启动都会分配新的 `ownerSessionId`；同一计分项目重开时可以复用 `scoringRunId`，但相同的计分 ID 并不代表旧赛程的定时任务仍然有效。
- `ScheduleManager.Registration` 将当次赛程启动与异步计分登记绑定起来，`formalRound(game)` 只有在登记有效且轮号已确定时才返回上下文。跨轮状态（例如激光武器选择、追击额度）统一通过 `roundHistory` 按当前上下文和类型读取，退赛或开启新赛程后无法通过旧上下文取回。
- 测试会话同时带有会话 ID、代次和轮号，即使异步回调来自同一张地图也必须逐项核对；远程世界游戏则额外通过比赛 ID、epoch 和有序消息序号区分，详见 [worker 跨服架构](../01-getting-started/02-world-remote-architecture.md)。

## 普通正式赛主流程

下图梳理了本地普通正式赛的完整成功路径以及可复用的局内分局分支。赛程管理器负责判断推进条件，各个场地只负责报告本局终态与恢复进度。整轮推进必须收齐同一赛程、同一轮下所有副本的确认；只要任意一个副本失败，就立即转入 [停赛与撤销](#停赛与撤销) 中的失败处理流程。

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

排查“卡在开局前”或“卡在轮间切不过去”的问题时，先定位卡在了哪一项确认：首轮倒计时归零后还没开，优先检查异步计分登记是否完成；后续轮倒计时归零后停住，优先检查玩法自身的轮前准备是否卡住；赛后已经展示完排名却不进下一轮，则需要逐个核对原局的 `restoration()` 返回值。注意数据库后台落盘与排行榜刷新有各自独立的完成时点，不要把界面出分等同于数据库写完，详见 [正式积分与撤销](08-data-and-delivery.md#正式积分与撤销)。

## 从开局请求到批次准入

1. **解析参数与队伍合法性**：`GameStartArguments` 处理带引号参数、`auto`、`all`、显式队名与 `--arena`，`GameStartService` 按名称或 `#ID` 解析队伍。`all` 按队伍 ID 升序排列，显式点名保留输入顺序；重复队伍、成员重叠、空队、忙碌中或正在修改中的队伍都会被直接拒绝。
2. **校验人数与开赛模式**：`GameStartRules` 校验队伍与人数上下限。普通局严格使用登记名册，不会因为个别队员离线就把人剔除出名册。霜冻纷争和霜冻决斗均为 2 至 16 队（霜冻纷争每队最多 4 人），人机验证每队 1 至 4 人。决赛要求恰好两队且常规模式下双方全员在 Core 在线；只有躲避箭专用命令显式传入 `--force` 时才允许双方各至少 1 人在线，并按实际获准的子名册登记。`DAILY` 与测试会话则额外检查排队和席位就绪状态。
3. **选图与容量过滤**：手动传入 `auto` 时忽略大小写按注册名顺序查找可用地图；正式赛由 `FormalEventMapResolver` 先滤除容量不足的地图再按赛制展开各轮。未配置正式地图池且使用自动选图时，双队副本、合成盛宴和人机验证允许按序尝试可用地图，烫手鳕鱼则必须显式配进正式池；管理员显式点名某张图时只检查该指定地图。
4. **分配副本编号与局内分区**：`StartTargets` 检查完整物理副本编号、可用状态、预留占用与容量。自动分配会跳过不可用副本，显式指定的副本若越界、已被预留或忙碌则直接拒绝。`RoundMap.copies` 始终存放解析后的具体物理副本编号，`RoundMap.arenas` 才表示同一局内启用的子分区。局内 `--arena auto` 在预检和每轮真正准入时都会调用 `SubArenaScalingPolicy` 按当前可用区数和队数计算；`all` 和显式列表保留原始物理编号并校验容量，最终结果写入 `SessionContext`（算法细则见 [地图副本与动态分区缩放](06-game-integration.md#地图副本与动态分区缩放)）。即便之前忙碌的较小副本编号在开赛前恢复空闲，正式赛仍严格按已接受的计划开局，不会临时换号。
5. **预留保护范围**：普通正式赛从计划受理那一刻起，就锁定所选队伍、队员 UUID、地图与目标副本，保护期覆盖首轮倒计时与轮间空档。在这段空档里查询具体参赛场地可能返回空，因此判断玩家是否已被比赛占用必须使用 `hasParticipantAssignment`，真正操作场地时再读取当前实例与局次。其他队伍仍可使用同图未被预留的空闲副本，但地图编辑必须要求整张图全部副本都空闲。
6. **决赛锁榜与二次复核**：`FinaleStart` 读取最新总榜来确定对阵；显式指定队伍时立即预留双方，自动选队则在确认前二后预留，随后检查可用场地、在线状态和队伍可用性。开赛倒计时结束时会重新核对当前决赛请求、原场地和选手状态，防止迟到的异步查询结果接管新的决赛请求。
7. **本地准入与失败回滚**：`GameAdmission.LocalStart` 落地前再次核对注册实例、场地阶段、预留、准备资格和现有占用，确认无误后应用运行模式、选择与上下文，再用实际参赛 UUID 向 `ParticipantRegistry` 登记，交接轮间暂留并同步刷新旁观、显隐与展示。若任意一步失败，必须恢复玩家原先的归属并撤销本次预置状态。
8. **双队多副本整批开局**：`PairedGameStart` 为整批双队副本设置共同的开赛门槛，并在主线程一起放行，整批共用同一条计分登记。只要批次中任意一个副本失败，或者中途计分登记发生变化，就必须撤销整批已尝试的副本、预热任务和未放行条件；即使单个副本清理抛错，也要继续清理剩余副本并同时记录原始错误与清理错误。每批只接受完整且不重复的对阵（奇数队正式赛先排轮空）；管理员点名超额地图时，手动局由 `GameStartService` 等待前一批全部正常恢复后再开下一批，正式赛则由赛程计划统一展开批次。

对于需要多轮复用消耗型地形的正式赛，`ScheduleWorlds` 会在开局前固定各轮模板与 [多轮空间网格](05-world-templates-and-virtualization.md#多轮空间网格)，等待挂载并在轮间继续持有世界租约，同时提前预热下一轮区块；`StartReadiness` 遇到任一准备失败就会立刻结束等待。任何迟到的区块预热回调都必须重新核对原租约和代次，避免影响新局。

## 场地阶段

所有阶段切换都必须经过 `transitionTo` 并满足 `GameStageEnum.allows` 的合法边，严禁直接改写阶段字段。虽然状态机允许原地保持同一阶段，但是否允许重入仍需由调用方严格控制。

| 当前阶段 | 允许迁移的其他阶段 | 阶段职责与维护重点 |
| --- | --- | --- |
| `WAITING` | `LOADING`、`PREPARATION`、`END` | 物理副本空闲；准入前仍需同时核对发布状态、编辑占用、赛程预留、待准备请求和注册身份 |
| `LOADING` | `PREPARATION`、`END`、`WAITING` | 申请世界租约、打开会话、构建几何与异步预热区块；回调可能跨线程、跨 tick 到达 |
| `PREPARATION` | `COUNTDOWN`、`END` | 场地布置、赛前规则介绍、交互教学、角色选择与出生安置 |
| `COUNTDOWN` | `PROGRESS`、`STOPPING`、`END` | 区分首次开赛倒计时与多分局的局内重开倒计时 |
| `PROGRESS` | `COUNTDOWN`、`STOPPING`、`END` | 正式玩法推进、计时、计分、资格校验与触发下一分局 |
| `STOPPING` | `COUNTDOWN`、`END` | 多分局之间的短暂停顿（重开下一分局或转入终局结算） |
| `END` | `LOADING`、`WAITING` | 积分封存、结果展示、会话释放与地图恢复 |

### 从准入到开赛

1. **前置校验**：`ArenaSlot.tryStartGame` 先校验会话工厂、空闲状态、上下文、队伍与成员唯一性以及双队限制；随后 `SubArenaSupport.resolve` 按本轮队数解析分区选择，`validateSubArenas` 检查可玩性与容量。这一步失败时还未创建会话对象，无需走复杂清理。
2. **挂载租约与绑定被动保护**：`SlotLifecycle.beginLoading` 申请主世界和辅助世界租约，待配置投影就绪后进入构造回调。`newSessionResources()` 准备阶段图等资源，`SessionContext` 复制一份不可变名册，`SessionFactory.create` 构建 `MatchSession`。再次核对场地、当前 `GameRun`、未关闭状态和双队类型后，依次执行 `activeSession = session` 和 `session.attach()`；此时 `MatchProtectionTrait` 会通过 `onAttach` 挂载被动保护。
3. **进入加载与注册玩法**：切入 `LOADING` 后，`startGamePreparationAfterPreload()` 依次调用 `onLoading()`、`session.open()` 和 `onOpen()` 注册玩法逻辑。注意此时目标世界可能尚未完成挂载；如果这些回调中同步触发了本局中止，后续不能继续发起区块预热。
4. **世界就绪与区块预热**：`GamePreload.begin()` 等待 `worldReadiness()`，就绪后复核请求、原局和阶段，执行世界挂载与环境钩子，再通过 `prepareMountedRun()` 调用 `session.worldsReady()`。会话先执行 `onWorldsReady()`，再通过 `createVenue()` 固定本局几何位置。随后 `ArenaChunkPreloader` 按 `session.preloadLocations()` 预热区块（重叠票据按引用计数管理）；若是双队整批开局，还要等到共同放行条件达成。
5. **解除托管旁观与赛前准备**：`prepareAfterPreload()` 会显式解除本轮在线选手的托管旁观并关闭飞行，重置玩家基础状态后，由 `startGamePreparation()` 切入 `PREPARATION` 并调用 `session.prepareArena()`。复核阶段与代次后进入可选的规则介绍：`GamePreparation` 管理介绍展示与跳过，开始和停止时回调 `onIntroductionStarted()` 与 `onIntroductionStopped()`。交互式教学委托给 `LaserBoxIntroductionSession`、`RiptideIntroductionSession` 或 `FeastLesson`，不会另开独立比赛局。
6. **准备首局与开赛倒计时**：`startFormalPreparation()` 依次调用 `session.prepare()`、`flow.prepare(session)` 和 `prepareBout(0)`。标准玩法通过 `countdownToBout(index, seconds)` 委托 `startFinalCountdown`，进入 `COUNTDOWN`，归零转入 `PROGRESS` 后调用 `onProgress(index)`。有自定义准备流程的玩法可以先完成选人、布场或传送，再传入自己的开赛回调；准备阶段任意一步失败都按无成绩中止处理。
7. **开赛倒计时节奏与提示音**：首次入场且没有经过规则介绍、独立准备时钟或热身时，正数开赛倒计时默认至少 17 秒。剩余 17 至 6 秒仅展示准备计时条；剩余 5 秒时撤下计时条，启动 TGTTOS 等起跑格方块消失并逐秒弹出倒计时标题；提示音只在最后 3 秒响起，三声音高一致，开赛瞬间再响一声高八度。局内后续分局重开则沿用玩法自身时长，其中龙蛋狂欢后续分局会在末影龙就绪后再倒计时 15 秒。

### 先传送后设模式

大厅区域通常挂有 `WorldGuard` 的 `game-mode` 区域规则。如果先在原大厅切换了玩家的游戏模式再发起跨世界传送，离开大厅区域瞬间就会触发退出区域的模式覆盖，导致玩家落地后模式错乱。因此所有入场与恢复路径都严格遵循“先传送到目标世界，确认抵达后再设模式和发装备”的顺序：

- `GamePreparation.startIntroduction()` 先调用 `teleportIntroductionParticipants`，再执行 `introduce()`；`SpectatorManager.protectViewerMode()` 在 `PREPARATION` 阶段保护受管介绍旁观。
- `ParticipantRecovery.beforeStart()` 在传送落地后再调用 `applyMode()`；Folia Worker 的 `WorkerPlayerRecovery` 同样在抵达并复核当前连接后才应用角色。
- 三项交互教学也遵循同一顺序。其中 `LaserBoxIntroductionSession` 允许多个双队场地并发共用教学世界的四条赛道，事件和冷却按本对隔离，出生占位跨对共享，详见 [交互教学的并发准入](06-game-integration.md#交互教学的并发准入)。

### 局内分局

每当一个小回合结束，玩法调用 `finishBout()` 交由当前 `BoutFlow` 决策。单局玩法和常规双队玩法会直接在 `PROGRESS` 阶段进入结算；多分局玩法使用 `MultiBoutMatchFlow`，它会校验当前会话、阶段和防重入标记：满足终局条件时默认调用 `settle()`（躲避箭会先展示胜分）；未到终局时递增分局索引，并按构造策略选择两条分支之一：

- **停顿重开（躲避箭、硫方足球）**：调用 `intermission()` 进入 `STOPPING`，确认仍属原局后再执行 `prepareBout(nextIndex)`，由玩法安排下一分局倒计时；使用固定间隔构造时则执行重置回调后直接调用 `countdownToBout`。
- **连续赛段（激流勇进）**：保持在 `PROGRESS` 内直接调用 `prepareBout(nextIndex)` 进入下一赛段，沿用同一比赛时钟。

两条分支都复用同一个 `MatchSession`，不会重新走准入流程，也不会在中途触发整局结束事件。此外，`GameRun.hasStarted()` 专门记录本局是否曾经进入过 `PROGRESS`，即便局内重开暂时退回 `COUNTDOWN` 也不会抹掉这一事实——判断紧急停赛时究竟该“无分撤回”还是“正常结算”，必须以 `hasStarted()` 为准。

## 时钟、阶段任务与异步安全

`GameRun` 持有本局的 `RoundClock` 与 `RoundTasks`。所有阶段任务都同时绑定了局次、代次和允许运行的阶段，即使之后因为分局重开再次进入同名阶段，之前注销的旧任务也不会被复活。一次性任务在回调执行前就先注销，周期任务抛出异常时会自动注销。跨阶段存活的复活回调交给 `ParticipantCallbacks`（执行前复核原连接、名册和代次），最终开赛倒计时则由 `GamePreparation` 持有。

| 玩法场景 | 清理与防重入边界 |
| --- | --- |
| 准备与开赛倒计时 | 龙蛋狂欢等待末影龙生成、激光方盒教学与硫方足球热身均归 `PREPARATION`；足球进球展示和重开仍扣除常规时间，进入点球阶段会撤销旧的开球任务；跑酷追击选人立即显示 20 秒并在满时推进 |
| 死亡冷却与补给 | `DragonRespawns` 首次死亡 5 秒，之后每次加 5 秒至 30 秒上限，离线期间继续计时，重连复用原截止时间，水晶奖励延迟确认时复查资格；`LaserBoxSupplies` 同步回收掉落物、展示实体、刷新点和补给池 |
| 局内定时与赛后特效 | Bingo 保护期与换题、斗战方框羊毛判定、跑酷追击描边和周期扫描均随阶段切换自动撤销；躲避箭固定开场名册，分开回收平台、颜色和胜利特效，重开与冠军展示按各自阶段登记 |
| 离场与豁免回收 | `CountdownBlockDisappearance.releaseViewer` 及时恢复该玩家的方块视图；回大厅和 Worker 释放角色时调用 `MovementAuthority.clear`，玩家退出与插件卸载时清光剩余豁免 |

编写时钟和异步逻辑时，需要严格守住以下几条红线：

1. **赛程并行等待**：普通正式赛首轮并行等待 `RoundPresentation` 的 10 秒倒计时和异步计分登记，二者都完成才开局；后续轮并行等待默认 5 秒的轮间倒计时和 `prepareNextRound()`。只要登记失败、轮前准备失败或请求被新赛程替换，就禁止继续开局。
2. **游戏时间与真实时间分离**：`ServerTickClock` 以 20 tick 折算 1 游戏秒（Paper 读主线程 tick，Folia Worker 的跨区域计时共用全局定时任务）。圈速、复活冷却、方块消失和临时药水恢复一律跟游戏时间走；帧预算、网络超时和世界租约则使用系统时钟。
3. **检查时钟启动返回值**：玩法计时使用 `roundClock().start(seconds, display, end)`，只允许在 `PREPARATION` 或 `PROGRESS` 启动。调用时会立即执行一次初始展示，之后每 20 tick 减 1；由于初始展示本身可能触发结束、0 秒可能立即到期、旧时钟也可能被替换，**只有返回 `true` 时才能继续挂接依赖该时钟的后续任务**。`getTimer()` 返回剩余秒数，时钟取消后仍保留供结算使用的最终读数。
4. **阶段任务托管**：`PROGRESS` 阶段的定时任务使用 `eachGameTick` 和 `laterInGame`，其他阶段或自定义周期使用 `roundTasks().later`、`roundTasks().repeat` 并传入允许执行的阶段集合，离开对应阶段即自动撤销；需要提前取消时保存其 `Handle`。跨阶段的复活与重连统一交给 `ParticipantRecovery`。
5. **异步回调防串局与防同步重入**：发起异步任务前必须在正确线程捕获不可变参数、请求身份和 `currentRunGuard()`。切回目标线程后，先依次核对插件有效、请求最新、局次与阶段未变；涉及玩家时还要复核原连接对象、场地归属、角色和游戏资格，尤其不能等到传送完成回调里才检查——发起传送前就必须检查一遍。外部回调也可能同步触发重入（例如介绍停止后直接开启下一段、初始展示直接结束本局），因此在调用外部方法后、继续注册或写状态前必须重新核对当前状态，且只允许当前请求清理自己的句柄。
6. **平台线程纪律**：Paper 的世界和玩家变更回到主线程；Folia 在目标实体线程采集位置，在查看者实体线程处理显隐和发包。调度拒绝、实体退休和插件关闭都必须让原请求干净收尾。严禁在 tick 线程或实体线程阻塞等待网络、数据库或未来的 tick，也要注意合并多人状态刷新，避免单个玩家变动触发多次全服两两扫描。

## 移动路由与高频任务

`ScopedEventRouter` 在场地激活时绑定当前 `GameRun`，通过 `ActorPresenceRegistry` 的 UUID 索引以 O(1) 复杂度定位玩家所属场次；没有玩家参与的世界事件只遍历对应世界的活动绑定。场地进入等待、重置或释放时立即解绑。

- `GameManagerHandler.onLobbyFall` 在 `LOWEST` 优先级统一处理轮间暂留和大厅防坠。各玩法通过 `EventScope.onMove` 按需订阅移动事件，框架自动跳过无目标或纯视角旋转的移动；`ScopedEventRouter` 对每种事件和优先级只向 Bukkit 注册一次共享监听器再按局分发。处理器执行前都会复核作用域与当前绑定，主动玩法额外校验玩家资格；选手淘汰后仍保留 `MatchProtectionTrait` 的被动保护。只在特定阶段生效的监听统一挂在 `phaseEvents(stage)` 下，离开阶段自动关闭。
- 高频路径应尽早按本局、世界、阶段和资格快速返回。只关心方块位置变化的玩法先比较方块坐标；但竞速过线等连续运动必须保留完整的路径判定，不能粗略按方块坐标去重。每 tick 任务只遍历相关参与者，避免重复排队同一个延迟动作，切换局次时清空去重表。
- 可复用的配方、键和不可变展示模板按所属配置周期缓存，物品和可变位置按需复制。排行榜定时刷新复用整份积分快照，禁止按队伍或玩家循环查库。`AsyncChatEvent`、异步预登录和各级异步回调只读取不可变快照或并发安全结构，沿 `thenApply`、`thenCompose`、`whenComplete` 链路要逐段确认实际执行线程。
- 几处典型热点已经做了专门优化：`SkyIslandBorder` 在服务器线程按范围发粒子；`TNTRunFloorTracker` 用 `TNTRunBlockProbe` 只检查已加载区块，绝不触发新区块加载；`TNTRunRain` 每批只维护一个异步采样任务和一个主线程跟踪任务，采样只读坐标与边界快照，主线程复核场地、代次和批次后再生成实体并在换批时释放旧实体。后续调整这类热点的线程分工或频率时，必须在 64 人多轮或等价正式赛负载下对比每 tick 耗时、任务积压与玩法正确性，切忌拿几人的小场景推断满编性能。

## 登录、断线重连与旁观资格

玩家登录时，`PlayerListener` 先消费与当前连接精确匹配的 `PendingLogins` 一次性记录。正式玩家经 `PlayerManager.acceptIdentity` 接受身份后进入 `GameManager.initializeOnlinePlayer(Player)`；测试 Bot 则必须先等待 AuthBridge 确认 AuthMe 登录成功，再准备临时身份。预登录缺失、过期、已撤销、被新连接替换或存在缓存冲突时，一律不得恢复比赛。插件启动阶段恢复已经在线的玩家，同样复用同一个 `Player` 入口。

进入比赛恢复链后，遵循以下规则：

1. `GameManagerHandler` 按“轮间保留 → 外部旁观 → 参赛归属 → 大厅”的固定优先级分发；未被受管系统接管的原版管理员旁观保留自己的返回策略。
2. `ArenaSlot.handlePlayerJoin(Player)` 与 `handleSpectatorJoin(Player)` 接收已准入的当前连接对象。不要在各个玩法里另写独立的 Bukkit 玩家加入监听器来触发恢复或跨服转移，也不要为重连伪造合成事件；延迟配方恢复和状态补发仍须复核所在场地。
3. 处理玩家退出时，旧连接的退出清理绝不能撤销同一 UUID 后来建立的预登录记录；异步回调执行前必须同时校验插件、监听器、当前连接对象和本次比赛归属。受管测试席位的认证与转服细节见 [受管会话与正式轮次](10-bingo-development.md#受管会话与正式轮次)。

### 死亡与断线同刻处理

| 关键时点 | 必须完成的状态变更 |
| --- | --- |
| `PlayerDeathEvent` 返回前 | 同步且幂等地记账本次死亡、淘汰状态或复活冷却截止点；延迟回调只负责后续恢复，禁止把首次记账推迟到下一 tick |
| 玩家退出清理 | 保存合法的回场依据，严禁把尸体坐标写入回场点；显隐网关在最后按旧连接对象退休连接 |
| Core 登录或 Worker 到达 | `GameManagerHandler.initializeOnlinePlayer`、`ParticipantRecovery` 以及 Worker 到达链先检查 `player.isDead() \|\| player.getHealth() <= 0`，完成原生重生后再复核活体、连接与归属 |
| 所属轮次仍在进行 | 按 [逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) 保留原冷却截止点与淘汰结论；复活回场严格按“保持隐藏 → 清速度 → 传送 → 设模式发装备 → 显身”执行 |
| 所属轮次已经释放 | 先复核是否已归属下一轮或其他场地；确实无归属时清理飞行、隐身、无敌与受管标记并送回干净大厅，保留未受管的管理员手动旁观 |

### 参与者、主动退赛与旁观边界

`ParticipantRecovery` 负责赛前介绍、断线重连、死亡复活、结算等待和退场清理，`GameAudience` 决定消息与音效受众，`GameTimerBar` 按当前连接维护计时条。普通断线会保留玩法允许的名册与回场依据；只有玩家主动永久脱离多队实例时，才调用 `removeRuntimePlayers` 并通过 `onRuntimePlayerRemoved` 释放其专属进度与视觉资源，再按剩余名册判断是否完赛——不要把意外掉线等同于主动退赛。

比赛旁观者在服务端一律是真实 `GameMode.SPECTATOR`，仅在协议层向自身和其他客户端投影为 `ADVENTURE`。参赛者看不到旁观者实体，旁观者之间及对隐身选手可见；Tab 列表始终保留全部在线玩家和签名头像，并在真实离线时移除。原版手动 `/gamemode spectator` 不会自动加入观赛会话。所有玩法入口检查参赛资格时统一调用 `isGameplayParticipant`，绝不能单凭玩家存活、拿着某件物品、客户端模式或属于某支队伍来推断资格。实体显隐由 `PlayerVisibilityManager` 在重连、转旁观、轮间交接、复活和退场时双向重算，完整细则见 [旁观、实体显隐与 Tab 契约](03-spectator-visibility-contract.md)。

## 结算、展示结束与会话释放

`GameRun.result()` 和 `GameRun.restoration()` 分别代表两个不同阶段的完成信号，即使迟到的订阅者也能读到结果：前者只说明本局已经进入唯一终态，后者才证明名册释放和地图恢复全部执行完毕。**复用场地或推进下一轮时，必须等待原局 `restoration()` 返回 `true`**，绝不能看到场地阶段回到 `WAITING` 就贸然开新局。

| `GameRun` 终态 | 普通正式赛的处理方式 |
| --- | --- |
| `FINISHED` | 仅接收仍属当前局的结果，记录完赛副本及配对赛胜负 |
| `WITHDRAWN` | 已准入但在开赛前撤回，跳过计分与平局统计，等待原局恢复（恢复失败按本轮失败处理） |
| `ABORTED` | 停止推进当前轮次，释放本次赛程占用的其余资源 |
| `FAILED` | 拒绝继续推进，保留错误原因并执行清理 |

从触发结算到展示结束的完整流程如下：

1. **进入结算与封存分数**：`MatchSession.settle()` 先过滤过期、重入和已在结算中的调用，在会话仍活跃时调用 `beforeSettlement()` 完成终局算分，复核后调用 `slot.settle(this, result(), this::publishResult)` 构造结果事件。`GameSettlement.begin` 切入 `END` 并注销参赛回调，场地随即执行 `onSettlementStarted()` 和 `settleLocalGame`。
2. **写入积分 WAL 与派发结束事件**：`GameSettlement.submit` 封存 `RunScores`。需要写入正式积分且非决赛时，进入 `JOURNALING` 等待整批积分 WAL 完成 `FileChannel.force(true)` 刷盘；刷盘被拒则标记 `FAILED` 并释放。确认落盘后切回主线程复核原局、代次和阶段（无需写库的局直接进入展示，远程 Bingo 走已持久化的结果路径），先执行 `publishResult()`，再复核归属并派发 `SingleGameEndEvent`（携带队伍列表快照）或 `TeamGameEndEvent`（携带左右两队），事件通过 `getArenaSlot()` 返回对应场地。只有正常走完这条路径才报告 `FINISHED`，数据库异步落盘另行确认。
3. **收齐整轮确认**：`RoundSchedule` 以 `GameRun` 为键收集本批全部准入副本的结果，空批、重复、迟到或已失效的登记均不能冒充成功；配对赛胜负由 `PairedSchedule` 汇总各副本结果。受管测试轮采用更严格的失败策略：只要任一副本失败、中止或撤回，整轮立即终止。
4. **200 tick 结算展示与轮间暂留**：`EventRoundSettlement` 持有原局和代次，普通正式赛每轮统一展示 200 tick（激流勇进同样遵守），随后逐一释放并等待所有副本恢复完成；期间即使某个副本同步抛错，也不能让其余副本无人清理。展示期间，淘汰选手继续保持托管旁观，幸存者以冒险模式飞行；进入轮间后，本地选手统一转为托管旁观并可在原世界自由移动，只要同世界且未坠落最低高度就留在原地，跨世界重连或坠入虚空时才拉回等待点。下一轮开赛时直接传送至介绍点或出生点，轮间禁止卸载仍有选手滞留的世界（霜冻类游戏轮间清理临时实体与运行状态，空岛类恢复地形快照）。整场结束或中止时，统一释放暂留、路由、时钟、计划和登记。

展示结束后的会话释放与地图恢复按以下四步收尾：

1. **释放入口与收尾回调**：`GameSettlement.release` 切入 `RELEASING`，关闭展示任务并调用 `onPostGameSettlement(nextEventRound)`（此时名册仍可读）。随后 `releaseRun` 释放玩家或把名册交接给轮间暂留，再进入 `resetGame()`。
2. **解绑与地形复位**：`resetGame()` 先解绑事件、让玩家回调失效、恢复默认选区并取消介绍与倒计时。只有已经越过世界就绪阶段的局，才会由 `ArenaSlot.resetArea()` 调用 `session.resetArena()`；仍在等待挂载的局会跳过地形清理。无论地形重置是否抛错，`finally` 块都必然清理计时条并调用 `releaseSession()`。
3. **彻底销毁旧会话**：`releaseSession()` 先暂存旧会话引用，再依次执行 `activeSession = null`、`detachGraph()` 和 `previous.close()`。已经脱离场地的会话经 `ResourceCleanup` 依次关闭 `events`、`phases`、`clock`、`timerBar` 并回调 `onClose()`（重复关闭幂等无效）。如果外部直接对仍挂载在当前局的会话调用 `close()`，会自动转成请求中止和重置。释放完成后，任何菜单、任务或缓存都不得继续持有旧会话引用。
4. **地图恢复与租约释放**：`GameMapLifecycle` 追踪可能从重置阶段就已启动的地图恢复流程；`finishRelease` 换入新的空闲 `GameRun`，待恢复真正完成后，只释放仍然匹配原租约的世界租约（实际是否卸载世界还受其他租约与跨轮保留约束）。如果恢复失败需要重试，重试只针对该次释放留下的空闲局，绝不会误触后来新开的会话。

## 停赛与撤销

需要精确结束单局比赛时，使用 `/cc game stop <游戏> <地图> <实例> --confirm`：本地实例填写从 1 开始的副本号，远程实例填写比赛 UUID 前八位，命令只接受唯一匹配且仍可停止的目标（单局内的子分区没有独立停止入口）。

`GameManager.stopGameInstance` 切回服务器线程核对目标与原局：尚未进入 `PROGRESS` 的局调用 `withdrawBeforeStart()` 无分撤回；曾经进入过 `PROGRESS` 的局调用玩法的 `endGame()`，即使当前正处于分局重开倒计时也会保留正常结算和结束事件；`endGameFinally()` 仅留给紧急兜底清理。远程实例只停止目标比赛并等待结果。精确停单局不会直接取消整个正式赛程，是否继续推进由赛程管理器根据各局终态决定。

| 场景或入口 | 执行动作 | 关键验证点 |
| --- | --- | --- |
| 开局前取消或准备失败 | 释放本次占用、区块票据、分区选择和预置模式 | 不产生新成绩，旧准备任务完成后无法把比赛拉起 |
| `/cc event stop <游戏>` | `FormalArenas.stop()` 对已开赛的局正常结算，未开赛的局中止并恢复 | 同图的手动局和日常局继续运行；返回受理后仍需跟踪异步恢复 |
| 轮次失败或撤销要求中止 | `FormalArenas.abort()` 阻断后续结算 | 不会推进下一轮；已入库的历史分必须走正式撤销 |
| `/cc event undo --confirm` | `EventUndo` 查询最近正式登记，主线程停局并等释放完成后再做数据库撤销 | 游戏、状态行 ID 与 `scoringRunId` 三者同时匹配，事务提交后反馈 |
| 赛程重置或阵容导入 | 由 `ScheduleManager` 互斥排斥冲突中的变更、撤销与开赛 | 严格区分重置登记、同届换人、跨届导入与撤销 |
| 热重载或禁用游戏 | 先让旧代次失效，再结束原请求，等待本地恢复和远端停止完成 | 旧回调不得重新发布对象、重挂监听器或误清已开的新局 |

执行停止前务必先捕获目标局引用，再撤销赛程归属，每一步释放都要重新核对当前局、游戏类型、正式模式和阶段。`EventUndo` 会一次性撤销最近一条正式登记下的全部轮次和副本：查询最近登记后先在主线程停局，如果释放失败或授权前插件卸载则立刻终止；随后在数据库事务内锁定并复核游戏、状态行 ID 与 `scoringRunId`，把尚未落盘的待写积分事务 ID 登记进失效集合并使对应正式分数失效，最后在数据库提交成功后再确认清理本地 WAL。即使数据库提交与 WAL 清理之间发生断电或崩溃，重启重放也不会让已经撤销的分数死灰复燃。

## 热重载与卸载

1. **前置门禁与失败回滚**：`/cc admin reload --confirm` 由 `AdminReloadSubCommand` 处理。存在活动地图编辑会话时直接拒绝，存在受管测试会话时先等待其清理完毕，且拒绝并发重叠的重载请求。该命令会停止当前赛程并处理活动场地，建议只在空闲窗口执行；配置解析失败时保留原配置快照，但已经被停止的比赛不会自动续赛。
2. **增量复用而非全量重建**：`GameManager.hotReload` 对比已加载与新启用的游戏集合生成增量计划，尽可能复用空闲场地、已挂载世界和共享事件路由（已关闭的会话及其事件绑定绝不复用）。`GameHotReload` 按配置对象身份去重，避免对与活动副本共享的配置提前重读，同时保留地图编辑器单独加载的禁用游戏。不要为了刷新一个配置键就粗暴重建所有地图。
3. **等待恢复再卸载**：活动场地在重载期间统一中止并恢复，禁止正常发分或派发完赛事件；必须等待原场地恢复与远程停止结果全部返回后，再卸载被停用的游戏，切勿提前取消底层恢复。加载失败时会先回滚部分注册，若清理也失败则保留可追踪的注册关系并同时报告两项错误。命令返回后要逐项核对复用、重置、加载、卸载与失败计数，不能把“配置文件读成功了”等同于全部资源切换完成。
4. **必须重启生效的配置**：数据库连接、Redis 连接、远端执行模式、目标 Worker、代理通道，以及王牌竞速和跑路战士的日常并发副本数改动，都必须重启服务端才能生效。新增配置项时应明确标明能否热应用并补齐差异检查和测试。
5. **卸载与防泄漏纪律**：核对每一个监听器、定时任务、菜单窗口、网络连接、Redis 消费者、线程池和缓存的创建、正常结束、退出、重载与卸载路径。注册必须幂等并在替换前先注销旧对象；旧窗口关闭只释放自己的回调，玩家断线、界面关闭和插件停用后绝不能留下对 `Player` 的强引用。连续热重载后，单次事件仍应只触发一次，插件卸载后不应再收到任何残留回调。

## 排查与调试顺序

排查生命周期疑难杂症时，按下面四步收窄范围：

1. **固定现场身份**：从日志确认游戏类型、地图注册名、物理副本号、运行模式、轮号和赛程代次；涉及计分再查计分登记 UUID，涉及重连再核对当次连接对象（诊断输出禁止附带密钥或会话令牌）。
2. **逐关核对信号**：依次确认赛程计划是否受理、场地是否真正准入、当前 `GameRun` 是否有效、终态是否到达以及 `restoration()` 是否成功，并把“WAL 刷盘确认”“内存缓存发布”和“数据库最终提交”三个时点分开记录。
3. **构造隔离对照**：复现故障时在同服保留一个无关副本或无关队伍，验证故障不会横向扩散；同时人为制造旧请求晚于新局完成的竞态，确认新局的名册、时钟、世界、显隐和成绩丝毫不受污染。
4. **真机复核平台特性**：凡涉及协议发包、反射或 Folia 区域线程的改动，必须在对应版本的原生服务端上验证，并对照 [比赛生命周期隔离回归](../05-validation/06-lifecycle-regression.md) 和 [旁观验证](../05-validation/02-spectator-visibility-validation.md) 记录验收范围。

## 远程执行的生命周期补充

Bingo 和速通猎人共用 `RemoteWorldManager`，按 Worker 节点和游戏槽独立管理准入、跟踪与恢复；一个槽位正在交还世界时，另一槽位可以照常开赛。跨服消息格式与运维排障见 [worker 跨服架构](../01-getting-started/02-world-remote-architecture.md)，修改跨服共享行为时务必同步核对 Core、Worker、共享平台模块和两端默认资源。

### 计分与有序消息

远程 Bingo 在异步写库前先为本场登记唯一运行对象，随后将清单与 `PREPARE` 按序发往目标 Worker 命令流。只有确认尚未发出 `PREPARE` 的预留可以直接取消；一旦发出，就必须持续追踪直到收到对应的交还事件。Core 按命名空间维护事件订阅，严格核对来源、所有者、场次、代次与连续序号。

Worker 对同一场次和代次的事件先按序写本地 outbox 再投递：遇到临时磁盘写失败时保留原事件 ID 和序号最多重试 4 次；持续失败则停止该场并记录失败序号，不影响另一槽位。所有模式在预留好最后一条释放事件后就停止接收新事件，等待此前事件全部落盘。Core 侧的 `RemoteWorldInbox` 把“已应用的业务动作”和“SQL 确认”分开重试，绝不为了补一次数据库确认而重复执行一遍玩法逻辑。

本地 `BingoRound`、Worker 和 Core 重放全部复用 `BingoScoringEngine`（日常负编号临时队由 `BingoTeamAdapter` 映射成本局计分 ID）。奖励完全由冻结名册、逻辑格位与完成 tick 决定，远端 `SETTLING` 会核对结果摘要与最后完成序号并等待同一批积分 WAL 确认；心跳超时监控只在倒计时和进行中生效，不会覆盖已经封存的结果，详见 [Bingo 计分与战绩](10-bingo-development.md#计分与战绩)。

### 到场、准备与传送

收到 Worker 的 `READY` 后进入 `ROUTING` 并启动必到者等待计时，两端统一通过 `MatchManifest.requiresArrival` 判断必到名单（日常局会先把移除指令写入有序命令流，再确认剩余席位）；发送转服请求成功并不等同于玩家真正到达。

Worker 内部按职责拆分成清晰协作链：

- `WorkerManifestValidation` 在准入期校验完整开局快照，`WorkerWorldController` 管维度、边界和各阶段世界规则。
- `WorkerMatchSession` 协调状态与恢复，`WorkerRoster` 持有本次准入的角色快照，`WorkerArrivals` 在放置成功后登记到场，`WorkerPlayerRecovery` 管理离线回场点、原生重生与重连（角色释放时一并清理）。
- `WorkerPreparation` 持有规则介绍、准备时钟、散布接续和最终倒计时的当前请求，`WorkerPreparationEffects` 适配平台调度与玩家操作；`WorkerMatchClock` 负责局内计时、PvP 保护、换题和倒计时条。阶段切换、终止或关闭会使所有旧全局和实体回调失效，散布传送在实体线程提交前也必须再次复核原准备请求。
- `WorkerTeamProjection` 在每个查看者的实体线程上通过 PacketEvents 发送本局队色（Folia 26.3 不支持直接写主计分板队伍），重连重发、离场与结束时撤回；队聊发收前均核对当前名册，不依赖客户端显示颜色。
- `WorkerTravel` 与 `WorkerSpectatorTeleports` 按原连接和角色快照管理观众传送；`WorkerBoard.finish` 冻结赛果后，由 `WorkerMatchSession` 通过 `WorkerEvents` 分配序号并按序入队，结果展示期保持旁观保护且禁止继续计分。

### 进度与展示

`WorkerProgress` 在实体线程采集进度并核对当前连接、角色快照、真实游戏模式和题面，共享事件计数更新与换题共用会话锁，确保完成记录与消息在结算前按序登记。`BingoRound.LayoutProgress` 和 Worker 题面状态随换题重建，但整场累计的事件计数保留不变；两端共用 `BingoBlockActions` 按玩家和世界记录刷子、篝火等短期方块交互，并在玩家退出时清理。

`WorkerCards` 持有队伍卡、旁观汇总卡和差异个人卡的地图视图与物品绑定，所有视图都创建成功才发布，失败时卸载本次渲染器，重试不会跳过缺失视图；`WorkerSidebar` 组合查看者专属的不可变侧栏帧并沿用平台 `SharedSidebar` 发包。二者只消费冻结清单与比赛结果，不另存计分或旁观资格状态。

### 回服与释放

`WorkerDeparture` 负责状态清理、回程转服和轮间交接，`WorkerRelease` 统一管理所有模式的单次释放、失败重试和固定释放事件身份，必须先清状态并等目标玩家真正离服后才继续推进。Core 登录入口就绪后由 `RemoteWorldLobby` 持续续期回程心跳，`WorkerReturnRouter` 批量读取就绪信号并在发送前复核当前连接，防止旧请求把新席位误转走。

正式赛相邻两轮由 `WorkerRoundHandoff` 接续，双方任一匹配的中止命令都能打断交接，前任交还凭据会明确记录后继场次与代次，清理失败则退回完整退场，避免无关开局抢占轮间独占。`WorkerMatchJournal` 在修改世界前落盘占用记录，进程重启时先重放待发事件再处理遗留占用；常规换代由同进程确认该槽三个新维度与旧 UUID 集合毫无交集后才发 `RELEASED`。无论正式、测试还是中止，`FINISHED` 或 `ABORTED` 都只代表比赛终态，槽位释放一律以真实 `RELEASED` 为准，详见 [远端提交与资源交还](10-bingo-development.md#远端提交与资源交还) 与 [故障矩阵](../05-validation/07-bingo-regression.md#故障矩阵)。
