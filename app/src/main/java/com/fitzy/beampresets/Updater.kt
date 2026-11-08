package com.fitzy.beampresets

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(val versionCode: Long, val versionName: String, val apkUrl: String, val notes: String)

/** Checks the GitHub "latest" release for a newer APK and installs it. Network calls block. */
object Updater {
    private const val BASE = "https://github.com/Fitzy1590/Bose-sound/releases/download/latest/"

    @Suppress("DEPRECATION")
    fun installedVersion(context: Context): Pair<Long, String> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        return code to (info.versionName ?: "?")
    }

    private fun open(url: String): HttpURLConnection {
        var current = url
        // GitHub redirects release downloads to its file host; follow by hand to be safe.
        repeat(5) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 8000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "BeamPresets-updater")
            val code = conn.responseCode
            if (code in 300..399) {
                val next = conn.getHeaderField("Location") ?: throw IOException("Redirect without a location")
                conn.disconnect()
                current = URL(URL(current), next).toString()
            } else if (code == 404) {
                conn.disconnect()
                throw IOException("No release found. Is the Bose-sound repo public?")
            } else if (code !in 200..299) {
                conn.disconnect()
                throw IOException("GitHub returned HTTP $code")
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects")
    }

    /** Returns the newer release, or null if this install is up to date. */
    fun check(context: Context): UpdateInfo? {
        val conn = open(BASE + "version.json")
        val json = try {
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
        val latest = UpdateInfo(
            versionCode = json.getLong("versionCode"),
            versionName = json.optString("versionName", json.getLong("versionCode").toString()),
            apkUrl = BASE + json.optString("apk", "BeamPresets.apk"),
            notes = json.optString("notes", ""),
        )
        return if (latest.versionCode > installedVersion(context).first) latest else null
    }

    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /**
     * Downloads the APK into an install session and hands it to Android, which
     * asks the person to confirm. [progress] gets 0..100.
     */
    fun downloadAndInstall(context: Context, info: UpdateInfo, progress: (Int) -> Unit) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            val conn = open(info.apkUrl)
            try {
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    session.openWrite("BeamPresets.apk", 0, if (total > 0) total else -1).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastPct = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; progress(pct) }
                            }
                        }
                        session.fsync(out)
                    }
                }
            } finally {
                conn.disconnect()
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val intent = Intent(context, UpdateReceiver::class.java)
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        } catch (e: Exception) {
            session.abandon()
            throw e
        } finally {
            session.close()
        }
    }
}

/** Receives the installer's result: asks for confirmation, or reports success or failure. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { context.startActivity(it) }
            }
            PackageInstaller.STATUS_SUCCESS ->
                Toast.makeText(context, "Beam Presets updated", Toast.LENGTH_LONG).show()
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"
                Toast.makeText(context, "Update failed: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
