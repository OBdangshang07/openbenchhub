import { fileURLToPath, URL } from 'node:url';
import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

const proxy = {
  '/api': {
    target: process.env.OBH_API_TARGET || 'http://localhost:18080',
    changeOrigin: false,
  },
};

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    port: 5173,
    strictPort: true,
    proxy,
  },
  preview: { port: 5173, strictPort: true, proxy },
});
