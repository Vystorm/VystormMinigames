package at.esoren.vystormminigames.iceball;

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
 * The ice-ball highscores on disk, {@code <dir>/iceball/highscores/<arena>.yml}, written atomically a few seconds after
 * a change (as the spleef statistics). A file with an error is never overwritten: it is set aside and its arena keeps
 * no highscores until it is fixed and read again. A deleted arena's file moves to {@code deleted/<arena>/}.
 */
public final class IceScoreStore {
    private final Path folder;
    private final Consumer<String> log;
    private final CourseStore.Writer writer;
    private final Set<String> dirty = ConcurrentHashMap.newKeySet();
    private final Set<String> failing = ConcurrentHashMap.newKeySet();
    private final Set<String> broken = ConcurrentHashMap.newKeySet();

    public IceScoreStore(Path dir, Consumer<String> log, CourseStore.Writer writer) {
        this.folder = dir.resolve("iceball").resolve("highscores");
        this.log = log == null ? line -> {} : log;
        this.writer = writer;
    }

    public synchronized void loadInto(IceHighscores scores) {
        scores.replaceAll(readAll());
        scores.onChange(dirty::add);
    }

    /** Writes what is not saved yet, then reads every file again. */
    public synchronized void reload(IceHighscores scores) {
        flush(scores);
        if (!dirty.isEmpty()) return;
        scores.replaceAll(readAll());
    }

    /** Moves an arena's file aside (arena deleted or a new arena with an old id) and empties its lists. */
    public synchronized void archive(String arena, IceHighscores scores) throws IOException {
        flush(scores);
        if (dirty.contains(arena)) throw new IOException("Highscores are pending for " + arena);
        Path file = folder.resolve(arena + ".yml");
        if (Files.exists(file)) {
            Path history = Files.createDirectories(folder.resolve("deleted").resolve(arena));
            Files.move(file, history.resolve(System.currentTimeMillis() + "-" + UUID.randomUUID() + ".yml"));
        }
        scores.reset(arena);
        dirty.remove(arena);
        broken.remove(arena);
        failing.remove(arena);
    }

    private Map<String, List<IceHighscores.Line>> readAll() {
        Map<String, List<IceHighscores.Line>> out = new TreeMap<>();
        broken.clear();
        if (!Files.isDirectory(folder)) return out;
        List<Path> files;
        try (Stream<Path> list = Files.list(folder)) { files = list.filter(p -> p.getFileName().toString().endsWith(".yml")).sorted().toList(); }
        catch (IOException failure) { log.accept("Cannot list ice-ball highscores: " + failure.getMessage()); return out; }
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
                List<IceHighscores.Line> lines = new ArrayList<>();
                for (Map<?, ?> m : YamlConfiguration.loadConfiguration(file.toFile()).getMapList("players"))
                    lines.add(new IceHighscores.Line(UUID.fromString(String.valueOf(m.get("player"))), m.get("name") == null ? "" : String.valueOf(m.get("name")),
                            number(m.get("best")), along(m.get("best-at")), number(m.get("week-best")), along(m.get("week-best-at")), number(m.get("week"))));
                out.put(id, lines);
            } catch (RuntimeException invalid) { broken.add(id); log.accept("iceball/highscores/" + name + " could not be read (" + invalid.getMessage() + "); it stays as it is."); }
        }
        return out;
    }

    private static int number(Object o) { return o instanceof Number n ? n.intValue() : 0; }

    private static long along(Object o) { return o instanceof Number n ? n.longValue() : 0; }

    /** Writes every changed arena; returns how many files were written. */
    public synchronized int flush(IceHighscores scores) {
        int written = 0;
        for (String id : new HashSet<>(dirty)) {
            dirty.remove(id);
            if (broken.contains(id)) continue;
            YamlConfiguration y = new YamlConfiguration();
            y.set("arena", id);
            List<Map<String, Object>> players = new ArrayList<>();
            for (IceHighscores.Line l : scores.lines(id)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("player", l.player().toString());
                m.put("name", l.name());
                m.put("best", l.best());
                m.put("best-at", l.bestAt());
                m.put("week", l.week());
                m.put("week-best", l.weekBest());
                m.put("week-best-at", l.weekBestAt());
                players.add(m);
            }
            y.set("players", players);
            try {
                Files.createDirectories(folder);
                writer.write(folder.resolve(id + ".yml"), y);
                if (failing.remove(id)) log.accept("Saving iceball/highscores/" + id + ".yml recovered.");
                written++;
            } catch (IOException failure) {
                dirty.add(id);
                if (failing.add(id)) log.accept("Cannot save iceball/highscores/" + id + ".yml: " + failure.getMessage());
            }
        }
        return written;
    }
}
