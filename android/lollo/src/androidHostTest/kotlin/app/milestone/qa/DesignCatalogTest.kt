package app.milestone.qa

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.milestone.*
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The design tokens, shared components and drawings on one page per [Look], for
 * comparing them side by side: `catalog-tokens-…` and `catalog-drawings-…`. Every
 * theme in light and dark, then the drawings at 200% font and right to left.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2900dp-xhdpi")
class DesignCatalogTest(private val look: Look) {

    data class Look(val theme: AppTheme, val mode: DarkMode, val font: Float = 1f, val rtl: Boolean = false) {
        override fun toString() = listOfNotNull(
            theme.name.lowercase(), mode.suffix, "font${(font * 100).toInt()}".takeIf { font != 1f }, "rtl".takeIf { rtl },
        ).joinToString("-")
    }

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val jvmDefaults = JvmDefaultsRule()

    @Before
    fun setUp() {
        Locale.setDefault(Locale.US)
        org.robolectric.RuntimeEnvironment.setFontScale(look.font)
    }

    @Test
    fun tokens() {
        if (look.font != 1f || look.rtl) return
        page { TypeSamples(); ColorSamples(); CardSamples(); ControlSamples() }
        rule.shot("catalog-tokens-$look")
    }

    @Test
    fun drawings() {
        page { DrawingSamples() }
        rule.shot("catalog-drawings-$look")
    }

    private fun page(content: @Composable () -> Unit) {
        rule.setContent {
            LolloTheme(look.theme, look.mode, dynamicColor = false) {
                CompositionLocalProvider(LocalLayoutDirection provides if (look.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Column(
                        Modifier.fillMaxWidth().height(2900.dp).background(BgTop).padding(Space.Screen.dp),
                        verticalArrangement = Arrangement.spacedBy(Space.Screen.dp),
                    ) { content() }
                }
            }
        }
        rule.waitForIdle()
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> =
            (
                AppTheme.entries.flatMap { t -> listOf(Look(t, DarkMode.Light), Look(t, DarkMode.Dark)) } +
                    Look(AppTheme.Rose, DarkMode.Light, font = 2f) +
                    Look(AppTheme.Rose, DarkMode.Light, rtl = true)
                ).map { arrayOf(it) }
    }
}

@Composable
private fun TypeSamples() {
    SectionTitle("Type")
    FigureText("1:48", Type.FigureXl.merge(TabularFigures))
    FigureText("120", Type.FigureLg, unit = "kg")
    FigureText("28.2", Type.FigureMd, unit = "km")
    Row(horizontalArrangement = Arrangement.spacedBy(Space.Lg.dp)) {
        FigureText("5,970", Type.FigureSm, Modifier.weight(1f), unit = "kg")
        FigureText("5:46", Type.FigureSm, Modifier.weight(1f), unit = "/km")
    }
    Text("Headline: Heavy day", color = OnBgBody, style = Type.Headline)
    for ((name, style) in listOf(
        "Title: This block" to Type.Title, "CardTitle: Back squat" to Type.CardTitle, "BodyBold: Bench press" to Type.BodyBold,
        "Body: 4 sets of 3, ~2 reps left" to Type.Body, "CaptionBold: Predicted finish" to Type.CaptionBold,
        "Caption: Last 117.5 kg × 3" to Type.Caption, "Chip: Longest run" to Type.Chip,
    )) Text(name, color = OnBgBody, style = style)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorSamples() {
    SectionTitle("Colors")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.Md.dp), verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        for ((name, color) in listOf<Pair<String, Color>>(
            "accent" to Accent, "lift" to Lift, "accentFaint" to AccentFaint, "accentTint" to AccentTint,
            "nodeline" to NodeLine, "line" to LocalPalette.current.line, "card" to BgElevated, "sunken" to BgSunken,
        )) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(80.dp, 40.dp).background(color, AppShapes.Cell))
                Text(name, color = OnBgMuted, style = Type.ChipRegular)
            }
        }
    }
}

private val grade = EvidenceTagView(grade = EvidenceGrade.Strong, citation = "Citation", confidence = 0.8f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardSamples() {
    SectionTitle("Cards", trailing = "five looks")
    PlainCard { Text("PlainCard", color = OnBgBody, style = Type.Title); Text("One card per region of a screen.", color = OnBgMuted, style = Type.Body) }
    PlainCard(onClick = {}, selected = true) { Text("PlainCard, open in the detail pane", color = OnBgBody, style = Type.BodyBold) }
    EvidenceCard("EvidenceCard with its one question mark", grade)
    StatusCard(StatusTone.Info, "Plan note") { Text("StatusCard, info", color = OnBgBody, style = Type.Body) }
    StatusCard(StatusTone.Adjusted, "Adjusted today", footer = { StatusCardFooter("Resolve", {}, "Remove report") }) {
        Text("StatusCard, adjusted", color = OnBgBody, style = Type.Body)
    }
    StatusCard(StatusTone.Danger, "Pain", safety = true) { Text("StatusCard, danger", color = OnBgBody, style = Type.Body) }
    RowsCard { for (row in listOf("RowsCard, one row", "Another row")) Text(row, Modifier.padding(Space.Card.dp), color = OnBgBody, style = Type.Body) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) { TagTone.entries.forEach { Tag(it.name, it) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlSamples() {
    SectionTitle("Controls")
    ScreenHead("ScreenHead", "One line under the title.")
    SetupTrace(3, 8, 3 / 8f, Modifier.fillMaxWidth())
    PrimaryButton("Log set 1 of 4", {}, Modifier.fillMaxWidth(), minHeight = LargeControlHeight)
    Row(horizontalArrangement = Arrangement.spacedBy(Space.Md.dp), verticalAlignment = Alignment.CenterVertically) {
        SecondaryButton("Review sets", {})
        PrimaryButton("Done", {}, enabled = false)
        TextAction("Change", {}, chevron = true)
        DisclosureButton(expanded = false) {}
    }
    TwoSegmentRow("Lifts", "Runs", 0) {}
    ChoiceScaleRow(listOf("4+", "3", "2", "1", "0"), "2", { it }) {}
    FlowRow(horizontalArrangement = Arrangement.spacedBy(ChoiceChipGap)) {
        ChoiceChip("Easy", true, {})
        ChoiceChip("Long", false, {})
    }
    KeypadValueField("Weight", "kg", "117.5", active = true, invalid = false, min = 0.0, max = 500.0, decimals = 1, adjustments = listOf(-2.5, 2.5), {}, {})
    NumericKeypad(onKey = {}, onBackspace = {}, onDone = {})
}

private fun session(vararg done: Int) = listOf("Squat" to 4, "Bench" to 4, "Deadlift" to 3, "Row" to 3)
    .mapIndexed { i, (name, sets) -> TraceExercise(name, sets, done.getOrElse(i) { 0 }) }

private fun lift(done: Boolean, size: Float = 0.75f) = RidgeSession(TraceKind.Lift, size, "14", "sets", done)

private fun run(km: String, size: Float, done: Boolean) = RidgeSession(TraceKind.Run, size, km, "km", done)

private fun week(done: Int) = listOf(
    RidgeDay("Mo", "Monday, run, 6 km, done", listOf(run("6", 0.35f, done > 0))),
    RidgeDay("Tu", "Tuesday, lift, 14 sets", listOf(lift(done > 1)), today = true),
    RidgeDay("We", "Wednesday, rest day", emptyList()),
    RidgeDay("Th", "Thursday, run, 8 km, planned", listOf(run("8", 0.45f, false))),
    RidgeDay("Fr", "Friday, lift and run, planned", listOf(lift(false, 0.65f), run("4", 0.2f, false))),
    RidgeDay("Sa", "Saturday, rest day", emptyList()),
    RidgeDay("Su", "Sunday, run, 14.2 km, planned", listOf(run("14.2", 1f, false))),
)

private fun block(): List<BlockWeek> {
    fun days(done: Int) = listOf(
        listOf(BlockSession(TraceKind.Run, 0.4f, done > 0)), listOf(BlockSession(TraceKind.Lift, 0.8f, done > 1)), emptyList(),
        listOf(BlockSession(TraceKind.Run, 0.45f, done > 2)),
        listOf(BlockSession(TraceKind.Lift, 0.7f, done > 3), BlockSession(TraceKind.Run, 0.2f, done > 3)), emptyList(),
        listOf(BlockSession(TraceKind.Run, 1f, done > 4)),
    )
    return listOf("24 km" to 5, "26 km" to 5, "28.2 km" to 2, "Oct 19" to 0, "Oct 26" to 0, "Nov 2" to 0).mapIndexed { i, (total, done) ->
        BlockWeek(if (i == 5) "Lighter" else "Wk ${i + 1}", total, "Week ${i + 1}, $done of 5 sessions done", days(done), current = i == 2)
    }
}

/** A loop with a tail, as the core sends a run's route. */
private val loop = List(40) { i ->
    val a = i / 39.0 * 1.7 * PI
    listOf((500 + 480 * cos(a)).toInt(), (500 - 330 * sin(a)).toInt())
}.flatten()

@Composable
private fun DrawingSamples() {
    SectionTitle("SessionTrace")
    SessionTrace(session(1))
    SessionTrace(session(4, 2, 3))
    SessionTrace(session(4, 4, 3, 3))
    SessionTrace(listOf(TraceExercise("Squat", 4, 4, listOf(ShortSet(2, 4), ShortSet(3, 3))), TraceExercise("Bench", 4, 2, listOf(ShortSet(1, 10))), TraceExercise("Row", 3, 0)))
    SessionTrace(listOf(TraceExercise("Bulgarian split squat", 5, 5, listOf(ShortSet(3, 7), ShortSet(4, 6))), TraceExercise("Leg press", 5, 2), TraceExercise("Leg curl", 5, 0), TraceExercise("Calf raise", 6, 0), TraceExercise("Crunch", 4, 0)))
    SectionTitle("RestTrace")
    RestTrace(0.4f, 3)
    RestTrace(1f, 3)
    SectionTitle("WeekRidge", trailing = "1 of 6 sessions done")
    WeekRidge(week(1))
    WeekRidge(week(2))
    SectionTitle("BlockRows", trailing = "week 3 of 6")
    BlockRows(block())
    SectionTitle("PlateStack, RouteThumb")
    PlainCard {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.Screen.dp), verticalAlignment = Alignment.CenterVertically) {
            PlateStack(listOf(20.0, 20.0, 10.0), WeightUnit.Kg)
            RouteThumb(loop)
            RouteThumb(emptyList())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.Screen.dp)) {
            PlateStack(listOf(45.0, 45.0, 45.0, 45.0, 45.0, 25.0, 10.0, 5.0, 2.5), WeightUnit.Lb)
            PlateStack(emptyList(), WeightUnit.Kg)
        }
    }
    SectionTitle("FinishTrace")
    FinishTrace(session(4, 4, 3, 3), Modifier.fillMaxWidth().height(230.dp))
    Row {
        FinishTrace(session(4, 4, 1), Modifier.weight(1f).height(180.dp))
        FinishTrace(listOf(TraceExercise("A", 9, 9), TraceExercise("B", 8, 8), TraceExercise("C", 9, 9)), Modifier.weight(1f).height(180.dp))
    }
    FinishTrace(session(4, 4, 3, 3), Modifier.fillMaxWidth().height(110.dp), bend = { 0.4f }, arrival = { 0f })
}
