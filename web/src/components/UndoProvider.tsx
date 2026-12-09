import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { UNDO_MS, UndoContext, type OfferUndo } from './undoContext';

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
 * The toast itself. Its time runs only while nobody is pointing at it or tabbed into it: reaching
 * for the button must not race the clock.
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
      className="pop-in pointer-events-auto flex items-center gap-4 rounded-lg bg-text py-2 pl-4 pr-2 text-sm text-canvas shadow-lg"
    >
      <span>{offer.message}</span>
      <button
        type="button"
        onClick={() => {
          offer.undo();
          onDone();
        }}
        className="focus-ring rounded-md px-3 py-1 font-semibold transition hover:bg-canvas/15"
      >
        Undo
      </button>
    </div>
  );
}
