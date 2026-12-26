const test = require('node:test');
const assert = require('node:assert/strict');
const { configFromEnv } = require('../competition/fleet-supervisor');
const { BotRuntimeApiClient, signRequest } = require('../competition/runtime-api');
const { runPreflight } = require('../competition/preflight');
const { requestJson, testWebCredentials } = require('../web-bots');

const primary = 'é'.repeat(16);

test('one Bot secret signs both runtime and test requests without configured IDs', async () => {
  const env = { CC_BOT_HMAC_SECRET: primary, CC_BOT_WEB_ALLOW_INSECURE_HTTP: 'true' };
  const runtime = configFromEnv(env);
  assert.equal(runtime.webBaseUrl, 'http://cc-web:3000');
  const sent = [];
  const fetch = async (url, { method, headers, body }) => {
    const path = new URL(url).pathname;
    assert.equal(headers['x-cc-key-id'], 'cc-bot');
    assert.equal(headers['x-cc-signature'], signRequest(method, path, body || '', primary,
      headers['x-cc-timestamp'], headers['x-cc-request-id']));
    sent.push(path);
    return { ok: true, json: async () => ({}) };
  };
  const client = new BotRuntimeApiClient(runtime, fetch);
  assert.equal(JSON.stringify(client).includes(primary), false);
  await client.request('GET', '/api/internal/bot-runtime/manifest');
  await requestJson({
    ...testWebCredentials(env), webBaseUrl: 'https://web.example.test', webRequestTimeoutMs: 1000,
  }, '/api/internal/test/bots/provision', { bots: [] }, fetch);
  assert.deepEqual(sent, ['/api/internal/bot-runtime/manifest', '/api/internal/test/bots/provision']);
});

test('offline signing derives a separate hexadecimal key from the CORE domain', () => {
  const { deriveLeaseSecret } = require('../lease-token');
  const expected = require('node:crypto').createHmac('sha256', primary)
    .update('cc-test-lease-v1', 'utf8').digest('hex');
  assert.equal(deriveLeaseSecret(primary), expected);
  const previous = process.env.CC_CORE_HMAC_SECRET;
  try {
    process.env.CC_CORE_HMAC_SECRET = primary;
    const settings = require('../cli').config();
    assert.equal(settings.leaseServerId, 'cc-core');
    assert.equal(settings.leaseSecret, expected);
  } finally {
    if (previous === undefined) delete process.env.CC_CORE_HMAC_SECRET;
    else process.env.CC_CORE_HMAC_SECRET = previous;
  }
  assert.throws(() => deriveLeaseSecret('é'.repeat(15)), /CC_CORE_HMAC_SECRET/);
});

test('preflight checks endpoint and UTF-8 byte length without requiring a key ID', async () => {
  for (const [env, status] of [
    [{ CC_BOT_HMAC_SECRET: primary }, 'pass'],
    [{}, 'fail'],
    [{ CC_BOT_HMAC_SECRET: 'é'.repeat(15) }, 'fail'],
    [{ CC_BOT_HMAC_SECRET: primary, CC_BOT_WEB_BASE_URL: 'invalid' }, 'fail'],
  ]) {
    const report = await runPreflight({ env, requireRuntimeConfig: true });
    assert.equal(report.checks.find(c => c.name === 'runtime-api-config').status, status);
    assert.equal(JSON.stringify(report).includes(primary), false);
  }
});
