# 无人测试设计

ChampionshipsCore 的无人值守测试使用 Node 24 协议客户端从真实登录入口接入游戏服，并结合服务端权威状态和客户端收到的网络包双向验证。不同测试场景的数据范围和权限边界互不混用：

| 场景 | 身份与编排方式 | 允许范围 |
| --- | --- | --- |
| 隔离 `TEST` / `TEST_EVENT` | 签名租约，标准 16 队 × 4 席临时名册 | 单局或多轮自动化运行、故障注入和隔离计分 |
| 隔离多场回归套件 | 64 个参赛席位 + 4 名外部观众（`OBSERVE` 会话） | 按正式命令驱动全套比赛、实时协议包校验和回厅 |
| 正式 Bot 队伍 | cc-web 管理员确认分队，`bot` 运行 `fleet-supervisor` | 只拉取已确认部署清单，严禁执行测试重置或故障注入 |

正式 Bot 运维入口见 [cc-botctl 使用说明](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor)。

## 结构化遥测

协议客户端位于 `harness/protocol-client`，登录后通过 `minecraft:register` 注册 `cc:test_telemetry` 通道。当 Core 和 Worker 开启 `test.enabled` 时，`TestTelemetryChannel` 会向持有有效租约的在线连接发送 UTF-8 JSON 帧（`src/packets.js` 拒绝超 32,766 字节、非法 UTF-8 或字段不合规的帧）：

| 字段 | 含义与约束 |
| --- | --- |
| `v`、`source` | 协议版本 `1`，来源取 `core`、`world`、`minehunt` 或 `bingo` |
| `game`、`map` | 非空游戏名和地图名 |
| `phase` | `WAITING`、`VOTING`、`PREPARATION`、`COUNTDOWN`、`PROGRESS`、`END` |
| `round`、`role`、`ts` | 1 起轮次号、`PLAYER` 或 `SPECTATOR`、Unix 毫秒时间戳 |
| 可选字段 | `stage`（场地阶段、`SCHEDULE_COUNTDOWN`、`HELD_INTERMISSION`）、`totalRounds`、`timerRemaining`（每 20 tick 采样）、`serverTick`、`movementFrozen`、`ruleIntroduction` |

收到首个有效遥测帧后，客户端以遥测字段为准（不再被标题或动作栏文字覆盖）。Core 在跨服 `PREPARE` 时仅为已认证且租约有效的 UUID 传递租约到期时间，Worker 每次发帧前复核名册、当前连接和过期时间。客户端另自带虚拟地图、侧栏和投票遮罩自动检查，详见 [虚拟地图、侧栏和投票断言](../../harness/protocol-client/README.md#虚拟地图侧栏和投票断言)。

## 协作架构与会话生命周期

一次完整的自动化测试由四部分协同完成：Core `TestSessionManager`（管名册、租约、临时队和轮次）、Bot Harness（真实 Minecraft 26.3 协议连接）、AuthProxy / AuthBridge（代理 UUID 注入、CIDR 校验和 AuthMe 登录确认）以及 World Worker（远程 Bingo 与速通猎人）。

控制命令要求 `cc.test.automation`（控制台同样检查，不随 `cc.admin` 继承）：

```text
/cc game test single start <game> <map> [profile] [difficulty] [remix]
/cc game test event start <event-profile> [difficulty] [remix]
/cc game test lease <signed-token|web>
/cc game test status
/cc game test run
```

`single` 运行 `GameRunMode.TEST`，`event` 读取 `plugins/ChampionshipsCore/config/test/events/<profile>.yml` 顺序运行多轮 `GameRunMode.TEST_EVENT`（不占用正式 `ScheduleManager`）。等 `status` 到达 `READY`（64 席已绑定、16 支临时队就绪）后执行 `run`，自然结束后进入 `COMPLETED` 供核对成绩，最后用 `/cc game test stop --confirm` 清理。

准备阶段开发者可通过 `/cc game test join <1-16>` 替换某队一个 Bot 亲自参测（`/cc game test leave` 归还后重跑 `lease web` 补签缺席 Bot），也可在比赛运行中通过 `/cc game test spectate [leave]` 以统一 `SpectatorManager` 旁观（不占 64 席）。

## 身份与 UUID

Bot 的 UUID 始终由登录链路决定，Harness 从不自报 UUID：

1. **cc-web 集成模式**：协调进程用 BOT 密钥（`CC_BOT_HMAC_SECRET`，固定 ID `cc-bot`）调 `/api/internal/test/bots/provision` 预配账号；Core 用 CORE 密钥调 `/cc game test lease web` 向 `/api/internal/test/bots/leases` 获取当前有效 UUID 和签名租约；AuthProxy 将该 UUID 注入连接，Paper 与 AuthBridge 核对实际登录 UUID、CIDR 和 AuthMe 确认。
2. **离线隔离夹具**：在无 cc-web 的临时环境可用 `npm run lease` 按 `OfflinePlayer:<name>` 生成签名租约（仍须过 AuthMe 与 AuthBridge 确认）。注意后端 `online-mode=false` 仅表示通过可信代理接入，不代表使用了离线 UUID。

每次进 Core 都要完成当次连接的 AuthMe 确认（`PlayerListener` 超时 2400 tick），跨服回厅后再次重走完整认证流程。

## 受管命令协议

自动编排进程通过受控内网 RCON 发送 `--json` 命令（省略斜杠），`<id>` 严格使用创建回执返回的 `sessionId`：

| RCON 命令 | 成功响应与说明 |
| --- | --- |
| `cc game test --json single start bingo area default EASY NONE` | 返回 `action=created` 与 `sessionId` |
| `cc game test --json event start bingo-return` | 返回 `action=created` 与 `sessionId`（可省略难度/奇遇保留 YAML 配置） |
| `cc game test --json observe start [count] [prefix] [start-index]` | 创建观察会话（默认 64、`autobot`、0），只管测试连接认证，开赛由编排器发普通命令 |
| `cc game test --json lease-token <signed-token> <id>` | 逐个登记离线签名租约（观察会话可用此追加观众） |
| `cc game test --json lease web <id>` | 触发异步向 cc-web 批量补签租约，等 `webLeases=64` 后再启动客户端 |
| `cc game test --json status` | 空闲返回 `action=none`，活动返回 `action=status` 与 `session` 状态对象 |
| `cc game test --json run <id>` | 在 `READY`、`bound=64`、`transientTeams=16` 后启动比赛 |
| `cc game test --json stop --confirm <id>` | 撤销租约并清理，轮询至 `action=none` 结束 |

状态响应示例：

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

编排器必须严格核对 `sessionId`、`leaseFailed` 和 `cleanupFailed`，不接管来源不明的会话，也不靠正则解析中文提示文本。`OBSERVE` 会话在全部成员过 AuthMe 后进入 `READY`（`transientTeams=0`），用于驱动 [隔离沙箱观察与多场套件](../../harness/protocol-client/README.md#隔离沙箱观察与故障注入)。

## 运行模式与数据

Core 和 Worker 的 `test.enabled` 默认均为 `false`。开启后测试会话使用当前实例的数据库、Redis 和世界（测试积分通过 `GameExecutionContext` 与 `SettlementPolicy` 打上独立测试标记，临时队伍不写正式成员表，不抢占正式 `ScheduleManager`）。租约验签密钥统一由 CORE 密钥对 `cc-test-lease-v1` 做 HMAC-SHA256 取 64 位小写十六进制派生（隔离离线套件通过 `CC_CORE_HMAC_SECRET` 注入，详见 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥)）。

## 源码位置

| 功能 | 目录 |
| --- | --- |
| 测试会话、名册与身份 | `core/core-runtime/src/main/java/ink/ziip/championshipscore/core/test/` |
| 测试命令与 JSON 控制 | Core `core/command/game/TestMainCommand`、`TestSessionControl`；Harness `src/core-control.js` |
| 测试赛程预设 | `core/core-runtime/src/main/resources/test/events/` |
| 租约签名与验签 | `shared/common/src/main/java/ink/ziip/championshipscore/auth/`、Core `TestLeaseAdmission` |
| 远程世界准入与交还 | `core/core-games/.../games/world/execution/`、`world/world-worker/.../worker/` |
| 协议客户端与动作脚本 | `harness/protocol-client/src/` |

完整游戏动作与断线矩阵见 [无人测试游戏矩阵](02-game-test-matrix.md)，命令语法见 [命令参考](../03-reference/01-commands.md)，身份规范见 [UUID 契约](../04-development/04-player-uuid-contract.md)。
