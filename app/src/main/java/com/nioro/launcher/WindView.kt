package com.nioro.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.VelocityTracker
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Modo Zen: el inicio es un cielo abierto y tus apps flotan en él como hojas llevadas por el viento.
 * No hay cuadrícula, ni orden, ni lista: todo se mueve por un campo de viento con remolinos.
 *
 *  - Deslizar el dedo es una ráfaga: empuja las apps que encuentra a su paso y deja estelas de aire.
 *  - Mantener el dedo en un hueco abre todas las apps en un panal (o, si se elige en sus ajustes,
 *    levanta un remolino: las apps cercanas giran a su alrededor, lo siguen y al soltar salen despedidas).
 *  - Inclinar el móvil cambia hacia dónde sopla (solo el cambio: sostenerlo quieto no sopla).
 *  - Agitarlo levanta un torbellino que lo revuelve todo y despega las apps pegadas.
 *  - Un imán cerca del móvil (el sensor magnético lo nota) atrae las apps más cercanas a ese borde y
 *    se quedan pegadas allí, como imanes de nevera; se despegan con una ráfaga fuerte o agitando.
 *  - Cuando nadie lo toca, el viento amaina, las apps se posan, aparecen sus nombres y el dibujo se
 *    detiene (cero trabajo en reposo).
 *  - Desde el borde de abajo se abre el menú de apps (en panal); desde el de arriba, las notificaciones.
 */
class WindView(ctx: Context) : AppsView(ctx), SensorEventListener {
    override val iconArea: Int = S.IA_HOME

    companion object {
        private const val MAX = 72
        private const val STREAKS = 22
        private const val TRAIL = 10
        private const val DUST = 34
        private const val NONE = -1
        private const val LEFT = 0
        private const val TOP = 1
        private const val RIGHT = 2
        private const val BOTTOM = 3
    }

    // ---------------------------------------------------------------- Las apps (hojas)
    private val list = ArrayList<AppEntry>()
    private var n = 0
    private val px = FloatArray(MAX)
    private val py = FloatArray(MAX)
    private val vx = FloatArray(MAX)
    private val vy = FloatArray(MAX)
    private val ang = FloatArray(MAX)
    private val av = FloatArray(MAX)
    /** profundidad: 1 delante, 0,62 al fondo (más pequeñas, más lentas, más transparentes) */
    private val zz = FloatArray(MAX)
    private val ph = FloatArray(MAX)
    /** borde al que está pegada (o NONE) y su sitio en ese borde */
    private val edge = IntArray(MAX) { NONE }
    private val slot = IntArray(MAX)
    private val stickT = FloatArray(MAX)
    private var placed = false
    private var size = 0f

    // ---------------------------------------------------------------- Viento
    private var tNow = 0f
    private var lastFrame = 0L
    private var lastWake = 0L
    /** fuerza del viento general (1 despierto, 0 en calma) */
    private var amp = 0f
    private var tiltX = 0f
    private var tiltY = 0f
    private var parX = 0f
    private var parY = 0f
    // ráfagas del dedo: posición, dirección y vida
    private val gx = FloatArray(24)
    private val gy = FloatArray(24)
    private val gdx = FloatArray(24)
    private val gdy = FloatArray(24)
    private val gt = FloatArray(24)
    private var gNext = 0
    // remolino bajo el dedo
    private var vortex = false
    private var vxC = 0f
    private var vyC = 0f
    private var vPow = 0f
    private var tornado = 0f

    // ---------------------------------------------------------------- Imán
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var sensing = false
    private var baseBx = 0f
    private var baseBy = 0f
    private var baseBz = 0f
    private var baseReady = 0
    private var magnet = false
    private var magEdge = NONE
    private var magPow = 0f
    /** intensidad del campo de la Tierra en reposo (µT): girar el móvil no la cambia, un imán sí */
    private var baseMag = 0f
    private var lastAttract = 0L
    /** última vez que vibró el móvil por algo nuestro (el motor de vibración también es un imán) */
    private var lastBuzz = 0L
    // lecturas filtradas: un imán de verdad da un campo alto y estable; altavoces y vibración, oscilaciones
    private var fMag = 0f
    private var fAx = 0f
    private var fAy = 0f
    private var fAz = 0f
    /** cuántas lecturas seguidas lleva el campo alto y apuntando al mismo lado */
    private var hold = 0
    private var holdUx = 0f
    private var holdUy = 0f
    private var holdUz = 0f
    /** desde cuándo el campo está quieto con el imán "puesto" (para no quedarse enganchado) */
    private var steadySince = 0L
    private var steadyMag = 0f
    private var eventCount = 0
    private var peakRise = 0f
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    /** onda de choque al detectar el imán (1 -> 0) y destello del borde */
    private var shock = 0f
    private var shockEdge = NONE
    private var glow = 0f
    /** rebote de cada app al pegarse (1 -> 0) */
    private val clack = FloatArray(MAX)
    private var flow = 0f
    private var gBaseX = 0f
    private var gBaseY = 9.8f
    private var shakeT = 0L
    private var shakes = 0

    // ---------------------------------------------------------------- Dibujo
    private val sx = Array(STREAKS) { FloatArray(TRAIL) }
    private val sy = Array(STREAKS) { FloatArray(TRAIL) }
    private val sLife = FloatArray(STREAKS)
    private val sAge = FloatArray(STREAKS)
    private val sHead = IntArray(STREAKS)
    private val sCount = IntArray(STREAKS)
    private var sAcc = 0f
    private val dx = FloatArray(DUST)
    private val dy = FloatArray(DUST)
    private val dz = FloatArray(DUST)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val names = HashMap<String, String>()
    private val field = Path()
    private val tmp = RectF()
    private var rnd = java.util.Random(7)

    // ---------------------------------------------------------------- Toques
    private var vt: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downIdx = -1
    private var moved = false
    private var longFired = false
    private val longRun = Runnable {
        if (moved) return@Runnable
        val i = downIdx
        if (i in 0 until n) {
            longFired = true
            lift()
            listener?.onMenu(list[i], rectOf(i))
        } else if (S.i(S.ZW_HOLD) == 0) {
            // en un hueco: todas las apps en un panal
            longFired = true
            buzz(S.HE_LONG)
            listener?.onHoldEmpty()
        } else {
            // en un hueco: se levanta un remolino
            vortex = true
            vxC = lastX
            vyC = lastY
            vPow = 0f
            buzz(S.HE_LONG)
            wake()
        }
    }

    init {
        namePaint.color = Color.WHITE
        namePaint.textAlign = Paint.Align.CENTER
        namePaint.typeface = Typeface.create(Typeface.DEFAULT, 500, false)
        namePaint.setShadowLayer(dp(4f), 0f, dp(1f), 0xAA000000.toInt())
        shadowPaint.color = 0x33000000
        for (k in 0 until DUST) dz[k] = 0.3f + rnd.nextFloat() * 0.7f
    }

    // ================================================================ Datos
    override fun onDataChanged() {
        val all = shown
        list.clear()
        val seen = HashSet<String>()
        val stuck = Prefs.windStuck()
        // primero las pegadas (conservan su borde), luego las favoritas y, si se pide, todas
        for ((k, _) in stuck) {
            val e = AppRepo.get(k) ?: continue
            if (all.none { it.key == k }) continue
            if (seen.add(k)) list.add(e)
        }
        val everyone = S.i(S.ZW_APPS) == 1
        if (!everyone) {
            for (k in Prefs.dockKeys() + Prefs.homeKeys()) {
                if (k == HomeSlots.BLANK) continue
                val e = AppRepo.get(k) ?: continue
                if (seen.add(k)) list.add(e)
                if (list.size >= 28) break
            }
            if (list.size < 10) for (e in all) {
                if (seen.add(e.key)) list.add(e)
                if (list.size >= 12) break
            }
        } else {
            for (e in all) {
                if (seen.add(e.key)) list.add(e)
                if (list.size >= MAX) break
            }
        }
        val old = n
        n = min(list.size, MAX)
        for (i in 0 until n) {
            val st = stuck[list[i].key]
            edge[i] = st?.first ?: NONE
            slot[i] = st?.second ?: 0
        }
        if (old != n) placed = false
        names.clear()
        place()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        placed = false
        place()
    }

    override fun onImeChanged() {}

    private fun areaTop(): Float = insetTop
    private fun areaBottom(): Float = height - insetBottom

    /** primera colocación: al azar, sin que se monten unas sobre otras */
    private fun place() {
        if (width <= 0 || height <= 0 || n == 0) return
        size = dp(Prefs.iconDp.toFloat()) * 1.05f
        namePaint.textSize = dp(11.5f)
        if (placed) return
        placed = true
        rnd = java.util.Random(n * 31L + width)
        val l = dp(28f)
        val r = width - dp(28f)
        val t = areaTop() + dp(60f)
        val b = areaBottom() - dp(70f)
        for (i in 0 until n) {
            var bx = 0f
            var by = 0f
            var best = -1f
            repeat(18) {
                val x = l + rnd.nextFloat() * (r - l)
                val y = t + rnd.nextFloat() * max(1f, b - t)
                var d = Float.MAX_VALUE
                for (j in 0 until i) d = min(d, hypot(px[j] - x, py[j] - y))
                if (d > best) {
                    best = d
                    bx = x
                    by = y
                }
            }
            px[i] = bx
            py[i] = by
            vx[i] = 0f
            vy[i] = 0f
            ang[i] = (rnd.nextFloat() - 0.5f) * 0.5f
            av[i] = 0f
            zz[i] = 0.62f + rnd.nextFloat() * 0.38f
            ph[i] = rnd.nextFloat() * 6.28f
            stickT[i] = if (edge[i] != NONE) 1f else 0f
        }
        for (k in 0 until DUST) {
            dx[k] = rnd.nextFloat() * width
            dy[k] = areaTop() + rnd.nextFloat() * (areaBottom() - areaTop())
        }
    }

    // ================================================================ Sensores
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) startSensors() else stopSensors()
    }

    override fun onDetachedFromWindow() {
        stopSensors()
        super.onDetachedFromWindow()
    }

    private fun startSensors() {
        if (sensing) return
        sensing = true
        baseReady = 0
        try {
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, if (Compat.lowPower(context)) SensorManager.SENSOR_DELAY_NORMAL else SensorManager.SENSOR_DELAY_UI) }
            // el imán se nota antes con lecturas más seguidas (unas 50 por segundo)
            // imán a ritmo normal (unas 16 lecturas por segundo: antes 50) y apagado en modo ahorro
            if (S.b(S.ZW_MAGNET) && !Compat.lowPower(context)) sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        } catch (t: Throwable) {
        }
    }

    private fun stopSensors() {
        if (!sensing) return
        sensing = false
        try {
            sm.unregisterListener(this)
        } catch (t: Throwable) {
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(ev: SensorEvent) {
        if (ev.sensor.type == Sensor.TYPE_ACCELEROMETER) accel(ev.values) else magnetic(ev.values)
    }

    private fun accel(v: FloatArray) {
        // gravedad en coordenadas de la pantalla (x a la derecha, y hacia abajo)
        val gxs = -v[0]
        val gys = v[1]
        val mag = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        // agitar: dos sacudidas fuertes seguidas
        if (S.b(S.ZW_SHAKE) && abs(mag - 9.81f) > 7.5f) {
            val now = SystemClock.uptimeMillis()
            if (now - shakeT < 650L) shakes++ else shakes = 1
            shakeT = now
            if (shakes >= 2 && tornado < 0.2f) {
                shakes = 0
                startTornado()
            }
        }
        // solo cuenta el cambio de inclinación: la base se adapta en unos 3 segundos
        gBaseX += (gxs - gBaseX) * 0.02f
        gBaseY += (gys - gBaseY) * 0.02f
        val tx = (gxs - gBaseX)
        val ty = (gys - gBaseY)
        parX += (gxs / 9.81f - parX) * 0.1f
        parY += ((gys - 6.5f) / 9.81f - parY) * 0.1f
        if (!S.b(S.ZW_TILT)) return
        tiltX = tx
        tiltY = ty
        if (hypot(tx, ty) > 1.4f) wake()
    }

    private fun buzz(id: Int) {
        lastBuzz = SystemClock.uptimeMillis()
        Hx.fire(this, id)
    }

    /** umbral de subida del campo (µT) según la sensibilidad elegida */
    private fun threshold(): Float = when (S.i(S.ZW_MAG_SENS)) {
        0 -> 160f
        2 -> 70f
        else -> 105f
    }

    private fun magnetic(v: FloatArray) {
        val mag = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        val now = SystemClock.uptimeMillis()
        if (baseReady < 25) {
            // el primer medio segundo fija el campo normal (el de la Tierra y el de las piezas del móvil)
            val k = if (baseReady == 0) 1f else 0.15f
            baseBx += (v[0] - baseBx) * k
            baseBy += (v[1] - baseBy) * k
            baseBz += (v[2] - baseBz) * k
            baseMag += (mag - baseMag) * k
            fMag = mag
            fAx = 0f; fAy = 0f; fAz = 0f
            baseReady++
            return
        }
        // filtro de unas décimas de segundo: lo que oscila rápido (altavoz, vibración) se queda en nada
        val a = 0.18f
        fMag += (mag - fMag) * a
        fAx += ((v[0] - baseBx) - fAx) * a
        fAy += ((v[1] - baseBy) - fAy) * a
        fAz += ((v[2] - baseBz) - fAz) * a
        val anomaly = sqrt(fAx * fAx + fAy * fAy + fAz * fAz)
        val rise = fMag - baseMag
        // mientras suena algo o acabamos de vibrar, hace falta el doble (o no cuenta)
        val busyAudio = try { audio.isMusicActive || audio.mode != android.media.AudioManager.MODE_NORMAL } catch (t: Throwable) { false }
        val th = threshold() * (if (busyAudio) 2f else 1f)
        val muted = now - lastBuzz < 450L
        val strong = clamp01((max(rise, anomaly * 0.6f) - th * 0.6f) / 260f)
        if (!magnet) {
            magPow += (0f - magPow) * 0.2f
            val over = !muted && (rise > th || anomaly > th * 1.5f)
            if (over && anomaly > 1f) {
                val ux = fAx / anomaly
                val uy = fAy / anomaly
                val uz = fAz / anomaly
                // tiene que apuntar al mismo lado lectura tras lectura (un altavoz cambia de sentido sin parar)
                val same = hold == 0 || ux * holdUx + uy * holdUy + uz * holdUz > 0.85f
                if (same) {
                    hold++
                    holdUx = ux; holdUy = uy; holdUz = uz
                } else hold = 0
            } else hold = 0
            if (hold >= 8) {
                // ¡un imán de verdad! (unas 0,15 s de campo alto, estable y en la misma dirección)
                hold = 0
                magnet = true
                eventCount = 0
                peakRise = rise
                steadySince = now
                steadyMag = fMag
                magEdge = edgeOf(fAx, fAy)
                shock = 1f
                shockEdge = magEdge
                glow = 1f
                magPow = max(magPow, strong)
                buzz(S.HE_LONG)
                attractCapped(magEdge, 3 + (strong * 4f).toInt())
                lastAttract = now
            } else {
                // sin imán: la base sigue despacio al campo normal (girar el móvil cambia la dirección)
                baseBx += (v[0] - baseBx) * 0.02f
                baseBy += (v[1] - baseBy) * 0.02f
                baseBz += (v[2] - baseBz) * 0.02f
                if (abs(mag - baseMag) < th * 0.5f) baseMag += (mag - baseMag) * 0.02f
            }
        } else {
            magPow += (strong - magPow) * 0.3f
            glow = max(glow, magPow)
            if (rise < th * 0.35f && anomaly < th * 0.5f) {
                // el imán se fue
                magnet = false
            } else {
                // si el campo se queda quieto mucho rato, es el nuevo "normal" (el móvil se apoyó en algo
                // metálico, una funda con imán...): se toma como base y deja de atraer
                if (abs(fMag - steadyMag) > 25f) {
                    steadyMag = fMag
                    steadySince = now
                } else if (now - steadySince > 3500L) {
                    magnet = false
                    baseBx = v[0]; baseBy = v[1]; baseBz = v[2]
                    baseMag = mag
                    fAx = 0f; fAy = 0f; fAz = 0f
                    fMag = mag
                }
                if (magnet) {
                    val e = edgeOf(fAx, fAy)
                    if (e != magEdge && anomaly > th) {
                        // pasó a otro borde
                        magEdge = e
                        shock = 1f
                        shockEdge = e
                        glow = 1f
                        attractCapped(e, 2 + (strong * 3f).toInt())
                        lastAttract = now
                    } else if (now - lastAttract > 450L && rise > peakRise * 1.2f + 20f) {
                        // se acerca más: atrae alguna más
                        peakRise = rise
                        attractCapped(magEdge, 1 + (strong * 2f).toInt())
                        lastAttract = now
                    }
                }
            }
        }
        if (magnet || magPow > 0.03f) wake()
    }

    /** como mucho 10 apps por cada vez que se acerca un imán */
    private fun attractCapped(e: Int, count: Int) {
        val c = min(count, 10 - eventCount)
        if (c <= 0) return
        eventCount += c
        attract(e, c)
    }

    /** el borde hacia el que apunta la alteración del campo (x a la derecha, y hacia abajo en pantalla) */
    private fun edgeOf(ax: Float, ay: Float): Int {
        val sxs = ax
        val sys = -ay
        return if (abs(sxs) > abs(sys)) (if (sxs > 0f) RIGHT else LEFT) else (if (sys > 0f) BOTTOM else TOP)
    }

    /** las apps libres más cercanas a ese borde vuelan hacia él y se quedan pegadas */
    private fun attract(e: Int, count: Int) {
        var taken = 0
        for (i in 0 until n) if (edge[i] == e) taken++
        val cap = edgeCapacity(e)
        val want = min(count, cap - taken)
        if (want <= 0) return
        for (k in 0 until want) {
            var best = -1
            var bd = Float.MAX_VALUE
            for (i in 0 until n) {
                if (edge[i] != NONE) continue
                val d = when (e) {
                    LEFT -> px[i]
                    RIGHT -> width - px[i]
                    TOP -> py[i] - areaTop()
                    else -> areaBottom() - py[i]
                }
                if (d < bd) {
                    bd = d
                    best = i
                }
            }
            if (best < 0) break
            edge[best] = e
            slot[best] = freeSlot(e)
            stickT[best] = 0f
            // sale disparada hacia su sitio (el resorte la frena justo al llegar, con un golpe)
            slotPos(e, slot[best], slotTmp)
            val ddx = slotTmp[0] - px[best]
            val ddy = slotTmp[1] - py[best]
            val d = max(1f, hypot(ddx, ddy))
            val sp = dp(1500f) + d * 3f
            vx[best] = ddx / d * sp
            vy[best] = ddy / d * sp
            av[best] += (rnd.nextFloat() - 0.5f) * 14f
        }
        saveStuck()
        buzz(S.HE_DOCK)
        wake()
    }

    private fun edgeCapacity(e: Int): Int {
        val len = if (e == LEFT || e == RIGHT) areaBottom() - areaTop() - dp(140f) else width - dp(60f)
        return max(1, (len / (size * 1.25f)).toInt())
    }

    /** el primer sitio libre de un borde, desde el centro hacia fuera (0, 1, -1, 2, -2...) */
    private fun freeSlot(e: Int): Int {
        var k = 0
        while (k < 40) {
            val s = if (k % 2 == 0) k / 2 else -(k + 1) / 2
            var used = false
            for (i in 0 until n) if (edge[i] == e && slot[i] == s) used = true
            if (!used) return s
            k++
        }
        return 0
    }

    private fun slotPos(e: Int, s: Int, out: FloatArray) {
        val m = size * 0.62f + dp(6f)
        val step = size * 1.25f
        when (e) {
            LEFT -> { out[0] = m; out[1] = (areaTop() + areaBottom()) / 2f + s * step }
            RIGHT -> { out[0] = width - m; out[1] = (areaTop() + areaBottom()) / 2f + s * step }
            TOP -> { out[0] = width / 2f + s * step; out[1] = areaTop() + m }
            else -> { out[0] = width / 2f + s * step; out[1] = areaBottom() - m }
        }
    }

    private val slotTmp = FloatArray(2)

    private fun saveStuck() {
        val m = LinkedHashMap<String, Pair<Int, Int>>()
        for (i in 0 until n) if (edge[i] != NONE) m[list[i].key] = Pair(edge[i], slot[i])
        Prefs.setWindStuck(m)
    }

    private fun release(i: Int, kx: Float, ky: Float) {
        edge[i] = NONE
        vx[i] += kx
        vy[i] += ky
        av[i] += (rnd.nextFloat() - 0.5f) * 8f
    }

    private fun startTornado() {
        tornado = 1f
        var any = false
        for (i in 0 until n) if (edge[i] != NONE) {
            release(i, (width / 2f - px[i]) * 2f, (height / 2f - py[i]) * 2f)
            any = true
        }
        if (any) saveStuck()
        buzz(S.HE_PAGE)
        wake()
    }

    // ================================================================ Física
    private fun wake() {
        lastWake = SystemClock.uptimeMillis()
        ticker.kick()
    }

    /** campo de viento con remolinos: el rotacional de una función suave (no tiene "fuentes") */
    private fun curlX(x: Float, y: Float, t: Float): Float {
        val a = 0.0042f
        val b = 0.0037f
        return (cos(y * b - t * 0.21f) * b * sin(x * a + t * 0.33f) + 0.55f * 0.0061f * cos((x + y) * 0.0061f + t * 0.47f))
    }

    private fun curlY(x: Float, y: Float, t: Float): Float {
        val a = 0.0042f
        val b = 0.0037f
        return -(a * cos(x * a + t * 0.33f) * cos(y * b - t * 0.21f) + 0.55f * 0.0061f * cos((x + y) * 0.0061f + t * 0.47f))
    }

    /** viento en un punto (px/s): brisa con remolinos + inclinación + ráfagas + remolino del dedo */
    private val air = FloatArray(2)

    private fun airAt(x: Float, y: Float) {
        val k = dp(1f)
        val swirl = (40f + 120f * tornado) * k * amp
        var ax = curlX(x, y, tNow) * 240f * swirl + 22f * k * amp
        var ay = curlY(x, y, tNow) * 240f * swirl
        ax += tiltX * 55f * k
        ay += tiltY * 55f * k
        for (g in 0 until gx.size) {
            val life = gt[g]
            if (life <= 0f) continue
            val d2 = (x - gx[g]) * (x - gx[g]) + (y - gy[g]) * (y - gy[g])
            val r = dp(130f)
            val f = exp(-d2 / (r * r)) * life
            ax += gdx[g] * f
            ay += gdy[g] * f
        }
        if (vPow > 0.01f) {
            // remolino: gira alrededor del dedo y atrae un poco hacia dentro
            val ddx = x - vxC
            val ddy = y - vyC
            val d = max(dp(30f), hypot(ddx, ddy))
            val r = dp(210f)
            val f = vPow * exp(-(d * d) / (r * r) * 0.7f)
            val spin = 900f * k * f
            ax += (-ddy / d) * spin - (ddx / d) * spin * 0.35f
            ay += (ddx / d) * spin - (ddy / d) * spin * 0.35f
        }
        if (tornado > 0.01f) {
            val ddx = x - width / 2f
            val ddy = y - (areaTop() + areaBottom()) / 2f
            val d = max(dp(40f), hypot(ddx, ddy))
            val spin = 700f * k * tornado
            ax += (-ddy / d) * spin
            ay += (ddx / d) * spin
        }
        air[0] = ax
        air[1] = ay
    }

    // Zen: también con basurero (las apps se quedan quietas mientras se quitan)
    override val canRemove: Boolean get() = true
    private var wasRemoving = false

    override fun draw(c: Canvas) {
        super.draw(c)
        if (removeSp.value < 0.01f) return
        val s = size
        for (i in 0 until n) drawBadge(c, px[i] - s / 2f + dp(6f), py[i] - s / 2f + dp(6f))
        drawDone(c)
    }

    private fun zenBadgeHit(x: Float, y: Float): AppEntry? {
        var best = -1
        var bd = dp(26f)
        val s = size
        for (i in 0 until n) {
            val d = hypot(x - (px[i] - s / 2f + dp(6f)), y - (py[i] - s / 2f + dp(6f)))
            if (d < bd) {
                bd = d
                best = i
            }
        }
        return if (best >= 0) list[best] else null
    }

    override fun onFrame(dt0: Float): Boolean {
        // quitando apps el viento se para: así se aciertan los basureros
        if (removing) {
            wasRemoving = true
            invalidate()
            return false
        }
        if (wasRemoving) {
            wasRemoving = false
            wake()
        }
        val dt = dt0.coerceIn(0.001f, 0.05f)
        val now = SystemClock.uptimeMillis()
        tNow += dt
        val calm = (S.f(S.ZW_CALM) * 1000f).toLong()
        val awake = now - lastWake < calm || vortex || magnet
        amp += ((if (awake) 1f else 0f) - amp) * (1f - exp(-dt * (if (awake) 3f else 0.9f)))
        tornado = max(0f, tornado - dt * 0.45f)
        shock = max(0f, shock - dt * 1.6f)
        glow = max(if (magnet) magPow else 0f, glow - dt * 1.2f)
        if (!magnet) magPow = max(0f, magPow - dt * 0.8f)
        flow += dt * (0.6f + 2.4f * magPow)
        for (i in 0 until n) if (clack[i] > 0f) clack[i] = max(0f, clack[i] - dt * 3.2f)
        vPow = if (vortex) min(1f, vPow + dt * 1.6f) else max(0f, vPow - dt * 3f)
        for (g in 0 until gt.size) if (gt[g] > 0f) gt[g] = max(0f, gt[g] - dt * 1.7f)
        tiltX *= exp(-dt * 1.2f)
        tiltY *= exp(-dt * 1.2f)
        val top = areaTop()
        val bottom = areaBottom()
        var energy = 0f
        for (i in 0 until n) {
            if (edge[i] != NONE) {
                // pegada a un borde: va a su sitio con un resorte (y un pequeño temblor si el imán sigue)
                slotPos(edge[i], slot[i], slotTmp)
                // tiembla mientras el imán sigue cerca (más cuanto más fuerte)
                if (magPow > 0.05f) {
                    slotTmp[0] += sin(tNow * 47f + i) * dp(2.2f) * magPow
                    slotTmp[1] += cos(tNow * 53f + i * 1.7f) * dp(2.2f) * magPow
                }
                val k = 170f
                val d = 2f * sqrt(k) * 0.42f
                vx[i] += ((slotTmp[0] - px[i]) * k - vx[i] * d) * dt
                vy[i] += ((slotTmp[1] - py[i]) * k - vy[i] * d) * dt
                av[i] += (-ang[i] * 120f - av[i] * 12f) * dt
                if (stickT[i] < 1f && hypot(slotTmp[0] - px[i], slotTmp[1] - py[i]) < size * 0.35f) {
                    // ¡clac! llega a su sitio: golpe, rebote y vibración
                    stickT[i] = 1f
                    clack[i] = 1f
                    buzz(S.HE_DOCK)
                }
                if (stickT[i] < 1f) stickT[i] = min(0.99f, stickT[i] + dt)
            } else {
                airAt(px[i], py[i])
                // la hoja se deja llevar: cuanto más al fondo, más despacio
                val drag = 1.6f * (0.6f + 0.4f * zz[i])
                vx[i] += (air[0] * zz[i] - vx[i]) * drag * dt
                vy[i] += (air[1] * zz[i] - vy[i]) * drag * dt
                // con un imán cerca, todas las libres se ven atraídas hacia ese borde (y se inclinan hacia él)
                if (magPow > 0.03f && magEdge != NONE) {
                    val pull = dp(2600f) * magPow * magPow
                    when (magEdge) {
                        LEFT -> vx[i] -= pull * dt
                        RIGHT -> vx[i] += pull * dt
                        TOP -> vy[i] -= pull * dt
                        else -> vy[i] += pull * dt
                    }
                }
                // revoloteo: gira con el viento cruzado
                val want = (vx[i] / dp(400f)).coerceIn(-0.9f, 0.9f) + sin(tNow * 1.7f + ph[i]) * 0.12f * amp
                av[i] += ((want - ang[i]) * 9f - av[i] * 4f) * dt
                // paredes blandas arriba y abajo; a los lados el viento las saca y vuelven por el otro lado
                val m = size * 0.6f
                if (py[i] < top + m) vy[i] += (top + m - py[i]) * 30f * dt
                if (py[i] > bottom - m - dp(24f)) vy[i] -= (py[i] - (bottom - m - dp(24f))) * 30f * dt
                // con viento fuerte salen por un lado y entran por el otro; al amainar, vuelven dentro
                if (amp > 0.6f) {
                    if (px[i] < -m) px[i] = width + m * 0.8f
                    if (px[i] > width + m) px[i] = -m * 0.8f
                } else {
                    val wall = 30f * (1f - amp)
                    if (px[i] < m) vx[i] += (m - px[i]) * wall * dt
                    if (px[i] > width - m) vx[i] -= (px[i] - (width - m)) * wall * dt
                }
            }
            ang[i] += av[i] * dt
        }
        // que no se monten unas sobre otras
        val minD = size * 1.02f
        for (i in 0 until n) for (j in i + 1 until n) {
            val ddx = px[j] - px[i]
            val ddy = py[j] - py[i]
            val d2 = ddx * ddx + ddy * ddy
            if (d2 >= minD * minD || d2 < 0.01f) continue
            val d = sqrt(d2)
            val push = (minD - d) * 6f
            val ux = ddx / d
            val uy = ddy / d
            val fi = if (edge[i] != NONE) 0.15f else 1f
            val fj = if (edge[j] != NONE) 0.15f else 1f
            vx[i] -= ux * push * fi
            vy[i] -= uy * push * fi
            vx[j] += ux * push * fj
            vy[j] += uy * push * fj
        }
        for (i in 0 until n) {
            px[i] += vx[i] * dt
            py[i] += vy[i] * dt
            energy += abs(vx[i]) + abs(vy[i]) + abs(av[i]) * 40f
        }
        stepStreaks(dt)
        stepDust(dt)
        invalidate()
        // en calma y quietas (y todas dentro de la pantalla): se para el dibujo
        var outside = false
        for (i in 0 until n) if (edge[i] == NONE && (px[i] < size * 0.5f || px[i] > width - size * 0.5f)) outside = true
        val still = energy / max(1, n) < dp(3f) && !outside
        return amp > 0.01f || !still || vPow > 0f || tornado > 0f || anyGust() || magnet || shock > 0f || glow > 0.01f
    }

    private fun anyGust(): Boolean {
        for (g in gt) if (g > 0f) return true
        return false
    }

    private fun stepStreaks(dt: Float) {
        if (!S.b(S.ZW_STREAKS)) return
        // nacen más estelas cuanto más sopla
        sAcc += dt * (2f + 14f * amp + 30f * tornado + 18f * vPow)
        while (sAcc > 1f) {
            sAcc -= 1f
            var k = -1
            for (q in 0 until STREAKS) if (sLife[q] <= 0f) { k = q; break }
            if (k < 0) break
            sLife[k] = 1.1f + rnd.nextFloat() * 0.9f
            sAge[k] = 0f
            sHead[k] = 0
            sCount[k] = 1
            sx[k][0] = rnd.nextFloat() * width
            sy[k][0] = areaTop() + rnd.nextFloat() * (areaBottom() - areaTop())
        }
        for (k in 0 until STREAKS) {
            if (sLife[k] <= 0f) continue
            sAge[k] += dt
            if (sAge[k] >= sLife[k]) {
                sLife[k] = 0f
                continue
            }
            val h = sHead[k]
            airAt(sx[k][h], sy[k][h])
            val nh = (h + 1) % TRAIL
            sx[k][nh] = sx[k][h] + air[0] * dt * 1.6f
            sy[k][nh] = sy[k][h] + air[1] * dt * 1.6f
            sHead[k] = nh
            if (sCount[k] < TRAIL) sCount[k]++
        }
    }

    private fun stepDust(dt: Float) {
        for (k in 0 until DUST) {
            airAt(dx[k], dy[k])
            dx[k] += air[0] * dz[k] * dt * 1.2f
            dy[k] += (air[1] * dz[k] + dp(4f)) * dt * 1.2f
            if (dx[k] < -10f) dx[k] = width + 10f
            if (dx[k] > width + 10f) dx[k] = -10f
            if (dy[k] < areaTop()) dy[k] = areaBottom()
            if (dy[k] > areaBottom()) dy[k] = areaTop()
        }
    }

    // ================================================================ Dibujo
    override fun onDraw(c: Canvas) {
        val enter = clamp01(progress * 1.4f)
        val calmK = 1f - amp
        // polvo en el aire (más visible cuando sopla)
        val dustA = (90f * (0.25f + 0.75f * amp) * enter).toInt()
        if (dustA > 2) for (k in 0 until DUST) {
            dotPaint.color = Color.WHITE
            dotPaint.alpha = (dustA * dz[k]).toInt()
            c.drawCircle(dx[k] + parX * dp(14f) * dz[k], dy[k] + parY * dp(10f) * dz[k], dp(1.2f) + dz[k] * dp(1.3f), dotPaint)
        }
        // estelas de aire
        if (S.b(S.ZW_STREAKS)) for (k in 0 until STREAKS) {
            if (sLife[k] <= 0f || sCount[k] < 2) continue
            val life = sAge[k] / sLife[k]
            val fade = sin(PI.toFloat() * life)
            var prev = (sHead[k] - sCount[k] + 1 + TRAIL) % TRAIL
            for (q in 1 until sCount[k]) {
                val cur = (prev + 1) % TRAIL
                val w = q / sCount[k].toFloat()
                linePaint.color = Color.WHITE
                linePaint.alpha = (110f * fade * w * enter).toInt()
                linePaint.strokeWidth = dp(0.8f) + dp(1.4f) * w
                c.drawLine(sx[k][prev], sy[k][prev], sx[k][cur], sy[k][cur], linePaint)
                prev = cur
            }
        }
        // líneas del campo magnético mientras hay un imán cerca
        if ((magPow > 0.03f || glow > 0.02f || shock > 0f) && magEdge != NONE) drawField(c)
        // remolino bajo el dedo: anillos que giran
        if (vPow > 0.02f) {
            linePaint.color = Color.WHITE
            for (r in 1..3) {
                linePaint.alpha = (70f * vPow / r).toInt()
                linePaint.strokeWidth = dp(1.5f)
                val rad = dp(40f) * r + sin(tNow * 3f + r) * dp(6f)
                tmp.set(vxC - rad, vyC - rad, vxC + rad, vyC + rad)
                c.drawArc(tmp, (tNow * 160f * r) % 360f, 220f, false, linePaint)
            }
        }
        // las apps: las del fondo primero
        for (pass in 0..1) for (i in 0 until n) {
            val front = zz[i] > 0.81f || edge[i] != NONE
            if ((pass == 0) == front) continue
            val e = list[i]
            val z = if (edge[i] != NONE) 1f else zz[i]
            // al pegarse: se aplasta contra el borde y rebota
            val cl = clack[i]
            val s = size * (0.72f + 0.28f * z) * (1f + 0.22f * cl * sin(cl * 9.4f))
            val x = px[i] + if (edge[i] == NONE) parX * dp(22f) * (1f - z) else 0f
            val y = py[i] + if (edge[i] == NONE) parY * dp(16f) * (1f - z) else 0f
            val a = enter * (0.55f + 0.45f * z)
            // sombra suave en el "suelo", más lejos cuanto más alta va la hoja
            shadowPaint.alpha = (60f * a).toInt()
            c.drawOval(x - s * 0.36f, y + s * 0.52f, x + s * 0.36f, y + s * 0.64f, shadowPaint)
            c.save()
            c.rotate(Math.toDegrees(ang[i].toDouble()).toFloat(), x, y)
            drawIcon(c, e, x, y, s, a)
            c.restore()
            // en calma aparecen los nombres
            if (S.b(S.ZW_LABELS) && calmK > 0.2f && edge[i] == NONE) {
                val n0 = names.getOrPut(e.key) { TextUtils.ellipsize(e.label, namePaint, size * 1.6f, TextUtils.TruncateAt.END).toString() }
                namePaint.alpha = (255f * a * clamp01((calmK - 0.2f) * 1.6f)).toInt()
                c.drawText(n0, x, y + s * 0.5f + dp(15f), namePaint)
            }
        }
    }

    private fun drawField(c: Canvas) {
        val top = areaTop()
        val bottom = areaBottom()
        val p = max(magPow, glow * 0.8f)
        val e = magEdge
        val vertical = e == LEFT || e == RIGHT
        // destello del borde: una franja azulada que late
        val gw = dp(70f) * (0.4f + 0.6f * p)
        dotPaint.color = 0xFF8EC5FF.toInt()
        for (k in 0 until 6) {
            dotPaint.alpha = (34f * p * (1f - k / 6f) * (0.8f + 0.2f * sin(tNow * 9f))).toInt()
            val w = gw * (k + 1) / 6f
            when (e) {
                LEFT -> c.drawRect(0f, top, w, bottom, dotPaint)
                RIGHT -> c.drawRect(width - w, top, width.toFloat(), bottom, dotPaint)
                TOP -> c.drawRect(0f, top, width.toFloat(), top + w, dotPaint)
                else -> c.drawRect(0f, bottom - w, width.toFloat(), bottom, dotPaint)
            }
        }
        // líneas de campo: arcos que salen del borde y vuelven, con chispas que corren por ellas
        val cxE = if (e == LEFT) 0f else width.toFloat()
        val cyE = if (e == TOP) top else bottom
        val mid = if (vertical) (top + bottom) / 2f else width / 2f
        for (k in -5..5) {
            field.reset()
            val wob = sin(tNow * 6f + k) * dp(10f) * p
            val reach = dp(110f) + abs(k) * dp(40f) * (0.6f + 0.4f * p)
            val spread = dp(34f) * k
            val dir = if (e == LEFT || e == TOP) 1f else -1f
            if (vertical) {
                field.moveTo(cxE, mid + spread - dp(14f))
                field.quadTo(cxE + dir * (reach + wob), mid + spread * 1.6f, cxE, mid + spread + dp(14f) + spread * 0.8f)
            } else {
                field.moveTo(mid + spread - dp(14f), cyE)
                field.quadTo(mid + spread * 1.6f, cyE + dir * (reach + wob), mid + spread + dp(14f) + spread * 0.8f, cyE)
            }
            val fade = 1f - abs(k) / 6.5f
            linePaint.color = 0xFFB9D8FF.toInt()
            linePaint.strokeWidth = dp(1.2f) + dp(1.8f) * p
            linePaint.alpha = (230f * p * fade).toInt()
            c.drawPath(field, linePaint)
            // chispa que recorre la línea
            val t = ((flow + k * 0.13f) % 1f + 1f) % 1f
            val omt = 1f - t
            val sx0: Float
            val sy0: Float
            if (vertical) {
                val x0 = cxE; val y0 = mid + spread - dp(14f)
                val x1 = cxE + dir * (reach + wob); val y1 = mid + spread * 1.6f
                val x2 = cxE; val y2 = mid + spread + dp(14f) + spread * 0.8f
                sx0 = omt * omt * x0 + 2f * omt * t * x1 + t * t * x2
                sy0 = omt * omt * y0 + 2f * omt * t * y1 + t * t * y2
            } else {
                val x0 = mid + spread - dp(14f); val y0 = cyE
                val x1 = mid + spread * 1.6f; val y1 = cyE + dir * (reach + wob)
                val x2 = mid + spread + dp(14f) + spread * 0.8f; val y2 = cyE
                sx0 = omt * omt * x0 + 2f * omt * t * x1 + t * t * x2
                sy0 = omt * omt * y0 + 2f * omt * t * y1 + t * t * y2
            }
            dotPaint.color = Color.WHITE
            dotPaint.alpha = (255f * p * fade).toInt()
            c.drawCircle(sx0, sy0, dp(2.2f) + dp(1.6f) * p, dotPaint)
        }
        // onda de choque al detectar el imán
        if (shock > 0f && shockEdge != NONE) {
            val r = dp(40f) + (1f - shock) * dp(520f)
            linePaint.color = Color.WHITE
            linePaint.strokeWidth = dp(3f) * shock + dp(1f)
            linePaint.alpha = (200f * shock).toInt()
            val ox = when (shockEdge) { LEFT -> 0f; RIGHT -> width.toFloat(); else -> width / 2f }
            val oy = when (shockEdge) { TOP -> top; BOTTOM -> bottom; else -> (top + bottom) / 2f }
            c.drawCircle(ox, oy, r, linePaint)
            linePaint.alpha = (110f * shock).toInt()
            c.drawCircle(ox, oy, r * 0.72f, linePaint)
        }
    }

    private fun rectOf(i: Int): RectF {
        val s = size
        return RectF(px[i] - s / 2f, py[i] - s / 2f, px[i] + s / 2f, py[i] + s / 2f)
    }

    private fun hit(x: Float, y: Float): Int {
        // de delante hacia atrás
        var best = -1
        var bz = -1f
        for (i in 0 until n) {
            val r = size * 0.62f
            if (abs(x - px[i]) < r && abs(y - py[i]) < r) {
                val z = if (edge[i] != NONE) 2f else zz[i]
                if (z > bz) {
                    bz = z
                    best = i
                }
            }
        }
        return best
    }

    override fun onOpen() {
        // al volver al inicio, una brisa entra por un lado y lo despierta todo
        val side = if (rnd.nextBoolean()) 1f else -1f
        for (g in 0 until 4) {
            val k = gNext
            gNext = (gNext + 1) % gx.size
            gx[k] = if (side > 0) 0f else width.toFloat()
            gy[k] = areaTop() + (areaBottom() - areaTop()) * (g + 0.5f) / 4f
            gdx[k] = side * dp(260f)
            gdy[k] = 0f
            gt[k] = 0.8f
        }
        wake()
    }

    // ================================================================ Toques
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val x = ev.x
        val y = ev.y
        if (removing) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = x
                    downY = y
                }
                MotionEvent.ACTION_UP -> if (abs(x - downX) < slop * 2f && abs(y - downY) < slop * 2f) removeTap(x, y, zenBadgeHit(x, y))
            }
            return true
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // los bordes de arriba y de abajo siguen siendo del inicio (notificaciones y menú de apps)
                if (y < areaTop() + dp(36f) || y > areaBottom() - dp(48f)) return false
                listener?.onTouchStart()
                lastBuzz = SystemClock.uptimeMillis()
                vt?.recycle()
                vt = VelocityTracker.obtain()
                vt?.addMovement(ev)
                downX = x
                downY = y
                lastX = x
                lastY = y
                moved = false
                longFired = false
                vortex = false
                downIdx = hit(x, y)
                if (downIdx >= 0) press(list[downIdx])
                uiHandler.removeCallbacks(longRun)
                uiHandler.postDelayed(longRun, longMs)
                wake()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(ev)
                if (!moved && (abs(x - downX) > slop || abs(y - downY) > slop)) {
                    moved = true
                    if (!vortex) uiHandler.removeCallbacks(longRun)
                    unpress()
                }
                if (vortex) {
                    // el remolino sigue al dedo
                    vxC = x
                    vyC = y
                } else if (moved) {
                    // ráfaga: el aire sigue al dedo y empuja lo que encuentra
                    vt?.computeCurrentVelocity(1000)
                    val fvx = (vt?.xVelocity ?: 0f).coerceIn(-dp(3000f), dp(3000f))
                    val fvy = (vt?.yVelocity ?: 0f).coerceIn(-dp(3000f), dp(3000f))
                    if (hypot(x - lastX, y - lastY) > dp(14f)) {
                        val k = gNext
                        gNext = (gNext + 1) % gx.size
                        gx[k] = x
                        gy[k] = y
                        gdx[k] = fvx * 0.55f
                        gdy[k] = fvy * 0.55f
                        gt[k] = 1f
                        // una ráfaga fuerte despega las apps pegadas por las que pasa
                        val sp = hypot(fvx, fvy)
                        if (sp > dp(1400f)) {
                            var any = false
                            for (i in 0 until n) if (edge[i] != NONE && hypot(px[i] - x, py[i] - y) < size) {
                                release(i, fvx * 0.6f, fvy * 0.6f)
                                any = true
                            }
                            if (any) {
                                saveStuck()
                                buzz(S.HE_ICON)
                            }
                        }
                        lastX = x
                        lastY = y
                    }
                }
                wake()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                uiHandler.removeCallbacks(longRun)
                vt?.recycle()
                vt = null
                unpress()
                val i = downIdx
                downIdx = -1
                if (vortex) {
                    // el remolino se deshace y suelta las apps hacia fuera
                    vortex = false
                    for (j in 0 until n) {
                        if (edge[j] != NONE) continue
                        val ddx = px[j] - vxC
                        val ddy = py[j] - vyC
                        val d = max(dp(20f), hypot(ddx, ddy))
                        if (d < dp(260f)) {
                            vx[j] += ddx / d * dp(380f) * vPow
                            vy[j] += ddy / d * dp(380f) * vPow
                        }
                    }
                } else if (ev.actionMasked == MotionEvent.ACTION_UP && !moved && !longFired && i in 0 until n) {
                    listener?.onLaunch(list[i], rectOf(i))
                } else if (ev.actionMasked == MotionEvent.ACTION_UP && !moved && !longFired && i < 0) {
                    // un toque en el aire: un soplido corto desde ahí
                    val k = gNext
                    gNext = (gNext + 1) % gx.size
                    gx[k] = x
                    gy[k] = y
                    val a = rnd.nextFloat() * 2f * PI.toFloat()
                    gdx[k] = cos(a) * dp(320f)
                    gdy[k] = sin(a) * dp(320f)
                    gt[k] = 0.7f
                }
                wake()
                return true
            }
        }
        return true
    }
}
