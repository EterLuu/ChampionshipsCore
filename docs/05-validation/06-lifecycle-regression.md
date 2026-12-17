# 比赛生命周期隔离回归

用一组可重复的小场景验证同时开局、跨轮占用、显隐恢复、断线重连和落分边界。全游戏分类与启动矩阵见[比赛启动验证](01-game-start-validation.md)，实现中的状态归属见[比赛生命周期](../04-development/07-match-lifecycle.md)。

Bingo 本地和跨服的可核算题卡、双轮交接、世界重建、恢复对账及只读查询见[专项回归](07-bingo-regression.md)。

## 环境和初始状态

1. 使用独立 Paper、临时数据目录、可丢弃的 MariaDB 与独立 Redis。仅监听回环或隔离测试网络。使用独立世界、身份、实例标识、Redis 命名空间和计分日志目录，关闭外部榜单同步。确认无生产地址、凭据、代理路由和真实选手。按[快速开始](../../README.md#快速开始)安装产物及依赖。
2. 用五个真实协议客户端连接，示例名为 `Racer01` 至 `Racer05`。在隔离库的正式名册中将 1、2 号编入 `Red`，3、4 号编入 `Blue`，1 号标为替补，5 号无队。只保留这两支队伍。记录 UUID 和成员行，确认五端 Tab 各有五人。验证普通正式写入时使用隔离服的普通账号和 `EVENT` 流程，测试会话的计分策略另测。
3. 分别给王牌竞速、跑路战士和激光乱斗发布一张名叫 `trial` 的合规地图，其他地图不参与自动选图。前两项各配置两个运行副本，跑酷路线允许两人分别停在中途和终点。激光地图准备四个可区分的分区，所选分区有足够的有效出生点。记下各区坐标和实际计时、得分配置。
4. 每个场景前记录场地阶段、实际名册、会话、地图预留和分数基线。通过服务器日志、允许的只读测试观察点和各客户端记录操作时刻、位置、Tab、显隐及菜单。缺少内部观察点时，通过再次开局、编辑和排队验证释放，并注明哪些内部状态没有直接观察。
5. 以下管理命令由有权限的操作者执行，自助命令由对应选手执行。每组结束等场地恢复后再开始下一组。并发和重入需要在测试夹具或隔离服的同一次服务器调度中发出，手工依次输入命令只能验证普通时序。

## 场景一　预留与副本隔离

在正式倒计时内依次发出以下命令。

```text
/cc event start acerace trial Red --arena 2
/cc game start acerace trial Blue --arena 2
/cc game start acerace trial Blue --arena 3
/cc game start acerace auto Blue
```

- 第一条受理后即保留红队、两名成员及副本 2。第二条说明 2 已预留，第三条说明 3 超出 1 至 2 的合法范围。拒绝后蓝队仍可用。最后一条选副本 1。
- 等两个副本都准入。各自有两名玩家，同一赛道上两场选手按本局显隐，5 号留在大厅。所有客户端仍有完整 Tab。地图级编辑应被拒绝。
- 在红队进入正式比赛的 `PROGRESS` 前执行 `/cc event stop acerace`。副本 2 退场，副本 1 的计时、选手和局次不变。蓝队正常完赛。两局都不增加正式分数，正式项目可能已有计分登记。再启动一次副本 2，确认没有残留占用。

## 场景二　保护名册、跨轮与重连

先在无比赛时建立临时用于检查的第三支正式队伍。

```text
/cc team add Reserve green #55ff55
/cc team member add Reserve Racer05
/cc event start acerace trial Red --arena 2
/cc team member delete Red Racer01
/cc team member delete Reserve Racer05
```

每次队伍操作等待反馈。红队的删除被拒，Reserve 的删除生效。停掉这场竞速，在 `Reserve` 已空且没有未完成的修改后执行 `/cc team delete Reserve`。确认只剩红蓝两队，再检查三轮正式赛。

```text
/cc event start lasershowdown trial all --arena 2,4
/cc game start acerace auto Red
```

1. 两条命令同一 tick 先后发送。手动局应被拒绝，正式局仍按原计划开赛。所有轮次四人只在 2、4 区活动，5 号留在大厅。每轮独立局次，三轮属于同一赛程和同一次计分登记。默认首轮赛程倒计时 10 秒。后续轮先展示上轮结果 10 秒，再倒计时 5 秒，入场后准备 12 秒并显示最后 5 秒标题。轮间自由移动应无位置回退，同世界正常高度的选手只在下轮入场时收到一次传送。
2. 1 号在允许回场的阶段断线，其他四端 Tab 降到四人。重连后核对原席位、队伍和替补标志，五端 Tab 恢复为五人。需要确定性分数时单独再跑一次全员在线且无击杀的对照场。
3. 在轮间旧场地已释放、下一轮尚未开始时再尝试手动抢红队、把 5 号加入蓝队和编辑计划内地图。三者均应拒绝。未入场也不能解除赛程对名册的保护。
4. 等第三轮结算、场地恢复和积分写库。用赛程日志核对各轮的准入与完赛，再按玩家、计分登记和事务检查增量。若测试配置为四人每轮并列第一、每人每轮 60 分且无其他奖励，新增 12 笔共 720 分。按实际规则计算其他配置的预期。重新开赛应恢复首轮准备时长，不能沿用上一场末轮的选择或计时。

## 场景三　DAILY 与正式局并行

1. 执行 `/cc switch daily`。2、4 号各自用 `/cc play` 选择跑路战士。让 4 号从过期菜单选择已停用的游戏，或在隔离测试中提交相同的选择请求。应拒绝并保留原选择，不新增队列。若菜单已自动刷新，单独用测试覆盖过期请求。
2. 在排队倒计时结束前执行 `/cc event start acerace trial Red --arena 2`。1 号再排队应被拒绝，2 号不能同时被日常局录取。让 3、5 号排王牌竞速。按允许单人开局的配置，预期为正式竞速副本 2 两人、日常竞速副本 1 两人、日常跑酷一人。检查三场的实际选手、显隐和计时。
3. 4 号完整跑完路线。3、5 号分别使用 `/cc play leave` 退出日常竞速，红队在介绍阶段用 `/cc event stop acerace` 停止。核对两场竞速分别释放，跑酷完赛者新增一场有效明细、总榜和单图统计。使用从无纪录的玩家时核对每种应产生的纪录，已有成绩时检查最佳值。正式分不增加。
4. 再用两个独立排队者进入同一场日常跑酷。一人完整完赛，另一人保持未完成后主动退出。最后一名未完成者离开即进入结算，无需等整局超时。只统计有资格的完赛者，退出者没有该局明细。区分开始结算、赛后展示、回到大厅与战绩可读这四个时点。
5. 执行 `/cc switch championship`，检查队列清空、临时队和日常会话释放、正式队伍及替补身份保持。另测在日常局运行期间切换模式，确认已经开始的对局仍可完成。

## 场景四　可控的异常和迟到回调

通过[测试指南](../04-development/02-testing.md)中的定向测试命令选择下表的测试类。用可控的时钟、未完成的异步结果和隔离数据库触发故障。不得对运行中的生产服务注入故障。

| 测试 | 控制的输入 | 断言 |
| --- | --- | --- |
| `RoundScheduleTest` | 先到 10 秒后确认登记，再交换顺序，另测失败、停止后重开 | 两项都完成仅开一次，旧结果不影响新赛程 |
| `PairedGameStartTest` | 一个副本预热失败，另一个未完成，或回滚中抛错 | 未放行的准备全部取消，原始错误保留，其他副本也得到清理 |
| `EventRoundSettlementTest` | 名册返回后延迟恢复，一个副本失败或原场地被复用 | 等待所有恢复，失败不推进，旧清理不能触碰替换局 |
| `ScheduleCleanupTest`、`EventUndoTest` | 停止、重开、撤销时让目标登记或释放结果发生变化 | 只释放原赛程，撤销依赖正确登记与释放确认 |
| `DailyMatchWriterTest`、`DailyStatsManagerTest` | 最后一张表拒绝写入、部分重放、慢事务、快照加载失败 | 整批回滚，新玩家只累计一次，提交前读者仍看到旧快照，后续成功更新包含历史 |
| `PlayerIdentityConcurrencyTest` | 同名不同 UUID、并发登录、大小写变化、改名和转队 | 同名不能接管他人历史，重复请求幂等，成员行及替补保留 |

## 场景五　分区缩放与会话回收

本场景使用独立名册与计分基线，避免改变前面五客户端场景的数据库差额。按[分区样本](01-game-start-validation.md#动态分区与分席)扩充到最多 64 个席位，分别准备激光、霜冻决斗、烫手鳕鱼和 TNT 飞跃四区图。

1. 以 2、4、5、8、12、16 支四人队依次执行 `--arena auto`，启用区数应为 1、1、2、2、3、4。逐队统计各区人数差最多 1，跨队汇总在 8 队时为 `16+16`，12 队时为 `16+16+16`。对照四个 [`*GridTest`](../04-development/02-testing.md#场地会话与动态分区回归) 的分配结果。
2. 在同一 `ArenaSlot` 依次运行 `all`、`2,4` 和两队自动局。每次重开都核对 `SpectateMenu` 只列活动区，实测传送落点、边界和机制。旧菜单点击与旧区块预热完成后均不能改变新局。
3. 分别走正常结算、加载期中止、进行中重置与场地注销。按 `ArenaSlotSessionLifecycleTest` 记录原 `GameRun`、`MatchSession` 和 `EventScope`。确认原局恢复结果、场地引用清空、作用域失效和任务取消。复用时新会话只处理一次移动，旧伤害、持鱼和重生回调无效。注销后管理器不再返回已释放副本。

## 核对数据库

仅连接本次隔离库。在操作前后各取一次下列只读结果。先等相应日志与后台写入完成。`runId` 可能在同项目重开时沿用，按新增的行和事务计算差额。已失效和测试记录不计入正式结果。`GameSettlement` 把本地 `player_points.round` 写成固定文本 `scc`，无法从该列还原小轮序号。需要逐轮核对时记录服务端的局次、轮号与结算时刻，配合每轮提交完成后的查询结果。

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

如果正式积分明细与排名暂时不同，先检查待写日志和计分登记。如果 DAILY 的菜单、网页或 PAPI 暂未变化，先区分事务失败、后台快照未发布和地图简称冲突。详见[数据一致性与交付](../04-development/08-data-and-delivery.md)。

## 收尾和证据

- 检查所有已用场地回到 `WAITING`，无遗留名册、暂留、会话、临时队、编辑锁和计时条。五人回大厅，逐端核对 Tab 与实体显隐。查找本次启动以来的异常、未处理拒绝和重复结算。
- 记录构建版本、服务端版本、是否经过代理、数据隔离方式、客户端数量、地图与计分配置、事件次序、每轮身份、前后差额、失败和跳过项。只保留脱敏证据。未走代理时不能据此宣称跨服或生产验收完成。
- 关闭测试连接、服务端和临时存储进程，清理本次专用世界、凭据及日志。单次报告放在临时目录。真实服的上线条件见[发布、验收和回退](../04-development/08-data-and-delivery.md#发布验收和回退)。
