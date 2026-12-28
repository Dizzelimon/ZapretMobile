package com.zapretmobile.app.data

data class StrategyPreset(
    val id: String,
    val name: String,
    val description: String,
    val args: String,
    val tags: List<String>
)

/**
 * Mobile no-root ciadpi (ByeDPI) strategies adapted from Flowseal/zapret-discord-youtube presets.
 * All flags are validated against hufrea/byedpi main.c options[].
 */
object StrategyPresets {
    const val DEFAULT_ID = "split_tlsrec_sni"

    val all: List<StrategyPreset> = listOf(
        StrategyPreset(
            id = "split_tlsrec_sni",
            name = "TLSRec + Split SNI (Универсальная)",
            description = "Разрезает TLS-запись и TCP-сегмент в начале SNI + модификация HTTP. Не требует настройки TTL.",
            args = "-r1+s -s1+s -Mh,d",
            tags = listOf("Split", "TLSRec", "Рекомендуется")
        ),
        StrategyPreset(
            id = "video_split_first",
            name = "Видео • разделение после 1 байта",
            description = "Первый тест в мобильной сети. Не требует OOB, изменения TTL или поиска SNI.",
            args = "-Kt -s1",
            tags = listOf("TLS", "Split")
        ),
        StrategyPreset(
            id = "video_record_first",
            name = "Видео • короткая TLS-запись",
            description = "Для сравнения по Wi-Fi и в мобильной сети. Позиции не зависят от длины ClientHello.",
            args = "-Kt -r1 -s1",
            tags = listOf("TLSRec", "Split")
        ),
        StrategyPreset(
            id = "video_retry",
            name = "Видео • повтор при молчании сервера",
            description = "До трёх попыток TLS. Через 4 с без ответа меняет способ разделения. Последняя попытка использует TTL.",
            args = "-W4:1:1 -Kt -s1 -At -Kt -r1 -s1 -At -Kt -d1",
            tags = listOf("TLS", "Auto", "Тест")
        ),
        StrategyPreset(
            id = "disorder_sni",
            name = "Disorder SNI + TLSRec",
            description = "Отправка фрагментов ClientHello в обратном порядке (аналог Flowseal ALT/multisplit-disorder).",
            args = "-d1+s -r1+s -Mh,d",
            tags = listOf("Disorder", "TLSRec")
        ),
        StrategyPreset(
            id = "oob_sni",
            name = "OOB + TLSRec (Out-of-Band)",
            description = "Вставка TCP Urgent/OOB-байта на позиции SNI. Подходит для сравнения с обычным Split.",
            args = "-o1+s -r1+s -Mh,d",
            tags = listOf("OOB", "TLSRec")
        ),
        StrategyPreset(
            id = "disoob_sni",
            name = "DisOOB (Обратный порядок + OOB)",
            description = "Комбинированный disorder и OOB-байт на SNI с разрезанием TLS-записи.",
            args = "-q1+s -r1+s -Mh,d",
            tags = listOf("DisOOB", "TLSRec")
        ),
        StrategyPreset(
            id = "fake_ttl8_sni",
            name = "Fake TTL 8 + Split SNI",
            description = "Поддельный TLS-пакет с TTL=8 и рандомизацией + сплит по SNI (аналог Flowseal SIMPLE FAKE).",
            args = "-f1 -t8 -s1+s -r1+s -n google.com -Qr -Mh,d",
            tags = listOf("Fake TTL", "Split")
        ),
        StrategyPreset(
            id = "fake_ttl5_disorder",
            name = "Fake TTL 5 + Disorder",
            description = "Низкий TTL=5 с фейком на базе оригинального ClientHello и обратным порядком фрагментов.",
            args = "-f1 -t5 -d1+s -r1+s -n www.google.com -Qo -Mh,d",
            tags = listOf("Fake TTL", "Disorder")
        ),
        StrategyPreset(
            id = "fake_decoy_ru",
            name = "Fake TTL 6 (Decoy SNI) + Split",
            description = "Фейковый TLS ClientHello с российским decoy-доменом (ya.ru) + TLSRec и сплит.",
            args = "-f1 -t6 -r1+s -s2+s -n ya.ru -Qr -Mh,d",
            tags = listOf("Fake TTL", "Decoy SNI")
        ),
        StrategyPreset(
            id = "multi_split_sni",
            name = "Мульти-сплит SNI (мелкие сегменты)",
            description = "Нарезка ClientHello на несколько коротких сегментов прямо внутри имени хоста SNI.",
            args = "-s0+s -s1+s -s3+s -r1+s -Mh,d",
            tags = listOf("MultiSplit", "TLSRec")
        ),
        StrategyPreset(
            id = "oob_mid_sni",
            name = "OOB байт 1 + Сплит середины SNI",
            description = "OOB на первом байте + разрез строго по середине доменного имени SNI.",
            args = "-o1 -s0+sm -r1+s -e a -Mh,d",
            tags = listOf("OOB", "Mid-SNI")
        ),
        StrategyPreset(
            id = "disorder_byte1",
            name = "Disorder байт 1 + SNI+2",
            description = "Двойной обратный сплит на первом байте и внутри SNI + полная обфускация HTTP.",
            args = "-d1 -d2+s -r1+s -Mh,d,r",
            tags = listOf("Disorder", "HTTP")
        ),
        StrategyPreset(
            id = "fake_udp_discord",
            name = "Fake TTL 6 + Split + UDP Fake (Discord)",
            description = "TCP Fake/Split для YouTube/Discord + 2 фейковых UDP-пакета для голосовых каналов Discord.",
            args = "-f1 -t6 -s1+s -r1+s -n google.com -Qr -a2 -Mh,d",
            tags = listOf("Fake TTL", "UDP Fake", "Discord")
        ),
        StrategyPreset(
            id = "auto_cascade",
            name = "Авто-каскад (Split -> OOB -> Disorder -> Fake)",
            description = "Встроенное автопереключение ciadpi: при RST, ошибке TLS или редиректе автоматически пробует следующую технику.",
            args = "-s1+s -r1+s -Mh,d -At,r,s -o1+s -r1+s -At,r,s -d1+s -r1+s -At,r,s -f1 -t7 -s1+s -n google.com -Qr",
            tags = listOf("Auto", "Каскад")
        )
    )

    fun findById(id: String): StrategyPreset {
        return all.firstOrNull { it.id == id } ?: all.first()
    }
}
