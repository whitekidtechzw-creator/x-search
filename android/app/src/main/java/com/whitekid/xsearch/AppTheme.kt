package com.whitekid.xsearch

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import androidx.appcompat.app.AppCompatDelegate

/** One place for the light / dark choice. Settings > Theme on the site sends "light", "dark" or "" (follow the phone). */
object AppTheme {
    private const val FILE = "xsearch_theme"
    private const val KEY = "mode"

    fun get(ctx: Context): String = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "") ?: ""

    fun set(ctx: Context, v: String) {
        val m = if (v == "light" || v == "dark") v else ""
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, m).apply()
        apply(ctx)
    }

    /** makes dialogs, menus and system widgets follow the same choice */
    fun apply(ctx: Context) {
        AppCompatDelegate.setDefaultNightMode(
            when (get(ctx)) {
                "dark" -> AppCompatDelegate.MODE_NIGHT_YES
                "light" -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }

    fun dark(ctx: Context): Boolean = when (get(ctx)) {
        "dark" -> true
        "light" -> false
        else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
}

/** the app colours (Aurora): soft lavender in light mode, deep midnight in dark mode */
class Pal(ctx: Context) {
    val dark: Boolean = AppTheme.dark(ctx)
    private fun c(s: String) = Color.parseColor(s)
    val bar: Int = c(if (dark) "#0E0F1C" else "#FFFFFF")      // top bars, status bar
    val page: Int = c(if (dark) "#07080F" else "#F1F0FB")     // behind cards
    val card: Int = c(if (dark) "#12131F" else "#FFFFFF")     // cards and sheets
    val card2: Int = c(if (dark) "#171929" else "#EBE9F8")    // strips and find bar
    val tx: Int = c(if (dark) "#ECEBFF" else "#15142B")
    val sub: Int = c(if (dark) "#9D9CC0" else "#6A6987")
    val div: Int = c(if (dark) "#262843" else "#E2E0F2")
    val track: Int = c(if (dark) "#262843" else "#D9D6EE")    // progress track, grey buttons
    val acc: Int = c("#6246EA")
    val accTx: Int = c(if (dark) "#A99BFF" else "#4F35D8")    // blue text links
    val ok: Int = c(if (dark) "#34A853" else "#188038")
    val bad: Int = c(if (dark) "#F28B82" else "#D93025")
}
