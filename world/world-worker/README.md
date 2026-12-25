# Championships World Worker

`cc-world` 在一个 Folia 进程内分别管理 `bingo` 和 `minehunt`。每个槽最多一场，正式与测试共用本游戏的额度。速通猎人只接受 DAILY 名册。每局按清单预热、散布和启动，猎人等待期间速通者可立即行动。速通者击杀末影龙或猎人全员弃权时速通者获胜，速通者全员出局时猎人获胜。

## 源码导航

`WorldWorkerPlugin` 是唯一启动入口，插件描述沿用原主类。以下包名相对 `ink.ziip.championshipscore.worker`。

- `config`、`command` 读取配置并处理命令。`session` 管理场次索引、名册、时钟与轮间交接。`storage` 保存日志和待发事件。
- `world` 管理三维度世界组、换代与散布。`seed` 执行种子筛选和生物群系采样。
- `routing` 负责到达、离场和恢复，其中 `WorkerRespawnFallback` 处理 Folia 异步死亡与末地返回的落点恢复。`spectator` 负责观赛与可见性，`presentation` 负责侧栏、菜单、队伍与占位符。
- `preparation` 提供准备阶段和配方工具。两款游戏通过 `WorkerGameRuntime` 接入，分别在 `runtime.bingo` 与 `runtime.minehunt` 执行。共同协议与平台实现见[包结构](../../docs/04-development/01-development.md#世界游戏包结构)。

## 要求

- Java 25、Folia 26.3 build 5、PacketEvents 2.14.0、配套 Core、Redis 和代理的 BungeeCord 消息通道。
- 推荐 Chunky，缺少时使用串行异步区块请求。PlaceholderAPI 可选。升级 Folia 前须在隔离环境复验原生挂载、传送与关闭。
- 使用独立的常驻主世界作为等待区，如 `level-name=world`。为两场比赛及换代期间短暂共存的新旧世界预留内存与磁盘。持久化插件数据目录和世界目录。

## 构建与安装

从仓库根目录运行 `mvn -B -ntp -pl world/world-worker -am package`。产物位于 `world/world-worker/target/championships-world-worker-2.0.0-SNAPSHOT.jar`。同一进程只加载一个 Worker。首次安装默认关闭，检查配置与代理再启用。

生产目录是 `/servers/cc-world`，MCSM 昵称为 `cc-world`。升级时先确认 `/servers/cc-world/plugins/` 中已安装的精确文件名，仅将同名制品投放到 `/servers/cc-world/plugins/update/`。按[滚动流程](../../docs/03-operations/01-deployment-and-migration.md#三服滚动升级)在每次重启前核实两服 `list` 与代理 `glist` 为零，依次验收受影响的代理、Worker、Core。

## 配置

完整配置见[默认资源](src/main/resources/config.yml)。新装使用 `worker-id: world-1` 和 `proxy.return-server: cc`。Core 的 `world-games.worker-id` 须与实际 ID 一致，代理后端注册名由 `world-games.worker-server` 指定，新装默认 `world`。检查要远程运行的游戏已在 Core 的 `world-games` 下设成 `REMOTE`。

首次启动若新目录缺少配置，自动从相邻的 `ChampionshipsBingoWorker` 复制 matches、outbox、test-releases 和 config.yml，保留旧 ID、连接和密钥。冲突文件会阻止导入。先排空旧版 Redis 流与交还记录，旧版消息可解码，旧流不会自动迁移。协议 v13 按 Worker 和槽分别收发。启动时 `WorkerStorageMigration` 将旧根目录和旧 `minehunt/` 目录下的比赛日志、待发事件及交还记录分别归入 `slots/bingo/` 和 `slots/minehunt/`。同名不同内容的记录会中止迁移，核对后重试。旧插件目录仍留作迁移来源，请在验证导入后将其移出插件目录。

两槽与 Core 采用相同的三维度结构。在 `slots.bingo.world` 或 `slots.minehunt.world` 下分别配置 `overworld`、`nether`、`end` 的 `border`（直径）和 `pregen-radius`（预生成半径），单位为格。旧版两组三项数组会自动转换，已有新键优先。初次挂载使用本地设置，开赛按清单应用边界。`cc.admin` 可执行 `/cc world reload` 同时校验两槽设置，空闲时立即更新边界，调整后的预热半径用于下一次建代。每次准备以 Core 的 `MatchManifest` 为准。建议在 Core 使用[边界命令](../../docs/03-operations/01-configuration-reference.md#世界游戏执行与调参)调整和保存。正在比赛及已提交的预热任务保持原值。半径 0 仍预热中心区块。

## 双槽运行

`bingo` 与 `minehunt` 分别消费本槽的命令流，向对应事件流回报。Redis 的回程就绪信号由两个槽共享。传送前重新核对连接、场次和代次。等待世界禁止伤害、破坏、交互与传送门。Tab 保留所有在线玩家，实体显隐、队聊、观赛、侧栏和普通聊天按场次处理。管理员从控制台用 `/cc game stop bingo --confirm` 或 `/cc game stop minehunt --confirm` 指定要停止的比赛。

速通猎人在 Core 完成[阵营选择](../../docs/02-games/04-daily-mode.md#速通猎人日常局)，按冻结的 UUID 准入。Worker 使用正计时，不因达到某个时长强制结束。速通者在出生环上分散，猎人集中在安全出生点，默认等待 30 秒。猎人用指南针追踪同一维度的方位或目标最后离开的传送门。末影龙死亡、速通者全员出局或猎人全员弃权时回传胜负、耗时和个人战斗数据。

## 登录、复活和可见性

1. `WorkerListener` 查死亡或零血量，先原生重生。Folia 尚未放置活体时等实体线程确认。旧连接回调不得接管新连接。
2. `WorkerArrivals` 核对 UUID、槽、场次和代次。`WorkerPlayerRecovery` 按角色选有效落点，排除死亡坐标。传送成功后再应用模式、题卡与装备。
3. `WorkerVisibilityManager` 协调显隐。服务器旁观者对客户端呈现冒险模式，保留完整 Tab。三格及以上同世界传送经 `SpectatorProtocolGateway.teleportAsync` 执行 Blink-Cut。观众能看到隐身目标，禁止推进任务。
4. 槽交还前核对真实离服，回程恢复大厅，受管身份不得跨场残留。猎人重生与速通者淘汰按[逐游戏恢复表](../../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)分别判断。

## 展示与配置边界

Worker 的 `migrateIfNeeded` 在合并默认值前用 `ConfigUpgrade` 检查 v2 基线。版本变更逐步转换并原子替换。只在本机维护执行环境与连接。种子筛选独立配置于 `seed-filter`，默认文件为 `.world-seed`。沿用默认路径时，旧的普通文件 `.bingo-seed` 自动改名。两者同时存在时保留 `.world-seed`，清除旧文件。旧默认 Redis 消费组迁为 `world-workers`，自定义值保留。Core 从 `games.yml` 读取 Bingo 预设和两款游戏的世界设置。

两款游戏共用 `WorldMatchPresentation`。Core 解析 `config/message.yml` 中的文案、`config/gui.yml` 中的共享按钮以及 `config/scoreboards.yml` 中的侧栏。`PresentationBundle` 携带 `presentation.theme.*` 以及有效的菜单与控件模板，Worker 按局恢复 `ThemePalette`。任务文本、观战控件、队友列表与侧栏都使用冻结资源。MiniMessage 参数单次展开，原生侧栏填 `{...}`。题面或模板损坏时核对配套版本和准备阶段错误，禁止手工改写清单或摘要。参见[展示契约](../../docs/04-development/09-presentation-resources.md#跨服任务与卡片资源)。

## Bingo 出生点搜索

每队在分配区和备用区共用 `scatter-max-tries` 次区块加载额度。默认 32 次，日常 40 次。并发不超过四次。区块内最多检查 256 列，先找本队分区，再尝试与现有队伍保持间隔的候选区块。同队复用同一安全点。地形全部不合格或世界加载失败会中止比赛并进入退场，不能用公共出生点补齐。准备阶段掉线重连先回等待区，搜索完成后再统一安置。详细边界见 [Bingo 开发准则](../../docs/04-development/10-bingo-development.md)。

## 成对升级与恢复

1. 按[升级与回退](../../docs/01-getting-started/02-world-remote-architecture.md#升级与回退)核对两端版本、语言、数据库和世界布局。代理服务名、面板昵称、容器主机名各自核对。一个 Worker 只指回一个 Core，由这个 Core 持续声明可登录。
2. 下文路径均相对各自的槽目录。旧版有 `test-releases/*.release` 时，先让旧进程完成对应的重建和交还。新版发现这种记录会拒绝启动。不要删除文件绕过检查。
3. 新进程恢复时先重放 `outbox/`，再核对 `matches/<matchId>-<epoch>.claim`。正常占用记录三个维度的 UUID、复用许可、已落盘序号、终态和预留的释放事件。准入被拒的记录保存原因，不占世界。中断的局走中止和交还，不能从上次画面续赛。
4. `matches/settled/*.receipt` 保存已交还的原始事件，防止旧 PREPARE 再次取得世界。它是长期凭据。按活动 `*.claim` 和待发事件判断是否有积压，不能把整个目录当缓存清空。
5. 检查新进程的 `World slot ready`，再启动配套 Core。恢复期间可能需要先完成一次世界轮换。Core 登录就绪后检查回程键续期、未交还场次及两边的消费进度。

### 测试场次的退场

正常 `TEST` 和 `TEST_EVENT` 每轮都返回大厅，等候原名册重新认证。Core 中止时可在 `ABORT` 携带已撤销的测试 UUID。`WorkerRoster` 只接受原场名册的有效子集，重投不能清除已经记录的撤销。`WorkerReturnRouter` 对仍在途的晚到连接也重新核验资格。已撤销者不等回程心跳，直接断开。发出请求后继续核实玩家真实离开，不能提前换世界。

检查退场时把 Core 到场事件、Worker 实际登录、代理离服和最终交还分别计数。中止恰逢转服时，前两者可能不同。若同一 Bot 反复被大厅拒绝，核对原场次、代次、持久预留和当前租约。禁止手改清单或按名字踢人。见[受管测试会话](../../docs/05-validation/07-bingo-regression.md#受管测试会话)。

## 世界重置接入

在服务端工作目录由面板调用 [world-reset-loop.sh](../../scripts/world-reset-loop.sh)，传入完整 Java 启动命令，例如

```bash
bash world-reset-loop.sh -- java -jar folia-26.3-5.jar --nogui
```

每代独立创建同种子的 `<游戏>_g<N>`、`<游戏>_g<N>_nether`、`<游戏>_g<N>_the_end`。两槽共享预热队列，低 TPS 延后新任务。空闲时每槽只有一代，两槽共六个比赛维度。正常退场后才新建并预热下一代，三维度全部就绪后一起切换，另一场继续。旧三维度全部无人、无区块持有者、无活动区域后在全局线程关闭。异步清理前须同时核验三个 `.cc_world_managed` 文件。删除维度时一并清理 `plugins/Chunky/tasks/<维度名>.properties`。

预热成功后，主世界目录的 `.cc_world_ready` 原子记录版本、代名、种子和三个已完成的预热半径。准备比赛、首次进入或传送至该代、开启门户或主动换代时立即撤销凭据。空闲重启保留每槽代号最大的完整可用代，沿用种子、世界 UUID 和结构盐。每个维度仅加载中心区块，只有半径增大的维度重新预生成。旧版世界没有凭据，升级后首次启动需重新生成。

启动注册时，插件同步检查维度目录和世界容器。同代任一维度已加载就跳过整代。复用要求三个维度的所有权标记、结构盐和存档齐全，世界容器无同名冲突。26.3 的分维度存档检查 `data/paper/metadata.dat` 与 `data/minecraft/world_gen_settings.dat`，传统布局检查 `level.dat`。重挂载失败会撤销凭据、回收已挂载的维度并新建一代。已使用、残缺及更旧的代按目录逐个核对所有权后删除。未标记、标记不符或符号链接目录均保留。清除未加载的比赛维度对应的 Chunky 任务文件，包括 `tasks/minecraft/` 下的记录。

挂载失败、关闭失败或长时间无法排空时，监督模式等待两槽空闲且全服无人，才写 `.cc-world-restart` 请求重启。脚本等待 Java 子进程退出，先检查 `world/dimensions/minecraft/` 和工作目录，每槽保留最新的完整空闲代，清除其余受管维度及已完成或遗留的 Chunky 任务，再决定是否拉起。普通停服同样清理，随后直接退出。脚本保留旧版硬链接交接检查，异常退出码为 74。禁止手工伪造标记或删除占用。

## 首次联调

核实两条 `World slot ready` 日志及归属分流。隔离测试中保持一槽加载，另一槽完成换代，检查三维度 UUID、门户往返、退场回执和旧目录清理。再交换两槽复验。额外测试真实玩家末地返回、床与重生锚以及跨区重连。

## 多轮资源与超时

按代核对旧维度、区块票据、玩家和待发事件。`RedisConsumerLoop` 控制命令与阻塞读取分离，默认命令预算 5 秒，读超时 `max(10s, block + cmd)`。重连带抖动退避，核对限频告警和恢复记录。

单独采集 Node 客户端的 RSS、缓冲区和共享区块池。`detachChunkBytes` 与 `WorkerChunkPool` 由协议客户端实现，Folia 侧需另查世界关闭、区域线程和票据。见[容量验证](../../docs/05-validation/03-bingo-performance-validation.md)。

## 排障

| 现象 | 检查项 |
| --- | --- |
| Core 等不到 `READY` | `enabled`、worker ID、Redis 命名空间、pending/DLQ、世界加载 |
| 玩家未转服或比赛未开始 | 检查代理服务名、channel、manifest 名册和 `START_COMMIT`；仅有必需玩家的场景检查 `PLAYER_ARRIVED` 及到达超时 |
| 准备期间中止 | 区分 `team-scatter-prepare-failed` 和 `team-scatter-teleport-failed`。先看最内层原因。`No safe Bingo spawn` 给出失败队伍和已尝试区块数。若出现加载错误，核对世界生命周期和调度。若超时，检查新区块生成速度和磁盘。不要用共享落点继续开赛 |
| 任务不计数或重复 | objective 日志、event/completion 序列、Worker outbox 与 Core inbox |
| 两端展示不一致 | 构建版本、重启状态、manifest、共享平台层 |
| 局内聊天缺失 | 名册归属、队伍与聊天频道 |
| 结束后无法返回 | 核对 `proxy.return-server`、代理 channel、Core 登录就绪和 `<namespace>:world:lobby:<workerId>` 的 TTL 续期。等待超过 10 秒时查回程警告和在线连接 |
| TPS 降低 | 各 Folia region 的 MSPT、实体和区块分布，磁盘与新区块生成 |
| 第二局拒绝或旧世界仍在 | 对齐当前 claim、三维度 UUID、所有权标记、监督进程、`RELEASED` 与 Core 的 `workerReleased`。检查正式赛是否还在等相邻轮交接 |

Redis 故障时保留本地 outbox，恢复后按序重投。公共聊天只保留实时窗口。共享实现、线程约束和升级要求见 [开发指南](../../docs/04-development/01-development.md) 与 [旁观契约](../../docs/04-development/03-spectator-visibility-contract.md)。已有 Worker 按[插件升级](../../README.md#插件升级)将同名 JAR 放入 Folia 的 `plugins/update/`，重启后检查 `World slot ready`。共享代码变化时 Core 与 Worker 成对升级。
