# 展示资源与渲染契约

ChampionshipsCore 把业务事实和视觉展示彻底分开：玩法提供状态和数值，YAML 资源定义外观与文案，渲染器按查看者生成组件。按钮外观不决定业务资格，侧栏布局不另存计分状态，远程世界对局在开局时冻结完整展示快照。

## 配置快照与加载校验

所有受管 YAML 均以 `dont-edit-this.version: 2` 开头，由 `ConfigUpgrade` 负责版本升级，完整文件归属见 [配置参考](../03-operations/01-configuration-reference.md)：

| 加载器 | 对应文件 | 校验与发布机制 |
| --- | --- | --- |
| `MessageConfig` | `config/message.yml` | 通过 `@ConfigSections` 与 `ConfigurationFields` 检查重复路径和类型，整份通过后发布 |
| `GuiConfig` | `config/gui.yml` | 在内置默认上合并覆盖，按真实继承顺序校验 `use:` 引用、槽位、材质与说明 |
| `SidebarConfiguration` | `config/scoreboards.yml` | 校验模板、15 行上限、原生字段和地图覆盖 |
| `GameIntroductions` | `config/rules.yml` | 主题就绪后校验四节纯文本、30 码点行宽、公告 `<accent>` 高亮与投票时长 |

配置重载先构造完整候选，全部通过才替换 `CoreConfigSnapshot`，失败保留旧快照不生效半套配置。缺键允许继承默认，显式清空说明列表写 `[]`。

## 语义色板与防注入插值

1. `ThemePalette` 提供九种语义色（`<primary>`、`<muted>`、`<subtle>`、`<highlight>`、`<accent>`、`<success>`、`<info>`、`<danger>`、`<special>`）；`ThemeRenderer` 先注册语义色，再解析 `<brand>`，最后解析前缀（`<prefix:cc|admin|daily|team|spectator|event|studio>`）。
2. `RichMessageFormat` 只解析受信任的配置文件模板，输出 Adventure `Component`（仅在旧字符串接口或协议适配边界经 `LegacyText` 转换）。YAML 和生产 Java 禁用传统颜色码，玩家名、聊天和铁砧输入一律不得当作模板解析。
3. 文本替换使用 `ComponentTemplates`（组件参数）或 `MessageTemplate`（字符串参数）做**单次替换**，外部输入包裹为 `Component.text`，避免参数内的 `%...%` 或标签被二次展开；`GuiItemLore` 先解析原始独立行标记再单次插值，避免队名插入多余说明行：

```java
var line = ComponentTemplates.render(
        "<prefix:team><primary>%player% <muted>%message%",
        Map.of("%player%", Component.text(playerName), "%message%", message));
```

## 游戏展示目录与消息键规范

`config/message.yml` 固定 15 个顶层分区：`dont-edit-this`、`palette`、`brand`、`prefixes`、`catalog`、`presentation`、`server`、`admin`、`event`、`team`、`daily`、`spectator`、`studio`、`games`、`logs`。

`GameDisplayCatalog` 从 `catalog.games.<PascalCase>`（精确匹配 `GameTypeEnum.configurationName()`）读取六项资料：`name`、`english-name`、`material`、`color`（语义色或 `#RRGGBB`）、`category`、`summary`，供 `MessageConfig.gameCatalog()` 和 `MessageConfig.gameDisplay(game)` 统一对外提供。

### 消息键命名与迁移

- 消息键按“领域 + 场景 + 结果”用小写连字符命名（如 `studio.session.start-failure.unpublished`、`games.common.start-validation.team-busy`），禁止以数字结尾，禁止直接把 Java 类名或方法名当键名。
- 占位符统一用 `%player%`、`%arg1%` 等命名形式，禁止 MessageFormat 位置参数；`MessageConfig.codeText` 取完整路径，`logText` 限定读 `logs.*`，玩家提示不得泄露异常栈、密钥或内部路径。
- 调整消息键时同步更新代码引用、默认资源与版本迁移步骤，并跑通 `LanguageResourcesTest` 和 `PresentationUnificationGuardTest`。

## 声明式菜单

`MenuId` 声明路径与分页能力，`MenuLayout` 计算窗口尺寸、边框、固定按钮和内容槽，`GuiMenu` 绑定当前窗口的槽位与动作路由（不靠物品标题或图标反推操作）。

### 按钮继承与槽位布局

按钮属性按“默认物品 → `buttons.*` → `teams.buttons.*` → 当前窗口局部字段”叠加（各层 `states.*` 仅覆写声明的字段），用 `use:` 引用公共按钮，缺失引用在加载期直接报错：

```yaml
buttons:
  daily-record:
    title: "<primary>%name%"
items:
  map: {use: daily-record, lore: ["%records%"]}
```

槽位使用紧凑数组 `[0, 1, 2]`（支持按元素数居中映射，如 `"2": [21, 23]`），由 `MenuLayout.pageSlots` 计算分页并避开固定按钮。核心菜单消费者：

- `DailyGameMenu`（`buttons.daily-game-card`）、`VoteMenu`（`buttons.voting-game-card`）、`DailyRecordItem`（`buttons.daily-record`）、`SpectateMenu`（`spectator.styles.games.<PascalCase>`）和 `GameStudioHubGui` 全部复用 `GameDisplayCatalog`。
- 玩家列表菜单（`PlayerListPresentation`、`PlayerListMenu`、`InventoryMenuLayout`）在 Core 和 Worker 共享，翻页重取名单并在点击和关闭时复查连接与会话；成员操作锁定 UUID 与原队伍对象。
- 地图编辑与文本输入由 `AnvilInputMenu` 和 `AnvilInputGui`（`buttons.editor-input`）管理，输入格 0 和结果格 2 固定，校验前后核对连接、权限与原草稿身份。
- 正式赛投票菜单由 `VoteManager.requestBallotRefresh` 同 tick 合并刷新，仅重绘当前仍打开的窗口；64 人并发投票时客户端按 `window.revision` 去重，封盘期间菜单、侧栏和占位符一致隐藏票数。

## 文本提示、音效、观战焦点与侧栏

- **观战焦点与快捷栏**：每个本地会话持有一个 `SpectatorFocusResolver`，出局选手默认聚焦本队，外部观众按所在分区/12 格内自动聚焦（仅决定侧栏展示，不改变查看者资格）。`spectator.hotbar` 槽位 2 切分区或跟随队友，槽位 4 在霜冻纷争与匹配赛建复用本局虚拟地图通道。
- **ActionBar、Toast 与音效**：持续状态用 `CoreMessages.sendActionBar` / `ChampionshipPlayer.sendActionBar`，短提示用 `CoreMessages.pushToast`（同 1.5 秒内并排显示、同类得分 1 秒内累加，250 毫秒内按击杀 → 高额/团队 → 普通 → 微量优先级打断，微量提示间隔 800 毫秒）。公共音效走 `GameAudience.arenaSound`（观众音量 55%），局内玩法提示音走 `GameAudience.participantSound`（仅发给有效选手）。
- **玩家样式与侧栏**：`presentation.player` 管聊天与身份格式，`DurationText` 格式化时长。`CoreSidebarManager` 通过 `SidebarContribution` 调用各游戏的 `<Game>Sidebar` 填原生 `{...}` 字段（单板上限 15 行）。离场状态标签统一由 `SidelineLabels` 读 `spectator.sideline.*`（配合 `spectator.status-tag`、`spectator.tab-status`、`spectator.sideline-badge`），地图状态与编辑板由 `MapSidebarPresentation` 渲染，远程 Bingo 侧栏字段经 `SidebarConfiguration.bingoWorkerFields()` 导出给 `WorkerSidebar`。

## 世界文字与玩法道具

`WorldTextStyles` 按“运行 profile → 内置 profile → 运行 defaults → 内置 defaults”优先级读取 `presentation.world-text`，经 `TextDisplayStyle` 校验朝向、对齐、行宽、阴影、背景和光照（`-1` 表示环境光）：

| 展示项 | 渲染与数据入口 |
| --- | --- |
| 竞速名牌、激流教学、合成盛宴看板、人机验证提示 | 场地创建或更新时套用对应 profile，保持组件翻译和原有显隐策略 |
| BuildMart 材料牌 | `MaterialDisplayFormat` 读取 `presentation.material-display`，按列数换行并插入原版材质译名 |
| 拾取物与霜冻道具 | `GamePickup`（`games.common.game-pickup.held-name`）与 `FrostbiteItemPresentation`（`games.FrostbiteShowdown`） |
| 激光菜单与装备 | `LaserGunMenu`（`laser.menus.gun-selection`）与 `LaserEquipmentItems`（`laser.equipment`、`buttons.laser-gun`），子弹与近战剑材质固定在 `LaserGunItems` |

## 跨服任务与卡片资源

Core 通过 `BingoManifestFactory` 和 `MineHuntManifestFactory` 在开局时冻结 `WorldMatchPresentation`（位于 `protocol.model`），并对排序后的键值计算 SHA-256 封装成 `PresentationBundle` 下发给 Worker，运行期间不重读 Core 磁盘文件。

协议 `CCB3` v13 的清单除主题与玩法文案外，还必须携带离场与观战展示字段：`tab.waiting-status`、`tab.eliminated-status`、`sidebar.waiting-status`、`sidebar.eliminated-status`、`spectator.waiting-badge`、`spectator.eliminated-badge` 和 `spectator.viewer-badge`，缺项时 Worker 拒绝准入。

| 冻结键前缀 | Worker 消费方式 |
| --- | --- |
| `presentation.theme.*`、`presentation.player.*` | `ThemePalette.from` 还原色板、品牌和前缀，聊天整行 `renderedJson` 保留发送端组件 |
| 任务名、说明、胜利条件 | `BingoRuleText` 生成提示，协议 13 任务带 `display.text-version=1`，由 `WorkerTaskDisplay` 一次解析供地图、菜单和聊天复用 |
| `gui.card.*`、`gui.card-task.*` | `BingoCardMenuConfig` 与 `BingoCardMenu` 按 `CardSize`（3/4/5）渲染，隐藏与锁定格不泄题 |
| `gui.spectator-controls.*` | `SpectatorControlsPresentation` 冻结 0–8 互异槽位的卡片、传送与速度控件 |
| 队友与观战玩家列表 | 冻结标题、布局和按钮文案，名单和资格由 Worker registry 实时提供 |

认证插件（AuthBridge 与 AuthProxy）在各自 `config.yml` 通过 `messages`、`BanPresentation` 和 `ban-presentation`（`expiry-format: raw` 保留原值，`expiry-zone: system` 用系统时区）渲染单次插值文案，不依赖比赛快照。
