package at.esoren.vystormminigames.platform;

import at.esoren.vystormminigames.platform.Threads;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.schedule.TaskGroup;
import Vystorm.vystorm_core.schedule.TaskGroupInterface;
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
 * Server thread only.
 */
public final class Teleports {
    private final TaskGroupInterface scheduler;
    private final PlatformCompatInterface platform;
    private final Threads threads;

    public Teleports(TaskGroupInterface scheduler, PlatformCompatInterface platform, Threads threads) {
        this.scheduler = scheduler;
        this.platform = platform;
        this.threads = threads;
    }

    /** Players with own teleports (or a start that will teleport) still on the way: how many. */
    private static final Map<UUID, Integer> LANDING = new ConcurrentHashMap<>();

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
    public CompletableFuture<Boolean> teleport(Player player, Location to, Consumer<Boolean> after) {
        if (scheduler.supports(TaskGroup.ServerFeature.SYNC_TELEPORT)) {
            boolean ok = player.teleport(to);
            if (after != null) after.accept(ok);
            return CompletableFuture.completedFuture(ok);
        }
        UUID id = player.getUniqueId();
        hold(id);
        CompletableFuture<Boolean> future;
        try { future = platform.teleportAsync(player, to, PlayerTeleportEvent.TeleportCause.PLUGIN); }
        catch (RuntimeException failed) { release(id); throw failed; }
        return future.whenComplete((ok, failure) -> threads.player(player, () -> {
            release(id);
            if (after != null) after.accept(failure == null && Boolean.TRUE.equals(ok));
        }));
    }
}
