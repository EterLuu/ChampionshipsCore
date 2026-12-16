// Compile via the Maven reactor first. Package only the test observer and its nested classes.
const { readdirSync } = require('node:fs');
const { execFileSync } = require('node:child_process');
const path = require('node:path');
const classes = path.resolve(__dirname, '../../../core/core-plugin/target/test-classes');
const pkg = 'ink/ziip/championshipscore/integration';
const files = readdirSync(path.join(classes,pkg)).filter(f => /^SuiteObserver(?:\$[\w$]+)?\.class$/.test(f));
if (!files.includes('SuiteObserver.class')) throw Error('Run mvn -pl core/core-plugin -am test-compile first');
const output = path.resolve(process.argv[2] || 'SuiteObserver.jar');
execFileSync('jar', ['--create', '--file', output, '-C', path.join(__dirname, '../observer'), 'plugin.yml',
  ...files.flatMap(f => ['-C', classes, pkg + '/' + f])]);
console.log(output);
