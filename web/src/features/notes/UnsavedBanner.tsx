import { useSyncExternalStore } from 'react';
import { subscribeUnsaved, unsavedNotes, type UnsavedNote } from './unsavedNotes';

/**
 * The notes whose text is only in this tab, with why and what to do about it. The one open in the
 * editor is left out: it says so there.
 */
export function UnsavedBanner({
  openNoteId,
  onOpen,
  onRetry,
  onDiscard,
}: {
  openNoteId: string | null;
  onOpen: (note: UnsavedNote) => void;
  onRetry: (note: UnsavedNote) => void;
  onDiscard: (note: UnsavedNote) => void;
}) {
  const notes = useSyncExternalStore(subscribeUnsaved, unsavedNotes).filter(
    (n) => n.kind === 'new' || n.place.noteId !== openNoteId,
  );

  return (
    <div role="alert" className="mx-auto max-w-xl">
      {notes.map((note) => (
        <div
          key={note.key}
          className="mb-3 flex flex-wrap items-center gap-x-3 gap-y-1 rounded-lg bg-danger-bg px-3 py-2 text-sm text-danger"
        >
          <span className="min-w-0 flex-1 basis-60 wrap-anywhere">
            “{note.title}” isn’t saved. {note.error.message}
          </span>
          <span className="flex gap-1">
            {note.error.kind !== 'gone' && <Action label="Try again" onClick={() => onRetry(note)} />}
            <Action
              label={note.error.kind === 'gone' ? 'Open as a new note' : 'Open'}
              onClick={() => onOpen(note)}
            />
            <Action label="Discard" onClick={() => onDiscard(note)} />
          </span>
        </div>
      ))}
    </div>
  );
}

function Action({ label, onClick }: { label: string; onClick: () => void }) {
  return (
    <button
      type="button"
      onClick={onClick}
      className="focus-ring rounded-md px-2 py-1 font-medium transition hover:bg-overlay-hover"
    >
      {label}
    </button>
  );
}
