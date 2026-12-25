# Bingo 回归与排障

同一张可核算的题卡先跑 Core 本地局，再跑远端 Worker。用同一组 UUID、规则和预设比较完成顺序、个人交易和最终摘要。规则见[Bingo 开发准则](../04-development/10-bingo-development.md)。

| 症状 | 首先核对 |
| --- | --- |
| 已连接代理却无法参赛 | [受管会话](#受管测试会话)与[到达竞争](#到达与死亡竞争) |
| 分数与预期不符 | [固定卡](#固定一张可核算的卡)、[16 队并发](#16-队并发计分)与[只读核查](#只读核查) |
| 终局后不能再开 | [故障矩阵](#故障矩阵)中的 outbox、原始交还凭据和世界代次 |

注明自动化、原生验证、只读复核或未执行。临时探针和脱敏报告归 `/tmp`。

## 建立隔离环境

1. 使用独立 Paper、Folia、代理、世界根目录、服务名和合成账号。绑定回环或封闭网络，独立 MariaDB 和 Redis。客户端实验与 Maven 集成测试也要分库、分命名空间。禁止在生产注入断电、断网、伪造消息、刷物品或主动试赛。
2. 记录提交、JDK、服务端和发包库版本、地图、规则、世界复用开关及基线总数。两端从同一提交构建，使用生成的配置按需合并。按[Worker 世界重置接入](../../world/world-worker/README.md#世界重置接入)准备监督流程。确认退役目录都属于本次临时服。
3. 用[测试组织](../04-development/02-testing.md)所列的隔离数据库账号和地址。定向命令用于定位问题，交付前恢复全量检查。确认数据库和 Redis 集成用例实际执行，核对跳过原因。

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

4. 先在 `LOCAL` 验证。空闲时切换 `REMOTE`，先启动 Worker 再启动 Core。核对登录入口、Redis 名称空间、命令与事件消费组、代理注册名及实际后端状态。测试模式需要两个进程都明确启用并使用有效租约。普通手动局无需启用该入口。
5. 每轮记录 `matchId`、`epoch`、状态时间线、最后两种序号、活动占用、世界 UUID 集合、队伍分、数据库增量、回程人数和实际释放。只用同一局的证据。测试改短的时间参数不能当作默认值。

## 固定一张可核算的卡

隔离服使用已配置的 `area` 预设，先建两队三位参赛者，红队两位、蓝队一位。另用两位未参赛者动态观赛。在隔离的 `config/games.yml` 中设置 `games.Bingo.rules.card-width: 3`，保留 `games.Bingo.scoring` 默认单格和连线分。下列内容保存为临时卡池 `games/bingo/cards/check.yml`，`games.Bingo.rules.cards.selected` 填 `check`。清空该测试池的难度表选择并确认 `MEDIUM` 权重非零。核对日志确实载入九项。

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

1. 运行 `/cc game start bingo area all`。两名观众在场次可观赛后分别执行 `/cc spectate bingo area`。核对名册、模式、转服与到达。观察倒计时，参赛者每人一张卡，观众只能看汇总。准备期间、旁观者或原版旁观模式获取目标不能计分。
2. 检查实际格号和题型。若题目被转换为合成任务，按题面在客户端完成。需要严格重复时使用固定种子和生成后断言。让红队一人逐项满足九格，逐条记录确实被接受的顺序。一次扫描可能发现多个新物品，不能把物品进入背包的顺序当作完成顺序。
3. 该条件下红队应有 9 项、8 线、1140 分，蓝队 0 分。每个仍在场的客户端恰好收到九条完成消息，其中最后一条在胜利提示之前。逐端检查完成者、队友、对手与两位观众。`GAME` 正式交易数和总额均无增量。
4. 另开一局让两队依次完成同格，确认 60 与 50 分，同队换人重复无分。先右键副手地图，再断线重连，检查原卡、位置、成就基线及队伍信息。让一名观众退出再加入，同时验证旧回执不会转移新连接。
5. 退出测试卡池，恢复正常卡池、地图参数和难度。确认原生完整池仍可生成，重点检查发生转换、维度筛选和换题的内容。测试完成后关闭临时客户端、服务、探针及临时存储，保留脱敏结论。

## 事件与统计的九格复测

下面这张独立卡用于复测事件订阅、累计进度和移动统计。沿用上节的 3×3 设置，在本地和远端分别开局。适合对照的两种阵容是两支单人队，以及一支两人队加一支单人队。另让两名未参赛者加入观战。`FRUIT` 是测试组名，正式卡池需要为自定义组名补对应语言。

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

1. 对照 `BingoEventTrigger` 和[事件题的准入与路由](../04-development/10-bingo-development.md#事件题的准入与路由)。在实际 Bukkit 注册表中核实两端现有监听器能发现 `BingoObjectiveListener` 的全部事件方法。本地核对 `BingoSession` 在 `EventScope` 绑定的 `BingoEvents` 与 `ScopedEventRouter` 的实际分发，远端取 `WorkerListener`。逐个核对事件类型、优先级、取消过滤和卸载结果。仅反射查看声明不能证明已注册。
2. 在隔离服让一名选手触发被取消的饼干消耗事件，另让真实旁观者触发同类事件。两者都不改变格子或已吃种类。选手实际吃饼干只完成单项，再吃苹果才完成组合。调换顺序、重复吃同一项和加入无关食物都要验证。换题保留吃过的物品集合，按新成员集合重新判断。
3. 分别使用山羊角和题目要求的烟花动作，对照乐器和发射事件以及各自唯一的完成消息。普通烟花、未成功使用和被取消的动作不能替代目标。记录客户端输入与真实服务端事件，区分测试注入的事件。
4. 以赛前非零统计起步。普通铁矿新增一次不达标，深层铁矿再增加一次才达标。可在隔离服通过实体线程改变测试账号的原版统计，记录注入量。该检查能验证基线和合并逻辑，不能代替实际开采流程的验证。下局两项统计不得跨局计入。
5. 同一选手在同一艘船上分段往返。先确认取消的移动和传送不计，实走 9.5 格仍未完成，再走半格只完成一次。记录玩家、载具和原版统计三个来源。用 `BingoStatisticsTest` 检查 100 次无关移动不会产生额外读取。若用可控载具，停止时让它安全落地，合成客户端要处理正常位置更新。
6. 用三种花补足剩余格，另开一局改为骑乘制胜。两种顺序都要检查所有连接收到九条完成消息后才显示胜利，单人队独占全卡得 840，两人队独占全卡得 1140。检查全员回厅、下一局可启动、上一版题面回调不再生效。

编写负例时覆盖未知触发器、单次事件 `count: 2`、`eat` 缺少参数、`wear_duration` 使用无效材质、群系或食物成员重复导致数量不足、同类变奏卡的非法后续批次。检查加载告警、过滤结果与 Worker 拒绝原因。优先参考 `BingoContentCatalogTest`、`RemoteBingoContentTest`、`BingoObjectiveListenerTest`、`BingoCompletionScoreTest` 和 `WorkerObjectivesTest`。

## 业务回归矩阵

| 场景 | 操作 | 通过条件 |
| --- | --- | --- |
| 本地准备 | 去掉介绍点，在准备、散落、最终倒计时分别中止，同图立刻换局 | 介绍使用出生点，准备等待地图秒数，原任务不能给新局发卡、传送或启动旧时钟 |
| 本地与远端晚到 | 让名册成员离线开 GAME 或 EVENT，在安置中、运行中重连 | 开局不被离线人数阻塞，安置中只有一份当前请求，已落地者恢复本人题面与位置 |
| 必到与限时 | DAILY 或 TEST 缺一名必到者，模拟代理目标不可达和请求成功但未落地 | READY 后到场计时持续，收到有效到场才提交。超时后清理，下一局可用 |
| 正式双轮 | 用隔离赛程配置同一地图连续两轮，`/cc event start bingo area all`。第一轮保留选手与部分观众，第二轮结束后返回大厅 | 轮间不重建世界。前任凭据指向后继，两轮名册与分数互不串用。终局回厅后重建三维度。分别核对正式交易数、ID 及总额 |
| 日常 | 通过 `/cc play` 投票，选连线模式。一个非同 Party 队友退出，另一人继续。再测 3 线、同格两线和全零 | 目标达成前继续，规则胜者优先，退出者没有后续增量，留场者战绩完整。全零不得产生推测胜者。正式积分不变 |
| 观察 | 套装分放主背包和副手，进度赛前已达成，统计赛前非零，离线时穿戴，载具往返并传送 | 同一次扫描判定全套，无关进度保留，新目标题初始化一次，原版统计只读，失格期间无累计，往返计入且传送不计，载具补偿不重复 |
| 题面 | 两种语言遍历实际卡池全部七类。固定清单经二进制编解码，再用 Folia 注册表预校验并绘制 | 对照名称、说明、翻译样式、图标、数量、发光和遮罩。缺字段和非法后续批次必须在 PREPARE 拒绝。画布调用成功仍需另看实际像素与客户端排版 |
| 奇遇 | 差异卡重连、变奏跨批、视差菜单与地图、连锁邻接、终局最后一格、合作同步 | 按逻辑格判定，完成格不换题，原题的延迟事件无效，菜单不泄露未揭晓格，锁定最后可用格及时结束 |
| 截止 | 确定性时钟分别输入截止前一 tick、整点、整点后一 tick，延后全局 UI 刷新 | 仅第一项可被接受。远端重放也拒绝到期观察。按 tick 解决同分，同一 tick 再看计分队号 |
| 旁观与连接 | 交错增删、重连、原版旁观、隐身、跨维度和轮间退出 | 旁观无资格，Tab 完整。旧连接、旧席位或被中止场次的消息均失效。另按[旁观验证](02-spectator-visibility-validation.md)执行 |

## 受管测试会话

这个场景检查 16 队 × 4 个席位的准入和回收。它与普通手动局、正式双轮及[容量验证](03-bingo-performance-validation.md)分别记录。使用默认卡池和难度表，保留三维度重建策略。先记下正式玩家、队伍、成员、积分、日常战绩行数以及本代世界 UUID。

1. 两端显式开启 `test.enabled`。给控制命令的发送者单独授予 `cc.test.automation`。该权限默认关闭，连控制台也要核对。确认代理与两端可容纳全部连接。租约寿命应覆盖排队、回程与下一轮登录。接入见[身份与 UUID](../06-unattended-testing/01-game-test-research.md#身份与-uuid)。
2. 输入 `/cc game test single start bingo area default EASY NONE`。从当前会话获取租约，使用[常驻客户端](../../harness/protocol-client/README.md)先接入 1 个账号，再接完整名册。使用离线夹具也要让 AuthMe 与 AuthBridge 完成确认。不要在日志、命令示例或报告里保留签名值。
3. `/cc game test status` 同时满足 `READY`、已绑定 64、`transient teams=16`，再执行 `/cc game test run`。只看到已绑定时检查每个 Bot 的准入与登录确认。会话 `RUNNING` 可以早于 Worker 收到清单。另查本场的 `READY`、64 个不同选手实际到场和 `STARTED`。超时需计入[路由间隔](../01-getting-started/02-world-remote-architecture.md#日常或测试局入场超时)。
4. 按本轮实际卡片完成几格，让同队第二人重复提交其中一格。对照 `TASK_COMPLETED`、`testRun=1` 的独立交易和测试排名。正式记录不应增加。检查 `FINISHED` 后的回程与重新登录、三个 UUID 全换新、`RELEASED` 和 `workerReleased=1`。自然结束时会话转 `COMPLETED`，仍能查到队伍与成绩。读取 Harness 报告后用 `/cc game test stop --confirm` 关闭会话。确认清理成功、当前无会话，原正式数据未变。
5. 在隔离 Core 数据目录的 `config/test/events/bingo-return.yml` 写入下列两轮。输入 `/cc game test event start bingo-return`，用新租约重新接入并运行。前一会话仍在清理时，新会话应被拒绝。

```yaml
rounds:
  - { game: bingo, map: area, difficulty: LITE, remix: NONE }
  - { game: bingo, map: area, difficulty: NORMAL, remix: NONE }
```

6. 每轮分别查清单、全员到场、难度、回程和交还。`TEST_EVENT` 每轮回厅。第一轮完成后，64 人须重新认证，仍使用原 16 队，成绩保留到第二轮。第二轮要有新场次、新世界。终局按单局方式关闭，检查临时身份和队伍清除，下一会话可建。
7. 用[受管运行示例](../../harness/protocol-client/README.md#core-受管运行)走一次自动流程。等待签发完成后才允许客户端接入。用 `game` 固定 `bingo`，分 8 个进程各 8 人。观察 64 个唯一身份，所有人两次依序收到 `PREPARATION → COUNTDOWN → PROGRESS → END`。在无重连、每次回厅均重新认证的环境中，每人应有 5 次 PLAY 和 3 次认证提交。把每人的 `scoreHistory` 按 `phaseTransitions` 切开，两个 `END` 段都要有服务端实际更新分数的记录。移除目标或仅有目标名称不能证明结算可见。
8. 检查全场报告。`PROGRESS` 中必须有正数的移动、使用、实体交互、任务机制、物品和计分板反馈。保持队友在交互范围内也要有移动。将同一轮的动作和反馈分在不同进程应通过。另用保存的脱敏夹具测试无移动、动作只在等待阶段、只有目标移除、缺分片和超过全场总包数的断言，均应失败。全场汇总不能代替上一步的逐人逐轮核对。
9. 记录双方的 `matchId + epoch`、测试 `runId`、任务格与连线。相同测试赛程的各轮共用测试会话 ID，独立核对每轮明细增量。用测试交易数、去重交易数与总分核对服务端结算。客户端计分板可能只更新显示行序，不能用它反推账本。核实 `COMPLETED` 后停止文件出现，各进程报告写完，关闭的始终是原会话。最后确认 `NONE`、无在途占用、正式数据与基线一致。

### 三阶段重连

在双轮自然成功后，使用新会话与停止路径，给[自动运行示例](../../harness/protocol-client/README.md#core-受管运行)增加以下参数。在隔离服按真实等待时间设置断线延迟与重试间隔。

```bash
export CC_TEST_DISCONNECT_PHASES=PREPARATION,PROGRESS,END
export CC_TEST_DISCONNECT_DELAY_MS=1100
export CC_TEST_RECONNECT_ATTEMPTS=6
export CC_TEST_RECONNECT_DELAY_MS=2400
```

- 每个客户端在每种目标阶段只注入一次。64 人共 192 次，检查每人的 `reconnectHistory` 有三种阶段，`uuidBefore` 与 `uuidAfter` 均有值且相等，世界恢复并收到队伍资料。换服会产生新的 PLAY，不能作为重连计数。主动中止与注入掉线分开记录。
- 按玩家和单次连接核对服务端日志。使用每次回到 Core 都需 AuthMe 登录的夹具时，单局三次断线每人应有 4 次 Core 登录，双轮首局三次断线、次局不注入时应有 5 次。后者共 320 次，逐人比对 5 组“加入 Core → AuthMe 确认 → 离开 Core”。缺失、迟于离服、沿用前一连接结果都算失败。Harness 的 `authDialogSubmissions` 只记录客户端提交次数，其他认证策略按实际服务端确认事件验收。
- 附加负例覆盖未确认就离开、晚到批准、重新预登录后旧连接才退出、失效的超时任务和临时缓存冲突。禁止把测试身份送入正式玩家缓存。旧回调不得初始化新玩家、重试转服或更改新席位的状态。对应 `PlayerListenerTest`、`TestSessionLifecycleTest` 与 `TestSessionManagerTest`。
- 让搜索安全点持续超过 10 秒，观察准备阶段重连者在等待区恢复，搜索期间不应反复退回大厅。全员安置后仍须经历最终倒计时。检查 `PLAYER_ARRIVED` 不因重连重复发出。
- 进行阶段在断开前完成一格，重连后先重复同一格，再完成新格或连线。核对同一题卡、队伍与已有进度。结算阶段在断开前应有本轮 `END` 分数更新，不能取回到大厅后的更新充数。双轮时检查下一轮全员可进入，最终清理回到 `NONE`。
- 测试结束清除上述环境变量，防止下一轮自然成功窗口继续注入故障。

### 16 队并发计分

在隔离服使用 3×3 的 `POINTS` 卡和默认分值，选一条可用物品完成的直线。先确认整局 16 队、每队 4 人都能操作，验证测试积分没有其他批次在写。每队前三人分别持有线上三项物品，第四人持有和第一人相同的物品。控制其他进度不发生变化。按 `matchId + epoch` 和这轮的测试交易核算。

| 检查项 | 期望 |
| --- | --- |
| 单格 | 一共 64 次持有，16 次队内重复，接受 48 格。每格 16 队独立排位，前五名合计 200 分，后 11 队各 10 分，三格共 930 分 |
| 连线 | 每队 1 条。每人 50 分，共 64 笔 3,200 分 |
| 落库 | 16 队各 7 笔，112 个唯一交易 ID，合计 4,130 测试分。按积分从 10 到 60 分依次应为 33、3、3、3、67、3 笔。每位队员至少有 1 笔。正式积分和日常战绩总数不变 |

再测一格同时补齐两条线。按从零开始的行优先序号选 3×3 题面，先让每队四名成员都持有第 2、3、5、6 格需要的物品。等服务端确认 64 格、尚无线后，再统一提供第 4 格的物品，补齐中间一行和右上到左下的对角线。其他格保持未完成。

- 16 队各完成 5 格，共 80 格、32 条线。每格 16 队合计 310 分，单格总分 1,550。
- 两条线同一次完成，每名队员应获得一笔 100 分，64 笔共 6,400 分。验证累计线数和交易 ID，不能按一次连线发 50 分，也不能重复整个批次。
- 每队 5 笔单格加 4 笔连线，共 144 个唯一交易 ID、7,950 测试分。按 10、20、30、40、50、60、100 分核对笔数，依次为 55、5、5、5、5、5、64。

### 受管会话负例

仅在隔离环境逐次执行，每次从干净会话开始。外部签发可以替身控制延迟或返回值，记录替代范围。

- **控制归属**。关闭命令权限，控制器应报错且不预配账号。再创建并关闭会话 A，创建 B。带 A 的 ID 分别发送 `lease web`、`run` 和 `stop --confirm`，详见[受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)。均须拒绝，B 的状态和席位不变。旧协调进程不得清除 B 或停用 B 的账号。
- **异步签发**。延迟成功期间保持零登录。分别模拟 HTTP 503 和批次最后一份与名册不符。预期整批失败，不得留下前 63 份有效身份。自动控制退出码 2，关闭本次会话。再让开发者替换后归还一个席位，回放替换前的迟到结果，检查旧批次失效，重新申请只补缺席 Bot，其余身份不变。
- **转服中止**。部分 `PLAYER_ARRIVED`、还有人在代理路由途中时执行一次 `stop --confirm`。保留 `STOPPING` 直至真实交还。按代理、Core 与 Worker 的连接总数核对已抵达和迟到的撤销身份。它们应直接断开，不能反复尝试回厅。普通玩家与开发者按各自正常路径处理。检查旧局只中止一次，三维度全部换新，出现 `RELEASED` 和 `NONE`。客户端预期被断开，此类运行单列为中止，不能计为自然成功。
- **Core 进程丢失**。另开一局，在全员到场的倒计时阶段中断该隔离 Paper，保留数据库、身份预留和 Worker。待大厅租约失效后重启 Core。检查按持久化的清单和预留身份恢复撤销，失效 Bot 无需等回厅就能断开。对账原代次交还，无重复积分、无残存临时队伍。损坏或归属不符的清单不得作为强制断开名单。验证下一场可用，再还原本次使用的配置并清理夹具。

## 到达与死亡竞争

- 在 Worker 收到名册前、传送过程中和 `PlayerDeathEvent` 同刻分别断开。重新登录先完成原生重生，再进入当代安全落点。不得保存或回传尸体坐标。
- 观赛中离线直到终局，再回 Core。受管标记清理，大厅无飞行、永久无敌、隐身和题卡残留。核对个人交易 ID 和已完成格，重连不得重复得分。
- 暂停 Redis 消费后恢复。对比控制命令和阻塞读超时，观察抖动退避与日志限频。验证重投顺序、唯一交还及下一代重新准入。

## 故障矩阵

破坏性步骤限可丢弃的隔离环境。先用测试替身控制失败时刻，涉及原生调度、持久化、路由或世界交接的改动再用真实服务复核。

| 注入点 | 必须观察到 | 优先定位 |
| --- | --- | --- |
| 首次 INSERT 未返回时取消，或仅发布清单失败 | 原预留落入已取消且已释放，不等待不存在的准备回执 | `RemoteWorldReleaseTest` |
| 重发 PREPARE、投递迟到 ABORT、让准入构造抛错 | 同一场只取得一次世界。拒绝路径可终结。活动局不被错误场次清除 | `WorkerMatchRegistryTest`、`WorkerMatchJournalTest` |
| 事件重复、同 ID 不同字段、错误 Worker、乱序 | 相同观察不重发奖励，合法事件按序落库，永久冲突被隔离 | `RemoteWorldInboxTest`、`RemoteWorldStoreTest` |
| Redis 暂时不可用、写 outbox 途中失败 | 存储先于发布，恢复沿用原序号。某场写入失败不能跳过缺口发送后续事件 | `DurableEventOutboxTest` |
| SQL 事务响应丢失、首次预写失败 | 已提交事务重投能补齐本地确认，同一冻结批次实际落盘后才正常结束，无重复积分 | `RemoteWorldStoreTest`、`ScoreJournalTest` |
| 模拟一整块扩展区都不合格，另一区有安全地面 | 每队只用一份搜索额度。单次请求只检查同一区块，地形不合格才会排到队尾。16 队的安全区块应在两轴 [-5000, 4999] 内，互距至少 1,024 格且位于不同的 512 格分区 | `WorkerScatterPlanTest`、`WorkerTeamScatterServiceTest`、`SafeScatterServiceTest` |
| 所有候选均无效、区块请求被拒、缓存命中后同步回调 | 不能借用公共出生点。地形耗尽与世界加载错误分开报错。不递归消耗栈，最多四个请求同时进行，旧结果不能重新开始比赛 | `WorkerTeamScatterServiceTest`、`SafeScatterServiceTest` |
| 暂停散落或延迟传送至超时，随后放行 | 终局已唯一确定。旧请求不能更改新场位置、背包或时钟 | `BingoArrivalsTest`、`WorkerPreparationTest`、`WorkerArrivalsTest` |
| 搜索出生点超过 10 秒，准备阶段全员断开并在搜索期间重连 | 重连者在等待区恢复。全部安全点就绪后以当前连接统一发放和传送。旧实体迟到不得中止比赛，现有连接真实失败仍会中止 | `WorkerPreparationTest`、`WorkerTeamScatterServiceTest` |
| 清理失败一次、回程请求发出但玩家尚在 | 有重试，仍有选手时不得重置。等待中该槽不得接受无关场次，另一槽仍可独立准入 | `WorkerReleaseTest` |
| Worker 比赛中异常退出 | 检查 outbox 重放、旧占用中止、重置监督流程、替换进程就绪，旧场无法复活 | `WorkerMatchJournalTest` |
| Core 比赛中退出、启动登录延迟、热重载禁用 Bingo | 原场中止或恢复对账，登录就绪前不转回，恢复后实际回厅。切换 LOCAL 有遗留占用时保留 Redis 到交还结束 | `RemoteWorldReleaseTest`、`WorkerMatchRegistryTest` |
| 交接中止、前后轮凭据错误、旧清理迟到 | 后继不能越权接管。前任完整释放或成功交接，两种结局只能有一个 | `WorkerMatchRegistryTest`、`RemoteWorldReleaseTest` |
| 监督进程收到单独标记、同内容副本、符号链接、非规范后缀、截断或多余行，或两条目录同时存在 | 用临时目录执行仓库脚本，退出码 74，未拉起子进程，标记和原路径状态不变。真实 Worker 凭据应在正常改名及改名后中断恢复时各成功一次 | `WorkerWorldSupervisorTest` |
| 三界只更换部分 UUID、改动复用开关、无凭据同名前缀目录 | 不确认旧世界已换新，不删除无归属目录。只有合法新三界或双方均允许的复用才交还 | `WorkerWorldRetirementTest`、`WorkerMatchJournalTest` |
| 转服在途撤销、原 Core 丢失或历史清单损坏 | 迟到撤销身份实际离服，缺乏匹配凭据时仅普通中止，不伤及其它玩家 | `WorkerMatchSessionTest`、`RemoteWorldReleaseTest`、`RemoteWorldStoreTest` |
| 旧 ID 控制新会话、末份 lease 错配、开发者归还席位、异步签发失败 | 旧请求无副作用，失败批次无部分生效，当前会话可按缺席补签 | `TestSessionControlTest`、`TestWebLeasesTest` |
| 延迟最后一格的实体消息 | 结算阶段保留已确认聊天，停止后不发送旧提示。中止、离服、换局回调失效 | `WorkerResultDisplayTest` |

## 只读核查

以下 SQL 仅在已完成 v23 迁移的隔离库执行。先核对当前实例、槽和场次，分别统计未终态与未交还记录，再与 Worker 的占用文件和待发事件对照。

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

- 正常新局从序号 1 连续到 `lastEventSeq`，终局交还后有一条 `RELEASED`。尚未发送 PREPARE 就取消的局允许零事件且已释放。历史 v17 回填没有补造事件。进程中断失去原运行对象时，恢复只用匹配的最终凭据跨过缺口对账，不能把恢复后的总行数套用在正常连续性校验上。
- 用隔离 Redis 客户端对 `<namespace>:world:events:<workerId>:<slotId>` 和 `<namespace>:world:commands:<workerId>:<slotId>` 分别执行 `XINFO GROUPS`。有 pending 再用 `XPENDING` 核对最长空闲、投递次数和消费者。调查对应死信流。流长度包含历史，不要求为零。新局不应新增按场次永久保存的 manifest 键。
- 对 `<namespace>:world:lobby:<workerId>` 多次执行 `PTTL`，跨越至少一个 4 秒租期。正常 REMOTE 空闲时应持续续期。缺失或永久键都不允许回程。十秒后仍等待时核对 `Bingo returns pending`、登录入口和代理目标，检查转服后原场次人员是否真正离开该后端。
- 检查 Core 待写事务列表、Worker 的 `slots/bingo/outbox/` 和 `slots/<slotId>/matches/*.claim`。`slots/bingo/matches/settled/*.receipt` 随历史局保留。新进程就绪还要核对旧场次的实际释放和下一局准入。命令投递、进程存活、比赛结束或世界目录改名都无法单独证明这一步。

### 监督进程与真实换图

旧版硬链接交接兼容性测试在 Linux 环境执行 `WorkerWorldSupervisorTest`，用真实 `WorkerWorldRetirement.prepare()` 生成交接文件，临时子进程模拟最后一次落盘、退出与下一次启动。另核对 TERM 正常转发，子进程未退出前不能移动目录。带信号正常停服时不应自发重启。文件内容相等不足以判断同一文件，须同时验证路径类型与设备号、inode。

集成联调时用[同一份脚本](../../scripts/world-reset-loop.sh)包装隔离 Folia 的实际启动命令。让两局自然结束，每轮核对实际离服、三维度 UUID 全部换新、原场次 `RELEASED` 和退役代异步清理。正常换图无需退出 JVM。按[双槽轮换](06-lifecycle-regression.md#速通猎人与双槽轮换)复核另一场的会话连续性。

在隔离夹具中模拟一维关闭失败，核对整代目录保留，另一槽仍在比赛或等待区仍有人时不得重启。两个槽空闲且全服无人后检查 `.cc-world-restart`、进程退出、脚本重新拉起、两槽就绪和遗留占用恢复。普通停服不能自发重启。禁止向生产目录写入模拟标记。

## 发布验收与留证

每次重启前核对两服 `list` 和代理 `glist` 都为零，确认无比赛及在途交接后按[升级与回退](../01-getting-started/02-world-remote-architecture.md#升级与回退)执行。记录两端的启动计数、更新目录处理、当次启动日志、远端控制就绪、实际卡池保留和排除数量、数据库迁移、回程键、消费组、服务状态及延迟。遇到旧版遗留或新玩家进入，重新评估空闲窗口。线上验收限定启动、配置、队列与连通性，随后自然发生的比赛可按原场次再核对。不要把隔离试赛写成生产实战，也不要用少量客户端推算 64 人容量。压力测试单独按[容量验证](03-bingo-performance-validation.md)执行。
