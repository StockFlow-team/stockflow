
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],

  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,

    proxy: {
      '/api/catalog': {
        target: 'http://127.0.0.1:8081',
        changeOrigin: true,
        rewrite: (path) =>
          path.replace(/^\/api\/catalog/, '/api/v1'),
      },

      '/api/inventory': {
        target: 'http://127.0.0.1:8082',
        changeOrigin: true,
        rewrite: (path) =>
          path.replace(
            /^\/api\/inventory/,
            '/api/v1/inventory',
          ),
      },
    },
  },
})
