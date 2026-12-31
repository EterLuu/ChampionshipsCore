# 展示资源与渲染契约

ChampionshipsCore 把业务事实和视觉展示彻底分开。玩法只提供状态和数值，YAML 资源决定文案和外观，渲染器按当前查看者生成最终组件。

一条铁律贯穿所有展示层：外观不能反过来决定业务资格。按钮可以换图标和文案，但不能靠图标反推点击行为；侧栏可以改排序和颜色，但不能另存计分状态；跨服对局在开局时冻结整份展示快照，重连和恢复全程复用同一份数据。

## 配置快照与加载校验

受管 YAML 配置文件以 `dont-edit-this.version: 2` 作为结构头，默认资源随模块打包，运行文件经 `PluginPaths` 定位。启动时由 `PluginLayoutMigrator` 检查可写路径，结构演进通过 `ConfigUpgrade` 按序执行增量升级，确保管理员已有自定义值原样保留。完整文件清单见 [配置参考](../03-operations/01-configuration-reference.md)。

| 加载入口 | 负责的配置 | 发布前校验机制 |
| --- | --- | --- |
| `MessageConfig` | `config/message.yml` 中的主题色板、游戏目录、领域文案与展示样式 | 用 `@ConfigSections` 声明消息分组，由 `ConfigurationFields` 校验重复路径、字段类型和可赋值性，整份通过后统一发布 |
| `GuiConfig` | `config/gui.yml` 中的窗口布局、共享按钮、状态样式与快捷栏 | 在内置默认上合并管理员覆盖，按渲染期的继承顺序预先校验 `use:` 引用、槽位、材质与说明列表 |
| `SidebarConfiguration` | `config/scoreboards.yml` 中的侧栏模板、刷新策略与原生字段 | 校验板面结构、15 行上限、原生字段和地图展示覆盖，运行期按查看者与当前会话取值 |
| `GameIntroductions` | `config/rules.yml` 中的赛前介绍、公告、节拍与投票配置 | 在主题色板就绪后校验四节纯文本、公告 `<accent>` 高亮、30 码点单行宽度、倒计时与投票参数 |

配置加载与热重载都先构造完整候选，全部校验通过后才原子替换，主配置打包为 `CoreConfigSnapshot` 统一发布。任何字段解析失败都完整保留旧快照，绝不让半套新配置生效。

加载器严格区分缺键、显式空值和类型错误：缺键继承默认，要清空说明列表写 `[]`，类型错误则直接指出配置路径。重载后新打开的窗口读取新快照，旧窗口上的点击仍须通过原所有者和上下文校验。

## 语义色板与防注入插值

1. **语义色板**：`ThemePalette` 内置九种语义色标签：`<primary>`、`<muted>`、`<subtle>`、`<highlight>`、`<accent>`、`<success>`、`<info>`、`<danger>`、`<special>`。色板、品牌渐变、游戏目录颜色和世界文字背景可以写具体色值，菜单、规则介绍和业务文案则统一引用语义色，方便整套主题联动换色。
2. **解析顺序与前缀**：`ThemeRenderer` 先注册标准标签与语义色，再解析 `<brand>`，最后解析前缀标签，因此前缀内部可以直接复用品牌和样式。系统内置 `<prefix:cc>`、`<prefix:admin>`、`<prefix:daily>`、`<prefix:team>`、`<prefix:spectator>`、`<prefix:event>` 和 `<prefix:studio>` 七个前缀，且自带间距。模板里打开 `<bold>` 后要在强调段结束处显式关闭，避免后续文字意外变粗。
3. **只解析受信任模板**：`RichMessageFormat` 只解析配置文件中的受信任模板，直接产出 Adventure `Component`。只有在对接旧字符串接口、历史资料或协议边界时，才经 `LegacyText` 转换。YAML 资源和生产 Java 代码严禁硬编码传统颜色码；日志文本、玩家名、聊天内容和铁砧输入绝对不能送进模板解析器。
4. **单次替换防注入**：插值统一走 `ComponentTemplates`（组件参数）或 `MessageTemplate`（字符串参数），在模板节点上执行**单次替换**。外部纯文本先用 `Component.text` 包装，已有组件直接传入以保留翻译参数、点击事件和悬停提示，严禁替换后对整段结果二次解析：

```java
var line = ComponentTemplates.render(
        "<prefix:team><primary>%player% <muted>%message%",
        Map.of("%player%", Component.text(playerName), "%message%", message));
```

这样即使 `playerName` 里混入了 MiniMessage 标签或 `%message%`，渲染结果也会原样显示字面字符，不会被注入样式或二次展开。同理，`GuiItemLore` 先识别原始模板中的独立行标记，再插入动态行并单次展开参数，防止队伍名里的 `%teams%` 凭空多插出说明行。

## 游戏展示目录与消息分区

`config/message.yml` 固定划分为 15 个顶层分区。新增文案前，先确认由谁读取、何时冻结以及参数来源：

| 归属范围 | 顶层键 | 使用边界 |
| --- | --- | --- |
| 结构头 | `dont-edit-this` | 仅记录 `ConfigUpgrade` 使用的结构版本 |
| 全局外观 | `palette`、`brand`、`prefixes` | 供主题解析器一次性构建色板与前缀 |
| 游戏资料 | `catalog` | 由 `GameDisplayCatalog` 覆盖全部 23 项游戏 |
| 共享样式 | `presentation` | 玩家身份、聊天格式、时长、世界文字与材料牌布局 |
| 服务器级 | `server`、`admin` | 区分普通玩家通知与管理员操作反馈 |
| 业务活动 | `event`、`team`、`daily`、`spectator` | 赛事、队伍、自由游玩与观战独立维护 |
| 编辑与玩法 | `studio`、`games` | 采点提示归 `studio.games.<PascalCase>`，局内文案归 `games.<PascalCase>`，公共文案归 `games.common` |
| 运行日志 | `logs` | 诊断日志及 `logs.games.<PascalCase>`，公共日志归 `logs.games.common` |

`catalog.games.<PascalCase>` 的键必须与 `GameTypeEnum.configurationName()` 一致。加载时会校验 `name` 与 `english-name` 非空、`material` 为有效材质、`color` 为语义色（也接受 `#RRGGBB` 覆盖），以及 `category` 和 `summary` 合法；单个覆盖字段缺失时自动回退内置默认。`MessageConfig.gameCatalog()` 发布整份目录，`MessageConfig.gameDisplay(game)` 供游戏枚举、菜单和展示适配器统一读取。地图注册名、命令别名和模板目录名各有独立解析入口，不要混用展示名称。

### 消息键命名与迁移

- **语义命名**：消息键按“领域、场景、结果”分层，除规范游戏名外全部使用小写连字符（例如 `studio.session.start-failure.unpublished`、`games.common.start-validation.team-busy`）。路径段不允许以数字或流水号结尾，也不要用 Java 类名或方法名当键名。即使两处当前文案相同，只要业务语义不同也应独立建键，方便运营分别调整。
- **占位符与安全边界**：命令帮助用 `description` 写简介、用 `usage` 写语法。文案占位符一律使用 `%player%`、`%arg1%`（从 1 开始）这类命名占位符，不用 MessageFormat 位置参数。`MessageConfig.codeText` 读取完整路径，`logText` 限定只读 `logs.*`。面向玩家的提示绝不能泄露异常堆栈、访问密钥或服务器内部路径。
- **同步迁移与测试**：重命名或调整消息键时，同步更新代码声明、动态路径拼接、默认资源与测试，并在配置升级步骤中说明旧值去向。改动后跑通 `LanguageResourcesTest`（校验叶键与 Java 引用，动态键需枚举全部取值）和 `PresentationUnificationGuardTest`（校验目录、结构头、语义键、主题与模板契约）。

## 声明式菜单

`MenuId` 声明菜单的配置路径、分页能力和物品族，`MenuLayout` 把有效配置算成窗口尺寸、内容槽、边框、固定按钮和空态位置，`GuiMenu` 负责把背包视图与点击路由绑定起来。所有窗口必须保存渲染当时的布局和业务目标快照，禁止靠物品标题、图标材质、显示名或枚举序号去反推玩家点击了哪一项。

### 按钮继承与槽位布局

按钮属性按“默认物品、共享 `buttons.*`、适用的 `teams.buttons.*`、当前窗口局部字段”四层叠加，每一层的 `states.*` 只覆盖本层显式声明的字段。窗口用 `use:` 引用公共按钮，缺失引用在配置加载阶段就会报错，不会拖到运行期才暴露：

```yaml
buttons:
  daily-record:
    title: "<primary>%name%"
items:
  map: {use: daily-record, lore: ["%records%"]}
```

槽位写成紧凑数组 `[0, 1, 2]` 并按顺序遍历。分页先扣除固定控件槽位，避免空态图标遮挡翻页或返回按钮。需要居中排布的菜单可以在 `layout.content` 中按元素数量映射槽位（例如 `"2": [21, 23]`，键名等于该页元素数），由 `MenuLayout.pageSlots` 计算尾页位置，若发生冲突自动回退完整可用槽位。每次刷新窗口都要重新夹取页码、清空旧目标并重建槽位映射，已隐藏按钮不能继续响应点击。

### 大厅、组队与排行榜菜单

个人战绩和排行榜的详情窗口标题分别读取 `daily.menus.statistics-screen.items.game.states.detail.title`（`%game%`）和 `daily.menus.leaderboard-screen.items.category.states.detail.title`（`%board%`）。名称取自游戏目录，和入口卡片一致。地图工作室的协作确认框与提示文案位于 `message.yml` 的 `studio.visit`，其中 `%map%` 按纯文本插入。

| 菜单消费者 | 从游戏目录取得 | 菜单自身的局部职责 |
| --- | --- | --- |
| `DailyGameMenu` | 图标、名称、分类与简介 | 按队列状态套用 `buttons.daily-game-card` 的 `available`、`waiting`、`selected`、`selected-waiting` |
| `VoteMenu` | 同一份游戏资料 | 按票数与占比套用 `buttons.voting-game-card` 的 `available`、`selected`、`leading` |
| `DailyRecordItem` | 游戏图标与名称颜色 | 结合 `buttons.daily-record` 与逐游戏状态；地图卡保留地图名，数值取自统计服务 |
| `SpectateMenu` | 场地默认图标与颜色 | 允许通过 `spectator.styles.games.<PascalCase>` 局部覆盖，场地阶段与目标独立读取 |
| `GameStudioHubGui` | 已登记游戏的名称与图标 | 编辑占用、地图列表与校验结果取自地图工作室 |

日常选游与正式投票卡片按路径自动继承共享按钮，在 `daily.menus.game-selection-screen.items.games.<PascalCase>` 或 `voting.menus.ballot.items.games.<PascalCase>` 下只写差异项即可，分类和简介作为受信任组件插入。日常战绩卡片用 `buttons.daily-record.states.<PascalCase>` 做逐游戏覆盖；`FourArena` 仅在 `map-editor.games` 下表示共享四区布局。

`DailyMenuPage` 和队伍列表按窗口实际容量分页。成员操作界面会锁定选中的 UUID 和原队伍对象，点击前复核权限、当前连接和目标状态。异步写库完成后回到实体线程，再核对最新请求与当前打开的背包：过期界面只丢弃 UI 反馈，绝不反手撤销已经受理的数据库写入，见 [队伍与身份](08-data-and-delivery.md#队伍与身份)。

### 玩家列表与观战菜单

Core 与 Worker 共用 `PlayerListPresentation`、`PlayerListMenu` 和 `InventoryMenuLayout` 展示队友与观战名单。翻页时重新读取最新名单，点击时复核目标资格，关闭窗口后核对原连接、原会话、角色与窗口归属，防止旧局窗口把点击转交给新局。实际场地切换与传送统一交由 `SpectatorManager` 或 Worker 会话执行，见 [旁观、实体显隐与 Tab 契约](03-spectator-visibility-contract.md)。

观战传送菜单首行提供全部、比赛中、离场选手、观战者四个分类，默认选择比赛中。每次切换分类都回到第一页，先按状态分组，同一状态内先列队友，再按队名和玩家名排列。默认每页 36 人。点击头像会复核 UUID、身份和分区，若目标已变化，只刷新当前名单。宾果队友传送沿用原布局。

观战菜单会先按本局主题渲染身份前缀，再拼接纯文本玩家名。头颅使用在线玩家的皮肤资料。Folia 上跨区域查看时，先在目标玩家的实体线程读取资料，回到查看者的实体线程后再核对窗口和槽位。跟随玩家时，侧栏照常切换，动作栏不显示跟随对象的名字。

分区选择菜单按本轮分配统计队伍、总人数和在场人数，以当前玩法资格判断是否在场。同队分在不同区域时分别列出。在场人数多的队伍优先，同队内在场选手排在前面。最多两队且每队不超过三人时，名字后补充离场状态。每区最多展开 4 队，只有 1 到 2 队时每队最多显示两行名字，超过 2 队时每队显示一行。折叠部分标注剩余人数和队数。文案位于 `gui.yml` 的 `spectator.menus.sub-arena-selector.items.destination.roster`。

观众显示按钮优先使用 `spectator.hotbar.audience.slot`（从 0 起算，默认 3）。Core 在进入观战时避开当前场地工具和身份控件，Worker 避开卡片、指南针、速度和退出控件。离开时按进入时保存的槽位还原物品。按钮只有两档。显示（默认）使用玻璃，其他观众始终以弱化效果呈现。隐藏使用灰色染料。玩家偏好保存在本服 PDC 的 `championshipscore:spectator_view`，不随场次重置。旧值 `DIM` 与 `FULL` 均按 `VISIBLE` 读取，`HIDDEN` 保持隐藏。

两款世界游戏复用 Core 的 `spectator.hotbar.leave` 物品模板和首选槽位（默认从 0 起算的 5）。若该槽位已被 Worker 的卡片、传送或速度控件占用，Core 在冻结清单时另选空位。Worker 最后分配观众显示按钮。新版 Worker 读取第 1 版和无版本的旧快捷栏清单时，会保留原控件并补上默认退出按钮。

共享默认文案在 [spectator-view.yml](../../shared/common/src/main/resources/presentation/spectator-view.yml)。管理员可以在 `gui.yml` 的 `spectator.view` 下按同名路径覆盖。角色名称和分类名称是纯文本，按钮、提示和侧栏行使用主题模板。侧栏的本人身份行优先复用分隔行，离场选手保留原队名。查看另一支队伍时，只有关注目标和数据区随之改变。保留原有的 `{viewer.status}` 与积分排行、页脚，侧栏最多显示 15 行。

### 地图编辑与铁砧输入

地图工作室入口在 `map-editor.menus.studio-hub`，四页检查器由 `step-list` 渲染，指南针和画笔外观由 `prepare-toolbar.items` 定义。编辑窗口绑定原草稿对象和配置快照，草稿一旦被替换，复制、删除和文本输入请求都必须重新发起。

文本输入由 `AnvilInputMenu` 管理容器、占位物品与回调，业务校验交由 `AnvilInputGui`。铁砧协议固定输入格 0 和结果格 2，输入物品名保留真实预填值，提示与说明来自 `buttons.editor-input`。校验前后和窗口关闭后都会核对连接、权限和原草稿目标；按 Esc 返回上级菜单延后到下一实体 tick 执行，如果期间已经打开新窗口就取消返回。断线重连、调度拒绝、草稿释放和插件卸载时，都必须清理占位物并作废未执行回调。

### 投票刷新与发包预算

正式赛投票面临 64 人同时改票的峰值，不能每次点击都全服重建背包。`VoteManager.requestBallotRefresh` 把同一 tick 内的多次投票变动合并成一次刷新并绑定投票代次，`VoteMenu` 只重绘当前仍由原持有人打开的窗口。换代、停止、封盘和揭晓都会过滤过期任务。客户端侧按窗口 ID 和 `window.revision` 去重。

投票菜单、侧栏和占位符共享 `VoteManager` 的实时计票与封盘状态。封盘期间一致隐藏候选票数、占比、进度条和领先标记，揭晓只读取截止快照，防止缓存泄票。

## 文本提示、音效、观战焦点与侧栏

- **观战焦点与快捷栏**：每个本地会话持有一个 `SpectatorFocusResolver`，优先沿用查看者本轮的有效选择；淘汰选手默认聚焦本队，外部观众按所在分区、工位或 12 格内选手自动聚焦。焦点只决定侧栏展示谁的数据，不改变查看者资格，观战提示让位于当前显示的玩法状态（仅队伍得分和至少 15 分的个人得分触发关注提示）。`spectator.hotbar` 槽位 2 供外部观众切分区或出局选手跟随队友；槽位 4 在霜冻纷争和匹配赛建中复用本局虚拟地图通道，按查看者刷新标记（霜冻纷争轮切各队与总览，匹配赛建左键切基地与资源中心、右键开地点列表），退场时清除投影和通道记录。Bingo 两端都按当前查看的队卡高亮排名与任务数。
- **ActionBar、Toast 与音效节流**：持续状态走 `CoreMessages.sendActionBar` 或 `ChampionshipPlayer.sendActionBar`，短提示走 `CoreMessages.pushToast`。`ActionBarCompositor` 在最近 1.5 秒内有持续状态时并排拼接短提示，短提示默认保留 2.2 秒；同类得分在 1 秒内累加（正式赛同时展示加权分和原始分），离线或换场时清理对应 UUID 状态。`SoundCueProfile` 在 250 毫秒内只允许更高优先级打断（击杀、队伍或 60 分以上奖励、10 分以上个人奖励、微量奖励），微量提示间隔 800 毫秒，被抑制的尝试不延长间隔。公共场地音效走 `GameAudience.arenaSound`，观众音量为参赛者的 55%；玩法专属音走 `GameAudience.participantSound` 且只发给仍在局内的选手（逐人播放时调用方须自行核对 `isGameplayParticipant`）。Worker 上的 Bingo 完成与成线共用一次投递，成线只播成线音，进入结算后只发文字。
- **身份样式与侧栏**：`presentation.player` 统一配置 `prefix`、`game-label`、`inactive-name-color`、`identity`、`chat` 与 `daily-chat`。`%player%` 带参赛身份色，`%player_name%` 为纯姓名，中性通知走 `server.player-identity`。时长格式化统一用 `DurationText`，超过 60 秒才转为分秒。`CoreSidebarManager` 为每位查看者构建 `SidebarContribution`，经 `ArenaSlot` 委托当前 `MatchSession` 再交给 `<Game>Sidebar` 填原生 `{...}` 字段。内置模板上限 15 行，大厅读 `{lobby.*}`，自定义模板可通过 `settings.papi-fallback` 接入外部变量，但新增原生字段不会自动注册成 PAPI 扩展。
- **离场标签与地图状态板**：离场选手的文字由 `SidelineLabels` 读取 `spectator.sideline.*` 并套用 `spectator.status-tag`，侧栏通过 `{viewer.status}` 定位（内置模板统一接在场地状态行，在场选手为空），Tab 后缀取 `spectator.tab-status`，传送菜单取 `spectator.sideline-badge`。外部观众使用 `game.role-spectator`、`spectator.viewer-badge` 以及 Core 随清单冻结的 `sidebar.viewer-status`。地图状态与编辑面板由 `MapSidebarPresentation` 读取 `presentation.map-status`、`presentation.map-edit` 和发布提示渲染。远程 Bingo 的共享侧栏字段经 `SidebarConfiguration.bingoWorkerFields()` 导出，由 `WorkerSidebar` 结合本局数据渲染。

## 世界文字与玩法道具

`WorldTextStyles` 从 `presentation.world-text` 读取悬浮文字样式，按“运行 profile、内置 profile、运行 defaults、内置 defaults”的顺序逐字段回退。`TextDisplayStyle` 校验朝向、对齐、行宽、阴影、背景、透明度和光照：背景支持 `native` 或 `#AARRGGBB`，两种光照同时为 `-1` 表示环境光，否则须落在 `0` 至 `15`。样式层绝不改动实体位置、剔除边界、查看权限、所有者和回收时机。

| 展示对象 | 渲染入口与所有权边界 |
| --- | --- |
| 竞速名牌、激流教学、合成盛宴工作站与看板、人机验证提示 | 场地在创建或既有更新入口套用对应 profile，保留原距离、冲刺和观战显隐策略，翻译内容保留为组件 |
| BuildMart 材料牌 | `MaterialDisplayFormat` 读取 `presentation.material-display` 的 `columns`、`style`、`entry`、`separator`，按正整数列数换行，`%material%` 插入原版翻译组件，`%count%` 取机制统计 |
| 场地拾取物 | `GamePickup` 统一静止或旋转展示，资格、奖励、冷却与回收归场地所有，持有说明由 `games.common.game-pickup.held-name` 组合 |
| 霜冻决斗道具 | `FrostbiteItemPresentation` 读取 `games.FrostbiteShowdown` 的名称、描述与说明，完整保留材质、PDC、不可破坏属性和独立 UUID |
| 激光菜单与装备 | `LaserGunMenu` 按实际槽位分页渲染 `laser.menus.gun-selection`，`LaserEquipmentItems` 读取 `laser.equipment` 和 `buttons.laser-gun`；菜单外观可覆盖，枪械材质须通过校验，子弹与近战剑材质固定在 `LaserGunItems`，异步回调绑定本轮、角色与当前生命 |

### 追踪实体与资料分离

模式投影、实体可见性和 Tab 名单在协议层互相独立。Blink-Cut 瞬移只重建客户端追踪实体，不移除也不改动 Tab 在线资料与皮肤签名。复活时在目的地应用装备，显身后再施加限时发光。隐身状态位按查看者单独计算，绝不修改选手自身的药水或状态，见 [旁观、实体显隐与 Tab 契约](03-spectator-visibility-contract.md)。

## 跨服任务与卡片资源

Core 的 `BingoManifestFactory` 和 `MineHuntManifestFactory` 在创建远程对局时，把本局所需的全部文案、侧栏和菜单模板冻结成通用展示模型 `WorldMatchPresentation`（位于 `protocol.model`）。`PresentationBundle` 对按键排序、带长度前缀的 UTF-8 数据计算 SHA-256 摘要随清单下发，Worker 接收时先验摘要再解析，对局期间不读 Core 磁盘文件。速通猎人由 Core 的 `DailyMineHuntMenu` 展示 `games.MineHunt.factions` 阵营选择界面，并按玩家、连接和偏好窗口处理点击，开赛后 Worker 只消费冻结的名册与文本。

跨服清单除基础主题和玩法文案外，还必须携带 7 项离场与观战成品字段：`tab.waiting-status`、`tab.eliminated-status`、`sidebar.waiting-status`、`sidebar.eliminated-status`、`spectator.waiting-badge`、`spectator.eliminated-badge` 和 `spectator.viewer-badge`。缺少必填字段或模板校验失败时，Worker 在准入阶段直接拒绝准备。升级跨服展示字段前，先排空旧局和待重放消息，再由新 Core 生成清单。

| 冻结内容 | Worker 侧消费方式 |
| --- | --- |
| `presentation.theme.*`、`presentation.player.*` | 经 `ThemePalette.from` 还原色板、品牌和前缀，按本局会话渲染身份、聊天与计时；跨服整行 `renderedJson` 保留发送端原始组件 |
| 任务名称、说明与胜利条件 | `BingoRuleText` 在 Core 侧按模式生成提示；清单中的每个 Bingo 任务携带 `display.text-version=1`、名称、说明行数与各行文本，由 `WorkerTaskDisplay` 一次解析后供地图、菜单和完成消息共用 |
| `gui.card.*`、`gui.card-task.*` | `BingoCardMenuConfig` 冻结布局和任务状态，`BingoCardMenu` 按 `CardSize`（3、4、5 阶）选布局，隐藏与锁定格严禁泄露题面 |
| `spectator.view.*` | Core 冻结身份名称、显示偏好按钮、分类和侧栏模板，以及按钮首选槽位。旧清单沿用原侧栏，其余缺项由共享资源补齐 |
| `gui.spectator-controls.*` | `SpectatorControlsPresentation` 第 2 版冻结卡片槽位、传送、速度和退出按钮（0 至 8 槽位互异），并保留运行时速度参数 |
| 队友与观战玩家列表 | 冻结标题、布局、按钮和说明；实时名单与操作资格由 Worker 本局 registry 提供，并在目标实体线程复核 |

Core 的 `MessageService` 从 `MessageConfig` 读取文案与说明列表，Worker 只消费清单中的冻结模板，配置与回归核对见 [Bingo 语言与配置迁移](10-bingo-development.md#语言与配置迁移)。

## 认证消息与展示验证

AuthBridge 与 AuthProxy 各自读取自己 `config.yml` 里的 `messages` 分区，共用 `BanPresentation` 和内置主题，不依赖比赛快照。封禁展示由 `ban-presentation` 控制默认原因、未知到期文案、日期格式和时区（`expiry-format: raw` 保留原值，`expiry-zone: system` 使用系统时区），原因与到期时间同样只做单次插值替换。

修改展示资源或渲染逻辑后，按下面四项核对：

1. 验证默认资源、局部覆盖、显式空值 `[]`、非法类型，以及删掉覆盖后能否正确回退。
2. 构造带 MiniMessage 标签和 `%...%` 占位符的玩家名、队名或聊天文本，确认单次插值不被二次展开。
3. 菜单改动实际演练翻页、关闭、重开并触发迟到异步回调，确认旧窗口不会污染新窗口。
4. 跨服展示改动同时在 Core 和 Worker 上验证新局准入、重连恢复、快照复用和缺项拒绝路径，把 JUnit 单测结论与原生服务端验收分开记录。
