package io.github.mateotomas2.numinos.launcher

/** The styles of NuminOS. */
object OurStyles {
    /** Without a scene, it is the one that spends least. */
    val PLAIN = Style("plain", title = R.string.style_plain, picture = R.drawable.style_plain, clock = Clock(Letter.OUTFIT, 300, 30, 15, Side.LEFT), letter = Letter.OUTFIT)

    val ALL = listOf(
        Style(
            "mountains", Scenes.MOUNTAINS, listOf(fog()), R.string.style_mountains, R.drawable.style_mountains,
            Clock(Letter.OUTFIT, 500, 29, 21, Side.LEFT, isDateAbove = true, gap = 1), Letter.OUTFIT, tint = Tint.BLUE, isDark = true, frames = 10,
        ),
        Style(
            "galaxy", Scenes.GALAXY, listOf(Control("tint", R.string.control_color, 0xFF6B99FF), speed()), R.string.style_galaxy, R.drawable.style_galaxy,
            Clock(Letter.OUTFIT, 200, 22, 11, Side.LEFT), Letter.OUTFIT, tint = Tint.VIOLET, isDark = true, frames = 10,
        ),
        Style(
            "planet", Scenes.PLANET, listOf(Control("clouds", R.string.control_clouds, 1.0, 0.0, 1.0), speed()), R.string.style_planet, R.drawable.style_planet,
            Clock(Letter.OUTFIT, 200, 25, 13, Side.LEFT), Letter.OUTFIT, tint = Tint.BLUE, isDark = true, frames = 10,
        ),
        Style(
            "sea", Scenes.SEA, listOf(Control("waves", R.string.control_waves, 1.0, 0.3, 1.8)), R.string.style_sea, R.drawable.style_sea,
            Clock(Letter.LORA, 400, 26, 15), Letter.LORA, 400, Side.CENTER, tint = Tint.BLUE, isDark = true, frames = 20,
        ),
        Style(
            "aurora", Scenes.AURORA, listOf(Control("low", R.string.control_low, 0xFF29FF80), Control("high", R.string.control_high, 0xFF8033C7)), R.string.style_aurora, R.drawable.style_aurora,
            Clock(Letter.NUNITO, 300, 24, 10), Letter.NUNITO, 400, Side.CENTER, tint = Tint.GREEN, isDark = true, frames = 20,
        ),
        Style(
            "forest", Scenes.FOREST, listOf(fog(), Control("fireflies", R.string.control_fireflies, 1.0, 0.0, 1.5)), R.string.style_forest, R.drawable.style_forest,
            Clock(Letter.OUTFIT, 500, 11, 18, gap = 14), Letter.OUTFIT, side = Side.RIGHT, tint = Tint.GREEN, isDark = true, frames = 20,
        ),
        Style(
            "photo", Scenes.PHOTO, listOf(Control("speed", R.string.control_movement, 1.0, 0.0, 3.0)), R.string.style_photo, R.drawable.style_photo,
            Clock(Letter.OUTFIT, 200, 23, 11, Side.LEFT), Letter.OUTFIT, isDark = true, frames = 10,
        ),
        Style(
            "yin", Scenes.YIN, listOf(Control("veins", R.string.control_veins, 1.0, 0.0, 2.0), speed()), R.string.style_yin, R.drawable.style_yin,
            Clock(Letter.SPACE_GROTESK, 400, 20, 27, gap = 38), Letter.SPACE_GROTESK, 400, Side.CENTER, tint = Tint.GREY, isDark = true, frames = 15,
        ),
        PLAIN,
    )

    private fun fog() = Control("fog", R.string.control_fog, 1.0, 0.0, 1.6)

    private fun speed() = Control("speed", R.string.control_speed, 1.0, 0.0, 4.0)
}
