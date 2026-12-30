package app.zappwerk.core

/** Popular apps for TVs that do not report what is installed. */
object AppCatalog {
    val samsung = listOf(
        TvApp("Netflix", listOf("3201907018807", "11101200001")),
        TvApp("YouTube", listOf("111299001912")),
        TvApp("Prime Video", listOf("3201910019365", "3201512006785")),
        TvApp("Disney+", listOf("3201901017640")),
        TvApp("Spotify", listOf("3201606009684")),
        TvApp("Apple TV", listOf("3201807016597")),
    )
    val lg = listOf(
        TvApp("Netflix", listOf("netflix")),
        TvApp("YouTube", listOf("youtube.leanback.v4")),
        TvApp("Prime Video", listOf("amazon")),
        TvApp("Disney+", listOf("com.disney.disneyplus-prod")),
        TvApp("Spotify", listOf("spotify-beta")),
        TvApp("Apple TV", listOf("com.apple.appletv")),
    )
    val androidTv = listOf(
        TvApp("Netflix", listOf("https://www.netflix.com/title")),
        TvApp("YouTube", listOf("https://www.youtube.com")),
        TvApp("Prime Video", listOf("https://app.primevideo.com")),
        TvApp("Disney+", listOf("https://www.disneyplus.com")),
        TvApp("Spotify", listOf("spotify://")),
        TvApp("Apple TV", listOf("https://tv.apple.com")),
    )
    val roku = listOf(
        TvApp("Netflix", listOf("12")),
        TvApp("YouTube", listOf("837")),
        TvApp("Prime Video", listOf("13")),
        TvApp("Disney+", listOf("291097")),
        TvApp("Spotify", listOf("22297")),
        TvApp("Apple TV", listOf("551012")),
    )
    val fireTv = listOf(
        TvApp("Netflix", listOf("com.netflix.ninja")),
        TvApp("YouTube", listOf("com.amazon.firetv.youtube")),
        TvApp("Prime Video", listOf("com.amazon.cloud9")),
        TvApp("Disney+", listOf("com.disney.disneyplus")),
        TvApp("Spotify", listOf("com.spotify.tv.android")),
        TvApp("Apple TV", listOf("com.apple.atve.amazon.appletv")),
    )

    /** Puts the apps from [known] first, in that order, followed by the rest by name. */
    internal fun sortKnownFirst(installed: List<TvApp>, known: List<TvApp>): List<TvApp> {
        val order = known.withIndex().associate { (i, app) -> app.ids.first() to i }
        return installed.distinctBy { it.ids.first() }
            .sortedWith(compareBy({ order[it.ids.first()] ?: Int.MAX_VALUE }, { it.name.lowercase() }))
    }
}
