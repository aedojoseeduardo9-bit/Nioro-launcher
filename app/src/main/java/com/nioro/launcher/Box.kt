package com.nioro.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Nioro Box: el móvil como panel de escritorio (reloj, tiempo, música, agenda, temporizadores, atajos...).
 *
 * La idea y el diseño vienen de PhoneBox (github.com/ersinkoc/phonebox, licencia MIT, de Ersin Koç): páginas
 * en una cuadrícula de 12 × 6, plantillas, widgets en tarjetas oscuras, pantalla de noche y protección OLED.
 * Pero esta versión está hecha desde cero para Nioro: la dibuja el propio launcher y solo usa el móvil,
 * sin programa en el ordenador ni otra app.
 *
 * Aquí: cuándo se abre, el catálogo de widgets, las plantillas de páginas y cómo se guardan.
 */
object Box {
    const val COLS = 12
    const val ROWS = 6

    // ---------------------------------------------------------------- Catálogo de widgets
    val CATS = arrayOf("Hora", "Clima y cielo", "Teléfono", "Música y avisos", "Agenda", "Día a día", "Atajos", "Fotos y personas", "Internet")

    class Kind(
        val id: String, val name: String, val cat: Int,
        val w: Int, val h: Int, val minW: Int, val minH: Int,
        /** color del título pequeño de la tarjeta */
        val color: Int
    )

    private const val C_TIME = 0xFF8AB4FF.toInt()
    private const val C_SKY = 0xFFFFC857.toInt()
    private const val C_DAY = 0xFFC4A1FF.toInt()

    val KINDS = arrayOf(
        Kind("clock", "Reloj", 0, 6, 3, 3, 2, C_TIME),
        Kind("analog", "Reloj analógico", 0, 4, 4, 2, 2, C_TIME),
        Kind("words", "Reloj en palabras", 0, 6, 3, 4, 2, C_TIME),
        Kind("world", "Relojes del mundo", 0, 12, 2, 4, 2, C_TIME),
        Kind("month", "Calendario", 0, 4, 4, 3, 3, 0xFFF472B6.toInt()),
        Kind("progress", "Progreso del tiempo", 0, 4, 3, 3, 2, C_DAY),
        Kind("weather", "Tiempo", 1, 4, 2, 3, 2, C_SKY),
        Kind("hours", "Próximas horas", 1, 8, 2, 4, 2, C_SKY),
        Kind("days", "7 días", 1, 4, 3, 3, 2, C_SKY),
        Kind("sun", "Sol", 1, 4, 3, 3, 2, C_SKY),
        Kind("moon", "Luna", 1, 4, 2, 3, 2, 0xFFCBD5E1.toInt()),
        Kind("battery", "Batería", 2, 3, 3, 2, 2, 0xFF4ADE80.toInt()),
        Kind("ram", "Memoria", 2, 3, 3, 2, 2, 0xFFB28DFF.toInt()),
        Kind("storage", "Almacenamiento", 2, 3, 3, 2, 2, 0xFF22D3EE.toInt()),
        Kind("net", "Red", 2, 3, 3, 2, 2, 0xFFFB923C.toInt()),
        Kind("media", "Ahora suena", 3, 6, 3, 4, 2, 0xFFF472B6.toInt()),
        Kind("notis", "Notificaciones", 3, 4, 4, 3, 2, 0xFFFBBF24.toInt()),
        Kind("agenda", "Agenda", 4, 4, 4, 3, 2, 0xFF60A5FA.toInt()),
        Kind("nextup", "Próximo", 4, 4, 3, 3, 2, 0xFF60A5FA.toInt()),
        Kind("timer", "Temporizador", 5, 4, 3, 3, 2, C_DAY),
        Kind("stopwatch", "Cronómetro", 5, 4, 3, 3, 2, C_DAY),
        Kind("focus", "Enfoque (pomodoro)", 5, 4, 4, 3, 3, 0xFFFF6B6B.toInt()),
        Kind("counter", "Contador", 5, 3, 3, 2, 2, C_DAY),
        Kind("water", "Agua", 5, 3, 3, 2, 2, 0xFF38BDF8.toInt()),
        Kind("checklist", "Lista de hoy", 5, 4, 4, 3, 2, C_DAY),
        Kind("note", "Nota", 5, 4, 3, 2, 2, 0xFFFDE68A.toInt()),
        Kind("quote", "Frase del día", 5, 4, 2, 3, 2, C_DAY),
        Kind("breathe", "Respirar", 5, 3, 3, 2, 2, 0xFF5EEAD4.toInt()),
        Kind("apps", "Atajos de apps", 6, 6, 2, 2, 1, 0xFF94A3B8.toInt()),
        // los 10 de la segunda tanda: los widgets más populares de Android e iPhone
        Kind("photos", "Fotos", 7, 4, 4, 2, 2, 0xFFF9A8D4.toInt()),
        Kind("contacts", "Contactos favoritos", 7, 6, 2, 3, 2, 0xFF86EFAC.toInt()),
        Kind("search", "Buscador", 6, 6, 1, 3, 1, 0xFF93C5FD.toInt()),
        Kind("toggles", "Interruptores", 2, 6, 2, 3, 2, 0xFFFDE047.toInt()),
        Kind("screentime", "Tiempo de pantalla", 2, 4, 3, 3, 2, 0xFFA78BFA.toInt()),
        Kind("countdown", "Cuenta atrás", 4, 3, 3, 2, 2, 0xFFFB7185.toInt()),
        Kind("habits", "Hábitos", 5, 4, 3, 3, 2, 0xFF34D399.toInt()),
        Kind("calc", "Calculadora", 5, 3, 5, 3, 3, 0xFFFCD34D.toInt()),
        Kind("currency", "Divisas", 8, 3, 3, 2, 2, 0xFF6EE7B7.toInt()),
        Kind("news", "Noticias", 8, 6, 4, 3, 2, 0xFF93C5FD.toInt())
    )

    fun kind(id: String): Kind {
        for (k in KINDS) if (k.id == id) return k
        return KINDS[0]
    }

    fun known(id: String): Boolean {
        for (k in KINDS) if (k.id == id) return true
        return false
    }

    // ---------------------------------------------------------------- Páginas
    class Item(var type: String, var x: Int, var y: Int, var w: Int, var h: Int) {
        // colocación propia en vertical (6 columnas); -1 = automática, en orden de lectura
        var px = -1
        var py = -1
        var pw = -1
        var ph = -1
        // posición en la cuadrícula que se está mostrando (en vertical se recoloca sola)
        var gx = x
        var gy = y
        var gw = w
        var gh = h
    }

    class Page(var name: String, val items: ArrayList<Item> = ArrayList()) {
        /** filas que ocupa en vertical (se calcula al colocar los widgets) */
        var rows = ROWS
    }

    class Template(val name: String, val desc: String, private val spec: String) {
        fun build(): Page = Page(name, parse(spec))
    }

    /** "tipo x y ancho alto;..." */
    private fun parse(spec: String): ArrayList<Item> {
        val out = ArrayList<Item>()
        if (spec.isBlank()) return out
        for (part in spec.split(';')) {
            val f = part.trim().split(' ')
            if (f.size < 5 || !known(f[0])) continue
            out.add(Item(f[0], f[1].toInt(), f[2].toInt(), f[3].toInt(), f[4].toInt()))
        }
        return out
    }

    // las mismas ideas que las plantillas de PhoneBox, con lo que el móvil sabe por sí solo
    val TEMPLATES = arrayOf(
        Template("Inicio", "Reloj, música, batería, memoria, almacenamiento y red",
            "clock 0 0 6 3;media 6 0 6 3;battery 0 3 3 3;ram 3 3 3 3;storage 6 3 3 3;net 9 3 3 3"),
        Template("Ambiente", "Reloj analógico, sol, frase, luna y 7 días",
            "analog 0 0 4 6;sun 4 0 4 3;quote 8 0 4 3;moon 4 3 4 3;days 8 3 4 3"),
        Template("Diario", "Lista de hoy, progreso, temporizador, contador y cronómetro",
            "checklist 0 0 4 6;progress 4 0 4 3;timer 8 0 4 3;counter 4 3 4 3;stopwatch 8 3 4 3"),
        Template("Mesita de noche", "Reloj en palabras, luna, batería y próximas horas",
            "words 0 0 8 4;moon 8 0 4 2;battery 8 2 4 2;hours 0 4 12 2"),
        Template("Mundo", "Relojes del mundo, próximas horas y calendario",
            "world 0 0 12 2;hours 0 2 8 4;month 8 2 4 4"),
        Template("Agenda", "Próximo, calendario, agenda y lista",
            "nextup 0 0 4 3;month 0 3 4 3;agenda 4 0 4 6;checklist 8 0 4 6"),
        Template("Música", "Una gran tarjeta de música, reloj y 7 días",
            "media 0 0 8 6;clock 8 0 4 3;days 8 3 4 3"),
        Template("Enfoque", "Pomodoro, próximo, nota, respirar y agua",
            "focus 0 0 4 6;nextup 4 0 4 3;note 4 3 4 3;breathe 8 0 4 3;water 8 3 4 3"),
        Template("Atajos", "Teclas con tus apps, reloj y tiempo",
            "apps 0 0 12 4;clock 0 4 6 2;weather 6 4 6 2"),
        Template("Avisos", "Notificaciones, reloj y música",
            "notis 0 0 6 6;clock 6 0 6 3;media 6 3 6 3"),
        Template("Inicio del móvil", "Para usar Nioro Box como pantalla de inicio: reloj, fotos, buscador, apps y contactos",
            "clock 0 0 6 2;photos 6 0 6 3;search 0 2 6 1;apps 0 3 6 3;contacts 6 3 6 3"),
        Template("Recuerdos", "Fotos de un día como hoy, cuenta atrás, hábitos y contactos",
            "photos 0 0 6 6;countdown 6 0 3 3;habits 9 0 3 3;contacts 6 3 6 3"),
        Template("Herramientas", "Calculadora, interruptores, buscador, tiempo de pantalla y divisas",
            "calc 0 0 3 6;toggles 3 0 9 2;search 3 2 9 1;screentime 3 3 5 3;currency 8 3 4 3"),
        Template("Noticias", "Titulares, tiempo y divisas",
            "news 0 0 7 6;weather 7 0 5 2;currency 7 2 5 4"),
        Template("En blanco", "Una página vacía para llenarla a tu gusto", "")
    )

    /** cabe dentro de la cuadrícula y respeta el tamaño mínimo de su tipo */
    fun clampItem(it: Item) {
        val k = kind(it.type)
        it.w = it.w.coerceIn(k.minW, COLS)
        it.h = it.h.coerceIn(k.minH, ROWS)
        it.x = it.x.coerceIn(0, COLS - it.w)
        it.y = it.y.coerceIn(0, ROWS - it.h)
    }

    fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("nioro_box", Context.MODE_PRIVATE)

    fun loadPages(ctx: Context): ArrayList<Page> {
        val out = ArrayList<Page>()
        val raw = prefs(ctx).getString("pages", null)
        if (raw != null) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val p = Page(o.optString("n", "Página"))
                    val list = o.optJSONArray("i") ?: JSONArray()
                    for (k in 0 until list.length()) {
                        val a = list.getJSONArray(k)
                        val t = a.getString(0)
                        if (!known(t)) continue
                        val item = Item(t, a.getInt(1), a.getInt(2), a.getInt(3), a.getInt(4))
                        clampItem(item)
                        if (a.length() >= 9) {
                            item.px = a.optInt(5, -1)
                            item.py = a.optInt(6, -1)
                            item.pw = a.optInt(7, -1)
                            item.ph = a.optInt(8, -1)
                        }
                        p.items.add(item)
                    }
                    out.add(p)
                }
            } catch (t: Throwable) {
                out.clear()
            }
        }
        if (out.isEmpty()) for (i in 0 until 5) out.add(TEMPLATES[i].build())
        return out
    }

    fun savePages(ctx: Context, pages: List<Page>) {
        val arr = JSONArray()
        for (p in pages) {
            val o = JSONObject()
            o.put("n", p.name)
            val list = JSONArray()
            for (it in p.items) {
                val a = JSONArray()
                a.put(it.type)
                a.put(it.x)
                a.put(it.y)
                a.put(it.w)
                a.put(it.h)
                if (it.pw > 0) {
                    a.put(it.px)
                    a.put(it.py)
                    a.put(it.pw)
                    a.put(it.ph)
                }
                list.put(a)
            }
            o.put("i", list)
            arr.put(o)
        }
        prefs(ctx).edit().putString("pages", arr.toString()).apply()
    }

    /** ¿cabe [it] en (x, y, w, h) sin pisar a nadie de la página? */
    fun fits(p: Page, it: Item?, x: Int, y: Int, w: Int, h: Int): Boolean {
        if (x < 0 || y < 0 || x + w > COLS || y + h > ROWS) return false
        for (o in p.items) {
            if (o === it) continue
            if (x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h) return false
        }
        return true
    }

    /** primer hueco libre para un widget nuevo (si no cabe a su tamaño, prueba con el mínimo) */
    fun place(p: Page, type: String, prefX: Int = -1, prefY: Int = -1): Item? {
        val k = kind(type)
        val sizes = arrayOf(intArrayOf(k.w, k.h), intArrayOf(k.minW.coerceAtLeast(k.w / 2), k.minH.coerceAtLeast(k.h / 2)), intArrayOf(k.minW, k.minH))
        // primero en el hueco que tocaste (que lo cubra, aunque sea más pequeño), luego donde quepa
        if (prefX >= 0 && prefY >= 0) for (s in sizes) {
            val w = s[0].coerceIn(k.minW, COLS)
            val h = s[1].coerceIn(k.minH, ROWS)
            for (y in prefY downTo prefY - h + 1) for (x in prefX downTo prefX - w + 1) {
                if (fits(p, null, x, y, w, h)) return Item(type, x, y, w, h)
            }
        }
        for (s in sizes) {
            val w = s[0].coerceIn(k.minW, COLS)
            val h = s[1].coerceIn(k.minH, ROWS)
            for (y in 0..ROWS - h) for (x in 0..COLS - w) {
                if (fits(p, null, x, y, w, h)) return Item(type, x, y, w, h)
            }
        }
        return null
    }

    // ---------------------------------------------------------------- Cuándo se abre
    fun on(): Boolean = S.b(S.BX_ON)

    fun charging(ctx: Context): Boolean = try {
        val bi = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        (bi?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    } catch (t: Throwable) {
        false
    }

    /** abre el panel; [auto] = se abrió solo al enchufar el cargador (se cierra al desenchufar si así se eligió) */
    fun open(act: Activity, auto: Boolean = false): Boolean = try {
        act.startActivity(Intent(act, BoxActivity::class.java).putExtra(BoxActivity.EXTRA_AUTO, auto))
        @Suppress("DEPRECATION")
        act.overridePendingTransition(R.anim.zoom_in_soft, R.anim.stay)
        true
    } catch (t: Throwable) {
        false
    }

    /** al conectar el cargador con el inicio a la vista */
    fun onPowerConnected(act: Activity): Boolean = on() && S.i(S.BX_WHEN) == 0 && open(act, true)

    /** Inicio pulsado estando ya en el inicio (siempre, o solo mientras carga) */
    fun onHomeAgain(act: Activity): Boolean {
        if (!on()) return false
        val always = S.i(S.BX_WHEN) == 1
        if (!always && !charging(act)) return false
        return open(act, !always)
    }
}
