package at.esoren.vystormminigames.course;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What a player may and may not do on one course. Kit items and fixed effects are Bukkit-serialised maps
 * ({@code ItemStack.serialize()}, effect maps). Only the rules in {@link #TIMING} affect times: changing one of them
 * starts a new leaderboard ({@link #timingFingerprint()}).
 */
public record Rules(boolean elytra, boolean fireworks, Effects effects, boolean pearls, boolean riptide,
                    Damage damage, boolean pvp, boolean pushing, boolean interactRedstone, boolean hidePlayers,
                    boolean anyOrder, int resetPenaltyMillis, int timeLimitSeconds, boolean startByWalking,
                    boolean restartOnStart, List<String> allowedCommands, FinishCommands finishMode,
                    int finishCooldownSeconds, List<String> finishCommands, List<Map<String, Object>> kit,
                    List<Map<String, Object>> fixedEffects) {

    /** Effects during a run: every effect is cleared and blocked, or the course gives a fixed set. */
    public enum Effects { CLEARED, FIXED }

    /** Damage during a run: none, only fall damage, or all (lethal damage is always a reset, never a death). */
    public enum Damage { OFF, FALL_ONLY, ON }

    /** When the finish commands run: first finish only, every new personal best, every finish (with a cooldown). */
    public enum FinishCommands { FIRST, BEST, EVERY }

    /** The record components that affect times, in fingerprint order. */
    public static final List<String> TIMING = List.of("elytra", "fireworks", "effects", "fixedEffects", "pearls", "riptide", "kit", "resetPenaltyMillis", "anyOrder");

    public Rules {
        if (effects == null || damage == null || finishMode == null) throw new IllegalArgumentException("rules need effects, damage and finish mode");
        resetPenaltyMillis = Math.max(0, resetPenaltyMillis);
        timeLimitSeconds = Math.max(0, timeLimitSeconds);
        finishCooldownSeconds = Math.max(0, finishCooldownSeconds);
        allowedCommands = allowedCommands == null ? List.of() : List.copyOf(allowedCommands);
        finishCommands = finishCommands == null ? List.of() : List.copyOf(finishCommands);
        kit = copyMaps(kit);
        fixedEffects = copyMaps(fixedEffects);
    }

    private static List<Map<String, Object>> copyMaps(List<Map<String, Object>> maps) {
        if (maps == null) return List.of();
        List<Map<String, Object>> out = new ArrayList<>(maps.size());
        for (Map<String, Object> map : maps) out.add(java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(map)));
        return List.copyOf(out);
    }

    /** The classic jump and run: nothing allowed, no damage, effects cleared, start by walking, restart on START. */
    public static Rules classic() {
        return new Rules(false, false, Effects.CLEARED, false, false, Damage.OFF, false, false, false, false,
                false, 0, 0, true, true, List.of(), FinishCommands.FIRST, 0, List.of(), List.of(), List.of());
    }

    /** The rules a new elytra course starts with: gliding allowed, started by menu or command at the launch point (never by flying in). */
    public static Rules elytraCourse() { return classic().with("elytra", true).with("startByWalking", false); }

    /**
     * The rules a new spleef arena starts with: as the classic course, but players push each other as in vanilla
     * (bumping is part of spleef), no walking start and no restart (rounds start from the queue). PvP stays off.
     */
    public static Rules spleefArena() { return classic().with("pushing", true).with("startByWalking", false).with("restartOnStart", false); }

    /** A hash over the rules that affect times (elytra, fireworks, effects, fixed effects, pearls, riptide, kit, penalty, order). */
    public String timingFingerprint() {
        StringBuilder text = new StringBuilder();
        for (String name : TIMING) text.append(name).append('=').append(canonical(value(name))).append(';');
        return sha256(text.toString());
    }

    /** The value of one record component by name. */
    public Object value(String name) {
        for (RecordComponent c : Rules.class.getRecordComponents()) {
            if (!c.getName().equals(name)) continue;
            try { return c.getAccessor().invoke(this); }
            catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
        }
        throw new IllegalArgumentException("no rule " + name);
    }

    /** A copy with one component replaced; unknown names and values of the wrong type throw IllegalArgumentException. */
    public Rules with(String name, Object newValue) {
        RecordComponent[] components = Rules.class.getRecordComponents();
        Object[] values = new Object[components.length];
        Class<?>[] types = new Class<?>[components.length];
        boolean found = false;
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            try { values[i] = components[i].getAccessor().invoke(this); }
            catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
            if (!components[i].getName().equals(name)) continue;
            found = true;
            Class<?> boxed = boxed(types[i]);
            if (newValue == null || !boxed.isInstance(newValue)) throw new IllegalArgumentException(name + " needs " + boxed.getSimpleName() + ", got " + newValue);
            values[i] = newValue;
        }
        if (!found) throw new IllegalArgumentException("no rule " + name);
        try {
            Constructor<Rules> constructor = Rules.class.getDeclaredConstructor(types);
            return constructor.newInstance(values);
        } catch (java.lang.reflect.InvocationTargetException failed) {
            throw failed.getCause() instanceof RuntimeException r ? r : new IllegalArgumentException(failed.getCause());
        } catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
    }

    /** The component names in declaration order (the rows of the course menu). */
    public static List<String> names() {
        List<String> out = new ArrayList<>();
        for (RecordComponent c : Rules.class.getRecordComponents()) out.add(c.getName());
        return out;
    }

    public static Class<?> type(String name) {
        for (RecordComponent c : Rules.class.getRecordComponents()) if (c.getName().equals(name)) return c.getType();
        throw new IllegalArgumentException("no rule " + name);
    }

    static Class<?> boxed(Class<?> type) {
        if (type == boolean.class) return Boolean.class;
        if (type == int.class) return Integer.class;
        return type;
    }

    /** Text form that does not depend on map order. */
    static String canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            TreeMap<String, String> sorted = new TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k), canonical(v)));
            return sorted.toString();
        }
        if (value instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            for (Object o : list) out.add(canonical(o));
            return out.toString();
        }
        if (value instanceof Set<?> set) return canonical(new ArrayList<>(set));
        return String.valueOf(value);
    }

    static String sha256(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 16); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
