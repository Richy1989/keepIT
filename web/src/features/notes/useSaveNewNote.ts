import { useState } from 'react';
import { useAuth } from '../../auth/AuthContext';
import { asSaveError } from '../../lib/apiError';
import { rowsToSave } from './checklist';
import { useUploadNoteMedia } from './media/queries';
import { useCreateNote } from './queries';
import { forgetNewNote, holdPage, keepNewNote, type NewNoteDraft } from './unsavedNotes';

/**
 * Saves a new note and then its images. A note that can't be saved is kept, with everything in it
 * (see `unsavedNotes.ts`), and can be sent again: its id makes sure it is made only once.
 */
export function useSaveNewNote() {
  const create = useCreateNote();
  const uploadMedia = useUploadNoteMedia();
  const { user } = useAuth();
  const [attachError, setAttachError] = useState<string | null>(null);

  async function save(draft: NewNoteDraft): Promise<void> {
    const release = holdPage();
    forgetNewNote(draft.id);
    try {
      // Both sides are sent whatever `type` is: the Text ↔ Checklist switch converts one into the
      // other and empties the side it leaves (`switchNoteType`), so the side not shown is empty.
      const note = await create.mutateAsync({
        id: draft.id,
        type: draft.type,
        title: draft.title.trim() || null,
        body: draft.body.trim() || null,
        color: draft.color === 'default' ? null : draft.color,
        background: draft.background,
        checklistItems: rowsToSave(draft.items),
        listIds: draft.listIds,
      });
      for (const file of draft.files) {
        try {
          await uploadMedia.mutateAsync({ noteId: note.id, file });
        } catch (e) {
          setAttachError(`The note was saved, but not every image. ${e instanceof Error ? e.message : ''}`);
        }
      }
    } catch (e) {
      keepNewNote(user?.id ?? '', draft, asSaveError(e));
    } finally {
      release();
    }
  }

  return { save, attachError, setAttachError };
}
