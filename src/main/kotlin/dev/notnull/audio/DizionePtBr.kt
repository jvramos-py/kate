package dev.notnull.audio

import dev.notnull.config.Config
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.text.Normalizer

/**
 * Fonemizador PT-BR portado de SemFence/dizione-ptbr (Apache-2.0) para uso com tiny-voca-ptbr.
 * Converte texto em português brasileiro para sequências `(tokens, stress)` compatíveis com `model.json`.
 */
object DizionePtBr {
    const val PAD = "<pad>"
    const val BOS = "<bos>"
    const val EOS = "<eos>"
    const val SP = "<sp>"
    const val UNK = "<unk>"

    val DEFAULT_SYMBOLS: List<String> =
        listOf(
            PAD,
            BOS,
            EOS,
            SP,
            UNK,
            ",",
            ".",
            "?",
            "!",
            ";",
            ":",
            "\"",
            "'",
            "(",
            ")",
            "—",
            "…",
            "p",
            "b",
            "t",
            "d",
            "k",
            "ɡ",
            "f",
            "v",
            "s",
            "z",
            "ʃ",
            "ʒ",
            "x",
            "m",
            "n",
            "ɲ",
            "l",
            "ʎ",
            "ɾ",
            "tʃ",
            "dʒ",
            "j",
            "w",
            "j̃",
            "w̃",
            "a",
            "ɐ",
            "e",
            "ɛ",
            "i",
            "o",
            "ɔ",
            "u",
            "ɐ̃",
            "ẽ",
            "ĩ",
            "õ",
            "ũ",
        )

    private val PUNCTUATION_SET = setOf(",", ".", "?", "!", ";", ":", "\"", "'", "(", ")", "—", "…")
    private val NO_SPACE_BEFORE_OPEN_PUNCT = setOf("(", "\"", "'")

    data class PhoneStress(
        val phone: String,
        val stress: Int,
    )

    data class PhonemeResult(
        val tokens: LongArray,
        val stress: LongArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is PhonemeResult) return false
            return tokens.contentEquals(other.tokens) && stress.contentEquals(other.stress)
        }

        override fun hashCode(): Int = 31 * tokens.contentHashCode() + stress.contentHashCode()
    }

    private val UNITS =
        listOf(
            "zero",
            "um",
            "dois",
            "três",
            "quatro",
            "cinco",
            "seis",
            "sete",
            "oito",
            "nove",
            "dez",
            "onze",
            "doze",
            "treze",
            "quatorze",
            "quinze",
            "dezesseis",
            "dezessete",
            "dezoito",
            "dezenove",
        )
    private val TENS =
        listOf(
            "",
            "",
            "vinte",
            "trinta",
            "quarenta",
            "cinquenta",
            "sessenta",
            "setenta",
            "oitenta",
            "noventa",
        )
    private val HUNDREDS =
        listOf(
            "",
            "cento",
            "duzentos",
            "trezentos",
            "quatrocentos",
            "quinhentos",
            "seiscentos",
            "setecentos",
            "oitocentos",
            "novecentos",
        )
    private val FEM = mapOf("um" to "uma", "dois" to "duas")
    private val FEMININE_NOUNS =
        "horas?|semanas?|vez|vezes|pessoas?|casas?|coisas?|mulheres|mulher|meninas?|cadeiras?|páginas?|partes?|crianças?|famílias?|aulas?"
    private val MONTHS =
        listOf(
            "janeiro",
            "fevereiro",
            "março",
            "abril",
            "maio",
            "junho",
            "julho",
            "agosto",
            "setembro",
            "outubro",
            "novembro",
            "dezembro",
        )
    private val ORD_M =
        mapOf(
            1 to "primeiro",
            2 to "segundo",
            3 to "terceiro",
            4 to "quarto",
            5 to "quinto",
            6 to "sexto",
            7 to "sétimo",
            8 to "oitavo",
            9 to "nono",
            10 to "décimo",
            20 to "vigésimo",
            30 to "trigésimo",
            40 to "quadragésimo",
            50 to "quinquagésimo",
            60 to "sexagésimo",
            70 to "septuagésimo",
            80 to "octogésimo",
            90 to "nonagésimo",
            100 to "centésimo",
        )
    private val ABBREVIATIONS =
        mapOf(
            "dr" to "doutor",
            "dra" to "doutora",
            "sr" to "senhor",
            "sra" to "senhora",
            "srta" to "senhorita",
            "prof" to "professor",
            "profa" to "professora",
            "av" to "avenida",
            "tel" to "telefone",
            "etc" to "etcétera",
            "obs" to "observação",
            "vc" to "você",
            "vcs" to "vocês",
            "pq" to "porque",
            "tb" to "também",
            "tbm" to "também",
            "blz" to "beleza",
            "msg" to "mensagem",
            "obg" to "obrigado",
            "td" to "tudo",
            "hj" to "hoje",
            "q" to "que",
            "ñ" to "não",
        )

    private val FUNCTION_WORDS =
        setOf(
            "o",
            "a",
            "os",
            "as",
            "um",
            "uma",
            "uns",
            "umas",
            "e",
            "de",
            "da",
            "do",
            "das",
            "dos",
            "em",
            "no",
            "na",
            "nos",
            "nas",
            "ao",
            "aos",
            "à",
            "às",
            "por",
            "pelo",
            "pela",
            "pelos",
            "pelas",
            "com",
            "sem",
            "para",
            "pra",
            "pro",
            "que",
            "se",
            "me",
            "te",
            "lhe",
            "lhes",
            "vos",
            "mas",
            "ou",
            "já",
        )
    private val LETTER_NAMES =
        mapOf(
            'a' to "a",
            'b' to "bê",
            'c' to "cê",
            'd' to "dê",
            'e' to "é",
            'f' to "éfi",
            'g' to "gê",
            'h' to "agá",
            'i' to "i",
            'j' to "jota",
            'k' to "cá",
            'l' to "éli",
            'm' to "ême",
            'n' to "êni",
            'o' to "ó",
            'p' to "pê",
            'q' to "quê",
            'r' to "érri",
            's' to "ésse",
            't' to "tê",
            'u' to "u",
            'v' to "vê",
            'w' to "dáblio",
            'x' to "xis",
            'y' to "ípsilon",
            'z' to "zê",
        )
    private val SPELLED = setOf("ia", "ti", "tv", "pc", "rg", "ui", "ux", "ai", "ue", "eua")
    private val AS_WORD =
        setOf(
            "onu",
            "otan",
            "nasa",
            "fifa",
            "unesco",
            "unicef",
            "pix",
            "enem",
            "sus",
            "cep",
            "detran",
            "ibama",
            "inmetro",
            "sebrae",
            "senai",
            "sesc",
            "sesi",
            "usp",
            "unicamp",
            "embrapa",
            "anatel",
            "anvisa",
            "aneel",
            "inpe",
            "opep",
            "ok",
        )

    private val MONEY_REGEX = Regex("""R\$\s*(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d{1,2}))?""")
    private val PERCENT_REGEX = Regex("""(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d+))?\s*%""")
    private val DATE_REGEX = Regex("""\b(\d{1,2})/(\d{1,2})(?:/(\d{4}|\d{2}))?\b""")
    private val TIME_REGEX = Regex("""\b(\d{1,2})[h:](\d{2})?(?!\d)""")
    private val ORDINAL_REGEX = Regex("""\b(\d+)\s?([ºª])""")
    private val DECIMAL_REGEX = Regex("""(\d{1,3}(?:\.\d{3})+|\d+),(\d+)""")
    private val FEM_NOUN_REGEX = Regex("""\b(\d{1,3}(?:\.\d{3})*|\d+)(\s+)($FEMININE_NOUNS)\b""")
    private val INT_REGEX = Regex("""\d{1,3}(?:\.\d{3})+|\d+""")
    private val ABBR_REGEX = Regex("""\b([A-Za-zñ]{1,5})\b\.?""")
    private val CAPS_RUNS_REGEX = Regex("""[A-Z]{2,}(?![a-z])|[A-Z]?[a-z]+|[A-Z]""")
    private val ACRONYM_PLURAL_REGEX = Regex("""[A-Z]{2,5}s""")
    private val TOKEN_REGEX = Regex("""[a-záàâãéêíóôõúüç]+(?:-[a-záàâãéêíóôõúüç]+)*|[,.;:?!…—"'\(\)]|\s+|\S""", RegexOption.IGNORE_CASE)
    private val WORD_START_REGEX = Regex("""[a-záàâãéêíóôõúüç]""", RegexOption.IGNORE_CASE)
    private val VOWEL_PRESENCE_REGEX = Regex("""[aeiouáàâãéêíóôõú]""")
    private val STRESS_HIATUS_ENDING_REGEX = Regex("""(ia|io|ie|ua|ue|uo)(s|m)?$""")
    private val PAROXYTONE_ENDING_REGEX = Regex("""(a|e|o|as|es|os|am|em|ens)$""")

    private val PUNCT_MAP =
        mapOf(
            '“' to '"',
            '”' to '"',
            '‘' to '\'',
            '’' to '\'',
            '–' to '—',
            '-' to '—',
            '[' to '(',
            ']' to ')',
            '…' to '…',
            '«' to '"',
            '»' to '"',
        )

    private const val VOWELS = "aeiouáàâãéêíóôõúü"
    private val ACCENT = setOf('á', 'à', 'â', 'é', 'ê', 'í', 'ó', 'ô', 'ú')
    private val STRONG = setOf('a', 'e', 'o', 'á', 'à', 'â', 'ã', 'é', 'ê', 'ó', 'ô', 'õ')
    private val NASAL_OF = mapOf('a' to "ɐ̃", 'e' to "ẽ", 'i' to "ĩ", 'o' to "õ", 'u' to "ũ")
    private val STOPS = setOf("p", "b", "d", "ɡ", "t", "k")
    private val NOT_AFTER_STOP =
        setOf("l", "ɾ", "w", "j", "a", "e", "i", "o", "u", "ɐ", "ɛ", "ɔ", "ɐ̃", "ẽ", "ĩ", "õ", "ũ", "w̃", "j̃")

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedDataDir: String? = null

    @Volatile
    private var cachedLexicon: Map<String, List<PhoneStress>>? = null

    @Volatile
    private var cachedOpenTable: Map<String, String>? = null

    private val dataLock = Any()

    private fun openDataStream(
        fileName: String,
        modelDir: String = Config.tinyVocaModelDir,
    ): InputStream? {
        val candidates =
            listOf(
                Path.of(modelDir, fileName),
                Path.of(modelDir, "data", fileName),
                Path.of(modelDir, "onnx", fileName),
                Path.of("src/main/resources/dizione", fileName),
            )
        for (path in candidates) {
            if (Files.isRegularFile(path)) {
                return Files.newInputStream(path)
            }
        }
        return DizionePtBr::class.java.getResourceAsStream("/dizione/$fileName")
    }

    private fun ensureDataLoaded(modelDir: String = Config.tinyVocaModelDir) {
        if (cachedLexicon != null && cachedOpenTable != null && cachedDataDir == modelDir) return
        synchronized(dataLock) {
            if (cachedLexicon != null && cachedOpenTable != null && cachedDataDir == modelDir) return
            cachedLexicon = loadLexicon(modelDir)
            cachedOpenTable = loadOpenTable(modelDir)
            cachedDataDir = modelDir
        }
    }

    private fun loadLexicon(modelDir: String): Map<String, List<PhoneStress>> {
        val map = HashMap<String, List<PhoneStress>>(34_000)
        val stream = openDataStream("lexicon.tsv", modelDir) ?: return emptyMap()
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val word = line.substring(0, tab)
                val phonesRaw = line.substring(tab + 1).trim()
                if (phonesRaw.isEmpty()) continue
                val phones =
                    phonesRaw.split(' ').mapNotNull { tok ->
                        if (tok.isEmpty()) {
                            null
                        } else if (tok.startsWith("ˈ")) {
                            PhoneStress(tok.substring(1), 1)
                        } else {
                            PhoneStress(tok, 0)
                        }
                    }
                map[word] = phones
            }
        }
        return map
    }

    private fun loadOpenTable(modelDir: String): Map<String, String> {
        val stream = openDataStream("open_table.json", modelDir) ?: return emptyMap()
        return runCatching {
            val raw = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            json.decodeFromString<Map<String, String>>(raw)
        }.getOrDefault(emptyMap())
    }

    fun ensureTerminalPunctuation(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return trimmed
        val last = trimmed.last()
        return if (last == '.' || last == '!' || last == '?' || last == '…') trimmed else "$trimmed."
    }

    fun normalize(text: String): String {
        var t = text
        t =
            MONEY_REGEX.replace(t) { m ->
                val whole = m.groupValues[1].replace(".", "").toLongOrNull() ?: 0L
                val centsRaw =
                    m.groupValues[2]
                        .ifEmpty { "0" }
                        .padEnd(2, '0')
                        .take(2)
                val cents = centsRaw.toLongOrNull() ?: 0L
                val parts = mutableListOf<String>()
                if (whole > 0L) {
                    parts += "${numberToWords(whole)} ${if (whole == 1L) "real" else "reais"}"
                }
                if (cents > 0L) {
                    parts += "${numberToWords(cents)} ${if (cents == 1L) "centavo" else "centavos"}"
                }
                parts.joinToString(" e ").ifEmpty { "zero reais" }
            }
        t =
            PERCENT_REGEX.replace(t) { m ->
                val whole = m.groupValues[1].replace(".", "").toLongOrNull() ?: 0L
                val frac = m.groupValues[2]
                val base = numberToWords(whole)
                if (frac.isNotEmpty()) "$base vírgula ${decimalToWords(frac)} por cento" else "$base por cento"
            }
        t =
            DATE_REGEX.replace(t) { m ->
                val d = m.groupValues[1].toIntOrNull() ?: 0
                val mo = m.groupValues[2].toIntOrNull() ?: 0
                if (d !in 1..31 || mo !in 1..12) {
                    m.value
                } else {
                    val day = if (d == 1) "primeiro" else numberToWords(d.toLong())
                    val base = "$day de ${MONTHS[mo - 1]}"
                    val yRaw = m.groupValues[3]
                    if (yRaw.isNotEmpty()) {
                        val yParsed = yRaw.toIntOrNull() ?: 0
                        val y = if (yParsed < 100) yParsed + 2000 else yParsed
                        "$base de ${numberToWords(y.toLong())}"
                    } else {
                        base
                    }
                }
            }
        t =
            TIME_REGEX.replace(t) { m ->
                val h = m.groupValues[1].toIntOrNull() ?: 99
                val mi = m.groupValues[2].toIntOrNull() ?: 0
                if (h > 24 || mi > 59) {
                    m.value
                } else {
                    val out = "${numberToWords(h.toLong(), fem = true)} ${if (h == 1) "hora" else "horas"}"
                    if (mi > 0) {
                        "$out e ${numberToWords(mi.toLong())} ${if (mi == 1) "minuto" else "minutos"}"
                    } else {
                        out
                    }
                }
            }
        t =
            ORDINAL_REGEX.replace(t) { m ->
                val n = m.groupValues[1].toIntOrNull() ?: 0
                val fem = m.groupValues[2] == "ª" || m.groupValues[2] == "a"
                val w =
                    when {
                        n in ORD_M -> {
                            ORD_M.getValue(n)
                        }

                        n in 11..99 && n % 10 != 0 && (n / 10 * 10) in ORD_M && (n % 10) in ORD_M -> {
                            "${ORD_M.getValue(n / 10 * 10)} ${ORD_M.getValue(n % 10)}"
                        }

                        else -> {
                            null
                        }
                    }
                if (w == null) {
                    m.value
                } else if (fem) {
                    w.split(' ').joinToString(" ") { part ->
                        if (part.endsWith("o")) part.dropLast(1) + "a" else part
                    }
                } else {
                    w
                }
            }
        t =
            DECIMAL_REGEX.replace(t) { m ->
                val whole = m.groupValues[1].replace(".", "").toLongOrNull() ?: 0L
                val frac = m.groupValues[2]
                "${numberToWords(whole)} vírgula ${decimalToWords(frac)}"
            }
        t =
            FEM_NOUN_REGEX.replace(t) { m ->
                val num = m.groupValues[1].replace(".", "").toLongOrNull() ?: 0L
                numberToWords(num, fem = true) + m.groupValues[2] + m.groupValues[3]
            }
        t =
            INT_REGEX.replace(t) { m ->
                val num = m.value.replace(".", "").toLongOrNull()
                if (num != null) numberToWords(num) else m.value
            }
        t =
            ABBR_REGEX.replace(t) { m ->
                val raw = m.groupValues[1]
                val rep = ABBREVIATIONS[raw.lowercase()] ?: return@replace m.value
                if (raw.first().isUpperCase() && raw.length > 1) {
                    rep.replaceFirstChar { it.uppercaseChar() }
                } else {
                    rep
                }
            }
        return t.replace(Regex("[ \\t]+"), " ").trim()
    }

    fun numberToWords(
        n: Long,
        fem: Boolean = false,
    ): String {
        if (n < 0L) return "menos ${numberToWords(-n, fem)}"
        if (n == 0L) return "zero"
        if (n >= 1_000_000_000_000L) {
            return n.toString().map { numberToWords((it - '0').toLong()) }.joinToString(" ")
        }
        val scales =
            listOf(
                Triple(1_000_000_000L, "bilhão", "bilhões"),
                Triple(1_000_000L, "milhão", "milhões"),
                Triple(1_000L, "mil", "mil"),
            )
        val parts = mutableListOf<Pair<String, Long>>()
        var rest = n
        for ((value, sing, plur) in scales) {
            val g = rest / value
            rest %= value
            if (g > 0L) {
                if (value == 1_000L) {
                    val txt = if (g == 1L) "mil" else "${applyFem(below1000(g.toInt()), fem)} mil"
                    parts += txt to g
                } else {
                    parts += "${below1000(g.toInt())} ${if (g == 1L) sing else plur}" to g
                }
            }
        }
        if (rest > 0L) {
            parts += applyFem(below1000(rest.toInt()), fem) to rest
        }
        val sb = StringBuilder(parts[0].first)
        for (i in 1 until parts.size) {
            val (txt, g) = parts[i]
            val last = i == parts.size - 1
            sb.append(if (last && (g < 100L || g % 100L == 0L)) " e " else " ").append(txt)
        }
        return sb.toString()
    }

    private fun applyFem(
        words: String,
        fem: Boolean,
    ): String {
        if (!fem) return words
        return words.split(' ').joinToString(" ") { w ->
            val mapped = FEM[w] ?: w
            if (mapped.endsWith("entos") && mapped != "cento") {
                mapped.dropLast(2) + "as"
            } else {
                mapped
            }
        }
    }

    private fun below1000(n: Int): String {
        if (n < 20) return UNITS[n]
        if (n < 100) {
            val t = n / 10
            val u = n % 10
            return TENS[t] + if (u > 0) " e ${UNITS[u]}" else ""
        }
        if (n == 100) return "cem"
        val h = n / 100
        val r = n % 100
        return HUNDREDS[h] + if (r > 0) " e ${below1000(r)}" else ""
    }

    private fun decimalToWords(frac: String): String {
        if (frac.startsWith("0") || frac.length > 3) {
            return frac.map { numberToWords((it - '0').toLong()) }.joinToString(" ")
        }
        return numberToWords(frac.toLongOrNull() ?: 0L)
    }

    fun phonemize(
        text: String,
        symbols: List<String> = DEFAULT_SYMBOLS,
        modelDir: String = Config.tinyVocaModelDir,
    ): PhonemeResult {
        ensureDataLoaded(modelDir)
        val idBySymbol = HashMap<String, Long>(symbols.size * 2)
        symbols.forEachIndexed { index, sym -> idBySymbol[sym] = index.toLong() }
        val unkId = idBySymbol[UNK] ?: 4L
        val bosId = idBySymbol[BOS] ?: 1L
        val eosId = idBySymbol[EOS] ?: 2L
        val spId = idBySymbol[SP] ?: 3L

        val normalized = normalize(ensureTerminalPunctuation(text))
        val cleaned =
            buildString(normalized.length) {
                for (ch in normalized) {
                    append(PUNCT_MAP[ch] ?: ch)
                }
            }

        val tokenList = mutableListOf<Long>()
        val stressList = mutableListOf<Long>()
        tokenList += bosId
        stressList += 0L

        var pendingSpace = false
        for (match in TOKEN_REGEX.findAll(cleaned)) {
            val tok = match.value
            if (tok.isBlank()) {
                pendingSpace = tokenList.size > 1
                continue
            }
            if (WORD_START_REGEX.containsMatchIn(tok)) {
                if (pendingSpace) {
                    tokenList += spId
                    stressList += 0L
                }
                pendingSpace = false
                for (ps in pronounce(tok)) {
                    tokenList += idBySymbol[ps.phone] ?: unkId
                    stressList += ps.stress.toLong()
                }
            } else if (tok in PUNCTUATION_SET) {
                tokenList += idBySymbol[tok] ?: unkId
                stressList += 0L
                if (tok in NO_SPACE_BEFORE_OPEN_PUNCT) {
                    pendingSpace = false
                }
            }
        }

        tokenList += eosId
        stressList += 0L

        return PhonemeResult(
            tokens = tokenList.toLongArray(),
            stress = stressList.toLongArray(),
        )
    }

    fun pronounce(word: String): List<PhoneStress> {
        val nfc = Normalizer.normalize(word, Normalizer.Form.NFC)
        val w = nfc.lowercase()
        val lex = cachedLexicon ?: emptyMap()

        val isAsciiAlpha = nfc.all { it in 'A'..'Z' || it in 'a'..'z' }
        val isAllUpper = isAsciiAlpha && nfc.isNotEmpty() && nfc.all { it in 'A'..'Z' }
        if (isAllUpper && nfc.length in 2..5 && w !in AS_WORD && (w in SPELLED || w !in lex)) {
            return spell(w)
        }
        if (ACRONYM_PLURAL_REGEX.matches(nfc) && nfc.dropLast(1).lowercase() !in AS_WORD) {
            return spell(nfc.dropLast(1).lowercase()) + PhoneStress("s", 0)
        }
        if (w !in lex && isAsciiAlpha && Regex("[A-Z]{2}").containsMatchIn(nfc) && Regex("[a-z]").containsMatchIn(nfc)) {
            val out = mutableListOf<PhoneStress>()
            for (part in CAPS_RUNS_REGEX.findAll(nfc)) {
                out += pronounce(part.value)
            }
            return out
        }
        lex[w]?.let { entry ->
            return if (w in FUNCTION_WORDS) entry.map { it.copy(stress = 0) } else entry
        }
        if (!VOWEL_PRESENCE_REGEX.containsMatchIn(w) && w.length > 1 && w.all { it.isLetter() }) {
            return spell(w)
        }
        if ('-' in w) {
            val out = mutableListOf<PhoneStress>()
            for (part in w.split('-')) {
                if (part.isNotEmpty()) out += pronounce(part)
            }
            return out
        }
        val ph = phonemizeWordByRules(w)
        return if (w in FUNCTION_WORDS) ph.map { it.copy(stress = 0) } else ph
    }

    private fun spell(w: String): List<PhoneStress> {
        val out = mutableListOf<PhoneStress>()
        for (c in w) {
            out += pronounce(LETTER_NAMES[c] ?: c.toString())
        }
        val lastStressed = out.indexOfLast { it.stress != 0 }
        return out.mapIndexed { idx, ps -> ps.copy(stress = if (idx == lastStressed) 1 else 0) }
    }

    private data class UnitToken(
        val kind: Char,
        val g: String,
        val start: Int,
    )

    private fun splitVowelRun(run: String): List<String> {
        val out = mutableListOf<String>()
        var cur = run[0].toString()
        for (i in 1 until run.length) {
            val c = run[i]
            val p = cur.last()
            val hiatus =
                (p in STRONG && c in STRONG && !(p in "ãõ" && c in "oe")) ||
                    c == 'í' ||
                    c == 'ú' ||
                    p == 'í' ||
                    p == 'ú'
            if (hiatus) {
                out += cur
                cur = c.toString()
            } else {
                cur += c
            }
        }
        out += cur
        return out
    }

    private fun buildUnits(w: String): List<UnitToken> {
        val n = w.length
        var i = 0
        val out = mutableListOf<UnitToken>()
        while (i < n) {
            val c = w[i]
            if (c == 'ü') {
                out += UnitToken('C', "uw", i)
                i++
                continue
            }
            if (c in VOWELS) {
                var j = i
                while (j < n && w[j] in VOWELS && w[j] != 'ü') j++
                var pos = i
                for (piece in splitVowelRun(w.substring(i, j))) {
                    out += UnitToken('V', piece, pos)
                    pos += piece.length
                }
                i = j
                continue
            }
            if (i + 1 < n) {
                val two = w.substring(i, i + 2)
                if (two in setOf("ch", "lh", "nh", "rr", "ss", "sç", "xc")) {
                    out += UnitToken('C', two, i)
                    i += 2
                    continue
                }
                if (two == "sc" && i + 2 < n && w[i + 2] in "eéêií") {
                    out += UnitToken('C', "sc", i)
                    i += 2
                    continue
                }
                if ((c == 'q' || c == 'g') && w[i + 1] == 'u' && i + 2 < n) {
                    val nxt = w[i + 2]
                    if (nxt in "eéêií") {
                        out += UnitToken('C', "${c}_", i)
                        i += 2
                        continue
                    }
                    if (nxt in "aáâãoóôõ") {
                        out += UnitToken('C', c.toString(), i)
                        out += UnitToken('C', "uw", i + 1)
                        i += 2
                        continue
                    }
                }
            }
            out += UnitToken('C', c.toString(), i)
            i++
        }
        return out
    }

    private fun stressNucleus(
        nuclei: List<String>,
        word: String,
    ): Int {
        if (nuclei.size == 1) return 0
        nuclei.forEachIndexed { k, nu ->
            if (nu.any { it in ACCENT }) return k
        }
        if (nuclei.last() in setOf("ia", "io", "ie", "ua", "ue", "uo") &&
            STRESS_HIATUS_ENDING_REGEX.containsMatchIn(word) &&
            word.none { it == 'ã' || it == 'õ' }
        ) {
            return nuclei.size - 1
        }
        nuclei.forEachIndexed { k, nu ->
            if (nu.any { it == 'ã' || it == 'õ' }) return k
        }
        return if (PAROXYTONE_ENDING_REGEX.containsMatchIn(word)) nuclei.size - 2 else nuclei.size - 1
    }

    private fun stressedLetterIndex(nu: String): Int {
        nu.forEachIndexed { idx, c ->
            if (c in ACCENT || c == 'ã' || c == 'õ') return idx
        }
        return 0
    }

    private fun openOrClose(
        vowel: Char,
        word: String,
        after: Int,
    ): String {
        val table = cachedOpenTable ?: emptyMap()
        val tail = if (after <= word.length) word.substring(after) else ""
        for (len in 3 downTo 0) {
            val prefix = if (tail.length >= len) tail.substring(0, len) else tail
            val key = "$vowel|$prefix"
            table[key]?.let { return it }
        }
        return "close"
    }

    private fun phonemizeWordByRules(word: String): List<PhoneStress> {
        val w = Normalizer.normalize(word.lowercase().trim(), Normalizer.Form.NFC)
        if ('-' in w) {
            val out = mutableListOf<PhoneStress>()
            for (part in w.split('-')) {
                if (part.isNotEmpty()) out += phonemizeWordByRules(part)
            }
            return out
        }
        val units = buildUnits(w)
        val vidx = units.indices.filter { units[it].kind == 'V' }
        if (vidx.isEmpty()) {
            return w.map { PhoneStress(it.toString(), 0) }
        }
        val nuclei = vidx.map { units[it].g }
        val st = stressNucleus(nuclei, w)
        val stressedUnit = vidx[st]
        val lastV = vidx.last()
        val nUnits = units.size

        val ph = mutableListOf<Triple<String, Int, Int>>()

        fun put(
            p: String,
            s: Int = 0,
            k: Int = -1,
        ) {
            ph += Triple(p, s, k)
        }

        var k = 0
        while (k < nUnits) {
            val u = units[k]
            if (u.kind == 'V') {
                val letters = u.g
                val isStressed = k == stressedUnit
                val tail = units.subList(k + 1, nUnits)
                val wordFinal = k == lastV && tail.all { it.kind == 'C' && it.g == "s" }
                val pre = vidx.indexOf(k) < st
                if (letters in setOf("ão", "ãe", "õe", "ãi")) {
                    val first = if (letters == "õe") "õ" else "ɐ̃"
                    put(first, if (isStressed) 1 else 0, k)
                    put(if (letters == "ão") "w̃" else "j̃", 0, k)
                    k++
                    continue
                }
                val nasalNh = tail.isNotEmpty() && tail[0].kind == 'C' && tail[0].g == "nh"
                val beforeNasalV =
                    tail.isNotEmpty() &&
                        tail[0].kind == 'C' &&
                        tail[0].g in setOf("m", "n") &&
                        k + 2 < nUnits &&
                        units[k + 2].kind == 'V'
                var nasal =
                    if (tail.isNotEmpty() && tail[0].kind == 'C' && tail[0].g in setOf("m", "n")) {
                        val after = if (k + 2 < nUnits) units[k + 2] else null
                        after == null || after.kind == 'C'
                    } else {
                        false
                    }
                nasal = nasal || nasalNh
                val initialEs =
                    k == 0 &&
                        tail.isNotEmpty() &&
                        tail[0].kind == 'C' &&
                        tail[0].g in setOf("s", "x") &&
                        k + 2 < nUnits &&
                        units[k + 2].kind == 'C'
                val sl = stressedLetterIndex(letters)
                for (ci in letters.indices) {
                    val c = letters[ci]
                    val lastLetter = ci == letters.length - 1
                    if (ci > 0 && (c == 'i' || c == 'u')) {
                        put(if (c == 'i') "j" else "w", 0, k)
                        continue
                    }
                    if (ci == 0 && c == 'i' && letters.length == 2 && letters[1] in "aeo" && !isStressed && !pre) {
                        put("j", 0, k)
                        continue
                    }
                    val s = if (isStressed && ci == sl) 1 else 0
                    val base = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0]
                    val fin = wordFinal && lastLetter
                    var p =
                        when {
                            c == 'ã' -> {
                                "ɐ̃"
                            }

                            c == 'õ' -> {
                                "õ"
                            }

                            base == 'a' -> {
                                if ((fin && s == 0) || (s == 1 && beforeNasalV && lastLetter)) "ɐ" else "a"
                            }

                            base == 'e' -> {
                                when {
                                    c == 'é' -> "ɛ"
                                    c == 'ê' -> "e"
                                    s == 1 -> if (openOrClose('e', w, u.start + ci + 1) == "open") "ɛ" else "e"
                                    fin || initialEs -> "i"
                                    else -> "e"
                                }
                            }

                            base == 'o' -> {
                                when {
                                    c == 'ó' -> "ɔ"
                                    c == 'ô' -> "o"
                                    s == 1 -> if (openOrClose('o', w, u.start + ci + 1) == "open") "ɔ" else "o"
                                    fin -> "u"
                                    else -> "o"
                                }
                            }

                            else -> {
                                base.toString()
                            }
                        }
                    if (nasal && lastLetter && base in NASAL_OF && c != 'ã' && c != 'õ') {
                        p = NASAL_OF.getValue(base)
                    }
                    put(p, s, k)
                }
                if (nasalNh) {
                    put("j̃", 0, k)
                    k += 2
                    continue
                }
                if (nasal) {
                    val tailAfter = units.subList(k + 2, nUnits).joinToString("") { it.g }
                    if (letters.endsWith("e") && tailAfter in setOf("", "s")) {
                        put("j̃", 0, k)
                    } else if (letters.endsWith("a") && tailAfter.isEmpty() && !isStressed) {
                        put("w̃", 0, k)
                    }
                    k += 2
                    continue
                }
                k++
                continue
            }

            val prevU = if (k > 0) units[k - 1] else null
            val nextU = if (k + 1 < nUnits) units[k + 1] else null
            val prevV = prevU != null && prevU.kind == 'V'
            val nextV = nextU != null && nextU.kind == 'V'
            val nl = nextU?.g?.firstOrNull() ?: '\u0000'
            when (val c = u.g) {
                "uw" -> {
                    put("w", 0, k)
                }

                "h" -> {
                    Unit
                }

                "ch" -> {
                    put("ʃ", 0, k)
                }

                "lh" -> {
                    put("ʎ", 0, k)
                }

                "nh" -> {
                    put("ɲ", 0, k)
                }

                "rr" -> {
                    put("x", 0, k)
                }

                "ss", "sç", "ç", "sc", "xc" -> {
                    put("s", 0, k)
                }

                "q", "q_" -> {
                    put("k", 0, k)
                }

                "g_" -> {
                    put("ɡ", 0, k)
                }

                "c" -> {
                    put(if (nextV && nl in "eéêií") "s" else "k", 0, k)
                }

                "g" -> {
                    put(if (nextV && nl in "eéêií") "ʒ" else "ɡ", 0, k)
                }

                "j" -> {
                    put("ʒ", 0, k)
                }

                "l" -> {
                    put(if (nextV) "l" else "w", 0, k)
                }

                "r" -> {
                    when {
                        prevU == null || (prevU.kind == 'C' && prevU.g in setOf("n", "l", "s")) -> put("x", 0, k)
                        nextV -> put("ɾ", 0, k)
                        else -> put("x", 0, k)
                    }
                }

                "s" -> {
                    when {
                        prevV && nextV -> {
                            put("z", 0, k)
                        }

                        nextU != null && nextU.kind == 'C' && nl in "bdgvzjlmnr" && nextU.g !in setOf("nh", "lh") -> {
                            put("z", 0, k)
                        }

                        else -> {
                            put("s", 0, k)
                        }
                    }
                }

                "z" -> {
                    put(if (nextU == null) "s" else "z", 0, k)
                }

                "x" -> {
                    when {
                        prevU == null -> {
                            put("ʃ", 0, k)
                        }

                        prevU.kind == 'V' && prevU.g == "e" -> {
                            when {
                                !nextV -> {
                                    put("s", 0, k)
                                }

                                k == 1 || w.startsWith("inex") || w.startsWith("hex") -> {
                                    put("z", 0, k)
                                }

                                else -> {
                                    put("k", 0, k)
                                    put("s", 0, k)
                                }
                            }
                        }

                        else -> {
                            put("ʃ", 0, k)
                        }
                    }
                }

                "y" -> {
                    put("i", 0, k)
                }

                else -> {
                    put(c, 0, k)
                }
            }
            k++
        }

        val epenthetic = mutableListOf<Triple<String, Int, Int>>()
        for (idx in ph.indices) {
            val cur = ph[idx]
            epenthetic += cur
            val nxt = if (idx + 1 < ph.size) ph[idx + 1] else null
            if (nxt != null &&
                cur.first in STOPS &&
                nxt.third != cur.third &&
                nxt.first !in NOT_AFTER_STOP &&
                nxt.third >= 0 &&
                units[nxt.third].g != "x"
            ) {
                epenthetic += Triple("i", 0, cur.third)
            }
        }

        return epenthetic.mapIndexed { idx, (phone, stress, _) ->
            val nxt = if (idx + 1 < epenthetic.size) epenthetic[idx + 1].first else ""
            val palatalized =
                when {
                    phone == "t" && (nxt == "i" || nxt == "ĩ") -> "tʃ"
                    phone == "d" && (nxt == "i" || nxt == "ĩ") -> "dʒ"
                    else -> phone
                }
            PhoneStress(palatalized, stress)
        }
    }
}
