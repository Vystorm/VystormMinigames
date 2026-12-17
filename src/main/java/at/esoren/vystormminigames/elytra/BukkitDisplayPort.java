package at.esoren.vystormminigames.elytra;

import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Ring outlines as block displays (1.19.4+ API, the same on Paper, Purpur and Spigot): one display per segment,
 * all standing at the ring centre with their own transformation, not saved with the world, full brightness, a view
 * range of 2.5 (160 blocks at the client's default entity distance; the server's tracking range for displays limits
 * it too). Scoreboard tags {@code vmg_ring} and {@code vmg_ring_<course>}; the per-runner highlight also
 * {@code vmg_next}, glows, and is shown only to its runner. Server thread.
 */
public final class BukkitDisplayPort implements RingDisplays.DisplayPort {
    public static final String TAG = "vmg_ring", NEXT_TAG = "vmg_next";
    static final float VIEW_RANGE = 2.5f;
    static final float THICK = 0.3f, THICK_NEXT = 0.45f;

    private final Plugin plugin;
    private final at.esoren.vystormminigames.platform.Threads threads;
    /** A ring whose spawn was handed to its region and has not run after this long is spawned again. */
    static final long PENDING_NANOS = 10_000_000_000L;

    public BukkitDisplayPort(Plugin plugin) { this(plugin, at.esoren.vystormminigames.platform.Threads.INLINE); }

    /**
     * {@code threads}: a ring is spawned, checked and removed on the thread of its chunk. Where the caller owns that
     * chunk (always on Paper, Purpur and Spigot) this happens at once, as before; elsewhere (Folia: the ring timer runs
     * on the global region, a runner's highlight on the runner's region) it is handed to the ring's region.
     */
    public BukkitDisplayPort(Plugin plugin, at.esoren.vystormminigames.platform.Threads threads) {
        this.plugin = plugin;
        this.threads = threads;
    }

    /** The displays of one ring: spawned at once or, handed to the ring's region, a moment later. */
    static final class Ring {
        final Location at;
        final long since = System.nanoTime();
        volatile List<Entity> entities;
        volatile boolean removed;
        /** The last check made on the ring's own thread (for callers on other threads). */
        volatile boolean valid = true;

        Ring(Location at, List<Entity> entities) { this.at = at; this.entities = entities; }
    }

    static Material material(String colour) {
        return switch (colour) {
            case "start" -> Material.LIME_CONCRETE;
            case "finish" -> Material.YELLOW_CONCRETE;
            case "next" -> Material.LIME_CONCRETE;
            default -> Material.LIGHT_BLUE_CONCRETE;
        };
    }

    @Override public Object spawn(String worldName, String courseId, List<RingLayout.Segment> segments, String colour, UUID onlyFor) {
        World world = Bukkit.getWorld(worldName);
        if (world == null || segments.isEmpty()) return new Ring(null, new ArrayList<>());
        Vec c = centre(segments);
        Location at = new Location(world, c.x(), c.y(), c.z(), 0f, 0f);
        if (threads.owns(at)) return new Ring(at, spawnNow(world, at, c, courseId, segments, colour, onlyFor));
        Ring ring = new Ring(at, null);
        threads.place(at, () -> {
            if (ring.removed) return;
            List<Entity> spawned = spawnNow(world, at, c, courseId, segments, colour, onlyFor);
            ring.entities = spawned;
            if (ring.removed) for (Entity e : spawned) e.remove();
        });
        return ring;
    }

    private List<Entity> spawnNow(World world, Location at, Vec c, String courseId, List<RingLayout.Segment> segments, String colour, UUID onlyFor) {
        List<Entity> out = new ArrayList<>();
        boolean next = "next".equals(colour);
        Player viewer = onlyFor == null ? null : Bukkit.getPlayer(onlyFor);
        if (onlyFor != null && viewer == null) return out;
        for (RingLayout.Segment s : segments) {
            BlockDisplay display = world.spawn(at, BlockDisplay.class);
            if (onlyFor != null) display.setVisibleByDefault(false);
            display.setPersistent(false);
            display.setBlock(material(colour).createBlockData());
            display.setTransformation(transformation(s, c, next ? THICK_NEXT : THICK));
            display.setViewRange(VIEW_RANGE);
            display.setBrightness(new Display.Brightness(15, 15));
            display.addScoreboardTag(TAG);
            display.addScoreboardTag(TAG + "_" + courseId);
            if (next) {
                display.addScoreboardTag(NEXT_TAG);
                display.setGlowColorOverride(Color.LIME);
                display.setGlowing(true);
            }
            if (viewer != null) threads.player(viewer, () -> viewer.showEntity(plugin, display));
            out.add(display);
        }
        return out;
    }

    /** The ring centre = the mean of the segment centres (they lie evenly on the circle). */
    static Vec centre(List<RingLayout.Segment> segments) {
        Vec sum = Vec.ZERO;
        for (RingLayout.Segment s : segments) sum = sum.plus(s.centre());
        return sum.scale(1.0 / segments.size());
    }

    /** A unit block scaled to (length, thick, thick), turned so x runs along the ring, centred on the segment. */
    static Transformation transformation(RingLayout.Segment s, Vec origin, float thick) {
        Vec t = s.tangent().normalize(), n = s.normal().normalize(), z = t.cross(n);
        Matrix3f m = new Matrix3f((float) t.x(), (float) t.y(), (float) t.z(), (float) n.x(), (float) n.y(), (float) n.z(), (float) z.x(), (float) z.y(), (float) z.z());
        Quaternionf rotation = new Quaternionf().setFromNormalized(m);
        float len = (float) s.length();
        Vector3f half = new Vector3f(len / 2, thick / 2, thick / 2);
        rotation.transform(half);
        Vec mid = s.centre().minus(origin);
        Vector3f translation = new Vector3f((float) mid.x() - half.x, (float) mid.y() - half.y, (float) mid.z() - half.z);
        return new Transformation(translation, rotation, new Vector3f(len, thick, thick), new Quaternionf());
    }

    @Override public boolean alive(Object handle) {
        if (!(handle instanceof Ring ring) || ring.removed) return false;
        List<Entity> list = ring.entities;
        if (list == null) return System.nanoTime() - ring.since < PENDING_NANOS;   // handed to its region, not spawned yet
        if (list.isEmpty()) return false;
        if (!threads.owns(ring.at)) {
            // another region's entities: the answer of the last check there, and a new check for the next call
            threads.place(ring.at, () -> ring.valid = valid(list));
            return ring.valid;
        }
        return valid(list);
    }

    private static boolean valid(List<Entity> list) {
        for (Entity e : list) if (!e.isValid()) return false;
        return true;
    }

    @Override public void remove(Object handle) {
        if (!(handle instanceof Ring ring)) return;
        ring.removed = true;
        List<Entity> list = ring.entities;
        if (list == null || list.isEmpty()) return;
        threads.place(ring.at, () -> { for (Entity e : list) e.remove(); });
    }

    @Override public boolean loaded(String worldName, Vec at) {
        World world = worldName == null ? null : Bukkit.getWorld(worldName);
        return world != null && world.isChunkLoaded((int) Math.floor(at.x()) >> 4, (int) Math.floor(at.z()) >> 4);
    }

    /** Removes ring displays left in loaded chunks (a stop that skipped onDisable); returns how many. */
    public static int removeStrays() {
        int n = 0;
        for (World world : Bukkit.getWorlds())
            for (BlockDisplay display : world.getEntitiesByClass(BlockDisplay.class))
                if (display.getScoreboardTags().contains(TAG)) { display.remove(); n++; }
        return n;
    }
}
