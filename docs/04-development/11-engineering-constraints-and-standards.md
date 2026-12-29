# 工程约束、红线限制与开发规范

本规范定义 ChampionshipsCore 在代码评审、地图验收和上线发布中的共同底线。所有“验收”结论都必须有可复核的证据，静态检查、隔离原生服回归和生产验收三者互相独立，不能互相替代；尤其要区分地图交付时的满编 64 席要求与实际开赛时的当前名册校验。

| 评审关注点 | 对应章节 |
| --- | --- |
| 代码应该放在哪个模块、允许什么依赖方向 | [一、依赖与代码归属](#一依赖与代码归属) |
| 配置怎么升级、地图修订为什么不可变 | [二、配置、坐标与修订](#二配置坐标与修订) |
| 这张图能否发布并承载 64 席满编正式赛 | [三、满编容量与几何验收](#三满编容量与几何验收) |
| 玩家入场与教学何时切模式、何时显身 | [四、先传送后设模式](#四先传送后设模式) 与 [五、旁观、瞬移与原子复活](#五旁观瞬移与原子复活) |
| 死亡或断线重连后怎么恢复本轮状态 | [六、死亡、离线与重连裁定](#六死亡离线与重连裁定) 与 [逐游戏重连表](#逐游戏重连表) |
| 正式 Bot 运行约束、性能红线与发布清单 | [七、正式 Bot 与运行预算](#七正式-bot-与运行预算) 与 [八、提交与发布检查清单](#八提交与发布检查清单) |

## 一、依赖与代码归属

仓库由根 POM 与 13 个 Maven 子模块（共 14 个 Maven 项目）组成；基于 Node 24 的协议客户端 `harness/protocol-client` 独立安装、测试和运行。模块依赖严格单向：

| 分层 | 职责与允许的依赖方向 | 评审红线 |
| --- | --- | --- |
| `shared/*` | `common` 放值对象与协议，`redis` 管连接与流消费，`platform-bukkit` 提供跨服共用的 Bukkit 能力 | 严禁依赖 Core 运行时、任何具体游戏实现或 Worker 插件 |
| `core/*` | 严格单向：`core-plugin` → `core-games` → `core-runtime` → `core-spi`（装配端可直接引用下层） | SPI 与运行时严禁反向引用具体玩法，包括全限定名、静态导入、`instanceof` 判断或模式匹配分支 |
| `world/*` | `bingo-rules` 和 `minehunt-rules` 供两端复用，`world-worker` 是 Folia 执行端，`world-loadtest` 仅用于隔离压测 | Worker 根包只留 `WorldWorkerPlugin`；严禁从 Core 复制第二套判题或计分逻辑 |
| `auth/*` | `auth-bridge` 对接 Paper 与 Core SPI，`auth-proxy` 对接 BungeeCord 与共享身份协议 | 账号身份核验与比赛参赛资格彻底分开，严禁按名字猜测账号类型 |

日常编写和重构代码时，同步守住以下几条硬性约定：

- **目录与测试归属**：遵循 [模块划分](01-development.md#模块划分) 与 `scripts/check-source-layout.py` 中的 `DOMAIN_ROOTS`。每个游戏的根包只放注册入口 Manager，配置、模型、几何、机制、运行与展示拆分子包；严禁跨模块拆包或跨模块放同包测试，也严禁在 `src/main/java` 里写 `@Test`。常规 JUnit 测试和夹具放在本模块 `src/test/java` 同包下，跨模块装配测试放进 `core/core-plugin` 根包或 `integration` 包。移动类时同步迁移导入、测试、资源与打包路径，并跑一次 clean 构建。
- **依赖注入与外部 ABI**：内部服务一律通过 `RuntimePlugin` 和构造注入获取，禁止内部调用 `ChampionshipsCore.getInstance()`。同时对外（特别是 `CCAntiCheat`）必须保持该静态入口、管理器和队伍查询方法以及 `getPrepareSessionManager()` 的二进制兼容——包名、静态性、参数和返回类型都属于对外 ABI（见 [外部二进制契约](01-development.md#外部二进制契约)）。所有 SQL、DAO 和连接池只允许写在 `database` 包内。
- **零汉字与代码格式**：生产 Java 源码（包括注释、文本块和日志）严禁出现中文字符，所有玩家文案与日志文本统一归 YAML 资源。禁止在 Java 或 YAML 中硬编码旧式 `§` 或 `&` 颜色字面量，仅允许在 `LegacyText` 与 `RichMessageFormat` 边界转换；模板统一用语义色和单次插值承载外部纯文本。Java 代码用固定版本 Google Java Format（AOSP 四空格），Python 脚本用 Ruff 格式化检查。
- **本地场地与调度所有权**：`ArenaSlotManager` 唯一负责物理副本的登记与注销，常驻 `ArenaSlot` 在每次本地准入时创建独立 `MatchSession`，由 `VenueLayout` 管空间、`BoutFlow` 管局内推进、`EventScope` 绑定事件（移动走 `onMove`，阶段事件走 `phaseEvents`），侧栏只读本局并在释放时解绑清引用。**会话与场地内严禁直接调用 `BukkitScheduler.runTask*`**，统一交由 `PhaseGraph`、`RoundTasks`、`SlotLifecycle`、`GameMapLifecycle` 和跨平台 `PlatformScheduler` 托管。任何异步回调写状态前都要核对插件、连接、场地、场次、代次和最新请求；复用场地必须以原局 `GameRun.restoration()` 返回 `true` 为准，不能只看阶段回到 `WAITING`（详见 [比赛生命周期](07-match-lifecycle.md)）。

## 二、配置、坐标与修订

所有受管 YAML 配置文件（Core 六份核心配置、本地地图与教学、模板与材料清单、AuthBridge、AuthProxy 和 WorldWorker 独立配置）顶部固定两行为：

```yaml
dont-edit-this:
  version: 2
```

1. **顺序升级与原子落盘**：`ConfigUpgrade` 只在内存中按 `v -> v+1` 顺序执行增量步骤，版本号缺失、非整数、低于基线或高于当前支持版本都会直接拒绝加载。每步成功才递增版本，整份通过后在同目录写入临时文件再原子替换；失败保留原文件，重新读取无差异。升级过程必须完整保留管理员自定义值和密钥，且严禁把真实凭据写入示例或日志（详见 [配置参考](../03-operations/01-configuration-reference.md) 和 [展示契约](09-presentation-resources.md)）。
2. **结构化局部坐标**：资源路径与运行路径统一经 `PluginPaths` 分离，坐标一律经 `ConfiguredLocation` 与 `LocationConfig` 读写有序映射：点位为 `{x, y, z, yaw, pitch}`，向量为 `{x, y, z}`，坐标保留最多 4 位小数、角度保留 2 位。只有 `config.yml` 的 `lobby.location` 允许携带 `world` 字段；严禁手写字符串坐标、依赖 Bukkit 自动序列化或另写解析器。玩家 PDC 返回点由 `LobbyReturnLocations` 独立管理。
3. **模板零偏移原则**：21 项本地模板的草稿、教学点和已发布资产均严禁写入世界名或网格偏移。编辑沙盒始终保持零偏移，直到运行时才由 `BaseGameConfig.runtimeView` 绑定目标世界并平移一次 X/Z 坐标。Bingo 读取预设、速通猎人仅支持 DAILY，二者均按代次独立管理三维度世界。
4. **已发布修订严格只读**：`templates/<game>/<map>/revisions/rev_<N>/` 整棵目录树不可变，严禁原地修改其中的 `map.yml`、`.mca`、`.schem`，也严禁透过硬链接反向回写。`current-revision` 原子指向同一版本的配置、世界与资产。任何内容修改都必须通过 `TemplateEditorTarget` 的独立工作区完成（使用 `/cc map edit`、`/cc map create <游戏> <地图> --clone <来源>` 或控制台专用 `/cc admin map-upgrade`）；世界区块版本升级走独立副本 `/cc map upgrade-world`，回退走 `/cc map rollback`。
5. **以磁盘状态为发布依据**：发布前必须先锁定地图、核对占用与基准修订，完成生成与几何校验，并确保地形 region 与 `world/entities/*.mca` 已完整刷盘（或干净卸载），才允许调用 `MapTemplateStore.stageRevision()` 暂存新修订。验收阶段要重新挂载独立副本核实关键方块、实体树和出生点：遇到缺块、写盘失败或租约过期必须立刻中止并保留旧指针。批量扩容逐图提交并核对 `DISK VERIFIED` 与新修订号；地图工作室的留场保存路径只做保存与快照，不能等同于自动完成了卸载重挂复验，专用批量任务则通过 `sealUpgrade` 自动重挂校验（详见 [世界虚拟化契约](05-world-templates-and-virtualization.md)）。

## 三、满编容量与几何验收

正式赛常规地图池统一按 **16 队 × 每队 4 人 = 64 席** 交付验收（双队副本须同时容纳 8 对即 8 个物理副本，独占赛道或餐厅须具备 16 条或 16 间；决赛按两队验收，速通猎人不进入正式池）。三道容量校验关口分工如下：

| 校验关口 | 校验依据与失败处理 |
| --- | --- |
| 启动载入队伍或 `/cc admin reload --confirm` | `FormalMapAudit` 巡检 `games.<PascalCase>.formal-maps`：已登记队伍按实际名册评估，空名册默认按 `16 队 / 4 人 / 64 席` 模拟（决赛按两队和最大队人数估算）。缺失、未发布、非法或容量不足只记告警，不阻断无关游戏启动；小名册下没有告警绝不能替代满编 64 席验收 |
| 自动选图与正式投票 | `FormalCapacityCheck` 按登记队数、单队最大人数、总席位和启用物理区严格把关，容量不足的地图禁止自动开赛，按赛制跳过候选或拒绝请求，绝不允许靠踢掉离线队员来凑容量 |
| 管理员点名指定地图 | 只有命令显式传入地图注册名时才允许覆盖容量告警，并记录 `WARNING explicit map override`；`auto`、指定队伍、`--arena` 以及决赛 `--force` 都不授予此特权。即使点名覆盖，也绝不能绕过发布状态、占用冲突、物理安全、名册校验或玩法硬限制 |

管理员点名超额地图时，调度仍被严格限制在有效物理位置之内：双队配对按批次依次执行（前一批全部恢复后才复用），`TeamLaneVenue` 则按队序循环分配已选中的赛道或厨房。这类应急调度不能拿来做满编验收。

`SubArenaScalingPolicy` 在每轮开局前解析实际物理分区：网格默认取前 `ceil(队数 × 可用区数 / 16)` 个可用区（最少 1 个、最多全部），独占场地按队序分配，`all` 全选并校验全部，显式编号从 1 起保持输入顺序且不重编。运行期的区块预热、边界、机关和观战只作用于 `activeSubArenas`，解析或准入失败立即释放本批占用。[比赛启动与分区验证](../05-validation/01-game-start-validation.md) 必须覆盖以下三项专项几何标准：

- **HotyCodyDusky**：若配置了显式 `ceiling-offset` 则优先采用，否则以各盆出生点、道具点和陨石点的最大相对高度为基准，正值向上取整加 16（无正值取 12）。`HotyCodyDuskyPrepareFlow` 校验所有出生点满足 `spawn.y < origin.y + effectiveCeilingOffset`，配置了 `safe-floor-offset` 时出生点还须严格高于安全层。`BasinMechanisms` 仅复制持久白名单实体（`MARKER`、`BLOCK_DISPLAY`、`ITEM_DISPLAY`、`TEXT_DISPLAY`、`INTERACTION`）及其对应的 `elevator`、`elevator.*`、`trap.quicksand.*`、`item_spawner`、`meteor_spawner` 和 `furniture.lost_artifact` 机制树，每个实体生成新 UUID 并保留乘客层级，重复同步不得让实体数量翻倍。
- **TGTTOS**：`StartCells` 在地图工作室校验每个起跑格下方具备实心支撑且脚、头两格净空，每分局洗牌并按 UUID 一人一格。正式地图必须按真实安全格数核定容量，禁止依赖超额分配时的取模复用。
- **SkyWars / SkyBlockle**：四人出生笼统一使用 `Material.GLASS`（脚下 3×3 底板、外圈 5×5 三格高围墙），且完整落在 `clearGlassCage()` 的 ±5 清理范围内；笼下方保留 3×3 实心落地平台。半径 90 的标准图需把可走外缘控制在 R ≤ 87。`SkyUpgrade` 专用目标只处理指定的空岛乱斗地图，空岛纷争按同等标准独立验收。

## 四、先传送后设模式

- `GamePreparation.startIntroduction()` 必须先把选手传送至介绍世界，再调用 `introduce()`；`ParticipantRecovery.beforeStart()` 与 `WorkerPlayerRecovery` 同样在确认传送抵达且归属仍有效后，才执行 `applyMode()`。如果异步传送失败，绝不能在大厅原地发放装备或切换模式。
- 三项交互教学（`FeastLesson`、`RiptideIntroductionRun`、`LaserBoxIntroductionRun`）的首次进入和重连均严格遵守同一顺序。`SpectatorManager.protectViewerMode()` 在 `PREPARATION` 阶段保护受管介绍旁观，避免玩家离开大厅 `WorldGuard` 的 `game-mode` 区域瞬间被退出区域规则覆盖掉目标模式。
- 标记为 `NON_CONSUMABLE` 的配对教学世界允许多个双队场地并发租用：`LaserBoxIntroductionSession` 按场地持有独立准入、事件和运行对象，四条赛道均衡分配，出生占位跨会话共享统计；伤害、拾取、移动、死亡和冷却回调严格限定在当前场地的 `participants()` 之内，释放一对绝不会关闭其他对的教学或清空共享世界。

## 五、旁观、瞬移与原子复活

**身份永远先于视觉表现。** 谁是比赛旁观者由 Core 的 `SpectatorManager` 和 Worker 的名册与 registry 权威决定：`SpectatorStateService` 在服务端设置真实 `GameMode.SPECTATOR`，再由 `SpectatorProtocolGateway` 向玩家自身和其他客户端投影 `ADVENTURE`。管理员手动切换的原版旁观保持原有模式包与自由相机，不会获得比赛观赛资格。所有玩法入口与延迟回调都必须重新检查 `isGameplayParticipant` 或 Worker 等价方法。

- **双向显隐与完整 Tab**：`PlayerVisibilityManager` 和 `WorkerVisibilityManager` 按查看者双向重算可见性：观众能看到其他观众和隐身选手，参赛者看不到观众实体；`PlayerVisibilityPolicy` 保留同队、敌方隐藏、可见距离与冲刺等原有玩法策略（`ScopedLocatorBar` 仅用于烫手鳕鱼与跑酷追击）。任何实体显隐操作都不得移除或 unlist Tab 里的在线玩家资料，完整保留皮肤签名、名称、比分、延迟和排序，只在真实离线时移除。
- **Blink-Cut 瞬移**：当同世界已追踪目标的服务端传送距离达到或超过 3.0 格（`BLINK_DISTANCE_SQUARED = 9.0`）时，Folia 侧经 `SpectatorProtocolGateway.teleportAsync` 接入 Blink-Cut：逐查看者登记 `Reveal`，拦截 `ENTITY_TELEPORT`、`ENTITY_POSITION_SYNC`、相对移动和速度包，先在旧位置下发 `WrapperPlayServerDestroyEntities`；再在目标实体线程采集落地后的 `PlayerTrackingSnapshot`，回到查看者线程复核可见性与追踪关系后发送 `WrapperPlayServerSpawnEntity`、元数据、装备与头部朝向，彻底消除客户端 `lerpTo` 3 tick 跨墙滑行。旧请求、切维度、取消或断线都必须释放对应记录，绝不能意外复显被隐藏的目标。
- **先隐藏传送、最后显身**：定时复活走 `RespawnAndSpectateTrait.restore` 和 `SpectatorManager.respawnParticipant`，全程保持隐藏并清除速度后传送到复活点，在目的地设好模式并发放装备，最后才释放旁观身份、协调显隐并施加 `TimedPlayerGlow`。传送失败或旧回调绝不允许把实体提前暴露在死亡点。
- **按连接对象退休**：玩家退场先清理游戏与旁观状态，网关在 `EventPriority.MONITOR`（配合 `PacketEvents` 断开事件兜底）于同一把锁内退休旧连接，并联动处理连接替换、实体 ID 回收、`VisibilityMatrix` 与待显示记录失效。清理一律按连接对象比对，严禁只凭 UUID 误删已经连上的新连接；锁内严禁发包、调用 Bukkit 或等待区域线程，并妥善处理调度拒绝、实体退休、关服和重入，完整细则见 [旁观、实体显隐与 Tab 契约](03-spectator-visibility-contract.md)。

## 六、死亡、离线与重连裁定

1. **死亡事件内同步记账**：必须在 `PlayerDeathEvent` 返回前同步且幂等地写入死亡归因、淘汰结论或复活冷却截止点，绝不能只靠下一 tick 的 `1L` 延迟任务记账（否则玩家在死亡同刻断线就会漏记）。退场清理时严禁把尸体坐标存进回场点。
2. **先原生重生再恢复状态**：Core 的 `GameManagerHandler.initializeOnlinePlayer`、`ParticipantRecovery` 以及 Worker 的 `WorkerListener`、`WorkerArrivals`、`WorkerPlayerRecovery` 在进入角色恢复前，都必须先检查 `player.isDead() || player.getHealth() <= 0`，经 `PlayerStateService.revive` 或等价原生重生链确认当前连接已恢复活体，才允许传送、切换模式和发放装备；Folia 尚未完成活体放置时保留待恢复状态并在实体线程复查。
3. **受管状态标记与干净回厅**：`PlayerStateService` 与 `SpectatorStateService` 通过 PDC 区分受管状态。若本轮仍在进行，按下表恢复；若本轮已结束或玩家已无比赛归属，则彻底清理飞行、隐身、碰撞异常、无敌、残留药水和观战控件，送回干净的 `ADVENTURE` 大厅并清除标记，同时保留未受管的管理员手动 `/gamemode spectator`。`SpectatorSnapshot` 只读取显式持久无敌标记，绝不固化 Paper 跨世界传送附带的临时出生保护，有限时长药水也只恢复剩余时间。

## 逐游戏重连表

所有同轮重连一律以本轮权威账本为准：原生复活只负责恢复活体，绝不重置淘汰结论、完赛标记、积分或复活冷却；冷却截止时间已过才执行一次回场；跨轮后按新一轮准入重新裁定：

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

- **正式 Bot 调度闭环**：正式纯 Bot 队伍在 cc-web 完成报名、分队和阵容确认；运行在 `bot` 上的 `fleet-supervisor` 负责拉取确认名单，`cc-botctl` 负责查询、核对、休眠、唤醒与排空。局间满足条件时可将闲置队切换为 `HIBERNATED` 释放进程资源（但必须保护参与决赛的队伍），赛后错峰断开并逐队停用临时凭据；严禁用测试租约或测试命令冒充正式报名。
- **20 Hz 确定性物理与发包自律**：协议客户端遵守 20 Hz 确定性物理，登录完成并确认服务端传送后才发送移动包；双座载具只由驾驶者发控制包，换座立即重查；投票界面按窗口和 `window.revision` 去重，杜绝高频盲点。联调验收要求 `moved too quickly` 和载具控制重置均为 0。
- **反作弊豁免边界**：`VulcanBotExemptionBridge` 与外部 `CCAntiCheat` 只信任服务端验证的正式 Bot 身份，绝不放宽普通玩家检测（旁观冲刺兼容项 VulcanSpectatorSprintBridge 属于部署联调项，本仓库不包含该同名类）；可选反作弊插件缺失或钩子失败时不得影响基础玩法运行。
- **高频路径与内存护栏**：`VoteManager` 在同一 tick 内合并脏刷新请求，再由 `VoteMenu` 定向重绘当前打开的窗口，避免 64 人投票演化成 O(N²) 背包重建；对接 Folia 的 Node 协议客户端通过 `detachChunkBytes` 拆离大缓冲区切片，并在换世界和回厅时用 `WorkerChunkPool` 回收无引用块，防止多轮压测堆外内存泄漏（Folia JVM 侧则独立核查区块票据与世界代次）。
- **Redis 超时与库表契约**：`RedisConsumerLoop` 区分控制命令（默认 5 秒）与阻塞读（`max(10s, block + cmd)`），瞬断带抖动退避与限频告警，恢复后复位。数据库在 v22 引入队伍类型、v23（`event-finale-outcome`）持久化 `cc_active_event.finaleJson`、v24（`vote-pool-state`）建立 `cc_vote_pool`、v25 统一霜冻决斗名称，详见 [数据一致性与交付](08-data-and-delivery.md)。

## 八、提交与发布检查清单

从仓库根目录运行全套静态检查和核心单测（需要 Python 3.11+、PyYAML 6.0.2、Ruff、JDK 25、Maven、Node 24；协议客户端先按 [安装与离线回归](../../harness/protocol-client/README.md#安装与离线回归) 安装依赖；定向 Surefire 命令允许无匹配用例的依赖模块跳过，因此务必核对目标测试类的实际执行数）：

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

提交和发布前逐项核对：

- [ ] **静态与契约齐全**：模块依赖方向、对外 ABI、配置所有权、迁移失败不落盘、热重载幂等、游戏展示目录、文档索引、三张机器校验表以及受影响模块的 JUnit 测试全部通过；一次性脚本与脱敏验证材料统一放 `/tmp`，不入仓。
- [ ] **构建与隔离回归**：代码发布前从仓库根目录运行 `mvn -B clean verify`（或按受影响模块配合 `-pl ... -am package`），共享逻辑同步验证 Core 与 Worker；凡涉及发包、反射或 Folia 线程的改动，在对应版本的隔离 Paper/Folia 上跑完 [旁观验证](../05-validation/02-spectator-visibility-validation.md)、死亡同刻断线、隐身断线、旧连接迟到、跨轮和 64 席回归。纯文档或静态检查改动不打包、不投放、不重启。
- [ ] **零在线前置核查**：生产更新前先关闭准入，排空正在进行的比赛、积分写队列和跨服世界交还；每次重启前分别检查 `paper` 与 `worker` 的 `list` 以及 `proxy` 的 `glist`，三者必须同时为 0，只要缺结果、在线非零或仍有在途状态就立刻中止。
- [ ] **三服顺序投放与验收**：按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 依次处理 `proxy` → `worker` → `paper` 中受影响的节点。代理直接替换 `proxy/plugins/` 下同名 AuthProxy；Folia 与 Paper 按各自已安装的精确文件名放进 `worker/plugins/update/` 和 `paper/plugins/update/`，严禁覆写运行 JAR、触碰无关待更新文件或在插件目录留备份 JAR。逐台核对代理监听、双槽就绪、数据库迁移和回程联通后再恢复准入。
