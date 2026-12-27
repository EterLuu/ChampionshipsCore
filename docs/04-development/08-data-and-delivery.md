# 四方言数据库、积分 WAL 与交付准则

修改前列出会同时变化的数据、谁负责提交、何时对玩家可见，以及提交结果未知时如何恢复。涉及同一场次时先读[比赛生命周期](07-match-lifecycle.md)。本文用于设计与代码审查，安装方式和制品路径以[插件升级](../../README.md#插件升级)为准。

## 四方言数据库

`database.type` 选择方言。网络数据库使用隔离的 Core 库和账号，切换方言前迁移并核对数据。修改连接配置后重启。

| 方言 | 基线 | 连接与验证 |
| --- | --- | --- |
| `MARIADB`、`MYSQL` | `schema.sql` | 分别用真实实例验证建库、升级、事务和幂等写入 |
| `POSTGRESQL` | `schema-postgresql.sql` | PostgreSQL 18，预建 `database.schema`，默认 `public`。用 `database.ssl-mode`、`database.ssl-root-cert` 配置 SSL |
| `SQLITE` | `schema-sqlite.sql` | `database.sqlite-file` 默认 `state/championships.db`，单连接、WAL 模式，使用本地磁盘 |

`DatabaseMigrationController` 按 `cc_schema_migrations` 顺序执行至 v25。三份基线、增量迁移和[四方言测试](02-testing.md#隔离数据库与消息服务)同步维护。

| 数据 | 持久化与约束 |
| --- | --- |
| 地图与禁言 | `cc_maps` 以 `mapId` 关联登记、日常写入和改名。`cc_public_chat_mutes` 保存公共聊天禁言 |
| 队伍 | v22 增加 `teams.entrantKind`，已有记录按 HUMAN 处理。账号类型不能依靠名称推断 |
| 活动赛事 | v23 `event-finale-outcome` 增加可空 `cc_active_event.finaleJson`。`FinaleOutcome` 保存游戏、冠军队名、裁定方式和时间，读取旧记录时允许无结果 |
| 正式赛投票池 | v24 `vote-pool-state` 新建 `cc_vote_pool`。唯一一行使用 `id=1`，`restricted` 表示是否限定范围，`gamesJson` 保存有序去重的计分游戏，`updatedAt` 记录写入时间 |
| 霜冻决斗键名 | v25 `frostbite-showdown-name` 将积分、日常、地图登记和两处 `gamesJson` 中的旧名 `FrostbiteFrenzy` 改为 `FrostbiteShowdown`。已发布的地图清单和积分日志不改写，由 `GameTypeEnum.fromStored` 兼容读取 |
| 决赛写入 | 准入时捕获赛事 ID，`EventStateStore.recordFinale` 按原赛事写入，禁止迟到结算覆盖替换后的赛事。测试和 DAILY 不写该裁定 |

## 先确定写入边界

| 操作 | 唯一写入入口或协调方 | 允许对外公布的时间 |
| --- | --- | --- |
| 普通正式局积分 | `GameSettlement`、`ScoreJournal`、`RankDaoImpl` | 本局预写日志确认后可公布比赛结果，数据库提交和排行榜刷新另行确认 |
| DAILY 赛果 | `DailySession`、`DailyStatsManager`、`DailyMatchWriter` | 对应事务成功且后台统计快照构造完成后 |
| 赛中计时纪录 | `DailyStatsManager.recordPlayerTime` 及相应 DAO | 独立纪录写入成功后，不能用它推断整场已结算 |
| 玩家身份 | `PlayerDaoImpl`、`PlayerIdentityRows` | 身份事务确认并通过对应连接及会话校验后 |
| 正式队伍 | `TeamManager`、`TeamDaoImpl` | 持久化成功，原修改请求仍有效，在服务器线程发布 |
| 地图改名 | `MapRenameService`、`MapRecordRenameTransaction` | 提交前保留源和目标名，提交后开放新注册并刷新读模型 |

SQL、连接、事务、schema 和 DAO 都放在 Core 的 `database/`。活动代码通过领域入口传递不可变参数。调用者负责确认当前会话与业务资格，DAO 负责锁定数据、校验数据库前置条件、事务、幂等与错误传播。禁止在命令、GUI、玩法事件和占位符中执行 SQL。禁止在 tick 或玩家实体线程等待数据库完成。

`DatabaseManager.loadAsync()` 先建立连接池并运行 schema 迁移，成功后才对外开放依赖数据库的功能。初始化失败时记录根因并禁用插件。不要让监听器或命令在数据库半初始化时进入业务路径。

沿用所属服务有序的任务队列。后台任务接收值快照，不持有可变的玩家、队伍、场地或世界供异步读取。`LifecycleTasks` 的令牌关联具体加载周期。提交前验证令牌，发布时复查有效性。停服或重载后旧任务不得改写新缓存。读者应始终拿到一份完整快照，不能先清空公共缓存再逐行填充。取消、同步抛错、调度拒绝、回滚失败及完成回调抛错都应令调用者获得明确结果。

## 正式积分与撤销

1. 启动普通正式项目时先登记计分场次。`ownerSessionId` 区分本次赛程，`scoringRunId` 识别排名登记。未撤销或重置的同一项目可能复用登记。每笔分数还有自己的事务 ID。写入与重放保留原 ID。本地 `GameSettlement` 的 `player_points.round` 沿用固定值 `scc`，不能将它当作小轮号或去重键。
2. 结算前冻结本局名册和分数。`ScoreJournal.append` 通过 `PendingPointTransactionStore` 将一批分数追加为 `state/pending-point-transactions.wal` 中的一帧，完成 `FileChannel.force(true)` 后才确认接收。数据库按待写批次在同一事务提交。首次 `stageAll` 失败但日志存储仍保留冻结批次时，原调用保持待确认。重试实际落盘后才完成同一个确认，禁止另建批次或提前宣布完赛。恢复启动读取待写数据，重试提交尚未得到数据库确认的事务，提交成功后再确认并移出待写集合。
3. 日志已确认而数据库暂时失败时，保留原事务等待重试。检查日志、待写项和数据库中的事务 ID，禁止手工重复加分来处理尚未刷新的排行榜。`flush` 要求已验证的待写项全部得到确认。
4. 撤销以最近的状态行、游戏和计分 UUID 为目标，处理同一登记下的全部轮次、副本及仍在日志里的事务。数据库确认后才移除相应待写项，旧分数重放不能复活已撤销的场次。
5. 重置赛程删除登记，保留原始分数记录。跨届导入按同一事务使旧分数失效并清理赛程，同届换人保留登记。正式排名与归档按当前登记读取。测试成绩保留测试标记和会话身份，不能进入正式榜。

积分 WAL 与 SQLite 自身的 WAL 独立。`PendingPointTransactionStore` 的文件以 `CCWAL001` 开头。每帧用 CRC32C 检错，`FileChannel.force(true)` 完成 fsync 后才确认。改名失败只按捕获的事务 ID 补偿，见[地图重命名契约](05-world-templates-and-virtualization.md#地图重命名契约)。启动时截断不完整的尾帧，保留此前完整批次。文件头错误或完整帧校验失败时停止恢复并保留文件。待写清空或累计 64 次确认后，以强制落盘的临时日志原子替换旧文件。升级时导入旧 `state/pending-point-transactions.yml`，持久化成功后重命名为 `.yml.migrated`。

排名在启动、积分提交、撤销、游戏顺序变化、名单导入和 Redis 通知后刷新。每 1200 tick 重试待写项，存在待写或脏数据、或距上次成功刷新已满一分钟时重读排行榜。活动赛事和公共聊天禁言分别存放于 `cc_active_event`、`cc_public_chat_mutes`，使用 `EVENT` 和 `CHAT_MUTE` 通知其他 Core 实例刷新缓存。数据库就绪后，空表可从 `state/active-event.yml`、`state/mutes.yml` 一次性导入，成功后原文件加 `.migrated` 后缀。已有数据库记录优先。

`GAME` 的局内分数、DAILY 的独立记录以及三个决赛的裁判结果不走普通正式积分提交流程。远端结果须核对原场次、代次、顺序、名册及结果摘要，再按协议提交。详见[停赛与撤销](07-match-lifecycle.md#停赛与撤销)及[跨服架构](../01-getting-started/02-world-remote-architecture.md)。

### 远程世界游戏交还

Bingo 与速通猎人沿用既有表名，按 Worker、槽和场次恢复。`remote_bingo_matches` 的 `state` 与 `workerReleased` 分别表示比赛状态和世界占用是否结束。v17 增加 `lastEventSeq` 和交还列。`RemoteWorldStore` 将活动局连续序号、inbox 和状态变更放进同一事务。丢失提交响应后通过已提交事件身份继续确认，不能重放奖励。孤局只允许有效的末次交还凭据跨序号缺口对账，不补旧游戏。升级先排空旧版本终局，详见[迁移和回退](../01-getting-started/02-world-remote-architecture.md#升级与回退)。

远端完成序号与事件序号各自连续。`RemoteBingoScoring` 使用冻结名册与原交易身份提交已封存的奖励，`SETTLING` 等待本次预写确认。生产验收同时核对未交还数、待写交易、消息积压和实际登录就绪。对账查询见[只读核查](../05-validation/07-bingo-regression.md#只读核查)。

## 跨主机赛事同步

`WebEventApiClient` 只请求配置的 cc-web 主机。跨主机使用 HTTPS，配置 `leaderboard-sync.base-url` 和 `leaderboard-sync.hmac-secret`。客户端 ID 固定为 `cc-core`。CORE 密钥也用于测试租约请求和派生验票密钥，与 AUTH 和 BOT 分开管理，见[签名密钥](../03-operations/01-configuration-reference.md#签名密钥)。这组连接参数也供赛事命令使用，定时 DAILY 推送单独启用。两端各自管理数据库，不共享连接和文件系统。

1. `/cc event teams import <赛事配置链接或令牌> --confirm` 从链接提取令牌或直接使用令牌。校验赛事和名单后提交。同届保留积分与轮次，跨届在同一事务使旧分失效并清理赛程。
2. `/cc event sync` 在赛程空闲时用 HMAC 请求当前未归档赛事的最新阵容，核对返回的赛事 UUID，再更新成员与替补。
3. `/cc event export [冠军队伍]` 先写 `state/exports/<slug>-results.json`。省略冠军只预览。指定冠军且凭据有效时签名上传，成功后归档。失败保留文件，按同届结果幂等重试。没有凭据时仅保存本地文件。验收参照[正式赛事流程](../03-reference/01-commands.md#正式赛事建议流程)。

导入和同步均以返回的赛事游戏重置[正式赛投票池](../02-games/05-presentation.md#投票与计分)，覆盖管理员此前的调整。数据库就绪时预加载 `VotePoolStore`。保存或清除后发布 Redis `EVENT` 通知，其他 Core 重读赛事和投票池。发现变化时回到主线程调用 `VoteManager.ballotInputsChanged()`，定期对账也走同一路径。`state/vote-pool.yml` 仅供数据库未初始化的轻量环境使用。

### 迁移验收

在四种方言分别从空库和已有 v21 数据启动。核对 v22 默认队伍类型、已有队伍与名册关联、v23 空决赛结果的加载、已裁定赛果的重读和重启后的榜单。从 v23 升到 v24 时，核对空表继承未归档赛事、显式 `all` 重启后仍生效，以及其他节点的选票刷新。重跑不能重复添加列或重复登记分数。数据库结构版本与 YAML v2、地图修订相互独立。

`RedisConsumerLoop` 控制命令与阻塞读分用连接和超时。核对 `max(10s, block + cmd)`、抖动退避、瞬态日志限频与恢复复位。在重投场景比较原事务 ID 和 inbox 序号，禁止以清库或丢弃 pending 消除积压。

## 日常战绩

- [速通猎人](../02-games/04-daily-mode.md#速通猎人日常局)从本地会话或远程场地读取相同的结算快照。总胜场和四项阵营统计累加，只有 `DRAGON_SLAIN` 写入速通者的计时纪录，榜单取最短时间。
- Bingo 记录完成数、连线、首抢和明确的规则胜者。队友离开后仍更新留场成员。全零无胜者，不能从原始积分自行推选。
- `DailyMatchProgress` 随 `DailySession` 持有进度、里程碑和去重信息。开局、退出、结束按实际场次归属判断。`startSettlement()` 只成功一次，冻结要提交的玩家、统计和纪录。结算后迟到的进度更新不再进入这场比赛。
- `DailyStatsDaoImpl.saveMatch` 在一个数据库事务中写明细 `daily_match_results`、总榜 `daily_player_stats`、地图统计 `daily_map_player_stats`、跑路战士纪录 `daily_pkw_records` 和速通猎人屠龙纪录 `daily_player_records`。只给本次新插入的明细加聚合值。某位玩家后续写入失败要回滚这一批的所有表。
- 明细唯一键为 `(matchId, uuid)`，相同明细重投不重复累计。部分重放只补新玩家。当前实现依赖该表唯一键的语义，新增唯一约束前要重新检查重复键的错误分流，不能吞掉长度、格式或其他约束错误。
- 瞬态、可恢复或 SQLState 以 `08` 开头的连接错误，使用新连接重试一次。提交应答丢失后如果发现已经有行，则从已提交数据库重读。持续故障会记录错误，可能导致该场战绩未入库。**DAILY 没有与正式积分等价的持久预写日志。** 持续失败时核对场次、明细与聚合，不得把客户端已返回大厅视为战绩已写入。
- `DailyStatsManager` 使用同一后台队列构建 `DailyStatsTables`、`DailyLeaderboards` 与只读 `DailyStatsSnapshot`。慢写期间继续提供上一份完整快照。更新失败会使下一次成功更新重新读取完整数据。主线程菜单与 PAPI 不回库查询。地图改名后读取事务实际合并的结果。
- 网页和菜单按地图注册名精确查询。PAPI 中缩写后的标识可能重名，冲突时不给出错误榜单。独立计时纪录的键包含地图版本、规则版本与类型，前三名复用 `DailyRecordEntry.podium` 的排序。增加指标时同步检查总榜、单图、同分、空值、数值格式、网页支持和占位符。

## 队伍与身份

正式队伍按 UUID 维护 `formalTeamByPlayer` 反向索引。名单增删、转队、身份替换和数据库对账与该索引一起更新。临时队伍有独立生命周期。

- 玩家事实使用 UUID。普通建档只接受当前身份模式确认的 UUID。已占用同名的其他 UUID 必须走明确迁移。历史分数中的同名记录不能证明账号归属。改名和迁移要保留原队伍关系及替补标志，见[登录、冲突与迁移](04-player-uuid-contract.md)。
- `TeamManager.edit` 为一次队伍变更取得所需资源并返回结果。`TeamEdit` 在所属生命周期内执行后台工作及服务器线程发布。创建、删除、名单替换、成员增删和转队都需处理同步异常、异步失败、取消与卸载。不要在数据库确认前删掉缓存，旧请求不能解除后来请求的保护。
- 转队核验来源队伍 ID、目标队伍对象和选中成员 UUID，更新原成员行。为当前玩家展示队伍时区分正式身份、临时队和大厅身份。DAILY 或测试分配不得改变正式名册。
- `TeamDaoImpl.readRoster` 通过一次左连接取得队伍和成员快照，包括空队。`FormalRosterUpdate` 检查队伍 ID、名称、颜色和成员的关联变更。受保护队伍的变更连同相关转队一起延后，不相关队伍继续刷新。禁止先跳过活动队，随后又在统一成员循环中把新成员写回该队。

## 变更数据库和配置

1. 说明新字段属于哪个实体、何时可以为空、如何识别重复写、现有数据怎样回填。检查登录、改名、批量 UUID 迁移、地图改名、归档、重放、撤销、玩家删除、排行榜与缓存。
2. 空库基线位于 `core/core-runtime/src/main/resources/database/`，MariaDB 和 MySQL 共用 `schema.sql`，其余为 `schema-postgresql.sql`、`schema-sqlite.sql`。三份基线同步维护。既有安装的升级在 `DatabaseMigrationController` 尾部增加连续且唯一的新版本。不要编辑或调换已发布迁移。迁移按 `cc_schema_migrations` 记录的版本执行，要能承受中断后重试及并发初始化。测试空库、旧库、重复执行和中途失败。
3. 持久化新地图名字段时接入 `MapRecordRenameMigration`。模板目录移动由 `MapTemplateStore.renameTemplate` 负责，记录逆操作并验证同名目标冲突。数据库提交前可回退本次操作，提交后刷新失败应重读，不反向改写已提交数据。
4. 配置路径归唯一 schema，字段分组和静态发布见[配置字段归属](01-development.md#配置字段归属)。区别键缺失、显式空值、格式错误与未知版本。新增文本使用资源默认值，并核对已有覆盖值。不要用 Java 里的新字符串修补缺失的资源。
5. 删除旧格式前查实际运行配置、默认模板、外部依赖、历史快照和读取入口。确需迁移时明确源版本、目标版本、增量变换、未识别项的拒绝方式与保留项。配置结构版本与相应 JAR 同批交付。不要用降低版本号、启动时覆盖整份配置或保留旧方法转发来掩盖迁移失败。

## 合并前的评审清单

- [ ] 写清变化的玩家行为、受影响模块、操作入口、调用方、持久数据及保留的自定义配置。移除旧入口时检查反射、命令、事件、序列化、资源引用、文档和测试。
- [ ] 每份可变状态只有一个维护者。可以指明有效期、触发者、最后一次写入和回收点。跨线程传值有明确快照与发布位置。
- [ ] 覆盖成功、拒绝、部分成功、超时、重复、迟到、断线重连、停止后立即复用和卸载。失败场景同时检查未参与的队伍、副本或新连接。
- [ ] 共享行为已核对 Core 和 Worker 两端实现、资源、实际配置及协议测试。只需一端发布时，注明另一端仍兼容的依据。
- [ ] 记录验证命令、测试数、跳过项、服务端版本和环境边界。按[测试指南](02-testing.md)运行静态检查、受影响模块与依赖测试，涉及共享行为和跨模块重构时做完整回归。
- [ ] 运营指南描述最终行为，开发契约记录责任边界，验证手册可复现输入和预期。一次性数据、日志、截图和迁移工具不进入仓库。

## 发布、验收和回退

### 交付前

- 以源码改动与实际打入插件的模块为准列出制品。从仓库根使用 `-pl` 和 `-am`，跨模块清理使用 `mvn -B -ntp clean package`。共享模块会被打入依赖它的插件，不能只构建中间模块。核对测试失败、错误和跳过项。只改文档时做文档检查即可。
- 检查运行目录实际文件名、配置版本、目标目录及其他待更新文件。配置需要迁移时，在临时目录以实际配置副本做加载验证，核对自定义值、空值和地图发布状态。开发文件与日志不得包含运行凭据。
- 只把受影响的同名制品放到对应位置。Core 与 AuthBridge 使用 Paper 的 `plugins/update/`，Worker 使用 Folia 的 `plugins/update/`。禁止直接操作这两服的运行 JAR。AuthProxy 在 BungeeCord 的 `plugins/` 根目录按同名替换。保留其他待更新文件，不创建 JAR 备份。无损坏证据不额外做例行归档完整性检查。

### 生效与验收

1. 分别记录构建通过、更新目录已投放、重启已生效、功能验收完成。前一项不能证明后一项。若用户暂停验收，保持运行实例和在线会话原状。
2. 关准入并排空赛程、写队列与跨服交还。每次重启前验证两服 `list` 与代理 `glist` 同时为零。按[三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级)依次处理 `proxy → worker → paper` 中的受影响节点。
3. 核对本次启动时间、更新文件已被处理、插件启用、数据库迁移、地图加载、语言与展示、队伍信息、命令和占位符。代理还需查看 `proxy.log.0` 的 AuthProxy 启用记录与监听状态。涉及跨服时核对路由、就绪、到场、回程和重置。
4. 使用批准的验收范围检查真实行为。完整三轮、异常中断、故障注入和破坏性数据库用例放在隔离环境。生产复核不能直接套用隔离数据库与测试世界命令。

### 失败与回退

- 启动失败先确认加载的是哪份制品和哪一版配置。保留首个异常、后续清理失败和受影响范围。配置校验失败可能使菜单、PAPI 与其他依赖注册一起失败，应先处理最早的失败。
- 尚未重启时，确认待更新文件属于此次发布再替换为经验证的制品，不碰运行包或其他待更新项。需要回退代码时按已知提交重新构建，并沿用平台更新方式。
- 若数据库、计分日志、世界资源或跨服持久消息已产生新格式，先停止相关写入，检查读写兼容与恢复点。无法安全回读时选择向前修复，或按同一恢复点恢复配套数据、配置与程序。不得用旧版计分逻辑混写新版登记。数据恢复与删除按现场授权执行。
