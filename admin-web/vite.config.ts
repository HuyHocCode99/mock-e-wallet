import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react(), tailwindcss()],
  // Must match ALLOWED_ORIGINS on the backend (http://localhost:5173).
  server: { port: 5173, strictPort: true },
})
