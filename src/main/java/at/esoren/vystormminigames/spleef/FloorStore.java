package at.esoren.vystormminigames.spleef;

import at.esoren.vystormminigames.storage.YamlCheck;
import at.esoren.vystormminigames.course.CourseStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The saved floors of the arenas, {@code <dir>/spleef/floors/<id>.yml} (layer boxes, palette, cells as base64), and
 * the round markers {@code <id>.round}: a marker is written when a round starts and removed when its floor is whole
 * again, so a floor a crash left broken is restored at the next start. A floor file with an error is never
 * overwritten (it is not loaded; a copy is kept, as the course files do). Server thread.
 */
public final class FloorStore {
    private final Path folder;
    private final Consumer<String> log;
    private final CourseStore.Writer writer;

    public FloorStore(Path dir, Consumer<String> log, CourseStore.Writer writer) {
        this.folder = dir.resolve("spleef").resolve("floors");
        this.log = log == null ? line -> {} : log;
        this.writer = writer;
    }

    Path file(String id) { return folder.resolve(id + ".yml"); }
    Path marker(String id) { return folder.resolve(id + ".round"); }

    public void save(String id, FloorTemplate t) throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.set("arena", id);
        y.set("materials", new ArrayList<>(new java.util.TreeSet<>(t.materials())));
        y.set("palette", t.palette());
        List<Map<String, Object>> layers = new ArrayList<>();
        for (int i = 0; i < t.layers().size(); i++) {
            FloorTemplate.Box b = t.layers().get(i);
            layers.add(Map.of("min", List.of(b.minX(), b.minY(), b.minZ()), "max", List.of(b.maxX(), b.maxY(), b.maxZ()),
                    "cells", Base64.getEncoder().encodeToString(t.cells(i))));
        }
        y.set("layers", layers);
        Files.createDirectories(folder);
        writer.write(file(id), y);
    }

    /** The floor of an arena; empty when none was saved or the file cannot be read (logged, never overwritten). */
    public Optional<FloorTemplate> load(String id) {
        Path file = file(id);
        if (!Files.isRegularFile(file)) return Optional.empty();
        String problem = YamlCheck.problem(file.toFile());
        if (problem != null) {
            try { YamlCheck.setAside(file.toFile(), problem, log); } catch (IOException failure) { log.accept(file.getFileName() + " has a YAML error (" + problem + ")"); }
            return Optional.empty();
        }
        try {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(file.toFile());
            List<FloorTemplate.Box> boxes = new ArrayList<>();
            List<byte[]> cells = new ArrayList<>();
            for (Map<?, ?> m : y.getMapList("layers")) {
                List<?> min = (List<?>) m.get("min"), max = (List<?>) m.get("max");
                boxes.add(new FloorTemplate.Box(n(min.get(0)), n(min.get(1)), n(min.get(2)), n(max.get(0)), n(max.get(1)), n(max.get(2))));
                cells.add(Base64.getDecoder().decode(String.valueOf(m.get("cells"))));
            }
            return Optional.of(new FloorTemplate(boxes, y.getStringList("palette"), cells, new HashSet<>(y.getStringList("materials"))));
        } catch (RuntimeException invalid) {
            log.accept("spleef/floors/" + id + ".yml could not be read (" + invalid.getMessage() + "); the arena has no floor until it is saved again.");
            return Optional.empty();
        }
    }

    /** Moves the floor of a deleted arena to {@code deleted/}. */
    public void delete(String id) {
        try {
            Path file = file(id);
            if (Files.exists(file)) {
                Path deleted = Files.createDirectories(folder.resolve("deleted"));
                Path target = deleted.resolve(id + ".yml");
                for (int n = 2; Files.exists(target); n++) target = deleted.resolve(id + ".yml." + n);
                Files.move(file, target, StandardCopyOption.ATOMIC_MOVE);
            }
            Files.deleteIfExists(marker(id));
        } catch (IOException failure) { log.accept("The floor of " + id + " could not be moved aside: " + failure.getMessage()); }
    }

    /** Writes or removes the round marker of an arena. */
    public void marker(String id, boolean round) {
        try {
            if (round) {
                Files.createDirectories(folder);
                Files.writeString(marker(id), "A round of " + id + " is running; the floor is restored at the next start if this file is still here.\n");
            } else Files.deleteIfExists(marker(id));
        } catch (IOException failure) { log.accept("The round marker of " + id + " could not be " + (round ? "written" : "removed") + ": " + failure.getMessage()); }
    }

    public boolean marked(String id) { return Files.exists(marker(id)); }

    private static int n(Object o) { return o instanceof Number num ? num.intValue() : Integer.parseInt(String.valueOf(o)); }
}
