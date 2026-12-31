const assert = require('node:assert/strict');
const test = require('node:test');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { loadRobotMap, loadConquestMap } = require('../profiles/venue-maps');

test('venues are optional for other games, with no production fallback', () => {
  assert.equal(loadRobotMap(), null);
  assert.equal(loadConquestMap(), null);
});

test('the robot reader rejects empty templates and coincident lanes', t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'venue-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'map.yml');
  fs.writeFileSync(file, 'bounds: null\n');
  assert.throws(() => loadRobotMap(file), /CC_ROBOT_MAP/);
  const fixture = loadRobotMap(require.resolve('./support/robot-fixture.yml'));
  fixture.replication.step.x = 0;
  fs.writeFileSync(file, JSON.stringify(fixture));
  assert.throws(() => loadRobotMap(file), /CC_ROBOT_MAP/);
});

test('only the external conquest revision determines patrol points and engineering works', t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'venue-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'map.yml');
  const point = { x: 7, y: 20, z: -3 };
  const span = { min: point, max: point };
  const map = { bounds: span, objectives: [point], works: { 'water-y': 19, bridges: [span], gangways: [span] } };
  fs.writeFileSync(file, JSON.stringify(map));
  assert.deepEqual(loadConquestMap(file), map);
  assert.throws(() => loadRobotMap(file), /CC_ROBOT_MAP/);
  delete map.works.gangways;
  fs.writeFileSync(file, JSON.stringify(map));
  assert.throws(() => loadConquestMap(file), /CC_CONQUEST_MAP/);
});

test('the park joins the plaza and sprint with four recovery points in bounds', t => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'park-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'map.yml');
  for (const change of [
    c => delete c.park, c => c.park.area.min.z++, c => c.park.exit.max.z++,
    c => c.park.spawns.pop(), c => c.park.spawns[0] = c.park.spawns[1],
    c => c.park.spawns[0].z = c.park.exit.min.z, c => c.sprint.area.min.z++,
  ]) {
    const fixture = loadRobotMap(require.resolve('./support/robot-fixture.yml'));
    change(fixture.course);
    fs.writeFileSync(file, JSON.stringify(fixture));
    assert.throws(() => loadRobotMap(file), /CC_ROBOT_MAP/);
  }
});
