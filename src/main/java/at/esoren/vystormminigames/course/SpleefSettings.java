package at.esoren.vystormminigames.course;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What a spleef arena adds to its {@link Rules}: queue sizes, the countdown, when the floor starts to decay from the
 * edge and how fast, the floor materials, snowballs in the kit and when a round counts for the statistics. Spleef has
 * no times, so none of this is part of a layout fingerprint. Defaults are the starting values of the spleef study
 * (findings-spleef.md); they are guesses to tune with people.
 *
 * @param minPlayers       players in the queue that start the countdown (2 to 64)
 * @param maxPlayers       players in one round; more wait for the next (min to 64)
 * @param countdownSeconds countdown before a round (3 to 120)
 * @param decaySeconds     time after the round start when the floor starts to vanish from the edge (0 to 1800)
 * @param ringSeconds      time for one ring of the decay (0.5 to 30)
 * @param floorMaterials   block types the floor is made of (upper case names); blocks that fall are never floor
 * @param snowballs        snowballs in the kit; a snowball that hits a floor block breaks it (0 to 64)
 * @param statsMinPlayers  a round counts for wins and rounds only with at least this many players (2 to 64)
 * @param offFloorSeconds  standing on a block that is not floor (the rim, a wall) for this long puts a player out
 */
public record SpleefSettings(int minPlayers, int maxPlayers, int countdownSeconds, int decaySeconds, double ringSeconds,
                             List<String> floorMaterials, int snowballs, int statsMinPlayers, int offFloorSeconds) {

    /** Blocks that fall: a floor of them would collapse by itself, so they are never floor materials. */
    public static final Set<String> GRAVITY = Set.of("SAND", "RED_SAND", "SUSPICIOUS_SAND", "GRAVEL", "SUSPICIOUS_GRAVEL",
            "ANVIL", "CHIPPED_ANVIL", "DAMAGED_ANVIL", "DRAGON_EGG", "SCAFFOLDING", "POINTED_DRIPSTONE");

    public static final int MAX_PLAYERS = 64;

    public SpleefSettings {
        minPlayers = clamp(minPlayers, 2, MAX_PLAYERS);
        maxPlayers = clamp(maxPlayers, minPlayers, MAX_PLAYERS);
        countdownSeconds = clamp(countdownSeconds, 3, 120);
        decaySeconds = clamp(decaySeconds, 0, 1800);
        ringSeconds = Math.max(0.5, Math.min(30, ringSeconds));
        floorMaterials = materials(floorMaterials);
        snowballs = clamp(snowballs, 0, 64);
        statsMinPlayers = clamp(statsMinPlayers, 2, MAX_PLAYERS);
        offFloorSeconds = clamp(offFloorSeconds, 1, 30);
    }

    public static SpleefSettings defaults() {
        return new SpleefSettings(2, 16, 10, 120, 2.0, List.of("SNOW_BLOCK"), 0, 3, 2);
    }

    /** Upper case, without namespace and duplicates; gravity blocks dropped. An empty list falls back to snow blocks. */
    static List<String> materials(List<String> raw) {
        Set<String> out = new LinkedHashSet<>();
        if (raw != null) for (String name : raw) {
            if (name == null) continue;
            String m = name.strip().toUpperCase(Locale.ROOT);
            if (m.startsWith("MINECRAFT:")) m = m.substring("MINECRAFT:".length());
            if (m.isEmpty() || isGravity(m)) continue;
            out.add(m);
        }
        return out.isEmpty() ? List.of("SNOW_BLOCK") : List.copyOf(out);
    }

    /** Whether a block type (upper case name) falls like sand. */
    public static boolean isGravity(String material) { return GRAVITY.contains(material) || material.endsWith("_CONCRETE_POWDER"); }

    /** The floor materials as a set. */
    public Set<String> materialSet() { return Set.copyOf(floorMaterials); }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    public Object value(String name) {
        for (RecordComponent c : SpleefSettings.class.getRecordComponents()) {
            if (!c.getName().equals(name)) continue;
            try { return c.getAccessor().invoke(this); }
            catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
        }
        throw new IllegalArgumentException("no spleef setting " + name);
    }

    /** A copy with one component replaced; unknown names and values of the wrong type throw IllegalArgumentException. */
    public SpleefSettings with(String name, Object newValue) {
        RecordComponent[] components = SpleefSettings.class.getRecordComponents();
        Object[] values = new Object[components.length];
        Class<?>[] types = new Class<?>[components.length];
        boolean found = false;
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            try { values[i] = components[i].getAccessor().invoke(this); }
            catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
            if (!components[i].getName().equals(name)) continue;
            found = true;
            Object v = newValue;
            if (types[i] == double.class && v instanceof Number n) v = n.doubleValue();
            Class<?> boxed = types[i] == double.class ? Double.class : Rules.boxed(types[i]);
            if (v == null || !boxed.isInstance(v)) throw new IllegalArgumentException(name + " needs " + boxed.getSimpleName() + ", got " + newValue);
            values[i] = v;
        }
        if (!found) throw new IllegalArgumentException("no spleef setting " + name);
        try {
            Constructor<SpleefSettings> constructor = SpleefSettings.class.getDeclaredConstructor(types);
            return constructor.newInstance(values);
        } catch (java.lang.reflect.InvocationTargetException failed) {
            throw failed.getCause() instanceof RuntimeException r ? r : new IllegalArgumentException(failed.getCause());
        } catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
    }

    /** The component names in declaration order (the spleef rows of the arena menu). */
    public static List<String> names() {
        List<String> out = new ArrayList<>();
        for (RecordComponent c : SpleefSettings.class.getRecordComponents()) out.add(c.getName());
        return out;
    }

    public static Class<?> type(String name) {
        for (RecordComponent c : SpleefSettings.class.getRecordComponents()) if (c.getName().equals(name)) return c.getType();
        throw new IllegalArgumentException("no spleef setting " + name);
    }
}
