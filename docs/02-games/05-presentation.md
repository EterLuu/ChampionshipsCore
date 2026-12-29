# 积分、观战与展示

本页说明正式赛投票池与计分权重、语义色板、跨服聊天、PlaceholderAPI 变量、旁观与 Tab 规则以及内置侧栏记分板。

## 投票与计分

正式赛的动态投票池与 `config/games.yml` 里的全局开关 `games.<PascalCase>.enabled` 分开管理：全局关闭的游戏不会出现在投票里，调整投票池也不会改写 `games.yml`，更不影响自由游玩、手动开局或管理员显式执行的 `/cc event start`。速通猎人和所有决赛项目均不进投票池。

- 执行 `/cc event teams import <链接或令牌> --confirm` 或 `/cc event sync` 时，会自动用 cc-web 返回的本届计分游戏重置投票池，并标出固定在最后的决赛项目；菜单按导入或管理员设定顺序排列，实际比赛顺序由每轮投票决定。
- 管理员随时可以用 [投票池管理命令](../03-reference/01-commands.md#管理员操作) 调整候选（`set`、`add`、`remove`、`sync`、`all`）。改动会立刻刷新打开中的投票菜单并作废移出项的选票（已封盘揭晓的结果不受影响），投票池持久化在数据库并经 Redis 同步给其他 Core 实例。
- 正式投票默认 90 秒，末段 15 秒封盘（配置在 [rules.yml](../03-operations/01-configuration-reference.md#介绍公告和侧栏)）。封盘期间仍可改票，各游戏票数隐藏为问号，保留总投票人数和本人选择。已玩过的项目或缺少合规发布图的项目仍展示但不可选。同 tick 的选票变动由 `VoteManager` 合并刷新，正式 Bot 按窗口修订去重，且有真人队参赛时自动弃票。

计分与排名机制：

- 普通正式赛结束后先等积分 WAL 确认落盘再异步提交数据库和刷新排行榜；手动局仅局内展示，日常局记入独立战绩，测试成绩隔离，决赛按玩法裁定，详见 [正式积分与撤销](../04-development/08-data-and-delivery.md#正式积分与撤销)。
- 开启 `weighted-score.enabled` 后，总榜应用游戏归一化权重；轮次倍率优先读已导入赛事配置，否则回退 `weighted-score.round-multipliers`（按实际开赛轮次序号取用，超出配置轮数倍率为 0）。`/cc rank info` 查看当前归一化权重，`/cc rank playerboard` 看个人前 10，`/cc rank` 或 `%cc_player_rank%` 查自己完整名次（未上榜返回 0）。
- 正式赛开启 `strict-spectator-rule` 后，正式轮次中的参赛队员不能随意切观战；持有 `cc.refuge` 的裁判或替补不受限，日常模式始终不受限。

## 主题色板与共享展示

`config/message.yml` 通过 `ThemePalette` 统一管理 MiniMessage 语义色、`<brand>` 和各场景 `<prefix:*>` 前缀；`catalog.games.<PascalCase>` 为大厅、投票、战绩、观战和工作室提供统一名称、图标与配色；`config/gui.yml` 通过 `use:` 复用 `buttons.*` 公共按钮。所有 `%...%` 参数只做单次替换，外部玩家输入按纯文本组件渲染。远程世界局开局时从 Core 的 `PresentationBundle` 冻结主题、题面、控件和侧栏模板，进行中不受热重载影响。

## 聊天与跨服转发

Core 和 World Worker 的比赛聊天统一为 `玩家名 <队名> » 消息`，日常聊天为 `[标签] 玩家名 » 消息`，进出提示和 Tab 为 `[标签] 玩家名`，样式由 `PlayerPresentation` 统一输出。持有 `cc.admin` 或 `cc.refuge` 的玩家可在公共聊天中使用颜色、加粗、下划线和十六进制颜色，跨服转发原样保留。

启用 Redis 后，Core 的公共聊天写入同命名空间聊天流并由各 Core 实例的独立消费组投递（需保证每台 Core 的 `redis.instance-id` 唯一）；Redis 不可用时本服聊天照常运行。World Worker 只在本场内投递聊天，等待区禁止发言；`/teammsg`（`/tm`）始终只发给本局同队选手，不进入公共跨服流。

## PlaceholderAPI

Core 注册的主要变量如下（`[场地]`、`[游戏]`、`[名次]` 替换为实际值）：

### 选手与排行榜

| 变量 | 说明 |
| --- | --- |
| `%cc_player_points%` | 玩家正式总积分 |
| `%cc_player_rank%` | 玩家正式排名（未上榜为 0） |
| `%cc_player_team_name%` / `%cc_player_team_name_no_color%` | 彩色队名 / 纯文本队名 |
| `%cc_player_team_color%` / `%cc_player_team_color_code%` | 队伍颜色名 / 颜色代码 |
| `%cc_player_team_points%` / `%cc_player_team_rank%` | 所属队伍积分 / 排名 |
| `%leaderboard_player_[名次]%` / `%leaderboard_team_[名次]%` | 指定名次的玩家 / 队伍 |

### 赛程与投票

| 变量 | 说明 |
| --- | --- |
| `%schedule_round_total%` / `%schedule_round_points%` | 当前赛事总轮数 / 下轮积分倍率 |
| `%schedule_round_[游戏]%` | 指定游戏已进行的轮次 |
| `%vote_can_vote_[配置名称]%` / `%vote_vote_nums_[配置名称]%` | 游戏当前是否可投 / 当前票数 |
| `%vote_player_vote%` | 玩家当前投票选择 |

### 通用场地变量与宾果

各游戏扩展提供通用格式 `%<游戏前缀>_area_status_[场地]%` 和 `%<游戏前缀>_area_timer_[场地]%`，可用前缀包括 `battlebox`、`parkourtag`、`tntrun`、`skywars`、`skyblockle`、`tgttos`、`lasershowdown`、`decarnival`、`parkourwarrior`、`hotycodydusky`、`bingo`、`buildmart`、`dodgebolt`、`acerace`（`riptide`、`frostbite` 和 `laserbox` 使用内置侧栏模板字段，不单设同名 PAPI 扩展）。把 `[场地]` 写成 `[areaName]` 会自动匹配查看者当前所在的运行实例。

宾果专用变量：

| 变量 | 说明 |
| --- | --- |
| `%bingo_current_time%` / `%bingo_current_time_[场地]%` | 当前或指定 Bingo 场地剩余时间 |
| `%bingo_current_tasks_team%` / `%bingo_current_tasks_team_[场地]%` | 本队在当前或指定场地的完成任务数 |
| `%bingo_area_rank_1_[场地]%` 至 `%bingo_area_rank_4_[场地]%` | 指定场地第 1 至 4 名队伍与分数 |

## 旁观与瞬移表现

比赛观战者在服务端为真实 `GameMode.SPECTATOR`，客户端呈现冒险模式；观众能看见所有选手（含隐身）和其他观众，正常选手看不到观众实体，原有同队、距离和冲刺隐藏策略继续生效。仅烫手鳕鱼与跑酷追击启用分区定位栏。

同世界传送距离达到 3 格及以上时走 Blink-Cut（原位先销毁追踪实体，落地后重建位置、装备和朝向，消除跨墙拖影）；定时复活先保持隐藏传送，落地装配后再显身。详细契约见 [旁观、实体显隐与 Tab 契约](../04-development/03-spectator-visibility-contract.md)。

## Tab 展示

| 变量 | 说明 |
| --- | --- |
| `%cc_tab_prefix%` | 赛事队伍标签或自由游玩游戏/状态标签 |
| `%cc_tab_name_color%` | 活动选手使用当局队色，大厅玩家使用白色 |
| `%cc_tab_suffix%` | 离场选手的状态后缀（待复活、已出局、已完成、等待中），自带前导空格供 TAB 插件 `tabsuffix` 使用；局内选手与外部观众为空 |
| `%cc_tab_footer_status%` | 赛事队伍积分或自由游玩当前游戏/临时队信息 |

在 `papi parse --null` 或 Worker 等待区无归属玩家场景下，以上四个变量均返回空字符串。

Core 和 World Worker 上所有查看者的 Tab 列表始终包含本服全部在线玩家（不因世界、队伍、旁观、隐身或实体隐藏而被踢出列表），真实下线才移除，重连恢复完整头像、名称、延迟与排序。原版客户端界面最多同时绘制 80 条，超过 80 人可用 `/minecraft:list` 查看完整名单。

## 侧栏记分板

Core 内置基于 FastBoard 的统一侧栏，按玩家上下文依次匹配：参赛/旁观游戏板 → 地图编辑板 → 自由游玩大厅板 → 管理员地图状态板（所在世界有地图定义时） → 正式赛大厅板（投票与揭晓期间替换为 `boards.voting`）。远程 Bingo 的侧栏模板随开局清单冻结并由 Worker 的 `WorkerSidebar` 渲染。

`config/scoreboards.yml` 内置模板全部使用原生 `{...}` 字段（单板上限 15 行，通过 `<Game>Sidebar` 按查看者实时取值），完整字段列表见默认模板 [scoreboards.yml](../../core/core-runtime/src/main/resources/scoreboards.yml)：

- 大厅常用字段：`{lobby.round-total}`、`{lobby.round-max}`、`{lobby.round-weight}`、`{lobby.player-points}`、`{lobby.player-rank}`、`{lobby.team-points}`、`{lobby.team-rank}`（未上榜显示 `-`）。
- 游戏常用字段：`{game.map}`、`{game.status}`，空岛类共用 `{skyisland.border-distance}`、`{skyisland.teams}`、`{skyisland.alive}`，龙蛋狂欢用 `{decarnival.team}` 与 `{decarnival.rival}`（决赛队员始终先看本队）。
- `settings.papi-fallback` 默认开启，供自定义模板混用外部 PAPI 变量；关闭后默认内置侧栏仍完整可用。通过 `/cc admin reload --confirm` 原子重载，配置非法时保留上一份有效快照。
