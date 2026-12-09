import type { NoteStateDto } from '../../api/types';
import { useOfferUndo } from '../../components/undoContext';
import { useSetNoteState } from './queries';

/**
 * Sets a note's per-user state (trash, restore, archive) and offers to undo it, as the Android
 * app does. These are the actions that take a note out of the view it is in, so the Undo is the
 * one way back short of going to find it.
 *
 * Undo sets the opposite of what was set, field by field: each is a toggle the caller flipped, so
 * the opposite is what the note had.
 */
export function useNoteStateWithUndo() {
  const setState = useSetNoteState();
  const offerUndo = useOfferUndo();

  return (id: string, state: NoteStateDto, message: string) => {
    setState.mutate({ id, state });
    // Offered at once, like the change itself: the edit is optimistic, and so is its Undo.
    offerUndo(message, () => setState.mutate({ id, state: opposite(state) }));
  };
}

function opposite(state: NoteStateDto): NoteStateDto {
  const back: NoteStateDto = {};
  if (state.isTrashed != null) back.isTrashed = !state.isTrashed;
  if (state.isArchived != null) back.isArchived = !state.isArchived;
  if (state.isPinned != null) back.isPinned = !state.isPinned;
  return back;
}
