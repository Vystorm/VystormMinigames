package at.esoren.vystormminigames.api;

import java.util.List;
import java.util.UUID;

/**
 * Leaderboards for other plugins (Vystorm Boards), registered as a Bukkit service. Other plugins need not compile
 * against this type: they find the service by this class name and call it by reflection; the contract is in
 * {@code docs/leaderboard-source.md} of this repository.
 *
 * <p>Keys are {@code minigames:<course id>}. {@link #top} returns at most {@code n} rows (n is capped at 100), best
 * first: lowest value first, ties by the earlier achieved time. {@code value} is the time in milliseconds, penalties
 * included. An unknown key, a key of another prefix, {@code n <= 0} or switched-off leaderboards give an empty list,
 * never null and never an exception. Any thread; the list is an immutable copy.
 */
public interface LeaderboardSource {
    /** One row: the player, the name the player had at the time, the value (milliseconds for course times). */
    record Row(UUID player, String name, long value) {}

    List<Row> top(String key, int n);
}
