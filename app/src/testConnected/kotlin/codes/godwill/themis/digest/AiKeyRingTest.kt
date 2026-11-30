package codes.godwill.themis.digest

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.digest.key.AiKeyRing
import codes.godwill.themis.digest.key.AiProvider
import codes.godwill.themis.digest.key.ApiKeyBusy
import codes.godwill.themis.digest.key.ApiKeyStore
import codes.godwill.themis.digest.key.ApiKeyUnavailable
import codes.godwill.themis.digest.key.KeyEntryProblem
import codes.godwill.themis.testing.SoftwareWrapper
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Several named keys, each encrypted on its own; with a software AES-GCM standing in for the Android Keystore. */
@RunWith(AndroidJUnit4::class)
class AiKeyRingTest {
    private val dir = Files.createTempDirectory("themis-ai-keys").toFile()
    private val aead = SoftwareAead()
    private var now = 1_000L
    private var destroyed = 0
    private fun ring(legacy: ApiKeyStore? = null) = AiKeyRing(dir, aead, legacy, legacy?.let { dir.resolve(ApiKeyStore.FILE_NAME) }, { destroyed++ }, clock = { now })

    private val a = DigestTestData.KEY_A
    private val b = DigestTestData.KEY_B

    @Test fun `keys are added with names, the newest made active, and read back from a later instance`() {
        val r = ring()
        assertNull(r.add("Personal", a.toCharArray()))
        assertNull(r.add("  Work\n", b.toCharArray()))
        val list = ring().list()
        assertEquals(listOf("Personal", "Work"), list.keys.map { it.name })
        assertEquals(list.keys[1].id, list.activeId)
        assertEquals(AiProvider.ANTHROPIC, list.keys[0].provider)
        assertEquals(ApiKey(a), ring().read(list.keys[0].id))
        assertEquals(ApiKey(b), ring().read(list.keys[1].id))
        assertNull(ring().read("ffffffffffffffff"))
    }

    @Test fun `a blank name gets a default, and a name is one clean line of at most thirty characters`() {
        val r = ring()
        r.add("", a.toCharArray())
        r.add(null, b.toCharArray())
        assertEquals(listOf("My key", "Key 2"), r.list().keys.map { it.name })
        val id = r.list().keys[0].id
        assertTrue(r.rename(id, "A\u0000very\nlong name " + "x".repeat(50)))
        assertEquals(30, r.list().keys[0].name.length)
        assertFalse(r.list().keys[0].name.contains('\n'))
        assertFalse(r.rename(id, "   "), "a blank rename is refused")
        assertFalse(r.rename("ffffffffffffffff", "Nope"))
    }

    @Test fun `only a hint is ever shown - the public prefix and the last four characters`() {
        val r = ring()
        r.add("Personal", a.toCharArray())
        val info = r.list().keys.single()
        assertEquals("sk-ant-api03…0000", info.hint)
        assertFalse(info.toString().contains("0000") || info.toString().contains("Personal"))
        assertFalse(r.list().toString().contains("Personal"))
        // A short key shows only the provider's prefix and its end, never most of itself.
        assertEquals("sk-ant-…WXYZ", AiKeyRing.hintOf("sk-ant-ABCDEFGHIJKWXYZ"))
    }

    @Test fun `one tap switches the active key, and removing it falls back to another`() {
        val r = ring()
        r.add("Personal", a.toCharArray())
        r.add("Work", b.toCharArray())
        val (p, w) = r.list().keys
        assertTrue(r.setActive(p.id))
        assertEquals(p.id, ring().list().activeId)
        assertFalse(r.setActive("ffffffffffffffff"))
        r.remove(p.id)
        assertEquals(w.id, r.list().activeId)
        assertEquals(0, destroyed, "the wrapping key stays while a key is left")
        assertFalse(dir.listFiles()!!.any { it.name.contains(p.id) }, "the removed key's file is gone")
        r.remove(w.id)
        assertEquals(1, destroyed, "the last key out takes the keystore key with it")
        assertTrue(r.list().keys.isEmpty())
    }

    @Test fun `each key is stored apart, encrypted, with its own IV, and opens only as itself`() {
        val r = ring()
        r.add("Personal", a.toCharArray())
        r.add("Work", b.toCharArray())
        val (p, w) = r.list().keys
        val fp = dir.resolve("ai-key-${p.id}.v1")
        val fw = dir.resolve("ai-key-${w.id}.v1")
        for (f in listOf(fp, fw, dir.resolve("ai-keys.v1.json"))) {
            val text = String(f.readBytes(), Charsets.ISO_8859_1)
            assertFalse(text.contains("sk-ant-api03-") || text.contains("TESTKEY"), f.name)
        }
        assertNotEquals(fp.readBytes().copyOfRange(5, 17).toList(), fw.readBytes().copyOfRange(5, 17).toList(), "a fresh IV each")
        // One key's file copied over the other's never opens: the associated data names the id.
        fw.writeBytes(fp.readBytes())
        assertFailsWith<ApiKeyUnavailable> { r.read(w.id) }
        assertEquals(ApiKey(a), r.read(p.id))
        // Another phone's keystore key: never readable.
        assertFailsWith<ApiKeyUnavailable> { AiKeyRing(dir, SoftwareAead()).read(p.id) }
        // Damaged, or gone while listed.
        fp.writeBytes(byteArrayOf(1, 2, 3))
        assertFailsWith<ApiKeyUnavailable> { r.read(p.id) }
        fp.delete()
        assertFailsWith<ApiKeyUnavailable> { r.read(p.id) }
    }

    @Test fun `a keystore that is only busy keeps the key and says so`() {
        val busy = object : codes.godwill.themis.digest.key.AeadWrapper {
            override fun seal(plain: ByteArray, aad: ByteArray) = aead.seal(plain, aad)
            override fun open(wrapped: SecretWrapper.Wrapped, aad: ByteArray): ByteArray = throw java.security.ProviderException("busy")
        }
        val r = AiKeyRing(dir, busy)
        r.add("Personal", a.toCharArray())
        assertFailsWith<ApiKeyBusy> { r.read(r.list().keys.single().id) }
        assertEquals(1, r.list().keys.size)
    }

    @Test fun `the typed key is wiped, a wrong shape is refused, and at most ten are kept`() {
        val r = ring()
        val typed = a.toCharArray()
        r.add("Personal", typed)
        assertTrue(typed.all { it == '\u0000' })
        val bad = "sk-ant-short".toCharArray()
        assertEquals(KeyEntryProblem.NOT_A_KEY, r.add("x", bad))
        assertTrue(bad.all { it == '\u0000' })
        repeat(AiKeyRing.MAX_KEYS - 1) { r.add("k$it", b.toCharArray()) }
        val extra = b.toCharArray()
        assertEquals(KeyEntryProblem.TOO_MANY, r.add("one more", extra))
        assertTrue(extra.all { it == '\u0000' })
        assertEquals(AiKeyRing.MAX_KEYS, r.list().keys.size)
    }

    @Test fun `the single saved key of the first connected build moves in once, as My key, and its file goes`() {
        val legacyWrapper = SoftwareWrapper()
        val legacyFile = dir.resolve(ApiKeyStore.FILE_NAME)
        val legacy = ApiKeyStore(legacyFile, legacyWrapper)
        assertNull(legacy.save(a.toCharArray()))
        val r = ring(legacy)
        val list = r.list()
        assertEquals(listOf("My key"), list.keys.map { it.name })
        assertEquals(list.keys.single().id, list.activeId)
        assertEquals(ApiKey(a), r.read(list.activeId!!))
        assertFalse(legacyFile.exists(), "the old file is deleted")
        assertEquals(0, destroyed, "the keystore key is not destroyed by the move")
        // Not twice, even if the old file came back.
        ApiKeyStore(legacyFile, legacyWrapper).save(b.toCharArray())
        assertEquals(1, ring(ApiKeyStore(legacyFile, legacyWrapper)).list().keys.size)
        assertFalse(legacyFile.exists())
    }

    @Test fun `an old key that can never be read is dropped, and a busy one waits`() {
        val legacyFile = dir.resolve(ApiKeyStore.FILE_NAME)
        ApiKeyStore(legacyFile, SoftwareWrapper()).save(a.toCharArray())
        // Wrapped by a key this phone no longer has.
        assertTrue(ring(ApiKeyStore(legacyFile, SoftwareWrapper())).list().keys.isEmpty())
        assertFalse(legacyFile.exists())

        val w = SoftwareWrapper()
        ApiKeyStore(legacyFile, w).save(a.toCharArray())
        val busy = object : SecretWrapper {
            override fun wrap(plain: ByteArray) = w.wrap(plain)
            override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray = throw java.security.ProviderException("busy")
        }
        val dir2 = Files.createTempDirectory("themis-ai-keys2").toFile()
        val file2 = dir2.resolve(ApiKeyStore.FILE_NAME)
        legacyFile.copyTo(file2)
        assertTrue(AiKeyRing(dir2, aead, ApiKeyStore(file2, busy), file2).list().keys.isEmpty())
        assertTrue(file2.exists(), "kept for next time")
        assertEquals(1, AiKeyRing(dir2, aead, ApiKeyStore(file2, w), file2).list().keys.size)
    }

    @Test fun `a damaged list lists nothing and leaves no key file behind`() {
        val r = ring()
        r.add("Personal", a.toCharArray())
        dir.resolve("ai-keys.v1.json").writeText("{not json")
        assertTrue(ring().list().keys.isEmpty())
        assertFalse(dir.listFiles()!!.any { it.name.startsWith("ai-key-") })
    }

    @Test fun `the keys live in the folder they are given, which is no-backup storage on the phone`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val r = AiKeyRing(app.noBackupFilesDir, aead)
        r.add("Personal", a.toCharArray())
        assertTrue(app.noBackupFilesDir.resolve("ai-keys.v1.json").exists())
        r.remove(r.list().keys.single().id)
    }
}
