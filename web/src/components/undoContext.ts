import { createContext, useContext } from 'react';

/** How long an Undo stays on offer, unless the pointer or focus rests on it. Android waits as long. */
export const UNDO_MS = 5000;

/**
 * Offers to undo something just done: shows `message` with an Undo button for {@link UNDO_MS},
 * and runs `undo` if it is pressed. A new offer replaces the one showing.
 */
export type OfferUndo = (message: string, undo: () => void) => void;

/** A no-op outside an `UndoProvider`, so a component used elsewhere still works, just without the offer. */
export const UndoContext = createContext<OfferUndo>(() => {});

export function useOfferUndo(): OfferUndo {
  return useContext(UndoContext);
}
