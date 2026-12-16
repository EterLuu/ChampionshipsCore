# 地图模板部署与迁移

## 区分数据来源

20 个本地游戏的草稿和发布版采用相同格式。`templates/<game>/<map>/` 中的 `draft/map.yml` 与 `revisions/rev_<N>/map.yml` 只保存 `{x, y, z, yaw, pitch}` 和向量 `{x, y, z}`。其中不能有 `world-name`、`world`、`world_key`、物理世界名前缀或运行偏移。BuildMart 的 `assets/material-manifest.yml` 也省略世界名。保留世界目录、地形、版本清单与同版资产。

每次升级前先备份配置目录与完整模板，核对文件清单和内容。在隔离副本上使用目标版本的加载器检查所有文件。坐标三轴误差不得超过 0.0001，朝向误差不得超过 0.01°。

内置的 21 份 `<game_slug>/map.yml` 使用 v2 结构。升级先按[配置参考](01-configuration-reference.md)检查游戏开关、规则公告、原生侧栏和配套插件版本，再核对地图的结构版本和发布序号。

只有 `config.yml` 的 `lobby.location` 和 `games/bingo/areas/<map>.yml` 可在位置映射中指定 `world`。玩家 PDC 中的大厅返回点单独保留世界前缀。

## 升级 Paper 世界

1. 备份配置和完整模板目录。统一基线为 `dont-edit-this.version: 2`，涵盖语言、地图、模板清单和三个配套插件。旧配置应先离线迁移，核对自定义值、凭据与键集。内容序号与世界格式单独核验。
2. 例如从 26.3 升到 27.x，在新 Paper 上先运行 `/cc map upgrade-world --all --dry-run`。核对 `format-version`、区块 DataVersion 范围与 `paper-world` 差异。落后模板的运行副本自动使用独立复制。
3. 结束编辑、保存并处理草稿，等待挂载释放。在空闲时执行 `/cc map upgrade-world <游戏> <地图>`，或用 `/cc map upgrade-world --all` 逐张处理。Bingo 由执行端管理。检查已是 `UP_TO_DATE` 的地图时不会发布。
4. 再次试运行并检查新版地图、同版资产和世界清单。升级只在独立世界加载旧区块，保存、卸载和复检成功后发布 `rev_<N+1>`。失败时排查缺失区块、版本或占用，保留原版。需要恢复时执行 `/cc map rollback <游戏> <地图>`。

## Map Studio 升级检查

- 对照 `config/gui.yml` v2 和 `config/message.yml` v2，保留自定义标题、颜色、占位符和无关配置。核对工作室入口、四个页签、两种发布按钮和采点提示。原有固定快捷栏槽位不能作为布局依据。不要手工提高版本号。
- 编辑时无世界绑定步骤。选一张空白本地测试图检查 5×1×5 平台和潜行 + F，移动指南针后确认建造不受限。记录点位和选区，执行 `/cc map save` 后应仍能编辑。退出重开检查草稿、朝向、选区恢复和时限继承。
- 在隔离测试图验证主场地改动触发待同步，`/cc map publish --stay` 同步并发布后仍能编辑。再次修改并用 `/cc map publish` 退出，核对清单、版本号和同版资产。Bingo 在 `LOCAL` 与 `REMOTE` 均应在大厅打开，使用独立测试登记验证保存、发布与退出，不应生成编辑世界。

## 迁移与验收

1. 按[版本基线](01-configuration-reference.md)逐份检查表头。缺失版本或版本不受支持时恢复对应备份。未来的升级步骤按 v → v+1 顺序执行，每个文件单独原子替换。
2. 核对每个 `rev_<N>` 的 `prepare.revision`、清单、世界和同版资产。通过 [Map Studio](../02-games/03-map-editing.md)保存草稿、复核资产并发布新版本。切勿就地改写历史版本。
3. 按[插件升级步骤](../../README.md#插件升级)安排部署。核对编辑世界、独立实例和网格单元的出生点及朝向。网格只平移一次 X/Z。抽查检查点、激流教学点、材料清单、收缩时间和颜色方块。核对大厅返回及 Bingo 世界解析。
4. 若发布结果异常，本地模板退出编辑后用 `/cc map rollback <游戏> <地图>` 恢复上一版，核对当前版本、地形和资产。已有对局继续使用原租约直至释放。
