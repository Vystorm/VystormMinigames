package at.esoren.vystormminigames.session;

import at.esoren.vystormminigames.storage.YamlCheck;
import at.esoren.vystormminigames.course.CourseStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The saved player states of running runs: {@code <dir>/snapshots/<uuid>.yml}, written atomically before the player's
 * inventory is touched and deleted only after the player was restored and saved. Server thread.
 */
public final class SnapshotStore {
    /** A stored snapshot: its id (the marker in the player's data) and the state. */
    public record Snapshot(String id, PlayerState state) {}

    private final Path folder;
    private final CourseStore.Writer writer;

    public SnapshotStore(Path dir) { this(dir, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write); }

    public SnapshotStore(Path dir, CourseStore.Writer writer) {
        this.folder = dir.resolve("snapshots");
        this.writer = writer;
    }

    Path file(UUID player) { return folder.resolve(player + ".yml"); }

    public boolean exists(UUID player) { return Files.exists(file(player)); }

    public void write(UUID player, String snapshotId, PlayerState s) throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.set("id", snapshotId);
        y.set("player", player.toString());
        y.set("inventory", s.inventory());
        y.set("armour", s.armour());
        y.set("off-hand", List.of(s.offHand()));
        y.set("held-slot", s.heldSlot());
        y.set("cursor", List.of(s.cursor()));
        y.set("xp-level", s.xpLevel());
        y.set("xp-progress", (double) s.xpProgress());
        y.set("health", s.health());
        y.set("food", s.food());
        y.set("saturation", (double) s.saturation());
        y.set("exhaustion", (double) s.exhaustion());
        y.set("absorption", s.absorption());
        y.set("air", s.air());
        y.set("fire-ticks", s.fireTicks());
        y.set("freeze-ticks", s.freezeTicks());
        y.set("effects", s.effects());
        y.set("game-mode", s.gameMode());
        y.set("allow-flight", s.allowFlight());
        y.set("flying", s.flying());
        y.set("walk-speed", (double) s.walkSpeed());
        y.set("fly-speed", (double) s.flySpeed());
        y.set("location.world", s.world());
        y.set("location.x", s.x());
        y.set("location.y", s.y());
        y.set("location.z", s.z());
        y.set("location.yaw", (double) s.yaw());
        y.set("location.pitch", (double) s.pitch());
        Files.createDirectories(folder);
        writer.write(file(player), y);
    }

    /** The snapshot of a player; empty when there is none. A file that cannot be read throws (it is never deleted). */
    public Optional<Snapshot> read(UUID player) {
        Path file = file(player);
        if (!Files.isRegularFile(file)) return Optional.empty();
        String problem = YamlCheck.problem(file.toFile());
        if (problem != null) throw new UncheckedIOException(new IOException(file.getFileName() + " has a YAML error at " + problem));
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file.toFile());
        for (String section : List.of("inventory", "armour", "off-hand", "cursor")) {
            List<?> slots = y.getList(section);
            if (slots == null || ((section.equals("off-hand") || section.equals("cursor")) && slots.size() != 1))
                throw new UncheckedIOException(new IOException("Invalid snapshot section " + section));
            for (int i = 0; i < slots.size(); i++) if (!(slots.get(i) instanceof Map<?, ?>))
                throw new UncheckedIOException(new IOException("Invalid item at " + section + "[" + i + "]"));
        }
        PlayerState s = new PlayerState(maps(y.getMapList("inventory")), maps(y.getMapList("armour")), first(y.getMapList("off-hand")),
                y.getInt("held-slot"), first(y.getMapList("cursor")), y.getInt("xp-level"), (float) y.getDouble("xp-progress"),
                y.getDouble("health", 20), y.getInt("food", 20), (float) y.getDouble("saturation"), (float) y.getDouble("exhaustion"),
                y.getDouble("absorption"), y.getInt("air", 300), y.getInt("fire-ticks"), y.getInt("freeze-ticks"), maps(y.getMapList("effects")),
                y.getString("game-mode", "SURVIVAL"), y.getBoolean("allow-flight"), y.getBoolean("flying"), (float) y.getDouble("walk-speed", 0.2),
                (float) y.getDouble("fly-speed", 0.1), y.getString("location.world"), y.getDouble("location.x"), y.getDouble("location.y"),
                y.getDouble("location.z"), (float) y.getDouble("location.yaw"), (float) y.getDouble("location.pitch"));
        return Optional.of(new Snapshot(y.getString("id", ""), s));
    }

    public void delete(UUID player) {
        try { Files.deleteIfExists(file(player)); }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
    }

    /** Players with a snapshot on disk (for the start check of online players). */
    public List<UUID> players() {
        List<UUID> out = new ArrayList<>();
        if (!Files.isDirectory(folder)) return out;
        try (var list = Files.list(folder)) {
            list.forEach(p -> {
                String name = p.getFileName().toString();
                if (!name.endsWith(".yml")) return;
                try { out.add(UUID.fromString(name.substring(0, name.length() - 4))); } catch (IllegalArgumentException notOurs) { /* skip */ }
            });
        } catch (IOException failure) { throw new UncheckedIOException(failure); }
        return out;
    }

    private static Map<String, Object> first(List<Map<?, ?>> list) { return list.isEmpty() ? Map.of() : maps(list).get(0); }

    private static List<Map<String, Object>> maps(List<Map<?, ?>> raw) {
        List<Map<String, Object>> out = new ArrayList<>(raw.size());
        for (Map<?, ?> m : raw) {
            Map<String, Object> copy = new LinkedHashMap<>();
            m.forEach((k, v) -> copy.put(String.valueOf(k), v));
            out.add(copy);
        }
        return out;
    }
}
