package at.esoren.vystormminigames.spleef;

import Vystorm.vystorm_core.API;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.course.internal.CourseGeometry;
import at.esoren.vystormminigames.platform.GameServer;
import at.esoren.vystormminigames.run.MoveAdapter;
import at.esoren.vystormminigames.ui.Host;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Previews, scans and saves arena floors and tracks stale layouts. Server thread only.
 * Internal, not API.
 */
public final class FloorService {
    private final FloorStore floorStore;
    private final GameServer server;
    private final Host host;

    public FloorService(GameServer server, FloorStore floorStore) {
        this.server = server;
        this.host = server.host();
        this.floorStore = floorStore;
    }

    public boolean scanning(String id) { return scanning.contains(id); }

    /** {@code /games spleef floor}: searches the region for the floor, saves the copy and sets the lose height under it. */
    public void previewFloor(Player admin, Course arena) {
        var floor = host.spleef().floor(arena.id());
        if (floor.isEmpty()) { host.say(admin, "spleef.no-floor", "arena", arena.name()); return; }
        if (!admin.getWorld().getName().equals(arena.world())) { host.say(admin, "exit.other-world", "course", arena.name()); return; }
        Vec feet = MoveAdapter.vec(admin.getLocation());
        List<Vystorm.vystorm_core.visual.Point3> points = new ArrayList<>();
        floor.get().layers().stream().sorted(java.util.Comparator.comparingDouble(box -> Math.abs(box.minY() - feet.y())))
                .limit(8).forEach(box -> {
                    double y = box.minY() + 1.05;
                    for (int step = 0; step <= 16; step++) {
                        double x = box.minX() + box.sizeX() * step / 16.0;
                        double z = box.minZ() + box.sizeZ() * step / 16.0;
                        points.add(new Vystorm.vystorm_core.visual.Point3(x, y, box.minZ()));
                        points.add(new Vystorm.vystorm_core.visual.Point3(x, y, box.maxZ() + 1));
                        points.add(new Vystorm.vystorm_core.visual.Point3(box.minX(), y, z));
                        points.add(new Vystorm.vystorm_core.visual.Point3(box.maxX() + 1, y, z));
                    }
                });
        server.core().particle().visuals().particles(admin, org.bukkit.Particle.END_ROD, points, null);
    }

    private final Set<String> scanning = ConcurrentHashMap.newKeySet();

    public void saveFloor(Player admin, Course arena) {
        if (host.spleef().busyArena(arena.id()) || scanning.contains(arena.id()) || host.spleef().stoppable(arena.id())) { host.say(admin, "spleef.floor.busy", "arena", arena.name()); return; }
        World world = arena.world() == null ? null : server.plugin().getServer().getWorld(arena.world());
        if (world == null || !CourseGeometry.playable(arena)) { host.say(admin, "spleef.floor.no-region", "arena", arena.name()); return; }
        Vec min = arena.regionMin(), max = arena.regionMax();
        var region = at.esoren.vystormminigames.spleef.FloorTemplate.Box.of((int) Math.floor(min.x()), (int) Math.floor(min.y()), (int) Math.floor(min.z()),
                (int) Math.floor(max.x()), (int) Math.floor(max.y()), (int) Math.floor(max.z()));
        var materials = arena.spleef().materialSet();
        at.esoren.vystormminigames.spleef.FloorTemplate.Scan scan;
        try {
            scan = new at.esoren.vystormminigames.spleef.FloorTemplate.Scan(region, materials, new at.esoren.vystormminigames.spleef.FloorTemplate.BlockReader() {
                @Override public String material(int x, int y, int z) { return world.getBlockAt(x, y, z).getType().name(); }
                @Override public String data(int x, int y, int z) { return world.getBlockAt(x, y, z).getBlockData().getAsString(); }
            });
        } catch (at.esoren.vystormminigames.spleef.FloorTemplate.FloorException refused) {
            host.say(admin, refused.key(), "arena", arena.name(), "n", refused.value(), "materials", String.join(", ", arena.spleef().floorMaterials()));
            return;
        }
        scanning.add(arena.id());
        // the floor is read on the arena's region thread (Folia; at once on Paper, Purpur and Spigot)
        Location place = new Location(world, (min.x() + max.x()) / 2, (min.y() + max.y()) / 2, (min.z() + max.z()) / 2);
        Runnable step = new Runnable() {
            int ticks;
            @Override public void run() {
                boolean again = false;
                try {
                    if (host.courses().get(arena.id()).orElse(null) != arena || server.plugin().getServer().getWorld(arena.world()) != world
                            || !min.equals(arena.regionMin()) || !max.equals(arena.regionMax()) || !materials.equals(arena.spleef().materialSet())) {
                        host.say(admin, "spleef.floor.no-region", "arena", arena.name());
                        return;
                    }
                    var floor = scan.step(1000);
                    if (floor != null) { finishFloor(admin, arena, floor); return; }
                    if (ticks++ % 20 == 0) server.bar(admin, "floor-progress", "arena", arena.name(), "n", scan.progress());
                    server.tasks().regionLater(place, 1, this);
                    again = true;
                } catch (at.esoren.vystormminigames.spleef.FloorTemplate.FloorException refused) {
                    host.say(admin, refused.key(), "arena", arena.name(), "n", refused.value(), "materials", String.join(", ", materials));
                } catch (RuntimeException outside) {
                    // a block of another region (Folia: an arena larger than one region): the scan cannot read it
                    server.plugin().getLogger().warning("Floor scan of " + arena.id() + " stopped: " + outside);
                    host.say(admin, "spleef.floor.no-region", "arena", arena.name());
                } finally {
                    if (!again) {
                        scanning.remove(arena.id());
                        host.spleef().scanEnded(arena.id());
                    }
                }
            }
        };
        server.threads().place(place, step);
    }

    private void finishFloor(Player admin, Course arena, at.esoren.vystormminigames.spleef.FloorTemplate floor) {
        try { floorStore.save(arena.id(), floor); }
        catch (IOException failure) { host.say(admin, "save-failed"); server.plugin().getLogger().warning("Saving the floor of " + arena.id() + " failed: " + failure); return; }
        var previousFloor = host.spleef().floor(arena.id());
        boolean manual = arena.manualFloor() || previousFloor.map(old -> arena.floorY() != old.layers().get(old.layers().size() - 1).minY() - 1).orElse(false);
        host.spleef().floor(arena.id(), floor);
        int lowest = floor.layers().get(floor.layers().size() - 1).minY();
        try { host.courses().update(arena.id(), c -> { c.floorStale(false); c.manualFloor(manual); if (!manual) c.floorY(lowest - 1); }); }
        catch (IOException failure) { host.say(admin, "save-failed"); return; }
        host.say(admin, "spleef.floor.saved", "arena", arena.name(), "n", floor.floorBlocks(), "layers", floor.layers().size(), "y", arena.floorY());

    }

    public void floorEdited(Player player, org.bukkit.block.Block block) {
        if (!player.hasPermission(Host.ADMIN)) return;
        host.wand().editing(player.getUniqueId()).flatMap(host.courses()::get).ifPresent(course -> {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.SPLEEF || course.floorStale() || host.spleef().busyArena(course.id())
                    || !block.getWorld().getName().equals(course.world()) || !course.inRegion(new Vec(block.getX(), block.getY(), block.getZ()))) return;
            var floor = host.spleef().floor(course.id());
            if (floor.isEmpty() || !(floor.get().layers().stream().anyMatch(box -> box.contains(block.getX(), block.getY(), block.getZ()))
                    || course.spleef().materialSet().contains(block.getType().name()))) return;
            try { host.courses().update(course.id(), c -> c.floorStale(true)); host.say(player, "floor-stale", "arena", course.name()); }
            catch (IOException failure) { server.plugin().getLogger().warning("Could not mark arena floor stale: " + failure); }
        });
    }
}
