package com.nioro.launcher

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import java.util.Calendar
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Gaming Mode: pantalla de inicio horizontal al estilo de las consolas portátiles. Una barra de
 * categorías cruza la pantalla (Ajustes, Fotos, Música, Vídeo, Juegos, Social, Apps) y debajo de la
 * elegida cae su columna de apps. Fondo de ondas de luz que cambia de color con la hora.
 *
 * Arte y animaciones propios de Nioro (sin logotipos, iconos ni sonidos de nadie):
 *  - intro al entrar: línea de encendido, título con desfase de color y barrido de luz, estallido de partículas
 *  - al cambiar de categoría: estela de luz por la barra y pulso del icono
 *  - al abrir una app: destello radial con partículas
 *  - al salir: apagado de tubo (la imagen se aplasta en una línea y luego en un punto)
 * Cero trabajo en reposo: las ondas se mueven al tocar y se paran solas (salvo que se pida lo contrario).
 * Se maneja con el dedo o con un mando (cruceta, A/B, L1/R1).
 */
class GamingView(ctx: Context, private val host: Host) : View(ctx) {

    interface Host {
        fun launch(e: AppEntry, from: RectF)
        fun appMenu(e: AppEntry, anchor: RectF)
        /** salir del Gaming Mode (vuelve al modo de antes) */
        fun exitGaming()
        fun openSettings()
        fun openSystem(action: String)
    }

    class Item(val title: String, val e: AppEntry?, val action: Int, val sysAction: String? = null) {
        /** el nombre ya recortado con "…" al ancho de la pantalla (se calcula fuera del dibujo) */
        var fit: String = title
    }

    class Cat(val name: String, val icon: Int) {
        val items = ArrayList<Item>()
        // crítico: se desliza y se posa sin rebotar
        val pos = SpringValue(0f, 210f, 29f, 0.002f)
    }

    companion object {
        const val I_SETTINGS = 0
        const val I_PHOTO = 1
        const val I_MUSIC = 2
        const val I_VIDEO = 3
        const val I_GAME = 4
        const val I_SOCIAL = 5
        const val I_APPS = 6

        const val A_APP = 0
        const val A_EXIT = 1
        const val A_NIORO = 2
        const val A_SYSTEM = 3
        const val A_NONE = -1

        private val GAME_KW = arrayOf("game", "juego", "roblox", "minecraft", "pubg", "freefire", "free fire", "fortnite", "genshin",
            "clash", "candy", "steam", "xbox", "playstation", "emulat", "retroarch", "ppsspp", "pokemon", "pokémon", "brawl",
            "subway", "asphalt", "fifa", "efootball", "mobile legends", "call of duty", "geometry", "among us")
        private val MUSIC_KW = arrayOf("music", "música", "musica", "spotify", "deezer", "soundcloud", "radio", "podcast", "audio", "tidal", "shazam")
        private val VIDEO_KW = arrayOf("youtube", "netflix", "video", "vídeo", "prime video", "disney", "twitch", "hbo", "vlc",
            "crunchyroll", "player", "tv", "kick", "plex", "max")
        private val PHOTO_KW = arrayOf("photo", "foto", "gallery", "galería", "galeria", "camera", "cámara", "camara", "album", "lightroom", "snapseed")
        private val SOCIAL_KW = arrayOf("whatsapp", "telegram", "instagram", "facebook", "messenger", "tiktok", "discord", "snapchat",
            "twitter", "threads", "reddit", "signal", "wechat", "messag", "mensaj", "sms")

        /** colores del fondo según la hora: [arriba, abajo] */
        private val HOUR_COLORS = arrayOf(
            intArrayOf(0xFF06112E.toInt(), 0xFF0B2A6B.toInt()), // noche
            intArrayOf(0xFF2A0F3D.toInt(), 0xFF7A2E6E.toInt()), // amanecer
            intArrayOf(0xFF0B3C8C.toInt(), 0xFF2D7BD6.toInt()), // día
            intArrayOf(0xFF3A1206.toInt(), 0xFFB8451A.toInt()), // atardecer
        )
        private val FIXED_COLORS = arrayOf(
            intArrayOf(0xFF061B4A.toInt(), 0xFF1E5FC2.toInt()), // azul
            intArrayOf(0xFF1C0838.toInt(), 0xFF6A2BC2.toInt()), // morado
            intArrayOf(0xFF2E0509.toInt(), 0xFFB0182C.toInt()), // rojo
            intArrayOf(0xFF042414.toInt(), 0xFF13844A.toInt()), // verde
            intArrayOf(0xFF2A1A03.toInt(), 0xFFB98A16.toInt()), // dorado
            intArrayOf(0xFF000000.toInt(), 0xFF111318.toInt()), // negro
        )
        private const val INTRO_S = 2.1f
        private const val EXIT_S = 0.62f
        private const val BURST_S = 0.75f
        private const val STREAK_S = 0.5f
    }

    // ---------------------------------------------------------------- Estado
    private val cats = arrayListOf(
        Cat("Ajustes", I_SETTINGS), Cat("Fotos", I_PHOTO), Cat("Música", I_MUSIC), Cat("Vídeo", I_VIDEO),
        Cat("Juegos", I_GAME), Cat("Social", I_SOCIAL), Cat("Apps", I_APPS)
    )
    private val catSp = SpringValue(I_GAME.toFloat(), 200f, 28.3f, 0.002f)
    private var curCat = I_GAME
    private val ticker = Ticker { frame() }
    private val exec = Executors.newSingleThreadExecutor()
    private var dataVer = -1
    private var loading = false

    private var t0 = SystemClock.uptimeMillis()
    /** tiempo de las ondas: solo avanza mientras se mueven */
    private var waveT = 0f
    private var lastInput = 0L
    private var introAt = -1L
    private var exitAt = -1L
    private var exitDone: (() -> Unit)? = null
    private var burstAt = -1L
    private val burstC = FloatArray(2)
    private var streakAt = -1L
    private var streakDir = 1f
    private var pulseAt = -1L

    // partículas (intro y destello al abrir)
    private val PN = 46
    private val pa = FloatArray(PN)
    private val ps = FloatArray(PN)
    private val pz = FloatArray(PN)

    // ---------------------------------------------------------------- Pinturas (nada se crea al dibujar)
    private val bgP = Paint()
    private var bgKey = 0
    private val waveP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lineP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val iconP = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpP = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glowP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
    private val txtB = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create(Typeface.DEFAULT, 500, false) }
    private val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, 900, true)
    }
    private val path = Path()
    private val path2 = Path()
    private val r = RectF()
    private val r2 = RectF()
    private var glowShader: RadialGradient? = null
    private var glowKey = 0f

    // reloj (se rehace una vez por minuto)
    private var timeStr = ""
    private var dateStr = ""
    private var topStr = ""
    private var battery = -1
    private val clockRun = object : Runnable {
        override fun run() {
            updateClock()
            invalidate()
            postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L + 30L)
        }
    }

    init {
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        ticker.add(catSp)
        for (c in cats) ticker.add(c.pos)
        updateClock()
    }

    // ---------------------------------------------------------------- Ciclo de vida
    fun resume() {
        if (AppRepo.version != dataVer) refreshData()
        removeCallbacks(clockRun)
        post(clockRun)
        battery = try {
            val bi = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
            val lv = bi?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val sc = bi?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (lv >= 0 && sc > 0) lv * 100 / sc else -1
        } catch (t: Throwable) {
            -1
        }
        poke()
    }

    fun pause() {
        removeCallbacks(clockRun)
        removeCallbacks(longRun)
        ticker.stop()
    }

    fun destroy() {
        pause()
        exec.shutdownNow()
    }

    override fun onDetachedFromWindow() {
        pause()
        super.onDetachedFromWindow()
    }

    private fun now(): Long = SystemClock.uptimeMillis()

    /** algo pasó: las ondas se despiertan un rato */
    private fun poke() {
        lastInput = now()
        ticker.kick()
        invalidate()
    }

    /** la intro al entrar (si está activada en sus ajustes) */
    fun playIntro() {
        if (!S.b(S.GM_INTRO) || S.b(S.P_REDUCE)) return
        introAt = now()
        seedParticles()
        Hx.fire(this, S.HE_LONG)
        poke()
    }

    /** apagado de tubo y luego [done] */
    fun playExit(done: () -> Unit) {
        if (exitAt >= 0L) return
        if (S.b(S.P_REDUCE)) {
            done()
            return
        }
        exitAt = now()
        exitDone = done
        Hx.fire(this, S.HE_LONG)
        poke()
    }

    /** botón de inicio estando ya aquí: vuelve a Juegos, al principio */
    fun homePressed(): Boolean {
        val c = cats[I_GAME]
        if (curCat == I_GAME && c.pos.target == 0f) return false
        selectCat(I_GAME)
        c.pos.to(0f)
        poke()
        return true
    }

    /** botón atrás: al principio de la columna; si ya está, nada (no se sale deslizando) */
    fun back(): Boolean {
        val c = cats[curCat]
        if (c.pos.target != 0f) {
            c.pos.to(0f)
            poke()
        }
        return true
    }

    private fun seedParticles() {
        val rnd = java.util.Random()
        for (i in 0 until PN) {
            pa[i] = rnd.nextFloat() * 2f * PI.toFloat()
            ps[i] = 0.35f + rnd.nextFloat() * 0.9f
            pz[i] = 0.4f + rnd.nextFloat() * 1.2f
        }
    }

    // ---------------------------------------------------------------- Datos
    fun refreshData() {
        if (loading || exec.isShutdown) return
        loading = true
        val ver = AppRepo.version
        val app = context.applicationContext
        val list = AppRepo.sorted(AppRepo.visible())
        exec.execute {
            val pm = app.packageManager
            val games = ArrayList<AppEntry>()
            val music = ArrayList<AppEntry>()
            val video = ArrayList<AppEntry>()
            val photo = ArrayList<AppEntry>()
            val social = ArrayList<AppEntry>()
            for (e in list) {
                val ai: ApplicationInfo? = try { pm.getApplicationInfo(e.pkg, 0) } catch (t: Throwable) { null }
                val cat = ai?.category ?: -1
                @Suppress("DEPRECATION")
                val isGame = cat == ApplicationInfo.CATEGORY_GAME || (ai != null && ai.flags and ApplicationInfo.FLAG_IS_GAME != 0)
                val name = (e.label + " " + e.pkg).lowercase()
                when {
                    isGame || kw(name, GAME_KW) -> games.add(e)
                    cat == ApplicationInfo.CATEGORY_AUDIO || kw(name, MUSIC_KW) -> music.add(e)
                    cat == ApplicationInfo.CATEGORY_VIDEO || kw(name, VIDEO_KW) -> video.add(e)
                    cat == ApplicationInfo.CATEGORY_IMAGE || kw(name, PHOTO_KW) -> photo.add(e)
                    cat == ApplicationInfo.CATEGORY_SOCIAL || kw(name, SOCIAL_KW) -> social.add(e)
                }
            }
            post {
                loading = false
                dataVer = ver
                fill(cats[I_PHOTO], photo, "No hay apps de fotos")
                fill(cats[I_MUSIC], music, "No hay apps de música")
                fill(cats[I_VIDEO], video, "No hay apps de vídeo")
                fill(cats[I_GAME], games, "Aún no hay juegos instalados")
                fill(cats[I_SOCIAL], social, "No hay apps sociales")
                fill(cats[I_APPS], list, "No hay apps")
                val s = cats[I_SETTINGS].items
                s.clear()
                s.add(Item("Salir del Gaming Mode", null, A_EXIT))
                s.add(Item("Ajustes de Nioro Launcher", null, A_NIORO))
                s.add(Item("Wi‑Fi", null, A_SYSTEM, android.provider.Settings.ACTION_WIFI_SETTINGS))
                s.add(Item("Bluetooth", null, A_SYSTEM, android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                s.add(Item("Pantalla y brillo", null, A_SYSTEM, android.provider.Settings.ACTION_DISPLAY_SETTINGS))
                s.add(Item("Batería", null, A_SYSTEM, android.content.Intent.ACTION_POWER_USAGE_SUMMARY))
                s.add(Item("Ajustes del teléfono", null, A_SYSTEM, android.provider.Settings.ACTION_SETTINGS))
                for (c in cats) {
                    val last = max(0, c.items.size - 1).toFloat()
                    if (c.pos.target > last) c.pos.snap(last)
                }
                refit()
                invalidate()
            }
        }
    }

    private fun kw(s: String, list: Array<String>): Boolean {
        for (k in list) if (s.contains(k)) return true
        return false
    }

    private fun fill(c: Cat, apps: List<AppEntry>, empty: String) {
        c.items.clear()
        for (e in apps) c.items.add(Item(e.label, e, A_APP))
        if (c.items.isEmpty()) c.items.add(Item(empty, null, A_NONE))
    }

    private fun updateClock() {
        val cal = Calendar.getInstance()
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        val fmt24 = android.text.format.DateFormat.is24HourFormat(context)
        timeStr = if (fmt24) "%d:%02d".format(h, m) else "%d:%02d %s".format(if (h % 12 == 0) 12 else h % 12, m, if (h < 12) "AM" else "PM")
        dateStr = "%d/%d".format(cal.get(Calendar.DAY_OF_MONTH), cal.get(Calendar.MONTH) + 1)
        topStr = "$dateStr   $timeStr"
    }

    // ---------------------------------------------------------------- Medidas
    private val u: Float get() = min(width, height) / 100f
    private fun barY(): Float = height * 0.30f
    private fun selX(): Float = width * 0.24f
    private fun catStep(): Float = u * 19f
    private fun itemStep(): Float = u * 13.5f
    /** y del elemento [k] de la columna con la columna desplazada a [pos] */
    private fun itemY(k: Int, pos: Float): Float {
        val d = k - pos
        // hueco bajo la barra para el nombre de la categoría (no se pisa con la primera app)
        val gapBelow = u * 23f
        // de la fila elegida (d = 0) a la de arriba (d = -1) se cruza la barra: la distancia extra
        // se reparte con una curva suave (sin saltos y sin tirones de velocidad en los extremos)
        val g = gapBelow + u * 6f
        return barY() + gapBelow + d * itemStep() - g * (1f - smooth(d + 1f))
    }

    /** curva en S entre 0 y 1: empieza y termina con la misma velocidad que el resto de la lista */
    private fun smooth(x: Float): Float {
        val t = clamp01(x)
        return t * t * (3f - 2f * t)
    }

    // ---------------------------------------------------------------- Animación
    private fun wavesMoving(): Boolean {
        val mode = S.i(S.GM_WAVES)
        if (mode == 2 || Compat.powerSave(context)) return false
        return mode == 1 || now() - lastInput < 12_000L
    }

    private fun frame(): Boolean {
        val t = now()
        var more = false
        if (wavesMoving()) {
            waveT += Screen.frameSec
            more = true
        }
        if (introAt >= 0L) {
            if ((t - introAt) / 1000f > INTRO_S) introAt = -1L else more = true
        }
        if (burstAt >= 0L) {
            if ((t - burstAt) / 1000f > BURST_S) burstAt = -1L else more = true
        }
        if (streakAt >= 0L) {
            if ((t - streakAt) / 1000f > STREAK_S) streakAt = -1L else more = true
        }
        if (pulseAt >= 0L) {
            if (t - pulseAt > 700L) pulseAt = -1L else more = true
        }
        if (exitAt >= 0L) {
            if ((t - exitAt) / 1000f > EXIT_S) {
                val d = exitDone
                exitDone = null
                exitAt = -1L
                d?.invoke()
            } else more = true
        }
        invalidate()
        return more
    }

    // ---------------------------------------------------------------- Dibujo
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = now()
        // apagado de tubo: todo se aplasta hacia una línea y luego hacia un punto
        val ex = if (exitAt >= 0L) clamp01((t - exitAt) / 1000f / EXIT_S) else 0f
        if (ex > 0f) {
            c.drawColor(Color.BLACK)
            val k1 = clamp01(ex / 0.55f)
            val k2 = clamp01((ex - 0.55f) / 0.45f)
            val sy = max(0.004f, 1f - easeIn(k1))
            val sx = max(0.004f, 1f - easeIn(k2))
            c.save()
            c.scale(sx, sy, w / 2f, h / 2f)
            drawScene(c, w, h, t)
            c.restore()
            // la línea brillante del tubo
            fillP.color = Color.WHITE
            fillP.alpha = (255f * clamp01(k1 * 1.5f) * (1f - k2 * 0.6f)).toInt()
            val lh = max(dp(2f), h * (1f - easeIn(k1)) * 0.5f)
            r.set(w / 2f - w * sx / 2f, h / 2f - lh / 2f, w / 2f + w * sx / 2f, h / 2f + lh / 2f)
            c.drawRoundRect(r, lh, lh, fillP)
            if (k2 > 0f) {
                fillP.alpha = (255f * (1f - k2)).toInt()
                c.drawCircle(w / 2f, h / 2f, dp(5f) * (1f - k2 * 0.6f), fillP)
            }
            return
        }
        drawScene(c, w, h, t)
        if (introAt >= 0L) drawIntro(c, w, h, (t - introAt) / 1000f)
        if (burstAt >= 0L) drawBurst(c, (t - burstAt) / 1000f / BURST_S)
    }

    private fun easeIn(x: Float): Float = x * x * x
    private fun easeOut(x: Float): Float {
        val k = 1f - clamp01(x)
        return 1f - k * k * k
    }

    private fun drawScene(c: Canvas, w: Float, h: Float, t: Long) {
        drawBackground(c, w, h)
        drawWaves(c, w, h)
        val intro = if (introAt >= 0L) (t - introAt) / 1000f else 99f
        drawTop(c, w, intro)
        drawBar(c, w, intro, t)
        drawColumn(c, w, h, intro, t)
    }

    private fun colors(): IntArray {
        val sel = S.i(S.GM_COLOR)
        if (sel in 1..FIXED_COLORS.size) return FIXED_COLORS[sel - 1]
        val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return HOUR_COLORS[when (hr) {
            in 5..8 -> 1
            in 9..16 -> 2
            in 17..20 -> 3
            else -> 0
        }]
    }

    private fun drawBackground(c: Canvas, w: Float, h: Float) {
        val col = colors()
        val key = col[0] * 31 + col[1] + (w * 7 + h).toInt()
        if (key != bgKey) {
            bgKey = key
            bgP.shader = LinearGradient(0f, 0f, w * 0.3f, h, col[0], col[1], Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w, h, bgP)
    }

    /** cintas de luz que fluyen de lado a lado */
    private fun drawWaves(c: Canvas, w: Float, h: Float) {
        val tt = waveT
        val n = 40
        for (k in 0 until 3) {
            val base = h * (0.60f + k * 0.055f)
            val amp = h * (0.06f - k * 0.012f)
            val f = (1.6f + k * 0.55f) * PI.toFloat() / w
            val sp = 0.45f + k * 0.18f
            path.reset()
            path2.reset()
            for (i in 0..n) {
                val x = w * i / n
                val y = base + amp * sin(x * f + tt * sp + k * 1.7f) + amp * 0.45f * sin(x * f * 2.3f - tt * sp * 0.8f + k)
                if (i == 0) {
                    path.moveTo(x, y)
                    path2.moveTo(x, y)
                } else {
                    path.lineTo(x, y)
                    path2.lineTo(x, y)
                }
            }
            for (i in n downTo 0) {
                val x = w * i / n
                val th = h * (0.05f + 0.035f * k) * (1f + 0.5f * sin(x * f * 0.7f + tt * 0.6f + k))
                val y = base + amp * sin(x * f + tt * sp + k * 1.7f) + amp * 0.45f * sin(x * f * 2.3f - tt * sp * 0.8f + k) + th
                path.lineTo(x, y)
            }
            path.close()
            waveP.color = Color.WHITE
            waveP.alpha = 16 + k * 6
            c.drawPath(path, waveP)
            lineP.color = Color.WHITE
            lineP.alpha = 70 - k * 15
            lineP.strokeWidth = dp(1.4f)
            c.drawPath(path2, lineP)
        }
    }

    private fun drawTop(c: Canvas, w: Float, intro: Float) {
        val a = clamp01((intro - 1.3f) / 0.5f)
        if (a <= 0f) return
        val size = u * 5.2f
        txt.textSize = size
        txt.textAlign = Paint.Align.RIGHT
        txt.alpha = (235f * a).toInt()
        val right = w - u * 5f
        val y = u * 8f
        // batería
        var x = right
        if (battery >= 0) {
            val bw = u * 7f
            val bh = u * 3.4f
            r.set(right - bw, y - bh, right, y)
            lineP.color = Color.WHITE
            lineP.alpha = (220f * a).toInt()
            lineP.strokeWidth = dp(1.5f)
            c.drawRoundRect(r, u * 0.6f, u * 0.6f, lineP)
            fillP.color = if (battery <= 15) 0xFFFF5A5A.toInt() else Color.WHITE
            fillP.alpha = (220f * a).toInt()
            r2.set(r.left + u * 0.7f, r.top + u * 0.7f, r.left + u * 0.7f + (bw - u * 1.4f) * battery / 100f, r.bottom - u * 0.7f)
            c.drawRoundRect(r2, u * 0.3f, u * 0.3f, fillP)
            c.drawRect(r.right, r.centerY() - u * 0.7f, r.right + u * 0.6f, r.centerY() + u * 0.7f, fillP)
            x = r.left - u * 3f
        }
        c.drawText(topStr, x, y, txt)
    }

    private fun drawBar(c: Canvas, w: Float, intro: Float, t: Long) {
        val y = barY()
        val cp = catSp.value
        val step = catStep()
        val sx = selX()
        for (i in cats.indices) {
            // en la intro entran una detrás de otra desde la derecha
            val q = easeOut(clamp01((intro - 1.0f - i * 0.06f) / 0.45f))
            if (q <= 0f) continue
            val d = i - cp
            val x = sx + d * step + (1f - q) * w * 0.6f
            if (x < -step || x > w + step) continue
            val near = 1f - min(1f, abs(d))
            var s = u * lerp(9f, 13.5f, near)
            if (pulseAt >= 0L && i == curCat) {
                val pk = (t - pulseAt) / 700f
                s *= 1f + 0.12f * sin(pk * PI.toFloat()) * (1f - pk)
            }
            val a = lerp(0.55f, 1f, near) * q
            drawCatIcon(c, cats[i].icon, x, y, s, a, near)
            if (near > 0.01f) {
                txt.textSize = u * 4.6f
                txt.textAlign = Paint.Align.CENTER
                txt.alpha = (255f * near * q).toInt()
                c.drawText(cats[i].name, x, y + s * 0.5f + u * 5.2f, txt)
            }
        }
        // estela de luz que recorre la barra al cambiar de categoría
        if (streakAt >= 0L) {
            val k = clamp01((t - streakAt) / 1000f / STREAK_S)
            val cx = if (streakDir > 0f) lerp(sx - step, w + step, easeOut(k)) else lerp(w * 0.9f, -step, easeOut(k))
            glowP.shader = null
            fillP.color = Color.WHITE
            fillP.alpha = (150f * (1f - k)).toInt()
            r.set(cx - u * 22f, y - u * 0.35f, cx + u * 22f, y + u * 0.35f)
            c.drawRoundRect(r, u, u, fillP)
            fillP.alpha = (60f * (1f - k)).toInt()
            r.set(cx - u * 40f, y - u * 1.4f, cx + u * 40f, y + u * 1.4f)
            c.drawRoundRect(r, u * 2f, u * 2f, fillP)
        }
    }

    private fun drawColumn(c: Canvas, w: Float, h: Float, intro: Float, t: Long) {
        val cp = catSp.value
        val i0 = cp.roundToInt().coerceIn(0, cats.size - 1)
        // al cambiar de categoría la columna se desvanece y aparece la nueva
        val fade = 1f - min(1f, abs(cp - i0) * 2.2f)
        val qi = easeOut(clamp01((intro - 1.35f) / 0.5f))
        val a0 = fade * qi
        if (a0 <= 0.01f) return
        val cat = cats[i0]
        val pos = cat.pos.value
        val x = selX() + (cp - i0) * -catStep() * 0.3f
        val step = itemStep()
        for (k in cat.items.indices) {
            val y = itemY(k, pos) + (1f - qi) * u * 10f
            if (y < -step || y > h + step) continue
            val d = k - pos
            val near = 1f - min(1f, abs(d))
            // los de arriba (ya pasados) se ven más tenues; en d = 0 vale 1 por los dos lados (sin parpadeo)
            val dim = if (d < 0f) 0.45f else 0.7f
            // al cruzar por encima de la barra se aclara un poco para no tapar los iconos de categoría
            val cross = if (d > -1f && d < 0f) 1f - 0.5f * sin(PI.toFloat() * (d + 1f)) else 1f
            val a = a0 * lerp(dim, 1f, near) * cross
            val item = cat.items[k]
            val ic = u * lerp(9.5f, 13f, near)
            // resplandor detrás del elegido
            if (near > 0.05f) {
                // un solo degradado (del tamaño mayor) que se escala: no se crea nada al dibujar
                val base = u * 13f * 1.6f
                if (base != glowKey) {
                    glowKey = base
                    glowShader = RadialGradient(0f, 0f, base, 0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
                }
                val k = ic * 1.6f / base
                glowP.shader = glowShader
                glowP.alpha = (255f * near * a).toInt()
                c.save()
                c.translate(x, y)
                c.scale(k, k)
                c.drawCircle(0f, 0f, base, glowP)
                c.restore()
            }
            val b = item.e?.icon
            if (b != null) {
                r.set(x - ic / 2f, y - ic / 2f, x + ic / 2f, y + ic / 2f)
                bmpP.alpha = (255f * a).toInt()
                c.drawBitmap(b, null, r, bmpP)
            } else {
                drawCatIcon(c, if (item.action == A_EXIT) -1 else cat.icon, x, y, ic * 0.8f, a, 0f)
            }
            // nombre a la derecha
            val ts = u * lerp(4.4f, 5.6f, near)
            val tx = x + ic / 2f + u * 5f
            val ty = y + ts * 0.36f
            // de letra normal a negrita con un fundido corto (antes cambiaba de golpe a mitad de camino):
            // la negrita aparece encima de la normal, así el nombre no pierde brillo durante el cambio
            val wb = clamp01((near - 0.35f) / 0.3f)
            if (wb < 1f) {
                txt.textSize = ts
                txt.textAlign = Paint.Align.LEFT
                txt.alpha = (255f * a).toInt()
                c.drawText(item.fit, tx, ty, txt)
            }
            if (wb > 0f) {
                txtB.textSize = ts
                txtB.textAlign = Paint.Align.LEFT
                txtB.alpha = (255f * a * wb).toInt()
                c.drawText(item.fit, tx, ty, txtB)
            }
            // brillo que pasa por el nombre elegido
            if (near > 0.9f && (pulseAt >= 0L)) {
                val pk = clamp01((t - pulseAt) / 700f)
                fillP.color = Color.WHITE
                // aparece poco a poco según llega a su sitio (sin encenderse de golpe)
                fillP.alpha = (90f * (1f - pk) * clamp01((near - 0.9f) / 0.1f)).toInt()
                val sw = u * 6f
                val sxp = tx + (w * 0.5f) * pk
                r.set(sxp - sw, y - ts, sxp + sw, y + ts * 0.5f)
                c.drawRoundRect(r, sw, sw, fillP)
            }
        }
    }

    /** recorta los nombres con "…" al tamaño del elegido (el mayor): se hace al cargar o al girar, no al dibujar */
    private fun refit() {
        if (width <= 0) return
        txtB.textSize = u * 5.6f
        val tx = selX() + u * 13f / 2f + u * 5f
        val maxW = width - tx - u * 6f
        val ell = txtB.measureText("…")
        for (c in cats) for (it in c.items) {
            val s = it.title
            it.fit = if (txtB.measureText(s) <= maxW) s else {
                var n = s.length
                while (n > 1 && txtB.measureText(s, 0, n) + ell > maxW) n--
                s.substring(0, n).trimEnd() + "…"
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        refit()
    }

    // ---------------------------------------------------------------- Iconos propios (líneas blancas)
    private fun drawCatIcon(c: Canvas, kind: Int, cx: Float, cy: Float, s: Float, a: Float, glow: Float) {
        val al = (255f * clamp01(a)).toInt()
        iconP.color = Color.WHITE
        iconP.alpha = al
        iconP.style = Paint.Style.STROKE
        iconP.strokeWidth = s * 0.075f
        if (glow > 0.05f) iconP.setShadowLayer(s * 0.22f * glow, 0f, 0f, 0xCCFFFFFF.toInt()) else iconP.clearShadowLayer()
        val h = s / 2f
        when (kind) {
            I_SETTINGS -> {
                // caja de herramientas
                r.set(cx - h * 0.9f, cy - h * 0.3f, cx + h * 0.9f, cy + h * 0.75f)
                c.drawRoundRect(r, s * 0.08f, s * 0.08f, iconP)
                r.set(cx - h * 0.35f, cy - h * 0.62f, cx + h * 0.35f, cy - h * 0.3f)
                c.drawRoundRect(r, s * 0.06f, s * 0.06f, iconP)
                c.drawLine(cx - h * 0.9f, cy + h * 0.15f, cx + h * 0.9f, cy + h * 0.15f, iconP)
                iconP.style = Paint.Style.FILL
                c.drawRect(cx - h * 0.12f, cy + h * 0.05f, cx + h * 0.12f, cy + h * 0.3f, iconP)
            }
            I_PHOTO -> {
                // marco con montaña y sol
                r.set(cx - h * 0.85f, cy - h * 0.65f, cx + h * 0.85f, cy + h * 0.65f)
                c.drawRoundRect(r, s * 0.08f, s * 0.08f, iconP)
                path.reset()
                path.moveTo(cx - h * 0.7f, cy + h * 0.5f)
                path.lineTo(cx - h * 0.2f, cy - h * 0.05f)
                path.lineTo(cx + h * 0.15f, cy + h * 0.3f)
                path.lineTo(cx + h * 0.4f, cy + h * 0.08f)
                path.lineTo(cx + h * 0.72f, cy + h * 0.5f)
                c.drawPath(path, iconP)
                iconP.style = Paint.Style.FILL
                c.drawCircle(cx + h * 0.38f, cy - h * 0.3f, h * 0.13f, iconP)
            }
            I_MUSIC -> {
                // doble corchea
                c.drawLine(cx - h * 0.3f, cy + h * 0.45f, cx - h * 0.3f, cy - h * 0.55f, iconP)
                c.drawLine(cx + h * 0.55f, cy + h * 0.3f, cx + h * 0.55f, cy - h * 0.7f, iconP)
                iconP.strokeWidth = s * 0.14f
                c.drawLine(cx - h * 0.3f, cy - h * 0.55f, cx + h * 0.55f, cy - h * 0.7f, iconP)
                iconP.style = Paint.Style.FILL
                c.drawOval(cx - h * 0.72f, cy + h * 0.3f, cx - h * 0.26f, cy + h * 0.66f, iconP)
                c.drawOval(cx + h * 0.13f, cy + h * 0.15f, cx + h * 0.59f, cy + h * 0.51f, iconP)
            }
            I_VIDEO -> {
                // tira de película con play
                r.set(cx - h * 0.9f, cy - h * 0.6f, cx + h * 0.9f, cy + h * 0.6f)
                c.drawRoundRect(r, s * 0.06f, s * 0.06f, iconP)
                c.drawLine(cx - h * 0.62f, cy - h * 0.6f, cx - h * 0.62f, cy + h * 0.6f, iconP)
                c.drawLine(cx + h * 0.62f, cy - h * 0.6f, cx + h * 0.62f, cy + h * 0.6f, iconP)
                iconP.style = Paint.Style.FILL
                path.reset()
                path.moveTo(cx - h * 0.18f, cy - h * 0.3f)
                path.lineTo(cx + h * 0.3f, cy)
                path.lineTo(cx - h * 0.18f, cy + h * 0.3f)
                path.close()
                c.drawPath(path, iconP)
            }
            I_GAME -> {
                // mando: cuerpo con asas, cruceta y cuatro botones
                path.reset()
                path.moveTo(cx - h * 0.55f, cy - h * 0.38f)
                path.lineTo(cx + h * 0.55f, cy - h * 0.38f)
                path.cubicTo(cx + h * 0.95f, cy - h * 0.38f, cx + h * 1.05f, cy + h * 0.55f, cx + h * 0.78f, cy + h * 0.6f)
                path.cubicTo(cx + h * 0.55f, cy + h * 0.65f, cx + h * 0.42f, cy + h * 0.22f, cx + h * 0.2f, cy + h * 0.22f)
                path.lineTo(cx - h * 0.2f, cy + h * 0.22f)
                path.cubicTo(cx - h * 0.42f, cy + h * 0.22f, cx - h * 0.55f, cy + h * 0.65f, cx - h * 0.78f, cy + h * 0.6f)
                path.cubicTo(cx - h * 1.05f, cy + h * 0.55f, cx - h * 0.95f, cy - h * 0.38f, cx - h * 0.55f, cy - h * 0.38f)
                path.close()
                c.drawPath(path, iconP)
                iconP.strokeWidth = s * 0.07f
                c.drawLine(cx - h * 0.62f, cy - h * 0.05f, cx - h * 0.3f, cy - h * 0.05f, iconP)
                c.drawLine(cx - h * 0.46f, cy - h * 0.21f, cx - h * 0.46f, cy + h * 0.11f, iconP)
                iconP.style = Paint.Style.FILL
                val bx = cx + h * 0.46f
                val by = cy - h * 0.05f
                val br = h * 0.07f
                c.drawCircle(bx, by - h * 0.15f, br, iconP)
                c.drawCircle(bx, by + h * 0.15f, br, iconP)
                c.drawCircle(bx - h * 0.15f, by, br, iconP)
                c.drawCircle(bx + h * 0.15f, by, br, iconP)
            }
            I_SOCIAL -> {
                // dos bocadillos
                r.set(cx - h * 0.9f, cy - h * 0.65f, cx + h * 0.25f, cy + h * 0.1f)
                c.drawRoundRect(r, h * 0.3f, h * 0.3f, iconP)
                r.set(cx - h * 0.25f, cy - h * 0.05f, cx + h * 0.9f, cy + h * 0.7f)
                c.drawRoundRect(r, h * 0.3f, h * 0.3f, iconP)
                iconP.style = Paint.Style.FILL
                for (j in 0..2) c.drawCircle(cx + h * (0.05f + j * 0.25f), cy + h * 0.33f, h * 0.06f, iconP)
            }
            I_APPS -> {
                // cuadrícula de 3 × 3
                iconP.style = Paint.Style.FILL
                for (yy in -1..1) for (xx in -1..1) {
                    r.set(cx + xx * h * 0.6f - h * 0.2f, cy + yy * h * 0.6f - h * 0.2f, cx + xx * h * 0.6f + h * 0.2f, cy + yy * h * 0.6f + h * 0.2f)
                    c.drawRoundRect(r, h * 0.08f, h * 0.08f, iconP)
                }
            }
            else -> {
                // salir: flecha hacia una puerta
                r.set(cx - h * 0.2f, cy - h * 0.7f, cx + h * 0.75f, cy + h * 0.7f)
                c.drawRoundRect(r, s * 0.05f, s * 0.05f, iconP)
                c.drawLine(cx - h * 0.8f, cy, cx + h * 0.25f, cy, iconP)
                c.drawLine(cx - h * 0.45f, cy - h * 0.32f, cx - h * 0.8f, cy, iconP)
                c.drawLine(cx - h * 0.45f, cy + h * 0.32f, cx - h * 0.8f, cy, iconP)
            }
        }
        iconP.clearShadowLayer()
    }

    // ---------------------------------------------------------------- Intro y destellos
    private fun drawIntro(c: Canvas, w: Float, h: Float, t: Float) {
        // negro que se abre (encendido): primero todo negro, luego se retira
        val blackA = 1f - clamp01((t - 1.05f) / 0.45f)
        if (blackA > 0f) {
            fillP.color = Color.BLACK
            fillP.alpha = (255f * blackA).toInt()
            c.drawRect(0f, 0f, w, h, fillP)
        }
        // línea de encendido que se abre desde el centro
        val lk = clamp01(t / 0.35f)
        val lineA = 1f - clamp01((t - 0.35f) / 0.45f)
        if (lineA > 0f) {
            fillP.color = Color.WHITE
            fillP.alpha = (255f * lineA).toInt()
            val lw = w * easeOut(lk)
            val lh = dp(2.5f) + h * 0.5f * clamp01((t - 0.3f) / 0.25f) * lineA
            r.set(w / 2f - lw / 2f, h / 2f - lh / 2f, w / 2f + lw / 2f, h / 2f + lh / 2f)
            c.drawRoundRect(r, lh / 2f, lh / 2f, fillP)
        }
        // partículas que salen disparadas
        val pk = clamp01((t - 0.45f) / 0.9f)
        if (pk > 0f && pk < 1f && S.b(S.GM_FX)) {
            val maxR = max(w, h) * 0.6f
            for (i in 0 until PN) {
                val d = maxR * easeOut(pk) * ps[i]
                val x = w / 2f + cos(pa[i]) * d
                val y = h / 2f + sin(pa[i]) * d * 0.7f
                val tail = d * 0.18f
                lineP.color = if (i % 3 == 0) 0xFF7FE7FF.toInt() else if (i % 3 == 1) 0xFFFF6BD5.toInt() else Color.WHITE
                lineP.alpha = (255f * (1f - pk)).toInt()
                lineP.strokeWidth = dp(2f) * pz[i]
                c.drawLine(x - cos(pa[i]) * tail, y - sin(pa[i]) * tail * 0.7f, x, y, lineP)
            }
        }
        // título: entra grande, con el color desfasado (rojo/cian) que se junta, y un barrido de luz
        val tk = clamp01((t - 0.3f) / 0.55f)
        val tOut = clamp01((t - 1.25f) / 0.45f)
        if (tk > 0f && tOut < 1f) {
            val sc = lerp(1.7f, 1f, easeOut(tk))
            val ta = clamp01(tk * 1.6f) * (1f - tOut)
            val ty = h * 0.5f - tOut * h * 0.12f
            titleP.textSize = u * 13f
            val off = u * 2.2f * (1f - easeOut(tk)) + (if (tk < 1f) u * 0.6f * sin(t * 80f) else 0f)
            c.save()
            c.scale(sc, sc, w / 2f, ty)
            titleP.color = 0xFFFF2E63.toInt()
            titleP.alpha = (180f * ta).toInt()
            c.drawText("GAMING MODE", w / 2f - off, ty + titleP.textSize * 0.35f, titleP)
            titleP.color = 0xFF08D9D6.toInt()
            titleP.alpha = (180f * ta).toInt()
            c.drawText("GAMING MODE", w / 2f + off, ty + titleP.textSize * 0.35f, titleP)
            titleP.color = Color.WHITE
            titleP.alpha = (255f * ta).toInt()
            c.drawText("GAMING MODE", w / 2f, ty + titleP.textSize * 0.35f, titleP)
            // barrido de luz por encima del título
            val sk = clamp01((t - 0.6f) / 0.5f)
            if (sk > 0f && sk < 1f) {
                val tw = titleP.measureText("GAMING MODE")
                val sx = w / 2f - tw / 2f + tw * sk
                fillP.color = Color.WHITE
                fillP.alpha = (120f * ta * (1f - sk)).toInt()
                r.set(sx - u * 3f, ty - titleP.textSize * 0.6f, sx + u * 3f, ty + titleP.textSize * 0.6f)
                c.save()
                c.rotate(18f, sx, ty)
                c.drawRoundRect(r, u * 3f, u * 3f, fillP)
                c.restore()
            }
            c.restore()
            txt.textSize = u * 3.8f
            txt.textAlign = Paint.Align.CENTER
            txt.alpha = (200f * ta * clamp01((t - 0.7f) / 0.3f)).toInt()
            c.drawText("Nioro Launcher", w / 2f, ty + titleP.textSize * 1.25f, txt)
        }
    }

    /** destello al abrir una app: anillo que crece y partículas */
    private fun drawBurst(c: Canvas, k: Float) {
        val x = burstC[0]
        val y = burstC[1]
        val big = max(width, height) * 0.7f
        // fogonazo de toda la pantalla, muy breve
        val flash = clamp01(1f - k * 4f)
        if (flash > 0f) {
            fillP.color = Color.WHITE
            fillP.alpha = (70f * flash).toInt()
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillP)
        }
        lineP.color = Color.WHITE
        lineP.alpha = (220f * (1f - k)).toInt()
        lineP.strokeWidth = dp(3f) * (1f - k) + dp(0.5f)
        c.drawCircle(x, y, big * easeOut(k) * 0.5f, lineP)
        lineP.alpha = (120f * (1f - k)).toInt()
        c.drawCircle(x, y, big * easeOut(k) * 0.3f, lineP)
        if (!S.b(S.GM_FX)) return
        for (i in 0 until PN) {
            val d = big * 0.55f * easeOut(k) * ps[i]
            val px = x + cos(pa[i]) * d
            val py = y + sin(pa[i]) * d
            fillP.color = if (i % 2 == 0) 0xFF7FE7FF.toInt() else Color.WHITE
            fillP.alpha = (255f * (1f - k)).toInt()
            c.drawCircle(px, py, dp(2.2f) * pz[i] * (1f - k * 0.5f), fillP)
        }
    }

    // ---------------------------------------------------------------- Toques
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
    private var vt: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var axis = 0 // 0 nada, 1 horizontal (categorías), 2 vertical (apps)
    private var startCat = 0f
    private var startItem = 0f
    private var multi = false
    private var longFired = false
    private var downItem = -1
    private val longRun = Runnable {
        val c = cats.getOrNull(curCat) ?: return@Runnable
        val it = c.items.getOrNull(downItem) ?: return@Runnable
        val e = it.e ?: return@Runnable
        if (axis != 0) return@Runnable
        longFired = true
        host.appMenu(e, iconRect(downItem))
    }

    private fun iconRect(k: Int): RectF {
        val c = cats[curCat]
        val y = itemY(k, c.pos.value)
        val ic = u * 13f
        return RectF(selX() - ic / 2f, y - ic / 2f, selX() + ic / 2f, y + ic / 2f)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (exitAt >= 0L) return true
        val x = ev.x
        val y = ev.y
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                poke()
                multi = false
                axis = 0
                longFired = false
                downX = x
                downY = y
                vt?.recycle()
                vt = VelocityTracker.obtain().also { it.addMovement(ev) }
                catSp.snap(catSp.value)
                val c = cats[curCat]
                c.pos.snap(c.pos.value)
                startCat = catSp.value
                startItem = c.pos.value
                downItem = itemAt(x, y)
                removeCallbacks(longRun)
                if (downItem >= 0) postDelayed(longRun, S.f(S.G_ICON_LONG_MS).toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // varios dedos (p. ej. los 3 toques con 3 dedos para salir): no se mueve nada
                multi = true
                removeCallbacks(longRun)
                settle(0f, 0f)
            }
            MotionEvent.ACTION_MOVE -> {
                if (multi) return true
                vt?.addMovement(ev)
                val dx = x - downX
                val dy = y - downY
                if (axis == 0 && (abs(dx) > slop || abs(dy) > slop)) {
                    axis = if (abs(dx) > abs(dy)) 1 else 2
                    removeCallbacks(longRun)
                }
                if (axis == 1) {
                    catSp.snap(rubberIdx(startCat - dx / catStep(), cats.size - 1))
                    curCat = catSp.value.roundToInt().coerceIn(0, cats.size - 1)
                    poke()
                } else if (axis == 2) {
                    val c = cats[curCat]
                    c.pos.snap(rubberIdx(startItem - dy / itemStep(), c.items.size - 1))
                    poke()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longRun)
                vt?.addMovement(ev)
                vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                val vy = vt?.yVelocity ?: 0f
                vt?.recycle()
                vt = null
                if (multi) {
                    multi = false
                    return true
                }
                if (axis != 0) settle(vx, vy)
                else if (ev.actionMasked == MotionEvent.ACTION_UP && !longFired) tap(x, y)
                axis = 0
            }
        }
        return true
    }

    private fun rubberIdx(v: Float, last: Int): Float = when {
        v < 0f -> v * 0.3f
        v > last -> last + (v - last) * 0.3f
        else -> v
    }

    private fun settle(vx: Float, vy: Float) {
        if (axis == 1 || axis == 0) {
            val old = curCat
            val t = (catSp.value - vx / catStep() * 0.12f).roundToInt().coerceIn(0, cats.size - 1)
            if (axis == 1) catSp.velocity = flingVel(-vx / catStep(), catSp.value, t.toFloat(), catSp)
            selectCat(t)
            if (t == old && axis == 1) catSp.to(t.toFloat())
        }
        if (axis == 2) {
            val c = cats[curCat]
            val last = max(0, c.items.size - 1)
            val t = (c.pos.value - vy / itemStep() * 0.18f).roundToInt().coerceIn(0, last)
            c.pos.velocity = flingVel(-vy / itemStep(), c.pos.value, t.toFloat(), c.pos)
            selectItem(t)
        }
        ticker.kick()
    }

    /**
     * velocidad del dedo (en filas por segundo) para que el resorte la continúe sin frenazo al soltar.
     * Se limita a lo que el resorte puede frenar antes de su destino: así no se pasa de largo en los bordes.
     */
    private fun flingVel(v: Float, value: Float, target: Float, sp: SpringValue): Float {
        val dist = target - value
        val cap = if (v * dist > 0f) kotlin.math.sqrt(sp.stiffness) * abs(dist) + 1f else 1f
        return v.coerceIn(-cap, cap)
    }

    private fun selectCat(i: Int) {
        val t = i.coerceIn(0, cats.size - 1)
        catSp.to(t.toFloat())
        if (t != curCat || abs(catSp.value - t) > 0.5f) {
            streakDir = if (t >= curCat) 1f else -1f
            streakAt = now()
            pulseAt = now()
            Hx.fire(this, S.HE_PAGE)
        }
        curCat = t
        poke()
    }

    private fun selectItem(k: Int) {
        val c = cats[curCat]
        val t = k.coerceIn(0, max(0, c.items.size - 1))
        if (t != c.pos.target.roundToInt()) {
            pulseAt = now()
            Hx.fire(this, S.HE_DOCK)
        }
        c.pos.to(t.toFloat())
        poke()
    }

    /** elemento de la columna bajo el dedo (-1 = ninguno) */
    private fun itemAt(x: Float, y: Float): Int {
        val c = cats.getOrNull(curCat) ?: return -1
        if (x < selX() - u * 10f) return -1
        var best = -1
        var bd = itemStep() * 0.55f
        for (k in c.items.indices) {
            val d = abs(y - itemY(k, c.pos.value))
            if (d < bd) {
                bd = d
                best = k
            }
        }
        return best
    }

    private fun tap(x: Float, y: Float) {
        // un icono de la barra: esa categoría
        val by = barY()
        if (abs(y - by) < u * 9f) {
            for (i in cats.indices) {
                val cx = selX() + (i - catSp.value) * catStep()
                if (abs(x - cx) < catStep() * 0.5f) {
                    selectCat(i)
                    return
                }
            }
        }
        val k = itemAt(x, y)
        if (k < 0) return
        val c = cats[curCat]
        if (k == c.pos.target.roundToInt()) activate(k) else selectItem(k)
    }

    /** abrir el elemento [k] de la categoría actual */
    private fun activate(k: Int) {
        val c = cats[curCat]
        val it = c.items.getOrNull(k) ?: return
        val rr = iconRect(k)
        burstC[0] = rr.centerX()
        burstC[1] = rr.centerY()
        when (it.action) {
            A_APP -> {
                val e = it.e ?: return
                if (S.b(S.GM_FX) && !S.b(S.P_REDUCE)) {
                    seedParticles()
                    burstAt = now()
                }
                poke()
                host.launch(e, rr)
            }
            A_EXIT -> host.exitGaming()
            A_NIORO -> host.openSettings()
            A_SYSTEM -> it.sysAction?.let { a -> host.openSystem(a) }
        }
    }

    // ---------------------------------------------------------------- Mando y teclado
    /** cruceta, A/B, L1/R1 de un mando (o flechas y Enter de un teclado) */
    fun key(code: Int): Boolean {
        if (exitAt >= 0L) return true
        val c = cats[curCat]
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> selectCat(curCat - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> selectCat(curCat + 1)
            KeyEvent.KEYCODE_DPAD_UP -> selectItem(c.pos.target.roundToInt() - 1)
            KeyEvent.KEYCODE_DPAD_DOWN -> selectItem(c.pos.target.roundToInt() + 1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> activate(c.pos.target.roundToInt())
            KeyEvent.KEYCODE_BUTTON_START -> selectCat(I_SETTINGS)
            else -> return false
        }
        ticker.kick()
        return true
    }
}
