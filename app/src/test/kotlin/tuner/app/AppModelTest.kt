package tuner.app

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tuner.*
import kotlin.math.*

/** The whole learn wizard as a user walks it, with simulated strings for the microphone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppModelTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun strike(midi: Int, cents: Double, seconds: Double): FloatArray {
        val f = 440 * 2.0.pow((midi - 69) / 12.0 + cents / 1200); val b = 2e-4 * exp(0.05 * max(0, midi - 45)); val r = java.util.Random(midi.toLong())
        val ks = (1..(if (midi < 50) 16 else if (midi < 80) 7 else 3)).filter { it * f < 18000 }
        return FloatArray((seconds * 48000).toInt()) { i -> val t = i / 48000.0 - 0.3
            (0.0003 * (r.nextDouble() - .5) + if (t < 0) 0.0 else ks.sumOf { k -> 0.05 / k * exp(-t * (0.5 + 0.1 * k)) * sin(2 * PI * k * f * sqrt((1 + b * k * k) / (1 + b)) * t) }).toFloat() }
    }

    @Test fun learningAPianoFromStartToFinish() {
        val m = AppModel(app); val s = { m.state.value }; val typical = Curve.typical(440.0)
        m.addPiano(); m.editPiano { it.copy(name = " Grand ") }; m.detailsDone(); assertEquals(Place.LAYOUT, s().place)
        m.layoutDone(); assertEquals(Place.PITCH, s().place)
        m.skipKey()
        for (k in PitchCheck.NOTES.drop(1)) m.hear(strike(k, 5.0 + typical.stretch(k), 1.4))
        assertEquals(8, s().piano!!.pitchCheck.size); val v = PitchVerdict.of(s().piano!!.pitchCheck, 440.0)!!; assertEquals(5.0, v.average, 3.0)
        m.useA4(v.suggestedA4!!); assertEquals(0.0, PitchVerdict.of(s().piano!!.pitchCheck, s().piano!!.a4Hz)!!.average, 1.5)
        m.pitchDone(); assertEquals(Place.SAMPLE, s().place); assertEquals(24, s().sampling)
        val first = strike(24, 0.0, 3.0); m.hear(first); assertEquals(StringSampler.Step.AGAIN, s().samplingStep); m.hear(first)
        assertEquals(36, s().sampling)

        // the phone dies here: a new app still has the piano, and goes on where it stopped
        val n = AppModel(app); val z = { n.state.value }
        val half = z().pianos.single(); assertEquals("Grand", half.name); assertFalse(half.learned)
        n.continueLearning(half); assertEquals(Place.SAMPLE, z().place)
        for (k in Curve.SAMPLED.drop(1)) { assertEquals(k, z().sampling); val x = strike(k, 0.0, 3.0); n.hear(x); n.hear(x) }
        assertEquals(Place.RESULT, z().place); assertTrue(z().piano!!.learned)

        // measured again: it goes on to the next string, and can be left at any time
        n.measureAgain(z().piano!!); n.pitchDone(); assertEquals(24, z().sampling); n.hear(first); n.hear(first)
        assertEquals(Place.SAMPLE, z().place); assertEquals(36, z().sampling); n.showResult(); assertEquals(Place.RESULT, z().place)

        // tuned freely on its curve, a string on the curve reads zero
        n.freeTuning(z().piano); val a4 = z().piano!!.a4Hz; assertEquals(a4, z().a4Hz, 0.0)
        n.hear(strike(84, z().curve!!.stretch(84) + 1200 * log2(a4 / 440), 2.5)); assertEquals(84, z().tuning.midi); assertEquals(0.0, z().tuning.cents!!, 1.5)
        n.home(); assertTrue(z().pianos.single().learned); n.delete(z().pianos.single()); assertTrue(AppModel(app).state.value.pianos.isEmpty())
    }

    private fun learned(id: String) = Piano(id, id, samples = Curve.SAMPLED.map { Sample(it, 1.0, 2e-4 * exp(0.05 * max(0, it - 45)), 0) }).also { PianoStore(java.io.File(app.filesDir, "pianos")).save(it) }

    @Test fun tuningStopsAndGoesOnAndEnds() {
        val m = AppModel(app); val s = { m.state.value }; val p = learned("t")
        m.tunePiano(p); assertEquals(Place.TUNE_INTRO, s().place); m.beginTuning(); assertEquals(Place.TUNE, s().place); assertEquals(PlanStep(41, 1, 3), s().step)
        val on = strike(41, s().curve!!.stretch(41), 2.8); m.hear(on); assertEquals(StringTuner.Phase.BLOWS, s().string.phase); m.hear(on); m.hear(on); assertEquals(StringTuner.Phase.READY, s().string.phase)
        m.stringDone(Outcome.TUNED); assertEquals(PlanStep(41, 2, 3), s().step); assertEquals("a new string starts afresh", StringTuner.Phase.TUNE, s().string.phase)
        assertEquals(0.0, s().piano!!.run!!.results.single().cents!!, 1.5)
        val both = strike(41, s().curve!!.stretch(41), 2.8).let { a -> val o = strike(41, s().curve!!.stretch(41) - 5.0, 2.8); FloatArray(a.size) { (a[it] + 0.8f * o[it]) / 2 } }
        m.hear(both); assertEquals("the second string is flat", -1, s().string.unison!!.side); assertEquals(5.0, s().string.unison!!.apart, 0.7)
        m.checkAlone(true); assertTrue(s().alone); assertNull(s().string.unison); m.checkAlone(false); m.stringDone(Outcome.BY_EAR)

        val n = AppModel(app); val z = { n.state.value }; val again = z().pianos.single(); assertEquals(2, again.run!!.results.size)
        n.tunePiano(again); assertEquals(PlanStep(41, 3, 3), z().step); n.stringDone(Outcome.BY_EAR); assertEquals(PlanStep(42, 1, 3), z().step)
        n.previousString(); assertEquals(PlanStep(41, 3, 3), z().step); n.jumpTo(42); n.stringDone(Outcome.SKIPPED); assertEquals(PlanStep(43, 1, 3), z().step)
        var left = 400; while (z().place == Place.TUNE && left-- > 0) n.stringDone(Outcome.ACCEPTED)
        assertEquals(Place.TUNE_END, z().place); n.jumpTo(42); repeat(3) { n.stringDone(Outcome.ACCEPTED) }; assertEquals(Place.TUNE_END, z().place)
        n.endTuning(); assertEquals(Place.HOME, z().place); assertNull(z().pianos.single().run); assertEquals(1, z().pianos.single().runs.size)
    }

    @Test fun aRecordedTuningReplaysAsItWasShown() {
        val m = AppModel(app); val s = { m.state.value }; val p = learned("rec"); assertTrue(s().canRecord); assertTrue(s().version, Regex("""0\.\d+(\+ \(.+\))?""").matches(s().version))
        m.record(true); m.tunePiano(p); m.beginTuning(); val c = s().curve!!.stretch(41)
        fun play(x: FloatArray) { for (i in x.indices step 1024) m.hear(x.copyOfRange(i, min(i + 1024, x.size))) }
        play(strike(41, c, 2.0)); m.mark("Wrong"); m.stringDone(Outcome.ACCEPTED)
        val both = strike(41, c, 2.0).let { a -> val o = strike(41, c - 5, 2.0); FloatArray(a.size) { (a[it] + 0.8f * o[it]) / 2 } }; play(both); val last = s().string
        assertEquals(Recording(4, 1), s().recording); m.home(); m.record(false); assertNull(s().recording); assertEquals(1, s().takes.count)
        val take = Take(java.io.File(app.noBackupFilesDir, "takes").listFiles()!!.single()); val parts = take.parts.filter { it.listening.what == "string" }
        assertEquals(listOf(1, 2), parts.map { it.listening.step!!.string }); assertEquals(last, take.replay(parts[1]).last().second); assertEquals(last, parts[1].shown.last().string); assertEquals(-1, last.unison!!.side)
        assertTrue(take.lines.first().event!!.endsWith("version ${s().version}"))
        assertTrue(parts[0].events.any { it.event == "mark: Wrong" }); m.deleteTakes(); assertEquals(0, s().takes.count)
    }

    @Test fun aPianoFarOutOfTuneGetsARoughPassAndIsCheckedAgain() {
        val far = Piano("far", "Sister", pitchCheck = PitchCheck.NOTES.map { Heard(it, -80.0) }).also { PianoStore(java.io.File(app.filesDir, "pianos")).save(it) }
        val m = AppModel(app); val s = { m.state.value }; val typical = Curve.typical(440.0)
        m.continueLearning(far); assertEquals(Place.PITCH, s().place); assertEquals("the advice, not a new check", 8, s().heard.size)
        m.roughIntro(); assertEquals(Place.TUNE_INTRO, s().place); m.beginTuning(true); assertEquals(PlanStep(21, 1, 1), s().step); m.jumpTo(60)
        m.hear(strike(60, typical.stretch(60) - 80, 2.4)); assertEquals(-80.0, s().string.found!!, 3.0); assertEquals(20.0, s().string.aim, 1.0); assertEquals(-100.0, s().string.tuning.cents!!, 4.0)
        m.hear(strike(60, typical.stretch(60) + 20, 2.4)); assertEquals(StringTuner.Phase.READY, s().string.phase); m.stringDone(Outcome.TUNED)
        s().piano!!.run!!.results.single().let { assertEquals("saved from its place, not from the aim", 20.0, it.cents!!, 3.0); assertEquals(-80.0, it.found!!, 3.0) }
        val both = strike(60, typical.stretch(60) + 20, 2.4).let { a -> val o = strike(60, typical.stretch(60) - 75, 2.4); FloatArray(a.size) { (a[it] + 0.8f * o[it]) / 2 } }
        m.hear(both); assertEquals(-1, s().string.unison!!.side); assertEquals(95.0, s().string.unison!!.apart, 5.0)

        // stopped and gone on with, though nothing is measured yet
        val n = AppModel(app); val z = { n.state.value }; n.tunePiano(z().pianos.single()); assertEquals(PlanStep(60, 2, 3), z().step)
        var left = 400; while (z().place == Place.TUNE && left-- > 0) n.stringDone(Outcome.ACCEPTED)
        assertEquals(Place.TUNE_END, z().place); n.endRoughPass(); assertEquals(Place.PITCH, z().place); assertTrue(z().heard.isEmpty()); assertNull(z().piano!!.run)
        for (k in PitchCheck.NOTES) n.hear(strike(k, typical.stretch(k) - 4, 1.6))
        assertFalse(PitchVerdict.of(z().piano!!.pitchCheck, 440.0)!!.rough); n.pitchDone(); assertEquals("now it can be measured", Place.SAMPLE, z().place); n.home()

        // one already measured goes straight on to the fine tuning
        n.tunePiano(learned("l")); n.beginTuning(true); n.endRoughPass(); repeat(8) { n.skipKey() }; n.pitchDone(); assertEquals(Place.TUNE_INTRO, z().place); n.beginTuning(); assertEquals(Pass.FINE, z().piano!!.run!!.pass); assertEquals(PlanStep(41, 1, 3), z().step)
    }

    @Test fun eachInstrumentKeepsItsOwnAAndIsRecorded() {
        fun play(m: AppModel, midi: Int, a4: Double) { val f = a4 * 2.0.pow((midi - 69) / 12.0); val x = FloatArray(72000) { i -> val t = i / 48000.0 - 0.3; if (t < 0) 0f else (1..6).sumOf { k -> 0.06 / k * exp(-t * k) * sin(2 * PI * k * f * t) }.toFloat() }; for (i in x.indices step 1024) m.hear(x.copyOfRange(i, min(i + 1024, x.size))) }
        val m = AppModel(app); val s = { m.state.value }; m.record(true); m.tuneInstrument(Instrument.VIOLIN); assertEquals(440.0, s().a4Hz, 0.0); m.setInstrumentA4(442.0)
        play(m, 62, 442.0); assertEquals(62, s().tuning.midi); assertEquals(0.0, s().tuning.cents!!, 1.0); m.chooseString(55); assertTrue(s().tuning.locked); assertNull(s().tuning.cents); m.chooseString(null); play(m, 76, 442.0); val last = s().tuning; assertEquals(76, last.midi)
        m.up(); assertEquals(Place.MENU, s().place); m.record(false); m.tuneInstrument(Instrument.GUITAR); assertEquals("the violin's A is its own", 440.0, s().a4Hz, 0.0); m.up()
        val n = AppModel(app); n.tuneInstrument(Instrument.VIOLIN); assertEquals(442.0, n.state.value.a4Hz, 0.0); n.freeTuning(); assertEquals("and not the piano's", 440.0, n.state.value.a4Hz, 0.0)
        val take = Take(java.io.File(app.noBackupFilesDir, "takes").listFiles()!!.single()); assertEquals(last, take.replay(take.parts.single { it.listening.what == "instrument" }).last().second.tuning); n.deleteTakes()
    }

    @Test fun aToneIsNeverMistakenForAString() {
        fun sine(hz: Double) = FloatArray(1024 * 60) { (0.1 * sin(2 * PI * hz * it / 48000)).toFloat() }
        fun AppModel.hears(x: FloatArray) { for (i in x.indices step 1024) hear(x.copyOfRange(i, i + 1024)) }
        val m = AppModel(app); val s = { m.state.value }; m.tuneInstrument(Instrument.GUITAR); m.hears(FloatArray(1024 * 10)); m.playTone(45); assertTrue(s().quiet); assertEquals(45, s().tone); m.hears(sine(110.0)); assertNull(s().tuning.cents)
        m.setInstrumentA4(442.0); assertEquals("goes on at the new pitch", 45, s().tone)
        m.playTone(null); assertNull(s().tone); assertFalse(s().quiet); m.hears(sine(110.5).copyOf(1024 * 15)); assertNull("the end of its own note", s().tuning.cents); m.hears(sine(110.5)); assertEquals(45, s().tuning.midi)
        m.playTone(40); m.chooseString(45); assertNull("its letter ends the tone", s().tone); m.chooseString(null); m.playTone(40); assertTrue(m.back()); assertNull(s().tone)
        m.tuneInstrument(Instrument.VIOLIN); assertTrue(s().bowed); m.playWithBow(false); m.up(); assertFalse(AppModel(app).also { it.tuneInstrument(Instrument.VIOLIN) }.state.value.bowed); m.tuneInstrument(Instrument.GUITAR); assertFalse(s().bowed)
        m.freeTuning(); m.hold(57); m.playTone(57); m.step(1); assertEquals("the tone follows the note", 58, s().tone); m.playTone(null); assertNull(s().tone); assertEquals(58, s().tuning.midi); m.home()
    }

    @Test fun measuringAgainEndsTheTuningUnderWay() {
        val m = AppModel(app); m.tunePiano(learned("r")); m.beginTuning(); m.stringDone(Outcome.ACCEPTED); m.measureAgain(m.state.value.piano!!)
        val p = AppModel(app).state.value.pianos.single(); assertNull(p.run); assertEquals(1, p.runs.single().results.size)
    }

    @Test fun backWalksTheWizardAndStopsAtHome() {
        val m = AppModel(app); m.addPiano(); assertTrue(m.back()); assertEquals(Place.HOME, m.state.value.place); assertTrue(m.back()); assertEquals(Place.MENU, m.state.value.place); assertFalse(m.back())
        assertTrue("nothing saved before it has a name", AppModel(app).state.value.pianos.isEmpty())
    }
}
