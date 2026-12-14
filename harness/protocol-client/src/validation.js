function list(value) {
  return String(value || '').split(',').map(item => item.trim().toUpperCase()).filter(Boolean);
}

function mergePhaseMaps(players, field) {
  const merged = {};
  for (const player of players || []) {
    for (const [action, phases] of Object.entries(player[field] || {})) {
      const target = merged[action] || (merged[action] = {});
      for (const [phase, count] of Object.entries(phases || {}))
        target[phase] = (target[phase] || 0) + Number(count || 0);
    }
  }
  return merged;
}

// Single-process runs and sharded runs both derive evidence from the same player records.
function collectEvidence(players) {
  const summary = {
    phaseTransitions: [], scoreHistory: [], reconnectHistory: [],
    mechanismPackets: {}, actionTypes: {}, serverEvidence: {}, scoreObjectives: {},
    observations: { entitySpawns: 0, entityDestroys: 0, blockChanges: 0, scoreboardObjectives: 0, teamPackets: 0 },
    evidence: { blocks: [], items: [], windows: [], entities: [], messages: [] },
  };
  for (const player of players) {
    for (const key of ['phaseTransitions', 'scoreHistory', 'reconnectHistory'])
      for (const item of player[key] || []) summary[key].push({ ...item, player: player.name });
    for (const key of ['mechanismPackets', 'actionTypes', 'serverEvidence', 'observations'])
      for (const [name, count] of Object.entries(player[key] || {}))
        summary[key][name] = (summary[key][name] || 0) + Number(count || 0);
    for (const [objective, value] of Object.entries(player.scoreObjectives || {}))
      summary.scoreObjectives[objective] = value;
    for (const [key, samples] of Object.entries(summary.evidence))
      samples.push(...(player.evidence?.[key] || []).slice(0, 64 - samples.length));
  }
  for (const key of ['mechanismPhases', 'actionPhases', 'serverEvidencePhases'])
    summary[key] = mergePhaseMaps(players, key);
  return summary;
}

function validateReport(report, settings = {}) {
  const expectedPhases = list(settings.expectedPhases);
  const matrix = report.matrix || null;
  const progressRequired = expectedPhases.includes('PROGRESS');
  const expectedMechanisms = String(settings.expectedMechanisms || (progressRequired && matrix ? matrix.mechanism : ''))
    .split(',').map(item => item.trim()).filter(Boolean);
  const expectedActions = String(settings.expectedActions || (progressRequired && matrix ? (matrix.signatureActions || matrix.actions).join(',') : ''))
    .split(',').map(item => item.trim()).filter(Boolean);
  const expectedObjective = settings.expectedScoreObjective || null;
  const expectedServerEvidence = String(settings.expectedServerEvidence || '')
    .split(',').map(item => item.trim().toLowerCase()).filter(Boolean);
  const expectedReconnectPhases = list(settings.expectedReconnectPhases);
  const scoreRequired = expectedPhases.includes('END') && matrix;
  const expectedScorePackets = settings.expectedScorePackets == null
    ? (scoreRequired ? 1 : null)
    : Number(settings.expectedScorePackets);
  const phaseSet = new Set((report.players || []).flatMap(player => [
    player.phase || 'WAITING', ...(player.phaseTransitions || []).flatMap(transition => [transition.from, transition.to]),
  ]));
  const positiveKeys = counters => Object.keys(counters || {}).filter(key => counters[key] > 0);
  const mechanisms = positiveKeys(report.mechanismPackets);
  const actions = positiveKeys(report.actionTypes);
  const serverEvidence = positiveKeys(report.serverEvidence);
  const serverEvidencePhases = report.serverEvidencePhases || mergePhaseMaps(report.players, 'serverEvidencePhases');
  const mechanismPhases = report.mechanismPhases || mergePhaseMaps(report.players, 'mechanismPhases');
  const actionPhases = report.actionPhases || mergePhaseMaps(report.players, 'actionPhases');
  const errors = [];
  for (const phase of expectedPhases) if (!phaseSet.has(phase)) errors.push(`missing phase ${phase}`);
  const requireEvidence = (kind, expected, observed, phases) => {
    for (const key of expected) {
      if (!observed.includes(key)) errors.push(`missing ${kind} ${key}`);
      else if (progressRequired && !(phases[key]?.PROGRESS > 0))
        errors.push(`missing ${kind} ${key} in phase PROGRESS`);
    }
  };
  requireEvidence('mechanism', expectedMechanisms, mechanisms, mechanismPhases);
  requireEvidence('action', expectedActions, actions, actionPhases);
  requireEvidence('server evidence', expectedServerEvidence, serverEvidence, serverEvidencePhases);
  if (settings.expectedReconnects != null) {
    const expected = Number(settings.expectedReconnects);
    if (Number(report.reconnects || 0) < expected) errors.push(`expected at least ${expected} reconnect(s)`);
  }
  if (expectedReconnectPhases.length) {
    const reconnects = (report.players || []).flatMap(player => player.reconnectHistory || []);
    for (const phase of expectedReconnectPhases) {
      const matches = reconnects.filter(reconnect => reconnect.phase === phase);
      if (!matches.length) {
        errors.push(`missing reconnect at phase ${phase}`);
        continue;
      }
      if (matches.some(match => match.identityPreserved !== true)) errors.push(`reconnect changed identity at phase ${phase}`);
      if (matches.some(match => !match.worldReadyAfter)) errors.push(`reconnect did not restore world at phase ${phase}`);
    }
  }
  if (expectedScorePackets != null && Number(report.scorePackets || 0) < expectedScorePackets)
    errors.push(`expected at least ${expectedScorePackets} scoreboard packet(s)`);
  if (scoreRequired && !(report.scoreHistory || []).some(score => score.phase === 'END'))
    errors.push('missing scoreboard evidence in phase END');
  if (expectedObjective && !(report.scoreHistory || []).some(score => score.objective === expectedObjective))
    errors.push(`missing scoreboard objective ${expectedObjective}`);
  return {
    expectedPhases,
    expectedMechanisms,
    expectedActions,
    expectedReconnects: settings.expectedReconnects == null ? null : Number(settings.expectedReconnects),
    expectedReconnectPhases,
    expectedScoreObjective: expectedObjective,
    expectedScorePackets,
    observedPhases: [...phaseSet],
    observedMechanisms: mechanisms,
    observedActions: actions,
    observedMechanismPhases: mechanismPhases,
    observedActionPhases: actionPhases,
    expectedServerEvidence,
    observedServerEvidence: serverEvidence,
    observedServerEvidencePhases: serverEvidencePhases,
    scorePackets: Number(report.scorePackets || 0),
    errors,
    passed: errors.length === 0,
  };
}

module.exports = { collectEvidence, list, validateReport };
