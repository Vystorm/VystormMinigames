package at.esoren.vystormminigames.course;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What an ice-ball arena plays with. Two kinds of round ({@link #mode()}):
 * <ul>
 *   <li>{@link Play#ELIMINATION}: hearts are the lives of a round: nothing heals them during the round, every hit of
 *   an opponent's ice ball (snowball before Minecraft 26.4) costs {@link #hitHearts()}, and at zero the player is out
 *   and watches.</li>
 *   <li>{@link Play#HIGHSCORE}: nobody is out; every hit scores {@link #hitPoints()} for the thrower and the highest
 *   score at the end of the timer wins.</li>
 * </ul>
 * A round starts in the arena itself (no lobby) after a countdown and ends at the latest after {@link #roundSeconds()}.
 * Arenas have no times, so none of this is part of a layout fingerprint.
 *
 * @param mode              elimination (hearts as lives) or highscore (points on a timer)
 * @param hearts            hearts every player starts with (1 to 10; elimination)
 * @param hitHearts         hearts one hit costs (0.5 to 10, in half hearts; elimination)
 * @param hitPoints         points one hit scores (1 to 100; highscore)
 * @param projectiles       ice balls in the starting kit (1 to 64)
 * @param refillAmount      ice balls a refill point gives (1 to 64)
 * @param refillSeconds     time until an emptied refill point is full again (1 to 600)
 * @param autoRefillSeconds one ice ball every this many seconds up to the starting kit (0 = off, else 1 to 600)
 * @param roundSeconds      the round timer (30 to 3600)
 * @param countdownSeconds  countdown before the round (3 to 60)
 * @param minPlayers        players in the arena that start the countdown (2 to 64)
 * @param maxPlayers        players in one round (min to 64)
 * @param teams             0 = everyone for themselves, else the number of teams (2 to 8)
 * @param statsMinPlayers   a round counts for wins, rounds and highscores only with at least this many players (2 to 64)
 */
public record IceSettings(Play mode, int hearts, double hitHearts, int hitPoints, int projectiles, int refillAmount, int refillSeconds,
                          int autoRefillSeconds, int roundSeconds, int countdownSeconds, int minPlayers, int maxPlayers, int teams,
                          int statsMinPlayers) {

    /** The kind of round. */
    public enum Play {
        ELIMINATION, HIGHSCORE;

        /** The name in files and commands ({@code elimination}, {@code highscore}). */
        public String key() { return name().toLowerCase(Locale.ROOT); }

        /** {@code elimination} or {@code highscore} (any case); IllegalArgumentException otherwise. */
        public static Play of(String key) {
            if (key != null) for (Play p : values()) if (p.key().equalsIgnoreCase(key.trim())) return p;
            throw new IllegalArgumentException("no ice-ball mode " + key + " (elimination or highscore)");
        }
    }

    public static final int MAX_PLAYERS = 64, MAX_TEAMS = 8;

    public IceSettings {
        mode = mode == null ? Play.ELIMINATION : mode;
        hearts = clamp(hearts, 1, 10);
        hitHearts = Math.round(Math.max(0.5, Math.min(10, hitHearts)) * 2) / 2.0;
        hitPoints = clamp(hitPoints, 1, 100);
        projectiles = clamp(projectiles, 1, 64);
        refillAmount = clamp(refillAmount, 1, 64);
        refillSeconds = clamp(refillSeconds, 1, 600);
        autoRefillSeconds = clamp(autoRefillSeconds, 0, 600);
        roundSeconds = clamp(roundSeconds, 30, 3600);
        countdownSeconds = clamp(countdownSeconds, 3, 60);
        minPlayers = clamp(minPlayers, 2, MAX_PLAYERS);
        maxPlayers = clamp(maxPlayers, minPlayers, MAX_PLAYERS);
        teams = teams < 2 ? 0 : Math.min(MAX_TEAMS, teams);
        statsMinPlayers = clamp(statsMinPlayers, 2, MAX_PLAYERS);
    }

    public static IceSettings defaults() { return new IceSettings(Play.ELIMINATION, 3, 1.0, 1, 16, 4, 15, 0, 180, 10, 2, 16, 0, 2); }

    /** Whether players play in teams. */
    public boolean teamPlay() { return teams >= 2; }

    /** Whether rounds are played for points on the timer (nobody is out by hits). */
    public boolean highscore() { return mode == Play.HIGHSCORE; }

    /** Starting lives in half hearts. */
    public int halfHearts() { return hearts * 2; }

    /** What one hit costs in half hearts. */
    public int hitHalfHearts() { return (int) Math.round(hitHearts * 2); }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Whether a number setting matters for this mode (the menus hide the others). */
    public boolean applies(String name) {
        return switch (name) {
            case "hearts", "hitHearts" -> !highscore();
            case "hitPoints" -> highscore();
            default -> true;
        };
    }

    public Object value(String name) {
        for (RecordComponent c : IceSettings.class.getRecordComponents()) {
            if (!c.getName().equals(name)) continue;
            try { return c.getAccessor().invoke(this); }
            catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
        }
        throw new IllegalArgumentException("no ice-ball setting " + name);
    }

    /** A copy with one component replaced; unknown names and values of the wrong type throw IllegalArgumentException. */
    public IceSettings with(String name, Object newValue) {
        RecordComponent[] components = IceSettings.class.getRecordComponents();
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
            if (types[i] == Play.class) {
                if (v instanceof String s) v = Play.of(s);
                if (!(v instanceof Play)) throw new IllegalArgumentException(name + " needs elimination or highscore, got " + newValue);
                values[i] = v;
                continue;
            }
            if (types[i] == double.class && v instanceof Number n) v = n.doubleValue();
            if (types[i] == int.class && v instanceof Number n && !(v instanceof Integer) && n.doubleValue() == Math.rint(n.doubleValue())) v = n.intValue();
            Class<?> boxed = types[i] == double.class ? Double.class : Integer.class;
            if (v == null || !boxed.isInstance(v)) throw new IllegalArgumentException(name + " needs " + boxed.getSimpleName() + ", got " + newValue);
            // one team is no team play: a step up from 0 means 2 teams, a step down from 2 means everyone for themselves
            if (name.equals("teams") && (Integer) v == 1) v = teams >= 2 ? 0 : 2;
            values[i] = v;
        }
        if (!found) throw new IllegalArgumentException("no ice-ball setting " + name);
        try {
            Constructor<IceSettings> constructor = IceSettings.class.getDeclaredConstructor(types);
            return constructor.newInstance(values);
        } catch (java.lang.reflect.InvocationTargetException failed) {
            throw failed.getCause() instanceof RuntimeException r ? r : new IllegalArgumentException(failed.getCause());
        } catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
    }

    /** The NUMBER component names in declaration order (the number rows of the arena menu); {@code mode} is not one. */
    public static List<String> names() {
        List<String> out = new ArrayList<>();
        for (RecordComponent c : IceSettings.class.getRecordComponents()) if (c.getType() != Play.class) out.add(c.getName());
        return out;
    }

    public static Class<?> type(String name) {
        for (RecordComponent c : IceSettings.class.getRecordComponents()) if (c.getName().equals(name)) return c.getType();
        throw new IllegalArgumentException("no ice-ball setting " + name);
    }

    /** min, max, step of a setting (menus). */
    public static double[] range(String name) {
        return switch (name) {
            case "hearts" -> new double[]{1, 10, 1};
            case "hitHearts" -> new double[]{0.5, 10, 0.5};
            case "hitPoints" -> new double[]{1, 100, 1};
            case "projectiles", "refillAmount" -> new double[]{1, 64, 1};
            case "refillSeconds" -> new double[]{1, 600, 1};
            case "autoRefillSeconds" -> new double[]{0, 600, 1};
            case "roundSeconds" -> new double[]{30, 3600, 10};
            case "countdownSeconds" -> new double[]{3, 60, 1};
            case "minPlayers", "maxPlayers", "statsMinPlayers" -> new double[]{2, MAX_PLAYERS, 1};
            case "teams" -> new double[]{0, MAX_TEAMS, 1};
            default -> throw new IllegalArgumentException("no ice-ball setting " + name);
        };
    }
}
