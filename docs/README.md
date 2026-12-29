# ChampionshipsCore 文档索引

这里收录了 ChampionshipsCore 的全部文档。第一次接触项目时，先读 [项目首页](../README.md)，了解它由哪些部分组成、怎样搭起一台单服。之后按手头的任务从下表进入，不需要从头读到尾。

## 按任务查找

| 想做的事 | 阅读顺序 |
| --- | --- |
| 搭一台能开局的服务器 | [快速开始](../README.md#快速开始)，然后是 [配置参考](03-operations/01-configuration-reference.md) |
| 制作并发布一张地图 | [游戏指南](02-games/01-games.md) 中对应游戏的场地要求，然后是 [地图编辑与发布](02-games/03-map-editing.md) |
| 筹备一场正式赛 | [比赛启动指南](02-games/02-game-start.md)、[积分、观战与展示](02-games/05-presentation.md)，开赛前再做 [比赛启动与分区验证](05-validation/01-game-start-validation.md) |
| 接入世界服或统一账号 | [世界服架构](01-getting-started/02-world-remote-architecture.md)、[可选认证组件部署](01-getting-started/01-auth-deployment.md) |
| 升级正在使用的服务器 | [三服滚动升级](03-operations/01-deployment-and-migration.md#三服滚动升级)，涉及 Paper 大版本时加上 [升级 Paper 世界](03-operations/01-deployment-and-migration.md#升级-paper-世界) |
| 修改现有代码 | [架构总览与开发指南](04-development/01-development.md)、[开发规范与约束](04-development/11-engineering-constraints-and-standards.md) |
| 新增一个游戏 | [游戏接入与地图开发](04-development/06-game-integration.md)、[比赛生命周期](04-development/07-match-lifecycle.md)、[展示资源契约](04-development/09-presentation-resources.md) |
| 排查观战或重连问题 | [旁观、实体显隐与 Tab 契约](04-development/03-spectator-visibility-contract.md)、[逐游戏重连表](04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) |

## 部署与运维

| 文档 | 内容 |
| --- | --- |
| [可选认证组件部署](01-getting-started/01-auth-deployment.md) | 安装 AuthBridge 和 AuthProxy，核对 UUID，启用代理转发凭据 |
| [世界服架构](01-getting-started/02-world-remote-architecture.md) | 宾果飞速和速通猎人怎样在 Folia 上运行，以及转服、故障恢复和联调方法 |
| [配置参考](03-operations/01-configuration-reference.md) | 每个配置文件管什么，常用字段、默认值和生效时机 |
| [部署、世界升级与回滚](03-operations/01-deployment-and-migration.md) | 地图模板的目录结构，Paper 大版本升级和三台服务器的更新步骤 |
| [World Worker 说明](../world/world-worker/README.md) | Folia 世界服的安装、双槽运行、世界更换和故障排查 |

## 游戏与地图

| 文档 | 内容 |
| --- | --- |
| [游戏指南](02-games/01-games.md) | 23 个游戏的流程、机制、计分和场地要求，以及命令名与配置键对照 |
| [比赛启动指南](02-games/02-game-start.md) | 手动局和正式赛的开局命令、选图规则、场地编号和到场要求 |
| [地图编辑与发布](02-games/03-map-editing.md) | 地图工作室的使用方法，从建图、采点到校验、发布和回退 |
| [自由游玩模式](02-games/04-daily-mode.md) | 排队匹配、同行小队、日常战绩和排行榜 |
| [积分、观战与展示](02-games/05-presentation.md) | 投票与轮次权重、聊天、观战菜单、侧栏和 PlaceholderAPI 变量 |
| [激流勇进关卡与编排](02-games/06-riptide-stage-mechanics.md) | 关卡池怎样组成一条赛道，木筏、节奏门和试玩工具怎样工作 |
| [激流勇进 HITW 建筑目录](02-games/07-riptide-hitw-catalog.md) | 内置墙体的来源、可通行空间和难度等级 |
| [激流勇进规则体验场地](02-games/08-riptide-introduction.md) | 首轮教学航线的内容、落水救回和场地配置 |
| [合成盛宴新手教学](02-games/09-crafting-feast-tutorial.md) | 首轮餐厅练习的目标、提示节奏和实现方式 |

## 命令与接口

| 文档 | 内容 |
| --- | --- |
| [命令参考](03-reference/01-commands.md) | 权限节点，以及玩家、队伍、地图、赛事和管理命令 |
| [Laser 枪械系统](03-reference/02-laser-weapons.md) | 激光类游戏共用的枪械参数、散布、换弹、爆头和近战规则 |
| [AuthBridge 与 AuthProxy 同步协议](03-reference/03-auth-bridge-protocol.md) | 与身份平台通信的签名方式、账号事件、进度确认和维护任务 |

## 架构与开发

| 文档 | 内容 |
| --- | --- |
| [架构总览与开发指南](04-development/01-development.md) | 模块划分、启动顺序、数据目录和本地开发检查 |
| [测试体系与验证层次](04-development/02-testing.md) | 单元测试、集成测试、协议回归和真机验收各自能证明什么 |
| [旁观、实体显隐与 Tab 契约](04-development/03-spectator-visibility-contract.md) | 观众的真实身份与客户端显示、谁能看见谁，以及传送时的处理 |
| [玩家身份、登录链路与 UUID 契约](04-development/04-player-uuid-contract.md) | UUID 从哪里来，各环节怎样核对，以及怎样迁移已有数据 |
| [地图模板、空间网格与世界虚拟化](04-development/05-world-templates-and-virtualization.md) | 只读修订、编辑沙盒、运行时世界副本和多场地网格 |
| [游戏接入与地图开发](04-development/06-game-integration.md) | 23 个游戏的接入方式对照，以及新增游戏的步骤 |
| [比赛生命周期、阶段任务与并发准则](04-development/07-match-lifecycle.md) | 开局、阶段推进、结算和清理由谁负责，异步任务怎样避免误伤下一局 |
| [数据库、积分写入与交付准则](04-development/08-data-and-delivery.md) | 四种数据库的迁移、积分预写日志、赛事同步和合并前检查 |
| [展示资源与渲染契约](04-development/09-presentation-resources.md) | 消息、菜单和侧栏怎样加载与校验，以及跨服时怎样固定一局的展示内容 |
| [Bingo 共享引擎与 Folia Worker 开发准则](04-development/10-bingo-development.md) | 题库扩展、任务判定、计分重放和两端代码的分工 |
| [开发规范与约束](04-development/11-engineering-constraints-and-standards.md) | 依赖方向、地图验收标准、重连规则和发布前检查清单 |

## 验证手册

验证手册说明怎样在隔离环境里确认行为正确。运行时产生的报告和日志放在 `/tmp`，不写进这些文档。

| 文档 | 内容 |
| --- | --- |
| [比赛启动与分区验证](05-validation/01-game-start-validation.md) | 开局参数、地图容量、场地占用和启动失败后的回滚 |
| [旁观与玩家可见性验证](05-validation/02-spectator-visibility-validation.md) | 逐个游戏核对观众资格、玩家显隐、Tab 列表和传送表现 |
| [Bingo 容量与性能验证](05-validation/03-bingo-performance-validation.md) | 用 64 个真实连接做满编压测，以及指标采集和调优方向 |
| [BuildMart 蓝图、完成判定与遮挡验证](05-validation/04-buildmart-blueprint-validation.md) | 蓝图材料、完成判定、交互保护和遮挡检查 |
| [Riptide 编辑器性能检查](05-validation/05-riptide-editor-performance.md) | 编辑赛道时哪些检查可以频繁运行，以及怎样采样耗时 |
| [比赛生命周期隔离回归](05-validation/06-lifecycle-regression.md) | 并发场地、跨轮重连、场地恢复和数据库核对 |
| [Bingo 回归与排障](05-validation/07-bingo-regression.md) | 本地与远端对照测试、故障注入和只读对账查询 |

## 无人值守测试

| 文档 | 内容 |
| --- | --- |
| [无人测试架构与协议指南](06-unattended-testing/01-game-test-research.md) | 测试账号与租约、开赛控制、事件记录和客户端显示检查 |
| [无人测试游戏矩阵](06-unattended-testing/02-game-test-matrix.md) | 23 个游戏的测试动作、判定证据和多场回归套件 |
| [无人测试能力与验收边界](06-unattended-testing/03-game-test-progress.md) | 各层测试结果能说明什么，哪些仍要在真实服务器上确认 |

## 工具与其他模块

| 文档 | 内容 |
| --- | --- |
| [协议客户端](../harness/protocol-client/README.md) | 自动化测试客户端的用法，以及正式赛 Bot 的部署和管理 |
| [游戏行为脚本](../harness/protocol-client/src/profiles/README.md) | 协议客户端在每个游戏里执行的动作 |
| [维护脚本](../scripts/README.md) | 代码格式、源码布局、旁观规则和文档检查，以及蓝图审查工具 |
| [LoadTest 压测插件](../world/world-loadtest/README.md) | 在隔离的 Folia 上测试区块加载和实体承载能力 |
| [Bingo 任务图像来源](../core/core-games/src/main/resources/bingo/taskimages/SOURCES.md) | 任务图片的出处和版权说明 |
