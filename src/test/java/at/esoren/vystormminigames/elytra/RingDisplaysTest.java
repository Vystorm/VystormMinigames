package at.esoren.vystormminigames.elytra;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RingDisplaysTest {
    /** A port that counts live entities; a chunk is "loaded" unless its centre z is in {@link #unloadedZ}. */
    static final class FakePort implements RingDisplays.DisplayPort {
        final List<Spawned> live = new ArrayList<>();
        final Set<Double> unloadedZ = new HashSet<>();
        int spawns;

        record Spawned(String course, int count, String colour, UUID onlyFor, double z) {}

        @Override public Object spawn(String world, String courseId, List<RingLayout.Segment> segments, String colour, UUID onlyFor) {
            spawns++;
            assertTrue(segments.size() <= RingLayout.PER_RING, "budget per ring");
            Spawned s = new Spawned(courseId, segments.size(), colour, onlyFor, segments.get(0).centre().z());
            live.add(s);
            return s;
        }
        @Override public boolean alive(Object handle) { return live.contains(handle); }
        @Override public void remove(Object handle) { live.remove(handle); }
        @Override public boolean loaded(String world, Vec at) { return !unloadedZ.contains(at.z()); }
        int entities() { return live.stream().mapToInt(Spawned::count).sum(); }
    }

    final FakePort port = new FakePort();
    final Set<String> edited = new HashSet<>();
    final RingDisplays displays = new RingDisplays(port, c -> c.state() == Course.State.OPEN || c.state() == Course.State.DRAFT && edited.contains(c.id()));

    static Course course(String id, Course.State state) {
        Course c = new Course(id, id, Mode.ELYTRA, "world", new Vec(-50, 0, -50), new Vec(50, 200, 300), 0);
        c.rules(Rules.elytraCourse());
        List<Gate> gates = new ArrayList<>();
        for (int i = 0; i < 4; i++)
            gates.add(new Gate(i, i == 0 ? Gate.Kind.START : i == 3 ? Gate.Kind.FINISH : Gate.Kind.CHECKPOINT,
                    new GateShape.Ring(new Vec(0, 100, 40.0 * i), new Vec(0, 0, 1), 4), new Vec(0, 99, 40.0 * i + 0.5), 0, 0, ""));
        c.gates(gates);
        c.state(state);
        return c;
    }

    @Test void draftDisplaysAreRestrictedToTheirEditorsAndEligibleRingsRemainHighlighted() {
        Course draft = course("draft", Course.State.DRAFT);
        UUID editor = UUID.randomUUID(), runner = UUID.randomUUID();
        edited.add("draft");
        displays.draftViewers(c -> Set.of(editor));
        displays.sync(List.of(draft));
        assertEquals(4, port.live.size());
        assertTrue(port.live.stream().allMatch(s -> editor.equals(s.onlyFor())));
        displays.next(runner, draft, List.of(1, 2));
        assertEquals(2, port.live.stream().filter(s -> runner.equals(s.onlyFor())).count());
        displays.next(runner, draft, List.of(1));
        assertEquals(1, port.live.stream().filter(s -> runner.equals(s.onlyFor())).count());
        displays.draftViewers(c -> Set.of());
        displays.sync(List.of(draft));
        assertFalse(port.live.stream().anyMatch(s -> editor.equals(s.onlyFor())));
    }

    @Test void closeDisableAndDraft_leaveNoDisplays() {
        Course open = course("open", Course.State.OPEN), draft = course("draft", Course.State.DRAFT);
        displays.sync(List.of(open, draft));
        assertEquals(4, displays.ringCount(), "open course shown, unedited draft not");
        assertTrue(port.live.stream().allMatch(s -> s.course().equals("open")));
        edited.add("draft");
        displays.sync(List.of(open, draft));
        assertEquals(8, displays.ringCount(), "a draft while an admin edits it");
        edited.clear();
        displays.sync(List.of(open, draft));
        assertEquals(4, displays.ringCount());
        open.state(Course.State.CLOSED);
        displays.sync(List.of(open, draft));
        assertEquals(0, port.entities(), "closed: none");
        open.state(Course.State.OPEN);
        displays.sync(List.of(open));
        displays.next(UUID.randomUUID(), open, 1);
        assertTrue(port.entities() > 0);
        displays.removeAll();
        assertEquals(0, port.entities(), "disable: none, highlights included");
        displays.sync(List.of(open));
        displays.sync(List.of());
        assertEquals(0, port.entities(), "a deleted course: none");
        Course parkour = new Course("jump", "jump", Mode.PARKOUR, "world", Vec.ZERO, new Vec(9, 9, 9), 0);
        parkour.gates(open.gates());
        parkour.state(Course.State.OPEN);
        displays.sync(List.of(parkour));
        assertEquals(0, port.entities(), "only elytra courses");
    }

    @Test void unloadedRings_spawnOnceLoaded_andGoneEntitiesAreSpawnedAgain() {
        Course open = course("open", Course.State.OPEN);
        port.unloadedZ.add(80.0);
        displays.sync(List.of(open));
        assertEquals(3, displays.ringCount());
        port.unloadedZ.clear();
        displays.sync(List.of(open));
        assertEquals(4, displays.ringCount());
        int spawns = port.spawns;
        displays.sync(List.of(open));
        assertEquals(spawns, port.spawns, "nothing spawned twice");
        port.live.remove(0);                      // a chunk unloaded and took the entities with it
        displays.sync(List.of(open));
        assertEquals(spawns + 1, port.spawns);
        assertEquals(4, port.live.size());
    }

    @Test void aMovedRing_isRedrawn() {
        Course open = course("open", Course.State.OPEN);
        displays.sync(List.of(open));
        List<Gate> gates = new ArrayList<>(open.gates());
        Gate g = gates.get(1);
        gates.set(1, new Gate(1, g.kind(), new GateShape.Ring(new Vec(5, 100, 40), new Vec(0, 0, 1), 6), g.respawn(), 0, 0, ""));
        open.gates(gates);
        displays.sync(List.of(open));
        assertEquals(4, port.live.size());
        assertEquals(4, displays.ringCount());
    }

    @Test void highlight_isForTheRunnerOnly_movesWithTheNextRing_andEndsWithTheRun() {
        Course open = course("open", Course.State.OPEN);
        UUID runner = UUID.randomUUID();
        displays.next(runner, open, 1);
        FakePort.Spawned light = port.live.get(port.live.size() - 1);
        assertEquals(runner, light.onlyFor());
        assertEquals("next", light.colour());
        assertEquals(RingLayout.HIGHLIGHT, light.count());
        displays.next(runner, open, 2);
        assertEquals(1, port.live.stream().filter(s -> runner.equals(s.onlyFor())).count(), "one highlight per runner");
        assertEquals(80, port.live.stream().filter(s -> runner.equals(s.onlyFor())).findFirst().orElseThrow().z(), 5);
        displays.endRun(runner);
        assertEquals(0, port.live.stream().filter(s -> runner.equals(s.onlyFor())).count());
        port.unloadedZ.add(120.0);
        displays.next(runner, open, 3);
        assertEquals(0, port.live.stream().filter(s -> runner.equals(s.onlyFor())).count(), "waits for the chunk");
        port.unloadedZ.clear();
        displays.sync(List.of(open));
        assertEquals(1, port.live.stream().filter(s -> runner.equals(s.onlyFor())).count(), "spawned once loaded");
    }
}
