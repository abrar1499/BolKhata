package com.bolkhata.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Changes to what is saved, read by the app's own assistant ([LocalEdit]): many everyday ways of saying them, on a small made-up ledger. */
class LocalEditTest {
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L
    private val minute = 60_000L

    /** Two workers, a customer, loans and expenses; each test starts from the same books. */
    private inner class Books {
        var entries: List<Entry> = listOf(
            Entry("w1", Type.PURCHASE, 20_000.0, Cat.PRODUCTION, "Kachi eent", "Hamid Akram", "", now - 6 * day, now - 6 * day, qty = 20_000.0, unit = "1000", rate = 1_000.0),
            Entry("a1", Type.DIYA, 50_000.0, Cat.UDHAAR, "Loans", "Hamid Akram", "advance", now - 5 * day, now - 5 * day),
            Entry("w2", Type.PURCHASE, 3_000.0, Cat.PRODUCTION, "Bharai", "Zubair Latif", "", now - 4 * day, now - 4 * day, qty = 10_000.0, unit = "1000", rate = 300.0),
            Entry("s1", Type.SALE, 60_000.0, Cat.SALES, "Pakki eent", "Nargis Salim Rashid", "", now - 4 * day, now - 4 * day, qty = 5_000.0, unit = "1000", rate = 12_000.0),
            Entry("l1", Type.DIYA, 500.0, Cat.UDHAAR, "Loans", "Salim Khan", "", now - 8 * day, now - 8 * day),
            Entry("l2", Type.DIYA, 900.0, Cat.UDHAAR, "Loans", "Salim Raza", "", now - 7 * day, now - 7 * day),
            Entry("l3", Type.DIYA, 1_200.0, Cat.UDHAAR, "Loans", "Mohsin Javed", "", now - 9 * day, now - 9 * day),
            Entry("q1", Type.DIYA, 300.0, Cat.UDHAAR, "Loans", "Bilal Tariq Mehmood", "", now - 12 * day, now - 12 * day),
            Entry("x1", Type.KHARCHA, 60.0, Cat.TRANSPORT, "Petrol", "", "", now - 2 * day, now - 2 * day),
            Entry("x3", Type.KHARCHA, 5.0, Cat.KHANA, "Tea", "", "", now - 1 * day, now - 1 * day),
            Entry("x5", Type.KHARCHA, 80.0, Cat.TRANSPORT, "Petrol", "", "", now - 35 * day, now - 35 * day),
            Entry("i1", Type.AAMDANI, 4_000.0, Cat.TANKHWAH, "Salary", "", "", now - 30 * day, now - 30 * day)
        )
        val base = entries.map { it.id }.toSet()
        val trashed = mutableSetOf<String>()
        var bin = listOf<Entry>()
        var setup = SideSetup(people = mapOf("Hamid Akram" to Sides.STAFF, "Zubair Latif" to Sides.STAFF, "Nargis Salim Rashid" to Sides.CUSTOMERS))
        /** The entries the app's Delete / Cancel popup was shown for. */
        var popup = emptySet<String>()
        val host = AiAgent.Host(
            entries = { entries }, add = { entries = it + entries },
            update = { changed -> entries = entries.map { e -> changed.firstOrNull { it.id == e.id } ?: e } },
            trash = { ids -> trashed += ids; bin = entries.filter { it.id in ids } + bin; entries = entries.filter { it.id !in ids } },
            names = { (entries.map { it.person } + setup.people.keys).map { it.trim() }.filter { it.isNotBlank() }.distinct() },
            currency = "PKR", setup = { setup }, saveSetup = { setup = it },
            trashed = { bin }, restore = { ids -> entries = bin.filter { it.id in ids } + entries; bin = bin.filter { it.id !in ids }; trashed -= ids },
            askTrash = { _, ids -> popup = ids }
        )
        private val history = mutableListOf<String>()
        private var justSaved = emptyList<String>()
        /** The look-up (or pending choice) the last answer left, as the chat passes it on. */
        private var previous = ""
        /** The tools the last message used. */
        val tools = mutableListOf<String>()

        /** The message before: [said] saved [e] a moment ago, with the Saved card as the answer. */
        fun saved(said: String, vararg e: Entry) {
            entries = e.toList() + entries
            justSaved = e.map { it.id }
            history += "Person: $said"
            history += "App: "
        }

        /** One message read by LocalEdit alone, with the chat before it as LocalAgent passes it. */
        fun say(text: String): LocalAgent.Reply? {
            val roman = runCatching { Translit.toRoman(text) }.getOrDefault(text)
            val counted = AiAgent.counted(roman)
            val lastShown = history.lastOrNull { it.startsWith("App: ") }?.removePrefix("App: ").orEmpty()
            val notes = AiAgent.Notes(said = (AiAgent.numbers(roman) + AiAgent.numbers(counted)).distinct(), lastShown = lastShown)
            tools.clear()
            val s = LocalAgent.Said(text, roman, counted, host, now, previous, justSaved, lastShown, history.takeLast(6).joinToString("\n"), notes) { name, _, _ -> tools += name }
            val reply = LocalEdit.read(s)
            history += "Person: $text"
            history += "App: " + reply?.text.orEmpty()
            justSaved = notes.added.toList()
            previous = notes.filter
            return reply
        }

        fun byId(id: String) = entries.firstOrNull { it.id == id }
        fun bookOf(person: String) = Sides.bookOf(person, entries, setup)
    }

    /** Two of one person's entries on one day: the delete lists them, numbered, and does only the one picked. */
    private fun picksOneOfTwo(answer: String, left: List<String>) = Books().run {
        entries = listOf(lent("t1", "Bilal Tariq", 500.0), lent("t2", "Bilal Tariq", 500.0).copy(date = now - 60_000, note = "Kafeel"),
            lent("t3", "Bilal Tariq", 500.0).copy(date = now - 86_400_000L))
        val today = java.text.SimpleDateFormat("d MMM", java.util.Locale.US).format(java.util.Date(now)).lowercase()
        val asked = say("bilal tariq ki $today wali entry delete kar do")!!.text
        assertTrue(asked, asked.startsWith("2 entries like that:") && asked.contains("1. ") && asked.contains("2. "))
        say(answer)
        assertEquals(answer, left, entries.map { it.id }.sorted())
    }

    @Test fun theSecondOfTwo() = picksOneOfTwo("dusri", listOf("t1", "t3"))
    @Test fun theFirstByNumber() = picksOneOfTwo("1", listOf("t2", "t3"))
    @Test fun theDayStillFitsBothSoItAsksAgain() = picksOneOfTwo("sirf ${java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH)} wali", listOf("t1", "t2", "t3"))
    @Test fun bothWhenSaid() = picksOneOfTwo("dono", listOf("t3"))
    @Test fun noneWhenNo() = picksOneOfTwo("nahi", listOf("t1", "t2", "t3"))

    private fun lent(id: String, person: String, amount: Double) = Entry(id, Type.DIYA, amount, Cat.UDHAAR, "Loans", person, "", now, now)
    private fun spent(id: String, item: String, amount: Double, cat: Cat) = Entry(id, Type.KHARCHA, amount, cat, item, "", "", now, now)
    private fun dayOf(ms: Long) = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(ms))

    /** After "hamid ko 500 diye" was saved, [text] makes that entry pass [check], with nothing new saved. */
    private fun fixes(text: String, check: (Entry) -> Boolean) = Books().run {
        saved("hamid ko 500 diye", lent("j1", "Hamid Akram", 500.0))
        val reply = say(text)
        assertTrue("$text: no reply", reply != null && reply.text.isNotBlank())
        val e = byId("j1")!!
        assertTrue("$text: now ${e.type} ${e.person} ${e.amount} ${dayOf(e.date)}", check(e))
        assertEquals("$text: nothing new", base + "j1", entries.map { it.id }.toSet())
    }

    /** [text] is not this reader's kind: it gives null and uses no tool. */
    private fun leaves(text: String, before: Books.() -> Unit = {}) = Books().run {
        before()
        val start = entries
        assertNull("$text was read as a change", say(text))
        assertTrue("$text used " + tools, tools.isEmpty())
        assertEquals(start, entries)
    }

    // ---- the amount just saved

    @Test fun amountWithNahi() = fixes("nahi 400 tha") { it.amount == 400.0 }
    @Test fun amountShort() = fixes("400 tha") { it.amount == 400.0 }
    @Test fun amountEnglish() = fixes("no it was 400") { it.amount == 400.0 }
    @Test fun amountOldAndNew() = fixes("500 nahi 400") { it.amount == 400.0 }
    @Test fun amountMakeIt() = fixes("make it 450") { it.amount == 450.0 }
    @Test fun amountInWords() = fixes("nahi do hazar tha") { it.amount == 2_000.0 }
    @Test fun amountDigitAndWord() = fixes("nahi 2 hazar tha") { it.amount == 2_000.0 }
    @Test fun amountWithK() = fixes("nhi 2k tha") { it.amount == 2_000.0 }
    @Test fun amountUrduScript() = fixes("نہیں 400 تھا") { it.amount == 400.0 }
    @Test fun amountHindiScript() = fixes("नहीं 400 था") { it.amount == 400.0 }
    @Test fun amountEnglishNot() = fixes("it was 400 not 500") { it.amount == 400.0 }
    @Test fun amountShouldBe() = fixes("it should be 450") { it.amount == 450.0 }

    // ---- the day, the person, the kind

    @Test fun dayYesterday() = fixes("ye kal ka tha") { dayOf(it.date) == dayOf(now - day) }
    @Test fun dayUrdu() = fixes("یہ کل کا تھا") { dayOf(it.date) == dayOf(now - day) }
    @Test fun personHindi() = fixes("नहीं ज़ुबैर को दिए थे") { it.person == "Zubair Latif" }
    @Test fun dayShort() = fixes("kal ka tha") { dayOf(it.date) == dayOf(now - day) }
    @Test fun dayBeforeYesterday() = fixes("ye parso ki entry thi") { dayOf(it.date) == dayOf(now - 2 * day) }
    @Test fun daysAgo() = fixes("ye 3 din pehle ka tha") { dayOf(it.date) == dayOf(now - 3 * day) }
    @Test fun amountAndDayTogether() = fixes("nahi 400 tha aur kal ka") { it.amount == 400.0 && dayOf(it.date) == dayOf(now - day) }
    @Test fun personSaved() = fixes("ye zubair ko diye thay") { it.person == "Zubair Latif" && it.amount == 500.0 }
    @Test fun personEnglish() = fixes("it was zubair") { it.person == "Zubair Latif" }
    @Test fun personSwapped() = fixes("hamid nahi zubair ko") { it.person == "Zubair Latif" }
    @Test fun personNotSavedYet() = fixes("ye farooq ko diye thay") { it.person == "Farooq" }
    @Test fun voiceFiller() = fixes("umm nahi wo 400 tha") { it.amount == 400.0 }

    @Test fun personAskedWhichSalim() = Books().run {
        saved("hamid ko 500 diye", lent("j1", "Hamid Akram", 500.0))
        assertTrue('?' in say("ye salim ko diye the")!!.text)
        say("salim khan")
        assertEquals("Salim Khan", byId("j1")!!.person)
    }

    @Test fun receivedNotPaid() = fixes("nahi, mile thay") { it.type == Type.WAPIS_MILA && it.person == "Hamid Akram" }
    @Test fun spendingNotALoan() = fixes("ye food mein daal do") { it.type == Type.KHARCHA && it.category == Cat.KHANA }

    @Test fun aNewPersonIsNotARename() = Books().run {
        saved("tariq ko 5000 udhaar diya", lent("j1", "Bilal Tariq Mehmood", 5_000.0))
        say("ye naya tariq hai")
        assertEquals("Tariq", byId("j1")!!.person)
        assertEquals("Bilal Tariq Mehmood", byId("q1")!!.person)
    }

    @Test fun intoAPersonsAccount() = Books().run {
        saved("zubair ko 700 diye", lent("j1", "Zubair Latif", 700.0))
        say("ye hamid ke khate mein daal do")
        assertEquals("Hamid Akram", byId("j1")!!.person)
    }

    // ---- work: the count or the rate, never the amount alone

    private fun work() = Entry("j1", Type.PURCHASE, 3_000.0, Cat.PRODUCTION, "Kachi eent", "Hamid Akram", "", now, now, qty = 3_000.0, unit = "1000", rate = 1_000.0)

    @Test fun workCount() = Books().run {
        saved("hamid ne 3000 kachi eent dali", work())
        say("nahi 3500 thi")
        byId("j1")!!.let { assertEquals(3_500.0, it.qty, 0.01); assertEquals(3_500.0, it.amount, 0.01) }
    }

    @Test fun workRate() = Books().run {
        saved("hamid ne 3000 kachi eent dali", work())
        say("rate 1100 tha")
        byId("j1")!!.let { assertEquals(1_100.0, it.rate, 0.01); assertEquals(3_300.0, it.amount, 0.01) }
    }

    // ---- several just saved

    @Test fun theThingNamedPicksOne() = Books().run {
        saved("petrol 60 aur chai 10", spent("j1", "Petrol", 60.0, Cat.TRANSPORT), spent("j2", "Tea", 10.0, Cat.KHANA))
        say("petrol 70 tha")
        assertEquals(70.0, byId("j1")!!.amount, 0.01)
        assertEquals(10.0, byId("j2")!!.amount, 0.01)
    }

    @Test fun theRightThing() = Books().run {
        saved("chai 15", spent("j1", "Tea", 15.0, Cat.KHANA))
        say("nahi petrol tha")
        byId("j1")!!.let { assertEquals("Petrol", it.item); assertEquals(Cat.TRANSPORT, it.category); assertEquals(15.0, it.amount, 0.01) }
    }

    @Test fun asksWhichThenTheAnswerPicks() = Books().run {
        saved("hamid ko 500 aur zubair ko 300 diye", lent("j1", "Hamid Akram", 500.0), lent("j2", "Zubair Latif", 300.0))
        assertTrue('?' in say("nahi 400 tha")!!.text)
        assertEquals(500.0, byId("j1")!!.amount, 0.01)
        say("hamid wala")
        assertEquals(400.0, byId("j1")!!.amount, 0.01)
        assertEquals(300.0, byId("j2")!!.amount, 0.01)
    }

    // ---- delete

    private fun deletesJust(text: String) = Books().run {
        saved("chai 15", spent("j1", "Tea", 15.0, Cat.KHANA))
        assertTrue(say(text)!!.text.contains("Trash"))
        assertEquals(setOf("j1"), trashed)
    }

    @Test fun deleteJustSaved() = deletesJust("ye delete kar do")
    @Test fun deleteJustSavedTypos() = deletesJust("isko dlt krdo")
    @Test fun deleteJustSavedEnglish() = deletesJust("delete it")
    @Test fun deleteJustSavedUrdu() = deletesJust("یہ ڈیلیٹ کر دو")
    @Test fun deleteJustSavedHindi() = deletesJust("ये डिलीट कर दो")
    @Test fun deleteJustSavedUndo() = deletesJust("undo")

    @Test fun deleteJustSavedVoice() = deletesJust("acha ye wali entry delete kar dein please")
    @Test fun deleteJustSavedCancel() = deletesJust("cancel")
    @Test fun deleteJustSavedCancelKarDo() = deletesJust("cancel kar do")
    @Test fun deleteJustSavedWrittenByMistake() = deletesJust("ghalti se likha")

    /** "cancel" with nothing just saved, or about something else, deletes nothing. */
    @Test fun cancelAloneDeletesNothingElse() = Books().run {
        assertNull(say("cancel"))
        say("order cancel ho gaya")
        saved("chai 15", spent("j1", "Tea", 15.0, Cat.KHANA))
        say("meeting cancel ho gayi")
        assertTrue(trashed.isEmpty())
    }

    @Test fun deleteTheLastSaidAsAWishOrInUrdu() = listOf("mujhe last entry delete karni hai", "آخری اندراج ختم کرو").forEach { text ->
        Books().run {
            entries = listOf(Entry("n9", Type.KHARCHA, 45.0, Cat.KHANA, "Lunch", "", "", now - 2 * minute, now - 2 * minute)) + entries
            say(text)
            assertEquals(text, setOf("n9"), trashed)
        }
    }

    /** "entry kar do chai 40" asks for a new entry; "500 nahi 5000 diye" with no such 500 is one too: both left to the new-entry reader. */
    @Test fun aNewEntryAskedForIsNoChange() {
        leaves("entry kar do chai 40")
        leaves("entry karo petrol 3000")
        listOf("hamid ko 500 nahi 5000 diye", "petrol 500 nahi 600 ka dalwaya").forEach { text ->
            Books().run { val start = entries; assertNull(text, say(text)); assertEquals(text, start, entries) }
        }
    }

    @Test fun whatItShouldBeIsAChange() = Books().run {
        say("hamid ki 50000 wali entry 5000 honi chahiye")
        assertEquals(5_000.0, byId("a1")!!.amount, 0.01)
    }

    @Test fun deleteLastHour() = Books().run {
        entries = listOf(Entry("n1", Type.KHARCHA, 25.0, Cat.KHANA, "Tea", "", "", now - 40 * minute, now - 40 * minute)) + entries
        say("pichle ghante ki entries delete karo")
        assertEquals(setOf("n1"), trashed)
    }

    @Test fun deleteNewest() = Books().run {
        entries = listOf(Entry("n9", Type.KHARCHA, 45.0, Cat.KHANA, "Lunch", "", "", now - 2 * minute, now - 2 * minute)) + entries
        say("akhri entri hta do")
        assertEquals(setOf("n9"), trashed)
    }

    @Test fun deleteLastTwo() = Books().run {
        entries = listOf(Entry("n8", Type.KHARCHA, 45.0, Cat.KHANA, "Lunch", "", "", now - 3 * minute, now - 3 * minute),
            Entry("n9", Type.KHARCHA, 20.0, Cat.KHANA, "Tea", "", "", now - 2 * minute, now - 2 * minute)) + entries
        say("last 2 entries delete karo")
        assertEquals(setOf("n8", "n9"), trashed)
    }

    @Test fun deleteLastMinutes() = Books().run {
        entries = listOf(Entry("n1", Type.KHARCHA, 25.0, Cat.KHANA, "Tea", "", "", now - 3 * minute, now - 3 * minute),
            Entry("n2", Type.DIYA, 700.0, Cat.UDHAAR, "Loans", "Hamid Akram", "", now - 5 * minute, now - 5 * minute)) + entries
        say("pichle 10 minute ki sari entries delete kar do")
        assertEquals(setOf("n1", "n2"), trashed)
    }

    @Test fun deleteNamed() = Books().run {
        say("hamid ko jo 50000 advance diya tha wo delete kar do")
        assertEquals(setOf("a1"), trashed)
    }

    @Test fun deleteNamedEnglish() = Books().run {
        say("delete hamid's 50000 entry")
        assertEquals(setOf("a1"), trashed)
    }

    @Test fun deleteOldByThingAndDay() = Books().run {
        say("kal ki chai wali entry delete karo")
        assertEquals(setOf("x3"), trashed)
    }

    @Test fun deleteOneOfSeveralAsksThenTheAnswerPicks() = Books().run {
        assertTrue('?' in say("petrol ki entry delete karo")!!.text)
        assertTrue(trashed.isEmpty())
        say("60 wali")
        assertEquals(setOf("x1"), trashed)
    }

    @Test fun deleteEverythingAsksThenYes() = Books().run {
        assertTrue("Tap Delete" in say("sari entries delete kar do")!!.text)
        assertTrue(trashed.isEmpty())
        say("haan kar do")
        assertTrue(entries.isEmpty())
    }

    @Test fun deleteEverythingThenNo() = Books().run {
        say("sab entries mita do")
        say("nahi")
        assertTrue(trashed.isEmpty())
        assertEquals(base, entries.map { it.id }.toSet())
    }

    // ---- restore

    private fun bringsBack(text: String) = Books().run {
        saved("chai 15", spent("j1", "Tea", 15.0, Cat.KHANA))
        say("ye delete kar do")
        assertEquals(setOf("j1"), trashed)
        say(text)
        assertTrue("$text did not bring it back", trashed.isEmpty() && byId("j1") != null)
    }

    @Test fun restoreRoman() = bringsBack("wapas le aao")
    @Test fun restoreUrdu() = bringsBack("اسے واپس لاؤ")
    @Test fun restoreEnglish() = bringsBack("bring it back")
    @Test fun restoreUndo() = bringsBack("undo")
    @Test fun restoreUndoDelete() = bringsBack("undo delete")

    // ---- accounts

    @Test fun putNewPersonInStaff() = Books().run { say("akbar ko staff mein daal do"); assertEquals(Sides.STAFF, bookOf("Akbar")) }
    @Test fun putInStaffUrdu() = Books().run { say("اکبر کو سٹاف میں ڈال دو"); assertEquals(Sides.STAFF, bookOf("Akbar")) }
    @Test fun moveSavedPersonHindi() = Books().run { say("ज़ुबैर को सप्लायर में डाल दो"); assertEquals(Sides.SUPPLIERS, bookOf("Zubair Latif")) }
    @Test fun moveWithTypos() = Books().run { say("zubar ko suplier mein kardo"); assertEquals(Sides.SUPPLIERS, bookOf("Zubair Latif")) }
    @Test fun putInStaffEnglish() = Books().run { say("put akbar in staff"); assertEquals(Sides.STAFF, bookOf("Akbar")) }
    @Test fun saidAsAFact() = Books().run { say("akbar hamara worker hai"); assertEquals(Sides.STAFF, bookOf("Akbar")); assertEquals(setOf("Akbar"), setup.people.keys - "Hamid Akram" - "Zubair Latif" - "Nargis Salim Rashid") }
    @Test fun moveSavedPerson() = Books().run { say("zubair ko suppliers mein kar do"); assertEquals(Sides.SUPPLIERS, bookOf("Zubair Latif")) }
    @Test fun moveTwoPeople() = Books().run { say("hamid aur zubair ko customers me dalo"); assertEquals(Sides.CUSTOMERS, bookOf("Hamid Akram")); assertEquals(Sides.CUSTOMERS, bookOf("Zubair Latif")) }
    @Test fun twoAccountsInOneMessage() = Books().run {
        say("akbar ko staff mein daal do aur farhan ko suppliers mein")
        assertEquals(Sides.STAFF, bookOf("Akbar"))
        assertEquals(Sides.SUPPLIERS, bookOf("Farhan"))
    }

    @Test fun aNewWorkerIsNotASavedName() = Books().run {
        say("naya staff rashid hai")
        assertEquals(Sides.STAFF, bookOf("Rashid"))
        assertEquals(Sides.CUSTOMERS, bookOf("Nargis Salim Rashid"))
    }

    @Test fun outOfStaff() = Books().run { say("hamid ko staff se nikal do"); assertEquals(Sides.PEOPLE, bookOf("Hamid Akram")) }

    @Test fun newExpenseAccount() = Books().run {
        say("diesel ka naya expense account banao")
        assertTrue(setup.books.any { it.name == "Diesel" && it.side == Side.EXP && !it.people })
    }

    /** The name is said before the account word; "alehda" (separate) and what to do after it are no part of it. */
    @Test fun newAccountNameLeavesTheRestOut() = Books().run {
        assertEquals("Made the Groceries expense account.", say("groceries ka ek alehda expense khata bana k os me dal do")?.text)
        assertTrue(setup.books.any { it.name == "Groceries" && it.side == Side.EXP })
    }

    @Test fun newIncomeAccountEnglish() = Books().run {
        say("make a new income account rent")
        assertTrue(setup.books.any { it.name == "Rent" && it.side == Side.INC })
    }

    @Test fun newPeopleAccountWithAPerson() = Books().run {
        say("drivers ka naya khata banao aur us mein akbar ko daal do")
        assertEquals("Drivers", bookOf("Akbar"))
    }

    @Test fun anAccountForAPerson() = Books().run { say("akbar ka khata bana do"); assertEquals(Sides.PEOPLE, bookOf("Akbar")); assertTrue("Akbar" in setup.people.keys) }

    @Test fun aGroupWithNoOneAsks() = Books().run { assertTrue('?' in say("drivers ka khata banao")!!.text); assertTrue(setup.books.isEmpty()) }

    // ---- names

    @Test fun renamePerson() = Books().run { say("salim raza ka naam salim raza butt kar do"); assertEquals("Salim Raza Butt", byId("l2")!!.person) }
    @Test fun renameEnglish() = Books().run { say("rename mohsin to mohsin javed khan"); assertEquals("Mohsin Javed Khan", byId("l3")!!.person) }
    @Test fun renameUrdu() = Books().run { say("محسن کا نام محسن علی کر دو"); assertEquals("Mohsin Ali", byId("l3")!!.person) }
    @Test fun renameShortForm() = Books().run { say("hmd ka naam hamid ali kar do"); assertEquals("Hamid Ali", byId("a1")!!.person); assertEquals("Hamid Ali", byId("w1")!!.person) }
    @Test fun renameWithKo() = Books().run { say("mohsin ko mohsin ali kar do"); assertEquals("Mohsin Ali", byId("l3")!!.person) }
    @Test fun renameBadalKe() = Books().run { say("mohsin ka naam badal ke mohsin ali kar do"); assertEquals("Mohsin Ali", byId("l3")!!.person) }

    @Test fun renameAsksWhichSalim() = Books().run {
        assertTrue('?' in say("salim ka naam salim ali kar do")!!.text)
        say("salim khan")
        assertEquals("Salim Ali", byId("l1")!!.person)
        assertEquals("Salim Raza", byId("l2")!!.person)
    }

    @Test fun twoSpellingsOfOnePerson() = Books().run {
        entries = listOf(Entry("h1", Type.DIYA, 100.0, Cat.UDHAAR, "Loans", "Hamid", "", now - day, now - day)) + entries
        say("hamid aur hamid akram ek hi banda hai")
        assertEquals("Hamid Akram", byId("h1")!!.person)
    }

    private fun mergesWork(text: String) = Books().run {
        entries = listOf(Entry("w9", Type.PURCHASE, 4_000.0, Cat.PRODUCTION, "Kachi eent molding", "Hamid Akram", "", now - day, now - day, qty = 4_000.0, unit = "1000", rate = 1_000.0)) + entries
        say(text)
        assertEquals(text, "Kachi eent", byId("w9")!!.item)
        assertEquals("Kachi eent", byId("w1")!!.item)
    }

    @Test fun mergeWorkDirected() = mergesWork("kachi eent molding ko kachi eent mein kar do")
    @Test fun mergeWorkPlain() = mergesWork("kachi eent aur kachi eent molding ek hi hain")
    @Test fun mergeWorkEnglish() = mergesWork("merge kachi eent molding into kachi eent")
    @Test fun mergeWorkJagah() = mergesWork("kachi eent molding ki jagah kachi eent likho")

    // ---- older entries

    @Test fun changeOldWithJagah() = Books().run { say("kal wali chai 5 ki jagah 8 kar do"); assertEquals(8.0, byId("x3")!!.amount, 0.01) }
    @Test fun changeOldWithKo() = Books().run { say("petrol 60 ko 70 kar do"); assertEquals(70.0, byId("x1")!!.amount, 0.01); assertEquals(80.0, byId("x5")!!.amount, 0.01) }
    @Test fun changeOldEnglish() = Books().run { say("change petrol 60 to 70"); assertEquals(70.0, byId("x1")!!.amount, 0.01) }
    @Test fun changeOldSaidTheOtherWay() = Books().run { say("kal wali chai 8 ki thi 5 nahi"); assertEquals(8.0, byId("x3")!!.amount, 0.01) }

    @Test fun changeOldAsksWhichThenTheAnswerPicks() = Books().run {
        assertTrue('?' in say("petrol ki entry 70 kar do")!!.text)
        say("pehli")
        assertEquals(70.0, byId("x1")!!.amount, 0.01)
        assertEquals(80.0, byId("x5")!!.amount, 0.01)
    }

    @Test fun oldEntryToAnotherPerson() = Books().run {
        say("hamid wali advance ki entry zubair ke khate mein daal do")
        assertEquals("Zubair Latif", byId("a1")!!.person)
        assertEquals("Hamid Akram", byId("w1")!!.person)
    }

    @Test fun oldEntryToAnotherPersonAsksWhich() = Books().run {
        assertTrue('?' in say("hamid wali entry zubair ke naam kar do")!!.text)
        say("50000 wali")
        assertEquals("Zubair Latif", byId("a1")!!.person)
        assertEquals("Hamid Akram", byId("w1")!!.person)
    }

    @Test fun changeOldByPerson() = Books().run { say("hamid wali 50000 ki entry 45000 kar do"); assertEquals(45_000.0, byId("a1")!!.amount, 0.01) }

    // ---- not changes: new entries and questions are left to the other readers

    @Test fun newEntriesAreLeft() = listOf(
        "hamid ko 500 diye", "500 hamid ko diye", "diye hamid ko 500", "hamid 500 diye", "hmd 500", "ptrl 60", "gave hamid 500", "hamid ko 500 given",
        "received 2000 from nargis", "hamid ne 500 wapis diye", "kal 200 ka grocery liya", "naya staff rashid hai, usne 5000 kachi eent dali 1100 ke hisab se",
        "nargis ko 4000 pakki eent di aur us ne 10000 diye", "staff ko 5000 tankhwah di", "hamid ko 500 wapas kar diye"
    ).forEach { leaves(it) }

    @Test fun questionsAreLeft() = listOf(
        "how much hamid owes", "hamid ka baqi kitna hai", "staff mein kaun kaun hai", "hamid ka hisab batao", "hamid ke hisab ka pdf bana do",
        "is mahine ka kharcha kitna hai", "kahan kahan laga", "kya hamid staff mein hai?", "hamid staff hai na", "hamid ka naam kya hai",
        "paise wapas lao", "mera naam abrar hai"
    ).forEach { leaves(it) }

    @Test fun moreAfterASaveIsLeft() = listOf("hamid ko 250 diye", "us ne 10000 diye", "hamid ko 500 aur diye", "kal hamid ko 300 diye the", "petrol 70 tha").forEach { text ->
        leaves(text) { saved("hamid ko 250 diye", lent("j1", "Hamid Akram", 250.0)) }
    }

    /** "Open" and "kholo" mean show the account: LocalEdit leaves the message to the look-ups and makes nothing. */
    @Test
    fun openOrKholoLooksAtAnAccountAndMakesNone() = Books().run {
        listOf("hamid ka khata kholo", "open hamid account", "petrol ka khata khol do", "zubair ka khata open karo").forEach { assertNull(it, say(it)) }
        assertEquals(Sides.STAFF, bookOf("Hamid Akram"))
        assertEquals(base, entries.map { it.id }.toSet())
    }

    @Test
    fun aNewAccountCanStillBeOpened() = Books().run {
        say("diesel ka naya expense khata kholo")
        assertTrue("add_account" in tools)
    }

    // ---- safety: nothing deleted, renamed or restored beyond what was asked

    /** "hisab clear / barabar" settles an account: its balance and a question, never a delete; "advance kaat lo" deducts. */
    @Test
    fun settlingIsNotDeleting() {
        listOf("hamid ka hisab clear kar do", "hamid ka hisab barabar ho gaya", "Hamid ka advance kaat lo", "Salim Khan ka hisaab clear").forEach { text ->
            Books().run {
                val r = say(text)?.text.orEmpty()
                assertTrue("$text deleted $trashed", trashed.isEmpty() && "delete_entries" !in tools)
                if ("hamid" in text.lowercase()) assertTrue("$text -> $r", "30,000" in r)
            }
        }
        Books().run {
            assertTrue("?" in say("hamid ka hisab clear kar do")!!.text)
            say("haan")
            assertTrue(trashed.isEmpty())
        }
        // Talk with a delete word deletes nothing; a delete of entries named still does.
        listOf("sab clear hai bhai", "bus nikal gayi", "sab kuch clear ho gaya").forEach { text ->
            Books().run { say(text); assertTrue("$text used $tools", "delete_entries" !in tools && trashed.isEmpty()) }
        }
        Books().run { say("tea delete kar do"); assertEquals(setOf("x3"), trashed.toSet()) }
        Books().run { assertTrue("?" in say("hamid ki entry clear kar do")!!.text); assertTrue(trashed.isEmpty()) }
    }

    /** "saare kharche delete kar do" picks the expenses only and waits on the Delete popup; a yes deletes those. */
    @Test
    fun aKindIsDeletedOnlyAfterTheQuestion() = Books().run {
        val r = say("sare kharche delete kar do")!!.text
        assertEquals(setOf("x1", "x3", "x5"), popup)
        assertTrue(r, "3" in r && trashed.isEmpty())
        say("haan")
        assertEquals(setOf("x1", "x3", "x5"), trashed.toSet())
        Books().run { say("delete all expenses"); assertEquals(setOf("x1", "x3", "x5"), popup); assertTrue(trashed.isEmpty()) }
        Books().run { say("sari income delete kar do"); assertEquals(setOf("i1"), popup); assertTrue(trashed.isEmpty()) }
    }

    /** A name or a number said while "Delete all…?" waits lists the fewer entries it picks; nothing goes without a choice. */
    @Test
    fun aDetailToAWaitingDeleteAsksAgain() = listOf("hamid", "500").forEach { detail ->
        Books().run {
            say("sari entries delete kar do")
            val r = say(detail)!!.text
            assertTrue("$detail deleted $trashed", trashed.isEmpty())
            assertTrue(r, "?" in r)
        }
    }

    /** Answers to "Which one? Say 1, 2… or all.": a bare yes asks again, "pehli nahi dusri" the second, a month the one of it. */
    @Test
    fun whichOneIsReadRight() {
        Books().run { say("petrol wali entry delete kar do"); assertTrue("?" in say("haan")!!.text); assertTrue(trashed.isEmpty()) }
        Books().run { say("petrol wali entry delete kar do"); say("pehli nahi dusri"); assertEquals(listOf("x5"), trashed.toList()) }
        Books().run { say("petrol wali entry delete kar do"); say("nahi"); assertTrue(trashed.isEmpty()) }
        val month = java.text.SimpleDateFormat("MMMM", java.util.Locale.ENGLISH).format(java.util.Date(now - 35 * day)).lowercase()
        Books().run { say("petrol wali entry delete kar do"); say("$month wali"); assertEquals(listOf("x5"), trashed.toList()) }
        Books().run { say("petrol wali entry delete kar do"); say("dono"); assertEquals(setOf("x1", "x5"), trashed.toSet()) }
    }

    /** The same delete said twice deletes once; "dono" with one entry in view asks which two. */
    @Test
    fun repeatedOrBothDeletesReachNoMore() {
        Books().run {
            saved("chai 30", Entry("c1", Type.KHARCHA, 30.0, Cat.KHANA, "Chai", "", "", now, now))
            say("last entry delete kar do")
            say("last entry delete kar do")
            assertEquals(listOf("c1"), trashed.toList())
        }
        Books().run {
            saved("chai 50", Entry("c1", Type.KHARCHA, 50.0, Cat.KHANA, "Chai", "", "", now, now))
            assertTrue("?" in say("dono delete kar do")!!.text)
            assertTrue(trashed.isEmpty() && popup.isEmpty())
        }
        // "ye" after a save and a thanks is still the entry saved.
        Books().run {
            saved("petrol 60", Entry("c1", Type.KHARCHA, 60.0, Cat.TRANSPORT, "Petrol", "", "", now, now))
            say("shukriya")
            say("ye delete kar do")
            assertEquals(listOf("c1"), trashed.toList())
        }
    }

    /** Restore brings back the entry named, both for "dono", and the one a picked delete or a slip took. */
    @Test
    fun restoreBringsBackWhatWasMeant() {
        Books().run {
            say("tea delete kar do"); say("petrol 60 wali entry delete kar do"); say("chai wali wapas lao")
            assertEquals(listOf("x1"), trashed.toList())
        }
        Books().run {
            say("tea delete kar do"); say("petrol 60 wali entry delete kar do"); say("dono wapas lao")
            assertTrue(trashed.isEmpty())
        }
        Books().run { say("petrol wali entry delete kar do"); say("1"); say("wapas lao"); assertTrue(trashed.isEmpty()) }
        Books().run { say("chai wali entry delete kar do"); say("galti se delete ho gaya"); assertTrue(trashed.isEmpty()) }
    }

    /** "undo" or "pehle jaisa kar do" after a change or a new name puts the old one back. */
    @Test
    fun undoPutsTheChangeBack() {
        listOf("undo", "pehle jaisa kar do").forEach { text ->
            Books().run { say("petrol 60 wali entry 70 kar do"); assertEquals(70.0, byId("x1")!!.amount, 0.0); say(text); assertEquals(60.0, byId("x1")!!.amount, 0.0) }
        }
        Books().run { say("hamid ka naam hamid ali kar do"); say("undo"); assertEquals("Hamid Akram", byId("a1")!!.person) }
    }

    /** Talk about a name renames no one; a rename takes a change verb and a name ("to" left out). */
    @Test
    fun talkAboutANameRenamesNoOne() {
        listOf("hamid ka naam acha hai", "nargis ka naam mujhe yaad nahi", "hamid ka naam galat likha hai", "hamid ka naam pura likho", "salim raza ka naam sahi hai")
            .forEach { text -> Books().run { say(text); assertTrue("$text used $tools", "rename_person" !in tools) } }
        Books().run { say("change hamid's name to hamid ali"); assertEquals("Hamid Ali", byId("a1")!!.person) }
        Books().run { say("hamid ka naam hamid ali kar do"); assertEquals("Hamid Ali", byId("w1")!!.person) }
    }

    /** "delete kaise karte hain": how to delete, nothing deleted. */
    @Test
    fun howToDeleteDeletesNothing() = Books().run {
        assertTrue("long-press" in say("delete kaise karte hain")!!.text)
        assertTrue(tools.isEmpty() && trashed.isEmpty())
    }

    /** A delete that names no entry ("remove ads", "dil se hata do", "wah" while a delete waits) is talk, not "I could not find that entry". */
    @Test
    fun aDeleteNamingNoEntryIsTalk() = Books().run {
        listOf("remove ads", "usko dil se remove kar do", "is baat ko dimag se hata do").forEach {
            assertEquals(it, LocalAgent.LOST, say(it)?.text)
            assertTrue(it, trashed.isEmpty() && popup.isEmpty())
        }
        assertEquals("I could not find that entry.", say("biryani wali entry delete karo")?.text)
        say("sari entries delete kar do")
        assertEquals(LocalAgent.LOST, say("ek minute")?.text)
        assertTrue(trashed.isEmpty())
    }

    /** A clock time, a count or a phone number is never an amount: nothing changes ("5 nahi 6 baje aaunga"); money still does. */
    @Test
    fun timesCountsAndPhonesChangeNoAmount() {
        listOf("5 nahi 6 baje aaunga", "likh lo mera number 0300 1234567", "mere ghar mein 4 log hain", "1 sec").forEach { text ->
            Books().run { val r = say(text); assertTrue("$text used $tools", "update_entries" !in tools); assertEquals(text, 5.0, byId("x3")!!.amount, 0.0); assertTrue(text, r != null) }
        }
        Books().run {
            saved("chai 50", Entry("c1", Type.KHARCHA, 50.0, Cat.KHANA, "Chai", "", "", now, now))
            assertEquals("Okay 👍", say("2 cup the")?.text)
            assertEquals(50.0, byId("c1")!!.amount, 0.0)
        }
        Books().run {
            saved("hamid ko 5000 diye", Entry("c1", Type.DIYA, 5_000.0, Cat.UDHAAR, "Loans", "Hamid Akram", "", now, now))
            say("wo 3 baje aaya tha")
            assertEquals(Type.DIYA, byId("c1")!!.type); assertEquals(5_000.0, byId("c1")!!.amount, 0.0)
        }
        Books().run { saved("chai 50", Entry("c1", Type.KHARCHA, 50.0, Cat.KHANA, "Chai", "", "", now, now)); say("nahi 60 thi"); assertEquals(60.0, byId("c1")!!.amount, 0.0) }
        Books().run { say("petrol 60 wali entry 70 kar do"); assertEquals(70.0, byId("x1")!!.amount, 0.0) }
    }

    /** Talk right after a save ("hamid aaj kaam pe nahi aaya", "aur kuch nahi") changes nothing and asks nothing; a bare "ye galat hai" asks, and its answer changes it. */
    @Test
    fun talkAfterASaveIsNoCorrection() {
        listOf("Hamid aaj kaam pe nahi aaya", "nahi bhai wo aaya hi nahi", "hamid ne aaj kaam nahi kiya", "nahi yaar aaj bohat garmi hai", "aur kuch nahi",
            "samajh nahi aya", "nahi theek hai").forEach { text ->
            Books().run {
                saved("hamid ko 200 diye", Entry("c1", Type.DIYA, 200.0, Cat.UDHAAR, "Loans", "Hamid Akram", "", now, now))
                assertNull(text, say(text))
                assertTrue("$text used $tools", "update_entries" !in tools)
            }
        }
        Books().run {
            saved("petrol 60", Entry("c1", Type.KHARCHA, 60.0, Cat.TRANSPORT, "Petrol", "", "", now, now))
            assertEquals("What should it be: the amount, the day or the person?", say("nahi")?.text)
            say("70 tha")
            assertEquals(70.0, byId("c1")!!.amount, 0.0)
        }
        Books().run {
            saved("hamid ko 200 diye", Entry("c1", Type.DIYA, 200.0, Cat.UDHAAR, "Loans", "Hamid Akram", "", now, now))
            say("acha ye kal ka tha")
            assertEquals(dayOf(now - day), dayOf(byId("c1")!!.date))
        }
    }

    /** "parso ka nahi kal ka tha": the day said, never the one denied. */
    @Test
    fun aDeniedDayIsNotTheNewOne() {
        listOf("ye parso ka nahi kal ka tha", "aaj nahi kal", "ye aaj ka nahi tha kal ka tha", "not today, yesterday", "arey ye to kal ki thi aaj ki nahi").forEach { text ->
            Books().run {
                saved("doodh 120", Entry("c1", Type.KHARCHA, 120.0, Cat.KHANA, "Doodh", "", "", now, now))
                say(text)
                assertEquals(text, dayOf(now - day), dayOf(byId("c1")!!.date))
            }
        }
    }

    /** A category correction sets the category of the entries meant: "ghar ka kharcha" is no person, "60" picks one petrol, "transport se food mein" goes to Food. */
    @Test
    fun categoryCorrectionsSetTheRightCategory() {
        mapOf("ye ghar ka kharcha tha" to Cat.GHAR, "category khana nahi ghar ka kharcha hai" to Cat.GHAR, "ye personal kharcha tha" to Cat.PERSONAL).forEach { (text, cat) ->
            Books().run {
                saved("doodh 120", Entry("c1", Type.KHARCHA, 120.0, Cat.KHANA, "Doodh", "", "", now, now))
                say(text)
                assertEquals(text, cat, byId("c1")!!.category); assertEquals(text, "", byId("c1")!!.person)
            }
        }
        Books().run { say("petrol 60 ko food mein daal do"); assertEquals(Cat.KHANA, byId("x1")!!.category); assertEquals(Cat.TRANSPORT, byId("x5")!!.category) }
        Books().run { say("petrol ko transport se food mein kar do"); assertEquals(Cat.KHANA, byId("x1")!!.category); assertEquals(Cat.KHANA, byId("x5")!!.category) }
        Books().run { say("tea ko food se transport me daal do"); assertEquals(Cat.TRANSPORT, byId("x3")!!.category) }
        Books().run { saved("hamid ko 500 diye", Entry("c1", Type.DIYA, 500.0, Cat.UDHAAR, "Loans", "Hamid Akram", "", now, now)); say("wo ghar gaya tha"); assertEquals(Type.DIYA, byId("c1")!!.type) }
    }

    /** An older entry's day, category or kind, and the newest one's amount, are changed, never saved as a new entry or looked up. */
    @Test
    fun olderEntriesGetANewDayCategoryOrKind() {
        Books().run { say("tea ki category transport kar do"); assertEquals(Cat.TRANSPORT, byId("x3")!!.category) }
        Books().run { say("tea wali entry kal ki nahi parso ki thi"); assertEquals(dayOf(now - 2 * day), dayOf(byId("x3")!!.date)) }
        Books().run { say("tea ki date kal se aaj kar do"); assertEquals(dayOf(now), dayOf(byId("x3")!!.date)) }
        Books().run { say("tea ko kharche se income mein kar do"); assertEquals(Type.AAMDANI, byId("x3")!!.type) }
        Books().run { say("salary kharcha thi income nahi"); assertEquals(Type.KHARCHA, byId("i1")!!.type) }
        Books().run { say("aakhri entry 50 ki kar do"); assertEquals(50.0, byId("x3")!!.amount, 0.0); assertEquals(base, entries.map { it.id }.toSet()) }
        Books().run { say("60 aur 5 wali entry other me move kr do"); assertEquals(Cat.OTHER, byId("x1")!!.category); assertEquals(Cat.OTHER, byId("x3")!!.category); assertEquals(60.0, byId("x1")!!.amount, 0.0) }
        // Talk with a day, a person or a thing changes nothing.
        listOf("kal hamid aaya tha", "aaj chai bohat achi thi", "kal ka din acha tha", "last time galat hua tha", "petrol pump wala galat tha").forEach { text ->
            Books().run { say(text); assertTrue("$text used $tools", "update_entries" !in tools) }
        }
    }

    /** "petrol wali entry galat hai": which one, then what should it be; the answer changes it. */
    @Test
    fun aWrongEntryIsAskedAbout() = Books().run {
        assertEquals("Which one: Petrol 60 (${SimpleDateFormat("d MMM", Locale.US).format(Date(now - 2 * day))}) or Petrol 80 (${SimpleDateFormat("d MMM", Locale.US).format(Date(now - 35 * day))})?",
            say("petrol wali entry galat hai")?.text)
        assertTrue(say("60 wali")!!.text.startsWith("What should it be for Petrol 60"))
        say("70 kar do")
        assertEquals(70.0, byId("x1")!!.amount, 0.0)
        assertEquals(80.0, byId("x5")!!.amount, 0.0)
    }
}
