# 可选认证组件部署

AuthBridge 安装在 Paper 上，负责同步 AuthMe 账号、BCrypt 密码和身份维护任务；AuthProxy 安装在 BungeeCord 上，负责玩家预登录准入并注入有效 UUID。两个插件都需要对接实现 [同步协议](../03-reference/03-auth-bridge-protocol.md) 的身份平台（例如 cc-web）。如果只是单机或单服运行 Core，不需要安装它们。

## 运行要求与构建

- Java 25（构建与运行）。
- **AuthBridge**：Paper 26.3、ChampionshipsCore、PacketEvents 2.14.0 和 AuthMe（编译依赖 AuthMe 5.7.0，运行端兼容 AuthMe 6.0.1-b2770）。
- **AuthProxy**：BungeeCord（编译 API `26.1-R0.1-SNAPSHOT`），不支持 Velocity。
- 一台可访问的身份平台服务，以及一把至少 32 个 UTF-8 字节的 AUTH 域随机密钥。

从仓库根目录构建两个模块：

```bash
mvn -B -ntp -pl auth/auth-bridge,auth/auth-proxy -am clean package
```

首次安装时，把两个模块 `target/` 下的 JAR 分别放进 Paper 和 BungeeCord 的 `plugins/`，启动一次生成默认配置后停服，再填好实际参数。后续升级按 [插件升级](../../README.md#插件升级) 处理：AuthBridge 放入 Paper 的 `plugins/update/`；AuthProxy 直接替换 BungeeCord 的 `plugins/` 同名文件，重启后检查 `proxy.log.0` 中的启用和监听日志。

## 配置文件说明

`ChampionshipsAuthBridge/config.yml` 和 `ChampionshipsAuthProxy/config.yml` 均使用 `dont-edit-this.version: 2`。两端的 `migrateIfNeeded` 会在合并默认配置前用 `ConfigUpgrade` 校验版本头并按需升级，版本缺失或越界时直接拒绝加载。

两端共用的接口连接段如下（填入各自能连通的地址和同一把 AUTH 密钥）：

```yaml
dont-edit-this:
  version: 2
api:
  base-url: https://identity.example.com
  hmac-secret: ""  # 填入与身份平台一致的 AUTH 密钥
  allow-insecure-private-http: false
  poll-seconds: 10
  long-poll-seconds: 20
  connect-timeout-seconds: 5
  request-timeout-seconds: 10
```

关键配置说明：

- **长轮询**：`AuthSyncLoop` 追平积压事件后会发起长轮询，`api.long-poll-seconds` 默认 20 秒、上限 25 秒（设为 0 则回退到 `api.poll-seconds` 定时轮询）。反向代理的读超时应大于长轮询时长。
- **身份与协议**：AuthProxy 默认以 `auth-proxy` 身份请求，AuthBridge 默认以 `auth-bridge` 身份请求，两者共用同一把 AUTH 密钥；Bridge 缺少有效密钥会直接拒绝加载。远端地址建议使用 HTTPS，非回环 HTTP 只有在显式开启 `allow-insecure-private-http: true` 时才允许。
- **提示文案**：上线前记得把默认模板里的示例绑定地址替换为真实地址。两端共用 `messages.unbound`、`messages.banned`、`messages.revoked`、`messages.maintenance` 和 `messages.unavailable`（Bridge 另外包含 `messages.uuid-mismatch` 和 `messages.username-updated`），通过内置 `ThemePalette` 和 `BanPresentation` 单次插值渲染。封禁默认原因、时间格式与时区配置在 `ban-presentation`，转发票据拒绝文案在 `forwarding-ticket.rejected-message`。更多细节见 [配套插件配置](../03-operations/01-configuration-reference.md#配套插件)。

### AuthBridge 准入模式

AuthBridge 的 `access` 段提供 `fail-closed-before-first-sync` 和 `admission-owner` 两个开关，后者决定由谁做登录拦截：

| `admission-owner` | 适用场景 |
| --- | --- |
| `PROXY` | 前端已部署 AuthProxy，由代理拦截未绑定、撤销和封禁；Bridge 专心处理 AuthMe 同步、维护锁和后端 UUID 核验 |
| `BRIDGE` | 没有前端 AuthProxy，需要由 Bridge 在 Paper 侧直接拦截未绑定、撤销和封禁玩家 |

### AuthProxy 离线缓存与动态后端解析

- **离线缓存**：`offline-cache.enabled` 和 `offline-cache.max-stale-hours` 控制身份平台暂时不可达时是否回退已同步的本地档案。未知玩家、鉴权失败和非法响应不会触发离线回退。
- **容器动态解析**：当后端 Core 或 Worker 跑在重建后会换 IP 的 Docker 容器里时，在 AuthProxy 配置中设置 `backend-routing.resolve-on-connect: [cc, bingo]`（名称须与 BungeeCord `servers` 中一致）。AuthProxy 会在启动阶段保留这些后端的主机名，让 Netty 在每次新建连接时实时解析 DNS，避免 BungeeCord 长期缓存旧容器 IP。该配置不改变后端名称、端口、MOTD 或转发协议，修改后需要完整重启代理。默认空列表保持 BungeeCord 原生行为。

## 上线前的身份一致性检查

1. 按登录链路设置 Core 的 `identity.mode`：独立离线服填 `OFFLINE`，正版或统一 UUID 链路填 `PROFILE_UUID`。
2. 如果开启了代理 UUID 转发或 authlib-injector，确认全链路每个环节拿到的都是同一个 UUID。
3. 用测试账号逐项比对：身份平台档案接口返回的 UUID、AuthProxy 注入的登录 UUID、Paper `Player#getUniqueId()`、Core 队员表 UUID 和 AuthMe 本地资料。
4. 依次验证未绑定、已撤销、已封禁、维护状态、网络中断、错误密钥和断线重连场景。
5. 如果需要改变已有玩家的 UUID，必须走 [UUID 迁移流程](../04-development/04-player-uuid-contract.md#5-uuid-迁移规范)，单改配置不会迁移旧数据。

## 正式 Bot 与测试席位

- **正式 Bot**：只由管理员在 cc-web 确认分队，`bot` 的守护进程按队拉取并登录。代理和后端核验账号状态、CIDR 和当前 UUID，不靠名字前缀放行。操作方式见 [正式 Bot 守护进程](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor)。
- **测试 Bot**：测试客户端通过 BOT 域密钥 `CC_BOT_HMAC_SECRET`（固定 ID `cc-bot`）向 cc-web 预配测试账号且不自报 UUID；Core 通过自己的 CORE 域密钥执行 `/cc game test lease web` 申请带签名的租约（服务器 ID 固定为 `cc-core`，租约验签密钥由 CORE 密钥自动派生）：

```yaml
leaderboard-sync:
  base-url: https://identity.example.com
  hmac-secret: ""  # 填入 CORE 密钥
test:
  enabled: true
```

Core 和 Worker 的 `test.enabled` 默认均为 `false`，仅在需要执行受管测试时显式打开。后端使用 `online-mode=false` 仅代表通过代理接入，Bot 的真实 UUID 仍由 AuthProxy、Paper、AuthBridge 和 Core 逐环确认。完整流程见 [无人测试设计](../06-unattended-testing/01-game-test-research.md)，三域密钥对照见 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥)。

Core 与 AuthBridge 共享测试登录确认回调接口，需保证两端来自同一套兼容版本。联调时在隔离环境让测试 Bot 重连 Core，确认每次都严格按“进入 Core → AuthMe 确认 → 转服到 Worker”的顺序完成，中途退出、租约撤销或过期连接不能触发转服，步骤见 [Bingo 三阶段重连](../05-validation/07-bingo-regression.md#三阶段重连)。

## 持久状态文件

AuthProxy 把准入快照和游标保存在 `state.properties`，AuthBridge 把本地状态保存在 `state.yml`。插件升级时保留这两份文件，避免丢失同步游标和封禁缓存。

## 代理转发凭据

`ProxyForwardingTicket` 用于防止绕过代理直连后端：AuthProxy 在每次后端握手时清除客户端自带的 `;cct=` 标记并重新签发一次性票据（绑定 UUID、用户名、客户端 IP 和 Bot 标志），AuthBridge 和 World Worker 各自校验签名、时效和本机随机数重放记录。默认情况下代理 `forwarding-ticket.enabled: false`，后端 `forwarding-ticket.mode: DISABLED`。

配置密钥：World Worker 在 `forwarding-ticket.hmac-secret` 填入 AUTH 密钥；AuthProxy 和 AuthBridge 直接复用各自的 `api.hmac-secret`。

推荐的分步开启方式（与插件升级分开执行，每步重启前都按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 检查全服 0 人）：

1. 先将 `worker` 和 `paper`（AuthBridge）的 `forwarding-ticket.mode` 设为 `OPTIONAL`（没带票允许通过，带了票必须验签通过）并重启。
2. 再将 AuthProxy 的 `forwarding-ticket.enabled` 设为 `true` 并重启，在隔离环境验证首次进服、转入 Bingo/速通猎人、返回 Core 和断线重连。
3. 确认全部链路签发和验票正常后，再把后端模式收紧为 `REQUIRED`。

启用期间各节点应保持时钟同步（默认 `forwarding-ticket.ttl-seconds` 为 60 秒，允许签发时间最多超前 30 秒），后端网络仍需用防火墙禁止外部直连。`REQUIRED` 模式下如果密钥不合规会直接拒绝登录。
