import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

// Dev: proxy the API to a local backend (VITE_API_TARGET, see .env.example).
// Production: same origin through nginx, so the browser never talks to another host.
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_');
  const target = env.VITE_API_TARGET ?? 'http://localhost:8080';
  const port = Number(env.VITE_DEV_PORT ?? 5173);
  return {
    plugins: [react()],
    server: {
      port,
      strictPort: true,
      proxy: {
        '/api': { target, changeOrigin: false },
        '/health': { target, changeOrigin: false },
      },
    },
    build: { sourcemap: false, assetsInlineLimit: 0 },
  };
});
