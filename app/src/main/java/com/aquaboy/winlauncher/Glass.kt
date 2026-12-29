package com.aquaboy.winlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.max

// ---------------------------------------------------------------------------
// Efek kaca: wallpaper diburamkan sekali (kecil), lalu digambar di belakang panel.
// Berjalan di semua versi Android (tanpa RenderEffect).
// ---------------------------------------------------------------------------

internal object Blur {
    /** Buram kotak 3 kali (hampir sama dengan Gaussian). Dipakai pada bitmap kecil. */
    fun box(bmp: Bitmap, radius: Int) {
        val w = bmp.width
        val h = bmp.height
        if (w < 2 || h < 2 || radius < 1) return
        val a = IntArray(w * h)
        val b = IntArray(w * h)
        bmp.getPixels(a, 0, w, 0, 0, w, h)
        repeat(3) {
            pass(a, b, w, h, radius, true)
            pass(b, a, w, h, radius, false)
        }
        bmp.setPixels(a, 0, w, 0, 0, w, h)
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val div = 2 * r + 1
        for (l in 0 until lines) {
            var sa = 0
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val k = i.coerceIn(0, len - 1)
                val p = src[if (horizontal) l * w + k else k * w + l]
                sa += p ushr 24
                sr += (p shr 16) and 255
                sg += (p shr 8) and 255
                sb += p and 255
            }
            for (i in 0 until len) {
                val idx = if (horizontal) l * w + i else i * w + l
                dst[idx] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = src[if (horizontal) l * w + (i + r + 1).coerceAtMost(len - 1) else (i + r + 1).coerceAtMost(len - 1) * w + l]
                val sub = src[if (horizontal) l * w + (i - r).coerceAtLeast(0) else (i - r).coerceAtLeast(0) * w + l]
                sa += (add ushr 24) - (sub ushr 24)
                sr += ((add shr 16) and 255) - ((sub shr 16) and 255)
                sg += ((add shr 8) and 255) - ((sub shr 8) and 255)
                sb += (add and 255) - (sub and 255)
            }
        }
    }
}

/** Menyimpan wallpaper buram seukuran layar (diperkecil) untuk latar kaca. */
internal class GlassSource {
    var bmp: Bitmap? = null
    var w = 0
    var h = 0

    fun rebuild(wallpaper: View?, rw: Int, rh: Int) {
        bmp = null
        if (wallpaper == null || wallpaper.visibility != View.VISIBLE || rw <= 0 || rh <= 0) return
        val s = 8
        val sw = max(2, rw / s)
        val sh = max(2, rh / s)
        try {
            val b = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.scale(sw.toFloat() / rw, sh.toFloat() / rh)
            wallpaper.draw(c)
            Blur.box(b, 5)
            bmp = b
            w = rw
            h = rh
        } catch (e: Throwable) {
            bmp = null
        }
    }
}

/** Latar kaca bersudut bulat: wallpaper buram + lapisan warna + garis tepi. */
internal class GlassDrawable(
    private val src: GlassSource,
    private val view: View,
    var radius: Float,
    private val tint: Int,
    private val stroke: Int,
    private val strokeW: Float,
    private val anchor: View? = null,
    private val gloss: Int = 0
) : Drawable() {
    private var glossShader: android.graphics.LinearGradient? = null
    private var glossH = -1f
    private val loc1 = IntArray(2)
    private val loc2 = IntArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val path = Path()
    private val sat = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.45f) })

    override fun draw(c: Canvas) {
        val r = RectF(bounds)
        path.reset()
        path.addRoundRect(r, radius, radius, Path.Direction.CW)
        val b = src.bmp
        c.save()
        c.clipPath(path)
        if (b != null && src.w > 0) {
            c.save()
            if (anchor != null) {
                // Posisi relatif terhadap root, juga untuk view yang bersarang (widget di desktop).
                view.getLocationInWindow(loc1)
                anchor.getLocationInWindow(loc2)
                c.translate(-(loc1[0] - loc2[0]).toFloat(), -(loc1[1] - loc2[1]).toFloat())
            } else {
                c.translate(-(view.left + view.translationX), -(view.top + view.translationY))
            }
            paint.colorFilter = sat
            c.drawBitmap(b, null, RectF(0f, 0f, src.w.toFloat(), src.h.toFloat()), paint)
            paint.colorFilter = null
            c.restore()
        }
        paint.style = Paint.Style.FILL
        paint.color = tint
        c.drawPath(path, paint)
        if (gloss != 0) {
            // kilau lembut di sisi atas, seperti permukaan kaca
            if (glossShader == null || glossH != r.height()) {
                glossH = r.height()
                glossShader = android.graphics.LinearGradient(
                    0f, r.top, 0f, r.top + r.height() * 0.65f, gloss, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP
                )
            }
            paint.shader = glossShader
            c.drawPath(path, paint)
            paint.shader = null
        }
        c.restore()
        if (strokeW > 0f && stroke != 0) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = strokeW
            paint.color = stroke
            r.inset(strokeW / 2f, strokeW / 2f)
            c.drawRoundRect(r, radius, radius, paint)
            paint.style = Paint.Style.FILL
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, radius)
    }
}

// ---------------------------------------------------------------------------
// Ikon bergaya macOS: kotak "squircle" dengan bayangan lembut.
// ---------------------------------------------------------------------------

internal fun squirclePath(r: RectF, n: Double = 5.0): Path {
    val p = Path()
    val cx = r.centerX()
    val cy = r.centerY()
    val a = r.width() / 2f
    val b = r.height() / 2f
    val steps = 96
    for (i in 0..steps) {
        val t = 2.0 * Math.PI * i / steps
        val c = Math.cos(t)
        val s = Math.sin(t)
        val x = cx + a * Math.signum(c) * Math.pow(Math.abs(c), 2.0 / n)
        val y = cy + b * Math.signum(s) * Math.pow(Math.abs(s), 2.0 / n)
        if (i == 0) p.moveTo(x.toFloat(), y.toFloat()) else p.lineTo(x.toFloat(), y.toFloat())
    }
    p.close()
    return p
}

internal fun macIcon(d: Drawable, size: Int): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    val inset = size * 0.06f
    val rect = RectF(inset, inset, size - inset, size - inset)
    val path = squirclePath(rect)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    // bayangan lembut
    p.color = 0xFFFFFFFF.toInt()
    p.setShadowLayer(size * 0.05f, 0f, size * 0.025f, 0x55000000)
    cv.drawPath(path, p)
    p.clearShadowLayer()
    cv.save()
    cv.clipPath(path)
    val adaptive = Build.VERSION.SDK_INT >= 26 && d is AdaptiveIconDrawable
    if (adaptive) {
        val ad = d as AdaptiveIconDrawable
        val ls = (rect.width() * 1.30f).toInt()
        val l = (rect.centerX() - ls / 2f).toInt()
        val t = (rect.centerY() - ls / 2f).toInt()
        ad.background?.let {
            it.setBounds(l, t, l + ls, t + ls)
            it.draw(cv)
        }
        ad.foreground?.let {
            it.setBounds(l, t, l + ls, t + ls)
            it.draw(cv)
        }
    } else {
        // ikon lama: taruh di atas alas terang agar seragam
        p.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, 0xFFFFFFFF.toInt(), 0xFFDCE3EE.toInt(), Shader.TileMode.CLAMP)
        cv.drawRect(rect, p)
        p.shader = null
        val pad = rect.width() * 0.16f
        d.setBounds((rect.left + pad).toInt(), (rect.top + pad).toInt(), (rect.right - pad).toInt(), (rect.bottom - pad).toInt())
        d.draw(cv)
    }
    cv.restore()
    // tepi tipis agar bentuknya terlihat di wallpaper gelap
    p.style = Paint.Style.STROKE
    p.strokeWidth = max(1f, size * 0.012f)
    p.color = 0x33FFFFFF
    cv.drawPath(path, p)
    return bmp
}

/** Ikon Launchpad buatan sendiri: alas perak dengan sembilan titik berwarna. */
internal fun launchpadBitmap(size: Int): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    val inset = size * 0.06f
    val rect = RectF(inset, inset, size - inset, size - inset)
    val path = squirclePath(rect)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = 0xFFFFFFFF.toInt()
    p.setShadowLayer(size * 0.05f, 0f, size * 0.025f, 0x55000000)
    cv.drawPath(path, p)
    p.clearShadowLayer()
    p.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, 0xFFE9EDF5.toInt(), 0xFF9AA4B8.toInt(), Shader.TileMode.CLAMP)
    cv.drawPath(path, p)
    p.shader = null
    val colors = intArrayOf(
        0xFFFF5F57.toInt(), 0xFFFFBD2E.toInt(), 0xFF28C840.toInt(),
        0xFF0A84FF.toInt(), 0xFFBF5AF2.toInt(), 0xFFFF375F.toInt(),
        0xFF64D2FF.toInt(), 0xFFFF9F0A.toInt(), 0xFF30D158.toInt()
    )
    val cell = rect.width() / 4f
    val dot = cell * 0.62f
    for (i in 0 until 9) {
        val cx = rect.left + cell * (1 + i % 3)
        val cy = rect.top + cell * (1 + i / 3)
        p.color = colors[i]
        cv.drawRoundRect(RectF(cx - dot / 2, cy - dot / 2, cx + dot / 2, cy + dot / 2), dot * 0.28f, dot * 0.28f, p)
    }
    return bmp
}

/** Ikon Pusat Kontrol di menu bar: dua pil dengan bulatan. */
internal class ControlGlyph(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val pillH = h * 0.30f
        p.color = Th.p.text
        p.style = Paint.Style.STROKE
        p.strokeWidth = h * 0.07f
        val r1 = RectF(w * 0.12f, h * 0.18f, w * 0.88f, h * 0.18f + pillH)
        val r2 = RectF(w * 0.12f, h * 0.52f, w * 0.88f, h * 0.52f + pillH)
        c.drawRoundRect(r1, pillH / 2, pillH / 2, p)
        c.drawRoundRect(r2, pillH / 2, pillH / 2, p)
        p.style = Paint.Style.FILL
        c.drawCircle(r1.right - pillH / 2, r1.centerY(), pillH * 0.28f, p)
        c.drawCircle(r2.left + pillH / 2, r2.centerY(), pillH * 0.28f, p)
    }
}

/** Baris ikon Dock: ikon yang dekat jari membesar. */
internal class DockLayout(ctx: Context) : LinearLayout(ctx) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> magnify(ev.x)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> reset()
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun magnify(x: Float) {
        val reach = resources.displayMetrics.density * 96f
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val cx = c.left + c.width / 2f
            val s = 1f + 0.45f * max(0f, 1f - abs(cx - x) / reach)
            c.pivotX = c.width / 2f
            c.pivotY = c.height.toFloat()
            c.scaleX = s
            c.scaleY = s
        }
    }

    private fun reset() {
        for (i in 0 until childCount) {
            getChildAt(i).animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }
    }
}

/** Ikon dengan bentuk pilihan: 1 bulat, 2 squircle, 3 kotak membulat. bg: 0 otomatis, 1 putih, 2 gelap, 3 aksen. */
internal fun shapedIcon(d: Drawable, size: Int, shape: Int, bg: Int, accent: Int): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    val inset = size * 0.04f
    val rect = RectF(inset, inset, size - inset, size - inset)
    val path = when (shape) {
        1 -> Path().apply { addOval(rect, Path.Direction.CW) }
        3 -> Path().apply { addRoundRect(rect, size * 0.2f, size * 0.2f, Path.Direction.CW) }
        else -> squirclePath(rect)
    }
    val bgColor = when (bg) {
        1 -> 0xFFFFFFFF.toInt()
        2 -> 0xFF1E2430.toInt()
        3 -> accent
        else -> 0
    }
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    cv.save()
    cv.clipPath(path)
    val adaptive = Build.VERSION.SDK_INT >= 26 && d is AdaptiveIconDrawable
    if (adaptive) {
        val ad = d as AdaptiveIconDrawable
        val ls = (rect.width() * 1.30f).toInt()
        val l = (rect.centerX() - ls / 2f).toInt()
        val t = (rect.centerY() - ls / 2f).toInt()
        if (bgColor != 0) {
            p.color = bgColor
            cv.drawRect(rect, p)
        } else {
            ad.background?.let {
                it.setBounds(l, t, l + ls, t + ls)
                it.draw(cv)
            }
        }
        ad.foreground?.let {
            it.setBounds(l, t, l + ls, t + ls)
            it.draw(cv)
        }
    } else {
        if (bgColor != 0) {
            p.color = bgColor
            cv.drawRect(rect, p)
        } else {
            p.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, 0xFFFFFFFF.toInt(), 0xFFDCE3EE.toInt(), Shader.TileMode.CLAMP)
            cv.drawRect(rect, p)
            p.shader = null
        }
        val pad = rect.width() * 0.16f
        d.setBounds((rect.left + pad).toInt(), (rect.top + pad).toInt(), (rect.right - pad).toInt(), (rect.bottom - pad).toInt())
        d.draw(cv)
    }
    cv.restore()
    return bmp
}
