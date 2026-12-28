package com.aquaboy.winlauncher

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

internal interface IslandHost {
    fun openPackage(pkg: String)
    fun lockScreen()
    fun openSettings()
    fun glassBackground(v: View): GlassDrawable? = null
}

/** Tombol transport media yang digambar sendiri: 0 sebelumnya, 1 putar, 2 jeda, 3 berikutnya. */
internal class TransportGlyph(ctx: Context, var kind: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val s = min(width, height) * 0.30f
        val path = Path()
        when (kind) {
            1 -> {
                path.moveTo(cx - s * 0.7f, cy - s)
                path.lineTo(cx - s * 0.7f, cy + s)
                path.lineTo(cx + s * 0.95f, cy)
                path.close()
                c.drawPath(path, p)
            }
            2 -> {
                c.drawRoundRect(RectF(cx - s * 0.8f, cy - s, cx - s * 0.2f, cy + s), 3f, 3f, p)
                c.drawRoundRect(RectF(cx + s * 0.2f, cy - s, cx + s * 0.8f, cy + s), 3f, 3f, p)
            }
            0 -> {
                c.drawRect(cx - s, cy - s * 0.8f, cx - s * 0.7f, cy + s * 0.8f, p)
                path.moveTo(cx + s, cy - s * 0.8f)
                path.lineTo(cx + s, cy + s * 0.8f)
                path.lineTo(cx - s * 0.6f, cy)
                path.close()
                c.drawPath(path, p)
            }
            else -> {
                c.drawRect(cx + s * 0.7f, cy - s * 0.8f, cx + s, cy + s * 0.8f, p)
                path.moveTo(cx - s, cy - s * 0.8f)
                path.lineTo(cx - s, cy + s * 0.8f)
                path.lineTo(cx + s * 0.6f, cy)
                path.close()
                c.drawPath(path, p)
            }
        }
    }
}

/**
 * Pulau dinamis: pil hitam di tengah atas. Menampilkan notifikasi baru dan lagu yang sedang diputar;
 * diketuk untuk membuka kontrol musik, volume, dan pintasan.
 */
internal class IslandView(ctx: Context, private val host: IslandHost) : FrameLayout(ctx) {

    private enum class St { IDLE, COMPACT, FULL }

    private var st = St.IDLE
    private val handler = Handler(Looper.getMainLooper())
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var availW = 0
    private var curW = 0
    private var curH = 0
    private var anim: ValueAnimator? = null
    private val bg = GradientDrawable().apply { setColor(0xFF000000.toInt()) }
    private var gd: GlassDrawable? = null

    private var nPkg: String? = null
    private var nTitle = ""
    private var nText = ""
    private var compactKind = 0 // 0 notifikasi, 1 musik

    private var controller: MediaController? = null
    private var msm: MediaSessionManager? = null
    private var mTitle = ""
    private var mArtist = ""
    private var mArt: Bitmap? = null
    private var mDuration = 0L
    private var playing = false

    private var torchOn = false
    private var torchId: String? = null

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun t(sp: Float, color: Int, bold: Boolean = false, lines: Int = 1): TextView =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            maxLines = lines
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

    private fun roundOutline(r: Int): ViewOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) {
            o.setRoundRect(0, 0, v.width, v.height, dp(r).toFloat())
        }
    }

    // ----- idle -----
    private val idleArt = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = roundOutline(5)
        clipToOutline = true
    }
    private val idleText = t(11f, 0xFFFFFFFF.toInt())
    private val idleRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(idleArt, LinearLayout.LayoutParams(dp(18), dp(18)))
        addView(idleText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
    }

    // ----- compact -----
    private val cIcon = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = roundOutline(8)
        clipToOutline = true
    }
    private val cTitle = t(13f, 0xFFFFFFFF.toInt(), true)
    private val cText = t(12f, 0xFFB5B8BD.toInt())
    private val compactRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(cIcon, LinearLayout.LayoutParams(dp(30), dp(30)))
        addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(cTitle)
                addView(cText)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) }
        )
    }

    // ----- full -----
    private val grip = FrameLayout(ctx).apply {
        addView(
            View(ctx).apply {
                background = GradientDrawable().apply { setColor(0x66FFFFFF); cornerRadius = dp(2).toFloat() }
            },
            LayoutParams(dp(36), dp(4), Gravity.CENTER)
        )
        setOnClickListener { collapse() }
    }

    private val nIcon = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = roundOutline(9)
        clipToOutline = true
    }
    private val nTitleTv = t(14f, 0xFFFFFFFF.toInt(), true)
    private val nTextTv = t(12.5f, 0xFFC4C7CC.toInt(), false, 3)
    private val openBtn = t(12.5f, 0xFFFFFFFF.toInt(), true).apply {
        text = "Buka"
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(16).toFloat() }
        setOnClickListener {
            nPkg?.let { host.openPackage(it) }
            collapse()
        }
    }
    private val notifCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(nIcon, LinearLayout.LayoutParams(dp(38), dp(38)))
        addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(nTitleTv)
                addView(nTextTv)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
                rightMargin = dp(8)
            }
        )
        addView(openBtn)
    }

    private val artBig = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = GradientDrawable().apply { setColor(0x40FFFFFF); cornerRadius = dp(12).toFloat() }
        outlineProvider = roundOutline(12)
        clipToOutline = true
    }
    private val mTitleTv = t(15f, 0xFFFFFFFF.toInt(), true)
    private val mArtistTv = t(12.5f, 0xFFB5B8BD.toInt())
    private val progress = SeekBar(ctx).apply {
        max = 1000
        thumbTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
        progressTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x44FFFFFF)
    }
    private val prevBtn = TransportGlyph(ctx, 0)
    private val playBtn = TransportGlyph(ctx, 1)
    private val nextBtn = TransportGlyph(ctx, 3)
    private val mediaCard = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(artBig, LinearLayout.LayoutParams(dp(58), dp(58)))
                addView(
                    LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(mTitleTv)
                        addView(mArtistTv)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(12) }
                )
            }
        )
        addView(progress, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(28)).apply { topMargin = dp(6) })
        addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(prevBtn, LinearLayout.LayoutParams(dp(64), dp(44)))
                addView(playBtn, LinearLayout.LayoutParams(dp(64), dp(44)))
                addView(nextBtn, LinearLayout.LayoutParams(dp(64), dp(44)))
            }
        )
    }

    private val volSeek = SeekBar(ctx).apply {
        thumbTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
        progressTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x44FFFFFF)
    }
    private val volRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(t(12f, 0xFFB5B8BD.toInt()).apply { text = "Volume" }, LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(volSeek, LinearLayout.LayoutParams(0, dp(32), 1f))
    }

    private fun chip(label: String, onClick: (TextView) -> Unit): TextView =
        t(12f, 0xFFFFFFFF.toInt(), true).apply {
            text = label
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(10), dp(4), dp(10))
            background = GradientDrawable().apply { setColor(0x26FFFFFF); cornerRadius = dp(16).toFloat() }
            setOnClickListener { onClick(this) }
        }

    private val torchChip = chip("Senter") { toggleTorch(it) }
    private val ringChip = chip("Nada") { toggleRinger(it) }
    private val lockChip = chip("Kunci") {
        collapse()
        host.lockScreen()
    }
    private val setChip = chip("Setelan") {
        collapse()
        host.openSettings()
    }
    private val chips = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        for ((i, c) in listOf(torchChip, ringChip, lockChip, setChip).withIndex()) {
            addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) leftMargin = dp(8)
            })
        }
    }

    private val fullCol = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(grip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(18)))
        addView(notifCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        addView(mediaCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        addView(volRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        addView(chips, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private val padH = dp(14)
    private val padV = dp(8)

    init {
        gd = host.glassBackground(this)
        background = gd ?: bg
        elevation = if (gd != null) dp(4).toFloat() else dp(8).toFloat()
        curW = dp(96)
        curH = dp(30)
        clipChildren = true
        for (v in listOf(idleRow, compactRow, fullCol)) {
            addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        }
        compactRow.visibility = View.GONE
        fullCol.visibility = View.GONE
        bg.cornerRadius = dp(15).toFloat()
        setOnClickListener { onTapped() }
        setOnLongClickListener {
            if (st != St.FULL) go(St.FULL, true)
            true
        }

        volSeek.max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser) audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        progress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {
                val c = controller ?: return
                if (mDuration > 0) c.transportControls.seekTo(mDuration * (s?.progress ?: 0) / 1000L)
            }
        })
        prevBtn.setOnClickListener { controller?.transportControls?.skipToPrevious() }
        nextBtn.setOnClickListener { controller?.transportControls?.skipToNext() }
        playBtn.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            if (playing) c.transportControls.pause() else c.transportControls.play()
        }
        bindIdle()
    }

    // ---------- posisi ----------
    fun place(topPx: Int, availWidth: Int) {
        availW = availWidth
        val lp = (layoutParams as? LayoutParams) ?: LayoutParams(curW, curH)
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.topMargin = topPx
        layoutParams = lp
        go(st, false)
    }

    private fun tablet(): Boolean = resources.configuration.smallestScreenWidthDp >= 600

    private fun targetW(s: St): Int {
        val cap = max(dp(120), availW - dp(24))
        return when (s) {
            St.IDLE -> min(if (mTitle.isNotEmpty()) dp(160) else dp(96), cap)
            St.COMPACT -> min(if (tablet()) dp(320) else dp(290), cap)
            St.FULL -> min(if (tablet()) dp(400) else dp(380), cap)
        }
    }

    private fun targetH(s: St, w: Int): Int = when (s) {
        St.IDLE -> dp(30)
        St.COMPACT -> dp(52)
        St.FULL -> {
            fullCol.measure(
                MeasureSpec.makeMeasureSpec(w - 2 * padH, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            )
            fullCol.measuredHeight + 2 * dp(10)
        }
    }

    private fun go(s: St, animate: Boolean = true) {
        val prev = st
        st = s
        when (s) {
            St.IDLE -> bindIdle()
            St.COMPACT -> bindCompact()
            St.FULL -> bindFull()
        }
        val tw = targetW(s)
        val th = targetH(s, tw)
        setPadding(padH, padV, padH, padV)
        if (prev != s || !animate) {
            fade(idleRow, s == St.IDLE, animate)
            fade(compactRow, s == St.COMPACT, animate)
            fade(fullCol, s == St.FULL, animate)
        }
        if (s == St.FULL) {
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
        resize(tw, th, animate && Th.animations)
    }

    private fun fade(v: View, show: Boolean, animate: Boolean) {
        v.animate().cancel()
        if (!animate || !Th.animations) {
            v.alpha = 1f
            v.visibility = if (show) View.VISIBLE else View.GONE
            return
        }
        if (show) {
            v.visibility = View.VISIBLE
            v.alpha = 0f
            v.animate().alpha(1f).setStartDelay(110).setDuration(170).start()
        } else {
            v.animate().alpha(0f).setStartDelay(0).setDuration(90).withEndAction {
                if (!isShown(v)) v.visibility = View.GONE
            }.start()
        }
    }

    private fun isShown(v: View): Boolean = when (st) {
        St.IDLE -> v === idleRow
        St.COMPACT -> v === compactRow
        St.FULL -> v === fullCol
    }

    private fun resize(tw: Int, th: Int, animate: Boolean) {
        anim?.cancel()
        val w0 = if (curW <= 0) tw else curW
        val h0 = if (curH <= 0) th else curH
        if (!animate) {
            applySize(tw, th)
            return
        }
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            interpolator = OvershootInterpolator(0.8f)
            addUpdateListener {
                val f = it.animatedValue as Float
                applySize((w0 + (tw - w0) * f).toInt(), (h0 + (th - h0) * f).toInt())
            }
            start()
        }
    }

    private fun applySize(w: Int, h: Int) {
        curW = w
        curH = max(dp(24), h)
        bg.cornerRadius = min(curH / 2f, dp(32).toFloat())
        gd?.radius = bg.cornerRadius
        val lp = (layoutParams as? LayoutParams) ?: return
        lp.width = curW
        lp.height = curH
        layoutParams = lp
    }

    // ---------- interaksi ----------
    private fun onTapped() {
        when (st) {
            St.IDLE -> go(St.FULL)
            St.COMPACT -> if (compactKind == 0 && nPkg != null) {
                host.openPackage(nPkg!!)
                go(St.IDLE)
            } else go(St.FULL)
            St.FULL -> {}
        }
    }

    fun collapse() {
        handler.removeCallbacks(back)
        handler.removeCallbacks(tick)
        if (st != St.IDLE) go(St.IDLE)
    }

    private val back = Runnable { if (st == St.COMPACT) go(St.IDLE) else if (st == St.FULL) collapse() }

    private fun scheduleBack(ms: Long) {
        handler.removeCallbacks(back)
        handler.postDelayed(back, ms)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (st == St.FULL && ev.actionMasked == MotionEvent.ACTION_DOWN) scheduleBack(12000)
        return super.dispatchTouchEvent(ev)
    }

    // ---------- notifikasi ----------
    fun onNotification(pkg: String, title: String, text: String) {
        nPkg = pkg
        nTitle = title
        nText = text
        compactKind = 0
        if (st == St.FULL) {
            go(St.FULL, false)
            scheduleBack(12000)
        } else {
            go(St.COMPACT)
            scheduleBack(4500)
        }
    }

    private fun appIcon(pkg: String?): android.graphics.drawable.Drawable? =
        try {
            if (pkg == null) null else context.packageManager.getApplicationIcon(pkg)
        } catch (e: Exception) {
            null
        }

    // ---------- bind ----------
    private fun bindIdle() {
        if (mTitle.isNotEmpty()) {
            idleArt.visibility = View.VISIBLE
            idleArt.setImageBitmap(mArt)
            idleText.visibility = View.VISIBLE
            idleText.text = (if (playing) "♪ " else "❙❙ ") + mTitle
        } else {
            idleArt.visibility = View.GONE
            idleText.visibility = View.GONE
        }
        idleRow.gravity = Gravity.CENTER
    }

    private fun bindCompact() {
        if (compactKind == 0) {
            cIcon.setImageDrawable(appIcon(nPkg))
            cTitle.text = nTitle.ifEmpty { "Notifikasi baru" }
            cText.text = nText
            cText.visibility = if (nText.isEmpty()) View.GONE else View.VISIBLE
        } else {
            cIcon.setImageBitmap(mArt)
            cTitle.text = mTitle
            cText.text = mArtist
            cText.visibility = if (mArtist.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun bindFull() {
        val hasN = nTitle.isNotEmpty() || nText.isNotEmpty()
        notifCard.visibility = if (hasN) View.VISIBLE else View.GONE
        if (hasN) {
            nIcon.setImageDrawable(appIcon(nPkg))
            nTitleTv.text = nTitle
            nTextTv.text = nText
        }
        val hasM = mTitle.isNotEmpty()
        mediaCard.visibility = if (hasM) View.VISIBLE else View.GONE
        if (hasM) {
            artBig.setImageBitmap(mArt)
            mTitleTv.text = mTitle
            mArtistTv.text = mArtist
            playBtn.kind = if (playing) 2 else 1
            playBtn.invalidate()
            progress.visibility = if (mDuration > 0) View.VISIBLE else View.GONE
        }
        volSeek.progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        torchChip.alpha = if (torchOn) 1f else 0.75f
        (torchChip.background as? GradientDrawable)?.setColor(if (torchOn) Th.accent else 0x26FFFFFF)
        val vib = audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
        ringChip.text = if (vib) "Getar" else "Nada"
    }

    private val tick = object : Runnable {
        override fun run() {
            if (st != St.FULL) return
            val c = controller
            val ps = c?.playbackState
            if (ps != null && mDuration > 0) {
                var pos = ps.position
                if (ps.state == PlaybackState.STATE_PLAYING) {
                    pos += ((SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime) * ps.playbackSpeed).toLong()
                }
                progress.progress = (pos.coerceIn(0L, mDuration) * 1000L / mDuration).toInt()
            }
            volSeek.progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            handler.postDelayed(this, 1000)
        }
    }

    // ---------- media ----------
    private val sessListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list) }

    private val cb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            refreshMedia(false)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            refreshMedia(true)
        }

        override fun onSessionDestroyed() {
            pick(null)
        }
    }

    fun startMedia() {
        if (msm != null) return
        try {
            val m = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val cn = ComponentName(context, NotifService::class.java)
            m.addOnActiveSessionsChangedListener(sessListener, cn)
            msm = m
            pick(m.getActiveSessions(cn))
        } catch (e: Exception) {
            msm = null
        }
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        anim?.cancel()
        try {
            controller?.unregisterCallback(cb)
            msm?.removeOnActiveSessionsChangedListener(sessListener)
        } catch (e: Exception) {
        }
        controller = null
        msm = null
    }

    private fun pick(list: List<MediaController>?) {
        val best = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list?.firstOrNull()
        if (best?.sessionToken != controller?.sessionToken) {
            try {
                controller?.unregisterCallback(cb)
            } catch (e: Exception) {
            }
            controller = best
            try {
                best?.registerCallback(cb)
            } catch (e: Exception) {
            }
        }
        refreshMedia(false)
    }

    private fun refreshMedia(announce: Boolean) {
        val c = controller
        var newTitle = ""
        if (c == null) {
            mTitle = ""
            mArtist = ""
            mArt = null
            mDuration = 0L
            playing = false
        } else {
            val md = c.metadata
            newTitle = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
            val changed = newTitle.isNotEmpty() && newTitle != mTitle
            mTitle = newTitle
            mArtist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
            mArt = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            mDuration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
            if (announce && changed && playing && st == St.IDLE) {
                compactKind = 1
                go(St.COMPACT)
                scheduleBack(3500)
                return
            }
        }
        when (st) {
            St.IDLE -> go(St.IDLE)
            St.FULL -> go(St.FULL, false)
            St.COMPACT -> if (compactKind == 1) go(St.COMPACT, false)
        }
    }

    // ---------- utilitas ----------
    private fun toggleTorch(chip: TextView) {
        try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            if (torchId == null) {
                torchId = cm.cameraIdList.firstOrNull {
                    cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }
            val id = torchId ?: return
            torchOn = !torchOn
            cm.setTorchMode(id, torchOn)
        } catch (e: Exception) {
            torchOn = false
        }
        (chip.background as? GradientDrawable)?.setColor(if (torchOn) Th.accent else 0x26FFFFFF)
        chip.alpha = if (torchOn) 1f else 0.75f
    }

    private fun toggleRinger(chip: TextView) {
        try {
            audio.ringerMode = if (audio.ringerMode == AudioManager.RINGER_MODE_NORMAL)
                AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
        } catch (e: Exception) {
        }
        chip.text = if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) "Getar" else "Nada"
    }
}
