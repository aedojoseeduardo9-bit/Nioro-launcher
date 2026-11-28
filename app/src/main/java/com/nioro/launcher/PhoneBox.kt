package com.nioro.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Modo PhoneBox: usa la app oficial de PhoneBox (github.com/ersinkoc/phonebox, licencia MIT, de Ersin Koç)
 * como panel de escritorio del ordenador.
 *
 * No se copia dentro de Nioro a propósito: el programa del PC solo acepta la app oficial (comprueba su
 * nombre de paquete y su clave por USB), así que una copia dejaría de emparejar. Nioro la instala con un
 * toque (última versión de su GitHub, comprobada con su SHA-256), la abre al conectar el cargador o al
 * pulsar Inicio estando ya en el inicio, y siempre se vuelve a Nioro con el botón de Inicio.
 */
object PhoneBox {
    const val PKG = "net.oxog.phonebox.deskpanel"
    const val REPO = "https://github.com/ersinkoc/phonebox"
    const val PC_GUIDE = "https://github.com/ersinkoc/phonebox/blob/main/docs/README.es.md"
    const val APK_NAME = "PhoneBox.apk"

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile var busy = false
        private set

    /** cuándo se volvió a Nioro desde el panel (para no reabrirlo enseguida) */
    var lastOpened = 0L
        private set

    fun installed(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(PKG, 0)
        true
    } catch (t: Throwable) {
        false
    }

    fun versionName(ctx: Context): String? = try {
        ctx.packageManager.getPackageInfo(PKG, 0).versionName
    } catch (t: Throwable) {
        null
    }

    fun on(): Boolean = S.b(S.PB_ON)

    fun charging(ctx: Context): Boolean = try {
        val bi = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        (bi?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    } catch (t: Throwable) {
        false
    }

    /** abre el panel de PhoneBox a pantalla completa; false si no está instalado */
    fun open(act: Activity): Boolean {
        if (!installed(act)) return false
        val i = act.packageManager.getLaunchIntentForPackage(PKG) ?: Intent().setClassName(PKG, "$PKG.MainActivity")
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            act.startActivity(i)
            @Suppress("DEPRECATION")
            act.overridePendingTransition(R.anim.zoom_in_soft, R.anim.stay)
            lastOpened = System.currentTimeMillis()
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** al conectar el cargador: se abre si el modo está activo y elige "mientras carga" */
    fun onPowerConnected(act: Activity): Boolean = on() && S.i(S.PB_WHEN) == 0 && open(act)

    /** Inicio pulsado estando ya en el inicio: se abre si el modo está activo (siempre, o solo cargando) */
    fun onHomeAgain(act: Activity): Boolean =
        on() && (S.i(S.PB_WHEN) == 1 || charging(act)) && open(act)

    fun apkFile(ctx: Context): File {
        val dir = File(ctx.applicationContext.cacheDir, "update")
        dir.mkdirs()
        return File(dir, APK_NAME)
    }

    // ---------------------------------------------------------------- Instalar
    private fun connect(url: String, follow: Boolean): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = follow
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "NioroLauncher")
        return c
    }

    /** la última versión publicada: GitHub redirige ".../releases/latest" a ".../releases/tag/vX.Y.Z" */
    private fun latestVersion(): String {
        var u = "$REPO/releases/latest"
        repeat(5) {
            val c = connect(u, false)
            val code = c.responseCode
            val loc = c.getHeaderField("Location")
            c.disconnect()
            if (code in 300..399 && loc != null) {
                val i = loc.indexOf("/tag/")
                if (i >= 0) return loc.substring(i + 5).removePrefix("v").trim('/')
                u = URL(URL(u), loc).toString()
            } else throw IllegalStateException("no se encontró la última versión (HTTP $code)")
        }
        throw IllegalStateException("demasiadas redirecciones")
    }

    private fun readText(url: String): String {
        var u = url
        repeat(6) {
            val c = connect(u, false)
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IllegalStateException("redirección sin destino")
                c.disconnect()
                u = URL(URL(u), loc).toString()
            } else {
                if (code != 200) {
                    c.disconnect()
                    throw IllegalStateException("HTTP $code")
                }
                val t = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                return t
            }
        }
        throw IllegalStateException("demasiadas redirecciones")
    }

    /**
     * Descarga la última PhoneBox, comprueba su SHA-256 con la lista publicada y abre el instalador del sistema.
     * progress(0..100); done(null) si se abrió el instalador o done(mensaje) si algo falló.
     */
    fun install(ctx: Context, progress: (Int) -> Unit, done: (String?) -> Unit) {
        if (busy) return
        val app = ctx.applicationContext
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            for (i in listOf(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.packageName)),
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
                Intent(Settings.ACTION_SECURITY_SETTINGS)
            )) {
                try {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    app.startActivity(i)
                    break
                } catch (t: Throwable) {
                }
            }
            done("Permite «Instalar apps desconocidas» para Nioro Launcher y vuelve a tocar Instalar")
            return
        }
        busy = true
        exec.execute {
            var err: String? = null
            try {
                val ver = latestVersion()
                val base = "$REPO/releases/download/v$ver"
                val name = "PhoneBox-$ver.apk"
                // la huella publicada de esa versión
                val sums = readText("$base/SHA256SUMS-$ver.txt")
                val want = sums.lineSequence().map { it.trim() }
                    .firstOrNull { it.endsWith(name) }?.split(Regex("\\s+"))?.firstOrNull()?.lowercase()
                    ?: throw IllegalStateException("la versión $ver no trae la huella del APK")
                // descarga con progreso, calculando la huella a la vez
                var u = "$base/$name"
                var c: HttpURLConnection? = null
                for (k in 0 until 6) {
                    val cc = connect(u, false)
                    val code = cc.responseCode
                    if (code in 300..399) {
                        u = URL(URL(u), cc.getHeaderField("Location") ?: throw IllegalStateException("redirección sin destino")).toString()
                        cc.disconnect()
                    } else if (code == 200) {
                        c = cc
                        break
                    } else {
                        cc.disconnect()
                        throw IllegalStateException("HTTP $code")
                    }
                }
                val conn = c ?: throw IllegalStateException("demasiadas redirecciones")
                val total = conn.contentLengthLong
                val md = MessageDigest.getInstance("SHA-256")
                val f = apkFile(app)
                var read = 0L
                var last = -1
                conn.inputStream.use { ins ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            md.update(buf, 0, n)
                            read += n
                            val pct = if (total > 0) (read * 100 / total).toInt() else ((read / (60 * 1024)).toInt()).coerceAtMost(95)
                            if (pct != last) {
                                last = pct
                                main.post { progress(pct) }
                            }
                        }
                    }
                }
                conn.disconnect()
                val got = md.digest().joinToString("") { "%02x".format(it) }
                if (got != want) {
                    f.delete()
                    throw IllegalStateException("el archivo descargado no coincide con su huella (se borró)")
                }
                // el instalador del sistema (pide confirmar; es otra app)
                val i = Intent(Intent.ACTION_VIEW)
                i.setDataAndType(ApkProvider.uri(app, APK_NAME), ApkProvider.MIME)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                app.startActivity(i)
            } catch (t: Throwable) {
                err = "No se pudo instalar PhoneBox: " + (t.message ?: t.javaClass.simpleName)
            }
            busy = false
            main.post { done(err) }
        }
    }
}
