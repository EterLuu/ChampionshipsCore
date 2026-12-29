# 比赛生命周期、阶段任务与并发准则

修改开局、轮间交接、退场或恢复时，从下面的对象找出谁可以改变状态、何时失效、失败由谁收尾。游戏类型、物理场地与轮次规则见[接入表](06-game-integration.md#游戏接入表)。持久化时机见[数据与交付](08-data-and-delivery.md)。

开局按 `config/games.yml` 中的 `games.<PascalCase>.formal-maps` 解析正式赛地图，从对应版本的 `map.yml` 绑定空间。介绍与公告从 `config/rules.yml` v2 取得，侧栏按 `config/scoreboards.yml` v2 和当前会话渲染。远端 Bingo 启动时冻结模板和参数，重载不会改写已经发送的清单。

## 状态由谁持有

| 对象 | 持有范围 | 应从这里取得的信息 |
| --- | --- | --- |
| `GameManager` | 插件内的游戏管理器、共享游戏服务 | 启用状态、类型化管理器、参赛归属与旁观入口 |
| `ArenaSlotManager<C, S>` | 一个游戏的注册地图及常驻副本 | 注册身份、编辑资格、代表实例、所有副本和注销 |
| `ScheduleManager` | 当前正式赛程、决赛启动请求、计分登记、轮间结算及撤销 | 哪个赛事正在运行，哪些队伍、玩家、地图与副本已被保留 |
| `RoundSchedule` / `PairedSchedule` | 一次普通赛程的轮号、倒计时、开局结果与轮间推进 | 普通赛如何推进，配对赛如何编排和记录对手 |
| `EventStartSelection` | 一份正式计划 | `EventRoster` 保存队伍顺序及成员快照，`RoundMap` 保存每轮地图名、具体副本与原始分区选择 |
| `GameAdmission` / `ParticipantRegistry` | 队伍与场次的准入凭据、名册和交接前快照 | 哪一次准入可以释放席位，回滚时要恢复哪一份暂留 |
| `ActorPresenceRegistry` | 每个 UUID 当前唯一的角色和归属 | 排队的游戏、编辑会话、轮间暂留、参赛或旁观的场地 |
| `ArenaSlot<C>` / `SlotLifecycle` | 常驻本地副本 | 物理身份、配置投影、世界租约、阶段迁移、`activeSession` 和恢复操作 |
| `SessionContext<C>` | 一次准入的输入 | 场地、配置、执行上下文、队伍和玩家列表、已解析分区、介绍开关 |
| `MatchSession<C>` | 一局本地玩法 | 可缩减的名册、布局、`BoutFlow`、玩法进度、事件与侧栏委托 |
| `ScopedEventRouter` / `EventScope` | 服务级订阅与局内绑定 | 路由器按场地与世界索引当前局。会话作用域拥有玩法和 `MatchProtectionTrait` 订阅，阶段子作用域随阶段退出 |
| `GameRun` | 一次准入的身份 | 准备、时钟、阶段任务、成绩、`GameSettlement`、唯一终态和独立的恢复信号 |
| `RemoteBingoSlot` | 一次远程执行 | 场次、代次、名册与回执。实际玩法会话归 Worker |
| `DailySession` / `TestSessionManager` | 日常场次或测试会话 | 选择、临时队、测试租约、失效与专属结算 |
| `SpectatorManager` / `PlayerVisibilityManager` | Core 的观赛身份与玩家间实体显隐 | 游戏资格和观众状态、普通玩家可见范围、恢复时机 |

一个场地可以连续承载多局。同名地图也可以被删除后重建。跨 tick 的任务保存原局或请求，真正执行时再验证。按地图名找回场地后直接清理会误伤新局。按 UUID 重新查到玩家，也不能证明还是发起操作时的连接。

## 模式与身份

从 `GameManager.presence().presenceOf(id)` 读取一次不可变快照。空闲玩家为 `LOBBY_IDLE`，排队和编辑分别为 `DAILY_QUEUED` 与 `EDITOR`。尚未准入的正式赛预留和测试名册仍由对应会话负责，进入编辑器前也要核对这些预留。

参赛者由 `COMPETITOR_ALIVE` 转成 `COMPETITOR_SPECTATING` 时保留原场地和名册，并记录[离场原因](03-spectator-visibility-contract.md#离场原因)。外部观众为 `EXTERNAL_SPECTATOR`，切场时更新观赛凭据。轮间参赛者为 `HELD_INTERMISSION`，可继续由 `SpectatorManager` 维持旁观保护。暂留期间 `activeMatchOf` 返回空。下一轮接管或回滚以准入凭据为准，旧回调不能释放新局。

断线时编辑器退出并恢复快照，日常队列按个人或组队规则移除。普通外部观众离场，允许重连的观众、轮间观众和等待结算的观众保留归属。参赛席位由比赛决定何时释放，避免代理转服时提前清除远程席位。

`GameExecutionContext` 将玩法流程和结算策略分开。转换规则在 `flow()`、`settlement()` 和 `writesSettlement()`。分支只询问本操作需要的事实。调用方不得用是否存在队伍、是否有规则介绍、地点或当前服务器模式推断场次归属。

| `GameRunMode` | 流程 | 结算及隔离 |
| --- | --- | --- |
| `GAME` | 管理员单局 | 局内算分和展示，不写正式排名 |
| `EVENT` | 正式赛 | 普通正式局使用计分登记。决赛由专用流程裁定，跳过普通局积分提交 |
| `DAILY` | 自由游玩单局 | 临时队伍与独立日常战绩，不写正式排名 |
| `TEST` | 独立测试 | 使用测试结算策略，测试数据存储必须隔离 |
| `TEST_EVENT` | 模拟正式玩法 | 仍由测试会话持有，不领取正式赛名册、计分登记、跨轮记录或预建场地 |

- 普通正式赛每次启动有新的 `ownerSessionId`。计分项目对应 `scoringRunId`，同一项目重开可以复用。相同计分 ID 不代表旧任务仍有效。
- `ScheduleManager.Registration` 绑定这次启动与异步计分登记。`formalRound(game)` 只有在登记有效且轮号已确定时才返回上下文。跨轮记录经 `roundHistory` 按当前上下文和类型取得，退赛或新赛程后不能通过旧上下文取回。
- 测试会话同时有会话 ID、代次和轮号。异步结果即使来自同一张地图，也必须核对这些身份。远端另有比赛 ID、epoch 和消息序号，遵守[跨服架构](../01-getting-started/02-world-remote-architecture.md)。

## 普通正式赛的推进条件

下面展示本地普通正式赛的成功路径，并标出可复用的分局分支。赛程管理器判断何时推进，场地报告本局结果与恢复进度。等待整轮结果和恢复时，必须收齐同一赛程、同一轮的全部确认。任一确认失败，转入[停赛与撤销](#停赛与撤销)的失败处理。

```mermaid
flowchart TD
    A[保留名册与场地] --> B[首轮倒计时和计分登记均完成]
    B --> C[ArenaSlot.tryStartGame]
    C --> D[SubArenaSupport.resolve 和 validateSubArenas]
    D --> E[beginLoading 取得租约并投影配置]
    E --> F[SessionContext → SessionFactory.create]
    F --> G[设置 activeSession → attach 被动保护]
    G --> H[LOADING → onLoading → open → onOpen]
    H --> I[世界就绪 → prepareMountedRun → worldsReady]
    I --> J[onWorldsReady → createVenue → 预热落点]
    J --> K[PREPARATION → prepareArena → 可选介绍]
    K --> L[startFormalPreparation → prepare → flow.prepare]
    L --> M[prepareBout 首局索引为 0]
    M --> N[COUNTDOWN → PROGRESS]
    N --> O{finishBout 是否终局}
    O -->|分局重开| P[STOPPING → prepareBout 下一局]
    P --> N
    O -->|连续赛段| Q[维持 PROGRESS 并准备下一段]
    Q --> O
    O -->|是| R[settle → beforeSettlement → slot.settle]
    R --> S[END → onSettlementStarted → 封存积分]
    S --> T[需写分时等待 WAL 确认]
    T --> U[publishResult → 结束事件 → 收齐本轮终态]
    U --> V[展示结束 → onPostGameSettlement → 交接名册]
    V --> W[resetArena → releaseSession → close]
    W --> X[等待每个原局 restoration 成功]
    X --> Y{还有下一轮}
    Y -->|是| Z[下一轮倒计时和轮前准备均完成]
    Z --> C
    Y -->|否| AA[结束赛程并释放暂留]
```

排查卡在开局或轮间的问题时，先定位最后完成的确认。首轮时钟归零后检查计分登记，后续轮时钟归零后检查玩法准备。赛后已经显示排名时，仍需检查每个原局的恢复结果。数据库的最终写入和排行榜刷新有独立的完成时点，见[正式积分与撤销](08-data-and-delivery.md#正式积分与撤销)。

## 从请求到准入

1. `GameStartArguments` 处理引号、`auto`、`all`、明确队伍和 `--arena`。`GameStartService` 按名称或 `#ID` 解析。全选按队伍 ID 排序，明确选择保留输入顺序。拒绝重复队伍、重叠成员、空队、占用和正在修改的队伍。
2. `GameStartRules` 校验人数及启动类型。普通局使用登记名册，队员离线不剔除。霜冻两项均为 2 至 16 队，纷争每队至多四人，人机验证每队一至四人。决赛要求两队，常规双方全员在 Core 在线。仅躲避箭专用命令的显式强制模式允许各队至少一人在线，按实际获准的子名册登记。DAILY 和测试另有排队与席位就绪条件。
3. 手动 `auto` 忽略大小写按注册名顺序查找。正式赛由 `FormalEventMapResolver` 先过滤容量再展开轮次。无配置池且自动选图时，双队副本、合成盛宴和人机验证允许逐图尝试。烫手鳕鱼必须进配置池。显式名称只检查指定图。
4. `StartTargets` 检查完整物理编号、可用状态、预留与容量。自动分配跳过不可用项。指定项超出范围、已预留或忙碌时拒绝。`RoundMap.copies` 一定是解析后的具体编号，`arenas` 才是同一局内的分区。局内 `--arena auto` 在预检与每轮准入时都由 `SubArenaScalingPolicy` 按可用区和队数解析。`all` 和显式列表保留物理编号并校验容量。实际编号写入 `SessionContext`，见[分区算法](06-game-integration.md#地图副本与动态分区缩放)。先前忙碌的小编号恢复后，正式赛仍按已接受的计划开局。
5. 普通赛程接受计划起就保护所选队伍、UUID、实际用图与副本。保留期涵盖首轮倒计时和轮间空档。此时查询具体参赛场地可能为空。使用 `hasParticipantAssignment` 判断玩家是否已被比赛占用，真正操作场地时查询当前实例与局次。其他队伍可用同图未保留的副本，编辑却要求整张图空闲。
6. `FinaleStart` 取得新鲜排名，明确指定时先保留双方，自动选队后保留确认的双方。检查可用场地、在线情况和队伍状态。倒计时结束复核当前请求、原场地与选手，避免迟到查询接管新决赛。
7. `GameAdmission.LocalStart` 在落地前复查注册实例、阶段、预留、准备资格和现有占用，应用模式、选择和上下文。真正接受后用实际参赛 UUID 向 `ParticipantRegistry` 登记，交接轮间暂留，更新旁观、显隐与展示，绑定正式或测试场次。失败要恢复原先的归属和本次预置选项。
8. `PairedGameStart` 为整批副本设置共同开赛条件。批次中部分失败时撤销全部已尝试副本，连同预热任务和未放行条件一并处理。单个副本清理失败仍要继续清理其余副本，记录原始错误和清理错误。每批只接收完整且不重复的对阵。正式奇数队先排轮空。管理员点名超额时，`GameStartService` 为手动局等待前批全部正常恢复，正式赛由计划展开批次。

`ScheduleWorlds` 在开局前固定各轮模板和[空间网格](05-world-templates-and-virtualization.md#多轮空间网格)，等待挂载，跨轮保留租约并预热下一轮的区块。`StartReadiness` 任一准备失败即结束等待。`PairedGameStart` 在主线程整批放行，所有副本共用同一计分登记。若登记在批次中途改变，撤回整批本次取得的占用。迟到的区块回调仍须核对原租约和代次。

## 场地阶段

`GameStageEnum.allows` 定义合法迁移。调用 `transitionTo`，禁止直接写阶段字段。保持同一阶段合法，重入仍要由调用者控制。

| 当前阶段 | 允许进入的其他阶段 | 维护重点 |
| --- | --- | --- |
| `WAITING` | `LOADING`、`PREPARATION`、`END` | 场地空闲还要检查发布、编辑、预留、待准备请求及注册身份 |
| `LOADING` | `PREPARATION`、`END`、`WAITING` | 预热及地图恢复的请求可能跨线程、跨 tick |
| `PREPARATION` | `COUNTDOWN`、`END` | 布置场地、介绍、选择和出生准备 |
| `COUNTDOWN` | `PROGRESS`、`STOPPING`、`END` | 区分开赛倒计时和赛中后续分局 |
| `PROGRESS` | `COUNTDOWN`、`STOPPING`、`END` | 计时、得分、游戏资格、下一分局 |
| `STOPPING` | `COUNTDOWN`、`END` | 分局结束或全局结束 |
| `END` | `LOADING`、`WAITING` | 结算、公布、释放与恢复 |

### 从准入到开赛

1. `ArenaSlot.tryStartGame` 先检查工厂、空闲状态、上下文、队伍与成员唯一性以及双队限制。`SubArenaSupport.resolve` 按本轮队数解析原选择，`validateSubArenas` 校验可玩性与容量。失败时尚未构造会话。
2. `SlotLifecycle.beginLoading` 取得主世界和辅助租约，配置投影可用后执行构造回调。`newSessionResources()` 准备阶段图等资源，`SessionContext` 复制列表，`SessionFactory.create` 创建会话。核实场地、当前 `GameRun`、未关闭状态与双队类型后，依次执行 `activeSession = session`、`session.attach()`。此时 `MatchProtectionTrait` 经 `onAttach` 注册被动保护。
3. 转入 `LOADING` 后，`startGamePreparationAfterPreload()` 先调用 `onLoading()` → `session.open()` → `onOpen()` 注册玩法。此时世界可能仍未挂载。若回调同步结束了本局，不能继续预热。
4. `GamePreload.begin()` 等待 `worldReadiness()`，复核请求、原局和阶段。场地执行挂载及世界需求钩子，再经 `prepareMountedRun()` 调用 `session.worldsReady()`。先 `onWorldsReady()`，再用 `createVenue()` 固定本局几何。`ArenaChunkPreloader` 按 `session.preloadLocations()` 预热，重叠票据引用计数。整批启动还要等共同放行。
5. `prepareAfterPreload()` 显式解除本轮在线选手的托管旁观并关闭飞行，重置选手状态后由 `startGamePreparation()` 转入 `PREPARATION`，调用 `session.prepareArena()`。复核阶段和代次后进入可选介绍。`GamePreparation` 管理规则展示与跳过，实际介绍开始和停止时回调 `onIntroductionStarted()`、`onIntroductionStopped()`。交互教学可委托 `LaserBoxIntroductionSession`、`RiptideIntroductionSession` 或 `FeastLesson`，不另开一局。
6. `startFormalPreparation()` → `session.prepare()` → `flow.prepare(session)` → `prepareBout(0)`。标准路径用 `countdownToBout(index, seconds)` 委托 `startFinalCountdown`，进入 `COUNTDOWN`，转到 `PROGRESS` 后调用 `onProgress(index)`。自定义准备可先选人、布置或传送，再传入自己的开赛回调。准备失败按无成绩中止处理。
7. 首次入场没有完成介绍、没有独立准备时钟或热身时，正数开赛倒计时默认至少 17 秒。剩余 17 至 6 秒仅显示准备计时条，剩余 5 秒时撤下计时条、启动 TGTTOS 起点方块消失并逐秒显示标题。提示音只在最后 3 秒响起，三声音高一致，开赛瞬间再响一声高八度。局内重开沿用玩法时长，龙蛋狂欢后续分局等待龙就绪后倒计时 15 秒。

### 先传送后设模式

`GamePreparation.startIntroduction()` 先 `teleportIntroductionParticipants`，再 `introduce()`。`ParticipantRecovery.beforeStart()` 在落点传送后执行 `applyMode()`。`WorkerPlayerRecovery` 在成功抵达和连接复核后应用角色。避免玩家离开大厅时由 WorldGuard 区域退出逻辑覆盖教学模式。

`SpectatorManager.protectViewerMode()` 在 `PREPARATION` 保护受管介绍旁观。交互教学也执行同一顺序。`LaserBoxIntroductionSession` 允许多个双队场地同时进入，事件和冷却按本对隔离，出生占位跨对共享。见[教学准入](06-game-integration.md#交互教学的并发准入)。

### 局内分局

`finishBout()` 交给当前 `BoutFlow`。单局和普通双队对局在进行阶段直接结算。`MultiBoutMatchFlow` 校验当前会话、`PROGRESS` 和防重入标记，满足终局条件时默认 `settle()`，躲避箭先展示胜分。未结束时先递增索引，按构造策略推进。

- 躲避箭、硫方足球调用 `intermission()` 进入 `STOPPING`，仍属原局才 `prepareBout(nextIndex)`，由玩法安排下一次倒计时。固定间隔构造方式则执行重置回调后调用 `countdownToBout`。
- 激流勇进直接在 `PROGRESS` 内调用 `prepareBout(nextIndex)` 继续赛段，沿用同一时钟。两条路径都保留原会话，不重复准入或发布本局结束事件。

`GameRun.hasStarted()` 表示本局是否曾进入 `PROGRESS`。局内回到倒计时不会清掉这项事实。判断紧急停赛是否需要结算时应使用它。

## 时钟和延迟动作

`GameRun` 持有 `RoundClock` 与 `RoundTasks`。任务绑定局、代次和阶段。即便再次进入同名阶段也不能恢复旧任务。一次性动作在调用前注销，周期任务抛错时注销。跨阶段复活由 `ParticipantCallbacks` 核对原连接、名册和代次，最终开局倒计时由 `GamePreparation` 持有。

| 场景 | 清理和重入边界 |
| --- | --- |
| 准备和倒计时 | 龙蛋狂欢等待末影龙生成、激光方盒教学和硫方足球热身归准备阶段。足球进球展示和重开仍扣常规时间，点球阶段撤销旧开球任务。跑酷追击选人立即显示 20 秒，满时再推进 |
| 死亡与补给 | `DragonRespawns` 每次死亡递增 5 秒，最高 30 秒，离线继续计时。重连复用原截止时间，水晶奖励延迟确认时复查资格。`LaserBoxSupplies` 同步回收掉落物、展示、刷新点与补给池 |
| 进行与赛后 | Bingo 保护期和换题、斗战方框羊毛判定、追击描边及周期扫描随阶段撤销。躲避箭固定开场名册，分开回收平台、颜色和胜利特效，重开与冠军展示按各自阶段登记 |
| 离场 | `CountdownBlockDisappearance.releaseViewer` 恢复该玩家的方块视图。回大厅和 Worker 释放角色时调用 `MovementAuthority.clear`，退出与卸载清除余下豁免 |

- 普通正式赛首轮并行等待 `RoundPresentation` 的 10 秒倒计时和计分登记，两个条件都满足才开局。后续轮并行等待默认 5 秒的轮间倒计时和 `prepareNextRound()`。每个游戏有自己的展示。登记失败、准备失败或请求被替换时，禁止继续开局。
- `ServerTickClock` 按 20 tick 折算 1 游戏秒。Paper 读取服务器 tick，Folia Worker 的跨区域计时共用全局调度任务。圈速、冷却、方块判定和临时效果恢复都跟随游戏时间。帧预算、网络超时和租约继续使用实际时间。
- 玩法时钟使用 `roundClock().start(seconds, display, end)`，只能在准备或进行阶段启动。立刻展示初值，之后每 20 tick 减一。初始展示可能结束当前局，零秒可能直接到期，旧时钟也可能被替换。只有返回 `true` 才继续挂接依赖该时钟的任务。`getTimer()` 读取剩余时间，取消后保留结算需要的读数。
- 进行阶段的周期和延迟任务使用 `eachGameTick`、`laterInGame`。其他阶段或自定义周期使用 `roundTasks().later`、`roundTasks().repeat`，传入允许执行的阶段。阶段发生变化就撤销旧任务。需要提前结束一项任务时保留其 `Handle`。跨阶段的复活与重连交给 `ParticipantRecovery`。
- 异步工作开始前在正确线程捕获不可变数据、请求身份与 `currentRunGuard()`。完成时切回目标线程，先确认插件有效、请求仍是最新、局次及阶段仍匹配。涉及玩家还需确认原连接、场地归属、角色和游戏资格。仅在完成回调才检查已经提交的传送太晚，真正发起传送前也要检查。
- 回调可能同步完成并重入，例如介绍停止后开始下一段，初始展示结束本局，实体生成事件重新创建预览。调用外部方法后，在继续注册、取消、写状态或发布结果前再验一次。只允许当前请求清理自己的句柄。
- Paper 的世界与玩家变更回到服务器线程。Folia 在目标实体线程捕获位置，查看者实体线程处理显隐和数据包。拒绝调度、实体退休和插件关闭也必须结束原请求。禁止 tick 线程等待网络、数据库或未来的 tick。合并多人状态更新，避免每个参与者变化都触发多次全服两两扫描。

## 移动路由与高频任务

`ScopedEventRouter` 在场地激活时绑定 `GameRun`，按 `ActorPresenceRegistry` 的 UUID 索引 O(1) 定位玩家所属场次。无玩家的事件只遍历对应世界的活动绑定。每次分发核对当前局和绑定，等待、重置和释放时解绑。

- `GameManagerHandler.onLobbyFall` 在 `LOWEST` 处理轮间暂留和大厅防坠。玩法通过 `EventScope.onMove` 按优先级订阅，过滤无目标或纯视角变动。`ScopedEventRouter` 对每种事件和优先级只注册一次，按局分发。每个处理器执行前复查作用域和当前绑定，主动玩法另查玩家资格。淘汰后仍保留 `MatchProtectionTrait` 的被动保护。阶段专属回调用 `phaseEvents(stage)`，离开阶段即关闭。
- 先按本局、世界、阶段和资格排除无关事件。仅依赖方块变化时先比较方块坐标。竞速过线等连续运动保留必要的路径检测，不能按方块粗略去重。每 tick 的工作只遍历相关参与者，避免重复排队同一个延迟动作，局次切换清除去重状态。
- 可复用的配方、键和不可变展示模板按所属配置周期缓存。物品和可变位置按需复制。排行榜定期刷新复用一份积分快照，禁止按队、成员或玩家循环访问数据库。`AsyncChatEvent`、异步预登录和各级异步回调只读取安全快照或并发结构。沿 `thenApply`、`thenCompose`、`whenComplete` 逐段确认实际执行线程。
- 当前空岛边界通过 `SkyIslandBorder` 在服务器线程向玩家发送粒子。`TNTRunFloorTracker` 在服务器 tick 上用 `TNTRunBlockProbe` 检查已加载区块，不加载新区块。`TNTRunRain` 每批只保留一个异步采样任务和一个主线程跟踪任务。采样只读坐标与边界快照，主线程复核场地、代次与批次后生成实体，换批释放旧实体。改动上述热点的线程分工或频率前，按 64 人多轮或等规模正式赛负载比较每 tick 耗时、任务积压和玩法正确性。不能用小场景推断满员性能。

## 登录和比赛恢复

`PlayerListener` 消费与连接匹配的一次性预登录结果。正式玩家先由 `PlayerManager.acceptIdentity` 接受身份，随后进入 `GameManager.initializeOnlinePlayer(Player)`。测试 Bot 需先等 AuthMe 确认，再准备临时身份。缺失预登录、过期、撤销、被新连接替换或缓存冲突时都不能恢复比赛。插件启动恢复已在线玩家也使用同一个 `Player` 入口。

1. `GameManagerHandler` 按轮间保留、外部旁观、参赛归属、大厅的顺序分发。原版旁观模式沿用自己的返回策略。
2. `ArenaSlot.handlePlayerJoin(Player)` 与 `handleSpectatorJoin(Player)` 接收已准入的当前连接。不要让独立的 Bukkit 玩家加入监听器触发比赛恢复或跨服转移，也不要为重连构造合成事件。配方和延迟恢复仍要核对所在场地。
3. 处理退出时，旧连接不能撤销同一 UUID 的后续预登录。异步回调要验证插件、监听器、当前连接和本次比赛归属。临时席位的认证和转服约束见 [Bingo 受管会话](10-bingo-development.md#受管会话与正式轮次)。

### 死亡和断开同刻发生

| 时点 | 必须完成的状态变更 |
| --- | --- |
| `PlayerDeathEvent` 返回前 | 提交一次死亡、淘汰或冷却截止点。延迟回调只负责后续恢复 |
| 退出清理 | 保存合法回场依据，排除尸体坐标。显隐网关最后按旧连接退休 |
| Core 登录或 Worker 到达 | `GameManagerHandler.initializeOnlinePlayer`、`ParticipantRecovery` 和 Worker 到达链先检查死亡或零血量，原生重生后复核活体、连接和归属 |
| 仍有本轮 | 按[23 项裁定](11-engineering-constraints-and-standards.md#逐游戏重连表)保留截止点与淘汰。回场时保持隐藏、清速度、传送、装备，最后显身 |
| 本轮已释放 | 复核下一轮或其他场地归属。无归属者清理受管状态回厅，保留普通管理员旁观 |

## 参与者与旁观

`ParticipantRecovery` 管理介绍、掉线重连、死亡复活、结算等待和退场。`GameAudience` 确定消息受众，`GameTimerBar` 根据当前连接持有计时条。掉线时保留玩法允许的名册和回场信息。主动永久脱离多队实例通过 `removeRuntimePlayers`，特有进度与视觉资源在 `onRuntimePlayerRemoved` 释放，再按剩余名册检查完赛。不要让掉线等价于主动退场。

游戏旁观者在服务端为真实 Spectator，对自身与其他客户端呈现 Adventure。普通参赛者看不到观众实体，观众可看见互相及隐身选手。Tab 保留全部在线资料，实际离线及时移除。原版旁观模式不自动加入游戏观赛会话。检查玩法行为用 `isGameplayParticipant`，判断是否观众使用统一身份入口。玩家存活、持有某个物品、客户端模式或有队伍都不能单独证明资格。

实体显隐沿用 `PlayerVisibilityManager` 和每个玩法的正常玩家策略。比如跑酷和竞速的同图隔离以及激流勇进的可见距离都要保留。重连、转旁观、轮间交接、回场和退出时双向重算。大厅恢复前再次确认玩家未进入其他比赛、轮间等待或观赛。完整约束与测试矩阵见[旁观、实体显隐与 Tab](03-spectator-visibility-contract.md)。

## 结算、交接和恢复

`GameRun.result()` 和 `GameRun.restoration()` 提供两个不同时间点的完成信号，迟到的订阅者也能读到。前者证明本次准入已有唯一终态，后者才表示名册释放和场地恢复执行完毕。需要复用场地时还要确认恢复结果为 `true`。场地当前的 `WAITING` 不能替旧局证明恢复成功。

| 结果 | 普通正式赛如何处理 |
| --- | --- |
| `FINISHED` | 仅接收仍属当前局的结果，记录完赛副本及配对胜负 |
| `WITHDRAWN` | 已接受但开赛前撤回，跳过计分及平局记录，等原局恢复，恢复失败视为本轮失败 |
| `ABORTED` | 不推进该轮，释放本次赛程的剩余资源 |
| `FAILED` | 拒绝推进，保留原因并执行清理 |

1. `MatchSession.settle()` 排除过期、重入和已在结算的请求。`beforeSettlement()` 在活跃状态下完成计分，复核后调用 `slot.settle(this, result(), this::publishResult)`。这里先构造结果事件。`GameSettlement.begin` 进入 `END` 并撤销参赛回调，场地再调用 `onSettlementStarted()` 和 `settleLocalGame`。
2. `GameSettlement.submit` 封存 `RunScores`。需要写分且非决赛时进入 `JOURNALING`，等待整批积分 WAL 的 `FileChannel.force(true)` 完成 fsync。拒绝则标记 `FAILED` 并释放。确认后回到服务器线程复核原局、代次和阶段。无需持久化的局直接进入展示，远程 Bingo 走已持久化的结果路径。允许公布时先执行 `publishResult()`，再核对归属并派发 `SingleGameEndEvent`（队伍列表快照）或 `TeamGameEndEvent`（左右队）。两者通过 `getArenaSlot()` 返回场地。正常完成才报告 `FINISHED`，数据库提交另行确认。
3. `RoundSchedule` 以 `GameRun` 为键收齐本批准入。批次确认结束后才能推进，空批、重复、迟到或失效的登记均不能冒充成功。配对胜负由 `PairedSchedule` 从各副本结果汇总。正式赛以外的测试轮有自己的失败策略，任一副本失败、中止或撤回都终止整轮。
4. `EventRoundSettlement` 持有原局和代次。普通正式赛每轮展示 200 tick，包括激流勇进。逐一释放并等待全部副本恢复完成。任一失败或原局被替换，都不能推进。`RoundSchedule` 再核对赛程代次，进入下一轮或结束。同步抛错不能让其他副本无人清理。
5. 展示期间淘汰选手保留托管旁观，幸存者以冒险模式飞行。轮间本地选手统一进入托管旁观，可在原世界自由移动。同世界且未低于最低高度时留在原位，跨世界重连或坠入虚空时才返回等待点。下一轮入场直接传送到介绍点或比赛出生点。远端 Bingo 继续由 Worker 路由。`ParticipantRegistry` 管理暂留与下一轮交接。结算中重连不能提前送回大厅。霜冻轮间清理临时实体和运行状态，空岛两项恢复地形快照。禁止轮间卸载仍有选手的世界。整场结束或中止时释放暂留、路由、时钟、计划与登记。
### 展示结束与会话释放

1. 展示结束后 `GameSettlement.release` 进入 `RELEASING`，关闭展示任务，调用 `onPostGameSettlement(nextEventRound)`。这时仍可读取名册。`releaseRun` 随后释放或交接参与者，进入 `resetGame()`。
2. 先解绑事件、使玩家回调失效、恢复默认选区并取消介绍与倒计时。已越过世界就绪阶段才由 `ArenaSlot.resetArea()` 调用 `session.resetArena()`。仍在等待挂载时跳过地形清理。无论重置是否抛错，都在 `finally` 清理计时条并调用 `releaseSession()`。
3. `releaseSession()` 保存旧会话，依次执行 `activeSession = null`、`detachGraph()`、`previous.close()`。已脱离场地的会话经 `ResourceCleanup` 依次执行 `events::close`、`phases::dispose`、`clock::cancel`、`timerBar::clear`、`onClose()`。重复关闭无效。直接对仍属当前局的会话调用 `close()` 会请求中止和重置。释放后不得由菜单、任务或缓存继续持有旧会话。
4. `GameMapLifecycle` 跟踪地图恢复操作，可能在重置时就已发起。`finishRelease` 换入空闲 `GameRun`，恢复操作完成后只释放仍匹配的世界租约。实际卸载受其他租约和跨轮保留约束。以原 `GameRun.restoration()` 判断恢复成功，不能用会话已关闭推断世界已卸载。失败重试只针对该次释放留下的空闲局，禁止重置后来启动的会话。

## 停赛与撤销

精确结束一局用 `/cc game stop <游戏> <地图> <实例> --confirm`。本地实例取从 1 开始的副本号，远程实例取比赛 UUID 的前八个字符。只接受一个仍可停止的匹配目标。实例内分区没有独立的停止入口。

`GameManager.stopGameInstance` 回到服务器线程复核目标和原局。尚未开赛用 `withdrawBeforeStart()` 无分撤回。曾进入 `PROGRESS` 时调用玩法的 `endGame()`，即使当前又回到局内倒计时也保留结算和结束事件。`endGameFinally()` 留给紧急清理。远端只停止目标比赛并等待结果。精确结束不直接取消整个赛程，后续推进由相应赛程按局次结果决定。

| 入口或故障 | 执行动作 | 验证点 |
| --- | --- | --- |
| 开局前取消或准备失败 | 释放本次占用、票据、选择与预置模式 | 无新成绩，旧准备完成后不能开赛 |
| 正式赛紧急停止 | `FormalArenas.stop()` 对已开赛的局走结束结算，尚未开赛的局中止并恢复 | 同图手动与日常局仍运行，返回成功受理后继续观察异步恢复 |
| 轮次失败或撤销要求中止 | `FormalArenas.abort()` 阻止后续结算 | 不继续下一轮，已提交的历史分须通过正式撤销处理 |
| `event undo --confirm` | `EventUndo` 查询最近登记，切回主线程停止目标局，释放成功后才允许数据库撤销 | 目标项目、状态行和计分 UUID 一起匹配，提交完成后反馈 |
| 赛程重置或导入 | 由 `ScheduleManager` 排斥冲突中的变更、撤销与开赛 | 清楚地区分重置登记、同届换人、跨届导入与撤销 |
| 热重载或禁用 | 先让旧代次失效，再结束原请求，等待本地恢复及远端停止 | 旧完成回调不重新发布对象、重新注册监听器或清除新局 |

停止前先捕获目标局，再撤销赛程归属。执行每项释放时重新核对当前局、游戏类型、正式模式及阶段。`GameHotReload` 按配置对象身份去重，不提前重读与活动副本共享的配置，保留编辑器单独加载的禁用游戏。重叠重载请求拒绝。卸载终止等待中的请求，但底层恢复仍要有明确收尾。加载失败先清理部分注册，清理也失败时保留可追踪的注册关系并报告两项错误。

`EventUndo` 撤销一条正式登记的所有轮次和副本。查询最近登记后在主线程停止目标局，释放失败或授权前卸载时终止。数据库事务锁定并复核游戏、状态行 ID 和 `scoringRunId`，登记尚待确认的积分事务 ID 并使正式分数失效。提交后才确认本地日志。若提交与确认之间中断，重放不能恢复失效分数。

## 热重载与卸载

1. `/cc admin reload --confirm` 由 `AdminReloadSubCommand` 处理。编辑会话活动时拒绝，有测试会话时先等待清理，重叠请求不能同时执行。命令会停止赛程并处理活动场地，应在空闲时使用。配置读取失败时恢复原配置快照，已停止的比赛不会因此自动续赛。
2. `GameManager.hotReload` 根据已加载和新启用的游戏生成增量计划。复用空闲场地、世界和共享路由订阅。已关闭的会话及其事件绑定不复用。允许重读的配置按对象身份只读一次，和活动副本共享时跳过提前重读。不能为应用一个配置键重建全部地图。
3. 活动场地中止并恢复，禁止正常发分或发布完赛事件。等待原场地的恢复与远程停止结果后再卸载停用项目。不能提前取消底层恢复。核对命令反馈的复用、重置、加载、卸载与失败项，不能将配置读取成功等同于全部资源切换完成。
4. 数据库、Redis、远程执行模式、目标 Worker、代理通道，以及王牌竞速和跑路战士的日常并发副本数变化均需按重启提示处理。配置已读到不代表现有连接、代理或实例数量已更新。新增资源配置时明确能否热应用，补充对应的差异检查和测试。
5. 检查每个 listener、循环任务、窗口、连接、消费端、线程池和缓存的创建、正常结束、退出、重载与卸载路径。注册必须幂等，替换前解除原注册，注册失败须报告。旧窗口关闭只释放该窗口的回调，断线、关闭和停用后不得继续强引用原玩家。重复重载后检查单次事件只处理一次，卸载后不再收到回调。

## 调试次序

1. 从日志确认游戏、注册名、物理副本、运行模式、轮号和赛程代次。计分问题再加登记 UUID，重连问题再看当次连接。诊断记录不包含访问凭据或玩家会话令牌。
2. 依次核对计划是否受理、场地是否实际准入、当前局是否仍有效、是否收到终态、恢复是否成功。分别记录结算确认、缓存发布和数据库提交。
3. 重现时保留一个无关副本或队伍，证明失败隔离。让旧请求晚于新局完成，检查新局名册、计时、世界、显隐和成绩都未被改写。
4. 涉及服务端发包、反射或 Folia 线程时在对应版本上原生验证。对照[比赛回归](../05-validation/06-lifecycle-regression.md)与[旁观验证](../05-validation/02-spectator-visibility-validation.md)记录证据范围。

## 远程执行的附加条件

以下约束适用于跨进程交接。Bingo 和速通猎人共享 `RemoteWorldManager`，按 Worker 与游戏槽分别准入、跟踪和恢复。一场交还期间另一槽可继续游戏。消息格式与运维流程见[跨服架构](../01-getting-started/02-world-remote-architecture.md)。更改共享行为时同时核对 Core、Worker、平台模块和两端默认资源。

### 计分与有序消息

远程 Bingo 在异步创建数据库记录前登记本场唯一运行对象。清单与 `PREPARE` 按序进入目标 Worker 命令流。只有确定尚未发出准备的预留可以直接取消。已发准备须等待对应场次交还。Core 按命名空间维护一份事件订阅，核对来源、所有者、场次、代次和序号。

Worker 为同一场次和代次的事件按序写盘。临时写入失败保留原事件 ID 与序号，最多重试四次。持续失败时停止该场并记录失败序号，其他场次可继续。所有模式预留最后一条释放事件后停止接收新事件，等待此前事件落盘。`RemoteWorldInbox` 将已应用动作和 SQL 确认分开重试，不能为补一次确认重复执行玩法。

本地 `BingoRound`、Worker 与 Core 重放统一使用 `BingoScoringEngine`。本地直接使用回合计划。`BingoTeamAdapter` 将日常负编号映射成本局计分 ID。冻结名册、逻辑格和完成 tick 决定奖励，首支达成规则的队伍进入结果及摘要。没有显式胜者时保留原摘要格式。卡片、战绩和排名不得各自推选胜者。远端 `SETTLING` 核对摘要和最后完成序号，等待同一批预写确认，心跳监控只作用于倒计时和比赛中。详见[Bingo 计分与战绩](10-bingo-development.md#计分与战绩)。

### 到场、准备和传送

收到 `READY` 即进入 `ROUTING` 并开始等待必到者。两端共用 `MatchManifest.requiresArrival`。日常局先把移除指令写入有序命令流，再确认剩余席位。转服请求成功不能代替实际到场。`WorkerArrivals` 核对会话、角色和连接，在本次放置成功后登记到场。`WorkerPlayerRecovery` 管理离线位置、复活与重连，角色释放时一并清理。`WorkerMatchClock` 持有比赛计时、PVP 保护期、换题任务和倒计时条。已排队的回调也要复查当前局和阶段。结果展示期间保持旁观身份和保护，禁止继续计分。普通场次在展示结束后释放名单，正式赛等 Core 发出接续或退场指令。详见[Worker 会话](10-bingo-development.md#会话与实体线程)。

Worker 的规则介绍、准备时钟、分散接续和最终倒计时由 `WorkerPreparation` 持有当前请求及待执行任务，`WorkerPreparationEffects` 适配平台调度、消息与玩家操作。`WorkerMatchSession` 协调比赛状态和恢复，`WorkerRoster` 保存本次准入的角色快照，`WorkerArrivals` 跟踪已到场玩家。阶段切换、终止及关闭使旧全局和实体回调失效，实体线程执行前复查当前连接及角色快照。分散传送在实体线程提交前复查原准备请求，不能仅在完成后验证。

`WorkerTravel` 管理传送菜单与候选名单，`WorkerSpectatorTeleports` 按原始连接和角色快照管理每次观众传送。`WorkerBoard.finish` 冻结赛果，`WorkerMatchSession` 确认终态后通过 `WorkerEvents` 分配序号并按序入队。计分、卡片与侧栏共用冻结结果。游戏介绍和远端 Bingo 的介绍快照见[游戏介绍](06-game-integration.md#游戏介绍的统一格式)。

`WorkerManifestValidation` 校验开局快照，`WorkerWorldController` 负责维度、世界边界与各阶段的世界规则。`WorkerTeamProjection` 在每个查看者的实体线程上通过 PacketEvents 发送本局队伍，重连重新发送，成员离开和结束时撤回。Folia 26.3 不支持写入主计分板队伍。队聊在发送前及收件时复查当前名册，不能依赖客户端的队色。

### 进度与展示

`WorkerProgress` 在实体线程采集并验证当前连接、角色快照、原生模式及题面。共享事件计数的修改与换题共用会话锁，完成记录和对应消息在结算前按序登记。延迟打开地图或指南针时复查原场次、阶段和玩家身份。`WorkerCards` 负责卡片绑定、拾取资格和查看范围。

`BingoRound.LayoutProgress` 和 Worker 的题面状态按换题重建，计分事件累计数仍归整场所有。两端都用 `BingoBlockActions` 按玩家和世界记录短期方块交互，退出时清除对应记录。刷子完成条件需要同一方块的掉落。篝火的下一刻检查必须绑定原场次和题面。

Worker 卡片地图视图、物品绑定与发放由 `WorkerCards` 持有。创建队伍卡、旁观汇总卡和差异个人卡时，全部成功后才发布，失败卸下本次渲染器，重试不能跳过缺失视图。`WorkerSidebar` 组合查看者专属的不可变侧栏帧，并沿用平台 `SharedSidebar` 发包。两者只消费 manifest 和比赛结果。角色资格、任务完成事实、卡片菜单选择和实体调度仍由会话拥有，不另存计分或旁观状态。各展示模板按自己的版本与空值规则读取。题面在 PREPARE 解析完整快照，不回退到猜测的物品名。

### 回服与释放

`WorkerDeparture` 负责清理、回程和交接。`WorkerRelease` 统一管理所有模式的单次释放、失败重试和固定事件身份。先清理，再等待对应人员真正离开。`RemoteWorldLobby` 在 Core 登录入口就绪后续期。`WorkerReturnRouter` 批量核对短期就绪信号和当前连接，旧请求不能将新席位转走。

`WorkerRoundHandoff` 只接续同一赛程的相邻轮。双方任一匹配的中止命令均可打断交接。前任交还凭据记录后继场次和代次。保留下一轮仍有资格的人，清理失败则走完整退场。轮间的独占不能被无关开局抢走。

`WorkerMatchJournal` 在改动世界前保存占用。重启先重放待发事件，再处理遗留占用。正常换代由同一进程确认该槽三个新维度与旧 UUID 集合无交集，开发复用必须前后配置均明确允许。正式运行、测试和中止均核对真实 `RELEASED`。`FINISHED` 或 `ABORTED` 只说明比赛终态。恢复与验收见[交还规则](10-bingo-development.md#远端提交与资源交还)和[故障矩阵](../05-validation/07-bingo-regression.md#故障矩阵)。
