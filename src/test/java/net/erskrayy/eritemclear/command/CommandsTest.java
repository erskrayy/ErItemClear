package net.erskrayy.eritemclear.command;

import net.erskrayy.eritemclear.ItemTestSupport;
import org.bukkit.command.Command;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommandsTest extends ItemTestSupport {
    @Test void infoSeparatesEntitiesAndTotalItems() {
        var first = item(); var a = first.getItemStack(); a.setAmount(3); first.setItemStack(a); track(first, 60);
        var second = item(); var b = second.getItemStack(); b.setAmount(7); second.setItemStack(b); track(second, 60);
        var commands = new Commands(plugin);
        commands.onCommand(server.getConsoleSender(), mock(Command.class), "eic", new String[]{"info"});
        String messages = drainConsole();
        assertTrue(messages.contains("2"), messages); assertTrue(messages.contains("10"), messages);
    }

    @Test void deniedCommandLeavesItemsAliveAndCompletionRespectsPermissions() {
        var player = server.addPlayer(); var item = item(); track(item, 60);
        var commands = new Commands(plugin);
        commands.onCommand(player, mock(Command.class), "eic", new String[]{"clear"}); commands.tick();
        assertFalse(item.isDead());
        assertTrue(commands.onTabComplete(player, mock(Command.class), "eic", new String[]{""}).isEmpty());
        player.addAttachment(plugin, "eritemclear.command.info", true);
        assertEquals(java.util.List.of("info"), commands.onTabComplete(player, mock(Command.class), "eic", new String[]{""}));
    }

    @Test void clearIsBoundedCanBeCancelledAndDoesNotStartTwice() {
        var config = new YamlConfiguration(); config.set("tracking.batch-size", 1); settings.load(config);
        var first = item(); track(first, 60); var second = item(); track(second, 60);
        var commands = new Commands(plugin);
        commands.onCommand(server.getConsoleSender(), mock(Command.class), "eic", new String[]{"clear", "world"});
        commands.onCommand(server.getConsoleSender(), mock(Command.class), "eic", new String[]{"clear"});
        commands.tick(); assertTrue(first.isDead()); assertFalse(second.isDead());
        commands.onCommand(server.getConsoleSender(), mock(Command.class), "eic", new String[]{"cancel"});
        commands.tick(); assertFalse(second.isDead()); assertFalse(commands.isClearing());
    }

    @Test void invalidWorldDoesNotClearAnything() {
        var item = item(); track(item, 60); var commands = new Commands(plugin);
        commands.onCommand(server.getConsoleSender(), mock(Command.class), "eic", new String[]{"clear", "missing"});
        commands.tick(); assertFalse(item.isDead()); assertFalse(commands.isClearing());
    }

    @Test void successfulClearCountsStackItemsAndSkipsOtherWorlds() {
        var first = item(); var stack = first.getItemStack(); stack.setAmount(7); first.setItemStack(stack); track(first, 60);
        var other = server.addSimpleWorld("other"); other.loadChunk(0, 0);
        var second = item(); second.teleport(new org.bukkit.Location(other, 1, 64, 1)); track(second, 60);
        var commands = new Commands(plugin);
        commands.onCommand(server.getConsoleSender(), mock(Command.class), "eic", new String[]{"clear", "world"}); commands.tick();
        assertTrue(first.isDead()); assertFalse(second.isDead()); assertTrue(drainConsole().contains("7"));
    }

    private String drainConsole() {
        var out = new StringBuilder(); String line;
        while ((line = server.getConsoleSender().nextMessage()) != null) out.append(line).append('\n');
        return out.toString();
    }
}
