@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.bolkhata.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Khata look: orange-red header, a white summary card over it, pill buttons above the chat bar, and four tabs
// (Parties, Cash book, Expense, Income) next to Home. Every number comes from the saved entries.

private val Ember = Color(0xFFE3342F)
/** Colour at the top of the orange header, also used for the status bar. */
internal val EmberTop = Color(0xFFF0572E)
/** The theme's glass look behind white text (headers, big buttons). */
@Composable
internal fun glassBand(): Modifier {
    val colors = glassColors(LocalHeader.current)
    return Modifier.drawBehind { drawGlass(colors, size.height) }
}

/** Money that left your hand. A sale or purchase on credit with a party moves no cash. */
fun cashOut(e: Entry) = when (e.type) {
    Type.KHARCHA, Type.DIYA, Type.WAPIS_DIYA, Type.TRANSFER_OUT -> true
    // Goods made here moved no cash: they are stock, not a payment.
    Type.PURCHASE -> (e.paid || e.person.isBlank()) && !isMade(e)
    else -> false
}

/** Money that came into your hand. */
fun cashIn(e: Entry) = when (e.type) {
    Type.AAMDANI, Type.LIYA, Type.WAPIS_MILA, Type.TRANSFER_IN -> true
    Type.SALE -> e.paid || e.person.isBlank()
    else -> false
}

/** The tabs shown in the bottom bar, in order. */
val KHATA_TABS = listOf(Tab.CHAT, Tab.CASHBOOK, Tab.PARTIES, Tab.EXPENSE, Tab.INCOME)

@Composable
fun KhataNav(tab: Tab, onTab: (Tab) -> Unit) {
    // No shadow: it joins the white chat strip above into one bottom panel.
    Surface(Modifier.solidCard(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface) {
        // The open tab has a light pill behind its picture: red in the light theme; soft blue in the dark (red is for money out there).
        val glow = LocalLook.current?.glow == true
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(58.dp)) {
            KHATA_TABS.forEach { t ->
                val (label, icon) = navItem(t)
                val on = t == tab
                val tint = if (on) (if (glow) Color(0xFF8FB8FF) else Ember) else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.weight(1f).fillMaxHeight().clickable { onTab(t) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Text(icon, fontSize = 19.sp, modifier = if (on) Modifier.clip(RoundedCornerShape(12.dp)).background(if (glow) Color(0x298FB8FF) else Ember.copy(alpha = 0.12f)).padding(horizontal = 14.dp) else Modifier)
                    Text(label, fontSize = 10.sp, color = tint, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
    }
}

/** Each tab's name and its picture (as in the mock-up). */
private fun navItem(t: Tab): Pair<String, String> = when (t) {
    Tab.CASHBOOK -> "Cashbook" to "📒"
    Tab.PARTIES -> "Party" to "👥"
    Tab.EXPENSE -> "Expense" to "🧾"
    Tab.INCOME -> "Income" to "💵"
    else -> "Chat" to "💬"
}

/** A glass header behind white text (Reports, To give / To get): the icon's look in the theme's colours. */
@Composable
internal fun GlassHeader(modifier: Modifier) {
    val colors = glassColors(LocalHeader.current)
    Canvas(modifier) { drawGlass(colors, size.height) }
}

/**
 * The header every khata screen shares: the theme's band (none for Clean) from the status bar down to the middle of
 * the search box below, the business pill (or a back arrow and title on inner pages), and the summary card on it.
 */
@Composable
private fun KhataTop(
    title: String, subtitle: String, onMenu: () -> Unit, back: Boolean = false,
    business: String? = null, onPdf: (() -> Unit)? = null, card: @Composable () -> Unit
) {
    val theme = LocalHeader.current
    val banded = theme.name != "Clean"
    val ink = if (banded) theme.on else MaterialTheme.colorScheme.onSurface
    // The theme band runs from the top of the screen to the middle of the summary card.
    var cardH by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxWidth()
        .then(if (banded) Modifier.drawBehind { drawBand(theme, size.height - cardH / 2f) } else Modifier)) {
        Column(Modifier.statusBarsPadding().padding(horizontal = 12.dp)) {
            if (business != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { BusinessPill(business, onMenu) }
                TopActions(ink) { close -> onPdf?.let { pdf -> TopMenuItem(Icons.Outlined.PictureAsPdf, "Export PDF") { close(); pdf() } } }
            } else
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onMenu) {
                    Icon(if (back) Icons.AutoMirrored.Filled.ArrowBack else Icons.Filled.Menu, contentDescription = if (back) "Back" else "Menu", tint = ink)
                }
                if (title.isNotEmpty()) Column {
                    Text(title, color = ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotEmpty()) Text(subtitle, color = if (banded) ink.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.onSizeChanged { cardH = it.height }) { card() }
        }
    }
}

/**
 * The fixed top of a khata tab: the head with its card, then search and chips. It stays put; only the list under it
 * scrolls, and the page colour behind it keeps rows from showing through.
 */
@Composable
private fun TabHead(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().pageGround().padding(bottom = 4.dp), content = content)

/**
 * The theme band in the app icon's glass look, no line along its bottom; [alpha] a little see-through (as the mock),
 * so the page, or on Chat the blurred messages under it, shows faintly.
 */
internal fun DrawScope.drawBand(theme: HeaderTheme, h: Float, alpha: Float = 0.85f) {
    drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, h), androidx.compose.ui.graphics.Paint().apply { this.alpha = alpha })
    drawGlass(bandColors(theme), h)
    drawContext.canvas.restore()
}

/** White pill at the top: the glossy app logo and the open business; a tap opens the side menu (businesses and settings). */
@Composable
internal fun BusinessPill(name: String, onMenu: () -> Unit) {
    // In the dark theme it is glass like the 🌐 pill beside it.
    val dark = LocalLook.current != null
    Row(
        Modifier.padding(top = 12.dp).then(if (dark) Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surface)
            else Modifier.lift(1.dp, CircleShape).clip(CircleShape).background(Color.White))
            // As the mock: the logo 12 dp in from the pill's round end (6 padding + 6 margin), not hard against it.
            .clickable(onClickLabel = "Menu") { onMenu() }.padding(start = 12.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlassLogo(24.dp)
        Spacer(Modifier.width(6.dp))
        Text(name, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (dark) MaterialTheme.colorScheme.onSurface else Color(0xFF1C1917),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp))
    }
}

/** An amount with the currency small and grey after it (fits its space like [FitText]). */
@Composable
private fun MoneyText(value: String, size: TextUnit, weight: FontWeight, color: Color, modifier: Modifier = Modifier) {
    val cur = LocalCurrency.current
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        FitText(value, size, weight, color, Modifier.weight(1f, fill = false))
        if (cur.isNotBlank() && value.isNotBlank()) Text(cur, fontSize = size * 0.58f, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 2.dp, bottom = 1.dp))
    }
}

/** A small grey heading over a list (WORK DONE, PEOPLE…). */
@Composable
private fun SectionLabel(text: String) =
    Text(text, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 14.dp, top = 14.dp, bottom = 2.dp))

/** White card with two figures side by side and a small link at the end. */
@Composable
private fun SumCard(
    a: Triple<String, String, Color>, b: Triple<String, String, Color>?, link: String, onLink: () -> Unit,
    /** A third figure (Expense: To pay), shown after the second. */
    c: Triple<String, String, Color>? = null,
    /** Which figures (0, 1, 2) are counts, shown without the currency. */
    plain: Set<Int> = emptySet()
) {
    // As the mock: 2 dp wider than the space on each side, corners 16, the figures 14 and their words 10.
    Surface(
        modifier = Modifier.layout { m, k ->
            val extra = 2.dp.roundToPx()
            val p = m.measure(k.copy(minWidth = k.minWidth + extra * 2, maxWidth = k.maxWidth + extra * 2))
            layout(p.width - extra * 2, p.height) { p.place(-extra, 0) }
        },
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp
    ) {
        // In the dark theme solid (nothing behind shows through), lighter at the top, its edge light at the top fading down.
        val deep = LocalLook.current?.glow == true
        Row(Modifier.then(if (deep) Modifier.background(Color(0xFF222A3E)).background(Brush.verticalGradient(listOf(Color(0x1AFFFFFF), Color(0x05FFFFFF))))
            .border(0.5.dp, Brush.verticalGradient(listOf(Color(0x1FFFFFFF), Color(0x08FFFFFF))), RoundedCornerShape(16.dp)) else Modifier.solidCard())
            .fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            listOfNotNull(a, b, c).forEachIndexed { i, (value, label, color) ->
                if (i > 0) VerticalDivider(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (i in plain) FitText(value, 14.sp, FontWeight.ExtraBold, color, Modifier.padding(horizontal = 4.dp))
                    else MoneyText(value, 14.sp, FontWeight.ExtraBold, color, Modifier.padding(horizontal = 4.dp))
                    Text(label, fontSize = 10.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (link.isNotEmpty()) VerticalDivider(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant)
            // One line, as the mock: a short link ("Report ›") sits in 64 dp, a longer one ("↺ Restore all") takes its own width.
            if (link.isNotEmpty()) Text(
                link, color = Ember, fontSize = 10.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1, softWrap = false,
                modifier = Modifier.widthIn(min = 64.dp).clickable { onLink() }.padding(start = 6.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)
            )
        }
    }
}

/** A search box with an optional count shown as its hint. */
@Composable
private fun SearchBox(q: String, hint: String, onChange: (String) -> Unit) {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp).fillMaxWidth()
            .fieldEdge(RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = sub, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (q.isEmpty()) Text(hint, color = sub, fontSize = 12.sp)
            BasicTextField(
                q, onChange, singleLine = true, modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(Ember)
            )
        }
    }
}

/** Small filter chip (All / Receivable / Payable). */
@Composable
internal fun SmallChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.clip(CircleShape).background(if (on) Ember else MaterialTheme.colorScheme.surface)
            .border(1.dp, if (on) Ember else MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .clickable { onClick() }.padding(horizontal = 11.dp, vertical = 6.dp)
    )
}

internal fun plusMinus(v: Double) = (if (v > 0.005) "+" else if (v < -0.005) "−" else "") + fmt(kotlin.math.abs(v))

/** Shown when a list has nothing to show. */
private fun LazyListScope.emptyNote(text: String) = item {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp))
}

/** Shape of a row inside a white sheet (each row casts a soft shadow so the sheet looks raised): the last row rounds the bottom. */
private fun sheetShape(last: Boolean) = if (last) RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp) else RoundedCornerShape(0.dp)

// ---------------------------------------------------------------- Cash book and party khata

private val shortDay = SimpleDateFormat("d MMM", Locale.US)
private val monthFmt = SimpleDateFormat("MMM yyyy", Locale.US)

private fun title(e: Entry) = e.person.ifBlank { e.item.ifBlank { e.category.label } }

/** The name khata an expense sits in under its category (Muhammad Bin Saeed, Bank fee…), as a lowercase key. */
internal fun nameKey(e: Entry) = title(e).trim().lowercase()
private fun monthKey(ms: Long): Int = cal(ms).let { it.get(Calendar.YEAR) * 12 + it.get(Calendar.MONTH) }

/** Months that have entries, newest first, as (key, a date in that month). [newest] must be sorted newest first. */
private fun monthsOf(newest: List<Entry>) = newest.distinctBy { monthKey(it.date) }.map { monthKey(it.date) to it.date }

/** The "All" month chip: every month listed together. */
private const val ALL_MONTHS = -1
private fun inMonth(ms: Long, month: Int) = month == ALL_MONTHS || monthKey(ms) == month
private fun monthLabel(months: List<Pair<Int, Long>>, month: Int) =
    if (month == ALL_MONTHS) "All" else months.firstOrNull { it.first == month }?.let { monthFmt.format(Date(it.second)) }

/** Month chips; only one month is listed at a time so the page stays short. */
@Composable
private fun MonthChips(months: List<Pair<Int, Long>>, current: Int, onPick: (Int) -> Unit) {
    // No background of its own: the header behind it already has one, and a fill here would cut the card's shadow above.
    LazyRow(
        Modifier.fillMaxWidth(),
        // 10 above (from the card or the search) and 10 to the list (the head's 4 and the first row's 6), as everywhere.
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(key = ALL_MONTHS) { SmallChip("All", current == ALL_MONTHS) { onPick(ALL_MONTHS) } }
        items(months, key = { it.first }) { (k, ms) -> SmallChip(monthFmt.format(Date(ms)), k == current) { onPick(k) } }
    }
}

private fun yearOf(ms: Long) = cal(ms).get(Calendar.YEAR)
private fun monthName(key: Int): String = monthFmt.format(Calendar.getInstance().apply { clear(); set(key / 12, key % 12, 1) }.time)

/** What the chips pick: everything, one year, one month (its [monthKey]) or the days [from]..[to]. Kept as text in saved state. */
internal data class Period(val year: Int = 0, val month: Int = ALL_MONTHS, val from: Long = 0L, val to: Long = 0L) {
    fun has(ms: Long): Boolean = when {
        from > 0 -> ms >= from && ms < to + 86_400_000L
        month != ALL_MONTHS -> monthKey(ms) == month
        year > 0 -> yearOf(ms) == year
        else -> true
    }

    /** "Nov 2026", "2026", "1 Oct – 15 Nov" or "All time". */
    fun label(): String = when {
        from > 0 -> shortDay.format(Date(from)) + " – " + shortDay.format(Date(to))
        month != ALL_MONTHS -> monthName(month)
        year > 0 -> year.toString()
        else -> "All time"
    }

    fun encode() = "$year|$month|$from|$to"

    companion object {
        fun decode(s: String): Period? = s.split('|').takeIf { it.size == 4 }?.let { Period(it[0].toInt(), it[1].toInt(), it[2].toLong(), it[3].toLong()) }
        /** The newest month with entries, or All when there are none. [newest] is sorted newest first. */
        fun newestMonth(newest: List<Entry>) = Period(month = newest.firstOrNull()?.let { monthKey(it.date) } ?: ALL_MONTHS)
    }
}

/**
 * The period chips: "All ▾" (or the year or the dates picked) opens a list of All, every year that has entries and
 * Dates…; after it come that year's months. [newest] is sorted newest first.
 */
@Composable
internal fun PeriodChips(newest: List<Entry>, period: Period, onPick: (Period) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var dates by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    val years = remember(newest) { newest.map { yearOf(it.date) }.distinct() }
    val year = period.year.takeIf { it > 0 } ?: years.firstOrNull() ?: yearOf(System.currentTimeMillis())
    val months = remember(newest, year) { monthsOf(newest.filter { yearOf(it.date) == year }) }
    val first = (if (period.from > 0) period.label() else if (period.year > 0) period.year.toString() else "All") + " ▾"
    // No background of its own: the header behind it already has one, and a fill here would cut the card's shadow above.
    // Opens with the picked month in view (the chip before it first), also after coming back from a page inside.
    val row = rememberLazyListState(initialFirstVisibleItemIndex = months.indexOfFirst { it.first == period.month }.coerceAtLeast(0))
    LazyRow(
        Modifier.fillMaxWidth(), state = row,
        // 10 above (from the card or the search) and 10 to the list (the head's 4 and the first row's 6), as everywhere.
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(key = "first") {
            Box {
                SmallChip(first, period.month == ALL_MONTHS) { open = true }
                // A small white card right under the chip (as in the mock-up), not the plain system menu.
                if (open) androidx.compose.ui.window.Popup(
                    offset = androidx.compose.ui.unit.IntOffset(0, with(androidx.compose.ui.platform.LocalDensity.current) { 36.dp.roundToPx() }),
                    onDismissRequest = { open = false },
                    properties = androidx.compose.ui.window.PopupProperties(focusable = true)
                ) {
                    val shape = RoundedCornerShape(12.dp)
                    Column(
                        Modifier.widthIn(min = 110.dp).lift(8.dp, shape).clip(shape).solidCard()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape).padding(vertical = 4.dp)
                    ) {
                        (listOf("All") + years.map { it.toString() } + "Dates…").forEach { v ->
                            val on = when (v) { "All" -> period.year == 0 && period.from == 0L; "Dates…" -> period.from > 0; else -> period.year.toString() == v && period.from == 0L }
                            Text(
                                v, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                color = if (on) Ember else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.widthIn(min = 110.dp).clickable {
                                    open = false
                                    when (v) {
                                        "All" -> onPick(Period())
                                        "Dates…" -> {
                                            val today = cal(System.currentTimeMillis()).apply {
                                                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                                            }.timeInMillis
                                            dates = (if (period.from > 0) period.from else today - 30 * 86_400_000L) to (if (period.from > 0) period.to else today)
                                        }
                                        else -> onPick(Period(year = v.toInt()))
                                    }
                                }.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }
        items(months, key = { it.first }) { (k, ms) -> SmallChip(monthFmt.format(Date(ms)), k == period.month) { onPick(Period(year = period.year, month = k)) } }
    }
    dates?.let { (f0, t0) ->
        val context = androidx.compose.ui.platform.LocalContext.current
        var from by remember { mutableLongStateOf(f0) }
        var to by remember { mutableLongStateOf(t0) }
        fun pickDay(ms: Long, set: (Long) -> Unit) {
            val c = cal(ms)
            android.app.DatePickerDialog(context, { _, y, m, d -> set(cal(ms).apply { set(y, m, d) }.timeInMillis) },
                c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
        }
        AppPopup("Show dates", "Show", onDismiss = { dates = null }, onAction = { dates = null; onPick(Period(from = minOf(from, to), to = maxOf(from, to))) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickBox(sheetDay.format(Date(from)), Modifier.weight(1f)) { pickDay(from) { from = it } }
                PickBox(sheetDay.format(Date(to)), Modifier.weight(1f)) { pickDay(to) { to = it } }
            }
        }
    }
}

// ---------------------------------------------------------------- the ledger page (Cash book, party khata, Expense / Income)

/** Money out, money in, or a plain figure (quantity, profit) with no colour of its own. */
internal enum class LKind { OUT, IN, PLAIN }

/** One amount column: its title, the month's total shown under it, and whether it is money out or in. */
internal class LCol(val label: String, val total: String, val kind: LKind)

/** One line: title, time and note, and one amount per column (0 = empty cell). */
internal class LRow(
    val key: String, val date: Long, val title: String, val note: String, val amounts: List<Double>, val entry: Entry? = null,
    /** The khata the entry sits in (party or category), shown small after the time; blank to leave it out. */
    val khata: String = "", val onClick: () -> Unit
)

private val clockFmt = SimpleDateFormat("h:mma", Locale.US)
private val dayLineFmt = SimpleDateFormat("EEE, d MMM yyyy", Locale.US)
/** Blue of the small khata name in ledger rows: red and green stay for money. */
private val KhataBlue = Color(0xFF0369A1)
private val Faint = Color(0x14786C6C)
/** The ledger card's lines between entries (and under the last): light theme a warm grey; dark theme a shade darker than the rows, so they stay apart without breaking from the card. */
private val Rule: Color @Composable get() = if (LocalLook.current != null) Color(0xFF2A3040) else Color(0x33786C6C)
/** The ledger's column lines (between the name and the amounts): much lighter than [Rule], just there. */
/** The ledger's dotted lines, as on a receipt (between entries, along the date strips): faint warm grey; dark theme faint white. */
private val Dots: Color @Composable get() = if (LocalLook.current != null) Color(0x1AFFFFFF) else Color(0x2E786C6C)

/** A row of small round dots across the width at [y], 3.2 dp apart, soft-edged, as a receipt's dotted line. */
private fun DrawScope.dots(color: Color, y: Float) {
    val step = 3.2.dp.toPx()
    val r = 0.6.dp.toPx()
    var x = step / 2
    while (x < size.width) { drawCircle(color, r, Offset(x, y)); x += step }
}

/** A dotted line between two entries, on the card's white, as wide as the rows. */
@Composable
private fun DotLine() {
    val c = Dots
    Canvas(Modifier.padding(horizontal = 10.dp).fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.surface)) { dots(c, size.height / 2) }
}
private val ColumnRule: Color @Composable get() = if (LocalLook.current != null) Color(0x12FFFFFF) else Color(0x12786C6C)



/** The day strip in ledgers: the light grey-blue of a phone keyboard (dark: a deep slate). */
private val DayStrip: Color
    @Composable @ReadOnlyComposable get() = LocalLook.current?.let { Color(it.day) } ?: Color(0xFFEEF1F8)
/** Colour of an entry's own amount: plain text ink (dark grey, light in dark mode), so red / green stay for the totals. */
private val AmountInk: Color
    @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)

private fun colW(cols: List<LCol>) = 68.dp
/** Wider columns for Parties and Stock: "Receivable", quantities with units and big totals must fit. */
private val WideColW = 74.dp
private fun entryCount(n: Int) = if (n == 0) "No entries" else if (n == 1) "1 entry" else "$n entries"

/** Ledger text uses the font's own line height, not the theme's tall one, so lines stay compact. */
@Composable
private fun Tight(content: @Composable () -> Unit) =
    ProvideTextStyle(LocalTextStyle.current.copy(lineHeight = TextUnit.Unspecified), content)
private fun kindColor(k: LKind) = when (k) { LKind.OUT -> RedSpend; LKind.IN -> GreenIn; LKind.PLAIN -> Color(0xFF78716C) }
/** − for money out, + for money in; empty when there is nothing. */
private fun signed(k: LKind, v: Double) = if (v == 0.0) "" else (when (k) { LKind.OUT -> "−"; LKind.IN -> "+"; LKind.PLAIN -> "" }) + fmt(v)

/**
 * A white ledger sheet: the head line (month and entry count, then each column's name with its total), and for every
 * day a slim line (soft red fading to white) with that day's totals, then one small
 * line per entry. Lines are faint grey; amounts sit in the middle of their column.
 */
internal fun LazyListScope.ledger(
    title: String, cols: List<LCol>, rows: List<LRow>, keyPrefix: String = "", cards: Boolean = true, onHold: (() -> Unit)? = null,
    cash: Boolean = false
) {
    item(key = keyPrefix + "lh") { LedgerHead(title, entryCount(rows.size), cols, rows.isEmpty(), ids = rows.mapNotNull { it.entry?.id }, onHold = onHold) }
    if (rows.isEmpty()) item(key = keyPrefix + "empty") { EmptyHint() }
    // Each day's rows, found in one pass (filtering the whole list for every day made long lists slow).
    val byDay = rows.groupBy { dayNumber(it.date) }
    var days = 0
    val ads = if (cash) cashAds(rows.map { it.date }) else emptyMap()
    rows.forEachIndexed { i, r ->
        // The Cashbook: a small picture right after the 5th entry (seen on the first screen), then between two days a wide
        // video (192 × 120) after 12, and every 12 a picture and a video by turns.
        ads[i]?.let { n ->
            item(key = keyPrefix + "ad" + n, contentType = "ad") { NativeAdCard(cashAdPlace(title, n), Modifier.padding(horizontal = 10.dp), big = n % 2 == 0, round = false, small = n % 2 == 1) }
        }
        if (i == 0 || !sameDay(rows[i - 1].date, r.date)) {
            // Other ledgers (inside an account, opened for a quick look): one slim picture after the 3rd day.
            if (!cash && days == 3) {
                item(key = keyPrefix + "ad3", contentType = "ad") { NativeAdCard("ledger-$keyPrefix$title-3", Modifier.padding(horizontal = 10.dp), round = false, small = true) }
            }
            days++
            val day = byDay[dayNumber(r.date)].orEmpty()
            item(key = keyPrefix + "d" + r.key) { DayLine(r.date, cols, day) }
        }
        // As cards, each day is one card: its day line and entries, the last entry closing it. An entry with an ad right
        // under it keeps its line (also at a day's end), so every ad has the entries' line above it as well as under it.
        val last = i == rows.lastIndex || (cards && !sameDay(rows[i + 1].date, r.date) && (i + 1) !in ads)
        // An ad inside a day (not before its date strip) has the entries' line under it too: on the entry that follows.
        val underAd = i in ads && i > 0 && sameDay(rows[i - 1].date, r.date)
        item(key = keyPrefix + r.key) { LedgerRow(r, cols, last, cards, end = i == rows.lastIndex, top = underAd) }
    }
}

/**
 * Where the Cashbook's ads go, for entries by [dates] (newest first): row index → its turn (1, 2, …), the ad going just
 * above that row. The first (a small picture) comes right after the 5th entry, whatever its day, so the first screen has
 * one; the others sit between two days: the second (a video) once 12 or more entries are above it, then each 12 or more
 * after the last. Odd turns are a picture, even ones a video.
 */
internal fun cashAds(dates: List<Long>): Map<Int, Int> {
    val at = mutableMapOf<Int, Int>()
    var since = 0
    dates.forEachIndexed { i, d ->
        val first = at.isEmpty()
        if (i > 0 && since >= (when (at.size) { 0 -> 5; 1 -> 7; else -> 12 }) && (first || !sameDay(dates[i - 1], d))) { at[i] = at.size + 1; since = 0 }
        since++
    }
    return at
}

/** The Cashbook ad's place (see [Ads.native]): one per month list and turn. */
internal fun cashAdPlace(list: String, n: Int) = "ledger-$list-$n"

/** What an empty list shows instead of a blank page: the app logo and how to add the first entry. */
@Composable
private fun EmptyHint() {
    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        GlassLogo(44.dp)
        Spacer(Modifier.height(10.dp))
        Text("No entries here yet", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text("Add one inside an account, or say it in the chat.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
/** [onHold]: a long press on the head opens the khata menu (move all its entries). */
private fun LedgerHead(
    title: String, count: String, cols: List<LCol>, empty: Boolean, w: Dp = colW(cols), ids: List<String> = emptyList(), onHold: (() -> Unit)? = null
) = Tight {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    val sel = LocalSelection.current
    Row(
        Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp).fillMaxWidth().height(IntrinsicSize.Min)
            .then(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = if (empty) 14.dp else 0.dp, bottomEnd = if (empty) 14.dp else 0.dp).let { Modifier.clip(it) })
            .background(MaterialTheme.colorScheme.surface)
            .then(if (onHold != null) Modifier.combinedClickable(onLongClick = onHold) {} else Modifier)
    ) {
        Column(Modifier.weight(1f).padding(start = 12.dp, top = 7.dp, bottom = 7.dp), verticalArrangement = Arrangement.Center) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            Text(count, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = sub)
        }
        // While picking entries: "All" picks (or drops) every entry of this ledger.
        if (sel?.active == true && ids.isNotEmpty()) {
            val all = ids.all { it in sel.ids }
            Text(
                if (all) "None" else "All", color = Ember, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.CenterVertically).clip(CircleShape)
                    .clickable { if (all) sel.ids.removeAll(ids) else ids.filterNot { it in sel.ids }.forEach { sel.ids.add(it) } }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
        cols.forEach { c ->
            VerticalDivider(Modifier.fillMaxHeight(), color = ColumnRule)
            // Column name, with the month's total right under it.
            Column(
                Modifier.width(w).fillMaxHeight().padding(horizontal = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
            ) {
                Text(c.label.uppercase() + LocalCurrency.current.let { if (it.isBlank() || c.label.isBlank()) "" else " · $it" },
                    fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, maxLines = 1, color = sub)
                FitText(c.total, 13.sp, FontWeight.ExtraBold, kindColor(c.kind), Modifier.padding(horizontal = 3.dp))
            }
        }
    }
}

/** The slim line above each day: the day's name and its totals in their columns. */
@Composable
private fun DayLine(date: Long, cols: List<LCol>, day: List<LRow>) = Tight {
    val w = colW(cols)
    val totals = cols.indices.map { k -> day.sumOf { it.amounts.getOrElse(k) { 0.0 } } }
    // One light keyboard-grey strip for the whole day: date, then the day's totals in their colours (no + / −). It reaches
    // 1 dp past the entries on each side alike, as a band; the ends rounded a little and shining, fading inward, so they
    // look curved like a road's edge. No line along it: its own colour sets the day apart.
    val shine = if (LocalLook.current != null) Color(0x14FFFFFF) else Color(0x73FFFFFF)
    val shape = RoundedCornerShape(1.5.dp)
    Row(
        Modifier.padding(horizontal = 9.dp).fillMaxWidth().height(IntrinsicSize.Min).clip(shape).background(DayStrip).drawWithContent {
            val g = 9.dp.toPx()
            drawRect(Brush.horizontalGradient(listOf(shine, Color.Transparent), 0f, g), Offset.Zero, Size(g, size.height))
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, shine), size.width - g, size.width), Offset(size.width - g, 0f), Size(g, size.height))
            drawContent()
        }.padding(horizontal = 1.dp)   // its words and totals stay over the entries' columns
    ) {
        Text(dayLineFmt.format(Date(date)), fontSize = 11.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).padding(start = 12.dp, top = 4.dp, bottom = 4.dp))
        cols.forEachIndexed { k, c ->
            Box(Modifier.width(w).fillMaxHeight(), contentAlignment = Alignment.Center) {
                FitText(if (totals[k] == 0.0) "" else fmt(totals[k]), 12.sp, FontWeight.ExtraBold, kindColor(c.kind), Modifier.padding(horizontal = 3.dp))
            }
        }
    }
}

/** One entry line; as a [card] it is part of its day's flat square card (no shadow, so the day's last line has no raised edge), [last] closing that card. */
@Composable
private fun LedgerRow(r: LRow, cols: List<LCol>, last: Boolean, card: Boolean = false, end: Boolean = false, top: Boolean = false) = Tight {
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    val w = colW(cols)
    val shape = if (card) RectangleShape else sheetShape(last)
    val menu = LocalEntryMenu.current
    val sel = LocalSelection.current
    val picking = sel?.active == true && r.entry != null
    val picked = picking && r.entry!!.id in sel!!.ids
    if (top) DotLine()
    Row(
        Modifier.padding(horizontal = 10.dp).fillMaxWidth().height(IntrinsicSize.Min).then(if (card) Modifier else Modifier.lift(1.dp, shape)).clip(shape)
            .background(MaterialTheme.colorScheme.surface).background(if (picked) Ember.copy(alpha = 0.12f) else Color.Transparent)
            .combinedClickable(onLongClick = r.entry?.let { e -> if (picking) ({ sel!!.toggle(e.id) }) else menu?.let { { it(e) } } }) {
                if (picking) sel!!.toggle(r.entry!!.id) else r.onClick()
            }
    ) {
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp), verticalArrangement = Arrangement.Center) {
            Text(r.title, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                buildAnnotatedString {
                    append(clockFmt.format(Date(r.date)).lowercase())
                    if (r.khata.isNotBlank() && !r.khata.equals(r.title, true)) {
                        append(" · ")
                        withStyle(SpanStyle(color = KhataBlue)) { append(r.khata) }
                    }
                    if (r.note.isNotBlank() && !r.note.equals(r.title, true)) append(" · " + r.note)
                },
                fontSize = 10.sp, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)
            )
        }
        cols.forEachIndexed { i, _ ->
            VerticalDivider(Modifier.fillMaxHeight(), color = ColumnRule)
            Box(Modifier.width(w).fillMaxHeight(), contentAlignment = Alignment.Center) {
                val v = r.amounts.getOrElse(i) { 0.0 }
                FitText(if (v == 0.0) "" else fmt(v), 12.sp, FontWeight.Bold, AmountInk, Modifier.padding(horizontal = 3.dp))
            }
        }
    }
    // On the row's own white (not the page's grey behind it), so it is as light as the column lines; the list's last
    // entry gets one too, closing the card's bottom.
    if (!last) DotLine()
    else if (end) HorizontalDivider(Modifier.padding(horizontal = 10.dp).background(MaterialTheme.colorScheme.surface), color = Rule)
}

/** The add button just above the bottom panel: a white card with a khata icon and "Entry". The form has Cash out / in. */
@Composable
private fun BoxScope.PlusButton(onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = LocalBarSpace.current + 6.dp)
            .height(46.dp).lift(2.dp, shape).clip(shape).solidCard()
            .clickable { onClick() }.padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.NoteAdd, contentDescription = null, tint = Ember, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text("Entry", color = Ember, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** Whether an ad in [state]'s list lies between [low] and [high] above the list's end: nothing may cover an ad. */
@Composable
internal fun adUnder(state: LazyListState, low: Dp, high: Dp): Boolean {
    val (lo, hi) = with(androidx.compose.ui.platform.LocalDensity.current) { low.roundToPx() to high.roundToPx() }
    val under by remember(state, lo, hi) {
        derivedStateOf {
            val end = state.layoutInfo.viewportEndOffset
            state.layoutInfo.visibleItemsInfo.any { it.contentType == "ad" && it.offset < end - lo && it.offset + it.size > end - hi }
        }
    }
    return under
}

/**
 * Small round ↑ button: hidden while the list scrolls, shown once a scrolled-down list stops, a little above the
 * Cashbook's + wherever that sits ([plus]: its bottom; null on lists without one). It steps aside while an ad is under it.
 */
@Composable
private fun BoxScope.UpButton(state: LazyListState, plus: Dp? = null) {
    val scope = rememberCoroutineScope()
    val glow = LocalLook.current?.glow == true
    val bottom = (plus ?: (LocalBarSpace.current + 8.dp)) + 62.dp
    val down by remember { derivedStateOf { state.firstVisibleItemIndex > 4 } }
    // The button's lower and upper edge above the list's end, with a little room around it.
    val clear = !adUnder(state, bottom - 6.dp, bottom + 36.dp)
    if (down && !state.isScrollInProgress && clear) Box(
        Modifier.align(Alignment.BottomEnd).padding(end = 25.dp, bottom = bottom)
            .size(30.dp).lift(2.dp, CircleShape).clip(CircleShape)
            // In the dark the same glass as the + button.
            .then(if (glow) Modifier.darkGlass(CircleShape) else Modifier.background(MaterialTheme.colorScheme.onSurface))
            .clickable { scope.launch { state.animateScrollToItem(0) } },
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Back to top", tint = if (glow) Color.White else MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.size(20.dp))
    }
}

private fun matches(e: Entry, q: String) =
    listOf(e.person, e.item, e.note, e.category.label, fmt(e.amount)).any { it.contains(q.trim(), true) }

@Composable
fun CashBookScreen(
    entries: List<Entry>, currency: String, onMenu: () -> Unit, business: String,
    onEdit: (Entry) -> Unit, onReport: () -> Unit,
    /** The accounts, for the + (who or what an entry is for), and saving a new one or the entry. */
    setup: SideSetup, onSetup: (SideSetup) -> Unit, onSave: (Entry) -> Unit
) {
    val newest = remember(entries) {
        entries.filter { cashIn(it) || cashOut(it) }.sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt })
    }
    val nowKey = monthKey(System.currentTimeMillis())
    val months = remember(newest) { monthsOf(newest) }
    var month by rememberSaveable(months.firstOrNull()?.first) { mutableIntStateOf(months.firstOrNull()?.first ?: 0) }
    // A remembered month that no longer has entries (the khata changed since) falls back to the newest month.
    if (month != ALL_MONTHS && months.none { it.first == month }) month = months.firstOrNull()?.first ?: ALL_MONTHS
    // The head follows the picked month: the cash there was at its end (today's for this month or All), and what was
    // spent in it (Expense entries, like the Expense tab).
    val past = month != ALL_MONTHS && month < nowKey
    val hand = remember(newest, month) { newest.filter { !past || monthKey(it.date) <= month }.sumOf { if (cashIn(it)) it.amount else -it.amount } }
    val spentMonth = remember(newest, month) { newest.filter { it.type == Type.KHARCHA && inMonth(it.date, month) }.sumOf { it.amount } }
    val handWord = if (past) "Cash at month end" else "Cash in hand"
    val spentWord = when (month) { ALL_MONTHS -> "Spent in all"; nowKey -> "Spent this month"; else -> "Spent in " + monthName(month) }
    var q by rememberSaveable { mutableStateOf("") }
    // A search looks through every month; otherwise only the picked month is listed.
    val list = remember(newest, month, q) { if (q.isBlank()) newest.filter { inMonth(it.date, month) } else newest.filter { matches(it, q) } }
    val state = rememberLazyListState()
    val pdf = LocalPdf.current
    val cur = LocalCurrency.current.let { if (it.isBlank()) "" else " $it" }
    var picking by remember { mutableStateOf(false) }
    val label = if (q.isNotBlank()) "Found" else monthLabel(months, month) ?: ""
    // An ad is asked of Google only when the person has scrolled to within 10 entries of it: no request goes unseen, and it
    // is in hand by the time its place comes on screen, so nothing jumps.
    val context = androidx.compose.ui.platform.LocalContext.current
    val adAt = remember(list) { cashAds(list.map { it.date }) }
    val rowOf = remember(list) { list.withIndex().associate { (i, e) -> e.id to i } }
    LaunchedEffect(adAt, label) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.maxOfOrNull { rowOf[it.key] ?: -1 } ?: -1 }.collect { seen ->
            adAt.forEach { (i, n) -> if (i <= seen + 10) Ads.native(context, cashAdPlace(label, n), small = n % 2 == 1) {} }
        }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = barSpace(56.dp))) {
            stickyHeader { TabHead {
                KhataTop("", "", onMenu, business = business, onPdf = {
                    pdf(PdfDoc("Cashbook", if (q.isNotBlank()) "Search: $q" else monthLabel(months, month) ?: "All",
                        listOf(fmt(hand) + cur to handWord, fmt(spentMonth) + cur to spentWord),
                        listOf(ledgerTable("", listOf("Out", "In"), list.map { e -> e to listOf(if (cashOut(e)) e.amount else 0.0, if (cashIn(e)) e.amount else 0.0) },
                            { e -> title(e) + e.person.trim().ifBlank { Sides.ownAccountOf(e, setup) ?: e.category.label }.let { k -> if (k == title(e)) "" else " · $k" } }))))
                }) {
                    SumCard(
                        Triple(fmt(hand), handWord, if (hand < 0) RedSpend else GreenIn),
                        Triple(fmt(spentMonth), spentWord, RedSpend),
                        "Report ›", onReport
                    )
                }
                SearchBox(q, "Search") { q = it }
                if (q.isBlank() && months.isNotEmpty()) MonthChips(months, month) { month = it }
            } }
            ledger(
                label,
                listOf(
                    LCol("Out", fmt(list.filter(::cashOut).sumOf { it.amount }), LKind.OUT),
                    LCol("In", fmt(list.filter(::cashIn).sumOf { it.amount }), LKind.IN)
                ),
                list.map { e ->
                    LRow(e.id, e.date, title(e), e.note, listOf(if (cashOut(e)) e.amount else 0.0, if (cashIn(e)) e.amount else 0.0), e,
                        khata = e.person.trim().ifBlank { Sides.ownAccountOf(e, setup) ?: e.category.label }) { onEdit(e) }
                },
                cards = true, cash = true
            )
        }
        val plus = plusPlace(state)
        UpButton(state, plus)
        AddRound(plus) { picking = true }
    }
    if (picking) EntryPicker(entries, setup, onSetup, onDismiss = { picking = false }) { e -> onSave(e); picking = false }
}

// ---------------------------------------------------------------- + on the Cashbook

/** Dark theme: the floating buttons (+ and ↑) as glass in the page's own blues: a soft sheen from the top over see-through navy. */
private fun Modifier.darkGlass(shape: androidx.compose.ui.graphics.Shape): Modifier =
    background(Brush.linearGradient(listOf(Color(0x99304876), Color(0x991E344E))), shape)
        .background(Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x14FFFFFF))), shape)
        .border(1.dp, Brush.verticalGradient(listOf(Color(0x29FFFFFF), Color(0x12FFFFFF))), shape)

/** The + button's shape, as WhatsApp's: a rounded square. */
private val FabShape = RoundedCornerShape(16.dp)

/** How high above the list's end the top of an ad lying between [low] and [high] is, or null when no ad is there. */
@Composable
private fun adTop(state: LazyListState, low: Dp, high: Dp): Dp? {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val (lo, hi) = with(density) { low.roundToPx() to high.roundToPx() }
    val top by remember(state, lo, hi) {
        derivedStateOf {
            val end = state.layoutInfo.viewportEndOffset
            state.layoutInfo.visibleItemsInfo.filter { it.contentType == "ad" && it.offset < end - lo && it.offset + it.size > end - hi }
                .maxOfOrNull { end - it.offset }
        }
    }
    return top?.let { with(density) { it.toDp() } }
}

/**
 * Where the Cashbook's + sits (its bottom above the list's end), or null while it is hidden: while the list scrolls, and
 * when an ad under its place leaves no room above that ad. It never covers an ad: it sits just above one.
 */
@Composable
private fun plusPlace(state: LazyListState): Dp? {
    val base = LocalBarSpace.current + 8.dp
    val under = adTop(state, base - 6.dp, base + 50.dp)
    val bottom = under?.let { it + 8.dp } ?: base
    val room = with(androidx.compose.ui.platform.LocalDensity.current) { state.layoutInfo.viewportEndOffset.toDp() }
    return if (state.isScrollInProgress || (under != null && bottom + 52.dp > room - 160.dp)) null else bottom
}

/** The + on the Cashbook, shaped as WhatsApp's (a rounded square): the header's red, or the Navy blues in the dark, with a white +; at [place] (see [plusPlace]). */
@Composable
private fun BoxScope.AddRound(place: Dp?, onClick: () -> Unit) {
    val bottom = place ?: return
    // Dark: glass in the page's blues (red is for money out there), the + inside navy; light: the header's red.
    val glow = LocalLook.current?.glow == true
    val red = if (glow) Color(0xFF1E3A5F) else Color(0xFFE3342F)
    Box(
        Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = bottom).size(52.dp)
            .lift(6.dp, FabShape, ambientColor = red, spotColor = red).clip(FabShape)
            // Dark: glass (see darkGlass); light: the header's red, a little see-through (85%).
            .then(if (glow) Modifier.darkGlass(FabShape)
                else Modifier.background(Brush.linearGradient(listOf(Color(0xFFFF7A45), red, Color(0xFFB91C3C)).map { it.copy(alpha = 0.85f) })))
            .clickable { onClick() }
            .drawBehind {
                // As WhatsApp's new-chat mark: a white rounded square with the + inside in the button's colour.
                val w = 22.dp.toPx()
                val h = 17.dp.toPx()
                val left = center.x - w / 2
                val top = center.y - h / 2
                drawRoundRect(Color.White, Offset(left, top), Size(w, h), androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
                val c = Offset(center.x, top + h / 2)
                val arm = 4.5.dp.toPx()
                val width = 2.2.dp.toPx()
                drawLine(red, c.copy(y = c.y - arm), c.copy(y = c.y + arm), width, androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(red, c.copy(x = c.x - arm), c.copy(x = c.x + arm), width, androidx.compose.ui.graphics.StrokeCap.Round)
            }
    )
}

/** A person or thing an entry can go to: its account, picture, where it sits, its balance (people), and when last used. */
private class EntryTarget(val book: Book, val name: String, val icon: String, val path: String, val balance: Pair<String, Color>?, val last: Long)

private fun thingPath(side: Side, book: String) = (if (side == Side.INC) "Income" else "Expense") + " › " + book

/** Every person and thing in Party, Expense and Income (not Sales or Business costs), the most recently used first. */
private fun targets(all: List<Entry>, setup: SideSetup): List<EntryTarget> =
    listOf(Side.PARTY, Side.EXP, Side.INC).flatMap { side ->
        Sides.books(side, all, setup).filterNot(Sides::isAuto).flatMap { b ->
            Sides.kids(b, all, setup).map { k ->
                val bal = if (!b.people) null else Sides.balanceText(b, k.balance).takeIf { it.second != "Settled" }
                    ?.let { (v, w) -> "$v ${w.lowercase()}" to balanceColor(w) }
                EntryTarget(b, k.name, if (b.people) "👤" else iconFor(k.name, side == Side.INC), if (b.people) b.name else thingPath(side, b.name),
                    bal, k.entries.firstOrNull()?.date ?: 0L)
            }
        }
    }.sortedByDescending { it.last }

/** A sheet's top: [onBack]'s round ‹ (if any), the title with a small line under it, and a round ✕. */
@Composable
private fun SheetHead(title: String, sub: String, onBack: (() -> Unit)?, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) { RoundTap("‹", onBack); Spacer(Modifier.width(10.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        RoundTap("✕", onClose)
    }
}

@Composable
private fun RoundTap(mark: String, onClick: () -> Unit) = Box(
    Modifier.size(28.dp).lift(1.dp, CircleShape).clip(CircleShape).background(MaterialTheme.colorScheme.surface).clickable { onClick() },
    contentAlignment = Alignment.Center
) { Text(mark, fontSize = if (mark == "‹") 16.sp else 12.sp) }

/** The +'s sheet's top inside an account: a small square ‹, the path over the name, and (one kind) its "+ Out" tag. */
@Composable
private fun PickHead(path: String, title: String, onBack: () -> Unit, tag: Pair<String, Color>? = null) {
    Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface).clickable { onBack() },
            contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(path, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        tag?.let { (t, c) ->
            Text(t, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(c.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 5.dp))
        }
    }
}

/** A small grey heading in the +'s card (ACCOUNTS, or an account over search results); its rows start with a line. */
@Composable
private fun PickLabel(text: String) = Text(text.uppercase(), fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp,
    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 2.dp))

/** The +'s sheet's height, the same for who and how much, so it does not jump. */
private val PICK_HEIGHT = 520.dp

/** A row of the +'s card, as the tabs draw theirs: icon square, name and line, the amount with its word (or [plain]), ›. */
@Composable
private fun PickRow(icon: String, title: String, sub: String, amount: String?, word: String, color: Color, first: Boolean,
    plain: Pair<String, Color>? = null, onClick: () -> Unit) {
    if (!first) HorizontalDivider(color = Faint)
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(Well), contentAlignment = Alignment.Center) { Text(icon, fontSize = 16.sp) }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (amount != null) Column(Modifier.padding(start = 8.dp).widthIn(max = 130.dp), horizontalAlignment = Alignment.End) {
            MoneyText(amount, 14.sp, FontWeight.ExtraBold, color)
            if (word.isNotBlank()) Text(word, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        plain?.let { (v, c) -> Text(v, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c, maxLines = 1, modifier = Modifier.padding(start = 8.dp)) }
        Text("›", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
    }
}

/**
 * The +'s sheet, walked like the tabs: ACCOUNTS (Party, Expense, Income) › an account › its people or things, in one
 * card about five rows high; a search finds anyone. A tap opens the add form in this same sheet; "+ Add account" and
 * "+ Add in Food" make a new one by its name only. The sheet keeps one size on every page.
 */
@Composable
private fun EntryPicker(all: List<Entry>, setup: SideSetup, onSetup: (SideSetup) -> Unit, onDismiss: () -> Unit, onSave: (Entry) -> Unit) {
    // The one picked: its kinds (Received | Given, Paid | Work, or one) show in this same sheet, ‹ goes back to the list.
    var chosen by remember { mutableStateOf<EntryTarget?>(null) }
    var kinds by remember { mutableStateOf(listOf<AddReq>()) }
    var req by remember { mutableStateOf<AddReq?>(null) }
    fun onPick(t: EntryTarget) {
        kinds = addButtons(t.book, t.name, t.book.name == Sides.STAFF, "${t.book.name} › ${t.name}").map { it.second }
        req = kinds[0]
        chosen = t
    }
    var side by remember { mutableStateOf<Side?>(null) }
    var bookName by remember { mutableStateOf<String?>(null) }
    var q by remember { mutableStateOf("") }
    // The name being typed for "+ Add account" / "+ Add in …"; null while the list shows.
    var naming by remember { mutableStateOf<String?>(null) }
    val list = remember(all, setup) { targets(all, setup) }
    val sub = MaterialTheme.colorScheme.onSurfaceVariant
    val now = remember { System.currentTimeMillis() }
    val thisMonth = { ms: Long -> sameMonth(ms, now) }
    fun sideName(s: Side) = when (s) { Side.PARTY -> "Party"; Side.EXP -> "Expense"; Side.INC -> "Income" }
    // Party shows its four people accounts even while empty, so a person can be added in any of them.
    fun booksOf(s: Side) = if (s == Side.PARTY) (listOf(Book(Side.INC, Sides.CUSTOMERS, true), Book(Side.EXP, Sides.SUPPLIERS, true),
        Book(Side.EXP, Sides.STAFF, true), Book(Side.EXP, Sides.PEOPLE, true)) + Sides.books(s, all, setup)).distinctBy { it.name.lowercase() }
        // Income received is always there to pick, even before any income is saved.
        // Income: the usual ones too (Business, Commission…), not only the tab's basic ones.
        else if (s == Side.INC) (listOf(Book(Side.INC, Sides.INCOME, false)) + Sides.books(s, all, setup).filterNot(Sides::isAuto) +
            listOf("Business", "Commission", "Bonus", "Rent received", "Gift").map { Book(Side.INC, it, false) }).distinctBy { it.name.lowercase() }
        // Every expense category is here (not only the tab's basic ones), so any entry has its place in two taps.
        else (Sides.books(s, all, setup).filterNot(Sides::isAuto) +
            Cat.values().filter { it !in setOf(Cat.TANKHWAH, Cat.UDHAAR, Cat.SALES, Cat.STOCK) }.map { Book(Side.EXP, it.label, false, it) }).distinctBy { it.name.lowercase() }
    fun spent(s: Side) = if (s == Side.INC) "received" else "spent"
    fun ink(s: Side) = if (s == Side.INC) GreenIn else RedSpend
    val s = side
    val book = s?.let { x -> bookName?.let { n -> booksOf(x).firstOrNull { it.name == n } } }
    fun target(b: Book, n: String) = list.firstOrNull { it.book.name == b.name && it.name.equals(n, true) }
        ?: EntryTarget(b, n, if (b.people) "👤" else iconFor(n, b.side == Side.INC), if (b.people) b.name else thingPath(b.side, b.name), null, 0L)
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = LocalPage.current, dragHandle = null,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        val t = chosen
        val r = req
        if (t != null && r != null) key(t.book.name, t.name) {
            AddBody(r, all, onDismiss, onBack = { chosen = null }, kinds = kinds,
                head = (if (t.book.people) "Party › ${t.book.name} ›" else t.path + " ›") to t.name, onKind = { req = it }, onSave = onSave)
        } else Column(Modifier.heightIn(min = PICK_HEIGHT).padding(14.dp).navigationBarsPadding().imePadding()) {
            val name = naming
            if (name != null && s != null) {
                // Only a name: a new Expense / Income account opens to add things in; a person or thing opens its add sheet.
                PickHead("Accounts › ${sideName(s)} ›" + (book?.let { " ${it.name} ›" } ?: ""), if (book == null) "New account" else "Add in ${book.name}", { naming = null })
                WellField(name, { naming = it }, "Name")
                val n = name.trim()
                Box(
                    Modifier.padding(top = 12.dp).fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (n.isNotEmpty()) 1f else 0.4f))
                        .clickable(enabled = n.isNotEmpty()) {
                            when {
                                book == null -> {
                                    val have = booksOf(s).firstOrNull { it.name.equals(n, true) }
                                    if (have == null) onSetup(setup.copy(books = setup.books + Book(s, n, false)))
                                    bookName = have?.name ?: n
                                    naming = null
                                }
                                book.people -> {
                                    // One person, one account: this takes them out of any other.
                                    onSetup(setup.copy(people = setup.people.filterKeys { !it.trim().equals(n, true) } + (n to book.name)))
                                    onPick(EntryTarget(book, n, "👤", book.name, null, 0L))
                                }
                                else -> {
                                    // An account picked here that the tab does not hold yet (Business, Education…) becomes one.
                                    val have = Sides.books(book.side, all, setup).any { it.name.equals(book.name, true) }
                                    onSetup(setup.copy(books = if (have) setup.books else setup.books + Book(book.side, book.name, false),
                                        kids = setup.kids + (book.name to (setup.kids[book.name].orEmpty().filterNot { it.equals(n, true) } + n))))
                                    onPick(EntryTarget(book, n, iconFor(n, s == Side.INC), thingPath(s, book.name), null, 0L))
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) { Text("Add", color = MaterialTheme.colorScheme.surfaceContainer, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            } else {
                if (s == null) Column(Modifier.padding(bottom = 6.dp)) {
                    Text("+ Entry", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    Text("Who or what?", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = sub)
                } else PickHead(if (book == null) "Accounts ›" else "Accounts › ${sideName(s)} ›", book?.name ?: sideName(s), { if (book != null) bookName = null else side = null })
                WellField(q, { q = it }, "Search name or thing")
                LazyColumn(Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(max = 318.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)) {
                    when {
                        q.isNotBlank() -> {
                            val found = list.filter { (it.name + " " + it.path).contains(q.trim(), true) }
                            if (found.isEmpty()) item { Text("No account called \"${q.trim()}\" yet.", fontSize = 13.sp, color = sub, modifier = Modifier.padding(12.dp)) }
                            found.groupBy { it.book.name }.forEach { (g, ts) ->
                                item { PickLabel(g) }
                                items(ts.size) { i -> val t = ts[i]; PickRow(t.icon, t.name, t.path, null, "", sub, false, plain = t.balance) { onPick(t) } }
                            }
                        }
                        s == null -> {
                            item { PickLabel("Accounts") }
                            item {
                                val n = booksOf(Side.PARTY).sumOf { Sides.kids(it, all, setup).size }
                                PickRow("👥", "Party", if (n == 1) "1 person" else "$n people", null, "", sub, false) { side = Side.PARTY }
                            }
                            listOf(Side.EXP, Side.INC).forEach { x ->
                                item {
                                    val bs = booksOf(x)
                                    PickRow(if (x == Side.EXP) "🧾" else "💵", sideName(x), bs.joinToString(", ") { it.name },
                                        fmt(bs.sumOf { Sides.done(it, all, setup, thisMonth) }), spent(x), ink(x), false) { side = x }
                                }
                            }
                        }
                        book == null -> {
                            val bs = booksOf(s).sortedByDescending { b ->
                                if (b.people) Sides.kids(b, all, setup).sumOf { kotlin.math.abs(it.balance) } else Sides.done(b, all, setup, thisMonth) }
                            items(bs.size) { i ->
                                val b = bs[i]
                                val kids = Sides.kids(b, all, setup)
                                if (b.people) PickRow("👤", b.name, if (kids.size == 1) "1 person" else "${kids.size} people", null, "", sub, i == 0) { bookName = b.name }
                                else PickRow(bookIcon(b), b.name, kids.take(4).joinToString(", ") { it.name }, fmt(Sides.done(b, all, setup, thisMonth)), spent(s), ink(s), i == 0) { bookName = b.name }
                            }
                        }
                        else -> {
                            // Every usual thing of an expense account, not only the few its page starts with.
                            val kids = Sides.kids(book, all, setup).let { l ->
                                if (book.people) l.sortedByDescending { kotlin.math.abs(it.balance) } else l.sortedByDescending { it.total } }
                                .let { l -> l + book.cat?.let { defaultSubs[it] }.orEmpty().filter { n -> l.none { it.name.equals(n, true) } }.map { Kid(it, emptyList()) } }
                            if (kids.isEmpty()) item { Text("Nothing in ${book.name} yet.", fontSize = 13.sp, color = sub, modifier = Modifier.padding(12.dp)) }
                            items(kids.size) { i ->
                                val k = kids[i]
                                if (book.people) {
                                    val (v, w) = Sides.balanceText(book, k.balance)
                                    PickRow("👤", k.name, entryCount(k.entries.size), v, w.lowercase(), balanceColor(w), i == 0) { onPick(target(book, k.name)) }
                                } else PickRow(iconFor(k.name, s == Side.INC), k.name, entryCount(k.entries.size), fmt(k.total), spent(s), ink(s), i == 0) { onPick(target(book, k.name)) }
                            }
                        }
                    }
                }
                // "+ Add account" in Expense or Income, "+ Add in …" inside an account; on the first page its place stays empty.
                val add = when { s == null || (s == Side.PARTY && book == null) -> null; book == null -> "+ Add account"; else -> "+ Add in ${book.name}" }
                Box(Modifier.alpha(if (add == null) 0f else 1f)) { DashedAdd(add ?: "+", inset = 0.dp) { if (add != null) naming = "" } }
            }
        }
    }
}

// ---------------------------------------------------------------- All entries

/** Every entry on the ledger page, a month at a time, with chips for expense, income, loans and trade. */
@Composable
fun TransactionsScreen(entries: List<Entry>, currency: String, onEdit: (Entry) -> Unit, onAdd: () -> Unit, onMenu: () -> Unit) {
    val kinds = listOf("All", "Expense", "Income", "Loans", "Trade")
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var q by rememberSaveable { mutableStateOf("") }
    val newest = remember(entries, filter) {
        entries.filter {
            when (filter) { 1 -> it.type == Type.KHARCHA; 2 -> it.type == Type.AAMDANI; 3 -> isLoan(it.type); 4 -> isTrade(it.type); else -> true }
        }.sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt })
    }
    val months = remember(newest) { monthsOf(newest) }
    var month by rememberSaveable(months.firstOrNull()?.first) { mutableIntStateOf(months.firstOrNull()?.first ?: 0) }
    // A remembered month that no longer has entries (the khata changed since) falls back to the newest month.
    if (month != ALL_MONTHS && months.none { it.first == month }) month = months.firstOrNull()?.first ?: ALL_MONTHS
    val list = remember(newest, month, q) { if (q.isBlank()) newest.filter { inMonth(it.date, month) } else newest.filter { matches(it, q) } }
    // Money that left you (or a purchase) goes in Out; everything else in In.
    fun out(e: Entry) = cashOut(e) || e.type == Type.PURCHASE
    val outT = list.filter(::out).sumOf { it.amount }
    val inT = list.filterNot(::out).sumOf { it.amount }
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = barSpace(56.dp))) {
            stickyHeader { TabHead {
                KhataTop("All entries", if (entries.size == 1) "1 entry" else "${entries.size} entries", onMenu) {
                    SumCard(Triple(fmt(outT), "Out", RedSpend), Triple(fmt(inT), "In", GreenIn), "Add", onAdd)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    kinds.forEachIndexed { i, t -> SmallChip(t, filter == i) { filter = i } }
                }
                SearchBox(q, "Search") { q = it }
                if (q.isBlank() && months.isNotEmpty()) MonthChips(months, month) { month = it }
            } }
            val label = if (q.isNotBlank()) "Found" else monthLabel(months, month) ?: ""
            ledger(
                label, listOf(LCol("Out", fmt(outT), LKind.OUT), LCol("In", fmt(inT), LKind.IN)),
                list.map { e -> LRow(e.id, e.date, title(e), e.note, listOf(if (out(e)) e.amount else 0.0, if (!out(e)) e.amount else 0.0), e) { onEdit(e) } }
            )
        }
        UpButton(state)
        PlusButton(onAdd)
    }
}

// ---------------------------------------------------------------- Trash

/**
 * Deleted entries (kept 30 days). Month chips pick which; the round ↺ on a row brings that entry back, "Restore day" on a
 * day strip the whole day, and the card's link all that is shown ("Restore all", or "Restore Nov 2026").
 */
@Composable
fun TrashScreen(
    trash: List<Entry>, currency: String, onBack: () -> Unit,
    onRestore: (Entry) -> Unit, onRestoreAll: (List<Entry>) -> Unit, onEmpty: () -> Unit
) {
    var askEmpty by remember { mutableStateOf(false) }
    var month by remember { mutableStateOf("All") }
    val all = remember(trash) { trash.sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt }) }
    val months = remember(all) { all.map { monthFmt.format(Date(it.date)) }.distinct() }
    val shown = if (month == "All" || month !in months) "All" else month
    val list = remember(all, shown) { if (shown == "All") all else all.filter { monthFmt.format(Date(it.date)) == shown } }
    fun out(e: Entry) = cashOut(e) || e.type == Type.PURCHASE
    val listState = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = barSpace(24.dp))) {
        stickyHeader { TabHead {
            // Opened from the side menu: a round back button, as on every inner page.
            BackHead("Trash", "Side menu ›", onBack) {
                SumCard(
                    Triple("${list.size}", if (list.size == 1) "Entry" else "Entries", MaterialTheme.colorScheme.onSurface),
                    Triple(fmt(list.sumOf { it.amount }), "Total", RedSpend),
                    if (shown == "All") "↺ Restore all" else "↺ Restore $shown", { onRestoreAll(list) }, plain = setOf(0)
                )
            }
            if (months.isNotEmpty()) LazyRow(
                Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = "All") { SmallChip("All", shown == "All") { month = "All" } }
                items(months, key = { it }) { m -> SmallChip(m, shown == m) { month = m } }
            }
        } }
        item(key = "help") {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Tap ↺ to bring an entry back · kept 30 days", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (trash.isNotEmpty()) TextButton(onClick = { askEmpty = true }) { Text("Empty trash", color = RedSpend, fontSize = 12.sp) }
            }
        }
        if (list.isEmpty()) item(key = "empty") { EmptyHint() }
        list.forEachIndexed { i, e ->
            if (i == 0 || dayNumber(list[i - 1].date) != dayNumber(e.date)) {
                val day = list.filter { dayNumber(it.date) == dayNumber(e.date) }
                item(key = "d" + e.id) { TrashDay(e.date) { onRestoreAll(day) } }
            }
            val last = i == list.lastIndex || dayNumber(list[i + 1].date) != dayNumber(e.date)
            item(key = e.id) { TrashRow(e, out(e), last) { onRestore(e) } }
        }
    }
    if (askEmpty) {
        AppAlert(
            onDismissRequest = { askEmpty = false },
            title = { Text("Empty trash?") },
            text = { Text("${trash.size} entries will be deleted forever. This cannot be undone.") },
            confirmButton = {
                Button(onClick = { askEmpty = false; onEmpty() }, colors = ButtonDefaults.buttonColors(containerColor = RedSpend)) { Text("Delete forever") }
            },
            dismissButton = { TextButton(onClick = { askEmpty = false }) { Text("Cancel") } }
        )
    }
}

/** A Trash day strip: the date, and "↺ Restore day" to bring all of that day back. */
@Composable
private fun TrashDay(date: Long, onRestore: () -> Unit) = Tight {
    Row(
        Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp).fillMaxWidth().background(DayStrip).padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(dayLineFmt.format(Date(date)), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        Text("↺ Restore day", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = GreenIn,
            modifier = Modifier.lift(1.dp, RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surface)
                .clickable(onClick = onRestore).padding(horizontal = 9.dp, vertical = 3.dp))
    }
}

/** A deleted entry: name, time and account, the amount (red out, green in) and a round ↺ that brings it back. */
@Composable
private fun TrashRow(e: Entry, out: Boolean, last: Boolean, onRestore: () -> Unit) = Tight {
    val shape = sheetShape(last)
    Row(
        Modifier.padding(horizontal = 10.dp).fillMaxWidth().lift(1.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surface)
            .padding(start = 12.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title(e), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(clockFmt.format(Date(e.date)).lowercase() + " · " + e.category.label, fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        MoneyText(fmt(e.amount), 12.sp, FontWeight.Bold, if (out) RedSpend else GreenIn)
        Box(
            Modifier.padding(start = 10.dp).size(28.dp).lift(2.dp, CircleShape).clip(CircleShape).background(MaterialTheme.colorScheme.surface)
                .clickable(onClick = onRestore),
            contentAlignment = Alignment.Center
        ) { Text("↺", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = GreenIn) }
    }
}

// ---------------------------------------------------------------- Expense / Income

/** Who an income came from: the payer's name, or "From X" read from a bank alert's note. */
internal fun source(e: Entry): String {
    val generic = e.item.isBlank() || e.item.equals("Transfer", true) || e.item.equals("Income", true)
    if (!generic) return e.item.trim()
    Regex("""(?i)\bfrom\s+([^.,\d]+)""").find(e.note)?.let { return it.groupValues[1].trim() }
    return e.person.ifBlank { e.item.ifBlank { "Income" } }
}

/** A blank Cash in / Cash out entry for the form; the category is guessed from what is typed. */
internal fun cashTemplate(income: Boolean): Entry =
    template(if (income) Type.AAMDANI else Type.KHARCHA, "").copy(category = if (income) Cat.TANKHWAH else Cat.OTHER, item = "")

// ---------------------------------------------------------------- businesses

// ---------------------------------------------------------------- Expense / Income as accounts

/** Orange of work done and goods given: owed, not cash. */
private val OweInk = Color(0xFFB45309)
/** The orange of the + Work / + Given buttons. */
private val OweButton = Color(0xFFE8892B)

/** Soft square behind a row's icon. */
private val Well: Color
    @Composable @ReadOnlyComposable get() = LocalLook.current?.let { Color(it.well) } ?: Color(0xFFEFECE8)

/** A picture for a name (see [NameIcon]); nothing fits: 💸 for money out, 💵 for money in. */
private fun iconFor(name: String, income: Boolean = false) = NameIcon.of(name, income)
private fun bookIcon(b: Book) = if (b.people) "👤" else b.cat?.icon ?: iconFor(b.name, b.side == Side.INC)

/** Shape of row [i] of [n] in a white rounded sheet: the first and last rows round the sheet's corners. */
private fun sheetRow(i: Int, n: Int) = RoundedCornerShape(
    topStart = if (i == 0) 16.dp else 0.dp, topEnd = if (i == 0) 16.dp else 0.dp,
    bottomStart = if (i == n - 1) 16.dp else 0.dp, bottomEnd = if (i == n - 1) 16.dp else 0.dp
)

/**
 * Where a list's one slim picture ad sits inside its card: after the 5th row when there are more than five, under the
 * last row with four or five, none with three or fewer (-1).
 */
private fun cardAdAfter(rows: Int) = if (rows > 5) 4 else if (rows > 3) rows - 1 else -1

/** A list row's place in its card ([i] of [n]) once the ad at [place] sits after row [adAfter], if it has come. */
@Composable
private fun cardSlot(at: Int, rows: Int, adAfter: Int, place: String): Pair<Int, Int> {
    val ad = adAfter >= 0 && Ads.showing(place)
    return (if (ad && at > adAfter) at + 1 else at) to rows + (if (ad) 1 else 0)
}

/** The slim picture ad as a row of the card ([i] of [n]): square, on the card's white, with the rows' hairline under it. */
@Composable
private fun CardAd(place: String, i: Int, n: Int) {
    val shape = sheetRow(i, n)
    Box(Modifier.padding(start = 10.dp, end = 10.dp).fillMaxWidth().lift(1.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surface)) {
        NativeAdCard(place, round = false, small = true)
    }
    // The same hairline under it as under every row, when rows follow (only while the ad shows).
    if (i < n - 1 && Ads.showing(place)) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = Faint)
}

/** One row of an account list: icon square, name and a small line, the amount with its word under it, and ›. */
@Composable
private fun ItRow(
    icon: String, title: String, sub: String, amount: String, label: String, color: Color, i: Int, n: Int,
    onLong: (() -> Unit)? = null, money: Boolean = true, onClick: (() -> Unit)?
) = Tight {
    val shape = sheetRow(i, n)
    Row(
        Modifier.padding(start = 10.dp, end = 10.dp, top = if (i == 0) 6.dp else 0.dp).fillMaxWidth().lift(1.dp, shape).clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .then(if (onClick != null || onLong != null) Modifier.combinedClickable(onLongClick = onLong) { onClick?.invoke() } else Modifier)
            .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(Well), contentAlignment = Alignment.Center) { Text(icon, fontSize = 16.sp) }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        // The amount takes at most 130 wide: a big one gets smaller instead of pushing the name out.
        Column(Modifier.widthIn(max = 130.dp), horizontalAlignment = Alignment.End) {
            if (money) MoneyText(amount, 14.sp, FontWeight.ExtraBold, color) else FitText(amount, 14.sp, FontWeight.ExtraBold, color)
            if (label.isNotBlank()) Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        if (onClick != null) Text("›", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
    }
    if (i < n - 1) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = Faint)
}

/** "+ Add account" / "+ Add in Food": a dashed rounded box under a list. */
@Composable
private fun DashedAdd(label: String, inset: Dp = 10.dp, onClick: () -> Unit) {
    // A clearly visible grey dash (the card edge colour is too faint for it).
    val edge = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF555555) else Color(0xFFC2BBB3)
    Text(
        label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        modifier = Modifier.padding(start = inset, end = inset, top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .drawBehind {
                drawRoundRect(edge, cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
            }
            .clickable { onClick() }.padding(12.dp)
    )
}

private val pdfDay = SimpleDateFormat("d MMM yyyy", Locale.US)

/** A ledger as a PDF table, oldest first: date, what it was, the amount columns, and with [running] the balance after each line. */
private fun ledgerTable(heading: String, cols: List<String>, rows: List<Pair<Entry, List<Double>>>, title: (Entry) -> String, running: Boolean = false): PdfTable {
    var bal = 0.0
    val body = rows.sortedBy { it.first.date }.map { (e, v) ->
        bal += v.getOrElse(0) { 0.0 } - v.getOrElse(1) { 0.0 }
        listOf(pdfDay.format(Date(e.date)), title(e)) + v.map { if (it == 0.0) "" else fmt(it) } + (if (running) listOf(fmt(kotlin.math.abs(bal))) else emptyList())
    }
    val foot = listOf("Total", "") + cols.indices.map { i -> fmt(rows.sumOf { it.second.getOrElse(i) { 0.0 } }) } + (if (running) listOf("") else emptyList())
    return PdfTable(heading, listOf("Date", "Detail") + cols + (if (running) listOf("Balance") else emptyList()), body, foot, left = 2)
}

/**
 * The top right of every tab, in one place everywhere: the 🌐 pill ([pill]), then ⋮ with the page's own actions
 * ([menu], e.g. Export PDF). [top] lines them up with the business pill (12 below the top).
 */
@Composable
internal fun TopActions(tint: Color, pill: Boolean = true, top: Dp = 12.dp, menu: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    Row(Modifier.padding(top = top), verticalAlignment = Alignment.CenterVertically) {
        if (pill) LangMoneyPill()
        Box {
            var more by remember { mutableStateOf(false) }
            Box(Modifier.padding(start = 4.dp).size(32.dp).clip(CircleShape).clickable { more = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More options", tint = tint, modifier = Modifier.size(22.dp))
            }
            // A card under ⋮ (as in the Claude app, corners only a little round): the page colour's card, a soft shadow, icon + word rows.
            DropdownMenu(
                expanded = more, onDismissRequest = { more = false }, shape = RoundedCornerShape(8.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp, shadowElevation = 8.dp,
                modifier = Modifier.widthIn(min = 128.dp)
            ) { menu { more = false } }
        }
    }
}

/** One row of the ⋮ card: a line icon and the word. */
@Composable
internal fun TopMenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) =
    // Compact: 36 high, small words and icon, so the card under ⋮ stays small.
    DropdownMenuItem(
        text = { Text(label, fontSize = 12.5.sp) }, onClick = onClick, enabled = enabled,
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp), modifier = Modifier.height(36.dp)
    )

/** An inner page's top: a round white back button, the path above the title, "⤓ PDF" on the right, then the summary card. */
@Composable
private fun BackHead(title: String, crumb: String, onBack: () -> Unit, onPdf: (() -> Unit)? = null, card: @Composable () -> Unit) {
    // The theme band as on the tabs: from the top of the screen to the middle of the card, the words white on it.
    val theme = LocalHeader.current
    val banded = theme.name != "Clean"
    val ink = if (banded) theme.on else MaterialTheme.colorScheme.onSurface
    var cardH by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxWidth().then(if (banded) Modifier.drawBehind { drawBand(theme, size.height - cardH / 2f) } else Modifier)) {
    Column(Modifier.statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).lift(2.dp, CircleShape).clip(CircleShape).background(MaterialTheme.colorScheme.surface).clickable { onBack() },
                contentAlignment = Alignment.Center
            ) { Text("‹", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(crumb, fontSize = 11.sp, color = if (banded) ink.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            onPdf?.let { pdf -> TopActions(ink, pill = false, top = 0.dp) { close -> TopMenuItem(Icons.Outlined.PictureAsPdf, "Export PDF") { close(); pdf() } } }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.onSizeChanged { cardH = it.height }) { card() }
    }
    }
}

/** The big add buttons of a person or thing: solid colours, side by side just above the bottom tabs. */
@Composable
private fun BoxScope.SolidButtons(buttons: List<Pair<String, Color>>, full: Boolean = false, onClick: (Int) -> Unit) {
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = LocalBarSpace.current + 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        buttons.forEachIndexed { i, (label, color) ->
            Box(
                Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(12.dp)).background(color).clickable { onClick(i) },
                contentAlignment = Alignment.Center
            ) { Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
        }
        // One button takes half the width (like + Out), unless it is meant to fill the row.
        if (buttons.size == 1 && !full) Spacer(Modifier.weight(1f))
    }
}

private val dayTimeFmt = SimpleDateFormat("EEE, d MMM yyyy · h:mma", Locale.US)

/**
 * A person's or thing's own ledger, plain and white: the head (month or All, entry count, each column's name and
 * total), then one line per entry with its date and time under it. Tap edits an entry; hold opens its menu.
 */
private fun LazyListScope.simpleLedger(cols: List<Pair<String, Color>>, totals: List<Double>, rows: List<Pair<Entry, List<Double>>>, title: (Entry) -> String, onEdit: (Entry) -> Unit, label: String? = null) {
    val months = rows.map { monthKey(it.first.date) }.distinct()
    val head = label ?: if (months.size == 1) monthFmt.format(Date(rows.first().first.date)) else "All"
    item(key = "klh") {
        Tight {
            val shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = if (rows.isEmpty()) 14.dp else 0.dp, bottomEnd = if (rows.isEmpty()) 14.dp else 0.dp)
            Row(Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp).fillMaxWidth().height(IntrinsicSize.Min).lift(1.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surface)) {
                Column(Modifier.weight(1f).padding(start = 12.dp, top = 7.dp, bottom = 7.dp)) {
                    Text(head, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                    Text(entryCount(rows.size), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                cols.forEachIndexed { k, (label, color) ->
                    VerticalDivider(Modifier.fillMaxHeight(), color = Faint)
                    Column(Modifier.width(68.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(label.uppercase() + LocalCurrency.current.let { if (it.isBlank() || label.isBlank()) "" else " · $it" }, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (label.isNotBlank()) FitText(fmt(totals[k]), 13.sp, FontWeight.ExtraBold, color, Modifier.padding(horizontal = 3.dp))
                    }
                }
            }
        }
    }
    if (rows.isEmpty()) item(key = "kle") { EmptyHint() }
    rows.forEachIndexed { i, (e, amounts) ->
        item(key = "kl" + e.id) {
            Tight {
                val last = i == rows.lastIndex
                val shape = if (last) RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp) else RectangleShape
                val menu = LocalEntryMenu.current
                Row(
                    Modifier.padding(horizontal = 10.dp).fillMaxWidth().height(IntrinsicSize.Min).lift(1.dp, shape).clip(shape)
                        .background(MaterialTheme.colorScheme.surface).combinedClickable(onLongClick = menu?.let { { it(e) } }) { onEdit(e) }
                ) {
                    Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp)) {
                        Text(title(e), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(dayTimeFmt.format(Date(e.date)).replace("AM", "am").replace("PM", "pm"), fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
                    }
                    cols.indices.forEach { k ->
                        VerticalDivider(Modifier.fillMaxHeight(), color = Faint)
                        Box(Modifier.width(68.dp).fillMaxHeight().padding(top = 7.dp), contentAlignment = Alignment.TopCenter) {
                            val v = amounts.getOrElse(k) { 0.0 }
                            FitText(if (v == 0.0) "" else fmt(v), 12.sp, FontWeight.Bold, modifier = Modifier.padding(horizontal = 3.dp))
                        }
                    }
                }
                if (!last) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = Faint)
            }
        }
    }
}

/** What a person's entry shows: goods as "item · qty × rate", money as its note (or Paid / Received). */
private fun personLine(e: Entry) = if (e.qty > 0)
    (e.item.takeIf { it.isNotBlank() && it !in setOf("Sale", "Purchase", "Loans") }?.let { "$it · " } ?: "") + fmt(e.qty) +
        (if (e.rate > 0) " × " + fmt(e.rate) else "")
else e.note.ifBlank { if (personEffect(e) > 0) "Paid" else "Received" }

/** Colour of a person's balance word: green when they owe you, red when you owe them, orange for goods still to give. */
private fun balanceColor(what: String) = when (what) {
    "To get", "Advance left" -> GreenIn
    "Advance taken" -> OweInk
    "Settled" -> Color(0xFF78716C)
    else -> RedSpend
}

/**
 * Party, Expense or Income as accounts. Party: people accounts (Customers, Suppliers, Staff, People…); a person opens
 * their khata with Paid | Work (or Given | Received) and the two add buttons. Expense and Income: things accounts (Food,
 * Bills…, a thing opens its ledger and + Out / + In), plus Business costs and Sales filled from the khatas. The chips pick the
 * period of the figures. Entries are added only inside a person or thing.
 */
@Composable
fun SideScreen(
    side: Side, entries: List<Entry>, currency: String, setup: SideSetup, onSetup: (SideSetup) -> Unit,
    onMenu: () -> Unit, business: String, onEdit: (Entry) -> Unit, onSave: (Entry) -> Unit, onReport: () -> Unit,
    /** Opens this account and person straight away (from the report's To get / To pay). */
    jump: Pair<String, String>? = null, onJumped: () -> Unit = {},
    /** Set when the open person was reached from elsewhere (a chat row): back goes there, not to the list. */
    leave: (() -> Unit)? = null,
    /** Saves changed entries (same ids). */
    onUpdate: (List<Entry>) -> Unit = {},
    /** Opens the Move list for these entries ([title] names them). */
    onMoveEntries: (title: String, ids: Set<String>) -> Unit = { _, _ -> },
    /** Asks, then moves these entries to Trash and runs [after]. */
    onDeleteEntries: (title: String, ids: Set<String>, after: () -> Unit) -> Unit = { _, _, _ -> },
    /** Renames (or merges) a person's khata. */
    onRenamePerson: (from: String, to: String) -> Unit = { _, _ -> }
) {
    val party = side == Side.PARTY
    val income = side == Side.INC
    var bookName by rememberSaveable(side) { mutableStateOf<String?>(null) }
    var kidName by rememberSaveable(side) { mutableStateOf<String?>(null) }
    // Inside Sales or Business costs: an account (kidName), then one person in it.
    var personName by rememberSaveable(side) { mutableStateOf<String?>(null) }
    var period by rememberSaveable(side) { mutableStateOf("") }
    var q by rememberSaveable(side) { mutableStateOf("") }
    var adding by remember { mutableStateOf<String?>(null) }   // "book" or "kid"
    var sheet by remember { mutableStateOf<AddReq?>(null) }
    // The long-pressed account, or a person or thing inside it (Kid set).
    var menu by remember { mutableStateOf<Pair<Book, Kid?>?>(null) }
    var renaming by remember { mutableStateOf<Pair<Book, Kid?>?>(null) }
    var movingPeople by remember { mutableStateOf<Pair<Book, Kid?>?>(null) }
    LaunchedEffect(jump) { jump?.let { (b, k) -> bookName = b; kidName = k; onJumped() } }
    val books = remember(entries, setup, side) { Sides.books(side, entries, setup) }
    val book = books.firstOrNull { it.name == bookName }
    val newest = remember(entries) { entries.sortedByDescending { it.date } }
    val per = remember(period, newest) { Period.decode(period) ?: Period.newestMonth(newest) }
    val inPer = { ms: Long -> per.has(ms) }
    // A saved entry opens in the same sheet it was added with.
    val edit: (Entry) -> Unit = { e -> sheet = editReq(e, listOfNotNull(bookName, kidName).joinToString(" › ")) }
    val upKid = { kidName = null; if (leave != null) { bookName = null; leave() } }
    BackHandler(enabled = bookName != null) { if (personName != null) personName = null else if (kidName != null) upKid() else bookName = null }
    LaunchedEffect(kidName) { personName = null }
    val ink = if (income) GreenIn else RedSpend
    val crumb = when (side) { Side.PARTY -> "Party"; Side.INC -> "Income"; Side.EXP -> "Expense" }
    val state = rememberLazyListState()
    val pdf = LocalPdf.current
    val cur = LocalCurrency.current
    fun m(v: Double) = fmt(v) + if (cur.isBlank()) "" else " $cur"
    /** The word under an account's figure. */
    fun word(b: Book, inside: Boolean) = if (Sides.isAuto(b)) (if (income) "sold" else "cost") else if (income) (if (inside) "income" else "received") else "spent"
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = barSpace(56.dp))) {
            when {
                book != null && kidName != null && Sides.isAuto(book) -> {
                    // Sales or Business costs › an account: what was sold or done (how many, cost, rate), then its people.
                    val w = word(book, true)
                    val group = Sides.kids(book, entries, setup).firstOrNull { it.name.equals(kidName, true) } ?: Kid(kidName!!, emptyList())
                    val inside = group.entries.filter { inPer(it.date) }
                    val people = inside.groupBy { it.person.trim().ifBlank { group.name } }.map { (p, l) -> Kid(p, l) }.sortedByDescending { it.total }
                    val pk = people.firstOrNull { it.name == personName }
                    if (pk == null) {
                        val qs = Sides.qtyOf(inside)
                        fun qtyLine(k: Kid) = Sides.qtyOf(k.entries).joinToString(" · ") { it.name + " " + fmt(it.qty) }
                        val toPdf = {
                            pdf(PdfDoc(group.name, "${book.name} · ${per.label()}", listOf(m(inside.sumOf { it.amount }) to w.replaceFirstChar { it.uppercase() }), listOfNotNull(
                                PdfTable(if (income) "Sold" else "Work done", listOf("Item", "Qty", "Amount", "Rate"),
                                    qs.map { listOf(it.name, fmt(it.qty), m(it.amount), Sides.rateText(it.amount, it.qty)) }).takeIf { qs.isNotEmpty() },
                                PdfTable("People", listOf("Name", if (income) "Goods" else "Work", "Amount"), people.map { listOf(it.name, qtyLine(it), m(it.total)) },
                                    listOf("Total", "", m(inside.sumOf { it.amount })), left = 2)
                            )))
                        }
                        stickyHeader { TabHead {
                            BackHead(group.name, "$crumb › ${book.name} ›", upKid, toPdf) { SumCard(Triple(fmt(inside.sumOf { it.amount }), w, ink), null, "", {}) }
                            PeriodChips(newest, per) { period = it.encode() }
                        } }
                        if (qs.isNotEmpty()) {
                            item(key = "wl") { SectionLabel(if (income) "SOLD" else "WORK DONE") }
                            qs.forEachIndexed { i, x ->
                                item(key = "q" + x.name.lowercase()) {
                                    ItRow(iconFor(x.name), x.name, fmt(x.amount) + " $w · " + Sides.rateText(x.amount, x.qty), fmt(x.qty), "qty",
                                        MaterialTheme.colorScheme.onSurface, i, qs.size, money = false, onClick = null)
                                }
                            }
                        }
                        item(key = "pl") { SectionLabel("PEOPLE") }
                        if (people.isEmpty()) emptyNote("Nothing in this period.")
                        people.forEachIndexed { i, x ->
                            item(key = "p" + x.name.lowercase()) {
                                ItRow("👤", x.name, qtyLine(x).ifBlank { entryCount(x.entries.size) },
                                    fmt(x.total), w, ink, i, people.size) { personName = x.name }
                            }
                        }
                    } else {
                        val qs = Sides.qtyOf(pk.entries)
                        val label = if (income) "Sales" else "Work"
                        item(key = "ph") {
                            BackHead(pk.name, "$crumb › ${book.name} › ${group.name} ›", { personName = null }, {
                                pdf(PdfDoc(pk.name, "${group.name} · ${per.label()}", listOf(m(pk.total) to label) + qs.take(2).map { fmt(it.qty) to it.name },
                                    listOf(ledgerTable("", listOf(label), pk.entries.map { it to listOf(it.amount) }, ::personLine))))
                            }) {
                                val plain = MaterialTheme.colorScheme.onSurface
                                SumCard(Triple(fmt(pk.total), w, ink), qs.getOrNull(0)?.let { Triple(fmt(it.qty), it.name, plain) }, "", {},
                                    qs.getOrNull(1)?.let { Triple(fmt(it.qty), it.name, plain) }, plain = setOf(1, 2))
                            }
                        }
                        val rows = pk.entries.map { e -> e to (if (income) listOf(0.0, e.amount) else listOf(e.amount, 0.0)) }
                        simpleLedger(if (income) listOf("" to ink, label to ink) else listOf(label to ink, "" to ink),
                            listOf(if (income) 0.0 else pk.total, if (income) pk.total else 0.0), rows, ::personLine, edit)
                    }
                }
                book != null && kidName != null -> {
                    // A person shows the whole account; a thing shows the period picked.
                    val kid = (Sides.kids(book, entries, setup).firstOrNull { it.name.equals(kidName, true) } ?: Kid(kidName!!, emptyList()))
                        .let { if (book.people) it else Kid(it.name, it.entries.filter { e -> inPer(e.date) }) }
                    item(key = "kh") {
                        BackHead(kid.name, "$crumb › ${book.name} ›", upKid, {
                            if (book.people) {
                                // A statement: how many of each thing, the money each way, every line with the balance after it.
                                val (plus, minus) = Sides.columns(book)
                                val rows = kid.entries.map { e -> e to (if (personEffect(e) > 0) listOf(e.amount, 0.0) else listOf(0.0, e.amount)) }
                                val (amt, what) = Sides.balanceText(book, kid.balance)
                                pdf(PdfDoc("Statement", "${kid.name} · ${book.name}",
                                    Sides.qtyOf(kid.entries).take(2).map { fmt(it.qty) to it.name } + listOf(m(rows.sumOf { it.second[0] }) to plus, m(rows.sumOf { it.second[1] }) to minus),
                                    listOf(ledgerTable("", listOf(plus, minus), rows, ::personLine, running = true)),
                                    note = "$what: $amt" + if (cur.isBlank()) "" else " $cur"))
                            } else pdf(PdfDoc(kid.name, "${book.name} · ${per.label()}", listOf(m(kid.total) to word(book, true)),
                                listOf(ledgerTable("", listOf(if (income) "In" else "Out"), kid.entries.map { it to listOf(it.amount) }, { e -> e.note.ifBlank { e.item } }))))
                        }) {
                            if (book.people) {
                                val (amt, what) = Sides.balanceText(book, kid.balance)
                                SumCard(Triple(amt, what.lowercase(), balanceColor(what)), null, "", {})
                            } else SumCard(Triple(fmt(kid.total), word(book, true), ink), null, "", {})
                        }
                    }
                    if (!book.people) item(key = "kp") { PeriodChips(newest, per) { period = it.encode() } }
                    if (book.people) {
                        val (plus, minus) = Sides.columns(book)
                        val rows = kid.entries.map { e -> e to (if (personEffect(e) > 0) listOf(e.amount, 0.0) else listOf(0.0, e.amount)) }
                        simpleLedger(listOf(plus to RedSpend, minus to GreenIn), listOf(rows.sumOf { it.second[0] }, rows.sumOf { it.second[1] }), rows, ::personLine, edit)
                    } else {
                        val rows = kid.entries.map { e -> e to (if (income) listOf(0.0, e.amount) else listOf(e.amount, 0.0)) }
                        val label = if (income) "In" else "Out"
                        val cols = if (income) listOf("" to ink, label to ink) else listOf(label to ink, "" to ink)
                        simpleLedger(cols, listOf(if (income) 0.0 else kid.total, if (income) kid.total else 0.0), rows,
                            { e -> e.note.ifBlank { label } }, edit, per.label())
                        if (rows.isEmpty()) emptyNote("Nothing in this period.")
                    }
                }
                book != null -> {
                    val auto = Sides.isAuto(book)
                    // People accounts show what is owed all time; things show the period picked.
                    // The biggest money first: people by what is owed, things by the period's total.
                    val allKids = Sides.kids(book, entries, setup).let { l ->
                        if (book.people) l.sortedByDescending { kotlin.math.abs(it.balance) }
                        else l.sortedByDescending { k -> k.entries.filter { e -> inPer(e.date) }.sumOf { it.amount } }
                    }
                    val kids = if (book.people) allKids else allKids.map { Kid(it.name, it.entries.filter { e -> inPer(e.date) }) }
                    val inc = book.side == Side.INC
                    stickyHeader { TabHead {
                        BackHead(book.name, "$crumb ›", { bookName = null }, {
                            pdf(PdfDoc(book.name, if (book.people) crumb else "$crumb · ${per.label()}", tables = listOf(
                                if (book.people) PdfTable("", listOf("Name", "Balance"), kids.map { k -> Sides.balanceText(book, k.balance).let { (a, w) -> listOf(k.name, "$a ${cur.ifBlank { "" }} ${w.lowercase()}".replace("  ", " ")) } })
                                else PdfTable("", listOf("Name", "Amount"), kids.map { listOf(it.name, m(it.total)) }, listOf("Total", m(kids.sumOf { it.total })))
                            )))
                        }) {
                            if (book.people) {
                                val pos = kids.filter { it.balance > 0.5 }.sumOf { it.balance }
                                val neg = kids.filter { it.balance < -0.5 }.sumOf { -it.balance }
                                SumCard(Triple(fmt(pos), Sides.balanceText(book, 1.0).second, if (inc) GreenIn else OweInk),
                                    Triple(fmt(neg), Sides.balanceText(book, -1.0).second, if (inc) OweInk else RedSpend), "", {})
                            } else SumCard(Triple(fmt(kids.sumOf { it.total }), word(book, true).replaceFirstChar { it.uppercase() }, ink), null, "", {})
                        }
                        if (!book.people) PeriodChips(newest, per) { period = it.encode() }
                    } }
                    // The things in one card, a slim picture ad inside it (cardAdAfter).
                    val adAfter = cardAdAfter(kids.size)
                    val adPlace = "kids-${book.name}"
                    kids.forEachIndexed { i, k ->
                        item(key = "k" + k.name.lowercase()) {
                            val (at, group) = cardSlot(i, kids.size, adAfter, adPlace)
                            val (amt, what) = if (book.people) Sides.balanceText(book, k.balance) else fmt(k.total) to word(book, true)
                            ItRow(
                                if (auto) "👥" else if (book.people) "👤" else iconFor(k.name, income), k.name,
                                if (auto) Sides.qtyOf(k.entries).take(2).joinToString(" · ") { it.name + " " + fmt(it.qty) }
                                    .ifBlank { k.entries.map { it.person.trim().lowercase() }.distinct().size.let { n -> if (n == 1) "1 person" else "$n people" } }
                                else entryCount(k.entries.size), amt, what.lowercase(),
                                if (book.people) balanceColor(what) else ink, at, group,
                                // Rename, Move and Delete act on the whole thing, not only the period shown.
                                onLong = if (auto) null else ({ menu = book to allKids[i] })
                            ) { kidName = k.name }
                        }
                        if (i == adAfter) item(key = "kad", contentType = "ad") { CardAd(adPlace, adAfter + 1, kids.size + 1) }
                    }
                    if (auto) item(key = "autonote") {
                        Text(
                            if (income) "Sales come from your Party customer accounts (+ Given)." else "Work and goods come from your Party accounts (+ Work).",
                            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    } else item(key = "addkid") { DashedAdd("+ Add in ${book.name}") { adding = "kid" } }
                    // Under five or more things: the wide white card, as under the accounts.
                    if (kids.size >= 5) item(key = "kend", contentType = "ad") {
                        NativeAdCard("kids-big-${book.name}", Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp), big = true)
                    }
                }
                else -> {
                    stickyHeader { TabHead {
                        KhataTop("", "", onMenu, business = business, onPdf = {
                            // The whole tab: Party, every account with its people; Expense / Income, every account with its share, then what is inside each.
                            if (party) pdf(PdfDoc("Party", "Everyone you deal with", tables = books.map { b ->
                                PdfTable(b.name, listOf("Name", "Balance"), Sides.kids(b, entries, setup).map { k ->
                                    Sides.balanceText(b, k.balance).let { (a, w) -> listOf(k.name, a + (if (cur.isBlank()) "" else " $cur") + " " + w.lowercase()) }
                                })
                            }))
                            else {
                                val all = books.map { it to Sides.done(it, entries, setup, inPer) }.filter { it.second > 0 }
                                val tt = all.sumOf { it.second }
                                pdf(PdfDoc(if (income) "Income" else "Expenses", per.label(), listOf(m(tt) to if (income) "Income" else "Spent"),
                                    listOf(PdfTable("By account", listOf("Account", "Amount", "Share"),
                                        all.map { (b, v) -> listOf(b.name, m(v), "${(v / tt * 100).roundToInt()}%") }, listOf("Total", m(tt), "100%"))) +
                                        all.map { (b, v) ->
                                            PdfTable("${b.name} · ${m(v)}", listOf("", "Amount"), Sides.kids(b, entries, setup)
                                                .map { k -> k.name to k.entries.filter { inPer(it.date) && Sides.counts(b, it) }.sumOf { it.amount } }
                                                .filter { it.second > 0 }.map { (n, a) -> listOf(n, m(a)) })
                                        }))
                            }
                        }) {
                            if (party) {
                                val (get, give) = Sides.owed(entries, setup, inPer)
                                SumCard(Triple(fmt(get), "To get", GreenIn), Triple(fmt(give), "To give", RedSpend), "Report ›", onReport)
                            } else {
                                val total = books.sumOf { Sides.done(it, entries, setup, inPer) }
                                SumCard(Triple(fmt(total), (if (income) "Income · " else "Spent · ") + per.label(), ink), null, "Report ›", onReport)
                            }
                        }
                        // Search first, then the period chips, as on the Cashbook (10 apart each).
                        SearchBox(q, "Search") { q = it }
                        PeriodChips(newest, per) { period = it.encode() }
                    } }
                    // The biggest money first: a people account by what its people owe, a thing account by the period's total.
                    val shown = books.filter { q.isBlank() || it.name.contains(q.trim(), true) ||
                        Sides.kids(it, entries, setup).any { k -> k.name.contains(q.trim(), true) } }
                        .sortedByDescending { b -> if (b.people) Sides.kids(b, entries, setup).sumOf { kotlin.math.abs(it.balance) } else Sides.done(b, entries, setup, inPer) }
                    // The accounts in one card, a slim picture ad inside it (cardAdAfter).
                    val adAfter = cardAdAfter(shown.size)
                    val adPlace = "accounts-$side"
                    shown.forEachIndexed { at, b ->
                        item(key = "b" + b.name) {
                            val (i, size) = cardSlot(at, shown.size, adAfter, adPlace)
                            val kids = Sides.kids(b, entries, setup)
                            if (b.people) {
                                // The period's net on the row; what is owed all time in the small line, as the account shows inside.
                                val net = kids.sumOf { k -> k.entries.filter { inPer(it.date) }.sumOf { personEffect(it) } }
                                val p = kids.filter { it.balance > 0.5 }.sumOf { it.balance }
                                val give = kids.filter { it.balance < -0.5 }.sumOf { -it.balance }
                                val sub = (if (kids.size == 1) "1 person" else "${kids.size} people") +
                                    (if (p > 0.5) " · " + fmt(p) + " to get" else "") + (if (give > 0.5) " · " + fmt(give) + " to give" else "")
                                ItRow("👤", b.name, sub, fmt(kotlin.math.abs(net)), (if (net >= 0) "to get" else "to give") + " · net",
                                    if (net >= 0) GreenIn else RedSpend, i, size, onLong = { menu = b to null }) { bookName = b.name; q = "" }
                            } else {
                                // The small line names what the period's money is in, the biggest first (none: the account's first things).
                                val inside = kids.map { k -> k to k.entries.filter { inPer(it.date) && Sides.counts(b, it) }.sumOf { it.amount } }
                                    .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }.ifEmpty { kids }
                                ItRow(bookIcon(b), b.name, inside.take(4).joinToString(", ") { it.name }, fmt(Sides.done(b, entries, setup, inPer)), word(b, false), ink, i, size,
                                    onLong = if (Sides.isAuto(b)) null else ({ menu = b to null })) { bookName = b.name; q = "" }
                            }
                        }
                        if (at == adAfter) item(key = "ad", contentType = "ad") { CardAd(adPlace, adAfter + 1, shown.size + 1) }
                    }
                    if (shown.isEmpty()) emptyNote("Nothing found")
                    item(key = "addbook") { DashedAdd("+ Add account") { adding = "book" } }
                    // Under three or more accounts: the wide white card (a near-empty page gets no ad bigger than itself).
                    if (shown.size >= 3) item(key = "banner", contentType = "ad") {
                        NativeAdCard("accounts-big-$side", Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp), big = true)
                    }
                }
            }
        }
        // A person or thing: its add buttons. Lists, Business costs and Sales have none (entries go inside a person or thing).
        if (book != null && kidName != null && !Sides.isAuto(book)) {
            val name = kidName!!
            val staff = Sides.bookOf(name, entries, setup) == Sides.STAFF
            val crumbs = "${book.name} › $name"
            SolidButtons(addButtons(book, name, staff, crumbs).map { it.first }) { i -> sheet = addButtons(book, name, staff, crumbs)[i].second }
        } else UpButton(state)
    }
    adding?.let { what ->
        val done = { name: String ->
            val n = name.trim()
            if (n.isNotEmpty()) onSetup(when {
                // A new Party account keeps Paid | Work columns, Customers Given | Received.
                what == "book" -> setup.copy(books = setup.books + Book(if (n.equals(Sides.CUSTOMERS, true)) Side.INC else if (party) Side.EXP else side, n, party))
                // One person, one account: adding them here takes them (and their entries) out of any other.
                book != null && book.people -> setup.copy(people = setup.people.filterKeys { !it.trim().equals(n, true) } + (n to book.name))
                book != null -> setup.copy(kids = setup.kids + (book.name to (setup.kids[book.name].orEmpty() + n)))
                else -> setup
            })
            adding = null
        }
        if (what == "book") AccountDialog(side, books.map { it.name.lowercase() }.toSet(), onDismiss = { adding = null }, onSave = done)
        else {
            // Things: the category's usual sub-accounts not made yet, as chips.
            val have = book?.let { b -> Sides.kids(b, entries, setup).map { it.name.lowercase() }.toSet() }.orEmpty()
            val picks = book?.takeIf { !it.people }?.cat?.let { defaultSubs[it] }.orEmpty().filter { it.lowercase() !in have }
            // The example fits the account: one of its usual things (Transport: Petrol), a payer for income.
            val example = when {
                book == null || book.people -> null
                book.side == Side.INC -> "Company name"
                else -> book.cat?.let { defaultSubs[it]?.firstOrNull() }
            }
            NamePopup("Add in ${book?.name}", example?.let { "Name (e.g. $it)" } ?: "Name", onDismiss = { adding = null }, picks = picks, onSave = done)
        }
    }
    sheet?.let { r ->
        AddSheet(r, entries, onDismiss = { sheet = null }, onDelete = { onDeleteEntries(r.template.note.ifBlank { r.label }, setOf(r.template.id)) {}; sheet = null }) { e ->
            if (r.edit) onUpdate(listOf(e)) else onSave(e)
            sheet = null
        }
    }
    /** The owner's saved account that is [b] (none for Food, Staff… read from the entries). */
    fun sameBook(it: Book, b: Book) = it.name.equals(b.name, true) && it.people == b.people && (b.people || it.side == side)
    val ready = listOf(Sides.CUSTOMERS, Sides.SUPPLIERS, Sides.STAFF, Sides.PEOPLE)
    // The same long-press menu everywhere: Rename, Move, Delete, for an account and for a person or thing inside it.
    menu?.let { (b, k) ->
        val list = k?.entries ?: Sides.kids(b, entries, setup).flatMap { it.entries }
        val ids = list.map { it.id }.toSet()
        val name = k?.name ?: b.name
        ActionMenu(
            title = name, subtitle = if (ids.size == 1) "1 entry" else "${ids.size} entries", amount = "", amountColor = Color.Unspecified,
            actions = listOf(
                MenuAction("Rename", Icons.Filled.DriveFileRenameOutline) { menu = null; renaming = b to k },
                MenuAction("Move", Icons.Filled.SwapHoriz) {
                    menu = null
                    // People move to another Party account; things' entries move to another khata.
                    if (b.people) movingPeople = b to k else onMoveEntries(name, ids)
                },
                MenuAction("Delete", Icons.Filled.Delete, danger = true) {
                    menu = null
                    val after = {
                        onSetup(when {
                            k != null && b.people -> setup.copy(people = setup.people.filterKeys { !it.trim().equals(k.name, true) })
                            k != null -> setup.copy(kids = setup.kids[b.name]?.let { l -> setup.kids + (b.name to l.filterNot { it.equals(k.name, true) }) } ?: setup.kids)
                            else -> setup.copy(books = setup.books.filterNot { sameBook(it, b) },
                                people = if (b.people) setup.people.filterValues { !it.equals(b.name, true) } else setup.people, kids = setup.kids - b.name)
                        })
                    }
                    if (ids.isEmpty()) after() else onDeleteEntries(name, ids, after)
                }
            ),
            onDismiss = { menu = null }
        )
    }
    renaming?.let { (b, k) ->
        RenameDialog(if (k == null) "Rename account" else "Rename", k?.name ?: b.name, onRename = rn@{ raw ->
            renaming = null
            val new = raw.trim()
            if (new.isEmpty() || new.equals(k?.name ?: b.name, true)) return@rn
            when {
                // A person: their khata takes the new name, and their place in Party with it.
                k != null && b.people -> {
                    onRenamePerson(k.name, new)
                    setup.people.entries.firstOrNull { it.key.trim().equals(k.name, true) }?.let { (old, acc) -> onSetup(setup.copy(people = setup.people - old + (new to acc))) }
                }
                // A thing (Groceries…): its entries take the new name; the account keeps it.
                k != null -> {
                    onUpdate(k.entries.map { it.copy(item = new, note = if (it.note.isBlank() || it.note == it.item) new else it.note) })
                    setup.kids[b.name]?.let { l -> onSetup(setup.copy(kids = setup.kids + (b.name to l.map { if (it.equals(k.name, true)) new else it }))) }
                }
                // A people account: its people go with it (Staff… becomes the owner's own under the new name).
                b.people -> {
                    val people = Sides.kids(b, entries, setup).map { it.name }
                    val mine = setup.books.any { sameBook(it, b) }
                    onSetup(setup.copy(
                        books = if (mine) setup.books.map { if (sameBook(it, b)) it.copy(name = new) else it } else setup.books + Book(b.side, new, true),
                        people = setup.people.mapValues { (_, v) -> if (v.equals(b.name, true)) new else v } + people.associateWith { new }
                    ))
                }
                else -> {
                    val kids = Sides.kids(b, entries, setup)
                    val list = kids.flatMap { it.entries }
                    val names = (kids.map { it.name } + setup.kids[b.name].orEmpty()).distinctBy { it.lowercase() }
                    val cat = if (side == Side.EXP) Cat.values().firstOrNull { it.label.equals(new, true) } else null
                    val books = setup.books.filterNot { sameBook(it, b) }
                    if (cat != null) {
                        // Named like a category (Food…): the entries go there.
                        onUpdate(list.map { it.copy(category = cat) })
                        onSetup(setup.copy(books = books, kids = setup.kids - b.name + (cat.label to (setup.kids[cat.label].orEmpty() + setup.kids[b.name].orEmpty()).distinctBy { it.lowercase() })))
                    } else {
                        // Any other name: the owner's own account holding the same things.
                        if (side == Side.EXP && b.cat != null) onUpdate(list.map { it.copy(category = Cat.OTHER) })
                        onSetup(setup.copy(books = books + Book(side, new, false),
                            kids = setup.kids - b.name + (new to (setup.kids[new].orEmpty() + names).distinctBy { it.lowercase() })))
                    }
                }
            }
        }, onDismiss = { renaming = null })
    }
    movingPeople?.let { (b, k) ->
        var to by remember { mutableStateOf("") }
        val picks = (books.filter { it.people }.map { it.name } + ready).distinctBy { it.lowercase() }.filterNot { it.equals(b.name, true) }
        AppPopup("Move ${k?.name ?: b.name} to", "Move", onDismiss = { movingPeople = null }, onAction = act@{
            val t = to.trim()
            if (t.isEmpty()) return@act
            movingPeople = null
            val people = k?.let { listOf(it.name) } ?: Sides.kids(b, entries, setup).map { it.name }
            val mine = setup.books.any { sameBook(it, b) }
            onSetup(setup.copy(
                // An account the owner names here is made a Party account (Customers keep Given | Received).
                books = (if (k == null && mine) setup.books.filterNot { sameBook(it, b) } else setup.books) +
                    (if (picks.any { it.equals(t, true) } || ready.any { it.equals(t, true) }) emptyList() else listOf(Book(Side.EXP, t, true))),
                people = setup.people.filterKeys { key -> people.none { it.equals(key.trim(), true) } } + people.associateWith { t }
            ))
        }) {
            WellField(to, { to = it }, "Account name")
            Text("OR PICK ONE", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                picks.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { row.forEach { n -> PickChip("👤 $n", to == n) { to = n } } } }
            }
        }
    }
}

/** The app's popup: a white rounded card with its title and ✕, the content, then Cancel (or [second]) and a coloured main button. */
@Composable
internal fun AppPopup(
    title: String, action: String, onDismiss: () -> Unit, onAction: () -> Unit,
    second: String = "Cancel", onSecond: () -> Unit = onDismiss, content: @Composable ColumnScope.() -> Unit
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        // The theme's page colour with white fields on it, like the pages with their cards.
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(LocalPage.current).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                Box(Modifier.size(28.dp).lift(1.dp, CircleShape).clip(CircleShape).background(MaterialTheme.colorScheme.surface).clickable { onDismiss() }, contentAlignment = Alignment.Center) { Text("✕", fontSize = 12.sp) }
            }
            content()
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)).clickable { onSecond() }, contentAlignment = Alignment.Center) { Text(second, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(EmberTop).clickable { onAction() },
                    contentAlignment = Alignment.Center) { Text(action, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White) }
            }
        }
    }
}

/** A plain field in the popups and the add sheet: grey well, thin edge, hint inside. */
@Composable
internal fun WellField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, big: Boolean = false, number: Boolean = false,
    small: Boolean = false) {
    val style = TextStyle(fontSize = if (big) 20.sp else if (small) 12.sp else 14.sp, fontWeight = if (big) FontWeight.ExtraBold else FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
    Box(
        // White with a soft edge, like the search box: every popup's fields look the same.
        modifier.padding(top = if (small) 6.dp else 10.dp).fillMaxWidth().fieldEdge(RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = if (small) 7.dp else 11.dp)
    ) {
        // In the small field the hint is fainter, so it reads as "put it here", not as something already typed.
        if (value.isEmpty()) Text(hint, style = style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (small) 0.6f else 1f)), maxLines = 1)
        BasicTextField(
            value, { v -> onChange(if (number) v.filter { it.isDigit() || it == '.' } else v) }, singleLine = true, textStyle = style,
            cursorBrush = SolidColor(EmberTop), modifier = Modifier.fillMaxWidth(),
            keyboardOptions = if (number) androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal)
            else androidx.compose.foundation.text.KeyboardOptions.Default
        )
    }
}

/** A small tap-to-pick chip in the popups (ringed in orange when picked). */
@Composable
private fun PickChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (on) EmberTop else MaterialTheme.colorScheme.onSurface, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) EmberTop.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface)
            .border(1.dp, if (on) EmberTop else MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)).clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp)
    )
}

/** Ready accounts offered in New account: name, picture, and whether it holds people. */
private val accountPicks = mapOf(
    Side.EXP to listOf(
        "Food" to "🍛", "Transport" to "🚗", "Bills" to "💡", "Rent" to "🏠", "Mobile & Internet" to "📱", "Health" to "💊", "Education" to "📚",
        "Shopping" to "🛍️", "Personal care" to "💈", "Fees & Govt" to "🏛️", "Gifts & Charity" to "🎁", "Production" to "🏭"
    ),
    Side.INC to listOf("Salary" to "💼", "Rent received" to "🏘️", "Other income" to "💰"),
    Side.PARTY to listOf(Sides.CUSTOMERS to "👤", Sides.SUPPLIERS to "👤", Sides.STAFF to "👤", Sides.PEOPLE to "👤")
)

/** New account: type a name or pick a ready one, then Add. On Party it is a people account. */
@Composable
private fun AccountDialog(side: Side, have: Set<String>, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AppPopup("New account", "Add", onDismiss, { if (name.isNotBlank()) onSave(name) }) {
        WellField(name, { name = it }, "Account name")
        val picks = accountPicks[side].orEmpty().filter { it.first.lowercase() !in have }
        if (picks.isNotEmpty()) {
            Text("OR PICK ONE", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            // Two chips a row keeps every pick visible without a wrapping layout.
            Column(Modifier.heightIn(max = 190.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                picks.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { (n, icon) -> PickChip("$icon $n", name == n) { name = n } }
                    }
                }
            }
        }
    }
}

/** A one-field popup (a name to add inside an account, or a new business). */
@Composable
internal fun NamePopup(title: String, hint: String, onDismiss: () -> Unit, picks: List<String> = emptyList(), onSave: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AppPopup(title, "Add", onDismiss, { if (name.isNotBlank()) onSave(name.trim()) }) {
        WellField(name, { name = it }, hint)
        // Ready names (Groceries, Petrol…) to tap instead of typing.
        if (picks.isNotEmpty()) {
            Text("OR PICK ONE", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            Column(Modifier.heightIn(max = 190.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                picks.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { row.forEach { n -> PickChip("${iconFor(n)} $n", name == n) { name = n } } }
                }
            }
        }
    }
}

/**
 * A person's or thing's add buttons, as on its page and from the Cashbook's +: each one's word and colour, and the sheet
 * it opens (a fresh entry each call, so take it when the button is tapped).
 */
private fun addButtons(book: Book, name: String, staff: Boolean, crumb: String): List<Pair<Pair<String, Color>, AddReq>> {
    fun b(label: String, color: Color, t: Entry, qty: Boolean = false, money: Entry? = null) = ("+ $label" to color) to AddReq(t, label, color, crumb, qty, money)
    val income = book.side == Side.INC
    return when {
        !book.people -> listOf(b(if (income) "In" else "Out", if (income) GreenIn else RedSpend,
            cashTemplate(income).copy(category = if (income) Cat.TANKHWAH else book.cat ?: Cat.OTHER, item = name)))
        // Given: goods, or money paid to the customer (an advance back, a refund).
        income -> listOf(b("Received", GreenIn, template(Type.WAPIS_MILA, name)),
            b("Given", OweButton, template(Type.SALE, name).copy(category = Cat.SALES, item = ""), qty = true, money = template(Type.DIYA, name)))
        book.name == Sides.PEOPLE -> listOf(b("Paid", RedSpend, template(Type.DIYA, name)), b("Received", GreenIn, template(Type.WAPIS_MILA, name)))
        // Work: work or goods, or money they paid back.
        else -> listOf(b("Paid", RedSpend, template(Type.DIYA, name)),
            b("Work", OweButton, template(Type.PURCHASE, name).copy(category = if (staff) Cat.PRODUCTION else Cat.STOCK, item = ""), qty = true,
                money = template(Type.WAPIS_MILA, name)))
    }
}

/** What an add button opens: the blank entry, its word (Out, Paid, Work…), colour, where it goes, and whether it takes goods. */
/** What the add sheet saves: [template] (goods when [goods]); with [money], a Goods | Money switch saves that cash entry instead. */
private class AddReq(val template: Entry, val label: String, val color: Color, val crumb: String, val goods: Boolean, val money: Entry? = null,
    /** [template] is a saved entry being changed: the sheet opens filled, and Save keeps its id. */
    val edit: Boolean = false)

/** The add sheet opened on a saved entry, so changing looks the same as adding. */
private fun editReq(e: Entry, crumb: String): AddReq {
    val (label, color) = when (e.type) {
        Type.PURCHASE -> "Work" to OweButton
        Type.SALE -> "Given" to OweButton
        Type.DIYA -> "Paid" to RedSpend
        Type.WAPIS_MILA -> "Received" to GreenIn
        Type.KHARCHA -> "Out" to RedSpend
        Type.AAMDANI -> "In" to GreenIn
        Type.LIYA -> "Taken" to OweButton
        Type.WAPIS_DIYA -> "Paid back" to RedSpend
        Type.TRANSFER_IN -> "Transfer in" to GreenIn
        Type.TRANSFER_OUT -> "Transfer out" to RedSpend
    }
    // Qty and rate show only when they make the saved amount; else the amount itself is changed.
    val made = if (e.unit == "1000") e.qty / 1000 * e.rate else e.qty * e.rate
    return AddReq(e, label, color, crumb, goods = isTrade(e.type) && e.qty > 0 && kotlin.math.abs(made - e.amount) < 0.01, edit = true)
}

private val sheetDay = SimpleDateFormat("dd/MM/yyyy", Locale.US)
private val sheetTime = SimpleDateFormat("h:mm a", Locale.US)

/**
 * The add sheet from the bottom: amount (or goods, qty and rate for Work / Given, the last rate filling itself),
 * note, date and time, and Save in the kind's colour. A rate "per 1000" (bricks) counts thousands.
 */
@Composable
private fun AddSheet(r: AddReq, all: List<Entry>, onDismiss: () -> Unit, onDelete: () -> Unit = {}, onBack: (() -> Unit)? = null,
    /** From the +: a person's two kinds as a switch on top ([onKind] picks one), and the path and name over it. */
    kinds: List<AddReq> = emptyList(), head: Pair<String, String>? = null, onKind: (AddReq) -> Unit = {}, onSave: (Entry) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = LocalPage.current, dragHandle = null,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        AddBody(r, all, onDismiss, onDelete, onBack, kinds, head, onKind, onSave)
    }
}

/** What the add sheet holds; the +'s sheet shows it in place of its list, at the same height. */
@Composable
private fun AddBody(r: AddReq, all: List<Entry>, onDismiss: () -> Unit, onDelete: () -> Unit = {}, onBack: (() -> Unit)? = null,
    /** From the +: a person's two kinds as a switch on top ([onKind] picks one), and the path and name over it. */
    kinds: List<AddReq> = emptyList(), head: Pair<String, String>? = null, onKind: (AddReq) -> Unit = {}, onSave: (Entry) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val old = r.template.takeIf { r.edit }
    var amount by remember { mutableStateOf(old?.let { plain(it.amount) }.orEmpty()) }
    var note by remember { mutableStateOf(old?.note.orEmpty()) }
    var item by remember { mutableStateOf(old?.item.orEmpty()) }
    var qty by remember { mutableStateOf(old?.takeIf { r.goods }?.let { plain(it.qty) }.orEmpty()) }
    var rate by remember { mutableStateOf(old?.takeIf { r.goods }?.let { plain(it.rate) }.orEmpty()) }
    // The count's unit ("" each, "1000" per thousand, kg, bag…); per 1000 makes the rate one for a thousand.
    var unit by remember { mutableStateOf(old?.takeIf { r.goods }?.unit.orEmpty()) }
    val per1000 = unit == "1000"
    var date by remember { mutableLongStateOf(old?.date ?: System.currentTimeMillis()) }
    var cash by remember { mutableStateOf(false) }
    val goods = r.goods && !cash
    val out = isOut(r.template.type)
    val known = remember(all) { Goods.known(all) }
    fun pick(n: String) {
        item = n
        Goods.lastRate(n, r.template.person, out, all)?.let { rate = plain(it.rate); unit = it.unit }
    }
    val q = qty.toDoubleOrNull() ?: 0.0
    val rt = rate.toDoubleOrNull() ?: 0.0
    val total = if (goods) (if (per1000) q / 1000 * rt else q * rt) else amount.toDoubleOrNull() ?: 0.0
    // From the +: the picker's size, so the sheet does not jump between who and how much.
    Column((if (head != null) Modifier.heightIn(min = PICK_HEIGHT).padding(14.dp) else Modifier.padding(16.dp)).navigationBarsPadding().imePadding()) {
        if (head != null) PickHead(head.first, head.second, onBack ?: onDismiss, ("+ " + r.label to r.color).takeIf { kinds.size < 2 })
        else SheetHead((if (r.edit) "" else "+ ") + r.label, r.crumb, onBack, onDismiss)
        // The switches wear the fields' white and edge; the picked side its kind's colour, lightly.
        if (kinds.size > 1) Row(Modifier.padding(top = 12.dp).fillMaxWidth().fieldEdge(RoundedCornerShape(12.dp)).padding(3.dp)) {
            kinds.forEach { k ->
                val on = k.label == r.label
                Text("+ " + k.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    color = if (on) k.color else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) k.color.copy(alpha = 0.13f) else Color.Transparent)
                        .clickable { onKind(k) }.padding(vertical = 8.dp))
            }
        }
        if (r.money != null) Row(Modifier.padding(top = 12.dp).fillMaxWidth().fieldEdge(RoundedCornerShape(12.dp)).padding(3.dp)) {
            listOf((if (r.label == "Given") "Goods" else "Work") to false, "Money" to true).forEach { (label, v) ->
                val on = cash == v
                Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f) else Color.Transparent)
                        .clickable { cash = v }.padding(vertical = 8.dp))
            }
        }
        if (goods) {
            WellField(item, { item = it; known.firstOrNull { k -> k.equals(it.trim(), true) }?.let(::pick) }, if (r.label == "Given") "Item (type new or tap one)" else "Work (type new or tap one)")
            val hints = remember(item, known) { Goods.suggest(item, known) }
            if (hints.isNotEmpty()) LazyRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(hints) { h -> PickChip(h, item == h) { pick(h) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WellField(qty, { qty = it }, "Qty", Modifier.weight(1f), big = true, number = true)
                WellField(rate, { rate = it }, if (unit.isEmpty()) "Rate" else "Rate per " + (UNITS.firstOrNull { it.first == unit }?.second ?: unit).removePrefix("Per ").lowercase(),
                    Modifier.weight(1f), number = true)
            }
            LazyRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(UNITS) { (u, label) -> UnitChip(label, unit == u) { unit = u } }
            }
            Text(if (q > 0 && rt > 0) "Amount = " + fmt(q) + (if (per1000) " ÷ 1000" else "") + " × " + fmt(rt) + " = " + fmt(total) else "Amount = qty × rate",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
        } else WellField(amount, { amount = it }, "Amount", big = true, number = true)
        WellField(note, { note = it }, "Note (optional)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val c = cal(date)
            PickBox(sheetDay.format(Date(date)), Modifier.weight(1f)) {
                android.app.DatePickerDialog(context, { _, y, m, d -> date = cal(date).apply { set(y, m, d) }.timeInMillis },
                    c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
            }
            PickBox(sheetTime.format(Date(date)).replace("AM", "am").replace("PM", "pm"), Modifier.weight(1f)) {
                android.app.TimePickerDialog(context, { _, h, m -> date = cal(date).apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m) }.timeInMillis },
                    c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), false).show()
            }
        }
        Text(
            when {
                cash -> if (r.label == "Given") "Money paid to the customer. Goes in Cashbook too." else "Money they paid back. Goes in Cashbook too."
                r.label == "Given" -> "Money comes later with + Received."
                r.label == "Work" -> "Pay later with + Paid."
                else -> "Goes in Cashbook too."
            },
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp)
        )
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (r.edit) Box(Modifier.width(96.dp).height(42.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface).clickable { onDelete() },
                contentAlignment = Alignment.Center) { Text("Delete", color = RedSpend, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
            Box(
                Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(12.dp)).background(r.color).clickable {
                    if (total <= 0.0 || (goods && item.isBlank())) return@clickable
                    val now = System.currentTimeMillis()
                    val t = if (cash) r.money ?: r.template else r.template
                    onSave(t.copy(
                        id = old?.id ?: ("e" + System.nanoTime()), amount = total, note = note.trim(), date = date, createdAt = old?.createdAt ?: now,
                        item = if (goods) Goods.canonical(item, known) else t.item,
                        qty = if (goods) q else t.qty, rate = if (goods) rt else t.rate,
                        unit = if (!goods) t.unit else unit
                    ))
                },
                contentAlignment = Alignment.Center
            ) { Text("Save", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/** The units a count can be in (saved word to its label); Per 1000 counts thousands. */
internal val UNITS = listOf("" to "Each", "1000" to "Per 1000", "piece" to "Piece", "kg" to "Kg", "ton" to "Ton", "bag" to "Bag",
    "dozen" to "Dozen", "litre" to "Litre", "metre" to "Metre", "ft" to "Ft", "sqft" to "Sq ft", "box" to "Box")

/** One unit to tap: white with the fields' edge, dark when picked. */
@Composable
internal fun UnitChip(label: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.clip(shape).then(if (on) Modifier.background(MaterialTheme.colorScheme.onSurface) else Modifier.fieldEdge(shape))
            .clickable { onClick() }.padding(horizontal = 11.dp, vertical = 5.dp))
}

/** A saved entry opened to change, from anywhere in the app: the same sheet as adding, filled, with Delete. */
@Composable
internal fun EditSheet(e: Entry, all: List<Entry>, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Entry) -> Unit) =
    AddSheet(editReq(e, listOf(e.person.trim().ifBlank { e.category.label }, e.item.trim()).filter { it.isNotBlank() }.distinct().joinToString(" › ")), all, onDismiss, onDelete, onSave = onSave)

/** A grey box showing a date or time; tap to change it. */
@Composable
private fun PickBox(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.padding(top = 10.dp).fieldEdge(RoundedCornerShape(12.dp)).clickable { onClick() }.padding(horizontal = 12.dp, vertical = 11.dp)
    ) { Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

/** One line of the profit report: name and a small line, then the amount in its colour; tap opens its detail. */
@Composable
private fun ReportRow(title: String, sub: String, amount: String, color: Color, onClick: (() -> Unit)?) = Tight {
    Row(
        Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp).fillMaxWidth().height(IntrinsicSize.Min).lift(1.dp)
            .background(MaterialTheme.colorScheme.surface).then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
    ) {
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.Center) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (sub.isNotBlank()) Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        VerticalDivider(Modifier.fillMaxHeight(), color = Faint)
        Column(Modifier.width(96.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            FitText(amount, 14.sp, FontWeight.ExtraBold, color, Modifier.padding(horizontal = 4.dp))
            LocalCurrency.current.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Colours of the share bar, in this order for the biggest five; the rest is grey (Other). */
private val ShareColors = listOf(Color(0xFF2A78D6), Color(0xFFEB6834), Color(0xFF1BAF7A), Color(0xFFEDA100), Color(0xFFE87BA4))
private val ShareOther = Color(0xFFA8A29E)
private fun shareColor(i: Int) = ShareColors.getOrElse(i) { ShareOther }

/** One bar split by share: the five biggest in their colours, the rest together in grey, 2 apart. */
@Composable
private fun ShareBar(values: List<Double>) {
    val parts = values.take(5).mapIndexed { i, v -> v to shareColor(i) } + listOfNotNull(values.drop(5).sum().takeIf { it > 0 }?.let { it to ShareOther })
    Box(Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp).fillMaxWidth().lift(1.dp, RoundedCornerShape(14.dp))
        .clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
        Row(Modifier.fillMaxWidth().height(14.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            parts.filter { it.first > 0 }.forEach { (v, c) ->
                Box(Modifier.weight(v.toFloat()).fillMaxHeight().widthIn(min = 3.dp).clip(RoundedCornerShape(4.dp)).background(c))
            }
        }
    }
}

/** A row of a share list: icon, a colour mark and name with a thin bar of its share, the amount and its %. */
@Composable
private fun ShareRow(icon: String, name: String, v: Double, total: Double, mark: Color, ink: Color, i: Int, n: Int, onClick: () -> Unit) = Tight {
    val shape = sheetRow(i, n)
    val pc = if (total > 0) (v / total * 100).roundToInt() else 0
    Row(
        Modifier.padding(start = 10.dp, end = 10.dp, top = if (i == 0) 6.dp else 0.dp).fillMaxWidth().lift(1.dp, shape).clip(shape)
            .background(MaterialTheme.colorScheme.surface).clickable { onClick() }.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(Well), contentAlignment = Alignment.Center) { Text(icon, fontSize = 16.sp) }
        Column(Modifier.weight(1f).padding(start = 11.dp, end = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(mark))
                Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
            }
            Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Well)) {
                Box(Modifier.fillMaxWidth((pc / 100f).coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(mark))
            }
        }
        Column(Modifier.widthIn(max = 120.dp), horizontalAlignment = Alignment.End) {
            MoneyText(fmt(v), 14.sp, FontWeight.ExtraBold, ink)
            Text("$pc%", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
    }
}

/** "+1,200" / "−1,200", or a plain 0 when there is nothing. */
private fun withSign(v: Double, sign: String) = if (v > 0.5) sign + fmt(v) else fmt(0.0)

/**
 * Report · Profit for the period: sales and other income less purchases and expenses. Then net worth today: cash in
 * hand, dues to get, stock and assets at cost, less what you owe. Every line opens its entries or people ([onOpen]
 * opens a person's khata in Party).
 */
@Composable
fun ProfitScreen(entries: List<Entry>, currency: String, setup: SideSetup, onBack: () -> Unit, onEdit: (Entry) -> Unit, onOpen: (book: String, kid: String) -> Unit) {
    val newest = remember(entries) { entries.sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.createdAt }) }
    var period by rememberSaveable { mutableStateOf("") }
    val per = remember(period, newest) { Period.decode(period) ?: Period.newestMonth(newest) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    // Inside Sales, Other income, Business costs or Expenses: the account picked, then the thing inside it.
    var open2 by rememberSaveable { mutableStateOf<String?>(null) }
    var open3 by rememberSaveable { mutableStateOf<String?>(null) }
    val picked = remember(newest, per) { newest.filter { per.has(it.date) } }
    val p = remember(picked) { Sides.profit(picked) }
    val worth = remember(entries, setup) { Sides.worth(entries, setup) }
    // Everyone with a balance, from every Party account: + they owe you, − you owe them.
    val people = remember(entries, setup) {
        Sides.books(Side.PARTY, entries, setup).flatMap { b -> Sides.kids(b, entries, setup).map { k -> b to k } }
    }
    val get = people.filter { it.second.balance > 0.5 }
    val pay = people.filter { it.second.balance < -0.5 }
    val plain = MaterialTheme.colorScheme.onSurface
    val pdf = LocalPdf.current
    val cur = LocalCurrency.current
    fun m(v: Double) = fmt(v) + if (cur.isBlank()) "" else " $cur"
    BackHandler { if (open3 != null) open3 = null else if (open2 != null) open2 = null else if (open != null) open = null else onBack() }
    LaunchedEffect(open) { open2 = null; open3 = null }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = barSpace(56.dp))) {
        val o = open
        when {
            o == "To get" || o == "To pay" -> {
                val list = if (o == "To get") get else pay
                val color = if (o == "To get") GreenIn else RedSpend
                item(key = "oh") { BackHead(o, "Cashbook › Report ›", { open = null }, {
                    pdf(PdfDoc(o, "Everyone, today", tables = listOf(PdfTable("", listOf("Name", "Account", "Amount"),
                        list.map { (b, k) -> listOf(k.name, b.name, m(kotlin.math.abs(k.balance))) }, listOf("Total", "", m(list.sumOf { kotlin.math.abs(it.second.balance) })), left = 2))))
                }) { SumCard(Triple(fmt(list.sumOf { kotlin.math.abs(it.second.balance) }), o, color), null, "", {}) } }
                if (list.isEmpty()) emptyNote("Nobody here.")
                list.forEachIndexed { i, (b, k) ->
                    item(key = "op" + b.name + k.name) {
                        ItRow("👤", k.name, b.name, fmt(kotlin.math.abs(k.balance)), Sides.balanceText(b, k.balance).second.lowercase(), color, i, list.size) { onOpen(b.name, k.name) }
                    }
                }
            }
            o == "Stock" -> {
                val list = Sides.items(entries, setup).filter { it.inStock > 0.5 }
                item(key = "sh") { BackHead(o, "Cashbook › Report ›", { open = null }, {
                    pdf(PdfDoc("Stock", "Today, at cost", tables = listOf(PdfTable("", listOf("Item", "In stock", "Cost"),
                        list.map { listOf(it.name, fmt(it.inStock), m(it.inStock * Sides.unitCost(it))) }, listOf("Total", "", m(worth.stock))))))
                }) { SumCard(Triple(fmt(worth.stock), "Stock, at cost", GreenIn), null, "", {}) } }
                if (list.isEmpty()) emptyNote("Nothing in stock.")
                list.forEachIndexed { i, x ->
                    item(key = "st" + x.name) { ItRow(iconFor(x.name), x.name, fmt(x.inStock) + " in stock", fmt(x.inStock * Sides.unitCost(x)), "at cost", plain, i, list.size, onClick = null) }
                }
            }
            o == "Cash in hand" || o == "Assets" -> {
                val cash = o == "Cash in hand"
                val list = if (cash) newest.filter { cashIn(it) || cashOut(it) } else newest.filter { it.type == Type.KHARCHA && it.category == Cat.ASSETS }
                val total = if (cash) worth.cash else worth.assets
                item(key = "ch") { BackHead(o, "Cashbook › Report ›", { open = null }, {
                    pdf(PdfDoc(o, "Today", listOf(m(total) to o), listOf(ledgerTable("", if (cash) listOf("Out", "In") else listOf("Cost"),
                        list.map { e -> e to (if (!cash) listOf(e.amount) else if (cashIn(e)) listOf(0.0, e.amount) else listOf(e.amount, 0.0)) },
                        { e -> (if (e.person.isNotBlank()) e.person + " · " else "") + e.item.ifBlank { e.category.label } }))))
                }) { SumCard(Triple(plusMinus(total).trimStart('+'), o, if (total < 0) RedSpend else GreenIn), null, "", {}) } }
                simpleLedger(
                    if (cash) listOf("Out" to RedSpend, "In" to GreenIn) else listOf("Cost" to RedSpend, "" to RedSpend),
                    if (cash) listOf(list.filter(::cashOut).sumOf { it.amount }, list.filter(::cashIn).sumOf { it.amount }) else listOf(total, 0.0),
                    list.map { e -> e to (if (cash && cashIn(e)) listOf(0.0, e.amount) else listOf(e.amount, 0.0)) },
                    { e -> (if (e.person.isNotBlank()) e.person + " · " else "") + e.item.ifBlank { e.category.label } },
                    onEdit
                )
            }
            o != null -> {
                val type = when (o) { "Sales" -> Type.SALE; "Other income" -> Type.AAMDANI; Sides.PURCHASES -> Type.PURCHASE; else -> Type.KHARCHA }
                val inn = type == Type.SALE || type == Type.AAMDANI
                val color = if (inn) GreenIn else RedSpend
                val all = picked.filter { it.type == type && it.amount > 0 && !(type == Type.KHARCHA && it.category == Cat.ASSETS) }
                // Where it went: accounts first (Food, Transport… or people), then the things inside (Expenses only), then the entries.
                fun key1(e: Entry) = when (type) {
                    Type.KHARCHA -> e.category.label
                    Type.AAMDANI -> source(e)
                    // Sales and Business costs: the Party account first (Customers, a workers' account…), then its people.
                    else -> if (e.person.isBlank()) (if (type == Type.SALE) "Cash sales" else "Cash purchases") else Sides.bookOf(e.person, entries, setup)
                }
                fun key2(e: Entry) = if (type == Type.KHARCHA) Sides.thingName(e) else e.person.trim().ifBlank { key1(e) }
                val deep = if (type == Type.AAMDANI) 1 else 2
                val level = if (open3 != null) 2 else if (open2 != null) 1 else 0
                val g1 = open2
                if (level < deep) {
                    val inside = if (g1 == null) all else all.filter { key1(it) == g1 }
                    val groups = inside.groupBy { if (g1 == null) key1(it) else key2(it) }
                        .map { (n, l) -> n to l.sumOf { it.amount } }.sortedByDescending { it.second }
                    val total = groups.sumOf { it.second }
                    val trade = type == Type.SALE || type == Type.PURCHASE
                    stickyHeader { TabHead {
                        BackHead(g1 ?: o, "Cashbook › Report ›" + (if (g1 != null) " $o ›" else ""), { if (g1 != null) open2 = null else open = null }, {
                            pdf(PdfDoc(g1 ?: o, (if (g1 != null) "$o · " else "") + per.label(), listOf(m(total) to (g1 ?: o)), listOf(PdfTable("", listOf("", "Amount", "Share"),
                                groups.map { (n, v) -> listOf(n, m(v), if (total > 0) "${(v / total * 100).roundToInt()}%" else "") }, listOf("Total", m(total), "100%")))))
                        }) {
                            SumCard(Triple(fmt(total), g1 ?: o, color), null, "", {})
                        }
                        PeriodChips(newest, per) { period = it.encode() }
                    } }
                    if (groups.isEmpty()) emptyNote("Nothing in this period.")
                    else item(key = "share") { ShareBar(groups.map { it.second }) }
                    groups.forEachIndexed { i, (n, v) ->
                        item(key = "g$n") {
                            ShareRow(if (trade) (if (g1 == null) "👥" else "👤") else if (g1 == null && type == Type.KHARCHA) Cat.entries.firstOrNull { it.label == n }?.icon ?: iconFor(n) else iconFor(n, inn),
                                n, v, total, shareColor(i), color, i, groups.size) { if (g1 == null) open2 = n else open3 = n }
                        }
                    }
                    return@LazyColumn
                }
                val list = all.filter { key1(it) == g1 && (deep < 2 || key2(it) == open3) }
                val t = open3 ?: g1 ?: o
                val total = list.sumOf { it.amount }
                item(key = "dh") {
                    BackHead(t, "Cashbook › Report › $o ›" + (if (open3 != null) " $g1 ›" else ""), { if (open3 != null) open3 = null else open2 = null }, {
                        pdf(PdfDoc(t, per.label(), listOf(m(total) to t), listOf(ledgerTable("", listOf(o), list.map { it to listOf(it.amount) },
                            { e -> (if (e.person.isNotBlank()) e.person + " · " else "") + if (e.qty > 0) personLine(e) else e.item.ifBlank { e.category.label } }))))
                    }) {
                        SumCard(Triple(fmt(total), t, color), null, "", {})
                    }
                }
                val label = when (o) { "Sales" -> "Sales"; "Other income" -> "In"; Sides.PURCHASES -> "Work"; else -> "Out" }
                simpleLedger(
                    if (inn) listOf("" to color, label to color) else listOf(label to color, "" to color),
                    if (inn) listOf(0.0, total) else listOf(total, 0.0),
                    list.map { e -> e to (if (inn) listOf(0.0, e.amount) else listOf(e.amount, 0.0)) },
                    { e -> (if (e.person.isNotBlank()) e.person + " · " else "") + if (e.qty > 0) personLine(e) else e.item.ifBlank { e.category.label } },
                    onEdit
                )
            }
            else -> {
                stickyHeader { TabHead {
                    BackHead("Report · Profit", "Cashbook ›", onBack, {
                        val ex = picked.filter { it.type == Type.KHARCHA && it.category != Cat.ASSETS }.groupBy { it.category.label }
                            .map { (n, l) -> n to l.sumOf { it.amount } }.sortedByDescending { it.second }
                        pdf(PdfDoc("Profit report", per.label(), listOf(m(p.profit) to if (p.profit < 0) "Loss" else "Profit", m(worth.net) to "Net worth"), listOf(
                            PdfTable("Profit", listOf("", "Amount"), listOf(listOf("Sales", m(p.sale)), listOf("Other income", m(p.income)),
                                listOf(Sides.PURCHASES, "− " + m(p.work)), listOf("Expenses", "− " + m(p.spent))), listOf(if (p.profit < 0) "Loss" else "Profit", m(p.profit))),
                            PdfTable("Net worth · what you own", listOf("", "Amount"), listOf(listOf("Cash in hand", m(worth.cash)), listOf("To get", m(worth.toGet)),
                                listOf("Stock", m(worth.stock)), listOf("Assets", m(worth.assets)), listOf("To pay", "− " + m(worth.toPay))), listOf("Net worth", m(worth.net))),
                            PdfTable("Expenses by account", listOf("Account", "Amount", "Share"),
                                ex.map { (n, v) -> listOf(n, m(v), if (p.spent > 0) "${(v / p.spent * 100).roundToInt()}%" else "") })
                        )))
                    }) {
                        SumCard(Triple(fmt(kotlin.math.abs(p.profit)), if (p.profit < 0) "Loss" else "Profit", if (p.profit < 0) RedSpend else GreenIn),
                            Triple(fmt(p.sale + p.income), "Earned", GreenIn), "", {})
                    }
                    PeriodChips(newest, per) { period = it.encode() }
                } }
                item(key = "r1") { ReportRow("Sales", "goods given to customers", withSign(p.sale, "+"), GreenIn) { open = "Sales" } }
                item(key = "r2") { ReportRow("Other income", "salary, rent…", withSign(p.income, "+"), GreenIn) { open = "Other income" } }
                item(key = "r3") { ReportRow(Sides.PURCHASES, "work and goods from your Party accounts", withSign(p.work, "−"), RedSpend) { open = Sides.PURCHASES } }
                item(key = "r4") { ReportRow("Expenses", "home, bills…", withSign(p.spent, "−"), RedSpend) { open = "Expenses" } }
                item(key = "r5") { ReportRow("Profit", "", plusMinus(p.profit), if (p.profit < 0) RedSpend else GreenIn, null) }
                item(key = "nw") {
                    Text("NET WORTH · WHAT YOU OWN", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 14.dp, top = 14.dp, bottom = 4.dp))
                }
                item(key = "n1") { ReportRow("Cash in hand", "cash and bank, from the Cashbook", plusMinus(worth.cash).trimStart('+'), if (worth.cash < 0) RedSpend else GreenIn) { open = "Cash in hand" } }
                item(key = "n2") { ReportRow("To get", "money others owe you", withSign(worth.toGet, "+"), GreenIn) { open = "To get" } }
                item(key = "n3") { ReportRow("Stock", "goods in stock, at what they cost", withSign(worth.stock, "+"), GreenIn) { open = "Stock" } }
                item(key = "n4") { ReportRow("Assets", "laptop, car, machines… at cost", withSign(worth.assets, "+"), GreenIn) { open = "Assets" } }
                item(key = "n5") { ReportRow("To pay", "money you owe", withSign(worth.toPay, "−"), RedSpend) { open = "To pay" } }
                item(key = "n6") { ReportRow("Net worth", "what you are worth today", plusMinus(worth.net).trimStart('+'), if (worth.net < 0) RedSpend else GreenIn, null) }
                // At the end: the banner strip (one ad, never two stacked).
                item(key = "banner", contentType = "ad") { NativeAdCard("report-banner", Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp), small = true, banner = true) }
            }
        }
    }
}

/** A small field of the business page: its name inside as the hint, white with a soft edge. */
@Composable
private fun CompactField(value: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    BasicTextField(
        value, onChange, singleLine = true, textStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(EmberTop),
        modifier = modifier.height(36.dp).fieldEdge(RoundedCornerShape(10.dp)).padding(horizontal = 10.dp).wrapContentHeight(Alignment.CenterVertically),
        decorationBox = { f -> Box { if (value.isEmpty()) Text(hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1); f() } }
    )
}

/**
 * A business's own page, compact so it fits one screen: the details (name; your name and phone side by side; address),
 * small card-style chips and the card. An open business saves as it is typed and has Save image / Share card; a new one
 * ([isNew], from + Add business) ends with Cancel and Add business.
 */
@Composable
internal fun BusinessPage(
    name: String, info: BizInfo, onName: (String) -> Unit, onInfo: (BizInfo) -> Unit, onBack: () -> Unit,
    isNew: Boolean = false, onAdd: (String, BizInfo) -> Unit = { _, _ -> }
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var n by remember(name) { mutableStateOf(name) }
    var i by remember(info) { mutableStateOf(info) }
    val h = LocalHeader.current
    val colors = Triple(h.c1.toArgb(), h.c2.toArgb(), h.c3.toArgb())
    val appLogo = remember { runCatching { context.packageManager.getApplicationIcon(context.packageName).toBitmap(160, 160) }.getOrNull() }
    // The business's own logo when one was picked (Change logo), else the app icon.
    val logo = remember(i.logo) { i.logo.takeIf { it.isNotBlank() }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it) }.getOrNull() } ?: appLogo }
    val pickLogo = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val f = java.io.File(context.filesDir, "logo-${System.currentTimeMillis()}.png")
        runCatching { context.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } }
            .onSuccess { i.logo.takeIf { it.isNotBlank() }?.let { java.io.File(it).delete() }; i = i.copy(logo = f.absolutePath) }
    }
    // The cards on screen show sample words where nothing is typed yet; each is replaced as it is typed. The saved and
    // shared card has only what was typed.
    val sample = i.copy(owner = i.owner.ifBlank { "Your name" }, phone = i.phone.ifBlank { "Phone number" }, address = i.address.ifBlank { "Shop address" })
    val cards = remember(n, sample, colors, logo) { CardArt.STYLES.associateWith { CardArt.draw(it, n, sample, colors, logo) } }
    val card = cards[i.card] ?: cards.getValue(CardArt.STYLES.first())
    val real = remember(n, i, colors, logo) { CardArt.draw(i.card.takeIf { it in CardArt.STYLES } ?: CardArt.STYLES.first(), n, i, colors, logo) }
    LaunchedEffect(i) { if (!isNew) onInfo(i) }
    fun leave() { if (!isNew && n.isNotBlank() && n.trim() != name) onName(n.trim()); onBack() }
    BackHandler { leave() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = barSpace(56.dp))) {
        item(key = "bh") { BackHead(if (isNew) "New business" else n.ifBlank { "Business" }, "Business ›", { leave() }) {} }
        item(key = "df") {
            Column(Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp).fillMaxWidth().lift(1.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surface).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactField(n, "Business name", Modifier.fillMaxWidth()) { n = it }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactField(i.owner, "Your name (optional)", Modifier.weight(1f)) { i = i.copy(owner = it) }
                    CompactField(i.phone, "Phone (optional)", Modifier.weight(1f)) { i = i.copy(phone = it) }
                }
                CompactField(i.address, "Address (optional)", Modifier.fillMaxWidth()) { i = i.copy(address = it) }
            }
        }
        item(key = "cl") { SectionLabel("CARD STYLE") }
        item(key = "cp") {
            LazyRow(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(CardArt.STYLES) { st ->
                    val on = st == i.card
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { i = i.copy(card = st) }) {
                        androidx.compose.foundation.Image(
                            cards.getValue(st).asImageBitmap(), st,
                            Modifier.width(72.dp).height(41.dp).clip(RoundedCornerShape(6.dp)).border(2.dp, if (on) Ember else Color.Transparent, RoundedCornerShape(6.dp))
                        )
                        Text(st, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (on) Ember else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
        item(key = "cb") {
            androidx.compose.foundation.Image(
                card.asImageBitmap(), "Business card",
                Modifier.padding(start = 44.dp, end = 44.dp, top = 6.dp).fillMaxWidth().aspectRatio(1.75f).lift(10.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
            )
        }
        item(key = "cbt") {
            Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val shape = RoundedCornerShape(12.dp)
                Box(Modifier.weight(1f).height(40.dp).clip(shape).background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, shape).clickable {
                        if (isNew) onBack()
                        else {
                            val ok = saveImage(context, real, (n.ifBlank { "Business" }) + " card")
                            android.widget.Toast.makeText(context, if (ok) "✓ Saved to Pictures" else "Couldn't save the picture", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }, contentAlignment = Alignment.Center) { Text(if (isNew) "Cancel" else "Save image", fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                Box(Modifier.weight(1f).height(40.dp).clip(shape).background(EmberTop).clickable {
                    if (isNew) {
                        if (n.isBlank()) android.widget.Toast.makeText(context, "Type the business name", android.widget.Toast.LENGTH_SHORT).show()
                        else onAdd(n.trim(), i)
                    } else shareFile(context, (n.ifBlank { "Business" }) + " card.png", "image/png") { f ->
                        f.outputStream().use { real.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    }
                }, contentAlignment = Alignment.Center) { Text(if (isNew) "Add business" else "Share card", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White) }
            }
        }
        // Under the buttons: the business's own logo for its card (the app icon until one is picked).
        item(key = "logo") {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                val shape = RoundedCornerShape(12.dp)
                Box(Modifier.height(36.dp).clip(shape).background(MaterialTheme.colorScheme.surface).clickable { pickLogo.launch("image/*") }
                    .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) { Text("🖼  Change logo", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                if (i.logo.isNotBlank()) Box(Modifier.height(36.dp).clip(shape).clickable { java.io.File(i.logo).delete(); i = i.copy(logo = "") }
                    .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { Text("Remove", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}
