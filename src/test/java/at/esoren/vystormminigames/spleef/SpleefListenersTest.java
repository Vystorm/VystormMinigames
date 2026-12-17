package at.esoren.vystormminigames.spleef;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.rules.CourseProtection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SpleefListenersTest {
    long now;
    SpleefRoundsTest.FakePort port;
    SpleefRounds rounds;
    Course arena;
    World world;
    Player a, b, stranger;
    EventStageTesting stages;
    final List<String> told = new ArrayList<>(), acted = new ArrayList<>();
    final List<SpleefRounds.Notice> notices = new ArrayList<>();

    @BeforeEach void setUp() {
        port = new SpleefRoundsTest.FakePort();
        rounds = new SpleefRounds(() -> now, port);
        rounds.floor("pit", SpleefRoundsTest.FLOOR);
        rounds.notices(notices::add);
        arena = SpleefRoundsTest.arena();
        rounds.sync(List.of(arena));
        world = mock(World.class);
        when(world.getName()).thenReturn("world");
        a = player(); b = player(); stranger = player();
        rounds.join(a.getUniqueId(), arena);
        rounds.join(b.getUniqueId(), arena);
        for (int i = 0; i < 80; i++) { now += 50_000_000L; rounds.tick(); }
        assertTrue(rounds.playing(a.getUniqueId()));
        Plugin plugin = EventStageTesting.plugin("VystormMinigames");
        BukkitRoundPort bukkitPort = new BukkitRoundPort(at.esoren.vystormminigames.platform.TeleportsTest.inline(), plugin, null, null, null, id -> Optional.of(SpleefRoundsTest.FLOOR), () -> true);
        SpleefListeners listeners = new SpleefListeners(plugin, rounds, bukkitPort, Runnable::run);
        stages = EventStageTesting.detached();
        listeners.register(stages.stages());
        new CourseProtection(plugin, at -> at.getX() >= -2 && at.getX() <= 6 ? Optional.of("pit") : Optional.empty(), (p, id) -> false, (p, key) -> told.add(key))
                .playBreaks(listeners::playBreak).arenas(id -> id.equals("pit")).register(stages.stages());
        stages.handle(EventStageTesting.plugin("AnotherPlugin"), BlockBreakEvent.class, EventStage.OBSERVE, e -> acted.add("observe"));
    }

    Player player() {
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getWorld()).thenReturn(world);
        return p;
    }

    Block block(int x, int y, int z, Material type) {
        Block block = mock(Block.class);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getWorld()).thenReturn(world);
        when(block.getType()).thenReturn(type);
        when(block.getLocation()).thenReturn(new Location(world, x, y, z));
        return block;
    }

    @Test void onlyAliveBreakFloor_noDrops() {
        Block floor = block(2, 64, 2, Material.SNOW_BLOCK);
        BlockBreakEvent byPlayer = stages.fire(new BlockBreakEvent(floor, a));
        assertTrue(byPlayer.isCancelled(), "taken by the plugin, not by vanilla: nothing drops");
        verify(floor).setType(Material.AIR, false);
        assertEquals(List.of(), told, "not refused");
        assertEquals(List.of(), acted, "a cancelled break is no break for the plugins after us");

        Block other = block(3, 64, 3, Material.SNOW_BLOCK);
        assertTrue(stages.fire(new BlockBreakEvent(other, stranger)).isCancelled());
        verify(other, never()).setType(any(Material.class), anyBoolean());
        assertEquals(List.of("protect.denied"), told, "a player who is not in the round is refused");

        told.clear();
        Block rim = block(-1, 64, -1, Material.STONE);
        assertTrue(stages.fire(new BlockBreakEvent(rim, a)).isCancelled());
        verify(rim, never()).setType(any(Material.class), anyBoolean());
        assertEquals(List.of("protect.denied"), told, "an alive player cannot break what is not floor");
    }

    @Test void snowballOfAnAlivePlayer_breaksTheFloorBlockItHits() {
        Snowball ball = mock(Snowball.class);
        when(ball.getShooter()).thenReturn(a);
        Block floor = block(1, 64, 1, Material.SNOW_BLOCK);
        stages.fire(new ProjectileHitEvent(ball, null, floor, null));
        verify(floor).setType(Material.AIR, false);
        Snowball foreign = mock(Snowball.class);
        when(foreign.getShooter()).thenReturn(stranger);
        Block other = block(1, 64, 2, Material.SNOW_BLOCK);
        stages.fire(new ProjectileHitEvent(foreign, null, other, null));
        verify(other, never()).setType(any(Material.class), anyBoolean());
    }

    @Test void fallingBelowTheLoseHeight_orLeavingTheRegion_isOut() {
        stages.fire(new PlayerMoveEvent(a, new Location(world, 2, 64, 2), new Location(world, 2, 62.5, 2)));
        stages.fire(new PlayerMoveEvent(b, new Location(world, 2, 65, 2), new Location(world, 2, 65, 2.4)));
        now += 50_000_000L;
        rounds.tick();
        assertFalse(rounds.playing(a.getUniqueId()), "below the lose height 63");
        SpleefRounds.Notice.RoundEnded ended = notices.stream().filter(n -> n instanceof SpleefRounds.Notice.RoundEnded)
                .map(n -> (SpleefRounds.Notice.RoundEnded) n).findFirst().orElseThrow();
        assertEquals(SpleefRounds.Outcome.winner(b.getUniqueId()), ended.outcome(), "b moved inside the arena and stays");
    }

    @Test void leavingTheRegionSideways_isOut() {
        stages.fire(new PlayerMoveEvent(a, new Location(world, 6.5, 65, 2), new Location(world, 7.2, 65, 2)));
        now += 50_000_000L;
        rounds.tick();
        assertFalse(rounds.playing(a.getUniqueId()));
        assertEquals(SpleefRounds.Why.REGION, notices.stream().filter(n -> n instanceof SpleefRounds.Notice.PlayerOut)
                .map(n -> ((SpleefRounds.Notice.PlayerOut) n).why()).findFirst().orElseThrow());
    }

    @Test void weatherSnowAndMelting_doNotChangeAnArena() {
        Block floor = block(2, 65, 2, Material.AIR);
        BlockFormEvent form = new BlockFormEvent(floor, mock(org.bukkit.block.BlockState.class));
        assertTrue(stages.fire(form).isCancelled());
        Block outside = block(50, 65, 50, Material.AIR);
        assertFalse(stages.fire(new BlockFormEvent(outside, mock(org.bukkit.block.BlockState.class))).isCancelled());
    }
}
