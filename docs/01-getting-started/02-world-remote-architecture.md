# worker 跨服架构

`worker` 是单个 Folia 26.3 build 5 进程上的世界游戏服务。它可以同时运行一场 Bingo 和一场速通猎人。Core 控制排队、名册、赛程、积分和战绩，Worker 执行远程世界与实时玩法。两端通过 Redis Streams 交换开局清单、命令和事件，玩家通过代理转服。

## 一场远端比赛的检查顺序

| 检查点 | 谁负责 | 下一步依据 |
| --- | --- | --- |
| [发布清单](#权威与共享规则) | Core | 冻结名册、规则、展示、槽和代次，先持久化再发送 |
| [路由](#生命周期与路由) | Worker 准备，代理转服 | READY 后发路由，服务端确认到达。连接代理成功不代表已入局 |
| [回场](#到达与断线恢复) | Worker | 先恢复活体，再核对角色和安全落点 |
| [结算](#redis-与持久化) | Worker 写 outbox，Core 对账 | 核对有序事件、结果摘要和唯一交易 |
| [交还](#世界与重置) | Worker | 核对真实离服、三维度及 RELEASED。终态本身不能释放槽 |

首次接入按[部署配置](#部署配置)和[联调流程](#联调与故障验证)执行。升级现有环境先读[升级与回退](#升级与回退)。

## 模式与模块

Core 用 `world-games.bingo.execution-mode` 和 `world-games.minehunt.execution-mode` 分别选择执行位置。两项默认 `LOCAL`，使用 Core 的 Paper。任一项设为 `REMOTE` 就需要连接 Worker。可以混用两种执行方式。执行模式、目标 Worker 和代理路由在启动时确定。空闲时修改并完整重启。Core 运行要求见 [主 README](../../README.md)，远程环境见 [Worker README](../../world/world-worker/README.md)。

| 模块 | 职责 |
| --- | --- |
| `shared/common` | 协议、manifest、生命周期、确定性 ID 和展示策略 |
| `world/bingo-rules` | 不依赖 Bukkit 的完成排序、计分、排名与结果哈希 |
| `world/minehunt-rules` | 纯 Java 阵营分配、方向量化、淘汰与屠龙结算 |
| `shared/platform-bukkit` | Paper/Folia 调度、任务观察、玩家状态、世界规则、散布与共享展示 |
| `shared/redis` | Streams、consumer group、pending 接管、DLQ 与公共聊天 |
| `world/world-worker` | 世界、玩家、UI、任务观察和事件回传 |
| `core/core-spi` | 比赛执行接口与公共事件 |
| `core/core-runtime` | 赛程、默认配置、积分和数据库 |
| `core/core-games` | 两款游戏的本地执行与远端清单、事件重放和结算 |
| `core/core-plugin` | Bukkit 入口、服务装配和插件描述 |
| `world/world-loadtest` | 隔离区块与实体压测，不参与正式比赛 |

[领域子包结构](../04-development/01-development.md#世界游戏包结构)列出协议、日常匹配和执行端的源码入口。协议仍为 v13，Java 包名不参与二进制编码。插件通过类路径加载，分包后的 `MatchManifest` 和 `BinaryProtocolCodec` 只接受已支持的两种载荷实现。

Bingo 的协议 13 清单在开赛前固定共用卡、差异玩法的队伍和个人卡，以及每四分钟一批的变奏替换任务。序列化和校验摘要使用同一份排序后的数据。变奏按格号从小到大取本批任务，已有人完成的格子不替换。差异卡按 UUID 分配，重连沿用原卡。结果仍以逻辑格号计分。

切换前按[升级与回退](#升级与回退)排空在途比赛和待重放消息。双端共用协议版本还须核对题面、计分和回程行为。开发职责见[Bingo 开发准则](../04-development/10-bingo-development.md)。

当前写入 `CCB3` v13。协议按游戏区分载荷，并携带槽、计时策略和三维度边界与预热半径。读取器支持 `CCB2` v12 和 `CCB1` v11 的 Bingo 历史数据。先排空旧命令流、事件流和本地待发队列，成对升级 Worker 与 Core。旧流不会自动转发。

标签 1 是 64 字节的小写十六进制 SHA-256 展示包 ID。Core 对排序后的 UTF-8 键值对及其长度计算摘要，将内容写入 `<namespace>:world:presentation:<bundleId>`，每次使用续期 24 小时。重载后内容变化会生成新 ID。首次发布和键被淘汰后的首次重发携带内联文本，之后只发送 ID。数据库保留完整快照。Worker 在准入前校验摘要，最多缓存 32 包。未命中时读取内联值，两者都缺失时重试投递。测试转服每批最多 12 人，每 4 tick 发送下一批。64 人共 6 批，最后一批在第 20 tick 发出，登录耗时另计。

速通猎人只走 DAILY。Core 在[阵营偏好阶段](../02-games/04-daily-mode.md#速通猎人日常局)结束后分队。`MineHuntManifestPayload` 保存两组 UUID、玩法参数和文案。`ClockPolicy` 为 `ELAPSED`，正计时无上限，猎人等待期计入总耗时。Bingo 使用 `COUNTDOWN`。

共享模块随插件打包，不单独安装。共享契约变化时从根目录构建双方：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am clean package
```

## 权威与共享规则

Core 是正式积分和数据库的唯一权威，负责冻结队伍、名册、任务、规则与展示快照，独立重放 Worker 的 Bingo 完成观察，验证结果哈希后写入积分。Worker 不直接访问 Core 数据库。

本地速通猎人由 `MineHuntSession` 启动，远程由 `MineHuntWorkerRuntime` 启动。两端共用 `MineHuntMatch`、`MineHuntEvents` 和 `MineHuntReplayEngine`。远程通过终局事件回传胜因、阵营、耗时与逐人战斗数据。`RemoteMineHuntSlot` 核对场次、代次及冻结名册，Core 统一记录[日常战绩](../02-games/04-daily-mode.md#数据与-papi)。

Bingo 两端共用任务判定、装备、效果、世界规则、安全散落、玩家状态和队伍展示。计分由 `world/bingo-rules` 负责。Core 用 `catalog.games.Bingo` 提供游戏资料，以 `ThemePalette` 解析 MiniMessage，从 `config/gui.yml` 取得 `buttons.*` 继承后的有效控件。题面、`presentation.theme.*`、玩家列表、控件与原生侧栏随开局快照冻结。Worker 校验 `PresentationBundle` 并填充本局字段。重载只影响新场次，既有比赛重连使用同一份快照。

两种执行方式共用 `games.Bingo.presets` 和各自的三维度配置。Core 通过 `WorldExecutionRouter` 选择执行端，接口为 `WorldExecutionGateway`，本地由 `LocalWorldExecutionGateway` 接收。预设不参加模板修订或 `/cc map upgrade-world`。

远程准入由 `RemoteBingoAdmission` 与 `RemoteMineHuntAdmission` 分别冻结玩法参数、创建场次。`RemoteWorldManager` 按 Worker 和槽占用资源。`RemoteWorldMatch` 跟踪单场生命周期，`RemoteWorldSeats` 跟踪名册与到达。执行包下的 `control` 子包负责准备、事件投递、结算、停止和交还。

Worker 由 `WorkerSlotDirectory` 注册各槽的 `WorkerMatchRegistry`，监听器通过共享索引定位场次。`WorkerMatchSession` 管理时钟、玩家和世界租约，每场创建独立的 `WorkerGameRuntime`。两款游戏通过 `WorldMatchPresentation` 读取冻结文案和侧栏模板。

事件题的触发器和参数约束由 `BingoEventTrigger` 定义。`BingoObjectiveListener` 通过两端现有监听器接收实际动作，`BingoEventObjectiveRule` 与 `BingoEventObjectiveEvaluator` 共享匹配和轮询语义。两端按布局编译规则。额外的累计事件更新只检查事件题。参见[事件题的准入与路由](../04-development/10-bingo-development.md#事件题的准入与路由)。

`BingoStatistics` 维护题面基线和统计目标，`BingoRidingTravel` 按载具分类累计三维距离。玩家移动与载具移动分别累计，载具观察覆盖直接乘客。判题取两个来源与本局原版统计增量的最大值，保留往返与小数厘米，排除已取消移动和传送。距离补偿只用于判题，不写回玩家原版统计。

旁观服务器模式为真实 Spectator，客户端呈现由平台层统一处理。Core 与 Worker 各有实体显隐管理器，双方均保持完整 Tab。详见 [旁观契约](../04-development/03-spectator-visibility-contract.md)。

## 生命周期与路由

```mermaid
sequenceDiagram
    participant C as Core
    participant W as Worker
    participant P as 代理与玩家
    C->>W: 冻结 manifest，PREPARE
    W-->>C: READY
    opt 当前有可路由的名册成员
        C->>P: Connect 转服请求
    end
    alt DAILY 或测试模式有开局必需玩家
        P->>W: 必需玩家连接
        W-->>C: PLAYER_ARRIVED
        C->>W: START_COMMIT
    else GAME / EVENT 名册制开局
        C->>W: START_COMMIT（不等待玩家到达）
    end
    opt 名册成员晚到或重连
        P->>W: 玩家连接
        W-->>C: PLAYER_ARRIVED
    end
    W-->>C: 计时、玩法事件、心跳
    C->>C: 按序核对结果，处理积分或日常战绩
    alt 相邻正式轮次交接
        C->>W: 指定前任的下一局 PREPARE
        W-->>C: 前任 RELEASED 带后继凭据，后继 READY
    else 终局退场
        C->>W: 登录就绪时续期回程键
        W->>P: 清理并回程，等待实际离服
        W->>W: 切换本槽备用三维度并排空旧代
        W-->>C: 验证本槽新三维度，发布 RELEASED
    end
```

`RemoteWorldManager` 按 `workerId + slotId` 执行准入和恢复。两个槽共享 Worker 身份、代理和回程信号，各自拥有名册、世界、事件序号和交还凭据。`WorkerMatchIndex` 通过槽、场次、玩家或世界 UUID 找到归属，`WorkerMatchRegistry` 只接收本槽的请求。空闲等待区禁用交互、伤害和传送门。实体与聊天按场隔离，Tab 保留本服在线名单。

状态主路径为 `CREATED → PREPARING → READY → ROUTING → COUNTDOWN → RUNNING → SETTLING → FINISHED`，非终态可进入 `ABORTED`。`matchId + epoch` 隔离旧命令、回调和事件。运维还要单独看 `workerReleased`。例如 `FINISHED` 且 `workerReleased=0` 可能正在展示结果、等待轮间交接、回程或换世界，此时不能给同一槽分配无关新局。

manifest 保留完整名册。收到 `READY` 立刻进入 `ROUTING`，开始计算到场时限。手动 `GAME` 与正式 `EVENT` 在 Worker 就绪并安排路由后提交开局，不以在线人数或 `PLAYER_ARRIVED` 为条件。晚到的名册成员在倒计时或比赛中可继续路由并恢复本人角色。日常 `DAILY` 和测试局则等待标为 `requiredAtStart` 的参赛者到达。已留在 Worker 且须接续的参赛者由 Core 一并核对。规则介绍不提前发卡片或装备，已到场选手完成准备和散布后进入最后倒计时。

代理使用 BungeeCord `Connect` Plugin Message。Velocity 需要开启相应兼容 channel。转服请求不等于到达；到达只由 Worker 的 `PLAYER_ARRIVED` 确认。

| 连接位置与状态 | 处理 |
| --- | --- |
| Core，Worker 尚在准备 | 等待 Worker `READY` |
| Core，比赛已就绪或运行 | 按 manifest ownership 路由到 Worker |
| Worker，玩家属于活动比赛 | 恢复角色、背包、任务基线和断线位置 |
| Worker，无归属或进入退场 | 等待 Core 登录入口就绪，复核连接、当前角色和退场请求后返回指定大厅 |

每个 UUID 的动态观赛请求独立递增版本。增减席位都要核对角色版本及 Worker 回执的 `matchId`、`epoch` 和原命令 `commandId`。只有届时仍有效的 `SPECTATOR_ADDED` 才触发转服，旧回执不覆盖更新的添加或移除请求。已落地选手重连恢复断线位置，不重新散布。

### 日常或测试局入场超时

Core 在 `READY` 后报告 `arrival-timeout` 时，先用同一场次的时间和 `pendingPlayers` 分清玩家在哪一步中断。

`TEST` 和 `TEST_EVENT` 由 `RemoteWorldSeats.dispatchRoutes` 分批转入，每批最多 12 人，间隔 4 tick。若 64 人都在 Core 等待转入，按 20 TPS 计算，首尾派发相隔约 1 秒。该时间计入到场时限，默认 45 秒还要覆盖调度延迟、代理连接和到场事件的传递。按实际 `TEST_ROUTE` 与 `TEST_ADMISSION` 时间分段排查。日常没有这项测试节流。

1. 全员未到且代理没有对应的后端连接记录时，核对 Core 的 `world-games.worker-server`、代理注册名和插件消息通道。在代理所在网络解析后端地址并查询 Minecraft 服务状态，确认返回的是目标 Worker。面板昵称、代理注册名、后端主机名各自独立。
2. 代理已连到 Worker 时，按 UUID 核对 Worker 的登录、名册准入和断线记录。若玩家已经入服，再核对该场次的 `PLAYER_ARRIVED` 及 Core 收到的事件序号。
3. 使用 AuthProxy 时，按[认证组件部署说明](01-auth-deployment.md#配置)核对动态地址解析。更改后端地址后需完整重启代理。以实际转服、到达事件和进入倒计时作为验收依据。

## 到达与断线恢复

`WorkerListener` 发现死亡连接时先走原生重生。`WorkerArrivals` 等待有效活体并复核清单、槽、代次和当前连接，`WorkerPlayerRecovery` 只选本场可用的床、锚或安全落点。尸体位置不进入回场快照。目标实体线程传送成功后再应用角色模式。旁观者退出重连按名册恢复，猎人与速通者分别判断，禁止重连消除淘汰。

同世界远距传送走 `SpectatorProtocolGateway.teleportAsync`。目标位置采集和查看者发包分属各自实体线程。旧连接、过期租约或已结束场次不能补写到达。按[恢复表](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)分别验收本地与远端。

## Redis 与持久化

`RedisConsumerLoop` 将控制连接与阻塞读分开。命令预算 5 秒时，读超时取 `max(10s, block + 5s)`。重试窗口从 100 毫秒起倍增，最高 5 秒，在窗口后半段随机等待。瞬态错误限频，恢复后重置。排查慢读时对照阻塞时长、消费延迟和 pending，避免把正常等待当断线。

| 键 | 用途 |
| --- | --- |
| `<namespace>:world:commands:<workerId>:<slotId>` | 同一 Worker 的每个槽一条有序命令流，先发清单再发命令 |
| `<namespace>:world:events:<workerId>:<slotId>` | 指定 Worker 和槽的比赛事件，每个 Core 实例一组、一名消费者 |
| `<namespace>:world:lobby:<workerId>` | 短期登录就绪信号。每个 Worker 由唯一的回程 Core 维护 |
| `<namespace>:core:data-sync` | Core 数据缓存失效同步 |
| `<namespace>:chat:global` | Core 跨服公共聊天。Worker 只发本场消息 |

`RedisMatchTransport` 通过 `XADD` 发清单。原始快照保存在 `remote_bingo_matches`，准入以数据库和当前运行对象为准。每个命令流由目标 Worker 消费。事件按 Worker、槽、比赛、代次和归属分发。

### 有序与重试

- Redis 至少一次投递。成功后 `XACK`，`XAUTOCLAIM` 接管失联 pending，坏消息或超过投递上限的消息进入死信流。单次命令等待上限 5 秒，重复准备复用原准入。不能把消息超时等同于游戏已取消。
- Worker 先记录占用，再改动世界。事件先写本地 outbox，再更新占用记录的检查点，最后投递。重启先重放待发文件，再恢复相应占用。旧 PREPARE 命中已交还凭据时不能创建第二局。磁盘和队列的处理见 [Worker 恢复步骤](../../world/world-worker/README.md#成对升级与恢复)。
- 活动局按连续 `eventSeq` 接收，任务另有连续 `completionSeq`。`RemoteWorldStore` 在同一事务提交 inbox、状态、进度和交还标记。`RemoteWorldInbox` 保留待确认动作，临时写库失败只重试持久化，响应丢失后核对重复内容。同 ID 不同载荷、错误归属等冲突须隔离。
- `SETTLING` 核对 `lastCompletionSeq` 和 `resultHash`，正式积分按开局名册和获奖明细生成确定的交易 ID。赛程等同一批预写日志确认，SQL 写入可继续重试。重发消息不能重算奖励。具体规则见[数据一致性](../04-development/08-data-and-delivery.md)。

### 交还与回程

Core 启动时按本实例身份查询未交还场次，对遗留局重试 `ABORT`，不继续旧玩法或补算成绩。只有验证来自对应 Worker 的原场次交还事件后才对账。切到 `LOCAL` 前先排空。若重启后仍有远端遗留，保持 Redis 可用，恢复流程会暂时保留消费和回程服务。

Core 登录入口就绪后每 20 tick 更新一次回程键，有效 4 秒，关闭时主动撤回。Worker 每 20 tick 为整批回程读一次 `PTTL`。剩余时间须大于 1000 且不超过 4000 毫秒，过期探测结果丢弃。Core 重启时暂缓回程，玩家真实断开仍可完成对应退场。热重载停用 Bingo 会关闭游戏准入，已开始的退场仍使用进程级服务。

测试局正常结束也走回程，`TEST_EVENT` 每轮都重新登录与认证。停止测试或 Core 崩溃后，恢复逻辑只从匹配 `matchId + epoch + workerId + slotId` 的测试清单读取原席位。Core 根据持久 UUID 预留和当前有效租约，在 `ABORT` 中列出须断开的 `disconnectPlayers`。Worker 保留该场已撤销的 UUID，覆盖已到场和还在代理转服途中的连接。对这些连接直接断开，不等回程键。开发者和仍有效的测试身份不受此处理。旧清单损坏或不匹配时只发普通中止，保留日志并人工核查占用。细节见[受管会话与正式轮次](../04-development/10-bingo-development.md#受管会话与正式轮次)。

`RELEASED` 的 `worlds` 记录交还方式。`unclaimed` 表示未取得世界，`reset` 表示已验证重建，`reused` 用于明确允许复用的环境。`handoff` 携带 `nextMatchId` 和 `nextEpoch`，仅适用于已核对过前后任的连续轮次。正常生产终局必须换世界。

Core 数据同步广播版本化失效域，接收端从数据库重载。定期对账补偿发布中断，重启时只回收本实例的孤儿比赛。每个 Core `redis.instance-id` 必须稳定且唯一；`auto` 在数据目录持久化，克隆目录后需区分 ID。

Core 公共聊天使用每实例独立 consumer group，同一消息投递给各实例；发送端忽略自己的回声，超过实时窗口不补发。`/teammsg` 不进入公共流。Worker 不订阅公共聊天流。不同 Worker 必须使用不同 ID，避免共同消费同一槽的命令。

## 部署配置

以下是需合并到生成文件的示例，`redis-host`、`world` 和 `cc` 分别替换为 Redis 主机和代理注册服务名。

Core 的 `plugins/ChampionshipsCore/config.yml` v2 管理跨服连接。游戏启用与规则来自 `config/games.yml` 的 `games.Bingo` 和 `games.MineHunt`，介绍与公告来自 `config/rules.yml` v2，原生侧栏来自 `config/scoreboards.yml` v2。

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

Worker 的 `plugins/ChampionshipsWorldWorker/config.yml` v2 保存执行环境设置。启动时拒绝缺少版本头或版本不受支持的文件。

```yaml
dont-edit-this:
  version: 2
enabled: true
# 生产与调试共用时可设置 test.enabled: true；默认 false。同一游戏仍只有一个槽。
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

Worker 首次启动会把日志、待发事件和测试回执迁到 `slots/<slotId>/{matches,outbox,test-releases}`。种子筛选配置位于顶层 `seed-filter`，默认文件为 `.world-seed`。沿用默认路径时，旧的普通文件 `.bingo-seed` 自动改名。两者同时存在时保留 `.world-seed`，清除旧文件。若新旧目录下同名凭据内容不一致，启动会中止。保留两份文件并核对场次与代次，解决冲突后重启。相同内容允许重复迁移。

`proxy.return-server` 填代理登记的 Core 服务名，默认 `cc`。启用 `ProxyForwardingTicket` 时，Worker 在 `forwarding-ticket.hmac-secret` 填写 AUTH，AuthBridge 默认用 `api.hmac-secret` 中的同一值验证代理签名，部署见[认证指南](01-auth-deployment.md#代理转发凭据)。Core 的 `PluginPaths` 统一定位 `games/bingo/` 与 `state/`，Worker 单独持有占用、待发事件和交还凭据。

Worker 每 5 秒发送心跳。Core 在 `COUNTDOWN` 和 `RUNNING` 默认 20 秒失联时中止并追踪交还。`READY` 等待、必到玩家、准备与散落、计分落盘各有独立处理。等待积分写入时不能因 Worker 心跳停止再生成一次结算。

## 世界与重置

Core 本地 Bingo 与 Worker 均保留当前比赛世界内有效床或重生锚的原版重生落点；床被拆除、重生锚失效或个人重生点位于比赛世界之外时，回到比赛默认出生点，下界 Remix 使用下界默认出生点。原版负责安全位置判断和重生锚能量消耗，延迟状态恢复不会再次覆盖有效个人落点，也不会再次消耗能量。旁观者和正式赛结算等待仍走各自的恢复入口。

每个 Worker 同时提供 Bingo 和速通猎人各一个独立槽。每槽拥有同种子的主世界、下界和末地。Bingo 默认三维度直径均为 16000 格，速通猎人默认为 6000、2000、4000 格。传送门严格限定同一代。[速通猎人](../02-games/01-games.md#速通猎人)只接受日常场次，传入两组冻结的玩家 UUID、三维度设置和玩法参数。更换新版速通猎人清单前先排空旧版 Worker。

在 Core 执行 `/cc admin world border minehunt 6000 2000 4000 384 192 0` 可调整后续比赛及新建代的参数，详见[世界游戏设置](../03-operations/01-configuration-reference.md#世界游戏执行与调参)。

世界轮换在 Folia 进程内完成。每槽空闲时仅保留一代。前一局人员撤离后创建并预热新代，三个维度全部就绪后切换，旧代独立排空和回收。异常时仅在两槽空闲且无人在线后请求监督重启。配置优先级、预热与监督脚本见 [Worker 重置接入](../../world/world-worker/README.md#世界重置接入)。

## 升级与回退

1. 确认代理、两端无人在线，无赛程、活动测试或交接，积分待写、Worker 待发目录、命令与事件流的 pending 和 lag 已清空，核对死信。检查旧 `slots/<slotId>/test-releases/*.release`、活动 `slots/<slotId>/matches/*.claim` 和重置标记。先用原来成对的进程完成旧流程。旧终态必须从实际世界和玩家状态确认交还。
2. 按[语言与配置迁移](../04-development/10-bingo-development.md#语言与配置迁移)合并 Core 文案 v2、GUI 和赛程文案，保留自定义卡池、语言和地图。Core 首次启动迁移旧版 `bingo` 根节点至 `world-games`，核对原有 Worker ID、代理后端、通道与超时。旧实例的路由名可能与新装默认值不同。Worker 从旧插件目录首次导入的条件见[配置](../../world/world-worker/README.md#配置)。按 `ConfigUpgrade` 的版本步骤转换可写文件，禁止手工抬高版本。
3. 检查数据库迁移权限与当前迁移记录。按场次和代次核对 `lastEventSeq`、inbox 和 `workerReleased`。恢复中的非终态仍需交还。数据库版本与 YAML 结构版本独立。
4. 遵循[三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级)。每次重启前复核两服 `list` 和代理 `glist` 为零。代理有变动时先验收代理，再验收 `worker` 双槽，最后验收 `paper`。监督脚本单独部署到启动路径，变动后完整重启实例加载。禁止试赛或混用不兼容协议。
5. 核实新启动日志、控制面、数据库版本及就绪键持续续期，检查未交还数与队列。只有代理配置或组件有改动时才需同步安排代理重启。故障演练、试赛和负载验证都使用隔离环境。
6. 回退也先停止准入，等新版本完成交还及持久化。配套切回两端和匹配的语言结构。检查目标版本对数据库、outbox 和凭据的支持，在隔离库验证迁移方案。不要手改版本表、伪造回执、清空消费组或强删占用文件。

## 联调与故障验证

按[回归与排障手册](../05-validation/07-bingo-regression.md)准备独立环境并记录证据。

1. 先验证 Core `LOCAL`，再准备 Redis、代理与 Worker；首次生成 Worker 配置保持禁用。
2. 配置世界、唯一 ID、代理回退和双槽空闲监督流程后启用 Worker。
3. 在空闲窗口切到 `REMOTE`，用测试队伍验证准备、到达、任务、重生、结算、返回和第二局。
4. 演练 Worker/Core 重启、Redis/数据库中断、玩家重连、重复事件、代理目标不可达。
5. 核对连续事件、幂等积分、旧 epoch 隔离、outbox 恢复及所有临时实体/任务/票据清理。
6. 用 [LoadTest](../../world/world-loadtest/README.md) 定位区块与实体压力，再按 [容量指南](../05-validation/03-bingo-performance-validation.md) 验证真实连接的完整比赛。

Folia 的并行收益依赖空间分布；单 region 热点不能仅靠增加 tick 线程解决。部署验收同时查看 region TPS/MSPT、区块加载延迟、实体分布、Redis 与数据库指标。
