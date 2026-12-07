// Coop parties: invites, refusals, expiry, shared run and splits, here, leave, pause, finish.
const flows = require('../lib/flows');

const scrubbed = (t, lines) => lines.map(t.scrub);

module.exports = async t => {
  const { check, world, rcon } = t;
  const lead = await t.join('Co1');
  const mate = await t.join('Co2');
  const third = await t.join('Co3');

  let from = { lead: lead.mark(), mate: mate.mark(), third: third.mark() };
  await lead.run('/srp coop request Co2');
  await mate.run('/srp coop accept');
  await lead.run('/srp coop request Co3');
  await third.run('/srp coop decline');
  await t.sleep(500);
  check.golden('text/coop-invites', {
    Co1: scrubbed(t, lead.since(from.lead)), Co2: scrubbed(t, mate.since(from.mate)), Co3: scrubbed(t, third.since(from.third)),
  });

  const refusals = {
    memberInvites: (await mate.run('/srp coop request Co3')).map(t.scrub),
    targetInParty: (await third.run('/srp coop request Co2')).map(t.scrub),
    alreadyInParty: (await mate.run('/srp coop accept')).map(t.scrub),
    acceptNothing: (await third.run('/srp coop accept')).map(t.scrub),
    declineNothing: (await third.run('/srp coop decline')).map(t.scrub),
  };
  await lead.run('/srp coop request Co3');
  refusals.pending = (await lead.run('/srp coop request Co3')).map(t.scrub);
  await third.run('/srp coop decline');
  await t.sleep(500);
  check.golden('text/coop-refusals', refusals);

  from = { lead: lead.mark(), third: third.mark() };
  await lead.run('/srp coop request Co3');
  await t.sleep(11500);
  check.golden('text/coop-expiry', { Co1: scrubbed(t, lead.since(from.lead)), Co3: scrubbed(t, third.since(from.third)) });
  check.golden('state/coop-party-leader', t.normalize(await lead.state(state => state.party)));
  check.golden('state/coop-party-member', t.normalize(await mate.state(state => state.party)));
  check.golden('text/coop-member-start', (await mate.run('/srp start')).map(t.scrub));

  from = { lead: lead.mark(), mate: mate.mark() };
  await flows.startUntilCountdown(lead, '/srp start mapless');
  const before = world.position('Co2');
  await mate.walk(800);
  check.eq(world.position('Co2').map(Math.round), before.map(Math.round), 'the countdown freezes every member');
  check.match(await mate.waitTitle(/^GO!/, 30000, 0), /^GO!/, 'members get GO too');
  await t.sleep(1500);
  const leadWorld = world.dimension('Co1');
  check.match(leadWorld, /^srp-overworld-/, 'the leader is in the run world');
  check.eq(world.dimension('Co2'), leadWorld, 'members share the leader\'s world');
  check.golden('state/coop-running', t.normalize(await mate.state(state => state.where === 'running')));

  from = { lead: lead.mark(), mate: mate.mark() };
  rcon('advancement grant Co2 only minecraft:story/enter_the_nether');
  check.match(await lead.waitChat(/\[Split\]/, 5000, from.lead), /^\[Split\] Nether/, 'a member\'s advancement splits for the team');
  await mate.run('/srp here fortress over here');
  check.has(lead.since(from.lead), /fortress over here/, 'here shares the spot with the team');
  await t.sleep(500);
  check.golden('text/coop-split-here', { Co1: scrubbed(t, lead.since(from.lead)), Co2: scrubbed(t, mate.since(from.mate)) });

  from = { lead: lead.mark(), mate: mate.mark() };
  await mate.run('/srp pause');
  await t.sleep(500);
  check.golden('state/coop-paused', t.normalize(await lead.state(state => state.run)));
  await lead.run('/srp resume');
  await lead.waitTitle(/^GO!/, 10000, 0);
  await t.sleep(500);
  check.golden('text/coop-pause-resume', { Co1: scrubbed(t, lead.since(from.lead)), Co2: scrubbed(t, mate.since(from.mate)) });

  from = { lead: lead.mark(), mate: mate.mark(), third: third.mark() };
  await lead.run('/srp coop request Co3');
  await third.run('/srp coop accept');
  await t.sleep(500);
  check.golden('text/coop-invite-during-run', { Co1: scrubbed(t, lead.since(from.lead)), Co3: scrubbed(t, third.since(from.third)) });

  from = { lead: lead.mark(), mate: mate.mark() };
  await mate.run('/srp leave');
  check.ok(await flows.waitLobby('Co2'), 'a member who leaves goes to the lobby');
  await t.sleep(500);
  check.golden('text/coop-leave', { Co1: scrubbed(t, lead.since(from.lead)), Co2: scrubbed(t, mate.since(from.mate)) });

  from = { lead: lead.mark(), mate: mate.mark() };
  const titles = lead.titles.length;
  await flows.finish('Co1');
  check.match(await lead.waitTitle(/./, 5000, titles), /./, 'the end portal finishes the coop run');
  check.ok(await flows.waitLobby('Co1', 20000), 'the team is back in the lobby');
  await t.sleep(1500);
  check.golden('text/coop-finish', { Co1: scrubbed(t, lead.since(from.lead)), Co2: scrubbed(t, mate.since(from.mate)) });
  check.match(t.server.file('plugins/SRP/splits.yml'), /players:\n\s+- Co1\n\s+- Co2\n(\s+.*\n)*?\s+pb:\n(\s+\w+: \d+\n)*?\s+FINISH: \d+/, 'splits.yml stores the team PB');
  check.golden('text/coop-pb', (await lead.run('/srp pb')).map(t.scrub));
  check.golden('state/coop-after', t.normalize(await lead.state(state => state.where === 'lobby')));
  await lead.run('/srp coop leave');
  await mate.run('/srp coop leave');
  await third.run('/srp coop leave');
};
