package com.zapretmobile.app.data

data class VideoProfile(val id: String, val title: String, val args: String, val methods: List<String> = emptyList())

object VideoProfiles {
    private const val scope = "-Kt -V443 -H:googlevideo.com"
    private const val records = "-r-13+se -r-8+se -r-3+se"
    private const val spaced = "-J20 -s1 -s-13+se -s-8+se -s-3+se"
    private const val early = "-J20 -r1 -r-13+se -s6 -s-3+se"

    // Tester runs one isolated technique at a time. The proxy and VPN use the chain.
    val trials = listOf(
        VideoProfile("video_plain", "Без изменений TLS", scope),
        VideoProfile("video_records", "Три границы TLS", "$scope $records"),
        VideoProfile("video_spaced", "Разделение с паузой", "$scope $spaced"),
        VideoProfile("video_early", "Короткая запись и пауза", "$scope $early"),
        VideoProfile("video_inside", "Разделение внутри имени", "$scope -J30 -r-8+se -s-13+se -s-3+se"),
        VideoProfile("video_disorder", "Обратный порядок", "$scope -d1 -s-8+se")
    )
    private val byId = trials.associateBy { it.id }
    private val defaultOrder = listOf(
        "video_disorder", "video_inside", "video_early",
        "video_plain", "video_spaced", "video_records"
    )
    private fun chain(id: String, order: List<String>, title: String): VideoProfile {
        // The native selector shares results between sockets, with at most
        // three attempts on any one socket, even if all six are available.
        val methods = order.distinct()
        val args = methods.joinToString(" -At ") { method ->
            // Repeat scope on every group. A new -A does not inherit filters.
            "$scope -k -G1600" + byId.getValue(method).args.removePrefix(scope)
        }
        return VideoProfile(id, title, args, methods)
    }

    val retry = chain("video_adaptive", defaultOrder, "Авто по видеосерверу")
    private val preferred = trials.associate { trial ->
        val id = "auto:${trial.id}"
        id to chain(id, listOf(trial.id) + defaultOrder, "Авто · сначала «${trial.title}»")
    }
    fun prefer(trialId: String): VideoProfile = preferred.getValue("auto:$trialId")
    fun find(id: String): VideoProfile? =
        if (id == retry.id) retry else preferred[id] ?: byId[id]
}
