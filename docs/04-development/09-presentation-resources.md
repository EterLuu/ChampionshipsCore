# 配置快照、MiniMessage、声明式 GUI 与展示资源

## 配置快照与版本

运行文件统一使用 `dont-edit-this.version`。资源从所属模块打包，运行路径由 `PluginPaths` 提供。

| 运行文件 | 版本 | 主要内容 |
| --- | --- | --- |
| `config.yml` | 2 | 模式、连接和世界策略 |
| `config/games.yml` | 2 | 21 项游戏开关、地图池、榜单、日常、玩法和计分 |
| `config/message.yml` | 2 | 消息、日志与机制提示 |
| `config/gui.yml` | 2 | 窗口布局、控件和状态 |
| `config/scoreboards.yml` | 2 | 侧栏模板与刷新间隔 |
| `config/rules.yml` | 2 | 21 项游戏介绍、赛程和计分简报 |
| `games/riptiderush/introduction.yml` | 2 | 教学参数，内置资源为 `core/core-games/src/main/resources/riptiderush/introduction.yml` |

`MessageConfig` 用 `@ConfigSections` 声明各 `*Messages` 字段组，`ConfigurationFields` 统一校验路径与类型。拒绝重复路径、分组实例字段和 final 配置字段。分组不独立读盘或重载。主配置先构造 `CoreConfigSnapshot`，校验成功再发布。保留运营自定义值，区分缺键、空串和空列表。`MessageConfig.codeText` 按完整领域路径取值，`MessageConfig.logText` 读取 `logs` 下的运维日志。动态参数只替换一次。

## 游戏展示目录与消息分区

`config/message.yml` 的 `catalog.games.<PascalCase>` 是 21 项游戏的展示目录。键取自 `GameTypeEnum.configurationName()`。每项含中文名 `name`、英文名 `english-name`、物品材质 `material`、十六进制色 `color`、分类 `category` 与单行简介 `summary`。例如 `catalog.games.CraftingFeast.material` 默认为 `SMOKER`。运行文件可只改一个字段，其余字段继承内置资源。名称须非空，材质须为有效物品，颜色格式为 `#RRGGBB`，分类与简介均为文本。整份配置通过校验后，`MessageConfig.gameCatalog()` 与 `gameDisplay(game)` 才返回新快照。枚举显示名每次读取当前快照。日常游戏、赛事投票、战绩、排行榜、旁观场地和地图工作室共用这份目录。改动图标或主题色后，重新打开窗口即可查看重载后的效果。

共享样式和时长归 `presentation`。服务器、管理、赛事、队伍、日常、观战与地图工坊分别使用 `server`、`admin`、`event`、`team`、`daily`、`spectator` 与 `studio`。游戏编辑提示归 `studio.games.<PascalCase>`，局内文案归 `games.<PascalCase>`，共用文案归 `games.common`。消息只使用 MiniMessage 与 `%player%`、`%arg1%` 等百分号参数。侧栏回退模板在交给侧栏时转换为原生字段。Bingo 双语资源也使用从 1 开始的 `%argN%`，原有运行语言覆盖仍可读取。冻结时为协议 12 和共享卡片渲染器转换模板参数，保留既有清单约定。

### 消息键命名与迁移

按领域、场景和文案含义命名。除游戏登记名外，新键使用小写连字符。任何层级的键都不能以数字结尾，也不要用序数或字母代替流水号。不要把 Java 类名、方法名或构造参数顺序写进路径。地图未发布用 `studio.session.start-failure.unpublished`，队伍已参赛用 `games.common.start-validation.team-busy`，世界加载失败用 `logs.server.world.load-world.failed`。参数中的数字仍保留，例如 `%arg1%`。

命令的 `description` 写功能说明，`usage` 写完整命令语法。永久禁言、限时禁言与解除禁言各自使用 `admin.command` 下的 `mute`、`tempmute`、`unmute`。决赛控制说明按动作命名，例如 `event.finale.command.dodgebolt.pause-description`。共用语法由 `event.finale.command.area-control.usage` 与 `player-arg` 或 `team-arg` 拼接，参数片段保留前导空格。

本次保留版本号 2。上线前从旧配置一次性读取所有自定义值，按原文含义映射后再写入新路径。尤其要先把旧版 `admin.command.mute.usage` 的限时禁言说明移到 `admin.command.tempmute.description`，再将永久禁言的语法写入 `admin.command.mute.usage`。决赛的 `area-control.usage` 也从队伍参数改为完整语法。仅靠版本号无法判断旧路径是否已迁移。核对自定义值、前缀及参数后再配套更新插件。

`PresentationUnificationGuardTest` 和 `scripts/check-source-layout.py` 检查数字结尾的键。`LanguageResourcesTest` 核对配置声明、Java 引用与资源叶节点，动态生成的键须覆盖完整取值范围。`GameMessageIntegrationTest` 检查生产代码读取及重载回退。

## 文本与侧栏

`ThemePalette.DEFAULT` 统一定义 `<primary>`、`<muted>`、`<subtle>`、`<highlight>`、`<accent>`、`<success>`、`<info>`、`<danger>`、`<special>` 九种语义色。`<brand>` 插入品牌，`<prefix:cc>` 插入带方括号和尾随空格的前缀。其他内置前缀为 `admin`、`daily`、`team`、`spectator`、`event` 和 `studio`。

Core 可在 `config/message.yml` 根级按需覆盖下列字段。颜色值必须是带引号的六位十六进制字符串。前缀可引用颜色与品牌。聊天模板由 `presentation.player.chat` 和 `presentation.player.daily-chat` 管理。

```yaml
palette:
  accent: "#ff6b26"
brand: "<gradient:#ffb830:#ff6b26><bold>CC</bold></gradient>"
prefixes:
  local: "<muted>[<accent>本地</accent>]</muted> "
```

Core 在开局时将主题写入 `presentation.theme.*`。Worker 按本局快照解析，旧清单缺少主题时使用默认值，保留原始字节和摘要。AuthBridge 与 AuthProxy 使用内置主题。

`LegacyText.component` 通过 `RichMessageFormat` 识别受信任的 MiniMessage 模板。无富文本标签时解析传统颜色码，支持 `&` 和 `&#RRGGBB`。先解析模板，再把用户名、聊天等外部值作为组件插入，禁止重新解析玩家输入。保留可翻译组件、点击事件和悬停内容。

`SidebarConfiguration` 校验大厅、DAILY、地图状态、编辑和游戏模板，每个侧栏最多 15 行。`bingoWorkerFields()` 将共享字段交给 manifest，Worker 使用本局快照。重载不得改写已冻结的对局展示。

`CoreSidebarManager` 为本次查看者创建 `SidebarContribution`，通过 `SidebarContributor` 接口调用 `ArenaSlot.contributeSidebar`。场地转交当前活动的 `MatchSession`，具体会话调用 `<Game>Sidebar.contribute(this, sidebar)`。例如 `TNTRunSidebar` 提供存活人数和降雨倒计时，`BattleBoxSidebar` 用 `matchup` 提供对阵。贡献器只读当前局，切场、重连或关闭后不得沿用上一帧的会话引用。

赛事大厅的 `{lobby.*}` 从排名服务读取。大厅与全部 21 个游戏的默认模板只含原生字段。`PluginLayoutMigrator` 按 v2 核验 `boards`，保留外部扩展和自定义模板。`settings.papi-fallback` 允许自定义模板继续调用第三方变量。既有 PlaceholderAPI（PAPI）扩展继续供外部插件调用，新增模板字段不会自动注册同名扩展。远程 Bingo 在 Worker 由 `WorkerSidebar` 按清单和本局状态组帧。可用前缀见[积分与展示](../02-games/05-presentation.md)。

## 声明式菜单

`MenuId` 声明菜单路径与布局能力，`GuiMenu` 绑定窗口、实际槽位和点击处理。加载校验与渲染使用相同的默认值与继承规则。

修改菜单时先查窗口布局、点击归属与配置继承，涉及玩家身份再核对[旁观契约](03-spectator-visibility-contract.md)。配置结构、坐标与资源归属见[开发指南](01-development.md)。游戏介绍格式见[游戏接入](06-game-integration.md#游戏介绍的统一格式)。

中文界面使用短标题，并清楚说明当前状态、按键和操作结果。玩家界面沿用“观众/观战”“比赛分区/场地”“小队”“游戏”，不暴露 `PrepareSpot`、`copy0`、revision 或后台术语。只有管理员确实需要操作和排障时才显示内部标识及文件路径。新增或改名配置键要明确迁移，不删除管理员自定义颜色、占位符和拼接边界，不整文件覆盖运行配置。

GUI 修改须验证默认资源的引用与语义键、中文术语、完整多行 lore、状态继承及实际菜单动作。语言修改须验证键与参数集合、空值、缺键和重载。共享展示同时检查 Core/Worker 的默认资源、manifest、运行配置和测试。只扫描 Core 中的中文不足以证明无硬编码，还要检查其他模块、英文文案、固定显示值及未读取的配置字段。

- [窗口布局、默认值与点击](#窗口布局默认值与点击)
- [玩家选择与旁观窗口](#玩家选择与旁观窗口)
- [队伍和成员操作](#队伍和成员操作)
- [大厅、组队和排行榜](#大厅组队和排行榜)
- [地图编辑和输入](#地图编辑和输入)
- [身份、聊天与通知](#身份聊天与通知)
- [世界文字与玩法道具](#世界文字与玩法道具)
- [激光玩法的展示](#激光玩法的展示)
- [投票、队友选择与异步窗口](#投票队友选择与异步窗口)
- [跨服任务与卡片资源](#跨服任务与卡片资源)

## 窗口布局、默认值与点击

GUI 的菜单标题、按钮材质、槽位、状态、lore 和高亮通过 `config/gui.yml`、`GuiConfig`、`ConfiguredGui` 及现有 `GuiMenu` 入口管理。键表达用途，不新增 `text-001` 等编号键。相同文本但不同用途可以独立配置，不按字面内容强制合并。读取多行 lore 使用列表入口，禁止将 `lore.2` 当字符串路径。按钮动作依据所属菜单和当前状态判断，不能依赖可配置名称或材质识别功能。

内置 GUI 使用 MiniMessage 语义色与样式。文件开头的版本头后紧跟 `buttons`。例如 `previous: { use: previous, slot: 45 }` 继承上一页按钮，黑色边框用 `border-dark`。标题和说明用双引号，槽位列表用单行数组。队色选择器中未显式着色的染料名称继承原生染料色。

游戏键统一使用 `GameTypeEnum.configurationName()`，包括 `map-editor.games.AceRace`、`map-editor.games.RiptideRush`、`map-editor.menus.step-list.games.BuildMart`、`games.Bingo` 和 `laser.equipment.LaserBox`。`map-editor.games.FourArena` 是共用场地布局。命令名和模板目录保持原样。升级 v2 时先迁移旧键并保留自定义字段，旧游戏键会导致 GUI 校验失败。

运行文件是对内置资源的覆盖。验证和渲染共用合并内置默认值后的有效配置，检查菜单尺寸、内容/边框/底部槽位、按钮引用、标题、lore 和 glint 的类型。只改一个按钮字段时，其余字段继承原配置。缩小菜单时也要校验继承的槽位。Bukkit 带显式 fallback 的 `getString(path, fallback)` 会绕过资源默认，不能用它读取已挂载 defaults 的字段。显式空字符串和空列表与缺键不同，重载时不得混淆。

冻结物品模板同样必须继承内置 `use`，不能因运行文件省略引用而丢失共享按钮字段。只有显式空 `use` 才取消该引用。Core 冻结给 Worker 的 Bingo 卡片和玩家菜单仍通过现有 presentation schema 传递有效值，Worker 不重新解析 Core GUI，也不新增第二份默认样式。

完整 GUI 审查以 `MenuId` 的窗口和模板父节点为清单，关联实际渲染、点击及原生验证。字段缺省数不能当作缺陷数。对运行文件省略的 footer，逐项验证内置默认、显式父级物品槽位、当前窗口物品槽位及显式 footer 的优先级，并验证已打开窗口的路由快照。不要为追求配置文件键数相同而补写默认 footer，避免遮蔽已有父级覆盖。原生验证说明类来自当前打包或部署 JAR，不能由 reactor 的 `target/classes` 遮盖。配置校验、原生窗口/物品断言和真实客户端验收分别记录。

分页容量、条目偏移和点击目标必须来自同一份内容槽位列表，不能显示读取 `layout.content`，点击仍按固定 36/45 或原始槽号计算。可配置列表使用 `MenuLayout` 保存本次打开背包的尺寸、内容、边框和控件槽位快照。固定控件占用的槽位不计入内容容量，边框不能覆盖条目。菜单持有者保存实际渲染的对象标识，点击不得依靠另一份实时排序重新猜测目标。配置重载后，已打开菜单继续使用其原槽位路由，重新打开时读取新布局。子菜单自己的页码与返回上一级的页码分别保存。颜色、目标队伍等列表也须处理自定义内容区容量变小的情况，不能静默截断。

动态 GUI 行通过 `GuiText.row` 读取各菜单的 `.presentation.detail-row` / `.presentation.description-row`，参数 `%message%` 保留原详情或 Bingo 语言组件的显式样式和字面 token。样式归 GUI，行内容归原领域，不能把样式覆盖写在 Java 中，也不能把详情文本重复复制到 GUI 资源。空模板、局部覆盖、删除恢复默认必须一致。物品自身非斜体仍沿用共用工厂规范。Core 的本地反馈与地图编辑牌子通过 `CoreMessages.styled` 使用 `games.Bingo`、`studio.area-list`、`studio.games.ParkourTag.chaser` 的完整包装模板，保留已有消息键及运行自定义正文。牌子颜色和粗体由模板决定，物理牌子位置、朝向、蜡封、发光与编辑生命周期仍归原步骤。不改 Worker 已冻结的同伴传送语言。

固定按钮槽位使用该菜单的 `items.<用途>.slot`，已有 `layout.footer.<用途>` 的菜单继续以其为优先入口。渲染和点击不能分别读取。不同状态确实互斥的按钮可以复用槽位，例如成员页第一页的返回按钮与后续页的上一页按钮。`layout.border: []` 表示不填边框。分页内容区必须至少保留一个非控件槽位。声明 `size` 的菜单以内置尺寸为下限，校验拒绝更小的覆盖值，避免渲染悄悄回退。生产加载通过 Paper 的物品注册表校验材质。结构单测与原生材质/背包验证分别报告，不以无服务器的枚举测试替代平台验证。同屏同时存在的两个控件不能占用同一槽位。互斥例外在 `MenuId` 明确声明，不能靠点击分支顺序决定哪个动作获胜。

枚举和静态选项表保存语言资源键，不保存初始化时的译文。`AceRaceEquipment.displayName`、消块 `Mode.displayName` 和 `TGTTOSAreaTypeStep.Option.description` 每次读取当前配置，重载后更新显示，同时保持持久化的装备值、模式值和旧模式别名。已有步骤对象也必须读取当前选项说明。删除覆盖恢复内置默认，显式空值保持为空。装备菜单使用独立的 `buttons.ace-race-equipment`、`selected/idle` 状态和完整 lore。不能借用其他菜单的提示首行作为本菜单说明。

## 玩家选择与旁观窗口

Core 和 Worker 的玩家选择窗口共用 `PlayerListPresentation` 与平台 `PlayerListMenu`。Core 的 `MenuLayout` 配置适配层和共享窗口使用同一份 `InventoryMenuLayout` 分页算法。Core 将 `spectator.menus.player-teleport-selector` 的有效标题、布局、所有物品模板和完整 lore 冻结到 manifest 的 `gui.spectator-players.*` 字段，Worker 不另写图标或 45 格路由。旧 manifest 通过只读兼容资源保留原语言和布局。只缺少整个新前缀时才允许兼容，部分字段或未知版本必须报错。新配置在准备阶段验证接收端原生物品材质，不修改已持久化 manifest 或哈希。

玩家选择窗口同时绑定原所有者、原 Player 连接、原会话 token 或角色快照及当前背包。翻页重读当前名单，夹取页码并清空上一页目标。选择须核对目标仍在原名单。关闭事件可能改变身份，因此关闭后、分派选择前再次检查连接和原会话。选择直接回到原所有者，禁止经当前 registry 把旧窗口目标转交新局。旁观身份和区块预热、最新请求、最终传送仍由现有 Core `SpectatorManager` / Worker 会话统一入口负责，菜单不得另建旁观状态。

旁观热栏与操作反馈的样式同样属于配置。Core 的 `spectator.feedback.*` 用 `%message%` 嵌入原消息组件，保留消息中的显式颜色，不在 Java 中强制覆盖根样式。Worker 热栏由 Core 的 `games.Bingo.hotbar.spectator` 配置，`teleport` / `speed` 包含槽位、材质、标题、完整 lore 和 glint，`card.slot` 为只读卡保留槽位，`speed.feedback` 控制操作反馈。Core 先解析当前 Bingo 语言的 `%name%`、`%hint%`、`%faster%`、`%slower%` 和 `%message%`，保留运行时 `%speed%` 与冻结的 `%prefix%`，普通参数单次插值、不递归解释前缀内容，再通过 common 的 `SpectatorControlsPresentation` 冻结为 `gui.spectator-controls.*`。Worker 使用平台 `InventoryItems` 渲染，不另拼颜色或说明。卡与两种控件必须占用不同的 0–8 槽位。Core 外部旁观热栏也检查冲突，互斥的参赛者入口不与外部场地入口比较。新快照的字段缺失或版本错误须拒绝，接收端 PREPARE 校验原生物品材质。完全没有新前缀的历史快照才读取兼容资源，并复现原先的根样式覆盖，不改写旧快照或哈希。PDC 动作、旁观身份、资格、速度边界、恢复和传送仍由原管理器/会话拥有，展示配置不得改变这些契约。

场地旁观选择器的场地、比赛分区和匹配赛建位置页面共用 `MenuLayout` 与窗口归属检查。每个窗口冻结尺寸、内容、边框、控件和空态覆盖槽。自动刷新与分页更新同一个背包，点击只使用实际渲染的目标表。旧连接、旧管理器、停止后的排队事件和已被替换的窗口不得操作当前菜单。旧管理器关闭时只关闭自己的窗口。场地与传送资格仍由 `GameManager` / `SpectatorManager` 决定，菜单不保存平行的旁观状态，已移除的场地或位置不得凭旧条目进入。

场地菜单默认读取展示目录的图标与名称颜色。可在 `spectator.styles.games.<PascalCase>` 单独覆盖 `material` 或 `color`（带引号的 `#RRGGBB`）。阶段颜色仍按阶段小写键读取 `spectator.styles.stages`。展示分隔符由 `spectator.presentation.separator` 提供。真实材料、队伍颜色等数据生成缺省图标时，显式物品配置仍应优先。不得声明一个永远被代码覆盖的 `material` 或 `glint`。队伍说明通过完整 lore 中的 `%teams%` 行展开，明确的空列表保持为空，选中状态不得强制追加固定行。跨菜单家族的动态行展开共用 `GuiItemLore`，先识别模板行标记，再单次插值普通参数，不能把玩家、队伍或场地名称中的同名占位符当成模板再次处理。

## 队伍和成员操作

`/cc team list` 使用 `team.list` 的 `header`、完整 `row`、`summary`、`empty` 和 `names-separator`，由参数传入队伍、在线/离线名单及计数。整行与汇总只插值一次，名称中同名 token 保留。读取只使用语义键，不能用默认行覆盖管理员自定义标签。DAILY 按现有嵌套约定先对正文展开一次 `%prefix%`，再用公共模板工具处理外层 `%message%` / `%prefix%`。不要把这项兼容行为误删，也不要扩展为任意参数递归替换。

队伍命令信息的整行标题和成员行分别由 `team.info.header` / `team.info.member` 管理，队伍颜色与名字仅作为参数，不在代码中另加边框。侧栏缺少整个 `boards.daily-lobby` 时从随插件发布的 `config/scoreboards.yml` 读取 DAILY 模板及缺省样式，再应用运行样式覆盖。不能在 Java 中另写品牌、页脚和内容。存在但类型错误、空标题或空行列表继续报错，不能把非法配置当作缺省。已有运行模板优先。当前 DAILY 内容只由 `config/scoreboards.yml` 拥有。初次侧栏配置失败时不显示代码内虚构的品牌标题。

队伍管理每个窗口绑定实际创建它的菜单实例和原连接，操作只接受当前顶层背包。现有队伍及队伍选择列表保存实际对象快照，删除后同名重建不能接收旧点击。创建成功的返回也绑定本次服务完成时的对象。异步查询/修改的反馈使用独立界面请求票据，回到原玩家实体调度器后核对权限、连接、插件、原窗口、最新请求及目标对象。窗口曾经关闭或打开后，即使回到同一个默认背包也不能复用旧反馈。确认和创建按钮在接受后禁止重复提交，但返回/取消仍可操作。数据库和已接受写入继续由 `TeamManager` 现有生命周期及并发保护拥有。界面失效只取消旧反馈，不能另建业务操作表或回滚已接受写入。原生命令权限仍由命令分发器执行，菜单入口和延迟回调独立复查。

队伍窗口通过 `TeamMenuItems` 渲染完整物品模板，动态羊毛、玩家头像和队色只提供身份数据，不另写标题、颜色、lore 或 RGB 表。导航依次继承全局按钮、`teams.buttons` 和本地字段，显式空 lore 保留。七类列表均使用 `MenuLayout.pageSlots`，支持稀疏及居中排列。确认窗口没有列表容量，单独保存返回页。只为实际渲染的控件登记点击路由，成员首页的返回与后续页的上一页使用各自配置槽位，隐藏按钮不得响应。空态位置由 `layout.overlay.empty` 配置且不能覆盖常驻控件。颜色可用性说明以独立一行 `%availability%` 插入完整行列表，不能截取首行或自动追加。已有 `light-blue`、`yellow-green`、`light-gray` 配置标识保持兼容。默认及部署配置需分别进行原生物品与标题比较，并覆盖自定义材质、glint、完整/空 lore、全部分页和各颜色状态。

成员行和在线/历史玩家行保存选中 UUID，名称仅供展示。删除使用原队伍对象及 UUID，DAO 同时限定队伍 ID 和 UUID。按名称的命令入口只能解析唯一成员。已选玩家的加队调用把 UUID 交给 `PlayerManager`，在线身份或配置目录返回不一致时，必须在身份缓存和数据库同步前拒绝。手动输入姓名继续使用既有身份模式。在线转队在受理时复查 UUID、姓名、来源队和目标队。事务按原队伍 ID 与 UUID 更新原行，保留替补标记，拒绝同名的其他 UUID。身份与队伍写入见[队伍与身份](08-data-and-delivery.md#队伍与身份)。成功后按该 UUID 的已保存名称清理原计分板。测试覆盖改名、同名替换、目标队伍重建、迟到查询和事务失败。实际数据库验证使用隔离实例。

## 大厅、组队和排行榜

日常战绩与排行榜各自有 `screens.overview` 和 `screens.detail`，由 `DailyMenuPage` 共用分页与导航。支持的居中页面可将 `layout.content` 写成“条目数 → 槽位列表”。例如 `"1": [22]`、`"2": [21, 23]`。最大列表扣除固定控件后决定每页容量，其余列表只控制尾页排列。数量键必须等于列表长度，所有槽位均须有效且唯一。固定控件占用了某个居中位置时，该页回退到完整内容列表中的可用槽位，不覆盖按钮。普通列表如 `[16, 10]` 仍按原顺序分页，完全替代居中表。渲染必须使用 `MenuLayout.pageSlots`，点击保存实际对象或使用带总数的 `index`。仅在 `MenuId.supportsContentArrangements` 声明已接入的菜单开放这种配置，不能给仍按固定顺序点击的页面启用。空态位置也不能覆盖固定按钮。

游戏选择使用 `buttons.daily-game-card` 的 `available`、`waiting`、`selected`、`selected-waiting` 四种状态。投票使用 `buttons.voting-game-card` 的 `available`、`selected`、`leading` 三种状态。两者从展示目录提供图标与 `%name%`，将受信任的 `%category%` 和 `%summary%` 解析成组件后插入。队列和场次数据由日常菜单提供，票数、百分比和进度条由投票菜单提供。

按游戏定制时，在 `daily.menus.game-selection-screen.items.games.<PascalCase>` 或 `voting.menus.ballot.items.games.<PascalCase>` 下只写要改的字段，无需重复声明 `use`。例如 `daily.menus.game-selection-screen.items.games.CraftingFeast.states.selected.title` 仅替换合成盛宴选中时的标题。读取顺序为本地状态、本地通用字段、共享状态、共享通用字段，材质缺省使用目录图标。

日常成绩卡片共用 `DailyRecordItem` 和 `buttons.daily-record`。图标与 `%name%` 的颜色来自展示目录，地图卡片保留地图名。可用 `buttons.daily-record.states.<PascalCase>` 定制单项。完整 lore 中单独一行 `%records%` 插入动态成绩，其他行完整保留。先识别模板中的行标记，再单次展开参数，玩家名或地图名中相同文本不得被当成第二个标记。动态成绩行和固定说明使用各自的语义模板，不按 lore 的固定行号硬拆，修改模板长度不得丢行。日常菜单使用 `screens.overview` 与 `screens.detail` 两套布局，默认居中表，摘要、榜首行和地图卡片分别有独立模板，父级按钮槽位可覆盖。

日常大厅、游戏选择和组队窗口同样由 `DailyMenuPage` 保存布局。游戏卡片与在线候选人按配置容量完整分页，自动刷新名单时夹取页码并重建实际目标，不能按在线人数截断。固定功能菜单只配置各 `items.<用途>.slot`，不保留无效的 `layout.content`。空态使用 `layout.overlay.empty`，可放在内容区但不得覆盖按钮。旧组队窗口的操作须核对原小队引用和 revision，接受邀请前核对原 `PendingInvite`。身份或邀请改变时只刷新，后续点击才作用于新对象。

日常成员行共用 `DailyPartyPresentation` 与 `buttons.daily-party-member`，完整 lore 用单独一行 `%members%` 决定动态名单位置。没有标记时不追加名单。成绩与成员模板由 `GuiItemLore` 统一先识别行标记、再单次展开参数。地图名预览数量和分隔符属于 `game-selection-screen.presentation.map-preview-limit` 与 `items.map-separator`，不得在菜单中另写固定展示数量和分隔字符。

## 地图编辑和输入

地图状态/编辑侧栏的条目、发布标记、阶段分隔符、游戏循环配色和完成/未完成颜色由 `config/scoreboards.yml` 的 `presentation.map-status` / `presentation.map-edit` 拥有。`MapSidebarPresentation` 在加载时形成不可变快照。缺省键只继承打包资源，显式空字符串保留，类型错误及空配色列表拒绝，重载失败保留旧快照。完整条目使用单次参数替换，地图名与发布标记中的同名 token 不再展开。四条地图显示上限和游戏枚举顺序仍是现有布局/排序逻辑。修改这些 Core 编辑器专用字段须核对全部游戏和运行配置，并证明 `bingoWorkerFields()` 完全不变。不能借此覆盖 Worker 的比赛侧栏或既有 `values` 自定义值。

[Map Studio](../02-games/03-map-editing.md) 的入口使用 `map-editor.menus.studio-hub`。`GameStudioHubGui` 在 54 格窗口按枚举顺序排列三行七列，展示启用状态、就绪数与草稿数。`StepMenuGui.open` 委托 `StudioInspectorGui`，步骤图标继续复用已有资源。`map-editor.menus.step-list` 的四页分别为 `spatial`、`replication`、`settings`、`preview`。默认顶栏展示页签与状态，9–44 为内容区，底栏提供翻页、透视、传送及草稿和发布操作。行的图标和点击动作一起登记，刷新后只接受当前列表的动作。

`StudioWorkbench` 只在进入沙盒时初始化木斧和指南针，常驻锁槽数为 0。`map-editor.menus.prepare-toolbar.items` 只定义 `studio-hub` 与 `point-brush` 的物品展示。保留普通木斧的 WorldEdit 行为，禁止周期回填或锁住建造槽。潜行 + F 可不持工具打开检查器。`StudioPointBrush` 只临时保护手持的一格，结束时归还原物品。匹配赛建小建筑工作台将保存动作转为提交建筑，退出整图会话时清理施工现场。Bingo 在大厅打开检查器，跳过沙盒背包、回场传送与空间透视。

`StudioVisualizer` 只向当前编辑者发粒子，每 15 刻刷新，按 96 格范围裁剪后采样，每帧上限 320。右键检查通过 `StudioGeometry` 读取已配置的点或区域，传送或恢复 WorldEdit 选区。参数页显示 `timer` 的实际值与继承状态。放弃草稿、切换场地模式和回滚均按动作在窗口内二次确认，有效期 15 秒。延迟输入须重新核对原连接、会话、可写目标和权限。

同一编辑器有多个窗口时，使用独立的 `screens.<用途>.size/layout`。存量编辑器已有按用途分窗的节点时沿用原路径，可通过 `MenuId` 声明复用父菜单的按钮定义。控件位置优先读取显式窗口覆盖，再读取原有父菜单 `items.<用途>.slot`，最后继承内置默认。校验也必须按这个顺序解析，并检查实际窗口尺寸。运行配置新增子窗口时不写入内置 footer 的副本，以免屏蔽用户已有的父菜单槽位。列表条目的材质、标题及完整提示由配置读取，动态详情保留其拼接边界。材料图标缺省时由数据决定，不能用一个静态默认材质覆盖全部真实材料。

Riptide 保留已有 `category`、`entry`、`choice`、`preview` 等十三个窗口路径，由 `RiptideEditorLayout` 统一解析布局。按钮渲染时登记稳定动作 ID，点击只接受本窗口实际登记的动作。条目、属性选项和预览关卡分别保存显示目标，不根据名称、图标、旧槽号或另一份实时列表反推。按类别互斥的配额/参数、创建按钮和施工说明槽位在 `MenuId` 明确声明。不是通用允许按钮重叠。选择器沿用数量布局表，默认26项与返回按钮放在27格窗口内。只有需要多页时才从内容区扣除上一页/下一页，不能为了新增翻页而截断默认选项。空列表或编排失败的展示位置用 `layout.overlay.<用途>`，可与内容区重合但不能遮盖固定控件。

编辑窗口保存不可变配置值快照和当时的施工草稿引用，不另建可写的草稿或身份表。配置或草稿改变后，旧选择、删除、复制和铁砧提交只提示刷新。铁砧验证与最终提交都再次核对权限、原会话和快照。预览打开具体关卡时传递原有不可变计划，避免按新计划中的相同序号选择另一关。新建/复制后返回页按目标类别的配置容量计算。踩色阶段时间、轮数和材料数量由 `RiptideDifficulty` 的实际规则读取，分隔符由 GUI 资源提供，不能维护第二份固定显示数值。

编辑列表只操作当前窗口实际显示的对象。材料区按快照 UUID 查找当前条目，条目已删除时只刷新。通用点位编辑在列表变化后拒绝旧索引，重新展示列表。延迟输入提交再次核对原编辑会话及列表快照，编辑后返回原列表页，条目减少时回到仍存在的页码。

地图入口列表、装备选择与开赛消块菜单共用 `PrepareMenu` 的查看者、原会话、不可变布局和按钮渲染。地图入口使用可配置的54格分页窗口，按名称排序并保存实际地图配置引用。同名定义已替换或已删除时只刷新，不能让旧删除确认作用于新定义。删除后保留原页并夹取合法页码，确认提示必须包含完整游戏/地图标识，时间由实际确认窗口传入。固定装备/消块选项按实际槽位保存稳定枚举，不使用旧槽号或可配置材质/译名反推。点击再次核对管理员权限及原会话。

铁砧输入统一由 Core 的 `AnvilInputMenu` 管理原生窗口、占位物和回调，地图编辑只在 `AnvilInputGui` 保留领域校验。队伍菜单不得另存输入窗口表或依赖地图编辑标签。每次打开绑定原领域管理器、原 `Player`、原背包及原会话/队伍对象。验证前、验证后和关闭窗口后都检查当前权限、原连接与领域上下文。关闭事件中重新打开窗口、切换会话或撤销权限后不得执行提交。程序关闭或替换窗口须先取消回调并清空占位物。Esc 返回统一延迟到实体调度器下一 tick，并检查期间没有打开其他窗口。退出、同 UUID 重连、领域释放、调度拒绝/retired 和插件卸载使旧回调失效。旧所有者的清理不能关闭新所有者的输入。已退出登记的原生窗口仍保持只读，但弱引用标记不得持有回调或玩家。

铁砧输入格0与结果格2是容器协议约束，不作为可移动的胸箱控件。标题、提示、材质、glint 和完整 lore 由各自资源管理，地图名称/数字及队伍名称/玩家名输入共用 `buttons.editor-input`。`%prompt%`、`%value%`、`%hint%` 只插值一次。空 lore 明确保持为空。输入物品名称始终保留真实预填值，配置的输入标题提供提示，不能覆盖待编辑数据。`items.hint` 是文本节点，不声明无作用的材质。输入物品必须在第一次发送原生窗口前完整构建，并在关闭前移除，费用保持为零。

## 身份、聊天与通知

Core 通知中的中性玩家名由 `server.player-identity.name` / `server.player-identity.with-team` 完整模板负责。它们不同于参赛身份、TAB 和聊天使用的共享 `presentation.player` 模板，不能用团队颜色替代中性姓名。个人加分 actionbar、足球首次开球副标题及 Core `bingo` 扩展的排名行分别使用 `games.common.points-actionbar`、`games.common.start-subtitle` 和 `games.Bingo.placeholder.rank-entry`。格式化保留原始数字语义、颜色、缺失排名回退和非首次开球空副标题。不能借文案调整改变计分、排名、身份查询或比赛状态。

玩家身份、Tab 前缀与聊天行的样式统一读取 `config/message.yml` 中 `presentation.player` 下的 `prefix`、`game-label`、`inactive-name-color`、`identity`、`chat`、`daily-chat`。`%player%` 带现有游戏资格决定的队色，`%player_name%` 是不带颜色的姓名。`%label%`、`%prefix%`、`%identity%` 和 `%message%` 按各模板的用途组合。普通参数只替换一次，消息的翻译组件、显式样式、点击及悬停事件不能经字符串转换丢失。名称颜色配置不能改变参赛资格、队伍身份或旁观显隐规则。Core 以不可变 `PlayerTextFormat` 一次替换整组配置。显式空值保留，删除覆盖恢复当前内置默认，类型错误拒绝本次格式更新。

Core 将完整玩家样式冻结为 manifest 的 `presentation.player.*` 字段，Worker 在 PREPARE 校验并沿用快照，包括 DAILY 旁观者的 `presentation.daily-game` 标签。新对局不得使用 Worker 独立样式。旧快照完全没有该前缀时，才读取 common 的历史兼容资源，不补写旧 manifest 或改变哈希。部分字段或未知版本须报错。Worker 尚未接收任何对局时只可使用兼容默认。收到对局后沿用最近的 Core 展示配置。跨服聊天由发送端冻结整行 Adventure JSON 为可选 `renderedJson`，接收端保留该行。旧元数据和正文仍随消息传输，旧消息没有整行字段时按原样式渲染，未知/损坏 JSON 不静默换成另一种内容。旧接收端忽略新增字段。自定义样式须两服均更新后验收。

组合展示中的分隔符和坐标格式也必须有明确的资源所有者。Riptide 踩色提示使用 `games.RiptideRush.presentation.floor-separator`，仍直接追加原目标翻译组件，并保持加速破盾提示优先于普通破盾。配置不能改变玩法判断。地图编辑坐标显示使用 `studio.coordinate` 的三个整数参数，不改变坐标存储或解析。大厅 Bingo 奇遇结果标题由 `daily.bingo-vote.remix-title` / `remix-subtitle` 决定完整布局，`%title%`、`%name%`、`%description%` 来自当前 Bingo 语言，通过平台 `ComponentTemplates` 一次嵌入并保留显式颜色。不要把副标题拆为固定 Java 连接片段。该播报发生在 Core 大厅投票，Worker 对局不重复该流程。不要为纯展示新增随机选择、投票或对局状态。

BossBar 时间统一使用 common 的 `DurationText` 算法，保留大于 60 秒才切换分钟及秒余数的规则。Core 通过 `CoreMessages.bossBarTime` 读取 `config/message.yml` 的 `presentation.duration.seconds` / `minutes-seconds`。普通游戏、正式赛与大厅沿用该入口。Bingo 投票保留所选语言的 `vote.bossbar-time` 模板。新远端对局将 Core 的两个模板冻结到 presentation，Worker 不读取本地可变语言配置。旧持久化 manifest 同时缺少两键时，仅使用 common 的 `presentation/legacy-bossbar.properties` 历史兼容模板，不补写原快照、不改变其 hash。仅缺一键属于不完整的新快照，应报错。该历史资源不能当作新玩法的默认文案入口。

AuthBridge 与 AuthProxy 的准入、在线踢出封禁文案复用 common 的 `BanPresentation`，由各自 `config.yml` 的完整消息模板及 `ban-presentation` 配置提供默认原因、未知到期时间、日期格式和时区。`expiry-format: raw` 保留 Bridge 原有时间值，Proxy 默认沿用既有日期样式。`expiry-zone: system` 表示服务器时区，也可明确指定 ZoneId。玩家原因和时间只插值一次。准入消息统一从各自 v2 的 `messages` 读取。保留显式空文案、自定义消息和凭据。

## 世界文字与玩法道具

世界中的文字实体外观统一由 `presentation/display/TextDisplayStyle` 应用，配置位于 `config/message.yml` 的 `presentation.world-text`。`defaults` 提供朝向 `billboard`、对齐 `alignment`、正整数 `line-width`、`shadowed`、`see-through`、`default-background`、`background`、`text-opacity`、`block-light` 和 `sky-light`。四个 `profiles` 分别对应 `ace-race-name`、`build-mart-materials`、`riptide-instruction`、`riptide-color-target`。生效优先级为运行 profile、内置 profile、运行 defaults、内置 defaults，局部覆盖和删除恢复都使用同一读取入口。背景使用 `#AARRGGBB` 或 `native`，透明度为 0–255。两种光照均为 -1 时沿用环境光，否则各为 0–15。错误字段、枚举、类型、范围或混用环境光与固定光照必须在整组配置发布前拒绝。样式快照不可变，不保存实体或另起刷新任务。

样式应用不得修改实体文本、位置、剔除边界、移动插值、默认查看权限、持久性、无敌/重力、所有者标签或清理规则。Ace Race 姓名仍默认隐藏，由原距离/冲刺与旁观显隐流程控制。姓名的 `games.AceRace.racer-name` 模板保留队色，未分队时使用模板样式。Riptide 的 `games.RiptideRush.introduction.color-target` 只渲染 `%block%` 翻译组件，仍追加在原提示后，保留提示根样式继承。BuildMart 材料统计与列布局仍由 `MaterialDisplayFormat` 拥有，默认宽度 4096 避免自动折行干扰原列布局。16 格剔除边界与按钮位置偏移属于实体几何。新实体使用当前样式快照，BuildMart 已有实体在原订单更新入口同时更新样式。Ace Race 和教学实体在原场地重建时采用新样式，不为配置引入全服扫描或新的生命周期。Worker 不创建这四类 Core 游戏资产。以后扩展到 Worker 时须冻结完整配置并验证接收端行为。

烫手鳕鱼、霜冻决斗、激光方盒共用 `GamePickup`。创建时传入给玩家看的物品和静止或浮动旋转模式。三个游戏均使用浮动旋转，霜冻决斗展示金块，另两款展示具体道具。场地负责生成、领取资格、奖励、冷却和清理，动作栏提示随本局 HUD 刷新。快捷栏物品名通过 `games.common.game-pickup.held-name` 拼合带样式的名称和使用说明。持鱼者技能同样显示效果。激光方盒使用已配置的装备 lore 生成手持说明，`games.LaserBox.item-shield`、`item-grenade`、`item-strike`、`item-reveal` 中的 `%item%` 引用完整名称。

Frostbite 实际道具统一由 `frostbite/presentation/FrostbiteItemPresentation` 创建，运行场地负责何时发放和使用。道具名称和说明读取 `games.FrostbiteFrenzy.item.<类型>.title` 与 `description`，字段未初始化时使用 `games.FrostbiteFrenzy.item-fallbacks.<类型>` 下的同名键。两处类型名统一使用连字符，例如 `hot-rod` 和 `frost-trap`。名称样式与拾取提示模板分别来自 `games.FrostbiteFrenzy.items.display-name` / `pickup-hint`，完整多行 lore 来自 `games.FrostbiteFrenzy.item-presentation.lore`，支持 `%title%`、`%description%` 和显式空列表。参数只插入一次，不强制追加颜色或说明。真实材质、不可破坏、道具类型 PDC 和每把弓的独立 UUID 属于玩法身份，整理展示时必须保持。

BuildMart 材料标签的 `presentation.material-display` 在 `config/message.yml` 中定义正整数 `columns`、整体 `style`、完整 `entry` 和列间 `separator`。默认仍是白色、每行两项及“材料 × 数量”。`MaterialDisplayFormat` 在发布配置前校验整份快照，非法列数/模板类型不能替换已接受配置，删除覆盖恢复内置默认，空条目和空分隔符保留。条目通过共享 `ComponentTemplates` 插入 `%material%` 的 Adventure 翻译节点和 `%count%`，不能将客户端材料译名提前转换为纯文本或再展开材料名里的参数。换行按同一快照的列数生成，方块材料计数、普通/黄金区域规则、实体所属场地和清理仍归原机制入口。

## 激光玩法的展示

LaserBox 与 LaserShowdown 共用 `LaserGunMenu` 和 `LaserGunItems`。选枪窗口由 `laser.menus.gun-selection` 配置尺寸、内容、边框、分页控件和各枪样式。`buttons.laser-gun` 统一完整 lore 与 selected 状态，单枪可覆盖字段。默认仍显示五种武器，内容区变小时全部武器必须可分页访问，翻页不能关闭窗口或提前结束本次生命的选择宽限。窗口保存 `MenuLayout` 和实际枪械目标，点击不能按 `10 + 枚举序号` 推断。所有点击绑定当前连接、原背包和游戏提供的回合/角色/生命资格。选择回调打开别的窗口时，只结束原菜单，不能关闭新窗口，关闭回调最多执行一次。

两个激光玩法的击杀、复活和换弹反馈共用 `LaserCombatMessages`，沿用 `games.LaserBox` 语言键。默认文案由正常配置加载提供，游戏类不另写英文兜底。显式空文案保持为空，删除覆盖后恢复内置资源。击杀消息对玩家身份、武器名称及其他参数只展开一次，参数内的占位符不能被后续替换。拾取提示的颜色由对应 `games.LaserBox.item-shield`、`item-grenade`、`item-strike`、`item-reveal` 完整文本决定。旧默认黄色应迁入资源，不在代码中隐式补色。倒计时取整、标题时长与原游戏资格由原有调用路径保持，展示整理不得改变复活或战斗状态。

激光玩法的实体装备展示由 `laser.equipment` 管理，枪械继承 `buttons.laser-gun` 的完整名称和 lore 模板，弹药可配置名称、完整 lore 和 glint。两种玩法的选择器与 LaserBox 补给物品共用 `LaserEquipmentItems`，完整颜色与 lore 留在各自配置路径。枪械/弹药保留原生斜体默认，菜单和功能物品沿用各自原有样式。`games.common.laser-equipment` 提供共享物品名称，`games.common.laser-gun-controls` 提供枪械操作说明。参数只插入一次，显式空列表不追加固定说明。

实际枪械材质与原生连射组件、换弹冷却绑定，弹药材质与装备清理绑定。配置加载须校验实际装备及所用状态的材质仍等于机制定义，不能接受后静默忽略或让模板破坏玩法。选枪菜单图标与 PDC 识别的功能物品可独立改材质。模板不得改变枪械属性、不可破坏状态、隐藏属性标记、补给 PDC、弹药数量或游戏资格。迁移旧编号语言键时先核对默认及运行值，将完整说明和原有隐式颜色迁入 GUI。运行 GUI 与消息版本仅在打包及原生验证成功后随对应 JAR 发布。

武器名称、描述、弹匣/射速摘要、选择反馈及战斗 HUD 继续使用 `config/message.yml` 的既有 `games.LaserBox` 译文，不在选枪 GUI 或 Java 中重建一份语言兜底。GUI 标题默认 `%title%`、枪名默认 `%name%`，引用这些既有译文以保留运行覆盖。真实枪械参数与装备材质仍由模型和机制拥有，菜单图标的材质覆盖不改变发给玩家的武器。物品持久标记、耐久和属性沿用共用工厂。参数使用 `MessageTemplate` 单次展开，枪名中含 `%ammo%` 等文本时不得再次求值。

## 投票、队友选择与异步窗口

锦标赛投票窗口同样保存 `MenuLayout`，配置内容容量不足时分页，不向未配置槽位补入候选。所有候选均可访问，页码在自动刷新或候选减少时夹取。显示、点击、前后页与关闭共用原窗口的控件快照。空态只在没有候选时覆盖其配置位置，不算固定控件。它不得与常驻按钮冲突。投票进度条的长度及填充/空白符号由 `voting.menus.ballot.presentation` 提供，计算仍采用原舍入规则。窗口绑定原 VoteMenu、玩家当前连接和正在查看的背包，旧管理器清理或旧点击不能处理新窗口。管理员预览仍不能投票。

Bingo 队友传送使用同一个玩家列表窗口，配置入口为 `games.Bingo.menus.teammate-teleport`，其有效配置冻结为 `gui.teammates.*`。条目读取 `items.teammate`，翻页等控件继承共享按钮，菜单在 `config/gui.yml` 预留页脚并设置默认内容区，父级按钮可覆盖。Core 的旁观监听器只分派自己拥有的共享窗口，Bingo 监听器只分派原 Bingo 实例的窗口，防止一次点击被处理两遍。队友名单使用资源定义的完整分页布局，不按在线人数截断。

队友传送请求由原 `BingoSession` / `WorkerMatchSession` 的 `PlayerTargetTeleports` 管理，不能由物品 PDC 或当前 registry 猜测目标。源和目标都必须是原回合的正常游戏玩家、同队、当前连接、存活且位于 Bingo 世界。不得把旁观者作为参赛者传送的源或目标。目标实体线程先捕获位置，异步预热区块后再次验证目标，在查看者实体线程紧邻 `teleportAsync` 前核对源资格、目标角色快照和最新请求。成功提示同样返回查看者实体线程并重查资格。新的选择覆盖旧请求。离场、断线、死亡、真实模式变化和结束/reset/dispose 取消相关出入请求，旧实例清理不能取消新实例请求。Core 保留原回合引用与游戏 generation。Worker 保留原 roster 的 PlayerSnapshot。该服务只保存待传送请求，不拥有或复制旁观身份、显隐策略或游戏 roster。Folia 验证必须包含真实跨区域实体调度，不得以纯背包代理测试声称线程验证完成。

日常 Bingo 投票由 `DailyBingoVoteController` 保存本次投票、资格和结果，`DailyBingoVoteMenu` 只保存窗口及实际选项。模式、难度、线数和创世分别使用 `daily.menus.bingo-vote.screens` 的四份 `MenuLayout`。标题和按钮仍引用所选 Bingo 语言，完整 lore 通过独立一行 `%description%` 插入全部本地化说明，然后单次展开参数。默认模式/难度/线数在 11–15、创世在 9–17。这些默认值只作为布局兜底，点击必须使用本窗口保存的对象。阶段前后页与选项前后页是不同控件。内容区容量改变时所有选项可分页访问，不能改变三步投票流程或截断创世候选。刷新票数和选项分页保留原背包与槽位快照，阶段切换创建新窗口。积分模式与极难难度继续检查实际队伍资格。有本地基础材质的选项须显式配置其 locked 材质，以符合“本地字段覆盖共享按钮”的继承规则。

结果播报使用固定 `Locale.ROOT` 构造模式/难度语言键，不依赖服务器系统语言。随机模式抽取后仍保留其随机来源，使用既有 `vote.result_random` 模板播报实际抽中的模式。

投票窗口绑定原控制器、本次 `CompletableFuture`、当前 Player 连接和正在查看的背包，旧阶段、旧连接、旧控制器与旧投票不能投票、翻页或关闭新窗口。计时任务同时绑定原投票和阶段。取消与完成先关闭所属窗口、释放旧状态，再完成 future，避免完成回调启动的新投票被旧清理覆盖。日常投票与 Remix 配置通过不可变 `DailyVoteSettings` 一次替换。启动和内容重载共用解析。`config/games.yml` 的 `games.Bingo.rules.daily-vote.seconds` 是三个普通阶段共享倒计时，`genesis-seconds` 与 `genesis-options` 决定创世时长和抽样数，抽样仍来自已筛选的任务池。候选数不受 GUI 一页容量限制。BossBar 以本阶段开始时保存的真实时长计算进度，不能复用普通投票时长计算创世进度。

## 跨服任务与卡片资源

Bingo 的语言文件首先继承同语种内置资源，再进行语言回退。Core 冻结到 manifest 的共享展示由 Worker 使用，不能在 Worker 重新维护另一份文案。GUI 与 Bingo 普通参数通过 common 的 `MessageTemplate` 单次替换，保留颜色以及参数内的占位符、美元符和反斜杠。Worker 的 `%prefix%` 是既有的显式前缀装饰步骤，允许用于嵌套消息。不得把这种特例扩大为任意参数的递归求值。

Bingo 任务名称的颜色、括号、星号、统计分隔符、集合前缀布局及成员说明行由 `games/bingo/lang/<locale>.yml` 的 `task.presentation.*` 拥有。`MessageService.rich` 通过平台 `ComponentTemplates` 单次插入富文本，保留原版物品/实体/药水/成就/统计翻译节点及参数自身样式。模板可以重排参数或显式为空。未知参数和参数内容中的 `%...%` 不再展开。任务定义中的材料、事件、统计标识与计数属于玩法数据。未知自定义标识的可读回退不是另一份固定语言文案。

Core 使用平台 `FrozenBingoTaskText` 一次生成完整名称及 lore。协议 12 的任务必须提供 `display.text-version=1`、`display.name`、`display.lore-size` 及对应 `display.lore.N`，同步冻结 `display.material`、`display.amount` 和 `display.glow`。`WorkerBoard` 在 PREPARE 通过 `WorkerTaskDisplay` 解析基础、差异和变奏全部批次，拒绝缺字段、越界行数、未知版本和非法注册项。地图、菜单与完成消息共享解析结果。不能重猜旧标题、图标或从独立 Worker 语言文件补齐。

`BingoRuleText` 用本局规则生成 `card.win_hint`，卡片和投票显示取决于相同参数。双语 v2 迁移的子键、难度参数、GUI 与赛程文案见[语言与配置迁移](10-bingo-development.md#语言与配置迁移)。验证完整任务池、七类题目、双语组件样式、二进制往返和损坏清单的预备拒绝。任务文本要求只涉及该组字段，其他共享展示仍按各自 schema 规则处理缺省与显式空值。

Bingo 卡片的逻辑尺寸只由 `CardSize` 保存。背包布局由 `games.Bingo.menus.card.screens.x3/x4/x5` 分别配置尺寸和全部任务槽位。每个列表必须正好覆盖 9/16/25 个任务，槽位唯一、不越界，不能占用信息卡。布局顺序只改变呈现位置，不改变任务编号、连线、完成状态或变体的逻辑顺序。信息卡默认继承父级 `items.info.slot`，单个窗口可用 `layout.footer.info` 覆盖。校验与渲染采用相同优先级。

Core 与 Worker 卡片共用平台 `BingoCardMenu` / `InventoryItems`，不各自维护一套固定网格或信息物品。Core 通过 `BingoCardMenuConfig` 读取有效 GUI，并将完整 `BingoCardPresentation` 作为 `gui.card.*` 字段冻结到 manifest 的 presentation。Worker 只使用这份快照，Core 后续重载不会改变进行中的远端对局。模板快照通过 `GuiConfig.itemTemplate` 复用本地/共享按钮与状态继承，不依赖原生物品注册表。真正的材质有效性在 Core 配置加载和 Worker PREPARE 的接收端注册表上核对。未知版本、部分字段、缺格、无效材质等必须拒绝，不能静默恢复成默认样式。

卡片窗口 `%title%` 使用当前队伍或观众的语言标题，信息卡可用 `%card-title%` 和 `%win-hint%` 引用 Bingo 语言。无参数的现有 GUI 标题保持原值。完整多行 lore 与显式空列表均保留，参数只插值一次。共享只读持有者取消两端顶部、底部、Shift 点击和拖拽。已离线或被重连替换的 Player 不得重新打开旧卡片。卡片内容与完成情况仍归各端游戏模型，不由展示快照决定。

Bingo 任务物品由 common `BingoTaskPresentation` 判定正常、隐藏、锁定、本队完成、被其他队伍占领五种显示状态，并由平台 `BingoTaskItems` 渲染。Core 和 Worker 只适配任务与已接受的完成事实，不重复实现状态装饰。未有任何队伍完成时，隐藏/锁定任务的名称、说明、物品数量及地图图标都不得泄露任务内容。完成后按本队、其他队伍和中立视角处理。Domination 的其他队伍显示占领状态，中立汇总仍显示原任务。地图沿用原有任务图像、队色边框和连线机制，仅复用隐藏判断与遮罩材质，不使用 GUI 的完成障碍物覆盖地图任务。

`games.Bingo.menus.card.items.task` 定义正常物品，`states.hidden/locked/completed/occupied` 定义状态的完整材质、标题、lore 与 glint。`TASK` 仅在非遮罩状态表示原任务图标。正常状态 glint 是原任务高亮的开关，已有任一完成时不再额外高亮。完成/占领状态按配置独立高亮。`task-presentation` 保存备用材质、完成名单分隔符、玩家身份模板、完成汇总完整行模板与未知/短/长时钟模板。`%description%` 和 `%completion-summary%` 是显式完整行占位，未配置的行不得自动追加。后者仅在有完成记录时展开 `task-presentation.completion-summary` 的完整行（默认空行与完成者名单）。显式空 lore 保持为空。隐藏/锁定的标题和 lore 不允许任务数据占位，且不得使用 `TASK` 材质。候选 GUI 在激活前和 Worker PREPARE 原生注册表均须校验。未配置的字段回退到父级或内置默认。

任务样式冻结为独立 `gui.card-task.*` schema。只有整个前缀缺失时读取 common 的历史样式资源，部分字段或未知版本须拒绝。旧 manifest 的哈希不修改。隐藏泄露、占领状态和完成信息属于共享行为修复，不以兼容为由保留错误显示。原版可翻译任务、描述、原生成就图标组件及药水颜色必须保留，不能把富文本先转换成 legacy 字符串再拼回去。`ComponentTemplates` 只替换一次，普通参数保留自身队色。任务状态标题可明确覆盖整个名称树的颜色和删除线。完成记录在接受时保存实际完成者 UUID、当时姓名/队伍和游戏时间。合作模式给其他队伍计入同一完成者，不能改成被计分队伍的身份。Worker 的地图名单从同一份记录派生，不另建一份可漂移的展示完成状态。玩家退出或名单变化不应丢失历史完成信息。完成时钟通过 `DurationText.clock` 统一算法并固定数字区域设置，时间样式来自配置。共享变更需对两端、两种语言、三种卡片尺寸、正常/占领/合作/中立状态以及原生物品数据和地图遮罩分别验证，明确隔离验证的边界。

仅当旧 manifest 完全没有 `gui.card.*` 字段时，读取 common 的 `presentation/legacy-card-menu.properties` 恢复其原 Worker 网格、语言标题和信息卡。不能把历史兼容资源当成新对局的配置来源。只读回退不补写旧快照，不改变其 hash。新字段继续通过既有二进制 codec 与 hash 规则传输，不能为了展示修改历史对局数据。共享卡片修改需同时构建、部署 Core 与 Worker，并在各自支持的平台验证原生背包，区分隔离物品/背包验证与真实玩家或生产验收。

Bingo Worker 的计时条冻结 Core 已有完整 PvP/保护模板，分别使用 `%time%` 和 `%grace%`。新模板必须成对存在。旧 manifest 只在两键都缺失时使用只读 legacy-worker-text.properties 的历史分隔符，侧栏历史排名模板也归此兼容资源，不能改写持久化快照或哈希。Core 同伴传送的既有本地反馈与 Worker 冻结的 Bingo 语言入口分别保留自定义值。Core 无队友样式由 games.Bingo.compass.no-teammates 包装原消息组件，显式颜色及字面 token 不重新展开。纯展示整理不改变传送资格、线程、会话或目标验证。
