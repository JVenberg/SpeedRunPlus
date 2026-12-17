// Practice worlds: party entry, drills, kits, PBs, records wall, retry, solo, bring, leave.
const { Vec3 } = require('vec3');
const flows = require('../lib/flows');
const inside = require('../lib/inside');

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
  const wall = world.hub(-14, 3, 1);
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

  await insideDrills(t, lead, mate);
  await maplessDrill(t, lead);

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

  from = [lead.mark()];
  world.tpHub('Pr1', -6.5, 1, 11.5, 180, 0);
  await t.sleep(1500);
  check.eq(world.signLines(...Object.values(world.hub(-7, 2, 13))).slice(0, 3), ['Portal room', 'Start inside,', 'use pie chart'],
    'the hub has a portal room drill station');
  lead.raw.setControlState('sneak', true);
  await t.sleep(300);
  const seen = inside.locates(t).length;
  const station = world.hub(-7, 2, 13);
  await lead.click(station.x, station.y, station.z);
  lead.raw.setControlState('sneak', false);
  check.match(await lead.waitChat(/^Portal room, about/, 180000, from[0]), /^Portal room, about \d+ blocks away/, 'the portal room station starts the drill');
  await t.sleep(1000);
  const signed = inside.locates(t)[seen];
  await inside.checkLanding(t, lead, signed && { ...signed, chat: lead.since(from[0]) }, 'station drill');
  await lead.run('/srp practice leave');
  check.ok(await flows.waitLobby('Pr1'), 'leaving the station drill goes back to the lobby');
  await lead.run('/srp coop leave');
  await mate.run('/srp coop leave');
  await piedarRange(t, lead);
};

const PIEDAR = /Piedar (\w+): target (-?\d+) (-?\d+) (-?\d+), start (-?\d+) (-?\d+)/g;
const RANGE = 'srp-piedar';
const QUIZ = /Piedar quiz: (.+)/g;

async function piedarTarget(t, seen) {
  for (let i = 0; i < 20; i++) {
    const found = [...t.server.logs().matchAll(PIEDAR)][seen];
    if (found) return found.slice(2).map(Number);
    await t.sleep(500);
  }
  return null;
}

async function piedarRange(t, lead) {
  const { check, rcon, world } = t;
  if (!flows.inLobby('Pr1')) lead.say('/srp practice leave');
  check.ok(await flows.waitLobby('Pr1', 60000), 'the range opens from the lobby');
  let from = [lead.mark()];
  lead.say('/srp practice piedar');
  check.ok(await flows.waitDimension('Pr1', /srp-piedar$/, 60000), 'piedar opens the range world');
  await t.sleep(2000);
  check.golden('text/piedar-enter', lead.since(from[0]).map(t.scrub));
  check.golden('state/piedar-range', t.normalize(await lead.state(state => state.piedar && state.piedar.inside)));
  const sign = rcon(`execute in minecraft:${RANGE} run data get block -4 64 -2`);
  check.ok(/Buried chest/.test(sign), 'the board has a sign per scenario', sign.slice(0, 120));
  check.ok(world.items('Pr1').includes('diamond_shovel'), 'the range gives digging tools');

  const seen = [...t.server.logs().matchAll(PIEDAR)].length;
  from = [lead.mark()];
  await lead.click(-4, 64, -2);
  check.ok(await lead.waitChat(/^A chest is buried 2 to 4 chunks away/, 15000, from[0]), 'clicking a sign hides a chest');
  const target = await piedarTarget(t, seen);
  if (!check.ok(target, 'the hidden chest is logged')) return;
  const [cx, cy, cz, sx, sz] = target;
  check.eq([((cx % 16) + 16) % 16, ((cz % 16) + 16) % 16, cy], [9, 9, 60], 'the chest sits at 9, 9 like buried treasure');
  const chunks = Math.hypot((cx >> 4) - (sx >> 4), (cz >> 4) - (sz >> 4));
  check.ok(chunks >= 1.5 && chunks <= 4.5, 'the chest is 2 to 4 chunks from the start', chunks.toFixed(1));
  check.ok(await flows.startDrill(lead), 'the first step starts the piedar timer');

  rcon(`execute in minecraft:${RANGE} run fill ${cx - 1} ${cy + 1} ${cz - 1} ${cx + 1} 62 ${cz + 1} air`);
  rcon(`execute in minecraft:${RANGE} run tp Pr1 ${cx + 0.5} ${cy + 1} ${cz + 1.5}`);
  await t.sleep(2000);
  from = [lead.mark()];
  const chest = lead.raw.blockAt(new Vec3(cx, cy, cz));
  check.eq(chest && chest.name, 'chest', 'the hidden block is a chest');
  if (chest) await lead.raw.openContainer(chest).then(window => window.close());
  check.match(await lead.waitChat(/^Piedar treasure: /, 10000, from[0]), /^Piedar treasure: \d:\d\d\.\d{3}\s+New PB!/,
    'opening the chest finishes the attempt with a PB');

  const spawnerSeen = [...t.server.logs().matchAll(PIEDAR)].length;
  from = [lead.mark()];
  lead.say('/srp practice piedar spawner');
  check.ok(await lead.waitChat(/^A spawner is buried 3 to 6 chunks away/, 15000, from[0]), 'the spawner scenario starts by command');
  const spawner = await piedarTarget(t, spawnerSeen);
  if (!check.ok(spawner, 'the hidden spawner is logged')) return;
  check.eq(spawner[1], 52, 'the spawner sits in the section under the surface');
  from = [lead.mark()];
  lead.say('/srp practice piedar reveal');
  check.match(await lead.waitChat(/^It was /, 10000, from[0]), /^It was a [a-z ]+ spawner, \d+ blocks [a-z-]+ of your start, under the light pillar\./,
    'reveal tells where it was');
  check.ok(world.passes(`execute in minecraft:${RANGE} if block ${spawner[0]} 63 ${spawner[2]} minecraft:sea_lantern`),
    'reveal raises a light pillar over the spawner');

  await piedarPortal(t, lead);
  await piedarQuiz(t, lead);
  lead.say('/srp practice leave');
  check.ok(await flows.waitLobby('Pr1', 30000), 'leave takes the range back to the lobby');
}

async function piedarPortal(t, lead) {
  const { check, rcon, world } = t;
  const seen = [...t.server.logs().matchAll(PIEDAR)].length;
  let from = lead.mark();
  lead.say('/srp practice piedar portal');
  check.ok(await lead.waitChat(/^A portal room is buried 3 to 6 chunks away/, 15000, from), 'the end portal hunt starts');
  const target = await piedarTarget(t, seen);
  if (!check.ok(target, 'the portal room is logged')) return;
  const [mx, my, mz] = target;
  const at = (x, y, z, block) => world.passes(`execute in minecraft:${RANGE} if block ${x} ${y} ${z} minecraft:${block}`);
  check.ok(at(mx, my, mz, 'spawner') && at(mx, my, mz + 5, 'end_portal_frame') && at(mx - 2, my, mz + 7, 'end_portal_frame'),
    'the room has its silverfish spawner and portal frames');
  check.ok(await flows.startDrill(lead), 'the first step starts the portal timer');
  rcon(`execute in minecraft:${RANGE} run fill ${mx - 1} 58 ${mz - 1} ${mx + 1} 62 ${mz + 1} air`);
  rcon(`execute in minecraft:${RANGE} run tp Pr1 ${mx + 0.5} 58 ${mz + 0.5}`);
  await t.sleep(2000);
  from = lead.mark();
  const roof = lead.raw.blockAt(new Vec3(mx, 57, mz));
  check.eq(roof && roof.name, 'stone_bricks', 'the room has a stone brick roof');
  if (roof) await lead.raw.dig(roof).catch(() => {});
  check.match(await lead.waitChat(/^Piedar portal: /, 10000, from), /^Piedar portal: \d:\d\d\.\d{3}\s+New PB!/,
    'breaking into the room finishes the hunt with a PB');
}

async function piedarQuiz(t, lead) {
  const { check } = t;
  let from = lead.mark();
  lead.say('/srp practice piedar example');
  check.match(await lead.waitChat(/^Example: /, 15000, from),
    /^Example: (chest|[a-z ]+ spawner|portal room) (in front|to the right|behind|to the left) \(\d+ blocks (north|east|south|west)\)(, .+)?\. Turn each way/,
    'examples name what is buried, which side and how far');

  lead.say('/srp practice piedar');
  check.ok(await lead.waitChat(/^Piedar range: /, 15000, from), 'signs returns to the board');
  await t.sleep(1000);
  const seen = [...t.server.logs().matchAll(QUIZ)].length;
  from = lead.mark();
  await lead.click(2, 65, -2);
  check.ok(await lead.waitChat(/^Quiz: /, 15000, from), 'the quiz sign starts a quiz');
  await t.sleep(1000);
  const logged = [...t.server.logs().matchAll(QUIZ)][seen];
  if (!check.ok(logged, 'the quiz answer is logged')) return;
  const choices = lead.since(from).filter(line => /^\[\d\] /.test(line));
  check.eq(choices.length, 4, 'the quiz offers four choices', choices.join(' | '));
  check.ok(choices.every(line => /^\[\d\] [a-z ]+ (in front|to the right|behind|to the left)(, |$)/.test(line)),
    'quiz choices say front, behind, left or right', choices.join(' | '));
  const right = choices.find(line => line.slice(4) === logged[1]);
  if (!check.ok(right, 'one choice is the answer', logged[1])) return;
  from = lead.mark();
  lead.say(`/srp practice piedar answer ${right[1]}`);
  check.ok(await lead.waitChat(/^Correct! /, 10000, from), 'the right choice is marked correct');
  check.ok(await lead.waitChat(/^Score 1\/1, streak 1 \(best 1\)/, 10000, from), 'the score counts the answer');
  from = lead.mark();
  lead.say(`/srp practice piedar answer ${right[1]}`);
  check.ok(await lead.waitChat(/^No quiz to answer/, 10000, from), 'a round takes one answer');
}

const MAPLESS = /Practice locate mapless: found [^,]+, target (-?\d+) (-?\d+) (-?\d+), landing (-?\d+) (-?\d+) (-?\d+)/g;

async function maplessDrill(t, lead) {
  const { check, rcon } = t;
  const seen = [...t.server.logs().matchAll(MAPLESS)].length;
  let from = [lead.mark()];
  lead.say('/srp practice tp mapless solo');
  check.match(await lead.waitChat(/^Buried treasure, about/, 180000, from[0]),
    /^Buried treasure, about \d+ blocks away\. Find it with the F3 pie chart: its chest shows under blockentities\./, 'tp mapless lands near a buried treasure');
  await t.sleep(2000);
  const found = [...t.server.logs().matchAll(MAPLESS)][seen];
  if (!check.ok(found, 'the mapless locate is logged')) return;
  const [cx, cy, cz, lx, , lz] = found.slice(1).map(Number);
  const away = Math.hypot(cx - lx, cz - lz);
  check.ok(away >= 15 && away <= 49, 'the landing is 16 to 48 blocks from the chest', away.toFixed(1));
  check.ok(await flows.startDrill(lead), 'the first step starts the treasure timer');

  // A buried chest only opens with air above it
  rcon(`execute at Pr1 run fill ${cx - 1} ${cy + 1} ${cz - 1} ${cx + 1} ${cy + 2} ${cz + 1} air`);
  rcon(`execute at Pr1 run tp Pr1 ${cx + 0.5} ${cy + 1} ${cz + 1.5}`);
  await t.sleep(2000);
  from = [lead.mark()];
  const chest = lead.raw.blockAt(new Vec3(cx, cy, cz));
  check.eq(chest && chest.name, 'chest', 'the target is the buried treasure chest');
  if (chest) await lead.raw.openContainer(chest).then(window => window.close());
  check.match(await lead.waitChat(/^Buried treasure: /, 10000, from[0]), /^Buried treasure: \d:\d\d\.\d{3}\s+New PB!/,
    'opening the chest finishes the drill with a PB');
}

async function insideDrills(t, lead, mate) {
  const { check, world } = t;
  const state = await lead.state(found => found.practice && found.practice.features);
  const feature = state && state.practice.features.find(found => found.id === 'stronghold inside');
  check.eq(feature && [feature.name, feature.goal], ['Portal room', 'reach the portal room'], 'the J menu lists the portal room drill');

  let from = [lead.mark(), mate.mark()];
  const first = await inside.locate(t, lead, '/srp practice tp stronghold inside');
  check.ok(first.intro, 'tp stronghold inside lands the party', first.chat && first.chat.join(' | '));
  await t.sleep(1000);
  check.golden('text/practice-tp-inside', { Pr1: lead.since(from[0]).map(t.scrub), Pr2: mate.since(from[1]).map(t.scrub) });
  const landed = await inside.checkLanding(t, lead, first, 'party drill');
  check.ok(world.items('Pr1').includes('ender_eye'), 'the stronghold kit is given');
  const mateAt = world.position('Pr2');
  check.ok(landed && world.dimension('Pr2') === world.dimension('Pr1') && Math.hypot(mateAt[0] - landed[0], mateAt[2] - landed[2]) < 3,
    'the party lands together inside the stronghold', `${landed} / ${mateAt}`);
  if (!first.landing) return;
  console.log(`       locate: ${first.chunks} chunks read in ${first.ms} ms, attempts ${first.attempts}`);

  check.ok(await flows.startDrill(lead), 'the first step starts the portal room timer');
  from = [lead.mark()];
  const room = await inside.enterRoom(t, lead, first);
  check.match(await lead.waitChat(/^Portal room: /, 10000, from[0]), /^Portal room: \d:\d\d\.\d{3}\s+New PB!/, 'entering the portal room finishes the drill with a PB');
  inside.checkRoom(t, first, room, 'party drill');

  from = [lead.mark()];
  lead.say('/srp practice retry');
  check.ok(await lead.waitChat(/^Retry: Portal room\./, 30000, from[0]), 'retry answers');
  await t.sleep(2000);
  const back = world.position('Pr1');
  check.ok(Math.hypot(back[0] - landed[0], back[2] - landed[2]) < 0.5 && Math.abs(back[1] - landed[1]) < 0.6,
    'retry returns to the same landing', `${back} vs ${landed}`);

  const facings = [world.yaw('Pr1').toFixed(1)];
  for (let i = 1; i <= 3; i++) {
    const spot = await inside.locate(t, lead, '/srp practice tp stronghold inside solo');
    if (!(await inside.checkLanding(t, lead, spot, `solo drill ${i}`))) continue;
    console.log(`       locate: ${spot.chunks} chunks read in ${spot.ms} ms, attempts ${spot.attempts}`);
    facings.push(world.yaw('Pr1').toFixed(1));
    from = [lead.mark()];
    inside.checkRoom(t, spot, await inside.enterRoom(t, lead, spot), `solo drill ${i}`);
    check.match(await lead.waitChat(/^Portal room: /, 10000, from[0]), /^Portal room: \d:\d\d\.\d{3}/, `solo drill ${i}: the portal room stops the timer`);
  }
  check.ok(new Set(facings).size >= 3, 'drills in a row face different ways', facings.join(' / '));
  const stayed = world.position('Pr2');
  check.ok(Math.hypot(stayed[0] - landed[0], stayed[2] - landed[2]) < 3, 'solo drills leave the party member behind', `${stayed} vs ${landed}`);
}
