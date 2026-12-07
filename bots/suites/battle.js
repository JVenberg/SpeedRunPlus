// Battles: decline, refusals, expiry, accept, in-run rules, surrender as a loss, reset, and a winner.
const flows = require('../lib/flows');

const both = (t, a, b, from) => ({ [a.name]: a.since(from[0]).map(t.scrub), [b.name]: b.since(from[1]).map(t.scrub) });

async function accepted(t, challenger, rival) {
  await challenger.run('/srp battle request Ba2');
  const titles = rival.titles.length;
  rival.say('/srp battle accept');
  const go = await rival.waitTitle(/^GO!/, 180000, titles);
  if (!go) throw new Error('battle did not start');
  await challenger.waitTitle(/^GO!/, 10000, 0);
  await t.sleep(1500);
}

module.exports = async t => {
  const { check, world } = t;
  const a = await t.join('Ba1');
  const b = await t.join('Ba2');

  let from = [a.mark(), b.mark()];
  await a.run('/srp battle request Ba2');
  await b.run('/srp battle decline');
  await t.sleep(500);
  check.golden('text/battle-decline', both(t, a, b, from));

  const c = await t.join('Ba3');
  await a.run('/srp battle request Ba2');
  check.golden('text/battle-refusals', {
    pending: (await c.run('/srp battle request Ba2')).map(t.scrub),
    alreadySent: (await a.run('/srp battle request Ba3')).map(t.scrub),
    acceptNothing: (await c.run('/srp battle accept')).map(t.scrub),
    declineNothing: (await c.run('/srp battle decline')).map(t.scrub),
  });
  await b.run('/srp battle decline');
  await c.quit();
  await t.sleep(500);

  from = [a.mark(), b.mark()];
  await a.run('/srp battle request Ba2');
  await t.sleep(11500);
  check.golden('text/battle-expiry', both(t, a, b, from));
  check.golden('text/battle-self', (await a.run('/srp battle request Ba1')).map(t.scrub));

  from = [a.mark(), b.mark()];
  await accepted(t, a, b);
  check.golden('text/battle-start', both(t, a, b, from));
  check.match(world.dimension('Ba1'), new RegExp(`^srp-overworld-${world.offlineUuid('Ba1')}`), 'challenger plays in their own world');
  check.match(world.dimension('Ba2'), new RegExp(`^srp-overworld-${world.offlineUuid('Ba2')}`), 'rival plays in their own world');
  check.golden('state/battle-running', t.normalize(await a.state(state => state.where === 'running')));
  const inRun = {};
  for (const command of ['/srp pause', '/srp wp x', '/srp here', '/srp pb', '/srp view', '/srp battle request Ba1', '/me hi']) {
    inRun[command] = (await a.run(command)).map(t.scrub);
  }
  check.golden('text/battle-in-run', inRun);
  check.eq((await a.run('/srp solo reset')).map(t.scrub), ['You are not in a speedrun!'], 'another mode\'s command is refused in a battle');

  from = [a.mark(), b.mark()];
  await b.run('/srp surrender');
  check.ok(await flows.waitLobby('Ba2', 20000), 'the loser goes to the lobby');
  check.ok(await flows.waitLobby('Ba1', 20000), 'the winner goes to the lobby');
  await t.sleep(1500);
  check.golden('text/battle-surrender', both(t, a, b, from));

  await accepted(t, a, b);
  from = [a.mark(), b.mark()];
  a.say('/srp reset');
  check.match(await a.waitTitle(/^GO!/, 180000, a.titles.length), /^GO!/, 'battle reset makes new worlds for both');
  await t.sleep(1500);
  check.golden('text/battle-reset', both(t, a, b, from));

  from = [a.mark(), b.mark()];
  const titles = [a.titles.length, b.titles.length];
  await flows.finish('Ba1');
  check.ok(await flows.waitLobby('Ba1', 20000), 'the winner returns to the lobby');
  check.ok(await flows.waitLobby('Ba2', 20000), 'the loser returns to the lobby');
  await t.sleep(1500);
  check.golden('text/battle-finish', { ...both(t, a, b, from), titles: [a.titles.slice(titles[0]).map(t.scrub), b.titles.slice(titles[1]).map(t.scrub)] });
  check.ok(!world.runWorld('overworld', world.offlineUuid('Ba2')), 'battle worlds are deleted');
};
