package com.nioro.launcher

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/**
 * Nioro Box en su pantalla propia, a pantalla completa. Se sale con el botón de Inicio
 * (y con Atrás solo si se permite en sus ajustes: así no se cierra deslizando por error).
 */
class BoxActivity : Activity() {
    companion object {
        const val EXTRA_AUTO = "auto"
    }

    private lateinit var ctl: BoxCtl
    private lateinit var view: BoxView
    /** se abrió solo al enchufar el cargador */
    private var auto = false
    private var backHint = 0L

    private val unplug = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_POWER_DISCONNECTED && auto && S.b(S.BX_UNPLUG)) finish()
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
        ctl = BoxCtl(this, false)
        view = BoxView(ctl)
        ctl.view = view
        setContentView(view)
        immersive()
        ctl.applyOrientation()
        val f = IntentFilter(Intent.ACTION_POWER_DISCONNECTED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplug, f, Context.RECEIVER_EXPORTED) else registerReceiver(unplug, f)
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
        ctl.resume()
        view.resume()
    }

    override fun onPause() {
        view.pause()
        ctl.pause()
        super.onPause()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(unplug)
        } catch (t: Throwable) {
        }
        ctl.destroy()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (view.back()) return
        if (S.b(S.BX_NOBACK)) {
            // deslizar desde el borde no saca del panel; se sale con Inicio
            val now = System.currentTimeMillis()
            if (now - backHint > 4000L) {
                backHint = now
                ctl.toast("Para salir del panel, pulsa Inicio")
            }
            return
        }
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

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        ctl.onPermResult()
    }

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
}
