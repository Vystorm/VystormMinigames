package at.esoren.vystormminigames.spleef;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class FloorTemplateTest {
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach void bukkitLogger() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
    }

    @AfterEach void closeBukkit() { bukkit.close(); }

    /** A world of block data strings; everything not set is air. */
    static final class FakeWorld implements FloorTemplate.BlockReader, FloorTemplate.BlockWriter {
        final Map<String, String> blocks = new HashMap<>();
        int writes;
        static String key(int x, int y, int z) { return x + "," + y + "," + z; }
        void put(int x, int y, int z, String data) { blocks.put(key(x, y, z), data); }
        void fill(int x0, int y, int z0, int x1, int z1, String data) {
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) put(x, y, z, data);
        }
        @Override public String data(int x, int y, int z) { return blocks.getOrDefault(key(x, y, z), "minecraft:air"); }
        @Override public String material(int x, int y, int z) { return FloorTemplate.material(data(x, y, z)); }
        @Override public void set(int x, int y, int z, String data) { writes++; put(x, y, z, data); }
    }

    static final Set<String> SNOW = Set.of("SNOW_BLOCK");
    static final FloorTemplate.Box REGION = FloorTemplate.Box.of(-10, 50, -10, 20, 80, 20);

    /** Two snow layers: 5x5 at y 64 with a stone block in it, 3x3 at y 60. */
    static FakeWorld twoLayers() {
        FakeWorld w = new FakeWorld();
        w.fill(0, 64, 0, 4, 4, "minecraft:snow_block");
        w.put(2, 64, 2, "minecraft:stone");
        w.fill(1, 60, 1, 3, 3, "minecraft:snow_block");
        w.fill(-2, 63, -2, 6, 6, "minecraft:stone"); // not floor: never a layer
        return w;
    }

    @Test void scan_findsOneLayerPerHeightTopFirst_andKeepsNonFloorBlocksInTheBox() throws Exception {
        FloorTemplate t = FloorTemplate.scan(REGION, SNOW, twoLayers());
        assertEquals(List.of(FloorTemplate.Box.of(0, 64, 0, 4, 64, 4), FloorTemplate.Box.of(1, 60, 1, 3, 60, 3)), t.layers());
        assertEquals(25 + 9, t.size());
        assertEquals(24 + 9, t.floorBlocks());
        assertEquals("minecraft:stone", t.at(2, 64, 2));
        assertFalse(t.floor(2, 64, 2), "the stone in the floor box is kept, but it is not floor");
        assertTrue(t.floor(0, 64, 0));
        assertNull(t.at(0, 63, 0));
        assertEquals("SNOW_LAYER", FloorTemplate.material("minecraft:snow_layer[layers=2]"));
    }

    @Test void restore_inBudgetSteps_putsTheCopyBack() throws Exception {
        FakeWorld w = twoLayers();
        FloorTemplate t = FloorTemplate.scan(REGION, SNOW, w);
        Map<String, String> saved = new HashMap<>(w.blocks);
        w.put(0, 64, 0, "minecraft:air");
        w.put(3, 60, 3, "minecraft:air");
        w.put(4, 64, 4, "minecraft:snow[layers=1]");
        FloorTemplate.Cursor cursor = new FloorTemplate.Cursor();
        int calls = 0;
        while (!t.restore(w, cursor, 10)) calls++;
        assertEquals(3, calls, "34 blocks at 10 per step: three unfinished steps, then done");
        assertEquals(34, cursor.written());
        assertEquals(saved, w.blocks);
    }

    @Test void scan_refusesNoFloorTooBigAndTooManyStates() {
        FakeWorld empty = new FakeWorld();
        FloorTemplate.FloorException none = assertThrows(FloorTemplate.FloorException.class, () -> FloorTemplate.scan(REGION, SNOW, empty));
        assertEquals("spleef.floor.none", none.key());
        assertEquals("spleef.floor.region-too-big", assertThrows(FloorTemplate.FloorException.class,
                () -> FloorTemplate.scan(FloorTemplate.Box.of(0, 0, 0, 1000, 10, 1000), SNOW, empty)).key());
        FakeWorld wide = new FakeWorld();
        wide.put(0, 64, 0, "minecraft:snow_block");
        wide.put(300, 64, 300, "minecraft:snow_block");
        assertEquals("spleef.floor.too-big", assertThrows(FloorTemplate.FloorException.class,
                () -> FloorTemplate.scan(FloorTemplate.Box.of(0, 64, 0, 300, 64, 300), SNOW, wide)).key());
        assertEquals("spleef.floor.palette", assertThrows(FloorTemplate.FloorException.class,
                () -> FloorTemplate.capture(List.of(FloorTemplate.Box.of(0, 64, 0, 19, 64, 19)), SNOW, manyStates())).key());
    }

    private static FakeWorld manyStates() {
        FakeWorld w = new FakeWorld();
        for (int x = 0; x < 20; x++) for (int z = 0; z < 20; z++) w.put(x, 64, z, "minecraft:test_block[n=" + (x * 20 + z) + "]");
        return w;
    }

    @Test void store_roundTrip_andMarkers() throws Exception {
        FloorTemplate t = FloorTemplate.scan(REGION, SNOW, twoLayers());
        List<String> log = new ArrayList<>();
        FloorStore store = new FloorStore(dir, log::add, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        store.save("pit", t);
        assertEquals(t, store.load("pit").orElseThrow());
        assertTrue(store.load("nope").isEmpty());
        assertFalse(store.marked("pit"));
        store.marker("pit", true);
        assertTrue(store.marked("pit"));
        store.marker("pit", false);
        assertFalse(store.marked("pit"));
        store.delete("pit");
        assertTrue(store.load("pit").isEmpty());
        assertEquals(List.of(), log);
    }

    @Test void decay_fifteenSquare_hasEightRings_everyFloorBlockOnce_ringsInOrder() throws Exception {
        FakeWorld w = new FakeWorld();
        w.fill(0, 64, 0, 14, 14, "minecraft:snow_block");
        FloorTemplate t = FloorTemplate.scan(REGION, SNOW, w);
        assertEquals(8, DecayPlan.rings(t.layers().get(0)));
        assertEquals(21, DecayPlan.rings(FloorTemplate.Box.of(0, 0, 0, 40, 0, 40)));
        DecayPlan plan = DecayPlan.of(t, 120_000, 2_000, new Random(7));
        assertEquals(225, plan.steps().size());
        Set<String> seen = new HashSet<>();
        long last = -1;
        int lastRing = 0;
        for (DecayPlan.Step s : plan.steps()) {
            assertTrue(seen.add(s.x() + "," + s.z()), "once");
            assertTrue(s.atMillis() >= last, "in time order");
            assertTrue(s.ring() >= lastRing, "rings from the edge inwards");
            assertTrue(s.atMillis() >= 120_000 + s.ring() * 2_000L && s.atMillis() < 120_000 + (s.ring() + 1) * 2_000L, "inside its ring time");
            last = s.atMillis();
            lastRing = s.ring();
        }
        assertEquals(0, plan.steps().get(0).ring());
        DecayPlan.Step lastStep = plan.steps().get(plan.steps().size() - 1);
        assertEquals(List.of(7, 7), List.of(lastStep.x(), lastStep.z()), "the middle goes last");
        assertEquals(List.of(), plan.due(119_999));
        assertFalse(plan.due(120_000).isEmpty());
        assertEquals(225 - 1 - plan.due(130_000).size(), plan.due(Long.MAX_VALUE).size());
    }

    @Test void decay_topLayerGoesBeforeTheNext_andStonesNeverDecay() throws Exception {
        FloorTemplate t = FloorTemplate.scan(REGION, SNOW, twoLayers());
        DecayPlan plan = DecayPlan.of(t, 0, 1_000, new Random(1));
        assertEquals(33, plan.steps().size());
        long topEnd = plan.steps().stream().filter(s -> s.layer() == 0).mapToLong(DecayPlan.Step::atMillis).max().orElseThrow();
        long nextStart = plan.steps().stream().filter(s -> s.layer() == 1).mapToLong(DecayPlan.Step::atMillis).min().orElseThrow();
        assertTrue(nextStart > topEnd, "layer by layer");
        assertEquals(3_000, nextStart, "the 5x5 top layer has three rings of one second");
        assertTrue(plan.steps().stream().noneMatch(s -> s.x() == 2 && s.y() == 64 && s.z() == 2));
    }

    @Test void bundledExampleHasItsSavedFloorAndRoomForFour() {
        Path example = Path.of("examples/spleef");
        Course course = new at.esoren.vystormminigames.course.CourseStore(example, line -> {}).loadAll().get("snow-demo");
        FloorTemplate floor = new FloorStore(example, line -> {}, (file, yaml) -> fail()).load("snow-demo").orElseThrow();
        assertEquals(Course.State.DRAFT, course.state());
        assertEquals(25, floor.floorBlocks());
        assertEquals(4, Spawns.place(course.spleef().maxPlayers(), List.of(), floor).size());
    }

    @Test void failedWriteDoesNotAdvanceTheRestoreCursor() throws Exception {
        FakeWorld w = new FakeWorld();
        w.fill(0, 64, 0, 1, 1, "minecraft:snow_block");
        var floor = FloorTemplate.scan(REGION, SNOW, w);
        var cursor = new FloorTemplate.Cursor();
        assertThrows(IllegalStateException.class, () -> floor.restore((x,y,z,data) -> { throw new IllegalStateException(); }, cursor, 2));
        assertEquals(0, cursor.written());
        assertTrue(floor.restore(w, cursor, 4));
        assertEquals(4, w.writes);
    }

    @Test void incrementalScanMatchesTheSnapshotAtOneReadPerStep() throws Exception {
        FakeWorld w = new FakeWorld();
        w.fill(0, 64, 0, 4, 4, "minecraft:snow_block");
        var scan = new FloorTemplate.Scan(REGION, SNOW, w);
        FloorTemplate result = null;
        for (long step = 0; result == null && step < REGION.volume() + 100; step++) result = scan.step(1);
        assertEquals(FloorTemplate.scan(REGION, SNOW, w), result);
    }

    @Test void spawns_cycleTheAdminsPoints_orSpreadOnTheTopLayer() throws Exception {
        FakeWorld w = new FakeWorld();
        w.fill(0, 64, 0, 14, 14, "minecraft:snow_block");
        FloorTemplate t = FloorTemplate.scan(REGION, SNOW, w);
        List<Course.Exit> two = List.of(new Course.Exit(new Vec(1, 65, 1), 0, 0), new Course.Exit(new Vec(9, 65, 9), 90, 0));
        List<Course.Exit> placed = Spawns.place(3, two, t);
        assertEquals(two, placed.subList(0, 2));
        assertEquals(3, new HashSet<>(placed).size());
        List<Course.Exit> circle = Spawns.place(4, List.of(), t);
        assertEquals(4, circle.size());
        Set<String> distinct = new HashSet<>();
        for (Course.Exit e : circle) {
            assertTrue(t.floor((int) Math.floor(e.feet().x()), 64, (int) Math.floor(e.feet().z())), "stands over a floor block");
            assertEquals(65, e.feet().y());
            assertEquals(0.5, e.feet().x() - Math.floor(e.feet().x()), 1e-9);
            distinct.add(e.feet().toString());
            // looks at the middle (7.5, 7.5): the view direction points from the spawn towards it
            double yaw = Math.toRadians(e.yaw());
            double lx = -Math.sin(yaw), lz = Math.cos(yaw);
            double dx = 7.5 - e.feet().x(), dz = 7.5 - e.feet().z();
            assertTrue(lx * dx + lz * dz > 0, "faces the middle: " + e);
        }
        assertEquals(4, distinct.size());
        assertEquals(new Vec(7.5, 65, 7.5), Spawns.place(1, List.of(), t).get(0).feet());
    }
}
