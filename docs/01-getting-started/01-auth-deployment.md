# 可选认证组件部署

AuthBridge 在 Paper 上同步 AuthMe 账号、BCrypt 密码和身份控制任务；AuthProxy 在 BungeeCord 上决定准入并注入登录 UUID。两者需要实现 [同步协议](../03-reference/03-auth-bridge-protocol.md) 的外部身份平台，单服 Core 不依赖它们。

## 要求与构建

- JDK / Java 25。
- AuthBridge：Paper 26.3、ChampionshipsCore 与 AuthMe；项目编译依赖 AuthMe 5.7.0，运行端已验证 AuthMe 6.0.1-b2770（Paper）和 PacketEvents 2.14.0。
- AuthProxy：BungeeCord，项目编译 API 为 `26.1-R0.1-SNAPSHOT`。本模块不是 Velocity 插件。
- 可访问的兼容身份 API 和一把至少 32 个 UTF-8 字节的 AUTH 随机密钥。

从仓库根目录构建：

```bash
mvn -B -ntp -pl auth/auth-bridge,auth/auth-proxy -am clean package
```

首次安装时，把各模块 `target/` 中的插件 JAR 分别安装到 Paper 与 BungeeCord 的 `plugins/`，启动生成配置后停止服务端，再填写配置。

后续按[插件升级](../../README.md#插件升级)分别更新两端。AuthBridge 的同名 JAR 放入 Paper 的 `plugins/update/`。AuthProxy 直接替换 BungeeCord 的 `plugins/` 根目录下的同名 JAR，完整重启代理后核对 `proxy.log.0` 中的 AuthProxy 启用记录和监听状态。

## 配置

`ChampionshipsAuthBridge/config.yml` 和 `ChampionshipsAuthProxy/config.yml` 均为 v2。两端的 `migrateIfNeeded` 在合并默认值前使用 `ConfigUpgrade` 核验整数版本。基线固定为 2，后续按 `v -> v+1` 追加转换，保留各端凭据和自定义消息。越界或缺失版本时停止加载，禁止通过修改版本头跳过转换。下面是两端共用的片段，填写各自可达的地址和同一把 AUTH 密钥，保留其他设置。

```yaml
dont-edit-this:
  version: 2
api:
  base-url: https://identity.example.com
  hmac-secret: ""  # 部署时注入 AUTH
  allow-insecure-private-http: false
  poll-seconds: 10
  long-poll-seconds: 20
  connect-timeout-seconds: 5
  request-timeout-seconds: 10
```

`AuthSyncLoop` 追平增量后发起长轮询。`api.long-poll-seconds` 默认 20 秒，最大 25 秒，设为 0 时使用 `api.poll-seconds`。反向代理应允许请求等待完整周期。新事件到达后立即返回。

AuthProxy 自动发送 `auth-proxy`，AuthBridge 自动发送 `auth-bridge`。两端与 cc-web 的 AUTH 密钥必须相同。Bridge 缺少有效密钥时停止加载。远程接口推荐 HTTPS，非回环 HTTP 只有明确启用 `allow-insecure-private-http` 才被接受。替换生成的 `messages.*` 中账号绑定地址与提示文案，避免沿用模板中的示例或部署地址。

两端统一使用 `messages.unbound`、`messages.banned`、`messages.revoked`、`messages.maintenance` 和 `messages.unavailable`。Bridge 另有 `messages.uuid-mismatch` 和 `messages.username-updated`。两端使用内置 `ThemePalette` 和 `BanPresentation`，封禁原因与时间按模板单次插值。封禁缺省文案、时间格式与时区归 `ban-presentation`，后端转发拒绝文案归 `forwarding-ticket.rejected-message`。迁移保留自定义文本和密钥，升级后核对[配置参考](../03-operations/01-configuration-reference.md#配套插件)。

Bridge 的 `access` 只管理 `fail-closed-before-first-sync` 和 `admission-owner`。后者有两个选项。

| 值 | 适用场景 |
| --- | --- |
| `PROXY` | AuthProxy 在代理前端决定准入；Bridge 负责 AuthMe 同步、维护锁和实际 UUID 校验 |
| `BRIDGE` | 无代理准入时由 Bridge 拒绝未绑定、撤销或封禁玩家 |

AuthProxy 使用 `offline-cache.enabled` 和 `offline-cache.max-stale-hours` 控制已同步档案的故障回退。未知玩家仍被拒绝；鉴权错误和非法响应不会触发离线回退。

当 Core/Worker 使用会在重建时改变 IP 的 Docker 容器名时，在 AuthProxy 配置中设置 `backend-routing.resolve-on-connect: [cc, bingo]`（列表使用 Bungee `servers` 中的实际名称）。AuthProxy 在代理完整启动、接收玩家前保留这些后端的主机名，让 Netty 在新连接时解析地址，避免 Bungee 长期保存启动时的 IP。解析仍遵循 JVM DNS 缓存策略；短暂 DNS 缓存过期后可重新尝试连接。默认空列表沿用 Bungee 行为，静态地址无需开启。

该配置保留后端名称、端口、MOTD 和访问限制，不改变身份校验及转服协议。修改列表或后端地址后须完整重启代理，不支持在线替换已有玩家所属的 ServerInfo；不要用代理配置热重载发布这些修改。部署只需更新 AuthProxy 与该配置，Core 和 Worker 不需要同步升级协议。

## 身份一致性检查

1. 根据登录链路设置 Core `identity.mode`：独立离线服为 `OFFLINE`，档案登录链路为 `PROFILE_UUID`。
2. 在使用代理 UUID 转发或 authlib-injector 的部署中，确保所有环节返回相同 UUID；具体转发设置按所用代理与服务端配置。
3. 核对一个测试账户的档案 API UUID、代理登录 UUID、Bukkit `Player#getUniqueId()`、Core 队员记录和 AuthMe 资料。
4. 测试未绑定、撤销、封禁、维护、网络中断、密钥错误及重连行为。
5. 已有身份发生 UUID 变化时执行 [UUID 迁移流程](../04-development/04-player-uuid-contract.md#5-uuid-迁移规范)，只改配置不会迁移数据库。

## 正式 Bot 与测试席位

正式赛事只接收 cc-web 已确认分队。`bot` 由监督进程按队管理登录和退出。核对代理签发的身份、后端验证结果和当前 UUID，禁止用名字前缀授予豁免。每次重连重新验证。赛事结束核对临时凭据停用。操作见[正式 Bot](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor)。

## 测试 Bot 的身份链

测试客户端和正式监督进程都用 BOT 域的 `CC_BOT_HMAC_SECRET`，固定 ID 为 `cc-bot`。测试客户端向 cc-web 预配专用 Bot 账号，不提交 UUID。AuthProxy 与 AuthBridge 核对 CIDR、账号状态和实际登录身份。

Core 在自己的配置中填写 CORE 密钥。启用测试后，`/cc game test lease web` 使用该密钥请求当前 profile UUID 和签名租约，Core 自动派生租约验证密钥。服务器 ID 固定为 `cc-core`。

```yaml
leaderboard-sync:
  base-url: https://identity.example.com
  hmac-secret: ""  # 部署时注入 CORE
test:
  enabled: true
```

Core 与 Worker 的 `test.enabled` 可在生产与调试共用部署中显式打开，但默认保持关闭。服务器使用 `online-mode=false` 时，Bungee 仍然是登录入口；Bot 的 UUID 由 AuthProxy profile、Paper、AuthBridge 和 Core 共同确认，不能把传输模式当作 UUID 来源。完整流程见 [无人测试设计](../06-unattended-testing/01-game-test-research.md)。

三域密钥和离线测试见[签名密钥](../03-operations/01-configuration-reference.md#签名密钥)。自动调度会话另需 RCON 密码。仅登录或常驻的 Bot 无需 RCON。

### 测试登录联调

Core 与 AuthBridge 共享登录确认接口。从同一提交构建两个模块，沿用各自已安装文件名，在同一维护窗口通过 Paper 更新目录生效。Worker 核对比赛名册、到场与离服，代理负责转发身份。

在隔离环境让一个已占席 Bot 重新进入 Core。每次连接都要先看到加入、再看到 AuthMe 确认、最后才可能离开 Core 前往 Worker。客户端提交登录对话并不能证明服务端已通过。等待期间退出、租约撤销、超时或旧连接的回调均不得触发转服。普通身份按原登录策略处理。具体步骤见 [Bingo 三阶段重连](../05-validation/07-bingo-regression.md#三阶段重连)。

## 持久状态与兼容文件

AuthProxy 持久化到 `state.properties`，AuthBridge 持久化到 `state.yml`。更新插件保留这两份文件，以恢复游标、准入和封禁。UUID 迁移按[身份协议](../03-reference/03-auth-bridge-protocol.md)单独执行。

## 代理转发凭据

`ProxyForwardingTicket` 由 AuthProxy 签发，AuthBridge 和 WorldWorker 验证。代理默认 `forwarding-ticket.enabled: false`，后端默认 `forwarding-ticket.mode: DISABLED`。代理始终移除客户端传入的 `;cct=` 标记。

在 WorldWorker 的 `forwarding-ticket.hmac-secret` 填入 AUTH。AuthBridge 自动使用自己的 `api.hmac-secret`。开启代理的 `forwarding-ticket.enabled` 后，代理也使用自己的 `api.hmac-secret`。

将凭据模式切换与二进制升级分开安排。按[三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级)执行零在线检查和逐台重启。过渡期 `worker` 与 `paper` 可先配置 `OPTIONAL`，缺凭据仍允许连接，携带凭据必须验证。随后将代理的 `forwarding-ticket.enabled` 设为 `true`。确认签发正常后，在隔离环境覆盖首次进入、转到两种世界游戏、返回 Core 和断线重连，再收紧为 `REQUIRED`。全程限制后端直连，Worker 独立执行凭据检查。

代理每次连接后端都重新签发凭据，签名绑定 UUID、用户名、客户端 IP 和 Bot 标志。两端需保持时钟同步，默认 `forwarding-ticket.ttl-seconds` 为 60，最多允许签发时间超前 30 秒。各后端独立在内存中记录已用随机数，重启会清空记录。`REQUIRED` 模式下密钥不合规会拒绝登录。
