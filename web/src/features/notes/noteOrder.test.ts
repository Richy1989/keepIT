import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import type { NoteDto } from '../../api/types';
import { dropNeighbours, predictSortKey, sortNotesFor, topSortKey } from './noteOrder';
import { compareSortKeys, keyBetween } from './sortKeys';

/**
 * The custom note order (issue #66). The keys are held to the cases the server's and the Android
 * app's tests read, made by the reference `fractional-indexing` package: a key the web predicts
 * that the server wouldn't make is a card that jumps when the server answers.
 */

const cases = (
  JSON.parse(
    readFileSync(
      fileURLToPath(new URL('../../../../keepIT/keepITCore.Tests/SortKeyCases.json', import.meta.url)),
      'utf8',
    ),
  ) as { cases: { a: string | null; b: string | null; key: string }[] }
).cases;

describe('keyBetween', () => {
  it.each(cases)('between($a, $b) is $key', ({ a, b, key }) => {
    expect(keyBetween(a, b)).toBe(key);
  });

  it.each([
    ['a1', 'a0'],
    ['a0', 'a0'],
    ['a10', null],
    ['b', null],
  ])('refuses %s, %s', (a, b) => {
    expect(() => keyBetween(a, b)).toThrow();
  });

  it('compares by code unit, not by locale', () => {
    expect(['a0', 'Zz', 'a0V'].sort(compareSortKeys)).toEqual(['Zz', 'a0', 'a0V']);
  });
});

let seq = 0;
function note(over: Partial<NoteDto> = {}): NoteDto {
  seq++;
  return {
    id: `n${seq}`,
    type: 'Text',
    title: `Note ${seq}`,
    body: null,
    color: null,
    background: null,
    isPinned: false,
    isArchived: false,
    isTrashed: false,
    sortKey: null,
    remindAtUtc: null,
    reminderRecurrence: null,
    reminderTimeZone: null,
    reminderFirstAtUtc: null,
    reminderFired: false,
    createdAtUtc: '2026-11-01T10:00:00Z',
    updatedAtUtc: '2026-11-01T10:00:00Z',
    isOwner: true,
    role: null,
    canEdit: true,
    isShared: false,
    isPublic: false,
    checklistItems: [],
    media: [],
    listIds: [],
    collaborators: [],
    ...over,
  };
}

describe('sortNotesFor', () => {
  const old = note({ sortKey: 'a0', updatedAtUtc: '2026-11-01T10:00:00Z' });
  const edited = note({ sortKey: 'a1', updatedAtUtc: '2026-11-20T10:00:00Z' });
  const pinned = note({ sortKey: 'a2', isPinned: true });
  const unplaced = note({ sortKey: null, updatedAtUtc: '2026-11-25T10:00:00Z' });

  it('puts the custom order after the pins, and notes without a place last', () => {
    const sorted = [unplaced, edited, old, pinned].sort(sortNotesFor('active', 'custom'));
    expect(sorted).toEqual([pinned, old, edited, unplaced]);
  });

  it('ignores the custom order when latest first is chosen', () => {
    const sorted = [old, edited, pinned].sort(sortNotesFor('active', 'updated'));
    expect(sorted).toEqual([pinned, edited, old]);
  });

  it('keeps the trash newest first whatever the order', () => {
    const sorted = [old, edited].sort(sortNotesFor('trashed', 'custom'));
    expect(sorted).toEqual([edited, old]);
  });
});

describe('dropNeighbours', () => {
  const [a, b, c, d] = [note(), note(), note(), note()];
  const section = [a, b, c, d];

  it('names the notes on either side of the drop', () => {
    expect(dropNeighbours(section, a.id, c.id, 'after')).toEqual({ afterNoteId: c.id, beforeNoteId: d.id });
    expect(dropNeighbours(section, d.id, b.id, 'before')).toEqual({ afterNoteId: a.id, beforeNoteId: b.id });
  });

  it('names no note before one dropped first, or after one dropped last', () => {
    expect(dropNeighbours(section, c.id, a.id, 'before')).toEqual({ afterNoteId: null, beforeNoteId: a.id });
    expect(dropNeighbours(section, a.id, d.id, 'after')).toEqual({ afterNoteId: d.id, beforeNoteId: null });
  });

  it('places a note coming from the other section', () => {
    const outsider = note();
    expect(dropNeighbours(section, outsider.id, a.id, 'before')).toEqual({ afterNoteId: null, beforeNoteId: a.id });
    expect(dropNeighbours(section, outsider.id, b.id, 'after')).toEqual({ afterNoteId: b.id, beforeNoteId: c.id });
    expect(dropNeighbours(section, outsider.id, d.id, 'after')).toEqual({ afterNoteId: d.id, beforeNoteId: null });
  });

  it('changes nothing for a drop onto itself or back into its own place', () => {
    expect(dropNeighbours(section, b.id, b.id, 'after')).toBeNull();
    expect(dropNeighbours(section, b.id, a.id, 'after')).toBeNull();
    expect(dropNeighbours(section, b.id, c.id, 'before')).toBeNull();
  });
});

describe('predictSortKey', () => {
  it('makes the key between the neighbours', () => {
    expect(predictSortKey(note({ sortKey: 'a0' }), note({ sortKey: 'a1' }))).toBe('a0V');
    expect(predictSortKey(undefined, note({ sortKey: 'a0' }))).toBe('Zz');
  });

  it('waits for the server when a neighbour has no key or the keys tie', () => {
    expect(predictSortKey(note({ sortKey: null }), note({ sortKey: 'a1' }))).toBeNull();
    expect(predictSortKey(note({ sortKey: 'a1' }), note({ sortKey: 'a1' }))).toBeNull();
  });

  it('puts a new note above the first', () => {
    expect(topSortKey([note({ sortKey: 'a1' }), note({ sortKey: 'a0' }), note({ sortKey: null })])).toBe('Zz');
    expect(topSortKey([])).toBe('a0');
  });
});
