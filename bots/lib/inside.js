// Helpers for the stronghold inside drill: landings, the portal room and the locate log.
const { Vec3 } = require('vec3');

const STRONGHOLD = new Set(['stone_bricks', 'mossy_stone_bricks', 'cracked_stone_bricks', 'chiseled_stone_bricks',
  'infested_stone_bricks', 'infested_mossy_stone_bricks', 'infested_cracked_stone_bricks', 'infested_chiseled_stone_bricks',
  'stone_brick_stairs', 'stone_brick_slab', 'mossy_stone_brick_stairs', 'mossy_stone_brick_slab', 'end_portal_frame']);
const AIR = new Set(['air', 'cave_air', 'void_air']);
const LOCATED = /Practice locate stronghold inside: found (-?\d+) -?\d+ (-?\d+), target (-?\d+) (-?\d+) (-?\d+), landing (-?\d+) (-?\d+) (-?\d+) \(([^)]+)\), attempts (\d+), (\d+) chunks read in (\d+) ms/g;
const INTRO = /^Portal room, about \d+ blocks away\. Find it with the F3 pie chart: its spawner shows under blockentities\./;

const locates = t => [...t.server.logs().matchAll(LOCATED)].map(m => ({
  start: [+m[1], +m[2]], target: [+m[3], +m[4], +m[5]], landing: [+m[6], +m[7], +m[8]], world: m[9],
  attempts: +m[10], chunks: +m[11], ms: +m[12],
}));

const flat = (a, b) => Math.hypot(a[0] - b[0], a[2] - b[2]);
// The starter staircase's inside is 3 by 3, starting 3 blocks into the chunk eyes lead to
const inStaircase = (coord, start) => {
  const offset = coord - (Math.floor(start / 16) * 16 + 3);
  return offset >= 0 && offset < 3;
};

/** Says the command and returns the locate it caused, once the intro arrives. */
async function locate(t, bot, command) {
  const seen = locates(t).length;
  const from = bot.mark();
  bot.say(command);
  const intro = await bot.waitChat(INTRO, 180000, from);
  if (!intro) return { intro: null, chat: bot.since(from) };
  for (let i = 0; i < 10; i++) {
    const all = locates(t);
    if (all.length > seen) return { ...all[all.length - 1], intro, chat: bot.since(from) };
    await t.sleep(500);
  }
  return { intro, chat: bot.since(from) };
}

async function blockName(bot, x, y, z) {
  for (let i = 0; i < 20; i++) {
    const block = bot.raw.blockAt(new Vec3(x, y, z));
    if (block) return block.name;
    await new Promise(resolve => setTimeout(resolve, 500));
  }
  return null;
}

/** Checks one landing; returns the player's position there. */
async function checkLanding(t, bot, spot, label) {
  const { check, world } = t;
  if (!check.ok(spot && spot.landing, `${label}: the drill lands`, spot && spot.chat && spot.chat.join(' | '))) return null;
  await t.sleep(2500);
  const [x, y, z] = spot.landing;
  const at = world.position(bot.name);
  check.ok(flat(at, [x + 0.5, 0, z + 0.5]) < 1 && Math.abs(at[1] - y) < 1, `${label}: the player stands at the landing`,
    `${at} vs ${spot.landing}`);
  check.ok(y < 60, `${label}: the landing is underground`, `y ${y}`);
  const column = [await blockName(bot, x, y - 1, z), await blockName(bot, x, y, z), await blockName(bot, x, y + 1, z)];
  check.ok(STRONGHOLD.has(column[0]) && AIR.has(column[1]) && AIR.has(column[2]),
    `${label}: a stronghold floor with two air blocks above`, column.join(', '));
  check.ok(inStaircase(x, spot.start[0]) && inStaircase(z, spot.start[1]), `${label}: the landing is in the starter staircase`,
    `${spot.landing} vs eyes at ${spot.start}`);
  return at;
}

/** Teleports into the room the locate aimed at; returns the frames and spawners found there. */
async function enterRoom(t, bot, spot) {
  const [x, y, z] = spot.target;
  t.rcon(`execute at ${bot.name} run tp ${bot.name} ${x + 0.5} ${y + 2} ${z + 0.5}`);
  await t.sleep(3000);
  const near = name => bot.raw.findBlocks({ matching: block => block.name === name, maxDistance: 16, count: 20 });
  return { frames: near('end_portal_frame'), spawners: near('spawner') };
}

function checkRoom(t, spot, room, label) {
  const { check } = t;
  check.eq(room.frames.length, 12, `${label}: the target is in a portal room with 12 frames`);
  // Dungeons and mineshafts often sit near the room, so look only close to the target
  const [tx, , tz] = spot.target;
  const close = room.spawners.filter(block => Math.hypot(block.x - tx, block.z - tz) <= 8);
  check.ok(close.length === 1, `${label}: the portal room spawner is near the target`,
    room.spawners.map(block => `${block.x} ${block.y} ${block.z}`).join(', '));
  const [x, , z] = spot.landing;
  const nearest = Math.min(...room.frames.map(frame => Math.hypot(frame.x - x, frame.z - z)));
  check.ok(nearest >= 12, `${label}: the landing is outside the portal room`, `${nearest.toFixed(1)} blocks`);
}

module.exports = { locate, checkLanding, enterRoom, checkRoom, locates };
