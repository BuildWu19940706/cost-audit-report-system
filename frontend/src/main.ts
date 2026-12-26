import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { useAuthStore } from './stores/auth.store'
import { registerAuthHeaderProvider, registerViewContextProvider } from './shared/http/http'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import './styles/tokens.css'
import './styles/element-theme.css'
import './styles/report-utilities.css'
import { Document, Promotion, OfficeBuilding, Files, Connection, Guide, EditPen, Finished, List, ArrowDown } from '@element-plus/icons-vue'
import App from './App.vue'
import router from './router'

const app = createApp(App)
for (const [key, component] of Object.entries({ Document, Promotion, OfficeBuilding, Files, Connection, Guide, EditPen, Finished, List, ArrowDown })) {
  app.component(key, component)
}
app.use(createPinia())
const auth = useAuthStore()
registerAuthHeaderProvider(() => auth.currentUsername)
registerViewContextProvider(() => {
  const q = router.currentRoute.value?.query
  if (q?.drilldown === '1') {
    const parent = typeof q.parentCompId === 'string' ? q.parentCompId : null
    return { drilldown: true, parentCompId: parent }
  }
  return null
})
app.use(router)
app.use(ElementPlus, { locale: zhCn })
app.mount('#app')
