import { useEffect, useRef, useState } from 'react';

const DURATION_MS = 400;
const easeOut = (t) => 1 - (1 - t) ** 3;

/** Tweens a number from its previous value to the new one, so a changed count reads as a change. */
export function useCountUp(target) {
  const [value, setValue] = useState(target);
  const from = useRef(target);

  useEffect(() => {
    if (typeof target !== 'number' || Number.isNaN(target)) {
      setValue(target);
      return undefined;
    }
    const reduce = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    const start = typeof from.current === 'number' ? from.current : 0;
    if (reduce || start === target) {
      from.current = target;
      setValue(target);
      return undefined;
    }
    let frame;
    const began = performance.now();
    const tick = (now) => {
      const t = Math.min(1, (now - began) / DURATION_MS);
      setValue(Math.round(start + (target - start) * easeOut(t)));
      if (t < 1) frame = requestAnimationFrame(tick);
      else from.current = target;
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [target]);

  return value;
}
