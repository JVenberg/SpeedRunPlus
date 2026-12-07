// Solo runs: countdown, in-run commands, splits, PB finish, podium, reset, stop, resume.
const flows = require('../lib/flows');

async function replies(t, bot, commands) {
  const out = {};
  for (const command of commands) out[command] = (await bot.run(command)).map(t.scrub);
  return out;
}

module.exports = async t => {
  const { check, world, rcon } = t;
  const bot = await t.join('Solo1');
  const uuid = world.offlineUuid('Solo1');

  await flows.startUntilCountdown(bot, '/srp start');
  check.golden('state/solo-countdown', t.normalize(await bot.state(state => state.where === 'countdown')));
  const before = world.position('Solo1');
  await bot.walk(800);
  check.eq(world.position('Solo1').map(Math.round), before.map(Math.round), 'the countdown freezes the player');
  check.match(await bot.waitTitle(/^GO!/, 30000, 0), /^GO!/, 'GO after the countdown');
  check.match(world.dimension('Solo1'), new RegExp(`^srp-overworld-${uuid}`), 'the run is in the player\'s own overworld');
  check.eq(world.gamemode('Solo1'), 0, 'runners play in survival');
  await t.sleep(1500);
  check.golden('state/solo-running', t.normalize(await bot.state(state => state.where === 'running')));

  check.golden('text/solo-in-run', await replies(t, bot, ['/me hi', '/srp start', '/srp coop request Solo1', '/srp wp base',
    '/srp wp', '/srp wp remove base', '/srp wp camp', '/srp wp clear', '/srp view', '/srp view compact', '/srp view full',
    '/srp pb', '/srp solo pb', '/srp here', '/srp leave', '/srp practice', '/srp']));
  check.golden('text/solo-pause', await replies(t, bot, ['/srp pause', '/srp pause']));
  check.golden('state/solo-paused', t.normalize(await bot.state(state => state.run)));
  const resumeFrom = bot.titles.length;
  check.golden('text/solo-resume', await replies(t, bot, ['/srp resume']));
  check.match(await bot.waitTitle(/^GO!/, 10000, resumeFrom), /^GO!/, 'resume counts down to GO');

  let from = bot.mark();
  rcon('advancement grant Solo1 only minecraft:story/enter_the_nether');
  check.match(await bot.waitChat(/\[Split\]/, 5000, from), /^\[Split\] Nether/, 'an advancement records a split');

  from = bot.mark();
  const titles = bot.titles.length;
  await flows.finish('Solo1');
  check.match(await bot.waitTitle(/You won/, 5000, titles), /^You won!/, 'the end portal finishes the run');
  check.ok(await flows.waitLobby('Solo1', 20000), 'the finisher is back in the lobby');
  await t.sleep(1500);
  check.golden('text/solo-finish', bot.since(from).map(t.scrub));
  check.eq(world.gamemode('Solo1'), 2, 'the lobby kit is back after the run');
  check.ok(world.items('Solo1').includes('written_book'), 'the guide book is back after the run');
  check.match(t.server.file('plugins/SRP/leaderboard.yml'), new RegExp(`^Solo1,${uuid},\\d+$`, 'm'), 'leaderboard.yml records the time');
  check.match(t.server.file('plugins/SRP/splits.yml'), new RegExp(`${uuid}[\\s\\S]*FINISH: \\d+`), 'splits.yml stores the PB');
  rcon('forceload add 0 0');
  await t.sleep(1500);
  check.match(rcon('execute if entity @e[tag=srp_podium]'), /Test passed, count: [1-9]/, 'the podium shows the run');
  rcon('forceload remove 0 0');
  check.ok(!world.runWorld('overworld', uuid), 'the run worlds are deleted');
  check.golden('text/solo-pb', await replies(t, bot, ['/srp pb']));

  await flows.start(bot, '/srp start village');
  from = bot.mark();
  bot.say('/srp reset');
  check.match(await bot.waitTitle(/^GO!/, 180000, bot.titles.length), /^GO!/, 'reset makes a new world and counts down');
  check.golden('text/solo-reset', bot.since(from).map(t.scrub));
  // Stopping saves the run first, so the reply can take longer than the quiet window
  from = bot.mark();
  bot.say('/srp stop');
  await bot.waitChat(/stopped the run/, 30000, from);
  await t.sleep(1000);
  check.golden('text/solo-stop', { '/srp stop': bot.since(from).map(t.scrub) });
  check.ok(await flows.waitLobby('Solo1'), 'stop sends the player to the lobby');
  check.golden('state/solo-stopped', t.normalize(await bot.state(state => state.run)));
  check.golden('text/solo-stopped-replies', await replies(t, bot, ['/srp pause', '/srp start', '/srp wp x', '/srp pb']));
  from = bot.mark();
  bot.say('/srp resume');
  check.ok(await flows.waitDimension('Solo1', /^srp-overworld-/, 30000), 'resume brings the player back');
  await t.sleep(2000);
  check.golden('text/solo-unshelve', bot.since(from).map(t.scrub));
  check.golden('text/solo-surrender', await replies(t, bot, ['/srp surrender']));
  check.ok(await flows.waitLobby('Solo1'), 'surrender ends the run');
  await t.sleep(1000);
  check.ok(!world.runWorld('overworld', uuid), 'surrender deletes the worlds');
};
