package com.aquaboy.winlauncher

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.net.Uri
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import kotlin.math.abs

/**
 * Dukungan paket ikon standar (ADW / Nova / Apex): aplikasi paket ikon membawa appfilter.xml
 * yang memetakan komponen aplikasi ke gambar ikon.
 */
internal object IconPacks {
    class Pack(val pkg: String, val label: String)

    class Loaded(
        val pkg: String,
        val res: Resources,
        val map: HashMap<String, String>,
        val byPkg: HashMap<String, String>,
        val back: List<String>,
        val upon: String?,
        val mask: String?,
        val scale: Float
    )

    private val ACTIONS = arrayOf(
        "org.adw.launcher.THEMES",
        "com.novalauncher.THEME",
        "com.anddoes.launcher.THEME",
        "com.gau.go.launcherex.theme",
        "com.dlto.atom.launcher.THEME"
    )

    fun installed(ctx: Context): List<Pack> {
        val pm = ctx.packageManager
        val out = LinkedHashMap<String, Pack>()
        for (a in ACTIONS) {
            try {
                for (ri in pm.queryIntentActivities(Intent(a), 0)) {
                    val p = ri.activityInfo.packageName
                    if (!out.containsKey(p)) out[p] = Pack(p, ri.loadLabel(pm).toString())
                }
            } catch (e: Exception) {
            }
        }
        return out.values.sortedBy { it.label.lowercase() }
    }

    fun load(ctx: Context, pkg: String): Loaded? {
        try {
            val res = ctx.packageManager.getResourcesForApplication(pkg)
            val parser: XmlPullParser
            val id = res.getIdentifier("appfilter", "xml", pkg)
            if (id != 0) {
                parser = res.getXml(id)
            } else {
                val pc = ctx.createPackageContext(pkg, 0)
                val p = XmlPullParserFactory.newInstance().newPullParser()
                p.setInput(pc.assets.open("appfilter.xml"), null)
                parser = p
            }
            val map = HashMap<String, String>()
            val byPkg = HashMap<String, String>()
            val back = ArrayList<String>()
            var upon: String? = null
            var mask: String? = null
            var scale = 1f
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "item" -> {
                            val comp = parser.getAttributeValue(null, "component")
                            val dr = parser.getAttributeValue(null, "drawable")
                            if (comp != null && dr != null && comp.startsWith("ComponentInfo{")) {
                                val c = comp.removePrefix("ComponentInfo{").removeSuffix("}")
                                map[c] = dr
                                byPkg.putIfAbsent(c.substringBefore('/'), dr)
                            }
                        }
                        "iconback" -> {
                            for (i in 0 until parser.attributeCount) {
                                if (parser.getAttributeName(i).startsWith("img")) back.add(parser.getAttributeValue(i))
                            }
                        }
                        "iconupon" -> upon = parser.getAttributeValue(null, "img1")
                        "iconmask" -> mask = parser.getAttributeValue(null, "img1")
                        "scale" -> scale = parser.getAttributeValue(null, "factor")?.toFloatOrNull() ?: 1f
                    }
                }
                ev = parser.next()
            }
            return Loaded(pkg, res, map, byPkg, back, upon, mask, scale.coerceIn(0.3f, 1.2f))
        } catch (e: Throwable) {
            return null
        }
    }

    private fun drawableByName(l: Loaded, name: String?): Drawable? {
        if (name == null) return null
        val id = l.res.getIdentifier(name, "drawable", l.pkg)
        if (id == 0) return null
        return try {
            l.res.getDrawable(id, null)
        } catch (e: Throwable) {
            null
        }
    }

    /** Ikon tema untuk aplikasi ini, atau null bila paket tidak punya. */
    fun drawableFor(l: Loaded, cn: ComponentName): Drawable? =
        drawableByName(l, l.map[cn.flattenToString()] ?: l.byPkg[cn.packageName])

    /** Ikon yang tidak punya tema: letakkan di alas, kecilkan, dan beri topeng seperti paketnya. */
    fun drawFallback(l: Loaded, d: Drawable, cv: Canvas, size: Int, key: String) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val full = Rect(0, 0, size, size)
        if (l.back.isNotEmpty()) {
            val b = drawableByName(l, l.back[abs(key.hashCode()) % l.back.size])
            if (b != null) {
                b.setBounds(0, 0, size, size)
                b.draw(cv)
            }
        }
        val layer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val lc = Canvas(layer)
        val inset = (size * (1f - l.scale) / 2f).toInt()
        d.setBounds(inset, inset, size - inset, size - inset)
        d.draw(lc)
        val m = drawableByName(l, l.mask)
        if (m != null) {
            val mb = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            m.setBounds(0, 0, size, size)
            m.draw(Canvas(mb))
            val px = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
            lc.drawBitmap(mb, null, full, px)
        }
        cv.drawBitmap(layer, 0f, 0f, p)
        val u = drawableByName(l, l.upon)
        if (u != null) {
            u.setBounds(0, 0, size, size)
            u.draw(cv)
        }
    }
}

/** Dialog pilih paket ikon. */
internal fun Activity.showIconPackDialog(current: String, onPick: (String) -> Unit) {
    val packs = IconPacks.installed(this)
    val body = ll(true)
    var dlg: android.app.Dialog? = null
    fun row(label: String, sub: String?, pkg: String, icon: Drawable?) {
        val on = pkg == current
        val r = ll(false, Gravity.CENTER_VERTICAL).apply {
            setPadding(dp(4), dp(8), dp(4), dp(8))
            background = ripple(dpf(10f))
            setOnClickListener {
                dlg?.dismiss()
                onPick(pkg)
            }
        }
        r.addView(ImageView(this).apply { if (icon != null) setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val col = ll(true)
        col.addView(tv(label, 14f, if (on) Th.accent else Th.p.text, on))
        if (sub != null) col.addView(tv(sub, 12f, Th.p.dim))
        r.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(12) })
        if (on) r.addView(icon(GlyphView.Kind.CHECK, Th.accent), LinearLayout.LayoutParams(dp(20), dp(20)))
        body.addView(r)
    }
    row("Bawaan sistem", "Ikon asli tiap aplikasi", "", null)
    for (p in packs) {
        val ic = try { packageManager.getApplicationIcon(p.pkg) } catch (e: Exception) { null }
        row(p.label, p.pkg, p.pkg, ic)
    }
    if (packs.isEmpty()) {
        body.addView(
            tv("Belum ada paket ikon terpasang. Pasang paket ikon (mis. dari Play Store: \"icon pack\", atau Icon Pack Studio bila pakainya mendukung launcher lain), lalu buka lagi daftar ini.", 12.5f, Th.p.dim),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
        )
        body.addView(textButton("Cari di Play Store", true) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=icon%20pack&c=apps")))
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=icon%20pack&c=apps")))
                } catch (e2: Exception) {
                }
            }
        })
    }
    dlg = showDialog("Paket ikon", body, null, "Tutup")
}
