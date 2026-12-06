package at.esoren.vystormminigames;

import at.esoren.vystormminigames.course.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;

/** Walk-in parkour on open courses, with all run state kept in memory. */
final class LiteMode implements Listener {
    static final String NOTICE = "Running in Lite mode. Install Vystorm Core for menus, settings and more: "
            + "https://www.spigotmc.org/resources/vystorm-core.139848/";
    private final JavaPlugin plugin;
    private List<Course> courses;
    private final Map<UUID, Attempt> attempts = new HashMap<>();

    private static final class Attempt {
        final Course course;
        final long started = System.nanoTime();
        int lastGate;

        Attempt(Course course) { this.course = course; }
    }

    LiteMode(JavaPlugin plugin) { this.plugin = plugin; }

    void enable() {
        CourseStore store = new CourseStore(plugin.getDataFolder().toPath(), plugin.getLogger()::warning,
                (file, yaml) -> { throw new UnsupportedOperationException("Lite courses are read-only"); });
        courses = store.loadAll().values().stream().filter(LiteMode::playable).toList();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getLogger().info(NOTICE);
    }

    private static boolean playable(Course c) {
        List<Gate> gates = c.gates();
        return c.mode() == Mode.PARKOUR && c.state() == Course.State.OPEN && gates.size() >= 2
                && gates.getFirst().kind() == Gate.Kind.START && gates.getLast().kind() == Gate.Kind.FINISH
                && gates.subList(1, gates.size() - 1).stream().allMatch(g -> g.kind() == Gate.Kind.CHECKPOINT);
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        if (event.getPlayer().isOp()) event.getPlayer().sendMessage(NOTICE);
    }

    @EventHandler public void quit(PlayerQuitEvent event) { attempts.remove(event.getPlayer().getUniqueId()); }
    @EventHandler public void death(PlayerDeathEvent event) { attempts.remove(event.getEntity().getUniqueId()); }
    @EventHandler public void worldChanged(PlayerChangedWorldEvent event) { attempts.remove(event.getPlayer().getUniqueId()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        Attempt attempt = attempts.get(id);
        Location to = event.getTo();
        if (attempt != null && to != null && (!to.getWorld().getName().equals(attempt.course.world())
                || !attempt.course.inRegion(point(to)))) attempts.remove(id);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        Location from = event.getFrom(), to = event.getTo();
        if (event instanceof PlayerTeleportEvent || to == null || from.getWorld() != to.getWorld()) return;
        Vec before = point(from), after = point(to);
        if (before.equals(after)) return;
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (!player.hasPermission("vystormminigames.play")) { attempts.remove(id); return; }
        Attempt attempt = attempts.get(id);
        if (attempt == null) {
            if (after.minus(before).length() > Crossing.MAX_STEP) return;
            for (Course course : courses) {
                if (to.getWorld().getName().equals(course.world()) && course.inRegion(after)
                        && crossed(course.gates().getFirst(), before, after)) {
                    attempts.put(id, new Attempt(course));
                    player.sendMessage("Started " + course.name() + ".");
                    break;
                }
            }
            return;
        }
        Course course = attempt.course;
        if (after.y() < course.floorY() || after.y() < course.regionMin().y()) {
            Gate gate = course.gates().get(attempt.lastGate);
            Vec pos = gate.respawn();
            event.setTo(new Location(to.getWorld(), pos.x(), pos.y(), pos.z(), gate.yaw(), gate.pitch()));
            player.setFallDistance(0);
        } else if (!course.inRegion(after)) {
            attempts.remove(id);
            player.sendMessage("Left " + course.name() + ".");
        } else if (after.minus(before).length() <= Crossing.MAX_STEP) {
            Gate next = course.gates().get(attempt.lastGate + 1);
            if (!crossed(next, before, after)) return;
            if (next.kind() == Gate.Kind.FINISH) {
                attempts.remove(id);
                long millis = (System.nanoTime() - attempt.started) / 1_000_000;
                player.sendMessage("Finished " + course.name() + " in " + millis + " ms.");
            } else {
                attempt.lastGate++;
                player.sendMessage("Checkpoint " + attempt.lastGate + ".");
            }
        }
    }

    private static Vec point(Location loc) { return new Vec(loc.getX(), loc.getY(), loc.getZ()); }

    private static boolean crossed(Gate gate, Vec before, Vec after) {
        return gate.shape() instanceof GateShape.TouchBox plate ? Crossing.touchEntered(plate, before, after)
                : Crossing.plane(gate.shape(), before, after).isPresent();
    }
}
