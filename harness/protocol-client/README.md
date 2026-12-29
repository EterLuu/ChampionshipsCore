# Championships 协议客户端（Harness）

`harness/protocol-client` 是基于 Node 24 和 `@wp2508/minecraft-protocol`（支持 Minecraft 26.3）的独立协议客户端，既用于隔离环境的自动化回归与压力测试，也作为正式赛纯 Bot 队伍的守护进程运行在 `bot`。

| 使用场景 | 入口 | 说明 |
| --- | --- | --- |
| 离线单测与场景回归 | `npm test`、`npm run test:scenarios` | 校验包解析、23 项游戏动作脚本、物理、报告和监督进程（不连真实服务器） |
| 隔离单局或受管测试 | [固定窗口连接](#固定窗口连接)、[Core 受管运行](#core-受管运行) | 1 至 64 连接验证登录、玩法、重连、遥测和退出 |
| 隔离多场回归套件 | [多场回归套件](#多场回归套件) | 64 参赛位 + 4 名外部观众执行全套回归 |
| 生产正式 Bot 队伍 | [正式赛纯 Bot 参赛守护进程](#正式赛纯-bot-参赛守护进程competition-supervisor) | 只拉取 cc-web 已确认分队，严禁在生产跑测试重置或故障注入 |

## 安装与离线回归

需要 Node.js 22 及以上版本（推荐 Node 24），所有命令在 `harness/protocol-client` 目录执行：

```bash
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run test:scenarios
```

`src/packets.js` 登录后注册 `cc:test_telemetry` 通道，收到首个有效遥测帧后以遥测字段（阶段、轮次、角色、地图、来源）为准（协议见 [结构化遥测](../../docs/06-unattended-testing/01-game-test-research.md#结构化遥测)）。命令行指定游戏使用 [游戏指南](../../docs/02-games/01-games.md) 第二列命令标识。

## 固定窗口连接

```bash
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

- `CC_TEST_HOST` / `CC_TEST_PORT` 指向代理提供给普通客户端登录的监听（若监听启用 PROXY protocol，需经可信代理转发）。
- `CC_TEST_MODE=window` 到时自动退出，`CC_TEST_MODE=resident` 持续在线直到外部创建 `CC_TEST_STOP_FILE`（须为启动时不存在的唯一绝对路径）。
- `CC_TEST_ACTION` 可选 `idle`、`look`、`walk`、`game`（默认 `resident` 下用 `game`，省略 `CC_TEST_GAME` 按遥测或开赛消息自动识别，传命令标识如 `tntrun`、`bingo`、`frosthunter`、`frostbite-conquest`、`iamnotarobot` 锁定单游戏）。
- `CC_TEST_CLIENTS_PER_PROCESS` 默认 8（64 连接由 8 个 Node worker 承载）。任一 worker 缺报告、重名、漏名、异常断线或结束时未在世界就绪，进程返回非零退出码（`0` 通过、`1` 断言未达标、`2` 配置/控制/清理异常）。

### 合成盛宴整厨与运行中发指令

- **合成盛宴整厨**：通过 `CC_TEST_FEAST_MENU` 传入逗号分隔的地图 `map.yml` 和 `order-pool.yml` 路径，同时设置 `CC_TEST_ALLOW_WORLD_MUTATION=true`，Bot 会在进行阶段自动采集、合成、烧炼、切石、接单、上菜与交外卖（未传菜单时只接单）；`CC_TEST_FEAST_PRACTICE` 可指定上菜前优先试做的物品列表，过程记录在每客户端的 `feastLog`（`setback`、`unknown-dish`）。
- **运行中发指令**：设置 `CC_TEST_COMMAND_FILE`（单进程有效），逐行追加 `<Bot 名> <不带斜杠的指令>` 驱动指定 Bot 执行，反馈写入同名 `.log`。

## cc-web 测试账号与离线租约

连接 cc-web 时向协调进程注入 BOT 域密钥 `CC_BOT_HMAC_SECRET`（≥ 32 UTF-8 字节，固定 ID `cc-bot`）：

```bash
CC_TEST_IDENTITY_MODE=cc-web \
CC_TEST_WEB_BASE_URL=https://<cc-web-host> \
CC_TEST_BOT_ALLOWED_CIDRS=10.20.0.0/16 \
CC_TEST_BOT_PERSISTENT=true \
npm run connect
```

协调进程生成独立密码调 `/api/internal/test/bots/provision`（默认等 `CC_TEST_WEB_PROVISION_SETTLE_MS=15000` 毫秒让 AuthBridge 完成同步），不自报 UUID；Core 通过 `/cc game test lease web` 获取有效 UUID 与租约。开启 `CC_TEST_WEB_DISABLE_ON_FINISH=true` 会在结束时调用 `/api/internal/test/bots/disable` 停用账号（慎用于持久预置账号）。无 cc-web 的隔离环境可用 `npm run lease` 按离线算法生成测试租约。

方块修改动作默认关闭，仅在固定窗口、Core 受管会话或同时配置了 `CC_TEST_FEAST_MENU` 与 `CC_TEST_ACTION=game` 的合成盛宴中开启 `CC_TEST_ALLOW_WORLD_MUTATION=true`。

## Core 受管运行

通过受控内网 RCON 自动驱动 [受管命令协议](../../docs/06-unattended-testing/01-game-test-research.md#受管命令协议)（需提前授予 `cc.test.automation` 并开启两端 `test.enabled`，注入 `CC_TEST_CORE_RCON_HOST`、`CC_TEST_CORE_RCON_PASSWORD`、`CC_TEST_CORE_RCON_PORT` 默认 25575）：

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

- 单局设 `CC_TEST_CORE_SESSION_MODE=single`、`CC_TEST_CORE_GAME`、`CC_TEST_CORE_MAP`（可选 `CC_TEST_CORE_PROFILE`、`CC_TEST_CORE_DIFFICULTY`、`CC_TEST_CORE_REMIX`）。
- 已有账号可通过 `CC_TEST_BOT_CREDENTIALS`（`{"autobot00":{"password":"..."}}`）跳过 provision；子进程通过 IPC 只拿到分给自己的连接参数，不接触 RCON 或管理凭据。
- `CC_TEST_CORE_AUTO_RUN` 与 `CC_TEST_CORE_AUTO_STOP` 默认为 `true`（等 `READY` 自动 `run`，等 `COMPLETED` 写停止文件、收报告并对原 `sessionId` 执行 `stop --confirm`）。

## 隔离沙箱观察与故障注入

离线沙箱配合 `OBSERVE` 会话（注入 `CC_CORE_HMAC_SECRET` 派生离线租约，可选 `CC_TEST_LEASE_TTL` 默认 3600 上限 86400）：

```bash
run_dir="$(mktemp -d /tmp/cc-observe.XXXXXXXX)" || exit 1
CC_TEST_MODE=resident CC_TEST_ACTION=game CC_TEST_COUNT=48 \
CC_TEST_IDENTITY_MODE=offline CC_TEST_CORE_AUTO_SESSION=true \
CC_TEST_CORE_SESSION_MODE=observe CC_TEST_TICK_GOVERNOR=true \
CC_TEST_VERIFY_UX_PROBES=true CC_TEST_SPECTATOR_PROBE=true \
CC_TEST_STOP_FILE="$run_dir/finished" CC_TEST_REPORT="$run_dir/report.json" \
npm run connect
```

- **动态调速**：`CC_TEST_TICK_GOVERNOR=true` 每 5 秒采样系统与 Paper MSPT，在 `CC_TEST_TPS_LADDER`（默认 `20,40,60,80,100`，受 `CC_TEST_MIN_TPS` / `CC_TEST_MAX_TPS` 约束）间自适应调速，退出自动恢复 20 TPS。
- **体验与旁观探针**：`CC_TEST_VERIFY_UX_PROBES=true` 校验轮间重复传送、回拉、移动锁死、倒计时逃逸和计时漂移；`CC_TEST_SPECTATOR_PROBE=true` 在淘汰转旁观后尝试交互验证服务端拦截。
- **阶段故障注入**：`CC_TEST_DISCONNECT_PHASES`（`CC_TEST_DISCONNECT_BOT_LIMIT` 控人数）、`CC_TEST_VOID_PHASES`、`CC_TEST_DEATH_PHASES`（`CC_TEST_CHAOS_BOT_LIMIT` 默认 1）记录在 `chaosEvents`。
- **额外观众组**：通过 `lease-token` 追加 `specbot00`–`specbot07`，以 `CC_TEST_CORE_AUTO_SESSION=false`、`CC_TEST_ACTION=spectator-probe` 独立接入。

## 断言与复核

`CC_TEST_EXPECT_*` 在汇总全部 worker 报告后做全场校验：

- 受管 `game` 锁定单游戏时，默认要求覆盖 `WAITING,PROGRESS,END`、矩阵机制、特征动作、服务端反馈和至少一条 `END` 阶段真实 `scoreboard_score`（手工窗口通过 `CC_TEST_EXPECT_PHASES`、`CC_TEST_EXPECT_MECHANISMS`、`CC_TEST_EXPECT_ACTIONS`、`CC_TEST_EXPECT_SERVER_EVIDENCE`、`CC_TEST_EXPECT_SCORE_PACKETS`、`CC_TEST_EXPECT_SCORE_OBJECTIVE` 按需启用）。
- `CC_TEST_EXPECT_RECONNECT_PHASES` 校验目标阶段均完成重连且前后 UUID 与世界一致（详见 [Bingo 三阶段重连](../../docs/05-validation/07-bingo-regression.md#三阶段重连)）。客户端计分板只证明显示链路，真实入账和世界交还需结合 Core/Worker 日志与数据库核对。

## 多场回归套件

多场套件仅在专用隔离 Paper 上运行（会重置测试队伍、改 tick rate 和写成绩）。一次性构建并安装测试观察器（仅在测试源码编译，严禁装到生产或 Folia）：

```bash
mvn -pl core/core-plugin -am test-compile
cd harness/protocol-client
npm ci
npm run observer -- /tmp/SuiteObserver.jar
```

把 `/tmp/SuiteObserver.jar` 放进隔离 Paper 26.3 的 `plugins/`，带 JVM 参数 `-Dcc.test.suite=true` 启动（开启 `test.enabled`、RCON、AuthMe/AuthBridge 和 `strict-spectator-rule: true`），注入 `CC_TEST_PASSWORD`、`CC_TEST_CORE_RCON_PASSWORD`、`CC_CORE_HMAC_SECRET` 后运行：

```bash
npm run suite -- --suite=spectator --host=127.0.0.1 --port=35565 --rcon-host=127.0.0.1 --rcon-port=35575 --report-dir="$(mktemp -d /tmp/cc-spec.XXXXXXXX)" --sqlite-db=./sandbox/core/plugins/ChampionshipsCore/state/championships.db
```

| 套件命令 | 覆盖内容 |
| --- | --- |
| `npm run suite:four-teams` | 4 队 16 人投票、3 轮双场、多队游戏、三决赛与 16 人 DAILY 速通猎人 |
| `npm run suite:eight-teams` | 8 队 32 人投票、7 轮四场、8 赛道/餐厅、故障抽查、决赛与速通猎人 |
| `npm run suite:sixteen-teams` | 16 队 64 人投票、配对 15 轮八场、全多队（空岛乱斗 `sample_large`）、决赛与速通猎人 |
| `npm run suite:extreme-rosters` | 5 队轮空、5/8 队非满员、单人对三人决赛、2/3/5/7 人 DAILY 速通猎人 |
| `npm run suite:ux` | TNTRun/TGTTOS 轮间移动、单次到达、17 秒倒计时与客户端异常 |
| `npm run suite:all-games` | 全项目开赛到结算与 DAILY 速通猎人（原速 20 TPS 与自适应加速各一遍），加 12 队与非满员 10 队 |
| `npm run suite:faults` | 分阶段断线、虚空与死亡注入，核对恢复落点、装备、位移与计分 |
| `npm run suite:championship` | 64 人封盘投票与揭晓、6 轮正式赛、第 2 轮撤销重赛、榜单、导出和决赛 |
| `npm run suite:spectator` | 旁观命令、GUI、重连、换场、物理隔离、跨轮跟随与严格决赛 |

支持附加 `--dry-run`（仅打印计划）、`--only=<selector>`（运行子集，整届赛不可截断）、`--maps=/path/maps.json`（指定单局地图，含冰霜猎手 `{"frosthunter":"<地图名>"}`）以及 `--sqlite-db` / `--export-dir`（核对导出分项）。报告输出 `results.json`、`events.jsonl` 和 `clients.json`。

### 虚拟地图、侧栏和投票断言

所有运行自动记录并校验客户端显示包（独立于 `CC_TEST_VERIFY_UX_PROBES`）：

- `players[].virtualMaps`：核对滑块地图（`1,100,000`–`1,101,023`）和租赁虚拟地图（`1,200,000`–`1,999,999`）全帧与增量合法性；配置 `CC_TEST_WORLD_ROOT` 时额外只读检查隔离世界目录不存在残留 `map_*.dat`。
- `players[].hud`：重建侧栏检查 ≤ 15 行、无未展开花括号和旧颜色码、观众指标无空白占位；核对 ActionBar 双槽 `│` 分隔。
- `suite:championship`：原速 64 票（30/20/10/4）校验全部 68 端看到 `64/64`、四行票数、封盘问号、8 次减速揭晓与大厅恢复。

## 正式赛纯 Bot 参赛守护进程（Competition Supervisor）

管理员在 cc-web 完成报名、分队和阵容确认后，`bot` 通过 `npm run bot:supervisor` 运行 `fleet-supervisor` 按已确认分队拉起工作进程（满编 16 队 64 席）。守护进程只持 BOT 域 `CC_BOT_HMAC_SECRET`（固定 ID `cc-bot`），默认请求 `http://cc-web:3000`（可用 `CC_BOT_WEB_BASE_URL` 覆盖，跨主机走 HTTPS，受信任内网 HTTP 需显式设 `CC_BOT_WEB_ALLOW_INSECURE_HTTP=true`），统一调用 `/api/internal/bot-runtime/` 下的 `manifest`、`credentials`、`outbox-status`、`deactivate` 和 `heartbeat`。

### 主机部署

从仓库根目录使用 [tools/cc-bot](../../tools/cc-bot)，通过 `--production <目录>`（或 `CC_BOT_PRODUCTION_DIR`）指定生产目录，并提前备好 0600 权限的 `.env`（含 `CC_BOT_HMAC_SECRET`）：

```bash
tools/cc-bot check
tools/cc-bot deploy --production <目录> --adopt
tools/cc-bot status --production <目录>
tools/cc-bot logs --production <目录> --no-follow
```

首次接管同名差异文件时加 `--adopt`，之后按 `.cc-bot-source-manifest.json` 保护本地环境、报告和 `release.json`；下线用 `tools/cc-bot stop --production <目录>`，清理调试容器用 `tools/cc-bot debug-clean`。

### 常用运维命令（`cc-botctl`）

在部署目录通过本机控制套接字操作监督进程：

| 命令 | 用途 |
| --- | --- |
| `bin/cc-botctl preflight --strict` | 启动前预检配置（可选 `--network`、`--squads=16`） |
| `bin/cc-botctl status` | 只读查看各队状态、比赛、连接和休眠情况 |
| `bin/cc-botctl reconcile` | 阵容更新后主动拉取清单并核对差异 |
| `bin/cc-botctl hibernate --auto` | 将符合条件的决赛非参赛队休眠为 `HIBERNATED` 释放资源 |
| `bin/cc-botctl hibernate <队伍键>` / `wake <队伍键>` | 手动休眠或唤醒指定队伍（不打断活动比赛） |
| `bin/cc-botctl drain` / `stop` | 错峰排空离服、停用临时凭据并停止守护进程 |

运行准则：临时凭据仅驻内存；严格 20 Hz 确定性物理（登录并确认传送后才发移动，双座载具仅驾驶者控制）；投票按 `window.revision` 去重，有真人队时自动弃票；正式 HUD 走 `cc:bot_state`，`VulcanBotExemptionBridge` 与 CCAntiCheat 只信服务端权威身份；通过 `detachChunkBytes` 和 `WorkerChunkPool` 控制多轮内存增长，验收要求 `moved too quickly` 和载具控制重置均为 0。动作脚本细节见 [src/profiles/README.md](src/profiles/README.md)。
