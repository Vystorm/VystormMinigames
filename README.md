# Vystorm Minigames

Jump and run courses, elytra courses, spleef arenas and ice-ball battles for Paper, Purpur and Spigot 1.20.6 to 26.x,
built on Vystorm Core (0.84.0 or newer). Admins build a course in the world and set it up in the game; players run it, see their time,
fall back to their last checkpoint and get a best time and a leaderboard per course. Spleef arenas have rounds
instead of runs (see "Spleef arenas"). Minecart courses follow in a later version on the same framework.

- Players walk through the start (or use `/games` or `/games play COURSE`), pass the checkpoints in order and cross
  the finish. Time comes from the clock, in milliseconds, so server lag never makes a run faster.
- At every checkpoint the action bar shows the split against the player's best run on that course layout
  (`+0.412` slower, `−1.203` faster, reset penalties included); before the first finished run there is nothing to
  compare with, so no split is shown.
- A player's own inventory, armour, effects, game mode, flight, health and position are put away before the run and
  given back after it, also after a disconnect or a server crash (restored on the next join).
- After a run (finished, left, reset by a rule, quit, crash) nobody is thrown into the next run: walking or falling
  through a START gate starts a run again only after the player kept moving more than 2 blocks away from every START gate for
  a second (standing still does not count). A player whose old position lies at a START gate (every walking start saves the step right before the
  gate) is put at the course's exit point instead: `/games exit` sets it where you stand, `/games exit clear` goes
  back to the default, the START spawn.
- During a run nothing drops, nothing is picked up and items cannot be moved into containers. "Death" is never a
  real death: the player is put back to the last checkpoint with full health.
- Course regions are protected: only an admin editing that course can change blocks inside.
- Leaderboards show in `/games top COURSE`, in the menus, through placeholders and on Vystorm Boards.

## Building from source

Use JDK 25 and the Gradle wrapper. Supply a compatible Vystorm Core JAR and the libraries directory of a Paper 1.20.6 installation. The standard build compiles Java 21 bytecode, checks compatibility with those libraries and runs the test suite.

```sh
./gradlew build --no-daemon -q -PvystormCoreJar=/path/to/Vystorm_Core.jar -Ppaper1206Libraries=/path/to/paper-1.20.6/libraries
```

The plugin JAR is written to `build/libs/VystormMinigames-<version>.jar`.

`/games`, `/minigames` and `/vminigames` open the same menu. Choose Play or Leaderboards,
manage your current run or round, or return to the hub. Admins can choose Manage courses to create or edit a course.
To delete a course, use `/games delete COURSE` and confirm the named course in the dialog or with
`/games delete COURSE confirm`. This ends active play and removes the course and its saved arena floor.

## Setup in five steps

1. `/games create sky parkour` creates the draft course `sky` in your world and puts you in edit mode.
2. `/games wand`, then left click one corner and right click the opposite corner of the course area;
   `/games region` sets the region. `/games floor Y` sets the height below which players are reset.
3. Stand where the start goes, look along the course and type `/games gate add start` (a wall gate 3 by 3;
   `/games gate add start wall 5 4` for another size). Add checkpoints the same way (`/games gate add checkpoint`
   is a pressure-plate sized box on the block you stand on; `wall W H` and `ring R` also work), then
   `/games gate add finish`. Holding the wand shows the gates as particles.
4. `/games edit sky` opens the course menu: rules, gates (teleport, move here, delete), kit, test run. Without the resource pack it is a chest in the same order (left and right click change a value, shift + right click twice deletes a gate).
5. `/games open sky` opens it for players. `/games close sky` closes it again.

## Rules per course (course menu)

| Rule | Default | Affects times |
| --- | --- | --- |
| Elytra allowed | off | yes |
| Firework boost allowed | off | yes |
| Effects: cleared and blocked, or a fixed set (taken from your current effects; given again when it runs out or is removed, milk does not clear it) | cleared | yes |
| Ender pearls (and chorus fruit) allowed | off | yes |
| Riptide allowed (kit tridents keep Riptide) | off | yes |
| Damage: off, fall damage only, on | off | no |
| PvP | off | no |
| Pushing (off: runners are not pushed and push nobody, see below) | off | no |
| Buttons and levers (pressure plates always work) | off | no |
| Hide other players (also players who join during the run; all shown again at the end) | off | no |
| Checkpoints in any order | off | yes |
| Penalty per reset (ms) | 0 | yes |
| Time limit (s, 0 = none) | 0 | no |
| Start by walking (off = menu or command only) | on | no |
| Restart at the start | on | no |
| Allowed commands during a run (`/games` always works) | none | no |
| Finish commands: first finish, every personal best, every finish with a cooldown | first finish | no |
| Kit (items given for the run, edited in a chest) | empty | yes |

A change to a rule marked "affects times", or to the gates, ends the runs on that course and starts a new
leaderboard; the old list is kept in the file. The course menu also has "reset leaderboard".

Pushing: with the rule off, a runner is put into the plugin's own scoreboard team `vmg_nopush` (collision off) for
the run. This is done only for a player who sees the main scoreboard and is in no other team, because scoreboard,
tab and rank plugins manage teams themselves; for anyone else the rule is left alone and the course menu says it is
not active for that player. The team is removed again when the plugin starts and stops.

A run also ends without a time when the time limit is up, when the player leaves the region sideways or upwards for
more than 3 seconds (falling out through the bottom is a reset to the last checkpoint), or on a death that skips the
damage rule (for example `/kill`): the player's things come back after the respawn. A run cannot start while the
player sits in a vehicle or is dead, and runners cannot get into vehicles.

## Elytra courses

Rings in the air, flown in order. A run starts at the course's launch point: the player gets an unbreakable course
elytra (rule "Course elytra"), is put there and starts gliding at the start speed in the launch direction. The timer
starts at the start ring. A missed ring is reported; the rings after it do not count until the player flies back
through it or uses `/games reset` (back to the last ring, gliding again at the start speed along that ring).

Setup:
1. `/games create sky elytra`, then the region with the wand and `/games region` as for jump and run.
2. Fly to where the start ring goes, look along the course: `/games gate add start` (a ring of radius 4 facing your
   view; `ring R` for another radius). Rings stand upright unless you look up or down by more than 10 degrees.
3. Fly back a bit and `/games launch`: the launch point and direction are where you are and look (at least 0.5 m before
   the start ring).
4. Add the rings with `/games gate add checkpoint` and the last one with `/games gate add finish`. New rings boost
   by 0.3 blocks per tick along their facing; change it with `/games ring boost N none|facing|look|restore [strength]`
   or in the course menu (gates section).
5. `/games edit sky`, "Check the course" (see below), then `/games open sky`.

Boost kinds (strength 0.05 to 1.5 blocks per tick; 1 block per tick = 20 m/s): along the ring's facing (the default,
easiest to plan), along the player's view (players can aim it), restore a minimum speed (raises the speed to the
strength if lower; a row of such rings going up lifts players without flying, the check warns about it). After every
boost the speed is limited to the course's speed cap (default 3.0 = 60 m/s, at most 3.5).

| Elytra rule (course menu) | Default |
| --- | --- |
| Speed cap (blocks per tick) | 3.0 |
| Start speed at the launch point and after a reset | 1.5 |
| Course elytra (unbreakable, taken away at the end) | on |
| Fireworks: forbidden, allowed, or only the course rockets given at the start | forbidden |
| Course rockets / their flight power | 3 / 1 |
| Touching the ground: reset to the last ring or allowed | reset |
| Water and lava: reset or allowed | reset |
| Cobwebs, powder snow, berry bushes: traps or reset | traps |
| Penalty for a wall hit (ms; a wall hit never hurts and always resets) | 0 |
| Wind charges, maces, spears | off |
| Pushes from others (knockback, other plugins) | off |

All of them affect times, as do the boosts and the launch point. During an elytra run, riptide (unless the rule
allows it), wind charges, mace bursts and spear lunges are refused, knockback and velocity from other plugins are
cancelled, levitation and slow falling are blocked like every other effect, and a glide that would end in the air is
kept. Rockets: an off-hand rocket counts like a main-hand one; in "course rockets only" just the tagged course rockets
work, and a rocket someone else fires at a runner is removed. A run needs something to glide with: keep "Course
elytra" on or put a glider in the kit; without either the course cannot open and runs on it do not start.

Players see the rings of open courses as block displays (up to 24 per ring, view range 2.5, so about 160 blocks with
the client's default entity distance); the next ring glows for that runner only. The server's entity tracking range
for displays also limits how far they are sent (`entity-tracking-range` in spigot.yml, `display` where present).
Draft courses show their rings only while an admin edits them; holding the wand still shows the particle preview.

### Check the course

The button in the course menu flies the course with a flight model (no rockets, a good pilot) and warns per ring:
not reachable from the ring before without a rocket, reached only at its edge, players slower than 15 m/s after it,
restore rings that climb in a row. It runs off the server thread, one check at a time. With
`elytra.check-after-edit: true` in config.yml it also runs after every ring edit on courses with at most 40 rings.
The model is not a player: fly the course yourself before opening it. Rules of thumb from the same model (entry speed
at the previous ring, next ring straight ahead at distance D, height window in blocks relative to the previous ring):

| Entry speed | D 20 | D 40 | D 60 | D 100 |
| --- | --- | --- | --- | --- |
| 30 m/s (1.5 b/t) | −10 to +10 | −30 to +30 | down to −80, up to +25 | up to +20 |
| 45 m/s (2.25 b/t) | −5 to +10 | −15 to +45 | −30 to +60 | up to +60 |

- The next ring can be at most (zoom climb for the entry speed − D/10) higher: zoom climb from level flight is about
  +6 blocks at 20 m/s, +28 at 30, +59 at 40, +96 at 50, +138 at 60.
- Close and steeply below is unreachable when fast (30 m/s, 20 ahead: at most 10 lower).
- Sharp close turns fail at speed (45 m/s, 10 sideways over 20 ahead: unreachable).
- A boost along the facing of 0.3 keeps a line of rings 40 to 80 apart level; +10 / +25 / +50 blocks of extra climb
  need about 0.17 / 0.40 / 0.75.

## Try the small Spleef arena

The optional [Snow Demo](examples/spleef) includes a draft course and a matching 5 × 5 snow floor snapshot. In a spare world, inspect the corners at `0 64 0` and `4 64 4`. Leave two blocks of clear headroom and space to fall underneath. Set the example's `world` to that world's name. The example uses these fixed coordinates.

1. Copy the two YAML files into the matching subdirectories of the plugin data folder while the ID `snow-demo` is unused.
2. Run `/games reload`, then `/games edit snow-demo`. Mark the two floor corners with the wand to preview the coordinates and dimensions. Leave the supplied course region in place.
3. In the example world, use `/fill 0 64 0 4 64 4 minecraft:snow_block keep` on an empty footprint. Use `/games spleef preview` to see the saved floor outline. The floor copy is used for recovery after a round.
4. Use `/games test snow-demo` to try the arena alone. Open it with `/games open snow-demo` when ready for regular rounds.

## Spleef arenas

Players wait in a queue, a round starts when enough are waiting, everyone gets the arena tool and breaks the floor
under the others; whoever falls below the lose height is out, the last one standing wins. The floor comes back after
every round from the copy the admin saved.

### Setup

1. `/games create pit spleef`, then build the floor: one or more layers of floor blocks (default snow blocks), with
   room to fall below. Mark the region around everything with the wand (`/games wand`, `/games region`); the
   region must also hold the air above the floor and the space players fall through.
2. `/games spleef floor` searches the region for the floor blocks and saves the floor as it is now: every height with
   floor blocks is one layer, and every block of a layer's box is kept (also air and other blocks), so a restore puts
   the whole floor back. It sets the lose height one block below the lowest layer (`/games floor Y` changes it).
   Save again after you change the floor. Blocks that fall (sand, gravel, concrete powder) cannot be floor blocks.
3. Optional: `/games spleef spawn add` where players should stand at the start (in turn; without spawn points they
   are spread on a circle over the top layer), `/games exit` for the lobby where players stand after the round
   (default: where they were when the round started), `/games spleef sign` while looking at a sign for a join sign.
4. `/games edit pit` opens the arena menu: rules, spleef settings, the floor, spawn points, a test round alone, end
   the round, reset the statistics. Without the resource pack it is a chest in the same order.
5. `/games open pit` (needs a region and a saved floor).

### A round

- `/games join pit` (or the player menu, `/games play pit` or a join sign) queues; `/games leave` leaves the queue,
  the round or watching. A player is in one queue at a time and never in a run and a queue together.
- With "Players to start" (default 2) waiting, a countdown runs (default 10 s); it stops when the queue drops below
  that again. `/games start` is a vote: 60 % of the queue (at least 2) start the countdown with fewer players.
- At the start the player's things are put away exactly as for a run (crash-safe), the arena kit, the arena tool
  (an unbreakable shovel that breaks the floor blocks at once) and the snowballs of the arena are given, survival
  mode, and the player stands on a spawn point. Joins during a round wait for the next one.
- Floor blocks break at once and drop nothing; snowballs of players in the round break the floor block they hit.
  Nothing else in the arena can be broken, and nothing melts, forms or spreads there.
- Out: below the lose height, out of the region, too long on a block that is not floor (the rim; "Time off the
  floor", default 2 s), dying, leaving or quitting. Out players watch the rest of the round as spectators kept
  inside the arena (switch "spectators in spleef"; off: they get their things back at once). `/games leave` while
  watching gives everything back at once.
- Players who are out in the same moment share a draw when nobody is left; leaving and quitting never win.
- After "Floor vanishes after" (default 120 s) the floor vanishes from the edge, ring by ring ("Ring time", default
  2 s), the top layer first, the blocks of a ring in random order. No round lasts for ever.
- After the round (3 s to read the winner) everyone gets their things back, then the floor is restored
  (`spleef.restore-blocks-per-tick`, default 1000) before the next countdown. A round that a crash interrupted is
  restored at the next start. `/games spleef stop pit`, closing the arena, switching spleef off or a server stop
  end the round as void and restore everything at once.

### Spleef settings (arena menu)

| Setting | Default |
| --- | --- |
| Players to start | 2 |
| Players per round (more wait for the next) | 16 |
| Countdown | 10 s |
| Floor vanishes after | 120 s |
| Ring time | 2 s |
| Floor blocks | snow block |
| Snowballs in the kit | 0 |
| Statistics from (players a round needs to count) | 3 |
| Time off the floor | 2 s |

The shared rules apply where they fit (effects, pearls, riptide, damage, PvP, pushing, buttons and levers, commands,
kit); the course-only rows (gliding, rockets, order, penalty, time limit, walking start, restart, finish commands,
hiding players) are not shown. A new arena allows pushing (as vanilla) and keeps PvP off, so snowballs break floor
but do not push.

### Statistics

Wins and rounds per player and arena: `/games top pit`, the player menu, placeholders and Vystorm Boards
(`minigames:pit:wins`). A round counts with at least "Statistics from" players; a draw counts as a round for
everyone and a win for nobody; test rounds and void rounds do not count.

Defaults are starting values from a simulation, not from rounds with people: tune them on your server. Sizes from the
same model: 2 to 4 players 15x15 to 21x21, 5 to 8 players 25x25, 9 to 16 players 41x41, one layer.

## Ice-ball battle

Players throw ice balls at each other; hearts are the lives and nothing heals them during a round. On Minecraft 26.4
and newer the weapon is Minecraft's own ice ball (`minecraft:ice_ball`); on older servers it is the snowball, which
costs hearts only inside a running round (thrown anywhere else it stays as harmless as in vanilla).
`iceball.weapon: snowball` in config.yml uses snowballs on every version.

### Setup (in the arena, no lobby)

1. `/games create frost iceball`, mark the region with the wand (`/games wand`, `/games region`). Players who
   leave the region during a round are out.
2. `/games edit frost` opens the arena menu. Stand where players should start and press "Spawn point here"; stand
   on a spot where players pick up ice balls and press "Refill point here". Each point has a team number (0 = for
   everyone, 1 to 8 = only that team in team rounds). Commands: `/games iceball spawn add [team]`,
   `/games iceball refill add [team]`, `... remove N`, `... clear`. While you edit the arena you see its spawn points
   as particles.
3. "Test round" in the menu plays a round alone (nothing counts) to try the points; `/games open frost` opens it
   (needs a region and a spawn point). `/games exit` sets where players stand after a round (default: where they
   joined from).

### A round

- `/games join frost` (or the player menu or `/games play frost`) puts the player into the arena at once: their
  things are put away exactly as for a run (crash-safe), adventure mode, standing on a spawn point. `/games leave`
  gives everything back.
- With "Players to start" (default 2) in the arena, a countdown runs (default 10 s, the last five seconds as a
  title); then everyone gets the ice balls ("Ice balls at the start", default 16), the health bar shows the arena's
  hearts (default 3) and the round starts. Joins during a round are refused with the time left.
- A hit of an opponent's ice ball costs "Hearts per hit" (default 1; half hearts possible), with the hurt animation
  and Minecraft's freeze sound. Nothing heals: natural regeneration, saturation, food and potions are blocked for
  players in the arena, and other damage does not apply (the void still does). At zero hearts the player is out and
  watches as a spectator inside the arena; no death screen, nothing is lost.
- Refill points show snowflakes (team points: dust in the team colour) while they hold ice balls. An alive player
  who steps on one gets "Ice balls per refill" (default 4); then it is empty for "Refill time" (default 15 s).
- The last player (or team) left wins. At the timer ("Round time", default 180 s) the most hearts left win, a tie
  goes to the most hits, a tie after that is a draw. Leaving and quitting never win.
- Everything shows in the world: titles for the countdown, the start, being out and the winner, the action bar with
  hearts, hits and time, the health bar and vanilla sounds. Nothing is announced in chat.
- `/games iceball stop frost`, closing the arena, switching the game off or a server stop end the round without a
  winner and give everyone their things back.

### Highscore rounds (a simpler mode on time)

"Kind of round" in the arena menu (or `/games iceball mode highscore` while you edit the arena) switches an arena
from elimination to highscore; `iceball.mode: elimination|highscore` in the arena file, default elimination. The
switch applies from the next round on.

- The round always runs the full "Round time" (default 180 s); nobody loses hearts and nobody is out by hits. Every
  hit on an opponent scores "Points per hit" (default 1) for the thrower.
- The hit player stays in: the hurt animation, Minecraft's freeze sound, a puff of snowflakes and a short glow show
  the hit. For one second after a hit the player cannot be scored on again, so a burst of balls counts once.
- Kit and refill points work as in the battle. "Automatic refill" (default 0 = off) gives every player one ice ball
  every so many seconds, never more than the starting amount.
- The action bar shows the own score, the place, the best score and the time (teams: the own team's score against
  the best other team); the last ten seconds turn the timer red and tick audibly. Nothing goes to chat.
- At the timer the highest score wins; a tie goes to the player hit fewer times, a tie after that is a draw. Teams
  score the sum of their members (also members who are out by leaving the region or the void but still in the
  arena); a tie between teams also goes to fewer times hit. Players who leave or quit never win and keep no score.
- The end title shows the winner, the own score and whether it is a new personal best.
- Best scores per arena are kept for all time and for the current week (ISO week, server time zone; the week list
  starts empty every Monday): `/games top frost`, placeholders and Vystorm Boards (`minigames:frost:score`,
  `minigames:frost:score-week`). Only rounds that count (not a test round, at least "Players for a ranked round")
  enter them; wins are counted as in the battle.

### Teams

"Teams" in the arena menu: 0 = every player for themselves, 2 to 8 = team rounds. At the start the players are
shared out evenly and at random (fewer players than teams: fewer teams). Each team wears dyed leather armour in its
colour (red, blue, green, yellow, aqua, pink, orange, white) and has a coloured name tag. Hits on team mates do
nothing. A team is out when all its members are; at the timer the team with the most hearts left (sum of its alive
players) wins, then the most hits. Team spawn points put a team at its own points; team refill points serve only
that team.

### Ice-ball settings (arena menu)

| Setting | Default |
| --- | --- |
| Kind of round (elimination, highscore) | elimination |
| Hearts (elimination) | 3 |
| Hearts per hit (elimination) | 1 |
| Points per hit (highscore) | 1 |
| Ice balls at the start | 16 |
| Ice balls per refill | 4 |
| Refill time | 15 s |
| Automatic refill (0 = off) | 0 s |
| Round time | 180 s |
| Countdown | 10 s |
| Players to start | 2 |
| Players per round | 16 |
| Teams (0 = none) | 0 |
| Players for a ranked round | 2 |

Wins count on the same lists as spleef: `/games top frost`, the player menu, placeholders and Vystorm Boards
(`minigames:frost:wins`); in a team round every member of the winning team gets the win.

The ice-ball battle is gameplay: on a fresh install it is switched off until an admin turns it on in Vystorm Core's
setup (`/vadmin setup`), or with `iceball.enabled` in `/vadmin features`.

## Switches (`/vadmin features`)

`parkour.enabled`, `leaderboards.enabled`, `menu-tile.enabled`, `finish-commands.enabled`, `hide-players.enabled`,
`elytra.enabled`, `spleef.enabled`, `spleef.spectators`, `spleef.join-signs`, `iceball.enabled` (all on; ice-ball
off on a fresh install until the setup), and `minecart.enabled`
(listed already, not available in this version).
With a mode's switch off its courses cannot start and its running runs end; the shared commands stay while any mode
is on.

## Course editing and play controls

- `/games create <id> <mode> [preset]` copies the rules, kit and mode settings of an existing same-mode course. The new course starts as a draft with its own geometry.
- Timing edits during a run or on a populated leaderboard are staged on disk. Continue editing, then use `/games publish <course>` between runs. Read past standings with `/games history <course> [layout]`.
- `/games gate insert <index>` places a checkpoint before that gate. Adding a checkpoint to a finished course inserts it before the finish. `/games relocate` applies marked corners in another world to an empty draft.
- During a timed run, `/games next` shows the next gate and `/games hud quiet` reduces timer messages. Restore the normal timer with `/games hud normal`.
- During Spleef, `/games rematch on` queues you for one more round after restoration. Use `/games rematch off` to cancel. An admin can import the latest deleted arena statistics into an empty replacement with `/games spleef importstats <arena>`.
- In the kit editor, click a personal item to add a copy and click a kit slot to remove its copy. Use the green button to save. Closing the inventory discards the edits.

## Commands and permissions

Players with `vystormminigames.play` (default true) can open the menu with `/games`, `/minigames` or `/vminigames`,
or use `/games play|top COURSE`, `/games reset`, `/games join ARENA` and `/games start`.
Participants can use `/games leave` even after their play permission is removed. Admin
(`vystormminigames.admin`, default op): `create`, `edit`, `wand`, `gate add|remove`, `region`, `floor`, `exit`,
`open`, `close`, `delete`, `test`, `reload`, for elytra courses `ring boost` and `launch`, for spleef arenas
`spleef floor`, `spleef spawn add|remove|clear`, `spleef sign` and `spleef stop ARENA`, for ice-ball arenas
`iceball spawn|refill add [team]|remove N|clear`, `iceball mode elimination|highscore` and `iceball stop ARENA`. Draft courses can be run
by admins only.

`/games reload` reads the course files and leaderboards again after you edited them by hand (times not saved yet
are written first). Runs on a course whose gates or timing rules changed end and that course starts a new
leaderboard; runs on other courses go on. Saving in `/vadmin config` or `/vadmin features` does the same. A course
file edited while the server was off is checked at the next start the same way: every course file keeps a
`layout-fingerprint`, and when the gates or timing rules in the file no longer match it, that course starts a new
leaderboard (the old list is kept as previous). Files written before this value existed are taken as they are and
get it at their next save.

## Placeholders

`%vystorm_minigames_<course>_top_<n>_name%`, `%vystorm_minigames_<course>_top_<n>_time%`,
`%vystorm_minigames_<course>_best%`, `%vystorm_minigames_<course>_rank%` (short form `{minigames:<course>_best}`).
Times are shown as `m:ss.SSS`. Spleef: `%vystorm_minigames_<arena>_wins_top_<n>_name%`,
`%vystorm_minigames_<arena>_wins_top_<n>_wins%` and the viewer's own `%vystorm_minigames_<arena>_wins%`. Ice-ball
highscores: `%vystorm_minigames_<arena>_score_top_<n>_name%`, `%vystorm_minigames_<arena>_score_top_<n>_score%`, the
same with `_score_week_` for this week, and the viewer's own `%vystorm_minigames_<arena>_score%` and
`%vystorm_minigames_<arena>_score_week%`. For other
plugins the leaderboards are also a Bukkit service, see `docs/leaderboard-source.md`. Other plugins can listen to
the spleef round events (`RoundStartedEvent`, `RoundEndedEvent` with the winners and whether it counted).

## Files

`plugins/VystormMinigames/courses/<id>.yml`, `leaderboards/<id>.yml`, `snapshots/<player>.yml` (saved states of
running runs and rounds), `spleef/floors/<arena>.yml` (the saved floors; `<arena>.round` while a round runs),
`spleef/stats/<arena>.yml` (wins and rounds), `iceball/highscores/<arena>.yml` (best scores, all time and this week). A file with a YAML error is never written over: it is not loaded, a copy `<name>.broken-<n>` is kept
and the console says so. Fix the file, then run `/games reload` (or restart the server).

## Not included yet

Minecart courses, joining a spleef queue as a party, spleef variants (bow spleef, a floor that falls behind you,
snowball-only rounds), and a reward economy (other plugins can listen to the run events: starting (cancellable),
started, checkpoint, finished, aborted, and to the spleef round events).
