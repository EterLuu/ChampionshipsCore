# CC 2.0 Map Studio 地图编辑与发布

持有 `cc.admin` 权限的管理员在大厅输入 `/cc map` 即可打开 **Studio Hub**，列出全部可编辑的本地模板游戏、启用状态、可用地图数和草稿数。点击游戏进入地图列表，左键打开编辑。浏览未启用的游戏不会改变全局开关，进入编辑时再按需加载对应管理器。

工作室提示归 `config/message.yml` 的 `studio`（逐游戏提示在 `studio.games.<PascalCase>`，图标与配色取 `catalog.games.<PascalCase>`），专用界面与步骤布局归 `config/gui.yml` 的 `map-editor.games.<PascalCase>` 和 `map-editor.menus.step-list.games.<PascalCase>`。

## 不可变发布原则

`PrepareSessionManager` 为每张地图加编辑锁，`TemplateEditorTarget` 在独立沙盒世界里保存修改。已发布目录 `templates/<game>/<map>/revisions/rev_<N>/`（含 `map.yml`、地形/实体 `.mca` 和同版资产）全部只读，严禁直接修改或通过硬链接写回发布版。

| 目标 | 推荐入口 | 关键核对点 |
| --- | --- | --- |
| 修改已有地图 | `/cc map edit <游戏> <地图>` | 核对草稿基准修订、边界与点位 |
| 基于已有图做变体 | `/cc map create <游戏> <新图> --clone <源地图>` | 新名称未占用，确认来源是草稿还是发布版 |
| 执行专用批量扩容 | 控制台 `cc admin map-upgrade <目标> --audit` | 演练核对磁盘复验后再去掉 `--audit` 发布 |
| 升级 Paper 世界格式 | `/cc map upgrade-world --all --dry-run` | 核对 DataVersion、布局、占用和磁盘空间 |

发布前系统会完成副本同步、配置校验以及区块和 `world/entities/*.mca` 刷盘。使用 `--stay` 发布并留场时，验收应另外挂载独立副本从磁盘复核地形、实体和乘客层级。完整持久化机制见 [编辑沙盒与发布](../04-development/05-world-templates-and-virtualization.md#编辑沙盒与发布)。

## 新建地图到发布的基本流程

进入编辑前先退出当前比赛、观战和日常队列，并确认该图没有正式赛预留（每张图同一时间仅限一名编辑者）。以新建一张激光方盒图为例：

1. 运行 `/cc map create laserbox practice`，系统自动创建草稿并传送进临时沙盒世界（不需要选世界或确认世界）。
2. 在起始平台旁搭好主场地，用 WorldEdit 木斧选区后按 **潜行 + F** 打开检查器，在“空间与点位”录入主场地边界、双方出生点、观战点和补给点。
3. 切到“副本与场地拓扑”设好数量并点击“一键同步副本”。后续只需维护 0 号主场地，其余副本靠同步重建。
4. 运行 `/cc map save` 保存草稿，再到“空间透视、校验与版本”逐项清零校验错误。
5. 运行 `/cc map publish` 发布新修订并退出（想继续留场修改则用 `/cc map publish --stay`）。发布后按 [比赛启动指南](02-game-start.md) 试跑一局，确认出生、观战、重置与回厅正常。

## 创建、打开与克隆

`/cc map edit <游戏>` 打开地图列表，`/cc map edit <游戏> <地图>` 直接进图，编辑期间输入 `/cc map` 重新打开检查器。游戏参数填 [游戏指南](01-games.md) 第二列的命令标识；地图名最长 32 字符，不能以 `_` 或 `.` 开头，不能以 `.` 结尾或包含连续点、路径分隔符与控制字符。

| 命令 | 行为说明 |
| --- | --- |
| `/cc map create <游戏> <地图>` | 空白图首次打开在 Y=64 原点生成 5×1×5 起始平台（中心海晶灯，四周平滑石，末地为末地石砖） |
| `/cc map create <游戏> <地图> --clone <源地图>` | 同游戏内优先克隆草稿配置、世界与资产（无草稿世界时取当前发布版），新图从版本 0 起步，不影响源图 |
| `/cc map create <游戏> <地图> --from-world <世界目录>` | 仅创建新图，从未加载的独立维度目录复制地形，进入后复核点位和副本配置 |

`--clone` 与 `--from-world` 互斥且只适用于本地模板游戏。打开已有图时优先恢复草稿，否则从当前发布版复制工作世界 `edit_<游戏>_<地图>`（关闭自动保存，配置与资产隔离在 `state/.edit-*`）。编辑独立草稿期间，已发布的可用修订照常开赛；从未发布过的草稿不能开赛。

## 工作台快捷操作与连续采点

进入沙盒时先保存玩家状态，传送完成后切换创造模式。`StudioWorkbench` **不锁定任何快捷栏槽位**（第 1 格木斧和第 9 格指南针均可自由移动或替换）：

| 操作 | 效果 |
| --- | --- |
| 潜行 + F | 随时打开四页检查器；正在连续采点时则结束采点返回列表 |
| 主手右键指南针 / 潜行右键指南针 | 打开检查器 / 保存草稿并继续留场 |
| `/cc map tool` | 在背包空位补齐指南针和沙盒木斧 |
| 点位列表启用画笔 | `StudioPointBrush` 暂借当前手持槽位（原物品暂存），右键采点、左键撤销末点，动作栏显示点数，按 Q 或潜行 + F 归还物品 |

## 四页检查器

`StudioInspectorGui` 顶栏切页，信息卡展示地图、修订、完成度和副本同步状态，底栏提供保存、放弃、发布留场、发布退出和退出。关掉界面不会退出编辑会话。

### 空间与点位

- 左键录入当前位置/朝向、读取 WorldEdit 选区或进列表；右键已录点位可传送核查，右键区域恢复 WorldEdit 选区（无 WE 接口时尝试传送中心并用粒子描边）。
- 介绍参观点可 Shift + 右键清空（回退观战出生点）；硫方足球左右队换色方块列表采点时记录脚下方块的整数坐标。
- 所有本地模板均保存局部坐标：点位 `{x, y, z, yaw, pitch}`（位置最多 4 位小数、角度 2 位），方块与区域端点 `{x, y, z}`，严禁带世界名或网格偏移。

### 副本与场地拓扑

单场地游戏不涉及复制。多副本游戏先确认主场地源区，再配模式与数量：

- `PREBUILT`（预置）：保留手建副本，数量固定，逐场核对边界与出生点。
- `GENERATED`（生成）：以 0 号主场地为源，按布局清旧副本并重建其余副本。仅霜冻决斗、激光乱斗（固定 4 场）和烫手鳕鱼支持在两种模式间切换（15 秒内二次点击确认）。

改动源区、副本数或在源区内增删方块后会标记“待同步”。点“一键同步副本”可即时预览，发布时若生成模式存在源区且待同步也会自动先同步再校验；用外部命令批量改方块后建议手工点一次同步。

### 地图参数覆盖

`timer` 单位为秒，未覆盖时继承 `config/games.yml` 的游戏默认值。左键 +15 秒、右键 -15 秒（最低 10 秒），Shift + 左键输入精确值，Shift + 右键清除覆盖恢复继承。各游戏还在此页调整专属参数（如王牌竞速圈数与坠落高度、TGTTOS 消块、空岛缩圈阶段、躲避箭缩圈、硫方足球目标球数、BuildMart 传送门冷却、合成盛宴客流、TNT 飞跃淘汰高度、烫手鳕鱼道具等；空岛缩圈行用 Shift + 右键删除）。

### 空间透视、校验与版本

沙盒默认开启 `StudioVisualizer` 空间透视：每 15 tick 仅向编辑者发送一帧粒子（96 格裁剪，每帧最多 320 个粒子），绿为主场地、紫为其他区域、青为观战点、金为介绍/单点、橙为列表点。点击校验项重检，点具体报错跳对应页面。有上一修订时支持 15 秒内二次点击一键回滚。

## 保存、发布与退出

| 命令 | 作用 |
| --- | --- |
| `/cc map save`（或 `/cc map draft save`） | 保存世界、配置和资产到草稿并留场 |
| `/cc map publish` | 必要时先同步副本，校验通过后发布不可变新修订、清理草稿并退出 |
| `/cc map publish --stay` | 同上发布流程，但继续留场编辑（后续保存基于新修订建草稿） |
| `/cc map exit` | 保存草稿、恢复玩家原状态、释放沙盒与编辑锁（断线或停服也会尝试收尾） |
| `/cc map discard` | 退出并丢弃当前修改，**同时删除本地已保存草稿**（未首次发布时一并移除登记；检查器内有二次确认，命令直接生效） |

## Bingo 预设

Bingo 和速通猎人按代动态生成三维度世界，均不进入 Map Studio。Bingo 在 `config/games.yml` 的 `games.Bingo.presets` 维护具名预设（时限、散布和永久效果归各自预设，三维度边界和预热半径共享），在 `games.Bingo.formal-maps` 填预设名即可用于正式赛，详见 [世界游戏执行与调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参)。

## 导入、回滚和改名

- **导入地形**：`/cc map import <游戏> <地图> <世界目录>`（或列表 Shift + 左键），要求无人编辑，可新建或**替换已有草稿地形**（保留原配置和资产）。源目录必须是服务端内含区块、未加载、未挂载且非内置保留的独立维度目录，导入后进 `edit` 复查再发布。
- **版本回滚**：`/cc map rollback <游戏> <地图>`（或列表 Shift + 右键），要求无人编辑，交换当前修订和上一修订，保留独立草稿。
- **地图改名**：`/cc map rename <游戏> <旧名> <新名>`，同步迁移模板目录、配置与数据库历史记录；要求无编辑、所有副本空闲、无预留且该游戏无进行中的正式赛。
- **永久删除**：在地图列表 30 秒内右键同一地图两次会永久删除登记、所有发布修订和草稿；只想撤销改动请用 `discard`。

## 各类游戏的副本布局要点

- **激光方盒**：总数含 0 号主场地，沿 X 轴按“宽度 + 128 格并向上对齐区块”复制，正式赛每轮至少需队数一半的场地。
- **霜冻决斗与激光乱斗**：生成模式按 2×2 排列（X/Z 间距为尺寸 + 128 格对齐区块），出生点与霜冻补给点随主场地平移；激光乱斗预置模式需逐场核对出生点。
- **跑酷追击**：每个副本包含两条赛道和 A、B 准备点，赛道 1 为 A 追 B 逃，赛道 2 对调，各自配边界、追逐点与逃生点组。
- **TNT 飞跃**：源选区决定粘贴原点、范围和顶部，核对 `elimination-y`（支持负数与小数）。
- **匹配赛建**：保留手建资源大厅，0 号基地作模板，可分配基地从 1 号起计数，大厅与基地各配传送门落点。

## 正式赛九图扩容

仅限持有 `cc.admin` 的控制台执行。先用 `cc admin map-upgrade --status` 查看各图修订、草稿和容量；在空服无比赛、无预留、无编辑会话时，用 `cc admin map-upgrade <目标> --audit` 在独立编辑世界完成演练、刷盘卸载并重新挂载校验（不写草稿也不发布），确认通过后再去掉 `--audit` 发布：

| 目标 | 涵盖单图键 | 扩容与发布内容 |
| --- | --- | --- |
| `tier1` | `test_kitchen` | 基准为第 9 版无草稿，调整外卖抢单参数（首单 30 秒、限时 90 秒、间隔 20 秒、首名加成 100%），不改建筑、复验 928 个厨房点位和净空后发布第 10 版 |
| `tgttos-tier2a` | `trial_1`、`trial_2`、`trial_3`、`trial_5` | 仅扩出生框，分别达到 80、66、66、66 个安全格（rev 2） |
| `tier2` | 上述四图加 `boat`、`trial_zone` | `boat` 扩至 70 格；`trial_zone` 设限高偏移 48、同步四盆并校验机制实体（rev 2） |
| `tier3` | `trial_6`、`skywars_16` | `trial_6` 鞘翅平台保留前缘与消失门（rev 2）；克隆 `test_first` 生成 `sample_large`（rev 1） |
| `all` | 全部九图 | 按上述顺序逐图校验、独立提交 |

控制台逐图输出 `START`、`VERIFY`、`DISK VERIFIED`、`PUBLISHED rev_N` 和 `DONE`，目标版已存在时只复验；遇 `FAILED` 中止批次排查。新空岛乱斗图验收通过后，再单独调整 `games.SkyWars.formal-maps` 并重载检查。

## 场地几何验收

- **烫手鳕鱼**：优先读显式 `ceiling-offset`，否则取各盆出生、道具、陨石最高相对 Y 向上取整加 16（无正值取 12），`HotyCodyDuskyPrepareFlow` 校验出生点低于限高且高于 `safe-floor-offset`。`BasinMechanisms` 按 [机制实体白名单](../04-development/11-engineering-constraints-and-standards.md#三满编容量与几何验收) 复制，连续同步两次后各盆实体数、独立 UUID 和乘客树均不得膨胀。
- **去到另一边**：`StartCells` 的 Y 为地板层，逐格校验实心支撑和脚、头两格安全净空；正式图至少保证 64 个独立安全格。
- **空岛乱斗与空岛纷争**：四人笼统一使用 `Material.GLASS`（脚下 3×3 玻璃 + 下方 3×3 实心落地 + 外圈 5×5 三格高墙），全部落在 `clearGlassCage()` 的 ±5 清理范围内且不混入装饰玻璃；半径 90 的图将可走外缘控制在 R ≤ 87。

## 人机验证地图版本

新建人机验证草稿后在“副本与场地拓扑”设好赛道总数并点击“一键同步副本”。只有新建登记过的草稿允许从结构模板初始化 0 号主场地，之后只改主场地、调赛道数时重建其余副本。发布前逐道检查四处起点和终点的实心地板；配置中的 `prepare.pending-lanes` 在重试时继续负责清理残留赛道，若首次建场中断留有 `prepare.master-initializing: true`，需人工核查世界后处理。

## 赛前规则介绍配置

规则文案按游戏集中维护在 `config/rules.yml` v2 的 `games.<PascalCase>`（四节各 1–4 行、单行 ≤ 30 码点纯文本，加上带 `<accent>` 的两段公告，见 [游戏介绍的统一格式](../04-development/06-game-integration.md#游戏介绍的统一格式)）。地图本身只配参观点 `spawns.introduction`、参观模式 `spawns.introduction-game-mode` 和交互教学开关。

空岛两项游戏的 `shrink-time` 按剩余秒数降序配置，每条格式为 `"开始秒数:结束秒数:目标半径:目标上界高度"`，下界按比例同步收拢，两段之间边界静止。激流勇进关卡编辑和性能说明分别见 [激流勇进关卡与编排](06-riptide-stage-mechanics.md) 与 [编辑性能检查](../05-validation/05-riptide-editor-performance.md)。

## 匹配赛建蓝图

### 蓝图编辑、导出与审查

在 `/cc map edit buildmart <地图>` 的“空间与点位”进入“小建筑修改与新建”，插件会将选中建筑放入 0 号基地首个普通建筑区并传送过去。完成后右键实体提交按钮、点菜单提交或执行 `/cc map save` 即可保存（`/cc map exit` 会取消未提交施工并保存地图草稿退出）。提交时会对照本图 `assets/material-manifest.yml` 校验材料可达性（不可达直接拒收），并对六面完全被紧邻不透明面封死的方块发出提醒。

也可以用 WorldEdit 框选成品建筑通过命令导出或审查（蓝图长宽高均不超过 7 格，忽略空气保存相对最小角偏移，源文件位于 `games/buildmart/blueprints/<名称>.yml`，二进制缓存位于 `state/cache/buildmart-blueprints/<名称>.ccbp`）：

```text
/cc map blueprints create <蓝图名> [星级]
/cc map blueprints audit <蓝图名|all> [地图] [页码]
/cc map blueprints preview <蓝图名|all> [地图] [页码]
```

蓝图不应包含纯展示性地形底板，但船底、台基、舞池和植物基质属于主体结构需保留。完成判定、支撑和六面遮挡规则见 [BuildMart 蓝图验证](../05-validation/04-buildmart-blueprint-validation.md)，离线批量审查见 [BuildMart 审查脚本](../../scripts/README.md#buildmart-审查)。

### 材料牌、区域保护与铜规范化

普通建筑区提交按钮正上方 3 格自动展示当前蓝图所需材料（每行两种，使用客户端原版译名，黄金区不显示）。普通和黄金展示区按完整 7×7×7 空间与底部地面保护，阻止流体和活塞跨区。建材区在最后一次采集后满 20 秒无人采集时自动复原快照。

匹配赛建内铜方块不氧化、匹配不区分涂蜡。保存蓝图时自动去蜡，并将无法由同氧化阶段完整铜块即时合成/切石的部件（铜栏杆、铜链、铜箱、铜门、铜傀儡雕像、铜灯笼、铜活板门、避雷针）统一规范为未氧化版本；保存材料区时会同步生成最新的 `assets/material-manifest.yml`。

## 世界兼容性与升级

YAML 结构版本（v2）、内容修订（`current-revision`）和世界区块格式（`world` 指纹）互相独立。升级 Paper 后先跑 `/cc map upgrade-world --all --dry-run`，再按 [升级 Paper 世界](../03-operations/01-deployment-and-migration.md#升级-paper-世界) 逐图转换发布，需要恢复时执行 `/cc map rollback <游戏> <地图>`。

## 资源目录

以下路径相对于 `plugins/ChampionshipsCore/`：

```text
config.yml
config/                         # games.yml、gui.yml、message.yml、rules.yml、scoreboards.yml
games/
  bingo/                        # cards/、tags/、tierlists/
  buildmart/blueprints/         # 跨地图共享蓝图 YAML
  iamnotarobot/                 # structures/verification*.nbt
  riptiderush/introduction.yml  # 激流教学配置
templates/<游戏目录名>/<地图>/
  manifest.yml                  # 当前/上一修订指针、环境、消费模式与世界指纹
  draft/                        # 草稿配置、世界与资产
  revisions/rev_<N>/            # 只读发布快照：world/、map.yml、assets/、revision.yml
state/                          # 积分 WAL、Redis 实例 ID、默认 SQLite 库与导出文件
  cache/buildmart-blueprints/   # .ccbp 编译缓存
logs/                           # championshipscore.log 与 archive/
```

首次发布前 `draft/map.yml` 的 `prepare.revision` 为 `0`；基于 `rev_1` 保存草稿时该值与 `draft-meta.yml` 的 `based-on-revision` 均为 `1`；发布为 `rev_2` 后 `revisions/rev_2/map.yml` 与 `manifest.yml` 的 `current-revision` 同步为 `2`。

各游戏模板资产路径：常规副本为 `assets/schematics/arena.schem`，人机验证为 `assets/schematics/venue.schem`，合成盛宴为 `assets/restaurant.schem`，匹配赛建为 `assets/schematics/base.schem`、`assets/schematics/material-zones/` 与 `assets/material-manifest.yml`。蓝图审查报告写入 `state/audits/buildmart/latest.json`。地图改名的完整事务流程见 [地图重命名契约](../04-development/05-world-templates-and-virtualization.md#地图重命名契约)。
