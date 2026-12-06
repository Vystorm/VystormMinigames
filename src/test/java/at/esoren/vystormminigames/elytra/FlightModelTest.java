package at.esoren.vystormminigames.elytra;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Vec;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The Java port against values produced by the Node model ({@code sims/mg-elytra/p4_table.cjs}, written to
 * {@code src/test/resources/elytra/reference.json}).
 */
class FlightModelTest {
    static JsonObject reference() throws Exception {
        return JsonParser.parseString(Files.readString(Path.of("src/test/resources/elytra/reference.json"))).getAsJsonObject();
    }

    @Test void javaPort_matchesNodeTable_traces() throws Exception {
        for (JsonElement e : reference().getAsJsonArray("traces")) {
            JsonObject trace = e.getAsJsonObject();
            double pitch = trace.get("pitch").getAsDouble();
            FlightModel.State s = new FlightModel.State(0, 0, 0, 0, 0, 1.5);
            int t = 0;
            for (JsonElement p : trace.getAsJsonArray("points")) {
                JsonObject point = p.getAsJsonObject();
                while (t < point.get("t").getAsInt()) { FlightModel.step(s, 0, pitch, false); t++; }
                for (String axis : new String[]{"x", "y", "z", "vx", "vy", "vz"})
                    assertEquals(point.get(axis).getAsDouble(), s.get(axis), 1e-6, "pitch " + pitch + " tick " + t + " " + axis);
            }
        }
    }

    @Test void javaPort_matchesNodeTable_pilot() throws Exception {
        for (JsonElement e : reference().getAsJsonArray("cases")) {
            JsonObject c = e.getAsJsonObject();
            double v0 = c.get("v0").getAsDouble(), d = c.get("D").getAsDouble(), l = c.get("L").getAsDouble(), h = c.get("H").getAsDouble();
            double len = Math.hypot(l, d);
            Optional<Pilot.Result> r = Pilot.best(new FlightModel.State(0, 0, 0, 0, 0, v0), new Vec(l, h, d), new Vec(l / len, 0, d / len), c.get("radius").getAsDouble());
            String name = "case " + c;
            assertEquals(c.get("hit").getAsBoolean(), r.isPresent(), name);
            if (r.isEmpty()) continue;
            assertEquals(c.get("speed").getAsDouble(), r.get().speed(), 0.02, name);
            assertEquals(c.get("ticks").getAsInt(), r.get().ticks(), 2, name);
        }
    }

    @Test void levelGlide_settlesNearThirtyMetresPerSecond() {
        FlightModel.State s = new FlightModel.State(0, 200, 0, 0, 0, 1.0);
        for (int t = 0; t < 2000; t++) FlightModel.step(s, 0, 0, false);
        assertEquals(1.5, s.speed(), 0.05, "about 30 m/s at pitch 0");
        assertTrue(s.vy < 0, "and sinking");
    }

    @Test void look_followsMinecraftAngles() {
        assertEquals(1, FlightModel.look(0, 0).z(), 1e-12);
        assertEquals(-1, FlightModel.look(90, 0).x(), 1e-12);
        assertEquals(-1, FlightModel.look(0, 90).y(), 1e-12);
    }
}
