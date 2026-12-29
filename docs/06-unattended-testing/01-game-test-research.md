# 无人测试架构与协议指南

ChampionshipsCore 的无人值守测试体系通过独立的 Node 24 协议客户端从真实登录入口接入游戏服，并结合服务端权威状态与客户端收到的网络包双向取证。使用前先明确当前任务所属的场景、身份边界和数据范围，严禁混用隔离测试与正式赛事通道：

| 运行场景 | 身份来源与编排方式 | 允许的操作范围 |
| --- | --- | --- |
| 隔离 `TEST` / `TEST_EVENT` | 签名租约，标准 16 队 × 4 席临时名册 | 单局或多轮自动化运行、行为观察、故障注入和核对隔离测试分 |
| 隔离多场回归套件 | 64 个参赛席位加 4 名外部观众（`OBSERVE` 会话） | 按正式命令驱动全套比赛、实时协议包校验、跨轮交接与回厅 |
| 正式 Bot 队伍 | cc-web 管理员确认分队，`bot` 运行 `fleet-supervisor` | 只拉取已确认部署清单并使用受核验正式身份，严禁执行测试名册导入、成绩重置或故障注入 |

## 正式队伍与资源预算

正式赛纯 Bot 队伍统一通过 [cc-botctl](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor) 完成预检、状态查询、休眠、唤醒和排空。其中 `HIBERNATED` 状态用于回收决赛阶段非参赛队的空闲工作进程，参赛队伍则继续在线运行；监督进程只管理连接与进程生命周期，玩法脚本无权修改报名或分队名册。

协议客户端采用严格的 20 Hz 确定性物理步进：只有完成登录、服务端传送确认并拥有载具驾驶权时才发送移动包；投票按窗口 ID 和 `window.revision` 去重；对局或赛事结束时分批错峰离服、释放区块引用，并确认临时凭据已停用（凭据停用与临时休眠需分别核对）。

## 结构化遥测

协议客户端位于 `harness/protocol-client`，登录后通过 `minecraft:register` 注册 `cc:test_telemetry` 插件消息通道。当 Core 与 World Worker 开启 `test.enabled` 时，`TestTelemetryChannel` 会向持有有效租约的在线测试连接下发 UTF-8 JSON 遥测帧，并在实体线程发送前再次核对插件状态、当前连接对象与租约有效期：

| 字段 | 含义与约束 |
| --- | --- |
| `v`、`source` | 协议版本固定为 `1`，来源取 `core`、`world`、`minehunt` 或 `bingo` |
| `game`、`map` | 非空游戏名与地图名字符串 |
| `phase` | `WAITING`、`VOTING`、`PREPARATION`、`COUNTDOWN`、`PROGRESS`、`END` |
| `round`、`role`、`ts` | 从 1 开始的轮次号、`PLAYER` 或 `SPECTATOR`、Unix 毫秒时间戳 |
| 可选 `stage`、`totalRounds` | 场地阶段枚举名、`SCHEDULE_COUNTDOWN` 或 `HELD_INTERMISSION`，以及已知总轮数 |
| 可选 `timerRemaining`、`serverTick` | 剩余秒数与服务端 tick（计时器每 20 tick 采样一次） |
| 可选 `movementFrozen`、`ruleIntroduction` | 倒计时阶段是否锁定移动，以及当前是否处于规则介绍环节 |

Core 开启测试后，会向持有有效租约的本场选手和旁观者发送遥测，覆盖正式赛、手动局、日常局和测试局；赛程开场倒计时和决赛倒计时发送给在线租约持有者，其中轮间留场沿用 `phase=WAITING`，开场倒计时沿用 `phase=PREPARATION`。跨服场景要求 Core 与 Worker 两端均开启 `test.enabled`：Core 在发送 `PREPARE` 时仅为已完成认证且租约有效的参赛 UUID 传递租约到期时间（含 DAILY 速通猎人的 `OBSERVE` 身份），Worker 每次发包前复核本场名册、当前连接和过期时间（租约续期需重新准入）。

客户端 `src/packets.js` 会拒绝超过 32,766 字节、非法 UTF-8 或字段不合规的遥测帧。一旦收到首个有效帧，阶段判断立即以遥测为准（包括同阶段换轮或角色切换），不再被标题、ActionBar 或聊天文本覆盖；文本启发式仅作为无遥测时的兜底。同时注意，客户端遥测证据只能说明显示与阶段流转，不能替代服务端计分、真实转服和世界交还记录。

## 客户端显示验证

Harness 默认自动记录并校验虚拟地图和侧栏协议包，并借助遥测中的阶段与角色区分参赛选手、活动观众和轮间展示。投票阶段的封盘遮罩与减速揭晓则直接从收到的侧栏和 Title 包判定，完整锦标赛套件会在首局前驱动 64 人投票完成全链路核验。如需顺带检查隔离世界目录不存在残留的 `map_*.dat`，只需让协调进程可读该隔离目录。具体配置、报告字段和离线校验方式见 [虚拟地图、侧栏和投票断言](../../harness/protocol-client/README.md#虚拟地图侧栏和投票断言)。

## 协作架构与组件职责

一次完整的自动化测试由四个组件协作完成：

| 组件 | 职责说明 |
| --- | --- |
| Core `TestSessionManager` | 管理 16 队 × 4 席标准测试名册、登记租约、建立临时队伍、启动单局或测试赛程、推进轮次并执行统一清理 |
| Bot Harness | 拉起真实 Minecraft 26.3 协议客户端，处理 AuthMe 登录对话、服务端传送确认、重生、心跳和连接报告 |
| AuthProxy 与 AuthBridge | 根据身份服务的准入结果完成代理侧 UUID 注入、来源 CIDR 校验、AuthMe 同步以及单次连接的登录确认 |
| World Worker | 当 `world-games.bingo.execution-mode` 设为 `REMOTE` 时承担远程 Bingo 执行，另提供独立的 DAILY 速通猎人槽位；接收 Core 冻结的 manifest 并回传到达、结算与释放事件 |

Harness 是通用客户端框架：远程 Bingo 的正式赛与测试会话经由 World Worker 执行，速通猎人的协议探针仅面向日常局，而 BuildMart、RiptideRush、LaserBox 等其他游戏均直接运行在 Core 常规实例之上。

## 会话生命周期与开发者角色

所有测试控制命令都要求执行者具备 `cc.test.automation` 权限（不随 `cc.admin` 自动继承，连控制台也同样校验）。人工操作时先在 `single` 和 `event` 中选择一种模式创建会话，随后登记租约并接入 Bot 完成认证：

```text
/cc game test single start <game> <map> [profile] [difficulty] [remix]
/cc game test event start <event-profile> [difficulty] [remix]
/cc game test lease <signed-token|web>
/cc game test status
/cc game test run
```

- `single` 运行 `GameRunMode.TEST` 单局；`event` 读取 `plugins/ChampionshipsCore/config/test/events/<profile>.yml` 按顺序运行多轮 `GameRunMode.TEST_EVENT`。测试赛程复用游戏的准备、倒计时、玩法、结算和地图恢复流程，但由测试会话独立推进轮次，不占用正式 `ScheduleManager`。
- 等待 `status` 显示 `READY`、已绑定 64 个席位且 16 支临时队伍就绪后执行 `run`。自然结赛并完成场地恢复与远端交还后，会话进入 `COMPLETED` 保留成绩供核对，读完报告后执行 `/cc game test stop --confirm` 完成收尾。

测试会话创建者默认不占用 64 个 Bot 席位。如果在准备阶段需要开发者亲自进场联调或观战，可使用以下命令：

```text
/cc game test join <1-16>
/cc game test leave
/cc game test spectate
/cc game test spectate leave
```

执行 `join` 后，开发者会替换指定队伍的一名 Bot 并撤销其原租约；执行 `leave` 或更换队伍时会归还该席位，随后重新运行 `/cc game test lease web` 只会为当前缺席的 Bot 补签，其余已认证连接不受影响（旧异步签发无法越过席位版本变化）。开赛后名册冻结。`spectate` 走统一 `SpectatorManager`，不占用 64 个参赛席位，保持服务端真实 `GameMode.SPECTATOR` 和完整 Tab 展示。

## 身份与 UUID

Bot 的 UUID 始终由真实登录链路决定，Harness 从不自行编造或提交 UUID。Core 只在租约中记录期望 UUID，登录时再将它与 Paper 实际观察到的 UUID、AuthProxy 资料和 AuthMe 登录确认逐一核对。

1. **cc-web 集成模式（推荐用于真实集成测试）**：协调进程为每个 Bot 生成独立密码，使用 BOT 密钥 `CC_BOT_HMAC_SECRET`（固定客户端 ID 为 `cc-bot`）签名请求 `/api/internal/test/bots/provision` 预配账号并核对返回名册（已有预置账号时可跳过这一步）；Core 执行 `/cc game test lease web`，用 CORE 密钥请求 `/api/internal/test/bots/leases` 获取当前资料 UUID 和签名租约；AuthProxy 将同一资料 UUID 注入代理连接，Paper、AuthBridge 与 Core 均以服务器实际观测值为准。注意 cc-web 的 `CUSTOM_UUID` 是网站账号 UUID，而服务端 `online-mode=false` 仅表示后端通过可信代理接入，绝不能据此误判为离线 UUID。
2. **离线隔离夹具**：仅用于没有部署 cc-web 的临时隔离环境。`npm run lease` 按 `OfflinePlayer:<name>` 算法生成签名租约，但客户端仍然必须通过 AuthMe 登录并由 AuthBridge 向 Core 确认（只有预登录绑定而未过 AuthMe 时，哪怕 `bound=64` 也会停在 `AUTHENTICATING`）。命中有效测试租约的 Bot 走测试身份路径，普通玩家仍按 Core 的 `identity.mode` 校验在线 UUID。

每个进入 Core 的连接都必须完成当次连接的独立确认：`PlayerListener` 只接受本次预登录记录，AuthBridge 在捕获 AuthMe 登录成功事件后的下一 tick 启动准入（超时 2400 tick），临时身份缓存成功且认证记录生效后才恢复比赛。冻结的席位会保留 UUID 和租约，一旦转出 Core 就结束本次登录，从 Worker 回到 Core 后必须完整重走认证链路（详见 [比赛生命周期与重连恢复](../04-development/07-match-lifecycle.md) 与 [三阶段重连](../05-validation/07-bingo-regression.md#三阶段重连)）。AuthProxy 与 AuthBridge 同时校验允许 CIDR、账号状态、封禁与维护状态；租约过期、nonce 重放、会话代次不匹配、UUID 不符或 AuthMe 未确认都会直接终止该连接。

## 常驻 Bot 运行方式

需要让 Bot 像真实选手一样长期保持在线时，使用 Harness 的 `resident` 模式：

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=idle \
CC_TEST_COUNT=64 \
CC_TEST_CLIENTS_PER_PROCESS=8 \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/run.finished \
CC_TEST_REPORT=/tmp/cc-game-test-harness/resident.json \
npm run connect
```

`resident` 模式不设固定时长上限，持续在线直到外部创建 `CC_TEST_STOP_FILE`。`idle` 只验证连接和登录基线；将 `CC_TEST_ACTION` 设为 `game` 并按需指定 `CC_TEST_GAME` 后，Bot 会按服务端当前阶段自动执行移动、视角、投票、物品使用和战斗操作，Core 仍按真实玩家处理队伍、传送、玩法和计分，64 个连接默认由 8 个 Node worker 进程承载。

## 受管命令协议

自动编排进程通过受控内网 RCON 调用 `--json` 控制接口（与 Core 版本保持配套，且只有协调进程持有 RCON 和 Web 管理凭据）。`--json` 接口与人工命令共用权限校验、参数解析和会话管理，不会授予额外权限。

通过 RCON 发送下表命令时省略开头的斜杠；`<id>` 一律使用本次创建回执返回的完整 `sessionId`，不能混用比赛 ID 或历史会话 ID：

| RCON 命令 | 成功回执与下一步 |
| --- | --- |
| `cc game test --json single start bingo area default EASY NONE` | 返回 `action=created` 与 `sessionId`；省略难度与奇遇时采用固定积分默认参数 |
| `cc game test --json event start bingo-return` | 返回 `action=created` 与 `sessionId`；省略可选参数保留 YAML 中每轮各自设置，显式传参则覆盖全部轮次 |
| `cc game test --json observe start [count] [prefix] [start-index]` | 返回 `action=created`（默认 64、`autobot`、0）；仅管理测试连接认证，队伍与开赛由沙箱编排器发普通命令控制 |
| `cc game test --json lease-token <signed-token> <id>` | 返回 `action=lease-token` 与原 ID；逐个登记离线签名租约，观察会话可用此追加观众 |
| `cc game test --json lease web <id>` | 返回 `action=lease` 与原 ID；触发异步向 cc-web 批量签发，需等待全部签发完成后再接入客户端 |
| `cc game test --json status` | 空闲返回 `action=none`，活动返回 `action=status` 与 `session` 对象；清理过程中仍可查到原所有者 |
| `cc game test --json run <id>` | 返回 `action=run` 与原 ID；随后继续轮询状态及本场实际开赛事件 |
| `cc game test --json stop --confirm <id>` | 返回 `action=stop` 与原 ID；持续轮询直到返回 `action=none` 才算清理结束 |

刚创建且尚未签发租约的单局状态回执示例如下（字段名与枚举严格按原样读取，不要求 JSON 属性顺序）：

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

编排器对接该协议时遵循五条约束：

1. **先校验创建回执再预配**：无回复、无权限文本、格式异常、`action=error` 或 `sessionId` 不符均应立即中止报错。如果创建请求超时，服务端可能已经建出会话，应先用 `status` 核对；控制器绝不能接管来源不明的会话，也绝不能靠正则解析中文提示文案来判断成败。
2. **就绪条件明确**：`SINGLE_GAME` 和 `EVENT` 使用 64 人固定名册。`webLeases` 表示当前席位版本通过 cc-web 签发成功的身份数，`leaseFailed` 指示异步签发失败；全 Bot 自动会话需等 `webLeases=64` 再启动客户端。`bound` 统计已绑定 UUID 的席位（含替补开发者），必须同时满足 `state=READY`、`bound=64` 和 `transientTeams=16` 才允许发送 `run`。
3. **区分会话状态与真实开赛**：`eventRound` 为 0 起的轮次索引（单局、未开赛或编排解除时为 `-1`），`standings` 为已有累计成绩的玩家数。`RUNNING` 期间包含代理路由、回厅重认证和世界恢复，跨服场次必须另行核对 `matchId + epoch` 与 `STARTED`。
4. **正常终局与安全收尾**：自动开赛唯一的正常终点是 `COMPLETED`；遇到 `FAILED`、`STOPPING`、`CLOSED`、会话提前消失或 `sessionId` 变化均判失败。读完终局后协调进程创建 stop file，等全部分片交完报告再对原 `sessionId` 发 `stop --confirm`；如果出现 `cleanupFailed`，保留现场排障后只对原 ID 重试停止。
5. **前后端协议成对升级**：调整控制接口字段时，同步修改 `TestSessionControl`、`TestSessionManager`、`src/core-control.js` 及双端单元测试，先升级 Core 再运行配套协调进程，该控制接口独立于 Core 与 Worker 间的远程世界同步协议。

### 沙箱观察会话（OBSERVE）

`OBSERVE` 会话允许按前缀与起始序号配置任意规模名册并追加签名观众。全部成员通过 AuthMe 确认后进入 `READY`（此时 `transientTeams=0`）；追加新观众或有连接断开时会暂时回到 `AUTHENTICATING`，但不影响已经启动的正式比赛继续推进。观察会话不提供 `run` 和自动终局，编排器直接用普通的 `/cc game`、`/cc event`、`/cc finale` 和 `/cc spectate` 命令驱动对局；停止时仅撤销本次租约并释放新增的身份预留，正式队伍与成绩由沙箱独立管理。加速、探针和故障注入用法见 [隔离沙箱观察与故障注入](../../harness/protocol-client/README.md#隔离沙箱观察与故障注入)。

## 运行模式与数据

Core 与 Worker 的 `test.enabled` 默认均为 `false`。显式开启后仅放开测试准入通道，数据库、Redis、世界目录和事件总线依然归属当前部署，因此运行前必须安排空闲资源，涉及破坏性注入的场景一律在独立隔离环境执行。配置时按以下顺序核对：

1. **三域签名密钥与租约派生**：按 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥) 分别配置 AUTH、CORE 和 BOT 三个独立密钥。Core 复用 `leaderboard-sync.base-url` 与 `leaderboard-sync.hmac-secret`（无需开启日常榜单上传），请求身份与服务器 ID 固定为 `cc-core`。cc-web 与 Core 均使用 CORE 密钥对 UTF-8 字符串 `cc-test-lease-v1` 计算 HMAC-SHA256 并取小写十六进制作为租约验签密钥；离线隔离套件通过环境变量 `CC_CORE_HMAC_SECRET` 派生同一密钥（与沙箱 Core 的 `leaderboard-sync.hmac-secret` 一致）。
2. **接入顺序**：Bot 经可信代理接入，手工常驻模式无需开启 RCON。先用 `status` 确认会话空闲，再用 1 个 Bot 跑通认证，确认无误后再扩大到 64 席。正式比赛进行期间不要抢占地图副本或远程 Worker 槽位。
3. **跨服独占与交还**：远程 Bingo 与速通猎人各自通过独立槽位占用一组三维度世界，退场与热换代机制见 [世界重置接入](../../world/world-worker/README.md#世界重置接入)。

## 与正式功能的隔离边界

- **计分与赛程隔离**：`GameExecutionContext` 与 `SettlementPolicy` 严格区分测试写入与正式写入。`TEST` 和 `TEST_EVENT` 复用真实比赛引擎，但所有测试积分均带有测试标记与会话 ID，临时队伍不写正式成员表，正式赛全局编排仍归 `ScheduleManager` 独占，普通玩家、正式赛和日常模式保留各自独立的身份与计分链路。
- **租约强绑定与防重放**：`TestSessionManager` 持有会话 ID、代次、席位、开发者替补与临时队伍；每份租约同时绑定服务器 ID、会话 ID、代次、用户名、期望 UUID、过期时间和单次 nonce，异步签发还额外绑定当前席位版本。停止、重载、卸载或替换会话都会让旧回调立即失效。
- **清理顺序与异常恢复**：自然结赛后保留名册与成绩供读取；收到 `stop --confirm` 或进入失败清理时，按“撤销租约 → 取消编排 → 停止所持比赛 → 等待场地恢复与 Worker `RELEASED` → 移除临时队伍与临时身份”的顺序推进。如果清理失败则保留原所有权等待排障；Core 意外退出后重启时，会依据持久化预留和场次记录核对撤销身份（详见 [Bingo 共享引擎与 Folia Worker 开发准则](../04-development/10-bingo-development.md)）。
- **部署边界**：仅修改文档、测试夹具或 Harness 脚本时，无需向游戏服重新投放插件；只有涉及协议、共享展示或认证组件改动时，才按 [插件升级](../../README.md#插件升级) 更新对应节点。

## 源码位置与扩展入口

| 功能模块 | 源码目录 |
| --- | --- |
| 测试会话、名册与身份 | `core/core-runtime/src/main/java/ink/ziip/championshipscore/core/test/` |
| 测试命令与 JSON 控制 | Core 的 `core/command/game/TestMainCommand`、`TestSessionControl`；Harness 的 `src/core-control.js` |
| 测试赛程预设 | `core/core-runtime/src/main/resources/test/events/` |
| 租约签名与验签 | `shared/common/src/main/java/ink/ziip/championshipscore/auth/`、Core 的 `TestLeaseAdmission` |
| 远程世界准入与交还 | `core/core-games/src/main/java/ink/ziip/championshipscore/games/world/execution/`、`world/world-worker/src/main/java/ink/ziip/championshipscore/worker/` |
| 协议客户端与动作脚本 | `harness/protocol-client/src/` |

为新游戏扩展无人测试时，建议先用 `resident + idle` 验证连接、队伍、传送、旁观和自然退场，再切到 `game + CC_TEST_GAME` 补齐阶段动作、机制反馈和断线恢复。动作脚本只负责发送真实客户端输入，所有规则裁定、胜负与计分始终归 Core 和 Worker。具体动作契约与断线细则见 [无人测试游戏矩阵](02-game-test-matrix.md)，命令语法见 [命令参考](../03-reference/01-commands.md)，身份规范见 [玩家 UUID 契约](../04-development/04-player-uuid-contract.md)，远程世界交还见 [worker 跨服架构](../01-getting-started/02-world-remote-architecture.md)。
