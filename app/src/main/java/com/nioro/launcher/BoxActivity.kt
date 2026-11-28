package com.nioro.launcher

import android.app.Activity
import android.app.AlertDialog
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
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast

/**
 * Pantalla completa de Nioro Box. Botón Atrás o Inicio para volver a Nioro.
 */
class BoxActivity : Activity() {
    companion object {
        const val EXTRA_AUTO = "auto"
        private const val REQ_PERM = 41
    }

    private lateinit var view: BoxView
    /** se abrió solo al enchufar el cargador */
    private var auto = false
    private var ring: Ringtone? = null
    private val main = Handler(Looper.getMainLooper())
    private val stopRing = Runnable { stopAlert() }

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    BoxData.onBattery(i)
                    applyAwake()
                    view.invalidate()
                }
                Intent.ACTION_POWER_DISCONNECTED -> if (auto && S.b(S.BX_UNPLUG)) finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        auto = intent.getBooleanExtra(EXTRA_AUTO, false)
        BoxData.load(this)
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(S.b(S.BX_LOCK))
        val lp = window.attributes
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        window.attributes = lp
        view = BoxView(this)
        setContentView(view)
        immersive()
        applyOrientation()
        val f = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        f.addAction(Intent.ACTION_POWER_DISCONNECTED)
        val sticky = if (Build.VERSION.SDK_INT >= 33) registerReceiver(power, f, Context.RECEIVER_EXPORTED) else registerReceiver(power, f)
        if (sticky != null) BoxData.onBattery(sticky)
        // si el panel se abre sin el launcher en marcha, se cargan los iconos de las apps
        if (AppRepo.apps.isEmpty()) AppRepo.load(this) { if (!isDestroyed) view.invalidate() }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) auto = intent.getBooleanExtra(EXTRA_AUTO, false)
    }

    override fun onResume() {
        super.onResume()
        immersive()
        applyAwake()
        view.resume()
    }

    override fun onPause() {
        view.pause()
        stopAlert()
        super.onPause()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(power)
        } catch (t: Throwable) {
        }
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (view.back()) return
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, R.anim.fade_zoom_out)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (S.b(S.BX_VOLKEYS) && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (event?.repeatCount == 0) view.volume(if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) -1 else 1)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (S.b(S.BX_VOLKEYS) && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) return true
        return super.onKeyUp(keyCode, event)
    }

    // ---------------------------------------------------------------- Ventana
    private fun immersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN)
        }
    }

    /** horizontal, vertical o girar con el móvil; para editar siempre en horizontal */
    fun applyOrientation() {
        requestedOrientation = if (view.editing) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else when (S.i(S.BX_ORIENT)) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    fun applyAwake() {
        val on = when (S.i(S.BX_AWAKE)) {
            0 -> BoxData.batPlugged
            1 -> true
            else -> false
        }
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** brillo de la ventana: -1 = el del sistema */
    fun setBrightness(v: Float) {
        val lp = window.attributes
        if (lp.screenBrightness != v) {
            lp.screenBrightness = v
            window.attributes = lp
        }
    }

    // ---------------------------------------------------------------- Abrir cosas
    fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

    fun start(i: Intent) {
        try {
            startActivity(i)
        } catch (t: Throwable) {
            toast("No hay ninguna app para eso")
        }
    }

    fun openSettings() {
        start(Intent(this, SettingsActivity::class.java).putExtra("box", true))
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

    // ---------------------------------------------------------------- Permisos
    fun askPerm(p: String) {
        if (BoxData.has(this, p)) {
            refreshData()
            return
        }
        val sp = Box.prefs(this)
        if (sp.getBoolean("asked.$p", false) && !shouldShowRequestPermissionRationale(p)) {
            // ya se negó para siempre: se abre la ficha de Nioro en Ajustes del sistema
            toast("Actívalo en Permisos de Nioro Launcher")
            start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            return
        }
        sp.edit().putBoolean("asked.$p", true).apply()
        requestPermissions(arrayOf(p), REQ_PERM)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshData()
    }

    private fun refreshData() {
        BoxData.refreshWeather(this, true)
        BoxData.refreshCalendar(this, true)
        view.invalidate()
    }

    fun askNotifications() {
        toast("Activa «Nioro Launcher» para ver la música y los avisos")
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, NotiListener::class.java).flattenToString()))
                return
            } catch (t: Throwable) {
            }
        }
        start(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    // ---------------------------------------------------------------- Aviso del temporizador
    fun alert(msg: String) {
        view.wakeUp()
        Hx.fire(view, S.HE_LONG)
        toast(msg)
        try {
            stopAlert()
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val r = RingtoneManager.getRingtone(this, uri) ?: return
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
    private fun dlg(): AlertDialog.Builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun field(text: String, lines: Int, hint: String): Pair<FrameLayout, EditText> {
        val et = EditText(this)
        et.setText(text)
        et.hint = hint
        et.minLines = lines
        et.gravity = Gravity.TOP or Gravity.START
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        et.setSelection(et.text.length)
        val box = FrameLayout(this)
        val p = dp(20f).toInt()
        box.setPadding(p, dp(8f).toInt(), p, 0)
        box.addView(et)
        return Pair(box, et)
    }

    fun editNote() {
        val (box, et) = field(BoxData.note, 4, "Escribe aquí")
        dlg().setTitle("Nota").setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                BoxData.note = et.text.toString().trimEnd()
                BoxData.save()
                view.refreshTexts()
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
                view.invalidate()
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
                view.invalidate()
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
                view.invalidate()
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
}
