# 展示资源与渲染契约

ChampionshipsCore 把业务事实和视觉展示彻底分开：玩法只负责提供状态与数值，YAML 资源定义外观和文案，渲染器按当前查看者生成最终组件。一个按钮可以改图标和说明，但绝不能靠它改变领取或点击资格；一个侧栏可以调整排序和颜色，但绝不能另存一份计分状态；跨服对局在开局时冻结整份展示快照，重连与恢复全程沿用同一份数据。

## 配置快照与加载校验

所有受管 YAML 配置文件都以 `dont-edit-this.version: 2` 作为基线头，默认资源存放在各自模块内，运行文件统一经 `PluginPaths` 定位。启动时由 `PluginLayoutMigrator` 预检可写文件，结构演进则通过 `ConfigUpgrade` 追加连续的增量升级步骤，确保管理员已有自定义值原样保留。完整的文件清单与归属见 [配置参考](../03-operations/01-configuration-reference.md)。

| 加载入口 | 负责的配置内容 | 发布前校验机制 |
| --- | --- | --- |
| `MessageConfig` | `config/message.yml` 中的主题色板、游戏目录、领域文案与展示样式 | 通过 `@ConfigSections` 声明消息分组，由 `ConfigurationFields` 校验重复路径、字段类型和可赋值性，整份通过后统一发布 |
| `GuiConfig` | `config/gui.yml` 中的窗口布局、共享按钮、状态样式与快捷栏 | 在内置默认配置上合并管理员覆盖，按与渲染期完全一致的继承顺序校验 `use:` 引用、槽位、材质与说明列表 |
| `SidebarConfiguration` | `config/scoreboards.yml` 中的侧栏模板、刷新策略与原生字段 | 校验板面结构、15 行上限、原生字段和地图展示覆盖，运行期按查看者和当前会话取值 |
| `GameIntroductions` | `config/rules.yml` 中的赛前规则介绍与赛程公告 | 在主题色板就绪后校验四节纯文本、公告 `<accent>` 高亮、30 码点单行宽度、倒计时与投票设置 |

配置加载和热重载一律采用“先构造完整候选，全部校验通过再原子替换”的策略，主配置统一打包为 `CoreConfigSnapshot` 发布。任何一处解析失败都会完整保留旧快照，防止半套新配置生效。加载器严格区分缺键、显式空值和类型错误：缺键允许继承默认，明确要清空说明列表时写 `[]`，遇到错误类型则直接报出配置路径。重载完成后，新打开的菜单会读取最新快照，而旧窗口上发生的点击仍须通过原所有者和上下文校验。

## 语义色板与防注入插值

1. **语义色板**：`ThemePalette` 内置九种语义色标签：`<primary>`、`<muted>`、`<subtle>`、`<highlight>`、`<accent>`、`<success>`、`<info>`、`<danger>`、`<special>`。内置色板、品牌渐变、游戏目录颜色和世界文字背景可以显式定义颜色值，菜单、规则介绍和业务消息模板则统一引用语义色，方便整套主题联动换色。
2. **解析顺序与前缀**：`ThemeRenderer` 先注册标准标签与语义色，再解析 `<brand>`，最后解析前缀标签，因此前缀内部可以直接复用品牌和样式。系统内置 `<prefix:cc>`、`<prefix:admin>`、`<prefix:daily>`、`<prefix:team>`、`<prefix:spectator>`、`<prefix:event>` 和 `<prefix:studio>` 七个前缀，且都已自带所需间距。在模板中使用 `<bold>` 时务必在强调段结束处显式关闭，防止后续文案意外继承粗体。
3. **只解析受信任模板**：`RichMessageFormat` 只用于解析配置文件里的受信任模板，直接输出 Adventure `Component`。只有对接旧字符串接口、存量资料或协议适配层时，才在边界通过 `LegacyText` 转换。YAML 资源和生产 Java 代码严禁硬编码传统颜色码；日志文本、玩家名、聊天内容和铁砧输入绝对不能送进模板解析器。
4. **单次替换防注入**：文本插值统一使用 `ComponentTemplates`（组件参数）或 `MessageTemplate`（字符串参数）在模板节点上执行**单次替换**。外部纯文本先用 `Component.text` 包装，已有组件直接传入以保留翻译参数、点击事件、悬停提示和显式样式，严禁替换完成后对整段结果做二次解析：

```java
var line = ComponentTemplates.render(
        "<prefix:team><primary>%player% <muted>%message%",
        Map.of("%player%", Component.text(playerName), "%message%", message));
```

这样即使 `playerName` 里故意写进 MiniMessage 标签或 `%message%`，渲染结果也会原样输出字面字符，不会被注入样式或二次展开。同理，`GuiItemLore` 会先识别原始模板中的独立行标记，再插入动态行并单次展开参数，避免恶意队伍名里的 `%teams%` 凭空多插出说明行。

## 游戏展示目录与消息分区

`config/message.yml` 固定包含 15 个顶层分区，按职责和生命周期清晰切分。新增任何文案前，先确认由谁读取、在什么时机冻结以及参数从哪来：

| 归属范围 | 顶层键 | 使用边界 |
| --- | --- | --- |
| 结构头 | `dont-edit-this` | 仅记录配置结构版本 |
| 全局外观 | `palette`、`brand`、`prefixes` | 供主题解析器一次性构建色板与前缀 |
| 游戏资料 | `catalog` | 由 `GameDisplayCatalog` 完整覆盖全部游戏 |
| 共享样式 | `presentation` | 玩家身份、聊天格式、时长、世界文字与材料牌布局 |
| 服务器级 | `server`、`admin` | 区分面向普通玩家的通知与管理员操作反馈 |
| 业务活动 | `event`、`team`、`daily`、`spectator` | 赛事、队伍、自由游玩与观战分别维护 |
| 编辑与玩法 | `studio`、`games` | 地图编辑采点提示归 `studio.games.<PascalCase>`，局内文案归 `games.<PascalCase>`，跨游戏公共文案归 `games.common` |
| 运行日志 | `logs` | 服务诊断日志及 `logs.games.<PascalCase>`，共享日志归 `logs.games.common` |

`catalog.games.<PascalCase>` 的键必须与 `GameTypeEnum.configurationName()` 精确一致。目录加载时会校验 `name` 与 `english-name` 非空、`material` 为有效物品材质、`color` 为语义色（也兼容 `#RRGGBB` 覆盖），以及 `category` 和 `summary` 为合法文本；单个覆盖字段缺失时自动回读内置默认值。`MessageConfig.gameCatalog()` 对外发布整份目录，`MessageConfig.gameDisplay(game)` 供游戏枚举、菜单和展示适配器统一读取。注意地图注册名、命令别名和模板目录名各有独立解析入口，不要混用展示名称。

### 消息键命名与迁移

- **语义命名**：消息键按“领域 + 场景 + 结果”组织，除规范游戏名外全部使用小写连字符（例如 `studio.session.start-failure.unpublished`、`games.common.start-validation.team-busy`）。任何路径段都不允许以数字或流水号结尾，也禁止直接拿 Java 类名或方法名充当键名。即使两处当前显示文字相同，只要业务语义不同也应独立建键，方便运营分别定制。
- **占位符与安全边界**：命令帮助用 `description` 写功能简介、用 `usage` 写完整语法。文案占位符一律采用 `%player%`、`%arg1%`（从 1 开始）这类命名占位符，禁止使用 MessageFormat 位置参数。`MessageConfig.codeText` 读取完整路径，`logText` 限定只读 `logs.*`；发给玩家的提示消息绝不能泄露异常堆栈、访问密钥或服务器内部路径。
- **同步迁移与测试**：重命名或调整消息键时，必须同步更新代码声明、动态路径拼接、默认资源和测试，并在配置升级步骤中明确旧值去向。改完后跑通 `LanguageResourcesTest`（校验叶键与 Java 引用，动态键需枚举全部取值空间）和 `PresentationUnificationGuardTest`（校验目录、版本头、语义键、主题与模板契约）。

## 声明式菜单

`MenuId` 负责声明菜单的配置路径、分页能力和物品族，`MenuLayout` 将有效配置计算成窗口尺寸、内容槽、边框、固定按钮和空态位置，`GuiMenu` 负责把具体背包与点击动作路由绑定在一起。所有窗口都必须保留渲染当时的布局和业务目标快照，禁止靠物品标题、图标材质、显示名或枚举序号去反推玩家点的是什么操作。

### 按钮继承与槽位布局

按钮属性按“默认物品 → `buttons.*` → 适用的 `teams.buttons.*` → 当前窗口局部字段”的顺序逐层叠加，每一层的 `states.*` 只覆盖本层显式声明的字段。窗口可以通过 `use:` 引用公共按钮，缺失引用会在配置加载阶段直接报错，不会拖到玩家打开界面才炸：

```yaml
buttons:
  daily-record:
    title: "<primary>%name%"
items:
  map: {use: daily-record, lore: ["%records%"]}
```

槽位使用 `[0, 1, 2]` 这样的紧凑数组并按配置顺序遍历；分页计算会先扣除固定控件槽位，避免空态图标遮挡翻页或返回按钮。支持居中排布的菜单可以在 `layout.content` 中按元素数量映射槽位（例如 `"2": [21, 23]`，键名必须等于列表长度），由 `MenuLayout.pageSlots` 计算尾页布局，若发生冲突则自动回退到完整可用槽位列表。每次刷新窗口都要重新夹取页码、清空旧目标引用并重建槽位映射，已隐藏的按钮绝不能继续响应点击。

### 大厅、组队与排行榜菜单

| 菜单消费者 | 从展示目录获取 | 菜单自身承担的局部职责 |
| --- | --- | --- |
| `DailyGameMenu` | 图标、名称、分类与简介 | 结合队列状态套用 `buttons.daily-game-card` 的 `available`、`waiting`、`selected`、`selected-waiting` |
| `VoteMenu` | 同一份游戏展示资料 | 结合票数与占比套用 `buttons.voting-game-card` 的 `available`、`selected`、`leading` |
| `DailyRecordItem` | 游戏图标与名称颜色 | 结合 `buttons.daily-record` 与逐游戏状态；地图卡保留地图名，战绩数值取自统计服务 |
| `SpectateMenu` | 场地默认图标与颜色 | 允许通过 `spectator.styles.games.<PascalCase>` 局部覆盖，场地阶段与实际观战目标独立读取 |
| `GameStudioHubGui` | 已登记游戏的名称与图标 | 编辑占用状态、地图列表与校验结果取自地图工作室 |

日常选游与正式投票卡片会按路径自动继承对应的共享按钮，因此只需在 `daily.menus.game-selection-screen.items.games.<PascalCase>` 或 `voting.menus.ballot.items.games.<PascalCase>` 下写差异项即可，分类和简介按受信任组件插入。日常战绩卡片通过 `buttons.daily-record.states.<PascalCase>` 做逐游戏覆盖；`FourArena` 仅在 `map-editor.games` 下表示共享布局。

`DailyMenuPage` 和队伍列表按窗口实际容量分页。成员操作界面会锁定目标 UUID 与原队伍对象，点击执行前复核权限、当前连接和目标状态；异步写入完成后回到实体线程，还要再次检查最新请求与当前打开的背包——过期界面只能静默丢弃 UI 反馈，不能反手去撤销已经受理的数据库写入，详见 [队伍与身份](08-data-and-delivery.md#队伍与身份)。

### 玩家列表与观战菜单

Core 与 Worker 共用 `PlayerListPresentation`、`PlayerListMenu` 和 `InventoryMenuLayout` 来展示队友和观战名单。翻页时会重新拉取最新名单，点击选择时复核目标资格，关闭窗口后再校验原连接、原会话、角色与窗口归属，杜绝旧局窗口把点击转交给新局。实际场地切换与观众传送统一交给 `SpectatorManager` 或 Worker 会话执行，详见 [旁观、实体显隐与 Tab 契约](03-spectator-visibility-contract.md)。

### 地图编辑与铁砧输入

地图工作室的入口位于 `map-editor.menus.studio-hub`，四页检查器由 `step-list` 呈现，指南针和画笔外观由 `prepare-toolbar.items` 定义。编辑窗口严格绑定原草稿对象和配置快照，一旦草稿被替换，所有复制、删除和文本输入请求都必须重新发起。

文本输入由 `AnvilInputMenu` 管理铁砧容器、占位物品和回调，业务校验交给 `AnvilInputGui`。容器协议固定了输入格 0 和结果格 2，输入物品名称保留真实预填值，提示与说明由 `buttons.editor-input` 提供。校验前后和窗口关闭后都会复核连接、权限和原草稿目标；按 Esc 返回上一级菜单会延后到下一实体 tick 执行，若期间已经打开新窗口则取消返回。断线重连、调度拒绝、草稿释放和插件卸载时，都必须清理占位物并让未执行回调失效。

### 投票刷新与发包预算

正式赛投票存在 64 人并发改票的高峰，绝对不能每收到一次点击就全服重建背包。`VoteManager.requestBallotRefresh` 会把同一 tick 内的多次选票变动合并成一次刷新并绑定投票代次，`VoteMenu` 只重绘当前仍由原持有人打开的窗口；换代、停止、封盘和揭晓时都会过滤过期任务。客户端侧按窗口 ID 与 `window.revision` 去重。投票菜单、侧栏和占位符全部共享 `VoteManager` 的实时计票与封盘状态，封盘期间一致隐藏候选票数、占比、进度条和领先标记，揭晓只读取截止快照，避免缓存泄票。

## 文本提示、音效、观战焦点与侧栏

- **观战焦点与快捷栏**：每个本地会话持有一个 `SpectatorFocusResolver`，优先沿用查看者本轮的有效选择；淘汰选手默认聚焦本队，外部观众按所在分区、工位或 12 格内的选手自动聚焦。焦点只决定侧栏展示谁的数据，不会改变查看者自身的资格，且观战提示让位于当前正在显示的玩法状态（仅队伍得分和至少 15 分的个人得分触发关注提示）。`spectator.hotbar` 槽位 2 供外部观众切分区或出局选手跟随队友；槽位 4 在霜冻纷争与匹配赛建中复用本局虚拟地图通道与像素，仅按查看者刷新标记（霜冻纷争依次切换各队和总览，匹配赛建左键切基地与资源中心、右键开地点列表），退场时清除投影和通道记录。Bingo 两端都按当前查看的队卡高亮排名与任务数。
- **ActionBar、Toast 与音效节流**：持续状态走 `CoreMessages.sendActionBar` 或 `ChampionshipPlayer.sendActionBar`，短时反馈走 `CoreMessages.pushToast`。合成器在最近 1.5 秒内有持续状态时会把短提示并排显示，短提示默认保留 2.2 秒；同类得分在 1 秒内自动累加（正式赛同时显示加权分和原始分），玩家离线或换场时清理对应 UUID 状态。得分提示在 250 毫秒内只允许更高优先级打断（击杀 → 队伍/高额奖励 → 普通奖励 → 微量奖励），微量提示间隔 800 毫秒且被抑制的尝试不会延长间隔。场地公共音效通过 `GameAudience.arenaSound` 播放，观众音量为参赛者的 55%；玩法专属提示音走 `GameAudience.participantSound` 且只发给仍在局内的选手（若按队或 UUID 逐个播放，调用方须自行核对 `isGameplayParticipant`）。Worker 上的 Bingo 完成与成线消息共用一次投递，成线时只播成线音，进入结算后仅发文字。
- **玩家身份样式与侧栏**：`presentation.player` 统一配置 `prefix`、`game-label`、`inactive-name-color`、`identity`、`chat` 与 `daily-chat`；`%player%` 带参赛身份色，`%player_name%` 为纯姓名，中性通知走 `server.player-identity`。时长格式化统一使用 `DurationText`（超过 60 秒才转为分秒）。`CoreSidebarManager` 为每位查看者构建 `SidebarContribution`，由 `ArenaSlot` 委托当前 `MatchSession` 再交给各游戏的 `<Game>Sidebar` 填充原生 `{...}` 字段（内置模板上限 15 行，大厅读 `{lobby.*}`，自定义模板可通过 `settings.papi-fallback` 接入外部变量，但新增原生字段不会自动注册成 PAPI 扩展）。
- **离场标签与地图状态板**：离场选手的状态文字由 `SidelineLabels` 读取 `spectator.sideline.*` 并套用 `spectator.status-tag`，侧栏通过 `{viewer.status}` 定位（内置模板统一接在场地状态行，局内选手为空），Tab 后缀取 `spectator.tab-status`，传送菜单取 `spectator.sideline-badge`；外部观众则使用 `game.role-spectator`、`spectator.viewer-badge` 以及 Core 随清单冻结的 `sidebar.viewer-status`。地图状态与编辑面板由 `MapSidebarPresentation` 读取 `presentation.map-status`、`presentation.map-edit` 和发布提示统一渲染；远程 Bingo 的共享侧栏字段经 `SidebarConfiguration.bingoWorkerFields()` 导出，由 `WorkerSidebar` 结合本局数据渲染。

## 世界文字与玩法道具

`WorldTextStyles` 从 `presentation.world-text` 读取世界悬浮文字样式，并按“运行 profile → 内置 profile → 运行 defaults → 内置 defaults”的顺序逐字段回退。`TextDisplayStyle` 负责校验朝向、对齐、行宽、阴影、背景、透明度和光照：背景支持 `native` 或 `#AARRGGBB`，两种光照同时为 `-1` 表示使用环境光，否则均须落在 `0` 到 `15`。样式层绝不能改变实体位置、剔除边界、查看权限、所有者和清理时机。

| 展示对象 | 渲染入口与所有权边界 |
| --- | --- |
| 竞速名牌、激流教学、合成盛宴工作站与看板、人机验证提示 | 场地在创建或既有更新入口套用对应 profile，保留原有距离、冲刺和观战显隐策略，翻译内容保留为组件 |
| BuildMart 材料牌 | `MaterialDisplayFormat` 读取 `presentation.material-display` 的 `columns`、`style`、`entry`、`separator`，按正整数列数换行，`%material%` 插入原版翻译组件，`%count%` 取机制统计 |
| 场地拾取物 | `GamePickup` 统一静止或旋转展示，资格、奖励、冷却与回收归场地所有，持有说明由 `games.common.game-pickup.held-name` 组合 |
| 霜冻决斗道具 | `FrostbiteItemPresentation` 读取 `games.FrostbiteShowdown` 的名称、描述与多行说明，完整保留材质、PDC、不可破坏属性和独立 UUID |
| 激光菜单与装备 | `LaserGunMenu` 按实际槽位分页渲染 `laser.menus.gun-selection`，`LaserEquipmentItems` 读取 `laser.equipment` 和 `buttons.laser-gun`；菜单外观可独立覆盖，枪械材质须通过校验，子弹与近战剑材质固定在 `LaserGunItems`，异步回调绑定本轮、角色与当前生命 |

### 追踪实体与资料分离

模式投影、实体可见性和 Tab 名单在协议层彼此解耦。Blink-Cut 瞬移只重建客户端追踪实体，不会移除或改动 Tab 在线资料和皮肤签名；复活时在目标点完成装备应用，显身后再施加限时发光效果；隐身状态位按查看者单独计算，绝不反过来改动选手自身的药水或状态，详见 [旁观、实体显隐与 Tab 契约](03-spectator-visibility-contract.md)。

## 跨服任务与卡片资源

Core 侧的 `BingoManifestFactory` 和 `MineHuntManifestFactory` 在远程对局创建时把本局所需的全部文案、侧栏和菜单模板冻结成通用展示模型 `WorldMatchPresentation`（位于 `protocol.model`）。`PresentationBundle` 对按键排序、带长度前缀的 UTF-8 数据计算 SHA-256 摘要随清单下发，Worker 接收时先验摘要再解析，对局期间不再读取 Core 磁盘文件。对于速通猎人，Core 的 `DailyMineHuntMenu` 负责展示 `games.MineHunt.factions` 阵营选择界面并按玩家、连接和偏好窗口处理点击，开赛后 Worker 只消费冻结的名册与文本。

`CCB3` 协议清单除基础主题与玩法文案外，还必须携带 7 项离场与观战成品展示字段：`tab.waiting-status`、`tab.eliminated-status`、`sidebar.waiting-status`、`sidebar.eliminated-status`、`spectator.waiting-badge`、`spectator.eliminated-badge` 和 `spectator.viewer-badge`。如果清单缺少必填字段或模板校验失败，Worker 会在准入阶段直接拒绝准备；升级两端展示字段前应先排空旧局和待重放消息，再由新 Core 生成清单。

| 冻结键前缀或内容 | Worker 侧消费方式 |
| --- | --- |
| `presentation.theme.*`、`presentation.player.*` | 通过 `ThemePalette.from` 还原色板、品牌和前缀，按本局会话渲染身份、聊天与计时；跨服整行 `renderedJson` 保留发送端原始组件 |
| 任务名称、说明与胜利条件 | `BingoRuleText` 在 Core 侧根据模式生成提示；清单中的 Bingo 任务携带 `display.text-version=1`、名称、说明行数与各行文本，由 `WorkerTaskDisplay` 解析一次后供地图、菜单和完成消息共用 |
| `gui.card.*`、`gui.card-task.*` | `BingoCardMenuConfig` 冻结有效布局和任务状态，`BingoCardMenu` 按 `CardSize`（3、4、5 阶）选布局，隐藏与锁定格严禁泄露题面内容 |
| `gui.spectator-controls.*` | `SpectatorControlsPresentation` 冻结卡片、传送和速度控件（0 至 8 槽位互异），并保留运行时速度参数 |
| 队友与观战玩家列表 | 冻结标题、布局、按钮和完整说明；具体名单与操作资格由 Worker 本局 registry 实时提供，并在目标实体线程复核 |

Core 的 `MessageService` 从 `MessageConfig` 读取字符串和说明列表，Worker 只消费清单中的冻结模板，相关配置与回归核对方式见 [Bingo 语言与配置迁移](10-bingo-development.md#语言与配置迁移)。

## 认证消息与展示验证

AuthBridge 与 AuthProxy 各自读取自己 `config.yml` 中的 `messages` 分区，共用 `BanPresentation` 与内置主题，不依赖比赛快照。封禁展示由 `ban-presentation` 控制默认原因、未知到期文案、日期格式和时区（`expiry-format: raw` 保留原值，`expiry-zone: system` 使用服务器系统时区），封禁原因与到期时间同样只做单次插值替换。

修改任何展示资源或渲染逻辑后，建议按以下清单核对：

1. 依次验证默认资源、局部覆盖、显式空值 `[]`、非法字段类型以及移除覆盖后能否正确回退。
2. 构造包含 MiniMessage 标签和 `%...%` 占位符的玩家名、队名或聊天内容，验证单次插值不被二次展开。
3. 菜单改动要实际演练翻页、关闭、重开并触发迟到异步回调，确认不会把旧窗口状态写进新窗口。
4. 跨服展示改动必须同时在 Core 和 Worker 上验证新局准入、重连恢复、快照复用与缺项拒绝路径，并将 JUnit 单测结论与原生服务端验收分开记录。
