# 自由游玩模式

自由游玩提供自助大厅匹配，复用游戏实例和地图配置。队列、同行小队、临时队伍、比赛结果与纪录使用独立生命周期，与正式赛事的积分、轮次和赛程表分别管理。代码和配置标识为 `DAILY`/`daily`。

排队参数在 `config/games.yml` 的 `games.<PascalCase>.daily`。大厅图标与名称来自 `catalog.games.<PascalCase>`，游戏卡和战绩卡分别继承 `buttons.daily-game-card`、`buttons.daily-record`。修改样式见[菜单与覆盖](../03-operations/01-configuration-reference.md#菜单与覆盖)。

## 模式与命令

- `/cc switch daily`：将大厅切换到自由游玩；已有对局不会被中断。
- `/cc switch championship`：停止接收自由匹配并清空等待队列；已开始的对局继续结算。
- `/cc event ...` 与 `/cc game start ...`：两个服务器模式下都保留，运行模式仍分别是 `EVENT` 与 `GAME`。
- `/cc play`：打开游戏选择菜单。已适配 Bingo、AceRace、龙蛋狂欢、跑路战士、激光乱斗（LaserShowdown）和合成盛宴。菜单只显示同时通过 `enabled` 和 `daily.enabled` 启用的游戏。默认配置开放前五项，合成盛宴有配置但默认不开放。
- `/cc play leave`：退出等待或正在进行的游戏；同行小队会作为整体退出，场内无人后立即结束实例。远程 Bingo 由 Worker 接收相同命令并通知 Core 完成全队退出。
- `/cc play leaderboard`：打开榜单分类与详细排名菜单。
- `/cc daily leave`、`/cc daily stats [游戏]`：兼容入口，用于退出游玩、查看独立统计。
- `/cc party invite|accept|leave|disband|info`：管理内存同行小队。创建者默认是队长；所有成员都能通过菜单改变全队游戏选择。

同行小队不写入数据库。任何成员改变游戏时，整队会原子迁移队列；成员离线会暂停全队排队，所有成员离线时自动解散。进行对局期间不允许改变队伍结构。仅可选择当前开放的队列，点击旧菜单里的停用游戏会保留原选择。

正式赛在倒计时和轮间也保留对名册与副本的占用。匹配会重新核对入选玩家和实际可用的场地。已被正式赛选中的玩家不能再被日常局接收。地图编辑、准备、恢复和预留都会影响空位，同图未被预留的其他独立副本仍可开局。

游戏选择与排行榜均使用 54 格信息菜单，视觉层次与 `/cc vote`、`/cc spectate` 一致：上下边框、顶部概览、居中选择卡与底部操作栏。游戏卡实时展示队列进度、开场倒计时、人数缺口、分队容量、地图和个人成绩；榜单卡展示榜首、前三名、个人名次及按地图划分的计时纪录，并支持分类和详细榜单分页。

## 配置与扩展点

主配置的 `mode` 控制大厅模式。每个适配器从 `config/games.yml` v2 的 `games.<PascalCase>.daily` 读取最小人数、最大人数、队伍容量、队伍数量和倒计时；AceRace 和 ParkourWarrior 还读取 `concurrent-instances`。龙蛋狂欢固定分为两队，每张已发布且空闲的末地地图提供一个运行实例。`DailyGameRegistry` 统一登记六项适配器和最低排队组数，`DailyRules` 描述人数与容量。个人和同行小队各计一个排队组。王牌竞速、跑路战士和激光乱斗允许一个组，另外三项至少两个组。实际选入本场的小队仍要满足组数、人数和容量要求。开发步骤见[接入 DAILY](../04-development/06-game-integration.md#接入-daily)。

激光乱斗每局只选择一张已发布地图中的一个非空子场地，全部玩家的出生、复活和旁观落点均使用该场地。默认至少 2 人开局，最多 16 人、16 队，每队最多 1 人，开场倒计时 60 秒；最多持续 15 分钟，任一玩家达到 40 杀立即结束，按击杀数排名结算，同击杀并列获胜。同行小队仍作为整体排队、切换和退出，但成员会分到不同队伍。日常统计项为胜场、场均击杀、爆头率和枪械偏好：场均击杀按已记录战斗数据的场次计算；爆头率按命中头部弹数除以命中敌人总弹数（空枪与误伤队友不计，霰弹逐颗计）；枪械偏好按每条命最终锁定的枪械累计，不作为数字排行榜。没有命中记录时爆头率显示暂无记录。

比赛和日常模式均在每次出生后允许 8 秒换枪，赛前准备/倒计时仍可选择枪械。任何实际开枪（包括未命中）或受到有效敌方伤害都会立即锁定本条命的枪械并没收选择器。8 秒到期时，若当前枪械菜单仍打开，允许在这次打开期间继续选择；选择并关闭或主动关闭后立即锁定，不能再次打开。死亡后的新生命重新获得 8 秒窗口，重连和越界回传不重置同一条命的窗口，旧菜单不能改动新生命的装备。

其他游戏的分配器把同行小队视为不可拆分单元：较大的小队优先落位，个人玩家随机补足未满队伍；全部为个人玩家时同样随机分队。分配完成后才创建 `TeamManager` 的临时颜色队伍（红队、绿队、蓝队等），因此不会污染正式队伍缓存和数据库。

竞速副本可共享同版地图几何。起跑门按查看者独立显示，进度和计时按局隔离，见[世界租约](../04-development/05-world-templates-and-virtualization.md#消耗模式与世界租约)。选手与旁观者的隔离统一遵循 [旁观契约](../04-development/03-spectator-visibility-contract.md)，离开实例后解除会话绑定。

Laser Showdown 的五种枪与 LaserBox 共用枪械物品控制、射击节奏、散布、后坐力、命中部位和枪声实现；狙击镜缩放、移动效果、弹量、手动／自动换弹与切换物品中断换弹也保持一致。

## 宾果飞速日常局

投票依次选择模式、难度和适用的线数，前三页共用倒计时。创世奇遇另有选物时间。积分模式比较总分，争夺格子的 `DOMINATION` 会锁住首抢格，`SPEEDRUN` 允许各队独立完成，两者均先达到票选线数获胜。`QUANTITY` 先完成整卡获胜。合作奇遇共享整卡进度。副手卡片菜单显示本局胜利条件。

基础时长按难度为 15、30、45、60、90 分钟。改变卡片的奇遇增加 10 分钟，合作固定 60 分钟。队伍部分成员退出时，留场者继续累计连线和完成数。日常战绩使用实际规则胜者，全零局没有胜者。局内积分不计入正式赛事。调参见[开发准则](../04-development/10-bingo-development.md#开局和配置边界)。

## 数据与 PAPI

数据表结构维护在 `core/core-runtime/src/main/resources/database/`，业务由 `DailyStatsManager` 管理。日常成绩使用以下五张表。

- `daily_player_stats`：按玩家和游戏聚合场次、胜场；Bingo 额外保存连线数、完成任务总数和单场最多完成数。
- `daily_match_results`：每场每位玩家的独立战绩，包含该场积分及 Bingo 进度，`matchId + uuid` 保证幂等。
- `daily_player_records`：按游戏、地图、地图版本、规则版本和纪录类型存储最佳耗时。
- `daily_map_player_stats`：按玩家、游戏和地图汇总对应玩法的成绩。`metricsJson` 保存按名称累加的整数指标，地图改名合并及赛果重放沿用明细去重规则。
- `daily_pkw_records`：保存跑路战士的星数与路线纪录。

每场日常赛果在同一事务中写入明细、总榜、单图统计及相应的跑酷纪录。只有首次插入的玩家明细增加聚合值。赛中独立计时纪录另行写入。事务提交且统计快照构造完成后才更新榜单，慢写期间仍显示上一份完整数据。

瞬态或可恢复的数据库故障及连接类错误会重试一次。**持续失败时会记录错误，DAILY 没有持久预写日志。** 遇到战绩缺失，应按场次 ID 检查日志和明细，回到大厅不能证明已经入库。详见[日常战绩](../04-development/08-data-and-delivery.md#日常战绩)。

Bingo 记录胜场以及单场最多完成物品、单场最多连线与单场最多首个完成；AceRace 按地图记录最快单圈和最快完整三圈；龙蛋狂欢记录单场对末影龙最高伤害，以及首个解放末地、下一世代与远程折跃的完成率。单局积分随该场战绩写入 `daily_match_results`，自由游玩的积分体系与正式赛事分别管理。

自由游玩占位符统一使用 `%cc_daily_*%`，包括 `mode`、`party_leader`、`party_size`、`selected_game`、`queue_state`、`queue_players`、`countdown`、`active_game`、`active_map`、`match_id`、`games`。DAILY 没有累计积分或通用 best 值，使用对应玩法的统计和纪录占位符。这些占位符只读取快照或缓存，离线/空上下文返回稳定默认值，不在 PAPI 回调线程访问数据库。

DAILY 的 `player_team_name*`、`player_team_color*` 只展示当局临时队伍，不读取玩家的正式队伍；没有临时队伍时使用 `config/message.yml` 的 `papi.spectator` 或 `papi.none` 默认文本。Core 的 `player_team_points`/`player_team_rank` 返回 `0`，Worker 的队伍积分也返回 `0`。匹配产生的临时队伍按颜色命名为“红队、绿队、蓝队”等。

TAB 使用 `%cc_tab_prefix%`、`%cc_tab_name_color%` 与 `%cc_tab_footer_status%`：大厅玩家使用白色名字，活动选手使用当局队色；聊天和加入/离开提示复用 `[前缀] 玩家名` 身份格式。完整展示规则见 [积分与展示指南](05-presentation.md#tab-展示)。

排行榜占位符格式为 `%cc_daily_lb_<榜单>_<名次>%`，并可追加 `_name` 或 `_value` 只取玩家名/数值。例如：`wins`、`bingo_wins`、`bingo_lines`、`bingo_completed_tasks`、`bingo_max_completed`、`acerace_fastest_lap_<地图>`、`acerace_fastest_three_laps_<地图>`。不存在累计积分榜。PAPI 将地图名转为小写下划线标识。同一榜单有多个地图对应同一个标识时，不返回其中任一地图的结果。菜单和网页按精确注册名查询。可在支持 PlaceholderAPI 的展示插件中配置这些占位符。

大厅侧边栏使用 `config/scoreboards.yml` v2 的 `boards.daily-lobby`。缺少该节点时使用内置回退模板；可按当前默认资源添加自定义侧栏。

网页榜单同步由 `config/games.yml` 的 `games.<PascalCase>.leaderboard-sync` 限制为网页端支持的游戏，默认 Bingo、AceRace、龙蛋狂欢和跑路战士。网页的 W³CC 目录已收录 LaserShowdown 的赛事规则；其日常统计仍只在游戏内查看。新增网页指标及榜单接入前，不把该游戏加入榜单同步名单。

## 合成盛宴日常局

`CraftingFeast` 沿用统一的多队匹配规则：至少两个排队组，组队成员保持同队，按人数均衡分队，不要求每队满四人。`games.CraftingFeast.daily` 的 `min-players`、`max-players`、`team-size`、`teams`、`countdown-seconds` 默认分别为2人、16人、每队4人、最多4队和30秒。只有一个排队组时，即使已有四人也继续等待其他排队组。需同时开启 `games.CraftingFeast.enabled` 和 `games.CraftingFeast.daily.enabled`。玩法和 test_kitchen 地图说明见 [合成盛宴](01-games.md#合成盛宴)。当局订单与队伍分通过游戏侧栏显示，个人分平均分配并保存到 `daily_match_results`，不计入正式赛事积分；尚无独立网页榜单，不应加入网页同步清单。
