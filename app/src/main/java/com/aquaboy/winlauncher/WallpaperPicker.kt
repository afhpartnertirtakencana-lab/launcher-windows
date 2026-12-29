package com.aquaboy.winlauncher

import android.app.Activity
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** Pilihan wallpaper bawaan dengan pratinjau gambar. Setelah memilih, tampilan dibangun ulang. */
internal fun Activity.showWallpaperDialog(current: Int, onPick: (Int) -> Unit) {
    var dlg: android.app.Dialog? = null
    val names = WallpaperView.NAMES
    val tw = dp(120)
    val th = dp(170)
    val body = ll(true)
    var i = 0
    while (i < names.size) {
        val row = ll(false, Gravity.CENTER_HORIZONTAL)
        for (j in i until minOf(i + 2, names.size)) {
            val idx = j
            val on = idx == current
            val cell = ll(true, Gravity.CENTER_HORIZONTAL).apply {
                setPadding(dp(6), dp(6), dp(6), dp(6))
                background = ripple(dpf(14f))
                setOnClickListener {
                    dlg?.dismiss()
                    onPick(idx)
                }
            }
            val frame = FrameLayout(this).apply {
                background = rounded(0, dpf(14f), if (on) Th.accent else Th.p.stroke, if (on) dp(3) else dp(1))
                setPadding(dp(3), dp(3), dp(3), dp(3))
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: android.view.View, o: android.graphics.Outline) {
                        o.setRoundRect(0, 0, v.width, v.height, dpf(11f))
                    }
                }
                try {
                    setImageBitmap(WallpaperView.preview(this@showWallpaperDialog, idx, tw, th))
                } catch (e: Throwable) {
                }
            }
            frame.addView(iv, FrameLayout.LayoutParams(tw, th))
            cell.addView(frame)
            cell.addView(
                tv(names[idx], 12.5f, if (on) Th.accent else Th.p.text, on).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) }
            )
            row.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        if (minOf(i + 2, names.size) - i == 1) {
            row.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f))
        }
        body.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        i += 2
    }
    dlg = showDialog("Wallpaper bawaan", body, null, "Tutup")
}
