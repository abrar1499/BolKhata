package com.bolkhata.app

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Questions: totals, balances, what is owed, the report, lists, breakdowns, PDFs, who is in an account. The message is
 * read by rule into the AI's picking fields (types, categories, persons, words, from, to) and answered with the same
 * tools, so every figure comes from the records. A short follow-up ("detail", "aur food?", "kal ka?") goes on from the
 * last look-up.
 */
object LocalAsk : LocalAgent.Reader {
    override fun read(s: LocalAgent.Said): LocalAgent.Reply? {
        // "khan wala" after "Which Salim do you mean…?": the question asked again with that name, or not a question at all.
        LocalAgent.picked(s)?.let { return read(s.again(it)) }
        val m = Msg(s)
        // "kya madad kar sakte ho": a question about the app, not a look-up in the books.
        if (s.words.any { it == "madad" || it == "help" }) return null
        // "dobara batao" right after a save: what was just saved, again.
        if (s.justSaved.isNotEmpty() && s.words.any { it in again } && m.has("batao", "dikhao")) return savedAgain(s)
        val who = people(m)
        val prev = s.previous.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
        val p = m.pick(who)
        // A saved name alone ("hamid", "nargis?") opens that person's account.
        val bare = who.names.isNotEmpty() && m.words.indices.all { it in who.at || m.filler(it) || m.canon[it] in setOf("khata", "hisab") }
        // Talk, also when it asks something ("hamid kab aayega", "khana kha liya?"): no look-up; a plain line for a question (the AI
        // answers it when there is one).
        if (!bare && !(m.lookUp(who, p, prev != null) && m.asking(who, p, prev != null)))
            return if (m.question(who, p, prev != null)) LocalAgent.Reply(TALK) else null
        who.unsure?.let { (word, choices) -> return LocalAgent.Reply("Which ${cap(word)} do you mean: ${or(choices)}?") }
        // "hamid ke ilawa kis se lena hai" (or "hamid ke ilawa" after who owes): everyone else who owes. "hamid ke ilawa sab ka
        // hisab", "iske ilawa": no thing to leave out of a look-up here; never the person alone.
        if (m.except && !p.what) {
            val owing = Regex("""^To (get|give)\b""").find(s.lastShown.trimStart())?.groupValues?.get(1)
            return if (who.names.isNotEmpty() && (m.aboutOwing() || owing != null)) owed(s, m, who.names, if (owing == "give") -1 else if (owing == "get") 1 else 0)
                else LocalAgent.Reply(TALK)
        }
        // A follow-up that names no kind, thing or person stays on the answer before: the report ("is mahine ka?", "detail"
        // after the profit or net worth card), a person's balance ("aur nargis se?"), a person's loans ("sirf udhaar").
        val same = prev != null && m.followUp(p, Pick.of(prev)) && !p.what
        val afterReport = same && p.types.isEmpty() && who.names.isEmpty() && s.lastShown.trimStart().let { it.startsWith("Profit and loss") || it.startsWith("Net worth:") }
        val afterBalance = same && m.marker && p.types.isEmpty() && balanceSaid.containsMatchIn(s.lastShown)
        val onPerson = same && m.marker && who.names.isEmpty() && !m.has("owe", "lene", "dene", "balance") && prev!!.optJSONArray("persons")?.length() == 1
        return when {
            // "pdf mat banao", "pdf kaise banate hain": no PDF, only a word on it.
            m.has("pdf") && s.words.any { it in notMade } -> LocalAgent.Reply(if (s.words.any { it in setOf("mat", "dont", "chahiye", "chaiye", "want") })
                "Okay, no PDF." else "To make a PDF, say \"PDF bana do\", or tap ⋮ › Export PDF at the top.")
            m.has("pdf") -> pdf(s, m, p, prev)
            m.has("rate") -> rate(s, m, p)
            m.aboutAccounts(who) -> accounts(s, m, who.names)
            m.has("profit", "loss", "worth") || (m.has("report") && who.names.isEmpty()) -> report(s, m)
            afterReport -> report(s, m, Pick.of(prev!!))
            who.names.isNotEmpty() && (m.aboutBalance(p, prev != null) || afterBalance) -> balance(s, m, p, bare)
            who.names.isEmpty() && m.aboutOwing() && !onPerson -> owed(s, m)
            who.names.isEmpty() && m.aboutCash(p) -> cash(s, p)
            else -> look(s, m, p, prev)
        }
    }

    // ---------------------------------------------------------------- the answers

    /** Totals, lists, breakdowns: [AiAgent] totals for the figures, then show for the card. */
    private fun look(s: LocalAgent.Said, m: Msg, fresh: Pick, prev: JSONObject?): LocalAgent.Reply? {
        val before = prev?.let { Pick.of(it) }
        val follow = before != null && m.followUp(fresh, before)
        if (m.except && fresh.what) return without(s, fresh, if (follow) before else null)
        val p = if (follow) before!!.with(fresh) else fresh
        if (!p.what && p.persons.isEmpty() && fresh.unknown.isNotEmpty()) return LocalAgent.Reply("Nothing found for ${fresh.unknown.joinToString(" ") { cap(it) }}.")
        // "kitna tha pichli baar?" names nothing to rank: talk (the AI answers it when there is one).
        if (p.rank != null) return if (m.ranks(p)) ranked(s, p) else LocalAgent.Reply(TALK)
        if (m.average && !m.monthly) return average(s, m, p)
        var view = m.view(p)
        // Nothing to look up ("kitna?" out of the blue): the chat's older rules answer.
        if (!follow && !p.any && view == "total" && !m.has("hisab", "batao", "dikhao", "total")) return null
        // "kahan kahan laga", "mahana", "sab se bara": spending, unless the whole account ("hisab") is asked.
        if (!follow && !m.has("hisab") && view in setOf("breakdown", "by_month", "highest", "by_item") && p.types.isEmpty() && !p.what && p.persons.isEmpty()) p.types = listOf("expense")
        if (view == "breakdown" && p.persons.isNotEmpty() && p.types.isEmpty() && !p.what) view = "list"
        val t = s.use("totals", p.json().put("group_by", "type"))
        val n = t.optInt("count")
        if (n == 0) return LocalAgent.Reply(nothing(p, s.now))
        if (view == "total" && t.has("qty_total")) goods(s, p, t)?.let { return it }
        if (view == "total" && p.persons.isNotEmpty()) return LocalAgent.Reply(sentence(p, t, s))
        s.use("show", p.json().put("view", view))
        val said = when (view) {
            "list", "count" -> "$n " + (if (n == 1) "entry" else "entries") + limit(p) + about(p) + period(p, s.now) + "."
            "highest" -> "Your biggest expenses" + period(p, s.now) + "."
            "by_month" -> "Month by month: " + low(sentence(p, t, s))
            "by_person" -> "By person: " + low(sentence(p, t, s))
            "by_item" -> "By item: " + low(sentence(p, t, s))
            else -> sentence(p, t, s)
        }
        return LocalAgent.Reply(said)
    }

    /** "sabse pehli entry", "aakhri kharcha", "smallest expense", "top 3 expenses": the first, last, smallest or biggest entries themselves. */
    private fun ranked(s: LocalAgent.Said, p: Pick): LocalAgent.Reply {
        if (p.rank in setOf("lowest", "highest") && p.types.isEmpty() && !p.what && p.persons.isEmpty()) p.types = listOf("expense")
        val f = AiAgent.filterOf(p.json(), s.now)
        val found = Query.select(s.host.entries(), f)
        if (found.isEmpty()) return LocalAgent.Reply(nothing(p, s.now))
        val order = when (p.rank) {
            "first" -> compareBy<Entry> { it.date }.thenBy { it.createdAt }
            "lowest" -> compareBy<Entry> { it.amount }.thenByDescending { it.date }
            "highest" -> compareByDescending<Entry> { it.amount }.thenByDescending { it.date }
            else -> compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt }
        }
        val shown = found.sortedWith(order).take(p.top.coerceAtLeast(1))
        s.notes.card = Query.answer(shown, "list", f, s.host.currency)
        s.notes.listIds = shown.map { it.id }
        s.notes.filter = p.json().toString()
        val word = when (p.rank) { "first" -> "first"; "lowest" -> "smallest"; "highest" -> "biggest"; else -> "last" }
        val (one, many) = when (p.types) { listOf("expense") -> "expense" to "expenses"; listOf("sale") -> "sale" to "sales"; listOf("income") -> "income" to "income entries"; else -> "entry" to "entries" }
        val e = shown.singleOrNull() ?: return LocalAgent.Reply("Your ${shown.size} $word $many" + about(p) + period(p, s.now) + ".")
        return LocalAgent.Reply(cap(word) + " $one" + about(p) + period(p, s.now) + ": " + e.item.ifBlank { e.category.label } +
            (if (e.person.isNotBlank() && p.persons.isEmpty()) " · " + e.person.trim() else "") + ", " + money(e.amount, s.host.currency) + " on " + SimpleDateFormat("d MMM", Locale.US).format(e.date) + ".")
    }

    /** "average kharcha", "roz ka average", "per entry average": the total over the entries, over the days (said, else since the first of them), or both. */
    private fun average(s: LocalAgent.Said, m: Msg, p: Pick): LocalAgent.Reply {
        if (p.types.isEmpty() && !p.what && p.persons.isEmpty()) p.types = listOf("expense")
        val found = Query.select(s.host.entries(), AiAgent.filterOf(p.json(), s.now))
        if (found.isEmpty()) return LocalAgent.Reply(nothing(p, s.now))
        s.use("show", p.json().put("view", "total"))
        val cur = s.host.currency
        val total = found.sumOf { it.amount }
        val first = p.from?.let(::parse) ?: cal(found.minOf { it.date })
        val end = cal(minOf(p.to?.let(::parse)?.timeInMillis ?: s.now, s.now))
        val days = (Math.round((end.timeInMillis - first.timeInMillis) / 86_400_000.0) + 1).coerceAtLeast(1)
        fun each(n: Long) = money(Math.round(total / n * 100) / 100.0, cur)
        val avg = when {
            m.perDay -> each(days) + " a day"
            m.perEntry -> each(found.size.toLong()) + " an entry"
            else -> each(found.size.toLong()) + " an entry, " + each(days) + " a day"
        }
        return LocalAgent.Reply("Average $avg" + about(p) + period(p, s.now) + " (${money(total, cur)}, ${found.size} " + (if (found.size == 1) "entry" else "entries") +
            ", $days " + (if (days == 1L) "day" else "days") + ").")
    }

    /**
     * "transport ke ilawa kitna", "es me bills nikal ke batao": the look-up ([before] when it goes on from it) without the
     * categories or things [fresh] names; the tools pick only what is in, so the records are picked here the same way.
     */
    private fun without(s: LocalAgent.Said, fresh: Pick, before: Pick?): LocalAgent.Reply {
        val rest = Pick(fresh.types, persons = fresh.persons, from = fresh.from, to = fresh.to, last = fresh.last, min = fresh.min, max = fresh.max, span = fresh.span)
        val p = before?.with(rest) ?: rest
        // Categories are of expenses: "bills chhor ke" after the report is the expenses without bills.
        if (p.types.isEmpty() && fresh.cats.isNotEmpty()) p.types = listOf("expense")
        val f = AiAgent.filterOf(p.json(), s.now)
        val out = Query.Filter(f.from, f.to, f.types, f.persons, f.cats, f.items, f.min, f.max, f.last, notItems = fresh.words, createdFrom = f.createdFrom,
            notCats = fresh.cats.mapNotNull { n -> Cat.entries.firstOrNull { it.label.equals(n, true) } }.toSet())
        val left = Query.select(s.host.entries(), out)
        if (left.isEmpty()) return LocalAgent.Reply(nothing(p, s.now))
        s.notes.card = Query.answer(left, "sum", out, s.host.currency)
        // "detail" next goes on from what is left: the other categories.
        if (fresh.words.isEmpty() && p.words.isEmpty()) p.cats = left.map { it.category.label }.distinct()
        s.notes.filter = p.json().toString()
        val head = if (left.all { it.type == Type.KHARCHA }) "Spent " else "Total "
        return LocalAgent.Reply(head + money(left.sumOf { it.amount }, s.host.currency) + " without " + (fresh.cats + fresh.words.map(::cap)).joinToString(", ") + period(p, s.now) + ".")
    }

    /** The entries the last message saved, in words: "Petrol 60 PKR." */
    private fun savedAgain(s: LocalAgent.Said): LocalAgent.Reply = LocalAgent.Reply(s.host.entries().filter { it.id in s.justSaved }
        .joinToString(", ") { e -> listOf(e.person, e.item).filter { it.isNotBlank() }.joinToString(" · ") + " " + money(e.amount, s.host.currency) } + ".")

    /** Counted work or goods ("kitni bharai ki"): how many and what they came to, item by item. */
    private fun goods(s: LocalAgent.Said, p: Pick, t: JSONObject): LocalAgent.Reply? {
        val g = s.use("totals", p.json().put("group_by", "item")).optJSONArray("groups") ?: return null
        val rows = (0 until g.length()).map { g.getJSONObject(it) }
        if (rows.isEmpty() || rows.any { !it.has("qty_total") }) return null
        val kinds = groups(t).map { it.first }
        val who = p.persons.joinToString(" and ")
        val head = when {
            kinds == listOf("work") && who.isNotBlank() -> "$who's work: "
            kinds == listOf("sale") && who.isNotBlank() -> "Sold to $who: "
            kinds == listOf("work") -> "Work: "
            kinds == listOf("sale") -> "Sold: "
            who.isNotBlank() -> "$who: "
            else -> ""
        }
        val things = rows.joinToString(", ") { num(it.optDouble("qty_total")) + " " + it.optString("name") }
        return LocalAgent.Reply(head + things + ", " + money(t.optDouble("total"), s.host.currency) + period(p, s.now) + ".")
    }

    /** "Hamid Akram owes you 30,000 PKR." With "hisab" or "khata" also the card of their entries, the balance on top. */
    private fun balance(s: LocalAgent.Said, m: Msg, p: Pick, bare: Boolean): LocalAgent.Reply {
        val cur = s.host.currency
        val rows = list(s.use("balances", JSONObject()).optJSONArray("people"))
        val said = mutableListOf<String>()
        val top = mutableListOf<String>()
        for (name in p.persons) {
            val row = rows.firstOrNull { it.optString("name").trim().equals(name.trim(), true) }
            val amount = money(row?.optDouble("amount") ?: 0.0, cur)
            when {
                row == null -> said += if (s.use("totals", JSONObject().put("persons", JSONArray(listOf(name)))).optInt("count") == 0) "No entries for $name yet" else "$name's account is settled"
                row.optString("means") == "owes the owner" -> { said += "$name owes you $amount"; top += "$name will pay you $amount" }
                else -> { said += "You owe $name $amount"; top += "You will pay $name $amount" }
            }
        }
        val pick = Pick(persons = p.persons, from = p.from, to = p.to).json()
        if (bare || m.has("hisab", "khata", "kholo", "dikhao", "list", "entries", "detail")) {
            s.use("show", pick.put("view", "list"))
            if (s.notes.card.isNotBlank() && top.isNotEmpty()) s.notes.card = top.joinToString("\n") + "\n" + s.notes.card
        } else s.use("totals", pick) // so "detail" next goes on from these people
        return LocalAgent.Reply(said.joinToString(". ") + ".")
    }

    /**
     * Who owes the owner, whom the owner owes, or both: a card of people with what is owed. [leave]: people left out ("hamid ke
     * ilawa"); [usual]: the side when the message says none (that of the card before).
     */
    private fun owed(s: LocalAgent.Said, m: Msg, leave: List<String> = emptyList(), usual: Int = 0): LocalAgent.Reply {
        val cur = s.host.currency
        val side = when {
            // "kis se lene hain" / "kis ne dene hain": they owe the owner; "kisko dene hain": the owner owes.
            m.has("lene") -> if (m.byOthers) -1 else 1
            m.has("dene") -> if (m.byOthers) 1 else -1
            m.has("owe") -> if (m.iOwe) -1 else 1
            else -> usual
        }
        var rows = list(s.use("balances", JSONObject()).optJSONArray("people"))
        val book = m.book()
        if (book != null) {
            val members = list(s.use("accounts", JSONObject()).optJSONArray("party")).firstOrNull { it.optString("name").equals(book, true) }
                ?.optJSONArray("people")?.let { a -> (0 until a.length()).map { a.optString(it).trim().lowercase() } }.orEmpty()
            rows = rows.filter { it.optString("name").trim().lowercase() in members }
        }
        rows = rows.filter { r -> leave.none { it.equals(r.optString("name").trim(), true) } }
        val get = rows.filter { it.optString("means") == "owes the owner" }
        val pay = rows - get.toSet()
        val inBook = book?.let { " in $it" }.orEmpty() + if (leave.isEmpty()) "" else " besides " + leave.joinToString(", ")
        val shown = when (side) { 1 -> get; -1 -> pay; else -> get + pay }
        if (shown.isEmpty()) return LocalAgent.Reply(when (side) { 1 -> "Nobody$inBook owes you anything."; -1 -> "You owe nobody$inBook."; else -> "Every account$inBook is settled." })
        val all = s.host.entries()
        val setup = s.host.setup()
        fun sum(l: List<JSONObject>) = money(l.sumOf { it.optDouble("amount") }, cur)
        val lines = shown.take(30).joinToString("\n") { r ->
            val name = r.optString("name")
            val sub = if (side == 0) (if (r in get) "To get" else "To give") else Sides.bookOf(name, all, setup)
            "$name · $sub · " + money(r.optDouble("amount"), cur)
        }
        val more = if (shown.size > 30) "\n+${shown.size - 30} more" else ""
        val total = when (side) { 1 -> "To get " + sum(get); -1 -> "To give " + sum(pay); else -> listOfNotNull(get.takeIf { it.isNotEmpty() }?.let { "To get " + sum(it) }, pay.takeIf { it.isNotEmpty() }?.let { "To give " + sum(it) }).joinToString(" · ") }
        s.notes.card = (when (side) { 1 -> "To get"; -1 -> "To give"; else -> "Balances" }) + inBook + ":\n" + lines + more + "\nTotal: " + total
        // "detail do" next: these people's entries.
        s.notes.filter = Pick(persons = shown.map { it.optString("name") }).json().toString()
        fun people(n: Int) = if (n == 1) "1 person" else "$n people"
        return LocalAgent.Reply(when (side) {
            1 -> people(get.size) + inBook + (if (get.size == 1) " owes" else " owe") + " you " + sum(get) + "."
            -1 -> "You owe " + people(pay.size) + inBook + " " + sum(pay) + "."
            else -> listOfNotNull(get.takeIf { it.isNotEmpty() }?.let { "People$inBook owe you " + sum(it) }, pay.takeIf { it.isNotEmpty() }?.let { "you owe " + sum(it) }).joinToString("; ").let(::cap) + "."
        })
    }

    /** Who sits in an account, the accounts there are, or which account a person is in. */
    private fun accounts(s: LocalAgent.Said, m: Msg, persons: List<String>): LocalAgent.Reply {
        val r = s.use("accounts", JSONObject())
        val party = list(r.optJSONArray("party")).map { b -> b.optString("name") to strings(b.optJSONArray("people")) }
        if (persons.isNotEmpty()) return LocalAgent.Reply(persons.joinToString(". ") { n ->
            party.firstOrNull { (_, ppl) -> ppl.any { it.trim().equals(n.trim(), true) } }?.let { "$n is in ${it.first}" } ?: "$n is in no account yet"
        } + ".")
        val book = m.book(party.map { it.first })
        if (book != null) {
            val ppl = party.firstOrNull { it.first.equals(book, true) }?.second.orEmpty()
            return LocalAgent.Reply(if (ppl.isEmpty()) "No one is in $book yet." else "$book (${ppl.size}): ${ppl.joinToString(", ")}.")
        }
        val expense = strings(r.optJSONArray("expense"))
        val income = strings(r.optJSONArray("income"))
        return LocalAgent.Reply(when {
            m.has("kharcha") -> if (expense.isEmpty()) "No expense accounts yet." else "Expense accounts: ${expense.joinToString(", ")}."
            m.has("income") -> if (income.isEmpty()) "No income accounts yet." else "Income accounts: ${income.joinToString(", ")}."
            party.isEmpty() -> "No people accounts yet."
            else -> party.joinToString(". ") { (b, ppl) -> "$b: " + ppl.joinToString(", ").ifBlank { "no one" } } + "."
        })
    }

    /** Profit or loss for the period, and net worth today: the report tool, shown as a card. [before]: the report this one goes on from (its days stay). */
    private fun report(s: LocalAgent.Said, m: Msg, before: Pick? = null): LocalAgent.Reply {
        val cur = s.host.currency
        val days = if (before == null || m.from != null || m.all) Pick(from = m.from, to = m.to) else before
        val input = JSONObject().apply { days.from?.let { put("from", it) }; days.to?.let { put("to", it) } }
        val r = s.use("report", input)
        val per = r.optJSONObject("period") ?: return LocalAgent.Reply("The report could not be made.")
        val now = r.optJSONObject("today") ?: JSONObject()
        fun v(o: JSONObject, k: String) = money(o.optDouble(k, 0.0), cur)
        val profit = per.has("profit")
        val pl = (if (profit) "Profit " else "Loss ") + v(per, if (profit) "profit" else "loss")
        val within = period(days, s.now)
        val plLine = "Profit and loss, " + within.trim().ifBlank { "all time" } + ": $pl · Sales ${v(per, "sales")} · Other income ${v(per, "other_income")} · " +
            "Business costs ${v(per, "business_costs")} · Expenses ${v(per, "expenses")}"
        val worth = "Net worth ${v(now, "net_worth")} · Cash in hand ${v(now, "cash_in_hand")} · To get ${v(now, "to_get")} · Stock ${v(now, "stock_at_cost")} · " +
            "Assets ${v(now, "assets")} · To pay ${v(now, "to_pay")}"
        val onlyWorth = m.has("worth") && !m.has("profit", "loss", "report")
        s.notes.card = when {
            onlyWorth -> "Net worth: $worth"
            m.has("report", "detail") -> "$plLine\nToday: $worth"
            else -> plLine
        }
        s.notes.filter = input.toString()
        // "detail" after the net worth card: the whole report, still said as net worth.
        val worthDetail = before != null && m.has("detail") && s.lastShown.trimStart().startsWith("Net worth:")
        return LocalAgent.Reply(if (onlyWorth || worthDetail) "Net worth ${v(now, "net_worth")}." else "$pl$within.")
    }

    /** "Hamid ka rate kya hai", "kachi eent ka rate": the last rate saved for each work or thing, as the AI is told it. */
    private fun rate(s: LocalAgent.Said, m: Msg, p: Pick): LocalAgent.Reply {
        // "dollar ka rate", "gold rate": a thing nothing is saved for has no rate here (the AI may know the market's).
        val other = p.unknown + p.talk.filter { t -> m.canon.getOrNull(m.words.indexOf(t) + 1) == "rate" }
        if (p.words.isEmpty() && p.persons.isEmpty() && other.isNotEmpty()) return LocalAgent.Reply("No rate is saved for ${other.joinToString(" ") { cap(it) }}.")
        val found = s.host.entries().filter { e ->
            e.rate > 0 && (p.persons.isEmpty() || p.persons.any { it.equals(e.person.trim(), true) }) &&
                (p.words.isEmpty() || p.words.any { e.item.replace(" ", "").contains(it.replace(" ", ""), true) })
        }.sortedByDescending { it.date }.distinctBy { it.item.trim().lowercase() + "|" + it.type }
        val whose = p.persons.joinToString(" and ").ifBlank { p.words.joinToString(", ") { cap(it) } }
        if (found.isEmpty()) return LocalAgent.Reply("No rate is saved" + (if (whose.isBlank()) "" else " for $whose") + " yet.")
        val mine = p.persons.isNotEmpty()
        return LocalAgent.Reply((if (mine) "$whose's rate: " else "") + found.take(5).joinToString("; ") { e ->
            e.item + (if (mine) " " else ": ") + money(e.rate, s.host.currency) + (if (e.unit == "1000") " per 1000" else " each") +
                (if (!mine && e.person.isNotBlank()) " (${e.person.trim()})" else "")
        } + ".")
    }

    /**
     * "Cash kitna hai", "kitna bacha": money in hand, from the balances tool. With days ("is mahine kitna bacha"): what came in
     * (sales, income) less what went out (business costs, expenses) in them, as the report counts it.
     */
    private fun cash(s: LocalAgent.Said, p: Pick): LocalAgent.Reply {
        val cur = s.host.currency
        if (p.from == null || s.words.none { it.startsWith("bach") || it == "left" })
            return LocalAgent.Reply("Cash in hand: " + money(s.use("balances", JSONObject()).optDouble("cash_in_hand", 0.0), cur) + ".")
        val days = Pick(from = p.from, to = p.to)
        val per = s.use("report", days.json()).optJSONObject("period") ?: return LocalAgent.Reply("The report could not be made.")
        val came = per.optDouble("sales", 0.0) + per.optDouble("other_income", 0.0)
        val went = per.optDouble("business_costs", 0.0) + per.optDouble("expenses", 0.0)
        if (came == 0.0 && went == 0.0) return LocalAgent.Reply(nothing(days, s.now))
        val left = if (came >= went) "Saved " + money(came - went, cur) else "Spent " + money(went - came, cur) + " more than came in"
        return LocalAgent.Reply(left + period(days, s.now) + " (came in ${money(came, cur)}, went out ${money(went, cur)}).")
    }

    /** A PDF of what was asked (or of the last look-up) to share. */
    /** Words that say no PDF is wanted now: "mat", "nahi chahiye", a how-to or what-is question, "khul nahi raha". */
    private val notMade = setOf("mat", "nahi", "nahin", "nhi", "nai", "no", "not", "dont", "kya", "kia", "kaise", "kese", "kesay", "how", "what",
        "kyun", "kyon", "why", "hota", "hoti", "sakte", "sakta", "sakti")

    private fun pdf(s: LocalAgent.Said, m: Msg, fresh: Pick, prev: JSONObject?): LocalAgent.Reply {
        val p = if (!fresh.any && prev != null) Pick.of(prev).with(fresh) else fresh
        val title = when {
            p.persons.isNotEmpty() -> p.persons.joinToString(", ")
            p.what -> (p.cats + p.words.map(::cap)).joinToString(", ")
            p.types.size == 1 -> titles[p.types[0]] ?: "Entries"
            else -> "Entries"
        }
        val input = p.json().put("title", title)
        when {
            m.monthly -> input.put("group_by", "month")
            m.byPerson -> input.put("group_by", "person")
            m.has("category", "kahan") -> input.put("group_by", "category")
        }
        val r = s.use("make_pdf", input)
        if (r.has("error")) return LocalAgent.Reply("No entries match, so no PDF was made.")
        return LocalAgent.Reply("The PDF of $title is ready (${r.optInt("entries")} " + (if (r.optInt("entries") == 1) "entry" else "entries") + ").")
    }

    // ---------------------------------------------------------------- sentences

    private val titles = mapOf("expense" to "Expenses", "income" to "Income", "lent" to "Money given", "received_back" to "Money received",
        "borrowed" to "Borrowed", "paid_back" to "Paid back", "sale" to "Sales", "work" to "Work")

    /** "Spent 365 PKR this month.", "You gave Hamid Akram 50,000 PKR." from the totals grouped by type. */
    private fun sentence(p: Pick, t: JSONObject, s: LocalAgent.Said): String {
        val cur = s.host.currency
        val who = p.persons.joinToString(" and ")
        val gs = groups(t)
        val parts = gs.map { (kind, total) ->
            val v = money(total, cur)
            when (kind) {
                "lent" -> if (who.isBlank()) "given $v" else "you gave $who $v"
                "received_back" -> if (who.isBlank()) "received $v" else "$who paid you $v"
                "borrowed" -> if (who.isBlank()) "borrowed $v" else "you borrowed $v from $who"
                "paid_back" -> if (who.isBlank()) "paid back $v" else "you paid back $v to $who"
                "sale" -> if (who.isBlank()) "sales $v" else "sales to $who $v"
                "work" -> if (who.isBlank()) "work $v" else "$who's work $v"
                "expense" -> "spent $v"
                "income" -> "income $v"
                else -> "$kind $v"
            }
        }
        val on = if (!p.what) "" else if (gs.all { it.first == "expense" }) " on " + whatText(p) else " (" + whatText(p) + ")"
        return cap(parts.joinToString(", ")) + on + period(p, s.now) + "."
    }

    /**
     * "No expenses this year.", "No entries for Petrol this month.", "No entries today.": a question the app understood
     * with nothing saved for it is answered here, never passed to the AI (only "Nothing found" for unknown words is).
     */
    private fun nothing(p: Pick, now: Long): String {
        val subject = (p.persons + p.cats + p.words.map(::cap) + p.types.mapNotNull { nouns[it] }).joinToString(", ")
        val kindOnly = p.persons.isEmpty() && p.cats.isEmpty() && p.words.isEmpty()
        return when {
            subject.isBlank() -> "No entries" + limit(p) + period(p, now) + "."
            kindOnly -> "No $subject" + limit(p) + period(p, now) + "."
            else -> "No entries" + limit(p) + " for $subject" + period(p, now) + "."
        }
    }

    /** The amounts a look-up is narrowed to ("500 se zyada": " of 500 or more"), "" when none. */
    private fun limit(p: Pick): String {
        val a = p.min
        val b = p.max
        return when {
            a != null && a == b -> " of " + num(a)
            a != null && b != null -> " of " + num(a) + " to " + num(b)
            a != null -> " of " + num(a) + " or more"
            b != null -> " of " + num(b) + " or less"
            else -> ""
        }
    }

    private val nouns = mapOf("expense" to "expenses", "income" to "income", "lent" to "money given", "received_back" to "money received",
        "borrowed" to "borrowing", "paid_back" to "paying back", "sale" to "sales", "work" to "work")

    private fun whatText(p: Pick) = p.words.ifEmpty { p.cats }.joinToString(", ")

    /** " for petrol" in a count or list sentence. */
    private fun about(p: Pick) = if (p.what || p.persons.isNotEmpty()) " for " + (p.persons + p.cats + p.words).joinToString(", ") else ""

    /** The days picked, as said in a sentence: " today", " this month", " in Oct 2026", "" for all time. */
    private fun period(p: Pick, now: Long): String {
        val from = p.from
        val to = p.to
        if (from == null && to == null) return ""
        val today = cal(now)
        fun d(off: Int) = day((today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, off) })
        val firstOfMonth = day((today.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) })
        val lastMonth = (today.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, -1) }
        val monday = (today.clone() as Calendar).apply { firstDayOfWeek = Calendar.MONDAY; set(Calendar.DAY_OF_WEEK, Calendar.MONDAY) }
        val pretty = SimpleDateFormat("d MMM", Locale.US)
        fun show(x: String) = parse(x)?.let { pretty.format(it.time) } ?: x
        val a = from?.let(::parse)
        val b = to?.let(::parse)
        fun wholeMonth() = a != null && b != null && a.get(Calendar.DAY_OF_MONTH) == 1 && a.get(Calendar.MONTH) == b.get(Calendar.MONTH) &&
            a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && b.get(Calendar.DAY_OF_MONTH) == b.getActualMaximum(Calendar.DAY_OF_MONTH)
        fun wholeYear() = a != null && b != null && a.get(Calendar.DAY_OF_YEAR) == 1 && a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            b.get(Calendar.MONTH) == Calendar.DECEMBER && b.get(Calendar.DAY_OF_MONTH) == 31
        return when {
            from == to -> when (from) { d(0) -> " today"; d(-1) -> " yesterday"; else -> " on " + show(from!!) }
            from == firstOfMonth && to == d(0) -> " this month"
            from == day(lastMonth) && wholeMonth() -> " last month"
            wholeMonth() -> " in " + SimpleDateFormat("MMM yyyy", Locale.US).format(a!!.time)
            from == day(monday) && to == d(0) -> " this week"
            from == day((monday.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -7) }) && to == day((monday.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }) -> " last week"
            a != null && a.get(Calendar.DAY_OF_YEAR) == 1 && a.get(Calendar.YEAR) == today.get(Calendar.YEAR) && to == d(0) -> " this year"
            wholeYear() -> " in " + a!!.get(Calendar.YEAR)
            from == null -> " up to " + show(to!!)
            to == null || to == d(0) -> " since " + show(from)
            else -> " from " + show(from) + " to " + show(to)
        }
    }

    // ---------------------------------------------------------------- what was picked

    /** The AI's picking fields, as one look-up asks them. */
    private class Pick(
        var types: List<String> = emptyList(), var cats: List<String> = emptyList(), var persons: List<String> = emptyList(),
        var words: List<String> = emptyList(), var from: String? = null, var to: String? = null, var last: Int = 0,
        var min: Double? = null, var max: Double? = null, var minutes: Double? = null,
        /** Days were said (or "ab tak": all of them). */
        var span: Boolean = false,
        /** Words that name something nothing is saved for ("generator pe kitna laga"). */
        var unknown: List<String> = emptyList(),
        /** Words that name nothing to look up ("garmi", "piyoge"): talk. */
        var talk: List<String> = emptyList(),
        /** The categories are only guessed from a word ("aata": flour), no account or saved thing is named. */
        var guess: Boolean = false,
        /** The entries themselves, ranked: "first", "latest", "lowest" or "highest" ([top] of them, one when 0). */
        var rank: String? = null, var top: Int = 0
    ) {
        val what get() = cats.isNotEmpty() || words.isNotEmpty()
        val any get() = types.isNotEmpty() || what || persons.isNotEmpty() || span || last > 0 || min != null || max != null || minutes != null

        fun json(): JSONObject = JSONObject().apply {
            if (types.isNotEmpty()) put("types", JSONArray(types))
            if (cats.isNotEmpty()) put("categories", JSONArray(cats))
            if (persons.isNotEmpty()) put("persons", JSONArray(persons))
            if (words.isNotEmpty()) put("words", JSONArray(words))
            from?.let { put("from", it) }
            to?.let { put("to", it) }
            if (last > 0) put("last", last)
            min?.let { put("min_amount", it) }
            max?.let { put("max_amount", it) }
            minutes?.let { put("added_in_last_minutes", it) }
        }

        /** This look-up changed by what a follow-up says; the rest stays. */
        fun with(n: Pick): Pick {
            val r = Pick(types, cats, persons, words, from, to, last, min, max, minutes, span, n.unknown)
            if (n.span) { r.from = n.from; r.to = n.to; r.span = true }
            if (n.types.isNotEmpty()) {
                if (n.types != types && !n.what) { r.cats = emptyList(); r.words = emptyList() }
                r.types = n.types
            }
            if (n.what) {
                r.cats = n.cats; r.words = n.words
                if (n.types.isEmpty() && types != listOf("expense")) r.types = emptyList()
            }
            if (n.persons.isNotEmpty()) r.persons = n.persons
            if (n.last > 0) r.last = n.last
            if (n.min != null) r.min = n.min
            if (n.max != null) r.max = n.max
            r.rank = n.rank
            r.top = n.top
            return r
        }

        companion object {
            fun of(o: JSONObject) = Pick(strings(o.optJSONArray("types")), strings(o.optJSONArray("categories")), strings(o.optJSONArray("persons")),
                strings(o.optJSONArray("words")), o.optString("from").ifBlank { null }, o.optString("to").ifBlank { null }, o.optInt("last", 0),
                if (o.has("min_amount")) o.optDouble("min_amount") else null, if (o.has("max_amount")) o.optDouble("max_amount") else null,
                if (o.has("added_in_last_minutes")) o.optDouble("added_in_last_minutes") else null)
        }
    }

    /** Saved people the message names ([at]: the word positions that named them), or the word that fits several. */
    private class Who(val names: List<String>, val at: Set<Int>, val ends: Map<String, Int>, val starts: Map<String, Int>, val unsure: Pair<String, List<String>>? = null)

    private fun people(m: Msg): Who {
        val ws = m.words
        val at = mutableSetOf<Int>()
        val starts = linkedMapOf<String, Int>()
        val ends = mutableMapOf<String, Int>()
        fun take(n: String, a: Int, b: Int) { if (n !in starts) { starts[n] = a; ends[n] = b }; at += a..b }
        // Whole names first ("salim khan"), the longest first.
        for (n in m.names.sortedByDescending { words(it).size }) {
            val nw = words(n)
            if (nw.size < 2) continue
            for (i in 0..ws.size - nw.size) if ((i until i + nw.size).none { it in at } && nw.indices.all { ws[i + it] == nw[it] }) { take(n, i, i + nw.size - 1); break }
        }
        for ((i, w) in ws.withIndex()) {
            if (i in at || w.length < 3 || w.any(Char::isDigit) || m.vocab(i) || w in cats || Understand.notName(w)) continue
            var hits = m.names.filter { n -> w in words(n) }
            if (hits.size > 1) {
                // "salim raza": the next or the one before narrows it.
                val near = hits.filter { n -> words(n).let { nw -> ws.getOrNull(i + 1) in nw || ws.getOrNull(i - 1) in nw } }
                if (near.size == 1) hits = near
            }
            if (hits.isEmpty() && !m.isItem(w)) hits = close(w, m.names)
            when {
                hits.size == 1 -> take(hits[0], i, i)
                hits.size > 1 && hits.none { it in starts } -> return Who(emptyList(), at, ends, starts, w to hits)
            }
        }
        return Who(starts.keys.toList(), at, ends, starts)
    }

    /** Saved names a word is a misspelling or short form of ("hmd", "nrgs", "hameed"): the closest, or the tied ones. */
    private fun close(w: String, names: List<String>): List<String> {
        // Voice gives "hameed" for Hamid: the same first letter and at most two letters off.
        fun heard(part: String) = w.length >= 5 && part.first() == w.first() && Normalizer.distance(w, part) <= 2 && Normalizer.similarity(w, part) >= 0.85
        val scored = names.mapNotNull { n ->
            words(n).filter { it.length >= 3 }.filter { Understand.closeName(w, it) || heard(it) }.maxOfOrNull { Normalizer.similarity(w, it) }?.let { n to it }
        }.sortedByDescending { it.second }
        if (scored.isEmpty()) return emptyList()
        return scored.filter { scored[0].second - it.second < 0.03 }.map { it.first }
    }

    // ---------------------------------------------------------------- reading the message

    /** The message as words, each also in its plain form ("kitne" kitna, "dikha" dikhao), with the days and filters it says. */
    private class Msg(val s: LocalAgent.Said) {
        val entries = s.host.entries()
        val names = s.host.names().map { it.trim() }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }
        private val nameWords = names.flatMap(::words).toSet()
        private val items = mutableMapOf<String, Boolean>()
        val words = s.words
        val canon = words.mapIndexed { i, w ->
            when {
                w in nameWords -> w
                w == "net" && words.getOrNull(i + 1) == "worth" -> "worth"
                // "I will show you", "tell you": the person's own act, no look-up asked.
                forms[w] in setOf("dikhao", "batao") && (words.getOrNull(i + 1) in you || words.getOrNull(i - 1) in setOf("i", "will", "ll", "shall", "gonna")) -> w
                else -> forms[w] ?: if (w in cats || w in stop || isItem(w)) w else fuzzy(w) ?: w
            }
        }.let { base -> base.mapIndexed { i, c ->
            // "has to pay", "will pay": what is owed, not what was paid.
            val before = words.getOrNull(i - 1)
            val will = "will" in words.subList((i - 3).coerceAtLeast(0), i)
            when {
                c == "diye" && words[i] in setOf("pay", "give") && (will || (before == "to" && words.getOrNull(i - 2) in setOf("has", "have", "need", "needs"))) -> "owe"
                // "khol di", "bana diya": the helping verb, no money given.
                c == "diye" && words[i] in setOf("di", "diya", "dia", "de") && base.getOrNull(i - 1) in setOf("kholo", "bana", "cmd") -> "did"
                else -> c
            }
        } }
        /** "500 se zyada", "sab se bara"; "100 se kam", "sabse chota" (not spelling targets: "chutti" is no "choti"). */
        private val bigger = setOf("zyada", "ziada", "zayada", "ziyada", "jyada", "upar", "uper", "oper", "above", "over", "more", "greater", "bara", "bari",
            "bade", "badi", "bada", "bare", "barra", "baray", "mehnga", "mehngi", "mehnge")
        private val smaller = setOf("kam", "neeche", "niche", "nichay", "below", "under", "less", "chota", "choti", "chote", "chhota", "chhoti", "chhote",
            "sasta", "sasti", "saste")
        /** Positions read as a day, a filter or "last N". */
        val used = mutableSetOf<Int>()
        var from: String? = null
        var to: String? = null
        var all = false
        var last = 0
        var min: Double? = null
        var max: Double? = null
        /** "sabse pehli", "aakhri kharcha", "smallest", "top 3": the entries ranked, and how many ([Pick.rank], [Pick.top]). */
        var rank: String? = null
        var top = 0
        /** "ke ilawa", "nikal ke", "chhor ke", "except": the things named are left out, not looked up. */
        var except = false

        init {
            readDays()
            readFilters()
        }

        /**
         * Numbers that are amounts (not a day, a filter or "last N"), also a number word before "ka" and a thing ("kal das ka
         * nashta"): a message with one is a new entry, not a question.
         */
        val amounts = words.indices.filter { i ->
            i !in used && (words[i].first().isDigit() || (words.getOrNull(i + 1) in setOf("ka", "ki", "ke") && i + 2 < words.size &&
                runCatching { NumberWords.convert("${words[i]} rupay").substringBefore(' ').toDouble() }.getOrNull()?.let { it >= 3 } == true))
        }

        fun isItem(w: String) = items.getOrPut(w) { w.length >= 3 && Query.select(entries, Query.Filter(items = listOf(w))).isNotEmpty() }

        /** A thing as saved when the word only finds it by another spelling ("ptrl": petrol). */
        fun shown(w: String): String {
            val found = Query.select(entries, Query.Filter(items = listOf(w))).map { it.item.trim() }.filter { it.isNotBlank() }
            if (found.any { it.lowercase().replace(" ", "").contains(w) }) return w
            return found.groupingBy { it.lowercase() }.eachCount().maxByOrNull { it.value }?.key ?: w
        }
        fun has(vararg c: String) = canon.indices.any { it !in used && canon[it] in c }
        fun vocab(i: Int) = canon[i] in vocabulary || words[i] in stop || canon[i] in stop
        fun filler(i: Int) = words[i] in stop || canon[i] in setOf("kitna", "batao", "dikhao", "kholo", "what", "kya") || i in used

        private val raw = s.lower
        /** "open karo", "dikha kardo": the helping verb right after a look-up word is no command of its own. */
        private val helping = canon.indices.filter { i -> i > 0 && canon[i] == "cmd" && words[i].startsWith("k") && canon[i - 1] in setOf("kholo", "dikhao", "batao") }.toSet()
        val command = canon.indices.any { it !in used && it !in helping && canon[it] in setOf("cmd", "chahiye") } ||
            words.indices.any { i -> words[i] in pairVerbs && words.getOrNull(i + 1) in pairEnds } ||
            Regex("""\b(?:wapas|wapis|vapas)\s+(?:la|lao|le\s+aao|le\s+ao|laao|kar)\b|\b(?:naya|nayi|naye|new)\s+(?:khata|account|khaata)\b""").containsMatchIn(raw)
        val marker = canon.firstOrNull() in setOf("aur", "and", "also") || has("sirf", "only") || Regex("""\b(?:what|how)\s+about\b""").containsMatchIn(raw)
        val verb = has("did", "diye", "mile", "liye", "dali", "kharida")
        val monthly = has("monthly") || (has("har") && has("mahina")) || (has("wise") && has("mahina")) ||
            Regex("""\bmonth\s+by\s+month\b|\bper\s+month\b|\beach\s+month\b|\bevery\s+month\b""").containsMatchIn(raw)
        val byPerson = ((has("wise") || has("har")) && has("bande")) || Regex("""\bkis\s+kis\b|\bkin\s+kin\b|\bby\s+person\b|\bper\s+person\b""").containsMatchIn(raw) ||
            (has("kis") && has("kitna") && has("diye", "mile", "udhaar")) || (has("kaun") && has("diye", "mile"))
        val byItem = ((has("wise") || has("har")) && has("cheez")) || (has("kis") && has("cheez")) || Regex("""\bby\s+item\b""").containsMatchIn(raw)
        /** "kis ne diye" asks who gave (money came in): "by"; "kis ko" whom it went to: "to"; "kis se": "from". */
        val kisRole = if (Regex("""\bwho\s+(?:gave|paid|sent|returned)\b""").containsMatchIn(raw)) "by"
            else canon.indexOfLast { it == "kis" }.takeIf { it >= 0 }?.let { i -> words[i].removePrefix("kis").ifBlank { words.getOrNull(i + 1) } }
                .let { when (it) { "ne", "nay", "ny" -> "by"; "se", "sy", "say", "sey" -> "from"; "ko", "ku" -> "to"; else -> "" } }
        /** "kis ne", "logon ne mujhe dene hain": someone besides the owner gives or takes. */
        val byOthers = kisRole == "by" || words.indices.any { i -> i > 0 && words[i] in setOf("ne", "nay", "ny") && words[i - 1] !in setOf("main", "mai", "mein", "hum", "ham") }
        /** Saved work and goods names. */
        val known = Goods.known(entries)
        /** "biggest", "sab se bara": the highest expenses. */
        val highest = has("highest") || Regex("""\bsab\s*se\s+(?:bara|bada|barra|bari|badi|mehnga|mehngi|zyada|ziada)\b""").containsMatchIn(raw)
        /** "I owe", "do I owe": the owner pays. */
        val iOwe = Regex("""\b(?:i|we)\s+(?:still\s+)?owe\b|\bdo\s+(?:i|we)\s+owe\b""").containsMatchIn(raw)
        /** "average kharcha", "roz ka average", "per entry average". */
        val average = has("average") || (has("roz") && !has("list", "entries", "detail"))
        val perDay = has("roz") || (has("har") && has("din"))
        val perEntry = has("har") && has("entries")
        /** "es me", "isme", "mtlb": about what was just shown. */
        val inIt = Regex("""\b(?:is|es|iss|ess|in)\s+(?:mein|me|main|mai|men)\b|\b(?:isme|ismein|esme|esmein|inme|inmein|mtlb|matlab|matlb|yani|yaani)\b""").containsMatchIn(raw)

        /** A question (or a look-up) rather than a new entry or a change. */
        fun asking(who: Who, p: Pick, prev: Boolean): Boolean {
            if ((command && !has("pdf")) || amounts.isNotEmpty()) return false
            // "khana?", "kal ka?": a question mark on look-up words only ("khana kha liya?" is talk).
            val only = onlyPicks(who, p)
            val asked = s.raw.trim().let { it.endsWith("?") || it.endsWith("؟") } && only
            val q = has("kitna", "kaun", "kis", "kahan", "kab", "which") || (has("how") && has("much", "many"))
            val weak = has("what", "kya") && (p.any || who.names.isNotEmpty() || book() != null)
            val show = has("dikhao", "batao", "list", "detail", "hisab", "report", "balance", "pdf", "entries", "kholo", "total", "owe", "lene", "dene",
                "profit", "loss", "worth", "count", "rate") || highest || monthly || byPerson || byItem || average || ranks(p) ||
                (has("khata") && who.names.isNotEmpty())
            // "500 se zyada ke kharche", "pichle 3 kharche", "except food expenses": a kind of entry with a filter, no amount of its own.
            val filtered = (p.min != null || p.max != null || p.last > 0 || except) && (p.types.isNotEmpty() || has("entries"))
            // "kharcha aaj", "aur kal ka": a subject with nothing else said ("chai piyoge", "kal se kharcha kam karunga" are talk).
            return q || weak || show || asked || (mentions(who, p) && only) || (filtered && only && !verb) ||
                (prev && only && (marker || words.size <= 3) && (subject(p) || (marker && p.types.isNotEmpty()) || p.span || who.names.isNotEmpty()) && !verb)
        }

        private fun subject(p: Pick) = has("kharcha", "income", "sale") || p.what

        /** "aakhri kharcha", "sabse pehli entry": entries of a kind, a thing or a person ranked ("pehli baar mil rahe hain" ranks nothing). */
        fun ranks(p: Pick) = p.rank != null && (p.types.isNotEmpty() || p.what || p.persons.isNotEmpty() || has("entries"))

        /** A thing or a day said with no money done to it ("kharcha aaj", "kal school band hai", "kal family ke sath dinner hai"). */
        private fun mentions(who: Who, p: Pick) = (subject(p) || p.talk.any { runCatching { Parser.guessCategory(it) }.getOrNull() != null }) &&
            !verb && who.names.isEmpty() && (p.span || words.size <= 2)

        /**
         * A question of any kind, also about something not in the books ("hamid kab aayega", "khana kha liya?"), or talk that
         * names a thing or a day ("kal school band hai"); no entry or change.
         */
        fun question(who: Who, p: Pick, prev: Boolean) =
            asking(who, p, prev) || (!command && amounts.isEmpty() && (s.raw.trim().let { it.endsWith("?") || it.endsWith("؟") } || mentions(who, p)))

        /**
         * A follow-up of the last look-up ([before]): short, or "aur …", "sirf …", "what about …", "es me …", something left out of it
         * ("transport ke ilawa kitna hai"), or its detail ("mtlb detail btao expense ki"); its days stay unless new ones are said.
         */
        fun followUp(fresh: Pick, before: Pick) = marker || inIt || words.size <= 4 || !(fresh.types.isNotEmpty() || fresh.what || fresh.persons.isNotEmpty()) ||
            (!fresh.span && fresh.persons.isEmpty() && ((except && fresh.types.isEmpty()) || (has("detail") && !fresh.what && before.types.containsAll(fresh.types))))

        /** About what a person owes or is owed, rather than one kind of their entries. */
        fun aboutBalance(p: Pick, prev: Boolean): Boolean {
            if (has("balance", "lene", "dene", "owe")) return true
            if (prev && marker) return false
            if (has("hisab", "khata", "kholo") || (has("udhaar") && !has("diye", "liye", "mile"))) return true
            return p.types.isEmpty() && !p.what && !p.span && p.last == 0 && p.min == null && p.max == null &&
                !has("list", "entries", "detail", "monthly", "highest", "count", "kahan", "category", "cheez", "wise", "har", "dikhao")
        }

        /**
         * Whether the message is a look-up: it names a kind of entry, a saved thing or account, or says a word about money
         * ("kharcha", "hisab", "diye") among look-up words only, or with a day. A question word, a day, a guessed word or a
         * saved name in talk is not one ("eid kab hai", "hamid kab aayega", "koi baat nahi"), nor is a bare "batao" (the whole
         * book needs "hisab", "entries", "sab dikhao"). A follow-up of the last look-up says only look-up words and something
         * to look up ("aur kal ka?"; "?", "hain?" and "sach?" are talk).
         */
        fun lookUp(who: Who, p: Pick, prev: Boolean): Boolean {
            // "kitne bachay hain aap ke", "tumhara hisab alag hai": about the one spoken to, not the books.
            if (Regex("""\b(?:aap|ap)\s+(?:ke|ka|ki|kay)\b|\b(?:aapke|aapka|aapki|apke|apka|apki|tumhara|tumhare|tumhari|tera|teri|tere|your|yours)\b""").containsMatchIn(raw)) return false
            val only = onlyPicks(who, p)
            val money = has("list", "detail", "hisab", "report", "khata", "balance", "pdf", "entries", "total", "owe", "lene", "dene", "profit",
                "loss", "worth", "count", "rate", "kharcha", "income", "sale", "cash", "paise", "udhaar", "kharida", "diye", "mile", "liye", "dali",
                "laga", "kaam", "maal", "cheez", "category", "wise") || (has("how") && has("much", "many")) || highest || monthly || book() != null
            val ask = has("batao", "dikhao", "kholo", "kitna")
            val q = has("kaun", "kis", "kahan", "kab", "which") || (has("how") && has("much", "many"))
            // "kab", "kahan", "kaun" ask when, where, who: of money, not of a place or a day ("ghar kahan hai", "kab aaoge ghar").
            val wh = has("kab", "kahan", "kaun")
            val named = p.cats.isNotEmpty() && !p.guess
            // Talk words in it ("chai piyoge?", "hisab kitab baad mein karenge", "school ka report card aaya"): only a clear ask
            // about money, a saved thing or a person is a look-up ("hamid ko jitne paise diye dikhao").
            if (p.talk.isNotEmpty()) {
                val clear = ask || has("list", "detail", "total", "entries", "count", "pdf", "balance", "lene", "dene", "owe") ||
                    (has("how") && has("much", "many")) || highest || monthly || byPerson || byItem || (who.names.isNotEmpty() && has("khata", "hisab"))
                // The money it asks about: not the asking word itself ("total bakwas hai", "oldest entry").
                val about = has("kharcha", "income", "sale", "cash", "paise", "udhaar", "kharida", "diye", "mile", "liye", "dali", "laga", "kaam", "maal",
                    "profit", "loss", "worth", "hisab", "khata", "balance", "owe", "lene", "dene") || book() != null || p.types.isNotEmpty()
                return (clear && (about || p.words.isNotEmpty() || who.names.isNotEmpty() || named || p.last > 0 || ranks(p) || p.min != null || p.max != null)) || (wh && about)
            }
            // "kiraya dena hai kal", "fees deni hai": a payment still to make, not who owes what.
            if (has("lene", "dene") && p.what && who.names.isEmpty() && book() == null && !ask && !q) return false
            val thing = p.words.isNotEmpty() || (named && (money || ask || !wh))
            // With nothing picked, "hisab" or "total" is a look-up as a short request ("sab ka hisab", "net worth kya hai"), not in a
            // sentence ("sab ka apna hisab hota hai").
            val request = ask || q || has("kya", "what") || s.raw.trim().endsWith("?") || words.size <= 3
            return (prev && only && (p.any || who.names.isNotEmpty() || money || ask || q)) || p.types.isNotEmpty() || thing || p.last > 0 || ranks(p) ||
                p.min != null || p.max != null || (who.names.isNotEmpty() && (money || ask)) || (money && (p.span || (only && request))) ||
                (ask && only && (p.span || (has("sab") && has("dikhao", "kholo"))))
        }

        /** Every word is a day, a person, a thing, a look-up word or filler ("aur kal ka?"): no talk in it ("pakka sahi hai?"). */
        fun onlyPicks(who: Who, p: Pick) = p.talk.isEmpty() && words.indices.none { it !in used && it !in who.at && words[it].first().isDigit() }

        /** "udhaar" with money that moved ("udhaar wapis aya", "udhaar diye") asks what moved, not what is still owed. */
        fun aboutOwing() = has("owe", "lene", "dene") || (has("udhaar") && !has("diye", "liye", "mile")) ||
            (has("balance") && (has("kis", "kaun", "sab") || book() != null)) || (book() != null && has("hisab", "kitna", "paise", "udhaar"))

        fun aboutCash(p: Pick) = has("cash") || Regex("""\bhath\s+(?:mein|me|main)\b|\bin\s+hand\b|\bjeb\b|\b(?:mere|hamare|apne)\s+(?:paas|pas)\b""").containsMatchIn(raw) ||
            (has("balance") && p.types.isEmpty() && !p.what)

        fun aboutAccounts(who: Who): Boolean {
            val owing = has("owe", "lene", "dene", "balance", "paise", "diye", "mile", "liye", "udhaar", "profit", "hisab", "laga")
            val listing = has("kaun", "naam", "list", "kitna", "which", "kis", "dikhao", "batao", "what", "kya")
            return when {
                who.names.isNotEmpty() -> has("which", "kis") && has("khata") && has("mein")
                book() != null -> listing && !owing && !has("kharcha", "income", "kaam", "sale")
                else -> has("khata") && listing && !owing
            }
        }

        /** The people account the message names ("staff", "customers", or one of the owner's own). */
        fun book(own: List<String> = s.host.setup().books.filter { it.people }.map { it.name }): String? {
            canon.forEach { c -> books[c]?.let { if (it != Sides.PEOPLE || !has("owe", "lene", "dene")) return it } }
            return own.firstOrNull { b -> words(b).let { bw -> bw.isNotEmpty() && bw.all { w -> w in words || "${w}s" in words || w.removeSuffix("s") in words } } }
        }

        /** The look-up the message asks for, by its words. */
        fun pick(who: Who): Pick {
            val p = Pick(persons = who.names, from = from, to = to, last = last, min = min, max = max, span = from != null || all, rank = rank, top = top)
            val amountAsked = has("kitna", "batao", "dikhao", "kholo", "list", "total") || (has("how") && has("much", "many"))
            // Things and categories: the free words, side by side ("kachi eent") as one name.
            val free = words.indices.filter { it !in used && it !in who.at && !vocab(it) && !words[it].first().isDigit() }
            val runs = mutableListOf<MutableList<Int>>()
            free.forEach { i -> if (runs.lastOrNull()?.last() == i - 1) runs.last() += i else runs += mutableListOf(i) }
            val cs = mutableListOf<String>()
            val ws = mutableListOf<String>()
            val unknown = mutableListOf<String>()
            val talk = mutableListOf<String>()
            var guessed = 0
            for (run in runs) {
                val phrase = run.joinToString(" ") { words[it] }
                if (run.size > 1 && run.none { words[it] in cats } && isItem(phrase)) { ws += phrase; continue }
                // Another spelling of a saved work or thing ("kacchi int"): one or two letters off.
                fun good(x: String) = Goods.canonical(x, known).takeIf { it in known && (x.contains(' ') || Normalizer.distance(x, it.lowercase()) <= 2) }
                val same = if (run.size > 1) good(phrase) else null
                if (same != null) { ws += same.lowercase(); continue }
                for (i in run) {
                    val w = words[i]
                    when {
                        w in cats -> cs += cats.getValue(w)
                        isItem(w) -> ws += shown(w)
                        w.length >= 4 && good(w) != null -> ws += good(w)!!.lowercase()
                        else -> {
                            // A category guessed from a word ("aata": flour) only when an amount or a list is asked ("namaz ka time
                            // kya hai", "hisab kitab bhi kya cheez hai" are talk).
                            val guess = if (!amountAsked) null else runCatching { Parser.guessCategory(w)?.first }.getOrNull()
                            if (guess != null) { cs += guess.label; guessed++ }
                            else if (words.getOrNull(i + 1) in setOf("pe", "par", "pr", "per", "ka", "ki", "ke", "wali", "wala", "wale") || words.getOrNull(i - 1) in setOf("on", "for", "of")) unknown += w
                            else talk += w
                        }
                    }
                }
            }
            p.cats = cs.distinct()
            p.words = ws.distinct()
            p.unknown = unknown
            p.talk = talk
            p.guess = ws.isEmpty() && cs.isNotEmpty() && guessed == cs.size
            p.types = types(who, p)
            return p
        }

        /** The kinds of entry the words ask about; a person's role ("ko", "ne", "se") says which way money went. */
        private fun types(who: Who, p: Pick): List<String> {
            val t = linkedSetOf<String>()
            val name = who.names.firstOrNull()
            val role = name?.let { role(who, it) } ?: kisRole
            val loan = has("udhaar")
            if (has("maal")) t += when (role) { "to" -> "sale"; "by", "from" -> "work"; else -> "sale" }
            if (t.isEmpty() && has("diye", "mile", "liye") && !p.what) when {
                has("diye") && loan && role != "by" -> t += "lent"
                has("liye") && loan -> t += "borrowed"
                has("diye") && has("mile") && role == "to" -> t += "paid_back"
                has("diye") && role == "to" -> t += "lent"
                has("diye") && (role == "by" || role == "from") -> t += "received_back"
                has("mile") -> t += "received_back"
                has("liye") && role == "from" -> t += "received_back"
                has("diye") && name == null && role == "" -> t += "lent"
            }
            // "sirf udhaar": the loans either way.
            if (t.isEmpty() && loan && !p.what) t += listOf("lent", "borrowed")
            if (t.isEmpty()) {
                if (has("kharcha", "laga")) t += "expense"
                if (has("income")) t += "income"
                if (has("sale")) t += "sale"
                // "dali", "banai" are work when a worker or a saved work is named ("petrol dalwaya" is not).
                if (has("kaam", "kharida") || (has("dali", "bana") && !has("pdf") && (name != null || p.words.any { w -> known.any { it.contains(w, true) } }))) t += "work"
            }
            return t.toList()
        }

        /** "to" (hamid ko), "by" (hamid ne), "from" (hamid se) or "" for one named person. */
        private fun role(who: Who, name: String): String {
            val after = words.getOrNull((who.ends[name] ?: return "") + 1)
            val before = words.getOrNull((who.starts[name] ?: return "") - 1)
            val verbAt = canon.indexOfFirst { it == "diye" || it == "mile" || it == "liye" }
            return when {
                after in setOf("ko", "ku", "kou", "kon") -> "to"
                after in setOf("ne", "nay", "ny", "nai") -> "by"
                after in setOf("se", "sy", "say", "sey", "sai") -> "from"
                before == "to" -> "to"
                before == "from" -> "from"
                verbAt >= 0 && after !in setOf("ka", "ki", "ke", "kay", "ky") -> if ((who.starts[name] ?: 0) < verbAt) "by" else "to"
                else -> ""
            }
        }

        /** The view the message asks for: list, breakdown, total, count, highest or by month, person or item. */
        fun view(p: Pick): String {
            val howMuch = has("kitna", "total") || (has("how") && has("much"))
            return when {
                monthly -> "by_month"
                byPerson -> "by_person"
                byItem -> "by_item"
                has("kahan", "category") || (has("kis") && words.any { it in setOf("pe", "par", "pr", "on") }) -> "breakdown"
                highest -> "highest"
                has("count", "baar") || ((has("kitna") || (has("how") && has("many"))) && has("entries")) -> "count"
                has("detail") -> "breakdown"
                (has("list", "entries", "dikhao", "kholo", "khata") && !howMuch) || has("kab") -> "list"
                (p.last > 0 || p.min != null || p.max != null) && !howMuch -> "list"
                has("hisab") && !howMuch -> if (p.from != null && p.from == p.to) "list" else "breakdown"
                else -> "total"
            }
        }

        private fun mark(vararg i: Int) { i.forEach { if (it in words.indices) used += it } }

        /** Days said: "aaj", "kal", "is mahine", "pichle hafte", "3 nov", "november", "pichle 10 din", "ab tak"… */
        private fun readDays() {
            val today = cal(s.now)
            // "aaj kal" is "these days", not today or yesterday: "kya chal raha hai aaj kal" names no day.
            canon.indices.filter { canon[it] == "aaj" && canon.getOrNull(it + 1) == "kal" }.forEach { mark(it, it + 1) }
            fun at(field: Int, n: Int) = (today.clone() as Calendar).apply { add(field, n) }
            fun span(a: Calendar, b: Calendar) { from = day(a); to = day(b) }
            // Dates: "3 nov", "nov 3", "13/10/26".
            val points = mutableListOf<Calendar>()
            fun point(d: Int, mo: Int, y: Int?) {
                val c = (today.clone() as Calendar).apply { isLenient = false; set(Calendar.YEAR, y ?: today.get(Calendar.YEAR)); set(Calendar.DAY_OF_MONTH, 1); set(Calendar.MONTH, mo) }
                if (d > c.getActualMaximum(Calendar.DAY_OF_MONTH)) return
                c.set(Calendar.DAY_OF_MONTH, d)
                if (y == null && c.after(today)) c.add(Calendar.YEAR, -1)
                points += c
            }
            fun year(i: Int): Int? = words.getOrNull(i)?.toIntOrNull()?.let { if (it < 100) 2000 + it else it }?.takeIf { kotlin.math.abs(it - today.get(Calendar.YEAR)) <= 5 }
            for (i in words.indices) {
                if (i in used) continue
                val d = dayNumber(words[i])
                val mo = months[words.getOrNull(i + 1)]
                val mo2 = months[words[i]]
                val d2 = dayNumber(words.getOrNull(i + 1))
                when {
                    d != null && mo != null -> { val y = year(i + 2); point(d, mo, y); mark(i, i + 1); if (y != null) mark(i + 2) }
                    mo2 != null && d2 != null -> { val y = year(i + 2); point(d2, mo2, y); mark(i, i + 1); if (y != null) mark(i + 2) }
                }
            }
            Regex("""(?<![\d.])(\d{1,2})[/-](\d{1,2})(?:[/-](\d{2,4}))?(?![\d.])""").findAll(s.lower).forEach { r ->
                val (dd, mm, yy) = r.destructured
                val i = words.indices.firstOrNull { words[it] == dd && words.getOrNull(it + 1) == mm && it !in used } ?: return@forEach
                if (mm.toInt() in 1..12) { point(dd.toInt(), mm.toInt() - 1, yy.toIntOrNull()?.let { if (it < 100) 2000 + it else it }); mark(i, i + 1); if (yy.isNotBlank()) mark(i + 2) }
            }
            val soFar = canon.indices.filter { canon[it] in setOf("aaj", "ab") && canon.getOrNull(it + 1) == "tak" }
            if (points.isNotEmpty()) {
                val since = soFar.isNotEmpty() || has("since") || (points.size == 1 && words.any { it in setOf("se", "from") })
                soFar.forEach { mark(it, it + 1) }
                if (points.size >= 2) span(points.minByOrNull { it.timeInMillis }!!, points.maxByOrNull { it.timeInMillis }!!)
                else if (since) span(points[0], today) else span(points[0], points[0])
                return
            }
            // "ab tak", "aaj tak", "all time": everything so far.
            soFar.forEach { all = true; mark(it, it + 1) }
            canon.indices.filter { canon[it] == "alltime" }.forEach { all = true; mark(it) }
            if (Regex("""\ball\s+time\b|\bso\s+far\b|\btill\s+now\b|\buntil\s+now\b""").containsMatchIn(s.lower)) all = true
            words.indices.filter { words[it] == "shuru" && words.getOrNull(it + 1) in setOf("se", "sy", "say") }.forEach { all = true; mark(it, it + 1) }
            if (all) return
            // "pichle 10 din", "last 2 months", "3 din ka"; "2 din pehle" is that one day.
            for (i in canon.indices) {
                if (i in used || canon[i] !in units) continue
                val n = number(words.getOrNull(i - 1)) ?: continue
                if (n <= 0 || n > 400) continue
                if (words.getOrNull(i + 1) in setOf("pehle", "pahle", "pehlay", "phle", "ago", "before") && canon[i] == "din") {
                    val d = at(Calendar.DAY_OF_YEAR, -n)
                    span(d, d)
                    mark(i - 1, i, i + 1)
                    return
                }
                val start = when (canon[i]) {
                    "din" -> at(Calendar.DAY_OF_YEAR, -(n - 1))
                    "hafta" -> at(Calendar.DAY_OF_YEAR, -(7 * n - 1))
                    "mahina" -> at(Calendar.MONTH, -n).apply { add(Calendar.DAY_OF_YEAR, 1) }
                    else -> at(Calendar.YEAR, -n).apply { add(Calendar.DAY_OF_YEAR, 1) }
                }
                span(start, today)
                mark(i - 1, i)
                if (canon.getOrNull(i - 2) == "pichla") mark(i - 2)
                return
            }
            val dayAgo = when {
                has("parson") -> 2
                has("kal") -> 1
                has("aaj") -> 0
                else -> null
            }
            if (dayAgo != null) {
                val d = at(Calendar.DAY_OF_YEAR, -dayAgo)
                span(d, d)
                canon.indices.filter { canon[it] in setOf("parson", "kal", "aaj") }.forEach { mark(it) }
                return
            }
            // "pichle mahine", "is hafte", "this year"; "mahine ka kharcha" is this month.
            for (i in canon.indices) {
                // "kitne saal ke ho": how many years, no period.
                if (i in used || canon[i] !in units || canon[i] == "din" || canon.getOrNull(i - 1) == "kitna") continue
                if (has("monthly", "har", "wise") || Regex("""\bmonth\s+by\s+month\b|\bper\s+month\b""").containsMatchIn(s.lower)) break
                val lastOne = canon.getOrNull(i - 1) == "pichla" || canon.getOrNull(i - 2) == "pichla"
                when (canon[i]) {
                    "mahina" -> {
                        val c = (today.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
                        if (lastOne) { c.add(Calendar.MONTH, -1); span(c, (c.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH)) }) }
                        else span(c, today)
                    }
                    "hafta" -> {
                        val c = (today.clone() as Calendar).apply { firstDayOfWeek = Calendar.MONDAY; set(Calendar.DAY_OF_WEEK, Calendar.MONDAY) }
                        if (lastOne) { c.add(Calendar.DAY_OF_YEAR, -7); span(c, (c.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }) } else span(c, today)
                    }
                    else -> {
                        val c = (today.clone() as Calendar).apply { set(Calendar.DAY_OF_YEAR, 1) }
                        if (lastOne) { c.add(Calendar.YEAR, -1); span(c, (c.clone() as Calendar).apply { set(Calendar.MONTH, Calendar.DECEMBER); set(Calendar.DAY_OF_MONTH, 31) }) } else span(c, today)
                    }
                }
                mark(i)
                if (lastOne) mark(if (canon.getOrNull(i - 1) == "pichla") i - 1 else i - 2)
                if (canon.getOrNull(i - 1) == "is") mark(i - 1)
                return
            }
            // A weekday: the latest one ("pichle juma" a week before when that is today).
            for (i in words.indices) {
                val wd = weekdays[words[i]] ?: continue
                val back = ((today.get(Calendar.DAY_OF_WEEK) - wd + 7) % 7).let { if (it == 0 && canon.getOrNull(i - 1) == "pichla") 7 else it }
                val d = at(Calendar.DAY_OF_YEAR, -back)
                span(d, d)
                mark(i)
                if (canon.getOrNull(i - 1) == "pichla") mark(i - 1)
                return
            }
            // A month by name ("november", "oct 2025"), or a year ("2025 ka").
            for (i in words.indices) {
                val mo = months[words[i]] ?: continue
                if (words[i] == "may" && year(i + 1) == null) continue
                val y = year(i + 1) ?: year(i - 1)
                val c = (today.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1); set(Calendar.MONTH, mo); if (y != null) set(Calendar.YEAR, y) }
                if (y == null && c.after(today)) c.add(Calendar.YEAR, -1)
                span(c, (c.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH)) })
                mark(i)
                if (year(i + 1) != null) mark(i + 1) else if (y != null) mark(i - 1)
                return
            }
            for (i in words.indices) {
                val y = words[i].toIntOrNull()?.takeIf { it in 2015..2035 } ?: continue
                if (words.getOrNull(i + 1) !in setOf("ka", "ki", "ke", "mein", "me", "main") && words.getOrNull(i - 1) !in setOf("in", "saal", "sal", "year")) continue
                val c = (today.clone() as Calendar).apply { set(Calendar.YEAR, y); set(Calendar.DAY_OF_YEAR, 1) }
                span(c, (c.clone() as Calendar).apply { set(Calendar.MONTH, Calendar.DECEMBER); set(Calendar.DAY_OF_MONTH, 31) })
                mark(i)
                return
            }
        }

        /** "500 se zyada", "under 100", "1000 wali", "last 5 entries", "akhri entry". */
        private fun readFilters() {
            val joint = setOf("se", "sy", "say", "sey", "than", "ke", "ka", "ki")
            for (i in words.indices) {
                if (i in used) continue
                val n = words[i].replace(",", "").toDoubleOrNull() ?: continue
                val a = words.getOrNull(i + 1)
                val b = words.getOrNull(i + 2)
                val before = words.getOrNull(i - 1)
                when {
                    a in bigger -> { min = n; mark(i, i + 1) }
                    a in joint && b in bigger -> { min = n; mark(i, i + 1, i + 2) }
                    a in smaller -> { max = n; mark(i, i + 1) }
                    a in joint && b in smaller -> { max = n; mark(i, i + 1, i + 2) }
                    a in setOf("wali", "wala", "wale", "walay", "wali") -> { min = n; max = n; mark(i, i + 1) }
                    before in setOf("above", "over", "than") && words.getOrNull(i - 2) != "less" -> { min = n; mark(i - 1, i, if (before == "than") i - 2 else i) }
                    before in setOf("below", "under") || (before == "than" && words.getOrNull(i - 2) == "less") -> { max = n; mark(i - 1, i, if (before == "than") i - 2 else i) }
                    canon.getOrNull(i - 1) == "pichla" && n >= 1 && n <= 500 && n == Math.floor(n) -> { last = n.toInt(); mark(i - 1, i) }
                    // "find the 300 entry": one entry of that amount; "5 entries", "3 entry": that many.
                    canon.getOrNull(i + 1) == "entries" && n > 20 && words[i + 1] !in plural -> { min = n; max = n; mark(i) }
                    canon.getOrNull(i + 1) == "entries" && n >= 1 && n <= 500 && n == Math.floor(n) -> { last = n.toInt(); mark(i) }
                }
            }
            readRank()
            // "transport ke ilawa", "bills nikal ke", "petrol chhor kar", "except food".
            for (i in words.indices) when {
                words[i] in apart -> { except = true; mark(i) }
                words[i] in leaving && words.getOrNull(i + 1) in having -> { except = true; mark(i, i + 1) }
            }
            if (last == 0) canon.indices.firstOrNull { it !in used && canon[it] == "pichla" && canon.getOrNull(it + 1) == "entries" }?.let { last = 1; mark(it) }
            // "hamid ko 500 kab diye the", "500 kis ko diye": a question about that amount, not a new entry.
            val left = words.indices.filter { it !in used && words[it].first().isDigit() }
            if (has("kab", "kis", "kaun", "kahan", "which") && left.size == 1 && min == null && max == null) words[left[0]].replace(",", "").toDoubleOrNull()?.let { min = it; max = it; mark(left[0]) }
        }

        /**
         * "sabse pehli entry", "pehla kharcha", "aakhri kharcha", "aakhri baar", "sabse chota", "smallest", "top 3", "3 sab se bare":
         * the entries ranked, a number beside it how many. "Sab se bara" without one stays the highest view (the five biggest).
         */
        private fun readRank() {
            for (i in words.indices) {
                if (i in used) continue
                // "sab se X", "sabse X": X ranks.
                val at = when {
                    canon[i] != "sab" -> i
                    words.getOrNull(i + 1) in setOf("se", "sy", "say", "sey") -> i + 2
                    words[i] in setOf("sabse", "sbse") -> i + 1
                    else -> i
                }
                val sabse = at > i
                val w = words.getOrNull(at) ?: continue
                // One entry or time named next ("pichle kharche" are the earlier ones, "purani entries" the old ones).
                val one = canon.getOrNull(at + 1) in setOf("kharcha", "income", "sale", "entries", "kaam", "baar") && words.getOrNull(at + 1) !in plural
                val r = when {
                    canon[at] == "highest" || (sabse && w in bigger) -> "highest"
                    w in setOf("smallest", "lowest", "least", "minimum", "cheapest") || (sabse && w in smaller) -> "lowest"
                    // "first week", "sab se pehle ye batao", "pehle kharcha batao": a day or "first of all", not the first entry.
                    (w in setOf("first", "oldest", "earliest") && canon.getOrNull(at + 1) !in units) ||
                        (one && (w in setOf("pehla", "pehli", "pahla", "pahli") || (sabse && w in early))) -> "first"
                    // "aakhri kharcha", "last expense", "pichli baar": the newest one.
                    canon[at] == "pichla" && !sabse && one -> "latest"
                    else -> null
                } ?: continue
                val n = listOf(i - 1, at + 1).firstOrNull { j -> j !in used && words.getOrNull(j)?.toIntOrNull()?.let { it in 1..50 } == true }
                if (r == "highest" && n == null) continue
                rank = r
                top = n?.let { words[it].toInt() } ?: 1
                (i..at).forEach { mark(it) }
                n?.let { mark(it) }
                if (canon.getOrNull(at + 1) == "baar") mark(at + 1)
                return
            }
        }
    }

    /** With no AI, the answer to talk that asks something not in the books ("hamid kab aayega", "eid kab hai"). */
    private const val TALK = "I can only answer about your accounts, like \"aaj ka kharcha\" or \"kis se lena hai\"."

    /** The words of [balance] and [owed]: the last answer was what someone owes. */
    private val balanceSaid = Regex("""\bowes? you\b|\bYou owe\b|\bwill pay you\b|\bYou will pay\b|'s account is settled|^To (?:get|give):""")

    // ---------------------------------------------------------------- words

    /** Ways people type the words that matter here, to one plain form. */
    private val forms: Map<String, String> = buildMap {
        fun v(std: String, vararg f: String) { put(std, std); f.forEach { put(it, std) } }
        v("kitna", "kitne", "kitni", "kitnay", "kitny", "kitnai", "kitney", "kitnaa", "kitnee", "ktna", "ktne", "ktni", "kitan", "ketna", "ketne", "kinta", "kitno", "kitnah", "kitn")
        v("kaun", "kon", "koun", "kaon", "kown", "who", "whom", "whose")
        v("kis", "kisko", "kisne", "kisse", "kise", "kin", "kinko", "kinhon", "kinse", "kisy", "kesko")
        v("kahan", "kahaan", "kahn", "kaha", "kidhar", "kidhr", "kidher", "where", "kahaa")
        v("kab", "when")
        v("which", "konsa", "konsi", "konse", "kaunsa", "kaunsi", "kaunse", "kounsa", "kounsi")
        v("what", "whats")
        v("kya", "kyaa")
        v("dikhao", "dikha", "dikhado", "dikhaao", "dekhao", "dikhana", "dikhaye", "dikhaen", "dikhain", "dkhao", "dikhaw", "dikao", "dikhau", "show",
            "display", "view", "see", "dekhna", "dekhni", "dekho", "dekhain", "dikhayen", "dikhaiye")
        v("batao", "bata", "btao", "bta", "batado", "batana", "bataen", "bataye", "batain", "btaw", "batau", "bataiye", "batayen", "batayo", "tell", "bolo", "bataao")
        v("list", "lists", "fehrist")
        v("detail", "details", "detailed", "tafseel", "tafsil", "tafseeli", "breakdown")
        v("hisab", "hisaab", "hesab", "hsab", "hisb", "hisaap", "hissab", "statement")
        v("report", "summary", "overview", "sumary", "summery")
        v("khata", "khaata", "khate", "khaate", "khatay", "khta", "account", "accounts", "ledger", "accaunt", "acount", "khatey")
        v("balance", "balnce", "blance", "ballance", "bakaya", "baqaya", "baqi", "baki", "baaki", "baqee", "bqaya", "bqi", "bki", "remaining", "outstanding", "pending", "due", "dues")
        v("pdf", "pdff")
        v("entries", "entry", "entri", "entrys", "entery", "enteries", "intry", "records", "record", "transactions", "transaction")
        v("kholo", "khol", "kholdo", "khulo", "open")
        v("lene", "lena", "leny", "lenay", "lainay", "laine", "laina", "lainey", "line", "lenne", "laynay", "layne", "lenay", "laini")
        v("dene", "dena", "deny", "denay", "dainay", "daine", "deney", "denne", "daina", "daynay", "dayne", "daini")
        v("owe", "owes", "owed", "owing")
        v("aaj", "aj", "aja", "today", "aaja", "aajj")
        v("kal", "kl", "kall", "yesterday")
        v("parson", "parso", "parsu", "parsoon", "parsun", "prson", "parsuon")
        v("mahina", "mahine", "mahiny", "mahinay", "mahene", "mahinah", "mahino", "mahinon", "month", "months", "mhine", "mahne")
        v("hafta", "hafte", "haftay", "hafty", "haftey", "week", "weeks")
        v("saal", "sal", "year", "years", "baras", "saalon")
        v("din", "dino", "dinon", "day", "days", "dinn")
        v("is", "iss", "es", "ess", "os", "this", "current", "isi")
        v("pichla", "pichle", "pichli", "pichlay", "pichly", "pichhle", "pichhla", "pichhli", "guzishta", "previous", "last", "past", "akhri", "aakhri",
            "akhiri", "aakhiri", "lst", "latest", "recent")
        v("tak", "tk", "till", "until", "upto")
        v("ab", "abhi", "abi", "now")
        v("alltime", "overall", "lifetime", "ever")
        v("kharcha", "kharche", "kharch", "kharchay", "kharchey", "kharchy", "khrcha", "khrch", "khrche", "kharchon", "kharcho", "expense", "expenses",
            "spent", "spend", "spending", "spends", "expenditure", "kharchaa", "karcha", "kharaj", "kharj", "kharchah", "exp", "exps", "expns")
        v("laga", "lga", "lagay", "lage", "lagy", "lgy", "lagi", "lgi", "lagaya", "lagaye", "lgaya", "lagae", "laggay")
        v("income", "aamdani", "amdani", "aamdni", "amdni", "aamadni", "kamai", "kamaai", "kamayi", "earning", "earnings", "earned", "earn", "kamaya",
            "kamaye", "kamaaya", "incom", "inc")
        v("sale", "sales", "sell", "sold", "selling", "bikri", "bechi", "becha", "beche", "bechay", "bika", "biki", "farokht",
            "bik", "bikti", "bikta", "bikte", "bikin")
        v("kaam", "work", "worked", "kaaam")
        v("bana", "bani", "banai", "banayi", "banaye", "bane", "banaya", "banaai", "made", "make", "tayyar", "tayar", "tiyar", "produced")
        v("dali", "daali", "dala", "daala", "dalwai", "dalwaya", "dalvai", "daalin", "dalin")
        v("diye", "diya", "dia", "di", "de", "diy", "dye", "diey", "dya", "gave", "given", "give", "paid", "pay", "payed", "diyay", "diyey", "bheje", "bheja", "bheji")
        v("mile", "mila", "mili", "milay", "mily", "milain", "milen", "aaye", "aaya", "aya", "aye", "ayi", "aayi", "aai", "aae", "received", "receive",
            "got", "recieved", "recived", "wapis", "wapas", "vapas", "vapis", "returned")
        v("liye", "liya", "lia", "liay", "liyay", "liey", "took", "taken", "borrowed", "borrow")
        v("udhaar", "udhar", "udaar", "udhr", "udar", "udhari", "udhaari", "qarz", "qarza", "karz", "karza", "loan", "loans", "debt", "debts")
        v("kharida", "kharide", "khareeda", "kharidi", "khareedi", "kharid", "khareed", "purchase", "purchases", "purchased", "bought", "buy",
            "kharidari", "khareedari", "kharidaari")
        v("did", "kiya", "kiye", "kari", "kia", "hua", "hui", "hue", "huwa", "howa", "huye", "pi", "piya", "piyi", "piye", "khaya", "khayi", "khaye",
            "khai", "bhara", "bhari", "bhare", "bharwaya", "lagwaya", "karwaya", "mangwaya", "mangaya", "ate", "drank")
        v("profit", "profits", "nafa", "nafaa", "naffa", "munafa", "munaafa", "mnafa", "manafa", "faida", "faaida", "fayda", "faiyda")
        v("loss", "nuksan", "nuqsan", "nuksaan", "nuqsaan", "ghata", "ghaata", "khasara")
        v("worth", "networth", "maliyat", "haisiyat")
        v("cash", "naqd", "naqad", "galla", "galle", "gallay", "bacha", "bache", "bachay", "bachi", "left")
        v("rate", "rates", "bhao", "bhaav", "bhav", "reet")
        v("paise", "pese", "paisay", "paisa", "paison", "pesay", "rupay", "rupees", "rupaye", "money", "amount", "raqam", "rakam")
        v("monthly", "mahana", "mahwar", "mahinewar", "monthwise", "mahanah", "maahana")
        v("wise", "wais", "vise", "wize")
        v("har", "every", "each", "per")
        v("highest", "biggest", "largest", "max", "maximum", "most", "top")
        v("count", "ginti", "tadad")
        v("average", "avg", "avrage", "averge", "avarage", "averag", "ausat", "ausatan", "osat", "awsat", "aosat")
        v("roz", "rozana", "rozaana", "daily")
        v("baar", "bar", "dafa", "dafaa", "martaba", "times")
        v("total", "kul", "sum", "totl", "totel")
        v("maal", "mal", "goods")
        v("cheez", "chiz", "cheezein", "cheezon", "item", "items", "things", "thing", "saman", "samaan")
        v("bande", "banda", "log", "logon", "person", "persons", "insan")
        v("category", "categories", "catagory", "catagories", "categorywise", "qisam")
        v("naam", "name", "names", "naamon", "members", "member")
        v("staff", "workers", "worker", "mazdoor", "mazdur", "labour", "labor", "employees", "employee", "karigar", "kaarigar", "karkun", "mulazim", "mulazmeen", "staf")
        v("customers", "customer", "gahak", "gaahak", "grahak", "client", "clients", "costumer", "costumers", "coustomer")
        v("suppliers", "supplier", "vendor", "vendors", "suplier", "supliers")
        v("people")
        v("mein", "me", "main", "mai", "men", "mn", "mei", "andar", "in")
        v("sab", "sabhi", "saara", "sara", "sari", "saari", "sare", "saare", "all", "tamam", "sabse", "sbse")
        v("aur", "or")
        v("sirf", "srf", "bas")
        v("cmd", "delete", "dlt", "delet", "hata", "hatao", "hatado", "mita", "mitao", "remove", "badal", "badlo", "badla", "change", "update", "edit",
            "rename", "merge", "milao", "move", "shift", "restore", "undo", "save", "likh", "likho", "add", "darj", "set", "put", "jagah", "daalo", "dalo",
            "banao", "bnao", "banado", "banaen", "banayen", "create", "karo", "kardo", "krdo", "kro", "karden", "kardein", "karein", "karen", "kijiye")
        v("chahiye", "chahye", "chaiye", "chahie", "want")
    }

    /** Every plain form above: these words are never a thing or a name. */
    private val vocabulary = forms.values.toSet()

    /** Small words that carry nothing to look up. */
    private val stop = setOf(
        "ka", "ki", "ke", "kay", "ky", "ko", "ku", "kou", "se", "sy", "say", "sey", "ne", "nay", "ny", "par", "pe", "pr", "per", "hai", "hain", "he", "hy",
        "hn", "ha", "haan", "tha", "thi", "the", "thay", "thy", "gaya", "gaye", "gayi", "gai", "gya", "gye", "gyi", "kar", "kr", "karna", "karta", "karte",
        "and", "bhi", "b", "to", "toh", "bhai", "bhae", "yar", "yaar", "ji", "jee", "zara", "jara", "plz", "please", "pls", "na", "naa", "do", "dein", "den",
        "mera", "meri", "mere", "mujhe", "mujhy", "mjhe", "maine", "mene", "humne", "hum", "hamara", "hamare", "hamari", "apna", "apni", "apne", "wala",
        "wali", "wale", "walay", "jo", "jis", "jin", "us", "uss", "ye", "yeh", "wo", "woh", "inka", "unka", "uska", "iska", "unki", "uski", "iski", "apka",
        "aapka", "aap", "ap", "tum", "tera", "teri", "tumhara", "ek", "aik", "a", "an", "of", "for", "on", "at", "from", "with", "by", "about", "my", "i",
        "you", "your", "we", "our", "does", "was", "were", "are", "be", "been", "have", "has", "had", "am", "it", "its", "that", "there", "these", "those",
        "so", "far", "s", "can", "could", "would", "will", "need", "kuch", "koi", "hota", "hoti", "hote", "hoga", "hogi", "honge", "rahe", "raha", "rahi",
        "chuka", "chuke", "ho", "hoe", "hoa", "hoi", "huay", "abtak", "since", "much", "many", "how", "unhon", "unho", "usne", "usse", "unse", "unko",
        "isko", "usko", "inko", "time", "upar", "neeche", "zyada", "kam", "than", "more", "less", "just", "only", "also", "baad", "pehle", "tell",
        "me", "mujhko", "humein", "hume", "humen", "ok", "okay", "acha", "theek", "thik", "bara", "bada", "barra", "bari", "badi", "mehnga", "mehngi",
        "pura", "poora", "puri", "poori", "complete", "full", "whole", "hath", "haath", "jeb", "paas", "pas"
    )

    /** Words that are a category, to its label (a question says "food", the entry says Groceries). */
    private val cats: Map<String, String> = buildMap {
        fun c(label: String, vararg f: String) = f.forEach { put(it, label) }
        c("Food", "food", "foods", "khana", "khaana", "khane", "khaane", "khanay", "khaanay", "khanna", "khane-peene")
        c("Transport", "transport", "safar", "travel", "gari", "gaari", "gaadi", "gadi", "conveyance", "safari")
        c("Bills", "bill", "bills", "bil", "bilz")
        c("Rent", "rent", "kiraya", "kiraaya", "kiraye", "kiray", "kraya")
        c("Health", "health", "sehat", "ilaj", "ilaaj", "medical", "dawai", "dawa", "dawaai", "medicine", "medicines", "doctor", "hospital")
        c("Education", "education", "school", "padhai", "parhai", "parhayi", "tuition", "fees", "fee")
        c("Sent home", "ghar", "home")
        c("Shopping", "shopping", "kapre", "kapray", "kapde", "clothes", "kapra")
        c("Mobile & Internet", "mobile", "internet", "recharge", "wifi")
        c("Personal care", "personal")
        c("Gifts & Charity", "gift", "gifts", "charity", "sadqa", "sadqah", "zakat", "khairat", "donation")
        c("Assets", "asset", "assets")
        c("Other", "other", "others")
        c("Production", "production")
        c("Fees & Govt", "govt", "government", "tax", "taxes")
    }

    /** "Sab se pehli", "sabse purani": the first. */
    private val early = setOf("pehla", "pehli", "pehle", "pahla", "pahli", "pehlay", "purana", "purani", "purane")
    /** Many of a kind ("pichle kharche": the earlier ones, not the last one). */
    private val plural = setOf("kharche", "kharchay", "kharchey", "kharchy", "kharchon", "expenses", "entries", "enteries", "entrys", "records", "transactions",
        "sales", "incomes")
    /** "Ke ilawa", "ke siwa", "except", "without": what follows or comes before is left out. */
    private val apart = setOf("ilawa", "alawa", "elawa", "illawa", "ilawah", "alawah", "siwa", "siwaa", "siwae", "siwaye", "siva", "sivay", "siwai",
        "except", "excluding", "without", "bina", "baghair", "bagair", "begair")
    /** "Nikal ke", "chhor kar", "hata ke": having taken it out. */
    private val leaving = setOf("nikal", "nikaal", "nikl", "chhor", "chor", "chhod", "chod", "chorh", "chhorh", "hata", "hatta")
    private val having = setOf("k", "ke", "kay", "ky", "kr", "kar", "karke", "krke")

    private val books = mapOf("staff" to Sides.STAFF, "customers" to Sides.CUSTOMERS, "suppliers" to Sides.SUPPLIERS, "people" to Sides.PEOPLE)
    private val units = setOf("din", "hafta", "mahina", "saal")
    /** "show you", "tell you": the one the person tells or shows, so not a look-up asked of the app. */
    private val you = setOf("you", "u", "aapko", "apko", "tumhe", "tumhein", "tumko")
    /** "Again": "dobara batao", "phir se batao". */
    private val again = setOf("dobara", "dubara", "dobarah", "phir", "again", "repeat")
    private val pairVerbs = setOf("kar", "kr", "daal", "dal", "bana", "hata", "mita", "badal", "likh", "rakh", "nikal", "bhej", "mila", "jod")
    private val pairEnds = setOf("do", "dein", "den", "dijiye", "dena", "dain", "dyn", "diya")

    private val months = mapOf("jan" to 0, "january" to 0, "janwari" to 0, "feb" to 1, "february" to 1, "farwari" to 1, "mar" to 2, "march" to 2,
        "apr" to 3, "april" to 3, "aprail" to 3, "may" to 4, "jun" to 5, "june" to 5, "joon" to 5, "jul" to 6, "july" to 6, "julai" to 6, "aug" to 7,
        "august" to 7, "agast" to 7, "sep" to 8, "sept" to 8, "september" to 8, "sitambar" to 8, "oct" to 9, "october" to 9, "aktubar" to 9,
        "nov" to 10, "november" to 10, "navambar" to 10, "nawambar" to 10, "dec" to 11, "december" to 11, "disambar" to 11)

    private val weekdays = mapOf("sunday" to Calendar.SUNDAY, "itwar" to Calendar.SUNDAY, "itwaar" to Calendar.SUNDAY, "monday" to Calendar.MONDAY,
        "peer" to Calendar.MONDAY, "somwar" to Calendar.MONDAY, "tuesday" to Calendar.TUESDAY, "mangal" to Calendar.TUESDAY,
        "wednesday" to Calendar.WEDNESDAY, "budh" to Calendar.WEDNESDAY, "thursday" to Calendar.THURSDAY, "jumerat" to Calendar.THURSDAY,
        "jumeraat" to Calendar.THURSDAY, "friday" to Calendar.FRIDAY, "juma" to Calendar.FRIDAY, "jumma" to Calendar.FRIDAY,
        "saturday" to Calendar.SATURDAY)

    private val small = mapOf("ek" to 1, "aik" to 1, "one" to 1, "do" to 2, "two" to 2, "teen" to 3, "three" to 3, "char" to 4, "chaar" to 4,
        "four" to 4, "panch" to 5, "paanch" to 5, "five" to 5, "chay" to 6, "chhe" to 6, "six" to 6, "saat" to 7, "seven" to 7, "aath" to 8,
        "eight" to 8, "nau" to 9, "nine" to 9, "das" to 10, "dus" to 10, "ten" to 10)

    private fun number(w: String?): Int? = w?.toIntOrNull() ?: small[w]

    private fun dayNumber(w: String?): Int? = w?.let { Regex("""^(\d{1,2})(?:st|nd|rd|th)?$""").find(it) }?.groupValues?.get(1)?.toInt()?.takeIf { it in 1..31 }

    /**
     * A misspelt word one letter off (or two swapped) from a known form, from the same first letter: "dikhaoo", "kharhca".
     * Not an everyday word ("kamaal" is not "kamai"), nor "jitni" (as many as) for "kitni".
     */
    private fun fuzzy(w: String): String? {
        if (w.length < 5 || w.any { !it.isLetter() } || Spell.isEveryday(w)) return null
        fun swapped(a: String, b: String) = a.length == b.length && a.indices.count { a[it] != b[it] } == 2 && a.toList().sorted() == b.toList().sorted()
        return forms.entries.filter { (k, _) -> k.length >= 5 && k[0] == w[0] && kotlin.math.abs(k.length - w.length) <= 1 && (Normalizer.distance(w, k) <= 1 || swapped(w, k)) }
            .map { it.value }.distinct().singleOrNull()
    }

    // ---------------------------------------------------------------- small helpers

    private fun words(name: String) = name.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotBlank() }

    private fun strings(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> it.optString(i).trim() }.filter { s -> s.isNotBlank() } }.orEmpty()

    private fun list(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()

    /** The totals tool's groups by type, as (type, total). */
    private fun groups(t: JSONObject) = list(t.optJSONArray("groups")).map { it.optString("name") to it.optDouble("total") }

    private fun cap(w: String) = w.replaceFirstChar { it.uppercase() }

    private fun low(w: String) = w.replaceFirstChar { it.lowercase() }

    private fun or(names: List<String>) = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString(", ") + " or " + names.last()

    private fun num(v: Double) = if (v == Math.floor(v) && !v.isInfinite()) String.format(Locale.US, "%,d", v.toLong()) else String.format(Locale.US, "%,.2f", v)

    private fun money(v: Double, currency: String) = num(v) + if (currency.isBlank()) "" else " $currency"

    private fun cal(ms: Long): Calendar = Calendar.getInstance().apply {
        timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    private fun day(c: Calendar): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)

    private fun parse(d: String): Calendar? = runCatching { cal(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(d)!!.time) }.getOrNull()
}
