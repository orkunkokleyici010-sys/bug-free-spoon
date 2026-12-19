package com.goalanthem

import android.content.Context

/** Small persisted settings; the scoreboard crop is tunable from the main screen. */
object Settings {
    private const val PREFS = "goalanthem"
    private const val KEY_W = "crop_width_pct"
    private const val KEY_H = "crop_height_pct"

    /** True while MainActivity is on screen; analysis is skipped then (we would only see ourselves). */
    @Volatile var appInForeground = false

    fun cropWidthPct(context: Context): Int =
        prefs(context).getInt(KEY_W, 38)

    fun cropHeightPct(context: Context): Int =
        prefs(context).getInt(KEY_H, 20)

    fun setCrop(context: Context, widthPct: Int, heightPct: Int) {
        prefs(context).edit()
            .putInt(KEY_W, widthPct.coerceIn(15, 70))
            .putInt(KEY_H, heightPct.coerceIn(8, 40))
            .apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
