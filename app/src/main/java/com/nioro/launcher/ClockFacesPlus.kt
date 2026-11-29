package com.nioro.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Diseños de reloj 21 a 40 (los 8-20 están en ClockFaces y los 0-7 en HomeView). Mismo contrato que
 * ClockFaces.draw: dibujan desde [top] (debajo de la barra de estado), dejan en clock/date lo que ocupan
 * (para tocarlos, moverlos y hacer su miniatura) y solo cambian una vez por minuto, con la animación
 * del cambio en ClockInfo.q: en reposo no hay nada que redibujar. Nada se crea al dibujar.
 * Colores y tamaño salen de [f] (los mismos ajustes de texto del reloj).
 */
class ClockFacesPlus(private val f: ClockFaces) {
    companion object {
        const val FIRST = 21
        val NAMES = arrayOf(
            "Editorial", "Progreso", "Radar", "Órbitas", "Binario", "Cuadrícula", "Bloques", "Cortado",
            "Relieve", "Tarjeta", "Romano", "24 horas", "Luna", "Semana", "Mes", "Píxel", "Regla", "Depósito",
            "Pila", "Firma"
        )
        val LAST = FIRST + NAMES.size - 1

        /** zona de reserva (dp por debajo de la barra de estado) para que los iconos no pisen el reloj */
        fun gridTopDp(style: Int): Float = when (style) {
            21 -> 206f; 22 -> 236f; 23, 24 -> 270f; 25 -> 236f; 26 -> 250f; 27 -> 196f; 28 -> 186f
            29 -> 190f; 30 -> 196f; 31 -> 262f; 32 -> 280f; 33 -> 196f; 34 -> 206f; 35 -> 250f
            36 -> 160f; 37 -> 210f; 38 -> 236f; 39 -> 250f; 40 -> 192f
            else -> 200f
        }

        /** altura (dp) del centro aproximado: el reloj crece y se estira desde ahí al editarlo */
        fun pivotDp(style: Int): Float = when (style) {
            21 -> 84f; 22 -> 96f; 23, 24 -> 120f; 25 -> 96f; 26 -> 104f; 27, 28, 29 -> 76f; 30 -> 92f
            31 -> 126f; 32 -> 116f; 33 -> 80f; 34 -> 88f; 35 -> 120f; 36 -> 66f; 37 -> 92f; 38 -> 100f
            39 -> 108f; 40 -> 80f
            else -> 90f
        }

        /** zonas horarias del hemisferio sur: allí la luna creciente se ve iluminada por la izquierda */
        private val SOUTH = arrayOf(
            "America/Santiago", "America/Punta_Arenas", "Chile/", "America/Argentina", "America/Buenos_Aires",
            "America/Montevideo", "America/Sao_Paulo", "America/Asuncion", "America/La_Paz", "America/Lima",
            "America/Bahia", "America/Recife", "America/Fortaleza", "America/Cuiaba", "America/Campo_Grande",
            "Australia/", "Pacific/Auckland", "Pacific/Fiji", "Pacific/Tongatapu", "Africa/Johannesburg",
            "Africa/Maputo", "Africa/Harare", "Africa/Windhoek", "Indian/Mauritius", "Indian/Reunion", "Antarctica/"
        )

        fun south(tzId: String): Boolean {
            for (s in SOUTH) if (tzId.startsWith(s)) return true
            return false
        }

        /** nombre de la fase lunar para [ph] (0 nueva, 0,5 llena) */
        fun moonName(ph: Double): String = when {
            ph < 0.03 || ph > 0.97 -> "Luna nueva"
            ph < 0.22 -> "Luna creciente"
            ph < 0.28 -> "Cuarto creciente"
            ph < 0.47 -> "Gibosa creciente"
            ph < 0.53 -> "Luna llena"
            ph < 0.72 -> "Gibosa menguante"
            ph < 0.78 -> "Cuarto menguante"
            else -> "Luna menguante"
        }

        private val ROMAN = arrayOf("XII", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI")
        private val WEEK = arrayOf("L", "M", "X", "J", "V", "S", "D")
        private val DIGITS = Array(10) { it.toString() }
        private val DAYS = Array(32) { it.toString() }
        private val QUARTERS = arrayOf("0", "6", "12", "18", "24")
        private const val INK = 0xFF101828.toInt()
    }

    private val glass = Glass()
    private fun tf(w: Int): Typeface = Typeface.create(Typeface.DEFAULT, w, false)
    private val tfLight = tf(300)
    private val tfReg = tf(400)
    private val tfMed = tf(500)
    private val tfBold = tf(700)
    private val tfBlack = tf(900)
    private val tfSerif = Typeface.create(Typeface.SERIF, 500, false)
    private val tfSerifIt = Typeface.create(Typeface.SERIF, 500, true)
    private val tfMono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    private val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val p2 = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r1 = RectF()
    private val r2 = RectF()
    private val m = Matrix()
    private val path = Path()
    private val clip = Path()
    private val dash = DashPathEffect(floatArrayOf(dp(2f), dp(7f)), 0f)
    private var sweep: SweepGradient? = null
    private var sweepCol = 0
    private val hands = FloatArray(2)
    private val binNow = IntArray(4)
    private val binPrev = IntArray(4)

    fun draw(c: Canvas, style: Int, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float,
             sd: Boolean, live: Boolean, clock: RectF, date: RectF) {
        when (style) {
            21 -> editorial(c, i, a, x, top, al, width, sd, clock, date)
            22 -> progress(c, i, a, x, top, al, width, sd, clock, date)
            23 -> radar(c, i, a, top, al, width, sd, clock, date)
            24 -> orbits(c, i, a, top, al, width, sd, clock, date)
            25 -> binary(c, i, a, x, top, al, sd, clock, date)
            26 -> minuteGrid(c, i, a, x, top, al, width, sd, clock, date)
            27 -> blocks(c, i, a, x, top, al, sd, clock, date)
            28 -> sliced(c, i, a, x, top, al, width, sd, clock, date)
            29 -> relief(c, i, a, x, top, al, width, sd, clock, date)
            30 -> card(c, i, a, x, top, al, width, clock)
            31 -> roman(c, i, a, top, al, width, sd, clock, date)
            32 -> dial24(c, i, a, top, al, width, sd, clock, date)
            33 -> moon(c, i, a, x, top, al, width, sd, clock, date)
            34 -> week(c, i, a, x, top, al, width, sd, clock, date)
            35 -> month(c, i, a, x, top, al, width, sd, clock)
            36 -> pixel(c, i, a, x, top, al, sd, clock, date)
            37 -> ruler(c, i, a, x, top, al, width, sd, clock, date)
            38 -> tank(c, i, a, top, al, width, sd, live, clock, date)
            39 -> stack(c, i, a, top, al, width, sd, clock, date)
            else -> signature(c, i, a, x, top, al, width, sd, clock, date)
        }
    }

    // ---------------------------------------------------------------- Ayudas
    private fun text(paint: TextPaint, face: Typeface, size: Float, color: Int, al: Paint.Align, shadow: Boolean = true) {
        paint.typeface = face
        paint.textSize = size
        paint.color = color
        paint.textAlign = al
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.letterSpacing = 0f
        if (shadow) paint.setShadowLayer(dp(6f), 0f, dp(1.5f), 0x55000000) else paint.clearShadowLayer()
    }

    private fun al255(a: Float): Int = (255 * clamp01(a)).toInt()

    private fun leftOf(x: Float, w: Float, al: Paint.Align): Float = when (al) {
        Paint.Align.LEFT -> x
        Paint.Align.RIGHT -> x - w
        else -> x - w / 2f
    }

    private fun anchorX(al: Paint.Align, width: Float, half: Float): Float = when (al) {
        Paint.Align.LEFT -> dp(28f) + half
        Paint.Align.RIGHT -> width - dp(28f) - half
        else -> width / 2f
    }

    private fun easeOut(x: Float): Float {
        val t = 1f - clamp01(x)
        return 1f - t * t * t
    }

    /** rebote corto (llega a algo más de 1 y se asienta) */
    private fun pop(q: Float): Float {
        val t = clamp01(q) - 1f
        return 1f + 2.7f * t * t * t + 1.7f * t * t
    }

    /** claridad de un color (0 oscuro … 1 claro): decide si el texto encima va oscuro o blanco */
    private fun lum(col: Int): Float = (0.299f * Color.red(col) + 0.587f * Color.green(col) + 0.114f * Color.blue(col)) / 255f

    /** cambio de minuto: el texto viejo sube y se va, el nuevo entra desde abajo */
    private fun roll(c: Canvas, paint: Paint, now: String, old: String, x: Float, y: Float, alpha: Int, q: Float) {
        if (q >= 0.999f || old.isEmpty() || old == now) {
            paint.alpha = alpha
            c.drawText(now, x, y, paint)
            return
        }
        val d = paint.textSize * 0.28f
        paint.alpha = (alpha * clamp01(1f - q * 1.4f)).toInt()
        c.drawText(old, x, y - d * clamp01(q), paint)
        paint.alpha = (alpha * clamp01(q * 1.3f)).toInt()
        c.drawText(now, x, y + d * (1f - q), paint)
        paint.alpha = alpha
    }

    private fun dateLine(c: Canvas, s: String, x: Float, y: Float, al: Paint.Align, a: Float, date: RectF,
                         size: Float = dp(15f), face: Typeface = tfMed) {
        if (s.isEmpty()) return
        text(small, face, size, f.dateCol, al)
        small.alpha = al255(a)
        c.drawText(s, x, y, small)
        val w = small.measureText(s)
        val l = leftOf(x, w, al)
        date.set(l, y - size * 1.1f, l + w, y + dp(6f))
    }

    /** reduce el texto si no cabe en [maxW] */
    private fun fit(paint: TextPaint, s: String, maxW: Float) {
        val w = paint.measureText(s)
        if (w > maxW && w > 0f) paint.textSize = paint.textSize * maxW / w
    }

    /** fondo de tarjeta: un velo oscuro (se lee sobre cualquier fondo) y el cristal de la fecha encima */
    private fun panel(c: Canvas, r: RectF, rad: Float, a: Float) {
        fill.color = 0xFF0B1124.toInt()
        fill.alpha = (95 * clamp01(a)).toInt()
        c.drawRoundRect(r, rad, rad, fill)
        glass.draw(c, r, rad, a, true, S.SF_DATE)
    }

    /** ángulos (grados desde las 12) de las agujas; durante el cambio de minuto pasan del viejo al nuevo */
    private fun handAngles(i: ClockInfo) {
        var minA = i.m * 6f
        var hourA = ((i.h24 % 12) + i.m / 60f) * 30f
        if (i.q < 0.999f && i.prevM >= 0) {
            var pm = i.prevM * 6f
            if (minA < pm) pm -= 360f
            var ph = ((max(0, i.prevH24) % 12) + i.prevM / 60f) * 30f
            if (hourA < ph) ph -= 360f
            val e = easeOut(i.q)
            minA = lerp(pm, minA, e)
            hourA = lerp(ph, hourA, e)
        }
        hands[0] = hourA
        hands[1] = minA
    }

    private fun hand(c: Canvas, cx: Float, cy: Float, deg: Float, len: Float, w: Float, col: Int, a: Float, tail: Float = 0f) {
        val ang = Math.toRadians(deg.toDouble())
        val s = sin(ang).toFloat()
        val co = cos(ang).toFloat()
        stroke.pathEffect = null
        stroke.strokeWidth = w
        stroke.color = col
        stroke.alpha = al255(a)
        c.drawLine(cx - s * tail, cy + co * tail, cx + s * len, cy - co * len, stroke)
    }

    /** fracción del día (0 a medianoche … 1), pasando suave de la del minuto anterior */
    private fun dayFrac(i: ClockInfo): Float {
        val now = (i.h24 * 60 + i.m) / 1440f
        if (i.q >= 0.999f || i.prevH24 < 0 || i.prevM < 0) return now
        val prev = (i.prevH24 * 60 + i.prevM) / 1440f
        return if (prev > now) now else lerp(prev, now, easeOut(i.q))
    }

    // ---------------------------------------------------------------- 21 · Editorial
    // La hora enorme y negra, los minutos pequeños arriba a la derecha como un exponente y el día en versalitas
    private fun editorial(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        text(p, tfBlack, dp(150f) * k, f.base, Paint.Align.LEFT)
        p.letterSpacing = -0.04f
        text(p2, tfBold, dp(46f) * k, f.tone, Paint.Align.LEFT)
        val gap = dp(8f) * k
        var hw = p.measureText(i.hour)
        var mw = p2.measureText(i.min)
        val maxW = width - dp(56f)
        if (hw + gap + mw > maxW) {
            val s = maxW / (hw + gap + mw)
            p.textSize *= s
            p2.textSize *= s
            hw = p.measureText(i.hour)
            mw = p2.measureText(i.min)
        }
        val total = hw + gap + mw
        val l = leftOf(x, total, al)
        val capH = p.textSize * 0.72f
        val yb = top + dp(24f) + capH
        roll(c, p, i.hour, i.prevHour, l, yb, al255(a), i.q)
        val mx = l + hw + gap
        val ym = yb - capH + p2.textSize * 0.72f
        roll(c, p2, i.min, i.prevMin, mx, ym, al255(a), i.q)
        // una raya de acento bajo los minutos
        fill.color = f.accent
        fill.alpha = al255(a)
        c.drawRect(mx + dp(2f), ym + dp(10f) * k, mx + mw - dp(2f), ym + dp(10f) * k + dp(3f), fill)
        clock.set(l, yb - capH, l + total, yb + dp(6f))
        if (sd) {
            text(small, tfMed, dp(13f), f.dateCol, al)
            small.letterSpacing = 0.32f
            small.alpha = (225 * clamp01(a)).toInt()
            val dy = yb + dp(34f)
            c.drawText(i.wdCaps, x, dy, small)
            val w = small.measureText(i.wdCaps)
            val dl = leftOf(x, w, al)
            date.set(dl, dy - dp(16f), dl + w, dy + dp(6f))
        }
    }

    // ---------------------------------------------------------------- 22 · Progreso
    // La hora y dos barras: cuánto va del día y cuánto de la hora (se llenan con el cambio de minuto)
    private fun progress(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        text(p, tfMed, dp(64f) * k, f.base, al)
        fit(p, i.time, width - dp(56f))
        val ty = top + dp(76f)
        roll(c, p, i.time, i.prevTime, x, ty, al255(a), i.q)
        val bw = min(width - dp(56f), dp(300f) * k)
        val l = leftOf(x, bw, al)
        var hr = i.m / 60f
        if (i.q < 0.999f && i.prevM in 0..i.m) hr = lerp(i.prevM / 60f, hr, easeOut(i.q))
        bar(c, l, bw, top + dp(106f), "Día", i.dayPct, dayFrac(i), f.accent, a)
        bar(c, l, bw, top + dp(146f), "Hora", i.leftMin, hr, f.tone, a)
        clock.set(min(l, leftOf(x, p.measureText(i.time), al)), ty - p.textSize * 0.76f, l + bw, top + dp(162f))
        if (sd) dateLine(c, i.date, x, top + dp(194f), al, a, date)
    }

    private fun bar(c: Canvas, l: Float, w: Float, y: Float, label: String, right: String, frac: Float, col: Int, a: Float) {
        text(small, tfMed, dp(12.5f), f.dateCol, Paint.Align.LEFT, false)
        small.alpha = (190 * clamp01(a)).toInt()
        c.drawText(label, l, y, small)
        small.textAlign = Paint.Align.RIGHT
        c.drawText(right, l + w, y, small)
        val h = dp(8f)
        val by = y + dp(8f)
        r1.set(l, by, l + w, by + h)
        fill.color = f.base
        fill.alpha = (45 * clamp01(a)).toInt()
        c.drawRoundRect(r1, h / 2f, h / 2f, fill)
        r1.set(l, by, l + max(h, w * clamp01(frac)), by + h)
        fill.color = col
        fill.alpha = al255(a)
        c.drawRoundRect(r1, h / 2f, h / 2f, fill)
    }

    // ---------------------------------------------------------------- 23 · Radar
    // Anillos, una estela que barre hasta el minuto y un eco brillante que marca la hora
    private fun radar(c: Canvas, i: ClockInfo, a: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val r = dp(74f) * k
        val cx = anchorX(al, width, r)
        val cy = top + dp(34f) + r
        fill.color = Color.BLACK
        fill.alpha = (40 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, r, fill)
        stroke.pathEffect = null
        stroke.color = f.base
        stroke.strokeWidth = dp(1.2f)
        for (n in 1..3) {
            stroke.alpha = ((if (n == 3) 120 else 50) * clamp01(a)).toInt()
            c.drawCircle(cx, cy, r * n / 3f, stroke)
        }
        stroke.alpha = (35 * clamp01(a)).toInt()
        c.drawLine(cx - r, cy, cx + r, cy, stroke)
        c.drawLine(cx, cy - r, cx, cy + r, stroke)
        handAngles(i)
        val accent = f.accent
        if (sweep == null || sweepCol != accent) {
            val clear = accent and 0x00FFFFFF
            sweep = SweepGradient(0f, 0f, intArrayOf(clear, clear, clear or 0xA0000000.toInt()), floatArrayOf(0f, 0.75f, 1f))
            sweepCol = accent
        }
        // 0° del lienzo = las 3; las 12 = -90°
        val canvasA = hands[1] - 90f
        m.setRotate(canvasA)
        m.postTranslate(cx, cy)
        sweep?.setLocalMatrix(m)
        fill.color = Color.WHITE
        fill.shader = sweep
        fill.alpha = al255(a)
        r1.set(cx - r, cy - r, cx + r, cy + r)
        c.drawArc(r1, canvasA - 90f, 90f, true, fill)
        fill.shader = null
        hand(c, cx, cy, hands[1], r, dp(2.4f), accent, a)
        val ha = Math.toRadians(hands[0].toDouble())
        val hx = cx + sin(ha).toFloat() * r * 0.66f
        val hy = cy - cos(ha).toFloat() * r * 0.66f
        fill.color = f.tone
        fill.alpha = (70 * clamp01(a)).toInt()
        c.drawCircle(hx, hy, dp(11f) * k, fill)
        fill.alpha = al255(a)
        c.drawCircle(hx, hy, dp(5f) * k, fill)
        fill.color = Color.WHITE
        fill.alpha = al255(a)
        c.drawCircle(cx, cy, dp(3f), fill)
        text(p, tfLight, dp(38f) * k, f.base, Paint.Align.CENTER)
        val ty = cy + r + dp(46f)
        roll(c, p, i.time, i.prevTime, cx, ty, al255(a), i.q)
        clock.set(cx - r, cy - r, cx + r, ty + dp(6f))
        if (sd) dateLine(c, i.date, cx, ty + dp(30f), Paint.Align.CENTER, a, date)
    }

    // ---------------------------------------------------------------- 24 · Órbitas
    // Un sol en el centro, la hora es un planeta en la órbita de dentro y los minutos una luna en la de fuera
    private fun orbits(c: Canvas, i: ClockInfo, a: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val r = dp(74f) * k
        val cx = anchorX(al, width, r)
        val cy = top + dp(34f) + r
        stroke.pathEffect = null
        stroke.strokeWidth = dp(1.3f)
        stroke.color = f.base
        stroke.alpha = (75 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, r * 0.56f, stroke)
        stroke.pathEffect = dash
        stroke.alpha = (110 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, r, stroke)
        stroke.pathEffect = null
        fill.color = f.accent
        fill.alpha = (45 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, dp(21f) * k, fill)
        fill.alpha = al255(a)
        c.drawCircle(cx, cy, dp(10f) * k, fill)
        handAngles(i)
        val ha = Math.toRadians(hands[0].toDouble())
        val ma = Math.toRadians(hands[1].toDouble())
        val px = cx + sin(ha).toFloat() * r * 0.56f
        val py = cy - cos(ha).toFloat() * r * 0.56f
        fill.color = f.base
        fill.alpha = al255(a)
        c.drawCircle(px, py, dp(9f) * k, fill)
        val mx = cx + sin(ma).toFloat() * r
        val my = cy - cos(ma).toFloat() * r
        fill.color = f.tone
        fill.alpha = (60 * clamp01(a)).toInt()
        c.drawCircle(mx, my, dp(12f) * k, fill)
        fill.alpha = al255(a)
        c.drawCircle(mx, my, dp(6f) * k, fill)
        text(p, tfLight, dp(38f) * k, f.base, Paint.Align.CENTER)
        val ty = cy + r + dp(46f)
        roll(c, p, i.time, i.prevTime, cx, ty, al255(a), i.q)
        clock.set(cx - r - dp(12f), cy - r - dp(12f), cx + r + dp(12f), ty + dp(6f))
        if (sd) dateLine(c, i.date, cx, ty + dp(30f), Paint.Align.CENTER, a, date)
    }

    // ---------------------------------------------------------------- 25 · Binario
    // Cada cifra (24 h) en una columna de luces: 1, 2, 4 y 8 de abajo arriba, con la cifra debajo
    private fun binary(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val step = dp(30f) * k
        val rad = dp(10.5f) * k
        val pairGap = dp(16f) * k
        val w = 2 * rad + 3 * step + pairGap
        val l = leftOf(x, w, al)
        binNow[0] = i.h24 / 10
        binNow[1] = i.h24 % 10
        binNow[2] = i.m / 10
        binNow[3] = i.m % 10
        val hasPrev = i.prevH24 >= 0 && i.prevM >= 0
        binPrev[0] = if (hasPrev) i.prevH24 / 10 else binNow[0]
        binPrev[1] = if (hasPrev) i.prevH24 % 10 else binNow[1]
        binPrev[2] = if (hasPrev) i.prevM / 10 else binNow[2]
        binPrev[3] = if (hasPrev) i.prevM % 10 else binNow[3]
        val t0 = top + dp(28f)
        stroke.pathEffect = null
        stroke.strokeWidth = dp(1.5f)
        for (col in 0 until 4) {
            val cxc = l + rad + col * step + (if (col >= 2) pairGap else 0f)
            val bits = when (col) { 0 -> 2; 2 -> 3; else -> 4 }
            val colr = if (col < 2) f.accent else f.tone
            for (b in 0 until bits) {
                val cyb = t0 + (3 - b) * step + rad
                val on = (binNow[col] shr b) and 1 == 1
                val was = (binPrev[col] shr b) and 1 == 1
                val lv = if (i.q < 0.999f && on != was) (if (on) i.q else 1f - i.q) else if (on) 1f else 0f
                stroke.color = f.base
                stroke.alpha = (70 * clamp01(a) * (1f - lv)).toInt()
                c.drawCircle(cxc, cyb, rad - dp(1f), stroke)
                if (lv > 0.01f) {
                    fill.color = colr
                    fill.alpha = (60 * clamp01(a) * lv).toInt()
                    c.drawCircle(cxc, cyb, rad * 1.45f, fill)
                    fill.alpha = (255 * clamp01(a) * lv).toInt()
                    c.drawCircle(cxc, cyb, rad * (0.7f + 0.3f * lv), fill)
                }
            }
            text(small, tfMed, dp(13f) * k, f.dateCol, Paint.Align.CENTER, false)
            small.alpha = (170 * clamp01(a)).toInt()
            c.drawText(DIGITS[binNow[col].coerceIn(0, 9)], cxc, t0 + 4 * step + dp(14f), small)
        }
        clock.set(l, t0, l + w, t0 + 4 * step + dp(18f))
        if (sd) dateLine(c, i.date, x, t0 + 4 * step + dp(50f), al, a, date)
    }

    // ---------------------------------------------------------------- 26 · Cuadrícula
    // Los 60 minutos de la hora en una rejilla: los pasados se llenan; el actual entra con un rebote
    private fun minuteGrid(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val cell = dp(14f) * k
        val gap = dp(5f) * k
        val gw = 12 * cell + 11 * gap
        val gh = 5 * cell + 4 * gap
        val l = leftOf(x, gw, al)
        text(p, tfBold, dp(58f) * k, f.base, al)
        fit(p, i.time, width - dp(56f))
        val ty = top + dp(72f)
        roll(c, p, i.time, i.prevTime, x, ty, al255(a), i.q)
        val gt = top + dp(94f)
        for (n in 0 until 60) {
            val cl = l + (n % 12) * (cell + gap)
            val ct = gt + (n / 12) * (cell + gap)
            val cur = n == i.m
            val past = n < i.m
            val s = if (cur && i.q < 0.999f) pop(i.q) else 1f
            r1.set(cl + cell * (1f - s) / 2f, ct + cell * (1f - s) / 2f, cl + cell * (1f + s) / 2f, ct + cell * (1f + s) / 2f)
            fill.color = if (cur) f.tone else if (past) f.accent else f.base
            fill.alpha = ((if (cur || past) 255 else 34) * clamp01(a)).toInt()
            c.drawRoundRect(r1, cell * 0.3f, cell * 0.3f, fill)
        }
        clock.set(l, ty - p.textSize * 0.76f, l + gw, gt + gh)
        if (sd) dateLine(c, i.date, x, gt + gh + dp(32f), al, a, date)
    }

    // ---------------------------------------------------------------- 27 · Bloques
    // Dos bloques macizos: las horas en el color del reloj y los minutos en el de acento
    private fun blocks(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val bw = dp(112f) * k
        val bh = dp(104f) * k
        val gap = dp(10f) * k
        val rad = dp(26f) * k
        val total = bw * 2 + gap
        val l = leftOf(x, total, al)
        val t = top + dp(24f)
        for (n in 0 until 2) {
            r1.set(l + n * (bw + gap), t, l + n * (bw + gap) + bw, t + bh)
            r2.set(r1)
            r2.offset(0f, dp(5f))
            fill.color = Color.BLACK
            fill.alpha = (55 * clamp01(a)).toInt()
            c.drawRoundRect(r2, rad, rad, fill)
            val bg = if (n == 0) f.base else f.accent
            fill.color = bg
            fill.alpha = al255(a)
            c.drawRoundRect(r1, rad, rad, fill)
            text(p, tfBlack, bh * 0.6f, if (lum(bg) > 0.55f) INK else Color.WHITE, Paint.Align.CENTER, false)
            c.save()
            c.clipRect(r1)
            if (n == 0) roll(c, p, i.hour, i.prevHour, r1.centerX(), r1.centerY() + p.textSize * 0.36f, al255(a), i.q)
            else roll(c, p, i.min, i.prevMin, r1.centerX(), r1.centerY() + p.textSize * 0.36f, al255(a), i.q)
            c.restore()
        }
        clock.set(l, t, l + total, t + bh + dp(5f))
        if (sd) dateLine(c, i.date, l + total / 2f, t + bh + dp(36f), Paint.Align.CENTER, a, date)
    }

    // ---------------------------------------------------------------- 28 · Cortado
    // La hora partida en dos por una línea: la mitad de abajo se desplaza y cambia de color
    private fun sliced(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        text(p, tfBlack, dp(96f) * k, f.base, al)
        p.letterSpacing = -0.03f
        val sh = dp(10f) * k
        fit(p, i.time, width - dp(56f) - sh)
        val y = top + dp(112f)
        val w = p.measureText(i.time)
        // con el desplazamiento de la mitad de abajo el conjunto queda centrado
        val x0 = if (al == Paint.Align.CENTER) x - sh / 2f else if (al == Paint.Align.RIGHT) x - sh else x
        val l = leftOf(x0, w, al)
        val cut = y - p.textSize * 0.36f
        c.save()
        c.clipRect(l - sh - dp(8f), y - p.textSize, l + w + sh + dp(8f), cut)
        roll(c, p, i.time, i.prevTime, x0, y, al255(a), i.q)
        c.restore()
        p.color = f.accent
        c.save()
        c.clipRect(l - sh - dp(8f), cut, l + w + sh + dp(8f), y + p.textSize * 0.3f)
        roll(c, p, i.time, i.prevTime, x0 + sh, y, al255(a), i.q)
        c.restore()
        fill.color = f.tone
        fill.alpha = (215 * clamp01(a)).toInt()
        c.drawRect(l - dp(14f), cut - dp(1f), l + w + sh + dp(14f), cut + dp(1f), fill)
        clock.set(l, y - p.textSize * 0.76f, l + w + sh, y + dp(6f))
        if (sd) dateLine(c, i.date, x, y + dp(40f), al, a, date)
    }

    // ---------------------------------------------------------------- 29 · Relieve
    // Cifras con volumen: una sombra larga en capas, cada vez más oscura, como letras en 3D
    private fun relief(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        text(p, tfBlack, dp(92f) * k, f.base, al, false)
        p.letterSpacing = -0.02f
        val y = top + dp(108f)
        val depth = 10
        val d = dp(1.3f) * k
        fit(p, i.time, width - dp(56f) - depth * d)
        for (n in depth downTo 1) {
            p.color = blend(f.accent, Color.BLACK, 0.2f + 0.5f * n / depth)
            roll(c, p, i.time, i.prevTime, x + n * d, y + n * d, al255(a), i.q)
        }
        p.color = f.base
        roll(c, p, i.time, i.prevTime, x, y, al255(a), i.q)
        val w = p.measureText(i.time)
        val l = leftOf(x, w, al)
        clock.set(l, y - p.textSize * 0.76f, l + w + depth * d, y + depth * d + dp(4f))
        if (sd) dateLine(c, i.date, x, y + dp(48f), al, a, date)
    }

    // ---------------------------------------------------------------- 30 · Tarjeta
    // Un widget: el día de la semana en acento, la hora grande, la fecha y un anillo con lo que va del día
    private fun card(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, clock: RectF) {
        val k = f.k
        val w = min(width - dp(56f), dp(300f) * k)
        val h = dp(150f) * k
        val l = leftOf(x, w, al)
        val t = top + dp(18f)
        r1.set(l, t, l + w, t + h)
        panel(c, r1, dp(28f) * k, a)
        val pad = dp(20f) * k
        val rr = dp(24f) * k
        text(small, tfBold, dp(12.5f) * k, f.accent, Paint.Align.LEFT, false)
        small.letterSpacing = 0.22f
        small.alpha = al255(a)
        c.drawText(i.wdCaps, l + pad, t + pad + dp(10f) * k, small)
        text(p, tfLight, dp(60f) * k, f.base, Paint.Align.LEFT)
        fit(p, i.time, w - pad * 3f - rr * 2f)
        roll(c, p, i.time, i.prevTime, l + pad, t + dp(98f) * k, al255(a), i.q)
        text(small, tfReg, dp(14f) * k, f.dateCol, Paint.Align.LEFT, false)
        fit(small, i.dayMonth, w - pad * 3f - rr * 2f)
        small.alpha = (200 * clamp01(a)).toInt()
        c.drawText(i.dayMonth, l + pad, t + h - pad + dp(2f), small)
        val rcx = l + w - pad - rr
        val rcy = t + h / 2f + dp(8f) * k
        stroke.pathEffect = null
        stroke.strokeWidth = dp(5f) * k
        stroke.color = f.base
        stroke.alpha = (45 * clamp01(a)).toInt()
        c.drawCircle(rcx, rcy, rr, stroke)
        r2.set(rcx - rr, rcy - rr, rcx + rr, rcy + rr)
        stroke.color = f.tone
        stroke.alpha = al255(a)
        c.drawArc(r2, -90f, 360f * dayFrac(i), false, stroke)
        text(small, tfMed, dp(11f) * k, f.base, Paint.Align.CENTER, false)
        small.alpha = (230 * clamp01(a)).toInt()
        c.drawText(i.dayPct, rcx, rcy + dp(4f) * k, small)
        clock.set(r1)
    }

    // ---------------------------------------------------------------- 31 · Romano
    // Esfera clásica: doble aro, marcas de minuto, números romanos, ventanilla con el día y agujas con contrapeso
    private fun roman(c: Canvas, i: ClockInfo, a: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val r = dp(92f) * k
        val cx = anchorX(al, width, r)
        val cy = top + dp(34f) + r
        fill.color = Color.BLACK
        fill.alpha = (45 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, r, fill)
        stroke.pathEffect = null
        stroke.color = f.base
        stroke.strokeWidth = dp(2f)
        stroke.alpha = (220 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, r, stroke)
        stroke.strokeWidth = dp(0.8f)
        stroke.alpha = (110 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, r - dp(5f), stroke)
        for (n in 0 until 60) {
            val big = n % 5 == 0
            val ang = n * 6.0 * PI / 180.0
            val s = sin(ang).toFloat()
            val co = cos(ang).toFloat()
            val ra = r - dp(8f)
            val rb = ra - (if (big) dp(6f) else dp(3f))
            stroke.strokeWidth = if (big) dp(1.8f) else dp(0.9f)
            stroke.alpha = ((if (big) 200 else 90) * clamp01(a)).toInt()
            c.drawLine(cx + s * ra, cy - co * ra, cx + s * rb, cy - co * rb, stroke)
        }
        text(p, tfSerif, dp(14f) * k, f.base, Paint.Align.CENTER, false)
        p.alpha = (230 * clamp01(a)).toInt()
        val nr = r - dp(28f) * k
        for (n in 0 until 12) {
            // en las 3 va la ventanilla de la fecha
            if (sd && n == 3) continue
            val ang = n * 30.0 * PI / 180.0
            c.drawText(ROMAN[n], cx + sin(ang).toFloat() * nr, cy - cos(ang).toFloat() * nr + p.textSize * 0.36f, p)
        }
        if (sd) {
            val wx = cx + nr
            r1.set(wx - dp(14f) * k, cy - dp(10f) * k, wx + dp(14f) * k, cy + dp(10f) * k)
            fill.color = f.base
            fill.alpha = (230 * clamp01(a)).toInt()
            c.drawRoundRect(r1, dp(3f), dp(3f), fill)
            text(small, tfBold, dp(12f) * k, if (lum(f.base) > 0.55f) INK else Color.WHITE, Paint.Align.CENTER, false)
            small.alpha = al255(a)
            c.drawText(i.dayNum, wx, cy + dp(4.2f) * k, small)
        }
        handAngles(i)
        hand(c, cx, cy, hands[0], r * 0.5f, dp(4.5f), f.base, a, dp(10f))
        hand(c, cx, cy, hands[1], r * 0.76f, dp(2.2f), f.base, a, dp(16f))
        fill.color = f.accent
        fill.alpha = al255(a)
        c.drawCircle(cx, cy, dp(4.5f), fill)
        clock.set(cx - r, cy - r, cx + r, cy + r)
        if (sd) dateLine(c, i.weekday, cx, cy + r + dp(30f), Paint.Align.CENTER, a, date, dp(15f), tfSerifIt)
    }

    // ---------------------------------------------------------------- 32 · 24 horas
    // Una esfera de 24 h con una sola aguja: mediodía arriba, medianoche abajo y la noche en sombra
    private fun dial24(c: Canvas, i: ClockInfo, a: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val r = dp(80f) * k
        val cx = anchorX(al, width, r)
        val cy = top + dp(34f) + r
        r1.set(cx - r, cy - r, cx + r, cy + r)
        fill.color = f.base
        fill.alpha = (26 * clamp01(a)).toInt()
        c.drawArc(r1, 180f, 180f, true, fill)
        fill.color = Color.BLACK
        fill.alpha = (75 * clamp01(a)).toInt()
        c.drawArc(r1, 0f, 180f, true, fill)
        stroke.pathEffect = null
        stroke.color = f.base
        stroke.strokeWidth = dp(1.6f)
        stroke.alpha = (160 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, r, stroke)
        for (h in 0 until 24) {
            val big = h % 6 == 0
            val ang = Math.toRadians(90.0 + h * 15.0)
            val co = cos(ang).toFloat()
            val s = sin(ang).toFloat()
            val ra = r - dp(4f)
            val rb = ra - (if (big) dp(9f) else dp(4f))
            stroke.strokeWidth = if (big) dp(2f) else dp(1.1f)
            stroke.alpha = ((if (big) 210 else 110) * clamp01(a)).toInt()
            c.drawLine(cx + co * ra, cy + s * ra, cx + co * rb, cy + s * rb, stroke)
        }
        text(small, tfMed, dp(12f) * k, f.dateCol, Paint.Align.CENTER, false)
        small.alpha = (190 * clamp01(a)).toInt()
        val lr = r - dp(24f) * k
        for (n in 0 until 4) {
            val ang = Math.toRadians(90.0 + n * 90.0)
            c.drawText(QUARTERS[n], cx + cos(ang).toFloat() * lr, cy + sin(ang).toFloat() * lr + small.textSize * 0.36f, small)
        }
        val fr = dayFrac(i)
        val ang = Math.toRadians(90.0 + fr * 360.0)
        val tx = cx + cos(ang).toFloat() * r * 0.78f
        val ty0 = cy + sin(ang).toFloat() * r * 0.78f
        stroke.color = f.accent
        stroke.strokeWidth = dp(3.2f)
        stroke.alpha = al255(a)
        c.drawLine(cx, cy, tx, ty0, stroke)
        fill.color = f.accent
        fill.alpha = (70 * clamp01(a)).toInt()
        c.drawCircle(tx, ty0, dp(11f) * k, fill)
        fill.alpha = al255(a)
        c.drawCircle(tx, ty0, dp(6f) * k, fill)
        fill.color = Color.WHITE
        fill.alpha = al255(a)
        c.drawCircle(cx, cy, dp(3.5f), fill)
        text(p, tfLight, dp(34f) * k, f.base, Paint.Align.CENTER)
        val ty = cy + r + dp(42f)
        roll(c, p, i.time, i.prevTime, cx, ty, al255(a), i.q)
        clock.set(cx - r, cy - r, cx + r, ty + dp(6f))
        if (sd) dateLine(c, i.date, cx, ty + dp(30f), Paint.Align.CENTER, a, date)
    }

    // ---------------------------------------------------------------- 33 · Luna
    // La fase de la luna de hoy (bien orientada en el hemisferio sur) con la hora y su nombre al lado
    private fun moon(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val rad = dp(50f) * k
        val gap = dp(22f) * k
        text(p, tfLight, dp(56f) * k, f.base, Paint.Align.LEFT)
        fit(p, i.time, width - dp(56f) - 2f * rad - gap)
        text(small, tfMed, dp(14f) * k, f.accent, Paint.Align.LEFT, false)
        val total = 2f * rad + gap + max(p.measureText(i.time), small.measureText(i.moonName))
        val l = leftOf(x, total, al)
        val cx = l + rad
        val cy = top + dp(30f) + rad
        fill.color = f.base
        fill.alpha = (22 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, rad * 1.32f, fill)
        fill.color = Color.BLACK
        fill.alpha = (95 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, rad, fill)
        stroke.pathEffect = null
        stroke.color = f.base
        stroke.strokeWidth = dp(1f)
        stroke.alpha = (60 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, rad, stroke)
        moonPath(cx, cy, rad, i.moon, i.south)
        fill.color = blend(f.base, 0xFFFFF4D6.toInt(), 0.5f)
        fill.alpha = (240 * clamp01(a)).toInt()
        c.drawPath(path, fill)
        // cráteres suaves, solo dentro de la parte iluminada
        c.save()
        c.clipPath(path)
        fill.color = Color.BLACK
        fill.alpha = (24 * clamp01(a)).toInt()
        c.drawCircle(cx - rad * 0.32f, cy - rad * 0.22f, rad * 0.2f, fill)
        c.drawCircle(cx + rad * 0.28f, cy + rad * 0.3f, rad * 0.14f, fill)
        c.drawCircle(cx + rad * 0.05f, cy - rad * 0.5f, rad * 0.1f, fill)
        c.drawCircle(cx - rad * 0.12f, cy + rad * 0.48f, rad * 0.09f, fill)
        c.restore()
        val tx = l + 2f * rad + gap
        roll(c, p, i.time, i.prevTime, tx, cy + dp(6f) * k, al255(a), i.q)
        small.alpha = (240 * clamp01(a)).toInt()
        c.drawText(i.moonName, tx, cy + dp(32f) * k, small)
        text(small, tfReg, dp(12.5f) * k, f.dateCol, Paint.Align.LEFT, false)
        small.alpha = (170 * clamp01(a)).toInt()
        c.drawText(i.moonPct, tx, cy + dp(52f) * k, small)
        clock.set(l, cy - rad * 1.32f, l + total, cy + rad * 1.32f)
        if (sd) dateLine(c, i.date, x, cy + rad + dp(40f), al, a, date)
    }

    /** contorno de la parte iluminada para la fase [phase] (0 nueva … 0,5 llena … 1) */
    private fun moonPath(cx: Float, cy: Float, rad: Float, phase: Float, south: Boolean) {
        path.reset()
        val ph = phase - floor(phase)
        val waning = ph > 0.5f
        val p0 = if (waning) 1f - ph else ph
        val t = cos(2.0 * PI * p0).toFloat()
        val e = rad * abs(t)
        r1.set(cx - rad, cy - rad, cx + rad, cy + rad)
        r2.set(cx - e, cy - rad, cx + e, cy + rad)
        // creciente en el hemisferio norte: iluminada por la derecha (se refleja al menguar o en el sur)
        path.moveTo(cx, cy - rad)
        path.arcTo(r1, -90f, 180f, false)
        if (e > 0.5f) path.arcTo(r2, 90f, if (t > 0f) -180f else 180f, false) else path.lineTo(cx, cy - rad)
        path.close()
        if (waning != south) {
            m.setScale(-1f, 1f, cx, cy)
            path.transform(m)
        }
    }

    // ---------------------------------------------------------------- 34 · Semana
    // La hora y los siete días: los pasados apagados, hoy relleno de acento (late al cambiar de día)
    private fun week(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        text(p, tfMed, dp(70f) * k, f.base, al)
        fit(p, i.time, width - dp(56f))
        val ty = top + dp(84f)
        roll(c, p, i.time, i.prevTime, x, ty, al255(a), i.q)
        val d = dp(30f) * k
        val gap = dp(8f) * k
        val w = 7 * d + 6 * gap
        val l = leftOf(x, w, al)
        val cy = top + dp(124f)
        val newDay = i.q < 0.999f && i.prevH24 > i.h24
        stroke.pathEffect = null
        stroke.strokeWidth = dp(1.3f)
        for (n in 0 until 7) {
            val cxn = l + d / 2f + n * (d + gap)
            val today = n == i.wd
            when {
                today -> {
                    fill.color = f.accent
                    fill.alpha = al255(a)
                    c.drawCircle(cxn, cy, d / 2f * (if (newDay) pop(i.q) else 1f), fill)
                }
                n < i.wd -> {
                    fill.color = f.base
                    fill.alpha = (40 * clamp01(a)).toInt()
                    c.drawCircle(cxn, cy, d / 2f, fill)
                }
                else -> {
                    stroke.color = f.base
                    stroke.alpha = (95 * clamp01(a)).toInt()
                    c.drawCircle(cxn, cy, d / 2f - dp(0.7f), stroke)
                }
            }
            text(small, if (today) tfBold else tfMed, dp(13f) * k, if (today) Color.WHITE else f.base, Paint.Align.CENTER, false)
            small.alpha = ((if (today) 255 else if (n < i.wd) 150 else 215) * clamp01(a)).toInt()
            c.drawText(WEEK[n], cxn, cy + small.textSize * 0.36f, small)
        }
        clock.set(min(l, leftOf(x, p.measureText(i.time), al)), ty - p.textSize * 0.76f, l + w, cy + d / 2f)
        if (sd) dateLine(c, i.date, x, cy + d / 2f + dp(30f), al, a, date)
    }

    // ---------------------------------------------------------------- 35 · Mes
    // La hora y el calendario del mes, con hoy marcado y los días ya pasados más tenues
    private fun month(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF) {
        val k = f.k
        val cw = dp(28f) * k
        val rh = dp(19f) * k
        val gw = 7 * cw
        val l = leftOf(x, gw, al)
        text(p, tfLight, dp(56f) * k, f.base, al)
        fit(p, i.time, width - dp(56f))
        val ty = top + dp(66f)
        roll(c, p, i.time, i.prevTime, x, ty, al255(a), i.q)
        var y = top + dp(94f)
        if (sd) {
            text(small, tfBold, dp(14f) * k, f.accent, Paint.Align.LEFT, false)
            small.alpha = al255(a)
            c.drawText(i.monthName, l + cw * 0.2f, y, small)
            y += dp(22f) * k
        }
        text(small, tfMed, dp(11f) * k, f.dateCol, Paint.Align.CENTER, false)
        for (n in 0 until 7) {
            small.alpha = ((if (n >= 5) 120 else 175) * clamp01(a)).toInt()
            c.drawText(WEEK[n], l + cw * (n + 0.5f), y, small)
        }
        y += rh
        text(p2, tfMed, dp(12.5f) * k, f.base, Paint.Align.CENTER, false)
        val days = i.mdays.coerceIn(28, 31)
        val first = i.first.coerceIn(0, 6)
        for (dn in 1..days) {
            val idx = first + dn - 1
            val col = idx % 7
            val cxn = l + cw * (col + 0.5f)
            val cyn = y + (idx / 7) * rh
            val today = dn == i.mday
            if (today) {
                fill.color = f.accent
                fill.alpha = al255(a)
                c.drawCircle(cxn, cyn - p2.textSize * 0.36f, rh * 0.52f, fill)
                p2.color = Color.WHITE
                p2.typeface = tfBold
            } else {
                p2.color = f.base
                p2.typeface = tfMed
            }
            p2.alpha = ((if (today) 255 else if (dn < i.mday) 105 else if (col >= 5) 170 else 225) * clamp01(a)).toInt()
            c.drawText(DAYS[dn], cxn, cyn, p2)
        }
        val rows = (first + days + 6) / 7
        clock.set(min(l, leftOf(x, p.measureText(i.time), al)), ty - p.textSize * 0.76f, l + gw, y + (rows - 1) * rh + dp(6f))
    }

    // ---------------------------------------------------------------- 36 · Píxel
    // Cifras de 8 bits con sombra dura; al cambiar, la vieja sube y la nueva cae en su sitio
    private fun pixel(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val px = dp(8f) * k
        val units = i.hour.length * 6 + 2 + i.min.length * 6 - 1
        val w = units * px
        val l = leftOf(x, w, al)
        val t = top + dp(36f)
        var cx = pixDigits(c, i.hour, i.prevHour, l, t, px, f.base, a, i.q)
        // dos puntos
        for (pass in 0..1) {
            val o = if (pass == 0) px * 0.35f else 0f
            fill.color = if (pass == 0) Color.BLACK else f.accent
            fill.alpha = ((if (pass == 0) 90 else 255) * clamp01(a)).toInt()
            c.drawRect(cx + o, t + 2 * px + o, cx + px + o, t + 3 * px + o, fill)
            c.drawRect(cx + o, t + 4 * px + o, cx + px + o, t + 5 * px + o, fill)
        }
        cx += 2 * px
        pixDigits(c, i.min, i.prevMin, cx, t, px, f.tone, a, i.q)
        clock.set(l, t, l + w + px * 0.35f, t + 7 * px + px * 0.35f)
        if (sd) {
            text(small, tfMono, dp(13f) * k, f.dateCol, al)
            small.letterSpacing = 0.06f
            small.alpha = (225 * clamp01(a)).toInt()
            val dy = t + 7 * px + dp(34f)
            c.drawText(i.dateCaps, x, dy, small)
            val dw = small.measureText(i.dateCaps)
            val dl = leftOf(x, dw, al)
            date.set(dl, dy - dp(16f), dl + dw, dy + dp(6f))
        }
    }

    private fun pixDigits(c: Canvas, s: String, old: String, x0: Float, t: Float, px: Float, col: Int, a: Float, q: Float): Float {
        var cx = x0
        for (j in s.indices) {
            val dgt = s[j] - '0'
            if (dgt in 0..9) {
                val changed = q < 0.999f && old.length == s.length && old[j] != s[j]
                if (changed) {
                    val od = old[j] - '0'
                    if (od in 0..9) pixGlyph(c, od, cx, t - px * 2f * q, px, col, a * (1f - q))
                    pixGlyph(c, dgt, cx, t + px * 2f * (1f - q), px, col, a * q)
                } else pixGlyph(c, dgt, cx, t, px, col, a)
            }
            cx += 6 * px
        }
        return cx
    }

    private fun pixGlyph(c: Canvas, d: Int, x: Float, y: Float, px: Float, col: Int, a: Float) {
        if (a <= 0.01f) return
        val rows = ClockFaces.DOT_FONT[d]
        for (pass in 0..1) {
            val o = if (pass == 0) px * 0.35f else 0f
            fill.color = if (pass == 0) Color.BLACK else col
            fill.alpha = ((if (pass == 0) 90 else 255) * clamp01(a)).toInt()
            for (rr in 0 until 7) for (cc in 0 until 5) {
                if (rows[rr] and (1 shl cc) != 0) c.drawRect(x + cc * px + o, y + rr * px + o, x + (cc + 1) * px + o, y + (rr + 1) * px + o, fill)
            }
        }
    }

    // ---------------------------------------------------------------- 37 · Regla
    // La hora y una regla de 0 a 24 h: lo que va del día en acento y una flecha que marca el ahora
    private fun ruler(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        text(p, tfMed, dp(60f) * k, f.base, al)
        fit(p, i.time, width - dp(56f))
        val ty = top + dp(74f)
        roll(c, p, i.time, i.prevTime, x, ty, al255(a), i.q)
        val w = min(width - dp(56f), dp(300f) * k)
        val l = leftOf(x, w, al)
        val y0 = top + dp(112f)
        val fr = dayFrac(i)
        stroke.pathEffect = null
        stroke.strokeWidth = dp(3f)
        stroke.color = f.base
        stroke.alpha = (55 * clamp01(a)).toInt()
        c.drawLine(l, y0, l + w, y0, stroke)
        stroke.color = f.accent
        stroke.alpha = al255(a)
        c.drawLine(l, y0, l + w * fr, y0, stroke)
        stroke.strokeWidth = dp(1.2f)
        stroke.color = f.base
        for (h in 0..24) {
            val big = h % 6 == 0
            val hx = l + w * h / 24f
            stroke.alpha = ((if (big) 200 else 110) * clamp01(a)).toInt()
            c.drawLine(hx, y0 + dp(4f), hx, y0 + (if (big) dp(16f) else dp(9f)), stroke)
        }
        text(small, tfMed, dp(11f) * k, f.dateCol, Paint.Align.CENTER, false)
        small.alpha = (175 * clamp01(a)).toInt()
        for (n in 0..4) c.drawText(QUARTERS[n], l + w * n / 4f, y0 + dp(31f), small)
        val mx = l + w * fr
        path.reset()
        path.moveTo(mx, y0 - dp(5f))
        path.lineTo(mx - dp(7f), y0 - dp(17f))
        path.lineTo(mx + dp(7f), y0 - dp(17f))
        path.close()
        fill.color = f.accent
        fill.alpha = al255(a)
        c.drawPath(path, fill)
        clock.set(min(l, leftOf(x, p.measureText(i.time), al)), ty - p.textSize * 0.76f, l + w, y0 + dp(34f))
        if (sd) dateLine(c, i.date, x, y0 + dp(64f), al, a, date)
    }

    // ---------------------------------------------------------------- 38 · Depósito
    // Un depósito redondo que se llena con los minutos (dos olas) y la hora encima del agua
    private fun tank(c: Canvas, i: ClockInfo, a: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, live: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val rad = dp(70f) * k
        val cx = anchorX(al, width, rad)
        val cy = top + dp(30f) + rad
        fill.color = Color.BLACK
        fill.alpha = (60 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, rad, fill)
        val mNow = i.m.toFloat()
        var mPrev = if (i.prevM >= 0) i.prevM.toFloat() else mNow
        // al empezar una hora se vacía y vuelve a llenarse desde abajo
        if (mPrev > mNow) mPrev = 0f
        val lvl = (if (i.q < 0.999f) lerp(mPrev, mNow, easeOut(i.q)) else mNow) / 60f
        val surface = cy + rad - 2f * rad * lvl
        clip.reset()
        clip.addCircle(cx, cy, rad - dp(3f), Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        // las olas solo se mueven mientras se edita el reloj (en reposo, quietas)
        val t = if (live) SystemClock.uptimeMillis() / 1000f else i.m * 0.37f
        val amp = dp(5f) * k
        for (layer in 0..1) {
            path.reset()
            val ph = t * (if (layer == 0) 1.6f else 2.3f) + layer * 1.7f
            val lift = if (layer == 0) -dp(4f) * k else 0f
            path.moveTo(cx - rad, cy + rad)
            val n = 24
            for (s in 0..n) {
                val xx = cx - rad + 2f * rad * s / n
                path.lineTo(xx, surface + lift + sin(xx / rad * 3.2f + ph) * amp)
            }
            path.lineTo(cx + rad, cy + rad)
            path.close()
            fill.color = if (layer == 0) f.tone else f.accent
            fill.alpha = ((if (layer == 0) 120 else 215) * clamp01(a)).toInt()
            c.drawPath(path, fill)
        }
        c.restore()
        stroke.pathEffect = null
        stroke.strokeWidth = dp(2.5f)
        stroke.color = f.base
        stroke.alpha = (170 * clamp01(a)).toInt()
        c.drawCircle(cx, cy, rad, stroke)
        // brillo del cristal
        stroke.strokeWidth = dp(2f)
        stroke.color = Color.WHITE
        stroke.alpha = (75 * clamp01(a)).toInt()
        r1.set(cx - rad * 0.78f, cy - rad * 0.78f, cx + rad * 0.78f, cy + rad * 0.78f)
        c.drawArc(r1, 200f, 50f, false, stroke)
        text(p, tfBold, dp(34f) * k, Color.WHITE, Paint.Align.CENTER)
        roll(c, p, i.time, i.prevTime, cx, cy + p.textSize * 0.36f, al255(a), i.q)
        clock.set(cx - rad, cy - rad, cx + rad, cy + rad)
        if (sd) dateLine(c, i.date, cx, cy + rad + dp(32f), Paint.Align.CENTER, a, date)
    }

    // ---------------------------------------------------------------- 39 · Pila
    // Dos cartas apiladas y giradas: la de las horas detrás, la de los minutos delante; la que cambia se agita
    private fun stack(c: Canvas, i: ClockInfo, a: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        val cw = dp(118f) * k
        val ch = dp(132f) * k
        val off = dp(44f) * k
        val rad = dp(24f) * k
        val half = off + cw / 2f + dp(8f)
        val gx = anchorX(al, width, half)
        val gy = top + dp(42f) + ch / 2f
        val e = easeOut(i.q)
        val hourMoved = i.q < 0.999f && i.prevHour.isNotEmpty() && i.prevHour != i.hour
        val minMoved = i.q < 0.999f && i.prevMin.isNotEmpty() && i.prevMin != i.min
        val rotH = -7f - (if (hourMoved) 10f * (1f - e) else 0f)
        val rotM = 6f + (if (minMoved) 12f * (1f - e) else 0f)
        cardAt(c, gx - off, gy - dp(8f) * k, cw, ch, rad, rotH, f.base, i.hour, i.prevHour, -dp(14f) * k, a, i.q)
        cardAt(c, gx + off, gy + dp(8f) * k, cw, ch, rad, rotM, f.accent, i.min, i.prevMin, 0f, a, i.q)
        clock.set(gx - half, gy - ch / 2f - dp(16f), gx + half, gy + ch / 2f + dp(18f))
        if (sd) dateLine(c, i.date, gx, gy + ch / 2f + dp(48f), Paint.Align.CENTER, a, date)
    }

    private fun cardAt(c: Canvas, cx: Float, cy: Float, w: Float, h: Float, rad: Float, rot: Float, bg: Int,
                       now: String, old: String, textDx: Float, a: Float, q: Float) {
        c.save()
        c.rotate(rot, cx, cy)
        r1.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        r2.set(r1)
        r2.offset(0f, dp(6f))
        fill.color = Color.BLACK
        fill.alpha = (60 * clamp01(a)).toInt()
        c.drawRoundRect(r2, rad, rad, fill)
        fill.color = bg
        fill.alpha = al255(a)
        c.drawRoundRect(r1, rad, rad, fill)
        text(p, tfBlack, h * 0.46f, if (lum(bg) > 0.55f) INK else Color.WHITE, Paint.Align.CENTER, false)
        c.clipRect(r1)
        roll(c, p, now, old, cx + textDx, cy + p.textSize * 0.36f, al255(a), q)
        c.restore()
    }

    // ---------------------------------------------------------------- 40 · Firma
    // La hora en cursiva con serifa y una rúbrica de acento debajo, como una firma
    private fun signature(c: Canvas, i: ClockInfo, a: Float, x: Float, top: Float, al: Paint.Align, width: Float, sd: Boolean, clock: RectF, date: RectF) {
        val k = f.k
        text(p, tfSerifIt, dp(84f) * k, f.base, al)
        fit(p, i.time, width - dp(56f) - dp(14f) * k)
        val y = top + dp(100f)
        roll(c, p, i.time, i.prevTime, x, y, al255(a), i.q)
        val w = p.measureText(i.time)
        val l = leftOf(x, w, al)
        val sy = y + dp(16f) * k
        path.reset()
        path.moveTo(l - dp(4f), sy + dp(4f) * k)
        path.cubicTo(l + w * 0.25f, sy - dp(10f) * k, l + w * 0.55f, sy + dp(16f) * k, l + w + dp(8f) * k, sy - dp(6f) * k)
        stroke.pathEffect = null
        stroke.strokeWidth = dp(2.4f) * k
        stroke.color = f.accent
        stroke.alpha = (235 * clamp01(a)).toInt()
        c.drawPath(path, stroke)
        val ex = l + w + dp(8f) * k
        val ey = sy - dp(6f) * k
        val dd = dp(4f) * k
        path.reset()
        path.moveTo(ex, ey - dd)
        path.lineTo(ex + dd, ey)
        path.lineTo(ex, ey + dd)
        path.lineTo(ex - dd, ey)
        path.close()
        fill.color = f.accent
        fill.alpha = al255(a)
        c.drawPath(path, fill)
        clock.set(l, y - p.textSize * 0.76f, l + w + dp(14f) * k, sy + dp(16f) * k)
        if (sd) dateLine(c, i.date, x, sy + dp(42f) * k, al, a, date, dp(16f) * k, tfSerifIt)
    }
}
