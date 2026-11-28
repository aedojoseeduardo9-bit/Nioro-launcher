package com.nioro.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Dibuja cada widget de Nioro Box dentro de su tarjeta y registra sus zonas táctiles en el panel.
 * Todo a mano en Canvas, con pinturas y rutas reutilizadas.
 */
class BoxWidgets(private val v: BoxView) {
    companion object {
        const val A_NONE = 0
        const val A_ALARMS = 1
        const val A_MEDIA_PREV = 2
        const val A_MEDIA_PLAY = 3
        const val A_MEDIA_NEXT = 4
        const val A_MEDIA_OPEN = 5
        const val A_PERM_NOTI = 6
        const val A_PERM_CAL = 7
        const val A_PERM_LOC = 8
        const val A_WEATHER = 9
        const val A_TIMER_SET = 10
        const val A_TIMER_TOGGLE = 11
        const val A_TIMER_RESET = 12
        const val A_SW_TOGGLE = 13
        const val A_SW_RESET = 14
        const val A_FOCUS_TOGGLE = 15
        const val A_FOCUS_RESET = 16
        const val A_FOCUS_SKIP = 17
        const val A_COUNT_INC = 18
        const val A_COUNT_DEC = 19
        const val A_COUNT_RESET = 20
        const val A_WATER_INC = 21
        const val A_WATER_DEC = 22
        const val A_CHECK = 23
        const val A_CHECK_EDIT = 24
        const val A_NOTE = 25
        const val A_QUOTE = 26
        const val A_BREATHE = 27
        const val A_APP = 28
        const val A_APPS_EDIT = 29
        const val A_WORLD_EDIT = 30
        const val A_MONTH_PREV = 31
        const val A_MONTH_NEXT = 32
        const val A_NOTI = 33
        const val A_EVENT = 34
        const val A_BATTERY = 35
        const val A_STORAGE = 36
        const val A_NET = 37
        const val A_CALENDAR = 38
        const val A_PHOTO = 39
        const val A_PERM_PHOTOS = 40
        const val A_CONTACT = 41
        const val A_PERM_CONTACTS = 42
        const val A_SEARCH = 43
        const val A_VOICE = 44
        const val A_TOGGLE = 45
        const val A_PERM_USAGE = 46
        const val A_CD_EDIT = 47
        const val A_HABIT = 48
        const val A_HABITS_EDIT = 49
        const val A_CALC = 50
        const val A_FX_EDIT = 51
        const val A_FX_REFRESH = 52
        const val A_NEWS = 53
        const val A_NEWS_REFRESH = 54
        const val A_ALL_APPS = 55
        const val A_USAGE_REFRESH = 56

        val TIMER_PRESETS = intArrayOf(1, 3, 5, 10, 15, 25)
        private val TIMER_LABELS = arrayOf("1 min", "3 min", "5 min", "10 min", "15 min", "25 min")
        val NUMS = Array(100) { it.toString() }
        private val TWO = Array(60) { if (it < 10) "0$it" else it.toString() }
        val PCT = Array(101) { "$it %" }
        val MONTHS = arrayOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto",
            "septiembre", "octubre", "noviembre", "diciembre")
        val MONTHS_UP = arrayOf("ENERO", "FEBRERO", "MARZO", "ABRIL", "MAYO", "JUNIO", "JULIO", "AGOSTO",
            "SEPTIEMBRE", "OCTUBRE", "NOVIEMBRE", "DICIEMBRE")
        /** lunes primero */
        val DOW_LETTER = arrayOf("L", "M", "X", "J", "V", "S", "D")
        val DOW_SHORT = arrayOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")
        val DOW_LONG = arrayOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo")
        private const val DEG = (PI / 180.0).toFloat()
        private const val SUN = 0xFFFFC857.toInt()
        private const val CLOUD = 0xFFDDE3EE.toInt()
        private const val CLOUD_DARK = 0xFF9AA4B5.toInt()
        private const val RAIN = 0xFF60A5FA.toInt()
        private const val GREEN = 0xFF34D399.toInt()
        private const val RED = 0xFFF87171.toInt()
        private const val AMBER = 0xFFFBBF24.toInt()

        /** lunes = 0 ... domingo = 6 */
        fun dow(c: Calendar): Int = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7

        fun two(n: Int): String = TWO[n.coerceIn(0, 59)]

        /** "1:05" / "12:40" / "1:02:03" */
        fun mmss(ms: Long): String {
            val t = (ms + 999L) / 1000L
            val h = t / 3600L
            val m = (t / 60L) % 60L
            val s = t % 60L
            return if (h > 0) "$h:" + two(m.toInt()) + ":" + two(s.toInt()) else "$m:" + two(s.toInt())
        }

        fun bytes(b: Long): String {
            val gb = b / 1_073_741_824.0
            return if (gb >= 100) String.format("%.0f", gb) else String.format("%.1f", gb).replace('.', ',')
        }

        fun rate(bps: Float): Pair<String, String> = when {
            bps >= 1_048_576f -> Pair(String.format("%.1f", bps / 1_048_576f).replace('.', ','), "MB/s")
            bps >= 1024f -> Pair(String.format("%.0f", bps / 1024f), "KB/s")
            else -> Pair(String.format("%.0f", bps), "B/s")
        }
    }

    // ---------------------------------------------------------------- Pinturas reutilizadas
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val bmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val path2 = Path()
    private val r1 = RectF()
    private val r2 = RectF()
    private val faces = arrayOfNulls<Typeface>(20)
    private val zoneCal = HashMap<String, Calendar>()
    private val mcal: Calendar = Calendar.getInstance()
    private val sparkShaders = HashMap<Int, LinearGradient>()
    private val sparkM = Matrix()
    private val tArea = RectF()
    private val PROG_NAMES = arrayOf("Día", "Semana", "Mes", "Año")
    private val progVals = FloatArray(4)
    private var quoteText = ""
    private var quoteW = 0f
    private var quoteH = 0f
    private var quoteSz = 0f

    private fun face(weight: Int, italic: Boolean = false): Typeface {
        val i = (weight / 100).coerceIn(1, 9) + if (italic) 10 else 0
        return faces[i] ?: Typeface.create(Typeface.DEFAULT, (i % 10) * 100, italic).also { faces[i] = it }
    }

    private fun setText(size: Float, color: Int, weight: Int, align: Int, spacing: Float, italic: Boolean = false) {
        tp.typeface = face(weight, italic)
        tp.textSize = size
        tp.color = color
        tp.letterSpacing = spacing
        tp.textAlign = when (align) {
            1 -> Paint.Align.CENTER
            2 -> Paint.Align.RIGHT
            else -> Paint.Align.LEFT
        }
    }

    /** dibuja [s] (alineado 0 izq., 1 centro, 2 der.) y devuelve su ancho */
    fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, weight: Int = 400,
             align: Int = 0, spacing: Float = 0f, italic: Boolean = false): Float {
        setText(size, color, weight, align, spacing, italic)
        c.drawText(s, x, y, tp)
        return tp.measureText(s)
    }

    fun measure(s: String, size: Float, weight: Int = 400, spacing: Float = 0f): Float {
        setText(size, 0, weight, 0, spacing)
        return tp.measureText(s)
    }

    /** recorta con «…» si no cabe */
    fun fit(s: String, maxW: Float, size: Float, weight: Int = 400): String {
        setText(size, 0, weight, 0, 0f)
        if (maxW <= 0f) return ""
        if (tp.measureText(s) <= maxW) return s
        val dots = tp.measureText("…")
        var n = s.length
        while (n > 0 && tp.measureText(s, 0, n) + dots > maxW) n--
        return s.substring(0, n).trimEnd() + "…"
    }

    /** tamaño de letra para que [s] quepa en [maxW] sin pasar de [size] */
    fun fitSize(s: String, maxW: Float, size: Float, weight: Int = 400): Float {
        val w = measure(s, size, weight)
        return if (w <= maxW || w <= 0f) size else size * maxW / w
    }

    // ---- textos en varias líneas (se guardan cortados para no recalcular en cada fotograma)
    private class Wrap(val w: Float, val size: Float, val lines: List<String>)

    private val wraps = HashMap<String, Wrap>()

    fun wrap(s: String, maxW: Float, size: Float, weight: Int, maxLines: Int, italic: Boolean = false): List<String> {
        val old = wraps[s]
        if (old != null && abs(old.w - maxW) < 1f && abs(old.size - size) < 0.5f && old.lines.size <= maxLines) return old.lines
        setText(size, 0, weight, 0, 0f, italic)
        val out = ArrayList<String>()
        val words = s.split(' ')
        val line = StringBuilder()
        var i = 0
        while (i < words.size) {
            val w = words[i]
            val cand = if (line.isEmpty()) w else "$line $w"
            if (tp.measureText(cand) <= maxW || line.isEmpty()) {
                line.setLength(0)
                line.append(cand)
                i++
            } else {
                out.add(line.toString())
                line.setLength(0)
                if (out.size == maxLines) break
            }
        }
        if (out.size < maxLines && line.isNotEmpty()) out.add(line.toString())
        else if (out.size == maxLines && i < words.size) {
            // queda texto: la última línea termina en «…»
            val last = out[out.size - 1] + " " + words.subList(i, words.size).joinToString(" ")
            out[out.size - 1] = fit(last, maxW, size, weight)
        }
        // la primera palabra puede ser más ancha que la línea
        for (k in out.indices) if (tp.measureText(out[k]) > maxW) out[k] = fit(out[k], maxW, size, weight)
        if (wraps.size > 300) wraps.clear()
        wraps[s] = Wrap(maxW, size, out)
        return out
    }

    // ---------------------------------------------------------------- Tarjeta y título
    fun card(c: Canvas, r: RectF) {
        when (v.look) {
            0 -> {
                fill.color = 0x0EFFFFFF
                c.drawRoundRect(r, v.radius, v.radius, fill)
                stroke.color = 0x17FFFFFF
                stroke.strokeWidth = dp(1f)
                c.drawRoundRect(r, v.radius, v.radius, stroke)
            }
            1, 2 -> {
                fill.color = if (v.look == 1) 0x14FFFFFF else 0x10FFFFFF
                c.drawRoundRect(r, v.radius, v.radius, fill)
            }
            4 -> {
                stroke.color = 0x14FFFFFF
                stroke.strokeWidth = dp(1f)
                c.drawLine(r.right, r.top + v.pad, r.right, r.bottom - v.pad, stroke)
                c.drawLine(r.left + v.pad, r.bottom, r.right - v.pad, r.bottom, stroke)
            }
        }
    }

    private fun titleSize(): Float = dp(10.5f) * v.ts

    /** título pequeño en mayúsculas; devuelve la y donde empieza el contenido */
    fun title(c: Canvas, r: RectF, s: String, color: Int, right: String? = null, rightColor: Int = v.textDim): Float {
        val p = v.pad
        val sz = titleSize()
        val y = r.top + p + sz * 0.9f
        var maxW = r.width() - p * 2
        if (right != null) {
            val rw = text(c, right, r.right - p, y, sz, rightColor, 500, 2)
            maxW -= rw + sz
        }
        text(c, fit(s, maxW, sz, 700), r.left + p, y, sz, color, 700, 0, 0.1f)
        return y + sz * 0.8f
    }

    /** mensaje centrado para un widget que necesita algo (permiso, conexión...) */
    private fun needs(c: Canvas, r: RectF, k: Box.Kind, head: String, msg: String, code: Int) {
        val top = title(c, r, head, k.color)
        val sz = dp(13f) * v.ts
        val maxW = r.width() - v.pad * 2
        val lines = wrap(msg, maxW, sz, 400, max(1, ((r.bottom - top - v.pad) / (sz * 1.35f)).toInt()).coerceAtMost(4))
        var y = (top + r.bottom) / 2f - (lines.size - 1) * sz * 0.675f + sz * 0.35f
        for (l in lines) {
            text(c, l, r.centerX(), y, sz, v.textSub, 400, 1)
            y += sz * 1.35f
        }
        v.hit(r, code)
    }

    // ---------------------------------------------------------------- Botones redondos
    /** 0 anterior, 1 reproducir, 2 pausa, 3 siguiente, 4 reiniciar, 5 más, 6 menos, 7 saltar */
    private fun glyph(c: Canvas, kind: Int, cx: Float, cy: Float, s: Float, color: Int) {
        fill.color = color
        stroke.color = color
        stroke.strokeWidth = s * 0.13f
        path.reset()
        when (kind) {
            0, 3 -> {
                val d = if (kind == 0) -1f else 1f
                path.moveTo(cx - d * s * 0.32f, cy - s * 0.36f)
                path.lineTo(cx + d * s * 0.22f, cy)
                path.lineTo(cx - d * s * 0.32f, cy + s * 0.36f)
                path.close()
                c.drawPath(path, fill)
                r1.set(cx + d * s * 0.26f - s * 0.07f, cy - s * 0.36f, cx + d * s * 0.26f + s * 0.07f, cy + s * 0.36f)
                c.drawRoundRect(r1, s * 0.05f, s * 0.05f, fill)
            }
            1 -> {
                path.moveTo(cx - s * 0.26f, cy - s * 0.4f)
                path.lineTo(cx + s * 0.4f, cy)
                path.lineTo(cx - s * 0.26f, cy + s * 0.4f)
                path.close()
                c.drawPath(path, fill)
            }
            2 -> {
                r1.set(cx - s * 0.3f, cy - s * 0.36f, cx - s * 0.08f, cy + s * 0.36f)
                c.drawRoundRect(r1, s * 0.06f, s * 0.06f, fill)
                r1.set(cx + s * 0.08f, cy - s * 0.36f, cx + s * 0.3f, cy + s * 0.36f)
                c.drawRoundRect(r1, s * 0.06f, s * 0.06f, fill)
            }
            4 -> {
                r1.set(cx - s * 0.32f, cy - s * 0.32f, cx + s * 0.32f, cy + s * 0.32f)
                c.drawArc(r1, -60f, 290f, false, stroke)
                val a = -60f * DEG
                val ex = cx + cos(a) * s * 0.32f
                val ey = cy + sin(a) * s * 0.32f
                path.moveTo(ex + s * 0.16f, ey - s * 0.02f)
                path.lineTo(ex - s * 0.02f, ey - s * 0.14f)
                path.lineTo(ex - s * 0.04f, ey + s * 0.12f)
                path.close()
                c.drawPath(path, fill)
            }
            5, 6 -> {
                c.drawLine(cx - s * 0.3f, cy, cx + s * 0.3f, cy, stroke)
                if (kind == 5) c.drawLine(cx, cy - s * 0.3f, cx, cy + s * 0.3f, stroke)
            }
            7 -> {
                path.moveTo(cx - s * 0.36f, cy - s * 0.32f)
                path.lineTo(cx + s * 0.08f, cy)
                path.lineTo(cx - s * 0.36f, cy + s * 0.32f)
                path.close()
                path.moveTo(cx - s * 0.02f, cy - s * 0.32f)
                path.lineTo(cx + s * 0.42f, cy)
                path.lineTo(cx - s * 0.02f, cy + s * 0.32f)
                path.close()
                c.drawPath(path, fill)
            }
        }
    }

    /** botón circular: estilo 0 = contorno suave, 1 = relleno de acento, 2 = blanco */
    private fun roundBtn(c: Canvas, cx: Float, cy: Float, rad: Float, kind: Int, style: Int, code: Int, arg: Int = 0, tint: Int = v.accent) {
        when (style) {
            1 -> fill.color = tint
            2 -> fill.color = 0xFFF4F2FA.toInt()
            else -> fill.color = 0x1AFFFFFF
        }
        c.drawCircle(cx, cy, rad, fill)
        val gc = when (style) {
            1 -> 0xFFFFFFFF.toInt()
            2 -> 0xFF15111F.toInt()
            else -> v.textMain
        }
        glyph(c, kind, cx, cy, rad * 0.95f, gc)
        v.hit(cx - rad * 1.15f, cy - rad * 1.15f, cx + rad * 1.15f, cy + rad * 1.15f, code, arg)
    }

    /** botón tipo píldora con texto */
    private fun pill(c: Canvas, l: Float, t: Float, rr: Float, b: Float, s: String, on: Boolean, code: Int, arg: Int = 0) {
        r1.set(l, t, rr, b)
        fill.color = if (on) v.accent else 0x1AFFFFFF
        c.drawRoundRect(r1, r1.height() / 2f, r1.height() / 2f, fill)
        var sz = min(r1.height() * 0.42f, dp(13f) * v.ts)
        sz = max(sz * 0.72f, fitSize(s, r1.width() - sz * 0.8f, sz, 500))
        text(c, fit(s, r1.width() - sz * 0.6f, sz, 500), r1.centerX(), r1.centerY() + sz * 0.36f, sz, if (on) 0xFFFFFFFF.toInt() else v.textMain, 500, 1)
        v.hit(l, t, rr, b, code, arg)
    }

    private fun ring(c: Canvas, cx: Float, cy: Float, rad: Float, frac: Float, color: Int, width: Float) {
        stroke.strokeWidth = width
        stroke.color = 0x1FFFFFFF
        c.drawCircle(cx, cy, rad, stroke)
        if (frac > 0.001f) {
            stroke.color = color
            r1.set(cx - rad, cy - rad, cx + rad, cy + rad)
            c.drawArc(r1, -90f, 360f * frac.coerceAtMost(1f), false, stroke)
        }
    }

    private fun bar(c: Canvas, l: Float, t: Float, r: Float, h: Float, frac: Float, color: Int) {
        r1.set(l, t, r, t + h)
        fill.color = 0x1FFFFFFF
        c.drawRoundRect(r1, h / 2f, h / 2f, fill)
        if (frac > 0.001f) {
            r1.right = l + (r - l) * frac.coerceIn(0f, 1f)
            fill.color = color
            c.drawRoundRect(r1, h / 2f, h / 2f, fill)
        }
    }

    // ---------------------------------------------------------------- Iconos del tiempo
    private fun cloud(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        fill.color = color
        c.drawCircle(cx - s * 0.17f, cy + s * 0.04f, s * 0.16f, fill)
        c.drawCircle(cx + s * 0.03f, cy - s * 0.06f, s * 0.22f, fill)
        c.drawCircle(cx + s * 0.22f, cy + s * 0.06f, s * 0.14f, fill)
        r1.set(cx - s * 0.33f, cy + s * 0.02f, cx + s * 0.36f, cy + s * 0.2f)
        c.drawRoundRect(r1, s * 0.09f, s * 0.09f, fill)
    }

    private fun sunGlyph(c: Canvas, cx: Float, cy: Float, rad: Float) {
        fill.color = SUN
        c.drawCircle(cx, cy, rad, fill)
        stroke.color = SUN
        stroke.strokeWidth = rad * 0.28f
        for (i in 0 until 8) {
            val a = i * 45f * DEG
            c.drawLine(cx + cos(a) * rad * 1.45f, cy + sin(a) * rad * 1.45f, cx + cos(a) * rad * 1.9f, cy + sin(a) * rad * 1.9f, stroke)
        }
    }

    private fun moonGlyph(c: Canvas, cx: Float, cy: Float, rad: Float) {
        path.reset()
        path.addCircle(cx, cy, rad, Path.Direction.CW)
        path2.reset()
        path2.addCircle(cx + rad * 0.55f, cy - rad * 0.35f, rad * 0.85f, Path.Direction.CW)
        path.op(path2, Path.Op.DIFFERENCE)
        fill.color = 0xFFE5E7EB.toInt()
        c.drawPath(path, fill)
    }

    /** icono del tiempo de tamaño [s] centrado en (cx, cy) */
    fun wicon(c: Canvas, type: Int, day: Boolean, cx: Float, cy: Float, s: Float) {
        when (type) {
            0 -> if (day) sunGlyph(c, cx, cy, s * 0.2f) else moonGlyph(c, cx, cy, s * 0.3f)
            1 -> {
                if (day) sunGlyph(c, cx - s * 0.14f, cy - s * 0.12f, s * 0.15f) else moonGlyph(c, cx - s * 0.12f, cy - s * 0.12f, s * 0.2f)
                cloud(c, cx + s * 0.06f, cy + s * 0.08f, s * 0.85f, CLOUD)
            }
            2 -> cloud(c, cx, cy, s, CLOUD)
            3 -> {
                stroke.color = CLOUD
                stroke.strokeWidth = s * 0.07f
                for (i in 0 until 3) {
                    val y = cy - s * 0.18f + i * s * 0.18f
                    val off = if (i == 1) s * 0.08f else 0f
                    c.drawLine(cx - s * 0.34f + off, y, cx + s * 0.34f + off, y, stroke)
                }
            }
            4, 5, 6 -> {
                cloud(c, cx, cy - s * 0.12f, s, if (type == 5) CLOUD_DARK else CLOUD)
                for (i in 0 until 3) {
                    val x = cx - s * 0.2f + i * s * 0.2f
                    val y = cy + s * 0.22f
                    when (type) {
                        4 -> {
                            fill.color = RAIN
                            c.drawCircle(x, y + s * 0.04f, s * 0.035f, fill)
                        }
                        5 -> {
                            stroke.color = RAIN
                            stroke.strokeWidth = s * 0.055f
                            c.drawLine(x + s * 0.04f, y - s * 0.03f, x - s * 0.04f, y + s * 0.13f, stroke)
                        }
                        else -> {
                            fill.color = 0xFFFFFFFF.toInt()
                            c.drawCircle(x, y + s * 0.05f, s * 0.045f, fill)
                        }
                    }
                }
            }
            7 -> {
                cloud(c, cx, cy - s * 0.12f, s, CLOUD_DARK)
                path.reset()
                path.moveTo(cx + s * 0.04f, cy + s * 0.04f)
                path.lineTo(cx - s * 0.1f, cy + s * 0.24f)
                path.lineTo(cx + s * 0.01f, cy + s * 0.24f)
                path.lineTo(cx - s * 0.06f, cy + s * 0.42f)
                path.lineTo(cx + s * 0.14f, cy + s * 0.18f)
                path.lineTo(cx + s * 0.03f, cy + s * 0.18f)
                path.close()
                fill.color = SUN
                c.drawPath(path, fill)
            }
        }
    }

    private fun deg(t: Float): String = Math.round(t).toString() + "°"

    private fun weatherMissing(c: Canvas, r: RectF, k: Box.Kind, head: String) {
        when (BoxData.wState) {
            0 -> needs(c, r, k, head, "Toca para permitir la ubicación aproximada y ver el tiempo", A_PERM_LOC)
            1 -> needs(c, r, k, head, "Buscando el tiempo…", A_WEATHER)
            else -> needs(c, r, k, head, BoxData.wErr.ifEmpty { "No se pudo cargar el tiempo" } + " · toca para reintentar", A_WEATHER)
        }
    }

    // ---------------------------------------------------------------- Despachador
    fun draw(c: Canvas, it: Box.Item, r: RectF) {
        val k = Box.kind(it.type)
        card(c, r)
        c.save()
        c.clipRect(r)
        when (it.type) {
            "clock" -> clock(c, r)
            "analog" -> analog(c, r)
            "words" -> words(c, r, k)
            "world" -> world(c, r, k)
            "month" -> month(c, r, k)
            "progress" -> progress(c, r, k)
            "weather" -> weather(c, r, k)
            "hours" -> hours(c, r, k)
            "days" -> days(c, r, k)
            "sun" -> sun(c, r, k)
            "moon" -> moon(c, r, k)
            "battery" -> battery(c, r, k)
            "ram" -> ram(c, r, k)
            "storage" -> storage(c, r, k)
            "net" -> net(c, r, k)
            "media" -> media(c, r, k)
            "notis" -> notis(c, r, k)
            "agenda" -> agenda(c, r, k)
            "nextup" -> nextup(c, r, k)
            "timer" -> timer(c, r, k)
            "stopwatch" -> stopwatch(c, r, k)
            "focus" -> focus(c, r, k)
            "counter" -> counter(c, r, k)
            "water" -> water(c, r, k)
            "checklist" -> checklist(c, r, k)
            "note" -> note(c, r, k)
            "quote" -> quote(c, r, k)
            "breathe" -> breathe(c, r, k)
            "apps" -> apps(c, r)
            "photos" -> photos(c, r, k)
            "contacts" -> contacts(c, r, k)
            "search" -> search(c, r)
            "toggles" -> toggles(c, r, k)
            "screentime" -> screentime(c, r, k)
            "countdown" -> countdown(c, r, k)
            "habits" -> habits(c, r, k)
            "calc" -> calc(c, r, k)
            "currency" -> currency(c, r, k)
            "news" -> news(c, r, k)
        }
        c.restore()
    }

    // ================================================================ Hora
    private fun clock(c: Canvas, r: RectF) {
        val p = v.pad
        val small = dp(11f) * v.ts
        val sy = r.top + p + small
        fill.color = if (BoxData.batPlugged) GREEN else v.accent
        c.drawCircle(r.left + p + small * 0.3f, sy - small * 0.36f, small * 0.28f, fill)
        val sx = r.left + p + small * 0.95f
        text(c, fit(v.statusLine, r.right - p - sx, small, 500), sx, sy, small, v.textSub, 500)
        val dateSz = dp(14f) * v.ts
        val wSz = dp(12.5f) * v.ts
        val wline = BoxData.wState == 2 && r.height() > dp(150f) * v.ts
        val top = sy + small * 0.5f
        val reserve = dateSz * 1.6f + (if (wline) wSz * 2.4f else 0f) + p * 0.6f
        var big = (r.bottom - reserve - top) / 0.8f
        val secs = S.b(S.BX_SECONDS)
        val maxW = r.width() - p * 2
        val hmW = measure(v.hm, big, 200)
        val secW = if (secs) measure("00", big * 0.3f, 300) + big * 0.08f else 0f
        if (hmW + secW > maxW) big *= maxW / (hmW + secW)
        big = big.coerceAtLeast(dp(18f))
        val by = top + big * 0.8f
        val w = text(c, v.hm, r.left + p - big * 0.03f, by, big, v.textMain, 200)
        if (secs) text(c, v.ss, r.left + p + w + big * 0.05f, by - big * 0.42f, big * 0.3f, v.textSub, 300)
        val dy = by + dateSz * 1.5f
        text(c, fit(v.dateLong, maxW, dateSz, 400), r.left + p, dy, dateSz, v.textSub, 400)
        if (wline && dy + wSz * 2.2f < r.bottom) {
            val iy = dy + wSz * 1.9f
            wicon(c, BoxData.wIcon(BoxData.wCode), BoxData.wDay, r.left + p + wSz * 1.1f, iy - wSz * 0.35f, wSz * 2.2f)
            val tx = r.left + p + wSz * 2.6f
            val tw = text(c, deg(BoxData.wTemp), tx, iy, wSz * 1.25f, v.textMain, 400)
            val rest = BoxData.wDesc(BoxData.wCode) + if (BoxData.place.isNotEmpty()) " · " + BoxData.place else ""
            text(c, fit(rest, r.right - p - tx - tw - wSz * 0.6f, wSz, 400), tx + tw + wSz * 0.6f, iy, wSz, v.textSub)
        }
        v.hit(r, A_ALARMS)
    }

    private fun analog(c: Canvas, r: RectF) {
        val cx = r.centerX()
        val cy = r.centerY()
        val rad = min(r.width(), r.height()) / 2f - v.pad * 0.7f
        for (i in 0 until 60) {
            val a = i * 6f * DEG
            val big = i % 5 == 0
            val ra = rad * if (big) 0.86f else 0.92f
            val rb = rad * 0.97f
            stroke.strokeWidth = if (big) rad * 0.028f else rad * 0.011f
            stroke.color = if (big) v.textMain else v.textDim
            c.drawLine(cx + sin(a) * ra, cy - cos(a) * ra, cx + sin(a) * rb, cy - cos(a) * rb, stroke)
        }
        val ns = rad * 0.15f
        if (rad > dp(50f)) {
            text(c, "12", cx, cy - rad * 0.66f + ns * 0.36f, ns, v.textMain, 300, 1)
            text(c, "3", cx + rad * 0.66f, cy + ns * 0.36f, ns, v.textMain, 300, 1)
            text(c, "6", cx, cy + rad * 0.66f + ns * 0.36f, ns, v.textMain, 300, 1)
            text(c, "9", cx - rad * 0.66f, cy + ns * 0.36f, ns, v.textMain, 300, 1)
        }
        val cal = v.cal
        val s = cal.get(Calendar.SECOND).toFloat()
        val m = cal.get(Calendar.MINUTE) + s / 60f
        val h = cal.get(Calendar.HOUR) + m / 60f
        hand(c, cx, cy, h * 30f, rad * 0.5f, rad * 0.06f, v.textMain, 0f)
        hand(c, cx, cy, m * 6f, rad * 0.78f, rad * 0.04f, v.textMain, 0f)
        if (S.b(S.BX_SECONDS)) hand(c, cx, cy, s * 6f, rad * 0.86f, rad * 0.014f, v.accent, rad * 0.16f)
        fill.color = v.accent
        c.drawCircle(cx, cy, rad * 0.045f, fill)
        v.hit(r, A_ALARMS)
    }

    private fun hand(c: Canvas, cx: Float, cy: Float, deg: Float, len: Float, w: Float, color: Int, tail: Float) {
        val a = deg * DEG
        stroke.strokeWidth = w
        stroke.color = color
        c.drawLine(cx - sin(a) * tail, cy + cos(a) * tail, cx + sin(a) * len, cy - cos(a) * len, stroke)
    }

    private fun words(c: Canvas, r: RectF, k: Box.Kind) {
        val p = v.pad
        val maxW = r.width() - p * 2
        val preSz = dp(15f) * v.ts
        val one = v.wHour + " " + v.wMin
        var big = min(r.height() * 0.3f, fitSize(one, maxW, r.height() * 0.3f, 300))
        val twoLines = big < r.height() * 0.2f && v.wMin.isNotEmpty()
        if (twoLines) {
            big = min(r.height() * 0.24f, min(fitSize(v.wHour, maxW, r.height() * 0.24f, 300), fitSize(v.wMin, maxW, r.height() * 0.24f, 300)))
        }
        val blockH = preSz * 1.3f + big * (if (twoLines) 2.1f else 1.05f) + preSz * 1.5f
        var y = r.centerY() - blockH / 2f + preSz
        text(c, v.wPre, r.left + p, y, preSz, v.textSub, 400)
        y += big * 1.02f
        if (twoLines) {
            text(c, v.wHour, r.left + p, y, big, v.accent, 500)
            y += big * 1.05f
            text(c, v.wMin, r.left + p, y, big, v.textMain, 300)
        } else {
            val hw = text(c, v.wHour, r.left + p, y, big, v.accent, 500)
            if (v.wMin.isNotEmpty()) text(c, " " + v.wMin, r.left + p + hw, y, big, v.textMain, 300)
        }
        y += preSz * 1.6f
        text(c, fit(v.wAfter, maxW, preSz * 0.9f, 400), r.left + p, y, preSz * 0.9f, v.textDim, 400)
        v.hit(r, A_ALARMS)
    }

    private fun zone(tz: String): Calendar = zoneCal.getOrPut(tz) { Calendar.getInstance(TimeZone.getTimeZone(tz)) }

    private fun world(c: Canvas, r: RectF, k: Box.Kind) {
        val p = v.pad
        val list = BoxData.cities
        val minCol = dp(78f) * v.ts
        val n = min(list.size + 1, max(1, ((r.width() - p) / minCol).toInt()))
        val colW = (r.width() - p * 2) / n
        val localOff = TimeZone.getDefault().getOffset(v.now)
        val nameSz = dp(10.5f) * v.ts
        val subSz = dp(11f) * v.ts
        val big = min((r.height() - p * 2 - nameSz * 2f - subSz * 2f) * 0.95f, colW * 0.36f).coerceAtLeast(dp(14f))
        val totalH = nameSz * 1.6f + big + subSz * 1.7f
        val top = r.centerY() - totalH / 2f
        for (i in 0 until n) {
            val x = r.left + p + colW * i + colW / 2f
            val tzId = if (i == 0) TimeZone.getDefault().id else list[i - 1]
            val zc = zone(tzId)
            zc.timeInMillis = v.now
            val name = if (i == 0) (if (BoxData.place.isNotEmpty()) BoxData.place else "Aquí") else BoxData.cityName(tzId)
            text(c, fit(name.uppercase(), colW - nameSz, nameSz, 600), x, top + nameSz, nameSz, k.color, 600, 1, 0.08f)
            val hh = if (v.is24) zc.get(Calendar.HOUR_OF_DAY) else (zc.get(Calendar.HOUR).let { if (it == 0) 12 else it })
            text(c, NUMS[hh] + ":" + two(zc.get(Calendar.MINUTE)), x, top + nameSz * 1.6f + big * 0.92f, big, v.textMain, 200, 1)
            val dd = dayIndex(v.now, zc.timeZone) - dayIndex(v.now, TimeZone.getDefault())
            val dayS = when {
                dd > 0 -> "Mañana"
                dd < 0 -> "Ayer"
                else -> "Hoy"
            }
            val diff = (TimeZone.getTimeZone(tzId).getOffset(v.now) - localOff) / 3_600_000f
            val diffS = when {
                i == 0 || abs(diff) < 0.01f -> ""
                diff == floor(diff) -> (if (diff > 0) ", +" else ", −") + abs(diff).toInt() + " h"
                else -> (if (diff > 0) ", +" else ", −") + String.format("%.1f", abs(diff)).replace('.', ',') + " h"
            }
            text(c, fit(dayS + diffS, colW - subSz, subSz, 400), x, top + nameSz * 1.6f + big + subSz * 1.5f, subSz, v.textDim, 400, 1)
            if (i > 0) {
                stroke.color = 0x14FFFFFF
                stroke.strokeWidth = dp(1f)
                val lx = r.left + p + colW * i
                c.drawLine(lx, r.top + p * 1.2f, lx, r.bottom - p * 1.2f, stroke)
            }
        }
        v.hit(r, A_WORLD_EDIT)
    }

    private fun month(c: Canvas, r: RectF, k: Box.Kind) {
        mcal.timeInMillis = v.now
        mcal.set(Calendar.DAY_OF_MONTH, 1)
        mcal.add(Calendar.MONTH, v.monthOff)
        val m = mcal.get(Calendar.MONTH)
        val y = mcal.get(Calendar.YEAR)
        mcal.firstDayOfWeek = Calendar.MONDAY
        mcal.minimalDaysInFirstWeek = 4
        mcal.timeInMillis = v.now
        val week = if (v.monthOff == 0) mcal.get(Calendar.WEEK_OF_YEAR) else -1
        mcal.timeInMillis = v.now
        mcal.set(Calendar.DAY_OF_MONTH, 1)
        mcal.add(Calendar.MONTH, v.monthOff)
        val first = dow(mcal)
        val dim = mcal.getActualMaximum(Calendar.DAY_OF_MONTH)
        mcal.add(Calendar.MONTH, -1)
        val prevDim = mcal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val today = if (v.monthOff == 0) v.cal.get(Calendar.DAY_OF_MONTH) else -1
        val top = title(c, r, MONTHS_UP[m] + " " + y, k.color, if (week > 0) "Semana $week" else null)
        val p = v.pad
        val gw = (r.width() - p * 2) / 7f
        val rows = 7
        val gh = (r.bottom - p * 0.6f - top) / rows
        val sz = min(gh * 0.5f, gw * 0.42f)
        for (i in 0 until 7) {
            text(c, DOW_LETTER[i], r.left + p + gw * (i + 0.5f), top + gh * 0.6f, sz * 0.85f, v.textDim, 600, 1)
        }
        for (cell in 0 until 42) {
            val col = cell % 7
            val row = cell / 7
            val d = cell - first + 1
            val cx = r.left + p + gw * (col + 0.5f)
            val cy = top + gh * (row + 1.5f)
            val inMonth = d in 1..dim
            val label = when {
                d < 1 -> prevDim + d
                d > dim -> d - dim
                else -> d
            }
            val isToday = inMonth && d == today
            if (isToday) {
                val rr = min(gw, gh) * 0.46f
                r1.set(cx - rr, cy - rr, cx + rr, cy + rr)
                fill.color = v.accent
                c.drawRoundRect(r1, rr * 0.45f, rr * 0.45f, fill)
            }
            val col2 = when {
                isToday -> 0xFFFFFFFF.toInt()
                !inMonth -> 0x33FFFFFF
                col >= 5 -> blend(v.accent, 0xFFFFFFFF.toInt(), 0.35f)
                else -> v.textMain
            }
            text(c, NUMS[label], cx, cy + sz * 0.36f, sz, col2, if (isToday) 700 else 400, 1)
        }
        v.hit(r, A_CALENDAR)
        v.hit(r.left, r.top, r.centerX(), top, A_MONTH_PREV)
        v.hit(r.centerX(), r.top, r.right, top, A_MONTH_NEXT)
    }

    private fun progress(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "PROGRESO", k.color)
        val cal = v.cal
        val sec = cal.get(Calendar.HOUR_OF_DAY) * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND)
        val dayF = sec / 86400f
        val weekF = (dow(cal) * 86400 + sec) / (7f * 86400f)
        val dim = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val monthF = ((cal.get(Calendar.DAY_OF_MONTH) - 1) * 86400 + sec) / (dim * 86400f)
        val diy = cal.getActualMaximum(Calendar.DAY_OF_YEAR)
        val yearF = ((cal.get(Calendar.DAY_OF_YEAR) - 1) * 86400 + sec) / (diy * 86400f)
        val p = v.pad
        val sz = dp(12f) * v.ts
        val rowH = sz * 2.6f
        val n = ((r.bottom - p * 0.5f - top) / rowH).toInt().coerceIn(1, 4)
        val names = PROG_NAMES
        val vals = progVals
        vals[0] = dayF
        vals[1] = weekF
        vals[2] = monthF
        vals[3] = yearF
        val gap = ((r.bottom - p * 0.5f - top) - n * rowH) / (n + 1)
        var y = top + gap
        for (i in 0 until n) {
            text(c, names[i], r.left + p, y + sz, sz, v.textSub, 500)
            text(c, PCT[(vals[i] * 100f).toInt().coerceIn(0, 100)], r.right - p, y + sz, sz, v.textMain, 500, 2)
            bar(c, r.left + p, y + sz * 1.55f, r.right - p, sz * 0.5f, vals[i], v.accent)
            y += rowH + gap
        }
    }

    // ================================================================ Clima y cielo
    private fun weather(c: Canvas, r: RectF, k: Box.Kind) {
        if (BoxData.wState != 2) {
            weatherMissing(c, r, k, "TIEMPO")
            return
        }
        val top = title(c, r, "TIEMPO", k.color, BoxData.place.ifEmpty { null })
        val p = v.pad
        val h = r.bottom - p - top
        val ic = min(h, r.width() * 0.3f)
        val cy = top + h / 2f
        wicon(c, BoxData.wIcon(BoxData.wCode), BoxData.wDay, r.left + p + ic / 2f, cy, ic)
        val x = r.left + p + ic + p * 0.6f
        val big = min(h * 0.55f, dp(44f) * v.ts)
        val tw = text(c, deg(BoxData.wTemp), x, cy + big * 0.1f, big, v.textMain, 300)
        val sz = dp(12.5f) * v.ts
        val tx = x + tw + p * 0.6f
        val maxW = r.right - p - tx
        text(c, fit(BoxData.wDesc(BoxData.wCode), maxW, sz * 1.1f, 500), tx, cy - big * 0.32f + sz, sz * 1.1f, v.textMain, 500)
        val d = BoxData.today(v.now)
        val line2 = (if (d != null) "Máx " + deg(d.max) + " · Mín " + deg(d.min) + " · " else "") + "Sensación " + deg(BoxData.wFeels)
        val ls = wrap(line2, maxW, sz, 400, 2)
        var yy = cy - big * 0.32f + sz * 2.5f
        for (l in ls) {
            text(c, l, tx, yy, sz, v.textSub)
            yy += sz * 1.3f
        }
        v.hit(r, A_WEATHER)
    }

    private fun hours(c: Canvas, r: RectF, k: Box.Kind) {
        if (BoxData.wState != 2 || BoxData.hours.isEmpty()) {
            weatherMissing(c, r, k, "PRÓXIMAS HORAS")
            return
        }
        val top = title(c, r, "PRÓXIMAS HORAS", k.color, BoxData.place.ifEmpty { null })
        val p = v.pad
        val list = BoxData.hours
        var start = 0
        while (start < list.size - 1 && list[start].t + 3_600_000L <= v.now) start++
        val minCol = dp(44f) * v.ts
        var n = ((r.width() - p * 2) / minCol).toInt().coerceIn(3, 13)
        val step = if (n >= 8 || r.width() > r.height() * 3.2f) 1 else 2
        n = min(n, (list.size - start + step - 1) / step)
        if (n <= 0) return
        val colW = (r.width() - p * 2) / n
        val h = r.bottom - p * 0.6f - top
        val sz = dp(11.5f) * v.ts
        val ic = min(colW * 0.7f, h - sz * 3.4f).coerceAtLeast(dp(14f))
        val cy = top + h / 2f
        for (i in 0 until n) {
            val e = list[start + i * step]
            val x = r.left + p + colW * (i + 0.5f)
            mcal.timeInMillis = e.t
            val lbl = if (i == 0) "Ahora" else two(mcal.get(Calendar.HOUR_OF_DAY))
            text(c, lbl, x, cy - ic / 2f - sz * 0.6f, sz, v.textDim, 500, 1)
            wicon(c, BoxData.wIcon(e.code), e.day, x, cy, ic)
            text(c, deg(e.temp), x, cy + ic / 2f + sz * 1.4f, sz * 1.1f, v.textMain, 500, 1)
        }
        v.hit(r, A_WEATHER)
    }

    private fun days(c: Canvas, r: RectF, k: Box.Kind) {
        if (BoxData.wState != 2 || BoxData.days.isEmpty()) {
            weatherMissing(c, r, k, "7 DÍAS")
            return
        }
        val top = title(c, r, "7 DÍAS", k.color, BoxData.place.ifEmpty { null })
        val p = v.pad
        val list = BoxData.days
        var start = 0
        while (start < list.size - 1 && list[start + 1].t <= v.now) start++
        val minCol = dp(50f) * v.ts
        val n = min(((r.width() - p * 2) / minCol).toInt().coerceIn(2, 7), list.size - start)
        if (n <= 0) return
        val colW = (r.width() - p * 2) / n
        val h = r.bottom - p * 0.6f - top
        val sz = dp(11.5f) * v.ts
        val ic = min(colW * 0.6f, h - sz * 3.6f).coerceAtLeast(dp(14f))
        val cy = top + h / 2f
        for (i in 0 until n) {
            val d = list[start + i]
            val x = r.left + p + colW * (i + 0.5f)
            mcal.timeInMillis = d.t + 43_200_000L
            val lbl = if (i == 0) "Hoy" else DOW_SHORT[dow(mcal)]
            text(c, lbl, x, cy - ic / 2f - sz * 0.6f, sz, v.textDim, 500, 1)
            wicon(c, BoxData.wIcon(d.code), true, x, cy, ic)
            val ty = cy + ic / 2f + sz * 1.4f
            val mx = deg(d.max)
            val mn = deg(d.min)
            val wMax = measure(mx, sz * 1.05f, 600)
            val wMin = measure(mn, sz * 0.95f, 400)
            val sx = x - (wMax + wMin + sz * 0.3f) / 2f
            text(c, mx, sx, ty, sz * 1.05f, v.textMain, 600)
            text(c, mn, sx + wMax + sz * 0.3f, ty, sz * 0.95f, v.textDim, 400)
        }
        v.hit(r, A_WEATHER)
    }

    private fun sun(c: Canvas, r: RectF, k: Box.Kind) {
        val d = BoxData.today(v.now)
        if (BoxData.wState != 2 || d == null || d.rise <= 0L) {
            weatherMissing(c, r, k, "SOL")
            return
        }
        val dayLen = (d.set - d.rise).coerceAtLeast(0L)
        val right = "Luz " + (dayLen / 3_600_000L) + " h " + (dayLen / 60_000L % 60L) + " min · UV " + Math.round(d.uv)
        val top = title(c, r, "SOL", k.color, right)
        val p = v.pad
        val sz = dp(11.5f) * v.ts
        val arcW = r.width() - p * 2.4f
        val arcH = min((r.bottom - top - sz * 3.4f - p), arcW / 2f)
        if (arcH < dp(16f)) return
        val cx = r.centerX()
        val baseY = top + sz * 0.6f + arcH
        r2.set(cx - arcW / 2f, baseY - arcH, cx + arcW / 2f, baseY + arcH)
        val f = ((v.now - d.rise).toFloat() / dayLen.coerceAtLeast(1L)).coerceIn(0f, 1f)
        stroke.strokeWidth = dp(2f)
        stroke.color = 0x26FFFFFF
        c.drawArc(r2, 180f, 180f, false, stroke)
        stroke.color = SUN
        if (f > 0f) c.drawArc(r2, 180f, 180f * f, false, stroke)
        stroke.color = 0x1AFFFFFF
        stroke.strokeWidth = dp(1f)
        c.drawLine(r.left + p, baseY, r.right - p, baseY, stroke)
        val a = (180f + 180f * f) * DEG
        val sx = cx + cos(a) * arcW / 2f
        val sy = baseY + sin(a) * arcH
        val up = v.now in d.rise..d.set
        fill.color = if (up) SUN else 0x66FFC857
        c.drawCircle(sx, sy, dp(6f) * v.ts, fill)
        mcal.timeInMillis = d.rise
        val rise = two(mcal.get(Calendar.HOUR_OF_DAY)) + ":" + two(mcal.get(Calendar.MINUTE))
        mcal.timeInMillis = d.set
        val set = two(mcal.get(Calendar.HOUR_OF_DAY)) + ":" + two(mcal.get(Calendar.MINUTE))
        val ly = baseY + sz * 1.6f
        text(c, "↑ $rise", r.left + p, ly, sz, v.textSub, 500)
        text(c, "↓ $set", r.right - p, ly, sz, v.textSub, 500, 2)
        val mid = when {
            v.now < d.rise -> "Amanece en " + span(d.rise - v.now)
            v.now < d.set -> "Quedan " + span(d.set - v.now) + " de luz"
            else -> "Ya se puso el sol"
        }
        text(c, fit(mid, r.width() - p * 2 - measure("↑ 00:00", sz, 500) * 2.2f, sz, 400), cx, ly, sz, v.textDim, 400, 1)
    }

    /** "3 h 20 min" / "45 min" */
    fun span(ms: Long): String {
        val m = (ms / 60_000L).coerceAtLeast(0L)
        return if (m >= 60) (m / 60) .toString() + " h " + (m % 60) + " min" else "$m min"
    }

    private fun moonPath(cx: Float, cy: Float, rad: Float, ph: Float) {
        path.reset()
        val waxing = ph < 0.5f
        val rx = max(abs(rad * cos(2f * PI.toFloat() * ph)), 0.01f)
        r1.set(cx - rad, cy - rad, cx + rad, cy + rad)
        r2.set(cx - rx, cy - rad, cx + rx, cy + rad)
        val cosv = cos(2f * PI.toFloat() * ph)
        if (waxing) {
            path.arcTo(r1, -90f, 180f, true)
            path.arcTo(r2, 90f, if (cosv > 0f) -180f else 180f, false)
        } else {
            path.arcTo(r1, 90f, 180f, true)
            path.arcTo(r2, 270f, if (cosv < 0f) 180f else -180f, false)
        }
        path.close()
    }

    private fun moon(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "LUNA", k.color)
        val p = v.pad
        val age = v.moonAge
        val ph = (age / 29.530588853).toFloat()
        val h = r.bottom - p - top
        val rad = min(h, r.width() * 0.34f) / 2f
        val cx = r.left + p + rad
        val cy = top + h / 2f
        fill.color = 0xFF2A2735.toInt()
        c.drawCircle(cx, cy, rad, fill)
        moonPath(cx, cy, rad, ph)
        fill.color = 0xFFE8E6EF.toInt()
        c.drawPath(path, fill)
        val x = cx + rad + p
        val maxW = r.right - p - x
        val sz = dp(14f) * v.ts
        val lit = Math.round((1f - cos(2f * PI.toFloat() * ph)) / 2f * 100f)
        val toFull = ((0.5f - ph + 1f) % 1f) * 29.53f
        val toNew = ((1f - ph) % 1f) * 29.53f
        val next = if (toFull < toNew) "Luna llena en " + days(toFull) else "Luna nueva en " + days(toNew)
        val nsz = max(sz * 0.72f, fitSize(v.moonName, maxW, sz, 600))
        text(c, fit(v.moonName, maxW, nsz, 600), x, cy - sz * 0.5f, nsz, v.textMain, 600)
        text(c, fit("$lit % iluminada", maxW, sz * 0.85f, 400), x, cy + sz * 0.75f, sz * 0.85f, v.textSub)
        text(c, fit(next, maxW, sz * 0.85f, 400), x, cy + sz * 1.95f, sz * 0.85f, v.textDim)
    }

    private fun days(d: Float): String {
        val n = Math.round(d)
        return when {
            n <= 0 -> "menos de un día"
            n == 1 -> "1 día"
            else -> "$n días"
        }
    }

    // ================================================================ Teléfono
    private fun battery(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "BATERÍA", k.color)
        val p = v.pad
        val lvl = BoxData.batLevel.coerceAtLeast(0)
        val col = when {
            BoxData.batPlugged -> GREEN
            lvl < 15 -> RED
            lvl < 30 -> AMBER
            else -> GREEN
        }
        val sz = dp(12f) * v.ts
        val state = when {
            BoxData.batFull -> "Cargada"
            BoxData.batPlugged -> "Cargando"
            else -> "Con batería"
        } + " · " + Math.round(BoxData.batTemp) + " °C"
        val care = if (BoxData.batPlugged && lvl >= 80) "Al $lvl %: ya puedes desenchufar" else ""
        val h = r.bottom - p - top
        val wide = r.width() > h * 1.5f
        if (wide) {
            val rad = h * 0.4f
            val cx = r.left + p + rad + dp(4f)
            val cy = top + h / 2f
            ring(c, cx, cy, rad, lvl / 100f, col, rad * 0.16f)
            text(c, PCT[lvl.coerceIn(0, 100)], cx, cy + rad * 0.14f, rad * 0.42f, v.textMain, 500, 1)
            val x = cx + rad + p
            val maxW = r.right - p - x
            text(c, fit(state, maxW, sz, 500), x, cy - sz * 0.2f, sz, v.textSub, 500)
            if (care.isNotEmpty()) {
                val ls = wrap(care, maxW, sz, 400, 2)
                var y = cy + sz * 1.3f
                for (l in ls) {
                    text(c, l, x, y, sz, v.accent)
                    y += sz * 1.3f
                }
            }
        } else {
            val textH = sz * (if (care.isNotEmpty()) 3.6f else 2f)
            val rad = min((h - textH) * 0.46f, r.width() * 0.32f).coerceAtLeast(dp(10f))
            val cx = r.centerX()
            val cy = top + (h - textH) / 2f
            ring(c, cx, cy, rad, lvl / 100f, col, rad * 0.16f)
            text(c, PCT[lvl.coerceIn(0, 100)], cx, cy + rad * 0.14f, rad * 0.42f, v.textMain, 500, 1)
            var y = cy + rad + sz * 1.7f
            text(c, fit(state, r.width() - p * 2, sz, 500), cx, y, sz, v.textSub, 500, 1)
            if (care.isNotEmpty()) {
                y += sz * 1.4f
                text(c, fit(care, r.width() - p * 2, sz * 0.95f, 400), cx, y, sz * 0.95f, v.accent, 400, 1)
            }
        }
        v.hit(r, A_BATTERY)
    }

    /** número grande + unidad pequeña + texto gris; devuelve la y de abajo */
    private fun bigValue(c: Canvas, r: RectF, top: Float, value: String, unit: String, sub: String, maxH: Float): Float {
        val p = v.pad
        var big = min(maxH, dp(40f) * v.ts)
        val uSz = dp(12f) * v.ts
        val need = measure(value, big, 300) + measure(unit, uSz, 500) + measure(sub, uSz, 400) + uSz
        if (need > r.width() - p * 2) big *= ((r.width() - p * 2) / need).coerceAtLeast(0.55f)
        val y = top + big * 0.92f
        val w = text(c, value, r.left + p, y, big, v.textMain, 300)
        val uw = text(c, unit, r.left + p + w + uSz * 0.3f, y, uSz, v.textSub, 500)
        if (sub.isNotEmpty()) text(c, fit(sub, r.right - p - (r.left + p + w + uSz * 0.6f + uw), uSz, 400),
            r.left + p + w + uSz * 0.6f + uw, y, uSz, v.textDim, 400)
        return y
    }

    private fun spark(c: Canvas, r: RectF, top: Float, hist: FloatArray, maxV: Float, color: Int) {
        val n = BoxData.histCount
        if (n < 2 || top >= r.bottom - dp(8f)) return
        val l = r.left + v.pad * 0.5f
        val rr = r.right - v.pad * 0.5f
        val b = r.bottom - v.pad * 0.5f
        val h = b - top
        val step = (rr - l) / (BoxData.HIST - 1)
        path.reset()
        val start = BoxData.HIST - n
        for (i in 0 until n) {
            val idx = (BoxData.histPos - n + i + BoxData.HIST * 2) % BoxData.HIST
            val x = l + step * (start + i)
            val y = b - h * (hist[idx] / maxV).coerceIn(0f, 1f)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        stroke.color = color
        stroke.strokeWidth = dp(1.6f)
        c.drawPath(path, stroke)
        path.lineTo(rr, b)
        path.lineTo(l + step * start, b)
        path.close()
        // degradado de 0 a 1 guardado por color; se estira a la altura de la gráfica con una matriz
        val sh = sparkShaders.getOrPut(color) {
            LinearGradient(0f, 0f, 0f, 1f, (color and 0x00FFFFFF) or 0x40000000, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        }
        sparkM.setScale(1f, h)
        sparkM.postTranslate(0f, top)
        sh.setLocalMatrix(sparkM)
        fill.shader = sh
        c.drawPath(path, fill)
        fill.shader = null
    }

    private fun ram(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "MEMORIA", k.color)
        val h = r.bottom - top
        val y = bigValue(c, r, top + v.pad * 0.2f, bytes(BoxData.ramUsed), "GB", "/ " + bytes(BoxData.ramTotal) + " GB", h * 0.36f)
        spark(c, r, y + dp(6f), BoxData.ramHist, 1f, k.color)
        v.hit(r, A_STORAGE)
    }

    private fun storage(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "ALMACENAMIENTO", k.color)
        val p = v.pad
        val h = r.bottom - top
        val y = bigValue(c, r, top + p * 0.2f, bytes(BoxData.stoUsed), "GB", "/ " + bytes(BoxData.stoTotal) + " GB", h * 0.36f)
        val f = if (BoxData.stoTotal > 0) BoxData.stoUsed.toFloat() / BoxData.stoTotal else 0f
        val sz = dp(11.5f) * v.ts
        val by = y + sz * 1.2f
        if (by + sz * 2.6f < r.bottom) {
            bar(c, r.left + p, by, r.right - p, sz * 0.55f, f, k.color)
            text(c, bytes(BoxData.stoTotal - BoxData.stoUsed) + " GB libres", r.left + p, by + sz * 2.1f, sz, v.textSub)
        }
        v.hit(r, A_STORAGE)
    }

    private fun net(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "RED", k.color)
        val h = r.bottom - top
        val (n, u) = rate(BoxData.rxRate + BoxData.txRate)
        val (dn, du) = rate(BoxData.rxRate)
        val (un, uu) = rate(BoxData.txRate)
        val y = bigValue(c, r, top + v.pad * 0.2f, n, u, "↓ $dn $du · ↑ $un $uu", h * 0.36f)
        var mx = 32_768f
        for (x in BoxData.netHist) if (x > mx) mx = x
        spark(c, r, y + dp(6f), BoxData.netHist, mx * 1.1f, k.color)
        v.hit(r, A_NET)
    }

    // ================================================================ Música y avisos
    private fun media(c: Canvas, r: RectF, k: Box.Kind) {
        val p = v.pad
        val ok = v.notiOk
        val m = BoxData.media
        if (!ok) v.hit(r, A_PERM_NOTI) else if (m != null) v.hit(r, A_MEDIA_OPEN)
        val art: Bitmap? = if (ok) BoxData.art() else null
        val artS = min(r.height() - p * 2, r.width() * 0.42f)
        var x0 = r.left + p
        if (artS >= dp(48f)) {
            r2.set(r.left + p, r.top + p, r.left + p + artS, r.top + p + artS)
            val rad = dp(12f)
            if (art != null) {
                c.save()
                path.reset()
                path.addRoundRect(r2, rad, rad, Path.Direction.CW)
                c.clipPath(path)
                c.drawBitmap(art, null, r2, bmp)
                c.restore()
            } else {
                fill.color = 0x14FFFFFF
                c.drawRoundRect(r2, rad, rad, fill)
                // nota musical
                val s = artS * 0.3f
                fill.color = k.color
                c.drawCircle(r2.centerX() - s * 0.25f, r2.centerY() + s * 0.45f, s * 0.22f, fill)
                stroke.color = k.color
                stroke.strokeWidth = s * 0.1f
                c.drawLine(r2.centerX() - s * 0.05f, r2.centerY() + s * 0.45f, r2.centerX() - s * 0.05f, r2.centerY() - s * 0.5f, stroke)
                c.drawLine(r2.centerX() - s * 0.05f, r2.centerY() - s * 0.5f, r2.centerX() + s * 0.4f, r2.centerY() - s * 0.3f, stroke)
            }
            x0 = r2.right + p
        }
        val maxW = r.right - p - x0
        val small = dp(10.5f) * v.ts
        val big = (dp(19f) * v.ts * (r.height() / (dp(150f) * v.ts)).coerceIn(0.85f, 1.6f))
        val btnR = min(dp(22f) * v.ts * (r.height() / (dp(150f) * v.ts)).coerceIn(0.8f, 1.5f), (r.bottom - r.top) * 0.14f)
        // controles abajo
        val cy = r.bottom - p - btnR
        val cx = x0 + maxW * 0.5f
        val gapB = btnR * 2.6f
        roundBtn(c, cx - gapB, cy, btnR * 0.75f, 0, 0, A_MEDIA_PREV)
        roundBtn(c, cx, cy, btnR, if (BoxData.playing()) 2 else 1, 2, A_MEDIA_PLAY)
        roundBtn(c, cx + gapB, cy, btnR * 0.75f, 3, 0, A_MEDIA_NEXT)
        var y = r.top + p + small
        val head = if (ok && m != null) BoxData.player().uppercase().ifEmpty { "AHORA SUENA" } else "AHORA SUENA"
        text(c, fit(head, maxW, small, 700), x0, y, small, k.color, 700, 0, 0.1f)
        if (!ok) {
            val ls = wrap("Toca para ver qué suena: permite el acceso a las notificaciones", maxW, small * 1.2f, 400, 3)
            y += small * 1.9f
            for (l in ls) {
                text(c, l, x0, y, small * 1.2f, v.textSub)
                y += small * 1.6f
            }
            return
        }
        if (m == null) {
            text(c, "No suena nada", x0, y + big * 1.3f, big, v.textSub, 500)
            return
        }
        y += big * 1.25f
        text(c, fit(BoxData.title(), maxW, big, 600), x0, y, big, v.textMain, 600)
        y += big * 1.05f
        text(c, fit(BoxData.artist(), maxW, big * 0.7f, 400), x0, y, big * 0.7f, v.textSub)
        val dur = BoxData.duration()
        val barY = cy - btnR - small * 2.6f
        if (dur > 0L && barY > y + small * 1.2f) {
            val pos = BoxData.position().coerceAtMost(dur)
            bar(c, x0, barY, r.right - p, dp(3f), pos.toFloat() / dur, v.textMain)
            fill.color = v.textMain
            c.drawCircle(x0 + maxW * pos / dur, barY + dp(1.5f), dp(5f), fill)
            text(c, mmss(pos), x0, barY + small * 1.6f, small, v.textDim)
            text(c, mmss(dur), r.right - p, barY + small * 1.6f, small, v.textDim, 400, 2)
        }
    }

    private fun ago(t: Long): String {
        val m = (v.now - t) / 60_000L
        return when {
            m < 1 -> "ahora"
            m < 60 -> "$m min"
            else -> {
                mcal.timeInMillis = t
                two(mcal.get(Calendar.HOUR_OF_DAY)) + ":" + two(mcal.get(Calendar.MINUTE))
            }
        }
    }

    private fun notis(c: Canvas, r: RectF, k: Box.Kind) {
        if (!v.notiOk) {
            needs(c, r, k, "NOTIFICACIONES", "Toca para permitir el acceso a las notificaciones", A_PERM_NOTI)
            return
        }
        val list = BoxData.notis
        val top = title(c, r, "NOTIFICACIONES", k.color, if (list.isEmpty()) null else NUMS[list.size.coerceAtMost(99)])
        val p = v.pad
        if (list.isEmpty()) {
            text(c, "Todo al día", r.centerX(), (top + r.bottom) / 2f, dp(14f) * v.ts, v.textSub, 400, 1)
            return
        }
        val sz = dp(12.5f) * v.ts
        val rowH = sz * 3.3f
        var y = top + p * 0.3f
        var i = 0
        while (i < list.size && y + rowH <= r.bottom - p * 0.3f) {
            val n = list[i]
            r1.set(r.left + p * 0.5f, y, r.right - p * 0.5f, y + rowH - sz * 0.3f)
            fill.color = 0x0AFFFFFF
            c.drawRoundRect(r1, sz * 0.6f, sz * 0.6f, fill)
            val ic = sz * 1.7f
            val e = AppRepo.firstOfPackage(n.pkg)
            val b = e?.icon
            r2.set(r1.left + p * 0.5f, r1.centerY() - ic / 2f, r1.left + p * 0.5f + ic, r1.centerY() + ic / 2f)
            if (b != null) c.drawBitmap(b, null, r2, bmp) else {
                fill.color = k.color
                c.drawCircle(r2.centerX(), r2.centerY(), ic * 0.4f, fill)
            }
            val tx = r2.right + p * 0.6f
            val when_ = ago(n.time)
            val ww = measure(when_, sz * 0.85f, 400)
            text(c, when_, r1.right - p * 0.5f, r1.top + sz * 1.3f, sz * 0.85f, v.textDim, 400, 2)
            text(c, fit(n.title.ifEmpty { e?.label ?: "" }, r1.right - p - ww - tx, sz, 600), tx, r1.top + sz * 1.3f, sz, v.textMain, 600)
            text(c, fit(n.text, r1.right - p * 0.5f - tx, sz * 0.92f, 400), tx, r1.top + sz * 2.55f, sz * 0.92f, v.textSub)
            v.hit(r1, A_NOTI, i)
            y += rowH
            i++
        }
    }

    // ================================================================ Agenda
    private fun hm(t: Long): String {
        mcal.timeInMillis = t
        return if (v.is24) two(mcal.get(Calendar.HOUR_OF_DAY)) + ":" + two(mcal.get(Calendar.MINUTE))
        else (mcal.get(Calendar.HOUR).let { if (it == 0) 12 else it }).toString() + ":" + two(mcal.get(Calendar.MINUTE)) +
            (if (mcal.get(Calendar.AM_PM) == Calendar.AM) " a. m." else " p. m.")
    }

    /** días desde hoy hasta [t] (0 = hoy, 1 = mañana...) */
    private fun dayDiff(t: Long): Int = (dayIndex(t, TimeZone.getDefault()) - dayIndex(v.now, TimeZone.getDefault())).toInt()

    /** número de día (desde 1970) en esa zona horaria: sirve para comparar fechas aunque cambie el año */
    private fun dayIndex(t: Long, tz: TimeZone): Long = Math.floorDiv(t + tz.getOffset(t), 86_400_000L)

    private fun dayLabel(t: Long): String {
        val d = dayDiff(t)
        if (d <= 0) return "HOY"
        if (d == 1) return "MAÑANA"
        mcal.timeInMillis = t
        return DOW_SHORT[dow(mcal)].uppercase() + " " + mcal.get(Calendar.DAY_OF_MONTH) + " " + MONTHS[mcal.get(Calendar.MONTH)].substring(0, 3).uppercase()
    }

    private fun agenda(c: Canvas, r: RectF, k: Box.Kind) {
        if (!v.calOk) {
            needs(c, r, k, "AGENDA", "Toca para permitir el calendario y ver tus eventos", A_PERM_CAL)
            return
        }
        val top = title(c, r, "AGENDA", k.color)
        val list = BoxData.events
        val p = v.pad
        if (list.isEmpty()) {
            text(c, "Nada en los próximos 7 días", r.centerX(), (top + r.bottom) / 2f, dp(13f) * v.ts, v.textSub, 400, 1)
            v.hit(r, A_CALENDAR)
            return
        }
        val sz = dp(12.5f) * v.ts
        val rowH = sz * 2.05f
        var y = top + sz * 0.3f
        var lastDay = -100
        for ((i, e) in list.withIndex()) {
            val d = if (e.begin < v.now) 0 else dayDiff(e.begin)
            if (d != lastDay) {
                if (y + sz * 1.6f + rowH > r.bottom - p * 0.3f) break
                y += sz * 1.3f
                text(c, if (d == 0) "HOY" else dayLabel(e.begin), r.left + p, y, sz * 0.8f, v.textDim, 700, 0, 0.08f)
                y += sz * 0.4f
                lastDay = d
            }
            if (y + rowH > r.bottom - p * 0.3f) break
            val now = !e.allDay && e.begin <= v.now && e.end > v.now
            r1.set(r.left + p * 0.5f, y, r.right - p * 0.5f, y + rowH - sz * 0.15f)
            if (now) {
                fill.color = (v.accent and 0x00FFFFFF) or 0x26000000
                c.drawRoundRect(r1, sz * 0.5f, sz * 0.5f, fill)
            }
            val by = r1.centerY() + sz * 0.36f
            fill.color = if (e.color != 0) e.color or 0xFF000000.toInt() else k.color
            c.drawCircle(r.left + p + sz * 0.3f, r1.centerY(), sz * 0.28f, fill)
            val tx = r.left + p + sz * 1.1f
            val time = if (e.allDay) "Todo el día" else hm(e.begin)
            val tw = text(c, time, tx, by, sz, v.textSub, 500)
            val tail = if (now) "hasta " + hm(e.end) else ""
            val tailW = if (tail.isNotEmpty()) text(c, tail, r1.right - p * 0.5f, by, sz * 0.9f, v.accent, 600, 2) + sz else 0f
            val x2 = tx + max(tw, measure("00:00", sz, 500)) + sz * 0.8f
            text(c, fit(e.title, r1.right - p * 0.5f - tailW - x2, sz, 500), x2, by, sz, v.textMain, 500)
            v.hit(r1, A_EVENT, i)
            y += rowH
        }
    }

    private fun nextup(c: Canvas, r: RectF, k: Box.Kind) {
        if (!v.calOk) {
            needs(c, r, k, "PRÓXIMO", "Toca para permitir el calendario", A_PERM_CAL)
            return
        }
        val top = title(c, r, "PRÓXIMO", k.color)
        val p = v.pad
        var ev: BoxData.Ev? = null
        var idx = -1
        for ((i, e) in BoxData.events.withIndex()) if (!e.allDay && e.end > v.now) {
            ev = e
            idx = i
            break
        }
        val sz = dp(12.5f) * v.ts
        val maxW = r.width() - p * 2
        if (ev == null) {
            text(c, "Nada más por hoy", r.left + p, top + sz * 2f, sz * 1.4f, v.textMain, 600)
            if (BoxData.alarmAt > 0L) text(c, "Alarma " + dayLabel(BoxData.alarmAt).lowercase() + " a las " + hm(BoxData.alarmAt), r.left + p, top + sz * 3.6f, sz, v.textSub)
            v.hit(r, A_CALENDAR)
            return
        }
        val ongoing = ev.begin <= v.now
        val head = if (ongoing) "AHORA · QUEDAN " + span(ev.end - v.now).uppercase()
        else if (dayDiff(ev.begin) == 0) "EN " + span(ev.begin - v.now).uppercase()
        else dayLabel(ev.begin) + " · " + hm(ev.begin)
        var y = top + sz * 1.4f
        text(c, fit(head, maxW, sz * 0.95f, 700), r.left + p, y, sz * 0.95f, v.accent, 700, 0, 0.06f)
        val big = sz * 1.5f
        val avail = ((r.bottom - p - sz * 3f - y) / (big * 1.2f)).toInt().coerceIn(1, 3)
        y += big * 0.4f
        for (l in wrap(ev.title, maxW, big, 600, avail)) {
            y += big * 1.15f
            text(c, l, r.left + p, y, big, v.textMain, 600)
        }
        y += sz * 1.6f
        val sub = hm(ev.begin) + "–" + hm(ev.end) + if (ev.where.isNotEmpty()) " · " + ev.where else ""
        text(c, fit(sub, maxW, sz, 400), r.left + p, y, sz, v.textSub)
        if (ongoing && y + sz * 1.4f < r.bottom - p * 0.5f) {
            val f = (v.now - ev.begin).toFloat() / (ev.end - ev.begin).coerceAtLeast(1L)
            bar(c, r.left + p, r.bottom - p - sz * 0.4f, r.right - p, sz * 0.4f, f, v.accent)
        }
        v.hit(r, A_EVENT, idx)
    }

    // ================================================================ Día a día
    private fun timer(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "TEMPORIZADOR", k.color)
        val p = v.pad
        val h = r.bottom - p - top
        val active = BoxData.timerActive()
        val done = v.timerDoneAt > 0L && v.now - v.timerDoneAt < 60_000L
        val wide = r.width() > h * 1.35f
        val rad: Float
        val cx: Float
        val cy: Float
        val area = tArea
        if (wide) {
            rad = (h * 0.42f).coerceAtMost(r.width() * 0.19f)
            cx = r.left + p + rad + dp(4f)
            cy = top + h / 2f
            area.set(cx + rad + p, top, r.right - p, r.bottom - p)
        } else {
            rad = min(h * 0.28f, r.width() * 0.3f)
            cx = r.centerX()
            cy = top + rad + p * 0.3f
            area.set(r.left + p, cy + rad + p * 0.6f, r.right - p, r.bottom - p)
        }
        val left = BoxData.timerRemaining()
        val frac = if (active && BoxData.timerDur > 0L) left.toFloat() / BoxData.timerDur else 0f
        ring(c, cx, cy, rad, frac, v.accent, rad * 0.12f)
        val label = when {
            active -> mmss(left)
            done -> "¡Listo!"
            else -> "—"
        }
        val ts = fitSize(label, rad * 1.5f, rad * 0.5f, 300)
        if (done && !active) {
            val pulse = 0.55f + 0.45f * ((v.now / 500L) % 2L).toFloat()
            text(c, label, cx, cy + ts * 0.36f, ts, blend(v.textMain, v.accent, pulse), 500, 1)
        } else text(c, label, cx, cy + ts * 0.36f, ts, v.textMain, 300, 1)
        if (active) {
            val br = min(area.height() * 0.3f, dp(22f) * v.ts)
            val bcx = area.centerX()
            val bcy = area.centerY()
            roundBtn(c, bcx - br * 1.4f, bcy, br, 4, 0, A_TIMER_RESET)
            roundBtn(c, bcx + br * 1.4f, bcy, br, if (BoxData.timerRunning()) 2 else 1, 1, A_TIMER_TOGGLE)
        } else {
            // las duraciones rápidas, como en PhoneBox
            val cols = if (area.width() > area.height() * 2.2f) 3 else 2
            val rows = (TIMER_PRESETS.size + cols - 1) / cols
            val gap = dp(6f)
            val pw = (area.width() - gap * (cols - 1)) / cols
            val ph = min((area.height() - gap * (rows - 1)) / rows, dp(34f) * v.ts)
            val oy = area.top + (area.height() - (ph * rows + gap * (rows - 1))) / 2f
            for (i in TIMER_PRESETS.indices) {
                val col = i % cols
                val row = i / cols
                val l = area.left + col * (pw + gap)
                val t = oy + row * (ph + gap)
                pill(c, l, t, l + pw, t + ph, TIMER_LABELS[i], false, A_TIMER_SET, i)
            }
        }
    }

    private fun stopwatch(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "CRONÓMETRO", k.color)
        val p = v.pad
        val e = BoxData.swElapsed()
        val tenths = (e / 100L) % 10L
        val s = e / 1000L
        val label = (if (s >= 3600) (s / 3600).toString() + ":" + two(((s / 60) % 60).toInt()) else (s / 60).toString()) +
            ":" + two((s % 60).toInt()) + "." + tenths
        val h = r.bottom - p - top
        val br = min(h * 0.17f, dp(20f) * v.ts)
        val big = fitSize(label, r.width() - p * 2, min(h * 0.42f, dp(48f) * v.ts), 200)
        val ty = top + (h - br * 2.6f) / 2f + big * 0.4f
        text(c, label, r.centerX(), ty, big, v.textMain, 200, 1)
        val by = r.bottom - p - br
        roundBtn(c, r.centerX() - br * 1.5f, by, br, 4, 0, A_SW_RESET)
        roundBtn(c, r.centerX() + br * 1.5f, by, br, if (BoxData.swRunning()) 2 else 1, 1, A_SW_TOGGLE, 0, GREEN)
    }

    private fun focus(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, if (BoxData.focusBreak) "DESCANSO" else "ENFOQUE", k.color,
            if (BoxData.focusDone > 0) BoxData.focusDone.toString() + " hoy" else null)
        val p = v.pad
        val h = r.bottom - p - top
        val br = min(h * 0.11f, dp(20f) * v.ts)
        val sz = dp(12f) * v.ts
        val rad = min((h - br * 2.8f - sz * 2f) / 2f, r.width() / 2f - p).coerceAtLeast(dp(16f))
        val cx = r.centerX()
        val cy = top + rad + p * 0.2f
        val left = BoxData.focusRemaining()
        val total = BoxData.focusLen()
        val col = if (BoxData.focusBreak) GREEN else k.color
        ring(c, cx, cy, rad, left.toFloat() / total, col, rad * 0.09f)
        val label = mmss(left)
        val ts = fitSize(label, rad * 1.4f, rad * 0.48f, 300)
        text(c, label, cx, cy + ts * 0.2f, ts, v.textMain, 300, 1)
        text(c, if (BoxData.focusBreak) "Descanso" else "Enfoque", cx, cy + ts * 0.2f + sz * 1.5f, sz, col, 600, 1)
        val st = if (BoxData.focusDone == 0) "Ninguna sesión todavía hoy" else if (BoxData.focusDone == 1) "1 sesión hoy" else BoxData.focusDone.toString() + " sesiones hoy"
        text(c, fit(st, r.width() - p * 2, sz * 0.95f, 400), cx, cy + rad + sz * 1.5f, sz * 0.95f, v.textDim, 400, 1)
        val by = r.bottom - p - br
        roundBtn(c, cx - br * 2.6f, by, br * 0.85f, 4, 0, A_FOCUS_RESET)
        roundBtn(c, cx, by, br, if (BoxData.focusRunning()) 2 else 1, 1, A_FOCUS_TOGGLE, 0, col)
        roundBtn(c, cx + br * 2.6f, by, br * 0.85f, 7, 0, A_FOCUS_SKIP)
    }

    private fun counter(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "CONTADOR", k.color)
        val p = v.pad
        val sz = dp(10.5f) * v.ts
        // «Reiniciar» arriba a la derecha
        val rw = measure("Reiniciar", sz, 500) + sz * 1.6f
        pill(c, r.right - p - rw, r.top + p * 0.6f, r.right - p, r.top + p * 0.6f + sz * 2.1f, "Reiniciar", false, A_COUNT_RESET)
        val h = r.bottom - p - top
        val br = min(h * 0.15f, dp(20f) * v.ts)
        val s = BoxData.counter.toString()
        val big = fitSize(s, r.width() - p * 2, min(h * 0.5f, dp(56f) * v.ts), 300)
        text(c, s, r.centerX(), top + (h - br * 2.4f) / 2f + big * 0.4f, big, v.accent, 300, 1)
        val by = r.bottom - p - br
        roundBtn(c, r.centerX() - br * 1.5f, by, br, 6, 0, A_COUNT_DEC)
        roundBtn(c, r.centerX() + br * 1.5f, by, br, 5, 1, A_COUNT_INC)
    }

    private fun water(c: Canvas, r: RectF, k: Box.Kind) {
        val goal = BoxData.WATER_GOAL
        val top = title(c, r, "AGUA", k.color, BoxData.water.toString() + "/" + goal)
        val p = v.pad
        val h = r.bottom - p - top
        val br = min(h * 0.15f, dp(18f) * v.ts)
        val gw = (r.width() - p * 2) / goal
        val gh = min(gw * 1.3f, h - br * 2.6f - dp(30f) * v.ts)
        val big = min(dp(30f) * v.ts, h * 0.3f)
        var y = top + big
        text(c, BoxData.water.toString() + if (BoxData.water == 1) " vaso" else " vasos", r.left + p, y, big, v.textMain, 300)
        y += p * 0.5f
        if (gh > dp(10f)) {
            for (i in 0 until goal) {
                val l = r.left + p + gw * i + gw * 0.18f
                val rr = l + gw * 0.64f
                path.reset()
                path.moveTo(l, y)
                path.lineTo(rr, y)
                path.lineTo(rr - gw * 0.08f, y + gh)
                path.lineTo(l + gw * 0.08f, y + gh)
                path.close()
                if (i < BoxData.water) {
                    fill.color = k.color
                    c.drawPath(path, fill)
                } else {
                    stroke.color = 0x40FFFFFF
                    stroke.strokeWidth = dp(1.2f)
                    c.drawPath(path, stroke)
                }
            }
        }
        val by = r.bottom - p - br
        roundBtn(c, r.right - p - br * 3.6f, by, br, 6, 0, A_WATER_DEC)
        roundBtn(c, r.right - p - br, by, br, 5, 1, A_WATER_INC, 0, k.color)
    }

    private fun checklist(c: Canvas, r: RectF, k: Box.Kind) {
        val list = BoxData.checks
        val done = BoxData.checked.count { it < list.size }
        val top = title(c, r, "LISTA DE HOY", k.color, "$done/" + list.size)
        v.hit(r.left, r.top, r.right, top, A_CHECK_EDIT)
        val p = v.pad
        val sz = dp(13f) * v.ts
        val rowH = sz * 2.3f
        var y = top + p * 0.3f
        for ((i, s) in list.withIndex()) {
            if (y + rowH > r.bottom - p * 0.3f) break
            r1.set(r.left + p * 0.5f, y, r.right - p * 0.5f, y + rowH - sz * 0.3f)
            fill.color = 0x0AFFFFFF
            c.drawRoundRect(r1, sz * 0.5f, sz * 0.5f, fill)
            val on = BoxData.checked.contains(i)
            val bx = r1.left + p * 0.5f
            val cs = sz * 1.15f
            r2.set(bx, r1.centerY() - cs / 2f, bx + cs, r1.centerY() + cs / 2f)
            if (on) {
                fill.color = v.accent
                c.drawRoundRect(r2, cs * 0.25f, cs * 0.25f, fill)
                stroke.color = 0xFFFFFFFF.toInt()
                stroke.strokeWidth = cs * 0.13f
                path.reset()
                path.moveTo(r2.left + cs * 0.25f, r2.centerY())
                path.lineTo(r2.left + cs * 0.43f, r2.top + cs * 0.7f)
                path.lineTo(r2.left + cs * 0.76f, r2.top + cs * 0.3f)
                c.drawPath(path, stroke)
            } else {
                stroke.color = 0x66FFFFFF
                stroke.strokeWidth = dp(1.5f)
                c.drawRoundRect(r2, cs * 0.25f, cs * 0.25f, stroke)
            }
            val tx = r2.right + p * 0.6f
            text(c, fit(s, r1.right - p * 0.5f - tx, sz, 400), tx, r1.centerY() + sz * 0.36f, sz, if (on) v.textDim else v.textMain)
            v.hit(r1, A_CHECK, i)
            y += rowH
        }
        if (y + rowH * 0.8f <= r.bottom - p * 0.3f) {
            text(c, if (list.isEmpty()) "+ Añade tus tareas de hoy" else "+ Añadir o editar", r.left + p, y + sz * 1.2f, sz * 0.95f, v.textDim, 500)
            v.hit(r.left, y, r.right, y + rowH, A_CHECK_EDIT)
        }
    }

    private fun note(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "NOTA", k.color)
        val p = v.pad
        val sz = dp(15f) * v.ts
        val n = BoxData.note
        if (n.isBlank()) {
            text(c, "Toca para escribir una nota", r.left + p, top + sz * 1.6f, sz * 0.9f, v.textDim)
        } else {
            val maxLines = ((r.bottom - p - top) / (sz * 1.35f)).toInt().coerceAtLeast(1)
            var y = top + sz * 1.3f
            // respeta los saltos de línea de la nota
            var used = 0
            for (para in v.noteParas) {
                if (used >= maxLines) break
                val ls = if (para.isEmpty()) listOf("") else wrap(para, r.width() - p * 2, sz, 400, maxLines - used)
                for (l in ls) {
                    text(c, l, r.left + p, y, sz, v.textMain)
                    y += sz * 1.35f
                    used++
                }
            }
        }
        v.hit(r, A_NOTE)
    }

    private fun quote(c: Canvas, r: RectF, k: Box.Kind) {
        val p = v.pad
        val q = v.quote
        val markSz = dp(30f) * v.ts
        text(c, "“", r.left + p, r.top + p + markSz * 0.75f, markSz, k.color, 700)
        val auth = "— " + q.second
        val aSz = dp(11.5f) * v.ts
        val avail = r.bottom - p - aSz * 2f - (r.top + p + markSz * 0.5f)
        var sz: Float
        if (q.first == quoteText && abs(r.width() - quoteW) < 1f && abs(avail - quoteH) < 1f) sz = quoteSz
        else {
            sz = dp(15f) * v.ts
            while (wrap(q.first, r.width() - p * 2, sz, 400, 8, true).size * sz * 1.35f > avail && sz > dp(10f)) sz *= 0.9f
            quoteText = q.first
            quoteW = r.width()
            quoteH = avail
            quoteSz = sz
        }
        var ls = wrap(q.first, r.width() - p * 2, sz, 400, 8, true)
        val maxL = (avail / (sz * 1.35f)).toInt().coerceAtLeast(1)
        if (ls.size > maxL) ls = wrap(q.first, r.width() - p * 2, sz, 400, maxL, true)
        val blockH = ls.size * sz * 1.35f + aSz * 1.8f
        var y = r.top + p + markSz * 0.5f + (avail - blockH + aSz * 2f) / 2f + sz
        for (l in ls) {
            text(c, l, r.left + p, y, sz, v.textMain, 400, 0, 0f, true)
            y += sz * 1.35f
        }
        text(c, fit(auth, r.width() - p * 2, aSz, 400), r.left + p, y + aSz * 0.4f, aSz, v.textSub)
        v.hit(r, A_QUOTE)
    }

    private fun breathe(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "RESPIRAR", k.color)
        val p = v.pad
        val sz = dp(13f) * v.ts
        val h = r.bottom - p - top - sz * 1.8f
        val maxR = min(h, r.width() - p * 2) / 2f
        val cx = r.centerX()
        val cy = top + h / 2f + p * 0.2f
        val st = v.breatheStart
        val label: String
        val f: Float
        if (st > 0L) {
            val t = ((v.frameNow - st) % 8000L).toFloat()
            if (t < 4000f) {
                f = smooth(0f, 1f, t / 4000f)
                label = "Inhala"
            } else {
                f = 1f - smooth(0f, 1f, (t - 4000f) / 4000f)
                label = "Exhala"
            }
        } else {
            f = 0.35f
            label = "Toca para empezar"
        }
        val rad = maxR * (0.45f + 0.55f * f)
        fill.color = (k.color and 0x00FFFFFF) or 0x22000000
        c.drawCircle(cx, cy, maxR, fill)
        fill.color = (k.color and 0x00FFFFFF) or (((0.35f + 0.4f * f) * 255f).toInt() shl 24)
        c.drawCircle(cx, cy, rad, fill)
        text(c, fit(label, r.width() - p * 2, sz, 500), cx, r.bottom - p, sz, v.textMain, 500, 1)
        v.hit(r, A_BREATHE)
    }

    // ================================================================ Atajos
    private fun apps(c: Canvas, r: RectF) {
        val p = v.pad
        val keys = BoxData.appKeys
        val n = keys.size + 2
        val gap = dp(8f) * v.ts
        val w = r.width() - p * 2
        val h = r.height() - p * 2
        var best = 0f
        var bestRows = 1
        for (rows in 1..6) {
            val cols = (n + rows - 1) / rows
            val side = min((w - gap * (cols - 1)) / cols, (h - gap * (rows - 1)) / rows)
            if (side > best) {
                best = side
                bestRows = rows
            }
        }
        val rows = bestRows
        val cols = (n + rows - 1) / rows
        val side = best
        val ox = r.left + p + (w - (side * cols + gap * (cols - 1))) / 2f
        val oy = r.top + p + (h - (side * rows + gap * (rows - 1))) / 2f
        val labels = side > dp(68f)
        val lsz = (side * 0.13f).coerceAtMost(dp(12f) * v.ts)
        for (i in 0 until n) {
            val col = i % cols
            val row = i / cols
            val l = ox + col * (side + gap)
            val t = oy + row * (side + gap)
            r1.set(l, t, l + side, t + side)
            if (i == keys.size) {
                // todas las apps (el menú de apps de Nioro)
                fill.color = 0x12FFFFFF
                c.drawRoundRect(r1, side * 0.2f, side * 0.2f, fill)
                fill.color = v.textMain
                val g = side * 0.1f
                val icy = if (labels) r1.top + side * 0.42f else r1.centerY()
                for (gy in -1..1) for (gx in -1..1) c.drawCircle(r1.centerX() + gx * g * 1.6f, icy + gy * g * 1.6f, g * 0.45f, fill)
                if (labels) text(c, fit("Todas", side - lsz, lsz, 500), r1.centerX(), r1.bottom - side * 0.12f, lsz, v.textSub, 500, 1)
                v.hit(r1, A_ALL_APPS)
                continue
            }
            if (i == keys.size + 1) {
                // la tecla «+» para elegir las apps
                stroke.color = 0x40FFFFFF
                stroke.strokeWidth = dp(1.5f)
                c.drawRoundRect(r1, side * 0.2f, side * 0.2f, stroke)
                glyph(c, 5, r1.centerX(), r1.centerY(), side * 0.35f, v.textSub)
                v.hit(r1, A_APPS_EDIT)
                continue
            }
            fill.color = 0x12FFFFFF
            c.drawRoundRect(r1, side * 0.2f, side * 0.2f, fill)
            val e = AppRepo.get(keys[i])
            val isz = side * if (labels) 0.5f else 0.62f
            val icy = if (labels) r1.top + side * 0.42f else r1.centerY()
            r2.set(r1.centerX() - isz / 2f, icy - isz / 2f, r1.centerX() + isz / 2f, icy + isz / 2f)
            val b = e?.icon
            if (b != null) c.drawBitmap(b, null, r2, bmp) else {
                fill.color = 0x33FFFFFF
                c.drawCircle(r2.centerX(), r2.centerY(), isz * 0.4f, fill)
            }
            if (labels && e != null) text(c, fit(e.label, side - lsz, lsz, 500), r1.centerX(), r1.bottom - side * 0.12f, lsz, v.textSub, 500, 1)
            v.hit(r1, A_APP, i)
        }
    }

    // ================================================================ Segunda tanda: fotos, personas, herramientas e internet
    private val srcR = Rect()
    private val shadeM = Matrix()
    private var shade: LinearGradient? = null
    private val fxFmt = java.text.NumberFormat.getNumberInstance(java.util.Locale("es", "ES"))

    /** "hace 5 min", "hace 3 h", "hace 2 días" */
    private fun agoLong(t: Long): String {
        val m = (v.now - t) / 60_000L
        return when {
            t <= 0L -> ""
            m < 1 -> "ahora"
            m < 60 -> "hace $m min"
            m < 24 * 60 -> "hace " + (m / 60) + " h"
            else -> "hace " + (m / (24 * 60)) + if (m / (24 * 60) == 1L) " día" else " días"
        }
    }

    /** recorte centrado: la parte de [b] que llena [dst] sin deformarse */
    private fun centerCrop(b: Bitmap, dst: RectF) {
        val bw = b.width.toFloat()
        val bh = b.height.toFloat()
        val s = max(dst.width() / bw, dst.height() / bh)
        val w = dst.width() / s
        val h = dst.height() / s
        val l = ((bw - w) / 2f).toInt()
        val t = ((bh - h) / 2f).toInt()
        srcR.set(l, t, l + w.toInt(), t + h.toInt())
    }

    private fun photos(c: Canvas, r: RectF, k: Box.Kind) {
        if (!v.photosOk) {
            needs(c, r, k, "FOTOS", "Toca para permitir tus fotos y ver recuerdos de un día como hoy", A_PERM_PHOTOS)
            return
        }
        val b = BoxData.photoBmp
        val p = BoxData.currentPhoto()
        if (b == null || p == null || BoxData.photoBmpId != p.id) {
            needs(c, r, k, "FOTOS", if (BoxData.photoState == 3) "No hay fotos en el móvil" else "Cargando fotos…", A_NONE)
            return
        }
        val rad = max(v.radius, dp(8f))
        c.save()
        path.reset()
        path.addRoundRect(r, rad, rad, Path.Direction.CW)
        c.clipPath(path)
        centerCrop(b, r)
        c.drawBitmap(b, srcR, r, bmp)
        // sombra abajo para que se lea la fecha
        val sh = shade ?: LinearGradient(0f, 0f, 0f, 1f, 0x00000000, 0xB0000000.toInt(), Shader.TileMode.CLAMP).also { shade = it }
        val hh = r.height() * 0.42f
        shadeM.setScale(1f, hh)
        shadeM.postTranslate(0f, r.bottom - hh)
        sh.setLocalMatrix(shadeM)
        fill.shader = sh
        c.drawRect(r.left, r.bottom - hh, r.right, r.bottom, fill)
        fill.shader = null
        mcal.timeInMillis = p.taken
        val y = mcal.get(Calendar.YEAR)
        val date = mcal.get(Calendar.DAY_OF_MONTH).toString() + " de " + MONTHS[mcal.get(Calendar.MONTH)] + " de " + y
        val sz = dp(12.5f) * v.ts
        val pp = v.pad
        if (BoxData.photoMemories) {
            val yrs = v.cal.get(Calendar.YEAR) - y
            text(c, if (yrs == 1) "Hace 1 año" else "Hace $yrs años", r.left + pp, r.bottom - pp - sz * 1.35f, sz * 1.3f, 0xFFFFFFFF.toInt(), 700)
            text(c, fit(date, r.width() - pp * 2, sz, 400), r.left + pp, r.bottom - pp, sz, 0xD9FFFFFF.toInt())
        } else {
            text(c, fit(date, r.width() - pp * 2, sz, 500), r.left + pp, r.bottom - pp, sz, 0xE6FFFFFF.toInt(), 500)
        }
        c.restore()
        v.hit(r, A_PHOTO)
    }

    private fun contacts(c: Canvas, r: RectF, k: Box.Kind) {
        if (!v.contactsOk) {
            needs(c, r, k, "FAVORITOS", "Toca para permitir los contactos y llamar a tus favoritos con un toque", A_PERM_CONTACTS)
            return
        }
        val list = BoxData.contacts
        val top = title(c, r, "FAVORITOS", k.color)
        val p = v.pad
        if (list.isEmpty()) {
            val msg = if (BoxData.contactsLoaded) "Marca contactos con la estrella ★ en tu app de Contactos" else "Cargando…"
            val sz = dp(12.5f) * v.ts
            var yy = (top + r.bottom) / 2f
            for (l in wrap(msg, r.width() - p * 2, sz, 400, 3)) {
                text(c, l, r.centerX(), yy, sz, v.textSub, 400, 1)
                yy += sz * 1.35f
            }
            return
        }
        val n = list.size
        val w = r.width() - p * 2
        val h = r.bottom - p * 0.5f - top
        val lsz = dp(11f) * v.ts
        var best = 0f
        var bestRows = 1
        for (rows in 1..4) {
            val cols = (n + rows - 1) / rows
            val d = min(w / cols * 0.78f, h / rows - lsz * 1.8f)
            if (d > best) {
                best = d
                bestRows = rows
            }
        }
        val rows = bestRows
        val cols = (n + rows - 1) / rows
        val cw = w / cols
        val chh = h / rows
        val d = best.coerceAtLeast(dp(20f))
        for ((i, ct) in list.withIndex()) {
            val col = i % cols
            val row = i / cols
            val cx = r.left + p + cw * (col + 0.5f)
            val cy = top + chh * row + (chh - lsz * 1.6f) / 2f
            val rad = d / 2f
            val ph = ct.photo
            if (ph != null) {
                c.save()
                path.reset()
                path.addCircle(cx, cy, rad, Path.Direction.CW)
                c.clipPath(path)
                r2.set(cx - rad, cy - rad, cx + rad, cy + rad)
                centerCrop(ph, r2)
                c.drawBitmap(ph, srcR, r2, bmp)
                c.restore()
            } else {
                fill.color = blend(k.color, 0xFF1A1524.toInt(), 0.55f - (i % 3) * 0.12f)
                c.drawCircle(cx, cy, rad, fill)
                val ini = ct.name.trim().take(1).uppercase()
                text(c, ini, cx, cy + rad * 0.32f, rad * 0.9f, 0xFFFFFFFF.toInt(), 500, 1)
            }
            text(c, fit(ct.name.substringBefore(' '), cw - lsz * 0.4f, lsz, 500), cx, cy + rad + lsz * 1.35f, lsz, v.textSub, 500, 1)
            v.hit(cx - cw / 2f, cy - rad, cx + cw / 2f, cy + rad + lsz * 1.6f, A_CONTACT, i)
        }
    }

    private fun search(c: Canvas, r: RectF) {
        val p = v.pad * 0.7f
        val h = min(r.height() - p * 2f, dp(50f) * v.ts).coerceAtLeast(dp(30f))
        r1.set(r.left + p, r.centerY() - h / 2f, r.right - p, r.centerY() + h / 2f)
        fill.color = 0x24FFFFFF
        c.drawRoundRect(r1, h / 2f, h / 2f, fill)
        val gs = h * 0.36f
        val gx = r1.left + h * 0.55f
        stroke.color = v.textMain
        stroke.strokeWidth = gs * 0.16f
        c.drawCircle(gx - gs * 0.08f, r1.centerY() - gs * 0.08f, gs * 0.36f, stroke)
        c.drawLine(gx + gs * 0.18f, r1.centerY() + gs * 0.18f, gx + gs * 0.42f, r1.centerY() + gs * 0.42f, stroke)
        val sz = min(h * 0.36f, dp(15f) * v.ts)
        val mx = r1.right - h * 0.55f
        text(c, fit("Buscar en Google", mx - gx - h * 0.9f, sz, 400), gx + h * 0.45f, r1.centerY() + sz * 0.36f, sz, v.textSub)
        // micrófono
        val ms = h * 0.34f
        stroke.color = v.accent
        stroke.strokeWidth = ms * 0.14f
        r2.set(mx - ms * 0.2f, r1.centerY() - ms * 0.5f, mx + ms * 0.2f, r1.centerY() + ms * 0.1f)
        fill.color = v.accent
        c.drawRoundRect(r2, ms * 0.2f, ms * 0.2f, fill)
        r2.set(mx - ms * 0.38f, r1.centerY() - ms * 0.3f, mx + ms * 0.38f, r1.centerY() + ms * 0.28f)
        c.drawArc(r2, 0f, 180f, false, stroke)
        c.drawLine(mx, r1.centerY() + ms * 0.28f, mx, r1.centerY() + ms * 0.5f, stroke)
        v.hit(r, A_SEARCH)
        v.hit(mx - h * 0.6f, r1.top, r1.right, r1.bottom, A_VOICE)
    }

    private val TOGGLE_NAMES = arrayOf("Linterna", "Wi-Fi", "Internet", "Bluetooth", "Sonido", "Volumen")

    /** iconos de los interruptores: 0 linterna, 1 wifi, 2 internet, 3 bluetooth, 4 sonido/vibrar, 5 volumen */
    private fun ticon(c: Canvas, kind: Int, cx: Float, cy: Float, s: Float, color: Int, alt: Boolean) {
        stroke.color = color
        fill.color = color
        stroke.strokeWidth = s * 0.09f
        path.reset()
        when (kind) {
            0 -> {
                r1.set(cx - s * 0.11f, cy - s * 0.02f, cx + s * 0.11f, cy + s * 0.42f)
                c.drawRoundRect(r1, s * 0.04f, s * 0.04f, stroke)
                path.moveTo(cx - s * 0.22f, cy - s * 0.3f)
                path.lineTo(cx + s * 0.22f, cy - s * 0.3f)
                path.lineTo(cx + s * 0.11f, cy - s * 0.02f)
                path.lineTo(cx - s * 0.11f, cy - s * 0.02f)
                path.close()
                if (alt) c.drawPath(path, fill) else c.drawPath(path, stroke)
                if (alt) for (i in -1..1) c.drawLine(cx + i * s * 0.16f, cy - s * 0.4f, cx + i * s * 0.24f, cy - s * 0.5f, stroke)
            }
            1 -> {
                val by = cy + s * 0.3f
                for (i in 1..3) {
                    val rr = s * 0.17f * i
                    r1.set(cx - rr, by - rr, cx + rr, by + rr)
                    c.drawArc(r1, 225f, 90f, false, stroke)
                }
                c.drawCircle(cx, by - s * 0.02f, s * 0.05f, fill)
            }
            2 -> for (i in 0 until 4) {
                val x = cx - s * 0.27f + i * s * 0.18f
                val hh = s * (0.15f + i * 0.13f)
                r1.set(x - s * 0.055f, cy + s * 0.3f - hh, x + s * 0.055f, cy + s * 0.3f)
                c.drawRoundRect(r1, s * 0.03f, s * 0.03f, fill)
            }
            3 -> {
                path.moveTo(cx - s * 0.2f, cy - s * 0.18f)
                path.lineTo(cx + s * 0.2f, cy + s * 0.18f)
                path.lineTo(cx, cy + s * 0.38f)
                path.lineTo(cx, cy - s * 0.38f)
                path.lineTo(cx + s * 0.2f, cy - s * 0.18f)
                path.lineTo(cx - s * 0.2f, cy + s * 0.18f)
                c.drawPath(path, stroke)
            }
            4 -> if (!alt) {
                r1.set(cx - s * 0.24f, cy - s * 0.32f, cx + s * 0.24f, cy + s * 0.16f)
                c.drawArc(r1, 180f, 180f, false, stroke)
                c.drawLine(cx - s * 0.24f, cy - s * 0.08f, cx - s * 0.3f, cy + s * 0.2f, stroke)
                c.drawLine(cx + s * 0.24f, cy - s * 0.08f, cx + s * 0.3f, cy + s * 0.2f, stroke)
                c.drawLine(cx - s * 0.32f, cy + s * 0.2f, cx + s * 0.32f, cy + s * 0.2f, stroke)
                c.drawCircle(cx, cy + s * 0.3f, s * 0.06f, fill)
            } else {
                r1.set(cx - s * 0.14f, cy - s * 0.3f, cx + s * 0.14f, cy + s * 0.3f)
                c.drawRoundRect(r1, s * 0.05f, s * 0.05f, stroke)
                c.drawLine(cx - s * 0.28f, cy - s * 0.14f, cx - s * 0.28f, cy + s * 0.14f, stroke)
                c.drawLine(cx + s * 0.28f, cy - s * 0.14f, cx + s * 0.28f, cy + s * 0.14f, stroke)
            }
            else -> {
                path.moveTo(cx - s * 0.3f, cy - s * 0.1f)
                path.lineTo(cx - s * 0.16f, cy - s * 0.1f)
                path.lineTo(cx + s * 0.02f, cy - s * 0.28f)
                path.lineTo(cx + s * 0.02f, cy + s * 0.28f)
                path.lineTo(cx - s * 0.16f, cy + s * 0.1f)
                path.lineTo(cx - s * 0.3f, cy + s * 0.1f)
                path.close()
                c.drawPath(path, fill)
                r1.set(cx - s * 0.06f, cy - s * 0.2f, cx + s * 0.22f, cy + s * 0.2f)
                c.drawArc(r1, -50f, 100f, false, stroke)
                r1.set(cx - s * 0.12f, cy - s * 0.34f, cx + s * 0.36f, cy + s * 0.34f)
                c.drawArc(r1, -50f, 100f, false, stroke)
            }
        }
    }

    private fun toggles(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "INTERRUPTORES", k.color)
        val p = v.pad
        val n = TOGGLE_NAMES.size
        val w = r.width() - p * 2
        val h = r.bottom - p * 0.5f - top
        val cols = if (w > h * 2.2f) 6 else 3
        val rows = (n + cols - 1) / cols
        val cw = w / cols
        val chh = h / rows
        val lsz = dp(10.5f) * v.ts
        val labels = chh > lsz * 4.2f
        val rad = min(cw * 0.36f, (chh - (if (labels) lsz * 1.8f else 0f)) * 0.42f).coerceAtLeast(dp(12f))
        for (i in 0 until n) {
            val col = i % cols
            val row = i / cols
            val cx = r.left + p + cw * (col + 0.5f)
            val cy = top + chh * row + (chh - (if (labels) lsz * 1.6f else 0f)) / 2f
            val on = when (i) {
                0 -> BoxData.torchOn
                1 -> v.wifiOn
                4 -> !v.ringerNormal
                else -> false
            }
            fill.color = if (on) v.accent else 0x1CFFFFFF
            c.drawCircle(cx, cy, rad, fill)
            ticon(c, i, cx, cy, rad * 1.2f, if (on) 0xFFFFFFFF.toInt() else v.textMain, if (i == 0) on else i == 4 && on)
            if (labels) {
                val name = if (i == 4 && on) "Vibrar" else TOGGLE_NAMES[i]
                text(c, fit(name, cw - lsz * 0.3f, lsz, 500), cx, cy + rad + lsz * 1.4f, lsz, v.textSub, 500, 1)
            }
            v.hit(cx - cw / 2f, cy - rad * 1.2f, cx + cw / 2f, cy + rad + lsz * 1.6f, A_TOGGLE, i)
        }
    }

    private fun screentime(c: Canvas, r: RectF, k: Box.Kind) {
        if (!v.usageOk) {
            needs(c, r, k, "TIEMPO DE PANTALLA", "Toca para permitir el acceso a los datos de uso y ver cuánto usas el móvil hoy", A_PERM_USAGE)
            return
        }
        val top = title(c, r, "TIEMPO DE PANTALLA", k.color, "hoy")
        v.hit(r, A_USAGE_REFRESH)
        val p = v.pad
        if (!BoxData.usageLoaded) {
            text(c, "Calculando…", r.centerX(), (top + r.bottom) / 2f, dp(13f) * v.ts, v.textSub, 400, 1)
            return
        }
        val big = min(dp(30f) * v.ts, (r.bottom - top) * 0.3f)
        var y = top + big * 1.05f
        text(c, fit(span(BoxData.usageTotal), r.width() - p * 2, big, 300), r.left + p, y, big, v.textMain, 300)
        val list = BoxData.usageTop
        val sz = dp(11.5f) * v.ts
        val rowH = sz * 2.3f
        y += sz * 0.9f
        val mx = list.firstOrNull()?.ms ?: 1L
        for (u in list) {
            if (y + rowH > r.bottom - p * 0.3f) break
            val e = AppRepo.firstOfPackage(u.pkg)
            val ic = sz * 1.5f
            r2.set(r.left + p, y + (rowH - ic) / 2f, r.left + p + ic, y + (rowH + ic) / 2f)
            val b = e?.icon
            if (b != null) c.drawBitmap(b, null, r2, bmp) else {
                fill.color = k.color
                c.drawCircle(r2.centerX(), r2.centerY(), ic * 0.4f, fill)
            }
            val tx = r2.right + p * 0.5f
            val tm = span(u.ms)
            val tw = measure(tm, sz, 500)
            text(c, tm, r.right - p, y + rowH * 0.45f, sz, v.textSub, 500, 2)
            text(c, fit(e?.label ?: u.pkg.substringAfterLast('.'), r.right - p - tw - sz - tx, sz, 500), tx, y + rowH * 0.45f, sz, v.textMain, 500)
            bar(c, tx, y + rowH * 0.62f, r.right - p, sz * 0.32f, u.ms.toFloat() / mx, k.color)
            y += rowH
        }
    }

    private fun countdown(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "CUENTA ATRÁS", k.color)
        val p = v.pad
        val target = BoxData.cdTarget(v.now)
        val d = dayIndex(target, TimeZone.getDefault()) - dayIndex(v.now, TimeZone.getDefault())
        val h = r.bottom - p - top
        val name = BoxData.cdName
        val sz = dp(13f) * v.ts
        val big = min(h * 0.46f, dp(54f) * v.ts)
        val cy = top + (h - sz * 2.6f) / 2f + big * 0.36f
        when {
            d > 0 -> {
                val num = d.toString()
                val bs = fitSize(num, r.width() * 0.6f, big, 300)
                val w = text(c, num, r.left + p, cy, bs, k.color, 300)
                text(c, if (d == 1L) "día" else "días", r.left + p + w + sz * 0.4f, cy, sz * 1.2f, v.textSub, 500)
                text(c, fit("para $name", r.width() - p * 2, sz, 600), r.left + p, cy + sz * 1.7f, sz, v.textMain, 600)
            }
            d == 0L -> {
                text(c, "¡Hoy!", r.left + p, cy, fitSize("¡Hoy!", r.width() - p * 2, big, 500), k.color, 500)
                text(c, fit(name, r.width() - p * 2, sz, 600), r.left + p, cy + sz * 1.7f, sz, v.textMain, 600)
            }
            else -> {
                text(c, fit("Hace " + (-d) + if (d == -1L) " día" else " días", r.width() - p * 2, sz * 1.6f, 400), r.left + p, cy, sz * 1.6f, v.textSub, 400)
                text(c, fit(name, r.width() - p * 2, sz, 600), r.left + p, cy + sz * 1.7f, sz, v.textMain, 600)
            }
        }
        mcal.timeInMillis = target
        val ds = DOW_LONG[dow(mcal)].lowercase() + " " + mcal.get(Calendar.DAY_OF_MONTH) + " de " + MONTHS[mcal.get(Calendar.MONTH)]
        text(c, fit(ds, r.width() - p * 2, sz * 0.9f, 400), r.left + p, cy + sz * 3f, sz * 0.9f, v.textDim)
        v.hit(r, A_CD_EDIT)
    }

    private fun habits(c: Canvas, r: RectF, k: Box.Kind) {
        val top = title(c, r, "HÁBITOS", k.color, "7 días")
        v.hit(r.left, r.top, r.right, top, A_HABITS_EDIT)
        val p = v.pad
        val sz = dp(12.5f) * v.ts
        val list = BoxData.habits
        if (list.isEmpty()) {
            text(c, "+ Añade tus hábitos", r.left + p, top + sz * 1.6f, sz, v.textDim, 500)
            v.hit(r, A_HABITS_EDIT)
            return
        }
        val rowH = ((r.bottom - p * 0.4f - top) / list.size).coerceAtMost(sz * 3.2f)
        val dot = min(sz * 0.34f, (r.width() * 0.5f) / 7f * 0.34f)
        val gap = dot * 2.7f
        var y = top + p * 0.2f
        for ((i, name) in list.withIndex()) {
            if (y + rowH * 0.8f > r.bottom) break
            val cy = y + rowH / 2f
            r1.set(r.left + p * 0.5f, y + rowH * 0.06f, r.right - p * 0.5f, y + rowH * 0.94f)
            fill.color = 0x0AFFFFFF
            c.drawRoundRect(r1, sz * 0.5f, sz * 0.5f, fill)
            // los últimos 7 días, hoy a la derecha
            val dotsW = gap * 6f + dot * 2f
            val dx0 = r.right - p - dotsW + dot
            for (dd in 0 until 7) {
                mcal.timeInMillis = v.now
                mcal.add(Calendar.DAY_OF_MONTH, dd - 6)
                val done = BoxData.habitDone(i, BoxData.dayKeyOf(mcal))
                val x = dx0 + dd * gap
                if (done) {
                    fill.color = k.color
                    c.drawCircle(x, cy, dot, fill)
                } else {
                    stroke.color = if (dd == 6) v.textSub else 0x40FFFFFF
                    stroke.strokeWidth = dp(1.4f)
                    c.drawCircle(x, cy, dot * 0.85f, stroke)
                }
            }
            val st = BoxData.streak(i)
            val nameW = r.right - p - dotsW - (r.left + p) - sz
            val twoLines = rowH > sz * 2.6f
            text(c, fit(name, nameW, sz, 600), r.left + p, if (twoLines) cy - sz * 0.15f else cy + sz * 0.36f, sz, v.textMain, 600)
            if (twoLines) text(c, fit(if (st > 0) "racha de $st " + (if (st == 1) "día" else "días") else "sin racha", nameW, sz * 0.82f, 500),
                r.left + p, cy + sz * 1.05f, sz * 0.82f, if (st > 0) k.color else v.textDim, 500)
            v.hit(r1, A_HABIT, i)
            y += rowH
        }
    }

    private fun calc(c: Canvas, r: RectF, k: Box.Kind) {
        val p = v.pad * 0.8f
        val dispH = r.height() * 0.24f
        val esz = dp(11f) * v.ts
        text(c, fit(BoxData.calcExpr, r.width() - p * 2, esz, 400), r.right - p, r.top + p + esz, esz, v.textDim, 400, 2)
        val big = fitSize(BoxData.calcText, r.width() - p * 2, min(dispH * 0.6f, dp(40f) * v.ts), 300)
        text(c, BoxData.calcText, r.right - p, r.top + dispH - p * 0.2f, big, v.textMain, 300, 2)
        val keys = BoxData.CALC_KEYS
        val g = dp(5f) * v.ts
        val kw = (r.width() - p * 2 - g * 3) / 4f
        val kh = (r.bottom - p - (r.top + dispH + p * 0.4f) - g * 4) / 5f
        val ksz = min(kh * 0.42f, kw * 0.36f)
        for (i in keys.indices) {
            val col = i % 4
            val row = i / 4
            val l = r.left + p + col * (kw + g)
            val t = r.top + dispH + p * 0.4f + row * (kh + g)
            r1.set(l, t, l + kw, t + kh)
            val op = col == 3 || i < 3
            fill.color = when {
                keys[i] == "=" -> v.accent
                col == 3 -> (k.color and 0x00FFFFFF) or 0x30000000
                i < 3 -> 0x24FFFFFF
                else -> 0x12FFFFFF
            }
            c.drawRoundRect(r1, min(kh, kw) * 0.3f, min(kh, kw) * 0.3f, fill)
            val col2 = if (keys[i] == "=") 0xFFFFFFFF.toInt() else if (col == 3) k.color else v.textMain
            text(c, keys[i], r1.centerX(), r1.centerY() + ksz * 0.36f, ksz, col2, if (op) 500 else 400, 1)
            v.hit(r1, A_CALC, i)
        }
    }

    private fun fxNum(x: Double): String {
        fxFmt.maximumFractionDigits = if (x >= 1000) 0 else if (x >= 10) 2 else 4
        fxFmt.minimumFractionDigits = if (x >= 1000) 0 else 2
        return fxFmt.format(x)
    }

    private fun currency(c: Canvas, r: RectF, k: Box.Kind) {
        val local = BoxData.localCurrency()
        if (BoxData.fxState != 2) {
            needs(c, r, k, "DIVISAS", if (BoxData.fxState == 3) "Sin conexión · toca para reintentar" else "Cargando…", A_FX_REFRESH)
            return
        }
        val top = title(c, r, "DIVISAS", k.color, "en $local")
        v.hit(r, A_FX_EDIT)
        val p = v.pad
        val sz = dp(13f) * v.ts
        val list = BoxData.fxShow
        if (list.isEmpty()) {
            text(c, "Toca para elegir divisas", r.left + p, top + sz * 1.6f, sz, v.textDim)
            return
        }
        val foot = sz * 1.8f
        val rowH = ((r.bottom - p * 0.4f - top - foot) / list.size).coerceAtMost(sz * 2.8f)
        var y = top + rowH * 0.5f
        for (code in list) {
            if (y + rowH * 0.4f > r.bottom - foot) break
            val value = BoxData.fxValue(code, local)
            text(c, "1 $code", r.left + p, y + sz * 0.36f, sz, v.textSub, 500)
            val vs = if (value == null) "—" else fxNum(value)
            val uw = text(c, local, r.right - p, y + sz * 0.36f, sz * 0.8f, v.textDim, 500, 2)
            val bs = fitSize(vs, r.width() * 0.55f, sz * 1.5f, 400)
            text(c, vs, r.right - p - uw - sz * 0.3f, y + sz * 0.45f, bs, v.textMain, 400, 2)
            y += rowH
        }
        text(c, fit("ExchangeRate-API · " + agoLong(BoxData.fxTime), r.width() - p * 2, sz * 0.75f, 400), r.left + p, r.bottom - p * 0.7f, sz * 0.75f, v.textDim)
    }

    private fun news(c: Canvas, r: RectF, k: Box.Kind) {
        if (BoxData.newsState != 2 || BoxData.news.isEmpty()) {
            needs(c, r, k, "NOTICIAS", if (BoxData.newsState == 3) "Sin conexión · toca para reintentar" else "Cargando titulares…", A_NEWS_REFRESH)
            return
        }
        val top = title(c, r, "NOTICIAS", k.color, "Google Noticias")
        val p = v.pad
        val sz = dp(13f) * v.ts
        var y = top + p * 0.2f
        for ((i, n) in BoxData.news.withIndex()) {
            val lines = wrap(n.title, r.width() - p * 2, sz, 600, 2)
            val h = lines.size * sz * 1.3f + sz * 1.5f
            if (y + h > r.bottom - p * 0.3f) break
            var ly = y + sz
            for (l in lines) {
                text(c, l, r.left + p, ly, sz, v.textMain, 600)
                ly += sz * 1.3f
            }
            val meta = n.source + (if (n.time > 0L) " · " + agoLong(n.time) else "")
            text(c, fit(meta, r.width() - p * 2, sz * 0.82f, 400), r.left + p, ly + sz * 0.05f, sz * 0.82f, v.textDim)
            v.hit(r.left, y, r.right, y + h, A_NEWS, i)
            y += h + sz * 0.35f
            if (y < r.bottom - p) {
                stroke.color = 0x12FFFFFF
                stroke.strokeWidth = dp(1f)
                c.drawLine(r.left + p, y - sz * 0.2f, r.right - p, y - sz * 0.2f, stroke)
            }
        }
    }
}
