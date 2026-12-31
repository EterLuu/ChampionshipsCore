# 地图模板、空间网格与世界虚拟化

21 项本地游戏把地图分成两部分：模板保存管理员制作的内容，运行世界用于实际比赛。编辑、发布和开赛互不修改对方的文件，因此正在进行的比赛不会受新发布影响，比赛中的破坏也不会写回模板。

一张地图从编辑到比赛会经过以下过程：

1. 管理员在独立沙盒中编辑，并保存草稿。
2. 发布时检查草稿，生成一份不可修改的修订。
3. 开赛时根据游戏类型，共用只读世界或创建临时副本。
4. 比赛结束后恢复场地，或删除临时副本。

Bingo 和速通猎人使用自然生成的世界，不经过模板流程，规则见 [生存世界与代次轮换](#生存世界与代次轮换)。

## 不可变发布修订

每次发布都会在 `revisions/rev_<N>/` 中生成完整快照，包含世界、`map.yml` 和相关资产。运行时始终从同一个修订读取这些内容，不会混用新旧文件。

发布目录写入后就不能再修改。需要改图时创建草稿，需要升级世界格式时使用独立副本，需要撤回时切换到上一修订。

发布分为四个阶段：

| 阶段 | 检查内容 | 失败时 |
| --- | --- | --- |
| 打开编辑 | 地图没有被他人占用，编辑依据的修订仍然有效 | 拒绝编辑 |
| 保存世界 | 配置有效，生成副本已同步，区块和实体已写入磁盘 | 停止发布，保留草稿 |
| 暂存修订 | 世界、机制实体、蓝图和其他资产完整 | 删除未完成的暂存内容 |
| 切换版本 | 重新检查文件和基准修订，然后更新 `manifest.yml` | 恢复原清单 |

工作室和[控制台安装](../02-games/03-map-editing.md#agent-改图)共用独立的编辑世界。安装时先锁定地图，用工作室流程或系统地图所属的游戏管理器校验。刷盘卸载后重新挂载同一份世界，复验通过才保存草稿。发布时直接提交这份快照。

发布不会中断正在使用旧修订的比赛。旧修订会保留到最后一场比赛释放后，再由清理流程处理。

## 模板布局与目录标识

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

| 文件或目录 | 内容 |
| --- | --- |
| `manifest.yml` | 当前修订、上一修订、世界环境和消耗模式 |
| `revision.yml` | 该修订的世界信息 |
| `world/` | 地形、实体和兴趣点 |
| `map.yml` | 点位、边界和机制参数 |
| `assets/` | 该地图专用的材料清单、蓝图等 |
| `draft/` | 尚未发布的修改 |

一张地图由游戏和注册名共同标识。目录名通常是枚举名的小写形式，以下三项例外：

| 游戏 | 模板目录 |
| --- | --- |
| `DragonEggCarnival` | `decarnival` |
| `FrostbiteShowdown` | `frostbite-showdown` |
| `FrostbiteConquest` | `frostbite-conquest` |

命令名不一定等于目录名，例如 `riptide` 对应 `riptiderush`。以下划线开头的模板供系统使用，不进入普通地图池，例如教学模板 `riptiderush/_introduction`。

地图目录使用原始注册名，只有生成运行世界名时才转换为安全字符。代码应通过 `MapTemplateStore` 取得路径，不要自行拼接。

### 修订、草稿与回滚

`MapTemplateStore` 串行处理同一地图的发布和回滚。发布时分配新编号，同时更新 `map.yml` 中的 `prepare.revision` 和清单中的 `current-revision`。

`draft-meta.yml` 记录基准修订 `based-on-revision` 和保存时间 `saved-at`。从未发布的地图以 `0` 为基准，可以登记和编辑，但不能开赛。只有安装命令保存的草稿带 `source: agent`。工作室保存、导入和克隆都会写入新的草稿，省略这个标记。

游戏层通过 `Activation.canRollbackTo` 检查目标修订。普通地图用新的游戏配置实例加载该修订并检查 `isPrepareReady()`。激流勇进的 `_introduction` 校验教学配置，允许回滚到已停用的修订。存储层将可用的修订号写入 `previous-revision`，没有可用版本时写入 `0`。[回滚](../02-games/03-map-editing.md#导入回滚和改名)从目标修订的 `revision.yml` 恢复清单。清理时保留当前修订、回滚目标和仍在使用的修订。

## 模板版本与兼容性

清单和修订文件包含三类互不相关的版本信息：

| 信息 | 作用 |
| --- | --- |
| `dont-edit-this.version` | 告诉 `ConfigUpgrade` 如何读取 YAML 结构 |
| `current-revision`、`previous-revision` | 标识地图内容的发布版本 |
| `world` | 记录世界文件的实际格式 |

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

`TemplateWorldInspector` 直接读取每个区块的 DataVersion，记录最旧和最新值。发布时的服务端版本只供参考，不能代表每个区块都已经升级。

`format-version` 描述目录结构。`2` 表示在世界根目录下直接存放 `region/` 和 `data/minecraft/`，`1` 表示旧的嵌套目录。`paper-world-version` 来自 `paper-world.yml`，缺少时记录为 `0`。

### 为什么旧世界需要升级

创建临时世界时，Core 可以先使用硬链接，减少大文件复制。但服务端加载旧区块时会升级并改写它们，可能影响模板。因此 `TemplateWorldFormat.canLink` 只在以下条件全部满足时允许硬链接：

- 服务端 DataVersion 已知。
- 世界使用当前目录结构。
- 最旧的区块不低于服务端版本。
- 已知的 Paper 世界版本没有落后。

任何一项不满足时，Core 会完整复制世界，并提醒管理员升级模板。比赛仍可进行，但准备时间和磁盘占用会增加。

### 离线升级

`/cc map upgrade-world` 逐张处理已发布的模板。每张地图的过程如下：

1. 创建独立副本，每批最多加载 4 个旧区块。
2. 保存并卸载世界。
3. 对照原模板，确认地形、实体和兴趣点没有丢失，也没有多出额外区块。
4. 再次检查清单、草稿和占用状态，然后发布新修订。

工具不会降级世界，也不会修改旧修订。操作步骤见 [升级 Paper 世界](../03-operations/01-deployment-and-migration.md#升级-paper-世界)。

测试整套模板时，把 `CC_TEMPLATE_BASELINE_ROOT` 指向一份只读基线。基线应包含 `paper`、`worker` 和 `proxy` 三个目录，各自包含 `plugins/`。如需核对地图数和区块总数，可分别设置 `CC_TEMPLATE_BASELINE_MAPS` 与 `CC_TEMPLATE_BASELINE_CHUNKS`。设置后，`mvn test` 会运行 `TemplateBaselineTest`。

## 地图配置与局部坐标

`map.yml` 只保存当前地图需要的点位、边界和机制参数。其他内容各有固定位置：

| 内容 | 位置 |
| --- | --- |
| 玩法默认值、正式地图池和分值 | `config/games.yml` |
| 规则介绍 | `config/rules.yml` |
| 编辑界面的图标、按钮和提示 | `config/gui.yml` 与 `config/message.yml` |

模板使用局部坐标，不包含世界名和副本偏移。开赛时，每个副本通过 `BaseGameConfig.runtimeView(world, dx, dz)` 取得自己的坐标视图。X 和 Z 会加上偏移，Y 与朝向保持不变。

编辑沙盒使用零偏移绑定临时世界，保存时仍写入局部坐标。偏移只能应用一次，也不能写回模板。字段格式和代码写法见 [坐标配置](01-development.md#坐标配置)。

## 消耗模式与世界租约

消耗模式由比赛是否会改变地形决定。默认值来自 `TemplateConsumptionMode.defaultFor`，单张地图可以在清单中用 `consumption-mode` 覆盖。

| 模式 | 使用方式 | 默认游戏 |
| --- | --- | --- |
| `NON_CONSUMABLE` | 多场比赛共用只读世界 | AceRace、ParkourWarrior、ParkourTag、LaserBox、LaserShowdown、HotyCodyDusky、SulfurSoccer、CraftingFeast、IAmNotARobot、BattleBox、FrostHunter |
| `CONSUMABLE` | 创建独立的临时世界 | SkyWars、SkyBlockle、DragonEggCarnival、Dodgebolt、FrostbiteConquest、FrostbiteShowdown、RiptideRush、TNTRun、BuildMart、TGTTOS |

### 共享世界

共享世界命名为 `inst_<游戏>_<地图>_r<修订>`，关闭自动保存。同一修订只加载一次，由所有比赛共同使用。

发布新修订时，如果旧世界仍有人使用，Core 会先登记待切换版本。最后一场比赛结束并卸载旧世界后，新比赛才使用新修订。

多场竞速共用一张图时，倒计时门按玩家显示，不修改真实方块。这样一场开跑不会打开另一场的起点。

### 临时世界

临时世界命名为 `run_<游戏>_<短标识>`。`EphemeralWorldClone` 在后台准备文件，再由主线程创建世界。可以使用硬链接时，会在挂载前断开可能写入的文件，防止改动传回模板。

比赛结束后，Core 不保存并卸载临时世界，再由后台线程删除目录。删除前会确认目录仍属于这场比赛，避免误删同名新世界。

### 租约

比赛通过 `ArenaLease` 使用世界。取得租约和世界可用是两件事：

1. 申请租约，立即阻止其他操作卸载或替换世界。
2. 在后台准备文件，再回到主线程加载。
3. 等待 `ready()` 完成，才能传送玩家或读取方块。
4. 无论成功、失败还是取消，都调用 `close()`。

区块票据绑定到实际的 `World` 对象。旧比赛不能只按世界名释放票据，否则可能影响后来创建的同名世界。

### 场地准备顺序

`ArenaSlotManager` 取得租约后才创建比赛会话。会话打开后可以注册事件，但必须等主世界和辅助维度全部加载，才能读取场地。

世界就绪后，`prepareMountedRun()` 依次通知会话、创建布局并加载落点。结算后先恢复场地，再解绑会话。如果取消时世界还没有挂载，则跳过场地恢复。完整过程见 [结算、展示结束与会话释放](07-match-lifecycle.md#结算展示结束与会话释放)。

激光方盒允许多组玩家共用一张教学图。每组分别持有会话和租约，先结束的一组不能释放其他人的教学区。所有租约结束后，才能卸载世界或切换修订。

### 虚拟化配置与保护

`config.yml` 的 `world-virtualization` 控制加载方式：

| 配置项 | 默认值 | 作用 |
| --- | --- | --- |
| `lazy-arena-loading` | `false` | 开启后，第一次使用地图时再加载 |
| `idle-unload-seconds` | 300 | 世界空闲多久后可以卸载 |
| `ephemeral-cow-cloning` | `true` | 条件允许时用硬链接加快临时世界的准备 |

卸载前会检查玩家、准备任务、编辑会话、赛程预留和租约。主大厅永远不会自动卸载。

`RuntimeWorldProtectionListener` 阻止非参赛者修改运行世界，也会拦截 WorldEdit 等编辑命令。`ArenaWorldListener` 控制刷怪、植物生长、树叶凋落和珊瑚死亡。编辑沙盒使用单独的 `StudioProtection` 检查访客的写权限。

## 生存世界与代次轮换

Bingo 和速通猎人分别使用一组由主世界、下界和末地组成的三维度世界。每组称为一代，三个维度使用相同种子，并作为整体创建、启用和退役。

远程模式由 World Worker 的 `ManagedWorldSlot` 管理，本地模式由 `ManagedWorldService` 管理。玩家等待时位于独立大厅，不使用比赛世界。

### 创建与预生成

1. 在全局线程创建三个维度，并写入边界和归属标记 `.cc_world_managed`。
2. Chunky 依次预生成三个维度，服务器 TPS 较低时暂停。
3. 全部完成后写入 `.cc_world_ready`，这一代才能用于比赛。

服务器重启时，只会复用完整且未使用的最新一代。开始准备比赛或有玩家进入后，就绪标记会立即撤销，因此使用过的世界不会再次分配。

### 传送门

`MultiWorldPortalRouter` 根据来源世界找到同一代的另外两个维度。下界坐标按比例换算，并限制在边界内。前往末地时，会保护 `(100, 0)` 附近的落地平台。

等待大厅、正在预生成的世界和已经退役的世界不会开放比赛传送门。

### 退役与删除

比赛结束后，先关闭传送门、移出玩家并释放区块，再切换到下一代。新旧世界不能混用，每个槽位在空闲时只保留一代。

Folia 必须确认旧世界没有玩家、区块占用和活动区域，才能卸载。删除目录前还要逐个检查 `.cc_world_managed`。任一维度无法安全关闭时保留文件，由管理员排查。

接入细节见 [Worker 世界重置接入](../../world/world-worker/README.md#世界重置接入)。

## 多轮空间网格

正式赛可能连续使用多张消耗型地图。如果每轮都切换世界，玩家会反复加载维度。`ScheduleWorlds` 会把多轮地图提前拼到同一个世界，轮间只需要在同一世界传送。

它与 `--arena` 分区是两种不同的网格：

| 概念 | 范围 | 作用 |
| --- | --- | --- |
| 多轮空间网格 | 整个正式赛程 | 每一轮使用一格，存放不同地图或同一地图的新副本 |
| `--arena` 动态分区 | 单场比赛 | 选择同一张地图中启用哪些区域 |

例如，`--arena 2,4` 表示使用本轮地图的第 2 和第 4 分区，不表示第 2 轮和第 4 轮。

### 哪些赛程使用网格

| 轮间处理 | 游戏 |
| --- | --- |
| 每轮使用新网格，即使地图相同 | TGTTOS、TNTRun、SkyWars、SkyBlockle |
| 选择多张不同地图时使用网格，同一张图则原地重建 | RiptideRush、FrostbiteConquest、FrostbiteShowdown、BuildMart |
| 只重置比赛状态 | 其他本地游戏 |

合并前，各轮地图必须已经发布，并使用相同的消耗模式。

### 拼接规则

`AnvilGridComposer` 直接处理 Anvil 文件，每行放置 3 格，相邻两格的原点间隔 8 个 region，即 4,096 格。它会移动区块、实体和方块实体坐标，同时保持格内相对位置不变。

`TemplateGeometry` 根据实际地形文件计算位置，并拒绝符号链接。各格区域不能重叠。`AnvilRegion` 可以读取末尾没有补齐的有效文件，但会拒绝截断或损坏的数据。

`GridCellBinding` 保存每格的模板、修订和偏移。比赛通过 `runtimeView` 使用偏移，不修改模板。测试需要覆盖负坐标、跨 region 边界、同图多格和中途停赛。

## 编辑沙盒与发布

`PrepareSessionManager` 负责编辑权限、地图锁和会话。同一张地图同时只有一个持锁的发起人，允许多名管理员协作建造。正式赛已经预留的地图不能打开编辑。

进入编辑时，`TemplateEditorTarget` 优先复制草稿，没有草稿则复制当前发布版。沙盒世界命名为 `edit_<游戏>_<地图>`，配置和资产也使用独立工作目录。

| 创建方式 | 初始内容 |
| --- | --- |
| 新建空白地图 | 自动生成 5×1×5 的起始平台 |
| 克隆 | 复制同游戏地图已保存的草稿或当前发布版 |
| 从世界导入 | 复制未加载且空闲的单个世界维度 |

新建、克隆和导入得到的都是草稿，检查并发布后才能使用。命令语法见 [Map Studio](../03-reference/01-commands.md#map-studio)。

### 协作与只读参观

`PrepareListener` 在传送前核对目标世界实例与活动会话。成功跨世界后，`StudioVisits` 通过 `ActorPresenceRegistry.enterEditor` 为每名空闲管理员登记独立的 `StudioVisit`，下一 tick 展示确认框。访客和协作者共享侧栏数据，无法通过 `getSession` 获取发起人的 `PrepareSession`，也不会领取工作台、切换模式或写入背包快照。

- 弹窗回调在主线程核对玩家连接、权限、世界实例、持锁会话和一次性选择标识。访客在确认前只读，重复打开时旧按钮失效。
- `StudioProtection` 只处理编辑世界。参观时阻止建造、物品与实体交互，并仅放行传送、游戏模式、聊天等基础命令和 `/cc map`、`/cc map exit`。额外插件若直接改写世界、在后台提交操作或跳过 Bukkit 事件，应自行检查写入权限。
- 协作者放置和破坏方块时沿用发起人的 `sourceChanged` 逻辑标记复制源失效。写入草稿、发布、蓝图施工及赛道生成期间暂停协作写入。
- 离开世界或断线只解除本人的登记。发起人结束时撤销本会话的全部访问，沿用 `TemplateEditorTarget` 的撤离与沙盒回收流程。发布后即使保留同名世界，也不继承旧实例的授权。

回归时用两名管理员和一名普通玩家分别验证拒绝传送、默认只读、确认建造、切回参观和单独退出。再验证重连、发布留场及发起人断线后，旧弹窗不能恢复建造权限。自动化用例见 `StudioVisitsTest` 和 `TemplateEditorTargetTest`。

### 保存与发布

| 操作 | 草稿 | 当前发布版 | 编辑会话 |
| --- | --- | --- | --- |
| 保存 | 更新 | 不变 | 继续 |
| 发布 | 作为新修订提交 | 切换到新修订 | 默认退出，使用 `--stay` 时继续 |
| 退出 | 更新 | 不变 | 结束并恢复玩家状态 |
| 放弃 | 删除 | 不变 | 结束 |
| 回滚 | 保留 | 切换到上一修订 | 必须先无人编辑 |

放弃从未发布过的地图时，还会清理地图登记。

### 生成副本

有些地图由管理员分别建造，有些则从一个源区域复制多份。`StudioReplication` 用 `PREBUILT` 和 `GENERATED` 区分这两种方式。

修改源区域、方块或副本数量后，生成副本会标记为待同步。草稿用 `prepare.replica-extent` 和 `prepare.replica-source` 记录旧范围，因此重启后仍能正确清理多余副本。

管理员可以手动同步，发布前也会自动同步。同步失败时停止发布，避免源区域已经更新而其他副本仍是旧内容。

### 异步写入与关闭

保存、预览和试跑可能跨越多个 tick。`PrepareWrites` 会核对编辑会话和请求编号，已经取消或被新操作替代的结果不能写入。

插件停止时，`PrepareSessionManager` 会立即取消未完成写入，关闭沙盒并释放地图锁。清理代码不能依赖下一 tick，因为插件停用后任务不会再执行。

编辑界面的使用方法见 [Map Studio 指南](../02-games/03-map-editing.md)。

## 地图重命名契约

`/cc map rename <游戏> <旧名> <新名>` 会同时更新模板、正式地图池和历史成绩。WorldGuard、FAWE 等外部插件的目录不在处理范围内。

### 执行条件

- 当前没有任何编辑会话。
- 目标地图没有正在运行的比赛。
- 该游戏没有进行中的正式赛。
- 没有其他重命名操作正在执行。
- 新名称不超过 32 个字符，不以下划线开头，也不包含 `\`、`/`、`:`、`*`、`?`、`"`、`<`、`>` 或竖线。
- 新旧名称的区别不能只是字母大小写。

### 执行顺序

1. 锁定新旧名称，移除旧场地，并等待日常战绩和正式积分写完。
2. 更新待写积分日志中的地图名，再移动模板目录。
3. 更新草稿名称和 `config/games.yml` 的正式地图池，重新注册场地。
4. 在后台数据库事务中更新历史记录，提交后开放新地图。
5. 重新读取日常统计，发布新的排行榜快照。

数据库阶段会更新以下内容，并保留原有地图编号：

| 表 | 字段 |
| --- | --- |
| `player_points` | `area` |
| `daily_match_results`、`daily_player_records`、`daily_map_player_stats`、`daily_pkw_records` | `map` |
| `cc_maps` | 地图名称 |

主线程步骤最长等待 30 秒。数据库提交前任一步失败，都会按相反顺序恢复。某个恢复步骤失败时会写入日志，并继续执行剩余恢复。恢复文件遇到同名目标时不会覆盖。

数据库提交后重命名已经生效。此后刷新菜单或缓存失败，不会再撤销地图名称。

### 合并日常记录

新名称如果已有日常统计，会按指标合并：

- 次数相加。
- 最高分保留较大值。
- 用时保留较小值。
- 跑酷先比较主成绩，相同时再比较用时。

新增保存地图名的数据表时，必须接入 `MapRecordRenameMigration`。新增地图资产时放入修订的 `assets/`，文件名不要包含地图注册名，否则重命名后会失去对应关系。

## 模板规范化与蓝图缓存

`TemplateConfigNormalizer` 在读取时检查坐标、字段顺序、精度和修订号。它只整理内存中的数据，不直接改写已发布文件。需要保存时，仍通过草稿和新修订完成。

匹配赛建的蓝图有两种文件：

| 文件 | 位置 | 用途 |
| --- | --- | --- |
| YAML 源文件 | `games/buildmart/blueprints/` | 由管理员制作和维护，全部地图共用 |
| `.ccbp` 缓存 | `state/cache/buildmart-blueprints/` | 加快加载，可以根据源文件重新生成 |

缓存不早于源文件时，`BuildMartBlueprint` 直接读取缓存，否则读取 YAML 并重新生成。没有 YAML 的独立 `.ccbp` 文件也可以使用。

`.ccbp` 以 `CCBP001` 开头，后续内容使用 GZIP 压缩，包含方块状态表、相对坐标、蓝图名称和星级。坐标和索引使用可变长度整数编码，以减小文件体积。检查方法见 [匹配赛建蓝图验证](../05-validation/04-buildmart-blueprint-validation.md)。
