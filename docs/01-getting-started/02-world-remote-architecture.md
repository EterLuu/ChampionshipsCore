# worker 跨服架构

`worker` 是运行在独立 Folia 26.3 build 5 节点上的世界游戏执行服务，单个进程内同时提供 `bingo` 和 `minehunt` 两个独立槽位，可以并发跑一场宾果飞速和一场速通猎人。

在这种架构下，主服 Core 掌控排队匹配、报名名册、正式赛程、积分和战绩入库，Worker 专注负责动态世界生成与局内实时玩法。两端通过 Redis Streams 交换开局清单、控制命令和局内事件，玩家则在 BungeeCord 代理协调下往返两服。

## 一次远端对局的完整链路

排查跨服问题或理解数据流向时，可以按下面五个阶段依次核对：

| 阶段 | 主要负责方 | 进入下一阶段的依据 |
| --- | --- | --- |
| [发布清单](#权威分工与共享机制) | Core | 冻结名册、玩法规则、展示快照、槽位和代次，先写入数据库再投递命令流 |
| [准备与路由](#生命周期与玩家路由) | Worker 与代理 | Worker 回报 `READY` 后由 Core 发起转服，以 Worker 回传的 `PLAYER_ARRIVED` 确认到场（连上代理不等于已入局） |
| [到达与回场](#到达与断线恢复) | Worker | 先让死亡连接完成原生复活，再按本场角色传送到有效安全落点 |
| [结算入账](#redis-流与持久化) | Worker 与 Core | Worker 先写本地 outbox 再顺序回传，Core 重放并校验结果哈希后按确定性交易 ID 记分 |
| [清理交还](#世界轮换与重置) | Worker | 核实玩家全部真实离服并切换新三维度后发布 `RELEASED`；比赛进入终态本身并不代表槽位已释放 |

首次搭建跨服环境可以直接跳转到 [配置示例](#配置示例) 和 [联调与验证建议](#联调与验证建议)；升级现有跨服节点则先阅读 [升级与回退](#升级与回退)。

## 执行模式与模块划分

Core 通过 `config.yml` 中的 `world-games.bingo.execution-mode` 和 `world-games.minehunt.execution-mode` 分别控制两款游戏的执行位置。两项默认都是 `LOCAL`（运行在 Core 所在的 Paper 节点上），任意一项改为 `REMOTE` 时就需要接入 Redis、代理和 World Worker。两款游戏支持混用不同的执行模式，例如让 Bingo 跑在远端而速通猎人留在本地。执行模式、目标 Worker 和代理路由都在启动阶段确定，调整时必须在空闲窗口修改并完整重启 Core。

Core 的运行环境见 [项目首页](../../README.md)，远程节点说明见 [World Worker README](../../world/world-worker/README.md)。参与跨服协作的 Maven 模块分工如下：

| 模块 | 职责范围 |
| --- | --- |
| `shared/common` | 二进制协议编解码、开局清单（`MatchManifest`）、状态机、确定性 ID 与展示模型 |
| `world/bingo-rules` | 不依赖 Bukkit 的纯 Java 规则库，负责 Bingo 完成排序、计分、排名和结果哈希 |
| `world/minehunt-rules` | 不依赖 Bukkit 的纯 Java 规则库，负责阵营分配、指南针方向量化、淘汰与屠龙结算 |
| `shared/platform-bukkit` | Paper 与 Folia 跨平台调度、任务观察、玩家状态管理、世界规则、安全散布和共享展示适配 |
| `shared/redis` | Redis Streams 封装、消费组、pending 接管、死信流以及跨服公共聊天 |
| `world/world-worker` | Folia 执行端世界管理、双槽位调度、玩家生命周期、局内玩法与事件回传 |
| `core/core-spi` | 比赛执行契约接口与公共事件定义 |
| `core/core-runtime` | 赛程管理、默认配置、积分系统与数据库访问 |
| `core/core-games` | 两款游戏的本地执行实现，以及远端清单发布、事件重放和结算桥接 |
| `core/core-plugin` | Bukkit 插件入口、服务装配与插件描述 |
| `world/world-loadtest` | 隔离环境下的区块与实体压测插件，不参与正式比赛 |

具体的源码子包分布见 [世界游戏包结构](../04-development/01-development.md#世界游戏包结构)。所有共享模块都会在打包时打进对应的插件 JAR，不需要单独部署。只要改动涉及共享协议、规则库或展示契约，就从仓库根目录同时构建两端：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am clean package
```

### 跨服协议与展示包缓存

Core 与 Worker 之间使用二进制协议 `CCB3` 通信（读取端保留对历史 Bingo 快照格式 `CCB2` 和 `CCB1` 的兼容）。协议编码不依赖 Java 包名，`MatchManifest` 和 `BinaryProtocolCodec` 只接受 Bingo 和速通猎人两种受支持的载荷，并随载荷携带槽位标识、计时策略以及主世界、下界和末地的边界与预热半径参数：

- **Bingo 清单**：在开赛前冻结共用卡片、差异玩法下的队伍卡和个人卡（按玩家 UUID 分配，断线重连始终沿用原卡），以及每 4 分钟触发一批的变奏替换任务。变奏替换按逻辑格号从小到大取本批题目，已经被任意队伍完成的格子不再替换，最终计分始终以逻辑格号为准。清单序列化和摘要校验共用同一份排序后的数据。
- **速通猎人清单**：仅用于自由游玩模式。Core 在 [速通猎人日常局](../02-games/04-daily-mode.md#速通猎人日常局) 的阵营偏好阶段结束后完成分队，把速通者和猎人两组 UUID、玩法参数与冻结文案写入 `MineHuntManifestPayload`。速通猎人的计时策略 `ClockPolicy` 为 `ELAPSED`（无上限正计时，猎人开局等待期也计入总耗时），而 Bingo 使用 `COUNTDOWN` 倒计时。
- **展示包缓存（`PresentationBundle`）**：Core 对排序后的 UTF-8 展示键值对及其长度计算 64 位小写十六进制 SHA-256 作为展示包 ID，并把正文缓存在 Redis 的 `<namespace>:world:presentation:<bundleId>` 中，每次命中自动续期 24 小时。重载配置导致文本变化时会生成新的 ID。首次发布以及缓存键被淘汰后的首次重发会随清单附带内联文本，其余正常开局只传 ID 以减少流载荷体积；数据库中始终保留完整快照。Worker 在准入前校验摘要并在本地最多缓存 32 份展示包，缓存未命中时读取内联值，若两者同时缺失则重试投递。

## 权威分工与共享机制

Core 是正式积分、日常战绩和数据库的唯一权威写入方。每场远端对局开局前，Core 负责冻结队伍、名册、任务、规则和展示快照；收到 Worker 上报的 Bingo 任务完成事件后，Core 使用 `world/bingo-rules` 独立重放并核对结果哈希，一致后才写入正式积分。Worker 进程完全不连接 Core 数据库。

两款游戏在本地与远端之间的代码复用和边界划分如下：

- **速通猎人**：本地运行由 `MineHuntSession` 驱动，远程运行由 `MineHuntWorkerRuntime` 驱动，两端共用 `MineHuntMatch`、`MineHuntEvents` 和 `MineHuntReplayEngine`。远端对局结束时回传胜因、胜方阵营、总耗时和逐人战斗统计，由 `RemoteMineHuntSlot` 核对场次、代次和冻结名册后，交给 Core 统一写入 [日常战绩](../02-games/04-daily-mode.md#数据与-papi)。
- **Bingo 共享引擎与预设**：本地和远端共用任务判定、开局物资、常驻药水、世界规则、安全散布、玩家状态和队伍展示逻辑，计分规则统一归 `world/bingo-rules`。Core 通过 `catalog.games.Bingo` 获取展示资料，用 `ThemePalette` 渲染 MiniMessage，并从 `config/gui.yml` 读取继承 `buttons.*` 后的有效控件；题面、`presentation.theme.*`、玩家列表、控件和原生侧栏都在开局时冻结进快照。热重载只影响之后新开的场次，进行中的比赛和中途重连始终沿用开局快照。两种执行模式共用 `games.Bingo.presets` 和各自的三维度世界参数，Core 通过 `WorldExecutionRouter` 和 `WorldExecutionGateway` 决定路由到本地 `LocalWorldExecutionGateway` 还是远端 `RemoteWorldManager`。这些具名预设不参与本地模板修订，也不经过 `/cc map upgrade-world`。
- **Core 与 Worker 准入骨架**：Core 侧由 `RemoteBingoAdmission` 和 `RemoteMineHuntAdmission` 分别冻结玩法参数并创建场次，`RemoteWorldManager` 按 Worker 和槽位占用资源，`RemoteWorldMatch` 跟踪单场状态，`RemoteWorldSeats` 负责名册和到场计数。Worker 侧由 `WorkerSlotDirectory` 为每个槽注册独立的 `WorkerMatchRegistry`，事件监听器通过共享的 `WorkerMatchIndex` 路由到对应场次；每场创建独立的 `WorkerMatchSession` 和 `WorkerGameRuntime`，展示与侧栏统一经 `WorldMatchPresentation` 读取冻结快照。
- **事件判题与骑乘统计**：Bingo 事件题的触发条件与参数约束定义在 `BingoEventTrigger` 中，`BingoObjectiveListener` 复用两端现有的事件监听入口接收动作，`BingoEventObjectiveRule` 和 `BingoEventObjectiveEvaluator` 共享匹配与轮询逻辑（详见 [事件题的准入与路由](../04-development/10-bingo-development.md#事件题的准入与路由)）。骑乘距离由 `BingoStatistics` 和 `BingoRidingTravel` 按载具类型累计三维位移，同时观察玩家移动、载具移动（覆盖直接乘客）和本局原版统计增量并取最大值，保留往返距离和小数厘米，排除已取消的移动和传送；这套补偿值只用于判题，不会写回玩家的原版统计。
- **旁观与显隐**：两端旁观者在服务端均为真实 Spectator 模式，客户端投影由平台层统一接管，各自通过显隐管理器保持一致的实体可见性和完整的在线 Tab 列表，具体规则见 [旁观、实体显隐与 Tab 契约](../04-development/03-spectator-visibility-contract.md)。

## 生命周期与玩家路由

```mermaid
sequenceDiagram
    participant C as Core
    participant W as Worker
    participant P as 代理与玩家
    C->>W: 冻结 manifest 并发送 PREPARE
    W-->>C: READY
    opt 当前有在线且可路由的名册成员
        C->>P: 发送 Connect 转服请求
    end
    alt DAILY 或测试模式存在开局必到玩家
        P->>W: 必到玩家连接 Worker
        W-->>C: PLAYER_ARRIVED
        C->>W: START_COMMIT
    else 手动局或正式赛（名册制开局）
        C->>W: START_COMMIT（不等待全员到齐）
    end
    opt 名册成员晚到或断线重连
        P->>W: 连接 Worker
        W-->>C: PLAYER_ARRIVED
    end
    W-->>C: 计时、玩法事件与心跳
    C->>C: 按序核对结果并写入积分或日常战绩
    alt 正式赛相邻轮次交接
        C->>W: 指定前任的下一轮 PREPARE
        W-->>C: 前任 RELEASED（携带后继凭据），后继 READY
    else 正常终局退场
        C->>W: Core 登录就绪期间持续续期回程键
        W->>P: 清理并送回大厅，等待真实离服
        W->>W: 切换到本槽新三维度并排空旧代
        W-->>C: 校验新三维度后发布 RELEASED
    end
```

`RemoteWorldManager` 以 `workerId + slotId` 为最小单位管理占用与恢复。同一台 Worker 上的两个槽位共享 Worker 身份、代理配置和回程就绪信号，但各自维护独立的名册、世界代次、事件序号和交还凭据。Worker 上的空闲等待区禁用交互、伤害和传送门；实体和局内聊天严格按场次隔离，Tab 列表保留本服全部在线玩家。

一场远端比赛的主状态机路径为 `CREATED → PREPARING → READY → ROUTING → COUNTDOWN → RUNNING → SETTLING → FINISHED`，任何非终态遇到故障或中止指令时均可转入 `ABORTED`。所有命令、回调和事件都带 `matchId + epoch` 用于隔离过时消息。运维排查时除了看主状态，还必须检查 `workerReleased` 标记：即使主状态已经变成 `FINISHED`，只要 `workerReleased` 仍为 0，就说明 Worker 还在展示结算、等待轮间交接、送玩家回厅或切换下一代世界，此时不能向这个槽位分配新的无关对局。

开局提交与转服的规则因运行模式而异：

- 收到 Worker 的 `READY` 后，Core 立即切入 `ROUTING` 并开始计时。手动局（`GAME`）和正式赛（`EVENT`）采用名册制开局，Core 在 Worker 就绪并安排好转服后直接提交 `START_COMMIT`，不卡全员到齐；晚到的名册成员在倒计时和比赛中仍会被自动路由入场并恢复对应角色。
- 日常局（`DAILY`）和测试局会等待清单中标有 `requiredAtStart` 的参赛者全部到齐后才提交开局。已经在 Worker 上等待接续的选手由 Core 一并核对。规则介绍期间不会提前发放 Bingo 卡片或物资，已到场选手完成准备和安全散布后再进入最终倒计时。
- 跨服传送通过 BungeeCord 的 `Connect` 插件消息通道发出（如果代理使用 Velocity，需要开启 BungeeCord 兼容通道）。发出转服请求并不代表玩家已经到场，Core 只认 Worker 回传的 `PLAYER_ARRIVED` 事件。
- 动态观赛为每个玩家 UUID 维护严格递增的角色版本号。增减旁观席位时，Core 会核对角色版本以及 Worker 回执中的 `matchId`、`epoch` 和原始 `commandId`，只有届时依然有效的 `SPECTATOR_ADDED` 回执才会触发转服，避免旧回执覆盖更新的添加或移除操作。已经在赛场落地的选手断线重连后直接回到断线位置，不会重新散布。

玩家在两服之间的路由决策总结如下：

| 玩家所在位置与状态 | 路由处理方式 |
| --- | --- |
| 在 Core，Worker 仍在准备世界 | 等待 Worker 回报 `READY` 后再发起转服 |
| 在 Core，比赛已就绪或正在进行 | 根据 manifest 归属自动转服到 Worker |
| 在 Worker，属于当前活动场次 | 按本场记录恢复角色、背包、任务基线和断线位置 |
| 在 Worker，无归属或已进入退场阶段 | 等待 Core 登录就绪信号有效，复核连接与退场请求后送回 `proxy.return-server` |

### 排查日常局或测试局入场超时

当 Core 在收到 `READY` 后报出 `arrival-timeout` 时，先对照同一场次的时间线和日志里的 `pendingPlayers` 列表，确认玩家究竟卡在代理转服前、代理转发中还是 Worker 准入环节：

- **先区分测试节流耗时**：在测试模式（`TEST`、`TEST_EVENT`）下，`RemoteWorldSeats.dispatchRoutes` 会以每批最多 12 人、间隔 4 tick 的节奏分批转服，避免瞬间连接洪峰压垮代理。如果 64 人同时在 Core 等待转入，按 20 TPS 计算共需 6 批，首尾派发本身就相隔约 1 秒（最后一批在第 20 tick 发出）。这段派发时间计入默认 45 秒的到场时限内，可以结合日志里的 `TEST_ROUTE` 和 `TEST_ADMISSION` 时间戳分段定位。自由游玩日常局没有这层测试节流。
- **全员未到且代理无后端连接记录**：优先检查 Core 的 `world-games.worker-server`、BungeeCord `servers` 中的注册名以及插件消息通道是否完全匹配。接着在代理所在的网络环境里解析后端地址并探测 Minecraft 服务端口，确认解析指向的是目标 Worker。切记面板昵称、代理注册名和后端主机名彼此独立，不要想当然混用。使用 AuthProxy 连接容器化后端时，参考 [AuthProxy 离线缓存与动态后端解析](01-auth-deployment.md#authproxy-离线缓存与动态后端解析)，改动后端地址后必须完整重启代理。
- **代理已连上 Worker 但 Core 没收到 `PLAYER_ARRIVED`**：按缺失玩家的 UUID 查阅 Worker 控制台的登录、名册准入和断开日志；如果玩家实际上已经进了 Worker，继续核对该场次是否发出了 `PLAYER_ARRIVED` 以及 Core 消费到的事件流序号是否连续。最终以真实转服、收到到达事件并顺利进入倒计时作为排障通过标准。

## 到达与断线恢复

`WorkerListener` 在玩家带着死亡状态重连进服时，会先触发原版原生重生，不会直接把尸体状态带入比赛逻辑。随后 `WorkerArrivals` 等待玩家成为有效活体，并逐项复核开局清单、槽位、代次和当前连接是否依然有效。

选点方面，`WorkerPlayerRecovery` 只从本场世界内有效的床、重生锚或安全落点中选择回场坐标，绝不把死亡位置写进回场快照。系统会在目标实体线程完成传送之后，再切换玩家的游戏模式和角色状态。旁观者断线重连按名册恢复旁观身份，速通猎人中的猎人和速通者分别按各自状态恢复，严禁通过断线重连消除已判定的淘汰状态。

同世界远距离传送统一通过 `SpectatorProtocolGateway.teleportAsync` 走 Blink-Cut，目标坐标采集和向周边观察者发包分别调度在各自的实体线程上执行。任何过期连接、已撤销租约或已结束场次的回调都不会补写到达记录。23 项游戏的完整重连规则见 [逐游戏重连表](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)。

## Redis 流与持久化

`RedisConsumerLoop` 将普通控制命令连接与流阻塞读连接完全分开，避免阻塞拉取拖慢控制指令。命令执行预算默认 5 秒，阻塞读超时自动取 `max(10s, block + 5s)`。遇到网络抖动断连时，重连退避窗口从 100 毫秒起指数翻倍至最高 5 秒，并在窗口后半段叠加随机抖动；瞬态错误会限频记录日志并在恢复后重置计数。排查慢读告警时应同时对照阻塞时长、消费延迟和 pending 积压，避免把正常的空流长等待误判为断线。

跨服链路使用的核心 Redis 键如下：

| Redis 键 | 用途与消费方式 |
| --- | --- |
| `<namespace>:world:commands:<workerId>:<slotId>` | Core 发往指定 Worker 槽位的有序命令流（先写清单，再发命令） |
| `<namespace>:world:events:<workerId>:<slotId>` | Worker 回报给 Core 的有序事件流，每个 Core 实例拥有独立消费组和消费者 |
| `<namespace>:world:lobby:<workerId>` | Core 登录就绪的短期心跳键，由唯一的回程 Core 维护 |
| `<namespace>:core:data-sync` | 多 Core 实例之间的数据库缓存失效通知流 |
| `<namespace>:chat:global` | 多 Core 实例之间的公共聊天流（Worker 只发本场局内消息，不订阅此流） |

Core 通过 `RedisMatchTransport` 使用 `XADD` 发布清单，同时将原始清单快照持久化在 `remote_bingo_matches` 表中。系统准入和恢复始终以数据库记录和当前内存运行状态为准，不把 Redis 当作唯一事实来源。

### 有序投递与事务边界

- **至少一次投递与死信隔离**：Redis Streams 保证至少一次投递，消费成功后执行 `XACK`，失联的 pending 消息由 `XAUTOCLAIM` 自动接管，格式损坏或超过重试上限的消息移入死信流。单次命令等待超时默认 5 秒，重复下发的 `PREPARE` 会复用原准入，不要把一次超时直接等同于比赛已经被取消。
- **Worker 磁盘先落盘再行动**：Worker 收到准入后先在磁盘写入占用记录（claim），再去修改世界状态。所有待回传给 Core 的事件先持久化到本地 outbox，再更新占用记录的检查点，最后发往 Redis。Worker 意外重启后，会先重放 outbox 中尚未发出的事件，再恢复对应的占用记录；如果旧的 `PREPARE` 命中已经交还的凭据，Worker 会直接拒绝，不会创建第二局。磁盘目录与恢复细节见 [Worker 成对升级与恢复](../../world/world-worker/README.md#成对升级与恢复)。
- **Core 单事务对账与幂等记分**：活动场次在 Core 侧严格按连续的 `eventSeq` 和任务 `completionSeq` 接收事件。`RemoteWorldStore` 在同一个数据库事务内提交 inbox 记录、比赛状态、进度和交还标记；`RemoteWorldInbox` 保留待确认动作，临时写库失败只重试持久化，收到重复载荷时核对内容一致性，发现同 ID 不同载荷或归属冲突时直接隔离告警。进入 `SETTLING` 后，Core 核对 `lastCompletionSeq` 和 `resultHash`，按开局名册和获奖明细生成确定性的交易 ID，等待同一批积分预写日志（WAL）确认后继续入库，确保消息重投绝不会重复加分（详见 [四方言数据库、积分 WAL 与交付准则](../04-development/08-data-and-delivery.md)）。

### 交还、回程与多实例隔离

- **Core 重启后的孤儿清理**：Core 启动时只按自己的 `redis.instance-id` 查出尚未交还的旧场次，并向对应 Worker 重试发送 `ABORT`，绝不续跑旧局或补算半截成绩，只有收到来自目标 Worker 且匹配原场次的交还事件后才完成对账。计划把游戏切回 `LOCAL` 模式前，应先排空所有远端在途场次；如果重启时仍有未交还遗留，需要保持 Redis 连通，恢复流程会临时保留消费和回程能力直到旧局交还完毕。
- **回程就绪心跳与测试断开**：Core 在登录入口就绪后每 20 tick 续期一次回程键（有效期 4 秒），关闭时主动撤回。Worker 每 20 tick 为整批待回程玩家检查一次该键的 `PTTL`，要求剩余有效期大于 1000 毫秒且不超过 4000 毫秒，避免在 Core 正在重启或即将关闭时误把玩家送回去。测试局正常结束后同样走回程流程（`TEST_EVENT` 每轮会重新登录与认证）；但测试会话被中止或 Core 崩溃恢复时，Core 会依据持久化的 UUID 预留和有效租约，在 `ABORT` 命令里附带必须断开的 `disconnectPlayers` 列表。Worker 会记住该场被撤销的 UUID，覆盖已到场和仍在代理转服途中的连接，直接断开而不等回程键，同时不影响开发者和仍有效的测试账号。如果旧清单损坏或不匹配，则降级发送普通中止并记录日志交由人工核查（详见 [受管会话与正式轮次](../04-development/10-bingo-development.md#受管会话与正式轮次)）。
- **释放类型说明**：Worker 发回的 `RELEASED` 事件通过 `worlds` 字段标明释放方式：`unclaimed` 表示未实际占用世界，`reset` 表示已经验证切换为新三维度世界，`reused` 仅出现在显式允许复用的开发测试环境，`handoff` 携带 `nextMatchId` 和 `nextEpoch`，只用于已核对过前后任关系的正式赛相邻轮次交接。生产环境的常规终局必须走换世界重置。
- **多实例唯一标识与聊天隔离**：Core 数据同步通道广播版本化的缓存失效域，接收端据此从数据库重载，并辅以定期全量对账兜底。`redis.instance-id` 设为 `auto` 时会在数据目录持久化唯一 ID，如果直接克隆了整个 Core 目录去搭第二台实例，必须手工区分 `redis.instance-id`；同样，不同 Worker 进程必须配置不同的 `worker-id`，避免两个 Worker 抢消费同一个命令流。跨服公共聊天为每个 Core 实例分配独立消费组，发送端忽略自己的回声，超过实时窗口不再补发，`/teammsg` 队内私聊不会进入公共流。

## 配置示例

以下是接入跨服世界所需的核心配置片段，合并到首次启动生成的配置文件中，并将示例里的 `redis-host`、`world` 和 `cc` 替换为实际 Redis 地址和 BungeeCord 注册的服务名。

Core 的 `plugins/ChampionshipsCore/config.yml` 负责跨服连接和执行模式（两款游戏的开关、规则和预设在 `config/games.yml`，规则介绍与公告在 `config/rules.yml`，原生侧栏在 `config/scoreboards.yml`）：

```yaml
dont-edit-this:
  version: 2
redis:
  enabled: true
  instance-id: auto
  uri: redis://redis-host:6379/0
  namespace: championships
world-games:
  worker-id: world-1
  worker-server: world
  bingo:
    execution-mode: REMOTE
  minehunt:
    execution-mode: REMOTE
  proxy-channel: BungeeCord
  ready-timeout-seconds: 30
  arrival-timeout-seconds: 45
  heartbeat-timeout-seconds: 20
```

World Worker 的 `plugins/ChampionshipsWorldWorker/config.yml` 负责执行端运行环境。启动时会校验版本头，缺失或不受支持的版本会直接拒绝加载：

```yaml
dont-edit-this:
  version: 2
enabled: true
# 生产与调试共用环境时可显式开启 test.enabled: true，默认保持 false。同一游戏仍只有一个槽。
test:
  enabled: false
worker-id: world-1
redis:
  uri: redis://redis-host:6379/0
  namespace: championships
proxy:
  channel: BungeeCord
  return-server: "cc"
slots:
  bingo:
    world:
      overworld: {border: 16000, pregen-radius: 384}
      nether: {border: 16000, pregen-radius: 192}
      end: {border: 16000, pregen-radius: 0}
  minehunt:
    world:
      overworld: {border: 6000, pregen-radius: 384}
      nether: {border: 2000, pregen-radius: 192}
      end: {border: 4000, pregen-radius: 0}
```

运行目录与心跳细节如下：

- Worker 的按槽持久状态保存在 `slots/<slotId>/{matches,outbox,test-releases}`，种子筛选配置位于顶层 `seed-filter`（默认种子文件 `.world-seed`）。如果升级旧目录时遇到同名凭据文件内容冲突，Worker 会中止启动并保留现场文件，需人工核对场次和代次后再重启。
- `proxy.return-server` 填写 BungeeCord 中登记的 Core 后端服务名（默认 `cc`）。如果启用了 `ProxyForwardingTicket`，在 Worker 的 `forwarding-ticket.hmac-secret` 中填入 AUTH 密钥（详见 [代理转发凭据](01-auth-deployment.md#代理转发凭据)）。Core 通过 `PluginPaths` 统一管理 `games/bingo/` 与 `state/`，Worker 独立管理本机占用、待发事件和交还凭据。
- Worker 每 5 秒向 Core 发送一次心跳。Core 在 `COUNTDOWN` 和 `RUNNING` 阶段连续 20 秒未收到心跳或有序事件时，会主动中止该局并追踪资源交还。但比赛一旦进入 `SETTLING` 等待积分落盘阶段，就不会再因为心跳停止重复触发结算。

## 世界轮换与重置

- **重生点行为**：无论是在 Core 本地还是在 Worker 远端运行，当前比赛世界内有效的床和重生锚都按原版机制生效；如果床被破坏、重生锚失效或个人重生点位于本场世界之外，玩家会回到比赛默认出生点（下界 Remix 玩法回到下界默认出生点）。原版逻辑负责落点安全检查和重生锚能量消耗，延迟状态恢复不会覆盖有效个人落点，也不会二次消耗能量。旁观者和正式赛结算等待仍走各自专用入口。
- **双槽三维度隔离**：每个 Worker 同时维护 Bingo 和速通猎人两个独立槽位，每槽每代使用同一种子生成主世界、下界和末地三个维度，下界和末地传送门严格限定在同一代世界内部，互不串场。Bingo 默认三维度边界直径均为 16000 格，速通猎人默认依次为 6000、2000、4000 格，可以在 Core 上通过 `/cc admin world border` 在线调整并保存（详见 [世界游戏执行与调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参)）。
- **进程内异步换代**：空闲状态下每个槽只保留一代世界。上一局结束且所有玩家真实离服后，Folia 在进程内异步新建并预热下一代三维度，三个维度全部就绪后整组切换晋升；旧代确认无玩家、无区块票据且无活动区域后再关闭并清理磁盘，常规换代不需要重启 Worker 进程。只有遇到异常导致旧世界无法卸载，且两个槽同时空闲、全服在线人数为 0 时，Worker 才会向外部监督脚本请求进程重启（详见 [Worker 世界重置接入](../../world/world-worker/README.md#世界重置接入)）。

## 升级与回退

跨服节点的版本升级和回退必须始终保持 Core 与 Worker 协议兼容，并把在途状态全部排空后再动手：

1. **排空在途与检查残留**：确认代理、Core 和 Worker 全服 0 人，没有进行中的赛程、测试会话或轮间交接；确认 Core 积分待写队列、Worker 待发 outbox、Redis 命令流与事件流的 pending 和 lag 以及死信流都已处理干净。检查 `slots/<slotId>/test-releases/*.release`、活动 `slots/<slotId>/matches/*.claim` 和重置标记，有未结流程先用原配对版本跑完交还，再通过实际世界和玩家状态核实释放。
2. **核对配置与迁移权限**：保留自定义卡池、文案和地图，确保数据库账号具备迁移表结构的权限。配置结构升级由 `ConfigUpgrade` 按序自动完成，严禁通过手工修改 `dont-edit-this.version` 来跳过迁移。如从较旧配置升级，核对 `world-games` 中的 `worker-id`、`worker-server`、代理通道和超时值是否与现网一致。
3. **检查对账状态**：在数据库按场次和代次核对 `lastEventSeq`、inbox 和 `workerReleased`，确认不存在卡在非终态的未交还场次。
4. **按顺序滚动重启**：严格按照 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 操作，每次重启任意节点前重新确认三服在线人数全部为 0。代理有改动时先重启验收代理，再验收 `worker` 双槽，最后验收 `paper`。如果改动了外部监督启动脚本，必须完整重启 Worker 实例使其生效。禁止混用不兼容协议版本。
5. **启动后核验**：逐台对照本次启动日志，确认双槽就绪、控制面正常、数据库迁移无报错、Core 回程就绪键持续续期，以及未交还场次和队列积压为 0。如果仅更新了游戏逻辑且代理配置无变化，不需要多余重启代理。
6. **安全回退原则**：需要回退版本时，同样先关闭玩家准入并等当前版本完成全部交还与持久化，再成对切回 Core、Worker 和匹配的配置。回退前必须在隔离数据库验证目标版本能否兼容现有表结构、协议快照、outbox 和占用凭据，严禁手工改写数据库版本表、伪造回执、清空消费组或强行删除未结的 `.claim` 文件。

## 联调与验证建议

新环境接入或重大改动后，建议在独立隔离环境按以下顺序逐步验证，具体命令和故障排查矩阵见 [Bingo 回归与排障](../05-validation/07-bingo-regression.md)：

1. 先在 Core 单机 `LOCAL` 模式下跑通基础玩法和计分，再接入 Redis、代理和 World Worker（Worker 首次生成配置时默认 `enabled: false`，核对完参数后再启用）。
2. 为 Worker 配好三维度世界参数、唯一 `worker-id`、代理回程服务名和双槽空闲监督脚本，启动后确认双槽就绪。
3. 在空闲窗口将 Core 切到 `REMOTE` 模式并重启，用测试队伍完整跑通准备、转服到达、判题、死亡重生、结算入账、回程退场，以及无缝开启第二局。
4. 逐项演练异常场景：Worker 或 Core 中途重启、Redis 或数据库短暂中断、玩家断线重连、重复投递事件、代理目标临时不可达。
5. 核对各项一致性不变量：事件序号连续、积分幂等不重复、旧 epoch 被准确隔离、outbox 重启重放无丢失，以及临时实体、任务和区块票据全部清理干净。
6. 容量评估先使用 [LoadTest](../../world/world-loadtest/README.md) 摸清区块生成和实体承载瓶颈，再按 [Bingo 容量与性能验证](../05-validation/03-bingo-performance-validation.md) 用 64 个真实协议连接做满编压测。需要注意 Folia 的多线程收益依赖玩家在空间上的分散分布，单 region 高度聚集的热点无法靠单纯增加 tick 线程解决，验收时应同时观察 region TPS/MSPT、区块加载延迟、实体分布以及 Redis 和数据库指标。
