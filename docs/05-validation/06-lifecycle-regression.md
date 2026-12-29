# 比赛生命周期隔离回归

本手册提供一套可在隔离环境快速复现的综合回归流程，覆盖副本并发、正式赛保护与跨轮、自由游玩并行、动态分区缩放、死亡与断线重连，以及速通猎人与 Bingo 双槽并发热换代。

## 隔离环境准备

1. 准备独立 Paper 26.3、临时数据目录、独立 MariaDB 和独立 Redis（仅监听回环或封闭网络，关闭外部榜单同步，严禁接触任何生产地址或凭据）。
2. 接入 5 个真实协议客户端（`Racer01` 至 `Racer05`）：将 1、2 号编入 `Red`（1 号标为替补），3、4 号编入 `Blue`，5 号无队，确认五端 Tab 均显示 5 人。
3. 为王牌竞速、跑路战士和激光乱斗分别发布名为 `trial` 的合规地图（前两项各配 2 个副本，激光配 4 个有效分区）。

## 场景一：预留与同图副本隔离

在正式赛倒计时内依次执行：

```text
/cc event start acerace trial Red --arena 2
/cc game start acerace trial Blue --arena 2
/cc game start acerace trial Blue --arena 3
/cc game start acerace auto Blue
```

验收要点：第一条锁定红队与副本 2；第二条报副本 2 已预留；第三条报 3 越界；第四条成功把蓝队分进副本 1。两场同图并发按本局显隐且 5 号留在大厅，五端 Tab 完整，地图编辑被拒。在红队进 `PROGRESS` 前执行 `/cc event stop acerace`，副本 2 干净退场且不影响副本 1 完赛，副本 2 随即支持再次开局。

## 场景二：保护名册、跨轮与重连

1. 临时建 `Reserve` 队加入 5 号，启动红队竞速副本 2 后，确认删红队 1 号被拒、删 `Reserve` 5 号成功；停赛后删除空队 `Reserve`。
2. 同一 tick 先后发送 `/cc event start lasershowdown trial all --arena 2,4` 与 `/cc game start acerace auto Red`：手动局被拒，三轮正式激光赛只在 2、4 区进行。
3. 赛中让 1 号断线重连，核对 Tab 人数随下线/重连变化、原席位与替补标记保留；轮间旧场地释放后再次尝试抢红队、给蓝队加 5 号或编辑计划内地图，三者均应被拒；第三轮结算后对照下方 SQL 检查分数增量，再开新赛确认不继承旧计时或选枪。

## 场景三：自由游玩与正式赛并行

1. `/cc switch daily` 后让 2、4 号排跑路战士（同时验证过期菜单点击停用游戏不改变队列），倒计时结束前对红队开 `/cc event start acerace trial Red --arena 2`，让 3、5 号排王牌竞速：核对正式竞速（副本 2）、日常竞速（副本 1）和日常跑酷三场同时互不干扰运行。
2. 4 号完赛入库日常战绩，3、5 号 `/cc play leave`，红队 `/cc event stop acerace`；再测试两人跑酷一人完赛一人退出即刻触发结算；最后切回 `/cc switch championship` 确认队列清空、正式队和替补不变（并测试日常运行中切换模式不中断已开对局）。

## 场景四：受控异常与迟到回调单测

用定向 JUnit 套件验证可控异步故障（切勿对生产注入故障）：

| 测试套件 | 核心断言 |
| --- | --- |
| `RoundScheduleTest` | 10 秒倒计时与计分登记乱序到达只开一次，停止重开不受旧回调干扰 |
| `PairedGameStartTest` | 批次中任一副本预热失败或回滚抛错时全批干净清理 |
| `EventRoundSettlementTest` | 等待全部副本恢复才推进下轮，旧清理不误伤新局 |
| `ScheduleCleanupTest`、`EventUndoTest` | 精确释放原赛程，撤销严格匹配登记并等释放确认 |
| `DailyMatchWriterTest`、`DailyStatsManagerTest` | 多表事务原子回滚、重复明细不双计、慢写期间旧快照可读 |
| `PlayerIdentityConcurrencyTest` | 同名异 UUID 冲突拦截、并发登录幂等、改名与转队保留替补 |

## 场景五：动态分区缩放与会话回收

扩充独立测试名册至最多 64 席，对激光乱斗、霜冻决斗、烫手鳕鱼和 TNT 飞跃四区图依次用 2/4/5/8/12/16 支四人队验证 `--arena auto`（启用 1/1/2/2/3/4 区）、`all` 与 `2,4`（对照 [动态分区与分席](01-game-start-validation.md#动态分区与分席) 及四个 `*GridTest`），并在同一 `ArenaSlot` 连续走完结算、加载中止、重置和注销，确认 `ArenaSlotSessionLifecycleTest` 各项清理无残留。

## 场景六：死亡、隐身与跨轮重连

按 [逐游戏重连表](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) 选取定时、淘汰、连续和世界类游戏各一，分别在死亡事件前后、隐身中、观赛中和教学中注入断线，验证跨冷却重连不重算冷却、原生复活先于传送、模式装备在目的地应用，以及延迟旧回调不影响替代连接（配合 [Blink-Cut 探针](02-spectator-visibility-validation.md#blink-cut-与原子复活探针)）；对照组保留原版手动旁观账号确认不被改写。

## 速通猎人与双槽轮换

另备隔离 Folia 26.3 build 5 和 BungeeCord 代理，先验 Paper `LOCAL`，再同时在 `REMOTE` 运行一场 Bingo 和一场速通猎人：

| 验证点 | 核对标准 |
| --- | --- |
| 阵营偏好与分队 | 两人排队退一人取消开局；5 人（含 2 人小队）重开菜单改偏好后正确分出 2 速通者 + 3 猎人且小队同行 |
| 猎人机制与指南针 | 猎人 30 秒原地冻结，解冻后指南针只能在背包/快捷栏/副手间移动不可存箱丢弃，右键切目标；跨维度指向最后离开的传送门；末影箱局间隔离 |
| 三维度与不串场 | 两槽同时进出下界与末地、床和重生锚生效、要塞广播与聊天/侧栏严格按槽隔离，Tab 共享本服全员 |
| 断线、淘汰与结算 | 60 秒宽限内恢复阵营，超时按阵营出局/弃权；分别验证全灭速通者、猎人全弃权、屠龙胜利与管理中止；仅屠龙写速通者最快时间，重投不翻倍 |
| 边界调参与热换代 | `/cc admin world border` 拒绝非法直径/半径，有效修改对下一局和新建代生效；一槽结赛回厅并换新三维度 UUID 时，另一槽继续计时不受卡顿或断连影响，随后交换两槽复验 |

## 核对数据库

在隔离库中于场景前后分别执行以下只读查询核对差额（注意本地 `GameSettlement` 将 `player_points.round` 记为固定文本 `scc`，逐轮核对需配合服务端日志与结算时点）：

```sql
SELECT id, game, runId, `order` FROM game_status ORDER BY id;

SELECT p.runId, p.game, p.area, p.uuid, COUNT(*) AS entries,
       COUNT(DISTINCT p.transactionId) AS transactions, SUM(p.points) AS points
FROM player_points p JOIN game_status s ON s.runId = p.runId AND s.game = p.game
WHERE p.valid = 1 AND p.testRun = 0
GROUP BY p.runId, p.game, p.area, p.uuid
ORDER BY p.runId, p.area, p.uuid;

SELECT m.id, m.uuid, m.username, t.name, m.isSubstitute
FROM team_members m JOIN teams t ON t.id = m.teamId ORDER BY m.id;

SELECT matchId, uuid, game, map, points, won, finishedAt
FROM daily_match_results ORDER BY finishedAt, matchId, uuid;
SELECT uuid, game, gamesPlayed, wins FROM daily_player_stats ORDER BY uuid, game;
SELECT uuid, game, map, gamesPlayed, wins FROM daily_map_player_stats ORDER BY uuid, game, map;
SELECT uuid, map, recordType, primaryValue, durationMs, matchId
FROM daily_pkw_records ORDER BY uuid, map, recordType;
```

回归收尾确认所有场地回到 `WAITING`、五人回到干净大厅、Tab 与显隐恢复正常且无残留会话或异常栈，随后清理隔离环境和临时报告。
