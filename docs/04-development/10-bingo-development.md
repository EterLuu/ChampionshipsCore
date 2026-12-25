# Bingo 共享引擎与 Folia Worker 开发准则

读者包括维护玩法、编写题目、调整界面和处理跨服故障的开发者。运行配置以 Core 插件目录为基准。安装和发布看[跨服架构](../01-getting-started/02-world-remote-architecture.md)，验证步骤看[回归与排障](../05-validation/07-bingo-regression.md)，世界接管看[Worker 接入](../../world/world-worker/README.md#世界重置接入)。

## 从变更找到入口

| 我要改什么 | 负责实现 | 同步核对 |
| --- | --- | --- |
| 卡池、难度、抽取 | Core 的 `games/bingo/task/pool`、`TaskGenerator`、`BingoRoundPlan` | 运营卡池、注册表、开局装备、投票、差异卡和换题 |
| 模式或奇遇 | common 的 `BingoMode`、`BingoRemix`、`BingoVariantRules` 和引擎的 `BingoBoard` | 开局请求、两端执行、文案、判胜、重放、战绩 |
| 新观察条件 | 平台模块的 `bingo` 包、Core 的 `BingoRound`、Worker 的 `WorkerObjectives` 和 `WorkerProgress` | 题目身份、资格、线程、基线、进度重置、热路径 |
| 准备、散落、回场 | `BingoConfig.startRules`、`BingoSession`、`BingoArrivals`、`WorkerPreparation`、`WorkerArrivals` | `BingoStartRules`、重连、迟到回调、倒计时和超时 |
| 地图、窗口、消息 | `BingoTaskSpecMapper`、`FrozenBingoTaskText`、`WorkerTaskDisplay`、`BingoCardPainter`、`BingoCardMenu` | 统一文案、三种尺寸、选手与观众、原生图标及数量 |
| 完成、积分和排名 | 引擎的 `BingoScoringEngine` 与 `BingoResult` | `RemoteBingoScoring`、`DailyStatsManager`、正式积分日志和两端展示 |
| 跨服命令与恢复 | Core 的 `games/world/execution`、轮间交接与计分包 `games/world/bingo`、清单与场地包 `games/bingo/execution`、Worker 的 `WorkerCommands` 和 `WorkerMatchRegistry` | common 协议、Redis、数据库、Worker 文件与进程重启 |

Core 的游戏根包只保留注册入口 `BingoManager`。数据库工作放在 Core 的 `database`，纯规则放在 `world/bingo-rules`，可共享的 Bukkit 行为放在 `shared/platform-bukkit`。Worker 不读 Core 的 SQL、卡池或现场消息文件。改动接口时一并改调用方、默认文件、实际配置、测试和文档。删除旧分支前检查当前部署文件和已持久化的消息身份。

## 开局和配置边界

Bingo 与速通猎人各占 cc-world 一个独立槽，分别配置执行方式。新场次的边界和预生成半径可用[管理命令](../03-operations/01-configuration-reference.md#世界游戏执行与调参)调整。执行位置与下表的比赛模式分别选择。`config.yml` 的 `world-games.bingo.execution-mode` 按 `WorldExecutionMode` 配置。

| 配置值 | Core 场地与执行 | 事件、展示与释放 |
| --- | --- | --- |
| `LOCAL` | `BingoManager` 注册 `BingoSlot`，用 `BingoVenue` 描述三个维度。每次准入新建 `BingoSession`，共用名册、时钟和计分 | `onOpen()` 通过 `EventScope` 注册 `BingoEvents`，`BingoSidebar` 读取本局任务。结束后关闭作用域并释放会话 |
| `REMOTE` | `RemoteBingoAdmission` 创建一次性的 `RemoteBingoSlot`。`RemoteClusterVenue` 无本地几何或落点。Core 跟踪场次、代次、名册和结算，不创建本地 `BingoSession` | `WorkerMatchSession` 负责生命周期，`BingoWorkerRuntime` 负责 Bingo 行为和判题，`WorkerListener` 接收玩法事件，`WorkerSidebar` 消费冻结模板。Core 等待本场 `RELEASED` |

执行模式只接受 `LOCAL` 和 `REMOTE`。

LOCAL 卡片菜单、卡片物品和指南针由 `BingoManager` 按服务生命周期装卸。每局 `BingoSession` 持有当前 `WorldTriad`，按维度应用 `BingoWorldRules`。开赛后通过 `MultiWorldPortalRouter` 绑定同代传送，关闭时释放通道并创建下一代，三个维度完成预热后一起切换。

`BingoStartRequest` 实现 `WorldStartRequest`，经 `WorldExecutionRouter` 选择本地或远端执行。`BingoManager` 异步读取内容，只允许当前加载代次安装结果。主线程解析运行时注册项、生成配方索引并发布新题库。已经开局的种子、队伍、题面和参数保持不变。执行模式、目标 Worker 与代理路由通过重启切换。热重载禁用游戏时先撤销准入及当前比赛，回程、收件和遗留资源交还继续由 Core 进程管理。

| 模式 | 开局条件与规则 | 时长、权重和积分 |
| --- | --- | --- |
| `GAME` | 登记名册，固定 `POINTS`，离线成员可晚到 | 地图秒数、`cards.difficulty-weights`，只显示局内分 |
| `EVENT` | 正式赛名册，固定 `POINTS`，按赛程处理相邻轮 | 地图秒数及运营权重，正式赛按冻结奖励入账 |
| `DAILY` | 排队、投票和奇遇，核对必到选手 | 用难度权重及日常时长，独立日常战绩 |
| `TEST`、`TEST_EVENT` | 显式启用测试入口，按测试身份、会话、代次和轮次准入 | 可指定难度与奇遇，使用难度权重和地图秒数，积分隔离 |

游戏说明放在 `config/rules.yml` v2 的 `games.Bingo` 下，含目标、玩法、计分、提示与 `announcement` 公告。地图只配空间与参数。远端由 `BingoManifestFactory` 冻结清单。本地直接执行回合计划。需要介绍时预留 45 秒，缺少介绍点使用世界出生点。介绍与准备时钟内不能提前发可用题卡或装备。

- [Bingo 预设](../02-games/03-map-editing.md#bingo-预设) 在 `config/games.yml` 中维护。`BingoConfig` 与 `MineHuntConfig` 都是只读的目录视图。
- 每个 `games.Bingo.presets` 条目提供 `timer`、散布参数和永久效果。旧区域未配置时限时，迁移使用 `games.Bingo.rules.default-timer`。准备默认 10 秒，安置成功后开始 5 秒最终倒计时，开局后有 180 秒 PvP 保护。
- 本地普通局 `scatter-jitter` 为零时按圆盘采样，正值按环形采样，`scatter-radius` 以方块计。`scatter-max-tries` 在 LOCAL 限制每人候选次数，在 Worker 限制每队加载的候选区块数。所有搜索阶段共用额度。DAILY 固定半径 180、抖动 32、尝试 40 次、无常驻药水。普通地图效果使用 `permanent-effects`。
- 本地散落等待上限 1200 tick。Worker 搜索队伍出生点和全队安置各有 1200 tick 无进展保护。测试连接的入场放置单独限制 10 秒。`WorkerPreparation` 搜索期间重连者先恢复等待状态，不能把整批地形搜索算进一次重连。所有队伍出生点就绪、全局线程受理结果后，重新读取本轮在线连接，再发放装备、执行安置和最终倒计时。
- `WorkerScatterPlan` 在 16,000 格边长的世界内保留 3,000 格边缘，候选整块落在两轴的 [-5000, 4999]。单队从全区采样。多队先按方格间距分配区域，本区预算取总额度的一半向下取整，至少 1、至多 8。前半段优先首选区，后半段使用扩展区。余下次数优先到其他区域寻找，全程跳过已试区块。
- 16 队时，任意两队的候选区块最近点至少相距 1,024 格，且使用不同的 512×512 分区。更密的网格取 1,024 和中心间距一半向下取整的较小值。本区查找期间先保留整块扩展区，选定后只保留落点区块。换区需在异步加载前取得预留，不能与其他队仍在搜索的范围重叠。
- `WorkerTeamScatterService` 每队至多发起一个请求，全局最多四个。`SafeScatterService.findSafeLocationInChunk` 在所属区域线程检查单个区块内最多 256 列。地形不合适时队伍排到队尾，加载错误直接终止。额度耗尽、取消或超时都不能把未安置的队伍送到公共出生点。所有队伍确定位置后才开始安置，同队共用落点。
- `WorkerTeamScatterService` 只合并同一个实体的在途传送。两个 `Player` 即使按 UUID 相等，也可能属于不同连接。区块加载完成、提交传送及回调时核对当前场次、阶段、连接与角色。操作结束清除实体引用。失效连接不能登记已安置，也不能用它的失败中止比赛。当前连接的真实传送失败仍须阻止开赛。
- `DailyBingoVoteController` 统一掌握当前投票和资格。模式、难度、线数共用 `daily-vote.seconds`，创世单独使用 `genesis-seconds` 与 `genesis-options`。操作必须属于当前投票、页面和连接。奇遇由 `games.Bingo.rules.remix.enabled` 控制，`remix.chance` 按 0 到 100 的百分比填写。`dailyDurationSeconds()` 取难度基础时间，改变卡片的奇遇加 10 分钟，合作固定 60 分钟。

## 卡池与生成

`BingoManager` 在配置生效时建立任务池。重载在后台读取 YAML，回主线程解析进度、实体、材料与配方。创世投票与题卡共用已解析任务，局内复用生成器和标签匹配结果，锁定与完成状态按卡隔离。服务器配方变化后重载内容并检查回调代次。

`world/bingo-rules` 的 `BingoBoard` 统一题格变化和结束判定，视差排列、还原和变体时钟由共享引擎管理。平台负责调度与投影。最后一格锁定时立即判断结束。换题后旧观察不能提交到新布局，整局累计事件和完成序号保留。

### 添加一项已有类型的题目

1. 在 `config/games.yml` 的 `games.Bingo.rules.cards.selected` 选择 `games/bingo/cards/<名称>.yml` 的文件名主体。核对加载日志中的实际文件、总数和排除数。名称错误可能回到默认池。调试时给测试池使用独立名称。
2. 在 `categories` 下按瓶颈归组，或在 `singletons` 下按类型放独立条目。一个分类每张卡最多抽一项。组内多个候选共用抽取机会。通配模式使用 `*`、`?`，以星号开头的 YAML 标量要加引号。
3. 按稳定的 `objectiveId` 填写 `games/bingo/tierlists/<名称>.yml` 的 `tiers`。`cards.tierlist` 指向该表，匹配时覆盖内联难度。未匹配沿用条目难度，未声明时为 `MEDIUM`。`games/bingo/tags/<标签>.yml` 的 `values` 使用相同 ID 模式。`filters.exclude` 排除，`filters.caps` 限制每张卡的数量。维度标签如 `dim:the_end` 自动生成。
4. 检查开局装备排除、维度、注册表、难度和同一主体去重之后的容量。要覆盖支持的所有尺寸、会换题的奇遇和个人卡。过滤后凑不齐整卡就拒绝生成，不能用无关物品补格。`REMOTE` 在通配展开后对照共同内容基线，创建清单和 Worker 编译时再验证。
5. 两种语言分别验证地图、菜单、聊天和完成判定。只加资源也要检查自定义卡池和现有部署是否选择了目标文件。

下面是追加条目示例，须合并到已有同名列表。单独使用这几个条目无法生成一整张卡。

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

| 输入分组和字段 | 稳定 ID | 协议任务类型和验证要点 |
| --- | --- | --- |
| `items.material` | 材质名 | `item`，检查数量，区分获取与合成 |
| `sets.one_of` | `set:<名称或图标>` | `item_set`，多项任选，校验每个成员和显示图标 |
| `sets.all_of` | `all:<图标>` | `all_of`，每种均满足，同一次库存快照包括副手 |
| `potions.effect` 和 `form` | `potion:<形式>:<效果>` | `potion`，可饮用、喷溅、滞留分别验证，不能只认瓶子材质 |
| `advancements.path` | `advancement:<路径>` | `advancement`，首次出现时仅撤销目标题的已获条件，重复入场不重复撤销 |
| `mine.block`、`craft.item`、`kill.entity`、`statistics.stat` | 分别以 `mine:`、`craft:`、`kill:`、`stat:` 开头 | `statistic`，明确主体、计量单位和累计基准 |
| `events.trigger`、`param`、`count` | `event:<触发器>:<参数>`，次数大于 1 时追加次数 | `event`，按触发器验证世界、事件取消状态、对象和持续时间 |

`TaskGenerator` 用本轮种子和候选索引生成。五档依次是 `EASY`、`MEDIUM`、`ADVANCED`、`HARD`、`VERY_HARD`，固定积分局默认权重为 `[3,5,2,1,0]`。权重零在分组前排除。日常和测试的玩家难度取自 `BingoDifficulty`，与题目难度分开。创世预选、颜色与下界分批抽取共用同一张卡的主体、分类和标签限额。可合成物品还有转为合成题的机会，固定样例要检查实际生成的类型。

### 事件题的准入与路由

`shared/common` 的 `BingoEventTrigger` 是触发器键、类别、次数和参数约束的唯一入口。枚举名按 `Locale.ROOT` 转小写是 YAML 和清单中使用的稳定键。改名会同时影响 `objectiveId`、难度、标签、语言和已生成的清单，改动前先查这些引用。不要另写 Worker 字符串白名单。

| 观察类别 | 触发器 | 参数与计数 |
| --- | --- | --- |
| 单次事件 | `eat`、`drink`、`break_item` | 食物材质、`WATER_BOTTLE`、具体物品或 `TOOL` 和 `ARMOR`。蛋糕按方块交互判断 |
| 单次事件 | `die`、`tame`、`breed`、`leash`、`enrage` | 死因用 `BingoEventSignals.resolveDeathCause` 的输出。实体题用事件能产生的实体类型。激怒只认末影人和僵尸猪灵 |
| 单次事件 | `use`、`place`、`name` | `COMPOSTER`、`PAINTING` 或 `HANGING_SIGN`、`BingoNameTagObjective` 识别的命名动作 |
| 单次事件 | `toot_goat_horn`、`remove_effect_milk`、`shield_disabled`、`shoot_firework_crossbow`、`use_brush`、`use_golden_dandelion`、`fill_campfire`、`construct_copper_golem`、`explode_end_crystal` | 不填 `param`。山羊角要求原生乐器事件和实际使用中的物品，烟花题同时检查来源和弹射物 |
| 当前状态 | `wear`、`wear_full_enchanted`、`wear_dyed`、`effect`、`effect_at_once` | `wear` 填盔甲家族，其中 `CHAIN` 任一件即可。染色检查不同颜色，最多 4。状态效果用实际效果标识，同时效果用 `count` |
| 当前状态 | `reach_level`、`reach`、`hunger_empty`、`spy`、`leash_unique` | 等级填正整数 `param`。地点为 `BEDROCK`、`HEIGHT_LIMIT`、`NETHER_ROOF`。望远镜填实体类型，拴绳数按当前拴住的不同生物种类判定 |
| 当前状态 | `unique_collect`、`all_collect`、`stack_of_64`、`fill_inventory_unique` | 集合用 `param` 展开成员。分别要求满足不同种数、全部成员、一整组 64 个、主背包全部槽位为不同物品 |
| 跨次累计 | `craft_unique`、`eat_unique`、`breed_unique`、`spy_unique`、`compost_unique`、`advancement_count` | 按人去重，进度键排除配方和重复授予。前五种跟踪合成结果、食物、生物、观察物种、投入的食物 |
| 跨次累计 | `eat_all`、`kill_family`、`kill_unique`、`visit_biomes`、`wear_duration` | 食物取已吃集合与本题成员的交集。击杀总数用 `UNDEAD`、`ARTHROPOD`，不同敌怪用 `HOSTILE`。群系按键去重。持续佩戴 `CARVED_PUMPKIN` 的 `count` 单位为分钟 |

- `count` 缺省为 1，显式值必须是 1 到 64 的整数。单次事件固定为 1。不要给固定条件加次数来模拟累计事件。`unique_collect`、`eat_all` 和 `visit_biomes` 的不同有效成员数必须够用。`all_collect` 至少有一个成员。集合图标也用于构成稳定 ID，同类题要避免 ID 冲突。
- `TaskPoolLoader` 对拼写、次数和空集合告警，`TaskPoolSpec` 解析实际注册项，`EventTask` 校验已展开目标。`REMOTE` 抽取前还经过 `RemoteBingoContent` 和 `BingoContentCatalog`。非法条目会减少可选题数。既要验证还能生成整卡，也要核对期望的每一个 ID 都保留。只通过注册表检查无法证明玩家确实能触发该动作。
- 在平台 `BingoObjectiveListener` 扩充共享事件。本地由 `BingoSession.onOpen` 在 `EventScope` 注册 `BingoEvents`，远端由 `WorkerListener` 订阅，普通观察用 `MONITOR` 和 `ignoreCancelled = true`。Core 的旁观门禁和 Worker 的会话校验仍生效。死亡恢复、物品掉落策略、地区访问和延后检查由所在服务负责。涉及装备、实体或方块时验证实际交互结果，禁止把无效操作当作完成。
- `BingoEventObjectiveRule` 按本次题面编译。`BingoRound.LayoutProgress` 按卡区分，`WorkerObjectives` 按清单区分。单次事件只匹配信号格，状态和累计题由 `BingoEventObjectiveEvaluator` 判定。计数更新只重查可轮询事件。换题保留 `BingoObjectiveProgressTracker` 的整场累计，暂停连续计时并重建题面索引、统计基线和短时方块动作。不要复用旧布局的回调。

## 新增题型或奇遇

### 新增题型

1. 从一个最小反例开始。在被测模块同包测试里给出满足、不满足、重复触发和失去资格四个样本。能用现有事件、统计或材料集合描述的题目直接扩充资源。
2. 新语义在 `TaskData` 及相应实现声明。在 `PoolEntrySpec`、`TaskPoolLoader`、`TaskPoolSpec` 完成解析、展开和运行期解析。稳定 ID、难度规则和标签使用同一套主体。对未知注册项、空集合、非法数量和缺少展示素材分别定好处理方式。
3. `RemoteBingoContent` 在抽卡前核对共同基线，`BingoTaskSpecMapper` 冻结稳定名称、数量、观察参数、原生图标和富文本。同步更新 common 校验、二进制往返与摘要测试。新增线上字段须明确旧读写端能否无损处理，无法处理时升级协议并给出成对切换步骤。
4. 共享观察规则进入平台层，接入本地和 Worker。客户端点击仅表达意图，资格和完成事实来自服务端。`WorkerManifestValidation` 在预备阶段检查基础卡、差异卡和所有后续批次。任何会在第四分钟才暴露的非法题目都应在开局前被拒。
5. 确认无关事件走快速返回。一次观察只建立一份 `BingoItemCounts`，按需查数量、套装和药水。避免按每个候选格重复扫描背包、配方、进度注册表或解析富文本。用同一完整池验证两种语言和全部展示路径。

### 新增玩法变体

1. 确定变体改变的是生成、可见性、可尝试资格、观察、胜负、时长还是世界规则。分别修改已有所有者。确认 `BingoRemix.random()` 会不会选到新值，显式维护 `modifiesCard()`、投票展示、测试覆写、物资和死亡规则。
2. 所有随机选择在 Core 生成。`DIFFERENTIAL` 固定各队与 UUID 的题面，重连续用原卡。`VARIATION` 预先生成每四分钟的替换批次，按升序逻辑格号替换，跳过已有人完成的格子。`SCALE` 选择 3 或 4，奇遇 `SPEEDRUN` 固定 3。它与同名的连线模式分属两个字段。
3. `BingoBoard` 处理格位、锁定、隐藏、换题和结束条件。`CHAIN` 从第二格起要与已有格上下左右相邻。`FINALE` 在剩余格都已完成或锁定时收尾。`PARALLAX` 的菜单和地图共用查看者顺序，完成后归位。每次验证逻辑格号、画面位置与连线归属。
4. 变更题面时使旧观察失效，重建依赖当前题目的基线和索引，保留整场累计完成序列。分开管理题面版本和 `displayRevision`。换题、完成、显隐和赛果均可能需要重画。没有变化就复用原不可变视图，不把比赛、Player 或临时队伍长期挂在全局渲染器上。

## 判题与线程

- Core 的比赛调度、Worker 的全局阶段推进、实体操作、地区访问和异步 I/O 各自遵循[生命周期准则](07-match-lifecycle.md)。对玩家的背包、效果、统计、传送和 UI 操作使用当前实体线程。跨区只交付不可变快照。在锁中决定是否接受和分配序号，不等待 SQL、Redis、区块或另一实体回调。
- 判定依次核对原场次、阶段、当前玩家连接、选手角色、真实游戏模式、题面和可尝试格。`WorkerProgress.Check` 捕获原连接、名册对象和观察目标。异步结果回来后重新验证，不能仅按同一 UUID 找新玩家。动态旁观按角色版本增删，受管旁观和原版旁观均无计分资格。模式与 Tab 见[旁观契约](03-spectator-visibility-contract.md)。
- `BingoAdvancementBaselines` 只处理当前进度题。首次准备和换题只撤销新加入题目的已获条件，无关进度不变。相同目标在重连和连续布局间不重复撤销。统计使用本轮增量，持续穿戴或状态题只累计在线且有资格的时间，离线和失格切断计时区间。
- `BingoStatistics` 统一统计目标与基线。普通矿石和深层变体分别只读，缺一项不丢另一项。`StatisticTask.threshold` 将行程题每单位 10 格换算成 1000 厘米。Core 的玩家移动由 `ScopedEventRouter` 按 `EventScope.onMove` 的 HIGH 订阅分发给 `BingoEvents.handleRoutedPlayerMoveHigh`。禁止为每个场地再次注册 `PlayerMoveEvent`。移动按载具统计定位候选格，同一批同一统计至多读取一次，无关载具不扫描背包或其他题目。
- `BingoRidingTravel` 区分载具类别并保留往返、小数与垂直距离。与对应原版统计增量取较大值，不能相加或写回统计。取消移动和传送不计。`BingoBlockActions` 记录玩家、世界和方块，刷子只认同一目标的限时掉落。延迟检查篝火时复核原布局。
- 两端把经过时间换算成 50 毫秒的比赛 tick。Worker 在会话锁内再次检查单调时钟，倒计时 UI 尚未刷新也不能越过截止时间。Core 重放拒绝 `observedGameTick >= durationSeconds * 20`。超时、主动中止、自然胜利和重复结束只能封存一个结果。
- `WorkerResultDisplay` 允许当前局同一连接在结果展示时收到结算前已确认的完成聊天。短音效与动作栏限运行阶段，避免覆盖结算。中止、释放、换局、旧连接回调均丢弃。在同一实体线程先发胜利消息、结算动作栏与标题，随后在 `finally` 中进入正式赛等待保护或刷新终态侧栏。这样即使通知失败也能安排等待与展示。验收逐端核对最后一格、胜利提示、终态侧栏的相对顺序。`END` 阶段只有目标移除包时，不能算作收到了分数更新。

## 计分与战绩

`BingoTeamAdapter` 将真实队伍和日常负编号临时队伍映射为稳定的本局计分 ID。名册在开局时冻结。引擎接受 `matchId`、`epoch`、连续 `completionSeq`、队伍、选手 UUID、逻辑格号和比赛 tick。相同序号相同载荷可重放，冲突或缺号必须显式处理。Worker 只上报完成观察，Core 自行重放，不接收客户端或 Worker 指定的奖励金额。

| 规则 | 接受与结束 | 结果 |
| --- | --- | --- |
| `POINTS` | 各队每格一次。全部格都被至少一队完成可提前结束 | 按单格名次给完成者积分，新连线给该队每位冻结成员奖励 |
| `DOMINATION` | 首抢锁格。先达目标线数获胜，全部格被占也可结束 | 每格记 1，达成规则优先 |
| `SPEEDRUN` | 各队独立占格，先达目标线数获胜 | 每格记 1，不能用完成数覆盖连线胜者 |
| `QUANTITY` | 先完成整卡获胜 | 超时比较完成数 |
| `COOP` 奇遇 | 全部队伍同步同一格进度，整卡完成达成条件 | 使用合作分支，单格记数，不叠加名次和连线积分 |

固定积分默认单格依次 60、50、40、30、20、10，第六名以后沿用末档。队伍前四条线每人每条 50，后续每人每条 25。一格形成多条线要逐条跨档计算。没有独立全卡奖励。例如两人队在 3×3 卡独占九格，队分为 `9 × 60 + 2 × (4 × 50 + 4 × 25) = 1140`。

`BingoResult` 优先使用首支达成规则的队。没有规则胜者时按分数降序、最后完成 tick 升序、计分 ID 升序排列，全零没有胜者。结果哈希只在有显式胜者时附加 `rule-winner`，须同时测试有、无该字段的向量。`DailyStatsManager` 记录连线、完成数、首抢、里程碑及明确胜者。队友部分退出后继续记录留场者，不在战绩层再推选获胜队。

## 会话与实体线程

`world/world-worker` 用 `WorkerMatchSession` 协调本局，`WorkerRoster` 保存角色快照。`WorkerProgress` 在观察、成就、骑乘和延迟扫描时复核连接、资格、阶段与题面。`WorkerCards` 在查看、拾取和打开指南针前检查同一组条件。回收时只移除本场创建的地图渲染器。

- `WorkerSpectators` 管观众状态和控件。`WorkerTravel` 选择目标，`WorkerSpectatorTeleports` 按观众保留最新请求。目标实体线程取位置，预热后复查连接、死亡和世界。观众实体线程在提交传送前复核双方名册对象、原连接、目标世界和请求。替换、退出、死亡、交接和结算切换均使旧请求失效，结果窗口允许重新选择。
- `WorkerTeamProjection` 按连接投递队伍创建、成员变化与移除，队聊只发给当前队友。状态恢复、侧栏和标题在接收者实体线程执行。处理调度拒绝、retired 和关闭。结算期重连重新绑定侧栏，旧连接只能清理自己的对象。角色释放同步清除 `MovementAuthority` 的临时豁免与旁观状态。
- 计分提交和终态发布共用会话锁。`WorkerBoard.finish` 只冻结一次 `WorkerOutcome`，规则胜者优先，其余按积分及并列规则处理，全零分不展示胜者。`WorkerResultDisplay` 向选手与观众展示冻结结果。`WorkerEvents` 串行分配序号并入队，迟到任务、换题或重复结束不能再改变成绩。

### 重连和多轮资源上限

- `WorkerListener` 识别死亡或零血量连接，等原生重生完成。`WorkerArrivals` 复核连接、场次和世界代次。`WorkerPlayerRecovery` 排除死亡坐标，传送到本场有效落点后才应用模式与套装。重连保留题卡、队伍判题和已提交序号。
- 同世界远距传送走 `SpectatorProtocolGateway.teleportAsync`。旁观与冷却期间禁止推进进度，回程前清理受管状态。结束后重连不得遗留飞行或永久无敌。
- Folia 每代跟踪三维度 UUID、票据、加载任务和交还。Node 端另查 `detachChunkBytes`、`WorkerChunkPool`、外部缓冲区和无引用块。按轮比较回厅后的稳定值，分别定位 JVM 与客户端占用。
- Redis 控制命令和阻塞读按[跨服超时与恢复](../01-getting-started/02-world-remote-architecture.md#redis-与持久化)验证。断线重投不能新增重复进度、成绩或释放事件。

## 远端提交与资源交还

Redis Streams 至少投递一次。处理成功后 `XACK`，失联的待确认消息由 `XAUTOCLAIM` 接管。异常载荷及超限重投进入死信流。Worker 重启先重放 outbox，再恢复占用，已交还的 `slots/bingo/matches/settled/*.receipt` 阻止重复准备。`FINISHED` 或 `ABORTED` 只表示终态，资源以 `RELEASED` 对账。

跨进程身份要分开处理。`matchId + epoch` 表示一场执行，`workerId` 与 `slotId` 标识工作节点及游戏槽，`ownerInstance` 标识所属 Core，`commandId` 标记命令，`eventSeq` 覆盖全部事件，`completionSeq` 只按接受的完成记录推进。轮次、计分登记、观众席位版本和玩家连接均有独立生命周期。

| 阶段 | 必须保持的事实 | 失败时如何处理 |
| --- | --- | --- |
| 登记 | `RemoteWorldManager` 先为本场登记运行对象，写库确认后发布 manifest，接着发 `PREPARE` | 首次异步写库完成前取消不能留下无主记录。确定未发准备时只回收本次预留，发出后追踪真实交还 |
| 准入 | `WorkerCommands` 核对目标和重复命令，`WorkerMatchJournal` 在改动世界前落盘，`WorkerMatchRegistry` 持有本槽唯一活动会话 | 重投加入原请求。准入拒绝也要记录原因、返回准备失败并完成未占用交还。等待外部操作不能阻塞后续中止 |
| 路由 | `READY` 进入 `ROUTING` 并启动到场时限。`MatchManifest.requiresArrival` 统一决定必到选手。实际到达由 `PLAYER_ARRIVED` 确认 | 必到者转服失败也会超时。晚到者和重连用原角色、题卡和位置。旧席位回执不能转走当前连接 |
| 比赛 | `WorkerEvents` 串行分配事件序号。`DurableEventOutbox` 按序先落盘，再写检查点并投递。`RemoteWorldInbox` 只允许当前待确认事件推进 | 写盘重试沿用原 ID 和序号。SQL 暂时失败按 100 毫秒至 5 秒退避，保留已应用的动作。永久冲突隔离，不能跳过中间序号 |
| 封存 | `RemoteBingoScoring.seal` 核对最后完成序号和摘要，冻结一次奖励。`SETTLING` 等同一批预写成功 | 首次 `stageAll` 未落盘且批次仍保留时，等待原批次真正写入。不能另起交易、提前报成功或让心跳超时覆盖封存结果 |
| 轮间 | `RemoteBingoRounds` 核对同一赛程的相邻轮、前任场次和代次。`WorkerRoundHandoff` 交接仍在场的匹配成员，前任交还带后继身份 | 任一匹配中止可打断交接。旧清理不能影响后继。失败转入前任的完整退场，后继等待交接成功才能启动 |
| 终局 | `WorkerDeparture` 执行清理，`WorkerRelease` 等待真实离服，封存最后事件，确认世界策略。`RemoteWorldStore` 单独记录 `workerReleased` | 清理失败安排重试，沿用释放事件。本槽换代并验证三个新 UUID 后发布。即使已结束也不能直接删除未交还记录 |

`RemoteWorldRecovery` 按 Core 实例恢复未交还记录。已失去原运行对象的局不能从旧事件继续玩法，只对账有效交还。事件流按命名空间、Worker 与槽订阅，包含有遗留记录的路由。`RemoteWorldLobby` 的就绪续期独立于玩法开关。`WorkerReturnRouter` 批量读就绪状态，发送时重新检查原连接和退场资格。详细键名、时限及运维判断见[跨服架构](../01-getting-started/02-world-remote-architecture.md#redis-与持久化)。

恢复以 `RemoteWorldReservation.Key(matchId, epoch)` 为单位。SQL 只解码本实例尚未交还的清单，核对场次、代次、`workerId` 和 `slotId`。只有测试局允许带上冻结的参赛快照。旧版清单读不出或身份对不上时记录告警，仍按原行发送普通 `ABORT`，不能挪用其他行的名单。每次重试都用当前有效租约和持久预留重新计算 `disconnectPlayers`。

### 受管会话与正式轮次

`TEST` 与 `TEST_EVENT` 使用 `TestSessionManager` 的临时队伍和 `GameExecutionContext`，不占用正式赛程。`TEST_EVENT` 的相邻两轮 Bingo 各自回厅和交还。只有正式 `EVENT` 的相邻轮由 `RemoteBingoRounds` 接续世界。

- `PendingLogins` 用 UUID 和连接地址关联预登录与加入。新连接即使沿用同一 UUID 也会获得新预登录记录。`TestIdentityRegistry` 按对象身份一次性消费它，重建字段相同的记录、过期的回调及前一连接的退出均不能影响新连接。续租保留正在等待的凭据。
- AuthBridge 在 AuthMe 成功后交给 `ListenerManager.onTestLoginConfirmed`。下一 tick 重新核对监听器实例、当前 `Player`、会话代次和预登录记录。`PlayerListener` 为待确认连接保留一次 2400 tick 的超时任务，确认、退出和卸载时取消。身份缓存准备成功后才把席位置为已认证，接着用 `GameManager.initializeOnlinePlayer` 恢复比赛。修改这条回调链时需配套构建和部署 Core、AuthBridge。
- 退出 Core 时清除本次认证。准备期间同时解绑席位并撤销就绪，开赛后保留冻结名册。首轮和续轮共用 `isRosterReadyForRound`。`RemoteWorldSeats` 分批首发时核对 `canTransferParticipant`。`WorldPlayerRoutes` 重连转服时检查当前场次和玩家身份。测试 Bot 须重新认证，已占席的开发者沿用正式身份。外部旁观仍核对旁观准入。
- `TestSessionState.READY` 表示 64 个席位通过认证。临时队伍可能在后续 tick 才建好。它和单场比赛收件箱里的 `READY` 属于不同状态机。
- 正常结束先等待游戏结果、恢复与 `awaitTestResources()`。会话可暂时仍是 `RUNNING`。新一轮须等同一会话的 64 席在线，Bot 租约仍有效且重新通过登录确认。最终 `COMPLETED` 允许读取测试成绩，管理端仍须显式关闭会话。
- 认证走 `TestLeaseAdmission`，命令和 Web 共用签名、会话代次、过期时间和一次性 nonce 校验。Web 签发整批核实名册、签名内用户名、UUID 唯一性及正式身份冲突，持久化 nonce 和测试身份预留后再一次发布到内存。若预留写失败，已消费的 nonce 不可复用，重试要重新签发。续租保留同一身份的连接与认证状态。
- `TestRoster` 只在开发者替换或归还席位时推进 `botSeatRevision`。同一版的并发申请共享结果，替补期间迟到的旧响应不能生效。归还后只补签缺少的 Bot。程序控制走[受管命令协议](../06-unattended-testing/01-game-test-research.md#受管命令协议)，不要解析本地化消息。
- 停止会话先撤销准入。`TestSessionManager.requiresTestDisconnect` 只选在 `state/test/identity-reservations.tsv` 留有 UUID 预留且已无可用回程租约的测试身份。禁止按用户名、前缀、断线原因或缓存缺失推断。自然轮间的有效 Bot、开发者和普通玩家走正常回程。
- `WorkerRoster.revoke` 只接受当前名册中的 UUID，已撤销集合单调增加。`WorkerReturnRouter` 在实体线程再次核对请求、连接、实体和撤销资格。被撤销者即使晚到，也要直接断开，无须等待大厅续期。发出断开或转服请求后，仍等实际离服和 `RELEASED`。失败时保留清理权，禁止新会话抢占。
- 测试积分带 `testRun`。核对测试交易、正式积分和日常战绩各自的增量。重连认证、命令和通过条件见[受管测试会话](../05-validation/07-bingo-regression.md#受管测试会话)。

### 世界换代与重置凭据

空闲时每槽只保留一代世界。通过全局调度器发布完整三维度，按 UUID 绑定场次，旧代确认无人、无区块持有者、无活动区域后再关闭。首次安装和异常处理见[世界重置接入](../../world/world-worker/README.md#世界重置接入)。

### 持久化变更

- 修改 `remote_bingo_matches` 或 `remote_bingo_inbox` 须同步更新 `schema.sql`、`schema-postgresql.sql`、`schema-sqlite.sql` 与 `DatabaseMigrationController`，覆盖空库、旧库、半完成迁移、重试和中断恢复。v17 迁移的终态回填只适用于升级前已排空的旧库。在线运行以新交还标记为准。
- `RemoteWorldStore` 在事务里按所有者、场次与代次核对、锁定及推进记录。提交成功但丢失客户端响应时必须识别相同事件并完成剩余本地动作。跨代、同 ID 不同载荷等冲突不能算一次成功重放。
- 正式交易由 `DeterministicIds.scoreTransaction` 绑定比赛、代次、完成序号、受奖玩家与奖励类型。不要用队伍当前成员、显示名、墙钟时间或 SQL 自增 ID 重新生成。预写、提交、撤销顺序按[数据一致性与交付](08-data-and-delivery.md#正式积分与撤销)。
- 文件格式变更覆盖占用、已结凭据、outbox、[监督进程](../../scripts/world-reset-loop.sh)和运行盘。旧版 `WorkerWorldRetirement` 与监督脚本共享三行格式和硬链接身份，变更时在 Linux 运行 `WorkerWorldSupervisorTest`，再做[两局换图复核](../05-validation/07-bingo-regression.md#监督进程与真实换图)。禁止通过删除目录、伪造 `RELEASED` 或关闭校验来消除冲突。新流程必须给旧版本留出完成在途交还的发布窗口。

## 语言与配置迁移

Core 与 Worker 使用 `dont-edit-this.version: 2` 基线。Core 把旧区域迁为具名预设，并将 Bingo 文案合入 `config/message.yml`。Worker 启动时通过 `WorkerConfig.migrateIfNeeded` 更新槽配置。两款游戏按代生成世界，均不参加 `/cc map upgrade-world`。

`GameDisplayCatalog` 从 `catalog.games.Bingo` 提供图标和名称。`games.Bingo` 与 `logs.games.Bingo` 分别记录玩家文案与日志，键名描述业务含义，禁止数字尾缀和方法名。`gui.yml` 通过 `use:` 复用 `buttons.*`。任务、卡片、观战控件、玩家列表和 `ThemePalette` 的 MiniMessage 标签经 `PresentationBundle` 冻结，包含 `presentation.theme.*`。消息参数 `%...%` 单次插入，侧栏使用原生 `{...}`。

| 文件 | 维护方式 |
| --- | --- |
| `config/message.yml` 的 `games.Bingo` | 卡片胜利提示按积分、支配、速通、数量与合作模式选择。保留命名参数和 MiniMessage 标签。 |
| 同一配置内的难度说明列表 | 通过 `MessageService` 读取列表，按本轮实际难度权重和时长渲染。 |
| `config/gui.yml` | v2 的 `games.Bingo.menus.card.items.info.lore` 使用 `%win-hint%`。保留现有标题、布局、继承和自定义颜色 |
| `config/rules.yml` | v2 的 `games.Bingo.announcement.points` 描述单格名次和每位成员的连线奖励，全卡没有额外奖励 |
| `config/games.yml` 与自定义卡池 | 按键合并，保留已有预设、权重、散布参数和卡池选择。 |

`BingoRuleText.winHint` 在 Core 渲染本局提示，协议中的 `card.win_hint` 仍是一段已确定的字符串。协议 13 的任务必须带 `display.text-version=1`、名称、说明行数和各行内容。`WorkerTaskDisplay` 一次解析，地图、菜单和完成消息复用。不能按注册名猜标题或另存 Worker 翻译。任务文本的严格校验与其他独立展示模板的缺省规则分别维护，见[跨服任务与卡片资源](09-presentation-resources.md#跨服任务与卡片资源)。

配置测试逐键比对有效值与列表顺序，覆盖自定义文案、继承、空值与未识别参数。在隔离服对照本地与远端题面，验证重载只影响新局。按[滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级)配套交付。

## 评审出口

- [ ] 已写出最小失败和修复后的断言，测试位于被测模块同包。玩法、协议、平台、两端执行和持久化各自验证自己的职责。
- [ ] 已核对本地、远程、普通、正式、日常和适用的测试会话。覆盖取消、重连、旧回调、重复事件、截止和下一局。
- [ ] 已对照默认与实际配置、两种语言、完整池、名册和交易。迁移有明确版本、顺序与回退条件。
- [ ] 已按[回归与排障](../05-validation/07-bingo-regression.md)记录可复核的结果、未覆盖项和运行边界。共享行为需成对交付，只有单端变化时注明另一端保持兼容的依据。
