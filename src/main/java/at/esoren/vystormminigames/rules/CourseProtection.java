package at.esoren.vystormminigames.rules;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.plugin.Plugin;

/**
 * Inside a course region (Core region kind {@code minigame}) nobody but an admin editing that course places, breaks or
 * changes blocks, at all times; explosions, pistons, fluids, fire and mobs do not change it either. Two exceptions
 * for spleef arenas: an alive player of the running round may break floor blocks (the spleef listeners then take the
 * block without drops), and nothing melts, forms, spreads or decays there (weather snow, ice, grass, leaves), so the
 * floor stays as saved between rounds. All at PROTECT. Server thread.
 */
public final class CourseProtection {
    public static final String REGION_KIND = "minigame";

    private final java.util.Map<Player, Long> lastDenial = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private final Plugin plugin;
    private final Function<Location, Optional<String>> courseAt;
    private final BiPredicate<Player, String> mayEdit;
    private final BiConsumer<Player, String> notify;
    private BiConsumer<Player, String> namedHint;
    public CourseProtection namedHint(BiConsumer<Player, String> hint) { namedHint = hint; return this; }
    private BiPredicate<Player, Block> playBreak = (player, block) -> false;
    private java.util.function.Predicate<String> arena = id -> false;

    /**
     * @param courseAt the course whose region holds a location (Core's region service on a server)
     * @param mayEdit whether a player is an admin in edit mode for that course
     */
    public CourseProtection(Plugin plugin, Function<Location, Optional<String>> courseAt, BiPredicate<Player, String> mayEdit, BiConsumer<Player, String> notify) {
        this.plugin = plugin;
        this.courseAt = courseAt;
        this.mayEdit = mayEdit;
        this.notify = notify;
    }

    /** Breaks that are part of play (spleef floor blocks of the running round). */
    public CourseProtection playBreaks(BiPredicate<Player, Block> allowed) { playBreak = allowed; return this; }

    /** Which course ids are spleef arenas (no fading, forming, spreading or leaf decay there). */
    public CourseProtection arenas(java.util.function.Predicate<String> isArena) { arena = isArena; return this; }

    public void register(EventStages stages) {
        stages.handle(plugin, org.bukkit.event.block.BlockFadeEvent.class, EventStage.PROTECT, e -> { if (inArena(e.getBlock())) e.setCancelled(true); });
        stages.handle(plugin, org.bukkit.event.block.BlockFormEvent.class, EventStage.PROTECT, e -> { if (inArena(e.getBlock())) e.setCancelled(true); });
        stages.handle(plugin, org.bukkit.event.block.BlockSpreadEvent.class, EventStage.PROTECT, e -> { if (inArena(e.getBlock())) e.setCancelled(true); });
        stages.handle(plugin, org.bukkit.event.block.LeavesDecayEvent.class, EventStage.PROTECT, e -> { if (inArena(e.getBlock())) e.setCancelled(true); });
        stages.handle(plugin, BlockBreakEvent.class, EventStage.PROTECT, e -> { if (!playBreak.test(e.getPlayer(), e.getBlock())) player(e, e.getPlayer(), e.getBlock()); });
        stages.handle(plugin, BlockPlaceEvent.class, EventStage.PROTECT, e -> player(e, e.getPlayer(), e.getBlockPlaced()));
        stages.handle(plugin, PlayerBucketEmptyEvent.class, EventStage.PROTECT, e -> player(e, e.getPlayer(), e.getBlockClicked().getRelative(e.getBlockFace())));
        stages.handle(plugin, PlayerBucketFillEvent.class, EventStage.PROTECT, e -> player(e, e.getPlayer(), e.getBlockClicked()));
        stages.handle(plugin, EntityExplodeEvent.class, EventStage.PROTECT, e -> e.blockList().removeIf(this::protectedBlock));
        stages.handle(plugin, BlockExplodeEvent.class, EventStage.PROTECT, e -> e.blockList().removeIf(this::protectedBlock));
        stages.handle(plugin, BlockPistonExtendEvent.class, EventStage.PROTECT, e -> { if (pistonTouches(e.getBlock(), e.getBlocks(), e.getDirection())) e.setCancelled(true); });
        stages.handle(plugin, BlockPistonRetractEvent.class, EventStage.PROTECT, e -> { if (pistonTouches(e.getBlock(), e.getBlocks(), e.getDirection())) e.setCancelled(true); });
        stages.handle(plugin, BlockFromToEvent.class, EventStage.PROTECT, e -> {
            Optional<String> into = course(e.getToBlock());
            if (into.isPresent() && !into.equals(course(e.getBlock()))) e.setCancelled(true);
        });
        stages.handle(plugin, BlockBurnEvent.class, EventStage.PROTECT, e -> { if (protectedBlock(e.getBlock())) e.setCancelled(true); });
        stages.handle(plugin, EntityChangeBlockEvent.class, EventStage.PROTECT, e -> {
            if (e.getEntity() instanceof Player) return;
            if (protectedBlock(e.getBlock())) e.setCancelled(true);
        });
    }

    private Optional<String> course(Block block) { return block == null ? Optional.empty() : courseAt.apply(block.getLocation()); }

    private boolean protectedBlock(Block block) { return course(block).isPresent(); }

    private boolean inArena(Block block) { return course(block).filter(arena).isPresent(); }

    private void player(org.bukkit.event.Cancellable event, Player player, Block block) {
        Optional<String> course = course(block);
        if (course.isEmpty() || mayEdit.test(player, course.get())) return;
        event.setCancelled(true);
        long now = System.nanoTime();
        Long last = lastDenial.get(player);
        if (last == null || now - last >= 3_000_000_000L) {
            lastDenial.put(player, now);
            if (namedHint != null) namedHint.accept(player, course.get());
            else notify.accept(player, "protect.denied");
        }
    }

    private boolean pistonTouches(Block piston, List<Block> blocks, org.bukkit.block.BlockFace direction) {
        Optional<String> own = course(piston);
        for (Block b : blocks) {
            if (!course(b).equals(own) && course(b).isPresent()) return true;
            Block to = b.getRelative(direction);
            if (!course(to).equals(own) && course(to).isPresent()) return true;
        }
        Block head = piston.getRelative(direction);
        return course(head).isPresent() && !course(head).equals(own);
    }
}
