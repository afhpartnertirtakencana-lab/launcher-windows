package com.aquaboy.winlauncher

import android.app.Activity
import android.app.ActivityManager
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.Settings
import android.text.format.Formatter
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

// ---------------------------------------------------------------------------
// Task Manager: ringkasan sumber daya, dan daftar aplikasi yang baru dipakai.
// Android tidak mengizinkan membaca RAM per aplikasi lain, jadi yang ditampilkan
// adalah RAM sistem, penyimpanan, baterai, dan aksi tutup/info per aplikasi.
// ---------------------------------------------------------------------------

internal class TmApp(val label: String, val pkg: String, val icon: Drawable?)

private fun Context.meter(label: String, detail: String, fraction: Float, color: Int): View {
    val col = ll(true)
    val head = ll(false, Gravity.CENTER_VERTICAL)
    head.addView(tv(label, 13f, Th.p.text, true), LinearLayout.LayoutParams(0, WRAP, 1f))
    head.addView(tv(detail, 12f, Th.p.dim))
    col.addView(head)
    val track = android.widget.FrameLayout(this).apply { background = rounded(Th.blend(Th.p.faint, Th.p.bg, 0.6f), dpf(4f)) }
    val f = fraction.coerceIn(0f, 1f)
    val fill = View(this).apply { background = rounded(color, dpf(4f)) }
    track.addView(fill, android.widget.FrameLayout.LayoutParams(0, MATCH))
    track.post {
        fill.layoutParams = android.widget.FrameLayout.LayoutParams(max(dp(4), (track.width * f).toInt()), MATCH)
    }
    col.addView(track, LinearLayout.LayoutParams(MATCH, dp(8)).apply { topMargin = dp(4) })
    return col
}

internal fun Activity.showTaskManager(apps: () -> List<TmApp>, onClosed: (String) -> Unit) {
    val body = ll(true)
    var dlg: Dialog? = null

    fun build() {
        body.removeAllViews()
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val used = mi.totalMem - mi.availMem
        body.addView(
            meter("RAM", "${Formatter.formatFileSize(this, used)} dari ${Formatter.formatFileSize(this, mi.totalMem)}",
                used.toFloat() / max(1L, mi.totalMem), if (mi.lowMemory) Th.danger else Th.accent)
        )
        try {
            val st = StatFs(Environment.getDataDirectory().path)
            val total = st.totalBytes
            val usedS = total - st.availableBytes
            body.addView(
                meter("Penyimpanan", "${Formatter.formatFileSize(this, usedS)} dari ${Formatter.formatFileSize(this, total)}",
                    usedS.toFloat() / max(1L, total), Th.accent),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
            )
        } catch (e: Exception) {
        }
        val bi = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (bi != null) {
            val lvl = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val temp = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
            if (lvl >= 0) {
                body.addView(
                    meter("Baterai", "$lvl%  •  ${"%.1f".format(temp)}°C", lvl.toFloat() / max(1, scale),
                        if (lvl < 20) Th.danger else Th.good),
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) }
                )
            }
        }
        val clean = textButton("Bersihkan RAM", true) {
            Toast.makeText(this, "Membersihkan…", Toast.LENGTH_SHORT).show()
            thread {
                val r = Cleaner.clean(this)
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        this,
                        "${r.apps} aplikasi dihentikan, RAM kosong +${Formatter.formatFileSize(this, r.ramFreed)}",
                        Toast.LENGTH_LONG
                    ).show()
                    build()
                }
            }
        }
        body.addView(clean, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })

        body.addView(tv("Aplikasi yang baru dipakai", 13f, Th.accent, true), LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(12) })
        val list = apps()
        if (list.isEmpty()) {
            body.addView(tv("Belum ada.", 12f, Th.p.dim), LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) })
        }
        for (a in list) {
            val row = ll(false, Gravity.CENTER_VERTICAL).apply { setPadding(0, dp(6), 0, dp(6)) }
            row.addView(ImageView(this).apply { setImageDrawable(a.icon) }, LinearLayout.LayoutParams(dp(32), dp(32)))
            row.addView(
                tv(a.label, 14f).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(10) }
            )
            row.addView(textButton("Info", false) {
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.pkg, null)))
                } catch (e: Exception) {
                }
            })
            row.addView(textButton("Tutup", true) {
                try {
                    (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(a.pkg)
                } catch (e: Exception) {
                }
                onClosed(a.pkg)
                build()
            })
            body.addView(row)
        }
    }
    build()
    dlg = showDialog("Task Manager", body, "Selesai", null) { dlg?.dismiss() }
}

// ---------------------------------------------------------------------------
// Peta penyimpanan ala WizTree: treemap ukuran folder dan berkas.
// ---------------------------------------------------------------------------

internal class SNode(val file: File?, val name: String, val size: Long)

internal class TreemapView(ctx: Context, private val onTap: (SNode) -> Unit) : View(ctx) {
    private class Cell(val node: SNode, val r: RectF, val color: Int)

    private var cells = ArrayList<Cell>()
    private var nodes: List<SNode> = emptyList()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = ctx.dpf(11f)
        setShadowLayer(3f, 0f, 1f, 0x99000000.toInt())
    }
    private val palette = intArrayOf(
        0xFF2F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFF0EA5A4.toInt(), 0xFFE5484D.toInt(),
        0xFFF59E0B.toInt(), 0xFF22A559.toInt(), 0xFFD946A8.toInt(), 0xFF5B6B8A.toInt()
    )

    fun setNodes(list: List<SNode>) {
        nodes = list
        relayout()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        relayout()
    }

    private fun relayout() {
        cells = ArrayList()
        if (width <= 0 || height <= 0 || nodes.isEmpty()) return
        place(nodes.filter { it.size > 0 }, RectF(0f, 0f, width.toFloat(), height.toFloat()), 0)
    }

    private fun place(list: List<SNode>, r: RectF, depth: Int) {
        if (list.isEmpty() || r.width() < 2f || r.height() < 2f) return
        if (list.size == 1) {
            val n = list[0]
            cells.add(Cell(n, r, palette[cells.size % palette.size]))
            return
        }
        val total = list.sumOf { it.size }.toDouble()
        var acc = 0.0
        var cut = 1
        for (i in list.indices) {
            acc += list[i].size
            if (acc >= total / 2.0) {
                cut = min(max(1, i + 1), list.size - 1)
                break
            }
        }
        val a = list.subList(0, cut)
        val b = list.subList(cut, list.size)
        val fa = (a.sumOf { it.size } / total).toFloat()
        if (r.width() >= r.height()) {
            val x = r.left + r.width() * fa
            place(a, RectF(r.left, r.top, x, r.bottom), depth + 1)
            place(b, RectF(x, r.top, r.right, r.bottom), depth + 1)
        } else {
            val y = r.top + r.height() * fa
            place(a, RectF(r.left, r.top, r.right, y), depth + 1)
            place(b, RectF(r.left, y, r.right, r.bottom), depth + 1)
        }
    }

    override fun onDraw(c: Canvas) {
        for (cell in cells) {
            val r = RectF(cell.r)
            r.inset(1.5f, 1.5f)
            paint.color = cell.color
            c.drawRoundRect(r, 6f, 6f, paint)
            if (r.width() > context.dpf(54f) && r.height() > context.dpf(30f)) {
                val max = (r.width() - context.dpf(10f))
                val label = android.text.TextUtils.ellipsize(cell.node.name, android.text.TextPaint(text), max, android.text.TextUtils.TruncateAt.END).toString()
                c.drawText(label, r.left + context.dpf(6f), r.top + context.dpf(16f), text)
                c.drawText(Formatter.formatShortFileSize(context, cell.node.size), r.left + context.dpf(6f), r.top + context.dpf(30f), text)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val hit = cells.firstOrNull { it.r.contains(e.x, e.y) }
            if (hit != null) onTap(hit.node)
        }
        return e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_UP
    }
}

private fun dirSize(f: File, budget: LongArray): Long {
    if (budget[0] <= 0L) return 0L
    if (f.isFile) return f.length()
    var s = 0L
    val kids = try { f.listFiles() } catch (e: Exception) { null } ?: return 0L
    for (k in kids) {
        budget[0]--
        if (budget[0] <= 0L) break
        try {
            if (java.nio.file.Files.isSymbolicLink(k.toPath())) continue
        } catch (e: Throwable) {
        }
        s += if (k.isDirectory) dirSize(k, budget) else k.length()
    }
    return s
}

internal fun Activity.showStorageMap(start: File = Environment.getExternalStorageDirectory()) {
    val rootDir = start
    var cur = start
    var gen = 0
    val body = ll(true)
    val pathTv = tv("", 12f, Th.p.dim)
    val up = textButton("↑ Naik", false) {}
    val map = TreemapView(this) { n ->
        val f = n.file
        if (f != null && f.isDirectory) {
            cur = f
            scanNow(body, pathTv, up, cur, rootDir, ++gen) { cur = it }
        }
    }
    val head = ll(false, Gravity.CENTER_VERTICAL)
    head.addView(pathTv.apply { maxLines = 2 }, LinearLayout.LayoutParams(0, WRAP, 1f))
    head.addView(up)
    val listBox = ll(true)
    val status = tv("Memindai…", 12f, Th.p.dim)
    body.addView(head)
    body.addView(status, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) })
    body.addView(map, LinearLayout.LayoutParams(MATCH, dp(240)).apply { topMargin = dp(6) })
    body.addView(listBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
    body.tag = arrayOf(status, map, listBox)
    showDialog("Peta penyimpanan", body, "Selesai", null) {}
    scanNow(body, pathTv, up, cur, rootDir, ++gen) { cur = it }
}

@Suppress("UNCHECKED_CAST")
private fun Activity.scanNow(
    body: LinearLayout,
    pathTv: TextView,
    up: TextView,
    dir: File,
    rootDir: File,
    gen: Int,
    setCur: (File) -> Unit
) {
    val parts = body.tag as Array<View>
    val status = parts[0] as android.widget.TextView
    val map = parts[1] as TreemapView
    val listBox = parts[2] as LinearLayout
    pathTv.text = dir.absolutePath
    status.text = "Memindai…"
    status.visibility = View.VISIBLE
    map.setNodes(emptyList())
    listBox.removeAllViews()
    up.alpha = if (dir.absolutePath == rootDir.absolutePath) 0.4f else 1f
    up.setOnClickListener {
        if (dir.absolutePath != rootDir.absolutePath) {
            val p = dir.parentFile ?: return@setOnClickListener
            setCur(p)
            scanNow(body, pathTv, up, p, rootDir, gen + 1, setCur)
        }
    }
    val me = gen
    thread {
        val kids = try { dir.listFiles() } catch (e: Exception) { null }
        val out = ArrayList<SNode>()
        if (kids != null) {
            for (k in kids) {
                val budget = longArrayOf(400000L)
                out.add(SNode(k, k.name + if (k.isDirectory) "/" else "", dirSize(k, budget)))
            }
            out.sortByDescending { it.size }
        }
        Handler(Looper.getMainLooper()).post {
            if (isFinishing) return@post
            if (kids == null) {
                status.text = "Tidak bisa membaca folder ini (izin akses berkas belum diberikan?)"
                return@post
            }
            val total = out.sumOf { it.size }
            status.text = "${out.size} item  •  ${Formatter.formatFileSize(this, total)}  (ketuk kotak folder untuk masuk)"
            val top = out.take(36)
            val rest = out.drop(36).sumOf { it.size }
            map.setNodes(if (rest > 0) top + SNode(null, "lainnya", rest) else top)
            for (n in out.take(15)) {
                val row = ll(false, Gravity.CENTER_VERTICAL).apply {
                    setPadding(0, dp(7), 0, dp(7))
                    background = ripple(dpf(6f))
                }
                row.addView(
                    tv(n.name, 13f).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f)
                )
                val pct = if (total > 0) (n.size * 100 / total).toInt() else 0
                row.addView(tv("${Formatter.formatShortFileSize(this, n.size)}  $pct%", 12f, Th.p.dim))
                row.setOnClickListener {
                    val f = n.file ?: return@setOnClickListener
                    if (f.isDirectory) {
                        setCur(f)
                        scanNow(body, pathTv, up, f, rootDir, me + 1, setCur)
                    }
                }
                row.setOnLongClickListener {
                    val f = n.file ?: return@setOnLongClickListener true
                    showDialog("Hapus ${n.name}?", tv("Akan dihapus permanen: ${f.absolutePath}", 13f, Th.p.dim), "Hapus", "Batal") {
                        thread {
                            try { f.deleteRecursively() } catch (e: Exception) { }
                            Handler(Looper.getMainLooper()).post {
                                scanNow(body, pathTv, up, dir, rootDir, me + 1, setCur)
                            }
                        }
                    }
                    true
                }
                listBox.addView(row)
            }
        }
    }
}
