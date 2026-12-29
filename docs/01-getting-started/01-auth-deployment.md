# 可选认证组件部署

AuthBridge 和 AuthProxy 是 ChampionshipsCore 的可选认证组件，用于把游戏服接入统一的外部账号平台（例如 cc-web）。其中 AuthBridge 安装在 Paper 主服上，负责同步 AuthMe 账号、BCrypt 密码和身份维护控制任务；AuthProxy 安装在 BungeeCord 代理上，负责在玩家预登录阶段决定是否放行，并向后端注入权威 UUID。

两个插件都需要对接实现了 [认证同步协议](../03-reference/03-auth-bridge-protocol.md) 的身份平台。如果只是搭建单机或单服 Core，不需要安装它们。

## 运行要求与构建

- **Java**：构建和运行均要求 Java 25。
- **AuthBridge**：需要 Paper 26.3、ChampionshipsCore、PacketEvents 2.14.0 和 AuthMe。项目编译依赖 AuthMe 5.7.0，运行环境已验证兼容 Paper 端的 AuthMe 6.0.1-b2770。
- **AuthProxy**：需要 BungeeCord（项目编译 API 为 `26.1-R0.1-SNAPSHOT`），不支持 Velocity。
- **身份平台与密钥**：准备一台可连通的身份平台服务，以及一把长度不少于 32 个 UTF-8 字节的 AUTH 域随机密钥。

在仓库根目录一次构建两个模块：

```bash
mvn -B -ntp -pl auth/auth-bridge,auth/auth-proxy -am clean package
```

首次安装时，把两个模块 `target/` 下生成的 JAR 分别放进 Paper 和 BungeeCord 的 `plugins/` 目录，先启动一次让插件生成默认配置，随后停服再填写实际参数。

后续升级按 [插件升级](../../README.md#插件升级) 流程执行：AuthBridge 的同名 JAR 放入 Paper 的 `plugins/update/` 目录等待重启消费；AuthProxy 则直接替换 BungeeCord `plugins/` 根目录下的同名 JAR，完整重启代理后检查 `proxy.log.0` 中的启用日志和端口监听状态。

## 配置文件说明

`ChampionshipsAuthBridge/config.yml` 和 `ChampionshipsAuthProxy/config.yml` 都带有整数结构版本头 `dont-edit-this.version`。两端的 `migrateIfNeeded` 会在合并默认配置前调用 `ConfigUpgrade` 校验版本头并按需顺序转换，转换过程会完整保留各端凭据和管理员自定义消息。如果版本头缺失或超出支持范围，插件会直接拒绝加载，避免带着残缺配置上线；不要通过手工修改版本号来跳过转换。

两端共用的接口连接段写法如下，部署时分别填入各自能连通的身份平台地址和同一把 AUTH 密钥，其余节点保持结构不变：

```yaml
dont-edit-this:
  version: 2
api:
  base-url: https://identity.example.com
  hmac-secret: ""  # 部署时填入与身份平台一致的 AUTH 密钥
  allow-insecure-private-http: false
  poll-seconds: 10
  long-poll-seconds: 20
  connect-timeout-seconds: 5
  request-timeout-seconds: 10
```

几项关键连接与展示参数的说明如下：

- **长轮询机制**：`AuthSyncLoop` 追平积压的增量事件后会自动切入长轮询。`api.long-poll-seconds` 默认 20 秒、上限 25 秒；如果有新事件到达会立即返回，设为 0 则回退到 `api.poll-seconds` 定时轮询。如果前面有反向代理，网关的读取超时必须大于完整的长轮询等待时间。
- **客户端身份与协议安全**：AuthProxy 默认以 `auth-proxy` 身份发起请求，AuthBridge 默认以 `auth-bridge` 身份发起请求，两端与 cc-web 使用同一把 AUTH 密钥。AuthBridge 缺少有效密钥时会直接停止加载。远端地址建议使用 HTTPS；非回环地址的明文 HTTP 只有在显式设置 `allow-insecure-private-http: true` 后才会被允许。
- **玩家提示文案**：默认配置里带有示例性的账号绑定提示，上线前务必替换成自己的真实地址和群号。两端统一使用 `messages.unbound`、`messages.banned`、`messages.revoked`、`messages.maintenance` 和 `messages.unavailable`（AuthBridge 另外包含 `messages.uuid-mismatch` 和 `messages.username-updated`），通过内置 `ThemePalette` 和 `BanPresentation` 单次插值渲染。封禁默认原因、时间格式和时区由 `ban-presentation` 控制，转发票据被拒绝时的提示文案位于 `forwarding-ticket.rejected-message`。更多细节见 [配套插件配置](../03-operations/01-configuration-reference.md#配套插件)。

### AuthBridge 准入模式

AuthBridge 的 `access` 段提供 `fail-closed-before-first-sync`（首次同步完成前是否拒绝进入）和 `admission-owner` 两个核心开关。`admission-owner` 决定由哪一层拦截未绑定、已撤销或已封禁的玩家：

| `admission-owner` 取值 | 适用场景与分工 |
| --- | --- |
| `PROXY` | 前端已部署 AuthProxy，由代理在进入后端前拦截未绑定、撤销和封禁玩家；AuthBridge 专心负责 AuthMe 账号同步、维护锁控制和后端实际 UUID 核验 |
| `BRIDGE` | 没有前端 AuthProxy，需要由 AuthBridge 直接在 Paper 侧拒绝未绑定、撤销或封禁玩家 |

### AuthProxy 离线缓存与动态后端解析

- **离线缓存回退**：当身份平台短暂不可达时，AuthProxy 会根据 `offline-cache.enabled` 和 `offline-cache.max-stale-hours` 决定是否继续使用本地已同步的准入档案（`max-stale-hours: 0` 表示不按时间过期）。离线回退只针对已经同步过的已知玩家；未知玩家、密钥鉴权失败和非法响应永远不会触发回退放行。
- **Docker 容器动态后端解析**：如果后端 Core 或 World Worker 跑在重建后会更换 IP 的 Docker 容器里，可以在 AuthProxy 配置中设置 `backend-routing.resolve-on-connect: [cc, bingo]`（数组里填写 BungeeCord `servers` 中实际的后端服务名）。AuthProxy 会在代理启动完成、开始接收玩家之前保留这些后端的主机名，让 Netty 在每次新建连接时实时解析地址，从而避免 BungeeCord 长期缓存容器重建前的旧 IP。

使用动态后端解析时有几点边界需要注意：DNS 解析本身仍遵循 JVM 的 DNS 缓存策略，短时间缓存过期后重试即可连上新地址；该功能完整保留后端名称、端口、MOTD、访问限制和转发协议，不改变任何身份校验行为。因为不支持在线替换已有玩家所属的 ServerInfo，修改列表或后端地址后必须完整重启代理，不能用代理配置热重载生效。开启该配置只需要更新 AuthProxy，Core 和 World Worker 不需要同步改动。

## 上线前的身份一致性检查

接入外部账号平台后，最容易出问题的是“代理、Paper、Core 和 AuthMe 拿到的 UUID 不一致”。建议在开放玩家进入前逐项核对：

1. 根据登录链路正确设置 Core 的 `identity.mode`：独立离线服填 `OFFLINE`，通过正版或统一档案链路登录的服务器填 `PROFILE_UUID`。
2. 如果部署中开启了代理 UUID 转发或 authlib-injector，确认链路里的每一个环节返回的都是同一个 UUID（具体转发选项按所用代理和服务端配置）。
3. 拿一个测试账号完整进服一次，横向比对五个位置的 UUID 是否完全一致：身份平台档案接口返回的 UUID、AuthProxy 注入的登录 UUID、Paper 侧 `Player#getUniqueId()`、Core 队伍成员表记录的 UUID，以及 AuthMe 本地资料中的 UUID。
4. 在开放前把异常分支全部跑一遍：未绑定账号、已撤销资格、已封禁账号、维护锁开启期间、身份平台断网、错误 HMAC 密钥以及赛中或登录后的断线重连。
5. 如果需要对已有玩家切换 UUID，必须严格走 [UUID 迁移规范](../04-development/04-player-uuid-contract.md#5-uuid-迁移规范)。单纯改配置文件不会迁移数据库里的历史成绩和队伍记录。

## 正式 Bot 与测试席位

正式赛 Bot 和自动化测试 Bot 虽然都运行在客户端侧，但授权边界完全分开：

- **正式赛纯 Bot 队伍**：只接受管理员在 cc-web 审核并确认的分队名单，由 `bot` 上的守护进程按队控制登录和退场。代理和后端会核验账号状态、来源网段（CIDR）和当前有效 UUID，绝不靠玩家名前缀直接豁免；每次重连都会重新校验，赛事结束后应核对临时凭据已停用。操作方式见 [正式 Bot 守护进程](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor)。
- **自动化测试 Bot**：测试客户端和正式守护进程共用 BOT 域的环境变量 `CC_BOT_HMAC_SECRET`（固定身份 `cc-bot`），测试客户端向 cc-web 预配专用测试账号，不自行上报 UUID，仍由 AuthProxy 和 AuthBridge 核验网段、状态和实际身份。Core 侧则在自己的配置里填写 CORE 域密钥，开启 `test.enabled` 后执行 `/cc game test lease web`，以固定身份 `cc-core` 向平台申请当前档案 UUID 和带签名的测试租约（租约验签密钥由 CORE 密钥自动派生）：

```yaml
leaderboard-sync:
  base-url: https://identity.example.com
  hmac-secret: ""  # 部署时填入 CORE 密钥
test:
  enabled: true
```

Core 和 World Worker 的 `test.enabled` 默认均为 `false`，仅在确实需要运行受管测试的环境中显式打开。后端使用 `online-mode=false` 只是说明玩家经由代理进入，不能把后端传输模式当成 UUID 来源；Bot 的真实 UUID 依然由 AuthProxy、Paper、AuthBridge 和 Core 逐环确认。需要自动调度测试会话时另需配置 RCON 密码，仅登录或常驻的 Bot 不需要 RCON。完整流程见 [无人测试设计](../06-unattended-testing/01-game-test-research.md)，三域密钥对照见 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥)。

### 测试登录联调

Core 与 AuthBridge 共享测试登录确认回调接口，因此两端必须从同一提交配套构建，保持各自已安装的精确文件名，并在同一个维护窗口通过 Paper 的 `plugins/update/` 目录同时生效。

联调时请在隔离环境里让一名已占席的测试 Bot 重新进入 Core，观察并核对每次连接都严格按三阶段顺序推进：先进入 Core，再收到 AuthMe 登录确认，最后才允许离开 Core 转服到 Worker。客户端单方面发了登录聊天命令并不代表服务端已经确认通过；如果在等待确认期间玩家退出、租约被撤销、等待超时或收到旧连接的延迟回调，一律不能触发转服。普通玩家依然沿用原有登录策略。详细验证步骤见 [Bingo 三阶段重连](../05-validation/07-bingo-regression.md#三阶段重连)。

## 持久状态文件

AuthProxy 会把已同步的准入快照、封禁缓存和消费游标持久化在 `state.properties` 中，AuthBridge 则把本地同步状态持久化在 `state.yml` 中。日常升级插件时务必保留这两份状态文件，否则会丢失已确认的游标位置和离线封禁缓存。涉及身份迁移时，按 [认证同步协议](../03-reference/03-auth-bridge-protocol.md) 单独执行。

## 代理转发凭据

`ProxyForwardingTicket` 用于防止有人绕过 BungeeCord 直接连接后端 Paper 或 Folia 节点。开启后，AuthProxy 会在每次发起后端握手前清除客户端自行传入的 `;cct=` 标记，并现场签发一张一次性票据，把玩家 UUID、用户名、客户端 IP 和 Bot 标志一起签名绑定；AuthBridge 和 World Worker 收到连接后各自校验签名、有效期以及本机内存中的随机数防重放记录。

默认状态下，代理端 `forwarding-ticket.enabled: false`，后端 `forwarding-ticket.mode: DISABLED`。密钥配置很简单：World Worker 在自己的 `forwarding-ticket.hmac-secret` 中填入 AUTH 密钥；AuthProxy 和 AuthBridge 会自动复用各自配置里的 `api.hmac-secret`。

建议把转发凭据的切换与插件版本升级分开安排，避免一次变更叠加太多变量。下面每一步重启前，都要按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 核实三服在线人数全部为 0：

1. 先把 `worker`（World Worker）和 `paper`（AuthBridge）的 `forwarding-ticket.mode` 设为 `OPTIONAL` 并重启。这个过渡模式允许未带票据的连接先通过，但只要携带了票据就必须验签成功。
2. 再把 `proxy` 上 AuthProxy 的 `forwarding-ticket.enabled` 设为 `true` 并重启代理。
3. 在隔离环境完整验证一遍全链路：玩家首次进服、从 Core 转入 Bingo 和速通猎人、比赛结束后返回 Core，以及中途断线重连。确认两端验票日志全部正常。
4. 全部验证通过后，再把 `worker` 和 `paper` 的 `forwarding-ticket.mode` 收紧为 `REQUIRED` 并重启。

开启转发凭据后，各节点之间要保持系统时钟同步（默认 `forwarding-ticket.ttl-seconds` 为 60 秒，允许签发时间最多超前 30 秒）。各后端在内存中独立保存已使用过的随机数，服务端重启后会清空该记录。此外，转发凭据不能替代网络隔离，生产环境仍应通过防火墙禁止外部直接访问后端端口；在 `REQUIRED` 模式下，如果密钥为空或长度不合规，后端会直接拒绝玩家登录。
