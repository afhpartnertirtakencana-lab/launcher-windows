package com.aquaboy.winlauncher

import android.content.Context
import android.widget.PopupMenu
import android.widget.Toast
import java.util.Locale

/**
 * Pilihan bahasa. Teks di dalam kode berbahasa Indonesia; bahasa lain diterjemahkan lewat
 * kamus di assets/lang_<kode>.txt (satu baris: teks Indonesia, TAB, terjemahan).
 * Teks yang tidak ada di kamus tetap tampil dalam bahasa Indonesia.
 */
internal object L {
    @Volatile var code = "id"
    @Volatile private var table: HashMap<String, String> = HashMap()

    val CODES = listOf("auto", "id", "en")

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences(Th.PREFS, Context.MODE_PRIVATE)
        val pick = CODES.getOrElse(sp.getInt("lang", 0)) { "auto" }
        val resolved = if (pick == "auto") {
            if (Locale.getDefault().language == "id") "id" else "en"
        } else pick
        if (resolved == code && (resolved == "id" || table.isNotEmpty())) return
        code = resolved
        table = HashMap()
        if (resolved != "id") {
            try {
                ctx.applicationContext.assets.open("lang_$resolved.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (ln in lines) {
                        val i = ln.indexOf('\t')
                        if (i <= 0) continue
                        table[ln.substring(0, i).replace("\\n", "\n")] = ln.substring(i + 1).replace("\\n", "\n")
                    }
                }
            } catch (e: Exception) {
            }
        }
    }

    /** Terapkan juga ke format tanggal (nama hari/bulan). */
    fun applyLocale() {
        try {
            Locale.setDefault(if (code == "en") Locale.ENGLISH else Locale("id", "ID"))
        } catch (e: Exception) {
        }
    }

    fun tr(s: String): String = if (table.isEmpty()) s else (table[s] ?: s)

    fun toast(ctx: Context, text: CharSequence, duration: Int): Toast =
        Toast.makeText(ctx, tr(text.toString()), duration)
}

internal fun PopupMenu.tshow() {
    val m = menu
    for (i in 0 until m.size()) {
        val it = m.getItem(i)
        it.title = L.tr(it.title.toString())
    }
    show()
}
