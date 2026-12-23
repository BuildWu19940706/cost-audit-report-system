import pluginVue from 'eslint-plugin-vue'
import tseslint from 'typescript-eslint'

/**
 * 前端静态门禁 Flat Config。
 *
 * 铁律（对新 shared/**、domains/**、新 stores/** 立即生效，error）：
 * - vue/no-mutating-props：禁止原地修改 props（锁死 ReportGrid 单向数据流）
 * - @typescript-eslint/no-explicit-any：新代码零 any
 * - no-restricted-imports：架构边界（shared 不得反向导入 domains/stores；
 *   视图/组件/store 不得直导 axios 或底层 shared/http/http.ts；禁止跨业务域导入私有目录）
 *
 * 尚未重构的旧代码（src/views、src/components、src/utils、src/stores/session.ts、
 * 以及 src/api、src/router、src/App.vue、src/main.ts 等入口）对 no-explicit-any 通过
 * overrides 暂设 warn；vue/no-mutating-props 仅对 DynamicReportTable.vue / HeaderColumnNode.vue
 * 两处存量突变暂设 warn，其余全仓保持 error，在 Wave 4 逐域迁移后清零。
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

  // vue/no-mutating-props 存量豁免：仅两处既有 props 原地突变组件（Wave 4 重构清零）
  {
    files: [
      'src/components/DynamicReportTable.vue',
      'src/components/HeaderColumnNode.vue'
    ],
    rules: {
      'vue/no-mutating-props': 'warn'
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
            {
              group: ['**/domains/**', '../domains/**', '../../domains/**', '../../../domains/**'],
              message: 'shared 层严禁反向导入 domains'
            },
            {
              group: ['**/stores/**', '../stores/**', '../../stores/**', '../../../stores/**'],
              message: 'shared 层严禁反向导入 stores'
            }
          ]
        }
      ]
    }
  },

  // no-restricted-imports：旧视图/组件与 stores 直导 axios 或底层 shared/http 禁令
  {
    files: ['src/views/**', 'src/components/**', 'src/stores/**'],
    rules: {
      'no-restricted-imports': [
        'error',
        {
          paths: [{ name: 'axios', message: '禁止直导 axios，请经 api 客户端封装' }],
          patterns: [
            {
              group: [
                '**/shared/http',
                '**/shared/http/http',
                '**/shared/http/http.ts',
                '../shared/http',
                '../shared/http/http',
                '../shared/http/http.ts',
                '../../shared/http',
                '../../shared/http/http',
                '../../shared/http/http.ts'
              ],
              message: '禁止直导底层 shared/http，请经所属域 api.ts 封装调用'
            }
          ]
        }
      ]
    }
  },

  // no-restricted-imports：按业务域精准隔离（同域内部放行、跨域私有目录拦截；域内 views/components 同时合并禁止 axios 与 shared/http）
  ...['template', 'task', 'fetch', 'fill', 'approval', 'query', 'job'].flatMap((selfDomain) => {
    const otherDomains = ['template', 'task', 'fetch', 'fill', 'approval', 'query', 'job'].filter(
      (d) => d !== selfDomain
    )
    const crossDomainPatterns = otherDomains.map((d) => ({
      group: [
        `**/domains/${d}/components/**`,
        `**/domains/${d}/composables/**`,
        `**/domains/${d}/views/**`,
        `../${d}/components/**`,
        `../${d}/composables/**`,
        `../${d}/views/**`,
        `../../${d}/components/**`,
        `../../${d}/composables/**`,
        `../../${d}/views/**`
      ],
      message: `禁止跨业务域导入 ${d} 的私有 components/composables/views`
    }))
    const httpPatterns = [
      {
        group: [
          '**/shared/http',
          '**/shared/http/http',
          '**/shared/http/http.ts',
          '../shared/http',
          '../shared/http/http',
          '../shared/http/http.ts',
          '../../shared/http',
          '../../shared/http/http',
          '../../shared/http/http.ts',
          '../../../shared/http',
          '../../../shared/http/http',
          '../../../shared/http/http.ts'
        ],
        message: '域内 views/components 禁止直导底层 shared/http，请经本域 api.ts 封装调用'
      }
    ]
    return [
      {
        files: [`src/domains/${selfDomain}/**`],
        ignores: [
          `src/domains/${selfDomain}/views/**`,
          `src/domains/${selfDomain}/components/**`
        ],
        rules: {
          'no-restricted-imports': ['error', { patterns: crossDomainPatterns }]
        }
      },
      {
        files: [
          `src/domains/${selfDomain}/views/**`,
          `src/domains/${selfDomain}/components/**`
        ],
        rules: {
          'no-restricted-imports': [
            'error',
            {
              paths: [{ name: 'axios', message: '域内 views/components 禁止直导 axios，请经本域 api.ts 调用' }],
              patterns: [...httpPatterns, ...crossDomainPatterns]
            }
          ]
        }
      }
    ]
  }),

  // 旧代码 overrides（no-explicit-any warn，Wave 4 清零）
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
      '@typescript-eslint/no-explicit-any': 'warn'
    }
  }
]
