process.env.CC_ROBOT_MAP = require.resolve('./support/robot-fixture.yml');
const test = require('node:test');
const assert = require('node:assert/strict');
const { runGameScenario } = require('./support/game-scenario');
const { supportedGameProfiles } = require('../profiles');
const { validateReport } = require('../validation');

for (const game of supportedGameProfiles()) {
  test(`${game}: client reacts to synthetic phases, actions, reconnect and score packets`, () => {
    const report = runGameScenario(game);
    assert.equal(report.loggedIn, true, game);
    assert.equal(report.reconnectObserved, true, game);
    assert.ok(report.actionsBeforeDisconnect > 0, game);
    assert.ok(report.actionsAfterReconnect > 0, game);
    assert.ok(report.writes.some(packet => packet.name === 'window_click'), game);
    assert.equal(report.hud.maxLines, game === 'frosthunter' ? 2 : 1);
    if (game === 'frosthunter') {
      assert.equal(report.mechanismPackets['hunt-shot'], 1);
      assert.equal(report.mechanismPackets['ice-finish'], 1);
      assert.equal(report.virtualMaps.leased, 1);
    }
    assert.equal(report.hud.dual, 1);
    for (const [observed, allowed] of [
      [report.actionPhases, report.matrix.phaseActions],
      [report.mechanismPhases, report.matrix.phaseMechanisms],
    ]) {
      assert.ok(Object.keys(observed).length > 0, game);
      for (const [type, counts] of Object.entries(observed)) {
        for (const phase of Object.keys(counts))
          assert.ok(allowed[phase].includes(type), `${game} emitted undeclared ${type} in ${phase}`);
      }
    }
    const validation = validateReport({
      matrix: report.matrix,
      players: [{ phase: report.phase, phaseTransitions: report.transitions,
        hud: report.hud, virtualMaps: report.virtualMaps }],
      mechanismPackets: report.mechanismPackets,
      mechanismPhases: report.mechanismPhases,
      actionPhases: report.actionPhases,
      serverEvidencePhases: report.serverEvidencePhases,
      actionTypes: report.actionTypes,
      scorePackets: report.scorePackets,
      scoreHistory: report.scoreHistory,
      serverEvidence: report.serverEvidence,
    }, {
      game,
      expectedPhases: 'WAITING,VOTING,PREPARATION,COUNTDOWN,PROGRESS,END',
      expectedServerEvidence: report.matrix.serverEvidence.join(','),
      expectedScoreObjective: 'points',
    });
    assert.equal(validation.passed, true, `${game}: ${validation.errors.join('; ')}`);
  });
}
