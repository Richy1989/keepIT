import {
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query';
import { api } from '../../api/client';
import { saveErrorFor } from '../../lib/apiError';
import { newUuid } from '../../lib/uuid';
import { LISTS_KEY } from '../lists/queries';
import { SETTINGS_KEY, useUpdateSettings, useUserSettings } from '../settings/queries';
import { mergeChecklist } from './checklistMerge';
import {
  asNoteOrder,
  predictSortKey,
  sortNotesFor,
  topSortKey,
  type Neighbours,
  type NoteOrder,
} from './noteOrder';
import type {
  CreateNoteDto,
  NoteDto,
  NoteField,
  NoteStateDto,
  SetNoteReminderDto,
  UpdateNoteDto,
  UserSettingsDto,
} from '../../api/types';

/** Which slice of notes the grid is showing. */
export type NotesView = 'active' | 'archived' | 'trashed' | 'reminders';

/** The grid's current filter — a view plus an optional set of list ids (union). */
export interface NotesFilter {
  view: NotesView;
  listIds: string[];
}

export const NOTES_KEY = 'notes';

/** React Query key for a given filter. List ids are sorted so key identity is order-independent. */
export const notesQueryKey = (f: NotesFilter) =>
  [NOTES_KEY, f.view, [...f.listIds].sort()] as const;

/** The caller's note order as the settings cache holds it (latest first until it has loaded). */
function cachedNoteOrder(qc: QueryClient): NoteOrder {
  return asNoteOrder(qc.getQueryData<UserSettingsDto>([SETTINGS_KEY])?.noteOrder);
}

/** Whether a note belongs in a cache identified by (view, listIds). Drives optimistic placement. */
function belongsToView(n: NoteDto, view: NotesView, listIds: string[]): boolean {
  // The list filter applies to *every* view — matching the server's `GetNotes` and the Android
  // client's `visibleNotes`, not just the active view. (The current UI only pairs a list with the
  // active view, but keeping this uniform avoids a divergence if that ever changes.)
  if (listIds.length && !listIds.some((id) => n.listIds.includes(id))) return false;
  // Reminders spans active and archived (like Keep), never trash.
  if (view === 'reminders') return n.remindAtUtc != null && !n.isTrashed;
  if (view === 'trashed') return n.isTrashed;
  if (n.isTrashed) return false;
  if (view === 'archived') return n.isArchived;
  return !n.isArchived; // active view
}

/**
 * Reconciles one note across every cached notes list: removes it everywhere, then re-inserts the
 * patched version into the caches whose view it now matches (and re-sorts). Pass `null` to delete.
 */
function reconcileNote(qc: QueryClient, noteId: string, patched: NoteDto | null): void {
  for (const [key, data] of qc.getQueriesData<NoteDto[]>({ queryKey: [NOTES_KEY] })) {
    if (!data) continue;
    const view = key[1] as NotesView;
    const listIds = (key[2] as string[]) ?? [];
    let next = data.filter((n) => n.id !== noteId);
    if (patched && belongsToView(patched, view, listIds)) {
      next = [...next, patched].sort(sortNotesFor(view, cachedNoteOrder(qc)));
    }
    qc.setQueryData(key, next);
  }
}

/** Finds a note by id across every notes cache (the source for an optimistic patch's base). */
function findCachedNote(qc: QueryClient, id: string): NoteDto | undefined {
  return qc
    .getQueriesData<NoteDto[]>({ queryKey: [NOTES_KEY] })
    .flatMap(([, data]) => data ?? [])
    .find((n) => n.id === id);
}

/** Snapshots all notes caches for rollback. */
function snapshotNotes(qc: QueryClient) {
  return qc.getQueriesData<NoteDto[]>({ queryKey: [NOTES_KEY] });
}

/** Restores a snapshot taken by {@link snapshotNotes}. */
function restoreNotes(qc: QueryClient, snap: ReturnType<typeof snapshotNotes>): void {
  for (const [key, data] of snap) qc.setQueryData(key, data);
}

/** Invalidates notes (and lists, whose counts may have changed) after a mutation settles. */
function invalidateAfter(qc: QueryClient): void {
  void qc.invalidateQueries({ queryKey: [NOTES_KEY] });
  void qc.invalidateQueries({ queryKey: [LISTS_KEY] });
}

/** Loads the notes for a filter. */
export function useNotes(filter: NotesFilter) {
  return useQuery({
    queryKey: notesQueryKey(filter),
    queryFn: async () => {
      const { data, error } = await api.GET('/api/notes', {
        params: {
          query: {
            archived: filter.view === 'archived',
            trashed: filter.view === 'trashed',
            reminders: filter.view === 'reminders',
            listId: filter.listIds.length ? filter.listIds : undefined,
          },
        },
      });
      if (error) throw new Error('Failed to load notes.');
      return data ?? [];
    },
  });
}

/**
 * The notes being created, by id. They are on screen and can be opened already, so an edit of one
 * waits here for the note to exist.
 */
const creating = new Map<string, Promise<unknown>>();

/** Creates a note, shown optimistically in the active view until the server confirms. */
export function useCreateNote() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async (input: CreateNoteDto) => {
      const request = api.POST('/api/notes', { body: input });
      if (input.id) creating.set(input.id, request.catch(() => undefined));
      try {
        const { data, error, response } = await request;
        if (error || !data) throw saveErrorFor(response, error);
        return data;
      } finally {
        if (input.id) creating.delete(input.id);
      }
    },
    onMutate: async (input) => {
      await qc.cancelQueries({ queryKey: [NOTES_KEY] });
      const snapshot = snapshotNotes(qc);
      // The server keeps the id it is sent, so the card is the note's own from the start.
      const tempId = input.id ?? newUuid();
      const now = new Date().toISOString();
      const optimistic: NoteDto = {
        id: tempId,
        type: input.type ?? 'Text',
        title: input.title ?? null,
        body: input.body ?? null,
        color: input.color ?? null,
        background: input.background ?? null,
        isPinned: false,
        isArchived: false,
        isTrashed: false,
        // On top of the custom order, where the server will put it.
        sortKey: topSortKey(qc.getQueriesData<NoteDto[]>({ queryKey: [NOTES_KEY] }).flatMap(([, d]) => d ?? [])),
        remindAtUtc: null,
        reminderRecurrence: null,
        reminderTimeZone: null,
        reminderFirstAtUtc: null,
        reminderFired: false,
        createdAtUtc: now,
        updatedAtUtc: now,
        // A freshly created note is owned by the caller with full access, shared with no one.
        isOwner: true,
        role: null,
        canEdit: true,
        isShared: false,
        isPublic: false,
        // Images are attached after the note exists (they need its id), so a brand-new note
        // always starts with none — the composer uploads its queued files once the POST returns.
        media: [],
        checklistItems: input.checklistItems ?? [],
        listIds: input.listIds ?? [],
        collaborators: [],
      };
      reconcileNote(qc, tempId, optimistic);
      return { snapshot, tempId };
    },
    onError: (_e, _v, ctx) => ctx && restoreNotes(qc, ctx.snapshot),
    onSuccess: (created, _v, ctx) => {
      if (ctx) reconcileNote(qc, ctx.tempId, null); // drop the temp; real note arrives on invalidate
      reconcileNote(qc, created.id, created);
    },
    onSettled: () => invalidateAfter(qc),
  });
}

/** Browsers refuse a request that outlives its page above 64 KB; this leaves room for UTF-8. */
const MAX_KEEPALIVE_CHARS = 20_000;

/** Replaces a note's editable content (title/body/color/type/checklist), updated optimistically. */
export function useUpdateNote() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, body }: { id: string; body: UpdateNoteDto }) => {
      await creating.get(id);
      const { data, error, response } = await api.PUT('/api/notes/{id}', {
        params: { path: { id } },
        body,
        // Sent as the page goes away, it still arrives.
        keepalive: JSON.stringify(body).length < MAX_KEEPALIVE_CHARS,
      });
      if (error || !data) throw saveErrorFor(response, error);
      return data;
    },
    onMutate: async ({ id, body }) => {
      await qc.cancelQueries({ queryKey: [NOTES_KEY] });
      const snapshot = snapshotNotes(qc);
      const current = findCachedNote(qc, id);
      if (current) {
        // Only the fields the update names (all when it names none, but for the background, which
        // only an update naming it sets), as the server applies it.
        const sets = (field: NoteField) =>
          body.fields ? body.fields.includes(field) : field !== 'Background';
        // A checklist sent with the rows it started from is merged into the rows as they are now, as
        // the server will (a switch between text and checklist hands the content over whole there).
        const mergesChecklist =
          body.checklistBase != null && !(sets('Type') && body.type !== current.type);
        reconcileNote(qc, id, {
          ...current,
          type: sets('Type') ? body.type : current.type,
          title: sets('Title') ? (body.title ?? null) : current.title,
          body: sets('Body') ? (body.body ?? null) : current.body,
          color: sets('Color') ? (body.color ?? null) : current.color,
          background: sets('Background') ? (body.background ?? null) : current.background,
          checklistItems: !sets('ChecklistItems')
            ? current.checklistItems
            : mergesChecklist
              ? mergeChecklist(
                  body.checklistBase ?? [],
                  body.checklistItems ?? [],
                  [...current.checklistItems].sort((a, b) => a.order - b.order),
                )
              : (body.checklistItems ?? []),
          updatedAtUtc: new Date().toISOString(),
        });
      }
      return { snapshot };
    },
    onError: (_e, _v, ctx) => ctx && restoreNotes(qc, ctx.snapshot),
    // The text as the server merged it with anyone else's.
    onSuccess: (saved) => reconcileNote(qc, saved.id, saved),
    onSettled: () => invalidateAfter(qc),
  });
}

/** Toggles pin / archive / trash, reflected instantly across the affected views. */
export function useSetNoteState() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, state }: { id: string; state: NoteStateDto }) => {
      const { data, error } = await api.PATCH('/api/notes/{id}/state', {
        params: { path: { id } },
        body: state,
      });
      if (error || !data) throw new Error('Failed to update note.');
      return data;
    },
    onMutate: async ({ id, state }) => {
      await qc.cancelQueries({ queryKey: [NOTES_KEY] });
      const snapshot = snapshotNotes(qc);
      // Find the current note in any cache to build the optimistic next version.
      const current = findCachedNote(qc, id);
      if (current) {
        reconcileNote(qc, id, {
          ...current,
          isPinned: state.isPinned ?? current.isPinned,
          isArchived: state.isArchived ?? current.isArchived,
          isTrashed: state.isTrashed ?? current.isTrashed,
          updatedAtUtc: new Date().toISOString(),
        });
      }
      return { snapshot };
    },
    onError: (_e, _v, ctx) => ctx && restoreNotes(qc, ctx.snapshot),
    onSettled: () => invalidateAfter(qc),
  });
}

/**
 * The caller's note order (latest first or custom) and a setter. Synced across their devices: it is
 * a server setting, read from the settings cache and written optimistically; the notes are
 * refetched afterwards, since turning custom order on gives older notes their place.
 */
export function useNoteOrder(): { order: NoteOrder; setOrder: (order: NoteOrder) => void } {
  const qc = useQueryClient();
  const settings = useUserSettings(true);
  const persist = useUpdateSettings();
  const order = asNoteOrder(settings.data?.noteOrder);
  const stored = settings.data;
  return {
    order,
    setOrder: (next) => {
      // The whole DTO goes back, so it has to be the server's copy (see SettingsProvider).
      if (!stored || next === order) return;
      persist.mutate(
        { ...stored, noteOrder: next },
        { onSettled: () => void qc.invalidateQueries({ queryKey: [NOTES_KEY] }) },
      );
    },
  };
}

/**
 * Moves a note in the caller's custom order, between the neighbours it was dropped between (the
 * notes of its section, as the grid showed them). The card moves at once with the key the server
 * will most likely make, and back if the move fails; when the key can't be predicted (a neighbour
 * without one yet) it waits for the server's answer.
 *
 * A note dragged across the Pinned/Others line also takes the group it was dropped in: `isPinned`
 * pins or unpins it first, then the move places it, one request after the other so the two can't
 * race (pinning a note that has no per-user row yet makes one).
 */
export function useMoveNote() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async ({
      id,
      isPinned,
      afterNoteId,
      beforeNoteId,
    }: { id: string; isPinned?: boolean } & Neighbours) => {
      if (isPinned !== undefined) {
        const pinned = await api.PATCH('/api/notes/{id}/state', {
          params: { path: { id } },
          body: { isPinned },
        });
        if (pinned.error || !pinned.data) throw new Error('Failed to move the note.');
      }
      const { data, error } = await api.PUT('/api/notes/{id}/position', {
        params: { path: { id } },
        body: { afterNoteId, beforeNoteId },
      });
      if (error || !data) throw new Error('Failed to move the note.');
      return data;
    },
    onMutate: async ({ id, isPinned, afterNoteId, beforeNoteId }) => {
      await qc.cancelQueries({ queryKey: [NOTES_KEY] });
      const snapshot = snapshotNotes(qc);
      const current = findCachedNote(qc, id);
      const after = afterNoteId ? findCachedNote(qc, afterNoteId) : undefined;
      const before = beforeNoteId ? findCachedNote(qc, beforeNoteId) : undefined;
      const sortKey = predictSortKey(after, before);
      if (current && (sortKey || isPinned !== undefined)) {
        reconcileNote(qc, id, {
          ...current,
          sortKey: sortKey ?? current.sortKey,
          isPinned: isPinned ?? current.isPinned,
        });
      }
      return { snapshot };
    },
    onError: (_e, _v, ctx) => ctx && restoreNotes(qc, ctx.snapshot),
    onSuccess: (moved) => reconcileNote(qc, moved.id, moved),
    onSettled: () => invalidateAfter(qc),
  });
}

/**
 * Sets (pass a reminder) or clears (pass null) the caller's private reminder on a note, reflected
 * instantly. Per-user like pin/archive — never bumps `updatedAtUtc` or touches shared content.
 */
export function useSetNoteReminder() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, reminder }: { id: string; reminder: SetNoteReminderDto | null }) => {
      const { data, error } =
        reminder === null
          ? await api.DELETE('/api/notes/{id}/reminder', { params: { path: { id } } })
          : await api.PUT('/api/notes/{id}/reminder', { params: { path: { id } }, body: reminder });
      if (error || !data) throw new Error('Failed to update reminder.');
      return data;
    },
    onMutate: async ({ id, reminder }) => {
      await qc.cancelQueries({ queryKey: [NOTES_KEY] });
      const snapshot = snapshotNotes(qc);
      const current = findCachedNote(qc, id);
      if (current) {
        reconcileNote(qc, id, {
          ...current,
          remindAtUtc: reminder?.remindAtUtc ?? null,
          reminderRecurrence: reminder ? (reminder.recurrence ?? 'None') : null,
          // The server fills in its own zone when there is none; the refetch brings it.
          reminderTimeZone: reminder?.timeZone ?? null,
          reminderFirstAtUtc: reminder ? (reminder.firstAtUtc ?? reminder.remindAtUtc) : null,
          reminderFired: false, // set/reschedule resets the fired state; cleared has none
        });
      }
      return { snapshot };
    },
    onError: (_e, _v, ctx) => ctx && restoreNotes(qc, ctx.snapshot),
    onSettled: () => invalidateAfter(qc),
  });
}

/** Replaces the set of lists a note belongs to (for the current user). */
export function useSetNoteLists() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, listIds }: { id: string; listIds: string[] }) => {
      const { data, error, response } = await api.PUT('/api/notes/{id}/lists', {
        params: { path: { id } },
        body: { listIds },
      });
      if (error || !data) throw saveErrorFor(response, error);
      return data;
    },
    // Optimistic like every other note mutation: `belongsToView` keys off `listIds`, so without
    // this, filing a note shows nothing until the refetch lands, and un-filing it while a list
    // filter is active leaves the card sitting in a view it no longer belongs to.
    onMutate: async ({ id, listIds }) => {
      await qc.cancelQueries({ queryKey: [NOTES_KEY] });
      const snapshot = snapshotNotes(qc);
      const current = findCachedNote(qc, id);
      if (current) reconcileNote(qc, id, { ...current, listIds });
      return { snapshot };
    },
    onError: (_e, _v, ctx) => ctx && restoreNotes(qc, ctx.snapshot),
    onSettled: () => invalidateAfter(qc),
  });
}

/**
 * Empties the trash of the given notes, the ones the user saw there: notes they own are deleted
 * for good, notes shared with them are left (their owners keep them). All vanish at once.
 */
export function useEmptyTrash() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async (noteIds: string[]) => {
      const { error } = await api.POST('/api/notes/trash/empty', { body: { noteIds } });
      if (error) throw new Error('Failed to empty the trash.');
    },
    onMutate: async (noteIds) => {
      await qc.cancelQueries({ queryKey: [NOTES_KEY] });
      const snapshot = snapshotNotes(qc);
      for (const id of noteIds) reconcileNote(qc, id, null);
      return { snapshot };
    },
    onError: (_e, _v, ctx) => ctx && restoreNotes(qc, ctx.snapshot),
    onSettled: () => invalidateAfter(qc),
  });
}

/** Permanently deletes a note (used to purge from trash). */
export function useDeleteNote() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async (id: string) => {
      const { error } = await api.DELETE('/api/notes/{id}', { params: { path: { id } } });
      if (error) throw new Error('Failed to delete note.');
    },
    onMutate: async (id) => {
      await qc.cancelQueries({ queryKey: [NOTES_KEY] });
      const snapshot = snapshotNotes(qc);
      reconcileNote(qc, id, null);
      return { snapshot };
    },
    onError: (_e, _v, ctx) => ctx && restoreNotes(qc, ctx.snapshot),
    onSettled: () => invalidateAfter(qc),
  });
}
