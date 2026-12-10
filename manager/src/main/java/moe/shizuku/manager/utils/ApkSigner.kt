package moe.shizuku.manager.utils

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.android.apksig.ApkSigner
import moe.shizuku.manager.application
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStore.PrivateKeyEntry
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import java.util.Locale

object ApkSigner {

    private const val KEY_ALIAS = "key"
    private const val KEY_PASS = "keypass"
    private const val KEYSTORE_NAME = "signing-key.bks"
    private const val KEYSTORE_PASS = "storepass"

    private val appContext: Context
        get() = application

    val keystoreFile: File
        get() = File(appContext.filesDir, KEYSTORE_NAME)

    init {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
    }

    fun sign(input: File, output: File, key: PrivateKeyEntry) {
        val cert = key.certificate as X509Certificate

        ApkSigner.Builder(
            listOf(
                ApkSigner.SignerConfig.Builder(
                    "ShizukuSigner",
                    key.privateKey,
                    listOf(cert)
                ).build()
            )
        )
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(false)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(false)
            .build()
            .sign()
    }

    fun getSigningKey(createIfNeeded: Boolean = false): PrivateKeyEntry =
        if (keystoreFile.exists()) {
            loadKey()
        } else {
            try {
                getSelfSigningKey()
            } catch (e: IOException) {
                if (createIfNeeded) {
                    createSigningKey()
                } else {
                    throw IllegalStateException("Signing key does not exist", e)
                }
            }
        }

    private fun getSelfSigningKey(): PrivateKeyEntry {
        val tempFile = File(appContext.filesDir, "$KEYSTORE_NAME.tmp")
        try {
            appContext.assets.open(KEYSTORE_NAME).use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (!tempFile.renameTo(keystoreFile)) {
                tempFile.copyTo(keystoreFile, overwrite = true)
                tempFile.delete()
            }
        } catch (e: IOException) {
            tempFile.delete()
            keystoreFile.delete()
            throw e
        }

        val key = try {
            loadKey()
        } catch (e: Exception) {
            keystoreFile.delete()
            throw e
        }

        if (!key.matchesAppCert()) {
            keystoreFile.delete()
            throw IllegalStateException("Signing key does not match app certificate")
        }
        return key
    }

    private fun createSigningKey(): PrivateKeyEntry {
        val keystoreParameters = generatePrivateKeyAndCert()
        writeKeyStore(keystoreParameters)
        return loadKey()
    }

    private fun generatePrivateKeyAndCert(): PrivateKeyCertificatePair {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048)
        }.generateKeyPair()

        val now = Date()
        val validUntil = Date(now.time + 3650L * 24 * 60 * 60 * 1000)
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)

        val name = X500Name("CN=Shizuku")
        val certHolder = X509v3CertificateBuilder(
            name,
            serial,
            now,
            validUntil,
            Locale.ENGLISH,
            name,
            SubjectPublicKeyInfo.getInstance(keyPair.public.encoded)
        ).build(
            JcaContentSignerBuilder("SHA256withRSA")
                .build(keyPair.private)
        )

        val cert = JcaX509CertificateConverter().getCertificate(certHolder)

        return PrivateKeyCertificatePair(keyPair.private, cert)
    }

    private fun writeKeyStore(pair: PrivateKeyCertificatePair) {
        val ks = KeyStore.getInstance("BKS", BouncyCastleProvider.PROVIDER_NAME).apply {
            load(null)
            setKeyEntry(
                KEY_ALIAS,
                pair.privateKey,
                KEY_PASS.toCharArray(),
                arrayOf(pair.certificate)
            )
        }

        keystoreFile.outputStream().use {
            ks.store(it, KEYSTORE_PASS.toCharArray())
        }
    }

    private fun loadKey(): PrivateKeyEntry {
        val ks = KeyStore.getInstance("BKS", BouncyCastleProvider.PROVIDER_NAME).apply {
            keystoreFile.inputStream().use { input ->
                load(input, KEYSTORE_PASS.toCharArray())
            }
        }

        return ks.getEntry(KEY_ALIAS, KeyStore.PasswordProtection(KEY_PASS.toCharArray()))
            as PrivateKeyEntry
    }

    private data class PrivateKeyCertificatePair(
        val privateKey: PrivateKey,
        val certificate: X509Certificate
    )

    private fun getAppCertificate(): X509Certificate {
        val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getPackageInfo(
                    appContext.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getPackageInfo(
                    appContext.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
            }
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            val info = appContext.packageManager.getPackageInfo(
                appContext.packageName,
                PackageManager.GET_SIGNATURES
            )
            @Suppress("DEPRECATION")
            info.signatures
        } ?: emptyArray()

        require(signers.isNotEmpty()) { "No signing certificates found" }

        val certBytes = signers[0].toByteArray()
        val factory = CertificateFactory.getInstance("X.509")
        return certBytes.inputStream().use {
            factory.generateCertificate(it) as X509Certificate
        }
    }

    private fun PrivateKeyEntry.matchesAppCert(): Boolean {
        val appCert = getAppCertificate()
        val keyCert = this.certificate as X509Certificate
        return appCert.publicKey.encoded.contentEquals(keyCert.publicKey.encoded)
    }
}
