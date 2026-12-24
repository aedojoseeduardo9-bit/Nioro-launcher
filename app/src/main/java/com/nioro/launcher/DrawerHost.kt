package com.nioro.launcher

import kotlin.math.max
import kotlin.math.min

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout

/**
 * Contenedor de la vista de aplicaciones: oscurece el fondo, muestra la barra de búsqueda
 * de cristal y aloja una de las 5 vistas. Su apertura/cierre es un resorte.
 */
class DrawerHost(ctx: Context) : FrameLayout(ctx) {

    interface Callback {
        fun onProgress(p: Float)
        fun onLaunch(e: AppEntry, from: RectF)
        fun onMenu(e: AppEntry, anchor: RectF)
        fun onClosed()
        fun dismissMenu()
        fun openSettings()
        /** añadir una app al inicio desde la vista de apps (gesto de la Playlist) */
        fun onAddHome(e: AppEntry) {}
    }

    var callback: Callback? = null
    private val sp = SpringValue(0f, 230f, 26f, 0.001f)
    private val ticker = Ticker { onFrame() }
    private var view: AppsView? = null
    private var viewStyle = -1
    private val search = EditText(ctx)
    private val scrim = Paint()
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val emptyRect = RectF()
    private val emptyGlass = Glass()
    /** "Sin resultados" aparece y se va con un fundido (y un pequeño crecimiento) */
    private val emptySp = SpringValue(0f, 320f, 26f, 0.003f)
    /** isla de búsqueda: 0 = barra arriba, 1 = isla flotando sobre el teclado */
    private val islandSp = SpringValue(0f, 320f, 22f, 0.002f)
    /** alto del teclado con el que se colocó la isla (se conserva mientras vuelve arriba) */
    private var islandIme = 0f
    private var emptyQuery = ""
    /** botones de "Sin resultados": buscar en Play Store y en Google (Chrome) */
    private val storeRect = RectF()
    private val webRect = RectF()
    private val btnGlass = Glass()
    private var btnDown = 0
    private val btnText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.LEFT
    }
    private var scrimShader: LinearGradient? = null
    private var insetTop = 0f
    private var insetBottom = 0f
    var isOpen = false
        private set
    private var anchorX = 0f
    private var moreDown = false

    init {
        setWillNotDraw(false)
        ticker.add(sp)
        ticker.add(emptySp)
        ticker.add(islandSp)
        visibility = GONE
        search.hint = "Buscar"
        search.setHintTextColor(0xB3FFFFFF.toInt())
        search.setTextColor(Color.WHITE)
        search.textSize = 16f
        search.isSingleLine = true
        search.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        search.imeOptions = EditorInfo.IME_ACTION_GO
        search.background = GlassDrawable(22f)
        // Barra de búsqueda One UI: lupa a la izquierda y menú ⋮ a la derecha
        search.setPadding(dp(18f).toInt(), 0, dp(14f).toInt(), 0)
        search.gravity = Gravity.CENTER_VERTICAL
        search.setCompoundDrawablesRelative(GlyphDrawable(Glyphs.SEARCH, 20f, 0xCCFFFFFF.toInt()), null, GlyphDrawable(Glyphs.MORE, 22f), null)
        search.compoundDrawablePadding = dp(12f).toInt()
        @Suppress("ClickableViewAccessibility")
        search.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    moreDown = ev.x > v.width - dp(48f)
                    moreDown // si es en ⋮ el EditText no recibe nada (ni foco ni pulsación larga)
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (moreDown) {
                        moreDown = false
                        if (ev.x > v.width - dp(56f)) {
                            hideKeyboard()
                            callback?.openSettings()
                        }
                        true
                    } else false
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    val was = moreDown
                    moreDown = false
                    was
                }
                else -> moreDown
            }
        }
        // al tocar la barra crece un poco con rebote
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                view?.setQuery(s?.toString() ?: "")
                val v = view
                val want = if (v != null && v.noResults) 1f else 0f
                if (v != null && v.noResults) emptyQuery = v.query
                if (emptySp.target != want) {
                    Mo.tune(emptySp, S.MO_MENU, 320f, 0.62f)
                    emptySp.to(want)
                    ticker.kick()
                }
                invalidate() // para mostrar u ocultar "Sin resultados"
            }
        })
        search.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) {
                val e = view?.firstMatch()
                if (e != null) {
                    val r = RectF(width / 2f - dp(30f), height / 2f - dp(30f), width / 2f + dp(30f), height / 2f + dp(30f))
                    callback?.onLaunch(e, r)
                } else {
                    // ninguna app se llama así: se busca en Google con Chrome (o se abre la web)
                    val q = search.text?.toString() ?: ""
                    if (q.isNotBlank()) searchOutside(false, q)
                }
                true
            } else false
        }
    }

    private var imeInset = 0f

    /** alto del teclado: la vista de apps sube por encima para que no tape los resultados */
    fun setIme(px: Float) {
        if (kotlin.math.abs(px - imeInset) < 0.5f) return
        imeInset = px
        val up = px > insetBottom + dp(60f)
        if (up) islandIme = px
        val t = if (up) 1f else 0f
        if (islandSp.target != t) {
            // gota de agua: sin rebote y despacio (amortiguación crítica); la forma la da placeIsland()
            islandSp.tune(60f * S.p(S.mp(S.MO_MENU, S.MP_SPEED)), 1f)
            islandSp.to(t)
            ticker.kick()
        }
        placeIsland()
        val v = view ?: return
        // con la isla abajo, las apps se quedan por encima de la isla (no solo del teclado)
        v.imeInset = if (up) px + ISLAND_H + dp(20f) else px
        v.onImeChanged()
    }

    private val ISLAND_H: Float get() = dp(48f)

    /**
     * Olvida el teclado: la barra vuelve arriba y la vista de apps recupera todo su alto. Si el teclado se
     * cierra con el launcher en segundo plano, Android no siempre avisa y la barra se quedaba a media pantalla.
     */
    private fun resetIme() {
        imeInset = 0f
        islandIme = 0f
        islandSp.snap(0f)
        view?.let {
            it.imeInset = 0f
            it.onImeChanged()
        }
        contentA = -1
        placeIsland()
    }

    /** vuelve a mirar si de verdad hay teclado en pantalla */
    fun syncIme() {
        val px = rootWindowInsets?.let { Compat.ime(it) } ?: 0
        if (px <= 0) resetIme() else setIme(px.toFloat())
    }

    /** coloca la barra: arriba, o como isla justo encima del teclado según su altura */
    private fun placeIsland() {
        val a = clamp01(sp.value)
        val q = islandSp.value
        val restTop = insetTop + dp(16f)
        val islandTop = height - islandIme - dp(12f) - ISLAND_H
        // Gota de agua en tres tiempos (q va de 0 a 1, y al revés al cerrar el teclado):
        //  1) la barra se recoge en una gota redonda,  2) la gota viaja hasta encima del teclado
        //     alargándose un poco mientras se mueve,  3) al llegar se extiende hasta su tamaño.
        val t = clamp01(q)
        val gather = smooth(t / 0.28f)                 // 0 → 1: recogerse
        val travel = smooth((t - 0.2f) / 0.58f)        // 0 → 1: viajar
        val spread = smooth((t - 0.72f) / 0.28f)       // 0 → 1: extenderse al llegar
        val bw = search.width.toFloat().coerceAtLeast(1f)
        val dropW = (ISLAND_H * 1.05f / bw).coerceAtMost(1f)
        // ancho: entero → gota → (en el sitio) un poco más estrecho que arriba, como isla
        val wf = lerp(lerp(1f, dropW, gather), 0.92f, spread)
        val moving = 4f * travel * (1f - travel)       // 0 en los extremos, 1 a mitad del viaje
        val enter = lerp(0.9f, 1f, a)
        search.translationY = (1f - a) * -dp(30f) + (islandTop - restTop) * travel
        search.scaleX = enter * wf
        search.scaleY = enter * (1f + 0.22f * moving) * lerp(1f, 0.94f, gather * (1f - spread))
        search.translationZ = dp(6f) * t
        // el texto y los iconos de la barra se esconden mientras es gota y vuelven al extenderse
        val content = clamp01(1f - gather * (1f - spread) * 1.6f)
        setSearchContentAlpha(content)
    }

    private fun smooth(x: Float): Float {
        val v = clamp01(x)
        return v * v * (3f - 2f * v)
    }

    private var contentA = -1
    private fun setSearchContentAlpha(f: Float) {
        val al = (255 * clamp01(f)).toInt()
        if (al == contentA) return
        contentA = al
        search.setHintTextColor((0xB3 * al / 255) shl 24 or 0xFFFFFF)
        val tc = S.col(S.tp(S.TX_SEARCH, S.TP_COLOR), Color.WHITE)
        search.setTextColor((((tc ushr 24) * al) / 255) shl 24 or (tc and 0xFFFFFF))
        for (d in search.compoundDrawablesRelative) d?.alpha = al
    }

    fun setInsets(top: Float, bottom: Float) {
        insetTop = top
        insetBottom = bottom
        view?.insetTop = top
        view?.insetBottom = bottom
        placeSearch()
    }

    private fun placeSearch() {
        val lp = LayoutParams(LayoutParams.MATCH_PARENT, dp(48f).toInt())
        lp.topMargin = (insetTop + dp(16f)).toInt()
        lp.leftMargin = dp(20f).toInt()
        lp.rightMargin = dp(20f).toInt()
        search.layoutParams = lp
    }

    /** vista impuesta por el modo de inicio (el Zen usa siempre el Panal, 6); -1 = la elegida en Ajustes */
    var styleOverride = -1
        set(v) {
            if (field == v) return
            field = v
            styleChanged()
        }

    private fun wantedStyle(): Int = if (styleOverride >= 0) styleOverride else Prefs.drawerStyle

    /** la vista que se usa de verdad (la del modo, si impone una) */
    val effectiveStyle: Int get() = wantedStyle()

    private fun ensureView() {
        val st = wantedStyle()
        if (view != null && st == viewStyle) return
        view?.let { removeView(it) }
        val v: AppsView = when (st) {
            1 -> FanView(context)
            2 -> GridPopupView(context)
            3 -> ListAppsView(context)
            4 -> GravityView(context)
            5 -> PlaylistView(context)
            6 -> HoneyView(context)
            7 -> WheelView(context)
            else -> LaunchpadView(context)
        }
        viewStyle = st
        v.insetTop = insetTop
        v.insetBottom = insetBottom
        v.imeInset = imeInset
        v.listener = object : AppsView.Listener {
            override fun onLaunch(e: AppEntry, from: RectF) { callback?.onLaunch(e, from) }
            override fun onMenu(e: AppEntry, anchor: RectF) { callback?.onMenu(e, anchor) }
            override fun onClose() { close() }
            override fun onTouchStart() {
                callback?.dismissMenu()
                hideKeyboard()
            }
            override fun onPull(k: Float) {
                if (kotlin.math.abs(k - pullK) < 0.002f) return
                pullK = k
                applyProgress()
            }
            override fun onAddHome(e: AppEntry) { callback?.onAddHome(e) }
        }
        addView(v, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (search.parent == null) {
            placeSearch()
            addView(search)
        }
        view = v
        v.setData(AppRepo.sorted(AppRepo.visible()), AppRepo.sorted(AppRepo.apps))
    }

    fun refreshData() {
        view?.setData(AppRepo.sorted(AppRepo.visible()), AppRepo.sorted(AppRepo.apps))
    }

    /** abre la vista con el teclado listo para buscar */
    fun showKeyboard() {
        search.requestFocus()
        search.post {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun rebuildScrim() {
        val h = height.toFloat().coerceAtLeast(1f)
        val pick = S.col(S.L_SCRIM, 0)
        // "Automático" = degradado original azul noche
        val cols = if (pick == 0) intArrayOf(0xB3060A18.toInt(), 0x8C0A1230.toInt(), 0xCC050814.toInt()) else {
            // el color se oscurece mucho: tiñe el fondo sin quitar contraste a iconos y nombres
            val c = blend(pick, 0xFF000000.toInt(), 0.74f) and 0x00FFFFFF
            val c2 = blend(pick, 0xFF000000.toInt(), 0.86f) and 0x00FFFFFF
            intArrayOf(c or 0xB3000000.toInt(), c or 0x8C000000.toInt(), c2 or 0xCC000000.toInt())
        }
        // OLED del Nothing Phone (1) en ahorro: negro puro, los píxeles apagados no gastan
        if (Compat.nothingPhone1 && Compat.lowPower(context)) cols.fill(0xFF000000.toInt())
        scrimShader = LinearGradient(0f, 0f, 0f, h, cols, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    /** Llamar cuando cambian los ajustes (estilo de vista, tamaños...). */
    fun styleChanged() {
        if (!isOpen && wantedStyle() != viewStyle) {
            view?.let { removeView(it) }
            view = null
            viewStyle = -1
        }
    }

    fun open(anchor: Float) {
        prepareOpen(anchor)
        if (S.b(S.DR_KEYBOARD) && S.b(S.DR_SEARCH)) showKeyboard()
        sp.to(1f)
        ticker.kick()
    }

    /** empieza a abrirse siguiendo al dedo (deslizar hacia arriba en el inicio) */
    fun beginDrag(anchor: Float) {
        prepareOpen(anchor)
        sp.snap(sp.value)
        ticker.kick()
    }

    fun dragTo(p: Float) {
        if (!isOpen) return
        sp.snap(p)
        ticker.kick()
    }

    /** el dedo se soltó: termina de abrirse (o vuelve a cerrarse) con la velocidad que llevaba */
    fun endDrag(open: Boolean, velocity: Float) {
        if (open) {
            Mo.tune(sp, S.MO_DRAWER_OPEN, 230f, 0.82f)
            sp.velocity = velocity
            sp.to(1f)
            ticker.kick()
            if (S.b(S.DR_KEYBOARD) && S.b(S.DR_SEARCH)) showKeyboard()
        } else {
            close()
            sp.velocity = velocity
        }
    }

    private fun prepareOpen(anchor: Float) {
        anchorX = anchor
        ensureView()
        val v = view ?: return
        v.anchorX = anchor
        search.setText("")
        if (!isOpen) {
            isOpen = true
            // si aún se estaba cerrando, la animación da la vuelta desde donde va (sin saltar a 0)
            if (visibility != VISIBLE) {
                visibility = VISIBLE
                v.progress = 0f
                sp.snap(0f)
                v.post { if (isOpen && view === v) v.onOpen() }
            }
            if (viewStyle == 4) Mo.tune(sp, S.MO_DRAWER_OPEN, 140f, 1f) else Mo.tune(sp, S.MO_DRAWER_OPEN, 230f, 0.82f)
            search.visibility = if (S.b(S.DR_SEARCH)) View.VISIBLE else View.GONE
            search.textSize = 16f * S.p(S.tp(S.TX_SEARCH, S.TP_SIZE))
            search.setTextColor(S.col(S.tp(S.TX_SEARCH, S.TP_COLOR), Color.WHITE))
            contentA = -1
            search.background = GlassDrawable(22f, 1f, S.SF_SEARCH)
            // se abre siempre con la barra arriba; si sale el teclado, él la baja
            resetIme()
            rebuildScrim()
            Hx.fire(this, S.HE_PANEL)
        }
    }

    /**
     * Seguridad contra "apps fantasma": cerrada o aún invisible, nunca recibe toques
     * (si no, tocar el inicio abriría apps que no se ven).
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!isOpen) {
            // cerrada pero aún visible y quieta: se termina de cerrar
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && !sp.active) finishClose()
            return false
        }
        if (sp.value < 0.25f) {
            // se está abriendo; si el resorte se quedó parado, se reanuda
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && !sp.active) {
                sp.to(1f)
                ticker.kick()
            }
            return true
        }
        // los botones de "Sin resultados" van por delante de la vista de apps
        if (emptySp.value > 0.5f || btnDown != 0) {
            val x = ev.x
            val y = ev.y
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    btnDown = when {
                        storeRect.contains(x, y) -> 1
                        webRect.contains(x, y) -> 2
                        else -> 0
                    }
                    if (btnDown != 0) {
                        Hx.fire(this, S.HE_ICON)
                        invalidate()
                        return true
                    }
                }
                MotionEvent.ACTION_MOVE -> if (btnDown != 0) return true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (btnDown != 0) {
                    val b = btnDown
                    btnDown = 0
                    invalidate()
                    if (ev.actionMasked == MotionEvent.ACTION_UP) {
                        val q = search.text?.toString() ?: ""
                        if (b == 1 && storeRect.contains(x, y)) searchOutside(true, q)
                        if (b == 2 && webRect.contains(x, y)) searchOutside(false, q)
                    }
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** abre Play Store o Google con lo escrito; el cajón se cierra detrás */
    private fun searchOutside(store: Boolean, q: String) {
        hideKeyboard()
        Hx.fire(this, S.HE_OPEN)
        val ok = if (store) WebSearch.playStore(context, q) else WebSearch.google(context, q)
        if (ok) postDelayed({ closeNow(); search.setText("") }, 400L)
    }

    /** Si quedó visible estando cerrada (p. ej. tras pausar el launcher), se oculta del todo. */
    fun sanitize() {
        if (!isOpen && visibility == VISIBLE && !sp.active) finishClose()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        hideKeyboard()
        search.clearFocus()
        Mo.tune(sp, S.MO_DRAWER_CLOSE, 260f, 1f)
        sp.to(0f)
        ticker.kick()
    }

    fun closeNow() {
        isOpen = false
        hideKeyboard()
        sp.snap(0f)
        finishClose()
    }

    private fun finishClose() {
        pullK = 0f
        view?.onClosed()
        view?.progress = 0f
        visibility = GONE
        resetIme()
        callback?.onProgress(0f)
        callback?.onClosed()
        styleChanged()
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(search.windowToken, 0)
    }

    /** tirar para cerrar: el fondo se aclara, la barra se va y asoma el inicio mientras el dedo baja */
    private var pullK = 0f

    private fun applyProgress() {
        val a = clamp01(sp.value)
        search.alpha = a * (1f - pullK)
        // la barra entra desde arriba creciendo, y con el teclado se vuelve isla
        placeIsland()
        callback?.onProgress(a * (1f - pullK * 0.85f))
        invalidate()
    }

    private fun onFrame(): Boolean {
        val p = sp.value
        val v = view
        if (v != null) {
            v.progress = p
            v.invalidate()
        }
        applyProgress()
        if (!sp.active && !isOpen && p <= 0.001f) {
            finishClose()
            return false
        }
        return false
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        rebuildScrim()
    }

    override fun onDraw(c: Canvas) {
        val a = clamp01(sp.value)
        scrim.shader = scrimShader
        val black = Compat.nothingPhone1 && Compat.lowPower(context)
        val dim = if (black) 1f else S.p(S.DR_DIM) * (if (viewStyle == 1 || viewStyle == 2) 0.75f else 1f)
        scrim.alpha = (255 * a * (1f - pullK * 0.8f) * dim).toInt().coerceIn(0, 255)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
    }

    /**
     * "Sin resultados": se dibuja encima de la vista cuando la búsqueda no encuentra nada, con dos botones
     * para buscar fuera: en Play Store (por si es una app que no tienes) y en Google con Chrome.
     */
    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        if (view == null) return
        val e = emptySp.value
        if (e < 0.01f) {
            storeRect.setEmpty()
            webRect.setEmpty()
            return
        }
        val a = clamp01(sp.value) * clamp01(e)
        val cx = width / 2f
        val keyboard = islandSp.target > 0.5f
        // con el teclado abierto la barra baja a la isla, así que arriba queda sitio libre
        val freeTop = insetTop + (if (keyboard) dp(12f) else dp(80f))
        val freeBottom = if (keyboard) height - islandIme - ISLAND_H - dp(24f) else height * 0.84f
        val free = max(dp(1f), freeBottom - freeTop)
        // Con teclados altos (p. ej. Honor) no cabe la tarjeta entera: se quita la lupa y la segunda línea,
        // y si aún así no cabe, se encoge todo. Nunca se monta sobre la barra de búsqueda.
        val compact = free < dp(276f)
        val k = if (compact) (free / dp(182f)).coerceIn(0.55f, 1f) else 1f
        val pad = dp(if (compact) 12f else 18f) * k
        val btnH = dp(if (compact) 44f else 48f) * k
        val gap = dp(if (compact) 8f else 10f) * k
        val textH = dp(if (compact) 30f else 62f) * k
        val between = dp(if (compact) 8f else 14f) * k
        val r = if (compact) 0f else dp(34f)
        val iconH = if (compact) 0f else r * 2f + dp(24f)
        val need = iconH + textH + between + btnH * 2f + gap
        val top = freeTop + max(0f, (free - need) / 2f)
        val cy = top + r
        // tarjeta propia debajo de todo (algunas vistas, como la Rejilla, tienen su panel y su título justo ahí)
        val bw = min(width - dp(48f), dp(300f))
        cardRect.set(cx - bw / 2f - pad, top - pad, cx + bw / 2f + pad, top + need + pad)
        val ce = 0.94f + 0.06f * clamp01(e)
        cardRect.inset(cardRect.width() * (1f - ce) / 2f, cardRect.height() * (1f - ce) / 2f)
        cardPaint.color = 0xF0121628.toInt()
        cardPaint.alpha = (240 * a).toInt()
        c.drawRoundRect(cardRect, dp(30f), dp(30f), cardPaint)
        if (!compact) {
            val rr = r * e
            emptyRect.set(cx - rr, cy - rr, cx + rr, cy + rr)
            emptyGlass.draw(c, emptyRect, rr, a * 0.8f, true, S.SF_SEARCH)
            Glyphs.draw(c, Glyphs.SEARCH, cx, cy, r * e, Color.WHITE, a)
        }
        var y = top + iconH + dp(18f) * k
        emptyPaint.textSize = dp(18f) * k
        emptyPaint.alpha = (255 * a).toInt()
        // una búsqueda muy larga se encoge para no salirse de la tarjeta
        val title = "No tienes «" + emptyQuery + "»"
        val tw = emptyPaint.measureText(title)
        if (tw > bw) emptyPaint.textSize *= bw / tw
        c.drawText(title, cx, y, emptyPaint)
        if (!compact) {
            y += dp(24f)
            emptyPaint.textSize = dp(14f)
            emptyPaint.alpha = (170 * a).toInt()
            c.drawText("Búscalo fuera del launcher", cx, y, emptyPaint)
        }
        // botones
        var bt = top + iconH + textH + between
        storeRect.set(cx - bw / 2f, bt, cx + bw / 2f, bt + btnH)
        bt += btnH + gap
        webRect.set(cx - bw / 2f, bt, cx + bw / 2f, bt + btnH)
        drawButton(c, storeRect, 1, "Buscar en Play Store", a, e)
        drawButton(c, webRect, 2, if (WebSearch.isUrl(emptyQuery)) "Abrir la web en Chrome" else "Buscar en Google (Chrome)", a, e)
    }

    private val btnTmp = RectF()
    private val cardRect = RectF()
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tri = android.graphics.Path()

    private fun drawButton(c: Canvas, r: RectF, kind: Int, label: String, a: Float, e: Float) {
        val pressed = btnDown == kind
        val s = (0.92f + 0.08f * e) * (if (pressed) 0.95f else 1f)
        btnTmp.set(r.centerX() - r.width() * s / 2f, r.centerY() - r.height() * s / 2f, r.centerX() + r.width() * s / 2f, r.centerY() + r.height() * s / 2f)
        btnGlass.draw(c, btnTmp, btnTmp.height() / 2f, a * (if (pressed) 1f else 0.85f), true, S.SF_SEARCH)
        val ix = btnTmp.left + dp(26f)
        val iy = btnTmp.centerY()
        if (kind == 1) {
            // triángulo de "reproducir" de colores, como el de la tienda
            tri.reset()
            tri.moveTo(ix - dp(7f), iy - dp(9f))
            tri.lineTo(ix + dp(9f), iy)
            tri.lineTo(ix - dp(7f), iy + dp(9f))
            tri.close()
            btnText.color = 0xFF34C759.toInt()
            btnText.alpha = (255 * a).toInt()
            c.drawPath(tri, btnText)
        } else {
            // una "G" dentro de un círculo
            btnText.color = 0xFF4285F4.toInt()
            btnText.alpha = (255 * a).toInt()
            c.drawCircle(ix, iy, dp(11f), btnText)
            btnText.color = Color.WHITE
            btnText.alpha = (255 * a).toInt()
            btnText.textSize = dp(14f)
            btnText.isFakeBoldText = true
            btnText.textAlign = Paint.Align.CENTER
            c.drawText("G", ix, iy - (btnText.descent() + btnText.ascent()) / 2f, btnText)
            btnText.isFakeBoldText = false
            btnText.textAlign = Paint.Align.LEFT
        }
        btnText.color = Color.WHITE
        btnText.alpha = (255 * a).toInt()
        btnText.textSize = dp(15.5f)
        c.drawText(label, ix + dp(22f), iy - (btnText.descent() + btnText.ascent()) / 2f, btnText)
    }

    override fun onDetachedFromWindow() {
        ticker.stop()
        super.onDetachedFromWindow()
    }
}

/** Contenedor de Recientes con su propio resorte de entrada/salida. */
class RecentsHost(ctx: Context) : FrameLayout(ctx) {
    val view = RecentsView(ctx)
    private val sp = SpringValue(0f, 240f, 27f, 0.001f)
    private val ticker = Ticker { onFrame() }
    private val scrim = Paint()
    var isOpen = false
        private set
    var onProgress: ((Float) -> Unit)? = null

    init {
        setWillNotDraw(false)
        ticker.add(sp)
        visibility = GONE
        scrim.color = 0xFF050814.toInt()
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun open(items: List<AppEntry>) {
        view.setItems(items)
        isOpen = true
        visibility = VISIBLE
        if (Prefs.recentsAnim == 0) Mo.tune(sp, S.MO_RECENTS_OPEN, 240f, 0.85f) else Mo.tune(sp, S.MO_RECENTS_OPEN, 200f, 0.75f)
        Hx.fire(this, S.HE_PANEL)
        sp.to(1f)
        ticker.kick()
    }

    /**
     * Seguridad contra "apps fantasma": cerrada o aún invisible, nunca recibe toques
     * (si no, tocar el inicio abriría apps que no se ven).
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!isOpen) {
            // cerrada pero aún visible y quieta: se termina de cerrar
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && !sp.active) closeNow()
            return false
        }
        if (sp.value < 0.25f) {
            // se está abriendo; si el resorte se quedó parado, se reanuda
            if (ev.actionMasked == MotionEvent.ACTION_DOWN && !sp.active) {
                sp.to(1f)
                ticker.kick()
            }
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Si quedó visible estando cerrada (p. ej. tras pausar el launcher), se oculta del todo. */
    fun sanitize() {
        if (!isOpen && visibility == VISIBLE && !sp.active) closeNow()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        Mo.tune(sp, S.MO_RECENTS_CLOSE, 280f, 1f)
        sp.to(0f)
        ticker.kick()
    }

    fun closeNow() {
        isOpen = false
        sp.snap(0f)
        visibility = GONE
        onProgress?.invoke(0f)
    }

    private fun onFrame(): Boolean {
        view.progress = sp.value
        view.invalidate()
        onProgress?.invoke(clamp01(sp.value))
        invalidate()
        if (!isOpen && !sp.active) {
            visibility = GONE
            onProgress?.invoke(0f)
        }
        return false
    }

    override fun onDraw(c: Canvas) {
        // el fondo de recientes sigue el color de los paneles (temas de color)
        val pick = S.col(S.L_SCRIM, 0)
        scrim.color = if (pick == 0) 0xFF050814.toInt() else blend(pick, 0xFF000000.toInt(), 0.82f)
        scrim.alpha = (170 * clamp01(sp.value) * S.p(S.RC_DIM)).toInt().coerceIn(0, 255)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
    }

    override fun onDetachedFromWindow() {
        ticker.stop()
        super.onDetachedFromWindow()
    }
}

/** Utilidad para View.visibility legible. */
fun View.shown(): Boolean = visibility == View.VISIBLE
