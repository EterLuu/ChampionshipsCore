# 地图模板部署与迁移

## 区分数据来源

20 个本地游戏的草稿和发布版采用相同格式。`templates/<game>/<map>/` 下的 `map.yml` 只保存 `{x, y, z, yaw, pitch}` 和 `x:y:z:yaw:pitch`。其中不能有 `world-name`、`world`、`world_key`、物理世界名前缀或运行偏移。BuildMart 的 `assets/material-manifest.yml` 也省略世界名。保留世界目录、地形、版本清单与同版资产。

内置的 21 份 `<game_slug>/map.yml` 使用 v1 结构。升级先按[配置参考](01-configuration-reference.md)检查游戏开关、规则公告、原生侧栏和配套插件版本，再核对地图的结构版本和发布序号。

配置中的显式世界标识只保留在 `config.yml` 的 `lobby.location` 和 `games/bingo/areas/<map>.yml`。玩家 PDC 中的大厅返回点保留世界前缀。不要对整个插件目录批量替换冒号字符串。

## 迁移与验收

1. 区分旧版分散地图和已经发布的模板。对分散地图按[离线迁移流程](../04-development/05-world-templates-and-virtualization.md)先执行 `--dry-run`。保留原始 `world-name` 供工具定位地形。核实来源、边界和共享世界的区块排除范围后再安排离线写入。
2. 已有模板在加载时只做内存转换。`--skip-existing` 不会重写已有版本。若需落盘，通过[地图编辑器](../02-games/03-map-editing.md)保存草稿、复核资产并发布新版本。切勿就地改写历史版本。
3. 按[插件升级步骤](../../README.md#插件升级)安排部署。核对编辑世界、独立实例和网格单元的出生点及朝向。网格只平移一次 X/Z。抽查检查点、激流教学点、材料清单、收缩时间和颜色方块。核对大厅返回及 Bingo 世界解析。
4. 若发布结果异常，退出编辑后用 `/cc map rollback <游戏> <地图>` 恢复上一版，核对当前版本、地形和资产。已有对局继续使用原租约直至释放。
