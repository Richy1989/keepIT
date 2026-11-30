import type { NoteDto } from '../../api/types';
import { compareSortKeys, keyBetween } from './sortKeys';

/**
 * The custom note order (issue #66), as pure functions the grid, the query cache and the tests
 * share. See ARCHITECTURE.md → "Custom note order" for the design; in short: the order is the
 * user's own (`NoteDto.sortKey`, per user like `isPinned`), the choice between it and latest first
 * is the synced `noteOrder` setting, and a move names the note's new neighbours.
 */

/** How the user's notes are ordered: most recently edited first, or where they dragged them. */
export type NoteOrder = 'updated' | 'custom';

/** The setting as stored, or latest first for a server from before it (which sends none). */
export const asNoteOrder = (value: unknown): NoteOrder => (value === 'custom' ? 'custom' : 'updated');

/** The views a note grid shows, as `NotesFilter['view']` names them. */
type View = 'active' | 'archived' | 'trashed' | 'reminders';

/** Whether a view follows the custom order. Reminders (soonest first) and trash (newest first) never do. */
export const followsOrder = (view: View): boolean => view === 'active' || view === 'archived';

/**
 * The comparator for a view, matching the server's `GetNotes`: reminders soonest-due first (pins
 * ignored); otherwise pinned first, then most recently updated — or, in the custom order, by key
 * (notes without one after those with, newest first).
 */
export function sortNotesFor(view: View, order: NoteOrder): (a: NoteDto, b: NoteDto) => number {
  if (view === 'reminders') {
    return (a, b) => (a.remindAtUtc ?? '').localeCompare(b.remindAtUtc ?? '');
  }
  const custom = order === 'custom' && followsOrder(view);
  return (a, b) => {
    if (a.isPinned !== b.isPinned) return a.isPinned ? -1 : 1;
    if (custom) {
      const byKey = compareSortKeys(a.sortKey, b.sortKey);
      if (byKey !== 0) return byKey;
    }
    const byUpdate = b.updatedAtUtc.localeCompare(a.updatedAtUtc);
    if (byUpdate !== 0 || !custom) return byUpdate;
    return a.id < b.id ? -1 : a.id > b.id ? 1 : 0;
  };
}

/** Which side of the card it was dropped on a note lands. */
export type DropSide = 'before' | 'after';

/** The neighbours a move names to the server (`MoveNoteDto`). */
export interface Neighbours {
  afterNoteId: string | null;
  beforeNoteId: string | null;
}

/**
 * The neighbours of `movedId` once it is dropped on `side` of `targetId` in `notes` (one section of
 * the grid, in reading order). The moved note may come from the other section (a drag across the
 * Pinned/Others line), in which case it isn't in `notes`. Null when the drop changes nothing: onto
 * itself, or into the place it already has.
 */
export function dropNeighbours(
  notes: readonly NoteDto[],
  movedId: string,
  targetId: string,
  side: DropSide,
): Neighbours | null {
  if (movedId === targetId) return null;
  const from = notes.findIndex((n) => n.id === movedId);
  const rest = notes.filter((n) => n.id !== movedId);
  const target = rest.findIndex((n) => n.id === targetId);
  if (target < 0) return null;

  const slot = side === 'before' ? target : target + 1;
  if (slot === from) return null; // the place it already has (never, coming from the other section)

  return {
    afterNoteId: slot > 0 ? rest[slot - 1].id : null,
    beforeNoteId: slot < rest.length ? rest[slot].id : null,
  };
}

/**
 * The key the server will most likely give a note dropped between `after` and `before`, for the
 * optimistic grid; null when it can't be predicted (a neighbour without a key yet, or keys that
 * tie), in which case the card waits for the server's answer.
 */
export function predictSortKey(after: NoteDto | undefined, before: NoteDto | undefined): string | null {
  if ((after && !after.sortKey) || (before && !before.sortKey)) return null;
  try {
    return keyBetween(after?.sortKey ?? null, before?.sortKey ?? null);
  } catch {
    return null;
  }
}

/** The key that puts a new note above every note in `notes`, as the server places one it creates. */
export function topSortKey(notes: readonly NoteDto[]): string | null {
  let first: string | null = null;
  for (const n of notes) if (n.sortKey && (first === null || n.sortKey < first)) first = n.sortKey;
  try {
    return keyBetween(null, first);
  } catch {
    return null;
  }
}
