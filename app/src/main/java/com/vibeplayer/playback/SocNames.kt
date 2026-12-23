package com.vibeplayer.playback

/**
 * Marketing names for Build.SOC_MODEL, shown in Settings and in reports. Names only: every playback decision
 * comes from what the phone reports about itself (DeviceProfiler), so a chip missing here plays just as well.
 * Checked 2026-12-23 against Wikipedia's lists of Snapdragon, MediaTek, Exynos and Tensor chips.
 */
object SocNames {
    private val NAMES = mapOf(
        "MSM8996" to "Snapdragon 820", "MSM8998" to "Snapdragon 835",
        "SDM630" to "Snapdragon 630", "SDM636" to "Snapdragon 636", "SDM660" to "Snapdragon 660",
        "SDM670" to "Snapdragon 670", "SDM710" to "Snapdragon 710", "SDM712" to "Snapdragon 712", "SDM845" to "Snapdragon 845",
        "SM4250" to "Snapdragon 460", "SM4350" to "Snapdragon 480", "SM4375" to "Snapdragon 4 Gen 1",
        "SM4450" to "Snapdragon 4 Gen 2", "SM4635" to "Snapdragon 4s Gen 2", "SM4850" to "Snapdragon 4 Gen 5",
        "SM6115" to "Snapdragon 662", "SM6125" to "Snapdragon 665", "SM6150" to "Snapdragon 675", "SM6225" to "Snapdragon 680",
        "SM6350" to "Snapdragon 690", "SM6375" to "Snapdragon 695", "SM6435" to "Snapdragon 6s Gen 4",
        "SM6450" to "Snapdragon 6 Gen 1", "SM6475" to "Snapdragon 6 Gen 3", "SM6650" to "Snapdragon 6 Gen 4", "SM6850" to "Snapdragon 6 Gen 5",
        "SM7125" to "Snapdragon 720G", "SM7150" to "Snapdragon 730 / 732G", "SM7225" to "Snapdragon 750G",
        "SM7250" to "Snapdragon 765 / 768G", "SM7325" to "Snapdragon 778G / 782G", "SM7350" to "Snapdragon 780G",
        "SM7435" to "Snapdragon 7s Gen 2", "SM7450" to "Snapdragon 7 Gen 1", "SM7475" to "Snapdragon 7+ Gen 2",
        "SM7550" to "Snapdragon 7 Gen 3", "SM7635" to "Snapdragon 7s Gen 3 / Gen 4", "SM7675" to "Snapdragon 7+ Gen 3", "SM7750" to "Snapdragon 7 Gen 4",
        "SM8150" to "Snapdragon 855 / 860", "SM8250" to "Snapdragon 865 / 870", "SM8350" to "Snapdragon 888",
        "SM8450" to "Snapdragon 8 Gen 1", "SM8475" to "Snapdragon 8+ Gen 1", "SM8550" to "Snapdragon 8 Gen 2",
        "SM8635" to "Snapdragon 8s Gen 3", "SM8650" to "Snapdragon 8 Gen 3", "SM8735" to "Snapdragon 8s Gen 4",
        "SM8750" to "Snapdragon 8 Elite", "SM8845" to "Snapdragon 8 Gen 5", "SM8850" to "Snapdragon 8 Elite Gen 5",
        "SM8950" to "Snapdragon 8 Elite Gen 6", "SM8975" to "Snapdragon 8 Elite Extreme Gen 6",
        "MT6765" to "Helio P35 / G35", "MT6768" to "Helio P65", "MT6769" to "Helio G70 / G80 / G85", "MT6771" to "Helio P60 / P70",
        "MT6781" to "Helio G96", "MT6785" to "Helio G90 / G95", "MT6789" to "Helio G99 / G100",
        "MT6833" to "Dimensity 700 / 810", "MT6835" to "Dimensity 6100+ / 6300", "MT6853" to "Dimensity 720 / 800U",
        "MT6855" to "Dimensity 930 / 7025", "MT6873" to "Dimensity 800", "MT6875" to "Dimensity 820",
        "MT6877" to "Dimensity 900 / 920 / 1080", "MT6878" to "Dimensity 7300 / 7400", "MT6879" to "Dimensity 1050",
        "MT6883" to "Dimensity 1000C", "MT6885" to "Dimensity 1000L", "MT6886" to "Dimensity 7200", "MT6889" to "Dimensity 1000",
        "MT6891" to "Dimensity 1100", "MT6893" to "Dimensity 1200 / 1300", "MT6895" to "Dimensity 8000 / 8100",
        "MT6896" to "Dimensity 8200", "MT6897" to "Dimensity 8300 / 8350", "MT6899" to "Dimensity 8400 / 8500",
        "MT6983" to "Dimensity 9000", "MT6985" to "Dimensity 9200", "MT6989" to "Dimensity 9300", "MT6991" to "Dimensity 9400",
        "MT6993" to "Dimensity 9500", "MT6995" to "Dimensity 9600 Pro",
        "S5E3830" to "Exynos 850", "S5E8535" to "Exynos 1330", "S5E8805" to "Exynos 880", "S5E8825" to "Exynos 1280",
        "S5E8835" to "Exynos 1380", "S5E8845" to "Exynos 1480", "S5E8855" to "Exynos 1580", "S5E8865" to "Exynos 1680",
        "S5E9630" to "Exynos 980", "S5E9810" to "Exynos 9810", "S5E9815" to "Exynos 1080", "S5E9820" to "Exynos 9820",
        "S5E9825" to "Exynos 9825", "S5E9830" to "Exynos 990", "S5E9840" to "Exynos 2100", "S5E9925" to "Exynos 2200",
        "S5E9945" to "Exynos 2400", "S5E9955" to "Exynos 2500", "S5E9965" to "Exynos 2600",
        "GS101" to "Tensor", "GS201" to "Tensor G2"
    )
    private val MODEL = Regex("""(MSM|SDM|SM|MT|S5E|GS)\d{3,4}""")

    /** "SM7325-AE" or "MT6893Z/CZA" to a name; an unknown model is shown as it is. */
    fun of(model: String): String {
        val key = MODEL.find(model.uppercase())?.value
        return NAMES[key] ?: model.ifBlank { "Unknown chip" }
    }
}
