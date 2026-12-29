# 地图模板、空间网格与世界虚拟化

ChampionshipsCore 将本地地图的“持久模板”与“运行世界”彻底解耦：地图修改全部在独立编辑沙盒内完成，发布时生成不可变修订快照，开赛按消费模式挂载共享只读世界或一次性克隆世界；多轮正式赛程还可以把多张消耗型地图拼装进同一世界网格，减少维度切换开销。

## 不可变发布修订

每张本地地图的发布目录 `templates/<game-slug>/<map>/revisions/rev_<N>/` 都是一份完整的不可变快照（包含 `revision.yml`、`map.yml`、`world/` 和 `assets/`）。运行时始终按同一修订号读取地形、配置与资产，严禁原地修改发布目录内的任何文件，也严禁通过硬链接把运行期写入带回模板。修改地图内容一律通过 `TemplateEditorTarget` 走草稿与发布流程，升级世界格式走离线独立升级副本，回退版本走受管清单切换。

| 提交阶段 | 必须满足的条件 | 失败时的保护策略 |
| --- | --- | --- |
| 打开编辑区 | `PrepareSessionManager` 抢占地图锁，核对基准修订号与编辑权限 | 拒绝锁冲突或过期请求 |
| 冻结编辑内容 | 完成生成副本同步、配置校验、必要区块与实体保存，并等待世界卸载刷盘 | 严禁用内存状态冒充磁盘落盘结果 |
| 暂存修订 | `MapTemplateStore.stageRevision()` 打包已刷盘的世界、配置与同版资产 | 缺失地形、`world/entities/*.mca` 中的机制实体或蓝图时直接中止发布 |
| 原子切换 | 核对独立副本关键方块与实体完整性，切换 `manifest.yml` 并激活新修订 | 激活失败立即恢复原清单，保留正在使用的旧租约 |

`TemplateEditorTarget.persist` 会先保存并刷盘当前编辑世界再提交快照，带上 `--stay` 时继续保留编辑挂载。验收时必须以重新挂载后的磁盘数据为准，不能把保存前的内存对象当作落盘证明。控制台批量扩容命令 `cc admin map-upgrade <目标> --audit` 同样遵循这一原则：内部通过 `sealUpgrade` 经 `flushEditor` 排空写入、重新挂载复验并卸载，最后由 `publishSealed` 核对基准修订与管理器身份后才切换发布（详见 [正式赛九图扩容](../02-games/03-map-editing.md#正式赛九图扩容)）。

## 模板布局与目录标识

21 个本地模板游戏遵循“一张地图对应一个 `MapTemplate`”的组织方式（`MapTemplateId` 由游戏枚举和注册名构成）。目录名 `gameDirectory()` 通常为枚举名小写，三个例外是 `decarnival`、`frostbite-conquest` 和 `frostbite-showdown`；命令 `riptide` 对应的目录名为 `riptiderush`。地图注册名在模板目录中保持原样，仅在生成运行时世界名时转换为安全的 `mapSlug()`。以下划线开头的系统模板（如 `riptiderush/_introduction`）不会进入普通地图池。Bingo 从 `games.Bingo.presets` 读取预设，速通猎人由执行端按代动态生成三维度，均不走本地模板目录。

```text
templates/<game-slug>/<map>/
  manifest.yml
  revisions/rev_<N>/
    revision.yml
    world/
    map.yml
    assets/
  draft/
```

`MapTemplateStore` 统一解析模板路径并串行化 `publishRevision` 与 `rollbackRevision`：

- `manifest.yml` 记录 `current-revision`、`previous-revision`、世界环境、区域基准以及 `consumption-mode`；配置与资产始终跟随当前修订号一起读取。
- 每次发布由 `MapTemplateStore.nextRevision(id)` 分配递增修订号，同时写入 `revisions/rev_<N>/map.yml` 的 `prepare.revision` 并更新 `manifest.yml` 的 `current-revision`。
- 草稿位于独立 `draft/` 目录，首次发布前基准版本为 `0`；保存或导入草稿时，`draft/map.yml` 的 `prepare.revision` 与 `draft/draft-meta.yml` 的 `based-on-revision` 保持同步。未发布的草稿可用于登记和继续编辑，不能直接开赛。
- 回滚只交换 `current-revision` 与 `previous-revision` 并恢复对应版本元数据，完整保留独立草稿；清理历史修订时会自动保护仍被运行租约引用的版本。

## 模板版本与兼容性

`manifest.yml` 与 `revision.yml` 同时维护三个彼此独立的版本维度：YAML 结构版本（`dont-edit-this.version: 2`，由 `ConfigUpgrade` 在内存中平滑升级）、内容修订号（`current-revision` / `previous-revision`），以及根据发布副本实测得到的世界格式指纹（`world`）：

```yaml
dont-edit-this:
  version: 2
current-revision: 1
previous-revision: 0
world:
  format-version: 2
  min-data-version: 5023
  max-data-version: 5023
  server-data-version: 5023
  paper-world-version: 31
```

`TemplateWorldInspector` 逐个扫描非空 Anvil 区块槽位的根标签，记录全图最旧和最新的区块 DataVersion（发布时的服务端版本仅作记录）；其中布局 1 表示旧版嵌套维度或根 `level.dat`，布局 2 表示 26.1 起采用的平铺 `region/` 与 `data/minecraft/` 结构，暂存时会自动剔除旧锁文件与冗余根元数据；Paper 配置版本则从 `paper-world.yml` 的 `_version` 读取（缺失记 0）。

运行期挂载消耗型克隆时，`TemplateWorldFormat.canLink` 会严格校验兼容性：只有当目标服务器 DataVersion 已知且为正、布局版本与当前一致、最旧区块不落后于当前服务端、且已知的 Paper 世界版本也不落后时，才允许对 `.mca` 文件使用 COW 硬链接暂存；只要任一条件不满足，整个 `inst_*` / `run_*` 挂载都会自动退回独立全量复制，并对每张模板输出一次升级提醒。

升级 Paper 服务端后，管理员通过 `/cc map upgrade-world <game> <map>|--all [--dry-run]` 离线升级模板。`TemplateWorldUpgrade` 串行处理各张已发布本地世界，在隔离副本中每批最多加载 4 个过期区块；保存并卸载后通过 `retainOriginalSlots` 对照原地形、实体与兴趣点，确保不丢槽也不掺入额外槽位，发布前再次复核世界指纹、清单、草稿与租约（禁止降级或原地修改旧版，回滚请用 `/cc map rollback`，流程见 [升级 Paper 世界](../03-operations/01-deployment-and-migration.md#升级-paper-世界)）。在测试环境中把环境变量 `CC_TEMPLATE_BASELINE_ROOT` 指向包含 `paper`、`worker` 和 `proxy` 三个子目录的只读基线副本，即可在根目录 `mvn test` 中启用 `TemplateBaselineTest` 对运行配置和全量模板区块做完整性校验。

## 地图配置结构与局部坐标

本地模板使用 `<game_slug>/map.yml`，只声明该游戏实际需要的空间与机制字段：按需读取 `bounds.{min,max}`、`spawns.{spectator,introduction,introduction-game-mode}` 和 `replication.{count,origin,step,size}`（仅 TGTTOS 保留 `countdown-block-disappearance`）。游戏默认规则、正式地图池与分值归 `config/games.yml`，规则介绍归 `config/rules.yml`，编辑图标、按钮和提示文案归 `GameDisplayCatalog`、`ThemePalette` 与 `config/gui.yml`，展示资源绝不写进地图快照。

`templates/` 内的所有草稿、发布修订、激流教学点以及匹配赛建的 `assets/material-manifest.yml` 均只记录模板局部坐标（`{x, y, z, yaw, pitch}` 或向量 `{x, y, z}`，位置最多 4 位小数、角度最多 2 位小数），严禁写入世界名、字符串坐标或预先叠加的网格偏移。挂载到运行世界时，`BaseGameConfig.runtimeView(world, dx, dz)` 为每个副本或网格单元创建独立视图，仅在解析点位时一次性把 `(x, y, z)` 平移为 `(x + dx, y, z + dz)` 并保持朝向不变；编辑沙盒则通过 `bindActiveRuntimeWorld` 以零偏移在内存中绑定临时世界。全局配置中只有 `config.yml` 的 `lobby.location` 包含 `world` 字段（`{world, x, y, z, yaw, pitch}`），玩家跨局返回点由 `LobbyReturnLocations` 独立保存在玩家 PDC 中。

## 消耗模式与世界租约

每款游戏的默认消费模式由 `TemplateConsumptionMode.defaultFor` 定义，单张地图也可以在 `manifest.yml` 中显式覆写：

| 消费模式 | 默认适用游戏 | 运行世界管理与清理方式 |
| --- | --- | --- |
| `NON_CONSUMABLE` | AceRace、ParkourWarrior、ParkourTag、LaserBox、LaserShowdown、HotyCodyDusky、SulfurSoccer、CraftingFeast、IAmNotARobot、BattleBox、FrostHunter | 由 `TemplateRuntimeService` 按需共享只读挂载 `inst_<game-slug>_<map-slug>_r<rev>`（`autoSave=false`，教学模板 `riptiderush/_introduction` 同理）。有租约占用期间若发布了新修订，仅登记 `pendingRevision`，待最后一份租约释放并回收旧世界后再切换新版。同图并发竞速时由 `CountdownBlockDisappearance` 按查看者发送虚拟倒计时门，离场撤销对应连接，互不干扰另一局 |
| `CONSUMABLE` | SkyWars、SkyBlockle、DragonEggCarnival、Dodgebolt、FrostbiteConquest、FrostbiteShowdown、RiptideRush、TNTRun、BuildMart、TGTTOS | 由 `EphemeralWorldClone` 异步克隆独立运行世界 `run_<游戏>_<短标识>`。兼容时先对区域文件建立 COW 硬链接，但在挂载前拆开可能被写入的链接，防止 Paper 回写模板；发布或回滚时淘汰备用克隆而不影响进行中对局。释放时校验世界对象与目录归属，在主线程以 `save=false` 卸载后交由后台线程删除目录 |

世界挂载和保护遵循以下统一约束：

- **租约与区块票据**：`ArenaLease` 把“抢占占用”与“世界就绪”拆为两步——先登记租约阻止冲突，再异步准备文件并回主线程建世界。业务代码必须等待 `ready()` 完成后才能读取现场方块或传送玩家，无论正常结束、失败还是中止都必须调用 `close()`；区块票据绑定到具体的 `World` 对象实例，不能按世界名释放已被替换的新世界。
- **虚拟化参数与只读保护**：`config.yml` 的 `world-virtualization` 提供 `lazy-arena-loading`（默认 `false`）、`idle-unload-seconds`（默认 300）和 `ephemeral-cow-cloning`（默认 `true`），空闲回收前会全面检查在线玩家、准备任务、编辑会话、赛程预留与运行租约（主大厅永不回收）。`RuntimeWorldProtectionListener` 对 `inst_*` 和 `run_*` 执行破坏、放置、桶、悬挂物和编辑命令保护（仅本世界进行阶段的存活选手通过），`ArenaWorldListener` 控制刷怪、珊瑚枯萎、树叶衰减与自然生长，两层均自动排除 `edit_*` 编辑世界。
- **场地挂载时序**：`ArenaSlotManager` 管理常驻 `ArenaSlot`，单次准入通过 `beginLoading` 取得租约和投影配置后才构造 `MatchSession`。`onOpen()` 可立即绑定事件，但读取世界与构建现场几何必须等到主世界与辅助维度全部就绪——`prepareMountedRun()` 依次调用 `onWorldsReady()`、`createVenue()` 与 `preloadLocations()`。结算后由 `resetArena()` 执行现场还原（若在等待挂载阶段中止则跳过现场还原），再由 `releaseSession()` 解绑会话与事件（跨轮推进需核对 `GameRun.restoration()`，详见 [结算、展示结束与会话释放](07-match-lifecycle.md#结算展示结束与会话释放)）。
- **共享教学区租约**：`NON_CONSUMABLE` 的激光方盒允许多个配对并发共用同一教学区。`LaserBoxIntroductionSession` 按场地记录准入并跨会话统计四道占位，每对的事件绑定严格限定在自身 `participants()` 内；先退出的一对只释放自己的会话与租约，全部租约释放后才允许卸载或切换新修订，绝不能按世界名查一个全局“当前教学局”给所有人共用。

## 生存世界与代次轮换

Bingo 与速通猎人在远程 `worker`（`ManagedWorldSlot`）和本地模式（`ManagedWorldService`）下均独立按代维护同种子的三维度世界组 `WorldTriad`（`<base>_g<N>`、`<base>_g<N>_nether`、`<base>_g<N>_the_end`），与常驻等待主世界完全隔离，不借模板修订号判断归属：

1. **挂载与预热晋升**：Paper 通过 `PaperWorldLifecycleBackend`、Folia 通过 `FoliaWorldLifecycleBridge` 在全局调度器挂载三维度并写入边界与 `.cc_world_managed` 所有权标记；`ChunkyGenerationScheduler` 串行预热三个维度（低 TPS 时自动推迟），全部完成后写入 `.cc_world_ready` 才允许整组晋升。重启时只复用最新完整空闲代并按需补齐预热半径；一旦开始准备比赛或有玩家进入，立即撤销 `.cc_world_ready` 凭据。
2. **代内传送门路由**：`MultiWorldPortalRouter` 按来源世界 UUID 定位当前活动代，Paper 走 `PaperPortalBackend`、Folia 26.3 走原生异步传送的 `FoliaPortalBackend`。下界往返按比例换算并钳制在目标边界内，末地入口保护 `(100, 0)` 附近落地平台；等待区、预热中的新代和退役代一律禁止开启比赛传送门。
3. **退役与安全清理**：关局后先撤销门户、撤离玩家并释放区块票据，再构建并预热下一代，就绪后整组切换（新旧代 UUID 绝不相交，空闲时每槽仅保留一组三维度）。Folia 旧代必须确认三个维度均无玩家、无区块持有者、无活动区域后才在全局线程关闭，并在异步删除目录前逐个核对 `.cc_world_managed` 标记；任一维无法安全关闭时保留现场等待人工排查（详见 [Worker 世界重置接入](../../world/world-worker/README.md#世界重置接入)）。

## 多轮空间网格

先区分两个容易混淆的概念：本文的“多轮空间网格”是 `ScheduleWorlds` 在正式赛赛程层面把多轮消耗型地图拼进同一个物理世界，从而改变每轮的运行坐标偏移；而单局内的 `PartitionedGridVenue`（即 `--arena` 动态分区）是在同一张地图内部按队数选择活动子区，二者相互独立（`--arena 2,4` 选的是单图第 2、4 分区，不是赛程网格的第 2、4 张图）。

当正式赛多轮连续使用已发布的消耗型模板时——包括 TGTTOS、TNTRun、SkyWars、SkyBlockle（即使同一张图连打三轮，每轮也会独占一格），以及选中多张不同模板的 FrostbiteConquest、FrostbiteShowdown 和 RiptideRush——`ScheduleWorlds` 会在正式赛准备阶段把各轮地图拼装进同一合成世界并跨轮持续持有挂载，使轮间换图只需同世界传送，省去昂贵的跨维度重载：

1. `TemplateGeometry` 负责识别根维度、`DIM1` 和 `DIM-1` 目录并明确拒绝符号链接，按实际地形文件计算区域基准。`AnvilGridComposer` 用纯 Java 直接操作 Paper 26.3 的 Anvil 文件，按每行 3 列、格原点间隔 8 个 region（4,096 格）拼装各轮地图。
2. `AnvilRegion` 依据扇区索引与真实数据长度解析区块，兼容最后一个区块末扇区未对齐补零的情况，同时拒绝截断损坏的载荷；`AnvilNbtCodec` 同步平移区块、实体和方块实体坐标，保持格内相对位置完全一致。
3. `GridCellBinding` 记录每格对应的模板、修订号与 X/Z 方块偏移，运行时经 `BaseGameConfig.runtimeView` 注入偏移，绝不把运行偏移写回模板。测试时需重点覆盖负坐标、跨 region 边界、同图多格重复以及中途停赛后的释放。

## 编辑沙盒与发布

`/cc map` 通过 `GameStudioHubGui` 和 `StudioMapCatalog` 列出可编辑的本地模板游戏（未加载到内存的游戏也会从磁盘扫描发现）。玩家执行 `/cc map edit <游戏> [地图]` 时，`PrepareSessionManager` 校验玩家归属、当前连接与赛程预留，按游戏与忽略大小写的地图名加锁后创建 `PrepareSession` 并交由 `StudioTarget` 划定保存边界（Bingo 与速通猎人不进入工作室）。

- **工作副本隔离**：`TemplateEditorTarget` 优先从 `draft/`（无草稿时从当前发布修订）复制独立沙盒世界 `edit_<游戏>_<地图>`，配置与资产隔离存放在 `state/.edit-*`。修订号为 0 且尚无地形的新图首次打开会自动生成 5×1×5 起始平台；克隆命令基于已保存内容并将目标基准重置为 0；导入命令只接受未加载且空闲的独立维度。
- **生成副本同步**：`StudioReplication` 明确区分手工建造的 `PREBUILT` 与按源区自动复制的 `GENERATED`。一旦修改源区范围、在源区内放置或破坏方块，或调整副本数量，布局就会标记为待同步。草稿额外保存 `prepare.replica-extent` 和 `prepare.replica-source` 记录历史物理范围与待应用源区，确保多次调整或重启后重新打开也能彻底清理旧副本。手动同步与发布前自动同步共用 `syncReplicas`（失败直接中止发布），同步完成后再执行玩法级校验。
- **异步写入保护**：`PrepareWrites` 同时绑定配置对象身份与编辑代次；异步落盘、预览生成或试跑回调返回时必须复核原请求、原连接、会话与目标，已取消或被新编辑取代的旧回调严禁提交快照。

| 工作室命令 | 持久化与会话行为 |
| --- | --- |
| `/cc map save` | 将修改保存到独立草稿，保留编辑会话与地图锁，不影响当前发布版 |
| `/cc map publish [--stay]` | 保存刷盘世界、规范化配置并校验地形与资产，发布新修订并更新基准；默认成功后退出，加 `--stay` 留场以新修订为基准继续编辑 |
| `/cc map exit` | 保存草稿、恢复玩家原状态并回收编辑沙盒 |
| `/cc map discard` | 放弃未发布修改并退出沙盒，同时删除本地草稿（未曾发布的地图会一并尝试清理登记） |
| `/cc map rollback <游戏> <地图>` | 在无人编辑时交换当前修订与上一修订，完整保留独立草稿 |

停服或插件卸载时，`PrepareSessionManager.unload()` 会主动释放租约、结束全部编辑并立即关闭排队的沙盒，取消未完成写入与地图锁，绝不依赖“下一 tick 会执行”的假设。完整界面与资产清单见 [Map Studio 指南](../02-games/03-map-editing.md)。

## 地图重命名契约

`/cc map rename <游戏> <旧名> <新名>` 用于变更本地模板的注册名（匹配赛建共用同一流程，物理世界目录、WorldGuard 与 FAWE 外部目录保持原位）。重命名仅在目标地图无活动运行实例、无编辑会话且该游戏没有进行中的正式赛时才允许执行（删除操作还需额外确认无准备任务、无未完成写入且未被赛程预留）。

`MapRenameService` 在主线程受理请求后，按以下五个步骤原子推进：

1. **双名锁定与排空**：在对应游戏的 `ArenaSlotManager` 中同时按忽略大小写规则锁定旧名与新名（期间阻止针对两者的建图、编辑、删除或开赛，其余地图不受影响），分离旧运行实例，并等待 DAILY 与正式积分写入队列排空。
2. **日志与模板迁移**：先由 `PendingPointTransactionStore.renameWithRollback` 记录受影响的待写积分事务 ID 与原值并落盘改名帧（补偿回滚时只精确还原这些被捕获的 ID，绝不按目标名反向全量改写以免误伤目标名原有历史）；再由 `MapTemplateStore.renameTemplate(oldId, newId)` 将 `templates/<游戏>/<旧名>` 原子移动到 `templates/<游戏>/<新名>` 并更新清单（目标目录已存在时拒绝覆盖），草稿和全部历史修订随目录整体迁移。
3. **草稿与配置同步**：同步更新草稿内的 `name` 字段并保留回滚用原始内容；发布版始终依据注册名与修订元数据呈现当前名称。
4. **正式地图池与实例重建**：通过 `FormalEventMapRename` 更新 `config/games.yml` 中的 `games.<PascalCase>.formal-maps`，再由游戏管理器重建目标运行实例。前四步均逐项登记逆操作，且全程不占用数据库连接。
5. **后台数据库事务与快照刷新**：在后台开启 `MapRecordRenameTransaction`，一次性更新 `player_points.area`、`daily_match_results.map`、`daily_player_records.map`、`daily_map_player_stats.map`、`daily_pkw_records.map` 以及 `cc_maps`（保留原有 `mapId`，不等待主线程）。事务提交后开放新注册，由 `DailyStatsManager.reloadFromDatabase()` 在后台队列重读提交后的表数据并统一发布新内存快照（绝不用改名前的内存表回写覆盖数据库）。

数据库事务提交前任何一步失败，系统按执行逆序自动撤销改动（恢复文件时若意外遇到同名冲突会立刻停止并报错以保护现场）；事务提交后则不再因菜单或缓存刷新失败而回滚。若新旧地图名在日常统计表中存在历史行冲突，迁移事务按指标语义自动合并：计数累加、`DailyMapMetrics` 合并 `metricsJson`、最高分类取较大值、计时类保留更快值、跑酷复合纪录按主副指标比较。

后续新增任何持久化存储地图注册名的表时，必须同步接入 `MapRecordRenameMigration`；新增地图专属资产应放入修订目录的 `assets/` 下，并使用与地图注册名无关的文件名（共享的 `games/buildmart/blueprints/` 目录保持原位）。

## 模板规范化与蓝图缓存

`TemplateConfigNormalizer` 以 `dont-edit-this.version: 2` 为基线，在内存中统一校验结构化坐标与向量、字段顺序、数值精度和目标修订号，未来新增结构版本时通过 `ConfigUpgrade` 追加 `v -> v+1` 独立步骤。所有已发布修订只在内存中规范化，磁盘持久化永远走草稿与新修订发布。

匹配赛建的源蓝图文件保存在 `games/buildmart/blueprints/*.yml`，编译后的二进制缓存保存在 `state/cache/buildmart-blueprints/*.ccbp`。`BuildMartBlueprint` 加载时优先读取修改时间不早于源 YAML 的 `.ccbp` 缓存，同时也兼容独立存在的二进制蓝图文件。`BinaryBlueprintCodec` 以魔数 `CCBP001` 开头，后接 GZIP 压缩载荷，依次存储方块状态调色板、方块总数、采用 ZigZag 与 VarInt 编码的相对坐标和调色板索引、蓝图名称与星级（验证方法见 [匹配赛建蓝图验证](../05-validation/04-buildmart-blueprint-validation.md)）。
