# Changelog

## 0.8.0 — 2026-12-27

- New languages: Spanish, Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. All texts are translated, 16 languages in total. Players get the language of their Minecraft client automatically or pick one with `/language`. Vystorm Core 0.92.0 has the same languages for its own menus and the language selection.

## 0.7.0 — 2026-12-20

- The game menu (`/games`) is simpler: every course shows the icon of its mode (jump and run, elytra, spleef, ice ball, minecart), the course id appears under the name only where it differs from it, and the "Click to play" line on every row is gone from the screen (the chest menu keeps it).
- New "Quiet HUD" switch at the bottom of the Play tab, the same as `/games hud quiet|normal`.
- Shorter tab names in `/games`: "Rankings" and "Manage". "Create course" is the highlighted button of the Manage tab.
- Course and arena menus: shorter texts ("No gates yet." next to the "Add gate here" button, "No spawn points yet.", "Save floor", "Reset stats", and "Strength" for ring boosts with "Blocks per tick" as its tooltip).
- Requires Vystorm Core 0.88.0 or newer.

## 0.6.1 — 2026-12-17

- Everything is on by default again (with Vystorm Core 0.85.0 or newer): a new install starts with all features on, exactly as shipped, and there is no "click to set it up" line any more. Switch off what you do not want in `/vadmin features VystormMinigames` or in the setup wizard (`/vadmin setup VystormMinigames`), which is now optional. Noisy chat messages are off by default. A server that installed this plugin with Core 0.84.0 and never changed it gets its features switched on once when Core 0.85.0 starts; anything you chose yourself stays as it is.
- The ice-ball battle is on from the start like the other modes (`iceball.enabled`).
- Inside: the code is split into smaller parts by feature, the way Vystorm Core is. Apart from the points above, commands, permissions, configs and saved data stay the same.
- Requires Vystorm Core 0.88.0 or newer.

## 0.6.0 — 2026-12-16

- Runs on Folia: jump and run, elytra, spleef and ice-ball rounds play there. Each arena runs on the thread of its own region and each player on his own; teleports into and out of a game wait until the player has landed. Off on Folia, with one console line: the `pushing` course rule cannot switch pushing off and ice-ball team names are not coloured, because Folia has no shared scoreboard for the teams. Paper, Purpur and Spigot keep everything as before.
- Requires Vystorm Core 0.88.0 or newer.
- Course menu (screen and chest): the five best times of a course each have a remove button with a confirmation, so an admin can take out one cheated or bugged run without resetting the whole leaderboard. The player's next run counts again as usual.

## 0.5.1 — 2026-12-12

- Minecraft 1.20.6 only: a click on a course in the `/games` menu starts it again. Before, nothing happened; `/games play COURSE` was not affected.
- Minecraft 1.20.6 only: during a run, players can no longer craft or move items into other inventories. That rule was not applied there and every click wrote an error to the console.

## 0.5.0 — 2026-12-09

- New installs start with all gameplay features off. They switch on when you run the setup wizard: Vystorm Core shows admins a "Click to set it up" line when they join, or type `/vadmin setup VystormMinigames` (from the console `/vadmin setup VystormMinigames all`). Existing servers keep their current settings.
- New game: ice-ball battle. Players join an arena from `/games`, `/games play ARENA` or `/games join ARENA` and are put straight into it; there is no lobby. When enough players are in, a countdown runs and the round starts where they stand, on a timer (default 3 minutes).
- Hearts are the lives (default 3). Every hit of an opponent's ice ball costs hearts (default 1, half hearts possible), and nothing heals during a round: no natural regeneration, saturation, food or potions. At zero hearts a player is out and watches as a spectator until the round ends; there is no death screen and nothing is lost. When the time runs out, the most hearts left win, then the most hits.
- On Minecraft 26.4 and newer the weapon is Minecraft's own ice ball. On older servers it is the snowball, which only costs hearts inside a running round; a snowball thrown anywhere else stays harmless. `iceball.weapon: snowball` in config.yml uses snowballs everywhere.
- Every player starts with 16 ice balls. Refill points, placed by the admin, give more ice balls (default 4) and refill after 15 seconds; a full refill point shows snowflakes, so players see where to go.
- Team rounds: set 2 to 8 teams in the arena menu. Players are shared out evenly at the start, wear armour in their team colour and get a coloured name tag; hits on team mates do nothing; a team is out when all its members are; at the timer the team with the most hearts left wins. Spawn and refill points can belong to one team.
- Setup in the arena itself: `/games create ARENA iceball`, mark the region with the wand, then add spawn and refill points where you stand from the arena menu (or `/games iceball spawn|refill add [team]`). A test round alone checks the points.
- The round explains itself with titles, the action bar, the health bar and Minecraft's own sounds; nothing is announced in chat. Wins count on the same top lists, placeholders and Vystorm Boards sources as spleef.
- Highscore rounds, a simpler kind of ice-ball round on time: switch an arena to "Highscore" in its menu (or `/games iceball mode highscore`). Nobody loses hearts or is out; every hit scores points for the thrower (default 1), and a hit player cannot be scored on again for one second. The round runs the full timer (default 3 minutes), the highest score wins, a tie goes to the player hit fewer times, then a draw. Teams score the sum of their members. The action bar shows the score, the place and the time, and the last ten seconds count down in red with a tick.
- Optional automatic refill for ice-ball arenas: one ice ball every few seconds, up to the starting amount (off by default).
- Best scores of highscore arenas are kept per arena for all time and for the current week: `/games top ARENA`, placeholders (`%vystorm_minigames_ARENA_score_top_1_name%`, `..._score_week_...`, the own `..._score%`) and Vystorm Boards sources `minigames:ARENA:score` and `minigames:ARENA:score-week`. The end title shows a new personal best.
- Requires Vystorm Core 0.84.0 or newer.

## 0.4.2 — 2026-12-09

- Spleef rounds run on game time. The floor decay, the time allowed on the rim, the countdown and the pause after a round now count server ticks instead of wall-clock seconds, so a slowed or lagging server (for example `/tick rate 4`) no longer removes the floor faster than players can react. An admin test round alone now shows the floor decaying ring by ring after the arena's decay time and lasts until the admin falls.

## 0.4.1 — 2026-12-07

- Requires Vystorm Core (the no-Core Lite mode was removed).

## 0.4.0 — 2026-12-06

- Timed starts check the course world. Admin test runs are marked as practice. Snapshot recovery retains unreadable items and blocked return destinations, and staff can retry online recovery with `/games reload`.
- Finish rewards and cooldowns survive restarts independently of public standings. Players can inspect past layouts and join a rematch queue. Builders can reuse course settings, preview floors and place lobby signs in another world.
- Course edits are written before they affect live runs. Checkpoints can be inserted before the finish. Spleef recovery waits for the arena world, and extra players can queue for later rounds.

- The games menu now includes session controls, rankings, a return to the hub and an admin course picker. The inventory menu pages through every available course. Use `/vminigames` as another name for `/games`.
- Admins can create courses, place gates and edit command lists and floor blocks from the menus. Course deletion and the End round button ask for confirmation.
- Walking starts and join signs respect play permission. Participants can always leave. Course suggestions and the play menu follow the enabled modes.

- Servers can now run timed parkour without Vystorm Core. Players walk through the start, pass checkpoints in order and see their finish time in chat. Lite mode reads your open parkour courses when the server starts.
- Install or update to Vystorm Core 0.66.0 or newer for elytra, spleef, in-game course setup, menus and saved scores.

## 0.3.0 — unreleased

- Spleef arenas: a queue (`/games join`, the player menu, join signs), a countdown when enough players wait, a vote
  to start with fewer (`/games start`), rounds where the arena tool breaks floor blocks at once and without drops,
  optional snowballs that break floor, out below the lose height, out of the arena or after standing on the rim too
  long, the last one standing wins, players who are out together share a draw.
- The floor vanishes from the edge after a time per arena (layer by layer from the top), so no round lasts for ever.
- The floor is saved by the admin (`/games spleef floor`) and restored after every round, after a server stop and
  after a crash; nothing melts, forms or spreads inside an arena.
- Players' things are put away for a round and given back after it exactly as for a run (also after a quit, a
  death or a crash). Out players watch as spectators inside the arena (switch "spectators in spleef").
- Wins and rounds per player: `/games top ARENA`, placeholders and the Boards source `minigames:<arena>:wins`.
- Arena menu (screen and chest): spleef settings, floor, spawn points, test round, end the round, reset statistics.
- A player waiting for or playing on an arena cannot start a run, and a runner cannot join an arena.

## 0.2.0 — unreleased

- Elytra courses: rings in the air flown in order, a launch point where players start gliding, boost rings (along the
  ring, along the view, or restore a minimum speed) with a speed cap, rules for fireworks (forbidden, allowed, only
  course rockets), the ground, water, traps and walls, and a course elytra.
- During an elytra run riptide, wind charges, mace bursts, spear lunges, knockback and pushes from other plugins are
  refused unless the course allows them; a missed ring is reported and the next rings do not count.
- Rings are shown to players as block displays visible from far away; the next ring glows for each runner.
- "Check the course" flies an elytra course with a flight model and warns about rings that are hard or impossible to
  reach.
- Setup: `/games create ID elytra`, `/games launch`, `/games ring boost`, elytra rows in the course menu.
- An elytra course with "Course elytra" off and no glider in the kit cannot be opened, and runs on it do not start
  (the message names the fix), instead of putting players back to the start again and again.
- A course check that fails is written to the server log with the course id.
- Course files keep their layout fingerprint: a course file whose gates or timing rules were edited while the server
  was off starts a new leaderboard at the next start, as `/games reload` does.
- After a run ends (any reason, also a quit or a crash) the player is no longer thrown into a new run at once: walking
  starts wait until the player kept moving away from every START gate for a second, and a player whose old position lies at
  a START gate is put at the course's exit point (`/games exit`, default the START spawn). Before, a course whose
  start is entered by falling restarted at once after every finish and put the player's things away again.
- Players without the resource pack get the player menu (`/games`) as a chest with one item per open course (best
  time, players on it, a click plays it); before, they only got the list in the chat.
- Course menu: the "Damage" rule shows off and on as the other rules do (red OFF, green ON, in the words Vystorm Core
  uses in each language); "Fall damage only" and the other choices stay in the choice colour, as in Core's own lists.
- Admins without the resource pack get the course menu (`/games edit`) as a chest in the order of the screen: a title
  item for rules, elytra settings, gates and actions, then one item per row with its value, description and what a
  click does (left and right click step through values, shift for ten steps; deleting a gate and resetting the
  leaderboard need a second click). Before, Core's automatic dialog listed all section titles first and every rule
  after "Actions". Lists of commands are shown but can only be changed on the screen or in the course file.

## 0.1.0 — unreleased

- First version: jump and run courses with start, checkpoints and finish gates (wall, ring or pressure-plate box),
  rules per course in the course menu, crash-safe saving of the player's things, times in milliseconds,
  leaderboards with placeholders and a source for Vystorm Boards, setup with `/games` commands and a wand.
- `/games reload` reads hand-edited course files and leaderboards without a restart; runs on courses whose gates or
  timing rules changed end, the others go on.
- Split times against the personal best at every checkpoint, in the action bar.
- The pushing rule works for players on the main scoreboard in no other team; the course menu says when it cannot.
- Fixed course effects come back when they run out or are removed during a run; hidden players stay hidden for
  players who join during a run and are all shown again afterwards.
- A run cannot start in a vehicle or while dead; a death without the damage rule restores the player after the
  respawn; no fall damage after a reset to a checkpoint.
