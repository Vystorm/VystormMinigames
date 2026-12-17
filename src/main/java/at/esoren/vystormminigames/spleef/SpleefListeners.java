package at.esoren.vystormminigames.spleef;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.run.MoveAdapter;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;

/**
 * Feeds the round engine from Bukkit, through Core's event stages. Floor blocks: instant break at ADJUST (the server
 * side of the arena tool's rule), the break itself at ACT (cancelled, the block set to air without physics: nothing
 * drops, snow blocks give no snowballs). Snowballs of alive players break the floor block they hit. Moves: below the
 * lose height or out of the arena region = out, standing on a block that is not floor (the rim) = out after the
 * arena's time; spectators are kept inside the arena. A foreign teleport out of the arena is out (alive) or the end
 * of watching (spectator). Quits and deaths: nothing drops, the state comes back (after the respawn). Server thread.
 */
public final class SpleefListeners {
    private final Plugin plugin;
    private final SpleefRounds rounds;
    private final BukkitRoundPort port;
    private final java.util.function.BiConsumer<Player, Runnable> nextTick;

    public SpleefListeners(Plugin plugin, SpleefRounds rounds, BukkitRoundPort port, Consumer<Runnable> nextTick) {
        this(plugin, rounds, port, (player, task) -> nextTick.accept(task));
    }

    /** {@code nextTick} runs work for a player on his next tick, on his thread (Folia: his region). */
    public SpleefListeners(Plugin plugin, SpleefRounds rounds, BukkitRoundPort port, java.util.function.BiConsumer<Player, Runnable> nextTick) {
        this.plugin = plugin;
        this.rounds = rounds;
        this.port = port;
        this.nextTick = nextTick;
    }

    public void register(EventStages stages) {
        stages.handle(plugin, BlockDamageEvent.class, EventStage.ADJUST, this::damage);
        stages.handle(plugin, BlockBreakEvent.class, EventStage.ACT, this::breakFloor);
        stages.handle(plugin, ProjectileHitEvent.class, EventStage.ACT, this::snowball);
        stages.handle(plugin, PlayerMoveEvent.class, EventStage.OBSERVE, this::move);
        stages.handle(plugin, PlayerTeleportEvent.class, EventStage.OBSERVE, this::teleport);
        stages.handle(plugin, PlayerQuitEvent.class, EventStage.OBSERVE, e -> rounds.quit(e.getPlayer().getUniqueId()));
        stages.handle(plugin, PlayerDeathEvent.class, EventStage.FINISH, this::death);
        stages.handle(plugin, PlayerRespawnEvent.class, EventStage.OBSERVE, this::respawn);
    }

    /** Whether a player may break this block as part of play (CourseProtection lets it through). */
    public boolean playBreak(Player player, Block block) {
        return player != null && block != null && rounds.mayBreak(player.getUniqueId(), block.getX(), block.getY(), block.getZ());
    }

    void damage(BlockDamageEvent event) {
        if (playBreak(event.getPlayer(), event.getBlock())) event.setInstaBreak(true);
    }

    void breakFloor(BlockBreakEvent event) {
        if (!playBreak(event.getPlayer(), event.getBlock())) return;
        event.setCancelled(true);
        event.getBlock().setType(Material.AIR, false);
    }

    void snowball(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Snowball ball) || !(ball.getShooter() instanceof Player shooter)) return;
        Block hit = event.getHitBlock();
        if (hit != null && playBreak(shooter, hit)) hit.setType(Material.AIR, false);
    }

    void move(PlayerMoveEvent event) {
        if (event instanceof PlayerTeleportEvent) return;
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        Location to = event.getTo();
        if (to == null || !rounds.busy(id)) return;
        // an own teleport (or a round start handed to the player's thread) is still on the way: the old place does not count
        if (at.esoren.vystormminigames.platform.Teleports.landing(id)) return;
        Optional<Course> course = rounds.courseOf(id);
        if (course.isEmpty()) return;
        Course arena = course.get();
        Vec feet = MoveAdapter.vec(to);
        if (rounds.playing(id)) {
            if (feet.y() < arena.floorY()) { rounds.out(id, SpleefRounds.Why.FALL); return; }
            if (!arena.inRegion(feet) || to.getWorld() == null || !to.getWorld().getName().equals(arena.world())) { rounds.out(id, SpleefRounds.Why.REGION); return; }
            rounds.offFloor(id, standsOffFloor(arena, to));
            return;
        }
        if (rounds.watchingNow(id) && !arena.inRegion(feet)) port.watch(player, arena);
    }

    /** Standing on a solid block of the arena that is not a floor block of the saved copy (the rim, a wall, a pillar). */
    boolean standsOffFloor(Course arena, Location feet) {
        Optional<FloorTemplate> floor = rounds.floor(arena.id());
        if (floor.isEmpty() || feet.getWorld() == null) return false;
        int x = feet.getBlockX(), y = (int) Math.floor(feet.getY() - 0.01), z = feet.getBlockZ();
        Block below = feet.getWorld().getBlockAt(x, y, z);
        if (!below.getType().isSolid()) return false;
        return !floor.get().floor(x, y, z);
    }

    void teleport(PlayerTeleportEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!rounds.busy(id) || port.ownTeleport(id) || event.getTo() == null) return;
        Optional<Course> course = rounds.courseOf(id);
        if (course.isEmpty()) return;
        Location to = event.getTo();
        boolean inside = to.getWorld() != null && to.getWorld().getName().equals(course.get().world()) && course.get().inRegion(MoveAdapter.vec(to));
        if (inside) return;
        if (rounds.playing(id)) rounds.out(id, SpleefRounds.Why.REGION);
        else if (rounds.watchingNow(id)) rounds.leave(id);
    }

    void death(PlayerDeathEvent event) {
        Player player = event.getEntity();
        UUID id = player.getUniqueId();
        if (rounds.courseOf(id).isEmpty()) return;
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setKeepLevel(true);
        event.setDroppedExp(0);
        if (rounds.playing(id)) rounds.out(id, SpleefRounds.Why.DEATH);
    }

    void respawn(PlayerRespawnEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!port.waitsForRespawn(id)) return;
        nextTick.accept(event.getPlayer(), () -> port.respawned(id));
    }
}
