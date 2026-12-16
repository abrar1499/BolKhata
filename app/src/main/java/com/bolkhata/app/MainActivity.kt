package com.bolkhata.app

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlin.reflect.KProperty
import androidx.core.view.WindowCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The app draws under the status bar, so the theme band runs to the very top of the screen in one piece.
        // enableEdgeToEdge gives see-through bars on every Android version without the calls Android 15 deprecated.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val store = Store(this)
        store.pickCurrencyOnce(this)
        // The app's words in the chosen language (or the phone's), before the first screen is drawn.
        I18n.use(this, store.appLanguage)
        setContent {
            var dark by remember { mutableStateOf(store.dark) }
            var photo by remember { mutableStateOf(store.bgPhoto) }
            var page by remember { mutableLongStateOf(store.page) }
            val bg = remember(photo) { photo.takeIf { it.isNotBlank() }?.let { android.graphics.BitmapFactory.decodeFile(it)?.asImageBitmap() } }
            // The header is fixed: the red band on the light page, Navy in the dark theme.
            val header = headerTheme(if (dark) "Navy" else "Red", dark)
            // Every phone shows the design as the mock, 3% bigger (the owner's choice): the screen is 390 units wide, as the mock's phone, and the phone's
            // font-size and display-size settings don't blow the compact ledgers up.
            val m = resources.displayMetrics
            CompositionLocalProvider(LocalHeader provides header, LocalDensity provides Density(minOf(m.widthPixels, m.heightPixels) / 390f * 1.03f, 1f)) {
                BolTheme(dark, clear = bg != null, page = page) {
                    // The page colour, or the glow look's lights (pageGround); screens and the Scaffold stay see-through over it.
                    Surface(Modifier.fillMaxSize().pageGround(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
                        // A picked photo sits behind every screen; the plain colour otherwise.
                        if (bg != null) androidx.compose.foundation.Image(bg, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        App(
                            store, dark, { dark = it; store.dark = it },
                            photo = bg != null, onPhoto = { photo = it; store.bgPhoto = it },
                            page = page, onPage = { page = it; store.page = it }
                        )
                    }
                }
            }
        }
    }
}

enum class Tab { HOME, STOCK, CHAT, ENTRIES, REPORTS, TRASH, SETTINGS, PARTIES, CASHBOOK, EXPENSE, INCOME }

/** Tabs whose top (KhataTop) sits on the theme's coloured band. */
/** Chat review (sending the chat log to a GitHub repository) is switched off for now: the chat stays on the phone. */
const val CHAT_REVIEW_ON = false

val BAND_TABS = setOf(Tab.CHAT, Tab.PARTIES, Tab.CASHBOOK, Tab.EXPENSE, Tab.INCOME, Tab.ENTRIES, Tab.TRASH, Tab.SETTINGS)

/** The open tab and the tabs it was reached from, so Back returns the same way. Chat (the first tab) starts over. */
class TabNav {
    private val now = mutableStateOf(Tab.CHAT)
    private val past = mutableStateListOf<Tab>()
    operator fun getValue(thisRef: Any?, property: KProperty<*>): Tab = now.value
    operator fun setValue(thisRef: Any?, property: KProperty<*>, t: Tab) {
        if (t == now.value) return
        if (t == Tab.CHAT) past.clear() else { past.remove(t); past.add(now.value) }
        now.value = t
    }
    fun back() { now.value = past.removeLastOrNull() ?: Tab.CHAT }
}

/** Runs heavy reading (the chat engine over every entry) off the main thread, so the screen never stutters. */
private suspend fun <T> offMain(block: () -> T): T = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { block() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(
    store: Store, dark: Boolean, onDark: (Boolean) -> Unit,
    photo: Boolean = false, onPhoto: (String) -> Unit = {},
    page: Long = PAGE_COLORS[0], onPage: (Long) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var entries by remember { mutableStateOf(store.load()) }
    var currency by remember { mutableStateOf(store.currency) }
    var name by remember { mutableStateOf(store.name) }
    var lang by remember { mutableStateOf(store.language) }
    // The app's own words (side menu › App language); Auto is the phone's language.
    var appLang by remember { mutableStateOf(store.appLanguage) }
    // The mic's first question: which language will be spoken.
    // "Dutch → I paid 20 for petrol": what a translated message was read as, shown small under the answer to it.
    val sayNote = remember { arrayOf("") }
    val tabNav = remember { TabNav() }
    var tab by tabNav
    // The status bar is see-through: the theme band shows through it on the khata tabs, the page colour elsewhere.
    val pageColor = MaterialTheme.colorScheme.background
    val header = LocalHeader.current
    val banded = header.name != "Clean" && tab in BAND_TABS
    LaunchedEffect(pageColor, dark, banded, header) {
        (context as? Activity)?.window?.let { w ->
            WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightStatusBars = if (banded) header.light else !dark
        }
    }
    var chatMessages by remember { mutableStateOf(store.loadChatMessages()) }
    // Chats from before the log existed are copied in once, so they can be reviewed too.
    val chatLog = remember { ChatLog(context).also { log -> if (log.isEmpty()) chatMessages.forEach(log::record) } }
    // 👍 (true) / 👎 (false) the person gave to answers, read back from the chat log.
    var chatRatings by remember {
        mutableStateOf(chatLog.load().mapNotNull { r -> if (r.flagged) r.id to false else if (r.liked) r.id to true else null }.toMap())
    }
    var logToken by remember { mutableStateOf(store.logToken) }
    // Without a key of their own, people use the built-in key (when the build has one), unless they turned Groq off.
    // Groq is switched off for now (Groq.ENABLED): the app reads and answers every message by itself.
    // Test feature (APK build only): an AI key of any provider, saved in the side menu, runs the chat instead; see Ai.
    /** Hands the AI the keys turned on in the side menu, best first; none while the AI is hidden (20 taps under the menu). */
    fun aiChain() {
        val boxes = store.aiBoxes
        Ai.saved = Ai.ALL.mapNotNull { p -> boxes[p.name]?.key?.trim()?.takeIf { it.isNotBlank() }?.let { it to p } }.toMap()
        Ai.chain = if (!store.aiShown) emptyList() else Ai.chainOf(Ai.ALL.mapNotNull { p -> boxes[p.name]?.takeIf { it.on && it.key.isNotBlank() }?.let { it.key.trim() to it.model } },
            Brain.unhide(BuildConfig.CLAUDE_KEY).takeIf { store.aiForAll }.orEmpty())
        Ai.key = Ai.chain.firstOrNull()?.first.orEmpty()
        Ai.model = Ai.chain.firstOrNull()?.second.orEmpty()
    }
    remember {
        aiChain(); Ai.sink = { i, o, micro -> store.llmIn += i; store.llmOut += o; store.llmMicro += micro }
    }
    /** True while the chat runs on the app's own built-in key (no key of the person's own), the one the reward video pays for. */
    fun onOwnKey() = Ai.chain.isNotEmpty() && Ai.chain.all { it.first == Brain.unhide(BuildConfig.CLAUDE_KEY) }
    /** The message waiting behind the reward card, answered once the video is watched (or by the app itself on "Not now"). */
    val rewardFor = remember { arrayOfNulls<String>(1) }
    fun groqKeyNow() = Ai.key.ifBlank { if (!Groq.ENABLED || !store.aiShown) "" else store.groqKey.ifBlank { if (Groq.sharedReady && !store.groqOff) Groq.SHARED else "" } }
    var groqKey by remember { mutableStateOf(groqKeyNow()) }
    var aiTick by remember { mutableIntStateOf(0) }
    var aiShown by remember { mutableStateOf(store.aiShown) }
    var groqVoice by remember { mutableStateOf(store.groqVoice) }
    // The Play build has no ElevenLabs voice: calls always use the phone's own voice.
    var elevenKey by remember { mutableStateOf(if (BuildConfig.PLAY) "" else store.elevenKey) }
    var elevenVoice by remember { mutableStateOf(store.elevenVoice) }
    var elevenAgent by remember { mutableStateOf(store.elevenAgent) }
    var logRepo by remember { mutableStateOf(store.logRepo) }
    var logStatus by remember { mutableStateOf("") }
    var logSending by remember { mutableStateOf(false) }
    var logLastTry by remember { mutableStateOf(0L) }
    var chatLoading by remember { mutableStateOf(false) }
    var homeChatFlash by remember { mutableStateOf(false) }
    var loadingLabel by remember { mutableStateOf("Thinking…") }
    var voiceOn by remember { mutableStateOf(false) }
    var people by remember { mutableStateOf<Boolean?>(null) }   // true = to receive, false = to pay
    var editing by remember { mutableStateOf<Entry?>(null) }
    var adding by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(listOf<Entry>()) }
    var moreFor by remember { mutableStateOf<Entry?>(null) }
    var searching by remember { mutableStateOf(false) }
    var answerText by remember { mutableStateOf<String?>(null) }
    var suggestions by remember { mutableStateOf(store.loadSuggestions()) }
    var reviewing by remember { mutableStateOf(false) }
    // A sale or purchase opened from the Stock tab, waiting to be confirmed in the form.
    var trade by remember { mutableStateOf<Entry?>(null) }
    // The account opened by tapping an entry (People › Shahbaz, Transport › Aldrees…).
    var account by remember { mutableStateOf<AccountKey?>(null) }
    // The main account opened from the home screen, and the entry whose long-press menu / move dialog is open.
    var ledger by remember { mutableStateOf<MainAcct?>(null) }
    var menuFor by remember { mutableStateOf<Entry?>(null) }
    // The menu was opened from a saved card in the chat (no list there to pick more entries in).
    var menuInChat by remember { mutableStateOf(false) }
    // A long-pressed khata (kind to name), and the khata being renamed or moved.
    // Entries a long-press Move is moving (what they are called, their ids), and what a Delete does once confirmed.
    var movingAll by remember { mutableStateOf<Pair<String, Set<String>>?>(null) }
    var afterTrash by remember { mutableStateOf<(() -> Unit)?>(null) }
    var renamingEntry by remember { mutableStateOf<Entry?>(null) }
    // Entries picked for a move, and whether the move picker for them is open.
    val selection = remember { Selection() }
    var movingPicked by remember { mutableStateOf(false) }
    var ledgerPerson by remember { mutableStateOf<String?>(null) }
    var activeLedgerPerson by remember { mutableStateOf<String?>(null) }
    /** The party khata open from the Parties tab. */
    var partyOpen by remember { mutableStateOf<String?>(null) }
    /** The open business's name, and whether the business list is showing. */
    var businessName by remember { mutableStateOf(store.businesses().firstOrNull { it.first == store.business }?.second ?: "My business") }
    var businessTick by remember { mutableIntStateOf(0) }
    // Smart understanding: entries the local engine read (shown before saving), a name to pick, what was just added (Undo),
    // the entry being edited from the card (to learn from), and words the person corrected before.
    var confirmNew by remember { mutableStateOf<Pair<List<Entry>, String>?>(null) }
    var askWho by remember { mutableStateOf<Understand.Result?>(null) }
    // A shared bill said without (all) the names: waiting for "ali aur bilal".
    var splitAsk by remember { mutableStateOf<Split.Plan?>(null) }
    // The small strip above the home input: the corrected sentence, or the answer to a question / hello.
    var flash by remember { mutableStateOf<Flash?>(null) }
    // "Other wali entries theek karo": the list of shops to sort, before anything changes.
    var recat by remember { mutableStateOf<List<Recat.Group>?>(null) }
    // The last thing said and the app's answer, so "wo sab expense me dal do" knows what "wo" is.
    var lastAdded by remember { mutableStateOf(listOf<String>()) }
    var editFrom by remember { mutableStateOf<Pair<Entry, String>?>(null) }
    var wordFixes by remember { mutableStateOf(store.loadWordFixes()) }
    var moving by remember { mutableStateOf<Entry?>(null) }
    // The entries before a chat message was handled; what changes after that is reported in the chat.
    var chatWatch by remember { mutableStateOf<List<Entry>?>(null) }
    var chatSkippedDuplicates by remember { mutableIntStateOf(0) }
    // The assistant's last reply as it should be spoken (voice conversation).
    var lastSpeech by remember { mutableStateOf("") }
    // Transactions read from an attached statement, receipt or bill, waiting to be ticked and added.
    var imports by remember { mutableStateOf(listOf<Entry>()) }
    // Which report opens: Expense opens Cash Out, Income opens Cash In.
    var reportStart by remember { mutableStateOf(ReportKind.CASH_OUT) }
    var importDupes by remember { mutableStateOf(setOf<String>()) }
    // For each imported row that matches a saved entry: the saved entry's id.
    var importMatch by remember { mutableStateOf(mapOf<String, String>()) }
    // Changes the local engine proposes, shown for the person to Apply or Cancel.
    var pendingPlan by remember { mutableStateOf<EditPlan?>(null) }

    DisposableEffect(Unit) {
        val stop = store.watchSuggestions { suggestions = store.loadSuggestions() }
        onDispose { stop() }
    }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                suggestions = store.loadSuggestions()
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    fun dropSuggestions(ids: Set<String>) {
        val left = suggestions.filter { it.id !in ids }
        suggestions = left
        store.saveSuggestions(left)
    }
    var results by remember { mutableStateOf<Pair<String, Boolean>?>(null) }      // query, edit mode

    var confirmEmptyTrash by remember { mutableStateOf(false) }
    // Expense / Income accounts the owner set up, for the open book, and the profit report opened from them.
    var sides by remember(businessName) { mutableStateOf(store.loadSides()) }
    var profitOpen by remember { mutableStateOf(false) }
    // The open business's own page (details and card), from the side menu.
    var bizPage by remember { mutableStateOf(false) }
    // The business page opened by + Add business, for a new one.
    var bizNew by remember { mutableStateOf(false) }
    // A person to open on Expense / Income (from the report's To get / To pay).
    var sideJump by remember { mutableStateOf<Pair<String, String>?>(null) }
    // The open person was reached from a chat row: back returns to the chat.
    var backToChat by remember { mutableStateOf(false) }
    /** "Hamid ka khata kholo": the person's khata on the Party tab (the same screen as tapping the person). */
    fun openParty(name: String, fromChat: Boolean = false) {
        backToChat = fromChat
        val saved = personAccounts(entries).firstOrNull { it.name.equals(name, true) }?.name ?: name
        results = null; people = null; account = null; ledger = null; ledgerPerson = null
        sideJump = Sides.bookOf(saved, entries, sides) to saved
        tab = Tab.PARTIES
    }
    var showMoveHistory by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Pair<String, Set<String>>?>(null) }  // message, ids to delete  // entries the app did not understand
    var newVersion by remember { mutableStateOf<UpdateInfo?>(null) }
    var progress by remember { mutableIntStateOf(-1) }
    var checking by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { (context as? android.app.Activity)?.let { Ads.start(it); Premium.start(it) } }
    // The Premium sheet (side menu ⭐ Premium, or "Go Premium" under the reward card).
    var premiumOpen by remember { mutableStateOf(false) }
    if (premiumOpen) PremiumSheet { premiumOpen = false }
    // The shared brain, read each time the app opens: the app knows more without a new version.
    LaunchedEffect(Unit) {
        // The brain's words as last read, at once (also without internet); the fresh ones replace them below.
        Lexicon.load(store.brainWords)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Brain.fetch() }?.let {
            store.brain = it
            store.brainWords = Lexicon.saved
            // The owner's switch for the built-in AI, for everyone.
            if (store.aiForAll != Brain.aiForAll) { store.aiForAll = Brain.aiForAll; aiChain(); groqKey = groqKeyNow(); aiTick++ }
        }
    }

    // While a chat message is being handled, short messages go into the chat instead of a pop-up.
    val chatSink = remember { arrayOfNulls<(String) -> Unit>(1) }

    fun toast(msg: String) {
        val sink = chatSink[0]
        if (tab == Tab.CHAT && chatWatch != null && sink != null) {
            sink(msg)
            return
        }
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(msg)
        }
    }

    /**
     * Sends the chat log to the owner's private review repository. Automatic sends are spaced out so
     * a busy chat does not upload after every message; [force] is the "Send now" button.
     */
    fun sendChatLog(force: Boolean = false) {
        if (!CHAT_REVIEW_ON || logToken.isBlank() || logRepo.isBlank() || logSending) return
        val nowMs = System.currentTimeMillis()
        if (!force && nowMs - logLastTry < 3 * 60_000L) return
        logLastTry = nowMs
        logSending = true
        val since = store.logSentAt
        scope.launch {
            val result = ChatLogUploader.upload(logRepo, logToken, chatLog.load(), since)
            logSending = false
            logStatus = result.fold(
                onSuccess = { store.logSentAt = nowMs; it },
                onFailure = { "Not sent: " + (it.message ?: "network error") }
            )
            if (force) toast(logStatus)
        }
    }

    /**
     * What the app learnt from the AI goes straight into the shared brain when it changed (only lessons safe to share,
     * see Brain.safe), with the app's own token for that repository; every install then reads it. No one has to do anything.
     */
    fun sendLearned() {
        val token = Brain.unhide(BuildConfig.BRAIN_TOKEN)
        if (token.isBlank()) return
        val learned = store.aiLearned.filterKeys { !it.startsWith("=") }
        val sent = org.json.JSONObject(learned).toString()
        if (sent == store.learnedSent) return
        // Every name the books know (people of entries and of the accounts), so none of them can go out.
        val names = (entries.map { it.person } + sides.people.keys).map { it.trim() }.filter { it.isNotBlank() }.distinct()
        scope.launch {
            val added = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Brain.publish(token, learned, names) }
            if (added != null) store.learnedSent = sent
        }
    }
    LaunchedEffect(Unit) { sendLearned() }

    LaunchedEffect(Unit) { sendChatLog() }

    var trash by remember { mutableStateOf(store.loadTrash()) }

    fun saveTrash(list: List<Entry>) {
        trash = list
        store.saveTrash(list)
    }

    fun save(list: List<Entry>) {
        Track.saved(context, entries, list)
        entries = list
        store.save(list)
    }

    /** Moves entries to Trash and offers Undo. */
    fun moveToTrash(ids: Set<String>) {
        val gone = entries.filter { it.id in ids }
        if (gone.isEmpty()) return
        save(entries.filter { it.id !in ids })
        store.markTrashed(ids)
        saveTrash(gone + trash.filter { it.id !in ids })
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val res = snackbar.showSnackbar(
                "Moved ${gone.size} to Trash", actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed) {
                save(gone + entries)
                saveTrash(trash.filter { it.id !in ids })
            }
        }
    }

    fun askDelete(label: String, list: List<Entry>) {
        if (list.isEmpty()) {
            toast("Nothing found for \"$label\"")
        } else {
            confirm = "Delete ${list.size} " + (if (list.size == 1) "entry" else "entries") + " for \"$label\"?" to list.map { it.id }.toSet()
        }
    }

    /** A command inside an open khata must never silently act on another account. */
    fun scopeKhataEntries(list: List<Entry>): List<Entry> {
        val person = if (ledger != null) ledgerPerson ?: activeLedgerPerson
            else account?.takeIf { it.main == PEOPLE }?.sub
        return if (person == null) list
        else list.filter { it.person.equals(person, ignoreCase = true) }
    }

    /** Rename and merge use the same reversible move log; merging requires an existing destination. */
    fun renameOrMergeKhata(oldName: String, newName: String, merge: Boolean) {
        val from = oldName.trim()
        val to = newName.trim()
        if (from.isEmpty() || to.isEmpty() || from.equals(to, ignoreCase = true)) return
        val source = entries.filter { it.person.equals(from, ignoreCase = true) }
        if (source.isEmpty()) { toast("Account not found"); return }
        val targetExists = entries.any { it.person.equals(to, ignoreCase = true) }
        if (merge && !targetExists) { toast("Choose an existing account"); return }
        if (!merge && targetExists) { toast("That account exists. Use Move."); return }
        val after = entries.map { if (it.person.equals(from, ignoreCase = true)) it.copy(person = to) else it }
        val record = store.recordMove(entries, after) ?: return
        save(after)
        // The account they were put in (Staff, Customers…) goes with the new name.
        sides.people.entries.firstOrNull { it.key.trim().equals(from, true) }?.let { (key, book) ->
            if (sides.people.keys.none { it.trim().equals(to, true) }) { val s = sides.copy(people = sides.people - key + (to to book)); sides = s; store.saveSides(s) }
        }
        scope.launch {
            val response = snackbar.showSnackbar(
                if (merge) "Merged ${source.size} entries into $to" else "Renamed to $to",
                actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Short
            )
            if (response == SnackbarResult.ActionPerformed) {
                val restored = restoreMoveBatch(entries, record)
                if (restored != null) {
                    save(restored)
                    store.forgetMove(record.id)
                } else toast("Cannot undo: entries were changed after the move.")
            }
        }
    }

    /** Entries of a khata on the Business / Expense / Income lists (see [LocalKhataMenu]). */
    fun khataEntries(kind: String, name: String) = when (kind) {
        "party" -> entries.filter { it.person.equals(name, true) }
        "expense" -> entries.filter { it.type == Type.KHARCHA && it.category.label.equals(name, true) }
        "expense-name" -> entries.filter { it.type == Type.KHARCHA && nameKey(it) == name.trim().lowercase() }
        else -> entries.filter { it.type == Type.AAMDANI && source(it).equals(name, true) }
    }

    /**
     * Moves entries into a khata of any kind: a party (loan or repayment from its balance), an expense category, an
     * income source or a stock item (purchase / sale). Money out can't go to Income, money in can't go to Expense.
     */
    fun moveEntries(ids: Set<String>, kind: String, to: String): Int {
        val t = to.trim()
        if (ids.isEmpty() || t.isEmpty()) return 0
        // An Income account: a name in it ("Salary › Ali") is a plain income move; the account alone takes the entries'
        // names into it as they are (Income received: out of the owner's own accounts).
        if (kind == "income-account") {
            val (account, name) = splitSub(t)
            if (name.isNotBlank()) return moveEntries(ids, "income", name)
            val moved = entries.filter { it.id in ids && it.type == Type.AAMDANI }
            if (moved.isEmpty()) { toast("Money out can't go to Income"); return 0 }
            val keys = moved.map { Sides.thingName(it) }.distinctBy { it.lowercase() }
            sides = Sides.intoIncomeAccount(sides, keys, account)
            store.saveSides(sides)
            toast("✓ Moved ${moved.size} " + (if (moved.size == 1) "entry" else "entries") + " to $account")
            return moved.size
        }
        // The owner's own Expense account (Business, or "Business › Rent"): the entries become Other expenses whose names
        // sit in that account, so they show there and in the Cashbook by its name.
        if (kind == "expense-account") {
            val (account, name) = splitSub(t)
            val outs = entries.filter { it.id in ids && isOutflow(it) }
            if (outs.isEmpty()) { toast("Money in can't go to Expense"); return 0 }
            val moved = outs.associate { e ->
                val m = movedTo(e, entries, Cat.OTHER, false, null)
                val n = name.ifBlank { m.item.trim().takeUnless { i -> i.isBlank() || Cat.entries.any { it.label.equals(i, true) } } ?: account }
                e.id to withSub(m, n)
            }
            val after = entries.map { moved[it.id] ?: it }
            sides = Sides.intoExpenseAccount(sides, moved.values.map { Sides.thingName(it) }.distinctBy { it.lowercase() }, account)
            store.saveSides(sides)
            store.recordMove(entries, after)?.let { save(after) }
            val skipped = ids.size - outs.size
            toast("✓ Moved ${outs.size} " + (if (outs.size == 1) "entry" else "entries") + " to $account" + (if (skipped > 0) " ($skipped skipped)" else ""))
            return outs.size
        }
        // "Transport › Petrol": the category, and the sub-category that becomes the entry's item.
        val (catLabel, sub) = if (kind == "expense") splitSub(t) else t to ""
        val cat = if (kind == "expense") Cat.entries.firstOrNull { it.label.equals(catLabel, true) } ?: return 0 else null
        var skipped = 0
        val after = entries.map { e ->
            if (e.id !in ids) return@map e
            val out = isOutflow(e)
            when (kind) {
                "party" -> movedTo(e, entries, null, false, t)
                "expense" -> if (out) movedTo(e, entries, cat, false, null).let { if (sub.isNotBlank()) withSub(it, sub) else it } else e.also { skipped++ }
                "income" -> if (!out) e.copy(type = Type.AAMDANI, category = Cat.TANKHWAH, person = "", item = t, paid = false) else e.also { skipped++ }
                else -> e.copy(type = if (out) Type.PURCHASE else Type.SALE, category = if (out) Cat.STOCK else Cat.SALES, person = "", item = t, paid = false)
            }
        }
        val record = store.recordMove(entries, after)
        if (record == null) { toast(if (skipped > 0) "Money out can't go to Income, money in can't go to Expense" else "Already there"); return 0 }
        save(after)
        scope.launch {
            val moved = ids.size - skipped
            val msg = "✓ Moved $moved " + (if (moved == 1) "entry" else "entries") + " to $t" + (if (skipped > 0) " ($skipped skipped)" else "")
            if (snackbar.showSnackbar(msg, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                val restored = restoreMoveBatch(entries, record)
                if (restored != null) { save(restored); store.forgetMove(record.id) } else toast("Cannot undo: entries were changed after the move.")
            }
        }
        return ids.size - skipped
    }

    /** Moves a whole khata into another (or renames it): party into party merges; otherwise every entry moves. */
    fun moveKhata(kind: String, from: String, toKind: String, to: String) {
        val t = to.trim()
        if (t.isEmpty() || (kind == toKind && t.equals(from, true))) return
        if (kind == "party" && toKind == "party") { renameOrMergeKhata(from, t, merge = entries.any { it.person.equals(t, true) }); return }
        moveEntries(khataEntries(kind, from).map { it.id }.toSet(), toKind, t)
    }

    /** Handles typed or spoken commands: search, edit, delete, clear all. Returns true if it was a command. */
    fun handleCommand(text: String): Boolean {
        val c = Commands.read(text) ?: return false
        when (c.action) {
            Commands.Action.SEARCH -> { results = c.query to false; people = null }
            Commands.Action.EDIT -> { results = c.query to true; people = null }
            Commands.Action.DELETE -> askDelete(c.query, scopeKhataEntries(matchEntries(entries, c.query)))
            Commands.Action.DELETE_PERIOD -> {
                val period = c.period ?: return false
                askDelete(period.label(), scopeKhataEntries(matchEntriesByPeriod(entries, period)))
            }
            Commands.Action.CLEAR_ALL -> {
                val targets = scopeKhataEntries(entries)
                if (targets.isEmpty()) toast("There are no entries to delete")
                else confirm = "Delete ALL ${targets.size} entries in this view?" to targets.map { it.id }.toSet()
            }
        }
        return true
    }

    // Keep the offline reader up to date with what the person taught it and who is in the khata.
    LaunchedEffect(Unit) { Parser.learned = store.loadLearned() }
    LaunchedEffect(entries) {
        Parser.knownPeople = entries.mapNotNull { e -> e.person.trim().lowercase().takeIf { it.length >= 3 } }.toSet()
        Parser.owed = balances(entries).mapKeys { it.key.lowercase() }
    }

    /** When the person fixes a category, remember the words so it is right next time. */
    /** Names the person has entries with: people in the khata and names on transfers. */
    fun contactNames(): List<String> = (personAccounts(entries).map { it.name } + entries.mapNotNull { e ->
        e.note.trim().takeIf { it.startsWith("To ") || it.startsWith("From ") }?.substringAfter(' ')?.substringBefore(" · ")?.trim()
    }).mapNotNull { cleanPersonName(it) }.distinctBy { it.lowercase() }

    fun learnFrom(before: Entry?, after: Entry) {
        if (after.type != Type.KHARCHA || after.category == Cat.OTHER) return
        if (before != null && before.category == after.category && before.item == after.item) return
        val words = Parser.learnWords(after.note)
        if (words.isEmpty()) return
        store.learn(words, after.category, after.item)
        Parser.learned = store.loadLearned()
    }

    fun contextualizeCurrentKhata(list: List<Entry>): List<Entry> =
        applyKhataContext(list, if (ledger != null) ledgerPerson ?: activeLedgerPerson else account?.takeIf { it.main == PEOPLE }?.sub)

    fun addOffline(r: Parser.Result) {
        // A pasted bank SMS takes the shop's full name, category and note from its earlier entries.
        val contextualEntries = contextualizeCurrentKhata(r.entries).map { Recat.fromHistory(it, entries) }
        val contextualUnclear = contextualizeCurrentKhata(r.unclear).map { Recat.fromHistory(it, entries) }
        if (contextualEntries.isEmpty() && contextualUnclear.isEmpty()) {
            flash = Flash("How much? e.g. \"petrol 70\"", Flash.Kind.ANSWER)
            return
        }
        if (contextualEntries.isNotEmpty()) {
            val deduplicated = BankTransactionDeduplicator.filterNew(contextualEntries, entries)
            val freshEntries = deduplicated.fresh
            val skippedDuplicates = deduplicated.skipped
            if (freshEntries.isEmpty() && skippedDuplicates > 0) {
                val message = "This exact bank transaction is already saved. I didn't add it again."
                chatWatch = null
                toast(message)
                return
            }
            if (freshEntries.isNotEmpty()) {
                save(freshEntries + entries)
                lastAdded = freshEntries.map { it.id }
                chatSkippedDuplicates = if (chatWatch != null) skippedDuplicates else 0
                val ids = lastAdded.toSet()
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val suffix = if (skippedDuplicates > 0) " · skipped $skippedDuplicates duplicate bank alert(s)" else ""
                    val res = snackbar.showSnackbar(
                        "✓ Added " + freshEntries.joinToString(", ") { understoodLine(it, currency) } + suffix,
                        actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Short
                    )
                    if (res == SnackbarResult.ActionPerformed) moveToTrash(ids)
                }
            }
        }
        if (contextualUnclear.isNotEmpty()) pending = pending + contextualUnclear
    }

    /**
     * Reads entries locally. Unclear amounts or categories are shown for review; no remote model is called.
     */
    /** Applies a local change only while every target still matches the exact snapshot it was based on. */
    fun applyPlan(plan: EditPlan): Boolean {
        val expected = plan.changed.map { it.first } + plan.deleted
        if (expected.isEmpty() || !Accounts.snapshotsMatch(entries, expected)) return false
        val beforeEntries = entries
        val beforeTrash = trash
        val map = plan.changed.associate { it.first.id to it.second }
        val gone = plan.deleted.map { it.id }.toSet()
        val afterEntries = entries.filter { it.id !in gone }.map { map[it.id] ?: it }
        val moveRecord = store.recordMove(beforeEntries, afterEntries)
        save(afterEntries)
        if (gone.isNotEmpty()) {
            store.markTrashed(gone)
            saveTrash(plan.deleted + trash.filter { it.id !in gone })
        }
        plan.changed.forEach { (b, a) -> learnFrom(b, a) }
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val res = snackbar.showSnackbar("✓ " + plan.message, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Short)
            if (res == SnackbarResult.ActionPerformed) {
                save(beforeEntries)
                saveTrash(beforeTrash)
                moveRecord?.let { store.forgetMove(it.id) }
            }
        }
        return true
    }

    /**
     * "kachi eint ke pese abhi nahi diye" marks that purchase as on credit (the supplier goes in To pay);
     * "Afzal ko eint ke pese de diye" marks it as paid. Returns false when no sale or purchase fits.
     */
    fun applyPayStatus(text: String): Boolean {
        val st = Parser.payStatus(text) ?: return false
        val lower = text.lowercase()
        val words = lower.split(Regex("""[^\p{L}]+""")).filter { it.isNotEmpty() }
        val latestRef = words.any { it in setOf("last", "latest", "newest", "recent", "pichli", "pichhli", "akhri", "aakhri", "previous") } &&
            words.any { it in setOf("entry", "entries", "record", "transaction", "stock", "sale", "sales", "purchase", "purchases", "item", "payment") }
        val saysReceived = words.any { it in setOf("receive", "received", "recieve", "recieved", "mila", "mili", "mile", "aayi", "aai", "aaya", "aaye", "vasool", "vasooli", "collected") }
        val saysSale = words.any { it in setOf("sale", "sales", "sold", "becha", "bechi", "customer", "buyer") }
        val saysPurchase = words.any { it in setOf("purchase", "purchases", "purchased", "bought", "kharida", "khareeda", "kharidi", "supplier", "vendor") }
        val saysNotPaid = words.any { it in setOf("nahi", "nahin", "nhi", "ni", "not", "didnt", "na") } &&
            words.any { it in setOf("paid", "pay", "diye", "diya", "di", "ada", "chuka") }
        val preferredType = when {
            saysSale -> Type.SALE
            saysPurchase -> Type.PURCHASE
            // "last stock entry ..." means the newest matching trade, regardless of direction.
            latestRef -> null
            saysReceived -> Type.SALE
            saysNotPaid -> Type.PURCHASE
            else -> null
        }
        val trades = entries.filter { isTrade(it.type) }.sortedByDescending { it.createdAt }
        if (trades.isEmpty()) {
            toast("No sale or stock purchase found to update. Add the entry first, then tell me its payment status.")
            return true
        }
        val candidates = if (preferredType != null) trades.filter { it.type == preferredType } else trades
        if (candidates.isEmpty()) {
            toast(if (preferredType == Type.SALE) "I couldn't find a sale to update. Check the entry or mention the customer's name." else "I couldn't find a stock purchase to update. Check the entry or mention the supplier.")
            return true
        }
        fun hit(e: Entry, k: String) = e.person.equals(k, ignoreCase = true) ||
            e.item.lowercase().split(Regex("""\s+""")).any { w -> w.length >= 3 && (w.startsWith(k) || k.startsWith(w)) }
        val matched = if (st.keywords.isNotEmpty()) {
            candidates.firstOrNull { e -> st.keywords.all { k -> hit(e, k) } }
                ?: candidates.firstOrNull { e -> st.keywords.any { k -> hit(e, k) } }
        } else null
        val target = matched ?: if (st.keywords.isEmpty() && (latestRef || st.mentionsMoney)) candidates.firstOrNull() else null
        if (target == null) {
            toast("I couldn't match that payment to an entry. Mention the item or person, e.g. \"payment for the bricks not received\".")
            return true
        }
        val who = target.person.ifBlank { st.person }
        if (!st.paid && who.isBlank() && target.type == Type.PURCHASE) {
            toast("Please also say the supplier's name, e.g. \"last purchase not paid yet, supplier Aslam\".")
            return true
        }
        val updated = target.copy(paid = st.paid, person = who)
        // A cash payment saved with it in the same sentence did not happen after all.
        val payType = if (target.type == Type.SALE) Type.WAPIS_MILA else Type.WAPIS_DIYA
        val undone = if (st.paid) emptyList() else entries.filter {
            it.type == payType && it.person.equals(who, true) && kotlin.math.abs(it.createdAt - target.createdAt) < 5_000
        }
        val undoneIds = undone.map { it.id }.toSet()
        val after = entries.filter { it.id !in undoneIds }.map { if (it.id == target.id) updated else it }
        val bal = balances(after).entries.firstOrNull { it.key.equals(who, true) }?.value ?: 0.0
        val owe = when {
            who.isBlank() -> ""
            bal < -0.005 -> " · you will pay " + who + " " + money(currency, -bal)
            bal > 0.005 -> " · " + who + " will pay you " + money(currency, bal)
            else -> " · all settled with " + who
        }
        val label = target.item.ifBlank { if (target.type == Type.SALE) "Sale" else "Purchase" }
        val msg = when {
            st.paid -> label + " marked paid" + owe
            target.type == Type.SALE && who.isBlank() -> label + " marked unpaid; add the customer's name to track who owes you"
            else -> label + " marked on credit" + owe
        }
        if (updated == target && undone.isEmpty()) {
            toast(if (target.type == Type.SALE && !st.paid && who.isBlank()) label + " is already unpaid. Add the customer's name to track the payment." else msg)
        } else {
            if (!applyPlan(EditPlan(listOf(target to updated), undone, msg))) {
                toast("This transaction changed before the update could be applied. Nothing was changed.")
            }
        }
        return true
    }

    /**
     * The "Sort Other" list. Shops the app knows get their category straight away; for names it doesn't know
     * ("Atheer Meed Taiba", "Kholoud Rajeh") only the names go to the local engine once, and the person checks the list.
     */
    /** Sorts with the app's local merchant/category rules; unknown shops stay available for manual review. */
    fun openRecat() {
        recat = Recat.plan(entries)
        val unknown = recat.orEmpty().count { it.guess == Cat.OTHER }
        flash = Flash(
            if (unknown == 0) "All recognized shops are categorized. Review and tap Apply."
            else "$unknown shops need your category choice. Nothing was changed yet.",
            Flash.Kind.ANSWER
        )
    }

    // chatViaReader is written further down too.
    var chatRead: (String) -> Unit = { }
    // "315 wali entry ke baad …": the next entries read are put on that entry's day, a minute apart right after it.
    val placeAfter = remember { arrayOf<Long?>(null) }

    fun handleTextSafely(text: String, clock: Understand.Clock? = null, original: String? = null) {
        // "120000 awal eint tayyar hui": goods made go into stock at what one cost to make this month so far.
        Goods.readMade(text)?.let { (qty, said) ->
            val item = Goods.canonical(said, Goods.known(entries)).ifBlank { "Goods" }
            val e = madeEntry(item, qty, madeRate(entries, qty), System.currentTimeMillis())
            save(listOf(e) + entries)
            toast("✓ Made ${fmt(qty)} $item" + if (e.rate > 0) " · cost ${fmt(e.rate)} each" else " · add this month's costs to see the cost of one")
            return
        }
        // "ghar ka bijli 3000": the entry goes to the book it names, without switching books.
        Books.route(text, store.businesses())?.let { (id, rest) ->
            if (id == store.business) { handleTextSafely(rest, clock, original); return }
            val name = store.businesses().firstOrNull { it.first == id }?.second ?: "that book"
            val found = Parser.parse(rest).entries
            if (found.isEmpty()) { toast("Open $name to add this one"); return }
            store.saveFor(id, found + store.loadFor(id))
            toast("✓ Saved in $name: " + found.joinToString(", ") { understoodLine(it, currency) })
            return
        }
        // "Other wali entries theek karo": the app sorts them itself (the local engine only fixed the wording).
        if (Recat.isCommand(text)) { openRecat(); return }
        // A vague "change an entry" is not enough information to edit safely; ask what to change.
        val normalizedWords = text.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        val genericEditWords = setOf(
            "koi", "koee", "any", "entry", "entries", "record", "transaction", "last", "latest", "newest", "recent",
            "pichli", "pichhli", "akhri", "aakhri", "previous", "change", "edit", "update", "badlo", "badal",
            "karo", "kar", "kr", "do", "dein", "krdo", "kardo", "please", "plz", "the", "a", "an", "meri", "my"
        )
        val hasEditVerb = normalizedWords.any { it in setOf("change", "edit", "update", "badlo", "badal", "correct", "fix", "theek", "thik") }
        val hasEntryRef = normalizedWords.any { it in setOf("entry", "entries", "record", "transaction") }
        val vagueEdit = hasEditVerb && hasEntryRef && text.none { it.isDigit() } && normalizedWords.all { it in genericEditWords }
        if (vagueEdit) {
            toast("Which entry, and what should change? For example: \"last entry was 400 not 500\" or \"change petrol entry category to food\".")
            return
        }
        // Process payment-status statements before stock questions, generic edit commands, or the new-entry parser.
        // But never mutate an entry when the person is asking a question.
        val statusQuestion = text.trim().endsWith("?") ||
            normalizedWords.any { it in setOf("kya", "kia", "kitna", "kitne", "kitni", "how", "what", "who", "when", "where", "which", "whether") }
        if (!statusQuestion && applyPayStatus(text)) return
        if (handleCommand(text)) return
        if (Questions.isQuestion(text)) {
            val a = Questions.answer(text, entries, currency)
            if (a != null) {
                if (a.search == Questions.PAY || a.search == Questions.RECEIVE) {
                    results = null
                    people = a.search == Questions.RECEIVE
                } else if (a.search != null) {
                    // Open the person's khata (or the matching entries) with the answer on top.
                    people = null
                    answerText = a.text
                    results = a.search to false
                } else {
                    flash = Flash(a.text, Flash.Kind.ANSWER)
                }
                return
            }
            flash = Flash("Sorry, I didn't get that. Try 'food this month'.", Flash.Kind.ANSWER)
            return
        }
        // Simple changes (date, amount) are done offline straight away, with Undo.
        Edits.plan(text, entries)?.let {
            if (!applyPlan(it)) flash = Flash("The matching entry changed before the update could be applied. Nothing was changed.", Flash.Kind.ANSWER)
            return
        }
        if (Edits.looksLikeEdit(text) && entries.isNotEmpty()) {
            // The AI never changes entries itself: if the app's own reader couldn't place it, say so.
            flash = Flash("Which entry? e.g. \"make the last entry 400\" or \"delete today's entries\"", Flash.Kind.ANSWER)
            return
        }
        val after = placeAfter[0].also { placeAfter[0] = null }
        val r = Parser.parse(text).let { p ->
            if (clock == null) p else Parser.Result(p.entries.map { Understand.at(it, clock) }, p.unclear.map { Understand.at(it, clock) })
        }.let { p ->
            if (after == null) p
            else Parser.Result(
                p.entries.mapIndexed { i, e -> e.copy(date = after + (i + 1) * 60_000L) },
                p.unclear.mapIndexed { i, e -> e.copy(date = after + (p.entries.size + i + 1) * 60_000L) }
            )
        }
        // Goods said without a price are asked about here (the rate), not sent to the local engine.
        val askRate = r.unclear.isNotEmpty() && r.unclear.all { it.qty > 0 }
        val unsure = !askRate && (r.unclear.isNotEmpty() || r.entries.isEmpty()) ||
            r.entries.any { it.type == Type.KHARCHA && it.category == Cat.OTHER }
        // No network fallback: the local parser either saves a clear entry or asks the person to review it.
        if (!unsure || r.entries.isNotEmpty() || r.unclear.isNotEmpty()) {
            if (r.entries.isNotEmpty() && (r.unclear.isNotEmpty() || r.entries.any { it.type == Type.KHARCHA && it.category == Cat.OTHER })) {
                confirmNew = (r.entries + r.unclear) to (original ?: text)
            } else addOffline(r)
            return
        }
        addOffline(r)
    }

    /** A shared bill: your share is the expense, the others' shares go in their khata. Saved with Undo. */
    fun addSplit(p: Split.Plan) {
        val list = Split.entries(p)
        if (list.isEmpty()) { flash = Flash("How much? e.g. \"petrol 70\"", Flash.Kind.ANSWER); return }
        save(list + entries)
        lastAdded = list.map { it.id }
        val ids = lastAdded.toSet()
        val mine = list.filter { it.type == Type.KHARCHA }.sumOf { it.amount }
        val others = list.filter { it.type == Type.DIYA }
        val owe = list.firstOrNull { it.type == Type.LIYA }
        val msg = "✓ " + p.bill.category.label + " " + fmt(mine) + " (your share)" +
            (if (others.isNotEmpty()) " · " + others.joinToString(" · ") { it.person + " " + fmt(it.amount) } + " to receive" else "") +
            (if (owe != null) " · " + fmt(owe.amount) + " to pay " + owe.person else "")
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val res = snackbar.showSnackbar(msg, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Short)
            if (res == SnackbarResult.ActionPerformed) moveToTrash(ids)
        }
    }

    /** The names typed or said after "Who were the other 2?". */
    fun answerSplit(text: String) {
        val p = splitAsk ?: return
        val names = Split.namesIn(Translit.toRoman(text), contactNames())
        if (names.isEmpty()) { toast("Please say the names, e.g. \"Ali and Bilal\"."); return }
        val full = p.with(names)
        if (full.missing > 0) { splitAsk = full; return }
        splitAsk = null
        addSplit(full)
    }

    /** What the person meant, after "smart understanding": a new entry, or a command. */
    fun act(u: Understand.Result, original: String? = null) {
        when (u.kind) {
            Understand.Kind.DELETE_LAST -> {
                val last = entries.maxByOrNull { it.createdAt }
                if (last == null) toast("There are no entries")
                else confirm = "Delete the last entry: ${entryTitle(last)} ${fmt(last.amount)} ${currency}?" to setOf(last.id)
            }
            Understand.Kind.UNDO -> {
                val ids = lastAdded.filter { id -> entries.any { it.id == id } }
                if (ids.isEmpty()) toast("Nothing to undo") else { lastAdded = emptyList(); moveToTrash(ids.toSet()) }
            }
            Understand.Kind.OPEN_KHATA -> {
                val name = u.contact
                if (name == null) handleTextSafely(u.text, u.clock, original)
                else openParty(name)
            }
            Understand.Kind.SUMMARY -> { reportStart = ReportKind.CASH_OUT; tab = Tab.REPORTS }
            Understand.Kind.ENTRY -> {
                // "khana 30 ali bilal ke sath": a shared bill.
                val sp = Split.detect(u.text, contactNames())
                if (sp == null) handleTextSafely(u.text, u.clock, original)
                else {
                    val p = if (u.clock == null) sp else Split.Plan(Understand.at(sp.bill, u.clock), sp.payer, sp.names, sp.shares, sp.people)
                    if (p.missing != 0) splitAsk = p else addSplit(p)
                }
            }
        }
    }

    fun handleText(text: String, original: String? = null) {
        if (splitAsk != null) { answerSplit(text); return }
        try {
            // Smart understanding first (offline): spelling, numbers said as words, names, time, commands.
            val u = Understand.read(Translit.toRoman(text), contactNames(), wordFixes)
            if (u.choices.size > 1) { askWho = u; return }
            act(u, original)
        } catch (e: Exception) {
            // Never close the app because a sentence was not understood.
            toast("Sorry, I couldn't read that. Tap + to add it by hand.")
        }
    }

    /** The records on the screen the person is looking at (a search or a khata), so "inko" / "ye sari" means them. */
    fun screenList(): Pair<String, List<Entry>>? {
        val activePerson = if (ledger != null) ledgerPerson ?: activeLedgerPerson
            else account?.takeIf { it.main == PEOPLE }?.sub
        activePerson?.let { p ->
            val list = entries.filter { it.person.equals(p, true) }
            return "$p's account (${list.size} records)" to list
        }
        results?.let { (q, _) ->
            val person = entries.map { it.person.trim() }.firstOrNull { it.isNotEmpty() && it.equals(q.trim(), true) }
            val list = if (person != null) entries.filter { it.person.trim().equals(person, true) && withPerson(it) } else matchEntries(entries, q)
            return "search '$q' (${list.size} records)" to list
        }
        return null
    }

    /** Moves every entry in the currently open khata to another saved khata, preserving entry data. */
    fun handleCurrentKhataMoveCommand(text: String): String? {
        val source = (if (ledger != null) ledgerPerson ?: activeLedgerPerson
            else account?.takeIf { it.main == PEOPLE }?.sub) ?: return null
        val roman = runCatching { Translit.toRoman(text) }.getOrDefault(text).lowercase()
        if (!Accounts.isExplicitBulkKhataMoveRequest(roman)) return null

        val destination = Accounts.khataNameMentionedIn(roman, source, entries.map { it.person })
            ?: return "I couldn't find that account. Please say its exact saved name."
        val sourceEntries = entries.filter { it.person.equals(source, ignoreCase = true) }
        if (sourceEntries.isEmpty()) return "No entries found in $source's account. Nothing was moved."
        val changes = sourceEntries.map { old -> old to old.copy(person = destination) }
        if (!applyPlan(EditPlan(changes, emptyList(), "Moved ${changes.size} entries from $source to $destination"))) {
            return "The entries changed meanwhile, so nothing was moved. Please try again."
        }
        return "${changes.size} entries $source se $destination me move ho gayi."
    }

    /**
     * Handles the explicit "all entries gave and received" request only inside an open person's khata.
     * Transfers are converted using the running balance; ordinary expenses and income are left untouched.
     * Returns null when this is not that command.
     */
    fun handleCurrentKhataBulkCommand(text: String): String? {
        val person = (if (ledger != null) ledgerPerson ?: activeLedgerPerson else account?.takeIf { it.main == PEOPLE }?.sub) ?: return null
        val m = runCatching { Translit.toRoman(text) }.getOrDefault(text).lowercase()
        val all = Regex("""\b(all|sab|sari|saari|tamam|here|yahan|yaha|these|ye|in sab)\b""").containsMatchIn(m)
        val records = Regex("""\b(entr(?:y|ies)|records?|transactions?)\b""").containsMatchIn(m)
        val directions = Regex("""\b(gave|give|given|received|receive|got|diye|diya|mila|mili)\b""").containsMatchIn(m)
        val action = Regex("""\b(kar do|kr do|kardo|krdo|bana do|bna do|convert|change|make|set|darj|dalo|dal do|karo|kro)\b""").containsMatchIn(m)
        if (!all || !records || !directions || !action) return null

        val changed = convertPersonTransfersToLedgerEntries(entries, person)
        if (changed.isEmpty()) return "No transfer entries found to convert in " + person + "'s account."
        val message = "Converted " + changed.size + " transfer entries in " + person + "'s account to gave/received entries"
        if (!applyPlan(EditPlan(changed, emptyList(), message))) {
            return "The account changed meanwhile, so nothing was changed. Please try again."
        }
        return "Done. Converted " + changed.size + " transfer entries in " + person + "'s account."
    }

    // The rows the last answer listed, kept with that chat message ("3 no entry Hamid ke khata me bhej do").
    val listedRows = remember { arrayOf(emptyList<String>()) }
    /**
     * Carries out what the local engine understood. The AI only translated; every record is picked, counted, added up,
     * deleted or changed here by the app. Returns a line to show, or null when the action shows itself.
     */
    fun runFixed(f: NativeChatEngine.Fixed, said: String, inChat: Boolean): String? {
        // "Inko / ye sari": nothing narrowed down, so it means the records on screen.
        val onScreen = screenList()
        // A vague singular instruction must never silently edit or delete an entire khata.
        val saidRoman = runCatching { Translit.toRoman(said) }.getOrDefault(said).lowercase()
        val explicitlyAll = Regex("""\b(all|every|sab|sari|saari|tamam|these|in sab)\b""").containsMatchIn(saidRoman)
        if (f.filter.isEmpty && onScreen != null && onScreen.second.size > 1 &&
            f.kind in setOf("delete", "change", "to_khata") && !explicitlyAll) {
            return "Which entry in ${onScreen.first}? Tell me the amount or date, or say 'all entries'."
        }
        val q = if (f.filter.isEmpty && onScreen != null && f.kind in setOf("delete", "change", "to_khata", "reread", "ask", "paid_by"))
            Query.Filter(ids = onScreen.second.map { it.id }.toSet()) else f.filter
        // When chatting inside a khata, actions and searches must never leak into another khata.
        fun scoped(list: List<Entry>): List<Entry> = scopeKhataEntries(list)
        fun clarifyMultiple(action: String, hits: List<Entry>, allowAll: Boolean = true): String? {
            if (!Accounts.requiresTargetClarification(hits.size, explicitlyAll, allowAll)) return null
            val preview = hits.take(4).joinToString("\n") { e ->
                shortDate(e.date) + " · " + entryTitle(e) + " · " + fmt(e.amount) + " " + currency
            }
            listedRows[0] = hits.take(4).map { it.id }
            return "${hits.size} matching entries for $action:\n$preview\nWhich one do you mean? Say the date or amount, or 'all entries'."
        }
        return when (f.kind) {
            "entry" -> {
                if (f.text.none { it.isDigit() }) return f.reply.ifBlank { "How much? e.g. \"${f.text.ifBlank { "petrol" }} 50\"" }
                if (inChat) chatRead(f.text) else handleText(f.text, original = said)
                null
            }
            "entry_after" -> {
                val anchor = entries.firstOrNull { it.id in f.filter.ids }
                if (anchor != null) placeAfter[0] = anchor.date
                if (inChat) chatRead(f.text) else handleText(f.text, original = said)
                null
            }
            "plan" -> {
                val plan = f.plan ?: return "I couldn't build a safe change plan. Nothing was changed."
                pendingPlan = plan
                "Check them, then tap Apply or Cancel."
            }
            "clear_all" -> {
                val targets = scoped(entries)
                if (targets.isEmpty()) "There are no entries in this view."
                else {
                    askDelete("all " + targets.size + " entries in this view", targets)
                    "Found " + targets.size + " entries. Confirm the delete dialog to move them to Trash. Nothing is deleted yet."
                }
            }
            "ask" -> {
                val available = scoped(entries)
                if (f.what == "balance" && q.persons.size == 1) {
                    Questions.answer(q.persons.first() + " kitna", available, currency)?.text ?: "No entries with ${q.persons.first()}."
                } else {
                    val picked = Query.select(available, q)
                    if (f.what == "list") listedRows[0] = Query.shown(picked).map { it.id }
                    val main = Query.answer(picked, f.what.ifBlank { "sum" }, q, currency)
                    // "kitna kharcha": money that went out as loans or paybacks that day is shown too, so nothing looks missing.
                    if (q.types == setOf(Type.KHARCHA) && f.what.ifBlank { "sum" } == "sum") {
                        val outs = Query.Filter(q.from, q.to, setOf(Type.DIYA, Type.WAPIS_DIYA), q.persons, emptySet(), q.items, q.min, q.max, q.last, false, q.notItems, q.ids, q.createdFrom, q.createdTo)
                        val other = Query.select(available, outs)
                        if (other.isEmpty()) main
                        else if (Query.select(available, q).isEmpty()) {
                            "No cash-expense entries found (" + Query.label(q) + "). Other money out: " +
                                Query.answer(other, "sum", outs, currency)
                        } else main + "\nOther money out: " + Query.answer(other, "sum", outs, currency)
                    } else main
                }
            }
            "delete" -> {
                if (q.isEmpty) return "Which entries? e.g. \"delete today's entries\""
                val hits = scoped(Query.select(entries, q))
                if (hits.isEmpty()) return "Nothing found (${Query.label(q)})."
                clarifyMultiple("delete", hits)?.let { return it }
                askDelete(Query.label(q), hits)
                null
            }
            "change" -> {
                // "Other wali expense me dal do": that's sorting Other into real categories.
                if (q.cats == setOf(Cat.OTHER) && (f.set["category"].isNullOrBlank() || f.set["category"].equals("expense", true))) {
                    openRecat(); return null
                }
                if (q.isEmpty) return "Which entry? e.g. \"the laptop entry\""
                if (f.set.isEmpty()) return runFixed(NativeChatEngine.Fixed("", "reread", "", "", q), said, inChat)
                val hits = scoped(Query.select(entries, q))
                if (hits.isEmpty()) return "Nothing found (${Query.label(q)})."
                // Entries picked exactly (by id) are meant as they are; no need to ask "which one".
                if (f.filter.ids.isEmpty()) clarifyMultiple("change", hits)?.let { return it }
                val changed = hits.map { it to Query.change(it, f.set) }.filter { (a, b) -> a != b }
                if (changed.isEmpty()) return "Already like that."
                if (!applyPlan(EditPlan(changed, emptyList(), "Changed ${changed.size} " + (if (changed.size == 1) "entry" else "entries")))) {
                    return "The entries changed meanwhile, so nothing was changed. Please search again."
                }
                changed.take(3).joinToString("; ") { (a, b) -> entryTitle(a) + " " + fmt(a.amount) + " → " + entryTitle(b) + " " + fmt(b.amount) } +
                    if (changed.size > 3) " +${changed.size - 3} more" else ""
            }
            "rename_khata" -> {
                val (kind, from, to) = Triple(f.set["kind"].orEmpty(), f.set["from"].orEmpty(), f.set["to"].orEmpty())
                if (kind == "expense") return "Expense categories keep their names. Say which entries should move instead."
                if (kind == "party") renameOrMergeKhata(from, to, merge = false) else moveKhata(kind, from, kind, to)
                "Renamed $from → $to"
            }
            "move_khata" -> {
                val from = f.set["from"].orEmpty()
                val to = f.set["to"].orEmpty()
                val n = khataEntries(f.set["kind"].orEmpty(), from).size
                if (n == 0) return "No entries in $from."
                moveKhata(f.set["kind"].orEmpty(), from, f.set["toKind"].orEmpty(), to)
                "All of $from ($n " + (if (n == 1) "entry" else "entries") + ") → $to"
            }
            "to_khata" -> {
                // "2000 aur 5000 wali entry Noor Building Contracting me": an income or business khata, not a party.
                f.set["kind"]?.let { kind ->
                    val name = f.set["name"].orEmpty()
                    val hits = scoped(Query.select(entries, q))
                    if (hits.isEmpty()) return "Nothing found (${Query.label(q)})."
                    val moved = moveEntries(hits.map { it.id }.toSet(), kind, name)
                    return if (moved == 0) "Nothing moved: money out can't go to Income, money in can't go to Expense."
                    else "$moved " + (if (moved == 1) "entry" else "entries") + " → $name"
                }
                // "Ye sari Abrar D360 ka khata bana do": these records become that khata's lene-dene, in date order,
                // each one a loan or a repayment by the running balance (money out = they owe me, money in = back / I owe).
                val name = f.set["person"]?.trim()?.takeIf { it.isNotEmpty() } ?: f.payer.ifBlank { return "Which account? e.g. \"Hamid's account\"" }
                if (q.isEmpty) return "Which entries? e.g. \"the D360 entries\""
                val hits = scoped(Query.select(entries, q))
                    .filter { !it.person.equals(name, true) }.sortedWith(compareBy<Entry> { it.date }.thenBy { it.createdAt })
                if (hits.isEmpty()) return "Nothing found (${Query.label(q)})."
                // Entries picked one by one ("3 no entry", "ye entry") are meant exactly; no need to ask again.
                if (f.filter.ids.isEmpty()) clarifyMultiple("move to $name", hits)?.let { return it }
                var work = entries
                val changed = hits.map { e ->
                    val moved = movedTo(e, work, null, false, name).copy(item = e.item.ifBlank { "Loans" })
                    work = work.map { if (it.id == e.id) moved else it }
                    e to moved
                }
                if (!applyPlan(EditPlan(changed, emptyList(), "Moved ${changed.size} to $name"))) {
                    return "The entries changed meanwhile, so nothing was moved. Please search again."
                }
                val bal = personAccounts(work).firstOrNull { it.name.equals(name, true) }?.balance ?: 0.0
                "${changed.size} entries → $name · " + when {
                    bal > 0.005 -> "$name will give you ${fmt(bal)}"
                    bal < -0.005 -> "you will give $name ${fmt(-bal)}"
                    else -> "settled"
                }
            }
            "paid_by" -> {
                // "Aaj jo khana khaya us ke paise Nadeem ne diye": find that meal and make it "Nadeem paid".
                val payer = f.payer.ifBlank { return "Who paid? e.g. \"Nadeem paid\"" }
                val q2 = Query.Filter(q.from, q.to, setOf(Type.KHARCHA), emptyList(), q.cats, q.items, q.min, q.max, q.last, q.noPeople, q.notItems, q.ids, q.createdFrom, q.createdTo)
                if (q2.from == null && q2.to == null && q2.createdFrom == null && q2.createdTo == null &&
                    q2.cats.isEmpty() && q2.items.isEmpty() && q2.ids.isEmpty()) return "Which one? e.g. \"today's food\""
                val hits = scoped(Query.select(entries, q2))
                // The one that mentions the payer comes first ("Khana with nadeem").
                val candidates = hits.filter { it.note.contains(payer, true) }.ifEmpty { hits }
                clarifyMultiple("mark as paid by $payer", candidates, allowAll = false)?.let { return it }
                val h = candidates.firstOrNull() ?: return "Nothing found (${Query.label(q2)})."
                // A bill I split earlier: the others' shares were "to receive" for me; now the payer is owed instead.
                val siblings = scoped(entries).filter { it.id != h.id && it.createdAt == h.createdAt && it.type == Type.DIYA && it.note.contains("share of", true) }
                val shared = siblings.isNotEmpty() || h.note.contains(payer, true)
                val total = h.amount + siblings.sumOf { it.amount }
                val mine = if (siblings.isNotEmpty()) h.amount else if (shared) Math.round(h.amount * 50.0) / 100.0 else h.amount
                val what = h.item.ifBlank { h.category.label }
                val myEntry = h.copy(amount = mine, note = if (shared) "My share · shared ${fmt(total)} · paid by $payer" else "Paid by $payer")
                val owe = h.copy(id = h.id + "p", type = Type.LIYA, amount = mine, category = Cat.UDHAAR, item = what, person = payer,
                    note = "$payer paid $what (${fmt(total)}), my share")
                val before = entries
                val gone = siblings.map { it.id }.toSet() + h.id
                save(listOf(myEntry, owe) + entries.filter { it.id !in gone })
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val res = snackbar.showSnackbar("✓ $payer paid", actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Short)
                    if (res == SnackbarResult.ActionPerformed) save(before)
                }
                "${entryTitle(h)} ${fmt(total)} paid by $payer → your share ${fmt(mine)} · you will give $payer ${fmt(mine)}"
            }
            "reread" -> {
                // "Galat hai, theek karo": the app reads each entry's own note again with what it knows now.
                if (q.isEmpty) return "Which entry? e.g. \"the laptop entry\""
                val hits = scoped(Query.select(entries, q))
                if (hits.isEmpty()) return "Nothing found (${Query.label(q)})."
                clarifyMultiple("re-read", hits)?.let { return it }
                val names = contactNames()
                val swaps = hits.mapNotNull { old ->
                    // The note keeps the words ("Khana ali"); the amount is put back when it isn't in it.
                    val said = if (old.note.any { it.isDigit() }) old.note else old.note + " " + fmt(old.amount).replace(",", "")
                    val u = runCatching { Understand.read(said, names, wordFixes) }.getOrNull() ?: return@mapNotNull null
                    val fresh = Split.detect(u.text, names)?.let { Split.entries(it) } ?: Parser.parse(u.text).entries
                    val list = fresh.mapIndexed { i, e -> e.copy(id = old.id + "r" + i, date = old.date, createdAt = old.createdAt + i) }
                    val same = list.size == 1 && list[0].type == old.type && list[0].category == old.category &&
                        list[0].item == old.item && list[0].amount == old.amount && list[0].person == old.person
                    if (list.isEmpty() || same) null else old to list
                }
                if (swaps.isEmpty()) return "Looks right to the app. Say what should change, e.g. \"it was food, not laptop\"."
                val before = entries
                val gone = swaps.map { it.first.id }.toSet()
                save(swaps.flatMap { it.second } + entries.filter { it.id !in gone })
                val line = swaps.joinToString("; ") { (o, n) ->
                    entryTitle(o) + " " + fmt(o.amount) + " → " + n.joinToString(" · ") { entryTitle(it) + " " + fmt(it.amount) }
                }
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val res = snackbar.showSnackbar("✓ Fixed ${swaps.size}", actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Short)
                    if (res == SnackbarResult.ActionPerformed) save(before)
                }
                line
            }
            "open" -> {
                val name = q.persons.firstOrNull()
                if (name != null) {
                    openParty(name)
                    null
                } else {
                    val term = (q.items + q.cats.map { it.label }).firstOrNull()
                    if (term == null) {
                        // Date/type-only list requests have no item term; answer from the exact database filter.
                        if (!q.isEmpty) return runFixed(
                            NativeChatEngine.Fixed("", "ask", "", "list", q), said, inChat
                        )
                        return "What should I show? Add a category, person, date, or amount range."
                    }
                    results = term to false; people = null
                    null
                }
            }
            "duplicates" -> {
                val source = if (q.isEmpty) scoped(entries) else scoped(Query.select(entries, q))
                val pairs = Query.likelyDuplicateExpenses(source)
                if (pairs.isEmpty()) {
                    "I couldn't find likely duplicate expenses in the saved records."
                } else {
                    val df = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US)
                    "Likely duplicate expenses (nothing deleted):\n" +
                        pairs.take(8).joinToString("\n") { (a, b) ->
                            "${df.format(java.util.Date(a.date))} · ${entryTitle(a)} · ${fmt(a.amount)} " + currency +
                                "  ↔  ${df.format(java.util.Date(b.date))} · ${entryTitle(b)} · ${fmt(b.amount)} " + currency
                        } + if (pairs.size > 8) "\n+${pairs.size - 8} more pairs" else ""
                }
            }
            "sort_other" -> { openRecat(); null }
            "undo" -> {
                val ids = lastAdded.filter { id -> entries.any { it.id == id } }
                if (ids.isEmpty()) "Nothing to undo" else { lastAdded = emptyList(); moveToTrash(ids.toSet()); null }
            }
            "chat" -> f.reply.ifBlank { "🙂" }
            else -> f.reply.ifBlank { "The app can't do that yet." }
        }
    }

    /** Adds a message to the chat and keeps it on the phone. */
    fun postChat(text: String, isUser: Boolean, entryIds: List<String> = emptyList(), attachment: String = "", meta: String = "", listIds: List<String> = emptyList()) {
        // The answer to a translated message carries what it was read as, in its small line (option cards have none).
        val card = meta.startsWith("ask=") || meta.startsWith("reward")
        val note = if (isUser || card) "" else sayNote[0].also { sayNote[0] = "" }
        // Every answer names who gave it on its small line (the APK shows it): the AI's carries its own; the rest are the app's.
        val named = if (isUser || card || "usage=" in meta) meta else meta + (if (meta.isBlank()) "" else "; ") + "usage=App engine"
        val noted = if (note.isBlank()) named else named.replace(Regex("""usage=([^;]+)""")) { "usage=" + it.groupValues[1] + " · " + note }
        val message = ChatMessage(
            listIds = listIds,
            id = "chat-" + System.currentTimeMillis() + "-" + System.nanoTime(),
            isUser = isUser,
            text = text,
            entryIds = entryIds,
            attachment = attachment,
            meta = noted
        )
        chatLog.record(message)
        val updated = chatMessages + message
        chatMessages = updated
        store.saveChatMessages(updated)
        if (!isUser) sendChatLog()
        if (!isUser && homeChatFlash) {
            flash = Flash(text, Flash.Kind.ANSWER)
            homeChatFlash = false
        }
    }

    chatSink[0] = { m ->
        chatWatch = null
        postChat(m.removePrefix("✨ ").trim(), isUser = false)
    }

    // When a chat message adds or changes entries, say so in the chat (new ones as a saved card with Undo).
    LaunchedEffect(entries) {
        val before = chatWatch ?: return@LaunchedEffect
        if (entries === before) return@LaunchedEffect
        val beforeById = before.associateBy { it.id }
        val afterById = entries.associateBy { it.id }
        val added = entries.filter { it.id !in beforeById }
        val removed = before.count { it.id !in afterById }
        val updated = beforeById.keys.intersect(afterById.keys).count { id -> beforeById[id] != afterById[id] }
        val skipped = chatSkippedDuplicates
        chatSkippedDuplicates = 0
        chatWatch = null
        val summary = when {
            added.isNotEmpty() && removed == 0 && updated == 0 ->
                "✓ " + added.size + " " + (if (added.size == 1) "entry" else "entries") + " saved" +
                    if (skipped > 0) ". Skipped $skipped duplicate bank alert(s)." else "."
            removed > 0 && added.isEmpty() && updated == 0 ->
                "✓ Moved $removed " + (if (removed == 1) "entry" else "entries") + " to Trash."
            added.isEmpty() && removed == 0 && updated > 0 ->
                "✓ Updated $updated " + (if (updated == 1) "entry" else "entries") + "."
            added.isNotEmpty() || removed > 0 || updated > 0 ->
                "✓ Updated records: added ${added.size}, removed $removed, changed $updated." +
                    if (skipped > 0) ". Skipped $skipped duplicate bank alert(s)." else ""
            else -> "No database change was detected. Please review the requested action."
        }
        val trace = "ledger-sync=confirmed; added=${added.size}; removed=$removed; updated=$updated; duplicateSkipped=$skipped"
        postChat(summary, isUser = false, entryIds = added.map { it.id }, meta = trace)
    }

    /**
     * Creates a user-approved, shareable diagnostics file. It contains the saved chat transcript and
     * local-engine traces only; it never includes the ledger, contact list, credentials, or attachment bytes.
     */
    fun shareChatDiagnostics() {
        try {
            val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
            dir.listFiles()?.forEach { runCatching { it.delete() } }
            // The full chat log survives "Clear chat"; it is the record used to find and fix wrong answers.
            val records = chatLog.load().ifEmpty {
                chatMessages.map { ChatLogRecord(it.id, it.timestamp, it.isUser, it.text, it.meta) }
            }
            val appVersion = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull() ?: "unknown"
            val report = chatDiagnosticsReport(records, appVersion, Build.MANUFACTURER + " " + Build.MODEL, Build.VERSION.SDK_INT)
            val file = File(dir, "smart-expense-chat-diagnostics.txt")
            file.writeText(report.toString(2), Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Smart Expense chat diagnostics")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newUri(context.contentResolver, "Chat diagnostics", uri)
            }
            context.startActivity(Intent.createChooser(send, "Share diagnostics with ChatGPT or save the report"))
        } catch (e: Exception) {
            toast("Couldn't prepare the report: " + (e.message ?: "storage error"))
        }
    }

    /** Hands a message to the home screen's reader and reports the result in the chat. */
    fun chatViaReader(text: String) {
        val snapshot = entries
        chatWatch = snapshot
        handleText(text)
        // Stop waiting if nothing changed (a question box or form that was cancelled).
        scope.launch {
            kotlinx.coroutines.delay(60_000)
            if (chatWatch === snapshot) chatWatch = null
        }
    }

    chatRead = { chatViaReader(it) }

    /** The last lookup Groq made (its JSON), so a follow-up ("income kya thi") changes only what it names. */
    var lastGroqQuery by remember { mutableStateOf("") }

    // The PDF maker is written further down; the AI's PDF tool reaches it through this.
    val aiPdf = remember { arrayOfNulls<(PdfDoc) -> Unit>(1) }
    /** The side menu's settings changed from the chat (set further down, where the menu and the file saver are). */
    val appSet = remember { arrayOfNulls<(String, String) -> String>(1) }
    // The recording of a voice message just heard: the chat shows it as a voice note in place of its words.
    val voiceNote = remember { arrayOfNulls<String>(1) }
    // True while a sentence of live voice is handed to the chat: its words are stored but not shown.
    val liveSay = remember { booleanArrayOf(false) }
    // How the AI's last look-up picked its entries, so a follow-up ("detail do") goes on from it.
    var aiPicked by remember { mutableStateOf("") }
    // The entries the AI's last answer saved, so a correction ("nahi 40 tha") can change them.
    var aiSaved by remember { mutableStateOf(emptyList<String>()) }
    // The other ways the phone heard the last voice message; the AI picks the one that makes sense.
    val aiHeard = remember { arrayOfNulls<List<String>>(1) }
    /** Every different hearing of a voice message in Roman letters, the likeliest first; [said] is the one sent. */
    fun keepHearings(guesses: List<String>, said: String) {
        aiHeard[0] = guesses.map { g -> runCatching { Translit.toRoman(g) }.getOrDefault(g).trim() }
            .filter { it.isNotBlank() && !it.equals(said, true) }.distinctBy { it.lowercase() }.take(4)
    }
    /** The books as the AI and the app's own assistant work them, through the same tools. */
    fun chatHost(names: List<String>) = AiAgent.Host(
        entries = { entries }, add = { save(it + entries) },
        update = { changed -> save(entries.map { e -> changed.firstOrNull { it.id == e.id } ?: e }) },
        // A spoken "haan" did the delete the popup asks about: the popup goes too.
        trash = { ids -> moveToTrash(ids); if (confirm?.second?.all { it in ids } == true) confirm = null }, names = { names }, currency = currency,
        setup = { sides }, saveSetup = { s -> sides = s; store.saveSides(s) }, pdf = { doc -> aiPdf[0]?.invoke(doc) },
        trashed = { trash }, restore = { ids -> val back = trash.filter { it.id in ids }; save(back + entries); saveTrash(trash.filter { it.id !in ids }) },
        settings = { k, v -> appSet[0]?.invoke(k, v) ?: org.json.JSONObject().put("error", "not ready").toString() },
        language = I18n.englishName,
        askTrash = { what, ids -> confirm = what to ids }
    )

    /**
     * The app's own assistant answers first; the AI only when it cannot. [retry]: the same message again after 👎 on
     * the app's answer, straight to the AI (not shown twice), so the AI's right reading is learnt for next time.
     * [said]: the person's own words when [raw] is their translation (see chatSay); [quiet]: their words are in the
     * chat already. [spelled]: this is the message read again with its misspelt words put right (see Spell).
     */
    fun chatInput(raw: String, retry: Boolean = false, said: String = "", quiet: Boolean = false, spelled: Boolean = false, noAi: Boolean = false) {
        if (chatMessages.isEmpty()) lastGroqQuery = ""
        val text = raw.trim()
        if (text.isEmpty() || chatLoading) return
        val previousUser = chatMessages.lastOrNull { it.isUser }
        val latestAssistant = chatMessages.lastOrNull { !it.isUser }
        // With an AI key the AI reads every message; the app's own quick answers stand aside.
        if (!retry && !Ai.handles(groqKey) && previousUser != null && latestAssistant != null &&
            Accounts.isRecentDuplicateMutationRequest(
                previousUser.text, previousUser.timestamp, latestAssistant.text, latestAssistant.timestamp,
                latestAssistant.entryIds.isNotEmpty(), text, System.currentTimeMillis()
            )
        ) {
            if (!quiet) postChat(said.ifBlank { text }, isUser = true)
            postChat("That's already done. Say 'add another' for one more.", isUser = false)
            return
        }
        val roman = Lexicon.apply(runCatching { Translit.toRoman(text) }.getOrDefault(text))
        // A long window, so a follow-up still knows the search or list from many turns back.
        val history = chatMessages.takeLast(60)
        // What is said in live voice is kept for the AI's memory of the talk, but not shown.
        val live = liveSay[0]
        if (!retry && !quiet) postChat(said.ifBlank { text }, isUser = true, attachment = voiceNote[0].orEmpty(), meta = if (live) "live" else "")
        voiceNote[0] = null
        liveSay[0] = false

        if (!retry && !Ai.handles(groqKey)) NativeMemory.handle(text, store.memory)?.let { memory ->
            store.memory = memory.facts
            lastSpeech = memory.reply
            postChat(memory.reply, isUser = false)
            return
        }

        if (!retry && !Ai.handles(groqKey)) {
            handleCurrentKhataMoveCommand(text)?.let { lastSpeech = it; postChat(it, isUser = false); return }
            handleCurrentKhataBulkCommand(text)?.let { lastSpeech = it; postChat(it, isUser = false); return }
        }

        chatLoading = true
        loadingLabel = "Typing…"
        scope.launch {
            // The message with its misspelt words put right, when the app did not understand it as written: it is read once more.
            var again: String? = null
            // Why the AI did not answer a message read again after ✗, for the APK's small line.
            var why = ""
            try {
                // The app's own answer is ready at once; a short beat lets "Typing…" show, so the chat feels like a reply.
                if (!retry) kotlinx.coroutines.delay(450)
                // Reading the message runs off the main thread, so the chat keeps scrolling smoothly with many entries.
                val scoped = scopeKhataEntries(entries)
                val names0 = contactNames()
                // Roman Urdu, Urdu and Hindi go to the app's own assistant first (free; ads pay little there): the AI takes
                // only what it is not sure of. Any other language goes to the AI first, whenever one can answer. The app
                // answers by itself only when no AI can (no key, no internet, the smart answers and reward videos used up).
                val aiNow = !noAi && Ai.handles(groqKey) && Ai.chain.any { (k, _) -> (Ai.restUntil[Ai.provider(k)?.name.orEmpty()] ?: 0L) <= System.currentTimeMillis() }
                val aiFirst = Ai.first(aiNow, onOwnKey(), Premium.active, store.smartLeft, Ads.rewardsLeft(context)) && !Normalizer.localTongue(text, roman) &&
                    // A greeting or "how are you", in any language, is the app's own short answer: no AI for it.
                    !(NativeChatEngine.isSmallTalk(roman) && roman.trim().split(Regex("""\s+""")).size <= 4)
                // A saved person and a number, nothing else: the chat asks what happened with a small card, in any language.
                // With an AI at hand the assistants read such a message themselves ("anwar ko 5000 awal eent di" is goods,
                // not money); this quick card is for when no AI can answer.
                if (!retry && !aiNow) Ask.of(AiAgent.counted(roman), AiAgent.who(names0, store.known()))?.let { (p, n) ->
                    val book = Sides.bookOf(p, entries, sides)
                    lastSpeech = "Choose"
                    postChat("", isUser = false, meta = "ask=$p|$n|" + Ask.kinds(book).joinToString(",") + (if (book == Sides.STAFF) "|staff" else ""))
                    return@launch
                }
                // Learnt from the AI before: a message of the same shape (only its numbers differ) is done by the app alone, for nothing,
                // in any language (it is the AI's own answer). People and numbers are open places in it, so a known sentence with
                // another name needs no AI either.
                if (!retry) {
                    val host = chatHost(names0)
                    val who = AiAgent.who(names0, store.known())
                    val counted = AiAgent.counted(roman)
                    val shape = AiAgent.shape(counted, who)
                    // (One sale or work with no rate said is left to the app's own assistant, which asks the rate on its card.)
                    store.known()[shape]?.let { AiAgent.replay(it, counted, who, I18n.englishName) }?.takeIf { !AiAgent.needsRate(it.calls) }?.let { r ->
                        val notes = AiAgent.Notes(said = AiAgent.numbers(counted), lastShown = history.lastOrNull { !it.isUser }?.text.orEmpty())
                        r.calls.forEach { (n, input) -> runCatching { AiAgent.use(n, input, host, System.currentTimeMillis(), notes) } }
                        // A save that saved nothing (the same entry a moment ago) is left to the rules below.
                        if (notes.added.isNotEmpty() || r.calls.any { it.first != "add_entries" } || r.calls.isEmpty()) {
                            aiPicked = notes.filter
                            aiSaved = notes.added.toList()
                            val say = if (notes.added.isNotEmpty() && r.calls.all { it.first == "add_entries" }) "" else r.reply.ifBlank { if (notes.card.isBlank()) "Done." else "" }
                            lastSpeech = say.ifBlank { if (notes.added.isNotEmpty()) "Saved" else notes.card }
                            postChat(notes.card.ifBlank { say }, isUser = false, entryIds = notes.added.toList(), listIds = notes.listIds,
                                meta = "engine=Learned; intent=agent; shape=$shape" + (if (notes.card.isBlank()) "; plain" else "") + "; usage=Learned · no tokens")
                            return@launch
                        }
                    }
                }
                // The app's own assistant (LocalAgent), offline and free, with the AI's tools: when no AI can answer, or the one asked
                // did not. Inside an open account the older rules stay, as they keep to that account. True when it answered.
                fun localAnswer(): Boolean {
                    if (retry || scoped.size != entries.size) return false
                    chatWatch = null
                    val mine = runCatching {
                        LocalAgent.run(text, chatHost(names0), roman = roman, previous = aiPicked, justSaved = aiSaved,
                            lastShown = history.lastOrNull { !it.isUser }?.text.orEmpty(),
                            recent = history.takeLast(6).joinToString("\n") { (if (it.isUser) "Person: " else "App: ") + it.text.take(200) })
                    }.getOrNull()
                    // A question the app only half knows ("namaz ka time kya hai" read as a search that found nothing, "chai kaise
                    // banate hain" as a greeting) goes to the AI when one can answer: it answers any question.
                    // The app's own words are English: its plain answers (talk, a total in words) come from the AI, which answers in
                    // the language the person typed (Roman Urdu, Urdu, French…); cards, saves and changes stay the app's.
                    val weak = mine != null && LocalAgent.weak(mine, text, roman)
                    val aiReady = !noAi && Ai.chain.any { (k, _) -> (Ai.restUntil[Ai.provider(k)?.name.orEmpty()] ?: 0L) <= System.currentTimeMillis() }
                    if (mine != null && !(weak && aiReady)) {
                        aiHeard[0] = null
                        if (mine.ask.isNotBlank()) {
                            val book = Sides.bookOf(mine.ask.substringBefore("|"), entries, sides)
                            lastSpeech = "Choose"
                            postChat("", isUser = false, meta = "ask=${mine.ask}|" + Ask.kinds(book).joinToString(",") + (if (book == Sides.STAFF) "|staff" else ""))
                            return true
                        }
                        aiPicked = mine.filter
                        aiSaved = mine.added
                        if (mine.added.isNotEmpty()) lastAdded = mine.added
                        lastSpeech = mine.text.ifBlank { if (mine.added.isNotEmpty()) "Saved" else mine.card }
                        postChat(mine.card.ifBlank { mine.text }, isUser = false, entryIds = mine.added, listIds = mine.listIds,
                            meta = "engine=LocalAgent; intent=agent" + (if (mine.card.isBlank()) "; plain" else "") + "; usage=App engine")
                        return true
                    }
                    return false
                }
                if (!aiFirst && localAnswer()) return@launch
                if (aiFirst && !retry && scoped.size == entries.size) chatWatch = null
                // Test feature: with an AI key saved, the AI does the whole job itself through tools (see AiAgent).
                var aiDown = false
                var aiWhy = ""
                // The app's own key: after 10 smart answers a short reward video is offered for 10 more (the message waits for it);
                // after 5 videos in a day the app answers by itself until the next day.
                val outOfSmart = Ai.handles(groqKey) && !noAi && onOwnKey() && !Premium.active && store.smartLeft <= 0
                if (outOfSmart && Ads.rewardsLeft(context)) {
                    rewardFor[0] = text
                    Ads.loadReward(context)
                    lastSpeech = "Watch a short video to keep getting smart answers."
                    postChat("", isUser = false, meta = "reward")
                    return@launch
                }
                if (Ai.handles(groqKey) && !noAi && !outOfSmart) {
                    loadingLabel = "✦ Thinking…"
                    val started = System.currentTimeMillis()
                    val spoken = aiHeard[0] != null
                    val heardAlso = aiHeard[0].orEmpty()
                    aiHeard[0] = null
                    val recent = history.takeLast(6).joinToString("\n") { (if (it.isUser) "Person: " else "App: ") + it.text.take(200) } +
                        (if (retry) "\nPerson: (marked that answer wrong; read the message again)" else "")
                    val host = chatHost(names0)
                    // Every key turned on gets the message at once, each working on its own copy of the books; the first
                    // answer wins, the others stop, and only the winner's tools are then done on the real books.
                    val books = entries; val bookSides = sides; val bookTrash = trash
                    fun copy(): AiAgent.Host {
                        var mine = books; var setup = bookSides; var bin = bookTrash
                        return AiAgent.Host(entries = { mine }, add = { mine = it + mine }, update = { ch -> mine = mine.map { e -> ch.firstOrNull { it.id == e.id } ?: e } },
                            trash = { ids -> bin = mine.filter { it.id in ids } + bin; mine = mine.filter { it.id !in ids } }, names = { names0 }, currency = currency,
                            setup = { setup }, saveSetup = { setup = it }, trashed = { bin },
                            restore = { ids -> mine = bin.filter { it.id in ids } + mine; bin = bin.filter { it.id !in ids } },
                            // A setting is only changed by the winner on the real app; the copy says it is done, so the answer does not say "can't".
                            settings = { k, _ -> org.json.JSONObject().put("done", if (k == "clear_chat") "Chat cleared." else "Done.").toString() },
                            // The app's language too: the AI answers voice in it, and a learnt reply is tagged with it (see AiAgent.replay).
                            language = I18n.englishName)
                    }
                    class Won(val answer: AiAgent.Answer, val calls: List<Pair<String, org.json.JSONObject>>, val key: String, val model: String)
                    val stop = java.util.concurrent.atomic.AtomicBoolean(false)
                    val racers = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
                    val known = store.known(); val picked = aiPicked; val saved = aiSaved
                    val lastShown = history.lastOrNull { !it.isUser }?.text.orEmpty()
                    val jobs = Ai.chain.filter { (k, _) -> (Ai.restUntil[Ai.provider(k)?.name.orEmpty()] ?: 0L) <= System.currentTimeMillis() }.map { (k, m) ->
                        racers.async {
                            val name = Ai.provider(k)?.name.orEmpty()
                            val calls = mutableListOf<Pair<String, org.json.JSONObject>>()
                            val a = Ai.using(k, m) {
                                AiAgent.run(text, recent, copy(), roman = roman, previous = picked, justSaved = saved, heardAlso = heardAlso, spoken = spoken,
                                    known = known, lastShown = lastShown, onTool = { n, input, _ -> calls += n to input }, stop = { stop.get() }).also { a ->
                                    // Out of credit or at its limit: left to rest before it is tried again.
                                    if (a == null && !stop.get()) { Ai.failed[name] = Ai.lastError; Ai.restUntil[name] = System.currentTimeMillis() + Ai.restFor(Ai.lastError); aiWhy = name + " " + Ai.lastError.take(90) }
                                }
                            }
                            a?.let { Won(it, calls, k, m) }
                        }
                    }
                    var won: Won? = null
                    val waiting = jobs.toMutableList()
                    while (won == null && waiting.isNotEmpty()) {
                        val (done, result) = kotlinx.coroutines.selects.select { waiting.forEach { j -> j.onAwait { j to it } } }
                        waiting.remove(done)
                        won = result
                    }
                    stop.set(true)
                    waiting.forEach { it.cancel() }
                    // The winner's tools, in order, on the real books: what it saved, changed or showed.
                    val notes = AiAgent.Notes(said = (AiAgent.numbers(roman) + AiAgent.numbers(AiAgent.counted(roman))).distinct(), lastShown = lastShown)
                    won?.calls?.forEach { (n, input) -> runCatching { AiAgent.use(n, input, host, System.currentTimeMillis(), notes) } }
                    val answer = won?.answer?.let { w ->
                        AiAgent.Answer(w.text, notes.added.toList(), notes.card.ifBlank { w.card }, notes.listIds, w.filter, w.lesson, w.shape, w.words, notes.ask.ifBlank { w.ask })
                    }
                    won?.let { Ai.failed.remove(Ai.provider(it.key)?.name.orEmpty()); Ai.answered = Ai.provider(it.key)?.name.orEmpty() }
                    val usage = won?.let { w ->
                        val ms = System.currentTimeMillis() - started
                        Ai.takeUsage(ms, w.key, w.model) ?: listOf(Ai.provider(w.key)?.name ?: "AI", Ai.modelOf(w.key, w.model).removePrefix("claude-"), String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)).joinToString(" · ")
                    }.orEmpty()
                    // Every AI resting after an error: nobody was asked, and the APK's small line says why.
                    if (jobs.isEmpty()) aiWhy = Ai.failed.entries.firstOrNull()?.let { (n, e) -> "$n resting after $e" } ?: "resting"
                    if (answer != null && onOwnKey() && !Premium.active) store.smartLeft = (store.smartLeft - 1).also { if (it <= 2) Ads.loadReward(context) }
                    // No key answered (no credit, a limit reached, no internet): the app's own engine answers below.
                    if (answer == null) aiDown = true else {
                    // The AI could not tell what happened with a person and a number: the option card asks.
                    answer?.ask?.takeIf { it.isNotBlank() }?.let { ask ->
                        val book = Sides.bookOf(ask.substringBefore("|"), entries, sides)
                        lastSpeech = "Choose"
                        postChat("", isUser = false, meta = "ask=$ask|" + Ask.kinds(book).joinToString(",") + (if (book == Sides.STAFF) "|staff" else ""))
                        return@launch
                    }
                    lastSpeech = answer?.text?.ifBlank { "Saved" } ?: ("The AI did not answer (" + aiWhy.ifBlank { "no reply" } + "). Try again.")
                    // A list or breakdown the AI asked for is the app's own card; its other replies are plain text, never read as a report.
                    // Only the very next message goes on from a look-up or a save; older ones would mislead.
                    aiPicked = answer?.filter.orEmpty()
                    aiSaved = answer?.added.orEmpty()
                    val card = answer?.card.orEmpty()
                    // The app remembers how the AI read this shape of sentence; nobody has to mark it right or wrong.
                    // A new spelling of a name is learnt as one word; the sentence around it as its shape.
                    val lesson = answer?.lesson.orEmpty()
                    val words = answer?.words.orEmpty()
                    if (words.isNotEmpty() || lesson.isNotBlank()) { store.aiLearned = store.aiLearned + words + (if (lesson.isBlank()) emptyMap() else mapOf(answer!!.shape to lesson)); sendLearned() }
                    // What the app's own engine made of it goes in the log, so its rules can be taught where it differs from the AI.
                    val own = runCatching { offMain { NativeChatEngine.interpret(roman, scoped, names0, wordFixes, history, currency = currency) } }.getOrNull()
                    postChat(card.ifBlank { answer?.text ?: lastSpeech }, isUser = false, entryIds = answer?.added.orEmpty(), listIds = answer?.listIds.orEmpty(),
                        meta = "engine=AI; intent=agent" + (if (card.isBlank()) "; plain" else "") + (if (lesson.isBlank()) "" else "; shape=" + answer!!.shape) + (if (words.isEmpty()) "" else "; words=" + words.keys.joinToString(",")) +
                            "; own=" + (own?.let { it.kind + (if (it.what.isBlank()) "" else "/" + it.what) + (if (it.unsure) "/unsure" else "") } ?: "error") +
                            (if (usage.isBlank()) "" else "; usage=" + usage + (if (lesson.isBlank()) "" else " · learnt")))
                    return@launch
                    }
                }
                // The AI was asked first but none answered (no internet, no credit): the app's own assistant answers.
                if (aiFirst && localAnswer()) return@launch
                // Asked again after ✗ and no AI answered: the app reads it once more with its spelling put right, else asks
                // for other words (its first answer is not given a second time).
                if (retry) {
                    why = aiWhy
                    val fixed = offMain { Spell.fix(text, names0 + entries.map { it.item }) }
                    if (!fixed.equals(text, true)) again = fixed
                    else {
                        lastSpeech = "I could not read it another way. Please say it in other words, like 'petrol 60' or 'hamid ko 500 diye'." +
                            (if (aiWhy.isBlank() || BuildConfig.PLAY) "" else " (AI: $aiWhy)")
                        postChat(lastSpeech, isUser = false, meta = "plain")
                    }
                    return@launch
                }
                // With Groq on, Groq reads every message first: money and app requests become a clear command that the
                // local engine runs against the saved records (totals, reports, cashbook); anything else Groq answers.
                var groqTrace = ""
                var read = roman
                // What Groq understood the question to be, run straight on the saved records (no second reading).
                var groqAsk: NativeChatEngine.Fixed? = null
                // What Groq understood before is read by the app itself (no tokens); a 👎 makes it forget.
                val learnKey = Groq.learnKey(roman)
                // Answers and commands learnt from Groq (switched off now) are not used: an old one could delete ("Entry deleted").
                val known = if (groqKey.isNotBlank() && Groq.ENABLED) store.learned[learnKey] else null
                var learnAs: String? = null
                if (known != null && known.startsWith("R|")) {
                    lastSpeech = known.removePrefix("R|")
                    postChat(lastSpeech, isUser = false, meta = "engine=Learned; intent=chat; usage=Learned · no tokens")
                    return@launch
                }
                val knownCommand = known?.removePrefix("C|")?.let { Groq.learnFill(it, roman) }
                if (knownCommand != null) {
                    groqTrace = "; learned=" + knownCommand.take(120)
                    read = runCatching { Translit.toRoman(knownCommand) }.getOrDefault(knownCommand)
                } else if (groqKey.isNotBlank() && !aiDown && !NativeChatEngine.isSmallTalk(roman)) {
                    // Names that look like words in the message first, then the khata's people, so a misheard
                    // voice name ("dalib") can be matched to the saved one by sound.
                    val all = contactNames()
                    val names = (Understand.similarNames(roman.split(Regex("""\s+""")), all) + all).distinctBy { it.lowercase() }.take(80)
                    Groq.takeUsage() // count only this message's Groq time and tokens
                    // The last few turns, so a follow-up ("detail dikhao", "sirf food") is read in context.
                    val recent = history.takeLast(6).joinToString("\n") { (if (it.isUser) "Person: " else "App: ") + it.text.take(160) }
                    // Groq answers within about 14 seconds (see Groq.send); else the app answers by itself, so the chat never hangs.
                    val routed = Groq.route(groqKey, text, recent, names, lastQuery = lastGroqQuery)
                    when {
                        routed == null -> groqTrace = "; groq=unavailable"
                        // Groq's own reply is used only for talk the app itself does not understand, and never when it
                        // names a number the person did not say: a question about money is always answered from the records.
                        routed.command.isBlank() && Groq.replyIsSafe(routed.reply, text) && offMain {
                            NativeChatEngine.interpret(roman, scoped, names0, wordFixes, history, currency = currency)
                        }.unsure -> {
                            val usage = Groq.takeUsage()
                            if (routed.standalone && text.none(Char::isDigit)) store.learned = store.learned + (learnKey to "R|" + routed.reply)
                            lastSpeech = routed.reply
                            postChat(routed.reply, isUser = false,
                                meta = "engine=Groq; intent=chat" + (if (usage.isBlank()) "" else "; usage=" + usage))
                            return@launch
                        }
                        // New entries Groq filled in itself (amounts checked against the message) are saved as they are.
                        routed.entries.isNotEmpty() -> {
                            chatWatch = entries
                            addOffline(Parser.Result(routed.entries, emptyList()))
                            return@launch
                        }
                        else -> {
                            routed.query?.let { groqAsk = NativeChatEngine.Fixed(read, "ask", "", routed.what, it); lastGroqQuery = routed.queryJson }
                            if (routed.standalone && routed.command.isNotBlank()) learnAs = Groq.learnTemplate(routed.command, roman)
                            groqTrace = "; groq=" + routed.command.ifBlank { "reply not used" }.take(120)
                            if (routed.command.isNotBlank()) read = runCatching { Translit.toRoman(routed.command) }.getOrDefault(routed.command)
                        }
                    }
                }
                val local = offMain { NativeChatEngine.interpret(read, scoped, names0, wordFixes, history, currency = currency) }
                // Learned only when the app's own reading of Groq's command works, so next time it gives the same answer.
                if (learnAs != null && !local.unsure) store.learned = store.learned + (learnKey to "C|" + learnAs)
                // Groq's lookup, with the app's own reading of the period when Groq left the dates out ("is mahine ka").
                val intent = groqAsk?.let { g ->
                    val f = g.filter
                    if (f.from != null || f.to != null || local.filter.from == null) g
                    else NativeChatEngine.Fixed(g.text, g.kind, g.reply, g.what, Query.Filter(
                        local.filter.from, local.filter.to, f.types, f.persons, f.cats, f.items, f.min, f.max, f.last,
                        f.noPeople, f.notItems, f.ids, f.createdFrom, f.createdTo, f.notCats
                    ))
                } ?: local
                if (intent.kind in setOf("delete", "clear_all", "change", "to_khata", "paid_by", "reread", "undo")) {
                    val actionSnapshot = entries
                    chatWatch = actionSnapshot
                    scope.launch {
                        kotlinx.coroutines.delay(60_000)
                        if (chatWatch === actionSnapshot) chatWatch = null
                    }
                }
                var executionStatus = "returned"
                listedRows[0] = emptyList()
                var reply = runCatching { runFixed(intent, text, inChat = true) }
                    .onFailure { executionStatus = "exception:" + it.javaClass.simpleName }
                    .getOrElse {
                        "Nothing changed. Say the date, amount or name."
                    }
                // What the app's engine did not understand, Groq answers itself (never with the person's amounts).
                if (intent.unsure && groqKey.isNotBlank()) {
                    val recent = history.takeLast(6).joinToString("\n") { (if (it.isUser) "Person: " else "App: ") + it.text.take(200) }
                    Groq.answer(groqKey, read, recent)?.let { reply = it; executionStatus = "groq_answer" }
                }
                val usage = Groq.takeUsage().ifBlank { if (knownCommand != null) "Learned · no tokens" else "App engine" }
                if (reply == null && executionStatus == "returned") executionStatus = "awaiting_confirmation"
                val matchCount = if (intent.kind in setOf("ask", "open", "delete", "change", "to_khata", "paid_by", "reread")) {
                    offMain { runCatching { Query.select(scoped, intent.filter).size }.getOrNull() }
                } else null
                val trace = "engine=NativeChatEngine; intent=" + intent.kind +
                    (if (intent.what.isBlank()) "" else "; query=" + intent.what) +
                    (matchCount?.let { "; matched=" + it } ?: "") + "; execution=" + executionStatus + groqTrace +
                    (if (usage.isBlank()) "" else "; usage=" + usage)
                // A sentence answer in another language than the question is rewritten in the person's own way
                // (English stays English, Roman Urdu Roman Urdu, a mix a mix); cards keep their numbers as they are.
                val askStyle = Groq.styleOf(text)
                if (groqKey.isNotBlank() && !reply.isNullOrBlank() && Report.parse(reply!!, currency) == null && Groq.styleOf(reply!!) != askStyle)
                    Groq.localize(groqKey, reply!!, text)?.let { reply = it }
                // Live voice hears every sentence around the phone: one the app could not read is passed over quietly.
                val lost = reply?.startsWith("Sorry, I didn't get that") == true
                // The AI failed (no credit, no internet): the app's own answer stays; the APK notes why on the small line under it.
                if (lost && spelled) sayNote[0] = ""
                if (aiWhy.isNotBlank() && !BuildConfig.PLAY && sayNote[0].isBlank())
                    sayNote[0] = "AI: " + (if ("credit" in aiWhy.lowercase()) aiWhy.substringBefore(' ') + " has no credit" else aiWhy.take(60)).replace(';', ',')
                if (lost && !spelled && !retry) {
                    val fixed = offMain { Spell.fix(text, names0 + entries.map { it.item }) }
                    if (!fixed.equals(text, true)) again = fixed
                }
                if (again == null && !reply.isNullOrBlank() && !(live && lost)) {
                    lastSpeech = reply
                    postChat(reply, isUser = false, meta = trace, listIds = listedRows[0])
                }
            } catch (e: Exception) {
                // With an AI key the reason is shown, so a failure can be understood and fixed.
                val safe = if (Ai.handles(groqKey) && !BuildConfig.PLAY) "The AI could not finish (" + e.javaClass.simpleName + (e.message?.let { ": " + it.take(80) } ?: "") + "). Try again."
                    else "Sorry, I didn't get that. Try 'tea 5' or 'food this month'."
                lastSpeech = safe
                postChat(safe, isUser = false, meta = "engine=NativeChatEngine; stage=interpret; failure=" + e.javaClass.simpleName)
            } finally {
                chatLoading = false
                again?.let { sayNote[0] = "Read as: $it" + (if (why.isBlank() || BuildConfig.PLAY) "" else " · AI: " + why.take(60).replace(';', ',')); chatInput(it, quiet = true, spelled = true) }
            }
        }
    }

    /**
     * What the person typed or said. In a language the app does not read itself (see Lingo) it is turned into English on
     * the phone first; the chat shows their own words, and the answer's small line what they were read as. With an AI
     * key the AI reads every language itself. [live]: a sentence of live voice.
     */
    fun chatSay(raw: String, live: Boolean = false) {
        val code = Lingo.code(lang)
        val text = raw.trim()
        if (code.isBlank() || text.isEmpty() || chatLoading || Ai.handles(groqKey)) { liveSay[0] = live; chatInput(raw); liveSay[0] = false; return }
        chatLoading = true
        loadingLabel = "Typing…"
        scope.launch {
            val english = Lingo.toEnglish(code, text)?.trim().orEmpty()
            chatLoading = false
            liveSay[0] = live
            if (english.isBlank()) chatInput(text)
            else { sayNote[0] = (Lingo.name(code) + " → " + english).replace(';', ','); chatInput(english, said = text) }
            liveSay[0] = false
        }
    }

    /** Picks the language to listen in; another language than the app's own gets its pack at once ([fetch]). */
    fun setLanguage(l: String, fetch: Boolean = true) {
        lang = l; store.language = l
        val code = Lingo.code(l)
        if (code.isBlank()) return
        if (fetch) scope.launch { Lingo.fetch(code) }
    }
    // The mic listens in the app's language (Auto: the app's own guess from the chat).
    // Once the person picks the mic's language from its card, it stays theirs.
    LaunchedEffect(appLang) { if (!store.micPicked) I18n.micLanguage(appLang).let { if (it != lang) setLanguage(it) } }
    // The mic's language card: the first tap on the chat mic, or a long press on it.
    var micCard by remember { mutableStateOf(false) }

    /** Home is a second entry point to the same assistant and persisted conversation as the Chat screen. */
    fun homeInput(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || chatLoading) return
        homeChatFlash = true
        chatInput(text)
        // Clear the home-chat presentation flag when no asynchronous work was started.
        if (!chatLoading && chatMessages.lastOrNull()?.isUser == false) homeChatFlash = false
    }

    /** Reads text-based PDF statements locally and shows candidate entries for review. */
    fun readAttachment(uri: android.net.Uri) {
        if (chatLoading) return
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        if (!(mime.startsWith("image/") || mime == "application/pdf")) {
            postChat("Please attach a photo or a PDF.", isUser = false)
            return
        }
        val name = runCatching {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: if (mime == "application/pdf") "Statement.pdf" else "Photo"
        chatLoading = true
        scope.launch {
            try {
                val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { it.readBytes() }
                } ?: throw IllegalStateException("Could not open this file.")
                // Show the photo (or the PDF's first page) in the chat, like a messaging app.
                val preview = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { Attachments.savePreview(context, bytes, mime) }.getOrNull().orEmpty()
                }
                postChat(name, isUser = true, attachment = preview)
                if (bytes.size > 15 * 1024 * 1024) throw IllegalStateException("This file is too big (over 15 MB). Send a smaller PDF or a photo of one page.")
                loadingLabel = "Reading on this phone…"
                val textLayer = if (mime == "application/pdf") kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    PdfText.extract(context, bytes)
                } else null
                var recognizedText = textLayer
                if (recognizedText.isNullOrBlank()) {
                    recognizedText = Attachments.extractText(context, bytes, mime)
                }
                var statement = recognizedText?.takeIf { it.isNotBlank() }?.let {
                    runCatching { StatementParser.parse(it) }.getOrNull()
                }
                if (statement?.ok != true && mime == "application/pdf" && textLayer != null) {
                    // A selectable text layer can still be badly ordered; retry the rendered pages with bundled OCR.
                    recognizedText = Attachments.extractText(context, bytes, mime)
                    statement = recognizedText.takeIf { it.isNotBlank() }?.let {
                        runCatching { StatementParser.parse(it) }.getOrNull()
                    }
                }
                val found = when {
                    statement?.ok == true -> {
                        postChat(statement.check, isUser = false)
                        PdfText.toEntries(statement).sortedByDescending { it.date }
                    }
                    !recognizedText.isNullOrBlank() -> ReceiptParser.parse(recognizedText).sortedByDescending { it.date }
                    else -> emptyList()
                }
                if (found.isEmpty()) {
                    postChat(
                        "I couldn't safely extract a dated statement or a printed receipt total. Nothing was imported. " +
                            "The bundled offline OCR reads Latin text and digits; Arabic-only text may need manual review.",
                        isUser = false
                    )
                } else {
                    imports = found
                    importMatch = BankTransactionDeduplicator.matchSaved(found, entries)
                    importDupes = importMatch.keys
                    val dupes = importDupes.size
                    postChat(
                        "Found ${found.size} " + (if (found.size == 1) "transaction" else "transactions") +
                            (if (dupes > 0) ". $dupes look already saved, so I left them unticked." else ".") +
                            " Check them below and tap Add.",
                        isUser = false
                    )
                }
            } catch (e: Exception) {
                postChat(e.message ?: "Could not read this file.", isUser = false)
            } finally {
                chatLoading = false
                loadingLabel = "Thinking…"
            }
        }
    }

    // ---------- Google Drive: sign in once, then every change is saved to the person's own Drive ----------
    var driveEmail by remember { mutableStateOf(store.driveEmail) }
    // Why the last sign-in failed; shown in red right in the sign-in row, where the person is looking.
    var driveError by remember { mutableStateOf("") }
    fun driveToast(msg: String) = android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
    fun driveLink(token: String) = scope.launch {
        runCatching { Drive.link(context, store, token) }
            .onSuccess { had ->
                driveEmail = store.driveEmail
                Drive.watch(context, store)
                driveToast("✓ Signed in · ${store.load().size} entries, all synced")
                if (had) (context as? android.app.Activity)?.recreate()
            }
            .onFailure { e ->
                driveError = if (e.message.orEmpty().contains("quota", true)) "This Gmail's storage is full"
                    else "Could not reach Google Drive (${e.message ?: "no internet"}). Try again."
            }
    }
    val driveAsk = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val token = runCatching {
            com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data).accessToken
        }.getOrNull()
        if (token != null) driveLink(token)
    }
    fun driveSignIn() {
        driveError = ""
        com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context).authorize(Drive.request())
            .addOnSuccessListener { r ->
                val ask = r.pendingIntent
                if (r.hasResolution() && ask != null) driveAsk.launch(androidx.activity.result.IntentSenderRequest.Builder(ask.intentSender).build())
                else r.accessToken?.let { driveLink(it) }
            }
            .addOnFailureListener { toast("Google sign-in is not available on this phone yet.") }
    }
    // When the app opens: take what another phone saved, then keep saving changes.
    LaunchedEffect(Unit) {
        if (store.driveEmail.isNotBlank()) {
            Drive.watch(context, store)
            if (Drive.pull(context, store)) (context as? android.app.Activity)?.recreate()
        }
    }

    // ---------- Backup: export and import all data ----------
    var importText by remember { mutableStateOf<String?>(null) }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(store.exportJson().toByteArray()) } != null
                }.getOrDefault(false)
            }
            toast(if (ok) "✓ Data exported (${entries.size} entries)" else "Could not save the file")
        }
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            }
            if (text == null || store.backupEntries(text) < 0) toast("This is not a Smart Expense backup file")
            else importText = text
        }
    }
    importText?.let { text ->
        AppAlert(
            onDismissRequest = { importText = null },
            title = { Text("Import data?") },
            text = {
                Text(
                    "This backup has ${store.backupEntries(text)} entries. It will replace everything in the app now " +
                        "(${entries.size} entries). Export first if you want to keep the current data."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    importText = null
                    runCatching { store.importJson(text) }
                        .onSuccess {
                            toast("✓ Data imported")
                            (context as? android.app.Activity)?.recreate()
                        }
                        .onFailure { toast("Could not import this file") }
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { importText = null }) { Text("Cancel") } }
        )
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readAttachment(uri)
    }

    // ---------- Voice conversation: talk to the assistant hands-free ----------
    var voiceStatus by remember { mutableStateOf("") }
    var voicePartial by remember { mutableStateOf("") }
    // What the assistant last said in the call, and how loud the mic is (0..1), for the wave above the bar.
    var voiceReply by remember { mutableStateOf("") }
    var voiceLevel by remember { mutableFloatStateOf(0f) }
    var voiceAwaiting by remember { mutableStateOf(false) }
    var voiceMisses by remember { mutableIntStateOf(0) }
    // Set when the phone has no recognizer for the chosen language; voice chat then uses the phone's default.
    var voiceDefaultLanguage by remember { mutableStateOf(false) }
    /**
     * True when the mic records and sends to Whisper. A voice key saved in the AI key box always does; the old Groq
     * setup also needs its own voice switch (which may have been turned off long ago) to be on.
     */
    fun whisperOn() = Ai.voiceKeyFor(groqKey).isNotBlank() && groqVoice
    /** The language to listen in: the one picked, else guessed from how the person writes (see Normalizer.voiceLanguage). */
    fun voiceLang() = Normalizer.voiceLanguage(lang, chatMessages.filter { it.isUser }.map { it.text })
    val ttsReady = remember { mutableStateOf(false) }
    val tts = remember {
        android.speech.tts.TextToSpeech(context) { status -> ttsReady.value = status == android.speech.tts.TextToSpeech.SUCCESS }
    }
    val recognizer = remember {
        if (android.speech.SpeechRecognizer.isRecognitionAvailable(context)) android.speech.SpeechRecognizer.createSpeechRecognizer(context) else null
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { recognizer?.destroy() }
            runCatching { tts.shutdown() }
        }
    }

    // Groq Whisper, for the mic and the voice call: sends by itself when the person stops talking (or tap ■).
    // Audio goes to Groq only.
    var recorder by remember { mutableStateOf<android.media.MediaRecorder?>(null) }
    var recordFile by remember { mutableStateOf<File?>(null) }
    // What to do with the words heard, and what to do when nothing usable was heard.
    var recordHeard by remember { mutableStateOf<(String) -> Unit>({}) }
    var recordMissed by remember { mutableStateOf<() -> Unit>({}) }
    val recordPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) toast("Microphone permission is needed to record.")
    }

    /** Stops recording and sends the audio to Whisper; [send] false throws it away. */
    fun finishRecording(send: Boolean = true) {
        val r = recorder ?: return
        recorder = null
        runCatching { r.stop() }
        runCatching { r.release() }
        val file = recordFile ?: return
        if (!send) { runCatching { file.delete() }; return }
        val heard = recordHeard
        val missed = recordMissed
        if (file.length() < 2_000) { missed(); return }
        chatLoading = true
        loadingLabel = "Listening…"
        if (voiceOn) voiceStatus = "Thinking…"
        scope.launch {
            // With the AI reading the message, Whisper is not shown the saved names (it then turns a new name into a
            // saved one that only sounds a little alike) and gives the words as it heard them; the AI matches the names.
            val ai = Ai.handles(groqKey)
            val said = Groq.transcribe(Ai.voiceKeyFor(groqKey), file,
                if (ai) emptyList() else contactNames() + entries.filter { it.type == Type.AAMDANI }.map { source(it) }, roman = !ai)
            if (ai && said.isSuccess) aiHeard[0] = emptyList()
            // In the chat (not the call) the recording is kept, named with its length, and shown as a voice note.
            voiceNote[0] = if (voiceOn || said.isFailure) null else runCatching {
                // The length is only for show: when it can't be read the note is still kept.
                val ms = runCatching {
                    android.media.MediaMetadataRetriever().run {
                        setDataSource(file.absolutePath)
                        (extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L).also { release() }
                    }
                }.getOrDefault(0L)
                File(context.filesDir, "voice").apply { mkdirs() }.let { dir -> File(dir, "voice-" + System.currentTimeMillis() + "-" + ms + ".m4a") }
                    .also { file.copyTo(it, overwrite = true) }.absolutePath
            }.getOrNull()
            runCatching { file.delete() }
            chatLoading = false
            loadingLabel = "Thinking…"
            said.fold(
                onSuccess = { text -> if (Groq.isNoise(text)) { voiceNote[0]?.let { runCatching { File(it).delete() } }; voiceNote[0] = null; missed() } else heard(text.trim()) },
                onFailure = { toast((it.message ?: "Groq voice failed") + ". You can turn off Groq voice in Settings."); missed() }
            )
        }
    }

    /**
     * Ends the recording once the person stops talking. If they never start, nothing goes to Whisper
     * (it makes up words for silence and background noise).
     */
    fun stopAtPause(r: android.media.MediaRecorder) = scope.launch {
        val start = System.currentTimeMillis()
        var spoke = false
        var lastSound = start
        // Background noise level, learnt while recording, so a noisy room still counts as a pause. Speech only has to
        // be a little above it, so a soft voice is heard too; steady noise slowly becomes the new level.
        // The floor is capped low, so a soft voice or a headset mic never raises it above speech.
        var floor = 150f
        var peak = 0
        while (recorder === r) {
            kotlinx.coroutines.delay(150)
            val now = System.currentTimeMillis()
            val amp = runCatching { r.maxAmplitude }.getOrDefault(0)
            peak = maxOf(peak, amp)
            voiceLevel = (amp / 3_000f).coerceAtMost(1f)
            val loud = maxOf(220f, floor * 1.5f)
            if (amp > loud) { spoke = true; lastSound = now }
            else floor = (floor * 0.9f + amp * 0.1f).coerceAtMost(700f)
            // A call answers sooner after a pause than the mic, so it feels live; a soft voice dips, so the mic waits a little longer.
            if (spoke && now - lastSound > (if (voiceOn) 900 else 1500)) { finishRecording(); break }
            // No clear start heard: anything above a whisper still goes to Whisper (its noise filter drops silence).
            if (!spoke && now - start > 8000) {
                if (peak > 150) finishRecording() else { finishRecording(send = false); recordMissed() }
                break
            }
        }
    }

    fun startRecording(heard: (String) -> Unit, missed: () -> Unit) {
        if (recorder != null) { finishRecording(); return }
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) { recordPermission.launch(android.Manifest.permission.RECORD_AUDIO); return }
        val file = File(context.cacheDir, "voice.m4a")
        val r = (if (Build.VERSION.SDK_INT >= 31) android.media.MediaRecorder(context) else @Suppress("DEPRECATION") android.media.MediaRecorder())
        runCatching {
            // The mic as tuned for speech recognition: it keeps a soft voice (the voice-call mic took one for noise and cut it).
            r.setAudioSource(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION)
            r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            // One channel at a low bit rate: speech stays clear for the recogniser and the file is half the size to send.
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(32_000)
            r.setMaxDuration(30_000)
            r.setOutputFile(file.absolutePath)
            r.setOnInfoListener { _, what, _ -> if (what == android.media.MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) finishRecording() }
            r.prepare()
            r.start()
        }.onSuccess {
            recordFile = file
            recordHeard = heard
            recordMissed = missed
            recorder = r
            stopAtPause(r)
        }.onFailure {
            runCatching { r.release() }
            toast("Couldn't start recording.")
            missed()
        }
    }

    // The ElevenLabs answer playing in the call.
    var player by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    // Lines the call still has to say; it listens again only when none are left and no answer is awaited.
    val talking = remember { java.util.concurrent.atomic.AtomicInteger() }
    // The line before, so lines are said in the order they were asked for.
    val lastLine = remember { arrayOf<kotlinx.coroutines.Job?>(null) }
    fun stopReply() {
        player?.let { runCatching { it.stop() }; runCatching { it.release() } }
        player = null
    }

    // The live call with the owner's ElevenLabs agent, and where the app's answer to its command goes.
    val agentCall = remember { arrayOf<ElevenAgent?>(null) }
    val toolAnswer = remember { arrayOf<((String) -> Unit)?>(null) }
    var toolAsked by remember { mutableIntStateOf(0) }

    /** Phone-call audio mode during the agent call, so the phone's echo cancelling works, on the loudspeaker. */
    fun callAudio(on: Boolean) {
        val audio = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        runCatching {
            audio.mode = if (on) android.media.AudioManager.MODE_IN_COMMUNICATION else android.media.AudioManager.MODE_NORMAL
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = on
        }
    }

    // Google's listener beeps each time it starts and stops, which in a live talk is every few seconds. Its sound is
    // muted for a moment around each beep: only streams the person had on, and always turned back on after.
    val hushed = remember { mutableSetOf<Int>() }
    val unhush = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    /** Turns the sound back on at once (before the app speaks an answer). */
    fun unhushNow() {
        val am = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        hushed.toList().forEach { runCatching { am.adjustStreamVolume(it, android.media.AudioManager.ADJUST_UNMUTE, 0) } }
        hushed.clear()
    }
    fun hushBeep() {
        val am = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        listOf(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.STREAM_NOTIFICATION, android.media.AudioManager.STREAM_SYSTEM)
            .filter { it !in hushed && !am.isStreamMute(it) }
            .forEach { runCatching { am.adjustStreamVolume(it, android.media.AudioManager.ADJUST_MUTE, 0); hushed += it } }
        unhush[0]?.cancel()
        unhush[0] = scope.launch { kotlinx.coroutines.delay(900); unhushNow() }
    }

    fun stopVoice(message: String? = null) {
        unhush[0]?.cancel(); unhushNow()
        voiceOn = false
        voiceAwaiting = false
        voiceStatus = ""
        voicePartial = ""
        voiceReply = ""
        talking.set(0)
        if (agentCall[0] != null) callAudio(false)
        agentCall[0]?.stop(); agentCall[0] = null
        toolAnswer[0] = null
        finishRecording(send = false)
        runCatching { recognizer?.cancel() }
        runCatching { tts.stop() }
        stopReply()
        if (message != null) toast(message)
    }

    // Set below, once the call can talk back (it needs the speaking helpers that come after listening).
    var heardInCall: (String) -> Unit = {}

    /** The call listens with Groq Whisper when Groq voice is on (it hears Urdu far better), else with the phone. */
    fun listenNow() {
        if (!voiceOn) return
        voicePartial = ""
        voiceStatus = "Listening…"
        if (whisperOn()) {
            startRecording(
                heard = { said -> if (voiceOn) heardInCall(said) },
                missed = {
                    voiceMisses++
                    if (voiceMisses >= 3) stopVoice("Call ended: nothing heard for a while.") else listenNow()
                }
            )
            return
        }
        val r = recognizer ?: return
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // No "prefer offline": when the offline model for this language is missing that made every attempt fail
            // silently and voice chat sat on "Listening…". Android now uses whichever recognizer it has.
            if (!voiceDefaultLanguage && voiceLang().isNotBlank()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, voiceLang())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            // Give the person time to finish a long story before it stops listening.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            biasTo(contactNames())
        }
        hushBeep()
        runCatching { r.cancel(); r.startListening(i) }
    }

    /** One line of the call is finished; listen again when nothing else is waiting to be said. */
    fun spokenDone() {
        if (talking.decrementAndGet() <= 0) { talking.set(0); if (voiceOn && !voiceAwaiting) listenNow() }
    }

    /** Reads [text] with the phone's voice: Urdu script with an Urdu voice, Hindi script with a Hindi one, otherwise English. */
    fun phoneSpeak(text: String) {
        if (!ttsReady.value) { toast("The phone's voice isn't ready; set up ElevenLabs or a text-to-speech voice."); spokenDone(); return }
        val urduScript = text.any { it in '\u0600'..'\u06FF' }
        val wanted = when {
            urduScript -> java.util.Locale("ur", "PK")
            text.any { it in '\u0900'..'\u097F' } -> java.util.Locale("hi", "IN")
            else -> java.util.Locale("en", "IN")
        }
        val ok = tts.setLanguage(wanted)
        if (ok == android.speech.tts.TextToSpeech.LANG_MISSING_DATA || ok == android.speech.tts.TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(java.util.Locale.ENGLISH)
        }
        // The most natural installed voice for that language (the online ones sound far less robotic).
        runCatching {
            val language = tts.voice?.locale?.language
            tts.voices.filter { it.locale.language == language && "notInstalled" !in it.features }
                .maxByOrNull { it.quality }?.let { tts.voice = it }
        }
        voiceStatus = "Speaking…"
        unhush[0]?.cancel(); unhushNow()
        tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "reply-" + System.nanoTime())
    }

    /** Plays an ElevenLabs answer, then listens again; falls back to the phone's voice if it can't play. */
    fun playReply(file: File, text: String) {
        stopReply()
        val p = android.media.MediaPlayer()
        runCatching {
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener { stopReply(); spokenDone() }
            p.prepare()
            p.start()
        }.onSuccess {
            player = p
            voiceStatus = "Speaking…"
        }.onFailure {
            runCatching { p.release() }
            phoneSpeak(text)
        }
    }

    /**
     * Says one line in the call after any line still playing: ElevenLabs when set up, else the phone's voice.
     * [line] is worked out first (it may ask Groq), and the call listens again once everything is said.
     */
    fun say(line: suspend () -> Groq.Line) {
        talking.incrementAndGet()
        val before = lastLine[0]
        lastLine[0] = scope.launch {
            val (shown, clean) = line()
            before?.join()
            while (voiceOn && (player != null || tts.isSpeaking)) kotlinx.coroutines.delay(100)
            if (!voiceOn) return@launch
            if (clean.isBlank()) { spokenDone(); return@launch }
            voiceReply = shown
            voicePartial = ""
            val audio = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
            if (audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0) toast("Media volume is off: turn it up to hear the answer.")
            if (elevenKey.isBlank() || elevenVoice.isBlank()) { phoneSpeak(clean); return@launch }
            val reply = Eleven.speech(elevenKey, elevenVoice, clean, File(context.cacheDir, "reply.mp3"))
            if (!voiceOn) return@launch
            reply.fold(
                onSuccess = { playReply(it, clean) },
                onFailure = { toast((it.message ?: "ElevenLabs failed") + "; using the phone's voice."); phoneSpeak(clean) }
            )
        }
    }

    /** Says the app's answer short and natural: Groq words it like a person would, else its first sentence is read. */
    fun speak(said: String, text: String) {
        val answer = text.replace(Regex("""[✓•*#_]"""), " ").replace(Regex("""(?m)^\s*-\s*"""), "").trim()
        say {
            if (answer.isEmpty()) Groq.Line("", "")
            else (if (groqKey.isNotBlank()) Groq.spoken(groqKey, said, answer) else null) ?: shortSpoken(answer).let { Groq.Line(it, it) }
        }
    }

    /**
     * What the person said in the call. With Groq the assistant talks back itself, and for a request says
     * "one moment", sends it to the app, and then says the app's answer. Without Groq it goes straight to the app.
     */
    fun callHeard(said: String) {
        voiceMisses = 0
        voicePartial = said
        voiceStatus = "Thinking…"
        if (groqKey.isBlank()) { voiceAwaiting = true; chatInput(said); return }
        scope.launch {
            val recent = chatMessages.takeLast(8).joinToString("\n") { (if (it.isUser) "Person: " else "App: ") + it.text.take(150) }
            val turn = Groq.talk(groqKey, said, recent)
            if (!voiceOn) return@launch
            when {
                turn == null -> { voiceAwaiting = true; chatInput(said) }
                turn.command.isNotBlank() -> {
                    voiceAwaiting = true
                    if (turn.say.text.isNotBlank()) say { turn.say }
                    chatInput(turn.command)
                }
                turn.say.text.isNotBlank() -> {
                    postChat(said, isUser = true)
                    postChat(turn.say.text, isUser = false)
                    say { turn.say }
                }
                else -> listenNow()
            }
        }
    }
    heardInCall = { callHeard(it) }

    DisposableEffect(tts) {
        tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { spokenDone() }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { spokenDone() }
            }
        })
        onDispose { }
    }

    /** Rank alternatives by how well they fit khata commands, not just their list position. */
    fun voiceGuessScore(text: String, confidence: Float?): Int {
        var score = confidence?.takeIf { it >= 0f }?.let { (it * 20f).toInt() } ?: 0
        val parsed = runCatching { Parser.parse(text) }.getOrNull()
        if (runCatching { Questions.isQuestion(text) }.getOrDefault(false)) score += 80
        if (runCatching { Parser.payStatus(text) != null }.getOrDefault(false)) score += 100
        if (runCatching { Commands.read(text) != null }.getOrDefault(false)) score += 100
        if (runCatching { Edits.looksLikeEdit(text) }.getOrDefault(false)) score += 80
        if (parsed != null && parsed.entries.isNotEmpty()) {
            score += if (parsed.unclear.isEmpty()) 65 else 30
        }
        val lower = text.lowercase()
        if (lower.any { it.isDigit() }) score += 8
        val knownItemOrPerson = entries.any { entry ->
            listOf(entry.item, entry.person).filter { it.isNotBlank() }.any { value ->
                val v = value.lowercase()
                lower.contains(v) || v.split(Regex("""\s+""")).any { word ->
                    word.length >= 3 && lower.contains(word)
                }
            }
        }
        if (knownItemOrPerson) score += 15
        if (text.length < 3) score -= 50
        return score
    }

    /**
     * Picks the best of the recognizer's guesses: each is scored in Roman letters, since the first transcript can be
     * fluent but still be the wrong words. Urdu script is returned as said (shown that way in the chat; the chat
     * engine reads it itself); Hindi letters are returned in Roman Urdu.
     */
    /** Makes [doc] into a PDF with this business on top and opens the share sheet. */
    fun sharePdf(doc: PdfDoc) {
        runCatching {
            val logo = runCatching { context.packageManager.getApplicationIcon(context.packageName).toBitmap(120, 120) }.getOrNull()
            shareFile(context, (doc.title + " " + doc.sub).replace("·", "-").take(60).trim() + ".pdf", "application/pdf") { f ->
                Pdf.write(f, doc, businessName, store.bizInfo(), logo)
            }
        }.onFailure { toast("Couldn't make the PDF") }
    }
    aiPdf[0] = { doc -> sharePdf(doc) }

    /** A bill for goods given to a customer: number, date, the goods, this bill and what they owe in all. */
    fun billDoc(e: Entry): PdfDoc {
        fun m(v: Double) = fmt(v) + " " + currency
        val no = entries.filter { it.type == Type.SALE }.sortedBy { it.date }.indexOfFirst { it.id == e.id } + 1
        val owed = balances(entries).entries.firstOrNull { it.key.equals(e.person.trim(), true) }?.value ?: 0.0
        val day = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US).format(java.util.Date(e.date))
        val rate = if (e.rate > 0) fmt(e.rate) + (if (e.unit == "1000") " / 1000" else "") else ""
        return PdfDoc(
            "Bill", "No. " + String.format(java.util.Locale.US, "%04d", no) + " · " + day, billTo = e.person.trim(),
            tables = listOf(PdfTable("", listOf("Item", "Qty", "Rate", "Amount"),
                listOf(listOf(e.item.ifBlank { "Goods" }, if (e.qty > 0) fmt(e.qty) else "", rate, m(e.amount))), listOf("Total", "", "", m(e.amount)))),
            totals = listOf("This bill" to m(e.amount), "Balance due" to m(maxOf(0.0, owed))),
            note = "Thank you for your business."
        )
    }

    /** The person's people and goods, for the voice to expect and to spell the way they are saved. */
    fun voiceKnown(): List<String> =
        (personAccounts(entries).map { it.name } + sides.people.keys + Goods.known(entries)).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    fun bestVoiceGuess(guesses: List<String>, confidence: FloatArray?): String =
        guesses.mapIndexedNotNull { index, raw ->
            val roman = runCatching { Translit.toRoman(raw) }.getOrDefault(raw).trim()
            if (roman.isBlank()) null
            else roman to voiceGuessScore(roman, confidence?.getOrNull(index))
        }.maxByOrNull { it.second }?.first.orEmpty()

    DisposableEffect(recognizer) {
        recognizer?.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { voiceStatus = "Listening…" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { voiceLevel = (rmsdB + 2f) / 12f }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { hushBeep(); voiceStatus = "Thinking…" }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?.let { voicePartial = runCatching { Translit.toRoman(it) }.getOrDefault(it) }
            }
            override fun onResults(results: Bundle?) {
                if (!voiceOn) return
                val guesses = results?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val said = bestVoiceGuess(guesses, results?.getFloatArray(android.speech.SpeechRecognizer.CONFIDENCE_SCORES))
                if (said.isBlank()) { listenNow(); return }
                keepHearings(guesses, said)
                callHeard(said)
            }
            override fun onError(error: Int) {
                if (!voiceOn) return
                val retryLater = { android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (voiceOn) listenNow() }, 400) }
                when (error) {
                    android.speech.SpeechRecognizer.ERROR_NO_MATCH, android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        voiceMisses++
                        // Quiet for a while: stop instead of listening forever.
                        if (voiceMisses >= 3) stopVoice("Call ended: nothing heard for a while.") else listenNow()
                    }
                    android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> stopVoice("Allow the microphone for Smart Expense to talk.")
                    android.speech.SpeechRecognizer.ERROR_NETWORK, android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        stopVoice("No internet for voice. Try again when online.")
                    // 12 / 13: this phone has no recognizer for the chosen language. Use the phone's default once.
                    12, 13 -> if (!voiceDefaultLanguage) {
                        voiceDefaultLanguage = true
                        toast("Voice for this language isn't installed; using the phone's default language.")
                        retryLater()
                    } else stopVoice("Speech recognition isn't available. Check Google voice typing in phone settings.")
                    else -> {
                        // Busy or client errors repeat instantly; wait a moment, and stop after a few in a row.
                        voiceMisses++
                        if (voiceMisses >= 4) stopVoice("Voice chat stopped (error $error). Tap the green button to try again.") else retryLater()
                    }
                }
            }
        })
        onDispose { }
    }

    /** Calls the owner's ElevenLabs agent: it talks by itself and sends app commands here through its tool. */
    fun startAgentCall() {
        voiceStatus = "Connecting…"
        callAudio(true)
        agentCall[0] = ElevenAgent(
            elevenKey, elevenAgent,
            onCommand = { command, answer ->
                voiceStatus = "Thinking…"
                toolAnswer[0] = answer
                toolAsked++
                chatInput(command)
            },
            // Only the wave shows in the agent call: text coming and going made the panel jump.
            onHeard = { },
            onReply = { },
            onLevel = { voiceLevel = it },
            onSpeaking = { voiceStatus = if (it) "Speaking…" else if (toolAnswer[0] != null) "Thinking…" else "Listening…" },
            onEnd = { error -> stopVoice(error) },
        ).also { it.start() }
    }

    /** A chat answer as words for the agent; saved entries are spelled out, since their card has no text. */
    fun agentText(m: ChatMessage): String {
        val saved = entries.filter { it.id in m.entryIds }
        if (saved.isEmpty()) return m.text
        return "Saved: " + saved.joinToString(", ") { "${it.item.ifBlank { it.category.name }} ${money(currency, it.amount)}" } +
            m.text.takeIf { it.isNotBlank() }?.let { ". $it" }.orEmpty()
    }

    fun beginCall() {
        voiceOn = true
        voiceMisses = 0
        if (elevenKey.isNotBlank() && elevenAgent.isNotBlank()) startAgentCall() else listenNow()
    }

    // When the assistant has answered a spoken message, read the answer aloud, then listen again.
    LaunchedEffect(chatLoading, chatMessages.size, toolAsked) {
        toolAnswer[0]?.let { answer ->
            if (chatLoading) return@LaunchedEffect
            val lastUser = chatMessages.indexOfLast { it.isUser }
            // A command that only opens a screen writes nothing in the chat; it is done once nothing more comes.
            kotlinx.coroutines.delay(if (chatMessages.drop(lastUser + 1).any { !it.isUser }) 250 else 1500)
            toolAnswer[0] = null
            val answers = chatMessages.drop(lastUser + 1).filter { !it.isUser }
            answer(answers.joinToString("\n") { agentText(it) }.ifBlank { "Done, it is open on the screen." }.take(1500))
            return@LaunchedEffect
        }
        if (!voiceOn || !voiceAwaiting || chatLoading) return@LaunchedEffect
        val lastUser = chatMessages.indexOfLast { it.isUser }
        val answers = chatMessages.drop(lastUser + 1).filter { !it.isUser }
        if (answers.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(250) // let any follow-up line (changes, "Remembered") arrive
        voiceAwaiting = false
        val spoken = lastSpeech.takeIf { it.isNotBlank() } ?: answers.joinToString(". ") { it.text }
        lastSpeech = ""
        speak(chatMessages.getOrNull(lastUser)?.text.orEmpty(), spoken)
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) beginCall()
        else toast("Microphone permission is needed to talk to the assistant.")
    }

    fun toggleVoice() {
        if (voiceOn) { stopVoice(); return }
        val agent = elevenKey.isNotBlank() && elevenAgent.isNotBlank()
        if (!agent && recognizer == null && !(whisperOn())) { toast("Speech recognition is not available on this phone."); return }
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) beginCall() else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    // The phone's recogniser, heard inside the app: the words show in the chat bar while they are spoken (see Listener).
    val listener = remember { Listener(context) }
    var hearing by remember { mutableStateOf(false) }
    var heardSoFar by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { listener.release() } }
    // Live voice listens again as soon as the answer to the last sentence is there.
    LaunchedEffect(chatLoading) { if (!chatLoading) listener.resume() }

    fun startVoice(forChat: Boolean = false) {
        // Every mic listens live with the phone, also with a Groq key: the words go as soon as they are said.
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(context)) { toast("Google voice not found. Update the Google app from Play Store."); return }
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) { recordPermission.launch(android.Manifest.permission.RECORD_AUDIO); return }
        heardSoFar = ""
        listener.onListening = { hearing = it }
        listener.onPartial = { heardSoFar = if (Lingo.code(lang).isNotBlank()) it else runCatching { Translit.toRoman(it) }.getOrDefault(it) }
        listener.onLevel = { voiceLevel = it }
        listener.onError = { toast(it) }
        listener.onFinal = onFinal@{ said ->
            keepHearings(listOf(said), said)
            // With the AI reading it, the words go as heard; else the app's own voice fixes come first.
            val fixed = if (Ai.handles(groqKey) || Lingo.code(lang).isNotBlank()) said else Normalizer.voiceFix(said, voiceKnown())
            if (forChat) {
                if (RateBox.take(fixed)) { listener.resume(); return@onFinal }
                chatSay(fixed, live = true)
                // Answered on the spot (nothing is being worked on): listen for the next sentence at once.
                if (!chatLoading) listener.resume()
            } else homeInput(fixed)
        }
        // Outside the chat no bar shows the words: say that it listens.
        if (!forChat) toast("Listening… speak now")
        // In the chat the mic is live voice: sentence after sentence, each answered in the chat, until it is tapped again.
        listener.start(voiceLang(), live = forChat, names = contactNames())
    }

    var updateMsg by remember { mutableStateOf<String?>(null) }

    fun startUpdate() {
        val info = newVersion ?: return
        if (Updater.needsPermission(context)) {
            updateMsg = "Allow \"Install unknown apps\" for Smart Expense, then come back and tap Update now."
            Updater.openPermissionSettings(context)
            return
        }
        // Runs outside this screen, so going back or the network dropping for a while doesn't stop it.
        val app = context.applicationContext
        Updater.scope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { updateMsg = null; progress = 0 }
            val file = Updater.download(app, info) { progress = it }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                progress = -1
                if (file != null) Updater.install(app, file)
                else updateMsg = "Download couldn't finish. Check your internet and tap Update now again; it goes on from where it stopped."
            }
        }
    }

    /** Opens another business (book): its entries, trash and accounts. */
    fun openBusiness(id: String) {
        store.business = id
        bizPage = false
        bizNew = false
        entries = store.load()
        trash = store.loadTrash()
        businessName = store.businesses().firstOrNull { it.first == id }?.second ?: "My business"
        sides = store.loadSides()
        partyOpen = null
    }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    // The chat changes the side menu's settings too (the AI's app_setting tool and LocalSettings): the answer says what
    // changed at once, the change itself is made on the main thread.
    appSet[0] = { k, v ->
        val name = v.trim()
        var act: () -> Unit = {}
        val said: String? = when (k) {
            "clear_chat" -> { act = { chatMessages = emptyList(); store.saveChatMessages(emptyList()); Attachments.cleanUp(context, emptySet()) }; "Chat cleared." }
            "currency" -> AppSettings.currency(name)?.let { c -> act = { currency = c; store.currency = c }; "Currency is $c now." }
            "language" -> (AppSettings.language(name) ?: Lingo.all().firstOrNull { it.name.equals(name, true) }?.code)?.let { code ->
                act = { setLanguage(code) }; "Language: " + name.replaceFirstChar { it.uppercase() } + "." }
            "header" -> "The header stays red (Navy in the dark theme)."
            "background" -> when (AppSettings.background(name)) {
                "light:0" -> { act = { onPhoto(""); onDark(false); onPage(PAGE_COLORS[0]) }; "Background: warm grey." }
                "light:1" -> { act = { onPhoto(""); onDark(false); onPage(PAGE_COLORS[1]) }; "Background: light slate." }
                "dark:0" -> { act = { onPhoto(""); onDark(true); onPage(DARK_PAGES[0]) }; "Background: dark." }
                "dark:1" -> { act = { onPhoto(""); onDark(true); onPage(DARK_PAGES[1]) }; "Background: dark navy." }
                else -> null
            }
            "open" -> when (AppSettings.page(name)) {
                "chat" -> { act = { tab = Tab.CHAT }; "Here you are." }
                "cashbook" -> { act = { tab = Tab.CASHBOOK }; "Opened Cashbook." }
                "party" -> { act = { tab = Tab.PARTIES }; "Opened Party." }
                "expense" -> { act = { tab = Tab.EXPENSE }; "Opened Expense." }
                "income" -> { act = { tab = Tab.INCOME }; "Opened Income." }
                "report" -> { act = { profitOpen = true }; "Opened the report." }
                "trash" -> { act = { tab = Tab.TRASH }; "Opened Trash." }
                "menu" -> { act = { scope.launch { drawer.open() } }; "Opened the menu." }
                else -> null
            }
            "business" -> store.businesses().let { all -> all.firstOrNull { it.second.equals(name, true) } ?: all.firstOrNull { name.isNotBlank() && it.second.contains(name, true) } }
                ?.let { (id, n) -> act = { openBusiness(id); businessTick++ }; "Opened $n." }
            "add_business" -> name.takeIf { it.isNotBlank() }?.let { n -> act = { openBusiness(store.addBusiness(n)); businessTick++ }; "Made and opened $n." }
            "backup" -> {
                act = { exportFile.launch("SmartExpense-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".json") }
                "Choose where to save the backup."
            }
            else -> null
        }
        if (said == null) org.json.JSONObject().put("error", if (name.isBlank()) "say what to change it to" else "\"$name\" is not one of the choices").toString()
        else { scope.launch { act() }; org.json.JSONObject().put("done", said).toString() }
    }
    fun openMenu() {
        scope.launch { drawer.open() }
    }

    // Back closes whatever is on top first (an account opens over a khata), then walks back through the tabs.
    BackHandler(enabled = ledger != null || account != null || results != null || people != null || partyOpen != null || tab != Tab.CHAT) {
        if (account != null) {
            account = null
        } else if (ledger != null) {
            ledger = null
            ledgerPerson = null
        } else if (results != null) {
            results = null
            answerText = null
        } else if (people != null) {
            people = null
        } else if (partyOpen != null) {
            partyOpen = null
            activeLedgerPerson = null
        } else {
            tabNav.back()
        }
    }

    // The 🌐 pill on every tab changes the money and the app's language the same way the side menu does.
    LangMoney.onCurrency = { c -> currency = c; store.currency = c }
    LangMoney.onAppLang = { l -> appLang = l; store.appLanguage = l; I18n.use(context, l) }
    ModalNavigationDrawer(
        drawerState = drawer,
        // The side menu opens from the business pill only; a swipe moves between the tabs instead (it still closes it).
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            fun close() = scope.launch { drawer.close() }
            SideMenu(
                dark = dark, photo = photo,
                version = BuildConfig.VERSION_NAME,
                businesses = remember(businessTick, businessName) { store.businesses() }, current = store.business,
                onBusiness = { id -> if (id != store.business) openBusiness(id); close() },
                onRenameBusiness = { id, n -> store.renameBusiness(id, n); if (id == store.business) businessName = n; businessTick++ },
                onDeleteBusiness = { id -> val wasOpen = id == store.business; store.deleteBusiness(id); if (wasOpen) openBusiness("") else businessTick++ },
                onAddBusiness = { bizNew = true; bizPage = true; close() },
                onBusinessPage = { bizPage = true; close() },
                page = page, onPage = { onPhoto(""); onDark(false); onPage(it) },
                onDark = { c -> onPhoto(""); onDark(true); onPage(c) },
                onExport = {
                    val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                    exportFile.launch("SmartExpense-backup-$day.json"); close()
                },
                onImport = { importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")); close() },
                onTrash = { tab = Tab.TRASH; people = null; results = null; partyOpen = null; close() },
                onVersion = {
                    scope.launch {
                        newVersion = Updater.check()
                        if (newVersion == null && Updater.lastCheckFailed) toast("Couldn't check for updates. Check the internet and try again.")
                        else if (newVersion == null) toast("You have the latest version")
                        else { tab = Tab.CHAT; drawer.close() }
                    }
                },
                ai = if (!aiShown) null else remember(aiTick, groqKey) { AiKeys(store.aiBoxes, Ai.answered, Ai.failed.toMap()) },
                onAiOpen = { aiTick++ },
                aiModels = { store.aiModels(it) },
                // Save in a box: keeps the key and model, turns it on, then reads the provider's model list and tries the key.
                onAiSave = save@{ name, key, model ->
                    val p = Ai.ALL.firstOrNull { it.name == name } ?: return@save
                    val k = key.trim().ifBlank { store.aiBoxes[name]?.key.orEmpty() }
                    if (k.isBlank()) { driveToast("Paste the $name key first"); return@save }
                    fun keep(m: String) { store.aiBoxes = store.aiBoxes + (name to AiBox(k, m, true)); aiChain(); groqKey = groqKeyNow(); aiTick++ }
                    keep(model)
                    scope.launch {
                        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Ai.models(p, k) }
                        if (found.isNotEmpty()) store.saveAiModels(name, found)
                        // The model picked is not offered for this key: the usual one (or the first free one) takes its place.
                        val use = if (found.isEmpty() || model in found) model else Ai.pick(p, found)
                        if (use != model) keep(use)
                        val error = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Ai.test(k, use) }
                        if (error.isBlank()) { Ai.failed.remove(name); Ai.restUntil.remove(name) } else Ai.failed[name] = error
                        aiTick++
                        driveToast(if (error.isBlank()) "✓ $name works · ${use.ifBlank { p.model }}" else "$name key did not work: $error")
                    }
                },
                // The switch in a box: off keeps the key on the phone, so on needs no key again.
                onAiSwitch = { name, on ->
                    store.aiBoxes[name]?.let { store.aiBoxes = store.aiBoxes + (name to it.copy(on = on)) }
                    aiChain(); groqKey = groqKeyNow(); aiTick++
                },
                // The owner's hidden switch (20 taps under the menu): the built-in AI on or off for everyone, in the shared file.
                premium = Premium.active, onPremium = { close(); premiumOpen = true },
                onSecret = {
                    val on = !store.aiForAll
                    scope.launch {
                        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Brain.setAiForAll(Brain.unhide(BuildConfig.BRAIN_TOKEN), on) }
                        if (ok) {
                            store.aiForAll = on
                            if (on && !aiShown) { aiShown = true; store.aiShown = true }
                            aiChain(); groqKey = groqKeyNow(); aiTick++
                        }
                        driveToast(if (!ok) "Could not reach GitHub. Try again." else if (on) "AI on for everyone" else "AI off for everyone")
                    }
                },
                driveEmail = driveEmail, driveStatus = if (driveEmail.isBlank()) driveError else Drive.status, driveBusy = Drive.busy,
                onSignIn = { driveSignIn() },
                onSyncNow = {
                    scope.launch {
                        val changed = Drive.pull(context, store)
                        if (Drive.push(context, store)) toast("✓ Synced with Google Drive") else toast("Not saved yet. Check the internet.")
                        if (changed) (context as? android.app.Activity)?.recreate()
                    }
                },
                onSignOut = { Drive.signOut(context, store); driveEmail = ""; toast("Signed out · your data stays on this phone") }
            )
        }
    ) {
    // Only a main khata tab with the band draws under the status bar; every other screen starts below it.
    // The keyboard pushes the screen up (as adjustResize did before drawing under the bars).
    val underStatusBar = banded && results == null && people == null && account == null && ledger == null
    Scaffold(
        modifier = Modifier
            .then(if (underStatusBar) Modifier else Modifier.statusBarsPadding())
            .windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars)),
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            val main = results == null && people == null && account == null && ledger == null
            // The chat bar belongs to Chat only, not to a page opened over it (business page, report).
            if (main && tab == Tab.CHAT && !bizPage && !profitOpen) {
                Column {
                    if (micCard) MicLanguageCard(lang.takeIf { store.micPicked } ?: "\u0000", onDismiss = { micCard = false }) { tag ->
                        micCard = false
                        store.micPicked = true
                        setLanguage(tag)
                        startVoice(forChat = true)
                    }
                    InputBar(
                        onSend = { if (!RateBox.take(it)) chatSay(it) }, onMic = { if (store.micPicked) startVoice(forChat = true) else micCard = true }, placeholder = "Speak, type or ask…",
                        onMicLong = { micCard = true },
                        busy = chatLoading,
                        voice = if (recorder != null) VoiceState(true, "Recording", "tap to send", level = voiceLevel) { finishRecording() }
                            else if (hearing) VoiceState(true, if (listener.live && chatLoading) "Working" else "Listening", heardSoFar.ifBlank { "tap to send" },
                                level = voiceLevel, live = listener.live) { listener.stop() } else null,
                        navPad = false
                    )
                    KhataNav(tab) { tab = it; backToChat = false; profitOpen = false; bizPage = false; bizNew = false }
                }
            } else {
                // The khata tabs sit under the chat bar on the main screens.
                val nav = main && tab in KHATA_TABS && partyOpen == null
                // The chat bar lives on Chat only; other screens keep just the tabs (entries go in from inside an account).
                Column {
                    FlashStrip(flash) { flash = null }
                    if (nav) KhataNav(tab) { tab = it; backToChat = false; profitOpen = false; bizPage = false; bizNew = false } else Spacer(Modifier.navigationBarsPadding())
                }
            }
        },
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { pad ->
        // Like ChatGPT, screens run underneath the floating message bar; lists add LocalBarSpace at their end.
        // On the main tabs a swipe left or right moves to the next or previous tab.
        val swipeTabs = results == null && people == null && account == null && ledger == null && partyOpen == null && !bizPage && !profitOpen && tab in KHATA_TABS
        // The tabs sit side by side on one track (pos = the tab index in view). The track follows the finger; let go past
        // 22% of the width and it settles on the next tab, otherwise it springs back. The first and last tab resist.
        val at = KHATA_TABS.indexOf(tab)
        val pos = remember { androidx.compose.animation.core.Animatable(at.toFloat()) }
        LaunchedEffect(at) { if (pos.targetValue != at.toFloat()) pos.snapTo(at.toFloat()) }
        val near by remember { derivedStateOf { kotlin.math.floor(pos.value).toInt() to kotlin.math.ceil(pos.value).toInt() } }
        val track = swipeTabs && at >= near.first && at <= near.second
        Box(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize().pointerInput(swipeTabs, at) {
            if (!swipeTabs) return@pointerInput
            val w = size.width.toFloat().coerceAtLeast(1f)
            val last = KHATA_TABS.lastIndex
            var start = 0f
            var dx = 0f
            val settle = {
                val moved = pos.value - at
                val to = (at + if (moved > 0.22f) 1 else if (moved < -0.22f) -1 else 0).coerceIn(0, last)
                scope.launch {
                    if (to != at) { tab = KHATA_TABS[to]; backToChat = false }
                    pos.animateTo(to.toFloat(), androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)))
                }
                Unit
            }
            detectHorizontalDragGestures(onDragStart = { start = pos.value; dx = 0f }, onDragEnd = settle, onDragCancel = settle) { _, d ->
                dx += d
                val raw = (start - dx / w).coerceIn(at - 1f, at + 1f)
                val p = if (raw < 0f) raw * 0.3f else if (raw > last) last + (raw - last) * 0.3f else raw
                scope.launch { pos.snapTo(p) }
            }
        }) {
            val who = people
            val saveable = rememberSaveableStateHolder()
            val acct = account
            CompositionLocalProvider(
                LocalBarSpace provides pad.calculateBottomPadding(),
                LocalCurrency provides currency,
                LocalPdf provides { doc: PdfDoc -> sharePdf(doc) },
                LocalMainOpener provides { a: MainAcct -> ledger = a },
                LocalEntryMenu provides { e: Entry -> menuInChat = false; menuFor = e },
                LocalSelection provides selection
            ) {
            // Each screen keeps its own scroll and picks when another opens over it (a party, a report…),
            // so Back returns to the same place in the list.
            // One tab's screen. While a swipe is under way the tab beside it is drawn too, so both follow the finger.
            val page: @Composable (Tab) -> Unit = { shown ->
            saveable.SaveableStateProvider("$shown|$partyOpen|${who != null}|${results != null}|${acct != null}") {
            when {
                results != null -> {
                    val (q, editMode) = results!!
                    ResultsScreen(
                        query = q, editMode = editMode, entries = entries, currency = currency,
                        onBack = { results = null; answerText = null },
                        onEdit = { editing = it },
                        onDeleteAll = { list -> askDelete(q, list) },
                        answer = answerText
                    )
                }
                who != null -> PeopleScreen(entries, currency, who, onBack = { people = null }, onEdit = { editing = it })
                bizPage && bizNew -> BusinessPage(
                    "", BizInfo(), onName = {}, onInfo = {}, onBack = { bizPage = false; bizNew = false }, isNew = true,
                    onAdd = { n, info -> val id = store.addBusiness(n); store.saveBizInfo(info, id); bizNew = false; openBusiness(id); businessTick++ }
                )
                bizPage -> BusinessPage(
                    businessName, remember(businessName, businessTick) { store.bizInfo() },
                    onName = { n -> store.renameBusiness(store.business, n); businessName = n; businessTick++ },
                    onInfo = { store.saveBizInfo(it) }, onBack = { bizPage = false }
                )
                profitOpen -> ProfitScreen(entries, currency, sides, onBack = { profitOpen = false }, onEdit = { editing = it }) { b, k ->
                    profitOpen = false; backToChat = false; sideJump = b to k; tab = Tab.PARTIES
                }
                shown == Tab.CASHBOOK -> CashBookScreen(
                    entries, currency, onMenu = { openMenu() }, business = businessName,
                    onEdit = { editing = it }, onReport = { profitOpen = true },
                    setup = sides, onSetup = { s -> sides = s; store.saveSides(s) },
                    onSave = { e -> save(listOf(e) + entries); lastAdded = listOf(e.id) }
                )
                shown == Tab.EXPENSE || shown == Tab.INCOME || shown == Tab.PARTIES -> {
                    SideScreen(
                        when (shown) { Tab.INCOME -> Side.INC; Tab.PARTIES -> Side.PARTY; else -> Side.EXP },
                        entries, currency, sides, onSetup = { s -> sides = s; store.saveSides(s) },
                        onMenu = { openMenu() }, business = businessName, onEdit = { editing = it },
                        // No toast: it would cover the add buttons, and the new entry shows in the list at once.
                        onSave = { e -> save(listOf(e) + entries); lastAdded = listOf(e.id) },
                        onReport = { profitOpen = true },
                        jump = if (shown == tab) sideJump else null, onJumped = { sideJump = null },
                        leave = if (backToChat && shown == Tab.PARTIES) ({ backToChat = false; tab = Tab.CHAT }) else null,
                        onUpdate = { changed -> val m = changed.associateBy { it.id }; save(entries.map { m[it.id] ?: it }) },
                        onMoveEntries = { n, ids -> if (ids.isEmpty()) toast("Nothing to move") else movingAll = n to ids },
                        onDeleteEntries = { n, ids, after ->
                            afterTrash = after
                            confirm = "Move all of \"$n\" (${ids.size} " + (if (ids.size == 1) "entry" else "entries") + ") to Trash?" to ids
                        },
                        onRenamePerson = { from, to -> renameOrMergeKhata(from, to, merge = entries.any { it.person.equals(to, true) }) }
                    )
                }
                shown == Tab.HOME -> HomeScreen(
                    name = name, entries = entries, currency = currency,
                    newVersion = null, progress = progress, onUpdate = { startUpdate() },
                    onAdd = { adding = true }, onMenu = { openMenu() }, onSearch = { searching = true }, onEdit = { editing = it },
                    onPeople = { people = it }, onReports = { reportStart = it; tab = Tab.REPORTS }, onSeeAll = { tab = Tab.ENTRIES },
                    chatBadge = suggestions.size, onTab = { tab = it }
                )
                shown == Tab.STOCK -> StockScreen(
                    entries = entries, currency = currency, chatBadge = suggestions.size,
                    onTab = { tab = it }, onMenu = { openMenu() },
                    onTrade = { trade = it }, onReports = { reportStart = it; tab = Tab.REPORTS }
                )
                shown == Tab.ENTRIES -> TransactionsScreen(entries, currency, onEdit = { editing = it }, onAdd = { adding = true }, onMenu = { openMenu() })
                shown == Tab.REPORTS -> ReportsScreen(entries, currency, onMenu = { openMenu() }, startKind = reportStart)
                shown == Tab.TRASH -> TrashScreen(
                    trash = trash, currency = currency, onBack = { tabNav.back() },
                    onRestore = { e ->
                        if (entries.any { it.id == e.id }) {
                            toast("This entry already exists; restore cancelled.")
                        } else {
                            save(listOf(e) + entries)
                            saveTrash(trash.filter { it.id != e.id })
                            toast("✓ Restored")
                        }
                    },
                    onRestoreAll = { some ->
                        val existing = entries.map { it.id }.toSet()
                        val safe = some.filter { it.id !in existing }.distinctBy { it.id }
                        if (safe.isEmpty()) {
                            toast("No entries to restore without duplicates.")
                        } else {
                            save(safe + entries)
                            val restoredIds = safe.map { it.id }.toSet()
                            saveTrash(trash.filter { it.id !in restoredIds })
                            toast("✓ Restored ${safe.size} entries")
                        }
                    },
                    onEmpty = { if (trash.isNotEmpty()) confirmEmptyTrash = true }
                )
                shown == Tab.CHAT -> {
                    DisposableEffect(Unit) { onDispose { if (voiceOn) stopVoice() } }
                    val monthStart = java.util.Calendar.getInstance().apply {
                        set(java.util.Calendar.DAY_OF_MONTH, 1)
                        set(java.util.Calendar.HOUR_OF_DAY, 0)
                        set(java.util.Calendar.MINUTE, 0)
                        set(java.util.Calendar.SECOND, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                    }.timeInMillis
                    val monthSpent = entries.filter { it.date >= monthStart && it.type == Type.KHARCHA }.sumOf { it.amount }
                    ChatScreen(
                        messages = chatMessages,
                        loading = chatLoading,
                        loadingLabel = loadingLabel,
                        entries = entries,
                        currency = currency,
                        subtitle = "${fmt(monthSpent)} $currency spent",
                        suggestions = suggestions,
                        onMenu = { openMenu() },
                        business = businessName,
                        onSend = { chatInput(it) },
                        onWatch = { id ->
                            val waiting = rewardFor[0]
                            fun go(watched: Boolean) {
                                if (!watched) return
                                store.smartLeft = 10
                                rewardFor[0] = null
                                chatMessages = chatMessages.map { if (it.id == id) it.copy(text = "✓ Smart answers are on again", meta = "reward-done") else it }
                                store.saveChatMessages(chatMessages)
                                waiting?.let { chatInput(it, quiet = true) }
                            }
                            // A voice chat or the chat mic listening on would keep taking the mic during the video (the mic sign
                            // coming and going, the video pausing): they end before the video plays.
                            if (voiceOn) stopVoice()
                            listener.cancel()
                            if (recorder != null) finishRecording(send = false)
                            (context as? android.app.Activity)?.let { Ads.showReward(it) { watched -> go(watched) } } ?: go(true)
                        },
                        onPremium = { premiumOpen = true },
                        onLater = { id ->
                            val waiting = rewardFor[0]
                            rewardFor[0] = null
                            chatMessages = chatMessages.filter { it.id != id }
                            store.saveChatMessages(chatMessages)
                            waiting?.let { chatInput(it, quiet = true, noAi = true) }
                        },
                        onClear = {
                            chatMessages = emptyList()
                            store.saveChatMessages(emptyList())
                            Attachments.cleanUp(context, emptySet())
                            toast("Chat history cleared")
                        },
                        onShareDiagnostics = { shareChatDiagnostics() },
                        ratings = chatRatings,
                        onRate = { id, good ->
                            chatLog.rate(id, good)
                            // 👎 on an answer: forget what was learned for the question before it.
                            if (!good) chatMessages.indexOfFirst { it.id == id }.takeIf { it > 0 }?.let { i ->
                                chatMessages.take(i).lastOrNull { it.isUser }?.let { q ->
                                    store.learned = store.learned - Groq.learnKey(runCatching { Translit.toRoman(q.text) }.getOrDefault(q.text))
                                    val said = AiAgent.counted(runCatching { Translit.toRoman(q.text) }.getOrDefault(q.text))
                                    val shapes = setOf(AiAgent.shape(said), AiAgent.shape(said, AiAgent.who(contactNames(), store.known())))
                                    store.aiLearned = store.aiLearned - shapes
                                    store.brainOff = store.brainOff + shapes.filter { it in store.brain }
                                    // Out of the shared brain too, so no phone gives that answer again.
                                    scope.launch(kotlinx.coroutines.Dispatchers.IO) { Brain.forget(Brain.unhide(BuildConfig.BRAIN_TOKEN), shapes) }
                                }
                            }
                            chatRatings = chatRatings + (id to good)
                            sendChatLog(force = logToken.isNotBlank())
                            // 👎 on any answer (the app's, a learnt one or the AI's): what it saved goes to Trash and the AI reads the
                            // message again, told the last answer was wrong. A right answer needs no 👍: it is learnt by itself.
                            val rated = chatMessages.firstOrNull { it.id == id }
                            // Without an AI the app itself reads it once more (see chatInput's retry).
                            if (!good && rated != null && !rated.isUser) {
                                chatMessages.take(chatMessages.indexOf(rated)).lastOrNull { it.isUser }?.let { q ->
                                    if (rated.entryIds.isNotEmpty()) moveToTrash(rated.entryIds.toSet())
                                    aiSaved = emptyList(); aiPicked = ""
                                    chatInput(q.text, retry = true)
                                }
                            }
                        },
                        onAsked = { id, e ->
                            if (e != null) save(listOf(e) + entries)
                            val updated = chatMessages.map { m -> if (m.id != id) m else if (e == null) m.copy(text = "Nothing saved", meta = "") else m.copy(entryIds = listOf(e.id)) }
                            chatMessages = updated
                            store.saveChatMessages(updated)
                        },
                        onUndo = { ids ->
                            // Undoing what was just saved also un-teaches it: the app asks the AI again next time.
                            chatMessages.lastOrNull { m -> !m.isUser && m.entryIds.any { it in ids } }?.meta
                                ?.let { m -> listOf("shape", "words").flatMap { k -> Regex("""$k=([^;]+)""").find(m)?.groupValues?.get(1)?.trim()?.split(",").orEmpty() } }
                                ?.let { store.aiLearned = store.aiLearned - it.toSet(); store.brainOff = store.brainOff + it.filter { s -> s in store.brain } }
                            moveToTrash(ids.toSet())
                        },
                        // A saved row opens its person's account; one without a person opens to change.
                        // A tap on a saved card: the entry's own menu (Edit, Rename, Move, Delete…), as a long press in a list.
                        onEditEntry = { menuInChat = true; menuFor = it },
                        onAddSuggestions = { list ->
                            val added = list.mapIndexed { i, e -> e.copy(id = "e" + System.nanoTime() + i) }
                            save(added + entries)
                            dropSuggestions(list.map { it.id }.toSet())
                            postChat(
                                "✓ " + added.size + " bank " + (if (added.size == 1) "payment" else "payments") + " added",
                                isUser = false,
                                entryIds = added.map { it.id }
                            )
                        },
                        onIgnoreSuggestions = { ids -> dropSuggestions(ids) },
                        voiceOn = voiceOn,
                        imports = imports,
                        importDupes = importDupes,
                        onAddImports = { list ->
                            val added = list.mapIndexed { i, e -> e.copy(id = "e" + System.nanoTime() + i) }
                            save(added + entries)
                            imports = emptyList()
                            importDupes = emptySet()
                            postChat("✓ Added from your file", isUser = false, entryIds = added.map { it.id })
                        },
                        onDropImports = {
                            imports = emptyList()
                            importDupes = emptySet()
                            importMatch = emptyMap()
                        },
                        pendingChanges = pendingPlan?.let { plan ->
                            val df = java.text.SimpleDateFormat("d MMM", java.util.Locale.US)
                            fun d(e: Entry) = df.format(java.util.Date(e.date)) + " · " + entryTitle(e) + " · " + fmt(e.amount)
                            plan.deleted.map { "Delete: " + d(it) } +
                                plan.changed.map { (a, b) ->
                                    "Change: " + d(a) + "  →  " + d(b) + (if (a.category != b.category || a.type != b.type) " (" + b.type.label + ", " + b.category.label + ")" else "")
                                }
                        } ?: emptyList(),
                        onApplyChanges = {
                            val applied = pendingPlan?.let { applyPlan(it) } ?: false
                            pendingPlan = null
                            postChat(
                                if (applied) "✓ Changes applied. Use Undo at the bottom if something is wrong."
                                else "Nothing was changed. One or more entries changed while this review was open; please search again.",
                                isUser = false
                            )
                        },
                        onCancelChanges = {
                            pendingPlan = null
                            postChat("Okay, nothing was changed.", isUser = false)
                        },
                        onUpdateSaved = {
                            val byImport = imports.associateBy { it.id }
                            val updates = importMatch.mapNotNull { (importId, savedId) ->
                                byImport[importId]?.let { savedId to it }
                            }.toMap()
                            var changed = 0
                            save(entries.map { old ->
                                val src = updates[old.id] ?: return@map old
                                changed++
                                old.copy(
                                    item = src.item.ifBlank { old.item },
                                    person = src.person.ifBlank { old.person },
                                    note = src.note.ifBlank { old.note },
                                    category = src.category,
                                    date = src.date,
                                    createdAt = src.createdAt
                                )
                            })
                            imports = imports.filter { it.id !in importDupes }
                            importDupes = emptySet()
                            importMatch = emptyMap()
                            postChat("✓ Updated names, notes and times of $changed saved entries. Amounts unchanged.", isUser = false)
                        }
                    )
                }
                else -> SettingsScreen(
                    name = name, currency = currency, lang = lang, dark = dark,
                    version = BuildConfig.VERSION_NAME, checking = checking,
                    onName = { name = it; store.name = it; toast("✓ Name saved") },
                    onCurrency = { currency = it; store.currency = it },
                    onLang = { lang = it; store.language = it },
                    onDark = onDark,
                    onCheckUpdate = {
                        scope.launch {
                            checking = true
                            newVersion = Updater.check()
                            checking = false
                            if (newVersion == null && Updater.lastCheckFailed) {
                                toast("Couldn't check for updates. Check the internet and try again.")
                            } else if (newVersion == null) {
                                toast("You have the latest version")
                            } else {
                                tab = Tab.CHAT
                            }
                        }
                    },
                    onMenu = { openMenu() },
                    themeName = LocalHeader.current.name,
                    onTheme = {},
                    logRepo = logRepo,
                    logTokenSet = logToken.isNotBlank(),
                    logStatus = if (logSending) "Sending…" else logStatus,
                    onLogSave = { repo, token ->
                        store.logRepo = repo; logRepo = store.logRepo
                        store.logToken = token; logToken = store.logToken
                        // A new destination gets the whole log, not just what changed since the last send.
                        store.logSentAt = 0L
                        logStatus = ""
                        sendChatLog(force = true)
                    },
                    onLogSendNow = { sendChatLog(force = true) },
                    groqOn = groqKey.isNotBlank(),
                    groqVoice = groqVoice,
                    onGroqSave = { key -> store.groqKey = key; store.groqOff = false; groqKey = groqKeyNow(); toast("✓ Groq turned on") },
                    onGroqVoice = { on -> store.groqVoice = on; groqVoice = on },
                    onGroqOff = { store.groqKey = ""; store.groqOff = true; groqKey = ""; toast("Groq turned off. The app is fully offline again.") },
                    elevenVoice = elevenVoice,
                    elevenAgent = elevenAgent,
                    elevenOn = elevenKey.isNotBlank() && (elevenVoice.isNotBlank() || elevenAgent.isNotBlank()),
                    onElevenSave = { key, voiceId, agentId ->
                        if (key.isNotBlank()) { store.elevenKey = key; elevenKey = store.elevenKey }
                        store.elevenVoice = voiceId; elevenVoice = store.elevenVoice
                        store.elevenAgent = agentId; elevenAgent = store.elevenAgent
                        toast("✓ ElevenLabs voice on for calls")
                    },
                    onElevenOff = { store.elevenKey = ""; elevenKey = ""; toast("Calls use the phone's voice again.") },
                    onLogOff = {
                        store.logToken = ""; logToken = ""
                        logStatus = "Chat log sending is off"
                    },
                    onExport = {
                        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                        exportFile.launch("SmartExpense-backup-$day.json")
                    },
                    onImport = { importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")) },
                )
            }
            }
            }
            val pages = if (track) listOfNotNull(KHATA_TABS.getOrNull(near.first), KHATA_TABS.getOrNull(near.second)).distinct() else listOf(tab)
            for (t in pages) key(t) {
                Box(Modifier.fillMaxSize().graphicsLayer { if (track) translationX = (KHATA_TABS.indexOf(t) - pos.value) * size.width }) { page(t) }
            }
            }
            // Main accounts open over the list, so going back returns to the same place in the list.
            ledger?.let { start ->
                Box(
                    Modifier.fillMaxSize().pageGround()
                        .pointerInput(Unit) { detectTapGestures { } }
                ) {
                    CompositionLocalProvider(LocalEntryMenu provides { e: Entry -> menuInChat = false; menuFor = e }) {
                        LedgerScreen(
                            start = start, entries = entries, currency = currency,
                            onClose = { ledger = null; ledgerPerson = null; activeLedgerPerson = partyOpen }, onEdit = { editing = it }, onNew = { trade = it },
                            person = ledgerPerson,
                            onActivePerson = { activeLedgerPerson = it },
                            onBulkMove = { ids, destination ->
                                val matches = scopeKhataEntries(entries).filter { it.id in ids }
                                val safeIds = matches.map { it.id }.toSet()
                                if (safeIds.isNotEmpty() && destination.isNotBlank()) {
                                    val after = entries.map { entry ->
                                        if (entry.id in safeIds) entry.copy(person = destination.trim()) else entry
                                    }
                                    val record = store.recordMove(entries, after)
                                    if (record != null) {
                                        save(after)
                                        scope.launch {
                                            val result = snackbar.showSnackbar(
                                                "Moved ${safeIds.size} entries", actionLabel = "Undo", withDismissAction = true,
                                                duration = SnackbarDuration.Short
                                            )
                                            if (result == SnackbarResult.ActionPerformed) {
                                                val restored = restoreMoveBatch(entries, record)
                                                if (restored != null) {
                                                    save(restored)
                                                    store.forgetMove(record.id)
                                                } else toast("Cannot undo: one or more entries changed.")
                                            }
                                        }
                                    }
                                }
                            },
                            onMoveHistory = { showMoveHistory = true },
                            onRenamePerson = { oldName, newName ->
                                renameOrMergeKhata(oldName, newName, merge = false)
                            },
                            onMergePerson = { oldName, newName ->
                                renameOrMergeKhata(oldName, newName, merge = true)
                            },
                            onDeletePerson = { person ->
                                askDelete(person, entries.filter { it.person.trim().equals(person.trim(), true) })
                            }
                        )
                    }
                }
            }
            if (confirmEmptyTrash) {
                AppAlert(
                    onDismissRequest = { confirmEmptyTrash = false },
                    title = { Text("Permanently empty Trash?") },
                    text = { Text("This will permanently delete ${trash.size} entries. This action cannot be undone.") },
                    confirmButton = {
                        Button(onClick = {
                            confirmEmptyTrash = false
                            saveTrash(emptyList())
                            toast("Trash emptied")
                        }) { Text("Delete permanently") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmEmptyTrash = false }) { Text("Cancel") }
                    }
                )
            }
            if (showMoveHistory) {
                MoveHistoryDialog(
                    history = store.loadMoveHistory(),
                    onRestore = { record ->
                        val restored = restoreMoveBatch(entries, record)
                        if (restored == null) {
                            toast("Cannot restore: entries were deleted or changed after this move.")
                        } else {
                            save(restored)
                            store.forgetMove(record.id)
                            showMoveHistory = false
                            toast("✓ Restored ${record.changes.size} entries")
                        }
                    },
                    onDismiss = { showMoveHistory = false }
                )
            }
            // Money given to or taken from a person: the person's name is what shows, so it is renamed on all their entries
            // (a name that is saved already puts the two together). Work, goods or a thing: the entry's own name (its item).
            renamingEntry?.takeIf { it.person.isNotBlank() && (isLoan(it.type) || it.item.isBlank()) }?.let { e ->
                val n = entries.count { it.person.equals(e.person, true) }
                RenameDialog("Rename", e.person.trim(), info = if (n == 1) "1 entry" else "on all $n entries", onRename = { newName ->
                    renamingEntry = null
                    renameOrMergeKhata(e.person, newName, merge = entries.any { it.person.trim().equals(newName.trim(), true) })
                }, onDismiss = { renamingEntry = null })
            }
            renamingEntry?.takeIf { it.person.isBlank() || !(isLoan(it.type) || it.item.isBlank()) }?.let { e ->
                RenameDialog("Rename entry", entryTitle(e), onRename = { newName ->
                    renamingEntry = null
                    // The entry's own name (its item); the note follows when it only repeated the old name.
                    save(entries.map { if (it.id == e.id) it.copy(item = newName, note = if (it.note.isBlank() || it.note == it.item) newName else it.note) else it })
                    toast("Renamed to $newName")
                }, onDismiss = { renamingEntry = null })
            }
            movingAll?.let { (n, ids) ->
                MoveToKhata((if (ids.size == 1) "1 entry" else "${ids.size} entries") + " · all of $n", entries, n,
                    onMove = { toKind, to -> movingAll = null; moveEntries(ids, toKind, to) }, onDismiss = { movingAll = null }, sides = sides)
            }
            if (movingPicked) MoveToKhata(
                "${selection.ids.size} selected " + (if (selection.ids.size == 1) "entry" else "entries"), entries, "",
                onMove = { toKind, to -> movingPicked = false; moveEntries(selection.ids.toSet(), toKind, to); selection.clear() },
                onDismiss = { movingPicked = false }, sides = sides
            )
            // The picking bar: count, All is in each ledger's head, Move opens the khata list, × stops picking.
            if (selection.active) Surface(
                Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = pad.calculateBottomPadding() + 8.dp),
                shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.onSurface
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${selection.ids.size} selected", color = MaterialTheme.colorScheme.surfaceContainer, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(enabled = selection.ids.isNotEmpty(), onClick = { movingPicked = true }) { Text("Move", color = MaterialTheme.colorScheme.surfaceContainer, fontWeight = FontWeight.Bold) }
                    IconButton(onClick = { selection.clear() }) { Icon(Icons.Filled.Close, contentDescription = "Stop selecting", tint = MaterialTheme.colorScheme.surfaceContainer) }
                }
            }
            menuFor?.let { e ->
                EntryMenu(
                    e, currency,
                    onEdit = { menuFor = null; editing = e },
                    onRename = { menuFor = null; renamingEntry = e },
                    onMove = { menuFor = null; moving = e },
                    onSelect = if (menuInChat) null else ({ menuFor = null; selection.ids.clear(); selection.ids.add(e.id); selection.active = true }),
                    onDelete = { menuFor = null; confirm = "Move \"${entryTitle(e)}\" (${money(currency, e.amount)}) to Trash?" to setOf(e.id) },
                    onDismiss = { menuFor = null },
                    onBill = if (e.type == Type.SALE && e.person.isNotBlank()) ({ menuFor = null; sharePdf(billDoc(e)) }) else null
                )
            }
            moving?.let { e ->
                MoveToKhata("1 entry · " + entryTitle(e), entries, "",
                    onMove = { toKind, to -> moving = null; moveEntries(setOf(e.id), toKind, to) }, onDismiss = { moving = null }, sides = sides)
            }
            confirmNew?.let { (list, said) ->
                ConfirmCard(
                    list, currency,
                    onSave = {
                        confirmNew = null
                        save(list + entries)
                        lastAdded = list.map { it.id }
                        // What the local engine understood is learned, so next time the app knows it without AI (no tokens).
                        list.singleOrNull { it.type == Type.KHARCHA && it.category != Cat.OTHER }?.let { e ->
                            val words = Parser.learnWords(said).filter { w -> Parser.parse("$w 1").entries.firstOrNull()?.category == Cat.OTHER }.take(3)
                            if (words.isNotEmpty()) { store.learn(words, e.category, e.item); Parser.learned = store.loadLearned() }
                        }
                        toast("✓ Saved")
                    },
                    onEdit = {
                        confirmNew = null
                        // The rest is saved; the first one opens to fix, and the fix is learned.
                        if (list.size > 1) save(list.drop(1) + entries)
                        editFrom = list.first() to said
                        trade = list.first()
                    },
                    onCancel = { confirmNew = null }
                )
            }
            recat?.let { groups ->
                RecatDialog(groups, currency, onApply = { change ->
                    recat = null
                    val before = entries
                    save(entries.map { e -> change[e.id]?.let { e.copy(category = it) } ?: e })
                    // Each shop's category is remembered, so the next statement sorts itself.
                    groups.forEach { g ->
                        val c = change[g.ids.first()] ?: return@forEach
                        val generic = setOf("atheer", "est", "company", "trading", "tradin", "store", "stor", "retail", "shop", "market", "abdul", "abdullah", "mohammed", "muhammad", "ahmed", "alsahel")
                        val words = Parser.learnWords(g.name).filter { it !in generic }.take(3)
                        if (words.isNotEmpty()) store.learn(words, c, g.name)
                    }
                    Parser.learned = store.loadLearned()
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        val res = snackbar.showSnackbar("✓ Sorted ${change.size} expenses", actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Short)
                        if (res == SnackbarResult.ActionPerformed) save(before)
                    }
                }, onCancel = { recat = null })
            }
            splitAsk?.let { p ->
                SplitAskDialog(
                    understoodLine(p.bill, currency), p.missing,
                    onAnswer = { answerSplit(it) },
                    onMic = { startVoice() },
                    onCancel = { splitAsk = null }
                )
            }
            askWho?.let { u ->
                WhoDialog(u.nameWord ?: "", u.choices, onPick = { chosen ->
                    askWho = null
                    val word = u.nameWord ?: ""
                    if (chosen != null && word.isNotBlank()) {
                        store.addWordFix("@$word", chosen)
                        wordFixes = store.loadWordFixes()
                    }
                    val name = chosen ?: word.replaceFirstChar { it.uppercase() }
                    val text = u.text.split(" ").joinToString(" ") { if (it == word) name else it }
                    act(Understand.Result(u.kind, text, chosen, emptyList(), word, u.clock, u.fixes))
                }, onCancel = { askWho = null })
            }
            // The account opens over the list, so going back returns to the same place in the list.
            if (acct != null) {
                Box(
                    Modifier.fillMaxSize().pageGround()
                        .pointerInput(Unit) { detectTapGestures { } }
                ) {
                    // Comes before the khata's own Back, which would otherwise step the khata underneath.
                    BackHandler { account = null }
                    CompositionLocalProvider(LocalAccountOpener provides null) {
                        AccountScreen(
                            key = acct, entries = entries, currency = currency,
                            onBack = { account = null }, onEdit = { editing = it }, onNew = { trade = it }
                        )
                    }
                }
            }
        }
    }
    }

    // Ask about anything the parser did not understand, one at a time.
    val ask = pending.firstOrNull()
    if (ask != null && editing == null && !adding && moreFor == null) {
        AskDialog(
            entry = ask,
            currency = currency,
            onPick = { picked ->
                val e = picked.copy(note = Parser.cleanNote(picked.note, picked.person).ifBlank { picked.item })
                save(listOf(e) + entries)
                pending = pending.drop(1)
                toast("✓ Saved: " + entryTitle(e) + " " + fmt(e.amount))
            },
            onMore = {
                pending = pending.drop(1)
                editing = null
                moreFor = ask
            },
            onSkip = { pending = pending.drop(1); toast("Skipped") }
        )
    }

    // "More options" from the quick question opens the full form.
    moreFor?.let { m ->
        FormPopup(onDismiss = { moreFor = null }) {
            EntryForm(
                initial = m,
                title = "What is this?",
                question = "You said: \"${m.note}\"",
                askType = true,
                currency = currency,
                all = entries,
                saveLabel = "Save",
                onSave = { e ->
                    learnFrom(null, e)
                    save(listOf(e) + entries)
                    moreFor = null
                    toast("✓ Saved")
                },
                onDelete = null,
                onCancel = { moreFor = null }
            )
        }
    }

    if (searching) {
        var q by remember { mutableStateOf("") }
        fun go() {
            val t = q.trim()
            if (t.isNotEmpty()) {
                searching = false
                people = null
                results = t to false
            }
        }
        FormPopup(onDismiss = { searching = false }) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Search", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = q, onValueChange = { q = it },
                    placeholder = { Text("Search by name, item or category") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true, shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { go() }),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { searching = false }, shape = RoundedCornerShape(14.dp)) { Text("Cancel") }
                    Button(
                        onClick = { go() }, enabled = q.isNotBlank(),
                        shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)
                    ) { Text("Search") }
                }
            }
        }
    }

    // A new version, found only when the person checks (side menu › Version); Back or a tap outside closes it until
    // the download starts.
    newVersion?.let { info ->
        Dialog(
            onDismissRequest = { if (progress < 0) newVersion = null },
            properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false)
        ) {
            // Compact: icon and title on one row, then either the button or a slim progress line in its place.
            Surface(
                shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 12.dp,
                modifier = Modifier.fillMaxWidth(0.86f)
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Filled.ArrowUpward, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Update to 1.${info.version}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("Your entries stay safe", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    updateMsg?.let { Text(it, fontSize = 12.sp, color = RedSpend, lineHeight = 16.sp) }
                    if (progress >= 0) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(
                                progress = { progress / 100f },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                            Row {
                                Text("Downloading…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                Text("$progress%", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else {
                        Button(
                            onClick = { startUpdate() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        ) { Text("Update now", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }

    if (reviewing) {
        FormPopup(onDismiss = { reviewing = false }) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Bank payments", fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { reviewing = false }) { Text("Close") }
                }
                if (suggestions.isEmpty()) {
                    Text("All done. New payments will show up here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    suggestions.forEach { e ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CatBubble(e.category, 38.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.note, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(
                                    entryTitle(e) + " · " + dayLabel(e.date) + " " + timeLabel(e.date),
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                                )
                                Text(moneyA(currency, e.amount, prefix(e.type)), color = signColor(e.type), fontWeight = FontWeight.Bold)
                            }
                            IconButton(onClick = { dropSuggestions(setOf(e.id)) }) {
                                Text("✕", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 18.sp)
                            }
                            IconButton(onClick = {
                                save(listOf(e.copy(id = "e" + System.nanoTime())) + entries)
                                dropSuggestions(setOf(e.id))
                                toast("✓ Added " + fmt(e.amount))
                            }) { Text("✓", color = GreenIn, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
                if (suggestions.size > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { dropSuggestions(suggestions.map { it.id }.toSet()) },
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Ignore all") }
                        Button(
                            onClick = {
                                val n = suggestions.size
                                save(suggestions.mapIndexed { i, e -> e.copy(id = "e" + System.nanoTime() + i) } + entries)
                                dropSuggestions(suggestions.map { it.id }.toSet())
                                toast("✓ Added $n payments")
                                reviewing = false
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("Add all ${suggestions.size}") }
                    }
                }
            }
        }
    }

    confirm?.let { (msg, ids) ->
        AppAlert(
            onDismissRequest = { confirm = null; afterTrash = null },
            title = { Text("Are you sure?") },
            text = { Text(msg) },
            confirmButton = {
                Button(
                    onClick = {
                        confirm = null
                        moveToTrash(ids)
                        afterTrash?.invoke(); afterTrash = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RedSpend)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirm = null; afterTrash = null }) { Text("Cancel") } }
        )
    }

    trade?.let { t ->
        FormPopup(onDismiss = { trade = null }) {
            EntryForm(
                initial = t,
                title = when {
                    t.person.isNotBlank() -> t.person
                    t.type == Type.SALE -> "Sold " + t.item
                    t.type == Type.PURCHASE -> "Bought " + t.item
                    t.type == Type.DIYA -> "New party entry"
                    else -> "New entry"
                },
                question = null,
                askType = false,
                currency = currency,
                all = entries,
                saveLabel = "Save",
                onSave = { e ->
                    save(listOf(e) + entries)
                    trade = null
                    lastAdded = listOf(e.id)
                    toast("✓ Saved")
                    // Fixed on the confirm card: learn it, so the same words are understood right next time.
                    editFrom?.let { (before, said) ->
                        editFrom = null
                        if (before.id == e.id && (before.item != e.item || before.category != e.category)) {
                            learnFrom(before, e.copy(note = said))
                            val old = before.item.lowercase()
                            val new = e.item.trim()
                            if (new.isNotBlank() && ' ' !in new) {
                                said.lowercase().split(Regex("[^\\p{L}]+"))
                                    .filter { w -> w.length >= 3 && (w == old || Normalizer.similarity(w, old) >= 0.8) }
                                    .forEach { w -> store.addWordFix(w, new.lowercase()) }
                                wordFixes = store.loadWordFixes()
                            }
                        }
                    }
                },
                onDelete = null,
                onCancel = { trade = null; editFrom = null }
            )
        }
    }

    editing?.let { e ->
        EditSheet(e, entries, onDismiss = { editing = null }, onDelete = { editing = null; moveToTrash(setOf(e.id)) }) { changed ->
            learnFrom(e, changed)
            save(entries.map { if (it.id == changed.id) changed else it })
            editing = null
            toast("✓ Saved")
        }
    }

    if (adding) {
        val fresh = remember { blankEntry() }
        var quick by remember { mutableStateOf("") }
        FormPopup(onDismiss = { adding = false }) {
            EntryForm(
                initial = fresh,
                title = "Add manually",
                question = null,
                askType = false,
                currency = currency,
                all = entries,
                saveLabel = "Save entry",
                onSave = { e ->
                    save(listOf(e) + entries)
                    adding = false
                    toast("✓ Added")
                },
                onDelete = null,
                onCancel = { adding = false },
                header = {
                    Text("Quick add", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = quick, onValueChange = { quick = it },
                            placeholder = { Text("Type like you speak: petrol 50") },
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = {
                            val q = quick
                            quick = ""
                            adding = false
                            handleText(q)
                        }, enabled = quick.isNotBlank()) { Text("Add") }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                }
            )
        }
    }
}
