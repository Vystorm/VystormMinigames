package at.esoren.vystormminigames.session;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What {@link Sessions} does with a player; {@link BukkitPlayerPort} implements it on a server, tests use a fake.
 * Every method runs on the server thread.
 */
public interface PlayerPort {
    /** The player's whole state as it is now. */
    PlayerState capture();

    /** Sets every value of the state (never adds to the inventory); also puts the player back to the saved location. */
    void apply(PlayerState state);

    /** Empties inventory, armour, off hand and cursor, removes effects, fire and freeze, flight; full health and food. */
    void clearForRun();

    /** Adds the course kit; every kit item carries the tag {@code minigames:kit}. */
    void giveKit(List<Map<String, Object>> kit);

    /** Removes every item with the tag {@code minigames:kit} (inventory, armour, off hand, cursor). */
    void stripKitItems();

    /** The run marker in the player's saved data (snapshot id), empty when none. */
    Optional<String> marker();

    void setMarker(String snapshotId);

    void clearMarker();

    /** Writes the player's data file now, so marker and inventory on disk agree. */
    void savePlayerData();
}
