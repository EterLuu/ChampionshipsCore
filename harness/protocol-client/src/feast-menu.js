const fs = require('node:fs');

// Labels reach the client as styled spans, so whitespace is not significant.
const plain = text => String(text ?? '').replace(/\s+/g, '');

// Guests only announce a dish by its display name. Read the names and accepted
// items from the Core order files (map.yml, order-pool.yml); points stay with Core.
function parseMenu(text, dishes = {}) {
  let entry = null, listing = false;
  for (const line of text.split(/\r?\n/)) {
    const answer = listing && line.match(/^\s*- ([A-Z][A-Z0-9_]*)\s*$/);
    if (answer) { add(entry, answer[1]); continue; }
    listing = false;
    const field = line.match(/^\s+(name|material|answers):\s*(.*?)\s*$/);
    if (!field) continue;
    const [, key, value] = field;
    if (key === 'name') entry = plain(value.replace(/^(["'])(.*)\1$/, '$2'));
    else if (key === 'material' && entry) add(entry, value);
    else if (key === 'answers' && entry) listing = true;
  }
  return dishes;

  function add(name, material) {
    const answers = Object.hasOwn(dishes, name) ? dishes[name] : dishes[name] = [];
    const item = material.toLowerCase();
    if (!answers.includes(item)) answers.push(item);
  }
}

function loadFeast(files, practice = []) {
  const dishes = {};
  for (const file of files) parseMenu(fs.readFileSync(file, 'utf8'), dishes);
  if (!Object.keys(dishes).length) throw new Error('CC_TEST_FEAST_MENU contains no orders');
  return { dishes, practice };
}

module.exports = { loadFeast, parseMenu, plain };
