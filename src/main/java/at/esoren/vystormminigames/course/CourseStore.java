package at.esoren.vystormminigames.course;

import at.esoren.vystormminigames.storage.YamlCheck;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * One YAML file per course: {@code <dir>/courses/<id>.yml}, written atomically through the injected {@link Writer}
 * (Core's {@code data().files()} on a server). A file with a YAML error is never overwritten: it is not loaded, a
 * copy {@code <id>.yml.broken-<n>} is kept, the log names it, and {@link #save} refuses that id until a reload
 * ({@code /games reload}) or a restart finds the file valid again. Deleting moves the file to {@code courses/deleted/}. Server thread.
 */
public final class CourseStore {
    /** Writes one YAML file atomically. */
    @FunctionalInterface
    public interface Writer { void write(Path file, YamlConfiguration yaml) throws IOException; }

    private final Path folder;
    private final Consumer<String> log;
    private final Writer writer;
    private final Set<String> broken = new HashSet<>();
    /** The layout fingerprint each file carried at the last load (older files have none). */
    private final Map<String, String> fingerprints = new java.util.HashMap<>();

    /** File key of the layout fingerprint saved with the course (0.2.0; files of 0.1.0 and early 0.2.0 builds have none). */
    public static final String FINGERPRINT = "layout-fingerprint";

    /** With Core's atomic file write of the default implementation. */
    public CourseStore(Path dir, Consumer<String> log) {
        this(dir, log, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
    }

    public CourseStore(Path dir, Consumer<String> log, Writer writer) {
        this.folder = dir.resolve("courses");
        this.log = log == null ? line -> {} : log;
        this.writer = writer;
    }

    public CourseStore drafts() { return new CourseStore(folder.resolveSibling("staged"), log, writer); }
    public Path folder() { return folder; }

    /** Whether the file of this id had a YAML error at the last load. */
    public boolean broken(String id) { return broken.contains(id); }

    /** Every valid course file, by id; broken files are set aside (see the class comment). */
    public Map<String, Course> loadAll() {
        Map<String, Course> out = new TreeMap<>();
        broken.clear();
        fingerprints.clear();
        if (!Files.isDirectory(folder)) return out;
        List<Path> files;
        try (Stream<Path> list = Files.list(folder)) { files = list.filter(p -> p.getFileName().toString().endsWith(".yml")).sorted().toList(); }
        catch (IOException failure) { log.accept("Cannot list " + folder.getFileName() + ": " + failure.getMessage()); return out; }
        for (Path file : files) {
            String name = file.getFileName().toString();
            String id = name.substring(0, name.length() - 4);
            String problem = YamlCheck.problem(file.toFile());
            if (problem != null) {
                broken.add(id);
                try { YamlCheck.setAside(file.toFile(), problem, log); }
                catch (IOException failure) { log.accept(name + " has a YAML error (" + problem + ") and could not be copied aside: " + failure.getMessage()); }
                continue;
            }
            try {
                YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file.toFile());
                Course course = read(yaml, id);
                out.put(course.id(), course);
                String stored = yaml.getString(FINGERPRINT);
                if (stored != null && !stored.isBlank()) fingerprints.put(course.id(), stored.trim());
            } catch (RuntimeException invalid) {
                broken.add(id);
                log.accept(name + " could not be read (" + invalid.getMessage() + "); it is not loaded and stays as it is.");
            }
        }
        return out;
    }

    /**
     * The layout fingerprint stored in the course's file at the last load; empty for files written before the value existed
     * (accepted as they are; the value is written at their next save).
     */
    public java.util.Optional<String> storedFingerprint(String id) { return java.util.Optional.ofNullable(fingerprints.get(id)); }

    /**
     * Whether the file of this course carries a fingerprint that is not the course's own: the layout was changed in the
     * file while nothing saved it (a hand edit, usually while the server was off).
     */
    public boolean fingerprintStale(Course course) {
        String stored = fingerprints.get(course.id());
        return stored != null && !stored.equals(fileFingerprint(course)) && !stored.equals(course.legacyFingerprint());
    }

    /** How many files had an error at the last load. */
    public int brokenCount() { return broken.size(); }

    /** Writes a console line through this store's log. */
    public void log(String line) { log.accept(line); }

    /** The file text of a course as {@link #save} writes it. */
    public static String text(Course course) { return write(course).saveToString(); }

    public void save(Course course) throws IOException {
        if (broken.contains(course.id())) throw new IOException(course.id() + ".yml has an error and is not overwritten; fix it and run /games reload");
        Files.createDirectories(folder);
        YamlConfiguration yaml = write(course);
        writer.write(folder.resolve(course.id() + ".yml"), yaml);
        String stored = yaml.getString(FINGERPRINT);
        if (stored != null) fingerprints.put(course.id(), stored);
    }

    /** Moves the file to {@code deleted/} (an earlier deleted copy is kept under a numbered name). */
    public void delete(String id) throws IOException {
        Path file = folder.resolve(id + ".yml");
        if (!Files.exists(file)) return;
        Path deleted = Files.createDirectories(folder.resolve("deleted"));
        Path target = deleted.resolve(id + ".yml");
        for (int n = 2; Files.exists(target); n++) target = deleted.resolve(id + ".yml." + n);
        Files.move(file, target, StandardCopyOption.ATOMIC_MOVE);
    }

    // ------------------------------------------------------------------ format

    static YamlConfiguration write(Course c) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("id", c.id());
        y.set("name", c.name());
        y.set("mode", c.mode().name());
        y.set("world", c.world());
        y.set("region.min", vec(c.regionMin()));
        y.set("region.max", vec(c.regionMax()));
        y.set("floor-y", c.floorY());
        if (c.mode() == Mode.ICEBALL) {
            y.set("iceball.mode", c.ice().mode().key());
            for (String name : IceSettings.names()) y.set("iceball." + kebab(name), c.ice().value(name));
            y.set("ice-spawns", spots(c.iceSpawns()));
            y.set("refills", spots(c.refills()));
        }
        if (c.mode() == Mode.SPLEEF) { y.set("floor-y-manual", c.manualFloor()); y.set("floor-stale", c.floorStale()); }
        y.set("state", c.state().name());
        y.set("layout-version", c.layoutVersion());
        List<Map<String, Object>> gates = new ArrayList<>();
        for (Gate g : c.gates()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", g.kind().name());
            m.put("shape", shape(g.shape()));
            m.put("respawn", vec(g.respawn()));
            m.put("yaw", (double) g.yaw());
            m.put("pitch", (double) g.pitch());
            if (!g.text().isEmpty()) m.put("text", g.text());
            if (!g.boost().none()) m.put("boost", Map.of("kind", g.boost().kind().name(), "strength", g.boost().strength()));
            gates.add(m);
        }
        y.set("gates", gates);
        c.exit().ifPresent(e -> {
            y.set("exit.pos", vec(e.feet()));
            y.set("exit.yaw", (double) e.yaw());
            y.set("exit.pitch", (double) e.pitch());
        });
        for (RecordComponent rc : Rules.class.getRecordComponents()) y.set("rules." + kebab(rc.getName()), c.rules().value(rc.getName()) instanceof Enum<?> e ? e.name() : c.rules().value(rc.getName()));
        if (c.mode() == Mode.ELYTRA) for (String name : ElytraSettings.names())
            y.set("elytra." + kebab(name), c.elytra().value(name) instanceof Enum<?> e ? e.name() : c.elytra().value(name));
        if (c.mode() == Mode.SPLEEF) {
            for (String name : SpleefSettings.names()) y.set("spleef." + kebab(name), c.spleef().value(name));
            List<Map<String, Object>> spawns = new ArrayList<>();
            for (Course.Exit s : c.spawns()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("pos", vec(s.feet()));
                m.put("yaw", (double) s.yaw());
                m.put("pitch", (double) s.pitch());
                spawns.add(m);
            }
            y.set("spawns", spawns);
            List<Map<String, Object>> signs = new ArrayList<>();
            for (Course.JoinSign sign : c.joinSigns())
                signs.add(Map.of("world", sign.world(), "pos", vec(sign.pos()), "original", sign.original(), "waxed", sign.waxed()));
            y.set("signs", signs);
        }
        y.set(FINGERPRINT, fingerprintAsRead(y, c));
        return y;
    }

    /**
     * The fingerprint of the course as a load reads it back from this file text: kit items and effects come back as
     * other objects than the ones in memory, so the value compared at the next load must come from the same form.
     */
    private static String fingerprintAsRead(YamlConfiguration y, Course c) {
        try {
            YamlConfiguration back = new YamlConfiguration();
            back.loadFromString(y.saveToString());
            return read(back, c.id()).layoutFingerprint();
        } catch (org.bukkit.configuration.InvalidConfigurationException | RuntimeException unreadable) {
            return c.layoutFingerprint();
        }
    }

    /** The fingerprint a file of this course carries when it is saved now (as read back from that file). */
    static String fileFingerprint(Course course) { return write(course).getString(FINGERPRINT); }

    static Course read(YamlConfiguration y, String fileId) {
        String id = y.getString("id", fileId);
        if (!id.equals(fileId)) throw new IllegalArgumentException("id " + id + " does not match the file name");
        Course c = new Course(id, y.getString("name", id), Mode.valueOf(y.getString("mode", "PARKOUR").toUpperCase(Locale.ROOT)), y.getString("world"),
                vec(y.getList("region.min")), vec(y.getList("region.max")), y.getDouble("floor-y", 0));
        c.state(Course.State.valueOf(y.getString("state", "DRAFT").toUpperCase(Locale.ROOT)));
        List<Gate> gates = new ArrayList<>();
        int index = 0;
        for (Map<?, ?> m : y.getMapList("gates")) {
            gates.add(new Gate(index++, Gate.Kind.valueOf(String.valueOf(m.get("kind")).toUpperCase(Locale.ROOT)), shape((Map<?, ?>) m.get("shape")),
                    vec((List<?>) m.get("respawn")), number(m.get("yaw")).floatValue(), number(m.get("pitch")).floatValue(),
                    m.get("text") == null ? "" : String.valueOf(m.get("text")), boost((Map<?, ?>) m.get("boost"))));
        }
        c.gates(gates);
        if (y.isList("exit.pos"))
            c.exit(new Course.Exit(vec(y.getList("exit.pos")), (float) y.getDouble("exit.yaw", 0), (float) y.getDouble("exit.pitch", 0)));
        c.rules(rules(y.getConfigurationSection("rules")));
        c.elytra(elytra(y.getConfigurationSection("elytra")));
        if (c.mode() == Mode.SPLEEF) {
            c.spleef(spleef(y.getConfigurationSection("spleef")));
            List<Course.Exit> spawns = new ArrayList<>();
            for (Map<?, ?> m : y.getMapList("spawns"))
                spawns.add(new Course.Exit(vec((List<?>) m.get("pos")), number(m.get("yaw")).floatValue(), number(m.get("pitch")).floatValue()));
            c.spawns(spawns);
            List<Course.JoinSign> signs = new ArrayList<>();
            for (Object o : y.getList("signs", List.of())) {
                if (o instanceof List<?> l) signs.add(new Course.JoinSign(c.world(), vec(l), List.of(), false));
                else if (o instanceof Map<?, ?> entry && entry.get("pos") instanceof List<?> pos && entry.get("world") instanceof String world) {
                    List<String> original = entry.get("original") instanceof List<?> lines ? lines.stream().map(String::valueOf).toList() : List.of();
                    signs.add(new Course.JoinSign(world, vec(pos), original, Boolean.TRUE.equals(entry.get("waxed"))));
                }
            }
            c.joinSigns(signs);
        }
        if (c.mode() == Mode.ICEBALL) {
            c.ice(ice(y.getConfigurationSection("iceball")));
            c.iceSpawns(readSpots(y.getMapList("ice-spawns")));
            c.refills(readSpots(y.getMapList("refills")));
        }
        c.floorStale(y.getBoolean("floor-stale"));
        c.manualFloor(y.getBoolean("floor-y-manual", false));
        c.layoutVersion(y.getInt("layout-version", 1));
        return c;
    }

    static Rules rules(ConfigurationSection s) {
        Rules r = Rules.classic();
        if (s == null) return r;
        for (RecordComponent rc : Rules.class.getRecordComponents()) {
            String key = kebab(rc.getName());
            if (!s.contains(key)) continue;
            Class<?> type = rc.getType();
            Object value;
            if (type == boolean.class) value = s.getBoolean(key);
            else if (type == int.class) value = s.getInt(key);
            else if (type.isEnum()) value = enumValue(type, s.getString(key));
            else if (rc.getName().equals("kit") || rc.getName().equals("fixedEffects")) value = maps(s.getMapList(key));
            else value = s.getStringList(key);
            r = r.with(rc.getName(), value);
        }
        return r;
    }

    static ElytraSettings elytra(ConfigurationSection s) {
        ElytraSettings e = ElytraSettings.defaults();
        if (s == null) return e;
        for (String name : ElytraSettings.names()) {
            String key = kebab(name);
            if (!s.contains(key)) continue;
            Class<?> type = ElytraSettings.type(name);
            Object value;
            if (type == boolean.class) value = s.getBoolean(key);
            else if (type == int.class) value = s.getInt(key);
            else if (type == double.class) value = s.getDouble(key);
            else value = enumValue(type, s.getString(key));
            e = e.with(name, value);
        }
        return e;
    }

    static SpleefSettings spleef(ConfigurationSection s) {
        SpleefSettings e = SpleefSettings.defaults();
        if (s == null) return e;
        for (String name : SpleefSettings.names()) {
            String key = kebab(name);
            if (!s.contains(key)) continue;
            Class<?> type = SpleefSettings.type(name);
            Object value;
            if (type == int.class) value = s.getInt(key);
            else if (type == double.class) value = s.getDouble(key);
            else value = s.getStringList(key);
            e = e.with(name, value);
        }
        return e;
    }

    static IceSettings ice(ConfigurationSection s) {
        IceSettings e = IceSettings.defaults();
        if (s == null) return e;
        // an unknown mode word keeps the arena an elimination arena (the default) instead of losing the whole arena
        try { if (s.isString("mode")) e = e.with("mode", s.getString("mode")); } catch (IllegalArgumentException unknown) { /* default */ }
        for (String name : IceSettings.names()) {
            String key = kebab(name);
            if (!s.contains(key)) continue;
            e = e.with(name, IceSettings.type(name) == int.class ? (Object) s.getInt(key) : (Object) s.getDouble(key));
        }
        return e;
    }

    private static List<Map<String, Object>> spots(List<Course.Spot> spots) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Course.Spot s : spots) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("pos", vec(s.feet()));
            m.put("yaw", (double) s.yaw());
            m.put("pitch", (double) s.pitch());
            m.put("team", s.team());
            out.add(m);
        }
        return out;
    }

    private static List<Course.Spot> readSpots(List<Map<?, ?>> raw) {
        List<Course.Spot> out = new ArrayList<>();
        for (Map<?, ?> m : raw)
            out.add(new Course.Spot(vec((List<?>) m.get("pos")), number(m.get("yaw")).floatValue(), number(m.get("pitch")).floatValue(), number(m.get("team")).intValue()));
        return out;
    }

    private static Boost boost(Map<?, ?> m) {
        if (m == null) return Boost.NONE;
        return new Boost(Boost.Kind.valueOf(String.valueOf(m.get("kind")).toUpperCase(Locale.ROOT)), number(m.get("strength")).doubleValue());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object enumValue(Class<?> type, String name) { return Enum.valueOf((Class) type, name.toUpperCase(Locale.ROOT)); }

    private static List<Map<String, Object>> maps(List<Map<?, ?>> raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<?, ?> m : raw) {
            Map<String, Object> copy = new LinkedHashMap<>();
            m.forEach((k, v) -> copy.put(String.valueOf(k), v));
            out.add(copy);
        }
        return out;
    }

    static String kebab(String camel) { return camel.replaceAll("([a-z])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT); }

    private static Map<String, Object> shape(GateShape shape) {
        Map<String, Object> m = new LinkedHashMap<>();
        switch (shape) {
            case GateShape.PlaneBox b -> { m.put("type", "wall"); m.put("centre", vec(b.centre())); m.put("normal", vec(b.normal())); m.put("half-width", b.halfWidth()); m.put("half-height", b.halfHeight()); }
            case GateShape.Ring r -> { m.put("type", "ring"); m.put("centre", vec(r.centre())); m.put("normal", vec(r.normal())); m.put("radius", r.radius()); }
            case GateShape.TouchBox t -> { m.put("type", "plate"); m.put("min", vec(t.min())); m.put("max", vec(t.max())); }
        }
        return m;
    }

    private static GateShape shape(Map<?, ?> m) {
        if (m == null) throw new IllegalArgumentException("gate without shape");
        return switch (String.valueOf(m.get("type"))) {
            case "wall" -> new GateShape.PlaneBox(vec((List<?>) m.get("centre")), vec((List<?>) m.get("normal")), number(m.get("half-width")).doubleValue(), number(m.get("half-height")).doubleValue());
            case "ring" -> new GateShape.Ring(vec((List<?>) m.get("centre")), vec((List<?>) m.get("normal")), number(m.get("radius")).doubleValue());
            case "plate" -> new GateShape.TouchBox(vec((List<?>) m.get("min")), vec((List<?>) m.get("max")));
            default -> throw new IllegalArgumentException("unknown gate type " + m.get("type"));
        };
    }

    private static List<Double> vec(Vec v) { return List.of(v.x(), v.y(), v.z()); }

    private static Vec vec(List<?> list) {
        if (list == null || list.size() != 3) throw new IllegalArgumentException("a position needs three numbers: " + list);
        return new Vec(number(list.get(0)).doubleValue(), number(list.get(1)).doubleValue(), number(list.get(2)).doubleValue());
    }

    private static Number number(Object o) {
        if (o instanceof Number n) return n;
        if (o == null) return 0;
        return Double.parseDouble(String.valueOf(o));
    }
}
