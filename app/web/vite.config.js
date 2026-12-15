import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig(({ command }) => ({
  base: command === 'serve' ? '/' : './',
  plugins: [vue()],
  publicDir: command === 'serve' ? false : 'public',
  server: {
    host: '127.0.0.1',
    port: 5173,
    strictPort: true,
  },
  define: {
    ...(command === 'build' && { 'process.env.NODE_ENV': JSON.stringify('production') }),
    __VUE_OPTIONS_API__: false,
    __VUE_PROD_DEVTOOLS__: false,
    __VUE_PROD_HYDRATION_MISMATCH_DETAILS__: false,
  },
  build: {
    target: 'chrome58',
    cssTarget: 'chrome58',
    outDir: '../target/android/assets/web',
    emptyOutDir: true,
    lib: {
      entry: 'src/main.js',
      name: 'AnzuoLedger',
      formats: ['iife'],
      fileName: () => 'ledger.js',
      cssFileName: 'ledger',
    },
    minify: 'esbuild',
  },
}))
