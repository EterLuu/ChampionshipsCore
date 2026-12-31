# 积分、观战与展示

本页说明 ChampionshipsCore 的正式赛投票池、积分加权、主题色板、跨服聊天、PlaceholderAPI 变量、旁观与 Tab 展示，以及内置侧栏记分板。这些设置只控制界面和信息呈现，不会改变玩家的真实参赛角色或资格。

## 投票与计分

正式赛的投票池和 `config/games.yml` 里的全局开关 `games.<PascalCase>.enabled` 分开管理。全局关闭的游戏不会出现在选票里，但修改投票池也不会改写 `games.yml`，更不会影响自由游玩、手动试赛或管理员明确执行的 `/cc event start`。速通猎人和三项决赛不参与投票。

- **导入与同步**：执行 `/cc event teams import <链接或令牌> --confirm` 或 `/cc event sync` 时，插件会用 cc-web 返回的本届计分项目重设投票池，并记下固定放在最后的决赛项目。菜单里的游戏顺序按导入或管理员设置的顺序排列，实际哪轮打哪个游戏由投票决定。
- **随时调整与同步**：管理员可以用 `/cc admin vote pool` 的 `set`、`add`、`remove`、`sync` 和 `all` 随时增删候选，详见 [投票池](../03-reference/01-commands.md#投票池)。保存后会立刻刷新正打开的投票菜单，并作废被移出项目的选票（已经结束的揭晓结果不受影响）。投票池存入数据库，并通过 Redis 同步到共用数据库的其他 Core 实例。如果数据库里还没有投票池记录，系统优先采用未归档赛事的游戏列表，否则开放全部已启用的计分项目；管理员执行过 `/cc admin vote pool all` 后，即使有活动赛事也会保持全开，直到再次修改、导入或同步。
- **投票倒计时与封盘**：投票默认持续 90 秒，最后 15 秒进入封盘阶段（配置在 `config/rules.yml` 的 `voting` 段）。封盘期间选手依然可以改票，也能看到总参与人数和自己当前的选择，但各项目的票数会隐藏成问号。已经打过的项目和缺少合格容量发布图的项目仍会显示在菜单里，但无法点击投票。投票结束后延迟 50 tick 公布结果，平票时在并列第一的项目中随机抽选。同一赛事里有真人队伍参赛时，正式 Bot 会自动弃票。

计分和观战限制遵循三条规则：

- **成绩归属**：正式赛按计分登记累计总分，每场结束先确认积分预写日志落盘，再异步写入数据库并刷新榜单。手动局只做局内展示，自由游玩写入独立战绩，自动化测试单独隔离，三项决赛只裁定冠军，详见 [正式积分与撤销](../04-development/08-data-and-delivery.md#正式积分与撤销)。
- **轮次加权**：开启 `config.yml` 的 `weighted-score.enabled` 后，总榜会启用游戏归一化权重。轮次倍率优先取已导入赛事的配置，否则使用 `weighted-score.round-multipliers`，按实际开赛的轮次序号取用，超出列表长度的轮次倍率为 0。执行 `/cc rank info` 查看各游戏动态权重，`/cc rank playerboard` 查看个人前 10，`/cc rank` 或 `%cc_player_rank%` 查看自己的名次。
- **严格观战规则**：正式赛大厅开启 `strict-spectator-rule` 后，已加入队伍的参赛选手（不具备 `cc.admin` 或 `cc.refuge` 权限）正在参赛时不能切去观战，且在完成 6 轮之前也不能观看其他普通比赛，只有决赛不受限。自由游玩大厅始终跳过这条限制。

## 主题色板与共享展示

`config/message.yml` 用 `palette` 和 `prefixes` 统一管理九种语义色、品牌渐变 `<brand>` 以及 `<prefix:cc>` 等场景前缀；`catalog.games.<PascalCase>` 为大厅、投票、战绩、观战和地图工作室提供统一的游戏名、图标与配色；`config/gui.yml` 用 `use` 复用 `buttons` 里的公共按钮。消息里的 `%...%` 参数只做单次替换，外部玩家输入按纯文本处理，防止格式注入。

远程宾果开局时，Core 会把当前的主题配色、玩家样式、任务文案、控件和玩家列表模板打成一份快照发给 Worker。开局后热重载配置，新开局会采用新样式，进行中的远程比赛继续沿用开局快照。

## 聊天与跨服转发

Core 和 World Worker 的比赛聊天统一使用 `玩家名 <队名> » 消息`，日常聊天为 `[标签] 玩家名 » 消息`，进出服提示和 Tab 显示为 `[标签] 玩家名`。拥有 `cc.admin` 或 `cc.refuge` 权限的玩家可以在公共聊天中使用颜色、加粗、下划线和十六进制颜色，跨服转发时会原样保留。Worker 会向每个客户端同步本局的队伍颜色，观众也能看到，重连后自动补发。

启用 Redis 后，Core 的公共聊天会写入同一个命名空间的聊天流，每台 Core 用独立消费组投递给本服玩家和控制台。多台 Core 并行时，必须保证各自 `redis.instance-id` 稳定且互不重复，否则会共用消费进度导致部分实例漏收消息。Redis 断开时，本服聊天照常显示，只暂停跨服转发。World Worker 只在当前比赛场内投递普通聊天，等待区禁止发言；队内聊天 `/teammsg`（`/tm`）始终只发给本局队友，不走公共跨服流。

## PlaceholderAPI

下面是 Core 注册的主要 PlaceholderAPI 变量，可供外部计分板、Tab 和全息插件读取。使用时把 `[场地]`、`[游戏]`、`[配置名称]` 和 `[名次]` 换成实际值。

### 选手与排行榜

| 变量 | 说明 |
| --- | --- |
| `%cc_player_points%` | 当前玩家的正式总积分 |
| `%cc_player_rank%` | 当前玩家的正式名次，未上榜返回 `-` |
| `%cc_player_team_name%` | 带颜色的队伍名称，无队返回观战标签 |
| `%cc_player_team_name_no_color%` | 纯文本队伍名称，无队返回观战标签 |
| `%cc_player_team_color%` | 队伍颜色名 |
| `%cc_player_team_color_code%` | 队伍颜色代码 |
| `%cc_player_team_points%` | 所属队伍的正式总积分，日常大厅返回 `0` |
| `%cc_player_team_rank%` | 所属队伍的正式名次，未上榜或日常大厅返回 `-` |
| `%leaderboard_player_[名次]%` | 个人总榜指定名次的玩家 |
| `%leaderboard_team_[名次]%` | 队伍总榜指定名次的队伍 |

### 赛程与投票

| 变量 | 说明 |
| --- | --- |
| `%schedule_round_total%` | 当前赛事已完成的计分总轮数 |
| `%schedule_round_points%` | 下一轮的积分倍率 |
| `%schedule_round_[游戏]%` | 指定游戏已进行的小轮数 |
| `%vote_can_vote_[配置名称]%` | 指定游戏当前是否可投 |
| `%vote_vote_nums_[配置名称]%` | 指定游戏当前票数 |
| `%vote_player_vote%` | 当前玩家的投票选择 |

### 通用场地变量

已注册独立扩展的 15 个游戏提供统一的场地状态与计时变量：

```text
%<游戏前缀>_area_status_[场地]%
%<游戏前缀>_area_timer_[场地]%
```

可用前缀为 `acerace`、`battlebox`、`bingo`、`buildmart`、`craftingfeast`、`decarnival`、`dodgebolt`、`hotycodydusky`、`lasershowdown`、`parkourtag`、`parkourwarrior`、`skyblockle`、`skywars`、`tgttos` 和 `tntrun`。各游戏还会按玩法提供存活人数、对手、角色、击杀、检查点或餐厅进度等专属变量。

其余 8 个游戏（`riptide`、`frostbite-showdown`、`frosthunter`、`frostbite-conquest`、`laserbox`、`iamnotarobot`、`sulfursoccer` 和 `minehunt`）直接通过内置侧栏模板展示状态，不单独注册游戏级 PAPI 扩展。

把 `[场地]` 写成 `[areaName]` 时，会自动匹配查看者当前参赛或观战的运行实例，例如 `%acerace_area_timer_[areaName]%`。填写具体地图名时则查询该地图，同图多副本里的参赛者会自动定位到自己所在的副本。

### 宾果专用变量

| 变量 | 说明 |
| --- | --- |
| `%bingo_current_time%` / `%bingo_current_time_[场地]%` | 当前或指定宾果场地的剩余时间 |
| `%bingo_current_tasks_team%` / `%bingo_current_tasks_team_[场地]%` | 本队在当前或指定场地已完成的任务数 |
| `%bingo_area_rank_1_[场地]%` 至 `%bingo_area_rank_4_[场地]%` | 指定场地第 1 至 4 名队伍及分数 |

宾果同样支持通用的 `%bingo_area_status_[场地]%` 和 `%bingo_area_timer_[场地]%`。

## 旁观与瞬移表现

比赛观众在服务端保持真实的旁观模式，客户端呈现为冒险模式。观众看得到所有选手（包括隐身选手），其他观众默认以半透明模型和灰色名牌显示。点击快捷栏的玻璃即可隐藏其他观众，再点击灰色染料恢复弱化显示。小于 2 格或超过 32 格时隐藏其他观众，超过 16 格时隐藏名牌，正常选手看不到观众。局内的同队显隐、近距隐藏和冲刺隐藏规则不受影响。目前只有烫手鳕鱼和跑酷追击启用了分区定位栏。

指南针默认列出比赛中的选手，可切换到全部、离场选手或观战者。玩家头颅的说明列出状态、所属队伍和已分配的比赛分区。侧栏单独标明本人身份与原队伍，关注的队伍可以随观看位置变化。

同世界内传送距离达到 3 格及以上时，系统会走 Blink-Cut 流程：先在原位移除被追踪实体，落地后再按新位置、装备和朝向重建，避免客户端画出穿墙拖影。定时复活的选手先在隐藏状态下完成传送和发装，再恢复显身。两种路径都不会影响 Tab 名单，完整契约见 [旁观、实体显隐与 Tab 契约](../04-development/03-spectator-visibility-contract.md)。

## Tab 展示

| 变量 | 说明 |
| --- | --- |
| `%cc_tab_prefix%` | 外部观众统一显示 `[观战]`，选手显示正式赛队伍或自由游玩的游戏标签 |
| `%cc_tab_name_color%` | 活动选手显示当局队色，观众与离场选手按身份显示灰色，大厅玩家显示白色 |
| `%cc_tab_suffix%` | 离场选手的状态后缀（待复活、已出局、已完成、等待中），自带前导空格，供 TAB 插件的 `tabsuffix` 使用；局内活动选手和外部观众返回空字符串，Worker 另会标注已出局速通者与等待中选手 |
| `%cc_tab_footer_status%` | 正式赛队伍积分，或自由游玩当前游戏与临时队伍信息 |

在 `papi parse --null` 或 Worker 等待区尚未归属比赛的玩家上下文中，以上四个变量都返回空字符串。`%cc_tab_suffix%` 只用于 Tab 列表，不会挂到头顶名牌上。Core 和 Worker 共用这套展示规则，自由游玩的临时队伍与正式队伍严格分开，详见 [自由游玩数据与 PAPI](04-daily-mode.md#数据与-papi)。

比赛内按比赛中、待复活、已出局或已完成、等待中、外部观众的顺序排列。离场选手保留原队信息。返回大厅后恢复进场前的排序值。

在 Core 和 World Worker 上，每个人的 Tab 列表始终包含当前服务器的全部在线玩家，不会因为跨世界、分队、旁观、隐身效果或实体隐藏而被移走。只有玩家真正下线才会移除，重连后自动恢复头像、名称、延迟与排序。两台服务器的 TAB 插件都要关闭按世界过滤和固定槽位布局。原版 Java 客户端一次最多绘制 80 条 Tab 记录，超过 80 人时可以用 `/minecraft:list` 查看完整在线名单。

## 侧栏记分板

Core 内置基于 `FastBoard` 的统一侧栏，按玩家所处场景依次匹配：

1. 参赛或观战中的游戏侧栏
2. 地图工作室编辑侧栏
3. 自由游玩大厅侧栏
4. 管理员地图状态侧栏（当前所在世界存在地图定义时显示）
5. 正式赛大厅侧栏（投票和揭晓期间切换为 `boards.voting`）

远程宾果的侧栏模板随开局清单一起发给 Worker，在 Worker 上渲染。

`config/scoreboards.yml` 的默认模板全部使用原生 `{...}` 字段，最多渲染 15 行，23 个游戏都自带实时数据源，默认展示不依赖外部 PAPI 插件：

- **大厅字段**：`{lobby.round-total}`、`{lobby.round-max}`、`{lobby.round-weight}` 显示已赛轮数、总轮数和下轮倍率；`{lobby.player-points}`、`{lobby.player-rank}`、`{lobby.team-points}`、`{lobby.team-rank}` 按查看者计算，未上榜显示 `-`。
- **游戏字段**：各游戏共用 `{game.map}`、`{game.status}` 等基础字段；两项空岛游戏共用 `{skyisland.border-distance}`、`{skyisland.teams}` 和 `{skyisland.alive}`；龙蛋狂欢用 `{decarnival.team}` 与 `{decarnival.rival}` 显示双方进度，决赛队员优先看本队，其他查看者优先看左队。完整字段见默认模板 [scoreboards.yml](../../core/core-runtime/src/main/resources/scoreboards.yml)。

所有标题、行文、语义色、游戏模板和单图覆盖都集中在 `config/scoreboards.yml`。`settings.papi-fallback` 默认开启，方便管理员在自定义模板里混用其他插件的 PAPI 变量；关闭它也不会影响默认内置侧栏。修改后用 `/cc admin reload --confirm` 重载，配置有误时会保留上一份有效快照。
