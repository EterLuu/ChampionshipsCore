# 积分、观战与展示

本页介绍 ChampionshipsCore 的正式赛投票池与计分规则、共享主题色板、跨服聊天、PlaceholderAPI 变量、旁观与 Tab 列表契约以及内置侧栏记分板。所有展示层配置都不会改变玩家的真实参赛角色或游戏资格。

## 投票与计分

正式赛的动态投票池与 `config/games.yml` 中的全局开关 `games.<PascalCase>.enabled` 相互独立：全局禁用的游戏不会进入选票，而调整投票池也不会改写 `games.yml`，更不会影响自由游玩、练习赛、`/cc game start` 或管理员显式执行的 `/cc event start`。速通猎人和所有决赛项目均不能参与投票。

- **导入与同步**：执行 `/cc event teams import <链接或令牌> --confirm` 或 `/cc event sync` 时，插件会用 cc-web 返回的本届计分游戏重置投票池，并标明固定在最后的决赛项目。投票菜单按导入或管理员设置的顺序排列，实际比赛顺序由每轮投票决定。
- **动态管理与持久化**：管理员可随时用 [投票池管理命令](../03-reference/01-commands.md#管理员操作) 调整候选（`set`、`add`、`remove`、`sync`、`all`）。保存后会立刻刷新打开中的投票菜单并作废移出项的选票（已截止的揭晓结果不受影响）。投票池持久化在数据库中，并通过 Redis 同步到共享数据库的各台 Core 实例。若升级后尚无投票池记录，系统优先沿用未归档赛事的非空游戏列表，否则开放所有全局启用的计分游戏；显式执行 `/cc admin vote pool all` 后，即使存在活动赛事也会保持全开，直到再次调整、导入或同步。
- **投票流程与封盘**：正式投票默认持续 90 秒，最后 15 秒进入封盘阶段（配置在 [rules.yml](../03-operations/01-configuration-reference.md#介绍公告和侧栏)）。封盘期间选手仍可改票，但各项票数隐藏为问号，只保留总参与人数与个人当前选择。已进行过的项目以及缺少合格容量发布图的项目仍会展示在菜单里，但不可投票。同 tick 的选票变动由 `VoteManager` 合并刷新，`VoteMenu` 只更新仍处于打开状态的有效窗口；正式 Bot 按窗口修订去重，在有真人队参赛的赛事中自动弃票。

计分与观战限制规则如下：

- 普通正式赛按计分登记累计玩家总分，场地结束时先等积分 WAL 确认落盘，再异步提交数据库并刷新排行榜；手动局仅局内展示，自由游玩写入独立战绩，测试成绩隔离，决赛按玩法裁定冠军，详见 [正式积分与撤销](../04-development/08-data-and-delivery.md#正式积分与撤销)。
- 开启 `weighted-score.enabled` 后，总榜会应用游戏归一化权重；轮次倍率优先采用已导入活动赛事的配置，否则回退 `weighted-score.round-multipliers`（按游戏实际开赛的轮次序号取用，超出配置轮数则倍率为 0）。`/cc rank info` 查看当前动态归一化权重，`/cc rank playerboard` 查看个人前 10，`/cc rank` 或 `%cc_player_rank%` 查询自己的完整名次（未上榜返回 0）。
- 正式赛模式开启 `strict-spectator-rule` 后，正式轮次中的参赛队员不能随意切换观战；持有 `cc.refuge` 的裁判或替补不受限制，自由游玩模式始终跳过该判定。

## 主题色板与共享展示

`config/message.yml` 通过 `ThemePalette` 统一维护 MiniMessage 语义色、`<brand>` 以及 `<prefix:cc>` 等各场景前缀；`catalog.games.<PascalCase>` 为大厅、投票、战绩、观战和 Map Studio 提供统一的游戏名称、图标与配色；`config/gui.yml` 通过 `use:` 复用 `buttons.*` 公共按钮。消息和界面里的 `%...%` 参数只做单次替换，外部玩家输入按纯文本组件渲染，避免格式注入。

远程 Bingo 开局时会从 Core 的 `PresentationBundle` 冻结 `presentation.theme.*`、玩家样式、任务、控件和玩家列表模板。热重载后，新开局自动采用新主题，已经开始的远程比赛继续使用开局快照。

## 聊天与跨服转发

Core 和 World Worker 上的比赛聊天统一采用 `玩家名 <队名> » 消息` 格式，日常聊天为 `[标签] 玩家名 » 消息`，进出服提示和 Tab 显示为 `[标签] 玩家名`，样式由 `PlayerPresentation` 统一输出。持有 `cc.admin` 或 `cc.refuge` 权限的玩家可在公共聊天中使用颜色、加粗、下划线和十六进制颜色，跨服转发会原样保留这些格式。Worker 会按本局名单向每个客户端发送队伍颜色，观众同样可见，重连时自动补发完整队伍信息。

启用 Redis 后，Core 的公共聊天会写入同一命名空间的聊天流，由各台 Core 实例通过独立消费组投递给本服玩家与控制台。请确保每台 Core 配置稳定且唯一的 `redis.instance-id`，重复 ID 会导致共享消费进度和实例漏收消息；Redis 不可用时，本服聊天照常由 Paper/Folia 显示，仅暂停跨服转发。World Worker 只在本场内投递普通聊天，等待区禁止发言；`/teammsg`（`/tm`）始终只发送给本局同队选手，不进入公共跨服流。

## PlaceholderAPI

以下为 Core 注册的主要变量，可供支持 PlaceholderAPI 的计分板、Tab 和全息插件调用。使用时代入实际的 `[场地]`、`[游戏]` 和 `[名次]`；注意游戏配置名称与 PAPI 前缀分开管理。

### 选手与排行榜

| 变量 | 说明 |
| --- | --- |
| `%cc_player_points%` | 当前玩家正式总积分 |
| `%cc_player_rank%` | 当前玩家正式名次（未上榜返回 0） |
| `%cc_player_team_name%` | 彩色队伍名称 |
| `%cc_player_team_name_no_color%` | 纯文本队伍名称 |
| `%cc_player_team_color%` | 队伍颜色名 |
| `%cc_player_team_color_code%` | 队伍颜色代码 |
| `%cc_player_team_points%` | 所属队伍正式总积分 |
| `%cc_player_team_rank%` | 所属队伍正式名次 |
| `%leaderboard_player_[名次]%` | 指定名次的玩家 |
| `%leaderboard_team_[名次]%` | 指定名次的队伍 |

### 赛程与投票

| 变量 | 说明 |
| --- | --- |
| `%schedule_round_total%` | 当前赛事已进行的总轮数 |
| `%schedule_round_points%` | 下一轮积分倍率 |
| `%schedule_round_[游戏]%` | 指定游戏已进行的小轮数 |
| `%vote_can_vote_[配置名称]%` | 指定游戏当前是否可投 |
| `%vote_vote_nums_[配置名称]%` | 指定游戏当前票数 |
| `%vote_player_vote%` | 当前玩家的投票选择 |

### 通用场地变量

各游戏扩展提供统一的场地状态与计时变量：

```text
%<游戏前缀>_area_status_[场地]%
%<游戏前缀>_area_timer_[场地]%
```

可用前缀包括 `battlebox`、`parkourtag`、`tntrun`、`skywars`、`skyblockle`、`tgttos`、`lasershowdown`、`decarnival`、`parkourwarrior`、`hotycodydusky`、`bingo`、`buildmart`、`dodgebolt` 和 `acerace`，各游戏还会按玩法提供存活人数、队伍、对手、角色、击杀或检查点等专属变量。`riptide`、`frostbite` 和 `laserbox` 直接通过内置侧栏模板字段展示，不单设同名 PAPI 扩展。

把 `[场地]` 写成特殊标记 `[areaName]` 时，会自动匹配查看者当前正在参赛或旁观的运行实例，例如 `%acerace_area_timer_[areaName]%` 读取查看者所在实例的倒计时；如果填入真实地图名，则会查询对应地图，同图多副本中的参赛者会自动匹配自己的实例。

### 宾果专用变量

| 变量 | 说明 |
| --- | --- |
| `%bingo_current_time%` / `%bingo_current_time_[场地]%` | 当前或指定 Bingo 场地的剩余时间 |
| `%bingo_current_tasks_team%` / `%bingo_current_tasks_team_[场地]%` | 本队在当前或指定场地已完成的任务数 |
| `%bingo_area_rank_1_[场地]%` 至 `%bingo_area_rank_4_[场地]%` | 指定场地第 1 至 4 名队伍及其分数 |

宾果同样支持通用的 `%bingo_area_status_[场地]%` 和 `%bingo_area_timer_[场地]%`。

## 旁观与瞬移表现

比赛观战者在服务端保持真实 `GameMode.SPECTATOR`，客户端呈现冒险模式。观众可以看见所有选手（包括隐身选手）和其他观众，正常选手看不到旁观实体；同队显隐、距离裁剪和冲刺隐藏规则继续生效。目前只有烫手鳕鱼与跑酷追击启用分区定位栏。

同世界传送距离达到 3 格及以上时走 Blink-Cut 路径：先在原位移除追踪实体，落地后再按新位置、装备和朝向重建，消除跨墙拖影。定时复活的选手则先保持隐藏状态传送，落地装配完毕后再显身。两条路径均保留完整在线 Tab 资料，详细契约见 [旁观、实体显隐与 Tab 契约](../04-development/03-spectator-visibility-contract.md)。

## Tab 展示

| 变量 | 说明 |
| --- | --- |
| `%cc_tab_prefix%` | 赛事队伍标签或自由游玩游戏/状态标签 |
| `%cc_tab_name_color%` | 当前活动选手显示当局队色，大厅与非活动玩家显示白色 |
| `%cc_tab_suffix%` | 离场选手的状态后缀（待复活、已出局、已完成、等待中），自带前导空格，供 TAB 插件的 `tabsuffix` 使用；局内活动选手与外部观众返回空串，Worker 额外标注已出局速通者与等待中选手 |
| `%cc_tab_footer_status%` | 赛事队伍积分或自由游玩当前游戏与临时队信息 |

在 `papi parse --null` 或 Worker 等待区尚未归属比赛的玩家上下文中，以上四个变量均返回空字符串。`%cc_tab_suffix%` 仅用于 Tab 列表，不会显示在头顶名牌上。Core 与 Worker 共用这套展示规则，自由游玩的临时队伍与正式队伍数据分开处理，详见 [自由游玩数据与 PAPI](04-daily-mode.md#数据与-papi)。

在 Core 和 World Worker 上，每位玩家的 Tab 列表始终包含当前服务器的全部在线玩家，不会因为跨世界、分队、旁观、隐身效果或实体隐藏而被移出名单；只有玩家真正下线才会移除，重连后自动恢复头像、名称、延迟与排序。两服的 TAB 插件均关闭按世界过滤和固定槽位布局。注意原版 Java 客户端的 Tab 画面最多同时绘制 80 条记录，在线超过 80 人时可使用 `/minecraft:list` 查看完整名单。

## 侧栏记分板

Core 内置基于 FastBoard 的统一侧栏，按玩家上下文依次匹配：参赛或旁观游戏板 → 地图编辑板 → 自由游玩大厅板 → 管理员地图状态板（所在世界存在地图定义时显示） → 正式赛大厅板（投票与揭晓期间替换为 `boards.voting`）。远程 Bingo 的侧栏模板随开局清单下发并在 Worker 上由 `WorkerSidebar` 渲染。

`config/scoreboards.yml` 的默认模板全部使用原生 `{...}` 字段（最多渲染 15 行），23 个本地游戏分别由 `<Game>Sidebar` 按当前会话和查看者实时提供数据，默认展示无需依赖外部 PAPI 插件：

- **大厅字段**：`{lobby.round-total}`、`{lobby.round-max}`、`{lobby.round-weight}` 分别展示已赛轮数、总轮数和下轮倍率；`{lobby.player-points}`、`{lobby.player-rank}`、`{lobby.team-points}`、`{lobby.team-rank}` 按查看者计算，未上榜显示 `-`。
- **游戏字段**：各游戏共用 `{game.map}`、`{game.status}` 等基础字段；两项空岛游戏共用 `{skyisland.border-distance}`、`{skyisland.teams}` 和 `{skyisland.alive}`；龙蛋狂欢用 `{decarnival.team}` 与 `{decarnival.rival}` 显示双方进度，决赛队员始终优先看本队，其他查看者优先看左队。完整字段列表见默认模板 [scoreboards.yml](../../core/core-runtime/src/main/resources/scoreboards.yml)。

所有标题、行文、MiniMessage 语义色、游戏模板和地图覆盖均集中在 `config/scoreboards.yml`。`settings.papi-fallback` 默认开启，方便管理员在自定义模板中混用外部 PAPI 变量；即使关闭它，默认内置侧栏仍具备全部数据。修改后通过 `/cc admin reload --confirm` 原子重载，如果配置非法会继续保留上一份有效快照。
