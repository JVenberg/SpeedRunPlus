// Practice worlds: party entry, drills, kits, PBs, records wall, retry, solo, bring, leave.
const flows = require('../lib/flows');

const PRACTICE = /^srp-practice-[a-z0-9]{6}-/;
// Set ids and ages change every run
const scrubSet = line => line.replace(/^[a-z0-9]{6} /, "<id> ")
  .replace(/used \d+ s ago/, "used <n> s ago");
const setOf = name => (require('../lib/world').dimension(name).match(/srp-practice-([a-z0-9]{6})-/) || [])[1];

module.exports = async t => {
  const { check, world, rcon } = t;
  const lead = await t.join('Pr1');
  const mate = await t.join('Pr2');
  const loner = await t.join('Pr3');
  await lead.run('/srp coop request Pr2');
  await mate.run('/srp coop accept');

  let from = [lead.mark(), mate.mark()];
  lead.say('/srp practice');
  check.ok(await flows.waitDimension('Pr2', PRACTICE, 120000), 'entering practice brings the party');
  await t.sleep(3000);
  check.eq(setOf('Pr2'), setOf('Pr1'), 'the party shares one practice set');
  check.golden('text/practice-enter', { Pr1: lead.since(from[0]).map(t.scrub), Pr2: mate.since(from[1]).map(t.scrub) });
  check.golden('state/practice-leader', t.normalize(await lead.state(state => state.where === 'practice')));
  check.eq(world.gamemode('Pr1'), 0, 'practice is survival');

  loner.say('/srp practice');
  check.ok(await flows.waitDimension('Pr3', PRACTICE, 120000), 'an outsider gets practice worlds too');
  check.ok(setOf('Pr3') !== setOf('Pr1'), 'an outsider gets their own set');
  await t.sleep(2000);

  from = [lead.mark(), mate.mark()];
  lead.say('/srp practice tp fortress');
  check.ok(await flows.waitDimension('Pr1', /^srp-practice-.*-nether$/, 120000), 'tp fortress goes to the nether');
  check.ok(await flows.waitDimension('Pr2', /^srp-practice-.*-nether$/, 30000), 'tp fortress brings the party');
  await t.sleep(3000);
  check.ok(world.items('Pr1').includes('iron_sword'), 'the fortress kit is given');
  check.golden('text/practice-tp-fortress', { Pr1: lead.since(from[0]).map(t.scrub), Pr2: mate.since(from[1]).map(t.scrub) });
  check.golden('state/practice-drill', t.normalize(await lead.state(state => state.practice && state.practice.timer)));
  check.ok(await flows.startDrill(lead), 'the first step starts the drill timer');
  from = [lead.mark(), mate.mark()];
  // Owned by Pr1, or Pr2 standing alongside may pick the rods up
  rcon(`execute at Pr1 run summon item ~ ~0.5 ~ {Item:{id:"minecraft:blaze_rod",Count:6b},PickupDelay:0s,Owner:${world.uuidNbt('Pr1')}}`);
  check.match(await lead.waitChat(/^Fortress: /, 20000, from[0]), /^Fortress: \d:\d\d\.\d{3}\s+New PB!/, 'six blaze rods finish the drill with a PB');
  await t.sleep(2500);
  check.golden('text/practice-fortress-finish', { Pr1: lead.since(from[0]).map(t.scrub), Pr2: mate.since(from[1]).map(t.scrub) });
  const wall = world.hub(-14, 2, 2);
  check.golden('text/records-wall', world.signLines(wall.x, wall.y, wall.z).map(t.scrub));

  from = [lead.mark()];
  lead.say('/srp practice retry');
  await t.sleep(5000);
  check.golden('text/practice-retry', lead.since(from[0]).map(t.scrub));
  check.ok(world.items('Pr1').includes('iron_sword'), 'retry gives a fresh kit');

  from = [lead.mark(), mate.mark()];
  lead.say('/srp practice tp bastion treasure solo');
  check.ok(await lead.waitChat(/^Timer: get 12 ender pearls/, 120000, from[0]), 'tp bastion solo answers');
  await t.sleep(4000);
  check.match(world.dimension('Pr2'), /-nether$/, 'solo leaves the party behind');
  check.golden('text/practice-tp-bastion-solo', { Pr1: lead.since(from[0]).map(t.scrub), Pr2: mate.since(from[1]).map(t.scrub) });

  from = [lead.mark(), mate.mark()];
  await lead.run('/srp practice bring', 3000);
  await t.sleep(2000);
  const [a, b] = [world.position('Pr1'), world.position('Pr2')];
  check.ok(Math.hypot(a[0] - b[0], a[2] - b[2]) < 5, 'bring pulls the party over', `${a} / ${b}`);
  check.golden('text/practice-bring', { Pr1: lead.since(from[0]).map(t.scrub), Pr2: mate.since(from[1]).map(t.scrub) });

  check.golden('text/practice-replies', {
    kit: (await lead.run('/srp practice kit portal')).map(t.scrub),
    pb: (await lead.run('/srp practice pb')).map(t.scrub),
    info: (await lead.run('/srp practice info')).map(t.scrub).map(scrubSet),
    unknownKit: (await lead.run('/srp practice kit nonsense')).map(t.scrub),
    unknownPlace: (await lead.run('/srp practice tp nonsense')).map(t.scrub),
    retryBad: (await lead.run('/srp practice retry nonsense')).map(t.scrub),
  });
  check.ok(world.items('Pr1').includes('flint_and_steel'), 'the portal kit is given');

  const op = await t.join(t.server.OP);
  check.golden('text/practice-admin-list', (await op.run('/srp admin practice list')).map(t.scrub).map(scrubSet));

  from = [lead.mark(), mate.mark()];
  lead.say('/srp leave');
  check.ok(await flows.waitLobby('Pr1'), '/srp leave in practice goes back to the lobby');
  await t.sleep(1500);
  check.eq(world.gamemode('Pr1'), 2, 'leaving practice gives the lobby kit');
  check.golden('text/practice-leave', { Pr1: lead.since(from[0]).map(t.scrub), Pr2: mate.since(from[1]).map(t.scrub) });
  await mate.run('/srp practice leave');
  await loner.run('/srp practice leave');
  await flows.waitLobby('Pr2');

  from = [loner.mark()];
  world.tpHub('Pr3', -2.5, 1, 11.5, 180, 0);
  await t.sleep(1500);
  loner.raw.setControlState('sneak', true);
  await t.sleep(300);
  const drill = world.hub(-3, 2, 13);
  await loner.click(drill.x, drill.y, drill.z);
  loner.raw.setControlState('sneak', false);
  check.ok(await flows.waitDimension('Pr3', /^srp-practice-.*-nether$/, 120000), 'a drill sign goes straight to the drill');
  await t.sleep(3000);
  check.golden('text/practice-drill-sign', loner.since(from[0]).map(t.scrub));
  check.golden('text/practice-start', (await flows.start(loner)).map(t.scrub));
  await loner.run('/srp surrender');
  check.ok(await flows.waitLobby('Pr3'), 'a run started from practice ends in the lobby');
  await lead.run('/srp coop leave');
  await mate.run('/srp coop leave');
};
