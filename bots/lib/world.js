// Reads player and block state over RCON, and maps hub-relative positions to the lobby world.
const { rcon, file } = require('./server');

const entity = (who, field) => rcon(`data get entity ${who} ${field}`).replace(/^.*entity data: /, '');
const dimension = who => entity(who, 'Dimension').replace(/"/g, '').replace('minecraft:', '');
const gamemode = who => Number(entity(who, 'playerGameType'));
const position = who => entity(who, 'Pos').replace(/[d[\]]/g, '').split(',').map(Number);
const yaw = who => Number(entity(who, 'Rotation[0]').replace(/f$/, ''));
const items = who => (entity(who, 'Inventory').match(/id: "minecraft:[a-z_]+"/g) || []).map(id => id.slice(15, -1));
const passes = command => /Test passed/.test(rcon(command));
const hasAdvancement = (who, key) => passes(`execute if entity @a[name=${who},advancements={minecraft:${key}=true}]`);
const worlds = () => rcon('mv list');
const runWorld = (kind, uuid) => (worlds().match(new RegExp(`srp-${kind}-${uuid || '[0-9a-f-]{36}'}(_\\d+)?`)) || [])[0];

/** The UUID an offline-mode server gives a player name. */
function offlineUuid(name) {
  const hash = require('crypto').createHash('md5').update(`OfflinePlayer:${name}`).digest();
  hash[6] = (hash[6] & 0x0f) | 0x30;
  hash[8] = (hash[8] & 0x3f) | 0x80;
  const hex = hash.toString('hex');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

/** A UUID as the int array NBT expects, e.g. for an item Owner. */
function uuidNbt(name) {
  const hex = offlineUuid(name).replace(/-/g, "");
  return `[I;${[0, 8, 16, 24].map(i => Buffer.from(hex.slice(i, i + 8), "hex").readInt32BE(0)).join(",")}]`;
}

function hubOrigin() {
  const text = file('plugins/SRP/hub.yml') || '';
  const read = axis => Number((text.match(new RegExp(`\\b${axis}: (-?\\d+)`)) || [])[1]);
  return { x: read('x'), y: read('y'), z: read('z') };
}

const hub = (x, y, z) => {
  const origin = hubOrigin();
  return { x: origin.x + x, y: origin.y + y, z: origin.z + z };
};

const tpHub = (who, x, y, z, yaw = 0, pitch = 0) => {
  const at = hub(x, y, z);
  return rcon(`tp ${who} ${at.x} ${at.y} ${at.z} ${yaw} ${pitch}`);
};

/** The four text lines of a sign, colour codes removed. */
function signLines(x, y, z) {
  const raw = rcon(`data get block ${x} ${y} ${z}`);
  return [1, 2, 3, 4].map(n => {
    const match = raw.match(new RegExp(`Text${n}: '((?:[^'\\\\]|\\\\.)*)'`));
    if (!match) return '';
    try {
      const component = JSON.parse(match[1].replace(/\\'/g, "'"));
      const flat = node => (node.text || '') + (node.extra || []).map(flat).join('');
      return flat(component);
    } catch (error) {
      return match[1];
    }
  });
}

module.exports = { offlineUuid, uuidNbt, entity, dimension, gamemode, position, yaw, items, passes, hasAdvancement, worlds, runWorld, hubOrigin, hub, tpHub, signLines };
