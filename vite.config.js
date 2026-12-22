import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import path from 'path';
import express from 'express';
import { setupApiRoutes } from './serverApi.js';
import { defineConfig } from 'vite';
function apiDevServerPlugin() {
    return {
        name: 'api-dev-server',
        configureServer(server) {
            const app = express();
            app.use(express.json());
            setupApiRoutes(app);
            server.middlewares.use(app);
        },
    };
}
export default defineConfig(() => {
    return {
        plugins: [react(), tailwindcss(), apiDevServerPlugin()],
        resolve: {
            alias: {
                '@': path.resolve(__dirname, '.'),
            },
        },
        server: {
            // HMR is disabled in AI Studio via DISABLE_HMR env var.
            // Do not modify—file watching is disabled to prevent flickering during agent edits.
            hmr: process.env.DISABLE_HMR !== 'true',
            // Disable file watching when DISABLE_HMR is true to save CPU during agent edits.
            watch: process.env.DISABLE_HMR === 'true' ? null : {},
        },
    };
});
