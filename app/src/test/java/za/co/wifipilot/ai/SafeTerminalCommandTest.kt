package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafeTerminalCommandTest {
    @Test fun acceptsOnlyDocumentedCommands() {
        assertEquals(SafeTerminalCommand.Action.WIFI_STATUS, SafeTerminalCommand.parse("wifi status"))
        assertEquals(SafeTerminalCommand.Action.WIFI_RECOVER, SafeTerminalCommand.parse(" WIFI RECOVER "))
        assertEquals(SafeTerminalCommand.Action.NETWORK_STATUS, SafeTerminalCommand.parse("network status"))
    }

    @Test fun rejectsShellInjectionAndUnknownCommands() {
        assertNull(SafeTerminalCommand.parse("wifi status; reboot"))
        assertNull(SafeTerminalCommand.parse("sh -c id"))
        assertNull(SafeTerminalCommand.parse("wifi set-wifi-enabled disabled"))
        assertNull(SafeTerminalCommand.parse("cat /data/system/packages.xml"))
    }
}
