# Championships 协议客户端

Node 24 客户端使用支持 Minecraft 26.3 的 `@wp2508/minecraft-protocol`，独立于 Bukkit 插件运行。先按目标选入口。所有示例从 `harness/protocol-client` 执行，连接参数由环境注入。

| 环境 | 入口 | 范围 |
| --- | --- | --- |
| 离线 | `npm test`、`npm run test:scenarios` | 阶段、物理、包构造、报告和监督进程回归 |
| 隔离单局 | [固定窗口](#固定窗口连接)或[受管运行](#core-受管运行) | 从一个连接扩至 64 席，验证登录、参赛、恢复和退出 |
| 隔离多场 | [回归套件](#多场回归套件) | 64 参赛席位加 4 名外部观众，按套件配置实际名册 |
| 正式队伍 | [监督进程](#正式赛纯-bot-参赛守护进程competition-supervisor) | 仅使用 cc-web 确认的队伍。禁止测试名册导入、故障注入和成绩重置 |

## 结构化遥测

在 `harness/protocol-client` 使用 Node 24。`src/packets.js` 注册 `cc:test_telemetry` 并校验 UTF-8 JSON。首个有效帧接管阶段判断，后续文字不覆盖遥测。相同阶段也要核对轮次、角色、地图与来源。字段及授权条件见[遥测协议](../../docs/06-unattended-testing/01-game-test-research.md#结构化遥测)。

## 安装

需要 Node.js 22 或更高版本：

```text
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
```

运行客户端回归测试（模拟输入，不连接 Minecraft 服）：

```text
npm test
npm run test:scenarios
```

第一项覆盖客户端与协议处理，第二项按游戏场景检查合成输入。两者都不代表真实服务器验收。验证展示改动时，另在隔离环境核对主题、侧栏、任务和菜单的可见结果。Core 的 [v2 配置](../../docs/03-operations/01-configuration-reference.md) 使用 PascalCase 游戏键，客户端命令使用[游戏指南](../../docs/02-games/01-games.md)第二列。禁止从自定义 MiniMessage 文案反推已有遥测字段，远端场次须区分重载前后的展示快照。

## 固定窗口连接

```text
CC_TEST_HOST=127.0.0.1 \
CC_TEST_PORT=25565 \
CC_TEST_VERSION=26.3 \
CC_TEST_VIEW_DISTANCE=2 \
CC_TEST_COUNT=64 \
CC_TEST_CLIENTS_PER_PROCESS=8 \
CC_TEST_INTERVAL_MS=2200 \
CC_TEST_HOLD_MS=600000 \
CC_TEST_RECONNECT_ATTEMPTS=3 \
CC_TEST_RECONNECT_DELAY_MS=3000 \
CC_TEST_ACTION=idle \
CC_TEST_REPORT=/tmp/cc-game-test-harness/reports/bots.json \
npm run connect
```

`CC_TEST_HOST` 应指向隔离测试代理。`CC_TEST_MODE=window` 会在固定窗口结束；`idle` 只验证连接和基础状态，`look`、`walk` 是协议动作 profile，`bingo-walk` 保留给旧脚本。`game` 通过矩阵 profile 按服务端阶段发送客户端动作。

`CC_TEST_HOST` 与 `CC_TEST_PORT` 指向代理提供给 Harness 的测试监听。应选择能接受普通客户端登录、并把真实来源地址传给后端的监听；如果某个监听要求 PROXY protocol，必须由可信代理补齐来源信息，不能用等价端口直接替代。

常驻 Bot 优先按 `cc:test_telemetry` 切换玩法，未收到有效帧时可根据比赛标题或开赛提示推断。要固定测试某个游戏，可以指定其命令 token。

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=tntrun \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/run.finished \
npm run connect
```

`CC_TEST_GAME` 使用 Core 的命令 token，例如 `bingo`、`tntrun`、`parkourtag`、`riptide` 或 `laserbox`。profile 先识别等待、投票、准备、倒计时、进行和结束，再选择动作；它只产生客户端输入，管理员仍通过 Core 的普通开赛和观战命令控制比赛。

冰霜猎手使用 `CC_TEST_GAME=frosthunter`。和平期在出生点附近走动，收到弓和冰镐后按侧栏的「追猎目标」认队，沿指南针寻路。近身先救队友，再补刀。没有可用的冰镐时继续射箭和避开边界。冻结和出局期间停止操作。每 16 个编号中，余数为 14 的 Bot 每轮尝试一次误射，余数为 15 的 Bot 停在墙内，等收缩的边界越过自己后留在圈外。

霜冻纷争使用 `CC_TEST_GAME=frostbite-conquest`。Bot 按已加载的据点标签寻路，每四名选手分出一名寻找发光补给；通过队服颜色识别冰冻队友，近身普攻救援或使用携带的道具。报告的 `supply-run`、`team-rescue` 和 `team-item` 记录客户端输入，领取、解冻和据点得分可与服务端状态对照。

人机验证可用 `CC_TEST_GAME=iamnotarobot` 指定。在允许修改方块的测试窗口内，bot 领到工地刻刀后会按白块形状削除对应灰块。遇到从地面够不到的方块，会沿灰块叉车正面的楼梯上车顶挖掘。

`CC_TEST_CLIENTS_PER_PROCESS` 默认为 8。64 个连接由 8 个 Node worker 承载，协调进程汇总精确名册、退出码、重连、传送确认、死亡/重生、keep-alive 和事件循环延迟。任何 worker 缺少报告、Bot 名称重复/遗漏、提前断线或结束时不在世界中，汇总报告都会返回非零退出码。

烫手鳕鱼 Bot 用第五格判断自己是否持鱼。逃跑时参考 26.3 村民的 `SetWalkTargetAwayFrom` 和 `LandRandomPos`，在远离持鱼者的方向挑选多个落脚点，优先选能走到、也能拉开与最近持鱼者距离的地点。抵达后，只要客户端仍能追踪持鱼者，就继续选择下一段路线。逃跑途中可以顺路捡道具。持鱼后参考僵尸的 `MeleeAttackGoal`，持续追同一名选手，目标明显移动或路线受阻时再寻路。它也可能打中替身。

地面寻路根据已加载方块的碰撞形状规划路线，区分平地、半砖、楼梯、需起跳的高差和有落脚点的一格缺口。两格道具装满时会跳过地上的道具。报告中的 `fish-pickup`、`fish-pass`、`fish-hit-decoy`、`fish-tool-*` 和 `fish-cast-*` 记录客户端已发送的操作。

## cc-web Bot 账号

正式监督进程和 cc-web 测试客户端共用 BOT 域的 `CC_BOT_HMAC_SECRET`。运行前向协调进程注入至少 32 个 UTF-8 字节的随机密钥，固定客户端 ID 为 `cc-bot`。AUTH 和 CORE 密钥由对应服务持有，见[签名密钥](../../docs/03-operations/01-configuration-reference.md#签名密钥)。

以下示例假设已向协调进程注入 BOT 密钥。

```text
CC_TEST_IDENTITY_MODE=cc-web \
CC_TEST_WEB_BASE_URL=https://<cc-web-host> \
CC_TEST_BOT_ALLOWED_CIDRS=10.20.0.0/16 \
CC_TEST_BOT_PERSISTENT=true \
npm run connect
```

协调进程为每个账号生成独立密码，用 BOT 密钥签名后提交给 `/api/internal/test/bots/provision`，核对返回名册。它不生成、不提交 UUID，也不接受 UUID 环境变量。Core 创建 session 后执行 `/cc game test lease web`，Core 用 CORE 密钥从 cc-web 获取 profile UUID 和签名 lease，自动派生验证密钥。

`CC_TEST_BOT_ALLOWED_CIDRS` 应与代理和 AuthBridge 的实际网络一致。cc-web 为每个 Bot 返回的 CIDR 会参与准入检查，账号被停用、撤销或没有有效 CIDR 时，Proxy、Bridge、Yggdrasil 和 Core 都停止接受该 Bot。

Provision 接口成功后默认等待 `CC_TEST_WEB_PROVISION_SETTLE_MS=15000` 毫秒，让身份服务、AuthMe 和 Bridge 消费新的密码；调用方已确认同步完成时可设为 `0`。Bridge 按轮询周期消费 outbox，过短的 settle 会让首次登录在 provision 尚未 ACK 时被拒绝。

`CC_TEST_WEB_DISABLE_ON_FINISH` 默认关闭，持久账号保留到下一次测试。显式启用时由协调进程统一调用 `/api/internal/test/bots/disable`。受管运行仅在已创建本次会话、能确认当前仍是原会话或已无会话时执行。该选项也会停用预置账号，使用前核对账号归属。

方块挖掘/放置动作默认关闭；`CC_TEST_ALLOW_WORLD_MUTATION=true` 允许固定窗口或 Core 自动会话。手动 resident 仅在同时配置 `CC_TEST_FEAST_MENU` 和 `CC_TEST_ACTION=game` 时可开启，权限仅限合成盛宴进行阶段。

`npm run lease` 只用于没有 cc-web 的离线隔离夹具：它按 `OfflinePlayer:<用户名>` 计算签名 UUID。生产或 cc-web 集成测试使用 `lease web`，由身份服务提供当前 UUID。

## 比赛常驻 Bot

空岛乱斗 `skywars` 和空岛纷争 `skyblockle` 有各自的场景和游戏标题，复用资源收集与战斗行为。原生验收时分别检查短局连续缩圈、长局分段缩圈和乐魂。

让 Bot 作为正常比赛玩家保持在线时使用 resident 模式：

```text
CC_TEST_MODE=resident \
CC_TEST_ACTION=idle \
CC_TEST_COUNT=64 \
CC_TEST_CLIENTS_PER_PROCESS=8 \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/run.finished \
CC_TEST_REPORT=/tmp/cc-game-test-harness/reports/resident.json \
npm run connect
```

resident 使用无限等待窗口，直到外部创建 stop file。文件必须是本次运行唯一、启动时不存在的绝对路径。服务端 probe 确认比赛阶段和在线人数后创建它；各进程在断开连接前采集状态，退出前写出报告。`windowEndReason=control-file` 表示 Harness 由该文件结束。

resident 默认使用 `game`。省略 `CC_TEST_GAME` 时自动识别比赛，指定后锁定该玩法。显式设置 `CC_TEST_ACTION=idle` 可单测登录和连接。Core 仍把 Bot 当作真实玩家处理队伍、传送、玩法、计分、死亡和重生。客户端处理服务端位置、`teleport_confirm`、客户端 `tick_end`、configuration 变更和 keep-alive；收到死亡后发送一次重生请求，等待新的世界位置再恢复连接状态。报告还包含阶段转换、机制动作、计分板快照和注入断线结果，并保留受限的实体、方块、窗口/物品和阶段消息样本，便于把客户端输入与服务端观察分开核对。

阶段以服务端的开赛、倒计时和结算消息为准。跨服传送、死亡和重生只更新客户端世界状态。收到传送坐标及目的地区块后才确认客户端就绪。同一世界内的位置校正会更新落脚点，已加载区块里的行动时钟继续运行。各玩法以 20 Hz 从按键、服务端移动速度、区块和碰撞计算步伐。方向键、冲刺和视角变化按客户端 tick 同步。烫手鳕鱼的实体点击在瞄准后的下一 tick 核对准星、距离、地形遮挡和当前道具。近战攻击会同时挥手。

CI 可以使用 `CC_TEST_DISCONNECT_PHASE=PROGRESS` 注入一次掉线；需要覆盖多个阶段时使用逗号分隔的 `CC_TEST_DISCONNECT_PHASES=PREPARATION,PROGRESS,END`。`CC_TEST_EXPECT_PHASES`、`CC_TEST_EXPECT_MECHANISMS`、`CC_TEST_EXPECT_ACTIONS`、`CC_TEST_EXPECT_SCORE_OBJECTIVE` 和 `CC_TEST_EXPECT_RECONNECTS` 可以把报告证据变成失败条件。

### 合成盛宴整厨

`CC_TEST_FEAST_MENU` 按逗号分隔填入地图的 `map.yml` 和 `order-pool.yml`。同时设置 `CC_TEST_ALLOW_WORLD_MUTATION=true` 时，Bot 会取料、开采、合成、烧炼、切石、接单、上菜和交外卖。没有菜单时只接单。`CC_TEST_FEAST_PRACTICE` 列出上菜前各做一次的物品，用于检查新订单。逐条经过写在每个客户端的 `feastLog`，其中 `setback` 是没做成的步骤，`unknown-dish` 是菜单里找不到的菜名。

### 运行中发指令

`CC_TEST_COMMAND_FILE` 指定一个文件，逐行追加 `<Bot 名> <指令>`，由该 Bot 在游戏内执行，指令不带斜杠。聊天、标题和厨房事件写入同名 `.log`。它只支持单进程，权限由服务器判断。需要管理指令时，请服主授予有时限的权限，结束后收回。

## 身份、UUID 与报告

Bot 的 UUID 由 AuthProxy、BungeeCord、Paper 和身份平台提供。Core lease 只保存期望值，用于与 Paper 实际观察值和 AuthMe 登录结果核对。Harness 报告会记录服务器 UUID、登录状态、世界位置、传送确认、死亡/重生包和断线原因。

退出码为 0 代表每个 Bot 完成协议登录，结束时仍在线、世界就绪且存活，并通过本次启用的断言。退出码 1 表示客户端或报告未达标，2 表示配置、授权、控制、清理或程序错误。控制失败可能没有汇总报告，先看协调进程错误和 Core 的会话状态。AuthMe dialog 提交次数只表示客户端发出了提交；是否准入由 AuthMe、AuthProxy、AuthBridge 和 Core 的服务器状态共同决定。

## 准备测试环境

本地编排器先确认 MariaDB、Redis、Core、Worker 和代理健康，再启动 Harness。Paper 与依赖服务应在同一 Docker network 中运行；使用宿主端口时，从实际 Paper network namespace 检查可达性。首次使用可先用 1、4、8 个 Bot 检查 AuthMe 注册或预注册账号，再提升到 64 个。

每次运行使用独立的报告目录和 stop file；生产调试模式还必须提前确认测试写入、Bot 身份和正式赛程资源安排。结束后保留报告和服务端日志，确认 Core `status` 已回到无活动会话，再清理临时环境。Harness 不删除 Core reservation 或 Worker release journal，也不修改认证门禁。

动作 profile 的职责说明见 [`src/profiles/README.md`](src/profiles/README.md)，Core 会话和命令见 [无人测试设计](../../docs/06-unattended-testing/01-game-test-research.md) 与 [命令参考](../../docs/03-reference/01-commands.md)。

## Core 受管运行

默认手工控制。自动运行由协调进程通过内部 RCON 执行[受管命令协议](../../docs/06-unattended-testing/01-game-test-research.md#受管命令协议)。使用配套的 Core 和 Harness，先检查 `cc.test.automation`、两端 `test.enabled`、64 个账号的准入、代理与后端容量。用隔离实例准备[双轮 Bingo 配置](../../docs/05-validation/07-bingo-regression.md#受管测试会话)。RCON 端口只允许受控内网访问。

在安全环境注入 `CC_TEST_CORE_RCON_HOST`、`CC_TEST_CORE_RCON_PASSWORD` 和上面的 Web 参数。按需更改 `CC_TEST_CORE_RCON_PORT`，默认 25575。下例假设代理监听本机 25565，使用 50 秒短回合。运行目录应只对本次操作者开放。不要把凭据放入仓库、示例命令或报告。

```bash
run_dir="$(mktemp -d /tmp/world-run.XXXXXXXX)" || exit 1
CC_TEST_HOST=127.0.0.1 \
CC_TEST_PORT=25565 \
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=bingo \
CC_TEST_IDENTITY_MODE=cc-web \
CC_TEST_COUNT=64 \
CC_TEST_CLIENTS_PER_PROCESS=8 \
CC_TEST_CORE_AUTO_SESSION=true \
CC_TEST_CORE_SESSION_MODE=event \
CC_TEST_CORE_EVENT_PROFILE=bingo-return \
CC_TEST_CORE_TIMEOUT_MS=600000 \
CC_TEST_STOP_FILE="$run_dir/finished" \
CC_TEST_REPORT="$run_dir/report.json" \
npm run connect
```

- `CC_TEST_STOP_FILE` 必须是此前不存在的绝对路径。每次运行使用独立目录。`CC_TEST_CORE_STATUS_INTERVAL_MS` 默认 1000，单次 `CC_TEST_CORE_RCON_TIMEOUT_MS` 默认 10000。`CC_TEST_CORE_TIMEOUT_MS` 默认 180000，各次等待分别计时。按整场赛程的最长等待设上限，包含分批登录、倒计时、全部回合、回厅重认证、重建世界和交还。双轮长局应相应延长。
- 单局使用 `CC_TEST_CORE_SESSION_MODE=single`、`CC_TEST_CORE_GAME=bingo` 和 `CC_TEST_CORE_MAP=area`，`CC_TEST_CORE_PROFILE` 默认 `idle`。需要时指定 `CC_TEST_CORE_DIFFICULTY` 和 `CC_TEST_CORE_REMIX`，传变奏时必须同时传难度。客户端的 `CC_TEST_ACTION` 独立选择 `idle` 或 `game`。
- 固定名册为 `autobot00` 至 `autobot63`。协调进程确认创建回执后才预配账号。已有账号可注入 `CC_TEST_BOT_CREDENTIALS`，值为按精确用户名索引、每项含非空 `password` 的 JSON 对象。预置时跳过 provision，Core 仍向身份服务签发租约。确认本次 `webLeases=64` 后才启动连接。分片通过 IPC 只收取分配给自己的密码和客户端配置，无法执行 Core 控制、账号预配或停用。
- `CC_TEST_CORE_AUTO_RUN` 和 `CC_TEST_CORE_AUTO_STOP` 默认都为 `true`。会话 `READY`、已绑定 64 人、临时队伍 16 支后执行 `run`。等 `COMPLETED` 写入停止文件，收齐客户端报告并等待子进程退出，再对原会话执行 `stop --confirm` 并确认 `NONE`。关闭自动运行时由操作员开赛并创建停止文件。关闭自动停止时由操作员负责清场。遇到会话替换立即停止控制，先核实当前归属。
- 报告含账号身份与服务端样本。按需留存脱敏汇总后，清理本次 `CC_TEST_REPORT`、`workerReports` 指向的分片目录和临时凭据。协调进程也会把报告写到标准输出，按同等敏感级别处理日志。

## 隔离沙箱观察与故障注入

只在隔离沙箱打开加速和故障注入。协调进程需要沙箱 RCON 地址与密码。离线自动会话还需注入与 Core 匹配的 `CC_CORE_HMAC_SECRET`（至少 32 个 UTF-8 字节）。租约默认 3600 秒，可设置 `CC_TEST_LEASE_TTL`，上限 86400 秒。保留 AuthMe 和 AuthBridge 登录确认。离线单局和测试赛程仍使用固定 64 人名册。

```bash
run_dir="$(mktemp -d /tmp/cc-observe.XXXXXXXX)" || exit 1
CC_TEST_MODE=resident CC_TEST_ACTION=game CC_TEST_COUNT=48 \
CC_TEST_IDENTITY_MODE=offline CC_TEST_CORE_AUTO_SESSION=true \
CC_TEST_CORE_SESSION_MODE=observe CC_TEST_TICK_GOVERNOR=true \
CC_TEST_VERIFY_UX_PROBES=true CC_TEST_SPECTATOR_PROBE=true \
CC_TEST_STOP_FILE="$run_dir/finished" CC_TEST_REPORT="$run_dir/report.json" \
npm run connect
```

观察会话采用 `CC_TEST_COUNT`、`CC_TEST_PREFIX`、`CC_TEST_START_INDEX`。cc-web 保留 0 至 63 的槽位限制。需要额外观众时，由编排器在原会话通过 [lease-token](../../docs/06-unattended-testing/01-game-test-research.md#受管命令协议) 注册，例如 `specbot00` 至 `specbot07`，再启动独立的 `CC_TEST_CORE_AUTO_SESSION=false`、`CC_TEST_ACTION=spectator-probe` 客户端组。只让一个协调进程调速。用正常命令组队、开赛和观战。待比赛、重连和计分观察完成后由编排器创建停止文件，协调进程按 `CC_TEST_CORE_AUTO_STOP` 清理原会话。

- 调速器每 5 秒采样 CPU、负载和 Paper 的 `mspt`，也可用 Core 遥测估算实际 TPS。`CC_TEST_TPS_LADDER` 默认 `20,40,60,80,100`，由 `CC_TEST_MIN_TPS`、`CC_TEST_MAX_TPS` 限定，固定基线可设上限 20。退出时请求恢复 20 TPS。客户端自动跟踪服务器速率、冻结和步进。
- `CC_TEST_VERIFY_UX_PROBES=true` 开启移动挑战和报告断言。轮间重复传送、短时间连续回拉、无障碍移动锁死、倒计时逃逸、计时漂移和第二轮起准备加倒计时不足 15 秒都会产生错误。每人保留最近 128 次传送和 512 个计时样本。计时以服务器 tick 为准，Boss 栏单独记录。
- `CC_TEST_SPECTATOR_PROBE=true` 让被淘汰者在收到旁观身份后尝试交互。复核 `spectatorProbeStats`、角色和成绩，服务端是否实际取消交互还需结合比赛记录判断。
- `CC_TEST_DISCONNECT_PHASES`、`CC_TEST_VOID_PHASES`、`CC_TEST_DEATH_PHASES` 使用逗号分隔的 `SCHEDULE_COUNTDOWN,PREPARATION,COUNTDOWN,PROGRESS,HELD_INTERMISSION,END` 子集。断线默认覆盖所有人，`CC_TEST_DISCONNECT_BOT_LIMIT=4` 限为全局名册前四人。后两种故障由协调进程执行，`CC_TEST_CHAOS_BOT_LIMIT` 默认 1。报告在 `chaosEvents` 中记录注入。分别安排故障阶段，避免同一人断线期间错过下一个触发点。

## 断言与复核

`npm run test:scenarios` 按 [matrix.js](src/matrix.js) 对每个游戏执行合成包回归，覆盖阶段切换、动作、重连、计分板和结束。真实环境另核对服务端机制、数据与资源回收。

1. 先逐分片检查进程退出、名册与每个客户端最终状态。单进程和多进程都从逐人记录汇总证据，`CC_TEST_EXPECT_*` 在全场级别执行一次。不同分片可以分别贡献动作与反馈。
2. 受管 `game` 且固定游戏时自动要求 `WAITING,PROGRESS,END`、`mechanism`、`signatureActions`、`serverEvidence` 和至少一个计分板包。显式值分别覆盖相应默认值。手工窗口自行设置 `CC_TEST_EXPECT_PHASES`，固定游戏并要求 `PROGRESS` 时默认检查机制与特征动作。手工窗口要检查服务端反馈须另设 `CC_TEST_EXPECT_SERVER_EVIDENCE`。
3. 要求 `PROGRESS` 时该阶段内相应计数必须大于零。Bingo 核对 `task-progress`、`move-ground,use-item,entity-interact` 和 `item,scoreboard`。可分别指定 `CC_TEST_EXPECT_MECHANISMS`、`CC_TEST_EXPECT_ACTIONS` 与 `CC_TEST_EXPECT_SERVER_EVIDENCE`。有游戏矩阵且要求 `END` 时必须在该阶段收到实际 `scoreboard_score` 记录。`CC_TEST_EXPECT_SCORE_PACKETS` 另设全场包数下限，`CC_TEST_EXPECT_SCORE_OBJECTIVE` 指定要出现的目标。
4. `CC_TEST_EXPECT_RECONNECT_PHASES` 要求每个目标阶段都有重连记录，并逐条核对前后 UUID 和世界恢复。受管固定玩法会从故障注入阶段补齐默认重连阶段及次数。`injectedDisconnects` 在实际触发断开时才增加，`reconnects` 在实际发起新连接时才增加。窗口到期后取消等待中的尝试，旧连接和过期阶段的定时操作不会重放。参见[三阶段重连](../../docs/05-validation/07-bingo-regression.md#三阶段重连)。客户端总断言通过后，另按人和轮次核对 `phaseTransitions`、`scoreHistory`、`uuidHistory`、`playLogins` 和重认证。计分板更新只能证明显示链路，实际完成、入账和交还见 [Bingo 回归](../../docs/05-validation/07-bingo-regression.md)。

## 多场回归套件

套件只用于专用隔离服。运行前关闭对外同步，准备可丢弃的地图、全新赛事数据库和 68 个已获准登录的离线测试身份。脚本申请签名 OBSERVE 租约，执行 `cc team test --confirm`，前 64 人组成 16 队，末四人保留给观众。它会实际修改队伍、调节 tick rate、发送游戏指令和写入比赛结果。`championship` 还会清空本届积分、撤销、重赛、导出。结束租约不会撤销正式队籍或成绩，下一次运行应从干净的隔离快照开始。

### 一次性准备

在仓库根目录用项目 JDK 和 Node 24 构建测试观察器。Maven 只在测试源码中编译它，生产插件不包含该类。

```bash
mvn -pl core/core-plugin -am test-compile
cd harness/protocol-client
npm ci
npm run observer -- /tmp/SuiteObserver.jar
```

把该 JAR 放到隔离 Paper 26.3 的 plugins 目录，与配套 Core 一起用 JVM 参数 `-Dcc.test.suite=true` 启动。开启 Core 的 `test.enabled`、受控 RCON 和签名租约，保留 AuthMe 登录与 AuthBridge 测试确认链路。观察器只接受控制台命令，操作对象须有有效测试租约。它依赖 Paper 26.3 的实体实现，不能装到生产服或 Folia。测试使用 `world` 大厅、本地 Bingo 的 `bingo` 世界、默认旁观栏与菜单、`strict-spectator-rule: true`。满编套件准备八个 BattleBox、ParkourTag 和 LaserBox 副本，十六条人机验证赛道、十六间餐厅和十六个 BuildMart 基地。远端 Bingo 和 DAILY 速通猎人均须等全员回厅并由观察器确认对应 Worker 槽已交还。配置 TNTRun、TGTTOS、BattleBox 的正式轮换以便各跑至少三轮。沙盒分别使用三次 trial、trial_1 / trial_2 / trial_3 和三次 test_court。

在调用环境注入 `CC_TEST_PASSWORD`、`CC_TEST_CORE_RCON_PASSWORD` 和 `CC_CORE_HMAC_SECRET`。离线签发使用隔离 Core 的 `leaderboard-sync.hmac-secret`，以 `cc-test-lease-v1` 派生租约密钥，服务器名固定为 `cc-core`。只向协调进程提供 RCON 和离线签名凭据，禁止将密钥写入命令行。可通过 `CC_TEST_HOST`、`CC_TEST_PORT`、`CC_TEST_CORE_RCON_HOST`、`CC_TEST_CORE_RCON_PORT` 设置地址。

### 一条命令运行

从 `harness/protocol-client` 执行。去掉可选的数据库参数即可针对无本地数据库访问权的预发布服运行。

```bash
npm run suite -- --suite=spectator --host=127.0.0.1 --port=35565 --rcon-host=127.0.0.1 --rcon-port=35575 --report-dir="$(mktemp -d /tmp/cc-spec.XXXXXXXX)" --sqlite-db=./sandbox/core/plugins/ChampionshipsCore/state/championships.db
```

| 快捷命令 | 内容 |
| --- | --- |
| `npm run suite:four-teams` | 四队 16 人投票、三轮双场、全部多队游戏、三项前二决赛和 16 人 DAILY 速通猎人 |
| `npm run suite:eight-teams` | 八队 32 人投票、七轮四场、八赛道与八餐厅、故障抽查、决赛和 16 人 DAILY 速通猎人 |
| `npm run suite:sixteen-teams` | 十六队 64 人投票、三项配对各十五轮八场、全部多队游戏（空岛乱斗默认 `sample_large`）、三项前二决赛和 16 人 DAILY 速通猎人 |
| `npm run suite:extreme-rosters` | 五队轮空、五队与八队非满员阵容、单人对三人决赛、2、3、5、7 人 DAILY 速通猎人 |
| `npm run suite:ux` | TNTRun、TGTTOS 轮间移动、单次到达、第二轮起 17 秒倒计时与客户端异常 |
| `npm run suite:all-games` | 默认 21 项开赛到结算及 DAILY 速通猎人，指定冰霜猎手地图后共 23 项，原速 20 TPS 和自适应加速两遍。另跑 12 队和 10 支人数按 2、3、4、1 循环的队伍 |
| `npm run suite:faults` | 按遥测阶段注入断线、虚空和死亡，核对同轮或次轮落点、道具、动作、连续位移和战斗计分 |
| `npm run suite:championship` | 封盘与揭晓、六项正式赛、第二项撤销并重赛、榜单、导出和决赛 |
| `npm run suite:spectator` | 旁观命令、GUI、掉线重连、换场、物理干扰、三类跨轮跟随与严格模式决赛 |

快捷命令后同样可追加 `-- --port=35565 --rcon-port=35575` 等参数。`npm run suite:spectator -- --dry-run` 只打印计划，不连接、不写报告。`--only=game-battlebox,event-tntrun` 按原有顺序选择子集，完整锦标赛禁止截断。`--maps=/path/maps.json` 用游戏命令名覆盖单局地图，例如 `{"battlebox":"test_court"}`。正式赛遵循服务端 formal-maps。`--sqlite-db` 只读查询有效积分，配合 `--export-dir` 比对本次新导出的 JSON 逐项得分与总分。不要把密钥写入地图文件。

冰霜猎手尚无默认发布图。`all-games`、`faults`、四队、八队、十六队及极端名册套件仅在 `--maps` 文件提供 `{"frosthunter":"已发布地图名"}` 时加入该单局。可用 `npm run suite:all-games -- --maps=/path/maps.json --only=game-frosthunter --dry-run` 离线核对两种速率的计划。

每次使用新报告目录。查看 `results.json` 的阶段、断言、错误、逐 tick 计数和 TPS 记录，`events.jsonl` 的协调指令、遥测和快照，以及 `clients.json` 的 68 份客户端报告。`finished` 只是结束信号。以运行退出码和断言为准。失败后先核对 `cc game test --json status`、比赛和 tick rate，再复原隔离快照。观察器的 `genericProtection` 记录 Bukkit 在换维度时的临时保护，`dirtyLobby` 单独记录永久无敌、错误模式、飞行、碰撞或世界异常。客户端模式来自协议包，按包更新，服务端身份与模式按 tick 统计。

### 虚拟地图、侧栏和投票断言

单进程与分片客户端自动记录每个连接收到的显示内容，重连时清空旧实体和计分板缓存，保留累计证据。检查结果随客户端报告写入，套件还在每场的 `results.json` 中记录 `protocol` 增量。下列检查独立于移动和计时开关 `CC_TEST_VERIFY_UX_PROBES`。

- `players[].virtualMaps` 按 ID 汇总 128×128 全帧、局部更新、仅游标更新、像素字节和图标数。滑块用 1100000 至 1101023，租赁通道用 1200000 至 1999999。越界 ID、矩形越界、长度错误及发光物品展示框的无效地图组件会导致失败。背包中不含地图组件的菜单图标单独计数。合并分片后检查引用和增量是否有对应全帧。指定游戏并要求 PROGRESS 时，人机验证、宾果、匹配赛建、冰霜猎手和霜冻纷争必须收到各自通道的全帧。套件逐场检查。要覆盖展示框元数据，需让客户端进入滑块房间并确认 `frames` 大于零。
- 本地协调进程可设置 `CC_TEST_WORLD_ROOT=/path/to/isolated/worlds`。结束时递归只读检查该目录下的 `map_*.dat`，不跟随子目录符号链接，发现文件即失败。未提供目录时只核对协议证据。
- `players[].hud` 从显示目标、分数、重置和队伍包重建实际侧栏，合并 35 毫秒内的刷新。玩家和观众均检查最多 15 行、未展开的花括号和旧颜色码。PROGRESS 观众的指标值还须避免空白占位“无”和“—”。每场要求参赛者侧栏，旁观套件另要求观众侧栏。ActionBar 用 `│` 分隔两个非空槽，记录 `dual` 和 `lastDual`。
- `suite:championship` 重置后先在原速执行一次正式投票。使用默认中文 `boards.voting`，确保 TNT 飞跃、斗战方框、匹配赛建、跑酷追击有可投地图，投票预留至少 6 秒公开期和非零封盘期，总时长不超过 120 秒。64 个席位分别投 30、20、10、4 票，68 个客户端均须看到 64/64、四行票数、封盘问号、八次减速揭晓、TNT飞跃胜出和大厅恢复。检查 Title 的停留 tick、各客户端到达时间的中位数及投票期间的双槽提示。其他运行收到正式投票后也会检查遮罩和 Title 序列，采样窗口需覆盖完整投票。

执行 `npm test` 和 `npm run test:scenarios` 可离线验证探针及 23 项游戏的模拟场景。通过 `npm run suite -- --suite=extreme-rosters --dry-run` 检查计划。用 `--only=daily-minehunt` 单独选择速通猎人。四队、八队和十六队套件的王牌竞速、龙蛋狂欢、TNT 飞跃、空岛纷争和空岛乱斗使用原生 20 TPS。队伍规模套件的正式场次使用计划中指定的地图，按需要传入 `--maps`。前三项配对及王牌竞速、霜冻纷争和 TNT 飞跃组成六项正式计分，其他多队游戏用手动局。总榜第二、三名同分时，隔离套件按已发布榜单顺序明确指定前两队，并把榜单和所选队伍写入 `tieBreak`。正式服仍由裁判裁决。

三组队伍规模套件先用 `cc team test --confirm` 建立基线，再按实际队数和队员删减登记。每队保留前几个座位，空位连接在大厅待命，64 至 67 号为四名外部观众。脚本逐次读取 `ccprobe teams` 核实正式名册，退出时重新导入 16 支四人队。**导入会清空隔离服赛事积分**，请保留套件报告。断开 RCON 或强制结束进程后需另行确认名册。建议使用全新报告目录，禁止在生产服运行。

新套件的 Bingo 与速通猎人使用代理及 worker，开启两端测试开关和有效租约。速通猎人需启用 DAILY 队列，脚本会临时切换大厅模式并在结束时恢复。原旁观套件的本地 Bingo 场景仍用本地环境。人机验证观察器通过传送、带本局标识的材料、滑轨对齐输入与拼合完成回调推进关卡。去到另一边使用真实抵达入口检查默认奖励和重复抵达。合成盛宴如需完整制作操作，请设置 `CC_TEST_ALLOW_WORLD_MUTATION=true`。用 `CC_TEST_FEAST_MENU` 指定以逗号分隔的菜单路径，例如已发布庄园的 `map.yml` 与共用 `order-pool.yml`，缺省读取仓库内置地图和订单池。

速通猎人等全部席位收到 Worker 进行中遥测后，等待猎人解冻并检查移动、指南针使用、追踪和侧栏增量。隔离服建议把 `hunter-freeze-seconds` 设为 5。猎人通过 `cc play leave` 弃权，剩余玩家经正常结算返回大厅。两次远程 Bingo 之间如果执行端明确拒绝准入，套件会等待上一代释放并在 90 秒内重试。

故障套件先让客户端确认已记录故障前状态，再执行虚空传送或死亡。躲避箭断线重连后使用裁判恢复命令。龙蛋狂欢计时结束且平分时会继续比赛，套件会在进行中给一名在场决赛选手授予原版击杀末影龙进度，验证进度监听与结算。该场景不验证机器人独立击杀末影龙。

## 正式赛纯 Bot 参赛守护进程（Competition Supervisor）

### 报名与职责

赛事管理员在 cc-web 完成报名、席位确认和纯 Bot 分队。`bot` 上通过 `npm run bot:supervisor` 启动 `fleet-supervisor`，按已确认分队创建工作进程。满编 16 支四人队共 64 席。正式进程不能代替管理员增删报名，也不使用测试 lease 或测试控制命令。

监督进程只读取 `CC_BOT_HMAC_SECRET`，身份固定为 `cc-bot`。Compose 默认访问 `http://cc-web:3000`。用 `CC_BOT_WEB_BASE_URL` 指定其他地址。跨主机使用 HTTPS。直接运行时，受信任内网 HTTP 需显式设置 `CC_BOT_WEB_ALLOW_INSECURE_HTTP=true`。运行接口统一使用 `/api/internal/bot-runtime/` 下的 `manifest`、`credentials`、`outbox-status`、`deactivate` 和 `heartbeat`。

### 主机部署

从仓库根使用 [tools/cc-bot](../../tools/cc-bot)。默认源码为 `harness/protocol-client`，可用 `--source DIR` 覆盖。生产目录须通过 `--production DIR`（或环境变量 `CC_BOT_PRODUCTION_DIR`）显式指定，并提前准备权限为 0600 的 `.env`（包含至少 32 个 UTF-8 字节的 `CC_BOT_HMAC_SECRET`）。

```bash
tools/cc-bot check
tools/cc-bot deploy --production <目录> --adopt
tools/cc-bot status --production <目录>
tools/cc-bot logs --production <目录> --no-follow
```

默认命令 `deploy` 运行镜像测试、同步源码、验证 Compose、构建并等待健康检查。刚通过检查时可用 `--skip-checks`。首次接管同名且内容不同的文件才需要 `--adopt`。之后按 `.cc-bot-source-manifest.json` 核对变更，冲突时停止。同步保留本地环境、报告、依赖、Git 目录和 `release.json`。日志默认跟随最近 100 行。排空后用 `tools/cc-bot stop --production <目录>` 下线，`tools/cc-bot debug-clean` 仅清理带调试标签的容器。

### 本地操作

从部署的客户端目录运行 `bin/cc-botctl`。除预检外，命令通过本机控制套接字作用于监督进程。

| 命令 | 何时使用 | 核对结果 |
| --- | --- | --- |
| `bin/cc-botctl preflight --strict` | 启动前核对配置，可选 `--network` 与 `--squads=16` | 预检通过，分队规模符合计划 |
| `bin/cc-botctl status` | 只读查看 | 队伍状态、当前比赛、连接与休眠情况 |
| `bin/cc-botctl reconcile` | 名单发生变化 | 拉取确认结果，按队核对差异 |
| `bin/cc-botctl hibernate --auto` | 评估决赛闲置队伍 | 仅符合条件的队伍进入 `HIBERNATED` |
| `bin/cc-botctl hibernate <队伍键>` / `bin/cc-botctl wake <队伍键>` | 明确队伍的局间资源调度 | 检查队伍键，保护活动比赛。手工命令省略目标会扩大范围 |
| `bin/cc-botctl drain` / `bin/cc-botctl stop` | 排空或停止 | 核对分批离服、工作进程退出、临时凭据停用和最后心跳 |

### 运行和回收

- 监督进程拉取名单、申请临时凭据、检查同步进度，再经代理连接。凭据仅保存在内存。按队跟踪大厅、比赛、转服、重连和退场。`HIBERNATED` 释放闲置队伍的工作进程。决赛非参赛队可自动休眠，其他队伍进入非决赛活动或明确唤醒时恢复。逐队核对状态，不能假定所有轮间都会自动休眠。
- 正式 HUD 通过 `cc:bot_state` 发送给已核验身份。`VulcanBotExemptionBridge` 和外部 `CCAntiCheat` 只信任服务端验证的 Bot。旁观冲刺兼容性单独联调，禁止按用户名或客户端宣称授予豁免。
- 20 Hz 确定性物理。登录完成且服务端传送已确认才能移动，换世界或重连重新等待。双座载具仅驾驶席拥有控制权。选票按窗口 ID 和 `window.revision` 去重。有真人队时正式 Bot 弃权，全 Bot 赛事按策略投票。禁止靠堆包提高交互频率。
- `detachChunkBytes` 将区块切片从超大父缓冲区分离。`WorkerChunkPool` 共享不可变底图，客户端的改动隔离。换世界释放列并收缩未引用缓存，回厅和退出清空无引用块。与 Folia 的票据和代次指标分开采样。
- 验收逐轮检查过快移动 `moved too quickly` 为零、载具控制重置为零、无重复投票和凭据遗留。多轮回厅对比 RSS、堆外内存、共享块引用与工作进程数。断线时核对[重连裁定](../../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)及[原生显隐](../../docs/05-validation/02-spectator-visibility-validation.md)。
