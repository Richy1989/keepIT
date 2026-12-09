import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { UNDO_MS, UndoContext, type OfferUndo } from './undoContext';
import { UndoIcon } from './icons';

type Offer = { key: number; message: string; undo: () => void };

/**
 * Holds the one Undo offer on screen (see `useOfferUndo`). UI state, not server data: what an Undo
 * does goes through the same TanStack mutations as the action it reverses.
 *
 * The live region is always mounted, so screen readers hear each new message as it appears.
 */
export function UndoProvider({ children }: { children: ReactNode }) {
  const [offer, setOffer] = useState<Offer | null>(null);
  const nextKey = useRef(0);

  const offerUndo = useCallback<OfferUndo>((message, undo) => {
    setOffer({ key: nextKey.current++, message, undo });
  }, []);
  const dismiss = useCallback(() => setOffer(null), []);

  return (
    <UndoContext.Provider value={offerUndo}>
      {children}
      <div
        role="status"
        aria-live="polite"
        className="pointer-events-none fixed inset-x-0 bottom-4 z-[60] flex justify-center px-4"
      >
        {offer && (
          // Keyed, so a new offer starts its own five seconds rather than inheriting what is left.
          <UndoToast key={offer.key} offer={offer} onDone={dismiss} />
        )}
      </div>
    </UndoContext.Provider>
  );
}

/**
 * The toast itself, the web twin of Android's Undo snackbar: a rounded card on the inverse colours
 * that rises from the bottom, an Undo pill with its U-turn arrow, and a line along the bottom edge
 * that runs out with the time left. Its time runs only while nobody is pointing at it or tabbed
 * into it: reaching for the button must not race the clock. The line pauses with it, since it is
 * a CSS animation paused by the same flag.
 */
function UndoToast({ offer, onDone }: { offer: Offer; onDone: () => void }) {
  const [paused, setPaused] = useState(false);
  const remaining = useRef(UNDO_MS);

  useEffect(() => {
    if (paused) return;
    const started = Date.now();
    const timer = setTimeout(onDone, remaining.current);
    return () => {
      clearTimeout(timer);
      remaining.current -= Date.now() - started;
    };
  }, [paused, onDone]);

  return (
    <div
      onPointerEnter={() => setPaused(true)}
      onPointerLeave={() => setPaused(false)}
      onFocus={() => setPaused(true)}
      onBlur={() => setPaused(false)}
      className="rise-in pointer-events-auto relative flex w-full max-w-md items-center gap-3 overflow-hidden rounded-2xl bg-text py-2 pl-5 pr-2 text-sm text-canvas shadow-xl"
    >
      <span className="min-w-0 flex-1">{offer.message}</span>
      <button
        type="button"
        onClick={() => {
          offer.undo();
          onDone();
        }}
        className="focus-ring flex items-center gap-1.5 rounded-full bg-canvas/10 py-1.5 pl-3 pr-4 font-semibold transition hover:bg-canvas/20"
      >
        <UndoIcon className="text-base" />
        Undo
      </button>
      {/* Decoration only, so under reduced motion it is left out rather than snapped empty. */}
      <span
        aria-hidden="true"
        className="absolute inset-x-0 bottom-0 h-[3px] origin-left bg-accent motion-reduce:hidden"
        style={{
          animationName: 'kit-countdown',
          animationDuration: `${UNDO_MS}ms`,
          animationTimingFunction: 'linear',
          animationFillMode: 'forwards',
          animationPlayState: paused ? 'paused' : 'running',
        }}
      />
    </div>
  );
}
