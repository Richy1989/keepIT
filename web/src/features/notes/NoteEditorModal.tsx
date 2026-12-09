import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useSetNoteLists, useUpdateNote } from './queries';
import { useNoteStateWithUndo } from './useNoteStateWithUndo';
import { useRevokeShare } from './shareQueries';
import { noteColor } from './palette';
import { ChecklistEditor } from './ChecklistEditor';
import { checklistSections, indentOf, rowsToSave, switchNoteType } from './checklist';
import { TickedHeader } from './TickedHeader';
import { Markdown } from './Markdown';
import { MarkdownToolbar } from './MarkdownToolbar';
import { onHighlightKey } from './highlightKey';
import { ReminderChip } from './ReminderChip';
import { ReminderMenu } from './ReminderMenu';
import { ShareDialog } from './ShareDialog';
import { MediaStrip } from './media/MediaStrip';
import { MediaLightbox } from './media/MediaLightbox';
import { useMediaUpload, isAcceptedImage } from './media/useMediaUpload';
import { useDeleteNoteMedia, ACCEPTED_IMAGE_TYPES, MAX_IMAGES_PER_NOTE } from './media/queries';
import { onListEnter } from './listEnter';
import { BackgroundPicker, NoteTile } from './BackgroundPicker';
import { ColorPicker } from '../../components/ColorPicker';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { useLists } from '../lists/queries';
import { ListPicker } from '../lists/ListPicker';
import { ListGlyph } from '../lists/ListIconPicker';
import { useAuth } from '../../auth/AuthContext';
import {
  CheckIcon,
  CheckSquareIcon,
  ClockIcon,
  EyeIcon,
  ImageIcon,
  MaximizeIcon,
  MinimizeIcon,
  PaletteIcon,
  PencilIcon,
  PlusIcon,
  RestoreIcon,
  ShareIcon,
  TrashIcon,
  XIcon,
} from '../../components/icons';
import { cn } from '../../lib/cn';
import { useFocusTrap } from '../../lib/useFocusTrap';
import type { ChecklistItemDto, NoteDto, NoteField, NoteType } from '../../api/types';

/** Returns true when two id sets differ (order-independent). */
function listsChanged(a: string[], b: string[]): boolean {
  if (a.length !== b.length) return true;
  const set = new Set(a);
  return b.some((id) => !set.has(id));
}

const EXPANDED_STORAGE = 'keepit:editor-expanded';

/**
 * Whether this browser last left the editor expanded. Per device, like the theme: a wide window
 * wants it and a phone doesn't. Storage can be blocked, which just means the default size.
 */
function readExpanded(): boolean {
  try {
    return localStorage.getItem(EXPANDED_STORAGE) === '1';
  } catch {
    return false;
  }
}

function storeExpanded(expanded: boolean) {
  try {
    localStorage.setItem(EXPANDED_STORAGE, expanded ? '1' : '0');
  } catch {
    // Not remembered, which costs one click next time.
  }
}

/**
 * Full-note editor shown over the grid. Edits title, body/checklist, color, and list membership;
 * persists on close (content via PUT, list membership via the per-user lists endpoint) only when
 * something actually changed.
 *
 * On a shared note the caller's access governs what's editable: a viewer (`canEdit === false`) sees
 * the content read-only but can still file it into their own lists (list membership is per-user).
 * Only the owner can open the share dialog.
 */
export function NoteEditorModal({ note, onClose }: { note: NoteDto; onClose: () => void }) {
  const update = useUpdateNote();
  const setLists = useSetNoteLists();
  const moveWithUndo = useNoteStateWithUndo();
  const revoke = useRevokeShare(note.id);
  const { user } = useAuth();
  const { data: allLists } = useLists();

  const canEdit = note.canEdit;

  const { pending, errors, addFiles, dismissError } = useMediaUpload(note.id);
  const deleteMedia = useDeleteNoteMedia();
  const fileInput = useRef<HTMLInputElement>(null);
  const [lightbox, setLightbox] = useState<number | null>(null);
  // Images and recordings are capped separately on the server, so only images count here.
  const atImageLimit =
    note.media.filter((m) => m.kind !== 'Audio').length + pending.length >= MAX_IMAGES_PER_NOTE;

  /** Collaborator-only: remove the caller's own share, dropping the note from their grid. */
  function leaveNote() {
    if (note.isOwner || !user) return;
    revoke.mutate(user.id, { onSettled: onClose });
  }

  // The note as it was when the editor opened: what a save compares against to find what this
  // editor changed. Not `note` itself — realtime keeps that current, so a title a collaborator
  // changed meanwhile would look like this editor's change and be sent back over theirs.
  const [opened] = useState(note);
  const [type, setType] = useState<NoteType>(note.type);
  const [title, setTitle] = useState(note.title ?? '');
  const [body, setBody] = useState(note.body ?? '');
  const [items, setItems] = useState<ChecklistItemDto[]>(note.checklistItems);
  const [color, setColor] = useState(note.color ?? 'default');
  const [background, setBackground] = useState<string | null>(note.background ?? null);
  const [listIds, setListIds] = useState<string[]>(note.listIds);
  // The lists it is in, in the sidebar's order; a list made elsewhere waits for the lists query.
  const noteLists = (allLists ?? []).filter((l) => listIds.includes(l.id));
  const [showColors, setShowColors] = useState(false);
  const [showLists, setShowLists] = useState(false);
  const [showReminder, setShowReminder] = useState(false);
  const [showShare, setShowShare] = useState(false);
  const [confirmLeave, setConfirmLeave] = useState(false);
  const [preview, setPreview] = useState(false);
  const [expanded, setExpanded] = useState(readExpanded);
  // What the Text ↔ Checklist switch would make of the note; null when its text is too long for a
  // checklist, which turns the switch off.
  const switched = useMemo(() => switchNoteType(type, body, items), [type, body, items]);
  const bodyRef = useRef<HTMLTextAreaElement>(null);
  const panelRef = useRef<HTMLDivElement>(null);
  // Released for the share dialog, the leave confirmation and the image viewer alike: each renders
  // outside the panel, so a trap scoped to the panel would keep pulling focus back out of them.
  // Whichever child is up owns the tab ring while it is.
  useFocusTrap(panelRef, !showShare && !confirmLeave && lightbox === null);

  /** Sends what this editor changed, if anything. Every way out of the editor goes through here. */
  function persist() {
    const cleanItems = rowsToSave(items);

    // Both sides are compared and saved, whatever `type` is. The Text ↔ Checklist switch converts
    // one into the other and empties the side it leaves (`switchNoteType`), so a switched note
    // sends both: the content in its new form, and the old form cleared, which leaves nothing
    // hidden behind the switch on the server either.
    const nextBody = body.trim() || null;
    const nextColor = color === 'default' ? null : color;
    // What differs from the note as it was opened, and so all the update sets: a collaborator may
    // have changed another part meanwhile, which sending the whole note would undo.
    const changed: NoteField[] = [];
    if (type !== opened.type) changed.push('Type');
    if ((title.trim() || null) !== (opened.title ?? null)) changed.push('Title');
    if (nextBody !== (opened.body ?? null)) changed.push('Body');
    if (nextColor !== (opened.color ?? null)) changed.push('Color');
    if (background !== (opened.background ?? null)) changed.push('Background');
    if (
      JSON.stringify(cleanItems.map((i) => [i.text, indentOf(i), i.isChecked])) !==
      JSON.stringify(opened.checklistItems.map((i) => [i.text, indentOf(i), i.isChecked]))
    ) {
      changed.push('ChecklistItems');
    }

    // Only owners/editors persist content; viewers can't (the server would 403 anyway).
    if (canEdit && changed.length > 0) {
      update.mutate({
        id: note.id,
        body: {
          type,
          title: title.trim() || null,
          body: nextBody,
          color: nextColor,
          background,
          checklistItems: cleanItems,
          // The rows this editor opened with, so the server applies only what it changed and keeps
          // what someone else ticked, added or deleted while it was open (see checklistMerge.ts).
          checklistBase: [...opened.checklistItems].sort((a, b) => a.order - b.order),
          fields: changed,
        },
      });
    }
    // List membership is per-user — allowed even for viewers.
    if (listsChanged(listIds, opened.listIds)) {
      setLists.mutate({ id: note.id, listIds });
    }
  }

  function save() {
    persist();
    onClose();
  }

  /**
   * Moves the note to the trash (or out of it) and closes, offering an Undo. What was typed goes
   * first, so the note comes back as it was left. Trash is per-user state, so viewers may too.
   */
  function trashOrRestore() {
    persist();
    if (note.isTrashed) moveWithUndo(note.id, { isTrashed: false }, 'Note restored');
    else moveWithUndo(note.id, { isTrashed: true }, 'Note moved to trash');
    onClose();
  }

  // Esc closes (and saves) — unless a child dialog owns the key, which dismisses itself instead.
  useEffect(() => {
    if (showShare || confirmLeave) return;
    function onKey(e: KeyboardEvent) {
      if (e.key === 'Escape') save();
    }
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [type, title, body, items, color, background, listIds, showShare, confirmLeave]);

  const swatch = noteColor(color);

  return (
    <div
      className={cn(
        'fade-in fixed inset-0 z-50 grid place-items-start overflow-y-auto bg-scrim p-4 backdrop-blur-sm',
        !expanded && 'pt-[8dvh]',
      )}
      onMouseDown={save}
    >
      <div
        ref={panelRef}
        role="dialog"
        aria-modal="true"
        aria-label={title.trim() || 'Note'}
        onMouseDown={(e) => e.stopPropagation()}
        // Dropping an image anywhere on the panel attaches it; pasting a screenshot does the same,
        // which is the gesture people actually reach for on desktop.
        onDragOver={canEdit ? (e) => e.preventDefault() : undefined}
        onDrop={
          canEdit
            ? (e) => {
                const files = Array.from(e.dataTransfer.files).filter(isAcceptedImage);
                if (!files.length) return;
                e.preventDefault();
                void addFiles(files);
              }
            : undefined
        }
        onPaste={
          canEdit
            ? (e) => {
                const files = Array.from(e.clipboardData.files).filter(isAcceptedImage);
                if (!files.length) return; // let normal text paste through
                e.preventDefault();
                void addFiles(files);
              }
            : undefined
        }
        // Never taller than the window, so the bar at the bottom stays in reach however long the
        // note: the body below scrolls instead. Expanded, it fills the window, wider too.
        className={cn(
          'pop-in mx-auto flex w-full flex-col rounded-2xl border elev-overlay',
          expanded ? 'h-[calc(100dvh-2rem)] max-w-5xl' : 'max-h-[calc(92dvh-1rem)] max-w-2xl',
        )}
        style={{ backgroundColor: swatch.bg, borderColor: swatch.border }}
      >
        {/* The background image is a layer in the scrolled content, which is at least as tall as
            the body: it fills the body however short the note, and scrolls with the text. */}
        <div className="flex min-h-0 flex-auto flex-col overflow-y-auto rounded-t-2xl">
          <div className="relative isolate flex flex-auto flex-col p-5">
          <NoteTile name={background} color={color} />
          {!note.isOwner && (
            <div className="mb-3 flex items-center gap-1.5 text-xs text-text-faint">
              <EyeIcon className="text-sm" />
              Shared with you{note.canEdit ? ' — you can edit' : ' — view only'}
            </div>
          )}
          <MediaStrip
            noteId={note.id}
            media={note.media}
            pending={pending}
            canEdit={canEdit}
            onRemove={(mediaId) => deleteMedia.mutate({ noteId: note.id, mediaId })}
            onOpen={setLightbox}
          />

          {errors.map((message, i) => (
            <div
              key={`${message}-${i}`}
              className="mb-2 flex items-start justify-between gap-2 rounded-lg bg-danger-bg px-3 py-2 text-sm text-danger"
            >
              <span>{message}</span>
              <button
                type="button"
                onClick={() => dismissError(i)}
                aria-label="Dismiss"
                className="focus-ring shrink-0 rounded p-0.5 hover:bg-overlay-hover"
              >
                <XIcon className="text-xs" />
              </button>
            </div>
          ))}

          <input
            autoFocus
            value={title}
            onChange={(e) => setTitle(e.target.value)}
            placeholder="Title"
            readOnly={!canEdit}
            className="w-full bg-transparent text-lg font-medium outline-none placeholder:text-text-faint"
          />
          {type === 'Checklist' ? (
            <div className="mt-3">
              {canEdit ? (
                <ChecklistEditor items={items} onChange={setItems} />
              ) : (
                <ReadOnlyChecklist items={items} />
              )}
            </div>
          ) : canEdit ? (
            <>
              <div className="mb-2 mt-3 flex items-center justify-between gap-2">
                {preview ? (
                  <span className="text-xs text-text-faint">Preview</span>
                ) : (
                  <MarkdownToolbar textareaRef={bodyRef} onChange={setBody} />
                )}
                <button
                  type="button"
                  title={preview ? 'Edit' : 'Preview'}
                  aria-label={preview ? 'Edit' : 'Preview'}
                  onClick={() => setPreview((p) => !p)}
                  className="focus-ring grid size-7 place-items-center rounded-md text-sm text-text-muted transition hover:bg-overlay-hover hover:text-text"
                >
                  {preview ? <PencilIcon /> : <EyeIcon />}
                </button>
              </div>
              {preview ? (
                body.trim() ? (
                  <Markdown text={body} />
                ) : (
                  <p className="text-sm italic text-text-faint">Nothing to preview.</p>
                )
              ) : (
                // The one part of the panel that gives way when it runs out of height: it grows
                // with its text (`field-sizing: content`) until the panel is full, then scrolls in
                // place, keeping the formatting bar and the lists in view. Expanded, it fills the
                // panel. Anything else too tall scrolls the whole body.
                <textarea
                  ref={bodyRef}
                  value={body}
                  onChange={(e) => setBody(e.target.value)}
                  onKeyDown={(e) => onHighlightKey(e, setBody) || onListEnter(setBody)(e)}
                  placeholder="Take a note…"
                  className="field-sizing-content min-h-48 w-full flex-auto resize-none bg-transparent text-sm leading-relaxed outline-none placeholder:text-text-faint"
                />
              )}
            </>
          ) : (
            // Viewers get the rendered note, not raw Markdown in a disabled textarea.
            body.trim() && (
              <div className="mt-3">
                <Markdown text={body} />
              </div>
            )
          )}

          {/* Only the lists it is in, each with a way out; "List" opens the picker for the rest. */}
          <div className="mt-4 flex flex-wrap items-center gap-2">
            {noteLists.map((l) => (
              <span
                key={l.id}
                className="flex min-w-0 max-w-full items-center gap-1 rounded-full border border-accent-ink/60 bg-accent/15 py-0.5 pl-2.5 pr-1 text-xs text-accent-ink"
              >
                <ListGlyph icon={l.icon} className="shrink-0" />
                <span className="truncate">{l.name}</span>
                <button
                  type="button"
                  aria-label={`Remove from ${l.name}`}
                  title={`Remove from ${l.name}`}
                  onClick={() => setListIds((cur) => cur.filter((id) => id !== l.id))}
                  className="focus-ring grid size-5 shrink-0 place-items-center rounded-full transition hover:bg-overlay-hover"
                >
                  <XIcon className="text-[0.7rem]" />
                </button>
              </span>
            ))}
            <button
              type="button"
              aria-expanded={showLists}
              onClick={() => setShowLists((s) => !s)}
              className="focus-ring flex items-center gap-1 rounded-full border border-dashed border-border-strong px-2.5 py-1 text-xs text-text-muted transition hover:text-text"
            >
              <PlusIcon className="text-sm" />
              {noteLists.length > 0 ? 'List' : 'Add to list'}
            </button>
          </div>
          {showLists && (
            <ListPicker value={listIds} onChange={setListIds} onClose={() => setShowLists(false)} />
          )}

          {showColors && canEdit && (
            <div className="mt-4 rounded-lg border border-border-subtle bg-canvas/40 p-2">
              <ColorPicker value={color} onPick={setColor} />
              <BackgroundPicker value={background} color={color} onPick={setBackground} />
            </div>
          )}

          {/* Applies instantly (like pin) — independent of the editor's save-on-close diff. */}
          {showReminder && <ReminderMenu note={note} onClose={() => setShowReminder(false)} />}
          </div>
        </div>

        <div className="flex items-center justify-between border-t border-overlay-line px-4 py-2.5">
          <div className="flex items-center gap-1">
            {canEdit && (
              <>
                <EditorTool label="Background" onClick={() => setShowColors((s) => !s)}>
                  <PaletteIcon className="text-lg" />
                </EditorTool>
                <EditorTool
                  label={
                    type === 'Checklist'
                      ? 'Switch to text'
                      : switched
                        ? 'Switch to checklist'
                        : 'Too long for a checklist'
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
                </EditorTool>
                <EditorTool
                  label={atImageLimit ? `Limit is ${MAX_IMAGES_PER_NOTE} images` : 'Add image'}
                  onClick={() => fileInput.current?.click()}
                  disabled={atImageLimit}
                >
                  <ImageIcon className="text-lg" />
                </EditorTool>
                <input
                  ref={fileInput}
                  type="file"
                  accept={ACCEPTED_IMAGE_TYPES}
                  multiple
                  hidden
                  onChange={(e) => {
                    void addFiles(Array.from(e.target.files ?? []));
                    e.target.value = ''; // so picking the same file twice still fires
                  }}
                />
              </>
            )}
            {/* Reminders are per-user, so viewers get this too — no canEdit gate. */}
            <EditorTool label="Remind me" onClick={() => setShowReminder((s) => !s)}>
              <ClockIcon className={cn('text-lg', note.remindAtUtc != null && 'text-accent-ink')} />
            </EditorTool>
            {note.isOwner && (
              <EditorTool label="Share" onClick={() => setShowShare(true)}>
                <ShareIcon className={cn('text-lg', note.isShared && 'text-accent-ink')} />
              </EditorTool>
            )}
            <EditorTool label={note.isTrashed ? 'Restore' : 'Move to trash'} onClick={trashOrRestore}>
              {note.isTrashed ? <RestoreIcon className="text-lg" /> : <TrashIcon className="text-lg" />}
            </EditorTool>
            <ReminderChip note={note} onClick={() => setShowReminder(true)} />
            {!note.isOwner && (
              <button
                type="button"
                onClick={() => setConfirmLeave(true)}
                disabled={revoke.isPending}
                className="focus-ring ml-1 rounded-md px-2 py-1 text-xs text-text-muted transition hover:bg-overlay-hover hover:text-text disabled:opacity-50"
              >
                {revoke.isPending ? 'Leaving…' : 'Leave note'}
              </button>
            )}
          </div>
          <div className="flex items-center gap-1">
            <EditorTool
              label={expanded ? 'Shrink' : 'Expand'}
              onClick={() => {
                setExpanded(!expanded);
                storeExpanded(!expanded);
              }}
            >
              {expanded ? <MinimizeIcon className="text-lg" /> : <MaximizeIcon className="text-lg" />}
            </EditorTool>
            <button
              type="button"
              onClick={save}
              className="focus-ring rounded-md px-4 py-1.5 text-sm font-medium text-text-muted transition hover:bg-overlay-hover hover:text-text"
            >
              Close
            </button>
          </div>
        </div>
      </div>

      {showShare && note.isOwner && (
        <ShareDialog note={note} onClose={() => setShowShare(false)} />
      )}

      {confirmLeave && (
        <ConfirmDialog
          title="Leave this note?"
          body={<p>It disappears from your grid until someone invites you again.</p>}
          confirmLabel="Leave note"
          tone="danger"
          busy={revoke.isPending}
          onCancel={() => setConfirmLeave(false)}
          onConfirm={() => {
            setConfirmLeave(false);
            leaveNote();
          }}
        />
      )}

      {lightbox !== null && note.media.length > 0 && (
        <MediaLightbox
          noteId={note.id}
          media={note.media}
          index={Math.min(lightbox, note.media.length - 1)}
          onClose={() => setLightbox(null)}
          onIndexChange={setLightbox}
        />
      )}
    </div>
  );
}

/**
 * Static, non-interactive rendering of a checklist for viewers (no edit affordances).
 *
 * Same active/completed split as the editor (see [checklistSections]): unchecked rows first, then
 * the completed section, both in home order. A partially completed group repeats its unchecked
 * parent in the completed section as a greyed context heading above the checked children; that
 * heading is presentation only — no checkbox control, not focusable, never counted as an item.
 * The completed section folds away under [TickedHeader], as in the editor.
 */
function ReadOnlyChecklist({ items }: { items: ChecklistItemDto[] }) {
  const { active, completed } = checklistSections(items);
  const tickedCount = completed.filter((row) => row.kind !== 'heading').length;
  const [tickedOpen, setTickedOpen] = useState(false);

  return (
    <ul className="space-y-1">
      {active.map(({ item, index }) => (
        <ReadOnlyChecklistRow key={item.id ?? `active-${index}`} item={item} />
      ))}
      {tickedCount > 0 && (
        <li>
          <TickedHeader count={tickedCount} open={tickedOpen} onToggle={() => setTickedOpen((o) => !o)} />
        </li>
      )}
      {tickedOpen && completed.map((row) =>
        row.kind === 'heading' ? (
          <li
            key={`heading-${row.parentIndex}`}
            className="flex items-center gap-2 py-0.5 text-sm text-text-faint"
          >
            <span
              aria-hidden="true"
              className="grid size-4 shrink-0 place-items-center rounded border border-border-control opacity-60"
            />
            <span className="truncate">{row.text}</span>
          </li>
        ) : (
          <ReadOnlyChecklistRow key={row.item.id ?? `completed-${row.index}`} item={row.item} />
        ),
      )}
    </ul>
  );
}

/** One real checklist row in the read-only view: a disabled glyph and its text, no click handler. */
function ReadOnlyChecklistRow({ item }: { item: ChecklistItemDto }) {
  return (
    <li className={cn('flex items-start gap-2 text-sm', indentOf(item) === 1 && 'ml-6')}>
      <span
        className={cn(
          'mt-0.5 grid size-4 shrink-0 place-items-center rounded border',
          item.isChecked ? 'border-accent bg-accent text-black' : 'border-border-control',
        )}
      >
        {item.isChecked && <CheckIcon className="text-[10px]" />}
      </span>
      <span className={cn('text-text', item.isChecked && 'text-text-faint line-through')}>
        {item.text}
      </span>
    </li>
  );
}

/** A small icon button in the editor toolbar. */
function EditorTool({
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
