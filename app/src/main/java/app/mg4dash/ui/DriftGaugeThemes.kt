package app.mg4dash.ui

import androidx.core.graphics.ColorUtils

/**
 * What the power dials are made of, and the look they come with. Pure: no view here.
 * Each is only a starting point: see [GaugeLook].
 */
object DriftGaugeThemes {

    /** Drive mode IDs matching `DriveSettings.DRIVE_MODES`. */
    const val MODE_ECO = 2
    const val MODE_NORMAL = 3
    const val MODE_SPORT = 4
    const val MODE_SNOW = 6
    const val MODE_CUSTOM = 7
    val MODES = listOf(MODE_ECO, MODE_NORMAL, MODE_SPORT, MODE_SNOW, MODE_CUSTOM)

    /** How a power dial is drawn. */
    enum class ModeLayout {
        CUSTOM_DRIFT, NORMAL_ARC, WAVES
    }

    /** The share of the car's peak where a gauge gets red, and the share of that up to which it does not change. */
    const val RED = 0.8f
    const val CALM = 0.82f

    /** How much the part of a gauge that is not lit stands out of the page. */
    const val TRACK_SEEN = 1.3

    /** Between two colours by their hue: never through grey. */
    fun vivid(a: Int, b: Int, k: Float): Int = if (k <= 0f) a else if (k >= 1f) b else Tone.of(a).to(Tone.of(b), k.toDouble()).colour

    /** [colour] made lighter or darker, whichever is read best on [back], only as far as the contrast needs: a red stays a red. [ink]: words, near grey. */
    fun onFace(colour: Int, back: Int, contrast: Double, ink: Boolean = false): Int {
        val b = back or (0xFF shl 24); val c = colour or (0xFF shl 24)
        fun read(it: Int) = ColorUtils.calculateContrast(it, b) >= contrast
        if (read(c)) return c
        val white = 0xFFFFFFFF.toInt(); val black = 0xFF000000.toInt()
        val end = if (ColorUtils.calculateContrast(white, b) >= ColorUtils.calculateContrast(black, b)) white else black
        val from = Tone.of(c); var near = from.l; var far = if (end == white) 1.0 else 0.0; var found = end
        repeat(9) { val at = (near + far) / 2; val it = from.at(at, ink).colour; if (read(it)) { far = at; found = it } else near = at }
        return found
    }

    /** The look one of the dials comes with. */
    data class DriftGaugeTheme(
        val layout: ModeLayout,
        val wellTop: Int,
        val wellBottom: Int,
        val accent: Int,
        val cruise: Int,
        val boost: Int,
        val redline: Int,
        val regen: Int,
        val hv: Int,
        val trackOff: Int,
        val tickMinor: Int,
        val tickMajor: Int,
        val textHero: Int,
        val textSub: Int,
        val needleCore: Int,
        val needleGlow: Int,
        val chipBg: Int,
        val chipStroke: Int,
        val chipText: Int,
        val chipActiveBg: Int,
        val chipActiveGlow: Int,
        val bloomStrength: Float,
    ) {
        fun toResolved(): ResolvedTheme = ResolvedTheme(
            layout = layout,
            wellTop = wellTop,
            wellBottom = wellBottom,
            accent = accent,
            cruise = cruise,
            boost = boost,
            redline = redline,
            regen = regen,
            hv = hv,
            trackOff = trackOff,
            tickMinor = tickMinor,
            tickMajor = tickMajor,
            textHero = textHero,
            textSub = textSub,
            needleCore = needleCore,
            needleGlow = needleGlow,
            chipBg = chipBg,
            chipStroke = chipStroke,
            chipText = chipText,
            chipActiveBg = chipActiveBg,
            chipActiveGlow = chipActiveGlow,
            bloomStrength = bloomStrength.coerceIn(0.4f, 1.4f),
        )
    }

    /**
     * [t] drawn straight on a page of the colour [page]: the looks are made for a dark one. What is written is made lighter, or darker
     * on a light page, until it is read there; only the glass of the Liquid orb keeps a trace of the look's background.
     */
    fun onPage(t: ResolvedTheme, page: Int): ResolvedTheme {
        val paper = page or (0xFF shl 24)
        // What is not lit stays faint, never lost in the page
        val off = Tone.of(t.trackOff); val sheet = Tone.of(paper)
        if (ColorUtils.calculateLuminance(paper) < 0.35) {
            fun seen(c: Int, contrast: Double = 3.1) = onFace(c, paper, contrast)
            return t.copy(
                trackOff = onFace(off.copy(l = off.l.coerceAtLeast(sheet.l)).colour, paper, TRACK_SEEN),
                accent = seen(t.accent, 4.5), cruise = seen(t.cruise), boost = seen(t.boost), redline = seen(t.redline), regen = seen(t.regen), hv = seen(t.hv), charge = seen(t.charge),
                tickMajor = seen(t.tickMajor), textHero = seen(t.textHero, 4.5), textSub = seen(t.textSub, 4.5), needleCore = seen(t.needleCore), chipText = seen(t.chipText, 4.5),
            )
        }
        // What is lit is large: as strong a colour as is still well seen by day. The words need more
        fun lit(c: Int, contrast: Double = 3.3) = onFace(c, paper, contrast)
        fun ink(c: Int, contrast: Double) = onFace(c, paper, contrast, ink = true)
        fun shade(k: Float) = ColorUtils.blendARGB(paper, 0xFF000000.toInt(), k)
        val hsv = FloatArray(3); android.graphics.Color.colorToHSV(t.wellTop, hsv)
        val tint = ColorUtils.blendARGB(paper, android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], hsv[1] * 0.16f, 1f)), 0.75f)
        return t.copy(
            wellTop = tint, wellBottom = tint,
            accent = lit(t.accent, 4.5), cruise = lit(t.cruise), boost = lit(t.boost), redline = lit(t.redline), regen = lit(t.regen), hv = lit(t.hv), charge = lit(t.charge),
            trackOff = onFace(Tone(sheet.l, off.c.coerceAtMost(0.03), off.h).colour, paper, TRACK_SEEN), tickMinor = shade(0.38f), tickMajor = ink(t.tickMajor, 5.2), textHero = ink(t.textHero, 12.0), textSub = ink(t.textSub, 5.6),
            needleCore = lit(t.needleCore, 4.5), needleGlow = lit(t.needleGlow), chipBg = shade(0.05f), chipText = ink(t.chipText, 5.2),
        )
    }

    /** Fully resolved theme snapshot ready for cross-fade lerp and rendering. */
    data class ResolvedTheme(
        val layout: ModeLayout,
        val wellTop: Int,
        val wellBottom: Int,
        val accent: Int,
        val cruise: Int,
        val boost: Int,
        val redline: Int,
        val regen: Int,
        val hv: Int,
        val trackOff: Int,
        val tickMinor: Int,
        val tickMajor: Int,
        val textHero: Int,
        val textSub: Int,
        val needleCore: Int,
        val needleGlow: Int,
        val chipBg: Int,
        val chipStroke: Int,
        val chipText: Int,
        val chipActiveBg: Int,
        val chipActiveGlow: Int,
        val bloomStrength: Float,
        /** The small graph under the gauge. */
        val strip: Strip = Strip.OFF,
        /** The drive's highest power is pinned there. */
        val peak: Boolean = false,
        /** The battery's charge: the theme's own colour. */
        val charge: Int = regen,
    ) {
        /** Whether the gauge leaves room for something under it. */
        val under: Boolean get() = strip != Strip.OFF || peak

        /** The colour of the power [kw]: the drive mode's, then quickly the red zone's; the regeneration's below zero. */
        fun powerAt(kw: Float, scale: DriftGaugeMath.PowerScale): Int {
            val red = scale.peakKw * RED; val calm = red * CALM
            return when {
                kw < 0f -> regen
                kw <= calm -> cruise
                kw < red -> vivid(cruise, redline, (kw - calm) / (red - calm))
                else -> redline
            }
        }
    }

    // -------------------------------------------------------------------------
    // The drawn dials
    // -------------------------------------------------------------------------

    private val ARC = DriftGaugeTheme(
        layout = ModeLayout.NORMAL_ARC,
        wellTop = 0xFF0B1220.toInt(),
        wellBottom = 0xFF04070E.toInt(),
        accent = 0xFF00D9FF.toInt(),
        cruise = 0xFF42E2FF.toInt(),
        boost = 0xFFEBF9FF.toInt(),
        redline = 0xFFFF3B5C.toInt(),
        regen = 0xFF00E6A8.toInt(),
        hv = 0xFF75C2FF.toInt(),
        trackOff = 0xFF182436.toInt(),
        tickMinor = 0x618AB0D4,
        tickMajor = 0xFFF2F8FF.toInt(),
        textHero = 0xFFFFFFFF.toInt(),
        textSub = 0xFFA6C0D8.toInt(),
        needleCore = 0xFFFFFFFF.toInt(),
        needleGlow = 0xFF00D9FF.toInt(),
        chipBg = 0xFF0F1828.toInt(),
        chipStroke = 0x8000D9FF.toInt(),
        chipText = 0xFFE6F4FF.toInt(),
        chipActiveBg = 0xFF0D415E.toInt(),
        chipActiveGlow = 0xBF00D9FF.toInt(),
        bloomStrength = 0.85f,
    )

    private val DRIFT = DriftGaugeTheme(
        layout = ModeLayout.CUSTOM_DRIFT,
        wellTop = 0xFF1B0733.toInt(),
        wellBottom = 0xFF080214.toInt(),
        accent = 0xFFFF2A9D.toInt(),
        cruise = 0xFF00F2FF.toInt(),
        boost = 0xFFFF8C1A.toInt(),
        redline = 0xFFFF1F6A.toInt(),
        regen = 0xFF28F5E0.toInt(),
        hv = 0xFFC56CFF.toInt(),
        trackOff = 0xFF2B1047.toInt(),
        tickMinor = 0x78D982E6,
        tickMajor = 0xFFFFF0FA.toInt(),
        textHero = 0xFFFFFFFF.toInt(),
        textSub = 0xFFF2ADEB.toInt(),
        needleCore = 0xFFFFF5FD.toInt(),
        needleGlow = 0xFF00F2FF.toInt(),
        chipBg = 0xFF200938.toInt(),
        chipStroke = 0xBFFF2A9D.toInt(),
        chipText = 0xFFFFE8F9.toInt(),
        chipActiveBg = 0xFF630E4F.toInt(),
        chipActiveGlow = 0xE6FF2A9D.toInt(),
        bloomStrength = 1.38f,
    )

    private val WAVES = DriftGaugeTheme(
        layout = ModeLayout.WAVES,
        wellTop = 0xFF090D15.toInt(),
        wellBottom = 0xFF03050A.toInt(),
        accent = 0xFF339DFF.toInt(),
        cruise = 0xFF339DFF.toInt(),
        boost = 0xFF7DC0FF.toInt(),
        redline = 0xFFFF3B5C.toInt(),
        regen = 0xFF00E6A8.toInt(),
        hv = 0xFF75C2FF.toInt(),
        trackOff = 0xFF1B2432.toInt(),
        tickMinor = 0x669FB2CC,
        tickMajor = 0xFFE8EFF9.toInt(),
        textHero = 0xFFFFFFFF.toInt(),
        textSub = 0xFFA3B2C7.toInt(),
        needleCore = 0xFFFFFFFF.toInt(),
        needleGlow = 0xFF339DFF.toInt(),
        chipBg = 0xFF111826.toInt(),
        chipStroke = 0x80339DFF.toInt(),
        chipText = 0xFFE6F0FF.toInt(),
        chipActiveBg = 0xFF123A66.toInt(),
        chipActiveGlow = 0xBF339DFF.toInt(),
        bloomStrength = 1.2f,
    )

    private val DRAWN = listOf(ARC, DRIFT, WAVES).associate { it.layout to it.toResolved() }

    /** The look [layout] comes with. */
    fun design(layout: ModeLayout): ResolvedTheme = DRAWN.getValue(layout)

    /**
     * Smoothly interpolates visual colors and float strengths between [a] and [b] at fraction [t].
     * Discrete layout enums and identity metadata snap from [a] to [b] at `t >= 0.5f`.
     */
    fun lerp(a: ResolvedTheme, b: ResolvedTheme, t: Float): ResolvedTheme {
        val k = t.coerceIn(0f, 1f)
        if (k <= 0f) return a
        if (k >= 1f) return b
        val snap = if (k >= 0.5f) b else a
        return ResolvedTheme(
            layout = snap.layout,
            wellTop = ColorUtils.blendARGB(a.wellTop, b.wellTop, k),
            wellBottom = ColorUtils.blendARGB(a.wellBottom, b.wellBottom, k),
            accent = ColorUtils.blendARGB(a.accent, b.accent, k),
            cruise = ColorUtils.blendARGB(a.cruise, b.cruise, k),
            boost = ColorUtils.blendARGB(a.boost, b.boost, k),
            redline = ColorUtils.blendARGB(a.redline, b.redline, k),
            regen = ColorUtils.blendARGB(a.regen, b.regen, k),
            hv = ColorUtils.blendARGB(a.hv, b.hv, k),
            trackOff = ColorUtils.blendARGB(a.trackOff, b.trackOff, k),
            tickMinor = ColorUtils.blendARGB(a.tickMinor, b.tickMinor, k),
            tickMajor = ColorUtils.blendARGB(a.tickMajor, b.tickMajor, k),
            textHero = ColorUtils.blendARGB(a.textHero, b.textHero, k),
            textSub = ColorUtils.blendARGB(a.textSub, b.textSub, k),
            needleCore = ColorUtils.blendARGB(a.needleCore, b.needleCore, k),
            needleGlow = ColorUtils.blendARGB(a.needleGlow, b.needleGlow, k),
            chipBg = ColorUtils.blendARGB(a.chipBg, b.chipBg, k),
            chipStroke = ColorUtils.blendARGB(a.chipStroke, b.chipStroke, k),
            chipText = ColorUtils.blendARGB(a.chipText, b.chipText, k),
            chipActiveBg = ColorUtils.blendARGB(a.chipActiveBg, b.chipActiveBg, k),
            chipActiveGlow = ColorUtils.blendARGB(a.chipActiveGlow, b.chipActiveGlow, k),
            bloomStrength = a.bloomStrength + (b.bloomStrength - a.bloomStrength) * k,
            strip = b.strip,
            peak = b.peak,
            charge = ColorUtils.blendARGB(a.charge, b.charge, k),
        )
    }

    /** Returns true if [a] and [b] produce identical rendered visuals. */
    fun sameVisuals(a: ResolvedTheme, b: ResolvedTheme): Boolean =
        a.layout == b.layout &&
            a.wellTop == b.wellTop &&
            a.wellBottom == b.wellBottom &&
            a.accent == b.accent &&
            a.cruise == b.cruise &&
            a.boost == b.boost &&
            a.redline == b.redline &&
            a.regen == b.regen &&
            a.charge == b.charge &&
            a.hv == b.hv &&
            a.trackOff == b.trackOff &&
            a.tickMinor == b.tickMinor &&
            a.tickMajor == b.tickMajor &&
            a.textHero == b.textHero &&
            a.textSub == b.textSub &&
            a.needleCore == b.needleCore &&
            a.needleGlow == b.needleGlow &&
            a.chipBg == b.chipBg &&
            a.chipStroke == b.chipStroke &&
            a.chipText == b.chipText &&
            a.chipActiveBg == b.chipActiveBg &&
            a.chipActiveGlow == b.chipActiveGlow &&
            a.bloomStrength == b.bloomStrength
}
