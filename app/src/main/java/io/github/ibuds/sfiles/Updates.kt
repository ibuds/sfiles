package io.github.ibuds.sfiles

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub for a newer release each time the app opens and when Settings opens. The only network call
 * SFiles makes on its own; the automatic check can be turned off in Settings. Every release also carries the APK as "SFiles.apk", so [LATEST_APK] always points at the newest one.
 */
object Updates {
    const val REPO = "ibuds/sfiles"
    const val LATEST_APK = "https://github.com/$REPO/releases/latest/download/SFiles.apk"
    const val RELEASES = "https://github.com/$REPO/releases/latest"

    data class Release(val version: String, val apkUrl: String, val pageUrl: String)

    /** A newer release the user hasn't dismissed; shown as a card on Home. */
    var available by mutableStateOf<Release?>(null)
    var auto by mutableStateOf(true)
        private set
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)

    fun setAuto(ctx: Context, v: Boolean) { auto = v; prefs(ctx).edit().putBoolean("auto", v).apply() }

    /** "1.0.7" from "1.0.7-debug.1217.0930". */
    fun current(ctx: Context): String =
        (runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0").substringBefore('-')

    fun isNewer(remote: String, local: String): Boolean {
        val a = remote.split('.').map { it.toIntOrNull() ?: 0 }
        val b = local.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Latest published release, or throws. Blocking: call off the main thread. */
    fun fetch(): Release {
        val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "SFiles")
        try {
            if (c.responseCode != 200) throw java.io.IOException("GitHub answered ${c.responseCode}")
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val assets = j.optJSONArray("assets")
            var apk = LATEST_APK
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) { apk = a.optString("browser_download_url", apk); break }
            }
            return Release(j.optString("tag_name").removePrefix("v"), apk, j.optString("html_url", RELEASES))
        } finally { c.disconnect() }
    }

    /** Every time the app opens, quietly, when turned on. Offline is ignored until the next open. */
    fun autoCheck(ctx: Context) {
        val p = prefs(ctx)
        auto = p.getBoolean("auto", true)
        if (!auto) return
        Thread {
            try {
                val r = fetch()
                if (r.version != p.getString("skip", null) && isNewer(r.version, current(ctx))) available = r
            } catch (_: Exception) {}
        }.start()
    }

    /** "Later" on the Home card: don't show this version again (Settings can still find it). */
    fun skip(ctx: Context, r: Release) { prefs(ctx).edit().putString("skip", r.version).apply(); available = null }

    /** Downloads the APK into Download/ with a progress card, then opens the installer. */
    fun downloadAndInstall(ctx: Context, r: Release) {
        val dest = File(File(Fs.root, "Download").apply { mkdirs() }, "SFiles-${r.version}.apk")
        val part = File(dest.parentFile, ".${dest.name}.part")
        Ops.run(ctx, OpJob("Downloading SFiles ${r.version}", "Downloaded SFiles ${r.version}", emptyList(), { report ->
            val c = URL(r.apkUrl).openConnection() as HttpURLConnection // follows GitHub's redirect to its file host
            c.connectTimeout = 15000; c.readTimeout = 30000; c.setRequestProperty("User-Agent", "SFiles")
            try {
                if (c.responseCode != 200) return@OpJob "Download failed (${c.responseCode})"
                c.inputStream.use { i -> part.outputStream().use { o ->
                    val buf = ByteArray(128 * 1024)
                    while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); report(n.toLong()) }
                } }
                dest.delete()
                if (!part.renameTo(dest)) return@OpJob "Couldn't save the update"
                null
            } catch (e: OpCancelled) { part.delete(); throw e }
            catch (e: Exception) { part.delete(); "Download failed: ${e.message ?: "no connection"}" }
            finally { c.disconnect() }
        }) { msg -> if (msg == null) openFile(ctx, dest) })
    }

    fun openInBrowser(ctx: Context, url: String) {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { Toast.makeText(ctx, "No browser found", Toast.LENGTH_SHORT).show() }
    }
}
