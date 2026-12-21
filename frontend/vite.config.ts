import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig(({ command, mode }) => ({
  plugins: [
    react(),
    command === 'serve' &&
      mode === 'gpu' && {
        name: 'local-gpu-entry',
        transformIndexHtml: {
          order: 'pre',
          handler: html => html.replace('/src/main.tsx', '/dev/main.tsx'),
        },
      },
  ],
  server: { proxy: { '/api': 'http://127.0.0.1:8080' } },
}))
