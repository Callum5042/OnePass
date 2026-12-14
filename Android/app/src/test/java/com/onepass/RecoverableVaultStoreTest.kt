package com.onepass

import com.onepass.services.InvalidPasswordException
import com.onepass.services.RecoverableVaultStore
import com.onepass.services.VaultDocumentStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecoverableVaultStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val old = byteArrayOf(1, 2, 3)
    private val next = byteArrayOf(4, 5, 6)
    private val provider = object : VaultDocumentStore {
        var data = old
        var onWrite: (ByteArray) -> Unit = { data = it }
        override fun read(documentUri: String) = data
        override fun write(documentUri: String, bytes: ByteArray) = onWrite(bytes)
    }
    private fun store() = RecoverableVaultStore(provider, folder.root)

    private fun interruptAt(size: Int) {
        provider.onWrite = {
            provider.data = it.take(size).toByteArray()
            throw SimulatedProcessDeath()
        }
        assertThrows(SimulatedProcessDeath::class.java) { store().write("vault", next) }
        provider.onWrite = { provider.data = it }
    }

    @Test fun interruptedSaveRestoresPreviousBytesOnReopen() {
        for (size in 0 until next.size) {
            interruptAt(size)
            assertArrayEquals(old, store().read("vault"))
            assertArrayEquals(old, provider.data)
            assertTrue(folder.root.listFiles()!!.isEmpty())
        }
    }

    @Test fun completedWriteSurvivesCrashBeforeCleanup() {
        interruptAt(next.size)
        assertArrayEquals(next, store().read("vault"))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun interruptedCreationFinishesOnReopen() {
        provider.data = byteArrayOf()
        interruptAt(1)
        assertArrayEquals(next, store().read("vault"))
    }

    @Test fun externalEditIsNeverReplacedByPendingSave() {
        interruptAt(1)
        val external = byteArrayOf(7, 8)
        provider.data = external
        assertThrows(IllegalStateException::class.java) { store().read("vault") }
        assertArrayEquals(external, provider.data)
        assertEquals(1, folder.root.listFiles()!!.size)
    }

    @Test fun silentShortWriteFailsAndRollsBack() {
        provider.onWrite = { provider.data = if (it.contentEquals(next)) it.copyOf(1) else it }
        assertThrows(IllegalStateException::class.java) { store().write("vault", next) }
        assertArrayEquals(old, provider.data)
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun authenticationMessageCoversBothCauses() {
        assertEquals("The password is incorrect, or the vault is damaged or has been modified.",
            InvalidPasswordException().message)
    }

    private class SimulatedProcessDeath : Error()
}
