package io.github.chamukalabs.ekigere.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import io.github.chamukalabs.ekigere.EkigereApp
import java.io.File
import java.security.MessageDigest

private const val BUFFER_BYTES = 64 * 1024

/** Checks a downloaded file and hands it to Android, which always asks the owner before it installs. */
class Installer(private val context: Context) {
    private val packages = context.packageManager
    private val sessions = packages.packageInstaller

    val installedCode: Long get() = packages.getPackageInfo(context.packageName, 0).longVersionCode
    val allowed: Boolean get() = packages.canRequestPackageInstalls()

    /** Null when [apk] is the announced build of this app, or what is wrong with it. */
    fun problem(apk: File, build: Build): String? {
        if (apk.length() != build.bytes || sha256(apk) != build.sha256) return "The download was damaged. Download it again."
        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val info = packages.getPackageArchiveInfo(apk.path, flags) ?: return "The download is not an app."
        if (info.packageName != context.packageName || info.longVersionCode != build.code.toLong()) return "The download is not the announced version."
        val signers = signers(info)
        // Some Android versions cannot read the signer of a file. Android refuses another signer at the install anyway.
        if (signers.isNotEmpty() && signers != signers(packages.getPackageInfo(context.packageName, flags))) {
            return "This copy of Ekigere was signed with another key, so it cannot be updated from here."
        }
        return null
    }

    /** [onSession] gets the session before it can answer. Its answers arrive in [InstallResult]. */
    fun start(apk: File, onSession: (Int) -> Unit) {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setSize(apk.length())
        params.setAppPackageName(context.packageName)
        val id = sessions.createSession(params)
        onSession(id)
        try {
            sessions.openSession(id).use { session ->
                session.openWrite(apk.name, 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out, BUFFER_BYTES) }
                    session.fsync(out)
                }
                // Mutable, because the installer adds its answer.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallResult::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            abandon(id)
            throw e
        }
    }

    fun abandon(id: Int) {
        runCatching { sessions.abandonSession(id) }
    }

    /** Sessions of an earlier run would otherwise keep a second copy of the file. */
    fun abandonAll() = sessions.mySessions.forEach { abandon(it.sessionId) }

    private fun signers(info: PackageInfo): Set<String> {
        @Suppress("DEPRECATION")
        val found = info.signingInfo?.apkContentsSigners ?: info.signatures
        return found.orEmpty().map { it.toCharsString() }.toSet()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Android's answer to an install: first "ask the owner", later how it ended. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        @Suppress("DEPRECATION")
        val question = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        (context.applicationContext as EkigereApp).updates.onAnswer(session, status, question, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
