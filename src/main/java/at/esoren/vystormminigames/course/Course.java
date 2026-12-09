package at.esoren.vystormminigames.course;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One course: id, display name, mode, world, bounding region (registered with Core under the kind {@code minigame}),
 * the Y below which a runner is reset, state, ordered gates and rules. {@link #layoutVersion()} grows by one whenever
 * a change affects times (gates added, moved, removed, reordered; a timing rule changed): the leaderboard of the old
 * layout is then kept as "previous" and a new list starts. Server thread.
 */
public final class Course {
    public enum State { DRAFT, OPEN, CLOSED }

    /** Where a player stands after a run: feet and view. */
    public record Exit(Vec feet, float yaw, float pitch) {
        public Exit { Objects.requireNonNull(feet); }
    }

    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");

    private final String id;
    private String name;
    private final Mode mode;
    private String world;
    private Vec regionMin, regionMax;
    private double floorY;
    private boolean floorStale;
    public boolean floorStale() { return floorStale; }
    public void floorStale(boolean value) { floorStale = value; }
    private boolean manualFloor;
    public boolean manualFloor() { return manualFloor; }
    public void manualFloor(boolean value) { manualFloor = value; }
    private State state = State.DRAFT;
    private List<Gate> gates = List.of();
    private Rules rules = Rules.classic();
    private ElytraSettings elytra = ElytraSettings.defaults();
    private SpleefSettings spleef = SpleefSettings.defaults();
    private IceSettings ice = IceSettings.defaults();
    /** Ice-ball arenas: a spawn or refill point; team 0 = for everyone, 1.. = only for that team. */
    public record Spot(Vec feet, float yaw, float pitch, int team) {
        public Spot { Objects.requireNonNull(feet); team = Math.max(0, Math.min(IceSettings.MAX_TEAMS, team)); }
    }
    private List<Spot> iceSpawns = List.of(), refills = List.of();
    /** Spleef: where players stand when a round starts (in turn); empty = spread over the top floor layer. */
    private List<Exit> spawns = List.of();
    /** Spleef: block positions of the join signs (in the course's world). */
    public record JoinSign(String world, Vec pos, List<String> original, boolean waxed) {
        public JoinSign { original = List.copyOf(original); }
    }
    private List<JoinSign> signs = List.of();
    private int layoutVersion = 1;
    /** Set with {@code /games exit}; null = the START gate's spawn. Not a timing value (no new layout). */
    private Exit exit;

    public Course(String id, String name, Mode mode, String world, Vec regionMin, Vec regionMax, double floorY) {
        if (!validId(id)) throw new IllegalArgumentException("course id must be 1 to 32 of a-z 0-9 _ -: " + id);
        this.id = id;
        this.name = name == null || name.isBlank() ? id : name;
        this.mode = Objects.requireNonNull(mode);
        this.world = world;
        region(regionMin, regionMax);
        this.floorY = floorY;
    }

    public Course copy() {
        Course copy = new Course(id, name, mode, world, regionMin, regionMax, floorY);
        copy.applySettings(this);
        return copy;
    }

    /** Publishes settings validated and written on a detached copy. */
    public void applySettings(Course from) {
        if (!id.equals(from.id) || mode != from.mode) throw new IllegalArgumentException("Course identity changed");
        name = from.name;
        world = from.world;
        regionMin = from.regionMin;
        regionMax = from.regionMax;
        floorY = from.floorY;
        manualFloor = from.manualFloor;
        floorStale = from.floorStale;
        state = from.state;
        gates = from.gates;
        rules = from.rules;
        elytra = from.elytra;
        spleef = from.spleef;
        ice = from.ice;
        iceSpawns = from.iceSpawns;
        refills = from.refills;
        spawns = from.spawns;
        signs = from.signs;
        layoutVersion = from.layoutVersion;
        exit = from.exit;
    }

    public static boolean validId(String id) { return id != null && ID.matcher(id).matches(); }

    public String id() { return id; }
    public String name() { return name; }
    public Mode mode() { return mode; }
    public String world() { return world; }
    public Vec regionMin() { return regionMin; }
    public Vec regionMax() { return regionMax; }
    public double floorY() { return floorY; }
    public State state() { return state; }
    public List<Gate> gates() { return gates; }
    public Rules rules() { return rules; }
    /** The elytra settings (used by ELYTRA courses; defaults for the other modes). */
    public ElytraSettings elytra() { return elytra; }
    public int layoutVersion() { return layoutVersion; }
    /** The spleef settings (used by SPLEEF arenas; defaults for the other modes). Not a timing value. */
    public SpleefSettings spleef() { return spleef; }
    public void spleef(SpleefSettings settings) { spleef = Objects.requireNonNull(settings); }
    /** The ice-ball settings (used by ICEBALL arenas; defaults for the other modes). Not a timing value. */
    public IceSettings ice() { return ice; }
    public void ice(IceSettings settings) { ice = Objects.requireNonNull(settings); }
    /** Ice-ball spawn points in order (team 0 = any team). */
    public List<Spot> iceSpawns() { return iceSpawns; }
    public void iceSpawns(List<Spot> values) { iceSpawns = values == null ? List.of() : List.copyOf(values); }
    /** Ice-ball refill points in order (team 0 = any team). */
    public List<Spot> refills() { return refills; }
    public void refills(List<Spot> values) { refills = values == null ? List.of() : List.copyOf(values); }
    /** Spleef spawn points in order. Not a timing value. */
    public List<Exit> spawns() { return spawns; }
    public void spawns(List<Exit> newSpawns) { spawns = newSpawns == null ? List.of() : List.copyOf(newSpawns); }
    /** Spleef join signs (block positions). */
    public List<Vec> signs() { return signs.stream().map(JoinSign::pos).toList(); }
    public List<JoinSign> joinSigns() { return signs; }
    public void joinSigns(List<JoinSign> values) { signs = List.copyOf(values); }
    public void signs(List<Vec> newSigns) { signs = newSigns == null ? List.of() : newSigns.stream().map(pos -> new JoinSign(world, pos, List.of(), false)).toList(); }
    /** The exit point an admin set (empty = none set). */
    public java.util.Optional<Exit> exit() { return java.util.Optional.ofNullable(exit); }
    public void exit(Exit newExit) { exit = newExit; }

    /**
     * Where a player who would be put back right in front of a START gate stands after a run instead: the exit point
     * set with {@code /games exit}, else the START gate's spawn; null without either.
     */
    public Exit exitPoint() {
        if (exit != null) return exit;
        Gate start = start();
        return start == null ? null : new Exit(start.respawn(), start.yaw(), start.pitch());
    }

    public void name(String newName) { name = newName == null || newName.isBlank() ? id : newName; }
    public void world(String newWorld) { if (!mode.arena() && !Objects.equals(world, newWorld)) layoutVersion++; world = newWorld; }
    public void state(State newState) { state = Objects.requireNonNull(newState); }
    public void floorY(double y) { if (!mode.arena() && floorY != y) layoutVersion++; floorY = y; }

    /** Sets the region from two corners in any order. */
    public void region(Vec a, Vec b) {
        Vec p = a == null ? Vec.ZERO : a, q = b == null ? Vec.ZERO : b;
        Vec oldMin = regionMin, oldMax = regionMax;
        regionMin = new Vec(Math.min(p.x(), q.x()), Math.min(p.y(), q.y()), Math.min(p.z(), q.z()));
        regionMax = new Vec(Math.max(p.x(), q.x()), Math.max(p.y(), q.y()), Math.max(p.z(), q.z()));
        if (!mode.arena() && oldMin != null && (!regionMin.equals(oldMin) || !regionMax.equals(oldMax))) layoutVersion++;
    }

    /** Replaces the gates (indices are renumbered in list order); bumps the layout version if times are affected. */
    public void gates(List<Gate> newGates) {
        String before = layoutFingerprint();
        List<Gate> renumbered = new ArrayList<>(newGates.size());
        for (int i = 0; i < newGates.size(); i++) renumbered.add(newGates.get(i).withIndex(i));
        gates = List.copyOf(renumbered);
        if (!before.equals(layoutFingerprint())) layoutVersion++;
    }

    /** Replaces the rules; bumps the layout version if a timing rule changed. */
    public void rules(Rules newRules) {
        String before = layoutFingerprint();
        rules = Objects.requireNonNull(newRules);
        if (!before.equals(layoutFingerprint())) layoutVersion++;
    }

    /** Replaces the elytra settings; bumps the layout version when they changed (all of them affect times). */
    public void elytra(ElytraSettings settings) {
        String before = layoutFingerprint();
        elytra = Objects.requireNonNull(settings);
        if (!before.equals(layoutFingerprint())) layoutVersion++;
    }

    /** Set when loading a stored course. */
    public void layoutVersion(int version) { layoutVersion = Math.max(1, version); }

    /** Whether a feet position lies inside the region (all bounds inclusive, whole blocks: max + 1 exclusive). */
    public boolean inRegion(Vec feet) {
        return feet.x() >= regionMin.x() && feet.x() < regionMax.x() + 1
                && feet.y() >= regionMin.y() && feet.y() < regionMax.y() + 1
                && feet.z() >= regionMin.z() && feet.z() < regionMax.z() + 1;
    }

    /**
     * A hash over everything that affects times: the gate kinds and shapes in order, and the timing rules; for elytra
     * courses also the boosts, the launch point and the elytra settings (parkour fingerprints are as in 0.1.0).
     */
    public String layoutFingerprint() {
        String legacy = legacyFingerprint();
        return mode.arena() ? legacy : Rules.sha256(legacy + "|" + world + "|" + regionMin + "|" + regionMax + "|" + floorY);
    }

    String legacyFingerprint() {
        StringBuilder text = new StringBuilder();
        for (Gate gate : gates) text.append(gate.kind()).append(':').append(gate.shape()).append(';');
        text.append(rules.timingFingerprint());
        if (mode == Mode.ELYTRA) {
            // boosts per ring, the launch point (the START gate's respawn and view) and the elytra settings
            for (Gate gate : gates) text.append(gate.boost()).append(';');
            Gate start = start();
            if (start != null) text.append(start.respawn()).append(start.yaw()).append('/').append(start.pitch()).append(';');
            text.append(elytra.fingerprint());
        }
        return Rules.sha256(text.toString());
    }

    public Gate start() { return gates.stream().filter(g -> g.kind() == Gate.Kind.START).findFirst().orElse(null); }

    public Gate finish() { return gates.stream().filter(g -> g.kind() == Gate.Kind.FINISH).findFirst().orElse(null); }

    @Override public boolean equals(Object other) {
        return other instanceof Course c && c.id.equals(id) && c.name.equals(name) && c.mode == mode && Objects.equals(c.world, world)
                && c.regionMin.equals(regionMin) && c.regionMax.equals(regionMax) && c.floorY == floorY && c.state == state
                && c.gates.equals(gates) && c.rules.equals(rules) && c.elytra.equals(elytra) && c.layoutVersion == layoutVersion
                && Objects.equals(c.exit, exit) && c.spleef.equals(spleef) && c.spawns.equals(spawns) && c.signs.equals(signs)
                && c.ice.equals(ice) && c.iceSpawns.equals(iceSpawns) && c.refills.equals(refills);
    }

    @Override public int hashCode() { return Objects.hash(id, name, mode, world, regionMin, regionMax, floorY, state, gates, rules, elytra, layoutVersion, exit, spleef, spawns, signs, ice, iceSpawns, refills); }

    @Override public String toString() { return "Course[" + id + " " + mode + " " + state + " v" + layoutVersion + " " + gates.size() + " gates]"; }
}
