# Testing guide

How to run the AR view so that results are reliable and repeatable.

## Before a session

- **Phone:** battery above 30% or plugged in, battery saver **off** (it throttles the GPU and lowers FPS), camera lens wiped clean. For sessions longer than about 15 minutes, keep it charging.
- **Screen:** Developer options → **Stay awake** keeps the screen on while charging, so it doesn't lock mid-test.
- **Room:** lights on and as even as possible. Avoid patches of direct sunlight and strong glare on glossy floors.
- **Logs and screenshots** (developers only): Wireless debugging on, then run `./tools/connect-phone.sh` on the development machine (see the README's developer section).

## Scanning a room

1. Open the app → **Start AR**. Tap **Measurements** at the top to open the panel, and wait until it shows `Tracking  tracking`.
2. Hold the phone at chest height, pointing about 45° down at the floor 1–2 m ahead.
3. **Move the phone sideways** slowly for 5–10 seconds: take a step, or sweep your arm. Turning on the spot isn't enough. ARCore judges distance from how the view shifts as the camera moves.
4. Grid colours: **cyan** = floor, **amber** = tables/beds, **pink** = walls, **grey** = ceilings. The sides and fronts of beds, desks and cabinets are not shown (see *Known limitations*).
5. **Walls:** stand 1–2 m away and sweep sideways along the wall, keeping edges, corners, switches or frames in view. Plain walls with no texture may not be detected; this is a known limitation of plane detection. Things standing in front of a wall, such as a laptop screen or cables on a desk, can make a detected wall appear in front of the real one. Keep the bare wall in view for a second or two: once measured depth agrees on where the wall is, the grid moves onto it, by up to 25 cm. As with marked walls, only the distance is corrected, not the direction.

Avoid: fast movement, covering the camera, pointing only at one blank surface, mirrors and glass, people or pets walking through the view.

## Placing furniture

1. Scan the floor first, including the spot where the piece should stand.
2. With **Furniture** chosen at the bottom, pick a piece and tap the floor. It appears at its real size; the size is shown while the piece is selected. If the hint says *"No floor found there yet"*, scan that spot a little longer.
3. Drag to move it. Twist with two fingers to turn it, or tap **Turn** for an eighth of a turn. **Done** deselects it and **Remove** takes it away; tap a placed piece to select it again.
4. Walk around it. Check that it stays on the same spot, that its shadow meets its feet, and that real furniture in front of it hides it.
5. Tap **Grids** to hide the grids for a clean view.

## Painting a wall

1. Stand 1.5–3 m from the wall with some of the floor scanned, and hold the bare wall in view for a second or two.
2. Choose **Paint**, then a pattern and a colour, and tap a **bare** part of the wall: the paint covers what has the colour of the wall where you tapped.
3. If the hint says *"No wall found there"*, point at the wall a moment longer and tap again, closer to a corner or to something on the wall. If that fails, mark the wall by hand (next section) and then paint it.
4. Check the edges: corners, the ceiling line, door frames, sockets, and furniture in front of the wall.

## Marking a plain wall

Walls without texture often aren't detected automatically. They can be marked by hand:

1. Scan the floor first, including the area right in front of the wall.
2. Choose **Mark wall** at the bottom of the screen.
3. Tap the floor **exactly where it meets the wall** (on the line at the base of the wall or skirting board). A small pink marker appears.
4. Tap a second point along the same base line, at least 20 cm away. The further apart the two taps, the more accurate the wall's direction; aim for 1 m or more. Taps 35 cm apart can leave the wall turned by several degrees, which puts it 20 cm or more off a few metres along.
5. The wall appears as a pink grid from the floor to the ceiling (or 2.8 m). With depth on, it's trimmed where the real wall ends and hidden behind furniture in front of it.
6. Hold the base of the wall in view for a second or two: once measured depth agrees on where the wall is, the marked wall moves onto it (by up to 25 cm; its direction stays as tapped). **Wall fit** shows how far the marked wall is from the real wall measured by depth (within ±3 cm is good). **Clear walls** removes all marked walls.

Tip: tap from 1–2 m away, looking at the base of the wall at an angle rather than straight down.

**Steps, pillars and recesses:** a marked wall is one flat face. Shallow steps (up to about 10 cm) are bridged, but a pillar or a deeper step is a separate face: mark its front, and each side if needed, with its own two taps. A marked wall extends about 3 m past your taps, and depth cuts it back to where the real wall ends, so tapping near the middle of a wall is enough.

**Fit readings** show "(NN% on surface)": the share of the view that saw the surface itself rather than furniture or curtains in front of it. Readings with a higher share are more trustworthy.

## Reading the debug panel

Tap **Measurements** at the top of the screen to show or hide it.

| Line | Meaning | Good value |
|---|---|---|
| FPS | Frames drawn per second. The view is only redrawn when the camera delivers a new image, so this matches the camera rate | ~30 (steady) |
| Tracking | ARCore state; when lost, the reason is shown and the bottom hint says what to do | `tracking` |
| Floors / Surfaces / Walls | Planes currently detected (walls: detected by ARCore, and marked by hand) | — |
| Height | Camera height above the detected floor | Matches a tape measure |
| Depth | Whether depth images are used to check the grids | `on` (supported phones) |
| Floor fit | Gap between the floor plane and the real floor measured by depth | Within ±2 cm |
| Wall fit | Gap between marked walls and the real walls measured by depth (+ = in front) | Within ±3 cm |
| Cube | Distance from the camera to the reference cube | — |

## Reporting a problem with a recording

When something looks wrong, a recording lets it be replayed and examined as often as needed. Test (debug) builds record every AR session automatically from the moment the AR screen opens, so there is nothing to start; the panel's **Session** line shows the time.

1. Start each session by pointing at the floor for a few seconds: a replay begins with an empty map, just like a fresh session.
2. When a problem appears, keep it in view for a few seconds and tap **Mark problem**. The session's recording is kept and the moment is marked in it. Taps and mode changes are recorded too, so placing furniture, painting, marking walls or placing the cube is fine.
3. Leave the AR screen when you are done; that saves the recording as `session-<date>-<time>-marked.mp4` (see the README's "Reporting a problem" for copying it off the phone).

Unmarked sessions are deleted after a while (the last 3 are kept), and a recording stops after 5 minutes: to record again, leave the AR screen and open it again.

## Accuracy checks

Record every result in `docs/experiments/` with: date, room, lighting, phone, distance, result.

- **Height:** after tracking starts, rest the phone on a stable edge (chair, table) with the camera facing the floor. Measure floor → camera lens with a tape and compare with **Height**.
- **Cube size:** place the 50 cm cube next to a real reference (a tape laid on the floor, or A4 sheets: 21.0 × 29.7 cm). Look from directly above and compare the edges.
- **Drift:** place the cube on a tile corner, walk around the room for 60 seconds, return to the same spot and measure how far the cube has moved from the corner.

## If surfaces or marks disappear

Once surfaces or walls have been found, if the camera sees almost nothing to track (a plain wall up close, the ceiling), the hint warns *"Little detail in view: tracking may be lost…"*. Turn towards a corner, an edge or some furniture straight away: ARCore is then estimating the phone's position from its motion sensors alone, and loses its place within a second or two.

ARCore sometimes loses its place, for example after fast movement or while pointed at a blank wall. It then starts a fresh map and puts everything found so far on hold, even though the panel still says `tracking`. The hint at the bottom then reads *"Lost track of part of the room…"*. When it finds its place again, it can put the floor 10–25 cm too low. The app then keeps the floor, and the furniture on it, where depth still measures it. Until the hint goes away, the floor grid can be patchy.

- Point the camera back at an area you've already scanned and hold it there for a few seconds. When ARCore recognises it, the old surfaces and marks come back.
- If they don't return after about 10 seconds of looking around the scanned area, reopen the AR screen and scan again.

## Known limitations

- **Walls without texture** often aren't detected automatically, and painting one can be refused because depth measures a blank wall poorly; mark them by hand.
- **Paint goes by the wall's colour and by depth.** Something flat on the wall in nearly the same colour, such as white paper on a white wall, can be partly painted. A thin, slightly jagged unpainted border can remain around objects in front of the wall, because the depth image is coarse.
- **Furniture** goes wherever you tap, on the floor or on top of a table or bed, and nothing stops a piece from being placed through a wall or another piece. Its edge can look ragged where a real object hides it. On phones without depth support, real objects don't hide it.
- **Room light** is estimated as overall brightness. Shadows always fall as if from a lamp overhead, not from the room's actual windows or lamps.
- **Doors, curtains, switchboards and other flat things on a wall** count as "wall" geometrically (they are flat and vertical). Where ARCore detects them on a marked wall they are hidden, because the marked wall replaces them. Paint leaves them out only where their colour or depth differs from the wall; telling them apart reliably needs the segmentation model planned next.
- **Furniture sides:** vertical surfaces whose top meets a table or bed, and any detected vertical surface that ends below 1 m, are treated as the side of furniture and not drawn. A real wall seen only below 1 m appears once more of it is scanned, or can be marked by hand.
- **Surface edges fill in as you scan:** past the part ARCore has tracked, grid is only drawn where depth has measured the surface over several frames. Look at an edge from a couple of angles for a second or two and it fills in; plain, textureless areas give no measurements and may stay unfilled.
- **Glossy or glass surfaces:** depth sees reflections in them rather than the surface. On a glossy table top the grid may stop short of the real edge; a glossy cabinet side that mirrors the floor can briefly look like more floor. On glossy floor tiles, depth reads the floor further away as raised: where measured depth finds such a nearly flat surface lower than 30 cm in front of the floor, the floor grid takes it for the floor itself. Where depth measured nothing, which is common on glossy tiles, the grid can have holes there. This also keeps the floor grid off a dark glossy furniture side that mirrors the floor, which depth can blend with its reflection into a low surface. A narrow gap (a few centimetres, sometimes more) can remain where furniture meets the floor and just past the edge of furniture close to the camera: there the depth image is too coarse and too smoothed to tell the floor from the furniture, and measured depth is too sparse to settle it.
- **Low objects with flat tops** (a box, a mattress on the floor) lower than 30 cm can get the floor grid on their tops where they stand in front of the floor and depth has measured the top. Their sides hide it as usual.
- **Surfaces less than about 25 cm above the floor count as floor**, because ARCore often places distant floor 10–15 cm too high. A low platform, or a step down to a balcony, is therefore drawn at the height of the main floor.
- **The floor can be placed a few centimetres too low** on plain, glossy tiles, where ARCore has little to track but reflections. In one session it was 5 cm too low, which makes furniture look about 5% smaller than it should, and lets the floor grid run a few centimetres up the base of doors and cupboards. To check, compare **Height** with a tape measure (see *Accuracy checks*): it reads too high by as much as the floor is too low. Scanning more of the floor from different positions, including its joints, edges and rugs, gives ARCore more to go by.
- **Soft, uneven tops** such as a made bed may get grid on only part of them. ARCore often finds only part of a bed as a surface, at the height of its pillows, and the grid spreads past that part only where measured depth finds the top no more than 10 cm lower. On a plain sheet, depth can read the side of the bed nearest the room lower still, and that strip stays without grid. For the same reason, something up to 10 cm lower right next to a bed or table (a bedside table almost as high as the bed) can get the same grid.
- **Small objects on the floor** (shoes, feet, cables) up to about 5 cm high can still pick up a little floor grid: depth can't separate them from the floor.

## Common mistakes

- Tapping before the panel says `tracking`: nothing is placed.
- Tapping a picture, a door or a curtain to paint the wall: the paint then follows that colour instead of the wall's.
- Switching apps or locking the screen mid-session: the session pauses and placed objects may shift. Reopen the AR screen if things look off.
- Starting while pointed at a blank wall or the ceiling: tracking is slow to start.
- Testing in dim light: tracking is lost with `insufficient light`.
- Moving to another room: go back and press **Start AR** again; the previous room's map doesn't carry over.
