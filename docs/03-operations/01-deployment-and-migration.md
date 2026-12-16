# 地图模板部署与迁移

## 区分数据来源

20 个本地游戏的草稿和发布版采用相同格式。`templates/<game>/<map>/` 中的 `draft/map.yml` 与 `revisions/rev_<N>/map.yml` 只保存 `{x, y, z, yaw, pitch}` 和向量 `{x, y, z}`。其中不能有 `world-name`、`world`、`world_key`、物理世界名前缀或运行偏移。BuildMart 的 `assets/material-manifest.yml` 也省略世界名。保留世界目录、地形、版本清单与同版资产。

离线迁移工具 `ink.ziip.championshipscore.core.world.template.PluginConfigLocationMigrator` 需要 Core 运行时及其 Paper 依赖。使用 `--dry-run <插件数据目录>` 核对大厅、Bingo、激流教学、地图草稿与所有历史版本的坐标。工具重新解析输出，逐项检查三轴误差不超过 0.0001、朝向误差不超过 0.01°。只有显式执行 `--apply <插件数据目录>` 才会原地替换文件，包括已发布版本。全部文件预检通过后逐个原子替换，整个目录不具备事务回滚。常规启动和编辑不会调用此工具。

内置的 21 份 `<game_slug>/map.yml` 使用 v1 结构。升级先按[配置参考](01-configuration-reference.md)检查游戏开关、规则公告、原生侧栏和配套插件版本，再核对地图的结构版本和发布序号。

配置中的显式世界标识只保留在 `config.yml` 的 `lobby.location` 和 `games/bingo/areas/<map>.yml`。玩家 PDC 中的大厅返回点保留世界前缀。不要对整个插件目录批量替换冒号字符串。

## Map Studio 升级检查

- 对照 `config/gui.yml` v65 和 `config/message.yml` v77，保留自定义标题、颜色、占位符和无关配置。核对工作室入口、四个页签、两种发布按钮和采点提示。原有固定快捷栏槽位不能作为布局依据。不要手工提高版本号。
- 编辑时无世界绑定步骤。选一张空白本地测试图检查 5×1×5 平台和潜行 + F，移动指南针后确认建造不受限。记录点位和选区，执行 `/cc map save` 后应仍能编辑。退出重开检查草稿、朝向、选区恢复和时限继承。
- 在隔离测试图验证主场地改动触发待同步，`/cc map publish --stay` 同步并发布后仍能编辑。再次修改并用 `/cc map publish` 退出，核对清单、版本号和同版资产。Bingo 在 `LOCAL` 与 `REMOTE` 均应在大厅打开，使用独立测试登记验证保存、发布与退出，不应生成编辑世界。

## 迁移与验收

1. 区分旧版分散地图和已经发布的模板。对分散地图按[离线迁移流程](../04-development/05-world-templates-and-virtualization.md)先执行 `--dry-run`。保留原始 `world-name` 供工具定位地形。核实来源、边界和共享世界的区块排除范围后再安排离线写入。
2. 已有模板在加载时只做内存转换。`--skip-existing` 不会重写已有版本。若需落盘，通过 [Map Studio](../02-games/03-map-editing.md)保存草稿、复核资产并发布新版本。切勿就地改写历史版本。
3. 按[插件升级步骤](../../README.md#插件升级)安排部署。核对编辑世界、独立实例和网格单元的出生点及朝向。网格只平移一次 X/Z。抽查检查点、激流教学点、材料清单、收缩时间和颜色方块。核对大厅返回及 Bingo 世界解析。
4. 若发布结果异常，本地模板退出编辑后用 `/cc map rollback <游戏> <地图>` 恢复上一版，核对当前版本、地形和资产。已有对局继续使用原租约直至释放。
