import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import {
  closestCenter,
  DndContext,
  DragOverlay,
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

/** The two groups a note can be dragged within; a drag never crosses from one to the other. */
type SectionName = 'pinned' | 'others';

/** A drag in progress: the note being moved, and the card and side it would land on. */
interface DragState {
  id: string;
  overId: string | null;
  side: DropSide;
}

/**
 * The masonry grid. Splits pinned vs. others in the default active view. In the custom order the
 * cards can be dragged into place (mouse, or a long press on touch) or moved with Alt+Shift+arrow
 * keys; see features/notes/noteOrder.ts.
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
  // The archive has no "Pinned" heading, but a pin still sorts first there, so pinned and other
  // notes are separate drag groups in every view that follows the order: a note dropped among the
  // other group would be put back by the sort.
  const pinned = notes.filter((n) => n.isPinned);
  const others = notes.filter((n) => !n.isPinned);
  const sections: Record<SectionName, NoteDto[]> = { pinned, others };
  const sectionOf = (id: string): SectionName => (pinned.some((n) => n.id === id) ? 'pinned' : 'others');
  const showOrder = followsOrder(filter.view);
  const canArrange = showOrder && order === 'custom' && !search;
  const dragged = drag ? notes.find((n) => n.id === drag.id) : undefined;

  /** Sends a move, if it changes anything, and says what happened for screen readers. */
  const moveTo = (id: string, targetId: string, side: DropSide) => {
    const list = sections[sectionOf(id)];
    const neighbours = dropNeighbours(list, id, targetId, side);
    if (!neighbours) return false;
    move.mutate({ id, ...neighbours });
    const target = list.find((n) => n.id === targetId);
    setAnnouncement(`Moved ${side} ${target?.title || 'an untitled note'}.`);
    return true;
  };

  /** Alt+Shift+arrow on a focused card: one place earlier or later in its group. */
  const moveByKey = (id: string, step: -1 | 1) => {
    const list = sections[sectionOf(id)];
    const at = list.findIndex((n) => n.id === id);
    const target = list[at + step];
    if (!target) return;
    refocus.current = id;
    moveTo(id, target.id, step < 0 ? 'before' : 'after');
  };

  const onDragMove = ({ active, over }: DragMoveEvent) => {
    const id = String(active.id);
    const rect = active.rect.current.translated;
    let next: DragState = { id, overId: null, side: 'after' };
    if (over && rect && over.id !== active.id && sectionOf(String(over.id)) === sectionOf(id)) {
      const side: DropSide = rect.top + rect.height / 2 < over.rect.top + over.rect.height / 2 ? 'before' : 'after';
      next = { id, overId: String(over.id), side };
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
      <Section
        label={showSections && pinned.length > 0 ? 'Others' : undefined}
        notes={showSections ? others : notes}
        columnCount={columnCount}
        onOpen={onOpen}
        onOpenList={onOpenList}
        arrange={arrange}
      />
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
          onDragStart={({ active }) => setDrag({ id: String(active.id), overId: null, side: 'after' })}
          onDragMove={onDragMove}
          onDragCancel={() => setDrag(null)}
          onDragEnd={() => {
            if (drag?.overId) moveTo(drag.id, drag.overId, drag.side);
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
