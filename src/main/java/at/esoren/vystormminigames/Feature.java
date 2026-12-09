package at.esoren.vystormminigames;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Every switch of the plugin with its key in config.yml. They are listed in Core's {@code /vadmin features} with a
 * readable name ({@code switch-names.<id>}) and a one-line description ({@code switches.<id>}) in seven languages.
 * MINECART is declared now so the list stays stable; it is off by default and not available in this version
 * ({@link #available()}), so {@link #on()} is false for it whatever the config says. ELYTRA is available since 0.2.0,
 * SPLEEF (with its spectators and join signs) since 0.3.0.
 */
public enum Feature {
    PARKOUR("parkour.enabled"),
    LEADERBOARDS("leaderboards.enabled"),
    MENU_TILE("menu-tile.enabled"),
    FINISH_COMMANDS("finish-commands.enabled"),
    HIDE_PLAYERS("hide-players.enabled"),
    ELYTRA("elytra.enabled"),
    SPLEEF("spleef.enabled"),
    MINECART("minecart.enabled"),
    /** Out players watch the rest of the round as spectators inside the arena; off: they get their things back at once. */
    SPLEEF_SPECTATORS("spleef.spectators"),
    /** Signs an admin registers for an arena show its queue and join it on a right click. */
    JOIN_SIGNS("spleef.join-signs"),
    /** Ice-ball arenas: rounds with hearts as lives, refill points and a timer (0.5.0). */
    ICEBALL("iceball.enabled");

    private final String path;

    Feature(String path) { this.path = path; }

    /** Key in config.yml. */
    public String path() { return path; }

    /** Whether this version has the feature at all; minecart courses come in a later step. */
    public boolean available() { return this != MINECART; }

    /** The switch of a game mode. */
    public static Feature of(at.esoren.vystormminigames.course.Mode mode) {
        return switch (mode) {
            case PARKOUR -> PARKOUR;
            case ELYTRA -> ELYTRA;
            case SPLEEF -> SPLEEF;
            case MINECART -> MINECART;
            case ICEBALL -> ICEBALL;
        };
    }

    /** Whether any game mode is on (the commands and menus all modes share). */
    public static boolean anyMode() {
        for (at.esoren.vystormminigames.course.Mode mode : at.esoren.vystormminigames.course.Mode.values()) if (of(mode).on()) return true;
        return false;
    }

    /** Value in the packaged config.yml (and when a key is missing). */
    public boolean defaultOn() { return available(); }

    /** Language key of the readable name shown in {@code /vadmin features}. */
    public String label() { return "switch-names." + id(); }

    /** Language key of the one-line description. */
    public String description() { return "switches." + id(); }

    private String id() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }

    /** Whether the feature is on with the switches the plugin read last (defaults before the first read). */
    public boolean on() {
        Switches current = Switches.current;
        return (current == null ? Switches.defaults() : current).on(this);
    }

    /** The switches as read from a config; a missing key takes its default. */
    public static final class Switches {
        /** Set by the plugin after every (re)load; null = defaults. */
        static volatile Switches current;

        private final Set<Feature> off = EnumSet.noneOf(Feature.class);

        public static Switches read(ConfigurationSection config) {
            Switches switches = new Switches();
            for (Feature feature : values()) {
                boolean on = config == null ? feature.defaultOn() : config.getBoolean(feature.path, feature.defaultOn());
                if (!on) switches.off.add(feature);
            }
            return switches;
        }

        public static Switches defaults() { return read(null); }

        /** Everything available on, except the given features. */
        public static Switches without(Feature... off) {
            Switches switches = defaults();
            switches.off.addAll(List.of(off));
            return switches;
        }

        /** Everything on (also the unavailable modes as far as the switch goes), except the given features. */
        public static Switches allOnExcept(Feature... off) {
            Switches switches = new Switches();
            switches.off.addAll(List.of(off));
            return switches;
        }

        /** Makes these switches the ones {@link Feature#on()} answers from. */
        public static void apply(Switches switches) { current = switches; }

        public boolean on(Feature feature) { return feature.available() && !off.contains(feature); }

        public Set<Feature> off() { return off.isEmpty() ? EnumSet.noneOf(Feature.class) : EnumSet.copyOf(off); }

        @Override public boolean equals(Object other) { return other instanceof Switches s && s.off.equals(off); }

        @Override public int hashCode() { return off.hashCode(); }
    }
}
