package com.nioro.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.VelocityTracker
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Base de los diseños propios de la pantalla de inicio (Mosaico, Barra lateral y Minimalista).
 * El Mosaico (estilo Windows Phone) está en MetroView.kt.
 * No son las vistas del cajón de apps: cada una tiene su dibujo y su forma de moverse.
 * Aquí está lo que comparten: tocar para abrir, mantener para el menú y desplazar con inercia.
 */
abstract class HomeModeView(ctx: Context) : AppsView(ctx) {
    override val iconArea: Int = S.IA_HOME
    protected val scroll = Scroll1D(ticker)
    /** true: se desplaza en horizontal; false: en vertical */
    protected open val horizontal = false
    private var vt: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastPos = 0f
    private var dragging = false
    private var longFired = false
    protected var downIdx = -1
    private val longRun = Runnable {
        val i = downIdx
        if (i in shown.indices && !dragging) {
            longFired = true
            lift()
            listener?.onMenu(shown[i], itemRect(i))
        }
    }

    /** índice de la app bajo el dedo (-1 si no hay) */
    abstract fun hit(x: Float, y: Float): Int

    // Barra lateral y Minimalista: basurero en todas las apps (el Mosaico tiene su «desanclar»)
    override val canRemove: Boolean get() = true

    /** dónde va el basurero de la app [i], cuyo rectángulo es [r] */
    protected open fun badgeX(r: RectF): Float = r.left + dp(6f)
    protected open fun badgeY(r: RectF): Float = r.top + dp(6f)

    private fun drawRemoveLayer(c: Canvas) {
        if (removeSp.value < 0.01f) return
        val top = insetTop
        val bottom = height - insetBottom
        for (i in shown.indices) {
            val r = itemRect(i)
            if (r.bottom < top || r.top > bottom || r.right < 0f || r.left > width) continue
            drawBadge(c, badgeX(r), badgeY(r))
        }
        drawDone(c)
    }

    /** app cuyo basurero está bajo el dedo (zona generosa) */
    private fun badgeHit(x: Float, y: Float): Int {
        var best = -1
        var bd = dp(26f)
        for (i in shown.indices) {
            val r = itemRect(i)
            val d = kotlin.math.hypot(x - badgeX(r), y - badgeY(r))
            if (d < bd) {
                bd = d
                best = i
            }
        }
        return best
    }
    /** rectángulo de la app [i] en pantalla (para la animación de abrir y el menú) */
    abstract fun itemRect(i: Int): RectF
    abstract fun relayout()
    /** ¿se acepta un toque que no cae sobre ninguna app? (para poder desplazar desde los huecos) */
    protected open fun takesEmpty(x: Float, y: Float): Boolean = true
    /** al soltar: por defecto inercia libre */
    protected open fun released(vel: Float) = scroll.release(vel)

    // ---------------------------------------------------------------- Bordes con degradado
    /**
     * Las apps no se cortan de golpe contra el reloj o el dock: en cada borde se desvanecen con un
     * degradado. Solo aparece en el lado donde hay más contenido (arriba, si ya se bajó; abajo, si queda).
     */
    private val fadeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    protected val fadeLen: Float get() = dp(34f)
    private var gA: LinearGradient? = null
    private var gB: LinearGradient? = null
    private var gKey = ""

    /** ¿se desvanecen siempre los dos bordes? (p. ej. si las vecinas asoman por los lados) */
    protected open val fadeAlways = false
    /** color del degradado de los bordes: 0 = se borra el contenido (se ve el fondo de pantalla) */
    protected open val fadeColor: Int = 0
    private val tintP = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tA: LinearGradient? = null
    private var tB: LinearGradient? = null

    /** lo que va debajo de todo y fuera de la zona de la vista (p. ej. el fondo negro del Mosaico) */
    protected open fun drawUnder(c: Canvas) {}

    private fun gradients(top: Float, bottom: Float) {
        val fc = fadeColor
        val key = "$top|$bottom|$width|$horizontal|$fc"
        if (key == gKey) return
        gKey = key
        val f = fadeLen
        val opaque = 0xFF000000.toInt()
        val clear = fc and 0x00FFFFFF
        if (horizontal) {
            val w = width.toFloat()
            tA = LinearGradient(0f, 0f, f, 0f, fc, clear, Shader.TileMode.CLAMP)
            tB = LinearGradient(w - f, 0f, w, 0f, clear, fc, Shader.TileMode.CLAMP)
        } else {
            tA = LinearGradient(0f, top, 0f, top + f, fc, clear, Shader.TileMode.CLAMP)
            tB = LinearGradient(0f, bottom - f, 0f, bottom, clear, fc, Shader.TileMode.CLAMP)
        }
        if (horizontal) {
            val w = width.toFloat()
            gA = LinearGradient(0f, 0f, f, 0f, opaque, 0, Shader.TileMode.CLAMP)
            gB = LinearGradient(w - f, 0f, w, 0f, 0, opaque, Shader.TileMode.CLAMP)
        } else {
            gA = LinearGradient(0f, top, 0f, top + f, opaque, 0, Shader.TileMode.CLAMP)
            gB = LinearGradient(0f, bottom - f, 0f, bottom, 0, opaque, Shader.TileMode.CLAMP)
        }
    }

    protected open fun fadeTopK(): Float = if (fadeAlways) 1f else clamp01((scroll.value - scroll.min) / fadeLen)
    protected open fun fadeBottomK(): Float = if (fadeAlways) 1f else clamp01((scroll.max - scroll.value) / fadeLen)

    override fun draw(c: Canvas) {
        drawFaded(c)
        drawRemoveLayer(c)
    }

    private fun drawFaded(c: Canvas) {
        if (embedded) drawUnder(c)
        val top = insetTop
        val bottom = height - insetBottom
        if (!embedded || bottom - top < fadeLen * 2f || width <= 0) return super.draw(c)
        gradients(top, bottom)
        val fc = fadeColor
        // con un fondo de color liso basta pintar el degradado encima (más barato que borrar en una capa)
        val save = if (fc == 0) c.saveLayer(0f, top, width.toFloat(), bottom, null) else -1
        super.draw(c)
        val f = fadeLen
        // cuánto se desvanece cada borde (aparece poco a poco al empezar a desplazar)
        val ka = fadeTopK()
        val kb = fadeBottomK()
        val p = if (fc == 0) fadeP else tintP
        if (ka > 0.01f) {
            p.shader = if (fc == 0) gA else tA
            p.alpha = (255f * ka).toInt()
            if (horizontal) c.drawRect(0f, top, f, bottom, p) else c.drawRect(0f, top, width.toFloat(), top + f, p)
        }
        if (kb > 0.01f) {
            p.shader = if (fc == 0) gB else tB
            p.alpha = (255f * kb).toInt()
            if (horizontal) c.drawRect(width - f, top, width.toFloat(), bottom, p) else c.drawRect(0f, bottom - f, width.toFloat(), bottom, p)
        }
        if (save >= 0) c.restoreToCount(save)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        relayout()
    }

    override fun onImeChanged() {
        relayout()
        invalidate()
    }

    override fun onDataChanged() {
        relayout()
    }

    override fun onOpen() {
        relayout()
        invalidate()
    }

    override fun onFrame(dt: Float): Boolean {
        invalidate()
        return false
    }

    /** entrada escalonada: 0 -> 1 para el elemento número [order] */
    protected fun enter(order: Int): Float {
        val t = clamp01(progress * 1.6f - min(order, 14) * 0.05f)
        val k = 1f - t
        return 1f - k * k * k
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val x = ev.x
        val y = ev.y
        val pos = if (horizontal) x else y
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val i = hit(x, y)
                // quitando apps se acepta todo (el basurero o «Listo» pueden quedar fuera de la zona habitual)
                if (i < 0 && !removing && !takesEmpty(x, y)) return false
                listener?.onTouchStart()
                vt?.recycle()
                vt = VelocityTracker.obtain()
                vt?.addMovement(ev)
                downX = x
                downY = y
                lastPos = pos
                dragging = false
                longFired = false
                scroll.stop()
                downIdx = i
                // quitando apps: sin menú al mantener pulsado (el toque es para el basurero)
                if (i >= 0 && !removing) {
                    press(shown[i])
                    uiHandler.removeCallbacks(longRun)
                    uiHandler.postDelayed(longRun, longMs)
                }
                ticker.kick()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(ev)
                if (!dragging && !longFired) {
                    val d = if (horizontal) abs(x - downX) else abs(y - downY)
                    if (d > slop || abs(x - downX) > slop * 2f || abs(y - downY) > slop * 2f) {
                        dragging = true
                        uiHandler.removeCallbacks(longRun)
                        downIdx = -1
                        unpress()
                        lastPos = pos
                    }
                }
                if (dragging) {
                    scroll.drag(lastPos - pos)
                    lastPos = pos
                    ticker.kick()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                uiHandler.removeCallbacks(longRun)
                vt?.addMovement(ev)
                vt?.computeCurrentVelocity(1000)
                val v = if (horizontal) -(vt?.xVelocity ?: 0f) else -(vt?.yVelocity ?: 0f)
                vt?.recycle()
                vt = null
                val i = downIdx
                downIdx = -1
                unpress()
                if (dragging) {
                    released(v)
                } else {
                    released(0f)
                    if (ev.actionMasked == MotionEvent.ACTION_UP && removing) {
                        val b = badgeHit(x, y)
                        removeTap(x, y, if (b >= 0) shown[b] else null)
                    } else if (ev.actionMasked == MotionEvent.ACTION_UP && !longFired && i in shown.indices) {
                        listener?.onLaunch(shown[i], itemRect(i))
                    }
                }
                dragging = false
                ticker.kick()
                return true
            }
        }
        return true
    }
}

/**
 * Barra lateral: una columna de iconos pegada al borde derecho, a mano del pulgar, con el nombre en
 * una cápsula al lado. Se desplaza arriba y abajo; el resto de la pantalla queda libre para el reloj.
 */
class SideBarView(ctx: Context) : HomeModeView(ctx) {
    private val pillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val railP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nameP = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val names = HashMap<String, String>()
    private val tmp = RectF()
    private var icon = 0f
    private var rowH = 0f
    private var cx = 0f
    private var top0 = 0f
    private var nameMax = 0f

    init {
        nameP.color = Color.WHITE
        nameP.textAlign = Paint.Align.RIGHT
        nameP.typeface = Typeface.create(Typeface.DEFAULT, 500, false)
        nameP.textSize = dp(13.5f)
        nameP.setShadowLayer(dp(3f), 0f, dp(1f), 0x88000000.toInt())
    }

    override fun relayout() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        icon = dp(46f)
        rowH = icon + dp(16f)
        cx = w - dp(18f) - icon / 2f
        top0 = insetTop + dp(10f)
        nameMax = w * 0.5f
        names.clear()
        val viewH = h - insetBottom - top0
        scroll.dim = viewH
        scroll.min = 0f
        scroll.max = max(0f, shown.size * rowH - viewH + dp(10f))
        if (scroll.value > scroll.max) scroll.jump(scroll.max)
    }

    /** la columna solo ocupa la franja derecha: el resto del inicio sigue respondiendo como siempre */
    override fun takesEmpty(x: Float, y: Float): Boolean = x > cx - icon

    private fun rowCy(i: Int): Float = top0 + i * rowH + rowH / 2f - scroll.value

    override fun hit(x: Float, y: Float): Int {
        if (rowH <= 0f) return -1
        val i = ((y - top0 + scroll.value) / rowH).toInt()
        if (i !in shown.indices) return -1
        if (x >= cx - icon / 2f - dp(10f)) return i
        // también vale tocar su nombre
        val n = names[shown[i].key] ?: return -1
        val tw = nameP.measureText(n)
        return if (x >= cx - icon / 2f - dp(22f) - tw) i else -1
    }

    // «Listo» a la izquierda, lejos de la columna de apps
    override val doneSide: Int get() = -1

    override fun itemRect(i: Int): RectF {
        val y = rowCy(i)
        return RectF(cx - icon / 2f, y - icon / 2f, cx + icon / 2f, y + icon / 2f)
    }

    override fun onDraw(c: Canvas) {
        val top = insetTop
        val bottom = height - insetBottom
        // carril de cristal detrás de los iconos
        val q0 = enter(0)
        railP.color = 0x26FFFFFF
        railP.alpha = (60f * q0).toInt()
        tmp.set(cx - icon / 2f - dp(8f), top + dp(4f), cx + icon / 2f + dp(8f), bottom - dp(4f))
        c.drawRoundRect(tmp, dp(30f), dp(30f), railP)
        for (i in shown.indices) {
            val y = rowCy(i)
            if (y + rowH < top || y - rowH > bottom) continue
            val e = shown[i]
            val q = enter(i - (scroll.value / max(1f, rowH)).toInt())
            if (q <= 0.01f) continue
            val ox = (1f - q) * dp(60f)
            drawIcon(c, e, cx + ox, y, icon, q)
            if (Prefs.labels) {
                val n = names.getOrPut(e.key) { TextUtils.ellipsize(e.label, nameP, nameMax, TextUtils.TruncateAt.END).toString() }
                val tw = nameP.measureText(n)
                val right = cx - icon / 2f - dp(14f) + ox
                tmp.set(right - tw - dp(12f), y - dp(14f), right + dp(10f), y + dp(14f))
                pillP.color = 0x8C0B1026.toInt()
                pillP.alpha = ((if (i == downIdx) 220f else 140f) * q).toInt()
                c.drawRoundRect(tmp, dp(14f), dp(14f), pillP)
                nameP.alpha = (255f * q).toInt()
                c.drawText(n, right, y - (nameP.descent() + nameP.ascent()) / 2f, nameP)
            }
        }
    }
}

/**
 * Minimalista: todas tus apps como una lista de texto grande, sin iconos ni dock. Se desplaza arriba y
 * abajo; no hay menú de apps porque esta lista ya lo es.
 */
class MinimalListView(ctx: Context) : HomeModeView(ctx) {
    private val nameP = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val letterP = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val names = HashMap<String, String>()
    private var rowH = 0f
    private var x0 = 0f
    private var top0 = 0f

    init {
        nameP.color = Color.WHITE
        nameP.typeface = Typeface.create(Typeface.DEFAULT, 300, false)
        nameP.setShadowLayer(dp(6f), 0f, dp(1.5f), 0x66000000)
        letterP.color = 0x80FFFFFF.toInt()
        letterP.typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        letterP.textSize = dp(12f)
    }

    override fun relayout() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        rowH = dp(54f)
        nameP.textSize = dp(25f)
        x0 = dp(30f)
        top0 = insetTop + dp(8f)
        names.clear()
        val viewH = h - insetBottom - top0
        scroll.dim = viewH
        scroll.min = 0f
        scroll.max = max(0f, shown.size * rowH - viewH + dp(16f))
        if (scroll.value > scroll.max) scroll.jump(scroll.max)
    }

    /** el borde derecho queda libre para que el inicio siga respondiendo ahí */
    override fun takesEmpty(x: Float, y: Float): Boolean = x < width * 0.82f

    private fun rowTop(i: Int): Float = top0 + i * rowH - scroll.value

    private fun nameOf(e: AppEntry): String = names.getOrPut(e.key) {
        TextUtils.ellipsize(e.label, nameP, width - x0 * 2f, TextUtils.TruncateAt.END).toString()
    }

    override fun hit(x: Float, y: Float): Int {
        if (rowH <= 0f) return -1
        val i = ((y - top0 + scroll.value) / rowH).toInt()
        if (i !in shown.indices || y < top0 - scroll.value) return -1
        return if (x >= x0 - dp(16f) && x <= x0 + nameP.measureText(nameOf(shown[i])) + dp(24f)) i else -1
    }

    // «Listo» a la derecha: los nombres empiezan a la izquierda
    override val doneSide: Int get() = 1

    // en la lista de texto el basurero va a la derecha del nombre
    override fun badgeX(r: RectF): Float = r.right + dp(14f)
    override fun badgeY(r: RectF): Float = r.centerY()

    override fun itemRect(i: Int): RectF {
        val t = rowTop(i)
        val w = if (i in shown.indices) nameP.measureText(nameOf(shown[i])) else dp(80f)
        return RectF(x0 - dp(10f), t + dp(4f), x0 + w + dp(10f), t + rowH - dp(4f))
    }

    override fun onDraw(c: Canvas) {
        val top = insetTop
        val bottom = height - insetBottom
        val first = ((scroll.value) / max(1f, rowH)).toInt()
        var lastLetter = ' '
        for (i in shown.indices) {
            val t = rowTop(i)
            if (t + rowH < top || t > bottom) {
                lastLetter = shown[i].label.firstOrNull()?.uppercaseChar() ?: ' '
                continue
            }
            val e = shown[i]
            val q = enter(i - first)
            if (q <= 0.01f) continue
            val ox = (1f - q) * -dp(36f)
            val pk = i == downIdx
            val sc = if (pk) pressSp.value else 1f
            val cy = t + rowH / 2f
            // la letra inicial al margen, solo cuando cambia (ayuda a orientarse en listas largas)
            val letter = e.label.firstOrNull()?.uppercaseChar() ?: ' '
            if (letter != lastLetter) {
                letterP.alpha = (130f * q).toInt()
                c.drawText(letter.toString(), dp(10f), cy - (letterP.descent() + letterP.ascent()) / 2f, letterP)
                lastLetter = letter
            }
            nameP.alpha = (255f * q * (if (pk) 0.7f else 1f)).toInt().coerceIn(0, 255)
            c.save()
            c.scale(sc, sc, x0, cy)
            c.drawText(nameOf(e), x0 + ox, cy - (nameP.descent() + nameP.ascent()) / 2f, nameP)
            c.restore()
        }
    }
}
