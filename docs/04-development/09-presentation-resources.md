# CC 2.0 展示资源与渲染契约

玩法提供事实，资源定义外观，渲染器按查看者生成组件。一个按钮可以改变图标和说明，不能借此改变领取资格。一个侧栏可以改变排序和颜色，不能持有另一份计分状态。跨服对局在创建时确定展示，重连和恢复沿用同一份数据。

## 配置快照与版本

所有受管 YAML 从 `dont-edit-this.version: 2` 起步。资源位于所属模块，运行文件经 `PluginPaths` 定位。`PluginLayoutMigrator` 先预检可写文件。新结构在 `ConfigUpgrade` 中追加连续的 `v -> v+1` 步骤，保留管理员覆盖。完整文件表及示例见[配置参考](../03-operations/01-configuration-reference.md)。

| 入口 | 读取职责 | 发布前验证 |
| --- | --- | --- |
| `MessageConfig` | `config/message.yml` 中的主题、目录、领域模板与展示样式 | `@ConfigSections` 声明消息组，`ConfigurationFields` 检查重复路径、类型和可赋值字段，分组不单独读盘 |
| `GuiConfig` | `config/gui.yml` 中的布局、按钮、状态和热栏 | 在内置默认上合并覆盖，按渲染时相同的继承顺序验证引用、槽位、材质与完整说明 |
| `SidebarConfiguration` | `config/scoreboards.yml` 中的模板、刷新和原生值 | 核验板面、行数、字段与地图展示，按当前查看者和会话取值 |
| `GameIntroductions` | `config/rules.yml` 中的介绍与赛程公告 | 主题可用后检查四节纯文本、公告高亮、单行宽度、倒计时与投票设置 |

先构造候选，再发布验证过的快照。主配置以 `CoreConfigSnapshot` 交付。加载失败保留有效状态，避免半套字段生效。区分缺键、类型错误及显式空值。缺键可继承，允许清空的说明列表用 `[]` 表示，错误类型必须报告路径。重载后新窗口读取当前快照，旧窗口点击仍须通过原所有者和上下文检查。

## 主题与参数安全

1. `ThemePalette` 为 `<primary>`、`<muted>`、`<subtle>`、`<highlight>`、`<accent>`、`<success>`、`<info>`、`<danger>`、`<special>` 提供缺省值。内置色板、品牌渐变、游戏目录颜色与世界文字背景显式定义颜色，菜单、规则和消息模板引用语义色。
2. `ThemeRenderer` 先登记标准标签和语义色，再解析 `<brand>`，最后解析前缀。因此前缀可包含品牌与样式。`<prefix:cc>`、`<prefix:admin>`、`<prefix:daily>`、`<prefix:team>`、`<prefix:spectator>`、`<prefix:event>`、`<prefix:studio>` 各自包含所需间距。使用 `<bold>` 时在强调段结束处关闭，避免后文继承。
3. `RichMessageFormat` 解析受信任模板。向 Adventure API 传组件，只有字符串接口、存量资料和协议适配才通过 `LegacyText` 转换。生产 Java 和 YAML 禁止写传统颜色字面量。日志、姓名、聊天和铁砧输入均不得作为模板解析。
4. `ComponentTemplates` 在模板节点上做一次替换。外部文本用 `Component.text`，已有组件直接传入，保留翻译参数、点击、悬停和显式样式。`MessageTemplate` 用于字符串参数。禁止在替换完成后再次解析整段文本。

```java
var line = ComponentTemplates.render(
        "<prefix:team><primary>%player% <muted>%message%",
        Map.of("%player%", Component.text(playerName), "%message%", message));
```

即使 `playerName` 包含标签或 `%message%`，输出也应保留字面值。`GuiItemLore` 先识别原始模板中的独立行标记，再插入动态行并单次展开参数。一个队伍名称里的 `%teams%` 不能新增说明行。

## 游戏展示目录与消息分区

`message.yml` 的 15 个顶层键按生命周期划分。新增文案时先确定谁读取、何时冻结、由谁提供参数。

| 范围 | 顶层键 | 约束 |
| --- | --- | --- |
| 结构 | `dont-edit-this` | 只记录版本 |
| 全局外观 | `palette`、`brand`、`prefixes` | 供主题解析器一次构建 |
| 游戏资料 | `catalog` | 由 `GameDisplayCatalog` 覆盖全部游戏 |
| 共享样式 | `presentation` | 身份、聊天、时长、世界文字与材料布局 |
| 服务器 | `server`、`admin` | 区分普通通知与管理操作 |
| 活动 | `event`、`team`、`daily`、`spectator` | 赛事、成员、排队与观战分别管理 |
| 工作室与比赛 | `studio`、`games` | 采点提示归 `studio.games.<PascalCase>`，局内文案归 `games.<PascalCase>`，共用文案归 `games.common` |
| 运维 | `logs` | 服务诊断和 `logs.games.<PascalCase>`，共享日志归 `logs.games.common` |

`catalog.games.<PascalCase>` 的键精确匹配 `GameTypeEnum.configurationName()`。目录验证 `name`、`english-name` 非空，`material` 是有效物品，`color` 引用语义色，兼容旧的 `#RRGGBB` 覆盖，`category`、`summary` 是文本。缺少单个覆盖字段时回读内置值。`MessageConfig.gameCatalog()` 发布整份目录，`MessageConfig.gameDisplay(game)` 供枚举、菜单和展示适配器读取。注册名、命令别名与模板目录名各有自己的解析入口。

### 消息键命名与迁移

- 使用领域、场景和结果描述用途。例如 `studio.session.start-failure.unpublished` 与 `games.common.start-validation.team-busy`。除规范游戏名外使用小写连字符，任何路径段都禁止数字结尾、流水号、类名或方法名转储。不同业务含义即使文字相同也可独立定制。
- `description` 写功能，`usage` 写完整命令语法。消息和文案文本使用 `%...%`，如 `%player%` 和从 1 起的 `%arg1%`。禁止 MessageFormat 位置参数。`MessageConfig.codeText` 取完整路径，`logText` 只接受 `logs.*`。玩家提示不能直接泄露异常、凭据或内部路径。
- 改名须同时更新声明、动态路径、资源与测试，并在版本步骤中明确旧值去向。`LanguageResourcesTest` 检查叶键与 Java 引用，动态键需枚举取值空间。`PresentationUnificationGuardTest` 检查目录、版本头、语义键、主题与模板契约。

## 声明式菜单

`MenuId` 声明配置路径、分页能力和物品族。`MenuLayout` 将有效配置变成窗口尺寸、内容槽、边框、固定按钮和空态位置。`GuiMenu` 绑定实际背包和点击路由。窗口应保留渲染时的布局与目标，不能用标题、图标、显示名或枚举序号推断动作。

### 按钮继承与槽位

从缺省物品开始，依次应用 `buttons.*`、适用的 `teams.buttons.*`、窗口本地字段。每层的 `states.*` 只覆盖本层声明的字段。`use:` 引用已有按钮，缺失引用在加载时拒绝。以下两个节点展示了修改局部说明时如何继承材质与标题。

```yaml
buttons:
  daily-record:
    title: "<primary>%name%"
items:
  map: {use: daily-record, lore: ["%records%"]}
```

槽位用 `[0, 1, 2]` 一类紧凑数组，按配置顺序遍历。分页先扣除固定控件，禁止空态遮挡常驻按钮。支持居中排列的菜单可用 `layout.content` 的数量映射，如 `"2": [21, 23]`，键必须等于列表长度。`MenuLayout.pageSlots` 计算尾页排列，冲突时回到完整可用列表。刷新要夹取页码、清空旧目标并重建实际槽位映射。隐藏的按钮不得响应。

### 大厅、组队和排行榜

| 消费者 | 展示目录提供 | 局部责任 |
| --- | --- | --- |
| `DailyGameMenu` | 图标、名称、分类、简介 | `buttons.daily-game-card` 的 `available`、`waiting`、`selected`、`selected-waiting` 结合队列状态 |
| `VoteMenu` | 同一份游戏资料 | `buttons.voting-game-card` 的 `available`、`selected`、`leading` 结合票数与比例 |
| `DailyRecordItem` | 游戏图标与名称颜色 | `buttons.daily-record` 和逐游戏状态，地图卡保留地图名，记录由统计服务提供 |
| `SpectateMenu` | 场地默认图标与颜色 | `spectator.styles.games.<PascalCase>` 可局部覆盖，阶段与实际观战目标独立读取 |
| `GameStudioHubGui` | 登记游戏名称和图标 | 编辑占用、地图和校验状态取自工作室 |

日常与投票卡片按路径自动继承对应按钮。只在 `daily.menus.game-selection-screen.items.games.<PascalCase>` 或 `voting.menus.ballot.items.games.<PascalCase>` 中声明差异。分类和简介按受信任组件插入。战绩按 `buttons.daily-record.states.<PascalCase>` 覆盖。`FourArena` 只在 `map-editor.games` 表示共享布局。

`DailyMenuPage` 和队伍列表使用窗口实际容量。成员选择保存 UUID 和原队伍对象，操作前复核权限、连接及目标。异步结果回到实体线程后还要核对最新请求与背包。过期界面只能丢弃反馈，不能撤销已受理的数据库写入。身份一致性见[队伍与身份](08-data-and-delivery.md#队伍与身份)。

### 玩家列表和观战

Core 与 Worker 共用 `PlayerListPresentation`、`PlayerListMenu` 和 `InventoryMenuLayout`。翻页重取名单，选择时复核目标，关闭后再确认原连接、原会话、角色和窗口所有者。旧窗口不得把选择转交新局。场地与传送交给 `SpectatorManager` 或 Worker 会话处理，详见[旁观契约](03-spectator-visibility-contract.md)。

### 地图编辑和输入

`map-editor.menus.studio-hub` 提供入口，`step-list` 呈现四页检查器，`prepare-toolbar.items` 管理指南针和画笔外观。编辑窗口绑定原草稿及配置快照。草稿被替换后，复制、删除和输入请求均须重新发起。

`AnvilInputMenu` 管理铁砧背包、占位物和回调。`AnvilInputGui` 承担地图领域校验。输入格 0 和结果格 2 由容器协议固定，输入物品名称保留真实预填值。`buttons.editor-input` 提供提示与完整说明。验证前后和关闭后复查连接、权限与原目标。Esc 返回延迟到下一实体 tick，期间出现新窗口则取消。重连、调度拒绝、领域释放和卸载都应清理原占位物并使回调失效。

### 投票刷新与包预算

同一 tick 的选票只请求一次合并刷新。`VoteManager.requestBallotRefresh` 绑定投票代次，`VoteMenu` 只重绘仍由当前持有人打开的窗口。换代、停止、封盘和揭晓都要核对过期任务。禁止每次点击触发所有库存重建。

64 个选手并发改票时分别检查参与人数、个人选择、封盘遮罩和揭晓。客户端按窗口 ID 与 `window.revision` 去重。侧栏和菜单必须使用同一轮数据，不能借缓存显示封盘票数。

## 文本与侧栏

每个本地会话拥有一个 `SpectatorFocusResolver`。优先沿用本轮有效选择，出局选手默认看本队，外部观众按所在分区、工位或 12 格内的选手自动聚焦。侧栏读取展示对象，游戏资格仍由查看者自己的 UUID 决定。观战提示让位于正在显示的玩法状态。队伍得分和至少 15 分的个人得分才触发关注提示。

`spectator.hotbar` 中索引 2 供外部观众切换分区或供出局选手跟随队友。FrostbiteConquest与BuildMart在索引 4 复用本局虚拟地图通道与像素，只按查看者更新标记。切换FrostbiteConquest地图依次查看各队和总览，BuildMart左键切换基地及资源中心，右键打开地点列表。退出时清除投影和通道发送记录。Bingo 两端都按当前查看的队卡高亮排名和任务数。

持续状态用 `CoreMessages.sendActionBar` 或 `ChampionshipPlayer.sendActionBar`，短提示用 `CoreMessages.pushToast`。合成器在最近 1.5 秒内有状态时并排显示，提示保留 2.2 秒。同类积分在相邻 1 秒内累加，正式赛显示加权值与原始分。离线或切换场地时清理 UUID 对应状态。场地公共音效走 `GameAudience.arenaSound`，旁观音量为参赛者的 55%。玩法提示音走 `GameAudience.participantSound`，只发给仍在局内的选手。按队伍或 UUID 逐个播放时须自行核对 `isGameplayParticipant`。Bingo 的完成和成线消息在 Worker 上共用一次投递，成线只响成线音，结算后仅发文字。得分提示在 250 毫秒内只允许更高优先级打断，击杀优先于队伍或高额奖励、普通奖励和微量奖励。微量提示间隔 800 毫秒，被抑制的尝试不延长间隔。

正式投票的菜单、侧栏与票数占位符共用 `VoteManager` 的计票与封盘状态。封盘期间隐藏候选票数、比例、进度条和菜单领先标记。揭晓只读截止时的结果，取消或重新投票会使旧回调失效。

`presentation.player` 统一 `prefix`、`game-label`、`inactive-name-color`、`identity`、`chat` 和 `daily-chat`。`%player%` 带参赛身份对应的颜色，`%player_name%` 是普通姓名。中性通知走 `server.player-identity`。样式不会改变资格、显隐和 Tab 名单。`DurationText` 统一计时，超过 60 秒才转为分秒显示。

`CoreSidebarManager` 为每名查看者创建 `SidebarContribution`。`ArenaSlot` 转交当前 `MatchSession`，游戏通过 `<Game>Sidebar` 只读本局。重连或切场须重新取会话。大厅从排名服务读取 `{lobby.*}`，游戏使用原生 `{...}` 字段，内置模板最多 15 行。自定义模板可经 `settings.papi-fallback` 使用外部变量。新增原生字段不会自动注册外部扩展。

离场选手的标签由 `SidelineLabels` 读取 `spectator.sideline.*`。侧栏模板用 `{viewer.status}` 决定位置，内置模板统一接在场地状态行，局内选手为空。文字套用 `spectator.status-tag`。Worker 的外部观众使用 Core 随赛局冻结的 `sidebar.viewer-status`，离场选手按[离场原因](03-spectator-visibility-contract.md#离场原因)使用同版标签。Tab 后缀使用 `spectator.tab-status`，传送菜单使用 `spectator.sideline-badge`。外部观众使用 `game.role-spectator` 和 `spectator.viewer-badge`。

`MapSidebarPresentation` 独立解析 `presentation.map-status`、`presentation.map-edit` 和发布提示，统一状态条目、分隔符、阶段与完成标记。编辑面板读取工作室快照。`SidebarConfiguration.bingoWorkerFields()` 导出共享字段，`WorkerSidebar` 使用本局数据渲染。

## 世界文字与玩法道具

`WorldTextStyles` 从 `presentation.world-text` 读取样式。按运行 profile、内置 profile、运行 defaults、内置 defaults 的优先级逐字段取值。`TextDisplayStyle` 校验朝向、对齐、行宽、阴影、背景、透明度与光照。背景可为 `native` 或 `#AARRGGBB`，两种光照同时取 -1 代表环境光，否则均为 0 至 15。样式不能改变位置、剔除边界、查看权限、所有者和清理时机。

| 展示对象 | 所有者与边界 |
| --- | --- |
| 竞速姓名、激流教学、合成盛宴工作站与看板、人机验证提示 | 场地在创建或既有更新入口应用对应 profile。保留距离、冲刺与观战显隐策略，翻译内容保留组件 |
| BuildMart 材料牌 | `MaterialDisplayFormat` 读取 `presentation.material-display` 的 `columns`、`style`、`entry`、`separator`。按正整数列数换行，`%material%` 插入翻译组件，`%count%` 取机制统计 |
| 拾取物 | `GamePickup` 统一静止或旋转展示。场地拥有资格、奖励、冷却及回收。持有说明由 `games.common.game-pickup.held-name` 组合 |
| 霜冻道具 | `FrostbiteItemPresentation` 读取 `games.FrostbiteShowdown` 的名称、描述与多行说明，保留材质、PDC、不可破坏属性和独立 UUID |
| 激光玩法菜单与物品 | `LaserGunMenu` 渲染 `laser.menus.gun-selection`，按实际槽位分页。`LaserEquipmentItems` 使用 `laser.equipment` 和 `buttons.laser-gun`。菜单外观独立覆盖，枪械材质须通过校验，子弹与近战剑的材质固定在 `LaserGunItems`。异步回调绑定本轮、角色和当前生命 |

### 追踪实体与资料分离

模式投影、实体可见性和 Tab 分别验证。Blink-Cut 只重建追踪实体，保留在线资料和签名。复活时装备在目标点应用，显身后再刷新限时发光。隐身位按查看者处理，禁止因此改变选手自己的效果。详见[旁观契约](03-spectator-visibility-contract.md)。

## 跨服任务与卡片资源

`MineHuntManifestFactory` 冻结速通猎人的侧栏、阵营、猎人等待、追踪提示和要塞广播文案。`DailyMineHuntMenu` 在 Core 上显示 `games.MineHunt.factions` 阵营菜单，按玩家、连接与本次偏好窗口处理点击。比赛开始后，Worker 只消费冻结名册和展示文本。

Core 通过 `BingoManifestFactory` 和 `MineHuntManifestFactory` 冻结本局文案与侧栏。通用展示模型 `WorldMatchPresentation` 位于 `protocol.model`。`PresentationBundle` 对按键排序、带长度的 UTF-8 数据计算 SHA-256，Worker 接收时验证摘要。运行期间不重读 Core 文件。

本次升级沿用 `CCB3` v13 的字符串映射，二进制布局、角色枚举、历史 v11/v12 解码与摘要算法不变。新局清单必须包含 `tab.waiting-status`、`tab.eliminated-status`、`sidebar.waiting-status`、`sidebar.eliminated-status` 四项成品文字，以及传送菜单的 `spectator.waiting-badge`、`spectator.eliminated-badge`、`spectator.viewer-badge`。Worker 在准入时拒绝缺项清单。两端升级前先排空旧局和待重放消息，再用新 Core 生成清单。移除 `config/message.yml` 的 `games.common.start-action-bar`、`games.common.end-action-bar`、`games.MineHunt.sidebar.runners`、`games.MineHunt.sidebar.hunters`，清单同步移除 `game.start-action-bar`、`game.end-action-bar`、`minehunt.sidebar.runners`、`minehunt.sidebar.hunters`。

| 冻结内容 | Worker 使用方式 |
| --- | --- |
| `presentation.theme.*`、`presentation.player.*` | 用 `ThemePalette.from` 恢复色板、品牌和前缀，按会话渲染身份、聊天和计时。跨服整行 `renderedJson` 保留发送端组件 |
| 任务名称、说明、胜利条件 | `BingoRuleText` 根据规则生成提示。协议 13 的 Bingo 任务携带 `display.text-version=1`、名称、行数及各行。`WorkerTaskDisplay` 解析一次供地图、菜单和完成消息复用 |
| `gui.card.*`、`gui.card-task.*` | `BingoCardMenuConfig` 冻结有效布局与任务状态。`BingoCardMenu` 按 `CardSize` 选择 3、4、5 阶布局，隐藏和锁定状态不得泄露题面 |
| `gui.spectator-controls.*` | `SpectatorControlsPresentation` 冻结卡片、传送和速度控件，0 至 8 槽位互异。保留运行时速度参数 |
| 队友与观战玩家列表 | 冻结标题、布局、按钮与完整说明。名单与资格由本局 registry 实时提供，实际操作在对应实体线程复核 |

`MessageService` 从 Core 的 `MessageConfig` 获取字符串和说明列表。Worker 使用清单中的模板，缺少必填字段或模板无效时拒绝准备。回归用例见[Bingo 开发准则](10-bingo-development.md#语言与配置迁移)。

## 认证消息与验证

AuthBridge 与 AuthProxy 在各自的 `config.yml` 读取 `messages`，共用 `BanPresentation` 和内置主题。`ban-presentation` 控制缺省原因、未知到期时间、日期格式与时区。`expiry-format: raw` 表示保留原值，`expiry-zone: system` 使用服务器时区。原因与时间只替换一次，认证消息不依赖比赛快照。

变更时依次检查默认资源、局部覆盖、显式空值、非法类型和移除覆盖后的恢复。用含标签和占位符的外部输入验证单次替换。菜单测试应实际翻页、关闭、重开并触发迟到回调。跨服变更同时检查 Core 和 Worker 的新局、重连、快照恢复与拒绝路径，区分 JUnit 结果和原生服验收。
