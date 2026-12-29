# 部署、世界升级与回滚

运维 ChampionshipsCore 时，配置兼容性、地图内容和世界区块格式是三套相互独立的版本维度，各自有明确的检查和回滚方式。远程世界（Bingo 和速通猎人）的世界换代由 [World Worker 重置机制](../../world/world-worker/README.md#世界重置接入) 单独管理。

## 本地模板的目录结构

本地游戏模板存放在 `plugins/ChampionshipsCore/templates/<game-slug>/<map>/` 下，每次开赛只从当前修订读取配套的配置、世界和资产：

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

| 路径 | 职责与读写限制 |
| --- | --- |
| `manifest.yml` | 记录 `current-revision`、`previous-revision`、世界环境、消费模式、区域基准和世界指纹；只能通过发布或回滚更新 |
| `revisions/rev_<N>/` | 不可变发布快照，`revision.yml` 记录该版元数据，`map.yml` 的 `prepare.revision` 等于 `N`；严禁手工编辑已发布文件 |
| `draft/` | 可选的编辑草稿目录，保存时 `draft-meta.yml` 记录 `based-on-revision` 和 `saved-at`（首次发布前基准为 0）；草稿不可直接开赛 |

`MapTemplateStore` 发布时会先在暂存区校验新修订，再原子切换清单；如果激活失败会自动恢复原清单。日常修改地图统一通过 [Map Studio](../02-games/03-map-editing.md) 完成。

## 三个独立的版本维度

| 维度 | 字段示例 | 作用 |
| --- | --- | --- |
| YAML 配置结构 | `dont-edit-this.version: 2` | 由 `ConfigUpgrade` 校验和顺序转换，见 [配置升级与原子落盘](01-configuration-reference.md#配置升级与原子落盘) |
| 地图内容修订 | `current-revision: 8` | 指定当前生效的 `revisions/rev_8/`；`previous-revision` 指向可一键回滚的上一版（0 表示无上一版） |
| 世界区块格式 | `world` 对象 | 由 `TemplateWorldFormat` 记录实测文件布局、Anvil 区块 DataVersion 范围和 Paper 版本 |

`manifest.yml` 中世界指纹示例（由程序自动采集写入，不需要手工填写）：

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

其中 `format-version` 标识维度目录布局，`TemplateWorldInspector` 会实测所有非空 Anvil 区块的最小/最大 `DataVersion`，`paper-world-version` 读取 `paper-world.yml` 的 `_version`（未知记 0）。

### 运行时的硬链接与复制回退

`TemplateWorldFormat.canLink` 只有在以下条件全部满足时才允许 COW 暂存硬链接 `.mca` 文件：当前服务器 DataVersion 已知且为正、文件布局等于当前版本、最旧区块未落后于当前服务器，且已知的 Paper 世界版本未落后。只要任意条件不满足，运行时会自动整份独立复制该世界并打一条警告，防止运行中转换写脏发布目录。复制回退只保证隔离安全，要恢复硬链接性能需要升级世界并发布新修订。

## 升级 Paper 世界

当 Paper 升级到新的 Minecraft 版本后，可以先盘点再离线转换已发布的本地世界模板。操作前备份全部配置和模板目录，确保没有进行中的比赛、地图编辑或世界挂载，并先处理好需要保留的未发布草稿：

```text
/cc map upgrade-world --all --dry-run
/cc map upgrade-world <game> <map> --dry-run
/cc map upgrade-world <game> <map>
/cc map upgrade-world --all
```

标准步骤：

1. **全量盘点**：在目标版本 Paper 上运行 `/cc map upgrade-world --all --dry-run`（`--dry-run` 放在末尾），只扫描不写盘，逐图报告布局、区块范围和 `UP_TO_DATE` / `NEEDS_UPGRADE`。已经是最新格式的地图不会多出空修订；该命令不能用于降级。
2. **先单图验证**：挑一张地图确认无草稿和占用后执行 `/cc map upgrade-world <game> <map>`。单图验收通过后再跑 `--all` 串行升级剩余模板（某张失败时保留原版继续报告，不破坏已有清单）。
3. **隔离转换与槽位校验**：`TemplateWorldUpgrade` 会在独立临时世界里每批最多异步加载 4 个旧区块（关闭新区块生成），等 Paper 保存卸载后用 `retainOriginalSlots` 核对 `region`、`entities`、`poi` 槽位，剔除临时挂载产生的多余文件，如果丢失原槽位则直接失败。
4. **重测发布与回滚**：重新测量候选世界指纹并核对清单无冲突后发布新修订，再跑一遍 `--dry-run` 确认全部更新。随后在独立实例和网格单元里检查地形、出生点、朝向和教学区；若发现异常，在无占用状态下执行 `/cc map rollback <game> <map>` 即可切回上一修订（独立草稿不受影响）。

## 三服滚动升级

生产环境包含三个联动游戏节点：`proxy`（BungeeCord + AuthProxy）、`worker`（Folia + World Worker）和 `paper`（Paper + Core + AuthBridge）。注意面板昵称、Redis Worker ID 和 BungeeCord 后端名各自配置，不要靠目录名猜测。

### 重启前的零在线检查

1. 暂停新玩家准入、日常排队、测试任务和正式 Bot 重连，等进行中的比赛、地图编辑、积分待写队列、Worker outbox、Redis pending 和活动 claim 全部清零并交还。
2. **每次重启任意一台之前，都重新确认三处人数为 0**：`paper` 控制台执行 `list`、`worker` 控制台执行 `list`、`proxy` 控制台执行 `glist`。只要有一处查不到或人数不为 0 就停止操作。
3. 将 [构建产物](../../README.md#构建与部署) 的文件名与目标节点 `plugins/` 根目录现有 JAR 逐字核对，保持大小写和版本号完全一致。

### 逐台更新与启动验收

完整更新顺序为 `proxy` → `worker` → `paper`（没有变动的节点可跳过，但仍要核对兼容性与全服零人）：

| 节点 | 更新操作 | 通过标准 |
| --- | --- | --- |
| `proxy` | 直接替换 `proxy/plugins/` 下的同名 AuthProxy JAR，重启代理 | `proxy.log.0` 记录本次 AuthProxy 正常启用、监听成功且后端路由有效 |
| `worker` | 将同名 Worker JAR 放入 `worker/plugins/update/`，重启 Folia | 更新包被消费，双槽分别输出 `World slot ready`，三维度世界与监督进程正常 |
| `paper` | 将受影响的同名 Core、AuthBridge JAR 放入 `paper/plugins/update/`，重启 Paper | 更新包被消费，数据库迁移到 v25、正式地图诊断、Redis、回程就绪和身份同步全部通过 |

注意：不要直接覆盖、移动或删除正在运行的 Paper / Folia JAR，不要在插件目录留备份 JAR，也不要动无关的待更新文件。任何一台验收失败都应保持准入关闭先排查根因；若需要回退，必须先确认旧版本兼容当前数据库、协议快照、outbox 和世界凭据。

## 启动后常规检查

- 按本次启动时间查看三台节点日志，确认没有配置版本拒绝、解析报错、监听器注册失败或恢复异常。
- 执行 `/cc admin vote pool list` 检查正式赛投票池状态。
- 抽查 23 项游戏的开关、正式地图池、图标名称、公告、原生侧栏、完整 Tab、跨服聊天、观战与重连。
- 在隔离地图中验证 Map Studio 首次平台、潜行按 F、四页检查器、采点、草稿保存与恢复、副本同步、发布（含 `--stay`）和回滚。
- 跨服环境下确认 `games.Bingo.presets`、两款世界游戏的边界参数正常加载，且 Bingo 与速通猎人两槽能够并发运行、单槽换代互不干扰。
