package com.nioro.launcher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import java.util.Calendar

/**
 * Lo que el panel Nioro Box necesita de su pantalla: permisos, diálogos, abrir otras apps, avisos y brillo.
 * Lo usan las dos formas del panel: su pantalla propia (BoxActivity) y como pantalla de inicio (MainActivity).
 */
class BoxCtl(val act: Activity, val homeMode: Boolean) {
    companion object {
        const val REQ_PERM = 41
    }

    lateinit var view: BoxView
    /** como pantalla de inicio: abre el menú de todas las apps de Nioro */
    var onAllApps: (() -> Unit)? = null
    private var ring: Ringtone? = null
    private val main = Handler(Looper.getMainLooper())
    private val stopRing = Runnable { stopAlert() }
    private var batReg = false

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            BoxData.onBattery(i)
            applyAwake()
            if (::view.isInitialized) view.invalidate()
        }
    }

    fun resume() {
        if (!batReg) {
            val f = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val sticky = try {
                if (Build.VERSION.SDK_INT >= 33) act.registerReceiver(battery, f, Context.RECEIVER_EXPORTED) else act.registerReceiver(battery, f)
            } catch (t: Throwable) {
                null
            }
            batReg = true
            if (sticky != null) BoxData.onBattery(sticky)
        }
        applyAwake()
    }

    fun pause() {
        if (batReg) {
            try {
                act.unregisterReceiver(battery)
            } catch (t: Throwable) {
            }
            batReg = false
        }
        stopAlert()
    }

    fun destroy() {
        pause()
        main.removeCallbacksAndMessages(null)
    }

    // ---------------------------------------------------------------- Ventana
    /** horizontal, vertical o girar con el móvil; para editar siempre en horizontal */
    fun applyOrientation() {
        val editing = ::view.isInitialized && view.editing
        act.requestedOrientation = when {
            // al editar no se gira: se edita la colocación de la orientación en la que estás
            editing -> ActivityInfo.SCREEN_ORIENTATION_LOCKED
            homeMode -> when (S.i(S.BX_HOME_ORIENT)) {
                1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                2 -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            else -> when (S.i(S.BX_ORIENT)) {
                1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                2 -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
    }

    /** como pantalla de inicio nunca mantiene la pantalla encendida (el móvil se usa normal) */
    fun applyAwake() {
        val on = !homeMode && when (S.i(S.BX_AWAKE)) {
            0 -> BoxData.batPlugged
            1 -> true
            else -> false
        }
        if (on) act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** brillo de la ventana: -1 = el del sistema */
    fun setBrightness(v: Float) {
        val b = if (homeMode) -1f else v
        val lp = act.window.attributes
        if (lp.screenBrightness != b) {
            lp.screenBrightness = b
            act.window.attributes = lp
        }
    }

    // ---------------------------------------------------------------- Abrir cosas
    fun toast(s: String) {
        Toast.makeText(act, s, Toast.LENGTH_SHORT).show()
    }

    fun start(i: Intent): Boolean = try {
        act.startActivity(i)
        true
    } catch (t: Throwable) {
        toast("No hay ninguna app para eso")
        false
    }

    private fun startQuiet(i: Intent): Boolean = try {
        act.startActivity(i)
        true
    } catch (t: Throwable) {
        false
    }

    fun openSettings() {
        start(Intent(act, SettingsActivity::class.java).putExtra("box", true))
    }

    fun openEvent(e: BoxData.Ev?) {
        if (e == null) {
            openCalendar()
            return
        }
        val i = Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))
        i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, e.begin)
        i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e.end)
        start(i)
    }

    fun openCalendar() {
        val b = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
        ContentUris.appendId(b, System.currentTimeMillis())
        start(Intent(Intent.ACTION_VIEW).setData(b.build()))
    }

    /** todas las apps: como inicio abre el menú de apps; desde el panel aparte, vuelve a Nioro y lo abre */
    fun openAllApps() {
        val f = onAllApps
        if (f != null) {
            f()
            return
        }
        start(Intent(act, MainActivity::class.java).putExtra(MainActivity.EXTRA_APPS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** una foto en la app de Fotos (Google Fotos si está; si no, la galería que haya) */
    fun openPhoto(uri: Uri) {
        val base = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (startQuiet(Intent(base).setPackage("com.google.android.apps.photos"))) return
        start(base)
    }

    fun openUrl(url: String) {
        val u = Uri.parse(url)
        if (startQuiet(Intent(Intent.ACTION_VIEW, u).setPackage("com.android.chrome"))) return
        start(Intent(Intent.ACTION_VIEW, u))
    }

    fun openContact(c: BoxData.Contact) {
        val n = c.number
        if (!n.isNullOrBlank()) {
            if (start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n))))) return
        }
        start(Intent(Intent.ACTION_VIEW, c.uri))
    }

    /** paneles rápidos del sistema (se abren encima, sin salir del todo) */
    fun panel(kind: Int) {
        val i = when (kind) {
            0 -> Intent(Settings.Panel.ACTION_WIFI)
            1 -> Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            2 -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            else -> Intent(Settings.Panel.ACTION_VOLUME)
        }
        if (!startQuiet(i)) start(Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }

    fun search() {
        val (box, et) = field("", 1, "Busca en Google o escribe una dirección")
        et.inputType = InputType.TYPE_CLASS_TEXT
        et.imeOptions = EditorInfo.IME_ACTION_SEARCH
        val d = dlg().setTitle("Buscar").setView(box)
            .setPositiveButton("Buscar") { _, _ -> WebSearch.google(act, et.text.toString()) }
            .setNegativeButton("Cancelar", null)
            .create()
        et.setOnEditorActionListener { _, a, _ ->
            if (a == EditorInfo.IME_ACTION_SEARCH) {
                d.dismiss()
                WebSearch.google(act, et.text.toString())
                true
            } else false
        }
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        d.show()
        et.requestFocus()
    }

    fun voiceSearch() {
        if (startQuiet(Intent(RecognizerIntent.ACTION_WEB_SEARCH))) return
        if (startQuiet(Intent(Intent.ACTION_VOICE_COMMAND))) return
        toast("Este móvil no tiene búsqueda por voz")
    }

    // ---------------------------------------------------------------- Permisos
    fun askPerm(p: String) {
        if (BoxData.has(act, p)) {
            refreshData()
            return
        }
        val sp = Box.prefs(act)
        if (sp.getBoolean("asked.$p", false) && !act.shouldShowRequestPermissionRationale(p)) {
            // ya se negó para siempre: se abre la ficha de Nioro en Ajustes del sistema
            toast("Actívalo en Permisos de Nioro Launcher")
            start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.packageName)))
            return
        }
        sp.edit().putBoolean("asked.$p", true).apply()
        act.requestPermissions(arrayOf(p), REQ_PERM)
    }

    fun onPermResult() {
        refreshData()
    }

    private fun refreshData() {
        BoxData.refreshWeather(act, true)
        BoxData.refreshCalendar(act, true)
        BoxData.refreshPhotos(act, true)
        BoxData.refreshContacts(act, true)
        if (::view.isInitialized) view.invalidate()
    }

    fun askNotifications() {
        toast("Activa «Nioro Launcher» para ver la música y los avisos")
        if (Build.VERSION.SDK_INT >= 30) {
            val i = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(act, NotiListener::class.java).flattenToString())
            if (startQuiet(i)) return
        }
        start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    fun askUsage() {
        toast("Activa «Nioro Launcher» en Acceso a datos de uso")
        if (startQuiet(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:" + act.packageName)))) return
        start(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }

    // ---------------------------------------------------------------- Aviso del temporizador
    fun alert(msg: String) {
        if (::view.isInitialized) {
            view.wakeUp()
            Hx.fire(view, S.HE_LONG)
        }
        toast(msg)
        try {
            stopAlert()
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val r = RingtoneManager.getRingtone(act, uri) ?: return
            r.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            r.play()
            ring = r
            main.postDelayed(stopRing, 8000L)
        } catch (t: Throwable) {
        }
    }

    fun stopAlert() {
        main.removeCallbacks(stopRing)
        try {
            ring?.stop()
        } catch (t: Throwable) {
        }
        ring = null
    }

    // ---------------------------------------------------------------- Diálogos
    private fun dlg(): AlertDialog.Builder = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun field(text: String, lines: Int, hint: String): Pair<FrameLayout, EditText> {
        val et = EditText(act)
        et.setText(text)
        et.hint = hint
        et.minLines = lines
        et.gravity = Gravity.TOP or Gravity.START
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        et.setSelection(et.text.length)
        val box = FrameLayout(act)
        val p = dp(20f).toInt()
        box.setPadding(p, dp(8f).toInt(), p, 0)
        box.addView(et)
        return Pair(box, et)
    }

    private fun redraw() {
        if (::view.isInitialized) view.refreshTexts()
    }

    fun editNote() {
        val (box, et) = field(BoxData.note, 4, "Escribe aquí")
        dlg().setTitle("Nota").setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                BoxData.note = et.text.toString().trimEnd()
                BoxData.save()
                redraw()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun editChecklist() {
        val (box, et) = field(BoxData.checks.joinToString("\n"), 5, "Una tarea por línea")
        dlg().setTitle("Lista de hoy").setMessage("Una tarea por línea. Las marcas se borran solas cada día.").setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                // las tareas que ya estaban hechas siguen marcadas
                val done = HashSet<String>()
                for (i in BoxData.checked) BoxData.checks.getOrNull(i)?.let { done.add(it) }
                val items = et.text.toString().split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                BoxData.checks.clear()
                BoxData.checks.addAll(items)
                BoxData.checked.clear()
                for ((i, s) in items.withIndex()) if (s in done) BoxData.checked.add(i)
                BoxData.save()
                redraw()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun editHabits() {
        val (box, et) = field(BoxData.habits.joinToString("\n"), 4, "Un hábito por línea (hasta 5)")
        dlg().setTitle("Hábitos").setMessage("Un hábito por línea. Toca cada uno en el panel para marcar el día.").setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                BoxData.setHabits(et.text.toString().split('\n').map { it.trim() }.filter { it.isNotEmpty() }.take(5))
                redraw()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun editCountdown() {
        val (box, et) = field(BoxData.cdName, 1, "¿Para qué? (Navidad, vacaciones, cumpleaños...)")
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        val rep = CheckBox(act)
        rep.text = "Repetir cada año"
        rep.isChecked = BoxData.cdYearly
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.addView(box)
        val rp = FrameLayout(act)
        rp.setPadding(dp(16f).toInt(), dp(4f).toInt(), dp(16f).toInt(), 0)
        rp.addView(rep)
        col.addView(rp)
        dlg().setTitle("Cuenta atrás").setView(col)
            .setPositiveButton("Elegir la fecha") { _, _ ->
                val c = Calendar.getInstance()
                c.timeInMillis = BoxData.cdTarget(System.currentTimeMillis())
                DatePickerDialog(act, android.R.style.Theme_DeviceDefault_Dialog_Alert, { _, y, m, d ->
                    BoxData.setCountdown(et.text.toString().trim().ifEmpty { "El gran día" }, y, m, d, rep.isChecked)
                    redraw()
                }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun editCurrencies() {
        val local = BoxData.localCurrency()
        val list = BoxData.CURRENCIES.filter { it.first != local }
        val names = Array(list.size) { list[it].first + " · " + list[it].second }
        val on = BooleanArray(list.size) { BoxData.fxShow.contains(list[it].first) }
        dlg().setTitle("Divisas en $local")
            .setMultiChoiceItems(names, on) { _, which, checked -> on[which] = checked }
            .setPositiveButton("Guardar") { _, _ ->
                BoxData.setFxShow(list.indices.filter { on[it] }.map { list[it].first })
                redraw()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun editCities() {
        val names = Array(BoxData.WORLD.size) { BoxData.WORLD[it].first }
        val on = BooleanArray(BoxData.WORLD.size) { BoxData.cities.contains(BoxData.WORLD[it].second) }
        dlg().setTitle("Relojes del mundo")
            .setMultiChoiceItems(names, on) { _, which, checked -> on[which] = checked }
            .setPositiveButton("Guardar") { _, _ ->
                // se conserva el orden que tenían y las nuevas van al final
                val keep = BoxData.cities.filter { z -> BoxData.WORLD.indices.any { on[it] && BoxData.WORLD[it].second == z } }
                val add = BoxData.WORLD.indices.filter { on[it] && !keep.contains(BoxData.WORLD[it].second) }.map { BoxData.WORLD[it].second }
                BoxData.cities.clear()
                BoxData.cities.addAll(keep)
                BoxData.cities.addAll(add)
                BoxData.save()
                redraw()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun editApps() {
        val all = AppRepo.visible().sortedBy { it.label.lowercase() }
        if (all.isEmpty()) {
            toast("Cargando apps… vuelve a intentarlo en un momento")
            return
        }
        val names = Array(all.size) { all[it].label }
        val on = BooleanArray(all.size) { BoxData.appKeys.contains(all[it].key) }
        dlg().setTitle("Atajos de apps")
            .setMultiChoiceItems(names, on) { _, which, checked -> on[which] = checked }
            .setPositiveButton("Guardar") { _, _ ->
                val chosen = all.indices.filter { on[it] }.map { all[it].key }
                val keep = BoxData.appKeys.filter { chosen.contains(it) }
                val add = chosen.filter { !keep.contains(it) }
                BoxData.appKeys.clear()
                BoxData.appKeys.addAll(keep)
                BoxData.appKeys.addAll(add)
                BoxData.save()
                redraw()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun confirm(msg: String, yes: () -> Unit) {
        dlg().setMessage(msg)
            .setPositiveButton("Quitar") { _, _ -> yes() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** el permiso de fotos según la versión de Android */
    fun photosPerm(): String = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
}
