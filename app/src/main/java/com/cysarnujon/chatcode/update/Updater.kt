package com.cysarnujon.chatcode.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Atualização pelo último lançamento (Release) do repositório no GitHub. */
object Updater {
    private const val LATEST = "https://api.github.com/repos/Cysarnujon/chatcode/releases/latest"

    data class Release(val version: String, val apkUrl: String, val size: Long, val notes: String)

    sealed interface CheckResult {
        data class Available(val release: Release) : CheckResult
        data class UpToDate(val latest: String) : CheckResult
        data class Error(val message: String) : CheckResult
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun installedVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    fun isNewer(remote: String, installed: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").split('.', '-', '_')
            .map { p -> p.filter { it.isDigit() }.toIntOrNull() ?: 0 }
        val r = parts(remote); val i = parts(installed)
        for (k in 0 until maxOf(r.size, i.size)) {
            val a = r.getOrElse(k) { 0 }; val b = i.getOrElse(k) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    fun check(context: Context): CheckResult {
        val req = Request.Builder().url(LATEST)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ChatCode-Android").build()
        return try {
            http.newCall(req).execute().use { resp ->
                when {
                    resp.code == 404 -> CheckResult.Error("Ainda não há versão publicada (ou o repositório está privado).")
                    !resp.isSuccessful -> CheckResult.Error("Não consegui verificar (erro ${resp.code}).")
                    else -> {
                        val o = JSONObject(resp.body?.string().orEmpty())
                        val version = o.optString("tag_name").removePrefix("v").removePrefix("V")
                        val assets = o.optJSONArray("assets")
                        var url = ""; var size = -1L
                        if (assets != null) for (k in 0 until assets.length()) {
                            val a = assets.getJSONObject(k)
                            if (a.optString("name").endsWith(".apk", true)) {
                                url = a.optString("browser_download_url"); size = a.optLong("size", -1); break
                            }
                        }
                        if (url.isBlank()) CheckResult.Error("A versão $version não tem APK.")
                        else if (isNewer(version, installedVersion(context))) {
                            CheckResult.Available(Release(version, url, size, o.optString("body")))
                        } else CheckResult.UpToDate(version)
                    }
                }
            }
        } catch (e: Exception) {
            CheckResult.Error("Sem conexão para verificar a atualização.")
        }
    }

    /** Baixa o APK; [progress] recebe de 0 a 1. */
    fun download(context: Context, release: Release, progress: (Float) -> Unit): File {
        val dir = File(context.cacheDir, "atualizacoes").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "chatcode-${release.version}.apk")
        val req = Request.Builder().url(release.apkUrl).header("User-Agent", "ChatCode-Android").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw java.io.IOException("Download falhou (erro ${resp.code})")
            val body = resp.body ?: throw java.io.IOException("Download vazio")
            val total = body.contentLength().takeIf { it > 0 } ?: release.size
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int; var done = 0L
                    while (input.read(buf).also { read = it } >= 0) {
                        out.write(buf, 0, read); done += read
                        if (total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        if (release.size > 0 && file.length() != release.size) {
            file.delete(); throw java.io.IOException("Download incompleto. Tente de novo.")
        }
        return file
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.arquivos", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
