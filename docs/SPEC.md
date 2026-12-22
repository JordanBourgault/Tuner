# Piano tuner: V1 spec

For one user: a pianist tuning and maintaining their own piano. Guidance over settings.
Android, Kotlin, Jetpack Compose. No account, no network.

## 1. Engine

Reuse the engine of [Clavier Tuner](https://github.com/clavierhaus/clavier-tuner-foss) (Apache 2.0),
commit `c070deca39ca8e16a34183ca48210bbeca2db703`. Take the packages `dsp`, `measure`, `tuning`, `settings`, `audio`.
Leave its screens and `TuningController`; we write our own controller around our two wizards.
Keep its LICENSE and copyright notices, mark the files we change, and don't use its name or branding.

### Is it robust enough? Yes, with four rules

Checked on a plain JVM with **simulated** strings. All 247 of its own tests that can run here passed.
Its tests on real recordings could not run: the recordings are not published.
The owner's own piano has since been recorded and is a permanent test (section 9).
My tests are in `docs/engine-check/`.

| Checked | Result |
|---|---|
| Note detection, all 88 keys, up to 45 c flat, quiet room | 87-88 of 88 correct |
| Same, noisy room (10 dB) | 84-88 of 88 |
| Pitch and inharmonicity of one string | median error 0.01 c and 0.1 % |
| Live reading within 10 c of target | all 88 keys, none more than 0.5 c out |
| Targets from 8 sampled notes, uneven small upright | median error 0.6 c bass, 0.4 c middle, 1.6 c treble (95 %: up to 5.3 c) |

What it cannot do alone, and the rule that follows:

1. **More than 50 c flat, every note is named as its neighbour and samples are refused.**
   Given the piano's own pitch as reference, detection is right again (87-88 of 88).
   *Rule: the pitch check always comes first and sets the detection reference.*
2. **The fine reading goes blank from about 25 c off target.**
   *Rule: show the coarse reading from note detection when far off, and the fine reading when close. One display, no mode.*
3. **In the lowest octave the fundamental is sometimes misread by more than 1 c.**
   *Rule: in the bass, judge pitch from the higher partials, never the fundamental.*
4. **Extra samples hardly help** (treble median 1.64 c with 8 or with 11 notes plus A4).
   *Rule: sample 8 notes plus A4 and stop. From C6 up, invite an octave check by ear.*

## 2. Home

Saved pianos, each with its last tuning date and progress. Actions: **Continue** (if unfinished),
**Tune**, **Free tuning**, **Add piano**.

## 3. Free tuning

- Strike a note: name, cents flat/sharp, a needle, and a "steady" mark.
- Lock the note, or step to the next one, by hand.
- With a piano selected, targets come from its curve. Without one, equal temperament, and the screen says so.
- Adjustable A4 (default 440 Hz).

## 4. Learn wizard

1. **Piano:** name, grand or upright, A4.
2. **String layout:** highest 1-string note, highest 2-string note, first plain (not copper-wound) note.
   Prefilled with typical values, with a picture of what to look for.
3. **Pitch check:** play about 8 notes spread over the keyboard. No mutes needed.

   | Average flatness | What happens |
   |---|---|
   | under 10 c | Go on |
   | 10-40 c | Go on, and plan a rough pass before the fine one |
   | over 40 c | Rough pass first on a generic curve, then come back here to sample |
   | over 100 c | Same, with a warning: raise in stages, and consider a technician if strings are old or rusty |

4. **Sample** C1, C2, C3, A3, C4, C5, C6, G6 and A4, one string each, others muted. Any order.
   Accepted automatically when stable. A reading that doesn't fit its neighbours is asked for again.
5. **Result:** the curve, in one picture and one sentence. Save.

## 5. Tune wizard

**The unit is the string, not the note.** Each screen answers: which key, which string, where the mute goes,
which way to turn, when to stop.

Order: from the first plain note up to C8, then from the bass break down to A0. Unisons are finished on each note
before moving on. Targets don't depend on the order, so jumping around is always safe.

Steps for a 3-string note, with one wedge (confirm this pattern at the piano):

1. Wedge between centre and right. Tune the **left** string to the app.
2. Wedge on the far side of the right string. Tune the **centre** to the left, by ear.
3. Wedge out. Tune the **right** to the other two, by ear.

2-string notes use the same idea; 1-string notes need no mute.

**Next**
- As built: from C6 up two strikes must agree instead of one steady reading, and from C7 the tolerance is 3 c.
- As built: strikes are counted, but how firm they are is not checked.
- As built: "no beating" is only said after about two seconds of ring without movement, because strings 1-2 c apart stand still
  for more than a second between beats. Fast beats are heard as swings in loudness. In simulated pairs, 1-18 c apart is
  heard almost everywhere; from about 25-35 c apart the app may say nothing, and once (F2, 50 c) it wrongly said "no beating".
- App-tuned string: lights up when the reading is steady within tolerance (default 1.5 c) *after* firm test blows.
  The app asks for the blows, then reads again.
- As built: a string matched by ear shows which way to turn. Beating alone cannot say, so the two pitches in the sound are
  separated and the one nearer the first string's saved reading is taken for the first string. When the first string has
  itself slipped by about as much as the two are apart, the side can be wrong; the screen says to trust the ear.
- By-ear string: the user confirms. "Check this string" reads it alone, with the others muted.
- Always available: back, skip (listed at the end), redo, jump to a note.

**Wrong-pin guard:** if five strikes in a row read the same while still off (the app cannot feel the lever turn),
say "Stop: check the lever is on the right pin". This is the main way strings get broken.

**Rough pass (pitch raise):** as built, a toggle before tuning, preset from the pitch check, and offered straight after the check
when the piano is more than 40 c off (nothing needs to be measured first; it goes by an ordinary piano's curve).
- From A0 up to C8, the same wedge steps, 5 c tolerance, no test blows. Strings are found up to 300 c flat, and those matched to
  the first up to about 200 c from it.
- Overshoot is a share of the flatness of the keys around: middle 25 %, treble 30 %, one- and two-string keys 10 %, never beyond +30 c.
  Where they stand more than 100 c flat there is none, since a second pass is needed anyway.
- A string more than 70 c from where its neighbours were found: "check the key and the pin".
- Then a new pitch check, which leads on to another rough pass, to measuring, or to the fine tuning.
- Alternative offered for a piano far flat: a lower A4 (not under 415 Hz), so the strings move less.
- Strings measured more than 50 c off have their stiffness corrected for the tension they will have at pitch.
- Checked on real strings by slowing down recordings by 60-250 c; not yet on a piano that is really flat.

**End:** skipped notes, then a quick re-check of a few early notes for drift.

## 6. Saved data

One JSON file per piano, so it can be backed up or shared by hand.

- Piano: name, type, A4, string layout, notes
- Samples: key, pitch, inharmonicity, date
- Curve settings and engine version (targets are recomputed from samples, not stored as truth)
- Sessions: date, pass (rough/fine), pitch check, state of each string, position

Saved after every string.

## 7. Not in V1

Historical temperaments, stretch styles, app-tuned unisons as default, entropy optimisation, cloud, PDF reports, iOS.

## 8. Build order

1. **Free tuning** on the phone. Proves microphone, detection and reading on a real piano.
2. **Learn wizard** and saving.
3. **Tune wizard**, fine pass.
4. **Rough pass** and wrong-pin guard.

After step 1, record real notes from the piano (48 kHz WAV) and add them to the tests. Simulated strings don't
have false beats, sympathetic ringing or a phone microphone's weak bass, so this is the biggest open risk.

## 9. The owner's piano (grand, last tuned about 2 years ago, Galaxy S24+)

From a private recording (`piano.aac`, not in this repository) of every A, all strings sounding, so each figure is an average of a note's strings.
Compared with a curve computed from the same recording:

- With A4 at 441.1 Hz, A1 to A7 all lie within about 7 c of the curve. At 440 Hz the middle is about 4-7 c sharp.
  No rough pass is needed, so building it can wait until last.
- **A0 is about 50 c below its target** and is named G#0 unless the note is held.
- **A7 is not found by the engine at all.** `core/TopNotes` covers C7 to C8. A very soft A7 is still missed.
- Fading notes were taken for their overtones, and key-release thumps for low notes. `core/FreeTuner` asks for a new
  strike before it believes a new note.

The live reading is pointed at the string and not at its target, so it is fine at any distance; rule 2 is solved.

## 10. Status

- [x] Step 1, free tuning: works on the phone at the piano
- [x] Step 2, learn wizard and saving: built, tested with simulated strings. Not yet tried at the piano.
- [x] Step 3, tune wizard, fine pass, with a first wrong-pin guard: built, tested with simulated strings. Not yet tried at the piano.
- [x] Debug recording and replay: used for one session of 10 minutes (A#2, C4, A6; 22 Dec 2026). The replay gives what the phone showed.
- [x] Soft notes: the room level no longer creeps up under a ringing note, clicks no longer wipe a reading, and the last strike's answer
  is dropped after half a second. On that session second and third strings are shown about twice as long as before.
- [x] A string sounding alone is read by up to six of its overtones, each weighing as much as it is loud. On a recording of the owner's C3
  (22 Dec 2026) the overtone listened to faded away for a moment 2 s into the ring, and the needle swung by up to 12 c in the first
  second, by 8 c at the fade and by 5 c as the damper fell. The same recording now reads within 1 c throughout.
- [x] A string that beats by itself (A6 left, 2.5 c) is learned while it sounds alone and set aside. A third string sounding gives a
  warning and no direction. Not yet tried live.
- [x] Screens: a bar with "Main menu" over every screen but the menu itself; keys and notes are chosen on a drawn keyboard that shows what is
  tuned and skipped; the big button says what comes next; readings are large enough for the music desk.
- [x] Guitar, violin and ukulele: a plain tuner each, from a main menu one level above the pianos. Equal temperament, within 5 c, A4 kept
  per instrument (415-466 Hz). Any string is recognised, or its letter is tapped and it is found up to 6 semitones off. Plucked strings
  are read from their fundamental, 0.15 s after the pluck, until a hand stops them; bowed ones (violin, a choice) from the whole sound.
  Checked on two recordings of a ukulele; guitar and violin only on simulated strings.
- [x] Hearing a note: the strings of the instruments, and any note in free tuning (on the piano's curve when there is one). Carried by its
  overtones, as a phone's speaker gives little below 300 Hz. The microphone rests meanwhile. Heard and approved on the phone.
- [x] Step 4, rough pass (built, not yet used at a piano)

Build: `JAVA_HOME=~/.local/opt/jdk-21 ./gradlew :engine:test :core:test :app:testDebugUnitTest :app:assembleDebug`
