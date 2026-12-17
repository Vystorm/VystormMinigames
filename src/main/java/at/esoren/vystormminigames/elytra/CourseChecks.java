package at.esoren.vystormminigames.elytra;

import Vystorm.vystorm_core.API;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.platform.GameServer;
import at.esoren.vystormminigames.ui.Host;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.entity.Player;

/** Submits course checks and presents the resulting warnings to each editor. Server thread only.
 * Internal, not API.
 */
public final class CourseChecks {
    private final CourseCheck.Runner checks;
    private final GameServer server;
    private final Host host;

    public CourseChecks(GameServer server) {
        this.server = server;
        this.host = server.host();
        checks = new at.esoren.vystormminigames.elytra.CourseCheck.Runner(task -> server.tasks().async(task), task -> server.tasks().now(task))
                .log((line, failure) -> server.plugin().getLogger().log(java.util.logging.Level.SEVERE, line, failure));
    }

    private final Map<Player, List<String>> checkDetails = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    public void checkPage(Player player, int page) {
        List<String> lines = checkDetails.getOrDefault(player, List.of());
        int from = Math.min(lines.size(), (page - 1) * 5);
        for (String line : lines.subList(from, Math.min(from + 5, lines.size()))) player.sendMessage(line);
        if (from + 5 < lines.size()) player.sendMessage(host.text(player, "check.next-page", "page", page + 1));
    }

    public void checkCourse(Player admin, Course course) {
        if (admin == null || checks == null || course.mode() != at.esoren.vystormminigames.course.Mode.ELYTRA) return;
        UUID id = admin.getUniqueId();
        String name = course.name();
        checkDetails.remove(admin);
        if (course.start() == null || course.finish() == null || course.gates().size() < 2) {
            host.say(admin, "state.cannot-open", "course", name);
            return;
        }
        boolean started = checks.submit(at.esoren.vystormminigames.elytra.CourseCheck.Input.of(course), warnings -> {
            Player admin2 = server.plugin().getServer().getPlayer(id);
            if (admin2 != null) server.threads().player(admin2, () -> checkResult(admin2, name, warnings));
        });
        host.say(admin, started ? "check.started" : "check.busy", "course", name);
    }

    private void checkResult(Player p, String name, List<at.esoren.vystormminigames.elytra.CourseCheck.Warning> warnings) {
        {
            if (warnings == null) { host.say(p, "check.failed", "course", name); return; }
            if (warnings.isEmpty()) { host.say(p, "check.ok", "course", name); return; }
            host.say(p, "check.header", "course", name, "n", warnings.size());
            List<String> lines = new ArrayList<>();
            for (var w : warnings) lines.add(host.legacy(p, "check." + w.kind().name().toLowerCase(Locale.ROOT).replace('_', '-'), "n", w.ring(),
                    "value", String.format(Locale.ROOT, "%.1f", w.kind() == at.esoren.vystormminigames.elytra.CourseCheck.Kind.SLOW ? w.value() * 20 : w.value())));
            checkDetails.put(p, lines);
            checkPage(p, 1);
        }
    }
}
