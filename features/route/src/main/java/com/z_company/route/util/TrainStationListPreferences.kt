package com.z_company.route.util

import android.content.Context

/** Local choice for each station in a train, keyed by its stable station ID. */
internal class TrainStationListPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "train_station_list_opt_outs",
        Context.MODE_PRIVATE,
    )

    fun shouldSaveName(stationId: String): Boolean = !preferences.getBoolean(stationId, false)

    fun setSaveName(stationId: String, saveName: Boolean) {
        if (saveName == shouldSaveName(stationId)) return
        val editor = preferences.edit()
        if (saveName) editor.remove(stationId) else editor.putBoolean(stationId, true)
        editor.apply()
    }
}
