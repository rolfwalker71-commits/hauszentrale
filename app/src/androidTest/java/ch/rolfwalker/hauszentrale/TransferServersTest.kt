package ch.rolfwalker.hauszentrale

import androidx.test.ext.junit.runners.AndroidJUnit4
import ch.rolfwalker.hauszentrale.data.Secrets
import ch.rolfwalker.hauszentrale.data.Settings
import ch.rolfwalker.hauszentrale.home.Server
import ch.rolfwalker.hauszentrale.home.Servers
import ch.rolfwalker.hauszentrale.sync.Transfer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Packing and taking over further servers with their tokens on one device, without sending anything.
 * Changes the settings of the device: only run on an emulator, never on a box.
 */
@RunWith(AndroidJUnit4::class)
class TransferServersTest {
    @Test fun serversAndTokensArrive() {
        Servers.extra.forEach { Servers.remove(it.id) }
        val pve = Server("t1", Server.PVE, "Test Zwei", "https://10.0.2.2:9106", "root@pam!hz", "AA", false)
        val pbs = Server("t2", Server.PBS, "Test PBS", "https://10.0.2.2:9007", "root@pam!hz")
        Servers.save(pve); Servers.save(pbs)
        Secrets.set(pve.secretId, "erfunden-2"); Secrets.set(pbs.secretId, "erfunden-3")
        val p = Transfer.payload(false, true)
        val lines = Transfer.describe(p)
        assertTrue(lines.any { it == "Proxmox «Test Zwei»: https://10.0.2.2:9106 mit Token" })
        assertTrue(lines.any { it == "Backup Server «Test PBS»: https://10.0.2.2:9007 mit Token" })
        assertFalse(lines.any { "erfunden" in it }); assertFalse("erfunden" in Settings.serversRaw)

        // an empty device
        Servers.remove("t1"); Servers.remove("t2")
        assertFalse(Secrets.has("server_t1"))
        Transfer.apply(p)
        assertEquals(listOf(pve, pbs), Servers.extra)
        assertEquals("erfunden-2", Secrets.get("server_t1")); assertEquals("erfunden-3", Secrets.get("server_t2"))

        // a device that already has the backup server under another id keeps one entry and gets the token there
        Servers.remove("t1"); Servers.remove("t2")
        Servers.save(pbs.copy(id = "own")); Secrets.set("server_own", "alt")
        Transfer.apply(p)
        assertEquals(setOf("own", "t1"), Servers.extra.map { it.id }.toSet())
        assertEquals("erfunden-3", Secrets.get("server_own")); assertFalse(Secrets.has("server_t2"))
        Servers.extra.forEach { Servers.remove(it.id) }
    }
}
