package at.esoren.vystormminigames;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class MinigamesPlugin extends JavaPlugin {
    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.\\d+)?(?:[-+].+)?");
    static final String MIN_CORE = "0.88.0";
    private Runnable shutdown;

    @Override public void onEnable() {
        Plugin core = getServer().getPluginManager().getPlugin("vystorm_core");
        if (core == null || !core.isEnabled() || !supportsCore(core.getDescription().getVersion())) {
            getLogger().severe("Vystorm Core " + MIN_CORE + " or newer is required; please install or update Core first.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        FullMode full = new FullMode(this);
        shutdown = full::disable;
        full.enable();
    }

    /** The plugin requires Core 0.88.0 or later (region-scheduled tasks and teleports for Folia; the setup switches the ice-ball arenas off until an admin turns them on). */
    static boolean supportsCore(String version) {
        if (version == null) return false;
        Matcher parts = VERSION.matcher(version);
        if (!parts.matches()) return false;
        try {
            return Integer.parseInt(parts.group(1)) > 0 || Integer.parseInt(parts.group(2)) >= 88;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    @Override public void onDisable() {
        if (shutdown != null) {
            shutdown.run();
            shutdown = null;
        }
    }
}
