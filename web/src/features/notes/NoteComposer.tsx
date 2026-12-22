import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { noteColor } from './palette';
import { ChecklistEditor } from './ChecklistEditor';
import { rowsToSave, switchNoteType } from './checklist';
import { MAX_TITLE } from './draftSaver';
import { forgetNewNote, holdPage, keepNewNote, type NewNoteDraft } from './unsavedNotes';
import { BackgroundPicker, NoteTile } from './BackgroundPicker';
import { NOTE_BACKGROUNDS } from './backgroundImages';
import { ColorPicker } from '../../components/ColorPicker';
import { CheckSquareIcon, ImageIcon, PaletteIcon, XIcon } from '../../components/icons';
import { cn } from '../../lib/cn';
import { isAcceptedImage } from './media/useMediaUpload';
import { onListEnter } from './listEnter';
import { onHighlightKey } from './highlightKey';
import { ACCEPTED_IMAGE_TYPES, MAX_IMAGES_PER_NOTE } from './media/queries';
import { useAuth } from '../../auth/AuthContext';
import { useOfferUndo } from '../../components/undoContext';
import { SaveError } from '../../lib/apiError';
import { newUuid } from '../../lib/uuid';
import type { ChecklistItemDto, NoteType } from '../../api/types';

/** A file chosen before the note exists, with its local preview URL. */
interface QueuedFile {
  file: File;
  url: string;
}

/** Whether there is anything to save. Images alone are enough to make a note worth it. */
const hasContent = (d: NewNoteDraft) =>
  Boolean(d.title.trim() || d.body.trim() || rowsToSave(d.items).length || d.files.length);

/**
 * The pinned "Take a note…" composer. Collapsed it's a single bar; clicking expands it inline into
 * a card with a title, body (or checklist), and a color picker. Saving is explicit — only the Save
 * button commits the note; clicking outside discards the draft and offers it back. New notes are
 * filed into whichever lists are currently being filtered. `reopened` is a draft to go on with: one
 * discarded by mistake, or one that couldn't be saved.
 */
export function NoteComposer({
  defaultListIds,
  reopened,
  onReopen,
  onSave,
  attachError,
  onAttachError: setAttachError,
}: {
  defaultListIds: string[];
  reopened: NewNoteDraft | null;
  onReopen: (draft: NewNoteDraft) => void;
  onSave: (draft: NewNoteDraft) => void;
  attachError: string | null;
  onAttachError: (message: string | null) => void;
}) {
  const { user } = useAuth();
  const offerUndo = useOfferUndo();
  const ref = useRef<HTMLDivElement>(null);

  const [open, setOpen] = useState(reopened !== null);
  const [id, setId] = useState(() => reopened?.id ?? newUuid());
  const [showColors, setShowColors] = useState(false);
  const [type, setType] = useState<NoteType>(reopened?.type ?? 'Text');
  const [title, setTitle] = useState(reopened?.title ?? '');
  const [body, setBody] = useState(reopened?.body ?? '');
  const [items, setItems] = useState<ChecklistItemDto[]>(reopened?.items ?? []);
  const [color, setColor] = useState(reopened?.color ?? 'default');
  const [background, setBackground] = useState<string | null>(reopened?.background ?? null);
  // What the Text ↔ Checklist switch would make of the draft; null when its text is too long for a
  // checklist, which turns the switch off.
  const switched = useMemo(() => switchNoteType(type, body, items), [type, body, items]);

  const fileInput = useRef<HTMLInputElement>(null);
  const [queued, setQueued] = useState<QueuedFile[]>(() =>
    (reopened?.files ?? []).map((file) => ({ file, url: URL.createObjectURL(file) })),
  );

  const draft: NewNoteDraft = {
    id, type, title, body, items, color, background,
    listIds: reopened?.listIds ?? defaultListIds,
    files: queued.map((q) => q.file),
  };
  const unsaved = open && hasContent(draft);

  // Closing the page asks first while something is typed. When the composer itself goes away (the
  // session ended), the draft is kept instead, for whoever wrote it.
  useEffect(() => (unsaved ? holdPage() : undefined), [unsaved]);
  const latest = useRef<NewNoteDraft | null>(null);
  useEffect(() => {
    latest.current = unsaved ? draft : null;
  });
  const owner = user?.id ?? '';
  const reopenedId = reopened?.id;
  useEffect(() => {
    if (reopenedId) forgetNewNote(reopenedId);
    return () => {
      if (latest.current) keepNewNote(owner, latest.current, new SaveError('You were still writing it.', 'refused'));
    };
  }, [owner, reopenedId]);

  /** Queues files for upload once the note exists, with a local preview in the meantime. */
  function addFiles(files: File[]) {
    const room = MAX_IMAGES_PER_NOTE - queued.length;
    const accepted = files.filter(isAcceptedImage).slice(0, Math.max(room, 0));
    if (accepted.length < files.length) {
      setAttachError(
        files.some((f) => !isAcceptedImage(f))
          ? 'Only JPEG, PNG, WebP and GIF images can be attached.'
          : `A note can hold at most ${MAX_IMAGES_PER_NOTE} images.`,
      );
    }
    setQueued((q) => [...q, ...accepted.map((file) => ({ file, url: URL.createObjectURL(file) }))]);
  }

  function reset() {
    setOpen(false);
    setId(newUuid());
    setShowColors(false);
    setType('Text');
    setTitle('');
    setBody('');
    setItems([]);
    setColor('default');
    setBackground(null);
    setQueued((q) => {
      q.forEach((f) => URL.revokeObjectURL(f.url));
      return [];
    });
  }

  function save() {
    // The composer collapses at once either way, so the note never appears to hang while it and its
    // images upload.
    if (unsaved) onSave(draft);
    reset();
  }

  // Click-outside cancels: the draft is discarded, with an Undo, and the composer collapses. Saving
  // is explicit — only the Save button commits the note.
  useEffect(() => {
    if (!open) return;
    function onDown(e: MouseEvent) {
      if (!ref.current || ref.current.contains(e.target as Node)) return;
      if (unsaved) offerUndo('Note discarded', () => onReopen(draft));
      reset();
    }
    document.addEventListener('mousedown', onDown);
    return () => document.removeEventListener('mousedown', onDown);
  });

  const swatch = noteColor(color);

  const errorBanner = attachError ? (
    <div className="mb-2 flex items-start justify-between gap-2 rounded-lg bg-danger-bg px-3 py-2 text-sm text-danger">
      <span>{attachError}</span>
      <button
        type="button"
        onClick={() => setAttachError(null)}
        aria-label="Dismiss"
        className="focus-ring shrink-0 rounded p-0.5 hover:bg-overlay-hover"
      >
        <XIcon className="text-xs" />
      </button>
    </div>
  ) : null;

  if (!open) {
    return (
      <div className="mx-auto mb-8 max-w-xl">
        {errorBanner}
        <div className="flex items-center gap-2 rounded-xl border border-border-subtle bg-surface px-4 py-1 elev-panel">
        <button
          type="button"
          onClick={() => setOpen(true)}
          className="flex-1 py-2.5 text-left text-sm text-text-faint"
        >
          Take a note…
        </button>
        <button
          type="button"
          onClick={() => {
            setType('Checklist');
            setItems([{ id: null, text: '', isChecked: false, indent: 0, order: 0 }]);
            setOpen(true);
          }}
          title="New checklist"
          className="focus-ring grid size-8 place-items-center rounded-full text-text-muted transition hover:bg-surface-hover hover:text-text"
        >
          <CheckSquareIcon className="text-lg" />
        </button>
        </div>
      </div>
    );
  }

  return (
    <div
      ref={ref}
      // Same three entry points as the editor; files wait in the queue until the note has an id.
      onDragOver={(e) => e.preventDefault()}
      onDrop={(e) => {
        const files = Array.from(e.dataTransfer.files).filter(isAcceptedImage);
        if (!files.length) return;
        e.preventDefault();
        addFiles(files);
      }}
      onPaste={(e) => {
        const files = Array.from(e.clipboardData.files).filter(isAcceptedImage);
        if (!files.length) return; // let normal text paste through
        e.preventDefault();
        addFiles(files);
      }}
      className="mx-auto mb-8 max-w-xl rounded-xl border elev-raised"
      style={{ backgroundColor: swatch.bg, borderColor: swatch.border }}
    >
      <div className="relative isolate rounded-t-xl p-4">
        <NoteTile name={background} color={color} />
        {errorBanner}

        {queued.length > 0 && (
          <div className="mb-3 grid grid-cols-4 gap-2">
            {queued.map((q) => (
              <div key={q.url} className="group/q relative aspect-square overflow-hidden rounded-lg">
                <img src={q.url} alt="" className="size-full object-cover" />
                <button
                  type="button"
                  onClick={() => {
                    URL.revokeObjectURL(q.url);
                    setQueued((list) => list.filter((x) => x.url !== q.url));
                  }}
                  aria-label="Remove image"
                  className="focus-ring absolute right-1 top-1 grid size-6 place-items-center rounded-full bg-black/70 text-white opacity-0 transition-opacity hover:bg-black/85 group-hover/q:opacity-100 focus-visible:opacity-100 touch:opacity-100"
                >
                  <XIcon className="text-xs" />
                </button>
              </div>
            ))}
          </div>
        )}

        <input
          autoFocus
          value={title}
          onChange={(e) => setTitle(e.target.value)}
          placeholder="Title"
          maxLength={MAX_TITLE}
          className="w-full bg-transparent text-base font-medium outline-none placeholder:text-text-faint"
        />
        <div className="mt-2">
          {type === 'Checklist' ? (
            <ChecklistEditor items={items} onChange={setItems} />
          ) : (
            <textarea
              value={body}
              onChange={(e) => setBody(e.target.value)}
              onKeyDown={(e) => onHighlightKey(e, setBody) || onListEnter(setBody)(e)}
              placeholder="Take a note…"
              // Grows with its text (`field-sizing: content`), then scrolls past half the window.
              className="field-sizing-content max-h-[50dvh] min-h-15 w-full resize-none bg-transparent text-sm outline-none placeholder:text-text-faint"
            />
          )}
        </div>

        {showColors && (
          <div className="mt-3 rounded-lg border border-border-subtle bg-canvas/40 p-2">
            <ColorPicker
              value={color}
              onPick={(c) => {
                setColor(c);
                // With backgrounds below, the panel stays for one of those too.
                if (NOTE_BACKGROUNDS.length === 0) setShowColors(false);
              }}
            />
            <BackgroundPicker
              value={background}
              color={color}
              onPick={(b) => {
                setBackground(b);
                setShowColors(false);
              }}
            />
          </div>
        )}
      </div>

      <div className="flex items-center justify-between border-t border-overlay-line px-3 py-2">
        <div className="flex items-center gap-1">
          <ComposerTool label="Background" onClick={() => setShowColors((s) => !s)}>
            <PaletteIcon className="text-lg" />
          </ComposerTool>
          <ComposerTool
            label={
              type === 'Checklist' ? 'Switch to text' : switched ? 'Switch to checklist' : 'Too long for a checklist'
            }
            onClick={() => {
              if (!switched) return;
              setType(switched.type);
              setBody(switched.body);
              setItems(switched.items);
            }}
            disabled={!switched}
          >
            <CheckSquareIcon className={cn('text-lg', type === 'Checklist' && 'text-accent-ink')} />
          </ComposerTool>
          <ComposerTool
            label={
              queued.length >= MAX_IMAGES_PER_NOTE
                ? `Limit is ${MAX_IMAGES_PER_NOTE} images`
                : 'Add image'
            }
            onClick={() => fileInput.current?.click()}
            disabled={queued.length >= MAX_IMAGES_PER_NOTE}
          >
            <ImageIcon className="text-lg" />
          </ComposerTool>
          <input
            ref={fileInput}
            type="file"
            accept={ACCEPTED_IMAGE_TYPES}
            multiple
            hidden
            onChange={(e) => {
              addFiles(Array.from(e.target.files ?? []));
              e.target.value = ''; // so picking the same file twice still fires
            }}
          />
        </div>
        <button
          type="button"
          onClick={save}
          className="focus-ring rounded-md px-4 py-1.5 text-sm font-medium text-text-muted transition hover:bg-overlay-hover hover:text-text"
        >
          Save
        </button>
      </div>
    </div>
  );
}

/** A small icon button in the composer toolbar. */
function ComposerTool({
  label,
  onClick,
  disabled,
  children,
}: {
  label: string;
  onClick: () => void;
  disabled?: boolean;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      onClick={onClick}
      disabled={disabled}
      className="focus-ring grid size-8 place-items-center rounded-full text-text-muted transition hover:bg-overlay-hover hover:text-text disabled:cursor-not-allowed disabled:opacity-40 disabled:hover:bg-transparent"
    >
      {children}
    </button>
  );
}
