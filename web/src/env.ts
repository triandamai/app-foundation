import { defineEnvVars } from '@sveltejs/kit/env';

export const variables = defineEnvVars({
	SERVER_URL: {
		description: 'Where the Rust server is. Only the website itself talks to it, never the browser.',
		schema: (value) => new URL(value ?? 'http://localhost:8090').origin,
	},
});
