package com.nioro.launcher

import android.app.ActivityManager
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.StatFs
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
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

    /** textos de un widget, calculados una vez (no en cada fotograma) */
    class Face(val id: String) {
        var big = ""
        var small = ""
        var progress = -1f
        var cal: Calendar = Calendar.getInstance()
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
    private val rr = RectF()
    private const val ACCENT = 0xFF8AB4FF.toInt()

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, maxW: Float, color: Int, bold: Boolean = false) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size
        p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        p.textAlign = Paint.Align.CENTER
        val w = p.measureText(s)
        if (w > maxW && w > 0f) p.textSize = size * maxW / w
        c.drawText(s, x, y, p)
    }

    fun draw(c: Canvas, f: Face, r: RectF) {
        p.style = Paint.Style.FILL
        p.color = 0x8C101426.toInt()
        c.drawRoundRect(r, dp(24f), dp(24f), p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(1f)
        p.color = 0x38FFFFFF
        c.drawRoundRect(r, dp(24f), dp(24f), p)
        val cx = r.centerX()
        val cy = r.centerY()
        val mw = r.width() - dp(24f)
        when (f.id) {
            "analog" -> {
                val rad = min(r.width(), r.height()) / 2f - dp(10f)
                p.style = Paint.Style.STROKE
                p.strokeCap = Paint.Cap.ROUND
                p.color = 0x66FFFFFF
                p.strokeWidth = dp(1.5f)
                c.drawCircle(cx, cy, rad, p)
                val h = f.cal.get(Calendar.HOUR)
                val m = f.cal.get(Calendar.MINUTE)
                fun hand(turn: Float, len: Float, w: Float, color: Int) {
                    val a = turn * 6.2831855f
                    p.color = color
                    p.strokeWidth = dp(w)
                    c.drawLine(cx, cy, cx + sin(a) * len, cy - cos(a) * len, p)
                }
                hand((h + m / 60f) / 12f, rad * 0.5f, 4f, Color.WHITE)
                hand(m / 60f, rad * 0.75f, 2.5f, ACCENT)
            }
            "month" -> {
                text(c, f.small, cx, r.top + dp(19f), dp(13f), mw, ACCENT, true)
                val first = f.cal.clone() as Calendar
                first.set(Calendar.DAY_OF_MONTH, 1)
                val skip = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7
                val days = f.cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                val cw = (r.width() - dp(16f)) / 7f
                val rows = (skip + days + 6) / 7
                val ch = (r.height() - dp(30f)) / rows
                for (d in 1..days) {
                    val k = skip + d - 1
                    val x = r.left + dp(8f) + cw * (k % 7) + cw / 2f
                    val y = r.top + dp(26f) + ch * (k / 7) + ch / 2f
                    if (d == f.cal.get(Calendar.DAY_OF_MONTH)) {
                        p.style = Paint.Style.FILL
                        p.color = ACCENT
                        c.drawCircle(x, y, min(cw, ch) * 0.55f, p)
                    }
                    text(c, d.toString(), x, y + dp(3.5f), dp(10f), cw, Color.WHITE)
                }
            }
            "moon" -> {
                val rad = min(r.width(), r.height()) * 0.24f
                val my = cy - dp(10f)
                p.style = Paint.Style.FILL
                p.color = 0x33FFFFFF
                c.drawCircle(cx, my, rad, p)
                // parte iluminada, por franjas horizontales
                p.color = 0xFFE5E7EB.toInt()
                val k = cos(f.progress * 6.2831855f)
                var y = -rad
                while (y < rad) {
                    val half = kotlin.math.sqrt(max(0f, rad * rad - y * y))
                    val a = if (f.progress < 0.5f) k * half else -half
                    val b = if (f.progress < 0.5f) half else -k * half
                    if (b > a) c.drawRect(cx + a, my + y, cx + b, my + y + dp(1f), p)
                    y += dp(1f)
                }
                text(c, f.small, cx, r.bottom - dp(14f), dp(13f), mw, Color.WHITE)
            }
            "quote", "search" -> {
                text(c, f.big, cx, cy + dp(6f), dp(17f), mw, Color.WHITE, f.id == "quote")
            }
            else -> {
                val bar = f.progress >= 0f
                val up = if (bar) dp(6f) else 0f
                text(c, f.big, cx, cy + dp(6f) - up, dp(if (f.id == "clock") 44f else 28f), mw, Color.WHITE, true)
                text(c, f.small, cx, cy + dp(30f) - up, dp(13f), mw, 0xCCE6E3F0.toInt())
                if (bar) {
                    p.style = Paint.Style.FILL
                    rr.set(r.left + dp(18f), r.bottom - dp(18f), r.right - dp(18f), r.bottom - dp(12f))
                    p.color = 0x33FFFFFF
                    c.drawRoundRect(rr, dp(3f), dp(3f), p)
                    rr.right = rr.left + rr.width() * f.progress.coerceIn(0f, 1f)
                    p.color = ACCENT
                    c.drawRoundRect(rr, dp(3f), dp(3f), p)
                }
            }
        }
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
        fun torchOn(): Boolean
    }

    val items = Widgets.load(ctx)
    private val faces = HashMap<String, Widgets.Face>()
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
        for (it in items) faces[it.id] = Widgets.face(context, it.id, host.torchOn())
        invalidate()
    }

    private fun schedule() {
        removeCallbacks(tick)
        if (windowVisibility == VISIBLE && visibility == VISIBLE && items.isNotEmpty()) post(tick)
    }

    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        schedule()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this) schedule()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        removeCallbacks(hold)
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

    private fun sizeW(wide: Boolean): Float = if (wide) width - dp(32f) else (width - dp(44f)) / 2f
    private val sizeH: Float get() = dp(112f)
    private fun rangeH(): Float = max(1f, height - insetTop - insetBottom - sizeH - dp(110f))

    private fun rectOf(it: Widgets.Item, out: RectF) {
        val w = sizeW(Widgets.kind(it.id)?.wide == true)
        val l = dp(16f) + max(0f, width - dp(32f) - w) * it.fx + (it.page - pagePos) * width
        val t = insetTop + rangeH() * it.fy
        out.set(l, t, l + w, t + sizeH)
    }

    override fun onDraw(c: Canvas) {
        for (it in items) {
            rectOf(it, r)
            if (r.right < 0f || r.left > width) continue
            val f = faces[it.id] ?: continue
            if (held && down === it) {
                c.save()
                c.scale(1.05f, 1.05f, r.centerX(), r.centerY())
                Widgets.draw(c, f, r)
                c.restore()
            } else Widgets.draw(c, f, r)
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
                    val w = sizeW(Widgets.kind(it.id)?.wide == true)
                    val free = width - dp(32f) - w
                    if (free > 1f) it.fx = ((startL + dx - dp(16f)) / free).coerceIn(0f, 1f)
                    it.fy = ((startT + dy - insetTop) / rangeH()).coerceIn(0f, 1f)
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
                        host.widgetTap(it.id)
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

/** El apartado «Widgets»: los 20 con vista previa; tocar uno lo pone o lo quita. */
class WidgetGallery(ctx: Context, private val layer: WidgetLayer, private val onDone: () -> Unit) : FrameLayout(ctx) {
    private class Cell(ctx: Context, val kind: Widgets.Kind, private val layer: WidgetLayer) : View(ctx) {
        private val face = Widgets.face(ctx, kind.id, false)
        private val r = RectF()
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = dp(13f) }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), dp(146f).toInt())

        override fun onDraw(c: Canvas) {
            r.set(dp(6f), dp(6f), width - dp(6f), dp(118f))
            Widgets.draw(c, face, r)
            val on = layer.has(kind.id)
            label.color = if (on) 0xFF8AB4FF.toInt() else Color.WHITE
            c.drawText((if (on) "✓ " else "+ ") + kind.name, width / 2f, dp(137f), label)
        }
    }

    init {
        setBackgroundColor(0xF2060A18.toInt())
        isClickable = true
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun label(s: String, size: Float) = TextView(ctx).apply {
            text = s
            textSize = size
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(8f).toInt(), 0, dp(8f).toInt())
        }
        column.addView(label("Widgets", 24f))
        column.addView(label("Toca para poner o quitar. En el inicio, mantén pulsado un widget para moverlo.", 13f))
        var row: LinearLayout? = null
        for ((i, k) in Widgets.KINDS.withIndex()) {
            if (i % 2 == 0) row = LinearLayout(ctx).also { column.addView(it) }
            val cell = Cell(ctx, k, layer)
            cell.setOnClickListener {
                layer.toggle(k.id)
                cell.invalidate()
            }
            row?.addView(cell, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        column.addView(label("Listo", 18f).apply { setOnClickListener { onDone() } })
        val scroll = ScrollView(ctx)
        scroll.addView(column)
        addView(scroll)
    }

    fun setInsets(top: Int, bottom: Int) = setPadding(dp(10f).toInt(), top, dp(10f).toInt(), bottom)
}
