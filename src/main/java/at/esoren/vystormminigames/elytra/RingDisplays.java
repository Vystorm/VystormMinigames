package at.esoren.vystormminigames.elytra;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The rings of elytra courses as display entities players can see from far away. Shown are the rings of courses the
 * predicate accepts (OPEN ones, and drafts while an admin edits them); a ring is spawned once its chunk is loaded and
 * spawned again when its entities are gone (the chunk was unloaded: they are not saved). Every runner also gets a
 * highlight of the next ring that only they see. Never more than {@link RingLayout#PER_RING} entities per ring.
 * {@link #sync} runs every second and after course changes; {@link #removeAll} when the plugin stops. Server thread.
 */
public final class RingDisplays {
    /** Where the entities live; the Bukkit port spawns block displays. */
    public interface DisplayPort {
        /** Spawns the segments; {@code onlyFor} = the one player who sees them (null = everyone). */
        Object spawn(String world, String courseId, List<RingLayout.Segment> segments, String colour, UUID onlyFor);
        boolean alive(Object handle);
        void remove(Object handle);
        boolean loaded(String world, at.esoren.vystormminigames.course.Vec at);
    }

    private record Entry(GateShape.Ring ring, String colour, Object handle) {}

    private record Highlight(String courseId, int gate, Object handle) {}

    private final DisplayPort port;
    private final Predicate<Course> shown;
    private record Audience(String course, UUID viewer) {}
    private java.util.function.Function<Course, Set<UUID>> draftViewers;
    public synchronized void draftViewers(java.util.function.Function<Course, Set<UUID>> viewers) { draftViewers = viewers; }
    private final Map<Audience, Map<Integer, Entry>> rings = new HashMap<>();
    private record Target(UUID runner, int index) {}
    private final Map<Target, Highlight> highlights = new HashMap<>();

    public RingDisplays(DisplayPort port, Predicate<Course> shown) {
        this.port = port;
        this.shown = shown;
    }

    static String colour(Gate gate) {
        return switch (gate.kind()) {
            case START -> "start";
            case CHECKPOINT -> "ring";
            case FINISH -> "finish";
        };
    }

    /** Brings the displays in line with the courses: spawns what is missing and loaded, removes what is not shown. */
    public synchronized void sync(Collection<Course> courses) {
        Map<String, Course> byId = new HashMap<>();
        for (Course c : courses) byId.put(c.id(), c);
        Set<Audience> audiences = new HashSet<>();
        for (Course c : courses) {
            if (!visible(c)) continue;
            if (c.state() == Course.State.DRAFT && draftViewers != null)
                for (UUID viewer : draftViewers.apply(c)) audiences.add(new Audience(c.id(), viewer));
            else audiences.add(new Audience(c.id(), null));
        }
        for (Audience old : Set.copyOf(rings.keySet())) if (!audiences.contains(old)) removeCourse(old);
        for (Audience audience : audiences) {
            Course c = byId.get(audience.course());
            Map<Integer, Entry> entries = rings.computeIfAbsent(audience, k -> new HashMap<>());
            Set<Integer> present = new HashSet<>();
            for (Gate gate : c.gates()) {
                if (!(gate.shape() instanceof GateShape.Ring ring)) continue;
                present.add(gate.index());
                Entry e = entries.get(gate.index());
                String colour = colour(gate);
                if (e != null && (!e.ring().equals(ring) || !e.colour().equals(colour))) { port.remove(e.handle()); entries.remove(gate.index()); e = null; }
                if (e != null && port.alive(e.handle())) continue;
                if (e != null) { port.remove(e.handle()); entries.remove(gate.index()); }
                if (!port.loaded(c.world(), ring.centre())) continue;
                entries.put(gate.index(), new Entry(ring, colour, port.spawn(c.world(), c.id(), RingLayout.segments(ring, RingLayout.PER_RING), colour, audience.viewer())));
            }
            for (Integer index : Set.copyOf(entries.keySet())) if (!present.contains(index)) port.remove(entries.remove(index).handle());
        }
        for (Map.Entry<Target, Highlight> h : Map.copyOf(highlights).entrySet()) {
            Highlight light = h.getValue();
            Course c = byId.get(light.courseId());
            if (c == null) { removeHighlight(h.getKey()); continue; }
            if (light.handle() == null || !port.alive(light.handle())) highlight(h.getKey(), c);
        }
    }

    private boolean visible(Course c) { return c.mode() == Mode.ELYTRA && c.world() != null && shown.test(c); }

    private void removeCourse(Audience id) {
        Map<Integer, Entry> entries = rings.remove(id);
        if (entries != null) for (Entry e : entries.values()) port.remove(e.handle());
    }

    /** The runner's next ring is now this gate: the highlight moves there (or waits until its chunk is loaded). */
    public synchronized void next(UUID runner, Course course, int gateIndex) {
        next(runner, course, List.of(gateIndex));
    }

    public synchronized void next(UUID runner, Course course, List<Integer> indices) {
        Set<Target> desired = new HashSet<>();
        if (course.mode() == Mode.ELYTRA) for (int i : indices) {
            if (i < 0 || i >= course.gates().size()) continue;
            Target target = new Target(runner, i);
            desired.add(target);
            Highlight old = highlights.get(target);
            if (old == null || !old.courseId().equals(course.id())) highlight(target, course);
        }
        for (Target old : Set.copyOf(highlights.keySet()))
            if (old.runner().equals(runner) && !desired.contains(old)) removeHighlight(old);
    }

    private void highlight(Target target, Course course) {
        removeHighlight(target);
        int gateIndex = target.index();
        if (gateIndex >= course.gates().size()) return;
        Object handle = null;
        if (course.gates().get(gateIndex).shape() instanceof GateShape.Ring ring && port.loaded(course.world(), ring.centre()))
            handle = port.spawn(course.world(), course.id(), RingLayout.segments(enlarged(ring), RingLayout.HIGHLIGHT), "next", target.runner());
        highlights.put(target, new Highlight(course.id(), gateIndex, handle));
    }

    /** The highlight sits just outside the ring so it shows over the ring's own displays. */
    static GateShape.Ring enlarged(GateShape.Ring ring) { return new GateShape.Ring(ring.centre(), ring.normal(), ring.radius() + 0.35); }

    public synchronized void endRun(UUID runner) {
        for (Target target : Set.copyOf(highlights.keySet())) if (target.runner().equals(runner)) removeHighlight(target);
    }

    private void removeHighlight(Target target) {
        Highlight old = highlights.remove(target);
        if (old != null && old.handle() != null) port.remove(old.handle());
    }

    /** Everything removed (plugin disabled). */
    public synchronized void removeAll() {
        for (Audience id : Set.copyOf(rings.keySet())) removeCourse(id);
        for (Target target : Set.copyOf(highlights.keySet())) removeHighlight(target);
    }

    /** Number of rings with displays (for tests and the status line). */
    public synchronized int ringCount() {
        int n = 0;
        for (Map<Integer, Entry> e : rings.values()) n += e.size();
        return n;
    }

}
