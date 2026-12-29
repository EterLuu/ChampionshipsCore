# Bingo 回归与排障

本手册提供 Bingo 在本地（Core `LOCAL`）与跨服（Folia Worker `REMOTE`）两种模式下的完整回归流程、故障注入检查表以及只读对账 SQL。建议用同一张可核算的题卡、同一组 UUID 和相同的规则预设，先跑 Core 本地局，再跑远端 Worker，逐项对照完成顺序、个人交易流水和最终摘要。架构设计与计分规则见 [Bingo 共享引擎与 Folia Worker 开发准则](../04-development/10-bingo-development.md)。

| 常见故障现象 | 优先排查章节 |
| --- | --- |
| 玩家已经连上代理却迟迟未进比赛 | [受管测试会话](#受管测试会话)、[到达与死亡竞争](#到达与死亡竞争) |
| 积分明细或连线数与预期不符 | [固定一张可核算的卡](#固定一张可核算的卡)、[16 队并发计分](#16-队并发计分)、[只读核查](#只读核查) |
| 比赛结束后槽位被锁，无法开启下一局 | [故障矩阵](#故障矩阵) 中的 outbox、交还凭据与世界代次 |

执行验收时需明确标注每条结果来自自动化测试、原生隔离服、只读复核还是尚未执行；所有临时探针和脱敏报告统一放入 `/tmp`。

## 建立隔离环境与自动化命令

1. **彻底隔离的运行拓扑**：搭建独立的 Paper、Folia、BungeeCord 代理、世界根目录、服务名和合成测试账号，仅绑定回环地址或封闭网络，并配备独立的 MariaDB 和 Redis。协议客户端实验与 Maven 集成测试也应分开数据库和 Redis 命名空间。严禁向生产环境注入断电、断网、伪造消息、刷物品或主动试赛。
2. **固定环境基线**：记录本次构建提交、JDK、Paper/Folia 和 PacketEvents 版本、地图与规则配置、世界复用开关及初始数据库行数。Core 和 Worker 必须从同一提交构建，按 [世界重置接入](../../world/world-worker/README.md#世界重置接入) 准备监督流程，并确认世界退役目录全部归属本次临时服。
3. **运行定向回归与全量构建**：按 [测试体系与验证层次](../04-development/02-testing.md) 注入隔离 MariaDB 与 Redis 连接串。排查问题时可先跑定向套件，交付前必须执行全量打包、格式检查、源码与文档校验以及协议客户端单测，并核对集成用例没有被意外跳过：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am test \
  '-Dtest=Bingo*,DefaultBingo*,RemoteBingo*,RemoteWorld*,MineHunt*,TaskGenerator*,TaskPool*,Worker*,DurableEventOutboxTest,ScoreJournalTest,Daily*,Redis*,TestWebLeasesTest,TestSession*,TestIdentity*,TestAuth*,TestLease*,TestBot*' \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest.mariadb.uri="$CC_IDENTITY_JDBC" \
  -Dtest.mariadb.scoring.uri="$CC_SCORING_JDBC" \
  -Dtest.redis.uri="$CC_REDIS_URI"

mvn -B -ntp clean package \
  -Dtest.mariadb.uri="$CC_IDENTITY_JDBC" \
  -Dtest.mariadb.scoring.uri="$CC_SCORING_JDBC" \
  -Dtest.redis.uri="$CC_REDIS_URI"
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
git diff --check
(cd harness/protocol-client && npm test)
```

4. **模式切换顺序**：先在 `LOCAL` 跑通基础功能，等所有场地空闲后再切换为 `REMOTE`。跨服启动顺序为先启 Worker、再启 Core，核对代理注册名、Redis 命名空间、命令与事件消费组及后端健康状态。仅受管测试会话要求两端显式开启 `test.enabled` 并使用签名租约，普通手动局无需开启测试入口。
5. **单局留证口径**：每轮记录 `matchId`、`epoch`、状态时间线、最后事件与完成序号、活动占用、三维度世界 UUID 集合、队伍得分、数据库增量、回程人数和实际释放状态，且不把测试时调短的回合时间当作默认配置。

## 固定一张可核算的卡

在隔离服上选用已配置好的 `area` 预设，准备 2 支队伍共 3 名参赛者（红队 2 人、蓝队 1 人）和 2 名未参赛的动态观众。在隔离服的 `config/games.yml` 中设置 `games.Bingo.rules.card-width: 3`，保留 `games.Bingo.scoring` 的默认单格分和连线分；将以下 9 项保存为临时卡池 `games/bingo/cards/check.yml`，并把 `games.Bingo.rules.cards.selected` 设为 `check`（清空该测试池的难度表选择，确认 `MEDIUM` 权重非零，启动后从日志确认正好载入 9 项）：

```yaml
singletons:
  items:
    - { material: FLOWER_POT }
    - { material: PAINTING }
    - { material: ARMOR_STAND }
    - { material: ITEM_FRAME }
    - { material: CAMPFIRE }
    - { material: POPPY }
    - { material: DANDELION }
    - { material: CORNFLOWER }
    - { material: OXEYE_DAISY }
```

在 `LOCAL` 和 `REMOTE` 模式下分别按以下五步完成核对：

1. 执行 `/cc game start bingo area all` 开赛，待场次进入可观赛阶段后让两名观众分别执行 `/cc spectate bingo area`。核对名册、游戏模式、代理转服与到达状态；倒计时结束后确认每名参赛者持有卡片，观众只看到汇总视图。验证在准备阶段、受管旁观或原版旁观模式下获取目标物品都不会计分。
2. 核对本局生成的实际格号与题型（如果某格被转换为合成任务，就按实际题面操作；需要严格复现排布时可固定随机种子）。让红队 1 人依次满足全部 9 格，并按服务端实际接受的顺序逐条记录（单次扫描可能同时捕获多个新物品，不能直接把物品进背包的顺序当作完成顺序）。
3. 在默认分值下，红队应完成 9 格、8 条线，合计 **1,140 分**（`9 × 60 + 2 × (4 × 50 + 4 × 25)`），蓝队 0 分。所有仍在场的客户端（完成者、队友、对手和两名观众）都应恰好收到 9 条完成消息，且第 9 条完成消息一定早于胜利提示。由于本次是手动 `GAME` 局，正式交易表行数与总分增量均为 0。
4. 另开一局，让两队先后完成同一格，确认首抢得 60 分、次抢得 50 分，同队换另一名成员重复满足同一格不加分。测试参赛者右键副手卡片后断线重连，核对原题卡、位置、进度基线和队伍信息恢复完整；让一名观众反复退出再重新观赛，确认旧回执不会误把新连接转走。
5. 测完后撤回临时卡池，恢复默认卡池、地图参数与难度表，验证完整默认卡池可正常生成（重点抽查发生题型转换、维度筛选和换题的条目），最后关闭临时客户端、服务端与探针。

## 事件与统计的九格复测

沿用上节的 3×3 配置，在本地和远端分别使用下方独立卡池，专门核验事件订阅、累计进度和载具路程统计。推荐对照两组阵容：两支单人队，以及一支两人队加一支单人队，并额外接入 2 名观众（`FRUIT` 为测试组名，正式卡池若使用自定义组名需在语言文件补充对应翻译）：

```yaml
singletons:
  items:
    - { material: POPPY }
    - { material: CORNFLOWER }
    - { material: OXEYE_DAISY }
  statistics:
    - { stat: BOAT_ONE_CM, count: 1 }
  mine:
    - { block: IRON_ORE, count: 2 }
  events:
    - { trigger: eat, param: COOKIE }
    - { trigger: eat_all, param: [COOKIE, APPLE], icon: FRUIT, count: 2 }
    - { trigger: toot_goat_horn }
    - { trigger: shoot_firework_crossbow }
```

按以下六步逐项验收：

1. **真实事件注册校验**：对照 `BingoEventTrigger` 和 [事件题的准入与路由](../04-development/10-bingo-development.md#事件题的准入与路由)，直接在 Bukkit 运行时注册表中确认本地 `BingoSession` 经 `EventScope` 绑定的 `BingoEvents`（及 `ScopedEventRouter`）和远端 `WorkerListener` 都注册了 `BingoObjectiveListener` 的全部事件方法，逐个核查事件类型、优先级、取消过滤与卸载清理（仅靠反射看类声明不能证明已完成注册）。
2. **食物事件与换题保留**：在隔离服让一名选手触发被取消的吃饼干事件，另让真实旁观者触发吃饼干事件，两者都不能改变格子状态或已吃集合。选手真实吃下饼干时只完成单项，再吃下苹果才完成 `eat_all` 组合；调换吃食顺序、重复吃同一食物和吃无关食物均需复测。触发换题时，系统应保留已吃物品集合，并按新成员列表重新判定。
3. **山羊角与烟花弩**：分别触发吹响山羊角和烟花弩射击动作，核对对应乐器和发射事件以及各自唯一的完成提示。确认普通手持烟花、未成功发射以及被取消的动作都不能浑水摸鱼。
4. **矿石统计基线与合并**：给测试账号设置非零的赛前统计基线，验证赛中挖 1 个普通铁矿不达标，再挖 1 个深层铁矿后合并达标（在隔离服可通过实体线程调整原版统计值验证基线合并，但不能替代真机开采测试），同时确认下一局不会继承上一局的采矿计数。
5. **划船路程统计**：让同一选手在同一艘船上分段往返，先核实被取消的移动事件和传送位移都不计入里程；实划 9.5 格时仍未完成，再补划 0.5 格后恰好完成一次。同步对照玩家位移、载具位移和原版统计三个来源，并用 `BingoStatisticsTest` 验证 100 次无关移动不会触发多余的统计读取。
6. **不同制胜顺序与回厅清理**：分别以“补齐三种花制胜”和“补齐划船制胜”跑两局，确认所有客户端都在收到全部 9 条完成消息后才见到胜利提示，单人队独占全卡得 840 分、两人队独占全卡得 1,140 分，赛后全员回厅、下一局可立即开启且上一局题面回调不再触发。

负例验证覆盖未知触发器、单次事件配 `count: 2`、`eat` 缺参数、`wear_duration` 配非法材质、群系或食物成员重复导致不足以及同类变奏卡的非法后续批次，优先对照 `BingoContentCatalogTest`、`RemoteBingoContentTest`、`BingoObjectiveListenerTest`、`BingoCompletionScoreTest` 和 `WorkerObjectivesTest`。

## 业务回归矩阵

| 场景 | 操作方法 | 通过标准 |
| --- | --- | --- |
| 本地准备与中止 | 移除介绍点，分别在准备、散布和最终倒计时阶段中止并同图立即重开 | 介绍回退到出生点，准备严格等待配置秒数，旧任务绝不会给新局发卡、传送或启动旧时钟 |
| 名册晚到 | 保留成员离线状态启动 `GAME` 或 `EVENT`，在安置中和进行中陆续重连 | 开局不被离线人数阻塞；安置中只保留一份当前请求，已落地玩家恢复本人题面与位置 |
| 必到与到达超时 | 在 `DAILY` 或 `TEST` 故意缺席一名必到者，并模拟代理目标不可达或转服成功但未落地 | 进入 `READY` 后到达倒计时持续运转，仅收到有效到场才提交；超时后干净释放，下一局可正常开赛 |
| 正式双轮交接 | 用隔离赛程对同一地图配置连续两轮 `/cc event start bingo area all`，首轮保留选手与部分观众，次轮结束后全员回厅 | 轮间不重建世界，前任凭据指向后继，两轮名册与分数互不串写；终局回厅后换新三维度，正式交易数、ID 和总额精确匹配 |
| 日常连线模式 | 经 `/cc play` 投票进入连线模式，让一名非同小队队友中途退局，另测 3 线、同格双线和全零结局 | 达成目标前留场者继续计线，退出者无后续增量，规则胜者优先，全零结局绝不生成推测胜者，正式积分表不变 |
| 背包与状态观察 | 将目标套装拆放在主背包和副手、准备赛前已达成进度与非零统计、离线期间穿戴、载具往返并穿插传送 | 单次扫描即可判定全套，无关进度保留，新题初始化一次，原版统计保持只读，失格期间无累计，往返正常计入而传送不计，载具补偿不重复 |
| 题面与双语绘制 | 用中英文遍历默认卡池全部七类题型，固定清单经二进制编解码后在 Folia 注册表预校验并绘制 | 核对名称、说明、翻译样式、图标、数量、发光与遮罩；缺字段和非法后续批次必须在 `PREPARE` 拒绝；画布调用成功外还需目视核对像素与客户端排版 |
| 奇遇变体 | 依次覆盖差异卡重连、变奏跨批、视差菜单与地图、连锁邻接、终局最后一格与合作同步 | 按逻辑格判定，已完成格不被换题，原题延迟事件失效，菜单不泄露未揭晓格，锁定最后可用格后及时结束 |
| 截止时间与平分 | 使用确定性时钟分别在截止前 1 tick、整点、整点后 1 tick 注入完成，并延后全局 UI 刷新 | 仅 `observedGameTick < durationSeconds * 20` 可入账，远端重放同样拒收超时事件；同分先比 tick 再比计分队号 |
| 旁观与连接交错 | 交错增删观众、断线重连、原版旁观、隐身、跨维度与轮间退出 | 旁观无计分资格，Tab 始终完整；旧连接、旧席位或已中止场次的消息全部失效（详单见 [旁观与玩家可见性验证](02-spectator-visibility-validation.md)） |

## 受管测试会话

受管测试会话用于验证 16 队 × 4 席（64 连接）的完整准入、认证、结算和世界回收流程，应与普通手动局、正式双轮和 [Bingo 容量与性能验证](03-bingo-performance-validation.md) 分开记录。验证前使用默认卡池与难度表，保持三维度重建策略开启，先记下隔离库中正式玩家、队伍、成员、积分、日常战绩行数以及本代三维度世界 UUID。

1. **开启入口与权限**：在 Core 和 Worker 两端显式开启 `test.enabled`，为控制命令发送者单独授予 `cc.test.automation`（该权限默认关闭且不随管理员权限继承，连控制台发送者也要核对）。确认代理和后端连接容量充足，租约有效期足以覆盖排队、回厅和下一轮重连，身份链路见 [身份与 UUID](../06-unattended-testing/01-game-test-research.md#身份与-uuid)。
2. **创建单局与接入名册**：执行 `/cc game test single start bingo area default EASY NONE`，从当前会话签发租约，用 [协议客户端](../../harness/protocol-client/README.md) 先接入 1 个账号验证登录，再扩大到全部 64 席。即便使用离线夹具，也必须让 AuthMe 与 AuthBridge 完成确认；严禁在日志、命令示例或报告中泄露原始签名值。
3. **就绪检查与开赛**：等 `/cc game test status` 同时满足 `READY`、`bound=64`、`transient teams=16` 后再执行 `/cc game test run`（如果只看到 `bound=64` 而未就绪，逐一检查 Bot 准入与登录确认）。注意会话进入 `RUNNING` 可以早于 Worker 收到清单，另需核对本场的 `READY`、64 个唯一选手实际到达以及 `STARTED` 事件（超时计算方式见 [排查日常局或测试局入场超时](../01-getting-started/02-world-remote-architecture.md#排查日常局或测试局入场超时)）。
4. **单局对账与清理**：按本局题卡完成数格，并让同队第二人重复满足其中一格，核对 `TASK_COMPLETED`、带 `testRun=1` 的隔离交易和测试榜单（正式表保持零增量）。确认 `FINISHED` 后的回厅重连、三维度 UUID 全部换新、`RELEASED` 以及 `workerReleased=1`。自然结束时会话进入 `COMPLETED` 供读数，读取 Harness 报告后执行 `/cc game test stop --confirm`，确认状态回到 `NONE` 且原正式数据未受影响。
5. **双轮测试赛程准备**：在隔离 Core 数据目录创建 `config/test/events/bingo-return.yml`，确认前一会话尚未清理完时无法建新会话，清理完成后执行 `/cc game test event start bingo-return` 并重新签发接入：

```yaml
rounds:
  - { game: bingo, map: area, difficulty: LITE, remix: NONE }
  - { game: bingo, map: area, difficulty: NORMAL, remix: NONE }
```

6. **双轮核对**：每轮分别核查清单、64 人全员到场、难度、回程和世界交还。`TEST_EVENT` 每轮结束后全员回厅，第一轮完成后 64 人必须重新通过认证，沿用原 16 支临时队并保留累计成绩进入第二轮，同时第二轮必须拿到全新的场次和全新的三维度世界。终局按单局方式执行 `stop --confirm`，核实临时身份与临时队全部清除，允许开启下一会话。
7. **全自动受管跑通**：使用 [Core 受管运行](../../harness/protocol-client/README.md#core-受管运行) 以 8 进程 × 8 人固定 `bingo` 跑完双轮，等异步签发全部完成后再接入客户端。核对全部 64 个唯一身份依次经历两次 `PREPARATION → COUNTDOWN → PROGRESS → END`；在无断线注入且每次回厅都需重认证的夹具下，每人应记录 5 次 PLAY 和 3 次认证提交。按 `phaseTransitions` 切分每人的 `scoreHistory`，两个 `END` 段都必须包含服务端真实更新分数的记录（仅目标创建或移除不算结算可见）。
8. **全场证据与负例夹具**：检查汇总报告中 `PROGRESS` 阶段的移动、物品使用、实体交互、任务机制、物品更新和计分板反馈均为正数（即使队友就在交互范围内也要有真实移动，且同一轮动作与反馈分散在不同分片进程时同样通过）。另用保存的脱敏夹具反向校验：零移动、动作仅发生在等待阶段、只有目标移除、缺失分片或期望包数超过全场总数时，校验器都必须判失败。全场汇总不能替代上一步的逐人逐轮核查。
9. **双端闭环与收尾**：记录两端 `matchId + epoch`、测试 `runId`、任务格与连线，同一测试赛程下逐轮核对测试交易数、去重交易数与总分（客户端计分板可能只刷新行序，不能拿来反推账本）。确认进入 `COMPLETED` 后停止文件生成、所有分片写完报告、关闭的始终是原会话 ID，最终回到 `NONE` 且正式数据与基线一致。

### 三阶段重连

在双轮自动运行自然跑通后，使用全新的会话和停止文件路径，在 [Core 受管运行](../../harness/protocol-client/README.md#core-受管运行) 的环境变量基础上追加以下参数，验证 64 人 × 3 阶段（共 192 次）断线重连（延迟与重试间隔按隔离服真实等待时间调整）：

```bash
export CC_TEST_DISCONNECT_PHASES=PREPARATION,PROGRESS,END
export CC_TEST_DISCONNECT_DELAY_MS=1100
export CC_TEST_RECONNECT_ATTEMPTS=6
export CC_TEST_RECONNECT_DELAY_MS=2400
```

按以下六项标准验收：

- **每人三阶段覆盖**：每名 Bot 在每个目标阶段只注入一次，64 人合计 192 次。核对每人的 `reconnectHistory` 均包含三个阶段，且每条记录的 `uuidBefore` 与 `uuidAfter` 均非空相等，重连后世界就绪并收到队伍资料。正常跨服切换会产生新的 PLAY，不能混算为重连次数；主动中止与注入断线也应分开统计。
- **逐连接服务端认证闭环**：按玩家和单次连接核对服务端日志。在每次回 Core 都要过 AuthMe 的夹具中，单局三次断线每人应有 4 次 Core 登录，双轮首局三次断线而次局不注入时每人应有 5 次 Core 登录（全员 320 次），逐一核对每组“加入 Core → AuthMe 确认 → 离开 Core”闭环。只要出现缺失、确认晚于离服或沿用旧连接结果均判失败（Harness 的 `authDialogSubmissions` 只记录客户端提交次数，最终准入以服务端确认事件为准）。
- **认证竞态负例**：覆盖未确认就离开、晚到批准、重新预登录后旧连接才退出、失效超时任务和临时缓存冲突，禁止测试身份污染正式玩家缓存，确保旧回调不会初始化新玩家、触发重试转服或篡改新席位状态（对应单测 `PlayerListenerTest`、`TestSessionLifecycleTest`、`TestSessionManagerTest`）。
- **准备期长耗时散布重连**：让安全点搜索持续超过 10 秒，确认在准备阶段重连的 Bot 留在等待区而不是被反复踢回大厅；全员安置完成后仍须完整走完最终倒计时，且 `PLAYER_ARRIVED` 不会因重连重复上报。
- **进行期与结算期状态延续**：进行阶段断线前先完成一格，重连后先重复同一格（确认不加分）再完成新格或连线，核对题卡、队伍与历史进度未丢失。结算阶段断线前必须已收到本轮 `END` 分数更新（不能用回厅后的侧栏更新充数）；双轮时核对第二轮全员顺利进场且最终清理回到 `NONE`。
- **清理环境变量**：测试完成后立即清除上述四个 `CC_TEST_*` 环境变量，避免影响后续自然运行窗口。

### 16 队并发计分

在隔离服上使用 3×3 的 `POINTS` 题卡和默认分值，验证 16 队 × 4 人同时抢格与双线并发的精确入账（执行前确认测试积分没有其他批次在写入，按本轮 `matchId + epoch` 与测试交易对账）：

**实验一：单线并发抢格**

选定一条全部由物品任务组成的直线，让每队前 3 人分别持有线上 3 项物品，第 4 人重复持有与第 1 人相同的物品，控制其余进度不变：

| 核对维度 | 预期结果 |
| --- | --- |
| 单格判定 | 全场 64 次持有中拦截 16 次队内重复，接受 48 格。每格按 16 队独立排位：前五名合计 200 分（60+50+40+30+20），后 11 队各 10 分，单格合计 310 分，三格共 930 分 |
| 连线奖励 | 16 支队伍各完成 1 条线，每队 4 人每人 50 分，共 64 笔合计 3,200 分 |
| 数据库入账 | 16 队每队 7 笔，共 **112 个唯一交易 ID、4,130 测试分**；按 10、20、30、40、50、60 分统计笔数依次为 33、3、3、3、67、3 笔，每名队员至少有 1 笔记录，正式积分和日常战绩总数不变 |

**实验二：单格同时补齐两条线**

按从 0 开始的行优先编号选定 3×3 题面，先让每队 4 名成员持有第 2、3、5、6 格物品，等服务端确认已接受 64 格且连线数为 0 后，再统一发放第 4 格物品，同时补齐中间横行与右上到左下的对角线（其余格保持未完成）：

- **单格分**：16 队各完成 5 格，共 80 格（每格 310 分，合计 1,550 分）。
- **双线分**：两线在同一格同时达成，每名队员应获 1 笔 100 分，64 笔合计 6,400 分；核对累计线数与交易 ID，既不能只按单线发 50 分，也不能整批重发。
- **入账总计**：每队 5 笔单格加 4 笔双线，共 **144 个唯一交易 ID、7,950 测试分**；按 10、20、30、40、50、60、100 分统计笔数依次为 55、5、5、5、5、5、64 笔。

### 受管会话负例

以下四类负例仅在隔离环境逐项执行，每次都从干净会话起步；外部签发接口可用测试替身精确控制延迟和返回值，并在记录中注明替身范围：

- **控制权归属**：关闭操作者的 `cc.test.automation` 权限，确认控制器直接报错且不会预配账号。随后创建并关闭会话 A，再创建会话 B，携带会话 A 的 ID 分别发送 `lease web`、`run` 和 `stop --confirm`（见 [受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)），三条请求均须被拒且会话 B 的状态和席位不受影响；旧协调进程也不能清理或停用会话 B 的账号。
- **异步签发失败与迟到回放**：延迟签发返回期间保持零登录；分别模拟 HTTP 503 和批次末份数据与名册不符，确认整批原子失败、绝不留下前 63 份半生效身份，自动控制器以退出码 2 退出并关闭会话。另让开发者替换并归还一个席位，回放替换前发起的迟到签发结果，确认旧批次被丢弃，重新申请只补签当前缺席的 Bot，其余已认证身份不变。
- **转服途中止**：在已有部分玩家 `PLAYER_ARRIVED`、其余玩家仍在代理转服途中时执行 `stop --confirm`。会话保持 `STOPPING` 直到收到真实交还；分别对照代理、Core 与 Worker 连接总数，确认已到达和迟到的撤销测试连接都会被直接断开，不会陷入反复尝试回厅的死循环，同时普通玩家与开发者按各自正常路径处理。核实旧局只中止一次、三维度全部换新、出现 `RELEASED` 并回到 `NONE`（该类运行归为预期中止，不计作自然成功）。
- **Core 进程意外丢失**：另开一局，在全员到场的倒计时阶段直接强杀隔离 Paper（保留数据库、身份预留和 Worker），等大厅租约失效后重启 Core。确认 Core 按持久化清单和预留身份恢复撤销逻辑，失效 Bot 无需等回厅即可被安全断开，原代次顺利对账交还，无重复积分和残留临时队；同时确认损坏或归属不符的清单不会被当作强制断开名单，下一场可正常开启。

## 到达与死亡竞争

- 分别在 Worker 尚未收到名册前、跨服传送途中和 `PlayerDeathEvent` 触发同 tick 注入断线，核实玩家重连后先完成原生复活，再进入当前代次的安全落点，绝不保存或回传尸体坐标。
- 让玩家在观战状态下离线直至比赛彻底结束，再重新连回 Core：确认所有受管标记均已清除，大厅内无飞行、永久无敌、隐身或题卡残留；核对个人交易 ID 和已完成格，重连不会触发重复得分。
- 暂停 Redis 消费后再恢复，对比控制命令超时和阻塞读超时，观察带抖动的退避重试与日志限频，验证消息按原序重投、唯一交还且下一代可重新准入。

## 故障矩阵

破坏性注入一律仅在可丢弃的隔离环境执行。优先使用对应 JUnit 测试替身精确触发失败时点；凡涉及原生调度、磁盘持久化、代理路由或世界交接的改动，必须再用真实服务复核。

| 注入场景 | 必须观察到的行为 | 对应单元测试 |
| --- | --- | --- |
| 首次 INSERT 未返回即取消，或仅清单发布失败 | 原预留立即转为已取消且已释放，不悬空等待不存在的准备回执 | `RemoteWorldReleaseTest` |
| 重发 PREPARE、投递迟到 ABORT、准入构造抛错 | 同场只占一次世界，拒绝路径可终结，不会误杀当前活动局 | `WorkerMatchRegistryTest`、`WorkerMatchJournalTest` |
| 重复事件、同 ID 改字段、错 Worker、乱序投递 | 相同观察不重发奖励，合法事件严格按序落库，永久冲突被隔离 | `RemoteWorldInboxTest`、`RemoteWorldStoreTest` |
| Redis 断连、写 outbox 途中失败 | 本地持久化先于网络发布，恢复后沿用原序号续发；某场写入失败绝不能跳过缺口发后续事件 | `DurableEventOutboxTest` |
| SQL 事务响应丢失、首次预写失败 | 已提交事务重投时补齐本地确认，同一冻结批次真实落盘后才正常结赛，无重复积分 | `RemoteWorldStoreTest`、`ScoreJournalTest` |
| 整片扩展区不合格、另一区存在安全地面 | 每队只消耗一份搜索额度，单次请求只查同一区块，不合格才排回队尾；16 队落点在两轴 `[-5000, 4999]` 内互距 ≥ 1,024 格且位于不同 512 格分区 | `WorkerScatterPlanTest`、`WorkerTeamScatterServiceTest`、`SafeScatterServiceTest` |
| 所有候选区均无效、区块请求被拒、缓存命中同步回调 | 不借用公共出生点，地形耗尽与世界加载错误分开报错；不递归爆栈，最多 4 个请求并发，旧结果不重开比赛 | `WorkerTeamScatterServiceTest`、`SafeScatterServiceTest` |
| 暂停散布或延迟传送直至到达超时，随后放行 | 终局状态唯一确定，迟到旧请求无法改动新场位置、背包或时钟 | `BingoArrivalsTest`、`WorkerPreparationTest`、`WorkerArrivalsTest` |
| 搜安全点超过 10 秒，准备期全员断线并在搜索期重连 | 重连者留在等待区，待全部安全点就绪后按当前连接统一发卡传送；旧实体迟到不中止比赛，现连接真失败仍中止 | `WorkerPreparationTest`、`WorkerTeamScatterServiceTest` |
| 退场清理失败一次、回程请求已发但玩家仍在服 | 触发退避重试，仍有选手在服绝不提前重置；等待期间该槽拒接无关场次，另一槽照常独立准入 | `WorkerReleaseTest` |
| Worker 在比赛进行中异常退出 | 核对 outbox 重放、旧占用中止、监督脚本重置、新进程就绪且旧场无法复活 | `WorkerMatchJournalTest` |
| Core 赛中退出、启动登录延迟、热重载禁用 Bingo | 原场中止或恢复对账，Core 登录就绪前不转回，恢复后实际回厅；切回 `LOCAL` 若仍有遗留占用则保留 Redis 至交还完成 | `RemoteWorldReleaseTest`、`WorkerMatchRegistryTest` |
| 双轮交接中止、前后轮凭据错配、旧清理迟到 | 后继不能越权接管，前任完整释放与成功交接两种结局互斥 | `WorkerMatchRegistryTest`、`RemoteWorldReleaseTest` |
| 监督脚本收到单独标记、副本、符号链接、非法后缀、截断/多余行或双目录并存 | 在临时目录运行仓库脚本应返回退出码 74，不拉起子进程且不改动原路径；真实 Worker 凭据在正常改名与改名后中断恢复各成功一次 | `WorkerWorldSupervisorTest` |
| 三维度只换部分 UUID、改动复用开关、无凭据同前缀目录 | 不误判旧世界已换新，不误删无归属目录；仅合法新三界或双方允许复用时才交还 | `WorkerWorldRetirementTest`、`WorkerMatchJournalTest` |
| 转服在途撤销、原 Core 丢失或历史清单损坏 | 迟到撤销测试身份安全离服，缺少匹配凭据时仅走普通中止，不误伤其他玩家 | `WorkerMatchSessionTest`、`RemoteWorldReleaseTest`、`RemoteWorldStoreTest` |
| 旧会话 ID 控新会话、末份 lease 错配、开发者归还席位、异步签发失败 | 旧请求零副作用，失败批次无半生效，当前会话支持按缺席补签 | `TestSessionControlTest`、`TestWebLeasesTest` |
| 延迟最后一格的实体消息 | 结算阶段保留已确认聊天，停止后不再补发旧提示；中止、离服与换局后回调全部失效 | `WorkerResultDisplayTest` |

## 只读核查

在已完成最新数据库迁移的隔离库中执行以下只读 SQL，分别核对迁移版本、远程场次交还状态、事件连续性与测试积分隔离，并与 Worker 磁盘上的占用文件及待发事件交叉比对：

```sql
SELECT version, name FROM cc_schema_migrations ORDER BY version DESC LIMIT 1;

SELECT state, workerReleased, COUNT(*) AS matches
FROM remote_bingo_matches
GROUP BY state, workerReleased;

SELECT LEFT(m.matchId, 8) AS matchPrefix, m.epoch, m.state,
       m.workerReleased, m.lastEventSeq, MAX(i.eventSeq) AS inboxEnd,
       COUNT(DISTINCT i.eventSeq) AS inboxCount,
       SUM(CASE WHEN i.eventType = 'RELEASED' THEN 1 ELSE 0 END) AS releases
FROM remote_bingo_matches m
LEFT JOIN remote_bingo_inbox i ON i.matchId = m.matchId AND i.epoch = m.epoch
GROUP BY m.matchId, m.epoch, m.state, m.workerReleased, m.lastEventSeq, m.updatedAt
ORDER BY m.updatedAt DESC LIMIT 10;

SELECT testRun, COUNT(*) AS entries, COUNT(DISTINCT transactionId) AS transactions,
       SUM(points) AS total
FROM player_points WHERE game = 'Bingo' AND valid = 1 GROUP BY testRun;

SELECT LEFT(matchId, 8) AS matchPrefix, COUNT(*) AS participants,
       SUM(won) AS winners, MAX(lineCount) AS maxLines, MAX(completedTasks) AS maxTasks
FROM daily_match_results WHERE game = 'Bingo' GROUP BY matchId;
```

对账时的判读要点：

- **事件序号连续性**：正常新局的事件序号从 1 连续递增到 `lastEventSeq`，终局交还后恰好有一条 `RELEASED`。尚未发出 `PREPARE` 即取消的场次允许零事件且已释放；历史迁移回填的记录没有补造事件；进程崩溃失去原运行对象时，恢复流程仅用匹配的终态凭据跨过缺口对账，不能把崩溃恢复场次的总行数套用于正常连续性检查。
- **Redis 流与死信**：在隔离 Redis 对 `<namespace>:world:events:<workerId>:<slotId>` 与 `<namespace>:world:commands:<workerId>:<slotId>` 执行 `XINFO GROUPS`，存在 pending 时再执行 `XPENDING` 排查最长空闲时间、投递次数和消费者，并检查对应死信流。流长度包含历史条目不要求归零，但新局不应新增按场次永久留存的 manifest 键。
- **回程租约键**：对 `<namespace>:world:lobby:<workerId>` 跨越至少一个 4 秒周期多次执行 `PTTL`，正常 `REMOTE` 空闲时应持续续期（缺失或永久不过期均不允许触发回程）。如果超过 10 秒仍处于等待回程，优先查看 `Bingo returns pending` 日志、登录入口和代理目标，确认转服后原场次人员是否真正离开了 Worker 后端。
- **磁盘状态文件**：检查 Core 待写事务列表以及 Worker 目录下的 `slots/bingo/outbox/` 与 `slots/<slotId>/matches/*.claim`；`slots/bingo/matches/settled/*.receipt` 是长期去重凭据，随历史局保留，切勿手工清空。新进程就绪后仍需核对旧场次实际释放与下一局可准入，不能单凭命令送达、进程存活或目录改名判定恢复完成。

### 监督进程与真实换图

在 Linux 环境下运行 `WorkerWorldSupervisorTest`，使用真实 `WorkerWorldRetirement.prepare()` 生成交接文件并用临时子进程模拟最后落盘、退出与重启，同时验证旧版硬链接交接的设备号与 inode 校验、SIGTERM 正常转发、子进程彻底退出前不移动目录，以及收到正常停服信号时不自发重启。

集成联调时，使用 [world-reset-loop.sh](../../scripts/world-reset-loop.sh) 包装隔离 Folia 启动命令：

1. 连续自然跑完两局，每轮核对真实离服、三维度世界 UUID 全部换新、原场次 `RELEASED` 和退役代异步清理，确认正常热换代全程不重启 JVM，并按 [速通猎人与双槽轮换](06-lifecycle-regression.md#速通猎人与双槽轮换) 复核另一槽位的连续性。
2. 在隔离夹具中模拟某一维度关闭失败，确认整代目录保留原状；只要另一槽仍在比赛或等待区仍有人在线，绝不触发重启。待双槽均空闲且全服 0 人后，核对写入 `.cc-world-restart`、进程退出、脚本清理并重新拉起、两槽恢复就绪以及遗留占用对账完成。普通停服不能自发重启，且严禁向生产目录写入模拟标记。

## 发布验收与留证

生产或预发环境每次重启前，都必须确认 `cc-core` 与 `worker` 的 `list` 以及代理的 `glist` 全部为 0，确保无进行中比赛和在途世界交还，再按 [升级与回退](../01-getting-started/02-world-remote-architecture.md#升级与回退) 顺序执行。验收记录应涵盖两端启动计数、更新目录处理、当次启动日志、远端控制就绪、卡池实际保留与排除数、数据库迁移状态、回程键续期、消费组状态和延迟指标。线上只做启动、配置、队列与连通性验收，后续自然场次再按原场次对账，严禁把隔离试赛当成生产实战或拿小规模客户端推算 64 人容量。
