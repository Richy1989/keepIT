import type { ChecklistItemDto, NoteType } from '../../api/types';
import { SaveError } from '../../lib/apiError';
import { DraftSaver, type DraftTransport, type SavedNote } from './draftSaver';

/**
 * What this tab holds that the server doesn't have yet: edits of a note, and new notes whose save
 * failed. It outlives the editor, a visit to the settings and a lost session, and warns before the
 * page is closed over it. These are drafts, not fetched data: that stays in TanStack Query.
 *
 * Each belongs to the user who wrote it, and is neither shown nor sent while someone else (or
 * nobody) is signed in.
 */

/** What the composer holds. `id` is the note's from the start, so sending it twice makes one note. */
export interface NewNoteDraft {
  id: string;
  type: NoteType;
  title: string;
  body: string;
  items: ChecklistItemDto[];
  color: string;
  background: string | null;
  listIds: string[];
  files: File[];
}

/** Where the note was opened, to go back there. */
export interface NotePlace {
  noteId: string;
  view: 'active' | 'archived' | 'trashed' | 'reminders';
  listId: string | null;
}

export type UnsavedNote = { key: string; owner: string; title: string; error: SaveError } & (
  | { kind: 'edit'; saver: DraftSaver; place: NotePlace }
  | { kind: 'new'; draft: NewNoteDraft }
);

/** An edit that isn't a user's: a visitor's, on a public link. */
export const VISITOR = 'visitor';

interface OpenDraft {
  owner: string;
  saver: DraftSaver;
  place: NotePlace | null;
}

const drafts = new Map<string, OpenDraft>();
const newNotes = new Map<string, UnsavedNote & { kind: 'new' }>();
const listeners = new Set<() => void>();
let holds = 0;
let signedIn: string | null = null;
let visible: UnsavedNote[] = [];

export const subscribeUnsaved = (listener: () => void): (() => void) => {
  listeners.add(listener);
  return () => listeners.delete(listener);
};

/** The signed-in user's notes whose save failed. The same array until something changes. */
export const unsavedNotes = (): UnsavedNote[] => visible;

/** Who is signed in now; null for nobody. What they left unsaved is tried again. */
export function setDraftUser(userId: string | null): void {
  if (userId === signedIn) return;
  signedIn = userId;
  changed();
  if (userId) flushAll();
}

/** The draft of a note: the one still unsaved from before, or a new one from `note`. */
export function openDraft(
  owner: string,
  key: string,
  note: SavedNote,
  transport: DraftTransport,
  place: NotePlace | null = null,
): DraftSaver {
  const known = drafts.get(`${owner}/${key}`);
  if (known) return known.saver;

  const guard = <A, R>(send: (arg: A) => Promise<R>) => (arg: A) =>
    owner === VISITOR || owner === signedIn
      ? send(arg)
      : Promise.reject(new SaveError('Sign in again to save it.', 'unreachable'));
  const saver = new DraftSaver(note, {
    content: guard(transport.content),
    lists: transport.lists && guard(transport.lists),
  });
  saver.subscribe(() => {
    const { dirty, saving } = saver.getState();
    if (dirty || saving) drafts.set(`${owner}/${key}`, { owner, saver, place });
    else drafts.delete(`${owner}/${key}`);
    changed();
  });
  return saver;
}

/** Keeps a new note that isn't saved, with the reason. */
export function keepNewNote(owner: string, draft: NewNoteDraft, error: SaveError): void {
  const firstRow = draft.items.find((i) => i.text.trim())?.text;
  newNotes.set(draft.id, {
    kind: 'new',
    key: draft.id,
    owner,
    draft,
    error,
    title: titleOf(draft.title, draft.body || firstRow),
  });
  changed();
}

/** Drops a new note kept by {@link keepNewNote}: it was saved, reopened or given up. */
export function forgetNewNote(id: string): void {
  if (newNotes.delete(id)) changed();
}

/** Warns before the page is closed for something not in here, until the returned function is called. */
export function holdPage(): () => void {
  holds++;
  changed();
  return () => {
    holds--;
    changed();
  };
}

function flushAll(): void {
  for (const { saver } of drafts.values()) saver.flush();
}

function titleOf(title: string, text: string | undefined): string {
  const line = title.trim() || (text ?? '').trim().split('\n')[0] || 'Untitled note';
  return line.length > 60 ? `${line.slice(0, 60)}…` : line;
}

let warning = false;

function changed(): void {
  const edits = [...drafts].flatMap(([key, { owner, saver, place }]): UnsavedNote[] => {
    const { draft, error } = saver.getState();
    if (!error || !place || owner !== signedIn) return [];
    const text = draft.type === 'Checklist' ? draft.items.find((i) => i.text.trim())?.text : draft.body;
    return [{ kind: 'edit', key, owner, saver, place, error, title: titleOf(draft.title, text) }];
  });
  const next = [...edits, ...[...newNotes.values()].filter((n) => n.owner === signedIn)];
  // Every keystroke gets here; the banner only cares when what it shows changes.
  const same = (a: UnsavedNote, b?: UnsavedNote) => a.key === b?.key && a.error === b.error && a.title === b.title;
  if (next.length !== visible.length || next.some((n, i) => !same(n, visible[i]))) {
    visible = next;
    for (const listener of [...listeners]) listener();
  }

  const unsaved = drafts.size > 0 || newNotes.size > 0 || holds > 0;
  if (typeof window !== 'undefined' && unsaved !== warning) {
    warning = unsaved;
    // Only while there is something: a listener alone keeps a page out of the back/forward cache.
    if (unsaved) window.addEventListener('beforeunload', warn);
    else window.removeEventListener('beforeunload', warn);
  }
}

/** Asks before leaving, and sends what it can while the user reads the question. */
function warn(e: BeforeUnloadEvent): void {
  flushAll();
  e.preventDefault();
}

if (typeof window !== 'undefined') {
  window.addEventListener('online', flushAll);
  // Switching tab or app: on a phone the page may never come back.
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden') flushAll();
  });
}
