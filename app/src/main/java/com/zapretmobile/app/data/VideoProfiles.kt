package com.zapretmobile.app.data

/** A separate first-match rule. The repeated host and port keep retries local to video. */
data class VideoProfile(val id: String, val title: String, val args: String)

object VideoProfiles {
    private const val scope = "-Kt -V443 -H:googlevideo.com"
    private const val records = "-r-13+se -r-8+se -r-3+se"
    private const val spaced = "-J20 -s1 -s-13+se -s-8+se -s-3+se"
    private const val early = "-J20 -r1 -r-13+se -s6 -s-3+se"
    val retry = VideoProfile(
        "video_adaptive", "Авто · до трёх попыток",
        "$scope -G3000 $records -At $scope -G3000 $spaced -At $scope $early"
    )
    val trials = listOf(
        VideoProfile("video_plain", "Без изменений TLS", scope),
        VideoProfile("video_records", "Три границы TLS", "$scope $records"),
        VideoProfile("video_spaced", "Разделение с паузой", "$scope $spaced"),
        VideoProfile("video_early", "Короткая запись и пауза", "$scope $early"),
        VideoProfile("video_inside", "Разделение внутри имени", "$scope -J30 -r-8+se -s-13+se -s-3+se"),
        VideoProfile("video_disorder", "Обратный порядок", "$scope -d1 -s-8+se")
    )
    fun find(id: String): VideoProfile? =
        if (id == retry.id) retry else trials.firstOrNull { it.id == id }
}
