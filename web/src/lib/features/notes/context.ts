import { createContext } from 'svelte';
import type { Note } from '$proto/notes_pb.ts';

/** Deletes a note and offers to undo it. */
export const [useDeleteNote, setDeleteNote] = createContext<(note: Note) => void>();
