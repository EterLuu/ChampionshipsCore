# ChampionshipsCore 文档索引

[项目首页](../README.md) · [工程约束、红线限制与开发规范](04-development/11-engineering-constraints-and-standards.md) · [提交与发布检查清单](04-development/11-engineering-constraints-and-standards.md#八提交与发布检查清单)

| 任务 | 建议阅读顺序 |
| --- | --- |
| 开服与升级 | [安装](../README.md#快速开始) → [配置归属](03-operations/01-configuration-reference.md) → [三服空服门槛](03-operations/01-deployment-and-migration.md#三服滚动升级) |
| 组织 64 席赛事 | [启动与容量](02-games/02-game-start.md) → [地图发布](02-games/03-map-editing.md) → [正式 Bot](../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor) |
| 排查穿墙残影或回厅异常 | [旁观与 Blink-Cut](04-development/03-spectator-visibility-contract.md) → [逐游戏重连表](04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) → [原生验证](05-validation/02-spectator-visibility-validation.md) |
| 开发新机制 | [模块边界](04-development/01-development.md) → [接入矩阵](04-development/06-game-integration.md) → [生命周期](04-development/07-match-lifecycle.md) |

## 1. 安装与运行（01-getting-started）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 1.1 | [Core 上手](../README.md#快速开始) | 运行要求、数据库、构建、加载检查 |
| 1.2 | [World Worker](../world/world-worker/README.md) | Folia、Redis、代理和世界重置接入 |
| 1.3 | [认证部署](01-getting-started/01-auth-deployment.md) | 可选 AuthBridge 与 AuthProxy 安装、代理转发凭据与[Bot 部署](../harness/protocol-client/README.md#主机部署) |
| 1.4 | [跨服架构](01-getting-started/02-world-remote-architecture.md) | worker 双槽、协议 v13、按代换图、结算与故障恢复 |
| 1.5 | [CC 2.0 部署、世界升级与回滚](03-operations/01-deployment-and-migration.md) | 三维版本模型、硬链接回退、[Paper 世界升级](03-operations/01-deployment-and-migration.md#升级-paper-世界)、三服滚动升级与冷启动验收 |
| 1.6 | [配置参考](03-operations/01-configuration-reference.md) | 三服 v2 文件表、[AUTH、CORE 与 BOT 签名密钥](03-operations/01-configuration-reference.md#签名密钥)、[语义色与游戏目录](03-operations/01-configuration-reference.md#消息色板与游戏目录)、赛程时长、投票封盘与揭晓、介绍公告、原生侧栏、结构化坐标与配套插件版本门槛 |

## 2. 游戏与地图（02-games）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 2.1 | [游戏指南](02-games/01-games.md) | 游戏标识、玩法、[霜冻决斗的直接重生](02-games/01-games.md#霜冻决斗)、[合成盛宴的庄园布局与分工](02-games/01-games.md#庄园布局与分工)、虚拟地图与决赛规则 |
| 2.2 | [比赛启动](02-games/02-game-start.md) | 选图、选队、按队数自动分区与指定编号 |
| 2.3 | [CC 2.0 Map Studio](02-games/03-map-editing.md) | 20 游戏入口、四页检查器、复制同步、[正式赛九图扩容](02-games/03-map-editing.md#正式赛九图扩容)、草稿与发布、Bingo 预设和 BuildMart 蓝图 |
| 2.4 | [自由游玩](02-games/04-daily-mode.md) | DAILY 队列、同行小队、战绩和占位符 |
| 2.5 | [积分与展示](02-games/05-presentation.md) | 离场标签、权重、[正式赛投票池](02-games/05-presentation.md#投票与计分)、观战、聊天、PAPI 与侧栏 |
| 2.6 | [Riptide 编排](02-games/06-riptide-stage-mechanics.md) | 关卡池、分批隐藏与整关显现、木筏、淘汰和地图试玩 |
| 2.7 | [HITW 目录](02-games/07-riptide-hitw-catalog.md) | 资源来源、建筑快照、通行几何与难度 |
| 2.8 | [Riptide 规则体验场地](02-games/08-riptide-introduction.md) | 教学世界、试玩入口与交互机制 |
| 2.9 | [合成盛宴新手教学](02-games/09-crafting-feast-tutorial.md) | 规则介绍阶段的队内餐厅教学流程与配置 |

## 3. 参考手册（03-reference）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 3.1 | [命令参考](03-reference/01-commands.md) | 权限、队伍、管理、[Map Studio](03-reference/01-commands.md#map-studio) 与赛事命令 |
| 3.2 | [Laser 枪械接入](03-reference/02-laser-weapons.md) | 枪械数值分段、[移动与跳跃散布](03-reference/02-laser-weapons.md#生命周期)、[快捷栏与近战](03-reference/02-laser-weapons.md#快捷栏与近战)、[换弹规则](03-reference/02-laser-weapons.md#换弹规则)、[爆头判定](03-reference/02-laser-weapons.md#命中反馈与轨迹)、[敌我识别](03-reference/02-laser-weapons.md#敌我识别)、连射与选枪菜单 |
| 3.3 | [认证同步协议](03-reference/03-auth-bridge-protocol.md) | HMAC、账号事件、ACK 与控制任务 |

## 4. 开发与契约（04-development）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 4.1 | [架构总览与开发指南](04-development/01-development.md) | 依赖方向、服务装配、数据目录和源码规范 |
| 4.2 | [测试体系与验证层次](04-development/02-testing.md) | [会话与分区测试](04-development/02-testing.md#场地会话与动态分区回归)、隔离数据库与原生服 |
| 4.3 | [旁观、实体显隐与 Tab 契约](04-development/03-spectator-visibility-contract.md) | [离场原因](04-development/03-spectator-visibility-contract.md#离场原因)、模式包、行为资格与[两项游戏的定位栏与增量更新](04-development/03-spectator-visibility-contract.md#烫手鳕鱼与跑酷追击定位栏) |
| 4.4 | [玩家身份、登录链路与 UUID 契约](04-development/04-player-uuid-contract.md) | 代理准入、AuthMe、转发凭据与迁移 |
| 4.5 | [地图模板、空间网格与世界虚拟化契约](04-development/05-world-templates-and-virtualization.md) | 结构版本、内容修订、世界指纹、局部坐标、[编辑会话与发布](04-development/05-world-templates-and-virtualization.md#编辑沙盒与发布)、网格、租约、地图重命名和蓝图 |
| 4.6 | [游戏接入、机制组合与地图开发](04-development/06-game-integration.md) | [22 项架构矩阵](04-development/06-game-integration.md#二十二项游戏场地与会话架构矩阵)、[配置验收](04-development/06-game-integration.md#新游戏的配置与展示验收)、[接入骨架](04-development/06-game-integration.md#新游戏接入骨架)与[动态分区](04-development/06-game-integration.md#地图副本与动态分区缩放) |
| 4.7 | [比赛生命周期、阶段任务与并发准则](04-development/07-match-lifecycle.md) | [场地阶段](04-development/07-match-lifecycle.md#场地阶段)、事件作用域、游戏时钟、结算与跨轮交接 |
| 4.8 | [四方言数据库、积分 WAL 与交付准则](04-development/08-data-and-delivery.md) | 数据库 v25 迁移、投票池同步、积分重放、赛事同步与发布 |
| 4.9 | [CC 2.0 展示资源与渲染契约](04-development/09-presentation-resources.md) | 配置版本、游戏展示目录、[消息键命名与迁移](04-development/09-presentation-resources.md#消息键命名与迁移)、MiniMessage 参数安全、共享按钮、世界文字、观战焦点、虚拟地图、双模式侧栏与[跨服展示快照](04-development/09-presentation-resources.md#跨服任务与卡片资源) |
| 4.10 | [Bingo 共享引擎与 Folia Worker 开发准则](04-development/10-bingo-development.md) | 本地会话与远端场次、题库、判题、赛果、重放与世界交还 |
| 4.11 | [工程约束、红线限制与开发规范](04-development/11-engineering-constraints-and-standards.md) | 依赖、发布、满编容量、教学并发、Blink-Cut、22 项重连裁定、正式 Bot 和发布检查 |

## 5. 检查与验证（05-validation）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 5.1 | [比赛启动验证](05-validation/01-game-start-validation.md) | 全游戏启动、[动态分区与分席](05-validation/01-game-start-validation.md#动态分区与分席)、占用与回滚 |
| 5.2 | [旁观验证](05-validation/02-spectator-visibility-validation.md) | 逐游戏资格、模式包、Tab、线程与生命周期 |
| 5.3 | [Bingo 容量验证](05-validation/03-bingo-performance-validation.md) | 压力模型、指标与端到端验收 |
| 5.4 | [BuildMart 蓝图验证](05-validation/04-buildmart-blueprint-validation.md) | 材料、完成判定、支撑与六面遮挡 |
| 5.5 | [Riptide 编辑性能](05-validation/05-riptide-editor-performance.md) | 展示校验、完整规划、缓存与采样 |
| 5.6 | [比赛生命周期隔离回归](05-validation/06-lifecycle-regression.md) | 五客户端并发、跨轮重连、计分增量、分区缩放与会话回收 |
| 5.7 | [Bingo 回归与排障](05-validation/07-bingo-regression.md) | 固定卡、双端比赛、故障恢复、只读查询与空服验收 |

## 6. 无人测试（06-unattended-testing）

| 编号 | 文档 | 内容 |
| --- | --- | --- |
| 6.1 | [无人测试设计](06-unattended-testing/01-game-test-research.md) | 身份、结构化遥测、客户端显示验证、观察会话与自动开赛 |
| 6.2 | [无人测试游戏矩阵](06-unattended-testing/02-game-test-matrix.md) | 九组多场套件（含十六队满编）、[奇数队与非满员队伍](06-unattended-testing/02-game-test-matrix.md#队伍规模与轮空回归)、旁观矩阵与 22 项重连与故障恢复矩阵 |
| 6.3 | [无人测试支持范围](06-unattended-testing/03-game-test-progress.md) | 按证据层次验收旁观、重连、非满编阵容与正式 Bot |

## 相关入口

- [协议客户端](../harness/protocol-client/README.md) · [动作脚本](../harness/protocol-client/src/profiles/README.md) · [任务图像来源](../core/core-games/src/main/resources/bingo/taskimages/SOURCES.md)

- [维护脚本](../scripts/README.md) — Java 格式、源码布局与 BuildMart 只读审查
- [LoadTest](../world/world-loadtest/README.md) — 隔离 Folia 的区块与实体压力

文档以当前代码和默认资源为准，部署时请以实际配置中的自定义值为准。验证指南说明如何检查行为；运行报告和临时日志保存在 `/tmp`，不会替代使用指南与开发契约。
