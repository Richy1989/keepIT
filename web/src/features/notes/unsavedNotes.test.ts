import { afterEach, describe, expect, it, vi } from 'vitest';
import { SaveError } from '../../lib/apiError';
import type { SavedNote } from './draftSaver';
import {
  forgetNewNote,
  keepNewNote,
  openDraft,
  setDraftUser,
  unsavedNotes,
  type NewNoteDraft,
} from './unsavedNotes';

const note: SavedNote = { type: 'Text', title: 'T', body: 'b', checklistItems: [], updatedAtUtc: '2026-01-01T00:00:00Z' };
const place = { noteId: 'n', view: 'active', listId: null } as const;
const draft: NewNoteDraft = {
  id: 'new', type: 'Text', title: '', body: 'first line\nmore', items: [], color: 'default', background: null, listIds: [], files: [],
};
const settled = () => new Promise((r) => setTimeout(r, 0));

afterEach(() => setDraftUser(null));

describe('unsaved notes', () => {
  it('holds a failed edit after the editor is gone, for its user only', async () => {
    setDraftUser('anna');
    const send = vi.fn().mockRejectedValue(new TypeError('offline'));
    const saver = openDraft('anna', 'n', note, { content: send }, place);
    saver.edit({ body: 'typed' });
    saver.flush();
    await settled();
    expect(unsavedNotes()).toMatchObject([{ kind: 'edit', title: 'T' }]);
    // Opening the note again goes on with the text.
    expect(openDraft('anna', 'n', note, { content: send }, place)).toBe(saver);

    setDraftUser('ben');
    expect(unsavedNotes()).toEqual([]);
    saver.flush();
    await settled();
    expect(send).toHaveBeenCalledTimes(1); // never as Ben

    send.mockResolvedValue({ ...note, body: 'typed', updatedAtUtc: '2026-01-02T00:00:00Z' });
    setDraftUser('anna'); // tried again on sign-in
    await settled();
    expect(send).toHaveBeenCalledTimes(2);
    expect(unsavedNotes()).toEqual([]);
  });

  it('holds a new note that was not saved until it is forgotten', () => {
    setDraftUser('anna');
    keepNewNote('anna', draft, new SaveError('No.', 'refused'));
    expect(unsavedNotes()).toMatchObject([{ kind: 'new', title: 'first line', draft }]);
    setDraftUser('ben');
    expect(unsavedNotes()).toEqual([]);
    setDraftUser('anna');
    forgetNewNote('new');
    expect(unsavedNotes()).toEqual([]);
  });
});
