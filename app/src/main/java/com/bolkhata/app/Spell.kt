package com.bolkhata.app

/**
 * Misspelt words put right, for a message the app did not understand: "khta dikhaoo" is read as "khata dikhao". The
 * known words are every word list of the app's own readers (taken from them directly, so a word added there is known
 * here too). A word is only changed when it is clearly one known word: the same consonants in the same order, one
 * letter off (two in a long word), and no other known word of another meaning just as near. Everyday words are words
 * themselves ("baat" is not "bata"), and talk is never made into a look-up or an entry: a word becomes a money or look-up
 * word only in a message with a number or another such word.
 */
object Spell {
    /**
     * Everyday words one letter from a word of the readers, that are words themselves: "baat" (not "bata": tell), "karachi"
     * (not "karcha"), "mode" (not "made"), "hath" (not "hata": delete). Never put right, and no other word is put right into one.
     */
    private val everyday = setOf(
        "baat", "baatein", "batein", "batata", "batati", "batate", "sunao", "wah", "waah", "kamaal", "kamal", "khairiyat", "khairiat",
        "khayal", "chaal", "kehna", "manana", "bura", "buri", "ghatiya", "pakka", "insaan", "very", "later", "full", "short", "met",
        "thak", "thaka", "thaki", "bhar", "neend", "paida", "paya", "parhta", "parhte", "parhti", "parhi", "parha", "likha", "likhi", "karun",
        "raho", "piyo", "aayegi", "aati", "aate", "banate", "dila", "doon", "uthaya", "uthana", "chalana", "chalao", "lautao",
        "chahta", "chahti", "chahte", "khul", "kholi", "bol", "leni", "deni", "dalni", "daalni", "pad", "dosti", "dosto", "bete",
        "behnein", "tumhari", "naukri", "karachi", "abadi", "eid", "son", "shab", "mehngai", "barabar", "band", "mode", "theme",
        "bell", "movie", "tile", "ret", "sariya", "inaam", "hath", "bad", "bare", "bore", "minus", "ache", "kitab", "kitaab",
        "dikhata", "dikhati", "dikhate"
    )

    /** Whether [word] is an everyday word ("baat", "kamaal"), never another word misspelt. */
    fun isEveryday(word: String) = word.lowercase() in everyday

    /** Every known spelling, with the lists it is in (words sharing a list mean the same kind of thing). */
    private val known: Map<String, Set<String>> by lazy {
        val out = HashMap<String, MutableSet<String>>()
        fun put(w: String, list: String) { out.getOrPut(w) { HashSet() }.add(list) }
        fun fields(o: Any) = o.javaClass.declaredFields.mapNotNull { f -> runCatching { f.isAccessible = true; f.name to (f.get(o) ?: f.get(null)) }.getOrNull() }
        listOf(LocalAsk, LocalAdd, LocalEdit, LocalAgent, NativeChatEngine, Normalizer, NumberWords, Parser).forEach { reader ->
            fields(reader).forEach { (name, value) ->
                val list = reader.javaClass.simpleName + "." + name
                when (value) {
                    is Set<*> -> value.filterIsInstance<String>().forEach { put(it, list) }
                    // A map of spellings to their plain form (or number): all spellings of one form are one list.
                    is Map<*, *> -> value.forEach { (k, v) ->
                        if (k is String && v is String) { put(k, "$list=$v"); put(v, "$list=$v") }
                        else if (k is String && v is Number) put(k, "$list=$v")
                    }
                    // Parser's things: each thing's own spellings are one list.
                    is List<*> -> value.forEachIndexed { i, rule ->
                        if (rule is String) put(rule, list)
                        else if (rule != null) fields(rule).forEach { (_, keys) -> if (keys is List<*>) keys.filterIsInstance<String>().forEach { put(it, "$list#$i") } }
                    }
                }
            }
        }
        out.filterKeys { w -> w.length >= 3 && w.all { it in 'a'..'z' } }
    }

    /** Lists of the words that show a message is about money: a thing, a unit, "kharcha", "hisab", "batao". */
    private val signs = setOf("Parser.rules", "Parser.incomeRules", "Parser.assetWords", "LocalAsk.cats", "LocalAdd.unitWords", "Parser.unitWords") +
        listOf("batao", "dikhao", "list", "detail", "hisab", "report", "khata", "balance", "pdf", "entries", "kholo", "total", "owe", "lene", "dene",
            "profit", "loss", "worth", "count", "rate", "kitna", "kharcha", "income", "sale", "cash", "paise", "udhaar", "kharida").map { "LocalAsk.forms=$it" }

    /** [signs] and the verbs that are everyday talk too ("aya", "karo", "liya"): the words that make a message a look-up, a command or an entry. */
    private val weighty = signs + listOf("diye", "mile", "liye", "cmd").map { "LocalAsk.forms=$it" }

    /** A word of one of [lists]. */
    private fun weighs(word: String, lists: Set<String> = weighty) = known[word].orEmpty().any { l -> l in lists || l.substringBefore('=').substringBefore('#') in lists }

    /** A word that shows a message is about money: one of [signs], a number word, a month or year ("expanse this month"). */
    private fun money(word: String) = weighs(word, signs) || known[word].orEmpty().any { numberList(it) || it.startsWith("LocalAsk.months") ||
        it in setOf("LocalAsk.forms=mahina", "LocalAsk.forms=hafta", "LocalAsk.forms=saal") }

    /** Whether the app's own readers know [word] (the brain may only add words it does not). */
    fun knows(word: String) = word.lowercase().let { it in known || it in everyday } || (Understand.isCommonName(word) && !Lexicon.isName(word))

    /** A list of number words: "dedh", "sau", "lakh". */
    private fun numberList(list: String) = list.startsWith("NumberWords.") || "multipliers" in list || "halves" in list

    /** Known words by [bones]: the words a misspelt one may become; never an [everyday] word, also when a reader lists it ("chutti" is no "chahti"). */
    private val byBones: Map<String, List<String>> by lazy { known.keys.filter { it !in everyday }.groupBy(::bones) }

    /** A word's consonants in order, written one way: q as k, ph as f, w as v, a doubled letter once; y counts as a vowel. */
    internal fun bones(word: String): String {
        val w = word.lowercase().replace("ph", "f").replace('q', 'k').replace('w', 'v')
        val out = StringBuilder()
        for (c in w) if (c !in "aeiouy" && (out.isEmpty() || out.last() != c)) out.append(c)
        return out.toString()
    }

    /** Letters to change, put in or leave out to make [a] into [b], two letters swapped counting as one ("ntoe", "note"). */
    internal fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }

    /**
     * [text] with its misspelt words put right; unchanged when no word is clearly a known one. [names]: people and things
     * saved, never changed. Short words become only longer known words ("frm": from, "lkh": lakh), never "ande" → "and".
     */
    fun fix(text: String, names: Collection<String> = emptyList()): String {
        val own = names.flatMap { it.lowercase().split(Regex("[^\\p{L}]+")) }.toSet()
        val words = text.split(' ')
        val put = words.mapIndexed { at, raw ->
            val w = raw.lowercase()
            // A new person's name ("bilal", "tariq") is not a misspelt word, nor is a word where a name stands ("motion ko":
            // Mohsin misheard, which the readers match to the saved name).
            val namePlace = words.getOrNull(at + 1)?.lowercase() in setOf("ko", "ku", "ne", "nay", "ny", "se", "sy", "say") ||
                words.getOrNull(at - 1)?.lowercase() in setOf("to", "from")
            if (w.length < 3 || !w.all { it in 'a'..'z' } || w in known || w in everyday || w in own || Understand.isCommonName(w) || Lexicon.isName(w) ||
                Lexicon.thing(listOf(w)) != null || (namePlace && own.any { Understand.closeName(w, it) })) return@mapIndexed raw
            val edits = if (w.length <= 5) 1 else 2
            // Known words with the same consonants, also when two letters were swapped ("rikcshaw", "paacnh").
            val swaps = (0 until w.length - 1).map { i -> w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2) }
            val near = (listOf(w) + swaps).flatMap { byBones[bones(it)].orEmpty() }.distinct().map { it to distance(w, it) }.filter { (k, d) ->
                d <= edits && kotlin.math.abs(k.length - w.length) <= 2 && k.length >= 4 &&
                    // Three letters: only the same word with a vowel left out ("frm", "qrz", "ddh").
                    (w.length > 3 || (k.length == 4 && (0 until 4).any { i -> k[i] in "aeiou" && k.removeRange(i, i + 1) == w }))
            }
            val best = near.minOfOrNull { it.second } ?: return@mapIndexed raw
            // Just as near: a letter missing or wrong ("bhrai": bharai) before two letters swapped ("bhari").
            val tied = near.filter { it.second == best }.map { it.first }
            val plain = tied.minOf { Normalizer.distance(w, it) }
            // Next to a number ("1 lkh", "ddh sau"), a number word before any other ("likh", "dudh").
            val counting = words.getOrNull(at - 1)?.firstOrNull()?.isDigit() == true || known[words.getOrNull(at + 1)?.lowercase()].orEmpty().any(::numberList)
            val nearest = tied.filter { Normalizer.distance(w, it) == plain }.let { n -> if (counting) n.filter { known[it].orEmpty().any(::numberList) }.ifEmpty { n } else n }
            // Where a name stands, a thing is not put for it: "motion ko" is Mohsin misheard, not mutton ("saham ko" is shaam).
            if (namePlace && nearest.all { n -> known[n].orEmpty().all { it.startsWith("Parser.rules#") } }) return@mapIndexed raw
            // Several known words just as near with no list in common: it is not clear which was meant.
            if (nearest.map { known[it].orEmpty() }.reduce { a, b -> a intersect b }.isEmpty()) raw else nearest.maxByOrNull { Normalizer.similarity(w, it) } ?: raw
        }
        // Talk is not made into a look-up or an entry ("koi baat nahi", "ghatiya app"): a word put right into a money or look-up
        // word needs a number or another word about money in the message.
        val plain = put.map { it.lowercase().filter(Char::isLetter) }
        return put.mapIndexed { at, w ->
            if (w == words[at] || !weighs(plain[at]) || words.indices.any { i -> i != at && (words[i].any(Char::isDigit) || money(plain[i])) }) w else words[at]
        }.joinToString(" ")
    }
}
