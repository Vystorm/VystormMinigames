package at.esoren.vystormminigames.ui;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.dialog.DialogInterface;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.dialog.DialogResponseView;
import at.esoren.vystormminigames.command.GamesCommandTest;
import at.esoren.vystormminigames.course.*;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

class AdminFormsTest {
    @TempDir Path dir;
    MockedStatic<Bukkit> bukkit;
    FakeHost host;
    AdminForms forms;
    DialogInterface dialogs;
    Player player;
    Plugin plugin;
    API core;

    @BeforeEach void setup() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
        host = new FakeHost(dir);
        player = GamesCommandTest.admin(new Vec(2, 64, 2), 0);
        core = mock(API.class);
        dialogs = mock(DialogInterface.class);
        when(core.dialogs()).thenReturn(dialogs);
        plugin = mock(Plugin.class);
        forms = new AdminForms(host, core, plugin);
    }

    @AfterEach void close() { bukkit.close(); }

    DialogRequest dialog() {
        var captured = ArgumentCaptor.forClass(DialogRequest.class);
        verify(dialogs).open(eq(plugin), eq(player), captured.capture());
        clearInvocations(dialogs);
        return captured.getValue();
    }

    @Test void createAndGateFormsSaveThroughTheCommandActions() {
        forms.create(player);
        var response = mock(DialogResponseView.class);
        when(response.getText("id")).thenReturn("ridge");
        when(response.getText("mode")).thenReturn("parkour");
        dialog().buttons().getFirst().action().accept(player, response);
        Course course = host.courses.get("ridge").orElseThrow();
        assertEquals(List.of("course ridge"), host.opened);
        forms.gate(player, course);
        when(response.getText("kind")).thenReturn("start");
        when(response.getText("shape")).thenReturn("wall");
        dialog().buttons().getFirst().action().accept(player, response);
        var dimensions = dialog();
        assertEquals(List.of("a", "b"), dimensions.inputs().stream().map(input -> input.key()).toList());
        when(response.getFloat("a")).thenReturn(6f);
        when(response.getFloat("b")).thenReturn(4f);
        dimensions.buttons().getFirst().action().accept(player, response);
        var wall = assertInstanceOf(GateShape.PlaneBox.class, course.start().shape());
        assertEquals(3, wall.halfWidth());
        assertEquals(2, wall.halfHeight());
    }

    @Test void floorEditorAddsThePickedBlock() throws Exception {
        var c = PlayerMenuTest.course("pit", "Pit", Mode.SPLEEF, Course.State.DRAFT);
        host.courses.add(c);
        var gui = mock(Vystorm.vystorm_core._uiMethods.autoGui.GuiInteface.class);
        var pickers = mock(Vystorm.vystorm_core.picker.PickersInterface.class);
        when(core.gui()).thenReturn(gui);
        when(gui.pickers()).thenReturn(pickers);
        forms.entries(player, c, "floorMaterials");
        dialog().buttons().getFirst().action().accept(player, mock(DialogResponseView.class));
        var request = ArgumentCaptor.forClass(Vystorm.vystorm_core.picker.EntryPick.class);
        verify(pickers).items(eq(plugin), eq(player), request.capture(), any());
        var picked = mock(Vystorm.vystorm_core.picker.PickedEntry.class);
        var entry = mock(Vystorm.vystorm_core.compat.registry.RegistryEntry.class);
        when(picked.entry()).thenReturn(entry);
        when(entry.shortId()).thenReturn("packed_ice");
        request.getValue().onPick().picked(player, picked);
        assertTrue(c.spleef().materialSet().contains("PACKED_ICE"));
    }

    @Test void editsPreserveOrderingPermissionsAndTheCurrentCourse() throws Exception {
        var c = PlayerMenuTest.course("mine", "Mine", Mode.SPLEEF, Course.State.DRAFT);
        host.courses.add(c);
        forms.change(player, c, "allowedCommands", "home", -1);
        assertEquals(List.of("home"), c.rules().allowedCommands());
        forms.change(player, c, "floorMaterials", "WHITE_WOOL", -1);
        assertTrue(c.spleef().floorMaterials().contains("WHITE_WOOL"));
        for (String line : List.of("say one", "say two", "say one")) forms.change(player, c, "finishCommands", line, -1);
        forms.entries(player, c, "finishCommands");
        var editor = dialog();
        var response = mock(DialogResponseView.class);
        when(response.getText("entry")).thenReturn("2");
        editor.buttons().get(1).action().accept(player, response);
        assertEquals(List.of("say one", "say two"), c.rules().finishCommands());
        dialog().cancel().run();
        assertEquals(List.of("course chest mine"), host.opened);
        when(player.hasPermission(Host.ADMIN)).thenReturn(false);
        forms.change(player, c, "allowedCommands", "op", -1);
        assertEquals(List.of("home"), c.rules().allowedCommands());
    }
}
