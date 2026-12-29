# 无人测试架构与协议指南

ChampionshipsCore 的无人值守测试体系，用一套独立的 Node 24 协议客户端从真实登录入口连入游戏服。客户端负责发包和记录收到的网络事件，服务端保留全部玩法、计分和恢复裁定权，两端证据交叉核对后才算通过。

动手之前，先分清当前任务属于哪种场景。隔离测试通道和正式赛事通道绝对不能混用：

| 运行场景 | 身份来源与编排方式 | 允许的操作范围 |
| --- | --- | --- |
| 隔离 `TEST` 或 `TEST_EVENT` | 签名租约，16 队 × 4 席临时名册 | 单局或多轮自动化运行、行为观察、故障注入、核对隔离测试分 |
| 隔离多场回归套件 | 64 个参赛席位加 4 名外部观众（`OBSERVE` 会话） | 用正式命令跑完整套回归、实时校验协议包、检查跨轮交接与回厅 |
| 正式 Bot 队伍 | 管理员在 cc-web 确认分队，Bot 主机运行 `fleet-supervisor` | 只拉取已确认清单并使用正式身份；严禁导入测试名册、重置成绩或注入故障 |

## 四个组件怎样协作

一次完整的自动化测试由四个组件配合完成：

| 组件 | 负责的工作 |
| --- | --- |
| Core `TestSessionManager` | 管理 64 席标准测试名册、登记租约、建立临时队伍、开赛、推进轮次并在结束后统一清理 |
| 协议客户端（Harness） | 拉起真实的 Minecraft 26.3 连接，完成 AuthMe 登录、传送确认、重生、心跳和连接报告 |
| AuthProxy 与 AuthBridge | 根据身份服务的结果注入代理侧 UUID、校验来源网段、同步 AuthMe 并确认当次登录 |
| World Worker | 远程模式下运行宾果飞速，另提供独立的日常速通猎人槽位，接收冻结清单并回报到达、结算与释放 |

Harness 是通用的协议客户端框架，不绑定具体游戏。远程宾果飞速的正式赛和测试会话在 World Worker 上运行，速通猎人的协议探针只面向自由游玩模式，其余 21 个游戏都直接运行在 Core 上。

## 会话生命周期与开发者参与

所有测试控制命令都要求执行者具备 `cc.test.automation` 权限。这项权限不会随 `cc.admin` 自动授予，连控制台执行也会校验。

人工发起测试时，先在 `single` 和 `event` 中选一种模式建出会话，再登记租约并让 Bot 登录认证：

```text
/cc game test single start <game> <map> [profile] [difficulty] [remix]
/cc game test event start <event-profile> [difficulty] [remix]
/cc game test lease <signed-token|web>
/cc game test status
/cc game test run
```

- `single` 跑一场 `GameRunMode.TEST` 单局；`event` 读取 `plugins/ChampionshipsCore/config/test/events/<profile>.yml`，按顺序跑多轮 `GameRunMode.TEST_EVENT`。测试赛程复用真实的准备、倒计时、玩法、结算和场地恢复逻辑，但轮次由测试会话自己推进，不占用正式的 `ScheduleManager`。内置 `smoke` 赛程让服务端自动选择可用地图。需要固定地图时，在插件数据目录的 `config/test/events/smoke.yml` 中为每轮填写 `map`，已有的本地配置不会被覆盖。
- 等 `status` 显示 `READY`，且 64 个席位和 16 支临时队伍都已就绪，再执行 `run`。比赛自然结束、场地恢复并且远端槽位交还后，会话进入 `COMPLETED` 并保留成绩供核对。看完报告后执行 `/cc game test stop --confirm` 清场。

创建测试会话的开发者默认不占 64 个 Bot 席位。准备阶段如果想亲自进场联调或观战，可以用下面几条命令：

```text
/cc game test join <1-16>
/cc game test leave
/cc game test spectate
/cc game test spectate leave
```

执行 `join` 后，开发者会顶替指定队伍的一名 Bot，同时撤销那名 Bot 原来的租约。执行 `leave` 或换队时会归还这个席位，随后再跑 `/cc game test lease web`，只会为当前缺席的 Bot 补签，已经认证通过的其余连接不受影响。旧的异步签发回调遇到席位版本变化会自动失效。开赛后名册冻结，不能再换人。`spectate` 走统一的 `SpectatorManager`，不占用 64 个参赛席位，保持服务端真实 `GameMode.SPECTATOR` 和完整的 Tab 列表。

## 身份与 UUID

Bot 的 UUID 始终由真实登录链路决定，Harness 从不自己生成或上报 UUID。Core 在租约里只记录期望 UUID，登录时再拿它去和 Paper 实际看到的 UUID、AuthProxy 资料以及 AuthMe 登录确认逐项核对。

不同环境有两条身份路径：

1. **cc-web 集成模式（真实集成测试推荐使用）**：协调进程为每个 Bot 生成独立密码，用 BOT 密钥 `CC_BOT_HMAC_SECRET`（固定客户端 ID 为 `cc-bot`）签名请求 `/api/internal/test/bots/provision` 预配账号并核对名册；账号已经存在时可以跳过这一步。Core 执行 `/cc game test lease web`，用 CORE 密钥向 `/api/internal/test/bots/leases` 获取当前资料 UUID 和签名租约。AuthProxy 把同一份资料 UUID 注入代理连接，Paper、AuthBridge 和 Core 一律以服务端实际观测到的 UUID 为准。
2. **离线隔离夹具**：只用于没有部署 cc-web 的临时隔离服。`npm run lease` 按 `OfflinePlayer:<用户名>` 算法签发测试租约，但客户端仍然必须走完 AuthMe 登录，并由 AuthBridge 向 Core 确认。如果只有预登录绑定而没过 AuthMe，哪怕 `bound=64`，会话也会停在 `AUTHENTICATING`。命中有效测试租约的 Bot 走测试身份路径，普通玩家仍按 Core 的 `identity.mode` 校验在线 UUID。

有一点容易踩坑：cc-web 的 `CUSTOM_UUID` 是网站账号 UUID，而 Paper 配置里的 `online-mode=false` 只表示后端站在可信代理后面，不能据此误判为离线 UUID。

每个进入 Core 的连接都要独立完成当次确认。`PlayerListener` 只认本次预登录记录，AuthBridge 在捕获 AuthMe 登录成功事件后的下一 tick 发起准入（超时 2400 tick），等临时身份缓存和认证记录都生效后才恢复比赛状态。已经冻结的席位会保留 UUID 和租约，一旦转出 Core 就结束本次登录，从 Worker 回到 Core 后必须完整重走一遍认证链路。具体流程见 [比赛生命周期与重连恢复](../04-development/07-match-lifecycle.md) 和 [三阶段重连](../05-validation/07-bingo-regression.md#三阶段重连)。

AuthProxy 和 AuthBridge 还会同时检查来源 CIDR、账号状态、封禁和维护开关。租约过期、nonce 重放、会话代次不匹配、UUID 对不上或 AuthMe 没确认，都会直接断开这条连接。

## 结构化遥测

客户端登录后，会通过 `minecraft:register` 注册 `cc:test_telemetry` 插件消息通道。当 Core 和 World Worker 开启 `test.enabled` 时，`TestTelemetryChannel` 会向持有有效租约的在线测试连接下发 UTF-8 JSON 遥测帧。每次在实体线程发包前，服务端都会重新核对插件状态、当前连接对象和租约有效期。

| 字段 | 含义与约束 |
| --- | --- |
| `v`、`source` | 协议版本固定为 `1`；来源取 `core`、`world`、`minehunt` 或 `bingo` |
| `game`、`map` | 非空游戏名与地图名 |
| `phase` | `WAITING`、`VOTING`、`PREPARATION`、`COUNTDOWN`、`PROGRESS`、`END` |
| `round`、`role`、`ts` | 从 1 开始的轮次号、`PLAYER` 或 `SPECTATOR`、Unix 毫秒时间戳 |
| 可选 `stage`、`totalRounds` | 场地阶段枚举名、`SCHEDULE_COUNTDOWN` 或 `HELD_INTERMISSION`，以及已知总轮数 |
| 可选 `timerRemaining`、`serverTick` | 剩余秒数与服务端 tick，计时器每 20 tick 采样一次 |
| 可选 `movementFrozen`、`ruleIntroduction` | 倒计时阶段是否锁定移动，以及当前是否处于规则介绍环节 |

Core 开启测试后，会向本场持有有效租约的选手和旁观者发送遥测，覆盖正式赛、手动局、自由游玩和测试局。赛程开场倒计时和决赛倒计时会发给在线的租约持有者，其中轮间留场沿用 `phase=WAITING`，开场倒计时沿用 `phase=PREPARATION`。

跨服场景要求 Core 和 Worker 两端同时开启 `test.enabled`。Core 发送 `PREPARE` 时，只为已完成认证且租约有效的参赛 UUID 传递租约到期时间（包括日常速通猎人的 `OBSERVE` 身份）。Worker 每次发包前会再次核对本场名册、当前连接和过期时间，租约续期后需要重新准入才会更新。

客户端 `src/packets.js` 会丢弃超过 32,766 字节、非法 UTF-8 或字段不合法的遥测帧。只要收到第一帧有效遥测，阶段判断就立刻改以遥测为准（包括同阶段换轮和角色切换），不再受标题、ActionBar 或聊天文本干扰；文本推断只在还没收到遥测时兜底。需要留意的是，遥测只能证明客户端看到的状态和阶段流转，不能代替服务端的计分流水、真实转服和世界交还记录。

### 客户端显示验证

Harness 默认会自动记录并校验虚拟地图和侧栏协议包，并用遥测里的阶段和角色区分参赛选手、活动观众与轮间展示。投票阶段的封盘遮罩和减速揭晓直接按收到的侧栏与 Title 包判定；完整锦标赛套件会在首局前驱动 64 人投票，跑通整条链路。如果希望顺带检查隔离世界目录里没有残留 `map_*.dat`，只需让协调进程可读该目录。详细配置和断言字段见 [虚拟地图、侧栏和投票断言](../../harness/protocol-client/README.md#虚拟地图侧栏和投票断言)。

## 常驻运行与正式 Bot 队伍

需要让测试 Bot 像真人一样长时间留在服里配合联调时，使用 Harness 的 `resident` 模式：

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=idle \
CC_TEST_COUNT=64 \
CC_TEST_CLIENTS_PER_PROCESS=8 \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/run.finished \
CC_TEST_REPORT=/tmp/cc-game-test-harness/resident.json \
npm run connect
```

`resident` 模式没有固定时长限制，会一直保持在线，直到外部创建 `CC_TEST_STOP_FILE`。`idle` 只验证连接和登录基线；把 `CC_TEST_ACTION` 改成 `game`（按需指定 `CC_TEST_GAME`）后，Bot 会按服务端阶段自动移动、瞄准、投票、用道具和战斗。Core 仍把它们当作真实玩家处理，64 个连接默认由 8 个 Node worker 进程分担。

正式赛的纯 Bot 队伍走另一套运维链路，统一通过 [cc-botctl](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor) 做预检、状态查询、休眠、唤醒和排空。决赛阶段，非参赛队伍可以切进 `HIBERNATED` 状态回收空闲工作进程，参赛队伍继续在线。监督进程只管连接和进程生命周期，玩法脚本无权修改报名或分队名册。

无论是测试客户端还是正式守护进程，都遵守 20 Hz 确定性物理步进：只有完成登录、确认服务端传送并持有载具驾驶权时才发移动包；投票按窗口 ID 和 `window.revision` 去重；对局或赛事结束后分批错峰离服、释放区块引用，并分开核对临时休眠与凭据停用状态。

## 受管命令协议

自动编排进程通过受控内网 RCON 调用 `--json` 控制接口。只有协调进程持有 RCON 和 Web 管理凭据，worker 子进程不接触这些凭据。`--json` 接口与人工命令共用权限校验、参数解析和会话状态机，不会授予额外权限。

通过 RCON 发送下表命令时省略开头的斜杠。`<id>` 一律填本次创建回执返回的完整 `sessionId`，不能混用比赛 ID 或历史会话 ID：

| RCON 命令 | 成功回执与下一步 |
| --- | --- |
| `cc game test --json single start bingo area default EASY NONE` | 返回 `action=created` 和 `sessionId`；省略难度与奇遇时采用固定积分默认参数 |
| `cc game test --json event start bingo-return` | 返回 `action=created` 和 `sessionId`；省略可选参数保留 YAML 中每轮各自的设置，显式传参则覆盖全部轮次 |
| `cc game test --json observe start [count] [prefix] [start-index]` | 返回 `action=created`（默认 64、`autobot`、0）；只管理测试连接认证，队伍与开赛由沙箱编排器发普通命令控制 |
| `cc game test --json lease-token <signed-token> <id>` | 返回 `action=lease-token` 和原 ID；逐个登记离线签名租约，观察会话也可以用它追加观众 |
| `cc game test --json lease web <id>` | 返回 `action=lease` 和原 ID；触发异步向 cc-web 批量签发，需等全部签发完成后再连入客户端 |
| `cc game test --json status` | 空闲时返回 `action=none`，活动时返回 `action=status` 和 `session` 对象；清理过程中仍可查到原所有者 |
| `cc game test --json run <id>` | 返回 `action=run` 和原 ID；随后继续轮询状态，并核对本场真实开赛事件 |
| `cc game test --json stop --confirm <id>` | 返回 `action=stop` 和原 ID；持续轮询直到返回 `action=none` 才算清场完成 |

刚创建、尚未签发租约的单局状态回执如下。解析时按字段名和枚举原样读取，不依赖 JSON 属性顺序：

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

编排器对接这套协议时，遵守五条基本约束：

1. **先校验创建回执再预配账号**：无回复、无权限提示、JSON 异常、`action=error` 或 `sessionId` 对不上，都应立即报错退出。如果创建请求超时，服务端可能已经建出会话，应先用 `status` 核对。编排器绝不能接管来路不明的会话，也不要靠正则匹配中文文案来判断成败。
2. **就绪条件要全部满足**：`SINGLE_GAME` 和 `EVENT` 使用 64 人固定名册。`webLeases` 统计当前席位版本经 cc-web 签发成功的数量，`leaseFailed` 标记异步签发失败；全 Bot 会话要等 `webLeases=64` 再拉起客户端。`bound` 统计已绑定 UUID 的席位（含替补开发者），必须同时满足 `state=READY`、`bound=64` 和 `transientTeams=16` 才能发 `run`。
3. **分清会话状态和真实开赛**：`eventRound` 是从 0 开始的轮次索引（单局、未开赛或编排解除时为 `-1`），`standings` 是已有累计成绩的玩家数。`RUNNING` 期间覆盖了代理转服、回厅重认证和世界恢复，跨服场次必须另行核对 `matchId`、代次 `epoch` 和 `STARTED`。
4. **正常终局与安全收尾**：自动开赛唯一的正常终点是 `COMPLETED`。遇到 `FAILED`、`STOPPING`、`CLOSED`、会话提前消失或 `sessionId` 变化，都判失败。读完终局后创建 stop file，等所有分片写完报告并退出，再对原 `sessionId` 发 `stop --confirm`。如果 `cleanupFailed` 为真，先保留现场排查，再只对原 ID 重试停止。
5. **前后端协议成对升级**：改动控制接口字段时，同步更新 `TestSessionControl`、`TestSessionManager`、`src/core-control.js` 和双端单元测试，先升级 Core 再跑配套协调进程。这套控制协议独立于 Core 与 Worker 之间的远程世界同步协议。

### 沙箱观察会话（OBSERVE）

`OBSERVE` 会话允许按前缀和起始序号指定任意人数，并随时追加签名观众。所有成员通过 AuthMe 确认后进入 `READY`（此时 `transientTeams=0`）。后续追加观众或有连接掉线时，会话会暂时退回 `AUTHENTICATING`，不会打断已经开跑的正式比赛。

观察会话不提供 `run` 和自动终局，编排器直接发普通的 `/cc game`、`/cc event`、`/cc finale` 和 `/cc spectate` 命令驱动对局。停止观察会话只会撤销本次租约、释放新增的身份预留，不会清理沙箱里已经写进数据库的队伍和成绩。调速、探针和故障注入用法见 [隔离沙箱观察与故障注入](../../harness/protocol-client/README.md#隔离沙箱观察与故障注入)。

## 运行模式与数据

Core 和 Worker 的 `test.enabled` 默认都是 `false`。打开它只是放开测试准入通道，数据库、Redis、世界目录和事件总线仍然归属当前部署。所以跑测试前要先确认资源空闲，涉及成绩清空或故障注入的场景一律放在独立隔离环境。

接入前按以下顺序核对三件事：

1. **三域签名密钥与租约派生**：按 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥) 分别配置 AUTH、CORE 和 BOT 三把独立密钥。Core 复用 `leaderboard-sync.base-url` 和 `leaderboard-sync.hmac-secret`（不需要开启日常榜单上传），请求身份与服务器 ID 固定为 `cc-core`。cc-web 和 Core 都用 CORE 密钥对 UTF-8 字符串 `cc-test-lease-v1` 计算 HMAC-SHA256，取小写十六进制作为租约验签密钥。离线隔离套件给协调进程设置相同的 `CC_CORE_HMAC_SECRET`，就能派生出同一把密钥。
2. **从小到大接入**：Bot 经可信代理连入，手工常驻模式不需要开启 RCON。先用 `status` 确认当前没有残留会话，再用 1 个 Bot 跑通登录认证，确认无误后再扩到 64 席。正式比赛进行时，不要抢占地图副本或远程 Worker 槽位。
3. **跨服独占与交还**：远程宾果飞速和速通猎人各自通过独立槽位占用一组三维度世界，退场和热换代机制见 [世界重置接入](../../world/world-worker/README.md#世界重置接入)。

## 与正式功能的隔离边界

- **计分与赛程隔离**：`GameExecutionContext` 和 `SettlementPolicy` 把测试写入与正式写入彻底分开。`TEST` 和 `TEST_EVENT` 复用真实比赛引擎，但测试积分都带测试标记和会话 ID，临时队伍不写正式成员表，正式赛程仍归 `ScheduleManager` 独占。普通玩家、正式赛和自由游玩各自保持原有链路。
- **租约强绑定与防重放**：`TestSessionManager` 统一持有会话 ID、代次、席位、开发者替补和临时队伍。每份租约同时绑定服务器 ID、会话 ID、代次、用户名、期望 UUID、过期时间和单次 nonce，异步签发还会绑定当前席位版本。停止、重载、卸载或替换会话都会让旧回调立刻失效。
- **清理顺序与异常恢复**：自然结赛后会保留名册和成绩供读数。收到 `stop --confirm` 或进入失败清理时，服务端按固定顺序推进：撤销租约，取消编排，停止所持比赛，等待场地恢复和 Worker `RELEASED`，最后移除临时队伍和临时身份。清理失败时保留原所有权等待排障；Core 意外退出重启后，会按持久化预留和场次记录核对撤销身份，详见 [Bingo 共享引擎与 Folia Worker 开发准则](../04-development/10-bingo-development.md)。
- **部署边界**：只改文档、测试夹具或 Harness 脚本时，不需要重新打包和投放游戏服插件。只有改动了协议、共享展示或认证组件时，才按 [插件升级](../../README.md#插件升级) 更新对应节点。

## 源码位置与扩展入口

| 功能模块 | 源码位置 |
| --- | --- |
| 测试会话、名册与身份 | `core/core-runtime/src/main/java/ink/ziip/championshipscore/core/test/` |
| 测试命令与 JSON 控制 | Core：`core/command/game/TestMainCommand`、`TestSessionControl`；Harness：`src/core-control.js` |
| 测试赛程预设 | `core/core-runtime/src/main/resources/test/events/` |
| 租约签名与验签 | `shared/common/src/main/java/ink/ziip/championshipscore/auth/`、Core `TestLeaseAdmission` |
| 远程世界准入与交还 | `core/core-games/src/main/java/ink/ziip/championshipscore/games/world/execution/`、`world/world-worker/src/main/java/ink/ziip/championshipscore/worker/` |
| 协议客户端与动作脚本 | `harness/protocol-client/src/` |

为新游戏补齐无人测试时，先用 `resident + idle` 跑通登录、分队、传送、旁观和自然退场，再切到 `game` 并锁定 `CC_TEST_GAME` 补齐阶段动作、机制反馈和断线恢复。动作脚本只负责发送真实客户端输入，规则裁定、胜负与计分始终归 Core 和 Worker。

具体的动作契约和断线恢复细则见 [无人测试游戏矩阵](02-game-test-matrix.md)，命令语法见 [命令参考](../03-reference/01-commands.md)，身份规范见 [玩家 UUID 契约](../04-development/04-player-uuid-contract.md)，远程世界交还见 [世界服架构](../01-getting-started/02-world-remote-architecture.md)。
