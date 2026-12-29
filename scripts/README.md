# 维护脚本

`scripts/` 目录存放长期维护的开发校验脚本、BuildMart 离线只读审查工具和 `worker` 的 Folia 启动监督脚本。一次性迁移工具、临时实验和输出报告一律放在 `/tmp`。

## 脚本清单

| 脚本 | 作用 | 运行依赖 |
| --- | --- | --- |
| `format-java.sh` | 使用 Google Java Format 1.33.0（AOSP 四空格）格式化或检查全部 Maven Java 源码 | Bash、Git、ripgrep、curl、JDK 25、Python 3.11+ |
| `check-source-layout.py` | 校验两级 Maven 模块依赖方向、包归属（`DOMAIN_ROOTS`）、测试目录、生产 Java 零汉字、禁用单例与退役类型、禁止会话直接调 Bukkit 任务、YAML v2 规范，并禁止仓库根残留 `target/`、`logs/`、`paper.pid` 或 ZIP 文件 | Python 3.11+、PyYAML 6.0.2 |
| `check-docs.py` | 校验全仓 Markdown 的索引覆盖、相对链接、标题锚点、表格列数、仓库路径、Java/JS 类型、配置键、退役写法以及游戏三张核心表 | Python 3.11+ 标准库 |
| `check-spectator-contract.py` | 检查旁观模式常量归属和玩家直接显隐调用（`--strict` 发现违规返回非零） | Python 3.11+ 标准库 |
| [world-reset-loop.sh](world-reset-loop.sh) | `worker` Folia 监督启动脚本：子进程退出后每槽保留最新完整空闲代并清理多余受管维度与遗留 Chunky 任务，仅在收到监督重启标记且全服空闲时拉起新进程，兼容旧版硬链接交接，详见 [世界重置接入](../world/world-worker/README.md#世界重置接入) | Linux、Bash、支持 `mv -nT` 的 coreutils 与硬链接文件系统 |
| `test_host_deployment.py` | 验证 [tools/cc-bot](../tools/cc-bot) 与源码同步清单逻辑 | Python 3.11+、Node 24 |
| `buildmart_blueprint_audit.py` | 只读审查 BuildMart 蓝图难度与材料区覆盖率，导出 Markdown、CSV、JSON | Python 3.11+ 标准库 |

## 开发检查

首次运行前安装与 CI 一致的 Python 依赖：

```bash
python3 -m pip install PyYAML==6.0.2 ruff==0.11.13
```

从仓库根目录运行全套静态检查（两个 Python 检查器每次启动都会先跑内置自测）：

```bash
bash scripts/format-java.sh --check
python3 scripts/check-source-layout.py
python3 scripts/check-spectator-contract.py --strict
python3 scripts/check-docs.py
ruff format --check scripts && ruff check scripts
git diff --check
```

### 常见报错排查方向

| 检查项 | 排查要点 |
| --- | --- |
| Java 格式 | 去掉 `--check` 即可原地自动格式化（会自动下载并校验 SHA-256 缓存 GJF） |
| 源码布局与生产 Java | 运行时只能通过 SPI 调具体游戏；移动类同步迁测试；文案放 YAML，任务归 `PhaseGraph`/`RoundTasks`；退役类型列表见 [check-source-layout.py](check-source-layout.py) |
| YAML 结构 | 基于 PyYAML 6.0.2 节点树保留重复键与行号，对照 [配置参考](../docs/03-operations/01-configuration-reference.md) 修复 v2 头、坐标、语义色、消息键和紧凑槽位 |
| 旁观契约 | 收回旁观模式和显隐调用到统一所有者，再按 [旁观验证](../docs/05-validation/02-spectator-visibility-validation.md) 实测 |
| 文档校验 | 新指南必须直接链入 [docs/README.md](../docs/README.md)；同步维护 `GameTypeEnumTest` 读取的 [游戏指南](../docs/02-games/01-games.md) 三列表、`FormalEventMapResolverTest` 读取的 [游戏接入表](../docs/04-development/06-game-integration.md#游戏接入表) 七列表以及 [逐游戏重连表](../docs/04-development/11-engineering-constraints-and-standards.md#逐游戏重连表) |

完整 Maven 与 Node 回归命令见 [提交与发布检查清单](../docs/04-development/11-engineering-constraints-and-standards.md#八提交与发布检查清单)。

## BuildMart 审查

在游戏内保存材料区取得最新的 `assets/material-manifest.yml` 后，在根目录运行只读审查（不改动蓝图、配置或世界）：

```bash
python3 scripts/buildmart_blueprint_audit.py <蓝图文件或目录> \
  --manifest <材料清单.yml> --area-config <地图.yml> \
  --markdown /tmp/buildmart-audit.md --csv /tmp/buildmart-audit.csv \
  --json /tmp/buildmart-audit.json
```

离线审查支持的加工路径不能代替真机 Paper 配方与生存摆放验收，详细规则见 [BuildMart 蓝图验证](../docs/05-validation/04-buildmart-blueprint-validation.md)。
