# 开发指南

在仓库根目录操作，先确认分支、工作区改动、涉及的模块以及用户要求保留的行为。新功能沿用已有入口，重构时把调用方、注册、资源、测试和文档一起改完。具体行为以当前注册表、默认资源与实现为准。

## 按任务选择入口

| 任务 | 先读 | 重点检查 |
| --- | --- | --- |
| 新游戏、地图、分区、规则介绍 | [游戏接入与地图开发](14-game-integration.md) | 21 个注册项、玩法类型、正式轮次、DAILY、编辑与发布 |
| 高频事件、后台计算、监听器、配置重载 | [移动与性能](15-match-lifecycle.md#移动路由与高频任务)、[热重载](15-match-lifecycle.md#热重载与卸载) | 线程、事件优先级、资源归属、增量加载与重启边界 |
| 倒计时、比赛状态、停赛、重连 | [比赛生命周期](15-match-lifecycle.md) | 受理、准入、轮间交接、迟到回调、结果与恢复 |
| 队伍、登录、离线建档、改名 | [玩家 UUID 契约](04-player-uuid-contract.md)与[队伍与身份](16-data-and-delivery.md#队伍与身份) | 当前连接、持久 UUID、替补、并发和冲突 |
| 地图保存、删除、重命名 | [地图编辑](../02-games/03-map-editing.md)与[地图改名契约](05-map-rename-contract.md) | 原配置对象、文件与世界、事务和回滚范围 |
| 正式积分、日常战绩、数据库升级 | [数据一致性与交付](16-data-and-delivery.md) | 重放、事务边界、榜单快照、迁移与回退 |
| 行为资格、观赛、隐身、Tab 或网络包 | [旁观契约](03-spectator-visibility-contract.md) | 角色、实体线程、双向显隐、客户端呈现 |
| 消息、GUI、世界文字和跨服显示 | [界面与资源](17-presentation-resources.md) | 缺省值、槽位、点击归属、模板与共享字段 |
| Bingo 题库、判题、计分与跨服交接 | [Bingo 开发准则](18-bingo-development.md)、[回归与排障](../05-validation/07-bingo-regression.md) | 开局快照、观察基线、规则胜者、事件重投、语言升级和世界换新 |
| 测试、代码评审和发布 | [测试组织](02-testing.md)、[评审清单](16-data-and-delivery.md#合并前的评审清单)、[隔离回归](../05-validation/06-lifecycle-regression.md) | 失败复现、验证范围、制品与运行状态 |

## 开发顺序

1. **确定行为。** 写出触发入口、前置条件、成功结果和失败后的状态。定位保存这份状态的对象，并检查所有生产调用方、测试、资源文件与外部协议。修缺陷时先让测试或隔离环境稳定复现。
2. **明确所有权。** 按游戏、地图定义、运行副本、场次、玩家连接或持久身份选择状态的生命周期。列出哪些工作必须撤销，哪些必须等待确认，哪些请求在换局、掉线或重载后应当失效。
3. **从数据到调用方一起改。** 业务规则落在领域实现。命令、菜单、占位符和网页读同一结果。删除旧字段、别名与重复支路前，核实运行配置和持久数据是否仍在使用，完成明确迁移。只对确实存在的外部契约保留有测试的兼容读取。
4. **设计失败路径。** 在改变外部状态前检查输入、容量、角色和归属。多副本启动失败撤回本次全部操作。异步完成回到正确线程后核实请求身份再发布。清理一项失败继续清理其他项，同时保留失败原因。
5. **验证与交付。** 按改动范围组合单元、数据库、原生服和客户端验证。检查资源中的实际键、默认值和自定义覆盖。更新指南和回归步骤，记录尚未覆盖的场景与需要生效的实例。

## 找到需要修改的代码

| 功能 | 所在位置 |
| --- | --- |
| 比赛协议、manifest、命令和事件 | `shared/common` |
| 不依赖 Bukkit 的 Bingo 判题和计分 | `bingo/bingo-rules` |
| Core/Worker 共用的 Bukkit 行为、玩家呈现和调度 | `shared/platform-bukkit` |
| Redis 连接、发布与消费 | `shared/redis` |
| 远程 Bingo 会话、世界和命令 | `bingo/bingo-worker` |
| 宿主接口、游戏契约、身份事件与测试租约 | `core/core-spi` |
| 地图接口、赛程、队伍、DAILY、通用命令和持久化 | `core/core-runtime` |
| 具体游戏、地图编辑流程、蓝图命令和游戏占位符 | `core/core-games` |
| Bukkit 入口、生命周期装配、插件描述和最终打包 | `core/core-plugin` |
| 登录准入和 UUID 资料同步 | `auth/auth-proxy`、`auth/auth-bridge` |
| 可丢弃环境的压力插件 | `bingo/bingo-loadtest` |
| 协议客户端、resident 和测试驱动 | `harness/protocol-client`，独立运行 Node 测试 |

`core/core-games` 依赖 `core/core-runtime`，两者都依赖 `core/core-spi`。AuthBridge 只通过 SPI 查询测试租约、确认登录和接收身份事件。装配模块通过 `GameRegistry`、`CommandContributor` 和 `PlaceholderContributor` 接入游戏。运行时不引用具体玩法。游戏名和阶段名通过 `GameLabels` 加载，运行时的 `ConfiguredGameLabels` 在每次读取时使用最新语言配置。为兼容 CCAntiCheat，`ChampionshipsCore` 保留根包入口，`api.team` 仅由运行时提供。

`core/core-plugin` 保留 `plugin.yml`，从运行时打包默认配置、消息、Bingo 语言文件和数据库脚本，从游戏模块打包地图模板、蓝图和游戏资源。最终制品为 `core/core-plugin/target/ChampionshipsCore-1.3-SNAPSHOT.jar`。各模块生产包独占，单元测试放在生产包所属模块。跨模块装配测试放在插件的根包或 `integration` 包。

`ChampionshipsCore` 为每次启用创建 `CoreServices`。`LifecycleGraph` 按依赖启动服务。配置加载后构造管理器，构造完成后 `isLoaded()` 为真。数据库异步就绪后在主线程激活其余服务。`GameManager.load()` 同步注册地图、Bingo 卡池和建材蓝图。下游服务可以直接读取定义。地图按名称统计，初始世界恢复按实例等待。

在线玩家恢复后，`CoreServices.awaitStartupReadiness()` 等待全部初始地图操作。启用 Redis 时还会等待连接和远程 Bingo 首次激活。这两项共享 10 秒超时，超时后记录降级警告，后台连接重试继续，地图等待不受影响。主线程核对启用代次后开放准入，处理排队的改名请求，最后输出含总耗时的 `[Bootstrap] 启动 | 加载完成`。需要确认登录准入时读取 `isBootstrapReady()`。停服先撤回远程大厅并关闭输入菜单，再按实际启动的逆序释放服务。管理器构造时显式传入所需服务。静态单例入口仅供外部插件使用。所有模块的生产 Java 文件（含注释）禁止汉字，显示文本使用语言资源。移动包后删除空目录。

Core 每个游戏以 `games/<game>/` 为功能边界。根目录的 Manager 注册地图和创建实例。`config/` 读取地图选项，`runtime/` 管理场地、回合、事件和清理，`model/` 保存模型，`geometry/` 处理空间算法，`mechanics/` 实现游戏机制。按需要创建子包，无需为空的职责建目录。Riptide 另有 `course/` 负责关卡池与生成，`editor/` 负责建筑草稿和试玩。游戏模型放在所属游戏内，共享的游戏类型、运行模式和阶段位于 `spi/game/`，对局配对模型位于 `core/schedule/model/`。模型按所属领域组织，禁止放入通用的 `api/object/` 包。

Laser 类游戏统一使用中立的 `games/laser/` 枪械包。`model/LaserGun` 定义枪械数值，`runtime/LaserWeaponState` 管理每个对局的弹药、换弹、连射及射击截止时间，`mechanics/LaserShotEngine` 负责射线检测和霰弹合并，`presentation/` 负责枪械物品、弹药显示、激光、开镜与击杀反馈。接入方式及生命周期见 [Laser 枪械接入](../03-reference/02-laser-weapons.md)。

新增玩法时在 `GameTypeEnum` 和 `GameModule` 登记类型与构造方法，接入对应地图 Manager 和 prepare 流程。`GameManager` 按枚举构造唯一的管理器表。游戏模块内的已知玩法用 `manager(GameModule.BINGO)` 这样的类型化查询，动态选择用 `getAreaManager(game)`。远程 Bingo 由 `RemoteBingoSlots` 管理一次性场地，预留、交接与释放均核对具体实例。

生产实现放各模块的 `src/main/java`，JUnit 与夹具放 `src/test/java`，与被测类同包。运行中的测试会话和 LoadTest 插件属于运行功能。包迁移同步检查 package、import、反射名、资源、工具和文档，并用 clean build 清理旧 class。

## 命令与权限

权限节点在 `ChampionshipPermissions` 定义，`plugin.yml` 声明，具体含义见[命令参考](../03-reference/01-commands.md)。修改命令时查根分发、子命令、别名、帮助、用法、补全、控制台能否执行和图形入口。游戏名复用 `GameTypeEnum.fromCommand` 与 `commandName()`，不在各命令维护第二份别名。

- `cc.player`、`cc.admin`、`cc.test`、`cc.test.automation`、`cc.refuge` 分别控制玩家入口、管理、手动测试准备、自动化测试与裁判例外。管理员不自动获得测试会话与租约权限。
- 打开菜单时检查访问权，点击和延迟执行时复核原连接、权限、窗口、目标和当前状态。Tab 补全只作建议，实际执行仍验证参数与业务条件。权限、准入与玩法资格分别校验。
- 后台修改先报告受理或等待。操作成功的消息要与真正成功的阶段一致。失败反馈给出可操作的原因，日志保留异常与请求标识。禁止输出密钥、签名租约、完整连接串或用户凭据。

## 坐标配置

持久化的是坐标值和世界标识。读取时先得到 `ConfiguredLocation`，使用坐标时再解析为 Bukkit `Location`。解析不加载世界。未加载的世界可以暂时为 null，传送前必须确认其已加载。配置中不要写 `==: org.bukkit.Location`，也不要将 Bukkit `Location` 直接交给 `configuration.set`。

单个点使用原始 YAML 节，下面是一个示例。

```yaml
spawn:
  world: arena
  x: 10.5
  y: 80
  z: -20.5
  yaw: 90
  pitch: 0
```

`world_key: minecraft:arena` 也可明确指向世界 key。坐标列表沿用 `world:x:y:z:yaw:pitch`。方块选区的 Vector 和只含整数的方块坐标不是出生点，不需要附加朝向。

```java
ConfiguredLocation point = ConfiguredLocation.read(configuration.get("spawn"));
point.requireWorld(configuredWorld); // 需要限制地图世界时检查
Location target = point.resolve(id -> LocationConfig.resolveWorld(server, id));
LocationConfig.write(configuration, "spawn", player.getLocation());
```

地图配置的单点字段使用 `@ConfigOption ConfiguredLocation`。公开的 `Location` getter 调用 `resolveLocation`，每次返回绑定到当前世界的新对象。编辑时通过 setter 调用 `captureLocation` 写回。列表校验使用 `ConfiguredLocation.read` 和向量运算，避免在加载配置时查找世界。依赖方块、真实掉落或世界高度的校验留到场地挂载后执行。

简单运行时读取使用 `LocationConfig.readLocation(value, server)`。列表写入使用 `LocationConfig.asString(location)`。这些入口统一校验数值和朝向为有限数。保存未加载世界的点时，`LocationConfig.write` 会保留原配置的世界标识。新增配置字段通过 `ConfigOption` 和 `ConfigurationValueReader` 加载，不在每个游戏中复制字符串解析器。全局与地图配置使用同一字段加载器，完成整份文档的转换后再发布字段。缺少覆盖值时读取内置默认或字段初值，删除可选点不会继续保留旧传送目标。非法列表项、非有限数字、整数位置的小数和溢出必须报错，不悄悄过滤或截断。

当前 Frostbite 配置为 v2，出生点和补给点都使用完整坐标字符串。导入地图时先把 `x y z [yaw]` 转成上述格式，再校验和发布。运行代码不自动猜测旧格式。

## 配置字段归属

Core 数据路径统一从 `RuntimePlugin.paths()` 取得。目录结构见[资源目录](../02-games/03-map-editing.md#资源目录)。`PluginLayoutMigrator` 在服务装配前迁移旧文件，目标已存在时保留两份供运营核对。仅在世界已发布、地图配置逐字节相同的情况下清理匹配的旧投影，保留差异文件和未知内容。尚无模板的旧服务器须先执行[地图离线迁移](14-game-integration.md)，已迁移世界无需再次复制。

内置 YAML 使用 `dont-edit-this.version`，主配置 v26、侧栏和介绍 v1、Bingo 全局配置 v3。v25 升级保留已有 SQLite 数据库路径，新库默认 `state/championships.db`。游戏配置使用枚举名，包括 `FrostbiteFrenzy` 和 `FrostbiteConquest`。命令标识与模板目录名独立。正式地图列表优先读取枚举名，只有缺失时才读取命令名。侧栏和 Bingo 兼容旧版本键。

每个游戏在 `config/rules.yml` 中使用唯一的 `GameTypeEnum.commandName()` 键。`ConfigurationManager` 先验证全部游戏介绍，其他配置成功后再发布新快照。远程 Bingo 在创建 manifest 时冻结相同的介绍。新增游戏时同步更新模板和展示契约。

一个 YAML 文件可以通过 `@ConfigSections` 显式声明多个静态字段分组，`ConfigurationFields` 是加载、保存及校验工具共用的 schema 入口。分组不单独读文件或重载，全部字段先转换校验再发布。重复路径、分组中的实例字段和 final 配置字段在赋值前拒绝。分组沿用已有缺省回退、显式空值、颜色及坐标转换，不改变 YAML 键或用户自定义值。

`MessageConfig` 拥有 message.yml 的文件版本、加载及重载，游戏、管理、编辑器、赛程等消息分别由同包的 `*Messages` 类持有。调用方引用实际字段所属组，不保留旧静态字段别名。字段 schema 检查及测试恢复必须沿用 `ConfigurationFields`，不能只反射 MessageConfig 的直接字段。代码模板、玩家身份、材料和世界文字样式通过同一不可变展示快照替换。Core 向 Worker 冻结展示字段。各模板的缺省和版本规则见[界面与资源](17-presentation-resources.md#跨服任务与卡片资源)。协议 12 的任务富文本必须完整，不能在 Worker 重新猜测。

## 持久化和公共服务

SQL、连接池、schema 迁移和 DAO 位于 Core 的 `database/`。按 player、team、rank、daily、bingo 和 map 分包。玩法、命令和菜单调用持久化入口，不执行 SQL、不持有 JDBC 连接。地图改名通过 `MapRecordRenameTransaction` 协调数据库提交与文件/运行时回滚。增加地图标识列时同时更新 `MapRecordRenameMigration`。

数据库 IO 不运行在玩家或服务器 tick 线程。沿用管理器现有写入队列和缓存刷新，不另建线程池绕过顺序保证。Redis 传输逻辑归共享 Redis 模块。Core 的 RedisManager 只协调插件生命周期和业务订阅。

两端共用的玩家装备、效果、传送和 UI 行为应进入平台层，纯判题进入引擎，协议值进入 common。仅某个游戏需要的算法保留在该游戏中。公共服务按职责复用现有入口。`CoreMessages` 管理 Core 身份与消息，`LegacyText` 管理共享文本，`TeleportPositions` 管理传送位置几何，`TeamColors` 管理共享颜色，`LogText` 管理日志标签和时间，`AuthIdentity` 管理共享 UUID 校验。其账户接口校验 Bridge 的用户名规则，实际登录校验使用原版 UUID 算法，不把账户命名限制加到已经由服务器接受的登录档案上。禁止新增万能工具类或只转发到这些入口的兼容包装。

开局通过 `GameStartService`、`GameAdmission` 和 `ScheduleManager` 协作。场地执行留在 `BaseGameInstance` 及所属玩法，单局状态随 `GameRun` 更替。禁止把比赛分配、队伍缓存、计分、计时条或观赛身份复制到命令与 GUI。涉及排名和日常战绩时先核对[写入边界](16-data-and-delivery.md#先确定写入边界)。

## GUI 与语言配置

Core 生产 Java 源码不包含中文，包括注释。玩家提示、命令说明、编辑器文案和日志文本放在 `config/message.yml`。菜单结构与按钮文案继续由 `config/gui.yml` 管理，赛前介绍由 `config/rules.yml` 管理，赛程消息由 `config/schedule-message.yml` 管理，地图只持有场地和机制配置。`config/message.yml` 的 `code-text` 按类名和调用入口分组，使用 `MessageConfig.codeText(key, arguments...)` 读取。`%arg1%`、`%arg2%` 等表示原调用的动态参数，参数只替换一次。此入口保留原始颜色编码，由调用方沿用既有颜色转换方式。缺少覆盖键时使用内置默认，显式空字符串保留。配置重载原子替换文本表，删除覆盖键会恢复默认。新增文案优先使用有明确含义的键，不在 Java 中加入中文兜底。

旁观和显隐必须遵守 [旁观契约](03-spectator-visibility-contract.md)。UUID 是持久身份，Player/Entity 只代表当前连接。身份边界见 [UUID 契约](04-player-uuid-contract.md)。不要在整理包或提取方法时扩大游戏资格、隐藏策略或线程访问范围。

详见[界面、语言与展示资源](17-presentation-resources.md)。修改菜单时同时检查默认资源、稀疏覆盖、有效槽位、过期点击、回程以及语言热重载。

## 清理与兼容性

配置审查区分可运营内容与固定契约。语言模板、GUI 布局和文字实体样式由各自资源拥有。Minecraft 调色板编号、原生字体语法、材质/注册表标识、坐标计算、权限节点、身份枚举和协议版本保持代码或权威数据定义。Bingo 地图数量的阴影/正文绘制只由平台 `TaskCellLayout.drawAmount` 实现，Core/Worker 不再复制像素偏移和 `§<palette>;` 协议。聊天 `&f` 是已有授权颜色解析的初始状态。普通玩家原组件不经此路径，不能为文案清理放宽权限。动态队伍颜色读取队伍数据，默认调色板与无法解析时的原生白色属于身份映射。日志、异常及压测状态字段是运维诊断。压测命令的固定反馈归其 config.yml messages，部署仍保留 disabled 后缀和 auto-start=false。

删除兼容分支前检查调用方、默认资源和实际运行配置。需要迁移的配置应明确更新版本与部署文件，保留自定义值和发布状态。不要保留无人使用的转发类、旧方法别名或旧配置猜测。数据库 schema 的历史迁移仍负责升级已有数据，不能因为当前安装已迁移就删除。

删除方法前核对源码与测试调用，以及 Bukkit 监听器、命令描述符、调度注册、反射、序列化和旧配置兼容入口。只合并共用同一契约的实现。正式赛地图解析与固定轮次轮换归 `FormalEventMapResolver`，日常计时前三名归 `DailyRecordEntry.podium`，内存榜单与 DAO 共用排序，不另写同分规则。抽取方法时让算法和 I/O 各有入口。只开放跨包调用需要的类型和成员，其他细节保持 private 或包内可见。移动源码后同步 package、import、反射类名、源码检查路径、工具和文档。不要为了测试把运行时内部状态全部公开。

## 格式、测试和交付

Java 使用 UTF-8、LF、四空格缩进，以 Google Java Format 1.33.0 的 AOSP 样式为准。从仓库根运行下列命令，按范围选择 Maven 模块。

```bash
scripts/format-java.sh
scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-docs.py
python3 scripts/check-spectator-contract.py --strict
mvn -B -ntp -pl core/core-plugin,bingo/bingo-worker -am clean package
```

Java 格式脚本只处理 Maven 模块的生产和测试源码。首次缺少工具时会下载固定版本并核对摘要。维护脚本及用法见 [脚本指南](../../scripts/README.md)。Python 脚本使用 Python 3.11 或更高版本和标准库。格式检查使用 Ruff 0.11.13，执行 `ruff format --check scripts`，配置由根目录 `pyproject.toml` 管理。生产源码放 `src/main/java`，JUnit 和测试夹具放 `src/test/java`。测试与被测类同包。多个包共用的夹具放测试源码的 support 包。

测试按独立行为和失败路径组织，公共算法由所属模块验证，调用模块覆盖接入、角色与生命周期。用例设计、昂贵规划的复用和隔离规则见 [测试指南](02-testing.md)。

按改动范围选择 reactor 模块并带上 `-am`。共享行为须同时检查 Core 与 Worker 的实现、资源、运行配置和测试。包移动需要 clean build，以免旧包的 class 残留在交付 JAR。涉及原生发包、反射或 Folia 线程的行为另按对应契约做原生验证。

交付前逐项检查[数据、评审与发布](16-data-and-delivery.md#发布验收和回退)，按[插件升级](../../README.md#插件升级)区分平台更新方式。配置版本和对应制品同批交付。仅改文档时运行文档检查，无需打包、部署或重启。

`scripts/` 只保存持续维护的开发检查、只读审查和运维脚本，`docs/` 保存入门、玩法、参考、开发与验证指南。一次性导入、旧资源迁移、地图预置制作、离线模拟及其报告、预览和缓存放在 `/tmp`。任务完成后清理，不重新建立历史工具目录。插件运行只依赖各模块的生产代码和资源，不依赖这些开发脚本。

## 文档维护

- 使用指南说明当前行为、适用范围、操作步骤和配置含义。开发契约说明职责与不变量。验证指南说明输入、方法、期望结果和证据范围。
- 直接描述最终状态。具体问题、前后对比、提交记录和单次验收结果写入 PR 或临时报告。长期文档不保留更新流水账。
- 同一规则选择一处完整说明，其他文档通过链接引用。版本、命令与数值核对实现和默认资源，并明确区分默认值、可配置值与固定约束。
- 仍受支持的兼容格式和迁移步骤属于当前行为，保留其触发条件、边界与操作要求。删除说明前确认代码及实际配置已不依赖它。
- 使用仓库相对路径或服务端标准目录。示例服务名、数据库凭据、地图和玩家名称明确为示例。不提交个人工作目录或私有服务地址。
- 移动、合并或删除文档时同步索引、模块 README 和章节链接，检查本地目标与标题锚点。提交前运行 `python3 scripts/check-docs.py` 校验链接、路径、类名、配置键和游戏显示名。文档检查无需运行 Maven 或投放更新包。

## 世界按需加载与隔离编辑

Core 的 `config.yml` 在 `world-virtualization` 下提供三个选项。启动时 `lazy-arena-loading` 默认为 `false`，保持预加载。启用后只配置大厅，登记场地加载方式，在开赛、赛程占用、世界传送或编辑时挂载。Paper 自行持有的维度不受接管。`idle-unload-seconds` 默认为 300。没有玩家、进行中的比赛、准备、编辑、赛程占用或租约后才累计空闲时间。大厅始终保留。切换启动方式需重启 Core。

比赛、赛程和编辑会话通过 `ArenaLease` 占用所需的全部世界。登记占用后等待 `ready()`，完成后才可预热区块或访问方块。退出、中止和卸载时关闭自己的租约。比赛重置期间保留占用，回到 `WAITING` 时释放。同一世界的并发请求共用一次挂载。

首次挂载先在主线程捕获路径，再异步修复配置并暂存模板，最后在主线程创建世界。游戏在 `onWorldMounted()` 中清理依赖旧世界的几何数据、恢复世界规则和刷新预览。挂载时沿用已解析的地图配置。空闲卸载后再次挂载使用现有工作目录，保留未发布的编辑。

`ephemeral-cow-cloning` 默认为 `true`。只读暂存阶段可硬链接 region、poi、entities 的 MCA 文件，跨设备退回复制。挂载前解除共享，避免 Paper 原地写入源文件。关闭此项后全量复制。会话锁、世界 UUID 和符号链接不参与复制。`run_` 和 `draft_` 为临时名称前缀，仅允许创建方释放经核实的目录。

[工作室命令](../03-reference/01-commands.md)使用 Core 内的独立世界和统一编辑身份。优先取已发布模板，无模板时从空闲世界保存副本。关闭、断线或插件卸载会撤销草稿。发布在插件目录 `artifacts/` 下原子生成独立的 `.ccmap` 目录，含 `manifest.json`、`world/` 及游戏提供的 `.ccbp`。发布不会改写现役地图。原有 prepare 仍负责正式配置与上线。

Build Mart 支持单独的 `.ccbp` 及同名 YAML 缓存。YAML 更新或缓存损坏时重新解析并生成缓存。二进制文件以 `CCBP001` 开头，GZIP 内容依次保存方块状态调色板、方块数、三个 ZigZag 相对坐标和调色板索引组成的 varint 记录，最后保存名称和星级。
