package com.nioro.launcher

import android.Manifest
import android.content.Intent
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.provider.AlarmClock
import android.provider.Settings
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * El panel de Nioro Box: páginas de 12 × 6 que se deslizan, cada widget en su tarjeta.
 * Mantener pulsado = modo edición (mover, cambiar tamaño, añadir o quitar widgets y páginas).
 * Pantalla de noche, atenuado sin tocar y protección OLED como en PhoneBox.
 */
class BoxView(private val act: BoxCtl) : View(act.act), SensorEventListener {
    var pages: ArrayList<Box.Page> = Box.loadPages(act.act)
        private set
    private val wd = BoxWidgets(this)
    private val ticker = Ticker { frame() }
    private val pageX = ticker.add(SpringValue(0f)).also { it.tune(240f, 0.92f) }
    private val dimP = ticker.add(SpringValue(0f)).also { it.tune(40f, 1f) }
    private val sheetP = ticker.add(SpringValue(0f)).also { it.tune(320f, 0.88f) }
    var cur = 0
        private set

    // ---------------------------------------------------------------- Colores y medidas
    var accent = 0xFF8B5CF6.toInt()
        private set
    val textMain = 0xFFF1EFF8.toInt()
    val textSub = 0xA6E6E3F0.toInt()
    val textDim = 0x70E6E3F0
    var look = 0
        private set
    var radius = 0f
        private set
    var pad = 0f
        private set
    var ts = 1f
        private set
    private var gap = 0f
    private val area = RectF()
    /** la pantalla es más alta que ancha: rejilla vertical de 6 columnas (con su propia colocación) */
    private var portrait = false
    private var gc = Box.COLS
    private var gr = Box.ROWS
    private var cw = 1f
    private var ch = 1f
    private var cutL = 0
    private var cutT = 0
    private var cutR = 0
    private var cutB = 0
    private var settingsVer = -1

    // ---------------------------------------------------------------- Hora y textos (se rehacen una vez por segundo)
    val cal: Calendar = Calendar.getInstance()
    var now = System.currentTimeMillis()
        private set
    var frameNow = 0L
        private set
    var is24 = true
        private set
    var hm = ""
        private set
    var ss = ""
        private set
    var dateLong = ""
        private set
    var statusLine = ""
        private set
    var wPre = ""
        private set
    var wHour = ""
        private set
    var wMin = ""
        private set
    var wAfter = ""
        private set
    var moonAge = 0.0
        private set
    var moonName = ""
        private set
    var quote: Pair<String, String> = Pair("", "")
        private set
    var noteParas: List<String> = emptyList()
        private set
    private var noteSrc: String? = null
    var monthOff = 0
        private set
    var timerDoneAt = 0L
        private set
    var breatheStart = 0L
        private set
    private var lastMinute = -1

    // ---------------------------------------------------------------- Zonas táctiles de los widgets
    private val hmax = 256
    private val hitRects = Array(hmax) { RectF() }
    private val hitCodes = IntArray(hmax)
    private val hitArgs = IntArray(hmax)
    private var hitN = 0
    private var recording = false
    private var hdx = 0f
    private var hdy = 0f

    fun hit(l: Float, t: Float, r: Float, b: Float, code: Int, arg: Int = 0) {
        if (!recording || hitN >= hmax) return
        hitRects[hitN].set(l + hdx, t + hdy, r + hdx, b + hdy)
        hitCodes[hitN] = code
        hitArgs[hitN] = arg
        hitN++
    }

    fun hit(r: RectF, code: Int, arg: Int = 0) = hit(r.left, r.top, r.right, r.bottom, code, arg)

    private fun findHit(x: Float, y: Float): Int {
        for (i in hitN - 1 downTo 0) if (hitRects[i].contains(x, y)) return i
        return -1
    }

    // ---------------------------------------------------------------- Estado del panel
    var editing = false
        private set
    private var sheet = 0
    private var addX = -1
    private var addY = -1
    private var dimmed = false
    private var nightOn = false
    private var peek = false
    private var peekUntil = 0L
    private var nightPos = 0
    private var shiftX = 0f
    private var shiftY = 0f
    private var lastTouch = SystemClock.uptimeMillis()
    private var active = false
    private var tickN = 0

    // ---------------------------------------------------------------- Pinturas
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(5f)), 0f)
    }
    private val bgPaint = Paint()
    private var bgShader: Shader? = null
    private var glowShader: Shader? = null
    private val rr = RectF()
    private val rr2 = RectF()
    private val templatePages = Box.TEMPLATES.map { it.build() }

    private companion object {
        /** desplazamientos de la protección OLED (dp), uno cada 2 minutos */
        val SHIFT = floatArrayOf(0f, 0f, 2f, 1f, -1f, 2f, -2f, -1f, 1f, -2f, 2f, -2f, -2f, 2f, 0f, 1f)
        /** dónde se pone el reloj de noche (fracciones de la pantalla), uno cada 2 minutos */
        val NIGHT_POS = floatArrayOf(0.5f, 0.45f, 0.36f, 0.36f, 0.64f, 0.58f, 0.4f, 0.62f, 0.6f, 0.36f, 0.5f, 0.55f)
        val HOURS_W = arrayOf("doce", "una", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez", "once")
        val EDIT_LABELS = arrayOf("+ Widget", "+ Página", "Quitar página", "Ajustes", "Listo")
        const val SYNODIC = 29.530588853
    }

    init {
        isClickable = true
        isHapticFeedbackEnabled = true
    }

    // ================================================================ Ciclo de vida
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            onTick()
            val n = System.currentTimeMillis()
            postDelayed(this, 1000L - n % 1000L + 10L)
        }
    }
    private var fastOn = false
    private val fast = object : Runnable {
        override fun run() {
            if (active && needFast()) {
                invalidate()
                postDelayed(this, 100L)
            } else fastOn = false
        }
    }

    fun resume() {
        active = true
        val ctx = context
        if (dimmed) {
            dimmed = false
            dimP.snap(0f)
        }
        act.setBrightness(if (nightOn && !peek) 0.01f else -1f)
        refreshPerms()
        BoxData.onChange = { onData() }
        BoxData.resetSampling()
        BoxData.sample(ctx)
        BoxData.refreshAlarm(ctx)
        BoxData.refreshWeather(ctx)
        BoxData.refreshCalendar(ctx, true)
        BoxData.startMedia(ctx)
        BoxData.rebuildNotis()
        refreshExtra(true)
        if (anyHas("toggles")) BoxData.startTorchWatch(ctx)
        lastTouch = SystemClock.uptimeMillis()
        lastMinute = -1
        onTick()
        removeCallbacks(tick)
        post(tick)
        updateSensors()
        kickFast()
    }

    fun pause() {
        active = false
        BoxData.onChange = null
        BoxData.stopMedia()
        BoxData.stopTorchWatch(context)
        photoOpen = false
        photoP.snap(0f)
        removeCallbacks(tick)
        removeCallbacks(fast)
        removeCallbacks(longPress)
        fastOn = false
        ticker.stop()
        updateSensors()
        BoxData.save()
    }

    private fun onData() {
        if (!active) return
        invalidate()
        kickFast()
    }

    private fun needFast(): Boolean = active && !(nightOn && !peek) && BoxData.swRunning() && pageHas("stopwatch")

    private fun kickFast() {
        if (!fastOn && needFast()) {
            fastOn = true
            postDelayed(fast, 100L)
        }
    }

    /** ¿hay en esta página algo que cambia cada segundo? (como pantalla de inicio, si no, se redibuja por minutos) */
    private fun needEverySecond(): Boolean {
        if (!act.homeMode) return true
        val p = pages.getOrNull(cur) ?: return false
        for (it in p.items) when (it.type) {
            "clock" -> if (S.b(S.BX_SECONDS)) return true
            "analog", "timer", "stopwatch", "focus", "media", "net", "ram", "world" -> return true
        }
        return BoxData.timerEnd > 0L || BoxData.focusEnd > 0L
    }

    private fun pageHas(t: String): Boolean {
        val p = pages.getOrNull(cur) ?: return false
        for (it in p.items) if (it.type == t) return true
        return false
    }

    private fun breathing(): Boolean = active && breatheStart > 0L && !dimmed && !(nightOn && !peek) && pageHas("breathe")

    private fun frame(): Boolean {
        val more = sheetFling()
        invalidate()
        return breathing() || more
    }

    // ================================================================ Reloj del panel (una vez por segundo)
    private fun onTick() {
        tickN++
        now = System.currentTimeMillis()
        cal.timeInMillis = now
        val ctx = context
        // memoria, red y almacenamiento solo si la página los enseña (antes se medían siempre)
        if (tickN % 2 == 0 && (pageHas("ram") || pageHas("net") || pageHas("storage"))) BoxData.sample(ctx)
        // preguntar por los permisos cuesta: cada 5 s basta (y al volver, en resume)
        if (tickN % 5 == 0) refreshPerms()
        if (tickN % 30 == 1) refreshExtra(false)
        if (BoxData.photos.size > 1 && !photoOpen && pageHas("photos") &&
            now - BoxData.photoChanged > S.i(S.BX_PHOTO_SECS) * 1000L) BoxData.nextPhoto(ctx)
        if (tickN % 30 == 1) {
            BoxData.refreshAlarm(ctx)
            BoxData.refreshWeather(ctx)
            BoxData.refreshCalendar(ctx)
        }
        BoxData.newDay()
        // temporizador y pomodoro terminados
        if (BoxData.timerEnd > 0L && now >= BoxData.timerEnd) {
            BoxData.timerEnd = 0L
            BoxData.timerLeft = 0L
            BoxData.save()
            timerDoneAt = now
            act.alert("Temporizador terminado")
        }
        if (BoxData.focusEnd > 0L && now >= BoxData.focusEnd) {
            val wasBreak = BoxData.focusBreak
            BoxData.focusSkip(true)
            act.alert(if (wasBreak) "Descanso terminado: ¡a por otra!" else "Sesión completada: toca descansar")
        }
        if (breatheStart > 0L && now - breatheStart > 180_000L) breatheStart = 0L
        updateClockStrings()
        val t = SystemClock.uptimeMillis()
        if (monthOff != 0 && t - lastTouch > 60_000L) monthOff = 0
        // pantalla de noche (por luz o por horario)
        if (darkSince > 0L && t - darkSince > 15_000L) dark = true
        if (brightSince > 0L && t - brightSince > 4_000L) dark = false
        val wantNight = if (act.homeMode) false else when (S.i(S.BX_NIGHT)) {
            1 -> dark
            2 -> inSchedule()
            else -> false
        }
        if (wantNight != nightOn) setNight(wantNight)
        if (peek && now > peekUntil) {
            peek = false
            act.setBrightness(0.01f)
            updateSensors()
        }
        // atenuar si nadie lo toca
        val dimMin = S.i(S.BX_DIM)
        if (!act.homeMode && !dimmed && !nightOn && dimMin > 0 && !editing && sheet == 0 && t - lastTouch > dimMin * 60_000L) {
            dimmed = true
            dimP.to(1f)
            ticker.kick()
            act.setBrightness(0.04f)
            updateSensors()
        }
        val hb = S.i(S.BX_HOMEBACK)
        if (hb > 0 && cur != 0 && !editing && sheet == 0 && t - lastTouch > hb * 60_000L) goPage(0)
        // protección OLED: unos píxeles cada 2 minutos
        if (S.b(S.BX_SHIFT) && !act.homeMode) {
            val k = ((now / 120_000L) % (SHIFT.size / 2)).toInt()
            shiftX = dp(SHIFT[k * 2])
            shiftY = dp(SHIFT[k * 2 + 1])
        } else {
            shiftX = 0f
            shiftY = 0f
        }
        nightPos = ((now / 120_000L) % (NIGHT_POS.size / 2)).toInt()
        // redibujar cada segundo solo si algo de la página cambia cada segundo; si no, al cambiar el minuto
        val sec0 = cal.get(Calendar.SECOND) == 0
        if (nightOn && !peek) {
            if (sec0) invalidate()
        } else if (sec0 || editing || needEverySecond()) invalidate()
        kickFast()
    }

    /** ¿hay permiso de notificaciones, calendario y ubicación? (preguntarlo cuesta: una vez por segundo) */
    var notiOk = false
        private set
    var calOk = false
        private set

    var photosOk = false
        private set
    var contactsOk = false
        private set
    var usageOk = false
        private set
    var wifiOn = false
        private set
    var ringerNormal = true
        private set

    private fun refreshPerms() {
        val ctx = context
        val n = BoxData.notiOk(ctx)
        if (n && !notiOk && active) {
            BoxData.startMedia(ctx)
            BoxData.rebuildNotis()
        }
        notiOk = n
        calOk = BoxData.calOk(ctx)
        val ph = BoxData.photosOk(ctx)
        if (ph && !photosOk && active) BoxData.refreshPhotos(ctx, true)
        photosOk = ph
        val co = BoxData.contactsOk(ctx)
        if (co && !contactsOk && active) BoxData.refreshContacts(ctx, true)
        contactsOk = co
        val us = if (anyHas("screentime")) BoxData.usageOk(ctx) else usageOk
        if (us && !usageOk && active) BoxData.refreshUsage(ctx, true)
        usageOk = us
        if (anyHas("toggles")) {
            wifiOn = BoxData.wifiOn(ctx)
            ringerNormal = BoxData.ringerNormal(ctx)
        }
    }

    /** ¿algún widget de este tipo en alguna página? (para no pedir datos que nadie muestra) */
    private fun anyHas(t: String): Boolean {
        for (p in pages) for (it in p.items) if (it.type == t) return true
        return false
    }

    private fun refreshExtra(force: Boolean) {
        val ctx = context
        if (anyHas("photos")) BoxData.refreshPhotos(ctx, force)
        if (anyHas("contacts")) BoxData.refreshContacts(ctx, force)
        if (anyHas("screentime")) BoxData.refreshUsage(ctx, force)
        if (anyHas("currency")) BoxData.refreshFx(ctx)
        if (anyHas("news")) BoxData.refreshNews(ctx)
    }

    private fun inSchedule(): Boolean {
        val from = S.i(S.BX_NIGHT_FROM)
        val to = S.i(S.BX_NIGHT_TO)
        val h = cal.get(Calendar.HOUR_OF_DAY)
        return when {
            from == to -> false
            from < to -> h in from until to
            else -> h >= from || h < to
        }
    }

    private fun updateClockStrings() {
        is24 = DateFormat.is24HourFormat(context)
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        hm = if (is24) BoxWidgets.two(h) + ":" + BoxWidgets.two(m)
        else BoxWidgets.NUMS[if (h % 12 == 0) 12 else h % 12] + ":" + BoxWidgets.two(m)
        ss = BoxWidgets.two(cal.get(Calendar.SECOND))
        val lvl = BoxData.batLevel
        val sb = StringBuilder()
        if (lvl >= 0) sb.append(lvl).append(" %")
        if (BoxData.batFull) sb.append(" · Cargada") else if (BoxData.batPlugged) sb.append(" · Cargando")
        if (BoxData.alarmAt > 0L && BoxData.alarmAt - now < 24 * 3_600_000L) {
            val ac = Calendar.getInstance()
            ac.timeInMillis = BoxData.alarmAt
            val ah = ac.get(Calendar.HOUR_OF_DAY)
            sb.append(" · Alarma ").append(if (is24) BoxWidgets.two(ah) else BoxWidgets.NUMS[if (ah % 12 == 0) 12 else ah % 12])
                .append(':').append(BoxWidgets.two(ac.get(Calendar.MINUTE)))
        }
        statusLine = sb.toString()
        val key = h * 60 + m
        if (key == lastMinute) return
        lastMinute = key
        val d = BoxWidgets.dow(cal)
        dateLong = BoxWidgets.DOW_LONG[d] + " " + cal.get(Calendar.DAY_OF_MONTH) + " de " + BoxWidgets.MONTHS[cal.get(Calendar.MONTH)]
        wordClock(h, m, d)
        var age = ((now - 947_182_440_000L) / 86_400_000.0) % SYNODIC
        if (age < 0) age += SYNODIC
        moonAge = age
        moonName = when {
            age < 1.84 -> "Luna nueva"
            age < 5.53 -> "Luna creciente"
            age < 9.22 -> "Cuarto creciente"
            age < 12.91 -> "Gibosa creciente"
            age < 16.61 -> "Luna llena"
            age < 20.30 -> "Gibosa menguante"
            age < 23.99 -> "Cuarto menguante"
            age < 27.68 -> "Luna menguante"
            else -> "Luna nueva"
        }
        quote = BoxData.quote()
        if (noteSrc != BoxData.note) {
            noteSrc = BoxData.note
            noteParas = BoxData.note.split('\n')
        }
    }

    /** «son las» «dos» «y media» · «de la tarde · sábado 7 de noviembre» */
    private fun wordClock(h24: Int, m: Int, dow: Int) {
        var m5 = (m + 2) / 5 * 5
        var h = h24
        if (m5 == 60) {
            m5 = 0
            h = (h + 1) % 24
        }
        val shown = if (m5 > 30) (h + 1) % 24 else h
        wPre = if (shown % 12 == 1) "es la" else "son las"
        wHour = HOURS_W[shown % 12]
        wMin = when (m5) {
            0 -> "en punto"
            5 -> "y cinco"
            10 -> "y diez"
            15 -> "y cuarto"
            20 -> "y veinte"
            25 -> "y veinticinco"
            30 -> "y media"
            35 -> "menos veinticinco"
            40 -> "menos veinte"
            45 -> "menos cuarto"
            50 -> "menos diez"
            else -> "menos cinco"
        }
        val period = when (shown) {
            in 0..5 -> "de la madrugada"
            in 6..11 -> "de la mañana"
            in 12..13 -> "del mediodía"
            in 14..20 -> "de la tarde"
            else -> "de la noche"
        }
        wAfter = period + " · " + BoxWidgets.DOW_LONG[dow].lowercase() + " " + cal.get(Calendar.DAY_OF_MONTH) +
            " de " + BoxWidgets.MONTHS[cal.get(Calendar.MONTH)]
    }

    // ================================================================ Medidas
    private fun applySettings() {
        settingsVer = S.version
        accent = S.col(S.BX_ACCENT, S.col(S.L_ACCENT, 0xFF8B5CF6.toInt()))
        look = S.i(S.BX_LOOK)
        bgShader = null
        layoutGrid()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        bgShader = null
        layoutGrid()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val cut = insets.displayCutout
        // el agujero de la cámara está en un lado: se deja el mismo margen en el otro para que quede centrado
        val side = max(cut?.safeInsetLeft ?: 0, cut?.safeInsetRight ?: 0)
        val vert = max(cut?.safeInsetTop ?: 0, cut?.safeInsetBottom ?: 0)
        cutL = side
        cutR = side
        cutT = vert
        cutB = vert
        if (act.homeMode) {
            // como pantalla de inicio se ven la barra de estado y la de navegación
            val (top, bottom) = Compat.bars(insets)
            cutT = max(cutT, top)
            cutB = max(cutB, bottom)
            // girado (para editar), la barra de navegación puede quedar a un lado
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val sb = insets.getInsets(WindowInsets.Type.systemBars())
                val sides = max(sb.left, sb.right)
                cutL = max(cutL, sides)
                cutR = max(cutR, sides)
            }
        }
        layoutGrid()
        invalidate()
        return insets
    }

    private val occ = Array(64) { BooleanArray(6) }
    private val sorted = ArrayList<Box.Item>()

    /**
     * En vertical los widgets se recolocan en 6 columnas, en orden de lectura: los anchos pasan a
     * pantalla completa (6) o media (3) y la altura se limita a 4 filas. Cada página guarda sus filas.
     */
    private fun relayoutPortrait() {
        for (p in pages) {
            var maxRows = 0
            for (row in occ) java.util.Arrays.fill(row, false)
            sorted.clear()
            // primero los que tienen colocación propia en vertical (editada a mano)
            for (it in p.items) {
                if (it.pw <= 0) continue
                val w = it.pw.coerceIn(1, 6)
                val h = it.ph.coerceIn(1, 16)
                val x = it.px.coerceIn(0, 6 - w)
                val y = it.py.coerceAtLeast(0)
                if (y + h <= occ.size && free(x, y, w, h)) {
                    for (yy in y until y + h) for (xx in x until x + w) occ[yy][xx] = true
                    it.gx = x
                    it.gy = y
                    it.gw = w
                    it.gh = h
                    maxRows = max(maxRows, y + h)
                } else sorted.add(it)
            }
            // el resto, en orden de lectura, donde quepa
            for (it in p.items) if (it.pw <= 0) sorted.add(it)
            sorted.sortWith(Comparator { a, b -> if (a.y != b.y) a.y - b.y else a.x - b.x })
            for (it in sorted) {
                val w = if (it.w >= 6) 6 else 3
                val h = min(it.h, 4)
                var placed = false
                var y = 0
                while (!placed && y + h <= occ.size) {
                    for (x in 0..6 - w) {
                        if (free(x, y, w, h)) {
                            for (yy in y until y + h) for (xx in x until x + w) occ[yy][xx] = true
                            it.gx = x
                            it.gy = y
                            it.gw = w
                            it.gh = h
                            placed = true
                            maxRows = max(maxRows, y + h)
                            break
                        }
                    }
                    y++
                }
                if (!placed) it.gw = 0
            }
            p.rows = max(12, maxRows)
        }
    }

    /** ¿cabe [it] en (x, y, w, h) de la cuadrícula que se ve ahora (horizontal o vertical)? */
    private fun fitsG(p: Box.Page, it: Box.Item?, x: Int, y: Int, w: Int, h: Int, maxRows: Int = gr): Boolean {
        if (x < 0 || y < 0 || x + w > gc || y + h > maxRows) return false
        for (o in p.items) {
            if (o === it || o.gw <= 0) continue
            if (x < o.gx + o.gw && o.gx < x + w && y < o.gy + o.gh && o.gy < y + h) return false
        }
        return true
    }

    /** al editar en vertical la colocación automática pasa a ser la propia (y desde ahí se retoca) */
    private fun freezePortrait() {
        for (p in pages) for (it in p.items) if (it.pw <= 0 && it.gw > 0) {
            it.px = it.gx
            it.py = it.gy
            it.pw = it.gw
            it.ph = it.gh
        }
    }

    /** sitio en vertical para un widget nuevo: donde tocaste si cabe, si no el primer hueco */
    private fun placePortrait(p: Box.Page, it: Box.Item, prefX: Int, prefY: Int) {
        val k = Box.kind(it.type)
        val w = min(k.w, 6).coerceAtLeast(min(k.minW, 6))
        val h = min(k.h, 4).coerceAtLeast(k.minH)
        val limit = 40
        if (prefX >= 0 && prefY >= 0) {
            for (y in prefY downTo max(0, prefY - h + 1)) for (x in min(prefX, 6 - w) downTo max(0, prefX - w + 1)) {
                if (fitsG(p, null, x, y, w, h, limit)) {
                    it.px = x; it.py = y; it.pw = w; it.ph = h
                    return
                }
            }
        }
        for (y in 0..limit - h) for (x in 0..6 - w) {
            if (fitsG(p, null, x, y, w, h, limit)) {
                it.px = x; it.py = y; it.pw = w; it.ph = h
                return
            }
        }
    }

    private fun free(x: Int, y: Int, w: Int, h: Int): Boolean {
        for (yy in y until y + h) for (xx in x until x + w) if (occ[yy][xx]) return false
        return true
    }

    private fun layoutGrid() {
        val W = width.toFloat()
        val H = height.toFloat()
        if (W <= 0f || H <= 0f) return
        val port = H > W
        portrait = port
        if (port) {
            gc = 6
            relayoutPortrait()
            gr = pages.getOrNull(cur)?.rows ?: 12
        } else {
            gc = Box.COLS
            gr = Box.ROWS
            for (p in pages) p.rows = Box.ROWS
            for (p in pages) for (it in p.items) {
                it.gx = it.x
                it.gy = it.y
                it.gw = it.w
                it.gh = it.h
            }
        }
        gap = when (look) {
            1 -> dp(10f)
            2 -> dp(6f)
            4 -> 0f
            else -> dp(8f)
        }
        radius = when (look) {
            1 -> dp(24f)
            2 -> dp(6f)
            4 -> 0f
            else -> dp(16f)
        }
        val margin = dp(10f)
        val dotsH = dp(16f)
        // en vertical la barra de edición lleva dos filas de botones
        val barH = if (!editing) 0f else if (port) dp(92f) else dp(50f)
        area.set(cutL + margin, cutT + margin + barH, W - cutR - margin, H - cutB - dotsH - margin * 0.3f)
        cw = (area.width() + gap) / gc
        ch = (area.height() + gap) / gr
        ts = (min(cw, ch) / dp(64f)).coerceIn(0.8f, 1.5f)
        pad = dp(13f) * ts.coerceAtMost(1.2f)
    }

    fun rectOf(it: Box.Item, out: RectF) {
        out.set(area.left + it.gx * cw, area.top + it.gy * ch,
            area.left + (it.gx + it.gw) * cw - gap, area.top + (it.gy + it.gh) * ch - gap)
    }

    // ================================================================ Dibujo
    private fun drawBg(c: Canvas) {
        if (bgShader == null) {
            val top: Int
            val bot: Int
            val glowA: Float
            when (S.i(S.BX_BG)) {
                1 -> {
                    top = 0xFF000000.toInt(); bot = 0xFF000000.toInt(); glowA = 0f
                }
                2 -> {
                    top = 0xFF0B1330.toInt(); bot = 0xFF04070F.toInt(); glowA = 0.10f
                }
                3 -> {
                    top = 0xFF17191D.toInt(); bot = 0xFF0B0C0E.toInt(); glowA = 0.05f
                }
                else -> {
                    top = 0xFF140E20.toInt(); bot = 0xFF07060C.toInt(); glowA = 0.14f
                }
            }
            bgShader = LinearGradient(0f, 0f, 0f, height.toFloat(), top, bot, Shader.TileMode.CLAMP)
            glowShader = if (glowA > 0f) RadialGradient(width * 0.12f, height * 0.05f, max(width, height) * 0.75f,
                (accent and 0x00FFFFFF) or ((glowA * 255f).toInt() shl 24), accent and 0x00FFFFFF, Shader.TileMode.CLAMP) else null
        }
        bgPaint.shader = bgShader
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        val g = glowShader
        if (g != null) {
            bgPaint.shader = g
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        }
        bgPaint.shader = null
    }

    override fun onDraw(c: Canvas) {
        if (S.version != settingsVer) applySettings()
        now = System.currentTimeMillis()
        frameNow = now
        cal.timeInMillis = now
        if (nightOn && !peek) {
            c.drawColor(0xFF000000.toInt())
            drawNight(c)
            return
        }
        // con una hoja abierta (añadir widget, nueva página) el panel de detrás se graba una vez y se
        // reutiliza: al desplazar la hoja solo se redibuja ella (antes, todos los widgets en cada fotograma)
        val frozen = sheet != 0 && sheetP.value > 0.98f && c.isHardwareAccelerated && !photoOpen && photoP.value <= 0.005f
        if (frozen) {
            if (!panelNodeOk || panelNodeW != width || panelNodeH != height) {
                panelNode.setPosition(0, 0, width, height)
                val rc = panelNode.beginRecording(width, height)
                try {
                    drawPanel(rc)
                } finally {
                    panelNode.endRecording()
                }
                panelNodeOk = true
                panelNodeW = width
                panelNodeH = height
            }
            c.drawRenderNode(panelNode)
        } else {
            panelNodeOk = false
            drawPanel(c)
        }
        val d = dimP.value
        if (d > 0.005f) {
            fill.color = ((d.coerceIn(0f, 1f) * 0.8f * 255f).toInt() shl 24)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        }
        if (sheet != 0) drawSheet(c)
        if (photoP.value > 0.005f || photoOpen) drawPhoto(c)
    }

    private val panelNode = android.graphics.RenderNode("panel")
    private var panelNodeOk = false
    private var panelNodeW = 0
    private var panelNodeH = 0

    /** el panel: fondo, páginas con sus widgets, puntos, pulsación y barra de edición */
    private fun drawPanel(c: Canvas) {
        drawBg(c)
        hitN = 0
        val sx = if (editing) 0f else shiftX
        val sy = if (editing) 0f else shiftY
        c.save()
        c.translate(sx, sy)
        val px = pageX.value
        val W = width.toFloat()
        val first = floor(px).toInt()
        for (i in first..first + 1) {
            if (i < 0 || i >= pages.size) continue
            val off = (i - px) * W
            if (abs(off) >= W) continue
            c.save()
            c.translate(off, 0f)
            recording = !editing && sheet == 0 && i == cur && abs(px - cur) < 0.02f
            hdx = off + sx
            hdy = sy
            drawPage(c, pages[i], i == cur)
            c.restore()
        }
        recording = false
        drawDots(c)
        c.restore()
        if (pressIdx >= 0) {
            val r = pressRect
            val rad = min(radius.coerceAtLeast(dp(10f)), min(r.width(), r.height()) / 2f)
            fill.color = 0x16FFFFFF
            c.drawRoundRect(r, rad, rad, fill)
        }
        if (editing) drawEditBar(c)
    }

    private fun drawPage(c: Canvas, p: Box.Page, current: Boolean) {
        if (p.rows != gr) {
            gr = p.rows
            ch = (area.height() + gap) / gr
        }
        if (look == 4 && p.items.isNotEmpty()) {
            fill.color = 0x0DFFFFFF
            c.drawRoundRect(area, dp(18f), dp(18f), fill)
        }
        if (editing && current) {
            // los huecos libres de la cuadrícula de 12 × 6 (tócalos para añadir un widget ahí)
            fill.color = 0x0CFFFFFF
            for (y in 0 until gr) for (x in 0 until gc) {
                if (!fitsG(p, null, x, y, 1, 1)) continue
                rr.set(area.left + x * cw, area.top + y * ch, area.left + (x + 1) * cw - max(gap, dp(4f)), area.top + (y + 1) * ch - max(gap, dp(4f)))
                c.drawRoundRect(rr, dp(8f), dp(8f), fill)
            }
        }
        val drag = if (editing && current && dragMode == 1 && moved) dragItem else null
        for (it in p.items) {
            if (it.gw == 0 || it === drag) continue
            rectOf(it, rr)
            wd.draw(c, it, rr)
            if (editing && current) {
                fill.color = 0x59000000
                c.drawRoundRect(rr, radius, radius, fill)
                drawEditDecor(c, rr)
            }
        }
        if (drag != null) {
            // dónde caería y el widget siguiendo al dedo
            rr.set(area.left + dragTX * cw, area.top + dragTY * ch, area.left + (dragTX + drag.gw) * cw - gap, area.top + (dragTY + drag.gh) * ch - gap)
            fill.color = if (dragOk) 0x2234D399 else 0x22F87171
            c.drawRoundRect(rr, radius, radius, fill)
            dash.color = if (dragOk) 0xFF34D399.toInt() else 0xFFF87171.toInt()
            c.drawRoundRect(rr, radius, radius, dash)
            rectOf(drag, rr2)
            rr.set(dragL, dragT, dragL + rr2.width(), dragT + rr2.height())
            fill.color = 0x55000000
            c.drawRoundRect(rr, radius, radius, fill)
            wd.draw(c, drag, rr)
        }
        if (p.items.isEmpty() && !editing) {
            wd.text(c, "Página vacía", area.centerX(), area.centerY(), dp(16f), textSub, 500, 1)
            wd.text(c, "Mantén pulsado para añadir widgets", area.centerX(), area.centerY() + dp(24f), dp(13f), textDim, 400, 1)
        }
    }

    private fun drawEditDecor(c: Canvas, r: RectF) {
        dash.color = (accent and 0x00FFFFFF) or 0xC0000000.toInt()
        c.drawRoundRect(r, radius, radius, dash)
        val br = dp(11f)
        // quitar
        fill.color = 0xFFEF4444.toInt()
        val xx = r.left + br * 0.9f
        val xy = r.top + br * 0.9f
        c.drawCircle(xx, xy, br, fill)
        line.color = 0xFFFFFFFF.toInt()
        line.strokeWidth = dp(2f)
        c.drawLine(xx - br * 0.38f, xy - br * 0.38f, xx + br * 0.38f, xy + br * 0.38f, line)
        c.drawLine(xx + br * 0.38f, xy - br * 0.38f, xx - br * 0.38f, xy + br * 0.38f, line)
        // cambiar de tamaño
        fill.color = accent
        val hx = r.right - br * 0.9f
        val hy = r.bottom - br * 0.9f
        c.drawCircle(hx, hy, br, fill)
        c.drawLine(hx - br * 0.4f, hy + br * 0.4f, hx + br * 0.4f, hy - br * 0.4f, line)
        c.drawLine(hx + br * 0.4f, hy - br * 0.4f, hx + br * 0.4f, hy, line)
        c.drawLine(hx + br * 0.4f, hy - br * 0.4f, hx, hy - br * 0.4f, line)
        c.drawLine(hx - br * 0.4f, hy + br * 0.4f, hx - br * 0.4f, hy, line)
        c.drawLine(hx - br * 0.4f, hy + br * 0.4f, hx, hy + br * 0.4f, line)
    }

    private fun drawDots(c: Canvas) {
        val n = pages.size
        if (n <= 1) return
        val y = area.bottom + (height - cutB - area.bottom) * 0.5f
        val g = dp(10f)
        val total = (n - 1) * g + dp(12f)
        var x = area.centerX() - total / 2f
        val px = pageX.value
        for (i in 0 until n) {
            val f = 1f - min(1f, abs(i - px))
            val w = lerp(dp(5f), dp(16f), f)
            rr.set(x, y - dp(2.5f), x + w, y + dp(2.5f))
            fill.color = blend(0x40FFFFFF, 0xE6FFFFFF.toInt(), f)
            c.drawRoundRect(rr, dp(2.5f), dp(2.5f), fill)
            x += w + g - dp(5f)
        }
    }

    private fun drawNight(c: Canvas) {
        val base = when (S.i(S.BX_NIGHT_COLOR)) {
            1 -> 0x80FFB020.toInt()
            2 -> 0x5CFFFFFF
            else -> 0x8CFF453A.toInt()
        }
        val sub = (base and 0x00FFFFFF) or 0x45000000
        val W = width.toFloat()
        val H = height.toFloat()
        val big = min(W, H) * 0.26f
        val cx = W * NIGHT_POS[nightPos * 2]
        val cy = H * NIGHT_POS[nightPos * 2 + 1]
        wd.text(c, hm, cx, cy + big * 0.36f, big, base, 200, 1)
        var s = dateLong
        if (BoxData.alarmAt > 0L && BoxData.alarmAt - now < 24 * 3_600_000L) {
            val ac = Calendar.getInstance()
            ac.timeInMillis = BoxData.alarmAt
            s += " · Alarma " + BoxWidgets.two(ac.get(Calendar.HOUR_OF_DAY)) + ":" + BoxWidgets.two(ac.get(Calendar.MINUTE))
        }
        wd.text(c, s, cx, cy + big * 0.36f + dp(26f), dp(15f), sub, 400, 1)
    }

    // ---- barra del modo edición
    private val editBtn = Array(EDIT_LABELS.size) { RectF() }
    private var editBtnN = 0
    private var editPress = -1

    private fun drawEditBar(c: Canvas) {
        val sz = dp(13f)
        val h = dp(34f)
        val y = cutT + dp(10f)
        if (portrait) {
            // en vertical no caben en una fila: arriba añadir/quitar, debajo la página, Ajustes y Listo
            val g = dp(8f)
            val w1 = (area.width() - g * 2f) / 3f
            for (i in 0..2) editBtn[i].set(area.left + i * (w1 + g), y, area.left + i * (w1 + g) + w1, y + h)
            val y2 = y + h + g
            var x = area.right
            for (i in EDIT_LABELS.size - 1 downTo 3) {
                val tw = wd.measure(EDIT_LABELS[i], sz, 600) + dp(28f)
                editBtn[i].set(x - tw, y2, x, y2 + h)
                x -= tw + g
            }
            val lbl = "Página " + (cur + 1) + " de " + pages.size + " · arrastra para mover"
            wd.text(c, wd.fit(lbl, x - area.left - dp(4f), sz, 500), area.left + dp(4f), y2 + h / 2f + sz * 0.36f, sz, textSub, 500)
        } else {
            val lbl = "Página " + (cur + 1) + " de " + pages.size + " · mantén y arrastra para mover"
            var x = area.right
            for (i in EDIT_LABELS.indices.reversed()) {
                val tw = wd.measure(EDIT_LABELS[i], sz, 600) + dp(28f)
                editBtn[i].set(x - tw, y, x, y + h)
                x -= tw + dp(8f)
            }
            wd.text(c, wd.fit(lbl, x - area.left - dp(8f), sz, 500), area.left + dp(4f), y + h / 2f + sz * 0.36f, sz, textSub, 500)
        }
        editBtnN = EDIT_LABELS.size
        for (i in EDIT_LABELS.indices) {
            val r = editBtn[i]
            fill.color = when {
                i == EDIT_LABELS.size - 1 -> accent
                i == 2 -> 0x33EF4444
                else -> 0x1FFFFFFF
            }
            c.drawRoundRect(r, h / 2f, h / 2f, fill)
            if (i == editPress) {
                fill.color = 0x22FFFFFF
                c.drawRoundRect(r, h / 2f, h / 2f, fill)
            }
            wd.text(c, wd.fit(EDIT_LABELS[i], r.width() - dp(12f), sz, 600), r.centerX(), r.centerY() + sz * 0.36f, sz, 0xFFFFFFFF.toInt(), 600, 1)
        }
    }

    // ---- hojas: añadir widget y nueva página
    private val sheetR = RectF()
    private val closeR = RectF()
    private val sheetRects = Array(64) { RectF() }
    private val sheetArgs = IntArray(64)
    private var sheetN = 0
    /** las hojas se desplazan con el dedo (la lista de widgets ya no se encoge para caber) */
    private var sheetScroll = 0f
    private var sheetScroll0 = 0f
    private var sheetMax = 0f
    private val sheetClip = RectF()
    /** inercia: al soltar, la hoja sigue con la velocidad del dedo y frena sola */
    private var sheetVel = 0f
    private var sheetLastT = 0L

    private fun sheetFling(): Boolean {
        if (sheetVel == 0f) return false
        if (sheet == 0) {
            sheetVel = 0f
            return false
        }
        val t = android.os.SystemClock.uptimeMillis()
        val dt = ((t - sheetLastT) / 1000f).coerceIn(0.001f, 0.05f)
        sheetLastT = t
        sheetScroll += sheetVel * dt
        sheetVel *= kotlin.math.exp(-4.2f * dt)
        if (sheetScroll <= 0f || sheetScroll >= sheetMax) {
            sheetScroll = sheetScroll.coerceIn(0f, sheetMax)
            sheetVel = 0f
        }
        if (abs(sheetVel) < dp(20f)) sheetVel = 0f
        return sheetVel != 0f
    }

    private fun drawSheet(c: Canvas) {
        val a = sheetP.value.coerceIn(0f, 1f)
        fill.color = ((0.62f * a * 255f).toInt() shl 24)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        sheetR.set(cutL + dp(22f), cutT + dp(16f), width - cutR - dp(22f), height - cutB - dp(16f))
        c.save()
        c.translate(0f, (1f - a) * dp(28f))
        fill.color = blend(0xFF1A1524.toInt(), 0xFF000000.toInt(), 1f - a)
        c.drawRoundRect(sheetR, dp(22f), dp(22f), fill)
        val p = dp(20f)
        val tsz = dp(17f)
        wd.text(c, if (sheet == 1) "Añadir un widget" else "Nueva página: elige una plantilla", sheetR.left + p, sheetR.top + p + tsz * 0.8f, tsz, textMain, 600)
        closeR.set(sheetR.right - p - dp(34f), sheetR.top + p - dp(8f), sheetR.right - p + dp(4f), sheetR.top + p + dp(30f))
        fill.color = 0x1FFFFFFF
        c.drawCircle(closeR.centerX(), closeR.centerY(), dp(16f), fill)
        line.color = textMain
        line.strokeWidth = dp(2f)
        val k = dp(5.5f)
        c.drawLine(closeR.centerX() - k, closeR.centerY() - k, closeR.centerX() + k, closeR.centerY() + k, line)
        c.drawLine(closeR.centerX() + k, closeR.centerY() - k, closeR.centerX() - k, closeR.centerY() + k, line)
        val top = sheetR.top + p + tsz * 1.9f
        sheetClip.set(sheetR.left, top - dp(6f), sheetR.right, sheetR.bottom - dp(8f))
        // contenido: tamaño cómodo y, si no cabe, se desplaza (en vez de achicarse)
        val sz = if (portrait) dp(16f) else dp(15f)
        val end = if (sheet == 1) palette(c, top, p, sz, false) else templates(c, top, p, false)
        sheetMax = max(0f, end + p * 0.5f - sheetClip.bottom)
        sheetScroll = sheetScroll.coerceIn(0f, sheetMax)
        c.save()
        c.clipRect(sheetClip)
        c.translate(0f, -sheetScroll)
        if (sheet == 1) palette(c, top, p, sz, true) else templates(c, top, p, true)
        c.restore()
        if (sheetMax > 0f) {
            // barra de desplazamiento fina a la derecha
            val vis = sheetClip.height()
            val bh = max(dp(28f), vis * vis / (vis + sheetMax))
            val by = sheetClip.top + (vis - bh) * (sheetScroll / sheetMax)
            rr.set(sheetR.right - dp(7f), by, sheetR.right - dp(4f), by + bh)
            fill.color = 0x40FFFFFF
            c.drawRoundRect(rr, dp(2f), dp(2f), fill)
        }
        c.restore()
    }

    /** chips de widgets por categoría; devuelve la y final (con draw = false solo mide) */
    private fun palette(c: Canvas, top: Float, p: Float, sz: Float, draw: Boolean): Float {
        val l = sheetR.left + p
        val r = sheetR.right - p
        var y = top
        val chipH = sz * 2.5f
        val g = sz * 0.6f
        if (draw) sheetN = 0
        for (cat in Box.CATS.indices) {
            y += sz
            if (draw) wd.text(c, Box.CATS[cat].uppercase(), l, y, sz * 0.82f, textDim, 700, 0, 0.1f)
            y += sz * 0.7f
            var x = l
            for ((i, k) in Box.KINDS.withIndex()) {
                if (k.cat != cat) continue
                val w = wd.measure(k.name, sz, 500) + sz * 2.8f
                if (x + w > r && x > l) {
                    x = l
                    y += chipH + g
                }
                if (draw) {
                    rr.set(x, y, x + w, y + chipH)
                    fill.color = 0x16FFFFFF
                    c.drawRoundRect(rr, chipH / 2f, chipH / 2f, fill)
                    fill.color = k.color
                    c.drawCircle(x + sz * 1.1f, y + chipH / 2f, sz * 0.3f, fill)
                    wd.text(c, k.name, x + sz * 1.8f, y + chipH / 2f + sz * 0.36f, sz, textMain, 500)
                    if (sheetN < sheetRects.size) {
                        // en coordenadas de pantalla (la hoja está desplazada)
                        sheetRects[sheetN].set(rr.left, rr.top - sheetScroll, rr.right, rr.bottom - sheetScroll)
                        sheetArgs[sheetN] = i
                        sheetN++
                    }
                }
                x += w + g
            }
            y += chipH + g * 0.4f
        }
        return y
    }

    /** tarjetas de plantillas; devuelve la y final (con draw = false solo mide) */
    private fun templates(c: Canvas, top: Float, p: Float, draw: Boolean): Float {
        val n = Box.TEMPLATES.size
        val cols = if (sheetR.width() > sheetR.height() * 1.3f) 4 else 2
        val rows = (n + cols - 1) / cols
        val g = dp(12f)
        val cwid = (sheetR.width() - p * 2 - g * (cols - 1)) / cols
        // tarjetas de un tamaño legible: si no caben todas, la hoja se desplaza
        val chgt = max(dp(118f), (sheetR.bottom - p * 0.8f - top - g * (rows - 1)) / rows)
        if (!draw) return top + rows * chgt + (rows - 1) * g
        val nameSz = min(dp(14.5f), chgt * 0.14f)
        sheetN = 0
        for (i in 0 until n) {
            val t = Box.TEMPLATES[i]
            val col = i % cols
            val row = i / cols
            val l = sheetR.left + p + col * (cwid + g)
            val tt = top + row * (chgt + g)
            rr.set(l, tt, l + cwid, tt + chgt)
            fill.color = 0x12FFFFFF
            c.drawRoundRect(rr, dp(14f), dp(14f), fill)
            if (sheetN < sheetRects.size) {
                sheetRects[sheetN].set(rr.left, rr.top - sheetScroll, rr.right, rr.bottom - sheetScroll)
                sheetArgs[sheetN] = i
                sheetN++
            }
            // miniatura de la página
            val pl = l + dp(10f)
            val pt = tt + dp(10f)
            val pr = l + cwid - dp(10f)
            val pb = tt + chgt - nameSz * 3.2f
            if (pb - pt > dp(12f)) {
                val pcw = (pr - pl) / Box.COLS
                val pch = (pb - pt) / Box.ROWS
                for (it in templatePages[i].items) {
                    rr2.set(pl + it.x * pcw + dp(1.5f), pt + it.y * pch + dp(1.5f), pl + (it.x + it.w) * pcw - dp(1.5f), pt + (it.y + it.h) * pch - dp(1.5f))
                    fill.color = (Box.kind(it.type).color and 0x00FFFFFF) or 0x55000000
                    c.drawRoundRect(rr2, dp(4f), dp(4f), fill)
                }
                if (templatePages[i].items.isEmpty()) {
                    rr2.set(pl, pt, pr, pb)
                    dash.color = 0x40FFFFFF
                    c.drawRoundRect(rr2, dp(6f), dp(6f), dash)
                }
            }
            wd.text(c, wd.fit(t.name, cwid - dp(20f), nameSz, 600), l + dp(10f), tt + chgt - nameSz * 1.7f, nameSz, textMain, 600)
            wd.text(c, wd.fit(t.desc, cwid - dp(20f), nameSz * 0.82f, 400), l + dp(10f), tt + chgt - nameSz * 0.55f, nameSz * 0.82f, textDim, 400)
        }
        return top + rows * chgt + (rows - 1) * g
    }

    fun openSheet(kind: Int, x: Int = -1, y: Int = -1) {
        sheet = kind
        addX = x
        addY = y
        sheetScroll = 0f
        sheetP.snap(0f)
        sheetP.to(1f)
        ticker.kick()
        invalidate()
    }

    fun closeSheet() {
        if (sheet == 0) return
        sheet = 0
        sheetP.snap(0f)
        invalidate()
    }

    private fun sheetTap(x: Float, y: Float) {
        if (!sheetR.contains(x, y) || closeR.contains(x, y)) {
            closeSheet()
            return
        }
        if (!sheetClip.contains(x, y)) return
        for (i in 0 until sheetN) if (sheetRects[i].contains(x, y)) {
            Hx.fire(this, S.HE_SETTING)
            if (sheet == 1) addWidget(Box.KINDS[sheetArgs[i]].id) else addPage(Box.TEMPLATES[sheetArgs[i]])
            return
        }
    }

    // ================================================================ Páginas y widgets
    private fun save() {
        Box.savePages(context, pages)
        layoutGrid()
        invalidate()
    }

    fun goPage(i: Int) {
        val t = i.coerceIn(0, max(0, pages.size - 1))
        if (t != cur) Hx.fire(this, S.HE_PAGE)
        cur = t
        monthOff = 0
        pageX.to(t.toFloat())
        ticker.kick()
        kickFast()
        invalidate()
    }

    private fun addWidget(type: String) {
        val p = pages.getOrNull(cur) ?: return
        // en vertical el hueco tocado es de la cuadrícula vertical: en horizontal va donde quepa
        var it = Box.place(p, type, if (portrait) -1 else addX, if (portrait) -1 else addY)
        closeSheet()
        // como pantalla de inicio (en vertical) manda la colocación vertical: aunque la horizontal esté llena, se añade
        if (it == null && portrait) {
            val k = Box.kind(type)
            it = Box.Item(type, 0, 0, k.minW, k.minH)
        }
        if (it == null) {
            act.toast("No cabe en esta página: haz hueco o crea otra página")
            return
        }
        if (portrait) placePortrait(p, it, addX, addY)
        p.items.add(it)
        save()
    }

    private fun addPage(t: Box.Template) {
        closeSheet()
        pages.add(cur + 1, t.build())
        save()
        // editando en vertical, la página nueva también queda con su colocación vertical fija
        if (editing && portrait) freezePortrait()
        goPage(cur + 1)
    }

    private fun removePage() {
        if (pages.size <= 1) {
            act.toast("Tiene que quedar al menos una página")
            return
        }
        val name = pages[cur].name
        act.confirm("¿Quitar la página «$name» con todos sus widgets?") {
            pages.removeAt(cur)
            cur = cur.coerceAtMost(pages.size - 1)
            pageX.snap(cur.toFloat())
            save()
        }
    }

    fun enterEdit() {
        if (editing || (nightOn && !peek)) return
        editing = true
        Hx.fire(this, S.HE_LONG)
        act.applyOrientation()
        layoutGrid()
        if (portrait) freezePortrait()
        invalidate()
    }

    fun exitEdit() {
        if (!editing) return
        editing = false
        dragItem = null
        dragMode = 0
        closeSheet()
        Box.savePages(context, pages)
        act.applyOrientation()
        layoutGrid()
        invalidate()
    }

    /** botón Atrás: cierra la hoja o sale del modo edición; false = cerrar el panel */
    fun back(): Boolean {
        if (photoOpen) {
            closePhoto()
            return true
        }
        if (sheet != 0) {
            closeSheet()
            return true
        }
        if (editing) {
            exitEdit()
            return true
        }
        return false
    }

    fun volume(dir: Int) {
        touched()
        if (wake()) return
        goPage(cur + dir)
    }

    // ================================================================ Atenuado, noche y sensores
    private fun touched() {
        lastTouch = SystemClock.uptimeMillis()
    }

    /** enciende el panel si estaba atenuado o de noche; true = este toque solo despierta */
    private fun wake(): Boolean {
        var was = false
        if (dimmed) {
            dimmed = false
            dimP.to(0f)
            ticker.kick()
            act.setBrightness(-1f)
            was = true
        }
        if (nightOn && !peek) {
            peek = true
            peekUntil = System.currentTimeMillis() + 20_000L
            act.setBrightness(-1f)
            was = true
        }
        if (was) {
            updateSensors()
            invalidate()
        }
        return was
    }

    /** para avisos (temporizador): el panel se enciende */
    fun wakeUp() {
        touched()
        wake()
    }

    private fun setNight(on: Boolean) {
        nightOn = on
        peek = false
        if (on) {
            exitEdit()
            closeSheet()
            dimmed = false
            dimP.snap(0f)
            act.setBrightness(0.01f)
        } else act.setBrightness(if (dimmed) 0.04f else -1f)
        updateSensors()
        invalidate()
    }

    private val sm: SensorManager? = act.act.getSystemService(SensorManager::class.java)
    private var lightOn = false
    private var proxOn = false
    private var dark = false
    private var darkSince = 0L
    private var brightSince = 0L
    private var near = false

    private fun updateSensors() {
        val m = sm ?: return
        // como pantalla de inicio no hay pantalla de noche: el sensor de luz no hace falta
        val wantLight = active && !act.homeMode && S.i(S.BX_NIGHT) == 1
        if (wantLight != lightOn) {
            val s = m.getDefaultSensor(Sensor.TYPE_LIGHT)
            if (wantLight && s != null) {
                lightOn = m.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL)
            } else if (!wantLight) {
                if (s != null) m.unregisterListener(this, s)
                lightOn = false
                darkSince = 0L
                brightSince = 0L
            }
        }
        val wantProx = active && S.b(S.BX_WAVE) && (dimmed || (nightOn && !peek))
        if (wantProx != proxOn) {
            val s = m.getDefaultSensor(Sensor.TYPE_PROXIMITY)
            if (wantProx && s != null) {
                near = false
                proxOn = m.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL)
            } else if (!wantProx) {
                if (s != null) m.unregisterListener(this, s)
                proxOn = false
            }
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_LIGHT -> {
                val lux = e.values[0]
                val t = SystemClock.uptimeMillis()
                if (lux < 3f) {
                    brightSince = 0L
                    if (darkSince == 0L) darkSince = t
                } else if (lux > 12f) {
                    darkSince = 0L
                    if (brightSince == 0L) brightSince = t
                }
            }
            Sensor.TYPE_PROXIMITY -> {
                val isNear = e.values[0] < min(5f, e.sensor.maximumRange)
                // la mano pasa por encima y se va: se enciende
                if (near && !isNear) {
                    touched()
                    wake()
                }
                near = isNear
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ================================================================ Toques
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var paging = false
    private var swallow = false
    private var pressIdx = -1
    private val pressRect = RectF()
    private var pressCode = 0
    private var pressArg = 0
    private var vt: VelocityTracker? = null
    private val slop = ViewConfiguration.get(act.act).scaledTouchSlop.toFloat()
    private val longPress = Runnable {
        if (!moved && !paging && !editing && sheet == 0) {
            pressIdx = -1
            // el resto de este gesto (soltar el dedo) ya no pulsa nada
            swallow = true
            enterEdit()
        }
    }

    // arrastrar en el modo edición: 1 mover, 2 cambiar tamaño, 3 quitar
    private var dragItem: Box.Item? = null
    private var dragMode = 0
    private var grabDX = 0f
    private var grabDY = 0f
    private var dragL = 0f
    private var dragT = 0f
    private var dragTX = 0
    private var dragTY = 0
    private var dragOk = true

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touched()
                act.stopAlert()
                if (peek) peekUntil = System.currentTimeMillis() + 20_000L
                swallow = false
                if (wake()) {
                    swallow = true
                    return true
                }
                downX = x
                downY = y
                moved = false
                paging = false
                vt?.recycle()
                vt = VelocityTracker.obtain().also { it.addMovement(e) }
                if (photoOpen) return true
                // mientras la foto vuelve a su tarjeta todavía se ve: el toque no atraviesa a los widgets de debajo
                if (photoP.value > 0.25f) {
                    swallow = true
                    return true
                }
                if (sheet != 0) {
                    // poner el dedo detiene la inercia
                    sheetVel = 0f
                    sheetScroll0 = sheetScroll
                    return true
                }
                if (editing) {
                    editDown(x, y)
                    invalidate()
                    return true
                }
                pressIdx = findHit(x, y)
                if (pressIdx >= 0) {
                    pressRect.set(hitRects[pressIdx])
                    pressCode = hitCodes[pressIdx]
                    pressArg = hitArgs[pressIdx]
                }
                postDelayed(longPress, 480L)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (swallow) return true
                vt?.addMovement(e)
                val dx = x - downX
                val dy = y - downY
                if (!moved && (abs(dx) > slop || abs(dy) > slop)) {
                    moved = true
                    removeCallbacks(longPress)
                    if (pressIdx >= 0) {
                        pressIdx = -1
                        invalidate()
                    }
                    editPress = -1
                    if (sheet == 0 && !photoOpen && dragItem == null && abs(dx) > abs(dy) && (S.b(S.BX_SWIPE) || editing)) paging = true
                }
                if (photoOpen) return true
                if (sheet != 0) {
                    if (moved && sheetMax > 0f) {
                        sheetScroll = (sheetScroll0 - dy).coerceIn(0f, sheetMax)
                        invalidate()
                    }
                    return true
                }
                if (editing && dragItem != null) {
                    editMove(x, y)
                    return true
                }
                if (paging) {
                    val last = (pages.size - 1).toFloat()
                    var t = cur - dx / width.coerceAtLeast(1)
                    if (t < 0f) t *= 0.3f
                    if (t > last) t = last + (t - last) * 0.3f
                    pageX.snap(t)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (swallow) {
                    swallow = false
                    return true
                }
                vt?.addMovement(e)
                vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                val vy = vt?.yVelocity ?: 0f
                vt?.recycle()
                vt = null
                if (photoOpen) {
                    if (!moved) photoTap(x, y)
                    return true
                }
                if (sheet != 0) {
                    if (!moved) sheetTap(x, y)
                    else if (sheetMax > 0f && abs(vy) > dp(250f)) {
                        sheetVel = (-vy).coerceIn(-dp(7000f), dp(7000f))
                        sheetLastT = android.os.SystemClock.uptimeMillis()
                        ticker.kick()
                    }
                    return true
                }
                if (editing && dragItem != null) {
                    editUp()
                    return true
                }
                if (paging) {
                    paging = false
                    val thr = dp(350f)
                    goPage(when {
                        vx < -thr -> cur + 1
                        vx > thr -> cur - 1
                        else -> Math.round(pageX.value)
                    })
                    return true
                }
                if (!moved) {
                    if (editing) editTap(x, y)
                    else if (y > area.bottom && dotTap(x)) {
                        // tocar los puntos cambia de página (con el panel quieto es la forma de hacerlo)
                    } else if (pressIdx >= 0) {
                        val code = pressCode
                        val arg = pressArg
                        pressIdx = -1
                        perform(code, arg)
                    }
                }
                pressIdx = -1
                editPress = -1
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                swallow = false
                pressIdx = -1
                editPress = -1
                if (paging) {
                    paging = false
                    goPage(cur)
                }
                dragItem = null
                dragMode = 0
                vt?.recycle()
                vt = null
                invalidate()
            }
        }
        return true
    }

    private fun editDown(x: Float, y: Float) {
        editPress = -1
        dragItem = null
        dragMode = 0
        for (i in 0 until editBtnN) if (editBtn[i].contains(x, y)) {
            editPress = i
            return
        }
        val p = pages.getOrNull(cur) ?: return
        val br = dp(11f)
        for (k in p.items.indices.reversed()) {
            val it = p.items[k]
            rectOf(it, rr)
            if (hypot(x - (rr.left + br * 0.9f), y - (rr.top + br * 0.9f)) < br * 2f) {
                dragItem = it
                dragMode = 3
                return
            }
            if (hypot(x - (rr.right - br * 0.9f), y - (rr.bottom - br * 0.9f)) < br * 2.2f) {
                dragItem = it
                dragMode = 2
                return
            }
            if (rr.contains(x, y)) {
                dragItem = it
                dragMode = 1
                grabDX = x - rr.left
                grabDY = y - rr.top
                dragL = rr.left
                dragT = rr.top
                dragTX = it.gx
                dragTY = it.gy
                dragOk = true
                return
            }
        }
    }

    private fun editMove(x: Float, y: Float) {
        val it = dragItem ?: return
        val p = pages.getOrNull(cur) ?: return
        if (!moved) return
        when (dragMode) {
            1 -> {
                dragL = x - grabDX
                dragT = y - grabDY
                val tx = Math.round((dragL - area.left) / cw).coerceIn(0, max(0, gc - it.gw))
                val ty = Math.round((dragT - area.top) / ch).coerceIn(0, max(0, gr - it.gh))
                if (tx != dragTX || ty != dragTY || !dragOk) {
                    dragTX = tx
                    dragTY = ty
                    dragOk = fitsG(p, it, tx, ty, it.gw, it.gh)
                }
            }
            2 -> {
                val k = Box.kind(it.type)
                val minW = min(k.minW, gc)
                val nw = Math.round((x - (area.left + it.gx * cw) + gap / 2f) / cw).coerceIn(minW, max(minW, gc - it.gx))
                val nh = Math.round((y - (area.top + it.gy * ch) + gap / 2f) / ch).coerceIn(k.minH, max(k.minH, gr - it.gy))
                if ((nw != it.gw || nh != it.gh) && fitsG(p, it, it.gx, it.gy, nw, nh)) {
                    if (portrait) {
                        it.px = it.gx
                        it.py = it.gy
                        it.pw = nw
                        it.ph = nh
                    } else {
                        it.w = nw
                        it.h = nh
                    }
                    it.gw = nw
                    it.gh = nh
                    Hx.fire(this, S.HE_PAGE)
                }
            }
        }
        invalidate()
    }

    private fun editUp() {
        val it = dragItem ?: return
        val p = pages.getOrNull(cur)
        when (dragMode) {
            1 -> if (moved && dragOk && (dragTX != it.gx || dragTY != it.gy)) {
                if (portrait) {
                    it.px = dragTX
                    it.py = dragTY
                    it.pw = it.gw
                    it.ph = it.gh
                } else {
                    it.x = dragTX
                    it.y = dragTY
                }
                save()
            }
            2 -> save()
            3 -> if (!moved && p != null) {
                p.items.remove(it)
                Hx.fire(this, S.HE_SETTING)
                save()
            }
        }
        dragItem = null
        dragMode = 0
        invalidate()
    }

    private fun editTap(x: Float, y: Float) {
        val b = editPress
        editPress = -1
        if (b >= 0) {
            if (editBtn[b].contains(x, y)) when (b) {
                0 -> openSheet(1)
                1 -> openSheet(2)
                2 -> removePage()
                3 -> act.openSettings()
                else -> exitEdit()
            }
            return
        }
        // un hueco vacío: añadir un widget justo ahí
        if (area.contains(x, y)) openSheet(1, ((x - area.left) / cw).toInt(), ((y - area.top) / ch).toInt())
    }

    // ================================================================ Acciones de los widgets
    private fun perform(code: Int, arg: Int) {
        val ctx = context
        Hx.fire(this, S.HE_ICON)
        when (code) {
            BoxWidgets.A_ALARMS -> act.start(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            BoxWidgets.A_MEDIA_PREV -> BoxData.mediaCmd(ctx, 0)
            BoxWidgets.A_MEDIA_PLAY -> BoxData.mediaCmd(ctx, 1)
            BoxWidgets.A_MEDIA_NEXT -> BoxData.mediaCmd(ctx, 2)
            BoxWidgets.A_MEDIA_OPEN -> BoxData.openPlayer(ctx)
            BoxWidgets.A_PERM_NOTI -> act.askNotifications()
            BoxWidgets.A_PERM_CAL -> act.askPerm(Manifest.permission.READ_CALENDAR)
            BoxWidgets.A_PERM_LOC -> act.askPerm(Manifest.permission.ACCESS_COARSE_LOCATION)
            BoxWidgets.A_WEATHER -> {
                BoxData.refreshWeather(ctx, true)
                act.toast("Actualizando el tiempo…")
            }
            BoxWidgets.A_TIMER_SET -> {
                BoxData.timerStart(BoxWidgets.TIMER_PRESETS[arg.coerceIn(0, BoxWidgets.TIMER_PRESETS.size - 1)] * 60_000L)
                timerDoneAt = 0L
            }
            BoxWidgets.A_TIMER_TOGGLE -> BoxData.timerToggle()
            BoxWidgets.A_TIMER_RESET -> {
                BoxData.timerReset()
                timerDoneAt = 0L
            }
            BoxWidgets.A_SW_TOGGLE -> BoxData.swToggle()
            BoxWidgets.A_SW_RESET -> BoxData.swReset()
            BoxWidgets.A_FOCUS_TOGGLE -> BoxData.focusToggle()
            BoxWidgets.A_FOCUS_RESET -> BoxData.focusReset()
            BoxWidgets.A_FOCUS_SKIP -> BoxData.focusSkip(false)
            BoxWidgets.A_COUNT_INC -> {
                BoxData.counter++
                BoxData.save()
            }
            BoxWidgets.A_COUNT_DEC -> {
                BoxData.counter--
                BoxData.save()
            }
            BoxWidgets.A_COUNT_RESET -> {
                BoxData.counter = 0
                BoxData.save()
            }
            BoxWidgets.A_WATER_INC -> {
                if (BoxData.water < 99) BoxData.water++
                BoxData.save()
            }
            BoxWidgets.A_WATER_DEC -> {
                if (BoxData.water > 0) BoxData.water--
                BoxData.save()
            }
            BoxWidgets.A_CHECK -> {
                if (!BoxData.checked.remove(arg)) BoxData.checked.add(arg)
                BoxData.save()
            }
            BoxWidgets.A_CHECK_EDIT -> act.editChecklist()
            BoxWidgets.A_NOTE -> act.editNote()
            BoxWidgets.A_QUOTE -> {
                BoxData.quoteShift++
                BoxData.save()
                quote = BoxData.quote()
            }
            BoxWidgets.A_BREATHE -> {
                breatheStart = if (breatheStart > 0L) 0L else System.currentTimeMillis()
                ticker.kick()
            }
            BoxWidgets.A_APP -> {
                val e = AppRepo.get(BoxData.appKeys.getOrNull(arg) ?: "")
                if (e != null) act.start(AppRepo.intentFor(e))
            }
            BoxWidgets.A_APPS_EDIT -> act.editApps()
            BoxWidgets.A_WORLD_EDIT -> act.editCities()
            BoxWidgets.A_MONTH_PREV -> monthOff--
            BoxWidgets.A_MONTH_NEXT -> monthOff++
            BoxWidgets.A_NOTI -> BoxData.openNoti(ctx, arg)
            BoxWidgets.A_EVENT -> act.openEvent(BoxData.events.getOrNull(arg))
            BoxWidgets.A_CALENDAR -> act.openCalendar()
            BoxWidgets.A_BATTERY -> act.start(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
            BoxWidgets.A_STORAGE -> act.start(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            BoxWidgets.A_NET -> act.start(Intent(Settings.ACTION_WIRELESS_SETTINGS))
            BoxWidgets.A_PHOTO -> openPhoto(pressRect)
            BoxWidgets.A_PERM_PHOTOS -> act.askPerm(act.photosPerm())
            BoxWidgets.A_CONTACT -> BoxData.contacts.getOrNull(arg)?.let { act.openContact(it) }
            BoxWidgets.A_PERM_CONTACTS -> act.askPerm(Manifest.permission.READ_CONTACTS)
            BoxWidgets.A_SEARCH -> act.search()
            BoxWidgets.A_VOICE -> act.voiceSearch()
            BoxWidgets.A_TOGGLE -> when (arg) {
                0 -> if (!BoxData.toggleTorch(ctx)) act.toast("Este móvil no tiene linterna")
                1 -> act.panel(0)
                2 -> act.panel(1)
                3 -> act.panel(2)
                4 -> {
                    if (!BoxData.toggleRinger(ctx)) act.toast("No se pudo cambiar el sonido")
                    ringerNormal = BoxData.ringerNormal(ctx)
                }
                else -> act.panel(3)
            }
            BoxWidgets.A_PERM_USAGE -> act.askUsage()
            BoxWidgets.A_USAGE_REFRESH -> BoxData.refreshUsage(ctx, true)
            BoxWidgets.A_CD_EDIT -> act.editCountdown()
            BoxWidgets.A_HABIT -> BoxData.habitToggle(arg)
            BoxWidgets.A_HABITS_EDIT -> act.editHabits()
            BoxWidgets.A_CALC -> BoxData.calcKey(arg)
            BoxWidgets.A_FX_EDIT -> act.editCurrencies()
            BoxWidgets.A_FX_REFRESH -> BoxData.refreshFx(ctx, true)
            BoxWidgets.A_NEWS -> BoxData.news.getOrNull(arg)?.let { act.openUrl(it.link) }
            BoxWidgets.A_NEWS_REFRESH -> BoxData.refreshNews(ctx, true)
            BoxWidgets.A_ALL_APPS -> act.openAllApps()
        }
        kickFast()
        invalidate()
    }

    // ================================================================ Foto ampliada
    private var photoOpen = false
    private val photoP = ticker.add(SpringValue(0f)).also { it.tune(240f, 0.86f) }
    private val photoFrom = RectF()
    private val photoTo = RectF()
    private val photoNow = RectF()
    private val photoSrc = android.graphics.Rect()
    private val photoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val photoClip = android.graphics.Path()
    private var photoShown: BoxData.Photo? = null

    /** primer toque: la foto crece hasta llenar la pantalla */
    private fun openPhoto(from: RectF) {
        val p = BoxData.currentPhoto() ?: return
        photoShown = p
        photoFrom.set(from)
        photoOpen = true
        photoP.snap(0f)
        photoP.to(1f)
        ticker.kick()
        BoxData.loadBig(context, p)
        invalidate()
    }

    private fun closePhoto() {
        photoOpen = false
        photoP.to(0f)
        ticker.kick()
        invalidate()
    }

    /** segundo toque: sobre la foto la abre en la app de Fotos; fuera, la cierra */
    private fun photoTap(x: Float, y: Float) {
        val p = photoShown
        if (p != null && photoTo.contains(x, y)) {
            Hx.fire(this, S.HE_OPEN)
            act.openPhoto(p.uri)
        }
        closePhoto()
    }

    private fun drawPhoto(c: Canvas) {
        val a = photoP.value.coerceIn(0f, 1.05f)
        val p = photoShown ?: return
        val b = (if (BoxData.bigId == p.id) BoxData.bigBmp else null) ?: (if (BoxData.photoBmpId == p.id) BoxData.photoBmp else null) ?: return
        fill.color = ((0.88f * a.coerceIn(0f, 1f) * 255f).toInt() shl 24)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        // destino: la foto entera, lo más grande que quepa
        val m = dp(18f)
        val availW = width - cutL - cutR - m * 2f
        val availH = height - cutT - cutB - m * 2f - dp(46f)
        val s = min(availW / b.width, availH / b.height)
        val w = b.width * s
        val h = b.height * s
        val cx = width / 2f
        val cy = cutT + m + availH / 2f
        photoTo.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        photoNow.set(lerp(photoFrom.left, photoTo.left, a), lerp(photoFrom.top, photoTo.top, a),
            lerp(photoFrom.right, photoTo.right, a), lerp(photoFrom.bottom, photoTo.bottom, a))
        // recorte centrado que pasa de la forma de la tarjeta a la foto entera
        val sc = max(photoNow.width() / b.width, photoNow.height() / b.height)
        val sw = photoNow.width() / sc
        val sh = photoNow.height() / sc
        photoSrc.set(((b.width - sw) / 2f).toInt(), ((b.height - sh) / 2f).toInt(), ((b.width + sw) / 2f).toInt(), ((b.height + sh) / 2f).toInt())
        val rad = lerp(max(radius, dp(8f)), dp(14f), a.coerceIn(0f, 1f))
        c.save()
        photoClip.reset()
        photoClip.addRoundRect(photoNow, rad, rad, android.graphics.Path.Direction.CW)
        c.clipPath(photoClip)
        c.drawBitmap(b, photoSrc, photoNow, photoPaint)
        c.restore()
        if (a > 0.6f) {
            val ta = ((a - 0.6f) / 0.4f).coerceIn(0f, 1f)
            val col = ((ta * 230f).toInt() shl 24) or 0x00FFFFFF
            // corto para que quepa también en un móvil en vertical
            wd.text(c, "Toca para abrir en Fotos · fuera para cerrar", cx, photoTo.bottom + dp(30f), dp(13.5f), col, 500, 1)
        }
    }

    /** toque en la fila de puntos: va a esa página */
    private fun dotTap(x: Float): Boolean {
        val n = pages.size
        if (n <= 1) return false
        val g = dp(10f)
        val total = (n - 1) * g + dp(12f)
        val left = area.centerX() - total / 2f - dp(20f)
        if (x < left || x > left + total + dp(40f)) return false
        val i = (((x - left - dp(20f)) / (total.coerceAtLeast(1f))) * n).toInt().coerceIn(0, n - 1)
        goPage(i)
        return true
    }

    /** botón de Inicio con el panel como pantalla de inicio: cierra lo abierto o vuelve a la primera página */
    fun homePressed(): Boolean {
        if (back()) return true
        if (cur != 0) {
            goPage(0)
            return true
        }
        return true
    }

    /** tras editar la nota, la lista o las apps */
    fun refreshTexts() {
        lastMinute = -1
        updateClockStrings()
        invalidate()
    }
}
