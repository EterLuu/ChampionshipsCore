# 地图重命名契约

`/cc map rename <game> <old> <new>` 修改地图注册名。每张本地地图拥有独立的模板目录。匹配赛建与其他游戏使用相同的迁移逻辑，原有的 `BuildMartWorldRename` 专用世界分支已经移除。改名保持物理维度、WorldGuard 和 FAWE 目录原位。

仅当所选地图没有活动运行实例、没有编辑会话，且该游戏没有正在运行的正式赛事时，才允许执行重命名。删除也要检查准备任务、未完成的写入与赛程预留。编辑沙盒独立于正在使用的发布版。

一次改名按以下次序执行。

1. 由该游戏的 `BaseGameInstanceManager` 同时保留原名和目标名，分离原运行实例，再等待 DAILY 与积分写入队列。两个名称按忽略大小写的规则锁定，期间无法新建、编辑、删除或开赛。其他地图仍可使用。
2. 移动待同步的积分记录。通过 `MapTemplateStore.renameTemplate(oldId, newId)` 将 `templates/<游戏>/<旧名>` 原子移动到 `templates/<游戏>/<新名>`，更新清单身份并立即登记逆操作。目标目录已存在时拒绝覆盖。草稿及所有历史版本随目录迁移，历史文件保持原样。载入旧快照时沿用当前登记名。Bingo 不使用本地模板。
3. 移动地图 YAML 并更新 `name` 字段。地图拥有的生成资产随注册名迁移。匹配赛建移动 `material-manifests/<地图>.yml`（重写 `map` 字段）和 `schematics/<地图>/`（包括 `base.schem` 与 `material-zones/`）。当 YAML `name` 与注册名/文件名不同时，基地主模板按注册名查找，材料清单与材料区快照按 YAML 名查找，重命名将它们统一到新名称。斗战方框、跑酷追击、激光方盒和 TNT 飞跃移动 `schematics/<地图>/`（包括 `arena.schem`）。
4. 更新 `formal-events.<游戏>.maps` 并重建目标运行实例。以上步骤均记录逆操作，期间不占用数据库连接。
5. 在后台开启事务，迁移 `player_points.area`、`daily_match_results.map`、`daily_player_records.map`、`daily_map_player_stats.map` 以及跑路战士的 `daily_pkw_records.map`。同时更新 `cc_maps` 并立即提交，事务中不等待主线程。已有地图保留原 `mapId`，旧地图在首次登记、日常结算或改名时取得标识。提交后开放新注册并刷新记录、排行榜和菜单。

提交前失败时按执行顺序的逆序撤销改动，只移除本次注册的实例。恢复原文件遇到同名文件会停止并记录错误，保留现有数据。已提交的改名不会因刷新菜单或缓存失败而回滚。`DailyStatsManager.reloadFromDatabase()` 在后台队列中重读事务提交后的数据，完成后统一发布快照。不能用改名前的内存表重算并覆盖数据库。读失败时保留上一份完整展示，后续成功更新要包含已提交的历史行。

冲突的历史 DAILY 行按相应统计规则合并。计数累加，最大值取较大值，计时纪录保留更快值，跑酷复合纪录按对应指标比较。所有目标资产路径必须不存在，该命令不覆盖先前地图的资产。

后续任何持久化地图注册名的功能都必须加入 `MapRecordRenameMigration`；任何以地图命名的文件或目录都必须加入带回滚状态的 `MapAssetRename`。全局游戏数据、共享匹配赛建蓝图（`buildmart/blueprints`）和 `buildmart-bak` 备份目录不属于地图重命名目标。世界名称由独立的世界管理操作修改。
