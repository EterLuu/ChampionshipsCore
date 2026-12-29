# 自由游玩模式（DAILY）

自由游玩模式（DAILY）根据在线排队人数、同行小队、游戏适配器和空闲场地自动匹配开局，使用独立的临时队伍、局内结算和个人战绩，不污染正式赛事排名。排队参数维护在 `config/games.yml` 的 `games.<PascalCase>.daily`，界面图标、游戏卡和战绩卡分别取自 `catalog.games.<PascalCase>`、`buttons.daily-game-card` 和 `buttons.daily-record`（样式覆写见 [菜单与覆盖](../03-operations/01-configuration-reference.md#菜单与覆盖)）。

## 大厅切换与常用命令

- `/cc switch daily`：把大厅切换到自由游玩模式（不会打断进行中的对局）。
- `/cc switch championship`：停止日常匹配并清空等待队列（已开局的对局继续打完）。
- `/cc event ...` 与 `/cc game start ...`：在两种大厅模式下均可用，仍按各自的 `EVENT` 和 `GAME` 模式运行。
- `/cc play`：打开 54 格游戏选择菜单。已接入适配器包括速通猎人、宾果飞速、王牌竞速、龙蛋狂欢、跑路战士、激光乱斗和合成盛宴（菜单仅展示同时开启 `enabled` 和 `daily.enabled` 的项目，默认开放前六项，合成盛宴默认关闭）。
- `/cc play leave`：退出排队或正在进行的日常局（同行小队整体退出，场内无人后立即结束实例；远程世界服同样生效）。
- `/cc play leaderboard`：打开日常排行榜菜单。
- `/cc daily leave`、`/cc daily stats [游戏]`：兼容命令，用于退出日常局或查看个人统计。
- `/cc party invite|accept|leave|disband|info`：管理内存同行小队（创建者为队长，全员都能点菜单一起换排队游戏）。

同行小队不落库：任意成员切游戏时全队原子换队；有人离线暂停排队，全员离线自动解散；局内禁止改队结构。已被正式赛锁定的玩家和场地不会被日常队列抢用（同图未被预留的其他独立副本仍可开日常局）。

## 适配器配置与同行小队分配

`DailyGameRegistry` 统一注册七项日常适配器及其最低排队组数（单人玩家和同行小队各算 1 组），`DailyRules` 定义最小/最大人数、单队人数、队数和倒计时（王牌竞速和跑路战士额外读取 `concurrent-instances`，龙蛋狂欢固定两队每图一实例）。速通猎人、王牌竞速、跑路战士和激光乱斗最少需要 1 个排队组，其余三项最少需要 2 个排队组。新增适配器步骤见 [接入 DAILY](../04-development/06-game-integration.md#接入-daily)。

分队规则：速通猎人在阵营容量允许时尽量保留同行小队；其余游戏将同行小队视作不可拆分单元，大队优先落位、散人随机补空，分配完毕后再创建 `TeamManager` 的临时颜色队伍。王牌竞速与跑路战士的同图并发副本共享地图几何，倒计时起跑门按查看者独立渲染（见 [消耗模式与世界租约](../04-development/05-world-templates-and-virtualization.md#消耗模式与世界租约)）。

### 激光乱斗日常局

每局从已发布地图中选一个非空分区，默认 2–16 人（每队 1 人）、60 秒倒计时，单局最长 15 分钟或先达 40 杀即刻结算（同击杀并列获胜）。同行小队整体排队退出，进场后各自为战。统计记录胜场、场均击杀、爆头率（仅计有效命中敌人的弹丸，霰弹逐颗算）和每条命锁定的枪械偏好。

无论正式赛还是日常局，每次出生后均有 8 秒换枪窗口（开赛前倒计时可自由换枪），只要真正开枪或受到敌方有效伤害立即锁定并收走选枪器；8 秒到时如果菜单正开着，选完关闭才锁定。重连或越界回传不刷新同一条命的窗口。枪械手感与 LaserBox 共享同一套实现。

## 速通猎人日常局

在 `/cc play` 选择 [速通猎人](01-games.md#速通猎人) 满员后，先经过排队倒计时（默认 15 秒），随后弹出 15 秒阵营偏好菜单（可随时重新打开修改速通者、猎人或随机，未选按随机）。若期间有人退出导致不足 2 人，则取消开局。

偏好截止后按人数分两队：默认每名速通者对应 3 名猎人（2–4 人配 1 速通者，5–8 人配 2 速通者），优先满足明确偏好并在容量允许时保小队同行。开赛锁定名册，猎人的 30 秒原地等待从正式开赛起算。

通过 `/cc daily stats minehunt` 和 `/cc play leaderboard` 可查看六项战绩：总胜场、速通者胜场、猎人胜场、猎人淘汰速通者数、速通者击杀猎人数和最快屠龙用时（仅击杀末影龙获胜时写入，猎人弃权不计入屠龙榜，按最佳毫秒数升序显示 `分:秒.毫秒`）。本地与远程共用统计，不同步至 cc-web。

## 宾果飞速日常局

进局后先投票选模式、难度和目标线数（前三页共用倒计时，创世奇遇另有选物时间）：

- 积分模式比总分；`DOMINATION` 首抢锁格先达线数胜；`SPEEDRUN` 各队独立完成先达线数胜；`QUANTITY` 先完满整卡胜；合作奇遇共享整卡进度。副手卡片菜单实时显示当前胜利条件。
- 基础时长按难度依次为 15、30、45、60、90 分钟（改变卡片的奇遇 +10 分钟，合作固定 60 分钟）。队友中途退赛后留场者继续计线和完成数，全零局无胜者，局内分不进正式总榜。

## 合成盛宴日常局

同时开启 `games.CraftingFeast.enabled` 和 `games.CraftingFeast.daily.enabled` 后开放，玩法见 [合成盛宴](01-games.md#合成盛宴)：

| 参数 | 默认值 | 说明 |
| --- | --- | --- |
| `min-players` / `max-players` | 2 / 16 | 至少需要 2 个排队组，单组 4 人仍需等待 |
| `team-size` / `teams` | 每队 4 人，最多 4 队 | 保留同行小队，按人数均衡分队，允许非满员 |
| `countdown-seconds` | 30 秒 | 满足开局条件后倒计时 |

当本局最大队伍不足 4 人时，所有餐厅统一放缓进客并把单批外卖上限降至该人数。个人均分记入 `daily_match_results`，不写入正式赛或独立网页榜。

## 断线与主动退局

| 时点 | 处理规则 |
| --- | --- |
| 仍在排队 | 离线按队列规则暂停或移出，不拥有在局身份 |
| 本地对局中 | 重连先原生复活，再按本局角色恢复（复活冷却照旧计时，淘汰/完赛者保持旁观） |
| 远端对局中 | 校验 UUID、槽位、场次与世界代次，Bingo 恢复原题卡，速通猎人按阵营和宽限恢复 |
| 主动退出或终局 | 立刻释放占用和受管状态，过期转服或回调不干扰大厅或下一局 |

逐游戏细则见 [逐游戏重连表](../04-development/11-engineering-constraints-and-standards.md#逐游戏重连表)。

## 数据与 PAPI

日常战绩由 `DailyStatsManager` 维护，使用以下五张数据表：

- `daily_player_stats`：按玩家与游戏汇总场次和胜场（Bingo 另存连线、总完成数和单场最多完成）。
- `daily_match_results`：单场逐人明细（含本场积分与 Bingo 进度，`(matchId, uuid)` 保证幂等）。
- `daily_player_records`：按游戏、地图、地图版本、规则版本与纪录类型保存最快耗时（如 AceRace 圈速、速通猎人每人最快三次屠龙）。
- `daily_map_player_stats`：按玩家、游戏和地图保存 `metricsJson` 累加指标。
- `daily_pkw_records`：保存跑路战士星数与路线纪录。

单场赛果在同一个数据库事务内落盘五张表，只对首次插入的明细累加聚合计数；连接类瞬态故障会用新连接重试一次，**注意 DAILY 没有类似正式赛的持久 WAL**，持续写库失败会在日志报错，需按 `matchId` 核对明细，详见 [日常战绩](../04-development/08-data-and-delivery.md#日常战绩)。事务提交并构建完只读快照后才刷新榜单。

常用 PlaceholderAPI 变量（均只读内存快照，不在 PAPI 回调线程查库）：

- 基础状态：`%cc_daily_mode%`、`%cc_daily_party_leader%`、`%cc_daily_party_size%`、`%cc_daily_selected_game%`、`%cc_daily_queue_state%`、`%cc_daily_queue_players%`、`%cc_daily_countdown%`、`%cc_daily_active_game%`、`%cc_daily_active_map%`、`%cc_daily_match_id%`、`%cc_daily_games%`。
- 临时队伍：`player_team_name*` 和 `player_team_color*` 在日常局中只反映当局临时队（速通猎人为绿色速通者与红色猎人，其余按颜色命名），无队时取 `papi.spectator` 或 `papi.none`；正式分和排名变量在日常局返回 `0`。
- TAB 展示：复用 `%cc_tab_prefix%`、`%cc_tab_name_color%`、`%cc_tab_suffix%`、`%cc_tab_footer_status%`，见 [Tab 展示](05-presentation.md#tab-展示)。
- 排行榜：`%cc_daily_lb_<榜单>_<名次>%`（可追加 `_name` 或 `_value`），支持 `wins`、`bingo_wins`、`bingo_lines`、`bingo_completed_tasks`、`bingo_max_completed`、`acerace_fastest_lap_<地图>`、`acerace_fastest_three_laps_<地图>` 等。地图名在 PAPI 中转为小写下划线，若多个地图缩写冲突则跳过，菜单与网页仍按精确注册名查询。
- 大厅侧栏读 `config/scoreboards.yml` 的 `boards.daily-lobby`。网页日常榜同步范围由 `config/games.yml` 的 `games.<PascalCase>.leaderboard-sync` 控制（默认开启 Bingo、AceRace、龙蛋狂欢和跑路战士，激光乱斗目前仅游戏内统计）。
