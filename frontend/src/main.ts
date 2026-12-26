import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from './App.vue';
import { router } from './router';
import { useAuthStore } from './stores/auth';
import { useCatalogStore } from './stores/catalog';
import { installDisclosureMotion, installInkBloom } from './lib/motion';
/* 自托管字体：Noto Serif SC（衬线标题）+ IBM Plex Mono（等宽），
   fontsource 按 unicode-range 分子集按需加载，不走任何 CDN。 */
import '@fontsource/noto-serif-sc/400.css';
import '@fontsource/noto-serif-sc/600.css';
import '@fontsource/noto-serif-sc/700.css';
import '@fontsource/ibm-plex-mono/400.css';
import '@fontsource/ibm-plex-mono/500.css';
import '@fontsource/ibm-plex-mono/600.css';
import './styles/tokens.css';
import './styles/bureau.css';
import './styles/layout.css';
import './styles/components.css';
import './styles/mobile.css';

installDisclosureMotion();
installInkBloom();

const app = createApp(App);
const pinia = createPinia();
app.use(pinia);

// 绑定 client 的会话钩子并预热能力目录
const auth = useAuthStore();
void useCatalogStore().load();

// 先恢复浏览器会话（HttpOnly cookie），再启动路由：守卫依赖登录态判断
void auth.restore().then(() => {
  app.use(router);
  void router.isReady().then(() => app.mount('#app'));
});
