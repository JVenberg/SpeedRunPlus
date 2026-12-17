// Assisted triangulation: first-eye hint, a second throw, recalculation, reset and the stronghold HUD line.
const flows = require('../lib/flows');

const AFK = /inactive/;
const PRACTICE_OVERWORLD = /^srp-practice-[a-z0-9]{6}-overworld$/;
const MOVES = [[300, 0], [0, 300], [-300, 0], [0, -300]];
const clicks = component => [component?.clickEvent?.value, ...(component?.extra || []).flatMap(clicks)]
  .filter(Boolean);
// Numbers, signs and ratings depend on where the eyes land
const digits = line => line.replace(/-?\d+/g, '#').replace(/\(\w+( - [^)]*)?\)/g, '(<rating>)');
const plain = line => line.replace(/§./g, '');
const strongholdLine = state => ((state && state.hud) || []).map(plain).find(line => line.startsWith('Stronghold ')) || null;
const rawStrongholdLine = state => ((state && state.hud) || []).find(line => plain(line).startsWith('Stronghold ')) || null;

async function throwEye(t, bot) {
  const from = bot.mark();
  t.rcon(`replaceitem entity ${bot.name} hotbar.0 minecraft:ender_eye 16`);
  bot.raw.setQuickBarSlot(0);
  await t.sleep(500);
  bot.raw.activateItem();
  await t.sleep(300);
  bot.raw.deactivateItem();
  const eye = Object.values(bot.raw.entities).find(entity => entity.name === 'eye_of_ender');
  if (eye) await bot.raw.lookAt(eye.position);
  await t.sleep(4500);
  return bot.since(from).filter(line => !AFK.test(line));
}

async function move(t, name, step) {
  const [dx, dz] = MOVES[step % MOVES.length];
  t.rcon(`execute as ${name} at ${name} run tp ${name} ~${dx} ~ ~${dz}`);
  t.rcon(`execute as ${name} at ${name} run spreadplayers ~ ~ 0 1 false ${name}`);
  await t.sleep(3000);
}

/** The last stronghold announced in chat, as overworld and nether "x z". */
function located(lines) {
  let found = null;
  lines.forEach((line, i) => {
    const overworld = line.match(/Overworld -> X:\s*(-?\d+)\s*, Z:\s*(-?\d+)/);
    const nether = (lines[i + 1] || '').match(/Nether -> X:\s*(-?\d+)\s*, Z:\s*(-?\d+)/);
    if (overworld && nether) found = { overworld: `${overworld[1]} ${overworld[2]}`, nether: `${nether[1]} ${nether[2]}` };
  });
  return found;
}

/** Throws from fresh spots until chat announces the stronghold. */
async function locate(t, bot, tries = 5) {
  const from = bot.mark();
  for (let step = 0; step < tries; step++) {
    await move(t, bot.name, step);
    await throwEye(t, bot);
    const found = located(bot.since(from));
    if (found) return found;
  }
  return null;
}

async function expectHud(t, bot, found, dimension, label, ms = 5000) {
  if (!t.check.ok(found, `${label}: chat located the stronghold`)) return null;
  const want = dimension === 'nether'
    ? `Stronghold ${found.nether} (Overworld ${found.overworld})`
    : `Stronghold ${found.overworld} (Nether ${found.nether})`;
  const seen = await bot.state(state => strongholdLine(state) === want, ms);
  t.check.eq(strongholdLine(seen || bot.lastState()), want, label);
  return seen;
}

async function expectNoHud(t, bot, label, check = () => true, ms = 10000) {
  const state = await bot.state(check, ms);
  t.check.ok(state && !strongholdLine(state), label, `state: ${JSON.stringify(state && { where: state.where, hud: state.hud })}`);
}

module.exports = async t => {
  const { check, world, rcon } = t;
  const bot = await t.join('Ey1');
  const uuid = world.offlineUuid('Ey1');
  await flows.start(bot, '/srp start village');
  check.golden('text/eyes-first', (await throwEye(t, bot)).map(digits));
  await expectNoHud(t, bot, 'one throw puts no stronghold on the HUD');
  const fromSecond = bot.mark();
  await move(t, 'Ey1', 0);
  const second = (await throwEye(t, bot)).map(digits);
  check.has(second, /Stronghold located|Triangulation failed/, 'a second throw from elsewhere triangulates', second.join(' | '));
  check.ok(bot.jsonSince(fromSecond).flatMap(clicks).includes('/srp triangulation reset'),
    'the triangulation result has a reset button');
  await move(t, 'Ey1', 1);
  check.has(await throwEye(t, bot), /Recalculating the stronghold location/, 'a third throw recalculates');
  let found = located(bot.since(fromSecond)) || await locate(t, bot);
  const shown = await expectHud(t, bot, found, 'overworld', 'the HUD shows the run stronghold from chat');
  check.match(rawStrongholdLine(shown), /^§7Stronghold §f-?\d+ -?\d+§7 \(Nether §f-?\d+ -?\d+§7\)$/, 'the HUD line has gray labels and white numbers');

  check.golden('text/eyes-reset', (await bot.run('/srp triangulation reset')).filter(line => !AFK.test(line)));
  await expectNoHud(t, bot, 'a triangulation reset clears the HUD line');
  check.golden('text/eyes-after-reset', (await throwEye(t, bot)).map(digits));
  await expectNoHud(t, bot, 'one throw after a reset leaves the HUD empty');

  found = await locate(t, bot);
  await expectHud(t, bot, found, 'overworld', 'triangulating again brings the HUD line back');
  // The run nether can drop a teleported player into lava
  rcon('effect give Ey1 minecraft:fire_resistance 60 0 true');
  // A first visit to a dimension can stall the server for many seconds while it loads
  // mvtp refuses an unsafe nether spawn, so tp straight in and wall the player in glass
  const tp = rcon(`execute in minecraft:${world.runWorld('nether', uuid)} run tp Ey1 0.5 100 0.5`);
  rcon('execute as Ey1 at Ey1 run fill ~-2 ~-1 ~-2 ~2 ~3 ~2 minecraft:glass hollow');
  check.ok(await flows.waitDimension('Ey1', /^srp-nether-/, 60000), 'a tp takes Ey1 to the run nether', tp);
  await expectHud(t, bot, found, 'nether', 'in the nether the HUD line leads with nether coordinates', 60000);
  rcon(`mvtp Ey1 ${world.runWorld('end', uuid)}`);
  check.ok(await flows.waitDimension('Ey1', /^srp-end-/, 60000), 'mvtp takes Ey1 to the run End');
  await expectNoHud(t, bot, 'the End shows no stronghold line', state => state.where === 'running', 60000);
  rcon(`mvtp Ey1 ${world.runWorld('overworld', uuid)}`);
  check.ok(await flows.waitDimension('Ey1', /^srp-overworld-/, 60000), 'mvtp takes Ey1 back to the run overworld');
  await expectHud(t, bot, found, 'overworld', 'back in the overworld the line returns', 60000);

  let from = bot.mark();
  bot.say('/srp stop');
  await bot.waitChat(/stopped the run/, 30000, from);
  check.ok(await flows.waitLobby('Ey1'), 'stop sends Ey1 to the lobby');
  await expectNoHud(t, bot, 'a stopped run shows no stronghold in the lobby', state => state.where === 'stopped');
  bot.say('/srp resume');
  check.ok(await flows.waitDimension('Ey1', /^srp-overworld-/, 30000), 'the stopped run resumes');
  await expectHud(t, bot, found, 'overworld', 'the resumed run still has its stronghold');
  await bot.run('/srp surrender');
  check.ok(await flows.waitLobby('Ey1'), 'surrender ends the run');
  await expectNoHud(t, bot, 'the HUD line is gone after the run ends', state => state.where === 'lobby');

  bot.say('/srp practice');
  check.ok(await flows.waitDimension('Ey1', PRACTICE_OVERWORLD, 180000), 'Ey1 enters practice');
  await t.sleep(3000);
  await expectNoHud(t, bot, 'practice starts with no stronghold', state => state.where === 'practice');
  found = await locate(t, bot);
  check.ok(found, 'practice eye throws triangulate the stronghold');
  await expectHud(t, bot, found, 'overworld', 'the HUD shows the practice stronghold from chat');
  check.has(await bot.run('/srp triangulation reset'), /Triangulation has reset/, 'the practice triangulation resets');
  await expectNoHud(t, bot, 'a triangulation reset in practice clears the HUD line');
  found = await locate(t, bot);
  await expectHud(t, bot, found, 'overworld', 'more practice throws bring the line back');

  await flows.start(bot, '/srp start village');
  await expectNoHud(t, bot, 'a new run from practice starts with no stronghold', state => state.where === 'running');
  await bot.run('/srp surrender');
  check.ok(await flows.waitLobby('Ey1'), 'the run from practice ends in the lobby');
  bot.say('/srp practice');
  check.ok(await flows.waitDimension('Ey1', PRACTICE_OVERWORLD, 180000), 'Ey1 goes back to practice');
  await t.sleep(3000);
  await expectNoHud(t, bot, 'leaving practice forgot its stronghold', state => state.where === 'practice');
  await bot.run('/srp practice leave');
  await flows.waitLobby('Ey1');
};
