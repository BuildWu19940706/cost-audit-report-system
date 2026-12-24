import pluginVue from 'eslint-plugin-vue'
import tseslint from 'typescript-eslint'

const httpBoundary = {
  regex: '^(axios(/|$)|(.*/)?shared/http(/http(\\.ts)?)?$)',
  message: '请通过业务域 api.ts 或共享基础接口访问 HTTP'
}
const sharedBoundary = {
  regex: '(^|/)(domains|stores)(/|$)',
  message: 'shared 层严禁反向导入 domains 或 stores'
}
const restrict = (...patterns) => ['error', { patterns }]

export default [
  {
    ignores: ['dist/**', 'node_modules/**', '**/*.css']
  },

  // Vue：注册 vue 插件并为 .vue 使用 vue-eslint-parser
  ...pluginVue.configs['flat/base'],

  // TypeScript：为 .ts 文件使用 @typescript-eslint/parser 并注册插件
  {
    files: ['**/*.ts', '**/*.tsx', '**/*.mts', '**/*.cts'],
    languageOptions: {
      parser: tseslint.parser,
      parserOptions: {
        ecmaVersion: 'latest',
        sourceType: 'module'
      }
    },
    plugins: {
      '@typescript-eslint': tseslint.plugin
    }
  },

  // Vue 单文件组件：<script> 块内嵌 TypeScript parser
  {
    files: ['**/*.vue'],
    languageOptions: {
      parserOptions: {
        parser: tseslint.parser,
        extraFileExtensions: ['.vue']
      }
    },
    plugins: {
      '@typescript-eslint': tseslint.plugin
    }
  },

  {
    rules: {
      'vue/no-mutating-props': 'error',
      '@typescript-eslint/no-explicit-any': 'error',
      'no-restricted-imports': restrict(httpBoundary)
    }
  },
  {
    files: ['src/shared/**'],
    rules: { 'no-restricted-imports': restrict(sharedBoundary) }
  },
  {
    files: ['src/shared/**/*.vue'],
    rules: { 'no-restricted-imports': restrict(sharedBoundary, httpBoundary) }
  },
  {
    files: ['src/main.ts'],
    rules: { 'no-restricted-imports': ['error', 'axios'] }
  },

  // 仅同域能引用私有目录，跨域组件从公开入口导入。
  ...['template', 'task', 'fetch', 'fill', 'approval', 'query', 'job'].flatMap(domain => {
    const privateModules = {
      regex: `(^|/)(?!${domain}/)[a-z][a-z0-9-]*/(components|composables|views)(/|$)`,
      message: '禁止跨业务域导入私有 components/composables/views'
    }
    return [
      {
        files: [`src/domains/${domain}/**`],
        rules: { 'no-restricted-imports': restrict(privateModules, httpBoundary) }
      },
      {
        files: [`src/domains/${domain}/api.ts`, `src/domains/${domain}/**/*.test.ts`],
        rules: { 'no-restricted-imports': restrict(privateModules) }
      }
    ]
  })
]
