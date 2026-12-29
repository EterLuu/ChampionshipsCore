# Bingo 共享引擎与 Folia Worker 开发准则

本页面向维护 Bingo 玩法、扩展题库和奇遇、以及排查 Core 与 Folia Worker 跨服同步的开发者。跨服部署见 [worker 跨服架构](../01-getting-started/02-world-remote-architecture.md)，回归步骤见 [Bingo 回归与排障](../05-validation/07-bingo-regression.md)，世界换代见 [World Worker 说明](../../world/world-worker/README.md#世界重置接入)。

## 代码入口速查

| 改动内容 | 核心实现位置 | 需同步核对 |
| --- | --- | --- |
| 卡池、难度与抽题 | Core `games/bingo/task/pool`、`TaskGenerator`、`BingoRoundPlan` | 运营卡池、开局装备排除、投票、差异卡和换题 |
| 模式或奇遇 | `shared/common` 的 `BingoMode`、`BingoRemix`、`BingoVariantRules` 与 `world/bingo-rules` 的 `BingoBoard` | 开局请求、两端执行、文案、判胜、重放与战绩 |
| 新观察条件 | `shared/platform-bukkit` 的 `bingo` 包、Core `BingoRound`、Worker `WorkerObjectives` / `WorkerProgress` | 题目 ID、资格、线程、基线与换题重置 |
| 准备、散布与回场 | `BingoConfig.startRules`、`BingoSession`、`BingoArrivals`、`WorkerPreparation`、`WorkerArrivals` | `BingoStartRules`、重连、迟到回调与超时 |
| 卡片地图与菜单 | `BingoTaskSpecMapper`、`FrozenBingoTaskText`、`WorkerTaskDisplay`、`BingoCardPainter`、`BingoCardMenu` | 3/4/5 尺寸、选手与观众、原版图标与数量 |
| 计分与排名 | `BingoScoringEngine`、`BingoResult` | `RemoteBingoScoring`、`DailyStatsManager`、积分 WAL 与两端展示 |
| 跨服协议与恢复 | Core `games/world/execution`、`games/world/bingo`、`games/bingo/execution`，Worker `WorkerCommands`、`WorkerMatchRegistry` | 协议编解码、Redis、数据库、Worker 磁盘凭据 |

`games/bingo/` 根包只留 `BingoManager`，数据库操作在 Core `database/`，纯规则在 `world/bingo-rules`，共享 Bukkit 逻辑在 `shared/platform-bukkit`。Worker 不读取 Core 的数据库、卡池或配置文件。

## 开局和配置边界

Core 通过 `config.yml` 的 `world-games.bingo.execution-mode`（`WorldExecutionMode`）选择 `LOCAL` 或 `REMOTE`，两者的执行入口和生命周期隔离清晰：

| 模式 | Core 侧对象 | 事件、展示与释放 |
| --- | --- | --- |
| `LOCAL` | `BingoManager` 注册 `BingoSlot`（`BingoVenue` 管三维度），每次准入建 `BingoSession` | `onOpen()` 经 `EventScope` 绑 `BingoEvents`，`BingoSidebar` 读本局，结束后关作用域并换代 `WorldTriad` |
| `REMOTE` | `RemoteBingoAdmission` 建一次性 `RemoteBingoSlot`（`RemoteClusterVenue` 无本地几何），Core 只跟踪场次、代次与结算 | Worker 由 `WorkerMatchSession`、`BingoWorkerRuntime`、`WorkerListener`、`WorkerSidebar` 承接，Core 等待 `RELEASED` |

`BingoStartRequest` 经 `WorldExecutionRouter` 分发到对应网关；四种游戏运行模式的规则差异如下：

| `GameRunMode` | 开局条件 | 时长、权重与计分 |
| --- | --- | --- |
| `GAME` | 名册制，固定 `POINTS`，离线可晚到 | 预设时长、`cards.difficulty-weights`，仅局内展示 |
| `EVENT` | 正式名册，固定 `POINTS`，支持相邻轮交接 | 预设时长 + 赛事倍率，按确定性交易入正式账 |
| `DAILY` | 队列、投票与奇遇，核对必到玩家 | 难度基础时长（15/30/45/60/90 分；改卡奇遇 +10 分；合作 60 分），写日常战绩 |
| `TEST` / `TEST_EVENT` | 需两端开启 `test.enabled` 并核对租约 | 可指定难度与奇遇，积分隔离打标 |

预设与散布规则：

- 预设维护在 `config/games.yml` 的 `games.Bingo.presets`（`BingoConfig` 与 `MineHuntConfig` 为只读视图），提供 `timer`、散布参数和 `permanent-effects`（三维度边界和预热半径共享，见 [世界游戏执行与调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参)）。需要规则介绍时预留 45 秒，准备默认 10 秒，安置完毕后 5 秒最终倒计时，开局 180 秒 PvP 保护。
- 本地散落 `scatter-jitter` 为 0 按圆盘采样、正值按环形采样（DAILY 固定半径 180、抖动 32、尝试 40 次、无常驻效果）；本地和 Worker 均有 1200 tick 散落无进展保护（测试单连接入场限 10 秒）。
- 远程散布由 `WorkerScatterPlan` 和 `WorkerTeamScatterService` 协调：在 16000 格世界留 3000 格边缘，候选区块落在两轴 `[-5000, 4999]`；16 队时任意两队候选区块最近点间隔 ≥ 1024 格且分属不同 512×512 分区；每队并发 1 请求、全局最多 4 请求，`SafeScatterService.findSafeLocationInChunk` 在区域线程最多扫 256 列。所有队伍选定落点后才统一发装备并传送，失败或超时绝不退回公共出生点。
- 日常投票由 `DailyBingoVoteController` 控制（模式、难度、线数共用 `daily-vote.seconds`，创世另用 `genesis-seconds` / `genesis-options`，奇遇开关在 `games.Bingo.rules.remix.enabled` 和 `remix.chance`）。

## 卡池与题型扩展

`BingoManager` 在后台读 YAML、主线程解析注册项并构建题库；`BingoBoard` 维护格位、锁定、换题和结束条件。

### 扩展已有题型

在 `games/bingo/cards/<名称>.yml` 的 `categories`（同类每卡最多抽 1 项）或 `singletons` 添加条目，在 `games/bingo/tierlists/<名称>.yml` 配难度覆盖（未声明默认 `MEDIUM`），在 `games/bingo/tags/<标签>.yml` 配标签与排除/上限（`filters.exclude`、`filters.caps`，维度标签 `dim:*` 自动生成）：

```yaml
categories:
  - id: camp_supplies
    dimension: overworld
    members:
      - { material: CAMPFIRE }
      - { material: LANTERN }
singletons:
  sets:
    - { one_of: ["*_WOOL"], icon: WHITE_WOOL }
    - { all_of: [TORCH, SOUL_TORCH], icon: TORCH, label: torch }
  mine:
    - { block: OBSIDIAN, count: 4 }
  advancements:
    - { path: story/mine_stone }
```

各分组对应的稳定 `objectiveId` 和协议任务类型：

| 卡池分组与字段 | 稳定 `objectiveId` | 协议类型与校验要点 |
| --- | --- | --- |
| `items.material` | 材质名 | `item`（区分获取与合成） |
| `sets.one_of` / `sets.all_of` | `set:<名或图标>` / `all:<图标>` | `item_set` / `all_of`（同次库存快照含副手） |
| `potions.effect` + `form` | `potion:<形式>:<效果>` | `potion`（饮用/喷溅/滞留分别校验） |
| `advancements.path` | `advancement:<路径>` | `advancement`（首次出现只撤销本题目标条件） |
| `mine` / `craft` / `kill` / `statistics` | `mine:` / `craft:` / `kill:` / `stat:` 前缀 | `statistic`（基于本局增量） |
| `events.trigger` + `param` + `count` | `event:<触发器>:<参数>`（`count > 1` 追加次数） | `event`（校验世界、取消状态与对象） |

`TaskGenerator` 按五档（`EASY`、`MEDIUM`、`ADVANCED`、`HARD`、`VERY_HARD`，积分局默认权重 `[3,5,2,1,0]`）抽题；`REMOTE` 抽题前额外经 `RemoteBingoContent` 与 `BingoContentCatalog` 核对共同基线。

### 事件题的准入与路由

`shared/common` 的 `BingoEventTrigger` 是事件触发器键、类别、次数（1–64，单次事件固定 1）和参数约束的唯一定义源（不要在 Worker 另写白名单）：

| 类别 | 支持的触发器 |
| --- | --- |
| 单次事件 | `eat`、`drink`、`break_item`、`die`（`BingoEventSignals.resolveDeathCause`）、`tame`、`breed`、`leash`、`enrage`、`use`、`place`、`name`（`BingoNameTagObjective`）、`toot_goat_horn`、`remove_effect_milk`、`shield_disabled`、`shoot_firework_crossbow`、`use_brush`、`use_golden_dandelion`、`fill_campfire`、`construct_copper_golem`、`explode_end_crystal` |
| 当前状态 | `wear`、`wear_full_enchanted`、`wear_dyed`、`effect`、`effect_at_once`、`reach_level`、`reach`、`hunger_empty`、`spy`、`leash_unique`、`unique_collect`、`all_collect`、`stack_of_64`、`fill_inventory_unique` |
| 跨次累计 | `craft_unique`、`eat_unique`、`breed_unique`、`spy_unique`、`compost_unique`、`advancement_count`、`eat_all`、`kill_family`、`kill_unique`、`visit_biomes`、`wear_duration` |

加载链路依次经过 `TaskPoolLoader`、`TaskPoolSpec` 和 `EventTask`；共享事件观察实现在平台层 `BingoObjectiveListener`（本地经 `BingoEvents`、远端经 `WorkerListener` 在 `MONITOR` 且 `ignoreCancelled = true` 接入），由 `BingoEventObjectiveRule` 编译并由 `BingoEventObjectiveEvaluator` 判定，换题保留 `BingoObjectiveProgressTracker` 整场累计并重建题面索引。

### 新增全新题型或奇遇

- **新增题型**：先在 `TaskData`、`PoolEntrySpec`、`TaskPoolLoader`、`TaskPoolSpec` 定义解析，再在 `RemoteBingoContent`、`BingoTaskSpecMapper` 和 `WorkerManifestValidation` 补齐跨服序列化与开局前校验，共享观察放进平台层（单次观察复用一份 `BingoItemCounts` 避免重复扫包）。
- **新增奇遇**：明确是否影响 `BingoRemix.random()` 和 `modifiesCard()`；所有随机题面和换题批次均在 Core 预先冻结（`DIFFERENTIAL` 固定个人卡，`VARIATION` 每 4 分钟按格号升序替未完成格，`SCALE` 3/4 阶，`SPEEDRUN` 奇遇固定 3 阶，`CHAIN` 需四邻接，`FINALE` 剩余格全锁即收尾，`PARALLAX` 菜单与地图共用查看者序），换题后刷新 `displayRevision` 并作废旧布局回调。

## 判题与线程安全

- 背包、药水、统计、传送和 UI 必须在目标实体线程执行，跨区只传不可变快照，锁内不等待 SQL、Redis 或区块加载。
- 每次判定（含 `WorkerProgress.Check` 异步回调）重新核对原场次、阶段、当前连接对象、选手角色、真实游戏模式、题面和可尝试格；旁观者无计分资格。
- `BingoAdvancementBaselines` 只撤销新加入进度题的目标条件；`BingoStatistics` 合并普通与深层矿石，行程题 `StatisticTask.threshold` 将 10 格换算为 1000 厘米，移动经 `ScopedEventRouter` 路由到 `BingoEvents.handleRoutedPlayerMoveHigh`；`BingoRidingTravel` 与原版增量取较大值不回写统计；`BingoBlockActions` 跟踪短期方块交互（如刷子和篝火）。
- 两端按 50 毫秒/tick 计截止时间，Core 重放拒绝 `observedGameTick >= durationSeconds * 20`；`WorkerResultDisplay` 在同一实体线程先发最后完成消息、胜利提示和标题，再在 `finally` 中进入等待保护或刷终态侧栏。

## 计分与战绩

`BingoTeamAdapter` 将正式队和日常临时队统一映射为本局计分 ID，Worker 只报完成观察，Core 用 `BingoScoringEngine` 独立重放并核验结果哈希：

| 模式/奇遇 | 结束条件 | 计分与判胜规则 |
| --- | --- | --- |
| `POINTS` | 时间到或全格均有队伍完成 | 单格按名次 60 / 50 / 40 / 30 / 20 / 10 给完成者；连线前 4 条每人 50，后续每人 25（一格成多线逐条跨档，无全卡奖） |
| `DOMINATION` | 首抢锁格，先达目标线数或全格占满 | 达成目标线数优先胜，单格记 1 |
| `SPEEDRUN` | 各队独立占格，先达目标线数 | 达成目标线数优先胜，不以完成数盖过线数胜者 |
| `QUANTITY` | 先完满整卡 | 超时比完成数 |
| `COOP` 奇遇 | 全部队伍共享整卡进度 | 合作分支单格记数，不叠加名次与连线分 |

`BingoResult` 优先取首支达成规则胜者，否则依次按总分降序、最后完成 tick 升序、计分 ID 升序排列（全零无胜者）。结果哈希仅在存在显式规则胜者时附带 `rule-winner`。

## 会话与实体线程

Worker 侧由 `WorkerMatchSession`、`WorkerRoster`、`WorkerProgress`、`WorkerCards`、`WorkerSpectators`、`WorkerTravel`、`WorkerSpectatorTeleports`、`WorkerTeamProjection`、`WorkerBoard`、`WorkerResultDisplay` 和 `WorkerEvents` 分工协作：

- 观众传送先在目标实体线程取坐标并预热区块，再在观众实体线程复核双方名册、原连接、世界和最新请求后执行（同世界 ≥ 3 格经 `SpectatorProtocolGateway.teleportAsync` 走 Blink-Cut）。
- 重连时 `WorkerListener` 先等原生重生完成，再由 `WorkerArrivals` 与 `WorkerPlayerRecovery` 恢复本场有效落点、模式、题卡与装备（排除死亡坐标）。
- 计分封存（`WorkerBoard.finish` 冻结 `WorkerOutcome`）和事件序号分配（`WorkerEvents`）共用会话锁，确保结算后不会再接受迟到完成事件。

## 远端提交与资源交还

跨进程状态通过 `matchId + epoch`、`workerId`、`slotId`、`ownerInstance`、`commandId`、`eventSeq` 和 `completionSeq` 精确隔离。`FINISHED` 或 `ABORTED` 只是比赛终态，槽位是否真正空闲一律以 `RELEASED` 和 `workerReleased=1` 为准：

| 阶段 | 核心机制 | 异常处理 |
| --- | --- | --- |
| 登记与准入 | `RemoteWorldManager` 写库后发 manifest 与 `PREPARE`；Worker `WorkerCommands` 校验、`WorkerMatchJournal` 落盘占用后进 `WorkerMatchRegistry` | 仅未发准备的预留可直接取消；已发准备须追踪 `RELEASED`；重启先重放 `DurableEventOutbox` 再查 `settled/*.receipt` 防重入 |
| 路由与比赛 | `MatchManifest.requiresArrival` 决定必到者；`RemoteWorldInbox` 串行消费连续序号 | 写盘重试沿用原 ID/序号；SQL 临时失败退避重试，永久冲突隔离不跳号 |
| 封存与轮间 | `RemoteBingoScoring.seal` 校验 `lastCompletionSeq` 与摘要后等积分 WAL 落盘；`RemoteBingoRounds` 与 `WorkerRoundHandoff` 接续正式相邻轮 | 任一中止打断交接并退回完整退场，后继须等交接凭据才启动 |
| 终局与恢复 | `WorkerDeparture` 与 `WorkerRelease` 等玩家真离服并验证新三维度 UUID 后发 `RELEASED`；`RemoteWorldRecovery` 按 `RemoteWorldReservation.Key(matchId, epoch)` 回收孤局 | 恢复不续跑旧局，只对账合法交还；旧版硬链接交接脚本（[world-reset-loop.sh](../../scripts/world-reset-loop.sh)）须过 `WorkerWorldSupervisorTest` |

交易 ID 由 `DeterministicIds.scoreTransaction` 绑定比赛、代次、完成序号、受奖 UUID 与奖励类型，绝不随当前队伍成员或时间变化。

### 受管会话与正式轮次

`TEST` 和 `TEST_EVENT` 由 `TestSessionManager` 管理，**注意 `TEST_EVENT` 每轮结束后都会回大厅并要求重新认证**，只有正式 `EVENT` 的相邻轮才在 Worker 内直接交接世界：

- `PendingLogins` 绑定 UUID 和套接字地址，`TestIdentityRegistry` 按对象身份一次性消费；AuthBridge 在 AuthMe 成功后经 `ListenerManager.onTestLoginConfirmed`（超时 2400 tick）激活席位并调 `GameManager.initializeOnlinePlayer` 恢复。
- `TestLeaseAdmission` 校验签名、代次、时效和一次性 nonce，通过 `TestRoster` 的 `botSeatRevision` 防止替补换人期间旧签发覆盖。
- 停止或崩溃恢复时，`TestSessionManager.requiresTestDisconnect` 根据 `state/test/identity-reservations.tsv` 找出已无有效租约的测试 UUID，由 `WorkerRoster.revoke` 和 `WorkerReturnRouter` 直接断开（不等回程键），开发者与普通玩家不受影响。

## 语言与配置迁移

Core 与 Worker 配置均受统一结构校验管理（`WorkerConfig.migrateIfNeeded` 管 Worker 槽升级）。`config/message.yml` 的 `games.Bingo` 保存五种模式胜利提示和难度列表（`MessageService` 读取），`config/gui.yml` 的 `games.Bingo.menus.card.items.info.lore` 保留 `%win-hint%`，`config/rules.yml` 的 `games.Bingo.announcement.points` 描述单格与连线分，`BingoRuleText.winHint` 在 Core 渲染后随清单传给 Worker。修改共享文案或协议结构时需成对测试并按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 交付。
