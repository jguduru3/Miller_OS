/// <reference types="vitest/config" />
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// The API runs separately (Spring Boot on :8080, or the mock on :8090). The dev server proxies /api and /dev to it,
// so the browser talks to one origin and no CORS is needed.
const target = process.env.VITE_API_TARGET ?? 'http://localhost:8080';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': { target, changeOrigin: true }, '/dev': { target, changeOrigin: true }, '/platform': { target, changeOrigin: true } },
  },
  preview: { port: 4173, proxy: { '/api': { target, changeOrigin: true }, '/dev': { target, changeOrigin: true }, '/platform': { target, changeOrigin: true } } },
  test: { environment: 'jsdom', globals: true, setupFiles: ['./src/test/setup.ts'], css: false },
});
