package com.aragao.vab.core.buddy

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class MonoShapeMode(val shaderIndex: Float, val label: String) {
    OCTAGON(0f, "OCTAGON"),
    SPIKY14(1f, "SPIKY14"),
    QUESTION(2f, "MORPH_?"),
    EXCLAIM(3f, "P1_!"),
    TERMINAL(4f, "TERMINAL"),
    CHECKMARK(5f, "CHECK_OK");

    fun next(): MonoShapeMode {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }
}

enum class FacePattern(val label: String) {
    BLINK_CYCLE("Ciclo + Piscada"),
    MARATHON("Maratona 40/40"),
    ACOUSTIC("Pulso Voz"),
    SHUFFLE("Shuffle 40");

    companion object {
        fun fromName(raw: String?): FacePattern {
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: BLINK_CYCLE
        }
    }
}

data class KaomojiFace(
    val face: String,
    val short: String,
    val mode: MonoShapeMode
)

data class FacePlacement(
    val offsetXSvg: Float,
    val offsetYSvg: Float,
    val textScale: Float,
    val showTerminalCursor: Boolean
)

/**
 * Motor do Buddy VAB-Brand-UX:
 * - Corpo monocromático #2B7A88 + outline branco puro #FFFFFF (sem degradê, sem moldura)
 * - 6 formas geométricas (Octógono, 14 Espinhos, ?, !, Terminal, Checkmark)
 * - Biblioteca completa de 40 rostos tipográficos sem emoji + 4 padrões dinâmicos
 */
object MonoBuddyEngine {

    const val COLOR_DEEP_CYAN = 0xFF174550.toInt()
    const val COLOR_CLAY_ORANGE = 0xFFE07A4B.toInt()
    const val COLOR_PETROL_NIGHT = 0xFF0A0D10.toInt()
    const val COLOR_MIST_BG = 0xFFE2E6DC.toInt()
    const val COLOR_WHITE_OUTLINE = 0xFFFFFFFF.toInt()

    val FACE_LIBRARY: List<KaomojiFace> = listOf(
        // Grupo 0: Calmo / Humor seco (0..9)
        KaomojiFace("( ¬_¬ )", "¬_¬", MonoShapeMode.OCTAGON),
        KaomojiFace("( -_- )", "-_-", MonoShapeMode.OCTAGON),
        KaomojiFace("( •_• )", "•_•", MonoShapeMode.OCTAGON),
        KaomojiFace("( ˙_˙ )", "˙_˙", MonoShapeMode.OCTAGON),
        KaomojiFace("( ˘_˘ )", "˘_˘", MonoShapeMode.OCTAGON),
        KaomojiFace("( ￢_￢ )", "￢_￢", MonoShapeMode.OCTAGON),
        KaomojiFace("( ◔_◔ )", "◔_◔", MonoShapeMode.OCTAGON),
        KaomojiFace("( ‾_‾ )", "‾_‾", MonoShapeMode.OCTAGON),
        KaomojiFace("( ಠ_ಠ )", "ಠ_ಠ", MonoShapeMode.EXCLAIM),
        KaomojiFace("( ͡° ͜ʖ ͡° )", "͡°ʖ ͡°", MonoShapeMode.CHECKMARK),
        // Grupo 1: Voz / Espinhoso / Reação (10..19)
        KaomojiFace("( ⊙_⊙ )", "⊙_⊙", MonoShapeMode.SPIKY14),
        KaomojiFace("( ◉_◉ )", "◉_◉", MonoShapeMode.SPIKY14),
        KaomojiFace("( O_O )", "O_O", MonoShapeMode.SPIKY14),
        KaomojiFace("( °o° )", "°o°", MonoShapeMode.SPIKY14),
        KaomojiFace("( ◎_◎ )", "◎_◎", MonoShapeMode.SPIKY14),
        KaomojiFace("( ﾟДﾟ )", "ﾟДﾟ", MonoShapeMode.SPIKY14),
        KaomojiFace("( >_< )", ">_<", MonoShapeMode.SPIKY14),
        KaomojiFace("( ^o^ )", "^o^", MonoShapeMode.SPIKY14),
        KaomojiFace("( 0_0 )", "0_0", MonoShapeMode.SPIKY14),
        KaomojiFace("( ゜_゜ )", "゜_゜", MonoShapeMode.SPIKY14),
        // Grupo 2: Dúvida / Interrogação '?' (20..29)
        KaomojiFace("( ͠° ͟ʖ ͡° )", "͠°ʖ ͡°", MonoShapeMode.QUESTION),
        KaomojiFace("( ◔_◔ )?", "◔_◔?", MonoShapeMode.QUESTION),
        KaomojiFace("( ¬_¬ )?", "¬_¬?", MonoShapeMode.QUESTION),
        KaomojiFace("( ಠ_ರೃ )", "ಠ_ರೃ", MonoShapeMode.QUESTION),
        KaomojiFace("( ˊ_>ˋ )", "ˊ_>ˋ", MonoShapeMode.QUESTION),
        KaomojiFace("( ･_･ )?", "･_･?", MonoShapeMode.QUESTION),
        KaomojiFace("( ˘･_･˘ )", "˘･_･˘", MonoShapeMode.QUESTION),
        KaomojiFace("( ⊙﹏⊙ )", "⊙﹏⊙", MonoShapeMode.QUESTION),
        KaomojiFace("( ?_? )", "?_?", MonoShapeMode.QUESTION),
        KaomojiFace("( ・_・ )?", "・_・?", MonoShapeMode.QUESTION),
        // Grupo 3: Terminal / Alerta P1 / Vitória Checkmark (30..39)
        KaomojiFace("( •̀_•́ )", "•̀_•́", MonoShapeMode.TERMINAL),
        KaomojiFace("( ▀̿Ĺ̯▀̿ )", "▀̿Ĺ̯▀̿", MonoShapeMode.TERMINAL),
        KaomojiFace("( ■_■ )", "■_■", MonoShapeMode.TERMINAL),
        KaomojiFace("( ⌐■_■ )", "⌐■_■", MonoShapeMode.TERMINAL),
        KaomojiFace("( `д´ )", "`д´", MonoShapeMode.EXCLAIM),
        KaomojiFace("( ╬ಠ益ಠ )", "ಠ益ಠ", MonoShapeMode.EXCLAIM),
        KaomojiFace("( ‾́ ◡ ‾́ )", "‾́◡‾́", MonoShapeMode.CHECKMARK),
        KaomojiFace("( ^‿^ )", "^‿^", MonoShapeMode.CHECKMARK),
        KaomojiFace("( ᵔ ᵕ ᵔ )", "ᵔᵕᵔ", MonoShapeMode.CHECKMARK),
        KaomojiFace("( ˘▽˘ )", "˘▽˘", MonoShapeMode.CHECKMARK)
    )

    fun visualStateToMode(state: BuddyVisualState): MonoShapeMode = when (state) {
        BuddyVisualState.LISTENING -> MonoShapeMode.SPIKY14
        BuddyVisualState.QUESTION -> MonoShapeMode.QUESTION
        BuddyVisualState.IDLE_STRESSED_P1 -> MonoShapeMode.EXCLAIM
        BuddyVisualState.NOTING,
        BuddyVisualState.THINKING,
        BuddyVisualState.ORGANIZING -> MonoShapeMode.TERMINAL
        BuddyVisualState.CELEBRATING -> MonoShapeMode.CHECKMARK
        else -> MonoShapeMode.OCTAGON
    }

    fun placementFor(mode: MonoShapeMode): FacePlacement = when (mode) {
        MonoShapeMode.OCTAGON -> FacePlacement(0f, 0f, 1.0f, false)
        MonoShapeMode.SPIKY14 -> FacePlacement(0f, 0f, 1.04f, false)
        MonoShapeMode.QUESTION -> FacePlacement(4f, -88f, 0.88f, false)
        MonoShapeMode.EXCLAIM -> FacePlacement(0f, -82f, 0.72f, false)
        MonoShapeMode.TERMINAL -> FacePlacement(-4f, 0f, 0.96f, true)
        MonoShapeMode.CHECKMARK -> FacePlacement(-20f, 66f, 0.68f, false)
    }

    fun displayFaceText(faceIndex: Int, mode: MonoShapeMode, isCompact: Boolean): String {
        val safeIdx = ((faceIndex % FACE_LIBRARY.size) + FACE_LIBRARY.size) % FACE_LIBRARY.size
        val item = FACE_LIBRARY[safeIdx]
        val compactMode = mode == MonoShapeMode.CHECKMARK ||
            mode == MonoShapeMode.EXCLAIM ||
            mode == MonoShapeMode.QUESTION
        return when {
            isCompact -> item.short
            compactMode && item.face.length > 9 -> "(${item.short})"
            else -> item.face
        }
    }

    fun firstIndexForMode(mode: MonoShapeMode): Int {
        return FACE_LIBRARY.indexOfFirst { it.mode == mode }.takeIf { it >= 0 } ?: 0
    }

    fun stepFaceIndex(
        currentIndex: Int,
        pattern: FacePattern,
        mode: MonoShapeMode,
        shuffleHistory: MutableList<Int> = mutableListOf()
    ): Int {
        val size = FACE_LIBRARY.size
        return when (pattern) {
            FacePattern.MARATHON -> (currentIndex + 1) % size
            FacePattern.ACOUSTIC -> {
                val pool = FACE_LIBRARY.indices.filter { FACE_LIBRARY[it].mode == MonoShapeMode.SPIKY14 }
                val pos = pool.indexOf(currentIndex)
                pool[(pos + 1) % pool.size]
            }
            FacePattern.SHUFFLE -> {
                if (shuffleHistory.isEmpty()) {
                    val fresh = FACE_LIBRARY.indices.toMutableList()
                    fresh.shuffle()
                    shuffleHistory.addAll(fresh)
                }
                var next = shuffleHistory.removeAt(shuffleHistory.lastIndex)
                if (next == currentIndex && shuffleHistory.isNotEmpty()) {
                    next = shuffleHistory.removeAt(shuffleHistory.lastIndex)
                }
                next
            }
            FacePattern.BLINK_CYCLE -> {
                val pool = FACE_LIBRARY.indices.filter { FACE_LIBRARY[it].mode == mode }
                    .ifEmpty { listOf(0) }
                val pos = pool.indexOf(currentIndex)
                pool[(pos + 1) % pool.size]
            }
        }
    }

    // Geometria idêntica ao generate_brand_assets.py e shaders/vab_vertex_buddy.agsl (espaço -256..+256)
    private val OCTAGON_PTS = listOf(
        -58f to -80f, 51.2f to -80f, 92f to -39.2f, 92f to 46f,
        58f to 80f, -51.2f to 80f, -92f to 39.2f, -92f to -46f
    )

    private val TERMINAL_PTS = listOf(
        -88f to -64f, 84f to -64f, 108f to -40f, 108f to 44f,
        88f to 64f, -84f to 64f, -108f to 40f, -108f to -44f
    )

    private val QUESTION_POLYS = listOf(
        listOf(
            -108f to -104f, -64f to -156f, 76f to -156f, 118f to -110f, 118f to -18f,
            64f to 28f, 34f to 36f, 34f to 76f, -32f to 76f, -32f to 8f,
            20f to -10f, 20f to -34f, -56f to -34f, -108f to -60f
        ),
        listOf(-33f to 108f, 33f to 108f, 33f to 160f, -33f to 160f)
    )

    private val EXCLAIM_POLYS = listOf(
        listOf(
            -68f to -156f, 68f to -156f, 82f to -142f, 48f to 50f,
            34f to 68f, -34f to 68f, -48f to 50f, -82f to -142f
        ),
        listOf(
            -24f to 104f, 24f to 104f, 36f to 116f, 36f to 144f,
            24f to 156f, -24f to 156f, -36f to 144f, -36f to 116f
        )
    )

    private val CHECK_PTS = listOf(
        -152f to -2f, -94f to -56f, -22f to 16f, 100f to -126f,
        160f to -76f, 16f to 130f, -58f to 130f
    )

    private const val SPIKY_RIN = 112.0f
    private data class SpikyVert(val dx: Float, val dy: Float, val r: Float, val outer: Boolean)

    private val SPIKY_VERTS: List<SpikyVert> by lazy {
        val spikes = 14
        val total = spikes * 2
        val rOut = 168.0f
        val seed = 0.4f
        List(total) { i ->
            val ang = (2.0 * Math.PI * i) / total - Math.PI / 2.0
            val outer = i % 2 == 0
            val r = if (outer) {
                rOut * (1.0f + 0.15f * sin(i * 1.7f + seed) + 0.08f * cos(i * 2.9f))
            } else {
                SPIKY_RIN * (0.94f + 0.06f * cos(i * 1.3f))
            }
            SpikyVert(cos(ang).toFloat(), sin(ang).toFloat(), r, outer)
        }
    }

    fun polygonVerticesSvg(
        mode: MonoShapeMode,
        timeSec: Float = 0f,
        spikeFactor: Float = 1.0f
    ): List<List<Pair<Float, Float>>> = when (mode) {
        MonoShapeMode.OCTAGON -> listOf(OCTAGON_PTS)
        MonoShapeMode.TERMINAL -> listOf(TERMINAL_PTS)
        MonoShapeMode.QUESTION -> QUESTION_POLYS
        MonoShapeMode.EXCLAIM -> EXCLAIM_POLYS
        MonoShapeMode.CHECKMARK -> listOf(CHECK_PTS)
        MonoShapeMode.SPIKY14 -> {
            val angle = 0.07f * sin(timeSec * 0.9f)
            val pulseScale = 1.0f + 0.035f * sin(timeSec * 3.0f)
            val c = cos(-angle)
            val s = sin(-angle)
            val k = spikeFactor.coerceIn(0f, 1.35f)
            val pts = SPIKY_VERTS.map { v ->
                val rr = (if (v.outer) SPIKY_RIN + (v.r - SPIKY_RIN) * k else v.r) * pulseScale
                val x = v.dx * rr
                val y = v.dy * rr
                (c * x - s * y) to (s * x + c * y)
            }
            listOf(pts)
        }
    }

    /**
     * Segmento geométrico assinatura em laranja (#E07A4B) no canto superior direito de cada forma
     * + ponto indicador para garantir acento laranja presente em todos os estados do Buddy.
     */
    fun orangeAccentSegmentSvg(
        mode: MonoShapeMode,
        timeSec: Float = 0f,
        spikeFactor: Float = 1.0f
    ): Pair<Pair<Float, Float>, Pair<Float, Float>> = when (mode) {
        MonoShapeMode.OCTAGON -> (51.2f to -80f) to (92f to -39.2f)
        MonoShapeMode.TERMINAL -> (84f to -64f) to (108f to -40f)
        MonoShapeMode.QUESTION -> (76f to -156f) to (118f to -110f)
        MonoShapeMode.EXCLAIM -> (68f to -156f) to (82f to -142f)
        MonoShapeMode.CHECKMARK -> (100f to -126f) to (160f to -76f)
        MonoShapeMode.SPIKY14 -> {
            val pts = polygonVerticesSvg(MonoShapeMode.SPIKY14, timeSec, spikeFactor).first()
            pts[3] to pts[4]
        }
    }

    /**
     * Código determinístico estável baseado na seed para identificar o aparelho nas telas de status.
     */
    fun shortSeedCode(seed: Long): String {
        return "VAB-" + abs(seed.toInt()).toString(16).uppercase().padStart(4, '0').take(4)
    }
}
