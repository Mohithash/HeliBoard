// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.root

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64

interface BlobCipher { fun encrypt(plain: ByteArray): ByteArray; fun decrypt(blob: ByteArray): ByteArray }

class AesGcmBlobCipher(private val key: SecretKey) : BlobCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key); cipher.updateAAD(AAD)
        return cipher.iv + cipher.doFinal(plain)
    }
    override fun decrypt(blob: ByteArray): ByteArray {
        require(blob.size > IV_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(0, IV_SIZE))); cipher.updateAAD(AAD)
        return cipher.doFinal(blob.copyOfRange(IV_SIZE, blob.size))
    }
    private companion object { const val IV_SIZE = 12; val AAD = "heliboard-root-clipboard-v1".toByteArray() }
}

class AndroidClipboardBlobCipher : BlobCipher {
    private val delegate by lazy { AesGcmBlobCipher(key()) }
    override fun encrypt(plain: ByteArray) = delegate.encrypt(plain)
    override fun decrypt(blob: ByteArray) = delegate.decrypt(blob)
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    private companion object { const val ALIAS = "heliboard_root_clipboard_v1" }
}

@Serializable private data class StoredClipboard(val version: Int = 1, val entries: List<SecureClipboardEntry>)
@Serializable private data class EncryptedEnvelope(val version: Int = 1, val payload: String)

class SecureClipboardStore(
    private val file: File,
    private val cipher: BlobCipher,
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(
        File(context.noBackupFilesDir, "root_clipboard.enc"), AndroidClipboardBlobCipher(),
    )
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized fun entries(limits: ClipboardStoreLimits = ClipboardStoreLimits()): List<SecureClipboardEntry> {
        val current = load().let { prune(it, limits.normalized()) }
        return current.sortedByDescending { it.createdAt }
    }

    @Synchronized fun add(text: String, sourcePackage: String?, limits: ClipboardStoreLimits): StoreResult {
        val clean = text.replace("\u0000", "").trim()
        val safe = limits.normalized()
        if (clean.isEmpty()) return StoreResult.REJECTED_EMPTY
        if (clean.length > safe.maxItemChars || (safe.maxTotalBytes != 0 && clean.toByteArray().size > safe.maxTotalBytes)) return StoreResult.REJECTED_TOO_LARGE
        val current = prune(load(), safe).toMutableList()
        val existing = current.indexOfFirst { it.text == clean }
        if (existing >= 0) current.removeAt(existing)
        current += SecureClipboardEntry(
            id = fingerprint(clean), createdAt = now(), sourcePackage = sourcePackage,
            category = ClipboardCategorizer.category(clean), text = clean,
        )
        save(prune(current, safe))
        return if (existing >= 0) StoreResult.UPDATED_DUPLICATE else StoreResult.INSERTED
    }

    @Synchronized fun search(query: String, category: ClipboardCategory? = null, limits: ClipboardStoreLimits = ClipboardStoreLimits()) =
        entries(limits).filter { (category == null || it.category == category) && it.text.contains(query, ignoreCase = true) }

    @Synchronized fun clear() { file.delete(); File(file.path + ".tmp").delete() }

    @Synchronized fun exportPlaintext(limits: ClipboardStoreLimits = ClipboardStoreLimits()): String =
        Json { prettyPrint = true }.encodeToString(StoredClipboard(entries = entries(limits)))

    private fun load(): List<SecureClipboardEntry> = runCatching {
        if (!file.exists()) return emptyList()
        val envelope = json.decodeFromString<EncryptedEnvelope>(file.readText())
        require(envelope.version == 1)
        val plain = cipher.decrypt(Base64.decode(envelope.payload))
        val stored = json.decodeFromString<StoredClipboard>(plain.toString(Charsets.UTF_8))
        require(stored.version == 1)
        stored.entries
    }.getOrElse { emptyList() }

    private fun save(entries: List<SecureClipboardEntry>) {
        file.parentFile?.mkdirs()
        val plain = json.encodeToString(StoredClipboard(entries = entries)).toByteArray()
        val envelope = json.encodeToString(EncryptedEnvelope(payload = Base64.encode(cipher.encrypt(plain))))
        val temp = File(file.path + ".tmp")
        temp.writeText(envelope)
        check(temp.renameTo(file) || run { file.delete(); temp.renameTo(file) }) { "Could not atomically save clipboard" }
    }

    private fun prune(entries: List<SecureClipboardEntry>, limits: ClipboardStoreLimits): List<SecureClipboardEntry> {
        val cutoff = if (limits.retentionHours == 0) Long.MIN_VALUE else now() - limits.retentionHours * 60L * 60L * 1000L
        var bytes = 0
        return entries.asSequence().filter { it.createdAt >= cutoff }.sortedByDescending { it.createdAt }
            .filter { entry ->
                val size = entry.text.toByteArray().size
                if (limits.maxTotalBytes != 0 && bytes + size > limits.maxTotalBytes) false else { bytes += size; true }
            }.let { if (limits.maxItems == 0) it else it.take(limits.maxItems) }.toList()
    }

    private fun fingerprint(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        .take(12).joinToString("") { "%02x".format(it) }
}
