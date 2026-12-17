# Championships Bingo Worker

Bingo Worker 在独立 Folia 服务端执行 ChampionshipsCore 的远程 Bingo：管理世界、玩家状态、任务观察和界面，并向 Core 回传事件。Core 冻结比赛 manifest，负责赛程、数据库和最终积分。

## 要求

- Java 25、Folia 26.3 与 PacketEvents 2.14.0。
- 配套版本的 Core、双方可访问的 Redis。
- BungeeCord，或启用 BungeeCord 兼容 channel 的 Velocity。
- 已加载的主世界、下界和末地，三个维度位于同一主世界目录下。
- 世界根目录和父目录位于同一文件系统，支持创建硬链接。部署方负责停机后接管重置标记，见[世界重置接入](#世界重置接入)。
- 插件数据目录跨进程持久保存。运行账户要能写入 `matches/`、`outbox/`、世界根目录与父目录。

PlaceholderAPI 可选；FastBoard、Redis 客户端和内部共享模块已包含在 Worker JAR 中。服务端与插件版本以当前 POM 和插件描述为准。

远程任务内容使用从 Folia 26.3 原生注册表导出的共同基线：Core 在通配展开后、抽卡前过滤不支持的注册项，冻结 manifest 和 Worker 编译任务时再次校验。物品集合、事件主体、统计、成就和显示物品均须符合该基线；两端支持 26.3 新增内容。本地 Bingo 使用所在服务器的任务池。

## 构建与安装

从仓库根目录执行：

```bash
mvn -B -ntp -pl bingo/bingo-worker -am clean package
```

首次安装时，将 `bingo/bingo-worker/target/championships-bingo-worker-2.0.0-SNAPSHOT.jar` 与 PacketEvents 安装到 Folia 的 `plugins/`。首次启动生成配置时默认 `enabled: false`，`test.enabled: false`；停止服务器后填写配置、准备世界和代理路由，再按部署用途启用 Worker 和测试入口。生产与调试共用时仍只有一个自然世界 ownership slot，不能让正式 Bingo 与测试 Bingo 并发占用同一 Worker。

## 配置

配置文件为 `plugins/ChampionshipsBingoWorker/config.yml` v2。启动时核验 `dont-edit-this.version`，缺少版本或版本不是整数 2 时拒绝加载。请保留 Worker 标识、Redis、路由、世界、超时和转发密钥，按实际主机、代理服务名和世界名合并以下示例。

```yaml
dont-edit-this:
  version: 2
enabled: true
# 生产与调试共用时可设置为 true；默认 false，且不会增加自然世界 slot。
test:
  enabled: false
worker-id: bingo-1
redis:
  uri: redis://redis-host:6379/0
  namespace: championships
  consumer-group: bingo-workers
proxy:
  channel: BungeeCord
  return-server: "cc"
worlds:
  overworld: bingo
  nether: bingo_nether
  the-end: bingo_the_end
  allow-reuse-without-reset: false
```

| 配置 | 含义 |
| --- | --- |
| `worker-id` | 与 Core `bingo.worker-id` 一致；不同实例使用不同 ID |
| `redis.uri` / `redis.namespace` | 与 Core 指向同一 Redis 和命名空间 |
| `redis.stream-max-length` | Streams 近似保留上限 |
| `redis.block-timeout-ms` | 阻塞读取等待时间 |
| `redis.reclaim-idle-ms` / `redis.max-deliveries` | pending 接管与 DLQ 投递阈值 |
| `proxy.return-server` | 代理注册的 Core 服务名，默认 `cc` |
| `worlds.allow-reuse-without-reset` | 正式比赛保持 `false`；`true` 仅供允许复用世界的开发场景 |
| `worlds.seed-filter.*` | 原生群系采样筛选，不创建测试世界或加载区块 |

群系筛选默认半径 2000 格、采样步长 32 格、最多 128 个候选、时间窗 14000 毫秒；实际完成数量取决于资源预算。筛选仅在插件发现需要创建新世界时运行，不会改写已由 Folia 启动加载的世界 seed；Folia 部署应在外部世界准备流程中明确选择 seed。筛选器在初始化时捕获内核的冻结注册表，再为每个候选种子创建独立的原生噪声采样器。在该创建路径中采样器不可用时，`required: false` 可回退随机 seed，`required: true` 拒绝启动。

Core 从 `config/games.yml` v2 的 `games.Bingo`、地图、语言、`config/rules.yml` v2 和 `config/scoreboards.yml` v2 取得任务、计分、时钟、效果、文案及原生侧栏模板，冻结到 manifest。Worker 直接填充本局字段。修改 Core 配置影响新比赛，当前比赛继续使用已有快照。手动和正式赛由 Core 在 Worker 就绪后提交，离线名册成员不阻塞开局；只有日常或测试局的必需玩家触发到达屏障。完整规则见 [生命周期与路由](../../docs/01-getting-started/02-bingo-remote-architecture.md#生命周期与路由)。

`proxy.return-server` 使用 BungeeCord 中的服务名。启用 `ProxyForwardingTicket` 时，在 Worker 与 AuthBridge 设置相同的 `forwarding-ticket.hmac-secret`，按[代理转发凭据](../../docs/01-getting-started/01-auth-deployment.md#代理转发凭据)逐步启用校验。比赛准入、重放和交还见[Worker 开发准则](../../docs/04-development/10-bingo-development.md#远端提交与资源交还)。

## 展示与配置边界

Worker 的 `migrateIfNeeded` 在合并默认值前用 `ConfigUpgrade` 检查 v2 基线。版本变更逐步转换并原子替换。只在本机维护执行环境与连接。区域由 Core 在大厅编辑，位置使用 `{world, x, y, z, yaw, pitch}`。Core 本地模板的世界升级命令不参与 Bingo 世界轮换。

`catalog.games.Bingo` 和 `config/gui.yml` 中的共享按钮由 Core 解析。`PresentationBundle` 携带 `presentation.theme.*` 以及有效的菜单与控件模板，Worker 按局恢复 `ThemePalette`。任务文本、观战控件、队友列表与侧栏都使用冻结资源。MiniMessage 参数单次展开，原生侧栏填 `{...}`。题面或模板损坏时核对配套版本和准备阶段错误，禁止手工改写清单或摘要。参见[展示契约](../../docs/04-development/09-presentation-resources.md#跨服任务与卡片资源)。

## 出生点搜索

每队在分配区和备用区共用 `scatter-max-tries` 次区块加载额度。默认 32 次，日常 40 次。并发不超过四次。区块内最多检查 256 列，先找本队分区，再尝试与现有队伍保持间隔的候选区块。同队复用同一安全点。地形全部不合格或世界加载失败会中止比赛并进入退场，不能用公共出生点补齐。准备阶段掉线重连先回等待区，搜索完成后再统一安置。详细边界见 [Bingo 开发准则](../../docs/04-development/10-bingo-development.md)。

## 成对升级与恢复

1. 按[升级与回退](../../docs/01-getting-started/02-bingo-remote-architecture.md#升级与回退)核对两端版本、语言、数据库和世界布局。代理服务名、面板昵称、容器主机名各自核对。一个 Worker 只指回一个 Core，由这个 Core 持续声明可登录。
2. 旧版有 `test-releases/*.release` 时，先让旧进程完成对应的重建和交还。新版发现这种记录会拒绝启动。不要删除文件绕过检查。
3. 新进程恢复时先重放 `outbox/`，再核对 `matches/<matchId>-<epoch>.claim`。正常占用记录三个维度的 UUID、复用许可、已落盘序号、终态和预留的释放事件。准入被拒的记录保存原因，不占世界。中断的局走中止和交还，不能从上次画面续赛。
4. `matches/settled/*.receipt` 保存已交还的原始事件，防止旧 PREPARE 再次取得世界。它是长期凭据。按活动 `*.claim` 和待发事件判断是否有积压，不能把整个目录当缓存清空。
5. 检查新进程的 `Bingo worker ready`，再启动配套 Core。恢复期间可能需要先完成一次世界轮换。Core 登录就绪后检查回程键续期、未交还场次及两边的消费进度。

### 测试场次的退场

正常 `TEST` 和 `TEST_EVENT` 每轮都返回大厅，等候原名册重新认证。Core 中止时可在 `ABORT` 携带已撤销的测试 UUID。`WorkerRoster` 只接受原场名册的有效子集，重投不能清除已经记录的撤销。`WorkerReturnRouter` 对仍在途的晚到连接也重新核验资格。已撤销者不等回程心跳，直接断开。发出请求后继续核实玩家真实离开，不能提前换世界。

检查退场时把 Core 到场事件、Worker 实际登录、代理离服和最终交还分别计数。中止恰逢转服时，前两者可能不同。若同一 Bot 反复被大厅拒绝，核对原场次、代次、持久预留和当前租约。禁止手改清单或按名字踢人。见[受管测试会话](../../docs/05-validation/07-bingo-regression.md#受管测试会话)。

## 世界重置接入

同一时刻只有一场持有世界。正式赛相邻轮通过经核验的交接直接接续，其余退场均先清理实体、请求回程并等人真正离服。生产保持 `worlds.allow-reuse-without-reset: false`。Worker 封存事件，预留固定的 `RELEASED`，在世界根目录写入 `.championships-bingo-retired`，在其父目录创建同一文件的硬链接 `.championships-bingo-reset`，然后关闭 Folia。

标记采用 UTF-8 三行格式，每行以 LF 结束。

```text
1
<主世界目录名>
<主世界目录名>.cc-reset-<UUID>
```

仓库维护的 [`bingo-reset-loop.sh`](../../scripts/bingo-reset-loop.sh) 在 Linux 下运行，需要 Bash、支持 `mv -nT` 的 coreutils 和可创建硬链接的同一文件系统。把脚本与 Folia 启动命令接在一起，工作目录必须是 Bukkit 的世界容器，即主世界目录的父目录。标记路径固定在该目录。保留实例实际的 Java 参数、代理配置与标准输入。以下仅示意命令结构。

```bash
exec bash ./bingo-reset-loop.sh -- java -jar folia-26.3-5.jar --nogui
```

更新 Worker 时一并核对这份独立的启动脚本。先排空旧交接，确认服务端工作目录与挂载点。在同一文件系统写入新文件，核对执行权限后原子改名，按实例重启。只重启 Java 子进程不会替换已经运行的 Bash。脚本转发 TERM、INT 与 HUP，等子进程退出，正常停服时保留退出状态。没有标记就不搬动世界。

监督进程按以下顺序处理。

1. 等 Java 完全退出并释放世界锁。核对三行格式、主世界名和退役目录名中的小写规范 UUID。两条路径必须是容器内的直接子目录，源为真实目录，目标不存在。内部凭据和外部标记须为同一普通文件的硬链接。内容相同的副本、符号链接、缺少任一凭据或目标已存在均不能授权改名。
2. 将整个主世界根目录原地改名为第三行，保留内部凭据。重新确认旧路径已消失且新位置的凭据仍与标记同源，再执行下一步。改名后、移除标记前中断时，按相同条件恢复，无须重复改名。三维度必须共享一个世界根目录。不能写空、改写或截断外部文件，这会同时破坏内部凭据。
3. 如已离线预热 `bingo.standby`，监督脚本检查它是含普通文件 `level.dat`、不含 `session.lock` 和退役凭据的真实目录。校验通过后移除外部标记，再用 `mv -nT` 原地接入。另有 `bingo_nether.standby` 和 `bingo_the_end.standby` 时只接入目标缺失的维度，不覆盖现有目录。自定义名称使用相应主世界名前缀。没有预热目录时由 Folia 正常生成。监督脚本按凭据时间保留最近 `CC_BINGO_RETIRED_KEEP` 个退役世界，默认 2，0 关闭清理。仅清理目录名与内部凭据完全匹配的退役世界。仅有前缀、符号链接、错误 UUID、目录与凭据不符都不能授权删除。旧部署留下的无凭据目录需由运营者核实归属。
4. 核对维度名保持一致，新三个 UUID 互异且与旧集合无交集。替换进程确认后发布原 `RELEASED`。只换主世界、复用一个维度或互换旧 UUID 都无法完成生产交还。开发环境直接复用须原记录和当前配置都允许。

标记或目录异常时，脚本保留现场并以退出码 74 停止。先比对标记的三行内容、路径类型和内外凭据的设备号与 inode，再核对原场占用与世界 UUID。不要清空标记或手工合成凭据。普通自动重启若未接入监督流程，会重复加载旧世界。需要 seed 筛选或预生成时，应在接收下一场前另行完成。

## 首次联调

1. 在代理注册 Core 和 Worker 服务名，禁止玩家直接选择 Worker，设置连接失败回退 Core。
2. 核对 Redis、世界名和重置流程，确认启动日志无错误。
3. Core 先保持 `LOCAL`；空闲时按 [跨服架构](../../docs/01-getting-started/02-bingo-remote-architecture.md) 配置 `REMOTE`。
4. 用测试队伍走通准备、转服、倒计时、任务、结算和返回。
5. 核对卡片、积分、队伍颜色、完整 Tab、旁观、侧栏、普通聊天和 `/teammsg`。
6. 确认停服、移走旧世界、重启和第二局均成功，按[回归手册](../../docs/05-validation/07-bingo-regression.md)核对失败路径后进行[容量验证](../../docs/05-validation/03-bingo-performance-validation.md)。

## 排障

| 现象 | 检查项 |
| --- | --- |
| Core 等不到 `READY` | `enabled`、worker ID、Redis 命名空间、pending/DLQ、世界加载 |
| 玩家未转服或比赛未开始 | 检查代理服务名、channel、manifest 名册和 `START_COMMIT`；仅有必需玩家的场景检查 `PLAYER_ARRIVED` 及到达超时 |
| 准备期间中止 | 区分 `team-scatter-prepare-failed` 和 `team-scatter-teleport-failed`。先看最内层原因。`No safe Bingo spawn` 给出失败队伍和已尝试区块数。若出现加载错误，核对世界生命周期和调度。若超时，检查新区块生成速度和磁盘。不要用共享落点继续开赛 |
| 任务不计数或重复 | objective 日志、event/completion 序列、Worker outbox 与 Core inbox |
| 两端展示不一致 | 构建版本、重启状态、manifest、共享平台层 |
| 跨服聊天缺失 | Core `instance-id`、Worker `worker-id`、Redis consumer group |
| 结束后无法返回 | 核对 `proxy.return-server`、代理 channel、Core 登录就绪和 `<namespace>:bingo:lobby:<workerId>` 的 TTL 续期。等待超过 10 秒时查回程警告和在线连接 |
| TPS 降低 | 各 Folia region 的 MSPT、实体和区块分布，磁盘与新区块生成 |
| 第二局拒绝或旧世界仍在 | 对齐当前 claim、三维度 UUID、内外凭据、监督进程、`RELEASED` 与 Core 的 `workerReleased`。检查正式赛是否还在等相邻轮交接 |

Redis 故障时保留本地 outbox，恢复后按序重投。公共聊天只保留实时窗口。共享实现、线程约束和升级要求见 [开发指南](../../docs/04-development/01-development.md) 与 [旁观契约](../../docs/04-development/03-spectator-visibility-contract.md)。已有 Worker 按[插件升级](../../README.md#插件升级)将同名 JAR 放入 Folia 的 `plugins/update/`，重启后检查 `Bingo worker ready`。共享代码变化时 Core 与 Worker 成对升级。
