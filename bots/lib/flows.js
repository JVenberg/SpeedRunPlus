// Steps the suites share: start a run, finish it, wait for the lobby or a dimension.
const world = require('./world');
const { rcon, sleep } = require('./server');

/** Says the start command and waits for the GO title. Returns the chat seen meanwhile. */
async function start(bot, command = '/srp start', ms = 180000) {
  const from = bot.mark();
  const titles = bot.titles.length;
  bot.say(command);
  const go = await bot.waitTitle(/^GO!/, ms, titles);
  if (!go) throw new Error(`${bot.name}: no GO after ${command}; chat: ${bot.since(from).join(' | ')}`);
  await sleep(1000);
  return bot.since(from);
}

/** Waits for the countdown to begin, for tests that act during it. */
async function startUntilCountdown(bot, command = '/srp start', ms = 180000) {
  const titles = bot.titles.length;
  bot.say(command);
  const counting = await bot.waitTitle(/^Starting in \d+/, ms, titles);
  if (!counting) throw new Error(`${bot.name}: no countdown after ${command}`);
}

/** Steps the player into an end portal in their run's End, which finishes the run. */
async function finish(name, owner = name) {
  const end = world.runWorld('end', world.offlineUuid(owner));
  if (!end) throw new Error(`no End world for ${owner}`);
  rcon(`mvtp ${name} ${end}`);
  // A first End visit stalls the server while it scans for the dragon fight
  if (!await waitDimension(name, new RegExp(`^${end}$`), 60000)) throw new Error(`${name} never reached ${end}`);
  await sleep(3000);
  rcon(`execute as ${name} at ${name} run setblock ~ ~ ~ minecraft:end_portal`);
  await sleep(1500);
}

const inLobby = name => world.dimension(name) === 'overworld';

async function waitLobby(name, ms = 30000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (inLobby(name)) return true;
    await sleep(500);
  }
  return false;
}

async function waitDimension(name, pattern, ms = 120000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const dimension = world.dimension(name);
    if (pattern.test(dimension)) return dimension;
    await sleep(1000);
  }
  return null;
}

const drillStarted = state => state.practice && state.practice.timer && state.practice.timer.started;

/** Steps until the drill timer runs; walks last, since a low ceiling can block jumps. */
async function startDrill(bot) {
  for (const [control, ms] of [['jump', 600], ['jump', 600], ['forward', 150]]) {
    bot.raw.setControlState(control, true);
    await sleep(ms);
    bot.raw.setControlState(control, false);
    await sleep(1000);
    if (await bot.state(drillStarted, 3000)) return true;
  }
  return false;
}

module.exports = { start, startUntilCountdown, finish, inLobby, waitLobby, waitDimension, startDrill };
