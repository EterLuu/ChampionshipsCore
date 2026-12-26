const { setTimeout: delay } = require('node:timers/promises');
const crypto = require('node:crypto');

const MANIFEST_PATH = '/api/internal/bot-runtime/manifest';
const CREDENTIALS_PATH = '/api/internal/bot-runtime/credentials';
const OUTBOX_STATUS_PATH = '/api/internal/bot-runtime/outbox-status';
const DEACTIVATE_PATH = '/api/internal/bot-runtime/deactivate';
const HEARTBEAT_PATH = '/api/internal/bot-runtime/heartbeat';

function confirmedDisabled(status, { deploymentId, usernames }) {
  if (!status || (status.deploymentId && status.deploymentId !== deploymentId)) return false;
  if (status.credentialsActive === true || status.disabled === false) return false;
  return status.credentialsActive === false || status.disabled === true
    || (Array.isArray(status.disabled) && !!usernames?.length
      && usernames.every(name => status.disabled.includes(name)));
}

function required(value, name) {
  if (!value) throw new Error(`Missing required configuration: ${name}`);
  return value;
}

function signRequest(method, requestPath, bodyText, secret, timestamp, requestId) {
  const bodyHash = crypto.createHash('sha256').update(bodyText).digest('hex');
  return crypto.createHmac('sha256', secret)
    .update(`${method}\n${requestPath}\n${timestamp}\n${requestId}\n${bodyHash}`)
    .digest('hex');
}

function runtimeWebConfig(env = process.env) {
  return {
    webBaseUrl: env.CC_BOT_WEB_BASE_URL || 'http://cc-web:3000',
    webHmacSecret: env.CC_BOT_HMAC_SECRET,
    allowInsecureWebHttp: env.CC_BOT_WEB_ALLOW_INSECURE_HTTP === 'true',
  };
}

// HMAC-authenticated client for the cc-web Bot runtime API.
// Credentials remain strictly in memory and are never logged or returned in status views.
class BotRuntimeApiClient {
  #hmacSecret;

  constructor(config = {}, fetchImpl = globalThis.fetch) {
    const defaults = runtimeWebConfig();
    this.baseUrl = (config.webBaseUrl || defaults.webBaseUrl).replace(/\/$/, '');
    this.#hmacSecret = required(config.webHmacSecret || defaults.webHmacSecret, 'CC_BOT_HMAC_SECRET');
    if (!this.#hmacSecret.trim() || Buffer.byteLength(this.#hmacSecret, 'utf8') < 32) {
      throw new Error('CC_BOT_HMAC_SECRET must be at least 32 bytes');
    }
    this.allowInsecureHttp = (config.allowInsecureWebHttp ?? defaults.allowInsecureWebHttp) === true;
    if (!/^https:\/\//i.test(this.baseUrl) && !this.allowInsecureHttp) {
      throw new Error('Bot runtime API requires HTTPS or CC_BOT_WEB_ALLOW_INSECURE_HTTP=true');
    }
    this.timeoutMs = Number(config.webRequestTimeoutMs) || 10000;
    this.allowedCidrs = Array.isArray(config.allowedCidrs) && config.allowedCidrs.length
      ? config.allowedCidrs
      : undefined;
    this.fetchImpl = fetchImpl;
  }

  async request(method, requestPath, payload = null, { signal, usernames } = {}) {
    const bodyText = payload == null ? '' : JSON.stringify(payload);
    const timestamp = String(Date.now());
    const requestId = crypto.randomUUID();
    const signature = signRequest(method, requestPath, bodyText, this.#hmacSecret, timestamp, requestId);
    const headers = {
      accept: 'application/json',
      'x-cc-key-id': 'cc-bot',
      'x-cc-timestamp': timestamp,
      'x-cc-request-id': requestId,
      'x-cc-signature': signature,
    };
    if (payload != null) headers['content-type'] = 'application/json';
    const response = await this.fetchImpl(`${this.baseUrl}${requestPath}`, {
      method,
      headers,
      body: payload == null ? undefined : bodyText,
      signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(this.timeoutMs)]) : AbortSignal.timeout(this.timeoutMs),
    });
    if (!response.ok) {
      const err = new Error(`cc-web runtime API ${method} ${requestPath} returned HTTP ${response.status}`);
      err.status = response.status;
      if (requestPath === DEACTIVATE_PATH && response.status === 409) {
        try {
          const status = await response.json();
          if (confirmedDisabled(status, { ...payload, usernames })) return { ok: true, disabled: true };
        } catch {}
      }
      throw err;
    }
    return response.json();
  }

  async fetchManifest() {
    const data = await this.request('GET', MANIFEST_PATH, null);
    const list = Array.isArray(data?.deployments)
      ? data.deployments
      : Array.isArray(data?.squads)
        ? data.squads
        : Array.isArray(data?.teams)
          ? data.teams
          : null;
    if (!data || !list) {
      throw new Error('Invalid bot runtime manifest response');
    }
    const squads = list.map(squad => {
      const eventId = String(squad.championshipId || squad.eventId || data.eventId || 'default');
      const teamId = String(squad.teamId || squad.id);
      const deploymentId = String(squad.deploymentId || `${eventId}:${teamId}`);
      const hasHumanTeams = (squad.hasHumanTeams ?? data.hasHumanTeams) !== false;
      return {
        deploymentId,
        eventId,
        eventName: squad.championshipTitle || squad.eventName || data.eventName || null,
        lifecycleStatus: squad.lifecycleStatus || data.lifecycleStatus || null,
        changedAt: squad.changedAt || data.changedAt || null,
        rosterConfirmed: squad.rosterConfirmed === true,
        rosterFingerprint: squad.rosterFingerprint || null,
        teamId,
        teamSlot: squad.teamSlot ?? null,
        teamName: squad.teamName || squad.name || teamId,
        colorName: squad.colorName || null,
        colorHex: squad.colorHex || null,
        desiredState: squad.desiredState || data.desiredState || 'ONLINE',
        skillTier: String(squad.skillTier || 'COMPETITIVE').toUpperCase(),
        strategyPreset: String(squad.strategyPreset || 'BALANCED').toUpperCase(),
        hasHumanTeams,
        voteAbstain: squad.voteAbstain ?? hasHumanTeams,
        members: (squad.members || squad.bots || []).map((m, i) => ({
          accountId: m.accountId || null,
          username: m.username,
          minecraftUuid: m.minecraftUuid || m.uuid || null,
          slot: m.slot ?? null,
          seat: Number.isInteger(m.seat) ? m.seat : i,
          role: m.role || null,
          skillTier: String(m.skillTier || squad.skillTier || 'COMPETITIVE').toUpperCase(),
          strategyPreset: String(m.strategyPreset || squad.strategyPreset || 'BALANCED').toUpperCase(),
        })),
      };
    });
    const first = squads[0] || null;
    return {
      generatedAt: data.generatedAt || new Date().toISOString(),
      uuidMode: data.uuidMode || null,
      eventId: data.eventId || first?.eventId || null,
      eventName: data.eventName || first?.eventName || null,
      lifecycleStatus: data.lifecycleStatus || first?.lifecycleStatus || null,
      hasHumanTeams: first ? first.hasHumanTeams : data.hasHumanTeams !== false,
      desiredState: data.desiredState || first?.desiredState || 'OFFLINE',
      squads,
    };
  }

  async requestCredentials({ deploymentId, eventId, teamId, usernames, allowedCidrs, runnerId }) {
    const resolvedDeploymentId = deploymentId || `${eventId}:${teamId}`;
    const cidrs = allowedCidrs || this.allowedCidrs;
    const body = {
      deploymentId: resolvedDeploymentId,
      ...(cidrs ? { allowedCidrs: cidrs } : {}),
      ...(runnerId ? { runnerId } : {}),
    };
    const data = await this.request('POST', CREDENTIALS_PATH, body);

    const credentials = {};
    if (data?.credentials && typeof data.credentials === 'object' && !Array.isArray(data.credentials)) {
      for (const [username, entry] of Object.entries(data.credentials)) {
        if (typeof entry?.password === 'string' && entry.password) {
          credentials[username] = {
            password: entry.password,
            minecraftUuid: entry.minecraftUuid || null,
            slot: entry.slot ?? null,
          };
        }
      }
    } else if (Array.isArray(data?.bots) || Array.isArray(data?.credentials)) {
      for (const entry of (data.bots || data.credentials)) {
        if (entry?.username && typeof entry.password === 'string' && entry.password) {
          credentials[entry.username] = {
            password: entry.password,
            minecraftUuid: entry.minecraftUuid || null,
            slot: entry.slot ?? null,
          };
        }
      }
    }

    for (const username of usernames) {
      if (!credentials[username]?.password) {
        throw new Error(`Bot credentials response missing password for ${username}`);
      }
    }

    const outboxCursor = data?.maxOutboxId ?? data?.outboxCursor;
    const pendingOutboxIds = Array.isArray(data?.pendingOutboxIds) ? data.pendingOutboxIds.map(String) : [];
    if (!pendingOutboxIds.length && outboxCursor != null && outboxCursor !== '') {
      pendingOutboxIds.push(String(outboxCursor));
    }
    return {
      deploymentId: data?.deploymentId || resolvedDeploymentId,
      credentials,
      pendingOutboxIds,
      outboxCursor,
      outboxAcknowledged: data?.outboxSynced !== false && (
        data?.outboxSynced === true || data?.outboxAcknowledged === true
        || (data?.outboxAcknowledged !== false && !pendingOutboxIds.length && outboxCursor == null)
      ),
    };
  }

  async waitForOutboxAck({ pendingOutboxIds, outboxCursor, maxOutboxId, signal, timeoutMs = 20000, pollMs = 1500 }) {
    const cursor = maxOutboxId ?? outboxCursor;
    const ids = pendingOutboxIds?.length ? pendingOutboxIds.map(String)
      : cursor != null && cursor !== '' ? [String(cursor)] : [];
    // Never submit an empty batch (the server can acknowledge it vacuously).
    // Missing cursor is a provisioning failure subject to supervisor backoff.
    if (!ids.length) throw new Error('AuthBridge acknowledgement missing outbox cursor');
    const deadline = Date.now() + timeoutMs;
    let remaining = ids;
    while (Date.now() < deadline) {
      const res = await this.request('POST', OUTBOX_STATUS_PATH, { outboxIds: remaining }, { signal });
      if (res?.allAcknowledged === true || res?.acknowledged === true) {
        return { acknowledged: true, mode: 'outbox-ack' };
      }
      if (Array.isArray(res?.pendingIds) && res.pendingIds.length) {
        remaining = res.pendingIds.map(String);
      }
      await delay(Math.min(pollMs, deadline - Date.now()), undefined, { signal });
    }
    throw new Error(`Timed out waiting for AuthBridge outbox acknowledgement (${remaining.join(',')})`);
  }

  async deactivateCredentials({ deploymentId, eventId, teamId, runnerId, usernames }) {
    const resolvedDeploymentId = deploymentId || `${eventId}:${teamId}`;
    const body = runnerId
      ? { deploymentId: resolvedDeploymentId, runnerId }
      : { deploymentId: resolvedDeploymentId };
    try {
      return await this.request('POST', DEACTIVATE_PATH, body, { usernames });
    } catch (err) {
      if (err.status === 404) {
        return { ok: true, skipped: true, status: err.status };
      }
      throw err;
    }
  }

  async sendHeartbeat(payload) {
    return this.request('POST', HEARTBEAT_PATH, payload);
  }
}

module.exports = {
  BotRuntimeApiClient,
  runtimeWebConfig,
  signRequest,
  confirmedDisabled,
  MANIFEST_PATH,
  CREDENTIALS_PATH,
  OUTBOX_STATUS_PATH,
  DEACTIVATE_PATH,
  HEARTBEAT_PATH,
};
