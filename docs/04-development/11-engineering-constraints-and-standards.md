# 开发规范与约束

本页汇总 ChampionshipsCore 在模块依赖、配置修订、满编容量、教学准入、旁观瞬移、断线重连、正式 Bot 和发布验证方面的硬性规范。静态检查、原生隔离回归和生产验收三者互相独立，不能互相替代。

## 一、依赖与代码归属

根 POM 加 13 个子模块共 14 个 Maven 项目，协议客户端 `harness/protocol-client` 使用 Node 24 独立维护：

| 分层 | 职责与依赖方向 | 禁止事项 |
| --- | --- | --- |
| `shared/*` | `common`（值对象与协议）、`redis`（连接与流）、`platform-bukkit`（跨服共享 Bukkit 能力） | 不得依赖 Core 运行时、具体游戏或 Worker 插件 |
| `core/*` | 严格单向：`core-plugin` → `core-games` → `core-runtime` → `core-spi` | SPI 与运行时不得反向引用具体玩法（含全限定名、静态导入、`instanceof` 分支） |
| `world/*` | `bingo-rules`、`minehunt-rules` 供两端共用，`world-worker` 为 Folia 执行端，`world-loadtest` 仅用于隔离压测 | Worker 根包只留 `WorldWorkerPlugin`；不要从 Core 复制第二套判题或结算代码 |
| `auth/*` | `auth-bridge` 对接 Paper 与 Core SPI，`auth-proxy` 对接 BungeeCord 与身份协议 | 身份核验与比赛资格分离，禁止靠名字猜账号类型 |

代码组织与编码规范：

- 遵守 `scripts/check-source-layout.py` 的 `DOMAIN_ROOTS`；游戏根包只放注册用 Manager，其余按职责分子包；JUnit 和测试夹具放本模块 `src/test/java` 同包下，跨模块集成测试放 `core/core-plugin` 根包或 `integration` 包，禁止在 `src/main/java` 写 `@Test`。
- 内部服务一律通过 `RuntimePlugin` 和构造注入获取，禁止内部调用 `ChampionshipsCore.getInstance()`；对外保持供 CCAntiCheat 使用的静态入口、管理器和队伍返回类型以及 `getPrepareSessionManager()` 的二进制兼容（见 [开发指南](01-development.md#外部二进制契约)）。SQL、连接和 DAO 只归 `database` 包。
- 生产 Java 代码（含注释、字符串和日志）禁止出现中文字符，文案统一归 YAML 资源；禁用旧式 `§`/`&` 颜色字面量，仅在 `LegacyText` 与 `RichMessageFormat` 边界转换；代码风格统一用 Google Java Format（AOSP 四空格）和 Ruff。
- 本地副本由 `ArenaSlotManager` 统一管理，单局状态归 `MatchSession`（通过 `EventScope` 绑定事件），任务调度交给 `PhaseGraph`、`RoundTasks`、`SlotLifecycle`、`GameMapLifecycle` 和 `PlatformScheduler`，禁止在场地或会话中直接调 `BukkitScheduler.runTask*`。复用场地前必须确认原 `GameRun.restoration()` 成功。

## 二、配置、坐标与修订

所有受管 YAML（Core 六份配置、本地地图与教学、模板与材料清单、AuthBridge、AuthProxy、WorldWorker）首两行固定为：

```yaml
dont-edit-this:
  version: 2
```

1. **顺序升级与原子落盘**：`ConfigUpgrade` 以版本 2 为基线按 `v -> v+1` 在内存中升级并同目录原子替换，版本缺失、非整数或越界直接拒绝加载，保留管理员自定义值和密钥。
2. **结构化局部坐标**：路径经 `PluginPaths` 访问，坐标经 `ConfiguredLocation` / `LocationConfig` 读写有序映射（点位 `{x, y, z, yaw, pitch}`，向量 `{x, y, z}`，位置 4 位小数、角度 2 位）。只有 `config.yml` 的 `lobby.location` 带 `world` 字段；21 项本地模板草稿、发布版、教学点和 BuildMart 材料清单均不写世界名或网格偏移，运行时由 `BaseGameConfig.runtimeView` 绑定世界并平移一次 X/Z。玩家 PDC 返回点归 `LobbyReturnLocations`。
3. **发布修订只读**：`templates/<game>/<map>/revisions/rev_<N>/` 整树只读，严禁原地修改或经硬链接回写。内容修改通过 `TemplateEditorTarget`（`/cc map edit`、`/cc map create --clone` 或控制台 `cc admin map-upgrade`）走新修订，世界区块升级走 `/cc map upgrade-world`，回退走 `/cc map rollback`。
4. **刷盘复验**：发布前必须完成副本同步、配置校验以及区块和 `world/entities/*.mca` 落盘再交由 `MapTemplateStore.stageRevision()` 暂存；验收时挂载独立副本核实磁盘状态（批量扩容通过 `sealUpgrade` 自动重挂校验，详见 [世界虚拟化契约](05-world-templates-and-virtualization.md)）。

## 三、满编容量与几何验收

正式赛常规地图池按 **16 队 × 4 人 = 64 席** 交付验收（双队副本需 8 副本，独占赛道/餐厅需 16 个；决赛按两队，速通猎人不进正式池）：

| 关口 | 校验逻辑 |
| --- | --- |
| 启动或 `/cc admin reload --confirm` | `FormalMapAudit` 检查 `games.<PascalCase>.formal-maps`（有队按登记名册，无队按 16/4/64 模拟），记告警不阻断无关游戏 |
| 自动选图与投票 | `FormalCapacityCheck` 按登记队数、单队最大人数、总席位和启用物理区严格拦截，容量不足拒绝自动开赛，不踢离线队员凑数 |
| 管理员点名地图 | 仅显式传入地图注册名时允许记录 `WARNING explicit map override` 并覆盖容量告警（配对可分批等待前批恢复，`TeamLaneVenue` 可循环分配）；缺图、未发布、占用冲突、非法分区和玩法硬限制仍不可绕过 |

`SubArenaScalingPolicy` 每轮解析物理分区（网格默认 `ceil(队数 × 可用区数 / 16)`，`all` 全选并校验，显式编号从 1 起保序），运行期预热、边界、机制和观战仅使用 `activeSubArenas`。三项重点几何验收标准：

- **HotyCodyDusky**：显式 `ceiling-offset` 优先，否则取各盆出生/道具/陨石最高相对 Y 向上取整加 16（无正值取 12）；`HotyCodyDuskyPrepareFlow` 校验出生点低于限高且高于 `safe-floor-offset`；`BasinMechanisms` 只复制白名单持久实体（`MARKER`、`BLOCK_DISPLAY`、`ITEM_DISPLAY`、`TEXT_DISPLAY`、`INTERACTION` 及对应 `elevator`、`trap.quicksand.*`、`item_spawner`、`meteor_spawner`、`furniture.lost_artifact` 机制树），重复同步不增数量。
- **TGTTOS**：`StartCells` 校验脚底实心支撑及脚、头两格净空，正式图至少 64 个独立安全格。
- **SkyWars / SkyBlockle**：四人笼统一使用 `Material.GLASS`（3×3 底板、下方 3×3 实心落地、5×5 三格高墙），全部落在 `clearGlassCage()` ±5 清理范围内；半径 90 地图可走外缘控制在 R ≤ 87（`SkyUpgrade` 仅处理指定目标图）。

## 四、先传送后设模式

`GamePreparation.startIntroduction()`、`ParticipantRecovery.beforeStart()`、`WorkerPlayerRecovery` 以及三项交互教学（`FeastLesson`、`RiptideIntroductionRun`、`LaserBoxIntroductionRun`）在首次入场和重连时均先将玩家传送进目标世界，确认抵达后再设游戏模式和装备，避免离开大厅 `WorldGuard` 的 `game-mode` 区域时覆盖目标模式。`SpectatorManager.protectViewerMode()` 在 `PREPARATION` 保护受管介绍旁观。`LaserBoxIntroductionSession` 允许多个双队场地并发共用四道，占位跨对统计、事件按各自 `participants()` 隔离。

## 五、旁观、瞬移与原子复活

- **真实模式与投影**：比赛旁观者在服务端一律为真实 `GameMode.SPECTATOR`（由 Core `SpectatorManager` 或 Worker roster/registry 拥有，`SpectatorStateService` 管状态，`SpectatorProtocolGateway` 向客户端投影 `ADVENTURE`）；原版手动旁观保持独立不获比赛资格；所有玩法入口和定时任务均查 `isGameplayParticipant` 或 Worker 等价接口。
- **双向显隐与完整 Tab**：`PlayerVisibilityManager` 和 `WorkerVisibilityManager` 按查看者双向重算，保留 `PlayerVisibilityPolicy` 原有正常玩家规则（`ScopedLocatorBar` 仅用于烫手鳕鱼与跑酷追击）；Tab 对所有人保留全部在线玩家和签名头像资料。
- **Blink-Cut 与原子复活**：同世界距离 ≥ 3.0 格（`BLINK_DISTANCE_SQUARED = 9.0`）的传送经 `SpectatorProtocolGateway.teleportAsync` 走销毁 + `VisibilityMatrix` 拦截插值包 + `PlayerTrackingSnapshot` 重建流程；定时复活走 `RespawnAndSpectateTrait.restore` 和 `SpectatorManager.respawnParticipant`，先保持隐藏清速度传送，落地设模式发装备后再显身并应用 `TimedPlayerGlow`。
- **连接退休**：退场先清游戏和旁观，网关在 `EventPriority.MONITOR`（加 `PacketEvents` 断开兜底）于同一锁内按连接对象退休旧连接，锁内禁止调 Bukkit 或发包。完整细则见 [旁观契约](03-spectator-visibility-contract.md)。

## 六、死亡、离线与重连裁定

1. 在 `PlayerDeathEvent` 内同步写入死亡归因、淘汰或冷却截止点（幂等防重入），绝不把尸体坐标记作回场点。
2. Core（`GameManagerHandler.initializeOnlinePlayer`、`ParticipantRecovery`）和 Worker（`WorkerListener`、`WorkerArrivals`、`WorkerPlayerRecovery`）重连前均先检查 `player.isDead() || player.getHealth() <= 0`，走 `PlayerStateService.revive` 完成原生重生后再恢复角色。
3. 通过 `PlayerStateService` 与 `SpectatorStateService` 的 PDC 标记区分受管状态：本轮仍有效按下表恢复，已结束或无归属则清理飞行、隐身、碰撞、无敌、残留效果和控件返回干净大厅（保留未受管的管理员手动旁观）。`SpectatorSnapshot` 不固化 Paper 跨维临时无敌，有限药水效果只恢复剩余时间。

## 逐游戏重连表

所有重连均以本轮权威账本为准，原生复活只恢复活体，不重置淘汰、完赛、计分或冷却；跨轮后按新一轮准入重新裁定：

| 游戏 | 类别 | 同轮重连与死亡处理 |
| --- | --- | --- |
| `DragonEggCarnival` | 定时 | 原截止时间，首死 5 秒，每次加 5 秒至 30 秒，回队伍平台并核对水晶奖励 |
| `LaserShowdown` | 定时 | 保留死亡截止 tick，回启用分区并恢复武器选择和弹药 |
| `LaserBox` | 定时 | 正赛和教学分别查各自等待状态，续原冷却，回本场出生点或本道，不跨会话补发 |
| `FrostbiteConquest` | 定时 | 续原波次、回场次数与终局限制，恢复队甲和地图 |
| `SkyWars` | 淘汰 | 出场锁定后阵亡或赛中离线按淘汰恢复旁观 |
| `SkyBlockle` | 淘汰 | 同轮不得重新落岛、刷新背包或重获生存分 |
| `BattleBox` | 淘汰 | 死亡、战斗掉线淘汰，脱战离线按剩余状态回笼 |
| `Dodgebolt` | 淘汰 | 淘汰者旁观，存活者掉线暂停，回暂停点待裁判恢复箭权与比赛 |
| `TNTRun` | 淘汰 | 赛中离线或出局留在旁观，禁止再次触发地板 |
| `HotyCodyDusky` | 淘汰 | 赛中离线淘汰，不能重获鱼或回写旧盆 |
| `ParkourTag` | 淘汰 | 追逐者续玩，逃生者出局，禁止虚构捕获者 |
| `RiptideRush` | 淘汰 | 赛中离线或淘汰留观，下一轮重新出场 |
| `FrostHunter` | 淘汰 | 和平期重连回队伍出生点续玩，追猎开始后离线按淘汰留观，冻结中离线仍为冻结者结算 |
| `TGTTOS` | 连续 | 未到达者回起点并恢复赛道装备，已到达者旁观 |
| `AceRace` | 连续 | 恢复圈次、检查点和路段装备，不重复过线 |
| `ParkourWarrior` | 连续 | 恢复检查点和分支工具，完成者仍旁观 |
| `CraftingFeast` | 连续 | 回本队厨房，保留订单和制作进度，教学不记分 |
| `BuildMart` | 连续 | 按基地、工作区或死亡枢纽恢复工具和飞行限制 |
| `IAmNotARobot` | 连续 | 回本队当前房间，按关恢复操作权和道具 |
| `SulfurSoccer` | 连续 | 按试踢、暂停或点球角色恢复站位、珍珠与门将权限 |
| `FrostbiteShowdown` | 连续 | 保留热量和本轮状态，冻结击杀只结算一次，不刷新保护 |
| `Bingo` | 世界 | 核对名册与代次，恢复有效落点、题卡和指南针，不重复提交进度 |
| `MineHunt` | 世界 | DAILY 宽限内恢复阵营，猎人按有效床或锚重生，死亡速通者继续旁观 |

## 七、正式 Bot 与运行预算

- 正式纯 Bot 队伍在 cc-web 报名分队，`bot` 的 `fleet-supervisor` 与 `cc-botctl` 负责拉取确认名单、局间对闲置队执行 `HIBERNATED`（保护决赛队）以及赛后错峰退服并停用临时凭据，不混用测试租约。
- 客户端严格遵守 20 Hz 确定性物理：登录并确认服务端传送后才发移动，双座载具仅驾驶者控制，投票按 `window.revision` 去重，确保 `moved too quickly` 和载具控制重置均为 0。
- `VulcanBotExemptionBridge` 和外部 `CCAntiCheat` 只信任服务端验证的正式 Bot 身份，不放宽普通玩家检测。
- 性能与内存护栏：`VoteManager` 同 tick 合并脏刷新由 `VoteMenu` 重绘避免 O(N²)；Node 客户端用 `detachChunkBytes` 和 `WorkerChunkPool` 防止多轮堆外内存滞留；`RedisConsumerLoop` 区分控制命令（5 秒）与阻塞读超时（`max(10s, block + cmd)`）并带抖动退避。数据库结构见 [数据一致性与交付](08-data-and-delivery.md)。

## 八、提交与发布检查清单

提交前从仓库根目录运行全套静态检查和核心单测（协议客户端先按 [安装说明](../../harness/protocol-client/README.md#安装与离线回归) 安装依赖）：

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts && ruff check scripts
git diff --check
mvn test -Dsurefire.failIfNoSpecifiedTests=false -Dtest=GameTypeEnumTest,FormalEventMapResolverTest,GamesConfigTest,ConfigUpgradeTest,LanguageResourcesTest
(cd harness/protocol-client && npm test)
```

发布前核对：

- 确认依赖方向、ABI、配置升级原子性、文档索引、三张机器校验表和受影响模块测试全部通过。
- 代码发布跑完整构建（`mvn -B clean verify` 或按模块 `-pl ... -am package`），共享逻辑同步验证 Core 与 Worker，涉及发包/反射/Folia 的改动在隔离 Paper/Folia 跑 [旁观验证](../05-validation/02-spectator-visibility-validation.md) 和 64 席回归。
- 生产更新先停准入、排空在途比赛与交还，每次重启前核对 `paper`、`worker` 的 `list` 和 `proxy` 的 `glist` 全为 0，再按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 逐台投放受影响同名包（AuthProxy 替换 `plugins/`，Folia 与 Paper 放入 `plugins/update/`，不覆写运行 JAR、不留备份 JAR）。
