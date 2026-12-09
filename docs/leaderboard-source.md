# Leaderboard source for other plugins

Vystorm Minigames publishes the leaderboard of every course for other plugins, mainly Vystorm Boards (`type: top`).
Neither plugin depends on the other at build time or load time: the consumer looks the service up by class name and
calls it by reflection. Without Minigames (or with an older one) the lookup finds nothing and the consumer shows its
normal "no data" state.

## Why a Bukkit service

Core's "published data" (API.md 14.6, `WebServices.publishData`) serves JSON to browser pages over HTTP and runs only
when the web platform is switched on, so it is not a way for one plugin to read another plugin's values. The design's
fallback is used instead: a service in Bukkit's `ServicesManager`.

## The contract

| Item | Value |
| --- | --- |
| Service class name | `at.esoren.vystormminigames.api.LeaderboardSource` (an interface) |
| Registered with | `Bukkit.getServicesManager()`, owner plugin `VystormMinigames`, priority `Normal`, in `onEnable` |
| Removed | automatically by Bukkit when VystormMinigames is disabled |
| Method | `java.util.List<Row> top(String key, int n)` |
| Row type | `at.esoren.vystormminigames.api.LeaderboardSource$Row`, a record with `java.util.UUID player()`, `String name()`, `long value()` |
| Key | `minigames:<course id>`; course ids are `[a-z0-9_-]{1,32}` |
| Order | best first: lowest `value` first; equal values: the earlier achieved time first |
| Value | the time in milliseconds, reset penalties included (format it as `m:ss.SSS`) |
| `name` | the player's name when the time was set; never null (may be empty) |
| Size | at most `n` rows; `n` is capped at 100 |
| Empty list (never null, never an exception) | unknown course, a key without the `minigames:` prefix, `n <= 0`, the switch `leaderboards.enabled` off |
| Threads | any thread; the leaderboards are synchronized and the returned list is an immutable copy, so sampling off the server thread is fine |
| Layout changes | when a course's gates or timing rules change, its list starts empty again (the old one is kept by Minigames, not offered here) |
| Offline players | included: the list holds every player's best time, online or not |

### Spleef wins (0.3.0)

| Item | Value |
| --- | --- |
| Key | `minigames:<arena id>:wins` |
| Order | most wins first; equal wins: the player whose last win came first; then by name |
| Value | the number of wins (show it as a plain number, not as a time) |
| Rows | only players with at least one win |
| Counted rounds | a round counts when it had at least the arena's "statistics from" players (default 3) and was not void or a test round; a draw counts as a round for everyone, a win for nobody |
| Empty list | as above, plus an arena without wins; `minigames:<arena>` (without `:wins`) of a spleef arena is always empty |

### Ice-ball highscores (0.5.0)

| Item | Value |
| --- | --- |
| Keys | `minigames:<arena id>:score` (best of all time), `minigames:<arena id>:score-week` (best of the current ISO week, server time zone) |
| Order | highest score first; equal scores: who reached it first; then by name |
| Value | points (a plain number) |
| Rows | only players with a score above 0; the week list is empty at the start of every week |
| Counted rounds | highscore rounds that count as for wins (not a test round, at least the arena's "statistics from" players) |
| Empty list | as above, plus an arena without highscore rounds |

On Boards a wins list needs the normal number format and the normal order (highest first), not `order: ascending`
and `format: duration`. Not tried with Boards yet.

## Reading it without the class (Boards side)

```java
// once, or again when a plugin is enabled or disabled: find the service by class name
Object source = null;
Method top = null;
for (Class<?> type : Bukkit.getServicesManager().getKnownServices()) {
    if (!type.getName().equals("at.esoren.vystormminigames.api.LeaderboardSource")) continue;
    RegisteredServiceProvider<?> registration = Bukkit.getServicesManager().getRegistration(type);
    if (registration == null) break;
    source = registration.getProvider();
    top = type.getMethod("top", String.class, int.class);
}

// on the sampling schedule
List<?> rows = source == null ? List.of() : (List<?>) top.invoke(source, "minigames:" + course, 10);
for (Object row : rows) {
    UUID player = (UUID) row.getClass().getMethod("player").invoke(row);
    String name = (String) row.getClass().getMethod("name").invoke(row);
    long millis = (long) row.getClass().getMethod("value").invoke(row);
}
```

Cache the `Method` objects of `Row` after the first row. Catch `ReflectiveOperationException` and `LinkageError`
around the calls and treat them as "no data". `LeaderboardsTest.provider_isUsableByReflectionOnly` in this repository
calls the service exactly this way.

## Placeholders (the same data as text)

Namespace `minigames` in Core's placeholder registry (async-safe):
`%vystorm_minigames_<course>_top_<n>_name%`, `%vystorm_minigames_<course>_top_<n>_time%` (`m:ss.SSS`),
`%vystorm_minigames_<course>_best%` and `%vystorm_minigames_<course>_rank%` (of the viewer), also in the short form
`{minigames:<course>_top_1_name}`. Spleef: `%vystorm_minigames_<arena>_wins_top_<n>_name%`,
`%vystorm_minigames_<arena>_wins_top_<n>_wins%` and the viewer's own `%vystorm_minigames_<arena>_wins%`. Empty for an unknown course, a free rank or while leaderboards are switched off.
