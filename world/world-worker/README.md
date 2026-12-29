# Championships World Worker

World Worker 是运行在独立 Folia 26.3 build 5（生产节点 `worker`）上的远程世界游戏服务端。单个进程内同时维护 `bingo` 和 `minehunt` 两个独立槽位，每个槽位同时最多承载一场比赛：Bingo 槽位由正式赛、自由游玩与受管测试共用；速通猎人仅接受自由游玩（DAILY）名册。每场对局按 Core 下发的冻结清单完成预热、散布与开赛。速通猎人开局猎人等待期间速通者即可行动，末影龙被击杀或猎人全员弃权时速通者获胜，速通者全员出局时猎人获胜。

跨服消息协议、Redis 流与全链路架构见 [worker 跨服架构](../../docs/01-getting-started/02-world-remote-architecture.md)。

## 代码结构

`WorldWorkerPlugin` 是唯一启动入口，下列子包均位于 `ink.ziip.championshipscore.worker` 下：

- `config`、`command`：读取并升级 Worker 本地配置，处理管理命令（`/cc world reload`、`/cc game stop`）。
- `session`、`storage`：管理场次索引、名册快照、时钟与正式赛轮间交接，持久化磁盘占用日志和本地待发事件 outbox。
- `world`、`seed`：维护同种子三维度世界组、进程内热换代、安全出生点散布以及种子与生物群系筛选。
- `routing`、`spectator`、`presentation`：负责玩家到达、离场与恢复（其中 `WorkerRespawnFallback` 处理 Folia 异步死亡与末地返回的落点兜底）、观赛显隐、冻结侧栏、菜单、队色发包与占位符。
- `preparation`、`runtime.bingo`、`runtime.minehunt`：提供准备阶段与配方工具，两款游戏均通过 `WorkerGameRuntime` 接口接入（完整跨模块包分布见 [世界游戏包结构](../../docs/04-development/01-development.md#世界游戏包结构)）。

## 运行环境与安装升级

- **基础依赖**：Java 25、Folia 26.3 build 5、PacketEvents 2.14.0、配套版本的 ChampionshipsCore、Redis 以及支持 BungeeCord 插件消息的代理。
- **可选组件**：推荐安装 Chunky 加速三维度预热（缺失时自动回退为串行异步区块请求），PlaceholderAPI 按需安装。升级 Folia 版本前，必须在隔离环境重新验证原生世界挂载、传送与卸载。
- **等待世界与资源**：准备一个独立的常驻主世界作为玩家等待区（例如 `level-name=world`），为双槽并发以及换代期间短暂共存的新旧三维度世界预留充足内存和磁盘空间，并持久化插件数据目录与世界目录。

从仓库根目录构建：

```bash
mvn -B -ntp -pl world/world-worker -am package
```

构建产物位于 `world/world-worker/target/championships-world-worker-2.0.0-SNAPSHOT.jar`（同一 Folia 进程只加载一个 Worker）。首次安装默认 `enabled: false`，核对完配置与代理设置后再开启。

生产运行目录为 `worker`（control panel 面板名称 `worker`）。升级时先确认 `worker/plugins/` 下已安装的精确文件名，只将同名新包投入 `worker/plugins/update/`，切勿直接覆盖正在运行的 JAR。每次重启前按 [三服滚动升级](../../docs/03-operations/01-deployment-and-migration.md#三服滚动升级) 核实两服 `list` 与代理 `glist` 全部为 0，再按代理、Worker、Core 顺序逐台验收。

## 配置

完整默认配置见 [config.yml](src/main/resources/config.yml)。Worker 启动时由 `WorkerConfig.migrateIfNeeded` 调用 `ConfigUpgrade` 校验受管配置头并按步升级，整份通过后原子替换，保留管理员已有配置与密钥；Worker 自身只保存本机执行环境与连接信息，不读取 Core 的数据库或卡池文件。

- **节点标识与代理回程**：默认 `worker-id: world-1`（必须与 Core 的 `world-games.worker-id` 一致），`proxy.return-server: cc`（填写代理注册的 Core 服务名），代理侧的 Worker 后端名由 Core 的 `world-games.worker-server` 指定（默认 `world`）。确认要远程运行的游戏已在 Core 的 `world-games` 下设为 `REMOTE`。
- **三维度边界与预热半径**：`slots.bingo.world` 和 `slots.minehunt.world` 与 Core 采用完全一致的三维度结构，在 `overworld`、`nether`、`end` 下分别配置 `border`（世界边界直径，单位格）与 `pregen-radius`（预生成半径，单位格；半径为 0 时仍会预热中心区块）。初次挂载读取本地配置，开赛以 Core 下发的 `MatchManifest` 为准。拥有 `cc.admin` 权限的管理员可执行 `/cc world reload` 同时校验两槽配置：空闲槽立即更新边界，调整后的预热半径从下一次建代生效（正在进行的比赛与已提交的预热任务保持原值）。日常调参推荐直接在 Core 使用管理命令统一修改保存，见 [世界游戏执行与调参](../../docs/03-operations/01-configuration-reference.md#世界游戏执行与调参)。
- **种子筛选与存储目录**：种子筛选配置在 `seed-filter`（默认文件 `.world-seed`；沿用默认路径时若存在旧普通文件 `.bingo-seed` 会自动重命名，两者共存时保留 `.world-seed` 并清理旧文件）。Redis 默认消费组为 `world-workers`（自定义值保留）。本地比赛占用日志、待发事件与测试回执统一按槽存放在 `slots/<slotId>/{matches,outbox,test-releases}`，由 `WorkerStorageMigration` 负责从旧目录结构平滑归类（遇到同名不同内容的文件会中止迁移并报错，核对后重试）。首次安装若新目录缺少配置且相邻存在旧 `ChampionshipsBingoWorker` 目录，会自动导入无冲突的配置文件与状态记录；确认迁移无误后请将旧目录移出插件目录。

## 双槽运行、复活与展示

### 槽位隔离与速通猎人执行

`bingo` 与 `minehunt` 各自消费本槽的 Redis 命令流并回报对应事件流，两个槽位共享 Core 的回程就绪心跳信号，传送前一律重新核对连接、场次和代次。常驻等待世界禁止一切伤害、方块破坏、容器交互和传送门。Tab 列表始终保留本服所有在线玩家，而实体显隐、聊天、队聊、观赛与侧栏严格按比赛场次隔离。管理员可通过 `/cc game stop bingo --confirm` 或 `/cc game stop minehunt --confirm` 精确停止指定槽位的对局。

速通猎人玩家先在 Core 完成 [阵营选择](../../docs/02-games/04-daily-mode.md#速通猎人日常局)，再以冻结 UUID 准入 Worker。对局采用正计时，不设强制超时：速通者在出生环上分散安置，猎人集中在安全出生点并默认等待 30 秒；猎人手中的指南针追踪同维度目标方位或目标最后穿过的传送门。待末影龙被击杀、速通者全员出局或猎人全员弃权时，Worker 将胜负、耗时与个人战斗统计回传 Core。

### 登录、复活与可见性

1. `WorkerListener` 检测到死亡或零血量连接时先执行原生重生；若 Folia 尚未完成活体放置，则在对应实体线程等待确认。旧连接回调绝不能接管新连接。
2. `WorkerArrivals` 核对 UUID、槽位、场次与代次，由 `WorkerPlayerRecovery` 按角色选择有效落点（严禁使用死亡坐标），确认传送落地后再应用游戏模式、题卡与装备。
3. `WorkerVisibilityManager` 双向维护玩家可见性：比赛旁观者在服务端保持真实旁观模式、向客户端投影冒险模式，Tab 保留完整在线资料；同世界 3 格及以上的服务端传送经 `SpectatorProtocolGateway.teleportAsync` 走 Blink-Cut；观众可见隐身目标，且严禁推进任何任务进度。
4. 槽位交还前必须确认目标玩家已真实离开本服，回大厅时彻底清理受管状态，防止身份跨场残留。猎人按有效床或重生锚重生、速通者阵亡转旁观以及 Bingo 重连均严格遵循 [逐游戏重连表](../../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)。

### 冻结展示与 Bingo 出生点搜索

两款游戏共用 `WorldMatchPresentation`。开局前由 Core 解析 `config/message.yml`、`config/gui.yml` 与 `config/scoreboards.yml` 并封装进 `PresentationBundle`（含 `presentation.theme.*`、任务文本、观战控件、玩家列表与原生 `{...}` 侧栏字段），Worker 按局还原 `ThemePalette` 并做单次 MiniMessage 参数插值。若遇到题面或模板校验失败，应检查两端构建版本与准备阶段日志，严禁手工改写清单或摘要，详见 [跨服任务与卡片资源](../../docs/04-development/09-presentation-resources.md#跨服任务与卡片资源)。

Bingo 散布时，每支队伍在首选区与备用区共享 `scatter-max-tries` 次候选区块加载额度（常规默认 32 次，日常 40 次），全局区块加载并发不超过 4，单区块最多扫描 256 列且保持队间安全间距，同队成员共用最终安全落点。准备期断线重连的玩家先留在等待区，等所有队伍定址后再统一发装传送；若地形全部不合格或区块加载报错，直接中止对局进入退场，绝不回退到公共出生点，详见 [Bingo 开发准则](../../docs/04-development/10-bingo-development.md)。

## 成对升级与恢复

1. 升级前先按 [升级与回退](../../docs/01-getting-started/02-world-remote-architecture.md#升级与回退) 排空两端消息流与未交还记录，并分别核对两端版本、代理服务名、面板名称和容器主机名。一个 Worker 只对应唯一一个 Core，由该 Core 持续续期回程登录心跳。
2. 以下路径均相对各槽目录（`slots/<slotId>/`）。若升级前残留旧版 `test-releases/*.release`，必须先让旧进程跑完对应的重建与交还；新版检测到这类文件会直接拒绝启动，切勿删文件绕过校验。
3. 新进程启动恢复时，先按序重放 `outbox/` 中的待发事件，再检查活动中的 `matches/<matchId>-<epoch>.claim`（记录三维度 UUID、复用许可、已落盘序号、终态与预留释放事件；准入被拒的记录只记原因不占世界）。因崩溃或停服中断的对局一律走中止交还流程，绝不从中断画面续赛。
4. `matches/settled/*.receipt` 保存已交还对局的原始凭据，用来阻止延迟到达的旧 `PREPARE` 再次抢占世界。**它是长期防重入凭据，不要把整个目录当成临时缓存清空**；判断是否有未完成积压应查看活动 `*.claim` 与 `outbox/`。
5. 启动后确认日志输出两条 `World slot ready` 再启动配套 Core（恢复期间可能需要先完成一轮世界换代）。Core 登录就绪后核对回程键续期、未交还场次与两端消费进度。

### 测试场次的退场

受管测试的 `TEST` 和 `TEST_EVENT` 每轮结束后都会把玩家送回大厅并等待原名册重新认证。当 Core 主动中止测试场次时，会在 `ABORT` 指令中附带已撤销的测试 UUID：`WorkerRoster` 只接受原名册内的有效子集且撤销集合单调递增（命令重投不会抹掉已撤销记录）；`WorkerReturnRouter` 对仍在转服途中的晚到连接同样复核资格，已撤销测试账号不等回程心跳直接断开连接。无论是断开还是回大厅，Worker 仍须等玩家真实离服后才触发世界换代与 `RELEASED`。排查退场异常时，应把 Core 到场事件、Worker 实际登录、代理离服和最终交还分开计数；如果同一 Bot 反复被大厅拒收，核对原场次、代次、持久预留与当前租约，不要手工改清单或按名字踢人，详见 [受管测试会话](../../docs/05-validation/07-bingo-regression.md#受管测试会话)。

## 世界重置接入

生产环境由面板在服务端工作目录调用仓库自带的监督脚本 [world-reset-loop.sh](../../scripts/world-reset-loop.sh) 包装 Folia 启动命令：

```bash
bash world-reset-loop.sh -- java -jar folia-26.3-5.jar --nogui
```

世界代次、预热复用与监督重启机制如下：

- **进程内热换代**：每一代使用相同种子创建 `<游戏>_g<N>`、`<游戏>_g<N>_nether` 和 `<游戏>_g<N>_the_end` 三个维度，两槽共享预热队列且在低 TPS 时自动延后新任务。空闲时每槽只保留一代（两槽共六个比赛维度）。对局结束并确认全员离服后，插件在进程内异步构建并预热下一代，三维度全部就绪后整组切换，期间另一槽的比赛不受影响。旧代确认无玩家、无区块票据、无活动区域后在全局线程关闭；异步删除目录前必须同时核验三个维度的 `.cc_world_managed` 所有权标记，并同步删除对应的 `plugins/Chunky/tasks/<维度名>.properties`。常规换代不需要重启 JVM。
- **空闲就绪凭据与重启复用**：三维度预热完成后，主世界目录会原子写入 `.cc_world_ready`（记录版本、代名、种子和三个已完成的预热半径）；一旦准备比赛、首次进入或传送进该代、开启门户或主动换代，凭据立即撤销。空闲重启时，每槽会自动复用代号最大的完整可用代（沿用原种子、世界 UUID 与结构盐），每个维度仅加载中心区块，只有预热半径被调大的维度才会补跑预生成。
- **启动核验与残缺清理**：启动注册阶段插件同步校验维度目录与世界容器，同代任一维度已被加载则跳过整代；复用要求三维度所有权标记、结构盐和存档完整（Folia 26.3 分维度布局检查 `data/paper/metadata.dat` 与 `data/minecraft/world_gen_settings.dat`，传统布局检查 `level.dat`）且无同名容器冲突。若重挂载失败则立即撤销凭据、回收已挂载维度并重建新一代。已使用、残缺及更旧的受管代会逐个核验所有权标记后清理（未打标、标记不符或符号链接目录一律保留），同时清理未加载比赛维度对应的 Chunky 任务文件（含 `tasks/minecraft/` 下记录）。
- **受控监督重启**：仅当出现世界挂载失败、关闭失败或长期无法排空时，插件才会等待双槽全部空闲且全服 0 人在线后写入 `.cc-world-restart` 请求监督脚本重启。Java 子进程退出后，脚本会检查 `world/dimensions/minecraft/` 与工作目录，每槽保留最新完整空闲代并清理其余受管维度与遗留 Chunky 任务，有重启标记才重新拉起，普通停服则在清理后直接退出。脚本同时兼容旧版硬链接交接检查（异常退出码 74），严禁手工伪造标记或删除占用文件。

## 首次联调、多轮资源与故障排查

首次部署或升级联调时，先确认日志输出两条 `World slot ready` 以及两槽命令/事件流分流正常；在隔离环境中让一槽保持比赛加载、另一槽完成整套换代，核对新旧三维度 UUID 无交集、门户往返、退场回执和旧目录清理，再交换两槽复验，并实测真实玩家末地返回、床与重生锚重生以及跨区域重连。

多轮压测时分别追踪两端指标：Worker 侧按代核对旧维度卸载、区块票据、区域线程、待发事件以及 `RedisConsumerLoop`（默认命令超时 5 秒，阻塞读超时 `max(10s, block + cmd)`，瞬断带抖动退避与限频恢复）；协议压测的 Node 客户端侧另查 RSS、`detachChunkBytes` 与 `WorkerChunkPool`，详见 [Bingo 容量与性能验证](../../docs/05-validation/03-bingo-performance-validation.md)。

遇到线上或测试异常时，按症状对照下表定位：

| 异常现象 | 优先排查项 |
| --- | --- |
| Core 收不到 `READY` | 核对 `enabled`、`worker-id`、Redis 命名空间、pending 与死信流以及世界加载日志 |
| 玩家未转服或迟迟不开赛 | 核对代理服务名、`proxy.channel`、清单名册和 `START_COMMIT`；存在必到玩家时检查 `PLAYER_ARRIVED` 及到场超时 |
| 准备阶段中止 | 先区分 `team-scatter-prepare-failed` 与 `team-scatter-teleport-failed` 并看最内层根因：`No safe Bingo spawn` 会标明失败队伍和已试区块数；加载报错查世界生命周期与调度，超时查新区块生成速度与磁盘性能（绝不退回公共出生点强行开赛） |
| 任务不计数或重复计数 | 对照 objective 日志、`eventSeq`/`completionSeq` 序号、Worker `outbox/` 与 Core `RemoteWorldInbox` |
| 两端展示不一致 | 核对 Core 与 Worker 是否同批构建重启、清单内容以及共享平台模块版本 |
| 局内聊天缺失 | 核对玩家名册归属、所在队伍与聊天频道隔离规则 |
| 赛后无法回大厅 | 核对 `proxy.return-server`、代理通道、Core 登录就绪状态以及 `<namespace>:world:lobby:<workerId>` 的 TTL 续期；等待超过 10 秒时查看回程告警和当前在线连接 |
| 帧率或 TPS 下降 | 查看 Folia 各 region 的 MSPT、实体与区块分布以及磁盘生成延迟 |
| 第二局被拒或旧世界未清理 | 对齐当前活动 `*.claim`、三维度 UUID、`.cc_world_managed`、监督进程状态、`RELEASED` 以及 Core 的 `workerReleased`（确认正式赛是否正等待相邻轮交接） |

Redis 短暂不可用时 Worker 会保留本地 outbox，连接恢复后按序重投（公共聊天只覆盖实时窗口）。跨模块开发规范见 [架构总览与开发指南](../../docs/04-development/01-development.md) 与 [旁观、实体显隐与 Tab 契约](../../docs/04-development/03-spectator-visibility-contract.md)，共享代码变更时务必成对升级 Core 与 Worker。
