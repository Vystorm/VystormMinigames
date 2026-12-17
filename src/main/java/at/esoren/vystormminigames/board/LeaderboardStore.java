package at.esoren.vystormminigames.board;

import at.esoren.vystormminigames.storage.YamlCheck;
import at.esoren.vystormminigames.course.CourseStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * One file per course: {@code <dir>/leaderboards/<id>.yml}. Changes only mark a course dirty; {@link #flush()} writes
 * the dirty ones atomically and is run off the server thread every 5 seconds (and once more on disable), so a burst of
 * finishes is one write. A file with a YAML error is not loaded, kept as it is with a copy {@code .broken-<n>}, and
 * never written over until a reload or a restart finds it valid. Any thread.
 */
public final class LeaderboardStore {
    /** Seconds between two writes of the same course. */
    public static final int DEBOUNCE_SECONDS = 5;

    private final Path folder;
    private final Consumer<String> log;
    private final CourseStore.Writer writer;
    private final Set<String> dirty = ConcurrentHashMap.newKeySet();
    private final Set<String> broken = ConcurrentHashMap.newKeySet();

    public LeaderboardStore(Path dir, Consumer<String> log) {
        this(dir, log, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
    }

    public LeaderboardStore(Path dir, Consumer<String> log, CourseStore.Writer writer) {
        this.folder = dir.resolve("leaderboards");
        this.log = log == null ? line -> {} : log;
        this.writer = writer;
    }

    /** Loads every file into the leaderboards and starts listening to their changes. */
    public void loadInto(Leaderboards boards) {
        boards.replaceAll(readAll());
        boards.onChange(dirty::add);
    }

    /**
     * {@code /games reload}: writes the times not saved yet (so no finished run is lost), then reads every file again
     * and replaces the lists in one step (readers on other threads never see them empty). A file with a YAML error is
     * set aside as at the start; its course has no list until the file is fixed and read again.
     */
    public void reload(Leaderboards boards) {
        flush(boards);
        boards.replaceAll(readAll());
    }

    private List<Leaderboards.Snapshot> readAll() {
        List<Leaderboards.Snapshot> out = new ArrayList<>();
        broken.clear();
        if (Files.isDirectory(folder)) {
            List<Path> files;
            try (Stream<Path> list = Files.list(folder)) { files = list.filter(p -> p.getFileName().toString().endsWith(".yml")).sorted().toList(); }
            catch (IOException failure) { log.accept("Cannot list leaderboards: " + failure.getMessage()); files = List.of(); }
            for (Path file : files) {
                String name = file.getFileName().toString(), id = name.substring(0, name.length() - 4);
                String problem = YamlCheck.problem(file.toFile());
                if (problem != null) {
                    broken.add(id);
                    try { YamlCheck.setAside(file.toFile(), problem, log); }
                    catch (IOException failure) { log.accept(name + " has a YAML error (" + problem + ") and could not be copied aside: " + failure.getMessage()); }
                    continue;
                }
                try { out.add(read(YamlConfiguration.loadConfiguration(file.toFile()), id)); }
                catch (RuntimeException invalid) { broken.add(id); log.accept(name + " could not be read (" + invalid.getMessage() + "); it stays as it is."); }
            }
        }
        return out;
    }

    public boolean broken(String courseId) { return broken.contains(courseId); }

    public boolean pending() { return !dirty.isEmpty(); }

    /** Writes every changed course; returns how many files were written. */
    public int flush(Leaderboards boards) {
        int written = 0;
        for (String id : new HashSet<>(dirty)) {
            dirty.remove(id);
            if (broken.contains(id)) continue;
            var snapshot = boards.snapshot(id);
            if (snapshot.isEmpty()) continue;
            try {
                Files.createDirectories(folder);
                writer.write(folder.resolve(id + ".yml"), write(snapshot.get()));
                written++;
            } catch (IOException failure) {
                dirty.add(id);
                log.accept("Cannot save leaderboards/" + id + ".yml: " + failure.getMessage());
            }
        }
        return written;
    }

    static YamlConfiguration write(Leaderboards.Snapshot s) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("course", s.courseId());
        y.set("layout-version", s.layoutVersion());
        y.set("entries", entries(s.current()));
        y.set("previous-layout", s.previousLayout());
        y.set("previous", entries(s.previous()));
        for (var archive : s.archives()) {
            String prefix = "archives." + archive.layout();
            y.set(prefix + ".date", archive.archivedAt());
            y.set(prefix + ".entries", entries(archive.entries()));
        }
        return y;
    }

    static Leaderboards.Snapshot read(YamlConfiguration y, String id) {
        List<Leaderboards.Archive> archives = new ArrayList<>();
        var historical = y.getConfigurationSection("archives");
        if (historical != null) for (String layout : historical.getKeys(false)) {
            archives.add(new Leaderboards.Archive(Integer.parseInt(layout), historical.getLong(layout + ".date"),
                    readEntries(historical.getMapList(layout + ".entries"))));
        }
        return new Leaderboards.Snapshot(id, y.getInt("layout-version", 1), readEntries(y.getMapList("entries")),
                y.getInt("previous-layout", 0), readEntries(y.getMapList("previous")), archives);
    }

    private static List<Map<String, Object>> entries(List<Leaderboards.Entry> entries) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Leaderboards.Entry e : entries) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("player", e.player().toString());
            m.put("name", e.name());
            m.put("millis", e.millis());
            m.put("achieved-at", e.achievedAt());
            if (!e.splits().isEmpty()) {
                Map<String, Object> splits = new java.util.TreeMap<>();
                e.splits().forEach((gate, time) -> splits.put(String.valueOf(gate), time));
                m.put("splits", splits);
            }
            out.add(m);
        }
        return out;
    }

    private static Map<Integer, Long> splits(Object raw) {
        Map<Integer, Long> out = new java.util.HashMap<>();
        Map<?, ?> map = raw instanceof Map<?, ?> m ? m : raw instanceof org.bukkit.configuration.ConfigurationSection s ? s.getValues(false) : null;
        if (map != null) map.forEach((gate, time) -> {
            try { if (time instanceof Number n) out.put(Integer.parseInt(String.valueOf(gate)), n.longValue()); }
            catch (NumberFormatException ignored) { /* a hand-edited key that is not a gate number */ }
        });
        return out;
    }

    private static List<Leaderboards.Entry> readEntries(List<Map<?, ?>> maps) {
        List<Leaderboards.Entry> out = new ArrayList<>();
        for (Map<?, ?> m : maps) {
            out.add(new Leaderboards.Entry(UUID.fromString(String.valueOf(m.get("player"))), m.get("name") == null ? null : String.valueOf(m.get("name")),
                    ((Number) m.get("millis")).longValue(), m.get("achieved-at") instanceof Number n ? n.longValue() : 0, splits(m.get("splits"))));
        }
        return out;
    }
}
