# worker 跨服架构

`worker` 是跑在独立 Folia 26.3 build 5 上的远程世界游戏节点，单进程内同时提供 `bingo` 和 `minehunt` 两个独立槽位，可并发运行一场宾果飞速和一场速通猎人。Core 负责排队、名册、赛程、积分和战绩入库，Worker 负责远程世界和局内玩法；两端通过 Redis Streams 传递开局清单、命令和事件，玩家由 BungeeCord 代理在两服间转服。

## 一次远端对局的完整链路

| 阶段 | 负责方 | 关键条件 |
| --- | --- | --- |
| [发布清单](#权威分工与共享机制) | Core | 冻结名册、规则、展示资源、槽位和代次，先落库再发流 |
| [准备与路由](#生命周期与玩家路由) | Worker 与代理 | Worker 回报 `READY` 后 Core 发转服请求，以 Worker 的 `PLAYER_ARRIVED` 确认到场 |
| [重连与回场](#到达与断线恢复) | Worker | 先完成原生复活，再按本场角色传送到有效落点 |
| [结算入账](#redis-流与持久化) | Worker 与 Core | Worker 写本地 outbox 顺序回传，Core 重放校验结果哈希后按确定性交易 ID 记分 |
| [清理交还](#世界轮换与重置) | Worker | 核实玩家真正离服并切换新三维度后发 `RELEASED`；比赛结束不等于槽位已释放 |

## 执行模式与模块划分

Core 通过 `config.yml` 中的 `world-games.bingo.execution-mode` 和 `world-games.minehunt.execution-mode` 分别指定本地（`LOCAL`，默认）或远程（`REMOTE`）执行，两款游戏可以混用不同模式。执行模式、目标 Worker 和代理路由在启动时生效，调整后需在空闲窗口重启 Core。

相关模块职责：

| 模块 | 职责 |
| --- | --- |
| `shared/common` | 协议信封、开局清单（`MatchManifest`）、状态机、确定性 ID 和展示模型 |
| `world/bingo-rules` | 不依赖 Bukkit 的 Bingo 完成排序、计分、排名和结果哈希 |
| `world/minehunt-rules` | 纯 Java 的阵营分配、方向量化、淘汰和屠龙结算 |
| `shared/platform-bukkit` | Paper/Folia 跨平台调度、任务观察、玩家状态、世界规则、散布与展示适配 |
| `shared/redis` | Redis Streams 封装、消费组、pending 接管、死信流和跨服公共聊天 |
| `world/world-worker` | Folia 执行端世界管理、双槽调度、玩法会话和事件回传 |
| `core/core-spi` / `core-runtime` / `core-games` / `core-plugin` | Core 端契约、赛程、数据库、两款游戏本地/远端桥接与插件入口 |
| `world/world-loadtest` | 隔离压测插件，不参与正式比赛 |

具体源码包分布见 [世界游戏包结构](../04-development/01-development.md#世界游戏包结构)。共享模块会直接打进 Core 和 Worker 插件 JAR，改过共享代码后从根目录同时构建两端：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am clean package
```

### 协议 v13 与展示包缓存

两端使用二进制协议 `CCB3` v13（读取端兼容 `CCB2` v12 和 `CCB1` v11 的历史 Bingo 快照），按游戏区分载荷并携带槽位、计时策略和三维度边界/预热参数：

- **Bingo 清单**：开赛前冻结共用卡、差异卡（按 UUID 分配，重连沿用原卡）以及每 4 分钟一批的变奏替换题（按逻辑格号升序取题，已有人完成的格不替换）。序列化与摘要校验使用同一份有序数据。
- **速通猎人清单**：仅用于自由游玩，阵营选择结束后由 Core 冻结两组 UUID、玩法参数和展示文案，封装在 `MineHuntManifestPayload` 中。计时策略 `ClockPolicy` 为 `ELAPSED`（无上限正计时，含猎人初始等待时间），Bingo 使用 `COUNTDOWN`。
- **展示包（`PresentationBundle`）**：使用 64 位小写十六进制 SHA-256 作为包 ID，缓存在 `<namespace>:world:presentation:<bundleId>`（每次使用续期 24 小时），首次发布或缓存淘汰时随清单附带内联文本，后续只发 ID；Worker 准入前校验摘要并最多本地缓存 32 份，数据库始终保留完整快照。

## 权威分工与共享机制

Core 是正式积分、日常战绩和数据库的唯一写入者：开局前冻结队伍、名册、任务、规则和展示快照；收到 Worker 上报的 Bingo 完成事件后，Core 用 `world/bingo-rules` 独立重放并核对结果哈希再入账。Worker 不连接 Core 数据库。

两款游戏的运行与共享关系：

- **速通猎人**：本地由 `MineHuntSession` 驱动，远程由 `MineHuntWorkerRuntime` 驱动，两端共用 `MineHuntMatch`、`MineHuntEvents` 和 `MineHuntReplayEngine`。远程终局回传胜因、阵营、耗时和个人战斗数据，由 `RemoteMineHuntSlot` 核对场次代次后交给 Core 写入 [日常战绩](../02-games/04-daily-mode.md#数据与-papi)。
- **Bingo**：两端共用任务判定、开局物资、药水效果、世界规则、安全散布和展示逻辑。Core 通过 `WorldExecutionRouter` 和 `WorldExecutionGateway` 路由到本地 `LocalWorldExecutionGateway` 或远程 `RemoteWorldManager`。核心题库、预设（`games.Bingo.presets`）和展示文本均归 Core，热重载只影响新开场次，进行中的比赛和重连始终沿用开局快照。
- **事件与统计判题**：事件题由 `BingoEventTrigger`、`BingoObjectiveListener`、`BingoEventObjectiveRule` 和 `BingoEventObjectiveEvaluator` 在两端共享（详见 [事件题准入与路由](../04-development/10-bingo-development.md#事件题的准入与路由)）；骑乘距离由 `BingoStatistics` 与 `BingoRidingTravel` 结合玩家移动、载具移动和原版统计增量取最大值，只用于判题，不回写原版统计。
- **Worker 槽位隔离**：`WorkerSlotDirectory` 为每个槽注册独立的 `WorkerMatchRegistry`，监听器经 `WorkerMatchIndex` 路由到具体场次，每场创建独立 `WorkerMatchSession` 和 `WorkerGameRuntime`，展示统一走 `WorldMatchPresentation`。旁观和 Tab 规则遵循 [旁观契约](../04-development/03-spectator-visibility-contract.md)。

## 生命周期与玩家路由

```mermaid
sequenceDiagram
    participant C as Core
    participant W as Worker
    participant P as 代理与玩家
    C->>W: 冻结 manifest 并发送 PREPARE
    W-->>C: READY
    opt 当前有在线的名册成员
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
    C->>C: 按序核对结果并记录积分或日常战绩
    alt 正式赛相邻轮次交接
        C->>W: 指定前任的下一轮 PREPARE
        W-->>C: 前任 RELEASED（携带后继凭据），后继 READY
    else 正常终局退场
        C->>W: Core 登录就绪期间续期回程键
        W->>P: 清理并送回大厅，等待真实离服
        W->>W: 切换到本槽新三维度并排空旧代
        W-->>C: 验证新三维度后发布 RELEASED
    end
```

`RemoteWorldManager` 以 `workerId + slotId` 为单位管理占用。主状态链路为 `CREATED → PREPARING → READY → ROUTING → COUNTDOWN → RUNNING → SETTLING → FINISHED`（非终态可转入 `ABORTED`），靠 `matchId + epoch` 隔离过时命令和迟到事件。判断槽位是否可接新局还要看 `workerReleased`：即使状态已是 `FINISHED`，只要 `workerReleased=0` 就说明仍在展示结果、等轮间交接、送人回厅或换世界。

开局与转服要点：

- 手动局（`GAME`）和正式赛（`EVENT`）在 Worker 回报 `READY` 后直接提交开局，不卡在线人数，晚到成员在倒计时和比赛中仍可路由入场；日常局（`DAILY`）和测试局则等待标有 `requiredAtStart` 的玩家到齐。
- 代理使用 BungeeCord `Connect` 插件消息通道（Velocity 需启用兼容通道）。发送转服不等于进服，实际到场以 Worker 发回的 `PLAYER_ARRIVED` 为准。
- 动态观赛为每个 UUID 维护递增版本号，只有仍有效的 `SPECTATOR_ADDED` 回执会触发转服。已落地玩家重连直接回断线位置，不重新散布。

| 玩家所在位置与状态 | 路由处理 |
| --- | --- |
| 在 Core，Worker 仍在准备 | 等待 Worker 返回 `READY` |
| 在 Core，比赛已就绪或进行中 | 按 manifest 归属转服到 Worker |
| 在 Worker，属于当前活动场次 | 恢复角色、背包、任务基线和断线位置 |
| 在 Worker，无归属或进入退场 | 等待 Core 登录就绪信号，核实连接和退场请求后送回 `proxy.return-server` |

### 排查日常局或测试局入场超时

遇到 `arrival-timeout` 时，根据同一场次的 `pendingPlayers` 列表分段排查：

- 测试模式（`TEST`、`TEST_EVENT`）下，`RemoteWorldSeats.dispatchRoutes` 会按每批 12 人、间隔 4 tick 节流转服（64 人共 6 批，派发本身约 1 秒），这段耗时算在默认 45 秒的到场时限内；日常局没有这层节流。
- 如果全员都没到且代理日志里没有对应的后端连接记录，核对 Core 的 `world-games.worker-server`、BungeeCord 注册名、插件消息通道以及后端容器 DNS 解析（使用 AuthProxy 时参考 [动态后端解析](01-auth-deployment.md#authproxy-离线缓存与动态后端解析)）。
- 如果代理已经连上 Worker 但 Core 没收到 `PLAYER_ARRIVED`，按 UUID 检查 Worker 的登录准入日志、断开原因以及 Redis 事件流序号。

## 到达与断线恢复

`WorkerListener` 检测到玩家处于死亡状态时会先触发原生重生；`WorkerArrivals` 等到有效活体并核对清单、槽、代次和当前连接；`WorkerPlayerRecovery` 只从本场有效的床、重生锚或安全落点选址，绝不把死亡坐标存进回场快照。目标实体线程传送完成后再切换模式，避免旧连接或过期租约补写到达。同世界远距离传送通过 `SpectatorProtocolGateway.teleportAsync` 走 Blink-Cut，逐游戏恢复规则见 [逐游戏重连表](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)。

## Redis 流与持久化

`RedisConsumerLoop` 把控制命令连接和阻塞读连接分开：命令超时默认 5 秒，阻塞读超时取 `max(10s, block + 5s)`；断线重试从 100 毫秒指数退避至 5 秒并加随机抖动，瞬态错误限频记日志。

核心 Redis 键结构：

| Redis 键 | 用途 |
| --- | --- |
| `<namespace>:world:commands:<workerId>:<slotId>` | Core 发往指定 Worker 槽位的有序命令流（先清单后命令） |
| `<namespace>:world:events:<workerId>:<slotId>` | Worker 回报给 Core 的有序事件流（每个 Core 实例独立消费组） |
| `<namespace>:world:lobby:<workerId>` | Core 登录就绪心跳键（每 20 tick 续期，有效期 4 秒），供回程检查 |
| `<namespace>:core:data-sync` | 多 Core 实例之间的数据库缓存失效通知 |
| `<namespace>:chat:global` | 多 Core 实例之间的公共聊天流（Worker 不订阅，`/teammsg` 不进此流） |

消息可靠性与事务边界：

- Redis Streams 为至少一次投递，消费成功后 `XACK`，失联 pending 由 `XAUTOCLAIM` 接管，格式错误或超限消息移入死信流。
- Worker 先在磁盘落盘占用记录再改世界，所有回传事件先写本地 outbox 再更新检查点并发送；重启后先重放未发送的 outbox 再恢复占用，已交还凭据阻止重复 `PREPARE`。
- Core 侧活动局严格按连续 `eventSeq` 和 `completionSeq` 接收，`RemoteWorldStore` 在同一事务提交 inbox、状态、进度和交还标记；`SETTLING` 阶段核对 `lastCompletionSeq` 和 `resultHash`，正式积分生成确定性交易 ID 并等待积分 WAL 确认，重投消息不会重复加分（详见 [数据一致性与交付](../04-development/08-data-and-delivery.md)）。
- Core 启动时只对属于本实例（`redis.instance-id`）的未交还场次发 `ABORT`，不续跑旧局；切回 `LOCAL` 前应先排空远端遗留。克隆 Core 目录时必须区分 `redis.instance-id`，不同 Worker 也必须使用不同的 `worker-id`。
- 正常退场时 Worker 每 20 tick 检查一次回程键 `PTTL`（要求落在 1000 到 4000 毫秒内），避免 Core 正在重启时误把人送回去。测试会话中止或 Core 崩溃恢复时，Core 会按持久化预留和租约把已撤销的测试 UUID 放进 `ABORT` 的 `disconnectPlayers`，Worker 对这些连接直接断开，不等回程键。
- `RELEASED` 事件的 `worlds` 字段标明释放方式：`unclaimed`（未占用世界）、`reset`（已验证换新三维度）、`reused`（明确允许复用的开发环境）、`handoff`（正式赛相邻轮次交接，附带 `nextMatchId` 和 `nextEpoch`）。

## 配置示例

下面列出 Core 与 Worker 接入跨服所需的核心配置片段（将 `redis-host`、`world`、`cc` 替换为实际主机和代理服务名）：

Core 的 `plugins/ChampionshipsCore/config.yml`（玩法规则和侧栏分别位于 `config/games.yml`、`config/rules.yml` 和 `config/scoreboards.yml`）：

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

Worker 的 `plugins/ChampionshipsWorldWorker/config.yml`：

```yaml
dont-edit-this:
  version: 2
enabled: true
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

Worker 运行状态分别保存在 `slots/<slotId>/{matches,outbox,test-releases}`，种子筛选文件默认 `.world-seed`（配置在 `seed-filter`）。Worker 每 5 秒向 Core 发一次心跳，Core 在 `COUNTDOWN` 和 `RUNNING` 阶段连续 20 秒收不到心跳时会中止该局并追踪交还，但进入 `SETTLING` 等待积分落盘后不会因为心跳停止重复结算。启用代理票据时按 [代理转发凭据](01-auth-deployment.md#代理转发凭据) 配置 `forwarding-ticket.hmac-secret`。

## 世界轮换与重置

- 每个槽位使用同一种子生成 `<游戏>_g<N>`、`<游戏>_g<N>_nether` 和 `<游戏>_g<N>_the_end` 三个维度，传送门严格限定在同一代世界内。Bingo 默认三维度直径均为 16000 格，速通猎人默认 6000 / 2000 / 4000 格，可通过 `/cc admin world border` 在线调整（详见 [世界游戏执行与调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参)）。
- 本局内的有效床和重生锚按原版机制生效；床或重生锚失效或位于本场世界之外时回到比赛默认出生点（下界 Remix 回到下界默认出生点）。
- 空闲时每槽只保留一代世界。比赛结束且玩家全部离服后，Folia 在进程内异步新建并预热下一代三维度，三个维度全部就绪后整组切换，旧代确认无玩家、无区块票据、无活动区域后再关闭并清理，常规换代无需重启进程。只有在异常无法关闭世界且双槽均空闲、全服 0 人时，Worker 才向外部监督脚本请求重启（见 [Worker 世界重置接入](../../world/world-worker/README.md#世界重置接入)）。

## 升级与回退

1. 升级前先确认代理、Core 和 Worker 全服 0 人，没有进行中的比赛、测试会话或轮间交接，Core 积分 WAL、Worker outbox、Redis pending 和死信流均已清空，活动 `slots/<slotId>/matches/*.claim` 全部交还。
2. 核对配置文件版本头和数据库迁移权限，保持 Core 与 Worker 协议兼容，按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 逐台重启受影响节点。如果修改了监督启动脚本，需完整重启 Worker 实例加载。
3. 启动后检查双槽就绪日志、数据库迁移版本、回程键续期以及 Redis 消费组。
4. 需要回退版本时同样先暂停准入并排空所有在途交还，成对切回两端及匹配配置，并在隔离库确认数据库与 outbox 兼容性；不要手工改版本表、清空消费组或直接删除未结占用文件。

## 联调与验证建议

详细操作见 [Bingo 回归与排障](../05-validation/07-bingo-regression.md)：

1. 先在 Core `LOCAL` 模式跑通流程，再依次接入 Redis、代理和 Worker。
2. 切到 `REMOTE` 后用测试队伍完整验证准备、转服、判题、重生、结算、回厅以及连续第二局。
3. 在隔离环境演练 Worker/Core 重启、Redis/数据库断连、玩家重连和重复事件投递，确认有序重放、幂等计分和世界释放。
4. 容量评估先用 [LoadTest](../../world/world-loadtest/README.md) 摸清区块和实体瓶颈，再按 [Bingo 容量验证](../05-validation/03-bingo-performance-validation.md) 用 64 个真实协议连接做满编压测。注意 Folia 并行收益依赖玩家空间分散，单 region 热点无法靠单纯增加 tick 线程解决。
