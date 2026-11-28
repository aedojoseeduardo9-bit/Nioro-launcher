package com.nioro.launcher

import android.Manifest
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.CalendarContract
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * Lo que muestra Nioro Box, sacado solo del propio móvil: batería, memoria, red, tiempo (Open-Meteo, sin
 * cuenta ni clave), calendario, música que suena, notificaciones y el estado de temporizadores y listas.
 * Nada se mide mientras el panel no está abierto (cero trabajo en reposo).
 */
object BoxData {
    private val main = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()

    /** el panel abierto se repinta cuando llega algo nuevo (null = panel cerrado) */
    var onChange: (() -> Unit)? = null
    private fun changed() {
        main.post { onChange?.invoke() }
    }

    fun has(ctx: Context, perm: String): Boolean = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    // ================================================================ Batería
    var batLevel = -1
    var batPlugged = false
    var batFull = false
    var batTemp = 0f

    fun onBattery(i: Intent) {
        val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        batLevel = if (lvl >= 0 && sc > 0) lvl * 100 / sc else -1
        batPlugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        batFull = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_FULL
        batTemp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
    }

    // ================================================================ Memoria, almacenamiento y red
    const val HIST = 48
    val ramHist = FloatArray(HIST)
    val netHist = FloatArray(HIST)
    var histPos = 0
        private set
    var histCount = 0
        private set
    var ramUsed = 0L
    var ramTotal = 0L
    var stoUsed = 0L
    var stoTotal = 0L
    var rxRate = 0f
    var txRate = 0f
    private var lastRx = -1L
    private var lastTx = -1L
    private var lastNetT = 0L
    private var stoT = 0L
    private val memInfo = ActivityManager.MemoryInfo()

    /** al abrir el panel la red se vuelve a medir desde cero */
    fun resetSampling() {
        lastRx = -1L
        lastTx = -1L
    }

    fun sample(ctx: Context) {
        try {
            ctx.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memInfo)
            ramTotal = memInfo.totalMem
            ramUsed = memInfo.totalMem - memInfo.availMem
        } catch (t: Throwable) {
        }
        val now = SystemClock.elapsedRealtime()
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        if (rx >= 0 && tx >= 0) {
            if (lastRx >= 0 && now > lastNetT) {
                val dt = (now - lastNetT) / 1000f
                rxRate = (rx - lastRx).coerceAtLeast(0L) / dt
                txRate = (tx - lastTx).coerceAtLeast(0L) / dt
            }
            lastRx = rx
            lastTx = tx
            lastNetT = now
        }
        ramHist[histPos] = if (ramTotal > 0) ramUsed.toFloat() / ramTotal else 0f
        netHist[histPos] = rxRate + txRate
        histPos = (histPos + 1) % HIST
        if (histCount < HIST) histCount++
        if (stoTotal == 0L || now - stoT > 60_000L) {
            stoT = now
            try {
                val st = StatFs(Environment.getDataDirectory().path)
                stoTotal = st.totalBytes
                stoUsed = st.totalBytes - st.availableBytes
            } catch (t: Throwable) {
            }
        }
    }

    // ================================================================ Próxima alarma
    var alarmAt = 0L
    fun refreshAlarm(ctx: Context) {
        alarmAt = try {
            ctx.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime ?: 0L
        } catch (t: Throwable) {
            0L
        }
    }

    // ================================================================ Tiempo (Open-Meteo)
    class Hour(val t: Long, val temp: Float, val code: Int, val day: Boolean)
    class Day(val t: Long, val code: Int, val max: Float, val min: Float, val rise: Long, val set: Long, val uv: Float)

    /** 0 = falta el permiso de ubicación, 1 = buscando, 2 = listo, 3 = error */
    var wState = 0
    var wErr = ""
    var wTemp = 0f
    var wFeels = 0f
    var wCode = 0
    var wDay = true
    var wHum = 0
    var wWind = 0f
    var hours: List<Hour> = emptyList()
    var days: List<Day> = emptyList()
    var place = ""
    var wTime = 0L
    private var wUnitF = false
    private var wBusy = false
    private var wLoaded = false
    private var locListener: LocationListener? = null

    fun locOk(ctx: Context): Boolean = has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** el día de hoy en el pronóstico (salida y puesta del sol) */
    fun today(now: Long): Day? {
        var best: Day? = null
        for (d in days) if (d.t <= now) best = d
        return best
    }

    private fun loadCachedWeather(ctx: Context) {
        if (wLoaded) return
        wLoaded = true
        val p = Box.prefs(ctx)
        val raw = p.getString("w.json", null) ?: return
        try {
            parseWeather(JSONObject(raw))
            place = p.getString("w.place", "") ?: ""
            wTime = p.getLong("w.time", 0L)
            wUnitF = p.getBoolean("w.f", false)
            wState = 2
        } catch (t: Throwable) {
        }
    }

    fun refreshWeather(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        loadCachedWeather(app)
        if (!locOk(app)) {
            if (wState != 2) wState = 0
            return
        }
        val wantF = S.i(S.BX_TEMP) == 1
        val fresh = System.currentTimeMillis() - wTime < 30 * 60_000L && wUnitF == wantF
        if (wBusy || locListener != null || (!force && fresh && wState == 2)) return
        val loc = lastLocation(app)
        if (loc != null) fetchWeather(app, loc.latitude, loc.longitude, wantF) else requestFix(app, wantF)
    }

    private fun lastLocation(ctx: Context): Location? {
        var best: Location? = null
        try {
            val lm = ctx.getSystemService(LocationManager::class.java)
            if (lm != null) for (pr in lm.getProviders(true)) {
                val l = try {
                    lm.getLastKnownLocation(pr)
                } catch (t: Throwable) {
                    null
                } ?: continue
                if (best == null || l.time > best.time) best = l
            }
        } catch (t: Throwable) {
        }
        if (best == null) {
            val p = Box.prefs(ctx)
            if (p.contains("w.lat")) {
                val l = Location("cache")
                l.latitude = p.getFloat("w.lat", 0f).toDouble()
                l.longitude = p.getFloat("w.lon", 0f).toDouble()
                return l
            }
        }
        return best
    }

    private fun requestFix(ctx: Context, wantF: Boolean) {
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        val prov = when {
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            else -> {
                if (wState != 2) {
                    wState = 3
                    wErr = "Activa la ubicación del móvil para ver el tiempo"
                }
                changed()
                return
            }
        }
        // Android 10 necesita los cuatro métodos (los que no hacen nada también)
        val l = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                stopFix(ctx)
                fetchWeather(ctx, loc.latitude, loc.longitude, wantF)
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        locListener = l
        if (wState != 2) wState = 1
        try {
            lm.requestLocationUpdates(prov, 0L, 0f, l, Looper.getMainLooper())
        } catch (t: Throwable) {
            locListener = null
            if (wState != 2) wState = 3
            return
        }
        main.postDelayed({
            if (locListener === l) {
                stopFix(ctx)
                if (wState == 1) {
                    wState = 3
                    wErr = "No se encontró tu ubicación"
                }
                onChange?.invoke()
            }
        }, 60_000L)
    }

    private fun stopFix(ctx: Context) {
        val l = locListener ?: return
        locListener = null
        try {
            ctx.getSystemService(LocationManager::class.java)?.removeUpdates(l)
        } catch (t: Throwable) {
        }
    }

    private fun fmt(d: Double): String = String.format(Locale.US, "%.3f", d)

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "NioroLauncher")
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP " + c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun fetchWeather(ctx: Context, lat: Double, lon: Double, f: Boolean) {
        if (wBusy) return
        wBusy = true
        if (wState != 2) wState = 1
        exec.execute {
            try {
                val u = "https://api.open-meteo.com/v1/forecast?latitude=" + fmt(lat) + "&longitude=" + fmt(lon) +
                    "&current=temperature_2m,apparent_temperature,relative_humidity_2m,is_day,weather_code,wind_speed_10m" +
                    "&hourly=temperature_2m,weather_code,is_day" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max" +
                    "&timezone=auto&forecast_days=7&timeformat=unixtime" +
                    (if (f) "&temperature_unit=fahrenheit" else "")
                val txt = httpGet(u)
                val o = JSONObject(txt)
                var name = ""
                try {
                    @Suppress("DEPRECATION")
                    val a = Geocoder(ctx, Locale("es")).getFromLocation(lat, lon, 1)?.firstOrNull()
                    name = a?.locality ?: a?.subAdminArea ?: a?.adminArea ?: ""
                } catch (t: Throwable) {
                }
                main.post {
                    try {
                        parseWeather(o)
                        place = name
                        wTime = System.currentTimeMillis()
                        wUnitF = f
                        wState = 2
                        Box.prefs(ctx).edit().putString("w.json", txt).putString("w.place", name)
                            .putLong("w.time", wTime).putBoolean("w.f", f)
                            .putFloat("w.lat", lat.toFloat()).putFloat("w.lon", lon.toFloat()).apply()
                    } catch (t: Throwable) {
                        if (wState != 2) {
                            wState = 3
                            wErr = "No se pudo leer el tiempo"
                        }
                    }
                    wBusy = false
                    onChange?.invoke()
                }
            } catch (t: Throwable) {
                main.post {
                    wBusy = false
                    if (wState != 2) {
                        wState = 3
                        wErr = "Sin conexión para cargar el tiempo"
                    }
                    onChange?.invoke()
                }
            }
        }
    }

    private fun parseWeather(o: JSONObject) {
        val cur = o.getJSONObject("current")
        wTemp = cur.optDouble("temperature_2m", 0.0).toFloat()
        wFeels = cur.optDouble("apparent_temperature", 0.0).toFloat()
        wHum = cur.optInt("relative_humidity_2m", 0)
        wDay = cur.optInt("is_day", 1) == 1
        wCode = cur.optInt("weather_code", 0)
        wWind = cur.optDouble("wind_speed_10m", 0.0).toFloat()
        val h = o.getJSONObject("hourly")
        val ht = h.getJSONArray("time")
        val hT = h.getJSONArray("temperature_2m")
        val hc = h.getJSONArray("weather_code")
        val hd = h.getJSONArray("is_day")
        val hl = ArrayList<Hour>(ht.length())
        for (i in 0 until ht.length()) {
            hl.add(Hour(ht.getLong(i) * 1000L, hT.optDouble(i, 0.0).toFloat(), hc.optInt(i, 0), hd.optInt(i, 1) == 1))
        }
        val d = o.getJSONObject("daily")
        val dt = d.getJSONArray("time")
        val dc = d.getJSONArray("weather_code")
        val dmax = d.getJSONArray("temperature_2m_max")
        val dmin = d.getJSONArray("temperature_2m_min")
        val rise = d.getJSONArray("sunrise")
        val set = d.getJSONArray("sunset")
        val uv = d.optJSONArray("uv_index_max")
        val dl = ArrayList<Day>(dt.length())
        for (i in 0 until dt.length()) {
            dl.add(Day(dt.getLong(i) * 1000L, dc.optInt(i, 0), dmax.optDouble(i, 0.0).toFloat(),
                dmin.optDouble(i, 0.0).toFloat(), rise.optLong(i, 0L) * 1000L, set.optLong(i, 0L) * 1000L,
                uv?.optDouble(i, 0.0)?.toFloat() ?: 0f))
        }
        hours = hl
        days = dl
    }

    fun wDesc(code: Int): String = when (code) {
        0 -> "Despejado"
        1 -> "Casi despejado"
        2 -> "Parcialmente nublado"
        3 -> "Nublado"
        45, 48 -> "Niebla"
        51, 53, 55 -> "Llovizna"
        56, 57 -> "Llovizna helada"
        61 -> "Lluvia débil"
        63 -> "Lluvia"
        65 -> "Lluvia fuerte"
        66, 67 -> "Lluvia helada"
        71 -> "Nieve débil"
        73 -> "Nieve"
        75 -> "Nieve fuerte"
        77 -> "Granizo fino"
        80 -> "Chubascos débiles"
        81 -> "Chubascos"
        82 -> "Chubascos fuertes"
        85, 86 -> "Chubascos de nieve"
        95 -> "Tormenta"
        96, 99 -> "Tormenta con granizo"
        else -> "—"
    }

    /** 0 sol, 1 sol y nubes, 2 nubes, 3 niebla, 4 llovizna, 5 lluvia, 6 nieve, 7 tormenta */
    fun wIcon(code: Int): Int = when (code) {
        0 -> 0
        1, 2 -> 1
        3 -> 2
        45, 48 -> 3
        51, 53, 55, 56, 57 -> 4
        61, 63, 65, 66, 67, 80, 81, 82 -> 5
        71, 73, 75, 77, 85, 86 -> 6
        95, 96, 99 -> 7
        else -> 2
    }

    // ================================================================ Calendario
    class Ev(val id: Long, val title: String, val begin: Long, val end: Long, val allDay: Boolean, val color: Int, val where: String)

    var events: List<Ev> = emptyList()
    private var calT = 0L

    fun calOk(ctx: Context): Boolean = has(ctx, Manifest.permission.READ_CALENDAR)

    fun refreshCalendar(ctx: Context, force: Boolean = false) {
        if (!calOk(ctx)) {
            events = emptyList()
            return
        }
        val now = System.currentTimeMillis()
        if (!force && now - calT < 5 * 60_000L) return
        calT = now
        val app = ctx.applicationContext
        exec.execute {
            val out = ArrayList<Ev>()
            try {
                val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
                ContentUris.appendId(b, now - 86_400_000L)
                ContentUris.appendId(b, now + 8 * 86_400_000L)
                val proj = arrayOf(
                    CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                    CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.DISPLAY_COLOR,
                    CalendarContract.Instances.EVENT_LOCATION
                )
                val tz = TimeZone.getDefault()
                app.contentResolver.query(b.build(), proj, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                    while (c.moveToNext()) {
                        val allDay = c.getInt(4) == 1
                        var begin = c.getLong(2)
                        var end = c.getLong(3)
                        if (allDay) {
                            // los eventos de todo el día vienen en UTC: se pasan a la medianoche de aquí
                            begin -= tz.getOffset(begin)
                            end -= tz.getOffset(end)
                        }
                        if (end <= now) continue
                        out.add(Ev(c.getLong(0), c.getString(1) ?: "(sin título)", begin, end, allDay,
                            c.getInt(5), c.getString(6) ?: ""))
                    }
                }
            } catch (t: Throwable) {
            }
            out.sortBy { it.begin }
            main.post {
                events = out
                onChange?.invoke()
            }
        }
    }

    // ================================================================ Música (sesiones multimedia)
    var media: MediaController? = null
        private set
    private var msm: MediaSessionManager? = null
    private var appCtx: Context? = null
    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list) }
    private val mcb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            onChange?.invoke()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            onChange?.invoke()
        }

        override fun onSessionDestroyed() {
            media?.unregisterCallback(this)
            media = null
            reselect()
        }
    }

    fun notiOk(ctx: Context): Boolean = try {
        ctx.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(ComponentName(ctx, NotiListener::class.java)) == true
    } catch (t: Throwable) {
        false
    }

    fun startMedia(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        if (msm != null || !notiOk(app)) return
        try {
            val m = app.getSystemService(MediaSessionManager::class.java) ?: return
            val cn = ComponentName(app, NotiListener::class.java)
            m.addOnActiveSessionsChangedListener(sessions, cn, main)
            msm = m
            pick(m.getActiveSessions(cn))
        } catch (t: Throwable) {
            msm = null
        }
    }

    fun stopMedia() {
        try {
            msm?.removeOnActiveSessionsChangedListener(sessions)
        } catch (t: Throwable) {
        }
        msm = null
        media?.unregisterCallback(mcb)
        media = null
    }

    private fun reselect() {
        val app = appCtx
        val m = msm
        if (app == null || m == null) {
            changed()
            return
        }
        try {
            pick(m.getActiveSessions(ComponentName(app, NotiListener::class.java)))
        } catch (t: Throwable) {
            changed()
        }
    }

    private fun pick(list: List<MediaController>?) {
        var best: MediaController? = null
        if (list != null) {
            for (c in list) if (c.playbackState?.state == PlaybackState.STATE_PLAYING) {
                best = c
                break
            }
            if (best == null) best = list.firstOrNull()
        }
        if (best?.sessionToken != media?.sessionToken) {
            media?.unregisterCallback(mcb)
            media = best
            best?.registerCallback(mcb, main)
        }
        changed()
    }

    fun playing(): Boolean = media?.playbackState?.state == PlaybackState.STATE_PLAYING

    fun position(): Long {
        val st = media?.playbackState ?: return 0L
        var p = st.position
        if (st.state == PlaybackState.STATE_PLAYING && st.lastPositionUpdateTime > 0L) {
            p += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        return p.coerceAtLeast(0L)
    }

    fun duration(): Long = media?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

    fun art(): Bitmap? {
        val m = media?.metadata ?: return null
        return m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    }

    fun title(): String {
        val m = media?.metadata ?: return ""
        return m.getString(MediaMetadata.METADATA_KEY_TITLE) ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
    }

    fun artist(): String {
        val m = media?.metadata ?: return ""
        return m.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
    }

    fun player(): String {
        val pkg = media?.packageName ?: return ""
        return AppRepo.firstOfPackage(pkg)?.label ?: ""
    }

    /** 0 anterior, 1 reproducir/pausar, 2 siguiente (sin permiso: teclas multimedia del sistema) */
    fun mediaCmd(ctx: Context, cmd: Int) {
        val m = media
        if (m != null) {
            val tc = m.transportControls
            when (cmd) {
                0 -> tc.skipToPrevious()
                2 -> tc.skipToNext()
                else -> if (playing()) tc.pause() else tc.play()
            }
            return
        }
        val code = when (cmd) {
            0 -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            2 -> KeyEvent.KEYCODE_MEDIA_NEXT
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        try {
            val am = ctx.getSystemService(AudioManager::class.java) ?: return
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        } catch (t: Throwable) {
        }
    }

    /** abre una notificación o una app de música desde el panel (Android 14 pide permiso explícito) */
    fun send(ctx: Context, pi: PendingIntent?): Boolean {
        if (pi == null) return false
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                val o = ActivityOptions.makeBasic()
                o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(ctx, 0, null, null, null, null, o.toBundle())
            } else {
                pi.send()
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun openPlayer(ctx: Context) {
        val m = media ?: return
        if (send(ctx, m.sessionActivity)) return
        val e = AppRepo.firstOfPackage(m.packageName) ?: return
        try {
            ctx.startActivity(AppRepo.intentFor(e))
        } catch (t: Throwable) {
        }
    }

    // ================================================================ Notificaciones
    class Noti(val key: String, val pkg: String, val title: String, val text: String, val time: Long, val pi: PendingIntent?)

    var notis: List<Noti> = emptyList()
        private set

    /** NotiListener avisa de cambios; solo se recalcula con el panel abierto */
    fun notisChanged() {
        if (onChange == null) return
        main.post {
            rebuildNotis()
            onChange?.invoke()
        }
    }

    fun rebuildNotis() {
        val l = NotiListener.inst
        if (l == null) {
            notis = emptyList()
            return
        }
        val arr: Array<StatusBarNotification> = try {
            l.activeNotifications ?: return
        } catch (t: Throwable) {
            return
        }
        val me = appCtx?.packageName
        val out = ArrayList<Noti>()
        for (sbn in arr) {
            val n = sbn.notification ?: continue
            if (sbn.isOngoing) continue
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            if (sbn.packageName == me) continue
            val ex = n.extras ?: continue
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = (ex.getCharSequence(Notification.EXTRA_TEXT) ?: ex.getCharSequence(Notification.EXTRA_BIG_TEXT))
                ?.toString()?.replace('\n', ' ') ?: ""
            if (title.isEmpty() && text.isEmpty()) continue
            out.add(Noti(sbn.key, sbn.packageName, title, text, sbn.postTime, n.contentIntent))
        }
        out.sortByDescending { it.time }
        notis = if (out.size > 30) ArrayList(out.subList(0, 30)) else out
    }

    fun openNoti(ctx: Context, i: Int) {
        val n = notis.getOrNull(i) ?: return
        if (!send(ctx, n.pi)) {
            val e = AppRepo.firstOfPackage(n.pkg) ?: return
            try {
                ctx.startActivity(AppRepo.intentFor(e))
            } catch (t: Throwable) {
            }
        }
    }

    // ================================================================ Estado guardado (temporizadores, listas...)
    private var loaded = false
    private var sp: SharedPreferences? = null

    var timerEnd = 0L
    var timerLeft = 0L
    var timerDur = 0L
    var swStart = 0L
    var swAcc = 0L
    var focusEnd = 0L
    var focusLeft = 0L
    var focusBreak = false
    var focusDone = 0
    var counter = 0
    var water = 0
    var note = ""
    var quoteShift = 0
    val checks = ArrayList<String>()
    val checked = HashSet<Int>()
    val cities = ArrayList<String>()
    val appKeys = ArrayList<String>()
    private var day = 0

    const val FOCUS_MS = 25 * 60_000L
    const val BREAK_MS = 5 * 60_000L
    const val WATER_GOAL = 8

    fun dayKey(): Int {
        val c = Calendar.getInstance()
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
    }

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = Box.prefs(ctx)
        sp = p
        timerEnd = p.getLong("t.end", 0L)
        timerLeft = p.getLong("t.left", 0L)
        timerDur = p.getLong("t.dur", 0L)
        swStart = p.getLong("sw.start", 0L)
        swAcc = p.getLong("sw.acc", 0L)
        focusEnd = p.getLong("f.end", 0L)
        focusLeft = p.getLong("f.left", 0L)
        focusBreak = p.getBoolean("f.break", false)
        focusDone = p.getInt("f.done", 0)
        counter = p.getInt("count", 0)
        water = p.getInt("water", 0)
        note = p.getString("note", "") ?: ""
        quoteShift = p.getInt("quote", 0)
        day = p.getInt("day", 0)
        checks.clear()
        val cl = p.getString("checks", null)
        if (cl == null) checks.addAll(listOf("Beber agua", "Estirarse", "Ordenar el escritorio"))
        else checks.addAll(cl.split('\n').filter { it.isNotBlank() })
        checked.clear()
        p.getString("checked", "")?.split(',')?.forEach { s -> s.toIntOrNull()?.let { checked.add(it) } }
        cities.clear()
        val ci = p.getString("cities", null)
        if (ci == null) cities.addAll(listOf("Europe/Madrid", "America/New_York", "Europe/London", "Asia/Tokyo"))
        else cities.addAll(ci.split(',').filter { it.isNotBlank() })
        appKeys.clear()
        val ak = p.getString("apps", null)
        if (ak == null) appKeys.addAll(Prefs.dockKeys()) else appKeys.addAll(ak.split('\n').filter { it.isNotBlank() })
        newDay()
    }

    /** lista de hoy, vasos de agua y sesiones de enfoque empiezan de cero cada día */
    fun newDay(): Boolean {
        val k = dayKey()
        if (k == day) return false
        day = k
        checked.clear()
        water = 0
        focusDone = 0
        save()
        return true
    }

    fun save() {
        val p = sp ?: return
        p.edit()
            .putLong("t.end", timerEnd).putLong("t.left", timerLeft).putLong("t.dur", timerDur)
            .putLong("sw.start", swStart).putLong("sw.acc", swAcc)
            .putLong("f.end", focusEnd).putLong("f.left", focusLeft).putBoolean("f.break", focusBreak)
            .putInt("f.done", focusDone).putInt("count", counter).putInt("water", water)
            .putString("note", note).putInt("quote", quoteShift).putInt("day", day)
            .putString("checks", checks.joinToString("\n"))
            .putString("checked", checked.joinToString(","))
            .putString("cities", cities.joinToString(","))
            .putString("apps", appKeys.joinToString("\n"))
            .apply()
    }

    private fun now(): Long = System.currentTimeMillis()

    // ---- temporizador
    fun timerActive(): Boolean = timerEnd > 0L || timerLeft > 0L
    fun timerRunning(): Boolean = timerEnd > 0L
    fun timerRemaining(): Long = if (timerEnd > 0L) (timerEnd - now()).coerceAtLeast(0L) else timerLeft

    fun timerStart(ms: Long) {
        timerDur = ms
        timerEnd = now() + ms
        timerLeft = 0L
        save()
    }

    fun timerToggle() {
        if (timerEnd > 0L) {
            timerLeft = (timerEnd - now()).coerceAtLeast(1L)
            timerEnd = 0L
        } else if (timerLeft > 0L) {
            timerEnd = now() + timerLeft
            timerLeft = 0L
        }
        save()
    }

    fun timerReset() {
        timerEnd = 0L
        timerLeft = 0L
        timerDur = 0L
        save()
    }

    // ---- cronómetro
    fun swRunning(): Boolean = swStart > 0L
    fun swElapsed(): Long = swAcc + if (swStart > 0L) (now() - swStart).coerceAtLeast(0L) else 0L

    fun swToggle() {
        if (swStart > 0L) {
            swAcc += (now() - swStart).coerceAtLeast(0L)
            swStart = 0L
        } else swStart = now()
        save()
    }

    fun swReset() {
        swStart = 0L
        swAcc = 0L
        save()
    }

    // ---- enfoque (pomodoro: 25 min de trabajo, 5 de descanso)
    fun focusLen(): Long = if (focusBreak) BREAK_MS else FOCUS_MS
    fun focusRunning(): Boolean = focusEnd > 0L
    fun focusRemaining(): Long = when {
        focusEnd > 0L -> (focusEnd - now()).coerceAtLeast(0L)
        focusLeft > 0L -> focusLeft
        else -> focusLen()
    }

    fun focusToggle() {
        when {
            focusEnd > 0L -> {
                focusLeft = (focusEnd - now()).coerceAtLeast(1L)
                focusEnd = 0L
            }
            focusLeft > 0L -> {
                focusEnd = now() + focusLeft
                focusLeft = 0L
            }
            else -> focusEnd = now() + focusLen()
        }
        save()
    }

    fun focusReset() {
        focusEnd = 0L
        focusLeft = 0L
        focusBreak = false
        save()
    }

    /** termina la fase actual: un enfoque completo suma una sesión */
    fun focusSkip(completed: Boolean) {
        if (completed && !focusBreak) focusDone++
        focusBreak = !focusBreak
        focusEnd = 0L
        focusLeft = 0L
        save()
    }

    // ---- frases (en español; una distinta cada día, o la siguiente al tocarla)
    val QUOTES = arrayOf(
        "Un viaje de mil millas comienza con un solo paso." to "Lao Tse",
        "Caminante, no hay camino, se hace camino al andar." to "Antonio Machado",
        "La paciencia es amarga, pero su fruto es dulce." to "Jean-Jacques Rousseau",
        "Lo que sabemos es una gota de agua; lo que ignoramos es el océano." to "Isaac Newton",
        "No cuentes los días, haz que los días cuenten." to "Muhammad Ali",
        "La simplicidad es la máxima sofisticación." to "Leonardo da Vinci",
        "Quien tiene un porqué para vivir soporta casi cualquier cómo." to "Friedrich Nietzsche",
        "El que lee mucho y anda mucho, ve mucho y sabe mucho." to "Miguel de Cervantes",
        "La vida es aquello que te va sucediendo mientras te empeñas en hacer otros planes." to "John Lennon",
        "Saber que no se sabe, eso es humildad." to "Lao Tse",
        "Haz de tu vida un sueño, y de tu sueño una realidad." to "Antoine de Saint-Exupéry",
        "Lo esencial es invisible a los ojos." to "Antoine de Saint-Exupéry",
        "La imaginación es más importante que el conocimiento." to "Albert Einstein",
        "Si quieres ir rápido, ve solo; si quieres llegar lejos, ve acompañado." to "Proverbio africano",
        "Poco a poco se va lejos." to "Refrán",
        "No hay mal que por bien no venga." to "Refrán",
        "La mejor manera de predecir el futuro es crearlo." to "Peter Drucker",
        "Somos lo que hacemos repetidamente." to "Aristóteles",
        "Conócete a ti mismo." to "Inscripción de Delfos",
        "El tiempo es el mejor autor: siempre encuentra un final perfecto." to "Charles Chaplin",
        "Hoy es el primer día del resto de tu vida." to "Charles Dederich",
        "Donde una puerta se cierra, otra se abre." to "Miguel de Cervantes",
        "Todo parece imposible hasta que se hace." to "Nelson Mandela",
        "La calma es la cuna del poder." to "Josiah Gilbert Holland",
        "Cada día sabemos más y entendemos menos." to "Albert Einstein",
        "El secreto de salir adelante es empezar." to "Mark Twain",
        "Despacio, que tengo prisa." to "Napoleón Bonaparte",
        "Más vale hacer y arrepentirse que no hacer y arrepentirse." to "Giovanni Boccaccio"
    )

    fun quote(): Pair<String, String> {
        val c = Calendar.getInstance()
        val i = ((c.get(Calendar.DAY_OF_YEAR) + quoteShift) % QUOTES.size + QUOTES.size) % QUOTES.size
        return QUOTES[i]
    }

    // ---- relojes del mundo
    val WORLD = arrayOf(
        "Madrid" to "Europe/Madrid", "Londres" to "Europe/London", "París" to "Europe/Paris",
        "Berlín" to "Europe/Berlin", "Roma" to "Europe/Rome", "Lisboa" to "Europe/Lisbon",
        "Moscú" to "Europe/Moscow", "Estambul" to "Europe/Istanbul", "Nueva York" to "America/New_York",
        "Chicago" to "America/Chicago", "Los Ángeles" to "America/Los_Angeles", "Ciudad de México" to "America/Mexico_City",
        "Bogotá" to "America/Bogota", "Lima" to "America/Lima", "Caracas" to "America/Caracas",
        "Santiago" to "America/Santiago", "Buenos Aires" to "America/Argentina/Buenos_Aires",
        "São Paulo" to "America/Sao_Paulo", "Montevideo" to "America/Montevideo", "Dubái" to "Asia/Dubai",
        "Nueva Delhi" to "Asia/Kolkata", "Pekín" to "Asia/Shanghai", "Tokio" to "Asia/Tokyo",
        "Seúl" to "Asia/Seoul", "Sídney" to "Australia/Sydney", "Honolulu" to "Pacific/Honolulu"
    )

    fun cityName(tz: String): String {
        for ((n, z) in WORLD) if (z == tz) return n
        return tz.substringAfterLast('/').replace('_', ' ')
    }
}

/** Escucha las notificaciones (si das permiso): da la música que suena y la lista de avisos del panel. */
class NotiListener : NotificationListenerService() {
    companion object {
        @Volatile
        var inst: NotiListener? = null
            private set
    }

    override fun onListenerConnected() {
        inst = this
        BoxData.notisChanged()
    }

    override fun onListenerDisconnected() {
        if (inst === this) inst = null
    }

    override fun onDestroy() {
        if (inst === this) inst = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        BoxData.notisChanged()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        BoxData.notisChanged()
    }
}
