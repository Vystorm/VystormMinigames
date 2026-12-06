package at.esoren.vystormminigames.ui;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Setup in the game: which course an admin edits, the two region corners marked with the wand, and where a new gate
 * goes. Gates are placed where the admin stands, facing the admin's view (rounded to the nearest side), in the order
 * they are added: START first, FINISH last. The pure placement rules are static and tested without a server.
 */
public final class SetupWand {
    /** Tag on the wand item. */
    public static final NamespacedKey WAND = NamespacedKey.fromString("minigames:wand");
    /** A new gate must be at least this far from the previous one (metres between the centres). */
    public static final double MIN_GATE_DISTANCE = 1.0;
    /** The start spawn point lies this far before the start plane. */
    public static final double START_SPAWN_BACK = 0.5;
    /** Default wall gate size and ring radius. */
    public static final double DEFAULT_WALL = 3, DEFAULT_RING = 2.5;
    /** Default ring radius on elytra courses, and the pitch below which an elytra ring stands upright. */
    public static final double DEFAULT_ELYTRA_RING = 4, LEVEL_PITCH = 10;

    /** The shape asked for in {@code /games gate add <kind> [plate|wall <w> <h>|ring <r>]}. */
    public enum ShapeKind { PLATE, WALL, RING }

    public record ShapeSpec(ShapeKind kind, double a, double b) {
        public static ShapeSpec defaults(Gate.Kind gate) { return gate == Gate.Kind.CHECKPOINT ? new ShapeSpec(ShapeKind.PLATE, 0, 0) : new ShapeSpec(ShapeKind.WALL, DEFAULT_WALL, DEFAULT_WALL); }
    }

    /** The result of adding a gate: the new gate list, or a refusal with a language key and its placeholders. */
    public record AddResult(List<Gate> gates, String refusal, Object[] args) {
        public boolean ok() { return refusal == null; }
        static AddResult refused(String key, Object... args) { return new AddResult(null, key, args); }
    }

    private final Map<UUID, String> editing = new ConcurrentHashMap<>();
    private final Map<UUID, Vec[]> corners = new ConcurrentHashMap<>();
    private final Map<UUID, String> cornerWorld = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------ edit mode and corners

    public void edit(UUID admin, String courseId) {
        if (!java.util.Objects.equals(editing.get(admin), courseId)) forget(admin);
        if (courseId != null) editing.put(admin, courseId);
    }

    public Optional<String> editing(UUID admin) { return Optional.ofNullable(editing.get(admin)); }

    /** Whether this admin edits exactly this course. */
    public boolean editing(UUID admin, String courseId) { return courseId != null && courseId.equals(editing.get(admin)); }

    public Map<UUID, String> editors() { return Map.copyOf(editing); }

    public void corner(UUID admin, int n, String world, Vec block) {
        Vec[] pair = corners.computeIfAbsent(admin, k -> new Vec[2]);
        if (!world.equals(cornerWorld.get(admin))) { pair[0] = null; pair[1] = null; cornerWorld.put(admin, world); }
        pair[n == 1 ? 0 : 1] = block;
    }

    /** Both corners and their world, if set. */
    public Optional<Vec[]> corners(UUID admin) {
        Vec[] pair = corners.get(admin);
        return pair == null || pair[0] == null || pair[1] == null ? Optional.empty() : Optional.of(pair.clone());
    }

    public Optional<String> cornerWorld(UUID admin) { return Optional.ofNullable(cornerWorld.get(admin)); }

    public void forget(UUID admin) { editing.remove(admin); corners.remove(admin); cornerWorld.remove(admin); }

    // ------------------------------------------------------------------ placement (pure)

    /** The horizontal direction a yaw looks at, rounded to the nearest side (yaw 0 = south +z, 90 = west, 180 = north). */
    public static Vec facing(float yaw) {
        double y = ((yaw % 360) + 360) % 360;
        int side = (int) Math.round(y / 90) % 4;
        return switch (side) {
            case 0 -> new Vec(0, 0, 1);
            case 1 -> new Vec(-1, 0, 0);
            case 2 -> new Vec(0, 0, -1);
            default -> new Vec(1, 0, 0);
        };
    }

    /** The facing of an elytra ring: the admin's view, upright when the pitch is under 10 degrees. */
    public static Vec elytraFacing(float yaw, float pitch) { return Gate.look(yaw, Math.abs(pitch) < LEVEL_PITCH ? 0 : pitch); }

    /** The shape of a gate placed with the admin's feet at {@code feet} looking at {@code yaw}. */
    public static GateShape shape(ShapeSpec spec, Vec feet, float yaw) { return shape(spec, feet, facing(yaw)); }

    /** The shape of a gate placed with the admin's feet at {@code feet}, facing {@code normal}. */
    public static GateShape shape(ShapeSpec spec, Vec feet, Vec normal) {
        return switch (spec.kind()) {
            case PLATE -> {
                Vec min = new Vec(Math.floor(feet.x()), Math.floor(feet.y() + 1e-6), Math.floor(feet.z()));
                yield new GateShape.TouchBox(min, min.plus(new Vec(1, 0.0625, 1)));
            }
            case WALL -> {
                double w = spec.a() > 0 ? spec.a() : DEFAULT_WALL, h = spec.b() > 0 ? spec.b() : DEFAULT_WALL;
                yield new GateShape.PlaneBox(new Vec(feet.x(), feet.y() + h / 2, feet.z()), normal, w / 2, h / 2);
            }
            case RING -> new GateShape.Ring(feet.plus(new Vec(0, 0.9, 0)), normal, spec.a() > 0 ? spec.a() : DEFAULT_RING);
        };
    }

    /**
     * The respawn point of a gate: START 0.5 m before its plane (so a reset never stands on or past it), other plane
     * gates 0.5 m after theirs, plates on the plate.
     */
    public static Vec respawn(Gate.Kind kind, GateShape shape, Vec feet) {
        return switch (shape) {
            case GateShape.TouchBox box -> new Vec(box.centre().x(), box.max().y(), box.centre().z());
            case GateShape.PlaneBox box -> planeSpawn(kind, box.centre(), box.normal(), feet);
            case GateShape.Ring ring -> planeSpawn(kind, ring.centre(), ring.normal(), feet);
        };
    }

    private static Vec planeSpawn(Gate.Kind kind, Vec centre, Vec normal, Vec feet) {
        Vec n = normal.normalize();
        double along = feet.minus(centre).dot(n);
        Vec onPlane = feet.minus(n.scale(along));
        return onPlane.plus(n.scale(kind == Gate.Kind.START ? -START_SPAWN_BACK : START_SPAWN_BACK));
    }

    /** Adds a gate to a course's gates (START first, FINISH last, not closer than 1 m to the previous gate). */
    public static AddResult addGate(Course course, Gate.Kind kind, ShapeSpec spec, Vec feet, float yaw, float pitch) {
        return addGate(course, kind, spec, feet, yaw, pitch, null);
    }

    public static AddResult addGate(Course course, Gate.Kind kind, ShapeSpec spec, Vec feet, float yaw, float pitch, Integer before) {
        List<Gate> gates = course.gates();
        if (before != null && (kind != Gate.Kind.CHECKPOINT || before < 1 || before >= gates.size()))
            return AddResult.refused("gate.no-such", "n", before);
        boolean hasStart = gates.stream().anyMatch(g -> g.kind() == Gate.Kind.START);
        boolean hasFinish = gates.stream().anyMatch(g -> g.kind() == Gate.Kind.FINISH);
        if (kind == Gate.Kind.START && hasStart) return AddResult.refused("gate.start-exists");
        if (kind != Gate.Kind.START && !hasStart) return AddResult.refused("gate.need-start");
        if (hasFinish && kind != Gate.Kind.CHECKPOINT) return AddResult.refused("gate.finish-exists");
        boolean elytra = course.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA;
        ShapeSpec chosen = spec != null ? spec : elytra ? new ShapeSpec(ShapeKind.RING, DEFAULT_ELYTRA_RING, 0) : ShapeSpec.defaults(kind);
        GateShape shape = elytra ? shape(chosen, feet, elytraFacing(yaw, pitch)) : shape(chosen, feet, yaw);
        at.esoren.vystormminigames.course.Boost boost = elytra && kind == Gate.Kind.CHECKPOINT && shape instanceof GateShape.Ring
                ? at.esoren.vystormminigames.course.Boost.DEFAULT : at.esoren.vystormminigames.course.Boost.NONE;
        Gate gate = new Gate(gates.size(), kind, shape, respawn(kind, shape, feet), yaw, pitch, "", boost);
        int insertion = before != null ? before : hasFinish ? gates.size() - 1 : gates.size();
        for (int neighbour = Math.max(0, insertion - 1); neighbour < Math.min(gates.size(), insertion + 1); neighbour++) {
            Gate previous = gates.get(neighbour);
            double distance = previous.centre().minus(gate.centre()).length();
            if (distance < MIN_GATE_DISTANCE)
                return AddResult.refused("gate.too-close", "n", previous.index(), "distance", String.format(java.util.Locale.ROOT, "%.1f", distance), "min", MIN_GATE_DISTANCE);
        }
        List<Gate> out = new ArrayList<>(gates);
        out.add(insertion, gate.withIndex(insertion));
        for (int i = insertion + 1; i < out.size(); i++) out.set(i, out.get(i).withIndex(i));
        return new AddResult(out, null, new Object[0]);
    }

    /** The gates without one (indices follow). */
    public static List<Gate> removeGate(List<Gate> gates, int index) {
        List<Gate> out = new ArrayList<>(gates);
        out.remove(index);
        return out;
    }

    /** A gate moved to where the admin stands now, keeping its kind and shape size (elytra: also its boost; facing the view). */
    public static Gate moved(Course course, Gate gate, Vec feet, float yaw, float pitch) {
        if (course.mode() != at.esoren.vystormminigames.course.Mode.ELYTRA) return moved(gate, feet, yaw, pitch);
        ShapeSpec spec = switch (gate.shape()) {
            case GateShape.TouchBox box -> new ShapeSpec(ShapeKind.PLATE, 0, 0);
            case GateShape.PlaneBox box -> new ShapeSpec(ShapeKind.WALL, box.halfWidth() * 2, box.halfHeight() * 2);
            case GateShape.Ring ring -> new ShapeSpec(ShapeKind.RING, ring.radius(), 0);
        };
        GateShape shape = shape(spec, feet, elytraFacing(yaw, pitch));
        if (gate.kind() == Gate.Kind.START) {
            // Rotate the saved run-up with the new heading and translate it with the ring.
            Vec offset = gate.respawn().minus(gate.centre());
            double rotation = Math.toRadians(yaw - gate.yaw());
            Vec rotated = new Vec(offset.x() * Math.cos(rotation) - offset.z() * Math.sin(rotation), offset.y(),
                    offset.x() * Math.sin(rotation) + offset.z() * Math.cos(rotation));
            return new Gate(gate.index(), gate.kind(), shape, shape.centre().plus(rotated), yaw, pitch, gate.text(), gate.boost());
        }
        return new Gate(gate.index(), gate.kind(), shape, respawn(gate.kind(), shape, feet), yaw, pitch, gate.text(), gate.boost());
    }

    /** A gate moved to where the admin stands now, keeping its kind and shape size. */
    public static Gate moved(Gate gate, Vec feet, float yaw, float pitch) {
        ShapeSpec spec = switch (gate.shape()) {
            case GateShape.TouchBox box -> new ShapeSpec(ShapeKind.PLATE, 0, 0);
            case GateShape.PlaneBox box -> new ShapeSpec(ShapeKind.WALL, box.halfWidth() * 2, box.halfHeight() * 2);
            case GateShape.Ring ring -> new ShapeSpec(ShapeKind.RING, ring.radius(), 0);
        };
        GateShape shape = shape(spec, feet, yaw);
        return new Gate(gate.index(), gate.kind(), shape, respawn(gate.kind(), shape, feet), yaw, pitch, gate.text());
    }

    // ------------------------------------------------------------------ the wand item and its clicks

    public static ItemStack wand(String name) {
        ItemStack item = new ItemStack(Material.BLAZE_ROD);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.getPersistentDataContainer().set(WAND, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    public static boolean isWand(ItemStack item) {
        if (item == null || item.getType() != Material.BLAZE_ROD || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(WAND, PersistentDataType.BYTE);
    }

    /**
     * Whether an earlier stage stopped this click. Clicks into the air arrive cancelled from the start (no block to
     * use), so only a denied item use counts: Core denies it for a click that pressed a screen button and closed the
     * screen; without this check that click also set a corner.
     */
    static boolean stopped(PlayerInteractEvent event) {
        return event.useItemInHand() == org.bukkit.event.Event.Result.DENY;
    }

    /** Wand clicks: left = corner 1, right = corner 2 (the clicked block, or the block at the feet). */
    public void register(Plugin plugin, EventStages stages, String adminPermission, BiConsumer<Player, Object[]> cornerSet) {
        stages.handle(plugin, org.bukkit.event.player.PlayerQuitEvent.class, EventStage.OBSERVE, event -> forget(event.getPlayer().getUniqueId()));
        stages.handle(plugin, PlayerInteractEvent.class, EventStage.ACT, true, event -> {
            if (event.getHand() != EquipmentSlot.HAND || !isWand(event.getItem())) return;
            if (stopped(event)) return;
            Player player = event.getPlayer();
            if (!player.hasPermission(adminPermission)) return;
            int n;
            if (event.getAction() == Action.LEFT_CLICK_BLOCK || event.getAction() == Action.LEFT_CLICK_AIR) n = 1;
            else if (event.getAction() == Action.RIGHT_CLICK_BLOCK || event.getAction() == Action.RIGHT_CLICK_AIR) n = 2;
            else return;
            event.setCancelled(true);
            Block block = event.getClickedBlock();
            Location at = block != null ? block.getLocation() : player.getLocation().getBlock().getLocation();
            if (at.getWorld() == null) return;
            Vec v = new Vec(at.getBlockX(), at.getBlockY(), at.getBlockZ());
            corner(player.getUniqueId(), n, at.getWorld().getName(), v);
            cornerSet.accept(player, new Object[]{n, at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ()});
        });
    }
}
