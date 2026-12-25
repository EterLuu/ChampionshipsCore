# CC 2.0 部署、世界升级与回滚

部署前分别回答三个问题。插件能否解析配置，比赛要使用哪份地图，目标 Paper 能否安全加载这份世界。三个答案分别由结构版本、内容修订和世界格式决定。Bingo 和速通猎人的远端世界由 [Worker 重置流程](../../world/world-worker/README.md#世界重置接入)管理。

## 一张模板的发布边界

`cc-core` 的 `plugins/ChampionshipsCore/` 下有 20 类本地模板。`<game-slug>` 取模板目录名，`<map>` 保留注册名。先读根清单，再按清单读取同一修订的所有文件。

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

| 位置 | 读取和写入约束 |
| --- | --- |
| `manifest.yml` | 当前和上一修订的指针，包含环境、消费方式、区域基准和世界指纹。通过发布或回滚切换 |
| `revisions/rev_<N>/` | 不可变快照。`revision.yml` 记录该版元数据，`map.yml` 的 `prepare.revision` 等于 N。世界与同版资产一起使用 |
| `draft/` | 可选的编辑工作成果。初始草稿可以只有配置。保存时由 v2 的 `draft-meta.yml` 记录 `based-on-revision` 与 `saved-at`。首次发布前基准修订为 0。禁止用草稿开赛 |

`MapTemplateStore` 先暂存候选，校验后切换清单并激活，激活失败恢复原清单。禁止手工重命名版本目录、拼接不同修订的资产或编辑已发布文件。复制模板时保留草稿指针及其目标。玩家编辑通过 [Map Studio](../02-games/03-map-editing.md) 完成。

## 三个版本维度

| 维度 | 示例 | 解释 |
| --- | --- | --- |
| YAML 结构 | `dont-edit-this.version: 2` | 由文件读取器和 `ConfigUpgrade` 校验。配置升级遵守[逐版写入规则](01-configuration-reference.md#版本演进与原子写入) |
| 地图内容 | `current-revision: 8` | 读取 `revisions/rev_8/`。`previous-revision` 指向可回滚版本，0 表示无上一版 |
| 世界兼容性 | `world` 映射 | `TemplateWorldFormat` 记录实测文件布局、Anvil 区块版本范围、发布端和 Paper 的版本 |

以下是清单节选。数值仅用于说明，操作员无需填写这些字段。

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

`format-version` 识别维度文件布局。`TemplateWorldInspector` 读取非空 Anvil 区块的 `DataVersion`，以最小值判断是否仍有旧区块，以最大值识别超出目标版本的数据。`server-data-version` 记录发布环境，不能替代区块实测。`paper-world-version` 取自 `paper-world.yml` 的 `_version`，未知时记 0。

### 运行时复制策略

`TemplateWorldFormat.canLink` 仅在服务器数据版本已知且为正、布局为当前格式、最旧区块未落后、已知的 Paper 世界版本未落后时允许 COW 暂存复用 `.mca` 硬链接。挂载前必须隔离写入。条件不满足时整次挂载使用独立副本，运行中的数据修复不会写回发布目录。发现落后模板时记录警告。复制回退只保障隔离，持久升级需要发布新版本。

## 升级 Paper 世界

升级前保存完整配置和模板数据，在隔离副本上核对目标 Paper、插件、文件系统权限与可用空间。限制新准入，等当前比赛、编辑、保存、预热和挂载结束。保留有价值的草稿并先完成发布，确认无需保留才放弃。已发布的系统教学模板也要检查。

```text
/cc map upgrade-world --all --dry-run
/cc map upgrade-world <game> <map> --dry-run
/cc map upgrade-world <game> <map>
/cc map upgrade-world --all
```

1. **先盘点。** 在目标 Paper 上由管理员或控制台执行。`--dry-run` 放在最后，只扫描已发布本地世界并报告布局、区块范围、Paper 版本及 `UP_TO_DATE` 或 `NEEDS_UPGRADE`。已符合条件的地图不产生修订。逐项比对版本上界，不能依靠升级命令降级。
2. **先选一图。** 核对登记名、草稿、编辑锁、赛程保留与活动租约。若有占用先解除，再重试。单图验收后可用 `--all` 串行处理其余模板。逐图记录结果，某图失败时保留原版。
3. **让服务器完成转换。** `TemplateWorldUpgrade` 在独立世界分批异步加载已存在的旧区块，每批最多四个，禁用新区块生成。待 Paper 保存并卸载后，`retainOriginalSlots` 核对 `region`、`entities`、`poi` 槽位，剔除挂载生成的额外内容，丢失原槽位则失败。
4. **复检再发布。** 重新测量候选世界，确认格式满足要求，原清单未变且仍可激活，才分配新修订。检查新旧指针、地图、资产和启动警告。再次试运行，核对目标均已更新。
5. **验证或回滚。** 在独立实例与网格单元核对地形、出生点、朝向、检查点、教学区与材料清单。异常时停止新准入，退出编辑并释放占用，执行 `/cc map rollback <game> <map>`。核对上一版恢复为当前版，独立草稿仍保留。恢复旧世界后可能再次触发独立复制。

## 三服滚动升级

工作目录、MCSM 昵称和控制台目标分别核实。当前使用 `cc-bungeecord`、`cc-world`、`cc-core`。历史清单中的 `cc-bingo` 和容器名 `cc-bingoo` 只用于追溯迁移记录。Redis 的 Worker ID、代理后端名和实例昵称分别配置，不能按目录名推断。

### 重启前的零在线门槛

1. 暂停准入、排队、测试和正式 Bot 重连。清点比赛、编辑、预约、待写积分、outbox、pending、死信、claim 和未交还槽。等旧进程提交并交还。
2. **每次重启前重新检查三处**。在 `cc-core` 与 `cc-world` 控制台分别执行 `list`，在 `cc-bungeecord` 执行 `glist`。三处都返回零、无在途交接才放行。任一处无法查询、非零或结果矛盾时暂停。MCSM 状态与启动次数仅用于确认进程。
3. 对照[构建产物](../../README.md#构建与安装)与目标 `plugins/` 根目录的已安装文件名，逐字保留大小写和版本后缀。核对配置差异、持久卷和数据库迁移权限。仅文档或静态检查改动不进入部署。

### 逐台更新和验收

全套顺序为 `cc-bungeecord → cc-world → cc-core`。跳过无变更节点，仍须核实兼容性与三处人数。每步记录本次启动证据，通过后再进入下一步。

| 节点 | 操作 | 进入下一阶段前的证据 |
| --- | --- | --- |
| cc-bungeecord | 在 `/servers/cc-bungeecord/plugins/` 直接替换同名 AuthProxy，重启代理 | `proxy.log.0` 中本次 AuthProxy 启用与端口监听成功，后端路由有效 |
| cc-world | 比对 `/servers/cc-world/plugins/`，只将同名 Worker 放入 `/servers/cc-world/plugins/update/`，重启 Folia | 更新已消费，两槽分别出现 `World slot ready`，三维度组与监督状态正常 |
| cc-core | 比对 `/servers/cc-core/plugins/`，只将受影响的同名 Core、AuthBridge 放入 `/servers/cc-core/plugins/update/`，重启 Paper | 更新已消费，数据库 v23、正式地图诊断、Redis、回程就绪与身份同步通过 |

禁止覆盖、移动或删除运行中的 Paper 和 Folia 插件 JAR，保留无关待更新文件，不创建 JAR 备份。实例进程在线只能证明进程存活。任一节点验收失败时保持准入关闭，先定位启动或恢复失败原因。组件回退前确认配套版本可读当前数据库、协议快照、待发事件和世界凭据。

## 冷启动验收

- 对照本次启动时间检查三个节点的日志，查找版本拒绝、配置解析、注册失败与恢复异常。再次加载同一配置，确认无重复迁移和无关改写。
- 核对 22 项游戏的开关、地图池、名称和图标。检查公告、原生侧栏、完整 Tab、聊天、观战与重连。验证远端新局收到 Core 冻结的主题、任务和控件，交还后再开第二局。
- 在隔离图中检查首次平台、潜行 + F、四页检查器和采点。`/cc map save` 留场，重开应恢复草稿。测试生成副本同步、`/cc map publish --stay`、发布退出和回滚。网格只平移一次 X/Z，位置与角度精度分别为四位和两位小数。
- 升级后核对 `games.Bingo.presets`、两款游戏的 `world` 配置及 `config/message.yml` 里的 Bingo 文案。验证两个槽可以同时运行，任一槽换代不影响另一槽。
