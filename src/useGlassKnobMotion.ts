import { useCallback, useRef, useState } from 'react';
import { estimateGlassPointerVelocity } from './pressVelocity';
import type { GlassPointerSample } from './pressVelocity';

/**
 * Value-driven motion for a control whose lens travels along a track.
 *
 * This is the shared core for GlassSwitch, GlassSlider and GlassTabLens. It owns
 * three things and nothing else: the value in 0..1, the track length in px, and
 * how much velocity the finger had when it let go. Every spring lives natively in
 * [GlassMotionDriver] — this hook never animates a number, so a fast drag cannot
 * produce a JS easing on top of the native one.
 *
 * The reference splits the same way: `DampedDragAnimation` writes its dragged
 * fraction straight through while a finger owns it and only springs on release,
 * so the hook reports `animate: false` during a drag and `animate: true` after.
 */
export interface GlassKnobMotion {
    /** "travel,trackLength,animate,velocity" for the native value channel. */
    valueEvent: string;
    /** Latest value in 0..1, for the controlled/uncontrolled parent. */
    value: number;
    /** Call on pointer down. */
    begin: (localX: number, timestamp: number) => void;
    /** Call on every move with the pointer position along the track, in px. */
    drag: (travelPx: number, timestamp: number) => void;
    /** Call on release with the point the value should settle to, in px. */
    release: (travelPx: number, trackLengthPx: number) => void;
    /** Set the value without a gesture (controlled prop, or a tap). */
    setValue: (value: number, trackLengthPx: number) => void;
}

const SAMPLE_WINDOW_MS = 100;

/**
 * @param initial initial value in 0..1
 * @param trackLengthPx travel range in px (track length minus the lens size)
 */
export function useGlassKnobMotion(initial = 0, trackLengthPx = 0): GlassKnobMotion {
    const [value, setValueState] = useState(initial);
    const [valueEvent, setValueEvent] = useState('');
    const samples = useRef<GlassPointerSample[]>([]);
    const track = useRef(trackLengthPx);
    const current = useRef(initial);
    const spoken = useRef(initial);

    const emit = useCallback((travelPx: number, lengthPx: number, animate: boolean, velocity: number) => {
        // A zero-length track means layout has not run yet, not that the value is zero.
        // Deriving the fraction from it would discard the caller's value and park the
        // lens at the start until something else happened to change it — invisible on a
        // switch, permanent on a controlled slider whose parent never changes.
        if (lengthPx > 0) {
            track.current = lengthPx;
            current.current = Math.min(1, Math.max(0, travelPx / lengthPx));
        }
        // The native prop is written on every frame: that is a Fabric prop update on
        // one view, not a React render, and it is what the spring needs.
        setValueEvent(`${travelPx},${lengthPx},${animate ? 1 : 0},${velocity}`);
        // The React state is what a parent and a sibling colour read. Writing it every
        // frame would re-render the control's whole subtree 120 times a second, so it
        // is quantised to 1/24 of the track: still smooth on a 20dp rail, and bounded
        // at 24 renders per full sweep no matter how fast the finger moves.
        const quantised = Math.round(current.current * 24) / 24;
        if (quantised !== spoken.current) {
            spoken.current = quantised;
            setValueState(current.current);
        }
    }, []);

    const begin = useCallback((localX: number, timestampMs: number) => {
        samples.current = [{ x: localX, y: 0, timeSeconds: timestampMs / 1000 }];
    }, []);

    const drag = useCallback((travelPx: number, timestampMs: number) => {
        const list = samples.current;
        const timeSeconds = timestampMs / 1000;
        list.push({ x: travelPx, y: 0, timeSeconds });
        // Keep only the window the velocity estimate reads, or the array grows for
        // the whole drag and a long one pays for the entire history on release.
        while (list.length > 0 && timeSeconds - list[0].timeSeconds > SAMPLE_WINDOW_MS / 1000) list.shift();
        emit(travelPx, track.current, false, 0);
    }, [emit]);

    const release = useCallback((travelPx: number, trackLengthPx: number) => {
        // Normalised value velocity, which is what the reference feeds its shear:
        // a flick across a short track must shear the lens as much as a slow drag
        // across a long one.
        const raw = estimateGlassPointerVelocity(samples.current).x;
        samples.current = [];
        const normalised = trackLengthPx > 0 ? raw / trackLengthPx : 0;
        emit(travelPx, trackLengthPx, true, normalised);
    }, [emit]);

    const setValue = useCallback((next: number, trackLengthPx: number) => {
        const clamped = Math.min(1, Math.max(0, next));
        track.current = trackLengthPx;
        // Animate only when there is a track to animate along. Before layout the
        // length is 0, and emitting a spring towards 0 would leave the lens parked at
        // the start until the next value change — which on a controlled slider is
        // never, because the parent's value did not change.
        emit(clamped * trackLengthPx, trackLengthPx, trackLengthPx > 0, 0);
    }, [emit]);

    return { valueEvent, value, begin, drag, release, setValue };
}
