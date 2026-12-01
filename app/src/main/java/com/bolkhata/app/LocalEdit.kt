package com.bolkhata.app

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Changes to what is saved, read by rule: a correction of what was just saved ("nahi 400 tha", "ye kal ka tha", "ye zubair
 * ko diye thay", "ye naya tariq hai"), a change to an older entry ("kal wali chai 5 ki jagah 8 kar do"), delete (a big one
 * is asked about first and done after a yes), restore, a person's new name, two names of one work put together, and
 * accounts. All of it with the AI's own tools; new entries and questions are left to the other readers.
 */
object LocalEdit : LocalAgent.Reader {

    override fun read(s: LocalAgent.Said): LocalAgent.Reply? {
        val m = Msg(s, s.raw, s.roman)
        if (m.w.isEmpty()) return null
        return pending(m) ?: answer(m) ?: restore(m) ?: undoChange(m) ?: settle(m) ?: account(m) ?: rename(m) ?: merge(m) ?: delete(m) ?: correct(m) ?: wrong(m) ?: alter(m) ?: change(m) ?: remark(m)
    }

    // ---------- the message ----------

    /** One message ready to read: Roman words with numbers in digits, and the books it can refer to. */
    private class Msg(val s: LocalAgent.Said, raw: String, roman: String, justNow: List<Entry>? = null,
        /** The entries already picked, when the answer to "Which one?" named one. */
        val pinned: List<Entry>? = null) {
        val w: List<String> = WORD.findAll(prepare(raw, roman)).map { it.value }.toList()
        val all: List<Entry> = s.host.entries()
        /** What the last message saved ([justNow] when the app asked about it in between), or the entry just asked "What should it be…?" about. */
        val just: List<Entry> = justNow ?: all.filter { it.id in s.justSaved }.ifEmpty { fixing(s).let { ids -> all.filter { it.id in ids } } }
        val names: List<String> = s.host.names()
        /** Words of the work and things in use ("kachi", "eent"), never read as a name. */
        val thingWords: Set<String> = all.flatMap { it.item.lowercase(Locale.ROOT).split(' ') }.filter { it.length >= 3 }.toSet()
        /** A question, left to [LocalAsk]. */
        val asking = "?" in w || w.any { it in askWords } || (w.size > 2 && w.last() in setOf("na", "naa", "nah") && w[w.size - 2] in isWords + pastWords)
        val people: List<Who> by lazy { peopleIn(this) }
        fun has(set: Set<String>) = w.any { it in set }
        fun num(i: Int): Double? = w.getOrNull(i)?.let { if (it[0].isDigit()) it.toDoubleOrNull() else null }
    }

    /** A saved person said: the words they take, their saved name, and the names it could be when several fit. */
    private class Who(val from: Int, val to: Int, val name: String, val choices: List<String> = emptyList())

    // ---------- answers to the app's own question ----------

    /**
     * The answer to what this reader asked last: "haan kar do" after "Delete all 40 entries? Tap Delete, or say yes." does the delete ("nahi"
     * leaves it); "salim raza" after "Which Salim do you mean…?" or "hamid wala" after "Which one: …?" reads the earlier
     * message again with it.
     */
    private fun answer(m: Msg): LocalAgent.Reply? {
        LocalAgent.picked(m.s)?.let { text ->
            val n = again(m, text, recentlySaved(m))
            return settle(n) ?: rename(n) ?: account(n) ?: merge(n) ?: delete(n) ?: correct(n) ?: alter(n) ?: change(n)
        }
        val shown = m.s.lastShown.trim()
        val deleting = PENDING.containsMatchIn(shown)
        val one = shown.startsWith("Which one: ")
        if (!deleting && !one) return null
        val lines = m.s.recent.lines()
        val asked = lines.indexOfLast { it.startsWith("App: ") && it.removePrefix("App: ").trim().let { a -> a.isNotBlank() && shown.startsWith(a.take(60)) } }
        val request = lines.take(if (asked >= 0) asked else lines.size).lastOrNull { it.startsWith("Person: ") }?.removePrefix("Person: ")?.trim() ?: return null
        if (deleting && no(m)) return LocalAgent.Reply("Okay, nothing was deleted.")
        if (deleting && yes(m)) return delete(again(m, request), sure = true)
        if (m.w.size > 6 || m.asking) return null
        if (deleting) return delete(again(m, request + " " + m.s.raw), narrowing = again(m, request))
        // "Which one: Hamid Akram 500 or Zubair Latif 300?": the one named, then the earlier message on it alone.
        val options = shown.removePrefix("Which one: ").removeSuffix("?").split(Regex(""",\s+|\s+or\s+""")).map { it.trim() }
        val pick = pickOption(m, options) ?: return null
        val recent = recentlySaved(m)
        val chosen = recent.filter { said(it) == pick || option(it, m.s.now) == pick }.ifEmpty { m.all.filter { said(it) == pick || option(it, m.s.now) == pick } }
        if (chosen.isEmpty()) return null
        val n = Msg(m.s, request, runCatching { Translit.toRoman(request) }.getOrDefault(request), chosen, chosen)
        return correct(n) ?: alter(n) ?: change(n)
    }

    /** The option the answer names: first / second, its amount, or a word of its name or day. */
    private fun pickOption(m: Msg, options: List<String>): String? {
        if (m.w.size <= 3) m.w.firstNotNullOfOrNull { ordinals[it] }?.let { return if (it < 0) options.lastOrNull() else options.getOrNull(it) }
        val nums = m.w.mapNotNull { x -> x.toDoubleOrNull()?.takeIf { x[0].isDigit() } }
        if (nums.isNotEmpty()) options.filter { o -> Regex("""\d[\d,]*(?:\.\d+)?""").findAll(o).any { it.value.replace(",", "").toDouble() in nums } }.singleOrNull()?.let { return it }
        val (from, _) = period(m)
        val day = from?.let { dayText(it, m.s.now) }
        val words = m.w.filter { it.length >= 3 && it !in notNames }
        return options.filter { o ->
            val parts = o.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+"""))
            words.any { w -> parts.any { it == w || Normalizer.root(it) == Normalizer.root(w) || (it.length >= 3 && Understand.closeName(w, it)) } } || (day != null && o.endsWith("($day)"))
        }.singleOrNull()
    }

    /** The word at [i] is what it was not: "food nahi (hai)", "not food", "parso ka nahi (tha)". */
    private fun denied(w: List<String>, i: Int): Boolean {
        var j = i + 1
        while (w.getOrNull(j) in markers || w.getOrNull(j) in pastWords || w.getOrNull(j) in isWords) j++
        return w.getOrNull(i - 1) == "not" || w.getOrNull(j) in notWords
    }

    /** The word at [i] is what it was before: "kal se aaj", "food se rent mein", "from food". */
    private fun leaving(w: List<String>, i: Int) = w.getOrNull(i + 1) in setOf("se", "say", "sy", "from") || w.getOrNull(i - 1) == "from"

    /** The word at [i] says what an entry was, never what it should be: denied, left, or naming it ("kal wali"). */
    private fun was(w: List<String>, i: Int) = denied(w, i) || leaving(w, i) || w.getOrNull(i + 1) in waliWords

    /** The ids the app just asked "What should it be…?" about (see [askFix]). */
    private fun fixing(s: LocalAgent.Said): Set<String> {
        val prev = runCatching { JSONObject(s.previous) }.getOrNull()?.takeIf { it.optString("pending") == "fix" } ?: return emptySet()
        return prev.optJSONArray("ids")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().toSet()
    }

    /** An older entry as a "Which one?" option: "Petrol 60 (12 Nov)". */
    private fun option(e: Entry, now: Long) = said(e) + " (" + dayText(dayOf(e.date), now) + ")"

    private val ordinals = mapOf("pehla" to 0, "pehle" to 0, "pehli" to 0, "first" to 0, "1" to 0, "dusra" to 1, "doosra" to 1, "dusre" to 1, "dusri" to 1,
        "doosri" to 1, "second" to 1, "2" to 1, "teesra" to 2, "tisra" to 2, "teesre" to 2, "teesri" to 2, "third" to 2, "3" to 2, "last" to -1)

    /** [text] read as this message, with what was saved before the app's question. */
    private fun again(m: Msg, text: String, just: List<Entry>? = null) = Msg(m.s, text, runCatching { Translit.toRoman(text) }.getOrDefault(text), just)

    /** Entries saved in the last half hour: what a correction meant when the app asked "which" in between. */
    private fun recentlySaved(m: Msg) = m.all.filter { it.createdAt >= m.s.now - 30 * 60_000L }

    private fun yes(m: Msg) = m.w.any { it in yesWords || it in doWords } && m.w.none { it in noWords || it == "mat" } &&
        m.w.all { it in yesWords || it in doWords || it in allWords || it in entryWords || isDelete(it) || it in politeWords || it in pronouns }

    private fun no(m: Msg) = m.w.any { it in noWords || it in stopWords } && m.w.all { it in noWords || it in stopWords || it in politeWords || it in doWords || it in yesWords }

    private val stopWords = setOf("mat", "rehne", "rehnay", "cancel", "ruko", "ruk", "stop", "chhodo", "chodo", "leave", "wait")
    /** "ghalti se likha": written by mistake. */
    private val wroteWords = setOf("likha", "likhi", "likhe", "likh", "likhdiya", "likhdi", "save", "saved", "add", "added", "darj", "entry", "entri")
    /** "galti se delete ho gaya": a delete that was not meant. */
    private val slipWords = setOf("galti", "ghalti", "galati", "ghalati", "mistake", "mistakenly", "accidentally", "accident")

    // ---------- restore ----------

    /**
     * "wapas le aao", "restore", "undo", "galti se delete ho gaya" after a delete: the entries just deleted come back from
     * Trash; "chai wali wapas lao" the one named, "dono" / "sab" every one deleted in this chat.
     */
    private fun restore(m: Msg): LocalAgent.Reply? {
        val w = m.w
        val deletedLast = lastDeleted(m) != null
        val back = w.indices.any { i -> w[i] in backWords && (w.getOrNull(i + 1) in bringWords || (w.getOrNull(i + 1) in doWords && (deletedLast || w.any(::isDelete)))) } ||
            m.has(restoreWords) || ("back" in w && w.any { it in setOf("bring", "get", "put") }) ||
            ("trash" in w && w.any { it in bringWords || it in setOf("nikalo", "nikal", "nikaldo") })
        val undo = w.any { Normalizer.root(it) == "undo" } && (deletedLast || w.any(::isDelete)) && w.size <= 4
        val slip = deletedLast && w.any(::isDelete) && m.has(slipWords)
        if (!(back || undo || slip) || m.asking) return null
        // "paise wapas lao" is money to get back, not Trash.
        val trash = deletedLast || w.any { isDelete(it) || it in entryWords || it in pronouns || it in restoreWords || it == "trash" }
        val money = w.indices.any { i -> m.num(i) != null && w.getOrNull(i + 1) !in entryWords } || m.has(moneyWords)
        if (!trash || money) return null
        val who = m.people.filter { it.choices.isEmpty() }.map { it.name }
        if (who.isNotEmpty() && !m.has(entryWords)) return null
        val bin = m.s.host.trashed()
        val input = JSONObject()
        val words = describe(m).words
        // Trash is newest first: what this chat deleted comes before anything older of the same name.
        val named = narrowWords(bin, words).let { l -> l.filter { it in bin.take(deletedHere(m)) }.ifEmpty { l.take(1) } }
        when {
            who.isNotEmpty() -> input.put("ids", JSONArray(bin.filter { e -> who.any { it.equals(e.person.trim(), true) } }.map { it.id }))
            named.isNotEmpty() -> input.put("ids", JSONArray(named.map { it.id }))
            words.any { Parser.guessCategory(it) != null || it in m.thingWords } -> return LocalAgent.Reply("Nothing like that is in Trash.")
            else -> {
                val n = w.indices.firstNotNullOfOrNull { i -> m.num(i)?.takeIf { w.getOrNull(i + 1) in entryWords } }?.toInt()
                    ?: 2.takeIf { m.has(bothWords) } ?: deletedHere(m).takeIf { m.has(allWords) && it > 0 }
                input.put("last", n ?: lastDeleted(m) ?: if (m.has(allWords)) bin.size else 1)
            }
        }
        val out = m.s.use("restore_entries", input)
        val back2 = out.optJSONArray("entries")
        return LocalAgent.Reply(when {
            out.has("error") || out.optInt("restored") == 0 -> "Nothing like that is in Trash."
            out.optInt("restored") == 1 && back2 != null -> "Brought back " + said(back2.getJSONObject(0)) + "."
            else -> "Brought back " + out.optInt("restored") + " entries."
        })
    }

    /** How many entries the app's last answer moved to Trash, when it did. */
    private fun lastDeleted(m: Msg): Int? = trashedBy(m.s.recent.lines().lastOrNull { it.startsWith("App: ") }?.removePrefix("App: ") ?: m.s.lastShown)

    /** How many entries the app's answers in this chat moved to Trash. */
    private fun deletedHere(m: Msg): Int = m.s.recent.lines().filter { it.startsWith("App: ") }.sumOf { trashedBy(it.removePrefix("App: ")) ?: 0 }

    /** How many entries [line], an answer of the app, moved to Trash ("Moved to Trash: Tea 5.", "Deleted 2 entries."); null when none. */
    private fun trashedBy(line: String): Int? {
        if (line.trim().endsWith("?")) return null
        Regex("""(?:Moved|Deleted) (\d+) entries""").find(line)?.let { return it.groupValues[1].toInt() }
        return if (line.contains("to Trash") || line.trim().startsWith("Deleted.")) 1 else null
    }

    /** "undo", "pehle jaisa kar do" right after a change of amount or a person's new name: the old one comes back. */
    private fun undoChange(m: Msg): LocalAgent.Reply? {
        val w = m.w
        val asked = (w.size <= 4 && w.any { Normalizer.root(it) == "undo" || it == "revert" }) ||
            w.indices.any { i -> w[i] in setOf("pehle", "pehla") && w.getOrNull(i + 1) in setOf("jaisa", "jaisi", "jesa", "jesi", "jaise", "wala", "wali") }
        if (!asked || m.asking) return null
        val line = m.s.recent.lines().lastOrNull { it.startsWith("App: ") }?.removePrefix("App: ")?.trim() ?: return null
        CHANGED.matchEntire(line)?.destructured?.let { (name, from, to) ->
            val old = from.replace(",", "").toDouble()
            val e = m.all.singleOrNull { it.person.ifBlank { it.item }.equals(name, true) && near(it.amount, to.replace(",", "").toDouble()) && !counted(it) } ?: return null
            val r = m.s.use("update_entries", JSONObject().put("ids", JSONArray(listOf(e.id))).put("set", JSONObject().put("amount", old)))
            return LocalAgent.Reply(if (r.has("error")) "That could not be changed back." else "Changed $name back to ${amountText(old)}.")
        }
        RENAMED.matchEntire(line)?.destructured?.let { (old, new) ->
            if (m.names.none { it.equals(new, true) } || m.names.any { it.equals(old, true) }) return null
            val r = m.s.use("rename_person", JSONObject().put("from", new).put("to", old))
            return LocalAgent.Reply(if (r.has("error")) "That could not be changed back." else "$new is $old again.")
        }
        return null
    }

    // ---------- settling up ----------

    /**
     * "hamid ka hisab clear kar do", "nargis ka hisab barabar ho gaya", "hamid ka advance kaat lo": an account settled, never
     * deleted. Its balance is told and the payment asked for; with an amount said, the payment is a new entry (left to [LocalAdd]).
     */
    private fun settle(m: Msg): LocalAgent.Reply? {
        val w = m.w
        val deduct = m.has(setOf("kaat", "kato", "kaato", "katdo", "kaatdo")) && m.has(setOf("advance", "udhaar", "udhar", "qarz", "karz", "loan"))
        if (!(deduct || (m.has(settleWords) && m.has(hisabWords))) || m.has(entryWords) || w.any { isDelete(it) && it !in softDelete }) return null
        m.people.firstOrNull { it.choices.isNotEmpty() }?.let { return which(it) }
        if (numbersSaid(m).isNotEmpty()) return null
        // The person said, or the one whose account was just looked at.
        val looked = runCatching { JSONObject(m.s.previous).optJSONArray("persons") }.getOrNull()?.takeIf { it.length() == 1 }?.optString(0)
        val name = m.people.map { it.name }.distinct().singleOrNull() ?: looked?.takeIf { m.people.isEmpty() }
            ?: return if (m.people.isEmpty() && w.none { it in doneWords }) LocalAgent.Reply("Whose account should be settled? Say the name with it.") else null
        val rows = m.s.use("balances", JSONObject()).optJSONArray("people")
        val row = rows?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("name").equals(name, true) } }
            ?: return LocalAgent.Reply("$name's account is settled: nothing is due.")
        val amount = amountText(row.optDouble("amount"))
        val cur = m.s.host.currency.let { if (it.isBlank()) "" else " $it" }
        val first = name.split(' ').first()
        val owes = row.optString("means") == "owes the owner"
        val due = if (owes) "$name owes you $amount$cur." else "You owe $name $amount$cur."
        if (deduct) return LocalAgent.Reply("The balance counts the advance already. $due")
        // "kya hamid ka hisab clear hai": the balance is the answer.
        if (m.asking) return LocalAgent.Reply("Not settled yet. $due")
        return LocalAgent.Reply("$due " + if (owes) "Was it paid? To save it, say \"$first se $amount mile\"." else "Did you pay it? To save it, say \"$first ko $amount diye\".")
    }

    /**
     * "sab clear hai", "bus nikal gayi", "hisab barabar ho gaya dosti mein": a delete or settle word in a remark is talk, nothing
     * changes; so is a clock time, a count or a phone number with no amount.
     */
    private fun remark(m: Msg): LocalAgent.Reply? {
        val w = m.w
        if (m.asking) return null
        // "6 baje aaunga", "2 cup the", "mera number 0300 1234567": numbers that are times, counts or a phone number, no amount.
        val nums = w.indices.filter { m.num(it) != null }
        if (nums.isNotEmpty() && nums.all { i -> notMoney(m, i) || ((w.getOrNull(i + 1) in minuteWords || w.getOrNull(i + 1) in hourWords) &&
                Normalizer.root(w.getOrNull(i - 1) ?: "") != "last") } && !m.has(moneyWords + giveWords + expenseWords + incomeWords + entryWords + hisabWords) &&
            !w.any { it in takeWords && it !in comeWords })
            return LocalAgent.Reply(if (w.any { it in phoneWords }) "I keep your accounts only, not phone numbers." else "Okay 👍")
        if (w.any { it[0].isDigit() } || w.indices.none { i -> (isDelete(w[i]) || w[i] in settleWords) && w.getOrNull(i + 1) in doneWords }) return null
        return LocalAgent.Reply(if (m.has(slipWords) && w.any { isDelete(it) && it !in softDelete })
            "To bring it back, say \"trash se wapas lao\", or open Trash from the side menu." else "Okay 👍")
    }

    // ---------- accounts ----------

    /** "akbar ko staff mein daal do", "zubair suppliers mein", "diesel ka naya expense account banao", "drivers ka khata banao aur us mein akbar ko daal do". */
    private fun account(m: Msg): LocalAgent.Reply? {
        val w = m.w
        if (m.asking || w.any { it[0].isDigit() || it in shareWords }) return null
        val khata = w.indexOfFirst { it in khataWords }
        val making = khata >= 0 && (w.any { it in makeWords } || w.any { it in newWords })
        if (making) return makeAccount(m, khata)
        val (book, at) = bookSaid(m) ?: return null
        // "akbar ko staff mein daal do aur rashid ko suppliers mein": each part on its own.
        val cut = w.indices.firstOrNull { i -> i > at.last && (w[i] == "aur" || w[i] == "and") && bookSaid(again(m, w.drop(i + 1).joinToString(" "))) != null }
        if (cut != null) {
            val first = account(again(m, w.take(cut).joinToString(" "))) ?: return null
            val second = account(again(m, w.drop(cut + 1).joinToString(" ") + if (w.drop(cut + 1).none { it in putWords || it in doWords }) " daal do" else ""))
            return LocalAgent.Reply(listOfNotNull(first.text, second?.text).joinToString(" "))
        }
        val into = w.getOrNull(at.last + 1) in inWords + putWords + makeWords + openWords || w.getOrNull(at.first - 1) in setOf("in", "into", "to", "as", "a", "an")
        val out = w.getOrNull(at.last + 1) in setOf("se", "say", "sy", "from") && w.any { it in outWords || isDelete(it) }
        val put = w.any { it in putWords || it in doWords }
        val state = w.any { it in isWords } && !w.any { isDelete(it) }
        if (!(into && (put || state)) && !out && !(state && w.size <= 5)) return null
        val people = m.people.filter { it.to < at.first || it.from > at.last }
        val names = newcomer(m)?.let { listOf(it) } ?: run {
            people.firstOrNull { it.choices.isNotEmpty() }?.let { return which(it) }
            (people.map { it.name } + newNames(m, at)).distinctBy { it.lowercase() }
        }
        if (names.isEmpty()) return null
        val target = if (out) Sides.PEOPLE else book
        val r = m.s.use("put_in_account", JSONObject().put("account", target).put("people", JSONArray(names)))
        if (r.has("error")) return LocalAgent.Reply("That did not work: " + r.optString("error") + ".")
        return LocalAgent.Reply(listed(names) + (if (names.size > 1) " are" else " is") + " in " + r.optString("account", target) + " now.")
    }

    /** The people account said ("staff", "suppliers", an own one like "Drivers") and where. */
    private fun bookSaid(m: Msg): Pair<String, IntRange>? {
        val own = m.s.host.setup().books.filter { it.people }.map { it.name }
        for (i in m.w.indices) {
            usualBooks.entries.firstOrNull { m.w[i] in it.value }?.let { return it.key to i..i }
            own.firstOrNull { b -> val p = b.lowercase(Locale.ROOT).split(' '); m.w.subList(i, minOf(m.w.size, i + p.size)) == p }
                ?.let { return it to (i until i + it.split(' ').size) }
        }
        return null
    }

    /** Names said that are not saved yet ("akbar ko staff mein"): words like a name before ko or after naya. */
    private fun newNames(m: Msg, skip: IntRange): List<String> {
        val taken = m.people.flatMap { (it.from..it.to).toList() }.toSet()
        val out = mutableListOf<String>()
        var cur = mutableListOf<String>()
        for (i in m.w.indices) {
            val x = m.w[i]
            if (i !in skip && i !in taken && nameLike(x, m)) cur += x
            else { if (cur.isNotEmpty()) out += named(cur); cur = mutableListOf() }
        }
        if (cur.isNotEmpty()) out += named(cur)
        return out
    }

    /** A new account: things (expense or income) by add_account, people by put_in_account with the people said. */
    private fun makeAccount(m: Msg, khata: Int): LocalAgent.Reply? {
        val w = m.w
        // "aur us mein akbar ko daal do": the people part, after the account's name.
        val join = w.indices.firstOrNull { i -> i > khata && w[i] in setOf("aur", "or", "and", "jis", "with") }
        val head = if (join != null) w.subList(0, join) else w
        fun nameIn(x: List<String>) = x.filter { it !in accountFiller && it !in khataWords && it !in makeWords && it !in openWords && it !in newWords && it !in expenseWords && it !in incomeWords && it !in doWords }
        // "groceries ka alehda khata bana k us mein daal do": a name said before the account word; what follows is what to do.
        val nameWords = nameIn(head.take(khata)).ifEmpty { nameIn(head) }
        if (nameWords.isEmpty()) return LocalAgent.Reply("What should the new account be called?")
        val name = title(nameWords.joinToString(" "))
        val tail = if (join != null) Msg(m.s, w.subList(join + 1, w.size).joinToString(" "), w.subList(join + 1, w.size).joinToString(" ")) else null
        val people = tail?.let { t -> (t.people.filter { it.choices.isEmpty() }.map { it.name } + newNames(t, IntRange.EMPTY)).distinctBy { it.lowercase() } }.orEmpty()
        val saved = m.people.firstOrNull { it.choices.isEmpty() && nameWords.all { x -> x in it.name.lowercase().split(' ') || Understand.closeName(x, it.name.lowercase().split(' ').first()) } }
        return when {
            w.any { it in incomeWords } -> things(m, "income", name)
            w.any { it in expenseWords } -> things(m, "expense", name)
            people.isNotEmpty() -> {
                val r = m.s.use("put_in_account", JSONObject().put("account", name).put("people", JSONArray(people)))
                if (r.has("error")) LocalAgent.Reply("That did not work: " + r.optString("error") + ".")
                else LocalAgent.Reply("Made the $name account with " + listed(people) + " in it.")
            }
            nameWords.any { it in groupWords || it.endsWith("ers") || it.endsWith("wale") } -> LocalAgent.Reply("Who should go in $name?")
            saved != null -> LocalAgent.Reply("${saved.name} already has an account.")
            nameWords.size <= 2 && Understand.isCommonName(nameWords[0]) -> {
                m.s.use("put_in_account", JSONObject().put("account", Sides.PEOPLE).put("people", JSONArray(listOf(name))))
                LocalAgent.Reply("$name has an account in People now.")
            }
            else -> things(m, "expense", name)
        }
    }

    private fun things(m: Msg, side: String, name: String): LocalAgent.Reply {
        val r = m.s.use("add_account", JSONObject().put("side", side).put("name", name))
        return LocalAgent.Reply(if (r.has("already_there")) "$name is already there." else "Made the $name $side account.")
    }

    // ---------- a new name ----------

    /** "salim raza ka naam salim raza butt kar do", "rename hamid to hamid ali": rename_person, or an item's new name. */
    private fun rename(m: Msg): LocalAgent.Reply? {
        val w = m.w
        if (m.asking || w.any { it[0].isDigit() }) return null
        val naam = w.indexOfFirst { it in nameWords }
        val rn = w.indexOfFirst { it == "rename" }
        val ko = w.indexOf("ko")
        val (x, y) = when {
            // "hamid ka naam hamid ali kar do"; "hamid ka naam acha hai" only talks about it.
            naam > 0 && w[naam - 1] in setOf("ka", "ki", "ke", "kaa", "s") && w.drop(naam + 1).any { it in doWords || it in renameVerbs } ->
                w.subList(0, naam - 1) to w.subList(naam + 1, w.size)
            rn >= 0 -> {
                val to = w.indexOfFirst { it == "to" || it == "as" }
                if (to <= rn) return null
                w.subList(rn + 1, to) to w.subList(to + 1, w.size)
            }
            naam >= 0 && w.indexOf("to") > naam -> {
                // "change hamid's name to hamid ali", "change name of hamid to hamid ali"
                val to = w.indexOf("to")
                w.subList(0, naam).filter { it != "change" && it != "s" && it != "of" } + w.subList(naam + 1, to).filter { it != "of" } to w.subList(to + 1, w.size)
            }
            // "hamid ko hamid ali kar do": a longer name that keeps a word of the saved one.
            ko > 0 && w.drop(ko + 1).any { it in doWords || it in setOf("likho", "likh", "bana", "banao", "banado") } -> {
                val x = w.subList(0, ko)
                val y = w.subList(ko + 1, w.size).dropLastWhile { it in doWords || it in yesWords || it in setOf("likho", "likh", "bana", "banao", "banado", "please", "plz") }
                val person = m.people.firstOrNull { it.choices.isEmpty() && it.to < ko }?.name ?: return null
                if (y.isEmpty() || y.none { it in x } || y.any { !nameLike(it, m, savedToo = true) } || person.equals(title(y.joinToString(" ")), true)) return null
                x to y
            }
            else -> return null
        }
        val from = x.filter { it !in pronouns && it !in waliWords && it !in entryWords && it !in setOf("change", "the", "of", "mere", "meri", "mera") }
        val filler = doWords + setOf("badalke", "ke", "karke", "kr", "se", "ko", "hai", "rakhna", "please", "plz", "the", "now", "do", "de", "dein", "den", "dena", "dijiye", "na")
        val to = y.dropWhile { it in filler || it == "to" || it == "as" }.dropLastWhile { it in filler }
        if (from.isEmpty() || to.isEmpty() || to.any { it[0].isDigit() }) return null
        // "naam pura likho", "naam sahi kar do": no new name said. A thing's new name may be any words ("bijli bill").
        val noWord = to.any { it in notNewName || it in isWords || it in noWords || it in pastWords }
        val noName = noWord || to.none { nameLike(it, m, savedToo = true) }
        val fromText = from.joinToString(" ")
        val person = m.names.firstOrNull { it.equals(fromText, true) }
            ?: Msg(m.s, fromText, fromText).people.let { p ->
                p.firstOrNull { it.choices.isNotEmpty() }?.let { return which(it) }
                p.singleOrNull()?.name
            }
        // Words kept from the old name keep its spelling ("hamd ali" from Urdu script: Hamid Ali).
        val kept = person?.lowercase(Locale.ROOT)?.split(' ').orEmpty()
        val newName = title(to.joinToString(" ") { t -> kept.firstOrNull { it != t && Understand.closeName(t, it) } ?: t })
            .let { t -> m.names.firstOrNull { it.equals(t, true) } ?: t }
        if (noName && person != null) return LocalAgent.Reply("What should $person's new name be?")
        if (person != null) {
            if (person.equals(newName, false)) return LocalAgent.Reply("It is already $newName.")
            val r = m.s.use("rename_person", JSONObject().put("from", person).put("to", newName))
            return LocalAgent.Reply(if (r.has("error")) "No one is saved as $person." else "$person is now $newName.")
        }
        val item = items(m.all).firstOrNull { it.equals(fromText, true) }
        if (noWord || (item == null && noName)) return null
        item ?: return LocalAgent.Reply("No one is saved as ${title(fromText)}.")
        return moveItem(m, item, title(to.joinToString(" ")).let { t -> items(m.all).firstOrNull { it.equals(t, true) } ?: t })
    }

    // ---------- two names for one thing ----------

    /**
     * "kachi eent molding ko kachi eent mein kar do", "kachi eent aur kachi eent molding ek hi hain": the entries of one
     * name go under the other (the shorter, unless said); two saved spellings of one person become one.
     */
    private fun merge(m: Msg): LocalAgent.Reply? {
        val w = m.w
        if (m.asking) return null
        val said = itemsSaid(m)
        val one = w.any { it in oneWords } || w.indices.any { i -> w[i] == "ek" && w.getOrNull(i + 1) in setOf("hi", "hee", "he", "khata", "chahiye", "naam") } ||
            w.indices.any { i -> (w[i] == "do" || w[i] == "2" || w[i] == "two") && w.getOrNull(i + 1) in khataWords + setOf("naam", "names") }
        // "A ko B mein kar do": A goes under B.
        val ko = w.indexOfFirst { it == "ko" || it == "into" || it in jagahWords }
        val directed = ko > 0 && (w[ko] != "ko" || w.drop(ko + 1).any { it in inWords || it in putWords || it in doWords || it in setOf("likho", "likh") })
        if (said.size >= 2 && (one || directed)) {
            val first = said.minByOrNull { it.second.first }!!
            val from = if (directed && first.second.last < ko) first.first else said.maxByOrNull { it.first.length }!!.first
            val to = if (directed && first.second.last < ko) said.filter { it.first != from && it.second.first > ko }.minByOrNull { it.second.first }?.first ?: return null
                else said.map { it.first }.filter { it != from }.minByOrNull { it.length }!!
            return moveItem(m, from, to)
        }
        // "petrol ko food mein daal do": a category for that thing.
        if (said.size == 1 && directed && said[0].second.last < ko) alter(m)?.let { return it }
        // Two saved spellings of one person ("hamid aur hamid akram ek hi hain").
        val two = m.people.filter { it.choices.isEmpty() }.map { it.name }.distinct()
        if (two.size == 2 && one) {
            val count = two.associateWith { n -> m.all.count { it.person.trim().equals(n, true) } }
            val keep = two.maxWithOrNull(compareBy<String>({ it.split(' ').size }, { count[it] ?: 0 }))!!
            val drop = two.first { it != keep }
            val r = m.s.use("rename_person", JSONObject().put("from", drop).put("to", keep))
            return LocalAgent.Reply(if (r.has("error")) "That did not work." else "$drop is now $keep.")
        }
        return null
    }

    /** Saved item names said in the message, each with its words, not counting one said only inside a longer one. */
    private fun itemsSaid(m: Msg): List<Pair<String, IntRange>> {
        val spans = items(m.all).flatMap { item ->
            val p = item.lowercase(Locale.ROOT).split(' ').filter { it.isNotBlank() }
            m.w.indices.filter { i -> m.w.subList(i, minOf(m.w.size, i + p.size)).let { it.size == p.size && it.indices.all { j -> alike(it[j], p[j]) } } }
                .map { item to (it until it + p.size) }
        }
        val free = spans.filter { (item, r) -> spans.none { (o, r2) -> o != item && r2.first <= r.first && r2.last >= r.last && r2.count() > r.count() } }
        return free.groupBy { it.first.lowercase() }.map { it.value.first() }
    }

    /** Every entry saved as [from] now under [to]. */
    private fun moveItem(m: Msg, from: String, to: String): LocalAgent.Reply {
        val found = m.s.use("find_entries", JSONObject().put("words", JSONArray(listOf(from))))
        val ids = ids(found).filter { id -> m.all.any { it.id == id && it.item.trim().equals(from, true) } }
            .ifEmpty { m.all.filter { it.item.trim().equals(from, true) }.map { it.id } }
        if (ids.isEmpty()) return LocalAgent.Reply("Nothing is saved as $from.")
        val r = m.s.use("update_entries", JSONObject().put("ids", JSONArray(ids)).put("set", JSONObject().put("item", to)))
        if (r.has("error")) return LocalAgent.Reply("That did not work: " + r.optString("error") + ".")
        return LocalAgent.Reply("$from is now $to" + (if (ids.size > 1) " (${ids.size} entries)." else "."))
    }

    // ---------- which one to delete ----------

    private val dayMonth = java.text.SimpleDateFormat("d MMM", Locale.US)

    /**
     * Several entries fit what was said: they are listed, numbered, and kept (in the look-up the next message goes on
     * from) until the person says which: "1", "dusri", "15 wali", "500 wali", "dono", or "nahi".
     */
    private fun askWhich(m: Msg, picked: List<Entry>): LocalAgent.Reply {
        val list = picked.sortedByDescending { it.date }.take(9)
        m.s.notes.listIds = list.map { it.id }
        m.s.notes.filter = JSONObject().put("pending", "delete").put("ids", JSONArray(list.map { it.id })).toString()
        val rows = list.mapIndexed { n, e ->
            "${n + 1}. " + dayMonth.format(Date(e.date)) + " · " + e.item.ifBlank { e.category.label } + (if (e.person.isBlank()) "" else " · " + e.person) +
                " · " + fmt(e.amount) + (if (e.note.isBlank() || e.note.equals(e.item, true)) "" else " · " + e.note)
        }
        if (list.size == 1) return LocalAgent.Reply("1 entry like that:\n" + rows[0] + "\nDelete it? Say 1, or no.")
        return LocalAgent.Reply("${list.size} entries like that:\n" + rows.joinToString("\n") + "\nWhich one? Say 1, 2… or all.")
    }

    /** The answer to "Which one?" of a delete: the entries it names go to Trash; still several, the list is asked again. */
    private fun pending(m: Msg): LocalAgent.Reply? {
        val prev = runCatching { JSONObject(m.s.previous) }.getOrNull() ?: return null
        if (prev.optString("pending") != "delete") return null
        val ids = prev.optJSONArray("ids")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val list = ids.mapNotNull { id -> m.all.firstOrNull { it.id == id } }
        if (list.isEmpty() || m.w.size > 6) return null
        // "pehli nahi dusri": what follows the no is the answer; a no alone cancels.
        val no = m.w.indexOfLast { it in setOf("nahi", "nai", "na", "no", "cancel", "rehne", "chhodo", "chodo") }
        val w = if (no >= 0) m.w.drop(no + 1) else m.w
        if (no >= 0 && w.none { it.any(Char::isDigit) || it in pendingOrdinals || it in monthNames })
            return LocalAgent.Reply("Okay, nothing deleted.")
        // Only all / sab / dono mean every one; a bare yes picks none of several.
        val every = w.any { it in setOf("all", "sab", "sari", "saari", "dono", "both", "teeno") } || (list.size == 1 && w.any { it in yesWords })
        if (!every && w.isNotEmpty() && w.all { it in yesWords || it in doWords || it in politeWords }) return askWhich(m, list)
        val month = w.firstNotNullOfOrNull { monthOf[it] }
        val chosen: List<Entry> = when {
            every -> list
            w.any { it in setOf("akhri", "aakhri", "last") } -> listOf(list.last())
            else -> {
                val ord = w.firstNotNullOfOrNull { pendingOrdinals[it] }
                val (day, _) = runCatching { Parser.extractDate(w.joinToString(" "), m.s.now) }.getOrDefault(null to "")
                val n = w.firstNotNullOfOrNull { it.toDoubleOrNull() }
                when {
                    ord != null -> listOfNotNull(list.getOrNull(ord))
                    day != null -> list.filter { dayOf(it.date) == dayOf(day) }
                    // "october wali": the one of that month.
                    month != null -> list.filter { Calendar.getInstance().apply { timeInMillis = it.date }.get(Calendar.MONTH) == month }
                    n != null && list.any { it.amount == n } -> list.filter { it.amount == n }
                    n != null && n == Math.floor(n) && n.toInt() in 1..list.size && w.size <= 2 -> listOf(list[n.toInt() - 1])
                    // "15 wali": the day of the month.
                    n != null && n == Math.floor(n) && n.toInt() in 1..31 -> list.filter { Calendar.getInstance().apply { timeInMillis = it.date }.get(Calendar.DAY_OF_MONTH) == n.toInt() }
                    else -> return null
                }
            }
        }
        if (chosen.isEmpty()) return LocalAgent.Reply("None of those fits. Say 1, 2… or all.")
        // Still several (and not "all" said): asked again, never more deleted than was meant.
        if (chosen.size > 1 && !every) return askWhich(m, chosen)
        val r = m.s.use("delete_entries", JSONObject().put("ids", JSONArray(chosen.map { it.id })))
        if (r.has("delete_button_shown_for")) return tapDelete(chosen.size, m.all.size)
        if (r.has("error")) return LocalAgent.Reply("That did not work: " + r.optString("error") + ".")
        return LocalAgent.Reply(if (chosen.size == 1) "Deleted. It is in Trash if you need it back." else "Deleted ${chosen.size} entries. They are in Trash if you need them back.")
    }

    // ---------- delete ----------

    /**
     * "ye delete kar do", "akhri entry hata do", "pichle 10 minute ki sari entries delete kar do", "hamid ko jo 50000
     * advance diya tha wo delete kar do". Most of the books, or several when one was meant, is asked about first.
     */
    private fun delete(m: Msg, sure: Boolean = false, narrowing: Msg? = null): LocalAgent.Reply? {
        val w = m.w
        val undo = w.size <= 3 && w.any { Normalizer.root(it) == "undo" } && m.just.isNotEmpty()
        // "cancel" alone, "ghalti se likha" right after a save: what was just saved.
        val slip = m.just.isNotEmpty() && w.none { it[0].isDigit() } && ((w.size <= 4 && "cancel" in w && w.all { it == "cancel" || it in doWords || it in politeWords || it in setOf("do", "dein", "den", "dain") }) ||
            (w.size <= 6 && m.has(slipWords) && m.has(wroteWords)))
        if (!(deleteSaid(m) || undo || slip)) return null
        val d = describe(m)
        // "entry kaise delete karte hain", "delete wala button kahan hai": how, not which.
        if (m.asking) return if (d.persons.isEmpty() && d.amount == null && d.from == null)
            LocalAgent.Reply("Tell me which entry to delete (\"chai 50 wali delete karo\"), or long-press it in a list and tap Delete.") else null
        if (m.has(khataWords) && m.people.isEmpty() && bookSaid(m) == null && !m.has(entryWords) && !m.has(allWords))
            return LocalAgent.Reply("To remove an account, long-press it in its list, then Delete.")
        // The same delete said again right after it was done ("last entry delete kar do" twice): never one more.
        val before = m.s.recent.lines().lastOrNull { it.startsWith("Person: ") }?.removePrefix("Person: ")?.trim()
        if (!sure && narrowing == null && lastDeleted(m) != null && before.equals(m.s.raw.trim(), true)) return LocalAgent.Reply("Already done: that is in Trash.")
        m.people.firstOrNull { it.choices.isNotEmpty() }?.let { return which(it) }
        val wantAll = sure || m.has(allWords) || m.has(manyEntries)
        // "dono" means two: with no two in view it is asked, never the whole book.
        val two = twoSaid(m)
        val picked: List<Entry> = (if (slip) m.just else pickFor(m, wantAll)) ?: return LocalAgent.Reply(if (two) "Which two entries should I delete?" else "Which entry should I delete?")
        if (picked.isEmpty()) return notFound(narrowing?.let { again(m, m.s.raw) } ?: m)
        if (two && picked.size != 2 && !sure) return if (picked.size > 2) askWhich(m, picked) else LocalAgent.Reply("Which two entries should I delete?")
        if (picked.size > 1 && !wantAll && !picked.all { it.id in m.s.justSaved }) return askWhich(m, picked)
        // A detail added to a waiting delete ("hamid" after "Delete all 16 entries?"): the fewer it picks are listed, never deleted at once.
        if (narrowing != null && picked.size < (pickFor(narrowing, true)?.size ?: 0)) return askWhich(m, picked)
        // "saare kharche delete kar do": a whole kind waits on the Delete / Cancel popup.
        val kinds = kindsSaid(m)
        if (!sure && kinds.isNotEmpty() && !d.any) {
            val what = picked.size.toString() + " " + kinds.joinToString(" and ") + if (picked.size == 1) " entry?" else " entries?"
            m.s.askTrash("Delete $what", picked.map { it.id }.toSet())
            return LocalAgent.Reply((if (picked.size == 1) "Delete the " else "Delete all ") + what + " Tap Delete, or say yes.")
        }
        val input = JSONObject().put("ids", JSONArray(picked.map { it.id }))
        if (sure) input.put("confirmed", true)
        val r = m.s.use("delete_entries", input)
        if (r.has("delete_button_shown_for")) return tapDelete(picked.size, m.all.size)
        if (r.has("error")) return LocalAgent.Reply("That could not be deleted: " + r.optString("error") + ".")
        val n = r.optInt("moved_to_trash", picked.size)
        return LocalAgent.Reply(if (n == 1) "Moved to Trash: " + said(picked[0]) + "." else "Moved $n entries to Trash.")
    }

    /** A big delete waits on the app's Delete / Cancel popup; a spoken "haan" answers it too. */
    private fun tapDelete(n: Int, all: Int) =
        LocalAgent.Reply((if (n == all) "Delete all $n entries?" else "Delete $n of your $all entries?") + " Tap Delete, or say yes.")

    /** The entries a delete means; null when nothing in it says which. */
    private fun pickFor(m: Msg, wantAll: Boolean): List<Entry>? {
        val w = m.w
        val minutes = minutesSaid(w)
        val last = lastSaid(m)
        val d = describe(m)
        if (minutes != null) {
            val p = JSONObject().put("added_in_last_minutes", minutes)
            if (d.persons.isNotEmpty()) p.put("persons", JSONArray(d.persons))
            return found(m, p)
        }
        if (last != null) {
            val pool = if (d.any) narrow(m, d, m.all) else m.all
            return pool.sortedByDescending { it.createdAt }.take(last)
        }
        val pointing = m.has(pronouns)
        if (d.any) {
            val inJust = if (m.just.isNotEmpty()) narrow(m, d, m.just) else emptyList()
            // "ye wali entry hata do": words that name nothing point at what was just saved.
            val vague = d.persons.isEmpty() && d.amount == null && d.from == null && d.words.none { Parser.guessCategory(it) != null || it in m.thingWords }
            return inJust.ifEmpty { if (pointing && vague && m.just.isNotEmpty()) m.just else located(m, d) }
        }
        // "dono delete kar do" after two were saved: those two, not the whole book.
        if (m.just.isNotEmpty() && (pointing || !wantAll || w.size <= 3 || (m.just.size == 2 && m.has(bothWords)))) return m.just
        // "saare kharche delete kar do": that kind only, never the whole book.
        val kinds = kindsSaid(m)
        fun ofKind(l: List<Entry>) = if (kinds.isEmpty()) l else l.filter { e -> kinds.any { typeOf[it] == e.type } }
        if ((pointing || wantAll) && m.s.previous.isNotBlank() && m.s.previous != "{}")
            runCatching { found(m, JSONObject(m.s.previous)) }.getOrNull().let { l -> if (l == null || kinds.isEmpty() || ofKind(l).isNotEmpty()) return l?.let(::ofKind) }
        if (wantAll && kinds.isNotEmpty()) return ofKind(m.all)
        // "petrol 60 … shukriya … ye delete kar do": "ye" is the last thing saved, also with talk in between.
        if (pointing && !wantAll) m.all.filter { it.createdAt >= m.s.now - 10 * 60_000L }.let { l ->
            l.maxOfOrNull { it.createdAt }?.let { t -> return l.filter { t - it.createdAt < 5_000L } }
        }
        if (wantAll && !twoSaid(m)) return found(m, JSONObject())
        return null
    }

    /**
     * Nothing found for a change or delete: said so when the message points at an entry (a saved person or thing, an amount,
     * a day, a kind, "entry", "wali"); otherwise it is talk ("remove ads", "dil se hata do", "wah" while a delete waits).
     */
    private fun notFound(m: Msg): LocalAgent.Reply {
        val d = describe(m)
        val pointed = m.people.any { it.choices.isEmpty() } || m.has(entryWords) || m.w.any { it in setOf("wali", "wala", "wale", "vali") } ||
            numbersSaid(m).isNotEmpty() || d.from != null || d.types.isNotEmpty() || d.words.any { Parser.guessCategory(it) != null || it in m.thingWords }
        return LocalAgent.Reply(if (pointed) "I could not find that entry." else LocalAgent.LOST)
    }

    /** "dono" / "both" and no other all-word: two entries, never every one. */
    private fun twoSaid(m: Msg) = m.has(bothWords) && m.w.none { it in allWords && it !in bothWords }

    /** Kinds of entry named by their noun ("saare kharche", "sari income", "all sales"), for a delete of that kind only. */
    private fun kindsSaid(m: Msg): List<String> = listOfNotNull("expense".takeIf { m.has(expenseWords) }, "income".takeIf { m.has(incomeWords) },
        "sale".takeIf { m.has(setOf("sale", "sales")) }, "work".takeIf { m.has(setOf("kaam", "work")) })

    /**
     * A delete is asked for: a delete word that is not done already ("delete ho gaya"). "clear", "saaf", "kaat", "nikal",
     * "cancel" delete only entries named ("ye entry clear kar do"): "hisab clear" settles, "advance kaat lo" deducts, "sab clear hai" talks.
     */
    private fun deleteSaid(m: Msg): Boolean {
        val w = m.w
        val soft = (m.has(entryWords) || (m.has(pronouns) && m.just.isNotEmpty()) || (m.has(allWords) && m.has(doWords))) && !m.has(hisabWords)
        return w.indices.any { i -> isDelete(w[i]) && w.getOrNull(i + 1) !in doneWords && (w[i] !in softDelete || soft) }
    }

    /** "pichle 10 minute", "last 2 ghante", "pichle ghante": minutes back. */
    private fun minutesSaid(w: List<String>): Int? {
        for (i in w.indices) {
            val x = w[i]
            val n = w.getOrNull(i - 1)?.toDoubleOrNull()
            if (x in minuteWords) return (n ?: 1.0).toInt().coerceAtLeast(1)
            if (x in hourWords) return ((n ?: 1.0) * 60).toInt().coerceAtLeast(1)
        }
        return null
    }

    /** "akhri entry", "last 3 entries": how many of the newest. */
    private fun lastSaid(m: Msg): Int? {
        val w = m.w
        val i = w.indexOfFirst { Normalizer.root(it) == "last" || it in setOf("latest", "newest", "recent", "akhir", "aakhir", "abhi") }
        if (i < 0 || !(m.has(entryWords) || w.size <= 4) || w.getOrNull(i + 1) in monthWords + weekWords + minuteWords + hourWords ||
            w.getOrNull(i + 2) in minuteWords + hourWords) return null
        val n = m.num(i + 1) ?: m.num(i - 1)
        return (n ?: 1.0).toInt().coerceIn(1, 200)
    }

    // ---------- corrections of what was just saved ----------

    /** "nahi 400 tha", "ye kal ka tha", "ye zubair ko diye thay", "ye naya tariq hai", "nahi 3500 thi" on work (its count). */
    private fun correct(m: Msg): LocalAgent.Reply? {
        if (m.just.isEmpty() || m.asking) return null
        val w = m.w
        val pointing = m.has(pronouns)
        val numbers = numbersSaid(m)
        val marked = m.has(noWords) || (pointing && (m.has(pastWords) || m.has(doWords) || m.has(isWords) || m.has(putWords))) ||
            (w.size <= 4 && (m.has(pastWords) || (m.has(doWords) && numbers.isNotEmpty()))) || (m.has(fieldWords) && m.has(doWords)) ||
            (numbers.size == 2 && m.has(doWords))
        if (!marked) return null
        // "hamid ko 500 diye, ye advance hai": a new entry that names itself.
        val fresh = !m.has(noWords) && !m.has(pastWords) && numbers.isNotEmpty() && (m.has(giveWords) || m.has(takeWords)) && m.people.isNotEmpty()
        if (fresh) return null
        m.people.firstOrNull { it.choices.isNotEmpty() }?.let { return which(it) }
        val d = describe(m)
        val (old, new) = oldAndNew(m, numbers)
        var targets = m.just
        if (old != null) targets = targets.filter { near(it.amount, old) || near(it.qty, old) || near(it.rate, old) }.ifEmpty { return null }
        // A thing said picks the one it names ("petrol 70 tha"); a thing none of them is, is its right name ("nahi, petrol tha").
        val named = d.words.filter { narrowWords(targets, listOf(it)).isNotEmpty() }
        val other = d.words.filter { it !in named && it !in catWords && (Parser.guessCategory(it) != null || it in m.thingWords) }
        if (other.isNotEmpty() && !m.has(noWords) && !pointing) return null
        if (targets.size > 1 && named.isNotEmpty()) targets = narrowWords(targets, named)
        val item = other.lastOrNull()?.takeIf { targets.all { e -> e.type == Type.KHARCHA || e.type == Type.AAMDANI } }
        val mentioned = m.people.filter { it.choices.isEmpty() }
        val inTargets = mentioned.filter { p -> targets.any { it.person.trim().equals(p.name, true) } }
        if (targets.size > 1 && inTargets.isNotEmpty()) targets = targets.filter { e -> inTargets.any { it.name.equals(e.person.trim(), true) } }
        val newcomer = newcomer(m)
        val person = newcomer ?: mentioned.lastOrNull { it !in inTargets }?.name ?: markedName(m)?.takeIf { n -> targets.none { it.person.trim().equals(n, true) } }
        // The day it already has is no change ("hamid aaj kaam pe nahi aaya" about today's entry).
        val date = d.day?.takeIf { day -> targets.any { dayOf(it.date) != day } }
        val kind = kindSaid(m)?.takeIf { k -> targets.all { it.type == Type.KHARCHA || it.type == Type.AAMDANI } && targets.any { typeOf[k] != it.type } }
        val cat = item?.let { Parser.guessCategory(it)?.first?.label }?.takeIf { targets.all { e -> e.type == Type.KHARCHA } }
            ?: catAt(m)?.takeIf { i -> w.size <= 6 || asCategory(w, i) }?.let { catWords[w[it]] }
                ?.takeIf { c -> kind != "income" && targets.any { it.category.label != c || it.type != Type.KHARCHA } }
        // "ye food mein daal do" on a loan: it was spending.
        val type = typeSaid(m, targets) ?: kind ?: "expense".takeIf { cat != null && targets.any { e -> e.type != Type.KHARCHA } }
        // Only a day or a kind, with words that are about something else ("nahi yaar aaj bohat garmi hai"): talk.
        val talk = strange(m).isNotEmpty() && new == null && person == null && item == null && cat == null
        if (talk || (new == null && person == null && date == null && type == null && cat == null && item == null)) {
            // A bare "nahi" or "ye galat hai" is asked about; "aur kuch nahi", "nahi theek hai", "wo aaya hi nahi" are talk.
            val vague = !talk && m.has(noWords) && (pointing || w.size <= 3 || m.pinned != null) && (m.pinned != null || !m.s.lastShown.trim().endsWith("?")) &&
                !m.has(yesWords) && !m.has(giveWords) && !m.has(takeWords)
            return if (vague) askFix(m, targets) else null
        }
        if (targets.size > 1 && (new != null || person != null || item != null) && targets.map { it.person.lowercase() + it.item + it.amount }.distinct().size > 1)
            return LocalAgent.Reply("Which one: " + listed(targets.take(4).map { said(it) }) + "?")
        val changes = mutableListOf<String>()
        for (list in targets.groupBy { counted(it) }.values) {
            val set = if (new == null) JSONObject() else valueSet(m, list.first(), new).also { changes += it.second }.first
            person?.let { set.put("person", it) }
            date?.let { set.put("date", it) }
            type?.let { set.put("type", it) }
            item?.let { set.put("item", title(it)) }
            (cat ?: kind?.takeIf { it == type }?.let { kindCategory(it, list.first()) })?.let { set.put("category", it) }
            val r = m.s.use("update_entries", JSONObject().put("ids", JSONArray(list.map { it.id })).put("set", set))
            if (r.has("error")) return LocalAgent.Reply("That could not be changed: " + r.optString("error") + ".")
        }
        item?.let { changes += title(it) }
        person?.let { changes += if (newcomer != null) "the new person $it" else it }
        if (cat == null) type?.let { changes += typeWords[it] ?: it }
        if (item == null) cat?.let { changes += it }
        val day = date?.let { dayText(it, m.s.now) }
        return LocalAgent.Reply(if (changes.isEmpty()) "Moved to $day." else "Changed to " + changes.distinct().joinToString(", ") + (day?.let { ", dated $it" } ?: "") + ".")
    }

    /**
     * The number said, set on [e] as the AI would: on counted work or goods it is the count, or the rate when "rate" or
     * "hisab" is said (money words: the rate that gives that amount); the app works out the amount. With its words for the reply.
     */
    private fun valueSet(m: Msg, e: Entry, n: Double): Pair<JSONObject, String> = when {
        counted(e) && m.has(rateWords) -> JSONObject().put("rate", n) to "rate " + amountText(n)
        counted(e) && m.has(moneyWords) -> JSONObject().put("rate", n / (if (e.unit == "1000") e.qty / 1000 else e.qty)) to amountText(n)
        counted(e) -> JSONObject().put("qty", n) to amountText(n) + (if (e.item.isNotBlank()) " " + e.item else "")
        else -> JSONObject().put("amount", n) to amountText(n)
    }

    /** "ye naya tariq hai", "alag tariq hai", "tariq new person": a new person, never a saved one with that word. */
    private fun newcomer(m: Msg): String? {
        val w = m.w
        val i = w.indexOfFirst { it in newWords }
        if (i < 0) return null
        val after = w.drop(i + 1).dropWhile { it in notNames && !nameLike(it, m, savedToo = true) }.takeWhile { nameLike(it, m, savedToo = true) }
        val before = w.take(i).takeLastWhile { nameLike(it, m, savedToo = true) }
        val name = after.ifEmpty { before }
        return if (name.isEmpty()) null else named(name)
    }

    /** "ye farooq ko diye thay": an unsaved name said with ko, se, ne or ka. */
    private fun markedName(m: Msg): String? {
        val w = m.w
        val taken = m.people.flatMap { (it.from..it.to).toList() }.toSet()
        val i = w.indices.firstOrNull { i -> i !in taken && nameLike(w[i], m) && (w.getOrNull(i + 1) in markers || w.getOrNull(i - 1) in setOf("to", "from")) } ?: return null
        return named(listOf(w[i]))
    }

    /** "mile thay" on a Paid entry: Received; "diye thay" on a Received one: Paid. "aaya" is money only with a money word or amount ("wo aaya hi nahi" is talk). */
    private fun typeSaid(m: Msg, targets: List<Entry>): String? {
        val give = m.has(giveWords)
        val take = m.w.any { it in takeWords && (it !in comeWords || m.has(moneyWords) || numbersSaid(m).isNotEmpty()) }
        if (give == take) return null
        return when {
            take && targets.all { it.type == Type.DIYA } -> if (m.has(loanWords)) "borrowed" else "received_back"
            give && targets.all { it.type == Type.WAPIS_MILA || it.type == Type.LIYA } -> "lent"
            else -> null
        }
    }

    /** "What should it be…?" about [list], kept so the answer ("70 tha", "kal ka tha") changes it; an older entry is named. */
    private fun askFix(m: Msg, list: List<Entry>): LocalAgent.Reply {
        m.s.notes.filter = JSONObject().put("pending", "fix").put("ids", JSONArray(list.map { it.id })).toString()
        val named = if (list.size == 1 && list[0].id !in m.s.justSaved) " for " + option(list[0], m.s.now) else ""
        return LocalAgent.Reply("What should it be$named: the amount, the day or the person?")
    }

    /** The category an entry turned into [kind] gets: income is Cash In; spending is guessed from its thing, else Other. */
    private fun kindCategory(kind: String, e: Entry): String =
        if (kind == "income") Cat.TANKHWAH.label else Parser.guessCategory(e.item)?.first?.label ?: Cat.OTHER.label

    /** Where the new category is said: the last category word that is not what it was ("transport se", "khana nahi"); "ghar" only as a category. */
    private fun catAt(m: Msg): Int? = m.w.indices.lastOrNull { i -> catWords[m.w[i]] != null && !was(m.w, i) && (m.w[i] !in looseCats || asCategory(m.w, i)) }

    /** "ghar ka kharcha", "food mein", "category rent", "food kar do": the word at [i] said as a category. */
    private fun asCategory(w: List<String>, i: Int): Boolean {
        var j = i + 1
        while (w.getOrNull(j) in setOf("ka", "ki", "ke", "kaa")) j++
        val next = w.getOrNull(j)
        return "category" in w || next in expenseWords || next in inWords || next in doWords || next in makeWords || w.getOrNull(i - 1) in setOf("to", "into", "in")
    }

    /** "kharcha nahi income thi", "kharche se income mein", "kharcha bana do": the kind (expense or income) it should be. */
    private fun kindSaid(m: Msg): String? {
        val w = m.w
        val i = w.indices.lastOrNull { i -> (w[i] in expenseWords || w[i] in incomeWords) && !was(w, i) } ?: return null
        return if (w[i] in incomeWords) "income" else "expense"
    }

    /**
     * Words none of these lists know that name no one and nothing saved ("kaam", "garmi", "pump", "cup"): the message is about
     * something else, so a day or kind said with them is talk.
     */
    private fun strange(m: Msg): List<String> {
        val taken = m.people.flatMap { (it.from..it.to).toList() }.toSet()
        return m.w.filterIndexed { i, x -> i !in taken && x.length >= 2 && x[0].isLetter() && x !in keywords && Normalizer.root(x) !in keywords &&
            x !in catWords && x !in fillers && daysBack(x) == null && !isDelete(x) && narrowWords(m.all, listOf(x)).isEmpty() &&
            runCatching { Parser.extractDate(x, m.s.now).first }.getOrNull() == null }
    }

    /** "petrol wali entry galat hai", "last entry galat hai": what is wrong in the entry named is asked, which one first when several fit. */
    private fun wrong(m: Msg): LocalAgent.Reply? {
        if (m.just.isNotEmpty() || m.asking || !m.has(entryWords) || !m.has(wrongWords) || strange(m).isNotEmpty() || m.has(giveWords + takeWords)) return null
        m.people.firstOrNull { it.choices.isNotEmpty() }?.let { return which(it) }
        val d = describe(m)
        val last = lastSaid(m)
        val list = when {
            last != null -> (if (d.any) narrow(m, d, m.all) else m.all).sortedByDescending { it.createdAt }.take(last)
            d.any -> located(m, d)
            else -> return null
        }
        if (list.isEmpty()) return notFound(m)
        if (list.size > 1) return LocalAgent.Reply("Which one: " + listed(list.take(4).map { option(it, m.s.now) }) + "?")
        return askFix(m, list)
    }

    /**
     * "groceries ki date kal kar do", "electricity ki category rent kar do", "tea ko kharche se income mein kar do", "commission 700
     * ko kal ki bana do", "tea wali entry kal ki nahi parso ki thi": an older entry's day, category or kind. What it was ("kal se",
     * "kal ki nahi", "food se", "700 ko", "300 aur 60 wali") picks the entries; a thing's category moves all of that thing.
     */
    private fun alter(m: Msg): LocalAgent.Reply? {
        val w = m.w
        val verb = m.has(doWords) || m.has(makeWords) || m.has(putWords)
        if (m.asking || !(verb || m.has(pastWords)) || m.has(giveWords) || m.has(takeWords) || m.has(nameWords)) return null
        val days = w.indices.filter { daysBack(w[it]) != null }
        val newDay = days.lastOrNull { !was(w, it) && settled(w, it) }?.let { dayOf(m.s.now - daysBack(w[it])!! * DAY) }
        val oldDay = days.firstOrNull { was(w, it) }?.let { dayOf(m.s.now - daysBack(w[it])!! * DAY) }
        val cat = w.indices.lastOrNull { i -> catWords[w[i]] != null && !was(w, i) && asCategory(w, i) && settled(w, i) }?.let { catWords[w[it]] }
        val oldCat = w.indices.firstOrNull { i -> catWords[w[i]] != null && was(w, i) }?.let { catWords[w[it]] }
        val kind = w.indices.lastOrNull { i -> (w[i] in expenseWords || w[i] in incomeWords) && !was(w, i) && settled(w, i) }?.let { if (w[it] in incomeWords) "income" else "expense" }
        if (newDay == null && cat == null && kind == null) return null
        // "biryani ki category food kar do": nothing saved by that name.
        if (strange(m).isNotEmpty()) return if (verb && m.has(fieldWords)) notFound(m) else null
        // Every number names an entry ("700 ko", "60 wali", "300 aur 60"); one to set is a new amount, for [change].
        val at = amountsAt(m)
        if (at.any { w.getOrNull(it + 1) !in waliWords + setOf("ko", "aur", "and", "ki", "ka", "ke") }) return null
        val amounts = at.map { m.num(it)!! }.distinct()
        val last = lastSaid(m)
        val d0 = describe(m)
        val d = Described(d0.persons, oldDay, oldDay, amounts.singleOrNull(), emptyList(), d0.words.filter { it !in catWords })
        if (d.persons.isEmpty() && amounts.isEmpty() && last == null && d.words.isEmpty() && m.pinned == null) return null
        m.people.firstOrNull { it.choices.isNotEmpty() }?.let { return which(it) }
        // Amounts alone ("300 aur 60 wali") pick from the list just shown first.
        val shown = if (amounts.isNotEmpty() && d.words.isEmpty() && d.persons.isEmpty() && m.s.previous.isNotBlank())
            runCatching { found(m, JSONObject(m.s.previous)) }.getOrNull().orEmpty() else emptyList()
        var list = when {
            last != null -> (if (d.any) narrow(m, d, m.all) else m.all).sortedByDescending { it.createdAt }.take(last)
            amounts.size > 1 -> amounts.flatMap { a -> located(m, d.copy(amount = a)).let { l -> l.filter { it in shown }.ifEmpty { l } } }.distinctBy { it.id }
            else -> located(m, d).let { l -> l.filter { it in shown }.ifEmpty { l } }
        }
        oldCat?.let { c -> list.filter { it.category.label == c }.takeIf { it.isNotEmpty() }?.let { list = it } }
        if (kind != null) list = list.filter { it.type == Type.KHARCHA || it.type == Type.AAMDANI }
        else if (cat != null) list = list.filter { it.type == Type.KHARCHA }
        if (list.isEmpty()) return if (cat != null && kind == null && located(m, d).isNotEmpty()) LocalAgent.Reply("Only spending has a category.") else notFound(m)
        // A thing's category is all of it ("petrol ko food mein daal do"); a day or kind is one entry, asked when several fit.
        val whole = cat != null && newDay == null && kind == null && d.persons.isEmpty() && amounts.isEmpty() && oldDay == null && last == null
        if (list.size > 1 && !whole && amounts.size < list.size && !m.has(allWords) && !m.has(manyEntries) && m.pinned == null)
            return LocalAgent.Reply("Which one: " + listed(list.take(4).map { option(it, m.s.now) }) + "?")
        val set = JSONObject()
        val parts = mutableListOf<String>()
        newDay?.let { day -> parts += "dated " + dayText(day, m.s.now); if (list.any { dayOf(it.date) != day }) set.put("date", day) }
        kind?.let { k -> parts += if (k == "income") "income" else "an expense"; if (list.any { typeOf[k] != it.type }) set.put("type", k).put("category", cat?.takeIf { k == "expense" } ?: kindCategory(k, list.first())) }
        if (kind != "income") cat?.let { c -> parts += "in $c"; if (list.any { it.category.label != c }) set.put("category", c) }
        val what = if (whole) list.first().item else if (list.size == 1) said(list[0]) else "${list.size} entries"
        val be = if (list.size > 1 && !whole) "are" else "is"
        if (set.length() == 0) return LocalAgent.Reply("$what $be already " + parts.joinToString(", ") + ".")
        val r = m.s.use("update_entries", JSONObject().put("ids", JSONArray(list.map { it.id })).put("set", set))
        if (r.has("error")) return LocalAgent.Reply("That could not be changed: " + r.optString("error") + ".")
        return LocalAgent.Reply("$what $be now " + parts.joinToString(", ") + ".")
    }

    /** The value at [i] is what the entry should be: "kal kar do", "kal ki bana do", "income mein kar do", "parso ki thi", "date kal". */
    private fun settled(w: List<String>, i: Int): Boolean {
        var j = i + 1
        while (w.getOrNull(j) in setOf("ka", "ki", "ke", "kaa") || w.getOrNull(j) in inWords || w.getOrNull(j) in expenseWords) j++
        val next = w.getOrNull(j)
        return next in doWords || next in makeWords || next in putWords || next in pastWords || w.getOrNull(i - 1) in dateWords
    }

    // ---------- changes to older entries ----------

    /** "kal wali chai 5 ki jagah 8 kar do", "petrol 60 ko 70 kar do", "hamid wali entry 400 kar do". */
    private fun change(m: Msg): LocalAgent.Reply? {
        val w = m.w
        if (m.asking) return null
        val numbers = numbersSaid(m)
        val (old, new) = oldAndNew(m, numbers)
        if (new == null) return movePerson(m)
        if (!(m.has(doWords) || m.has(jagahWords) || m.has(noWords) || m.has(shouldWords))) return null
        val wali = w.any { it in setOf("wali", "wala", "wale", "vali", "wli") }
        if (old == null && !(m.has(entryWords) || wali)) return null
        // "entry kar do chai 40", "entry karo bijli 3000": a new entry asked for, not a change.
        if (old == null && w.firstOrNull() in entryWords && w.getOrNull(1) in doWords && !wali && lastSaid(m) == null && !m.has(noWords) && !m.has(jagahWords)) return null
        val d = describe(m)
        val withOld = d.copy(amount = old)
        // "aakhri entry 50 ki kar do", "pichli entry ki amount 70 karo": the newest.
        val last = lastSaid(m)
        if (!withOld.any && last == null) return null
        m.people.firstOrNull { it.choices.isNotEmpty() }?.let { return which(it) }
        val list = if (last != null) (if (withOld.any) narrow(m, withOld, m.all) else m.all).sortedByDescending { it.createdAt }.take(last) else located(m, withOld)
        // "hamid ko 500 nahi 5000 diye" with no such 500: the amount put right as it was said, a new entry.
        if (list.isEmpty() && old != null && last == null && m.just.isEmpty() && inlineFix(m)) return null
        if (list.isEmpty()) return notFound(m)
        if (list.size > 1) return LocalAgent.Reply("Which one: " + listed(list.take(4).map { option(it, m.s.now) }) + "?")
        val e = list[0]
        val r = m.s.use("update_entries", JSONObject().put("ids", JSONArray(listOf(e.id))).put("set", valueSet(m, e, new).first))
        if (r.has("error")) return LocalAgent.Reply("That could not be changed: " + r.optString("error") + ".")
        val now = r.optJSONArray("entries")?.optJSONObject(0)
        return LocalAgent.Reply("Changed " + e.person.ifBlank { e.item } + " from " + amountText(e.amount) + " to " + amountText(now?.optDouble("amount", new) ?: new) + ".")
    }

    /** "500 nahi 5000 diye": a number put right as it is said, then the verb of money that moved. */
    private fun inlineFix(m: Msg): Boolean {
        val w = m.w
        return w.indices.any { i -> m.num(i) != null && w.getOrNull(i + 1) in noWords && m.num(i + 2) != null } && !m.has(entryWords) && !m.has(pronouns) &&
            (m.has(giveWords) || m.has(takeWords) || w.any { it in setOf("dalwaya", "dalwaye", "kharida", "kharidi", "khaya", "piya", "bhara", "lagaye", "lage") })
    }

    /** "kal wali hamid ki entry zubair ke khate mein daal do": an older entry put under another person. */
    private fun movePerson(m: Msg): LocalAgent.Reply? {
        val saved = m.people.filter { it.choices.isEmpty() }.distinctBy { it.name }
        val pointed = m.has(entryWords) || m.w.any { it in setOf("wali", "wala", "wale", "vali") }
        if (saved.size != 2 || !pointed || !(m.has(khataWords) || m.has(nameWords)) || !(m.has(putWords) || m.has(doWords))) return null
        val (from, to) = saved
        val list = located(m, describe(m).copy(persons = listOf(from.name)))
        if (list.isEmpty()) return notFound(m)
        if (list.size > 1 && !m.has(allWords) && !m.w.contains("entries"))
            return LocalAgent.Reply("Which one: " + listed(list.take(4).map { option(it, m.s.now) }) + "?")
        val r = m.s.use("update_entries", JSONObject().put("ids", JSONArray(list.map { it.id })).put("set", JSONObject().put("person", to.name)))
        if (r.has("error")) return LocalAgent.Reply("That could not be changed: " + r.optString("error") + ".")
        return LocalAgent.Reply(if (list.size == 1) "Moved " + said(list[0]) + " to " + to.name + "." else "Moved ${list.size} entries to ${to.name}.")
    }

    // ---------- what a message says about entries ----------

    /** What a message picks entries by: people, a day or month, an amount, a kind, and other words. */
    private data class Described(val persons: List<String>, val from: String?, val to: String?, val amount: Double?, val types: List<String>, val words: List<String>) {
        val any get() = persons.isNotEmpty() || from != null || amount != null || words.isNotEmpty()
        val day get() = if (from != null && from == to) from else null
    }

    private fun describe(m: Msg): Described {
        val w = m.w
        val (from, to) = period(m)
        val taken = m.people.flatMap { (it.from..it.to).toList() }.toSet()
        val nums = numbersSaid(m)
        val words = w.filterIndexed { i, x -> i !in taken && x[0].isLetter() && x.length >= 3 && x !in keywords && !isDelete(x) && Normalizer.root(x) !in keywords }
        return Described(m.people.filter { it.choices.isEmpty() }.map { it.name }, from, to, nums.singleOrNull(), typesSaid(m), words)
    }

    /** The day or month said, as yyyy-MM-dd bounds. */
    private fun period(m: Msg): Pair<String?, String?> {
        val w = m.w
        val now = m.s.now
        val day = 86_400_000L
        fun d(ms: Long) = dayOf(ms)
        // "parso ka nahi kal ka tha", "kal se aaj": the day it is, not the one denied or left.
        val days = w.indices.filter { daysBack(w[it]) != null }
        (days.lastOrNull { !denied(w, it) && !leaving(w, it) } ?: days.firstOrNull())?.let { i -> return d(now - daysBack(w[i])!! * day).let { it to it } }
        val week = w.indices.firstOrNull { w[it] in weekWords }
        if (week != null) {
            val before = w.getOrNull(week - 1) in setOf("pichle", "pichhle", "last", "previous", "pichla", "guzre")
            return if (before) d(now - 13 * day) to d(now - 7 * day) else d(now - 6 * day) to d(now)
        }
        val month = w.indices.firstOrNull { w[it] in monthWords }
        if (month != null) {
            val c = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.DAY_OF_MONTH, 1) }
            if (w.getOrNull(month - 1) in setOf("pichle", "pichhle", "last", "previous", "guzre", "pichla")) {
                c.add(Calendar.MONTH, -1)
                val end = Calendar.getInstance().apply { timeInMillis = c.timeInMillis; set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH)) }
                return d(c.timeInMillis) to d(end.timeInMillis)
            }
            if (w.getOrNull(month - 1) in setOf("is", "iss", "this", "current")) return d(c.timeInMillis) to d(now)
        }
        val text = w.joinToString(" ")
        val (ms, _) = runCatching { Parser.extractDate(text, now) }.getOrDefault(null to text)
        return if (ms != null) d(ms) to d(ms) else null to null
    }

    /** Numbers said for amounts: not a day ("3 november"), minutes, a count of entries or a row. */
    private fun numbersSaid(m: Msg): List<Double> = amountsAt(m).map { m.num(it)!! }

    /**
     * Where amounts are said: not a day ("3 november"), a clock time ("6 baje", and the "5" of "5 nahi 6 baje"), a count of
     * people or cups, a phone number ("0300 1234567"), minutes, a count of entries or a row.
     */
    private fun amountsAt(m: Msg): List<Int> {
        val w = m.w
        return w.indices.filter { i ->
            val n = m.num(i) ?: return@filter false
            val next = w.getOrNull(i + 1)
            val prev = w.getOrNull(i - 1)
            val rows = next in manyEntries || (next in entryWords && n < 10)
            !(next in monthNames || prev in monthNames || next in dateWords || next in minuteWords || next in hourWords || rows || notMoney(m, i) ||
                Normalizer.root(prev ?: "") == "last" || prev in setOf("latest", "newest", "recent") || next == "din" || next == "days" || next == "day")
        }
    }

    /** The number at [i] is a clock time, a count of people or cups, or a phone number; "5" too in "5 nahi 6 baje". */
    private fun notMoney(m: Msg, i: Int): Boolean {
        val w = m.w
        fun phone(i: Int): Boolean = m.num(i) != null && '.' !in w[i] && ((w[i].startsWith("0") && w[i].length >= 3) || w[i].length >= 10 ||
            (w.getOrNull(i - 1) in phoneWords && w[i].length >= 7) || (i > 0 && phone(i - 1)))
        fun counts(i: Int) = m.num(i) != null && (w.getOrNull(i + 1).let { it in countWords || Normalizer.root(it ?: "") == "baje" } || phone(i))
        return counts(i) || ((w.getOrNull(i + 1) in notWords || w.getOrNull(i + 1) in setOf("ya", "or", "se", "to")) && counts(i + 2))
    }

    /** The wrong value and the right one: "500 nahi 400", "5 ki jagah 8", "60 ko 70 kar do", "change 60 to 70", "400 instead of 500". */
    private fun oldAndNew(m: Msg, numbers: List<Double>): Pair<Double?, Double?> {
        if (numbers.isEmpty()) return null to null
        if (numbers.size == 1) return null to numbers[0]
        val w = m.w
        val first = w.indices.first { m.num(it) == numbers[0] }
        val second = w.indices.last { m.num(it) == numbers[1] }.coerceAtLeast(first + 1)
        val between = w.subList(first + 1, second)
        // "300 aur 60 wali", "chai 20 aur nashta 50": two entries, not an old amount and a new one.
        if (between.any { it in setOf("aur", "and", "or", "ya") }) return null to null
        val after = w.getOrNull(second + 1)
        return if (between.any { it == "instead" || it == "not" } || (after in noWords && between.none { it in noWords })) numbers[1] to numbers[0] else numbers[0] to numbers[1]
    }

    /** Kinds of entry the words say ("diya" lent, "mile" received_back, "kharcha" expense…), for picking among several. */
    private fun typesSaid(m: Msg): List<String> {
        val out = mutableListOf<String>()
        if (m.has(giveWords) || m.has(setOf("advance"))) out += "lent"
        if (m.has(takeWords)) out += "received_back"
        if (m.has(setOf("kharcha", "kharche", "expense", "kharch"))) out += "expense"
        if (m.has(incomeWords)) out += "income"
        if (m.has(setOf("kaam", "work"))) out += "work"
        if (m.has(setOf("sale", "becha", "bechi", "beche", "sold"))) out += "sale"
        return out
    }

    /** The entries a description finds: find_entries by people, days and amount, then narrowed by the other words and kind. */
    private fun located(m: Msg, d: Described): List<Entry> {
        m.pinned?.let { return it }
        val p = JSONObject()
        if (d.persons.isNotEmpty()) p.put("persons", JSONArray(d.persons))
        d.from?.let { p.put("from", it) }
        d.to?.let { p.put("to", it) }
        d.amount?.let { p.put("min_amount", it).put("max_amount", it) }
        return narrow(m, d, found(m, p))
    }

    /** [list] narrowed by the words and kind said, keeping what fits when a narrowing would leave nothing. */
    private fun narrow(m: Msg, d: Described, list: List<Entry>): List<Entry> {
        var out = list.filter { e ->
            (d.persons.isEmpty() || d.persons.any { it.equals(e.person.trim(), true) }) &&
                (d.amount == null || near(e.amount, d.amount) || near(e.qty, d.amount)) &&
                (d.from == null || dayOf(e.date) >= d.from) && (d.to == null || dayOf(e.date) <= d.to)
        }
        if (d.words.isNotEmpty()) {
            val byWords = narrowWords(out, d.words)
            // A saved thing said ("kal wali petrol entry") is never left out: none of it that day is none at all.
            val thing = d.words.any { narrowWords(m.all, listOf(it)).isNotEmpty() }
            out = if (byWords.isNotEmpty() || thing || d.persons.isEmpty() && d.amount == null && d.from == null) byWords else out
        }
        if (out.size > 1 && d.types.isNotEmpty()) out.filter { e -> d.types.any { typeOf[it] == e.type } }.takeIf { it.isNotEmpty() }?.let { out = it }
        return out
    }

    /** Entries whose item, note or category is one of [words] ("chai" finds Tea, "khana" Food). */
    private fun narrowWords(list: List<Entry>, words: List<String>): List<Entry> {
        val byItem = list.filter { e ->
            val parts = (e.item + " " + e.note).lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotBlank() }
            words.any { w -> parts.any { it == w || Normalizer.root(it) == Normalizer.root(w) || (w.length >= 4 && alike(w, it)) } }
        }
        if (byItem.isNotEmpty()) return byItem
        val cats = words.mapNotNull { catWords[it] }
        return list.filter { e -> e.category.label in cats }
    }

    /** find_entries with [picking]; every match, also beyond the 40 it lists. */
    private fun found(m: Msg, picking: JSONObject): List<Entry> {
        val r = m.s.use("find_entries", picking)
        if (r.optInt("not_shown", 0) == 0) {
            val ids = ids(r)
            return m.all.filter { it.id in ids }.sortedByDescending { it.date }
        }
        val from = picking.optString("from").takeIf { it.isNotBlank() }
        val to = picking.optString("to").takeIf { it.isNotBlank() }
        val minutes = picking.optInt("added_in_last_minutes", 0)
        val persons = picking.optJSONArray("persons")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val min = picking.optDouble("min_amount", Double.NaN)
        val max = picking.optDouble("max_amount", Double.NaN)
        return m.all.filter { e ->
            (from == null || dayOf(e.date) >= from) && (to == null || dayOf(e.date) <= to) && (minutes <= 0 || e.createdAt >= m.s.now - minutes * 60_000L) &&
                (persons.isEmpty() || persons.any { it.equals(e.person.trim(), true) }) && (min.isNaN() || e.amount >= min) && (max.isNaN() || e.amount <= max)
        }.sortedByDescending { it.date }
    }

    private fun ids(r: JSONObject): Set<String> = r.optJSONArray("entries")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("id") } }.orEmpty().toSet()

    // ---------- people ----------

    /** Saved people said in [m] (whole name, a word of it, a short form or a near spelling); a word several share gives its choices. */
    private fun peopleIn(m: Msg): List<Who> {
        val out = mutableListOf<Who>()
        val names = m.names.filter { it.isNotBlank() }.distinctBy { it.lowercase() }
        val parts = names.associateWith { it.lowercase(Locale.ROOT).split(Regex("""\s+""")) }
        var i = 0
        val w = m.w
        while (i < w.size) {
            val x = w[i]
            if (!nameLike(x, m, savedToo = true)) { i++; continue }
            val full = parts.filter { (_, p) -> p.size > 1 && w.subList(i, minOf(w.size, i + p.size)) == p }.maxByOrNull { it.value.size }
                ?: parts.filter { (_, p) -> p.size == 1 && p[0] == x }.entries.firstOrNull()
            if (full != null) { out += Who(i, i + full.value.size - 1, full.key); i += full.value.size; continue }
            var pool = names.filter { n -> parts.getValue(n).any { it == x } }
            if (pool.isEmpty()) pool = names.filter { n -> parts.getValue(n).filter { it.length >= 3 }.any { Understand.closeName(x, it) } }
            if (pool.isEmpty()) { i++; continue }
            // The words after it pick one of several ("salim raza", "salim khan").
            var end = i
            while (end + 1 < w.size && nameLike(w[end + 1], m, savedToo = true) && pool.any { n -> parts.getValue(n).any { it == w[end + 1] || Understand.closeName(w[end + 1], it) } }) end++
            val said = w.subList(i, end + 1)
            val best = if (pool.size > 1) pool.filter { n -> said.all { s -> parts.getValue(n).any { it == s || Understand.closeName(s, it) } } }
                .let { fit -> fit.filter { parts.getValue(it).size == said.size }.ifEmpty { fit } } else pool
            out += if (best.size == 1) Who(i, end, best[0]) else Who(i, end, title(x), best.ifEmpty { pool })
            i = end + 1
        }
        return out
    }

    /** A word that can be a person's name: letters, not an everyday word of these messages, not a thing in use. */
    private fun nameLike(x: String, m: Msg, savedToo: Boolean = false): Boolean =
        x.length >= 3 && x.all { it.isLetter() } && x !in notNames && Normalizer.root(x) !in notNames && !isDelete(x) && x !in catWords &&
            (savedToo || (x !in m.thingWords && Parser.guessCategory(x) == null))

    /** "Which Salim do you mean: Salim Khan or Salim Raza?", with the word as the names spell it. */
    private fun which(p: Who): LocalAgent.Reply {
        val word = p.choices.first().split(' ').firstOrNull { it.equals(p.name, true) || Understand.closeName(p.name.lowercase(Locale.ROOT), it.lowercase(Locale.ROOT)) } ?: p.name
        return LocalAgent.Reply("Which $word do you mean: " + listed(p.choices) + "?")
    }

    /** A new person's name as said, a misspelled common name put right ("akbr" from Urdu script: Akbar). */
    private fun named(words: List<String>) = title(words.joinToString(" ") { Understand.fixName(it)?.lowercase(Locale.ROOT) ?: it })

    // ---------- small helpers ----------

    /** Saved item names, most used first. */
    private fun items(all: List<Entry>): List<String> = all.map { it.item.trim() }.filter { it.isNotBlank() && it.lowercase() !in genericItems }
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.distinctBy { it.lowercase() }

    private fun alike(said: String, part: String) = said == part || Normalizer.root(said) == Normalizer.root(part) ||
        (part.length >= 4 && said.length >= 3 && (Understand.shortFor(said, part) || (Normalizer.distance(said, part) <= 1 && said.length >= 4)))

    private fun counted(e: Entry) = e.qty > 0 && e.rate > 0

    private fun near(a: Double, b: Double) = kotlin.math.abs(a - b) < 0.005

    private fun isDelete(x: String) = Normalizer.root(x) == "delete" || x in deleteWords

    private fun dayOf(ms: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    private fun dayText(day: String, now: Long): String = when (day) {
        dayOf(now) -> "today"
        dayOf(now - 86_400_000L) -> "yesterday"
        else -> runCatching { SimpleDateFormat("d MMM", Locale.US).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(day)!!) }.getOrDefault(day)
    }

    private fun amountText(n: Double) = if (n == Math.floor(n)) String.format(Locale.US, "%,d", n.toLong()) else String.format(Locale.US, "%,.2f", n)

    /** An entry as the chat names it: "Tea 15", "Hamid Akram 500". */
    private fun said(e: Entry) = e.person.ifBlank { e.item.ifBlank { e.category.label } } + " " + amountText(e.amount)

    private fun said(o: JSONObject) = o.optString("person").ifBlank { o.optString("item") } + " " + amountText(o.optDouble("amount", 0.0))

    private fun listed(names: List<String>) = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString(", ") + " or " + names.last()

    private fun title(x: String) = x.trim().split(Regex("""\s+""")).joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

    /** Roman, lower case, every number in digits ("2 hazar" 2000, "5k" 5000, "1,500" 1500, Urdu digits too). */
    private fun prepare(raw: String, roman: String): String {
        val digits = raw.map { c ->
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                in '०'..'९' -> '0' + (c - '०')
                else -> c
            }
        }.joinToString("")
        var t = (if (digits != raw) runCatching { Translit.toRoman(digits) }.getOrDefault(digits) else roman).lowercase(Locale.ROOT)
        t = t.replace(Regex("""(?<=\d),(?=\d{3}(?!\d))"""), "")
        t = t.replace(Regex("""(\d+(?:\.\d+)?)k(?![\p{L}])""")) { plain(it.groupValues[1].toDouble() * 1000) }
        t = t.replace(Regex("""(\d)(\p{L})"""), "$1 $2").replace(Regex("""(\p{L})(\d)"""), "$1 $2")
        t = t.replace(Regex("""(?<![\p{L}\d.])(\d+(?:\.\d+)?)\s+(sau|hundred|h+a*[zj]+a*r+|thousand|lakh|lac)(?![\p{L}])""")) { m ->
            val times = when (m.groupValues[2]) { "sau", "hundred" -> 100.0; "lakh", "lac" -> 100_000.0; else -> 1000.0 }
            plain(m.groupValues[1].toDouble() * times)
        }
        return runCatching { NumberWords.convert(t) }.getOrDefault(t)
    }

    private fun plain(n: Double) = if (n == Math.floor(n)) n.toLong().toString() else n.toString()

    private val WORD = Regex("""\d+(?:\.\d+)?|[\p{L}\p{M}]+|\?""")
    private val PENDING = Regex("""(to Trash\?|or say yes\.)\s*$""")
    /** The app's answers to a change and to a new name, read by [undoChange]. */
    private val CHANGED = Regex("""Changed (.+) from ([\d,.]+) to ([\d,.]+)\.""")
    private val RENAMED = Regex("""(.+) is now (.+)\.""")

    // ---------- words ----------

    private val pronouns = setOf("ye", "yeh", "yah", "ya", "yahi", "yehi", "is", "isko", "isse", "ise", "isay", "isey", "iska", "iski", "iske", "ase",
        "isku", "us", "usko", "usay", "usey", "uska", "uski", "wo", "woh", "vo", "voh", "wohi", "it", "this", "that", "these", "those", "inko", "unko", "inhe", "inhen")
    private val pastWords = setOf("tha", "thi", "the", "thay", "thain", "thin", "thy", "thee", "was", "were")
    private val isWords = setOf("hai", "hain", "he", "hy", "h", "is", "are", "be", "should", "hona", "hone", "chahiye", "chahie", "chaiye")
    private val noWords = setOf("nahi", "nahin", "nhi", "nai", "nahee", "nehi", "nae", "no", "nope", "not", "galat", "ghalat", "glt", "galt", "wrong",
        "sorry", "oops", "actually", "asal", "asl", "balki", "correction", "mistake", "ghalti", "galti")
    /** A plain no, that denies the word before it ("kal ka nahi"). */
    private val notWords = setOf("nahi", "nahin", "nhi", "nai", "nahee", "nehi", "nae", "no", "nope", "not")
    private val wrongWords = setOf("galat", "ghalat", "glt", "galt", "wrong")
    private val waliWords = setOf("wala", "wali", "wale", "vali", "wli", "walay", "waly")
    private val doWords = setOf("kar", "karo", "kardo", "krdo", "kr", "kro", "karde", "kardein", "karden", "kardena", "kariye", "kijiye", "karein", "karen",
        "likho", "likh", "likhdo", "rakho", "rakh", "rakhdo", "set", "make", "change", "badal", "badlo", "badaldo", "update", "edit", "fix", "correct")
    private val yesWords = setOf("haan", "han", "haa", "ha", "hn", "haanji", "ji", "jee", "jii", "g", "gi", "jj", "yes", "yeah", "yep", "yup", "ok", "okay", "okk", "theek", "thik",
        "sahi", "bilkul", "zaroor", "zarur", "done", "confirm", "sure", "go", "ahead", "do", "dein", "den", "de")
    private val politeWords = setOf("please", "plz", "pls", "bhai", "yaar", "yar", "jaldi", "abhi", "them", "all", "everything", "sab", "hi", "hai", "hain",
        "mujhe", "mjhe", "hamein", "humein", "karni", "karna", "karne", "honi", "hona", "hone")
    /** "5000 honi chahiye": what it should be. */
    private val shouldWords = setOf("chahiye", "chahye", "chaiye", "chahie", "chaahiye")
    private val bothWords = setOf("dono", "donon", "donoo", "both")
    private val allWords = setOf("sab", "sari", "saari", "sare", "saare", "sara", "saara", "tamam", "tmam", "all", "every", "everything", "poori", "puri", "sabhi", "saray", "sarey", "dono", "both")
    private val entryWords = setOf("entry", "entries", "entri", "entrie", "entery", "antry", "intry", "entr", "entriyan", "entrian", "entris", "antrian", "antriyan", "intriyan", "record", "records", "transaction", "transactions",
        "indraj", "andraj")
    private val manyEntries = setOf("entries", "entriyan", "entrian", "antrian", "antriyan", "intriyan", "entris", "records", "transactions")
    private val restoreWords = setOf("restore", "restor", "ristor", "ristore", "recover", "undelete")
    /** Delete words that also settle, deduct or talk ("hisab clear", "advance kaat lo", "sab clear hai"): see [deleteSaid]. */
    private val softDelete = setOf("clear", "saaf", "khatam", "khtam", "khatm", "kaat", "kato", "kaato", "katdo", "kaatdo", "nikal", "nikalo", "nikaldo", "cancel")
    private val settleWords = setOf("clear", "cleared", "saaf", "barabar", "brabar", "chukta", "chuka", "chukaya", "chukay", "settle", "settled", "khatam", "nipta", "nipat")
    /** Words after a delete word that tell it was done, not asked: "delete ho gaya", "clear hai". */
    private val doneWords = setOf("ho", "hua", "hui", "hue", "hogaya", "hogya", "hogayi", "gaya", "gayi", "gaye", "hai", "hain", "tha", "thi")
    private val deleteWords = setOf("delete", "deleted", "hata", "hta", "htao", "hatado", "htado", "hatana", "hatao", "mita", "mitado", "mitana", "mitao", "remove", "remov",
        "erase", "cancel", "khatam", "khtam", "khatm", "trash", "udao", "uda", "urao", "ura", "kaat", "kato", "kaato", "katdo", "kaatdo", "saaf", "clear", "del", "dlt", "nikal", "nikalo", "nikaldo")
    private val backWords = setOf("wapas", "wapis", "vapas", "vapis", "waps", "wps", "wapass", "wapes", "back")
    private val bringWords = setOf("la", "lao", "laao", "laa", "le", "lay", "laye", "layen", "lana", "lado", "laado", "lena", "aao", "ao", "lau")
    private val askWords = setOf("kitna", "kitne", "kitni", "kya", "kia", "kaun", "kon", "konsa", "konsi", "kis", "kab", "kahan", "kaise", "kesay", "how", "what", "who",
        "which", "when", "where", "why", "batao", "bata", "btao", "dikhao", "dikha", "show", "tell", "kyun", "kyon")
    private val fieldWords = setOf("amount", "raqam", "rakam", "date", "tarikh", "tareekh", "din", "rate", "qty", "count", "ginti", "tadaad", "person", "banda", "category", "item")
    private val rateWords = setOf("rate", "hisab", "hisaab", "per", "fi", "each", "har")
    private val moneyWords = setOf("rupay", "rupaye", "rupees", "rs", "pkr", "paise", "paisay", "amount", "raqam", "total", "riyal")
    private val newWords = setOf("naya", "nya", "nia", "nayi", "naye", "new", "alag", "alehda", "alehdah", "alaihda", "alahida", "dusra", "doosra", "dusri", "doosri", "another", "different")
    private val markers = setOf("ko", "se", "ne", "ka", "ki", "ke", "say", "sy", "ny", "nay")
    private val giveWords = setOf("diye", "diya", "di", "dia", "diay", "dye", "gave", "given", "paid", "bheje", "bheja")
    private val takeWords = setOf("mile", "mila", "mili", "liye", "liya", "li", "lia", "received", "got", "aaye", "aaya", "aye", "aya")
    /** "aaya": came, money only with a money word or amount. */
    private val comeWords = setOf("aaye", "aaya", "aye", "aya")
    /** Words after a number that make it a count or a time, never money ("4 log", "2 cup", "3 saal", "1 sec"); clock times are read by [Normalizer.root]. */
    private val countWords = setOf("log", "logon", "aadmi", "admi", "bande", "cup", "cups", "glass", "saal", "sal", "year", "years", "dafa", "baar", "am", "pm",
        "sec", "secs", "seconds")
    /** Words before a long number that make it a phone number. */
    private val phoneWords = setOf("number", "whatsapp", "contact")
    private val loanWords = setOf("udhaar", "udhar", "loan", "qarz", "karz", "qarza")
    private val minuteWords = setOf("minute", "minutes", "min", "mins", "mint", "minat", "minton", "mnt")
    private val hourWords = setOf("ghanta", "ghante", "ghanton", "ghantay", "hour", "hours", "hr", "hrs")
    private val jagahWords = setOf("jagah", "jaga", "jgah", "instead")
    private val dateWords = setOf("date", "tarikh", "tareekh", "tarik", "taarikh")
    private val shareWords = setOf("pdf", "report", "statement", "print", "share", "bhejo", "send")
    private val weekWords = setOf("hafte", "hafta", "haftay", "hafty", "week")
    private val monthWords = setOf("mahine", "mahina", "mahinay", "month", "maheene", "mahene")
    /** "pehli", "dusri": the place in a "Which one?" list said in words. */
    private val pendingOrdinals = ordinals.filter { (k, v) -> v >= 0 && k[0].isLetter() }
    /** A month's name to its number (0 is January). */
    private val monthOf = mapOf("january" to 0, "jan" to 0, "february" to 1, "feb" to 1, "march" to 2, "mar" to 2, "april" to 3, "apr" to 3, "may" to 4,
        "june" to 5, "jun" to 5, "july" to 6, "jul" to 6, "august" to 7, "aug" to 7, "september" to 8, "sep" to 8, "sept" to 8, "october" to 9, "oct" to 9,
        "november" to 10, "nov" to 10, "december" to 11, "dec" to 11)
    private val monthNames = monthOf.keys
    private val khataWords = setOf("khata", "khate", "khaata", "khatta", "khaate", "khatay", "account", "accounts", "ledger")
    private val hisabWords = khataWords + setOf("hisab", "hisaab", "hesab", "balance")
    private val makeWords = setOf("bana", "banao", "banado", "banaen", "banayen", "banaye", "bnao", "bnado", "banana", "banaiye", "create", "make", "add")
    /** "hamid ka khata kholo", "open hamid's account": to look at an account, not to make one (that takes "naya" or "new" with it). */
    private val openWords = setOf("open", "kholo", "khol")
    private val putWords = setOf("daal", "dal", "daalo", "dalo", "daldo", "daaldo", "dalna", "daalna", "dalden", "daalden", "rakh", "rakho", "rakhdo", "add", "put", "move",
        "shift", "bhej", "bhejo", "include", "shamil", "mila", "milao", "bana", "banao", "banado")
    private val outWords = setOf("nikal", "nikalo", "nikaldo", "hata", "hatao", "hatado", "remove")
    private val inWords = setOf("mein", "me", "main", "men", "mai", "may", "ma", "mn", "in", "into", "to")
    private val oneWords = setOf("same", "merge", "mila", "milao", "milado", "jor", "jod", "jodo", "joro", "combine", "ikatha", "ikattha", "ekatha")
    private val expenseWords = setOf("expense", "expenses", "kharcha", "kharche", "kharchay", "kharch", "kharchon", "exp")
    private val incomeWords = setOf("income", "aamdani", "amdani", "kamai", "kamaai", "aamdan")
    private val groupWords = setOf("log", "logon", "wale", "workers", "drivers", "mazdoor", "mazdooron", "karigar", "dost", "friends", "family", "rishtedar", "mistri", "labour")
    private val accountFiller = setOf("ka", "ki", "ke", "kaa", "ek", "a", "an", "the", "for", "named", "called", "naam", "se", "mera", "meri", "mere", "hamara", "liye", "lie",
        "please", "plz", "do", "de", "dein", "den", "karo", "kar", "new", "hai", "chahiye", "of", "with", "us", "is", "mein", "me", "main", "bhi")
    private val nameWords = setOf("naam", "nam", "name", "nama", "naame")
    /** Verbs of a rename besides [doWords]: "naam badal ke … rakhna", "rename". */
    private val renameVerbs = setOf("rename", "bana", "banao", "banado", "badalke", "rakhna", "rakhdo", "likhdo")
    /** Words about a name, never a new one: "naam pura likho", "naam lamba hai", "naam yaad nahi". */
    private val notNewName = setOf("pura", "poora", "lamba", "chota", "chhota", "yaad", "pyara", "bohat", "bahut", "acha", "achha", "accha", "theek", "thik",
        "sahi", "galat", "ghalat")
    private val typeWords = mapOf("lent" to "Paid", "received_back" to "Received", "borrowed" to "Borrowed", "paid_back" to "Paid back", "expense" to "Expense", "income" to "Income")
    private val typeOf = mapOf("lent" to Type.DIYA, "received_back" to Type.WAPIS_MILA, "expense" to Type.KHARCHA, "income" to Type.AAMDANI, "work" to Type.PURCHASE, "sale" to Type.SALE)
    private val genericItems = setOf("loans", "cash in", "sales", "purchases", "other")
    private val usualBooks = mapOf(
        Sides.STAFF to setOf("staff", "staf", "istaf", "worker", "workers", "mazdoor", "mazdur", "labour", "labor", "employee", "employees", "karigar", "kaarigar", "mulazim", "mulazmeen", "naukar"),
        Sides.CUSTOMERS to setOf("customer", "customers", "kstmr", "kastamar", "kastmar", "kustomer", "costumer", "costumers", "custmer", "gahak", "gahek", "grahak", "client", "clients", "khareedar", "kharidar"),
        Sides.SUPPLIERS to setOf("supplier", "suppliers", "splar", "saplayar", "saplaiar", "suplayar", "sapplayar", "suplier", "supliers", "supplyer", "vendor", "vendors", "dealer", "dealers", "beopari"),
        Sides.PEOPLE to setOf("people", "personal")
    )
    /** Category words to the app's labels. */
    private val catWords = mapOf("food" to "Food", "khana" to "Food", "khane" to "Food", "transport" to "Transport", "safar" to "Transport", "rent" to "Rent",
        "kiraya" to "Rent", "bills" to "Bills", "bill" to "Bills", "bijli" to "Bills", "health" to "Health", "sehat" to "Health", "dawai" to "Health",
        "education" to "Education", "taleem" to "Education", "shopping" to "Shopping", "mobile" to "Mobile & Internet", "internet" to "Mobile & Internet",
        "gifts" to "Gifts & Charity", "charity" to "Gifts & Charity", "sadqa" to "Gifts & Charity", "assets" to "Assets", "other" to "Other", "fees" to "Fees & Govt",
        "ghar" to Cat.GHAR.label, "personal" to Cat.PERSONAL.label)
    /** Category words that are everyday words too ("ghar": home): a category only when said as one ([asCategory]). */
    private val looseCats = setOf("ghar", "personal")
    /** Small words of talk that no list here needs, never a sign the message is about something else ([strange]). */
    private val fillers = setOf("lo", "na", "naa", "ab", "phir", "sirf", "only", "just", "now", "aik", "pehle", "pehlay", "baad", "ago")
    private const val DAY = 86_400_000L
    private val todayWords = setOf("aaj", "aj", "today", "aajj")
    private val yesterdayWords = setOf("kal", "kl", "kall", "yesterday")
    private val dayBeforeWords = setOf("parso", "parson", "parsoon", "prso")

    /** How many days back a day word is ("kal": 1), or null. */
    private fun daysBack(x: String): Int? = when (x) { in todayWords -> 0; in yesterdayWords -> 1; in dayBeforeWords -> 2; else -> null }
    /** Small words that only join a sentence or fill it ("wali", "kal", "acha"), and the months. */
    private val glueWords = setOf("par", "pe", "aur", "and", "or", "to", "toh", "bhi", "hi", "wala", "wali", "wale", "vali", "wli", "jo", "jis", "jab", "ho",
        "hua", "hui", "gaya", "gayi", "gaye", "kal", "aaj", "parso", "parson", "kiya", "kiye", "last", "the", "for", "from", "with", "my", "mera", "meri", "mere",
        "today", "yesterday", "a", "an", "of", "on", "in", "at", "ek", "karna", "karni", "abhi", "undo", "acha", "accha", "achha", "achcha", "hmm", "umm", "um",
        "uh", "arre", "arey", "oh", "suno", "sun", "dekho", "chalo", "bas", "zara", "jara") + monthNames
    /** Every word these messages use to say what to do, never a thing or a name. */
    private val keywords = glueWords + pronouns + pastWords + isWords + noWords + doWords + yesWords + politeWords + allWords + entryWords + backWords +
        bringWords + askWords + fieldWords + rateWords + moneyWords + newWords + giveWords + takeWords + loanWords + minuteWords + hourWords + jagahWords +
        dateWords + monthWords + weekWords + khataWords + makeWords + openWords + putWords + outWords + inWords + expenseWords + incomeWords + nameWords + deleteWords + oneWords +
        markers + accountFiller + usualBooks.values.flatten()
    private val notNames = keywords + groupWords + setOf("advance", "udhaar", "udhar", "wapis", "kaam", "kam", "work", "sale",
        "becha", "rename", "merge", "same", "ban", "bane", "gaye", "mujhe", "mujh", "hum", "hamein", "apna", "apni", "dono", "sath", "saath", "sahab", "sahib",
        "lo", "pehle", "baad", "phir", "bas", "sirf", "only", "just", "now", "ab", "tab", "kuch", "koi", "aik", "hamara", "hamari", "mera", "banda", "person")
}
