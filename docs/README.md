# ChampionshipsCore 文档索引

本页汇总了 ChampionshipsCore 全部安装运维、游戏玩法、命令协议、架构设计与回归测试文档。如果你刚接触项目，建议先从 [项目首页](../README.md) 了解整体组成；如果准备修改源码或提交变更，先阅读 [开发规范与约束](04-development/11-engineering-constraints-and-standards.md) 和 [提交与发布检查清单](04-development/11-engineering-constraints-and-standards.md#八提交与发布检查清单)。

文档内容以当前代码和默认配置为准，线上运行以各服实际配置为准。验证手册用于指导如何核对行为，运行期间生成的报告和临时日志统一存放在 `/tmp`，不替代正式文档。

## 按任务快速导航

| 常见目标 | 建议阅读顺序 |
| --- | --- |
| 搭服上线与日常升级 | [快速开始](../README.md#快速开始) → [配置参考](03-operations/01-configuration-reference.md) → [三服滚动升级](03-operations/01-deployment-and-migration.md#三服滚动升级) |
| 筹备 64 席正式赛事 | [比赛启动指南](02-games/02-game-start.md) → [Map Studio 地图编辑](02-games/03-map-editing.md) → [正式 Bot 守护进程](../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor) |
| 排查旁观穿墙、显隐或回厅异常 | [旁观、实体显隐与 Tab 契约](04-development/03-spectator-visibility-contract.md) → [逐游戏重连表](04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) → [旁观与玩家可见性验证](05-validation/02-spectator-visibility-validation.md) |
| 开发新玩法或调整核心机制 | [架构总览与开发指南](04-development/01-development.md) → [游戏接入与地图开发](04-development/06-game-integration.md) → [比赛生命周期](04-development/07-match-lifecycle.md) |

## 1. 安装、配置与运维

| 文档 | 内容说明 |
| --- | --- |
| [Core 快速上手](../README.md#快速开始) | 运行环境要求、数据库准备、Maven 构建与单服首次启动步骤 |
| [World Worker 说明](../world/world-worker/README.md) | Folia 远程世界节点安装、双槽并发、Redis 接入和进程内世界换代 |
| [可选认证组件部署](01-getting-started/01-auth-deployment.md) | AuthBridge 与 AuthProxy 的安装配置、动态后端解析、代理转发凭据以及 [Bot 主机部署](../harness/protocol-client/README.md#主机部署) |
| [worker 跨服架构](01-getting-started/02-world-remote-architecture.md) | 远程 Bingo 与速通猎人双槽机制、跨服协议、Redis 流持久化、世界轮换与故障恢复 |
| [部署、世界升级与回滚](03-operations/01-deployment-and-migration.md) | 模板三维版本模型、硬链接与复制回退、[升级 Paper 世界](03-operations/01-deployment-and-migration.md#升级-paper-世界)和三服滚动升级 |
| [配置参考](03-operations/01-configuration-reference.md) | 三服配置文件归属、[三域签名密钥](03-operations/01-configuration-reference.md#签名密钥)、[消息、色板与游戏目录](03-operations/01-configuration-reference.md#消息色板与游戏目录)、世界游戏参数、赛程投票、原生侧栏与坐标格式 |

## 2. 游戏玩法与地图制作

| 文档 | 内容说明 |
| --- | --- |
| [游戏指南](02-games/01-games.md) | 23 项游戏的命令标识与配置键、玩法与计分细则、[霜冻决斗](02-games/01-games.md#霜冻决斗)、[合成盛宴](02-games/01-games.md#合成盛宴)以及虚拟地图机制 |
| [比赛启动指南](02-games/02-game-start.md) | 手动局与正式赛开局条件、正式地图池选图、按队数动态分区和决赛到场校验 |
| [Map Studio 地图编辑与发布](02-games/03-map-editing.md) | 本地模板工作台、四页检查器、副本同步、[正式赛九图扩容](02-games/03-map-editing.md#正式赛九图扩容)、草稿发布、Bingo 预设和 BuildMart 蓝图管理 |
| [自由游玩模式（DAILY）](02-games/04-daily-mode.md) | 日常队列匹配、同行小队、速通猎人与 Bingo 日常局、独立战绩和 PAPI 占位符 |
| [积分、观战与展示](02-games/05-presentation.md) | 离场标记、轮次权重、[正式赛投票池与计分](02-games/05-presentation.md#投票与计分)、主题色板、跨服聊天、PlaceholderAPI 与内置侧栏 |
| [激流勇进关卡与编排](02-games/06-riptide-stage-mechanics.md) | 关卡池随机编排、分批隐藏与整关显现、木筏机制、四拍节奏门和地图试玩 |
| [激流勇进 HITW 建筑目录](02-games/07-riptide-hitw-catalog.md) | 内置墙体资源来源、建筑快照、有效通行几何面积与难度评级 |
| [激流勇进规则体验场地](02-games/08-riptide-introduction.md) | 90 秒教学航线、救回逻辑、教学世界配置与独立生命周期 |
| [合成盛宴新手教学](02-games/09-crafting-feast-tutorial.md) | 正式首轮 180 秒队内餐厅教学目标、提示节奏与实现结构 |

## 3. 命令与协议参考

| 文档 | 内容说明 |
| --- | --- |
| [命令参考](03-reference/01-commands.md) | 权限划分、玩家命令、队伍管理、管理命令、[Map Studio 命令](03-reference/01-commands.md#map-studio)和正式赛事操作 |
| [Laser 枪械系统](03-reference/02-laser-weapons.md) | 枪械参数分段、[姿态散布与移动效果](03-reference/02-laser-weapons.md#生命周期姿态散布与移动效果)、[快捷栏与近战](03-reference/02-laser-weapons.md#快捷栏与近战)、[换弹规则](03-reference/02-laser-weapons.md#换弹规则)、[爆头判定](03-reference/02-laser-weapons.md#命中反馈与轨迹)和[敌我识别](03-reference/02-laser-weapons.md#敌我识别) |
| [AuthBridge 与 AuthProxy 同步协议](03-reference/03-auth-bridge-protocol.md) | HMAC 签名规范、账号同步事件、ACK 游标、维护控制任务与日常榜推送协议 |

## 4. 架构设计与开发契约

| 文档 | 内容说明 |
| --- | --- |
| [架构总览与开发指南](04-development/01-development.md) | 模块依赖方向、服务启动装配、数据目录规范、坐标标准与开发期静态检查 |
| [测试体系与验证层次](04-development/02-testing.md) | [场地会话与动态分区回归](04-development/02-testing.md#场地会话与动态分区回归)、四方言隔离数据库与 Redis 集成测试以及原生服验收层次 |
| [旁观、实体显隐与 Tab 契约](04-development/03-spectator-visibility-contract.md) | [离场原因](04-development/03-spectator-visibility-contract.md#离场原因)、真实模式投影、Blink-Cut、行为资格校验与[两项游戏的定位栏](04-development/03-spectator-visibility-contract.md#烫手鳕鱼与跑酷追击定位栏) |
| [玩家身份、登录链路与 UUID 契约](04-development/04-player-uuid-contract.md) | 离线与档案 UUID 策略、代理准入、AuthMe 同步、转发凭据和冻结映射迁移 |
| [地图模板、空间网格与世界虚拟化](04-development/05-world-templates-and-virtualization.md) | 结构版本、不可变发布修订、世界指纹、局部坐标、[编辑沙盒与发布](04-development/05-world-templates-and-virtualization.md#编辑沙盒与发布)、空间网格与蓝图缓存 |
| [游戏接入、机制组合与地图开发](04-development/06-game-integration.md) | [游戏接入表](04-development/06-game-integration.md#游戏接入表)、[23 项架构矩阵](04-development/06-game-integration.md#二十三项游戏场地与会话架构矩阵)、[配置与展示验收](04-development/06-game-integration.md#新游戏的配置与展示验收)、[新游戏接入骨架](04-development/06-game-integration.md#新游戏接入骨架)和[动态分区缩放](04-development/06-game-integration.md#地图副本与动态分区缩放) |
| [比赛生命周期、阶段任务与并发准则](04-development/07-match-lifecycle.md) | [场地阶段](04-development/07-match-lifecycle.md#场地阶段)、事件作用域、时钟调度、结算恢复和跨轮交接细节 |
| [四方言数据库、积分 WAL 与交付准则](04-development/08-data-and-delivery.md) | 数据库迁移、投票池同步、积分预写日志、日常战绩、跨主机赛事同步和发布回退 |
| [展示资源与渲染契约](04-development/09-presentation-resources.md) | 配置快照、游戏展示目录、[消息键命名与迁移](04-development/09-presentation-resources.md#消息键命名与迁移)、MiniMessage 安全插值、声明式菜单、双模式侧栏与[跨服展示快照](04-development/09-presentation-resources.md#跨服任务与卡片资源) |
| [Bingo 共享引擎与 Folia Worker 开发准则](04-development/10-bingo-development.md) | 本地与远端执行、题库扩展、事件判题、计分重放、实体线程与世界交还 |
| [开发规范与约束](04-development/11-engineering-constraints-and-standards.md) | 依赖红线、不可变修订、满编几何标准、先传后设模式、23 项逐游戏重连表、正式 Bot 和发布检查 |

## 5. 验证与回归手册

| 文档 | 内容说明 |
| --- | --- |
| [比赛启动与分区验证](05-validation/01-game-start-validation.md) | 全游戏开局检查、[动态分区与分席](05-validation/01-game-start-validation.md#动态分区与分席)、容量覆盖反例和启动失败回滚 |
| [旁观与玩家可见性验证](05-validation/02-spectator-visibility-validation.md) | 逐游戏行为资格检查、模式包投影、完整 Tab、Blink-Cut 探针与结算交接复核 |
| [Bingo 容量与性能验证](05-validation/03-bingo-performance-validation.md) | 压力模型、64 席真实连接验证方法、关键性能指标采集和调优方向 |
| [BuildMart 蓝图与遮挡验证](05-validation/04-buildmart-blueprint-validation.md) | 材料清单缓存、完成判定等价规则、交互保护与六面遮挡检查 |
| [Riptide 编辑器性能检查](05-validation/05-riptide-editor-performance.md) | 轻量侧栏校验与完整赛道搜索分离、缓存边界和性能采样方式 |
| [比赛生命周期隔离回归](05-validation/06-lifecycle-regression.md) | 五客户端并发、跨轮重连、日常并行、动态分区缩放、双槽轮换和数据库核对 SQL |
| [Bingo 回归与排障](05-validation/07-bingo-regression.md) | 可核算固定卡、双端并发测试、三阶段重连、故障恢复矩阵和只读核查 SQL |

## 6. 无人值守测试与工具

| 文档 | 内容说明 |
| --- | --- |
| [无人测试设计](06-unattended-testing/01-game-test-research.md) | 测试身份与租约、结构化遥测、客户端显示校验、观察会话和 RCON 受管开赛协议 |
| [无人测试游戏矩阵](06-unattended-testing/02-game-test-matrix.md) | 九组多场回归套件（含 16 队满编）、[奇数队与非满员队伍回归](06-unattended-testing/02-game-test-matrix.md#队伍规模与轮空回归)以及 23 项游戏的重连与故障恢复表 |
| [无人测试能力与验收边界](06-unattended-testing/03-game-test-progress.md) | 各测试层次能够证明的范围、Bingo 原生验收项和正式 Bot 的能力边界 |

## 其他模块文档

- [协议客户端（Harness）](../harness/protocol-client/README.md)：Node 24 协议客户端、回归测试套件和正式赛 Bot 守护进程
- [游戏行为脚本（Action Profiles）](../harness/protocol-client/src/profiles/README.md)：各游戏客户端的动作脚本与输入约束
- [维护脚本说明](../scripts/README.md)：Java 代码格式化、源码布局检查、旁观契约检查、文档校验和 BuildMart 只读审查工具
- [LoadTest 压测插件](../world/world-loadtest/README.md)：隔离 Folia 环境下的区块加载与实体压力测试工具
- [Bingo 任务图像来源](../core/core-games/src/main/resources/bingo/taskimages/SOURCES.md)：任务图集图片出处与版权说明
