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

/** the colours, Google style: white and grey in light mode, charcoal in dark mode */
class Pal(ctx: Context) {
    val dark: Boolean = AppTheme.dark(ctx)
    private fun c(s: String) = Color.parseColor(s)
    val bar: Int = c(if (dark) "#202124" else "#FFFFFF")      // top bars, status bar
    val page: Int = c(if (dark) "#121316" else "#F1F3F8")     // behind cards
    val card: Int = c(if (dark) "#292A2D" else "#FFFFFF")     // cards and sheets
    val card2: Int = c(if (dark) "#303134" else "#F1F3F4")    // strips and find bar
    val tx: Int = c(if (dark) "#E8EAED" else "#202124")
    val sub: Int = c(if (dark) "#9AA0A6" else "#5F6368")
    val div: Int = c(if (dark) "#3C4043" else "#E0E0E0")
    val track: Int = c(if (dark) "#3C4043" else "#DADCE0")    // progress track, grey buttons
    val acc: Int = c("#1A73E8")
    val accTx: Int = c(if (dark) "#8AB4F8" else "#1A73E8")    // blue text links
    val ok: Int = c(if (dark) "#34A853" else "#188038")
    val bad: Int = c(if (dark) "#F28B82" else "#D93025")
}
