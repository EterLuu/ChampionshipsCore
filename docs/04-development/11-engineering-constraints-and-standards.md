# 工程约束、红线限制与开发规范

Engineering Constraints, Hard Limits & Development Standards · ChampionshipsCore 2.0

本规范定义代码评审、地图验收和上线的共同底线。表中的“验收”需要证据。静态检查、原生服回归和生产验收分别记录。尤其要区分满编交付要求与当前名册的运行时校验。

| 评审问题 | 快速定位 |
| --- | --- |
| 代码应放在哪一层 | [依赖与代码归属](#一依赖与代码归属) |
| 这张图能否发布并承载 64 席 | [不可变修订](#二配置坐标与修订) · [容量与几何](#三满编容量与几何验收) |
| 玩家何时可以换模式或重新显身 | [教学准入](#四先传送后设模式) · [追踪与复活](#五旁观瞬移与原子复活) |
| 死亡时断线如何恢复 | [裁定顺序](#六死亡离线与重连裁定) · [23 项重连表](#逐游戏重连表) |
| 怎样验收与发布 | [Bot 和运行预算](#七正式-bot-与运行预算) · [检查清单](#八提交与发布检查清单) |

## 一、依赖与代码归属

根 POM 加 13 个子模块构成 14 个 Maven 项目。依赖箭头指向被依赖方。Node 24 的 `harness/protocol-client` 独立安装、测试和运行。

| 层 | 职责与允许的方向 | 评审红线 |
| --- | --- | --- |
| `shared/*` | common 放值对象与协议，redis 管连接与消费，platform-bukkit 提供跨服共用的平台能力 | 禁止引入 Core 运行时、具体玩法或 Worker 插件 |
| `core/*` | `core-plugin → core-games → core-runtime → core-spi`，装配端可直接引用下层 | SPI 和运行时不得反向引用游戏实现，包括全限定名、静态导入、具体玩法 `instanceof` 和模式匹配分支 |
| `world/*` | bingo-rules 与 minehunt-rules 供两端复用，world-worker 是 Folia 执行端，world-loadtest 只进隔离环境 | Worker 根包只留 `WorldWorkerPlugin`。禁止从 Core 复制一套判题或结算逻辑 |
| `auth/*` | auth-bridge 对接 Paper 与 Core SPI，auth-proxy 对接 BungeeCord 与共享身份协议 | 身份核验与比赛资格分开，禁止按名字猜测账号类型 |

- 按 [模块边界与 ABI](01-development.md) 检查 `DOMAIN_ROOTS`。游戏根包只放注册 Manager，配置、模型、几何、机制、运行和展示分包。禁止拆分生产包、跨模块放同包测试或在 `src/main/java` 写 `@Test`。JUnit 和工具放本模块 `src/test/java` 同包，跨模块装配测试归 core-plugin 根包或 integration。移包同步改导入、测试、资源和打包路径，执行 clean 构建。
- `RuntimePlugin` 和构造注入提供服务。内部禁用 `ChampionshipsCore.getInstance()`。对 `CCAntiCheat` 保持该静态入口、管理器与队伍查询的 JVM 描述符，保留 `getPrepareSessionManager()`。包名、静态性、参数和返回类型都属于 ABI。SQL、DAO、连接只归 database。
- 生产 Java 包括注释、文本块和日志一律零汉字。文案归资源。禁止旧式 § 与 & 颜色字面量，转换仅限 `LegacyText` 和 `RichMessageFormat`。使用语义色、单次插值和普通组件承载外部输入。格式由固定版 Google Java Format AOSP 四空格与 Ruff 管理。
- `ArenaSlotManager` 唯一登记和释放副本。常驻 `ArenaSlot` 每次本地准入创建独立 `MatchSession`。`VenueLayout` 管空间，`BoutFlow` 管局内推进。事件由 `EventScope` 绑定，移动走 `onMove`，阶段走 `phaseEvents`。侧栏只读本局，释放时解绑、清引用、关闭作用域。
- 会话与场地禁止直接调 `BukkitScheduler.runTask*`。使用 `PhaseGraph`、`RoundTasks`、`SlotLifecycle`、`GameMapLifecycle` 持有任务，跨平台调度走 `PlatformScheduler`。异步结果提交前核对插件、连接、场地、场次、代次和最新请求。`GameRun.restoration()` 成功才复用，不能凭 `WAITING` 推断。详见[生命周期](07-match-lifecycle.md)。

## 二、配置、坐标与修订

受管 YAML 的首两行固定如下，适用于 Core 六份配置、地图、教学、模板与材料清单、AuthBridge、AuthProxy、WorldWorker 独立配置。

```yaml
dont-edit-this:
  version: 2
```

1. `ConfigUpgrade` 只追加 `v → v+1` 内存步骤。缺失、非整数、低于基线或未来版本拒绝加载。每步成功才递增，整份成功在同目录原子替换。失败保留原件，复读无差异。保留自定义值及凭据，禁止写进示例和日志。检查[文件所有者](../03-operations/01-configuration-reference.md)与[展示契约](09-presentation-resources.md)。
2. 通过 `PluginPaths` 分离资源和运行路径。`ConfiguredLocation` 与 `LocationConfig` 处理有序映射。局部点 `{x, y, z, yaw, pitch}`，向量 `{x, y, z}`，位置最多四位小数、角度两位。只有 `config.yml` 的 `lobby.location` 带 `world`。禁用字符串坐标、Bukkit 自动序列化与私设解析器。`LobbyReturnLocations` 的 PDC 世界标识独立保留。
3. 21 项本地模板的草稿、教学和发布资产禁止写世界名或网格偏移。编辑沙盒零偏移，`BaseGameConfig.runtimeView` 只在运行时绑定世界并平移一次 X/Z。Bingo 读预设，MineHunt 仅 DAILY，两者按代管理三维度。
4. **已发布修订不可变。** `templates/<game>/<map>/revisions/rev_<N>/` 整树只读。严禁原地改 `map.yml`、`.mca`、`.schem` 或通过硬链接回写。`current-revision` 选择同版配置、世界和资产。内容改动从 `TemplateEditorTarget` 的独立工作区进入，使用 `/cc map edit`、`/cc map create <游戏> <地图> --clone <来源>` 或本服控制台的 `/cc admin map-upgrade` 专用目标。世界格式升级另走 `/cc map upgrade-world` 独立副本，回退走 `/cc map rollback`。
5. **磁盘是发布依据。** 先锁定地图、核对占用和基准修订，完成生成与校验。保存并干净卸载或完成等价的区块和实体刷盘，确认地形 region 与 `world/entities/*.mca` 已落盘，才允许 `MapTemplateStore.stageRevision()` 暂存。重新挂载独立副本核验关键块、实体树和出生点。缺块、写入失败或租约过期立即停止，保留旧指针。批量扩容逐图提交，核对 `DISK VERIFIED` 和新修订。工作室留场路径执行保存和快照，不能据此声称已自动完成卸载复验。专用批量任务通过 `sealUpgrade` 重挂校验。详见[模板契约](05-world-templates-and-virtualization.md)。

## 三、满编容量与几何验收

正式赛通用地图池以 **16 队 × 每队 4 人 = 64 席** 验收。双队副本需同时承载八对，独占场地需十六道或十六间。决赛按双方阵容，速通猎人不进正式池。

| 关口 | 依据与失败处理 |
| --- | --- |
| 启动装载队伍、`/cc admin reload --confirm` | `FormalMapAudit` 诊断 `games.<PascalCase>.formal-maps`。有队用登记名册，无队回退 `16/4/64`，决赛按两队和最大队伍人数估算总席位。缺失、未发布、非法或容量不足记警告，其他游戏仍可启动。小名册无警告不能替代满编验收 |
| 自动选图与投票 | `FormalCapacityCheck` 按登记队数、最大队伍人数、总席数及所选物理分区评估。容量不足的图禁止自动开赛。按赛制跳过不合格候选或拒绝请求，禁止删减离线队员凑容量 |
| 管理员点名地图 | 只有显式给出地图注册名才允许覆盖容量警告，记录 `WARNING explicit map override`。所有场地遵循同一授权原则。`auto`、指定队伍、`--arena` 和决赛 `--force` 均不授予此权限。禁止绕过发布、占用、物理安全、名册或玩法硬限制 |

点名超额仅允许在有效物理位置内调度。配对对阵分批执行，前批恢复后才可复用。`TeamLaneVenue` 可按队序循环分配选中的餐厅或赛道。这些例外不可用作满编验收。

`SubArenaScalingPolicy` 每轮解析物理编号。默认网格取前 `ceil(队数 × 可用区数 / 16)` 个可用区，最少一、最多全部。独占场地按队序分配。`all` 校验全部，显式编号从 1 开始、保序且不重编。预热、机制、边界和观战只用 `activeSubArenas`。失败释放本批已取得的占用。[开局验证](../05-validation/01-game-start-validation.md)需覆盖以下实物条件。

- **HotyCodyDusky**。显式 `ceiling-offset` 优先。否则以各盆出生、物品和陨石点的最大相对高度为基线，正值向上取整再加 16，无正值取 12。`HotyCodyDuskyPrepareFlow` 校验 `spawn.y < origin.y + effectiveCeilingOffset`，设置 `safe-floor-offset` 后出生点必须严格高于安全层。`BasinMechanisms` 仅接收持久的 MARKER、BLOCK_DISPLAY、ITEM_DISPLAY、TEXT_DISPLAY 和 INTERACTION，只复制 `elevator`、`elevator.*`、`trap.quicksand.*`、`item_spawner`、`meteor_spawner`、`furniture.lost_artifact` 机制树。每个实体新 UUID，保留乘客层级，重复同步数量不增。
- **TGTTOS**。`StartCells` 在工作室检查实心安全支撑与脚、头两格安全净空。每分局洗牌，按 UUID 一人一格。容量按安全格计，正式图禁止依赖超额分配时的取模复用。
- **SkyWars / SkyBlockle**。四人岛用 `Material.GLASS`，脚下 3×3 底板，外圈 5×5 三格高围墙，全部落在 `clearGlassCage()` 的 ±5 清理范围。下方留 3×3 实心落地面。半径 90 的标准图将可走外缘收在 R ≤ 87。`SkyUpgrade` 的专用目标只处理指定空岛乱斗图，另一游戏按同标准独立验收。

## 四、先传送后设模式

- `GamePreparation.startIntroduction()` 先把选手送到介绍世界，再执行 `introduce()`。`ParticipantRecovery.beforeStart()`、`WorkerPlayerRecovery` 同样先到达，再 `applyMode()`。异步传送须成功且归属仍有效。失败不得在大厅发套装或切换模式。
- `FeastLesson`、`RiptideIntroductionRun`、`LaserBoxIntroductionRun` 的首次进入和重连都遵守该顺序。`SpectatorManager.protectViewerMode()` 保护 `PREPARATION` 的受管介绍旁观，避免退出大厅 `WorldGuard` 的 `game-mode` 区域时覆盖目标模式。
- `NON_CONSUMABLE` 配对教学世界允许各对并发租用。`LaserBoxIntroductionSession` 按场地持有独立准入、事件和运行对象。四道均衡分配，出生占位跨会话检查。伤害、拾取、移动、死亡和冷却回调仅处理本次 `participants()`。释放一对不能关闭其他对的教学或清空共享世界。

## 五、旁观、瞬移与原子复活

**身份先于表现。** Core 的 `SpectatorManager` 和 Worker 的名册与 registry 决定观赛身份。`SpectatorStateService` 使用真实 `GameMode.SPECTATOR`，`SpectatorProtocolGateway` 对自己及其他接收者投影 `ADVENTURE`。普通原版旁观保留模式包与相机，不取得比赛资格。所有玩法入口和延迟动作重新查 `isGameplayParticipant` 或 Worker 等价入口。

- `PlayerVisibilityManager` 与 `WorkerVisibilityManager` 按查看者双向重算。观众可见其他观众及隐身选手，选手不可见观众。`PlayerVisibilityPolicy` 保留同队、敌方隐藏、距离和冲刺条件。`ScopedLocatorBar` 仅服务烫手鳕鱼与跑酷追击。实体显隐不得移除或 unlist 在线 Tab 资料。保留头像签名、名称、比分、延迟和排序，真实离线及时移除。
- **Blink-Cut**。同世界已追踪目标的服务端传送距离 ≥ 3.0 格（`BLINK_DISTANCE_SQUARED = 9.0`）时，Folia 经 `SpectatorProtocolGateway.teleportAsync` 接入。逐查看者登记 `Reveal`，拦截 `ENTITY_TELEPORT`、`ENTITY_POSITION_SYNC`、相对移动及速度包，在旧位置发 `WrapperPlayServerDestroyEntities`。目标线程捕获到达后的 `PlayerTrackingSnapshot`，查看者线程重新校验可见性与追踪关系，发送 `WrapperPlayServerSpawnEntity`、元数据、装备和头部朝向。禁止客户端 `lerpTo` 跨墙插值三 tick。旧请求、换维、取消及断线都要释放对应记录，不得复显隐藏目标。
- **先隐藏传送，最后显身。** `RespawnAndSpectateTrait.restore` 经 `SpectatorManager.respawnParticipant` 保持隐藏、清速度、传到复活点。在目的地设置模式并发装备，最后释放旁观身份、协调显隐并应用 `TimedPlayerGlow`。传送失败或旧回调不得在死亡点先暴露实体。
- **连接退休。** 游戏和旁观退出清理先行，网关在 `EventPriority.MONITOR` 退休旧连接，`PacketEvents` 用户断开兜底。连接替换、实体 ID 回收、`VisibilityMatrix` 与待显示记录失效共用一把锁。按连接对象核对，禁止仅凭 UUID 删除新连接。锁内禁止发包、访问 Bukkit 或等待区域线程。处理调度拒绝、retired、关闭与重入。详见[旁观契约](03-spectator-visibility-contract.md)。

## 六、死亡、离线与重连裁定

1. 在 `PlayerDeathEvent` 内同步写入淘汰、归因和冷却截止点，幂等处理重复回调。禁止仅靠 `1L` 延迟任务记账。退出不得将尸体坐标存为回场点。
2. Core 的 `GameManagerHandler.initializeOnlinePlayer`、`ParticipantRecovery` 和 Folia 的 `WorkerListener`、`WorkerArrivals`、`WorkerPlayerRecovery` 均须保证准入前先检查 `player.isDead() || player.getHealth() <= 0`。走 `PlayerStateService.revive` 或等价原生重生链，确认当前连接已存活才允许传送、设模式和发装备。Folia 未完成放置时保留待恢复状态并在所属实体线程复查。
3. `PlayerStateService` 与 `SpectatorStateService` 用 PDC 标明受管状态。有效场次按下表恢复，已结束或无归属时清飞行、隐身、碰撞异常、无敌、残留效果和控件，恢复干净的 `ADVENTURE` 大厅并清标记。保留无受管身份的管理员 `/gamemode spectator`。`SpectatorSnapshot` 读取显式持久无敌标志，禁止固化 Paper 换世界的临时出生保护。有限效果只恢复剩余时间。

## 逐游戏重连表

以本轮权威状态为准。原生复活只恢复活体，不能重置淘汰、完成、计分或冷却。截止点已过才走一次回场。轮间保留归属，下一轮以新准入重新裁定。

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

- 赛事管理员在 cc-web 报名分队。`bot` 上的 `fleet-supervisor` 拉取确认名单，`cc-botctl` 查询、核对、休眠、唤醒和排空。局间按条件将闲置队置为 `HIBERNATED` 释放工作进程资源，保护正在决赛的队伍。结束错峰断开并停用临时凭据。禁止用测试租约或测试命令代替正式报名。
- 20 Hz 确定性物理，登录完成并确认服务端传送后才发移动。双座载具仅驾驶者发控制，换座即重查。投票按窗口及 `window.revision` 去重，禁止高频盲点。验收要求 `moved too quickly` 和载具控制重置均为零。
- `VulcanBotExemptionBridge` 仅信任服务端验证的 Bot。外部 `CCAntiCheat` 的 Bot 豁免也须核验。旁观冲刺兼容项 VulcanSpectatorSprintBridge 属于部署联调检查，本仓库没有该同名实现。禁止扩大普通玩家豁免。可选插件缺席或钩子失败须保持基础玩法。
- `VoteManager` 每 tick 合并脏请求，再由 `VoteMenu` 刷新打开的菜单，禁止每张票重建全服库存形成 O(N²)。与 Folia 对局的 **Node 客户端** 用 `detachChunkBytes` 拆出大缓冲区切片，换世界和回厅时 `WorkerChunkPool` 清理无引用块，防止多轮堆外内存滞留。Folia JVM 独立核查区块票据与世界代次。
- `RedisConsumerLoop` 分离控制命令与阻塞读，按默认命令预算 5 秒、读预算 `max(10s, block + cmd)` 验证。瞬断带抖动退避、限频记录，恢复后复位。数据库 v22 记录队伍类型，v23 `event-finale-outcome` 持久化 `cc_active_event.finaleJson`，v24 `vote-pool-state` 新增独立投票池 `cc_vote_pool`。参见[数据与交付](08-data-and-delivery.md)。

## 八、提交与发布检查清单

从仓库根运行。Python 3.11+、PyYAML 6.0.2、Ruff、JDK 25、Maven、Node 24，协议客户端先按[安装指南](../../harness/protocol-client/README.md#安装)准备依赖。定向测试允许无匹配用例的依赖模块通过，必须核对目标类实际执行数。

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

- [ ] 提交前核对依赖方向、ABI、配置所有者、迁移失败不写、重载幂等、资源目录、文档索引、两张机器读取表和受影响 JUnit。一次性工具与脱敏证据归 `/tmp`。
- [ ] 代码发布前从根执行 `mvn -B clean verify` 或按受影响模块加 `-pl` 与 `-am`。共享变更同时验证 Core 与 Worker。发包、反射和 Folia 改动在支持的 Paper/Folia 原生服跑[旁观矩阵](../05-validation/02-spectator-visibility-validation.md)、死亡同刻退出、隐藏退出、旧连接迟到、跨轮和 64 席回归。只改文档与静态检查不打包、不投放、不重启。
- [ ] 生产先关准入，排空比赛、写队列及交还。每次重启前在 `paper`、`worker` 分别执行 `list`，在 `proxy` 执行 `glist`，三处全为零才继续。缺结果、在线非零或有在途状态立即停止。
- [ ] 按 `proxy → worker → paper` 逐台验收受影响节点。代理直接替换 `proxy/plugins/` 同名 AuthProxy。Folia 与 Paper 按各自已安装文件名精确投放 `worker/plugins/update/` 和 `paper/plugins/update/`，禁止碰运行 JAR 或无关待更新文件，不备份 JAR。核对代理启用与监听、双槽就绪、数据库迁移和回程后再开放。详见[三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级)。
