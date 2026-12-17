package at.esoren.vystormminigames.command;

import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.board.Times;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.ui.Host;
import java.util.List;
import org.bukkit.command.CommandSender;

/** Presents current and archived leaderboards to commands and menus. Server thread only.
 * Internal, not API.
 */
public final class Rankings {
    private Rankings() {}

    /** Receives localized ranking entries. Server thread only. Internal, not API. */
    @FunctionalInterface public interface RankingLine { void add(String key, Object... args); }

    /** The same top ten and localized messages for the command and both menu presentations. */
    public static void ranking(Host host, Course course, RankingLine out) {
        var scores = host.iceScores();
        if (course.mode() == Mode.ICEBALL && course.ice().highscore() && scores != null) {
            // highscore arenas: the best scores of all time, then this week
            var all = scores.top(course.id(), 10, false);
            out.add("iceball.top.header", "arena", course.name());
            if (all.isEmpty()) out.add("iceball.top.empty");
            for (int i = 0; i < all.size(); i++) out.add("iceball.top.line", "rank", i + 1, "name", all.get(i).name(), "score", all.get(i).score());
            var week = scores.top(course.id(), 5, true);
            out.add("iceball.top.week-header");
            if (week.isEmpty()) out.add("iceball.top.empty");
            for (int i = 0; i < week.size(); i++) out.add("iceball.top.line", "rank", i + 1, "name", week.get(i).name(), "score", week.get(i).score());
            return;
        }
        if (course.mode().arena()) {
            var stats = host.spleefStats();
            List<at.esoren.vystormminigames.spleef.SpleefStats.Line> top = stats == null ? List.of() : stats.top(course.id(), 10);
            out.add("spleef.top.header", "arena", course.name());
            if (top.isEmpty()) out.add("spleef.top.empty");
            for (int i = 0; i < top.size(); i++)
                out.add("spleef.top.line", "rank", i + 1, "name", top.get(i).name(), "wins", top.get(i).wins(), "rounds", top.get(i).rounds());
        } else {
            List<Leaderboards.Entry> top = host.boards().top(course.id(), 10);
            out.add("top.header", "course", course.name());
            if (top.isEmpty()) out.add("top.empty");
            for (int i = 0; i < top.size(); i++)
                out.add("top.line", "rank", i + 1, "name", top.get(i).name(), "time", Times.format(top.get(i).millis()));
        }
    }

    static void history(GamesCommand command, CommandSender sender, String id, Integer layout) {
        Host host = command.host;
        command.course(sender, id).ifPresent(course -> {
            var archives = host.boards().archives(id);
            if (archives.isEmpty()) { host.say(sender, "top.empty"); return; }
            for (var archive : archives) {
                if (layout != null && layout != archive.layout()) continue;
                String date = archive.archivedAt() == 0 ? "" : java.time.Instant.ofEpochMilli(archive.archivedAt()).toString();
                host.say(sender, "top.header", "course", course.name() + " #" + archive.layout() + " " + date);
                if (layout == null) continue;
                int rank = 0;
                for (var entry : archive.entries()) {
                    host.say(sender, "top.line", "rank", ++rank, "name", entry.name(), "time", Times.format(entry.millis()));
                    if (rank == 10) break;
                }
            }
        });
    }

}
