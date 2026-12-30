import { resolve } from 'node:path'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// Builds one script + one stylesheet that the OpenNMS UI loads from the bundle:
//   ui-ext/syslog-insights-ex.es.js  (must contain ".es": the UI's loader parses the name with /^(.*?)\.es/)
//   ui-ext/style.css              (fetched by the UI from <resourceRootPath>/style.css)
// Vue is NOT bundled: the OpenNMS UI exposes its own copy as window.Vue and plugins must share it,
// otherwise the page would run on a second Vue instance and fail to render inside the host app.
export default defineConfig({
  plugins: [vue()],
  define: {
    'process.env.NODE_ENV': JSON.stringify('production')
  },
  build: {
    outDir: process.env.OUT_DIR || resolve(__dirname, 'dist'),
    emptyOutDir: true,
    cssCodeSplit: false,
    // The host UI targets current browsers; match it.
    target: 'es2020',
    lib: {
      entry: resolve(__dirname, 'src/main.js'),
      name: 'SyslogInsightsExBundle',
      formats: ['iife'],
      fileName: () => 'syslog-insights-ex.es.js',
      cssFileName: 'style'
    },
    rollupOptions: {
      external: ['vue'],
      output: {
        globals: { vue: 'Vue' }
      }
    }
  }
})
