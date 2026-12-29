# Bingo 回归与排障

本手册提供 Bingo 本地（Core `LOCAL`）与跨服（Folia Worker `REMOTE`）的标准回归方案、故障注入检查表以及只读对账 SQL。核心架构与计分规则见 [Bingo 开发准则](../04-development/10-bingo-development.md)。

| 常见故障现象 | 优先排查章节 |
| --- | --- |
| 玩家连上代理却未进比赛 | [受管测试会话](#受管测试会话)、[到达与死亡竞争](#到达与死亡竞争) |
| 积分或连线数与预期不符 | [固定可核算卡](#固定一张可核算的卡)、[16 队并发计分](#16-队并发计分)、[只读核查](#只读核查) |
| 比赛结束后槽位被锁无法开下局 | [故障矩阵](#故障矩阵) 中的 outbox、交还凭据与世界代次 |

## 隔离环境与自动化命令

使用独立的 Paper、Folia、BungeeCord、MariaDB、Redis 和世界目录，禁止向线上环境注入断网、强杀或试赛。定向回归与全量打包命令：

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

## 固定一张可核算的卡

在隔离服设 `games.Bingo.rules.card-width: 3`、默认分值，准备红队 2 人、蓝队 1 人和 2 名动态观众，将以下 9 格保存为临时卡池 `games/bingo/cards/check.yml` 并选中（清空该测试池难度表、确认 `MEDIUM` 权重非 0）：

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

在 `LOCAL` 和 `REMOTE` 分别执行 `/cc game start bingo area all`，核对以下结果：

1. 红队一人依次完成 9 格后应得 9 格、8 条线、共 **1,140 分**（`9 × 60 + 2 × (4 × 50 + 4 × 25)`），蓝队 0 分；所有客户端收到 9 条完成消息且最后一条早于胜利提示；手动局不产生正式交易。
2. 另开一局测试两队先后完成同格（分别 60、50 分，同队重复不加分），测试右键副手卡片后断线重连和观众反复进出。

## 事件与统计的九格复测

用下列 3×3 卡分别在本地与远端核对事件订阅、累计进度和载具路程（`FRUIT` 为测试组名）：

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

验收要点：核实 Bukkit 注册表里本地 `BingoEvents` 与远端 `WorkerListener` 均已绑定 `BingoObjectiveListener`；被取消事件和真实旁观者不推进进度；`eat_all` 换题保留已吃集合；普通铁矿 + 深层铁矿合并达标且不串到下一局；划船 9.5 格不完成、再划 0.5 格完成一次（取消移动和传送不计）；单人队全卡 840 分、两人队 1,140 分。负例参考 `BingoContentCatalogTest`、`RemoteBingoContentTest`、`BingoObjectiveListenerTest`、`BingoCompletionScoreTest`、`WorkerObjectivesTest`。

## 业务回归矩阵

| 场景 | 验证内容与通过标准 |
| --- | --- |
| 本地准备与中止 | 在准备、散布和最终倒计时中止并立即重开，旧任务不给新局发卡或启旧时钟 |
| 名册晚到与必到超时 | GAME/EVENT 允许成员离线开赛并随时晚到恢复原卡；DAILY/TEST 缺必到者触发 `arrival-timeout` 并干净释放 |
| 正式双轮交接 | 同图连续两轮 `EVENT` 轮间不重建世界，前任凭据指向后继，两轮分数与名册隔离，终局回厅后换新三维度 |
| 日常连线与奇遇 | 队友退局后留场者继续计线、全零无推测胜者；覆盖差异卡重连、变奏不替已完成格、视差、连锁、终局与合作 |
| 截止时间与旁观 | 仅 `observedGameTick < durationSeconds * 20` 可入账；观众与原版旁观无计分资格，Tab 完整 |

## 受管测试会话

用于验证 16 队 × 4 席（64 连接）的完整准入、认证、结算和资源清理（先在两端开启 `test.enabled` 并为控制账号授予 `cc.test.automation`）：

1. 执行 `/cc game test single start bingo area default EASY NONE`，签发租约并接入 64 连接，确认 `/cc game test status` 显示 `READY`、`bound=64`、`transient teams=16` 后执行 `/cc game test run`。
2. 核对 `TASK_COMPLETED`、带 `testRun=1` 的隔离交易、三维度 UUID 换新、`RELEASED` 和 `workerReleased=1`（正式表无增量），读完报告后执行 `/cc game test stop --confirm` 确认回到 `NONE`。
3. 在隔离 Core 目录创建 `config/test/events/bingo-return.yml` 验证双轮 `TEST_EVENT`（每轮回厅重认证、保留 16 队、次轮换新场次与新世界）：

```yaml
rounds:
  - { game: bingo, map: area, difficulty: LITE, remix: NONE }
  - { game: bingo, map: area, difficulty: NORMAL, remix: NONE }
```

4. 使用 [Core 受管运行](../../harness/protocol-client/README.md#core-受管运行) 8 进程 × 8 人自动跑完双轮，核对每人两次 `PREPARATION → COUNTDOWN → PROGRESS → END`、两个 `END` 段均有真实 `scoreboard_score` 更新、全场 `PROGRESS` 含移动/使用/实体交互/机制反馈，以及负例控制权、异步签发失败、转服途中中止和 Core 意外退出的恢复逻辑。

### 三阶段重连

在双轮自动运行基础上附加以下变量，验证 64 人 × 3 阶段（共 192 次）重连：

```bash
export CC_TEST_DISCONNECT_PHASES=PREPARATION,PROGRESS,END
export CC_TEST_DISCONNECT_DELAY_MS=1100
export CC_TEST_RECONNECT_ATTEMPTS=6
export CC_TEST_RECONNECT_DELAY_MS=2400
```

核对每人的 `reconnectHistory` 均覆盖三阶段且 `uuidBefore === uuidAfter`、世界与队伍资料恢复、每次回 Core 均按“进服 → AuthMe 确认 → 离开 Core”闭环完成、散布超时重连留等待区、旧连接退出不抹新连接（对应单测 `PlayerListenerTest`、`TestSessionLifecycleTest`、`TestSessionManagerTest`）。测完清除上述环境变量。

### 16 队并发计分

在隔离服 3×3 `POINTS` 卡下执行两组精确算分核对：

- **单线并发**：每队前 3 人各持线上 3 物，第 4 人重复持第 1 物 → 接受 48 格（每格 16 队前五共 200 + 后十一各 10 = 310，三格 930 分）+ 16 队各 1 线（64 × 50 = 3,200 分）= **112 笔唯一交易、4,130 测试分**（10–60 分笔数依次为 33、3、3、3、67、3）。
- **单格双线**：先完成第 2、3、5、6 格（64 格无线），再同时给全员第 4 格补齐中行和对角线 → 80 格（1,550 分）+ 32 线（64 笔 × 100 分 = 6,400 分）= **144 笔唯一交易、7,950 测试分**（10–100 分笔数依次为 55、5、5、5、5、5、64）。

## 到达与死亡竞争

分别在 Worker 收到名册前、传送途中、`PlayerDeathEvent` 同刻和观赛中注入断线，核对重连先原生重生再进当代安全落点（不保存尸体坐标）、跨终局回大厅无残留受管状态、Redis 暂停恢复后无重复得分且能开启下一代。

## 故障矩阵

仅在可丢弃的隔离环境执行，优先用对应 JUnit 套件验证可控失败点，再用真实服务复核：

| 注入场景 | 预期结果 | 对应单测 |
| --- | --- | --- |
| 首次 INSERT 未返回即取消或清单发布失败 | 原预留立即取消释放，不悬空等回执 | `RemoteWorldReleaseTest` |
| 重发 PREPARE、迟到 ABORT、准入抛错 | 同场只占一次世界，拒绝路径可收尾，不误杀活动局 | `WorkerMatchRegistryTest`、`WorkerMatchJournalTest` |
| 重复事件、同 ID 改载荷、错 Worker、乱序 | 合法事件按序落库不重算分，永久冲突隔离 | `RemoteWorldInboxTest`、`RemoteWorldStoreTest` |
| Redis 断连、写 outbox 失败、SQL 响应丢失 | 本地持久化先于发送，按原序号退避重试不丢不跳，WAL 确认后才结赛 | `DurableEventOutboxTest`、`RemoteWorldStoreTest`、`ScoreJournalTest` |
| 扩展区全不可用、加载报错、搜索超时重连 | 不退回公共出生点，16 队候选块在 `[-5000, 4999]` 互距 ≥ 1,024 格，重连回等待区待全队安置 | `WorkerScatterPlanTest`、`WorkerTeamScatterServiceTest`、`SafeScatterServiceTest`、`WorkerPreparationTest` |
| 退场清理失败、回程中途仍在服、Worker/Core 崩溃 | 有重试，真离服且三维度全换新才 `RELEASED`；Core 失联后按预留撤销测试连接 | `WorkerReleaseTest`、`WorkerMatchSessionTest`、`RemoteWorldReleaseTest` |
| 监督脚本收到残缺/篡改交接凭据 | 退出码 74，不拉起子进程且不改动原目录 | `WorkerWorldSupervisorTest` |
| 旧会话 ID 控新会话、末份 lease 错配、延迟最后完成消息 | 旧请求零副作用、批次全失败无半生效、结赛保留已确认聊天 | `TestSessionControlTest`、`TestWebLeasesTest`、`WorkerResultDisplayTest` |

## 只读核查

在隔离库执行以下只读 SQL 核对迁移版本、远程场次交还状态、事件连续性与积分隔离：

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

同时用 Redis 客户端核查 `<namespace>:world:events:<workerId>:<slotId>` 与 `commands` 流的 `XINFO GROUPS` / `XPENDING`、回程键 `<namespace>:world:lobby:<workerId>` 的 `PTTL`（持续在 1–4 秒间续期），以及 Worker 磁盘目录 `slots/bingo/outbox/`、`slots/<slotId>/matches/*.claim`（`settled/*.receipt` 属长期去重凭据，不要清空）。

### 监督进程与真实换图

Linux 下运行 `WorkerWorldSupervisorTest` 覆盖 `WorkerWorldRetirement.prepare()` 与旧版硬链接校验；隔离 Folia 使用 [world-reset-loop.sh](../../scripts/world-reset-loop.sh) 连续跑两局确认正常换代不重启 JVM、三维度 UUID 全换新；模拟某维度关闭失败且双槽均空闲全服 0 人时，验证写入 `.cc-world-restart`、脚本清理并拉起恢复就绪，而普通停服不会自发重启。
