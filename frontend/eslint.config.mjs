import pluginVue from 'eslint-plugin-vue'
import tseslint from 'typescript-eslint'

/**
 * 前端静态门禁 Flat Config。
 *
 * 铁律（对新 shared/**、domains/**、新 stores/** 立即生效，error）：
 * - vue/no-mutating-props：禁止原地修改 props（锁死 ReportGrid 单向数据流）
 * - @typescript-eslint/no-explicit-any：新代码零 any
 * - no-restricted-imports：架构边界（shared 不得反向导入 domains/stores；
 *   视图/组件/store 不得直导 axios 或底层 shared/http/http.ts）
 *
 * 尚未重构的旧代码（src/views、src/components、src/utils、src/stores/session.ts、
 * 以及 src/api、src/router、src/App.vue、src/main.ts 等入口）通过 overrides 暂设 warn，
 * 在 Wave 4 逐域迁移后清零。
 */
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

  // 全局铁律（error）
  {
    rules: {
      'vue/no-mutating-props': 'error',
      '@typescript-eslint/no-explicit-any': 'error'
    }
  },

  // no-restricted-imports：shared 反向导入禁令
  {
    files: ['src/shared/**'],
    rules: {
      'no-restricted-imports': [
        'error',
        {
          patterns: [
            { group: ['**/domains/**'], message: 'shared 层严禁反向导入 domains' },
            { group: ['**/stores/**'], message: 'shared 层严禁反向导入 stores' }
          ]
        }
      ]
    }
  },

  // no-restricted-imports：视图/组件/store 直导 axios 或底层 http.ts 禁令
  {
    files: [
      'src/views/**',
      'src/components/**',
      'src/stores/**',
      'src/domains/**/views/**',
      'src/domains/**/components/**'
    ],
    rules: {
      'no-restricted-imports': [
        'error',
        {
          paths: [
            { name: 'axios', message: '禁止直导 axios，请经 api 客户端封装' }
          ],
          patterns: [
            { group: ['**/shared/http/http'], message: '禁止直导底层 shared/http/http.ts' }
          ]
        }
      ]
    }
  },

  // 旧代码 overrides（warn，Wave 4 清零）
  {
    files: [
      'src/views/**',
      'src/components/**',
      'src/stores/session.ts',
      'src/utils/**',
      'src/api/**',
      'src/router/**',
      'src/App.vue',
      'src/main.ts'
    ],
    rules: {
      'vue/no-mutating-props': 'warn',
      '@typescript-eslint/no-explicit-any': 'warn'
    }
  }
]
