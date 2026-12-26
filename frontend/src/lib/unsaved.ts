/**
 * 作者表单「未保存离开」提醒。
 *
 * - dirty 为 true 且没有正在进行的保存请求时，路由离开会弹出 BDialog 确认，
 *   关闭/刷新页面走浏览器原生 beforeunload 提醒；
 * - 保存成功后调用 `markClean()` 再跳转，正常完成流程不被拦截；
 * - 请求进行中且尚未保存时阻止页面内导航；保存成功 markClean 后可正常跳转。
 *
 * 使用方解构后在模板渲染确认弹窗：
 * const { confirmOpen: leaveConfirmOpen, decide: decideLeave, markClean } = useUnsavedGuard(dirty, busy);
 * <BDialog v-if="leaveConfirmOpen" danger title="离开未保存的编辑" @close="decideLeave(false)">
 *   当前编辑尚未保存，离开将丢失这些内容。
 *   <template #foot>
 *     <button class="btn" @click="decideLeave(false)">继续编辑</button>
 *     <button class="btn seal" @click="decideLeave(true)">放弃并离开</button>
 *   </template>
 * </BDialog>
 */
import { onBeforeUnmount, ref, type Ref } from 'vue';
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router';

export interface UnsavedGuard {
  confirmOpen: Ref<boolean>;
  decide: (leave: boolean) => void;
  markClean: () => void;
}

export function useUnsavedGuard(dirty: Ref<boolean>, busy?: Ref<boolean>): UnsavedGuard {
  const confirmOpen = ref(false);
  let resolver: ((leave: boolean) => void) | null = null;

  function onBeforeUnload(ev: BeforeUnloadEvent): void {
    if (!dirty.value) return;
    ev.preventDefault();
    ev.returnValue = true;
  }

  window.addEventListener('beforeunload', onBeforeUnload);
  onBeforeUnmount(() => {
    window.removeEventListener('beforeunload', onBeforeUnload);
    // 组件销毁时释放未决的路由守卫，避免悬挂 Promise
    resolver?.(false);
    resolver = null;
  });

  function confirmNavigation(): boolean | Promise<boolean> {
    if (!dirty.value) return true;
    if (busy?.value) return false;
    // A second navigation supersedes the first without leaving an unresolved guard.
    resolver?.(false);
    confirmOpen.value = true;
    return new Promise<boolean>((resolve) => {
      resolver = resolve;
    });
  }
  onBeforeRouteLeave(confirmNavigation);
  onBeforeRouteUpdate(confirmNavigation);

  return {
    confirmOpen,
    decide: (leave: boolean) => {
      confirmOpen.value = false;
      resolver?.(leave);
      resolver = null;
    },
    /** 保存成功后调用，随后的跳转不再触发提醒。 */
    markClean: () => {
      dirty.value = false;
    },
  };
}
