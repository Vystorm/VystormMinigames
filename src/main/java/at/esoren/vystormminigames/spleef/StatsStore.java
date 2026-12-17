package at.esoren.vystormminigames.spleef;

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
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The spleef statistics on disk, {@code <dir>/spleef/stats/<arena>.yml}, written atomically a few seconds after a
 * change (as the leaderboards). A file with an error is never overwritten: it is set aside and its arena keeps no
 * statistics until it is fixed and read again.
 */
public final class StatsStore {
    private final Path folder;
    private final Consumer<String> log;
    private final CourseStore.Writer writer;
    private final Set<String> dirty = ConcurrentHashMap.newKeySet();
    private final Set<String> failing = ConcurrentHashMap.newKeySet();
    private final Set<String> broken = ConcurrentHashMap.newKeySet();

    public StatsStore(Path dir, Consumer<String> log, CourseStore.Writer writer) {
        this.folder = dir.resolve("spleef").resolve("stats");
        this.log = log == null ? line -> {} : log;
        this.writer = writer;
    }

    public synchronized void loadInto(SpleefStats stats) {
        stats.replaceAll(readAll());
        stats.onChange(dirty::add);
    }

    /** Writes what is not saved yet, then reads every file again. */
    public synchronized void reload(SpleefStats stats) {
        flush(stats);
        if (!dirty.isEmpty()) return;
        stats.replaceAll(readAll());
    }

    public synchronized void archive(String arena, SpleefStats stats) throws IOException {
        flush(stats);
        if (dirty.contains(arena)) throw new IOException("Statistics are pending for " + arena);
        Path file = folder.resolve(arena + ".yml");
        if (Files.exists(file)) {
            Path history = Files.createDirectories(folder.resolve("deleted").resolve(arena));
            Files.move(file, history.resolve(System.currentTimeMillis() + "-" + UUID.randomUUID() + ".yml"));
        }
        stats.reset(arena);
        dirty.remove(arena);
        broken.remove(arena);
        failing.remove(arena);
    }

    /** Import only into an empty arena. Older copies stay available in deleted/<arena>. */
    public synchronized boolean importLatest(String arena, SpleefStats stats) throws IOException {
        Path history = folder.resolve("deleted").resolve(arena);
        if (!stats.lines(arena).isEmpty() || !Files.isDirectory(history) || broken.contains(arena)) return false;
        Path latest;
        try (var files = Files.list(history)) {
            latest = files.filter(p -> p.toString().endsWith(".yml")).max(Path::compareTo).orElse(null);
        }
        if (latest == null || YamlCheck.problem(latest.toFile()) != null) return false;
        flush(stats);
        if (!dirty.isEmpty()) return false;
        writer.write(folder.resolve(arena + ".yml"), YamlConfiguration.loadConfiguration(latest.toFile()));
        stats.replaceAll(readAll());
        return !broken.contains(arena);
    }

    private Map<String, List<SpleefStats.Line>> readAll() {
        Map<String, List<SpleefStats.Line>> out = new TreeMap<>();
        broken.clear();
        if (!Files.isDirectory(folder)) return out;
        List<Path> files;
        try (Stream<Path> list = Files.list(folder)) { files = list.filter(p -> p.getFileName().toString().endsWith(".yml")).sorted().toList(); }
        catch (IOException failure) { log.accept("Cannot list spleef statistics: " + failure.getMessage()); return out; }
        for (Path file : files) {
            String name = file.getFileName().toString(), id = name.substring(0, name.length() - 4);
            String problem = YamlCheck.problem(file.toFile());
            if (problem != null) {
                broken.add(id);
                try { YamlCheck.setAside(file.toFile(), problem, log); }
                catch (IOException failure) { log.accept(name + " has a YAML error (" + problem + ") and could not be copied aside: " + failure.getMessage()); }
                continue;
            }
            try {
                List<SpleefStats.Line> lines = new ArrayList<>();
                for (Map<?, ?> m : YamlConfiguration.loadConfiguration(file.toFile()).getMapList("players"))
                    lines.add(new SpleefStats.Line(UUID.fromString(String.valueOf(m.get("player"))), m.get("name") == null ? "" : String.valueOf(m.get("name")),
                            ((Number) m.get("wins")).intValue(), ((Number) m.get("rounds")).intValue(), m.get("last-win") instanceof Number n ? n.longValue() : 0));
                out.put(id, lines);
            } catch (RuntimeException invalid) { broken.add(id); log.accept("spleef/stats/" + name + " could not be read (" + invalid.getMessage() + "); it stays as it is."); }
        }
        return out;
    }

    /** Writes every changed arena; returns how many files were written. */
    public synchronized int flush(SpleefStats stats) {
        int written = 0;
        for (String id : new HashSet<>(dirty)) {
            dirty.remove(id);
            if (broken.contains(id)) continue;
            YamlConfiguration y = new YamlConfiguration();
            y.set("arena", id);
            List<Map<String, Object>> players = new ArrayList<>();
            for (SpleefStats.Line l : stats.lines(id)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("player", l.player().toString());
                m.put("name", l.name());
                m.put("wins", l.wins());
                m.put("rounds", l.rounds());
                m.put("last-win", l.lastWinAt());
                players.add(m);
            }
            y.set("players", players);
            try {
                Files.createDirectories(folder);
                writer.write(folder.resolve(id + ".yml"), y);
                if (failing.remove(id)) log.accept("Saving spleef/stats/" + id + ".yml recovered.");
                written++;
            } catch (IOException failure) {
                dirty.add(id);
                if (failing.add(id)) log.accept("Cannot save spleef/stats/" + id + ".yml: " + failure.getMessage());
            }
        }
        return written;
    }
}
