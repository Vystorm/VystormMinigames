package at.esoren.vystormminigames.session;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** The snapshot + marker protocol of findings-parkour.md with a fake player that records the order of the calls. */
class SessionsTest {
    @TempDir Path dir;
    private final UUID id = UUID.randomUUID();
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach void bukkitLogger() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
    }

    @AfterEach void closeBukkit() { bukkit.close(); }

    static final Map<String, Object> SWORD = Map.of("type", "DIAMOND_SWORD", "amount", 1);
    static final Map<String, Object> KIT_PEARL = Map.of("type", "ENDER_PEARL", "amount", 2);

    /** A player whose state is a PlayerState; the marker survives like the player's saved data. */
    static class FakePort implements PlayerPort {
        final List<String> calls = new ArrayList<>();
        PlayerState state;
        String marker;
        String throwAt;

        FakePort(PlayerState state) { this.state = state; }

        private void call(String name) {
            calls.add(name);
            if (name.equals(throwAt)) throw new IllegalStateException("crash at " + name);
        }

        @Override public PlayerState capture() { call("capture"); return state; }
        @Override public void apply(PlayerState s) { call("apply"); state = s; }
        @Override public void clearForRun() { call("clearForRun"); state = state.withInventory(List.of()); }
        @Override public void giveKit(List<Map<String, Object>> kit) {
            call("giveKit");
            List<Map<String, Object>> inv = new ArrayList<>(state.inventory());
            for (Map<String, Object> item : kit) { Map<String, Object> tagged = new java.util.HashMap<>(item); tagged.put("kit", true); inv.add(tagged); }
            state = state.withInventory(inv);
        }
        @Override public void stripKitItems() { call("stripKitItems"); state = state.withInventory(state.inventory().stream().filter(m -> !m.containsKey("kit")).toList()); }
        @Override public Optional<String> marker() { return Optional.ofNullable(marker); }
        @Override public void setMarker(String snapshotId) { call("setMarker"); marker = snapshotId; }
        @Override public void clearMarker() { call("clearMarker"); marker = null; }
        @Override public void savePlayerData() { call("savePlayerData"); }
    }

    static PlayerState original() {
        return PlayerState.empty().withInventory(List.of(SWORD, Map.of("type", "BREAD", "amount", 12)))
                .with(s -> new PlayerState(s.inventory(), s.armour(), Map.of("type", "SHIELD", "amount", 1), 4, s.cursor(), 17, 0.25f,
                        14.5, 18, 2.5f, 0.75f, 3f, 250, 0, 0, List.of(Map.of("effect", "minecraft:speed", "duration", 600, "amplifier", 1)),
                        "SURVIVAL", true, false, 0.2f, 0.1f, "world", 1.5, 64, -3.5, 90f, 10f));
    }

    private SnapshotStore store() { return new SnapshotStore(dir); }

    @Test void begin_writesSnapshotBeforeTouchingInventory() throws Exception {
        List<String> order = new ArrayList<>();
        FakePort port = new FakePort(original()) {
            @Override public void setMarker(String snapshotId) {
                order.add("setMarker, file exists: " + Files.exists(dir.resolve("snapshots/" + id + ".yml")));
                super.setMarker(snapshotId);
            }
        };
        Sessions sessions = new Sessions(store());
        String snapshot = sessions.begin(id, port, List.of(KIT_PEARL));
        assertEquals(List.of("capture", "setMarker", "clearForRun", "giveKit"), port.calls);
        assertEquals(List.of("setMarker, file exists: true"), order);
        assertEquals(snapshot, port.marker);
        assertTrue(sessions.active(id));
        assertEquals(original(), store().read(id).orElseThrow().state());
    }

    @Test void crashBetweenClearAndRestore_restoresOnce() throws Exception {
        FakePort port = new FakePort(original());
        new Sessions(store()).begin(id, port, List.of(KIT_PEARL));
        // the server dies here: the Sessions object is gone, the player's data (marker, cleared inventory) was saved
        port.calls.clear();
        Sessions afterRestart = new Sessions(store());
        assertFalse(afterRestart.active(id));

        afterRestart.onJoin(id, port);

        assertEquals(List.of("apply", "stripKitItems", "clearMarker", "savePlayerData"), port.calls);
        assertEquals(original(), port.state);
        assertTrue(store().read(id).isEmpty(), "snapshot deleted");
        port.calls.clear();
        afterRestart.onJoin(id, port);
        new Sessions(store()).onJoin(id, port);
        assertEquals(List.of(), port.calls, "second join: nothing");
        assertEquals(original(), port.state);
    }

    @Test void crashAfterWriteBeforeMarker_doesNotRestore() throws Exception {
        FakePort port = new FakePort(original());
        port.throwAt = "setMarker";
        assertThrows(RuntimeException.class, () -> new Sessions(store()).begin(id, port, List.of()));
        // a crash at this point is the same as a file on disk and a player without marker
        store().write(id, "s-1", original());
        port.calls.clear();
        port.throwAt = null;
        new Sessions(store()).onJoin(id, port);
        assertFalse(port.calls.contains("apply"));
        assertTrue(store().read(id).isEmpty(), "file deleted");
        assertEquals(original(), port.state, "nothing was touched");
    }

    @Test void markerWithoutFile_stripsKitItemsAndClearsTheMarker() {
        List<String> log = new ArrayList<>();
        FakePort port = new FakePort(original().withInventory(List.of(SWORD, Map.of("type", "ENDER_PEARL", "amount", 1, "kit", true))));
        port.marker = "s-9";
        new Sessions(store(), log::add).onJoin(id, port);
        assertEquals(List.of("stripKitItems", "clearMarker"), port.calls);
        assertEquals(List.of(SWORD), port.state.inventory());
        assertEquals(1, log.size());
        assertTrue(log.get(0).contains(id.toString()));
    }

    @Test void end_isIdempotent() throws Exception {
        FakePort port = new FakePort(original());
        Sessions sessions = new Sessions(store());
        sessions.begin(id, port, List.of(KIT_PEARL));
        port.calls.clear();
        sessions.end(id, port);
        assertEquals(List.of("apply", "stripKitItems", "clearMarker", "savePlayerData"), port.calls);
        assertFalse(sessions.active(id));
        port.calls.clear();
        sessions.end(id, port);
        sessions.end(id, port);
        assertEquals(List.of(), port.calls);
        assertEquals(original(), port.state);
    }

    @Test void restoreSetsNeverAdds() throws Exception {
        FakePort port = new FakePort(original());
        Sessions sessions = new Sessions(store());
        sessions.begin(id, port, List.of(KIT_PEARL));
        // during the run the player somehow got one more item (a pickup the rules missed)
        List<Map<String, Object>> inv = new ArrayList<>(port.state.inventory());
        inv.add(Map.of("type", "DIAMOND", "amount", 64));
        port.state = port.state.withInventory(inv);
        sessions.end(id, port);
        assertEquals(original().inventory(), port.state.inventory(), "exactly the snapshot, nothing added");
        assertEquals(original(), port.state);
    }

    @Test void failedWrite_abortsBegin_inventoryUntouched() {
        FakePort port = new FakePort(original());
        SnapshotStore failing = new SnapshotStore(dir, (path, yaml) -> { throw new IOException("disk full"); });
        Sessions sessions = new Sessions(failing);
        assertThrows(Sessions.SessionException.class, () -> sessions.begin(id, port, List.of(KIT_PEARL)));
        assertEquals(List.of("capture"), port.calls);
        assertEquals(original(), port.state);
        assertNull(port.marker);
        assertFalse(sessions.active(id));
    }

    @Test void failureAfterTheMarker_restoresAtOnce() {
        FakePort port = new FakePort(original());
        port.throwAt = "giveKit";
        Sessions sessions = new Sessions(store());
        assertThrows(Sessions.SessionException.class, () -> sessions.begin(id, port, List.of(KIT_PEARL)));
        assertEquals(original(), port.state);
        assertNull(port.marker);
        assertTrue(store().read(id).isEmpty());
        assertFalse(sessions.active(id));
    }

    @Test void snapshotFile_roundTripsEveryField() throws Exception {
        store().write(id, "s-2", original());
        SnapshotStore.Snapshot read = store().read(id).orElseThrow();
        assertEquals("s-2", read.id());
        assertEquals(original(), read.state());
    }

    @Test void placement_choosesWhereTheRestoredPlayerStands_everythingElseAsSaved() throws Exception {
        FakePort port = new FakePort(original());
        Sessions sessions = new Sessions(store());
        List<UUID> restored = new ArrayList<>();
        sessions.placement((player, saved) -> saved.at("world", 9, 70, 9, 180f, 5f));
        sessions.restored(restored::add);
        sessions.begin(id, port, List.of(KIT_PEARL));
        sessions.end(id, port);
        assertEquals(original().at("world", 9, 70, 9, 180f, 5f), port.state);
        assertEquals(original().inventory(), port.state.inventory());
        assertEquals(List.of(id), restored);
        sessions.end(id, port);
        assertEquals(List.of(id), restored, "no second restore, no second call");
    }

    @Test void placementAndRestoredHook_alsoApplyToTheRestoreAtTheNextJoin() throws Exception {
        FakePort port = new FakePort(original());
        new Sessions(store()).begin(id, port, List.of(KIT_PEARL));
        // crash: a new Sessions after the restart
        Sessions afterRestart = new Sessions(store());
        List<UUID> restored = new ArrayList<>();
        afterRestart.placement((player, saved) -> saved.at(saved.world(), 0, 100, 0, 0f, 0f));
        afterRestart.restored(restored::add);
        afterRestart.onJoin(id, port);
        assertEquals(original().at("world", 0, 100, 0, 0f, 0f), port.state);
        assertEquals(List.of(id), restored);
        afterRestart.onJoin(id, port);
        assertEquals(List.of(id), restored, "nothing left to restore at the second join");
    }

    @Test void allItemGroupsAreDecodedBeforeInventoryChanges() {
        var inventory = org.mockito.Mockito.mock(org.bukkit.inventory.PlayerInventory.class);
        var player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        org.mockito.Mockito.when(player.getInventory()).thenReturn(inventory);
        org.mockito.Mockito.when(inventory.getStorageContents()).thenReturn(new org.bukkit.inventory.ItemStack[36]);
        org.mockito.Mockito.when(inventory.getArmorContents()).thenReturn(new org.bukkit.inventory.ItemStack[4]);
        var state = PlayerState.empty();
        state = new PlayerState(List.of(Map.of()), List.of(Map.of()), Map.of(), 0, Map.of("type", "UNREADABLE"),
                0, 0, 20, 20, 0, 0, 0, 300, 0, 0, List.of(), "SURVIVAL", false, false, .2f, .1f, "world", 0, 64, 0, 0, 0);
        var saved = state;
        try (var items = org.mockito.Mockito.mockStatic(org.bukkit.inventory.ItemStack.class)) {
            items.when(() -> org.bukkit.inventory.ItemStack.deserialize(saved.cursor())).thenThrow(new IllegalArgumentException());
            assertTrue(assertThrows(IllegalArgumentException.class, () -> new BukkitPlayerPort(at.esoren.vystormminigames.platform.TeleportsTest.inline(), player).apply(saved)).getMessage().contains("cursor"));
        }
        org.mockito.Mockito.verify(inventory, org.mockito.Mockito.never()).setStorageContents(org.mockito.ArgumentMatchers.any());
    }

    @Test void refusedRestoreRetainsTheMarkerAndCanRetryOnline() {
        FakePort port = new FakePort(original());
        Sessions sessions = new Sessions(store());
        sessions.begin(id, port, List.of(KIT_PEARL));
        var pending = new ArrayList<UUID>();
        sessions.pending(pending::add);
        port.throwAt = "apply";
        sessions.end(id, port);
        assertEquals(List.of(id), pending);
        assertNotNull(port.marker);
        assertTrue(store().exists(id));
        port.throwAt = null;
        sessions.onJoin(id, port);
        assertEquals(original(), port.state);
        assertFalse(store().exists(id));
    }

    @Test void malformedItemKeepsSlotAndSnapshotUntilRepaired() throws Exception {
        FakePort port = new FakePort(original());
        Sessions sessions = new Sessions(store());
        sessions.begin(id, port, List.of(KIT_PEARL));
        var file = store().file(id);
        String originalFile = Files.readString(file);
        var yaml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file.toFile());
        yaml.set("inventory", List.of(Map.of(), "broken"));
        yaml.save(file.toFile());
        var pending = new ArrayList<UUID>();
        sessions.pending(pending::add);
        sessions.end(id, port);
        assertEquals(List.of(id), pending);
        assertNotNull(port.marker);
        assertTrue(Files.exists(file));
        assertTrue(assertThrows(java.io.UncheckedIOException.class, () -> store().read(id)).getMessage().contains("inventory[1]"));
        Files.writeString(file, originalFile);
        sessions.onJoin(id, port);
        assertEquals(original(), port.state);
        assertFalse(Files.exists(file));
    }

    @Test void brokenSnapshotFile_isKeptAndNotRestored() throws Exception {
        Path file = Files.createDirectories(dir.resolve("snapshots")).resolve(id + ".yml");
        Files.writeString(file, "id: [s\n");
        List<String> log = new ArrayList<>();
        FakePort port = new FakePort(original());
        port.marker = "s";
        new Sessions(new SnapshotStore(dir), log::add).onJoin(id, port);
        assertEquals(List.of(), port.calls, "nothing is done with a player whose snapshot cannot be read");
        assertTrue(Files.exists(file));
        assertFalse(log.isEmpty());
    }
}
