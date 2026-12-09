package at.esoren.vystormminigames.iceball;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * The best scores of highscore ice-ball rounds per arena and player: the best of all time and the best of the current
 * week (ISO week in the server's time zone; a new week starts with an empty week list, the all-time list stays). Only
 * rounds that count are recorded (the engine decides: not a test round, enough players), and only scores above 0.
 * Lists are ordered by score, then by who reached it first, then by name. Synchronized: Boards and placeholders read
 * it from other threads.
 */
public final class IceHighscores {
    /**
     * One player's line: the name at the last recorded round, the best score and when it was reached (epoch millis),
     * the best score of week {@code week} ({@code yyyyww}) and when.
     */
    public record Line(UUID player, String name, int best, long bestAt, int weekBest, long weekBestAt, int week) {
        public Line { name = name == null ? "" : name; }
    }

    /** What one round meant for a player: the score, the best before it (0 = none), whether it is a new best. */
    public record Result(int score, int previousBest, boolean newBest) {}

    /** One row of a list. */
    public record Entry(UUID player, String name, int score, long at) {}

    static final Comparator<Entry> ORDER = Comparator.comparingInt(Entry::score).reversed()
            .thenComparingLong(Entry::at).thenComparing(Entry::name);

    private final LongSupplier clock;
    private final ZoneId zone;
    private final Map<String, Map<UUID, Line>> arenas = new TreeMap<>();
    private Consumer<String> changed = id -> {};

    public IceHighscores() { this(System::currentTimeMillis, ZoneId.systemDefault()); }

    public IceHighscores(LongSupplier epochMillis, ZoneId zone) {
        this.clock = epochMillis;
        this.zone = zone;
    }

    public synchronized void onChange(Consumer<String> listener) { changed = listener == null ? id -> {} : listener; }

    /** The ISO week of a moment as {@code yyyyww} (week-based year). */
    public static int week(long epochMillis, ZoneId zone) {
        ZonedDateTime at = Instant.ofEpochMilli(epochMillis).atZone(zone);
        return at.get(IsoFields.WEEK_BASED_YEAR) * 100 + at.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
    }

    public int currentWeek() { return week(clock.getAsLong(), zone); }

    /** Records the scores of a round that counts; returns what it meant for each player (scores of 0 are not kept). */
    public Map<UUID, Result> record(String arena, Map<UUID, Integer> scores, Function<UUID, String> names) {
        Map<UUID, Result> out = new LinkedHashMap<>();
        boolean any = false;
        synchronized (this) {
            long now = clock.getAsLong();
            int week = week(now, zone);
            Map<UUID, Line> lines = arenas.computeIfAbsent(arena, id -> new HashMap<>());
            for (Map.Entry<UUID, Integer> e : scores.entrySet()) {
                UUID p = e.getKey();
                int score = Math.max(0, e.getValue());
                Line old = lines.get(p);
                int before = old == null ? 0 : old.best();
                out.put(p, new Result(score, before, score > before));
                if (score <= 0) continue;
                boolean best = score > before;
                int weekBefore = old == null || old.week() != week ? 0 : old.weekBest();
                boolean weekBest = score > weekBefore;
                lines.put(p, new Line(p, names.apply(p),
                        best ? score : before, best ? now : old.bestAt(),
                        weekBest ? score : weekBefore, weekBest ? now : old.weekBestAt(), week));
                any = true;
            }
        }
        if (any) changed.accept(arena);
        return out;
    }

    /** The best {@code n} of all time ({@code week} false) or of the current week. */
    public synchronized List<Entry> top(String arena, int n, boolean week) {
        Map<UUID, Line> lines = arenas.get(arena);
        if (lines == null || n <= 0) return List.of();
        int current = week ? currentWeek() : 0;
        List<Entry> all = new ArrayList<>();
        for (Line l : lines.values()) {
            if (!week && l.best() > 0) all.add(new Entry(l.player(), l.name(), l.best(), l.bestAt()));
            if (week && l.week() == current && l.weekBest() > 0) all.add(new Entry(l.player(), l.name(), l.weekBest(), l.weekBestAt()));
        }
        all.sort(ORDER);
        return List.copyOf(all.subList(0, Math.min(n, all.size())));
    }

    /** The player's best of all time or of this week (0 = none). */
    public synchronized int best(String arena, UUID player, boolean week) {
        Map<UUID, Line> lines = arenas.get(arena);
        Line l = lines == null ? null : lines.get(player);
        if (l == null) return 0;
        return week ? (l.week() == currentWeek() ? l.weekBest() : 0) : l.best();
    }

    /** 1-based rank in a list, 0 when not in it. */
    public synchronized int rank(String arena, UUID player, boolean week) {
        List<Entry> all = top(arena, Integer.MAX_VALUE, week);
        for (int i = 0; i < all.size(); i++) if (all.get(i).player().equals(player)) return i + 1;
        return 0;
    }

    public synchronized Optional<Line> of(String arena, UUID player) {
        Map<UUID, Line> lines = arenas.get(arena);
        return lines == null ? Optional.empty() : Optional.ofNullable(lines.get(player));
    }

    public void reset(String arena) {
        boolean had;
        synchronized (this) { had = arenas.remove(arena) != null; }
        if (had) changed.accept(arena);
    }

    /** Every line of an arena (for the file), best first. */
    public synchronized List<Line> lines(String arena) {
        Map<UUID, Line> lines = arenas.get(arena);
        if (lines == null) return List.of();
        List<Line> out = new ArrayList<>(lines.values());
        out.sort(Comparator.comparingInt(Line::best).reversed().thenComparingLong(Line::bestAt).thenComparing(l -> l.player().toString()));
        return out;
    }

    /** Replaces every arena's lines (load and reload). */
    public synchronized void replaceAll(Map<String, List<Line>> stored) {
        arenas.clear();
        stored.forEach((arena, lines) -> {
            Map<UUID, Line> map = new HashMap<>();
            for (Line l : lines) map.put(l.player(), l);
            arenas.put(arena, map);
        });
    }

    public synchronized List<String> arenas() { return new ArrayList<>(arenas.keySet()); }
}
