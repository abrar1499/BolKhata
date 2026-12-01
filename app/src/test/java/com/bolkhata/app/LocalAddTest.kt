package com.bolkhata.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** New entries read by the app's own assistant ([LocalAdd]): many everyday ways of saying them, on a small made-up ledger. */
class LocalAddTest {
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L

    /** Two workers, a customer and people with loans; each test starts from the same books. */
    private inner class Books {
        var entries: List<Entry> = listOf(
            Entry("w1", Type.PURCHASE, 20_000.0, Cat.PRODUCTION, "Kachi eent", "Hamid Akram", "", now - 6 * day, now - 6 * day, qty = 20_000.0, unit = "1000", rate = 1_000.0),
            Entry("w2", Type.PURCHASE, 3_000.0, Cat.PRODUCTION, "Bharai", "Zubair Latif", "", now - 4 * day, now - 4 * day, qty = 10_000.0, unit = "1000", rate = 300.0),
            Entry("s1", Type.SALE, 60_000.0, Cat.SALES, "Pakki eent", "Nargis Salim Rashid", "", now - 4 * day, now - 4 * day, qty = 5_000.0, unit = "1000", rate = 12_000.0),
            Entry("l1", Type.DIYA, 500.0, Cat.UDHAAR, "Loans", "Salim Khan", "", now - 8 * day, now - 8 * day),
            Entry("l2", Type.DIYA, 900.0, Cat.UDHAAR, "Loans", "Salim Raza", "", now - 7 * day, now - 7 * day),
            Entry("l3", Type.DIYA, 1_200.0, Cat.UDHAAR, "Loans", "Mohsin Javed", "", now - 9 * day, now - 9 * day),
            Entry("x1", Type.KHARCHA, 60.0, Cat.TRANSPORT, "Petrol", "", "", now - 2 * day, now - 2 * day)
        )
        val base = entries.map { it.id }.toSet()
        var setup = SideSetup(people = mapOf("Hamid Akram" to Sides.STAFF, "Zubair Latif" to Sides.STAFF, "Nargis Salim Rashid" to Sides.CUSTOMERS))
        val host = AiAgent.Host(
            entries = { entries }, add = { entries = it + entries },
            update = { changed -> entries = entries.map { e -> changed.firstOrNull { it.id == e.id } ?: e } }, trash = {},
            names = { (entries.map { it.person } + setup.people.keys).map { it.trim() }.filter { it.isNotBlank() }.distinct() },
            currency = "PKR", setup = { setup }, saveSetup = { setup = it }
        )
        private val history = mutableListOf<String>()
        private var justSaved = emptyList<String>()
        /** The option card of the last message ("person|number"), when it asked with one. */
        var ask = ""
        val added get() = entries.filter { it.id !in base }
        /** Save is tapped on the rate card when it comes filled with the last rate (the usual case); off to look at the card itself. */
        var keepRate = true

        /** One message read by LocalAdd alone, with the chat before it as LocalAgent passes it. */
        fun say(text: String): LocalAgent.Reply? {
            val roman = runCatching { Translit.toRoman(text) }.getOrDefault(text)
            val counted = AiAgent.counted(roman)
            val lastShown = history.lastOrNull { it.startsWith("App: ") }?.removePrefix("App: ").orEmpty()
            val notes = AiAgent.Notes(said = (AiAgent.numbers(roman) + AiAgent.numbers(counted)).distinct(), lastShown = lastShown)
            val s = LocalAgent.Said(text, roman, counted, host, now, "", justSaved, lastShown, history.takeLast(6).joinToString("\n"), notes) { _, _, _ -> }
            val reply = LocalAdd.read(s)
            history += "Person: $text"
            history += "App: " + reply?.text.orEmpty()
            justSaved = notes.added.toList()
            ask = notes.ask
            if (keepRate && reply != null && Regex("""What rate for .+ \(last .+\)\?""").matches(reply.text)) return say("ok")
            return reply
        }

        fun has(type: Type, person: String = "", amount: Double, cat: Cat? = null, qty: Double? = null, item: String = "") = added.any { e ->
            e.type == type && e.person.contains(person, true) && kotlin.math.abs(e.amount - amount) < 0.01 && (cat == null || e.category == cat) &&
                (qty == null || kotlin.math.abs(e.qty - qty) < 0.01) && e.item.contains(item, true)
        }
    }

    @Test fun firstNameBeforeASavedLastNameIsSomeoneNew() {
        saves("tariq javed ko 300 diya") { has(Type.DIYA, "Tariq Javed", 300.0) }
        // Both words are saved names, but of two people: still one new person, not two entries.
        saves("salim javed ko 300 diya") { has(Type.DIYA, "Salim Javed", 300.0) }
        saves("mohsin javed ko 300 diya") { has(Type.DIYA, "Mohsin Javed", 300.0) }
        saves("javed ko 300 diya") { has(Type.DIYA, "Mohsin Javed", 300.0) }
    }

    @Test fun aSavedFirstNameSpeltAnotherWayIsTheSavedPerson() {
        // "saleem" is Salim in sound: the saved Salim Khan, not a new "Saleem Khan"; the last name keeps the two Salims apart.
        saves("saleem khan ko 300 diye") { has(Type.DIYA, "Salim Khan", 300.0) }
        saves("saleem raza ko 300 diye") { has(Type.DIYA, "Salim Raza", 300.0) }
    }

    @Test fun aVerbOfGivingBackIsPaidBackEvenWithNothingOwed() {
        saves("aslam ko 3000 lautaye") { has(Type.WAPIS_DIYA, "Aslam", 3_000.0) }
        saves("bilal ko 2000 wapis kiye") { has(Type.WAPIS_DIYA, "Bilal", 2_000.0) }
        // "wapis" with no verb of giving back says nothing more than giving.
        saves("bilal ko 2000 wapis") { has(Type.DIYA, "Bilal", 2_000.0) }
    }

    @Test fun somethingCameWithNoAmountIsTalk() {
        Books().run {
            assertFalse(say("zubair ka phone aya tha")?.text.orEmpty().startsWith("How much"))
            assertTrue(added.isEmpty())
        }
        // Money said in a word or a number still is money.
        Books().run { assertTrue(say("zubair ke paise aaye")?.text.orEmpty().startsWith("How much")) }
        saves("zubair se 500 aaye") { added.single().person == "Zubair Latif" && added.single().amount == 500.0 }
    }

    @Test fun hisabMeinAfterGivingIsTheirAccount() {
        saves("mohsin ko 1000 diye hisab mein") { has(Type.DIYA, "Mohsin Javed", 1000.0) }
        // Put on the account with no giving or taking said: which way is not known, so nothing is saved.
        Books().run { say("mohsin ke hisab mein 1000 daal do"); assertTrue(added.isEmpty()) }
    }

    @Test fun putOnSomeonesNameIsGiven() {
        saves("mohsin k nam 1000 likho") { has(Type.DIYA, "Mohsin Javed", 1000.0) }
        saves("mohsin ke naam 1000 likh do") { has(Type.DIYA, "Mohsin Javed", 1000.0) }
        saves("mohsin javed ke naam pe 500 likh dein") { has(Type.DIYA, "Mohsin Javed", 500.0) }
    }

    private fun dayOf(ms: Long) = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(ms))

    /** [text] saves exactly [count] entries, each matching one check, with no sentence over the Saved card. */
    private fun saves(text: String, count: Int = 1, check: Books.() -> Boolean) = Books().run {
        val reply = say(text)
        assertTrue("$text: no reply", reply != null)
        assertEquals("$text: entries saved " + added.map { it.type.name + " " + it.person + " " + it.amount + " " + it.item + " " + it.category }, count, added.size)
        assertTrue("$text: saved " + added.map { it.type.name + " " + it.person + " " + it.amount + " " + it.qty + " " + it.item + " " + it.category }, check())
    }

    /** [text] is not a new entry: LocalAdd leaves it to the other readers and saves nothing. */
    private fun leaves(text: String) = Books().run {
        assertNull("$text was read as an entry", say(text))
        assertTrue(added.isEmpty())
    }

    // ---- word order

    @Test fun amountFirst() = saves("500 hamid ko diye") { has(Type.DIYA, "Hamid Akram", 500.0) }
    @Test fun verbFirst() = saves("diye hamid ko 500") { has(Type.DIYA, "Hamid Akram", 500.0) }
    @Test fun noMarker() = saves("hamid 500 diye") { has(Type.DIYA, "Hamid Akram", 500.0) }
    @Test fun customerPays() = saves("nargis ne 2000 diye") { has(Type.WAPIS_MILA, "Nargis Salim Rashid", 2_000.0) }
    @Test fun takenFromSomeone() = saves("salim khan se 300 liye") { has(Type.WAPIS_MILA, "Salim Khan", 300.0) }
    @Test fun forWordsAreNoOnesName() = Books().run {
        entries = entries + Entry("k1", Type.DIYA, 100.0, Cat.UDHAAR, "Loans", "Kafeel Ahmed", "", now - day, now - day)
        say("hamid ko 500 diye kafeel ke liye")
        assertEquals(listOf("Hamid Akram"), added.filter { it.id != "k1" }.map { it.person })
    }
        @Test fun whatItWasForIsAShortNote() = listOf("hamid ko 500 diye for kafeel", "hamid ko 500 diye kafeel ke liye").forEach {
        saves(it) { added.any { e -> e.person == "Hamid Akram" && e.amount == 500.0 && e.note == "Kafeel" } }
    }

    // ---- short chat and typos

    @Test fun personAndNumberAsks() = Books().run {
        assertEquals("", say("hmd 500")?.text)
        assertEquals("Hamid Akram|500.0", ask)
        assertTrue(added.isEmpty())
    }
    @Test fun shortThing() = saves("ptrl 60") { has(Type.KHARCHA, amount = 60.0, cat = Cat.TRANSPORT) }
    @Test fun misspeltNameAndLoan() = saves("zubar se 1000 udhaar liya") { has(Type.LIYA, "Zubair Latif", 1_000.0) }
    @Test fun heardLikeAName() = saves("hameed ko paanch so diye") { has(Type.DIYA, "Hamid Akram", 500.0) }
    @Test fun moneyWritten() = saves("Hamid ko Rs.1,500/- diye") { has(Type.DIYA, "Hamid Akram", 1_500.0) }
    @Test fun digitAndThousand() = saves("hamid ko 2 hazar diye") { has(Type.DIYA, "Hamid Akram", 2_000.0) }
    @Test fun halfMore() = saves("hamid ko sadhe 3 hazar diye") { has(Type.DIYA, "Hamid Akram", 3_500.0) }
    @Test fun kForThousand() = saves("petrol 2.5k") { has(Type.KHARCHA, amount = 2_500.0, cat = Cat.TRANSPORT) }
    @Test fun countedThingIsNotTheMoney() = saves("5 kg chawal 600") { has(Type.KHARCHA, amount = 600.0, cat = Cat.KHANA) }

    // ---- English and mixed

    @Test fun gaveSomeone() = saves("gave hamid 500") { has(Type.DIYA, "Hamid Akram", 500.0) }
    @Test fun mixedGiven() = saves("hamid ko 500 given") { has(Type.DIYA, "Hamid Akram", 500.0) }
    @Test fun receivedFrom() = saves("received 2000 from nargis") { has(Type.WAPIS_MILA, "Nargis Salim Rashid", 2_000.0) }
    @Test fun someonePaid() = saves("nargis paid 2000") { has(Type.WAPIS_MILA, "Nargis Salim Rashid", 2_000.0) }
    @Test fun paidSomeone() = saves("paid zubair 700") { has(Type.DIYA, "Zubair Latif", 700.0) }
    @Test fun lentToNewPerson() = saves("lent 1500 to farooq") { has(Type.DIYA, "Farooq", 1_500.0) }
    @Test fun borrowedFrom() = saves("borrowed 1000 from zubair") { has(Type.LIYA, "Zubair Latif", 1_000.0) }
    @Test fun returned() = saves("hamid returned 500") { has(Type.WAPIS_MILA, "Hamid Akram", 500.0) }
    @Test fun spentOn() = saves("spent 300 on groceries") { has(Type.KHARCHA, amount = 300.0, cat = Cat.KHANA) }
    @Test fun soldToCustomer() = saves("sold 3000 pakki eent to nargis") { has(Type.SALE, "Nargis Salim Rashid", 36_000.0, qty = 3_000.0, item = "Pakki eent") }
    @Test fun aQuestionIsNotAnEntry() = leaves("how much hamid owes")

    // ---- script

    @Test fun urduScriptDigits() = saves("حامد کو 500 دیے") { has(Type.DIYA, "Hamid Akram", 500.0) }
    @Test fun hindiScript() = saves("नरगिस से 3000 मिले") { has(Type.WAPIS_MILA, "Nargis Salim Rashid", 3_000.0) }

    // ---- several in one message

    @Test fun voiceWithoutCommas() = saves("hamid ko 500 diye zubair ko 300 diye petrol 50", 3) {
        has(Type.DIYA, "Hamid Akram", 500.0) && has(Type.DIYA, "Zubair Latif", 300.0) && has(Type.KHARCHA, amount = 50.0, cat = Cat.TRANSPORT)
    }
    @Test fun oneVerbForTwo() = saves("hamid ko 500 aur zubair ko 300 diye", 2) { has(Type.DIYA, "Hamid Akram", 500.0) && has(Type.DIYA, "Zubair Latif", 300.0) }
    @Test fun twoThingsNoJoiner() = saves("chai 20 nashta 50", 2) { has(Type.KHARCHA, amount = 20.0, cat = Cat.KHANA) && has(Type.KHARCHA, amount = 50.0, cat = Cat.KHANA) }
    @Test fun sameToBoth() = saves("hamid aur zubair ko 1000 diye", 2) { has(Type.DIYA, "Hamid Akram", 1_000.0) && has(Type.DIYA, "Zubair Latif", 1_000.0) }
    @Test fun givenThenReturned() = saves("hamid ko 500 diye aur us ne 200 wapis diye", 2) { has(Type.DIYA, "Hamid Akram", 500.0) && has(Type.WAPIS_MILA, "Hamid Akram", 200.0) }
    @Test fun eachDayItsOwn() = saves("kal hamid ko 500 diye aur aaj zubair ko 300", 2) {
        added.any { it.person == "Hamid Akram" && dayOf(it.date) == dayOf(now - day) } && added.any { it.person == "Zubair Latif" && dayOf(it.date) == dayOf(now) }
    }

    // ---- work and goods

    @Test fun newWorkerNewThingWithRate() = saves("akbar ne 500 shirts silai ki 40 ke hisaab se") { has(Type.PURCHASE, "Akbar", 20_000.0, qty = 500.0, item = "Shirts") }
    @Test fun ratePerThousand() = saves("hamid ne 5000 kachi eent dali 1100 per 1000") { has(Type.PURCHASE, "Hamid Akram", 5_500.0, qty = 5_000.0, item = "Kachi eent") }
    @Test fun oneWordOfTheThing() = saves("nargis ko 3000 eent di") { has(Type.SALE, "Nargis Salim Rashid", 36_000.0, qty = 3_000.0, item = "Pakki eent") }
    @Test fun advanceToWorker() = saves("hamid ko 10000 advance") { has(Type.DIYA, "Hamid Akram", 10_000.0) && added[0].note == "Advance" }

    // ---- expenses and income

    @Test fun sentToFamily() = saves("ammi ko 5000 bheje") { has(Type.KHARCHA, amount = 5_000.0, cat = Cat.GHAR) }
    @Test fun seller() = saves("doodh wale ko 300 diye") { has(Type.KHARCHA, amount = 300.0, cat = Cat.KHANA) }
    @Test fun salaryCame() = saves("salary 30000 aayi") { has(Type.AAMDANI, amount = 30_000.0) }
    @Test fun rentReceived() = saves("dukan ka kiraya 5000 mila") { has(Type.AAMDANI, amount = 5_000.0) }
    @Test fun daysAgo() = saves("3 din pehle petrol 100") { has(Type.KHARCHA, amount = 100.0, cat = Cat.TRANSPORT) && dayOf(added[0].date) == dayOf(now - 3 * day) }
    @Test fun weeksAgo() = saves("1 hafta pehle 500 petrol") { has(Type.KHARCHA, amount = 500.0, cat = Cat.TRANSPORT) && dayOf(added[0].date) == dayOf(now - 7 * day) }

    // ---- questions back, and their answers

    @Test fun whichOfTwoNames() = Books().run {
        assertTrue(say("salim ko 200 diye")?.text.orEmpty().contains("?"))
        assertTrue(added.isEmpty())
        say("khan wala")
        assertEquals(1, added.size)
        assertTrue(has(Type.DIYA, "Salim Khan", 200.0))
    }
    @Test fun whichOfTwoNamesItIsSomeoneNew() = Books().run {
        assertTrue(say("salim ko 200 diye")?.text.orEmpty().contains("?"))
        say("Salim Akhtar")
        assertEquals(1, added.size)
        assertTrue(has(Type.DIYA, "Salim Akhtar", 200.0))
    }
    @Test fun workWithNoCount() = Books().run {
        assertTrue(say("hamid ne kaam kiya")?.text.orEmpty().contains("?"))
        say("4000 kachi eent")
        assertTrue(has(Type.PURCHASE, "Hamid Akram", 4_000.0, qty = 4_000.0, item = "Kachi eent"))
    }
    @Test fun aKnownRateIsAskedFilledInAndKept() = Books().run {
        keepRate = false
        val asked = say("hamid ne 5000 kachi eent dali")?.text.orEmpty()
        assertTrue(asked, asked.startsWith("What rate for 5000 ") && asked.endsWith("(last 1000 per 1000)?"))
        assertTrue(added.isEmpty())
        say("ok")
        assertTrue(has(Type.PURCHASE, "Hamid Akram", 5_000.0, qty = 5_000.0, item = "Kachi eent"))
    }
    @Test fun aKnownRateCanBeChangedOnItsCard() = Books().run {
        keepRate = false
        say("hamid ne 5000 kachi eent dali")
        say("900 per 1000")
        assertTrue(has(Type.PURCHASE, "Hamid Akram", 4_500.0, qty = 5_000.0, item = "Kachi eent"))
    }
    @Test fun rateNotKnownYet() = Books().run {
        assertTrue(say("akbar ne 300 jootay banaye")?.text.orEmpty().contains("?"))
        assertTrue(added.isEmpty())
        say("50")
        assertTrue(has(Type.PURCHASE, "Akbar", 15_000.0, qty = 300.0))
    }
    @Test fun heBeforeIsTheLastPerson() = Books().run {
        say("hamid ko 500 diye")
        say("us ne 200 wapis kiye")
        assertTrue(has(Type.WAPIS_MILA, "Hamid Akram", 200.0))
    }

    @Test fun bareCountAnswersHowMany() = Books().run {
        say("hamid ne aaj kaam kiya")
        say("3000")
        assertTrue(has(Type.PURCHASE, "Hamid Akram", 3_000.0, qty = 3_000.0, item = "Kachi eent"))
    }

    // ---- more everyday ways

    // ---- loose spellings in everyday messages
    @Test fun hazarWithoutItsVowels() = saves("aaj main 10 hazr hamid se liye") { added.single().let { it.amount == 10_000.0 && it.person == "Hamid Akram" } }
    @Test fun hazarAfterAFullNumberIsThatNumber() = saves("5000 hazr kia suit liya") { has(Type.KHARCHA, amount = 5_000.0, cat = Cat.SHOPPING, item = "suit") && added.none { it.item.contains("haz", true) } }
    @Test fun aThingNamedAfterHazarKia() = saves("aur 2000 hazr kia always liye") { has(Type.KHARCHA, amount = 2_000.0, item = "always") && added.none { it.item.contains("haz", true) } }
    @Test fun whoseItWasGoesToTheNote() = saves("aur 1000 farooq k kapprye laye") {
        has(Type.KHARCHA, amount = 1_000.0, cat = Cat.SHOPPING, item = "kapre") && added.single().let { it.note.contains("Farooq", true) && !it.item.contains("farooq", true) }
    }
    @Test fun aKnownThingBeforeKaIsNotAnOwner() = saves("petrol ka kharcha 60") { has(Type.KHARCHA, amount = 60.0, cat = Cat.TRANSPORT) && added.single().note.isBlank()
    }
    @Test fun numberWordBeforeVerb() = saves("hamid ko pachas diye") { has(Type.DIYA, "Hamid Akram", 50.0) }
    @Test fun numberWordBeforeKa() = saves("bees ki chai pi") { has(Type.KHARCHA, amount = 20.0, cat = Cat.KHANA) }
    @Test fun namesListedWithCommas() = saves("hamid, zubair aur salim khan ko 500 500 300 diye", 3) {
        has(Type.DIYA, "Hamid Akram", 500.0) && has(Type.DIYA, "Zubair Latif", 500.0) && has(Type.DIYA, "Salim Khan", 300.0)
    }
    @Test fun ratePerPiece() = saves("nargis ko 3000 pakki eent 12 rupay wali di") { has(Type.SALE, "Nargis Salim Rashid", 36_000.0, qty = 3_000.0) && added[0].unit != "1000" }
    @Test fun cashSaleToCustomer() = saves("nargis ko 3000 pakki eent cash mein di") { has(Type.SALE, "Nargis Salim Rashid", 36_000.0) && added[0].paid }
    @Test fun cashSaleWithNoOne() = saves("aaj 3000 ki sale hui") { has(Type.SALE, amount = 3_000.0) && added[0].paid }
    @Test fun goodsWorthASum() = saves("nargis ko 500 ka saman diya") { has(Type.SALE, "Nargis Salim Rashid", 500.0) }
    @Test fun workWorthASum() = saves("hamid ne 3000 ki bharai ki") { has(Type.PURCHASE, "Hamid Akram", 3_000.0, item = "Bharai") }
    @Test fun englishWorkWord() = saves("zubair loaded 6000 bricks") { has(Type.PURCHASE, "Zubair Latif", 1_800.0, qty = 6_000.0, item = "Bharai") }
    @Test fun honorificIsNotAPerson() = saves("hamid bhai ko 500 diye") { has(Type.DIYA, "Hamid Akram", 500.0) }
    @Test fun greetingFirst() = saves("assalam o alaikum hamid ko 500 diye") { has(Type.DIYA, "Hamid Akram", 500.0) }
    @Test fun daysAreNotTheAmount() = saves("zubair ne 3 din ki dihari 1500 li") { has(Type.DIYA, "Zubair Latif", 1_500.0) }
    @Test fun cashAfterGoods() = saves("nargis ko 2000 eent di aur 5000 cash liye", 2) {
        has(Type.SALE, "Nargis Salim Rashid", 24_000.0, qty = 2_000.0) && has(Type.WAPIS_MILA, "Nargis Salim Rashid", 5_000.0) && added.none { it.paid }
    }
    @Test fun advanceAfterWork() = saves("hamid ne 5000 kachi eent dali aur 2000 advance liye", 2) {
        has(Type.PURCHASE, "Hamid Akram", 5_000.0, qty = 5_000.0) && has(Type.DIYA, "Hamid Akram", 2_000.0)
    }
    @Test fun moreWorkWorthASum() = saves("hamid ne 5000 eent dali, 1000 ki bharai ki", 2) {
        has(Type.PURCHASE, "Hamid Akram", 5_000.0, qty = 5_000.0, item = "Kachi eent") && has(Type.PURCHASE, "Hamid Akram", 1_000.0, item = "Bharai")
    }
    @Test fun longVoiceMessage() = saves("aaj subah hamid ko 500 diye phir dopahar ko petrol 300 ka dalwaya aur shaam ko nargis se 2000 mile", 3) {
        has(Type.DIYA, "Hamid Akram", 500.0) && has(Type.KHARCHA, amount = 300.0, cat = Cat.TRANSPORT) && has(Type.WAPIS_MILA, "Nargis Salim Rashid", 2_000.0)
    }
    @Test fun paymentChannelIsNoOne() = saves("jazzcash se hamid ko 500 bheje") { has(Type.DIYA, "Hamid Akram", 500.0) }

    // ---- not new entries

    @Test fun timeIsNotMoney() = leaves("kal 5 baje hamid aayega")
    @Test fun phoneIsNotMoney() = leaves("mera number 03001234567 hai")
    @Test fun owedLaterIsNotPaid() = leaves("hamid ko 500 dene hain")
    @Test fun owesIsLeft() = leaves("hamid owes me 500")
    @Test fun correctionIsLeft() = leaves("nahi 400 tha")
    @Test fun deleteIsLeft() = leaves("ye delete kar do")
    @Test fun lookUpIsLeft() = leaves("hamid ka hisab batao")
    @Test fun changeIsLeft() = leaves("kal wali chai 5 ki jagah 8 kar do")
    @Test fun bareNumberIsLeft() = leaves("500")

    @Test
    fun aLongStoryOfWhereTheMoneyWentSavesEachPartOnly() {
        // "Had 10000, out of it gave 1000 to a person, 100 on a thing and 2000 on another": what one had is not an entry.
        val b = Books()
        b.say("mere pas 10000 ruoees thay jis me se mene 1000 ahmed ko diye 100 ki chez li ar 2000 k always liye")
        assertEquals(3, b.added.size)
        assertTrue(b.has(Type.DIYA, "Ahmed", 1_000.0))
        assertTrue(b.has(Type.KHARCHA, amount = 100.0, item = "Chez"))
        assertTrue(b.has(Type.KHARCHA, amount = 2_000.0, item = "Always"))
        // "ar" is "aur".
        val c = Books()
        c.say("chai 50 ar petrol 200")
        assertTrue(c.has(Type.KHARCHA, amount = 50.0, item = "Chai") || c.has(Type.KHARCHA, amount = 50.0, item = "Tea"))
        assertTrue(c.has(Type.KHARCHA, amount = 200.0, item = "Petrol"))
    }

    @Test
    fun aThingGivenWithNoAmountAsksHowMuch() {
        val b = Books()
        val r = b.say("ashraf ko cheni d")
        assertEquals("How much was it for Ashraf (like 500, or 5 kg 500)?", r?.text)
        assertTrue(b.added.isEmpty())
        b.say("500")
        assertTrue(b.has(Type.DIYA, "Ashraf", 500.0))
        // With how much of it: the goods given, 5 kg for 500.
        val c = Books()
        c.say("ashraf ko cheni d")
        c.say("5 kg 500")
        assertTrue(c.has(Type.SALE, "Ashraf", 500.0, qty = 5.0, item = "Cheni"))
        // Telling someone something is not money.
        assertNull(Books().say("hamid ko bata diya")?.text?.takeIf { it.startsWith("How much") })
    }

    // ---- talk, plans, checks and counts with a number save nothing

    @Test fun talkWithANumberSavesNothing() = listOf("mere 3 bachay hain", "hum 5 log hain ghar mein", "aaj 40 degree garmi hai",
        "battery 20 percent reh gayi hai", "meri salary 50000 hai", "my rent is 15000", "aaj kal chai 60 ki milti hai", "petrol 300 ho gaya hai",
        "main 1995 mein paida hua", "1000 baar shukriya", "testing 123", "i have 3 kids", "pakki eent 12000 ki hazar bik rahi hai market mein",
        "zubair bahut tez bharai karta hai roz 10000", "hamid ke 3 bache hain", "hamid ne 2000 maange").forEach { leaves(it) }

    @Test fun plansWishesAndChoicesSaveNothing() = listOf("kal 500 ka petrol dalwana hai", "sochta hun 2000 ka phone le lun", "kal petrol dalwaunga 1000 ka",
        "iss mahine 10000 ghar bhejne hain", "petrol 500 ka dalwaun ya 1000 ka", "i want to buy a phone for 20000", "next week 5000 bonus milega",
        "kal hamid 5000 eent banayega").forEach { leaves(it) }

    @Test fun checksFiltersAndChangesSaveNothing() = listOf("nargis ne 2000 diye the na", "500 se zyada ke kharche", "pichle 3 kharche", "top 3 expenses",
        "3 sab se bare kharche", "expenses above 100", "aakhri entry 50 ki kar do", "commission 700 ko kal ki bana do", "hamid ko 500 nai diye").forEach { leaves(it) }

    @Test fun countsAreNotTheMoney() {
        saves("12 anday 360") { has(Type.KHARCHA, amount = 360.0, cat = Cat.KHANA, qty = 12.0) }
        saves("12 anday 25 rupay ka ek") { has(Type.KHARCHA, amount = 300.0, qty = 12.0) }
        saves("aaj 3 cheezen li chai 50 biscuit 20 aur doodh 100", 3) {
            has(Type.KHARCHA, amount = 50.0) && has(Type.KHARCHA, amount = 20.0) && has(Type.KHARCHA, amount = 100.0)
        }
        saves("doodh 120 roti 40", 2) { has(Type.KHARCHA, amount = 120.0) && has(Type.KHARCHA, amount = 40.0) }
        leaves("main ne aaj 2 roti khayi")
        leaves("maine kal 3 cup chai piya")
    }

    @Test fun oneAmountIsOneEntry() {
        saves("hamid ko 500 diye 500") { has(Type.DIYA, "Hamid Akram", 500.0) }
        saves("hamid ne mujh se 500 liye") { has(Type.DIYA, "Hamid Akram", 500.0) }
        saves("nargis ki taraf se 5000 aslam ne diye") { has(Type.WAPIS_MILA, "Nargis Salim Rashid", 5_000.0) }
        saves("nargis ka 15000 aa gaya") { has(Type.WAPIS_MILA, "Nargis Salim Rashid", 15_000.0) }
    }

    @Test fun aServiceIsPaidNotLent() {
        saves("naai ko 300 diye") { has(Type.KHARCHA, amount = 300.0, cat = Cat.PERSONAL) }
        // A saved name misheard stays that person, though a thing's name is near ("motion": Mohsin, not lotion).
        saves("motion ko 2000 udhaar diye") { has(Type.DIYA, "Mohsin Javed", 2_000.0) }
        saves("makan malik ko 20000 kiraya diya") { has(Type.KHARCHA, amount = 20_000.0, cat = Cat.RENT) && added[0].note == "Malik" }
        assertNull(Books().say("khana kha liya")?.text?.takeIf { it.contains("Salim") })
    }

    @Test fun aBalanceSaidIsAskedAboutNotSaved() = Books().run {
        assertEquals("", say("nargis ko 40000 udhaar baqi hai")?.text)
        assertEquals("Nargis Salim Rashid|40000.0", ask)
        assertTrue(added.isEmpty())
    }

    @Test fun theSameMessageAgainIsSavedAgain() = Books().run {
        // The very same message sent again happened again: one more, no question.
        say("hamid ko 500 diye")
        say("hamid ko 500 diye")
        assertEquals(2, added.count { it.type == Type.DIYA && it.person == "Hamid Akram" && it.amount == 500.0 })
        say("nargis ne 10000 diye")
        say("nargis ne 10000 diye")
        assertEquals(2, added.count { it.type == Type.WAPIS_MILA && it.person == "Nargis Salim Rashid" && it.amount == 10_000.0 })
    }

    @Test fun aSlipOrADoubtIsAskedFirst() {
        Books().run {
            assertEquals("Mohsin Javed owes you 1,200. Save 12,000 anyway?", say("mohsin ne 12000 wapis kiye")?.text)
            assertTrue(added.isEmpty())
            say("ji haan")
            assertTrue(has(Type.WAPIS_MILA, "Mohsin Javed", 12_000.0))
        }
        Books().run { assertEquals("Not sure? Save it anyway?", say("hamid ko 500 diye the shayad")?.text); assertTrue(added.isEmpty()) }
        Books().run { assertEquals("Did you mean 500? Save it?", say("hamid ko 5oo diye")?.text); say("haan"); assertTrue(has(Type.DIYA, "Hamid Akram", 500.0)) }
        Books().run { assertTrue(say("hamid ko 50000000 diye")?.text.orEmpty().endsWith("Save it anyway?")); assertTrue(added.isEmpty()) }
        // Money back that is not ten times what is owed is saved as said.
        saves("salim khan se 1500 mile") { has(Type.WAPIS_MILA, "Salim Khan", 1_500.0) }
    }

    @Test fun theOneNamedDidItWithNoMarker() {
        // "le gaya": the person took it, so it was given to them; "mujhe de gayi": they gave it to the owner.
        saves("hamid 500 le gaya") { has(Type.DIYA, "Hamid Akram", 500.0) }
        saves("salim khan 500 le gaya") { has(Type.DIYA, "Salim Khan", 500.0) }
        saves("hamid aaj aaya tha 500 le gaya") { has(Type.DIYA, "Hamid Akram", 500.0) }
        saves("nargis mujhe 10000 de gayi") { has(Type.WAPIS_MILA, "Nargis Salim Rashid", 10_000.0) }
        saves("mohsin 500 de gaya") { has(Type.WAPIS_MILA, "Mohsin Javed", 500.0) }
        // With no such word the owner still did it.
        saves("hamid 500 diye") { has(Type.DIYA, "Hamid Akram", 500.0) }
    }

    @Test fun moneyFromSomeoneOwingNothingIsTaken() {
        saves("aslam se 2000 liye") { has(Type.LIYA, "Aslam", 2_000.0) }
        saves("zubair ne 1000 diye") { has(Type.LIYA, "Zubair Latif", 1_000.0) }
        saves("aslam 2000 de gaya") { has(Type.LIYA, "Aslam", 2_000.0) }
        // Someone who owes pays it back; given money earlier in the same message counts too.
        saves("salim khan se 300 mile") { has(Type.WAPIS_MILA, "Salim Khan", 300.0) }
        saves("aslam ko 5000 diye aur aslam se 2000 mile", 2) { has(Type.DIYA, "Aslam", 5_000.0) && has(Type.WAPIS_MILA, "Aslam", 2_000.0) }
    }

    @Test fun aGiftReceivedIsIncome() {
        saves("eidi mili 2000") { has(Type.AAMDANI, amount = 2_000.0) }
        saves("zakat mili 2000") { has(Type.AAMDANI, amount = 2_000.0) }
        saves("shadi pe salami mili 5000") { has(Type.AAMDANI, amount = 5_000.0) }
        // Given, it is spent.
        saves("zakat di 2000") { has(Type.KHARCHA, amount = 2_000.0, cat = Cat.CHARITY) }
        saves("petrol mila 300 ka") { has(Type.KHARCHA, amount = 300.0, cat = Cat.TRANSPORT) }
    }

    @Test fun paidForSomeone() {
        // Paid to someone new for a saved person: on that person's account, the one paid in the note.
        saves("maine hamid ke liye aslam ko 1000 diye") { has(Type.DIYA, "Hamid Akram", 1_000.0) && added.single().note == "Aslam" }
        // Hamid paid for the owner's petrol: the owner's expense, and money taken from Hamid.
        saves("hamid ne mere liye 500 ka petrol dalwaya", 2) { has(Type.KHARCHA, amount = 500.0, cat = Cat.TRANSPORT) && has(Type.LIYA, "Hamid Akram", 500.0) }
        // "for" something, not someone: an expense with a note.
        saves("hamid ke liye 500 ki dawai li") { has(Type.KHARCHA, amount = 500.0, cat = Cat.SEHAT) }
    }

    @Test fun goodsGivenBySomeoneAreBought() {
        saves("nargis ne 5000 kachi eent di 1000 per 1000") { has(Type.PURCHASE, "Nargis Salim Rashid", 5_000.0) }
        saves("nargis ko 1000 eent di 12 rupay ki ek") { has(Type.SALE, "Nargis Salim Rashid", 12_000.0) }
    }

    @Test fun aWholeAccountPaidIsAskedFirst() {
        Books().run {
            assertEquals("Nargis Salim Rashid owes you 60,000. Save 60,000 received to settle it?", say("nargis ne poore paise de diye")?.text)
            assertTrue(added.isEmpty())
            say("haan")
            assertTrue(has(Type.WAPIS_MILA, "Nargis Salim Rashid", 60_000.0))
        }
        Books().run {
            assertEquals("You owe Zubair Latif 3,000. Save 3,000 paid to settle it?", say("maine zubair ko sare paise de diye")?.text)
            assertTrue(added.isEmpty())
        }
        // The words and the books do not agree: no settling ("sare paise" to someone who owes).
        Books().run { assertTrue(say("maine mohsin ko sare paise de diye")?.text.orEmpty().let { "settle" !in it }); assertTrue(added.isEmpty()) }
    }

    /** The latest [weekday] up to today (a week back when today is one and [last] is said). */
    private fun latest(weekday: Int, last: Boolean = false): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val back = ((c.get(java.util.Calendar.DAY_OF_WEEK) - weekday + 7) % 7).let { if (it == 0 && last) 7 else it }
        return dayOf(now - back * day)
    }

    @Test fun aWeekdayIsTheDayNotAPerson() {
        saves("jumma ko 500 ka petrol") { has(Type.KHARCHA, amount = 500.0, cat = Cat.TRANSPORT) && dayOf(added[0].date) == latest(java.util.Calendar.FRIDAY) }
        saves("pichle itwar ko 50 ki chai pi") { has(Type.KHARCHA, amount = 50.0, item = "chai") && dayOf(added[0].date) == latest(java.util.Calendar.SUNDAY, true) }
        saves("last friday lunch 600") { has(Type.KHARCHA, amount = 600.0, item = "lunch") && added[0].item.equals("Lunch", true) }
        saves("pichli 5 tareekh ko kiraya 15000") { has(Type.KHARCHA, amount = 15_000.0, cat = Cat.RENT) && added[0].person.isBlank() }
        saves("aaj se 3 din pehle 250 ka doodh") { has(Type.KHARCHA, amount = 250.0) && dayOf(added[0].date) == dayOf(now - 3 * day) }
        // Someone named with the day stays the person.
        saves("hamid ko juma ko 500 diye") { has(Type.DIYA, "Hamid Akram", 500.0) && dayOf(added[0].date) == latest(java.util.Calendar.FRIDAY) }
    }

    @Test fun scriptWordsReadWhole() {
        saves("कमीशन आया 1500") { has(Type.AAMDANI, amount = 1_500.0, item = "commission") }
        saves("آج میں 15 کا ناشتہ ڈال دو") { has(Type.KHARCHA, amount = 15.0, item = "nashta") }
        saves("आज का तीस रुपये लंच और पंद्रह रुपये डिनर लिख दो", 2) { has(Type.KHARCHA, amount = 30.0, item = "lunch") && has(Type.KHARCHA, amount = 15.0, item = "dinner") }
    }

    @Test fun putItInIsNoLentils() {
        saves("15 ka nashta daal do") { has(Type.KHARCHA, amount = 15.0, item = "nashta") }
        saves("dukan pe 200 ki dal li") { has(Type.KHARCHA, amount = 200.0, item = "dal") }
    }

    @Test fun hereIsTheAccountJustShown() = Books().run {
        val shown = """{"persons":["Salim Khan"]}"""
        LocalAgent.run("yahan par 300 diye likh do", host, now, previous = shown)
        LocalAgent.run("500 cash received me dal do", host, now, previous = shown)
        assertTrue(added.map { it.type.name + " " + it.person + " " + it.amount }.toString(), has(Type.DIYA, "Salim Khan", 300.0) && has(Type.WAPIS_MILA, "Salim Khan", 500.0))
        assertEquals(2, added.size)
    }

    @Test fun hereWithNoAccountShownIsNoEntry() = leaves("yahan par 300 diye likh do")

    @Test fun anAmountSaidInPartsIsOne() {
        saves("hamid ko 2 hazar 500 diye") { has(Type.DIYA, "Hamid Akram", 2_500.0) }
        saves("5 hazar 500 ka rashan") { has(Type.KHARCHA, amount = 5_500.0) }
    }

    @Test fun goodsByCountAndThePriceOfOne() {
        saves("50 bori cement 1200 ki") { has(Type.KHARCHA, amount = 60_000.0, qty = 50.0, item = "cement") }
        saves("10 kg cheeni 150 ki kg") { has(Type.KHARCHA, amount = 1_500.0, qty = 10.0) }
        saves("50 bags cement bought at 1200 each") { has(Type.KHARCHA, amount = 60_000.0, qty = 50.0) }
        saves("adha kilo gosht 800") { has(Type.KHARCHA, amount = 800.0, qty = 0.5, item = "gosht") && added[0].unit == "kilo" }
        saves("20 bori khaad 3500 ki li tariq traders se") { has(Type.PURCHASE, "Tariq Traders", 70_000.0, qty = 20.0) }
        saves("bought 20 bags cement from tariq traders at 1200 each") { has(Type.PURCHASE, "Tariq Traders", 24_000.0, qty = 20.0) }
        saves("1000 eent li tariq traders se 11000 ke hisab se") { has(Type.PURCHASE, "Tariq Traders", 11_000.0, qty = 1_000.0) }
        saves("aaj 2000 eent bechi cash 12500 rate") { has(Type.SALE, amount = 25_000.0, qty = 2_000.0) && added[0].paid }
        // A whole price said as one stays the price.
        saves("5 kg cheeni 750 ki") { has(Type.KHARCHA, amount = 750.0, qty = 5.0) }
        saves("tariq traders se 50 bori cement 60000 ki li") { has(Type.PURCHASE, "Tariq Traders", 60_000.0, qty = 50.0) }
        saves("nargis ko 2000 eent 24000 ki di") { has(Type.SALE, "Nargis Salim Rashid", 24_000.0) }
    }

    @Test fun aRateSaidAfterTheCount() {
        saves("hamid nay 5000 kachi int bnai 1100 k hisab sy") { has(Type.PURCHASE, "Hamid Akram", 5_500.0, qty = 5_000.0) }
        saves("hamid ne 5 hazar eent banai 1100 k hisab se") { has(Type.PURCHASE, "Hamid Akram", 5_500.0, qty = 5_000.0) }
        saves("حامد نے 5000 کچی اینٹ بنائی 1100 کے حساب سے") { has(Type.PURCHASE, "Hamid Akram", 5_500.0) }
        // Near the last rate (300 per 1000), far from a whole price: the rate.
        saves("zubair ki 8000 bharai 0.35 rupay") { has(Type.PURCHASE, "Zubair Latif", 2_800.0, qty = 8_000.0) }
        saves("hamid ne 5000 eent banai 1000 ke hisab se phir 3000 aur banai", 2) { has(Type.PURCHASE, "Hamid Akram", 3_000.0, qty = 3_000.0) }
        saves("nargis ko 1000 pakki eent di 12000 ke hisab se 5000 cash liye", 2) {
            has(Type.SALE, "Nargis Salim Rashid", 12_000.0) && has(Type.WAPIS_MILA, "Nargis Salim Rashid", 5_000.0) && added.none { it.paid }
        }
    }

    @Test fun aRateIsAskedForTheThingWithNone() = Books().run {
        keepRate = false
        assertEquals("What rate for 500 Kachi eent?", say("nargis ko 1000 pakki eent aur 500 kachi eent bechi")?.text)
        assertEquals("What rate for 5 Cheeni?", say("hamid ko 5 kg cheeni di")?.text)
        assertEquals("What rate for 10000 Bharai (last 300 per 1000)?", say("zubair ne das hazar eent bhari")?.text)
        assertEquals("What rate for 2000 Pakki eent (last 12000 per 1000)?", say("2000 pakki eent bechi")?.text)
        assertTrue(added.isEmpty())
        // A new message instead of the rate: only that is saved.
        say("hamid ne 5000 kachi eent banai")
        say("petrol 500")
        assertEquals(listOf(Type.KHARCHA), added.map { it.type })
    }

    @Test fun aCountWithAUnitAndOnePriceIsOneEntry() {
        saves("cement 10 bori 14000") { has(Type.KHARCHA, amount = 14_000.0, qty = 10.0, item = "cement") }
        saves("khaad 3 bori 10500") { has(Type.KHARCHA, amount = 10_500.0, qty = 3.0, item = "khaad") }
        saves("1 truck mitti 12000") { has(Type.KHARCHA, amount = 12_000.0, qty = 1.0, item = "mitti") }
        saves("bajri 2 trali 16000") { has(Type.KHARCHA, amount = 16_000.0, qty = 2.0, item = "bajri") }
        saves("gandum 20 man 80000") { has(Type.KHARCHA, amount = 80_000.0, qty = 20.0, item = "gandum") }
        saves("pepsi 2 botal 300") { has(Type.KHARCHA, amount = 300.0, qty = 2.0, item = "pepsi") }
        saves("tiles 50 dabba 75000") { has(Type.KHARCHA, amount = 75_000.0, qty = 50.0, item = "tiles") }
        // Alone, a bottle is the thing bought.
        saves("botal 100") { has(Type.KHARCHA, amount = 100.0, item = "botal") }
    }

    @Test fun aPriceForOneIsTimesTheCount() {
        saves("5 kilo chawal 300 rupay kilo") { has(Type.KHARCHA, amount = 1_500.0, qty = 5.0, item = "chawal") }
        saves("10 bori cement 1400 wali") { has(Type.KHARCHA, amount = 14_000.0, qty = 10.0, item = "cement") }
        saves("mitti ki 4 trali 6000 per trali") { has(Type.KHARCHA, amount = 24_000.0, qty = 4.0, item = "mitti") }
        // A new work in thousands by someone paid per 1000 for his other work: per 1000 too.
        saves("zubair ne 5000 nikasi ki 250 ke rate se") { has(Type.PURCHASE, "Zubair Latif", 1_250.0, qty = 5_000.0) }
        saves("3 chai 150") { has(Type.KHARCHA, amount = 150.0, qty = 3.0, item = "chai") }
        saves("5 chai 10 nashta", 2) { has(Type.KHARCHA, amount = 5.0, item = "chai") && has(Type.KHARCHA, amount = 10.0, item = "nashta") }
        saves("hamid ne 5 din kaam kiya 1500 dihari") { has(Type.PURCHASE, "Hamid Akram", 7_500.0) }
    }

    @Test fun anOkBeforeTheEntryIsNoStatement() {
        saves("theek hai doodh 180") { has(Type.KHARCHA, amount = 180.0, cat = Cat.KHANA, item = "doodh") }
        saves("acha hai 300 ki chai") { has(Type.KHARCHA, amount = 300.0, item = "chai") }
        saves("theek hai petrol 500") { has(Type.KHARCHA, amount = 500.0, cat = Cat.TRANSPORT) }
    }

    @Test fun aPlanDoneInTheSameMessageIsSaved() {
        saves("bill bharna tha 3000 bhar diya") { has(Type.KHARCHA, amount = 3_000.0, cat = Cat.BIJLI) }
        saves("petrol dalwana tha 1000 ka dalwa liya") { added[0].item == "Petrol" && has(Type.KHARCHA, amount = 1_000.0, cat = Cat.TRANSPORT) }
        assertNull(LocalAdd.notAnEntry("hamid ko dena tha 5000 de diye", emptyList()))
        assertEquals("Okay. Tell me once it is done, and I'll save it.", LocalAdd.notAnEntry("kal petrol dalwana hai 1000 ka", emptyList()))
        // "agar … to": a condition, never an entry.
        assertEquals("Okay. Tell me once it is done, and I'll save it.", LocalAdd.notAnEntry("agar hamid 2000 de to likh lena", emptyList()))
    }

    @Test fun spendingSpeltShortIsSpending() {
        saves("aj ka khrcha 800 hua") { has(Type.KHARCHA, amount = 800.0) }
        saves("aj 800 khrcha hua") { has(Type.KHARCHA, amount = 800.0) }
        saves("din bhar ka kharcha 1200") { has(Type.KHARCHA, amount = 1_200.0, cat = Cat.OTHER) }
        saves("paint 5000") { has(Type.KHARCHA, amount = 5_000.0, item = "paint") }
    }

    @Test fun urduScriptVerbsAreNoPartOfTheThing() {
        saves("آج پٹرول 1000 کا ڈلوایا") { added[0].item == "Petrol" && has(Type.KHARCHA, amount = 1_000.0, cat = Cat.TRANSPORT) }
        saves("بجلی کا بل 4000 بھرا") { has(Type.KHARCHA, amount = 4_000.0, cat = Cat.BIJLI) && "bl" !in added[0].item.lowercase().split(' ') }
        saves("گیس کا بل 1200 جمع کرایا") { has(Type.KHARCHA, amount = 1_200.0, cat = Cat.BIJLI) }
        saves("رکشہ 200") { has(Type.KHARCHA, amount = 200.0, cat = Cat.TRANSPORT, item = "rickshaw") }
    }

    @Test fun moneyForAWorkersOwnWorkIsPaidToHim() {
        saves("zubair ko bharai ke 2000 diye") { has(Type.DIYA, "Zubair Latif", 2_000.0) }
        saves("zubair ko 2000 ki bharai ka diya") { has(Type.DIYA, "Zubair Latif", 2_000.0) }
    }

    @Test fun aWagePaidIsSpentAndMoneyThatCameIsIncome() {
        saves("chowkidar ko 15000 tankhwah di") { has(Type.KHARCHA, amount = 15_000.0) }
        saves("munshi ki tankhwa 25000 di") { has(Type.KHARCHA, amount = 25_000.0) }
        saves("mazdoor ko dihari 1500 di") { has(Type.KHARCHA, amount = 1_500.0) }
        saves("maid ki tankhwa 8000") { has(Type.KHARCHA, amount = 8_000.0) }
        saves("salary mili 40000") { has(Type.AAMDANI, amount = 40_000.0) }
        saves("tuition se 8000 aaye") { has(Type.AAMDANI, amount = 8_000.0) }
        saves("mazdoori ke 1500 mile") { has(Type.AAMDANI, amount = 1_500.0) }
        saves("abbu ne 10000 bheje") { has(Type.AAMDANI, amount = 10_000.0) }
        saves("ammi ko 5000 diye") { has(Type.KHARCHA, amount = 5_000.0, cat = Cat.GHAR) }
        saves("bijli ka bill 3000 aaya") { has(Type.KHARCHA, amount = 3_000.0, cat = Cat.BIJLI) }
    }

    @Test fun whoAndWhichAmountInLoans() {
        saves("sajid ka qarz 5000 utaara") { has(Type.WAPIS_DIYA, "Sajid", 5_000.0) }
        // "10000 me se 5000": only the 5000 moved.
        saves("zubair ko 10000 me se 5000 diye") { has(Type.DIYA, "Zubair Latif", 5_000.0) }
        // "500 nahi 5000": the amount put right as it was said.
        saves("hamid ko 500 nahi 5000 diye") { has(Type.DIYA, "Hamid Akram", 5_000.0) }
        // A day's name before a saved last name is someone new, not the saved Salim Khan.
        saves("juma khan ko 500 diye") { has(Type.DIYA, "Juma Khan", 500.0) }
        saves("aaj market gaya tha wahan se maine 1500 ka saman liya aur 200 ka rickshaw", 2) {
            has(Type.KHARCHA, amount = 1_500.0, item = "saman") && has(Type.KHARCHA, amount = 200.0) && added.all { it.person.isBlank() }
        }
    }

    @Test fun haftePlusKoIsSaturday() =
        saves("hafte ko 2000 ka kapra liya") { has(Type.KHARCHA, amount = 2_000.0, item = "kapra") && dayOf(added[0].date) == latest(java.util.Calendar.SATURDAY) }

    @Test fun aTotalAtTheEndIsNoMoreEntry() =
        saves("petrol 500 chai 50 aur rickshaw 100 total 650", 3) { has(Type.KHARCHA, amount = 100.0, item = "rickshaw") && added.none { it.amount == 650.0 } }

    @Test fun praiseIsNoNewAccount() = Books().run {
        val before = setup.people
        assertEquals("Good to hear!", LocalAgent.run("nargis bahut achi customer hai", host, now)?.text)
        assertEquals("Good to hear!", LocalAgent.run("hamid is a good worker", host, now)?.text)
        assertEquals(before, setup.people)
    }
}
