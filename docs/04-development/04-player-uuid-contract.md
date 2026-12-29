# 玩家身份、登录链路与 UUID 契约

离线加队、代理预登录、AuthMe 同步、队伍名册和成绩记录必须解析到同一个 UUID，不能在不同入口之间混用或静默回退策略。

## 1. Core 身份模式与术语

Core 的 `identity.mode` 只接受两个值（其他值拒绝加载），与外部身份平台内部迁移状态解耦：

| 配置值 | 适用场景 | 离线按名查询方式 |
| --- | --- | --- |
| `OFFLINE` | 独立离线服务端 | 本地计算 `UUID.nameUUIDFromBytes("OfflinePlayer:<name>")` |
| `PROFILE_UUID` | 正版服、自建统一 UUID 服或 Yggdrasil 服 | 调用 `identity.profile-api-base-url` 的 `/users/profiles/minecraft/<name>` |

在线玩家操作统一直接使用 Bukkit / 代理传入的 `Player#getUniqueId()`（`OFFLINE` 模式额外校验它与离线算法一致，不符即拒绝）。`PROFILE_UUID` 模式下若档案接口返回 204/404、超时、非 2xx、非法 JSON 或名字不匹配，离线建档/加队直接失败报错，**绝不回退生成离线 UUID**。

常见部署配置对照：

| 部署形态 | `identity.mode` | `identity.profile-api-base-url` |
| --- | --- | --- |
| 独立离线服 | `OFFLINE` | 忽略 |
| 独立正版服 | `PROFILE_UUID` | `https://api.mojang.com` |
| 自建统一 UUID / Yggdrasil 服 | `PROFILE_UUID` | 对应身份平台的 profile API 基地址 |

Core 与认证组件共用 `shared/common` 的 `AuthIdentity` 做用户名校验和离线 UUID 计算。

## 2. 冲突保护、预登录交接与连接替换

- **同名冲突保护**：身份事务只认 `players` 和 `team_members` 的当前名称归属。如果目标用户名已被另一个 UUID 占用，普通建档、登录或加队一律拒绝，必须核实归属后走显式 UUID 迁移（不能靠历史分数里的同名记录顶替）。
- **菜单与转队约束**：图形界面选中在线或历史玩家后锁定其 UUID，删人或转队只操作该 UUID（保留 `isSubstitute`），同名异 UUID 会使事务失败，防止误合并。
- **预登录一次性交接**：`PlayerListener` 在异步预登录核验普通身份或测试租约后，以“UUID + Paper 套接字地址”为键存入 `PendingLogins`（有效期 2 分钟，一次性取出并忽略大小写核对用户名）。缺失、过期或不匹配时直接拒绝登录，不在主线程补查库。
- **同 UUID 连接替换**：持久名册按 UUID 索引，但退出清理、协议断开、预登录和延迟恢复必须比对具体连接对象，防止旧连接迟到回调踢掉或抹掉新连接。重连时先看 `PlayerStateService.needsRespawn` 完成原生复活，再按本轮名册恢复或清理回厅。

## 3. 登录链路与单一改写点

在 `PROFILE_UUID` 链路中，所有入口必须输出同一个 UUID，且一条登录链路只有一个负责改写登录 UUID 的组件：

```text
profile directory --(按名查询)--> AuthProxy / authlib-injector --(登录档案 UUID)--> Paper --(Player#getUniqueId)--> Core
       |
       +--(玩家离线时)------------------------------------------------------------> Core 管理命令
```

- **AuthProxy**：启动拉取全量获准档案与封禁，运行中实时查询 `/api/internal/bridge/login-profile/<username>` 并将有效 UUID 注入代理连接，同步写入 `state.properties`；仅在网络中断、DNS、超时、HTTP 429 或 5xx 时按策略回退可信本地缓存，4xx、非法响应、撤销、封禁与维护锁均直接拒绝。
- **皮肤与 Yggdrasil**：身份平台的 Yggdrasil 查询仅返回已绑定玩家的当前有效 UUID，不向 Mojang 回查冒充本服身份；皮肤 `textures` 透传独立于登录 UUID。
- **代理转发票据**：启用 `ProxyForwardingTicket` 后，代理为每次后端握手签发一次性票据，AuthBridge 和 World Worker 各自验签、验时效和验随机数（详见 [代理转发凭据](../01-getting-started/01-auth-deployment.md#代理转发凭据)）。

AuthProxy 与 AuthBridge 在两种准入模式下的分工：

| 职责 | AuthProxy（固定前端准入） | AuthBridge `PROXY` 模式 | AuthBridge `BRIDGE` 模式 |
| --- | --- | --- | --- |
| 拒绝未绑定、撤销、封禁 | 负责 | 信任代理结果 | 在 Paper 侧独立拦截并主动踢出在线玩家 |
| 维护锁与迁移保护 | 负责 | 负责 | 负责 |
| 平台不可达时 | 依 `state.properties` 策略回退 | 放行已过代理的连接，保留维护与 UUID 核验 | 依 `fail-closed-before-first-sync` 和本地缓存拦截 |
| AuthMe 账号与密码同步 | 不接触密码哈希 | 负责 | 负责 |
| 校验后端实际 Bukkit UUID | 负责注入 | 不一致时阻断后端 | 不一致时阻断后端 |

## 4. AuthBridge 协议边界

AuthBridge 只按平台事件里显式指定的 `uuidSource` 解析 UUID，不读取或推测 Core 的 `identity.mode`，也不把本地算出的 UUID 反向写回平台：

| `uuidSource` | 必需附加字段 | AuthBridge 处理方式 |
| --- | --- | --- |
| `UUID` | `minecraftUuid` | 校验格式后直接使用（平台当前有效 UUID） |
| `OFFLINE` | 无 | 按事件 `username` 用离线算法计算 |
| `ONLINE` | 无 | 仅请求 Mojang 官方档案接口并核对名称，失败即拒绝事件，绝不回退离线 UUID |

常规 `POST /api/internal/bridge/ack` 只确认事件游标，不附带 UUID 回写。完整接口字段见 [同步协议](../03-reference/03-auth-bridge-protocol.md)。

## 5. UUID 迁移规范

当玩家身份需要在 `SERVER_UUID` 与 `CUSTOM_UUID` 之间双向迁移时，必须使用冻结映射控制任务，单纯修改 `identity.mode` 不会迁移数据库里的历史 UUID：

1. **准备**：停赛并禁止相关玩家登录，备份 Core、AuthMe 和身份平台数据库，核对 `name -> fromUuid -> toUuid` 清单。
2. **冻结**：身份平台创建 `IDENTITY_MODE_MIGRATION` 任务，冻结所有 `fromUuid` 和 `toUuid` 映射。
3. **执行**：确认各服 0 人在线后，AuthBridge 通过 `PlayerIdentityMigrationEvent` 将冻结映射交给 Core 在事务内完成数据库迁移，再同步更新 AuthMe 和本地状态。
4. **校验与提交**：确认所有目标 UUID 无重复、外键完整且无旧 UUID 残留后，各写端提交完成；全部写端成功后身份平台再切换模式。任何一步失败保持维护状态并按原映射重试或按备份回滚。

## 6. 上线与验收要点

1. 先用单个测试账号贯通核对：档案接口 UUID、AuthProxy 注入 UUID、Paper `Player#getUniqueId()`、Core 队员表 UUID 和 AuthMe 资料完全一致。
2. 逐项验收：`OFFLINE` 与 `PROFILE_UUID` 离线加队、档案接口 404/故障拒签、同名异 UUID 冲突拦截、Mojang 皮肤透传不改登录 UUID、AuthProxy 断网回退与 4xx 拒签、维护锁拦截以及冻结迁移回滚。
