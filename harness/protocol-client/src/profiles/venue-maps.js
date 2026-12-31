const fs = require('node:fs');
const { parse } = require('yaml');

const point = p => ['x', 'y', 'z'].every(k => Number.isFinite(p?.[k]));
const box = b => point(b?.min) && point(b?.max) && ['x', 'y', 'z'].every(k => b.min[k] <= b.max[k]);

// Load once per worker. Only the operator-selected revision is visible to the bot.
function loadRobotMap(file) {
  if (!file) return null;
  const map = parse(fs.readFileSync(file, 'utf8'), { maxAliasCount: 0 });
  const list = (xs, n, test) => Array.isArray(xs) && xs.length === n && xs.every(test);
  const { entry, warehouse, slider, joint, park, sprint } = map?.course ?? {};
  const step = map?.replication?.step;
  if (!box(map?.bounds) || !point(step) || !(step.x || step.y || step.z)
      || !list(entry?.tracks, 4, t => point(t?.['finish-spawn']))
      || !box(warehouse?.area) || !list(warehouse['partitions-x'], 2, Number.isFinite)
      || !list(warehouse.chests, 2, point) || !list(warehouse.barrels, 4, point)
      || !list(warehouse.racks, 8, point) || !box(slider?.area)
      || !box(joint?.yard) || !box(joint.entrance) || !box(joint.exit)
      || !['gray-load', 'white-load', 'button', 'status'].every(k => point(joint[k]))
      || !box(park?.area) || !box(park.exit)
      || !list(park.spawns, 4, p => point(p) && ['x', 'y', 'z'].every(k => p[k] >= park.area.min[k] && p[k] < park.area.max[k] + 1))
      || new Set(park.spawns.map(p => [p.x, p.y, p.z].join())).size !== 4
      || joint.exit.max.z + 1 !== park.area.min.z || park.area.max.z + 1 !== park.exit.min.z
      || park.exit.min.z !== park.exit.max.z || park.exit.min.x < park.area.min.x || park.exit.max.x > park.area.max.x
      || !box(sprint?.area) || !Number.isFinite(sprint['finish-z']) || park.exit.max.z + 1 !== sprint.area.min.z)
    throw Error('CC_ROBOT_MAP requires a complete IAmNotARobot map.yml');
  return map;
}

function loadConquestMap(file) {
  if (!file) return null;
  const map = parse(fs.readFileSync(file, 'utf8'), { maxAliasCount: 0 });
  const works = map?.works;
  if (!box(map?.bounds) || !Number.isFinite(works?.['water-y'])
      || ![works.bridges, works.gangways].every(xs => Array.isArray(xs) && xs.length && xs.every(box))
      || !Array.isArray(map.objectives) || !map.objectives.length || !map.objectives.every(point))
    throw Error('CC_CONQUEST_MAP requires a complete FrostbiteConquest map.yml');
  return map;
}

module.exports = {
  loadRobotMap, loadConquestMap,
  robot: loadRobotMap(process.env.CC_ROBOT_MAP),
  conquest: loadConquestMap(process.env.CC_CONQUEST_MAP),
};
