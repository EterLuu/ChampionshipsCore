const { Vec3 } = require('vec3');
const { visibleFace } = require('../mining');

const { robot: layout } = require('./venue-maps');
const { bounds, replication } = layout ?? {};
const joint = layout?.course.joint;
const { yard, status, 'gray-load': gray, 'white-load': white } = joint ?? {};
const depth = 6, side = 7;
const stroke = joint ? white.x + depth - gray.x - 1 : 0;

function robotLaneOrigin(pos) {
  if (!layout) return null;
  const { x, y, z } = replication.step;
  const centre = new Vec3(bounds.min.x, bounds.min.y, bounds.min.z).plus(bounds.max).scaled(.5);
  const step = new Vec3(x, y, z);
  return step.scaled(Math.round(pos.minus(centre).dot(step) / step.dot(step)));
}

function inYard(p) {
  return p.x >= yard.min.x && p.x < yard.max.x + 1 && p.z >= joint.entrance.min.z && p.z < joint.exit.min.z;
}

function readyJoint(entities, feet) {
  if (!joint) return null;
  for (const board of entities.values()) {
    if (board.type !== 'text_display' || !/^第\s*[123]\s*\/\s*3\s*轮$/.test(board.text)) continue;
    const origin = new Vec3(Math.round(board.x - status.x), Math.round(board.y - status.y + .325), Math.round(board.z - status.z));
    const p = feet.minus(origin);
    if (inYard(p) && p.y >= yard.min.y && p.y < yard.max.y + 2)
      return { origin, round: board.text };
  }
  return null;
}

// The tool has seven blocks of interaction reach. JointRig also checks the
// distance to the block center before accepting a break at an exposed corner.
function jointFace(world, eye, target) {
  if (eye.distanceSquared(target.offset(.5, .5, .5)) > 7.5 ** 2) return null;
  return visibleFace(world, eye, target, 7);
}

function jointApproach(target, origin) {
  const p = target.minus(origin);
  if (p.x <= gray.x - depth || p.x > gray.x || p.y < gray.y || p.y >= gray.y + side || p.z < gray.z || p.z >= gray.z + side) return null;
  return {
    origin,
    canStand(node) {
      const x = node.x - origin.x, y = node.y - origin.y, z = node.z - origin.z;
      if (!inYard({ x, z }) || x < yard.min.x + 1 || x >= yard.max.x || y < yard.min.y || y >= yard.max.y + 1) return false;
      // Both cabs have stair access from the entrance forecourt.
      if (z >= gray.z && z < gray.z + side && y < gray.y + side)
        return x < gray.x - 21 || x >= white.x + 22 || (x > gray.x - depth && x < white.x + depth);
      return true;
    },
    canMine(terrain, node) {
      return !!jointFace(terrain, new Vec3(node.x, node.y + 1.62, node.z), target);
    },
  };
}

function grayTargets(world, origin, feet, index) {
  const targets = [];
  for (let z = gray.z; z < gray.z + side; z++) for (let y = gray.y; y < gray.y + side; y++) {
    // Work from the open face into each column. Only an overlapping white
    // block at full travel calls for another excavation.
    for (let x = gray.x; x > gray.x - depth; x--) {
      const pos = origin.offset(x, y, z);
      const block = world.getBlock(pos);
      if (block?.name === 'air') continue;
      if (block?.name === 'gray_concrete' && world.getBlock(pos.offset(stroke, 0, 0))?.name === 'white_concrete')
        targets.push(pos);
      break;
    }
  }
  const score = p => p.distanceSquared(feet) + (Math.floor((p.z - origin.z - gray.z) / 2) === index % 4 ? 0 : 64);
  return targets.sort((a, b) => score(a) - score(b));
}

module.exports = { robotLaneOrigin, inYard, stroke, readyJoint, jointFace, jointApproach, grayTargets };
