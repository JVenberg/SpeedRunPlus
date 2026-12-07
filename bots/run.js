#!/usr/bin/env node
// End-to-end bot suites against a fresh Paper server running target/srp-local.jar.
// Usage: node bots/run.js [--only a,b] [--update] [--keep] [--reuse]
const fs = require('fs');
const path = require('path');
const server = require('./lib/server');
const { join } = require('./lib/bot');
const { Checks, normalize, scrub } = require('./lib/check');
const world = require('./lib/world');

const ORDER = ['lobby', 'hub', 'solo', 'coop', 'battle', 'practice', 'restart', 'eyes', 'afk'];
// These suites share one restart with short AFK timers and assisted triangulation on
const LATE = new Set(['eyes', 'afk']);
const LATE_CONFIG = { 'use-assisted-triangulation': true, 'timeout-minutes': 1, 'check-interval-seconds': 5 };

function parse(argv) {
  const only = argv.find(arg => arg.startsWith('--only'));
  const value = only && (only.includes('=') ? only.split('=')[1] : argv[argv.indexOf(only) + 1]);
  return {
    only: value ? value.split(',') : ORDER,
    update: argv.includes('--update'),
    keep: argv.includes('--keep'),
    reuse: argv.includes('--reuse'),
  };
}

async function runSuite(name, options) {
  const suite = require(path.join(__dirname, 'suites', `${name}.js`));
  const check = new Checks(name, options.update);
  const bots = [];
  const t = {
    server,
    world,
    check,
    normalize,
    scrub,
    sleep: server.sleep,
    rcon: server.rcon,
    join: async botName => {
      const bot = await join(botName);
      bots.push(bot);
      if (botName === server.OP) {
        server.rcon(`op ${botName}`);
        await server.sleep(1000);
      }
      return bot;
    },
  };
  console.log(`\n== ${name}`);
  const started = Date.now();
  try {
    await suite(t);
  } catch (error) {
    check.ok(false, `suite threw: ${error.message}`, error.stack);
  }
  for (const bot of bots) await bot.quit().catch(() => {});
  console.log(`   ${name}: ${check.passed} passed, ${check.failures.length} failed in ${Math.round((Date.now() - started) / 1000)}s`);
  return check;
}

(async () => {
  const options = parse(process.argv.slice(2));
  if (!options.reuse || !server.running()) {
    console.log(`Starting ${server.NAME} on :${server.PORT}`);
    await server.start();
  }
  const results = [];
  let late = false;
  for (const name of ORDER.filter(suite => options.only.includes(suite))) {
    if (LATE.has(name) && !late) {
      await server.restart(LATE_CONFIG);
      late = true;
    }
    results.push(await runSuite(name, options));
  }
  if (!options.keep) server.stop();
  const passed = results.reduce((sum, result) => sum + result.passed, 0);
  const failures = results.flatMap(result => result.failures);
  console.log(`\n${passed} passed, ${failures.length} failed`);
  failures.forEach(failure => console.log(`  FAIL ${failure}`));
  fs.writeFileSync(path.join(server.DATA, '..', 'last-run.txt'), `${passed} passed, ${failures.length} failed\n${failures.join('\n')}\n`);
  process.exit(failures.length ? 1 : 0);
})();
