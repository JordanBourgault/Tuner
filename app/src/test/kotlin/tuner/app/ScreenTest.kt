package tuner.app

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tuner.*
import java.io.File

/** Draws the screen as a phone would and checks what it says; pictures land in build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
class ScreenTest {
    @get:Rule val compose = createComposeRule()
    private var a4 = 0.0; private var locks = 0; private var steps = 0

    private fun show(t: Tuning, name: String, mic: MicrophoneState = MicrophoneState.RAW) =
        page(name) { FreeTuningScreen(AppState(Place.FREE, tuning = t, a4Hz = 441.0, microphone = mic), { a4 = it }, { locks++ }, { steps += it }, {}) }

    private fun page(name: String, content: @Composable () -> Unit) {
        compose.setContent { TunerTheme(content) }
        val f = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun waiting() { show(Tuning(), "waiting"); compose.onNodeWithText("Play a note").assertIsDisplayed(); compose.onNodeWithText("Hold note").assertIsNotEnabled() }

    @Test fun flat() {
        show(Tuning(58, -12.3, fine = true, sounding = true), "flat")
        compose.onNodeWithText("Flat: tighten").assertIsDisplayed(); compose.onNodeWithText("−12.3 cents").assertIsDisplayed()
        compose.onNodeWithText("Hold note").performClick(); compose.onNodeWithText("Up").performClick(); compose.onNodeWithContentDescription("Raise A4").performClick()
        assertEquals(1, locks); assertEquals(1, steps); assertEquals(441.5, a4, 1e-9)
    }

    @Test fun inTune() { show(Tuning(69, 0.4, fine = true, steady = true, sounding = true, locked = true), "in-tune"); compose.onNodeWithText("In tune").assertIsDisplayed(); compose.onNodeWithText("Release note").assertIsDisplayed() }

    @Test @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun landscapeRough() { show(Tuning(21, -62.0, sounding = true, locked = true), "landscape"); compose.onNodeWithText("≈ −62 cents").assertIsDisplayed(); compose.onNodeWithText("Up").assertIsDisplayed() }

    @Test @Config(qualifiers = "w320dp-h480dp-hdpi")
    fun smallPhoneNoMicrophone() { show(Tuning(), "small", MicrophoneState.FAILED); compose.onNodeWithText("Try again").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Up").performScrollTo().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp) }

    private val stiff = mapOf(24 to 3.3e-4, 36 to 2e-4, 48 to 2e-4, 57 to 2.5e-4, 60 to 3e-4, 69 to 7e-4, 72 to 9e-4, 84 to 3e-3, 91 to 5.5e-3)
    private val half = Piano("a", "Old upright", PianoType.UPRIGHT, samples = stiff.entries.take(4).map { Sample(it.key, 100.0, it.value, 0) })
    private val whole = Piano("b", "Living room grand", a4Hz = 441.0, pitchCheck = PitchCheck.NOTES.map { Heard(it, if (it == 40) -40.0 else 4.0) }, samples = stiff.map { Sample(it.key, 100.0, it.value, 0) })

    @Test fun home() {
        var opened: Piano? = null; var deleted: Piano? = null
        page("home") { HomeScreen(listOf(whole, half), {}, {}, { opened = it }, {}, {}, {}, { deleted = it }) }
        compose.onNodeWithText("4 of 9 strings measured. Tap to go on.").performClick(); assertEquals(half, opened)
        compose.onAllNodesWithText("Delete")[0].performClick(); assertEquals(null, deleted)
        compose.onAllNodesWithText("Delete").onLast().performClick(); assertEquals(whole, deleted)
    }
    @Test fun homeEmpty() = page("home-empty") { HomeScreen(emptyList(), {}, {}, {}, {}, {}, {}, {}) }
    @Test fun details() { page("details") { DetailsScreen(Piano("c", ""), {}, {}) }; compose.onNodeWithText("Next").assertIsNotEnabled() }
    @Test fun layout() { page("layout") { LayoutScreen(whole, {}, {}) }; compose.onNodeWithText("Next").assertIsDisplayed() }
    @Test fun pitchAsk() { page("pitch-ask") { PitchScreen(AppState(Place.PITCH, piano = half, heard = listOf(Heard(29, -12.0))), {}, {}, {}, {}, {}) }; compose.onNodeWithText("E2").assertIsDisplayed() }
    @Test fun pitchVerdict() {
        val at440 = whole.copy(a4Hz = 440.0)
        page("pitch-verdict") { PitchScreen(AppState(Place.PITCH, piano = at440, heard = at440.pitchCheck), {}, {}, { a4 = it }, {}, {}) }
        compose.onNodeWithText("Use 441.0 Hz").performClick(); assertEquals(441.0, a4, 0.0); compose.onNodeWithText("E2 stands apart", substring = true).assertIsDisplayed()
    }
    @Test fun sample() { page("sample") { SampleScreen(AppState(Place.SAMPLE, piano = half, sampling = 60, samplingStep = StringSampler.Step.AGAIN, justSampled = 57), {}, {}, {}) }; compose.onNodeWithText("Mute two", substring = true).assertIsDisplayed() }
    @Test @Config(qualifiers = "w320dp-h480dp-hdpi") fun sampleSmall() { page("sample-small") { SampleScreen(AppState(Place.SAMPLE, piano = half, sampling = 60, samplingStep = StringSampler.Step.DIFFERENT), {}, {}, {}) }; compose.onNodeWithText("G6").performScrollTo().assertIsDisplayed() }
    @Test fun result() { page("result") { ResultScreen(whole, whole.curve()!!, {}, {}, {}) }; compose.onNodeWithText("Tune this piano").assertIsDisplayed() }

    private val plan = tuningPlan(whole.layout)
    private fun at(m: Int, s: Int) = plan.first { it.midi == m && it.string == s }
    private var outcome: Outcome? = null; private var jumped = 0; private var alone: Boolean? = null
    private val underWay = whole.with(plan.take(21).fold(TuningRun(0)) { r, s -> r.with(s, if (s.midi == 43) Outcome.SKIPPED else Outcome.TUNED, 0.0, 0) })
    private fun tune(name: String, s: PlanStep, v: StringView, on: Boolean = false) = page(name) { TuneScreen(AppState(Place.TUNE, piano = underWay, curve = null, step = s, string = v, alone = on), { outcome = it }, {}, { jumped = it }, { alone = it }, {}) }
    private fun heard(c: Double) = Tuning(48, c, fine = true, sounding = true, locked = true)

    @Test fun tuneFlat() { tune("tune-flat", at(48, 1), StringView(heard(-7.4))); compose.onNodeWithText("Flat. Tighten.").assertIsDisplayed(); compose.onNodeWithText("Next").assertIsNotEnabled(); compose.onNodeWithText("Good enough").performClick(); assertEquals(Outcome.ACCEPTED, outcome) }
    @Test fun tuneBlows() { tune("tune-blows", at(48, 1), StringView(heard(0.3), StringTuner.Phase.BLOWS, 1)); compose.onNodeWithText("Firm strikes: 1 of 2").assertIsDisplayed() }
    @Test fun tuneReady() { tune("tune-ready", at(35, 1), StringView(heard(0.3), StringTuner.Phase.READY, 2)); compose.onNodeWithText("Next").performClick(); assertEquals(Outcome.TUNED, outcome) }
    @Test fun tuneStuck() { tune("tune-stuck", at(48, 1), StringView(heard(-9.0), hint = StringTuner.Hint.STUCK)); compose.onNodeWithText("right pin", substring = true).assertIsDisplayed() }
    @Test fun tuneByEar() { tune("tune-ear", at(48, 2), StringView(heard(1.0), beating = true, unison = Unison(4.2, -1, 2.2), trail = listOf(-14.0, -9.0, -6.5))); compose.onNodeWithText("The centre string is flat. Tighten.").assertIsDisplayed(); compose.onNodeWithText("Check alone").performClick(); assertEquals(true, alone); compose.onNodeWithText("They sound as one").performClick(); assertEquals(Outcome.BY_EAR, outcome) }
    @Test fun tuneEarUnsure() { tune("tune-ear-unsure", at(48, 3), StringView(heard(1.0), beating = true, unison = Unison(1.6, 0, 0.8), trail = listOf(5.0, 2.8))); compose.onNodeWithText("Turn the right string a hair", substring = true).assertIsDisplayed() }
    @Test fun tuneEarThird() { tune("tune-ear-third", at(48, 2), StringView(heard(1.0), unison = Unison(8.0, 0, 3.0, true))); compose.onNodeWithText("I hear another string too", substring = true).assertIsDisplayed() }
    @Test fun tuneEarTogether() { tune("tune-ear-together", at(48, 3), StringView(heard(0.2), beating = false, unison = Unison(0.4, 0, 0.0))); compose.onNodeWithText("together").assertIsDisplayed() }
    @Test @Config(qualifiers = "w320dp-h480dp-hdpi") fun tuneEarSmall() { tune("tune-ear-small", at(48, 2), StringView(heard(1.0), unison = Unison(2.2, 1, 1.0))); compose.onNodeWithText("The centre string is sharp. Loosen a hair.").performScrollTo().assertIsDisplayed() }
    @Test fun tuneKeys() { tune("tune-keys", at(48, 3), StringView()); compose.onNodeWithText("Keys").performClick(); compose.onNodeWithText("G2 –").assertExists(); compose.onNodeWithText("C5").performScrollTo().performClick(); assertEquals(72, jumped) }
    @Test @Config(qualifiers = "w320dp-h480dp-hdpi") fun tuneSmall() { tune("tune-small", at(100, 1), StringView(heard(-9.0))); compose.onNodeWithText("Next").assertIsDisplayed(); compose.onNodeWithText("Keys").assertIsDisplayed(); compose.onNodeWithText("Flat. Tighten.").performScrollTo().assertIsDisplayed() }
    private var rough: Boolean? = null
    private val sister = Piano("s", "Sister's piano", PianoType.UPRIGHT, pitchCheck = PitchCheck.NOTES.map { Heard(it, -86.0) })
    private fun roughly(name: String, s: PlanStep, v: StringView) = page(name) { TuneScreen(AppState(Place.TUNE, piano = sister.with(TuningRun(0, pass = Pass.ROUGH)), step = s, string = v), {}, {}, {}, {}, {}) }
    @Test fun roughFirstString() { roughly("rough-first", PlanStep(60, 1, 3), StringView(Tuning(60, -48.0, fine = true, sounding = true), aim = 21.0, found = -84.0)); compose.onNodeWithText("Flat. Tighten.").assertIsDisplayed(); compose.onNodeWithText("21 cents above its place", substring = true).assertIsDisplayed(); compose.onNodeWithText("Firm strikes", substring = true).assertDoesNotExist() }
    @Test fun roughFirstNear() { roughly("rough-near", PlanStep(60, 1, 3), StringView(Tuning(60, 3.0, fine = true, sounding = true), StringTuner.Phase.READY, aim = 21.0, found = -84.0)); compose.onNodeWithText("Near enough. On to the next.").assertIsDisplayed(); compose.onNodeWithText("Next").assertIsEnabled() }
    @Test fun roughSecondString() { roughly("rough-second", PlanStep(60, 2, 3), StringView(Tuning(60, 0.0, sounding = true), unison = Unison(92.0, -1, 14.0))); compose.onNodeWithText("flat. Tighten.", substring = true).assertIsDisplayed(); compose.onNodeWithText("92.0 cents apart").assertIsDisplayed() }
    @Test fun roughOddKey() { roughly("rough-odd", PlanStep(60, 1, 3), StringView(Tuning(60, -170.0, sounding = true), hint = StringTuner.Hint.ODD_KEY, aim = 21.0, found = -149.0)); compose.onNodeWithText("Check that you play", substring = true).assertIsDisplayed() }
    @Test fun roughEnd() { page("rough-end") { TuneEndScreen(sister.with(TuningRun(0, pass = Pass.ROUGH)), {}, {}, {}) }; compose.onNodeWithText("Check the pitch again").assertIsDisplayed(); compose.onNodeWithText("Now check the first keys", substring = true).assertDoesNotExist() }
    @Test fun roughAdvised() { var began = false; var low = 0.0; page("rough-advised") { PitchScreen(AppState(Place.PITCH, piano = sister, heard = sister.pitchCheck), {}, {}, { low = it }, {}, {}) { began = true } }; compose.onNodeWithText("Start a rough pass").performClick(); assertEquals(true, began); compose.onNodeWithText("Use 418.5 Hz").performScrollTo().performClick(); assertEquals(418.5, low, 0.0) }
    @Test fun roughIntroBeforeMeasuring() { rough = null; page("rough-intro") { TuneIntroScreen(sister) { rough = it } }; compose.onNodeWithText("Rough pass first").assertDoesNotExist(); compose.onNodeWithText("Begin the rough pass").performClick(); assertEquals(true, rough) }
    @Test fun roughOnHome() { page("rough-home") { HomeScreen(listOf(sister.with(TuningRun(0, pass = Pass.ROUGH)), whole), {}, {}, {}, {}, {}, {}, {}) }; compose.onNodeWithText("Rough pass: 0 of 88 keys", substring = true).assertIsDisplayed() }
    @Test fun tuneIntro() { page("tune-intro") { TuneIntroScreen(whole.copy(pitchCheck = PitchCheck.NOTES.map { Heard(it, -22.0) })) { rough = it } }; compose.onNodeWithText("Begin the rough pass").performClick(); assertEquals(true, rough); compose.onNodeWithText("Rough pass first").performClick(); compose.onNodeWithText("Begin").performClick(); assertEquals(false, rough); compose.onNodeWithText("A fine tuning now will slip", substring = true).assertIsDisplayed() }
    @Test fun tuneEnd() { page("tune-end") { TuneEndScreen(underWay, { jumped = it }, {}, {}) }; compose.onNodeWithText("G2").performClick(); assertEquals(43, jumped) }

    @Test fun recordingBand() { var marked = ""; page("rec-band") { androidx.compose.foundation.layout.Column { RecordingBand(Recording(192, 2)) { marked = it }; TuneScreen(AppState(Place.TUNE, piano = underWay, step = at(48, 2), string = StringView(heard(1.0), unison = Unison(4.2, -1, 2.2))), {}, {}, {}, {}, {}) } }; compose.onNodeWithText("3:12  2 marked").assertIsDisplayed(); compose.onNodeWithText("Not heard").performClick(); assertEquals("Not heard", marked) }
    @Test @Config(qualifiers = "w320dp-h480dp-hdpi") fun versionAtTheFoot() { page("home-version") { HomeScreen(listOf(whole), {}, {}, {}, {}, {}, {}, {}, "0.5+ (22 Dec 10:11:12)") }; compose.onNodeWithText("Version 0.5+ (22 Dec 10:11:12)").assertIsDisplayed() }
    @Test fun recordingCard() { var on = false; page("rec-card") { HomeScreen(listOf(whole), {}, {}, {}, {}, {}, {}, {}) { RecordingCard(false, Takes(2, 184_000_000), { on = it }, {}) } }; compose.onNodeWithText("2 recorded, 184 MB").performScrollTo().assertIsDisplayed(); compose.onNodeWithContentDescription("Debug recording").performClick(); assertEquals(true, on) }
}
