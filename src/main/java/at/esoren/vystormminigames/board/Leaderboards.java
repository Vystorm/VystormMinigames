package at.esoren.vystormminigames.board;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Best time per player per course. Lower is better; ties: the earlier achieved time ranks first. Each course keeps the
 * list of its current layout version; a new layout moves the current list to "previous". Thread-safe (synchronized),
 * so placeholders and the Boards provider may read it from other threads.
 */
public class Leaderboards {
    /**
     * One player's best time on a course, with the split times of that run: checkpoint gate index to the time since the
     * start in milliseconds (penalties included). Empty for times stored before splits existed.
     */
    public record Entry(UUID player, String name, long millis, long achievedAt, Map<Integer, Long> splits) {
        public Entry {
            splits = splits == null ? Map.of() : Map.copyOf(splits);
        }

        public Entry(UUID player, String name, long millis, long achievedAt) { this(player, name, millis, achievedAt, Map.of()); }
    }

    static final Comparator<Entry> ORDER = Comparator.comparingLong(Entry::millis).thenComparingLong(Entry::achievedAt).thenComparing(e -> e.player().toString());

    /** The lists of one course. */
    static final class Board {
        int layoutVersion;
        final Map<UUID, Entry> current = new HashMap<>();
        List<Entry> previous = List.of();
        final Map<Integer, Archive> archives = new java.util.TreeMap<>();
        int previousLayout;
        List<Entry> sorted;

        Board(int layoutVersion) { this.layoutVersion = layoutVersion; }

        List<Entry> sorted() {
            if (sorted == null) { List<Entry> list = new ArrayList<>(current.values()); list.sort(ORDER); sorted = List.copyOf(list); }
            return sorted;
        }
    }

    final Map<String, Board> boards = new HashMap<>();

    /**
     * Records a finished run and returns the player's rank (1 = best) after it. A worse time than the player's best
     * changes nothing. A run of another layout version than the board's starts a new layout first if it is newer and is
     * ignored (rank 0) if it is older.
     */
    public synchronized int submit(String courseId, int layoutVersion, UUID player, String name, long millis, long achievedAtEpochMillis) {
        return submit(courseId, layoutVersion, player, name, millis, achievedAtEpochMillis, Map.of());
    }

    /** As above, with the run's split times (kept only when this run becomes the player's best). */
    public synchronized int submit(String courseId, int layoutVersion, UUID player, String name, long millis, long achievedAtEpochMillis, Map<Integer, Long> splits) {
        Board board = boards.computeIfAbsent(courseId, id -> new Board(layoutVersion));
        if (layoutVersion > board.layoutVersion) newLayout(courseId, layoutVersion);
        else if (layoutVersion < board.layoutVersion) return 0;
        Entry old = board.current.get(player);
        Entry candidate = new Entry(player, name, millis, achievedAtEpochMillis, splits);
        if (old == null || millis < old.millis()) {
            board.current.put(player, candidate);
            board.sorted = null;
            changed(courseId);
        } else if (name != null && !name.equals(old.name())) {
            board.current.put(player, new Entry(player, name, old.millis(), old.achievedAt(), old.splits()));
            board.sorted = null;
            changed(courseId);
        }
        return rank(courseId, player);
    }

    private volatile java.util.function.Consumer<String> listener = id -> {};

    /** Called (inside the lock, keep it short) after every change of a course's lists; the store marks it dirty. */
    public void onChange(java.util.function.Consumer<String> l) { listener = l == null ? id -> {} : l; }

    private void changed(String courseId) { listener.accept(courseId); }

    /** What the store saves of one course. */
    public record Archive(int layout, long archivedAt, List<Entry> entries) {}
    public record Snapshot(String courseId, int layoutVersion, List<Entry> current, int previousLayout, List<Entry> previous, List<Archive> archives) {
        public Snapshot(String courseId, int layoutVersion, List<Entry> current, int previousLayout, List<Entry> previous) {
            this(courseId, layoutVersion, current, previousLayout, previous, List.of());
        }
    }

    public synchronized List<Archive> archives(String courseId) {
        Board board = boards.get(courseId);
        return board == null ? List.of() : List.copyOf(board.archives.values());
    }

    public synchronized Optional<Snapshot> snapshot(String courseId) {
        Board board = boards.get(courseId);
        return board == null ? Optional.empty() : Optional.of(new Snapshot(courseId, board.layoutVersion, board.sorted(), board.previousLayout, board.previous, List.copyOf(board.archives.values())));
    }

    /** Puts a stored course back (no change event). */
    public synchronized void load(Snapshot s) {
        Board board = new Board(s.layoutVersion());
        for (Entry e : s.current()) {
            Entry old = board.current.get(e.player());
            if (old == null || ORDER.compare(e, old) < 0) board.current.put(e.player(), e);
        }
        List<Entry> previous = new ArrayList<>(s.previous());
        previous.sort(ORDER);
        board.previous = List.copyOf(previous);
        board.previousLayout = s.previousLayout();
        for (Archive archive : s.archives()) board.archives.put(archive.layout(), archive);
        if (!board.previous.isEmpty()) board.archives.putIfAbsent(board.previousLayout, new Archive(board.previousLayout, 0, board.previous));
        boards.put(s.courseId(), board);
    }

    /** Replaces every list with the stored ones in one step (start and reload; no change event). */
    public synchronized void replaceAll(List<Snapshot> stored) {
        boards.clear();
        for (Snapshot s : stored) load(s);
    }

    public synchronized List<Entry> top(String courseId, int n) {
        Board board = boards.get(courseId);
        if (board == null || n <= 0) return List.of();
        List<Entry> sorted = board.sorted();
        return sorted.subList(0, Math.min(n, sorted.size()));
    }

    public synchronized Optional<Entry> best(String courseId, UUID player) {
        Board board = boards.get(courseId);
        return board == null ? Optional.empty() : Optional.ofNullable(board.current.get(player));
    }

    /** The split times of the player's best run on this layout version; empty when there is none (or another layout). */
    public synchronized Map<Integer, Long> bestSplits(String courseId, int layoutVersion, UUID player) {
        Board board = boards.get(courseId);
        if (board == null || board.layoutVersion != layoutVersion) return Map.of();
        Entry entry = board.current.get(player);
        return entry == null ? Map.of() : entry.splits();
    }

    /** 1-based rank of the player, 0 when the player has no time. */
    public synchronized int rank(String courseId, UUID player) {
        Board board = boards.get(courseId);
        if (board == null || !board.current.containsKey(player)) return 0;
        return board.sorted().indexOf(board.current.get(player)) + 1;
    }

    public synchronized int size(String courseId) {
        Board board = boards.get(courseId);
        return board == null ? 0 : board.current.size();
    }

    /** The layout version the current list belongs to (0 for an unknown course). */
    public synchronized int layoutVersion(String courseId) {
        Board board = boards.get(courseId);
        return board == null ? 0 : board.layoutVersion;
    }

    /** Starts an empty list for a new layout; the old list is kept as "previous". */
    public synchronized void newLayout(String courseId, int layoutVersion) {
        Board board = boards.computeIfAbsent(courseId, id -> new Board(layoutVersion));
        if (board.layoutVersion == layoutVersion && board.current.isEmpty()) return;
        if (!board.current.isEmpty()) { board.previous = board.sorted(); board.previousLayout = board.layoutVersion;
            board.archives.put(board.previousLayout, new Archive(board.previousLayout, System.currentTimeMillis(), board.previous));
        }
        board.current.clear();
        board.sorted = null;
        board.layoutVersion = layoutVersion;
        changed(courseId);
    }

    /** The list of the layout before the current one. */
    public synchronized List<Entry> previous(String courseId) {
        Board board = boards.get(courseId);
        return board == null ? List.of() : board.previous;
    }

    /** Empties the current list (admin's "reset leaderboard"); the previous list stays. */
    public synchronized void reset(String courseId) {
        Board board = boards.get(courseId);
        if (board == null || board.current.isEmpty()) return;
        board.current.clear();
        board.sorted = null;
        changed(courseId);
    }

    /** Removes one player's time from the current list (admin, e.g. a cheated run); false when there was none. */
    public synchronized boolean removePlayer(String courseId, UUID player) {
        Board board = boards.get(courseId);
        if (board == null || board.current.remove(player) == null) return false;
        board.sorted = null;
        changed(courseId);
        return true;
    }

    /** Forgets a deleted course. */
    public synchronized void remove(String courseId) { boards.remove(courseId); }

    public synchronized List<String> courses() { return new ArrayList<>(boards.keySet()); }
}
