package com.onepass.services

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest

/**
 * A document URI need not support rename or sibling files. Keep both encrypted
 * versions in private storage until the provider returns the complete new bytes.
 * Both login paths and repository writes share this instance.
 */
internal class RecoverableVaultStore(
    private val documents: VaultDocumentStore,
    private val directory: File,
) : VaultDocumentStore {
    private fun journal(uri: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray())
        return directory.resolve(digest.joinToString("") { "%02x".format(it) })
    }

    @Synchronized
    override fun read(documentUri: String): ByteArray {
        val current = documents.read(documentUri)
        val pending = journal(documentUri)
        if (!pending.exists()) return current

        val (original, replacement) = java.io.DataInputStream(pending.inputStream().buffered()).use { input ->
            val size = input.readInt()
            check(size >= 0 && size < pending.length() - Int.SIZE_BYTES) { "Invalid vault recovery file" }
            ByteArray(size).also { input.readFully(it) } to input.readBytes()
        }
        // A completed write or rollback can be followed by a crash before cleanup.
        if (current.contentEquals(replacement) || (original.isNotEmpty() && current.contentEquals(original))) {
            pending.delete()
            return current
        }
        // Never overwrite an unrelated external edit with an old recovery copy.
        check(current.isPrefixOf(replacement) || current.isPrefixOf(original)) {
            "Vault changed during an interrupted save. The recovery copy has been retained."
        }
        val restored = if (original.isEmpty()) replacement else original
        writeVerified(documentUri, restored)
        pending.delete()
        return restored
    }

    @Synchronized
    override fun write(documentUri: String, bytes: ByteArray) {
        val original = read(documentUri)
        if (original.contentEquals(bytes)) return
        val pending = journal(documentUri)
        directory.mkdirs()
        val temp = File.createTempFile("save", ".tmp", directory)
        try {
            temp.outputStream().use { file ->
                val output = java.io.DataOutputStream(file)
                output.writeInt(original.size)
                output.write(original)
                output.write(bytes)
                file.fd.sync()
            }
            Files.move(temp.toPath(), pending.toPath(), ATOMIC_MOVE)
        } finally {
            temp.delete()
        }

        try {
            writeVerified(documentUri, bytes)
        } catch (error: Exception) {
            if (original.isNotEmpty()) {
                try {
                    writeVerified(documentUri, original)
                    pending.delete()
                } catch (rollback: Exception) {
                    error.addSuppressed(rollback)
                }
            }
            throw error
        }
        pending.delete()
    }

    private fun writeVerified(uri: String, bytes: ByteArray) {
        documents.write(uri, bytes)
        check(documents.read(uri).contentEquals(bytes)) { "Unable to verify saved vault" }
    }

    private fun ByteArray.isPrefixOf(other: ByteArray) =
        size < other.size && indices.all { this[it] == other[it] }
}
