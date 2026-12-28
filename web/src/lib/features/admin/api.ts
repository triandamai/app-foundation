import { Refused } from '#lib/api/client.ts';

export type AdminRole = 'viewer' | 'support' | 'admin' | 'super_admin';

export const ADMIN_ROLES: readonly AdminRole[] = ['viewer', 'support', 'admin', 'super_admin'];

export type WorkspacePermission =
	| 'notes_read'
	| 'notes_write'
	| 'files_read'
	| 'files_write'
	| 'members_view'
	| 'members_invite'
	| 'members_remove'
	| 'roles_manage'
	| 'workspace_rename';

export const WORKSPACE_PERMISSIONS: readonly WorkspacePermission[] = [
	'notes_read',
	'notes_write',
	'files_read',
	'files_write',
	'members_view',
	'members_invite',
	'members_remove',
	'roles_manage',
	'workspace_rename',
];

export interface AdminMe {
	user_id: string;
	role: string;
	permissions: string[];
}

export interface ProviderSummary {
	id: string;
	display_name: string;
	kind: 'credentials' | 'oauth';
	enabled: boolean;
	configured: boolean;
	config: Record<string, unknown>;
	page?: string;
}

export interface MaintenanceState {
	enabled: boolean;
	message: string;
	allow_admins: boolean;
}

export interface StorageConfigView {
	enabled: boolean;
	endpoint: string;
	region: string;
	bucket: string;
	access_key: string;
	has_secret_key: boolean;
	largest_file: number;
	largest_workspace: number;
}

export interface StorageConfigInput {
	enabled: boolean;
	endpoint: string;
	region: string;
	bucket: string;
	access_key: string;
	secret_key?: string;
	largest_file?: number;
	largest_workspace?: number;
}

export interface AdminUser {
	id: string;
	email: string;
	name: string;
	suspended: boolean;
	created_at_ms: number;
	workspace_count: number;
	providers: string[];
}

export interface AdminRoleInfo {
	role: AdminRole;
	permissions: string[];
}

export interface StaffMember {
	user_id: string;
	email: string;
	name: string;
	role: AdminRole;
	permissions: string[];
}

export interface WorkspaceRoleInfo {
	role: string;
	permissions: WorkspacePermission[];
}

export interface AuditLogEntry {
	id: string;
	actor_id: string;
	actor_email: string;
	action: string;
	target: string;
	details: unknown;
	created_at_ms: number;
}

export async function requestAdmin<T>(
	path: string,
	init: { method?: 'GET' | 'POST' | 'PUT' | 'DELETE'; body?: unknown } = {},
	fetcher: typeof fetch = fetch,
): Promise<T> {
	let response: Response;
	try {
		response = await fetcher(`/admin-api/${path}`, {
			method: init.method ?? 'GET',
			headers: init.body !== undefined ? { 'content-type': 'application/json' } : undefined,
			body: init.body !== undefined ? JSON.stringify(init.body) : undefined,
		});
	} catch {
		throw new Refused('offline');
	}
	if (response.status === 204) return undefined as T;
	const data = (await response.json().catch(() => ({}))) as { key?: string };
	if (!response.ok) throw new Refused(typeof data.key === 'string' && data.key ? data.key : 'other');
	return data as T;
}

export const adminApi = {
	me: (fetcher?: typeof fetch) => requestAdmin<AdminMe>('me', {}, fetcher),
	listProviders: (fetcher?: typeof fetch) =>
		requestAdmin<{ providers: ProviderSummary[] }>('auth/providers', {}, fetcher).then((r) => r.providers),
	updateProvider: (id: string, enabled: boolean, config?: Record<string, unknown>, fetcher?: typeof fetch) =>
		requestAdmin<ProviderSummary>(`auth/providers/${encodeURIComponent(id)}`, { method: 'PUT', body: { enabled, config } }, fetcher),
	getMaintenance: (fetcher?: typeof fetch) => requestAdmin<MaintenanceState>('maintenance', {}, fetcher),
	setMaintenance: (body: MaintenanceState, fetcher?: typeof fetch) =>
		requestAdmin<MaintenanceState>('maintenance', { method: 'PUT', body }, fetcher),
	getStorage: (fetcher?: typeof fetch) => requestAdmin<StorageConfigView>('storage', {}, fetcher),
	setStorage: (body: StorageConfigInput, fetcher?: typeof fetch) =>
		requestAdmin<StorageConfigView>('storage', { method: 'PUT', body }, fetcher),
	listUsers: (q = '', fetcher?: typeof fetch) => {
		const query = q.trim() ? `?q=${encodeURIComponent(q.trim())}` : '';
		return requestAdmin<{ users: AdminUser[] }>(`users${query}`, {}, fetcher).then((r) => r.users);
	},
	suspendUser: (id: string, fetcher?: typeof fetch) =>
		requestAdmin<void>(`users/${encodeURIComponent(id)}/suspend`, { method: 'POST' }, fetcher),
	unsuspendUser: (id: string, fetcher?: typeof fetch) =>
		requestAdmin<void>(`users/${encodeURIComponent(id)}/unsuspend`, { method: 'POST' }, fetcher),
	signOutUser: (id: string, fetcher?: typeof fetch) =>
		requestAdmin<void>(`users/${encodeURIComponent(id)}/sign-out`, { method: 'POST' }, fetcher),
	listAdminRoles: (fetcher?: typeof fetch) =>
		requestAdmin<{ roles: AdminRoleInfo[] }>('roles', {}, fetcher).then((r) => r.roles),
	listStaff: (fetcher?: typeof fetch) =>
		requestAdmin<{ staff: StaffMember[] }>('staff', {}, fetcher).then((r) => r.staff),
	assignStaff: (userId: string, role: AdminRole, fetcher?: typeof fetch) =>
		requestAdmin<StaffMember>(`staff/${encodeURIComponent(userId)}`, { method: 'PUT', body: { role } }, fetcher),
	removeStaff: (userId: string, fetcher?: typeof fetch) =>
		requestAdmin<void>(`staff/${encodeURIComponent(userId)}`, { method: 'DELETE' }, fetcher),
	listWorkspaceRoles: (fetcher?: typeof fetch) =>
		requestAdmin<{ roles: WorkspaceRoleInfo[] }>('workspaces/roles', {}, fetcher).then((r) => r.roles),
	updateWorkspaceRole: (role: string, permissions: WorkspacePermission[], fetcher?: typeof fetch) =>
		requestAdmin<WorkspaceRoleInfo>(`workspaces/roles/${encodeURIComponent(role)}`, { method: 'PUT', body: { permissions } }, fetcher),
	listAuditLogs: (limit = 50, fetcher?: typeof fetch) =>
		requestAdmin<{ logs: AuditLogEntry[] }>(`audit-logs?limit=${limit}`, {}, fetcher).then((r) => r.logs),
};
