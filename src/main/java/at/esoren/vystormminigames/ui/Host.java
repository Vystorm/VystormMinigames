package at.esoren.vystormminigames.ui;

import at.esoren.vystormminigames.course.CourseRegistry;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.run.RunManager;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** What commands and menus need from the plugin; the plugin implements it, tests use a small fake. Server thread. */
public interface Host {
    String ADMIN = "vystormminigames.admin";
    String PLAY = "vystormminigames.play";

    CourseRegistry courses();
    RunManager runs();
    Leaderboards boards();
    SetupWand wand();

    /** Sends a language key of this plugin's bundle with placeholders (name, value, ...). */
    void say(CommandSender to, String key, Object... args);

    /** A language text as plain text in the receiver's language. */
    String text(CommandSender to, String key, Object... args);

    /** Whether a switch is on. */
    default boolean on(Feature feature) { return feature.on(); }

    /** Whether any game mode is on (commands and menus all modes share). */
    default boolean anyMode() { return Feature.anyMode(); }

    /** Starts a run and prepares the player (fixed effects, hidden players); tells the player the outcome. */
    RunManager.StartResult startRun(Player player, Course course, RunManager.StartCause cause);

    /**
     * Runs a task on the next server tick. A click in a Core screen calls {@code closeAndThen} before the screen has
     * closed, while the player still sits on the screen's seat; a run started there is refused as "in a vehicle".
     */
    default void nextTick(Runnable task) { task.run(); }

    /** Like {@link #nextTick(Runnable)}, on the player's thread (Folia: his region; not when he left). */
    default void nextTick(Player player, Runnable task) { nextTick(task); }

    /** Runs work for a player on his thread: at once when the current thread owns him (always outside Folia). */
    default void onPlayer(Player player, Runnable work) { work.run(); }

    void openPlayerMenu(Player player);

    /**
     * The player menu as a chest for players without screens (no resource pack): one item per entry, a click plays it
     * ({@link PlayerMenu#play}). Throws when no chest can open; the menu then sends the list in the chat.
     */
    void openPlayerChest(Player player, java.util.List<PlayerMenu.Entry> entries);
    void confirm(Player player, String title, String detail, Runnable accept, Runnable cancel);
    void openGateForm(Player player, Course course);
    void openEntries(Player player, Course course, String field);
    void createForm(Player player);
    void hub(Player player);
    void showRanking(Player player, java.util.List<String> lines);

    void openCourseMenu(Player player, Course course);

    /**
     * The course menu as a chest for admins without screens (no resource pack): the items of {@link CourseChest} in
     * screen order, paged by {@link CourseChest#PER_PAGE}; a click runs the item and fills the chest again.
     */
    void openCourseChest(Player player, Course course);
    void openKitEditor(Player player, Course course);

    /** A language text with its colours as a legacy {@code §} string (chest names and lore). */
    default String legacy(CommandSender to, String key, Object... args) { return text(to, key, args); }

    /** Teleports an admin to a gate (for the course menu). */
    void teleportTo(Player player, Course course, Gate gate);

    /** The admin's wand item in the admin's language. */
    default void nextGate(Player player) {}
    default void checkPage(Player player, int page) {}
    default void quietHud(Player player, boolean enabled) {}
    /** Whether the player chose the quiet HUD ({@code /games hud quiet}). */
    default boolean quietHud(Player player) { return false; }
    boolean giveWand(Player player);

    /**
     * Whether the rule "pushing" can work for this player: on the main scoreboard and in no other plugin's team (null
     * viewer: true). The course menu says when it is not active for the viewer.
     */
    default boolean pushingApplies(Player viewer) { return true; }

    /** Starts the reachability check of an elytra course for an admin (asynchronous; the admin is told the result). */
    default void checkCourse(Player admin, Course course) {}

    /** A ring of an elytra course was added, moved, removed or changed: the automatic check runs if switched on. */
    default void afterRingEdit(Player admin, Course course) {}

    /** Reads the course files and leaderboards again from disk ({@code /games reload}, also Core's reload hook). */
    CourseRegistry.ReloadResult reloadCourses();

    // ------------------------------------------------------------------ spleef (0.3.0)

    /** The spleef rounds; null where a host has none. */
    default at.esoren.vystormminigames.spleef.SpleefRounds spleef() { return null; }

    /** The spleef wins and rounds; null where a host has none. */
    default at.esoren.vystormminigames.spleef.SpleefStats spleefStats() { return null; }

    /** The best scores of highscore ice-ball arenas; null where a host has none. */
    default at.esoren.vystormminigames.iceball.IceHighscores iceScores() { return null; }

    /** Searches the arena's region for its floor and saves the copy; tells the admin the outcome. */
    default void previewFloor(Player admin, Course arena) {}
    default void saveFloor(Player admin, Course arena) {}

    /** Teleports an admin to a spawn point of an arena (for the arena menu). */
    default void teleportTo(Player player, Course course, Course.Exit point) {}

    /** An arena was deleted: its saved floor is moved aside. */
    default void arenaDeleted(String id) throws java.io.IOException {}
    default void prepareNewArena(String id) throws java.io.IOException {}
    default boolean importStats(String id) throws java.io.IOException { return false; }

    // ------------------------------------------------------------------ ice-ball arenas (0.5.0)

    /** The ice-ball rounds; null where a host has none. */
    default at.esoren.vystormminigames.iceball.IceRounds ice() { return null; }

    /** Registers the sign the admin looks at as a join sign of the arena; tells the admin. */
    default void registerSign(Player admin, Course arena) {}
}
