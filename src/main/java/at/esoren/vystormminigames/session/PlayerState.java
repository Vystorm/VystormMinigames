package at.esoren.vystormminigames.session;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Everything a run changes about a player, as plain data: items as Bukkit-serialised maps ({@code ItemStack.serialize()},
 * an empty map for an empty slot), effects as {@code PotionEffect.serialize()} maps, the game mode by name and the
 * location by world name. No Bukkit types, so it is stored and compared without a server.
 */
public record PlayerState(List<Map<String, Object>> inventory, List<Map<String, Object>> armour, Map<String, Object> offHand,
                          int heldSlot, Map<String, Object> cursor, int xpLevel, float xpProgress, double health, int food,
                          float saturation, float exhaustion, double absorption, int air, int fireTicks, int freezeTicks,
                          List<Map<String, Object>> effects, String gameMode, boolean allowFlight, boolean flying,
                          float walkSpeed, float flySpeed, String world, double x, double y, double z, float yaw, float pitch) {

    public PlayerState {
        inventory = maps(inventory);
        armour = maps(armour);
        offHand = map(offHand);
        cursor = map(cursor);
        effects = maps(effects);
        gameMode = gameMode == null ? "SURVIVAL" : gameMode;
    }

    /** A player with nothing: survival, full health and food, default speeds, no location. */
    public static PlayerState empty() {
        return new PlayerState(List.of(), List.of(), Map.of(), 0, Map.of(), 0, 0f, 20, 20, 5f, 0f, 0, 300, 0, 0, List.of(),
                "SURVIVAL", false, false, 0.2f, 0.1f, null, 0, 0, 0, 0f, 0f);
    }

    public PlayerState withInventory(List<Map<String, Object>> items) {
        return new PlayerState(items, armour, offHand, heldSlot, cursor, xpLevel, xpProgress, health, food, saturation, exhaustion,
                absorption, air, fireTicks, freezeTicks, effects, gameMode, allowFlight, flying, walkSpeed, flySpeed, world, x, y, z, yaw, pitch);
    }

    /** The same state at another place (world name, feet, view). */
    public PlayerState at(String newWorld, double nx, double ny, double nz, float nyaw, float npitch) {
        return new PlayerState(inventory, armour, offHand, heldSlot, cursor, xpLevel, xpProgress, health, food, saturation, exhaustion,
                absorption, air, fireTicks, freezeTicks, effects, gameMode, allowFlight, flying, walkSpeed, flySpeed, newWorld, nx, ny, nz, nyaw, npitch);
    }

    public PlayerState with(UnaryOperator<PlayerState> change) { return change.apply(this); }

    static Map<String, Object> map(Map<String, Object> m) {
        return m == null || m.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(m));
    }

    static List<Map<String, Object>> maps(List<Map<String, Object>> list) {
        if (list == null) return List.of();
        List<Map<String, Object>> out = new ArrayList<>(list.size());
        for (Map<String, Object> m : list) out.add(map(m));
        return Collections.unmodifiableList(out);
    }
}
