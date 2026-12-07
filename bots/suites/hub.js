// Lobby hub: station signs, protection, parkour and rebuilds.
const STATIONS = [
  ['solo', [-12.5, 1, -4.5, 90], [-14, 2, -5]],
  ['coop', [-12.5, 1, 5.5, 90], [-14, 2, 5]],
  ['battle', [13.5, 1, -4.5, -90], [14, 2, -5]],
  ['guide', [13.5, 1, 5.5, -90], [14, 2, 5]],
  ['help', [-0.5, 1, -9.5, 0], [-1, 2, -7]],
  ['records', [-12.5, 1, 2.5, 90], [-14, 4, 2]],
  ['parkour-board', [17.5, 1, -0.5, 180], [17, 2, -2]],
  ['welcome', [0.5, 1, -9.5, 0], [0, 3, -7]],
];

const SIGNS = [[-14, 2, -5], [-14, 2, 5], [14, 2, -5], [14, 2, 5], [-1, 2, -7], [0, 3, -7], [1, 3, -7], [0, 2, 12], [0, 3, 12],
  [-14, 4, 2], [-14, 3, 2], [-14, 2, 0], [16, 2, -2], [17, 2, -2], [18, 2, -2], [-3, 2, 13], [3, 2, 13], [-7, 2, 13]];

async function clickStation(t, bot, stand, sign) {
  t.world.tpHub(bot.name, ...stand, 0);
  await t.sleep(1200);
  const from = bot.mark();
  const at = t.world.hub(...sign);
  await bot.click(at.x, at.y, at.z);
  await t.sleep(2000);
  return bot.codedSince(from);
}

async function stepOnto(t, bot, x, y, z) {
  const at = t.world.hub(x, y, z);
  await bot.raw.lookAt(new (require('vec3').Vec3)(at.x + 0.5, at.y + 1.6, at.z + 0.5), true);
  await bot.walk(450);
  await t.sleep(700);
}

const near = (actual, expected) => actual.every((value, i) => Math.abs(value - expected[i]) < 1.2);

async function stations(t, bot) {
  const { check, world } = t;
  const replies = {};
  for (const [name, stand, sign] of STATIONS) replies[name] = await clickStation(t, bot, stand, sign);
  check.golden('text/hub-stations', replies);
  check.ok(world.items(bot.name)[0] === 'written_book', 'guide station keeps the guide book in the kit');
  const from = bot.mark();
  t.world.tpHub(bot.name, -12.5, 1, -4.5, 90, 0);
  await t.sleep(1000);
  const solo = world.hub(-14, 2, -5);
  await bot.click(solo.x, solo.y, solo.z);
  await bot.click(solo.x, solo.y, solo.z);
  await t.sleep(2000);
  check.eq(bot.since(from).filter(line => /Solo run/.test(line)).length, 1, 'a second click inside the cooldown does nothing');
  check.golden('text/hub-signs', SIGNS.map(sign => world.signLines(...Object.values(world.hub(...sign)))));
  check.golden('text/hub-labels', t.rcon('execute if entity @e[type=armor_stand]'));
}

async function protection(t, bot, op) {
  const { check, world, rcon } = t;
  const { Vec3 } = require('vec3');
  rcon(`gamemode survival ${bot.name}`);
  rcon(`give ${bot.name} dirt 4`);
  world.tpHub(bot.name, 4.5, 1, -10.5, 0, 60);
  await t.sleep(1500);
  const floor = world.hub(4, 0, -9);
  const block = `${floor.x} ${floor.y} ${floor.z}`;
  await bot.raw.dig(bot.raw.blockAt(new Vec3(floor.x, floor.y, floor.z)), true).catch(() => {});
  await t.sleep(1000);
  check.ok(world.passes(`execute unless block ${block} air`), 'a player cannot break the plaza floor');
  const dirt = bot.raw.inventory.items().find(item => item.name === 'dirt');
  if (dirt) {
    await bot.raw.equip(dirt, 'hand').catch(() => {});
    await bot.raw.placeBlock(bot.raw.blockAt(new Vec3(floor.x, floor.y, floor.z)), new Vec3(0, 1, 0)).catch(() => {});
  }
  await t.sleep(1000);
  check.ok(world.passes(`execute if block ${floor.x} ${floor.y + 1} ${floor.z} air`), 'a player cannot build on the plaza');
  world.tpHub(bot.name, 7.5, 1, -1.5, 0, 30);
  await t.sleep(1000);
  const trapdoor = world.hub(8, 1, 0);
  await bot.click(trapdoor.x, trapdoor.y, trapdoor.z).catch(() => {});
  await t.sleep(800);
  check.ok(world.passes(`execute if block ${trapdoor.x} ${trapdoor.y} ${trapdoor.z} dark_oak_trapdoor[open=true]`), 'bench trapdoors cannot be flipped');
  world.tpHub(bot.name, -11.5, 1, -5.5, 90, 20);
  await t.sleep(1000);
  const pot = world.hub(-13, 1, -6);
  await bot.click(pot.x, pot.y, pot.z).catch(() => {});
  await t.sleep(800);
  check.ok(world.passes(`execute if block ${pot.x} ${pot.y} ${pot.z} potted_azure_bluet`), 'flower pots keep their flower');
  rcon(`effect give ${bot.name} minecraft:instant_damage 1 0`);
  await t.sleep(800);
  check.eq(Number(world.entity(bot.name, 'Health').replace('f', '')), 20, 'players take no damage in the hub');

  rcon(`gamemode creative ${op.name}`);
  world.tpHub(op.name, 4.5, 1, -10.5, 0, 60);
  await t.sleep(1500);
  await op.raw.dig(op.raw.blockAt(new Vec3(floor.x, floor.y, floor.z)), true).catch(() => {});
  await t.sleep(1000);
  check.ok(world.passes(`execute if block ${block} air`), 'an op in creative can build');
  rcon(`gamemode adventure ${op.name}`);
  rcon(`gamemode adventure ${bot.name}`);
  rcon(`clear ${bot.name} dirt`);
  const rebuild = async () => {
    const from = op.mark();
    op.say('/srp admin hub rebuild');
    await op.waitChat(/^Lobby hub built/, 120000, from);
    return op.since(from);
  };
  const rebuilt = await rebuild();
  check.has(rebuilt, /^Building the lobby hub at -?\d+, -?\d+, -?\d+\.\.\.$/, 'hub rebuild starts');
  check.has(rebuilt, /^Lobby hub built in [\d.]+s \([1-9]\d* blocks changed\)\.$/, 'hub rebuild reports what it changed');
  check.ok(world.passes(`execute unless block ${block} air`), 'hub rebuild restores the broken block');
  check.has(await rebuild(), /^Lobby hub built in [\d.]+s \(0 blocks changed\)\.$/, 'a second rebuild changes nothing');
  check.has(await bot.run('/srp admin hub rebuild'), /permission/, 'hub rebuild needs op or srp.admin');
}

async function parkour(t, bot) {
  const { check, world } = t;
  const relative = () => {
    const origin = world.hubOrigin();
    const [x, y, z] = world.position(bot.name);
    return [x - origin.x, y - origin.y, z - origin.z];
  };
  world.tpHub(bot.name, 17.5, 1, 0.5, -90, 0);
  await t.sleep(1200);
  let from = bot.mark();
  await stepOnto(t, bot, 18, 1, 0);
  check.match(await bot.waitChat(/Parkour started/, 3000, from), /^Parkour started\. Fall and you go back to your last checkpoint\.$/, 'gold plate starts the parkour');
  world.tpHub(bot.name, 17.5, 2, 4.5, 0, 0);
  await t.sleep(800);
  from = bot.mark();
  await stepOnto(t, bot, 17, 2, 5);
  check.match(await bot.waitChat(/checkpoint/, 3000, from), /^Reach every checkpoint first \(0\/2\)\.$/, 'finish needs every checkpoint');
  world.tpHub(bot.name, 29.5, 3, -6.5, 180, 0);
  await t.sleep(1000);
  from = bot.mark();
  await stepOnto(t, bot, 30, 3, -7);
  check.match(await bot.waitChat(/Checkpoint 1/, 3000, from), /^Checkpoint 1 at \d:\d\d\.\d{3}$/, 'checkpoint 1');
  world.tpHub(bot.name, 25.5, 1, 0.5, 0, 0);
  await t.sleep(2500);
  check.ok(near(relative(), [29.5, 3, -5.5]), 'falling returns to checkpoint 1', relative());
  world.tpHub(bot.name, 29.5, 5, 6.5, -90, 0);
  await t.sleep(1000);
  from = bot.mark();
  await stepOnto(t, bot, 31, 5, 7);
  check.match(await bot.waitChat(/Checkpoint 2/, 3000, from), /^Checkpoint 2 at /, 'checkpoint 2');
  world.tpHub(bot.name, 17.5, 2, 4.5, 0, 0);
  await t.sleep(800);
  from = bot.mark();
  await stepOnto(t, bot, 17, 2, 5);
  check.match(await bot.waitChat(/Parkour done/, 3000, from), /^Parkour done in \d:\d\d\.\d{3} New best!$/, 'finishing records a new best');
  await t.sleep(1000);
  const board = world.signLines(...Object.values(world.hub(17, 2, -2)));
  check.match(board[1], new RegExp(`^1 ${bot.name} \\d+:\\d\\d\\.\\d$`), 'parkour board lists the best time', board);
  check.match(t.server.file('plugins/SRP/parkour.yml'), new RegExp(`name: ${bot.name}\\s+best: \\d+`), 'parkour.yml stores the best');
  world.tpHub(bot.name, 17.5, 1, 0.5, -90, 0);
  await t.sleep(1000);
  await stepOnto(t, bot, 18, 1, 0);
  from = bot.mark();
  world.tpHub(bot.name, 0.5, 1, -12.5, 0, 0);
  check.match(await bot.waitChat(/cancelled/, 3000, from), /^Parkour cancelled\.$/, 'leaving the course cancels');
  world.tpHub(bot.name, 17.5, 1, 0.5, -90, 0);
  await t.sleep(1000);
  await stepOnto(t, bot, 18, 1, 0);
  check.eq(await bot.run('/srp parkour quit'), ['Parkour cancelled.'], '/srp parkour quit cancels');
  check.eq(await bot.run('/srp parkour quit'), ["You're not on the parkour."], 'quitting twice says so');
  world.tpHub(bot.name, 25.5, 1, 3.5, 0, 0);
  await t.sleep(2500);
  check.ok(near(relative(), [17.5, 1, 0.5]), 'falling with no attempt goes to the start', relative());
}

module.exports = async t => {
  const bot = await t.join('Hubber');
  const op = await t.join(t.server.OP);
  await stations(t, bot);
  await protection(t, bot, op);
  await parkour(t, bot);
};
