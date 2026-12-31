# Championships 协议客户端（Harness）

`harness/protocol-client` 是一套独立的 Node 24 协议客户端，底层使用 `@wp2508/minecraft-protocol`（支持 Minecraft 26.3），不依赖也不会打包进任何 Bukkit 插件。它同时承担两项任务：在隔离环境跑自动化回归和压测，以及在正式赛 Bot 主机上运行纯 Bot 队伍的守护进程。

所有命令都在 `harness/protocol-client` 目录执行，密钥和密码一律通过环境变量注入。动手前先按目标场景选对入口：

| 使用场景 | 推荐入口 | 适用范围与约束 |
| --- | --- | --- |
| 离线单测与场景回归 | `npm test`、`npm run test:scenarios` | 校验协议包解析、23 项游戏脚本、物理步进、报告断言和监督进程，不连服务端 |
| 隔离单局与受管测试 | [固定窗口连接](#固定窗口连接)、[Core 受管运行](#core-受管运行) | 从 1 个连接平滑扩到 64 席，验证登录、玩法、重连、遥测和退场 |
| 隔离多场回归套件 | [多场回归套件](#多场回归套件) | 64 个参赛席位加 4 名外部观众，按套件计划跑完整回归 |
| 正式赛 Bot 队伍 | [正式赛纯 Bot 参赛守护进程](#正式赛纯-bot-参赛守护进程competition-supervisor) | 只拉取 cc-web 已确认分队；严禁导入测试名册、注入故障或重置成绩 |

## 安装与离线回归

运行需要 Node.js 22 及以上版本，推荐 Node 24：

```bash
cd harness/protocol-client
npm ci --ignore-scripts --no-audit --no-fund
npm test
npm run test:scenarios
```

`npm test` 覆盖客户端连接、协议处理和工具逻辑；`npm run test:scenarios` 按可执行矩阵对全部 23 项游戏跑合成场景回归。两者都是离线测试，不能代替隔离服真机验收。改动了主题、侧栏、任务或菜单显示后，还要在隔离服里看实际效果。

登录后，`src/packets.js` 会注册 `cc:test_telemetry` 插件通道并校验收到的 UTF-8 JSON 遥测帧。只要收到第一帧有效遥测，阶段、轮次、角色、地图和来源就立即改以遥测为准，不再被标题、ActionBar 或聊天文本覆盖（字段与授权规则见 [结构化遥测](../../docs/06-unattended-testing/01-game-test-research.md#结构化遥测)）。命令行指定游戏一律使用 [游戏指南](../../docs/02-games/01-games.md) 第二列的命令标识，不要从自定义 MiniMessage 文案反推。

## 固定窗口连接

下面是一条标准的 64 人固定窗口命令：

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

几个最常用的环境变量说明如下：

| 环境变量 | 含义与默认值 |
| --- | --- |
| `CC_TEST_HOST`、`CC_TEST_PORT` | 隔离代理给普通客户端登录、且能把真实来源地址传给后端的监听地址。启用 PROXY protocol 的监听必须经可信代理进入，不能硬连 |
| `CC_TEST_MODE` | `window`（默认）到 `CC_TEST_HOLD_MS` 自动退出；`resident` 一直在线直到外部创建 `CC_TEST_STOP_FILE`（必须是启动时不存在的绝对路径，正常结束记 `windowEndReason=control-file`） |
| `CC_TEST_ACTION` | `idle` 只验连接和基础状态，`look` 和 `walk` 跑通用协议动作（`bingo-walk` 仅保留兼容旧脚本），`game` 按阶段自动驱动玩法（`resident` 模式默认 `game`），`spectator-probe` 用于外部观众探针 |
| `CC_TEST_GAME` | 省略时优先按遥测、其次按开赛提示自动识别游戏；传入命令标识（如 `bingo`、`tntrun`、`parkourtag`、`riptide`、`laserbox`、`frosthunter`、`frostbite-conquest`、`iamnotarobot`）则锁定单个游戏 |
| `CC_TEST_CLIENTS_PER_PROCESS` | 每个 Node worker 进程承载的连接数，默认 `8`，64 个连接拆成 8 个进程 |

常驻锁定单游戏的示例：

```bash
CC_TEST_MODE=resident \
CC_TEST_ACTION=game \
CC_TEST_GAME=tntrun \
CC_TEST_STOP_FILE=/tmp/cc-game-test-harness/run.finished \
CC_TEST_REPORT=/tmp/cc-game-test-harness/reports/resident.json \
npm run connect
```

协调进程汇总所有分片的精确名册、退出码、重连、传送确认、死亡与重生、keep-alive 和事件循环延迟。只要有任何 worker 缺少报告、Bot 名称重复或遗漏、出现异常断线，或者结束时有人未处于世界就绪状态，主进程都会返回非零退出码：

- `0`：全部通过。
- `1`：客户端状态或断言未达标。
- `2`：配置、授权、控制、清理或程序异常。控制失败时可能不会生成汇总报告，先查协调进程报错和 Core 会话状态。

客户端按 20 Hz 根据按键、服务端速度、已加载区块与碰撞箱步进，收到传送坐标和目的地区块后才确认世界就绪；死亡后发一次重生请求并等待新落点。几个机制较复杂的游戏在脚本里的行为要点如下（完整说明见 [src/profiles/README.md](src/profiles/README.md)）：

- **冰霜猎手（`frosthunter`）**：和平期在出生点附近走动；拿到弓和冰镐后按侧栏「追猎目标」认队，沿指南针寻路，近身先救冰壳队友再补刀，冻结和出局期间停手。编号对 16 取余为 14 的 Bot 每轮尝试一次误射，余数为 15 的 Bot 在墙内等缩圈越过自己留在圈外。
- **霜冻纷争（`frostbite-conquest`）**：按已加载据点标签寻路争夺，每 4 人分出 1 人去找发光补给箱，按队服识别冰冻队友近身普攻救援或使用道具，分别记录 `supply-run`、`team-rescue` 和 `team-item`。
- **霜冻纷争（`frostbite-conquest`）**：把 `CC_CONQUEST_MAP` 指向本场已发布修订的只读 `map.yml`，客户端据此选择巡逻据点、避开桥面及登船坡道。未配置时在出生点附近探索，不自动放置重生篝火。
- **人机验证（`iamnotarobot`）**：把 `CC_ROBOT_MAP` 指向本场已发布修订的只读 `map.yml`。每个进程启动时读取一次，切换地图后请重启客户端。未设置时客户端不执行自动闯关。领到广场刻刀后，客户端按白块形状挖掉对应灰块，地面够不到时会沿叉车正面楼梯上车顶。
- **烫手鳕鱼（`hotycodydusky`）**：按快捷栏第 5 格判断是否持鱼。逃跑时在远离最近持鱼者的可达落脚点间穿梭，顺路捡两格空位道具；持鱼后持续追击同一目标，视情况放技能或打替身，记录 `fish-pickup`、`fish-pass`、`fish-hit-decoy`、`fish-tool-*` 和 `fish-cast-*`。
- **空岛乱斗（`skywars`）与空岛纷争（`skyblockle`）**：共用资源收集与战斗动作，原生验收时分别核对连续缩圈、分段缩圈和乐魂机制。

### 合成盛宴整厨与运行中发指令

- **合成盛宴整厨**：把 `CC_TEST_FEAST_MENU` 设为逗号分隔的地图 `map.yml` 与 `order-pool.yml` 路径，并开启 `CC_TEST_ALLOW_WORLD_MUTATION=true` 后，Bot 会在进行阶段自己完成取料、开采、合成、烧炼、切石、接单、上菜和交外卖；不配菜单时只做右键接单。需要上菜前先试做指定物品时，用 `CC_TEST_FEAST_PRACTICE` 传入清单。每名客户端的 `feastLog` 会记录整场步骤，其中 `setback` 标出失败步骤，`unknown-dish` 标出菜单里查不到的菜名。
- **运行中发指令**：把 `CC_TEST_COMMAND_FILE` 指向一个控制文件（只支持单进程模式，即 `CC_TEST_COUNT <= CC_TEST_CLIENTS_PER_PROCESS`）。往文件里逐行追加 `<Bot 名> <不带斜杠的指令>`，对应的 Bot 就会在游戏内执行这条命令；聊天、标题和厨房事件会写进同名 `.log` 文件。权限仍由服务端裁定，临时需要的管理权限应由服主限时授予并在测后收回。

## cc-web 测试账号与离线租约

正式守护进程和 cc-web 测试客户端共用 BOT 域的 `CC_BOT_HMAC_SECRET`（至少 32 个 UTF-8 字节的随机密钥，固定客户端 ID 为 `cc-bot`）。AUTH 和 CORE 两把密钥由各自服务端持有，见 [签名密钥](../../docs/03-operations/01-configuration-reference.md#签名密钥)。

注入 `CC_BOT_HMAC_SECRET` 后，按以下方式接入 cc-web：

```bash
CC_TEST_IDENTITY_MODE=cc-web \
CC_TEST_WEB_BASE_URL=https://<cc-web-host> \
CC_TEST_BOT_ALLOWED_CIDRS=10.20.0.0/16 \
CC_TEST_BOT_PERSISTENT=true \
npm run connect
```

- **预配和租约分开走**：协调进程给每个账号生成独立密码，用 BOT 密钥签名调用 `/api/internal/test/bots/provision` 预配账号并核对名册，从不生成或提交 UUID，也不读取 UUID 环境变量。Core 建出会话后运行 `/cc game test lease web`，用 CORE 密钥向 cc-web 获取当前资料 UUID 和签名租约，并自动派生验签密钥。
- **CIDR 与同步等待**：`CC_TEST_BOT_ALLOWED_CIDRS` 要覆盖代理和 AuthBridge 的真实网络，否则账号在 Proxy、Bridge、Yggdrasil 和 Core 都会被拒。预配成功后默认等 `CC_TEST_WEB_PROVISION_SETTLE_MS=15000` 毫秒，让 AuthBridge 消费完 outbox 并同步到 AuthMe。如果已经确认同步完成，可以设为 `0`；等得太短会导致首次登录被拒。
- **收尾停用与世界修改**：`CC_TEST_WEB_DISABLE_ON_FINISH` 默认关闭，用来保留持久测试账号。显式打开后，协调进程只会在确认当前仍是本次会话或已无会话时，统一调用 `/api/internal/test/bots/disable`。注意这个开关也会停用预置账号，打开前先核对归属。方块挖掘与放置默认关闭，只在固定窗口、Core 受管会话，或者同时配置了 `CC_TEST_FEAST_MENU` 和 `CC_TEST_ACTION=game` 的合成盛宴中允许设置 `CC_TEST_ALLOW_WORLD_MUTATION=true`。
- **离线隔离租约**：`npm run lease` 只用于没部署 cc-web 的临时隔离服，按 `OfflinePlayer:<用户名>` 签发测试租约。真实集成测试一律走 `lease web`。

### 启动前检查环境

拉起 Harness 之前，先确认 MariaDB、Redis、Core、World Worker 和代理都已经健康就绪。Paper 和依赖服务应放在同一套隔离网络里；如果用了宿主机端口，要从 Paper 所在的网络命名空间测通。

第一次接入时，先用 1、4、8 个 Bot 跑通 AuthMe 注册和登录确认，再扩到 64 席。每次运行都新建干净的报告目录和 stop file。跑完后保留脱敏报告和服务端日志，确认 Core 的 `status` 回到 `none` 再清理临时目录。Harness 不会去删 Core 预留记录或 Worker 释放日志，也不会绕过任何认证门禁。

## Core 受管运行

默认模式下，测试会话由管理员手工操控。开启自动受管运行后，协调进程通过受控内网 RCON 驱动 [受管命令协议](../../docs/06-unattended-testing/01-game-test-research.md#受管命令协议)。启动前先核对五项前提：Core 与 Harness 版本配套、RCON 身份具备 `cc.test.automation`、两端开启 `test.enabled`、64 个测试账号已具备准入条件，并在隔离实例准备好测试赛程配置（见 [受管测试会话](../../docs/05-validation/07-bingo-regression.md#受管测试会话)）。

在安全环境里注入 `CC_TEST_CORE_RCON_HOST`、`CC_TEST_CORE_RCON_PASSWORD`（`CC_TEST_CORE_RCON_PORT` 默认 `25575`）以及上一节的 cc-web 参数，不要把密钥写进仓库、命令行示例或报告：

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

- **超时与轮询**：`CC_TEST_CORE_STATUS_INTERVAL_MS` 默认 `1000`，单次 `CC_TEST_CORE_RCON_TIMEOUT_MS` 默认 `10000`，阶段等待上限 `CC_TEST_CORE_TIMEOUT_MS` 默认 `180000`。每个等待阶段单独计时，双轮长局要把总超时调大，留出分批登录、倒计时、全部回合、回厅重认证和世界交还的时间。
- **单局与赛程切换**：跑单局时设 `CC_TEST_CORE_SESSION_MODE=single`、`CC_TEST_CORE_GAME` 和 `CC_TEST_CORE_MAP`（`CC_TEST_CORE_PROFILE` 默认 `idle`，可选 `CC_TEST_CORE_DIFFICULTY` 和 `CC_TEST_CORE_REMIX`，传了奇遇就必须同时传难度）。客户端发不发玩法动作仍由 `CC_TEST_ACTION` 独立控制。
- **预置凭据与权限隔离**：单局和赛程使用固定的 64 席名册 `autobot00` 到 `autobot63`。协调进程只有在核验创建回执成功后才预配账号。账号已经备好时，可以用 `CC_TEST_BOT_CREDENTIALS` 传入按精确用户名索引、含非空 `password` 的 JSON 对象来跳过 provision；Core 仍会向 cc-web 申请租约，并等 `webLeases=64` 才拉起客户端。每个 worker 分片只通过 IPC 拿到自己的连接参数，绝不接触 RCON 或管理凭据。
- **自动开赛与自动清场**：`CC_TEST_CORE_AUTO_RUN` 和 `CC_TEST_CORE_AUTO_STOP` 默认都是 `true`。满足 `READY`、`bound=64`、`transientTeams=16` 后自动发 `run`；等到 `COMPLETED` 后写入 stop file，等全部分片写完报告并退出，再对原 `sessionId` 发 `stop --confirm` 直到 `none`。如果会话中途被外部换掉，协调进程会立即中止控制。
- **及时清理敏感报告**：汇总报告和标准输出里带有账号信息和服务端样本。提取脱敏摘要后，及时清理 `CC_TEST_REPORT`、`workerReports` 目录和临时凭据。

## 隔离沙箱观察与故障注入

加速调速和故障注入只允许在专用隔离沙箱开启。跑离线自动会话时，协调进程除了 RCON 凭据，还需要注入与沙箱 Core 一致的 `CC_CORE_HMAC_SECRET`（至少 32 个 UTF-8 字节）。租约有效期 `CC_TEST_LEASE_TTL` 默认 `3600` 秒、上限 `86400` 秒，并保留 AuthMe 和 AuthBridge 登录确认。离线单局和测试赛程依然要求 64 人固定名册。

```bash
run_dir="$(mktemp -d /tmp/cc-observe.XXXXXXXX)" || exit 1
CC_TEST_MODE=resident CC_TEST_ACTION=game CC_TEST_COUNT=48 \
CC_TEST_IDENTITY_MODE=offline CC_TEST_CORE_AUTO_SESSION=true \
CC_TEST_CORE_SESSION_MODE=observe CC_TEST_TICK_GOVERNOR=true \
CC_TEST_VERIFY_UX_PROBES=true CC_TEST_SPECTATOR_PROBE=true \
CC_TEST_STOP_FILE="$run_dir/finished" CC_TEST_REPORT="$run_dir/report.json" \
npm run connect
```

`OBSERVE` 会话按 `CC_TEST_COUNT`、`CC_TEST_PREFIX` 和 `CC_TEST_START_INDEX` 生成名册（cc-web 模式下保留 0 到 63 的槽位上限）。需要额外外部观众时，编排器可以用 `lease-token` 往原会话追加 `specbot00` 到 `specbot07`，再另起一组 `CC_TEST_CORE_AUTO_SESSION=false`、`CC_TEST_ACTION=spectator-probe` 的观众客户端，全程只留一个协调进程负责调速。

沙箱提供四类辅助能力：

- **自适应调速器（`CC_TEST_TICK_GOVERNOR=true`）**：每 5 秒采样一次 CPU、负载和 Paper `mspt`（也可按 Core 遥测估算 TPS），在 `CC_TEST_TPS_LADDER`（默认 `20,40,60,80,100`，受 `CC_TEST_MIN_TPS` 和 `CC_TEST_MAX_TPS` 约束；要固定原速基线时把上限设为 20）之间升降档。退出时自动恢复 20 TPS，客户端自动跟随服务端速率、冻结与步进。
- **体验探针（`CC_TEST_VERIFY_UX_PROBES=true`）**：开启短程试走和报告断言。遇到轮间重复传送、短时连续回拉、无障碍移动锁死、倒计时逃逸、计时漂移，或者第二轮起准备加倒计时不足 15 秒，都会直接报错。每人保留最近 128 次传送与 512 条计时样本，计时以服务端 tick 为准，Boss 栏单独记录。
- **淘汰旁观探针（`CC_TEST_SPECTATOR_PROBE=true`）**：选手淘汰转为旁观后会主动尝试交互，结果记入 `spectatorProbeStats`，配合服务端日志核对交互是否被真实拦截。
- **分阶段故障注入**：`CC_TEST_DISCONNECT_PHASES`、`CC_TEST_VOID_PHASES` 和 `CC_TEST_DEATH_PHASES` 接受逗号分隔的阶段子集（含 `SCHEDULE_COUNTDOWN`、`LOADING`、`INTRODUCTION`、`PREPARATION`、`COUNTDOWN`、`PROGRESS`、`HELD_INTERMISSION`、`END`）。断线默认覆盖全部 Bot，可以用 `CC_TEST_DISCONNECT_BOT_LIMIT=4` 限制前 4 人；虚空和死亡由协调进程注入，`CC_TEST_CHAOS_BOT_LIMIT` 默认为 1，事件写入 `chaosEvents`。安排多阶段故障时尽量错开阶段，避免同一名 Bot 还在重连就错过下一个注入点。

## 断言与复核

汇总完所有 worker 报告后，协调进程按四步执行全场断言：

1. 先逐分片检查退出码、精确名册和每名客户端的终态，再合并逐人记录，对 `CC_TEST_EXPECT_*` 在全场级别统一校验一次。同一轮的动作和服务端反馈允许分散在不同分片里凑齐。
2. 受管 `game` 模式且锁定单游戏时，自动启用 `WAITING,PROGRESS,END`、矩阵 `mechanism`、`signatureActions`、`serverEvidence` 和至少一条 `END` 阶段的真实计分板更新；显式传参可以逐项覆盖。手工 `window` 模式要自己传 `CC_TEST_EXPECT_PHASES`；锁定单游戏并要求 `PROGRESS` 时默认检查机制和特征动作，想查服务端反馈要再传 `CC_TEST_EXPECT_SERVER_EVIDENCE`。
3. 要求 `PROGRESS` 时，该阶段的机制、动作和反馈计数都必须大于 0（例如宾果飞速核对 `task-progress`、`move-ground,use-item,entity-interact` 和 `item,scoreboard`，可用 `CC_TEST_EXPECT_MECHANISMS`、`CC_TEST_EXPECT_ACTIONS`、`CC_TEST_EXPECT_SERVER_EVIDENCE` 覆盖）。存在游戏矩阵且要求 `END` 时，该阶段必须收到真实 `scoreboard_score`；还可以用 `CC_TEST_EXPECT_SCORE_PACKETS` 设包数下限，用 `CC_TEST_EXPECT_SCORE_OBJECTIVE` 指定必现计分目标。
4. `CC_TEST_EXPECT_RECONNECT_PHASES` 校验每个目标阶段都有重连记录，且前后 UUID 一致、世界恢复就绪（受管固定玩法会自动按断线注入阶段补齐重连期望）。`injectedDisconnects` 只在实际触发断线时递增，`reconnects` 只在实际发起重连时递增；窗口结束立即取消等待中的重试并屏蔽旧连接回调（见 [三阶段重连](../../docs/05-validation/07-bingo-regression.md#三阶段重连)）。

全场断言通过后，还要按人和轮次抽查 `phaseTransitions`、`scoreHistory`、`uuidHistory`、`playLogins` 与重认证。客户端计分板只证明显示链路正常，真实入账和世界交还必须结合 [Bingo 回归与排障](../../docs/05-validation/07-bingo-regression.md) 核对服务端与数据库。

## 多场回归套件

多场回归套件只能跑在专用隔离服上。开跑前必须关掉所有外部同步，准备好可丢弃的地图、空赛事数据库和 68 个已获准登录的离线测试身份。

套件会自动申请签名 `OBSERVE` 租约，并执行 `cc team test --confirm`（前 64 人编成 16 队，最后 4 人留作外部观众）。运行过程中会改队伍、调 tick rate、发游戏命令并写成绩，`championship` 还会清空本届积分、撤销、重赛和导出。结束租约不会自动还原队伍和积分，每次重跑都应从干净快照开始。

### 一次性准备

在仓库根目录用项目 JDK 25 和 Node 24 编出测试观察器。Maven 只在测试源码阶段编译它，生产插件里不含这个类：

```bash
mvn -pl core/core-plugin -am test-compile
cd harness/protocol-client
npm ci
npm run observer -- /tmp/SuiteObserver.jar
```

把 `/tmp/SuiteObserver.jar` 放进隔离 Paper 26.3 的 `plugins/`，和配套 Core 一起加上 JVM 参数 `-Dcc.test.suite=true` 启动。同时开启 Core 的 `test.enabled`、受控 RCON、签名租约、AuthMe/AuthBridge 确认链路以及 `strict-spectator-rule: true`。观察器依赖 Paper 26.3 实体实现，只接受控制台命令且只操作持有效租约的对象，严禁装到生产服或 Folia 上。

隔离服的地图与容量基线：

- 准备 `world` 大厅、本地宾果飞速的 `bingo` 世界和默认旁观菜单。
- 满编套件需要 8 个斗战方框、跑酷追击和激光方盒副本，16 条人机验证赛道、16 间合成盛宴餐厅和 16 个匹配赛建基地。
- TNT飞跃、去到另一边、斗战方框的正式轮换各至少配置 3 轮。
- 涉及远端宾果飞速和日常速通猎人时，接入代理和隔离世界服（建议把隔离服 `hunter-freeze-seconds` 调到 `5`），并打开两端测试开关与日常队列。

在调用环境里注入 `CC_TEST_PASSWORD`、`CC_TEST_CORE_RCON_PASSWORD` 和 `CC_CORE_HMAC_SECRET`（与隔离 Core 的 `leaderboard-sync.hmac-secret` 一致，用 `cc-test-lease-v1` 派生租约密钥，租约协议的服务器 ID 固定为 `cc-core`，不要写进命令行）。按需用 `CC_TEST_HOST`、`CC_TEST_PORT`、`CC_TEST_CORE_RCON_HOST`、`CC_TEST_CORE_RCON_PORT` 指定地址。

### 套件命令与参数

在 `harness/protocol-client` 下执行。先按下方 `--maps` 的说明准备本地地图清单。将 `TEST_SERVER` 设置为隔离服的根目录。没有本地数据库文件时可省略 `--sqlite-db`。

```bash
npm run suite -- --suite=spectator --maps=./maps.json --host=127.0.0.1 --port=35565 --rcon-host=127.0.0.1 --rcon-port=35575 --report-dir="$(mktemp -d /tmp/cc-spec.XXXXXXXX)" --sqlite-db="$TEST_SERVER/plugins/ChampionshipsCore/state/championships.db"
```

| 快捷命令 | 覆盖内容 |
| --- | --- |
| `npm run suite:four-teams` | 4 队 16 人投票、3 轮双场、全部多队游戏、三项前二决赛与 16 人日常速通猎人 |
| `npm run suite:eight-teams` | 8 队 32 人投票、7 轮四场、8 赛道与 8 餐厅、故障抽查、决赛与 16 人日常速通猎人 |
| `npm run suite:sixteen-teams` | 16 队 64 人投票、三项配对各 15 轮八场、全部多队游戏（空岛乱斗需选用容量足够的地图）、三项前二决赛与 16 人日常速通猎人 |
| `npm run suite:extreme-rosters` | 5 队轮空、5 队与 8 队非满员阵容、单人对三人决赛、2 / 3 / 5 / 7 人日常速通猎人 |
| `npm run suite:ux` | TNT飞跃与去到另一边轮间移动、单次到达、第二轮起 17 秒倒计时与客户端异常 |
| `npm run suite:all-games` | 默认 21 项开赛到结算加日常速通猎人（指定冰霜猎手地图后共 23 项），原速 20 TPS 与自适应加速各跑一遍，另跑 12 队和 10 支非满员队 |
| `npm run suite:faults` | 按遥测阶段注入断线、虚空与死亡，核对同轮或次轮落点、装备、动作、连续位移和战斗计分 |
| `npm run suite:championship` | 64 人封盘投票与揭晓、6 项正式赛、第 2 项撤销并重赛、榜单、导出和决赛 |
| `npm run suite:spectator` | 旁观命令、GUI、掉线重连、换场、物理隔离、三类跨轮跟随与严格模式决赛 |

常用附加参数：

- `--dry-run`：只打印执行计划，不连服务端也不写报告，适合配合 `--maps` 和 `--only` 离线核对。
- `--only=<选择器列表>`：按原顺序只跑指定子集，例如 `--only=game-battlebox,event-tntrun` 或 `--only=daily-minehunt`；`championship` 整届赛不允许截断。
- `--maps=/path/maps.json`：为单局和队伍规模套件中的本地游戏填写已发布的注册名（如 `{"battlebox":"test_arena"}`）。离线预览可省略。人机验证与霜冻纷争分别通过 `CC_ROBOT_MAP` 和 `CC_CONQUEST_MAP` 读取对应修订的 `map.yml`，文件中的 `name` 必须与注册名相符。未指定场地的正式赛仍用服务端正式图池，不要往地图文件里写密钥。冰霜猎手没有默认发布图，只有通过 `--maps` 显式指定后才会编进计划。
- `--sqlite-db` 与 `--export-dir`：只读核对有效积分，并与本次导出的 JSON 逐项得分及总分交叉比对（传 `--export-dir` 时必须同时传 `--sqlite-db`）。

每次运行都要用全新的报告目录，产物包含三个文件：`results.json`（阶段、断言、错误、逐 tick 计数、TPS 与 `protocol` 增量）、`events.jsonl`（协调指令、遥测与快照）和 `clients.json`（68 份逐人报告）。`finished` 只是停止信号，结果一律以退出码和断言为准。跑失败时，先查 `cc game test --json status`、活动比赛和 tick rate，再恢复隔离快照。观察器统计里，`genericProtection` 记录跨维临时保护，`dirtyLobby` 单独记录永久无敌、错误模式、飞行、碰撞或世界异常。

几项运行细节需要提前知道：

- 三组队伍规模套件在王牌竞速、龙蛋狂欢、TNT飞跃、空岛纷争和空岛乱斗上保持原速 20 TPS。前 6 项正式计分后如果第二、三名同分，隔离套件会按已发布榜单顺序取前两队并把依据写进 `tieBreak`（正式赛事仍由裁判裁定）。组间会重新跑 `cc team test --confirm` 并用 `ccprobe teams` 核对名册，这会清空隔离服赛事积分。
- 套件里人机验证由测试观察器辅助推进关卡和拼合回调，去到另一边走真实抵达入口校验奖励。合成盛宴要跑整套制作动作，需开启 `CC_TEST_ALLOW_WORLD_MUTATION=true` 并用 `CC_TEST_FEAST_MENU` 指定地图和订单池（缺省读内置配置）。
- 远程速通猎人等全员收到 Worker 进行中遥测且猎人解冻后，检查移动、指南针和侧栏，随后猎人发 `cc play leave` 弃权走正常结算。连续两场远程宾果飞速遇到执行端拒绝准入时，套件会自动等待上一代释放并在 90 秒内重试。
- 故障套件在注入虚空或死亡前，先确认客户端已经记下故障前状态。躲避箭重连后调用裁判恢复命令。龙蛋狂欢在平分加时阶段由套件为一名在场决赛选手授予原版屠龙进度，用来核对监听和结算，不代表 Bot 独立屠龙。

### 虚拟地图、侧栏和投票断言

单进程和分片客户端都会自动记录并校验显示协议包。重连时会清掉旧实体和计分板缓存，保留累计证据；套件也会在 `results.json` 里按场次记下 `protocol` 增量。这组检查默认开启，不依赖 `CC_TEST_VERIFY_UX_PROBES`：

- **`players[].virtualMaps`**：按地图 ID 统计 128×128 全帧、局部更新、仅游标更新、像素字节和图标数。滑块地图使用 `1,100,000` 到 `1,101,023`，租赁虚拟地图通道使用 `1,200,000` 到 `1,999,999`。出现越界 ID、越界更新矩形、字节长度异常或发光物品展示框的非法地图组件，直接判失败（不含地图组件的菜单图标单独记账）。合并分片后核对每次引用和增量都有对应的全帧；要求 `PROGRESS` 时，人机验证、宾果飞速、匹配赛建、冰霜猎手和霜冻纷争必须收到各自通道的全帧。给本地协调进程配置 `CC_TEST_WORLD_ROOT=/path/to/isolated/worlds` 后，结束时会递归只读扫描（不跟随符号链接），发现任何残留 `map_*.dat` 立即报错。
- **`players[].hud`**：根据显示目标、分数、重置和队伍包重建实际侧栏，合并 35 毫秒内的刷新。选手和观众都检查行数不超过 15 行、没有未展开的花括号和旧颜色码；`PROGRESS` 阶段的观众指标不能出现空白占位“无”或“—”。每场必检选手侧栏，旁观套件同时必检观众侧栏。ActionBar 校验以 `│` 分隔的两个非空槽位，记入 `dual` 和 `lastDual`。
- **投票遮罩与揭晓（`suite:championship`）**：重置后在原速跑一次完整正式投票（使用默认中文 `boards.voting`，确认 TNT飞跃、斗战方框、匹配赛建和跑酷追击都有可投地图，公开期不少于 6 秒、封盘期非零且总时长不超过 120 秒）。64 席按 30、20、10、4 票投出，全部 68 个客户端都必须看到 `64/64`、四行票数、封盘问号、8 次减速揭晓、TNT飞跃胜出以及大厅恢复，并核对 Title 停留 tick、到达时间中位数和双槽提示。

## 正式赛纯 Bot 参赛守护进程（Competition Supervisor）

管理员在 cc-web 完成报名、席位确认和纯 Bot 分队后，Bot 主机通过 `npm run bot:supervisor` 运行 `fleet-supervisor`，按已确认清单拉起各队工作进程（满编 16 支四人队共 64 席）。正式守护进程不能替管理员增删报名，也不使用任何测试租约或测试控制命令。

守护进程只持有 BOT 域密钥 `CC_BOT_HMAC_SECRET`（固定客户端 ID `cc-bot`）。Compose 环境下默认请求 `http://cc-web:3000`，可以用 `CC_BOT_WEB_BASE_URL` 覆盖；跨主机必须走 HTTPS，直接运行时只在受信任内网 HTTP 下才允许显式设 `CC_BOT_WEB_ALLOW_INSECURE_HTTP=true`。运行时接口都在 `/api/internal/bot-runtime/` 下，包括 `manifest`、`credentials`、`outbox-status`、`deactivate` 和 `heartbeat`。

代理地址由 `CC_BOT_MC_HOST` 和 `CC_BOT_MC_PORT` 指定，默认值为 `proxy` 和 `25565`。Compose 使用 `CC_BOT_NETWORK` 指定已有外部网络，默认名为 `game`。人机验证和霜冻纷争的地图配置可通过本地 Compose 覆盖文件只读挂载，`CC_ROBOT_MAP` 和 `CC_CONQUEST_MAP` 使用容器内路径。

### 主机部署

在仓库根目录调用交付脚本 [tools/cc-bot](../../tools/cc-bot)（默认源码目录为 `harness/protocol-client`，可用 `--source DIR` 覆盖）。部署前必须用 `--production <目录>`（或环境变量 `CC_BOT_PRODUCTION_DIR`）指定生产目录，并提前备好权限为 `0600` 的 `.env`，里面包含至少 32 个 UTF-8 字节的 `CC_BOT_HMAC_SECRET`：

```bash
tools/cc-bot check
tools/cc-bot deploy --production <目录> --adopt
tools/cc-bot status --production <目录>
tools/cc-bot logs --production <目录> --no-follow
```

`deploy` 会依次跑镜像内单测、源码同步、Compose 校验、镜像构建并等健康检查就绪。只有完全相同的待发布源码刚刚单独通过检查时，才允许加 `--skip-checks`。第一次接管同名但内容不同的文件时要加 `--adopt`；之后脚本按 `.cc-bot-source-manifest.json` 校验变更，发现生产侧冲突会安全中止，同时保护本地 `.env`、`maps.json`、`map.yml`、Compose 覆盖文件、报告、依赖、Git 目录和 `release.json`。

`logs` 默认跟随最近 100 行。下线服务前先排空，再执行 `tools/cc-bot stop --production <目录>`；清理带调试标签的临时容器用 `tools/cc-bot debug-clean`。

### 常用运维命令（`cc-botctl`）

在部署目录运行 `bin/cc-botctl`。除 `preflight` 外，其余命令都通过本机控制套接字和运行中的监督进程通信：

| 命令 | 使用时机 | 核对结果 |
| --- | --- | --- |
| `bin/cc-botctl preflight --strict` | 启动前核对配置（可选 `--network`、`--squads=16`） | 预检通过且分队规模与计划一致 |
| `bin/cc-botctl status` | 日常只读巡检 | 查看各队状态、当前比赛、连接与休眠情况 |
| `bin/cc-botctl reconcile` | cc-web 阵容清单更新后 | 主动拉取已确认清单并按队核对差异 |
| `bin/cc-botctl hibernate --auto` | 决赛阶段释放闲置资源 | 只把符合条件的非参赛队切为 `HIBERNATED` |
| `bin/cc-botctl hibernate <队伍键>` / `wake <队伍键>` | 针对单队手工休眠或唤醒 | 核对目标队伍键，保护活动比赛不被误断（省略目标会扩大范围） |
| `bin/cc-botctl drain` / `stop` | 赛后排空或停机维护 | 确认分批错峰离服、工作进程退出、临时凭据停用与最后一次心跳 |

### 运行准则与资源回收

- **凭据与休眠边界**：监督进程拉清单、拿临时凭据并确认 AuthBridge 同步进度后再经代理进服，临时凭据只放内存不落盘。切进 `HIBERNATED` 会释放闲置队伍工作进程；队伍进入非决赛活动或收到唤醒指令时自动拉起。不要默认所有轮间都会自动休眠，应按队查状态。
- **正式 HUD 与反作弊豁免**：正式 HUD 状态通过 `cc:bot_state` 发给已核验身份。`VulcanBotExemptionBridge` 和外部 `CCAntiCheat` 只信任服务端权威身份，严禁按用户名或客户端自报信息给豁免；旁观冲刺兼容性需要单独联调。
- **确定性物理与投票纪律**：严格按 20 Hz 确定性物理步进，完成登录且确认服务端传送后才发移动包（换世界或重连重新等待），双座载具只有驾驶者发控制包。投票按窗口 ID 和 `window.revision` 去重；场内有真人队伍时正式 Bot 自动弃权，全 Bot 赛按策略投票，绝不靠拉高发包频率抢交互。
- **区块内存控制与多轮验收**：客户端用 `detachChunkBytes` 把区块切片从大缓冲里分离，用 `WorkerChunkPool` 共享不可变底图并隔离客户端局部修改。换世界时释放列并收缩未引用缓存，回厅和退出时清空无引用区块（采样时和 Folia 的票据、代次指标分开看）。每轮验收要求 `moved too quickly` 和载具控制重置都为 0，没有重复投票和凭据残留；多轮回厅后对比 RSS、堆外内存、共享块引用和工作进程数。断线恢复和显隐细节另按 [逐游戏重连表](../../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) 与 [旁观与玩家可见性验证](../../docs/05-validation/02-spectator-visibility-validation.md) 核查。
