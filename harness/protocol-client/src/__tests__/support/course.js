const { EventEmitter } = require('node:events');
const { Vec3 } = require('vec3');
const { ClientMovement } = require('../../movement');
const { loadGround } = require('./terrain');

const air = { name: 'air', shapes: [] };
const solid = (name = 'stone') => ({ name, shapes: [[0, 0, 0, 1, 1, 1]] });

function runner(getBlock = p => p.y === 63 ? solid() : air) {
  const writes = [], pending = [];
  const ctx = {
    tick: 0, index: 0, step: 1, entityId: 1, phase: 'PROGRESS', memory: {},
    position: { x: 0.5, z: 0.5, y: 64, yaw: 0, pitch: 0 }, hotbar: [], inventory: {}, heldSlot: 0,
    entities: new Map(), nextSequence: () => writes.length, record() {},
    selectHeldSlot(i) { this.heldSlot = i; return true; },
    afterMove(fn) { pending.push(fn); },
    flush() { while (pending.length) pending.shift()(); },
    writes, client: {
      write(name, data) { writes.push({ name, data, tick: ctx.tick }); },
      getBlock, player: { pos: new Vec3(0.5, 64, 0.5), vel: new Vec3(0, 0, 0), onGround: true, control: {} },
      holdSneak() { this.sneaking = true; },
    },
  };
  ctx.origin = { ...ctx.position };
  return ctx;
}

function physics(t, options = {}) {
  const ctx = runner();
  const wire = new EventEmitter();
  wire.write = ctx.client.write;
  const world = ctx.client = new ClientMovement(wire, '26.3', options);
  t.after(() => wire.emit('end'));
  wire.emit('login', { entityId: ctx.entityId });
  loadGround(wire, 8, 8);
  Object.assign(ctx.position, { x: 7.5, z: 8.5, yaw: -90 });
  world.teleport(ctx.position, {});
  world.tick(ctx.position);
  world.tick(ctx.position);
  ctx.origin = { ...ctx.position };
  ctx.navigate = (goal, mode, opts) => world.navigator.heading(world.player, goal, mode, ctx.tick, opts);
  ctx.afterMove = fn => { fn.immediate = true; world.intent.afterMove = fn; };
  ctx.advance = fn => {
    world.beginDecision();
    fn();
    world.tick(ctx.position);
    ctx.tick++;
  };
  return ctx;
}

module.exports = { runner, physics, air, solid };
