# Auftakt – concept

A standalone web app (not part of the Android app in this repository). UI language: German.

## Goal

Make *starting* cheap on days when starting is the hard part. A person opens the app, gets exactly
one small proposal, taps once, is counted in like a band, and hears the day turn into music.

## Anti-goals (the opposite of what is wanted)

A to-do list with overdue items. Streaks. Guilt wording. A wall of setup before first use. A screen
that needs typing in a low moment. Sound that starts without a tap. Claims that the app treats
anything. Data leaving the device unless the person switched that on.

## Mechanisms and what backs them

| Part | Basis | Honest status |
| --- | --- | --- |
| Small scheduled activities picked by energy and value, not mood | Behavioural activation | Studied for depression, mostly with therapist support (Cochrane CD013305: moderate certainty vs. usual care, short term) |
| Guess before, rate after | Behavioural experiment from CBT | Lower anticipated pleasure in depression is well documented; whether guesses are systematically wrong is mixed, so the app only reports the user's own numbers, in both directions |
| If-then anchors | Implementation intentions | Good evidence for goal attainment in general (Gollwitzer & Sheeran 2006) |
| Count-in, generated music, the record | Design idea | No study. Do not present as evidence |

## The loop

1. Open: today's record, the energy level (4 steps), one proposal.
2. "Kleiner" shrinks it, "Anderes" swaps it, "Selbst wählen" lists everything.
3. Tap a fret 0–10 (the guess) and the count-in starts. A second button skips the guess.
4. Count-in 1-2-3-4; "Stopp" leaves no trace.
5. Session: the band builds bar by bar, a thought can be parked, "Fertig" or "Aufhören"
   (both count: the start happened), "Verwerfen" for a slip.
6. "Und wirklich?" rating (skippable), then the new groove is cut into the record.

Edge cases: app closed mid-session (session is stored and offered again, after 6 h only the rating);
no audio or sound off (clock and visuals carry on); no storage (a notice says so); day ends at 04:00.

## Where the data lives

In the browser. Browser storage can be cleared, so a JSON backup file exists, and, where the host
offers it, an opt-in copy in the person's own account (a backup, not live sync between devices).
The entries include mood ratings, which is why the copy is off until asked for.

## Life areas are the band

Bewegung = drums, Versorgen = bass, Schaffen = guitar, Verbinden = voice, Auftanken = pads and clean
guitar. The record shows the notes that are actually played: angle = time in a 4-bar loop, one
revolution per loop, one ring per finished activity. A day without entries is drawn as a rest.

## Check plan

Unit tests for planner, store, insights and composer (`node --test`); browser run of the whole loop
on a phone viewport with real taps and screenshots; offline render of the audio checked for level,
tuning and clipping; MP3 decoded with ffmpeg. Only a person can judge how it sounds and whether it
helps.
