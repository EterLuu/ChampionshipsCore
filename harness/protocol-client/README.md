# Championships 协议客户端（Harness）

`harness/protocol-client` 是基于 Node 24 与 `@wp2508/minecraft-protocol`（支持 Minecraft 26.3）编写的独立协议客户端，不依赖也不打包进任何 Bukkit 插件。它同时服务于隔离环境的自动化回归压测，以及正式赛 `bot` 的纯 Bot 队伍守护进程。使用前先按目标环境选择对应入口，所有命令均在 `harness/protocol-client` 目录执行，敏感连接参数一律通过环境变量注入。

| 使用场景 | 推荐入口 | 适用范围与约束 |
| --- | --- | --- |
| 离线单测与场景回归 | `npm test`、`npm run test:scenarios` | 校验协议包解析、23 项游戏动作脚本、物理步进、报告断言和监督进程（不连接真实服务端） |
| 隔离单局与受管测试 | [固定窗口连接](#固定窗口连接)、[Core 受管运行](#core-受管运行) | 从 1 个连接平滑扩至 64 席，验证登录、玩法、重连、遥测与退场 |
| 隔离多场回归套件 | [多场回归套件](#多场回归套件) | 64 参赛席位加 4 名外部观众，按套件配置驱动全套回归 |
| 正式赛 Bot 队伍 | [正式赛纯 Bot 参赛守护进程](#正式赛纯-bot-参赛守护进程competition-supervisor) | 只拉取 cc-web 已确认分队；严禁执行测试名册导入、故障注入或成绩重置 |

## 安装与离线回归

运行环境要求 Node.js 22 及以上版本（推荐 Node 24）：

```bash
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run test:scenarios
```

`npm test` 覆盖客户端连接、协议处理和工具逻辑，`npm run test:scenarios` 按可执行矩阵对全部 23 项游戏跑合成场景回归；两者均为离线测试，不能替代真实隔离服验收。涉及主题、侧栏、任务和菜单显示改动时，必须在隔离服核对真实可见效果。

登录后，`src/packets.js` 会注册 `cc:test_telemetry` 插件通道并严格校验收到的 UTF-8 JSON 遥测帧。收到首个有效帧后，阶段、轮次、角色、地图与来源立即以遥测为准，不再被标题、ActionBar 或聊天文本覆盖（字段与授权规则见 [结构化遥测](../../docs/06-unattended-testing/01-game-test-research.md#结构化遥测)）。命令行中指定游戏一律使用 [游戏指南](../../docs/02-games/01-games.md) 第二列的命令标识，不从自定义 MiniMessage 文案反推遥测字段。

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

主要连接与运行参数说明：

- **`CC_TEST_HOST` 与 `CC_TEST_PORT`**：指向隔离测试代理提供给普通客户端登录、且能把真实来源地址传给后端的监听端口；如果目标监听启用了 PROXY protocol，必须经可信代理补齐来源信息，不能直接硬连。
- **`CC_TEST_MODE`**：`window` 模式在达到 `CC_TEST_HOLD_MS` 时自动退出；`resident` 模式不设固定时长，一直保持在线直到外部创建 `CC_TEST_STOP_FILE`（必须是本次运行唯一且启动时不存在的绝对路径，正常由该文件结束时报告写入 `windowEndReason=control-file`）。
- **`CC_TEST_ACTION` 与 `CC_TEST_GAME`**：`idle` 仅验证连接与基础状态，`look` 和 `walk` 是通用协议动作脚本（`bingo-walk` 仅保留兼容旧脚本），`game` 则按服务端阶段自动驱动对应游戏动作（`resident` 模式下默认使用 `game`）。省略 `CC_TEST_GAME` 时优先按遥测、其次按开赛提示自动识别游戏；传入命令标识（如 `bingo`、`tntrun`、`parkourtag`、`riptide`、`laserbox`、`frosthunter`、`frostbite-conquest`、`iamnotarobot`）则锁定单个游戏：

```bash
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=tntrun \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/run.finished \
CC_TEST_REPORT=/tmp/cc-game-test-harness/reports/resident.json \
npm run connect
```

- **进程分片与退出码**：`CC_TEST_CLIENTS_PER_PROCESS` 默认为 8，即 64 个连接由 8 个 Node worker 承载，协调进程汇总精确名册、退出码、重连、传送确认、死亡与重生、keep-alive 和事件循环延迟。任一 worker 缺少报告、Bot 名称重复或遗漏、异常断线或结束时未处于世界就绪状态，主进程都会返回非零退出码：`0` 表示全部通过，`1` 表示客户端状态或断言未达标，`2` 表示配置、授权、控制、清理或程序异常（控制失败时可能不生成汇总报告，优先看协调进程错误和 Core 会话状态）。
- **物理与核心游戏动作要点**：客户端按 20 Hz 根据按键、服务端速度、已加载区块与碰撞箱推进步伐，收到传送坐标和目的地区块后才确认世界就绪，死亡后发一次重生请求并等待新落点。几个重点游戏行为说明如下（完整细节见 [src/profiles/README.md](src/profiles/README.md)）：
  - **冰霜猎手（`frosthunter`）**：和平期在出生点附近走动，拿到弓和冰镐后按侧栏「追猎目标」认队并沿指南针寻路，近身先救冰壳队友再补刀，冻结和出局期间停手；编号对 16 取余为 14 的 Bot 每轮尝试一次误射，余数为 15 的 Bot 在墙内等缩圈越过自己留在圈外。
  - **霜冻纷争（`frostbite-conquest`）**：按已加载据点标签寻路争夺，每 4 人分出 1 人寻找发光补给箱，按队服识别冰冻队友近身普攻救援或使用道具（记录 `supply-run`、`team-rescue`、`team-item`）。
  - **人机验证（`iamnotarobot`）**：在允许改块的窗口内领到工地刻刀后按白块形状挖除对应灰块，地面够不到的方块沿叉车正面楼梯登顶开挖。
  - **烫手鳕鱼（`hotycodydusky`）**：按快捷栏第 5 格判断持鱼状态；逃跑时在远离最近持鱼者的可达落脚点间穿梭并顺路捡两格空位道具，持鱼后持续追击同一目标并视情况使用技能或击打替身（记录 `fish-pickup`、`fish-pass`、`fish-hit-decoy`、`fish-tool-*`、`fish-cast-*`）。
  - **空岛乱斗（`skywars`）与空岛纷争（`skyblockle`）**：复用资源收集与战斗动作，原生验收时分别核对连续缩圈、分段缩圈与乐魂机制。

### 合成盛宴整厨与运行中发指令

- **合成盛宴整厨**：通过 `CC_TEST_FEAST_MENU` 传入以逗号分隔的地图 `map.yml` 与 `order-pool.yml` 路径，并同时设置 `CC_TEST_ALLOW_WORLD_MUTATION=true` 时，Bot 会在进行阶段自动完成取料、开采、合成、烧炼、切石、接单、上菜和交外卖（未提供菜单时仅执行右键接单）。通过 `CC_TEST_FEAST_PRACTICE` 可指定上菜前优先试做一遍的物品列表；全过程明细记录在每名客户端的 `feastLog` 中，其中 `setback` 标记未成功步骤，`unknown-dish` 标记菜单中缺失的菜名。
- **运行中发指令**：设置 `CC_TEST_COMMAND_FILE` 指向一个控制文件（仅单进程模式支持），向文件逐行追加 `<Bot 名> <不带斜杠的指令>` 即可驱动对应 Bot 在游戏内执行命令，聊天、标题与厨房事件输出到同名 `.log` 文件。执行权限由服务端判定，如需临时管理指令请由服主授予有时限权限并在测后收回。

## cc-web 测试账号与离线租约

正式守护进程和 cc-web 测试客户端共用 BOT 域的 `CC_BOT_HMAC_SECRET`（至少 32 个 UTF-8 字节的随机密钥，固定客户端 ID 为 `cc-bot`），AUTH 和 CORE 密钥则分别归对应服务端持有（见 [签名密钥](../../docs/03-operations/01-configuration-reference.md#签名密钥)）。在注入 `CC_BOT_HMAC_SECRET` 后可按如下方式连接 cc-web：

```bash
CC_TEST_IDENTITY_MODE=cc-web \
CC_TEST_WEB_BASE_URL=https://<cc-web-host> \
CC_TEST_BOT_ALLOWED_CIDRS=10.20.0.0/16 \
CC_TEST_BOT_PERSISTENT=true \
npm run connect
```

- **预配与租约分离**：协调进程为每个账号生成独立密码，用 BOT 密钥签名调用 `/api/internal/test/bots/provision` 预配账号并核对名册，从不生成或提交 UUID，也不接受 UUID 环境变量；Core 创建会话后执行 `/cc game test lease web`，用 CORE 密钥从 cc-web 获取当前资料 UUID 和签名租约并自动派生验签密钥。
- **CIDR 与同步等待**：`CC_TEST_BOT_ALLOWED_CIDRS` 必须覆盖代理与 AuthBridge 的实际网络，否则账号在 Proxy、Bridge、Yggdrasil 和 Core 均会被拒。预配成功后默认等待 `CC_TEST_WEB_PROVISION_SETTLE_MS=15000` 毫秒让 AuthBridge 消费 outbox 并完成 AuthMe 同步（已确认同步完成时可设为 `0`，等待过短会导致首次登录被拒）。
- **收尾停用与世界修改权限**：`CC_TEST_WEB_DISABLE_ON_FINISH` 默认关闭以保留持久测试账号；显式开启后，协调进程仅在确认当前仍是本次创建的会话或已无会话时统一调用 `/api/internal/test/bots/disable`（注意该选项同样会停用预置账号，启用前先核对归属）。方块挖掘与放置默认关闭，仅在固定窗口、Core 受管会话，或同时配置了 `CC_TEST_FEAST_MENU` 和 `CC_TEST_ACTION=game` 的合成盛宴中开启 `CC_TEST_ALLOW_WORLD_MUTATION=true`。
- **离线隔离租约**：`npm run lease` 仅用于没有部署 cc-web 的临时隔离环境，按 `OfflinePlayer:<用户名>` 算法签发测试租约；真实集成测试一律使用 `lease web`。

## 环境准备建议

启动 Harness 前，先确认 MariaDB、Redis、Core、World Worker 与代理均已健康就绪（Paper 与依赖服务应在同一隔离网络内运行；使用宿主机端口时需从 Paper 实际网络命名空间确认可达）。首次接入建议先用 1、4、8 个 Bot 验证 AuthMe 注册与登录确认，再扩至 64 席。每次运行都使用全新的报告目录和 stop file，测后保留脱敏报告和服务端日志，确认 Core `status` 回到 `none` 再清理临时目录。Harness 不会删除 Core 预留记录或 Worker 释放日志，也不会绕过任何认证门禁。

## Core 受管运行

默认模式下测试会话由管理员手工操控；启用自动受管运行后，协调进程通过受控内网 RCON 驱动 [受管命令协议](../../docs/06-unattended-testing/01-game-test-research.md#受管命令协议)。运行前先核对 Core 与 Harness 版本配套、发送者具备 `cc.test.automation`、两端开启 `test.enabled`、64 个测试账号已具备准入条件，并在隔离实例备好双轮配置（见 [受管测试会话](../../docs/05-validation/07-bingo-regression.md#受管测试会话)）。

在安全环境注入 `CC_TEST_CORE_RCON_HOST`、`CC_TEST_CORE_RCON_PASSWORD`（`CC_TEST_CORE_RCON_PORT` 默认 `25575`）以及上节 cc-web 参数，严禁把密钥写入仓库、命令行示例或报告：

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

受管运行的关键控制项：

- **超时与轮询间隔**：`CC_TEST_CORE_STATUS_INTERVAL_MS` 默认 `1000`，单次 `CC_TEST_CORE_RCON_TIMEOUT_MS` 默认 `10000`，阶段等待上限 `CC_TEST_CORE_TIMEOUT_MS` 默认 `180000`（每个等待阶段独立计时，双轮长局应按分批登录、倒计时、全部回合、回厅重认证和世界交还的总耗时调大）。
- **单局与测试赛程切换**：跑单局时设置 `CC_TEST_CORE_SESSION_MODE=single`、`CC_TEST_CORE_GAME` 与 `CC_TEST_CORE_MAP`（`CC_TEST_CORE_PROFILE` 默认 `idle`，可选 `CC_TEST_CORE_DIFFICULTY` 与 `CC_TEST_CORE_REMIX`，传奇遇时必须同时传难度），客户端的 `CC_TEST_ACTION` 独立控制是否发送玩法动作。
- **预置凭据与进程权限隔离**：标准固定名册为 `autobot00` 至 `autobot63`。协调进程只有在核验创建回执成功后才预配账号；已有账号时可通过 `CC_TEST_BOT_CREDENTIALS` 传入按精确用户名索引、含非空 `password` 字段的 JSON 对象以跳过 provision（Core 仍会向 cc-web 申请租约，且等 `webLeases=64` 才拉起客户端）。各 worker 分片只通过 IPC 拿到分给自己的连接参数，绝不接触 RCON 或管理凭据。
- **自动开赛与自动清场**：`CC_TEST_CORE_AUTO_RUN` 和 `CC_TEST_CORE_AUTO_STOP` 默认均为 `true`。达到 `READY`、`bound=64`、`transientTeams=16` 后自动发送 `run`；等 `COMPLETED` 后写入 stop file，收齐所有分片报告并等子进程退出，再对原 `sessionId` 执行 `stop --confirm` 直至 `none`。遇到会话被外部替换时立即中止控制。
- **敏感输出清理**：报告与标准输出包含账号身份和服务端样本，提取脱敏摘要后及时清理 `CC_TEST_REPORT`、`workerReports` 目录和临时凭据。

## 隔离沙箱观察与故障注入

加速调速与故障注入仅允许在专用隔离沙箱开启。协调进程除 RCON 凭据外，在离线自动会话中还需注入与沙箱 Core 一致的 `CC_CORE_HMAC_SECRET`（至少 32 个 UTF-8 字节），租约有效期 `CC_TEST_LEASE_TTL` 默认 `3600` 秒、上限 `86400` 秒，并保留 AuthMe 与 AuthBridge 登录确认（离线单局和测试赛程仍采用 64 人固定名册）：

```bash
run_dir="$(mktemp -d /tmp/cc-observe.XXXXXXXX)" || exit 1
CC_TEST_MODE=resident CC_TEST_ACTION=game CC_TEST_COUNT=48 \
CC_TEST_IDENTITY_MODE=offline CC_TEST_CORE_AUTO_SESSION=true \
CC_TEST_CORE_SESSION_MODE=observe CC_TEST_TICK_GOVERNOR=true \
CC_TEST_VERIFY_UX_PROBES=true CC_TEST_SPECTATOR_PROBE=true \
CC_TEST_STOP_FILE="$run_dir/finished" CC_TEST_REPORT="$run_dir/report.json" \
npm run connect
```

`OBSERVE` 会话按 `CC_TEST_COUNT`、`CC_TEST_PREFIX` 和 `CC_TEST_START_INDEX` 生成名册（cc-web 模式保留 0–63 槽位上限）。需要额外外部观众时，编排器可通过 `lease-token` 向原会话追加 `specbot00` 至 `specbot07`，再独立启动 `CC_TEST_CORE_AUTO_SESSION=false`、`CC_TEST_ACTION=spectator-probe` 的观众组（全程只保留一个协调进程调速）。四类沙箱能力如下：

- **自适应调速器（`CC_TEST_TICK_GOVERNOR=true`）**：每 5 秒采样系统 CPU、负载和 Paper `mspt`（也可按 Core 遥测估算 TPS），在 `CC_TEST_TPS_LADDER`（默认 `20,40,60,80,100`，受 `CC_TEST_MIN_TPS` 与 `CC_TEST_MAX_TPS` 约束，固定原速基线可设上限 20）之间自适应调节，退出时自动恢复 20 TPS，客户端自动跟随服务端速率、冻结与步进。
- **体验探针（`CC_TEST_VERIFY_UX_PROBES=true`）**：开启短程试走和报告断言，对轮间重复传送、短时连续回拉、无障碍移动锁死、倒计时逃逸、计时漂移以及第二轮起准备加倒计时不足 15 秒均直接报错（每人保留最近 128 次传送与 512 条计时样本，计时以服务端 tick 为准，Boss 栏单独记录）。
- **淘汰旁观探针（`CC_TEST_SPECTATOR_PROBE=true`）**：被淘汰转为旁观后主动尝试交互，结果记录在 `spectatorProbeStats` 中，结合服务端比赛记录确认交互被真实拦截。
- **分阶段故障注入**：`CC_TEST_DISCONNECT_PHASES`、`CC_TEST_VOID_PHASES`、`CC_TEST_DEATH_PHASES` 接受逗号分隔的阶段子集（含 `SCHEDULE_COUNTDOWN`、`LOADING`、`INTRODUCTION`、`PREPARATION`、`COUNTDOWN`、`PROGRESS`、`HELD_INTERMISSION`、`END`）。断线默认覆盖全部 Bot，可用 `CC_TEST_DISCONNECT_BOT_LIMIT=4` 限制前 4 人；虚空和死亡由协调进程注入，`CC_TEST_CHAOS_BOT_LIMIT` 默认为 1，所有注入事件记入 `chaosEvents`。建议错开阶段安排故障，避免同一名 Bot 正在断线重连期间错过下一个触发点。

## 断言与复核

汇总全部 worker 报告后，协调进程按以下规则执行全场断言：

1. 先逐分片校验进程退出码、精确名册与每名客户端的终态；随后合并逐人记录，对 `CC_TEST_EXPECT_*` 在全场级别统一校验一次（同一轮的动作与服务端反馈允许分散在不同分片中贡献）。
2. 受管 `game` 且锁定单游戏时，默认自动启用 `WAITING,PROGRESS,END`、矩阵 `mechanism`、`signatureActions`、`serverEvidence` 和至少一条 `END` 阶段真实计分板更新（显式传参可逐项覆盖）。手工 `window` 模式需自行指定 `CC_TEST_EXPECT_PHASES`；锁定单游戏并要求 `PROGRESS` 时默认检查机制与特征动作，若要检查服务端反馈需另设 `CC_TEST_EXPECT_SERVER_EVIDENCE`。
3. 要求 `PROGRESS` 时，该阶段对应的机制、动作和反馈计数均须大于 0（例如 Bingo 核对 `task-progress`、`move-ground,use-item,entity-interact` 和 `item,scoreboard`，可通过 `CC_TEST_EXPECT_MECHANISMS`、`CC_TEST_EXPECT_ACTIONS`、`CC_TEST_EXPECT_SERVER_EVIDENCE` 覆盖）。存在游戏矩阵且要求 `END` 时，该阶段必须收到真实 `scoreboard_score`；另可用 `CC_TEST_EXPECT_SCORE_PACKETS` 设包数下限、用 `CC_TEST_EXPECT_SCORE_OBJECTIVE` 指定必现计分目标。
4. `CC_TEST_EXPECT_RECONNECT_PHASES` 校验每个目标阶段均有重连记录且前后 UUID 一致、世界恢复（受管固定玩法会自动从断线注入阶段补齐默认重连期望）。`injectedDisconnects` 仅在实际触发断线时递增，`reconnects` 仅在实际发起重连时递增，窗口到期立即取消等待中的重试并屏蔽旧连接定时回调（详见 [三阶段重连](../../docs/05-validation/07-bingo-regression.md#三阶段重连)）。全场断言通过后，另按人和轮次核对 `phaseTransitions`、`scoreHistory`、`uuidHistory`、`playLogins` 与重认证；注意客户端计分板只证明显示链路，真实入账和世界交还必须结合 [Bingo 回归与排障](../../docs/05-validation/07-bingo-regression.md) 核对服务端与数据库。

## 多场回归套件

多场回归套件仅用于专用隔离服。运行前必须关闭所有外部同步，准备可丢弃地图、空赛事数据库和 68 个已获准登录的离线测试身份。脚本会自动申请签名 `OBSERVE` 租约并执行 `cc team test --confirm`（前 64 人编为 16 队，最后 4 人保留作外部观众）；运行期间会修改队伍、调节 tick rate、执行游戏命令并写入成绩，`championship` 还会清空本届积分、撤销、重赛与导出。结束租约不会自动还原队伍或积分，每次新跑应从干净快照起步。

### 一次性准备

在仓库根目录用项目 JDK 和 Node 24 构建测试观察器（Maven 仅在测试源码阶段编译它，生产插件不含该类）：

```bash
mvn -pl core/core-plugin -am test-compile
cd harness/protocol-client
npm ci
npm run observer -- /tmp/SuiteObserver.jar
```

将 `/tmp/SuiteObserver.jar` 放入隔离 Paper 26.3 的 `plugins/` 目录，与配套 Core 一起带 JVM 参数 `-Dcc.test.suite=true` 启动，开启 Core 的 `test.enabled`、受控 RCON、签名租约、AuthMe/AuthBridge 确认链路以及 `strict-spectator-rule: true`（观察器依赖 Paper 26.3 实体实现，只接受控制台命令且只操作持有效租约的对象，严禁安装到生产服或 Folia）。

隔离服地图与容量基线：使用 `world` 大厅、本地 Bingo 的 `bingo` 世界和默认旁观菜单；满编套件需备齐 8 个 BattleBox、ParkourTag 和 LaserBox 副本，16 条人机验证赛道、16 间合成盛宴餐厅和 16 个 BuildMart 基地；TNTRun、TGTTOS、BattleBox 正式轮换各至少配置 3 轮（沙盒常用三轮 `trial`、`trial_1 / trial_2 / trial_3` 和三轮 `test_court`）；涉及远端 Bingo 与 DAILY 速通猎人时需接入代理和隔离 `worker`（建议将隔离服 `hunter-freeze-seconds` 设为 `5`），并开启两端测试开关与 DAILY 队列。

在调用环境注入 `CC_TEST_PASSWORD`、`CC_TEST_CORE_RCON_PASSWORD` 与 `CC_CORE_HMAC_SECRET`（与隔离 Core 的 `leaderboard-sync.hmac-secret` 一致，以 `cc-test-lease-v1` 派生租约密钥，服务器名固定 `cc-core`，严禁写入命令行），按需通过 `CC_TEST_HOST`、`CC_TEST_PORT`、`CC_TEST_CORE_RCON_HOST`、`CC_TEST_CORE_RCON_PORT` 指定地址。

### 套件命令与参数

从 `harness/protocol-client` 执行（如果目标预发布服无本地数据库文件访问权限，省略 `--sqlite-db` 即可）：

```bash
npm run suite -- --suite=spectator --host=127.0.0.1 --port=35565 --rcon-host=127.0.0.1 --rcon-port=35575 --report-dir="$(mktemp -d /tmp/cc-spec.XXXXXXXX)" --sqlite-db=./sandbox/core/plugins/ChampionshipsCore/state/championships.db
```

| 快捷命令 | 覆盖内容 |
| --- | --- |
| `npm run suite:four-teams` | 4 队 16 人投票、3 轮双场、全部多队游戏、三项前二决赛与 16 人 DAILY 速通猎人 |
| `npm run suite:eight-teams` | 8 队 32 人投票、7 轮四场、8 赛道与 8 餐厅、故障抽查、决赛与 16 人 DAILY 速通猎人 |
| `npm run suite:sixteen-teams` | 16 队 64 人投票、三项配对各 15 轮八场、全部多队游戏（空岛乱斗默认 `sample_large`）、三项前二决赛与 16 人 DAILY 速通猎人 |
| `npm run suite:extreme-rosters` | 5 队轮空、5 队与 8 队非满员阵容、单人对三人决赛、2 / 3 / 5 / 7 人 DAILY 速通猎人 |
| `npm run suite:ux` | TNTRun 与 TGTTOS 轮间移动、单次到达、第二轮起 17 秒倒计时与客户端异常 |
| `npm run suite:all-games` | 默认 21 项开赛到结算及 DAILY 速通猎人（指定冰霜猎手地图后共 23 项），原速 20 TPS 与自适应加速各跑一遍，另跑 12 队和 10 支非满员队 |
| `npm run suite:faults` | 按遥测阶段注入断线、虚空与死亡，核对同轮或次轮落点、装备、动作、连续位移和战斗计分 |
| `npm run suite:championship` | 64 人封盘投票与揭晓、6 项正式赛、第 2 项撤销并重赛、榜单、导出和决赛 |
| `npm run suite:spectator` | 旁观命令、GUI、掉线重连、换场、物理隔离、三类跨轮跟随与严格模式决赛 |

常用附加参数：

- `--dry-run`：仅打印执行计划，不连接服务端也不写报告（可配合 `--maps` 和 `--only` 离线核对计划）。
- `--only=<选择器列表>`：按原顺序只跑指定子集（例如 `--only=game-battlebox,event-tntrun` 或 `--only=daily-minehunt`；`championship` 整届赛禁止截断）。
- `--maps=/path/maps.json`：按游戏命令标识覆盖单局地图（如 `{"battlebox":"test_court","frosthunter":"<已发布地图名>"}`，正式赛仍遵循服务端正式图池，严禁把密钥写入地图文件）。由于冰霜猎手没有默认发布图，只有通过 `--maps` 显式指定后才会加入对应套件。
- `--sqlite-db` 与 `--export-dir`：只读核对有效积分，并与本次导出的 JSON 逐项得分及总分交叉比对。

每次运行必须使用全新报告目录，产物包含 `results.json`（阶段、断言、错误、逐 tick 计数、TPS 与 `protocol` 增量）、`events.jsonl`（协调指令、遥测与快照）和 `clients.json`（68 份逐人报告）；`finished` 仅表示停止信号，最终以进程退出码和断言为准。若运行失败，先查 `cc game test --json status`、活动比赛和 tick rate，再复原隔离快照。观察器统计中，`genericProtection` 记录跨维临时保护，`dirtyLobby` 单独记录永久无敌、错误模式、飞行、碰撞或世界异常。

套件运行细节说明：

- 三组队伍规模套件在王牌竞速、龙蛋狂欢、TNT 飞跃、空岛纷争和空岛乱斗保持原速 20 TPS；前 6 项正式计分后若总榜第二、三名同分，隔离套件会按已发布榜单顺序选出前两队并把依据记入 `tieBreak`（正式赛事仍由裁判裁定）。组间会调用 `cc team test --confirm` 并用 `ccprobe teams` 核对名册，注意重新导入会清空隔离服赛事积分。
- 套件中人机验证由测试观察器辅助推进关卡与拼合回调，去到另一边走真实抵达入口校验奖励；合成盛宴如需完整制作动作，需开启 `CC_TEST_ALLOW_WORLD_MUTATION=true` 并通过 `CC_TEST_FEAST_MENU` 指定地图和订单池（缺省读取内置配置）。
- 远程速通猎人等待全员收到 Worker 进行中遥测并等猎人解冻后检查移动、指南针和侧栏，随后猎人通过 `cc play leave` 弃权走正常结算；连续两场远程 Bingo 如遇执行端拒绝准入，套件会自动等待上一代释放并在 90 秒内重试。
- 故障套件在注入虚空或死亡前先确认客户端已记下故障前状态；躲避箭重连后调用裁判恢复命令；龙蛋狂欢在平分加时阶段由套件为一名在场决赛选手授予原版屠龙进度以验证监听与结算（不代表 Bot 独立屠龙）。

### 虚拟地图、侧栏和投票断言

单进程与分片客户端都会自动记录并校验显示协议包，重连时清空旧实体与计分板缓存但保留累计证据，套件同时在 `results.json` 中按场次写入 `protocol` 增量（该组检查独立于 `CC_TEST_VERIFY_UX_PROBES`）：

- **`players[].virtualMaps`**：按地图 ID 汇总 128×128 全帧、局部更新、仅游标更新、像素字节和图标数。滑块地图使用 `1,100,000` 至 `1,101,023`，租赁虚拟地图通道使用 `1,200,000` 至 `1,999,999`；任何越界 ID、越界更新矩形、字节长度异常或发光物品展示框的非法地图组件都会判失败（不含地图组件的菜单图标单独统计）。合并分片后检查每个引用和增量都有对应全帧；要求 `PROGRESS` 时，人机验证、Bingo、匹配赛建、冰霜猎手和霜冻纷争必须收到各自通道的全帧。本地协调进程额外配置 `CC_TEST_WORLD_ROOT=/path/to/isolated/worlds` 时，结束会递归只读扫描（不跟随子目录符号链接），发现任何残留 `map_*.dat` 立即报错。
- **`players[].hud`**：依据显示目标、分数、重置和队伍包重建实际侧栏，并合并 35 毫秒内的刷新。选手与观众均检查行数不超过 15 行、无未展开花括号和旧颜色码；`PROGRESS` 阶段的观众指标不能出现空白占位“无”或“—”。每场必检选手侧栏，旁观套件同时必检观众侧栏。ActionBar 校验以 `│` 分隔的两个非空槽位并记录 `dual` 与 `lastDual`。
- **投票遮罩与揭晓（`suite:championship`）**：重置后在原速执行一次完整正式投票（使用默认中文 `boards.voting`，确保 TNT 飞跃、斗战方框、匹配赛建、跑酷追击均有可投地图，公开期不少于 6 秒、封盘期非零且总时长不超过 120 秒）。64 席分别投出 30、20、10、4 票，全部 68 个客户端都必须看到 `64/64`、四行票数、封盘问号、8 次减速揭晓、TNT 飞跃胜出以及大厅恢复，同时校验 Title 停留 tick、到达时间中位数和双槽提示。

## 正式赛纯 Bot 参赛守护进程（Competition Supervisor）

赛事管理员在 cc-web 完成报名、席位确认和纯 Bot 分队后，`bot` 通过 `npm run bot:supervisor` 运行 `fleet-supervisor`，按已确认的分队清单拉起工作进程（满编 16 支四人队共 64 席）。正式守护进程不能替管理员增删报名，也不使用任何测试租约或测试控制命令。

守护进程仅持有 BOT 域密钥 `CC_BOT_HMAC_SECRET`（固定客户端 ID `cc-bot`）。Compose 环境下默认请求 `http://cc-web:3000`，可用 `CC_BOT_WEB_BASE_URL` 覆盖（跨主机必须走 HTTPS；直接运行时仅在受信任内网 HTTP 下才允许显式设置 `CC_BOT_WEB_ALLOW_INSECURE_HTTP=true`）。全部运行时接口统一位于 `/api/internal/bot-runtime/` 下，包含 `manifest`、`credentials`、`outbox-status`、`deactivate` 和 `heartbeat`。

### 主机部署

从仓库根目录使用交付脚本 [tools/cc-bot](../../tools/cc-bot)（默认源码目录为 `harness/protocol-client`，可用 `--source DIR` 覆盖）。部署前必须通过 `--production <目录>`（或环境变量 `CC_BOT_PRODUCTION_DIR`）显式指定生产目录，并提前备好权限为 `0600` 的 `.env`（包含至少 32 个 UTF-8 字节的 `CC_BOT_HMAC_SECRET`）：

```bash
tools/cc-bot check
tools/cc-bot deploy --production <目录> --adopt
tools/cc-bot status --production <目录>
tools/cc-bot logs --production <目录> --no-follow
```

`deploy` 会依次执行镜像内单测、源码同步、Compose 校验、镜像构建并等待健康检查就绪（仅在完全相同的待发布源码刚刚独立通过检查时才可加 `--skip-checks`）。首次接管同名且内容有差异的文件时需要加 `--adopt`，之后会依据 `.cc-bot-source-manifest.json` 校验变更并在发生生产侧冲突时安全中止，同时保护本地 `.env`、报告、依赖、Git 目录和 `release.json`。日志命令默认跟随最近 100 行；下线服务前先排空再执行 `tools/cc-bot stop --production <目录>`，清理带调试标签的容器执行 `tools/cc-bot debug-clean`。

### 常用运维命令（`cc-botctl`）

在部署目录运行 `bin/cc-botctl`（除预检外均通过本机控制套接字与运行中的监督进程通信）：

| 命令 | 使用时机 | 核对结果 |
| --- | --- | --- |
| `bin/cc-botctl preflight --strict` | 启动前核对配置（可选 `--network`、`--squads=16`） | 预检通过且分队规模与计划一致 |
| `bin/cc-botctl status` | 日常只读巡检 | 查看各队状态、当前比赛、连接与休眠情况 |
| `bin/cc-botctl reconcile` | cc-web 阵容清单更新后 | 主动拉取已确认清单并按队核对差异 |
| `bin/cc-botctl hibernate --auto` | 决赛阶段释放闲置资源 | 仅将符合条件的非参赛队切换为 `HIBERNATED` |
| `bin/cc-botctl hibernate <队伍键>` / `wake <队伍键>` | 针对单队手工休眠或唤醒 | 核对目标队伍键，保护活动比赛不被误断（省略目标会扩大作用范围） |
| `bin/cc-botctl drain` / `stop` | 赛后排空或停机维护 | 确认分批错峰离服、工作进程退出、临时凭据停用与最后一次心跳 |

### 运行准则与资源回收

- **凭据与休眠边界**：监督进程拉取清单、申请临时凭据并确认 AuthBridge 同步进度后再经代理连入游戏服，临时凭据仅驻留内存不落盘。进入 `HIBERNATED` 后会释放闲置队伍工作进程，当队伍进入非决赛活动或被显式唤醒时自动恢复（不要假定所有轮间都会自动休眠，应按队核对状态）。
- **正式 HUD 与反作弊豁免**：正式 HUD 状态通过 `cc:bot_state` 发送给已核验身份；`VulcanBotExemptionBridge` 和外部 `CCAntiCheat` 只信任服务端权威身份，严禁按用户名或客户端自报信息授予豁免（旁观冲刺兼容性需单独联调）。
- **确定性物理与投票纪律**：严格遵守 20 Hz 确定性物理，登录完成且确认服务端传送后才发送移动包（换世界或重连重新等待），双座载具仅驾驶者发送控制包；投票按窗口 ID 与 `window.revision` 去重，场内有真人队伍时正式 Bot 自动弃权，全 Bot 赛按策略投票，绝不靠堆发包频率提高交互速度。
- **区块内存控制与多轮验收**：通过 `detachChunkBytes` 将区块切片从超大父缓冲中分离，并通过 `WorkerChunkPool` 共享不可变底图同时隔离客户端局部修改；换世界时释放列并收缩未引用缓存，回厅和退出时清空无引用区块（与 Folia 的票据和代次指标分开采样）。每轮验收要求 `moved too quickly` 与载具控制重置均为 0、无重复投票或凭据残留，多轮回厅后对比 RSS、堆外内存、共享块引用与工作进程数；断线恢复与显隐细节另按 [逐游戏重连表](../../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) 和 [旁观与玩家可见性验证](../../docs/05-validation/02-spectator-visibility-validation.md) 核查。
