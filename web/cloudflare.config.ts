import { bindings, defineConfig } from 'cf/config';

// Where the website runs. `vite build --mode staging` makes the one for staging.
export default defineConfig(({ mode }) => {
	const server = process.env.SERVER_URL ?? 'http://localhost:8090';
	return {
		worker: {
			name: mode === 'staging' ? 'foundation-web-staging' : 'foundation-web',
			compatibilityDate: '2026-12-01',
			compatibilityFlags: ['nodejs_compat'],
			// Runs near the server, since most pages ask it something.
			placement: { mode: 'smart' },
			observability: { enabled: true },
			env: { SERVER_URL: bindings.text(server) },
		},
	};
});
