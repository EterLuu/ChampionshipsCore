const { Vec3 } = require('vec3');

// Visit the perimeter only. A complete pass covers (2r + 1)^2 columns.
function* columns(center, radius) {
  yield center;
  for (let r = 1; r <= radius; r++) {
    for (let d = -r; d < r; d++) {
      yield center.offset(d, 0, -r);
      yield center.offset(r, 0, d);
      yield center.offset(-d, 0, r);
      yield center.offset(-r, 0, -d);
    }
  }
}

function nearbyBlock(ctx, name, radius, low, high) {
  const world = ctx.client, feet = world.player.pos;
  const center = new Vec3(Math.floor(feet.x), Math.floor(feet.y), Math.floor(feet.z));
  const scans = ctx.memory.blockScans ??= {};
  let scan = scans[name];
  const within = (p, range) => Math.max(Math.abs(p.x - center.x), Math.abs(p.z - center.z)) <= range
    && p.y >= center.y + low && p.y <= center.y + high;
  let budget = 384;
  if (scan?.found && scan.world === world.worldName && scan.serial === ctx.teleportSerial && within(scan.found, radius)) {
    budget--;
    if (world.getBlock(scan.found)?.name === name) return scan.found;
  }
  // Keep the origin fixed as the player walks. Restart after a teleport or a large move.
  if (!scan || scan.found || scan.world !== world.worldName || scan.serial !== ctx.teleportSerial
      || !within(scan.center, radius / 2)) {
    scan = scans[name] = { center, world: world.worldName, serial: ctx.teleportSerial,
      columns: columns(center, radius) };
  }
  const height = high - low + 1;
  while (budget >= height) {
    budget -= height;
    const { value: column, done } = scan.columns.next();
    if (done) {
      delete scans[name];
      break;
    }
    for (let dy = low; dy <= high; dy++) {
      const pos = column.offset(0, dy, 0);
      if (within(pos, radius) && world.getBlock(pos)?.name === name) {
        scan.found = pos;
        return pos;
      }
    }
  }
  return null;
}

module.exports = { nearbyBlock, columns };
