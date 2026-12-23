package com.nioro.launcher

import android.app.ActivityManager
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.StatFs
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Widgets del inicio: catálogo, datos guardados y dibujo. Sin permisos ni red. */
object Widgets {
    class Kind(val id: String, val name: String, val wide: Boolean)

    val KINDS = arrayOf(
        Kind("music", "Música", true), Kind("vinyl", "Tocadiscos", false),
        Kind("clock", "Reloj", true), Kind("analog", "Reloj analógico", false),
        Kind("date", "Fecha", false), Kind("month", "Calendario", false),
        Kind("greet", "Saludo", true), Kind("world", "Hora mundial", true),
        Kind("alarm", "Próxima alarma", false), Kind("battery", "Batería", false),
        Kind("ram", "Memoria", false), Kind("storage", "Almacenamiento", false),
        Kind("day", "Progreso del día", true), Kind("year", "Progreso del año", true),
        Kind("moon", "Luna", false), Kind("quote", "Frase del día", true),
        Kind("search", "Buscar apps", true), Kind("torch", "Linterna", false),
        Kind("wifi", "Wi‑Fi", false), Kind("bt", "Bluetooth", false),
        Kind("counter", "Contador", false), Kind("water", "Agua", false)
    )

    fun kind(id: String): Kind? = KINDS.firstOrNull { it.id == id }

    /** widget puesto: página y posición (fracción 0..1 del espacio libre) */
    class Item(val id: String, var page: Int, var fx: Float, var fy: Float)

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("nioro_widgets", Context.MODE_PRIVATE)

    fun load(c: Context): ArrayList<Item> {
        val out = ArrayList<Item>()
        for (part in (prefs(c).getString("list", "") ?: "").split(';')) {
            val f = part.split(',')
            if (f.size != 4 || kind(f[0]) == null) continue
            out.add(Item(f[0], f[1].toIntOrNull() ?: 0, f[2].toFloatOrNull() ?: 0f, f[3].toFloatOrNull() ?: 0f))
        }
        return out
    }

    fun save(c: Context, list: List<Item>) {
        prefs(c).edit().putString("list", list.joinToString(";") { it.id + "," + it.page + "," + it.fx + "," + it.fy }).apply()
    }

    fun count(c: Context, id: String): Int {
        val p = prefs(c)
        // el contador y el agua vuelven a cero cada día solo en el caso del agua
        if (id == "water" && p.getInt("waterDay", -1) != today()) return 0
        return p.getInt("n_$id", 0)
    }

    fun setCount(c: Context, id: String, n: Int) {
        val e = prefs(c).edit().putInt("n_$id", n)
        if (id == "water") e.putInt("waterDay", today())
        e.apply()
    }

    private fun today(): Int = Calendar.getInstance().let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }

    private val QUOTES = arrayOf(
        "Hazlo simple y hazlo hoy.", "Un paso a la vez también es avanzar.", "Lo que se mide, mejora.",
        "Empieza antes de sentirte listo.", "La constancia gana a la prisa.", "Descansar también es parte del trabajo.",
        "Primero que funcione, después que brille.", "Menos ruido, más foco.", "Hoy es un buen día para terminar algo."
    )

    // ------------------------------------------------------------ Personalización de cada widget
    val COLOR_NAMES = arrayOf("Tema", "Azul", "Rosa", "Verde", "Naranja", "Violeta", "Blanco")
    private val COLORS = intArrayOf(0, 0xFF8AB4FF.toInt(), 0xFFFF6FA8.toInt(), 0xFF4ADE80.toInt(), 0xFFFFA24C.toInt(), 0xFFB794FF.toInt(), 0xFFF1F3F8.toInt())
    val BG_NAMES = arrayOf("Cristal", "Oscuro", "De color", "Sin fondo", "Neón")
    val SIZE_NAMES = arrayOf("Pequeño", "Ancho", "Grande")

    /** diseños propios de cada widget (vacío = solo tiene uno) */
    fun variants(id: String): Array<String> = when (id) {
        "clock" -> arrayOf("Digital", "Fino", "Apilado")
        "analog" -> arrayOf("Clásico", "Con marcas", "Puntos")
        "date" -> arrayOf("Número", "Hoja")
        "battery", "ram", "storage", "day", "year", "water" -> arrayOf("Barra", "Anillo", "Líquido")
        "music" -> arrayOf("Carátula", "Carátula de fondo", "Con ondas")
        "vinyl" -> arrayOf("Vinilo", "CD")
        else -> emptyArray()
    }

    class Style(var variant: Int, var color: Int, var bg: Int, var size: Int, var anim: Boolean) {
        fun accent(): Int = if (color == 0) OneColors.ACCENT else COLORS[color.coerceIn(1, COLORS.size - 1)]
    }

    private fun defStyle(id: String) = Style(0, 0, 0, if (kind(id)?.wide == true) 1 else 0, true)

    fun style(c: Context, id: String): Style {
        val f = (prefs(c).getString("st_$id", "") ?: "").split(',').mapNotNull { it.toIntOrNull() }
        if (f.size != 5) return defStyle(id)
        return Style(f[0], f[1], f[2], f[3], f[4] != 0)
    }

    fun setStyle(c: Context, id: String, s: Style) {
        prefs(c).edit().putString("st_$id", "${s.variant},${s.color},${s.bg},${s.size},${if (s.anim) 1 else 0}").apply()
    }

    fun resetStyle(c: Context, id: String) = prefs(c).edit().remove("st_$id").apply()

    /** textos y datos de un widget, calculados una vez (no en cada fotograma) */
    class Face(val id: String) {
        var big = ""
        var small = ""
        var progress = -1f
        var cal: Calendar = Calendar.getInstance()
        var art: Bitmap? = null
        var playing = false
        var duration = 0L
        var linked = false
    }

    fun face(ctx: Context, id: String, torchOn: Boolean): Face {
        val f = Face(id)
        val now = System.currentTimeMillis()
        val cal = f.cal
        val es = Locale("es", "ES")
        val h24 = android.text.format.DateFormat.is24HourFormat(ctx)
        fun time(t: Long, zone: String? = null): String {
            val fmt = SimpleDateFormat(if (h24) "H:mm" else "h:mm a", es)
            if (zone != null) fmt.timeZone = TimeZone.getTimeZone(zone)
            return fmt.format(Date(t))
        }
        fun date(p: String) = SimpleDateFormat(p, es).format(Date(now)).replaceFirstChar { it.uppercase() }
        try {
            when (id) {
                "music", "vinyl" -> {
                    f.linked = BoxData.notiOk(ctx)
                    val title = BoxData.title()
                    f.big = if (title.isNotEmpty()) title else if (f.linked) "Nada sonando" else "Música"
                    f.small = if (title.isNotEmpty()) BoxData.artist().ifEmpty { BoxData.player() }
                        else if (f.linked) "Toca ▶ para escuchar" else "Toca aquí para permitir"
                    f.art = BoxData.art()?.takeIf { !it.isRecycled }
                    f.playing = BoxData.playing()
                    f.duration = BoxData.duration()
                }
                "clock" -> { f.big = time(now); f.small = date("EEEE d 'de' MMMM") }
                "analog", "month" -> f.small = date("MMMM")
                "date" -> { f.big = cal.get(Calendar.DAY_OF_MONTH).toString(); f.small = date("EEEE") }
                "greet" -> {
                    val h = cal.get(Calendar.HOUR_OF_DAY)
                    f.big = if (h in 6..11) "Buenos días" else if (h in 12..19) "Buenas tardes" else "Buenas noches"
                    f.small = date("EEEE d 'de' MMMM")
                }
                "world" -> {
                    f.big = "Madrid " + time(now, "Europe/Madrid")
                    f.small = "Nueva York " + time(now, "America/New_York") + " · Tokio " + time(now, "Asia/Tokyo")
                }
                "alarm" -> {
                    val next = ctx.getSystemService(AlarmManager::class.java)?.nextAlarmClock
                    f.big = if (next != null) time(next.triggerTime) else "—"
                    f.small = if (next != null) "Próxima alarma" else "Sin alarmas"
                }
                "battery" -> {
                    val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val lv = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
                    val sc = max(1, i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100)
                    val plug = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
                    f.progress = lv / sc.toFloat()
                    f.big = (lv * 100 / sc).toString() + " %"
                    f.small = if (plug) "Cargando" else "Batería"
                }
                "ram" -> {
                    val m = ActivityManager.MemoryInfo()
                    ctx.getSystemService(ActivityManager::class.java)?.getMemoryInfo(m)
                    val total = max(1L, m.totalMem)
                    f.progress = (total - m.availMem) / total.toFloat()
                    f.big = (f.progress * 100).roundToInt().toString() + " %"
                    f.small = "Memoria usada"
                }
                "storage" -> {
                    val s = StatFs(ctx.filesDir.path)
                    val total = max(1L, s.totalBytes)
                    f.progress = (total - s.availableBytes) / total.toFloat()
                    f.big = (s.availableBytes / 1_000_000_000L).toString() + " GB"
                    f.small = "Libres"
                }
                "day" -> {
                    f.progress = (cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)) / 1440f
                    f.big = (f.progress * 100).toInt().toString() + " %"
                    f.small = "del día"
                }
                "year" -> {
                    f.progress = cal.get(Calendar.DAY_OF_YEAR) / cal.getActualMaximum(Calendar.DAY_OF_YEAR).toFloat()
                    f.big = (f.progress * 100).toInt().toString() + " %"
                    f.small = "del año " + cal.get(Calendar.YEAR)
                }
                "moon" -> {
                    val days = (now - 947182440000L) / 86_400_000.0
                    val age = ((days % 29.530588853) + 29.530588853) % 29.530588853
                    f.progress = (age / 29.530588853).toFloat()
                    val names = arrayOf("Nueva", "Creciente", "Cuarto creciente", "Gibosa creciente", "Llena", "Gibosa menguante", "Cuarto menguante", "Menguante")
                    f.small = names[((f.progress * 8f) + 0.5f).toInt() % 8]
                }
                "quote" -> f.big = QUOTES[cal.get(Calendar.DAY_OF_YEAR) % QUOTES.size]
                "search" -> f.big = "Buscar apps"
                "torch" -> { f.big = if (torchOn) "Encendida" else "Apagada"; f.small = "Linterna" }
                "wifi" -> { f.big = "Wi‑Fi"; f.small = "Abrir ajustes" }
                "bt" -> { f.big = "Bluetooth"; f.small = "Abrir ajustes" }
                "counter" -> { f.big = count(ctx, id).toString(); f.small = "Toca para sumar" }
                "water" -> { val n = count(ctx, id); f.big = "$n / 8"; f.small = "Vasos de agua"; f.progress = min(1f, n / 8f) }
            }
        } catch (t: Throwable) {
            f.big = "—"
        }
        return f
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rr = RectF()
    private val card = RectF()
    private val path = Path()
    private val clip = Path()
    private val thin = Typeface.create("sans-serif-thin", Typeface.NORMAL)
    private val shaders = HashMap<Long, Shader>()

    /** alto real y escala del contenido según el tamaño elegido */
    fun heightOf(s: Style): Float = if (s.size >= 2) dp(180f) else dp(112f)
    private fun scaleOf(s: Style): Float = if (s.size >= 2) 180f / 112f else 1f

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, maxW: Float, color: Int, face: Typeface = Typeface.DEFAULT, align: Paint.Align = Paint.Align.CENTER) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size
        p.typeface = face
        p.textAlign = align
        var out = s
        val w = p.measureText(s)
        if (w > maxW && w > 0f) {
            // hasta un 75 % se encoge; si aún no cabe, se corta con "…"
            if (maxW / w >= 0.75f) p.textSize = size * maxW / w
            else {
                p.textSize = size * 0.85f
                val n = p.breakText(s, true, maxW - p.measureText("…"), null)
                if (n < s.length) out = s.substring(0, n).trimEnd() + "…"
            }
        }
        c.drawText(out, x, y, p)
    }

    private fun fade(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

    private fun gradient(accent: Int, w: Float, h: Float): Shader {
        val key = (accent.toLong() shl 32) or ((w.toInt().toLong() and 0xFFFF) shl 16) or (h.toInt().toLong() and 0xFFFF)
        if (shaders.size > 24) shaders.clear()
        return shaders.getOrPut(key) { LinearGradient(0f, 0f, w, h, fade(accent, 0xB0), 0x90101426.toInt(), Shader.TileMode.CLAMP) }
    }

    private fun background(c: Canvas, st: Style, w: Float, h: Float, accent: Int) {
        card.set(0f, 0f, w, h)
        p.style = Paint.Style.FILL
        when (st.bg) {
            3 -> return
            1 -> p.color = 0xE60A0D18.toInt()
            2 -> { p.color = Color.BLACK; p.shader = gradient(accent, w, h) }
            4 -> p.color = 0xB3070A14.toInt()
            else -> p.color = 0x8C101426.toInt()
        }
        c.drawRoundRect(card, dp(24f), dp(24f), p)
        p.shader = null
        p.style = Paint.Style.STROKE
        if (st.bg == 4) {
            // resplandor: un trazo ancho y tenue bajo uno fino
            p.strokeWidth = dp(5f)
            p.color = fade(accent, 0x40)
            c.drawRoundRect(card, dp(24f), dp(24f), p)
            p.strokeWidth = dp(1.5f)
            p.color = accent
        } else {
            p.strokeWidth = dp(1f)
            p.color = 0x38FFFFFF
        }
        c.drawRoundRect(card, dp(24f), dp(24f), p)
    }

    private fun cover(c: Canvas, art: Bitmap, dst: RectF, radius: Float) {
        c.save()
        clip.rewind()
        clip.addRoundRect(dst, radius, radius, Path.Direction.CW)
        c.clipPath(clip)
        // recorte centrado, sin deformar
        val k = max(dst.width() / art.width, dst.height() / art.height)
        c.translate(dst.centerX(), dst.centerY())
        c.scale(k, k)
        c.drawBitmap(art, -art.width / 2f, -art.height / 2f, bmp)
        c.restore()
    }

    private fun note(c: Canvas, x: Float, y: Float, s: Float, color: Int) {
        p.style = Paint.Style.FILL
        p.color = color
        c.drawCircle(x - s * 0.25f, y + s * 0.35f, s * 0.24f, p)
        c.drawRect(x - s * 0.08f, y - s * 0.5f, x + s * 0.02f, y + s * 0.35f, p)
        c.drawRect(x - s * 0.08f, y - s * 0.5f, x + s * 0.4f, y - s * 0.3f, p)
    }

    private fun triangle(c: Canvas, x: Float, y: Float, s: Float, dir: Float) {
        path.rewind()
        path.moveTo(x - s * 0.5f * dir, y - s * 0.6f)
        path.lineTo(x + s * 0.6f * dir, y)
        path.lineTo(x - s * 0.5f * dir, y + s * 0.6f)
        path.close()
        c.drawPath(path, p)
    }

    /** botones de música: centro y separación, en coordenadas del contenido (dp ya aplicados) */
    fun controlsX(w: Float): Float = dp(84f) + (w - dp(96f)) / 2f
    fun controlsGap(w: Float): Float = min(dp(46f), (w - dp(96f)) / 3f)
    fun controlsY(): Float = dp(80f)

    private fun music(c: Canvas, f: Face, st: Style, w: Float, h: Float, accent: Int, time: Long) {
        val art = f.art
        if (st.variant == 1 && art != null) {
            card.set(0f, 0f, w, h)
            cover(c, art, card, dp(24f))
            p.style = Paint.Style.FILL
            p.color = 0xA6000000.toInt()
            c.drawRoundRect(card, dp(24f), dp(24f), p)
        }
        rr.set(dp(12f), dp(20f), dp(76f), dp(84f))
        if (art != null) cover(c, art, rr, dp(14f))
        else {
            p.style = Paint.Style.FILL
            p.color = fade(accent, 0x40)
            c.drawRoundRect(rr, dp(14f), dp(14f), p)
            note(c, rr.centerX(), rr.centerY(), dp(30f), accent)
        }
        val tx = dp(86f)
        val eq = st.variant == 2
        val tw = w - tx - dp(if (eq) 36f else 12f)
        text(c, f.big, tx, dp(34f), dp(15f), tw, Color.WHITE, Typeface.DEFAULT_BOLD, Paint.Align.LEFT)
        text(c, f.small, tx, dp(53f), dp(12f), tw, 0xCCE6E3F0.toInt(), Typeface.DEFAULT, Paint.Align.LEFT)
        if (eq) {
            p.style = Paint.Style.FILL
            p.color = accent
            for (i in 0 until 4) {
                val v = if (f.playing) abs(sin(time / (190f + i * 47f) + i * 1.7f)) else 0.15f
                val x = w - dp(32f) + i * dp(6f)
                rr.set(x, dp(34f) - dp(4f) - dp(16f) * v, x + dp(3.5f), dp(34f))
                c.drawRoundRect(rr, dp(2f), dp(2f), p)
            }
        }
        val cx = controlsX(w)
        val gap = controlsGap(w)
        val cy = controlsY()
        p.style = Paint.Style.FILL
        p.color = accent
        c.drawCircle(cx, cy, dp(15f), p)
        p.color = 0xFF101426.toInt()
        if (f.playing) {
            c.drawRect(cx - dp(5f), cy - dp(6f), cx - dp(1.5f), cy + dp(6f), p)
            c.drawRect(cx + dp(1.5f), cy - dp(6f), cx + dp(5f), cy + dp(6f), p)
        } else triangle(c, cx + dp(0.5f), cy, dp(10f), 1f)
        p.color = Color.WHITE
        for (d in intArrayOf(-1, 1)) {
            val x = cx + d * gap
            triangle(c, x - d * dp(3f), cy, dp(8f), d.toFloat())
            c.drawRect(x + d * dp(3f) - dp(1f), cy - dp(5f), x + d * dp(3f) + dp(1f), cy + dp(5f), p)
        }
        if (f.duration > 0L) {
            val k = (BoxData.position().toFloat() / f.duration).coerceIn(0f, 1f)
            rr.set(dp(18f), h - dp(10f), w - dp(18f), h - dp(7f))
            p.color = 0x40FFFFFF
            c.drawRoundRect(rr, dp(2f), dp(2f), p)
            rr.right = rr.left + rr.width() * k
            p.color = accent
            c.drawRoundRect(rr, dp(2f), dp(2f), p)
        }
    }

    private fun vinyl(c: Canvas, f: Face, st: Style, w: Float, h: Float, accent: Int, spin: Float) {
        val cx = w / 2f
        val cy = h / 2f - dp(9f)
        val rad = dp(40f)
        c.save()
        c.rotate(spin, cx, cy)
        p.style = Paint.Style.FILL
        p.color = if (st.variant == 1) 0xFFC9D1E3.toInt() else 0xFF0B0B10.toInt()
        c.drawCircle(cx, cy, rad, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1f)
        p.color = if (st.variant == 1) 0x66FFFFFF else 0x22FFFFFF
        for (i in 1..3) c.drawCircle(cx, cy, rad - dp(4.5f) * i, p)
        // brillo que se ve girar
        p.strokeWidth = dp(3f)
        p.color = if (st.variant == 1) fade(accent, 0xAA) else 0x40FFFFFF
        rr.set(cx - rad * 0.82f, cy - rad * 0.82f, cx + rad * 0.82f, cy + rad * 0.82f)
        c.drawArc(rr, -60f, 45f, false, p)
        c.drawArc(rr, 120f, 45f, false, p)
        val art = f.art
        val label = rad * 0.5f
        rr.set(cx - label, cy - label, cx + label, cy + label)
        if (art != null) cover(c, art, rr, label)
        else {
            p.style = Paint.Style.FILL
            p.color = accent
            c.drawCircle(cx, cy, label, p)
        }
        p.style = Paint.Style.FILL
        p.color = 0xFF101426.toInt()
        c.drawCircle(cx, cy, dp(3f), p)
        c.restore()
        text(c, (if (f.playing) "" else "▶ ") + f.big, w / 2f, h - dp(10f), dp(12f), w - dp(20f), Color.WHITE)
    }

    private fun bar(c: Canvas, w: Float, h: Float, progress: Float, accent: Int) {
        p.style = Paint.Style.FILL
        rr.set(dp(18f), h - dp(18f), w - dp(18f), h - dp(12f))
        p.color = 0x33FFFFFF
        c.drawRoundRect(rr, dp(3f), dp(3f), p)
        rr.right = rr.left + rr.width() * progress
        p.color = accent
        c.drawRoundRect(rr, dp(3f), dp(3f), p)
    }

    private fun liquid(c: Canvas, w: Float, h: Float, progress: Float, accent: Int, time: Long, calm: Float) {
        card.set(0f, 0f, w, h)
        c.save()
        clip.rewind()
        clip.addRoundRect(card, dp(24f), dp(24f), Path.Direction.CW)
        c.clipPath(clip)
        val level = h - h * progress
        val amp = dp(5f) * calm
        p.style = Paint.Style.FILL
        for (layer in 0..1) {
            path.rewind()
            path.moveTo(0f, h)
            var x = 0f
            val step = w / 24f
            while (x <= w + 1f) {
                path.lineTo(x, level + amp * sin(x / w * 6.2831855f + time / (260f + layer * 110f) + layer * 2f))
                x += step
            }
            path.lineTo(w, h)
            path.close()
            p.color = fade(accent, if (layer == 0) 0x55 else 0x77)
            c.drawPath(path, p)
        }
        c.restore()
    }

    /**
     * Dibuja un widget en [r]. [grow] 0..1 anima la entrada de barras, anillos y manecillas;
     * [spin] es el giro del disco y [calm] la altura de las olas.
     */
    fun draw(c: Canvas, f: Face, r: RectF, st: Style, grow: Float = 1f, spin: Float = 0f, calm: Float = 0f) {
        val k = scaleOf(st)
        val w = r.width() / k
        val h = r.height() / k
        val accent = st.accent()
        val time = SystemClock.uptimeMillis()
        val variant = st.variant.coerceIn(0, max(0, variants(f.id).size - 1))
        c.save()
        c.translate(r.left, r.top)
        c.scale(k, k)
        background(c, st, w, h, accent)
        val cx = w / 2f
        val cy = h / 2f
        val mw = w - dp(24f)
        val sub = 0xCCE6E3F0.toInt()
        val progress = (if (f.progress >= 0f) f.progress * grow else 0f).coerceIn(0f, 1f)
        when (f.id) {
            "music" -> music(c, f, st, w, h, accent, time)
            "vinyl" -> vinyl(c, f, st, w, h, accent, spin)
            "analog" -> {
                val rad = min(w, h) / 2f - dp(10f)
                p.style = Paint.Style.STROKE
                p.strokeCap = Paint.Cap.ROUND
                p.color = 0x66FFFFFF
                p.strokeWidth = dp(1.5f)
                if (variant != 2) c.drawCircle(cx, cy, rad, p)
                if (variant != 0) for (i in 0 until 12) {
                    val a = i / 12f * 6.2831855f
                    val inner = if (variant == 2) rad - dp(1f) else rad - dp(if (i % 3 == 0) 8f else 5f)
                    p.color = if (i % 3 == 0) accent else 0x99FFFFFF.toInt()
                    p.strokeWidth = dp(if (variant == 2) 3.5f else 1.5f)
                    c.drawLine(cx + sin(a) * inner, cy - cos(a) * inner, cx + sin(a) * rad, cy - cos(a) * rad, p)
                }
                val hh = f.cal.get(Calendar.HOUR)
                val m = f.cal.get(Calendar.MINUTE)
                fun hand(turn: Float, len: Float, wd: Float, color: Int) {
                    val a = turn * grow * 6.2831855f
                    p.color = color
                    p.strokeWidth = dp(wd)
                    c.drawLine(cx, cy, cx + sin(a) * len, cy - cos(a) * len, p)
                }
                hand((hh + m / 60f) / 12f, rad * 0.5f, 4f, Color.WHITE)
                hand(m / 60f, rad * 0.75f, 2.5f, accent)
                p.strokeCap = Paint.Cap.BUTT
            }
            "month" -> {
                text(c, f.small, cx, dp(19f), dp(13f), mw, accent, Typeface.DEFAULT_BOLD)
                val first = f.cal.clone() as Calendar
                first.set(Calendar.DAY_OF_MONTH, 1)
                val skip = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7
                val days = f.cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                val cw = (w - dp(16f)) / 7f
                val rows = (skip + days + 6) / 7
                val ch = (h - dp(30f)) / rows
                for (d in 1..days) {
                    val n = skip + d - 1
                    val x = dp(8f) + cw * (n % 7) + cw / 2f
                    val y = dp(26f) + ch * (n / 7) + ch / 2f
                    if (d == f.cal.get(Calendar.DAY_OF_MONTH)) {
                        p.style = Paint.Style.FILL
                        p.color = accent
                        c.drawCircle(x, y, min(cw, ch) * 0.55f * grow, p)
                    }
                    text(c, d.toString(), x, y + dp(3.5f), dp(10f), cw, Color.WHITE)
                }
            }
            "moon" -> {
                val rad = min(w, h) * 0.24f
                val my = cy - dp(10f)
                p.style = Paint.Style.FILL
                p.color = 0x33FFFFFF
                c.drawCircle(cx, my, rad, p)
                // parte iluminada, por franjas horizontales
                p.color = if (st.color == 0) 0xFFE5E7EB.toInt() else accent
                val ck = cos(f.progress * grow * 6.2831855f)
                val pr = f.progress * grow
                var y = -rad
                while (y < rad) {
                    val half = kotlin.math.sqrt(max(0f, rad * rad - y * y))
                    val a = if (pr < 0.5f) ck * half else -half
                    val b = if (pr < 0.5f) half else -ck * half
                    if (b > a) c.drawRect(cx + a, my + y, cx + b, my + y + dp(1f), p)
                    y += dp(1f)
                }
                text(c, f.small, cx, h - dp(14f), dp(13f), mw, Color.WHITE)
            }
            "quote", "search" -> {
                text(c, f.big, cx, cy + dp(6f), dp(17f), mw, Color.WHITE, if (f.id == "quote") Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                p.style = Paint.Style.FILL
                p.color = accent
                rr.set(cx - dp(16f) * grow, cy + dp(20f), cx + dp(16f) * grow, cy + dp(23f))
                c.drawRoundRect(rr, dp(2f), dp(2f), p)
            }
            "clock" -> when (variant) {
                1 -> {
                    text(c, f.big, cx, cy + dp(10f), dp(52f), mw, Color.WHITE, thin)
                    text(c, f.small, cx, cy + dp(34f), dp(13f), mw, accent)
                }
                2 -> {
                    val t = f.big.substringBefore(' ')
                    text(c, t.substringBefore(':'), cx - dp(8f), cy + dp(14f), dp(58f), w / 2f, Color.WHITE, Typeface.DEFAULT_BOLD, Paint.Align.RIGHT)
                    text(c, t.substringAfter(':'), cx + dp(2f), cy - dp(2f), dp(30f), w / 2f, accent, Typeface.DEFAULT_BOLD, Paint.Align.LEFT)
                    text(c, f.cal.get(Calendar.DAY_OF_MONTH).toString() + "/" + (f.cal.get(Calendar.MONTH) + 1), cx + dp(2f), cy + dp(20f), dp(14f), w / 2f, sub, Typeface.DEFAULT, Paint.Align.LEFT)
                }
                else -> {
                    text(c, f.big, cx, cy + dp(6f), dp(44f), mw, Color.WHITE, Typeface.DEFAULT_BOLD)
                    text(c, f.small, cx, cy + dp(30f), dp(13f), mw, sub)
                }
            }
            "date" -> if (variant == 1) {
                p.style = Paint.Style.FILL
                p.color = accent
                rr.set(cx - dp(38f), dp(14f), cx + dp(38f), dp(40f))
                c.drawRoundRect(rr, dp(10f), dp(10f), p)
                text(c, f.small, cx, dp(32f), dp(13f), dp(70f), 0xFF101426.toInt(), Typeface.DEFAULT_BOLD)
                text(c, f.big, cx, dp(92f), dp(48f), mw, Color.WHITE, Typeface.DEFAULT_BOLD)
            } else {
                text(c, f.big, cx, cy + dp(8f), dp(48f), mw, Color.WHITE, Typeface.DEFAULT_BOLD)
                text(c, f.small, cx, cy + dp(32f), dp(13f), mw, accent)
            }
            else -> {
                val has = f.progress >= 0f
                if (has && variant == 2) liquid(c, w, h, progress, accent, time, calm)
                if (has && variant == 1) {
                    val rad = min(w, h) / 2f - dp(12f)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = dp(7f)
                    p.strokeCap = Paint.Cap.ROUND
                    p.color = 0x33FFFFFF
                    c.drawCircle(cx, cy, rad, p)
                    p.color = accent
                    rr.set(cx - rad, cy - rad, cx + rad, cy + rad)
                    c.drawArc(rr, -90f, 360f * progress, false, p)
                    p.strokeCap = Paint.Cap.BUTT
                    text(c, f.big, cx, cy + dp(3f), dp(22f), rad * 1.5f, Color.WHITE, Typeface.DEFAULT_BOLD)
                    text(c, f.small, cx, cy + dp(19f), dp(10f), rad * 1.4f, sub)
                } else {
                    val up = if (has && variant == 0) dp(6f) else 0f
                    text(c, f.big, cx, cy + dp(6f) - up, dp(28f), mw, Color.WHITE, Typeface.DEFAULT_BOLD)
                    text(c, f.small, cx, cy + dp(30f) - up, dp(13f), mw, if (f.id == "torch" || f.id == "counter") accent else sub)
                    if (has && variant == 0) bar(c, w, h, progress, accent)
                }
            }
        }
        c.restore()
    }
}

/**
 * Capa de widgets sobre el inicio. Solo recibe toques encima de un widget; el resto pasa al inicio.
 * Se actualiza una vez por minuto y solo mientras se ve.
 */
class WidgetLayer(ctx: Context, private val host: Host) : View(ctx) {
    interface Host {
        fun widgetTap(id: String)
        fun widgetMenu(item: Widgets.Item, r: RectF)
        fun openPlayer()
        fun torchOn(): Boolean
    }

    val items = Widgets.load(ctx)
    private val faces = HashMap<String, Widgets.Face>()
    private val styles = HashMap<String, Widgets.Style>()
    /** momento en que apareció y en que se tocó cada widget, para animar */
    private val born = HashMap<String, Long>()
    private val tapped = HashMap<String, Long>()
    private var spin = 0f
    private var lastSpin = 0L
    private val mediaCb: () -> Unit = { refreshMusic() }
    private var pagePos = 0f
    private var cover = 0f
    private var insetTop = 0f
    private var insetBottom = 0f
    private val r = RectF()
    private var down: Widgets.Item? = null
    private var held = false
    private var moved = false
    private var downX = 0f
    private var downY = 0f
    private var startL = 0f
    private var startT = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L + 40L)
        }
    }
    private val hold = Runnable {
        if (down != null && !moved) {
            held = true
            Hx.fire(this, S.HE_LONG)
            invalidate()
        }
    }

    fun refresh() {
        faces.clear()
        styles.clear()
        linkMedia()
        for (it in items) {
            styles[it.id] = Widgets.style(context, it.id)
            faces[it.id] = Widgets.face(context, it.id, host.torchOn())
        }
        invalidate()
    }

    private fun isMusic(id: String) = id == "music" || id == "vinyl"

    private fun refreshMusic() {
        for (it in items) if (isMusic(it.id)) faces[it.id] = Widgets.face(context, it.id, false)
        invalidate()
    }

    /** escucha la música solo si hay un widget que la muestre y el inicio está en pantalla */
    private fun linkMedia() {
        val want = windowVisibility == VISIBLE && visibility == VISIBLE && items.any { isMusic(it.id) }
        if (want) {
            BoxData.widgetsWantMedia = true
            BoxData.onMedia = mediaCb
            BoxData.startMedia(context)
        } else if (BoxData.onMedia === mediaCb) {
            BoxData.onMedia = null
            BoxData.widgetsWantMedia = false
            // si Nioro Box está abierto él mismo la vuelve a pedir
            if (BoxData.onChange == null) BoxData.stopMedia()
        }
    }

    /** vuelve a lanzar la animación de entrada */
    private fun replay() {
        val now = SystemClock.uptimeMillis()
        for (it in items) born[it.id] = now
        invalidate()
    }

    private fun schedule() {
        removeCallbacks(tick)
        linkMedia()
        if (windowVisibility == VISIBLE && visibility == VISIBLE && items.isNotEmpty()) post(tick)
    }

    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        if (v == VISIBLE) replay()
        schedule()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this) schedule()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        removeCallbacks(hold)
        if (BoxData.onMedia === mediaCb) {
            BoxData.onMedia = null
            BoxData.widgetsWantMedia = false
        }
        super.onDetachedFromWindow()
    }

    fun setInsets(top: Float, bottom: Float) {
        insetTop = top
        insetBottom = bottom
        invalidate()
    }

    fun setPage(p: Float) {
        if (abs(p - pagePos) < 0.001f) return
        pagePos = p
        invalidate()
    }

    /** modo edición del inicio: los widgets se atenúan y no estorban */
    fun setCover(k: Float) {
        // al destaparse el inicio las animaciones continuas arrancan de nuevo
        if (cover > 0.5f && k <= 0.5f) invalidate()
        cover = k
        alpha = 1f - 0.75f * k.coerceIn(0f, 1f)
    }

    fun has(id: String): Boolean = items.any { it.id == id }

    fun toggle(id: String) {
        if (has(id)) {
            items.removeAll { it.id == id }
        } else {
            // se colocan en dos columnas, de arriba abajo, para no amontonarse
            val page = pagePos.roundToInt().coerceAtLeast(0)
            val n = items.count { it.page == page }
            val wide = Widgets.kind(id)?.wide == true
            items.add(Widgets.Item(id, page, if (wide) 0.5f else (n % 2).toFloat(), 0.22f + (n % 4) * 0.16f))
            born[id] = SystemClock.uptimeMillis()
        }
        Widgets.save(context, items)
        refresh()
        schedule()
    }

    fun remove(item: Widgets.Item) {
        items.remove(item)
        Widgets.save(context, items)
        refresh()
    }

    private fun styleOf(id: String): Widgets.Style = styles[id] ?: Widgets.style(context, id).also { styles[id] = it }
    private fun sizeW(st: Widgets.Style): Float = if (st.size >= 1) width - dp(32f) else (width - dp(44f)) / 2f
    private fun rangeH(h: Float): Float = max(1f, height - insetTop - insetBottom - h - dp(110f))

    private fun rectOf(it: Widgets.Item, out: RectF) {
        val st = styleOf(it.id)
        val w = sizeW(st)
        val h = Widgets.heightOf(st)
        val l = dp(16f) + max(0f, width - dp(32f) - w) * it.fx + (it.page - pagePos) * width
        val t = insetTop + rangeH(h) * it.fy
        out.set(l, t, l + w, t + h)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        var smooth = false
        var loop = false
        var clockLike = false
        var turning = false
        for (it in items) {
            rectOf(it, r)
            if (r.right < 0f || r.left > width) continue
            val f = faces[it.id] ?: continue
            val st = styleOf(it.id)
            var scale = if (held && down === it) 1.05f else 1f
            var grow = 1f
            var calm = 0.35f
            if (st.anim) {
                // entrada: crece con un pequeño rebote; al tocar, se hunde y vuelve
                val t = ((now - (born[it.id] ?: 0L)) / 620f).coerceIn(0f, 1f)
                if (t < 1f) {
                    smooth = true
                    val u = t - 1f
                    val back = 1f + u * u * (2.6f * u + 1.6f)
                    scale *= 0.82f + 0.18f * back
                    grow = 1f - (1f - t) * (1f - t) * (1f - t)
                }
                val tt = (now - (tapped[it.id] ?: 0L)) / 260f
                if (tt < 1f) {
                    smooth = true
                    scale *= 1f - 0.07f * sin(tt * 3.1415927f)
                }
                // las olas se agitan unos segundos y se calman solas
                val since = now - max(born[it.id] ?: 0L, tapped[it.id] ?: 0L)
                if (st.variant == 2 && f.progress >= 0f && since < 3200L) {
                    calm = 0.35f + 0.65f * (1f - since / 3200f)
                    loop = true
                }
                if (f.playing && (it.id == "vinyl" || (it.id == "music" && st.variant == 2))) {
                    loop = true
                    if (it.id == "vinyl") turning = true
                }
            }
            // la barra de la canción solo necesita avanzar una vez por segundo
            if (f.playing && it.id == "music" && f.duration > 0L) clockLike = true
            if (scale != 1f) {
                c.save()
                c.scale(scale, scale, r.centerX(), r.centerY())
                Widgets.draw(c, f, r, st, grow, spin, calm)
                c.restore()
            } else Widgets.draw(c, f, r, st, grow, spin, calm)
        }
        if (turning) {
            if (lastSpin != 0L) spin = (spin + (now - lastSpin).coerceAtMost(100L) * 0.09f) % 360f
            lastSpin = now
        } else lastSpin = 0L
        // nada se redibuja en reposo, ni con el inicio tapado
        if (cover > 0.5f) return
        if (smooth) postInvalidateOnAnimation()
        else if (loop) postInvalidateDelayed(if (Compat.lowPower(context)) 66L else 33L)
        else if (clockLike) postInvalidateDelayed(1000L)
    }

    private fun musicTap(item: Widgets.Item, x: Float, y: Float) {
        val st = styleOf(item.id)
        rectOf(item, r)
        val k = if (st.size >= 2) 180f / 112f else 1f
        val lx = (x - r.left) / k
        val ly = (y - r.top) / k
        if (item.id == "music") {
            val cx = Widgets.controlsX(r.width() / k)
            val gap = Widgets.controlsGap(r.width() / k)
            if (ly > Widgets.controlsY() - dp(22f) && abs(lx - cx) < gap * 1.5f) {
                BoxData.mediaCmd(context, ((lx - cx) / gap).roundToInt().coerceIn(-1, 1) + 1)
                // sin permiso no llegan avisos: se repasa el estado un momento después
                postDelayed({ refreshMusic() }, 400L)
                return
            }
            host.openPlayer()
        } else {
            // tocadiscos: el disco pausa y sigue; el nombre abre el reproductor
            if (ly < r.height() / k - dp(26f) && faces[item.id]?.linked == true) {
                BoxData.mediaCmd(context, 1)
                postDelayed({ refreshMusic() }, 400L)
            } else host.openPlayer()
        }
    }

    private fun itemAt(x: Float, y: Float): Widgets.Item? {
        for (i in items.indices.reversed()) {
            rectOf(items[i], r)
            if (r.contains(x, y)) return items[i]
        }
        return null
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (cover > 0.05f) return false
                val it = itemAt(ev.x, ev.y) ?: return false
                down = it
                held = false
                moved = false
                downX = ev.x
                downY = ev.y
                rectOf(it, r)
                startL = r.left
                startT = r.top
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val it = down ?: return false
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (!moved && dx * dx + dy * dy > slop.toFloat() * slop) {
                    moved = true
                    removeCallbacks(hold)
                }
                if (held && moved) {
                    val st = styleOf(it.id)
                    val w = sizeW(st)
                    val free = width - dp(32f) - w
                    if (free > 1f) it.fx = ((startL + dx - dp(16f)) / free).coerceIn(0f, 1f)
                    it.fy = ((startT + dy - insetTop) / rangeH(Widgets.heightOf(st))).coerceIn(0f, 1f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                val it = down
                down = null
                if (it != null) {
                    if (held && moved) Widgets.save(context, items)
                    else if (held) {
                        rectOf(it, r)
                        host.widgetMenu(it, RectF(r))
                    } else if (!moved) {
                        Hx.fire(this, S.HE_PANEL)
                        tapped[it.id] = SystemClock.uptimeMillis()
                        if (isMusic(it.id)) musicTap(it, ev.x, ev.y) else host.widgetTap(it.id)
                    }
                }
                held = false
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                if (held && moved) Widgets.save(context, items)
                down = null
                held = false
                invalidate()
            }
        }
        return true
    }
}

/** Panel a pantalla completa sobre el inicio (galería o editor de un widget). */
open class WidgetPanel(ctx: Context) : FrameLayout(ctx) {
    init {
        setBackgroundColor(0xF2060A18.toInt())
        isClickable = true
    }

    fun setInsets(top: Int, bottom: Int) = setPadding(dp(10f).toInt(), top, dp(10f).toInt(), bottom)

    protected fun label(s: String, size: Float, color: Int = Color.WHITE) = TextView(context).apply {
        text = s
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        setPadding(0, dp(8f).toInt(), 0, dp(8f).toInt())
    }
}

/** El apartado «Widgets»: todos con vista previa; tocar pone o quita, mantener personaliza. */
class WidgetGallery(ctx: Context, private val layer: WidgetLayer, private val onEdit: (String) -> Unit, private val onDone: () -> Unit) : WidgetPanel(ctx) {
    private class Cell(ctx: Context, val kind: Widgets.Kind, private val layer: WidgetLayer) : View(ctx) {
        private val face = Widgets.face(ctx, kind.id, false)
        private val style = Widgets.style(ctx, kind.id)
        private val r = RectF()
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = dp(13f) }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(146f).toInt())

        override fun onDraw(c: Canvas) {
            // en la galería todas las vistas previas van a la misma altura
            r.set(dp(6f), dp(6f), width - dp(6f), dp(118f))
            Widgets.draw(c, face, r, Widgets.Style(style.variant, style.color, style.bg, min(style.size, 1), style.anim))
            val on = layer.has(kind.id)
            label.color = if (on) OneColors.ACCENT else Color.WHITE
            c.drawText((if (on) "✓ " else "+ ") + kind.name, width / 2f, dp(137f), label)
        }
    }

    init {
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        column.addView(label("Widgets", 24f))
        column.addView(label("Toca para poner o quitar. Mantén pulsado para personalizarlo.", 13f))
        var row: LinearLayout? = null
        for ((i, k) in Widgets.KINDS.withIndex()) {
            if (i % 2 == 0) row = LinearLayout(ctx).also { column.addView(it) }
            val cell = Cell(ctx, k, layer)
            cell.setOnClickListener {
                layer.toggle(k.id)
                cell.invalidate()
            }
            cell.setOnLongClickListener {
                if (!layer.has(k.id)) layer.toggle(k.id)
                Hx.fire(it, S.HE_LONG)
                onEdit(k.id)
                true
            }
            row?.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        column.addView(label("Listo", 18f).apply { setOnClickListener { onDone() } })
        val scroll = ScrollView(ctx)
        scroll.addView(column)
        addView(scroll)
    }
}

/** Personaliza un widget: vista previa en vivo y filas de opciones. */
class WidgetEditor(ctx: Context, private val layer: WidgetLayer, private val wid: String, private val onDone: () -> Unit) : WidgetPanel(ctx) {
    private var style = Widgets.style(ctx, wid)
    private val face = Widgets.face(ctx, wid, false)
    private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val preview = object : View(ctx) {
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val w = if (style.size >= 1) width - dp(12f) else (width - dp(24f)) / 2f
            val h = Widgets.heightOf(style)
            r.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
            Widgets.draw(c, face, r, style, 1f, 0f, 0.5f)
        }
    }

    init {
        val scroll = ScrollView(ctx)
        scroll.addView(column)
        addView(scroll)
        build()
    }

    private fun apply() {
        Widgets.setStyle(context, wid, style)
        layer.refresh()
        preview.invalidate()
    }

    private fun chips(title: String, names: Array<String>, cur: Int, pick: (Int) -> Unit) {
        column.addView(label(title, 14f, OneColors.ACCENT))
        val row = LinearLayout(context)
        val all = ArrayList<TextView>()
        fun paint(sel: Int) {
            for ((i, t) in all.withIndex()) {
                t.background = GradientDrawable().apply {
                    cornerRadius = dp(18f)
                    setColor(if (i == sel) OneColors.ACCENT else 0x26FFFFFF)
                }
                t.setTextColor(if (i == sel) 0xFF101426.toInt() else Color.WHITE)
            }
        }
        for ((i, n) in names.withIndex()) {
            val t = label(n, 14f)
            t.setPadding(dp(16f).toInt(), dp(9f).toInt(), dp(16f).toInt(), dp(9f).toInt())
            t.setOnClickListener {
                Hx.fire(it, S.HE_SETTING)
                pick(i)
                paint(i)
                apply()
            }
            all.add(t)
            row.addView(t, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8f).toInt() })
        }
        paint(cur)
        val hs = HorizontalScrollView(context)
        hs.isHorizontalScrollBarEnabled = false
        hs.addView(row)
        column.addView(hs)
    }

    private fun build() {
        column.removeAllViews()
        column.addView(label(Widgets.kind(wid)?.name ?: "Widget", 24f))
        (preview.parent as? LinearLayout)?.removeView(preview)
        column.addView(preview, LinearLayout.LayoutParams(-1, dp(196f).toInt()))
        val designs = Widgets.variants(wid)
        if (designs.isNotEmpty()) chips("Diseño", designs, style.variant.coerceIn(0, designs.size - 1)) { style.variant = it }
        chips("Color", Widgets.COLOR_NAMES, style.color.coerceIn(0, Widgets.COLOR_NAMES.size - 1)) { style.color = it }
        chips("Fondo", Widgets.BG_NAMES, style.bg.coerceIn(0, Widgets.BG_NAMES.size - 1)) { style.bg = it }
        chips("Tamaño", Widgets.SIZE_NAMES, style.size.coerceIn(0, 2)) { style.size = it }
        chips("Animaciones", arrayOf("Activadas", "Apagadas"), if (style.anim) 0 else 1) { style.anim = it == 0 }
        column.addView(label("Restablecer", 15f, 0xCCFFFFFF.toInt()).apply {
            setOnClickListener {
                Widgets.resetStyle(context, wid)
                style = Widgets.style(context, wid)
                layer.refresh()
                build()
                preview.invalidate()
            }
        })
        column.addView(label("Listo", 18f).apply { setOnClickListener { onDone() } })
    }
}
