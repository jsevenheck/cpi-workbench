import { defineConfig } from 'vite';
import { svelte } from '@sveltejs/vite-plugin-svelte';

// The engine serves the built UI in web mode (cpiwb-xml serve --http 7777 --ui dist).
// During `npm run dev`, RPC calls go to the engine started separately on port 7777.
export default defineConfig({
  plugins: [svelte()],
  clearScreen: false,
  base: './',
  resolve: {
    // Monaco (0.57: 3.4.15, 0.58: 3.4.17) bundles its own DOMPurify (esm/vs/base/browser/dompurify), which npm overrides do not reach and
    // which has published advisories; its one importer (domSanitize.js) gets the patched package instead.
    alias: [{ find: /^\.\/dompurify\/dompurify\.js$/, replacement: 'dompurify' }],
  },
  server: {
    port: 5173,
    strictPort: true,
    proxy: { '/rpc': 'http://127.0.0.1:7777' },
    // Cargo rebuilds src-tauri/ under `tauri dev`; on Windows, watching its locked build output
    // (target/debug/*.dll) crashes Vite with EBUSY. Tauri watches the Rust side itself.
    watch: { ignored: ['**/src-tauri/**'] },
    // lib/examples.ts bundles files of examples/demo-project, and Fidelity.svelte docs/fidelity.md, outside this folder.
    fs: { allow: ['.', '../examples/demo-project', '../docs/fidelity.md'] },
  },
  build: {
    target: 'es2022',
    chunkSizeWarningLimit: 5000,
    sourcemap: false,
  },
});
