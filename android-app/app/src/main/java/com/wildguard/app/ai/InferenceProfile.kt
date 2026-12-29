package com.wildguard.app.ai

import android.content.Context

data class InferenceProfile(
    val threads: Int = 4,
    val nnapi: Boolean = false,
    val cautiousLabels: Boolean = false
) {
    companion object {

        private const val PREFS = "wildguard_inference"

        fun load(context: Context): InferenceProfile {

            val prefs = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

            val threads = prefs.getInt("threads", 4)

            return InferenceProfile(
                threads = threads.takeIf {
                    it in listOf(1, 2, 3, 4)
                } ?: 4,
                nnapi = prefs.getBoolean("nnapi", false),
                cautiousLabels = prefs.getBoolean(
                    "cautious_labels", false
                )
            )
        }

        fun save(context: Context, profile: InferenceProfile) {

            require(profile.threads in 1..4)

            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt("threads", profile.threads)
                .putBoolean("nnapi", profile.nnapi)
                .putBoolean(
                    "cautious_labels",
                    profile.cautiousLabels
                )
                .apply()
        }
    }
}
