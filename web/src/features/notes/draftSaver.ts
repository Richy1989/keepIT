import type { ChecklistItemDto, NoteField, NoteType, UpdateNoteDto } from '../../api/types';
import { asSaveError, SaveError } from '../../lib/apiError';
import { indentOf, rowsToSave } from './checklist';
import { mergeChecklist } from './checklistMerge';

/** What an open editor holds of a note: everything it can change. */
export interface NoteDraft {
  type: NoteType;
  title: string;
  body: string;
  color: string;
  background: string | null;
  items: ChecklistItemDto[];
  listIds: string[];
}

/** A note as the server answers it, to its user or to a public link's visitor (who has no lists). */
export interface SavedNote {
  type: NoteType;
  title?: string | null;
  body?: string | null;
  color?: string | null;
  background?: string | null;
  checklistItems: ChecklistItemDto[];
  listIds?: string[];
  updatedAtUtc: string;
}

/** How a draft reaches the server. */
export interface DraftTransport {
  content: (body: UpdateNoteDto) => Promise<SavedNote>;
  lists?: (listIds: string[]) => Promise<unknown>;
}

/** What the editor shows. A new object on every change, for `useSyncExternalStore`. */
export interface DraftState {
  draft: NoteDraft;
  /** Something typed is not on the server yet. */
  dirty: boolean;
  saving: boolean;
  /** Why the last attempt failed, until one succeeds. */
  error: SaveError | null;
  /** Something was saved since the editor opened. */
  saved: boolean;
}

/** How long typing must pause before it is saved. */
export const SAVE_DELAY_MS = 1000;

/** How long after a failure that may pass (no connection, a restarting server) to try again. */
export const RETRY_MS = 10_000;

/** The server's `NoteLimits.Body` and `NoteLimits.Title`. */
export const MAX_BODY = 100_000;
export const MAX_TITLE = 1000;

export const draftOf = (note: SavedNote): NoteDraft => ({
  type: note.type,
  title: note.title ?? '',
  body: note.body ?? '',
  color: note.color ?? 'default',
  background: note.background ?? null,
  items: [...note.checklistItems].sort((a, b) => a.order - b.order),
  listIds: note.listIds ?? [],
});

/** Text as it is stored: an update sends it trimmed, and nothing as null. */
const stored = (text: string) => text.trim() || null;

const itemsKey = (items: ChecklistItemDto[]) =>
  JSON.stringify(rowsToSave(items).map((i) => [i.id ?? null, i.text, i.isChecked, indentOf(i)]));

const listsKey = (ids: string[]) => [...ids].sort().join();

/** The content fields in which `draft` differs from `base`: all an update may set. */
export function changedFields(draft: NoteDraft, base: NoteDraft): NoteField[] {
  const fields: NoteField[] = [];
  if (draft.type !== base.type) fields.push('Type');
  if (stored(draft.title) !== stored(base.title)) fields.push('Title');
  if (stored(draft.body) !== stored(base.body)) fields.push('Body');
  if (draft.color !== base.color) fields.push('Color');
  if (draft.background !== base.background) fields.push('Background');
  if (itemsKey(draft.items) !== itemsKey(base.items)) fields.push('ChecklistItems');
  return fields;
}

const isDirty = (draft: NoteDraft, base: NoteDraft) =>
  changedFields(draft, base).length > 0 || listsKey(draft.listIds) !== listsKey(base.listIds);

/**
 * Where a caret at `at` in `before` belongs in `after`: with the text around it. Replacing a
 * textarea's value puts the caret at the end, which someone typing must not notice.
 */
export function moveCaret(before: string, after: string, at: number): number {
  const shorter = Math.min(before.length, after.length);
  let head = 0;
  while (head < shorter && before[head] === after[head]) head++;
  if (at <= head) return at;
  let tail = 0;
  while (tail < shorter - head && before[before.length - 1 - tail] === after[after.length - 1 - tail]) tail++;
  return at >= before.length - tail ? at + after.length - before.length : head;
}

/**
 * One note's edits on their way to the server. The editor puts every change in and shows the draft
 * back; the saver sends it once typing pauses, one request at a time, and holds it until the server
 * has confirmed it. It outlives the editor (see `unsavedNotes.ts`), so text whose save fails after
 * the editor closed is still there.
 *
 * `base` is what the server has as far as this draft knows: what a change is measured against, and
 * what an update says it started from, so the server merges it with what others wrote meanwhile.
 */
export class DraftSaver {
  private base: NoteDraft;
  private state: DraftState;
  private readonly transport: DraftTransport;
  private readonly listeners = new Set<() => void>();
  private timer: ReturnType<typeof setTimeout> | undefined;
  /** Save what is left as soon as the running save is done, without another pause. */
  private hurry = false;
  /** The server's time of the last save: an older copy of the note must not come back in. */
  private confirmedAt = 0;

  private beforeAdopt: (() => void) | null = null;

  constructor(note: SavedNote, transport: DraftTransport) {
    this.transport = transport;
    this.base = draftOf(note);
    this.state = { draft: this.base, dirty: false, saving: false, error: null, saved: false };
  }

  readonly getState = (): DraftState => this.state;

  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  /** Calls `listener` before the draft takes over someone else's text, the old one still on screen. */
  readonly onAdopt = (listener: () => void): (() => void) => {
    this.beforeAdopt = listener;
    return () => {
      if (this.beforeAdopt === listener) this.beforeAdopt = null;
    };
  };

  /** Takes a change from the editor, to be saved once typing pauses. */
  readonly edit = (patch: Partial<NoteDraft>): void => {
    this.publish({ draft: { ...this.state.draft, ...patch } });
    this.schedule(SAVE_DELAY_MS);
  };

  /** Saves what is unsaved now: the editor closes, the page goes away, or the user asked to retry. */
  readonly flush = (): void => {
    this.hurry = true;
    void this.run();
  };

  /** Stops trying: the user gave the draft up. */
  discard(): void {
    clearTimeout(this.timer);
    this.publish({ draft: this.base, error: null });
  }

  /**
   * Takes the note as the server has it now, when nothing here is unsaved: someone else's edit shows
   * up in the open editor. While something is, the next save merges the two on the server.
   */
  readonly offer = (note: SavedNote): void => {
    if (this.state.dirty || this.state.saving || Date.parse(note.updatedAtUtc) < this.confirmedAt) return;
    this.adopt(note);
  };

  private async run(): Promise<void> {
    clearTimeout(this.timer);
    if (this.state.saving || !this.state.dirty) return;
    this.hurry = false;
    const sent = this.state.draft;
    const base = this.base;
    const fields = changedFields(sent, base);

    let error: SaveError | null = null;
    this.publish({ saving: true });
    try {
      if (fields.includes('Body') && sent.body.trim().length > MAX_BODY) {
        const over = (sent.body.trim().length - MAX_BODY).toLocaleString('en');
        throw new SaveError(`This note is too long to save: ${over} characters over the limit of 100,000.`, 'refused');
      }
      if (fields.length > 0) this.confirm(sent, fields, await this.transport.content(updateOf(sent, base, fields)));
      if (listsKey(sent.listIds) !== listsKey(base.listIds)) {
        await this.transport.lists?.(sent.listIds);
        this.base = { ...this.base, listIds: sent.listIds };
      }
    } catch (e) {
      error = asSaveError(e);
    }

    this.publish({ saving: false, error, saved: this.state.saved || !error });
    if (!this.state.dirty) return;
    if (error?.kind === 'unreachable') this.schedule(RETRY_MS);
    else if (!error) this.schedule(this.hurry ? 0 : SAVE_DELAY_MS);
    // Refused: the same thing again would be too. The next change is sent, or the user's retry.
    else if (this.state.draft !== sent) this.schedule(SAVE_DELAY_MS);
  }

  /** The server has `sent` now, merged into `note` with whatever others changed. */
  private confirm(sent: NoteDraft, fields: NoteField[], note: SavedNote): void {
    this.confirmedAt = Date.parse(note.updatedAtUtc) || 0;
    const { draft } = this.state;
    if (changedFields(draft, sent).length === 0) {
      this.base = { ...sent, listIds: this.base.listIds };
      this.adopt(note);
      return;
    }
    // Typed on since. What others changed is not in the draft yet, so what was sent is what the next
    // change is measured against; measured against `note`, it would look like deleting theirs.
    const has = (field: NoteField) => fields.includes(field);
    this.base = {
      type: has('Type') ? sent.type : this.base.type,
      title: has('Title') ? sent.title : this.base.title,
      body: has('Body') ? sent.body : this.base.body,
      color: has('Color') ? sent.color : this.base.color,
      background: has('Background') ? sent.background : this.base.background,
      items: has('ChecklistItems') ? rowsToSave(sent.items) : this.base.items,
      listIds: this.base.listIds,
    };
  }

  /** Makes `note` the base, and the draft where it differs; blanks still being typed at stay. */
  private adopt(note: SavedNote): void {
    const { draft } = this.state;
    const base = this.base;
    const server = draftOf(note);
    if (!note.listIds) server.listIds = base.listIds;
    this.base = server;

    const next: NoteDraft = {
      type: server.type,
      title: stored(draft.title) === stored(server.title) ? draft.title : server.title,
      body: stored(draft.body) === stored(server.body) ? draft.body : server.body,
      color: server.color,
      background: server.background,
      items:
        itemsKey(draft.items) === itemsKey(server.items)
          ? draft.items
          : base.items.some((i) => !i.id)
            ? server.items
            : mergeChecklist(rowsToSave(base.items), draft.items, server.items),
      // A list picked while the text was on its way is this draft's own, still to be sent.
      listIds: listsKey(draft.listIds) === listsKey(base.listIds) ? server.listIds : draft.listIds,
    };
    if (JSON.stringify(next) === JSON.stringify(draft)) return;
    if (next.body !== draft.body) this.beforeAdopt?.();
    this.publish({ draft: next });
  }

  private schedule(delay: number): void {
    clearTimeout(this.timer);
    if (this.state.dirty && !this.state.saving) this.timer = setTimeout(() => void this.run(), delay);
  }

  private publish(change: Partial<DraftState>): void {
    const next = { ...this.state, ...change };
    next.dirty = isDirty(next.draft, this.base);
    if (!next.dirty) next.error = null;
    this.state = next;
    for (const listener of [...this.listeners]) listener();
  }
}

/** The update that turns `base` into `draft`. */
function updateOf(draft: NoteDraft, base: NoteDraft, fields: NoteField[]): UpdateNoteDto {
  return {
    type: draft.type,
    title: stored(draft.title),
    body: stored(draft.body),
    // What the text was, so the server changes only the lines this edit did.
    bodyBase: stored(base.body) ?? '',
    color: draft.color === 'default' ? null : draft.color,
    background: draft.background,
    checklistItems: rowsToSave(draft.items),
    // The rows it started from, for the same (see checklistMerge.ts).
    checklistBase: rowsToSave(base.items),
    // Only what differs: a collaborator may have changed another part meanwhile, which sending the
    // whole note would undo. Both sides of a Text ↔ Checklist switch differ, so both are sent, and
    // nothing stays hidden behind the switch.
    fields,
  };
}
