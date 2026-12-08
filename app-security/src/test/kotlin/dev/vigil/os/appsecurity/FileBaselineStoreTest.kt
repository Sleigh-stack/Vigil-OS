package dev.vigil.os.appsecurity

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The file-backed baseline store must persist across process restarts (the
 * whole point vs. the in-memory store) and tolerate corrupt files.
 */
class FileBaselineStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `fingerprints survive a fresh instance (restart simulation)`() {
        val dir = tmp.newFolder("security")

        val first = FileBaselineStore(dir)
        first.setFingerprint("com.app.one", "fp-1")

        // Simulate restart: new instance reading the same directory.
        val second = FileBaselineStore(dir)
        assertEquals("fp-1", second.fingerprintFor("com.app.one"))
        assertEquals(1, second.size())
    }

    @Test
    fun `missing file starts empty`() {
        val store = FileBaselineStore(tmp.newFolder())
        assertNull(store.fingerprintFor("com.app.none"))
        assertEquals(0, store.size())
    }

    @Test
    fun `corrupt file is treated as empty, never throws`() {
        val dir = tmp.newFolder("security")
        java.io.File(dir, "app-baselines.json").writeText("{ not json !!!")

        val store = FileBaselineStore(dir)
        assertEquals(0, store.size())
        assertNull(store.fingerprintFor("com.app.x"))
    }

    @Test
    fun `update overwrites the previous fingerprint`() = runBlocking(Dispatchers.IO) {
        val dir = tmp.newFolder("security")
        val store = FileBaselineStore(dir)
        store.setFingerprint("com.app", "old")
        store.setFingerprint("com.app", "new")

        // The in-memory value is immediately consistent...
        assertEquals("new", store.fingerprintFor("com.app"))
        // ...and the file catches up asynchronously.
        val persisted = FileBaselineStore(dir)
        var waited = 0
        while (persisted.fingerprintFor("com.app") != "new" && waited < 2000) {
            Thread.sleep(25)
            waited += 25
        }
        assertTrue(persisted.fingerprintFor("com.app") == "new")
        Unit
    }
}
