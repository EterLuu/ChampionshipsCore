# 无人测试设计

用协议客户端从真实登录入口驱动比赛，按服务端权威状态与客户端收到的包分别取证。先确定场景所属的身份、控制面和数据范围。

| 场景 | 身份和编排 | 允许的操作 |
| --- | --- | --- |
| 隔离 TEST / TEST_EVENT | 受管租约，标准为 16×4 临时席位 | 运行、观察、故障注入和核对隔离成绩 |
| 隔离多场套件 | 64 个参赛席位加 4 名外部观众，按套件缩减实际队伍 | 验证正式命令流程、实时协议包、跨轮和回厅 |
| 正式 Bot 队 | cc-web 管理员分队，`bot` 运行 `fleet-supervisor` | 只拉取已确认分队，使用受核验的正式身份。禁止测试重置和故障注入 |

## 正式队伍与资源预算

使用 [cc-botctl](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor) 预检、查询、休眠、唤醒和排空。`HIBERNATED` 用于闲置队伍，决赛中的队伍继续运行。监督进程管理生命周期，玩法脚本不能改报名和名册。

客户端按 20 Hz 推进。登录、传送确认和座位所有权决定能否发移动包。投票按 `window.revision` 去重。结束时错峰退出、释放区块引用并确认临时凭据停用。禁用凭据与临时休眠分别核对。

## 结构化遥测

Node 24 客户端位于 `harness/protocol-client`。客户端通过 `minecraft:register` 注册 `cc:test_telemetry`。Core 和 Worker 通过 `TestTelemetryChannel` 向已授权的在线测试连接发送 UTF-8 JSON。实体线程发送前再核对插件、连接对象和租约。

| 字段 | 约束 |
| --- | --- |
| `v`、`source` | 版本 1，来源为 `core`、`world`、`minehunt` 或 `bingo` |
| `game`、`map` | 非空游戏名和地图字符串 |
| `phase` | `WAITING`、`VOTING`、`PREPARATION`、`COUNTDOWN`、`PROGRESS`、`END` |
| `round`、`role`、`ts` | 从 1 开始的轮次，`PLAYER` 或 `SPECTATOR`，毫秒时间戳 |
| 可选 `stage`、`totalRounds` | 场地阶段枚举名、`SCHEDULE_COUNTDOWN` 或 `HELD_INTERMISSION`，已知的总轮数 |
| 可选 `timerRemaining`、`serverTick` | 剩余秒数与服务端 tick。计时器每 20 tick 采样一次 |
| 可选 `movementFrozen`、`ruleIntroduction` | 倒计时是否锁定移动，以及当前是否正在进行规则介绍 |

Core 在开启测试时向持有效租约的本场玩家和旁观者发包，覆盖正式、手动、日常及测试比赛。赛程和决赛开场倒计时发给在线租约持有者。轮间留场沿用 `phase=WAITING`，开场倒计时沿用 `phase=PREPARATION`。Worker 和 Core 均须开启测试。Core 在 PREPARE 中仅为已完成认证且租约有效的参赛 UUID 传递租约到期时间，包括 DAILY 的 OBSERVE 身份。Worker 逐次检查本场名单、当前连接与到期时间，续期需重新准入。旧版 Worker 帧可以省略所有可选字段。

`src/packets.js` 拒绝超过 32,766 字节、非法 UTF-8 或字段不合规的帧。首个有效帧接管阶段判断，同阶段换轮或角色变化也要记录。标题、ActionBar 和系统消息仅用于未取得遥测时的推断。阶段证据不能代替服务端计分、实际转服和资源交还记录。

## 客户端显示验证

Harness 自动检查虚拟地图和侧栏协议包。用阶段和角色遥测区分参赛者、活动旁观者与轮间展示。投票期间的遮罩和减速揭晓从实际侧栏和 Title 包判定。完整锦标赛套件在首局前驱动 64 人投票。世界文件检查需要协调进程能读取隔离世界目录。准备条件、报告字段和离线检查见[客户端探针](../../harness/protocol-client/README.md#虚拟地图侧栏和投票断言)。

## 组成部分

一次测试由四个部分协作完成：

| 部分 | 职责 |
| --- | --- |
| Core `TestSessionManager` | 创建 16 队×4 名册、登记 lease、创建临时队伍、启动单局或 Test Event、推进轮次并清理会话 |
| Bot Harness | 启动真实协议客户端，处理 AuthMe 对话、服务器传送、重生、keep-alive 和连接报告 |
| AuthProxy / AuthBridge | 按身份服务的准入结果完成代理侧 UUID 注入、CIDR 检查、AuthMe 同步和登录确认 |
| World Worker | `world-games.bingo.execution-mode` 设为 `REMOTE` 时执行 Bingo。速通猎人另有一个 DAILY 槽；接收 Core 冻结的 manifest，并回传到达、结算和释放事件 |

Harness 是通用客户端工具。Bingo 的正式赛与测试会话可使用远程 Worker，速通猎人的协议探针只用于日常局。BuildMart、Riptide、LaserBox 等游戏都由 Core 的正常实例和玩法处理。

## 会话生命周期

执行者需要 `cc.test.automation`，控制台也要检查此权限。先在 `single` 和 `event` 中选一种创建会话，登记租约，再让 Bot 连接并完成认证。

```text
/cc game test single start <game> <map> [profile] [difficulty] [remix]
/cc game test event start <event-profile> [difficulty] [remix]
/cc game test lease <signed-token|web>
/cc game test status
/cc game test run
```

`single` 使用 `GameRunMode.TEST`，`event` 使用 `GameRunMode.TEST_EVENT`。Test Event 从 `plugins/ChampionshipsCore/config/test/events/<profile>.yml` 读取回合，按文件顺序启动每一轮。它复用游戏的准备、倒计时、玩法、结算和地图恢复流程，但由测试会话自己推进轮次，不接管正式 `ScheduleManager`。

等待会话 `READY`、已绑定 64 个席位和 16 个临时队伍，再执行 `run`。正常终局在实例恢复和远端交还后进入 `COMPLETED`，原会话仍可查看测试成绩。读完结果后执行 `/cc game test stop --confirm` 关闭。中止、关闭和失败时的撤销与清理顺序见[与正式功能的边界](#与正式功能的边界)。

## 开发者角色

创建者默认不占用 Bot 名册。准备阶段可以选择：

```text
/cc game test join <1-16>
/cc game test leave
```

`join` 用开发者替换指定队伍的一个 Bot 并撤销原租约。`leave` 或换队会归还原席位。重新运行 `lease web` 只补签当前缺失的 Bot，已认证的其他连接保留。旧请求不能越过替补时的版本变化。由原 Bot 重新登录补位，等临时队伍重建。开赛后名册冻结。开发者也可以使用下列命令加入和退出观战。

```text
/cc game test spectate
/cc game test spectate leave
```

旁观走统一 `SpectatorManager`，不占 64 个比赛席位，使用真实 `GameMode.SPECTATOR` 和完整 Tab 展示。

## 身份与 UUID

Bot 的 UUID 始终由登录链路提供，Harness 不提交 UUID。Core 在 lease 中保存期望值，登录时再将它与 Paper 实际观察到的 UUID、AuthProxy profile 和 AuthMe 登录结果逐一核对。

生产或真实集成测试使用 cc-web 管理的 Bot：

1. Harness 协调进程为每个 Bot 生成独立密码，用 BOT 密钥 `CC_BOT_HMAC_SECRET`（固定 ID 为 `cc-bot`）签名调用 `/api/internal/test/bots/provision`，校验返回的账号名册。预配账号跳过这一步。
2. Core 执行 `/cc game test lease web`，用 CORE 密钥签名请求 `/api/internal/test/bots/leases`，获取当前 profile UUID 和签名 lease。
3. AuthProxy 把同一 profile UUID 注入代理连接，Paper、AuthBridge 和 Core 继续使用服务器实际观察值。

cc-web 的 `CUSTOM_UUID` 是网站账号 UUID；它与服务端的 `online-mode=false` 是两个概念。后者只表示后端通过可信代理接入，不能据此判断 Bot 使用了离线 UUID。

离线 UUID 只用于隔离夹具。即使在本机使用签名租约，仍需 AuthMe 登录成功，并由 AuthBridge 向 Core 确认。只有预登录绑定时，`已绑定=64` 也可能停在 `AUTHENTICATING`。`npm run lease` 按 `OfflinePlayer:<name>` 计算签名 lease，适合没有 cc-web 的一次性 Paper/Bungee 环境；它不代表生产身份方案。测试 Bot 命中有效 lease 后走测试身份路径，以代理和 Bukkit 提供的 UUID 为准；普通玩家仍按 Core 的 `identity.mode` 校验在线 UUID，并按同一模式解析未在线玩家。

每个进入 Core 的连接都需要自己的确认。`PlayerListener` 只接受本次预登录记录，AuthBridge 监听 AuthMe 成功事件后在下一 tick 启动准入。超时为 2400 tick。临时身份缓存成功、认证记录生效后才恢复比赛。冻结的席位保留 UUID 和租约，转出 Core 就结束这次登录。离开 Worker 后再次进入 Core 时走完整流程。详见 [登录和比赛恢复](../04-development/07-match-lifecycle.md#登录和比赛恢复) 和 [三阶段重连](../05-validation/07-bingo-regression.md#三阶段重连)。

AuthProxy 与 AuthBridge 共同检查 Bot 的允许 CIDR、账号状态、封禁/维护状态和 UUID。lease 过期、nonce 重放、session/generation 不匹配、UUID 不一致或 AuthMe 未确认时，登录会话直接结束；普通玩家继续走原有身份路径。

## 常驻 Bot

需要让 Bot 作为正常比赛玩家保持在线时使用 Harness 的 resident 模式：

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=idle \
CC_TEST_COUNT=64 \
CC_TEST_CLIENTS_PER_PROCESS=8 \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/run.finished \
CC_TEST_REPORT=/tmp/cc-game-test-harness/resident.json \
npm run connect
```

resident 使用无限等待窗口，直到外部创建 stop file。`idle` Bot 不发送游戏动作；管理员手动测试和 CI 自动测试都可使用 Harness 的 `game` profile 和 `CC_TEST_GAME`，让 Bot 根据服务端当前阶段产生移动、视角、投票窗口、物品使用或战斗输入。Core 仍按真实玩家处理队伍、传送、玩法和计分；所有连接由 8 个 Node worker 承载。报告包含每个 Bot 的登录、世界位置、传送确认、阶段转换、机制动作、计分板快照、重生、keep-alive、断线和退出状态。

## 受管命令协议

自动驱动使用和 Core 同一版本的 [Harness](../../harness/protocol-client/README.md#core-受管运行)。只有协调进程持有 RCON 与 Web 管理凭据。RCON 仅限隔离网或受控内部网络。先让管理员核对发送者具备 `cc.test.automation`，两端均允许测试。`--json` 与人工命令共用权限检查、参数解析和会话管理，不提供额外权限。操作员继续使用上面的普通命令。

RCON 发送下表中的完整字符串，省略游戏内命令的斜线。`<id>` 一律取自本次创建回执的完整 `sessionId`，不能用比赛 ID 或上一会话的值。单局、测试赛程和观察会话三选一。

| RCON 命令 | 成功回执和下一步 |
| --- | --- |
| `cc game test --json single start bingo area default EASY NONE` | `action=created`，记录 `sessionId`。单局不填难度与奇遇时采用固定积分默认参数 |
| `cc game test --json event start bingo-return` | `action=created`，记录 `sessionId`。读取 [双轮示例](../05-validation/07-bingo-regression.md#受管测试会话)。省略可选参数保留每轮设置，显式传 `NORMAL NONE` 也会覆盖全部轮次 |
| `cc game test --json observe start [count] [prefix] [start-index]` | `action=created`。默认 64、`autobot`、0。仅管理测试连接，正式队伍和开赛由沙箱编排器管理 |
| `cc game test --json lease-token <signed-token> <id>` | `action=lease-token` 与原 ID。逐个登记已签名的租约，观察会话可用额外姓名追加观众 |
| `cc game test --json lease web <id>` | `action=lease` 与原 ID。异步签发完成前不启动客户端 |
| `cc game test --json status` | 空闲时 `action=none`，有会话时 `action=status` 且含 `session`。清理过程中仍可查到原所有者 |
| `cc game test --json run <id>` | `action=run` 与原 ID。继续查状态及本场实际开始事件 |
| `cc game test --json stop --confirm <id>` | `action=stop` 与原 ID。等到 `action=none` 才算清理结束 |

下例展示刚创建、尚未签发的单局。字段名与枚举按原样读取，JSON 属性顺序无要求。

```json
{
  "action": "status",
  "session": {
    "sessionId": "00000000-0000-4000-8000-000000000001",
    "mode": "SINGLE_GAME",
    "state": "AUTHENTICATING",
    "bound": 0,
    "transientTeams": 0,
    "eventRound": -1,
    "standings": 0,
    "webLeases": 0,
    "leaseFailed": false,
    "cleanupFailed": false
  }
}
```

1. 校验创建回执后再申请 Web 账号和租约。缺少回复、无权限文本、格式错误、`action=error` 或会话 ID 不同都要停下并报错。创建请求超时可能已经生效。先由操作员用 `status` 核对，控制器不能接管来源不明的会话，也不能靠解析本地化文案猜测成功。
2. `SINGLE_GAME` 和 `EVENT` 使用固定名册。`webLeases` 表示当前席位版本的 Web 登记已成功后，登记表中的身份数。`leaseFailed` 说明本次异步签发失败。全 Bot 自动会话等待 64，再接入客户端。`bound` 统计已有 UUID 的席位，包含开发者。到达 `READY`、`bound=64` 且 `transientTeams=16` 后才能 `run`。
3. `eventRound` 是从 0 开始的轮次索引，单局、尚未开始或编排已解除时为 -1。`standings` 是已有累计成绩的玩家数。`RUNNING` 可含路由、回厅和世界恢复，不能单凭会话状态认定 Worker 已开赛。跨服逐场核对 `matchId + epoch` 与 `STARTED`。
4. 自动开赛的正常终点仅为 `COMPLETED`。`FAILED`、`STOPPING`、`CLOSED`、提前消失或变更 ID 都会失败。读取终局后协调进程创建 stop file，等待各进程交报告，再按配置关闭原会话。`cleanupFailed` 时保留现场，修复原因后仅对原 ID 重试停止。`lease`、`run` 和 `stop` 回执都只表示受理，后续观察结果决定成败。
5. 同步修改 `TestSessionControl`、`TestSessionManager.Status`、`src/core-control.js` 及两端测试。先部署能识别该接口的 Core，再运行对应版本的协调进程。旧控制器不得用状态文本兜底。这个接口独立于 Core 与 Worker 间的比赛协议 v12。

### 沙箱观察会话

`OBSERVE` 允许按姓名范围配置部分名册和追加签名观众。收到全部 AuthMe 确认后为 `READY`，`transientTeams=0`。追加观众或断线时回到 `AUTHENTICATING`，已开始的正式比赛由原比赛管理器继续推进。先登记租约并完成登录，再配置正式队伍，使用正常的 `/cc start`、`/cc event`、`/cc finale` 和 `/cc spectate` 流程。观察会话没有 `run` 和自动终局。停止时撤销租约、释放本次新增的身份预留，既有身份保护记录继续生效。正式队伍及成绩由沙箱独立管理。加速、探针和故障注入见 [Harness 沙箱运行](../../harness/protocol-client/README.md#隔离沙箱观察与故障注入)。

## 运行模式与数据

Core 和 Worker 的 `test.enabled` 默认关闭。显式开启仅允许测试准入。数据库、Redis、世界、Rank 和事件仍属于当前部署，先安排空闲资源。用隔离环境验证破坏性场景。测试配置按以下顺序核对。

1. 按[签名密钥](../03-operations/01-configuration-reference.md#签名密钥)配置 AUTH、CORE 和 BOT。Core 复用 `leaderboard-sync.base-url` 和 `leaderboard-sync.hmac-secret`，无需启用 DAILY 上传。请求身份和服务器 ID 均固定为 `cc-core`。cc-web 与 Core 以 CORE 密钥对 UTF-8 文本 `cc-test-lease-v1` 计算 HMAC-SHA256，取小写十六进制字符串作为租约密钥。离线套件从 `CC_CORE_HMAC_SECRET` 派生相同的密钥。该变量只用于隔离环境，与沙箱 Core 的 `leaderboard-sync.hmac-secret` 一致。
2. Bot 经代理登录。手动常驻无需 RCON。先查 `status`，用一个 Bot 验证认证，再扩大至完整名册。正式赛期间不要抢占地图实例或 Worker。
3. 远程 Bingo 与速通猎人使用内部协议 v13。认证桥和代理使用独立的身份协议。一场取得唯一一组三维度世界的占用，退场和交还见[世界重置接入](../../world/world-worker/README.md#世界重置接入)。

## 与正式功能的边界

- `GameExecutionContext` 与 `SettlementPolicy` 区分测试和正式写入。`TEST` 与 `TEST_EVENT` 使用真实比赛流程，以测试会话 ID 标记测试积分。临时队伍不写正式成员关系。正式赛的全局编排只由正式 `ScheduleManager` 接管。普通玩家、正式赛和日常模式保留各自的身份和计分路径。
- `TestSessionManager` 持有会话 ID、代次、席位、替补和临时队伍。租约绑定服务器、会话、代次、用户名、期望 UUID、过期时间和单次 nonce。异步签发还要匹配当前席位版本。停止、重载、卸载或更换会话使旧回调失效。
- 正常完成后保留名册和成绩供查阅。`stop --confirm` 或失败清理先撤销租约、取消编排，再停止所持比赛。在线清理要等场地恢复和 Worker 的 `RELEASED`，最后移除临时队伍与临时身份。清理失败保留原所有权。进程丢失时按持久预留和场次核对撤销身份，详见[Bingo 开发准则](../04-development/10-bingo-development.md)。
- 协议、共享展示和身份组件变化时按[插件升级](../../README.md#插件升级)构建和重启受影响端。只修改文档、测试夹具或 Harness 时无需向生产投放插件。

## 代码位置

| 代码 | 位置 |
| --- | --- |
| 测试会话与名册 | `core/core-runtime/src/main/java/ink/ziip/championshipscore/core/test/` |
| 测试命令 | Core 的 `core/command/game/TestMainCommand` 与 `TestSessionControl`，Harness 的 `src/core-control.js` |
| 测试 Event profile | `core/core-runtime/src/main/resources/test/events/` |
| 测试身份与 lease | `shared/common/src/main/java/ink/ziip/championshipscore/auth/`、Core `core/test/TestLeaseAdmission` 与 `core/test/auth/` |
| Remote world game admission/release | `core/core-games/src/main/java/ink/ziip/championshipscore/games/world/execution/`、`world/world-worker/src/main/java/ink/ziip/championshipscore/worker/` |
| 协议客户端 | `harness/protocol-client/src/` |

## 扩展游戏测试

首先用 `resident + idle` 验证登录、队伍、传送、旁观和自然生命周期，再用 `game + CC_TEST_GAME` 验证阶段动作、机制和重连。动作脚本只描述客户端操作，不复制游戏规则；游戏规则、胜负和结算仍由 Core 或 Worker 决定。每个游戏的拓扑、动作、掉线场景、积分断言和验证状态登记在 [无人测试游戏矩阵](02-game-test-matrix.md) 中。

完整命令见 [命令参考](../03-reference/01-commands.md)，身份细节见 [UUID 契约](../04-development/04-player-uuid-contract.md)，远程世界释放见 [worker 跨服架构](../01-getting-started/02-world-remote-architecture.md)。
