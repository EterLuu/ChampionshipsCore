# 比赛生命周期、阶段任务与并发准则

本页梳理一场比赛从开局受理、阶段推进、结算释放到停赛回滚和热重载的完整状态机与对象所有权，帮助排查卡轮次、迟到回调串局和资源泄漏。游戏注册与架构矩阵见 [游戏接入指南](06-game-integration.md#游戏接入表)，持久化与积分 WAL 见 [数据一致性与交付](08-data-and-delivery.md)。

## 核心对象与状态所有权

| 对象 | 持有内容 |
| --- | --- |
| `GameManager` | 全部游戏管理器、共享服务、参赛归属和旁观入口 |
| `ArenaSlotManager<C, S>` | 单个游戏的注册地图及常驻物理副本 |
| `ScheduleManager`、`RoundSchedule`、`PairedSchedule` | 正式赛程、决赛请求、计分登记、轮次推进和配对对手记录 |
| `EventStartSelection`（`EventRoster` + `RoundMap`） | 正式赛的队伍顺序、成员快照、每轮地图副本和原始分区选择 |
| `GameAdmission`、`ParticipantRegistry` | 队伍和场次准入凭据、名册与轮间暂留快照 |
| `ActorPresenceRegistry` | 每个 UUID 当前唯一角色与归属（大厅、排队、编辑、轮间暂留、参赛、旁观） |
| `ArenaSlot<C>`、`SlotLifecycle` | 常驻副本的物理身份、配置投影、世界租约、阶段与 `activeSession` |
| `SessionContext<C>`、`MatchSession<C>` | 单局准入输入、名册、`VenueLayout`、`BoutFlow`、进度和侧栏委托 |
| `ScopedEventRouter`、`EventScope` | 共享 Bukkit 订阅与单局/单阶段事件作用域（自动挂载 `MatchProtectionTrait`） |
| `GameRun` | 单次准入身份、时钟、阶段任务、成绩、`GameSettlement`、唯一终态和恢复信号 |
| `RemoteBingoSlot` / `DailySession` / `TestSessionManager` | 远程执行、自由游玩和测试会话的独立状态机 |
| `SpectatorManager`、`PlayerVisibilityManager` | Core 观赛身份、模式状态和玩家实体显隐 |

同一个物理副本会先后承载多局，同名地图也可能被删后重建。跨 tick 或异步任务必须持有原 `GameRun` 或请求代次，执行前重新核对身份；只凭地图名或 UUID 找人容易误伤新局或新连接。

## 角色快照与运行模式

玩家角色统一从 `GameManager.presence().presenceOf(id)` 获取不可变快照：空闲为 `LOBBY_IDLE`，排队与编辑分别为 `DAILY_QUEUED`、`EDITOR`；参赛者从 `COMPETITOR_ALIVE` 转 `COMPETITOR_SPECTATING` 时保留场地和 [离场原因](03-spectator-visibility-contract.md#离场原因)；外部观众为 `EXTERNAL_SPECTATOR`；轮间留场选手为 `HELD_INTERMISSION`（此时 `activeMatchOf` 返回空，由 `SpectatorManager` 维持旁观保护）。

运行模式通过 `GameExecutionContext` 将流程和结算解耦（调用方查 `flow()`、`settlement()`、`writesSettlement()`，不要靠有没有队伍或大厅模式猜归属）：

| `GameRunMode` | 适用入口 | 结算与隔离规则 |
| --- | --- | --- |
| `GAME` | `/cc game start` | 局内算分和展示，不写正式总榜 |
| `EVENT` | `/cc event start` 与决赛 | 普通正式局按计分登记落库；决赛走专属裁定 |
| `DAILY` | `/cc play` | 临时队伍和独立日常战绩，不写正式总榜 |
| `TEST` / `TEST_EVENT` | `/cc game test` | 隔离测试计分，不接管正式赛程或名册 |

正式赛每次启动生成独立 `ownerSessionId` 和计分登记 `scoringRunId`，`ScheduleManager.Registration` 将启动与异步计分登记绑定，跨轮记录（如激光选枪、追击额度）通过 `roundHistory` 关联当前登记。

## 普通正式赛主流程

```mermaid
flowchart TD
    A[锁定名册与场地] --> B[首轮倒计时与计分登记均完成]
    B --> C[ArenaSlot.tryStartGame]
    C --> D[SubArenaSupport.resolve 与 validateSubArenas]
    D --> E[beginLoading 申请租约并投影配置]
    E --> F[SessionContext 创建 MatchSession 并 attach 被动保护]
    F --> G[LOADING → open → 世界就绪 → createVenue → 预热落点]
    G --> H[PREPARATION → prepareArena → 可选规则介绍]
    H --> I[prepare → flow.prepare → prepareBout 0]
    I --> J[COUNTDOWN → PROGRESS]
    J --> K{finishBout 是否终局}
    K -->|分局重开| L[STOPPING → prepareBout 下一局]
    L --> J
    K -->|连续赛段| M[保持 PROGRESS 准备下一段]
    M --> K
    K -->|是| N[settle → END → 封存积分并等 WAL 确认]
    N --> O[publishResult → 展示 200 tick → 交接名册]
    O --> P[resetArena → releaseSession → 等全副本 restoration 成功]
    P --> Q{还有下一轮}
    Q -->|是| R[轮间倒计时与轮前准备均完成]
    R --> C
    Q -->|否| S[结束赛程并释放轮间暂留]
```

## 准入与批次开局

1. `GameStartArguments` 和 `GameStartService` 解析地图、队伍和 `--arena`，拒绝重复队、成员重叠、空队与忙碌队；`GameStartRules` 校验人数与决赛全员在线（仅躲避箭 `--force` 允许双方至少各 1 人在线）。
2. `FormalEventMapResolver` 先滤掉容量不足的图再按赛制展开轮次，`StartTargets` 确认具体物理副本编号（`RoundMap.copies`）与局内分区（`RoundMap.arenas`，按 `SubArenaScalingPolicy` 解析并写入 `SessionContext`）。
3. 普通赛程受理即保护队伍、UUID、地图和副本（用 `hasParticipantAssignment` 判断是否已被占用）；决赛由 `FinaleStart` 拿最新总榜锁定前二并在倒计时结束复核。
4. `GameAdmission.LocalStart` 复查状态后经 `ParticipantRegistry` 登记参赛者；双队多副本由 `PairedGameStart` 整批预热后在主线程一起放行，批次中任意一处失败则全部回滚已占资源。`ScheduleWorlds` 预先挂载多轮消耗型网格并跨轮持有租约。

## 场地阶段

所有阶段切换必须调用 `transitionTo` 并符合 `GameStageEnum.allows`：

| 阶段 | 允许迁移目标 | 职责 |
| --- | --- | --- |
| `WAITING` | `LOADING`、`PREPARATION`、`END` | 空闲（仍需核对发布、编辑、预留和待准备请求） |
| `LOADING` | `PREPARATION`、`END`、`WAITING` | 世界租约、会话打开、几何构建和区块预热 |
| `PREPARATION` | `COUNTDOWN`、`END` | 场地布置、先传后设模式的规则介绍与交互教学 |
| `COUNTDOWN` | `PROGRESS`、`STOPPING`、`END` | 开赛倒计时（首次无介绍默认至少 17 秒，最后 5 秒标题、最后 3 秒提示音）或局内重开倒计时 |
| `PROGRESS` | `COUNTDOWN`、`STOPPING`、`END` | 正式玩法推进、计分和资格校验 |
| `STOPPING` | `COUNTDOWN`、`END` | 多分局间隔（躲避箭、硫方足球经 `intermission()` 重开） |
| `END` | `LOADING`、`WAITING` | 结算封存、展示、释放与地图恢复 |

`GamePreparation.startIntroduction()`、`ParticipantRecovery.beforeStart()` 和 `WorkerPlayerRecovery` 统一严格执行“先传送到目标世界，再应用模式和装备”，`SpectatorManager.protectViewerMode()` 在 `PREPARATION` 保护受管介绍旁观。`GameRun.hasStarted()` 记录本局是否曾进入 `PROGRESS`，用于判断紧急停赛是走结算还是无分撤回。

## 时钟和延迟动作

- **游戏时间基准**：`ServerTickClock` 以 20 tick 为 1 游戏秒（Paper 读主线程 tick，Folia 用全局定时任务），圈速、冷却、方块消失和药水恢复走游戏时间；网络超时与租约用系统时钟。
- **阶段时钟与任务**：`roundClock().start(seconds, display, end)` 只在准备/进行阶段启动（仅返回 `true` 才挂后续任务）；局内任务用 `eachGameTick`、`laterInGame` 或带允许阶段列表的 `roundTasks().later/repeat`，阶段切换自动撤销旧任务；跨阶段复活由 `ParticipantCallbacks` 复核连接、名册和代次。
- **异步安全**：发起异步任务前捕获不可变参数和 `currentRunGuard()`；切回主线程或实体线程后先核对插件有效、请求最新、局次与阶段未变再写状态或发传送，禁止在 tick 线程阻塞等待 Future。

## 移动路由与高频任务

`ScopedEventRouter` 对每种事件类型与优先级只向 Bukkit 注册一次，通过 `ActorPresenceRegistry` 以 O(1) 路由给所属 `GameRun`（`GameManagerHandler.onLobbyFall` 在 `LOWEST` 管大厅与轮间防坠）。

- 玩法通过 `EventScope.onMove` 订阅移动事件（自动跳过无目标和纯视角变动），阶段限定监听用 `phaseEvents(stage)` 随阶段退出关闭。
- 高频路径避免盲目全图扫描或主线程查库：`SkyIslandBorder` 限范围发粒子、`TNTRunFloorTracker` 用 `TNTRunBlockProbe` 只查已加载区块、`TNTRunRain` 每批单异步采样 + 主线程校验生成；排行榜刷新复用整份积分快照。

## 登录和比赛恢复

`PlayerListener` 消费与当前连接匹配的 `PendingLogins` 一次性记录，正式玩家经 `PlayerManager.acceptIdentity` 进入 `GameManager.initializeOnlinePlayer(Player)`，再由 `GameManagerHandler` 按“轮间保留 → 外部旁观 → 参赛归属 → 大厅”顺序分发。测试 Bot 需等 AuthBridge 确认 AuthMe 登录后才恢复比赛。

死亡与断线同刻处理：

- `PlayerDeathEvent` 返回前同步记账淘汰或复活截止点，绝不保存尸体坐标。
- Core 和 Worker 重连入口均先检查 `player.isDead() || player.getHealth() <= 0`，完成原生重生后再按 [逐游戏重连表](11-engineering-constraints-and-standards.md#逐游戏重连表) 恢复；本轮已释放则清受管状态回厅（保留原版手动管理员旁观）。
- 主动永久退赛走 `removeRuntimePlayers` 和 `onRuntimePlayerRemoved`，与普通断线分开。

## 结算、展示结束与会话释放

`GameRun.result()` 标志本局进入唯一终态（`FINISHED`、`WITHDRAWN`、`ABORTED`、`FAILED`），`GameRun.restoration()` 标志名册释放和地图恢复真正完成——场地复用和跨轮推进必须等待 `restoration()` 返回 `true`，不能只看阶段是否回到 `WAITING`。

结算与释放顺序：

1. `MatchSession.settle()` 调 `beforeSettlement()` 后进入 `GameSettlement.begin`（切 `END`）和 `GameSettlement.submit`（封存 `RunScores`；需写正式分时进入 `JOURNALING` 等待积分 WAL 完成 `FileChannel.force(true)`）。
2. 确认落盘后回主线程调用 `publishResult()` 并派发 `SingleGameEndEvent` 或 `TeamGameEndEvent`（经 `getArenaSlot()` 取场地）。普通正式赛由 `EventRoundSettlement` 展示 200 tick 后才释放。
3. 展示结束后 `GameSettlement.release` 进入 `RELEASING` → 调 `onPostGameSettlement(nextEventRound)` → 交接轮间暂留或释放玩家 → 执行 `resetGame()`。
4. `resetGame()` 先解绑事件、作废回调和倒计时，若已越过世界就绪则调 `session.resetArena()`；随后在 `finally` 中清计时条并调用 `releaseSession()`（置空 `activeSession` → `detachGraph()` → `ResourceCleanup` 依次关 `events`、`phases`、`clock`、`timerBar` 和 `onClose()`）。
5. `GameMapLifecycle` 完成后 `finishRelease` 换入新的空闲 `GameRun` 并只释放仍匹配的世界租约。

## 停赛与撤销

- `/cc game stop <游戏> <地图> <实例> --confirm` 由 `GameManager.stopGameInstance` 精确停止目标实例：尚未开赛调 `withdrawBeforeStart()` 无分撤回；曾进入 `PROGRESS` 调 `endGame()` 正常结算。
- `/cc event stop <游戏>` 走 `FormalArenas.stop()`，只停本次正式赛，不影响同图手动局或日常局；轮次失败或撤销要求中止时走 `FormalArenas.abort()` 阻止后续结算。
- `/cc event undo --confirm` 由 `EventUndo` 查询最近一条正式登记，先在主线程停局并等释放确认，再在数据库事务内按游戏、状态行 ID 和 `scoringRunId` 锁定撤销，最后确认清理本地待写 WAL。

## 热重载与卸载

`/cc admin reload --confirm` 由 `AdminReloadSubCommand` 处理：有编辑会话时拒绝，有测试会话时先等清理，重叠重载拒绝；配置解析失败保留原快照。`GameManager.hotReload` 按增量计划复用空闲场地和世界、中止活动场地并等恢复和远程停止完成后卸载停用游戏。注意数据库、Redis、远端执行模式、目标 Worker、代理通道以及王牌竞速/跑路战士的日常并发副本数变更必须重启生效。插件卸载时取消全部循环任务、注销监听器并清空玩家强引用。

## 远程执行的生命周期补充

Bingo 和速通猎人共用 `RemoteWorldManager` 按 Worker 和槽位独立管理，细节见 [跨服架构](../01-getting-started/02-world-remote-architecture.md) 和 [Bingo 开发准则](10-bingo-development.md)：

- **有序事件与重放**：Worker 按场次代次把事件先写本地 outbox 再投递，Core 的 `RemoteWorldInbox` 分开重试已应用动作和 SQL 确认；`BingoScoringEngine` 统一两端和重放计分。
- **Worker 内部职责**：`WorkerManifestValidation` 校验清单、`WorkerWorldController` 管维度规则、`WorkerPreparation` / `WorkerPreparationEffects` 管准备与散布、`WorkerArrivals` / `WorkerPlayerRecovery` 管到场与复活、`WorkerMatchClock` 管计时与换题、`WorkerProgress` / `WorkerCards` / `WorkerSidebar` 管判题与展示、`WorkerTeamProjection` 用 PacketEvents 发队色（Folia 不写主计分板队伍）、`WorkerTravel` / `WorkerSpectatorTeleports` 管观赛传送。
- **退场、交接与交还**：`WorkerDeparture` 与 `WorkerRelease` 等待玩家真正离服并验证新三维度后才发 `RELEASED`；`WorkerReturnRouter` 核对 `RemoteWorldLobby` 回程心跳；`WorkerRoundHandoff` 负责正式赛相邻轮交接；`WorkerMatchJournal` 保障重启重放 outbox 和恢复占用。
