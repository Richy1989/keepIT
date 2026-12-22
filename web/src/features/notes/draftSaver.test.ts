import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { SaveError } from '../../lib/apiError';
import type { ChecklistItemDto, UpdateNoteDto } from '../../api/types';
import { DraftSaver, moveCaret, RETRY_MS, SAVE_DELAY_MS, type SavedNote } from './draftSaver';

const row = (id: string, text: string, order = 0): ChecklistItemDto => ({ id, text, isChecked: false, indent: 0, order });

const note = (patch: Partial<SavedNote> = {}): SavedNote => ({
  type: 'Text',
  title: 'Title',
  body: 'one',
  color: null,
  background: null,
  checklistItems: [],
  listIds: [],
  updatedAtUtc: '2026-01-01T00:00:00Z',
  ...patch,
});

/** A server whose answers the test gives one by one. */
function server(start: SavedNote) {
  const calls: { body: UpdateNoteDto; answer: (n: Partial<SavedNote>) => Promise<void>; fail: (e: unknown) => Promise<void> }[] = [];
  let clock = 0;
  const saver = new DraftSaver(start, {
    content: (body) =>
      new Promise((resolve, reject) =>
        calls.push({
          body,
          answer: async (n) => {
            resolve(note({ title: body.title, body: body.body, updatedAtUtc: `2026-01-02T00:00:0${++clock}Z`, ...n }));
            await vi.advanceTimersByTimeAsync(0);
          },
          fail: async (e) => {
            reject(e);
            await vi.advanceTimersByTimeAsync(0);
          },
        }),
      ),
  });
  return { saver, calls };
}

const pause = (ms = SAVE_DELAY_MS) => vi.advanceTimersByTimeAsync(ms);

describe('DraftSaver', () => {
  beforeEach(() => void vi.useFakeTimers());
  afterEach(() => void vi.useRealTimers());

  it('saves once typing pauses, only what changed, and says what it started from', async () => {
    const { saver, calls } = server(note());
    saver.edit({ body: 'one t' });
    await pause(SAVE_DELAY_MS - 1);
    saver.edit({ body: 'one two ' });
    await pause(SAVE_DELAY_MS - 1);
    expect(calls).toHaveLength(0);
    await pause(1);
    expect(calls).toHaveLength(1);
    expect(calls[0].body).toMatchObject({ fields: ['Body'], body: 'one two', bodyBase: 'one' });

    await calls[0].answer({});
    // The space just typed is not taken away, and is nothing to save either.
    expect(saver.getState()).toMatchObject({ dirty: false, saving: false, saved: true, draft: { body: 'one two ' } });
    await pause(RETRY_MS);
    expect(calls).toHaveLength(1);
  });

  it('keeps the text when a save fails, says so, and tries again by itself', async () => {
    const { saver, calls } = server(note());
    saver.edit({ body: 'mine' });
    await pause();
    await calls[0].fail(new TypeError('Failed to fetch'));
    expect(saver.getState()).toMatchObject({ dirty: true, saving: false, draft: { body: 'mine' } });
    expect(saver.getState().error?.kind).toBe('unreachable');
    // A refetch of the old note must not take the text away.
    saver.offer(note());
    expect(saver.getState().draft.body).toBe('mine');

    await pause(RETRY_MS);
    expect(calls).toHaveLength(2);
    await calls[1].answer({});
    expect(saver.getState()).toMatchObject({ dirty: false, error: null });
  });

  it('does not repeat what the server refused until it changes', async () => {
    const { saver, calls } = server(note());
    saver.edit({ title: 'x' });
    await pause();
    await calls[0].fail(new SaveError('No.', 'refused'));
    await pause(RETRY_MS * 3);
    expect(calls).toHaveLength(1);
    saver.edit({ title: 'y' });
    await pause();
    expect(calls).toHaveLength(2);
  });

  it('never sends a body over the limit, and loses none of it', async () => {
    const { saver, calls } = server(note());
    saver.edit({ body: 'x'.repeat(100_001) });
    await pause();
    expect(calls).toHaveLength(0);
    expect(saver.getState().error?.message).toContain('1 characters over');
    expect(saver.getState().draft.body).toHaveLength(100_001);
  });

  it('sends one request at a time, and what was typed meanwhile next', async () => {
    const { saver, calls } = server(note());
    saver.edit({ body: 'one\ntwo' });
    saver.flush();
    saver.edit({ body: 'one\ntwo\nthree' });
    saver.flush(); // the editor closes while the first save is on its way
    expect(calls).toHaveLength(1);
    // Someone else's line came in with the answer: it is not in what the user is typing, and the
    // next save must not look like deleting it.
    await calls[0].answer({ body: 'zero\none\ntwo' });
    expect(calls).toHaveLength(2);
    expect(calls[1].body).toMatchObject({ body: 'one\ntwo\nthree', bodyBase: 'one\ntwo' });
    await calls[1].answer({ body: 'zero\none\ntwo\nthree' });
    expect(saver.getState()).toMatchObject({ dirty: false, draft: { body: 'zero\none\ntwo\nthree' } });
  });

  it("shows someone else's change while nothing is unsaved, but never an older copy", async () => {
    const { saver, calls } = server(note());
    saver.offer(note({ body: 'theirs', updatedAtUtc: '2026-01-01T00:01:00Z' }));
    expect(saver.getState()).toMatchObject({ dirty: false, draft: { body: 'theirs' } });
    saver.edit({ body: 'theirs and mine' });
    await pause();
    await calls[0].answer({});
    saver.offer(note({ body: 'theirs', updatedAtUtc: '2026-01-01T00:01:00Z' }));
    expect(saver.getState().draft.body).toBe('theirs and mine');
  });

  it('keeps the empty row being typed into when rows come in', () => {
    const { saver } = server(note({ type: 'Checklist', body: null, checklistItems: [row('a', 'milk')] }));
    saver.edit({ items: [row('a', 'milk'), row('new', '', 1)] });
    saver.offer(note({ type: 'Checklist', body: null, checklistItems: [row('a', 'oat milk'), row('b', 'eggs', 1)] }));
    expect(saver.getState().draft.items.map((i) => i.text)).toEqual(['oat milk', '', 'eggs']);
  });

  it('is back to saved when an edit is undone by hand', async () => {
    const { saver, calls } = server(note());
    saver.edit({ body: 'x' });
    saver.edit({ body: 'one' });
    expect(saver.getState().dirty).toBe(false);
    await pause(RETRY_MS);
    expect(calls).toHaveLength(0);
  });
});

describe('moveCaret', () => {
  it.each([
    ['one\ntwo', 'zero\none\ntwo', 7, 12], // a line above: it moves along
    ['one\ntwo', 'one\ntwo\nthree', 3, 3], // a line below: it stays
    ['one\ntwo', 'one\ntwo\nthree', 7, 7],
    ['abcdef', 'abXYef', 3, 2], // inside what was replaced
  ])('%j → %j', (before, after, at, expected) => expect(moveCaret(before, after, at)).toBe(expected));
});
