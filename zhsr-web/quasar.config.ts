// Конфигурация Quasar CLI: https://v2.quasar.dev/quasar-cli-vite/quasar-config-file

import { execSync } from 'node:child_process'

import { defineConfig } from '#q-app'

/**
 * Сведения о сборке фронта — те же, что сервер пишет в лог при старте (zhsr-app: BuildInfoConfig): ветка, время
 * сборки, время и id коммита. Попадают в код как import.meta.env.ZHSR_BUILD_* (build.defineEnv ниже), показываются на
 * странице входа и в левом меню администратора (src/shared/components/BuildInfo.vue). Время — ISO с часовым поясом.
 */
function makeBuildEnv() {
  const git = (args: string) => execSync('git ' + args, { encoding: 'utf8' }).trim()
  return {
    ZHSR_BUILD_BRANCH: git('rev-parse --abbrev-ref HEAD'),
    ZHSR_BUILD_DATE: new Date().toISOString(),
    ZHSR_BUILD_COMMIT_DATE: git('log -1 --format=%cI'),
    ZHSR_BUILD_COMMIT_ID: git('rev-parse --short HEAD'),
  }
}

export default defineConfig((ctx) => {
  return {
    // загрузочные файлы из src/boot, выполняются до создания приложения
    boot: ['i18n', 'errors', 'ws'],

    css: ['app.scss'],

    // шрифты макета подключаются в index.html; material-icons нужны встроенным иконкам компонентов Quasar
    extras: ['material-icons'],

    build: {
      target: {},

      typescript: {
        strict: true,
        vueShim: true,
      },

      vueRouterMode: 'history',

      // сведения о сборке (makeBuildEnv), в коде — import.meta.env.ZHSR_BUILD_*
      defineEnv: makeBuildEnv(),

      vitePlugins: [
        [
          '@intlify/unplugin-vue-i18n/vite',
          {
            ssr: ctx.mode.ssr || ctx.mode.ssg,
            include: [ctx.appPaths.resolve.app('src/i18n')],
          },
        ],
        [
          'vite-plugin-checker',
          {
            vueTsc: true,
            eslint: {
              lintCommand: 'eslint -c ./eslint.config.js "./src*/**/*.{ts,js,mjs,cjs,vue}"',
              useFlatConfig: true,
            },
          },
          { server: false },
        ],
      ],
    },

    devServer: {
      port: 9999,
      open: false,
      // запросы /api уходят на сервер zhsr-app; у контроллеров сервера префикса /api нет, поэтому он отрезается
      proxy: {
        '/api': {
          target: 'http://localhost:8080',
          changeOrigin: true,
          // через этот же прокси идёт WebSocket /api/ws (src/shared/ws.ts)
          ws: true,
          rewrite: (path: string) => path.replace(/^\/api/, ''),
        },
      },
    },

    framework: {
      config: {},
      lang: 'ru',
      plugins: ['Notify', 'Dialog', 'Loading'],
    },

    animations: [],

    // мобильная часть (/m/) — PWA; scope и start_url заданы в src-pwa/manifest.json, scope service worker — в src-pwa/register-sw.ts
    pwa: {
      workboxMode: 'GenerateSW',
      extendPWAGenerateSWOptions() {
        if (!ctx.prod) return
        return {
          // в кэш service worker не попадают чанки десктопа и администрирования
          globIgnores: ['**/assets/desktop-*', '**/assets/admin-*'],
          // без сети открываются только страницы мобильной части
          navigateFallbackAllowlist: [/^\/m(\/|$)/],
        }
      },
    },
  }
})
