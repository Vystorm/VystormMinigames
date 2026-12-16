package at.esoren.vystormminigames;

import Vystorm.vystorm_core.schedule.TaskGroup;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * The plugin's own teleports. Where the server teleports at once (Paper, Purpur, Spigot) the answer is known before
 * {@link #teleport} returns and the follow-up runs right away, as it always did. Folia only teleports asynchronously:
 * the follow-up runs on the player's thread once he landed, and until then the player is "landing": the run, spleef
 * and ice-ball listeners ignore his moves, so the old place (below the floor, outside the arena) does not count.
 */
public final class Teleports {
    private Teleports() {}

    /** Players with own teleports (or a start that will teleport) still on the way: how many. */
    private static final Map<UUID, Integer> LANDING = new ConcurrentHashMap<>();
    private static volatile Threads threads = Threads.INLINE;

    /** The plugin's threads (enable); {@link Threads#INLINE} until then and in tests. */
    public static void threads(Threads value) { threads = value == null ? Threads.INLINE : value; }

    /** Whether an own teleport of this player has not landed yet. */
    public static boolean landing(UUID player) { return player != null && LANDING.containsKey(player); }

    /** Marks the player as landing until {@link #release}: a start handed to his thread teleports him a tick later. */
    public static void hold(UUID player) { LANDING.merge(player, 1, Integer::sum); }

    public static void release(UUID player) { LANDING.computeIfPresent(player, (id, n) -> n <= 1 ? null : n - 1); }

    /** Forgets a player who left. */
    public static void forget(UUID player) { LANDING.remove(player); }

    /**
     * Teleports the player and then runs {@code after} with the answer on the player's thread: at once where the
     * server teleports synchronously, after the landing on Folia. Call it on the player's thread.
     */
    public static CompletableFuture<Boolean> teleport(Player player, Location to, Consumer<Boolean> after) {
        if (TaskGroup.supports(TaskGroup.ServerFeature.SYNC_TELEPORT)) {
            boolean ok = player.teleport(to);
            if (after != null) after.accept(ok);
            return CompletableFuture.completedFuture(ok);
        }
        UUID id = player.getUniqueId();
        hold(id);
        CompletableFuture<Boolean> future;
        try { future = Vystorm.vystorm_core.compat.PlatformCompat.teleportAsync(player, to, PlayerTeleportEvent.TeleportCause.PLUGIN); }
        catch (RuntimeException failed) { release(id); throw failed; }
        Threads now = threads;
        return future.whenComplete((ok, failure) -> now.player(player, () -> {
            release(id);
            if (after != null) after.accept(failure == null && Boolean.TRUE.equals(ok));
        }));
    }
}
