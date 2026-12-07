// First join, help, guide book, tab completion, command errors and the lobby menu state.
const nbt = require('prismarine-nbt');

const HELP = ['/srp', '/srp help', '/srp solo', '/srp coop', '/srp battle'];
const TAB = ['/srp ', '/srp s', '/srp solo ', '/srp coop ', '/srp battle ', '/srp start ', '/srp start village ', '/srp view ',
  '/srp wp ', '/srp coop request ', '/srp practice ', '/srp practice tp ', '/srp practice tp bastion ', '/srp practice tp stronghold ',
  '/srp practice kit ', '/srp practice reset ', '/srp practice retry ', '/srp practice rebuild ', '/srp triangulation ',
  '/srp parkour ', '/srp admin '];
const LOBBY_REPLIES = ['/srp pause', '/srp resume', '/srp surrender', '/srp stop', '/srp leave', '/srp reset', '/srp here x',
  '/srp wp a', '/srp view', '/srp view timer', '/srp view full', '/srp pb', '/srp coop pb', '/srp start nonsense',
  '/srp start village nonsense', '/srp coop accept', '/srp coop decline', '/srp battle accept', '/srp coop leave',
  '/srp coop request Newbie', '/srp practice leave', '/srp practice retry', '/srp practice bring', '/srp practice pb',
  '/srp practice info', '/srp parkour quit', '/srp triangulation reset', '/srp admin help', '/srp nonsense'];
const COMMAND_ERRORS = ['/srp coop request', '/srp coop request Nobody', '/srp view nonsense', '/srp solo nonsense',
  '/srp solo pause extra', '/srp pb extra', '/srp help extra', '/srp triangulation', '/srp triangulation nonsense',
  '/srp practice nonsense', '/srp practice tp', '/srp practice kit', '/srp practice retry nonsense', '/srp SOLO pb',
  '/srp admin seed village 5', '/srp practice reset yes extra', '/srp practice retry solo extra', '/srp start a b c',
  '/srp solo request', '/srp parkour'];
const OP_ERRORS = ['/srp admin', '/srp admin nonsense', '/srp admin seed', '/srp admin seed nonsense 1',
  '/srp admin seed village 99', '/srp admin seed village x', '/srp admin stop Nobody', '/srp admin podium',
  '/srp admin practice', '/srp admin practice unload', '/srp admin podium load extra',
  '/srp admin seed village 5 extra', '/srp admin stop Admin1 extra', '/srp admin hub'];
const CONSOLE = ['srp help', 'srp start', 'srp admin help', 'srp admin practice list', 'srp nonsense'];
const TAB_EDGES = ['/srp SO', '/srp solo', '/srp start VIL', '/srp wp remove x', '/srp view f', '/srp coop request N',
  '/srp practice tp nonsense ', '/srp practice retry solo ', '/srp help ', '/srp solo pause '];
const OP_TAB_EDGES = ['/srp admin seed village 1', '/srp admin seed VILLAGE ', '/srp admin seed nonsense ',
  '/srp admin stop Admin1 '];
const OP_TAB = ['/srp ', '/srp admin ', '/srp admin practice ', '/srp admin podium ', '/srp admin seed ', '/srp admin seed village ',
  '/srp admin hub ', '/srp admin stop '];

async function replies(bot, commands) {
  const out = {};
  for (const command of commands) {
    const from = bot.mark();
    await bot.run(command);
    out[command] = bot.codedSince(from);
  }
  return out;
}

async function tabs(bot, inputs) {
  const out = {};
  for (const input of inputs) out[input] = await bot.tab(input);
  return out;
}

function guideBook(bot) {
  const item = bot.raw.inventory.slots.find(slot => slot && slot.name === 'written_book');
  if (!item) return null;
  const tag = nbt.simplify(item.nbt);
  return { slot: item.slot, title: tag.title, author: tag.author, pages: tag.pages };
}

module.exports = async t => {
  const { check, world } = t;
  const newbie = await t.join('Newbie');
  const arrival = world.hub(0.5, 1, -12.5);
  const [x, y, z] = world.position('Newbie');
  check.ok(Math.abs(x - arrival.x) < 1.5 && Math.abs(y - arrival.y) < 1.5 && Math.abs(z - arrival.z) < 1.5,
    'first-time player lands at the hub arrival', `at ${x},${y},${z}, arrival ${JSON.stringify(arrival)}`);
  check.eq(world.gamemode('Newbie'), 2, 'lobby players are in adventure mode');
  check.golden('text/guide', guideBook(newbie), 'guide book in slot 0 matches');
  check.golden('text/help', await replies(newbie, HELP));
  check.golden('text/tab', await tabs(newbie, TAB));
  check.golden('state/lobby', t.normalize(await newbie.state(state => state.where === 'lobby')));

  check.golden('text/lobby-replies', await replies(newbie, LOBBY_REPLIES));

  const op = await t.join(t.server.OP);
  check.golden('text/admin-help', await replies(op, ['/srp admin help']));
  check.golden('text/tab-op', await tabs(op, OP_TAB));
  check.golden('text/admin-replies', await replies(op, ['/srp admin practice list', '/srp admin podium load',
    '/srp admin podium unload', '/srp admin podium load', '/srp admin stop', '/srp admin practice unload nope',
    '/srp admin practice delete nope']));
  check.golden('text/command-errors', await replies(newbie, COMMAND_ERRORS));
  check.golden('text/op-command-errors', await replies(op, OP_ERRORS));
  check.golden('text/tab-edges', { newbie: await tabs(newbie, TAB_EDGES), op: await tabs(op, OP_TAB_EDGES) });
  check.golden('text/console-replies', Object.fromEntries(CONSOLE.map(command => [command, t.rcon(command)])));
};
