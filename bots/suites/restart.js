// Restarts during a countdown, a stopped run, a running run, an offline finish, practice.
const flows = require('../lib/flows');

const lines = (t, bot, from) => bot.since(from).map(t.scrub);

async function fortressPb(t, bot) {
  bot.say('/srp practice');
  if (!(await flows.waitDimension(bot.name, /^srp-practice-.*-overworld$/, 120000))) throw new Error('no practice worlds');
  await t.sleep(2000);
  const from = bot.mark();
  bot.say('/srp practice tp fortress');
  if (!(await flows.waitDimension(bot.name, /^srp-practice-.*-nether$/, 120000))) throw new Error('no fortress');
  await t.sleep(3000);
  if (!(await flows.startDrill(bot))) throw new Error('the drill timer did not start');
  t.rcon(`execute at ${bot.name} run summon item ~ ~0.5 ~ {Item:{id:"minecraft:blaze_rod",Count:6b},PickupDelay:0s,Owner:${t.world.uuidNbt(bot.name)}}`);
  return bot.waitChat(/^Fortress: /, 20000, from);
}

module.exports = async t => {
  const { check, world } = t;
  let solo = await t.join('Rs1');
  await flows.startUntilCountdown(solo);
  await t.server.restart();
  solo = await t.join('Rs1');
  await t.sleep(2000);
  check.golden('text/restart-countdown', { chat: solo.chat.map(t.scrub), titles: solo.titles.map(t.scrub), dimension: world.dimension('Rs1').replace(/[0-9a-f-]{36}/, '<uuid>') });
  check.golden('state/restart-countdown', t.normalize(await solo.state()));
  const leftover = await solo.state();
  if (leftover && leftover.run) {
    await solo.run('/srp resume');
    await t.sleep(5000);
    await solo.run('/srp surrender');
    await flows.waitLobby('Rs1');
  }

  await flows.start(solo);
  await solo.run('/srp stop');
  await flows.waitLobby('Rs1');
  let running = await t.join('Rs2');
  await flows.start(running);
  await running.run('/srp wp base');
  let lead = await t.join('Of1');
  let away = await t.join('Of2');
  await lead.run('/srp coop request Of2');
  await away.run('/srp coop accept');
  await flows.start(lead);
  t.rcon('advancement grant Of2 only minecraft:story/mine_stone');
  await away.quit();
  await t.sleep(1000);
  // A member leaving pauses the run
  await flows.start(lead, '/srp resume', 30000);
  await flows.finish('Of1');
  await flows.waitLobby('Of1', 20000);
  let practicing = await t.join('Pb1');
  check.match(await fortressPb(t, practicing), /^Fortress: \d:\d\d\.\d{3}\s+New PB!/, 'fortress drill records a PB');
  const pbsBefore = (await practicing.run('/srp practice pb')).map(t.scrub);
  let op = await t.join(t.server.OP);
  const setsBefore = await op.run('/srp admin practice list');
  // Read late: a runner who spawned in water or mid-air keeps moving until the restart
  const spot = world.position('Rs2');

  await t.server.restart();
  solo = await t.join('Rs1');
  check.golden('state/restart-stopped', t.normalize(await solo.state(state => state.run)));
  let from = solo.mark();
  solo.say('/srp resume');
  check.ok(await flows.waitDimension('Rs1', /^srp-overworld-/, 60000), 'a stopped run resumes after a restart');
  await t.sleep(3000);
  check.golden('text/restart-stopped-resume', lines(t, solo, from));
  await solo.run('/srp surrender');

  running = await t.join('Rs2');
  await t.sleep(2000);
  check.match(world.dimension('Rs2'), /^srp-overworld-/, 'a running run survives a restart');
  const back = world.position('Rs2');
  check.ok(back.every((value, i) => Math.abs(value - spot[i]) < 2), 'the runner rejoins at their spot', `left at ${spot}, back at ${back}`);
  check.golden('text/restart-running-rejoin', { chat: running.chat.map(t.scrub), titles: running.titles.map(t.scrub) });
  check.golden('state/restart-running', t.normalize(await running.state(state => state.run)));
  from = running.mark();
  await running.run('/srp resume');
  check.match(await running.waitTitle(/^GO!/, 10000, 0), /^GO!/, 'resume after the restart counts down');
  check.golden('text/restart-running-wp', (await running.run('/srp wp')).map(t.scrub));
  await running.run('/srp surrender');

  away = await t.join('Of2');
  await t.sleep(2000);
  check.ok(flows.inLobby('Of2'), 'a player whose run ended offline joins in the lobby');
  check.eq(world.gamemode('Of2'), 2, 'they get the lobby kit');
  check.ok(world.items('Of2').includes('written_book'), 'they get the guide book');
  check.ok(!world.hasAdvancement('Of2', 'story/mine_stone'), 'their run advancements are cleared');
  check.golden('text/restart-offline-finish', away.chat.map(t.scrub));

  practicing = await t.join('Pb1');
  check.eq((await practicing.run('/srp practice pb')).map(t.scrub), pbsBefore, 'practice PBs survive a restart');
  check.match(t.server.file('plugins/SRP/practice-pbs.yml'), new RegExp(world.offlineUuid('Pb1')), 'practice-pbs.yml has the PB');
  op = await t.join(t.server.OP);
  check.eq((await op.run('/srp admin practice list'))[0].replace(/\d+\/(\d+) slots/, 'n/$1 slots'), setsBefore[0].replace(/\d+\/(\d+) slots/, 'n/$1 slots'), 'stored practice sets survive a restart');
};
