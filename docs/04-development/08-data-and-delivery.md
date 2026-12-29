# 四方言数据库、积分 WAL 与交付准则

本页说明 ChampionshipsCore 的四方言数据库架构、积分预写日志（WAL）、跨主机赛事同步、日常战绩事务、队伍身份读写以及上线发布与回退流程。

## 四方言数据库与迁移

Core 通过 `config.yml` 的 `database.type` 选择方言，空库基线脚本位于 `core/core-runtime/src/main/resources/database/`，升级迁移由 `DatabaseMigrationController` 按 `cc_schema_migrations` 顺序执行至 v25：

| 方言 | 基线脚本 | 连接与配置要点 |
| --- | --- | --- |
| `MARIADB`、`MYSQL` | `schema.sql` | 使用独立数据库与账号，分别在真机实例验证建表和迁移 |
| `POSTGRESQL` | `schema-postgresql.sql` | PostgreSQL 18，预建 `database.schema`（默认 `public`），支持 `database.ssl-mode` 和 `ssl-root-cert` |
| `SQLITE` | `schema-sqlite.sql` | 默认文件 `state/championships.db`，单连接 WAL 模式，适合本地/单服 |

核心业务表与近版结构要点：

- `cc_maps`（`mapId` 关联地图登记、日常写入和改名）与 `cc_public_chat_mutes`（持久公共禁言）。
- `teams.entrantKind`（v22）：标记正式队伍类型（`HUMAN` 或 `BOT`，历史行默认 `HUMAN`）。
- `cc_active_event.finaleJson`（v23 `event-finale-outcome`）：由 `EventStateStore.recordFinale` 按准入捕获的赛事 ID 持久化决赛 `FinaleOutcome`（游戏、冠军、裁定方式、时间；测试与 DAILY 不写入）。
- `cc_vote_pool`（v24 `vote-pool-state`）：单行表（`id=1`）存储正式赛动态投票池开关 `restricted`、有序游戏列表 `gamesJson` 和 `updatedAt`。
- 霜冻决斗名称统一（v25 `frostbite-showdown-name`）：将库内旧名 `FrostbiteFrenzy` 统一为 `FrostbiteShowdown`（已发布清单与积分日志由 `GameTypeEnum.fromStored` 兼容读取）。

## 写入所有权与线程边界

所有 SQL、连接池和 DAO 集中在 Core 的 `database/` 包内。命令、GUI、监听器和 PAPI 禁止直写 SQL，tick 线程和实体线程禁止阻塞等数据库。`DatabaseManager.loadAsync()` 先完成建池和迁移，成功后再启用依赖数据库的业务；后台写队列只接收不可变快照并通过 `LifecycleTasks` 校验加载代次，读者始终读取完整不可变快照。

| 数据类别 | 唯一写入入口 | 对外可见时机 |
| --- | --- | --- |
| 普通正式赛积分 | `GameSettlement`、`ScoreJournal`、`RankDaoImpl` | WAL fsync 确认后可公布单局结果，数据库提交与榜单刷新异步追平 |
| 日常战绩（DAILY） | `DailySession`、`DailyStatsManager`、`DailyMatchWriter` | 单事务提交成功且新只读快照构好后 |
| 赛中独立计时纪录 | `DailyStatsManager.recordPlayerTime` | 独立纪录落库后（不等同于整场结算） |
| 玩家身份与队伍 | `PlayerDaoImpl`、`PlayerIdentityRows`、`TeamManager`、`TeamDaoImpl` | 数据库事务确认且原请求仍有效，再在主线程发布 |
| 地图改名 | `MapRenameService`、`MapRecordRenameTransaction` | 事务提交后开放新注册并重读快照 |

## 正式积分与撤销

1. 普通正式赛开局先登记计分场次（`ownerSessionId` 区分赛程，`scoringRunId` 区分排名登记，每笔分数带唯一事务 ID；本地 `GameSettlement` 在 `player_points.round` 写入固定值 `scc`，不用于区分小轮或去重）。
2. 结算前冻结本局名册和分数，`ScoreJournal.append` 经 `PendingPointTransactionStore` 把整批分数写进 `state/pending-point-transactions.wal`（格式头 `CCWAL001`，每帧带 CRC32C 校验）并执行 `FileChannel.force(true)` 刷盘后才确认接收。
3. 后台按待写批次在同一数据库事务提交，失败自动保留重试（每 1200 tick 自动重试并刷新排行榜），**切勿手工重复加分**；待写清空或每满 64 次确认时原子压实 WAL 文件，重启时自动截断不完整尾帧并重放未提交批次。
4. `/cc event undo --confirm` 按最近状态行 ID、游戏和 `scoringRunId` 停局并锁定撤销同一登记下的全部轮次、副本及尚未落库的 WAL 事务，确保旧日志重放不会复活已撤销的分数。
5. 活动赛事与禁言变更通过 Redis 的 `EVENT` 和 `CHAT_MUTE` 通道通知同库其他 Core 实例刷新缓存。

### 远程世界游戏对账

`remote_bingo_matches` 同时承载 Bingo 和速通猎人的跨服场次记录，用 `state` 与 `workerReleased` 分别追踪比赛终态和世界槽位释放。`RemoteWorldStore` 在同一事务中推进连续 `eventSeq`、inbox 和状态变更；`RemoteBingoScoring` 按开局名册和确定性交易 ID 落分，重投不重复加分。

## 跨主机赛事同步

`WebEventApiClient` 复用 `config.yml` 中的 `leaderboard-sync.base-url` 和 `leaderboard-sync.hmac-secret`（固定身份 `cc-core`，跨主机走 HTTPS），与 cc-web 各自独立维护数据库：

- `/cc event teams import <链接或令牌> --confirm`：导入阵容、轮次倍率和动态投票池（跨届同事务使旧分失效并清赛程，同届保分更新）。
- `/cc event sync`：赛程空闲时通过 HMAC 拉取同届最新名单、替补和投票池，保分保轮次。
- `/cc event export [冠军队伍]`：写出 `state/exports/<slug>-results.json`（省略冠军仅预览；指定冠军且有凭据时自动签名上传并归档，失败保留文件可重试）。

导入和同步会重置 `VotePoolStore` 并在数据库提交后通过 Redis `EVENT` 通知其他 Core 节点调用 `VoteManager.ballotInputsChanged()` 刷新投票菜单。

## 日常战绩

- `DailyMatchProgress` 在 `startSettlement()` 中只允许成功冻结一次本场玩家、统计与纪录；`DailyStatsDaoImpl.saveMatch` 在同一事务内写入 `daily_match_results`、`daily_player_stats`、`daily_map_player_stats`、`daily_pkw_records` 和 `daily_player_records`（速通猎人仅 `DRAGON_SLAIN` 写屠龙耗时），只对首次插入的 `(matchId, uuid)` 累加聚合。
- 瞬态或 `08*` 连接错误用新连接重试一次；**DAILY 没有类似正式赛的持久 WAL**，持续失败会记错误日志，需按 `matchId` 核查，不能把玩家回厅等同于战绩落盘。
- `DailyStatsManager` 在后台队列构造 `DailyStatsTables`、`DailyLeaderboards` 和只读 `DailyStatsSnapshot`，慢写期间继续提供上一份完整快照，菜单与 PAPI 不查库。计时前三名统一复用 `DailyRecordEntry.podium` 排序。

## 队伍与身份

- 正式队伍维护 `formalTeamByPlayer` UUID 反向索引；`TeamDaoImpl.readRoster` 通过一次左连接读取全部队伍（含空队）与成员。
- `TeamManager.edit` 和 `TeamEdit` 协调异步落库与主线程发布，操作受正式赛保护的队伍（含涉及保护队的转队）统一延后，由 `FormalRosterUpdate` 一致处理。
- 玩家身份严格认 UUID，普通建档不覆写同名其他 UUID，改名和转队保留 `isSubstitute` 标记，详见 [玩家 UUID 契约](04-player-uuid-contract.md)。

## 数据库与配置演进原则

1. 修改或新增表结构时同步更新三份基线（`schema.sql`、`schema-postgresql.sql`、`schema-sqlite.sql`）并在 `DatabaseMigrationController` 尾部追加连续新版本，禁止改写已发布迁移；四方言均需测试空库建表、旧库升级、重复启动和中途失败。
2. 任何持久化地图注册名的新表都必须加入 `MapRecordRenameMigration`。
3. 配置变更通过 `ConfigUpgrade` 追加增量步骤，区分缺键、显式空值、类型错误与未知版本，不靠降低版本号或 Java 硬编码字符串打补丁。

## 合并前的评审清单

- 明确说明改动的行为、影响模块、持久数据和兼容范围；删除旧代码前全局查反射、命令、事件、资源、文档和测试。
- 每份可变状态只有唯一维护者，跨线程传值使用不可变快照并检查请求代次。
- 覆盖成功、拒绝、部分失败、超时、重复投递、断线重连、停赛复用和插件卸载场景。
- 涉及跨服共享逻辑时同步核对 Core 与 Worker 两端实现、默认资源、配置和测试。
- 按 [测试体系](02-testing.md) 跑完静态检查与受影响模块测试，并同步更新对应文档。

## 发布、验收和回退

1. **构建打包**：从仓库根目录用 `-pl` 和 `-am` 构建受影响模块（跨模块清理用 `mvn -B -ntp clean package`），核对测试结果与运行目录目标 JAR 精确文件名。
2. **零人更新**：关闭准入、排空比赛、积分 WAL、outbox 和世界交还；每次重启前确认 `paper`、`worker` 的 `list` 和 `proxy` 的 `glist` 全为 0，再按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 顺序更新受影响节点（AuthProxy 替换 `plugins/` 同名包，Worker/Core/AuthBridge 放各自 `plugins/update/`，不覆写运行 JAR、不留备份 JAR）。
3. **启动核验与回退**：核对本次启动日志、更新已消费、数据库迁移、地图诊断、展示和跨服连通性。如果启动失败或新格式不兼容，先停写排查首个异常；尚未重启时可直接替换待更新包，已产生新格式数据时选择向前修复或按同一时间点备份整体回退程序、配置与数据。
