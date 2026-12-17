package at.esoren.vystormminigames.rules;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.CourseRegistry;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.CourseStore;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.run.RunEvents;
import at.esoren.vystormminigames.run.RunManager;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.PlayerState;
import at.esoren.vystormminigames.session.Sessions;
import at.esoren.vystormminigames.session.SnapshotStore;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** One test per decision: a runner under the classic rules, a runner under the opposite setting, a non-runner. */
class RuleGuardTest {
    final UUID classic = UUID.randomUUID(), opposite = UUID.randomUUID(), outsider = UUID.randomUUID();
    final Rules open = Rules.classic().with("elytra", true).with("fireworks", true).with("pearls", true)
            .with("damage", Rules.Damage.ON).with("pvp", true).with("interactRedstone", true).with("allowedCommands", List.of("msg", "/spawn"));
    final Map<UUID, Rules> rules = Map.of(classic, Rules.classic(), opposite, open);
    final RuleGuard guard = new RuleGuard(id -> Optional.ofNullable(rules.get(id)));

    @Test void glide() {
        assertFalse(guard.glide(classic));
        assertTrue(guard.glide(opposite));
        assertTrue(guard.glide(outsider));
    }

    @Test void firework() {
        assertFalse(guard.firework(classic));
        assertTrue(guard.firework(opposite));
        assertTrue(guard.firework(outsider));
    }

    @Test void effect() {
        for (String foreign : List.of("BEACON", "CONDUIT", "POTION_SPLASH", "AREA_EFFECT_CLOUD", "ARROW", "TOTEM", "ATTACK", "COMMAND", "PLUGIN")) {
            assertFalse(guard.effect(classic, foreign, false), foreign);
            assertFalse(guard.effect(opposite, foreign, false), foreign);
            assertTrue(guard.effect(outsider, foreign, false), foreign);
        }
        assertFalse(guard.effect(classic, "MILK", false), "milk clearing course effects is refused");
        assertTrue(guard.effect(classic, "POTION_DRINK", false), "a potion from the kit");
        assertTrue(guard.effect(classic, "FOOD", false), "food from the kit");
        assertTrue(guard.effect(classic, "PLUGIN", true), "our own fixed effects");
        assertTrue(guard.effect(outsider, "MILK", false));
    }

    @Test void teleport() {
        assertFalse(guard.teleport(classic, "ENDER_PEARL"));
        assertFalse(guard.teleport(classic, "CHORUS_FRUIT"));
        assertTrue(guard.teleport(opposite, "ENDER_PEARL"));
        assertTrue(guard.teleport(opposite, "CHORUS_FRUIT"));
        assertTrue(guard.teleport(classic, "PLUGIN"), "other teleports are the run engine's business");
        assertTrue(guard.teleport(outsider, "ENDER_PEARL"));
    }

    @Test void damage() {
        assertFalse(guard.damage(classic, "FALL"));
        assertFalse(guard.damage(classic, "LAVA"));
        assertTrue(guard.damage(opposite, "LAVA"));
        UUID fall = UUID.randomUUID();
        RuleGuard fallOnly = new RuleGuard(id -> id.equals(fall) ? Optional.of(Rules.classic().with("damage", Rules.Damage.FALL_ONLY)) : Optional.empty());
        assertTrue(fallOnly.damage(fall, "FALL"));
        assertFalse(fallOnly.damage(fall, "ENTITY_ATTACK"));
        assertTrue(guard.damage(outsider, "LAVA"));
    }

    @Test void pvp() {
        assertFalse(guard.pvp(outsider, classic), "hitting a runner on a course without PvP");
        assertFalse(guard.pvp(classic, outsider), "a runner hitting out");
        assertTrue(guard.pvp(opposite, opposite));
        assertFalse(guard.pvp(opposite, classic), "both must allow it");
        assertTrue(guard.pvp(outsider, UUID.randomUUID()));
    }

    @Test void mount() {
        assertFalse(guard.mount(classic));
        assertFalse(guard.mount(opposite), "always refused");
        assertTrue(guard.mount(outsider));
    }

    @Test void command() {
        assertFalse(guard.command(classic, "spawn"));
        assertTrue(guard.command(classic, "games"), "own command always works");
        assertTrue(guard.command(opposite, "msg"));
        assertTrue(guard.command(opposite, "spawn"), "allow list entries may have a slash");
        assertFalse(guard.command(opposite, "tp"));
        assertTrue(guard.command(outsider, "tp"));
        assertEquals("tp", RuleListeners.label("/minecraft:TP Steve"));
        assertEquals("games", RuleListeners.label("/games leave"));
    }

    @Test void interact() {
        assertFalse(guard.interact(classic, "STONE_BUTTON"));
        assertFalse(guard.interact(classic, "LEVER"));
        assertTrue(guard.interact(classic, "OAK_PRESSURE_PLATE"));
        assertTrue(guard.interact(classic, "OAK_DOOR"));
        assertFalse(guard.interact(classic, "CHEST"));
        assertTrue(guard.interact(opposite, "STONE_BUTTON"));
        assertTrue(guard.interact(opposite, "LEVER"));
        assertFalse(guard.interact(opposite, "BARREL"), "containers never");
        assertTrue(guard.interact(outsider, "CHEST"));
    }

    @Test void dropOrMove() {
        assertFalse(guard.dropOrMove(classic));
        assertFalse(guard.dropOrMove(opposite));
        assertTrue(guard.dropOrMove(outsider));
    }

    @Test void flightAndGameMode() {
        assertFalse(guard.flight(classic));
        assertFalse(guard.flight(opposite));
        assertTrue(guard.flight(outsider));
        assertFalse(guard.gameMode(classic));
        assertFalse(guard.gameMode(opposite));
        assertTrue(guard.gameMode(outsider));
    }

    // ------------------------------------------------------------------ rules changed during a run

    @TempDir Path dir;

    @Test void rulesChangedDuringRun_runDoesNotCount() throws Exception {
        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
            AtomicLong clock = new AtomicLong(1_000_000_000L);
            Leaderboards boards = new Leaderboards();
            Sessions sessions = new Sessions(new SnapshotStore(dir));
            Map<UUID, PlayerPort> ports = new HashMap<>();
            RunManager runs = new RunManager(clock::get, sessions, boards, id -> ports.computeIfAbsent(id, k -> new NullPort()));
            List<Event> events = new ArrayList<>();
            runs.events(events::add);
            CourseRegistry registry = new CourseRegistry(new CourseStore(dir, line -> {}), runs, boards);
            Course course = new Course("c", "C", Mode.PARKOUR, "world", new Vec(0, 60, -5), new Vec(60, 80, 5), 61);
            course.gates(List.of(
                    new Gate(0, Gate.Kind.START, new GateShape.PlaneBox(new Vec(10, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(9.5, 64, 0), 0, 0, ""),
                    new Gate(1, Gate.Kind.FINISH, new GateShape.PlaneBox(new Vec(20, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(20.5, 64, 0), 0, 0, "")));
            course.state(Course.State.OPEN);
            registry.add(course);
            runs.courses(registry::all);
            UUID runner = UUID.randomUUID();
            clock.addAndGet(50_000_000L);
            runs.move(runner, new Vec(9.8, 64, 0), new Vec(10.2, 64, 0));
            assertTrue(runs.run(runner).isPresent());
            int version = course.layoutVersion();

            registry.update("c", c -> c.rules(c.rules().with("hidePlayers", true)));
            assertTrue(runs.run(runner).isPresent(), "a rule that does not affect times keeps the run");

            registry.update("c", c -> c.rules(c.rules().with("pearls", true)));

            assertFalse(registry.publish("c"));
            assertFalse(course.rules().pearls());
            assertTrue(registry.editable("c").orElseThrow().rules().pearls());
            for (int i = 0; i < 21; i++) {
                clock.addAndGet(50_000_000L);
                runs.move(runner, new Vec(10.2 + i * .5, 64, 0), new Vec(10.7 + i * .5, 64, 0));
            }
            assertTrue(runs.run(runner).isEmpty());
            assertEquals(1, boards.size("c"));
            assertTrue(registry.publish("c"));
            assertTrue(course.rules().pearls());
            assertEquals(version + 1, boards.layoutVersion("c"));
            assertEquals(1, boards.previous("c").size());
            assertTrue(boards.top("c", 10).isEmpty());
            assertFalse(sessions.active(runner));
        }
    }

    static final class NullPort implements PlayerPort {
        String marker;
        @Override public PlayerState capture() { return PlayerState.empty(); }
        @Override public void apply(PlayerState state) {}
        @Override public void clearForRun() {}
        @Override public void giveKit(List<Map<String, Object>> kit) {}
        @Override public void stripKitItems() {}
        @Override public Optional<String> marker() { return Optional.ofNullable(marker); }
        @Override public void setMarker(String id) { marker = id; }
        @Override public void clearMarker() { marker = null; }
        @Override public void savePlayerData() {}
    }
}
