package com.aquaboy.winlauncher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import java.lang.ref.WeakReference

/**
 * Registri jendela milik launcher (File Explorer, Pengaturan) untuk pratinjau di taskbar.
 * Jendela aplikasi lain tidak bisa di-capture Android tanpa izin rekam layar, jadi hanya
 * jendela launcher sendiri yang punya pratinjau gambar.
 */
object WinPreview {
    private val acts = HashMap<String, WeakReference<Activity>>()
    private val snaps = HashMap<String, Bitmap>()
    private val resumed = HashSet<String>()
    private var installed = false

    private fun keyOf(a: Activity) = a.componentName.flattenToString()

    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {
                if (a is MainActivity) return
                acts[keyOf(a)] = WeakReference(a)
            }
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) {
                if (a is MainActivity) return
                acts[keyOf(a)] = WeakReference(a)
                resumed.add(keyOf(a))
            }
            override fun onActivityPaused(a: Activity) {
                if (a is MainActivity) return
                val k = keyOf(a)
                resumed.remove(k)
                capture(a, 640)?.let { snaps[k] = it }
            }
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {
                if (a is MainActivity) return
                val k = keyOf(a)
                if (acts[k]?.get() === a) {
                    acts.remove(k)
                    snaps.remove(k)
                    resumed.remove(k)
                }
            }
        })
    }

    private fun capture(a: Activity, maxW: Int): Bitmap? = try {
        val v = a.window.decorView
        if (v.width <= 0 || v.height <= 0) null else {
            val sc = maxW.toFloat() / v.width
            val bh = (v.height * sc).toInt().coerceAtLeast(1)
            val b = Bitmap.createBitmap(maxW, bh, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.scale(sc, sc)
            v.draw(c)
            b
        }
    } catch (t: Throwable) {
        null
    }

    /** Gambar terbaru jendela: langsung kalau sedang tampil, kalau tidak, gambar terakhir sebelum diminimalkan. */
    fun thumb(key: String): Bitmap? {
        val a = acts[key]?.get()
        if (a != null && key in resumed) capture(a, 640)?.let { snaps[key] = it; return it }
        return snaps[key]
    }

    fun close(key: String) {
        val a = acts[key]?.get() ?: return
        try { a.finishAndRemoveTask() } catch (t: Throwable) { a.finish() }
    }
}

/**
 * Kartu pratinjau di atas (atau di bawah) ikon taskbar.
 * [own] = jendela milik launcher: ada gambar. Selain itu hanya ikon + keterangan.
 */
internal fun Activity.showPreviewCard(
    anchor: View,
    title: String,
    iconBmp: Bitmap,
    key: String,
    own: Boolean,
    below: Boolean,
    onOpen: () -> Unit,
    onMore: () -> Unit
): PopupWindow? {
    val h = Handler(Looper.getMainLooper())
    var pop: PopupWindow? = null
    val cardW = dp(240)
    val card = ll(true).apply {
        setPadding(dp(10), dp(8), dp(10), dp(10))
        background = rounded(Th.withAlpha(Th.p.panel, 0xF2), dpf(14f), Th.p.stroke, 1)
        elevation = dpf(12f)
    }
    val head = ll(false, Gravity.CENTER_VERTICAL)
    head.addView(ImageView(this).apply { setImageBitmap(iconBmp) }, LinearLayout.LayoutParams(dp(18), dp(18)))
    head.addView(
        tv(title, 12f, Th.p.text, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    )
    if (own) {
        head.addView(
            tv("✕", 13f, Th.p.dim, true).apply {
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = ripple(dpf(6f))
                setOnClickListener { WinPreview.close(key); pop?.dismiss() }
            }
        )
    }
    card.addView(head, LinearLayout.LayoutParams(cardW - dp(20), ViewGroup.LayoutParams.WRAP_CONTENT))

    val shot = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = rounded(Th.withAlpha(Th.p.bg, 0xFF), dpf(8f), Th.p.stroke, 1)
        setOnClickListener { pop?.dismiss(); onOpen() }
    }
    val tvNote = tv("", 11f, Th.p.dim)
    val tick = object : Runnable {
        override fun run() {
            val b = if (own) WinPreview.thumb(key) else null
            if (b != null) shot.setImageBitmap(b)
            if (own && pop?.isShowing == true) h.postDelayed(this, 700)
        }
    }
    if (own) {
        card.addView(shot, LinearLayout.LayoutParams(cardW - dp(20), dp(150)).apply { topMargin = dp(8) })
        tvNote.text = "Klik untuk membuka jendela"
        tick.run()
        if (WinPreview.thumb(key) == null) tvNote.text = "Belum ada gambar. Buka jendelanya sekali dulu."
    } else {
        shot.setImageBitmap(iconBmp)
        shot.scaleType = ImageView.ScaleType.CENTER_INSIDE
        shot.setPadding(dp(24), dp(16), dp(24), dp(16))
        card.addView(shot, LinearLayout.LayoutParams(cardW - dp(20), dp(110)).apply { topMargin = dp(8) })
        tvNote.text = "Android tidak mengizinkan pratinjau jendela aplikasi lain."
    }
    card.addView(tvNote, LinearLayout.LayoutParams(cardW - dp(20), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

    val row = ll(false, Gravity.CENTER_VERTICAL)
    row.addView(
        textButton("Buka", true) { pop?.dismiss(); onOpen() },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) }
    )
    row.addView(
        textButton("Lainnya…", false) { pop?.dismiss(); onMore() },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    )
    card.addView(row, LinearLayout.LayoutParams(cardW - dp(20), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

    val p = PopupWindow(card, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false)
    pop = p
    p.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    p.isOutsideTouchable = true
    p.inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
    // Tidak fokus: jendela utama tetap berfokus, jadi bilah navigasi Android tidak muncul.
    p.elevation = dpf(12f)
    p.setOnDismissListener { h.removeCallbacksAndMessages(null) }

    card.measure(
        View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    )
    val dm = resources.displayMetrics
    val loc = IntArray(2)
    anchor.getLocationOnScreen(loc)
    val x = (loc[0] + anchor.width / 2 - cardW / 2).coerceIn(dp(6), (dm.widthPixels - cardW - dp(6)).coerceAtLeast(dp(6)))
    val y = if (below) loc[1] + anchor.height + dp(8) else loc[1] - card.measuredHeight - dp(8)
    return try {
        p.showAtLocation(window.decorView, Gravity.NO_GRAVITY, x, y.coerceAtLeast(dp(6)))
        h.postDelayed({ if (p.isShowing) p.dismiss() }, 7000)
        p
    } catch (t: Throwable) {
        null
    }
}
