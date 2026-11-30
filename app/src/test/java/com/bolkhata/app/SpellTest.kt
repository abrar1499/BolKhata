package com.bolkhata.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Every message is read with its misspelt words put right first: only words that are clearly one known word. */
class SpellTest {
    private val names = listOf("Hamid Akram", "Nargis Salim Rashid", "Zubair Latif")

    @Test
    fun aWordOneLetterOffIsPutRight() {
        assertEquals("zubair ne 8000 bharai ki", Spell.fix("zubair ne 8000 bhrai ki", names))
        assertEquals("expense this month", Spell.fix("expanse this month", names))
        assertEquals("report dikhao", Spell.fix("reprt dikhaoo", names))
    }

    @Test
    fun knownWordsNamesNumbersAndShortWordsStay() {
        listOf("hamid ka hisab batao", "nargis ko 3000 pakki eent di", "tea 5", "zubair latif 500").forEach { assertEquals(it, Spell.fix(it, names)) }
    }

    @Test
    fun slipsOnThePhoneArePutRight() {
        assertEquals("zubair ko 500 wapis kiye", Spell.fix("zubair ko 500 wapiis kiye", names))
        assertEquals("salary 900 aayi", Spell.fix("salaary 900 aayi", names))
        assertEquals("borrowed 2000 from asif", Spell.fix("borrwoed 2000 frm asif", names))
        assertEquals("rickshaw 200", Spell.fix("rikcshaw 200", names))
        // Next to a number, the number word ("lkh" is lakh, not likh).
        assertEquals("1 lakh diye", Spell.fix("1 lkh diye", names))
    }

    /** New people's names, things that are words too, and a misheard name where a name stands are left for the readers. */
    @Test
    fun namesAndThingsStay() {
        listOf("bilal ko 500 diye", "tariq se 300 mile", "ande 500", "dahi 200", "motion ko 2000 udhaar diye").forEach { assertEquals(it, Spell.fix(it, names)) }
    }

    /** "kase" is as near to "kaise" (how) as to "kise" (whom): it is not guessed. */
    @Test
    fun aWordAsNearToTwoMeaningsIsLeft() = assertEquals("kase ho", Spell.fix("kase ho", names))

    /** Everyday words are words themselves: "baat" is not "bata" (tell), "karachi" not "karcha", "hath" not "hata" (delete). */
    @Test
    fun everydayWordsStay() = listOf(
        "koi baat nahi", "kal karachi ja raha hoon", "hisab barabar ho gaya dosti mein", "sab khairiyat hai", "eid mubarak",
        "main 1995 mein paida hua", "class 5 mein parhta hai", "main 3 din se so nahi paya", "ghatiya app", "kamaal hai", "see you later",
        "baad mein batata hun", "dark mode on karo", "dark theme kar do", "wah kya baat hai", "hath mein kitne paise hain", "ye entry dalni hai",
        "aaj chutti hai", "aaj dil udaas hai", "bilal se 20 kg sariya liya 5000 ka"
    ).forEach { assertEquals(it, Spell.fix(it, names)) }

    /** Talk is not made into a look-up or an entry: a word becomes a money word only with a number or another money word said. */
    @Test
    fun talkIsNotPutRightIntoMoneyWords() {
        assertEquals("ghatia app", Spell.fix("ghatia app", names))
        assertEquals("kya bat hai", Spell.fix("kya bat hai", names))
        assertEquals("khairiyt hai", Spell.fix("khairiyt hai", names))
        // With money said, the same slips are put right.
        assertEquals("hisab dikhao", Spell.fix("hisab dikhaoo", names))
        assertEquals("zubair ne 8000 bharai ki", Spell.fix("zubair ne 8000 bhrai ki", names))
    }

    /** Where a name stands, a word that sounds like a saved name stays for the readers ("salem ko": Salim, not "salam"). */
    @Test
    fun aSavedNameMisspeltStays() = assertEquals("salem ko 300 diye", Spell.fix("salem ko 300 diye", names + "Salim Khan"))
}
