import { Accounts } from '$proto/accounts_pb.ts';
import { Admin } from '$proto/admin_pb.ts';
import { Files } from '$proto/files_pb.ts';
import { Notes } from '$proto/notes_pb.ts';
import { Workspaces } from '$proto/workspaces_pb.ts';
import { writes } from './client.ts';

/** For changing something from a component. Add the service of a new feature here. */
export const api = {
	accounts: writes(Accounts),
	admin: writes(Admin),
	files: writes(Files),
	notes: writes(Notes),
	workspaces: writes(Workspaces),
};
