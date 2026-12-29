# ChampionshipsCore 文档索引

本页汇总 ChampionshipsCore 全部运维、玩法、命令、开发和测试文档。项目概览见 [README.md](../README.md)，核心开发规则见 [开发规范与约束](04-development/11-engineering-constraints-and-standards.md) 和 [提交与发布检查清单](04-development/11-engineering-constraints-and-standards.md#八提交与发布检查清单)。

## 按角色快速导航

| 常见需求 | 推荐阅读路径 |
| --- | --- |
| 搭服与日常升级 | [快速开始](../README.md#快速开始) → [配置参考](03-operations/01-configuration-reference.md) → [三服滚动升级](03-operations/01-deployment-and-migration.md#三服滚动升级) |
| 组织 64 席正式赛 | [比赛启动](02-games/02-game-start.md) → [地图编辑与发布](02-games/03-map-editing.md) → [正式 Bot 守护进程](../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor) |
| 排查旁观、传送或回厅问题 | [旁观与实体显隐契约](04-development/03-spectator-visibility-contract.md) → [逐游戏重连表](04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) → [旁观验证](05-validation/02-spectator-visibility-validation.md) |
| 开发新玩法或改核心机制 | [开发指南](04-development/01-development.md) → [游戏接入指南](04-development/06-game-integration.md) → [比赛生命周期](04-development/07-match-lifecycle.md) |

## 1. 安装、配置与运维

| 文档 | 内容概要 |
| --- | --- |
| [Core 快速上手](../README.md#快速开始) | 运行环境要求、数据库准备、Maven 构建与首次启动 |
| [World Worker 说明](../world/world-worker/README.md) | Folia 远程世界节点、双槽运行、Redis 接入和世界换代 |
| [可选认证组件部署](01-getting-started/01-auth-deployment.md) | AuthBridge 与 AuthProxy 安装配置、代理转发票据和 [Bot 主机部署](../harness/protocol-client/README.md#主机部署) |
| [worker 跨服架构](01-getting-started/02-world-remote-architecture.md) | 远程 Bingo 与速通猎人双槽机制、协议 v13、Redis 流和故障恢复 |
| [部署、世界升级与回滚](03-operations/01-deployment-and-migration.md) | 模板三维版本模型、硬链接回退、[Paper 世界升级](03-operations/01-deployment-and-migration.md#升级-paper-世界)和三服滚动升级 |
| [配置参考](03-operations/01-configuration-reference.md) | 全量 v2 配置文件归属、[三域签名密钥](03-operations/01-configuration-reference.md#签名密钥)、[语义色板与游戏目录](03-operations/01-configuration-reference.md#消息色板与游戏目录)、赛程投票与坐标格式 |

## 2. 游戏玩法与地图制作

| 文档 | 内容概要 |
| --- | --- |
| [游戏指南](02-games/01-games.md) | 23 项游戏的命令与配置标识、规则详解、[霜冻决斗](02-games/01-games.md#霜冻决斗)、[合成盛宴庄园布局](02-games/01-games.md#庄园布局与分工)和虚拟地图说明 |
| [比赛启动指南](02-games/02-game-start.md) | 手动局与正式赛启动规则、地图池选图、按队数动态分区和决赛到场要求 |
| [Map Studio 地图编辑与发布](02-games/03-map-editing.md) | 工作室工作台、四页检查器、副本同步、[正式赛九图扩容](02-games/03-map-editing.md#正式赛九图扩容)、草稿发布、Bingo 预设和 BuildMart 蓝图 |
| [自由游玩模式（DAILY）](02-games/04-daily-mode.md) | 日常队列、同行小队、速通猎人与 Bingo 日常局、独立战绩和 PAPI 变量 |
| [积分、观战与展示](02-games/05-presentation.md) | [投票池与计分](02-games/05-presentation.md#投票与计分)、主题色板、跨服聊天、PlaceholderAPI、Tab 列表和内置侧栏 |
| [激流勇进关卡与编排](02-games/06-riptide-stage-mechanics.md) | 关卡池编排、自适应赛道、木筏机制、四拍节奏门与地图试玩 |
| [激流勇进 HITW 建筑目录](02-games/07-riptide-hitw-catalog.md) | 内置墙体来源、有效通行面积与难度评级、原创墙体清单 |
| [激流勇进规则体验场地](02-games/08-riptide-introduction.md) | 90 秒教学航线、救回逻辑、教学世界配置与生命周期 |
| [合成盛宴新手教学](02-games/09-crafting-feast-tutorial.md) | 正式首轮 180 秒队内餐厅教学目标、提示节奏与实现结构 |

## 3. 命令与协议参考

| 文档 | 内容概要 |
| --- | --- |
| [命令参考](03-reference/01-commands.md) | 权限划分、玩家命令、队伍管理、管理操作、[Map Studio 命令](03-reference/01-commands.md#map-studio)和正式赛事命令 |
| [Laser 枪械系统](03-reference/02-laser-weapons.md) | 枪械参数分段、[姿态散布](03-reference/02-laser-weapons.md#生命周期姿态散布与移动效果)、[快捷栏与近战](03-reference/02-laser-weapons.md#快捷栏与近战)、[换弹规则](03-reference/02-laser-weapons.md#换弹规则)、[爆头判定](03-reference/02-laser-weapons.md#命中反馈与轨迹)和[敌我识别](03-reference/02-laser-weapons.md#敌我识别) |
| [AuthBridge 与 AuthProxy 同步协议](03-reference/03-auth-bridge-protocol.md) | HMAC 签名规范、账号同步事件、ACK 游标、维护控制任务和日常榜推送 |

## 4. 架构设计与开发契约

| 文档 | 内容概要 |
| --- | --- |
| [架构总览与开发指南](04-development/01-development.md) | 模块依赖方向、服务装配、数据目录、坐标规范和开发校验 |
| [测试体系与验证层次](04-development/02-testing.md) | [场地会话与动态分区回归](04-development/02-testing.md#场地会话与动态分区回归)、四方言隔离数据库与 Redis 集成测试、原生服验收 |
| [旁观、实体显隐与 Tab 契约](04-development/03-spectator-visibility-contract.md) | [离场原因](04-development/03-spectator-visibility-contract.md#离场原因)、真实模式投影、Blink-Cut、[分区定位栏](04-development/03-spectator-visibility-contract.md#烫手鳕鱼与跑酷追击定位栏)和线程规范 |
| [玩家身份、登录链路与 UUID 契约](04-development/04-player-uuid-contract.md) | 离线与档案 UUID 策略、代理准入、AuthMe 同步和冻结映射迁移 |
| [地图模板、空间网格与世界虚拟化](04-development/05-world-templates-and-virtualization.md) | 不可变发布修订、世界指纹、局部坐标、[编辑沙盒与发布](04-development/05-world-templates-and-virtualization.md#编辑沙盒与发布)、空间网格、地图改名与蓝图缓存 |
| [游戏接入、机制组合与地图开发](04-development/06-game-integration.md) | [游戏接入表](04-development/06-game-integration.md#游戏接入表)、[23 项架构矩阵](04-development/06-game-integration.md#二十三项游戏场地与会话架构矩阵)、[新游戏接入骨架](04-development/06-game-integration.md#新游戏接入骨架)和[动态分区算法](04-development/06-game-integration.md#地图副本与动态分区缩放) |
| [比赛生命周期、阶段任务与并发准则](04-development/07-match-lifecycle.md) | [场地阶段](04-development/07-match-lifecycle.md#场地阶段)、事件作用域、时钟调度、结算恢复与远程执行细节 |
| [四方言数据库、积分 WAL 与交付准则](04-development/08-data-and-delivery.md) | 数据库 v25 迁移、积分预写日志、日常战绩、跨主机赛事同步和发布回退 |
| [展示资源与渲染契约](04-development/09-presentation-resources.md) | 配置快照、MiniMessage 安全插值、[消息键规范](04-development/09-presentation-resources.md#消息键命名与迁移)、声明式菜单、侧栏与[跨服展示快照](04-development/09-presentation-resources.md#跨服任务与卡片资源) |
| [Bingo 共享引擎与 Folia Worker 开发准则](04-development/10-bingo-development.md) | 本地与远端执行、题库扩展、事件判题、计分规则、实体线程与世界交还 |
| [开发规范与约束](04-development/11-engineering-constraints-and-standards.md) | 依赖红线、不可变修订、满编几何标准、先传后设模式、23 项重连表和发布检查 |

## 5. 验证与回归手册

| 文档 | 内容概要 |
| --- | --- |
| [比赛启动与分区验证](05-validation/01-game-start-validation.md) | 全游戏开局检查、[动态分区与分席](05-validation/01-game-start-validation.md#动态分区与分席)、容量覆盖反例和资源回滚 |
| [旁观与玩家可见性验证](05-validation/02-spectator-visibility-validation.md) | 逐游戏资格检查、原生场景、Blink-Cut 探针与结算交接复核 |
| [Bingo 容量与性能验证](05-validation/03-bingo-performance-validation.md) | 逻辑压测与 64 席真连接验证方法、指标采集和调优方向 |
| [BuildMart 蓝图与遮挡验证](05-validation/04-buildmart-blueprint-validation.md) | 蓝图缓存、完成判定等价规则、交互保护和六面遮挡检查 |
| [Riptide 编辑器性能检查](05-validation/05-riptide-editor-performance.md) | 轻量侧栏校验与完整赛道搜索分离、缓存边界与采样方式 |
| [比赛生命周期隔离回归](05-validation/06-lifecycle-regression.md) | 五客户端并发、跨轮重连、日常并行、分区缩放、双槽轮换和数据库核对 SQL |
| [Bingo 回归与排障](05-validation/07-bingo-regression.md) | 可核算固定卡、事件统计复测、受管测试会话、故障矩阵与只读核查 SQL |

## 6. 无人值守测试与工具

| 文档 | 内容概要 |
| --- | --- |
| [无人测试设计](06-unattended-testing/01-game-test-research.md) | 身份与租约、结构化遥测、观察会话和 RCON 受管命令协议 |
| [无人测试游戏矩阵](06-unattended-testing/02-game-test-matrix.md) | 23 项游戏动作契约、断线与落空恢复表、[队伍规模与轮空回归](06-unattended-testing/02-game-test-matrix.md#队伍规模与轮空回归)和多场套件 |
| [无人测试能力与验收边界](06-unattended-testing/03-game-test-progress.md) | 各测试层次能证明的范围、Bingo 原生验收项和正式 Bot 边界 |

## 其他模块文档

- [协议客户端（Harness）](../harness/protocol-client/README.md)：Node 24 客户端、回归套件与正式 Bot 守护进程
- [游戏行为脚本（Action Profiles）](../harness/protocol-client/src/profiles/README.md)：各游戏客户端动作脚本与输入约束
- [维护脚本说明](../scripts/README.md)：Java 格式化、源码布局、旁观契约、文档检查与 BuildMart 只读审查
- [LoadTest 压测插件](../world/world-loadtest/README.md)：隔离 Folia 环境的区块与实体压力工具
- [Bingo 任务图像来源](../core/core-games/src/main/resources/bingo/taskimages/SOURCES.md)：任务图集图片出处与版权说明
