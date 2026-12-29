# 部署、世界升级与回滚

每次升级或部署 ChampionshipsCore 之前，其实只需要先搞清楚三个彼此独立的问题：插件能不能正确解析当前的 YAML 配置文件？比赛开局时应该加载哪一个修订的地图内容？目标版本的 Paper 能不能安全挂载这份地图里的区块？

这三个问题分别对应 YAML 配置结构版本、地图内容修订和世界区块格式三套独立的版本维度，各自有明确的校验和回退机制。至于宾果飞速和速通猎人的远程动态世界，它们由 Folia 节点按代自动重建和轮换，不走本地模板体系，详见 [World Worker 世界重置接入](../../world/world-worker/README.md#世界重置接入)。

## 本地模板的目录结构

`paper` 上的 21 个本地模板游戏统一保存在 `plugins/ChampionshipsCore/templates/<game-slug>/<map>/` 目录下，其中 `<game-slug>` 是游戏模板目录名，`<map>` 保持地图的注册名。每次加载地图时，系统先读取根目录下的 `manifest.yml`，再根据它指向的修订号成组读取同一修订的配置文件、世界文件和附带资产：

```text
templates/<game-slug>/<map>/
  manifest.yml
  revisions/
    rev_<N>/
      revision.yml
      map.yml
      world/
      assets/
  draft/
    draft-meta.yml
    map.yml
    world/
    assets/
```

各路径的职责与读写边界如下：

| 路径 | 职责与读写限制 |
| --- | --- |
| `manifest.yml` | 保存 `current-revision` 和 `previous-revision` 两个指针，以及世界环境、消费模式、区域基准和世界格式指纹。只能通过发布或回滚命令切换，不要手工编辑 |
| `revisions/rev_<N>/` | 不可变发布快照。`revision.yml` 记录该修订的元数据，`map.yml` 中的 `prepare.revision` 严格等于 `N`，世界区块与同版资产绑定使用。严禁直接修改已发布目录内的任何文件 |
| `draft/` | 可选的编辑草稿目录（初始空白图草稿可以只有配置文件）。保存草稿时由 `draft-meta.yml` 记录 `based-on-revision` 和 `saved-at`（首次发布前基准为 `0`）。草稿仅供编辑，不能直接用来开赛 |

发布新修订时，`MapTemplateStore` 会先把候选目录写入暂存区完成完整性校验，校验通过后再原子切换 `manifest.yml` 并激活；如果激活阶段出错，系统会自动恢复原清单。平时备份或迁移模板目录时，要完整保留草稿指针及其目标文件，切勿手工重命名 `rev_<N>` 目录或把不同修订的世界和资产混拼在一起。所有常规地图改动都应通过 [Map Studio](../02-games/03-map-editing.md) 完成。

## 三个独立的版本维度

| 版本维度 | 字段示例 | 负责范围与说明 |
| --- | --- | --- |
| YAML 配置结构 | `dont-edit-this.version: 2` | 由文件读取器和 `ConfigUpgrade` 校验并顺序升级，详细机制见 [配置升级与原子落盘](01-configuration-reference.md#配置升级与原子落盘) |
| 地图内容修订 | `current-revision: 8` | 指定当前比赛读取 `revisions/rev_8/`；`previous-revision` 指向可一键回滚的上一修订（`0` 表示没有上一版） |
| 世界区块格式 | `world` 对象 | 由 `TemplateWorldFormat` 记录实测的维度目录布局、Anvil 区块 `DataVersion` 范围、发布端版本和 Paper 世界版本 |

下面是一份 `manifest.yml` 中的世界格式指纹片段（这些数值全部由程序自动测量写入，运维人员不需要手工填写）：

```yaml
dont-edit-this:
  version: 2
current-revision: 8
previous-revision: 7
world:
  format-version: 2
  min-data-version: 5023
  max-data-version: 5023
  server-data-version: 5023
  paper-world-version: 31
```

其中 `format-version` 用来识别维度文件目录布局；`TemplateWorldInspector` 会扫描全部非空 Anvil 区块，实测 `min-data-version`（用来判断是否还夹杂旧版本区块）和 `max-data-version`（用来识别是否超出当前服务端支持上限）；`server-data-version` 只记录发布时的服务端版本，不能替代区块实测；`paper-world-version` 读取自 `paper-world.yml` 中的 `_version` 字段，读不到时记为 `0`。

### 运行时的硬链接与复制回退

为了兼顾开赛速度和模板安全，`TemplateWorldFormat.canLink` 只有在以下四项条件同时满足时，才允许运行时的 COW 暂存目录对 `.mca` 区块文件使用硬链接复用：

1. 当前运行服务端的 `DataVersion` 已知且为正数。
2. 模板的目录布局 `format-version` 等于当前版本。
3. 模板中最旧区块的 `min-data-version` 没有落后于当前服务端。
4. 模板已知的 `paper-world-version` 没有落后于当前服务端。

只要任意一项条件不满足，运行时就会自动退回到整份独立复制世界，并在控制台打印一条警告。之所以这样设计，是因为低版本区块在挂载时会被 Paper 原地转换升级，如果继续硬链接就会把不可变的发布目录写脏。需要注意，复制回退只保证数据隔离安全，想重新获得硬链接的性能优势，还是需要按下一节把地图世界升级并发布成新修订。

## 升级 Paper 世界

当 Paper 升级到新的 Minecraft 大版本后，可以通过内置命令先把已发布的本地地图世界离线转换到当前区块格式。动手之前，先做好这几项准备：完整备份配置和 `templates/` 目录；在隔离副本上核实目标 Paper、前置插件、文件系统权限和剩余磁盘空间；关闭新玩家准入，等进行中的比赛、地图编辑、保存、预热和世界挂载全部结束；确认有价值的未发布草稿已经发布或明确放弃。别忘了已发布的系统教学模板也需要一并检查。

常用升级命令如下：

```text
/cc map upgrade-world --all --dry-run
/cc map upgrade-world <game> <map> --dry-run
/cc map upgrade-world <game> <map>
/cc map upgrade-world --all
```

推荐按下面五步稳妥推进：

1. **全量只读盘点**：在目标版本的 Paper 上由管理员或控制台执行 `/cc map upgrade-world --all --dry-run`（注意 `--dry-run` 放在命令末尾）。该命令只扫描不写盘，逐图汇报布局、区块版本范围、Paper 版本以及 `UP_TO_DATE` 或 `NEEDS_UPGRADE`。已经是最新格式的地图不会多出空修订。同时注意核对 `max-data-version` 上界，升级命令只能向上转换，不能用来降级世界。
2. **先单图试点，再批量串行**：先挑一张地图核对注册名、草稿状态、编辑锁、赛程预留和活动租约，确认无任何占用后执行 `/cc map upgrade-world <game> <map>`。单图验收完全正常后，再运行 `/cc map upgrade-world --all` 串行转换其余模板。批量模式会逐图记录结果，即使某张图转换失败也会保留它的原版修订，不会破坏清单。
3. **隔离转换与槽位校验**：转换过程中，`TemplateWorldUpgrade` 会把模板复制到独立临时世界，以每批最多 4 个区块的节奏异步加载全部已存在的旧区块，同时禁用新区块生成。等待 Paper 完成保存并卸载后，`retainOriginalSlots` 会逐一核对 `region`、`entities`、`poi` 槽位，剔除临时挂载产生的多余文件；如果发现原始槽位丢失，升级命令会直接失败中止。
4. **重新测量并发布新修订**：转换完成后，程序会重新测量候选世界的实际指纹，再次确认格式符合当前 Paper 要求、原 `manifest.yml` 未被外部改动且候选修订可以正常激活，然后才分配新修订号并切换指针。全部完成后建议再跑一遍 `--all --dry-run`，确认所有目标地图都已变为最新状态。
5. **实机验收与一键回滚**：在独立实例和网格单元里抽检地形方块、出生点坐标与朝向、检查点、教学区和 BuildMart 材料清单。如果发现任何异常，先暂停准入、退出编辑并释放占用，再执行 `/cc map rollback <game> <map>` 即可将上一修订恢复为当前生效版本。回滚操作不会影响独立的草稿目录；不过恢复到旧区块版本后，运行时可能会再次触发复制回退警告。

## 三服滚动升级

生产环境由三个相互配合的游戏服务端节点组成：代理节点 `proxy`（BungeeCord 与 AuthProxy）、世界节点 `worker`（Folia 与 World Worker）以及主服节点 `paper`（Paper、Core 与 AuthBridge）。操作前务必分别核实工作目录、面板昵称、Redis Worker ID 和 BungeeCord 后端服务名，它们各自独立配置，不要仅凭目录名推断。如果本次改动只涉及文档或静态检查脚本，不需要打包或走生产部署。

### 重启前的零在线检查

1. **排空所有在途状态**：先暂停新玩家准入、日常队列、自动化测试以及正式 Bot 守护进程的重连。依次确认没有进行中的比赛、Map Studio 编辑会话、赛程预留、未落盘的积分预写队列、Worker 本地 outbox、Redis pending 或死信积压以及未释放的 `.claim` 占用。如果有未结跨服对局，先让原版本进程完成提交和交还。
2. **每次重启前重新确认三处全部为 0**：在重启任意一台节点之前，都要重新在 `paper` 控制台执行 `list`、在 `worker` 控制台执行 `list`、在 `proxy` 控制台执行 `glist`。必须三处全部返回 0 人且没有在途交接才允许重启；只要有一处查不到、人数不为 0 或结果互相矛盾，立即暂停操作先查原因。面板里的在线状态和启动次数只代表进程存活，不能替代控制台人数检查。
3. **逐字核对构建产物文件名**：将 [构建与部署](../../README.md#构建与部署) 产出的 JAR 文件名与目标服务器 `plugins/` 根目录现有的 JAR 文件名逐字比对，确保大小写和版本后缀完全一致。同时核对配置差异、持久卷挂载和数据库表结构迁移权限。

### 逐台更新与启动验收

完整的三服滚动顺序固定为 `proxy` → `worker` → `paper`。没有变动的节点可以直接跳过，但仍要确认跨节点协议兼容并严格执行上面的三处零在线检查。每台重启后先按本次启动时间戳验收通过，再进入下一台：

| 节点 | 更新操作 | 进入下一步前的验收标准 |
| --- | --- | --- |
| `proxy` | 在 `proxy/plugins/` 直接替换同名的 AuthProxy JAR 后重启代理 | 查看 `proxy.log.0`，确认本次启动中 AuthProxy 正常启用、端口监听成功且后端路由有效 |
| `worker` | 比对 `worker/plugins/` 文件名，只把同名 Worker JAR 放入 `worker/plugins/update/` 后重启 Folia | 更新包已被正常消费，双槽分别输出 `World slot ready`，三维度世界与监督进程均正常 |
| `paper` | 比对 `paper/plugins/` 文件名，只把受影响的同名 Core、AuthBridge JAR 放入 `plugins/update/` 后重启 Paper | 更新包已被正常消费，数据库迁移、正式地图诊断、Redis 连接、回程就绪键和身份同步全部通过 |

投放插件包时必须守住几条硬约束：绝不直接覆盖、移动或删除正在运行的 Paper 和 Folia JAR；不要在插件目录里留任何 `.bak` 或旧版本备份 JAR；不要触碰无关的待更新文件。任何一台节点验收不通过时，都保持玩家准入关闭并先定位启动或恢复异常。若需要回退旧版本，务必先确认旧版插件能够兼容当前数据库结构、协议快照、待发事件和世界凭据。

## 启动后常规检查

全部节点启动就绪、开放玩家准入之前，建议对照以下清单做一次快速复核：

- **日志与配置幂等**：按本次启动时间核查三台节点的完整日志，确认没有配置版本头拒绝、YAML 解析失败、监听器注册报错或异常恢复日志；必要时复核重载配置不会触发重复迁移或无关改写。
- **正式赛投票池**：执行 `/cc admin vote pool list`，核对正式赛投票池内容与当前赛事安排一致。
- **全游戏与展示抽检**：抽查 23 项游戏的开关状态、正式地图池、展示名称与图标，以及规则公告、原生侧栏、完整在线 Tab、跨服聊天、旁观显隐和断线重连是否正常。
- **Map Studio 基础闭环**：在隔离测试图中检查首次 5×1×5 起始平台、潜行按 F、四页检查器、采点、`/cc map save` 留场保存与重开恢复、副本同步、`/cc map publish --stay`、发布退出与 `/cc map rollback`，确认网格坐标只平移一次 X/Z 且坐标和角度精度符合 4 位与 2 位小数规范。
- **远端双槽并发**：核对 `games.Bingo.presets`、两款世界游戏的 `world` 三维度边界以及 `config/message.yml` 中的 Bingo 文案已正常加载，确认远端新局正确消费 Core 冻结的展示快照，并且 Bingo 与速通猎人两槽能够并发运行、单槽换代互不干扰。
