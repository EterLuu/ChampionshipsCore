# 玩家身份、登录链路与 UUID 契约

离线加队、代理预登录、AuthMe 账号同步、队伍名册与赛事成绩必须始终解析到同一个 UUID。部署时必须为整条链路确立单一的身份来源，绝不允许在不同入口之间混用算法，或在查询失败、同名冲突时静默回退到另一套策略。

## 1. 目标与核心术语

在 ChampionshipsCore 体系中，外部身份平台负责账号审核、准入判定与资料同步，Core 负责持有比赛归属并按 UUID 关联队伍名册、积分成绩与玩家运行状态。以下是本文涉及的核心术语：

| 术语 | 含义与边界 |
| --- | --- |
| `OFFLINE` | Minecraft 原生离线 UUID，按 `UUID.nameUUIDFromBytes("OfflinePlayer:<name>")` 计算（名称大小写规范须与 Core 既有规则一致） |
| `PROFILE_UUID` | 由登录档案系统分配的 UUID，来源可以是 Mojang 官方、自建统一 UUID 身份平台或其他兼容 Yggdrasil 的档案目录 |
| profile directory | 支持按玩家名查询 `PROFILE_UUID` 的标准 HTTP 服务，固定路径为 `/users/profiles/minecraft/<name>` |
| current effective UUID | 外部身份平台为已绑定玩家当前生效的唯一 UUID；平台内部的历史迁移状态不会透传为 Core 的配置项 |
| server original identity | 外部身份平台中统一账户关联的服务器原始身份，只有离线身份（`OFFLINE`）与 Mojang 正版身份（`MOJANG`）两类，用于描述旧资料来源 |

Core 的 `identity.mode` 只接受 `OFFLINE` 和 `PROFILE_UUID` 两个合法值，填入其他值（包括身份平台内部模式或 Bridge 协议枚举）都会拒绝加载。切换模式时必须同步调整登录链路与档案服务地址；如果切换导致已有玩家的 UUID 发生变化，必须按 [UUID 迁移规范](#5-uuid-迁移规范) 执行显式迁移。

## 2. ChampionshipsCore 的身份规则

Core 的身份策略主要解决“管理员手里只有玩家名、而该玩家当前不在线”时如何确定持久化 UUID 的问题。Core 与认证插件共用 `shared/common` 的 `AuthIdentity` 完成用户名格式校验、UUID 解析与离线 UUID 计算；账号密码、皮肤和平台内部的身份切换则由外部身份平台负责。

| 业务场景 | `OFFLINE` 模式 | `PROFILE_UUID` 模式 |
| --- | --- | --- |
| 玩家当前在线 | 直接采用 `Player#getUniqueId()`，同时校验其与本地离线算法一致，不符即拒绝 | 直接采用 `Player#getUniqueId()`，不再额外查档案接口（由登录链路保证一致） |
| 玩家离线，按名字加队或建档 | 本地计算 `OfflinePlayer:<name>` 对应的 UUID | 请求 `identity.profile-api-base-url` 对应的 profile directory 并取返回 UUID |
| 档案查询失败或查无此人 | 不适用 | 立即报错终止操作，绝不回退生成离线 UUID |

### 2.1 配置方式与部署对照

```yaml
identity:
  mode: OFFLINE # 可选 OFFLINE 或 PROFILE_UUID
  profile-api-base-url: "https://api.mojang.com"
```

`identity.profile-api-base-url` 仅在 `PROFILE_UUID` 模式下生效，常见部署组合如下：

| 部署形态 | `identity.mode` | `identity.profile-api-base-url` | 在线登录 UUID 的来源 |
| --- | --- | --- | --- |
| 独立离线服 | `OFFLINE` | 忽略 | Paper / Bukkit 离线身份 |
| 独立正版服 | `PROFILE_UUID` | `https://api.mojang.com` | Mojang 正版登录档案 |
| 自建统一 UUID 服 | `PROFILE_UUID` | 外部身份平台的 profile API 基地址 | AuthProxy 或 authlib-injector 注入的同一档案 UUID |
| 其他 Yggdrasil 服 | `PROFILE_UUID` | 对应 Yggdrasil 服务的 profile API 基地址 | 该服务注入的登录 UUID |

在 `PROFILE_UUID` 模式下，查询从未进服玩家的唯一权威途径是 HTTP profile directory。绝不能依赖 `Bukkit.getOfflinePlayer(name).getUniqueId()`，因为它的结果取决于 authlib-injector 对已知玩家名的本地缓存，对未曾出现过的名字不具备确定语义。

### 2.2 一致性校验与同名冲突保护

1. **部署一致性**：`PROFILE_UUID` 模式下，profile directory 返回的 UUID 必须与该玩家实际登录时 Paper 暴露的 `Player#getUniqueId()` 完全一致；在线玩家操作直接信任后者，不重复调用 HTTP 查询。
2. **失败关闭**：只要档案接口返回 204/404、请求超时、非 2xx 状态、非法 JSON、缺失或非法 UUID，或者返回用户名与目标不匹配，离线建档和加队必须立刻失败。Core 绝不回退生成离线 UUID，也不拿平台账号 ID 或其他名字的缓存顶替。
3. **同名冲突拦截**：身份事务只以 `players` 和 `team_members` 判断当前名称归属，按忽略大小写的名字和目标 UUID 加锁核对。一旦目标用户名已被另一个 UUID 占用，普通建档、首次登录或加队一律拒绝，必须人工核实归属后走显式 UUID 迁移。历史积分表里的同名记录不能作为接管身份的依据。
4. **改名与替补保护**：队员关系、积分与比赛记录按 UUID 关联。普通大小写调整与获准改名只更新已确认 UUID 的记录；显式迁移只针对冻结的源 UUID 与目标 UUID 执行并保留 `isSubstitute` 替补标记，绝不按旧名字批量认领他人历史。
5. **图形界面 UUID 锁定**：在队伍管理菜单中选中在线或历史玩家后，后续删人或跨队迁移均锁定原队伍 ID 与该玩家的 UUID。转队在数据库事务内更新原成员行并保留 `isSubstitute`，若目标已被替换、玩家已离队或存在同名异 UUID 冲突，事务直接失败而不自动合并。正式赛程受理到名册释放期间的队伍锁定规则见 [队伍与身份](08-data-and-delivery.md#队伍与身份)。

### 2.3 预登录到进服的一次性交接

1. `PlayerListener` 在异步预登录阶段严格区分普通玩家身份与自动化测试租约，只有普通身份核验通过，或测试名册与签名租约校验通过，才会暂存准入结果。
2. `PendingLogins` 以“UUID + Paper 连接的 `getAddress()` 套接字地址”为键保存预登录结果，进服时一次性取出并忽略大小写核对用户名，有效期固定为 2 分钟。单凭同名、同 IP 或旧连接的 UUID 均无法复用。
3. 如果交接记录缺失、过期或不匹配，直接拒绝本次进服，绝不在主线程补查数据库。测试身份进服及等待 AuthMe 确认期间会持续核对原测试会话、代次与绑定，失效租约绝不会降级为正式身份。
4. 涉及该链路的代码改动，必须覆盖并发首次登录、重复登录、同名冲突、测试租约失效、改名以及带替补标记的重连测试（详见 [隔离数据库与 Redis 集成测试](02-testing.md#隔离数据库与-redis-集成测试)）。

### 2.4 同 UUID 连接替换

持久名册以 UUID 为索引，但在线状态、断开清理和延迟恢复必须按具体连接对象比对，因为同一 UUID 重连时可能复用相同的实体 ID，旧连接的迟到回调绝不能踢掉或抹除已经生效的新连接。

| 处理环节 | 必须执行的操作 |
| --- | --- |
| 身份复核 | 重新确认代理与后端的 UUID 及当前认证状态；正式 Bot 另需核验账号与分队资格 |
| 活体恢复 | 若 `PlayerStateService.needsRespawn` 为真，先完成原生重生（Folia 在对应实体线程等待放置完成） |
| 角色恢复 | 读取本轮名册、复活冷却与淘汰账本；原生重生不能把已出局选手变回存活参赛者 |
| 无有效比赛 | 按受管标记送回大厅并保留返回世界标识（排除管理员原版旁观），绝不用死亡坐标覆盖大厅返回点 |
| 旧连接退休 | 按 [死亡、原子复活与连接退休](03-spectator-visibility-contract.md#死亡原子复活与连接退休) 清理旧追踪、显隐矩阵和未完成传送 |

## 3. 登录链路与单一改写点

在 `PROFILE_UUID` 部署下，所有登录与管理入口必须产出同一个 UUID，并且整条登录链路中只允许存在一个改写登录 UUID 的权威节点：

```text
profile directory --(按名查询)--> AuthProxy / authlib-injector --(登录档案 UUID)--> Paper/Bukkit --(Player#getUniqueId)--> Core
       |
       +--(仅玩家离线时)-----------------------------------------------------> Core 管理命令
```

启用配套认证组件时，玩家先通过 BungeeCord 侧的 `auth/auth-proxy` 完成准入和 UUID 注入，进入后端 Paper 后再在游戏内完成 AuthMe 密码登录；`auth/auth-bridge` 负责同步 AuthMe 账号、核对 Paper 实际 UUID 与维护锁；World Worker 则沿用转发身份并核对本局名册。代理准入、AuthMe 登录和比赛到场三件事各自独立核验。

两端连接器均由 `AuthSyncLoop` 驱动增量拉取（追平积压后按 `api.long-poll-seconds` 发起长轮询，默认 20 秒、上限 25 秒，设为 0 则退回 `api.poll-seconds` 定时轮询）。应用事件后原子保存游标检查点，`ProxyAccessState` 通过 volatile 快照支持无锁并发读取，单人实时登录查询刷新缓存但不会推进增量游标。启用 `ProxyForwardingTicket` 后，代理会为每次后端握手与跨服切服独立签发一次性转发票据，由 AuthBridge 和 `world/world-worker` 使用共享 HMAC 密钥校验身份、时效与随机数，部署切换步骤见 [代理转发凭据](../01-getting-started/01-auth-deployment.md#代理转发凭据)。

### 3.1 AuthProxy 准入与缓存回退

AuthProxy 是统一 UUID 部署下的可选 BungeeCord 代理组件（纯 `OFFLINE` 部署无需安装）：

1. 启动时拉取全量获准玩家及当前有效 UUID，正常预登录优先实时查询最新准入结果，并将权威 UUID 写入代理连接。
2. 快照和增量流原子更新本地 `state.properties`，实时单人查询先更新内存并在短时间内合并落盘。只有遇到网络连接失败、DNS 故障、超时、HTTP 429 或 5xx 时，才允许回退查询已同步的同名可信缓存；401/403、其他 4xx、非法 JSON、未知状态以及缺失或非法 UUID 一律拒绝。
3. 离线回退严格复用缓存中的同一身份：从未完成快照且无单人缓存的未知玩家拒绝登录，已缓存的撤销、有效封禁和维护锁继续生效。
4. 若同时配合 authlib-injector 提供 Yggdrasil 档案与皮肤兼容，两者必须配置为返回同一个 UUID，后端任何组件不得再二次改写登录身份。

### 3.2 身份平台的统一账户、Yggdrasil 与皮肤

外部身份平台管理统一账户及其关联的服务器原始身份，原始身份仅分为两种：

| 原始身份类型 | 身份依据 | 对应 UUID |
| --- | --- | --- |
| `OFFLINE` | 服务器玩家名 | 按 `OfflinePlayer:<name>` 算法计算出的离线 UUID |
| `MOJANG` | Mojang 正版档案 | Mojang 官方档案接口返回的 UUID |

这两个类型只描述历史服务器资料的 UUID 来源，用于决定平台下发给 AuthBridge 的 `uuidSource`，既不改变 Core 的 `identity.mode`，也不影响统一登录查询接口。平台对外提供的 Yggdrasil 查询接口只返回已绑定玩家的 current effective UUID（未绑定或无有效 UUID 直接返回未找到，绝不回查 Mojang 冒充本服身份）。官方皮肤属于独立职责：平台可为已绑定玩家向 Mojang 查询并透传 `textures` 属性，但皮肤查询结果绝不参与登录 UUID 的生成、覆盖或回填。

### 3.3 AuthProxy 与 AuthBridge 的职责分工

AuthProxy 只要安装在 BungeeCord 上就固定承担前端准入决策（无模式开关）；Paper 侧的 AuthBridge 通过 `access.admission-owner` 在 `PROXY`（默认）和 `BRIDGE` 之间选择协作方式：

| 能力与场景 | AuthProxy（固定前端准入） | AuthBridge `PROXY` 模式 | AuthBridge `BRIDGE` 模式 |
| --- | --- | --- | --- |
| 拒绝未绑定、撤销与封禁 | 负责 | 信任代理判定，避免短暂同步差造成双重拦截 | 在 Paper 侧独立拦截登录 |
| 维护锁与迁移保护 | 负责 | 负责后端维护锁与迁移保护 | 负责后端维护锁并向玩家提示 |
| 身份平台临时不可达 | 按 `state.properties` 策略有条件回退 | 放行已过代理的连接，保留维护锁与 UUID 检查 | 按 `access.fail-closed-before-first-sync` 与本地缓存判定 |
| AuthMe 账号与密码同步 | 不接触密码哈希，不发写端 ACK | 负责 | 负责 |
| UUID 注入与后端校验 | 预登录注入有效 UUID | 核对 Paper 实际 Bukkit UUID，不一致即阻断 | 核对 Paper 实际 Bukkit UUID，不一致即阻断 |
| 撤销或封禁后的在线玩家 | 代理侧踢出 | 交由代理侧处理 | 同步事件后在 Paper 侧主动踢出 |
| 本地封禁持久化 | 写入 `state.properties` | 同步写入 `state.yml` 以便切换模式不丢记录 | 同步写入 `state.yml` 用于离线拒绝 |

带 BungeeCord 的生产环境推荐 AuthProxy 搭配 AuthBridge `PROXY` 模式；没有前端代理或需要 Paper 独立拦截时再启用 AuthBridge `BRIDGE` 模式。

## 4. AuthBridge 的协议边界

AuthBridge 只按平台事件中显式指定的 `uuidSource` 执行身份操作，从不读取或推测 Core 的 `identity.mode`，也不会把本地计算出的 UUID 回写给平台（常规 ACK 只提交事件游标，不附带 UUID 回写）。

| 事件类型 | 必需字段 | UUID 处理规则 |
| --- | --- | --- |
| 全量快照 / 账户下发 | `username`、密码哈希、修订号、`uuidSource` 及来源必需字段 | 按 `uuidSource` 解析有效 UUID 后写入 AuthMe 与本地状态；缺字段或解析失败整条拒绝 |
| `PASSWORD_UPDATED` | `authmeUsername`、密码哈希、修订号、`uuidSource` 及来源必需字段 | 解析 UUID 并记录本地状态，仅更新已有 AuthMe 账号密码，绝不自动新建缺失账号 |
| `USERNAME_UPDATED` | `oldAuthmeUsername`、`authmeUsername`、`uuidSource` 及来源必需字段 | 按来源解析当前有效 UUID，再更新 AuthMe、本地状态与 Core 名称 |
| UUID 迁移任务 | `fromUuid`、`toUuid`、任务标识与修订号 | 原样使用冻结值迁移，严禁从用户名重新计算任一端 UUID |

协议枚举 `uuidSource` 的三种合法值如下（详细字段见 [AuthBridge 与 AuthProxy 同步协议](../03-reference/03-auth-bridge-protocol.md)）：

| `uuidSource` | 必需附加字段 | AuthBridge 执行方式 | 适用场景 |
| --- | --- | --- | --- |
| `UUID` | `minecraftUuid` | 校验格式后直接使用 | 平台已确定当前有效 UUID（例如统一 UUID 或已完成迁移） |
| `OFFLINE` | 无 | 按事件 `username` 执行离线算法计算 | 写入原本按离线 UUID 运作的服务器资料 |
| `ONLINE` | 无 | 仅请求 Mojang 官方 `/users/profiles/minecraft/<name>` 并核对用户名，失败即拒签 | 写入原本按 Mojang 正版 UUID 运作的服务器资料 |

## 5. UUID 迁移规范

当玩家身份需要在 `SERVER_UUID` 与 `CUSTOM_UUID` 之间双向迁移时（无论原身份是离线还是正版），单纯修改 Core 的 `identity.mode` 都不会迁移数据库里的既有记录，必须通过带完整审计的冻结映射控制任务执行：

1. **停服准备与备份**：停止全部比赛并禁止相关玩家登录，完整备份 Core、AuthMe 与外部身份平台数据库，生成并人工核对 `old name -> fromUuid -> toUuid` 映射清单。
2. **冻结映射任务**：在身份平台创建带唯一 ID 的 `IDENTITY_MODE_MIGRATION` 控制任务，把每位玩家的 `fromUuid` 和 `toUuid` 冻结进任务载荷，为所有启用写端分配独立 target。
3. **零人校验与事务执行**：AuthBridge 确认本服 0 人在线并开启维护锁后，通过 `PlayerIdentityMigrationEvent` 将冻结映射交给 Core 在数据库事务内执行迁移，等待提交完成后再同步更新 AuthMe 与本地状态。若 Core 未就绪、事务失败或超时，立即上报失败且不提交 target。
4. **一致性复核**：确认全部 `toUuid` 无重复、外键关联行数正确、数据库中无旧 UUID 残留，且目标 UUID 与 profile directory 返回一致。
5. **切换或回滚**：全部启用写端提交成功后，身份平台才正式切换身份模式；任意写端失败均维持维护拦截，按备份或执行记录排查后使用同一份冻结映射重试。

常规“离线添加队员”走普通身份规则；一旦触发同名异 UUID 冲突，必须转入上述显式迁移流程。

## 6. 上线配置与验收清单

上线或调整身份链路建议按以下五步推进：

1. 按实际部署选择 Core 的 `identity.mode`：独立离线服填 `OFFLINE`，正版或统一 UUID 部署填 `PROFILE_UUID` 并配置正确的 `identity.profile-api-base-url`。
2. 搭配 BungeeCord / AuthProxy 时将 AuthBridge 的 `access.admission-owner` 设为 `PROXY`，无代理准入时设为 `BRIDGE`。
3. 先用单个测试账号贯通验证：档案接口返回值、AuthProxy 注入 UUID、Paper 后端 `Player#getUniqueId()`、Core 队员表 UUID 与 AuthMe 资料必须完全一致。
4. 若涉及存量 UUID 变更，先按第 5 节执行冻结映射维护任务，全部通过后再更新登录链路和 Core 配置并开放登录。
5. 在隔离测试服逐项跑完下方验收矩阵，再应用到正式环境。

| 验收场景 | 预期结果 |
| --- | --- |
| `OFFLINE` 模式离线加队 | 写入本地离线算法 UUID，玩家首次登录后 Bukkit UUID 完全一致 |
| `PROFILE_UUID` 模式离线添加已注册玩家 | 请求 profile directory 并写入其返回 UUID，玩家首次登录后自动识别队伍 |
| `PROFILE_UUID` 模式查询未知名或接口故障 | 命令直接失败报错，数据库不写入离线 UUID 或半成品记录 |
| `PROFILE_UUID` 模式在线玩家操作 | 直接采用 Bukkit UUID，不额外请求 profile directory |
| 同名异 UUID 冲突 | 普通建档、登录和加队均拒绝，提示走显式 UUID 迁移 |
| 官方皮肤透传 | 正常显示 Mojang `textures`，登录 UUID 保持为档案有效 UUID |
| AuthProxy 缺失有效 UUID | 实时与缓存均无有效 UUID 时拒绝登录，绝不生成离线 UUID |
| 平台不可达时的 AuthProxy | 已同步且未撤销/未封禁的玩家按同名缓存 UUID 放行，未知玩家拒绝 |
| 平台不可达时的 AuthBridge（`PROXY`） | 放行已过代理的连接完成后端登录，同时保留维护锁与 UUID 不一致拦截 |
| 平台不可达时的 AuthBridge（`BRIDGE`） | 按 `fail-closed-before-first-sync` 判定，已同步本地缓存继续执行准入 |
| AuthBridge 消费 `UUID` 事件 | 仅接受合法 `minecraftUuid`，不向平台回写 UUID |
| AuthBridge 消费 `OFFLINE` 事件 | 按事件用户名计算离线 UUID，与离线登录结果完全一致 |
| AuthBridge 消费 `ONLINE` 事件 | 仅查询 Mojang 官方档案，404、故障或名字不符直接拒绝事件，不回退离线 |
| 密码更新与身份迁移 | 密码更新不新建缺失账号，迁移严格按冻结映射执行并在失败时保持维护锁 |

认证插件的安装与密钥配置见 [认证部署指南](../01-getting-started/01-auth-deployment.md)，完整接口字段与重同步规则见 [AuthBridge 与 AuthProxy 同步协议](../03-reference/03-auth-bridge-protocol.md)。
