![SRP Logo](https://raw.githubusercontent.com/Fx-Costa/SpeedRunPlus/main/.config/resources/banner.png)

[![Modrinth](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/available/modrinth_vector.svg)](https://modrinth.com/plugin/speedrunplus)
[![Hangar](https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy/available/hangar_vector.svg)](https://hangar.papermc.io/Fx-Costa/SpeedRunPlus)
[![Spigot](https://raw.githubusercontent.com/intergrav/devins-badges/refs/heads/v3/assets/cozy/available/spigot_vector.svg)](https://www.spigotmc.org/resources/speedrun.130642/)

[![Release](https://img.shields.io/github/v/release/Fx-Costa/SpeedRunPlus)](https://github.com/Fx-Costa/SpeedRunPlus/releases/latest)

# SpeedRun+

**SpeedRun+** (_SpeedRunPlus_) is a plugin for Minecraft (1.16.1) multiplayer servers which provides several speedrun-related
game modes to your server. **SpeedRun+** manages isolated, temporary worlds when speedrunning and supplies a range
of quality of life utilities such as: In-game timers, AFK detection, leaderboards, filtered seeds, and more. Game modes include:

- **Solo** - A classic single-player speedrun where you aim to defeat the Ender Dragon in the shortest time possible.
- **Battles** - A race in identical worlds, each player in their own: challenge one player to a 1v1, or start a battle for your whole party. The first to defeat the Ender Dragon wins; in battles of three or more, the rest keep racing for places.
- **Co-op** - A cooperative speedrun for up to two players sharing the same world. The run ends when the team defeats the Ender Dragon together.

With more coming!

A great solution for providing fun and competitive game modes to a proxy-based server network
([Velocity](https://github.com/PaperMC/Velocity) / [BungeeCord](https://github.com/SpigotMC/BungeeCord))
or simply on a _1.16.1_-native server!

---

## 🖼️ Preview

<p align="center">
  <img src="https://raw.githubusercontent.com/Fx-Costa/SpeedRunPlus/main/.config/resources/solo-preview.png"
    width="400" alt="Solo preview" />
</p>

<p align="center">
  <img src="https://raw.githubusercontent.com/Fx-Costa/SpeedRunPlus/main/.config/resources/battle-preview.png"
    width="400" alt="Battle preview" />
  <img src="https://raw.githubusercontent.com/Fx-Costa/SpeedRunPlus/main/.config/resources/coop-preview.png"
    width="400" alt="Battle preview" />
</p>

## 🖥️ Installation

> ⚠️ **SpeedRun+** does not support Minecraft Bedrock servers.
> **SpeedRun+** works on a Bukkit server such as [Spigot](https://www.spigotmc.org/) or [Paper](https://papermc.io/).

1. Download the plugin from your favorite platform
    - [GitHub - **SpeedRun+**](https://github.com/Fx-Costa/SpeedRunPlus/releases/latest)
    - [Modrinth - **SpeedRun+**](https://modrinth.com/plugin/speedrunplus)
    - [Hangar - **SpeedRun+**](https://hangar.papermc.io/Fx-Costa/SpeedRunPlus)
    - [Spigot - **SpeedRun+**](https://www.spigotmc.org/resources/speedrun.130642/)

2. Add the _JAR_ file to your server's `plugin`-folder

3. Restart / Reload the server and start speedrunning by executing the provided commands!

### ⚙️ Prerequisites

**SpeedRun+** relies on [Multiverse-Core](https://github.com/Multiverse/Multiverse-Core) and [Multiverse-NetherPortals](https://github.com/Multiverse/Multiverse-NetherPortals)
to create isolated speedrun worlds. These plugins must be present on the server, for this plugin to work:

- [GitHub - Multiverse-Core v. 4.3.16](https://github.com/Multiverse/Multiverse-Core/releases/tag/4.3.16) / [Modrinth - Multiverse-Core v. 4.3.16](https://modrinth.com/plugin/multiverse-core/version/4.3.16)
- [GitHub - Multiverse-NetherPortals v. 4.2.3](https://github.com/Multiverse/Multiverse-NetherPortals/releases/tag/4.2.3) / [Modrinth - Multiverse-Core v. 4.3.16](https://modrinth.com/plugin/multiverse-netherportals/version/4.2.3)

## 🏃️ Commands

**SpeedRun+** uses the following in-game command structure:

```terminaloutput
/srp <gamemode> <action> [player]
```

For additional info and help, see the subsections below or use the `/srp help` command in-game.

### 🕹️ Player commands

#### 👤 **Solo**

| Command           | Description                             |
|:------------------|:----------------------------------------|
| `/srp solo start` | Start a new solo speedrun               |
| `/srp solo reset` | Reset the world of the current speedrun |
| `/srp solo stop`  | Stop the current speedrun               |

#### 👥 **Battle**

| Command                        | Description                                                            |
|:-------------------------------|:-----------------------------------------------------------------------|
| `/srp battle request [player]` | Challenge a player to a battle (1v1) speedrun                          |
| `/srp battle accept`           | Accept a challenge and start the battle speedrun                       |
| `/srp battle decline`          | Decline a request to a battle speedrun                                 |
| `/srp battle start [seed type]` | Party leader: battle the whole party on one seed (up to `max-players`) |
| `/srp battle reset`            | Reset the player's world in the current speedrun battle                |
| `/srp battle surrender`        | Surrender: in a 1v1 the opponent wins; in a bigger battle you are out  |

A party battle takes the same seed words as `/srp coop start` and needs every member online and in the lobby. Each
dragon kill takes the next place: the finisher sees their place and time and goes back to the lobby while the rest race
on. Surrendering, leaving or idling puts a racer out. If nobody has finished and only one racer is left, they win at
once. When everyone has finished or is out, or time runs out, every racer gets the final standings: places with times,
then DNFs. The sidebar shows the standings during the race, and a two-player battle plays like a 1v1.

#### 🫂 **Co-op**

| Command                      | Description                                            |
|:-----------------------------|:-------------------------------------------------------|
| `/srp coop request [player]` | Request a player to join you in a cooperative speedrun |
| `/srp coop accept`           | Accept a request and start a cooperative speedrun      |
| `/srp coop decline`          | Decline a request to a cooperative speedrun            |
| `/srp coop surrender`        | Stop the current cooperative speedrun - no winners     |

#### 🎯 **Practice worlds**

Every co-op party (owned by its leader) and every solo player gets their own natural worlds (overworld, nether, end)
inside a world border, built the first time they practice, for practicing parts of a run together. Nobody else plays in
them. Entering and teleporting take your whole co-op party along (anyone online in the lobby or your worlds, not in a
run). Every teleport swaps in the matching kit and arms a timer for each player that starts when they move and stops at
the goal; best times are kept per player and feature. When someone finishes, the rest of the group hears their time,
and the first finish also shows the team time (first step to first finish). Overworld teleports set morning and clear
weather. Starting or resuming a run takes you out of your practice worlds.

Only a few sets of worlds are loaded at once (`max-loaded-sets`). Building one takes a few seconds and shows a progress
bar; when every slot is taken, the set idle the longest makes room, or you're told to try again later. Empty worlds are
saved and unloaded after a while and load again, with the same seed, when you come back; sets unused for days are
deleted. Logging off inside, even across a restart, brings you back to the same spot. Joining a party takes you to the
party's worlds and keeps yours for when you practice alone; leaving a party sends you out of its worlds.

| Command                                     | Description                                                                                   |
|:--------------------------------------------|:----------------------------------------------------------------------------------------------|
| `/srp practice [solo]`                      | Enter your practice worlds, with your party unless `solo`; built on first use                 |
| `/srp practice tp <feature> [no-kit] [solo]` | Teleport near a fresh `ruined_portal`, `village`, `shipwreck`, `temple`, `fortress`, `stronghold` or `end` |
| `/srp practice tp bastion [type]`           | Teleport near a bastion, optionally `treasure`, `bridge`, `hoglin` or `housing`               |
| `/srp practice tp stronghold hunt`          | Land 700 to 1500 blocks from a stronghold with 12 eyes; split at the stronghold, done in the End |
| `/srp practice tp stronghold blind`         | Land in the nether far from a stronghold with eyes, obsidian and flint and steel             |
| `/srp practice tp mapless`                  | Land 16 to 48 blocks from a buried treasure, facing a random way, to find it with the F3 pie chart |
| `/srp practice tp stronghold inside`        | Start in a stronghold's starter staircase, where its eyes lead, to practice the F3 pie chart |
| `/srp practice piedar [scenario\|reveal]`   | Go to the flat piedar range, or hide a `treasure`, `far`, `decoys`, `spawner` or `portal` target; `reveal` gives up |
| `/srp practice piedar example\|quiz`        | Bury a layout round you and name it, or hide it behind a booth and ask what and which way |
| `/srp practice piedar answer <1-4>`          | Answer the quiz; the booth drops and light pillars show the truth |
| `/srp practice retry [solo]`                | Back to the exact start of your last teleport, with a fresh kit and timer                    |
| `/srp practice kit <kit>`                   | Get a `portal`, `bastion`, `fortress`, `stronghold`, `blind` or `end` kit                     |
| `/srp practice bring`                       | Bring your co-op party to you; with your timer going they join your attempt                  |
| `/srp practice rebuild [seed]`              | New worlds for your party, with a random or given seed; others inside get 5 seconds to cancel |
| `/srp practice rebuild cancel`              | Stop a rebuild that is counting down (`/srp practice reset` is an old name for `rebuild`)     |
| `/srp practice info`                        | Show your worlds' id, seed and state, and how many sets are loaded                            |
| `/srp practice pb`                          | Show your practice best times                                                                 |
| `/srp practice leave`                       | Go back to the lobby (`/srp leave` works too while inside)                                    |

`no-kit` keeps your inventory instead of the kit, and `solo` leaves your party where it is; both go anywhere after
`tp`. Nether teleports always put a gold helmet on anyone not wearing gold; an old helmet goes into your inventory, or
your ender chest when that's full. Goals: portal spots end when you light a nether portal, bastions when you've gained
12 ender pearls (split on entering the bastion), fortresses when you've gained 6 blaze rods (split on the first),
strongholds when you enter the End, `stronghold inside` when you walk into the portal room, `mapless` when you open
the buried treasure chest, piedar scenarios when you open or break the hidden block, and the End when the dragon
dies. Pearls and rods you carried in don't count.
Assisted triangulation works in the practice overworld when it is enabled, and `/srp triangulation reset` resets it
there.

#### 🏛️ **Lobby hub**

On first start the plugin builds a hub around the lobby spawn, a few thousand blocks per tick, and moves the world spawn
to its entrance. Everything is right-click: a welcome board with the basics, booths for **Solo** (seed picker),
**Coop** (party status, invites and pending requests) and **Battle** (challenges), a **Guide** booth that hands out
the guide book again, a practice hall with one sign per drill (sneak-click any practice sign to go solo), a board of
the best practice time per drill, and a timed parkour with two checkpoints and a top 5. Lobby players can't change
the hub; ops in creative can.

| Command                  | Description                                                     |
|:-------------------------|:----------------------------------------------------------------|
| `/srp parkour quit`      | Leave the parkour (walking off or teleporting away also ends it) |
| `/srp admin hub rebuild` | Ops: clear the hub's area and build it again                    |

The hub is versioned in `plugins/SRP/hub.yml`, which keeps its origin; a plugin update with a new hub layout rebuilds
it on the next start. Rebuilding only touches the hub's own box and logs what it cleared. Parkour bests are in
`parkour.yml`. Set `hub.enabled: false` in `config.yml` to never build it.

### 🛡️ Admin commands

Administrative commands exist for managing runs, troubleshooting issues, and performing maintenance actions.
The player must have the administrative permission `srp.admin` (disabled by default) to allow use of these.

For the full list of admin commands, use:

```terminaloutput
/srp admin help
```

`/srp admin practice list` shows every set of practice worlds, its owner, state and players, and `/srp admin practice
unload <id>` or `delete <id>` unloads or deletes one.

## ️🛠️ Configuration & Permissions

**SpeedRun+** is highly configurable, allowing server owners to fine-tune game rules, world generation, timer behavior,
AFK handling, podiums to display top leaderboard contestants, and more. All settings can be adjusted through the
plugin’s `config.yml`, giving you control over how speedruns operate on your server.

Below is a complete example configuration file to help you understand the available options and their default values.
You can use this as a reference when customizing your own setup.

<details> <summary><strong>Config Example <i>(Click to expand)</i></strong></summary>

```yaml
# ========================================
# SpeedRunPlus (SRP) Configuration
# ========================================

# Main world names - used to teleport players back to when runs complete
main-overworld: world
main-nether: world_nether
main-end: world_the_end

# Game rule settings
game-rules:

  # Assisted triangulation
  assisted-triangulation:

    # Whether to use assisted triangulation
    use-assisted-triangulation: true

    # The triangulation strategy - specifies the triangulation algorithm and thereby the level of assistance and
    # variance during the assisted triangulation
    strategy: DETERMINISTIC

  # Speedrun world seeds
  filtered-seeds:

    # Whether to use filtered seeds or rely on random seeds
    use-filtered-seeds: true

    # Filtered seeds API
    filtered-seeds-api: https://filteredseed.com/getRandomUsedSeed/

    # Weights for each type of seed (higher number = more likely to appear)
    weights:
      MAPLESS: 0
      VILLAGE: 3
      TEMPLE: 1
      SHIPWRECK: 2
      RUINED_PORTAL: 1

  # Most players in one battle; each battler gets their own worlds
  # Use it to limit the toll on the server's resources
  max-players: 4

  # Maximum duration of a speedrun in minutes
  # Use it to limit the time a player can spend in a single run
  max-time-minutes: 120

  # Time before requests for BattleSpeedrun / Co-op are invalidated
  max-request-seconds: 30

# Prefix used for generated speedrun worlds
world-prefix:
  overworld: srp-overworld-
  nether: srp-nether-
  end: srp-end-

# Timer settings
timer:

  # The amount of time to countdown from, when starting a speedrun in seconds
  countdown-seconds: 10

# Podium configuration (solo runs exclusively)
podium:

  # Maximum number of leaderboard entries to display on the podium
  max: 5

  # The world in which the following positions are used as the podium
  world: world

  # The positions in the above world where the leaderboard entries are created as the podium
  positions:
    1:
      x: 256.5
      y: 65.5
      z: 183.5
      yaw: 180
    2:
      x: 254.5
      y: 64.5
      z: 182.5
      yaw: 180
    3:
      x: 258.5
      y: 64.5
      z: 182.5
      yaw: 180
    4:
      x: 260.5
      y: 63.5
      z: 181.5
      yaw: 180
    5:
      x: 104.5
      y: 63.5
      z: 181.5
      yaw: 180

# AFK configuration
afk:

  # Minutes before ending a speedrun due to inactivity
  timeout-minutes: 5

  # Intervals between each AFK check
  check-interval-seconds: 60

  # Minimum number of blocks the player needs to move
  # to be considered active between each AFK check
  min-distance: 1.0
```

</details>

Practice worlds have their own file, `practice.yml`, written with these defaults on first start. The plugin also keeps
its list of sets there, so edit it while the server is stopped; the settings are read at startup.

```yaml
settings:
  max-loaded-sets: 3                 # sets of worlds loaded at once; each set is an overworld, nether and end
  unload-after-seconds: 300          # an empty set is saved and unloaded after this long
  unload-after-run-start-seconds: 60 # sooner when its players just left for a run
  delete-after-hours: 72             # a set nobody used for this long is deleted
  max-stored-sets: 12                # beyond this, the least recently used sets are deleted
  delete-on-disband: false           # delete a party's set when the party disbands
  view-distance: 8
  no-tick-view-distance: -1          # -1 leaves Paper's default
  keep-spawn-loaded: false
  build-step-gap-ticks: 2            # ticks between world steps while building, loading or unloading
  rebuild-delay-seconds: 5           # countdown before a rebuild when others are inside
  rebuild-cooldown-seconds: 30
  return-on-join: true               # players who log off inside come back to the same spot
  border:
    overworld-min-half: 1500         # the overworld border reaches the nearest stronghold, within these limits
    overworld-max-half: 3000
    stronghold-margin: 160
    nether-size: 4000
    end-size: 512
```

Roughly, an empty loaded set costs tens of MB of memory and an occupied one 150 to 300 MB at view distance 8, so raise
`max-loaded-sets` with the server's memory.

### 🔑 Permissions

**SpeedRun+** includes a set of permissions, that integrate seamlessly into [LuckPerms](https://luckperms.net/), and let
server owners control which features and gamemodes players can access. Most servers will likely grant _solo_, _battle_,
or _co-op_ permissions based on player ranks, while administrative permissions should be reserved for staff.

Below is a brief overview of permissions, but be sure to see the `plugin.yml` for the full list:

| Permission   | Description                                         | Default |
|--------------|-----------------------------------------------------|---------|
| `srp.use`    | Allows the player overall usage of **SpeedRun+**    | _True_  |
| `srp.solo`   | Allows the player to use all Solo commands          | _True_  |
| `srp.battle` | Allows the player to use all Battle commands        | _True_  |
| `srp.coop`   | Allows the player to use all Co-op commands         | _True_  |
| `srp.practice` | Allows the player to use practice worlds          | _True_  |
| `srp.admin`  | Allows the player to use all administrator commands | _False_ |

## 🧱 Building and testing

The build needs JDK 21 or newer for its lint plugins (Checkstyle, Error Prone, NullAway, PMD); the plugin itself targets Java 11. Multiverse is not in a Maven repository, so put the Multiverse-Core 4.3.16 and Multiverse-NetherPortals 4.2.3 jars in `libs/` (ignored by git) and install them once. Without a local JDK, the alias runs Maven in Docker:

```
alias mvn='docker run --rm -v "$PWD":/src -v srp-m2:/root/.m2 -w /src maven:3.9-eclipse-temurin-21 mvn'
mvn -B install:install-file -Dfile=libs/Multiverse-Core-4.3.16.jar -DgroupId=com.github.Multiverse -DartifactId=Multiverse-Core -Dversion=4.3.16 -Dpackaging=jar
mvn -B install:install-file -Dfile=libs/Multiverse-NetherPortals-4.2.3.jar -DgroupId=com.github.Multiverse -DartifactId=Multiverse-NetherPortals -Dversion=4.2.3 -Dpackaging=jar
mvn -B clean verify
```

`verify` compiles, runs the unit tests and fails on any lint finding. The jar lands at `target/srp-local.jar`.

End-to-end tests drive bots against a throwaway Paper 1.16.1 server in Docker, with the Multiverse jars from `libs/`:

1. `cd bots && npm ci`
2. From the repository root, `node bots/run.js` runs every suite; `--only battle,coop` picks suites, `--update` rewrites the expected output in `bots/fixtures/` (review the diff), `--keep` leaves the server running and `--reuse` runs against it next time.

Set `SRP_BOTS_CONTAINER`, `SRP_BOTS_PORT` and `SRP_BOTS_DIR` to run a second copy alongside another, and `SRP_JAR` or `SRP_LIBS` to test other jars.

## 🤝 Support & Contact

If you encounter issues, have suggestions, or want to request new features, please use the official issue tracker on:

[GitHub Issues](https://github.com/Fx-Costa/SpeedRunPlus/issues)

For anything else—questions, feedback, or general discussion—feel free to open an issue as well. This helps keep all support requests organized and ensures nothing gets lost.

## 📜 Licensing and Contributions

This project is licensed under the [AGPL-3.0 License](https://raw.githubusercontent.com/Fx-Costa/SpeedRunPlus/main/LICENSE.md), allowing open use, modification, and redistribution under
the terms of the license.

Contributions are welcome! However, all contributions must follow the rules
outlined in [CONTRIBUTING](https://raw.githubusercontent.com/Fx-Costa/SpeedRunPlus/main/CONTRIBUTING.md) and are subject to the [Contributor License Agreement](https://raw.githubusercontent.com/Fx-Costa/SpeedRunPlus/main/CLA.md).
Only contributions approved by the project owner will be merged into the official version.
