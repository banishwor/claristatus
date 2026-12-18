package com.claristatus.app.ui.components

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.claristatus.spike.NativeResult
import com.claristatus.spike.WaSpike
import com.claristatus.spike.nativeCall
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class Recipient(val ref: String, val label: String, val handle: String = "")
internal data class Directory(val owner: String, val contacts: List<Recipient>) {
    fun resolve(ref: String): Recipient? = if (ref.matches(Regex("n[0-9]{7,15}")))
        Recipient(ref, "Phone · •••• " + ref.takeLast(4)) else contacts.find { it.ref == ref }
}

internal data class DeliveryChoice(
    val owner: String, val direct: Boolean = false, val selected: String = "",
    val recent: List<String> = emptyList()
) {
    fun choose(ref: String) = copy(direct = true, selected = ref,
        recent = (listOf(ref) + recent.filterNot { it == ref }).take(5))
    fun forget(ref: String) = copy(selected = selected.takeUnless { it == ref }.orEmpty(), recent = recent - ref)
}

internal fun parseDirectory(raw: String): Directory? {
    val lines = raw.lines()
    val token = Regex("[0-9a-f]{64}")
    val owner = lines.firstOrNull()?.takeIf { token.matches(it) } ?: return null
    val contacts = lines.drop(1).mapNotNull { line ->
        val t = line.split('\t', limit = 4)
        if (t.size != 4 || !token.matches(t[0]) || !t[1].matches(Regex("c[0-9a-f]{16}"))) return@mapNotNull null
        val suffix = if (t[2].matches(Regex("[0-9]{4}"))) " · •••• " + t[2] else ""
        Recipient(t[0], t[3].ifBlank { "Contact" } + suffix, t[1])
    }.sortedBy { it.label.lowercase() }
    return Directory(owner,contacts)
}

// Only encrypted references and manually entered numbers persist. No names or send handles.
internal object DeliveryMemory {
    private const val alias = "claristatus.delivery.v1"
    private fun file(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir,"delivery.bin"))
    private fun salt(ctx: Context) = File(ctx.noBackupFilesDir,"delivery.salt")

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias,null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES","AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    @Synchronized fun clear(ctx: Context) {
        file(ctx).delete()
        salt(ctx).delete()
    }

    @Synchronized fun directory(ctx: Context): Directory? {
        val f = salt(ctx)
        val seed = if (f.length() == 64L) f.readText() else
            ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
                .also { f.writeText(it) }
        val raw = nativeCall { WaSpike.nativeDeliveryDirectory(seed) }
        return parseDirectory((raw as? NativeResult.Ok)?.value.orEmpty())
    }

    @Synchronized fun read(ctx: Context, owner: String): DeliveryChoice {
        val data = file(ctx)
        if (!data.baseFile.exists()) return DeliveryChoice(owner)
        return runCatching {
            val bytes = data.readFully()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
            cipher.updateAAD(owner.toByteArray())
            val fields = cipher.doFinal(bytes,12,bytes.size-12).decodeToString().split('|')
            DeliveryChoice(owner,fields[0]=="true",fields[1],fields.drop(2).filter { it.isNotEmpty() }.take(5))
        }.getOrElse {
            data.delete()
            DeliveryChoice(owner)
        }
    }

    @Synchronized fun save(ctx: Context, value: DeliveryChoice): Boolean = runCatching {
        if (directory(ctx)?.owner != value.owner) return false
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(value.owner.toByteArray())
        val payload = (listOf(value.direct.toString(),value.selected)+value.recent).joinToString("|")
        val encrypted = cipher.iv + cipher.doFinal(payload.toByteArray())
        val data = file(ctx)
        val stream = data.startWrite()
        try {
            stream.write(encrypted)
            data.finishWrite(stream)
        } catch (e: Exception) {
            data.failWrite(stream)
            throw e
        }
        true
    }.getOrDefault(false)
}
