// Battles: 1v1 requests, rules, surrender, reset and a winner; party battles race for places.
const flows = require('../lib/flows');

const both = (t, a, b, from) => ({ [a.name]: a.since(from[0]).map(t.scrub), [b.name]: b.since(from[1]).map(t.scrub) });

const seedOf = (t, dimension) => (t.rcon(`execute in minecraft:${dimension} run seed`).match(/-?\d+/) || [])[0];

async function invite(lead, members) {
  for (const member of members) {
    await lead.run(`/srp coop request ${member.name}`);
    await member.run('/srp coop accept');
  }
}

async function startParty(bots, command) {
  const titles = bots.map(bot => bot.titles.length);
  bots[0].say(command);
  for (const [i, bot] of bots.entries()) {
    if (!(await bot.waitTitle(/^GO!/, 300000, titles[i]))) throw new Error(`${bot.name}: the party battle did not start`);
  }
}

// Three racers: own worlds on one seed, a surrender, places, a disconnect, a walkover and the standings
async function party(t) {
  const { check, world } = t;
  const lead = await t.join('Pb1');
  const noParty = (await lead.run('/srp battle start')).map(t.scrub);
  const mate = await t.join('Pb2');
  const third = await t.join('Pb3');
  const bots = [lead, mate, third];
  await invite(lead, [mate, third]);
  check.golden('text/party-battle-refusals', { noParty, notLeader: (await mate.run('/srp battle start')).map(t.scrub) });
  check.golden('state/party-battle-leader', t.normalize(await lead.state(state => (state.actions || []).includes('start.battle'))));

  const marks = () => bots.map(bot => bot.mark());
  const chat = from => Object.fromEntries(bots.map((bot, i) => [bot.name, bot.since(from[i]).map(t.scrub)]));
  let from = marks();
  await startParty(bots, '/srp battle start');
  await t.sleep(1500);
  check.golden('text/party-battle-start', chat(from));
  const dimensions = bots.map(bot => world.dimension(bot.name));
  bots.forEach((bot, i) => check.match(dimensions[i], new RegExp(`^srp-overworld-${world.offlineUuid(bot.name)}`), `${bot.name} races in their own world`));
  const seeds = dimensions.map(dimension => seedOf(t, dimension));
  check.ok(seeds[0] && seeds.every(seed => seed === seeds[0]), 'every racer\'s world has the same seed', seeds.join(' '));

  from = marks();
  const titles = bots.map(bot => bot.titles.length);
  await mate.run('/srp surrender');
  check.ok(await flows.waitLobby('Pb2', 20000), 'a racer who surrenders goes back to the lobby');
  check.ok(['Pb1', 'Pb3'].every(name => /^srp-overworld-/.test(world.dimension(name))), 'the others race on after a surrender');
  await flows.finish('Pb1');
  check.match(await third.waitChat(/takes 1st place/, 30000, from[2]), /^Pb1 takes 1st place with a time of .+\. 1 still racing\.$/, 'a finish is announced to every racer');
  check.golden('state/party-battle-running', t.normalize(await third.state(state => state.run && (state.run.standings || []).some(entry => entry.place))));
  check.ok(await flows.waitLobby('Pb1', 20000), 'a finisher goes back to the lobby');
  check.match(world.dimension('Pb3'), /^srp-overworld-/, 'the last racer races on for their place once someone finished');
  check.golden('state/party-battle-blocked', t.normalize(await lead.state(state => state.where === 'lobby' && state.blocked)));
  await flows.finish('Pb3');
  check.ok(await flows.waitLobby('Pb3', 20000), 'the last finisher goes back to the lobby');
  await t.sleep(1500);
  check.golden('text/party-battle-places', { ...chat(from), titles: bots.map((bot, i) => bot.titles.slice(titles[i]).map(t.scrub)) });
  check.ok(bots.every(bot => !world.runWorld('overworld', world.offlineUuid(bot.name))), 'party battle worlds are deleted');

  await startParty(bots, '/srp battle start unfiltered');
  await t.sleep(1500);
  from = marks();
  await third.quit();
  check.match(await lead.waitChat(/Pb3 is out/, 30000, from[0]), /^Pb3 is out \(disconnected\)\. 2 still racing\.$/, 'a racer who disconnects is out');
  check.ok(['Pb1', 'Pb2'].every(name => /^srp-overworld-/.test(world.dimension(name))), 'the others race on after a disconnect');
  const leadTitles = lead.titles.length;
  await mate.run('/srp surrender');
  check.match(await lead.waitTitle(/./, 30000, leadTitles), /^You won! $/, 'the last one standing wins at once');
  check.ok(await flows.waitLobby('Pb1', 20000), 'the walkover winner goes back to the lobby');
  await t.sleep(1500);
  check.golden('text/party-battle-walkover', { Pb1: lead.since(from[0]).map(t.scrub), Pb2: mate.since(from[1]).map(t.scrub), titles: lead.titles.slice(leadTitles).map(t.scrub) });
  const back = await t.join('Pb3');
  await t.sleep(1500);
  check.ok(flows.inLobby('Pb3'), 'a racer who disconnected comes back to the lobby');
  check.ok(!world.runWorld('overworld', world.offlineUuid('Pb3')), 'a disconnected racer\'s worlds are deleted');
  await back.quit();
  await lead.run('/srp coop leave');
}

// A party bigger than max-players is refused, naming the limit
async function sizeLimit(t) {
  const { check } = t;
  await t.server.restart({ 'max-players': 2 });
  const bots = [await t.join('Pl1'), await t.join('Pl2'), await t.join('Pl3')];
  await invite(bots[0], bots.slice(1));
  const refusal = 'Battles are limited to 2 players, and yours has 3';
  check.eq((await bots[0].run('/srp battle start')).map(t.scrub), [refusal], 'a party over max-players is refused, naming the limit');
  check.eq(((await bots[0].state(state => state.blocked)) || {}).blocked, { 'start.battle': refusal }, 'the menu blocks the start with the same reason');
  for (const bot of bots) await bot.quit();
  await t.server.restart({});
}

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
  await a.quit();
  await b.quit();

  await party(t);
  await sizeLimit(t);
};
