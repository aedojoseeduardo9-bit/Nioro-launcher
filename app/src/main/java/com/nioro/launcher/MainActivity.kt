package com.nioro.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object {
        /** abre el panel Nioro Box al llegar al inicio */
        const val EXTRA_BOX = "box"
        /** abre el menú de todas las apps al llegar al inicio (desde Nioro Box) */
        const val EXTRA_APPS = "apps"
        /** abrir el inicio directamente en «Quitar apps» (Barra lateral, Minimalista y Zen) */
        const val EXTRA_REMOVE = "quitar"
        /** entrar o salir del Gaming Mode (lo mismo que 3 toques con 2 dedos) */
        const val EXTRA_GAMING = "gaming"
        /** tiempo máximo entre los 3 toques con 2 dedos */
        private const val TF_GAP_MS = 650L
    }

    /** Nioro Box como pantalla de inicio (modo de pantalla «Nioro Box») */
    private var boxHome: BoxView? = null
    /** Gaming Mode: la pantalla de inicio horizontal estilo consola portátil */
    private var gaming: GamingView? = null
    private var boxCtl: BoxCtl? = null


    private lateinit var root: FrameLayout
    private lateinit var widgets: WidgetLayer
    private var widgetGallery: WidgetPanel? = null
    private var barTop = 0
    private var barBottom = 0
    private lateinit var home: HomeView
    private lateinit var drawer: DrawerHost
    private lateinit var recents: RecentsHost
    private lateinit var overlay: OpenOverlay
    private lateinit var menu: MenuView
    private lateinit var backdrop: BackdropView
    /** modos de pantalla Panal, Rueda, Minimalista y Lista: la vista de apps que hace de inicio */
    private lateinit var screen: ScreenHost
    /** efectos animados de color (estela del dedo, explosiones, barrido al volver) */
    private lateinit var fx: ColorFxView
    private var shownScreen = -1
    private val bg = Executors.newSingleThreadExecutor()
    private var launchedApp = false
    private var lastBlur = -1f
    private var drawerP = 0f
    private var recentsP = 0f
    private var resumed = false
    private var wasStopped = false
    private val overlayGuard = Runnable { if (overlay.active) overlay.hide() }
    /**
     * Seguro al abrir: la app se lanza cuando la animación llega a cierto punto. Si el sistema frena los
     * fotogramas del launcher (MIUI, Funtouch, EMUI... justo al volver de otra app), la app no se abría y la
     * capa de la animación tapaba el inicio: ya no se podía abrir nada. Ahora se lanza igual a los 450 ms.
     */
    private val launchWatch = Runnable { overlay.fireNow() }
    /** si al final no se abrió la vista de apps, la foto preparada se descarta (podría quedar vieja) */
    private val dropWarm = Runnable { if (drawerP == 0f && recentsP == 0f) backdrop.release() }
    private val calmDown = Runnable { Compat.applyRefreshRate(this, false) }

    /** al conectar el cargador con el inicio a la vista, el modo Box abre el panel de escritorio */
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_POWER_CONNECTED && Box.on()) {
                // solo si se está viendo el inicio: nunca interrumpe a otra app
                root.postDelayed({ if (!isDestroyed && resumed) Box.onPowerConnected(this@MainActivity) }, 700L)
            }
        }
    }

    private val pkgReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            i.data?.schemeSpecificPart?.let { AppRepo.evict(it) }
            reloadApps()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        Compat.edgeToEdge(this)
        Compat.applyRefreshRate(this)

        root = FrameLayout(this)
        home = HomeView(this)
        drawer = DrawerHost(this)
        recents = RecentsHost(this)
        overlay = OpenOverlay(this)
        menu = MenuView(this)
        backdrop = BackdropView(this)
        screen = ScreenHost(this)
        fx = ColorFxView(this)
        val mp = FrameLayout.LayoutParams.MATCH_PARENT
        root.addView(home, FrameLayout.LayoutParams(mp, mp))
        widgets = WidgetLayer(this, widgetHost)
        root.addView(widgets, FrameLayout.LayoutParams(mp, mp))
        root.addView(screen, FrameLayout.LayoutParams(mp, mp))
        root.addView(backdrop, FrameLayout.LayoutParams(mp, mp))
        root.addView(drawer, FrameLayout.LayoutParams(mp, mp))
        root.addView(recents, FrameLayout.LayoutParams(mp, mp))
        root.addView(overlay, FrameLayout.LayoutParams(mp, mp))
        root.addView(menu, FrameLayout.LayoutParams(mp, mp))
        // encima de todo; no recibe toques (se los pasa dispatchTouchEvent)
        root.addView(fx, FrameLayout.LayoutParams(mp, mp))
        setContentView(root)
        Screen.onAnimating = { on ->
            if (on) {
                root.removeCallbacks(calmDown)
                Compat.applyRefreshRate(this, true)
            } else {
                // se espera un poco: así gestos seguidos no cambian de frecuencia una y otra vez
                root.removeCallbacks(calmDown)
                root.postDelayed(calmDown, S.f(S.P_IDLE).toLong())
            }
        }

        root.setOnApplyWindowInsetsListener { _, ins ->
            val (top, bottom) = Compat.bars(ins)
            home.setInsets(top.toFloat(), bottom.toFloat())
            barTop = top
            barBottom = bottom
            widgets.setInsets(top.toFloat(), bottom.toFloat())
            widgetGallery?.setInsets(top, bottom)
            drawer.setInsets(top.toFloat(), bottom.toFloat())
            recents.view.insetTop = top.toFloat()
            recents.view.insetBottom = bottom.toFloat()
            drawer.setIme(Compat.ime(ins).toFloat())
            ins
        }
        // Android 11+: la vista de apps sube a la vez que el teclado, fotograma a fotograma
        if (Build.VERSION.SDK_INT >= 30) {
            root.setWindowInsetsAnimationCallback(object : android.view.WindowInsetsAnimation.Callback(android.view.WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                override fun onProgress(insets: WindowInsets, running: MutableList<android.view.WindowInsetsAnimation>): WindowInsets {
                    drawer.setIme(Compat.ime(insets).toFloat())
                    return insets
                }
            })
        }

        home.host = homeHost
        screen.listener = screenCb
        drawer.callback = drawerCb
        recents.view.listener = recentsCb
        recents.onProgress = { p ->
            recentsP = p
            updateBackdrop()
        }

        val f = IntentFilter()
        f.addAction(Intent.ACTION_PACKAGE_ADDED)
        f.addAction(Intent.ACTION_PACKAGE_REMOVED)
        f.addAction(Intent.ACTION_PACKAGE_CHANGED)
        f.addAction(Intent.ACTION_PACKAGE_REPLACED)
        f.addDataScheme("package")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(pkgReceiver, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(pkgReceiver, f)
        val pf = IntentFilter(Intent.ACTION_POWER_CONNECTED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(powerReceiver, pf, Context.RECEIVER_EXPORTED)
        else registerReceiver(powerReceiver, pf)

        reloadApps()
        if (CrashGuard.safeMode) {
            Toast.makeText(this, "Nioro se recuperó de un error: modo seguro (sin desenfoque) por un momento", Toast.LENGTH_LONG).show()
        }
        // tras un minuto funcionando bien se olvidan los cierres anteriores
        root.postDelayed({ CrashGuard.markStable() }, 60_000L)
        // «abrir Nioro Box» (atajo o pruebas automáticas): el inicio con la extra box=true abre el panel
        if (intent?.getBooleanExtra(EXTRA_BOX, false) == true) root.postDelayed({ if (!isDestroyed) Box.open(this) }, 400L)
        if (intent?.getBooleanExtra(EXTRA_REMOVE, false) == true) enterRemoveWhenReady(12)
        // modo de pantalla «Nioro Box»: el panel es la pantalla de inicio
        if (ScreenModes.mode() == ScreenModes.BOX) showBox()
        if (ScreenModes.mode() == ScreenModes.GAMING) showGaming(false)
        try {
            (getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager).registerTorchCallback(torchCb, null)
            torchReg = true
        } catch (t: Throwable) {
        }
    }

    private fun reloadApps() {
        AppRepo.load(this) {
            if (isDestroyed) return@load
            if (!Prefs.seeded && AppRepo.apps.isNotEmpty()) {
                val dock = AppRepo.defaultDockKeys(this)
                Prefs.setDockKeys(dock)
                Prefs.setHomeKeys(AppRepo.seedHome(this).filter { it !in dock })
                Prefs.seeded = true
            }
            // apps recién instaladas: se añaden al final del inicio (como One UI)
            if (AppRepo.apps.isNotEmpty()) {
                val known = Prefs.knownKeys()
                if (known.isEmpty()) {
                    Prefs.setKnownKeys(AppRepo.apps.map { it.key })
                } else {
                    val fresh = AppRepo.apps.filter { it.key !in known }
                    if (fresh.isNotEmpty()) {
                        if (S.b(S.H_AUTO_ADD)) {
                            val h = Prefs.homeKeys()
                            val d = Prefs.dockKeys()
                            for (e in fresh) if (e.key !in h && e.key !in d) HomeSlots.add(h, e.key)
                            Prefs.setHomeKeys(h)
                        }
                    }
                    Prefs.setKnownKeys(AppRepo.apps.map { it.key })
                }
            }
            // limpiar apps desinstaladas (solo si la lista cargó bien, para no borrar el inicio por error)
            if (AppRepo.apps.isNotEmpty()) {
                // una app desinstalada deja su hueco (los demás iconos no se mueven)
                Prefs.setHomeKeys(Prefs.homeKeys().map { if (it == HomeSlots.BLANK || AppRepo.get(it) != null) it else HomeSlots.BLANK })
                Prefs.setDockKeys(Prefs.dockKeys().filter { AppRepo.get(it) != null })
            }
            seenIcons = AppRepo.version
            syncScreenMode()
            home.reload()
            drawer.refreshData()
            screen.refreshData()
            refreshRunning()
        }
    }

    private var seenIcons = -1

    /** trabajo en segundo plano; tras cerrar la actividad el hilo ya no acepta tareas (no debe cerrarse por eso) */
    private fun runBg(r: () -> Unit) {
        try {
            bg.execute(r)
        } catch (t: Throwable) {
        }
    }

    private var runningT = 0L

    /** puntos de apps abiertas del dock: leer el historial de uso cuesta, así que como mucho cada 10 s */
    private fun refreshRunning() {
        if (!S.b(S.K_DOTS)) return
        val t = android.os.SystemClock.uptimeMillis()
        if (t - runningT < 10_000L) return
        runningT = t
        val ctx = applicationContext
        runBg {
            val set = try { Recents.recentPackages(ctx) } catch (t: Throwable) { emptySet() }
            runOnUiThread { if (!isDestroyed) home.setRunning(set) }
        }
    }

    // ---------------------------------------------------------------- Ciclo de vida
    override fun onResume() {
        super.onResume()
        resumed = true
        boxCtl?.resume()
        boxHome?.resume()
        gaming?.let {
            gamingImmersive(true)
            it.resume()
        }
        overlay.hide()
        Compat.applyRefreshRate(this)
        home.resumeClock()
        drawer.sanitize()
        recents.sanitize()
        drawer.styleChanged()
        if (wasStopped) {
            // Al volver (de una app, de Ajustes o al desbloquear) se releen los ajustes.
            if (!Prefs.seeded || AppRepo.bakedShape != Prefs.iconShape || AppRepo.bakedRes != S.i(S.P_ICON_RES) || AppRepo.version != seenIcons) reloadApps() else {
                syncScreenMode()
                home.reload()
                drawer.refreshData()
                screen.refreshData()
            }
            home.refreshStyle()
        }
        if (launchedApp) {
            if (drawer.isOpen) drawer.closeNow()
            if (recents.isOpen) recents.closeNow()
        }
        if (launchedApp || wasStopped) {
            home.playEnter()
            screen.playEnter()
            fx.enter(S.i(S.FX_ENTER))
        }
        if (S.b(S.DT_BATTERY)) {
            try {
                val bi = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val lv = bi?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val sc = bi?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
                if (lv >= 0 && sc > 0) home.setBattery(lv * 100 / sc)
            } catch (t: Throwable) {
            }
        }
        launchedApp = false
        wasStopped = false
        refreshRunning()
        // las actualizaciones llegan solas: se busca como mucho cada 3 horas, un poco después de volver
        root.removeCallbacks(autoUpdate)
        root.postDelayed(autoUpdate, 4000L)
    }

    private val autoUpdate = Runnable { if (resumed && !isDestroyed) Updater.autoCheck(this) }

    override fun onPause() {
        resumed = false
        boxHome?.pause()
        gaming?.pause()
        boxCtl?.pause()
        super.onPause()
    }

    override fun onStop() {
        wasStopped = true
        home.pauseClock()
        closeWidgets()
        menu.dismiss()
        overlay.hide()
        home.exitEdit(true)
        home.exitClockEdit(true)
        screen.stopped()
        fx.clear()
        // nada de animaciones ni sensores mientras el launcher no se ve
        if (drawer.isOpen) drawer.closeNow()
        if (recents.isOpen) recents.closeNow()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.getBooleanExtra(EXTRA_BOX, false) == true) {
            root.postDelayed({ if (!isDestroyed) Box.open(this) }, 400L)
            return
        }
        if (intent?.getBooleanExtra(EXTRA_GAMING, false) == true) {
            root.postDelayed({ if (!isDestroyed) toggleGaming() }, 300L)
            return
        }
        if (intent?.getBooleanExtra(EXTRA_APPS, false) == true) {
            root.postDelayed({ if (!isDestroyed && !drawer.isOpen) drawer.open(home.launchpadX()) }, 250L)
            return
        }
        // solo en la versión de pruebas (la que usan las capturas de GitHub): poner un diseño de reloj
        val reloj = intent?.getIntExtra("reloj", -1) ?: -1
        if (reloj >= 0 && (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            Prefs.clockStyle = reloj
            home.refreshStyle()
            return
        }
        // Botón/gesto de inicio estando ya en el launcher. Android 10+ pausa el inicio justo antes de
        // entregarle la pulsación (aquí «resumed» ya es false), así que, como el launcher de Android, se mira
        // si su ventana tenía el foco y si no viene de otra app (BROUGHT_TO_FRONT).
        val fromOtherApp = intent != null && (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) != 0
        if (intent?.action == Intent.ACTION_MAIN && (resumed || hasWindowFocus()) && !fromOtherApp) {
            when {
                menu.showing -> menu.dismiss()
                widgetGallery != null -> closeWidgets()
                home.isClockEditing -> home.exitClockEdit()
                home.isEditing -> home.exitEdit()
                recents.isOpen -> recents.close()
                drawer.isOpen -> drawer.close()
                // Nioro Box como inicio: cierra lo abierto o vuelve a su primera página
                boxHome?.homePressed() == true -> {}
                gaming?.homePressed() == true -> {}
                screen.home() -> {}
                // modo Box: Inicio pulsado estando ya en el inicio abre el panel de escritorio
                Box.onHomeAgain(this) -> {}
                else -> runGesture(S.G_HOME)
            }
        }
    }

    @Deprecated("Deprecated in Java")
    @SuppressLint("MissingSuperCall")
    override fun onBackPressed() {
        when {
            menu.showing -> menu.dismiss()
            widgetGallery != null -> closeWidgets()
            home.isClockEditing -> home.exitClockEdit()
            home.isEditing -> home.exitEdit()
            recents.isOpen -> recents.close()
            drawer.isOpen -> drawer.close()
            // Nioro Box como inicio: Atrás solo cierra lo que tenga abierto (deslizar no saca de él)
            boxHome != null -> boxHome?.back()
            // Gaming Mode: Atrás vuelve al principio de la columna; se sale con 3 toques de 2 dedos
            gaming != null -> gaming?.back()
            screen.back() -> {}
            else -> home.goToFirstPage()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        boxCtl?.onPermResult()
    }

    // ---------------------------------------------------------------- Nioro Box como pantalla de inicio
    private fun showBox() {
        if (boxHome != null) return
        BoxData.load(this)
        seedBoxHome()
        val ctl = BoxCtl(this, true)
        val v = BoxView(ctl)
        ctl.view = v
        ctl.onAllApps = { if (!drawer.isOpen) drawer.open(home.launchpadX()) }
        boxCtl = ctl
        boxHome = v
        // encima del inicio, debajo del menú de apps, recientes y menús
        root.addView(v, 3, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        home.visibility = View.INVISIBLE
        ctl.applyOrientation()
        v.requestApplyInsets()
        if (resumed) {
            ctl.resume()
            v.resume()
        }
    }

    private fun hideBox() {
        val v = boxHome ?: return
        v.pause()
        boxCtl?.destroy()
        root.removeView(v)
        boxHome = null
        boxCtl = null
        home.visibility = View.VISIBLE
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    /** la primera vez que Nioro Box hace de inicio, su primera página es «Inicio del móvil» */
    private fun seedBoxHome() {
        val p = Box.prefs(this)
        if (p.getBoolean("homeSeeded", false)) return
        val pages = Box.loadPages(this)
        val t = Box.TEMPLATES.firstOrNull { it.name == "Inicio del móvil" }
        if (t != null && pages.none { it.name == t.name }) {
            pages.add(0, t.build())
            Box.savePages(this, pages)
        }
        p.edit().putBoolean("homeSeeded", true).apply()
    }

    // ---------------------------------------------------------------- Fondo (desenfoque)
    private fun updateBackdrop() {
        val p = maxOf(drawerP, recentsP)
        home.setDrawerProgress(p)
        // con el ahorro de batería del sistema, sin desenfoque (lo hace la GPU y gasta)
        val blurOn = Prefs.blur && !Prefs.saver && !CrashGuard.safeMode && !Compat.powerSave(this)
        if (p > 0.001f) {
            // vistas a pantalla completa: el inicio se desvanece casi del todo para que sus iconos
            // no se mezclen con los del cajón mientras sube con el dedo (rejilla y abanico lo dejan ver)
            val see = recentsP > drawerP || drawer.effectiveStyle == 1 || drawer.effectiveStyle == 2
            val keep = if (see) 0.35f else 0.85f
            // a pantalla completa y con el desenfoque del sistema (Android 12+) sobra la foto difuminada
            // del inicio: hacerla dibuja todo el inicio en la CPU en el primer fotograma (tirón al abrir)
            if (blurOn && !backdrop.tried && (see || !systemBlur())) backdrop.capture(home)
            backdrop.progress = p
            home.alpha = if (backdrop.hasSnapshot) 1f - p else 1f - keep * p
        } else {
            backdrop.release()
            home.alpha = 1f
        }
        screen.follow(home.alpha, home.scaleX)
        wallpaperBlur(if (blurOn) p else 0f)
    }

    private fun systemBlur(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        try { windowManager.isCrossWindowBlurEnabled } catch (t: Throwable) { false }

    /** Android 12+: el sistema difumina el fondo de pantalla detrás del launcher (lo hace la GPU del compositor). */
    private fun wallpaperBlur(p: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            if (!windowManager.isCrossWindowBlurEnabled) return
            // pasos de 6 px: cambiar el desenfoque de la ventana cuesta, así hay menos cambios y va más fluido
            val r = (p * dp(34f)).toInt() / 6 * 6
            if (r != lastBlur.toInt()) {
                lastBlur = r.toFloat()
                window.setBackgroundBlurRadius(r)
            }
        } catch (t: Throwable) {
        }
    }

    // ---------------------------------------------------------------- Abrir apps
    private fun launch(e: AppEntry, from: RectF) {
        menu.dismiss()
        Hx.fire(root, S.HE_OPEN)
        val style = Prefs.openAnim
        val src = RectF(from)
        if (src.width() < 2f) src.set(root.width / 2f - 40f, root.height / 2f - 40f, root.width / 2f + 40f, root.height / 2f + 40f)
        fx.burst(S.i(S.FX_OPEN), src.centerX(), src.centerY(), 1.7f)
        overlay.start(e, src, style) { doStart(e) }
        root.removeCallbacks(launchWatch)
        root.postDelayed(launchWatch, 450L)
        // y la capa nunca se queda tapando el inicio (por si la app ni siquiera llega a abrirse)
        root.removeCallbacks(overlayGuard)
        root.postDelayed(overlayGuard, 3500L)
    }

    private fun doStart(e: AppEntry) {
        root.removeCallbacks(launchWatch)
        try {
            val opts = ActivityOptions.makeCustomAnimation(this, R.anim.zoom_in_soft, R.anim.stay)
            startActivity(AppRepo.intentFor(e), opts.toBundle())
            Recents.note(e.key)
            launchedApp = true
            // por si la app no llega a cubrir el launcher (p. ej. una ventana flotante)
            root.removeCallbacks(overlayGuard)
            root.postDelayed(overlayGuard, 2500)
        } catch (t: Throwable) {
            overlay.hide()
            Toast.makeText(this, "No se pudo abrir ${e.label}", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------- Menús
    private fun appMenu(e: AppEntry, anchor: RectF, where: Int) {
        val items = ArrayList<MenuView.Item>()
        val homeKeys = Prefs.homeKeys()
        val dockKeys = Prefs.dockKeys()
        if (where == 2 && screen.canRemove) {
            // Barra lateral, Minimalista y Zen: la pantalla ya enseña las apps; quitarla, al instante
            items.add(MenuView.Item("Quitar de la pantalla", Glyphs.TRASH) { removeFromScreen(e) })
        } else if (e.key in homeKeys) {
            // en «Sin cajón» el inicio es el único sitio de las apps: quitarla la perdería
            if (ScreenModes.mode() != ScreenModes.NO_DRAWER) items.add(MenuView.Item("Quitar del inicio", Glyphs.MINUS) {
                val l = Prefs.homeKeys()
                HomeSlots.remove(l, e.key)
                Prefs.setHomeKeys(l)
                home.reload()
            })
        } else if (e.key !in dockKeys) {
            items.add(MenuView.Item("Añadir al inicio", Glyphs.PLUS) {
                val l = Prefs.homeKeys()
                HomeSlots.add(l, e.key)
                Prefs.setHomeKeys(l)
                home.reload()
                Toast.makeText(this, "Añadida al inicio", Toast.LENGTH_SHORT).show()
            })
        }
        if (e.key in dockKeys) {
            items.add(MenuView.Item("Quitar del dock", Glyphs.MINUS) {
                Prefs.setDockKeys(Prefs.dockKeys().filter { it != e.key })
                home.reload()
            })
        } else if (dockKeys.size < S.i(S.K_MAX)) {
            items.add(MenuView.Item("Añadir al dock", Glyphs.DOCK) {
                val l = Prefs.dockKeys()
                l.add(e.key)
                Prefs.setDockKeys(l)
                val hk = Prefs.homeKeys()
                HomeSlots.remove(hk, e.key)
                Prefs.setHomeKeys(hk)
                home.reload()
            })
        }
        if (S.b(S.M_INFO)) items.add(MenuView.Item("Información de la app", Glyphs.INFO) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + e.pkg)))
            } catch (t: Throwable) {
            }
        })
        if (S.b(S.M_HIDE)) items.add(MenuView.Item("Ocultar", Glyphs.HIDE) {
            val h = Prefs.hidden()
            if (e.key !in h) h.add(e.key)
            Prefs.setHidden(h)
            val hk = Prefs.homeKeys()
            HomeSlots.remove(hk, e.key)
            Prefs.setHomeKeys(hk)
            Prefs.setDockKeys(Prefs.dockKeys().filter { it != e.key })
            home.reload()
            drawer.refreshData()
            Toast.makeText(this, "Oculta. Recupérala en Ajustes del launcher.", Toast.LENGTH_SHORT).show()
        })
        if (S.b(S.M_UNINSTALL)) items.add(MenuView.Item("Desinstalar", Glyphs.TRASH) {
            try {
                @Suppress("DEPRECATION")
                startActivity(Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + e.pkg)))
            } catch (t: Throwable) {
            }
        })
        menu.show(e.label, anchor, items, e.icon)
    }

    // ---------------------------------------------------------------- Gestos
    private var torchOn = false
    private val torchCb = object : android.hardware.camera2.CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            torchOn = enabled
            widgets.refresh()
        }
    }
    private var torchReg = false

    private fun toggleTorch() {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
            if (!torchReg) {
                cm.registerTorchCallback(torchCb, null)
                torchReg = true
            }
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (id != null) cm.setTorchMode(id, !torchOn)
        } catch (t: Throwable) {
            Toast.makeText(this, "No se pudo usar la linterna", Toast.LENGTH_SHORT).show()
        }
    }

    /** ejecuta la acción configurada para el gesto [g] */
    private fun runGesture(g: Int) {
        val a = S.gestAction(g)
        if (a == S.A_NONE) return
        // «Toque con dos dedos» con el gesto del Gaming Mode activo: se espera un momento por si es
        // el principio de los 3 toques (si llegan los 3, no se hace; si no, se hace una sola vez)
        if (g == S.G_TWO_TAP && S.b(S.GM_GESTURE) && !twoTapDeferred) {
            root.removeCallbacks(twoTapRun)
            root.postDelayed(twoTapRun, TF_GAP_MS + 60L)
            return
        }
        Hx.gesture(root, g)
        when (a) {
            S.A_DRAWER -> {
                menu.dismiss()
                // sin menú de apps en "Sin cajón" ni en los modos que ya muestran todas las apps
                if (!noDrawer()) drawer.open(home.launchpadX())
            }
            S.A_NOTIF -> homeHost.expandShade()
            S.A_QS -> try {
                @SuppressLint("WrongConstant")
                val sbm = getSystemService("statusbar")
                Class.forName("android.app.StatusBarManager").getMethod("expandSettingsPanel").invoke(sbm)
            } catch (t: Throwable) {
                homeHost.expandShade()
            }
            S.A_RECENTS -> homeHost.openRecents()
            S.A_EDIT -> home.enterEdit()
            S.A_SEARCH -> if (!noDrawer()) {
                drawer.open(home.launchpadX())
                drawer.showKeyboard()
            }
            S.A_SETTINGS -> drawerCb.openSettings()
            S.A_WALLPAPER -> try {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Fondo de pantalla"))
            } catch (t: Throwable) {
            }
            S.A_FIRST -> home.goToFirstPage()
            S.A_TORCH -> toggleTorch()
            S.A_CAMERA -> try {
                startActivity(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (t: Throwable) {
            }
            S.A_SYS -> try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (t: Throwable) {
            }
            S.A_SAVER -> {
                Prefs.saver = !Prefs.saver
                Compat.applyRefreshRate(this)
                home.invalidate()
                Toast.makeText(this, if (Prefs.saver) "Modo ahorro activado" else "Modo ahorro desactivado", Toast.LENGTH_SHORT).show()
            }
            S.A_NEXT_VIEW -> {
                Prefs.drawerStyle = (Prefs.drawerStyle + 1) % SettingsActivity.DRAWER.size
                drawer.styleChanged()
                Toast.makeText(this, "Vista: " + SettingsActivity.DRAWER[Prefs.drawerStyle], Toast.LENGTH_SHORT).show()
            }
            S.A_NEXT_SHAPE -> {
                Prefs.iconShape = (Prefs.iconShape + 1) % 5
                Toast.makeText(this, "Iconos: " + SettingsActivity.SHAPES[Prefs.iconShape], Toast.LENGTH_SHORT).show()
                reloadApps()
            }
            S.A_HOME_MENU -> homeMenu(home.touchX, home.touchY)
        }
    }

    override fun onDestroy() {
        boxCtl?.destroy()
        gaming?.destroy()
        if (torchReg) try {
            (getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager).unregisterTorchCallback(torchCb)
        } catch (t: Throwable) {
        }
        try { unregisterReceiver(pkgReceiver) } catch (t: Throwable) {}
        try { unregisterReceiver(powerReceiver) } catch (t: Throwable) {}
        // nada pendiente que se ejecute con la actividad ya cerrada
        root.removeCallbacks(calmDown)
        root.removeCallbacks(overlayGuard)
        root.removeCallbacks(launchWatch)
        root.removeCallbacks(dropWarm)
        root.removeCallbacks(autoUpdate)
        bg.shutdown()
        super.onDestroy()
    }

    private fun homeMenu(x: Float, y: Float) {
        val items = ArrayList<MenuView.Item>()
        items.add(MenuView.Item("Ajustes del launcher", Glyphs.GEAR) {
            startActivity(Intent(this, SettingsActivity::class.java))
            overridePendingTransition(R.anim.slide_up_in, R.anim.stay)
        })
        items.add(MenuView.Item("Fondo de pantalla", Glyphs.WALLPAPER) {
            try {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Fondo de pantalla"))
            } catch (t: Throwable) {
            }
        })
        if (widgets.visibility == View.VISIBLE) items.add(0, MenuView.Item("Widgets", Glyphs.PLUS) { openWidgets() })
        // Barra lateral, Minimalista y Zen: basurero en todas las apps a la vez
        if (screen.canRemove) items.add(0, MenuView.Item("Quitar apps", Glyphs.TRASH) { screen.setRemoving(true) })
        items.add(MenuView.Item("Vista de apps: siguiente estilo", Glyphs.GRID) {
            Prefs.drawerStyle = (Prefs.drawerStyle + 1) % SettingsActivity.DRAWER.size
            drawer.styleChanged()
            Toast.makeText(this, "Vista: " + SettingsActivity.DRAWER[Prefs.drawerStyle], Toast.LENGTH_SHORT).show()
        })
        val a = RectF(x - 10f, y - 10f, x + 10f, y + 10f)
        menu.show("Inicio", a, items)
    }

    // ---------------------------------------------------------------- Widgets del inicio
    private fun openWidgets() {
        if (widgetGallery != null || widgets.visibility != View.VISIBLE) return
        menu.dismiss()
        showWidgetPanel(WidgetGallery(this, widgets, { editWidget(it) }) { closeWidgets() })
    }

    private fun editWidget(id: String) {
        menu.dismiss()
        closeWidgets()
        showWidgetPanel(WidgetEditor(this, widgets, id) { closeWidgets() })
    }

    private fun showWidgetPanel(g: WidgetPanel) {
        g.setInsets(barTop, barBottom)
        widgetGallery = g
        // encima de todo menos de los efectos
        root.addView(g, root.indexOfChild(fx), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun closeWidgets() {
        val g = widgetGallery ?: return
        widgetGallery = null
        root.removeView(g)
    }

    private val widgetHost = object : WidgetLayer.Host {
        override fun torchOn(): Boolean = torchOn

        override fun widgetMenu(item: Widgets.Item, r: RectF) {
            val list = ArrayList<MenuView.Item>()
            if (item.id == "counter" || item.id == "water") list.add(MenuView.Item("Volver a cero", Glyphs.MINUS) {
                Widgets.setCount(this@MainActivity, item.id, 0)
                widgets.refresh()
            })
            list.add(MenuView.Item("Personalizar", Glyphs.PALETTE) { editWidget(item.id) })
            list.add(MenuView.Item("Todos los widgets", Glyphs.GRID) { openWidgets() })
            list.add(MenuView.Item("Quitar widget", Glyphs.TRASH) { widgets.remove(item) })
            menu.show(Widgets.kind(item.id)?.name ?: "Widget", r, list)
        }

        override fun openPlayer() {
            try {
                if (!BoxData.notiOk(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Activa Nioro Launcher para ver qué suena", Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } else if (!BoxData.send(this@MainActivity, BoxData.media?.sessionActivity)) {
                    startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } catch (t: Throwable) {
                Toast.makeText(this@MainActivity, "No hay ninguna app para eso", Toast.LENGTH_SHORT).show()
            }
        }

        override fun widgetTap(id: String) {
            fun go(i: Intent) {
                try {
                    startActivity(i)
                } catch (t: Throwable) {
                    Toast.makeText(this@MainActivity, "No hay ninguna app para eso", Toast.LENGTH_SHORT).show()
                }
            }
            when (id) {
                "clock", "analog", "alarm" -> go(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))
                "date", "month" -> go(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis())))
                "battery" -> go(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
                "ram", "storage" -> go(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
                "wifi" -> go(Intent(Settings.ACTION_WIFI_SETTINGS))
                "bt" -> go(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                "torch" -> {
                    toggleTorch()
                }
                "search" -> if (!noDrawer()) {
                    drawer.open(home.launchpadX())
                    drawer.showKeyboard()
                }
                "counter", "water" -> {
                    Widgets.setCount(this@MainActivity, id, Widgets.count(this@MainActivity, id) + 1)
                    widgets.refresh()
                }
                else -> widgets.refresh()
            }
        }
    }

    // ---------------------------------------------------------------- Puentes
    private val homeHost = object : HomeView.Host {
        override fun openSearch() {
            if (noDrawer()) return
            menu.dismiss()
            drawer.open(home.launchpadX())
            drawer.showKeyboard()
        }
        override fun launch(e: AppEntry, from: RectF, fromDock: Boolean) = this@MainActivity.launch(e, from)
        override fun openDrawer() {
            menu.dismiss()
            if (!noDrawer()) drawer.open(home.launchpadX())
        }
        override fun prewarmDrawer() {
            // Rejilla y Abanico dejan ver el inicio difuminado: la foto se hace ya, al apoyar el dedo,
            // y no en el primer fotograma de la apertura (ahí provocaba un tirón)
            val st = drawer.effectiveStyle
            if ((st == 1 || st == 2) && Prefs.blur && !Prefs.saver && !CrashGuard.safeMode && !backdrop.tried && drawerP == 0f && recentsP == 0f) {
                backdrop.capture(home)
                root.removeCallbacks(dropWarm)
                root.postDelayed(dropWarm, 900L)
            }
        }
        override fun drawerDrag(stage: Int, p: Float, velocity: Float) {
            if (noDrawer()) return
            when (stage) {
                0 -> {
                    menu.dismiss()
                    drawer.beginDrag(home.launchpadX())
                }
                1 -> drawer.dragTo(p)
                else -> drawer.endDrag(p >= 0.5f, velocity)
            }
        }
        override fun screenArea(top: Float, bottom: Float) = screen.setArea(top, bottom)
        override fun homeCover(k: Float) {
            screen.setCover(k)
            widgets.setCover(k)
        }
        override fun openRecents() {
            menu.dismiss()
            val ctx = applicationContext
            runBg {
                val list = try { Recents.list(ctx) } catch (t: Throwable) { emptyList() }
                runOnUiThread {
                    if (!isDestroyed) {
                        recents.open(list)
                        if (list.isEmpty() && !Recents.hasUsageAccess(ctx)) {
                            Toast.makeText(ctx, "Activa \"Acceso de uso\" en Ajustes del launcher para ver todas tus apps recientes", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        override fun showMenu(e: AppEntry, anchor: RectF, where: Int) = appMenu(e, anchor, where)
        override fun dismissMenu() = menu.dismiss()
        override fun expandShade() {
            try {
                @SuppressLint("WrongConstant")
                val sbm = getSystemService("statusbar")
                val c = Class.forName("android.app.StatusBarManager")
                c.getMethod("expandNotificationsPanel").invoke(sbm)
            } catch (t: Throwable) {
            }
        }
        override fun showHomeMenu(x: Float, y: Float) = homeMenu(x, y)
        override fun gesture(g: Int) = runGesture(g)
        override fun special(i: Int) {
            try {
                if (i == 0) {
                    startActivity(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    val u = Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis())
                    startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } catch (t: Throwable) {
                Toast.makeText(this@MainActivity, "No hay una app para eso", Toast.LENGTH_SHORT).show()
            }
        }
        override fun pageScrolled(p: Float) = widgets.setPage(p)
        override fun editAction(i: Int) {
            when (i) {
                4 -> openWidgets()
                0 -> try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Fondo de pantalla"))
                } catch (t: Throwable) {
                }
                else -> {
                    val it = Intent(this@MainActivity, SettingsActivity::class.java)
                    it.putExtra("page", when (i) { 1 -> SettingsActivity.PAGE_APPS; 2 -> SettingsActivity.PAGE_MOTION; else -> -1 })
                    startActivity(it)
                    @Suppress("DEPRECATION")
                    overridePendingTransition(R.anim.slide_up_in, R.anim.stay)
                }
            }
        }
    }

    private val drawerCb = object : DrawerHost.Callback {
        override fun onProgress(p: Float) {
            drawerP = p
            updateBackdrop()
        }
        override fun onLaunch(e: AppEntry, from: RectF) = launch(e, from)
        override fun onMenu(e: AppEntry, anchor: RectF) = appMenu(e, anchor, 2)
        override fun onClosed() {
            drawerP = 0f
            updateBackdrop()
        }
        override fun dismissMenu() = menu.dismiss()
        override fun onAddHome(e: AppEntry) {
            val h = Prefs.homeKeys()
            if (e.key in h || e.key in Prefs.dockKeys()) {
                Toast.makeText(this@MainActivity, e.label + " ya está en el inicio", Toast.LENGTH_SHORT).show()
                return
            }
            HomeSlots.add(h, e.key)
            Prefs.setHomeKeys(h)
            home.reload()
            Toast.makeText(this@MainActivity, e.label + " añadida al inicio", Toast.LENGTH_SHORT).show()
        }
        override fun openSettings() {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_up_in, R.anim.stay)
        }
    }

    private val screenCb = object : AppsView.Listener {
        override fun onLaunch(e: AppEntry, from: RectF) = launch(e, from)
        override fun onMenu(e: AppEntry, anchor: RectF) = appMenu(e, anchor, 2)
        override fun onClose() {}
        override fun onTouchStart() = menu.dismiss()
        override fun onAddHome(e: AppEntry) = drawerCb.onAddHome(e)
        override fun onRemove(e: AppEntry) = removeFromScreen(e)
        // Zen: mantener el dedo en un hueco abre todas las apps (en panal)
        override fun onHoldEmpty() {
            menu.dismiss()
            if (!noDrawer() && !drawer.isOpen) drawer.open(home.launchpadX())
        }
    }

    private var removedHint = false

    /** entra en «Quitar apps» en cuanto la pantalla del modo esté lista (las apps se cargan aparte) */
    private fun enterRemoveWhenReady(tries: Int) {
        root.postDelayed({
            if (isDestroyed) return@postDelayed
            if (screen.canRemove) screen.setRemoving(true) else if (tries > 0) enterRemoveWhenReady(tries - 1)
        }, 400L)
    }

    /**
     * Quita una app de la pantalla de inicio en los modos sin páginas de iconos (Barra lateral,
     * Minimalista y Zen), al instante. Como esos modos enseñan todas las apps, quitarla es ocultarla
     * (se recupera en Ajustes); en el Zen con «Favoritas», solo deja de ser favorita.
     */
    private fun removeFromScreen(e: AppEntry) {
        val zenFav = ScreenModes.mode() == ScreenModes.ZEN && S.i(S.ZW_APPS) == 0
        val hk = Prefs.homeKeys()
        HomeSlots.remove(hk, e.key)
        Prefs.setHomeKeys(hk)
        Prefs.setDockKeys(Prefs.dockKeys().filter { it != e.key })
        val stuck = Prefs.windStuck()
        if (stuck.remove(e.key) != null) Prefs.setWindStuck(stuck)
        if (!zenFav) {
            val h = Prefs.hidden()
            if (e.key !in h) h.add(e.key)
            Prefs.setHidden(h)
            if (!removedHint) {
                removedHint = true
                Toast.makeText(this, "Quitada. Vuelve a mostrarla en Ajustes › Pantalla de inicio › Mostrar apps ocultas", Toast.LENGTH_LONG).show()
            }
        }
        Hx.fire(root, S.HE_SETTING)
        home.reload()
        drawer.refreshData()
        screen.refreshData()
    }

    /**
     * Aplica el modo de pantalla elegido. "Sin cajón" pone todas las apps en el inicio y guarda antes
     * una copia del inicio, que vuelve al cambiar a otro modo (así no queda un inicio abarrotado).
     */
    /** sin menú de apps: "Sin cajón" y los modos cuyo inicio ya muestra todas las apps */
    private fun noDrawer(): Boolean = ScreenModes.drawerOff()

    private fun syncScreenMode() {
        val m = ScreenModes.mode()
        val last = Prefs.lastScreen
        if (m != last) {
            if (m == ScreenModes.NO_DRAWER) {
                Prefs.setHomeBackup(Prefs.homeKeys())
                Prefs.homeBackupSaved = true
            } else if (last == ScreenModes.NO_DRAWER && Prefs.homeBackupSaved) {
                val back = Prefs.homeBackup()
                Prefs.setHomeKeys(back.map { if (it == HomeSlots.BLANK || AppRepo.apps.isEmpty() || AppRepo.get(it) != null) it else HomeSlots.BLANK })
                Prefs.homeBackupSaved = false
            }
            Prefs.lastScreen = m
        }
        if (m == ScreenModes.NO_DRAWER && AppRepo.apps.isNotEmpty()) {
            val h = Prefs.homeKeys()
            val have = HashSet<String>(h)
            have.addAll(Prefs.dockKeys())
            var changed = false
            for (e in AppRepo.sorted(AppRepo.visible())) {
                if (have.add(e.key)) {
                    HomeSlots.add(h, e.key)
                    changed = true
                }
            }
            if (changed) Prefs.setHomeKeys(h)
        }
        if (m != shownScreen) {
            shownScreen = m
            screen.apply(m)
            home.refreshStyle()
        }
        // el Zen abre sus apps en panal (al mantener el dedo y desde el borde de abajo)
        drawer.styleOverride = if (m == ScreenModes.ZEN) 6 else -1
        widgets.visibility = if (ScreenModes.embedded(m) || m == ScreenModes.BOX || m == ScreenModes.GAMING) View.GONE else View.VISIBLE
        if (m == ScreenModes.BOX) showBox() else hideBox()
        // la intro solo al entrar (no al volver de una app ni al reiniciarse el launcher)
        if (m == ScreenModes.GAMING) showGaming(gamingIntro || m != last) else hideGaming()
        gamingIntro = false
    }

    // ---------------------------------------------------------------- Gaming Mode
    private var gamingIntro = false

    private val gamingHost = object : GamingView.Host {
        override fun launch(e: AppEntry, from: RectF) = this@MainActivity.launch(e, from)
        override fun appMenu(e: AppEntry, anchor: RectF) = this@MainActivity.appMenu(e, anchor, 1)
        override fun exitGaming() = toggleGaming()
        override fun openSettings() {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        }
        override fun openSystem(action: String) {
            try {
                startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (t: Throwable) {
                Toast.makeText(this@MainActivity, "No disponible en este móvil", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showGaming(intro: Boolean) {
        val existing = gaming
        if (existing != null) {
            if (intro) existing.playIntro()
            return
        }
        val v = GamingView(this, gamingHost)
        gaming = v
        // encima del inicio, debajo del menú de apps, recientes, menús y la animación de abrir
        root.addView(v, 3, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        home.visibility = View.INVISIBLE
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        gamingImmersive(true)
        v.requestFocus()
        if (resumed) v.resume()
        if (intro) v.playIntro()
    }

    private fun hideGaming() {
        val v = gaming ?: return
        v.destroy()
        root.removeView(v)
        gaming = null
        gamingImmersive(false)
        if (boxHome != null) {
            home.visibility = View.INVISIBLE
            boxCtl?.applyOrientation()
        } else {
            home.visibility = View.VISIBLE
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    /** pantalla completa de consola: sin barras (aparecen un momento deslizando desde el borde) */
    private fun gamingImmersive(on: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val c = window.insetsController ?: return
                if (on) {
                    c.hide(WindowInsets.Type.systemBars())
                    c.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else c.show(WindowInsets.Type.systemBars())
            } else if (on) {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN)
            } else Compat.edgeToEdge(this)
        } catch (t: Throwable) {
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // el teclado pudo cerrarse mientras no teníamos el foco
        if (hasFocus) window.decorView.postDelayed({ if (drawer.isOpen) drawer.syncIme() }, 300L)
        // tras un diálogo o un menú las barras pueden volver: en el Gaming Mode se esconden otra vez
        if (hasFocus && gaming != null) gamingImmersive(true)
    }

    /** entra o sale del Gaming Mode (3 toques con 2 dedos, o «Salir» en sus ajustes) */
    private fun toggleGaming() {
        val m = ScreenModes.mode()
        if (m == ScreenModes.GAMING) {
            var prev = Prefs.rawInt("gamingPrev", ScreenModes.CLASSIC)
            if (prev == ScreenModes.GAMING || prev !in ScreenModes.NAMES.indices) prev = ScreenModes.CLASSIC
            val apply = {
                S.set(S.H_SCREEN, prev.toFloat())
                syncScreenMode()
                home.playEnter()
                screen.playEnter()
            }
            val v = gaming
            if (v != null) v.playExit { if (!isDestroyed) apply() } else apply()
        } else {
            Prefs.putInt("gamingPrev", m)
            menu.dismiss()
            if (drawer.isOpen) drawer.closeNow()
            if (recents.isOpen) recents.closeNow()
            home.exitEdit(true)
            home.exitClockEdit(true)
            screen.setRemoving(false)
            S.set(S.H_SCREEN, ScreenModes.GAMING.toFloat())
            gamingIntro = true
            syncScreenMode()
        }
    }

    // ---- 3 toques seguidos con 2 dedos (en cualquier modo)
    private var tfDown = 0L
    private var tfPeak = 0
    private var tfMoved = false
    private val tfX = FloatArray(2)
    private val tfY = FloatArray(2)
    private var tfCount = 0
    private var tfLast = 0L
    /** el «Toque con dos dedos» que espera por si eran los 3 toques */
    private var twoTapDeferred = false
    private val twoTapRun = Runnable {
        if (isDestroyed) return@Runnable
        twoTapDeferred = true
        try {
            runGesture(S.G_TWO_TAP)
        } finally {
            twoTapDeferred = false
        }
    }

    /**
     * Cuenta los toques quietos con 2 dedos. Devuelve true en el ACTION_UP de uno de esos toques:
     * entonces las vistas reciben un ACTION_CANCEL en vez del UP, para que ninguna lo tome como un toque
     * normal (si no, el dedo que se levanta el último podría abrir la app que tiene debajo).
     * Pellizcar y deslizar con 2 dedos se mueven, así que siguen llegando como siempre.
     */
    private fun feedTwoFingers(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                tfDown = ev.eventTime
                tfPeak = 1
                tfMoved = false
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                if (ev.pointerCount > tfPeak) tfPeak = ev.pointerCount
                if (ev.pointerCount == 2) for (i in 0 until 2) {
                    tfX[i] = ev.getX(i)
                    tfY[i] = ev.getY(i)
                }
            }
            android.view.MotionEvent.ACTION_MOVE -> if (tfPeak == 2 && !tfMoved && ev.pointerCount >= 2) {
                val lim = dp(24f)
                for (i in 0 until 2) {
                    if (kotlin.math.abs(ev.getX(i) - tfX[i]) > lim || kotlin.math.abs(ev.getY(i) - tfY[i]) > lim) tfMoved = true
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                val quiet = tfPeak == 2 && !tfMoved && ev.eventTime - tfDown < 500L
                if (quiet) {
                    tfCount = if (ev.eventTime - tfLast < TF_GAP_MS) tfCount + 1 else 1
                    tfLast = ev.eventTime
                    if (tfCount >= 3) {
                        tfCount = 0
                        // eran los 3 toques: el «Toque con dos dedos» que esperaba ya no se hace
                        root.removeCallbacks(twoTapRun)
                        root.post { if (!isDestroyed) toggleGaming() }
                    }
                } else tfCount = 0
                tfPeak = 0
                return quiet
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                tfPeak = 0
                tfCount = 0
            }
        }
        return false
    }

    /** mando o teclado en el Gaming Mode: cruceta, A, B, L1/R1, Start */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        val g = gaming
        if (g != null) {
            if (keyCode == android.view.KeyEvent.KEYCODE_BUTTON_B) {
                g.back()
                return true
            }
            if (g.key(keyCode)) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (S.b(S.GM_GESTURE) && feedTwoFingers(ev)) {
            // toque quieto con 2 dedos: las vistas lo dan por cancelado (no se abre nada por error)
            val c = android.view.MotionEvent.obtain(ev)
            c.action = android.view.MotionEvent.ACTION_CANCEL
            try {
                if (::fx.isInitialized) try { fx.feed(c, false, false) } catch (t: Throwable) { }
                super.dispatchTouchEvent(c)
            } finally {
                c.recycle()
            }
            return true
        }
        if (::fx.isInitialized && resumed) {
            try {
                // sin estela que siga al dedo; el efecto al tocar, solo en el inicio (o también sobre las apps si se pide)
                val ok = (!drawer.isOpen && !recents.isOpen) || S.b(S.FX_APPS)
                fx.feed(ev, false, ok && S.i(S.FX_TAP) > 0 && !menu.showing)
            } catch (t: Throwable) {
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private val recentsCb = object : RecentsView.Listener {
        override fun onLaunch(e: AppEntry, from: RectF) = launch(e, from)
        override fun onClose() = recents.close()
        override fun onOpenAll() {
            recents.close()
            if (!noDrawer()) drawer.open(home.launchpadX())
        }
    }
}
