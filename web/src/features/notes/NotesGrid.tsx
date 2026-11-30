import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import {
  closestCenter,
  DndContext,
  DragOverlay,
  MeasuringStrategy,
  MouseSensor,
  TouchSensor,
  useDraggable,
  useDroppable,
  useSensor,
  useSensors,
  type DragMoveEvent,
} from '@dnd-kit/core';
import { useEmptyTrash, useMoveNote, useNoteOrder, useNotes, type NotesFilter } from './queries';
import { NoteCard } from './NoteCard';
import { NoteOrderMenu } from './NoteOrderMenu';
import { dropNeighbours, followsOrder, sortNotesFor, type DropSide } from './noteOrder';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { distributeIntoColumns } from './masonry';
import { withoutHighlightTags } from './highlight';
import { useMediaQuery } from '../../lib/useMediaQuery';
import { BrandMark } from '../../components/BrandMark';
import { TrashIcon } from '../../components/icons';
import { cn } from '../../lib/cn';
import type { NoteDto } from '../../api/types';

/** Filters notes client-side by the search query (title, body, or any checklist item). */
function matchesSearch(n: NoteDto, q: string): boolean {
  if (!q) return true;
  return (
    (n.title ?? '').toLowerCase().includes(q) ||
    // The text as read, without highlight tags: "mark" should find the word, not every highlight.
    withoutHighlightTags(n.body ?? '').toLowerCase().includes(q) ||
    n.checklistItems.some((i) => i.text.toLowerCase().includes(q))
  );
}

const EMPTY_COPY: Record<NotesFilter['view'], { title: string; hint: string }> = {
  active: { title: 'Notes you add appear here', hint: 'Use the box above to capture your first note.' },
  reminders: { title: 'No reminders set', hint: 'Add one from a note’s clock icon and it will show up here.' },
  archived: { title: 'No archived notes', hint: 'Archived notes are kept here, out of your way.' },
  trashed: { title: 'Trash is empty', hint: 'Notes you delete land here before being purged.' },
};

/** The confirmation body for "Delete all", saying what happens to notes others shared with us. */
function EmptyTrashPrompt({ notes }: { notes: NoteDto[] }) {
  const hasShared = notes.some((n) => !n.isOwner);
  const what = notes.length === 1 ? 'the note' : `all ${notes.length} notes`;
  return (
    <>
      <p>
        Delete {what} in the trash forever? This can’t be undone.
      </p>
      {hasShared && (
        <p>
          Notes others shared with you are only removed from your notes. Their owners keep them.
        </p>
      )}
    </>
  );
}

/**
 * The two groups of a grid. Where both have a heading (the main grid and lists), a note dragged
 * from one into the other is pinned or unpinned as well as moved; elsewhere it stays in its own.
 */
type SectionName = 'pinned' | 'others';

/**
 * The drop ids of the strips shown during a drag when the group a note could join is empty, so the
 * first note can still be dragged in. Note ids are GUIDs, so these never collide with one.
 */
const DROP_ZONE: Record<SectionName, string> = { pinned: 'drop-zone:pinned', others: 'drop-zone:others' };
const zoneSection = (id: string): SectionName | null =>
  id === DROP_ZONE.pinned ? 'pinned' : id === DROP_ZONE.others ? 'others' : null;

/**
 * A drag in progress: the note being moved, and the card (or empty group's strip) and side it would
 * land on.
 */
interface DragState {
  id: string;
  overId: string | null;
  side: DropSide;
}

/**
 * The masonry grid. Splits pinned vs. others in the default active view. In the custom order the
 * cards can be dragged into place (mouse, or a long press on touch) or moved with Alt+Shift+arrow
 * keys, and across the Pinned/Others line to pin or unpin; see features/notes/noteOrder.ts.
 */
export function NotesGrid({
  filter,
  search,
  onOpen,
  onOpenList,
}: {
  filter: NotesFilter;
  search: string;
  onOpen: (note: NoteDto) => void;
  /** Shows a list: what a card's list chip does. */
  onOpenList: (listId: string) => void;
}) {
  const { data, isLoading, isError } = useNotes(filter);
  const emptyTrash = useEmptyTrash();
  const [confirmEmpty, setConfirmEmpty] = useState(false);
  const columnCount = useColumnCount();
  const { order, setOrder } = useNoteOrder();
  const move = useMoveNote();
  const [drag, setDrag] = useState<DragState | null>(null);
  const [announcement, setAnnouncement] = useState('');
  // A pointer drag that ends over the card it started on would also be a click, opening the note.
  const suppressClick = useRef(false);
  // A keyboard move can land the card in another column, which remounts it: focus follows it there.
  const refocus = useRef<string | null>(null);
  const sensors = useSensors(
    useSensor(MouseSensor, { activationConstraint: { distance: 8 } }),
    // A long press, so a swipe still scrolls the page.
    useSensor(TouchSensor, { activationConstraint: { delay: 250, tolerance: 8 } }),
  );

  // Sorted here as well as by the server, so switching the order rearranges the grid at once.
  const notes = useMemo(() => {
    const q = search.trim().toLowerCase();
    return (data ?? []).filter((n) => matchesSearch(n, q)).sort(sortNotesFor(filter.view, order));
  }, [data, search, filter.view, order]);

  useEffect(() => {
    const id = refocus.current;
    if (!id) return;
    refocus.current = null;
    document.querySelector<HTMLElement>(`[data-note-card="${CSS.escape(id)}"] [role="button"]`)?.focus();
  }, [notes]);

  if (isLoading) {
    return (
      <div className="flex items-start gap-4">
        {Array.from({ length: columnCount }).map((_, col) => (
          <div key={col} className="flex min-w-0 flex-1 flex-col gap-4">
            {Array.from({ length: 2 }).map((_, row) => (
              <div
                key={row}
                className="animate-pulse rounded-note border border-border-subtle bg-surface"
                style={{ height: 90 + (((col * 2 + row) * 37) % 120) }}
              />
            ))}
          </div>
        ))}
      </div>
    );
  }

  if (isError) {
    return <p className="py-20 text-center text-sm text-danger">Couldn’t load your notes.</p>;
  }

  if (notes.length === 0) {
    const copy = EMPTY_COPY[filter.view];
    return (
      <div className="grid place-items-center py-24 text-center">
        <BrandMark className="mb-4 size-12" />
        <p className="text-text-muted">{search ? 'No notes match your search.' : copy.title}</p>
        {!search && <p className="mt-1 text-sm text-text-faint">{copy.hint}</p>}
      </div>
    );
  }

  const showSections = filter.view === 'active' && !search;
  const pinned = notes.filter((n) => n.isPinned);
  const others = notes.filter((n) => !n.isPinned);
  const sections: Record<SectionName, NoteDto[]> = { pinned, others };
  const sectionOf = (id: string): SectionName => zoneSection(id) ?? (pinned.some((n) => n.id === id) ? 'pinned' : 'others');
  const showOrder = followsOrder(filter.view);
  const canArrange = showOrder && order === 'custom' && !search;
  // Crossing the line pins or unpins, which only makes sense where the line is drawn. The archive
  // has no "Pinned" heading, but a pin still sorts first there, so there a note stays in its group:
  // dropped among the others it would be put back by the sort.
  const crossGroups = showSections;
  const dragged = drag ? notes.find((n) => n.id === drag.id) : undefined;
  // While a note is dragged and the group it could join is empty, a strip stands in for that group.
  const zone: SectionName | null =
    crossGroups && drag
      ? sectionOf(drag.id) === 'others'
        ? pinned.length === 0 ? 'pinned' : null
        : others.length === 0 ? 'others' : null
      : null;

  /**
   * Sends a move into `into`, on `side` of `targetId` (null: into the empty group), if it changes
   * anything, and says what happened for screen readers. Into the other group, it pins or unpins.
   */
  const moveTo = (id: string, into: SectionName, targetId: string | null, side: DropSide) => {
    const list = sections[into];
    const neighbours = targetId ? dropNeighbours(list, id, targetId, side) : { afterNoteId: null, beforeNoteId: null };
    if (!neighbours) return false;
    const crossing = into !== sectionOf(id);
    move.mutate({ id, ...neighbours, ...(crossing && { isPinned: into === 'pinned' }) });
    const target = targetId ? list.find((n) => n.id === targetId) : undefined;
    const where = target ? `moved ${side} ${target.title || 'an untitled note'}` : '';
    setAnnouncement(
      crossing
        ? `${into === 'pinned' ? 'Pinned' : 'Unpinned'}${where ? ` and ${where}` : ''}.`
        : `${where.charAt(0).toUpperCase()}${where.slice(1)}.`,
    );
    return true;
  };

  /**
   * Alt+Shift+arrow on a focused card: one place earlier or later in its group, or past the line
   * into the other group (last of the pinned, first of the others) where crossing is allowed.
   */
  const moveByKey = (id: string, step: -1 | 1) => {
    const from = sectionOf(id);
    const list = sections[from];
    const at = list.findIndex((n) => n.id === id);
    const target = list[at + step];
    if (target) {
      refocus.current = id;
      moveTo(id, from, target.id, step < 0 ? 'before' : 'after');
      return;
    }
    // Up out of the pinned or down out of the others: there is nothing that way.
    if (!crossGroups || (from === 'pinned' ? step < 0 : step > 0)) return;
    refocus.current = id;
    if (from === 'others') moveTo(id, 'pinned', pinned.at(-1)?.id ?? null, 'after');
    else moveTo(id, 'others', others[0]?.id ?? null, 'before');
  };

  const onDragMove = ({ active, over }: DragMoveEvent) => {
    const id = String(active.id);
    const rect = active.rect.current.translated;
    let next: DragState = { id, overId: null, side: 'after' };
    const overId = over ? String(over.id) : null;
    if (over && overId && zoneSection(overId)) {
      next = { id, overId, side: 'after' };
    } else if (over && overId && rect && overId !== id && (crossGroups || sectionOf(overId) === sectionOf(id))) {
      const side: DropSide = rect.top + rect.height / 2 < over.rect.top + over.rect.height / 2 ? 'before' : 'after';
      next = { id, overId, side };
    }
    // Only a change re-renders: this runs on every pointer move.
    setDrag((d) => (d && d.overId === next.overId && d.side === next.side ? d : next));
  };

  const arrange = canArrange
    ? { drag, onMoveByKey: moveByKey, suppressClick }
    : undefined;

  const grid = (
    <>
      {showSections && pinned.length > 0 && (
        <Section label="Pinned" notes={pinned} columnCount={columnCount} onOpen={onOpen} onOpenList={onOpenList} arrange={arrange} />
      )}
      {zone === 'pinned' && <DropZone id={DROP_ZONE.pinned} label="Drop here to pin" active={drag?.overId === DROP_ZONE.pinned} />}
      <Section
        label={showSections && pinned.length > 0 ? 'Others' : undefined}
        notes={showSections ? others : notes}
        columnCount={columnCount}
        onOpen={onOpen}
        onOpenList={onOpenList}
        arrange={arrange}
      />
      {zone === 'others' && <DropZone id={DROP_ZONE.others} label="Drop here to unpin" active={drag?.overId === DROP_ZONE.others} />}
    </>
  );

  return (
    <div className="space-y-6">
      {showOrder && (
        <div className="flex flex-wrap items-center justify-end gap-x-4 gap-y-2">
          <NoteOrderMenu order={order} onChange={setOrder} />
        </div>
      )}
      <p aria-live="polite" className="sr-only">
        {announcement}
      </p>
      {canArrange ? (
        <DndContext
          sensors={sensors}
          collisionDetection={closestCenter}
          // The empty group's strip appears once a drag starts and moves the cards below it, so the
          // drop targets are measured again during the drag rather than only at its start.
          measuring={{ droppable: { strategy: MeasuringStrategy.Always } }}
          onDragStart={({ active }) => setDrag({ id: String(active.id), overId: null, side: 'after' })}
          onDragMove={onDragMove}
          onDragCancel={() => setDrag(null)}
          onDragEnd={() => {
            if (drag?.overId) {
              const into = sectionOf(drag.overId);
              moveTo(drag.id, into, zoneSection(drag.overId) ? null : drag.overId, drag.side);
            }
            suppressClick.current = true;
            setTimeout(() => (suppressClick.current = false), 0);
            setDrag(null);
          }}
        >
          {grid}
          <DragOverlay dropAnimation={null}>
            {dragged && (
              <div className="rotate-[-2deg] scale-[1.03] cursor-grabbing rounded-note elev-overlay">
                <NoteCard note={dragged} onOpen={() => {}} onOpenList={() => {}} />
              </div>
            )}
          </DragOverlay>
        </DndContext>
      ) : (
        grid
      )}
      {/* Hidden while searching: "all" would be ambiguous between the matches and the whole trash. */}
      {filter.view === 'trashed' && !search && (
        <div className="flex justify-center pb-4">
          <button
            type="button"
            disabled={emptyTrash.isPending}
            onClick={() => setConfirmEmpty(true)}
            className="focus-ring flex items-center gap-2 rounded-lg border border-border-strong px-4 py-2 text-sm font-medium text-danger transition hover:bg-danger-bg disabled:opacity-60"
          >
            <TrashIcon className="text-base" />
            Delete all
          </button>
        </div>
      )}
      {confirmEmpty && (
        <ConfirmDialog
          title="Empty the trash?"
          body={<EmptyTrashPrompt notes={notes} />}
          confirmLabel="Delete forever"
          tone="danger"
          busy={emptyTrash.isPending}
          onCancel={() => setConfirmEmpty(false)}
          onConfirm={() => {
            emptyTrash.mutate(notes.map((n) => n.id));
            setConfirmEmpty(false);
          }}
        />
      )}
    </div>
  );
}

/**
 * A labelled masonry group. Columns are packed in JS rather than by CSS `columns` so the cards read
 * left-to-right in the order the API returned them — see features/notes/masonry.ts.
 */
function Section({
  label,
  notes,
  columnCount,
  onOpen,
  onOpenList,
  arrange,
}: {
  label?: string;
  notes: NoteDto[];
  columnCount: number;
  onOpen: (note: NoteDto) => void;
  onOpenList: (listId: string) => void;
  /** Set in the custom order: the cards can be dragged and moved by key. */
  arrange?: Arrange;
}) {
  const columns = useMemo(
    () => distributeIntoColumns(notes, columnCount),
    [notes, columnCount],
  );

  return (
    <section>
      {label && (
        <h2 className="mb-2 px-1 text-xs font-semibold uppercase tracking-wider text-text-faint">
          {label}
        </h2>
      )}
      <div className="flex items-start gap-4">
        {columns.map((column, i) => (
          // Columns are positional, so the index is the only stable key available; the cards
          // inside carry note ids, which is what React actually needs to keep them identified.
          <div key={i} className="flex min-w-0 flex-1 flex-col gap-4">
            {column.map((n) =>
              arrange ? (
                <ArrangeableCard key={n.id} noteId={n.id} arrange={arrange}>
                  <NoteCard note={n} onOpen={onOpen} onOpenList={onOpenList} />
                </ArrangeableCard>
              ) : (
                <NoteCard key={n.id} note={n} onOpen={onOpen} onOpenList={onOpenList} />
              ),
            )}
          </div>
        ))}
      </div>
    </section>
  );
}

/**
 * Where a dragged note can join a group that has no notes yet: dropped here it is pinned (or
 * unpinned) and placed first.
 */
function DropZone({ id, label, active }: { id: string; label: string; active: boolean }) {
  const { setNodeRef } = useDroppable({ id });
  return (
    <div
      ref={setNodeRef}
      className={cn(
        'grid h-16 place-items-center rounded-note border-2 border-dashed text-sm transition-colors',
        active ? 'border-accent-ink bg-overlay-hover text-text' : 'border-border-strong text-text-muted',
      )}
    >
      {label}
    </div>
  );
}

/** What a card needs to take part in arranging. */
interface Arrange {
  drag: DragState | null;
  onMoveByKey: (id: string, step: -1 | 1) => void;
  suppressClick: { current: boolean };
}

/**
 * A card that can be dragged, and dropped on. Only the sensors' listeners are spread, not dnd kit's
 * attributes: the card inside is already the focusable button, and a second tab stop per note would
 * double every Tab. The keyboard path is Alt+Shift+arrow instead of dnd kit's Space-to-lift, because
 * Space on a card opens the note.
 */
function ArrangeableCard({
  noteId,
  arrange,
  children,
}: {
  noteId: string;
  arrange: Arrange;
  children: ReactNode;
}) {
  const draggable = useDraggable({ id: noteId });
  const droppable = useDroppable({ id: noteId });
  const { drag } = arrange;
  const indicator = drag && drag.overId === noteId ? drag.side : null;

  return (
    <div
      ref={(el) => {
        draggable.setNodeRef(el);
        droppable.setNodeRef(el);
      }}
      data-note-card={noteId}
      {...draggable.listeners}
      onKeyDown={(e) => {
        if (!e.altKey || !e.shiftKey) return;
        const step = e.key === 'ArrowLeft' || e.key === 'ArrowUp' ? -1 : e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : 0;
        if (!step) return;
        e.preventDefault();
        arrange.onMoveByKey(noteId, step);
      }}
      onClickCapture={(e) => {
        if (!arrange.suppressClick.current) return;
        e.stopPropagation();
        e.preventDefault();
      }}
      className={cn('relative touch-manipulation', drag?.id === noteId && 'opacity-40')}
    >
      {children}
      {indicator && (
        <div
          aria-hidden="true"
          className={cn(
            'pointer-events-none absolute inset-x-2 h-1 rounded-full bg-accent',
            indicator === 'before' ? '-top-2.5' : '-bottom-2.5',
          )}
        />
      )}
    </div>
  );
}

/** Column count for the grid, matching the `sm` / `lg` / `xl` breakpoints the layout used before. */
function useColumnCount(): number {
  const sm = useMediaQuery('(min-width: 640px)');
  const lg = useMediaQuery('(min-width: 1024px)');
  const xl = useMediaQuery('(min-width: 1280px)');
  if (xl) return 4;
  if (lg) return 3;
  if (sm) return 2;
  return 1;
}
