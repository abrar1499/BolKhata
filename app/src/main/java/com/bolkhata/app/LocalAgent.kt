package com.bolkhata.app

import org.json.JSONObject
import java.util.Locale

/**
 * The app's own assistant, for when no AI key answers (none saved, AI hidden, out of credit, no internet). It reads the
 * message by rule and works the books with the same tools the AI uses ([AiAgent.use]), so what it saves, changes and
 * shows is exactly what the AI would. It is tested on the AI's own everyday messages (AiEvalTest.localEngine), offline
 * and free, on every build.
 *
 * Each kind of message has its reader, asked in turn: [LocalTalk] small talk, [LocalEdit] changes to what is saved
 * (corrections, delete, restore, rename, accounts), [LocalAsk] questions, [LocalAdd] new entries. A reader that does not
 * know the message gives null and touches nothing; one that acts gives the reply.
 */
object LocalAgent {
    /** One message as every reader sees it, and the way to use a tool on the books. */
    class Said(
        /** As typed or heard. */
        val raw: String,
        /** In Roman letters (Urdu, Hindi or Arabic script read by its sound). */
        val roman: String,
        /** [roman] with its number words in digits ("dhai lakh" is 250000). */
        val counted: String,
        val host: AiAgent.Host,
        val now: Long,
        /** How the last look-up picked its entries (the AI's picking JSON), so "detail" or "aur food?" goes on from it. */
        val previous: String,
        /** The entries the last message saved, so "nahi 400 tha" or "ye delete kar do" changes them. */
        val justSaved: List<String>,
        /** The last thing the chat showed (sentence or card). */
        val lastShown: String,
        /** The last few lines of the chat, "Person: …" and "App: …", newest last. */
        val recent: String,
        /** What the tools leave for the chat: saved ids, the card, its rows, the picking. */
        val notes: AiAgent.Notes,
        private val onTool: (String, JSONObject, String) -> Unit
    ) {
        /** [counted] in lower case. */
        val lower: String = counted.lowercase(Locale.ROOT)
        /** [lower] cut into words (letters and digits; a decimal point stays inside its number). */
        val words: List<String> = lower.split(Regex("""[^\p{L}\p{N}.]+""")).map { it.trim('.') }.filter { it.isNotBlank() }
        /** The tools used so far for this message, in order. */
        val calls = mutableListOf<Pair<String, JSONObject>>()
        /** True once a tool changed what is saved or the app itself (a change, a delete, an account, a setting). */
        var acted = false
            private set

        private fun used(name: String, input: JSONObject, out: String) {
            calls += name to input
            if (name in changing && !runCatching { JSONObject(out).has("error") }.getOrDefault(false)) acted = true
            onTool(name, input, out)
        }

        /** This message read as [text] instead (the earlier message with the answer to the app's question in it); its tools count here. */
        fun again(text: String): Said = Said(text, text, AiAgent.counted(text), host, now, previous, justSaved, "", recent, notes, ::used)

        /** Uses one tool on the books, as the AI would. Its result as JSON; an "error" key when the tool refused. */
        fun use(name: String, input: JSONObject): JSONObject {
            val out = runCatching { AiAgent.use(name, input, host, now, notes) }.getOrElse { JSONObject().put("error", it.message ?: "failed").toString() }
            used(name, input, out)
            return runCatching { JSONObject(out) }.getOrElse { JSONObject().put("text", out) }
        }

        /** Shows the app's Delete / Cancel popup for [ids] ([what]: "Delete all 5 expense entries?"); nothing goes until Delete is tapped or a yes is said. */
        fun askTrash(what: String, ids: Set<String>) {
            host.askTrash(what, ids)
            acted = true
        }
    }

    /** The line for talk no reader can answer (the chat passes it over quietly in live voice). */
    const val LOST = "Sorry, I didn't get that. Try 'tea 5' or 'food this month'."

    /** What a reader made of the message: its sentence for the chat ("" when the card says it all), or "person|number" to ask with the option card. */
    class Reply(val text: String, val ask: String = "")

    /** A reader of one kind of message: null when the message is not its kind (and then it has used no tool). */
    fun interface Reader {
        fun read(s: Said): Reply?
    }

    /** Asked in this order: small talk, changes to what is saved, questions, then new entries. */
    private val readers: List<Reader> get() = listOf(LocalSettings, LocalTalk, LocalEdit, LocalAsk, LocalAdd)

    /** How every reader asks when a name fits several people. */
    private val WHICH = Regex("""^Which (\S+) do you mean: (.+)\?$""")
    private val order = mapOf("pehla" to 0, "pehle" to 0, "pehli" to 0, "first" to 0, "1" to 0, "dusra" to 1, "doosra" to 1, "dusre" to 1, "dusri" to 1,
        "doosri" to 1, "second" to 1, "2" to 1, "teesra" to 2, "tisra" to 2, "teesre" to 2, "teesri" to 2, "third" to 2, "3" to 2, "last" to -1, "akhri" to -1, "aakhri" to -1)
    /** Words around a picked name that are not part of it ("khan wala", "jo raza hai"). */
    private val around = setOf("wala", "wali", "wale", "walay", "waly", "walo", "jo", "ko", "ne", "se", "ka", "ki", "ke", "hai", "hain", "he", "the", "one",
        "sahab", "sahib", "bhai", "ji", "jee", "mr", "wo", "woh", "vo", "voh", "number", "no", "name", "naam", "i", "mean", "meant", "yes", "haan", "han", "please")

    /**
     * The answer to "Which Salim do you mean: …?" ("khan wala", "salim raza", "dusra"): the message that was asked about,
     * in Roman letters, with the name picked in place of the word. Null when the app did not ask that, or the answer picks
     * none of the names (then it is a new message).
     */
    fun picked(s: Said): String? {
        val shown = s.lastShown.trim()
        val which = WHICH.find(shown) ?: return null
        if (s.words.isEmpty() || s.words.size > 5 || s.words.any { w -> w.any(Char::isDigit) && w !in order }) return null
        val lines = s.recent.lines()
        val asked = lines.indexOfLast { it.startsWith("App: ") && it.removePrefix("App: ").trim().let { a -> a.isNotBlank() && shown.startsWith(a.take(60)) } }
        val request = lines.take(if (asked >= 0) asked else lines.size).lastOrNull { it.startsWith("Person: ") }?.removePrefix("Person: ")?.trim() ?: return null
        val word = which.groupValues[1].lowercase(Locale.ROOT)
        val choices = which.groupValues[2].split(Regex(""",\s*|\s+or\s+""")).map { it.trim() }.filter { it.isNotBlank() }
        val said = s.words.filter { it != word && it !in around }
        val pick = said.firstNotNullOfOrNull { order[it] }?.let { if (it < 0) choices.lastOrNull() else choices.getOrNull(it) }
            ?: choices.firstOrNull { it.equals(s.lower.trim(), true) }
            ?: choices.filter { c -> val parts = c.lowercase(Locale.ROOT).split(' ').filter { it != word }; said.any { w -> parts.any { it == w || Understand.closeName(w, it) } } }.singleOrNull()
            // None of them: a full name with that word first ("imran mohammad") is someone new of that name.
            ?: s.words.takeIf { ws -> ws.size in 2..4 && ws.first() == word && ws.none { w -> w in around || w.any(Char::isDigit) } }
                ?.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            ?: return null
        // The word as it was typed: "saleem" when the question spells it "Salim".
        val roman = runCatching { Translit.toRoman(request) }.getOrDefault(request)
        val typed = Regex("""[\p{L}\p{N}]+""").findAll(roman).firstOrNull { it.value.lowercase(Locale.ROOT) == word }
            ?: Regex("""[\p{L}\p{N}]+""").findAll(roman).firstOrNull { Understand.closeName(it.value.lowercase(Locale.ROOT), word) } ?: return null
        return roman.replaceRange(typed.range, pick)
    }

    /** A dot between two words, or a word and a number ("total.expense", "Rs.250"): a space. */
    private val glued = Regex("""(?<=\p{L})\.(?=[\p{L}\p{N}])|(?<=\p{N})\.(?=\p{L})""")

    /**
     * Reads one message and does it. The same answer as [AiAgent.run] gives: no sentence over a plain save, the card of a
     * look-up, the option card to ask. Null when the message was not understood (the chat then answers by its older rules).
     */
    fun run(
        said: String, host: AiAgent.Host, now: Long = System.currentTimeMillis(),
        roman: String = runCatching { Translit.toRoman(said) }.getOrDefault(said),
        previous: String = "", justSaved: List<String> = emptyList(), lastShown: String = "", recent: String = "",
        onTool: (name: String, input: JSONObject, result: String) -> Unit = { _, _, _ -> }
    ): AiAgent.Answer? = runCatching {
        // A dot between words is a space ("Rs.250": the amount is 250; "total.expense"); only "2.5" keeps it. The shared brain's
        // words and misspelt words are put right first ("waips kiye": wapis kiye); saved names and things are never changed.
        val rom = Spell.fix(Lexicon.apply(glued.replace(roman, " ")), host.names() + host.entries().map { it.item }.distinct())
        val counted = AiAgent.counted(rom)
        val notes = AiAgent.Notes(said = (AiAgent.numbers(rom) + AiAgent.numbers(counted)).distinct(), lastShown = lastShown)
        val s = Said(if (said == roman) rom else glued.replace(said, " "), rom, counted, host, now, previous, justSaved, lastShown, recent, notes, onTool)
        for (reader in readers) {
            val reply = reader.read(s) ?: continue
            // Only saved, all of it and nothing to ask: the Saved card says it, no sentence over it.
            val onlySaved = notes.added.isNotEmpty() && notes.skipped == 0 && s.calls.all { it.first == "add_entries" } && '?' !in reply.text
            return@runCatching AiAgent.Answer(
                if (onlySaved) "" else AiAgent.roman(reply.text), notes.added.toList(), notes.card, notes.listIds, notes.filter,
                ask = reply.ask.ifBlank { notes.ask }, acted = s.acted
            )
        }
        null
    }.getOrNull()

    /** The tools that change what is saved or the app itself; the others only look. */
    private val changing = setOf("update_entries", "delete_entries", "restore_entries", "put_in_account", "add_account", "rename_person", "app_setting", "make_pdf")
    private val hello = setOf("Good, you?", "Hi! How can I help?", "Great! How can I help?")

    /**
     * True when the AI should answer instead of [mine], the app's own answer to [said]: the app's sentences are English, so talk
     * and a total in words come from the AI in the person's own language, as does a search that found nothing. Never once the
     * app saved, changed or deleted something: that is done, and a second reader would do it again on the next entry.
     */
    fun weak(mine: AiAgent.Answer, said: String, roman: String): Boolean {
        if (mine.added.isNotEmpty() || mine.acted) return false
        val shown = mine.card.ifBlank { mine.text }
        val talk = NativeChatEngine.isSmallTalk(roman) && roman.trim().split(Regex("""\s+""")).size <= 4
        val foreign = mine.card.isBlank() && mine.ask.isBlank() && !talk
        return foreign || shown.startsWith("Nothing found") || (shown in hello && said.trim().split(Regex("""\s+""")).size > 3)
    }
}

/** Greetings, "kaise ho", thanks, "acha": a short friendly answer, nothing saved. */
object LocalTalk : LocalAgent.Reader {
    /** Words of a nod: after the app's own question ("Delete all 40 entries? Tap Delete, or say yes.") they answer it, so that reader reads them. */
    private val nods = setOf("ok", "okay", "okk", "ji", "jee", "g", "haan", "han", "ha", "theek", "thik", "thek", "hai", "acha", "accha", "achha", "done", "sahi", "yes")
    /** Words of a how-to question or a task: "delete kaise karte hain" is not "kaise ho". */
    private val doing = setOf("kar", "karte", "karti", "karna", "karun", "karoon", "karen", "karein", "kare", "karu", "karoo", "delete", "add", "save",
        "entry", "entries", "edit", "change", "likhna", "likhun", "hisab", "khata", "pdf", "report")
    /** Praise of someone in an account ("nargis bahut achi customer hai", "hamid is a good worker"): talk, never a new account. */
    private val praise = setOf("acha", "achi", "ache", "achha", "achhi", "achhe", "accha", "acchi", "acche", "good", "best", "great", "nice", "mehnati",
        "imandar", "honest", "hardworking", "reliable", "zabardast", "behtareen", "kamal")
    private val roles = setOf("customer", "customers", "grahak", "gahak", "client", "worker", "workers", "staff", "mazdoor", "karigar", "supplier",
        "dealer", "vendor", "employee", "banda", "bandi", "insaan", "admi", "person")
    /** Words that do put someone in an account ("staff mein daal do", "naya customer"). */
    private val putting = setOf("daal", "dal", "dalo", "daalo", "daldo", "daaldo", "rakh", "rakho", "bana", "banao", "put", "make", "naya", "nayi", "new")

    override fun read(s: LocalAgent.Said): LocalAgent.Reply? = when {
        s.lastShown.trim().let { it.endsWith("?") || it.endsWith("or say yes.") } && s.words.all { it in nods } -> null
        s.words.any { it in doing } -> null
        s.words.any { it in praise } && s.words.any { it in roles } && s.words.none { it in putting || it.any(Char::isDigit) } -> LocalAgent.Reply("Good to hear!")
        !NativeChatEngine.isSmallTalk(s.roman, s.now) -> null
        else -> LocalAgent.Reply(NativeChatEngine.interpret(s.roman, emptyList(), now = s.now).reply)
    }
}
