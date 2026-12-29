# 世界服架构

宾果飞速和速通猎人每场都需要全新的主世界、下界和末地。区块生成非常耗费性能，如果和其他比赛挤在同一台 Paper 上，很容易拖慢主服。世界服是一台独立的 Folia 26.3 build 5 服务器，上面的 World Worker 插件专门运行这两款游戏。

一个 Worker 进程里有 `bingo` 和 `minehunt` 两个槽位。每个槽位同一时间只跑一场比赛，两个槽位可以同时工作，互不影响。

本文先说明一场比赛怎样跨服运行，再介绍消息可靠性、配置和升级方法。只想先搭起来时，可以直接看 [配置示例](#配置示例)。

## 两端各自负责什么

| 组件 | 负责的工作 |
| --- | --- |
| Core | 名册、排队、赛程、开局参数、正式积分、日常战绩和数据库 |
| World Worker | 生成世界、安排出生点、运行局内玩法、记录比赛事件和更换世界 |
| Redis | 在 Core 和 Worker 之间传递命令与事件 |
| BungeeCord | 把玩家从一台服务器送到另一台 |

最重要的边界是：**只有 Core 能写正式成绩，Worker 不连接 Core 的数据库**。Worker 上报每个任务的完成情况和最终结果，Core 用同一套规则重新计算一遍，结果一致才会入账。这样即使 Worker 中途崩溃或重复发送消息，也不会产生错误的分数。

两款游戏可以分别设置运行位置。`world-games.bingo.execution-mode` 和 `world-games.minehunt.execution-mode` 默认都是 `LOCAL`，也就是在 Core 所在的 Paper 上运行。改成 `REMOTE` 后，就需要 Redis、代理和 Worker。你也可以只把其中一款移到远端。

## 一场比赛怎样进行

```mermaid
sequenceDiagram
    participant C as Core
    participant W as Worker
    participant P as 代理与玩家
    C->>C: 固定名册、规则和展示内容，写入数据库
    C->>W: 发送开局清单和 PREPARE
    W-->>C: 世界准备完成，回报 READY
    loop 仍有需要到场的玩家
        C->>P: 请求转服
        P->>W: 玩家连接 Worker
        W-->>C: PLAYER_ARRIVED
    end
    C->>W: 到场条件满足，发送 START_COMMIT
    W-->>C: 任务完成、玩法事件和心跳
    W-->>C: 比赛结果
    C->>C: 核对结果并写入成绩
    alt 正式赛还有下一轮
        C->>W: 下一轮 PREPARE
        W-->>C: 上一轮 RELEASED，下一轮 READY
    else 比赛全部结束
        W->>P: 把玩家送回大厅
        W->>W: 切换到新一代世界
        W-->>C: RELEASED
    end
```

正常情况下，比赛状态依次为 `CREATED`、`PREPARING`、`READY`、`ROUTING`、`COUNTDOWN`、`RUNNING`、`SETTLING` 和 `FINISHED`。结束之前的任何阶段出现故障或被管理员停止，都会转为 `ABORTED`。

**比赛结束不等于槽位已经空出来。** 状态变成 `FINISHED` 后，Worker 可能还在展示结算、送玩家回大厅或更换世界。数据库里的 `workerReleased` 变为 1，才表示这个槽位可以接下一场无关的比赛。排查“为什么开不了新局”时，要先看这个字段。

每条命令和事件都带有场次编号 `matchId` 和代次 `epoch`，两端用它们丢弃旧比赛的迟到消息。

## 玩家怎样到场

Core 通过 BungeeCord 的 `Connect` 消息请求转服。请求发出去，不代表玩家已经到了 Worker。Core 只认 Worker 回报的 `PLAYER_ARRIVED`。

不同的比赛对到场的要求不一样：

| 比赛类型 | 需要等谁 | 怎样转服 |
| --- | --- | --- |
| 手动局和正式赛 | 世界准备好时正在 Core 在线的名册成员 | 按队分批发送，失败会重试，到场人数满足要求后开局 |
| 自由游玩 | 开局时在线的全部参赛者 | 一次全部发出，所有人到齐后开局 |
| 自动化测试 | 清单里标记为必须到场的测试席位 | 每批最多 12 人，每批间隔 4 tick，所有人到齐后开局 |

已经留在 Worker 上等待下一场的玩家不会再转一次。手动局和正式赛直接把他们算作到场，自由游玩和测试则由 Worker 重新确认。名册里暂时离线的玩家不会阻止手动局和正式赛开局，他们上线后仍能按原来的身份进入。

规则介绍期间不会发放宾果卡或物资。玩家完成准备、分散到出生点之后，才进入最后的倒计时。

### 手动局和正式赛的到场判定

64 个人同时转服，很容易让代理和 Worker 忙不过来。所以手动局和正式赛由 `FormalTransferGate` 控制节奏，尽量让一支队伍一起过去。默认同时处理 8 名玩家，每名玩家最多尝试 3 次，每次等待 35 秒。

Core 按以下规则决定是否开局：

1. 需要等的玩家全部到场，立即开局。
2. 没有可以继续转送的玩家，或者等待时间用完时，只要每支队伍至少有一人到场，并且总到场率不低于 90%，就以现有阵容开局。管理员会收到提示，仍在转送的玩家会继续尝试进入。
3. 条件仍不满足时，中止比赛，原因记为 `formal-arrival-shortfall`。如果有玩家只是断开了连接，在等待时间用完之前会先等他们回来。

等待时间有两道限制：连续 45 秒没有新玩家到场，或者总共等了 240 秒。各项数值都可以调整，见 [世界游戏执行与调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参)。

### 重连和观战

| 玩家的位置 | 处理方式 |
| --- | --- |
| 在 Core，世界还没准备好 | 留在大厅，准备完成后再转服 |
| 在 Core，比赛已经可以进入 | 按名册自动送往 Worker |
| 在 Worker，属于当前比赛 | 恢复角色、背包、任务进度和断线位置 |
| 在 Worker，不属于任何比赛或正在退场 | 确认 Core 可以登录后，送回大厅 |

玩家带着死亡状态重连时，`WorkerListener` 会先让原版复活流程走完。随后 `WorkerArrivals` 核对名册、槽位、代次和当前连接，`WorkerPlayerRecovery` 从有效的床、重生锚或安全出生点中选择位置，不会把玩家送回死亡地点。传送完成后才设置游戏模式，已经淘汰的玩家不能靠重连回到场上。

观战席位可以在比赛中随时增减。每次变更都带有递增的版本号，只有最新一次变更的确认才会触发转服，迟到的旧确认会被忽略。同一世界内的远距离传送使用 Blink-Cut，避免其他玩家看到穿墙拖影。各游戏的恢复规则见 [逐游戏重连表](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)。

### 排查日常局或测试局入场超时

自由游玩和测试局必须全员到齐。Worker 已经回报 `READY`，但 45 秒内仍有人没到，比赛会以 `arrival-timeout` 结束。先在 Core 日志里找到 `pendingPlayers`，确认缺了谁，再判断玩家卡在哪一步：

| 现象 | 可能的原因 | 检查方法 |
| --- | --- | --- |
| 所有人都没到，代理也没有连接后端的记录 | 服务名或消息通道不匹配 | 对照 Core 的 `world-games.worker-server`、BungeeCord `servers` 下的名称和两端的代理通道。面板名称、代理名称和主机名是三个不同的设置 |
| 代理尝试连接，但连不上后端 | 地址解析错误或端口不通 | 在代理所在的网络里解析后端地址并测试端口。容器后端可以使用 [动态后端解析](01-auth-deployment.md#authproxy-离线缓存与动态后端解析)，改动后要重启代理 |
| 代理已连上 Worker，Core 仍显示未到场 | Worker 拒绝了玩家，或者事件没有送达 | 按玩家 UUID 查看 Worker 的登录和名册日志，再确认 `PLAYER_ARRIVED` 是否发出、事件序号是否连续 |
| 只有大规模测试会超时 | 分批转服占用了一部分等待时间 | 64 人分 6 批发出，首尾相隔约 1 秒。用 `TEST_ROUTE` 和 `TEST_ADMISSION` 日志的时间分段计算 |

修复之后，要看到玩家实际转服、Core 收到到场事件并进入倒计时，才算真正解决。

### 排查手动局和正式赛到场不足

查找以 `FORMAL_TRANSFER` 开头的日志。`arrived` 显示到场人数，`missing` 列出缺少的玩家，`stage=route-failed` 表示代理没有接受转服请求。

- 某支队伍全员缺席：即使总到场率超过 90% 也不会开局，先检查这支队伍的登录状态和网络。
- 多支队伍零星缺人：检查代理和 Worker 的登录耗时，必要时减小 `max-in-flight`，让每批人数更少。
- 所有人都没到：按上一节的表格检查服务名、地址和消息通道。

如果日志显示到场条件已经满足，比赛却以 `arrival-timeout` 结束，说明 `START_COMMIT` 一直没能写入 Redis，应检查 Redis 连接。

## 两端的代码怎样划分

规则、协议和跨平台工具放在共享模块里，Core 和 Worker 都会打包一份：

| 模块 | 内容 |
| --- | --- |
| `shared/common` | 开局清单、二进制编解码、比赛状态机和展示数据 |
| `shared/redis` | 命令流、事件流、消费组、失败消息和跨服聊天 |
| `shared/platform-bukkit` | Paper 与 Folia 共用的调度、任务判定、玩家状态、安全散布和观战能力 |
| `world/bingo-rules` | 宾果的完成顺序、计分、排名和结果校验，不依赖 Bukkit |
| `world/minehunt-rules` | 速通猎人的分组、指南针、淘汰和胜负判定，不依赖 Bukkit |
| `world/world-worker` | Folia 上的世界管理、玩家进出和局内玩法 |
| `core/core-games` | 两款游戏的本地运行，以及远端的清单发布和结果核对 |
| `core/core-runtime` | 赛程、积分、默认配置和数据库 |

修改共享模块、协议或规则后，要在仓库根目录同时构建两端，并一起部署：

```bash
mvn -B -ntp -pl core/core-plugin,world/world-worker -am clean package
```

### Core 侧

`WorldExecutionRouter` 根据执行模式，把开局请求交给 `LocalWorldExecutionGateway` 或 `RemoteWorldManager`。远端比赛由 `RemoteBingoAdmission` 或 `RemoteMineHuntAdmission` 固定参数并创建场次，`RemoteWorldMatch` 跟踪这一场的状态，`RemoteWorldSeats` 记录名册和到场情况。资源按 Worker 和槽位占用，所以两款游戏不会抢同一个位置。

### Worker 侧

`WorkerSlotDirectory` 为每个槽位保存一份 `WorkerMatchRegistry`。监听器通过 `WorkerMatchIndex` 找到玩家所属的比赛，再交给对应的 `WorkerMatchSession` 和 `WorkerGameRuntime`。菜单、侧栏和玩家列表由 `WorldMatchPresentation` 根据开局清单渲染。实体和聊天按场次隔离，Tab 则显示本服全部在线玩家。

### 本地与远端的一致性

两种模式使用同一套规则，这样把游戏从本地移到远端时，玩法和计分不会改变：

- **宾果飞速**：任务判定、物资、常驻药水、世界规则和出生散布都是共用代码。事件类题目由 `BingoEventTrigger` 定义触发条件，`BingoObjectiveListener` 接收玩家动作，扩展方法见 [事件题的准入与路由](../04-development/10-bingo-development.md#事件题的准入与路由)。
- **骑乘距离**：`BingoStatistics` 和 `BingoRidingTravel` 同时参考玩家移动、载具移动和原版统计，取其中最大的值。来回移动和不足一格的距离都会计入，传送和被取消的移动不算。这个结果只用于判题，不会改写玩家的原版统计。
- **速通猎人**：本地使用 `MineHuntSession`，远端使用 `MineHuntWorkerRuntime`，两边共用 `MineHuntMatch`、`MineHuntEvents` 和 `MineHuntReplayEngine`。远端把胜方、用时和个人数据传回 Core，核对后写入 [日常战绩](../02-games/04-daily-mode.md#数据与-papi)。
- **观战和可见性**：两端遵守同一份 [旁观、实体显隐与 Tab 契约](../04-development/03-spectator-visibility-contract.md)。

更细的包结构见 [世界游戏包结构](../04-development/01-development.md#世界游戏包结构)。

## 开局清单

Core 在开局时把这一场需要的全部内容写进 `MatchManifest`，包括名册、规则、世界参数和展示内容。清单发出后内容就固定了，整场比赛和断线重连都使用同一份，两端不会因为后来改过配置而显示或计算得不一样。

| 内容 | 宾果飞速 | 速通猎人 |
| --- | --- | --- |
| 玩法数据 | 全队共用的卡片，或按队伍、按玩家分配的不同卡片，以及变奏玩法中每 4 分钟一批的替换任务 | 速通者和猎人名单、等待时间、出生范围和伤害倍率 |
| 计时方式 | 倒计时 | 正计时，没有时间上限，猎人开局等待的时间也计入 |
| 可用模式 | 手动局、正式赛和自由游玩 | 自由游玩，分组在 [阵营偏好阶段](../02-games/04-daily-mode.md#速通猎人日常局) 结束后确定 |

宾果的替换任务会跳过已经被任何队伍完成的格子。计分始终按格子位置进行，不受题目替换影响。玩家重连后，拿到的仍是原来的卡片。

清单使用二进制格式 `CCB3`。Core 恢复旧场次时，读取端还能解码 `CCB2` 和 `CCB1` 的宾果快照。

### 展示内容缓存

题目文字、主题颜色、菜单和侧栏通常每场都一样，没有必要反复传输。Core 根据内容计算 SHA-256 摘要，把正文存进 `<namespace>:world:presentation:<bundleId>`，有效期 24 小时，每次使用时自动续期。清单里一般只带摘要，缓存不存在时才附上完整内容。

Worker 最多在本地保留 32 份展示内容，使用前会核对摘要。缓存和清单里都找不到内容时，会重试这次投递，不会用空白文字开局。数据库里始终保存完整的清单，方便事后核对。

## Redis 流与持久化

Redis 只用来传递消息，不是数据的最终来源。Core 把清单和比赛进度存进数据库，Worker 把占用记录和待发送事件写到本地磁盘。即使 Redis 短暂中断，两边也能从自己的记录恢复。

| Redis 键 | 用途 |
| --- | --- |
| `<namespace>:world:commands:<workerId>:<slotId>` | Core 发给指定槽位的清单和命令 |
| `<namespace>:world:events:<workerId>:<slotId>` | Worker 发回的事件，每个 Core 使用自己的消费组 |
| `<namespace>:world:lobby:<workerId>` | 表示 Core 可以接收返回大厅的玩家 |
| `<namespace>:core:data-sync` | 多个 Core 之间通知数据库内容有变化 |
| `<namespace>:chat:global` | 多个 Core 之间的公共聊天。Worker 不订阅，局内聊天只在本场内可见 |

阻塞读取事件流的连接和发送普通命令的连接是分开的，因此等待新消息时不会耽误命令。命令默认最多等待 5 秒，阻塞读取的超时为 10 秒和“阻塞时长加 5 秒”中较大的一个。断线后从 100 毫秒开始重试，间隔逐渐延长，最长 5 秒。空闲时长时间等不到新消息是正常现象，判断故障时要同时看积压数量和消费延迟。

### 有序投递与事务边界

同一条消息可能被投递多次，所以两端都要能识别重复内容。

**Worker 先写磁盘，再执行动作。** 接到比赛后，先写入占用记录，再改动世界。发送事件时，先写入本地待发目录，再发往 Redis。重启后按顺序补发这些事件，然后恢复占用。如果收到已经结束的旧 `PREPARE`，会直接拒绝，不会再开一场。目录和恢复方法见 [成对升级与恢复](../../world/world-worker/README.md#成对升级与恢复)。

**Core 按顺序接收，并在一个事务里保存。** `RemoteWorldInbox` 要求事件序号连续，`RemoteWorldStore` 同时写入事件、比赛状态和进度。数据库暂时不可用时，只重试写入，不会重复执行玩法。同一个编号对应不同内容时，会隔离这条消息并告警。

**积分只会记一次。** 进入 `SETTLING` 后，Core 核对最后一个任务序号和结果摘要，再根据名册与得分生成固定的交易编号。结果消息重复送达时会得到相同的编号，因此不会重复加分。写入方式见 [数据库与积分写入](../04-development/08-data-and-delivery.md)。

消费成功的消息用 `XACK` 确认。消费者掉线后，未确认的消息由 `XAUTOCLAIM` 接管。格式损坏或多次失败的消息会进入死信流，等待人工处理。单次命令超时不等于比赛已取消，重复发送的 `PREPARE` 会沿用原来的场次。

### 故障与重启

- **Worker 失去响应**：Worker 每 5 秒发送一次心跳。倒计时或比赛期间连续 20 秒没有任何事件，Core 会中止比赛，并继续等待槽位交还。已经进入结算的比赛不会因为心跳停止而中断。
- **Core 重启**：Core 不会续跑重启前的远端比赛，也不会补算没有完成的成绩。它找出属于自己、尚未交还的场次，向 Worker 发送 `ABORT`，等对方确认后才重新使用槽位。
- **准备切回本地模式**：先让远端比赛全部结束。如果重启时还有场次没有交还，要保持 Redis 可用，Core 会先完成交还。

### 送玩家回大厅

Core 可以接受登录后，每 20 tick 更新一次大厅就绪键，有效期 4 秒。Worker 送玩家回去之前，会确认剩余时间在 1 到 4 秒之间，避免把人送到正在重启的 Core。

测试比赛正常结束时，也走同样的流程。如果测试被中途取消，Core 会在 `ABORT` 中列出需要断开的测试账号。Worker 会记住这份名单，连还在转服途中的账号也会在到达时断开，但不影响其他玩家。清单损坏、无法确认名单时，只发送普通中止并记录日志，由管理员核对。详细流程见 [受管会话与正式轮次](../04-development/10-bingo-development.md#受管会话与正式轮次)。

### 运行多个实例

- `redis.instance-id` 设为 `auto` 时，Core 会在数据目录保存一个唯一编号。直接复制整个目录搭建第二台 Core 时，要手动改成不同的值，否则两台会抢同一份消息。
- 每个 Worker 进程要有不同的 `worker-id`，一个 Worker 只对应一个 Core。
- 其他 Core 修改数据库后，本机会收到通知并重新读取。即使通知丢失，也会定期完整对账。
- 公共聊天只传递实时消息，断线期间错过的内容不会补发。`/teammsg` 不会进入公共聊天。

## 世界轮换与重置

每个槽位为每场比赛准备一代世界。一代包含主世界、下界和末地，使用同一个种子，传送门只在这三个世界之间连通。

1. 上一场结束后，Worker 把玩家送回大厅，并确认所有人都已经离开。
2. 在同一个进程里生成并预热新一代世界，另一个槽位的比赛照常进行。
3. 三个维度全部就绪后，一起切换过去。
4. 旧世界没有玩家和活动区块后，关闭并删除。

通常不需要重启服务器。只有旧世界一直无法关闭，并且两个槽位都空闲、服内没有玩家时，Worker 才会请求外部的监督脚本重启进程，设置方法见 [世界重置接入](../../world/world-worker/README.md#世界重置接入)。

Worker 发回的 `RELEASED` 会说明槽位是怎样释放的：

| `worlds` 的值 | 含义 |
| --- | --- |
| `unclaimed` | 比赛没有真正占用世界 |
| `reset` | 已经换成新一代世界，生产环境的比赛都以这种方式结束 |
| `handoff` | 交给正式赛的下一轮，同时带上 `nextMatchId` 和 `nextEpoch` |
| `reused` | 继续使用原来的世界，只在明确允许的开发测试环境里出现 |

比赛世界里的床和重生锚按原版规则生效。床被破坏、重生锚没有能量，或者重生点不在本场世界里时，玩家回到比赛默认出生点。在下界开局的宾果奇遇则回到下界的默认出生点。

## 配置示例

把下面的内容合并到首次启动生成的配置文件里，保留文件顶部的版本头。`redis-host`、`world` 和 `cc` 要换成自己的 Redis 地址和 BungeeCord 服务名。

Core 的 `plugins/ChampionshipsCore/config.yml`：

```yaml
redis:
  enabled: true
  instance-id: auto
  uri: redis://redis-host:6379/0
  namespace: championships
world-games:
  bingo:
    execution-mode: REMOTE
  minehunt:
    execution-mode: REMOTE
  worker-id: world-1
  worker-server: world
  proxy-channel: BungeeCord
  ready-timeout-seconds: 30
  arrival-timeout-seconds: 45
  heartbeat-timeout-seconds: 20
```

World Worker 的 `plugins/ChampionshipsWorldWorker/config.yml`：

```yaml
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

填写时要保证这些值能对上：

| Core | Worker 或代理 |
| --- | --- |
| `redis.uri` 和 `redis.namespace` | 与 Worker 使用同一个 Redis 和命名空间 |
| `world-games.worker-id` | 与 Worker 的 `worker-id` 相同 |
| `world-games.worker-server` | BungeeCord 中 Worker 的服务名 |
| `world-games.proxy-channel` | 与 Worker 的 `proxy.channel` 相同 |
| Core 在 BungeeCord 中的服务名 | 填在 Worker 的 `proxy.return-server` |

Worker 首次生成的配置默认 `enabled: false`，核对完再打开。启用代理转发凭据时，还要在 Worker 的 `forwarding-ticket.hmac-secret` 填写 AUTH 密钥，步骤见 [代理转发凭据](01-auth-deployment.md#代理转发凭据)。

游戏开关、玩法和宾果预设在 Core 的 `config/games.yml` 中设置。Worker 用自己的世界参数预热第一代世界，接到比赛后以 Core 清单为准。平时可以在 Core 执行 `/cc admin world border` 调整，见 [世界游戏执行与调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参)。

Worker 的运行记录保存在 `slots/<slotId>/{matches,outbox,test-releases}`。启动时如果发现同名记录内容不一致，会停止加载并保留文件。这时要核对场次和代次，不要直接删除。

## 升级与回退

Core 和 Worker 必须使用兼容的协议。升级前要先把正在进行的工作全部结束，因为新程序不一定能接着处理旧程序留下的半场比赛。

1. **停止接收新比赛。** 暂停玩家进入，等赛程、测试和轮间交接结束，确认代理、Core 和 Worker 都没有玩家。
2. **检查待处理的数据。** Core 的积分写入队列、Worker 的待发事件、Redis 的积压消息和死信都要处理完。检查各槽位下的 `test-releases/*.release` 和 `matches/*.claim`，还有未结束的记录时，先用原来的程序完成交还。
3. **核对数据库。** 确认没有停在中间状态的场次，`workerReleased` 都已更新。数据库账号要有修改表结构的权限。
4. **保留现有配置。** 备份自定义题库、文案和地图，核对 `world-games` 中的 Worker 编号、服务名和超时设置。配置文件的版本头由程序更新，不要手动修改。
5. **逐台更新。** 按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 的顺序操作，每次重启前重新检查在线人数。更换监督脚本后，要完整重启 Worker 实例。
6. **启动后验收。** 确认两个槽位都已就绪，数据库迁移成功，大厅就绪键持续更新，没有未交还的场次和积压消息。

需要回退时，同样先停止玩家进入，等当前版本完成交还，再把 Core、Worker 和配置一起换回原来的版本。动手之前，先在隔离数据库里确认旧程序能读取当前的表结构和比赛记录。不要手动修改数据库版本、伪造确认消息、清空消费组或删除未结束的 `.claim` 文件。

## 联调与验证建议

第一次接入或改动跨服流程后，在隔离环境里从简单到复杂逐步验证：

1. 先用 `LOCAL` 模式跑通两款游戏的玩法和计分，排除规则本身的问题。
2. 启动 Redis、代理和 Worker，确认日志里出现两条 `World slot ready`。
3. 切换到 `REMOTE` 并重启 Core，完整跑一场：转服、判题、死亡复活、结算、返回大厅，再接着开第二场。
4. 依次模拟 Worker 重启、Core 重启、Redis 中断、数据库中断、玩家掉线和代理连不上后端。
5. 检查事件序号连续、积分没有重复、旧比赛的消息被忽略，结束后没有留下实体、任务和已加载的区块。
6. 用 [LoadTest](../../world/world-loadtest/README.md) 了解区块生成和实体的承载能力，再按 [Bingo 容量与性能验证](../05-validation/03-bingo-performance-validation.md) 用 64 个真实连接做满编测试。

Folia 只有在玩家分散时，才能充分利用多个线程。大量玩家聚在同一片区域时，增加线程数没有帮助。压测时要同时观察各区域的 TPS 和 MSPT、区块加载延迟、实体分布，以及 Redis 和数据库的状态。

具体的测试命令和故障对照表见 [Bingo 回归与排障](../05-validation/07-bingo-regression.md)。
