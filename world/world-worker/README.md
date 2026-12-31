# Championships World Worker

World Worker 是运行在独立 Folia 26.3 build 5 上的远程世界游戏插件。一个进程里同时维护 `bingo` 和 `minehunt` 两个独立槽位，每个槽位同一时间最多跑一场比赛。

宾果飞速槽位供正式赛、自由游玩和受管测试共用，速通猎人槽位只接受自由游玩（DAILY）名册。每场比赛按 Core 下发的冻结清单完成预热、出生散布和开赛。速通猎人开局后，猎人等待期间速通者就能行动；末影龙被击杀或猎人全员弃权时速通者获胜，速通者全员出局时猎人获胜。

跨服消息协议、Redis 流和整体协作流程见 [世界服架构](../../docs/01-getting-started/02-world-remote-architecture.md)。

## 代码结构

`WorldWorkerPlugin` 是唯一启动入口，下列子包都在 `ink.ziip.championshipscore.worker` 下：

| 子包 | 职责 |
| --- | --- |
| `config`、`command` | 读取与升级 Worker 本地配置，处理 `/cc world reload`、`/cc game stop`、`/cc play leave` 和 `/cc spectate leave` |
| `session`、`storage` | 管理场次索引、名册快照、时钟和正式赛轮间交接，落盘比赛占用日志与待发事件 outbox |
| `world`、`seed` | 管理同种子三维度世界组、进程内热换代、安全出生点散布以及种子与生物群系筛选 |
| `routing`、`spectator`、`presentation` | 处理玩家到达、离场和恢复（`WorkerRespawnFallback` 负责 Folia 异步死亡和末地返回兜底）、观赛显隐、冻结侧栏、菜单、队色发包和占位符 |
| `preparation`、`runtime.bingo`、`runtime.minehunt` | 准备阶段和配方工具，两款游戏统一通过 `WorkerGameRuntime` 接入 |

完整的跨模块包分布见 [世界游戏包结构](../../docs/04-development/01-development.md#世界游戏包结构)。

## 运行环境与安装升级

- **必装组件**：Java 25、Folia 26.3 build 5、PacketEvents 2.14.0、同版本 ChampionshipsCore、Redis 以及支持 BungeeCord 插件消息的代理。
- **可选组件**：建议装上 Chunky 来加速三维度预热，没装时会自动退回串行异步区块加载；PlaceholderAPI 和 Vulcan 按需安装。每次升级 Folia 版本前，都要在隔离环境重新验证原生世界挂载、传送和卸载。
- **等待世界与磁盘空间**：准备一个常驻主世界当玩家等待区（例如 `level-name=world`）。双槽并发加上换代期间短暂共存的新旧三维度世界会吃不少内存和磁盘，插件数据目录与世界目录都要持久化。

在仓库根目录构建：

```bash
mvn -B -ntp -pl world/world-worker -am package
```

产物在 `world/world-worker/target/championships-world-worker-2.0.0-SNAPSHOT.jar`，一台 Folia 只装一份。首次生成的配置默认 `enabled: false`，核对完 Redis、代理和槽位参数后再打开。

以下路径相对于 Folia 的工作目录。升级前先核对 `plugins/` 下已安装 JAR 的精确文件名，只把同名新包放到 `plugins/update/`，不要覆盖正在运行的 JAR。每次重启前，按 [三服滚动升级](../../docs/03-operations/01-deployment-and-migration.md#三服滚动升级) 确认两服 `list` 和代理 `glist` 都为 0，再按代理、Worker、Core 的顺序逐台重启验收。

## 配置

完整默认模板见 [config.yml](src/main/resources/config.yml)。启动时 `WorkerConfig.migrateIfNeeded` 会调用 `ConfigUpgrade` 校验配置头并逐步升级，整份通过后原子替换，保留管理员已经改过的参数和密钥。Worker 只保存本机执行环境和连接参数，不连 Core 的数据库，也不读 Core 的卡池文件。

- **节点标识与代理回程**：默认 `worker-id: world-1`（必须和 Core 的 `world-games.worker-id` 一致），`proxy.return-server: cc` 填代理里注册的 Core 服务名，代理侧的 Worker 后端名由 Core 的 `world-games.worker-server` 指定（默认 `world`）。确认要远程跑的游戏已经在 Core 的 `world-games` 里改成 `REMOTE`。
- **三维度边界与预热半径**：`slots.bingo.world` 和 `slots.minehunt.world` 与 Core 保持相同的三维度结构，在 `overworld`、`nether`、`end` 下分别设 `border`（边界直径，单位格）和 `pregen-radius`（预热半径，单位格；设为 0 时仍会预热中心区块）。首次挂载按本地配置建图，开赛后以 Core 发来的 `MatchManifest` 为准。具备 `cc.admin` 权限的管理员可以执行 `/cc world reload` 同时校验两槽配置：空闲槽立即应用新边界，新预热半径从下一次建代生效，正在跑的比赛和已提交的预热任务不受影响。日常调参建议直接在 Core 用管理命令统一修改，见 [世界游戏执行与调参](../../docs/03-operations/01-configuration-reference.md#世界游戏执行与调参)。
- **种子筛选与存储目录**：种子筛选写在 `seed-filter` 下，默认文件为 `.world-seed`（沿用默认路径且存在旧的 `.bingo-seed` 时会自动改名；两者都在时保留 `.world-seed` 并清理旧文件）。Redis 默认消费组为 `world-workers`，自定义值会保留。
- **数据迁移**：本地占用日志、待发事件和测试回执按槽存放在 `slots/<slotId>/{matches,outbox,test-releases}`，`WorkerStorageMigration` 负责从旧目录平滑归类；遇到同名但内容不同的文件会中止迁移并报错，核对清楚后再重试。首次安装时如果新目录还没有配置，且旁边有旧的 `ChampionshipsBingoWorker` 目录，会自动导入无冲突的配置和状态文件；确认无误后把旧目录移走。

## 双槽运行、复活与展示

### 槽位隔离与速通猎人执行

`bingo` 和 `minehunt` 各自消费本槽的 Redis 命令流、写本槽的事件流，共用 Core 的大厅回程心跳。每次传送前都会重新核对连接、场次和代次。常驻等待世界禁止一切伤害、方块破坏、容器交互和传送门。Tab 列表始终显示本服全部在线玩家，而实体显隐、聊天、队聊、观赛和侧栏严格按场次隔离。管理员可以用 `/cc game stop bingo --confirm` 或 `/cc game stop minehunt --confirm` 精确停止某个槽位的比赛。

速通猎人玩家先在 Core 完成 [阵营选择](../../docs/02-games/04-daily-mode.md#速通猎人日常局)，再带着冻结 UUID 进入 Worker。比赛正计时，没有时间上限：速通者在出生环上分散安置，猎人集中在安全出生点并默认等待 30 秒。猎人的指南针指向同维度目标方位，或目标最后穿过的传送门。末影龙被击杀、速通者全员出局或猎人全员弃权时，Worker 把胜负、用时和个人战斗统计发回 Core。

普通玩家可用 Tab 补全 `/cc play leave` 和 `/cc spectate leave`，管理员另有停赛和重载补全。观众可以右键快捷栏第 6 格的红色染料退出观战，也可以在背包中点击。按钮沿用 Core 的 `spectator.hotbar.leave` 配置，遇到冲突时自动换格。背包满且目标槽位已有个人物品时，保留原物品，可用命令退出。

### 登录、复活与可见性

1. `WorkerListener` 遇到死亡或零血量连接时，先走原版原生重生；如果 Folia 还没完成活体放置，就在实体线程上等它就绪。旧连接的回调绝不能接管新连接。
2. `WorkerArrivals` 核对 UUID、槽位、场次和代次，由 `WorkerPlayerRecovery` 按角色选安全落点（不用死亡坐标），等传送落地后再设游戏模式、发题卡和装备。
3. `WorkerVisibilityManager` 双向维护玩家可见性：比赛旁观者在服务端保持真实旁观模式、向客户端投影冒险模式，Tab 保留完整在线资料；同世界 3 格及以上的服务端传送经 `SpectatorProtocolGateway.teleportAsync` 走 Blink-Cut；观众能看到隐身选手，其他观众遵循[观众显示偏好与距离规则](../../docs/04-development/03-spectator-visibility-contract.md#旁观者之间的显示)，且不能推进任何任务进度。
4. 槽位交还前必须确认所有目标玩家都已离开本服，回大厅时清空受管状态，防止身份串场。猎人按有效床或重生锚重生、速通者阵亡转旁观以及宾果重连都遵循 [逐游戏重连表](../../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)。

### 冻结展示与宾果出生点搜索

两款游戏共用 `WorldMatchPresentation`。开局前由 Core 解析 `config/message.yml`、`config/gui.yml` 和 `config/scoreboards.yml`，打包进 `PresentationBundle`（含 `presentation.theme.*`、任务文本、观战控件、玩家列表和原生 `{...}` 侧栏字段）。Worker 按局还原 `ThemePalette`，只做单次 MiniMessage 参数插值。遇到题面或模板校验报错，先核对两端是不是同一批构建，再查准备阶段日志，不要手动改清单或摘要，详见 [跨服任务与卡片资源](../../docs/04-development/09-presentation-resources.md#跨服任务与卡片资源)。

宾果飞速散布出生点时，每支队伍在首选区和备用区共用 `scatter-max-tries` 次候选区块加载额度（常规默认 32 次，日常 40 次）。全局区块加载并发不超过 4，单个区块最多扫描 256 列，同时保持队间安全距离，同队成员共用最终安全落点。准备期断线重连的玩家先留在等待区，等所有队伍定址后再统一发装传送。如果地形都不合格或区块加载报错，直接中止比赛退场，绝不回退到公共出生点，详见 [Bingo 开发准则](../../docs/04-development/10-bingo-development.md)。

## 成对升级与恢复

1. 升级前按 [升级与回退](../../docs/01-getting-started/02-world-remote-architecture.md#升级与回退) 排空两端消息流和未交还记录，并分别核对两端版本、代理服务名、面板名和容器主机名。一个 Worker 只配对唯一一个 Core，由那台 Core 持续续期回程心跳。
2. 下面提到的路径都相对各槽目录（`slots/<slotId>/`）。升级前如果残留旧版 `test-releases/*.release`，必须先让旧进程跑完对应的重建和交还；新版看到这类文件会拒绝启动，不要直接删文件绕过去。
3. 新进程启动恢复时，先按顺序重放 `outbox/` 里的待发事件，再扫描活动中的 `matches/<matchId>-<epoch>.claim`（记录三维度 UUID、复用许可、已落盘序号、终态和预留释放事件；准入被拒的记录只记原因，不占世界）。崩溃或停服中断的比赛一律走中止交还，不会从半截画面续赛。
4. `matches/settled/*.receipt` 保存已交还场次的原始凭据，用来拦住迟到的旧 `PREPARE` 重新抢世界。**它是长期防重入凭据，不要把整个目录当成临时缓存删掉。** 判断有没有未完成的积压，看活动的 `*.claim` 和 `outbox/`。
5. 启动后确认日志打印两条 `World slot ready`，再启动配套 Core（恢复期间可能需要先完成一次世界换代）。Core 就绪后核对回程键续期、未交还场次和两端消费进度。

### 测试场次的退场

受管测试的 `TEST` 和 `TEST_EVENT` 每轮结束都会把玩家送回大厅，等原名册重新认证。如果 Core 主动中止测试场次，会在 `ABORT` 里附带已撤销的测试 UUID：`WorkerRoster` 只接受原名册内的有效子集，且撤销集合只增不减，命令重投不会把已撤销的名单抹掉。`WorkerReturnRouter` 对还在转服途中的晚到连接也会复核资格，已撤销的测试账号不等回程心跳直接断开。

不管是断开还是回大厅，Worker 都要等玩家真正离服后，才触发世界换代和 `RELEASED`。排查退场问题时，把 Core 到场事件、Worker 实际登录、代理离服和最终交还分开计数。如果同一个 Bot 反复被大厅拒收，核对原场次、代次、持久预留和当前租约，不要手动改清单或按名字踢人，详见 [受管测试会话](../../docs/05-validation/07-bingo-regression.md#受管测试会话)。

## 世界重置接入

可在服务端工作目录调用监督脚本 [world-reset-loop.sh](../../scripts/world-reset-loop.sh) 来拉起 Folia：

```bash
bash world-reset-loop.sh -- java -jar folia-26.3-5.jar --nogui
```

世界代次、预热复用和监督重启按以下方式配合：

- **进程内热换代**：每一代用同一个种子建出 `<游戏>_g<N>`、`<游戏>_g<N>_nether` 和 `<游戏>_g<N>_the_end` 三个维度。两槽共用预热队列，低 TPS 时自动延后新预热任务；空闲时每槽只留一代，总共六个比赛维度。比赛结束并确认全员离服后，插件在进程内异步构建并预热下一代，三维度都就绪后整组切换，另一槽的比赛不受影响。旧代确认没有玩家、没有区块票据、没有活动区域后，在全局线程关闭；异步删目录前必须核对三个维度的 `.cc_world_managed` 所有权标记，同时删掉对应的 `plugins/Chunky/tasks/<维度名>.properties`。平时换代不需要重启 JVM。
- **空闲就绪凭据与重启复用**：三维度预热完成后，主世界目录会原子写入 `.cc_world_ready`（记录版本、代名、种子和三个已完成的预热半径）。只要准备比赛、首次进入或传送进该代、开传送门或主动换代，凭据立刻失效。空闲重启时，每槽自动复用代号最大的完整可用代（沿用原种子、世界 UUID 和结构盐），每个维度只加载中心区块，只有预热半径被调大的维度才补跑预生成。
- **启动核验与残缺清理**：启动注册阶段会同步校验维度目录和世界容器，同代里只要有一个维度已被加载就跳过整代。复用要求三个维度的所有权标记、`.cc-structure-salt` 和存档都完整（Folia 26.3 分维度布局查 `data/paper/metadata.dat` 和 `data/minecraft/world_gen_settings.dat`，传统布局查 `level.dat`），且没有同名容器冲突。重挂载失败会立刻撤销凭据、回收已挂载维度并新建一代。用过的、残缺的和更旧的受管代会逐个核对所有权标记后清理（没有标记、标记不符或符号链接目录一律不动），同时清掉未加载比赛维度对应的 Chunky 任务文件（含 `tasks/minecraft/` 下记录）。
- **受控监督重启**：只有出现世界挂载失败、关闭失败或长期排不空时，插件才会等双槽都空闲且全服 0 人在线，再写入 `.cc-world-restart`（内容 `dual-idle`）请求监督脚本重启。Java 子进程退出后，脚本扫描 `world/dimensions/minecraft/` 和工作目录，每槽留最新完整空闲代，清理其余受管维度和遗留 Chunky 任务；有重启标记才重新拉起，正常停服清完就退出。脚本也兼容旧版硬链接交接检查（异常退出码 74）。不要手工伪造标记，也不要手动删占用文件。

## 首次联调、多轮资源与故障排查

第一次部署或升级联调时，先确认日志打印两条 `World slot ready`，两槽命令和事件流分流正常。然后在隔离环境里让一槽跑比赛、另一槽做完整换代，核对新旧三维度 UUID 没交集、门户往返正常、退场回执完整且旧目录已删，再交换两槽复验一遍，最后实测末地返回、床和重生锚重生以及跨区域重连。

多轮压测时分开看两端指标：Worker 侧按代看旧维度卸载、区块票据、区域线程、待发事件和 `RedisConsumerLoop`（命令超时 5 秒，阻塞读超时 `max(10s, block + cmd)`，瞬断带抖动退避和限频恢复）；协议压测的 Node 侧另看 RSS、`detachChunkBytes` 和 `WorkerChunkPool`，详见 [Bingo 容量与性能验证](../../docs/05-validation/03-bingo-performance-validation.md)。

遇到异常时，按现象对照下表定位：

| 异常现象 | 优先排查项 |
| --- | --- |
| Core 收不到 `READY` | 查 `enabled`、`worker-id`、Redis 命名空间、pending 与死信流以及世界加载日志 |
| 玩家没转服或迟迟不开赛 | 查代理服务名、`proxy.channel`、清单名册和 `START_COMMIT`；有必到玩家时查 `PLAYER_ARRIVED` 和到场超时 |
| 准备阶段中止 | 先分清 `team-scatter-prepare-failed` 和 `team-scatter-teleport-failed`，看最内层根因：`No safe Bingo spawn` 会标出失败队伍和已试区块数；加载报错查世界生命周期与调度，超时查新区块生成速度和磁盘性能（绝不退回公共出生点硬开） |
| 任务不计数或重复计数 | 对照 objective 日志、`eventSeq` 和 `completionSeq` 序号、Worker `outbox/` 以及 Core `RemoteWorldInbox` |
| 两端展示不一致 | 核对 Core 和 Worker 是不是同批构建重启、清单内容以及共享平台模块版本 |
| 局内聊天缺失 | 查玩家名册归属、所在队伍和聊天频道隔离规则 |
| 赛后回不了大厅 | 查 `proxy.return-server`、代理通道、Core 登录就绪状态以及 `<namespace>:world:lobby:<workerId>` 的 TTL 续期；等超 10 秒时看回程告警和当前在线连接 |
| 帧率或 TPS 下降 | 看 Folia 各 region 的 MSPT、实体与区块分布以及磁盘生成延迟 |
| 第二局被拒或旧世界没清理 | 对齐当前活动 `*.claim`、三维度 UUID、`.cc_world_managed`、监督脚本状态、`RELEASED` 和 Core 的 `workerReleased`（确认正式赛是不是在等下一轮交接） |

Redis 短暂中断时，Worker 会把事件留在本地 `outbox/`，连回来后按顺序重发（公共聊天只管实时消息）。跨模块开发规范见 [架构总览与开发指南](../../docs/04-development/01-development.md) 和 [旁观、实体显隐与 Tab 契约](../../docs/04-development/03-spectator-visibility-contract.md)。改动共享代码后，务必成对升级 Core 和 Worker。
