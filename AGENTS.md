# AGENTS.md

## 1) Repo Rules

### 1.1 Purpose

This file is the operational handbook for agents working in `OmGames`.
Update `AGENTS.md` if project-specific workflow or schema changed.
Read it before changing code. Keep it updated when project-specific workflow, config schema, or runtime rules change.

Primary goal: keep BedWars stable while allowing fast config-first iteration.

### 1.2 Project Snapshot

- Project type: Bukkit/Paper plugin
- Main package: `krispasi.omGames`
- Active game mode: BedWars
- Java target: 25
- API target: Paper `26.3` (`paper.version` in `pom.xml`)
- Build tool: Maven (`mvn clean package`)
- Plugin main class: `krispasi.omGames.OmGames`
- Bukkit command root: `/bw`

### 1.3 Global Rules

- Prefer config edits over Java changes when the change is balance or content tuning.
- Do not add automatic config or file migration logic.
- Do not create or grow monolithic classes.
- If a class is approaching roughly `2000` lines, split it by responsibility before adding more code.
- Prefer extracting support/runtime/helper classes by concern while preserving ownership boundaries and cleanup invariants.
- If defaults need to change, update the resource files in `src/main/resources/`.
- If an existing server config outside of Halls needs the new defaults, the expected workflow is to delete that file and let the plugin recreate it.
- Only support the Minecraft version the server runs (now `26.3`). Do not add shims for other versions.
- To move to a new Minecraft version, change `paper.version` and the MockBukkit artifact in `pom.xml` and `api-version` in `plugin.yml`, then run the tests.
- Read YAML files that are written back through `storage/YamlFiles`; never save over a file that failed to parse.
- `mvn clean package` also runs the tests in `src/test/java` (about 2 minutes). Run them after every change, and add a test for every fixed bug. `mvn clean package -DskipTests` only builds.
- The tests run on MockBukkit, a fake server without physics, clients or real chunks. Passing tests do not replace trying a change in game.
- Preserve saved data compatibility (configs/SQLite/player data) so existing servers can be updated without data loss.
- Prefer native Bukkit/Paper APIs; only use reflection when no public API exists and the cost is justified.
- Do not touch `OmVeinsAPI`.
- Do not use `OmVeinsAPI` during server startup.
- If you copy Bukkit/Paper or similar external reference files into the repo for implementation reference, delete those copied reference files before finishing.

## 2) BedWars

### 2.1 Top-Level Layout

- `src/main/java/krispasi/omGames/OmGames.java`
  - Plugin bootstrap and shutdown.
  - Ensures BedWars config files exist in the plugin data folder.
  - Loads managers/services and registers the command and listener.

- `src/main/java/krispasi/omGames/shared/menu/Menu.java`
  - Base of the inventory menus. `MenuListener` is the only listener for them, a new menu needs none.
  - Halls and chess menus still have their own handling.

- `src/main/java/krispasi/omGames/bedwars/BedwarsManager.java`
  - BedWars service coordinator.
  - Loads arenas, shop config, custom items, stats, quick-buy, karma, and leaderboards.
  - Owns the single active `GameSession`.

- `src/main/java/krispasi/omGames/bedwars/game/GameSession.java`
  - Match state machine: teams, start, end, cleanup. It creates the parts of the match below.

- `src/main/java/krispasi/omGames/bedwars/game/Match*.java`
  - The rules of a match, one class per concern: `MatchBeds`, `MatchRespawns`, `MatchCombat`, `MatchUpgrades`, `MatchTraps`, `MatchPurchases`, `MatchEvents`, `MatchRotatingItems`, `MatchSidebar` and so on.
  - Each one owns its own state and clears it in `reset()`. Reach them through the session: `session.beds()`, `session.respawns()`.
  - Put new rules into the class they belong to, or into a new one, not into `GameSession`.

- `src/main/java/krispasi/omGames/bedwars/game/GameSessionCustomItemRuntime.java`
- `src/main/java/krispasi/omGames/bedwars/game/GameSessionFalloutRuntime.java`
- `src/main/java/krispasi/omGames/bedwars/game/GameSessionSpinjitzuRuntime.java`
- `src/main/java/krispasi/omGames/bedwars/game/GameSessionKarmaRuntime.java`
- `src/main/java/krispasi/omGames/bedwars/game/GameSessionProximityMineRuntime.java`
- `src/main/java/krispasi/omGames/bedwars/game/GameSessionTimeCapsuleRuntime.java`
  - The larger items and events, owned by `GameSession` like the `Match*` classes.

- `src/main/java/krispasi/omGames/bedwars/listener/BedwarsListener.java`
  - BedWars event plumbing.
  - Handles Bukkit events and delegates actual game rules into `GameSession`.

- `src/main/java/krispasi/omGames/bedwars/listener/BedwarsListenerCustomSupport.java`
- `src/main/java/krispasi/omGames/bedwars/listener/BedwarsListenerRuntimeSupport.java`
  - Internal `BedwarsListener` support split.
  - Keep listener code as event translation; do not move BedWars ownership out of `GameSession`.
  - Do not collapse these back into a single large class.

- `src/main/java/krispasi/omGames/bedwars/setup/BedwarsSetupManager.java`
  - `/bw setup` workflow.
  - Writes arena metadata back to `bedwars.yml`.

- `src/main/java/krispasi/omGames/bedwars/config/BedwarsConfigLoader.java`
  - Parser/validator for `bedwars.yml`.

- `src/main/java/krispasi/omGames/bedwars/shop/*`
  - Shop model, loader, quick-buy persistence, purchase behavior.

- `src/main/java/krispasi/omGames/bedwars/item/*`
  - Custom item model, loader, and item metadata.

- `src/main/java/krispasi/omGames/bedwars/timecapsule/*`
  - Time Capsule persistence, item payload metadata, and inventory serialization.
  - Owns the SQLite-backed pool used by the rotating Time Capsule item.

- `src/main/java/krispasi/omGames/bedwars/karma/*`
  - Permanent BedWars karma persistence.
  - Owns the SQLite-backed permanent karma pool used by the in-match karma runtime.

- `src/main/java/krispasi/omGames/bedwars/stats/*`
  - BedWars stat persistence and lobby leaderboard display.

- `src/main/java/krispasi/omGames/bedwars/lobby/BedwarsLobbyParkour.java`
  - Lobby parkour runtime.
  - Tracks checkpoints, control items, and next-target guidance.

- `src/main/resources/*.yml`
  - Default configs copied into the plugin data folder on first run.

### 2.2 Runtime Lifecycle

#### 2.2.1 onEnable

1. Ensure these files exist inside `plugins/OmGames/Bedwars/`:
   - `bedwars.yml`
   - `rotating-history.yml` (created on demand after first normal auto-rotation roll)
2. Construct `BedwarsManager`.
3. Load:
   - arenas
   - custom items
   - shop config
   - rotating history
   - rotating config merge
   - quick-buy DB
   - stats DB
   - time capsule DB
   - karma DB
   - skin selections
4. Start lobby and parkour leaderboards.
5. Construct `BedwarsSetupManager`.
6. Register `/bw`.
7. Register `BedwarsListener`.

BedWars shop and item config (`bedwars/config/`):
- `match-settings.yml`, `shop.yml`, `rotating-items.yml`, and `custom-items.yml` exist only inside the plugin jar; copies in the server folder are deleted on startup
- OPs change values in game with `/bw config`; the changes are stored in `OmGames.db` (`bedwars_config_overrides`) and survive restarts
- the changes are temporary on purpose: a new plugin version or different bundled defaults deletes them on startup
- new item fields must be added to `BedwarsConfigCatalog` to be editable when an item does not set them
- `bedwars.yml` (arenas) stays a server file and is preserved

BedWars crash recovery (`bedwars/recovery/`):
- `MatchWorldJournal` records the original state of every block, the world border, and the time before a match changes them; the same data restores the map when the match ends
- match code that changes a map block must call `session.rememberOriginalBlock(block)` first; `recordPlacedBlock` covers blocks placed into air
- journals live in `plugins/OmGames/Bedwars/match-recovery/` during a match and are removed once the restored map is saved; `MatchWorldRecovery` replays leftovers on startup or when the world loads
- scoreboard tags of match entities must start with `bw_`; such entities are removed from arena worlds that have no match
- `MatchParticipantMarker` marks players who carry match gear, so it can be taken away if their match is gone when they rejoin

#### 2.2.2 onDisable

- `BedwarsManager.shutdown()`:
  - stops active session
  - stops leaderboards
  - shuts down quick-buy DB
  - shuts down stats DB
  - shuts down time capsule DB
  - shuts down karma DB
  - clears dropped items in loaded arena worlds

### 2.3 Ownership Rules

- `BedwarsManager` owns:
  - arena catalog
  - active `GameSession`
  - `ShopConfig`
  - `CustomItemConfig`
  - `QuickBuyService`
  - `BedwarsStatsService`
  - `TimeCapsuleService`
  - `BedwarsKarmaService`
  - persistent BedWars skin selections
  - shared BedWars lobby world/spawn config
  - lobby/parkour leaderboards
  - temporary BedWars creator allowlist for setup access until restart

- `GameSession` owns match-scoped runtime, mostly through its `Match*` classes:
  - assignments
  - eliminated players and teams
  - beds and bed blocks
  - placed blocks and rollback items
  - respawns and respawn protection
  - combat tags
  - team upgrades and traps
  - shop NPCs
  - sidebar/scoreboard state
  - rotating selection
  - match events
  - temporary karma and karma event runtime
  - internal support classes under `bedwars/game/` do not change this ownership; they are implementation detail

- A participant who goes to another world counts as disconnected (`MatchConnections`). Their inventory then belongs to that world: never clear it or move them.

- `BedwarsListener` should stay as Bukkit event translation and call into `GameSession` for rules.
  - internal support classes under `bedwars/listener/` are still listener implementation detail, not a place to move match ownership

- `BedwarsLobbyParkour` owns lobby parkour runtime:
  - active run state
  - checkpoint progression
  - temporary hotbar control items
  - direction compass target updates
  - live parkour action-bar timer/status updates

### 2.4 Command Surface

Implemented in `BedwarsCommand`.

Public subcommands:
- `/bw stats [user]`
- `/bw quick_buy`
- `/bw skins`

Admin subcommands:
- `/bw start`
- `/bw test start`
- `/bw stop`
- `/bw tp <arena>|lobby`
- `/bw karma <user>`
- `/bw karma add <permanent|temporary> <user>`
- `/bw karma cause`
- `/bw creator add <user>`
- `/bw creator remove <user>`
- `/bw lobby parkour <start|checkpoint [x]|end>`
- `/bw lobby spawnMenuVillager <rotation>`
- `/bw game out [player]`
- `/bw game spectate [player]`
- `/bw game join <team|spectate> [player]`
- `/bw game revive <team>`
- `/bw game skipphase`
- `/bw config`
- `/bw reload`
- `/bw setup new <arena>`
- `/bw setup <arena> [key]`
- `/bw stats modify <user> <stat|all> <+|-|set|+1|-1> [amount]`
- `/bw give <rotating-item>`
- `/bw time_capsule view <user> [time_id]`
- `/bw test_time_capsule view <user> [time_id]`

BedWars has no permission nodes: admin commands and menus are OP-only, except for temporary creators.

Temporary creator notes:
- `/bw creator add <user>` and `/bw creator remove <user>` are OP-only management commands
- `/bw karma <user>`, `/bw karma add ...`, and `/bw karma cause` are also OP-only management commands
- `/bw give <rotating-item>` is self-target only
- in normal matches, only `krispasi_2` may use `/bw give <rotating-item>`
- in test matches, any OP player may use `/bw give <rotating-item>`
- `/bw give <rotating-item>` only works after the match countdown has started; it should not work during the pre-match lobby state
- `/bw time_capsule view <user> [time_id]` is also OP-only
- `/bw test_time_capsule view <user> [time_id]` is also OP-only
- temporary creators may use `/bw setup` and `/bw tp`
- temporary creators may also place/break blocks and use openable blocks in protected BedWars worlds when there is no active session in that world
- temporary creator access is in-memory only and is cleared on restart/shutdown

### 2.5 GameSession State Machine

`GameState` values:
- `IDLE`
- `LOBBY`
- `STARTING`
- `RUNNING`
- `ENDING`

Important entrypoints:
- `startLobby(plugin, initiator, lobbySeconds)`
- `start(plugin, initiator)`
- `start(plugin, initiator, countdownSeconds)`
- `stop()`

Operator helpers:
- `forceJoin(player, team)`
- `reviveBed(team)`
- `skipNextPhase()`
- `addEditor(player)`
- `removeEditor(player)`

High-signal rule APIs:
- `handlePlayerDeath`
- `handleRespawn`
- `handleBedDestroyed`
- `triggerRespawnBeacon`
- `handleWorldChange`
- `handlePlayerQuit`
- `handlePlayerJoin`

### 2.6 Runtime Data Layout

BedWars runtime files live in:
- `plugins/OmGames/Bedwars/`
- `plugins/OmGames/Skins/`
- `plugins/OmGames/OmGames.db`
- `plugins/OmGames/backups/database/`

Files:
- `bedwars.yml`
- `rotating-history.yml`
- `../Skins/bedwars.yml`
- `../OmGames.db`
- `../backups/database/OmGames-YYYY-MM-DD.db`

`rotating-history.yml`:
- stores persistent pick counters for normal-match auto-rotation balancing
- test matches ignore this history and do not increment it

### 2.7 SQLite

SQLite data currently lives in:
- `plugins/OmGames/OmGames.db`

Daily SQLite backup behavior:
- `OmGamesDatabaseBackupService` creates at most one backup per server-local date.
- every module uses the one connection in `storage/OmGamesDatabase`, from the main thread only; never open or close another one in a module
- multi-statement changes go through `database.transaction(...)`, new columns through `database.ensureColumn(...)`
- the database uses write-ahead logging: recent changes are in `OmGames.db-wal` while the server runs, so copy the database only after a stop or use the backups
- backups live in `plugins/OmGames/backups/database/` as `OmGames-YYYY-MM-DD.db`
- retention keeps the latest `7` backup files plus the live `OmGames.db`
- startup performs the first due backup before plugin services open their SQLite connections
- the running plugin checks hourly for a new day and uses SQLite `VACUUM INTO` for a consistent live backup

#### 2.7.1 `OmGames.db -> quick_buy`

Table: `quick_buy`
- `player_uuid TEXT NOT NULL`
- `slot INTEGER NOT NULL`
- `item_id TEXT NOT NULL`
- PK: `(player_uuid, slot)`

Special marker:
- `__empty__` means intentional empty quick-buy slot.

#### 2.7.2 `OmGames.db -> bedwars_stats`

Table: `bedwars_stats`
- `player_uuid TEXT PRIMARY KEY`
- `wins INTEGER NOT NULL`
- `kills INTEGER NOT NULL`
- `deaths INTEGER NOT NULL`
- `final_kills INTEGER NOT NULL`
- `final_deaths INTEGER NOT NULL`
- `games_played INTEGER NOT NULL`
- `beds_broken INTEGER NOT NULL`
- `parkour_best_time_ms INTEGER NOT NULL`
- `parkour_best_checkpoint_uses INTEGER NOT NULL`

Derived display stats:
- `KDR`
  - derived from `kills / deaths`
  - if deaths are `0`, display it as the raw kill count ratio instead of storing a separate column
- `FKDR`
  - derived from `final_kills / final_deaths`
  - if final deaths are `0`, display it as the raw final kill count ratio instead of storing a separate column

#### 2.7.3 `OmGames.db -> time_capsules`

Table: `time_capsules`
- `capsule_id TEXT PRIMARY KEY`
- `queue_type TEXT NOT NULL`
- `created_by_player_uuid TEXT`
- `created_at INTEGER NOT NULL`
- `contents_base64 TEXT NOT NULL`

Queue split:
- `normal`
  - used by standard BedWars matches
- `test`
  - used by `/bw test start` sessions only

#### 2.7.4 `OmGames.db -> bedwars_karma`

Table: `bedwars_karma`
- `player_uuid TEXT PRIMARY KEY`
- `karma INTEGER NOT NULL`

Notes:
- this is permanent BedWars karma
- temporary karma is match-scoped runtime only and is cleared when the session ends/stops

### 2.8 Config Guide

#### 2.8.1 `bedwars.yml`

Root keys:
- `lobby`
- `leaderboard`
- `parkour-leaderboard`
- `lobby-parkour`
- `arenas`

`lobby` fields:
- `world`
- `spawn`
- `menu-villager`

`lobby` runtime note:
- shared BedWars lobby defaults to world `bedwars_lobby`
- `/bw tp lobby`, match-end cleanup, arena quit/join safety snaps, ambient chime, lobby leaderboards, and lobby parkour should all resolve from this shared lobby config
- per-arena `game-lobby` is no longer part of the active schema

`leaderboard` world fallback:
- if no explicit world is set on `leaderboard`, use `lobby.world` first
- only then fall back to the generic BedWars leaderboard world resolution

`parkour-leaderboard` world fallback:
- if no explicit world is set on `parkour-leaderboard`, use `lobby-parkour.world` first
- if `lobby-parkour.world` is missing, use `lobby.world`
- only then fall back to the generic BedWars leaderboard world resolution

Match events, Moon Big and karma are in the bundled `match-settings.yml`, not here. OPs change them with `/bw config`.

`match-settings.yml -> match-events` fields:
- `enabled`
- `chance-percent`
- `events.<event-id>.weight`

`match-settings.yml -> moon-big` fields:
- `fall-speed-blocks-per-second`
- `start-interval-min-seconds`
- `start-interval-max-seconds`
- `end-interval-min-seconds`
- `end-interval-max-seconds`
- `radius-min`
- `radius-max`
- `missing-block-chance`
- `crate-chance`
- `spawn-height-above-ground`
- `explosion-power-multiplier`

`match-settings.yml -> karma-events` fields:
- `check-min-seconds`
- `check-max-seconds`
- `base-roll-chance-percent`
- `per-karma-chance-percent`

`karma-events` runtime note:
- each eligible participant gets a random scheduled karma check between `check-min-seconds` and `check-max-seconds`
- each check first rolls `base-roll-chance-percent`, then rolls `total karma * per-karma-chance-percent`, capped at `100%`

Supported event ids:
- `speedrun`
- `speedrun-any`
- `the-rapture`
- `benevolent-upgrades`
- `long-arms`
- `moon-big`
- `blood-moon`
- `sumo`
- `fallout`
- `chaos`
- `in-this-economy`
- `april-fools`

`april-fools` weighting note:
- if its configured weight is still the normal baseline `1`, treat it as effective weight `7` during April
- explicit disable via `0` should still stay disabled, and higher custom weights should stay as configured

`april-fools` runtime note:
- bridge egg should not launch a projectile; using it should instead pillar the user upward `30` blocks over time while building a vertical team-wool column under them
- fireball should seat its thrower on the launched projectile and manual dismount attempts should be blocked while that fireball exists
- the April Fools rotating-item override should auto-include both `bedrock` and `riding_fireball` when those rotating candidates exist

`speedrun-any` runtime note:
- all arena phase timers run `5x` faster (tier upgrades, bed destruction, sudden death, and game end)
- sudden-death world-border shrink duration also runs `5x` faster

Global world-border pacing note:
- tune sudden-death world-border pacing through arena `event-times` config (`sudden-death` and `game-end`) rather than code-side multipliers

`the-rapture` runtime note:
- schedules four hidden outcomes (one from each pair: `famine/meltdown`, `pestilence/pollution`, `war/conquest`, `death/eternity`) between match start and bed destruction with at least `60s` spacing
- each outcome plays a warning `10s` before trigger (`The anger of god is coming!`) with a wither ambient cue
- if item rewards target a respawning participant, drop those rewards at that player's base generator location

`moon-big` runtime note:
- use the gravity attribute for the low-gravity effect
- set player gravity to `0.01` from the vanilla default `0.08`
- do not use Feather Falling or Jump Boost as the event mechanic
- players who disconnect during the event must have gravity reset on quit, and rejoining participants during the same running match must receive the event gravity again
- moon-big asteroids should animate using temporary solid magma blocks instead of falling-block entities
- moon-big asteroids should spawn from `y=300`
- lock the world to nighttime and spawn falling asteroids that explode without block damage, leaving debris (basalt/deepslate/cobbled deepslate) and a rare loot crate barrel

`fallout` runtime note:
- once per second, pick one shared attribute from the Fallout pool and change it up or down for every active participant by its configured step amount
- Fallout uses one shared match-scoped value per attribute, so all participants always have the same current values and reconnecting players must receive those current values on rejoin
- Fallout should reset its tracked attributes to their normal defaults on death-to-spectator transitions, quit, world/session exit, and match stop

`sumo` runtime note:
- all active participants should have `Resistance V`
- all active participants should have their knockback-resistance attribute set to `5x` their default value

`in-this-economy` runtime note:
- `fireball`, `bed_bug`, and `dream_defender` stay purchasable at `4x` their normal price
- diamond and emerald map generators should drop gold instead, keeping their slower generator cadence
- each player kill should also reward the killer with `1` diamond and `1` emerald

`chaos` runtime note:
- all rotating items and rotating upgrades should be active for that match, regardless of the normal `2 items + 1 upgrade` auto-roll
- teams should begin with max base forge, and diamond/emerald map generators should start at tier III immediately

Arena timing fields:
- `event-times.tier-2`
- `event-times.tier-3`
- `event-times.bed-destruction`
- `event-times.sudden-death`
- `event-times.game-end`

#### 2.8.2 `shop.yml`

Root:
- `shop.categories`
- `shop.items`

Common item fields:
- `material`
- `amount`
- `cost.material`
- `cost.amount`
- `display-name`
- `lore`
- `behavior`
- `tier`
- `team-color`
- `custom-item`
- `knockback-bonus`
- `disable-after-sudden-death`
- `max-carry-amount`
- `limit.scope`
- `limit.amount`
- `enchants`
- `potion-effects`

Notes:
- `knockback-bonus` adds an `ATTACK_KNOCKBACK` item attribute modifier on the held weapon.
- `max-carry-amount` caps how many copies of that shop item a player may carry at once; purchases and dropped-item pickup should both respect it.
- `max-carry-amount` should also block moving extra copies from team chests or fake ender chests back into player inventory, while still allowing players to store extra copies inside those chests.
- Use config changes for shop balancing first.
- Shop UI border slots are reserved.
  - Avoid putting category entries on the outer top/bottom rows or the far left/right columns.
  - Quick Buy customization should only assign interior slots.

#### 2.8.3 `rotating-items.yml`

Same schema as `shop.yml`.

Categories:
- `shop.categories.rotating`
  - rotating shop items
- `shop.categories.rotating_upgrades`
  - rotating team upgrades
  - not meant to be a normal visible shop tab

Rotating item notes:
- `disable-after-sudden-death: true`
  - blocks that entry after sudden death
  - UI should show a red warning lore
- match runtime always rolls `2` rotating items plus `1` rotating upgrade when candidates exist
- manual prestart rotation selection can choose any subset of rotating items and upgrades
- `/bw give <rotating-item>` may grant the caller any rotating item candidate from `shop.categories.rotating`, even if that item is not part of the current match rotation
- `woodoo_doll`
  - rotating held item that adds `10` temporary karma to the enemy player hit
  - should be consumed on a successful enemy hit
  - should use `max-carry-amount: 1`
- `broken_mirror`
  - rotating team upgrade with `4` levels
  - each purchased level adds `1` temporary karma to every current enemy participant
- `warden_family`
  - rotating shared upgrade with `3` levels
  - level 1 spawns `Gary the Warden` (500 HP) at a random emerald generator
  - level 2 adds `Gary's Wife` (200 HP), level 3 adds `Gary Jr.` (100 HP)
  - each level costs `2` diamonds
  - wife/junior deaths downgrade the shared level by `1`
  - if one falls to death, it digs away then re-emerges at a random emerald generator with the same health
  - wardens use a circular `30`-block territory around each diamond/emerald generator
  - if target leaves territory, the target is cleared and the warden digs away/re-emerges at a random emerald generator
- when `time_capsule` is active for a match, any available saved reward capsules from that queue should be granted to participants at match start before play begins
- if `shop.categories.rotating_upgrades` has no upgrade entries, rotating-upgrade selection falls back to upgrade entries found under `shop.categories.rotating`
- if `shop.categories.rotating_upgrades` does have entries, it is the authoritative upgrade/trap pool and runtime should not also consult legacy upgrade entries under `shop.categories.rotating`
- rotating trap entries also live under `rotating_upgrades`
  - keep `behavior: UPGRADE`
  - trap behavior and purchase rules still live in Java trap handling, not `TeamUpgradeType`

Merge behavior:
- `ShopConfig.merge(base, rotating)`
- rotating config item definitions with the same item id override base definitions from `shop.yml`
- rotating category entry slots remain additive; the rotating config should not replace existing base category slots

#### 2.8.4 `custom-items.yml`

Root:
- `custom-items`

Common definition fields:
- `type`
- `material`
- `velocity`
- `yield`
- `incendiary`
- `damage`
- `heal`
- `knockback`
- `lifetime-seconds`
- `health`
- `speed`
- `range`
- `uses`
- `cooldown-seconds`
- `save-chance-percent`
- `max-blocks`
- `bridge-width`

Supported `type` values:
- `FIREBALL`
- `BRIDGE_EGG`
- `BED_BUG`
- `DREAM_DEFENDER`
- `CRYSTAL`
- `HAPPY_GHAST`
- `RESPAWN_BEACON`
- `FLAMETHROWER`
- `BRIDGE_BUILDER`
- `CREEPING_ARROW`
- `TACTICAL_NUKE`
- `BRIDGE_ZAPPER`
- `PORTABLE_SHOPKEEPER`
- `MAGIC_MILK`
- `ABYSSAL_RIFT`
- `ELYTRA_STRIKE`
- `GIGANTIFY_GRENADE`
- `RAILGUN_BLAST`
- `PROXIMITY_MINE`
- `WOODOO_DOLL`
- `LOCKPICK`
- `TIME_CAPSULE`
- `UNSTABLE_TELEPORTATION_DEVICE`
- `MIRACLE_OF_THE_STARS`
- `SPINJITZU`
- `TOWER_CHEST`
- `STEEL_SHELL`
- `SHOCK_CELL`

Behavior notes:
- `FLAMETHROWER`
  - cone attack in front of the player
  - uses particles for the area preview and directly damages/ignites targets in the cone
- `TACTICAL_NUKE`
  - its temporary countdown block override should skip existing `RED_CONCRETE` blocks entirely
- `ABYSSAL_RIFT`
  - fixed deployable aura
  - `abyssal_rift` / `Abyssal Rift: Domination` uses model `om:rift1` and buffs allies while weakening enemies in the radius
  - `abyssal_rift_regeneration` / `Abyssal Rift: Regeneration` uses model `om:rift2` and heals allied players in the same radius
  - `abyssal_rift_regeneration.heal` controls the direct heal amount per aura tick; the aura ticks once per second
  - `abyssal_rift_corruption` / `Abyssal Rift: Corruption` uses model `om:rift3` and damages enemy players in the same radius
  - `abyssal_rift_corruption.damage` controls the direct damage amount per aura tick; the aura ticks once per second
  - has separate hitbox/display/nameplate entities
  - health/range come from config
- `CRYSTAL`
  - direct crystal contact damage defaults to `1` in all modes
  - crystal contact damage should hit both allies and enemies; same-team crystal contact should only be cancelled if the resolved contact damage is `0`
- `RESPAWN_BEACON`
  - solo teams should auto-activate it on death from inventory and use the normal `5s` respawn delay/title
  - manual use on teams with living teammates should keep the configured beacon delay and revive all currently eliminated online teammates still in that team
- `ELYTRA_STRIKE`
  - purchased as a held item
  - right-click activation equips temporary Elytra, teleports above team spawn, launches directly into glide, and cleans up on landing/death/quit/session end
  - while active it should be glide-only; do not leave normal creative-flight toggling enabled
- `GIGANTIFY_GRENADE`
  - thrown as a gravity-free snowball projectile with custom projectile metadata
  - only affects enemy players on direct hit; block hits should only despawn the projectile
  - scales the target up over 2 seconds, holds for 3 seconds, then shrinks over 3 seconds
  - effect cleanup must restore the player's BedWars scale on death, quit, world/session exit, and natural expiry
- `RAILGUN_BLAST`
  - purchased as a held rotating item and activated on right-click
  - spends 5 seconds charging with a visible straight-line preview on the initial locked aim; once charging starts, the owner should not be able to move or turn until the shot resolves or is cancelled
  - uses a 75-block max range unless a shorter in-bounds line is forced by the arena corner bounds
  - charge and fire sounds should be heard along the beam line, not only at the caster origin
  - the fired beam should stay inside the arena corner bounds, render as roughly a 5-block-thick cylinder, and instantly kill enemy players while still recording normal BedWars combat credit
- `PROXIMITY_MINE`
  - bought as a normal placeable block item and placed as a `STONE_PRESSURE_PLATE`
  - should spend 5 seconds priming after placement; while priming it shows a shared floating progress bar above the mine
  - once armed, it should trigger when an enemy player steps directly onto the mine block, using only the lowest `0.8` blocks of vertical trigger height above the mine, and detonate through the normal TNT explosion path
  - `custom-items.yml -> proximity_mine.damage` overrides the mine's direct player damage as the exact dealt hit; non-positive values keep the default scaled TNT damage path
  - should use placed-block tracking so it can be broken, dropped, rolled back, and chain-exploded like other BedWars placed blocks
- `WOODOO_DOLL`
  - rotating held item used as a melee curse item
  - hitting an enemy player adds `10` temporary karma to that victim
  - the held item should be consumed immediately after the successful enemy hit
- `LOCKPICK`
  - rotating held item used on enemy team storage inside that base's radius
  - right-clicking a normal chest/trapped chest starts a 10-second countdown above the chest, then grants that player 60 seconds of access to that base team's normal chests
  - starting a normal-chest lockpick should show a big title to all online players on that team saying `<robber> is robbing your team chest`
  - right-clicking an enemy ender chest opens a team-member target GUI unless the player already has active lockpicked access for that base team
  - starting an ender-chest lockpick should show a big title only to the selected target saying `<robber> is robbing your ender chest`
  - lockpick countdowns and the 60-second access windows should show a timer above the clicked chest that is only visible to the player who triggered that lockpick
  - ender chest target selection starts a 20-second countdown above the chest, then grants 60 seconds where right-clicking that base team's ender chests opens the selected player's fake BedWars ender chest until the timer expires
  - once the ender-chest access timer expires, those enemy ender chests should revert to opening the viewer's own fake ender chest again
- `TIME_CAPSULE`
  - rotating held item bought as an `ENDER_CHEST`
  - right-clicking the bought item opens a 27-slot pack GUI similar to the fake ender chest, consumes that item, and rolls each filled slot independently against `save-chance-percent`
  - only the winning slots are serialized into SQLite; failed slots are intentionally lost
  - saved capsules are split into separate `normal` and `test` queues based on whether the source match came from `/bw start` or `/bw test start`
  - when Time Capsule is active in a later match, participants should receive claimed reward capsules from that same queue at match start
  - claimed reward capsules should identify which player packed them when that creator is known
  - `/bw time_capsule view <user>` should list only the creator's currently stored normal-queue capsules, using ids in `MM_dd_HH_mm_ss` format
  - `/bw time_capsule view <user> <time_id>` should open a read-only view of that current normal-queue capsule
  - `/bw test_time_capsule view <user>` should list only the creator's currently stored test-queue capsules, using ids in `MM_dd_HH_mm_ss` format
  - `/bw test_time_capsule view <user> <time_id>` should open a read-only view of that current test-queue capsule
  - if the queue has fewer saved capsules than participants but at least one exists, claimed rewards may duplicate so every participant still receives one
  - each claimed source capsule is deleted from SQLite immediately after that match claims it
- `BRIDGE_BUILDER`
  - right-clicking a block places a piston anchor at the clicked placement position
  - the tunnel should extend from that piston anchor in the player's horizontal facing direction, not from the player's feet
- `HAPPY_GHAST`
  - should take normal damage from players and projectiles, including same-team hits, and use attribute-based knockback resistance; do not add ghast-specific damage or knockback handling in the listener
  - custom `speed` should be applied as a multiplier on the native Happy Ghast move/flying speed so config values below `1.0` reliably slow the mount down
  - summon nameplate should show current health above it alongside the despawn timer
- `UNSTABLE_TELEPORTATION_DEVICE`
  - purchased as a held item
  - right-click activation rolls one teleport outcome
  - random-location outcome must land on a safe block with space above it
  - every destination must also keep the player feet/head inside the arena corner bounds; do not trust `getHighestBlockAt` above the configured map ceiling
  - supports `cooldown-seconds` in `custom-items.yml`
- `MIRACLE_OF_THE_STARS`
  - purchased as a held item
  - right-click activation recalls alive online teammates to base after 5 seconds
  - must fail once sudden death is active and cancel if sudden death begins during the windup
- `SPINJITZU`
  - purchased as a held rotating item using a `BLAZE_POWDER` icon
  - right-click activation grants 10 seconds of spinjitzu, making the user immune to damage while active
  - should raise the user's native `STEP_HEIGHT` so 2-block climbs stay smooth instead of faking the climb with teleports
  - should add a small movement-speed bonus, keep the user hovering about `0.5` blocks above nearby ground, and render a roughly 3-block-tall fiery tornado around them
  - enemy players inside the configured `range` should take `damage` once per second while touching that tornado
  - cleanup must restore the player's previous movement speed and step height on death, quit, world/session exit, and natural expiry
- `TOWER_CHEST`
  - chest deployable that builds a fixed wool tower aligned to player facing
  - uses team wool plus placed ladders, follows the fixed 7-layer popup-tower layout in `GameSessionCustomItemRuntime.TOWER_CHEST_LAYERS`, only fills air blocks inside the map, ignores anti-build placement restrictions, and removes the center chest shortly after placement
- `STEEL_SHELL`
  - purchased as a held item using a `NETHERITE_BLOCK` icon
  - right-click activation builds a temporary bedrock prison around the user for 10 seconds if every shell block fits in air inside the map
  - while active it applies `Resistance V` and then restores any previous resistance effect when the shell expires
- `SHOCK_CELL`
  - rotating held item with model `om:coiled_energy`
  - right-click charges the held item by `10`, up to `100`, and uses the durability bar to display charge
  - shift + right-click fires and resets charge to `0`
  - charge `10-49` fires a straight shock bolt with range equal to charge and half the former damage (`(10 + charge * 0.2) / 2`)
  - charge `50+` fires a spherical shockwave with half the former damage and half the former radius (`charge / 6`)
  - shockwaves break only tracked wool blocks, and a solid block between the wave center and wool prevents that wool from breaking

### 2.9 Match Event Workflow

Prestart event control lives in the team-assign menu:
- left-click `Game Events` to enable or disable events for that match
- right-click `Game Events` to force a specific event or switch back to `Auto Random`

Forced event selection is prestart-only state and should not be conflated with the runtime `activeMatchEvent`.

### 2.10 Setup Workflow

Manager: `BedwarsSetupManager`

Create arena:
- `/bw setup new <arenaId>`
  - seeds `map-lobby` to the executor's current location by default

Status:
- `/bw setup <arenaId>`

Apply keys:
- `world`
- `center`
- `center-radius <int>`
- `corner_1`
- `corner_2`
- `base-radius <int>`
- `anti-build.base-generator-radius <int>`
- `anti-build.advanced-generator-radius <int>`
- `map-lobby`
- `<team>.bed`
- `<team>.spawn`
- `<team>.base-gen`
- `<team>.shop`
- `<team>.upgrades`
- `generator.diamond.<n>`
- `generator.emerald.<n>`

Setup key autocomplete:
- tab completion should prefer canonical team-first keys such as `red.bed`, `red.spawn`, `red.shop`, `red.upgrades`, and `red.base-gen`
- legacy alias forms may still be accepted by parsing, but should not be suggested in autocomplete

Team setup completion feedback:
- when a team gets its last missing setup field (`bed`, `spawn`, `base-gen`, `shop`, `upgrades`), `/bw setup` should send `Team <color> setup complete`
- when the last missing diamond generator is filled, `/bw setup` should send `Diamond generators setup complete`
- when the last missing emerald generator is filled, `/bw setup` should send `Emerald generators setup complete`

### 2.11 Placement Rules

Put changes here:
- match lifecycle -> `GameSession`; match rules -> the `Match*` class of the concern
- event plumbing -> `BedwarsListener`
- setup command behavior -> `BedwarsSetupManager`
- `bedwars.yml` parsing -> `BedwarsConfigLoader`
- shop parsing/model -> `shop/*`
- custom item parsing/model -> `item/*`

Do not push BedWars rules into `OmGames`.
Do not re-introduce large BedWars god classes; use the existing support/runtime split pattern when adding substantial new logic.

### 2.12 High-Risk Invariants

- Only one active `GameSession` should exist at a time.
- `stop()` cleanup must remove tasks, entities, sidebars, displays, and match-only state.
- Team lookup is case-insensitive through `TeamColor.fromKey`, but config keys should stay canonical lowercase.
- Team config keys should use canonical `aqua`; legacy `cyan` should remain accepted where `TeamColor.fromKey` already handles aliases.
- Keep BedWars config parsing tolerant of legacy casing and aliases where the loaders already support them.
- Shop + rotating config are both active after reload because of merge behavior.
- If stats are disabled for a session, progression/wins should not be awarded.
- Outside a running BedWars match, protected BedWars worlds should still block casual terrain changes like farmland trampling unless the player is an allowed editor.
- Outside a running BedWars match, players should not be able to rotate, take from, or break item frames in protected BedWars worlds unless they are allowed editors.
- During a running BedWars match, normal chests/trapped chests inside a team's base radius are locked to that team until that team's bed is destroyed; afterward they are open to everyone.
- If a pending respawn later turns into a true elimination because respawns are no longer allowed, final-death and final-kill stats should still resolve from that original death.
- If a running participant quits while their bed is still alive, or while they still have respawn grace from a pre-bed-break death, keep their team assignment so they can rejoin that running match; otherwise remove them immediately, and if that was the last remaining player on their team, normal team-elimination and win-resolution must still happen from that quit.
- If a participant or spectator quits from the active arena world, move them to the shared BedWars `lobby.spawn` before logout so reconnecting does not leave them stranded on the map.
- If a player joins while outside the running match but still inside a BedWars arena world, non-editor players should be snapped back to the shared BedWars `lobby.spawn` first as a safety net.
- Party EXP should only be paid to players who are still active participants when the match finishes or who disconnect and later rejoin before rewards are flushed; players who leave and do not finish the match must not receive party EXP.
- `netherite_spear` movement boost reuse must be hard-blocked for 5 seconds with native `NETHERITE_SPEAR` cooldown plus short follow-up velocity suppression on denied attempts; do not rely on message-only listener gating.
- Lobby-mode prestart should build a temporary 15x15 barrier platform centered under the resolved `map-lobby` location and restore the original blocks when the session leaves lobby/starts the match.
- Starting a BedWars lobby from the team-assign menu should only teleport players who are currently assigned in that prestart session; unassigned players shown in the menu must stay where they are.
- The team-assign start menu should list online players from the selected arena world and from the shared BedWars lobby world so players waiting in `bedwars_lobby` can be assigned before start.
- Match end cleanup should return all remaining arena spectators to the shared BedWars `lobby.spawn`; `map-lobby` is for prestart/spectate flows, not post-match cleanup.
- `/bw game spectate` can only be run by a player already standing in the active BedWars world.
- When there is no active BedWars session, the shared BedWars lobby world should play a `BLOCK_AMETHYST_BLOCK_CHIME` ambient sound at `0 90 0` for players in that world at random intervals between 30 and 60 seconds.
- Players put into spectator mode by `/bw game spectate` are locked to the active BedWars world until `/bw game out` or session end.
- BedWars full-screen titles should use one shared timing window with fade-in and fade-out instead of per-feature custom lengths.
- Active lobby parkour runs should keep the current timer in the action bar; the redstone reset control should instantly restart the run, the last-checkpoint control should instantly restart the run until a real checkpoint has been reached, and only the exit control should apply the temporary pressure-plate lock.

### 2.13 Common Recipes

#### 2.13.1 Rebalance a shop item

1. Temporary, on the server: change it in `/bw config`. Permanent: edit the bundled `shop.yml` and release an update.
2. Confirm category entry slot exists.
3. Test the purchase path in game.

#### 2.13.2 Add a rotating item

1. Add the item to the bundled `rotating-items.yml`.
2. Add the category entry under `shop.categories.rotating.entries`.
3. If needed, add a linked custom item in `custom-items.yml`.
4. Build and install the plugin.
5. Validate in the rotating shop tab.

If the entry is a rotating team upgrade:
- prefer `shop.categories.rotating_upgrades.entries`
- auto rotation expects `1` rotating upgrade per match alongside `2` rotating items
- manual rotation can override that mix and select any subset of rotating entries
- rotating traps use the same pool, but still render and purchase through the trap queue in `UpgradeShopMenu`

#### 2.13.3 Tune a custom item

1. Temporary, on the server: change it in `/bw config`. Permanent: edit the bundled `custom-items.yml` and release an update.
2. Keep the same `type` unless behavior is intentionally changing.
3. Test spawn, impact, cleanup, and edge cases.

#### 2.13.4 Tune match events

1. Temporary, on the server: change it in `/bw config`. Permanent: edit the bundled `match-settings.yml` and release an update.
2. Adjust `enabled`, `chance-percent`, and weights.
3. Start a match from the team menu.
4. Verify toggle, force-select, title, and event effects.

### 2.14 Validation

After gameplay edits:
1. Plugin starts without stack traces.
2. `/bw start` opens map select.
3. Team setup starts a match correctly.
4. Beds, elimination, respawns, and phase changes still work.
5. Shop purchase paths work.
6. At least one custom item works.
7. `/bw reload` still works.
8. `/bw stop` cleans everything up.

After config edits:
1. Relevant file reloads without warnings.
2. Config-driven items/upgrades/events appear where expected.
3. Existing runtime flows still behave correctly.

### 2.15 Troubleshooting

- `No arenas configured`
  - invalid or missing `arenas` section in `bedwars.yml`

- `World not loaded`
  - arena world exists in config but is not loaded on the server

- shop item missing
  - missing category entry, invalid material, or loader dropped the entry

- custom item not working
  - missing `custom-item` link or missing matching definition in `custom-items.yml`

- forced event not applying
  - verify the match was started from the same prestart session where the force selection was made
  - verify events are not disabled for that match

### 2.16 Contributor Checklist

Before finishing:
1. Put the change in the correct ownership file.
2. Prefer config over Java for tuning.
3. Do not add migration logic.
4. Preserve cleanup paths.
5. Update command or UI text if behavior changed.
6. Run validation or explicitly state what was not run.

## 3) Egg Hunt

### 3.1 Top-Level Layout

- `src/main/java/krispasi/omGames/egghunt/*`
  - Temporary Egg Hunt event implementation.
  - Owns `/egghunt`, persistent egg point storage, runtime timer/countdown, item displays, and sidebar scoreboard.

### 3.2 Command Surface

Egg Hunt admin subcommands:
- `/egghunt add`
- `/egghunt prepare`
- `/egghunt timer <seconds>`
- `/egghunt start`
- `/egghunt clear <near/all/scoreboard>`

Egg Hunt clear behavior:
- `clear near` permanently removes saved egg points within the near-clear radius of the executing player
- `clear all` permanently removes all saved egg points
- if an Egg Hunt session is active, cleared points should also disappear from the live session immediately
- `clear scoreboard` removes the Egg Hunt sidebar scoreboard without deleting saved egg points

### 3.3 Runtime Data Layout

Egg Hunt runtime files live in:
- `plugins/OmGames/EggHunt/`

Files:
- `egghunt.yml`

`egghunt.yml` keys:
- `timer-seconds`
- `points`

## 4) Chess

### 4.1 Top-Level Layout

- `src/main/java/krispasi/omGames/chess/*`
  - Chess game implementation.
  - Owns `/chess`, saved boards, active match runtimes, item displays, interaction boxes, move validation, undo/redo state, timers, and SQLite match/stat logging.
- `ChessManager` is the command/event coordinator.
- `ChessGuiController` owns the inventory GUI and chess hotbar item actions.
- `ChessMatchRuntime` owns one active match on one board timestamp.
- Keep Chess logic inside this package; do not push Chess rules into BedWars or Egg Hunt classes.

### 4.2 Command Surface

Operator subcommands:
- `/chess board build <x> <y> <z>`
- `/chess board blocks <b1> <b2> <b3> <b4>`
- `/chess board blocks reset`
- `/chess board reset`
- `/chess board reset player <player>`
- `/chess board remove <timestamp|*>`
- `/chess match white <player> [player] [player]`
- `/chess match black <player> [player] [player]`
- `/chess match start [board_timestamp]`
- `/chess match spectate [match|*]`
- `/chess match test <on|off> [match]`
- `/chess match cancel <timestamp|*>`
- `/chess match settings do_movement_check <true|false>`
- `/chess match settings visualize_movement_check <true|false>`
- `/chess match settings do_endgame_checks <true|false>`
- `/chess match settings allow_undo <true|false>`
- `/chess match settings show_annotation <true|false>`
- `/chess match settings figure_style <default|flat>`
- `/chess log print [timestamp|*]`
- `/chess log delete <timestamp|*>`
- `/chess log search <player> [player...]`
- `/chess timer off`
- `/chess timer time <duration> [move <duration>] [check <duration>]`
- `/chess timer [match|*] move <duration>`
- `/chess timer [match|*] check <duration>`

Team/player subcommands:
- `/chess`
- `/chess menu`
- `/chess resign`
- `/chess draw`
- `/chess undo`
- `/chess redo`
- `/chess rewind`
- `/chess forward`
- `/chess checkmate`

### 4.3 Runtime Data Layout

Chess uses:
- item displays for visible pieces
- interaction entities for piece hitboxes and board-square click targets
- `plugins/OmGames/OmGames.db`

SQLite tables:
- `chess_matches`
- `chess_match_events`
- `chess_player_stats`
- `chess_boards`
- `chess_active_match_state`

### 4.4 Runtime Notes

- The board is built in `minecraft:bedwars_lobby`.
- The configured board corner is treated as the white A1 side; files run A-H across positive X and ranks run 1-8 toward negative Z.
- Board tiles are 2x2 blocks, with light squares using palette block `b1`, dark squares using `b2`, and movement highlights using `b3`.
- Defaults are `minecraft:smooth_quartz`, `minecraft:coal_block`, and `minecraft:smooth_basalt`.
- A1 is white's left rook square and H8 is black's left rook square.
- Piece item displays use `minecraft:iron_nugget` with `ItemMeta#setItemModel()`.
- Normal models are `om:<piece>` for white and `om:black_<piece>` for black; selected models are `om:selected_<piece>`.
- Multiple boards and active matches may exist at the same time; each active match is identified by its match timestamp and runs on one board timestamp.
- `/chess board build <x> <y> <z>` and `/chess board reset [board]` place board blocks only; square interactions and figure displays spawn when `/chess match start` starts a match.
- `/chess match start` without a board timestamp uses the nearest saved board to the player issuing the command, falling back to the most recent saved board for non-player senders.
- A player may be assigned to any side in any number of concurrent matches; clicked board entities route moves to the match for that entity timestamp.
- Player/opponent commands such as pause, undo, redo, rewind, forward, draw, and resign target the nearest active match that includes the player.
- Each active match board owns 64 square interaction boxes, 32 piece interaction boxes, and 32 item displays.
- Chess board entities are persistent and can be removed with `/chess board remove <timestamp|*>`.
- Chess interaction entities use persistent data and scoreboard tags for identity; do not rely on visible custom names.
- Active non-test matches are saved in `chess_active_match_state` so they can continue after restart until a win, draw, resign, cancel, board reset, or board removal.
- `/chess match test on` disables logging for the target active/next match; `/chess match test off` reenables logging and creates a log for the active match from that point forward.
- During an active match, online team players in the board world are put in Adventure mode with flight enabled and 16-block block/entity interaction reach; this must be restored when they leave the board world or the match ends.
- Chess spectators are put in Adventure mode with flight and no-particle invisibility and receive the spectator exit hotbar item; `/chess board reset player <player>` clears chess reach, glow, flight, and invisibility for an online player.
- Flat figure style uses `om:<side>_<piece>_icon` item models on `minecraft:iron_nugget`; default style keeps the existing standing figure models.
- Pawn promotion uses a forced small inventory selection for bishop, horse, queen, or rook, not captured-piece selection.
- Chess timer durations accept decimal values with optional `s`, `m`, `h`, or `d` units; unqualified match time defaults to minutes and unqualified move/check bonuses default to seconds.
- Chess move selection and move notation should be logged to SQLite, not sent as normal chat messages.

## 5) Bank

### 5.1 Top-Level Layout

- `src/main/java/krispasi/omGames/bank/fortuna/*`
  - Fortuna betting implementation under the Bank root command area.
  - Keep Fortuna logic inside this package; do not push Fortuna rules into BedWars, Egg Hunt, or Chess classes.
  - Only use `OmGames` for plugin lifecycle wiring, command registration, and listener registration.

- `src/main/java/krispasi/omGames/bank/*`
  - Bank account, credit card, terminal, cart, admin GUI, command, listener, and persistence implementation.
  - Keep core Bank logic in this package and keep Fortuna-specific betting logic in `bank/fortuna/*`.
  - Current Bank implementation is logic-first for accounts/cards/terminals/ATM; do not wire terminal block placement, item-sale setup, or final checkout delivery until explicitly requested.

- `src/main/java/krispasi/omGames/OmGamesAPI.java`
  - Runtime bridge API exposed by OmGames for OmVeins integrations.
  - Do not call it during server startup before OmGames has connected its runtime managers.
  - Exposes ATM opening, player balance lookup by UUID, player stock lookup by UUID, Bank item registration, and the optional `boughtKrgStock(UUID)` consumer hook.

### 5.2 Runtime Data Layout

Fortuna runtime files live in:
- `plugins/OmGames/Bank/Fortuna/`

Bank may use shared plugin storage only when the schema is explicitly defined:
- `plugins/OmGames/OmGames.db`

SQLite tables:
- `bank_accounts`
- `bank_account_profiles`
- `bank_account_editors`
- `bank_cards`
- `bank_terminals`
- `bank_terminal_items`
- `bank_cart_lines`
- `bank_stocks`

`bank_accounts`:
- `player_uuid TEXT PRIMARY KEY`
- `player_name TEXT NOT NULL`
- `balance INTEGER NOT NULL DEFAULT 0`
- `created_at INTEGER NOT NULL`

`bank_account_profiles`:
- `account_id TEXT PRIMARY KEY`
- `account_type TEXT NOT NULL`
- `display_name TEXT NOT NULL`
- `player_uuid TEXT`
- `balance INTEGER NOT NULL DEFAULT 0`
- `created_at INTEGER NOT NULL`

`bank_account_editors`:
- `account_id TEXT NOT NULL`
- `player_uuid TEXT NOT NULL`
- `player_name TEXT NOT NULL`
- PK: `(account_id, player_uuid)`

`bank_cards`:
- `card_id TEXT PRIMARY KEY`
- `owner_account_id TEXT`
- `owner_uuid TEXT NOT NULL`
- `owner_name TEXT NOT NULL`
- `frozen INTEGER NOT NULL DEFAULT 0`
- `created_at INTEGER NOT NULL`

`bank_terminals`:
- `terminal_id TEXT PRIMARY KEY`
- `owner_account_id TEXT`
- `owner_uuid TEXT NOT NULL`
- `owner_name TEXT NOT NULL`
- `name TEXT NOT NULL`
- `created_at INTEGER NOT NULL`

`bank_terminal_items`:
- `item_id TEXT PRIMARY KEY`
- `terminal_id TEXT NOT NULL`
- `display_name TEXT NOT NULL`
- `price INTEGER NOT NULL`
- `sort_order INTEGER NOT NULL DEFAULT 0`

`bank_cart_lines`:
- `player_uuid TEXT NOT NULL`
- `terminal_id TEXT NOT NULL`
- `item_id TEXT NOT NULL`
- `amount INTEGER NOT NULL`
- PK: `(player_uuid, terminal_id, item_id)`

`bank_stocks`:
- `player_uuid TEXT NOT NULL`
- `stock_id TEXT NOT NULL`
- `amount INTEGER NOT NULL`
- PK: `(player_uuid, stock_id)`

Files:
- `fortuna.yml`

`fortuna.yml` keys:
- `map-display.width`
- `map-display.height`
- `map-display.map-ids`
- `next-match-id`
- `matches`

### 5.3 Command Surface

Bank root routing is implemented in `BankCommand`.
Fortuna betting commands are implemented in `FortunaCommand`.

Operator subcommands:
- `/bank admin`
- `/bank atm`
- `/bank fortuna`
- `/bank register_items`

Permissions declared in `plugin.yml`:
- `omgames.bank.admin`
- `omgames.fortuna.manage`

### 5.4 Ownership Rules

- Fortuna should own its own commands, listeners, services, config loading, and persistence helpers.
- Core Bank owns bank accounts, credit cards, terminals, terminal items, carts, admin GUI, and future payment flow.
- Use lowercase Java package names, even though the runtime folder is `Bank`.
- Keep Fortuna changes isolated from existing BedWars, Egg Hunt, and Chess behavior unless integration is explicitly requested.
- New Bank accounts are created only for currently online players selected through the `/bank admin` GUI; do not use offline-name chat prompts for account creation.
- Non-player Bank accounts are named accounts created from `/bank admin`; their editor access is managed by toggling currently online players in the account editor GUI.
- Non-player Bank accounts can be renamed from their account detail GUI; player accounts cannot be renamed there.
- Non-player Bank accounts can be deleted from their account detail GUI only through a confirmation menu; deletion removes linked cards, terminals, terminal items, carts, editors, and placed terminal entities.
- Credit-card items store their card id in item persistent data, but real payment economy is not connected yet.
- Credit-card items must come from OmVeins ItemDatabase id `credit_card`; OmVeins returns copies, so do not clone again.
- Credit-card items carry OmVeins persistent data key `om:credit_card` as `BOOLEAN true`; Bank metadata changes must not remove that key.
- Bank-owned cash register items use item model `om:cash_register` and should be registered into OmVeins ItemDatabase under id `cash_register` after OmVeins API initialization.
- Right-clicking a block with a Bank cash register item places persistent terminal display/interaction entities and consumes one item, including in Creative mode.
- Clicking a placed terminal entity opens the owner menu for account owners/editors and the buyer menu for normal players.
- Terminal editing gives the account owner/editor or Bank admin an enchanted stick editor item tagged with the terminal id.
- Left-clicking with a terminal editor opens that terminal's sellable item list; dropping the editor item despawns it, and End Edit removes editor items from the player inventory.
- Terminal sellable items store display name, price, icon material, sort order, and an optional exact block click location.
- Setting a terminal item click location is a two-step editor flow: choose Set Click Block in the item menu, then right-click the target block with the editor stick.
- Right-clicking a registered terminal item click block with a valid Bank credit card in either hand adds that sellable item to the player's cart.
- The terminal buyer GUI also lists sellable items and can add them directly to the player's cart; checkout debits the selected card account, credits the terminal owner account, and clears the cart.
- ATM deposits recognize OmVeins ItemDatabase ids `credit1`, `credit10`, `credit50`, `credit100`, `credit1000`, and `credit5000` by `ItemStack#isSimilar`.
- ATM requires inserting/selecting a valid unfrozen Bank credit card before deposits; deposited credits are credited to that card's owning account.
- ATM deposit opens a deposit inventory; players place recognized credit items into the ATM slots and confirm to deposit the inserted credits.
- ATM withdrawals require the same valid unfrozen Bank credit card, atomically debit the card account balance, and return OmVeins ItemDatabase credit items for the selected denomination.
- Terminal deletion is admin-only, available from the admin-opened terminal detail GUI through a confirmation menu, and removes terminal items and carts for that terminal id.
- Terminal deconstruction is available from the owner menu; it removes placed terminal entities without deleting terminal data and returns the terminal item.
- Giving a terminal item without deconstruction is available only from the admin-opened terminal detail menu, not from the placed-terminal owner menu.
- Terminal checkout currently transfers credits only; physical delivery/inventory integration for purchased goods is intentionally pending.

### 5.5 Fortuna Display Notes

- Fortuna display uses a fixed 3x2 map board.
- Default map ids are `1459`, `1460`, `1461`, `1462`, `1463`, and `1464`.
- `/bank fortuna` opens the operator GUI for creating matches, changing live odds, activating matches, ending active matches as home win, draw, or away win, cleaning the display board, and deleting saved matches.
- Text entry for match names, dates, times, and odds is collected through chat prompts started from the GUI.
- The map display renders an active match first; when an active match is finished, that finished match remains pinned as the result strip while the main display area shows the next upcoming match when one exists, or the finished match itself when it does not.
- The Clean Board GUI action clears the current display render and unpins any finished result; it does not delete saved matches.
- Match deletion is available from the match detail GUI and should remain a deliberate action, not an accidental one-click removal.

## 6) Random

### 6.1 Top-Level Layout

- `src/main/java/krispasi/omGames/random/*`
  - Miscellaneous OmGames utility features that do not belong to BedWars, Egg Hunt, Chess, or Bank.
  - Keep Random features isolated from game-mode ownership unless integration is explicitly requested.

### 6.2 GIF Map Player

- Runtime owner: `RandomGifManager`
- Command owner: `RandomCommand`
- Listener owner: `RandomListener`

Command surface:
- `/omgames gif`
  - OP/default-permission GUI for managing GIF-to-map links.
  - Opens the GIF manager menu.

Permissions declared in `plugin.yml`:
- `omgames.random.gif`

Runtime data layout:
- `plugins/OmGames/Random/gifs/`
  - Server folder where `.gif` files are dropped manually.
- `plugins/OmGames/Random/gifs.yml`
  - Stores persisted GIF filename to map-id links.

Behavior notes:
- The GUI flow is: create new GIF -> choose a `.gif` file from `plugins/OmGames/Random/gifs/` -> choose a map board size -> enter the first target map id in chat.
- Supported board sizes are selected in the GUI and range up to `4x4`.
- Multi-map GIF boards use consecutive map ids from the entered first map id, laid out left-to-right and top-to-bottom.
- GIF animation only advances when at least one linked `FILLED_MAP` from that GIF board is placed in an item frame and at least one player is within `20` blocks of that item frame.
- When no player is near a placed linked map, the GIF runtime resets the renderer state to frame `0` and does not send animation updates.
- Existing map ids must already exist on the server before linking; the GIF manager does not create new vanilla maps.

## 7) Halls of Carnage

### 7.1 Top-Level Layout

- `src/main/java/krispasi/omGames/hallsofcarnage/*`
  - Initial Halls of Carnage implementation.
  - Owns `/hoc`, Halls config/resource loading, lobby menu interaction handling, scenario discovery, and Halls shame persistence.
  - Keep Halls logic isolated from BedWars, Egg Hunt, Chess, Bank, and Random classes.
- `HallsSession` owns the active run and creates its parts, one class per concern: `HallsFloorPlanner`, `HallsFloorBuilder`, `HallsElevator`, `HallsBreakables`, `HallsCombat`, `HallsStorage`, `HallsDrops`, `HallsLives`, `HallsHud` and so on.
  - Each part owns its own state. Reach it through the session: `session.storage()`. Put new logic there, not into `HallsSession`.
- `HallsSessionTrapRuntime` is the session-owned trap placement/ticking helper.
- Camp and boss floors are lists of short `HallsBuildSteps` made in `HallsFloorBuilder`; the elevator spreads them over ticks, commands and loaded saves run them at once. Add new parts of these floors as steps.
- During a boss fight, living participants outside of the arena are brought into it. The elevator stays locked until the arena doors open after the boss is defeated.
- `HallsSessionFloorBuildJob` owns incremental exploration rebuild cursors; keep it session-owned and do not move build scheduling back into a large nested `HallsSession` class.
- `HallsGeneratedTrapPlacement` owns resumable generated-trap candidate preparation and placement through `HallsSessionTrapRuntime`; trap runtime activation must wait until floor loading finishes.
- `HallsSessionMonsterRuntime` is the session-owned first-pass monster flood helper; keep monster spawning/alert cleanup routed through `HallsSession`.
- `HallsModifierTypeLoader` loads configurable exploration modifiers; `HallsFloorModifiers` owns the active floor's stacked modifier effects.
- `HallsResourceManager` discovers bundled Halls content recursively; do not add per-file content whitelists. On every start it replaces game files that an update changed. `installed-files.txt` holds the hash of every file as it was installed, so files that an admin changed are kept until the plugin's version of the same file changes. Then the old one is moved to `replaced-files/<date>/`. Files the plugin never had, such as own rooms, are left alone, and `halls-of-carnage.yml` is never replaced. Nobody has to delete Halls files by hand after an update.
- `HallsFloorJournal` notes on disk which chunks a run has changed, and the few original blocks that were not air. The file is deleted when the run has removed its floor. Files that are left at startup are from a crash; their floors are removed, and their session slots stay blocked until then.

### 7.2 Command Surface

Public subcommands:
- `/hoc menu`
- `/hoc recipes`
- `/hoc scenarios`
- `/hoc sessions`
- `/hoc top`
- `/hoc shame [player]`
- `/hoc tp`
- `/hoc leave`

Operator subcommands:
- `/hoc start <scenario> [player...]`
- `/hoc stop <session_id|*>`
- `/hoc floor <session_id> <floor>`
- `/hoc scenario <scenario>`
- `/hoc give <item> [amount]`
- `/hoc revive <player>`: brings a ghost back at the elevator with half health, and calls off a game over that is counting down
- `/hoc reset confirm`
- `/hoc shame set <player> <amount>`
- `/hoc shame add <player> <amount>`
- `/hoc lobby setspawn`
- `/hoc lobby spawnMenuInteraction [rotation]`
- `/hoc reload`

Permission declared in `plugin.yml`:
- `omgames.hoc.manage`

### 7.3 Runtime Data Layout

Halls runtime files live in:
- `plugins/OmGames/HallsOfCarnage/`
- `plugins/OmGames/OmGames.db`

Files:
- `halls-of-carnage.yml`
- `scenarios/*.yml` (legacy `.txt` and `.yaml` are still parsed if present)
- `level/**`
- `level_type/**`
- `modifiers/**`
- `breakables/*.yml` (legacy `.txt` and `.yaml` are still parsed if present)
- `floors/*.yml`, `research/*.yml`, `loot_pools/*.yml`, `blueprint_pools/*.yml`
- `vegetation/*.yml` (legacy `.txt` and `.yaml` are still parsed if present)
- `traps/*.yml` (legacy `.txt` and `.yaml` are still parsed if present)
- `monsters/*.yml` (legacy `.txt` and `.yaml` are still parsed if present)
- `items/**/*.yml` (legacy `.txt` and `.yaml` are still parsed if present)

SQLite tables:
- `hoc_shame`
- `hoc_completed_scenarios`
  - stores `scenario_id`, `player_uuid`, `completed_at`, `difficulty_id`, and `final_shame`
- `hoc_endless_records`
  - stores each player's highest reached floor per Endless scenario

### 7.4 Runtime Notes

- Halls uses the `om:halls_of_carnage` dimension configured by OmVeins, but must not call `OmVeinsAPI` during startup.
- The human-built lobby is centered near `0 70 0`; automated session/dungeon placement must stay at least 1000 blocks away.
- Players in the Halls world are kept in Adventure mode, with full hunger and natural regeneration disabled.
- Shame leaderboards are ascending because lower shame is better.
- A scenario file has the name, description and camp settings, and names the files it is made of: `floors` (folder `floors/`), `research` (`research/`), `loot-pool` (`loot_pools/`) and `blueprint-pool` (`blueprint_pools/`). Any scenario can use any of these files. Each entry can be a list; then lists in the files are joined, and otherwise the later file counts. A scenario that names a missing file is skipped with a warning.
- Loot pools have the items that exist in a scenario and what breakables drop by rarity. The allowed blueprints and buildings follow from the blueprint pool, and the camp station crafts everything that the research unlocks, so none of these are listed twice. For a new DLC, add files with its own content and list them after the ones it reuses.
- Endless scenarios are the ones whose floors file has an `endless` section, with configurable level-type pools, progression settings, a boss pool, and a fixed boss seed. Modifiers are shared by all scenarios.
- `endless.progression` owns all numeric scaling for Endless floors through decimal starting values and per-module/per-exploration rates. Round each generated floor value to the nearest integer; keep the formula generic so slow rates can hold a value steady across several floors. It also owns the room cap, final-exploration distillery count, and boss cadence. The bundled Endless room cap is 100 base rooms; Untold Depths' More Rooms modifier can add up to 5. If an existing scenario file needs new progression defaults, delete that file and let the plugin copy the bundled version; do not add migration logic.
- Endless floors use three distinct randomly ordered level types per exploration module, followed by camp; a boss floor and camp follow every configured number of modules. Floor scaling follows the Untold Depths progression curve and has no completion floor.
- Endless floor selection uses a per-run seed saved as `endless.run-seed`, so a save/load keeps that run's generated theme sequence while fresh runs randomize it.
- Endless sessions do not accrue or persist shame. Each game-over records the current floor for every participant in `hoc_endless_records`; the lobby leaderboard shows campaign shame and Endless floor records separately.
- When a party descends after the final configured scenario floor, the session displays completion/shame, records completion, deletes the Halls save file, optionally notifies OmVeins through its Halls completion consumer, and then returns players to the Halls lobby.
- Halls run shame is saved in active save files as `shame.current`; final completion shame applies difficulty reduction (`normal` unchanged, `hard` 30% less, `extreme` 50% less) before persistence.
- `/hoc start <scenario> [player...]` allocates a session origin, builds the first start floor/elevator shell, teleports players into it, and tracks changed blocks for cleanup.
- `/hoc stop <session_id|*>` restores changed blocks and returns online players in that Halls world to the configured lobby spawn.
- `/hoc floor <session_id> <floor>` is an OP-only development shortcut for rebuilding an active placeholder floor while preserving elevator transfer chest contents.
- `/hoc scenario <scenario>` is an OP-only debug command that prints the loaded parsed scenario data and the YAML view copied from the active server data folder.
- `/hoc debug` is an OP-only player command that toggles per-player Halls debug messages for generation timing, breakable/trap counts, and monster spawn/cap timing.
- `/hoc recipes` is player-only and requires the caller to be in an active Halls session; it opens a read-only recipe book for that session's scenario with building blueprint locations and station recipe unlock levels.
- `/hoc reset confirm` is an OP-only command that brings back the plugin's version of every Halls game file, also of changed ones, which are kept in `replaced-files`; active sessions must be stopped first. Normal updates do not need it.
- `HallsExplorationGenerator` owns per-rebuild exploration layout planning.
- Halls level types are loaded from `plugins/OmGames/HallsOfCarnage/level_type/*.yml`; legacy `.txt` and `.yaml` files are still parsed if present.
- Level type fields currently parsed are `id`, `name`, `corridor-generation`, `materials.*`, `wall-palettes`, `pillar-palettes`, monster pools, and `vegetation.chance` / weighted `vegetation.types`.
- Wall/pillar palette entries support legacy `special-block` / `special-chance` and the preferred `special-blocks` map for multiple weighted special block chances. Generated wall palette selection is grouped in 7x7 X/Z patches, with per-block special block rolls inside that selected palette.
- Supported Halls `corridor-generation` modes are `normal`, `cave`, `large_corridors`, `maze`, `backrooms`, and `open_halls`.
- Current exploration floors bake layered room, corridor, shell, and walkable masks in memory before rendering; Java then places room shells, corridor openings, lights, props, and normal corridors around interior-only `level/<level_type>/exploration_*.txt` room masks.
- Level type `corridor-generation` is active for exploration floors: `normal` keeps one-block orthogonal corridors, `cave` builds organic tunnel paths, `large_corridors` builds simple 3-wide orthogonal corridors without organic side roughness or branch corridors, `maze` builds close open grid halls, `backrooms` copies the maze-style open-grid halls and then adds long reachability-checked wall runs, and `open_halls` keeps the old room-local maze field. `large_corridors` and `open_halls` room entrances are carved 3 blocks wide.
- Generated room and corridor wall columns should use wall material down through their foundation block instead of placing floor material under walls.
- Room lighting should be embedded directly in generated room ceilings.
- Halls scenario floor ranges are parsed into runtime floor definitions; exploration generation uses the active floor's configured `rooms` count and spreads breakable props from the configured `breakables` count.
- Bundled Dammed Corridors (`dammed_corridors`) has 20 consecutive floors: the standard start room, nine exploration/camp pairs, and Archaic Guard. It uses the Bunker-themed `camps/camp_dammed_corridors.txt` camp, one `10000`-coin key, one global normal blueprint pool, the rare pools per level type of Untold Depths, twelve enabled buildings, no blueprint distilleries, and the Untold Depths research tree only through Conduction; later gear remains eligible for drops but is not craftable.
- Halls exploration floor definitions may set `blueprint-distilleries`; `true` uses the default chain size of `5`, a positive number sets that exact chain size, and missing/false disables distilleries and their HUD line.
- Scenario combat floors may define `boss: <boss-id>`. Boss definitions are loaded from `plugins/OmGames/HallsOfCarnage/bosses/*.yml`; bundled boss resources are copied on first run/reset like other Halls resources.
- If a scenario floor is not explicitly configured but a prior exploration floor is configured, runtime reuses that prior exploration floor definition for the requested floor instead of falling back to the generic 8-room placeholder.
- Exploration floors grow their per-session generation/cleanup radius from the configured room count and retry with larger radii if planning underfills.
- Exploration corridor routing uses turn-aware cardinal pathing over the baked mask, grows primarily through room-to-room corridor clusters instead of connecting every room into one shared corridor spine, rejects short zigzag paths that read as diagonal, adds direct room-to-room loop corridors, and checks reachability from the elevator before the plan is accepted. Normal corridor generation must not add decorative dead-end branch corridors.
- Library corridor generation is a dedicated mode: roughly two thirds of rooms are connected by 3-wide corridors, while roughly one third are disconnected vent-only rooms with normal content/traps but no monster spawn cells. Each disconnected Library room should receive a paired wall vent to a connected room, and vent travel grants 3 seconds of Resistance V.
- The first exploration room connected to the elevator is given extra onward room-to-room exits when enough rooms exist, so the elevator does not feed into a single-path start.
- Exploration corridor rendering builds a complete shell around the planned path before carving walkable cells so bends keep walls.
- Generated corridors use ceiling-embedded light blocks so the walkable corridor remains 3 blocks tall, and the elevator has a ceiling light.
- The elevator exterior vestibule is generated as a sealed mini-tunnel outside the door; opening the door clears only the passage while preserving the vestibule floor, side walls, and ceiling.
- Halls elevators spawn a hidden waypoint-transmitting marker entity at the elevator spawn so participants see the elevator on the vanilla locator bar; keep this separate from the Compass modifier's item/HUD/trail behavior.
- Elevator transitions rebuild exploration floors through a staged session-local main-thread build job: plan, clear old columns, elevator shell, room batches, corridor batches, incremental traps, liquid planning/rendering, vegetation, sculk, fixtures, content batches, chest restore, and door opening. Trap/content work must remain spread across ticks rather than restoring a single bulk post-corridor pass. Session participants receive a phase-labelled percentage loading bar above the hotbar during the rebuild; loading state is cleared on cancellation/arrival.
- Staged Halls floor clears must not clear the protected elevator footprint while players are inside it.
- Active Halls participants should have their respawn location set to the session elevator; normal session exit should restore their respawn location to the configured Halls lobby spawn.
- Elevator floor arrival heals living players for `6` health and revives ghost players with `10` health.
- Halls physics item displays use a 1-tick interpolation delay and short teleport duration for smoother falling/pickup visuals.
- Halls floor loot/drop placeholders should use session-owned physics drops (`ItemDisplay` plus `Interaction`) instead of vanilla dropped item entities; players pick them up by right-clicking with an empty hand.
- Halls physics item displays are fixed, flat item displays with randomized yaw so dropped items read as lying on the floor instead of upright.
- Halls physics-drop pickup inserts the item into the player's currently selected hotbar slot; it should not scan ahead to another empty hotbar slot.
- Halls physics item displays and breakable prop block displays use tiny random per-axis scale jitter to reduce display z-fighting. Trident-based physics drops should use the GUI item-display transform instead of a raised upright offset.
- Halls breakable props are session-owned displays with one interaction. Their models use `HallsModelPart`, like camp buildings and bosses: x and z are the middle of a part, y is its bottom, north is the front. Each prop is turned in one of four directions. Keep them within about one block and below 9 parts, because large floors have over 200 of them; keep cleanup routed through `HallsSession`.
- Halls breakables are in `breakables/<level type>/` and only appear in that level type; each has 8 that fit its theme. Files directly in `breakables/` are shared by all level types, which are the rare ones. A new level type without a folder uses all common ones. Ids have to be unique across the folders, and the 8 should give all four kinds of scrap about equally often.
- Breakable files define `id`, `rarity`, `break-message`, `hitbox-height`, `particle-material`, `sound` (the middle of a block sound, such as `glass` for `block.glass.break`, `wood` if missing), `scrap-drops`, and `parts`.
- Breakable display parts support decimal `offset`, optional `block-data`, and `rotation`/`euler` `[x, y, z]` degrees.
- Breakable drops are in the `breakables` section of the scenario's loot pool, by rarity; a breakable file with its own `loot` list overrides that.
- Generic breakable loot entries `scrap` / `random_scrap` choose randomly from that breakable's configured `scrap-drops`.
- Supported placeholder breakable loot keywords are `wood_scrap`, `iron_scrap`, `diamond_scrap`, `redstone_scrap`, `random_scrap`/`scrap`, `blueprint`/`normal_blueprint`/`rare_blueprint`, and `coin`/`coins`.
- Exploration floors force exactly one rare breakable prop in a random generated room when a rare breakable archetype is available, and normal generated prop slots should use common breakables.
- Generated playable floors may place one 2x2x2 magenta research crate. It is carried as one scaled session-owned `BlockDisplay` cargo above a player, blocks normal interactions/inventory opening while carried, applies Slowness II and Resistance III unless stronger Resistance is active, drops on sneak, and deposits into the elevator hopper for `+1` team research point. When its carrier dies or disconnects it stays on the floor where they were, if there is room.
- Halls vegetation archetypes are loaded from `plugins/OmGames/HallsOfCarnage/vegetation/` and seeded from bundled defaults.
- Vegetation files define `id`, `material`, optional `block-data`, `offset-y`, `scale`, and `random-yaw`.
- Exploration vegetation is purely decorative `BlockDisplay` clutter. It may generate in rooms and corridors, must not place normal blocks, interaction entities, or hitboxes, and generation must avoid trap-reserved cells such as holes and ground traps.
- Vegetation yaw must compensate for `BlockDisplay`'s lower-corner origin so random rotation pivots around the cell center.
- Halls item definitions are loaded recursively from `plugins/OmGames/HallsOfCarnage/items/` and seeded from bundled defaults grouped into category folders.
- Item files define `id`, `name`, `category`, `rarity`, `material`, optional `item-model`, optional `armor-model`, `max-stack-size`, `lore`, optional `recipe` cost map, and an optional `stats` map.
- Bundled Halls armor item resources are organized by equipped slot under `items/armors/helmets/`, `items/armors/chestplates/`, `items/armors/leggings/`, and `items/armors/boots/`.
- Halls player item defaults include first-pass ranged bows/crossbows/tridents; ranged Halls weapons use `stats.ranged` / `stats.ranged-damage`, keep a marked arrow stack in a blocked inventory row for bows/crossbows, and should not consume arrows on shot.
- Armor `item-model` controls the item icon/model; armor `armor-model` is written to Paper's equippable component for the worn armor model.
- Every Halls item has its own texture: `item-model` is `om:hoc_<item id>`, armor uses `om:hoc_<set or item id>` as `armor-model`, and coins, scrap and the placeholder blueprint get `om:hoc_coin`, `om:hoc_<type>_scrap` and `om:hoc_blueprint` in `HallsPlayerItems`. They come from the separate ResourceFitter repository (`content/resource/textures/item/hoc`, `models.csv`); a new item needs a texture and a row there.
- Blueprint item files should not define `recipe`; future building and camp systems should own blueprint/building costs separately from blueprint item metadata.
- Halls scenarios may define top-level `camp.layout`, `camp.team-lives`, and `camp.key-costs`; camp floors use the scenario's shared camp layout instead of separate per-floor camp layouts.
- Camp layout files preserve `X`, `O`, `D`, `L`, `C`, and `N/S/W/E`: `X` is solid, `D` marks a camp door, `L` marks the elevator link point, `C` expands a build plot, and `N/S/W/E` marks the plot anchor/facing.
- Camp state is saved under the shared camp slot, with old per-floor save entries tolerated as a restore fallback. Full hard resets clear shared camp state; life-based camp restarts preserve it.
- Shared camp unlocked door ids are saved as `camps.<id>.unlocked-doors` and restored before camp door fixtures are rendered.
- Camp room walls use the active level type wall palette, camp corner/internal pillar-like columns use the pillar palette, and camp ceilings receive multiple embedded light blocks.
- Camp build-spot floors are rendered as oak planks for visibility and get session-owned `Interaction` hitboxes. Right-clicking an empty plot with a matching blueprint consumes the blueprint and builds the configured building.
- Halls building definitions are loaded from `plugins/OmGames/HallsOfCarnage/buildings/*.yml`; legacy `.txt` and `.yaml` files are still parsed if present.
- Building files define `id`, `name`, `size` (`small`, `medium`, `large`, or the permanent `station` camp-station size), `blueprint`, `implemented`, and `levels.<1|2|3>` with display `parts`, optional `empty-parts`, optional `upgrade-cost` stored-scrap requirements, optional `interaction.give-items` compatibility outputs, and optional `harvest.uses` / `harvest.items` for harvestable buildings.
- Camp Station uses the reserved `camp_station` building id on 7x7 camp plot components, is always present, has no blueprint, cannot be upgraded or destroyed, and owns the scenario's combined Cooking Pot, Weapon Bench, and Armory recipes.
- Storage Locker buildings use the single `storage_locker` building id, open persisted camp-plot inventories with `9/18/27` usable slots by level, use locked filler for unused Bukkit row slots, cannot be destroyed until emptied, and require one matching Storage Locker blueprint for each upgrade to level 2 or 3. Everyone who opens a locker gets the same shared inventory; never make a new one per player, that duplicates items.
- Sculk Purifier buildings have `3` charges per run, reduce only the clicking player's current sculk pressure from their camp GUI, scale the amount by purifier size and level, and require one matching purifier blueprint for each upgrade to level 2 or 3.
- Grindstone buildings have `1` charge per run and increase the held Halls weapon's melee damage by the building level.
- Forge buildings are medium camp buildings with `1` charge per run and repair the held Halls item's durability by `30% * level` of its maximum durability.
- Elevator Drill buildings reduce exploration-floor coin quotas instead of skipping floors. Each built drill applies a multiplicative quota multiplier based on level: `0.9`, `0.8`, or `0.7`.
- Scanner buildings reveal and lock the modifier rolls for the next `level` upcoming exploration floors in the current run.
- Health Totem buildings are large camp buildings with `1` charge per run and increase one player's max health by `2 * level` until the next camp arrival. Multiple health totems may stack on one player when they come from different built plots.
- Speed Totem buildings are small camp buildings with `1` charge per run and increase one player's movement speed by `5% * level` until the next camp arrival. Multiple speed totems may stack on one player when they come from different built plots.
- Sculk Purifier is a single medium camp building id `sculk_purifier` with blueprint `sculk_purifier_blueprint`; do not reintroduce small/medium/large purifier variants unless the schema changes again.
- Camp Station crafting is split into weapons, armor, utilities, and food category views. Camp Station recipes are gated by scenario `research.nodes`; roots are unlocked automatically, normal camp arrivals grant one research point per exploration floor cleared since the previous camp, and life-based camp rewinds preserve checkpoint research state without awarding points.
- Halls research nodes have a one-based `row` (1-5) and `column` (1-9) in the camp station's research menu. Keep every second column free, because the arrows run there. A node with several prerequisites requires any one of them, not all. `icon` is the id of a Halls item; the resource pack has a small `om:hoc_icon_<id>` for each weapon, armor, food and utility item, which the `icon` rows in ResourceFitter's `models.csv` make.
- `HallsResearchMenu` builds that menu, and `HallsResearchCanvas` draws its background, frames and arrows into the title with the font `om:research`, whose letters are pictures. The letter numbers and heights in the canvas have to match `font/research.json` and `textures/gui/research` in the resource pack. Arrows come from the prerequisites, so new research files need no drawing work.
- Building display parts support optional `block-data` and `rotation`/`euler` `[x, y, z]` degrees; part offsets rotate with the camp plot facing marker and display parts are centered against plot centers/facing, including even-sized future plot footprints and scaled display parts. North (-z) is the front of a model, x+ is the left side for someone who looks at the front, and the y offset is the bottom of the unrotated part. `HallsDisplayTransforms.partLocation` and `partTransformation` place the parts of camp buildings, blueprint distilleries and library vents alike.
- Building models are put together from parts with (nearly) equal scale on all axes, so textures are not stretched. Use blocks that are thin already (rods, chains, walls, fences, slabs, trapdoors) for thin parts, avoid block entities such as chests and signs, water (displays do not tint it), and parts whose center is inside the floor or a wall (they turn dark). Keep small buildings within about 1.5 blocks, medium within 3, large within 5, and everything below 4.6 blocks.
- Built camp plots open a building GUI on right-click; the GUI owns building functionality plus upgrade and destroy actions. Upgrade buttons show the stored-scrap cost plus practical effects such as harvest changes.
- Halls save snapshots live in `plugins/OmGames/HallsOfCarnage/saves/` as YAML files keyed by scenario id plus sorted participant UUIDs.
- The current first-pass save schema records scenario, host, current floor, participant UUIDs, player hotbar/armor/offhand contents, ghost flags, per-player sculk pressure, per-player active totem buff levels, elevator chest contents, stored scrap/coins, camp bank/key/team-life counters, research points/unlocked nodes, exploration floors since last camp, and shared camp plot building state including building id, level, harvest counters, and storage locker contents.
- Save snapshots are created/overwritten when a campaign starts, when the elevator leaves a floor, when arriving at a camp floor, when game-over restarts the run at floor 1, and when the host uses `/hoc leave` from the start floor or a camp floor.
- `/hoc leave` is player-only, does not require OP, and only the active session host can use it to save and end the session from the start floor or a camp floor.
- The lobby menu interaction entity opens a GUI flow for New Campaign, Load Save, scenario selection, difficulty selection, and session settings.
- New campaign session settings can toggle online players currently in the Halls lobby, then start the run.
- Starting/loading a Halls session closes any open Halls lobby menu for selected participants before teleporting them into the generated session.
- Load Save lists save files containing the clicking player, allows shift-right-click deletion of those saves, and requires every saved participant to be online in the Halls lobby and outside other Halls sessions before restoring the save.
- Difficulty options are Normal/Hard/Extreme with multipliers `1.0`, `1.5`, and `2.0`; the first-pass implementation scales floor difficulty, coin quota, trapped-room count, holes, and sculk patch count.
- Camp floors with a bottom-edge `L` marker dock that marker just outside the elevator front and carve a south-side layout opening, so large shared camp layouts do not overlap the elevator shell. Older layouts without a bottom `L` still use the north-edge connector fallback.
- Item recipes are parsed as stored-scrap and hotbar item costs. Camp Station lists scenario-unlocked recipes and crafts them from its building GUI.
- The `/hoc recipes` GUI reads the active scenario's allowed buildings, global and level-type blueprint pools, and crafting-station recipe unlocks; it should remain informational and should not craft or mutate state.
- Item `stats` values are written into item PDC as `hoc_stat_<stat_id>` and rendered into item lore for test visibility. `melee-damage`, `attack-speed`, and `durability` are also applied to item meta where Bukkit/Paper exposes the relevant component APIs.
- `vagabonds_club` is the default starter weapon. Every participant receives it when a Halls run starts or fully restarts after game over.
- In a blueprint pool, `normal` / `rare` directly in the file count for all level types that do not have their own.
- Scenario blueprint pools may also be restricted by level type with `blueprint-pools.<level-type>.normal` and `blueprint-pools.<level-type>.rare`; runtime uses the active floor level type first and falls back to the global rarity pool when no level-specific pool exists.
- If a data-folder scenario predates `research.nodes`, the scenario loader may use bundled research defaults at runtime without rewriting the server file; this is a compatibility fallback, not migration logic.
- Blueprint defaults currently cover every buildable GDD building family: grindstone, forge, storage locker, mycelia farm, potato farm, carrot farm, research table, alchemy cauldron, deconstructor, elevator drill, scanner, health totem, speed totem, and the medium sculk purifier. Camp Station is permanent and has no blueprint.
- Breakable loot may reference concrete item ids or category keywords such as `weapon`, `armor`, `utility`, `rare_weapon`, `rare_armor`, and `rare_utility`; `ranged` / `rare_ranged` are no longer supported Halls loot keywords.
- The generic `blueprint` loot keyword rolls the active level type's scenario normal blueprint pool with a small rare-pool chance; `normal_blueprint` and `rare_blueprint` force those pools, falling back to global scenario pools when no level-specific pool exists.
- `/hoc give <item> [amount]` is an OP-only self-target test command for giving loaded Halls item definitions. If `<item>` is `wood_scrap`, `iron_scrap`, `diamond_scrap`, or `redstone_scrap`, the amount is deposited directly into the caller's active session elevator storage and awards the matching test coins. If `<item>` is `research_points` (aliases: `research_point`, `research`, `rp`), the amount is added to the caller's active session research points.
- Halls armor items equip into empty matching armor slots from `/hoc give`; right-click physics-drop pickup still inserts into the selected hotbar slot.
- Halls armor item `stats.armor` maps to real Bukkit `ARMOR` item attributes on the matching armor slot; optional `stats.armor-toughness` / normalized `armor_toughness` maps to `ARMOR_TOUGHNESS`.
- Halls weapon effects are data-driven through item stats where possible: `poison-seconds`, `slowness-seconds`, `stun-seconds`, `chain-targets`, `chain-radius`, `chain-damage`, `aoe-damage`, `aoe-radius`, and `pushback-strength`.
- Halls armor supports data-driven bonus stats: `max-health`, `attack-speed-percent`, `movement-speed-percent`, and `swift-sneak`.
- Halls coin drops use session-owned physics drops but bypass normal inventory pickup; right-clicking the coin adds it directly to the shared session coin counter even when the hotbar is full.
- Halls physics drops settle once they land on a support surface and stop ticking until a nearby breakable prop is destroyed or a new drop is spawned.
- Halls physics drops can land on top of current breakable props as temporary support surfaces; if that prop breaks, nearby settled drops are woken and resume falling.
- Halls food items are catalog items with category `food`; `stats.heal` restores health when consumed while hunger remains locked full, and `stats.sculk-reduction-percent` reduces the eater's personal sculk pressure. Optional food buff stats use normalized keys such as `speed-seconds`, `resistance-seconds`, `regeneration-seconds`, `absorption-seconds`, and matching `*-amplifier`.
- Halls utility items may define `stats.durability`; successful utility activation consumes one durability, while cooldown-blocked attempts do not. Depleted utilities break instead of being consumed on every right-click.
- Mycelia/Potato/Carrot Farm harvest counters persist in camp save state during an active run, but game-over run resets should restock saved farms to their current level's full harvest uses.
- Research Table uses its saved plot counter as blueprint points. Normal blueprints deposit for 1 point, rare blueprints deposit for 2, normal blueprint fabrication costs `5/3/3` points by level, and level 3 unlocks rare blueprint fabrication at double cost.
- Alchemy Cauldron converts any stored scrap type into any other stored scrap type at `4/3/2:1` by level.
- Deconstructor destroys the held recipe-backed Halls item and returns stored scrap from direct scrap recipe costs at `30/40/50%` by level, with fractional recovery rolled per scrap type.
- Halls camp building deconstruction returns the original building blueprint plus one matching blueprint for each completed upgrade that consumed a blueprint; do not refund stored scrap or other upgrade resources.
- Halls utility `smoke_bomb` clears nearby session monster targets, conceals the user from monster target selection for its duration, emits smoke, applies temporary invisibility, refreshes item use-cooldown metadata on use, and uses a per-player cooldown instead of being consumed on right-click.
- Halls utility `warding_totem` gives nearby alive participants Resistance II for 10 seconds and uses a per-player cooldown instead of being consumed on right-click.
- Halls utility `mending_salve` heals `4` health on right-click and uses a per-player cooldown instead of being consumed.
- Halls utilities `lodestone` and `handheld_scanner` are data-driven catalog items using durability/cooldown stats; Lodestone renders a temporary elevator particle trail, and Handheld Scanner reports live monster/debug state, nearby research crate/distillery presence, death fog remaining, and unbroken breakables.
- Placeholder Halls scrap items are split into single-item drops and use max stack size `1` so they do not stack in player inventories.
- Elevator scrap deposit consumes only the currently selected hotbar stack, not every scrap item in the player hotbar/offhand.
- Halls room mask files use `O` for open interior and `X` for internal blocked cells only; do not define outer walls, lights, or prop locations in those room files.
- Every exploration level type ships 50 rooms, `exploration_1.txt` to `exploration_50.txt`; `HallsRoomsTest` checks them. Rooms are turned at runtime, so a turned copy is not a new room. Keep passages at least two blocks wide for large monsters, and three open cells next to each other on the edges for the wide entrances.
- Room styles: Backrooms has few long thin walls, Bunker has cut corners, thick walls, cells and bunk rows, Deep Crypt has square tomb corners, gates and pillars, Factory has symmetrical machine blocks, Frozen Halls has round caves with ice lumps, Howling Corridors has small rooms with scattered rubble, Infernal Chambers has free-standing walls, Library has shelf rows with aisles and reading corners, and Sewer has bent pipe walls.
- Bunker floors lay out wide corridors first, about as long as the rooms need, by branching off the existing ones. Rooms stand along them.
- `HallsLayoutLoader` tolerates old copied room files by stripping a full `X` perimeter and treating non-`X` marker characters as open cells; this is runtime parsing tolerance, not file migration.
- If every participant in a session disconnects, the session is stopped after `sessions.disconnect-grace-seconds`.
- Current Halls implementation is still early; full dungeon generation, real floor progression, polished elevator transitions, full item definitions, full camp building behavior, persistent floor sculk patches, polished trap visuals/config, and polished monster AI/combat are pending.
- Exploration doorway selection must reject side offsets where the room mask has `X` at the edge or first inward cell.
- All bundled files under `hallsOfCarnage/` are discovered recursively from the plugin JAR (or exploded development resources) and copied into `HallsOfCarnage/` when missing. Existing server files are never overwritten at startup; adding bundled content requires no Java file-list update.
- Resource copying excludes the editor-tool filenames `level-maker.jar`, `run.bat`, and `run.vbs` at any nesting depth. Keep server saves and lobby config outside resettable game-content folders; `/hoc reset confirm` deliberately replaces game resources but preserves saved runs and lobby config.
- Resource reset retains an explicit game-folder deletion boundary rather than deleting every server directory. Bundled resources are read and their paths validated before reset deletes existing content; adding a new disposable top-level content family requires updating that boundary, not a per-file list.
- Exploration floors have first-pass session-owned trap generation/runtime for holes, bridged holes, model-display bear traps, model-display proximity mines, swinging blades, wall spikes, Frozen Halls falling ice, Deep Crypt poison darts, and Factory steam vents.
- Trap placement uses the generated walkable mask and BFS reachability before accepting an unbridged pit; pits that would disconnect traversal receive a spruce bridge. This holds for every level type and counts all pits dug before; plans only contain walkable cells that can be reached.
- Trap-generation optimization must preserve floor and room-entrance connectivity checks. Keep fixed-radius spacing lookups bounded and cache immutable geometry only within the generation job; do not reuse mutable traversal state across sessions or replace the configured floor mask with a different connectivity policy.
- Halls trap animation/cooldown logic must use `HallsSessionTrapRuntime`'s session-local scheduler tick, not world time, because the Halls dimension may have frozen or nonstandard time progression.
- Halls boss melee damage must read the weapon's `hoc_stat_melee_damage` PDC value when present, so grindstone upgrades affect the custom boss hitbox path as well as normal weapon damage.
- Halls traps should damage session monsters as well as players when monsters enter their contact, radius, or lane checks, but only while a participant is within 20 blocks of the trap effect/contact area.
- Halls trap archetypes are loaded from `plugins/OmGames/HallsOfCarnage/traps/` and seeded from bundled defaults.
- Trap files define `id`, `kind`, `weight`, optional `level-types`, `block-material`, optional `model-material`, optional `item-model`, `model-scale`, timing, damage/radius, explosion power, and hole size/depth. Bear traps and proximity mines render through item-display models instead of placed physical floor blocks.
- Bunker trap kinds include `army_coffin` and `homing_mine`; Library trap kinds include `enchanted_book`.
- Trap files may define `blacklisted-level-types`; blacklisted level type ids are rejected even when `level-types` is empty. Bundled bear traps and proximity mines are blacklisted from `sewer`.
- Sewer trap kinds currently include `bubbles`, `geyser`, and `pufferfish`. Bubbles and geysers render squished magma/soul-sand display fixtures at the bottom of two-block-deep puddles without replacing the water blocks; bubbles damage contact, geysers use cooldown bursts, splash/cloud/bubble particles, and large knockback without damage, and pufferfish spawns a killable pufferfish trap entity.
- Halls boss archetypes currently define `id`, `name`, optional `ai`, `health`, `health-per-extra-player`, `direct-hit-invulnerability-millis`, `display.solid`, display parts (`HallsModelPart` fields plus `spin` in degrees per tick), the parts of the `totem`, optional `display.hitbox.width` / `height` / `y-offset`, optional display animations, optional animation `apply-base-yaw`, optional animation keyframe sounds (`sound`/`volume`/`pitch` or `sounds` entries), `drops.random-scrap`, and boss-specific sections such as `overdrive` and `archaic-guard`. Boss runtime is session-owned through `HallsSessionBossRuntime`, not normal monster AI. Ranged Halls projectiles are checked during flight against the active boss hitbox because Bukkit does not reliably report projectile hits on boss `Interaction` entities. Overdrive Spawner minions shield the boss while alive; below half health, spawn waves use the full configured minion cap and start their doubled cooldown only after the full wave is cleared. Archaic Guard uses missile, shockwave, radial-wall, spawn, reposition, circle-dash, and boss-placed trap attacks, enrages at its configured phase threshold, spawns unshielded adds, and drops player-targeting poison/wither clouds through the shared Halls poison-cloud helper. Its shockwave and radial-wall reach can be tuned with `archaic-guard.shockwave.max-radius` / `reach` and `archaic-guard.walls.max-radius` / `reach`. Its trap attack reads `archaic-guard.trap.normal` before enrage and `archaic-guard.trap.enraged` after enrage, and places traps through the normal session trap runtime. Boss post-attack cooldowns scale by floor difficulty; the reference table is `Extra Resources/halls_of_carnage/difficulty.md`.
- A boss starts as a totem. The first hit makes it sink, then an explosion hides how the boss takes its place, and only then the fight, the boss bar and the attack timer start. Its health is for the living players who are there, and grows when more join the fight.
- `HallsBossBody` makes bosses solid with invisible, scaled shulkers that ride empty displays, because displays have no collision and a shulker on its own snaps to whole blocks. `display.solid: false` turns it off.
- Explosions have their own hit cooldown on bosses, so the arrow that causes one does not cancel it.
- Boss attacks never move displays themselves. They call `setPose(animation, tick, height)`, and the boss tick draws exactly one pose per tick (idle when no attack set one). Heights of jump, slam and retract come from the code and also move the hitbox, so do not add them to the yml animations as well. All boss parts are at the same location; their place in the model is in the transformation and turning uses the entity's yaw, so they turn around one axis and stay together. No pose goes below the floor.
- Change moving display transformations with `HallsDisplayTransforms.transformSmoothly`. Setting an interpolation delay without a changed transformation makes clients replay the last movement.
- `direct-hit-invulnerability-millis` counts per player, so teammates do not cancel each other's hits. The boss glows shortly after every hit that counted.
- Expanding boss circles extend `GroundWave`: they end at the arena walls and when the boss enrages. Low ones can be jumped over, tall ones have gaps. Every attack shows its real area before it hits, and the missile keeps one target per shot.
- Halls poison clouds use `HallsPoisonClouds`; Poison Bomb targets session monsters, while Dammed Librarian and Archaic Guard clouds target alive participants.
- Halls monster archetypes are loaded from `plugins/OmGames/HallsOfCarnage/monsters/` and seeded from bundled defaults. Parched must resolve to the actual `PARCHED` entity type, not a Husk fallback. Ravagers are intentionally weaker than vanilla for Halls; bundled health is `10` and bundled `attack-damage` is `2.0`. Drowned and 10-HP guardians are bundled for Sewer pools.
- Monster files define `id`, `name`, `entity-type`, `health`, optional `baby`, optional `slime-size`, optional `scale`, optional `movement-speed-multiplier`, optional `attack-damage`, optional `equipment.main-hand`, and optional `equipment.armor.<helmet|chestplate|leggings|boots>`.
- Monster files may define `death-children.<monster-id>: <count>` to spawn configured child monsters at the same position when the parent dies; Brooding Mother and the Splinter family use this for splitting.
- Special Halls monster death/attack behavior currently includes data-driven monster splitting, Dammed Librarian poison clouds on attack/death, and Rotting Soldier delayed non-block-breaking explosion.
- Halls modifier archetypes are loaded from `plugins/OmGames/HallsOfCarnage/modifiers/` and seeded from bundled defaults.
- Modifier files define `modifiers.<id>.type`, `display-name`, `icon`, `weight`, and `effects`.
- Modifier files are directly in `modifiers/` and count for every scenario: `shared.yml` on all level types, other files on the level type they are named after. A folder `modifiers/<scenario_id>/` can add modifiers to one scenario. `without-modifiers` in a scenario file leaves modifiers out, such as Death Fog in Dammed Corridors.
- Modifier effects include `enemy-health-multiplier`; duplicate modifiers stack multiplicatively.
- Exploration floors roll three modifiers. Each slot has `max(0, min(100, 50 - difficulty))%` chance to roll from the good pool; otherwise it rolls from the bad pool.
- Duplicate modifiers are allowed and their effects stack or multiply.
- Modifier reveal pacing is intentionally slow enough for players to read each selected modifier during elevator descent.
- Implemented modifier effects include coin/enemy/trap/loot/sculk multipliers, special enemy pool inclusion, extra rooms, longer corridors, death fog, trap-kind boosts, and Compass.
- Death Fog warns at 3 minutes, 1 minute, and 30 seconds before the wither timer begins.
- Compass modifier now grants a rendered floor map instead of an elevator compass. One stack shows the generated floor and participants; two or more stacks also render session monsters. The elevator itself is handled by the vanilla locator bar waypoint.
- `halls-of-carnage.yml -> elevator.locator-icon-item-model` stores the intended resource-pack item-model id for the elevator locator icon placeholder; current runtime keeps the waypoint marker name/range and persists the configured id as plugin metadata until a public API exists for changing the vanilla locator icon.
- Session monster spawning clears native/random equipment first, then applies only gear explicitly defined in the monster resource file. Session monsters that fall into generated holes are killed.
- Session monsters are persistent, have far-away removal disabled, and should prioritize alive participants over ghost players as targets.
- Session monsters normally acquire targets only at close range; breakable destruction and elevator scrap deposits alert nearby spawned monsters at long range. Smoke Bomb concealment clears and suppresses targeting for its duration, and Creative/Spectator participants are ignored by monster target selection.
- Exploration monster spawning has no finite total spawn budget. It fills to a live cap, extends that cap periodically based on floor difficulty, reduces the cap by one when an alive participant kills a session monster, and adds one cap slot for each session slime created by slime splitting. Direct spawn attempts stay on a fixed 5-second interval. Less/more-enemy modifier effects change the cap-extension interval, not the initial live cap. After 3 minutes on a floor, the cap-extension cooldown tightens by 1% of its base length per successful spawn until it reaches the 5-second minimum; after 15 minutes, the level type's full special monster pool may spawn.
- Easy difficulty uses a 3.0 shame multiplier, 0.85 floor difficulty multiplier, half sculk gain, half initial enemy live cap, 1.5x direct spawn interval, 1.5x cap-extension interval, and 0.75x coin quota before floor modifiers.
- Each extra participant after the first adds 33% to the exploration monster live cap and cap-extension speed before modifier cap-extension multipliers apply.
- Level type `monsters.common` and `monsters.special` are parsed into runtime pools; exploration floors spawn a first-pass session-local monster flood from the active level type.
- Breaking Halls props and depositing elevator scrap alert nearby spawned monsters toward the nearest participant.
- Exploration monsters avoid first-person-visible spawn cells, drop no loot/XP, and increase their live spawn cap by 5% for every minute spent on the floor.
- When the alive participant with the highest sculk pressure is at least `100%`, each monster spawn has a flat `20%` chance to spawn a warden instead.
- Exploration floor scenario field `traps` means the number of rooms that should receive traps, not the raw trap count.
- Exploration floor scenario field `traps-per-room.min` / `traps-per-room.max` controls how many normal traps Java attempts inside each trapped room.
- Hole/pit generation is controlled separately by scenario floor field `holes`.
- Sculk patch generation is controlled separately by scenario floor field `sculk-patches`.
- Sculk patches convert floor blocks to sculk and place sculk veins in air; alive participants standing in a sculk patch accumulate personal sculk pressure used for warden-spawn chance only. Ghosts do not gain sculk. The HUD and save schema should keep that pressure per player. Sculk generation must avoid trap-reserved cells, including carved pit cells.
- Sculk pressure should rise gradually, not spike during short crossings; generated sculk patches may attach veins to floors, walls, and ceilings, but sculk veins must only enable faces attached to solid neighbor blocks and must stay inside generated walkable floor bounds.
- Sculk pressure no longer applies Weakness, Slowness, Darkness, eating blocks, or hunger changes; keep those effects out unless the design changes again.
- Halls ghost mode is Adventure-mode invisible player state, not spectator mode. A lethal hit drops the player's carried gear as session physics drops, blocks inventory/pickup interactions, and revives the player on the next floor.
- If all online session participants are ghosts, the run restarts from floor 1 after 10 seconds.
- Exploration floor layout templates are loaded with runtime rotations so repeated room files can appear in different orientations.
- Exploration floor generation uses a fresh random seed per floor rebuild/session attempt instead of replaying the same layout from scenario and floor id.
- Trap placement reserves occupied cells before breakable placement; breakables should not spawn on trap footprints.
- Hole traps choose a rectangular configurable 5x5-15x15 room-interior mask that may intersect internal blocked room cells/pillars, but only open room floor cells are carved into the actual pit; they may generate near doorway zones and must add a wooden bridge when the carved pit would break floor reachability.
- Hole trap masks may overlap prior hole masks, but normal traps should still avoid occupied pit cells and trap footprints.
- Hole bridge placement should preserve reachability from each generated room entrance to every non-hole open cell in that room, not only whole-floor reachability from the elevator.
- Proximity mines trigger in a larger radius, reserve/validate a 3x3 obstacle footprint for traversal, and use configured trap damage instead of vanilla explosion entity damage.
- Swinging blade traps use a stretched ceiling `BlockDisplay` rail plus a moving vanilla iron-sword `ItemDisplay` blade by default, and should damage during the whole swing cycle without debug particles.
- Wall spikes and poison darts mount from adjacent room walls as display-only fixtures instead of solid blocks, and wall-trap candidates should stay away from room entrances.
- Wall spikes animate a sword display inward from the wall and check a forward lane through both extension and retraction, up to their configured radius, defaulting to 3 blocks and stopping at walls.
- Falling ice traps may use display-only ceiling fixtures when configured, spawn temporary falling block-display shards around the trap cell, and must not place solid trap blocks; `ceiling-material: AIR` keeps the trap position hidden.
- Poison darts trigger from a wider forward warning lane with one extra block of reach, but the rendered dart line and damage use one narrow forward lane, defaulting to 5 blocks with a 3-second cooldown. They click and fly 8 ticks later. Traps that work in intervals give a sound and particles 14 ticks before they go off, falling ice marks where it lands, and players can jump over bear traps. Proximity mines beep with red particles for a second and then explode, no matter who stays.
- Steam vents are Factory-only timed floor traps. They render as a display fixture and alternate between safe and harmful intervals; during the harmful interval they emit smoke/cloud particles and damage players and nearby session monsters in a 3x3 area.
- Frozen Halls defaults to `cave` corridor generation, which uses organic biased tunnel paths. `large_corridors` is reserved for simple 3-wide orthogonal corridors.
- Deep Crypt defaults to `maze` corridor generation, which uses close room placement plus mostly open grid-locked halls with some pillars/wall ribs and extra entrances. The prior room-local maze field remains available as `open_halls`.
- Infernal Chambers defaults to `large_corridors` corridor generation.
- Factory defaults to `open_halls` corridor generation.
- Backrooms defaults to `backrooms` corridor generation.
- Sewer defaults to `sewer` corridor generation and water liquid generation. Sewer corridors are 5 blocks wide with the 3 inner cells rendered as 2-block-deep liquid channels, with short dry one-cell offshoots into rooms/elevator. Sewer first-room placement branches off a main corridor instead of opening directly in front of the elevator. Sewer room puddles are intentionally very common, may touch room borders, may merge with other liquid without separating walls, and are non-blocking; breakables may spawn in liquid cells and should be placed two blocks lower.
