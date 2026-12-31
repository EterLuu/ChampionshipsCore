# Connect a website account to Minecraft

If players register on a website such as cc-web, AuthProxy checks their account at the proxy and forwards the registered UUID. On Paper, AuthBridge matches that UUID to the player, syncs accounts and passwords to AuthMe, and locks access during maintenance. AuthMe then handles password login. Players see a message at the step that fails.

A standalone server can skip this integration. The website must implement the [identity protocol](../03-reference/03-auth-bridge-protocol.md).

## Install the plugins

Use Java for the build and both servers. Install ChampionshipsCore, PacketEvents, and AuthMe on Paper. AuthProxy runs on BungeeCord and does not support Velocity. Both servers need access to the identity platform and the same random AUTH secret of at least 32 UTF-8 bytes.

From the repository root, run this command.

```sh
mvn -B -ntp -pl auth/auth-bridge,auth/auth-proxy -am clean package
```

1. Copy the plugin from `auth/auth-bridge/target/` to the Paper `plugins/` directory. Copy the one from `auth/auth-proxy/target/` to the BungeeCord `plugins/` directory.
2. Start each server once to create `ChampionshipsAuthBridge/config.yml` and `ChampionshipsAuthProxy/config.yml`. Stop both servers. The placeholder secrets cannot authenticate requests. If AuthProxy cannot start, it shuts down the proxy.
3. Configure the platform URL, AUTH secret, and player messages on each server.
4. Start both servers. Complete the [identity tests](#test-player-identity) before you admit players.

For [updates](../../README.md#plugin-updates), stage AuthBridge in Paper's `plugins/update/`. Replace the matching AuthProxy file in the stopped proxy's `plugins/`.

## Connect to the platform

Keep the generated header in each file. Set the following fields on both servers. Use a URL that each server can reach.

```yaml
api:
  base-url: https://identity.example.com
  hmac-secret: ""  # Supply the platform's AUTH secret here.
  allow-insecure-private-http: false
  poll-seconds: 10
  long-poll-seconds: 20
  connect-timeout-seconds: 5
  request-timeout-seconds: 10
```

Use HTTPS. Only on a trusted private network, set `allow-insecure-private-http` to `true` if a remote endpoint requires plain HTTP. The plugins identify themselves as `auth-proxy` and `auth-bridge`.

After the initial sync, the platform returns each new event as soon as it arrives. Set the reverse proxy read timeout above `long-poll-seconds`. The default wait is 20 seconds and the maximum is 25. To poll at the fixed `poll-seconds` interval, set `long-poll-seconds` to zero.

Replace the example contact details in `messages.unbound`, `messages.banned`, `messages.revoked`, `messages.maintenance`, and `messages.unavailable`. AuthBridge also uses `messages.uuid-mismatch` and `messages.username-updated`. Set the ban reason, expiry format, and time zone under [ban-presentation](../03-operations/01-configuration-reference.md#companion-plugins).

## Control admission

Set `access.admission-owner` in AuthBridge. In the default `PROXY` mode, AuthProxy rejects unbound, revoked, and banned accounts. In `BRIDGE` mode, Paper handles these decisions itself. In both modes AuthBridge syncs AuthMe, enforces maintenance locks, and compares UUIDs. Only `BRIDGE` uses `access.fail-closed-before-first-sync`. By default it rejects logins until the first full sync finishes.

The platform supplies bot identities and allowed networks. If it omits that information, accounts that match `bot.username-prefix` can connect only from `bot.allowed-cidrs`. The default empty list blocks every matching account. A prefix grants no privileges.

If the platform goes offline, `offline-cache.enabled` lets AuthProxy use previously synced accounts for up to `offline-cache.max-stale-hours`. Zero disables the age limit. Unknown players, invalid signatures, and malformed platform responses never qualify for fallback.

If a container can change IP addresses, list its BungeeCord `servers` name here so that AuthProxy resolves the hostname on each connection.

```yaml
backend-routing:
  resolve-on-connect: [cc, bingo]
```

Replace the sample names. Restart the proxy after any list or address change. A reload cannot apply it. The JVM can cache the old address briefly. Ports, admission rules, and identity checks stay the same. Core and Worker need no changes.

## Test player identity

If the UUID changes along the login path, a player can join successfully but receive another identity's team or results.

1. Set Core's `identity.mode` to `OFFLINE` for a standalone offline server or `PROFILE_UUID` for authenticated or shared profiles. A backend with `online-mode=false` behind a proxy can still use profile UUIDs.
2. For proxy forwarding or authlib-injector, follow one test account through every hop. Compare the UUID in the platform profile, AuthProxy result, Paper `Player#getUniqueId()`, Core team record, and AuthMe profile.
3. Test unbound, revoked, banned, and maintenance-locked accounts. Test a platform outage and an incorrect secret. Reconnect after login and during a match.

If existing players need new UUIDs, follow the [migration procedure](../04-development/04-player-uuid-contract.md#uuid-migration). A configuration change alone leaves scores and teams under the old IDs.

Keep AuthProxy's `state.properties` and AuthBridge's `state.yml` through upgrades. Both store local account state and sync progress. The proxy also stores bans. Deleting the files loses progress and removes offline protection.

## Competition and test bots

Both use `CC_BOT_HMAC_SECRET`. Each login and reconnect requires a valid account, source network, and UUID. For competition, a cc-web administrator approves an all-bot team. The [supervisor](../../harness/protocol-client/README.md#competition-supervisor) signs the team in and out. After the event, make sure that its temporary credentials no longer work.

For tests, cc-web supplies dedicated accounts. Put the separate [CORE secret](../03-operations/01-configuration-reference.md#signing-keys) in Core and enable tests only in the test environment.

```yaml
leaderboard-sync:
  base-url: https://identity.example.com
  hmac-secret: ""  # Supply the CORE secret here.
test:
  enabled: true
```

Run `/cc game test lease web`. Core obtains signed leases and current UUIDs. Clients cannot choose their own UUIDs. Core and Worker both default to `test.enabled: false`. [Automated match scheduling](../06-unattended-testing/01-game-test-research.md) also needs an RCON password. Login and idle tests can run without it.

Update Core and AuthBridge together from one build. They share the login confirmation interface. In isolation, reconnect a bot with an existing seat. It must enter Core, receive server confirmation from AuthMe, then transfer to Worker. Sending a login command alone cannot trigger transfer. Disconnects, expired waits, revoked leases, and callbacks from older connections must cancel or skip transfer. This wait applies only to test bots. See the [Bingo regression tests](../05-validation/07-bingo-regression.md).

## Forwarding tickets

Block direct public access to Paper and Folia at the firewall. A client that bypasses the proxy can otherwise impersonate a player. AuthProxy strips client ticket markers even when issuance is off. With `forwarding-ticket.enabled` on, it issues a single-use ticket for each backend connection. The ticket binds the UUID, username, client IP, and bot flag.

| Backend `forwarding-ticket.mode` | No ticket | Ticket present |
| --- | --- | --- |
| `DISABLED` (default) | Accept | Ignore |
| `OPTIONAL` | Accept | Require a valid ticket |
| `REQUIRED` | Reject | Require a valid ticket |

AuthProxy and AuthBridge use `api.hmac-secret`. Put the same AUTH secret in Worker's `forwarding-ticket.hmac-secret`. In `REQUIRED` mode, an empty or short secret blocks all logins. Synchronize the clocks. The default `forwarding-ticket.ttl-seconds` is 60. The issue time can lead the backend clock by at most 30 seconds. The backend forgets used tickets on restart.

Roll out tickets separately from plugin updates. Before each restart, [make sure all three servers are empty](../03-operations/01-deployment-and-migration.md#rolling-upgrade).

1. Set both backends to `OPTIONAL` and restart them.
2. Enable issuance in AuthProxy and restart the proxy.
3. In isolation, test first login, transfers to Bingo and MineHunt, return to Core, and reconnection.
4. Once both backends accept valid tickets, set them to `REQUIRED` and restart them.
