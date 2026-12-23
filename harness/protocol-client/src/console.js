const fs = require('node:fs');
const { packetText } = require('./phase');

// Lets an operator speak through a connected Bot while a run is in progress.
// Each new line of the file is "<bot name> <command without slash>". The server
// decides what that Bot may do. Replies and kitchen events go to "<file>.log".
function attachConsole(states, file, timers = globalThis) {
  let offset = 0, rest = '';
  const seen = new Map(), clients = new WeakSet();
  const log = (name, text) => fs.appendFileSync(file + '.log', `${new Date().toISOString()} ${name} ${text}\n`, { mode: 0o600 });
  const poll = () => {
    for (const state of states) {
      if (state.client && !clients.has(state.client)) {
        clients.add(state.client);
        for (const packet of ['system_chat', 'set_title_text'])
          state.client.on(packet, value => { const text = packetText(value.content ?? value.text ?? value); if (text) log(state.name, '< ' + text); });
        state.client.on('end', reason => log(state.name, '! disconnected ' + (reason ?? '')));
      }
      const events = state.feastLog ?? [];
      for (const event of events.slice(seen.get(state) ?? 0)) log(state.name, '* ' + JSON.stringify(event));
      seen.set(state, events.length);
    }
    if (!fs.existsSync(file)) return;
    const text = fs.readFileSync(file, 'utf8');
    rest += text.slice(offset);
    offset = text.length;
    const lines = rest.split('\n');
    rest = lines.pop();
    for (const line of lines) {
      const [, name, command] = line.trim().match(/^(\S+)\s+\/?(.+)$/) ?? [];
      if (!name) continue;
      const state = states.find(state => state.name === name);
      if (!state?.active || state.client?.state !== 'play') { log(name, '! not in game: ' + command); continue; }
      state.client.write('chat_command', { command });
      log(name, '> /' + command);
    }
  };
  const timer = timers.setInterval(poll, 250);
  return () => { poll(); timers.clearInterval(timer); };
}

module.exports = { attachConsole };
