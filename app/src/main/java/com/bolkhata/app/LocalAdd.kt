package com.bolkhata.app

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * New entries read by rule, without the AI: money with people, expenses, income, work and goods, several in one message.
 * The message is cut into clauses ("aur", commas, a finished verb); each clause gets its person (saved spelling, short
 * form, sound, or a new name), what happened, the amount or count and the day. All of it is saved with one add_entries,
 * as the AI would; a person and a number with nothing else get the option card (choose_kind).
 */
object LocalAdd : LocalAgent.Reader {

    override fun read(s: LocalAgent.Said): LocalAgent.Reply? {
        // The rate card's answer ("900 per 1000", or "ok" for the rate it showed): the message it asked about, read again with that rate.
        val rated = rateAnswer(s)
        // "haan" to the app's own check before a save ("Save it anyway?"): the message it asked about, saved as said.
        val sure = if (rated == null) confirmed(s) else null
        val back = rated?.first ?: sure ?: followUp(s)
        val raw = back ?: s.raw
        val roman = if (back == null) s.roman else runCatching { Translit.toRoman(back) }.getOrDefault(back)
        val prepared = prepare(raw, roman)
        // "juma ko", "pichle itwar": a day, unless someone saved is called so.
        val days = s.host.names().flatMap { it.lowercase(Locale.ROOT).split(' ') }.none { Parser.isWeekday(it) && it in words(prepared) }
        val (said, rest) = Parser.extractDate(prepared, s.now, days).let { (d, cut) -> if (d != null && cut.trim() != prepared.trim()) d to cut else null to prepared }
        val tokens = withoutTotal(putRight(words(rest)))
        if (tokens.isEmpty() || blocked(tokens)) return null
        val all = s.host.entries()
        // Urdu and Arabic script read letter by letter: the account's usual item is kept rather than the sound.
        val c = Ctx(s, all, if (raw.any { it in '\u0600'..'\u06FF' }) raw else null)
        c.date = said?.let { day(it) }
        c.sure = sure != null
        c.last = s.justSaved.toSet().let { ids -> all.firstOrNull { it.id in ids && it.person.isNotBlank() }?.person }
        c.shown = runCatching { JSONObject(s.previous).optJSONArray("persons") }.getOrNull()?.takeIf { it.length() == 1 }?.optString(0)?.ifBlank { null }
        val got = split(tokens).map { readClause(it, c) }
        if (got.any { it is Got.Lost }) return null
        got.firstOrNull { it is Got.Ask }?.let { return LocalAgent.Reply((it as Got.Ask).text) }
        val saves = got.filterIsInstance<Got.Save>().flatMap { it.entries }
        val choose = got.filterIsInstance<Got.Choose>()
        if (choose.isNotEmpty()) {
            if (choose.size > 1 || saves.isNotEmpty() || c.setups.isNotEmpty()) return null
            s.use("choose_kind", JSONObject().put("person", choose[0].person).put("number", choose[0].number))
            return LocalAgent.Reply("")
        }
        if (saves.isEmpty()) return null
        if (sure != null) saves.forEach { it.put("again", true) }
        else check(tokens, typed.containsMatchIn(raw), saves, c)?.let { return LocalAgent.Reply(it) }
        // A message that is one sale or work with no rate said: the chat asks for it every time, its card filled with the
        // last rate to keep or change (one person's rate may differ from another's). With more in the message (an advance
        // too, a second thing), the last rate is used and only a rate never known is asked; the answer goes on that one.
        val unrated = saves.filter { noRate(it) }.firstOrNull { saves.size == 1 || usualRate(it, c) == null }
        if (rated != null) unrated?.put("rate", rated.second)?.put("per_1000", rated.third)
        else unrated?.let { e ->
            val n = e.optDouble("qty", 0.0)
            val last = usualRate(e, c)?.let { " (last " + plain(it.rate) + (if (it.unit == "1000") " per 1000" else " each") + ")" }.orEmpty()
            return LocalAgent.Reply("What rate for " + plain(n) + " " + e.optString("item").ifBlank { "of them" } + last + "?")
        }
        s.notes.said = (s.notes.said + saves.flatMap { e -> listOf("amount", "qty").map { e.optDouble(it, 0.0) } }.filter { it > 0 }).distinct()
        c.setups.forEach { (book, name) -> s.use("put_in_account", JSONObject().put("account", book).put("people", JSONArray(listOf(name)))) }
        val out = s.use("add_entries", JSONObject().put("entries", JSONArray(saves)))
        if (out.has("error")) return LocalAgent.Reply("That could not be saved: " + out.optString("error") + ".")
        return LocalAgent.Reply(
            when {
                s.notes.added.isEmpty() && s.notes.skipped > 0 -> "That is already saved."
                s.notes.skipped > 0 -> "Saved; the same entry from a moment ago was not added again."
                c.setups.isNotEmpty() -> c.setups.joinToString(" ") { (book, name) -> "$name is in $book now." }
                else -> ""
            }
        )
    }

    // ---------- what a clause gives ----------

    private sealed class Got {
        /** Entries to save (add_entries JSON). */
        class Save(val entries: List<JSONObject>) : Got()
        /** A question back to the person. */
        class Ask(val text: String) : Got()
        /** A person and a number, nothing else: the option card. */
        class Choose(val person: String, val number: Double) : Got()
        /** Nothing to save in it ("aaj", "theek hai", "naya staff rashid hai"). */
        object Empty : Got()
        /** Numbers it could not place: the whole message is left to the older rules. */
        object Lost : Got()
    }

    /** The message read so far: who was named last, the day said, people put in accounts, new names. */
    private class Ctx(val s: LocalAgent.Said, val all: List<Entry>, val script: String?) {
        val setup: SideSetup = s.host.setup()
        val names: List<Pair<String, List<String>>> = s.host.names().map { it.trim() }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }
            .map { n -> n to n.lowercase(Locale.ROOT).split(Regex("""[^\p{L}]+""")).filter { it.length >= 2 } }
        val known: List<String> = Goods.known(all)
        /** Names said as new in this message ("naya staff rashid"), by their word. */
        val fresh = mutableMapOf<String, String>()
        /** People put in an account by this message: (account, name). */
        val setups = mutableListOf<Pair<String, String>>()
        var last: String? = null
        var lastKind: String? = null
        var lastGoods = false
        var lastWay: Char? = null
        /** The goods of the last goods entry, and the rate said for them ("… 1000 ke hisab se phir 3000 aur banai"). */
        var lastItem: String? = null
        var lastRate: Pair<Double, Boolean>? = null
        var date: String? = null
        /** The one person whose account the last look-up showed: "yahan 500 diye likh do" goes on it. */
        var shown: String? = null
        /** The person said yes to the app's own question about this message. */
        var sure = false
        /** What this message's entries so far add to each person's balance. */
        val moved = mutableMapOf<String, Double>()
    }

    /** Who a word of the message is. */
    private sealed interface Who

    /** One person named in a clause: the saved (or new) name, where its words are, and which way it goes ('T' to them, 'B' by them, 'F' from them). */
    private class Mention(val name: String, val from: Int, val to: Int, val way: Char?) : Who

    /** A word that fits two or more saved names. */
    private class Unsure(val word: String, val choices: List<String>) : Who

    /** One clause: its day, its people, its numbers and what happened. */
    private fun readClause(all: List<String>, c: Ctx): Got {
        relativeDay(all)?.let { c.date = if (it == 0) null else day(c.s.now - it * DAY) }
        val w = all.filter { it !in dayWords }.let { it.drop(okLead(it)) }
        if (w.isEmpty()) return Got.Empty
        // "mere pas 10000 thay": money one had, not money that moved.
        if (w.any { it in haveWords } && w.any { it in beWords } && w.none { it in giveWords || it in getWords || it in spendWords }) return Got.Empty
        val stated = statement(w)
        val isNew = w.any { it in newWords }
        val book = w.firstNotNullOfOrNull { bookWords[it] }
        val mentions = mutableListOf<Mention>()
        // "for kafeel", "kafeel ke liye": what the money was for, never a person.
        val forWords = forSpan(w)
        // "maine hamid ke liye aslam ko 1000 diye": a saved person it was for; it goes on their account when someone with none was paid.
        var forWho: Mention? = null
        var i = 0
        while (i < w.size) {
            if (i in forWords) { if (forWho == null) forWho = saved(w, i, c) as? Mention; i++; continue }
            when (val found = person(w, i, c, isNew && book != null)) {
                is Unsure -> return Got.Ask("Which " + found.word.replaceFirstChar { it.uppercase() } + " do you mean: " + listed(found.choices) + "?")
                is Mention -> { mentions += found; c.last = found.name; i = found.to }
                null -> i++
            }
        }
        // "yahan 300 diye likh do", "500 received me daal do" with someone's account just shown: on that account.
        if (mentions.isEmpty()) c.shown?.let { p -> here(w)?.let { at -> mentions += Mention(p, at, at + 1, null); c.last = p } }
        if (isNew && book != null) mentions.map { it.name }.distinct().filter { n -> c.fresh.values.contains(n) }.forEach { n ->
            if (c.setups.none { it.second == n }) c.setups += book to n
        }
        forWho?.takeIf { m -> mentions.any { it.way == 'T' } && mentions.none { o -> o.name == m.name || c.names.any { it.first == o.name } } }?.let { mentions.add(0, it) }
        val used = mentions.flatMap { it.from until it.to }.toSet()
        val f = Flags(w)
        val read = numbers(w, used)
        val people = mentions.map { it.name }.distinct()
        val way = mentions.firstNotNullOfOrNull { it.way } ?: doer(w).takeIf { mentions.isNotEmpty() }
        val who = people.firstOrNull() ?: c.last?.takeIf { c.lastGoods }
        val business = who != null && bookOf(who, c) in setOf(Sides.STAFF, Sides.SUPPLIERS, Sides.CUSTOMERS)
        val selling = f.sell || (way == 'T' && !f.make) || (who != null && bookOf(who, c) == Sides.CUSTOMERS)
        // A staff or customer's new thing needs a verb of giving or taking: "hamid ne 500 mangay", "nargis ki 2 betiyan" are no goods.
        val goods = goodsIn(w, used, read, c, who, read.rate > 0 || f.sell || (f.make && way != 'T'), business && (f.give || f.get), selling)
        val nums = goods.qty?.let { eachAfter(w, goods.qtyAt) }?.takeIf { read.rate == 0.0 && it in read.money.map { m -> m.first } }
            ?.let { at -> Nums(read.money.filter { it.first != at }, num(w[at])!!, false) } ?: read
        // "nargis ka 40000 balance hai", "40000 udhaar baqi hai": a balance said, asked about with the option card; other statements save nothing.
        if (stated) return if (people.size == 1 && nums.money.size == 1 && w.any { it in balanceWords }) Got.Choose(people[0], nums.money[0].second) else Got.Empty
        // "nargis ne poore paise de diye", "hamid ne apna sara advance wapis kar diya": all they owed, paid; asked once, saved on yes.
        if (people.size == 1 && w.none { num(it) != null } && w.any { it in fullWords }) settle(people[0], way, f, w, c)?.let { return it }
        val content = w.indices.filter { it !in used && it !in goods.span && isContent(w[it]) }.map { w[it] }
        val money = nums.money.filter { it.first != goods.qtyAt }.let { m -> dayWage(w, m) ?: m }
        // "zubair ka phone aya tha": something came, with no amount and no money word: talk, not money ("zubair ke paise aaye" is).
        if (people.isNotEmpty() && w.none { num(it) != null || it in moneyNouns || it in currencyWords } && w.any { it in cameWords } &&
            !f.give && !f.ret && w.none { it in getWords && it !in cameWords }) return Got.Empty
        // "ashraf ko cheeni di": a person and money or a thing given or taken, but no amount: the amount is asked.
        if (people.size == 1 && w.none { num(it) != null } && (f.give || f.get || f.ret || w.lastOrNull() == "d") &&
            content.all { x -> x in moneyNouns || x in extra || Parser.guessCategory(x) != null || Parser.nearThing(x) != null })
            return Got.Ask(HOW_MUCH_FOR + people[0] + " (like 500, or 5 kg 500)?")
        if (people.isNotEmpty()) return withPeople(w, mentions, people, way, f, nums, goods, money, content, c).also { c.lastWay = way }
        // "2000 pakki eent bechi": goods sold for cash with no customer named, by count and rate (asked when not said).
        if (f.sell && goods.item != null && goods.qty != null && !c.lastGoods) return Got.Save(listOf(goodsEntry("sale", "", goods, nums, money, w, c).put("paid_now", true)))
        // No one named: the work or money of the person before goes on ("..., 2000 bharai ki"), else an expense or income.
        val last = c.last
        // "… phir 3000 aur banai": more of the same goods, at the rate said before.
        if (last != null && c.lastGoods && goods.item == null && f.make && money.size == 1 && w.none { isContent(it) }) c.lastItem?.let { item ->
            val more = Counted(item, money[0].second, money[0].first, emptySet(), null, null)
            val rate = c.lastRate?.let { (r, k) -> Nums(emptyList(), r, k) } ?: nums
            return Got.Save(listOf(goodsEntry(c.lastKind ?: "work", last, more, rate, emptyList(), w, c)))
        }
        if (last != null && c.lastGoods && goods.item != null && goods.category.let { it == null || it == Cat.PRODUCTION }) {
            if (goods.qty != null) return Got.Save(listOf(goodsEntry(c.lastKind ?: "work", last, goods, nums, money, w, c)))
            if (money.isNotEmpty()) return Got.Save(listOf(JSONObject().put("type", c.lastKind ?: "work").put("amount", money[0].second).put("person", last).put("item", goods.item).dated(c)))
        }
        if (last != null && c.lastKind != null && w.none { isContent(it) } && nums.money.isNotEmpty()) {
            // "hamid ne ... aur 2000 advance liye": he is still the one doing it; after "nargis ko ..." the owner is.
            val kind = moneyKind(c.lastWay.takeIf { it == 'B' }, f, open(last, c)) ?: c.lastKind?.takeIf { !c.lastGoods } ?: return Got.Lost
            return Got.Save(nums.money.map { (_, n) -> entry(kind, n, last, c).apply { note(w, emptyList())?.let { put("note", it) }; moved(this, c) } })
        }
        if (nums.money.isEmpty()) return Got.Empty
        if (!moneySaid(w, c.known)) return Got.Lost
        c.lastGoods = false; c.lastKind = null; c.lastWay = null
        return spending(w, f, c)
    }

    /** "hamid ne 5 din kaam kiya 1500 dihari": the day's wage times the days. */
    private fun dayWage(w: List<String>, money: List<Pair<Int, Double>>): List<Pair<Int, Double>>? {
        val (at, n) = money.singleOrNull() ?: return null
        if (w.getOrNull(at + 1) !in setOf("dihari", "dehari", "rozana", "roz", "daily")) return null
        val days = w.indices.firstOrNull { num(w[it]) != null && w.getOrNull(it + 1) in setOf("din", "dino", "dinon", "days") }?.let { num(w[it]) } ?: return null
        return listOf(at to n * days)
    }

    /** A clause naming people: work or goods by count, else money given or taken. */
    private fun withPeople(w: List<String>, mentions: List<Mention>, people: List<String>, way: Char?, f: Flags, nums: Nums, goods: Counted,
                           money: List<Pair<Int, Double>>, content: List<String>, c: Ctx): Got {
        val first = people.first()
        if (goods.item != null && goods.qty != null) {
            val kind = goodsKind(first, way, f, goods.item, c)
            c.lastGoods = true; c.lastKind = kind
            return Got.Save(listOf(goodsEntry(kind, first, goods, nums, money, w, c)))
        }
        if (money.isEmpty()) {
            // "hamid ne aaj kaam kiya": work with nothing to count.
            return if ((f.work || f.make || goods.item != null) && way != 'T' && !f.give && !f.get) Got.Ask("How many did $first make, and of what?") else Got.Empty
        }
        // Money for a sale or work said as a sum ("nargis ko 50000 ki pakki eent di", "hamid ne 5000 ka kaam kiya").
        val plainWork = way != 'T' && !f.give && !f.get && !f.ret && !f.loan
        val sum = when {
            goods.item != null -> goodsKind(first, way, f, goods.item, c).takeIf { (it == "sale" && way == 'T') || (it == "work" && (plainWork || (way == 'F' && f.get && !f.give))) }
            f.work && plainWork -> "work"
            else -> null
        }
        if (sum != null) {
            c.lastGoods = true; c.lastKind = sum
            return Got.Save(listOf(JSONObject().put("type", sum).put("amount", money.first().second).put("person", first).put("item", goods.item.orEmpty()).dated(c).also { moved(it, c) }))
        }
        // "nargis ki taraf se 5000 aslam ne diye": paid for Nargis, one entry on her account; "hamid ke liye aslam ko 1000 diye" too.
        val behalf = mentions.firstOrNull { m -> w.getOrNull(m.to) in possessives && w.getOrNull(m.to + 1) == "taraf" }?.name
            ?.takeIf { b -> mentions.any { it.name != b && it.way == 'B' } }
            ?: mentions.firstOrNull { m -> w.getOrNull(m.to) in possessives && w.getOrNull(m.to + 1) in forLiye }?.name
                ?.takeIf { b -> mentions.any { it.name != b && it.way == 'T' } }
        // "hamid ne mere liye 500 ka petrol dalwaya": the thing is the owner's expense, the money taken from Hamid.
        if (way == 'B' && people.size == 1 && money.size == 1 && content.isNotEmpty() && w.indices.any { w[it] in forLiye && w.getOrNull(it - 1) in ownWords }) {
            val spent = (spending(w.filterIndexed { k, _ -> mentions.none { k in it.from until it.to } }, f, c) as? Got.Save)?.entries?.singleOrNull()
            if (spent != null && spent.optString("type") == "expense") {
                val what = spent.optString("item").replaceFirstChar { it.uppercase() }
                c.lastGoods = false
                return Got.Save(listOf(spent.put("note", "Paid by $first"), entry("borrowed", money[0].second, first, c).put("note", what).also { moved(it, c) }))
            }
        }
        val pairs: List<Pair<String, Double>> = when {
            behalf != null && money.size == 1 -> listOf(behalf to money[0].second)
            people.size == money.size -> people.zip(money.map { it.second })
            money.size == 1 -> people.map { it to money[0].second }
            // "hamid ko 500 diye 500": the amount said twice is one entry.
            people.size == 1 -> money.map { it.second }.distinct().map { first to it }
            else -> return Got.Lost
        }
        val out = mutableListOf<JSONObject>()
        for ((p, n) in pairs) {
            val own = mentions.firstOrNull { it.name == p }?.way ?: way
            val kind = moneyKind(own, f, open(p, c)) ?: c.lastKind?.takeIf { !c.lastGoods }
                ?: return if (pairs.size == 1 && content.isEmpty()) Got.Choose(p, n) else Got.Lost
            // On someone's behalf the note names the other one: who paid it, or who was paid.
            val said = if (behalf != null) people.filter { it != behalf }.joinToString(", ") else note(w, content)
            out += entry(kind, n, p, c).apply { said?.ifBlank { null }?.let { put("note", it) }; moved(this, c) }
            c.lastKind = kind
        }
        c.lastGoods = false
        return Got.Save(out)
    }

    /**
     * A whole account paid off, with no amount said: by the person ("nargis ne poore paise de diye") when they owe, by the owner
     * ("maine zubair ko sare paise de diye") when the owner owes. The open balance is asked about, and saved once said yes to.
     * Null when the words and the balance do not agree.
     */
    private fun settle(p: String, way: Char?, f: Flags, w: List<String>, c: Ctx): Got? {
        val owed = open(p, c)
        val byOwner = way == 'T' || (way == null && w.any { it in ownerWords })
        val paid = f.give || f.ret || (f.get && way == 'F')
        return when {
            !paid -> null
            !byOwner && owed > 0.5 -> if (c.sure) Got.Save(listOf(entry("received_back", owed, p, c)))
                else Got.Ask("$p owes you ${commas(owed)}. Save ${commas(owed)} received to settle it?")
            byOwner && owed < -0.5 -> if (c.sure) Got.Save(listOf(entry("paid_back", -owed, p, c)))
                else Got.Ask("You owe $p ${commas(-owed)}. Save ${commas(-owed)} paid to settle it?")
            else -> null
        }
    }

    /** An expense or income with no person: one per number when several things are said ("chai 5 nashta 10"). */
    private fun spending(w: List<String>, f: Flags, c: Ctx): Got {
        val groups = groups(w)
        val out = mutableListOf<JSONObject>()
        for (g in groups) {
            // "12 anday 360", "5 kg chawal 600": how many were bought; "12 anday 25 rupay ka ek": the price of one.
            val counted = g.indices.firstOrNull { num(g[it]) != null && isQty(g, it) &&
                (g.getOrNull(it + 1) in unitWords || g.getOrNull(it + 1) in pieceWords || g.getOrNull(it + 1) in vessels || (g.getOrNull(it + 1)?.let { x -> isContent(x) } == true && !notAmount(g, it))) }
            val qty = counted?.let { num(g[it]) }
            val each = g.indices.firstOrNull { i -> num(g[i]) != null && !isQty(g, i) && g.drop(i + 1).dropWhile { it in currencyWords }.take(2).let { it.firstOrNull() in possessives && it.getOrNull(1) in thingAfterPrice } }
            // "50 bori cement 1200 ki", "10 kg cheeni 150 ki kg", "50 bags cement at 1200 each", "1200 rupay fi bori": the price of one.
            val price = if (counted == null || each != null) null else numbers(g, emptySet()).takeIf { it.rate > 0 }?.let { if (it.per1000) it.rate / 1000 else it.rate }
                ?: counted?.let { eachAfter(g, it) }?.let { num(g[it]) }
            val n = each?.let { e -> qty?.let { it * num(g[e])!! } } ?: price?.let { p -> qty?.let { it * p } }
                ?: g.indices.firstOrNull { num(g[it]) != null && !isQty(g, it) }?.let { num(g[it]) }
                // "5000 ka suit liya": the only number, with "ka" after it, is the price, not how many suits.
                ?: g.indices.singleOrNull { num(g[it]) != null }?.takeIf { g.getOrNull(it + 1) in possessives }?.let { num(g[it]) } ?: continue
            val gf = if (groups.size == 1) f else Flags(g)
            // A word that also counts things ("suit", "jora") is the thing bought when nothing else is named.
            // A word said twice ("food food" from the mic) is the name once.
            val named = g.filterIndexed { i, x -> isContent(x) && !((x in countWords || x in vessels) && num(g.getOrNull(i - 1).orEmpty()) != null) && !verbAt(g, i) }.map { expand(it) }
                .distinct().ifEmpty { g.filter { it in extra || it in vessels } }
            fun known(x: String) = Parser.guessCategory(x) != null || x in extra || Parser.nearThing(x) != null
            // "bilal k kapre laye", "dukan ka kiraya": whose it was goes to the note; the thing is what was bought.
            val whose = g.indices.firstOrNull { i ->
                g.getOrNull(i + 1) in possessives && g[i] in named && named.size > 1 && !known(g[i]) &&
                    (Understand.isCommonName(g[i]) || (named - g[i]).any { known(it) })
            }?.let { g[it] }
            // "makan malik ko 20000 kiraya diya": who was paid goes to the note when the thing is named too.
            val payee = named.filter { it in roleWords }.takeIf { it.size < named.size }.orEmpty()
            // A thing misspelt ("kapprye") is written as the app knows it ("kapre"), unless it is a thing of the person's own books.
            val content = (if (whose != null) named - whose else named).filter { it !in payee }.map { x ->
                if (Parser.guessCategory(x) != null || x in extra || c.known.any { k -> x in k.lowercase(Locale.ROOT).split(' ') }) x else Parser.nearThing(x) ?: x
            }
            // A wage paid, not earned: given ("mazdoor ko dihari 1500 di"), or someone else's ("maid ki tankhwa 8000").
            val wagePaid = g.any { it in wageWords } && ((gf.give && !gf.inflow) || payee.isNotEmpty() || whose != null)
            val cat = categoryOf(content, if (groups.size == 1) c.script else null, g.filter { num(it) == null })
                ?.let { if (wagePaid && it.first == Cat.TANKHWAH) Cat.OTHER to it.second else it }
            val family = g.firstOrNull { it in familyWords || it == "bhai" }
            val text = (if (family != null && content.size > 1) content - familyWords else content).ifEmpty { listOfNotNull(family) }.take(3).joinToString(" ")
            // Money that came in, whatever the thing costs when bought: from it ("tuition se 8000 aaye"), got for it ("mazdoori ke
            // 1500 mile"), or sent by family ("abbu ne 10000 bheje").
            val cameIn = !gf.spend && !gf.loan && g.indices.none { i -> num(g[i]) != null && g.getOrNull(i + 1) in possessives } && g.indices.any { i ->
                (gf.inflow && !gf.give && (g[i] in named || g[i] in extra) && g.getOrNull(i + 1) in fromWords) ||
                    (i > 0 && (g[i - 1] in named || g[i - 1] in extra) && g[i] in possessives && num(g.getOrNull(i + 1).orEmpty()) != null && g.getOrNull(i + 2) in setOf("mile", "mila", "mili", "mil")) ||
                    (g[i] in familyWords && g.getOrNull(i + 1) in byWords && (gf.give || gf.inflow))
            }
            // Rent, a gift, eidi or zakat that came in ("eidi mili 2000") is income, like money with no thing named.
            val income = (gf.income && !wagePaid) || cameIn ||
                (gf.inflow && !gf.give && !gf.spend && (cat?.first in setOf(Cat.RENT, Cat.CHARITY) || (cat == null && family == null)))
            val item = when {
                // Urdu script read letter by letter: the thing's usual name, unless it was a word the app reads whole ("ناشتہ": nashta).
                c.script != null && cat != null && content.none { it in shortThings } -> cat.second
                // Of those, only the words it reads whole: a verb read letter by letter ("ڈلوایا": "dloaia") is no part of the thing.
                c.script != null && cat != null -> content.filter { it in shortThings || it in extra }.take(3).joinToString(" ")
                content == listOf("ghar") && !income -> "Sent home"
                else -> text.ifBlank { cat?.second.orEmpty() }
            }
            val e = when {
                // A cash sale with no customer named ("aaj 3000 ki sale hui").
                !income && g.any { it in sellWords || it in saleWords } -> JSONObject().put("type", "sale").put("amount", n).put("paid_now", true).put("item", item.ifBlank { "Sale" })
                income -> JSONObject().put("type", "income").put("amount", n).put("item", item.ifBlank { "Income" })
                cat != null -> JSONObject().put("type", "expense").put("amount", n).put("category", cat.first.label).put("item", item)
                family != null && (gf.give || gf.spend) -> JSONObject().put("type", "expense").put("amount", n).put("category", Cat.GHAR.label).put("item", item)
                content.isNotEmpty() -> JSONObject().put("type", "expense").put("amount", n).put("category", Cat.OTHER.label).put("item", item)
                // "kharcha 500", "500 kharch kiye": spent, on nothing named.
                gf.spend -> JSONObject().put("type", "expense").put("amount", n).put("category", Cat.OTHER.label).put("item", Cat.OTHER.label)
                else -> return Got.Lost
            }
            qty?.let { e.put("qty", it) }
            counted?.let { g.getOrNull(it + 1) }?.takeIf { it in unitWords || it in vessels }?.let { e.put("unit", it) }
            (whose?.let { listOf(it) } ?: payee).takeIf { it.isNotEmpty() }?.let { n -> e.put("note", n.joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } }) }
            out += e.dated(c)
        }
        return if (out.isEmpty()) Got.Lost else Got.Save(out)
    }

    /** Words of a clause with no person, cut so each number goes with its own thing: "chai 5 nashta 10", "5 chai 10 nashta". */
    private fun groups(w: List<String>): List<List<String>> {
        val at = w.indices.filter { num(w[it]) != null && !isQty(w, it) }
        if (at.size < 2) return listOf(w)
        val numberFirst = w.indices.firstOrNull { isContent(w[it]) || it in at }?.let { it in at } == true
        val out = mutableListOf<List<String>>()
        var from = 0
        for ((k, p) in at.withIndex()) {
            if (numberFirst) { if (k > 0) { out += w.subList(from, p); from = p } }
            else {
                // The words after the number up to the next thing stay with it ("chai 10 ki pi").
                var end = p + 1
                while (end < w.size && !isContent(w[end]) && num(w[end]) == null) end++
                if (k == at.lastIndex) end = w.size
                out += w.subList(from, end); from = end
            }
        }
        if (from < w.size) out += w.subList(from, w.size)
        return out.filter { g -> g.any { num(it) != null } }
    }

    // ---------- people ----------

    /** The person whose name starts at [i], or a question when two saved names fit; null when [i] is no one. */
    private fun person(w: List<String>, i: Int, c: Ctx, setting: Boolean): Who? {
        val x = w[i]
        if (num(x) != null) return null
        pronoun(w, i)?.let { (end, way) ->
            val p = c.last ?: return null
            return Mention(p, i, end, way ?: wayAfter(w, end) ?: wayBefore(w, i))
        }
        if (x.length < 2 || x in stop || x in honorifics || x in lastWords) return null
        c.fresh[x]?.let { return Mention(it, i, i + 1, wayAfter(w, i + 1) ?: wayBefore(w, i)) }
        // "naya staff rashid hai": a new person, even when a saved name has that word.
        val near = (maxOf(0, i - 2)..minOf(w.lastIndex, i + 2)).any { w[it] in bookWords || w[it] in newWords }
        if (setting && near && isContent(x) && !isThing(x, c)) {
            var end = i + 1
            while (end < w.size && end - i < 3 && isContent(w[end]) && !isThing(w[end], c)) end++
            val name = w.subList(i, end).joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } }
            for (k in i until end) c.fresh[w[k]] = name
            return Mention(name, i, end, wayAfter(w, end) ?: wayBefore(w, i))
        }
        newBySurname(w, i, c)?.let { return it }
        saved(w, i, c)?.let { return it }
        if (!namePlace(w, i) || x.length < 3 || !isContent(x)) return null
        // A word where a name must be: someone paid for a service or family ("naai ko", "ammi ko"), a saved name misheard
        // ("motion" for Mohsin, though "lotion" is near), another thing, or a new person.
        if (x in roleWords || x in familyWords) return null
        misheard(x, c)?.let { return Mention(it, i, i + 1, wayAfter(w, i + 1) ?: wayBefore(w, i)) }
        if (isThing(x, c)) return null
        val two = i > 0 && w[i - 1] !in stop && num(w[i - 1]) == null && Understand.isCommonName(w[i - 1]) && !isThing(w[i - 1], c)
        val from = if (two) i - 1 else i
        // "sent 500 to rizwan ahmed", "from tariq traders at 1200 each": a word after the new name, before no other, is its last name.
        val end = if (w.getOrNull(i - 1) in setOf("to", "from") && i + 1 < w.size && (i + 2 == w.size || !isContent(w[i + 2])) &&
            w[i + 1].length >= 3 && isContent(w[i + 1]) && !isThing(w[i + 1], c)) i + 2 else i + 1
        val name = w.subList(from, end).joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } }
        for (k in i until end) c.fresh[w[k]] = name
        return Mention(name, i, end, wayAfter(w, end) ?: wayBefore(w, i))
    }

    /**
     * "tariq javed ko": a first name said before the last name of a saved person, with nobody saved under both, is someone new
     * ("Tariq Javed"), not the saved Mohsin Javed, and not two people.
     */
    private fun newBySurname(w: List<String>, i: Int, c: Ctx): Who? {
        val first = w[i]
        val last = w.getOrNull(i + 1) ?: return null
        // "juma khan ko": a day's name is a first name too.
        if (!(Understand.isCommonName(first) || Parser.isWeekday(first) || c.names.any { (_, parts) -> first in parts }) || isThing(first, c) || last.length < 3 || last in stop || num(last) != null) return null
        if (c.names.none { (_, parts) -> parts.size > 1 && last in parts && parts.first() != last }) return null
        // "saleem khan" is the saved Salim Khan: the first name in spelling or sound, not letter for letter.
        if (c.names.any { (_, parts) -> last in parts && parts.any { Understand.closeName(first, it) } }) return null
        val name = listOf(first, last).joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } }
        c.fresh[first] = name
        c.fresh[last] = name
        return Mention(name, i, i + 2, wayAfter(w, i + 2) ?: wayBefore(w, i))
    }

    /** A saved name at [i]: its words said ("salim khan"), one word of it, or a short or misspelt form; several fitting is [Unsure]. */
    private fun saved(w: List<String>, i: Int, c: Ctx): Who? {
        val x = w[i]
        var hits = c.names.filter { (_, parts) -> x in parts }
        if (hits.isEmpty()) {
            // "khana kha liya": a short stem before a verb is the verb, not "Khan".
            if (x.length < 3 || isThing(x, c) || (x.length < 4 && w.getOrNull(i + 1) in afterStem)) return null
            val scored = c.names.mapNotNull { (n, parts) ->
                parts.filter { it.length >= 3 && sameStart(x, it) }.maxOfOrNull { p -> if (Understand.closeName(x, p) || soundAlike(x, p)) Normalizer.similarity(x, p) else 0.0 }
                    ?.takeIf { it > 0 }?.let { (n to parts) to it }
            }.sortedByDescending { it.second }
            if (scored.isEmpty()) return null
            hits = scored.filter { scored[0].second - it.second < 0.03 }.map { it.first }
        }
        var end = i + 1
        while (end < w.size && hits.size > 1) {
            val next = hits.filter { (_, parts) -> parts.any { it == w[end] || (w[end].length >= 3 && Understand.closeName(w[end], it)) } }
            if (next.isEmpty()) break
            hits = next; end++
        }
        if (hits.size > 1) {
            val said = w.subList(i, end)
            hits.singleOrNull { it.second == said }?.let { hits = listOf(it) }
        }
        // "salim akhtar ko": the first name and a last name nobody saved under it, where a name stands, is someone new
        // ("Salim Akhtar"), not one of the saved Salims.
        if (end == i + 1 && x in hits.flatMap { it.second }) w.getOrNull(i + 1)?.let { last ->
            if (last.length >= 3 && last !in stop && last !in honorifics && num(last) == null && isContent(last) && !isThing(last, c) &&
                hits.none { (_, parts) -> parts.any { it == last || Understand.closeName(last, it) } } && namePlace(w, i + 1)) {
                val name = listOf(x, last).joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercase() } }
                c.fresh[x] = name
                c.fresh[last] = name
                return Mention(name, i, i + 2, wayAfter(w, i + 2) ?: wayBefore(w, i))
            }
        }
        if (hits.size > 1) return Unsure(x, hits.map { it.first })
        val (name, parts) = hits[0]
        // The rest of the name said too ("nargis salim rashid").
        while (end < w.size && end - i < parts.size && parts.any { it == w[end] }) end++
        return Mention(name, i, end, wayAfter(w, end) ?: wayBefore(w, i))
    }

    /** A plain word standing where a name must be that sounds like one saved name ("motion": Mohsin); not a known first name of its own. */
    private fun misheard(x: String, c: Ctx): String? {
        if (Understand.isCommonName(x) || x in stop) return null
        val scored = c.names.map { (n, parts) -> n to (parts.filter { it.length >= 3 && (it[0] == x[0]) }.maxOfOrNull { Normalizer.similarity(x, it) } ?: 0.0) }
            .filter { it.second >= 0.8 }.sortedByDescending { it.second }
        if (scored.isEmpty() || (scored.size > 1 && scored[0].second - scored[1].second < 0.03)) return null
        return scored[0].first
    }

    /** A misspelt name keeps its first letter, or starts with a vowel when the name does ("ehmad", "ahmed"). */
    private fun sameStart(a: String, b: String) = a[0] == b[0] || (a[0] in "aeiou" && b[0] in "aeiou")

    /** The same consonants in the same order from the same first letter: "hameed" and "hamid", "saleem" and "salim". */
    private fun soundAlike(a: String, b: String): Boolean {
        fun bones(s: String) = s.filter { it !in "aeiouy" }.fold("") { acc, ch -> if (acc.endsWith(ch)) acc else acc + ch }
        return a.length >= 4 && b.length >= 3 && a[0] == b[0] && bones(a).length >= 2 && bones(a) == bones(b) && kotlin.math.abs(a.length - b.length) <= 3
    }

    /** Where a clause says "here" (the account on screen): "yahan", "isme", "is khate mein", or "… mein likh do" (put it in). */
    private fun here(w: List<String>): Int? = w.indices.firstOrNull { i ->
        w[i] in hereWords || (w[i] in setOf("is", "iss") && w.getOrNull(i + 1) in setOf("khate", "khata", "account", "mein", "me")) ||
            (w[i] in setOf("me", "mein", "men", "main", "mai") && w.getOrNull(i + 1) in saveWords)
    }

    /** "us ne", "usne", "usko", "uske": the person named before. Its end and the way it goes. */
    private fun pronoun(w: List<String>, i: Int): Pair<Int, Char?>? {
        val x = w[i]
        pronouns[x]?.let { return i + 1 to it.takeIf { ch -> ch != '-' } }
        if (x in setOf("us", "is", "un", "in", "iss", "uss")) {
            val next = w.getOrNull(i + 1) ?: return null
            if (next in toWords || next in byWords || next in fromWords) return i + 1 to null
        }
        return null
    }

    private fun wayAfter(w: List<String>, at: Int): Char? {
        var j = at
        while (j < w.size && w[j] in honorifics) j++
        val x = w.getOrNull(j) ?: return null
        return when {
            x in toWords -> 'T'
            x in byWords -> 'B'
            x in fromWords -> 'F'
            x == "ki" && w.getOrNull(j + 1) == "taraf" -> 'F'
            x in englishBy -> 'B'
            else -> null
        }
    }

    private fun wayBefore(w: List<String>, at: Int): Char? = when (w.getOrNull(at - 1)) {
        "to" -> 'T'
        "from" -> 'F'
        in englishTo -> 'T'
        else -> null
    }

    /** True when the word at [i] stands where a name goes: before ko/ne/se, after "to"/"from"/"gave". */
    private fun namePlace(w: List<String>, i: Int): Boolean {
        val common = Understand.isCommonName(w[i])
        val english = w.getOrNull(i + 1) in englishBy
        return (wayAfter(w, i + 1) != null && (!english || common)) || w.getOrNull(i - 1) in setOf("to", "from") || w.getOrNull(i - 1) in englishTo ||
            (common && w.getOrNull(i + 1)?.let { num(it) } != null) ||
            // "sajid ka qarz utaara": whose loan.
            (common && w.getOrNull(i + 1) in possessives && w.getOrNull(i + 2) in loanWords)
    }

    /** The person's account: as put by this message, else as saved. */
    private fun bookOf(p: String, c: Ctx) = c.setups.firstOrNull { it.second == p }?.first ?: Sides.bookOf(p, c.all, c.setup)

    private fun balance(p: String, c: Ctx) = c.all.filter { it.person.trim().equals(p, true) }.sumOf { personEffect(it) }

    // ---------- what happened ----------

    /** What the clause's verbs say; the "liye" of "ke liye", "mere liye" (for) is no taking. */
    private class Flags(said: List<String>) {
        private val w = said.filterIndexed { i, x -> !(x in forLiye && said.getOrNull(i - 1).let { it in possessives || it in ownWords }) }
        val give = w.any { it in giveWords }
        val get = w.any { it in getWords }
        val ret = w.any { it in returnWords }
        /** A verb of giving back ("lautaye", "chukaye", "wapis kiye"), not "wapis" alone. */
        val gaveBack = w.indices.any { i -> w[i] in returnWords && (w[i] !in backAlone || w.getOrNull(i + 1) in didWords) }
        val loan = w.any { it in loanWords }
        val sell = w.any { it in sellWords }
        val make = w.any { it in makeWords }
        val work = w.any { it in workWords }
        val income = w.any { it in incomeWords }
        val inflow = w.any { it in inWords }
        val spend = w.any { it in spendWords }
    }

    /**
     * Money with a person, as the AI is told: to them is lent (Paid), from them is received_back (Received); borrowed and
     * paid_back only when a loan word is said. Null when nothing tells.
     */
    private fun moneyKind(way: Char?, f: Flags, balance: Double): String? {
        if (f.loan) return when {
            f.ret -> if (way == 'T' || (way == null && (f.give || (f.gaveBack && balance < 0.5)) && !f.get)) "paid_back" else "received_back"
            way == 'T' -> "lent"
            way == 'F' -> "borrowed"
            way == 'B' -> if (f.get && !f.give) "lent" else "borrowed"
            f.get -> "borrowed"
            f.give -> "lent"
            else -> null
        }
        if (f.ret) return when (way) {
            'T' -> if (balance < -0.5 || f.give || f.gaveBack) "paid_back" else "lent"
            'B', 'F' -> "received_back"
            else -> if (f.give && !f.get && balance < -0.5) "paid_back" else "received_back"
        }
        // Money from someone who owes nothing ("aslam se 2000 liye") is taken from them, not got back.
        val came = if (balance > 0.5) "received_back" else "borrowed"
        return when (way) {
            'T' -> "lent"
            'F' -> came
            'B' -> if (f.get && !f.give) "lent" else came
            else -> when {
                f.give && !f.get -> "lent"
                f.get && !f.give -> came
                else -> null
            }
        }
    }

    /**
     * The person named is the doer although no ne/ko/se says so: "hamid 500 le gaya" (took it and went), "nargis mujhe
     * 10000 de gayi" (gave it to me). 'B' then, else null.
     */
    private fun doer(w: List<String>): Char? = when {
        w.indices.any { i -> w[i] in stems && (w.getOrNull(i + 1) in goneWords || (w.getOrNull(i + 1) in setOf("ke", "k", "kar", "kr") && w.getOrNull(i + 2) in goneWords)) } -> 'B'
        w.any { it in meWords } && w.any { it in giveWords } && w.none { it in getWords } -> 'B'
        else -> null
    }

    /** What an entry of this kind does to the person's balance: +1 they owe more, -1 less. */
    private fun sideOf(kind: String) = when (kind) { "lent", "paid_back", "sale" -> 1.0; "received_back", "borrowed", "work" -> -1.0; else -> 0.0 }

    /** The person's balance with what this message already put on it ("nargis ko 1000 eent di … 5000 cash liye"). */
    private fun open(p: String, c: Ctx) = balance(p, c) + (c.moved[p] ?: 0.0)

    /** Notes [e] on its person's open balance for the rest of the message. */
    private fun moved(e: JSONObject, c: Ctx) {
        val p = e.optString("person").ifBlank { return }
        val n = e.optDouble("amount", 0.0).takeIf { it > 0 }
            ?: (e.optDouble("qty", 0.0) * e.optDouble("rate", 0.0) / if (e.optBoolean("per_1000")) 1000.0 else 1.0)
        c.moved[p] = (c.moved[p] ?: 0.0) + sideOf(e.optString("type")) * n
    }

    /** Goods given by the person are bought, goods to a customer are a sale, work and goods from staff or a supplier are work; else the thing's past tells. */
    private fun goodsKind(person: String, way: Char?, f: Flags, item: String, c: Ctx): String {
        val book = bookOf(person, c)
        val past = c.all.filter { it.item.equals(item, true) }
        return when {
            f.sell -> "sale"
            // "nargis ne 5000 eent di", "tariq se 1000 eent li": goods that came from them are bought, whatever their account.
            (way == 'B' && f.give && !f.get) || (way == 'F' && f.get && !f.give) -> "work"
            // "hamid ko 5 kg cheeni di": goods given to someone are sold to them, even to staff; never their work, nor money paid
            // for the work they do ("zubair ko bharai ke 2000 diye").
            way == 'T' && f.give && !f.make && !f.work && past.none { it.type == Type.PURCHASE && it.person.equals(person, true) } -> "sale"
            book == Sides.CUSTOMERS -> "sale"
            book == Sides.STAFF || book == Sides.SUPPLIERS -> "work"
            past.any { it.type == Type.SALE } && past.none { it.type == Type.PURCHASE } -> "sale"
            past.any { it.type == Type.PURCHASE } -> "work"
            way == 'T' && !f.make -> "sale"
            else -> "work"
        }
    }

    private fun entry(kind: String, n: Double, person: String, c: Ctx) = JSONObject().put("type", kind).put("amount", n).put("person", person).dated(c)

    private fun goodsEntry(kind: String, person: String, g: Counted, nums: Nums, money: List<Pair<Int, Double>>, w: List<String>, c: Ctx): JSONObject {
        val e = JSONObject().put("type", kind).put("qty", g.qty).put("item", g.item).put("person", person).put("again", true)
        val price = money.singleOrNull()?.second?.takeIf { nums.rate == 0.0 }?.let { priceFor(e, it, c) }
        if (nums.rate > 0) e.put("rate", nums.rate).put("per_1000", nums.per1000 || per1000(g.item.orEmpty(), nums.rate, person, g.qty ?: 0.0, c))
        else if (price != null) e.put("rate", price.first).put("per_1000", price.second)
        else money.firstOrNull()?.let { e.put("amount", it.second) }
        if (w.any { it in cashWords }) e.put("paid_now", true)
        g.unit?.let { e.put("unit", it) }
        if (person.isNotBlank()) c.last = person
        c.lastItem = g.item
        c.lastRate = e.optDouble("rate", 0.0).takeIf { it > 0 }?.let { it to e.optBoolean("per_1000") }
        return e.dated(c).also { moved(it, c) }
    }

    /**
     * A lone sum said with a count that is far off as the whole price but near this thing's last rate ("zubair ki 8000 bharai
     * 0.35 rupay" when the last was 300 per 1000): the rate, and whether per 1000. Null when it reads as the whole price.
     */
    private fun priceFor(e: JSONObject, n: Double, c: Ctx): Pair<Double, Boolean>? {
        val last = usualRate(e, c) ?: return null
        val qty = e.optDouble("qty", 0.0).takeIf { it > 0 } ?: return null
        val thousand = last.unit == "1000"
        val one = if (thousand) last.rate / 1000 else last.rate
        fun off(each: Double) = kotlin.math.abs(Math.log(each / one))
        if (off(n / qty) < Math.log(3.0)) return null
        val near = if (thousand) minOf(off(n), off(n / 1000)) else off(n)
        return when {
            near > Math.log(1.5) -> null
            !thousand -> n to false
            off(n) < off(n / 1000) -> n * 1000 to true
            else -> n to true
        }
    }

    /**
     * "50 bori cement 1200 ki", "20 bori khaad 3500 ki li": a price said right after a count of sacks or loads and its thing,
     * before any verb, is for each, unless as the whole price it already makes a thousand or more a sack ("50 bori cement 60000 ki").
     */
    private fun eachAfter(w: List<String>, qtyAt: Int): Int? {
        if (w.getOrNull(qtyAt + 1) !in containerUnits) return null
        var j = qtyAt + 2
        while (j < w.size && isContent(w[j])) j++
        val n = num(w.getOrNull(j).orEmpty()) ?: return null
        return j.takeIf { w.getOrNull(j + 1) in priceWords && w.getOrNull(j + 2) !in unitWords && n < num(w[qtyAt])!! * 1000 }
    }

    /**
     * True when a rate said for the thing is per thousand: as its last rate was, or bricks at a rate of 100 or more, or a new
     * thing counted in thousands by someone whose work is paid per thousand ("zubair ne 5000 nikasi ki 250 ke rate se").
     */
    private fun per1000(item: String, rate: Double, person: String, qty: Double, c: Ctx): Boolean {
        val last = Goods.lastRate(item, person, null, c.all) ?: return (item.lowercase().split(' ').any { it in brickWords } && rate >= 100) ||
            (qty >= 1000 && rate >= 10 && c.all.any { it.person.equals(person, true) && it.unit == "1000" })
        // A rate near the last one per thousand is per thousand too; one near its price for one piece is for each.
        return last.unit == "1000" && kotlin.math.abs(Math.log(rate / last.rate)) <= kotlin.math.abs(Math.log(rate * 1000 / last.rate))
    }

    /** A sale or work with a count but no rate or amount said. */
    private fun noRate(e: JSONObject): Boolean {
        val type = e.optString("type")
        return (type == "sale" || type == "work") && e.optDouble("qty", 0.0) > 0 && !e.has("rate") && !e.has("amount")
    }

    /** The rate last used for this very thing (the person's own first, then anyone's); null when none is known: another thing's rate is never borrowed. */
    private fun usualRate(e: JSONObject, c: Ctx): Entry? =
        Goods.lastRate(e.optString("item"), e.optString("person"), e.optString("type") != "sale", c.all)

    private fun note(w: List<String>, content: List<String>): String? = when {
        "advance" in w || "adv" in w || "edvance" in w -> "Advance"
        w.any { it in incomeWords } -> content.firstOrNull { it in incomeWords }?.replaceFirstChar { it.uppercase() } ?: "Salary"
        else -> forWhat(w)
    }

    /** Where a clause says what the money was for ("for kafeel", "kafeel ke liye", "kafeel ko dena"): those words are no one's name. */
    private fun forSpan(w: List<String>): Set<Int> {
        val out = mutableSetOf<Int>()
        val f = w.indexOf("for")
        if (f >= 0) (f + 1 until w.size).takeWhile { num(w[it]) == null && w[it] !in setOf("aur", "and") }.forEach { out += it }
        w.indices.filter { it >= 2 && w[it] == "liye" && w[it - 1] in setOf("ke", "k") }.forEach { out += it - 2 }
        w.indices.filter { it >= 2 && w[it] in setOf("dena", "deni", "dene") && w[it - 1] == "ko" }.forEach { out += it - 2 }
        return out
    }

    /** What the money was for, as said: "… for kafeel", "kafeel ke liye", "os ne kafeel ko dena tha": "Kafeel" (a few words). */
    private fun forWhat(w: List<String>): String? {
        val f = w.indexOf("for")
        val liye = w.indexOf("liye").takeIf { it >= 2 && w[it - 1] in setOf("ke", "k") }
        val dena = w.indices.firstOrNull { it >= 2 && w[it] in setOf("dena", "deni", "dene") && w[it - 1] == "ko" }
        val said = when {
            f >= 0 -> w.drop(f + 1).takeWhile { num(it) == null && it !in setOf("aur", "and") }
            liye != null -> w.subList(maxOf(0, liye - 3), liye - 1)
            dena != null -> listOf(w[dena - 2])
            else -> return null
        }.filter { num(it) == null }
        return AiAgent.shortNote(said.joinToString(" ")).ifBlank { null }
    }

    private fun JSONObject.dated(c: Ctx): JSONObject = apply { c.date?.let { put("date", it) } }

    // ---------- numbers, goods, things ----------

    /** The numbers of a clause: money, the rate ("200 per 1000", "13000 ke hisaab se") and the numbers that are only "per 1000". */
    private class Nums(val money: List<Pair<Int, Double>>, val rate: Double, val per1000: Boolean)

    private fun numbers(w: List<String>, used: Set<Int>): Nums {
        var rate = 0.0
        var per1000 = false
        val taken = mutableSetOf<Int>()
        for (i in w.indices) {
            val n = num(w[i]) ?: continue
            if (i in taken || i in used) continue
            // "12 rupay wali", "40 rs per piece": the money word between the number and the rate words is skipped.
            val skip = if (w.getOrNull(i + 1) in currencyWords) 1 else 0
            val a = w.getOrNull(i + 1 + skip)
            val b = w.getOrNull(i + 2 + skip)
            when {
                // "10000 me se 5000 diye": the second out of the first; only the second moved.
                a in setOf("me", "mein", "men", "main", "mai") && b in fromWords && num(w.getOrNull(i + 3 + skip).orEmpty()) != null -> taken += i
                // "5 kilo chawal 300 rupay kilo": the price of one.
                skip == 1 && a in unitWords -> { rate = n; taken += i }
                // "1000 ka 1100": per thousand
                n == 1000.0 && a in priceWords && b != null && num(b) != null && w.getOrNull(i + 3) !in thingAfterPrice -> { rate = num(b)!!; per1000 = true; taken += i; taken += i + 2 }
                a in priceWords && b in rateWords -> { rate = n; taken += i }
                a in perWords -> {
                    rate = n; taken += i
                    if (b != null && (num(b) == 1000.0 || b in thousandWords)) { per1000 = true; if (num(b) != null) taken += i + 2 + skip }
                }
                a == "rate" || a in eachWords || (a in setOf("wala", "wali", "wale")) -> { rate = n; taken += i }
                // "12 ka ek", "40 ka piece": a price for one. Not "5000 ka suit liya", where the only number is what the suit cost.
                a in priceWords && (b in setOf("ek", "aik", "one", "dana") || b in unitWords) &&
                    !(b in extra && w.indices.none { j -> j != i && num(w[j]) != null }) -> { rate = n; taken += i }
                w.getOrNull(i - 1) in setOf("rate", "at", "@") -> {
                    rate = n; taken += i
                    if (a in perWords && b != null && (num(b) == 1000.0 || b in thousandWords)) { per1000 = true; if (num(b) != null) taken += i + 2 }
                }
                w.getOrNull(i - 1) in perWords && (n == 1000.0) -> { per1000 = true; taken += i }
            }
        }
        // "fi 1000 200": the rate after the per-thousand words
        for (i in w.indices) if (w[i] in perWords && num(w.getOrNull(i + 1) ?: "") == 1000.0 && num(w.getOrNull(i + 2) ?: "") != null && i + 2 !in taken) {
            rate = num(w[i + 2])!!; per1000 = true; taken += i + 1; taken += i + 2
        }
        val money = w.indices.filter { it !in taken && it !in used && num(w[it]) != null && !notAmount(w, it) }
            .map { it to num(w[it])!! }
        return Nums(money, rate, per1000)
    }

    /** A counted thing in a clause: its name (as already saved when it is the same), how many, and where its words are. */
    private class Counted(val item: String?, val qty: Double?, val qtyAt: Int, val span: Set<Int>, val unit: String?, val category: Cat?)

    private fun goodsIn(w: List<String>, used: Set<Int>, nums: Nums, c: Ctx, person: String?, trade: Boolean, business: Boolean, selling: Boolean): Counted {
        val free = w.indices.filter { it !in used }
        val moneyAt = nums.money.map { it.first }.toSet()
        // A name already in use, every word of it said (in its spelling, by sound, or in English: "raw bricks").
        var best: Pair<String, Set<Int>>? = null
        for (k in c.known) {
            val kw = k.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotBlank() }
            if (kw.isEmpty()) continue
            val at = kw.map { part -> free.firstOrNull { j -> num(w[j]) == null && w[j] !in stop && w[j] !in unitWords && alike(w[j], part) } }
            if (at.any { it == null } || at.toSet().size != kw.size) continue
            if (best == null || kw.size > best.second.size) best = k to at.filterNotNull().toSet()
        }
        // Part of a saved name ("eent", "pakki"): the one this person had before, else the only one it fits.
        if (best == null) {
            val one = free.filter { num(w[it]) == null && isContent(w[it]) && w[it] !in unitWords }
            fun fits(names: List<String>) = names.filter { m -> val mw = m.lowercase().split(' '); one.isNotEmpty() && one.all { j -> mw.any { alike(w[j], it) } } }
            val mine = fits(c.all.filter { person != null && it.person.equals(person, true) && it.qty > 0 && it.item.isNotBlank() }.map { it.item }.distinct())
            val any = fits(c.known)
            val side = any.filter { k -> c.all.any { it.item.equals(k, true) && it.type == (if (selling) Type.SALE else Type.PURCHASE) } }
            (mine.singleOrNull() ?: any.singleOrNull() ?: side.singleOrNull())?.let { best = it to one.toSet() }
        }
        if (best != null) {
            val span = best.second
            val qty = qtyNear(w, span, moneyAt) { x -> x in brickWords || c.known.any { k -> k.lowercase().split(' ').any { alike(x, it) } } }
            return Counted(best.first, qty?.second, qty?.first ?: -1, span, qty?.let { unitAt(w, it.first) }, null)
        }
        // A new thing said right after a count: "500 shirts", "4000 nikasi ki".
        for ((i, n) in nums.money) {
            if (w.getOrNull(i + 1) in priceWords) continue
            var j = i + 1
            val unit = w.getOrNull(j)?.takeIf { it in unitWords }
            if (unit != null) j++
            val start = j
            while (j < w.size && j - start < 3 && j !in used && num(w[j]) == null && isContent(w[j]) && w[j] !in incomeWords) j++
            val words = if (j == start) listOfNotNull(unit) else w.subList(start, j)
            if (words.isEmpty()) continue
            val cat = categoryOf(words.map { expand(it) }, null)?.first
            if (cat != null && cat != Cat.PRODUCTION && unit == null && !trade) continue
            if (cat == null && unit == null && !trade && !business) continue
            if (w.getOrNull(j) in setOf("ke", "ki", "for") && w.getOrNull(j + 1).let { it == null || it in setOf("liye", "lie", "lye") || w[j] == "for" }) continue
            return Counted(words.joinToString(" ").replaceFirstChar { it.uppercase() }, n, i, (start until j).toSet(), unit.takeIf { j > start }, cat)
        }
        // A thing worth a sum ("500 ka saman"): no count, the money is its price.
        for ((i, _) in nums.money) {
            if (w.getOrNull(i + 1) !in priceWords) continue
            val words = (i + 2 until minOf(w.size, i + 4)).takeWhile { it !in used && isContent(w[it]) && w[it] !in incomeWords }
            if (words.isEmpty()) continue
            val cat = categoryOf(words.map { expand(w[it]) }, null)?.first
            if (cat != null && cat != Cat.PRODUCTION && !trade && !business) continue
            return Counted(words.joinToString(" ") { w[it] }.replaceFirstChar { it.uppercase() }, null, -1, words.toSet(), null, cat)
        }
        return Counted(null, null, -1, emptySet(), null, null)
    }

    /**
     * The count of a thing: the number just before its name (a unit word may stand between) or just after it. Before a work
     * the goods it was done on may stand between too ([goodsWord]): "10000 eent bhari", "10000 eent ki bharai ki".
     */
    private fun qtyNear(w: List<String>, span: Set<Int>, moneyAt: Set<Int>, goodsWord: (String) -> Boolean): Pair<Int, Double>? {
        val a = span.min()
        val b = span.max()
        for (j in listOf(a - 1, a - 2)) if (j in moneyAt && (j == a - 1 || w[a - 1] in unitWords)) return j to num(w[j])!!
        val noun = if (w.getOrNull(a - 1) in possessives) a - 2 else a - 1
        if (noun - 1 in moneyAt && w.getOrNull(noun)?.let(goodsWord) == true) return noun - 1 to num(w[noun - 1])!!
        for (j in listOf(b + 1, b + 2)) if (j in moneyAt && (j == b + 1 || w[b + 1] in unitWords) && w.getOrNull(j + 1) !in priceWords) return j to num(w[j])!!
        return null
    }

    private fun unitAt(w: List<String>, qtyAt: Int) = w.getOrNull(qtyAt + 1)?.takeIf { it in unitWords }

    /** A number followed by a unit ("5 kg", "2 roti") or that counts or labels something ([notAmount]): a count, never money. */
    private fun isQty(w: List<String>, i: Int) = w.getOrNull(i + 1) in unitWords || notAmount(w, i) ||
        // "pepsi 2 botal 300": bottles or boxes of a thing named next to them.
        (w.getOrNull(i + 1) in vessels && (w.getOrNull(i - 1)?.let { isContent(it) } == true || w.getOrNull(i + 2)?.let { isContent(it) } == true)) ||
        // "2 roti khayi", but not "doodh 120 roti 40", where the number is the milk's price.
        (w.getOrNull(i + 1) in pieceWords && (num(w[i]) ?: 0.0) <= 20 && w.getOrNull(i - 1)?.let { isContent(it) } != true) ||
        // "2 chai 20 ki", "3 chai 150": a small count before a thing whose price follows ("5 chai 10 nashta" is two prices).
        (num(w[i])?.let { it <= 20 && it % 1.0 == 0.0 } == true && w.getOrNull(i + 1)?.let { isContent(it) } == true &&
            (i + 2 until w.size).any { j -> num(w[j]) != null && (w.getOrNull(j + 1) in possessives ||
                (w.getOrNull(i - 1)?.let { isContent(it) } != true && w.drop(j + 1).none { isContent(it) || num(it) != null })) })

    /** Two spellings of one word of a thing's name: the same, one letter apart, the same sound, or its English ("bricks": eent). */
    private fun alike(said: String, part: String): Boolean {
        val s = synonyms[said] ?: said
        if (s == part || said == part) return true
        val ks = Names.key(s)
        val sound = ks == Names.key(part) && (ks.length >= 3 || (ks.length == 2 && kotlin.math.abs(s.length - part.length) <= 1))
        return sound || (s.length >= 4 && part.length >= 4 && Normalizer.distance(s, part) <= 1)
    }

    /** The category and usual item of a thing: the owner's taught words and the app's rules, then a few more; in Urdu or Arabic script by the script. */
    private fun categoryOf(content: List<String>, script: String?, around: List<String> = emptyList()): Pair<Cat, String>? {
        content.firstNotNullOfOrNull { extra[it] }?.let { return it }
        val words = (content + content.map { Normalizer.root(it) } + around).distinct()
        if (words.isNotEmpty()) Parser.guessCategory(words.joinToString(" "))?.let { found ->
            // "doctor ki fees", "mobile ka bill": the fee or bill of a known thing goes with that thing.
            if (found.second != "Fees & charges" && found.second != "Other bills") return found
            return content.filter { it !in setOf("fee", "fees", "bill", "bills", "charges") }.firstNotNullOfOrNull { Parser.guessCategory(it) } ?: found
        }
        if (script == null) return null
        val bare = script.split(Regex("""\s+""")).joinToString(" ") { word ->
            listOf("بال", "لل", "ال", "و").firstOrNull { word.length > it.length + 2 && word.startsWith(it) }?.let { word.removePrefix(it) } ?: word
        }
        return Parser.guessCategory(bare)
    }

    /** A short form of an everyday thing typed without vowels ("ptrl", "dwai"): the full word. */
    private fun expand(w: String) = if (w.length < 3 || Parser.guessCategory(w) != null) w else shortThings.firstOrNull { Understand.shortFor(w, it) } ?: w

    private fun isThing(x: String, c: Ctx): Boolean =
        x in extra || x in roleWords || x in familyWords || x in places || Parser.guessCategory(x) != null || shortThings.any { Understand.shortFor(x, it) } ||
            c.known.any { k -> k.lowercase().split(' ').any { alike(x, it) } } || x in synonyms || x in incomeWords || x in moneyNouns || x in unitWords

    private fun isContent(x: String) = num(x) == null && x !in stop && x !in dayWords && x !in moneyNouns && x !in unitWords && x !in honorifics &&
        x !in giveWords && x !in getWords && x !in returnWords && x !in loanWords && x !in sellWords && x !in makeWords && x !in workWords &&
        x !in spendWords && x !in inWords && x !in pronouns && x !in bookWords && x !in newWords && x !in hereWords && x !in perWords && x !in eachWords && x !in sayingWords && x.length >= 2

    /** Words around what was bought that are not its name: how it was said ("bola", "kaha") or what it was like ("achcha kapde"). */
    private val sayingWords = setOf("bola", "boli", "bole", "bolo", "kaha", "kahi", "kahe", "suno", "dekho", "achcha", "acha", "accha", "achha", "acchha",
        "bohat", "bahut", "bht", "zyada", "ziada", "naya", "nayi", "naye", "purana", "purani", "achi", "achhi", "acchi", "good", "nice")

    // ---------- the text ----------

    /** The message ready to read: Roman letters, lower case, every number in digits ("2 hazar" 2000, "5k" 5000, "1,500" 1500). */
    private fun prepare(raw: String, roman: String): String {
        val digits = raw.map { ch ->
            when (ch) {
                in '۰'..'۹' -> '0' + (ch - '۰')
                in '٠'..'٩' -> '0' + (ch - '٠')
                in '०'..'९' -> '0' + (ch - '०')
                else -> ch
            }
        }.joinToString("")
        var t = (if (digits != raw) runCatching { Translit.toRoman(digits) }.getOrDefault(digits) else roman).lowercase(Locale.ROOT)
        t = t.replace(Regex("""(?<=\d),(?=\d{2,3}(?!\d))"""), "")
        t = t.replace(Regex("""(?<![\p{L}])(?:rs|pkr|sar|inr|aed)\.?\s*(?=\d)"""), " ").replace("/-", " ").replace("/=", " ")
        t = t.replace(Regex("""(\d+(?:\.\d+)?)k(?![\p{L}])""")) { plain(it.groupValues[1].toDouble() * 1000) }
        // "5oo": zeros typed as the letter o. "15000 aa gaya": came ("aaya").
        t = t.replace(typed) { it.value.replace('o', '0') }
        t = t.replace(Regex("""(?<![\p{L}])aa\s+(gaya|gya|gayi|gyi|gai|gaye|gye|gae)(?![\p{L}])""")) { "aay" + it.groupValues[1].last() }
        t = t.replace(Regex("""(\d)(\p{L})"""), "$1 $2").replace(Regex("""(\p{L})(\d)"""), "$1 $2")
        t = t.replace(Regex("""(?<![\p{L}])(ek|aik|do|teen|char|chaar|panch|paanch|chhe|che|saat|aath|nau|das|dus|\d+)\s+(?:so|sow|sao)(?![\p{L}])"""), "$1 sau")
        // "hazar" written without its vowels or with others ("hazr", "hzar", "hzr", "hajar", "hazaar").
        t = t.replace(Regex("""(?<![\p{L}])h+a*[zj]+a*r+(?![\p{L}])"""), "hazar").replace(Regex("""(?<![\p{L}])(?:laakh|lak|lakh+)(?![\p{L}])"""), "lakh")
        // "dahi hazar": dhai hazar (2500) typed with two letters swapped, not curd.
        t = t.replace(Regex("""(?<![\p{L}])dahi(?=\s+(?:sau|hazar|hazaar|lakh)(?![\p{L}]))"""), "dhai")
        t = Parser.joinAmounts(t)
        t = t.replace(Regex("""(?:(sa+[dr]h(?:e|ay|ey|y|ai|ae)|sawa|sava|paune|pone)\s+)?(\d+(?:\.\d+)?)\s*(sau|hundred|hazar|hazaar|hazzar|hajar|thousand|lakh|lac|lakhs|lacs|crore|karor|karod)(?![\p{L}])""")) { m ->
            val part = when (m.groupValues[1]) { "" -> 0.0; "sawa", "sava" -> 0.25; "paune", "pone" -> -0.25; else -> 0.5 }
            val times = when (m.groupValues[3]) { "sau", "hundred" -> 100.0; "lakh", "lac", "lakhs", "lacs" -> 100_000.0; "crore", "karor", "karod" -> 10_000_000.0; else -> 1000.0 }
            val n = m.groupValues[2].toDouble()
            // "5000 hazar ka suit": a number already in thousands with "hazar" said after it is that number.
            if (times == 1000.0 && part == 0.0 && n >= 1000) plain(n) else plain((n + part) * times)
        }
        // "adha kilo gosht", "dedh litre doodh": half a kilo is 0.5 kg.
        t = t.replace(Regex("""(?<![\p{L}\d])(adha|aadha|addha|adhi|aadhi|adhe|aadhe|dedh|dairh|derh|dhai|dhaai)\s+(?=(?:kilo|kg|litre|liter|ltr|dozen|darjan|meter|metre|gaz|feet|ft|maund|mann)(?![\p{L}]))""")) {
            when (it.groupValues[1]) { "dedh", "dairh", "derh" -> "1.5 "; "dhai", "dhaai" -> "2.5 "; else -> "0.5 " }
        }
        // "din bhar ka kharcha": all day, no thing ("bhar" is no "bharai").
        t = t.replace(Regex("""(?<![\p{L}])(?:(?:sara|saara|poora|pura)\s+)?din\s+bhar(?![\p{L}])"""), " ")
        // "5000 kia suit": "kia" written for "ka" after the amount.
        t = t.replace(Regex("""(?<=\d)\s+kia(?![\p{L}])"""), " ka")
        // "hamid ke naam 1000 likh do": put on his account, the same as given to him ("hamid ko 1000 diye"); before "do" is read as 2.
        if (Regex("""(?<![\p{L}])(?:k|ke|kay|ki)\s+(?:naam|nam|name)(?![\p{L}])""").containsMatchIn(t) && Regex("""(?<![\p{L}])(?:likh\p{L}*|daal|dal|dalo|daalo|daldo|daaldo)(?![\p{L}])""").containsMatchIn(t))
            t = t.replace(Regex("""(?<![\p{L}])(?:k|ke|kay|ki)\s+(?:naam|nam|name)(?:\s+(?:par|pe|pay|py|per))?(?![\p{L}])"""), "ko")
                .replace(Regex("""(?<![\p{L}])(?:(?:likh|daal|dal)\s+(?:do|dou|den|dein|dain|dena|diya|di|de|lo|lein|len)|likh\p{L}*|dalo|daalo|daldo|daaldo)(?![\p{L}])"""), "diye")
        // "ye 450 received me daal do", "15 ka nashta daal do": put it in (written down), not daal the lentils.
        t = t.replace(Regex("""(?<![\p{L}])(?:daal|dal|daalo|dalo)\s+(?:do|dou|dein|den|dain|dena|diya|dijiye)(?![\p{L}])|(?<![\p{L}])(?:daldo|daaldo)(?![\p{L}])"""), "likh do")
        t = runCatching { NumberWords.convert(t) }.getOrDefault(t)
        // A lone number word before "ka" or a verb ("pachas diye", "bees ki chai"), which the number reader leaves.
        return t.replace(Regex("""(?<![\p{L}\d])(""" + numberWords.keys.joinToString("|") + """)\s+(?=(?:ka|ki|ke|rupay|rupaye|rs|riyal|diye|diya|di|mile|mila|mili|liye|liya|li|lagaye|lage|laga)(?![\p{L}]))""")) {
            numberWords.getValue(it.groupValues[1]) + " "
        }
    }

    private val TOKEN = Regex("""\d+(?:\.\d+)?|[\p{L}\p{M}']+|[,;!?\n&+@/%]|(?<!\d)\.|\.(?!\d)""")

    /** A number with the letter o for its zeros ("5oo", "1o00"). */
    private val typed = Regex("""(?<![\p{L}\d])\d[\do]*o[\do]*(?![\p{L}\d])""", RegexOption.IGNORE_CASE)

    /** [text] cut into the words read here: lower case, each number whole, "&" as "aur", "%" as "percent". */
    private fun words(text: String) = TOKEN.findAll(text.lowercase(Locale.ROOT)).map { tokenOf(it.value) }.filter { it.isNotBlank() }.toList()

    private fun tokenOf(x: String) = when (x) {
        "&", "+" -> "aur"
        "@" -> "at"
        "%" -> "percent"
        "/" -> "per"
        "\n", ";", "!", "." -> ","
        else -> x.trim('\'')
    }

    private fun num(x: String): Double? = if (x.isNotEmpty() && x[0].isDigit()) x.toDoubleOrNull() else null

    /** Clauses: cut at commas, at "aur" once a number was said, and after a finished verb when another number follows. */
    private fun split(t: List<String>): List<List<String>> {
        val out = mutableListOf<List<String>>()
        var cur = mutableListOf<String>()
        var counted = false
        fun push() { if (cur.isNotEmpty()) out += cur; cur = mutableListOf(); counted = false }
        for (i in t.indices) {
            val x = t[i]
            when {
                x == "," -> if (counted) push()
                // "3000 aur banai": more, not "and".
                x == "aur" && num(t.getOrNull(i - 1).orEmpty()) != null && t.getOrNull(i + 1).let { it in endVerbs || it in makeWords } -> cur += x
                x in joiners && counted -> push()
                // "… 12000 ke hisab se 5000 cash liye": a new amount after a rate said, once the clause has its verb.
                num(x) != null && counted && rateEnds(cur) && cur.any { it in endVerbs && it !in beWords } -> { push(); cur += x }
                // "…thay, jis me se …", "us mein se": what follows was spent out of it.
                counted && x in outOf && t.getOrNull(i + 1) in setOf("me", "mein", "men", "main", "mai") && t.getOrNull(i + 2) in setOf("se", "say", "sy") -> { push(); cur += x }
                // "hamid ko 500 diye 500": the amount said again at the end is the same one.
                num(x) != null && i == t.lastIndex && x in cur && t.getOrNull(i - 1) in endVerbs -> {}
                // "12000 ki hazar": "ki" after a number is "of", not a finished verb.
                counted && t.getOrNull(i - 1) in endVerbs && x !in endVerbs && x !in stop && numberAhead(t, i) && !ratePhrase(t, i) && !rateOnly(t, i) &&
                    !(t.getOrNull(i - 1) in priceWords && num(t.getOrNull(i - 2).orEmpty()) != null) -> { push(); cur += x }
                else -> cur += x
            }
            // "3 din", "5 baje", "3 bachay": a time or a count, not an amount.
            if (num(x) != null && !notAmount(t, i)) counted = true
        }
        push()
        return out
    }

    private fun numberAhead(t: List<String>, i: Int): Boolean {
        for (j in i until t.size) { if (t[j] == "," || t[j] in joiners) return false; if (num(t[j]) != null) return true }
        return false
    }

    /** True when [cur] ends with a rate said: "… 12000 ke hisab se", "… 300 rate", "… 1100 per 1000", "… 12 each". */
    private fun rateEnds(cur: List<String>): Boolean {
        val n = cur.size
        return (n >= 4 && num(cur[n - 4]) != null && cur[n - 3] in priceWords && cur[n - 2] in rateWords && cur[n - 1] in fromWords) ||
            (n >= 2 && num(cur[n - 2]) != null && (cur[n - 1] == "rate" || cur[n - 1] in eachWords)) ||
            (n >= 3 && num(cur[n - 3]) != null && cur[n - 2] in perWords && (num(cur[n - 1]) == 1000.0 || cur[n - 1] in thousandWords))
    }

    /** "… li tariq traders se 11000 ke hisab se": up to the next verb or joiner only a rate (and who), so no new clause. */
    private fun rateOnly(t: List<String>, i: Int): Boolean {
        val rest = t.drop(i).takeWhile { it != "," && it !in joiners && it !in endVerbs }
        val at = rest.indices.filter { num(rest[it]) != null }
        return at.isNotEmpty() && at.all { ratePhrase(rest, it) } && (i + rest.size == t.size || t[i + rest.size] == "," || t[i + rest.size] in joiners)
    }

    private fun ratePhrase(t: List<String>, i: Int): Boolean {
        val skip = if (t.getOrNull(i + 1) in currencyWords) 1 else 0
        val a = t.getOrNull(i + 1 + skip)
        val b = t.getOrNull(i + 2 + skip)
        return t[i] in perWords || t[i] in setOf("rate", "at") || (num(t[i]) != null && (a in perWords || a == "rate" || a in eachWords ||
            a in setOf("wala", "wali", "wale") || (a in priceWords && (b in rateWords || b in unitWords || b in setOf("ek", "aik")))))
    }

    /** "hamid ko 500 nahi 5000 diye": a number put right as it is said; the second one is meant (a saved one is changed before this is read). */
    private fun putRight(t: List<String>): List<String> {
        val i = t.indices.firstOrNull { num(t[it]) != null && t.getOrNull(it + 1) in setOf("nahi", "nahin", "nhi", "nai") && num(t.getOrNull(it + 2).orEmpty()) != null } ?: return t
        return t.take(i) + t.drop(i + 2)
    }

    /** "petrol 500 chai 50 aur rickshaw 100 total 650": a total at the end that adds up the amounts before it is a check, not one more entry. */
    private fun withoutTotal(t: List<String>): List<String> {
        val i = t.indexOfLast { it in setOf("total", "kul", "totl", "ttl") }
        val n = num(t.getOrNull(i + 1).orEmpty()) ?: return t
        if (i < 1 || t.drop(i + 2).any { num(it) != null || isContent(it) }) return t
        val before = t.indices.filter { it < i && num(t[it]) != null && !isQty(t, it) }.map { num(t[it])!! }
        if (before.size < 2 || kotlin.math.abs(before.sum() - n) > 0.5) return t
        return t.take(i).dropLastWhile { it == "," || it in joiners }
    }

    /** Messages that are not new entries: questions, changes, deletes, "nahi 400 tha", plans, checks and filters. */
    private fun blocked(w: List<String>): Boolean {
        if ("?" in w || w.any { it in askWords || it in editWords || it in noWords } || plan(w) || filter(w) || checking(w)) return true
        if (negated(w)) return true
        // "hisab" is a question unless it is a rate ("1100 ke hisab se") or the account money went into.
        if (w.indices.any { w[it] in rateWords && w[it] != "rate" && w.getOrNull(it + 1) !in fromWords && !intoAccount(w, it) }) return true
        val command = w.indices.any { i -> (w[i] in setOf("kar", "kr", "bana", "bna") && w.getOrNull(i + 1) in setOf("do", "dein", "den", "dena", "dijiye", "dain")) || w[i] in commandWords }
        val entry = w.any { it.startsWith("entr") }
        val save = w.any { it in saveWords }
        // "aakhri entry 50 ki kar do": a change to a saved entry.
        if (command && entry && w.any { it in lastWords }) return true
        if (command) return !(save || entry)
        if (entry) return !save
        // "ye 60 tha": a correction of what was saved.
        if (w.firstOrNull() in setOf("ye", "yeh", "yah", "is", "isko", "ise", "wo", "woh") && w.any { it in setOf("tha", "thi", "the", "thay") }) return true
        return false
    }

    /** "theek hai doodh 180", "acha hai 300 ki chai": how many words of an OK come before the entry (no part of it). */
    private fun okLead(w: List<String>) = w.indexOfFirst { it !in okWords && it !in nowWords }.takeIf { k -> k > 0 && w.take(k).any { it in okWords } } ?: 0

    /** "10000 diye hisab mein": the "hisab" at [i] is the account money given or taken went into, not a question. */
    private fun intoAccount(w: List<String>, i: Int) =
        w.getOrNull(i + 1) in setOf("me", "mein", "men", "main", "mai") && w.any { it in giveWords || it in getWords || it in returnWords }

    /** A plan, wish, condition or choice, not money that moved: "dalwana hai", "le lun", "karunga", "agar … to", "sochta hun", "500 ya 1000", "i want". */
    private fun plan(w: List<String>): Boolean = w.indices.any { i ->
        val x = w[i]
        val next = w.getOrNull(i + 1)
        x in wishWords || x in setOf("agar", "agr") || x in subjunctive || (x.length >= 6 && CAUSATIVE.containsMatchIn(x)) ||
            (x.length >= 4 && x !in notFuture && FUTURE.containsMatchIn(x)) || (x in setOf("ga", "gi", "ge", "gay") && i > 0 && num(w[i - 1]) == null) ||
            (x.length >= 4 && x !in notInfinitive && INFINITIVE.containsMatchIn(x) && next in mustWords && (i + 2 until w.size).none { done(w, it) }) ||
            (x == "plan" && (next in beWords || w.getOrNull(i - 1) in possessives)) || (x == "going" && next == "to") ||
            // "petrol dalwa dena": asked to be done.
            (x in setOf("dena", "lena") && i == w.lastIndex && w.none { it in saveWords }) ||
            (x == "ya" && (maxOf(0, i - 3) until i).any { num(w[it]) != null } && (i + 1..minOf(w.lastIndex, i + 3)).any { num(w[it]) != null })
    }

    /** A filter in a question, never an amount: "500 se zyada", "above 100", "pichle 3 kharche", "top 3", "3 sab se bare". */
    private fun filter(w: List<String>): Boolean = w.indices.any { i ->
        val a = w.getOrNull(i + 1)
        val b = w.getOrNull(i + 2)
        num(w[i]) != null && ((a in fromWords && b in moreLess) || w.getOrNull(i - 1) in setOf("above", "over", "under", "below", "than", "upto") ||
            (w.getOrNull(i - 1) in lastWords && a !in timeUnits && w.none { it in giveWords || it in getWords || it in returnWords }) ||
            (a == "sab" && b in fromWords && w.getOrNull(i + 3) in biggest))
    }

    /** "500 nai diye", "nahi liye", "didn't pay": not given, not taken. */
    private fun negated(w: List<String>) =
        w.indices.any { w[it] in setOf("nai", "na", "nahi", "nahin", "nhi", "not", "didnt") && w.getOrNull(it + 1) in endVerbs && w.getOrNull(it + 1) !in beWords }

    /** "500 diye the na": a check of what is saved, not a new entry. */
    private fun checking(w: List<String>) = w.size >= 2 && (w.last() in setOf("na", "naa", "nah") && w[w.size - 2] in endVerbs ||
        w[w.size - 2] == "ya" && w.last() in setOf("nahi", "nahin", "nhi", "nai"))

    /**
     * A clause that says how things are, not money that moved: a price or fact ("meri salary 50000 hai", "petrol 300 ho gaya"),
     * a habit ("chai 60 ki milti hai", "roz 10000"), a balance ("40000 baqi hai", "opening balance 50000") or a request ("500 maange").
     */
    private fun statement(w: List<String>): Boolean {
        if (w.indices.any { done(w, it) }) return false
        // "500 kharcha hua hai", "sale ho gayi": money that moved, said with its noun.
        val happened = w.any { it in setOf("hua", "hui", "hue", "huwa", "huwi", "gaya", "gayi", "gaye", "gya", "gyi", "gye", "gai") }
        if (happened && w.any { it in spendWords || it in saleWords || it == "payment" }) return false
        val lead = okLead(w)
        // English "is", "have" only before a number ("my rent is 15000"): "is mahine" is "this month".
        return w.indices.any { i -> i >= lead && w[i] in nowWords && (w[i] !in setOf("is", "are", "am", "has", "have") || num(w.getOrNull(i + 1).orEmpty()) != null) } ||
            w.any { it in balanceWords || it in requestWords } || (happened && "ho" in w)
    }

    /** Money that moved: given, taken, spent, sold, made, came ("diye", "kharida", "aaya"); "ki" only as a verb ("bharai ki"), not "60 ki". */
    private fun done(w: List<String>, i: Int): Boolean {
        val x = w[i]
        if (w.getOrNull(i + 1) in setOf("raha", "rahi", "rahe", "rha", "rhi", "rhe")) return false
        if (x == "ki") return i > 0 && num(w[i - 1]) == null && w.getOrNull(i + 1).let { it == null || it in beWords || it == "," || it in joiners }
        return x in doneWords
    }

    /** A number that is a time, a count, a label or a phone number ("5 baje", "3 bachay", "class 5", "03001234567"), never money. */
    private fun notAmount(w: List<String>, i: Int): Boolean = w.getOrNull(i + 1).let { it in timeUnits || it in countWords } ||
        w.getOrNull(i - 1) in labelWords || (w[i].startsWith("0") && w[i].length >= 7) ||
        // "1995 mein", "san 2015": a year (a round 2000 stays an amount: "2000 mein liya").
        (num(w[i])?.let { it in 1900.0..2099.0 && it % 100.0 != 0.0 } == true && (w.getOrNull(i + 1) in yearAfter || w.getOrNull(i - 1) in yearBefore))

    /**
     * A clause with no one named is money when it says so: a money word or verb, a price ("500 ka"), a known thing, or only a
     * thing and its amount ("cement 1300"). "main 1995 mein paida hua", "testing 123", "1000 baar shukriya" are not.
     */
    private fun moneySaid(w: List<String>, known: List<String>): Boolean {
        val things = things(w)
        return w.indices.any { i ->
            done(w, i) || w[i] in moneyNouns || w[i] in currencyWords || w[i] in incomeWords || w[i] in saleWords || w[i] in spendWords || w[i] in loanWords ||
                (num(w[i]) != null && !notAmount(w, i) && w.getOrNull(i + 1) in possessives)
        } || things.any { x ->
            x in extra || Parser.guessCategory(x) != null || shortThings.any { Understand.shortFor(x, it) } || known.any { k -> k.lowercase().split(' ').any { alike(x, it) } }
        } || (things.size in 1..3 && w.all { it in things || num(it) != null || it in possessives || it in currencyWords || it in honorifics || it in bareWords ||
            // "cement 10 bori 14000", "mitti ki 4 trali 6000 per trali", "10 bori cement 1400 wali": a count and a price.
            it in unitWords || it in perWords || it in eachWords || it in setOf("wala", "wali", "wale") })
    }

    /** A verb, not a thing: "bharna (tha)", "bhar (diya)", "dalwa (liya)". */
    private fun verbAt(w: List<String>, i: Int): Boolean {
        val x = w[i]
        val next = w.getOrNull(i + 1)
        return (x.length >= 4 && x !in notInfinitive && INFINITIVE.containsMatchIn(x) && next in mustWords) ||
            (x in setOf("bhar", "bhr", "kar", "kr", "bhej", "rakh", "nikal", "utaar", "utar", "chuka") && next in afterStem) ||
            (x.endsWith("wa") && next in afterStem && (x + "ya") in doneWords)
    }

    /** The words of a clause that may name a thing or a person: not talk ("shukriya"), a count ("log") or a label ("class"). */
    private fun things(w: List<String>) = w.filter { isContent(it) && it !in talkWords && it !in countWords && it !in timeUnits && it !in labelWords }

    /**
     * One short question before saving, as a careful bookkeeper asks: an entry said with "shayad", a number typed with letters
     * ("5oo"), money back ten times what is owed, or a thousand times anything before. The very message sent again is
     * one more, saved at once.
     */
    private fun check(w: List<String>, typo: Boolean, saves: List<JSONObject>, c: Ctx): String? {
        if (w.any { it in doubtWords }) return "Not sure? Save it anyway?"
        if (typo) return "Did you mean " + saves.joinToString(" and ") { commas(it.optDouble("amount", it.optDouble("qty", 0.0))) } + "? Save it?"
        for (e in saves) {
            val p = e.optString("person").ifBlank { null } ?: continue
            val n = e.optDouble("amount", 0.0).takeIf { it > 0 } ?: continue
            val owed = balance(p, c)
            // "mohsin ne 12000 wapis kiye" when he owes 1,200: one zero too many.
            if (e.optString("type") == "received_back" && owed > 0.5 && n == 10 * owed) return "$p owes you ${commas(owed)}. Save ${commas(n)} anyway?"
            if (e.optString("type") == "paid_back" && owed < -0.5 && n == -10 * owed) return "You owe $p ${commas(-owed)}. Save ${commas(n)} anyway?"
            val most = c.all.filter { it.person.trim().equals(p, true) }.maxOfOrNull { it.amount } ?: continue
            if (n >= 100_000 && n >= 1000 * most) return "${commas(n)} is far more than anything with $p before. Save it anyway?"
        }
        return null
    }

    /** The app's own check before a save ends so; "haan" to it saves the message it asked about as said. */
    private val SURE = Regex("""Save (?:it|it anyway|[\d,.]+ anyway|[\d,.]+ (?:received|paid) to settle it)\?$""")
    private val yesWords = setOf("kar", "do", "karo", "kardo", "krdo", "bilkul", "please", "again", "dobara", "sure", "yeah", "yep", "jee", "g", "haanji")

    /** The message the app's own check asked about, when this one says yes to it ("haan", "ok save kar do"). */
    private fun confirmed(s: LocalAgent.Said): String? {
        if (!SURE.containsMatchIn(s.lastShown.trim()) || s.words.isEmpty() || s.words.size > 5) return null
        return if (s.words.all { it in keepWords || it in yesWords }) asked(s) else null
    }

    /** What [notAnEntry] gives for a question or filter with an amount ("500 se zyada ke kharche"): no entry, but a question. */
    const val QUESTION = "?"

    /**
     * Why the older rules must not save [text] as a new entry, as a short reply ("" for talk, [QUESTION] for a question);
     * null when it may be one. The same reading as here: a plan, a check, a doubt, a question or filter, or no money in it
     * at all ("mere 3 bachay hain").
     */
    fun notAnEntry(text: String, entries: List<Entry>): String? {
        val w = words(prepare(text, text))
        if (w.none { num(it) != null }) return null
        val known = Goods.known(entries)
        return when {
            plan(w) -> "Okay. Tell me once it is done, and I'll save it."
            checking(w) -> "Nothing saved. To check, ask like 'hamid ka hisab'."
            negated(w) -> "Okay, nothing saved."
            w.any { it in doubtWords } -> "Not sure? Tell me once you are, and I'll save it."
            filter(w) || "?" in w || w.indices.any { i -> val x = w[i]
                x in askWords || (x in rateWords && x != "rate" && !intoAccount(w, i)) || x.startsWith("report") || x.startsWith("entr") } -> QUESTION
            // As here, money with no one and nothing named ("500 ka", "maine 500 diye") is no entry either.
            split(w).all { cl ->
                val x = cl.filter { it !in dayWords }
                statement(x) || x.indices.none { num(x[it]) != null && !isQty(x, it) } || !moneySaid(x, known) ||
                    (things(x).isEmpty() && x.none { it in spendWords || it in incomeWords || it in saleWords })
            } -> ""
            else -> null
        }
    }

    /** Whether [text] says money moved ("petrol dalwaya", "salary mil gayi"), not a plan, a "nahi" or a question: then how much is asked. */
    fun saysDone(text: String): Boolean {
        val w = words(prepare(text, text))
        return w.indices.any { done(w, it) } && !plan(w) && !negated(w) && "?" !in w && w.none { it in askWords }
    }

    // ---------- answers to the app's own questions ----------

    private val COUNT = Regex("""How many did (.+) make, and of what\?""")
    private val RATE = Regex("""What rate for (.+)\?""")
    private const val HOW_MUCH_FOR = "How much was it for "
    private val LAST_RATE = Regex("""\(last ([\d.]+) (per 1000|each)\)""")
    private val CARD_RATE = Regex("""([\d.]+) (per 1000|each)""")
    private val keepWords = setOf("ok", "okay", "oky", "haan", "han", "ha", "yes", "ji", "same", "wohi", "wahi", "theek", "thik", "sahi", "save", "hai")
    /** The words a rate is said with, besides its number. */
    private val rateAnswerWords by lazy { priceWords + rateWords + perWords + eachWords + thousandWords + currencyWords + fromWords + keepWords +
        setOf("ek", "aik", "one", "eent", "wali", "wala", "wale", "thousand", "hazar", "sau", "rupees", "only", "bas", "tha", "thi") }

    /** The message to read when this one answers the app's last question: the earlier message with the person picked, the count or the rate. */
    private fun followUp(s: LocalAgent.Said): String? {
        LocalAgent.picked(s)?.let { return it }
        val asked = s.lastShown.trim()
        if (!asked.endsWith("?")) return null
        if (s.lower.isBlank()) return null
        // An answer is short, names no one and says no money word; anything else is a new message.
        val answer = s.counted.any { it.isDigit() } && s.words.size <= 4 && s.words.none { w -> w in giveWords || w in getWords || w in spendWords } &&
            s.host.names().none { n -> n.lowercase(Locale.ROOT).split(' ').any { it.length >= 3 && it in s.words } }
        COUNT.matchEntire(asked)?.let { m ->
            if (!answer) return null
            val name = m.groupValues[1]
            val usual = s.host.entries().filter { it.type == Type.PURCHASE && it.person.equals(name, true) && it.item.isNotBlank() }.maxByOrNull { it.date }?.item
            return "$name ne " + s.counted + if (usual != null && s.words.all { num(it) != null }) " $usual" else ""
        }
        if (asked.startsWith(HOW_MUCH_FOR)) {
            val meant = asked(s)
            if (meant == null || !answer) return null
            // "5 kg 500": the count goes in after the person ("ashraf ko 5 kg cheeni di"), the money at the end ("500 ki").
            val w = s.counted.lowercase(Locale.ROOT).split(Regex("""\s+""")).filter { it.isNotBlank() }
            val q = w.indices.firstOrNull { num(w[it]) != null && w.getOrNull(it + 1) in unitWords } ?: return meant + " " + s.counted
            val money = w.indices.firstOrNull { num(w[it]) != null && it != q }?.let { " " + w[it] + " ki" }.orEmpty()
            val count = w[q] + " " + w[q + 1]
            val after = Regex("""\b(ko|ku|ne|se)\b""").find(meant.lowercase(Locale.ROOT))?.range?.last
            return (if (after == null) "$count $meant" else meant.substring(0, after + 1) + " " + count + meant.substring(after + 1)) + money
        }
        RATE.matchEntire(asked)?.let {
            val meant = asked(s)
            // A rate is a number and rate words ("1100", "1100 per 1000", "12 rupay ki ek"); "petrol 500" is a new message.
            if (meant == null || !answer || s.words.any { w -> num(w) == null && w !in rateAnswerWords }) return null
            val bare = s.words.size == 1 && num(s.words[0]) != null
            return meant + " " + s.counted + if (bare) " ke hisab se" else ""
        }
        return null
    }

    /** The message the app's last question was about; when that one answered a question itself ("3000" to "How many…"), what it stood for. */
    private fun asked(s: LocalAgent.Said): String? {
        val lines = s.recent.lines()
        val at = lines.indexOfLast { it.startsWith("Person: ") }
        val before = lines.getOrNull(at)?.removePrefix("Person: ")?.trim() ?: return null
        val shownThen = lines.take(at).lastOrNull { it.startsWith("App: ") }?.removePrefix("App: ")?.trim().orEmpty()
        val roman = runCatching { Translit.toRoman(before) }.getOrDefault(before)
        return followUp(LocalAgent.Said(before, roman, AiAgent.counted(roman), s.host, s.now, "", emptyList(), shownThen, lines.take(at).joinToString("\n"), s.notes) { _, _, _ -> }) ?: before
    }

    /**
     * The rate card's answer to "What rate for …?": the message asked about, the rate and whether it is per thousand.
     * "900 per 1000" and "900 each" are what the card sends; "ok", "haan" or "same" keep the last rate the question showed.
     */
    private fun rateAnswer(s: LocalAgent.Said): Triple<String, Double, Boolean>? {
        val question = s.lastShown.trim()
        if (!RATE.matches(question)) return null
        val said = CARD_RATE.matchEntire(s.lower.trim())
            ?: LAST_RATE.find(question)?.takeIf { s.words.isNotEmpty() && s.words.size <= 2 && s.words.all { it in keepWords } }
            ?: return null
        val rate = said.groupValues[1].toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        return Triple(asked(s) ?: return null, rate, said.groupValues[2] == "per 1000")
    }

    // ---------- small helpers ----------

    private const val DAY = 86_400_000L

    private fun day(ms: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

    private fun plain(n: Double) = if (n == Math.floor(n)) n.toLong().toString() else n.toString()

    /** An amount as the app writes it: "40,000". */
    private fun commas(n: Double) = String.format(Locale.US, "%,.0f", n)

    private fun listed(names: List<String>) = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString(", ") + " or " + names.last()

    /** Days back said in a clause: aaj 0, kal 1, parso 2. */
    private fun relativeDay(w: List<String>): Int? = when {
        w.any { it in setOf("parso", "parson", "parsu", "parsun", "parsoon", "prso", "prson") } -> 2
        w.windowed(3).any { it == listOf("day", "before", "yesterday") } -> 2
        w.any { it in setOf("kal", "kl", "kall", "yesterday", "cal") } -> 1
        w.any { it in setOf("aaj", "aj", "today", "abhi") } -> 0
        else -> null
    }

    // ---------- words ----------

    private val toWords = setOf("ko", "ku", "kou", "koo")
    private val byWords = setOf("ne", "nay", "ny", "nei", "n")
    private val fromWords = setOf("se", "say", "sy", "sey", "sai", "sae")
    private val englishTo = setOf("gave", "give", "paid", "pay", "lent", "lend", "sent", "send", "transferred", "transfer", "giving", "paying")
    private val englishBy = setOf("gave", "paid", "returned", "sent", "lent", "gives", "pays", "made", "did", "brought", "bought", "sold", "supplied", "delivered",
        "took", "borrowed", "received", "got", "owes", "has", "produced")
    private val pronouns = mapOf(
        "usne" to 'B', "usnay" to 'B', "usny" to 'B', "isne" to 'B', "isnay" to 'B', "unhone" to 'B', "unhon" to 'B', "unhonne" to 'B', "inhone" to 'B',
        "usko" to 'T', "isko" to 'T', "unko" to 'T', "inko" to 'T', "use" to 'T', "usay" to 'T', "ise" to 'T', "isay" to 'T', "unhe" to 'T', "unhen" to 'T',
        "him" to 'T', "them" to 'T', "usse" to 'F', "isse" to 'F', "unse" to 'F', "inse" to 'F', "ussay" to 'F',
        "uske" to '-', "uska" to '-', "uski" to '-', "iske" to '-', "iska" to '-', "iski" to '-', "unke" to '-', "unka" to '-', "unki" to '-', "his" to '-'
    )
    private val honorifics = setOf("bhai", "bhae", "sahab", "sahib", "saab", "sb", "ji", "jee", "bhaijan", "bhaijaan", "seth", "mian", "miyan")
    private val giveWords = setOf("diye", "diya", "di", "dia", "diy", "diay", "dye", "de", "dey", "dy", "dee", "dii", "diyay", "diae", "diyey", "diyee", "dena", "dedo",
        "dediye", "dediya", "dedi", "deye", "dein", "gave", "give", "given", "gives", "paid", "pay", "lent", "lend", "send", "sent", "bheje", "bheja", "bheji",
        "bhejay", "bhejy", "bhejo", "bhej", "transfer", "transferred", "diyea", "diey", "dya", "dyi", "diyye", "diyain")
    private val getWords = setOf("mile", "mila", "mili", "mil", "mily", "milay", "miley", "mle", "mla", "mli", "liye", "liya", "li", "le", "lia", "lie", "lea",
        "liay", "liyay", "aaye", "aaya", "aayi", "aye", "aya", "ayi", "aai", "aae", "received", "recieved", "receive", "recieve", "got", "get", "took", "take",
        "taken", "wasool", "wasul", "vasool", "wusool", "collected", "collect", "earned", "borrowed", "borrow")
    /** "aaya", "aayi": came, money only when an amount or a money word says so. */
    private val cameWords = setOf("aaye", "aaya", "aayi", "aye", "aya", "ayi", "aai", "aae")
    private val inWords = setOf("mile", "mila", "mili", "mil", "mily", "milay", "miley", "aaye", "aaya", "aayi", "aye", "aya", "ayi", "aai", "received",
        "recieved", "got", "earned", "wasool", "wasul", "vasool", "kamaye", "kamaya")
    private val returnWords = setOf("wapis", "wapas", "waps", "wapsi", "vapis", "vapas", "vaapis", "waapis", "lautaye", "lotaye", "lautaya", "lotaya", "lautai",
        "lotai", "lota", "lotaa", "lauta", "return", "returned", "back", "repaid", "repay", "utaar", "utar", "utara", "utaara", "utari", "utare", "chuka",
        "chukaya", "chukaye", "chukai", "chukta", "ada")
    /** Return words that say no giving by themselves: "wapis" needs its verb ("wapis kiye"). */
    private val backAlone = setOf("wapis", "wapas", "waps", "wapsi", "vapis", "vapas", "vaapis", "waapis", "back", "ada")
    private val didWords = setOf("kiye", "kiya", "kia", "ki", "kar", "kr", "kardiye", "kardiya", "krdiye", "krdiya")
    private val loanWords = setOf("udhaar", "udhar", "udaar", "udhari", "udhaari", "udar", "udhr", "udhaara", "qarz", "qarza", "karz", "karza", "qarze", "karze", "loan", "loans",
        "borrow", "borrowed", "lend", "lent")
    private val sellWords = setOf("becha", "bechi", "beche", "bechay", "bechy", "bech", "sold", "sell", "sells", "farokht")
    private val makeWords = setOf("dali", "daali", "dala", "dale", "daale", "dalwai", "banai", "banaye", "banaya", "banayi", "bani", "bane", "bnai", "kiya", "kiye",
        "kia", "kari", "kare", "kri", "made", "make", "did", "done", "produced", "laya", "layi", "laye", "lai", "laaya", "supplied", "supply", "delivered",
        "brought", "tayyar", "tayar", "nikali", "nikale", "bhari", "bhare")
    private val workWords = setOf("kaam", "work", "worked", "mazdoori", "mazduri", "molding", "moulding")
    private val spendWords = setOf("kharch", "kharcha", "kharche", "kharchay", "khrcha", "khrch", "khrche", "spent", "spend", "lagaye", "lagay", "lage", "laga", "lagi", "lag", "lagai", "lgaye",
        "dalwaya", "dalwaye", "bhara", "bharwaya", "bharwaye", "khaya", "khaye", "khai", "khaaya", "piya", "pi", "pee", "bought", "buy", "purchased", "kharida",
        "kharide", "kharidi", "khareeda", "khareedi", "khareede")
    private val incomeWords = setOf("salary", "tankhwah", "tankhwa", "tankha", "tankhuwa", "tankhah", "tanqa", "income", "aamdani", "amdani", "kamai", "kamaai",
        "kamaye", "kamaya", "commission", "comission", "bonus", "overtime", "profit", "munafa", "nafa", "interest", "sood", "tip", "tips", "dihari", "dehari",
        "wages", "earning", "earnings", "freelance", "freelancing", "fiverr", "upwork")
    /** Pay for work: earned, unless given or someone else's (see [spending]). */
    private val wageWords = setOf("salary", "tankhwah", "tankhwa", "tankha", "tankhuwa", "tankhah", "tanqa", "dihari", "dehari", "wages", "wage")
    private val moneyNouns = setOf("advance", "edvance", "adv", "paise", "pese", "paisay", "pesay", "paisa", "pesa", "rupay", "rupaye", "rupees", "rupee", "rs",
        "riyal", "riyals", "rial", "sar", "pkr", "dollar", "dollars", "dirham", "rupy", "rupe", "rupaiye", "rupaya", "rupya", "rupiya", "rakam", "raqam", "amount", "cash", "naqad", "naqd", "payment", "total", "kul",
        "money", "price", "keemat", "qeemat", "jama", "jamaa", "baqi", "baki", "baaqi", "bakaya", "balance", "remaining", "due", "easypaisa", "easypesa",
        "jazzcash", "jazcash", "online", "bank", "nayapay", "sadapay", "stcpay", "upi", "gpay", "paytm")
    private val unitWords = setOf("pcs", "pc", "piece", "pieces", "nag", "adad", "bori", "boriyan", "bag", "bags", "kg", "kilo", "kilos", "dozen", "darjan",
        "maund", "mann", "ton", "tons", "trolley", "trolly", "truck", "feet", "ft", "foot", "meter", "metre", "gaz", "litre", "liter", "ltr", "packet", "packets",
        "carton", "cartons", "box", "boxes", "than", "thaan", "jora", "joray", "suit", "suits", "trali", "tralli", "tralley", "man")
    private val priceWords = setOf("ka", "ki", "ke", "k", "kay", "ky", "kaa")
    private val rateWords = setOf("hisab", "hisaab", "hesab", "hisb", "hsab", "hsaab", "hesaab", "rate")
    /** Sacks and loads: "50 bori cement 1200 ki" is 1200 a sack. */
    private val containerUnits = setOf("bori", "boriyan", "bag", "bags", "truck", "trolley", "trolly", "trali", "tralli", "tralley", "ton", "tons", "maund", "mann", "man",
        "carton", "cartons")
    /** Things that also count a thing after a number ("pepsi 2 botal 300", "tiles 50 dabba"); alone they are the thing ("botal 100"). */
    private val vessels = setOf("botal", "botlen", "bottle", "bottles", "dabba", "dabbe", "dabbay", "dabbon")
    private val perWords = setOf("per", "fi", "har", "/")
    private val eachWords = setOf("each", "apiece")
    private val thousandWords = setOf("hazar", "hazaar", "thousand", "1000")
    private val thingAfterPrice = setOf("ek", "aik")
    private val bookWords = mapOf(
        "staff" to Sides.STAFF, "worker" to Sides.STAFF, "workers" to Sides.STAFF, "mazdoor" to Sides.STAFF, "mazdur" to Sides.STAFF, "karigar" to Sides.STAFF,
        "kaarigar" to Sides.STAFF, "labour" to Sides.STAFF, "labor" to Sides.STAFF, "employee" to Sides.STAFF, "mulazim" to Sides.STAFF, "naukar" to Sides.STAFF,
        "customer" to Sides.CUSTOMERS, "customers" to Sides.CUSTOMERS, "grahak" to Sides.CUSTOMERS, "gahak" to Sides.CUSTOMERS, "client" to Sides.CUSTOMERS,
        "buyer" to Sides.CUSTOMERS, "supplier" to Sides.SUPPLIERS, "suppliers" to Sides.SUPPLIERS, "vendor" to Sides.SUPPLIERS, "dealer" to Sides.SUPPLIERS
    )
    private val newWords = setOf("naya", "nayi", "naye", "new", "nya", "nye")
    /** "yahan", "idhar", "isme": here, on the account just shown. */
    private val hereWords = setOf("yahan", "yahaan", "yaha", "yhan", "idhar", "idher", "isme", "ismein", "ismain", "ismen")
    /** "le gaya", "de gayi": a give or take said with "went", so the one named did it. */
    private val stems = setOf("le", "de", "dey", "dy", "dee")
    private val goneWords = setOf("gaya", "gayi", "gaye", "gya", "gyi", "gye", "gai", "gae")
    /** "mujhe", "hamein": to the owner. */
    private val meWords = setOf("mujhe", "mjhe", "mujhko", "hamein", "humein")
    /** "mere liye", "apne liye": for the owner. */
    private val ownWords = setOf("mere", "hamare", "apne")
    private val forLiye = setOf("liye", "lie", "lye")
    /** "poore paise", "sara udhaar": all of it. */
    private val fullWords = setOf("poore", "poora", "pura", "poori", "puri", "sara", "sare", "saara", "saare", "saari", "full")
    /** "maine", "humne": the owner did it. */
    private val ownerWords = setOf("maine", "mene", "mainay", "humne", "hamne")
    private val familyWords = setOf("ammi", "ami", "amma", "abbu", "abu", "abba", "walid", "walida", "biwi", "bivi", "wife", "husband", "shohar", "beta", "beti",
        "bacha", "bache", "bachay", "bachon", "bachoon", "bacho", "bachchon", "kids", "children", "family", "behen", "bhen", "behan", "sister", "brother", "mother",
        "father", "parents", "gharwalon", "gharwale", "nana", "nani", "dada", "dadi", "chacha", "chachi", "mamu", "khala", "phuphi")
    private val places = setOf("ghar", "home", "dukan", "dukaan", "shop", "office", "bank", "market", "bazar", "bazaar", "masjid", "pump", "workshop", "godown",
        "jazzcash", "easypaisa", "online", "card", "atm", "raast", "wallet", "account", "khata", "khate")
    private val brickWords = setOf("eent", "eint", "int", "ent", "brick", "bricks", "ainth", "eenth")
    /** English words for the things the owner names in Urdu, to find the name in use ("raw bricks": Kachi eent). */
    private val synonyms = mapOf("raw" to "kachi", "unbaked" to "kachi", "green" to "kachi", "baked" to "pakki", "fired" to "pakki", "burnt" to "pakki",
        "brick" to "eent", "bricks" to "eent", "loading" to "bharai", "loaded" to "bharai", "unloading" to "nikasi", "unloaded" to "nikasi",
        "moulding" to "thapai", "molding" to "thapai")
    private val dayWords = setOf("aaj", "aj", "today", "kal", "kl", "kall", "yesterday", "parso", "parson", "parsu", "parsun", "parsoon", "prso", "prson", "abhi")
    /** "mere pas … tha": what one had ("pas"), and the words that only say it was or is. */
    private val haveWords = setOf("pas", "paas", "pass", "pasy", "jeb", "jaib", "pocket", "wallet")
    private val outOf = setOf("jis", "jin", "us", "os", "is", "un", "in")
    private val beWords = setOf("tha", "thay", "the", "thi", "thy", "thae", "hai", "hain", "hen", "hy")
    private val joiners = setOf("aur", "or", "ar", "aor", "awr", "and", "phir", "fir", "then", "also", "plus", "orr")
    private val endVerbs = setOf("diye", "diya", "di", "dia", "diy", "de", "dye", "mile", "mila", "mili", "liye", "liya", "li", "le", "lia", "dala", "dali", "daali",
        "dale", "dalwaya", "bhara", "bhari", "khaya", "khai", "khaye", "piya", "pi", "kharida", "kharide", "kharidi", "bheje", "bheja", "bheji", "kiya", "kiye", "ki",
        "kia", "aaye", "aaya", "aayi", "aye", "aya", "gave", "paid", "spent", "bought", "got", "received", "sent", "took", "lent", "borrowed", "returned", "sold",
        "becha", "bechi", "banai", "banaye", "lagaye", "laga", "lage", "hai", "hain", "tha", "thi", "the", "thay", "thy", "thae")
    private val askWords = setOf("kitna", "kitne", "kitni", "kitnay", "kitny", "kya", "kyun", "kyon", "kab", "kahan", "kaun", "kon", "kis", "kisne",
        "kisko", "kese", "kaise", "how", "what", "when", "where", "who", "whom", "which", "why", "show", "dikhao", "dikha", "dikhana", "batao", "bata", "btao",
        "bataen", "bataiye", "list", "report", "summary", "pdf", "statement", "dekho", "dekh", "search", "find")
    private val editWords = setOf("delete", "del", "dlt", "hata", "hatao", "hatado", "hatain", "mita", "mitao", "remove", "cancel", "undo", "restore", "badal",
        "badlo", "badla", "badli", "change", "changed", "update", "edit", "galat", "ghalat", "glt", "wrong", "jagah", "jaga", "instead", "rename", "naam",
        "merge", "sahi", "correct", "fix", "jo", "trash")
    private val noWords = setOf("nahi", "nahin", "nhi", "nahee", "not", "didnt", "didn't", "mat", "agar", "if", "owe", "owes", "owed", "order", "dena", "dene",
        "lena", "lene", "dunga", "doonga", "dungi", "denge", "lunga", "loonga", "lenge", "will", "chahiye", "karunga", "karenge", "dega", "degi", "dengi",
        "lega", "legi", "aayega", "ayega", "aaega", "number", "nmbr")
    /** Words of a plan or wish ("sochta hun", "chahiye", "i want to"), and of a choice not made yet ("le lun", "dalwaun"). */
    private val wishWords = setOf("sochta", "sochti", "sochte", "soch", "socha", "sochi", "sochra", "sochna", "chahta", "chahti", "chahte", "chahiye",
        "chahye", "chaiye", "chahie", "chahiay", "chaahiye", "irada", "iraada", "want", "wants", "wanna", "need", "needs", "planning", "gonna", "intend",
        "should", "tomorrow")
    private val subjunctive = setOf("lun", "loon", "lon", "loun", "lu", "doon", "dun", "du", "bhejun", "bhejoon", "kharidun", "kharidoon")
    /** "dalwaunga", "karenge", "milega", "doge": what will be, not what was. */
    private val FUTURE = Regex("""(?:unga|ungi|oonga|oongi|onga|ongi|enge|engi|oge|ogi|ega|egi)$""")
    private val notFuture = setOf("lungi", "yogi", "omega", "challenge", "revenge")
    /** "dalwana hai", "bhejne hain", "leni thi": what is to be done. */
    private val INFINITIVE = Regex("""(?:na|ni|ne|nay|ny)$""")
    private val notInfinitive = setOf("mahine", "mahina", "apne", "apna", "apni", "khana", "kirana", "sona", "pani", "purana", "purani", "rozana", "jurmana", "zamana", "kahani")
    private val mustWords = setOf("hai", "hain", "hy", "he", "hen", "tha", "thi", "the", "thay", "thy", "chahiye", "chahye", "chaiye", "chahie", "chahta",
        "chahti", "chahte", "padega", "parega", "padta", "parta", "hoga", "hogi")
    /** "dalwaun", "mangwaun": a choice of what to have done. */
    private val CAUSATIVE = Regex("""wa(?:un|on|oon)$""")
    private val moreLess = setOf("zyada", "ziada", "zaida", "ziyada", "zayada", "zyda", "kam", "kum", "upar", "oopar", "uper", "opar", "neeche", "niche",
        "nichay", "nichy", "more", "less")
    private val lastWords = setOf("last", "pichle", "pichhle", "pichli", "pichhli", "pichly", "pichlay", "pichla", "akhri", "aakhri", "aakhiri", "akhiri",
        "top", "latest", "recent")
    private val biggest = setOf("bare", "bade", "bari", "bara", "bada", "barey", "barhe", "zyada", "ziada", "mehnge", "mehngi", "mehanga", "big", "biggest", "largest")
    private val doubtWords = setOf("shayad", "shaayad", "shayed", "shyd", "shayd", "maybe", "perhaps", "probably")
    /** Words that say how things are now, or always: "hai", "is", "roz", "raha". */
    private val nowWords = setOf("hai", "hain", "hy", "hen", "he", "hoon", "hun", "hu", "is", "are", "am", "has", "have", "hota", "hoti", "hote",
        "rehta", "rehti", "rehte", "raha", "rahi", "rahe", "rha", "rhi", "rhe", "roz", "rozana", "daily", "everyday", "every")
    private val okWords = setOf("theek", "thik", "thek", "tik", "acha", "achha", "accha", "acchha", "achcha", "ok", "okay", "okk", "chalo")
    private val balanceWords = setOf("baqi", "baki", "baaqi", "bakaya", "baqaya", "bakaaya", "baqaaya", "balance", "opening", "remaining", "pending",
        "outstanding", "galla", "galle", "gallay", "owe", "owes", "owed")
    /** "500 maange", "mang raha tha": asked for, not given. */
    private val requestWords = setOf("mang", "maang", "mange", "mangay", "mangey", "maange", "maangay", "maangey", "mangi", "maangi", "mangta", "mangti",
        "mangte", "mangra", "mangna")
    /** Money that moved: given, taken, spent, sold, made, came (not the bare "give", "pay" of a habit or a plan). */
    private val doneWords by lazy {
        giveWords + getWords + spendWords + sellWords + inWords + returnWords + makeWords + endVerbs - beWords - setOf("ki", "dena", "kharch", "kharcha",
            "kharche", "kharchay", "khrcha", "khrch", "khrche", "give", "gives", "pay", "send", "lend", "transfer", "get", "take", "receive", "recieve", "collect", "borrow", "spend",
            "buy", "sell", "sells", "make", "supply", "return", "repay", "back", "wapis", "wapas", "waps", "wapsi", "vapis", "vapas", "vaapis", "waapis")
    }
    /** After a number: people, animals, time, sizes, scores and other counts, never money. */
    private val countWords = setOf("log", "logon", "logo", "loag", "bande", "banday", "bandey", "aadmi", "admi", "afrad", "insan", "insaan", "bachay",
        "bache", "bachey", "bachy", "bche", "bachon", "bachche", "bachchay", "bacche", "bachhe", "kids", "kid", "children", "child", "beti", "betiyan",
        "betian", "betiya", "bete", "betay", "bhaiyon", "behnein", "behnen", "behne", "behen", "behan", "bahen", "brothers", "brother",
        "sisters", "sister", "sons", "son", "daughters", "daughter", "dost", "doston", "dosto", "friends", "friend", "mehman", "mehmaan", "guests", "guest",
        "members", "member", "students", "student", "larke", "larkay", "larkiyan", "people", "persons", "players", "mazdoor", "mazdur", "mazdooron",
        "workers", "worker", "bakriyan", "bakri", "bakre", "bakray", "bhains", "murgi", "murgiyan", "janwar", "goats", "cows", "min", "mins", "sec", "secs",
        "second", "seconds", "ghanton", "hrs", "hr", "baar", "dafa", "dafaa", "times", "percent", "pct", "fisad", "feesad", "degree", "degrees", "km",
        "kilometer", "kilometre", "kilometers", "miles", "cm", "inch", "inches", "mm", "marla", "kanal", "acre", "manzil", "floor", "run", "runs",
        "wicket", "wickets", "goal", "goals", "marks", "number", "numbers", "nambar", "point", "points", "overs", "qadam", "steps", "step", "namaz",
        "namazein", "rakat", "rakaat", "kamre", "kamra", "kamron", "rooms", "cheezen", "cheezein", "cheezain", "cheezon", "chizen", "chizein", "items",
        "model", "class", "pages", "safhe", "chapter")
    /** After a number, things counted by the piece ("2 roti", "3 cup chai"): how many, not what they cost. */
    private val pieceWords = setOf("roti", "rotiyan", "rotian", "chapati", "naan", "anday", "ande", "anda", "eggs", "egg", "cup", "cups", "glass",
        "glasses", "plate", "plates", "kitab", "kitaben", "kitabein", "kitabain", "books", "book")
    /** Around a number that is a year: "1995 mein", "san 2015". */
    private val yearAfter = setOf("mein", "me", "main", "men", "se", "tak", "model")
    private val yearBefore = setOf("san", "sun", "year", "since", "in", "saal")
    /** Before a number, what it names: "class 5", "model 2015", "room 205", "umar 35". */
    private val labelWords = setOf("class", "model", "room", "number", "nambar", "roll", "umar", "umr", "age", "height", "weight", "wazan", "score",
        "chapter", "page", "floor", "flat", "seat", "version", "grade", "size", "year", "temperature", "temp", "level", "gate", "platform", "testing", "test",
        "mic", "channel")
    /** Words of talk around a number, never a thing bought: "1000 shukriya", "5 min ruko", "ek dum 100% theek". */
    private val talkWords = setOf("shukriya", "shukria", "thanks", "thank", "thankyou", "ruko", "ruk", "rukiye", "wait", "testing", "test", "mic",
        "check", "checking", "hello", "mubarak", "happy", "congrats", "congratulations", "dum", "bilkul", "sach", "jhoot", "sure")
    /** Words that may stand with a thing and its amount and nothing else ("500 mithai pe", "chai 50 ke liye"). */
    private val bareWords = setOf("par", "pe", "pr", "py", "mein", "me", "main", "men", "ke", "liye", "lie", "aur", "ar", "and", "or")
    /** People paid for a service, never a new account: "naai ko 300", "makan malik ko 20000 kiraya". */
    private val roleWords = setOf("malik", "landlord", "maulvi", "molvi", "moulvi", "imam", "naai", "nai", "hajjam", "hajam", "dhobi", "darzi", "tailor",
        "plumber", "electrician", "mistri", "mechanic", "driver", "chowkidar", "chokidar", "guard", "maasi", "maid", "kaamwali", "sweeper", "mali")
    /** After a short stem these make it a verb ("kha liya"), not a name. */
    private val afterStem = setOf("liya", "liye", "li", "lia", "lo", "le", "lena", "diya", "diye", "di", "dia", "gaya", "gayi", "gaye", "gya", "raha", "rahi", "rahe")
    private val numberWords = mapOf("teen" to "3", "char" to "4", "chaar" to "4", "panch" to "5", "paanch" to "5", "chhe" to "6", "saat" to "7", "aath" to "8",
        "das" to "10", "dus" to "10", "gyarah" to "11", "barah" to "12", "terah" to "13", "chaudah" to "14", "chauda" to "14", "pandrah" to "15", "pandra" to "15", "solah" to "16", "satrah" to "17", "satra" to "17",
        "atharah" to "18", "unees" to "19", "bees" to "20", "pachees" to "25", "tees" to "30", "chalees" to "40", "chalis" to "40", "pachas" to "50",
        "pachaas" to "50", "sattar" to "70", "assi" to "80")
    private val timeUnits = setOf("baje", "bje", "bajay", "am", "pm", "din", "days", "day", "ghante", "ghanta", "hours", "hour", "minute", "minutes", "mint",
        "mahine", "mahina", "month", "months", "saal", "sal", "year", "years", "hafte", "hafta", "week", "weeks", "tareekh", "date")
    private val currencyWords = setOf("rupay", "rupaye", "rupees", "rupee", "rupy", "rupe", "rupaiye", "rupaya", "rupya", "rupiya", "rs", "riyal", "riyals", "rial", "sar", "pkr", "dollar", "dollars", "dirham")
    private val saleWords = setOf("sale", "sales", "bikri", "bikree")
    private val cashWords = setOf("cash", "naqad", "naqd", "nakad")
    private val commandWords = setOf("karo", "kro", "kardo", "krdo", "kariye", "kijiye", "kijie", "karein", "karen", "daldo", "banao", "bnao")
    private val saveWords = setOf("likh", "likho", "likhdo", "likhlo", "save", "add", "darj", "note", "record")
    private val possessives = setOf("k", "ka", "ke", "ki", "kay", "ky")
    private val stop = setOf("ko", "ku", "kou", "koo", "ne", "nay", "ny", "nei", "se", "say", "sy", "sey", "sai", "sae", "ka", "ki", "ke", "kay", "ky", "kaa",
        "mein", "me", "mai", "main", "wahan", "wahaan", "vahan", "vahaan", "wahin", "mujhe", "mjhe", "maine", "mene", "mainay", "hum", "ham", "humne", "hamne", "mujh", "mujhse", "humse", "hamse", "tujh",
        "tujhse", "aapse", "apse", "apne", "apni", "apna", "mera", "meri", "mere",
        "hamara", "hamari", "hamare", "tum", "tumne", "aap", "aapne", "ap", "par", "pe", "pr", "py", "tak", "liye", "lie", "lye", "wala", "wali", "wale", "walay",
        "walon", "waly", "walo", "aur", "or", "orr", "and", "ya", "bhi", "bi", "hi", "to", "tou", "from", "for", "of", "on", "at", "the", "a", "an", "my", "our",
        "your", "i", "we", "it", "its", "this", "that", "these", "those", "ye", "yeh", "yah", "wo", "woh", "vo", "voh", "us", "is", "un", "in", "iss", "uss",
        "ab", "phir", "fir", "then", "also", "plus", "jab", "tab", "sath", "saath", "sirf", "only", "just", "bas", "hai", "hain", "he", "hy", "ha", "hn", "tha",
        "thi", "thay", "thy", "thee", "hua", "hui", "hue", "huwa", "huwi", "gaya", "gayi", "gaye", "gya", "gyi", "gye", "gai", "raha", "rahi", "rahe", "kar",
        "kr", "karke", "krke", "karo", "kro", "do", "lo", "hoga", "hogi", "ho", "was", "were", "are", "am", "be", "been", "has", "have", "had", "with", "by",
        "ek", "aik", "one", "koi", "kuch", "sab", "sabko", "sare", "sari", "saray", "sara", "bohat", "bahut", "zyada", "thora", "thoda", "please", "plz",
        "pls", "yar", "yaar", "ok", "okay", "acha", "theek", "haan", "han", "taraf", "likh", "likho", "likhdo", "likhlo", "save", "add", "darj", "note", "record",
        "entry", "entries", "per", "fi", "har", "rate", "hisab", "hisaab", "hesab", "hsab", "each", "naya", "nayi", "naye", "new", "nya", "nye", "dain", "dein", "den",
        "jee", "g", "sir", "madam", "karaye", "karwaye", "karwaya", "karaya", "karwai", "karwayi", "kraye", "raat", "subah", "shaam",
        "sham", "dopahar", "morning", "evening", "night", "tonight", "assalam", "salam", "aoa", "alaikum", "walaikum", "hello", "hey", "mahine", "pichle", "pichhle", "agle", "last", "next", "month",
        "dono", "teeno", "both", "everyone", "sabhi", "upar", "andar", "baad", "pehle", "pehlay", "ago", "before", "day", "din", "date", "tareekh", "week", "hafta", "mahina")
    /** Things the app's rules do not know, by their usual account. */
    private val extra: Map<String, Pair<Cat, String>> = buildMap {
        listOf("generator", "fridge", "refrigerator", "freezer", "inverter", "ups", "solar", "motorcycle", "motorbike", "furniture", "sofa", "almari", "cupboard",
            "tv", "television", "computer", "machine", "plot", "zameen").forEach { put(it, Cat.ASSETS to it.replaceFirstChar { c -> c.uppercase() }) }
        listOf("rickshaw", "riksha", "rikshaw", "rksha", "qingqi", "chingchi", "fare").forEach { put(it, Cat.TRANSPORT to "Rickshaw") }
        listOf("plumber", "electrician", "mistri", "carpenter", "painter", "mazdoori").forEach { put(it, Cat.OTHER to "Repairs") }
        put("paint", Cat.OTHER to "Paint")
        listOf("darzi", "tailor", "silai", "suit", "suits", "jora", "joray", "dress", "dupatta", "shalwar", "kameez").forEach { put(it, Cat.SHOPPING to "Clothes") }
        listOf("samosa", "samosay", "pakora", "pakoray", "sandwich", "halwa", "jalebi", "lassi", "nimko", "paratha").forEach { put(it, Cat.KHANA to "Snacks") }
        listOf("easyload", "load").forEach { put(it, Cat.MOBILE to "Mobile recharge") }
        listOf("naai", "nai", "hajjam", "hajam").forEach { put(it, Cat.PERSONAL to "Haircut") }
        listOf("chini", "cheeni", "sugar", "shakar").forEach { put(it, Cat.KHANA to "Groceries") }
    }
    /** Everyday things, so a short form typed without vowels ("ptrl") is read. */
    private val shortThings = listOf("petrol", "diesel", "chai", "khana", "nashta", "bijli", "kiraya", "dawai", "doodh", "sabzi", "grocery", "recharge",
        "mobile", "internet", "taxi", "rickshaw", "school", "fees", "gas", "pani", "roti", "gosht", "chicken", "fruit", "kapre", "joote", "bill", "salary",
        "tankhwah", "commission", "medicine", "doctor", "lunch", "dinner", "breakfast", "rent", "electricity", "water", "parking", "biryani", "burger", "pizza")
}
