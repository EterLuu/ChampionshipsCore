# Bingo 共享引擎与 Folia Worker 开发准则

本页面向维护 Bingo 玩法、扩充题库与奇遇以及排查 Core 与 Folia Worker 跨服故障的开发者。所有运行配置都以 Core 插件目录为基准；跨服部署和消息流见 [worker 跨服架构](../01-getting-started/02-world-remote-architecture.md)，回归步骤见 [Bingo 回归与排障](../05-validation/07-bingo-regression.md)，世界换代与监督脚本接入见 [World Worker 说明](../../world/world-worker/README.md#世界重置接入)。

## 代码入口速查

| 改动目标 | 核心实现位置 | 必须同步核对的范围 |
| --- | --- | --- |
| 卡池、难度与抽题 | Core 的 `games/bingo/task/pool`、`TaskGenerator`、`BingoRoundPlan` | 运营卡池、注册表解析、开局装备排除、投票、差异卡与换题 |
| 玩法模式或奇遇 | `shared/common` 的 `BingoMode`、`BingoRemix`、`BingoVariantRules` 与引擎的 `BingoBoard` | 开局请求、两端执行、文案、判胜、重放与战绩 |
| 新增观察条件 | `shared/platform-bukkit` 的 `bingo` 包、Core 的 `BingoRound`、Worker 的 `WorkerObjectives` 和 `WorkerProgress` | 题目 ID、资格校验、线程安全、基线、换题重置与热路径开销 |
| 准备、散布与回场 | `BingoConfig.startRules`、`BingoSession`、`BingoArrivals`、`WorkerPreparation`、`WorkerArrivals` | `BingoStartRules`、断线重连、迟到回调、倒计时与超时保护 |
| 卡片地图、菜单与消息 | `BingoTaskSpecMapper`、`FrozenBingoTaskText`、`WorkerTaskDisplay`、`BingoCardPainter`、`BingoCardMenu` | 统一文案、3/4/5 阶尺寸、选手与观众视角、原版图标及数量 |
| 完成判定、积分与排名 | 引擎的 `BingoScoringEngine` 与 `BingoResult` | `RemoteBingoScoring`、`DailyStatsManager`、正式积分 WAL 与两端展示 |
| 跨服命令与崩溃恢复 | Core 的 `games/world/execution`、`games/world/bingo`、`games/bingo/execution`，Worker 的 `WorkerCommands`、`WorkerMatchRegistry` | common 协议、Redis、数据库、Worker 磁盘凭据与进程重启 |

Core 侧的 `games/bingo/` 根包只保留注册入口 `BingoManager`：数据库读写集中在 Core 的 `database/`，与平台无关的纯规则位于 `world/bingo-rules`，两端共用的 Bukkit 逻辑放在 `shared/platform-bukkit`。Worker 绝不直连 Core 数据库，也不读取 Core 的卡池或本地配置文件。修改跨服接口时，务必同步更新调用方、默认资源、实际配置、测试和文档；删除旧分支前先排查现网配置与历史持久化消息。

## 开局和配置边界

Bingo 与速通猎人各自占用 `worker` 上的一个独立槽位，并分别在 Core 的 `config.yml` 中配置执行位置。新场次的世界边界和预生成半径可通过管理命令统一调整（见 [世界游戏执行与调参](../03-operations/01-configuration-reference.md#世界游戏执行与调参)）。`world-games.bingo.execution-mode` 按 `WorldExecutionMode` 取值，只接受 `LOCAL` 和 `REMOTE`：

| 执行模式 | Core 侧场地与执行 | 事件、展示与释放边界 |
| --- | --- | --- |
| `LOCAL` | `BingoManager` 注册常驻 `BingoSlot`，用 `BingoVenue` 管理三维度；每次准入新建 `BingoSession`，共用名册、时钟和计分 | `onOpen()` 经 `EventScope` 注册 `BingoEvents`，`BingoSidebar` 读本局任务；赛后关闭作用域、释放会话并轮换 `WorldTriad` |
| `REMOTE` | `RemoteBingoAdmission` 创建一次性 `RemoteBingoSlot`（`RemoteClusterVenue` 无本地几何或落点）；Core 只追踪场次、代次、名册与结算，不建本地 `BingoSession` | Worker 侧由 `WorkerMatchSession`、`BingoWorkerRuntime`、`WorkerListener` 和 `WorkerSidebar` 承接；Core 等待该场真实 `RELEASED` |

在 `LOCAL` 模式下，卡片菜单、题卡物品和指南针按 `BingoManager` 的服务生命周期装卸；每局 `BingoSession` 持有当前 `WorldTriad` 并按维度套用 `BingoWorldRules`，开赛后经 `MultiWorldPortalRouter` 绑定同代门户，结束时释放通道并异步预热下一代，三维度全部就绪后整组切换。

`BingoStartRequest` 实现 `WorldStartRequest`，由 `WorldExecutionRouter` 按执行模式路由到对应网关。`BingoManager` 在后台线程读取卡池 YAML，仅允许当前加载代次切回主线程解析运行时注册项、构建配方索引并发布新题库；已经开局的比赛种子、队伍、题面与参数保持冻结不变。执行模式、目标 Worker 与代理通道变更必须重启生效；热重载停用 Bingo 时会先撤销准入与活动场次，而回程心跳、收件箱和遗留资源交还仍由 Core 进程持续兜底。

四种运行模式在开局条件、时长与结算上的差异如下：

| `GameRunMode` | 开局条件与规则 | 时长、难度权重与结算 |
| --- | --- | --- |
| `GAME` | 登记名册，固定 `POINTS` 模式，离线成员可晚到入场 | 读取地图预设秒数与 `cards.difficulty-weights`，仅局内展示分数 |
| `EVENT` | 正式赛名册，固定 `POINTS` 模式，支持正式赛相邻轮世界交接 | 读取预设秒数与赛事倍率，按冻结奖励和确定性交易 ID 入正式账 |
| `DAILY` | 排队、投票与奇遇机制，开赛核对必到选手 | 使用难度基础时长与权重，写入独立日常战绩 |
| `TEST`、`TEST_EVENT` | 需显式启用测试入口，按测试身份、会话、代次与轮次准入 | 支持指定难度与奇遇，按难度权重和地图秒数运行，积分严格隔离打标 |

赛前规则说明配置在 `config/rules.yml` 的 `games.Bingo` 下（包含目标、玩法、计分、提示与 `announcement` 公告），地图本身只负责空间与参数；远端由 `BingoManifestFactory` 冻结清单，本地直接执行回合计划。开启介绍时预留 45 秒（缺介绍点时回退到世界出生点），介绍与准备时钟未结束前严禁提前发放可用题卡或装备。

预设参数、散布逻辑与日常投票遵循以下关键边界：

- **预设与准备时钟**：[Bingo 预设](../02-games/03-map-editing.md#bingo-预设) 统一维护在 `config/games.yml` 的 `games.Bingo.presets`（`BingoConfig` 和 `MineHuntConfig` 均为只读配置视图），提供 `timer`、散布参数和 `permanent-effects`（旧配置缺时限时默认使用 `games.Bingo.rules.default-timer`）。准备阶段默认 10 秒，全队安置完成后再走 5 秒最终倒计时，开局附带 180 秒 PvP 保护。
- **本地散布与超时兜底**：本地普通局在 `scatter-jitter` 为 0 时按圆盘采样、正值按环形采样（`scatter-radius` 单位为格）；`DAILY` 固定半径 180、抖动 32、尝试 40 次且不给常驻药水效果。`scatter-max-tries` 在 `LOCAL` 限制单人候选次数，在 Worker 限制每队可加载的候选区块总额度（跨所有搜索阶段共享）。本地散布等待上限为 1200 tick；Worker 搜索队伍落点与执行全队安置各有 1200 tick 无进展保护，测试连接的入场放置另设 10 秒上限。
- **远程多队分区散布**：`WorkerScatterPlan` 在 16,000 格边长的世界内留出 3,000 格边缘，所有候选区块落在两轴 `[-5000, 4999]` 范围内。单队从全区采样；多队先按方格间距分配专属区域，本区预算为总额度的一半向下取整（最少 1、最多 8），前半段优先搜索首选区，后半段使用扩展区，余下次数再到其他区域寻找并全程跳过已试区块。满编 16 队时，任意两队候选区块最近点间隔至少 1,024 格且分属不同的 512×512 分区（更密网格取 1,024 与中心间距一半向下取整的较小值）。本区搜索期间先预留整块扩展区，定址后只保留落点区块；跨区换点前必须先取得新预留，绝不与其他队伍正在搜索的范围重叠。
- **安全找点与原子安置**：`WorkerTeamScatterService` 每队最多同时发起 1 个区块请求、全局最多 4 个，`SafeScatterService.findSafeLocationInChunk` 在所属区域线程内单个区块最多扫描 256 列。地形不安全时把该队排到队尾继续找，遇到区块加载错误则直接终止。无论额度耗尽、取消还是超时，**绝不允许把找不到落点的队伍敷衍塞回公共出生点**。`WorkerPreparation` 搜索期间若有玩家重连，先恢复等待状态，不把整批找点算在一次重连头上；所有队伍都定好落点并在全局线程受理后，再重新读取本轮在线连接，统一发装备、同队共落点传送并启动 5 秒倒计时。`WorkerTeamScatterService` 只合并同一个实体的在途传送（两个 `Player` 即使 UUID 相同也可能属于不同连接），每次区块回调与提交传送前都要复核当前场次、阶段、连接与角色，并在操作结束清除实体引用：失效连接不能记作已安置，也不能因它的失败中止比赛，但当前有效连接的真实传送失败仍必须阻断开赛。
- **日常投票与奇遇**：`DailyBingoVoteController` 统一持有当前投票与资格（模式、难度、线数共用 `daily-vote.seconds`，创世另用 `genesis-seconds` 和 `genesis-options`），点击操作必须匹配当前投票、页面和连接。奇遇由 `games.Bingo.rules.remix.enabled` 与 `remix.chance`（0 至 100 的百分比）控制。`dailyDurationSeconds()` 按难度取基础时长（15/30/45/60/90 分钟），改卡类奇遇加 10 分钟，合作模式固定 60 分钟。

## 卡池与题型扩展

`BingoManager` 在配置生效时构建任务池：后台线程读 YAML，主线程解析原版进度、实体、材质与合成配方。创世投票与正式题卡共享同一批已解析任务，局内复用生成器和标签匹配结果，锁定与完成状态按卡隔离。服务器配方变动后重新加载内容并校验回调代次。

`world/bingo-rules` 中的 `BingoBoard` 统一管理格位变化、锁定、换题和结束判定，视差排列、还原与变体时钟也在共享引擎内完成，平台层只负责调度与视图投影。最后一格被锁定时立即触发终局判断；换题后旧题面的迟到观察会被丢弃，但整场累计事件计数与完成序号继续保留。

### 添加已有类型的题目

1. **选中目标卡池**：在 `config/games.yml` 的 `games.Bingo.rules.cards.selected` 填写 `games/bingo/cards/<名称>.yml` 的文件名主体，启动后核对加载日志中的实际文件名、有效总数和排除数（写错名称可能静默回退到默认池；调试新题建议使用独立测试池文件）。
2. **写入分组条目**：把共享瓶颈的题目放进 `categories`（同一分类每张卡最多抽 1 项，组内成员共享抽取机会），独立条目放进 `singletons` 下对应类型。通配符支持 `*` 与 `?`，以星号开头的 YAML 标量记得加引号。
3. **配置难度与标签**：按稳定的 `objectiveId` 在 `games/bingo/tierlists/<名称>.yml` 的 `tiers` 下覆盖难度（`cards.tierlist` 指定表名，未匹配则沿用条目内联难度，缺省为 `MEDIUM`）；在 `games/bingo/tags/<标签>.yml` 的 `values` 下按相同 ID 模式打标签，配合 `filters.exclude` 排除或 `filters.caps` 限制单卡上限（维度标签如 `dim:the_end` 会自动生成）。
4. **验证过滤后的池容量**：综合开局装备排除、维度、注册表校验、难度权重和主体去重，确保覆盖所有卡片尺寸（3/4/5 阶）、换题奇遇和个人差异卡后仍有足够候选——凑不齐整卡会直接拒绝生成，不会拿无关物品凑数。`REMOTE` 模式在通配符展开后还会对照 `RemoteBingoContent` 共同内容基线，并在生成清单与 Worker 编译阶段做二次校验。
5. **双语与全链路复核**：在中英文环境下分别检查地图绘制、卡片菜单、聊天通知和完成判定；即便是纯资源改动，也要确认现网配置选中的是目标卡池文件。

下面是一个追加条目的结构示例（需要合并到对应卡池的同名列表中，单靠这几条不足以生成整卡）：

```yaml
categories:
  - id: camp_supplies
    dimension: overworld
    members:
      - { material: CAMPFIRE }
      - { material: LANTERN }
singletons:
  sets:
    - { one_of: ["*_WOOL"], icon: WHITE_WOOL }
    - { all_of: [TORCH, SOUL_TORCH], icon: TORCH, label: torch }
  mine:
    - { block: OBSIDIAN, count: 4 }
  advancements:
    - { path: story/mine_stone }
```

各卡池分组对应的稳定 `objectiveId` 和跨服协议任务类型如下：

| 卡池分组与字段 | 稳定 `objectiveId` | 协议类型与校验要点 |
| --- | --- | --- |
| `items.material` | 材质名 | `item`，校验数量并区分获取与合成 |
| `sets.one_of` | `set:<名称或图标>` | `item_set`，多项任选，校验每个成员与显示图标 |
| `sets.all_of` | `all:<图标>` | `all_of`，要求同一次库存快照（含副手）集齐全部成员 |
| `potions.effect` + `form` | `potion:<形式>:<效果>` | `potion`，严格区分饮用、喷溅和滞留，不能只看玻璃瓶材质 |
| `advancements.path` | `advancement:<路径>` | `advancement`，首次入卡时只撤销本题目标条件，重复入场不重复撤销 |
| `mine.block`、`craft.item`、`kill.entity`、`statistics.stat` | 分别以 `mine:`、`craft:`、`kill:`、`stat:` 开头 | `statistic`，明确主体、计量单位与本局增量基线 |
| `events.trigger` + `param` + `count` | `event:<触发器>:<参数>`（`count > 1` 时追加次数） | `event`，按触发器校验所在世界、事件取消状态、对象与持续时间 |

`TaskGenerator` 基于本轮种子与候选索引抽题。五档难度依次为 `EASY`、`MEDIUM`、`ADVANCED`、`HARD`、`VERY_HARD`，固定积分局默认权重 `[3,5,2,1,0]`（权重为 0 的档位在分组前直接排除）；日常与测试的玩家难度取自 `BingoDifficulty`，与单题难度是两套独立维度。创世预选、颜色与下界分批抽取共用同一张卡的主体、分类和标签限额；可合成物品还有一定概率转为合成题，做固定样例验收时需核对实际生成的任务类型。

### 事件题的准入与路由

`shared/common` 中的 `BingoEventTrigger` 是事件触发器键名、观察类别、计数范围和参数约束的唯一定义源（枚举名按 `Locale.ROOT` 转小写即 YAML 与协议清单使用的稳定键）。切勿在 Worker 里私自维护第二套字符串白名单；重命名触发器会波及 `objectiveId`、难度表、标签、语言包和已生成清单，改动前务必全局排查引用。

| 观察类别 | 支持的触发器 | 参数与计数约束 |
| --- | --- | --- |
| 单次事件 | `eat`、`drink`、`break_item` | 填食物材质、`WATER_BOTTLE`、具体物品或 `TOOL`/`ARMOR`；蛋糕按方块交互判定 |
| 单次事件 | `die`、`tame`、`breed`、`leash`、`enrage` | 死因取 `BingoEventSignals.resolveDeathCause` 输出；实体题限事件可产生的实体类型；激怒仅认末影人与僵尸猪灵 |
| 单次事件 | `use`、`place`、`name` | `COMPOSTER`、`PAINTING` 或 `HANGING_SIGN`，以及 `BingoNameTagObjective` 识别的命名动作 |
| 单次事件 | `toot_goat_horn`、`remove_effect_milk`、`shield_disabled`、`shoot_firework_crossbow`、`use_brush`、`use_golden_dandelion`、`fill_campfire`、`construct_copper_golem`、`explode_end_crystal` | 不填 `param`；山羊角要求原生乐器事件与实际使用中物品，烟花弩同时核对发射来源与弹射物 |
| 当前状态 | `wear`、`wear_full_enchanted`、`wear_dyed`、`effect`、`effect_at_once` | `wear` 填盔甲家族（其中 `CHAIN` 穿任一件即可）；染色按不同颜色去重计数（最多 4）；状态效果填实际效果标识，同时效果用 `count` |
| 当前状态 | `reach_level`、`reach`、`hunger_empty`、`spy`、`leash_unique` | 等级填正整数 `param`；地点取 `BEDROCK`、`HEIGHT_LIMIT`、`NETHER_ROOF`；望远镜填实体类型；拴绳数按当前拴住的不同生物种类计算 |
| 当前状态 | `unique_collect`、`all_collect`、`stack_of_64`、`fill_inventory_unique` | 集合由 `param` 展开成员，分别要求集齐不同种数、全部成员、一整组 64 个或主背包全部槽位互不相同 |
| 跨次累计 | `craft_unique`、`eat_unique`、`breed_unique`、`spy_unique`、`compost_unique`、`advancement_count` | 按单人去重统计，进度键排除配方解锁与重复授予；前五种分别累计合成结果、食物、繁殖生物、望远镜观察物种和堆肥食物 |
| 跨次累计 | `eat_all`、`kill_family`、`kill_unique`、`visit_biomes`、`wear_duration` | 吃全集合取已吃集合与本题成员交集；家族击杀用 `UNDEAD`、`ARTHROPOD`，不同敌怪用 `HOSTILE`；群系按键去重；持续佩戴 `CARVED_PUMPKIN` 的 `count` 单位为分钟 |

事件题的校验和路由链路环环相扣：

- **计数与集合校验**：`count` 默认 1，显式值必须为 1 至 64 的整数，单次事件固定为 1（不要靠给固定条件塞 `count` 来硬凑累计题）。`unique_collect`、`eat_all` 和 `visit_biomes` 展开后的不同有效成员数必须够用，`all_collect` 至少有 1 个成员；集合图标也参与构成稳定 ID，同类题应避免 ID 冲突。
- **加载与基线过滤**：`TaskPoolLoader` 对拼写错误、非法次数和空集合输出告警，`TaskPoolSpec` 解析实际注册项，`EventTask` 校验展开目标；`REMOTE` 抽题前还会再过一遍 `RemoteBingoContent` 与 `BingoContentCatalog`。注意非法条目被滤掉会悄悄缩减题池容量，因此除了确认还能抽出整卡，还要核对期望的每个 ID 确实留了下来，且必须实测玩家在游戏里真能触发。
- **共享观察与编译求值**：共享事件监听放在平台层 `BingoObjectiveListener`（本地经 `BingoSession.onOpen` 挂在 `EventScope` 的 `BingoEvents` 上，远端由 `WorkerListener` 订阅，常规观察统一用 `MONITOR` 且 `ignoreCancelled = true`）。Core 的旁观门禁与 Worker 的会话校验继续兜底；死亡恢复、掉落策略、区域访问和延迟检查由各自服务端负责，凡涉及装备、实体或方块交互都必须确认交互真实生效，绝不把被取消或无效操作算作完成。`BingoEventObjectiveRule` 按当次题面编译（本地归 `BingoRound.LayoutProgress`，远端归 `WorkerObjectives`）：单次事件只匹配对应信号格，状态和累计题交由 `BingoEventObjectiveEvaluator` 求值，计数更新只重查可轮询事件；换题时保留 `BingoObjectiveProgressTracker` 的整场累计，暂停连续计时并重建题面索引、统计基线和短期方块动作，绝不复用旧布局回调。

### 新增全新题型或玩法奇遇

**新增全新题型**（能用现有事件、统计或集合描述的优先直接扩充 YAML 资源）：

1. 先在被测模块同包测试里写出四个最小用例：满足条件、不满足条件、重复触发和失去资格。
2. 在 `TaskData` 及其实现类声明新语义，在 `PoolEntrySpec`、`TaskPoolLoader`、`TaskPoolSpec` 完成解析、展开和运行时注册表校验，保证稳定 ID、难度表和标签共用同一主体，并明确未知注册项、空集合、非法数量和缺图标的处理策略。
3. 在 `RemoteBingoContent`、`BingoTaskSpecMapper` 和 common 校验中补齐跨服基线检查、冻结名称/数量/参数/图标与二进制往返测试；若新增字段无法被旧读写端无损兼容，需升级协议版本并安排成对切换。
4. 把共享观察逻辑放进 `shared/platform-bukkit` 并接入本地与 Worker，同时在 `WorkerManifestValidation` 里对基础卡、差异卡和所有换题批次做开局前检查——任何会在第 4 分钟换题时才暴雷的非法题目，都必须在开局准备阶段就拦截掉。
5. 确保无关事件第一时间快速返回；单次观察只构建一份 `BingoItemCounts` 复用于物品、套装和药水判定，避免对每个候选格重复扫背包、配方表或反复解析富文本。

**新增玩法奇遇或变体**：

1. 先明确新变体改动的是抽题、可见性、可尝试资格、观察、胜负、时长还是世界规则，只在对应所有者里修改；同步检查 `BingoRemix.random()` 是否纳入随机池，显式维护 `modifiesCard()`、投票展示、测试覆写、物资和死亡规则。
2. 所有随机结果必须在 Core 预先生成并冻结：`DIFFERENTIAL` 固定各队与个人 UUID 的题面，重连续用原卡；`VARIATION` 预先生成每 4 分钟一次的替换批次，按逻辑格号升序替换尚未有人完成的格子；`SCALE` 选 3 或 4 阶；奇遇 `SPEEDRUN` 固定 3 阶（注意它与同名的连线模式分属两个独立字段）。
3. `BingoBoard` 统一处理格位、锁定、隐藏、换题和终局条件：`CHAIN` 从第二格起必须与已有格四邻接，`FINALE` 在剩余格全部完成或锁定时收尾，`PARALLAX` 的菜单和地图共用查看者排列顺序并在完成后归位。每次改动都要同时验证逻辑格号、画面位置与连线归属。
4. 题面变化时必须让旧观察回调失效，重建依赖当前题目的基线和索引，同时保留整场累计完成序号。把题面版本与 `displayRevision` 分开管理，画面无变化时直接复用原不可变视图，绝不把比赛、Player 或临时队伍长期挂在全局渲染器上。

## 判题与线程安全

- **实体线程与锁边界**：Core 调度、Worker 全局阶段、实体操作、区域访问和异步 I/O 均遵守 [比赛生命周期](07-match-lifecycle.md)。操作玩家背包、药水、统计、传送和 UI 必须在目标实体线程执行，跨区域只传不可变快照；会话锁内只做资格判断和序号分配，绝不阻塞等待 SQL、Redis、区块加载或其他实体回调。
- **每次判定复核完整身份**：无论同步触发还是 `WorkerProgress.Check` 的异步回调，执行前都要逐项核对原场次、阶段、当前玩家连接对象、选手角色、真实游戏模式、题面和可尝试格——不能只凭 UUID 去查当前在线玩家。动态旁观按角色版本增删，受管旁观与原版手动旁观一律没有计分资格。
- **进度与统计基线**：`BingoAdvancementBaselines` 只针对当前题面上的进度题工作，首次准备和换题仅撤销新加入题目的已获条件，不影响无关进度，重连和连续布局间也不重复撤销。统计题全部按本局增量计算，持续佩戴或状态类题目只累计在线且具备参赛资格的时间，离线或失格立即切断计时区间。
- **矿石、行程与方块交互**：`BingoStatistics` 统一统计目标与基线，普通矿石与深层矿石分别只读且互不丢数；`StatisticTask.threshold` 将行程题每单位 10 格换算为 1,000 厘米。Core 侧移动事件统一经 `ScopedEventRouter` 的 `EventScope.onMove`（HIGH 优先级）路由到 `BingoEvents.handleRoutedPlayerMoveHigh`，禁止为每个场地单独注册 `PlayerMoveEvent`；移动只按当前载具统计定位候选格，同一批同一统计最多读一次，无关载具绝不扫背包。`BingoRidingTravel` 区分载具类别并保留往返、小数和垂直距离，与原版统计增量取较大值（既不相加也不写回统计），取消移动和传送不计。`BingoBlockActions` 按玩家、世界和方块记录短期交互（刷子只认同一目标的限时掉落，篝火延迟检查必须绑定原布局）。
- **统一时间截止与终局展示顺序**：两端按 50 毫秒折算 1 个比赛 tick。Worker 在会话锁内再次核对单调时钟，防止倒计时 UI 还没刷完就放过越界完成；Core 重放严格拒绝 `observedGameTick >= durationSeconds * 20`。超时、中止、自然胜利和重复结束只能封存唯一终态。`WorkerResultDisplay` 允许同一连接在展示期收到结算前已确认的完成消息，短音效与动作栏则限制在运行阶段；在目标实体线程先发送最后完成/胜利消息、结算动作栏与标题，再在 `finally` 中切入正式赛等待保护或刷新终态侧栏，确保即使通知异常也能完成收尾。验收时要逐端核对“最后一格完成 → 胜利提示 → 终态侧栏”的相对顺序（`END` 阶段仅收到目标移除包不能当成分数更新）。

## 计分与战绩

`BingoTeamAdapter` 将正式队伍和日常负编号临时队伍统一映射为本局稳定的计分 ID，名册在开局时冻结。计分引擎按 `matchId`、`epoch`、连续 `completionSeq`、队伍、选手 UUID、逻辑格号和比赛 tick 重放计分：相同序号且载荷一致允许幂等重放，载荷冲突或缺号则直接报错。Worker 只负责上报完成观察，所有最终积分由 Core 用 `BingoScoringEngine` 独立重算并核验结果哈希，绝不轻信客户端或 Worker 传来的金额。

| 模式或奇遇 | 接受规则与结束条件 | 计分与判胜规则 |
| --- | --- | --- |
| `POINTS` | 每队每格可完成一次；全部格子都至少被一队完成或时间到即结束 | 单格按完成名次给完成者加分，形成新连线给该队每位冻结成员加连线奖 |
| `DOMINATION` | 首抢即锁格；先达目标线数或全部格子被占满即结束 | 每格记 1 分，先达目标线数的队伍优先获胜 |
| `SPEEDRUN` | 各队独立占格互不抢占；先达目标线数即结束 | 每格记 1 分，先达目标线数的队伍优先获胜，不能用完成数盖过线数胜者 |
| `QUANTITY` | 先填满整张卡获胜 | 超时则比较完成总数 |
| `COOP` 奇遇 | 全部队伍共享整卡进度，整卡完成达成目标 | 走合作分支按单格记数，不叠加名次分和连线分 |

固定积分模式下，单格按名次依次奖励 60、50、40、30、20、10 分（第 6 名及以后沿用末档 10 分）；每队前 4 条连线每人每条 50 分，第 5 条起每人每条 25 分，一格同时形成多条线时逐条跨档结算，且没有额外的全卡奖。举个例子：一支 2 人队在 3×3 卡片上独占全部 9 格并形成 8 条线，队伍总分为 `9 × 60 + 2 × (4 × 50 + 4 × 25) = 1140`。

`BingoResult` 排序时优先采用首支达成规则胜出的队伍；没有显式规则胜者时，依次按总分降序、最后完成 tick 升序、计分 ID 升序排定（全部 0 分则无胜者）。结果摘要哈希只有在存在显式规则胜者时才附带 `rule-winner` 字段，测试必须同时覆盖有、无该字段的哈希向量。`DailyStatsManager` 记录完成数、连线、首抢、里程碑和显式胜者，队友中途离开仍为留场者正常记账，战绩层不得再自行推选获胜队。

## 会话与实体线程

在 `world/world-worker` 内，`WorkerMatchSession` 统筹本局生命周期，`WorkerRoster` 保存本次准入的角色快照，`WorkerProgress` 在观察、进度、骑乘和延迟扫描时复核连接、资格、阶段与题面，`WorkerCards` 在查看、拾取和打开指南针前执行同一组校验（回收时只卸载本场创建的地图渲染器）。

- **观战与观众传送**：`WorkerSpectators` 管理旁观状态与快捷栏控件，`WorkerTravel` 负责目标选择，`WorkerSpectatorTeleports` 按观众保留最新请求。传送前先在目标实体线程取坐标并预热区块，确认目标仍在线、存活且在合法世界；再切回观众实体线程，提交传送前复核双方名册对象、原连接、目标世界和最新请求——期间只要发生新请求覆盖、退出、死亡、交接或结算切换，旧请求就立即失效（结果展示窗口允许重新选人）。
- **队色投影与锁内封存**：`WorkerTeamProjection` 按连接在查看者实体线程下发队伍创建、成员变动与移除，队聊只发给当前队友；状态恢复、侧栏和标题同样在接收者实体线程执行，妥善处理调度拒绝、实体退休和关服，角色释放时同步清除 `MovementAuthority` 临时豁免与旁观状态。计分封存和事件序号分配共用同一把会话锁：`WorkerBoard.finish` 只冻结一次 `WorkerOutcome`，随后 `WorkerResultDisplay` 展示结果，`WorkerEvents` 串行分配序号入队，彻底杜绝迟到任务、换题或重复结束在结算后篡改成绩。

### 重连与多轮资源上限

- `WorkerListener` 检测到死亡或零血量连接时先完成原生重生；`WorkerArrivals` 复核连接、场次和世界代次；`WorkerPlayerRecovery` 排除死亡坐标，传送到本场有效落点后再恢复模式、题卡、装备和已提交进度序号。
- 同世界 3 格及以上的传送走 `SpectatorProtocolGateway.teleportAsync`（Blink-Cut）；旁观和冷却期禁止推进任务，回程前清理受管状态，赛后重连绝不遗留飞行或永久无敌。
- 多轮压测时两边分开盯指标：Folia 端按代追踪三维度 UUID、区块票据、加载任务、区域线程和旧代卸载；Node 协议客户端单独追踪 `detachChunkBytes`、`WorkerChunkPool`、堆外缓冲区和回厅后的内存基线。
- Redis 控制命令和阻塞读分别按 [Redis 流与持久化](../01-getting-started/02-world-remote-architecture.md#redis-流与持久化) 验证超时与重连退避，断线重投不能凭空多出重复进度、成绩或释放事件。

## 远端提交与资源交还

跨服通信依托 Redis Streams 的至少一次投递：消费成功后 `XACK`，失联待确认消息由 `XAUTOCLAIM` 接管，格式错误或超限重投进入死信流。Worker 重启时会先重放本地 outbox 再处理遗留占用，已交还的 `slots/bingo/matches/settled/*.receipt` 负责阻止旧 `PREPARE` 重入。请始终牢记：**`FINISHED` 或 `ABORTED` 只代表比赛终态，世界槽位是否真正空闲一律以真实 `RELEASED` 和 Core 的 `workerReleased=1` 为准。**

跨进程协作中各类身份严格分离：`matchId + epoch` 标识单次执行，`workerId` 与 `slotId` 标识节点和槽位，`ownerInstance` 标识所属 Core，`commandId` 标识单条命令，`eventSeq` 覆盖全部有序事件，`completionSeq` 只随被接受的完成记录递增；此外轮次、计分登记、观众席位版本和玩家连接也各有独立生命周期。

| 阶段 | 必须守住的不变量 | 异常与恢复策略 |
| --- | --- | --- |
| 登记 | `RemoteWorldManager` 先登记运行对象，写库确认后再发 manifest 和 `PREPARE` | 首次异步写库未完成前取消不能留下无主记录；仅确定未发 `PREPARE` 时可直接回收预留，已发出则必须追踪真实交还 |
| 准入 | `WorkerCommands` 校验目标与去重，`WorkerMatchJournal` 在改世界前先落盘占用，`WorkerMatchRegistry` 持有本槽唯一活动会话 | 重投直接并入原请求；准入拒绝也要记录原因、回传失败并完成未占用交还；等待外部操作不能阻塞后续 `ABORT` |
| 路由 | 收到 `READY` 进入 `ROUTING` 并计时，`MatchManifest.requiresArrival` 统一判定必到者，以 `PLAYER_ARRIVED` 确认到场 | 必到者转服失败同样超时；晚到者与重连沿用原角色、题卡与有效落点；旧席位回执不得把新连接转走 |
| 比赛 | `WorkerEvents` 串行分配事件序号，`DurableEventOutbox` 先落盘写检查点再投递，`RemoteWorldInbox` 仅允许当前待确认序号推进 | 写盘重试沿用原 ID 和序号；SQL 瞬态失败按 100 毫秒至 5 秒退避重试且不重放已执行动作；永久冲突隔离不跳号 |
| 封存 | `RemoteBingoScoring.seal` 校验最后完成序号与结果摘要并一次性冻结奖励，`SETTLING` 等待同一批积分 WAL 刷盘 | 首次 `stageAll` 未落盘且批次仍保留时继续等原批次写入，禁止另起交易、提前报成功或让心跳超时覆盖封存结果 |
| 轮间 | `RemoteBingoRounds` 核对同赛程相邻轮、前任场次与代次，`WorkerRoundHandoff` 交接仍在场的匹配成员并在前任交还中记录后继身份 | 双方任一匹配中止均可打断交接；旧清理不得伤及后继；交接失败退回前任完整退场，后继必须等交接成功才启动 |
| 终局 | `WorkerDeparture` 清状态，`WorkerRelease` 等玩家真实离服并封存最后事件，确认三维度换代后发布 `RELEASED`，`RemoteWorldStore` 单独记录 `workerReleased` | 清理失败安排重试并复用原释放事件；换代必须确认新三维度 UUID 与旧集合无交集；即使比赛已结束也不得直接删除未交还记录 |

`RemoteWorldRecovery` 按 Core 实例维度以 `RemoteWorldReservation.Key(matchId, epoch)` 为单位恢复未交还记录。SQL 只解码本实例尚未交还的清单并核对场次、代次、`workerId` 和 `slotId`（只有测试局允许附带冻结参赛快照）；若旧清单损坏或身份不匹配，记录告警后仍按原行发普通 `ABORT`，绝不挪用其他行的名单。失去原运行对象的孤局不会续跑旧玩法，只对账合法交还。`RemoteWorldLobby` 的回程心跳续期独立于玩法开关，`WorkerReturnRouter` 批量读取就绪状态并在发送前复核原连接与退场资格，每次重试都根据当前有效租约和持久预留重新计算 `disconnectPlayers`。

### 受管会话与正式轮次

`TEST` 和 `TEST_EVENT` 均由 `TestSessionManager` 持有临时队伍和 `GameExecutionContext`，绝不触碰正式赛程。**需要特别区分：`TEST_EVENT` 的相邻两轮 Bingo 每轮结束后都会回大厅并要求重新认证，只有正式 `EVENT` 的相邻轮才由 `RemoteBingoRounds` 在 Worker 内直接交接世界。**

- **一次性预登录与 AuthMe 确认**：`PendingLogins` 用 UUID 和套接字地址关联预登录与加入，新连接即便 UUID 相同也会得到新的预登录记录；`TestIdentityRegistry` 按对象身份一次性消费，旧连接退出或过期回调无法影响新连接（续租保留等待中的凭据）。AuthBridge 在 AuthMe 成功后回调 `ListenerManager.onTestLoginConfirmed`，下一 tick 复核监听器、当前 `Player`、会话代次与预登录记录；`PlayerListener` 为待确认连接维护 2400 tick 超时（确认、退出或卸载时取消），身份缓存就绪后才将席位标为已认证并调用 `GameManager.initializeOnlinePlayer` 恢复比赛。修改这条回调链必须成对打包和部署 Core 与 AuthBridge。
- **轮间重认与就绪状态区分**：退出 Core 会清除本次认证；准备期离服会解绑席位并撤销就绪，开赛后则保留冻结名册。首轮与续轮共用 `isRosterReadyForRound`，分批首发经 `RemoteWorldSeats` 校验 `canTransferParticipant`，重连转服经 `WorldPlayerRoutes` 复查当前场次与身份（测试 Bot 需重新认证，已占席开发者沿用正式身份，外部旁观仍走旁观准入）。注意 `TestSessionState.READY` 表示 64 席全部通过认证（临时队伍可能在下一 tick 建好），它与单场跨服收件箱里的 `READY` 是两套独立状态机。
- **正常收尾与租约安全**：测试局正常结束需等待游戏结果、恢复和 `awaitTestResources()`，最终 `COMPLETED` 供读取测试成绩，但仍需管理端显式关闭会话。认证统一走 `TestLeaseAdmission` 校验签名、会话代次、时效和一次性 nonce（先持久化 nonce 与身份预留再发布到内存，预留写失败后已消费的 nonce 不可复用，重试需重新签发）。`TestRoster` 仅在开发者替换或归还席位时递增 `botSeatRevision`，防止替补期间迟到的旧响应覆盖当前名册，归还后只补签缺失的 Bot。程序化控制一律走 [受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)，禁止靠解析本地化文案做判断。
- **精准断开已撤销测试身份**：停止会话时先撤销准入，`TestSessionManager.requiresTestDisconnect` 只挑选在 `state/test/identity-reservations.tsv` 留有预留且已无有效回程租约的测试 UUID，绝不靠用户名前缀、断线原因或缓存缺失去猜；自然轮间仍在有效期的 Bot、开发者和普通玩家照常回大厅。`WorkerRoster.revoke` 只接收当前名册内的 UUID 且撤销集合单调递增，`WorkerReturnRouter` 在实体线程复核后对已撤销者直接断开（不等回程心跳），随后继续等真实离服和 `RELEASED`，清理失败保留清理权不让新会话抢占。测试积分携带 `testRun` 标记，验收时核对测试账、正式榜与日常榜三者互不干扰，详见 [受管测试会话](../05-validation/07-bingo-regression.md#受管测试会话)。

### 世界换代与持久化变更

空闲时每槽仅保留一代同种子三维度世界，经全局调度器整组发布并按 UUID 绑定场次，旧代确认无人、无区块票据、无活动区域后才关闭（细节见 [世界重置接入](../../world/world-worker/README.md#世界重置接入)）。变更跨服持久化或文件格式时遵守以下规则：

- 修改 `remote_bingo_matches` 或 `remote_bingo_inbox` 必须同步更新 `schema.sql`、`schema-postgresql.sql`、`schema-sqlite.sql` 和 `DatabaseMigrationController`，并在四方言上验证空库、旧库升级、半完成迁移与中断恢复；旧库升级前先排空在途终局，运行期以 `workerReleased` 为准。
- `RemoteWorldStore` 在事务内按所有者、场次与代次锁定推进：提交成功但响应丢失时必须识别同一事件并补完剩余本地动作，而跨代或同 ID 不同载荷的冲突绝不能算作成功重放。
- 正式交易 ID 由 `DeterministicIds.scoreTransaction` 绑定比赛、代次、完成序号、受奖 UUID 与奖励类型，绝不用当前队伍成员、显示名、墙钟时间或数据库自增 ID 重新计算；预写、提交与撤销顺序见 [正式积分与撤销](08-data-and-delivery.md#正式积分与撤销)。
- 修改占用日志、已结凭据、outbox 或 [world-reset-loop.sh](../../scripts/world-reset-loop.sh)（含旧版 `WorkerWorldRetirement` 三行硬链接交接格式）时，必须在 Linux 上跑通 `WorkerWorldSupervisorTest` 并完成 [监督进程与真实换图](../05-validation/07-bingo-regression.md#监督进程与真实换图) 复核，严禁靠删目录、伪造 `RELEASED` 或关校验来跳过冲突，并给旧版本留出排空在途交还的发布窗口。

## 语言与配置迁移

Core 与 Worker 的受管配置文件均以 `dont-edit-this.version: 2` 为基线，Worker 启动时通过 `WorkerConfig.migrateIfNeeded` 完成槽位配置升级。Bingo 与速通猎人按代动态生成世界，均不参与 `/cc map upgrade-world`。

`GameDisplayCatalog` 从 `catalog.games.Bingo` 读取图标与名称，`games.Bingo` 与 `logs.games.Bingo` 分别承载玩家文案与运维日志（遵循小写连字符语义键，禁用数字尾缀和方法名），`gui.yml` 通过 `use:` 复用 `buttons.*`。任务、卡片、观战控件、玩家列表与 `ThemePalette` 的 MiniMessage 标签在开局时统一打包进 `PresentationBundle`（含 `presentation.theme.*`），参数做单次 `%...%` 插值，侧栏使用原生 `{...}`。

| 配置文件 | 维护与兼容要点 |
| --- | --- |
| `config/message.yml` 的 `games.Bingo` | 卡片胜利提示按积分、支配、速通、数量和合作五种分支选择，保留命名参数与 MiniMessage 标签 |
| `config/message.yml` 的难度说明列表 | 由 `MessageService` 按列表读取，结合本轮实际难度权重和时长动态渲染 |
| `config/gui.yml` | `games.Bingo.menus.card.items.info.lore` 保留 `%win-hint%`，兼容自定义标题、布局、继承和颜色 |
| `config/rules.yml` | `games.Bingo.announcement.points` 准确描述单格名次分和每位成员的连线奖（明确无全卡奖） |
| `config/games.yml` 与自定义卡池 | 按键合并，完整保留管理员已有预设、权重、散布参数和卡池选择 |

`BingoRuleText.winHint` 在 Core 侧渲染成确定字符串后随协议 `card.win_hint` 下发；协议 13 的每个任务都必须带 `display.text-version=1`、名称、说明行数和各行文本，由 `WorkerTaskDisplay` 一次解析后供地图、菜单与完成消息共用，绝不在 Worker 侧按注册名猜标题或另写翻译。任务文本的严格校验与其他独立模板的默认回退规则各自维护，见 [跨服任务与卡片资源](09-presentation-resources.md#跨服任务与卡片资源)。

配置测试应逐键核对有效值与列表顺序，覆盖自定义文案、继承、显式空值与非法参数；在隔离服分别比对 `LOCAL` 与 `REMOTE` 题面并验证热重载只作用于新局，最终按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 成对交付。

## 评审验收清单

- [ ] 已在被测模块同包测试中写出最小失败用例与修复后断言，玩法规则、协议编解码、平台层、两端执行与持久化各司其职分别验证。
- [ ] 已覆盖 `LOCAL` / `REMOTE` 以及 `GAME` / `EVENT` / `DAILY` / 受管测试模式，验证取消、重连、旧回调、重复投递、时间截止和连开下一局。
- [ ] 已对照默认与实际运行配置、中英双语、完整卡池、冻结名册与积分交易，配置或库表迁移具备清晰版本号、顺序与回退条件。
- [ ] 已按 [Bingo 回归与排障](../05-validation/07-bingo-regression.md) 记录可复核的验收结果、未覆盖项与运行边界；跨服共享变更成对交付，单端发布注明另一端兼容依据。
