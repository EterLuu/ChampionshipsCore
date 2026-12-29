# Championships World Worker

World Worker 是运行在独立 Folia 26.3 build 5（生产节点 `worker`）上的远程世界游戏服务端，单进程同时提供 `bingo` 和 `minehunt` 两个独立槽位（每槽同时最多运行一场，正式与测试共用本游戏槽位；速通猎人仅接受自由游玩名册）。跨服消息机制与 Redis 流见 [worker 跨服架构](../../docs/01-getting-started/02-world-remote-architecture.md)。

## 代码结构

`WorldWorkerPlugin` 是唯一启动入口，子包均位于 `ink.ziip.championshipscore.worker` 下：

- `config` / `command`：配置文件解析升级与管理命令（`/cc world reload`、`/cc game stop`）。
- `session` / `storage`：场次索引、名册、时钟、轮间交接、磁盘占用日志与本地事件 outbox。
- `world` / `seed`：同种子三维度世界组管理、进程内热换代、安全散布和种子筛选。
- `routing` / `spectator` / `presentation`：玩家到达、离场、Folia 异步复活回退（`WorkerRespawnFallback`）、观赛显隐、冻结侧栏、菜单和队色发包。
- `preparation` / `runtime.bingo` / `runtime.minehunt`：准备阶段与两款游戏的 `WorkerGameRuntime` 实现（完整跨模块包分布见 [世界游戏包结构](../../docs/04-development/01-development.md#世界游戏包结构)）。

## 运行要求与安装升级

- **环境**：Java 25、Folia 26.3 build 5、PacketEvents 2.14.0、配套 ChampionshipsCore、Redis 和支持 BungeeCord 插件消息的代理（推荐安装 Chunky 加速预热，PlaceholderAPI 可选）。
- **常驻等待世界**：准备独立常驻主世界（如 `level-name=world`），预留足够内存和磁盘承载两场比赛及换代期间短暂共存的新旧三维度世界。

从仓库根目录构建：

```bash
mvn -B -ntp -pl world/world-worker -am package
```

产物位于 `world/world-worker/target/championships-world-worker-2.0.0-SNAPSHOT.jar`（首次启动默认 `enabled: false`，核对配置后再开启）。升级生产节点 `worker` 时，核对 `plugins/` 下已安装的精确文件名，只把同名新包放入 `worker/plugins/update/`，并严格按 [三服滚动升级](../../docs/03-operations/01-deployment-and-migration.md#三服滚动升级) 检查三服 0 人后重启验收。

## 配置

完整默认文件见 [config.yml](src/main/resources/config.yml)（v2 结构，由 `ConfigUpgrade` 校验升级）：

- `worker-id` 默认 `world-1`（须与 Core 的 `world-games.worker-id` 一致），`proxy.return-server` 默认 `cc`（填代理注册的 Core 服务名）。确认需要远程执行的游戏已在 Core 的 `world-games` 下设为 `REMOTE`。
- `slots.bingo.world` 和 `slots.minehunt.world` 与 Core 使用相同的三维度结构（`overworld`、`nether`、`end` 各自配置 `border` 直径与 `pregen-radius` 预生成半径）。启动挂载读本地设置，开赛以 Core 清单为准。`cc.admin` 执行 `/cc world reload` 可立即更新空闲槽边界（预热半径从下次建代生效），推荐直接在 Core 用 `/cc admin world border` 统一调整，见 [世界游戏执行与调参](../../docs/03-operations/01-configuration-reference.md#世界游戏执行与调参)。
- 种子筛选配置在 `seed-filter`（默认文件 `.world-seed`）。本地日志、待发事件和测试回执统一存放在 `slots/<slotId>/{matches,outbox,test-releases}`（由 `WorkerStorageMigration` 维护）。

## 双槽运行、复活与展示

- **槽位隔离**：`bingo` 与 `minehunt` 各自消费本槽命令流并回报事件流，共享回程心跳检测。等待世界禁伤害、破坏、交互与传送门；Tab 保留本服全员，实体显隐、聊天、队聊、观赛与侧栏严格按场隔离。管理员可用 `/cc game stop bingo --confirm` 或 `/cc game stop minehunt --confirm` 精确停场。
- **复活与可见性**：`WorkerListener` 遇到死亡或零血量连接先走原生重生，`WorkerArrivals` 与 `WorkerPlayerRecovery` 核对 UUID、槽、场次和代次后传送到有效落点再设模式发装备；`WorkerVisibilityManager` 和 `SpectatorProtocolGateway.teleportAsync` 遵循真实旁观模式投影、完整 Tab 和 Blink-Cut 契约（见 [逐游戏重连表](../../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)）。
- **冻结展示**：两款游戏共用 `WorldMatchPresentation`，消费 Core 下发的 `PresentationBundle`（含 `presentation.theme.*`、`ThemePalette`、任务文本、观战控件、玩家列表与原生 `{...}` 侧栏），详见 [跨服任务与卡片资源](../../docs/04-development/09-presentation-resources.md#跨服任务与卡片资源)。
- **Bingo 散布**：每队共用 `scatter-max-tries` 次候选区块加载（默认 32、日常 40，全局最多 4 并发），单块最多扫 256 列且队间保持间隔；全部失败或加载报错则中止比赛，绝不回落公共出生点（详见 [Bingo 开发准则](../../docs/04-development/10-bingo-development.md)）。

## 成对升级与恢复

1. 升级前按 [升级与回退](../../docs/01-getting-started/02-world-remote-architecture.md#升级与回退) 排空两端流与交还。重启恢复时 Worker 会先重放 `slots/<slotId>/outbox/`，再核对活动 `matches/<matchId>-<epoch>.claim`（中断对局直接走中止交还，不续赛）。
2. `matches/settled/*.receipt` 是防止旧 `PREPARE` 重入的长期去重凭据，不要当作临时缓存清空。
3. 测试场次中止时，Core 在 `ABORT` 中携带已撤销测试 UUID，由 `WorkerRoster` 和 `WorkerReturnRouter` 对这些连接直接断开（不等回程心跳），详见 [受管测试会话](../../docs/05-validation/07-bingo-regression.md#受管测试会话)。

## 世界重置接入

生产启动时用仓库自带监督脚本 [world-reset-loop.sh](../../scripts/world-reset-loop.sh) 包装 Folia 启动命令：

```bash
bash world-reset-loop.sh -- java -jar folia-26.3-5.jar --nogui
```

换代与重启机制：

- 每代按同种子创建 `<游戏>_g<N>`、`<游戏>_g<N>_nether`、`<游戏>_g<N>_the_end` 三个维度，两槽共享低 TPS 自动延后的预热队列；空闲时每槽仅留一代，赛末人员撤离后在进程内异步建新代、三维度全就绪后整组切换，旧代确认无玩家、无区块票据、无活动区域后在全局线程关闭并校验 `.cc_world_managed` 标记后清理（同步删除对应的 `plugins/Chunky/tasks/<维度名>.properties`），常规换代不重启 JVM。
- 预热完成后主世界写入 `.cc_world_ready` 凭据（开赛、进人或换代立即撤销）。空闲重启时自动复用每槽最新完整空闲代，清理残缺或已用旧代（保留未打标或符号链接目录）。
- 仅在出现挂载失败、关闭失败或长期无法排空，且双槽均空闲、全服 0 人时，插件才写入 `.cc-world-restart` 请求监督脚本自动清理并重新拉起；普通停服只做清理后直接退出。

## 常见故障排查

| 现象 | 优先排查项 |
| --- | --- |
| Core 收不到 `READY` | `enabled`、`worker-id`、Redis 命名空间、pending/DLQ 与世界加载日志 |
| 玩家未转服或不开赛 | 代理服务名、`proxy.channel`、清单名册、`START_COMMIT` 以及必到玩家的 `PLAYER_ARRIVED` |
| 准备期中止 | 区分 `team-scatter-prepare-failed`（区块加载/磁盘/地形耗尽）与 `team-scatter-teleport-failed` |
| 结算后无法回大厅 | `proxy.return-server`、代理通道、Core 登录就绪及 `<namespace>:world:lobby:<workerId>` 的 TTL 续期 |
| 第二局被拒或旧世界未清 | 对齐活动 `*.claim`、三维度 UUID、`.cc_world_managed`、`RELEASED` 和 Core `workerReleased`（确认正式赛是否正等相邻轮交接） |
| 帧率下降 | 查 Folia 各 region 的 MSPT、实体与区块分布及磁盘生成延迟，参考 [容量验证](../../docs/05-validation/03-bingo-performance-validation.md) |
