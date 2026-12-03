package net.erskrayy.eritemclear.item;

import net.erskrayy.eritemclear.ItemTestSupport;
import net.erskrayy.eritemclear.listener.ItemEvents;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PersistenceRegressionTest extends ItemTestSupport {
    @Test
    void discoveryPersistsDeadlineOnEntityWithoutChangingStack() {
        var item = item();
        var stack = item.getItemStack().clone();
        doAnswer(call -> display()).when(hologram).create(any(), anyInt(), anyInt());
        tracker.track(item);
        assertNotNull(item.getPersistentDataContainer().get(
                NamespacedKey.fromString("eritemclear:expires_at"), PersistentDataType.LONG));
        assertEquals(stack, item.getItemStack());
    }
}
