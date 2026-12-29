# Bingo 回归与排障

本手册提供宾果飞速在 Core 本地 `LOCAL` 与 Folia Worker 跨服 `REMOTE` 两种模式下的回归流程、故障注入检查表和只读对账 SQL。用同一张可核算题卡、同一组 UUID 和同一套规则预设，先跑本地模式，再跑远端模式，逐项核对完成顺序、个人交易流水和最终摘要。

架构与计分规则见 [Bingo 共享引擎与 Folia Worker 开发准则](../04-development/10-bingo-development.md)。遇到问题时，先按现象跳到对应章节：

| 常见现象 | 优先排查章节 |
| --- | --- |
| 玩家已连代理但迟迟未进比赛，或正式赛报到场不足 | [业务回归矩阵](#业务回归矩阵)、[受管测试会话](#受管测试会话)、[到达与死亡竞争](#到达与死亡竞争) |
| 积分明细、单线或双线连线分与预期不符 | [固定一张可核算的卡](#固定一张可核算的卡)、[16 队并发计分](#16-队并发计分)、[只读核查](#只读核查) |
| 赛后槽位被锁，无法开启下一局 | [故障矩阵](#故障矩阵) 中的 outbox、交还凭据与世界代次，以及 [只读核查](#只读核查) |

记录验收结论时，写清每项来自自动化测试、隔离原生服、只读核查还是尚未执行。临时探针和脱敏报告统一放在 `/tmp`。

## 隔离环境与自动化命令

> [!WARNING]
> 严禁向生产环境或线上存储注入断电、断网、伪造消息、刷物品或主动试赛。

1. **搭建隔离拓扑。** 准备独立的 Paper、Folia、BungeeCord 代理、世界根目录、服务名和合成测试账号，仅监听回环地址或封闭网络，并配备独立的 MariaDB 与 Redis。协议客户端实验和 Maven 集成测试也要分开数据库和 Redis 命名空间。
2. **固定环境基线。** 记录构建提交号、JDK、Paper/Folia 与 PacketEvents 版本、地图与规则配置、世界复用开关和初始数据库行数。Core 与 Worker 必须来自同一次提交，按 [世界重置接入](../../world/world-worker/README.md#世界重置接入) 准备监督脚本，确认世界退役目录归属本次临时服。
3. **跑完定向回归与全量打包。** 按 [测试体系与验证层次](../04-development/02-testing.md) 注入隔离 MariaDB 和 Redis 连接串。排障时可先跑定向套件，交付前执行完整打包与静态检查，并核对集成测试没有被跳过：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am test \
  '-Dtest=Bingo*,DefaultBingo*,RemoteBingo*,RemoteWorld*,FormalTransferGateTest,MineHunt*,TaskGenerator*,TaskPool*,Worker*,DurableEventOutboxTest,ScoreJournalTest,Daily*,Redis*,TestWebLeasesTest,TestSession*,TestIdentity*,TestAuth*,TestLease*,TestBot*' \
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

4. **按顺序切换模式。** 先在 `LOCAL` 跑通核心玩法，等所有场地空闲后再切为 `REMOTE`。跨服启动顺序为先启 Worker、再启 Core，核对代理服务名、Redis 命名空间、消费组和后端连通性。只有受管测试会话需要两端开启 `test.enabled` 并使用签名租约，普通手动局和正式赛无需开启测试入口。
5. **统一单局留证。** 每轮记录 `matchId`、`epoch`、状态时间线、最后事件与完成序号、活动占用、三维度世界 UUID、队伍得分、数据库增量、回程人数和实际释放状态。不要把测试时调短的时长当作默认配置。

## 固定一张可核算的卡

在隔离服选用已配好的 `area` 预设，准备 2 支队伍和 2 名观众：红队 2 人、蓝队 1 人。在 `config/games.yml` 中把 `games.Bingo.rules.card-width` 设为 `3`，保持 `games.Bingo.scoring` 默认分值不变。默认单格阶梯分为 60、50、40、30、20、10；连线分前 4 条每条每人 50 分，之后每条每人 25 分。

将以下 9 项保存为临时卡池 `games/bingo/cards/check.yml`，把 `games.Bingo.rules.cards.selected` 设为 `check`。清空该池的难度表选择，确保 `MEDIUM` 权重非零，启动后从日志确认正好载入 9 项：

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

在 `LOCAL` 和 `REMOTE` 模式下各执行一遍：

1. **开赛与观战准入。** 执行 `/cc game start bingo area all` 开赛，进入可观赛阶段后让两名观众执行 `/cc spectate bingo area`。核对名册、游戏模式、代理转服与到达状态。倒计时结束后确认每名参赛者拿到卡片，观众只看汇总视图。确认准备阶段、受管旁观或原版旁观模式下获得目标物品都不计分。
2. **依次完成全部 9 格。** 先核对本局生成的实际格号与题型。若有格子转为合成题，按实际题面操作；需要固定排布时指定随机种子。让红队 1 人依次满足全部 9 格，按服务端实际接受的顺序记录，不要把物品进背包的顺序直接当作完成顺序。
3. **核算总分与消息顺序。** 默认分值下，红队应得 **1,140 分**，蓝队 0 分：
   - 单格分：9 格全为首抢，9 × 60 = 540 分。
   - 连线分：3×3 全卡共 8 条线，前 4 条各 50 分、后 4 条各 25 分，每人得 300 分；红队 2 人共得 600 分。单人队独占全卡则为 840 分。
   - 消息与账本：所有在场客户端恰好收到 9 条完成消息，且第 9 条一定早于胜利提示。由于是手动 `GAME` 局，正式交易表行数和总分增量均为 0。
4. **复测抢格与重连。** 另开一局，让两队先后完成同一格，确认首抢 60 分、次抢 50 分，同队另一名成员重复满足同一格不加分。测试参赛者右键副手卡片后断线重连，核对原题卡、位置、进度基线和队伍完整恢复。让一名观众反复退观再重观，确认旧回执不会误转走新连接。
5. **恢复默认配置。** 撤回临时卡池，恢复默认卡池、地图参数与难度表。确认默认卡池能正常生成，抽查题型转换、维度筛选和换题条目，最后关闭临时服务与客户端。

## 事件与统计的九格复测

沿用 3×3 配置，在本地与远端使用下方独立卡池，专门验证事件订阅、累计进度和载具路程统计。对照两组阵容：一组是两支单人队，另一组是一支两人队加一支单人队，每组另配 2 名观众。下方 `FRUIT` 是测试组名，正式卡池使用自定义组名时要在语言文件里补充对应翻译：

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

按六步逐项验收：

1. **校验真实事件注册。** 对照 `BingoEventTrigger` 和 [事件题的准入与路由](../04-development/10-bingo-development.md#事件题的准入与路由)，在 Bukkit 运行时注册表中确认本地 `BingoSession` 经 `EventScope` 绑定的 `BingoEvents`、`ScopedEventRouter` 以及远端 `WorkerListener` 都注册了 `BingoObjectiveListener` 的全部事件方法。逐项核查事件类型、优先级、取消过滤和卸载清理，仅靠反射查看类声明不算通过。
2. **食物事件与换题保留。** 让选手触发被取消的吃饼干事件，另让真实旁观者吃饼干，两者都不能改动格子状态或已吃集合。选手真实吃饼干只完成单项，再吃苹果才完成 `eat_all`。同步复测调换顺序、重复吃同一食物和吃无关食物。触发换题时，系统必须保留已吃集合，并按新成员列表重新判定。
3. **山羊角与烟花弩。** 分别测试吹响山羊角和发射烟花弩，核对对应事件和唯一完成提示。普通手持烟花、未成功发射或被取消的动作均不得触发。
4. **矿石统计基线与合并。** 为测试账号设置非零赛前统计基线，确认赛中挖 1 个普通铁矿不达标，再挖 1 个深层铁矿后合并达标。隔离服可在实体线程调整统计值辅助验证基线，但不能替代真机开采。同时确认下一局不继承上局采矿计数。
5. **划船路程统计。** 同一选手在同一艘船上分段往返，确认被取消移动和传送位移不计入里程。实划 9.5 格不完成，再补 0.5 格恰好完成一次。对照玩家位移、载具位移与原版统计三个来源，并用 `BingoStatisticsTest` 确认 100 次无关移动不触发多余统计读取。
6. **不同制胜顺序与清理。** 分别以“补齐三种花制胜”和“补齐划船制胜”跑两局，确认全员都在收到 9 条完成消息后才见胜利提示，单人队全卡 840 分、两人队全卡 1,140 分，赛后全员回厅，下一局可立即开启且旧回调不再触发。

负例验证覆盖未知触发器、单次事件配 `count: 2`、`eat` 缺参数、`wear_duration` 配非法材质、群系或食物成员重复导致不足，以及同类变奏卡的非法后续批次。对应单测见 `BingoContentCatalogTest`、`RemoteBingoContentTest`、`BingoObjectiveListenerTest`、`BingoCompletionScoreTest` 和 `WorkerObjectivesTest`。

## 业务回归矩阵

| 场景 | 操作方法 | 通过标准 |
| --- | --- | --- |
| 本地准备与中止 | 移除介绍点，分别在准备、散布和最终倒计时中止并同图重开 | 介绍回退到出生点，准备严格等够配置秒数，旧任务不给新局发卡、传送或启旧时钟 |
| 正式与手动分批转服 | 在 `REMOTE` 下用 16 队跑 `GAME` 或 `EVENT`，依次测试全员到齐、部分超时但每队至少 1 人且总到场率满 90%、整队缺席或总到场率不足 90% | `FormalTransferGate` 按队分批转服，默认 `world-games.formal-transfer.max-in-flight` 为 8，每次等 35 秒、最多 3 次、停滞 45 秒、总上限 240 秒。全员到齐立即 `START`；满足缺员阈值触发 `START_SHORT` 并提示管理员，在途玩家继续完成进入；仍不满足则以 `formal-arrival-shortfall` 中止，并核对 `FORMAL_TRANSFER` 日志 |
| 名册晚到 | 保留成员离线状态启动 `GAME` 或 `EVENT`，在安置中和进行中陆续重连 | 离线成员不阻塞开局；转服期重连由门控接管排队，已落地玩家恢复本人题面与位置 |
| 日常与测试必到超时 | 在 `DAILY` 或 `TEST` 故意缺席一名必到者，模拟代理目标不可达或转服未落地 | 进入 `READY` 后到达倒计时持续运转，仅收到 `PLAYER_ARRIVED` 才计到达；超时后以 `arrival-timeout` 干净释放，下一局可正常开赛 |
| 正式双轮交接 | 用隔离赛程对同一地图连跑两轮 `/cc event start bingo area all`，首轮保留选手与部分观众，次轮后全员回厅 | 轮间不重建世界，前任凭据指向后继，两轮名册与分数不串写；终局回厅后换新三维度，正式交易数、ID 和总额精确匹配 |
| 日常连线模式 | 经 `/cc play` 投票进入连线模式，让一名非同小队队友中途退出，另测 3 线、同格双线和全零结局 | 达成目标前留场者继续计线，退出者无后续增量，规则胜者优先，全零结局不造推测胜者，正式积分表不变 |
| 背包与状态观察 | 套装拆放主包与副手、准备赛前已有进度与非零统计、离线穿戴、载具往返穿插传送 | 单次扫描即可判定全套，无关进度保留，新题初始化一次，原版统计只读，失格期间无累计，往返计入而传送不计，载具补偿不重复 |
| 题面与双语绘制 | 用中英文遍历默认卡池全部七类题型，固定清单经二进制编解码在 Folia 注册表预校验并绘制 | 核对名称、说明、样式、图标、数量、发光与遮罩；缺字段和非法后续批次在 `PREPARE` 拒绝；画布调用外还须目视核对像素与排版 |
| 奇遇变体 | 依次覆盖差异卡重连、变奏跨批、视差菜单与地图、连锁邻接、终局最后一格与合作同步 | 按逻辑格判定，已完成格不被换题，原题延迟事件失效，菜单不泄露未揭晓格，锁定最后可用格后及时结束 |
| 截止时间与平分 | 用确定性时钟在截止前 1 tick、整点、整点后 1 tick 注入完成，并延后全局 UI 刷新 | 仅 `observedGameTick < durationSeconds * 20` 可入账，远端重放同样拒收超时事件；同分先比 tick 再比计分队号 |
| 旁观与连接交错 | 交错增删观众、断线重连、原版旁观、隐身、跨维度与轮间退出 | 旁观无计分资格，Tab 始终完整；旧连接、旧席位或已中止场次的消息全部失效，详单见 [旁观与玩家可见性验证](02-spectator-visibility-validation.md) |

## 受管测试会话

受管测试会话用于验证 16 队 × 4 席共 64 个连接的准入、认证、结算和世界回收流程，应与普通手动局、正式双轮和 [Bingo 容量与性能验证](03-bingo-performance-validation.md) 分开记录。验证前使用默认卡池与难度表，保持三维度重建开启，记下隔离库中正式玩家、队伍、成员、积分、日常战绩行数以及当前三维度世界 UUID。

1. **开启入口与权限。** 在 Core 和 Worker 两端显式开启 `test.enabled`，为命令发送者单独授予 `cc.test.automation`。该权限默认关闭且不随管理员继承，连控制台发送者也要核对。确认代理和后端连接容量充足，租约有效期覆盖排队、回厅与下轮重连，身份链路见 [身份与 UUID](../06-unattended-testing/01-game-test-research.md#身份与-uuid)。
2. **创建单局并接入 64 席。** 执行 `/cc game test single start bingo area default EASY NONE`，签发租约后用 [协议客户端](../../harness/protocol-client/README.md) 先连 1 个账号验证登录，再扩到 64 席。离线夹具也必须走完 AuthMe 与 AuthBridge 确认；日志、示例和报告中严禁泄露原始签名值。
3. **就绪检查与开赛。** 等 `/cc game test status` 同时满足 `READY`、`bound=64` 和 `transient teams=16` 后，再执行 `/cc game test run`。会话进入 `RUNNING` 可以早于 Worker 收到清单，另需核对本场 `READY`、64 个唯一选手实际到达以及 `STARTED` 事件。入场超时排查见 [排查日常局或测试局入场超时](../01-getting-started/02-world-remote-architecture.md#排查日常局或测试局入场超时)。
4. **单局对账与清理。** 按题卡完成数格，并让同队第二人重复满足其中一格，核对 `TASK_COMPLETED`、带 `testRun=1` 的隔离交易和测试榜单，确认正式表零增量。确认 `FINISHED` 后回厅重连、三维度 UUID 全部换新、`RELEASED` 以及 `workerReleased=1`。自然结束时会话停在 `COMPLETED` 供读数，读完 Harness 报告后执行 `/cc game test stop --confirm`，确认状态回到 `NONE` 且正式数据未变。
5. **准备双轮测试赛程。** 先确认前一会话未清完时无法建新会话。清理完成后，在隔离 Core 数据目录创建 `config/test/events/bingo-return.yml`，执行 `/cc game test event start bingo-return` 并重新签发接入：

```yaml
rounds:
  - { game: bingo, map: area, difficulty: LITE, remix: NONE }
  - { game: bingo, map: area, difficulty: NORMAL, remix: NONE }
```

6. **双轮核对。** 每轮分别核查清单、64 人到场、难度、回程与世界交还。`TEST_EVENT` 每轮结束全员回厅，第一轮完成后 64 人重新通过认证，沿用原 16 支临时队并保留累计成绩进入第二轮；第二轮必须获得全新场次和全新三维度世界。终局执行 `stop --confirm`，确认临时身份和临时队全部清除，可以开启新会话。
7. **全自动受管跑通。** 使用 [Core 受管运行](../../harness/protocol-client/README.md#core-受管运行) 以 8 进程 × 8 人固定 `bingo` 跑完双轮，等异步签发全部完成再接入客户端。核对 64 个唯一身份依次经历两次 `PREPARATION → COUNTDOWN → PROGRESS → END`。在无断线注入且每次回厅需重认证的夹具下，每人应记录 5 次 PLAY 和 3 次认证提交。按 `phaseTransitions` 切分每人的 `scoreHistory`，两个 `END` 段都必须有服务端真实分数更新；只有目标创建或移除不算结算可见。
8. **全场证据与负例夹具。** 确认汇总报告中 `PROGRESS` 阶段的移动、物品使用、实体交互、任务机制、物品更新和计分板反馈均为正数。即使队友就在交互范围内也要有真实移动，同一轮动作与反馈分散在不同分片进程时同样通过。另用脱敏夹具反向校验：零移动、动作仅发生在等待阶段、只有目标移除、缺失分片或期望包数超过总数时，校验器都必须判失败。全场汇总不能替代上一步的逐人逐轮核查。
9. **双端闭环收尾。** 记录两端 `matchId + epoch`、测试 `runId`、任务格与连线，逐轮核对测试交易数、去重交易数和总分。客户端计分板可能只刷新行序，不能拿来反推账本。确认进入 `COMPLETED` 后停止文件生成、所有分片写完报告、关闭的始终是原会话 ID，最终回到 `NONE` 且正式数据与基线一致。

### 三阶段重连

双轮自然跑通后，换全新的会话与停止文件路径，在 [Core 受管运行](../../harness/protocol-client/README.md#core-受管运行) 环境变量基础上追加以下参数，验证 64 人在三个阶段共 192 次断线重连。延迟与重试间隔按隔离服实测调整：

```bash
export CC_TEST_DISCONNECT_PHASES=PREPARATION,PROGRESS,END
export CC_TEST_DISCONNECT_DELAY_MS=1100
export CC_TEST_RECONNECT_ATTEMPTS=6
export CC_TEST_RECONNECT_DELAY_MS=2400
```

按六项标准验收：

1. **三阶段覆盖。** 每名 Bot 在每个目标阶段只注入一次，64 人共 192 次。每人 `reconnectHistory` 均含三个阶段，每条记录 `uuidBefore` 与 `uuidAfter` 非空相等，重连后世界就绪并收到队伍资料。正常跨服切换产生的 PLAY 不混算为重连，主动中止与注入断线分开统计。
2. **逐连接服务端认证闭环。** 按玩家和单次连接核对服务端日志。在每次回 Core 都要过 AuthMe 的夹具中，单局三次断线每人应有 4 次 Core 登录；双轮首局三次断线、次局不注入时，每人应有 5 次 Core 登录，全员共 320 次。逐条核对“加入 Core、AuthMe 确认、离开 Core”闭环，缺失、确认晚于离服或沿用旧连接结果均判失败。`authDialogSubmissions` 只记客户端提交，最终以服务端确认事件为准。
3. **认证竞态负例。** 覆盖未确认离开、晚到批准、重新预登录后旧连接退出、失效超时任务和临时缓存冲突，防止测试身份污染正式缓存，确保旧回调不初始化新玩家、不触发重试转服、不改写新席位。对应单测见 `PlayerListenerTest`、`TestSessionLifecycleTest` 和 `TestSessionManagerTest`。
4. **准备期长耗时散布重连。** 让安全点搜索超过 10 秒，确认准备期重连的 Bot 留在等待区而不是被反复踢回大厅。全员安置完成后仍走完最终倒计时，`PLAYER_ARRIVED` 不因重连重复上报。
5. **进行期与结算期状态延续。** 进行阶段断线前先完成一格，重连后先重复同一格确认不加分，再完成新格或连线，核对题卡、队伍与历史进度未丢失。结算阶段断线前必须已收到本轮 `END` 分数更新，不能用回厅后侧栏充数。双轮时确认第二轮全员顺利进场且最终回到 `NONE`。
6. **清理环境变量。** 测完立即清除上面四个 `CC_TEST_*` 变量，避免影响后续自然运行。

### 16 队并发计分

在隔离服使用 3×3 的 `POINTS` 题卡与默认分值，验证 16 队 × 4 人并发抢格与双线同时完成的精确入账。执行前确认没有其他批次在写测试积分，按本轮 `matchId + epoch` 与测试交易对账。

**实验一：单线并发抢格**

选一条全由物品任务组成的直线，让每队前 3 人分别持有线上 3 项物品，第 4 人重复持有与第 1 人相同的物品，其余进度不变：

| 核对维度 | 预期结果 |
| --- | --- |
| 单格判定 | 64 次持有中拦截 16 次队内重复，接受 48 格。每格 16 队独立排位：前 5 名依次得 60、50、40、30、20 分共 200 分，后 11 队各 10 分共 110 分，单格合计 310 分，三格共 930 分 |
| 连线奖励 | 16 队各完成 1 条线，每队 4 人每人 50 分，共 64 笔合计 3,200 分 |
| 数据库入账 | 每队 3 笔单格加 4 笔连线共 7 笔，全场 **112 个唯一交易 ID、4,130 测试分**；按 10、20、30、40、50、60 分统计笔数依次为 33、3、3、3、67、3 笔，每名队员至少 1 笔；正式积分与日常战绩零增量 |

**实验二：单格同时补齐两条线**

按从 0 开始的行优先编号选定 3×3 题面，先让每队 4 人持有第 2、3、5、6 格物品。确认服务端已接受 64 格且连线数为 0 后，统一发放第 4 格物品，同时补齐 3、4、5 所在的中间横行与 2、4、6 所在的右上到左下对角线，其余格保持未完成：

- **单格分**：16 队各完成 5 格，共 80 格，每格 310 分，合计 1,550 分。
- **双线分**：两条线在同一格同时达成，每名队员获得 1 笔 100 分，即将两条线各 50 分合并落账，64 笔合计 6,400 分。核对累计线数与交易 ID，既不能只按单线发 50 分，也不能整批重发。
- **数据库入账**：每队 5 笔单格加 4 笔双线共 9 笔，全场 **144 个唯一交易 ID、7,950 测试分**。按 10、20、30、40、50、60、100 分统计笔数依次为 55、5、5、5、5、5、64 笔。

### 受管会话负例

以下四类负例仅在隔离环境逐项执行，每次从干净会话开始。外部签发接口可用测试替身控制延迟和返回值，并在报告中标明替身范围：

1. **控制权归属。** 移除操作者的 `cc.test.automation` 权限，确认控制器直接报错且不预配账号。创建并关闭会话 A 后创建会话 B，携带会话 A 的 ID 分别发送 `lease web`、`run` 和 `stop --confirm`，命令格式见 [受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)。三条请求全部被拒且不影响会话 B，旧协调进程也不能清理或停用会话 B 的账号。
2. **异步签发失败与迟到回放。** 延迟签发返回期间保持零登录。分别模拟 HTTP 503 和批次末份数据与名册不符，确认整批原子失败、不留下前 63 份半生效身份，自动控制器以退出码 2 退出并关闭会话。另让开发者替换并归还 1 个席位，回放替换前发起的迟到签发结果，确认旧批次被丢弃，重新申请只补签当前缺席的 Bot，其余已认证身份不变。
3. **转服途中止。** 在部分玩家已上报 `PLAYER_ARRIVED`、其余玩家仍在转服途中时执行 `stop --confirm`。会话保持 `STOPPING` 直到收到真实交还。对照代理、Core 与 Worker 连接总数，确认已到达和迟到的撤销测试连接都会直接断开，不陷入反复回厅死循环，普通玩家与开发者按正常路径处理。确认旧局只中止一次、三维度换新、出现 `RELEASED` 并回到 `NONE`。这类运行记为预期中止，不计自然成功。
4. **Core 进程意外丢失。** 另开一局，在全员到场的倒计时阶段强杀隔离 Paper，同时保留数据库、身份预留与 Worker。等大厅租约失效后重启 Core，确认它按持久化清单和预留身份恢复撤销逻辑，失效 Bot 无需等回厅即可安全断开，原代次顺利对账交还，无重复积分和残留临时队。损坏或归属不符的清单不作强制断开名单，下一场可正常开启。

## 到达与死亡竞争

- 分别在 Worker 未收到名册前、跨服传送途中以及 `PlayerDeathEvent` 同 tick 注入断线。确认玩家重连后先完成原生复活，再进入当前代次的安全落点，绝不保存或回传尸体坐标。
- 让玩家在观战状态下离线直至比赛结束再连回 Core。确认所有受管标记均已清除，大厅无飞行、永久无敌、隐身或题卡残留；核对个人交易 ID 和已完成格，重连不触发重复得分。
- 暂停 Redis 消费后再恢复，对比控制命令超时与阻塞读超时，观察带抖动的退避重试与日志限频，确认消息按原序重投、唯一交还且下一代可重新准入。

## 故障矩阵

破坏性注入仅在可丢弃的隔离环境执行。优先用对应 JUnit 测试替身精确触发失败时点；凡涉及原生调度、磁盘持久化、代理路由或世界交接的改动，必须再用真实服务复核。

| 注入场景 | 必须观察到的行为 | 对应单元测试 |
| --- | --- | --- |
| 首次 INSERT 未返回即取消，或清单发布失败 | 原预留立刻转为已取消且已释放，不悬空等待准备回执 | `RemoteWorldReleaseTest` |
| 正式分批转服超时、重连插队、缺员开局与到场不足 | 按队限流重试，满足每队至少 1 人且总到场率达到 90% 时 `START_SHORT`，否则停滞或总超时后 `ABORT`；转服期重连由门控接管 | `FormalTransferGateTest` |
| 重发 `PREPARE`、投递迟到 `ABORT`、准入构造抛错 | 同场只占一次世界，拒绝路径可终结，不误杀当前活动局 | `WorkerMatchRegistryTest`、`WorkerMatchJournalTest` |
| 重复事件、同 ID 改字段、错 Worker、乱序投递 | 相同观察不重发奖励，合法事件严格按序落库，永久冲突被隔离 | `RemoteWorldInboxTest`、`RemoteWorldStoreTest` |
| Redis 断连、写 outbox 途中失败 | 本地持久化先于网络发布，恢复后沿原序号续发；写入失败不跳过缺口发后续事件 | `DurableEventOutboxTest` |
| SQL 事务响应丢失、首次预写失败 | 已提交事务重投时补齐本地确认，冻结批次真实落盘后才结赛，无重复积分 | `RemoteWorldStoreTest`、`ScoreJournalTest` |
| 整片扩展区不合格、另一区存在安全地面 | 每队只耗一份搜索额度，单次请求只查同一区块，不合格排回队尾；16 队落点在两轴 `[-5000, 4999]` 内互距不小于 1,024 格且分属不同 512 格分区 | `WorkerScatterPlanTest`、`WorkerTeamScatterServiceTest`、`SafeScatterServiceTest` |
| 所有候选区均无效、区块请求被拒、缓存命中同步回调 | 不借用公共出生点，地形耗尽与世界加载错误分开报错；不递归爆栈，最多 4 个并发请求，旧结果不重开比赛 | `WorkerTeamScatterServiceTest`、`SafeScatterServiceTest` |
| 暂停散布或延迟传送直至到达超时后放行 | 终局状态唯一确定，迟到旧请求不能改动新场位置、背包或时钟 | `BingoArrivalsTest`、`WorkerPreparationTest`、`WorkerArrivalsTest` |
| 搜安全点超过 10 秒，准备期断线并在搜索期重连 | 重连者留在等待区，待安全点全就绪后按当前连接统一发卡传送；旧实体迟到不中止比赛，现连接真失败仍中止 | `WorkerPreparationTest`、`WorkerTeamScatterServiceTest` |
| 退场清理失败一次、回程已发但玩家仍在服 | 触发退避重试，仍有选手在服不提前重置；等待期间本槽拒接无关场次，另一槽独立准入 | `WorkerReleaseTest` |
| Worker 赛中异常退出 | outbox 重放、旧占用中止、监督脚本重置、新进程就绪且旧场无法复活 | `WorkerMatchJournalTest` |
| Core 赛中退出、启动登录延迟、热重载禁用宾果 | 原场中止或恢复对账，Core 登录就绪前不转回，恢复后回厅；切回 `LOCAL` 若有遗留占用则保留 Redis 至交还完成 | `RemoteWorldReleaseTest`、`WorkerMatchRegistryTest` |
| 双轮交接中止、前后轮凭据错配、旧清理迟到 | 后继不能越权接管，前任完整释放与成功交接两种结局互斥 | `WorkerMatchRegistryTest`、`RemoteWorldReleaseTest` |
| 监督脚本收到孤立标记、副本、符号链接、非法后缀、截断或多余行、双目录并存 | 临时目录运行仓库脚本返回退出码 74，不拉起子进程且不改原路径；真实凭据在正常改名与改名后中断恢复各成功一次 | `WorkerWorldSupervisorTest` |
| 三维度只换部分 UUID、改动复用开关、无凭据同前缀目录 | 不误判旧世界已换新，不误删无归属目录；仅合法新三界或双方允许复用时才交还 | `WorkerWorldRetirementTest`、`WorkerMatchJournalTest` |
| 转服在途撤销、原 Core 丢失、历史清单损坏 | 迟到撤销测试身份安全离服，缺匹配凭据时仅走普通中止，不误伤其他玩家 | `WorkerMatchSessionTest`、`RemoteWorldReleaseTest`、`RemoteWorldStoreTest` |
| 旧会话 ID 控新会话、末份租约错配、开发者归还席位、异步签发失败 | 旧请求零副作用，失败批次无半生效，当前会话支持按缺席补签 | `TestSessionControlTest`、`TestWebLeasesTest` |
| 延迟最后一格的实体消息 | 结算阶段保留已确认聊天，停止后不再补发旧提示；中止、离服与换局后回调全部失效 | `WorkerResultDisplayTest` |

## 只读核查

在已完成数据库迁移的隔离库中执行以下只读 SQL，核对迁移状态、远程场次交还、事件连续性和测试积分隔离，并与 Worker 磁盘上的占用文件及待发事件交叉比对：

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

对账判读要点：

- **事件序号连续性**：正常新局的事件序号从 1 连续递增到 `lastEventSeq`，终局交还后恰好有 1 条 `RELEASED`。发出 `PREPARE` 前即取消的场次允许零事件且已释放。进程崩溃失去原运行对象时，恢复流程只凭匹配的终态凭据跨过缺口对账，不要拿崩溃恢复场次的总行数套用正常连续性规则。
- **Redis 流与死信**：对 `<namespace>:world:events:<workerId>:<slotId>` 与 `<namespace>:world:commands:<workerId>:<slotId>` 执行 `XINFO GROUPS`。存在 pending 时再用 `XPENDING` 查最长空闲时间、投递次数和消费者，并检查对应死信流。流长度包含历史条目不必归零，但新局不应留存按场次永久存在的清单键。
- **回程租约键**：对 `<namespace>:world:lobby:<workerId>` 跨至少一个 4 秒周期多次查 `PTTL`。正常 `REMOTE` 空闲时应持续续期，缺失或永不过期均不触发回程。超过 10 秒仍在等回程时，优先查 `Bingo returns pending` 日志、登录入口与代理目标，确认原场次人员是否真正离开 Worker。
- **磁盘状态文件**：核对 Core 待写事务列表及 Worker 目录下的 `slots/bingo/outbox/` 与 `slots/<slotId>/matches/*.claim`。`slots/bingo/matches/settled/*.receipt` 是长期去重凭据，随历史局保留，切勿手工清空。新进程就绪后仍须核对旧场次实际释放和下一局可准入，不能单凭命令送达、进程存活或目录改名判断恢复完成。

### 监督进程与真实换图

在 Linux 环境下运行 `WorkerWorldSupervisorTest`，用真实 `WorkerWorldRetirement.prepare()` 生成交接文件并以临时子进程模拟最后落盘、退出和重启。同时验证设备号与 inode 校验、SIGTERM 转发、子进程彻底退出前不移目录，以及收到正常停服信号时不自发重启。

集成联调时，用 [world-reset-loop.sh](../../scripts/world-reset-loop.sh) 包装隔离 Folia 启动命令：

1. **正常热换代。** 连续自然跑完两局，每轮核对真实离服、三维度世界 UUID 全部换新、原场次 `RELEASED` 和退役代异步清理。确认正常热换代全程不重启 JVM，并按 [速通猎人与双槽轮换](06-lifecycle-regression.md#速通猎人与双槽轮换) 复核另一槽位的连续性。
2. **异常兜底重启。** 在隔离夹具中模拟某一维度关闭失败，确认整代目录保留原状。只要另一槽仍在比赛或等待区仍有人在线，绝不触发重启。待双槽均空闲且全服 0 人后，核对写入 `.cc-world-restart`、进程退出、脚本清理并拉起新进程、两槽恢复就绪及遗留占用对账完成。普通停服不能自发重启，严禁向生产目录写入模拟标记。

## 发布验收与留证

生产或预发环境每次重启前，必须确认主服与世界服的 `list` 以及代理的 `glist` 全部为 0，确保无进行中比赛和在途世界交还，再按 [升级与回退](../01-getting-started/02-world-remote-architecture.md#升级与回退) 顺序执行。

验收记录涵盖两端启动计数、更新目录处理、当次启动日志、远端控制就绪、卡池保留与排除数、数据库迁移状态、回程键续期、消费组状态和延迟指标。线上只做启动、配置、队列和连通性验收，后续自然场次再按原场次对账，不要把隔离试赛当成生产实战，也不要拿小规模客户端推算 64 人容量。
