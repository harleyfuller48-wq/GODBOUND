# GODBOUND

A Paper 1.21.11 SMP plugin built around ten unique Divine Artifacts. Each artifact grants one passive identity and one ultimate ability. Only one player can own each artifact, and each player can own only one artifact.

## Requirements
- Paper 1.21.11
- Java 21
- Gradle 8.7+ (or a compatible Gradle installation)

Paper 1.21.11 uses Java 21. See the PaperMC getting-started documentation.

## Build
From this folder, run:

```bash
gradle build
```

The plugin JAR will be created in `build/libs/GODBOUND-1.0.0.jar`.

Copy that JAR into your Paper server's `plugins` folder and restart the server.

## First setup
1. Give yourself the altar item: `/godbound altar`
2. Place the Divine Altar where you want the central crafting location.
3. Give testing ingredients with `/godbound give <player> essence`
4. Give a God-specific fragment, for example `/godbound give <player> solaris_fragment`
5. Give a Nether Star through vanilla gameplay or admin tools.
6. Right-click the altar and click the desired God to craft it.

## Commands
- `/godbound` — help
- `/godbound gods` — list the ten Gods and current owners
- `/godbound info` — show your current God
- `/godbound altar` — give a Divine Altar (admin)
- `/godbound give <player> <essence|god_id|relic_id> [amount]` — give test items (admin)
- `/godbound reset <god_id>` — reset a registry entry (admin)
- `/godbound reload` — reload config (admin)

God IDs and relic IDs:
- `solaris` / `solaris_fragment`
- `abyss` / `abyss_fragment`
- `verdant` / `verdant_fragment`
- `tidal` / `tidal_fragment`
- `aegis` / `aegis_fragment`
- `tempest` / `tempest_fragment`
- `forge` / `forge_fragment`
- `oracle` / `oracle_fragment`
- `frost` / `frost_fragment`
- `phoenix` / `phoenix_fragment`

## Current implementation notes
- The Divine Altar is an enchanting-table block tracked by its placed location.
- Recipes require one tagged Divine Essence, one matching tagged fragment, and one Nether Star.
- Each artifact is registered as existing when crafted. This prevents duplicate crafting while the artifact is owned or dropped in the world.
- Artifact ownership and altar locations persist in `plugins/GODBOUND/config.yml`.
- Right-click an owned artifact in your main hand to activate its ultimate.
- Ultimate cooldown defaults to 180 seconds and can be changed in `config.yml`.
- Artifacts cannot be manually dropped while alive or moved into containers.
- On player death, the artifact is dropped and ownership becomes unclaimed.

## Important prototype limitations
This is the first playable source prototype, not a fully tested production release. Test it on a copy of your server before using it on a live SMP. In particular:
- The `/godbound reset` command resets registry state but does not remove an already dropped artifact.
- Cooldowns are currently held in memory and reset on server restart.
- The admin `/godbound give <player> <god_id>` command is intended for testing and can create an artifact directly.
- Passive potion effects are refreshed while the owner carries their artifact. Removing an artifact also removes that God's corresponding potion effect, which may overlap with another plugin's effects.
- Rare fragments are currently supplied through admin commands; a world-generation / loot acquisition system is a planned next phase.
- The Divine Altar crafting GUI is a prototype; recipes, effects, and cooldowns should be playtested and balanced before a public release.
