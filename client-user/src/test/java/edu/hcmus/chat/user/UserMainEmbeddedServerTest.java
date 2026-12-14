package edu.hcmus.chat.user;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserMainEmbeddedServerTest {

    @Test
    void serverPortFallsBackToDefaultUnlessValidOverride() {
        assertEquals(UserMain.DEFAULT_SERVER_PORT, UserMain.resolveServerPort(null));
        assertEquals(UserMain.DEFAULT_SERVER_PORT, UserMain.resolveServerPort("   "));
        assertEquals(UserMain.DEFAULT_SERVER_PORT, UserMain.resolveServerPort("abc"));
        assertEquals(UserMain.DEFAULT_SERVER_PORT, UserMain.resolveServerPort("0"));
        assertEquals(UserMain.DEFAULT_SERVER_PORT, UserMain.resolveServerPort("70000"));
        assertEquals(19123, UserMain.resolveServerPort("19123"));
    }

    @Test
    void embeddedServerEnabledUnlessExplicitlyFalse() {
        assertTrue(UserMain.isEmbeddedServerEnabled(null));
        assertTrue(UserMain.isEmbeddedServerEnabled("true"));
        assertFalse(UserMain.isEmbeddedServerEnabled("false"));
        assertFalse(UserMain.isEmbeddedServerEnabled(" FALSE "));
    }
}
