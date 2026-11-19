# GlassSwitch — reference transcription and device result

Pinned reference `LiquidToggle` (`AndroidLiquidGlass`, Apache-2.0). Geometry in dp:
rail 64×28, thumb 40×24, inset 2, travel 20.

## The layering is inverted from what it looks like

The obvious reading of this control is "glass track, solid thumb". It is the
opposite, and getting it backwards is not a tuning problem — it changes what the
glass is:

| Element | Reference | Material |
|---|---|---|
| rail | `Box.clip(Capsule()).drawBehind { drawRect(lerp(off, on, fraction)) }` | flat colour, no glass |
| thumb | `drawBackdrop(combined(backdrop, scaled(trackBackdrop)))` | glass |

The thumb samples the scene **and** a scaled copy of the rail, so what it refracts is
the rail's colour magnified under it. That is why it reads as a lens sliding along a
rail rather than a bubble resting on one. An early implementation here made the whole
64×28 track the glass surface and put the thumb behind nothing; it renders a grey
capsule with a white blob, which is a different control.

## One fraction, four consumers

Everything reads `dampedDragAnimation.value` in the reference:

```
rail colour      lerp(trackColor, accentColor, fraction)
thumb position   graphicsLayer.translationX = lerp(padding, padding + dragWidth, fraction)
track sample     scale(lerp(2/3, 0.75, press), lerp(0, 0.75, press))
white overlay    drawRect(White.copy(alpha = 1 - press))
```

`press` is `dampedDragAnimation.pressProgress`, `spring(1f, 1000f, 0.001f)`.
At rest the vertical sample scale is **0** — the thumb shows no rail at all, which is
what makes it an opaque white pebble. Pressing opens the rail up inside it.

## What runs natively

The value and the press both live in `GlassMotionDriver`. Three additions were
needed and nothing else:

1. A **value spring** (`GlassSprings.value(threshold)` = ratio 1.0 / stiffness 1000,
   matching the reference's `valueAnimationSpec`) integrating `selectionProgress`.
   `dragValueTravel` writes straight through for the finger-down path, because the
   reference's `onDrag` calls `snapTo` and a spring there would read as input lag.
2. `animateValueTravel(travel, trackLength, velocity)` for the settle path, which
   inherits the drag velocity so a flick continues instead of snapping dead.
3. `trackSampleScaleX/Y` published from the same press spring that shears the thumb,
   via the already-present but previously uncalled
   `InteractionDeformation.toggleTrackSampleScale`.

The JS side holds no spring. `useGlassKnobMotion` emits `travel,trackLength,animate,
velocity` on the native prop and quantises its React state to 1/24 of the track, so a
fast sweep costs at most 24 renders rather than 120 per second.

## Device result

Redmi K70 Pro (`23117RK66C`), release APK. Tapping the switch at the end of a 20dp
travel, frames decoded from `switch-recording.mp4` at 60 fps: the thumb travels from
the rail's right end to its left over frames 30–41 and the rail colour lerps green to
grey across the same span. Frame 13 is the tap that precedes it; frames 50+ are the
settled state.

`switch-sequence.png` shows frames 29, 30, 31, 32, 34, 37, 41, 50. The thumb's left
edge moves monotonically and the rail darkens behind it in the same frames — the
colour does not arrive before the thumb, which is the failure the shared state
prevents.

## Reproduce

```bash
adb shell "input motionevent DOWN 975 1735; sleep 0.22; input motionevent UP 975 1735"
adb shell "input motionevent DOWN 700 1735; sleep 0.10; \
           input motionevent MOVE 850 1735; sleep 0.10; \
           input motionevent MOVE 1000 1735; sleep 0.06; \
           input motionevent UP 1000 1735"
```

Switch bounds on this device: first `[912,1692][1120,1783]`, second
`[912,1783][1120,1874]`, third `[912,1874][1120,1965]`.

## Known gap

The parity shader draws the rail and the thumb's magnified copy of it, but the
*rim* highlight on the thumb is one term rather than the reference's separate
outer-highlight and inner-shadow layers. Visible parity at 3× zoom is close; at 1×
it is indistinguishable. Noted rather than silently claimed as exact.
