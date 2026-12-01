package com.bolkhata.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class NativeChatEngineTest {
    private val now = Calendar.getInstance().apply {
        set(2026, Calendar.OCTOBER, 30, 12, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private val entries = listOf(
        entry("tea-today", "Tea", 5.0, Cat.KHANA, 0),
        entry("petrol-yesterday", "Petrol", 60.0, Cat.TRANSPORT, 1),
        entry("food-last-week", "Lunch", 35.0, Cat.KHANA, 5),
        entry("salary", "Salary", 3000.0, Cat.TANKHWAH, 2, Type.AAMDANI)
    )

    private fun entry(id: String, item: String, amount: Double, cat: Cat, daysAgo: Int, type: Type = Type.KHARCHA): Entry {
        val date = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DAY_OF_YEAR, -daysAgo)
        }.timeInMillis
        return Entry(id, type, amount, cat, item, "", item, date, date)
    }

    private fun read(text: String, history: List<ChatMessage> = emptyList()) =
        NativeChatEngine.interpret(text, entries, now = now, history = history)

    @Test fun aPlanDoneOrFinishedIsAnEntryAndAConditionIsNot() {
        // "khatam" (run out) is no "khata" (account).
        assertEquals("entry", read("kyunki petrol khatam tha 1000 ka dalwaya").kind)
        assertEquals("entry", read("hamid ko dena tha 5000 de diye").kind)
        assertEquals("chat", read("agar hamid 2000 de to likh lena").kind)
    }

    @Test fun aCategoryWithAnAmountIsANewEntryNotALookup() {
        assertEquals("entry", read("petrol 60").kind)
        assertEquals("entry", read("food 200").kind)
        assertEquals("ask", read("petrol").kind)
        assertEquals("ask", read("petrol kitna").kind)
    }

    @Test fun fromADateTillTodayIsOneRange() {
        val r = read("19 aug se aj tak expense batao")
        assertEquals("ask", r.kind)
        assertEquals(setOf(Type.KHARCHA), r.filter.types)
        assertEquals(Query.day("2026-08-19"), r.filter.from)
        assertTrue(r.filter.to!! >= now)
        assertTrue(r.filter.items.isEmpty())
    }

    @Test fun howManyEntriesInACategoryIsACount() {
        val r = read("other me kitni entry parri hain")
        assertEquals("ask", r.kind)
        assertEquals("count", r.what)
        assertEquals(setOf(Cat.OTHER), r.filter.cats)
        assertTrue(r.filter.items.isEmpty())
    }

    @Test fun tillTodayMeansEverythingSoFar() {
        val r = read("aj tak total expense batao")
        assertEquals("ask", r.kind)
        assertEquals(setOf(Type.KHARCHA), r.filter.types)
        assertEquals(null, r.filter.from)
    }

    @Test fun detailIsNotASearchWord() {
        val r = read("is mahine ki expense detail batao")
        assertEquals("ask", r.kind)
        assertTrue(r.filter.items.isEmpty())
    }

    @Test fun englishGetsEnglish() {
        assertEquals("Good, you?", read("hello how are you").reply)
        // Whatever the language, the answer is plain English.
        assertEquals("Hi! How can I help?", read("salam").reply)
        assertEquals("Good, you?", read("kya hal hai").reply)
        assertEquals("Great! How can I help?", read("i am good").reply)
        assertEquals("Good, you?", read("how r u").reply)
        // A greeting right after a search is still a greeting, not a narrower search.
        val after = listOf(ChatMessage("u1", true, "aj ka expense"), ChatMessage("a1", false, "Spent 50 SAR (1 entry, 6 Nov)"))
        assertEquals("chat", NativeChatEngine.interpret("hi", emptyList(), history = after, now = now).kind)
    }

    @Test fun shortFollowUpsWithoutGroq() {
        val history = listOf(
            ChatMessage("u1", true, "pichle mahine kitna kharcha tha"),
            ChatMessage("a1", false, "Spent 3,679.85 SAR (51 entries, 1 Sep – 30 Sep)")
        )
        val where = read("kahan kahan laga", history)
        assertEquals("report", where.what)
        assertEquals(setOf(Type.KHARCHA), where.filter.types)
        assertEquals(Query.day("2026-09-01"), where.filter.from)
        val income = read("income kya thi", history)
        assertEquals(setOf(Type.AAMDANI), income.filter.types)
        assertEquals(Query.day("2026-09-01"), income.filter.from)
        // The chips under a total: "Details", "Income?", "By category".
        assertEquals("list", read("Details", history).what)
        assertEquals(setOf(Type.AAMDANI), read("Income?", history).filter.types)
        assertEquals(Query.day("2026-09-01"), read("Income?", history).filter.from)
        assertEquals("report", read("By category", history).what)
        val without = read("es me fees aur ghar nikal ke batao", history)
        assertEquals(setOf(Cat.FEES, Cat.GHAR), without.filter.notCats)
        assertEquals(Query.day("2026-09-01"), without.filter.from)
    }

    @Test fun todaysDateIsAnsweredInOneLine() {
        val r = read("aj kya date hai")
        assertEquals("chat", r.kind)
        assertTrue(r.reply.startsWith("Today is "))
    }

    @Test fun aReportWithItsOwnDatesAsksOverThoseDates() {
        val r = read("expense reports from 19 aug 2026 to today")
        assertEquals("ask", r.kind)
        assertEquals(setOf(Type.KHARCHA), r.filter.types)
        assertEquals(Query.day("2026-08-19"), r.filter.from)
        assertTrue(r.filter.to!! >= now)
        assertTrue(r.filter.items.isEmpty())
    }

    @Test fun searchingAnAmountListsThoseEntriesAndNeverEdits() {
        val r = read("2800 wal entry search karo")
        assertEquals("ask", r.kind)
        assertEquals("list", r.what)
        assertEquals(2800.0, r.filter.min!!, 0.001)
        assertEquals(2800.0, r.filter.max!!, 0.001)
        assertTrue(r.filter.items.isEmpty())
    }

    @Test fun aShortFollowUpNarrowsTheLastSearchEvenManyTurnsLater() {
        val talk = listOf(
            ChatMessage("u1", true, "how much did I spend on food this month?"), ChatMessage("a1", false, "Spent 40 SAR"),
            ChatMessage("u2", true, "hello"), ChatMessage("a2", false, "Wa alaikum assalam!"),
            ChatMessage("u3", true, "thanks"), ChatMessage("a3", false, "You're welcome.")
        )
        val r = read("aur petrol?", talk)
        assertEquals("ask", r.kind)
        assertEquals(listOf("petrol"), r.filter.items)
        assertTrue(r.filter.from != null)
        // Small talk is never read as a narrower search.
        assertEquals("chat", read("kya hal hai", talk).kind)
    }

    @Test fun anAmountWithAWriteWordIsANewEntryNotASearch() {
        assertEquals("entry", read("kal shaam ka 10 riyal khana likho").kind)
        assertEquals("entry", read("add expense 15 riyal dinner").kind)
        assertEquals("entry", read("kal subah ke naashte ka 10 riyal kharcha likh do").kind)
    }

    @Test fun openingAPeriodsSpendingShowsItInsteadOfEditing() {
        val year = read("is saal ka kharcha kholo")
        assertEquals("ask", year.kind)
        assertEquals("list", year.what)
        assertEquals(setOf(Type.KHARCHA), year.filter.types)
        assertTrue(year.filter.items.isEmpty())
        val month = read("is mahine ka total kharcha open karein")
        assertEquals("ask", month.kind)
        assertEquals("sum", month.what)
        assertTrue(month.filter.items.isEmpty())
    }

    @Test fun showingADaysEntriesIsNeverAnEdit() {
        val r = read("23 oct ki entry dikhao")
        assertEquals("ask", r.kind)
        assertEquals("list", r.what)
    }

    @Test fun totalCheckIsThisMonthsSpending() {
        val r = read("total check karo")
        assertEquals("ask", r.kind)
        assertEquals("sum", r.what)
        assertTrue(r.filter.from != null)
        assertTrue(r.filter.items.isEmpty())
    }

    @Test fun aNewExpenseKhataNamesTheShownEntries() {
        val shown = listOf(ChatMessage("u1", true, "bank fee"), ChatMessage("a1", false, "Bank fee 0.58 / Bank fee 2.07", listIds = listOf("tea-today", "petrol-yesterday")))
        val r = read("Expense me Bank fee khata bana k os me dal do", shown)
        assertEquals("change", r.kind)
        assertEquals(setOf("tea-today", "petrol-yesterday"), r.filter.ids)
        assertEquals("Bank Fee", r.set["item"])
    }

    @Test fun recognizesLastFiveTransactionsEvenThoughTheRequestContainsANumber() {
        val result = read("show last 5 transactions")
        assertEquals("ask", result.kind)
        assertEquals("list", result.what)
        assertEquals(5, result.filter.last)
    }

    @Test fun composesFoodCategoryExpenseTypeAndThisMonth() {
        val result = read("how much did I spend on food this month?")
        assertEquals("ask", result.kind)
        assertEquals("sum", result.what)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertEquals(setOf(Cat.KHANA), result.filter.cats)
        assertTrue(result.filter.from != null)
        assertTrue(result.filter.to != null)
    }

    @Test fun understandsRomanUrduAndYesterdayItemSearch() {
        val result = read("kal petrol pe kitna kharcha hua?")
        assertEquals("ask", result.kind)
        assertEquals(listOf("petrol"), result.filter.items)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertTrue(result.filter.from != null)
        assertEquals(result.filter.from, Query.day("2026-10-29"))
    }

    @Test fun lastFiveExpensesBecomeAConfirmedDeleteFilter() {
        val result = read("delete last 5 expenses")
        assertEquals("delete", result.kind)
        assertEquals(5, result.filter.last)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
    }

    @Test fun entriesAddedInTheLastMinutesAreFoundByWhenTheyWereEntered() {
        val del = read("abhi 20 mints me jitni entry dali delete kar do")
        assertEquals("delete", del.kind)
        assertEquals(now - 20 * 60_000L, del.filter.createdFrom)
        assertEquals(0, del.filter.last)
        assertEquals(emptyList<String>(), del.filter.items)
        val show = read("sirf jo last 20 mint me add ki")
        assertEquals("ask", show.kind)
        assertEquals(now - 20 * 60_000L, show.filter.createdFrom)
        assertEquals(0, show.filter.last)
        assertEquals(emptyList<String>(), show.filter.items)
        assertEquals(now - 2 * 3_600_000L, read("pichle 2 ghante ki entries dikhao").filter.createdFrom)
    }

    @Test fun aDateWithAShortYearTillNowIsOneRange() {
        // "026" and "26" are the year 2026; "ab tak" after a start day ends today; "khrcha" is spending; a period asks for the total.
        for (q in listOf("17 aug 026 se ab tak ka kharch btao", "10 aug 26 se aj tak ka khrcha btao")) {
            val r = read(q)
            assertEquals("ask", r.kind); assertEquals("sum", r.what)
            assertEquals(setOf(Type.KHARCHA), r.filter.types)
            assertEquals(emptyList<String>(), r.filter.items)
            assertEquals(Query.day(if (q.startsWith("17")) "2026-08-17" else "2026-08-10"), r.filter.from)
            assertTrue(r.filter.to!! >= now)
        }
        // A number after the month that is not a year near this one stays an amount.
        assertEquals("entry", read("5 oct 60 chai").kind)
    }

    @Test fun theLastDaysAndAWeekdayAreUnderstood() {
        val days = read("pichlay 10 din ka hisab do")
        assertEquals("ask", days.kind)
        assertEquals(now - 10 * 86_400_000L, days.filter.from)
        // The whole account of those days: every kind of money, not only spending.
        assertEquals(emptySet<Type>(), days.filter.types)
        // now is Friday 30 Oct 2026: "pichli jumerat" is Thursday 29 Oct, "pichle juma" the Friday before today.
        val thu = read("pichli jumrat ko kitna laga tha")
        assertEquals("sum", thu.what); assertEquals(setOf(Type.KHARCHA), thu.filter.types)
        assertEquals(Query.day("2026-10-29"), thu.filter.from)
        assertEquals(Query.day("2026-10-23"), read("pichle juma ko kitna kharcha hua").filter.from)
        assertEquals(emptyList<String>(), thu.filter.items)
    }

    @Test fun followUpsAskForTheBreakdownOrTheMonths() {
        val history = listOf(ChatMessage("u1", true, "17 aug 2026 se ab tak ka kharch btao"), ChatMessage("a1", false, "Spent 100 SAR (3 entries, 17 Aug – 30 Oct)"))
        for (q in listOf("main category bola tha", "kidhr kidhr", "kahan kahan laga")) assertEquals(q, "report", read(q, history).what)
        for (q in listOf("per month btao", "ye monthly kitna bnta ha")) {
            val r = read(q, history)
            assertEquals(q, "months", r.what)
            // The same days and kind as the question before.
            assertEquals(Query.day("2026-08-17"), r.filter.from); assertEquals(setOf(Type.KHARCHA), r.filter.types)
        }
        // Asked on its own, it is the spending month by month.
        assertEquals("months", read("monthly kharcha batao").what)
    }

    @Test fun moneyThatWentOnAThingIsAnExpense() {
        fun first(q: String) = Parser.parse(q).entries.single()
        // A thing no rule knows, named before "par / pr": saved with that name.
        first("aj 100 rpy bleach pr lgy").let { assertEquals(Type.KHARCHA, it.type); assertEquals("Bleach", it.item); assertEquals(100.0, it.amount, 0.001) }
        // Paid to a seller named by what they sell: an expense, not a person's account.
        first("100 mene laundry waly ko diya").let { assertEquals(Type.KHARCHA, it.type); assertEquals("Laundry", it.item); assertEquals("", it.person) }
        // A day of the week is when, not who.
        assertTrue(Parser.parse("pichly juma ko 300 liya tha").entries.none { it.person.equals("Juma", true) })
    }

    @Test fun wordsAndNamesTypedWithoutVowelsAreRead() {
        val saved = listOf("Hamid Akram", "Nargis Salim Rashid")
        fun text(q: String) = Understand.read(q, saved).text
        // A saved name without its vowels is that person; "diy" is diye.
        assertEquals("Hamid Akram ko 500 diye", text("hmd ko 500 diy"))
        assertEquals("Nargis Salim Rashid ne 200 diye", text("nrgs ne 200 diy"))
        // Every consonant must be there, from the first letter: "ahmd" is Ahmed, never Hamid.
        assertEquals("Ahmed ko 50 diye", text("ahmd ko 50 diy"))
        assertTrue(Understand.shortFor("hmd", "hamid")); assertTrue(!Understand.shortFor("ahmd", "hamid")); assertTrue(!Understand.shortFor("hmd", "hamza"))
        // Everyday names and things.
        assertEquals("Imran ne 300 diye", text("imrn ne 300 diy"))
        assertEquals("Mudassar ko 20 diye", text("mdsr ko 20 dy"))
        assertEquals("chai 50", text("chye 50")); assertEquals("grocery 150", text("grcry 150"))
    }

    @Test fun newExpenseIsReturnedAsAnEntryIntent() {
        val result = read("chai 12")
        assertEquals("entry", result.kind)
        assertTrue(result.text.contains("12"))
    }

    @Test fun greetingsDoNotBecomeTransactions() {
        val result = read("hello")
        assertEquals("chat", result.kind)
        assertTrue(result.reply.isNotBlank())
    }

    @Test fun dateFollowUpKeepsThePreviousQueryFilters() {
        val history = listOf(
            ChatMessage("u1", true, "how much did I spend on food this month?"),
            ChatMessage("a1", false, "Spent this month")
        )
        val result = read("what about yesterday?", history)
        assertEquals("ask", result.kind)
        assertEquals(setOf(Cat.KHANA), result.filter.cats)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertEquals(Query.day("2026-10-29"), result.filter.from)
    }

    @Test fun explicitDayMonthSearchUsesTheExactDayAndDoesNotTreatMonthAsAnItem() {
        val result = read("28 oct expense")
        assertEquals("ask", result.kind)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertTrue(result.filter.items.isEmpty())
        assertEquals(Query.day("2026-10-28"), result.filter.from)
        assertEquals(86_399_999L, result.filter.to!! - result.filter.from!!)
    }

    @Test fun dateOnlyFollowUpInheritsThePreviousExpenseSearch() {
        val history = listOf(
            ChatMessage("u1", true, "today expense"),
            ChatMessage("a1", false, "Nothing found")
        )
        val result = read("28 oct", history)
        assertEquals("ask", result.kind)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertEquals(Query.day("2026-10-28"), result.filter.from)
    }

    @Test fun searchAgainRepeatsTheLastDatabaseSearch() {
        val history = listOf(
            ChatMessage("u1", true, "show expenses between 10 and 50"),
            ChatMessage("a1", false, "Found 2 entries")
        )
        val result = read("search again", history)
        assertEquals("ask", result.kind)
        assertEquals(10.0, result.filter.min!!, 0.001)
        assertEquals(50.0, result.filter.max!!, 0.001)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
    }

    @Test fun searchAgainAfterDateOnlyFollowUpKeepsOriginalExpenseFilter() {
        val history = listOf(
            ChatMessage("u1", true, "today expense"),
            ChatMessage("a1", false, "Nothing found"),
            ChatMessage("u2", true, "28 oct"),
            ChatMessage("a2", false, "Nothing found")
        )
        val result = read("search again", history)
        assertEquals("ask", result.kind)
        assertEquals("sum", result.what)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertEquals(Query.day("2026-10-28"), result.filter.from)
        assertEquals(86_399_999L, result.filter.to!! - result.filter.from!!)
    }

    @Test fun bareDateAndSearchDateAreReadOnlyListQueries() {
        val bare = read("28 oct")
        assertEquals("ask", bare.kind)
        assertEquals("list", bare.what)
        assertEquals(Query.day("2026-10-28"), bare.filter.from)

        val search = read("search 28 oct")
        assertEquals("ask", search.kind)
        assertEquals("list", search.what)
        assertEquals(Query.day("2026-10-28"), search.filter.from)
    }

    @Test fun showAllEntriesThisMonthReturnsAListQuery() {
        val result = read("show all entry this month")
        assertEquals("ask", result.kind)
        assertEquals("list", result.what)
        assertEquals(Query.day("2026-10-01"), result.filter.from)
        assertTrue(result.filter.items.isEmpty())
    }

    @Test fun allTimeAndBareCategoryQueriesAreSupported() {
        val food = read("food")
        assertEquals("ask", food.kind)
        assertEquals("list", food.what)
        assertEquals(setOf(Cat.KHANA), food.filter.cats)

        val allTime = read("food all time")
        assertEquals("ask", allTime.kind)
        assertEquals("sum", allTime.what)
        assertEquals(setOf(Cat.KHANA), allTime.filter.cats)
        assertEquals(null, allTime.filter.from)

        val expenses = read("all expense")
        assertEquals("ask", expenses.kind)
        assertEquals("list", expenses.what)
        assertEquals(setOf(Type.KHARCHA), expenses.filter.types)
    }

    @Test fun totalExpenseThisYearDoesNotTreatTotalAsAnItemName() {
        val result = read("total expense this year")
        assertEquals("ask", result.kind)
        assertEquals("sum", result.what)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertTrue(result.filter.items.isEmpty())
        assertEquals(Query.day("2026-01-01"), result.filter.from)

        val month = read("expense this month")
        assertEquals(setOf(Type.KHARCHA), month.filter.types)
        assertTrue(month.filter.items.isEmpty())

        val food = read("food expense this month")
        assertEquals(setOf(Type.KHARCHA), food.filter.types)
        assertEquals(setOf(Cat.KHANA), food.filter.cats)
        assertTrue(food.filter.items.isEmpty())
    }

    @Test fun lastDayExpenseMeansYesterday() {
        val result = read("last day expense")
        assertEquals("ask", result.kind)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertEquals(Query.day("2026-10-29"), result.filter.from)
    }

    @Test fun yearlyAndAllTimeReportsUseTheRequestedPeriod() {
        val yearly = read("yearly report")
        assertEquals("chat", yearly.kind)
        assertTrue(yearly.reply.contains("this year", ignoreCase = true))

        val allTime = read("all time report")
        assertEquals("chat", allTime.kind)
        assertTrue(allTime.reply.contains("all time", ignoreCase = true))
    }

    @Test fun allFollowUpConfirmsThePreviouslyClarifiedBulkDeleteTarget() {
        val history = listOf(
            ChatMessage("u1", true, "delet 28 oct entries"),
            ChatMessage("a1", false, "I found 3 matching entries for delete:\n28 Oct · Petrol · 50 SAR\nWhich one do you mean? Say 'all entries' for a bulk action.")
        )
        val result = read("all", history)
        assertEquals("delete", result.kind)
        assertEquals(Query.day("2026-10-28"), result.filter.from)
        assertEquals(86_399_999L, result.filter.to!! - result.filter.from!!)
    }

    @Test fun contactClarificationAcceptsTheDistinctiveSurname() {
        val contacts = listOf("Andleeb Shahzad Mazhar", "Andleeb Shahzad Iqbal")
        val history = listOf(
            ChatMessage("u1", true, "andleeb"),
            ChatMessage("a1", false, "Which Andleeb Shahzad Mazhar or Andleeb Shahzad Iqbal do you mean?")
        )
        val selected = NativeChatEngine.interpret("mazhar", entries, contacts = contacts, history = history, now = now)
        assertEquals("open", selected.kind)
        assertEquals(listOf("Andleeb Shahzad Mazhar"), selected.filter.persons)

        val yes = NativeChatEngine.interpret("yes", entries, contacts = contacts, history = history, now = now)
        assertEquals("chat", yes.kind)
        assertTrue(yes.reply.contains("choose one", ignoreCase = true))
    }

    @Test fun pronounDeleteUsesOnlyTheExactEntryIdsFromTheLastAssistantResult() {
        val history = listOf(
            ChatMessage("u1", true, "show petrol yesterday"),
            ChatMessage("a1", false, "Petrol · 60", entryIds = listOf("petrol-yesterday"))
        )
        val result = read("delete that", history)
        assertEquals("delete", result.kind)
        assertEquals(setOf("petrol-yesterday"), result.filter.ids)
    }

    @Test fun vagueDeleteDoesNotCreateAnUnboundedMutation() {
        val result = read("delete it")
        assertEquals("chat", result.kind)
        assertTrue(result.reply.contains("which entries", ignoreCase = true))
    }

    @Test fun recognizesSavedKhataDestinationForExplicitBulkMove() {
        val result = NativeChatEngine.interpret(
            "move all entries to Haji Ashiq khata", entries, contacts = listOf("Haji Ashiq"), now = now
        )
        assertEquals("to_khata", result.kind)
        assertEquals("Haji Ashiq", result.set["person"])
        assertTrue(result.filter.isEmpty)
    }

    @Test fun attributesAnExistingExpenseToTheNamedPayer() {
        val result = NativeChatEngine.interpret(
            "lunch was paid by Ali yesterday", entries, contacts = listOf("Ali"), now = now
        )
        assertEquals("paid_by", result.kind)
        assertEquals("Ali", result.payer)
        assertTrue(result.filter.from != null)
    }

    @Test fun allTheMoneyPaidIsNoExpensePaidFor() {
        val books = entries + Entry("n1", Type.SALE, 40_000.0, Cat.SALES, "Pakki eent", "Nargis Salim Rashid", "", now, now)
        val contacts = listOf("Nargis Salim Rashid", "Hamid Akram")
        // No saved expense named: what she owes, and how to save it; nothing marked.
        val r = NativeChatEngine.interpret("Nargis ne poore paise de diye", books, contacts, now = now)
        assertEquals("chat", r.kind)
        assertTrue(r.reply, r.reply.startsWith("Nargis Salim Rashid owes you 40,000"))
        // A saved expense named: Hamid paid for it.
        assertEquals("paid_by", NativeChatEngine.interpret("petrol ke paise hamid ne diye", books, contacts, now = now).kind)
    }

    @Test fun routesWrongEntryRequestsToTheLocalRereader() {
        val result = read("laptop wali entry galat hai theek karo")
        assertEquals("reread", result.kind)
        assertTrue(!result.filter.isEmpty)
    }

    @Test fun recognizesMonthNamesAndLastNDays() {
        val month = read("show expenses in September 2026")
        assertEquals(Query.day("2026-09-01"), month.filter.from)
        val recent = read("show expenses in last 7 days")
        assertEquals(7L * 86_400_000L, now - recent.filter.from!!)
        assertEquals(now, recent.filter.to)
    }

    @Test fun amountRangeIsAppliedToAListQuery() {
        val result = read("show expenses between 10 and 50")
        assertEquals(10.0, result.filter.min!!, 0.001)
        assertEquals(50.0, result.filter.max!!, 0.001)
    }

    @Test fun asksClarificationInsteadOfGuessingForUnknownMoneyQuestion() {
        val result = read("what is my crypto portfolio worth?")
        assertEquals("chat", result.kind)
        assertTrue(result.reply.isNotBlank())
    }

    @Test fun whichPersonQuestionOffersEveryName() =
        assertEquals(listOf("Salim Khan", "Salim Raza", "Nargis Salim Rashid"),
            NativeChatEngine.nameChoices("Which Salim do you mean: Salim Khan, Salim Raza or Nargis Salim Rashid?"))

    @Test fun aurSunaoIsAGreetingNotAReport() {
        listOf("ar sunao", "aur sunao", "or sunao bhai", "sunao").forEach {
            assertEquals(it, "chat", read(it).kind)
            assertEquals(it, "All good! What should I note?", read(it).reply)
            assertTrue(it, NativeChatEngine.isSmallTalk(it))
        }
    }

    @Test fun howAreYouSpellingsAndNodsAreSmallTalk() {
        assertEquals("Good, you?", read("kese ho").reply)
        listOf("kase ho", "kasy ho", "kesay ho", "kse ho").forEach { assertEquals(it, "Good, you?", read(it).reply) }
        assertEquals("chat", read("kesy ho").kind)
        assertEquals("Great! How can I help?", read("good").reply)
        assertEquals("Great! How can I help?", read("alhamdulillah theek").reply)
        for (nod in listOf("acha", "ok", "theek hai")) {
            val r = read(nod)
            assertEquals(nod, "chat", r.kind)
            assertEquals(nod, "Okay 👍", r.reply)
        }

}

    /** Days back from [now] (a Friday) of the day said in [text]; null when none. */
    private fun back(text: String) = Parser.extractDate(text, now).first?.let { Math.round((now - it) / 86_400_000.0) }

    @Test fun aWeekdayIsTheLatestSuchDayNeverAName() {
        assertEquals(0L, back("juma ko 500 ka petrol"))
        assertEquals(7L, back("pichle juma 15 ka nashta"))
        assertEquals(5L, back("itwar ko 700 ka gosht"))
        assertEquals(1L, back("guzishta jumeraat ko 300 ka khana"))
        assertEquals(6L, back("saturday 800 ka kapra"))
        assertEquals(1L, back("electricity bill 3500 paid last thursday"))
        assertEquals(7L, back("ek hafta pehle 1000 ka rashan"))
        assertEquals(3L, back("aaj se 3 din pehle 250 ka doodh"))
        // The day's words are cut from what was bought.
        assertEquals("15 ka nashta", Parser.extractDate("pichle juma ko 15 ka nashta", now).second.trim())
        assertEquals("kiraya 15000", Parser.extractDate("pichli 5 tareekh ko kiraya 15000", now).second.trim())
        // Someone's name, not a day; and no day said.
        assertEquals(null, back("juma khan ko 500 diye"))
        assertEquals(null, back("peer sahab ko 500 diye"))
        assertEquals(null, back("kuch din pehle chai 50"))
        // The older rules date it too, and save no one called "Jumma".
        val e = Parser.parse("jumma ko 500 ka petrol", now).entries.single()
        assertEquals(500.0, e.amount, 0.01)
        assertTrue(e.person.isBlank() && now - e.date < 86_400_000L)
    }

    @Test fun anAmountSaidInPartsIsOne() {
        assertEquals("5500 ka rashan", Parser.joinAmounts("5 hazar 500 ka rashan"))
        assertEquals("120000 ki car repair", Parser.joinAmounts("1 lakh 20 hazar ki car repair"))
        assertEquals("350 ki dawai", Parser.joinAmounts("3 sau 50 ki dawai"))
        // A count after it, or a bigger number, is its own.
        assertEquals("2 hazar 3 bori cement", Parser.joinAmounts("2 hazar 3 bori cement"))
        assertEquals("2 hazar 3000", Parser.joinAmounts("2 hazar 3000"))
        assertEquals(5500.0, Parser.parse("5 hazar 500 ka rashan", now).entries.single().amount, 0.01)
        // "daal do" is putting it in the books, not lentils.
        assertEquals(Cat.KHANA, Parser.parse("15 ka nashta daal do", now).entries.single().category)
        assertFalse(Parser.parse("15 ka nashta daal do", now).entries.single().item.contains("Groceries"))
    }

    @Test fun scriptWordsAreReadAsTheAppKnowsThem() {
        assertTrue(Translit.toRoman("कमीशन आया 1500").startsWith("commission "))
        assertTrue(Translit.toRoman("کمیشن آیا 1500").startsWith("commission "))
        assertEquals("aaj 30 ka dinner", Translit.toRoman("आज 30 का डिनर"))
        assertEquals("tees rupaye lunch", Translit.toRoman("तीस रुपये लंच"))
        assertEquals("hamid ko 2000 advance diya", Translit.toRoman("हामिद को 2000 एडवांस दिया"))
        assertEquals("juma ko 500 ka petrol", Translit.toRoman("جمعہ کو 500 کا پیٹرول"))
        // Question words, not names: letter by letter "کہاں" reads "khan".
        assertTrue(Translit.toRoman("حامد کہاں ہے").endsWith(" kahan hai"))
        assertEquals("kaun kab kyun", Translit.toRoman("کون کب کیوں"))
        assertTrue(Translit.toRoman("نرگس کو 2000 پکی اینٹ دی 12000 کے حساب سے").endsWith("pakki eent di 12000 ke hisab se"))
    }

    // ---- talk with a number is no new entry for the older rules either (no AI)

    @Test fun talkWithANumberIsNeverANewEntry() {
        for (q in listOf("mere 3 bachay hain", "meri salary 50000 hai", "hum 5 log hain ghar mein", "main 1995 mein paida hua", "1000 baar shukriya",
                "aaj 40 degree garmi hai", "mera beta 10 saal ka hai", "petrol ka rate 280 hai", "jeb mein 2000 bache hain", "testing 123", "20 litre diesel",
                "maine 500 diye", "200 ka note"))
            assertEquals(q, "chat", read(q).kind)
        // A real entry still is one.
        assertEquals("entry", read("chai 50").kind)
        assertEquals("entry", read("petrol 500 ka dalwaya").kind)
    }

    @Test fun aPlanACheckOrADoubtIsNoEntry() {
        for (q in listOf("kal 500 ka petrol dalwana hai", "kal 300 ka doodh lunga", "i will pay 3500 bill tomorrow", "petrol 500 ka dalwaun ya 1000 ka",
                "hamid ko 5000 dene hain"))
            read(q).let { assertEquals(q, "chat", it.kind); assertTrue(q, it.reply.contains("once it is done")) }
        for (q in listOf("hamid ko 500 diye the na", "hamid ko 500 diye ya nahi", "hamid ko 500 diye the shayad", "hamid ko 500 nai diye"))
            assertEquals(q, "chat", read(q).kind)
    }

    // ---- with no AI, the older engine answers talk with a line: no entry, change, delete or list

    private val people = listOf("Hamid Akram", "Nargis Salim Rashid", "Salim Khan", "Salim Raza")
    private val books = entries + listOf(
        Entry("work", Type.PURCHASE, 20_000.0, Cat.PRODUCTION, "Kachi eent", "Hamid Akram", "", now, now, qty = 20_000.0, unit = "1000", rate = 1_000.0),
        Entry("sale", Type.SALE, 60_000.0, Cat.SALES, "Pakki eent", "Nargis Salim Rashid", "", now, now, qty = 5_000.0, unit = "1000", rate = 12_000.0)
    )

    private fun older(text: String) = NativeChatEngine.interpret(text, books, people, now = now)

    @Test fun talkWithANumberIsNoEntry() {
        for (q in listOf("mujhe 2 din se bukhar hai", "mera phone number 03001234567 hai", "5 minute ruko", "mera beta 10 saal ka hai",
            "mere paas 5000 hain", "petrol 300 ka hai aaj kal?", "kya 500 ka petrol mehnga hai"))
            assertEquals(q, "chat", older(q).kind)
        for (q in listOf("chai 50", "kal 40 ka khana kha", "hamid ko 5000 diye", "petrol 60 aur chai 20", "nargis se 20000 wapis mile"))
            assertEquals(q, "entry", older(q).kind)
    }

    @Test fun talkAboutAThingIsNoLookup() {
        for (q in listOf("petrol mehnga ho gaya hai", "beta school gaya hai", "nargis ko phone karo", "bijli chali gayi", "kharcha pani chal raha hai",
            "batao 300 ka khana zyada hai?", "1000 ka petrol kitne litre aata hai", "agar main 500 roz kharch karun to mahine ka kitna",
            "aaj dukan 9 baje kholi", "kal se dukan kholo 8 baje", "find my phone", "search karo google pe", "pakistan ka capital kya hai",
            "meeting ki summary likh do", "hisab chukta kar diya"))
            older(q).let { assertEquals(q, "chat", it.kind); assertFalse(q, it.reply.startsWith("Spent")) }
        for (q in listOf("petrol", "aaj ka kharcha", "is mahine ka kharcha kitna hai", "kal ka kharcha kya tha", "petrol dikhao", "pichle hafte ka petrol",
            "last 5 entries", "is saal ka kharcha kholo"))
            assertEquals(q, "ask", older(q).kind)
    }

    @Test fun moneyWithNoAmountAsksHowMuch() {
        for (q in listOf("petrol dalwaya", "salary mil gayi", "bijli ka bill bhara"))
            older(q).let { assertEquals(q, "chat", it.kind); assertTrue(q, it.reply.startsWith("How much?")) }
        for (q in listOf("zubair ghar chala gaya", "cash in hand", "paise nahi hain", "samjh nahi aaya"))
            older(q).let { assertEquals(q, "chat", it.kind); assertFalse(q, it.reply.startsWith("How much?")) }
    }

    @Test fun talkIsNoChangePlan() {
        for (q in listOf("kal hamid ki shaadi hai", "hamid aaj kaam pe nahi aaya", "100% sahi hai", "kuch samajh nahi aa raha", "internet nahi chal raha",
            "ye app bekar hai kuch samajh nahi aata"))
            assertEquals(q, "chat", older(q).kind)
        for (q in listOf("petrol 60 nahi 50 tha", "lunch nahi dinner tha", "petrol parson ka tha"))
            assertEquals(q, "plan", older(q).kind)
    }

    @Test fun howToDeleteIsExplainedNotDone() {
        for (q in listOf("entry kaise delete karte hain", "how do i delete an entry", "kya tum delete kar sakte ho", "delete wala button kahan hai"))
            assertEquals(q, "To delete an entry, long-press it, then tap Delete.", older(q).reply)
        for (q in listOf("chat kaise clear karte hain", "kya chat clear ho sakti hai", "chat clear karo"))
            assertTrue(q, older(q).reply.startsWith("To clear the chat"))
        assertEquals("delete", older("petrol wali entry delete karo").kind)
        assertEquals("chat", older("purani baatein delete karo").kind)
    }

    @Test fun onlyAnEntryPointedAtIsReread() {
        for (q in listOf("petrol pump wala galat tha", "last time galat hua tha"))
            assertTrue(q, older(q).kind != "reread")
        assertEquals("reread", older("petrol wali entry galat hai").kind)
    }

    @Test fun aPaymentIsSetOnlyOnASavedSaleOrPurchase() {
        for (q in listOf("paise nahi hain", "mere paas paise nahi hain", "cash nahi hai abhi", "hamid aaj kaam par nahi aaya"))
            assertEquals(q, "chat", older(q).kind)
        assertEquals("entry", older("pakki eent ke pese nahi mile").kind)
    }

    @Test fun moneyOnAnAccountAsksWhichWayItWent() {
        older("nargis ke khate mein 10000 jama kar do").let { assertEquals("chat", it.kind); assertTrue(it.reply, it.reply.startsWith("Did you give 10000 to Nargis Salim Rashid")) }
        older("hamid ko customer khate mein daal do").let { assertEquals("chat", it.kind); assertTrue(it.reply, it.reply.contains("Customers")) }
    }

    @Test fun theAppsOwnWordsAreNoThingsAndHisabWithANumberIsNoReport() {
        assertEquals(null, Parser.guessCategory("khata mein 500"))
        assertEquals(Cat.KHANA, Parser.guessCategory("khaana 500")?.first)
        assertTrue(Normalizer.normalize("hamid ko 10000 diye hisab mein").text.contains("hisab"))
        assertTrue(Normalizer.normalize("1100 ke hisab se").text.contains("hisab"))
        assertTrue(Normalizer.normalize("aaj ka hisab").text.contains("summary"))
    }

    @Test fun aNewNameIsNoChoiceOfSavedOnesThatSoundAlike() {
        assertFalse(older("save kar lo Aslam ka number 03211234567").reply.startsWith("Which"))
    }

    @Test fun aSumIsWorkedOutAsTyped() {
        assertEquals("2 plus 2 = 4", older("what is 2 plus 2").reply)
        assertEquals("2 + 2 = 4", older("2 + 2").reply)
    }

    @Test fun theDayAskedAboutIsAnswered() {
        // now is Friday 30 Oct 2026.
        assertEquals("Yesterday was 29 Oct 2026, Thursday.", read("kal kaunsa din tha").reply)
        assertEquals("Tomorrow is 31 Oct 2026, Saturday.", read("kal kaunsa din hai").reply)
        assertEquals("The day before yesterday was 28 Oct 2026, Wednesday.", read("parson kya tareekh thi").reply)
        assertEquals("Today is 30 Oct 2026, Friday.", read("aaj ki date kya hai").reply)
        assertEquals("It is October 2026.", read("aaj kaun sa mahina hai").reply)
        assertEquals("12:00 PM", read("time kya hua").reply)
        assertFalse(read("kitne baje iftar hai").reply.contains("12:00"))
    }

    @Test fun howAreYouNeedsSomeoneToAskAbout() {
        for (q in listOf("kaise ho", "aap kaise hain", "kya haal hai", "bhai sunao kya haal chaal hai sab theek ghar wale kaise hain"))
            assertEquals(q, "Good, you?", read(q).reply)
        // How to do something, or how something happened: never "how are you".
        for (q in listOf("backup kaise lein", "currency kaise badlun", "ye kaise hua", "kaise?", "lahore ka mausam kaisa hai", "dark mode kaise lagaye"))
            assertFalse(q, NativeChatEngine.isSmallTalk(q, now))
        assertEquals("Hi! How can I help?", read("hi").reply)
        // "itna hi?" is "only this much?", not hello.
        assertFalse(NativeChatEngine.isSmallTalk("itna hi?", now))
        assertTrue(read("itna hi?").reply != "Hi! How can I help?")
    }

class NativeChatEngineDayQuestionTest {
    private val now = Calendar.getInstance().apply {
        set(2026, Calendar.OCTOBER, 30, 12, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun at(daysAgo: Int) = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, -daysAgo) }.timeInMillis

    private val entries = listOf(
        Entry("tea", Type.KHARCHA, 5.0, Cat.KHANA, "Tea", "", "", at(1), at(1)),
        Entry("fuel", Type.KHARCHA, 60.0, Cat.TRANSPORT, "Petrol", "", "", at(2), at(2)),
        Entry("pay", Type.AAMDANI, 3000.0, Cat.TANKHWAH, "Salary", "", "", at(1), at(1))
    )

    private fun read(text: String, history: List<ChatMessage> = emptyList()) =
        NativeChatEngine.interpret(text, entries, now = now, history = history)

    private fun msg(text: String, user: Boolean) = ChatMessage(text.hashCode().toString(), user, text)

    @Test fun kalKitnaHuwaThaAsksForYesterdaysSpending() {
        val result = read("kal kitna huwa tha")
        assertEquals("ask", result.kind)
        assertEquals("sum", result.what)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertEquals(Query.day("2026-10-29"), result.filter.from)
        assertTrue(result.filter.items.isEmpty())
    }

    @Test fun parsuMeansTheDayBeforeYesterday() {
        val result = read("parsu kitna huwa tha")
        assertEquals("ask", result.kind)
        assertEquals(Query.day("2026-10-28"), result.filter.from)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
    }

    @Test fun detailDoListsThePreviousSearch() {
        val history = listOf(msg("28 oct ko kitna kharcha huwa", true), msg("Spent 60 SAR (1 entry, 28 Oct)", false))
        val result = read("detail do", history)
        assertEquals("ask", result.kind)
        assertEquals("list", result.what)
        assertEquals(setOf(Type.KHARCHA), result.filter.types)
        assertEquals(Query.day("2026-10-28"), result.filter.from)
    }

    @Test fun detailWithoutAPreviousSearchIsNotAGuess() {
        assertEquals(null, read("detail do").filter.from)
    }
}

/** Mistakes the owner marked 👎 in the chat log (names changed). */
class NativeChatEngineNameTest {
    private val contacts = listOf("Hamid Akram", "Hiba", "Nargis Salim Mazhar", "Nargis Salim Rashid", "Kamil Salim Bahadar")

    private fun read(text: String, history: List<ChatMessage> = emptyList()) =
        NativeChatEngine.interpret(text, emptyList(), contacts = contacts, history = history)

    private fun msg(text: String, user: Boolean) = ChatMessage(text.hashCode().toString() + user, user, text)

    /** A greeting or a new name that sounds like Salim ("assalam", "aslam") asks no "Which Salim?". */
    @Test fun greetingsAndAslamAreNotSalim() = listOf("assalam o alaikum bhai kaise hain aap", "mera naam aslam hai", "slm").forEach {
        val r = read(it)
        assertTrue("$it -> ${r.reply}", "Salim" !in r.reply && r.kind != "open")
    }

    @Test fun kyaHalHaiIsSmallTalkNotANameQuestion() {
        val r = read("kya hal hai")
        assertEquals("chat", r.kind)
        assertTrue(r.reply, r.reply.contains("good", ignoreCase = true))
    }

    @Test fun twoMatchingWordsPickThatPerson() {
        val r = read("salim rashid ka khata")
        assertEquals("open", r.kind)
        assertEquals(listOf("Nargis Salim Rashid"), r.filter.persons)
    }

    @Test fun aNewRequestAfterAWhichNameQuestionIsNotForcedIntoTheOldChoice() {
        val history = listOf(msg("kya hal hai", true), msg("Which Hamid Akram or Hiba do you mean?", false))
        val r = read("nargis ka khata", history)
        assertTrue(r.reply, !r.reply.startsWith("Please choose"))
        assertTrue(r.reply, r.reply.contains("Nargis Salim Mazhar") && r.reply.contains("Nargis Salim Rashid"))
    }

    @Test fun answeringWithTheDistinctiveWordsPicksThatName() {
        val history = listOf(
            msg("nargis ka khata", true),
            msg("Which Nargis Salim Mazhar or Nargis Salim Rashid do you mean?", false)
        )
        val r = read("Deepak Salim Rashid", history)
        assertEquals("open", r.kind)
        assertEquals(listOf("Nargis Salim Rashid"), r.filter.persons)
    }

    @Test fun urduScriptNameOpensTheKhata() {
        val r = read("نرگس سلیم راشد کا کھاتہ")
        assertEquals("open", r.kind)
        assertEquals(listOf("Nargis Salim Rashid"), r.filter.persons)
    }

    @Test fun urduShowTransactionsListsEntries() {
        val r = read("مجھے ٹرانزیکشن دکھاؤ")
        assertEquals("ask", r.kind)
        assertEquals("list", r.what)
        assertTrue(r.filter.items.toString(), r.filter.items.isEmpty())
    }
}

class NameChoicesTest {
    @Test fun readsTheNamesOfferedInAWhichQuestion() {
        assertEquals(
            listOf("Nargis Salim Mazhar", "Nargis Salim Rashid"),
            NativeChatEngine.nameChoices("Which Nargis Salim Mazhar or Nargis Salim Rashid do you mean?")
        )
        assertEquals(listOf("Hamid", "Hiba", "Kamil"), NativeChatEngine.nameChoices("Please choose one saved name: Hamid or Hiba or Kamil."))
    }

    @Test fun otherAnswersOfferNoChoices() {
        assertTrue(NativeChatEngine.nameChoices("Spent 79 SAR (3 entries, 28 Oct)").isEmpty())
        assertTrue(NativeChatEngine.nameChoices("Which one do you mean? Give the date or amount").isEmpty())
    }

    @Test fun tappingANameOpensThatKhata() {
        val contacts = listOf("Nargis Salim Mazhar", "Nargis Salim Rashid")
        val history = listOf(
            ChatMessage("u", true, "nargis ka khata"),
            ChatMessage("a", false, "Which Nargis Salim Mazhar or Nargis Salim Rashid do you mean?")
        )
        val r = NativeChatEngine.interpret("Nargis Salim Rashid ka khata", emptyList(), contacts = contacts, history = history)
        assertEquals("open", r.kind)
        assertEquals(listOf("Nargis Salim Rashid"), r.filter.persons)
    }
}

/** Only sentences the local engine cannot read are offered to Groq. */
class NativeChatEngineUnsureTest {
    private fun read(text: String) = NativeChatEngine.interpret(text, emptyList(), contacts = listOf("Hamid Akram"))

    @Test fun gibberishIsMarkedUnsure() = assertTrue(read("blorp zingle").unsure)

    @Test fun understoodMessagesAreNotUnsure() {
        assertTrue(!read("kya hal hai").unsure)
        assertTrue(!read("hello").unsure)
        assertTrue(!read("aaj kitna kharcha huwa").unsure)
    }
}

class NativeChatEngineAfterDatedEntryTest {
    @Test fun aDayAndANameFindTheEntryToPutTheNewOneAfter() {
        val day = Query.day("2026-10-22")!!
        val paid = Entry("k1", Type.DIYA, 315.0, Cat.UDHAAR, "Loans", "Kamran Aslam", "", day + 36_000_000L, day)
        val r = NativeChatEngine.interpret("22 oct kamran wali entry k bad 170 riyal food mess ka dalo", listOf(paid),
            listOf("Kamran Aslam"), now = Query.day("2026-11-04")!!)
        assertEquals("entry_after", r.kind)
        assertEquals(setOf("k1"), r.filter.ids)
    }
}

class QueryPersonInNoteTest {
    @Test fun aPersonIsFoundInABankEntrysNote() {
        val sent = Entry("s1", Type.KHARCHA, 300.0, Cat.GHAR, "Sent home", "", "To Saleem Butt · D360", 1L, 1L)
        val other = Entry("s2", Type.KHARCHA, 20.0, Cat.KHANA, "Lunch", "", "Lunch", 2L, 2L)
        val hits = Query.select(listOf(sent, other), Query.Filter(persons = listOf("Saleem Butt")))
        assertEquals(listOf("s1"), hits.map { it.id })
    }

    @Test fun aWordFromSavedEntriesFindsThemWhateverTheSpacing() {
        val sent = Entry("s1", Type.KHARCHA, 300.0, Cat.GHAR, "Sent home", "", "To Saleem Butt · Easy Paisa", 1L, 1L)
        val bare = NativeChatEngine.interpret("easypaisa", listOf(sent))
        assertEquals("ask", bare.kind)
        assertEquals(listOf("s1"), Query.select(listOf(sent), bare.filter).map { it.id })
        val long = NativeChatEngine.interpret("easypaisa me jitni b transaction hoi hain dikhao", listOf(sent))
        assertEquals(listOf("easypaisa"), long.filter.items)
    }

    @Test fun moneySentToPakistanIsSentHome() {
        val r = NativeChatEngine.interpret("saleem butt ko jitny b Pakistan bhejy hain dikhao", emptyList(), listOf("Saleem Butt"))
        assertEquals(setOf(Cat.GHAR), r.filter.cats)
        assertTrue(r.filter.items.isEmpty())
    }

    @Test fun theWordNameIsNotSearchedFor() {
        val r = NativeChatEngine.interpret("saleem butt name se entry dikhao", emptyList(), listOf("Saleem Butt"))
        assertEquals("ask", r.kind)
        assertTrue(r.filter.items.isEmpty())
        assertEquals(listOf("Saleem Butt"), r.filter.persons)
    }
}

class NativeChatEngineKhataCommandsTest {
    private val contacts = listOf("Hamid Akram", "Nargis Salim Rashid", "Haji Kamran Saeed", "Kamran Aslam")
    private fun read(text: String) = NativeChatEngine.interpret(text, emptyList(), contacts)

    @Test fun renamesAKhataByItsSavedName() {
        val r = read("Hamid Akram ka naam Hamid Akram Khan kar do")
        assertEquals("rename_khata", r.kind)
        assertEquals("party", r.set["kind"])
        assertEquals("Hamid Akram", r.set["from"])
        assertEquals("Hamid Akram Khan", r.set["to"])
    }

    @Test fun mergesAWholeKhataIntoAnother() {
        val r = read("Hamid Akram ka khata Nargis Salim Rashid me merge kar do")
        assertEquals("move_khata", r.kind)
        assertEquals("Hamid Akram", r.set["from"])
        assertEquals("party", r.set["toKind"])
        assertEquals("Nargis Salim Rashid", r.set["to"])
    }

    @Test fun aBareNameOpensItsKhataOrAsksWhichOne() {
        val one = read("kamran saeed")
        assertEquals("open", one.kind)
        assertEquals(listOf("Haji Kamran Saeed"), one.filter.persons)
        assertTrue(read("kamran").reply.startsWith("Which "))
    }

    @Test fun plainSumsAreAnswered() {
        assertTrue(read("2 aur 2 kitna hota hai").reply.endsWith("= 4"))
        assertEquals("chat", read("5 x 12").kind)
    }

    @Test fun esMahinyIsThisMonth() {
        val r = read("es mahiny")
        assertEquals("ask", r.kind)
        assertTrue(r.filter.from != null)
    }
}

class NativeChatEngineMoveByAmountTest {
    private val entries = listOf(
        Entry("t1", Type.TRANSFER_IN, 2000.0, Cat.OTHER, "Transfer", "Hamid Akram", "From Hamid Akram", 1L, 1L),
        Entry("t2", Type.TRANSFER_IN, 5000.0, Cat.OTHER, "Transfer", "Nargis Salim Rashid", "From Nargis", 2L, 2L),
        Entry("t3", Type.TRANSFER_IN, 600.0, Cat.OTHER, "From Al Rajhi", "", "Own account", 3L, 3L),
        Entry("i1", Type.AAMDANI, 3500.0, Cat.TANKHWAH, "Noor Building Contracting LTD", "", "Payment", 4L, 4L),
        Entry("i2", Type.AAMDANI, 1500.0, Cat.TANKHWAH, "Sitara Paint Works Est", "", "Payment", 5L, 5L)
    )
    private val history = listOf(
        ChatMessage("u1", true, "8 jul ki entries"),
        ChatMessage("a1", false, "Transfer 2,000 · Transfer 5,000 · From Al Rajhi 600", listIds = listOf("t1", "t2", "t3"))
    )

    @Test fun shownRowsPickedByAmountGoToAnIncomeKhataNamedByItsFirstWords() {
        val r = NativeChatEngine.interpret("2000 and 5000 wali entry Noor building contracting me move kr do", entries, history = history)
        assertEquals("to_khata", r.kind)
        assertEquals(setOf("t1", "t2"), r.filter.ids)
        assertEquals("income", r.set["kind"])
        assertEquals("Noor Building Contracting LTD", r.set["name"])
    }
}

class NativeChatEngineMoveShownTest {
    private val contacts = listOf("Haji Ashiq", "Ali Abrar", "Ali Raza", "Hamid Akram")
    private val history = listOf(
        ChatMessage("u1", true, "chai ki entries"),
        ChatMessage("a1", false, "28 Oct · Chai · 5 SAR\n27 Oct · Chai · 6 SAR\n26 Oct · Chai · 7 SAR", listIds = listOf("e1", "e2", "e3"))
    )
    private fun read(text: String) = NativeChatEngine.interpret(text, emptyList(), contacts, history = history)

    @Test fun numberedEntryGoesToTheNamedKhata() {
        val r = read("3 no entry haji ashiq me bhej do")
        assertEquals("to_khata", r.kind)
        assertEquals(setOf("e3"), r.filter.ids)
        assertEquals("Haji Ashiq", r.set["person"])
    }

    @Test fun severalNumbersAndAnyVerb() {
        val r = read("2 aur 3 number wali entry Hamid Akram ko move kar do")
        assertEquals(setOf("e2", "e3"), r.filter.ids)
        assertEquals("Hamid Akram", r.set["person"])
        assertEquals(setOf("e1", "e2", "e3"), read("ye sab Hamid Akram ke khata me rakh do").filter.ids)
    }

    @Test fun oneEntryOfManyAsksWhichNumber() {
        val r = read("ye entry Hamid Akram ko send kar do")
        assertEquals("chat", r.kind)
        assertTrue(r.reply.contains("number"))
        assertTrue(read("5 no entry Hamid Akram ko bhej do").reply.contains("entry number 5"))
    }

    @Test fun partOfANameSharedByTwoOffersBoth() {
        val r = read("3 no entry ali me bhej do")
        assertEquals("chat", r.kind)
        assertEquals(listOf("Ali Abrar", "Ali Raza"), NativeChatEngine.nameChoices(r.reply))
        // The tap repeats the command with the full name.
        assertEquals("Ali Raza", read("3 no entry ali me bhej do Ali Raza").set["person"])
    }

    @Test fun sendingMoneyIsStillAnEntry() {
        assertTrue(read("Hamid Akram ko 500 bhej diye").kind != "to_khata")
    }

    @Test fun rowNumbers() {
        assertEquals(listOf(3), NativeChatEngine.rowNumbers("3rd entry"))
        assertEquals(listOf(2), NativeChatEngine.rowNumbers("entry 2 bhej do"))
        assertEquals(listOf(3), NativeChatEngine.rowNumbers("teesri entry"))
        assertEquals(emptyList<Int>(), NativeChatEngine.rowNumbers("50 wali entry"))
    }
}

class NativeChatEngineNameAnswerTest {
    private val contacts = listOf("Shahbaz", "Qaisar Shahbaz Ghulam")

    @Test fun exactSavedNameOpensThatKhata() {
        val r = NativeChatEngine.interpret("Shahbaz ka khata", emptyList(), contacts)
        assertEquals("open", r.kind)
        assertEquals(listOf("Shahbaz"), r.filter.persons)
    }

    @Test fun pickingTheNameFinishesTheEntryThatAsked() {
        val history = listOf(
            ChatMessage("u1", true, "170 riyal food mess after shabaz return 315 on the same day"),
            ChatMessage("a1", false, "Which Shahbaz or Qaisar Shahbaz Ghulam do you mean?")
        )
        // Shahbaz's 315 is saved, so the finished sentence puts the 170 right after it.
        val back = Entry("b1", Type.WAPIS_MILA, 315.0, Cat.UDHAAR, "Loans", "Shahbaz", "", 1_000_000L, 1_000_000L)
        val r = NativeChatEngine.interpret("Shahbaz ka khata", listOf(back), contacts, history = history)
        assertEquals("entry_after", r.kind)
        assertEquals(setOf("b1"), r.filter.ids)
    }
}

class NativeChatEngineAfterEntryTest {
    private val contacts = listOf("Shahbaz", "Qaisar Shahbaz Ghulam")
    private val back = Entry("b1", Type.WAPIS_MILA, 315.0, Cat.UDHAAR, "Loans", "Shahbaz", "Shahbaz returned", 1_000_000L, 1_000_000L)
    private val other = Entry("o1", Type.KHARCHA, 40.0, Cat.KHANA, "Lunch", "", "lunch", 2_000_000L, 2_000_000L)

    @Test fun newEntriesGoRightAfterTheNamedOne() {
        val r = NativeChatEngine.interpret("315 wali entry k bad 170 riyal ka food mess ar 15 riyal ka wifi bill dal do", listOf(back, other), contacts)
        assertEquals("entry_after", r.kind)
        assertEquals(setOf("b1"), r.filter.ids)
        assertTrue(r.text.startsWith("170"))
    }

    @Test fun englishAfterWithAPerson() {
        val r = NativeChatEngine.interpret("170 riyal food mess after shabaz return 315 on the same day", listOf(back, other), contacts)
        assertEquals("entry_after", r.kind)
        assertEquals(setOf("b1"), r.filter.ids)
        assertTrue(r.text.startsWith("170") && "after" !in r.text && "315" !in r.text)
    }
}

class NativeChatEngineMoveCategoryTest {
    private fun e(id: String, cat: Cat, item: String) = Entry(id, Type.KHARCHA, 10.0, cat, item, "", "POS purchase", 0L, 0L)
    private val entries = listOf(e("m1", Cat.OTHER, "Mahnaz Parveen Est"), e("m2", Cat.OTHER, "Mahnaz Parveen Est"), e("x", Cat.OTHER, "Smart Memory"), e("f", Cat.KHANA, "Mahnaz Parveen Est"))

    @Test fun otherEntriesOfANameGoToFood() {
        val r = NativeChatEngine.interpret("other me jo mahnaz parveen ki entry hain wo food me move karo", entries)
        assertEquals("change", r.kind)
        assertEquals(setOf("m1", "m2"), r.filter.ids)
        assertEquals("food", r.set["category"])
        val r2 = NativeChatEngine.interpret("expense me jo other wali entry me mahnaz parveen name se jitni b entry hain wo food me dal do", entries)
        assertEquals(setOf("m1", "m2"), r2.filter.ids)
    }
}

class ParserCashWordTest {
    @Test fun cashLearnedByMistakeNeverMakesAPaymentAnExpense() {
        val before = Parser.learned
        val people = Parser.knownPeople
        try {
            Parser.learned = mapOf("cash" to (Cat.TRANSPORT to "Brake shoe"), "lakh" to (Cat.TRANSPORT to "Brake shoe"))
            Parser.knownPeople = setOf("ashraf")
            for (t in listOf("ashraf ne 100000 cash diya", "ashraf ne 1 lakh cash diya")) {
                val e = (Parser.parse(t).entries + Parser.parse(t).unclear).single()
                assertEquals(t, 100000.0, e.amount, 0.001)
                assertEquals(t, "Ashraf", e.person)
                assertTrue(t, e.type == Type.LIYA || e.type == Type.WAPIS_MILA)
            }
        } finally {
            Parser.learned = before
            Parser.knownPeople = people
        }
    }

}

class ParserProductionTest {
    @Test fun kilnCostsGoToProductionUnderTheirStep() {
        for ((t, item) in listOf("koila 42 ton 420000" to "Fuel", "thapai 180000" to "Moulding", "bharai 60000" to "Loading", "nikasi 45000" to "Unloading")) {
            val e = (Parser.parse(t).entries + Parser.parse(t).unclear).single()
            assertEquals(t, Cat.PRODUCTION, e.category)
            assertEquals(t, item, e.item)
            assertEquals(t, Type.KHARCHA, e.type)
        }
    }
}

/** Shampoo said the way people type it still goes to Personal care, not Other. */
class ParserShampooSpellingTest {
    @Test fun shampooSpellingsArePersonalCare() {
        for (t in listOf("shampu 15", "shampo 20", "shampoo 30", "sabun 10"))
            assertEquals(t, Cat.PERSONAL, Parser.parse(t).entries.single().category)
    }
}

/** What the phone's voice writes wrongly is fixed before the chat reads it; typed text is left alone. */
class VoiceFixTest {
    @Test fun romanUrduUrduAndHindiAreTheAppsOwn() {
        assertTrue(Normalizer.localTongue("hamid ko 500 diye", "hamid ko 500 diye"))
        assertTrue(Normalizer.localTongue("sab sae chal raha hqu", "sab sae chal raha hqu"))
        assertTrue(Normalizer.localTongue("حامد کو 500 دیے", "hamid ko 500 diye"))
        assertTrue(Normalizer.localTongue("हामिद को 500 दिए", "hamid ko 500 diye"))
        assertFalse(Normalizer.localTongue("I gave Hamid 500", "I gave Hamid 500"))
        assertFalse(Normalizer.localTongue("أعطيت حامد 500", "atayt hamid 500"))
        assertFalse(Normalizer.localTongue("j'ai donné 500 à Hamid", "j'ai donné 500 à Hamid"))
    }

    @Test fun thePhoneListensInTheLanguageThePersonWrites() {
        // Picked in the menu: that one, whatever was typed.
        assertEquals("fr", Normalizer.voiceLanguage("fr", listOf("what did I spend this month")))
        // Urdu, picked, typed or in Roman letters, is heard as Urdu (it knows the names); Hindi as Hindi; Arabic as Arabic.
        assertEquals("ur-PK", Normalizer.voiceLanguage("ur-PK", listOf("what did I spend this month")))
        assertEquals("ur-PK", Normalizer.voiceLanguage("", listOf("chai 50", "hamid ko 500 diye", "is mahine kitna kharcha hua")))
        assertEquals("ur-PK", Normalizer.voiceLanguage("", listOf("چائے 50", "حامد کو 500 دیے")))
        assertEquals("hi-IN", Normalizer.voiceLanguage("", listOf("चाय 50")))
        assertEquals("ar", Normalizer.voiceLanguage("", listOf("كم صرفت هذا الشهر")))
        // English, or nothing typed yet: the phone's own language.
        assertEquals("", Normalizer.voiceLanguage("", listOf("how much did I spend this month", "show my last 5 entries")))
        assertEquals("", Normalizer.voiceLanguage("", emptyList()))
    }

    @Test fun usualMishearingsAreFixed() {
        assertEquals("kal Subah nashta Kiya 10 Riyal ka", Normalizer.voiceFix("cal Subah nashta Kiya 10 Riyal ka"))
        assertEquals("Adnan ko 50000 awal eint bechi", Normalizer.voiceFix("Adnan ko 50000 aval int bechi"))
    }

    @Test fun aNameThatSoundsTheSameIsSpelledAsSaved() {
        assertEquals("Adnan ko 500 diye", Normalizer.voiceFix("Adnaan ko 500 diye", listOf("Adnan")))
    }
    }
}
