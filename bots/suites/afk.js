// AFK with a one-minute timeout: the warning, a paused solo run, and a battle that ends.
const flows = require('../lib/flows');

module.exports = async t => {
  const { check } = t;
  const solo = await t.join('Afk1');
  // The warning may come during the countdown
  let from = solo.mark();
  await flows.start(solo);
  check.match(await solo.waitChat(/inactive/, 30000, from), /^You’ve been inactive\. Move within a minute/, 'an idle runner is warned');
  check.match(await solo.waitChat(/idle/, 90000, from), /^Afk1 has been idle, so the run is paused\./, 'an idle solo run pauses');
  await t.sleep(1000);
  // The warning was checked above; its place among the start lines varies
  check.golden('text/afk-solo', solo.since(from).filter(line => !/inactive/.test(line)).map(t.scrub));
  check.golden('state/afk-solo-paused', t.normalize(await solo.state(state => state.run)));
  await solo.run('/srp surrender');
  await flows.waitLobby('Afk1');

  const a = await t.join('Afk2');
  const b = await t.join('Afk3');
  await a.run('/srp battle request Afk3');
  const titles = b.titles.length;
  b.say('/srp battle accept');
  if (!(await b.waitTitle(/^GO!/, 180000, titles))) throw new Error('battle did not start');
  from = [a.mark(), b.mark()];
  check.ok(await flows.waitLobby('Afk2', 120000), 'an idle battle ends');
  await flows.waitLobby('Afk3', 20000);
  await t.sleep(1500);
  check.golden('text/afk-battle', { Afk2: a.since(from[0]).map(t.scrub), Afk3: b.since(from[1]).map(t.scrub) });
};
