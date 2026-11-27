package com.nioro.launcher

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.net.URLEncoder

/**
 * Búsquedas fuera del launcher cuando ninguna app instalada coincide con lo escrito:
 *  - en Play Store (por si es una app que aún no tienes),
 *  - en Google con Chrome (para todo lo demás); si lo escrito es una dirección web, se abre tal cual.
 * Cada una prueba primero la app oficial y, si no está, la alternativa que haya en el móvil.
 */
object WebSearch {
    private const val CHROME = "com.android.chrome"
    private const val STORE = "com.android.vending"

    private fun enc(q: String): String = URLEncoder.encode(q.trim(), "UTF-8")

    /** ¿parece una dirección web? (sin espacios y con un punto: «youtube.com», «es.wikipedia.org/wiki/...») */
    fun isUrl(q: String): Boolean {
        val t = q.trim()
        if (t.isEmpty() || t.contains(' ')) return false
        if (t.startsWith("http://", true) || t.startsWith("https://", true)) return true
        val host = t.substringBefore('/')
        val dot = host.lastIndexOf('.')
        return dot > 0 && host.length - dot - 1 >= 2 && host.substring(dot + 1).all { it.isLetter() }
    }

    private fun start(ctx: Context, vararg tries: Intent): Boolean {
        for (i in tries) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
                return true
            } catch (t: Throwable) {
            }
        }
        Toast.makeText(ctx, "No hay ninguna app para buscar eso", Toast.LENGTH_SHORT).show()
        return false
    }

    /** busca una app en Play Store (o en la web de Play Store si la tienda no está) */
    fun playStore(ctx: Context, q: String): Boolean {
        if (q.isBlank()) return false
        val market = Uri.parse("market://search?q=" + enc(q) + "&c=apps")
        val web = Uri.parse("https://play.google.com/store/search?q=" + enc(q) + "&c=apps")
        return start(
            ctx,
            Intent(Intent.ACTION_VIEW, market).setPackage(STORE),
            Intent(Intent.ACTION_VIEW, market),
            Intent(Intent.ACTION_VIEW, web)
        )
    }

    /** busca en Google con Chrome (o abre la dirección web); si no hay Chrome, con el navegador que haya */
    fun google(ctx: Context, q: String): Boolean {
        if (q.isBlank()) return false
        val t = q.trim()
        val uri = if (isUrl(t)) Uri.parse(if (t.startsWith("http", true)) t else "https://$t")
        else Uri.parse("https://www.google.com/search?q=" + enc(t))
        return start(
            ctx,
            Intent(Intent.ACTION_VIEW, uri).setPackage(CHROME),
            Intent(Intent.ACTION_VIEW, uri),
            Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, t)
        )
    }
}
