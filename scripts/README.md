# 维护脚本

`scripts/` 目录只存放长期维护的开发静态检查脚本、BuildMart 离线只读审查工具，以及 `worker` 的 Folia 启动监督脚本。开发检查一律从仓库根目录运行，运维脚本则按对应服务的工作目录调用。一次性数据迁移脚本、地图批处理工具、临时实验代码与输出报告统一放在 `/tmp`，不要提交进仓库。

## 脚本清单

| 脚本 | 作用 | 运行依赖 |
| --- | --- | --- |
| `format-java.sh` | 按 Google Java Format 1.33.0（AOSP 四空格）格式化或检查全仓 Maven Java 源码 | Bash、Git、ripgrep、curl、JDK 25、Python 3.11+ |
| `check-source-layout.py` | 校验两级 Maven 模块依赖方向、包归属（`DOMAIN_ROOTS`）、跨模块测试禁止、游戏命名空间、空包、生产 Java 零汉字、禁用单例与退役类型、禁止会话与场地直接调 Bukkit 调度、Worker 队伍与地图配置归属，并禁止仓库根残留 `target/`、`logs/`、`paper.pid` 或 ZIP 文件 | Python 3.11+、PyYAML 6.0.2 |
| `check-docs.py` | 校验全仓 Markdown 的索引覆盖、相对链接、标题锚点、表格列数、仓库路径、Java/JS 类型、配置键、退役写法以及三张游戏契约表 | Python 3.11+ 标准库 |
| `check-spectator-contract.py` | 按生产源码相对路径限定旁观模式常量的合法所有者，拦截越权的直接显隐调用与方法引用（`--strict` 发现违规返回非零） | Python 3.11+ 标准库 |
| [world-reset-loop.sh](world-reset-loop.sh) | `worker` 的 Folia 监督启动脚本：子进程退出后每槽保留最新完整空闲代，清理其余受管比赛维度与遗留 Chunky 任务；正常换代由插件进程内完成，仅在双槽空闲且全服无人并收到监督重启标记时拉起新进程，同时兼容旧版硬链接交接，详见 [世界重置接入](../world/world-worker/README.md#世界重置接入) | Linux、Bash、支持 `mv -nT` 的 coreutils、支持硬链接的文件系统 |
| `test_host_deployment.py` | 验证 Bot 运行端交付工具 [tools/cc-bot](../tools/cc-bot) 与源码同步清单行为 | Python 3.11+、Node 24 |
| `buildmart_blueprint_audit.py` | 只读审查 BuildMart 蓝图的材料覆盖率与合成难度，导出 Markdown、CSV 和 JSON 报告 | Python 3.11+ 标准库 |

## 开发检查

首次在本地运行静态检查前，安装与 CI 一致的 Python 依赖：

```bash
python3 -m pip install PyYAML==6.0.2 ruff==0.11.13
```

从仓库根目录运行全套静态检查（`check-source-layout.py` 与 `check-docs.py` 每次启动都会先跑内置的正反例自检，防止规则本身回归）：

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts && ruff check scripts
git diff --check
```

### 检查报错时如何排查

| 检查项 | 检查范围 | 修复原则 |
| --- | --- | --- |
| Java 格式 | 固定 Google Java Format 1.33.0（AOSP 四空格），首次运行自动下载并校验 SHA-256 缓存 | 去掉 `--check` 即可原地自动格式化全部源码 |
| 源码布局 | 根 POM 与两级子模块、内部循环与反向依赖、`DOMAIN_ROOTS`、跨模块拆包和测试归属 | 运行时只通过 SPI 调用具体玩法；移动类时同步迁移同包测试 |
| 生产 Java 规则 | 生产源码汉字、旧式颜色字面量、内部单例调用、退役类型以及会话/场地直接调 Bukkit 任务 | 玩家文案与日志全归 YAML，定时任务交给生命周期与 `PhaseGraph`/`RoundTasks`；退役清单见 [check-source-layout.py](check-source-layout.py) |
| YAML 配置结构 | 基于 PyYAML 6.0.2 节点树保留重复键、顺序与行号，核对受管版本头、结构化坐标、语义色、消息键、紧凑槽位和 21 项本地模板 | 对照 [配置参考](../docs/03-operations/01-configuration-reference.md) 直接修正源配置，不要绕过校验 |
| 旁观契约 | 只允许指定管理器和平台服务使用旁观模式常量，平台展示适配器仅切换非玩家 Display | 将越权的旁观模式与显隐调用收回到统一所有者，改完后按 [旁观验证](../docs/05-validation/02-spectator-visibility-validation.md) 实测 |
| 文档一致性 | 全仓 Markdown 的索引可达性、相对链接、标题锚点、表宽、仓库路径、类型、配置键和退役写法 | 新增指南必须从 [docs/README.md](../docs/README.md) 直接链入；禁用已退役路径与标识符 |

有三张文档表会被自动化测试直接读取解析，增删游戏或调整格式时必须同步维护：

- [游戏指南](../docs/02-games/01-games.md) 中的三列表，由 `GameTypeEnumTest` 和 `check-docs.py` 核验；
- [游戏接入表](../docs/04-development/06-game-integration.md#游戏接入表) 中的七列表，由 `FormalEventMapResolverTest` 和 `check-docs.py` 核验（同页其他表格必须放在独立的二级标题下）；
- [逐游戏重连表](../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) 中的三列表，由 `check-docs.py` 核验全部 23 个游戏条目完整且无重复。

完整的定向 Maven 与 Node 协议客户端测试命令，见 [提交与发布检查清单](../docs/04-development/11-engineering-constraints-and-standards.md#八提交与发布检查清单)。

## BuildMart 审查

先在游戏内的地图工作室保存材料区，取得最新的 `assets/material-manifest.yml`，再在仓库根目录执行只读审查（把尖括号参数替换成实际路径）：

```bash
python3 scripts/buildmart_blueprint_audit.py <蓝图文件或目录> \
  --manifest <材料清单.yml> --area-config <地图.yml> \
  --markdown /tmp/buildmart-audit.md --csv /tmp/buildmart-audit.csv \
  --json /tmp/buildmart-audit.json
```

脚本全程只读，不会修改任何蓝图、配置或世界文件。需要留意的是，离线脚本里支持的加工推导规则不能代替真机 Paper 上的实际合成配方和生存摆放验收，详细判定口径与原生检查见 [BuildMart 蓝图验证](../docs/05-validation/04-buildmart-blueprint-validation.md)。
