const test = require('node:test');
const assert = require('node:assert/strict');
const { createDeserializer } = require('@wp2508/minecraft-protocol');
const { customPackets } = require('../protocol-26-3');

test('26.3 advancement icons consume exactly four optional pot decorations', () => {
  const decoder = createDeserializer({ version: '26.3', state: 'play', customPackets });
  // Decorated pot with a left and a front sherd, followed by the advancement frame.
  const icon = Buffer.from('88030101004c0001c90c0100000001c50c01000001', 'hex');
  const { size, value } = decoder.proto.readCtx.ItemStackTemplate(icon, 0);
  assert.equal(size, icon.length - 1);
  const { back, left, right, front } = value.components[0].data;
  assert.equal(back, undefined);
  assert.equal(right, undefined);
  assert.equal(left.itemId, 1609);
  assert.equal(front.itemId, 1605);
});
