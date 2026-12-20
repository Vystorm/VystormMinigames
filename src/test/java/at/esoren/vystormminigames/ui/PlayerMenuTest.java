package at.esoren.vystormminigames.ui;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import at.esoren.vystormminigames.command.GamesCommand;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** The player menu's fallback for players without screens (no resource pack): a chest with one row per open course. */
class PlayerMenuTest {
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    FakeHost host;
    PlayerMenu menu;
    final UUID id = UUID.randomUUID();
    Player player;

    @BeforeEach void setUp() throws Exception {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
        host = new FakeHost(dir);
        menu = new PlayerMenu(host);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.hasPermission(anyString())).thenReturn(true);
        host.courses.add(course("sky", "Sky Run", Mode.PARKOUR, Course.State.OPEN));
        host.courses.add(course("wings", "Wings", Mode.ELYTRA, Course.State.OPEN));
        host.courses.add(course("draft", "Draft", Mode.PARKOUR, Course.State.DRAFT));
    }

    @AfterEach void tearDown() { bukkit.close(); }

    static Course course(String id, String name, Mode mode, Course.State state) {
        Course c = new Course(id, name, mode, "world", new Vec(0, 0, 0), new Vec(10, 10, 10), 0);
        c.gates(List.of(new Gate(0, Gate.Kind.START, new GateShape.TouchBox(new Vec(1, 1, 1), new Vec(2, 1.1, 2)), new Vec(1.5, 1, 1.5), 0f, 0f, ""),
                new Gate(1, Gate.Kind.FINISH, new GateShape.TouchBox(new Vec(8, 1, 8), new Vec(9, 1.1, 9)), new Vec(8.5, 1, 8.5), 0f, 0f, "")));
        if (mode == Mode.ELYTRA) c.elytra(c.elytra().with("courseElytra", true));
        c.state(state);
        return c;
    }

    @Test void withoutScreens_theFallbackOpensAChestOfTheOpenCourses_notChatLines() {
        host.boards.submit("sky", host.courses.get("sky").orElseThrow().layoutVersion(), id, "Runner", 21_735, 0, Map.of());
        menu.fallback(player);
        assertEquals(List.of("chest sky,wings"), host.opened, "open courses only, in the list order");
        assertEquals(List.of(), host.said, "no chat list when the chest opens");
        PlayerMenu.Entry sky = menu.entries(player).get(0);
        assertEquals("Sky Run", sky.name());
        assertEquals(Mode.PARKOUR, sky.mode());
        assertEquals(List.of("menu.best", "menu.players", "menu.play"), sky.lore());
        assertEquals(List.of("menu.no-best", "menu.players", "menu.play"), menu.entries(player).get(1).lore());
    }

    @Test void theChatListIsOnlyTheLastResort_whenNoChestCanOpen() {
        host.chestFails = true;
        menu.fallback(player);
        assertEquals("menu.chat-header", host.said.get(0));
        assertEquals(3, host.said.size(), "header and one line per open course");
    }

    @Test void aClickOnARow_startsThatCourse_aCourseClosedMeanwhileIsRefused() throws Exception {
        menu.play(player, "sky");
        assertEquals(List.of("start.armed"), host.said);
        host.runs.abort(id, at.esoren.vystormminigames.run.RunManager.AbortReason.LEFT);
        host.said.clear();
        host.courses.update("wings", c -> c.state(Course.State.CLOSED));
        menu.play(player, "wings");
        assertEquals(List.of("menu.gone"), host.said);
    }

    @Test void disabledModesDisappearAndAnOldClickCannotEnter() {
        var feature = at.esoren.vystormminigames.Feature.ELYTRA;
        try {
            at.esoren.vystormminigames.Feature.Switches.apply(at.esoren.vystormminigames.Feature.Switches.without(feature));
            assertEquals(List.of("sky"), menu.entries(player).stream().map(PlayerMenu.Entry::courseId).toList());
            menu.play(player, "wings");
            assertEquals(List.of("menu.gone"), host.said);
        } finally { at.esoren.vystormminigames.Feature.Switches.apply(null); }
    }

    @Test void watchingPlayersReceiveAClickableLeaveCommand() {
        Host watchingHost = mock(Host.class);
        var rounds = mock(at.esoren.vystormminigames.spleef.SpleefRounds.class);
        when(watchingHost.runs()).thenReturn(host.runs);
        when(watchingHost.spleef()).thenReturn(rounds);
        when(rounds.busy(id)).thenReturn(true);
        when(rounds.watchingNow(id)).thenReturn(true);
        when(watchingHost.text(player, "qol.stop-watching")).thenReturn("Stop watching");
        new PlayerMenu(watchingHost).chatActions(player);
        var message = org.mockito.ArgumentCaptor.forClass(net.kyori.adventure.text.Component.class);
        verify(player).sendMessage(message.capture());
        assertEquals(net.kyori.adventure.text.event.ClickEvent.runCommand("/games leave"), message.getValue().clickEvent());
    }

    @Test void noPackPageTwoKeepsCoursesPastSlot54Reachable() {
        var rows = java.util.stream.IntStream.range(0, 93)
                .mapToObj(n -> new PlayerMenu.Entry("c" + n, "Course " + n, Mode.PARKOUR, List.of())).toList();
        assertEquals(3, CourseChest.pages(rows));
        assertEquals("c54", CourseChest.page(rows, 1).get(9).courseId());
        assertEquals("c92", CourseChest.page(rows, 2).getLast().courseId());
    }

    @Test void leaderboardAndManagementSelectWithoutJoiningAndManageRequiresAdmin() {
        menu.select(player, PlayerMenu.View.BOARDS, "sky");
        assertEquals(List.of("top.header, top.empty"), host.opened);
        host.opened.clear();
        assertTrue(host.runs.run(id).isEmpty());
        menu.select(player, PlayerMenu.View.MANAGE, "draft");
        assertEquals("draft", host.wand.editing(id).orElseThrow());
        assertEquals(List.of("course draft"), host.opened);
        when(player.hasPermission(Host.ADMIN)).thenReturn(false);
        assertTrue(menu.entries(player, PlayerMenu.View.MANAGE).isEmpty());
        menu.select(player, PlayerMenu.View.MANAGE, "sky");
        assertEquals(List.of("course draft"), host.opened);
    }

    @Test void runButtonsFollowTheSessionAndLeaveWorksAfterPermissionIsRevoked() throws Exception {
        menu.play(player, "sky");
        var actions = menu.actions(player);
        assertEquals(List.of("reset", "leave-run"), actions.stream().map(PlayerMenu.Action::key).toList());
        menu.action(player, actions.getFirst());
        when(player.hasPermission(Host.PLAY)).thenReturn(false);
        var lang = Vystorm.vystorm_core.lang.Lang.create("VystormMinigames", Map.of("en",
                java.nio.file.Files.readString(Path.of("src/main/resources/lang/en.yml"))));
        var tree = Vystorm.vystorm_core.commands.CommandTesting.detached(
                Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.plugin("VystormMinigames"), lang,
                GamesCommand.spec(new GamesCommand(host)));
        tree.execute(player, "vminigames", new String[]{"leave"});
        assertTrue(menu.actions(player).isEmpty());
    }

    // Seen in the client: Core calls closeAndThen while the player still sits on the screen's seat, and the start
    // was refused with "Get out of the vehicle first".
    @Test void aClickInTheScreen_startsOneTickLater_whenTheScreenHasLetThePlayerOff() {
        when(player.isOnline()).thenReturn(true);
        menu.selectAfterScreen(player, PlayerMenu.View.PLAY, "sky");
        assertEquals(List.of(), host.said, "nothing starts inside the screen's click handler");
        host.tick();
        assertEquals(List.of("start.armed"), host.said);
    }

    @Test void aPlayerWhoLeftBeforeTheNextTick_startsNothing() {
        when(player.isOnline()).thenReturn(false);
        menu.selectAfterScreen(player, PlayerMenu.View.PLAY, "sky");
        host.tick();
        assertEquals(List.of(), host.said);
        assertTrue(host.runs.run(id).isEmpty());
    }

    @Test void theScreenShowsModeIconsAndTheQuietHudToggle_withoutTheClickHintOnEveryRow() {
        var doc = Vystorm.vystorm_core.panel.PanelTesting.render(menu.spec("Minigames"), player, null);
        String text = doc.toString();
        assertTrue(text.contains("minecraft:slime_ball"), text);
        assertTrue(text.contains("minecraft:elytra"), text);
        assertTrue(text.contains("menu.players"), text);
        assertFalse(text.contains("\"menu.play\""), "rows are clicked anyway; the hint stays in the chest only");
        assertNotNull(Vystorm.vystorm_core.panel.PanelTesting.find(doc, "hud"));
        assertEquals("minecraft:minecart", PlayerMenu.iconId(Mode.MINECART));
    }

    @Test void theCourseMenusTestRun_alsoWaitsOneTick() {
        when(player.isOnline()).thenReturn(true);
        new CourseMenu(host).testRunAfterScreen(player, "sky");
        assertEquals(List.of(), host.said);
        host.tick();
        assertEquals(List.of("start.armed"), host.said);
    }
}
