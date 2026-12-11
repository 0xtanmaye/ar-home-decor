# Project progress

What has been built so far, why it was built that way, how well it works, and what is left.
Last updated: 11 December 2026.

## Where the project stands

AR Home Decor is an Android app that shows, through the phone camera and in real time, how
furniture and wall paint would look in a real room. Accuracy is the main goal: things should have
their real size, stay where they are put, and be hidden by real objects in front of them.

| Part | State |
|---|---|
| Finding floors, tables, beds, walls and ceilings | Works; weaker on glossy floors and plain walls |
| Furniture at real size: place, move, turn, remove | First version: 12 pieces |
| Wall paint | First version: 10 colours, 5 patterns |
| Marking a plain wall by hand | Works |
| Recording and replaying sessions, for testing | Works |
| Photo mode, for phones without live AR | Not started |
| Formal accuracy experiment | Not started; only spot checks so far |

The first test build,
[v0.1.0](https://github.com/0xtanmaye/ar-home-decor/releases/tag/v0.1.0), was published on
11 December 2026. The [README](../README.md) explains how to install it.

## Terms used here

- **ARCore:** Google's library for augmented reality. It tracks the phone's position and finds
  flat surfaces.
- **Depth:** ARCore's estimate of how far away each part of the picture is. It comes smoothed,
  with gaps filled in, or **measured** (ARCore calls it raw depth), which has gaps but is more
  trustworthy.
- **Tracking loss:** ARCore no longer knows where the phone is, for example when the camera sees
  only a blank wall.
- **Replay:** running the app on a recorded session instead of the live camera. ARCore works
  everything out again each time, so two replays of one recording are close but not identical.

## How it works

1. ARCore tracks the phone and reports flat surfaces.
2. The app sorts level surfaces into floor and raised surfaces (tables, beds), because ARCore
   labels both the same.
3. Measured depth, collected over time, shows how far each surface really extends and where walls
   really stand.
4. Furniture and paint are drawn over the camera picture with Filament, Google's 3D renderer.
   Depth decides which real objects hide them.

The app is written in Kotlin with Jetpack Compose and runs on Android 7.0 or newer.

## Timeline

| Date (2026) | What was done |
|---|---|
| 11 November | Project set up. Live AR view with surface grids and a 50 cm reference cube. Floors told apart from raised surfaces. Walls marked by hand. Sessions recorded and replayed. Surface edges built up from measured depth. README and testing guide. |
| 12 November | Every test session recorded from its start, with a **Mark problem** button. More detailed logs. |
| 13 November | Fixed the whole floor turning into a "raised surface" after a tracking loss. Tools to replay all recordings and compare two builds. |
| 17 November | Marked walls move onto the real wall using measured depth. Warning shown before tracking is lost. |
| 7 December | Floor grid kept on glossy tiles that depth misjudges. Bed grid covers most of the bed. Replay testing takes about half the time. |
| 8 December | Floor grid kept off a glossy desk side that mirrors the floor. |
| 11 December | Furniture and wall paint. Detected walls move back onto the real wall. Misplaced pieces of floor no longer shown as tables. Floor kept at its measured height after a tracking loss. First test build published. |

## Key decisions

- **Native Android instead of Unity.** The development machine is a virtual machine without a
  graphics card, which doesn't suit Unity's editor. Working directly with ARCore also gives full
  access to its depth data.
- **Official libraries only.** ARCore, Filament and Jetpack Compose all come from Google.
  SceneView, a community library that combines ARCore and Filament, was passed over for this
  reason.
- **Measured depth checks ARCore's surfaces.** ARCore's outlines are rough, and it can misplace
  floors and walls by 10 cm or more. Most accuracy work has gone into deciding when depth is right
  and when ARCore is, since each is wrong at times.
- **Testing on recordings.** A problem seen once can be replayed, and a fix compared with the
  build before it on the same data. Changes are also replayed on other recordings, because a fix
  for one room can break another.
- **Physical reasons before tuned numbers.** With few recordings, a threshold that merely fits
  them would probably fail elsewhere. For example, surfaces up to 25 cm above the floor count as
  floor because that lies halfway between ARCore's usual error (10–15 cm) and the lowest furniture
  tops (about 35 cm).
- **Furniture models with a free licence.** All 12 come from Poly Haven under CC0, which allows
  any use, and have real dimensions.

## Results so far

All results come from one phone (Samsung Galaxy S23 Ultra) in one home, mostly from replays. They
show that the changes worked there. They don't yet show how accurate the app is in general.

### Accuracy spot checks

| Check | Result |
|---|---|
| Scale | Floor tiles measured 60.3 cm in the app: right to about 1%, assuming they are standard 60 cm tiles |
| Floor height | Right to about 1 cm in one session, about 5 cm too low in another, which makes furniture look about 5% too small |
| Furniture size | The armchair (82 × 99 × 102 cm) and the potted plant (70 × 66 × 84 cm) match their published sizes |
| Hand-marked wall | Stood 3–7 cm in front of the real wall; measured depth then moved it 2–6 cm |
| Detected wall | ARCore placed one 15–20 cm in front of the real wall; such walls are now moved back using measured depth |

### Speed

| Check | Result |
|---|---|
| Surface grids only, 11 November | 29.9 frames per second on average over 159 s; 7.4 ms of processor time per frame |
| With furniture and paint, 11 December | 30 frames per second on replays of two rooms |

The app draws once for each new camera image.

### Fixes, before and after

| Problem | Before | After |
|---|---|---|
| Whole floor shown as raised after a tracking loss | 40 s over three replays of one recording, 14 s in another | None, apart from brief patches of up to 4 m² |
| Pieces of floor turning raised when ARCore restores its map | 7 times over four replays | None |
| Holes in the floor grid on glossy tiles | Holes at both marked moments of the recording | Tiles covered at both moments |
| Glossy tiles shown as a raised surface | 11 s in 86 s of replay | 1 s in 152 s; 3 s in 104 s after a later change |
| Floor grid on a glossy desk side, a side effect of the glossy-tile fix | In 3 of 3 replays | In none of 3 |
| Distant floor shown as a table | For several seconds in the problem recording | Gone in 3 of 3 replays |
| Floor grid broken up after a tracking loss | Grid covered 22% of the picture (1 replay) | 34% and 36% (2 replays), and about half as broken up |

Most of these rest on two or three replays each, so small differences mean little. The area of floor
hidden per second was measured too, but it is left out: on glossy tiles it ranged from 0.78 to
1.21 m² between replays of the same build, too much to show whether a change helped.

The warning before a tracking loss came 2 seconds ahead of each of 6 losses in two recordings, with
no false warnings.

The 146 automated unit tests all pass. They cover the calculations, not the camera or the drawing.

## Tried and left out

| Idea | Why it was left out |
|---|---|
| Moving the floor to the height depth measures | It would have raised a correct floor by 4–7 cm in another recording |
| Correcting a marked wall's direction from depth | The direction varied by 20° between readings |
| Letting measured depth overrule smoothed depth where furniture meets the floor | It recovered under a tenth of the missing floor and uncovered as much furniture |
| Using detected furniture sides to hide the floor behind them | ARCore doesn't find the part of a glossy side that mirrors the floor |
| Judging the floor's height after a tracking loss from all earlier measurements | ARCore sometimes moves its whole map, and the old measurements are then wrong; the latest readings now decide |

## Known limits

The testing guide has the [full list](testing-guide.md#known-limitations). The main ones:

- Plain walls often aren't found automatically and have to be marked by hand.
- On plain glossy tiles, the floor can be placed a few centimetres too low.
- The floor grid can be patchy while tracking is lost.
- Paint can cover something flat of nearly the same colour, such as white paper on a white wall,
  and can leave a thin unpainted edge around objects in front.
- Shadows fall as if from a lamp overhead, not from the room's real lights.

**Not tested yet:**

- other phones, especially ones without depth support
- other homes
- the latest floor fixes with the live camera (replays only so far)
- removing paint, and painting a hand-marked wall, with the live camera (replays only so far)

## What is left

In no fixed order:

- **Accuracy experiment:** tape-measure checks of height, size and drift in several rooms and on
  several phones, following the [testing guide](testing-guide.md#accuracy-checks).
- **Wall recognition:** a model that tells wall from door, curtain or picture, for cleaner paint
  edges and for plain walls.
- **Photo mode:** decorating a photo on phones that can't run live AR.
- **Floor height on glossy tiles:** a reliable way to notice and correct a floor placed too low.
- **Furniture suggestions:** optional, once the rest is solid.
