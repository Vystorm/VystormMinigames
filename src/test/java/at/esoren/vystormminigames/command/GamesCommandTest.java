package at.esoren.vystormminigames.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import Vystorm.vystorm_core.commands.CommandRegistration;
import Vystorm.vystorm_core.commands.CommandTesting;
import Vystorm.vystorm_core.lang.Lang;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Crossing;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.rules.CourseProtection;
import at.esoren.vystormminigames.ui.CourseMenu;
import at.esoren.vystormminigames.ui.FakeHost;
import at.esoren.vystormminigames.ui.Host;
import at.esoren.vystormminigames.ui.SetupWand;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** Exercises games commands with a fake host. Any thread. */
public class GamesCommandTest {
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    FakeHost host;
    GamesCommand command;

    @BeforeEach void setUp() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
        host = new FakeHost(dir);
        command = new GamesCommand(host);
    }

    @AfterEach void tearDown() {
        bukkit.close();
        Feature.Switches.apply(null);
    }

    public static Player admin(Vec feet, float yaw) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.hasPermission(anyString())).thenReturn(true);
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, feet.x(), feet.y(), feet.z(), yaw, 0));
        when(player.getName()).thenReturn("Admin");
        return player;
    }

    @Test void everyCommand_answersTheOffMessageWhenItsSwitchIsOff() throws Exception {
        Lang lang = Lang.create("VystormMinigames", Map.of("en", Files.readString(Path.of("src/main/resources/lang/en.yml"))));
        CommandRegistration registration = CommandTesting.detached(EventStageTesting.plugin("VystormMinigames"), lang, GamesCommand.spec(command));
        // since 0.2.0 the shared commands follow every playable mode: all of them off here (spleef too since 0.3.0)
        Feature.Switches.apply(Feature.Switches.without(Feature.PARKOUR, Feature.ELYTRA, Feature.SPLEEF, Feature.ICEBALL, Feature.LEADERBOARDS));
        List<String[]> calls = List.of(new String[]{}, new String[]{"play", "a"}, new String[]{"leave"}, new String[]{"reset"},
                new String[]{"top", "a"}, new String[]{"create", "a", "parkour"}, new String[]{"edit", "a"}, new String[]{"wand"},
                new String[]{"gate", "add", "start"}, new String[]{"gate", "remove", "1"}, new String[]{"region"}, new String[]{"floor", "60"}, new String[]{"exit"},
                new String[]{"open", "a"}, new String[]{"close", "a"}, new String[]{"delete", "a"}, new String[]{"test", "a"});
        for (String[] args : calls) {
            host.said.clear();
            registration.execute(admin(Vec.ZERO, 0), "games", args);
            assertEquals(List.of("feature-off"), host.said, String.join(" ", args));
        }
        assertFalse(GamesCommand.spec(command).children().get("play").visibleTo(null), "hidden while its switch is off");
        assertFalse(GamesCommand.spec(command).children().get("top").visibleTo(null));
        Feature.Switches.apply(Feature.Switches.without(Feature.LEADERBOARDS));
        assertTrue(GamesCommand.spec(command).children().get("play").visibleTo(null), "play follows only its own switch");
        assertFalse(GamesCommand.spec(command).children().get("top").visibleTo(null), "top follows the leaderboard switch");
        host.said.clear();
        registration.execute(admin(Vec.ZERO, 0), "games", new String[]{"top", "a"});
        assertEquals(List.of("feature-off"), host.said);
    }

    @Test void reload_readsAHandWrittenCourse_evenWithTheSwitchesOff_andTellsWhatChanged() throws Exception {
        Lang lang = Lang.create("VystormMinigames", Map.of("en", Files.readString(Path.of("src/main/resources/lang/en.yml"))));
        CommandRegistration registration = CommandTesting.detached(EventStageTesting.plugin("VystormMinigames"), lang, GamesCommand.spec(command));
        Course hand = new Course("hand", "Hand", Mode.PARKOUR, "world", Vec.ZERO, new Vec(5, 5, 5), 0);
        Files.createDirectories(dir.resolve("courses"));
        Files.writeString(dir.resolve("courses/hand.yml"), at.esoren.vystormminigames.course.CourseStore.text(hand));
        Feature.Switches.apply(Feature.Switches.without(Feature.PARKOUR, Feature.LEADERBOARDS));
        registration.execute(admin(Vec.ZERO, 0), "games", new String[]{"reload"});
        assertEquals(List.of("reload.done"), host.said);
        assertTrue(host.courses.get("hand").isPresent());

        Files.writeString(dir.resolve("courses/hand.yml"), Files.readString(dir.resolve("courses/hand.yml")).replace("any-order: false", "any-order: true"));
        Files.writeString(dir.resolve("courses/bad.yml"), "id: bad\n\tname: x\n");
        host.said.clear();
        command.reload(admin(Vec.ZERO, 0));
        assertEquals(List.of("reload.done", "reload.changed", "reload.broken"), host.said);
        assertEquals(2, host.courses.get("hand").orElseThrow().layoutVersion());
        assertTrue(GamesCommand.spec(command).children().get("reload").visibleTo(null), "reload follows no switch");
    }

    @Test void deletionRequiresTheRequestedCourseAndCompletionUsesAccess() throws Exception {
        Player p = admin(Vec.ZERO, 0);
        command.create(p, "draft", "parkour", "world");
        command.create(p, "other", "spleef", "world");
        Lang lang = Lang.create("VystormMinigames", Map.of("en", Files.readString(Path.of("src/main/resources/lang/en.yml"))));
        var tree = CommandTesting.detached(EventStageTesting.plugin("VystormMinigames"), lang, GamesCommand.spec(command));
        tree.execute(p, "games", new String[]{"delete", "draft"});
        assertTrue(host.courses.exists("draft"));
        tree.execute(p, "games", new String[]{"delete", "other", "confirm"});
        assertTrue(host.courses.exists("other"));
        tree.execute(p, "games", new String[]{"delete", "draft", "confirm"});
        assertFalse(host.courses.exists("draft"));
        assertTrue(tree.fixedAliases().contains("vminigames"));
        assertFalse(tree.suggest(p, "games", new String[]{"create", "a", ""}).contains("minecart"));
        Feature.Switches.apply(Feature.Switches.without(Feature.ELYTRA));
        assertFalse(tree.suggest(p, "games", new String[]{"create", "a", ""}).contains("elytra"));
        assertTrue(tree.suggest(p, "games", new String[]{"join", ""}).contains("other"));
        when(p.hasPermission(Host.ADMIN)).thenReturn(false);
        assertFalse(tree.suggest(p, "games", new String[]{"join", ""}).contains("other"));
        assertFalse(tree.suggest(p, "games", new String[]{"play", ""}).contains("other"));
    }

    @Test void commandTree_hasNoNameConflictsInSevenLanguages() throws Exception {
        Map<String, String> texts = new java.util.HashMap<>();
        for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) texts.put(code, Files.readString(Path.of("src/main/resources/lang/" + code + ".yml")));
        CommandRegistration registration = CommandTesting.detached(EventStageTesting.plugin("VystormMinigames"), Lang.create("VystormMinigames", texts), GamesCommand.spec(command));
        assertEquals(List.of(), registration.conflicts());
    }

    @Test void create_rejectsBadIdsDuplicatesAndUnavailableModes() {
        Player admin = admin(Vec.ZERO, 0);
        for (String bad : List.of("Bad", "a b", "x".repeat(33), "../a")) {
            host.said.clear();
            command.create(admin, bad, "parkour", "world");
            assertEquals(List.of("create.bad-id"), host.said, bad);
        }
        host.said.clear();
        command.create(admin, "sky", "parkour", "world");
        assertEquals(List.of("create.done"), host.said);
        assertTrue(host.courses.get("sky").isPresent());
        assertEquals(Course.State.DRAFT, host.courses.get("sky").get().state());
        host.said.clear();
        command.create(admin, "sky", "parkour", "world");
        assertEquals(List.of("create.exists"), host.said);
        host.said.clear();
        command.create(admin, "arena", "spleef", "world");
        assertEquals(List.of("spleef.created"), host.said, "spleef arenas since 0.3.0, with the arena's own next steps");
        assertEquals(at.esoren.vystormminigames.course.Rules.spleefArena(), host.courses.get("arena").orElseThrow().rules());
        host.said.clear();
        command.create(admin, "rails", "minecart", "world");
        assertEquals(List.of("create.mode-unavailable"), host.said);
    }

    @Test void create_elytra_makesAnElytraCourseWithGlidingAllowedAndStartByCommand() {
        Player admin = admin(Vec.ZERO, 0);
        command.create(admin, "wings", "elytra", "world");
        assertEquals(List.of("create.done"), host.said);
        Course wings = host.courses.get("wings").orElseThrow();
        assertEquals(Mode.ELYTRA, wings.mode());
        assertEquals(at.esoren.vystormminigames.course.Rules.elytraCourse().with("restartOnStart", false), wings.rules());
        assertTrue(wings.rules().elytra());
        assertFalse(wings.rules().startByWalking(), "an elytra run starts at the launch point, never by flying in with an own elytra");
    }

    @Test void parkourOff_elytraCourseStillWorks_parkourCourseAnswersOff() throws Exception {
        Player admin = admin(Vec.ZERO, 0);
        command.create(admin, "wings", "elytra", "world");
        command.create(admin, "jump", "parkour", "world");
        Feature.Switches.apply(Feature.Switches.without(Feature.PARKOUR));
        host.said.clear();
        command.edit(admin, "wings");
        assertEquals(List.of("edit.done"), host.said, "elytra course editable");
        host.said.clear();
        command.edit(admin, "jump");
        assertEquals(List.of("feature-off"), host.said, "parkour course follows the parkour switch");
        host.said.clear();
        command.create(admin, "jump2", "parkour", "world");
        assertEquals(List.of("feature-off"), host.said);
        host.said.clear();
        command.wand(admin);
        assertEquals(List.of("wand.given"), host.said, "the wand serves every mode");
        host.said.clear();
        command.play(admin, "jump");
        assertEquals(List.of("feature-off"), host.said);
        Feature.Switches.apply(Feature.Switches.without(Feature.ELYTRA));
        host.said.clear();
        command.edit(admin, "wings");
        assertEquals(List.of("feature-off"), host.said);
        assertEquals(at.esoren.vystormminigames.run.RunManager.StartResult.FEATURE_OFF,
                host.runs.start(admin.getUniqueId(), host.courses.get("wings").orElseThrow(), at.esoren.vystormminigames.run.RunManager.StartCause.COMMAND));
    }

    @Test void gateAdd_tooCloseToThePreviousGate_isRefusedWithAReason() {
        Player first = admin(new Vec(0.5, 64, 0.5), 180);
        command.create(first, "c", "parkour", "world");
        command.gateAdd(first, "start", null, null, null);
        assertEquals(1, host.courses.get("c").orElseThrow().gates().size());
        Player near = admin(new Vec(0.5, 64, 0.3), 180);
        UUID same = first.getUniqueId();
        when(near.getUniqueId()).thenReturn(same);
        host.said.clear();
        command.gateAdd(near, "checkpoint", "wall", 3.0, 3.0);
        assertEquals(List.of("gate.too-close"), host.said);
        assertEquals(1, host.courses.get("c").orElseThrow().gates().size());
        SetupWand.AddResult refused = SetupWand.addGate(host.courses.get("c").orElseThrow(), Gate.Kind.CHECKPOINT,
                new SetupWand.ShapeSpec(SetupWand.ShapeKind.WALL, 3, 3), new Vec(0.5, 64, 0.3), 180, 0);
        assertEquals("gate.too-close", refused.refusal());
        assertEquals(List.of("n", 0, "distance", "0.2", "min", 1.0), List.of(refused.args()));
    }

    @Test void exit_isStoredWhereTheAdminStands_notAtStart_clearGoesBackToTheStartSpawn() {
        Player first = admin(new Vec(0.5, 64, 0.5), 180);
        command.create(first, "c", "parkour", "world");
        command.gateAdd(first, "start", null, null, null);
        UUID same = first.getUniqueId();
        Player atStart = admin(new Vec(0.5, 64, 1.5), 180);
        when(atStart.getUniqueId()).thenReturn(same);
        host.said.clear();
        int layout = host.courses.get("c").orElseThrow().layoutVersion();
        command.exit(atStart, null);
        assertEquals(List.of("exit.at-start"), host.said, "an exit point at START would start the next run at once");
        assertTrue(host.courses.get("c").orElseThrow().exit().isEmpty());
        Player away = admin(new Vec(6.5, 64, 9.5), 90);
        when(away.getUniqueId()).thenReturn(same);
        host.said.clear();
        command.exit(away, null);
        assertEquals(List.of("exit.done"), host.said);
        assertEquals(new at.esoren.vystormminigames.course.Course.Exit(new Vec(6.5, 64, 9.5), 90f, 0f), host.courses.get("c").orElseThrow().exit().orElseThrow());
        assertEquals(layout, host.courses.get("c").orElseThrow().layoutVersion(), "no new leaderboard for an exit point");
        host.said.clear();
        command.exit(away, "clear");
        assertEquals(List.of("exit.cleared"), host.said);
        assertTrue(host.courses.get("c").orElseThrow().exit().isEmpty());
    }

    @Test void wallGate_lookingNorth_hasNormalTowardsNegativeZ() {
        GateShape shape = SetupWand.shape(new SetupWand.ShapeSpec(SetupWand.ShapeKind.WALL, 4, 3), new Vec(5.5, 64, 5.5), 180f);
        GateShape.PlaneBox wall = assertInstanceOf(GateShape.PlaneBox.class, shape);
        assertEquals(new Vec(0, 0, -1), wall.normal());
        assertEquals(2, wall.halfWidth());
        assertEquals(1.5, wall.halfHeight());
        assertEquals(new Vec(5.5, 65.5, 5.5), wall.centre());
        assertEquals(new Vec(1, 0, 0), SetupWand.facing(-90f), "east");
        assertEquals(new Vec(-1, 0, 0), SetupWand.facing(90f), "west");
        assertEquals(new Vec(0, 0, 1), SetupWand.facing(10f), "south");
        assertEquals(new Vec(0, 0, -1), SetupWand.facing(-170f), "north from the other side");
    }

    @Test void startSpawnPoint_is05mBeforeThePlane_andWalkingOnCrossesIt() {
        Course course = new Course("s", "S", Mode.PARKOUR, "world", Vec.ZERO, Vec.ZERO, 0);
        SetupWand.AddResult result = SetupWand.addGate(course, Gate.Kind.START, null, new Vec(5.5, 64, 5.2), 180f, 0f);
        Gate start = result.gates().get(0);
        GateShape.PlaneBox wall = (GateShape.PlaneBox) start.shape();
        double along = start.respawn().minus(wall.centre()).dot(wall.normal());
        assertEquals(-0.5, along, 1e-9, "0.5 m before the plane");
        assertEquals(64, start.respawn().y(), 1e-9);
        Vec from = start.respawn();
        Vec to = from.plus(new Vec(0, 0, -1));
        assertTrue(Crossing.plane(start.shape(), from, to).isPresent(), "a player put there and walking on starts the run");
        Gate checkpoint = SetupWand.addGate(course(result), Gate.Kind.CHECKPOINT, new SetupWand.ShapeSpec(SetupWand.ShapeKind.WALL, 3, 3), new Vec(5.5, 64, 0.2), 180f, 0f).gates().get(1);
        assertEquals(0.5, checkpoint.respawn().minus(((GateShape.PlaneBox) checkpoint.shape()).centre()).dot(new Vec(0, 0, -1)), 1e-9, "checkpoint spawn after its plane");
    }

    private static Course course(SetupWand.AddResult result) {
        Course c = new Course("s", "S", Mode.PARKOUR, "world", Vec.ZERO, Vec.ZERO, 0);
        c.gates(result.gates());
        return c;
    }

    @Test void togglingATimingRule_bumpsTheLayoutVersion_hidePlayersDoesNot() throws Exception {
        command.create(admin(Vec.ZERO, 0), "t", "parkour", "world");
        int v = host.courses.get("t").orElseThrow().layoutVersion();
        assertFalse(CourseMenu.setRule(host, "t", "hidePlayers", true));
        assertEquals(v, host.courses.get("t").orElseThrow().layoutVersion());
        assertTrue(CourseMenu.setRule(host, "t", "pearls", true));
        assertEquals(v + 1, host.courses.get("t").orElseThrow().layoutVersion());
        assertEquals(v + 1, host.boards.layoutVersion("t"), "a new leaderboard list");
        assertFalse(CourseMenu.setRule(host, "t", "timeLimitSeconds", 90));
        assertEquals(v + 1, host.courses.get("t").orElseThrow().layoutVersion());
    }

    @Test void protection_nonAdminBreakInsideTheRegionIsDeniedAtProtect_adminInEditModeIsAllowed() {
        Player stranger = admin(Vec.ZERO, 0);
        when(stranger.hasPermission(Host.ADMIN)).thenReturn(false);
        Player editor = admin(Vec.ZERO, 0);
        Player notEditing = admin(Vec.ZERO, 0);
        host.wand.edit(editor.getUniqueId(), "a");
        host.wand.edit(notEditing.getUniqueId(), "b");
        List<String> told = new ArrayList<>(), acted = new ArrayList<>();
        Plugin plugin = EventStageTesting.plugin("VystormMinigames");
        CourseProtection protection = new CourseProtection(plugin,
                at -> at.getX() >= 0 && at.getX() <= 10 ? Optional.of("a") : Optional.empty(),
                (p, id) -> p.hasPermission(Host.ADMIN) && host.wand.editing(p.getUniqueId(), id), (p, key) -> told.add(key));
        EventStageTesting stages = EventStageTesting.detached();
        stages.handle(EventStageTesting.plugin("AnotherPlugin"), BlockBreakEvent.class, EventStage.ACT, e -> acted.add("act"));
        protection.register(stages.stages());

        assertTrue(stages.fire(new BlockBreakEvent(block(5), stranger)).isCancelled());
        assertEquals(List.of(), acted, "denied before any feature acts");
        assertEquals(List.of("protect.denied"), told);
        assertTrue(stages.fire(new BlockBreakEvent(block(5), notEditing)).isCancelled(), "an admin editing another course");
        assertFalse(stages.fire(new BlockBreakEvent(block(5), editor)).isCancelled(), "admin in edit mode");
        assertFalse(stages.fire(new BlockBreakEvent(block(50), stranger)).isCancelled(), "outside every course");
    }

    // ------------------------------------------------------------------ elytra setup (step 2)

    /** One admin for all elytra setup tests; {@link #looking} moves them. */
    Player elytraAdmin;

    Player looking(Vec feet, float yaw, float pitch) {
        if (elytraAdmin == null) elytraAdmin = admin(feet, yaw);
        World world = elytraAdmin.getWorld();
        when(elytraAdmin.getLocation()).thenReturn(new Location(world, feet.x(), feet.y(), feet.z(), yaw, pitch));
        return elytraAdmin;
    }

    @Test void open_anElytraCourseWithNothingToGlideWith_isRefusedWithTheFix_andStaysADraft() throws Exception {
        Player admin = looking(new Vec(0.5, 100, 10), 0, 0);
        wings(admin);
        command.gateAdd(looking(new Vec(0.5, 100, 90), 0, 0), "finish", null, null, null);
        host.courses.update("wings", c -> { c.region(new Vec(-30, 60, -30), new Vec(30, 140, 120)); c.elytra(c.elytra().with("courseElytra", false)); });
        host.said.clear();
        command.state(admin, "wings", Course.State.OPEN);
        assertEquals(List.of("state.no-glider"), host.said);
        assertEquals(Course.State.DRAFT, host.courses.get("wings").orElseThrow().state());
        host.courses.update("wings", c -> c.elytra(c.elytra().with("courseElytra", true)));
        host.said.clear();
        command.state(admin, "wings", Course.State.OPEN);
        assertEquals(List.of("state.open"), host.said, "control: with the course elytra it opens");
    }

    @Test void start_onAnOpenElytraCourseThatLostItsGlider_isRefused() throws Exception {
        Player admin = looking(new Vec(0.5, 100, 10), 0, 0);
        wings(admin);
        command.gateAdd(looking(new Vec(0.5, 100, 90), 0, 0), "finish", null, null, null);
        host.courses.update("wings", c -> { c.region(new Vec(-30, 60, -30), new Vec(30, 140, 120)); c.state(Course.State.OPEN); c.elytra(c.elytra().with("courseElytra", false)); });
        host.said.clear();
        command.play(admin, "wings");
        assertEquals(List.of("start.no_glider"), host.said);
        assertTrue(host.runs.run(admin.getUniqueId()).isEmpty());
    }

    @Test void everyStartResult_hasATextInSevenLanguages() throws Exception {
        for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
            org.bukkit.configuration.file.YamlConfiguration lang = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(Path.of("src/main/resources/lang/" + code + ".yml").toFile());
            for (at.esoren.vystormminigames.run.RunManager.StartResult r : at.esoren.vystormminigames.run.RunManager.StartResult.values()) {
                if (r == at.esoren.vystormminigames.run.RunManager.StartResult.FEATURE_OFF) continue; // answered with feature-off
                String key = "start." + r.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
                assertFalse(lang.getString(key, "").isBlank(), code + " " + key);
            }
            for (String key : List.of("state.no-glider", "course.no-glider")) assertFalse(lang.getString(key, "").isBlank(), code + " " + key);
        }
    }

    /** An elytra course with START at z = 10 (admin standing at z = 10) and one ring at z = 50, edited by the admin. */
    Course wings(Player admin) {
        command.create(admin, "wings", "elytra", "world");
        command.gateAdd(looking(new Vec(0.5, 100, 10), 0, 0), "start", null, null, null);
        command.gateAdd(looking(new Vec(0.5, 100, 50), 0, 0), "checkpoint", null, null, null);
        host.said.clear();
        return host.courses.get("wings").orElseThrow();
    }

    @Test void elytraGates_areRingsOfRadius4_facingTheLook_newRingsBoostByDefault() {
        Player admin = looking(new Vec(0.5, 100, 10), 0, 0);
        Course c = wings(admin);
        assertInstanceOf(GateShape.Ring.class, c.gates().get(0).shape());
        assertEquals(4, ((GateShape.Ring) c.gates().get(1).shape()).radius());
        assertEquals(at.esoren.vystormminigames.course.Boost.NONE, c.gates().get(0).boost(), "the start ring does not boost");
        assertEquals(at.esoren.vystormminigames.course.Boost.DEFAULT, c.gates().get(1).boost());
        command.gateAdd(looking(new Vec(0.5, 100, 90), 30, -20), "checkpoint", null, null, null);
        Vec n = ((GateShape.Ring) host.courses.get("wings").orElseThrow().gates().get(2).shape()).normal();
        Vec look = Gate.look(30, -20);
        assertEquals(0, n.minus(look).length(), 1e-6, "the normal follows yaw 30 and pitch -20");
        command.gateAdd(looking(new Vec(0.5, 100, 130), 0, 5), "checkpoint", null, null, null);
        assertEquals(0, ((GateShape.Ring) host.courses.get("wings").orElseThrow().gates().get(3).shape()).normal().y(), 1e-12, "pitch 5 is level");
    }

    @Test void ringBoost_storesKindAndStrength_andBumpsTheLayout() throws Exception {
        Player admin = looking(new Vec(0.5, 100, 10), 0, 0);
        int version = wings(admin).layoutVersion();
        command.ringBoost(admin, 1, "look", 0.5);
        assertEquals(List.of("ring.boost-set"), host.said);
        Course c = host.courses.get("wings").orElseThrow();
        assertEquals(new at.esoren.vystormminigames.course.Boost(at.esoren.vystormminigames.course.Boost.Kind.LOOK, 0.5), c.gates().get(1).boost());
        assertEquals(version + 1, c.layoutVersion());
        host.said.clear();
        command.ringBoost(admin, 7, "facing", 0.3);
        assertEquals(List.of("gate.no-such"), host.said);
        Lang lang = Lang.create("VystormMinigames", Map.of("en", Files.readString(Path.of("src/main/resources/lang/en.yml"))));
        CommandRegistration registration = CommandTesting.detached(EventStageTesting.plugin("VystormMinigames"), lang, GamesCommand.spec(command));
        host.said.clear();
        registration.execute(admin, "games", new String[]{"ring", "boost", "1", "facing", "3"});
        assertFalse(host.said.contains("ring.boost-set"), "strength 3 is refused by the argument range");
        assertEquals(0.5, host.courses.get("wings").orElseThrow().gates().get(1).boost().strength());
        command.create(admin, "jump", "parkour", "world");
        host.said.clear();
        command.ringBoost(admin, 0, "facing", 0.3);
        assertEquals(List.of("ring.not-elytra"), host.said);
    }

    @Test void launch_behindTheStartPlane_isStored_pastItRefused() {
        Player admin = looking(new Vec(0.5, 100, 10), 0, 0);
        wings(admin);
        command.launch(looking(new Vec(0.5, 104, -20), 0, 10));
        assertEquals(List.of("launch.done"), host.said);
        Gate start = host.courses.get("wings").orElseThrow().start();
        assertEquals(new Vec(0.5, 104, -20), start.respawn());
        assertEquals(10f, start.pitch());
        host.said.clear();
        command.launch(looking(new Vec(0.5, 100, 9.8), 0, 0));
        assertEquals(List.of("launch.past-start"), host.said, "0.2 m before the plane is too close");
        host.said.clear();
        command.launch(looking(new Vec(0.5, 100, 30), 0, 0));
        assertEquals(List.of("launch.past-start"), host.said);
        assertEquals(new Vec(0.5, 104, -20), host.courses.get("wings").orElseThrow().start().respawn());
    }

    private static Block block(int x) {
        Block block = mock(Block.class);
        when(block.getLocation()).thenReturn(new Location(null, x, 64, 0));
        return block;
    }
}
