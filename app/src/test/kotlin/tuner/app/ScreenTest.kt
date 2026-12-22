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
        page("home") { HomeScreen(listOf(whole, half), {}, {}, { opened = it }, {}, {}, { deleted = it }) }
        compose.onNodeWithText("4 of 9 strings measured. Tap to go on.").performClick(); assertEquals(half, opened)
        compose.onAllNodesWithText("Delete")[0].performClick(); assertEquals(null, deleted)
        compose.onAllNodesWithText("Delete").onLast().performClick(); assertEquals(whole, deleted)
    }
    @Test fun homeEmpty() = page("home-empty") { HomeScreen(emptyList(), {}, {}, {}, {}, {}, {}) }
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
    @Test fun result() { page("result") { ResultScreen(whole, whole.curve()!!, {}, {}) }; compose.onNodeWithText("Tune freely on this curve").assertIsDisplayed() }
}
