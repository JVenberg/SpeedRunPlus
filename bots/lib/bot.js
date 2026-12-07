// Offline-mode mineflayer bots that record chat, titles and srp:state pushes.
const mineflayer = require('mineflayer');
const { Vec3 } = require('vec3');
const server = require('./server');

const sleep = server.sleep;
const plain = component => {
  if (typeof component === 'string') {
    try {
      return plain(JSON.parse(component));
    } catch (error) {
      return component.replace(/§./g, '');
    }
  }
  if (!component || typeof component !== 'object') return String(component ?? '');
  const own = component.text ?? component.translate ?? '';
  return (String(own) + (component.extra || []).map(plain).join('')).replace(/§./g, '');
};

class Bot {
  constructor(name, raw) {
    this.name = name;
    this.raw = raw;
    this.chat = [];
    this.titles = [];
    this.coded = [];
    this.json = [];
    this.actionbar = [];
    this.states = [];
    raw.on('message', (message, position) => {
      const text = message.toString();
      if (position === 'game_info') this.actionbar.push(text);
      else if (!/joined the game|left the game/.test(text)) {
        this.chat.push(text);
        this.coded.push(message.toMotd());
        this.json.push(message.json);
      }
    });
    raw.on('title', text => this.titles.push(plain(text)));
    raw._client.on('custom_payload', packet => {
      if (packet.channel === 'srp:state') this.states.push(JSON.parse(packet.data.toString('utf8')));
    });
  }

  mark() {
    return this.chat.length;
  }

  since(mark) {
    return this.chat.slice(mark);
  }

  /** Chat lines after the mark with their § colour codes. */
  codedSince(mark) {
    return this.coded.slice(mark);
  }

  /** Raw chat components after the mark, for checking click and hover events. */
  jsonSince(mark) {
    return this.json.slice(mark);
  }

  say(text) {
    this.raw.chat(text);
  }

  /** The first chat line after the mark matching the pattern, or null on timeout. */
  async waitChat(pattern, ms = 15000, from = this.mark()) {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      const hit = this.chat.slice(from).find(line => pattern.test(line));
      if (hit) return hit;
      await sleep(150);
    }
    return null;
  }

  async waitTitle(pattern, ms = 15000, from = this.titles.length) {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      const hit = this.titles.slice(from).find(line => pattern.test(line));
      if (hit) return hit;
      await sleep(150);
    }
    return null;
  }

  /** Says a command and collects the chat lines that follow within the quiet window. */
  async run(text, quietMs = 1200) {
    const from = this.mark();
    this.say(text);
    let seen = from;
    let quietSince = Date.now();
    const end = Date.now() + 15000;
    while (Date.now() < end && Date.now() - quietSince < quietMs) {
      await sleep(100);
      if (this.chat.length !== seen) {
        seen = this.chat.length;
        quietSince = Date.now();
      }
    }
    return this.since(from);
  }

  lastState() {
    return this.states[this.states.length - 1];
  }

  /** Asks for a fresh srp:state and waits for one that passes the check. */
  async state(check = () => true, ms = 10000) {
    const from = this.states.length;
    this.raw._client.write('custom_payload', { channel: 'srp:query', data: Buffer.alloc(0) });
    const end = Date.now() + ms;
    while (Date.now() < end) {
      const hit = this.states.slice(from).reverse().find(check);
      if (hit) return hit;
      await sleep(150);
    }
    return null;
  }

  async tab(text) {
    const matches = await this.raw.tabComplete(text, true, false, 5000).catch(() => []);
    return matches.map(match => (typeof match === 'string' ? match : match.match)).sort();
  }

  async click(x, y, z) {
    const block = this.raw.blockAt(new Vec3(x, y, z));
    if (!block) throw new Error(`${this.name}: no block at ${x} ${y} ${z}`);
    await this.raw.lookAt(block.position.offset(0.5, 0.5, 0.5), true);
    await this.raw.activateBlock(block);
  }

  async walk(ms) {
    this.raw.setControlState('forward', true);
    await sleep(ms);
    this.raw.setControlState('forward', false);
  }

  async quit() {
    if (!this.raw.player) return;
    const gone = new Promise(resolve => this.raw.once('end', resolve));
    this.raw.quit();
    await Promise.race([gone, sleep(3000)]);
    await sleep(500);
  }
}

function join(name) {
  const raw = mineflayer.createBot({
    host: '127.0.0.1', port: server.PORT, username: name, version: '1.16.1', auth: 'offline', checkTimeoutInterval: 240000, hideErrors: true,
  });
  const bot = new Bot(name, raw);
  raw.on('error', error => console.log(`  [${name} error] ${error.message}`));
  raw.on('kicked', reason => console.log(`  [${name} kicked] ${plain(reason)}`));
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`${name} did not spawn`)), 60000);
    raw.once('spawn', async () => {
      clearTimeout(timer);
      raw._client.write('custom_payload', { channel: 'minecraft:register', data: Buffer.from('srp:state\0srp:query') });
      await sleep(1500);
      resolve(bot);
    });
  });
}

module.exports = { join, plain, Vec3 };
