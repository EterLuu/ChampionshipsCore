# 文档索引

本目录按用途分类，子目录与文件名带编号前缀，便于按序浏览。首次安装从 [项目 README](../README.md) 开始；使用指南说明操作与当前行为，开发契约定义接入边界，验证指南说明检查方法。文档示例使用仓库相对路径、服务端标准目录与示例名称；数据库凭据、地图和代理服务名需按实际部署填写。

```text
docs/
  01-getting-started/    安装与运行
  02-games/              游戏与地图
  03-reference/          参考手册
  04-development/        开发与契约
  05-validation/         检查与验证
  06-unattended-testing/ 无人测试
```

## 1. 安装与运行（01-getting-started）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 1.1 | [Core 上手](../README.md#快速开始) | 运行要求、数据库、构建、加载检查 |
| 1.2 | [Bingo Worker](../championships-bingo-worker/README.md) | Folia、Redis、代理和世界重置接入 |
| 1.3 | [认证部署](01-getting-started/01-auth-deployment.md) | 可选 AuthBridge 与 AuthProxy 安装 |
| 1.4 | [跨服架构](01-getting-started/02-bingo-remote-architecture.md) | 权威边界、manifest、状态机、重放与故障恢复 |

## 2. 游戏与地图（02-games）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 2.1 | [游戏指南](02-games/01-games.md) | 游戏标识、玩法与决赛规则 |
| 2.2 | [比赛启动](02-games/02-game-start.md) | 选图、选队、自动分配与子场地 |
| 2.3 | [地图编辑](02-games/03-map-editing.md) | 草稿、世界绑定、校验、发布与 BuildMart 蓝图 |
| 2.4 | [自由游玩](02-games/04-daily-mode.md) | DAILY 队列、同行小队、战绩和占位符 |
| 2.5 | [积分与展示](02-games/05-presentation.md) | 权重、投票、观战、聊天、PAPI 与侧栏 |
| 2.6 | [Riptide 编排](02-games/06-riptide-stage-mechanics.md) | 关卡池、木筏、淘汰和地图试玩 |
| 2.7 | [HITW 目录](02-games/07-riptide-hitw-catalog.md) | 资源来源、建筑快照、通行几何与难度 |
| 2.8 | [Riptide 规则体验场地](02-games/08-riptide-introduction.md) | 教学世界、试玩入口与交互机制 |
| 2.9 | [合成盛宴新手教学](02-games/09-crafting-feast-tutorial.md) | 规则介绍阶段的队内餐厅教学流程与配置 |

## 3. 参考手册（03-reference）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 3.1 | [命令参考](03-reference/01-commands.md) | 权限、队伍、管理、赛事命令 |
| 3.2 | [Laser 枪械接入](03-reference/02-laser-weapons.md) | 枪械材质、连射与选枪菜单 |
| 3.3 | [认证同步协议](03-reference/03-auth-bridge-protocol.md) | HMAC、账号事件、ACK 与控制任务 |

## 4. 开发与契约（04-development）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 4.1 | [开发指南](04-development/01-development.md) | 模块、源码布局、坐标、数据库、格式与文档维护 |
| 4.2 | [测试组织](04-development/02-testing.md) | 用例归属、覆盖、隔离与运行命令 |
| 4.3 | [旁观契约](04-development/03-spectator-visibility-contract.md) | 角色、实体显隐、完整 Tab、线程与生命周期 |
| 4.4 | [UUID 契约](04-development/04-player-uuid-contract.md) | 登录身份、离线录入、冲突与迁移 |
| 4.5 | [地图改名契约](04-development/05-map-rename-contract.md) | 数据库与资产事务 |
| 4.14 | [游戏接入与地图开发](04-development/14-game-integration.md) | 注册表、启动类型、21 项轮次与分区、游戏介绍、DAILY |
| 4.15 | [比赛生命周期与并发准则](04-development/15-match-lifecycle.md) | 受理、准入、恢复、跨轮、停赛、撤销与异步线程 |
| 4.16 | [数据一致性与交付准则](04-development/16-data-and-delivery.md) | 正式计分、日常战绩、身份、迁移、评审与回退 |
| 4.17 | [界面、语言与展示资源](04-development/17-presentation-resources.md) | 配置、GUI、编辑器、占位符、跨服呈现 |
| 4.18 | [Bingo 开发准则](04-development/18-bingo-development.md) | 题库、变体、判题、展示、胜负、持久化、迁移与评审 |

### 历史设计与迁移记录

以下记录用于追溯旧数据、迁移决策和各阶段的验证范围。日常开发按上表中的现行契约执行，运行版本和验收状态以当次发布记录为准。

- [06 计分登记与撤销](04-development/06-refactoring.md) · [07 比赛运行、赛程与结算](04-development/07-deep-refactoring.md)
- [08 场地与远程会话](04-development/08-runtime-ownership.md) · [09 交接与准入](04-development/09-match-handoff.md)
- [10 时钟、进度与卡片](04-development/10-round-clock-and-progress.md) · [11 空岛拆分与游戏介绍](04-development/11-sky-islands-and-introductions.md)
- [12 阶段任务与远端结果](04-development/12-phase-tasks-and-worker-results.md) · [13 准入与回收](04-development/13-admission-and-cleanup.md)

## 5. 检查与验证（05-validation）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 5.1 | [比赛启动验证](05-validation/01-game-start-validation.md) | 全游戏启动、分区、占用与回滚 |
| 5.2 | [旁观验证](05-validation/02-spectator-visibility-validation.md) | 逐游戏资格、模式包、Tab、线程与生命周期 |
| 5.3 | [Bingo 容量验证](05-validation/03-bingo-performance-validation.md) | 压力模型、指标与端到端验收 |
| 5.4 | [BuildMart 蓝图验证](05-validation/04-buildmart-blueprint-validation.md) | 材料、完成判定、支撑与六面遮挡 |
| 5.5 | [Riptide 编辑性能](05-validation/05-riptide-editor-performance.md) | 展示校验、完整规划、缓存与采样 |
| 5.6 | [比赛生命周期隔离回归](05-validation/06-lifecycle-regression.md) | 五客户端并发、名单保护、轮间占用、重连与计分增量 |
| 5.7 | [Bingo 回归与排障](05-validation/07-bingo-regression.md) | 固定卡、双端比赛、故障恢复、只读查询与空服验收 |

## 6. 无人测试（06-unattended-testing）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 6.1 | [无人测试设计](06-unattended-testing/01-game-test-research.md) | 会话、身份、resident 与自动会话 |
| 6.2 | [无人测试游戏矩阵](06-unattended-testing/02-game-test-matrix.md) | 各游戏的测试拓扑、动作与验证入口 |
| 6.3 | [无人测试支持范围](06-unattended-testing/03-game-test-progress.md) | 已支持能力、验证顺序与原生验收边界 |

## 相关入口

- [维护脚本](../scripts/README.md) — Java 格式、源码布局与 BuildMart 只读审查
- [LoadTest](../championships-bingo-loadtest/README.md) — 隔离 Folia 的区块与实体压力

文档以当前代码和默认资源为准，部署时请以实际配置中的自定义值为准。验证指南说明如何检查行为；运行报告和临时日志保存在 `/tmp`，不会替代使用指南与开发契约。
