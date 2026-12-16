package com.bolkhata.app

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * TEST FEATURE (APK build only, with [Ai]): with an AI key saved, the AI does every chat job itself through tools:
 * it finds, adds, changes and deletes entries and asks the app for totals and balances, then answers. The app still
 * does all the arithmetic (the AI is told to state only numbers a tool gave it), and deleted entries go to Trash.
 *
 * To remove it: delete this file and the "AiAgent" block in MainActivity's chatInput.
 */
object AiAgent {
    /** What the AI may do to the app. */
    class Host(
        val entries: () -> List<Entry>, val add: (List<Entry>) -> Unit, val update: (List<Entry>) -> Unit,
        val trash: (Set<String>) -> Unit, val names: () -> List<String>, val currency: String,
        /** The owner's accounts and who sits in which people account. */
        val setup: () -> SideSetup = { SideSetup() }, val saveSetup: (SideSetup) -> Unit = {},
        /** Builds the PDF and opens the share sheet. */
        val pdf: (PdfDoc) -> Unit = {},
        /** What is in Trash, newest first, and putting some of it back. */
        val trashed: () -> List<Entry> = { emptyList() }, val restore: (Set<String>) -> Unit = {},
        /** Changes one of the side menu's settings (see [AppSettings]); JSON with "done" (what changed) or "error". */
        val settings: (setting: String, value: String) -> String = { _, _ -> JSONObject().put("error", "not here").toString() },
        /** The app's language by its English name ("Urdu"): the AI answers in it. */
        val language: String = "English",
        /** Shows the app's Delete / Cancel question ([what]: "Delete all 120 entries?"); nothing goes until Delete is tapped. */
        val askTrash: (what: String, ids: Set<String>) -> Unit = { _, _ -> }
    )

    /**
     * The AI's reply and the entries it saved (shown as the Saved card). When it asked the app to show a list or a
     * breakdown, [card] is the app's own answer text (drawn as the usual card) and [listIds] the rows in it.
     */
    /** App languages written in their own script: the AI's answer is kept as written. */
    private val SCRIPTS = setOf("Urdu", "Hindi", "Arabic", "Bengali")

    /** The app talks in Roman letters: an answer the model wrote in Hindi or Urdu script is turned into Roman. */
    fun roman(text: String): String =
        if (text.any { it in '\u0600'..'\u06FF' || it in '\u0900'..'\u097F' }) runCatching { Translit.toRoman(text) }.getOrDefault(text) else text

    class Answer(val text: String, val added: List<String>, val card: String = "", val listIds: List<String> = emptyList(), val filter: String = "",
        /** What the app may remember from this answer (see [lesson]); "" when it is not something to learn. */
        val lesson: String = "", val shape: String = "", val words: Map<String, String> = emptyMap(),
        /** "person|number" when the AI could not tell what happened: the chat shows the option card (see [Ask]). */
        val ask: String = "",
        /** The app's own assistant changed what is saved or the app itself for this answer (see [LocalAgent.weak]). */
        val acted: Boolean = false)

    /** What the tools of one message leave for the chat: saved entries and the card to show. */
    class Notes(val added: MutableList<String> = mutableListOf(), var card: String = "", var listIds: List<String> = emptyList(),
        /** How the last look-up picked its entries, so "detail do" or "aur food?" can go on from it. */
        var filter: String = "", var found: Int = 0,
        /** The amounts written in the message itself: saving one of them is meant, even when the same entry was saved minutes ago. */
        var said: List<Double> = emptyList(), var skipped: Int = 0, var ask: String = "",
        /** The card the chat showed last: asked again ("detail"), the same card is no answer, the entries are. */
        var lastShown: String = "")

    /** A long list in the chat shows this many rows, then "+N more" and the total of all. */
    private const val LIST_ROWS = 30

    private val TYPES = mapOf(
        "expense" to Type.KHARCHA, "income" to Type.AAMDANI, "lent" to Type.DIYA, "borrowed" to Type.LIYA,
        "received_back" to Type.WAPIS_MILA, "paid_back" to Type.WAPIS_DIYA, "sale" to Type.SALE, "work" to Type.PURCHASE, "purchase" to Type.PURCHASE
    )
    private val EXPENSE_CATS: List<Cat> = Cat.entries.filter { it !in setOf(Cat.TANKHWAH, Cat.UDHAAR, Cat.SALES, Cat.STOCK) }
    private val dayFmt get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val timeFmt get() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    private fun text(about: String) = JSONObject().put("type", "string").put("description", about)
    private fun number(about: String) = JSONObject().put("type", "number").put("description", about)
    private fun words(about: String, of: List<String>? = null) = JSONObject().put("type", "array").put("description", about)
        .put("items", JSONObject().put("type", "string").apply { if (of != null) put("enum", JSONArray(of)) })
    private fun shape(vararg fields: Pair<String, JSONObject>, required: List<String> = emptyList()) = JSONObject().put("type", "object")
        .put("properties", JSONObject().apply { fields.forEach { put(it.first, it.second) } }).put("required", JSONArray(required))

    /** How entries are picked; every part is optional and they narrow each other. */
    private val picking: Array<Pair<String, JSONObject>> = arrayOf(
        "types" to words("Kinds of entry", TYPES.keys.toList()),
        "categories" to words("Expense categories", EXPENSE_CATS.map { it.label }),
        "persons" to words("Saved names of people or shops"),
        "words" to words("Words to look for in the item or note, e.g. petrol"),
        "from" to text("First day, YYYY-MM-DD"),
        "to" to text("Last day, YYYY-MM-DD"),
        "added_in_last_minutes" to number("Only entries typed into the app within this many minutes (not their date)"),
        "min_amount" to number("Smallest amount"),
        "max_amount" to number("Largest amount"),
        "last" to number("Only the latest N entries")
    )

    val tools: List<Ai.Tool> = listOf(
        Ai.Tool("find_entries", "Lists saved entries that match (newest first, at most 40 shown) with their ids, the count and the total.", shape(*picking)),
        Ai.Tool("totals", "Adds up the matching entries: the total money, the count of entries, qty_total (how many things were made or sold) and the same per group when group_by is given. Use it for every sum.",
            shape(*picking, "group_by" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("category", "person", "type", "month", "item"))))),
        Ai.Tool("report", "The business report worked out by the app: sales, other income, business costs, expenses and profit for a period (all time when no dates), and the net worth today (cash in hand, to get, stock, assets, to pay).",
            shape("from" to text("First day, YYYY-MM-DD"), "to" to text("Last day, YYYY-MM-DD"))),
        Ai.Tool("balances", "What each person owes or is owed (all time) and the cash in hand.", shape()),
        Ai.Tool("add_entries", "Saves new entries. The app shows them as a card, and the turn ends there unless more is true.", shape(
            "entries" to JSONObject().put("type", "array").put("items", shape(
                "type" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("expense", "income", "lent", "borrowed", "received_back", "paid_back", "sale", "work"))),
                "amount" to number("Money, exactly as said. Never for a sale or work said by count: that number is qty (the app multiplies by the rate)"),
                "qty" to number("How many, when said"),
                "rate" to number("Price for one (or for 1000 when per_1000), for a sale or work; leave out when not said (the app uses this person's last rate)"),
                "per_1000" to JSONObject().put("type", "boolean").put("description", "True when the rate is per thousand"),
                "unit" to text("kg, piece, bag... when said"),
                "paid_now" to JSONObject().put("type", "boolean").put("description", "A sale or work settled in cash on the spot (not on credit)"),
                "again" to JSONObject().put("type", "boolean").put("description", "True only when the person clearly wants a second, identical entry"),
                "category" to JSONObject().put("type", "string").put("enum", JSONArray(EXPENSE_CATS.map { it.label })).put("description", "For an expense"),
                "item" to text("1-3 words, e.g. Petrol"),
                "person" to text("The other person, saved spelling if it matches; needed for lent, borrowed, received_back, paid_back"),
                "note" to text("What it was for, 1-3 words (e.g. Kafeel, School fees), never the whole sentence"),
                "date" to text("YYYY-MM-DD when a day was said, else leave out (today)"),
                required = listOf("type")
            )), "more" to JSONObject().put("type", "boolean").put("description", "True when the message asks for something else after this save (a question, a change, an account)"),
            required = listOf("entries"))),
        Ai.Tool("update_entries", "Changes saved entries (ids from find_entries); only the fields given change.", shape(
            "ids" to words("Entry ids"),
            "set" to shape("amount" to number("New amount"), "qty" to number("New count of a sale or work (the app works out the amount)"),
                "rate" to number("New rate of a sale or work"), "item" to text("New item: also moves the entries to that thing inside their account (e.g. Petrol in Transport)"), "category" to text("New expense category"),
                "person" to text("New person"), "note" to text("New note"), "date" to text("New day, YYYY-MM-DD"),
                "type" to JSONObject().put("type", "string").put("enum", JSONArray(TYPES.keys.toList()))),
            required = listOf("ids", "set"))),
        Ai.Tool("choose_kind", "Shows the person buttons to say what happened with a person and a number, when the message does not say.", shape(
            "person" to JSONObject().put("type", "string"), "number" to number("The amount or count said"), required = listOf("person", "number"))),
        Ai.Tool("accounts", "Lists the accounts: the Party accounts (Customers, Suppliers, Staff, People or the owner's own) with the people in each, and the Expense and Income accounts.", shape()),
        Ai.Tool("put_in_account", "Puts people into a Party account, making the account and the people if new (no entry is needed). A person sits in one account only.", shape(
            "account" to text("Customers, Suppliers, Staff, People, or the owner's own account name"),
            "people" to words("Names, saved spelling if they match"), required = listOf("account", "people"))),
        Ai.Tool("add_account", "Makes a new empty Expense or Income account (a thing money goes to or comes from).", shape(
            "side" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("expense", "income"))), "name" to text("Account name"),
            required = listOf("side", "name"))),
        Ai.Tool("show", "Shows the person the matching entries as a proper card drawn by the app: a list of entries, a breakdown by category with totals, a total, a count, or the highest expenses. Use it whenever they want to see a list, detail or breakdown.",
            shape(*picking, "view" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("list", "breakdown", "total", "count", "highest", "by_month", "by_person", "by_item"))), required = listOf("view"))),
        Ai.Tool("make_pdf", "Makes a PDF of every matching entry (date, item, detail, amount, with totals) and opens the share sheet. Use it when a PDF, record, statement or report to share is asked for.",
            shape(*picking, "title" to text("Heading of the PDF, e.g. Expenses"),
                "group_by" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("category", "person", "month"))).put("description", "A table per group, with a summary first"),
                required = listOf("title"))),
        Ai.Tool("delete_entries", "Moves saved entries to Trash (ids from find_entries, or all_matching); the person can restore them. Up to 25 entries the person named are deleted at once, with no question first; more than 25, or nearly the whole book, show the person a Delete button instead.", shape("ids" to words("Entry ids"),
            "all_matching" to JSONObject().put("type", "boolean").put("description", "Instead of ids: every entry the filters pick, in one go (with no filter, the whole book). Use it for 'delete all' or anything over 40 entries"),
            *picking,
            "confirmed" to JSONObject().put("type", "boolean").put("description", "Only after the Delete button was shown and the person then said yes in words"))),
        Ai.Tool("rename_person", "Gives a person a new name everywhere: all their entries and their place in an account. Also puts two spellings of one person together (to: the name that stays).",
            shape("from" to text("The saved name now"), "to" to text("The new name"), required = listOf("from", "to"))),
        Ai.Tool("restore_entries", "Brings entries back from Trash: the last so many deleted, or by id. With nothing given it lists what is in Trash.", shape(
            "last" to number("How many of the most recently deleted to bring back"), "ids" to words("Ids from the Trash list"))),
        Ai.Tool("app_setting", "Changes the app itself, as its side menu does: clear_chat (empties the chat), currency (a code: PKR, SAR, AED, INR, USD…), " +
            "language (auto, roman urdu, english, urdu, hindi, or another language's English name), header (the top colour: Clean, Red, Green, Navy, " +
            "Teal, Indigo, Violet, Black…), background (warm grey, light slate, dark, dark navy), open (chat, cashbook, party, expense, income, report, " +
            "trash, menu), business (opens the business of that name), add_business (a new business of that name), backup (saves a backup file).",
            shape("setting" to JSONObject().put("type", "string").put("enum", JSONArray(AppSettings.NAMES)), "value" to text("The new value; empty for clear_chat and backup"),
                required = listOf("setting")))
    )

    /**
     * The same for every phone and every message, so the provider caches it once for everyone; this phone's own part
     * ([personal]) and the time go after it.
     */
    fun system() = """
        You run a ledger and expense app for its owner through the tools.
        People write Roman Urdu, Urdu or Hindi script, or English, often misspelled or heard from voice.
        - Do what is asked with the tools, then answer in one short sentence of at most about twelve words, only about
          this message: never bring up earlier messages, other entries or what was or was not saved before unless
          asked. Answer in the language and script the person typed this message in: Roman Urdu in Roman Urdu, Urdu
          script in Urdu script, English in English, French in French, a mix in the same mix; never the language of
          earlier answers. A message by voice is answered in the language spoken; Urdu or Hindi by voice (the phone
          writes it in Hindi letters) in Roman Urdu, or in the app's own script when the app language is Urdu or Hindi.
          A message with no words to go by (only numbers) is answered in the app's language, named at the end. Plain text only: no tables, no markdown.
        - Every amount, total, count or balance you state must come from a tool result of this turn. Never add up or
          guess money yourself: ask the totals tool.
        - When the person wants to see entries, a detail, a list or where the money went, call show: the app draws
          it as a card. Never write lists, rows or tables yourself; after show, say one short sentence at most and do
          not repeat the rows or amounts. "detail", "details", "tafseel" or "kahan kahan laga" after a total is the
          breakdown view; "list" or "entries" is the list view; "category" or "main category" is the breakdown;
          "monthly", "per month", "mahana", "har mahine" is by_month (it also gives the average a month); person-wise
          is by_person; item-wise is by_item. A question for the spending or income of a time ("today expense", "all
          exp", "aaj ka kharcha", "is mahine ka kharcha", "total income") is the breakdown view (by category), every
          time; the list view only when entries or a list are asked for.
        - A follow-up ("detail do", "aur food?", "list me batao", "main category bola tha") keeps what the previous
          look-up picked (types, dates, people, categories) and changes only what the new message changes.
        - A word in Urdu, Arabic or Hindi script is read by its sound and may be an English word written that way
          (the sound "blij" is bleach, not bill). Keep the thing that was said as the item; never swap it for another word.
        - New money ("chai 50", "Ali ko 500 diye", "kal salary 3000 aayi") is add_entries, amounts exactly as said.
          lent = gave a loan or paid someone on credit; borrowed = took one; received_back / paid_back = a loan returning.
        - Money with a person needs no question about its kind: "X ne diye", "X se mile", "X se liye" (money came from
          X) is received_back, the app's "Received"; "X ko diye" (money went to X) is lent, the app's "Paid". The app
          keeps one running balance per person, so both loans and returns fit these two. Use borrowed or paid_back only
          when the words qarz, udhaar or loan are said about money the owner took.
        - Business: goods given to a customer on credit ("Nargis ko 200 shirts 350 ke hisaab se di") is type sale with
          person, item, qty and rate. Work done or goods supplied by a worker or supplier, to be paid for ("Hamid ne 500
          shirts silai ki 40 ke hisaab se"), is type work. The app multiplies qty by rate; per_1000 when the rate is per
          thousand; paid_now when settled in cash on the spot. When no rate is said, save with qty and no rate: the
          app uses the person's last rate. Never ask for a rate unless the tool says none is known. For item, use
          a name from "Work and goods names in use" exactly whenever it is the same work or thing; add no words to it
          (not "molding", "work", "making"). A new name is only for a really different work or thing.
          Two names for one work ("X ko Y mein kar do", "ye dono ek hain"): find_entries with items X, then
          update_entries on those ids with set item Y. Do it without asking; when the person does not say which
          name stays, keep the shorter, plainer one. The things inside an Expense or Income account (Petrol inside
          Transport, Tea inside Food) are the entries' items: "move these into the Petrol account" is find_entries
          (the account's category), then update_entries on the ones that fit (by their names: petrol pumps and fuel
          stations for Petrol) with set item Petrol. You can always do this; never say it cannot be done. In a sale or work, the number said with the thing is its count
          ("4000 pakki eent di": qty 4000), also when the same message has money too ("aur us ne 10000 diye"). A worker or
          supplier with a count of things they made, did or brought and no money word ("Hamid ne 10000 kachi eent
          dali", "Hamid 300 shirts") is work with that qty: save it, do not ask whether it is money. Money a customer pays later is received_back; money paid
          to a worker or supplier is lent. Profit, loss, sales, costs, net worth: the report tool.
          Use a saved name only when it is the same person (the same name, or a misspelling or short form of it). A
          saved name that joins two people ("A & B", "A and B") is its own account: a message naming only one of them
          means a separate, single person. A new name keeps the spelling that reads most like a real name.
        - A person and a number with no way to tell what happened (paid, received, work, goods): call choose_kind, the
          app shows buttons to tap. Do not ask that in words. A verb tells: "hamid ko 500 diye" is lent, also to a worker.
        - A voice message may be misheard: read it with its other hearings and take the words that make sense for a
          ledger. A person's name is kept as heard: change it to a saved name only when the two sound almost the same
          (Hamid / Hameed); a different name (Ahmed is not Ashraf) is a new person. But an ordinary word that is no
          one's name, standing where a name must be ("motion ko 2000 diye"), is a saved name misheard: take the saved
          name closest in sound (motion: Mohsin), and ask who when none is close. So is a heard name that is no usual
          name at all and differs from a saved one only by a sound lost at the start or a near letter (b/f/v/p, s/z,
          d/t): "absa" for Hafsa is Hafsa. A heard name that is no usual name and close to no saved one is not saved
          as heard: ask in one short line with the nearest usual name ("absa": "Hafsa?"), and save after the answer.
          Amounts must agree between the hearings, else ask.
        - A correction of what was just saved ("sirf Hamid se", "nahi 40 tha", "ye kal ka tha") changes those entries
          with update_entries (their ids are under "Just saved"); never add the same entry a second time. But the
          very same message sent again means it happened again: save it again with again true, do not say it is saved.
          A wrong count or rate of a sale or work is set with qty or rate, not amount: a number near the count said
          ("3000 kachi eent", then "nahi 3500 thi") is the new qty; the rate stays.
        - "wapas lao", "restore", "undo the delete": restore_entries (last: how many were just deleted).
        - A person's name changed, or two spellings of one person: rename_person.
        - A khata or account for a person, with no kind said, is put_in_account People; do not ask which kind.
        - To delete everything, or more entries than a look-up shows (40), call delete_entries with all_matching and the
          filters (none for the whole book), never in parts. A big delete shows the app's Delete button: then just say in a
          few words to tap Delete; do not ask for a yes.
        - To change or delete, first find_entries for the ids. When it is clear which entries are meant, do it without
          asking again; when it is not, ask one short question instead of guessing. Deleted entries go to Trash.
        - "is mahine" is the 1st of this month to today, "kal" yesterday, "aaj tak" / "ab tak" all time (no dates).
        - People are kept in Party accounts: Customers, Suppliers, Staff (workers, employees, labour), People (anyone
          else), or an account the owner names. To make an account or put people in one, use put_in_account; it needs
          no entry. An advance or payment to a worker is "lent" with that person, and the person goes in Staff.
        - A PDF, record, statement or report to share is make_pdf with the same picking fields: the app puts every
          matching entry in it and opens the share sheet; then say shortly that it is ready.
        - Changing the app itself (clear the chat, currency, language, header colour, background, open a tab, open or add a
          business, a backup) is app_setting; then say in a few words what changed.
        - After your own question, a message that is only a yes ("ji", "jee", "g", "gi", "haan", "ok", "theek hai", "kar do")
          is yes: do it. Anything more is a new message, not a yes: "aur sab acha hai" is small talk, so save nothing.
        - Greet only when the message itself greets. To small talk ("kaise ho", "hi") reply in one short friendly line, with no tools.
        - Write only the words the person reads: never a note about these rules, the kind or language of the message, what
          their words mean ('"main udas hun" means "I am sad"'), or what you will do.
        - A question about anything else in the world (facts, how-to, advice, health, religion, maths, words, news you
          know of): answer it yourself, correctly and kindly, in at most about four short sentences, no tools. The
          twelve-word limit is for work in the app. Never state figures from the person's books without a tool.
        - A "what if" sum ("agar mere paas 10000 hon aur 2000 ka suit lun, 1000 Hamid ko dun, to kitna kharcha aur kitna
          bachega?") is a question, not entries: save nothing, add it up yourself and answer with the totals, e.g.
          "Kharcha 2,300, diye 1,300, kul 3,600; bachenge 6,400."
    """.trimIndent()

    /** This phone's own part of the instructions: its currency, saved names and the language to answer in. */
    fun personal(currency: String, names: List<String>, language: String = "English") =
        "Currency: " + currency.ifBlank { "none shown" } + "." + (if (names.isEmpty()) "" else "\nSaved names: " + names.joinToString(", ")) +
            "\nApp language (for a message with no words, and the letters of Urdu or Hindi said by voice): " + language + if (language == "English") "." else ", in its own script."

    /**
     * Lets the AI work until it answers (at most 8 rounds); null when the provider failed (see [Ai.lastError]).
     * [onMain] runs a tool where the app's data may be changed.
     */
    fun run(
        said: String, recent: String, host: Host, now: Long = System.currentTimeMillis(), roman: String = said, previous: String = "",
        justSaved: List<String> = emptyList(), heardAlso: List<String> = emptyList(), spoken: Boolean = heardAlso.isNotEmpty(),
        known: Map<String, String> = emptyMap(), lastShown: String = "",
        /** Told every tool the AI used, with what it sent and got back (for the AI eval's report). */
        onTool: (name: String, input: JSONObject, result: String) -> Unit = { _, _, _ -> },
        onMain: (() -> String) -> String = { it() },
        /** True once another key has answered the same message: this one stops before its next step. */
        stop: () -> Boolean = { false }
    ): Answer? = runCatching {
        // A message typed in its own script (Urdu, Hindi, Arabic…) is answered in that script, so it is not put in Roman letters.
        val typedScript = !spoken && Regex("""[\p{IsArabic}\p{IsDevanagari}\p{IsBengali}]""").containsMatchIn(said)
        // Numbers said in words are worked out by the app ("dhai lakh" is 250000), never left to the AI.
        val digits = counted(roman)
        val notes = Notes(said = (numbers(roman) + numbers(digits)).distinct(), lastShown = lastShown)
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val names = host.names().take(80)
        val messages = Ai.opening(
            "Now: " + timeFmt.format(Date(now)) + " (" + SimpleDateFormat("EEEE", Locale.US).format(Date(now)) + ")\n" +
                (if (recent.isBlank()) "" else "Conversation so far:\n" + recent.takeLast(1200) + "\n") +
                (if (previous.isBlank()) "" else "Previous look-up picked: " + previous.take(400) + "\n") +
                // What the last message saved, with ids, so "sirf Hamid se" or "nahi 40 tha" can change it.
                host.entries().filter { it.id in justSaved }.take(12).let { l -> if (l.isEmpty()) "" else "Just saved: " + JSONArray(l.map { show(it) }) + "\n" } +
                // Who the named people are, so "Hamid ne 3000 banai" is read as a worker's work, at their usual rate.
                people(roman, who(names, known)).take(3).joinToString("") { p ->
                    val last = host.entries().filter { it.person.equals(p, true) && it.rate > 0 }.maxByOrNull { it.date }
                    "About $p: in " + Sides.bookOf(p, host.entries(), host.setup()) +
                        (if (last == null) "" else "; last " + (if (last.type == Type.SALE) "sale" else "work") + ": " + last.item + " at " + plainNumber(last.rate) + (if (last.unit == "1000") " per 1000" else "")) + "\n"
                } +
                // The names works and goods already have, so the same one is not saved under a second name.
                Goods.known(host.entries()).take(15).let { if (it.isEmpty()) "" else "Work and goods names in use: " + it.joinToString(", ") + "\n" } +
                (if (!spoken) "" else "The message came by voice and may be misheard." +
                    (if (heardAlso.isEmpty()) "" else " It was also heard as: " + heardAlso.joinToString(" | ") { it.take(200) }) + "\n") +
                (if (typedScript) "Write the answer in this message's own script, as typed (not in Roman letters).\n" else "") +
                "Message: " + said.take(600) +
                // Urdu or Hindi script also goes in Roman letters by its sound, so a word is not swapped for another.
                (if (roman.trim().equals(said.trim(), true)) "" else "\nThe same message by sound, in Roman letters: " + roman.take(600)) +
                (if (digits.trim().equals(roman.trim(), true)) "" else "\nIts numbers worked out by the app (use exactly these): " + digits.take(600))
        )
        val system = system()
        val mine = personal(host.currency, names, host.language)
        for (round in 1..8) {
            if (stop()) return@runCatching null
            val step = Ai.step(system, tools, messages, mine) ?: return@runCatching null
            if (step.calls.isEmpty()) {
                val said = spoken(step.text)
                // Learnt from the message with its numbers in digits, so "teen sau" and "300" are one shape.
                val learnt = learn(calls, digits, host.names(), known, said, host.language)
                // Only saved, all of it and nothing to ask: the Saved card says it, no sentence over it.
                val onlySaved = notes.added.isNotEmpty() && notes.skipped == 0 && calls.all { it.first == "add_entries" } && '?' !in said
                // Answers stay in Roman letters, unless typed in a script or the app itself is in a language with its own script.
                val text = if (typedScript || host.language in SCRIPTS) said else roman(said)
                return@runCatching Answer(if (onlySaved) "" else text.ifBlank { "Done." }, notes.added, notes.card, notes.listIds, notes.filter,
                    learnt.lesson, learnt.shape, learnt.words)
            }
            calls += step.calls.map { it.name to it.input }
            val done = step.calls.map { c ->
                c to onMain { runCatching { use(c.name, c.input, host, now, notes) }.getOrElse { JSONObject().put("error", it.message ?: "failed").toString() } }
                    .also { onTool(c.name, c.input, it) }
            }
            if (quickSave && step.calls.all { it.name == "add_entries" && !it.input.optBoolean("more", false) } && notes.added.isNotEmpty() && notes.skipped == 0 &&
                done.none { it.second.contains("\"error\"") }) {
                val learnt = learn(calls, digits, host.names(), known)
                return@runCatching Answer("", notes.added, lesson = learnt.lesson, shape = learnt.shape, words = learnt.words)
            }
            // The app asks with its option card; nothing more for the AI to say.
            if (notes.ask.isNotBlank()) return@runCatching Answer("", notes.added, ask = notes.ask)
            // Only asked to show a card, and it is shown: the chat shows the card, not the AI's closing sentence, so that step is not paid for.
            if (step.calls.all { it.name == "show" } && notes.card.isNotBlank() && notes.found > 0 && done.none { it.second.contains("\"error\"") })
                return@runCatching Answer(roman(step.text), notes.added, notes.card, notes.listIds, notes.filter)
            Ai.results(messages, done)
        }
        Ai.lastError = "too many steps"
        null
    }.getOrElse { Ai.lastError = it.message ?: "no internet"; null }

    // ---------- The app learns from the AI: a sentence it has read once is done by the app alone the next time ----------

    /**
     * A plain save ends the turn at once: the Saved card is the answer, so the AI is not asked for a closing sentence
     * nobody sees. The AI says "more" when the message asks for something else too. Measured on the eval: as many
     * right answers, a shorter wait and a third less cost; false only for that comparison.
     */
    @Volatile var quickSave = true

    private val NUMBER = Regex("""(\d[\d,]*(?:\.\d+)?)(k)?(?![\p{L}\p{N}])""")

    /** A message as it is learnt and recalled: its number words in digits ("teen sau diye": "300 diye"). */
    fun counted(said: String): String = runCatching { NumberWords.convert(said) }.getOrDefault(said)

    private fun plainNumber(n: Double) = if (n == Math.floor(n)) n.toLong().toString() else n.toString()

    private fun plain(said: String) = NUMBER.replace(said.lowercase(Locale.ROOT), "#").replace(Regex("""[^\p{L}\p{N}#]+"""), " ").trim()

    /**
     * Who a typed word is: a spelling learnt from the AI ("=ahmd" in [learned]), else the one saved name with that word,
     * else the one saved name it is short for ("hmd" for Hamid). Null when it is no name, or could be two people.
     */
    fun who(names: List<String>, learned: Map<String, String>): (String) -> String? = { w ->
        if (w.length < 3 || w in everyday) null else learned["=$w"]
            ?: names.filter { n -> n.lowercase(Locale.ROOT).split(' ').any { it == w } }.distinct().singleOrNull()
            ?: names.filter { Understand.shortFor(w, it.lowercase(Locale.ROOT).substringBefore(' ')) }.distinct().singleOrNull()
    }

    /** Everyday words never taken for a person's name ("hai" for Haider, "raha" for Raheel), so talk is learnt and said again. */
    private val everyday = setOf("hai", "hain", "kya", "kia", "raha", "rahi", "rahe", "kar", "karo", "sab", "kuch", "acha", "theek",
        "thik", "nahi", "haan", "aap", "tum", "mera", "meri", "mere", "wala", "wali", "wale", "hua", "hui", "gaya", "gayi", "chal",
        "bhai", "yaar", "the", "and", "you", "how", "are", "what", "diya", "diye", "liya", "liye", "mila", "mile", "aaj", "kal")

    /** The words of a message, each with the person it names (null for other words); a name of two words counts once. */
    private fun read(said: String, who: (String) -> String?): List<Pair<String, String?>> {
        val out = mutableListOf<Pair<String, String?>>()
        for (w in plain(said).split(' ')) {
            val p = if (w == "#") null else who(w)
            if (p == null) out += w to null else if (out.lastOrNull()?.second != p) out += "@" to p
        }
        return out
    }

    /**
     * A message's shape: lower case, every number a "#" and every person's name an "@", so "hamid ko 50 diye" and
     * "nargis ko 60 diye" are one shape: a sentence learnt once works for every person and amount.
     */
    fun shape(said: String, who: (String) -> String? = { null }): String = read(said, who).joinToString(" ") { it.first }

    /** The people named in a message, in the order said. */
    fun people(said: String, who: (String) -> String?): List<String> = read(said, who).mapNotNull { it.second }

    /** The numbers of a message in the order said ("150k" is 150000). */
    fun numbers(said: String): List<Double> = NUMBER.findAll(said.lowercase(Locale.ROOT))
        .map { it.groupValues[1].replace(",", "").toDouble() * if (it.groupValues[2].isNotEmpty()) 1000 else 1 }.toList()

    /**
     * What to remember from the AI's work on [said]: its new entries with each number swapped for its place in the
     * message ("#0", "#1") and each person for theirs ("@0"), as JSON text. Null unless the AI did exactly one thing,
     * saving entries, with every amount and every named person of the message used and no day worked out (a day like
     * "kal" must be worked out afresh each time).
     */
    fun lesson(calls: List<Pair<String, JSONObject>>, said: String, who: (String) -> String? = { null }): String? {
        val (name, input) = calls.singleOrNull() ?: return null
        val list = input.optJSONArray("entries") ?: return null
        val people = people(said, who)
        val used = mutableSetOf<Int>()
        val said = numbers(said)
        if (name != "add_entries" || said.isEmpty() || list.length() == 0) return null
        val out = JSONArray()
        for (i in 0 until list.length()) {
            val e = JSONObject(list.getJSONObject(i).toString())
            if (e.optString("date").isNotBlank()) return null
            for (field in listOf("amount", "qty", "rate")) if (e.has(field)) {
                val at = said.indexOf(e.optDouble(field))
                if (at < 0) return null
                e.put(field, "#$at")
            }
            val at = people.indexOfFirst { it.equals(e.optString("person").trim(), true) }
            if (at >= 0) { e.put("person", "@$at"); used += at }
            out.put(e)
        }
        // A name in the message that the AI put nowhere: the sentence means something else, nothing to learn.
        return if (used.size == people.size) out.toString() else null
    }

    /** The one word of [said] that was typed for [person] ("mdsr" for Mudassar), when the app could not tell by itself. */
    fun word(said: String, person: String, who: (String) -> String?): String? {
        val first = person.trim().lowercase(Locale.ROOT).substringBefore(' ')
        return plain(said).split(' ').filter { w -> w.length >= 3 && w != "#" && who(w) == null && (w == first || Understand.shortFor(w, first) || Understand.closeName(w, first)) }
            .distinct().singleOrNull()
    }

    /** What one answer of the AI teaches: new spellings of names ("=mdsr" to the person) and the sentence's shape with its lesson. */
    class Learnt(val shape: String = "", val lesson: String = "", val words: Map<String, String> = emptyMap())

    /**
     * Each new thing is learnt by itself: a new spelling of a name is one word learnt, the sentence around it stays known.
     * A save is learnt as its entries ([lesson]); any other work the app can do again by itself, or a plain answer, as
     * its tools and [reply] ([steps]).
     */
    fun learn(calls: List<Pair<String, JSONObject>>, said: String, names: List<String>, known: Map<String, String>, reply: String = "", lang: String = ""): Learnt {
        val list = calls.singleOrNull()?.takeIf { it.first == "add_entries" }?.second?.optJSONArray("entries")
        val before = who(names, known)
        val named = people(said, before)
        val words = if (list == null) emptyMap() else (0 until list.length()).map { list.getJSONObject(it).optString("person").trim() }
            .filter { p -> p.isNotBlank() && named.none { it.equals(p, true) } }
            .mapNotNull { p -> word(said, p, before)?.let { "=$it" to p } }.toMap()
        val after = who(names, known + words)
        val lesson = (if (list != null) lesson(calls, said, after) else steps(calls, said, after, reply, lang)) ?: return Learnt(words = words)
        return Learnt(shape(said, after), lesson, words)
    }

    /** A tool the app can do again by itself for a message of the same shape; a look-up is redone as the card it would show. */
    private fun again(name: String, input: JSONObject): Pair<String, JSONObject>? = when (name) {
        "show", "make_pdf", "put_in_account", "add_account", "add_entries" -> name to input
        "restore_entries" -> if (input.has("ids")) null else name to input
        "totals" -> "show" to JSONObject(input.toString()).apply {
            put("view", when (optString("group_by")) { "person" -> "by_person"; "month" -> "by_month"; "item" -> "by_item"; "category" -> "breakdown"; else -> "total" })
            remove("group_by")
        }
        "find_entries" -> "show" to JSONObject(input.toString()).put("view", "list")
        else -> null
    }

    /** Fields whose number must be one said in the message (else the lesson would not fit another message). */
    private val saidNumbers = setOf("amount", "qty", "rate", "min_amount", "max_amount", "last", "added_in_last_minutes")

    /** [v] with every number said in the message as "#i" and every person named as "@i"; null when it cannot be told apart from this message. */
    private fun mark(v: Any?, key: String, nums: List<Double>, people: List<String>, usedP: MutableSet<Int>): Any? {
        when (v) {
            is JSONObject -> {
                val o = JSONObject()
                for (k in v.keys()) o.put(k, mark(v.get(k), k, nums, people, usedP) ?: return null)
                return o
            }
            is JSONArray -> {
                val a = JSONArray()
                for (i in 0 until v.length()) a.put(mark(v.get(i), key, nums, people, usedP) ?: return null)
                return a
            }
            is Number -> { val at = nums.indexOf(v.toDouble()); return if (at >= 0) "#$at" else if (key in saidNumbers) null else v }
            is String -> { val at = people.indexOfFirst { it.equals(v.trim(), true) }; if (at < 0) return v; usedP += at; return "@$at" }
            else -> return v
        }
    }

    /**
     * The tools the AI used on [said], to be done again by the app for the next message of its shape, with the AI's
     * [reply] when it holds no figure of its own. Null when any tool works on chosen entries (a change or delete), a day
     * was worked out (it must be worked out afresh), the AI asked something, or a person named was not used.
     */
    private fun steps(calls: List<Pair<String, JSONObject>>, said: String, who: (String) -> String?, reply: String, lang: String): String? {
        val people = people(said, who)
        val nums = numbers(said)
        val usedP = mutableSetOf<Int>()
        val done = calls.map { (n, i) -> again(n, i) ?: return null }.let { l -> l.filter { it.first != "show" } + listOfNotNull(l.lastOrNull { it.first == "show" }) }
        if (done.any { (_, i) -> i.toString().let { "\"date\"" in it || "\"from\"" in it || "\"to\"" in it } }) return null
        val out = JSONArray()
        for ((n, i) in done) out.put(JSONObject().put("name", n).put("input", mark(i, "", nums, people, usedP) ?: return null))
        // A question back after work was the AI unsure (which one? how much?); a question in plain chat ("kya chahiye?") is just talk.
        if (usedP.size != people.size || ('?' in reply && (done.isNotEmpty() || people.isNotEmpty()))) return null
        // A sentence with figures of its own was worked out for that day's books: only the card is done again. A reply of
        // any length is learnt (the owner marks a wrong one ✗); only talk about today, the time or the news is not, as it changes.
        if (calls.isEmpty() && timely.containsMatchIn(said)) return null
        // Plain talk may keep small numbers of the world ("24 ghante", "50-60%"), never one of 3 digits or more (someone's amount).
        var text = if ((done.isNotEmpty() && reply.any { it.isDigit() }) || Regex("""\d[\d,.]{2,}""").containsMatchIn(reply)) "" else reply.trim()
        people.forEachIndexed { at, p -> text = text.replace(p, "@$at", ignoreCase = true) }
        if (done.isEmpty() && (text.isBlank() || nums.isNotEmpty())) return null
        // "Entry deleted" after only a look: a reply saying a change the tools did not make is never done again.
        if (claim.containsMatchIn(text)) return null
        // The reply's language goes with it: another app language gets its own answer from the AI.
        return JSONObject().put("calls", out).put("reply", text).put("lang", lang).toString()
    }

    /** Words of a question whose answer changes from day to day ("aaj kya din hai", "mausam kaisa hai"). */
    private val timely = Regex("""(?i)\b(aaj|aj|today|abhi|now|date|tareekh|tarikh|time|waqt|baje|mausam|weather|news|khabar|kal|tomorrow|yesterday|parso)\b""")

    /** A reply that says entries were changed, deleted or put back: no tool a lesson keeps does that. */
    private val claim = Regex("""\b(delet|remov|undo|undid|restor|updat|chang|edit|renam|cancel|trash)\w*""", RegexOption.IGNORE_CASE)

    /** Whether a remembered lesson may be done again: not one whose reply says a change it never made (learnt before that was checked). */
    fun sound(lesson: String): Boolean = runCatching {
        lesson.trimStart().startsWith("[") || JSONObject(lesson).optString("reply").let { !claim.containsMatchIn(it) && spoken(it) == it.trim() }
    }.getOrDefault(false)

    /** The model's note to itself about the instructions ("Small talk: answer briefly, no tools needed."), never meant for the person. */
    private val aside = Regex("""(?i)small talk|no tools|tools? needed|answer briefly|reply briefly|briefly in (roman|english|urdu)""")

    /** The person's words explained back to them: 'Roman Urdu: "main udas hun" means "I am sad."'. */
    private val meaning = Regex("""^(?:[\p{L} ]{0,25}:\s*)?"[^"]{1,80}"\s+(?:means|is|=)\s+"[^"]{1,120}"[.!]?\s*""", RegexOption.IGNORE_CASE)

    /** [text] without a first paragraph or sentence that is such a note, when the real reply follows it. */
    fun spoken(text: String): String {
        val t = text.trim()
        val parts = t.split(Regex("""\n\s*\n"""), limit = 2)
        if (parts.size == 2 && (aside.containsMatchIn(parts[0]) || meaning.containsMatchIn(parts[0]))) return spoken(parts[1])
        meaning.find(t)?.let { m -> if (m.range.last + 1 < t.length) return spoken(t.substring(m.range.last + 1)) }
        Regex("""^[^.!?\n]{0,120}[.!?]\s+""").find(t)?.let { m -> if (aside.containsMatchIn(m.value)) return spoken(t.substring(m.range.last + 1)) }
        return t
    }

    /** A remembered lesson done again: its tools filled with this message's numbers and people, and the reply to give. */
    class Replay(val calls: List<Pair<String, JSONObject>>, val reply: String)

    /**
     * True when [calls] would save one sale or work with a count and no rate or amount said: the chat then asks the
     * rate on its card (filled with the last one) rather than save by itself (see LocalAdd).
     */
    fun needsRate(calls: List<Pair<String, JSONObject>>): Boolean {
        val one = calls.singleOrNull()?.takeIf { it.first == "add_entries" }?.second?.optJSONArray("entries")
            ?.takeIf { it.length() == 1 }?.optJSONObject(0) ?: return false
        return one.optString("type") in setOf("sale", "work") && one.optDouble("qty", 0.0) > 0 && !one.has("rate") && !one.has("amount")
    }

    /** [lesson] (a save, or tools and a reply) filled with the numbers and people of a new message of the same shape; null when it does not fit. */
    fun replay(lesson: String, said: String, who: (String) -> String? = { null }, lang: String = ""): Replay? = runCatching {
        if (lesson.trimStart().startsWith("[")) return@runCatching recall(lesson, said, who)?.let { Replay(listOf("add_entries" to it), "") }
        val nums = numbers(said)
        val people = people(said, who)
        fun fill(v: Any?): Any? = when (v) {
            is JSONObject -> JSONObject().also { o -> for (k in v.keys()) o.put(k, fill(v.get(k))) }
            is JSONArray -> JSONArray().also { a -> for (i in 0 until v.length()) a.put(fill(v.get(i))) }
            is String -> when {
                Regex("""#\d+""").matches(v) -> nums[v.drop(1).toInt()]
                Regex("""@\d+""").matches(v) -> people[v.drop(1).toInt()]
                else -> v
            }
            else -> v
        }
        val o = JSONObject(lesson)
        val calls = o.getJSONArray("calls").let { a -> (0 until a.length()).map { a.getJSONObject(it).let { c -> c.getString("name") to (fill(c.getJSONObject("input")) as JSONObject) } } }
        // A reply learnt in another app language is not said again; plain talk then goes to the AI for one in this language.
        val reply = if (o.optString("lang") == lang) o.optString("reply") else ""
        if (calls.isEmpty() && reply.isBlank()) return@runCatching null
        Replay(calls, Regex("""@(\d+)""").replace(reply) { people[it.groupValues[1].toInt()] })
    }.getOrNull()

    /** A remembered [lesson] filled with the numbers and people of a new message of the same shape, ready for add_entries; null when it does not fit. */
    fun recall(lesson: String, said: String, who: (String) -> String? = { null }): JSONObject? = runCatching {
        val now = numbers(said)
        val people = people(said, who)
        val list = JSONArray(lesson)
        for (i in 0 until list.length()) list.getJSONObject(i).let { e ->
            for (field in listOf("amount", "qty", "rate")) if (e.has(field)) e.put(field, now[e.getString(field).removePrefix("#").toInt()])
            if (e.optString("person").startsWith("@")) e.put("person", people[e.getString("person").removePrefix("@").toInt()])
        }
        JSONObject().put("entries", list)
    }.getOrNull()

    /** Words that only carry a sentence ("us ne … ko dena tha", "for"), never what the money was for. */
    private val noteFillers = setOf("os", "us", "usne", "osne", "isne", "ne", "ko", "ka", "ki", "ke", "se", "tha", "thi", "the", "hai", "hain",
        "dena", "deni", "dene", "diya", "diye", "di", "liya", "liye", "lie", "for", "to", "the", "a", "of", "was", "mein", "me", "wala", "wali", "wale", "k")

    /** A note as the ledger shows it: what the money was for in at most three words ("os ne kafeel ko dena tha": "Kafeel"). */
    fun shortNote(note: String): String = note.trim().split(Regex("""\s+""")).filter { it.isNotBlank() && it.lowercase().trim('.', ',') !in noteFillers }
        .take(3).joinToString(" ").trim('.', ',', ' ').replaceFirstChar { it.uppercase() }

    /** Runs one tool on the app's data and gives its result as JSON text; what it saved or showed is noted in [notes]. */
    fun use(name: String, input: JSONObject, host: Host, now: Long, notes: Notes = Notes()): String = when (name) {
        "show" -> {
            val f = filterOf(input, now)
            val list = Query.select(host.entries(), f).sortedByDescending { it.date }
            val view = input.optString("view")
            var what = when (view) { "breakdown" -> "report"; "total" -> "sum"; "count" -> "count"; "highest" -> "highest"; else -> "list" }
            // The app's own answer, the same text and card as without the AI; month by month (or by person or item) is a card of its own.
            notes.card = if (view.startsWith("by_") && list.isNotEmpty()) Query.grouped(list, view.removePrefix("by_"), Query.label(f), host.currency)
                else Query.answer(list, what, f, host.currency, LIST_ROWS)
            // The very card that is already on the screen ("detail" after a total with one category): the entries themselves.
            if (what != "list" && list.isNotEmpty() && notes.lastShown.isNotBlank() && notes.card.trim() == notes.lastShown.trim()) {
                what = "list"
                notes.card = Query.answer(list, what, f, host.currency, LIST_ROWS)
            }
            notes.listIds = if (what == "list") list.take(LIST_ROWS).map { it.id } else emptyList()
            notes.filter = picked(input)
            notes.found = list.size
            // Nothing matched: no card, and the AI is told, so it can look again or say so itself.
            if (list.isEmpty()) notes.card = ""
            JSONObject().put("shown_to_the_person", list.isNotEmpty()).put("count", list.size).put("total", list.sumOf { it.amount }).toString()
        }
        "find_entries" -> {
            val list = pick(input, host, now)
            notes.filter = picked(input)
            JSONObject().put("count", list.size).put("total", list.sumOf { it.amount })
                .put("entries", JSONArray(list.take(40).map { show(it, input.has("added_in_last_minutes")) })).put("not_shown", (list.size - 40).coerceAtLeast(0)).toString()
        }
        "totals" -> {
            val list = pick(input, host, now)
            notes.filter = picked(input)
            val out = JSONObject().put("count", list.size).put("total", list.sumOf { it.amount })
            // How many things were made or sold, apart from what they came to ("kitni eent bani").
            if (list.any { it.qty > 0 }) out.put("qty_total", list.sumOf { it.qty })
            val by: ((Entry) -> String)? = when (input.optString("group_by")) {
                "category" -> { e -> e.category.label }
                "person" -> { e -> e.person.ifBlank { "(no person)" } }
                "type" -> { e -> typeName(e.type) }
                "month" -> { e -> SimpleDateFormat("yyyy-MM", Locale.US).format(Date(e.date)) }
                "item" -> { e -> e.item.ifBlank { e.category.label } }
                else -> null
            }
            if (by != null && list.isNotEmpty()) out.put("average_per_group", Math.round(list.sumOf { it.amount } / list.groupBy(by).size * 100) / 100.0)
            if (by != null) out.put("groups", JSONArray(list.groupBy(by).map { (k, l) -> JSONObject().put("name", k).put("total", l.sumOf { it.amount }).put("count", l.size).apply { if (l.any { it.qty > 0 }) put("qty_total", l.sumOf { it.qty }) } }
                .sortedByDescending { it.getDouble("total") }.take(40)))
            out.toString()
        }
        "report" -> {
            val all = host.entries()
            val f = filterOf(input, now)
            val p = Sides.profit(all.filter { (f.from == null || it.date >= f.from) && (f.to == null || it.date <= f.to) })
            val w = Sides.worth(all, host.setup())
            JSONObject().put("period", JSONObject().put("sales", p.sale).put("other_income", p.income).put("business_costs", p.work)
                .put("expenses", p.spent).put(if (p.profit < 0) "loss" else "profit", kotlin.math.abs(p.profit)))
                .put("today", JSONObject().put("cash_in_hand", w.cash).put("to_get", w.toGet).put("stock_at_cost", w.stock).put("assets", w.assets)
                    .put("to_pay", w.toPay).put("net_worth", w.net)).toString()
        }
        "balances" -> {
            val all = host.entries()
            val people = all.filter { it.person.isNotBlank() }.groupBy { it.person.trim().lowercase() }
                .map { (_, l) -> l.first().person.trim() to l.sumOf { personEffect(it) } }.filter { kotlin.math.abs(it.second) > 0.5 }
            JSONObject().put("cash_in_hand", all.filter(::cashIn).sumOf { it.amount } - all.filter(::cashOut).sumOf { it.amount })
                .put("people", JSONArray(people.sortedByDescending { kotlin.math.abs(it.second) }.take(60).map { (n, b) ->
                    JSONObject().put("name", n).put("amount", kotlin.math.abs(b)).put("means", if (b > 0) "owes the owner" else "the owner owes them")
                })).toString()
        }
        "choose_kind" -> {
            val n = input.optDouble("number", 0.0)
            val person = input.optString("person").trim()
            if (person.isBlank() || n.isNaN() || n <= 0) error("person and number are needed")
            notes.ask = person.replace("|", " ").take(40) + "|" + n
            JSONObject().put("shown_to_the_person", true).toString()
        }
        "add_entries" -> {
            val list = input.optJSONArray("entries") ?: JSONArray()
            val made = (0 until list.length()).map { make(list.getJSONObject(it), now, it, host).let { e -> e to (list.getJSONObject(it).optBoolean("again", false) || e.amount in notes.said) } }
            // The same entry saved minutes ago (same kind, amount, person and day) is not saved twice, unless asked for or
            // its amount is written in this very message: typing it again means one more.
            val recent = host.entries().filter { now - it.createdAt in 0..15 * 60_000L }
            fun twin(e: Entry) = recent.firstOrNull { o -> o.type == e.type && o.amount == e.amount && o.person.trim().equals(e.person.trim(), true) &&
                o.item.equals(e.item, true) && dayFmt.format(Date(o.date)) == dayFmt.format(Date(e.date)) }
            val fresh = made.filter { (e, again) -> again || twin(e) == null }.map { it.first }
            val twins = made.filter { (e, again) -> !again && twin(e) != null }.map { twin(it.first)!! }
            host.add(fresh)
            notes.skipped += twins.size
            notes.added += fresh.map { it.id }
            JSONObject().put("saved", fresh.size).put("entries", JSONArray(fresh.map { show(it) })).apply {
                if (twins.isNotEmpty()) put("already_saved_minutes_ago_not_added_again", JSONArray(twins.map { show(it) }))
            }.toString()
        }
        "update_entries" -> {
            val ids = strings(input, "ids").toSet()
            val set = input.optJSONObject("set") ?: JSONObject()
            // A counted entry's amount is its count × rate: the count or the rate is what changes, never the amount alone.
            host.entries().firstOrNull { it.id in ids && it.qty > 0 && it.rate > 0 }?.takeIf { set.has("amount") && !set.has("qty") && !set.has("rate") }?.let { e ->
                error("this entry is counted: qty " + plainNumber(e.qty) + " at rate " + plainNumber(e.rate) + (if (e.unit == "1000") " per 1000" else "") + ". Set qty for a new count, or rate for a new rate; the app works out the amount")
            }
            val changed = host.entries().filter { it.id in ids }.map { e ->
                var x = Query.change(e, listOf("amount", "date", "person", "item", "note").filter { set.has(it) }.associateWith { set.get(it).toString() })
                TYPES[set.optString("type").lowercase()]?.let { t -> x = x.copy(type = t) }
                Cat.entries.firstOrNull { it.label.equals(set.optString("category").trim(), true) }?.let { c -> x = x.copy(category = c) }
                // A new count or rate of a sale or work: the amount is worked out again, here.
                if (set.has("qty") || set.has("rate")) {
                    val qty = set.optDouble("qty", x.qty).takeIf { !it.isNaN() && it > 0 } ?: x.qty
                    val rate = set.optDouble("rate", x.rate).takeIf { !it.isNaN() && it > 0 } ?: x.rate
                    x = x.copy(qty = qty, rate = rate, amount = if (qty > 0 && rate > 0) (if (x.unit == "1000") qty / 1000 * rate else qty * rate) else x.amount)
                }
                x
            }
            host.update(changed)
            JSONObject().put("changed", changed.size).put("entries", JSONArray(changed.take(40).map { show(it) })).toString()
        }
        "make_pdf" -> {
            val list = pick(input, host, now).sortedBy { it.date }
            if (list.isEmpty()) error("no entries match")
            val show = SimpleDateFormat("d MMM yyyy", Locale.US)
            fun money(v: Double) = (if (v == Math.floor(v)) String.format(Locale.US, "%,d", v.toLong()) else String.format(Locale.US, "%,.2f", v)) +
                if (host.currency.isBlank()) "" else " " + host.currency
            fun rows(l: List<Entry>) = l.map { e ->
                listOf(show.format(Date(e.date)), e.item.ifBlank { e.category.label }, e.person.ifBlank { if (e.type == Type.KHARCHA) e.category.label else e.type.label }, money(e.amount))
            }
            val cols = listOf("Date", "Item", "Detail", "Amount")
            val by: ((Entry) -> String)? = when (input.optString("group_by")) {
                "category" -> { e -> e.category.label }
                "person" -> { e -> e.person.ifBlank { "No person" } }
                "month" -> { e -> SimpleDateFormat("MMM yyyy", Locale.US).format(Date(e.date)) }
                else -> null
            }
            val total = list.sumOf { it.amount }
            val tables = if (by == null) listOf(PdfTable("", cols, rows(list), listOf("Total", "", "", money(total)), left = 3))
            else list.groupBy(by).entries.sortedByDescending { g -> g.value.sumOf { it.amount } }.let { groups ->
                // A summary first, then every group with its own entries and total.
                listOf(PdfTable("Summary", listOf("", "Entries", "Amount"), groups.map { (k, l) -> listOf(k, l.size.toString(), money(l.sumOf { it.amount })) },
                    listOf("Total", list.size.toString(), money(total)))) +
                    groups.map { (k, l) -> PdfTable(k, cols, rows(l), listOf("Total", "", "", money(l.sumOf { it.amount })), left = 3) }
            }
            val period = listOf("from", "to").map { input.optString(it).trim() }.let { (a, b) ->
                fun nice(s: String) = runCatching { show.format(dayFmt.parse(s)!!) }.getOrDefault(s)
                if (a.isBlank() && b.isBlank()) show.format(Date(list.first().date)) + " – " + show.format(Date(list.last().date))
                else (if (a.isBlank()) "Up to" else nice(a)) + (if (b.isBlank()) " onwards" else (if (a.isBlank()) " " else " – ") + nice(b))
            }
            host.pdf(PdfDoc(input.optString("title").trim().ifBlank { "Entries" }, period, listOf(money(total) to "Total", list.size.toString() to "Entries"), tables))
            JSONObject().put("pdf_ready", true).put("entries", list.size).put("total", total).toString()
        }
        "accounts" -> {
            val all = host.entries()
            val setup = host.setup()
            JSONObject().put("party", JSONArray(Sides.books(Side.PARTY, all, setup).map { b ->
                JSONObject().put("name", b.name).put("people", JSONArray(Sides.kids(b, all, setup).map { it.name }.take(60)))
            })).put("expense", JSONArray(Sides.books(Side.EXP, all, setup).map { it.name }))
                .put("income", JSONArray(Sides.books(Side.INC, all, setup).map { it.name })).toString()
        }
        "put_in_account" -> {
            val account = input.optString("account").trim().ifBlank { error("account is needed") }
            val people = strings(input, "people").ifEmpty { error("people are needed") }
            val setup = host.setup()
            // The usual accounts show by themselves once someone sits in them; an own one is made (Customers keep Given | Received).
            val usual = listOf(Sides.CUSTOMERS, Sides.SUPPLIERS, Sides.STAFF, Sides.PEOPLE).firstOrNull { it.equals(account, true) }
            val name = usual ?: setup.books.firstOrNull { it.people && it.name.equals(account, true) }?.name ?: account
            val books = if (usual != null || setup.books.any { it.people && it.name.equals(name, true) }) setup.books else setup.books + Book(Side.EXP, name, true)
            // One person, one account: putting them here takes them out of any other.
            host.saveSetup(setup.copy(books = books, people = setup.people.filterKeys { k -> people.none { it.equals(k.trim(), true) } } + people.associateWith { name }))
            JSONObject().put("account", name).put("people_now_in_it", JSONArray(people)).toString()
        }
        "app_setting" -> host.settings(input.optString("setting"), input.optString("value"))
        "add_account" -> {
            val side = if (input.optString("side") == "income") Side.INC else Side.EXP
            val name = input.optString("name").trim().ifBlank { error("name is needed") }
            val setup = host.setup()
            if (Sides.books(side, host.entries(), setup).any { it.name.equals(name, true) }) JSONObject().put("already_there", name).toString()
            else { host.saveSetup(setup.copy(books = setup.books + Book(side, name, false))); JSONObject().put("made", name).toString() }
        }
        "delete_entries" -> {
            // "Delete all": every match at once, not only the 40 a look-up shows.
            // Filters with no ids mean the same, even when all_matching was left out.
            val byFilter = input.optBoolean("all_matching", false) ||
                (strings(input, "ids").isEmpty() && picking.any { (key, _) -> input.has(key) })
            val ids = if (byFilter) pick(input, host, now).map { it.id }.toSet()
                else strings(input, "ids").toSet().intersect(host.entries().map { it.id }.toSet())
            if (ids.isEmpty()) error("no entries match: give ids, or all_matching with filters")
            // A slip of the tongue must not empty the books: a big delete, or nearly everything, is asked about first.
            val all = host.entries().size
            // A small book too: deleting all (or nearly all) of even two entries waits for a yes.
            // It waits for a tap on the app's Delete button (or a yes in words after it).
            if ((ids.size > 25 || (all >= 2 && ids.size * 10 >= all * 8)) && !input.optBoolean("confirmed", false)) {
                host.askTrash((if (ids.size == all) "Delete all " else "Delete ") + ids.size + (if (ids.size == 1) " entry?" else " entries?"), ids)
                JSONObject().put("deleted", 0).put("delete_button_shown_for", ids.size)
                    .put("say", "Nothing is deleted yet: tell the person in a few words to tap Delete (or Cancel). Do not ask for a yes").toString()
            } else {
                host.trash(ids)
                JSONObject().put("moved_to_trash", ids.size).toString()
            }
        }
        "rename_person" -> {
            val from = input.optString("from").trim()
            val to = input.optString("to").trim().take(40)
            if (from.isBlank() || to.isBlank()) error("from and to are needed")
            val theirs = host.entries().filter { it.person.trim().equals(from, true) }
            val setup = host.setup()
            val account = setup.people.entries.firstOrNull { it.key.equals(from, true) }?.value
            if (theirs.isEmpty() && account == null) error("no saved person is called $from")
            host.update(theirs.map { it.copy(person = to) })
            if (account != null) host.saveSetup(setup.copy(people = setup.people.filterKeys { !it.equals(from, true) } + (to to account)))
            JSONObject().put("renamed_entries", theirs.size).put("name", to).toString()
        }
        "restore_entries" -> {
            val bin = host.trashed()
            val back = (bin.filter { it.id in strings(input, "ids") } + bin.take(input.optInt("last", 0).coerceIn(0, 200))).distinctBy { it.id }
            if (back.isEmpty()) JSONObject().put("restored", 0).put("in_trash", JSONArray(bin.take(20).map { show(it) })).toString()
            else {
                host.restore(back.map { it.id }.toSet())
                JSONObject().put("restored", back.size).put("entries", JSONArray(back.take(40).map { show(it) })).toString()
            }
        }
        else -> JSONObject().put("error", "no such tool").toString()
    }

    /** Only the picking fields of a tool call, as JSON text. */
    private fun picked(o: JSONObject): String = JSONObject().apply { picking.forEach { (k, _) -> if (o.has(k)) put(k, o.get(k)) } }.toString()

    private fun strings(o: JSONObject, key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it).trim() } }.orEmpty().filter { it.isNotBlank() }

    private fun typeName(t: Type) = TYPES.entries.firstOrNull { it.value == t }?.key ?: t.label

    /** An entry as the AI sees it, kept short (every token is paid for): empty fields are left out, [added] only when asked by it. */
    private fun show(e: Entry, added: Boolean = false): JSONObject = JSONObject().put("id", e.id).put("type", typeName(e.type)).put("amount", e.amount)
        .put("item", e.item).put("date", dayFmt.format(Date(e.date))).apply {
            if (e.type == Type.KHARCHA) put("category", e.category.label)
            if (e.person.isNotBlank()) put("person", e.person)
            if (e.note.isNotBlank() && !e.note.equals(e.item, true)) put("note", e.note.take(60))
            if (added) put("added", timeFmt.format(Date(e.createdAt)))
        }

    /** The saved entries a tool's filter picks, newest first. */
    private fun pick(o: JSONObject, host: Host, now: Long): List<Entry> = Query.select(host.entries(), filterOf(o, now)).sortedByDescending { it.date }

    /** The records filter a tool's picking fields mean ([LocalAsk] ranks and leaves out entries with it). */
    fun filterOf(o: JSONObject, now: Long): Query.Filter {
        fun day(key: String, end: Boolean) = runCatching { dayFmt.parse(o.optString(key).trim())!!.time + if (end) 86_400_000L - 1 else 0 }.getOrNull()
        fun amount(key: String) = if (o.has(key)) o.optDouble(key).takeIf { !it.isNaN() } else null
        return Query.Filter(
            from = day("from", false), to = day("to", true), types = strings(o, "types").mapNotNull { TYPES[it.lowercase()] }.toSet(),
            persons = strings(o, "persons"), cats = strings(o, "categories").mapNotNull { n -> Cat.entries.firstOrNull { it.label.equals(n, true) } }.toSet(),
            items = strings(o, "words").map { it.lowercase() }, min = amount("min_amount"), max = amount("max_amount"),
            last = o.optInt("last", 0).coerceIn(0, 500),
            createdFrom = amount("added_in_last_minutes")?.takeIf { it > 0 }?.let { now - (it * 60_000).toLong() }
        )
    }

    /** A new entry from the AI's fields; a bad one throws, and the AI is told. Goods and work get their amount from qty × rate, worked out here. */
    private fun make(o: JSONObject, now: Long, i: Int, host: Host): Entry {
        val type = TYPES[o.optString("type").trim().lowercase()] ?: error("unknown type")
        val goods = type == Type.SALE || type == Type.PURCHASE
        val qty = o.optDouble("qty", 0.0).takeIf { !it.isNaN() && it > 0 } ?: 0.0
        val person = o.optString("person").trim()
        val said = o.optDouble("rate", 0.0).takeIf { !it.isNaN() && it > 0 } ?: 0.0
        // No rate said: the last one for this item and person, else the person's last of this kind ("same as before").
        val before = if (!goods || qty <= 0 || said > 0 || o.optDouble("amount", 0.0) > 0) null
            else Goods.lastRate(o.optString("item"), person, type == Type.PURCHASE, host.entries())
                ?: host.entries().filter { it.type == type && it.rate > 0 && person.isNotBlank() && it.person.equals(person, true) }.maxByOrNull { it.date }
        val rate = before?.rate ?: said
        // A rate said without saying per 1000, for a thing always counted per 1000 before (bricks): per 1000 again.
        val usual = host.entries().filter { it.rate > 0 && it.item.equals(o.optString("item").trim(), true) }.maxByOrNull { it.date }
        val per1000 = goods && (before?.let { it.unit == "1000" } ?: if (o.has("per_1000")) o.optBoolean("per_1000") else usual?.unit == "1000")
        val amount = if (goods && qty > 0 && rate > 0) (if (per1000) qty / 1000 * rate else qty * rate) else o.optDouble("amount", 0.0)
        if (amount.isNaN() || amount <= 0.0) error(if (goods && qty > 0) "no rate is known for this yet: ask the person for the rate" else "amount (or qty and rate) is needed")
        if (type != Type.KHARCHA && type != Type.AAMDANI && person.isBlank() && !(goods && o.optBoolean("paid_now", false))) error("person is needed for " + o.optString("type"))
        val category = when (type) {
            Type.KHARCHA -> Cat.entries.firstOrNull { it.label.equals(o.optString("category").trim(), true) } ?: Cat.OTHER
            Type.AAMDANI -> Cat.TANKHWAH
            Type.SALE -> Cat.SALES
            // Work by staff is a business cost; goods from anyone else go to stock.
            Type.PURCHASE -> if (person.isNotBlank() && Sides.bookOf(person, host.entries(), host.setup()) == Sides.STAFF) Cat.PRODUCTION else Cat.STOCK
            else -> Cat.UDHAAR
        }
        // A said day keeps the current time of day, so the entries of one message stay in order.
        val day = runCatching { dayFmt.parse(o.optString("date").trim())!!.time }.getOrNull()
        val date = if (day == null) now else day + (now - dayFmt.parse(dayFmt.format(Date(now)))!!.time)
        // A work or thing keeps the one name it was first saved with, however the AI words it this time.
        val item = o.optString("item").trim().take(40).replaceFirstChar { it.uppercase() }.let { if (goods) Goods.sameAs(it, Goods.known(host.entries())) else it }
        return Entry(
            id = "e" + System.nanoTime() + i, type = type, amount = amount, category = category,
            item = if (goods) item else item.ifBlank { category.label },
            person = person.take(40), note = shortNote(o.optString("note")), date = date + i, createdAt = now + i,
            qty = if (goods || o.has("qty")) qty else 0.0, unit = if (per1000) "1000" else o.optString("unit").trim().take(10),
            rate = if (goods) rate else 0.0, paid = goods && o.optBoolean("paid_now", false)
        )
    }
}
