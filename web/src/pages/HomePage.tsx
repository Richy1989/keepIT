import { useRef, useState } from 'react';
import { Topbar } from '../components/Topbar';
import { Sidebar, type Selection } from '../components/Sidebar';
import { UndoProvider } from '../components/UndoProvider';
import { NoteComposer } from '../features/notes/NoteComposer';
import { NotesGrid } from '../features/notes/NotesGrid';
import { NoteEditorModal } from '../features/notes/NoteEditorModal';
import { useNotes, type NotesFilter } from '../features/notes/queries';
import { UnsavedBanner } from '../features/notes/UnsavedBanner';
import { useSaveNewNote } from '../features/notes/useSaveNewNote';
import { forgetNewNote, type NewNoteDraft, type UnsavedNote } from '../features/notes/unsavedNotes';
import { newUuid } from '../lib/uuid';

/** The signed-in app: top bar, sidebar navigation, composer, masonry grid, and the editor modal. */
export function HomePage() {
  const [selection, setSelection] = useState<Selection>({ view: 'active', listId: null });
  const [search, setSearch] = useState('');
  const [editingId, setEditingId] = useState<string | null>(null);
  const [sidebarOpen, setSidebarOpen] = useState(false);

  const filter: NotesFilter = {
    view: selection.view,
    listIds: selection.listId ? [selection.listId] : [],
  };

  // The editor is addressed by id and re-selected from the cache on every render — holding the
  // NoteDto in state instead would freeze it at open time, so per-user changes made from inside the
  // editor (reminders, shares, a collaborator's role) would never show up there. Same query key as
  // the grid, so this shares the fetch rather than adding one.
  const { data: notes } = useNotes(filter);
  const editing = editingId ? (notes?.find((n) => n.id === editingId) ?? null) : null;

  // Picking a destination also closes the mobile drawer (no effect on the static desktop sidebar).
  const handleSelect = (s: Selection) => {
    setSelection(s);
    setSidebarOpen(false);
  };

  // A draft put back into the composer; the key makes it a fresh one, filled from the draft.
  const [reopened, setReopened] = useState<{ key: number; draft: NewNoteDraft } | null>(null);
  const reopenings = useRef(0);
  const newNote = useSaveNewNote();

  function reopen(draft: NewNoteDraft) {
    if (selection.view !== 'active') handleSelect({ view: 'active', listId: null });
    setReopened({ key: ++reopenings.current, draft });
  }

  function openUnsaved(note: UnsavedNote) {
    if (note.kind === 'new') return reopen(note.draft);
    if (note.error.kind !== 'gone') {
      handleSelect({ view: note.place.view, listId: note.place.listId });
      return setEditingId(note.place.noteId);
    }
    // The note is gone, the text isn't.
    const { draft } = note.saver.getState();
    note.saver.discard();
    reopen({ ...draft, id: newUuid(), items: draft.items.map((i) => ({ ...i, id: null })), files: [] });
  }

  return (
    // Undo offers outlive what made them: a trashed card, or the closed editor, is gone by then.
    <UndoProvider>
      <div className="flex h-full flex-col">
        <Topbar search={search} onSearchChange={setSearch} onMenuClick={() => setSidebarOpen(true)} />
        <div className="flex min-h-0 flex-1">
          <Sidebar
            selection={selection}
            onSelect={handleSelect}
            open={sidebarOpen}
            onClose={() => setSidebarOpen(false)}
          />
          <main className="flex-1 overflow-y-auto px-4 py-6 sm:px-8">
            <div className="mx-auto max-w-6xl">
              <UnsavedBanner
                openNoteId={editing?.id ?? null}
                onOpen={openUnsaved}
                onRetry={(n) => (n.kind === 'new' ? void newNote.save(n.draft) : n.saver.flush())}
                onDiscard={(n) => (n.kind === 'new' ? forgetNewNote(n.key) : n.saver.discard())}
              />
              {selection.view === 'active' && (
                <NoteComposer
                  key={reopened?.key ?? 0}
                  defaultListIds={filter.listIds}
                  reopened={reopened?.draft ?? null}
                  onReopen={reopen}
                  onSave={(draft) => void newNote.save(draft)}
                  attachError={newNote.attachError}
                  onAttachError={newNote.setAttachError}
                />
              )}
              <NotesGrid
                filter={filter}
                search={search}
                onOpen={(n) => setEditingId(n.id)}
                // A card's list chip: the list, as picking it in the sidebar shows it.
                onOpenList={(listId) => handleSelect({ view: 'active', listId })}
              />
            </div>
          </main>
        </div>
        {editing && (
          // Keyed so a different note gets a fresh editor — its draft state seeds from `note` once.
          <NoteEditorModal
            key={editing.id}
            note={editing}
            place={{ noteId: editing.id, ...selection }}
            onClose={() => setEditingId(null)}
          />
        )}
      </div>
    </UndoProvider>
  );
}
