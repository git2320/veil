package app.veil.vault

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object VaultBiometric {
    private const val ALIAS = "veil_vault_bio"
    private const val FILE_NAME = "gfx_shader.bio"

    private fun bioFile(context: Context) = File(context.noBackupFilesDir, FILE_NAME)

    fun isSupported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        if (Build.VERSION.SDK_INT >= 29) {
            val bm = context.getSystemService(BiometricManager::class.java) ?: return false
            @Suppress("DEPRECATION")
            return bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        }
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
    }

    fun isEnrolled(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 28 && bioFile(context).exists() && isSupported(context)

    fun disable(context: Context) {
        bioFile(context).delete()
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        }
    }

    private fun ensureKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    fun enable(
        context: Context,
        dek: ByteArray,
        title: String,
        cancel: String,
        onResult: (Boolean) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < 28) { onResult(false); return }
        val cipher = runCatching {
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, ensureKey()) }
        }.getOrElse {
            disable(context)
            runCatching {
                Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, ensureKey()) }
            }.getOrNull()
        } ?: run { onResult(false); return }

        val prompt = BiometricPrompt.Builder(context)
            .setTitle(title)
            .setNegativeButton(cancel, context.mainExecutor) { _, _ -> onResult(false) }
            .build()
        prompt.authenticate(
            BiometricPrompt.CryptoObject(cipher),
            CancellationSignal(),
            context.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val c = result.cryptoObject?.cipher ?: run { onResult(false); return }
                    val ok = runCatching {
                        val enc = c.doFinal(dek)
                        val iv = c.iv
                        bioFile(context).writeBytes(byteArrayOf(iv.size.toByte()) + iv + enc)
                        true
                    }.getOrElse { false }
                    onResult(ok)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = onResult(false)
                override fun onAuthenticationFailed() {}
            },
        )
    }

    fun unlock(
        context: Context,
        title: String,
        cancel: String,
        onDek: (ByteArray?) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < 28) { onDek(null); return }
        val blob = runCatching { bioFile(context).readBytes() }.getOrNull()
        if (blob == null || blob.size < 2) { onDek(null); return }
        val ivLen = blob[0].toInt() and 0xFF
        if (blob.size <= 1 + ivLen) { onDek(null); return }
        val iv = blob.copyOfRange(1, 1 + ivLen)
        val enc = blob.copyOfRange(1 + ivLen, blob.size)
        val cipher = runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = ks.getKey(ALIAS, null) as? SecretKey ?: return@runCatching null
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            }
        }.getOrNull() ?: run {
            disable(context)
            onDek(null)
            return
        }

        val prompt = BiometricPrompt.Builder(context)
            .setTitle(title)
            .setNegativeButton(cancel, context.mainExecutor) { _, _ -> onDek(null) }
            .build()
        prompt.authenticate(
            BiometricPrompt.CryptoObject(cipher),
            CancellationSignal(),
            context.mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val c = result.cryptoObject?.cipher ?: run { onDek(null); return }
                    val dek = runCatching { c.doFinal(enc) }.getOrNull()
                    onDek(dek)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = onDek(null)
                override fun onAuthenticationFailed() {}
            },
        )
    }
}
