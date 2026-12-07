// Assisted triangulation: first-eye hint, a second throw, recalculation and reset.
const flows = require('../lib/flows');

const AFK = /inactive/;
const clicks = component => [component?.clickEvent?.value, ...(component?.extra || []).flatMap(clicks)]
  .filter(Boolean);
// Numbers, signs and ratings depend on where the eyes land
const digits = line => line.replace(/-?\d+/g, '#').replace(/\(\w+( - [^)]*)?\)/g, '(<rating>)');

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
  return bot.since(from).filter(line => !AFK.test(line)).map(digits);
}

module.exports = async t => {
  const { check } = t;
  const bot = await t.join('Ey1');
  await flows.start(bot, '/srp start village');
  check.golden('text/eyes-first', await throwEye(t, bot));
  t.rcon('execute as Ey1 at Ey1 run tp Ey1 ~300 ~ ~');
  t.rcon('execute as Ey1 at Ey1 run spreadplayers ~ ~ 0 1 false Ey1');
  await t.sleep(3000);
  const fromSecond = bot.mark();
  const second = await throwEye(t, bot);
  check.has(second, /Stronghold located|Triangulation failed/, 'a second throw from elsewhere triangulates', second.join(' | '));
  check.ok(bot.jsonSince(fromSecond).flatMap(clicks).includes('/srp triangulation reset'),
    'the triangulation result has a reset button');
  t.rcon('execute as Ey1 at Ey1 run tp Ey1 ~ ~ ~300');
  t.rcon('execute as Ey1 at Ey1 run spreadplayers ~ ~ 0 1 false Ey1');
  await t.sleep(3000);
  check.has(await throwEye(t, bot), /Recalculating the stronghold location/, 'a third throw recalculates');
  check.golden('text/eyes-reset', (await bot.run('/srp triangulation reset')).filter(line => !AFK.test(line)));
  check.golden('text/eyes-after-reset', await throwEye(t, bot));
  await bot.run('/srp surrender');
  await flows.waitLobby('Ey1');
};
