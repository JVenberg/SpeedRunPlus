// A throwaway Paper 1.16.1 server in Docker, driven over RCON.
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFileSync } = require('child_process');

const REPO = path.resolve(__dirname, '..', '..');
const NAME = process.env.SRP_BOTS_CONTAINER || 'srp-bots';
const PORT = Number(process.env.SRP_BOTS_PORT || 25596);
const DIR = process.env.SRP_BOTS_DIR || path.join(os.tmpdir(), 'srp-bots');
const JAR = process.env.SRP_JAR || path.join(REPO, 'target', 'srp-local.jar');
const LIBS = process.env.SRP_LIBS || path.join(REPO, 'libs');
let DATA = path.join(DIR, 'data');
const PAPER = 'paper-1.16.1-138.jar';
const OP = 'Admin1';

// Test-friendly values layered over the plugin's default config.yml
const CONFIG = { 'max-request-seconds': 10 };

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const docker = (...args) => execFileSync('docker', args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
const stripColor = text => text.replace(/\x1b\[[0-9;]*m/g, '').replace(/§./g, '');

function rcon(command) {
  try {
    return stripColor(docker('exec', NAME, 'rcon-cli', command)).trim();
  } catch (error) {
    return `(rcon failed: ${error.message.split('\n')[0]})`;
  }
}

function logs() {
  try {
    return execFileSync('docker', ['logs', NAME], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], maxBuffer: 1 << 28 });
  } catch (error) {
    return '';
  }
}

const doneCount = () => (logs().match(/Done \(/g) || []).length;

// Paper 1.16.1 sometimes spins forever in its chunk priority code while loading worlds
const STALL_MS = 120000;

/** Waits for the next "Done"; reports 'up', 'stalled' (no progress) or 'exited'. */
async function waitUp(previousDone) {
  let seen = -1;
  let changed = Date.now();
  while (Date.now() - changed < STALL_MS) {
    const text = logs();
    if ((text.match(/Done \(/g) || []).length > previousDone) return 'up';
    if (!running()) return 'exited';
    // Paper's watchdog keeps printing ERROR thread dumps while the main thread is stuck
    const progress = text.split('\n').filter(line => !line.includes('ERROR]')).length;
    if (progress !== seen) {
      seen = progress;
      changed = Date.now();
    }
    await sleep(1000);
  }
  return 'stalled';
}

function failure(state) {
  const tail = logs().trim().split('\n').slice(-3).join('\n');
  return new Error(`server ${NAME} did not start (${state}):\n${tail}`);
}

function writeConfig(overrides) {
  const target = path.join(DATA, 'plugins', 'SRP', 'config.yml');
  fs.mkdirSync(path.dirname(target), { recursive: true });
  let text = fs.readFileSync(path.join(REPO, 'src', 'main', 'resources', 'config.yml'), 'utf8');
  for (const [key, value] of Object.entries({ ...CONFIG, ...overrides })) {
    const pattern = new RegExp(`^(\\s*${key}:).*$`, 'm');
    if (!pattern.test(text)) throw new Error(`config key ${key} not found`);
    text = text.replace(pattern, `$1 ${value}`);
  }
  fs.writeFileSync(target, text);
}

// Plugin-made worlds start on easy, where blazes and pillagers kill idle bots
function peacefulPack() {
  const pack = path.join(DATA, 'world', 'datapacks', 'srp-bots');
  const write = (relative, text) => {
    fs.mkdirSync(path.dirname(path.join(pack, relative)), { recursive: true });
    fs.writeFileSync(path.join(pack, relative), text);
  };
  write('pack.mcmeta', JSON.stringify({ pack: { pack_format: 5, description: 'srp-bots test helpers' } }));
  write('data/minecraft/tags/functions/tick.json', JSON.stringify({ values: ['srp_bots:peaceful'] }));
  write('data/srp_bots/functions/peaceful.mcfunction', 'execute as @a at @s run difficulty peaceful\n');
}

function prepare() {
  const cached = path.join(DIR, PAPER);
  if (fs.existsSync(path.join(DATA, PAPER)) && !fs.existsSync(cached)) fs.copyFileSync(path.join(DATA, PAPER), cached);
  fs.mkdirSync(DIR, { recursive: true });
  for (const old of fs.readdirSync(DIR).filter(name => /^data(-\d+)?$/.test(name))) {
    fs.rmSync(path.join(DIR, old), { recursive: true, force: true });
  }
  // OrbStack serves a stale copy of a bind-mount folder recreated at the same path
  DATA = path.join(DIR, `data-${Date.now()}`);
  const plugins = path.join(DATA, 'plugins');
  fs.mkdirSync(plugins, { recursive: true });
  if (fs.existsSync(cached)) fs.copyFileSync(cached, path.join(DATA, PAPER));
  for (const jar of fs.readdirSync(LIBS).filter(name => /multiverse/i.test(name))) fs.copyFileSync(path.join(LIBS, jar), path.join(plugins, jar));
  fs.copyFileSync(JAR, path.join(plugins, 'srp.jar'));
  fs.writeFileSync(path.join(DATA, 'bukkit.yml'), 'settings:\n  connection-throttle: -1\n');
  // Run worlds generate on the main thread; a busy host must not trip the watchdog
  fs.writeFileSync(path.join(DATA, 'spigot.yml'), 'settings:\n  timeout-time: 900\n  restart-on-crash: false\n');
  // Without a permissions plugin, this is how ops get srp.admin
  fs.writeFileSync(path.join(DATA, 'permissions.yml'), 'bots.admin:\n  default: op\n  children:\n    srp.admin: true\n');
  peacefulPack();
  writeConfig({});
}

async function start() {
  for (let attempt = 1; ; attempt++) {
    stop();
    prepare();
    launch();
    const state = await waitUp(0);
    if (state === 'up') break;
    if (state === 'exited' || attempt === 3) throw failure(state);
    console.log(`  server stalled while starting, retrying (${logs().trim().split('\n').pop()})`);
  }
  if (!(await waitForLog(/Lobby hub built/, 120000))) throw new Error('the lobby hub was not built');
  // Flat worlds spawn slimes on the hub, which kill bots at random
  rcon('gamerule doMobSpawning false');
  rcon('kill @e[type=slime]');
  await sleep(2000);
}

function launch() {
  docker('run', '-d', '--name', NAME, '-p', `${PORT}:25565`,
    '-e', 'EULA=TRUE', '-e', 'TYPE=PAPER', '-e', 'VERSION=1.16.1', '-e', 'PAPER_BUILD=138', '-e', 'MEMORY=2G',
    '-e', 'ONLINE_MODE=FALSE', '-e', 'LEVEL_TYPE=FLAT', '-e', 'SPAWN_PROTECTION=0',
    // Bots spawned in unloaded chunks hang mid-air; the vanilla fly kick would end the suite
    '-e', 'ALLOW_FLIGHT=TRUE',
    // One worldgen thread: 1.16.1 bastion generation races and crashes the server
    '-e', 'JVM_OPTS=-XX:ActiveProcessorCount=2',
    '-e', 'ENABLE_RCON=true', '-e', 'RCON_PASSWORD=bots', '-e', 'MAX_PLAYERS=20', '-e', 'VIEW_DISTANCE=6',
    '-v', `${DATA}:/data`,
    'itzg/minecraft-server:java11');
}

/** Restarts the server, optionally with config overrides, and waits until it is back. */
async function restart(overrides) {
  const before = doneCount();
  if (overrides) {
    docker('stop', '-t', '90', NAME);
    writeConfig(overrides);
    docker('start', NAME);
  } else {
    docker('restart', '-t', '90', NAME);
  }
  const state = await waitUp(before);
  if (state !== 'up') throw failure(state);
  await sleep(5000);
}

function stop() {
  try {
    docker('rm', '-f', NAME);
  } catch (error) {
    // not running
  }
}

async function waitForLog(pattern, ms) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (pattern.test(logs())) return true;
    await sleep(1000);
  }
  return false;
}

const file = relative => {
  const full = path.join(DATA, relative);
  return fs.existsSync(full) ? fs.readFileSync(full, 'utf8') : null;
};

const files = relative => {
  const full = path.join(DATA, relative);
  return fs.existsSync(full) ? fs.readdirSync(full) : [];
};

const running = () => {
  try {
    return docker('inspect', '-f', '{{.State.Running}}', NAME).trim() === 'true';
  } catch (error) {
    return false;
  }
};

module.exports = { NAME, PORT, DIR, OP, rcon, logs, start, restart, stop, file, files, running, waitForLog, stripColor, sleep };
