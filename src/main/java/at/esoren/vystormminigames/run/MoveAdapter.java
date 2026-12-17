package at.esoren.vystormminigames.run;

import at.esoren.vystormminigames.platform.Teleports;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.Sessions;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;

/**
 * Feeds the run engine from Bukkit, all through Core's event stages at OBSERVE (the engine only reacts to what really
 * happened): moves, teleports, quit (the player is restored inside the quit event), world and game mode changes, and
 * a death backstop for deaths that skip the damage event (inventory kept, no drops, restored after the respawn).
 * Joins settle what a crash or a quit left behind. Server thread.
 */
public final class MoveAdapter {
    /** Teleport causes that are part of play when the course allows them (pearls, chorus fruit, 26.x consumables). */
    static final Set<String> PLAY_TELEPORTS = Set.of("ENDER_PEARL", "CHORUS_FRUIT", "CONSUMABLE_EFFECT");

    private final Plugin plugin;
    private final RunManager runs;
    private final Sessions sessions;
    private final Function<Player, PlayerPort> ports;
    private final java.util.function.BiConsumer<Player, Runnable> nextTick;

    public MoveAdapter(Plugin plugin, RunManager runs, Sessions sessions, Function<Player, PlayerPort> ports, Consumer<Runnable> nextTick) {
        this(plugin, runs, sessions, ports, (player, task) -> nextTick.accept(task));
    }

    /** {@code nextTick} runs work for a player on his next tick, on his thread. */
    public MoveAdapter(Plugin plugin, RunManager runs, Sessions sessions, Function<Player, PlayerPort> ports, java.util.function.BiConsumer<Player, Runnable> nextTick) {
        this.plugin = plugin;
        this.runs = runs;
        this.sessions = sessions;
        this.ports = ports;
        this.nextTick = nextTick;
    }

    public void register(EventStages stages) {
        stages.handle(plugin, PlayerMoveEvent.class, EventStage.OBSERVE, this::move);
        stages.handle(plugin, PlayerTeleportEvent.class, EventStage.OBSERVE, this::teleport);
        stages.handle(plugin, PlayerQuitEvent.class, EventStage.OBSERVE, this::quit);
        stages.handle(plugin, PlayerJoinEvent.class, EventStage.OBSERVE, this::join);
        stages.handle(plugin, PlayerChangedWorldEvent.class, EventStage.OBSERVE, this::worldChange);
        stages.handle(plugin, PlayerGameModeChangeEvent.class, EventStage.OBSERVE, this::gameMode);
        stages.handle(plugin, PlayerDeathEvent.class, EventStage.FINISH, this::death);
        stages.handle(plugin, PlayerRespawnEvent.class, EventStage.OBSERVE, this::respawn);
    }

    public static Vec vec(Location at) { return new Vec(at.getX(), at.getY(), at.getZ()); }

    /**
     * Our own teleports (start, checkpoint resets, restore): no speed and no fall distance before AND after the
     * teleport, so a reset after a long fall never ends in fall damage.
     */
    public static void teleportClean(Teleports teleports, Player player, Location to) { teleportClean(teleports, player, to, null); }

    /**
     * Like {@link #teleportClean(Teleports, Player, Location)}; {@code landed} runs on the player's thread once he stands there:
     * at once where the server teleports synchronously, after the asynchronous teleport on Folia (see
     * {@link at.esoren.vystormminigames.platform.Teleports}).
     */
    public static void teleportClean(Teleports teleports, Player player, Location to, Runnable landed) {
        player.setFallDistance(0f);
        player.setVelocity(new org.bukkit.util.Vector());
        teleports.teleport(player, to, ok -> {
            player.setFallDistance(0f);
            if (landed != null) landed.run();
        });
    }

    void move(PlayerMoveEvent event) {
        Location from = event.getFrom(), to = event.getTo();
        if (to == null || from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) return;
        // PlayerTeleportEvent is a PlayerMoveEvent: teleports arrive in teleport()
        if (event instanceof PlayerTeleportEvent) return;
        Player player = event.getPlayer();
        // an own teleport is still on the way (Folia): these moves come from the old place
        if (at.esoren.vystormminigames.platform.Teleports.landing(player.getUniqueId())) return;
        if (runs.run(player.getUniqueId()).isPresent() || player.hasPermission(at.esoren.vystormminigames.ui.Host.PLAY))
            runs.move(player.getUniqueId(), vec(from), vec(to));
    }

    void teleport(PlayerTeleportEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (runs.run(id).isEmpty() || event.getTo() == null) return;
        boolean ours = runs.ownTeleport(id) || PLAY_TELEPORTS.contains(event.getCause().name());
        Location to = event.getTo();
        if (!ours && to.getWorld() != null && !to.getWorld().getName().equals(runs.run(id).get().course().world())) {
            runs.abort(id, RunManager.AbortReason.WORLD_CHANGE);
            return;
        }
        runs.teleported(id, vec(to), ours);
    }

    void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        runs.abort(id, RunManager.AbortReason.QUIT);
        runs.forget(id);
        at.esoren.vystormminigames.platform.Teleports.forget(id);
    }

    void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        try { sessions.onJoin(player.getUniqueId(), ports.apply(player)); }
        catch (RuntimeException failure) { plugin.getLogger().severe("Could not settle the saved state of " + player.getName() + ": " + failure); }
        runs.joined(player.getUniqueId());
    }

    void worldChange(PlayerChangedWorldEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        runs.run(id).ifPresent(run -> {
            if (!event.getPlayer().getWorld().getName().equals(run.course().world())) runs.abort(id, RunManager.AbortReason.WORLD_CHANGE);
        });
    }

    void gameMode(PlayerGameModeChangeEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (runs.run(id).isPresent()) runs.abort(id, RunManager.AbortReason.GAMEMODE);
    }

    /** A runner died without a damage event (e.g. /kill): nothing drops; the state comes back after the respawn. */
    void death(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (runs.run(player.getUniqueId()).isEmpty()) return;
        runs.died(player.getUniqueId());
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setKeepLevel(true);
        event.setDroppedExp(0);
    }

    void respawn(PlayerRespawnEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (runs.run(id).isEmpty()) return;
        nextTick.accept(event.getPlayer(), () -> runs.respawned(id));
    }
}
