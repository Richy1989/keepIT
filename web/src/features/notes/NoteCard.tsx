import { useState, type CSSProperties, type ReactNode } from 'react';
import { useDeleteNote, useSetNoteState, useUpdateNote } from './queries';
import { useNoteStateWithUndo } from './useNoteStateWithUndo';
import { Markdown } from './Markdown';
import { checklistRows, indentOf, setItemChecked } from './checklist';
import { NoteImage } from './media/NoteImage';
import { CardAudio } from './media/CardAudio';
import { PhotoBackdrop } from './media/PhotoBackdrop';
import { splitMedia } from './media/queries';
import { noteColor } from './palette';
import { MAX_CARD_RECORDINGS, MAX_PREVIEW_ITEMS } from './masonry';
import { ReminderChip } from './ReminderChip';
import { ReminderMenu } from './ReminderMenu';
import { CollaboratorFaces } from './CollaboratorFaces';
import { BackgroundPicker, NoteTile } from './BackgroundPicker';
import { cardDateLabel } from './cardDate';
import { useLists } from '../lists/queries';
import { ColorPicker } from '../../components/ColorPicker';
import {
  ArchiveIcon,
  CheckIcon,
  ClockIcon,
  GlobeIcon,
  PaletteIcon,
  PinIcon,
  RestoreIcon,
  TrashIcon,
} from '../../components/icons';
import { cn } from '../../lib/cn';
import type { NoteDto, NoteField, UpdateNoteDto } from '../../api/types';



/**
 * Builds an UpdateNoteDto from a note plus overrides (used for inline color / checklist edits),
 * naming only the overridden fields: the rest are sent as cached, which may be behind the server,
 * and must not overwrite what a collaborator changed meanwhile.
 */
function toUpdate(note: NoteDto, overrides: Partial<UpdateNoteDto>, fields: NoteField[]): UpdateNoteDto {
  return {
    type: note.type,
    title: note.title,
    body: note.body,
    color: note.color,
    background: note.background,
    checklistItems: note.checklistItems,
    ...overrides,
    fields,
  };
}

/**
 * A single note card in the masonry grid. The body opens the editor on click; pin and the hover
 * toolbar (color / archive / trash, or restore / delete in the trash view) act directly; the ones
 * that take the note out of view offer an Undo. Checklist
 * items can be ticked inline, and the chips of the lists it is in open that list.
 */
export function NoteCard({
  note,
  onOpen,
  onOpenList,
}: {
  note: NoteDto;
  onOpen: (note: NoteDto) => void;
  onOpenList: (listId: string) => void;
}) {
  const setState = useSetNoteState();
  const moveWithUndo = useNoteStateWithUndo();
  const update = useUpdateNote();
  const del = useDeleteNote();
  const [showColors, setShowColors] = useState(false);
  const [showReminder, setShowReminder] = useState(false);
  const swatch = noteColor(note.color);
  // A note's attachments are one list of both kinds; the hero is a picture, and a recording has
  // nothing to show, so they are separated before anything renders.
  const { images, recordings } = splitMedia(note.media);
  // A card with a picture is a photo card: painted on the photo rather than on its colour.
  const hero = images.at(0);

  // As on Android (and in Google Keep), a card lists only what is left to do; the ticked rows fold
  // away as they do in the editor, and one line says how many there are.
  const openRows = checklistRows(note.checklistItems).filter(({ item }) => !item.isChecked);
  const tickedItems = note.checklistItems.length - openRows.length;
  // The caller's lists this note is in, in the sidebar's order. Shared with the sidebar's query, so
  // this costs no fetch; an id the cache doesn't know yet (a list just made elsewhere) waits for it.
  const { data: allLists } = useLists();
  const lists = (allLists ?? []).filter((l) => note.listIds.includes(l.id));

  function toggleItem(stored: number, checked: boolean) {
    if (!note.canEdit) return; // viewers can't change content
    // Addressed by stored index, because the preview is sorted for display and rows on an
    // optimistically-created note may all carry `id: null`. setItemChecked applies the parent/child
    // rule: a parent carries its whole group, and a child's change recomputes its parent. The stored
    // order stays the row's home position; the display sort is what sinks a ticked row to the bottom.
    update.mutate({
      id: note.id,
      body: toUpdate(
        note,
        // With the rows the tick was made on: the card may be behind the server, and the tick must
        // not undo what someone else changed meanwhile (see checklistMerge.ts).
        {
          checklistItems: setItemChecked(note.checklistItems, stored, checked),
          checklistBase: note.checklistItems,
        },
        ['ChecklistItems'],
      ),
    });
  }

  return (
    // Focusable and Enter/Space-activated: the card is the only way into the editor, so leaving it
    // a bare click target locked keyboard and screen-reader users out of opening a note entirely.
    <div
      role="button"
      tabIndex={0}
      aria-label={note.title || 'Untitled note'}
      onClick={() => onOpen(note)}
      onKeyDown={(e) => {
        if (e.target !== e.currentTarget) return; // a nested control owns the key
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          onOpen(note);
        }
      }}
      // `.note-card` (index.css) paints the colour, outline and shadow from the two variables, so no
      // utility here may set a background, border or shadow. overflow-hidden so a full-bleed hero
      // follows the rounded corners; isolate so the photo backdrop's -z-10 stays inside the card.
      className={cn(
        'note-card focus-ring group relative isolate block w-full overflow-hidden p-4 text-left transition hover:-translate-y-0.5',
        hero && 'note-card-photo',
      )}
      style={{ '--card-bg': swatch.bg, '--card-border': swatch.border } as CSSProperties}
    >
      {/* A photo takes the place of the colour, and of the background image drawn over it. */}
      {hero ? <PhotoBackdrop noteId={note.id} media={hero} /> : <NoteTile name={note.background} color={note.color} />}

      {/* Pin — visible on hover, or always when pinned. */}
      <button
        type="button"
        onClick={(e) => {
          e.stopPropagation();
          setState.mutate({ id: note.id, state: { isPinned: !note.isPinned } });
        }}
        title={note.isPinned ? 'Unpin' : 'Pin'}
        className={cn(
          'focus-ring absolute right-2 top-2 z-10 grid size-8 place-items-center rounded-full text-text-muted transition hover:bg-overlay-hover hover:text-text',
          note.isPinned ? 'opacity-100 text-text' : 'opacity-0 group-hover:opacity-100 touch:opacity-100',
          // Over a photo the muted pin all but disappears, so it gets a pane of dark glass.
          hero && 'border border-white/25 bg-black/40 text-white backdrop-blur-md hover:bg-black/60 hover:text-white',
        )}
      >
        <PinIcon className="text-base" />
      </button>

      {/* Full-bleed hero: negative margins cancel the card's p-4 so the image reaches the edges.
          Its lower part fades out into PhotoBackdrop, the same photo blurred, so the title, body
          and checklist below sit on the photo's colours. They read whatever the photo is: the
          backdrop's scrim and the card's --photo-text tokens are what hold them to AA. */}
      {hero && (
        <div className="relative -mx-4 -mt-4 mb-1 [mask-image:linear-gradient(to_bottom,#000_60%,transparent)]">
          <NoteImage noteId={note.id} media={hero} size="preview" />
          {images.length > 1 && (
            // Top-left, because the pin owns the top-right corner.
            <span className="absolute left-2 top-2 rounded-full border border-white/25 bg-black/40 px-2 py-0.5 text-[11px] font-semibold text-white backdrop-blur-md">
              +{images.length - 1}
            </span>
          )}
        </div>
      )}

      {note.title && (
        <h3 className={cn('mb-1.5 text-[15px] font-semibold leading-snug tracking-[-0.01em] text-text', !hero && 'pr-8')}>
          {note.title}
        </h3>
      )}

      {/* A voice note plays from the card itself — it has nothing to show, and making someone open
          the note to hear a twelve-second recording is a click for nothing. Capped, because a card
          is still a summary: past the cap the note is the place to go. */}
      {recordings.length > 0 && (
        <div className="mb-2 flex flex-col gap-1.5">
          {recordings.slice(0, MAX_CARD_RECORDINGS).map((rec) => (
            <CardAudio key={rec.id} noteId={note.id} media={rec} />
          ))}
          {recordings.length > MAX_CARD_RECORDINGS && (
            <p className="text-xs text-text-faint">
              +{recordings.length - MAX_CARD_RECORDINGS} more in the note
            </p>
          )}
        </div>
      )}

      {note.type === 'Checklist' ? (
        <ul className="space-y-1">
          {openRows
            .slice(0, MAX_PREVIEW_ITEMS)
            .map(({ item: it, index }) => (
              <li
                key={it.id ?? `row-${index}`}
                className={cn('flex items-start gap-2 text-sm', indentOf(it) === 1 && 'ml-6')}
              >
                <button
                  type="button"
                  role="checkbox"
                  aria-checked={!!it.isChecked}
                  aria-label={it.text || 'List item'}
                  disabled={!note.canEdit}
                  onClick={(e) => {
                    e.stopPropagation();
                    toggleItem(index, !it.isChecked);
                  }}
                  className={cn(
                    'mt-px grid size-4.5 shrink-0 place-items-center rounded-md border-[1.5px] transition',
                    it.isChecked
                      ? 'border-accent bg-accent text-black'
                      : 'border-border-control hover:border-text-muted',
                    !note.canEdit && 'cursor-default',
                  )}
                >
                  {it.isChecked && <CheckIcon className="text-[10px]" />}
                </button>
                <span className={cn('text-text', it.isChecked && 'text-text-faint line-through')}>
                  {it.text}
                </span>
              </li>
            ))}
          {openRows.length > MAX_PREVIEW_ITEMS && (
            <li className="pl-6 text-xs text-text-faint">
              + {openRows.length - MAX_PREVIEW_ITEMS} more
            </li>
          )}
          {tickedItems > 0 && (
            <li className="pl-6 text-xs text-text-faint">
              + {tickedItems === 1 ? '1 ticked item' : `${tickedItems} ticked items`}
            </li>
          )}
        </ul>
      ) : (
        note.body && (
          <Markdown text={note.body} preview={600} />
        )
      )}

      {!note.title && !note.body && note.checklistItems.length === 0 && (
        <p className="text-sm italic text-text-faint">Empty note</p>
      )}

      {/* Color popover. */}
      {showColors && (
        <div
          onClick={(e) => e.stopPropagation()}
          className="mt-3 rounded-lg border border-border-subtle bg-canvas/60 p-2"
        >
          <ColorPicker
            value={note.color}
            onPick={(key) => {
              update.mutate({
                id: note.id,
                body: toUpdate(note, { color: key === 'default' ? null : key }, ['Color']),
              });
              setShowColors(false);
            }}
          />
          <BackgroundPicker
            value={note.background}
            color={note.color}
            onPick={(name) => {
              update.mutate({ id: note.id, body: toUpdate(note, { background: name }, ['Background']) });
              setShowColors(false);
            }}
          />
        </div>
      )}

      {/* Reminder popover. */}
      {showReminder && <ReminderMenu note={note} onClose={() => setShowReminder(false)} />}

      {/* The lists it is in, as chips: each opens its list. */}
      {lists.length > 0 && (
        <div className="mt-3 flex flex-wrap gap-1.5">
          {lists.map((l) => (
            <button
              key={l.id}
              type="button"
              title={`Show the list ${l.name}`}
              onClick={(e) => {
                e.stopPropagation();
                onOpenList(l.id);
              }}
              className="focus-ring flex min-w-0 max-w-full items-center gap-1 rounded-full bg-overlay-lift px-2 py-0.5 text-xs text-text-muted transition hover:bg-overlay-hover hover:text-text"
            >
              <span aria-hidden="true" className="shrink-0">
                {l.icon ?? '#'}
              </span>
              <span className="truncate">{l.name}</span>
            </button>
          ))}
        </div>
      )}

      {/*
        Footer: the reminder chip on the left, the faces and the date on the right. With a mouse the
        toolbar takes the row's place on hover (or while it holds the keyboard focus) instead of
        reserving room of its own, which crowded the chip and the date out of a narrow column. On a
        touch screen, where nothing hovers, the toolbar is a row of its own underneath.
      */}
      <div className="relative mt-3">
        <div className="flex min-h-8 items-center gap-2 transition hover-device:group-hover:opacity-0 hover-device:group-focus-within:opacity-0">
          <div className="flex min-w-0 flex-1">
            {!note.isTrashed && <ReminderChip note={note} onClick={() => setShowReminder(true)} inTabOrder={false} />}
          </div>
          <div className="flex shrink-0 items-center gap-1.5">
            {note.isPublic && (
              <span title="Published: anyone with the link can open it" className="text-text-faint">
                <GlobeIcon className="text-sm" />
                <span className="sr-only">Published to the web</span>
              </span>
            )}
            <CollaboratorFaces note={note} onPhoto={!!hero} />
            {note.createdAtUtc && (
              <time
                className="whitespace-nowrap text-xs text-text-faint"
                dateTime={note.createdAtUtc}
                title={formatDateFull(note.createdAtUtc)}
              >
                {cardDateLabel(parseBackendUtc(note.createdAtUtc))}
              </time>
            )}
          </div>
        </div>
        <div className="absolute inset-0 flex items-center gap-1 opacity-0 transition group-hover:opacity-100 group-focus-within:opacity-100 touch:static touch:mt-1 touch:opacity-100">
        {note.isTrashed ? (
          <>
            <CardTool
              label="Restore"
              onClick={() => moveWithUndo(note.id, { isTrashed: false }, 'Note restored')}
            >
              <RestoreIcon className="text-base" />
            </CardTool>
            {/* Purging is the owner's call; a collaborator's trash just hides it from their grid. */}
            {note.isOwner && (
              <CardTool label="Delete forever" onClick={() => del.mutate(note.id)}>
                <TrashIcon className="text-base" />
              </CardTool>
            )}
          </>
        ) : (
          <>
            {note.canEdit && (
              <CardTool label="Background" onClick={() => setShowColors((s) => !s)}>
                <PaletteIcon className="text-base" />
              </CardTool>
            )}
            {/* Reminders are per-user, so viewers get this too — no canEdit gate. */}
            <CardTool label="Remind me" onClick={() => setShowReminder((s) => !s)}>
              <ClockIcon className="text-base" />
            </CardTool>
            <CardTool
              label={note.isArchived ? 'Unarchive' : 'Archive'}
              onClick={() =>
                moveWithUndo(
                  note.id,
                  { isArchived: !note.isArchived },
                  note.isArchived ? 'Note unarchived' : 'Note archived',
                )
              }
            >
              <ArchiveIcon className={cn('text-base', note.isArchived && 'text-accent-ink')} />
            </CardTool>
            <CardTool
              label="Trash"
              onClick={() => moveWithUndo(note.id, { isTrashed: true }, 'Note moved to trash')}
            >
              <TrashIcon className="text-base" />
            </CardTool>
          </>
        )}
        </div>
      </div>
    </div>
  );
}

/** Normalizes a backend UTC timestamp: the SQLite dev provider can omit the zone designator. */
function parseBackendUtc(iso: string): Date {
  return new Date(/[zZ]|[+-]\d\d:?\d\d$/.test(iso) ? iso : `${iso}Z`);
}

/** The unabridged local timestamp, for the footer date's tooltip. */
function formatDateFull(iso: string) {
  return parseBackendUtc(iso).toLocaleString(undefined, {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

/** A small icon button in the card's hover toolbar. */
function CardTool({
  label,
  onClick,
  children,
}: {
  label: string;
  onClick: () => void;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      onClick={(e) => {
        e.stopPropagation();
        onClick();
      }}
      className="focus-ring grid size-8 place-items-center rounded-full text-text-muted transition hover:bg-overlay-hover hover:text-text"
    >
      {children}
    </button>
  );
}
