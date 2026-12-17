package at.esoren.vystormminigames.spleef;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.Plugin;

/**
 * Join signs of spleef arenas: an admin registers the sign he looks at with {@code /games spleef sign}; the plugin
 * writes its four lines (arena, queue or round, state, what a click does) and keeps them current once a second; a
 * right click joins the arena's queue (the click does not open the sign editor). Signs are vanilla signs anywhere in
 * the arena's world; one that is no longer a sign is skipped. Switch "join signs". Server thread.
 */
public final class JoinSigns {
    /** Texts of the sign lines in the server's language. */
    @FunctionalInterface public interface Texts { String text(String key, Object... args); }

    private final Plugin plugin;
    private final SpleefRounds rounds;
    private final Supplier<Collection<Course>> courses;
    private final BooleanSupplier on;
    private final Texts texts;
    private final BiConsumer<Player, Course> join;
    /** The lines last written per sign, so a sign is only written when its text changes. */
    private BiConsumer<Course, Course.JoinSign> removed = (course, sign) -> {};
    public void onRemoved(BiConsumer<Course, Course.JoinSign> callback) { removed = callback; }
    private at.esoren.vystormminigames.platform.Threads threads = at.esoren.vystormminigames.platform.Threads.INLINE;

    /** Where a sign is written: on its chunk's thread (Folia: its region; elsewhere at once). */
    public void threads(at.esoren.vystormminigames.platform.Threads value) { threads = value == null ? at.esoren.vystormminigames.platform.Threads.INLINE : value; }
    private final Map<String, String[]> written = new java.util.concurrent.ConcurrentHashMap<>();

    public JoinSigns(Plugin plugin, SpleefRounds rounds, Supplier<Collection<Course>> courses, BooleanSupplier on, Texts texts, BiConsumer<Player, Course> join) {
        this.plugin = plugin;
        this.rounds = rounds;
        this.courses = courses;
        this.on = on;
        this.texts = texts;
        this.join = join;
    }

    public void register(EventStages stages) {
        stages.handle(plugin, org.bukkit.event.block.BlockBreakEvent.class, EventStage.OBSERVE, event -> {
            Block block = event.getBlock();
            arenaAt(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()).ifPresent(course ->
                    course.joinSigns().stream().filter(sign -> matches(sign, block)).findFirst().ifPresent(sign -> removed.accept(course, sign)));
        });
        stages.handle(plugin, PlayerInteractEvent.class, EventStage.ACT, this::click);
    }

    /** The four lines of an arena's sign now. */
    public static String[] lines(Course arena, SpleefRounds.State state, int queue, int alive, Texts t) {
        String second = state == SpleefRounds.State.RUNNING || state == SpleefRounds.State.ENDED
                ? t.text("spleef.sign.running", "n", alive, "queue", queue)
                : t.text("spleef.sign.queue", "n", queue, "min", arena.spleef().minPlayers());
        String fourth = arena.state() == Course.State.OPEN ? t.text("spleef.sign.join") : t.text("spleef.sign.closed");
        return new String[]{t.text("spleef.sign.title"), arena.name(), second, fourth};
    }

    private static String key(String world, int x, int y, int z) { return world + ":" + x + "," + y + "," + z; }

    /** The arena whose sign stands at this block, if any. */
    static boolean matches(Course.JoinSign sign, Block block) {
        return sign.world().equals(block.getWorld().getName()) && sign.pos().equals(new Vec(block.getX(), block.getY(), block.getZ()));
    }

    public Optional<Course> arenaAt(String world, int x, int y, int z) {
        for (Course c : courses.get()) {
            if (c.mode() != Mode.SPLEEF) continue;
            for (Course.JoinSign sign : c.joinSigns()) if (world.equals(sign.world()) && sign.pos().equals(new Vec(x, y, z))) return Optional.of(c);
        }
        return Optional.empty();
    }

    void click(PlayerInteractEvent event) {
        if (!on.getAsBoolean() || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        Block block = event.getClickedBlock();
        Optional<Course> arena = arenaAt(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        if (arena.isEmpty() || !isSign(block)) return;
        event.setCancelled(true);   // no sign editor, no other use of the click
        if (event.getPlayer().hasPermission(at.esoren.vystormminigames.ui.Host.PLAY)) join.accept(event.getPlayer(), arena.get());
    }

    /** Writes every sign whose text changed (loaded chunks only); once a second. */
    public void update() {
        for (Course c : courses.get()) {
            if (c.mode() != Mode.SPLEEF || c.joinSigns().isEmpty()) continue;
            String[] lines = lines(c, rounds.state(c.id()).orElse(SpleefRounds.State.WAITING), rounds.queue(c.id()).size(), rounds.alive(c.id()).size(), texts);
            if (!on.getAsBoolean()) lines[3] = texts.text("spleef.sign.closed");
            for (Course.JoinSign sign : c.joinSigns()) {
                World world = plugin.getServer().getWorld(sign.world());
                if (world == null) continue;
                Vec v = sign.pos();
                int x = (int) v.x(), y = (int) v.y(), z = (int) v.z();
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                String key = key(sign.world(), x, y, z);
                if (Arrays.equals(written.get(key), lines)) continue;
                String[] text = lines;
                threads.place(new org.bukkit.Location(world, x, y, z), () -> { if (write(world.getBlockAt(x, y, z), text)) written.put(key, text); });
            }
        }
    }

    /** Writes the lines on the front of a sign; false when the block is no sign. */
    @SuppressWarnings("deprecation") // the String line setters are the ones Spigot, Paper and Purpur share
    static boolean write(Block block, String[] lines) {
        return write(block, lines, true);
    }

    public static boolean write(Block block, String[] lines, boolean waxed) {
        BlockState state = block.getState();
        if (!(state instanceof Sign sign)) return false;
        var front = sign.getSide(org.bukkit.block.sign.Side.FRONT);
        for (int i = 0; i < 4; i++) front.setLine(i, lines[i]);
        try { sign.setWaxed(waxed); } catch (RuntimeException | LinkageError older) { /* the click is cancelled anyway */ }
        sign.update(true, false);
        return true;
    }

    /** Whether a block is a sign (for the register command). */
    public static boolean isSign(Block block) { return block != null && block.getState() instanceof Sign; }

    /** Forget what was written (a sign was added, the language changed). */
    public void refresh() { written.clear(); }
}
