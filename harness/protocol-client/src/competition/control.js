const fs = require('node:fs');
const net = require('node:net');

function controlTimeoutMs(drainMs = 15000, requestMs = 10000) {
  // Allow all four waves of a 16-squad wake, including outbox polling.
  return drainMs + 10000 + 4 * (20000 + 3 * requestMs);
}

function checkPidFile(file) {
  if (!file || !fs.existsSync(file)) return;
  const pid = Number(fs.readFileSync(file, 'utf8').trim());
  if (!Number.isSafeInteger(pid) || pid <= 0) throw new Error('Invalid supervisor PID file');
  try { process.kill(pid, 0); }
  catch (err) {
    if (err.code === 'ESRCH') return;
    throw err;
  }
  throw new Error('Supervisor PID is still live');
}

async function removeStaleSocket(file) {
  let old;
  try { old = fs.lstatSync(file); }
  catch (err) {
    if (err.code === 'ENOENT') return;
    throw err;
  }
  if (!old.isSocket()) throw new Error('Control path is not a socket');
  await new Promise((resolve, reject) => {
    const probe = net.createConnection(file);
    probe.setTimeout(1000, () => probe.destroy(new Error('Control socket probe timed out')));
    probe.once('connect', () => {
      probe.destroy();
      reject(new Error('Supervisor control socket is already live'));
    });
    probe.once('error', err => err.code === 'ECONNREFUSED' ? resolve() : reject(err));
  });
  const current = fs.lstatSync(file);
  if (old.dev !== current.dev || old.ino !== current.ino) throw new Error('Control socket changed');
  fs.unlinkSync(file);
}

module.exports = { controlTimeoutMs, checkPidFile, removeStaleSocket };
