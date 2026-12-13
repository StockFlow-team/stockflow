
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],

  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,

    cors: false,
    proxy: {
      '^/api/identity/(login|register|me)$': {
        target: 'http://127.0.0.1:8083',
        changeOrigin: true,
        rewrite: path => path.replace('/api/identity/', '/api/v1/auth/'),
      },
      '^/api/expiration/(batches|summary|settings)([/?]|$)': {
        target: 'http://127.0.0.1:8084',
        changeOrigin: true,
        rewrite: path => path.replace('/api/expiration/', '/api/v1/expiration/')
          .replace('/api/v1/expiration/batches', '/api/v1/batches'),
      },
      '/api/catalog': {
        target: 'http://127.0.0.1:18081',
        changeOrigin: true,
        rewrite: (path) =>
          path.replace(/^\/api\/catalog/, '/api/v1'),
      },

      '/api/inventory': {
        target: 'http://127.0.0.1:18082',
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
