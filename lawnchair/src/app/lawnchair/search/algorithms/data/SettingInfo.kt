package app.lawnchair.search.algorithms.data

import android.content.Intent

data class SettingInfo(
    val id: String,
    val name: String,
    val action: String,
    val requiresUri: Boolean = false,
    // Fold: a readable title ("Wi-Fi", "Spotify app info") and a ready-made intent, used by the
    // Pixel-style settings index. Null keeps the original behaviour (title derived from [name]).
    val title: String? = null,
    val intent: Intent? = null,
)
