package at.esoren.vystormminigames.iceball;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.run.MoveAdapter;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

/**
 * Feeds the ice-ball engine from Bukkit, through Core's event stages.
 * <ul>
 *   <li>A snowball or ice ball thrown by an alive player of a running round is tagged with the arena (ACT); only a
 *   tagged ball that hits an alive player of that round costs hearts (ACT on the hit). Untagged snowballs, also ones
 *   thrown at players in a round, stay vanilla: no damage. In highscore rounds the hit scores instead.</li>
 *   <li>Players in an arena (waiting, playing, watching) take no other damage (ADJUST: the hearts are the only lives;
 *   the void still applies), regain no health and get no hunger (ADJUST), and drop nothing.</li>
 *   <li>Refill points are picked up by walking over them; leaving the arena region is out (playing) or leaving
 *   (waiting); spectators are kept inside.</li>
 * </ul>
 * Server thread.
 */
public final class IceListeners {
    /** Damage causes that still apply in an arena (a player must not fall forever). */
    static final Set<String> KEEP = Set.of("VOID", "KILL", "SUICIDE", "WORLD_BORDER");

    private final Plugin plugin;
    private final IceRounds rounds;
    private final BukkitIcePort port;
    private final java.util.function.BiConsumer<Player, Runnable> nextTick;

    public IceListeners(Plugin plugin, IceRounds rounds, BukkitIcePort port, Consumer<Runnable> nextTick) {
        this(plugin, rounds, port, (player, task) -> nextTick.accept(task));
    }

    /** {@code nextTick} runs work for a player on his next tick, on his thread (Folia: his region). */
    public IceListeners(Plugin plugin, IceRounds rounds, BukkitIcePort port, java.util.function.BiConsumer<Player, Runnable> nextTick) {
        this.plugin = plugin;
        this.rounds = rounds;
        this.port = port;
        this.nextTick = nextTick;
    }

    public void register(EventStages stages) {
        stages.handle(plugin, ProjectileLaunchEvent.class, EventStage.ACT, this::launch);
        stages.handle(plugin, ProjectileHitEvent.class, EventStage.ACT, this::hit);
        stages.handle(plugin, EntityDamageEvent.class, EventStage.ADJUST, this::damage);
        stages.handle(plugin, EntityRegainHealthEvent.class, EventStage.ADJUST, this::regain);
        stages.handle(plugin, FoodLevelChangeEvent.class, EventStage.ADJUST, this::food);
        stages.handle(plugin, PlayerDropItemEvent.class, EventStage.ADJUST, e -> { if (rounds.busy(e.getPlayer().getUniqueId())) e.setCancelled(true); });
        stages.handle(plugin, PlayerMoveEvent.class, EventStage.OBSERVE, this::move);
        stages.handle(plugin, PlayerTeleportEvent.class, EventStage.OBSERVE, this::teleport);
        stages.handle(plugin, PlayerQuitEvent.class, EventStage.OBSERVE, e -> rounds.quit(e.getPlayer().getUniqueId()));
        stages.handle(plugin, PlayerDeathEvent.class, EventStage.FINISH, this::death);
        stages.handle(plugin, PlayerRespawnEvent.class, EventStage.OBSERVE, this::respawn);
    }

    void launch(ProjectileLaunchEvent event) {
        Projectile ball = event.getEntity();
        if (!Weapon.projectile(ball) || !(ball.getShooter() instanceof Player shooter) || !rounds.playing(shooter.getUniqueId())) return;
        rounds.arenaOf(shooter.getUniqueId()).ifPresent(arena -> Weapon.tag(ball, arena));
    }

    void hit(ProjectileHitEvent event) {
        Projectile ball = event.getEntity();
        String arena = Weapon.arena(ball);
        if (arena == null || !(event.getHitEntity() instanceof Player target) || !(ball.getShooter() instanceof Player shooter)) return;
        if (!rounds.arenaOf(target.getUniqueId()).filter(arena::equals).isPresent()) return;
        IceRounds.Hit result = rounds.hit(shooter.getUniqueId(), target.getUniqueId());
        if (result == IceRounds.Hit.HIT || result == IceRounds.Hit.SCORED) {
            // a small push away from the ball, as a hit feels in vanilla
            Vector push = ball.getVelocity().setY(0);
            if (push.lengthSquared() > 1.0E-4) target.setVelocity(target.getVelocity().add(push.normalize().multiply(0.35).setY(0.25)));
        }
    }

    void damage(EntityDamageEvent event) {
        Entity entity = event.getEntity();
        if (!(entity instanceof Player player) || !rounds.busy(player.getUniqueId())) return;
        if (KEEP.contains(event.getCause().name())) return;
        event.setCancelled(true);
    }

    void regain(EntityRegainHealthEvent event) {
        if (event.getEntity() instanceof Player player && rounds.busy(player.getUniqueId())) event.setCancelled(true);
    }

    void food(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && rounds.busy(player.getUniqueId())) event.setCancelled(true);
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
        boolean inside = to.getWorld() != null && to.getWorld().getName().equals(arena.world()) && arena.inRegion(feet);
        if (rounds.watchingNow(id)) { if (!inside) port.watch(player, arena); return; }
        if (!inside) { rounds.leftArena(id); return; }
        if (rounds.playing(id)) rounds.touch(id, feet);
    }

    void teleport(PlayerTeleportEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!rounds.busy(id) || port.ownTeleport(id) || event.getTo() == null) return;
        Optional<Course> course = rounds.courseOf(id);
        if (course.isEmpty()) return;
        Location to = event.getTo();
        boolean inside = to.getWorld() != null && to.getWorld().getName().equals(course.get().world()) && course.get().inRegion(MoveAdapter.vec(to));
        if (inside) return;
        if (rounds.watchingNow(id)) rounds.leave(id);
        else rounds.leftArena(id);
    }

    void death(PlayerDeathEvent event) {
        Player player = event.getEntity();
        UUID id = player.getUniqueId();
        if (!rounds.busy(id)) return;
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setKeepLevel(true);
        event.setDroppedExp(0);
        if (rounds.playing(id)) rounds.out(id, IceRounds.Why.DEATH);
        else rounds.leave(id);
    }

    void respawn(PlayerRespawnEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (!port.waitsForRespawn(id)) return;
        nextTick.accept(event.getPlayer(), () -> port.respawned(id));
    }
}
