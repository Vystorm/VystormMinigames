package at.esoren.vystormminigames.course;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;

/**
 * What an elytra course adds to its {@link Rules}: speeds in blocks per tick (1 b/t = 20 m/s), the fireworks rule,
 * what touching the ground, water or a trap does, and whether pushes from items and others are allowed. Every value
 * affects times, so every change starts a new leaderboard ({@link #fingerprint()}). Defaults are the starting values
 * of the flight model study (findings-elytra.md).
 *
 * @param boostCap       speed limit after any ring boost (0.5 to 3.5, default 3.0 = 60 m/s)
 * @param startSpeed     speed along the facing at the launch point and after a reset (0 to 3.0, default 1.5)
 * @param courseElytra   players get an unbreakable course elytra for the run
 * @param fireworks      FORBIDDEN, ALLOWED (any rocket), COURSE (only the course rockets given at the start)
 * @param rockets        number of course rockets (0 to 64)
 * @param rocketPower    flight power of the course rockets (1 to 3)
 * @param ground         touching the ground: reset to the last ring, or allowed (take off again by jumping)
 * @param water          touching water or lava: reset or allowed
 * @param traps          cobwebs, powder snow, berry bushes: allowed as traps, or reset
 * @param wallPenaltyMillis time added when a wall hit resets the player (on top of the reset penalty)
 * @param movementItems  wind charges, mace bursts and spear lunges allowed
 * @param foreignPushes  knockback from others and pushes from other plugins allowed
 */
public record ElytraSettings(double boostCap, double startSpeed, boolean courseElytra, Fireworks fireworks, int rockets,
                             int rocketPower, Contact ground, Contact water, Trap traps, int wallPenaltyMillis,
                             boolean movementItems, boolean foreignPushes) {

    public enum Fireworks { FORBIDDEN, ALLOWED, COURSE }

    public enum Contact { RESET, ALLOWED }

    public enum Trap { TRAP, RESET }

    public static final double MIN_CAP = 0.5, MAX_CAP = 3.5, MAX_START = 3.0;

    public ElytraSettings {
        if (fireworks == null || ground == null || water == null || traps == null) throw new IllegalArgumentException("elytra settings need fireworks, ground, water and traps");
        boostCap = Math.max(MIN_CAP, Math.min(MAX_CAP, boostCap));
        startSpeed = Math.max(0, Math.min(MAX_START, startSpeed));
        rockets = Math.max(0, Math.min(64, rockets));
        rocketPower = Math.max(1, Math.min(3, rocketPower));
        wallPenaltyMillis = Math.max(0, wallPenaltyMillis);
    }

    public static ElytraSettings defaults() {
        return new ElytraSettings(3.0, 1.5, true, Fireworks.FORBIDDEN, 3, 1, Contact.RESET, Contact.RESET, Trap.TRAP, 0, false, false);
    }

    /** A hash over every component (all of them affect times). */
    public String fingerprint() {
        StringBuilder text = new StringBuilder();
        for (String name : names()) text.append(name).append('=').append(Rules.canonical(value(name))).append(';');
        return Rules.sha256(text.toString());
    }

    public Object value(String name) {
        for (RecordComponent c : ElytraSettings.class.getRecordComponents()) {
            if (!c.getName().equals(name)) continue;
            try { return c.getAccessor().invoke(this); }
            catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
        }
        throw new IllegalArgumentException("no elytra setting " + name);
    }

    /** A copy with one component replaced; unknown names and values of the wrong type throw IllegalArgumentException. */
    public ElytraSettings with(String name, Object newValue) {
        RecordComponent[] components = ElytraSettings.class.getRecordComponents();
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
            Class<?> boxed = boxed(types[i]);
            if (v == null || !boxed.isInstance(v)) throw new IllegalArgumentException(name + " needs " + boxed.getSimpleName() + ", got " + newValue);
            values[i] = v;
        }
        if (!found) throw new IllegalArgumentException("no elytra setting " + name);
        try {
            Constructor<ElytraSettings> constructor = ElytraSettings.class.getDeclaredConstructor(types);
            return constructor.newInstance(values);
        } catch (java.lang.reflect.InvocationTargetException failed) {
            throw failed.getCause() instanceof RuntimeException r ? r : new IllegalArgumentException(failed.getCause());
        } catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
    }

    /** The component names in declaration order (the elytra rows of the course menu). */
    public static List<String> names() {
        List<String> out = new ArrayList<>();
        for (RecordComponent c : ElytraSettings.class.getRecordComponents()) out.add(c.getName());
        return out;
    }

    public static Class<?> type(String name) {
        for (RecordComponent c : ElytraSettings.class.getRecordComponents()) if (c.getName().equals(name)) return c.getType();
        throw new IllegalArgumentException("no elytra setting " + name);
    }

    private static Class<?> boxed(Class<?> type) {
        if (type == double.class) return Double.class;
        return Rules.boxed(type);
    }
}
