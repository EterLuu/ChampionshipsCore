# 可选认证组件部署

如果玩家要先在网站（例如 cc-web）注册和审核，再用同一个账号进服，就需要安装 AuthProxy 和 AuthBridge。只搭单服、不接外部账号平台时，可以跳过本页。

两个插件配合工作：

- **AuthProxy** 装在 BungeeCord 代理上。玩家连接代理时，它检查账号是否绑定、是否被封禁，并把平台登记的 UUID 交给后端。
- **AuthBridge** 装在 Paper 主服上。它把平台上的账号和密码同步到 AuthMe，在账号维护期间锁住登录，并再次核对玩家实际使用的 UUID。

玩家进服时会依次经过代理准入、后端 UUID 核对和 AuthMe 密码登录。任何一步不通过，都会看到对应的提示。身份平台需要实现 [认证同步协议](../03-reference/03-auth-bridge-protocol.md)。

## 准备与安装

| 组件 | 要求 |
| --- | --- |
| Java | 25，构建和运行都需要 |
| AuthBridge | Paper 26.3，并已安装 ChampionshipsCore、PacketEvents 2.14.0 和 AuthMe。编译使用 AuthMe 5.7.0，Paper 端可以搭配 AuthMe 6.0.1-b2770 运行 |
| AuthProxy | BungeeCord，编译 API 为 `26.1-R0.1-SNAPSHOT`，不支持 Velocity |
| 身份平台 | 代理和 Paper 都能访问，并准备好一把至少 32 个 UTF-8 字节的 AUTH 随机密钥 |

在仓库根目录构建两个插件：

```bash
mvn -B -ntp -pl auth/auth-bridge,auth/auth-proxy -am clean package
```

首次安装按下面的顺序进行：

1. 从 `auth/auth-bridge/target/` 和 `auth/auth-proxy/target/` 取出插件，分别放进 Paper 和 BungeeCord 的 `plugins/` 目录。
2. 各启动一次，生成 `ChampionshipsAuthBridge/config.yml` 和 `ChampionshipsAuthProxy/config.yml`，然后停服。默认密钥只是占位值，两个插件在填好有效密钥之前都不会正常工作，AuthProxy 初始化失败时还会直接关闭代理。
3. 按下一节填写平台地址、密钥和提示文字。
4. 启动并完成 [身份一致性检查](#上线前的身份一致性检查)，再开放玩家进入。

以后升级时，AuthBridge 放进 Paper 的 `plugins/update/`，AuthProxy 直接替换 BungeeCord `plugins/` 里的同名文件，具体步骤见 [插件升级](../../README.md#插件升级)。

## 填写配置

### 连接身份平台

两个插件的 `api` 段写法相同，填写各自能访问的平台地址和同一把 AUTH 密钥。保留文件顶部自动生成的版本头，不要改动：

```yaml
api:
  base-url: https://identity.example.com
  hmac-secret: ""  # 填写与身份平台相同的 AUTH 密钥
  allow-insecure-private-http: false
  poll-seconds: 10
  long-poll-seconds: 20
  connect-timeout-seconds: 5
  request-timeout-seconds: 10
```

- **地址**：建议使用 HTTPS。通过明文 HTTP 访问本机以外的地址时，必须把 `allow-insecure-private-http` 设为 `true`，这只适合受信任的内网。
- **同步方式**：插件追上最新进度后会使用长轮询，平台有新事件就立即返回。`long-poll-seconds` 默认 20 秒，最多 25 秒，设为 0 则按 `poll-seconds` 定时查询。中间有反向代理时，它的读取超时要比长轮询时间更长。
- **请求身份**：平台把两个插件分别识别为 `auth-proxy` 和 `auth-bridge`，名称由程序固定，不需要填写。

### 修改玩家提示

默认提示里带有示例群号，上线前要换成自己的联系方式。两边都有 `messages.unbound`、`messages.banned`、`messages.revoked`、`messages.maintenance` 和 `messages.unavailable`，AuthBridge 另外还有 `messages.uuid-mismatch` 和 `messages.username-updated`。封禁原因、到期时间和时区的显示方式在 `ban-presentation` 中设置，详细说明见 [配套插件](../03-operations/01-configuration-reference.md#配套插件)。

### 限制 Bot 的登录来源

身份平台会告诉两个插件哪些账号是 Bot，以及它们可以从哪些网段登录。平台没有提供这项资料时，插件才使用本地的 `bot.username-prefix` 和 `bot.allowed-cidrs` 判断：名字以该前缀开头的账号只能从列表中的网段登录。列表默认为空，这时会拒绝所有匹配前缀的账号。

名字前缀只会带来限制，不会给账号任何豁免。

### AuthBridge 准入模式

未绑定、已撤销和被封禁的玩家只需要在一个地方拦截。`access.admission-owner` 决定由谁来做：

| 取值 | 什么时候使用 | AuthBridge 的工作 |
| --- | --- | --- |
| `PROXY`（默认） | 前面有 AuthProxy | 同步 AuthMe 账号、执行维护锁、核对后端实际 UUID，由 AuthProxy 负责拦截 |
| `BRIDGE` | 没有 AuthProxy | 除上述工作外，还直接在 Paper 上拒绝不符合条件的玩家 |

`access.fail-closed-before-first-sync` 默认开启，只在 `BRIDGE` 模式下起作用。第一次完整同步完成之前，AuthBridge 会拒绝玩家进入，避免在资料不全时误放行。

### AuthProxy 离线缓存与动态后端解析

**平台暂时连不上时**，AuthProxy 可以使用本地保存的账号资料继续放行。`offline-cache.enabled` 控制是否启用，`offline-cache.max-stale-hours` 限制缓存能用多久，设为 0 表示不按时间过期。缓存只对成功同步过的玩家有效。陌生玩家、密钥校验失败和平台返回异常内容时，都不会因为有缓存而放行。

**后端运行在 Docker 容器里时**，容器重建后 IP 可能会变，而 BungeeCord 会一直使用启动时解析到的地址。把这些后端的名称写进 `backend-routing.resolve-on-connect`，代理就会在每次新建连接时重新解析主机名：

```yaml
backend-routing:
  resolve-on-connect: [cc, bingo]
```

列表里填写的是 BungeeCord `servers` 下的名称，例子中的两个名称要换成自己的。使用时注意：

- 修改列表或后端地址后，必须完整重启代理，热重载不会生效。
- DNS 结果仍受 JVM 缓存影响，容器刚重建时可能要稍等片刻再重连。
- 这项设置只影响地址解析，不改变端口、访问限制和身份检查，也不需要更新 Core 或 World Worker。

## 上线前的身份一致性检查

接入外部账号后，最常见的问题是各个环节拿到的 UUID 不一致。玩家看起来能正常进服，成绩和队伍却记在另一个身份下面。开放之前请逐项确认：

1. 设置 Core 的 `identity.mode`。独立离线服使用 `OFFLINE`，通过正版或统一档案登录的服务器使用 `PROFILE_UUID`。
2. 使用代理 UUID 转发或 authlib-injector 时，确认整条链路上的每个环节都返回相同的 UUID。
3. 用一个测试账号进服，对比五个位置的 UUID：平台档案接口、AuthProxy 登录结果、Paper 的 `Player#getUniqueId()`、Core 的队伍记录和 AuthMe 资料。
4. 逐个测试异常情况：未绑定、已撤销、已封禁、维护中、平台断网、密钥错误，以及登录后和比赛中的断线重连。

已有玩家的 UUID 需要更换时，按 [UUID 迁移规范](../04-development/04-player-uuid-contract.md#5-uuid-迁移规范) 操作。只改配置文件，不会迁移数据库里的成绩和队伍。

## 正式 Bot 与测试席位

正式赛 Bot 和测试 Bot 使用同一把 BOT 密钥 `CC_BOT_HMAC_SECRET`，但它们的授权方式完全不同。

| 类型 | 谁来授权 | 怎样运行 |
| --- | --- | --- |
| 正式赛 Bot | 管理员在 cc-web 审核并确认纯 Bot 队伍 | Bot 主机上的守护进程按队登录和退出 |
| 测试 Bot | Core 在开启测试后向 cc-web 申请租约 | 协议客户端使用 cc-web 预先创建的专用测试账号 |

两类 Bot 每次登录和重连，都会重新核对账号状态、来源网段和 UUID。赛事结束后，要确认正式 Bot 的临时凭据已经停用。守护进程的操作方法见 [正式 Bot 守护进程](../../harness/protocol-client/README.md#正式赛纯-bot-参赛守护进程competition-supervisor)。

需要运行自动化测试时，在 Core 中填写 CORE 密钥并打开测试开关：

```yaml
leaderboard-sync:
  base-url: https://identity.example.com
  hmac-secret: ""  # 填写 CORE 密钥
test:
  enabled: true
```

然后执行 `/cc game test lease web`，Core 会取得测试账号的当前 UUID 和带签名的租约。测试客户端自己不能指定 UUID。Core 和 World Worker 的 `test.enabled` 都默认关闭，只在确实要跑测试的环境里打开。自动调度测试比赛还需要 RCON 密码，Bot 只登录或挂机时不需要。

后端设置了 `online-mode=false`，只表示玩家经由代理进入，不能据此判断应该使用哪种 UUID。完整的测试流程见 [无人测试设计](../06-unattended-testing/01-game-test-research.md)，三把密钥的用途见 [签名密钥](../03-operations/01-configuration-reference.md#签名密钥)。

### 测试登录联调

测试 Bot 要等 AuthMe 确认登录之后，才能从 Core 转去世界服。Core 和 AuthBridge 通过共用接口传递这个确认结果，所以两个插件要来自同一次构建，并在同一个维护窗口更新。

联调时，在隔离环境里让一个已有席位的测试 Bot 重新进入 Core，确认每次连接都按以下顺序发生：

1. Bot 进入 Core。
2. AuthMe 确认登录成功。
3. Bot 离开 Core，转往 World Worker。

客户端发出了登录命令，不等于服务端已经确认。等待期间如果玩家退出、租约被撤销、等待超时，或者收到的是旧连接的回调，都不应该触发转服。普通玩家不受这套等待规则影响。验证步骤见 [三阶段重连](../05-validation/07-bingo-regression.md#三阶段重连)。

## 持久状态文件

| 插件 | 文件 | 保存的内容 |
| --- | --- | --- |
| AuthProxy | `state.properties` | 账号准入资料、封禁缓存和同步进度 |
| AuthBridge | `state.yml` | 本地账号状态和同步进度 |

升级插件时要保留这两个文件。删除后会丢失同步进度，平台离线时也没有缓存可用。需要迁移身份数据时，按 [认证同步协议](../03-reference/03-auth-bridge-protocol.md) 单独处理。

## 代理转发凭据

如果后端端口能从外部直接访问，别人就可能绕过代理，伪造身份连接 Paper 或 Folia。转发凭据用来堵住这个缺口：AuthProxy 每次连接后端时签发一张一次性票据，AuthBridge 和 World Worker 验证通过后才允许登录。

票据绑定了 UUID、用户名、客户端 IP 和 Bot 标记，不能换给别人用，也不能重复使用。无论是否启用这项功能，代理都会清除客户端自己带来的票据标记。

### 选择验证模式

代理端用 `forwarding-ticket.enabled` 控制是否签发，后端用 `forwarding-ticket.mode` 控制怎样验证：

| 后端模式 | 没有票据 | 有票据 |
| --- | --- | --- |
| `DISABLED`（默认） | 允许 | 不检查 |
| `OPTIONAL` | 允许 | 必须验证通过 |
| `REQUIRED` | 拒绝 | 必须验证通过 |

密钥使用同一把 AUTH 密钥。AuthProxy 和 AuthBridge 自动使用各自的 `api.hmac-secret`，World Worker 要在 `forwarding-ticket.hmac-secret` 里单独填写。

### 分步启用

先让后端能够识别票据，再让代理开始签发，最后才强制要求。这样中间任何一步出问题，玩家都还能进服。不要把这项切换和插件升级放在同一次操作里。每次重启前，先按 [三服滚动升级](../03-operations/01-deployment-and-migration.md#三服滚动升级) 确认三处在线人数全部为 0。

1. 把世界服和主服的 `forwarding-ticket.mode` 设为 `OPTIONAL`，重启这两台服务器。
2. 把 AuthProxy 的 `forwarding-ticket.enabled` 设为 `true`，重启代理。
3. 在隔离环境走一遍完整流程：首次进服、转入宾果飞速和速通猎人、返回 Core、断线重连。
4. 确认两端都能正常验票后，把后端模式改为 `REQUIRED` 并重启。

### 使用要求

- 各服务器的时钟要保持同步。票据默认 60 秒内有效，由 `forwarding-ticket.ttl-seconds` 控制，签发时间最多允许比后端时钟快 30 秒。
- 后端在内存里记录用过的票据，重启后会清空。
- `REQUIRED` 模式下，密钥为空或长度不足时，后端会拒绝所有玩家登录。
- 转发凭据不能代替防火墙，生产环境仍要禁止外部直接访问后端端口。
