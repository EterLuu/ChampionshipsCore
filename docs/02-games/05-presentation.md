# 积分、观战与展示

## 投票与计分

正式赛投票池独立于 `games.<PascalCase>.enabled`。全局禁用的游戏不会出现在选票中。调整投票池不会改写 `games.yml`，也不影响 DAILY、练习、`/cc game start` 或 `/cc event start`。速通猎人和所有登记的决赛游戏都不能投票。

`/cc event teams import <链接或令牌> --confirm` 与 `/cc event sync` 都会用 cc-web 返回的计分游戏覆盖投票池，并报告数量、游戏名与固定决赛。菜单按导入或管理员指定的顺序显示，实际比赛顺序由各轮投票决定。赛事指定的决赛固定在最后。

用 [投票池管理命令](../03-reference/01-commands.md#管理员操作) 可随时调整。保存后，正在投票的菜单刷新，移出游戏的已投票作废，已截止的揭晓结果保持不变。投票池跨重启保留，并通过 Redis 在共享数据库的 Core 节点间同步。升级后若尚无投票池记录，优先沿用未归档赛事的非空游戏列表，否则开放所有全局启用的计分游戏。显式执行 `/cc admin vote pool all` 后即使存在活动赛事也维持开放，直到再次调整、导入或同步。

正式投票默认 90 秒，最后 15 秒封盘。封盘期间可改票，隐藏各项票数，保留参与人数与个人选择。时长取[规则配置](../03-operations/01-configuration-reference.md#介绍公告和侧栏)。池中已进行过的游戏及没有足够容量的已发布地图的游戏仍会显示，但不可投票。队伍成员按投票资格参与，管理员不投票。

同一 tick 的选票变动由 `VoteManager` 合并刷新。`VoteMenu` 只更新仍打开的有效窗口。正式 Bot 按窗口修订去重，混合人类队伍的赛事自动弃票。

普通正式赛按计分登记累计玩家积分。场地结束时先确认预写日志，数据库提交和榜单刷新可能稍晚。手动局显示局内分，DAILY 统计独立战绩，测试成绩隔离，决赛按玩法裁定。详见[正式积分与撤销](../04-development/08-data-and-delivery.md#正式积分与撤销)。

`weighted-score.enabled` 开启后，总榜会应用游戏归一化权重；存在已导入的活动赛事时，轮次倍率使用该赛事的配置，否则回退到 `weighted-score.round-multipliers`；倍率按游戏实际启动的轮次序号取用，超出配置轮数的轮次倍率为 0。`/cc rank info` 可查看动态归一化权重。

`/cc rank playerboard` 显示个人积分榜前 10 名。所有上榜玩家都能通过 `/cc rank` 或 `%cc_player_rank%` 查询自己的完整名次，未上榜时占位符返回 0。

在正式赛事模式中开启 `strict-spectator-rule` 后，正常赛事轮次中的参赛队员不能随意观战；拥有 `cc.refuge` 的裁判或替补不受此限制。DAILY 模式始终跳过该判定。

旁观身份、实体可见性与 Tab 列表遵守 [旁观契约](../04-development/03-spectator-visibility-contract.md)。下面的展示配置不改变玩家的真实角色或游戏资格。

## 主题与游戏标签

`config/message.yml` v2 用 `ThemePalette` 管理 MiniMessage 颜色、`<brand>` 和 `<prefix:cc>` 等前缀。`catalog.games.<PascalCase>` 向大厅、投票、战绩、观战和工作室提供名称、图标和颜色。修改共享外观请编辑 `config/gui.yml` 的 `buttons.*`。局部按钮以 `use:` 引用模板。消息和菜单中的 `%...%` 只替换一次，外部玩家文本保持原样。

远程 Bingo 从 Core 的 `PresentationBundle` 取得 `presentation.theme.*`、玩家样式、任务、控件和玩家列表模板。重载后新局采用新主题，已开场的比赛继续使用原快照。侧栏原生 `{...}` 字段与下方第三方扩展各自独立。

## 聊天与跨服展示

Core 与 Worker 的比赛聊天使用 `玩家名 <队名> » 消息` 格式，日常聊天保留 `[标签] 玩家名 » 消息` 格式；加入/退出消息和 TAB 使用 `[标签] 玩家名` 格式。队伍颜色、活动选手状态和聊天模式由共享的 `PlayerPresentation` 提供，跨服聊天也保留发送方的模式。拥有 `cc.admin` 或 `cc.refuge` 的玩家可在公共聊天中使用 颜色、加粗和下划线，也支持十六进制颜色，跨服转发会保留这些格式。Worker 按本局名单向每个客户端发送队伍颜色。观众也能看到队色，重连时会收到完整的队伍信息。选手使用 `/teammsg` 或 `/tm` 发送的队聊只投递给本局同队选手。

World Worker 只向同一场次的玩家发送普通聊天，等待区禁止发言。启用 Redis 后，Core 的普通聊天会写入同一命名空间的聊天流，再由各 Core 实例的 consumer group 投递给本服玩家和控制台。聊天依赖稳定且唯一的 Core `redis.instance-id`；重复 ID 会共享消费进度并造成实例漏收。Redis 不可用时，本服聊天由 Paper/Folia 正常显示，跨服转发暂停。`/teammsg` 始终只面向当前比赛队伍。

## PlaceholderAPI

以下列出 Core 注册的主要变量，可用于支持 PlaceholderAPI 的计分板、Tab 和全息文字插件。`[场地]`、`[游戏]`、`[名次]` 替换为实际值；游戏配置名称与 PAPI 前缀分别管理。

### 选手与排行榜

| Placeholder | 含义 |
| --- | --- |
| `%cc_player_points%` | 当前玩家积分 |
| `%cc_player_rank%` | 当前玩家名次 |
| `%cc_player_team_name%` | 彩色队名 |
| `%cc_player_team_name_no_color%` | 无颜色队名 |
| `%cc_player_team_color%` | 队伍颜色名 |
| `%cc_player_team_color_code%` | 队伍颜色代码 |
| `%cc_player_team_points%` | 当前玩家所属队伍积分 |
| `%cc_player_team_rank%` | 当前玩家所属队伍名次 |
| `%leaderboard_player_[名次]%` | 指定名次的玩家 |
| `%leaderboard_team_[名次]%` | 指定名次的队伍 |

### 赛程与投票

| Placeholder | 含义 |
| --- | --- |
| `%schedule_round_total%` | 当前赛事总轮次 |
| `%schedule_round_points%` | 下一轮积分倍率 |
| `%schedule_round_[游戏]%` | 指定游戏的小轮次 |
| `%vote_can_vote_[配置名称]%` | 游戏当前是否可投 |
| `%vote_vote_nums_[配置名称]%` | 当前票数 |
| `%vote_player_vote%` | 当前玩家的选择 |

### 游戏通用变量

以下通用变量由各游戏 expansion 提供：

```text
%<游戏前缀>_area_status_[场地]%
%<游戏前缀>_area_timer_[场地]%
```

可用前缀为 `battlebox`、`parkourtag`、`tntrun`、`skywars`、`skyblockle`、`tgttos`、`lasershowdown`、`decarnival`、`parkourwarrior`、`hotycodydusky`、`bingo`、`buildmart`、`dodgebolt` 和 `acerace`。各游戏还提供存活人数、队伍、对手、角色、击杀和检查点等专属变量。`riptide`、`frostbite` 和 `laserbox` 的内置侧栏使用模板值，不提供同名的 PAPI expansion。

`[areaName]` 是通用场地变量支持的特殊标记，表示查看者当前参赛或旁观的运行实例。例如 `%acerace_area_timer_[areaName]%` 读取查看者的比赛计时；指定真实地图名时读取该地图，同图副本中的参赛者匹配自己的实例。

### 宾果

| Placeholder | 含义 |
| --- | --- |
| `%bingo_current_time%` | 当前玩家所在 Bingo 场地的剩余时间 |
| `%bingo_current_time_[场地]%` | 指定场地的剩余时间 |
| `%bingo_current_tasks_team%` | 当前玩家所属队伍已完成的任务数 |
| `%bingo_current_tasks_team_[场地]%` | 当前玩家所属队伍在指定场地完成的任务数 |
| `%bingo_area_rank_1_[场地]%` 至 `%bingo_area_rank_4_[场地]%` | 指定场地第 1 至 4 名队伍及其分数 |

Bingo 同样支持通用的 `%bingo_area_status_[场地]%` 和 `%bingo_area_timer_[场地]%`。

## 旁观与瞬移

服务端以真实旁观模式承载观众，客户端看到冒险模式。观众可见隐身选手和其他观众，普通选手看不到旁观实体。同队、距离和冲刺规则仍生效。分区定位栏仅用于烫手鳕鱼与跑酷追击。

同世界传送达到三格时，Blink-Cut 在原地移除追踪实体，到达后以新位置、装备与朝向重建。复活者先隐藏传送再装备，最后显身。两条路径都保留在线 Tab 资料。验证见[旁观契约](../04-development/03-spectator-visibility-contract.md)。

## Tab 展示

| Placeholder | 用途 |
| --- | --- |
| `%cc_tab_prefix%` | 赛事队伍或 DAILY 游戏/状态标签 |
| `%cc_tab_name_color%` | 当前游戏队色；非活动选手使用白色 |
| `%cc_tab_suffix%` | 离场选手的状态：待复活、已出局、已完成、等待中。局内选手和外部观众为空。Worker 标注已出局的速通者及等待中的选手 |
| `%cc_tab_footer_status%` | 赛事队伍积分或 DAILY 当前游戏/临时队伍信息 |

Core 与 Worker 在 `papi parse --null` 时对上表四个 Tab 字段返回空串。Worker 上尚未归属比赛的在线玩家也使用空串。`%cc_tab_suffix%` 自带前导空格，配置到 TAB 插件的 `tabsuffix`。其他选手也能由此看到谁已离场，头顶名牌不使用它。

Core 与 Worker 共用这些展示规则。DAILY 临时队伍与正式队伍数据分别处理，详见 [自由游玩指南](04-daily-mode.md#数据与-papi)。

### Tab 玩家列表

Core 和 World Worker 上，每位玩家的 Tab 都保留当前服务器的所有在线玩家。跨世界、参赛队伍、旁观角色、隐身效果和游戏实体隐藏不改变名单；真实下线才移除，重连恢复头像、名称、延迟及正常排序。两服的 TAB 插件均关闭按世界过滤及固定槽位布局。实体显隐与名单更新分开处理，见 [旁观、实体显隐与 Tab 契约](../04-development/03-spectator-visibility-contract.md)。

原版 Java 客户端的 Tab 画面最多渲染 80 个条目，服务端仍发送完整名单。在线人数超过 80 时，可使用 `/minecraft:list` 查看当前服务器的完整名单。


## 侧栏记分板

ChampionshipsCore 内置基于 FastBoard 的统一侧栏。按玩家上下文依次选择参赛/旁观游戏板、地图 prepare 编辑板、DAILY 大厅板、管理员地图状态板和赛事大厅板；管理员地图状态板在所在世界有地图定义时显示。远程 Bingo 的模板由 Core 随比赛 manifest 下发，Worker 复用同一份配置。

`config/scoreboards.yml` v2 的默认模板只使用原生 `{...}`。23 个游戏的本地侧栏均由 `<Game>Sidebar` 按当前会话和查看者提供模板值，使用 `config/scoreboards.yml` 即可展示。既有 PAPI 扩展继续供外部插件调用，模板字段与 PAPI 变量分别维护。远程 Bingo 由 `WorkerSidebar` 在 Worker 生成对应内容。

赛事大厅的 `{lobby.round-total}`、`{lobby.round-max}`、`{lobby.round-weight}` 分别显示已赛轮数、总轮数和下轮倍率。`{lobby.player-points}`、`{lobby.player-rank}`、`{lobby.team-points}`、`{lobby.team-rank}` 按查看者计算，未上榜显示 `-`。

游戏共用 `{game.map}`、`{game.status}` 等字段。空岛两项共用 `{skyisland.border-distance}`、`{skyisland.teams}`、`{skyisland.alive}`。龙蛋狂欢用 `{decarnival.team}` 和 `{decarnival.rival}` 显示本队和对手。查看者属于决赛队时始终先列本队，其他人先看左队。具体字段见[默认模板](../../core/core-runtime/src/main/resources/scoreboards.yml)。

侧栏配置使用 v2 原生模板。Core 为自定义模板保留 `settings.papi-fallback: true`，关闭后默认侧栏仍有全部数据。外部插件仍可使用上文列出的 PAPI 变量。

所有标题、行文本、颜色、游戏模板和地图覆盖均位于 `config/scoreboards.yml`。默认模板使用 [MiniMessage 语义色与前缀](../04-development/09-presentation-resources.md#文本与侧栏)，最多渲染 15 行。`/cc admin reload --confirm` 原子重载，配置无效时继续使用上一份有效快照。默认模板展示赛事、游戏、队伍、对手、排行榜及管理员警告。
