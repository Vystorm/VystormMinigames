package at.esoren.vystormminigames.spleef;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Wins and rounds per player and arena. Only rounds that count are recorded (not a test round, not void, at least the
 * arena's {@code statsMinPlayers} players; the engine decides): every player of the round gets a round, the winner a
 * win, a draw no win. The top list is ordered by wins, then by the earlier last win (who got there first ranks
 * first), then by name. Synchronized: Boards and placeholders read it from other threads.
 */
public final class SpleefStats {
    /** One player's line: the name at the last round, wins, rounds, when the last win was (epoch millis, 0 = none). */
    public record Line(UUID player, String name, int wins, int rounds, long lastWinAt) {
        public Line { name = name == null ? "" : name; }
    }

    static final Comparator<Line> ORDER = Comparator.comparingInt(Line::wins).reversed()
            .thenComparingLong(l -> l.lastWinAt() == 0 ? Long.MAX_VALUE : l.lastWinAt())
            .thenComparing(Line::name);

    private final Map<String, Map<UUID, Line>> arenas = new TreeMap<>();
    private Consumer<String> changed = id -> {};

    public synchronized void onChange(Consumer<String> listener) { changed = listener == null ? id -> {} : listener; }

    /** Records a round that counts: a round for everyone in it, a win for the winner (none for a draw). */
    public void record(String arena, List<UUID> roster, SpleefRounds.Outcome outcome, Function<UUID, String> names, long nowEpochMillis) {
        synchronized (this) {
            Map<UUID, Line> lines = arenas.computeIfAbsent(arena, id -> new HashMap<>());
            // one winner in spleef; a winning team in ice-ball team rounds (every member gets the win)
            java.util.Set<UUID> winners = outcome.kind() == SpleefRounds.Kind.WINNER ? java.util.Set.copyOf(outcome.winners()) : java.util.Set.of();
            for (UUID p : roster) {
                Line old = lines.get(p);
                int wins = old == null ? 0 : old.wins(), rounds = old == null ? 0 : old.rounds();
                long last = old == null ? 0 : old.lastWinAt();
                boolean won = winners.contains(p);
                lines.put(p, new Line(p, names.apply(p), wins + (won ? 1 : 0), rounds + 1, won ? nowEpochMillis : last));
            }
        }
        changed.accept(arena);
    }

    public synchronized List<Line> top(String arena, int n) {
        Map<UUID, Line> lines = arenas.get(arena);
        if (lines == null || n <= 0) return List.of();
        List<Line> sorted = new ArrayList<>(lines.values());
        sorted.removeIf(l -> l.wins() == 0);
        sorted.sort(ORDER);
        return List.copyOf(sorted.subList(0, Math.min(n, sorted.size())));
    }

    public synchronized Optional<Line> of(String arena, UUID player) {
        Map<UUID, Line> lines = arenas.get(arena);
        return lines == null ? Optional.empty() : Optional.ofNullable(lines.get(player));
    }

    /** 1-based rank by wins, 0 without a win. */
    public synchronized int rank(String arena, UUID player) {
        List<Line> all = top(arena, Integer.MAX_VALUE);
        for (int i = 0; i < all.size(); i++) if (all.get(i).player().equals(player)) return i + 1;
        return 0;
    }

    public void reset(String arena) {
        synchronized (this) { arenas.remove(arena); }
        changed.accept(arena);
    }

    /** Every line of an arena (for the file). */
    public synchronized List<Line> lines(String arena) {
        Map<UUID, Line> lines = arenas.get(arena);
        if (lines == null) return List.of();
        List<Line> out = new ArrayList<>(lines.values());
        out.sort(ORDER.thenComparing(l -> l.player().toString()));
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
