/**
 * 表单本地暂存（auto-draft）：仅保存在当前设备浏览器的 localStorage，不上传服务器。
 *
 * - 键：obh:draft:{userId}:{scope}；userId 取当前登录用户 id（无 id 用 login），
 *   未登录不持久化；scope 由调用方给出（如 new-benchmark、derive:{slug}、submit:{versionId}）；
 *   切换账号时取消旧账号未执行的防抖写入，并按新账号重新读取暂存；
 * - 条目：{ savedAt: epochMs, data }；7 天过期（读取时清理 + 每会话首次使用时全量清扫 obh:draft:*）；
 * - 防抖约 600ms；内容与上次保存相同则不写；pagehide/unmount 前把最后一次防抖窗口内的编辑落盘；
 *   写入失败（配额等）toast 提醒一次，绝不阻塞编辑；
 * - 恢复提示未决（pending 未处理）时不写入，绝不覆盖用户尚未决定去留的旧暂存；
 * - 绝不自动恢复：pending 交给视图渲染「恢复草稿 / 丢弃」提示条，由用户显式决定；
 *   takePending 只标记已取出、保留磁盘条目，待恢复内容经防抖重新落盘后才算安全——
 *   恢复后立即刷新不会丢失内容；
 * - 提交成功 clear() 后，未决的防抖与卸载落盘都被抑制，直到用户再次编辑才恢复暂存；
 * - 绝不持久化 File、密码、令牌：快照只含可序列化表单值（JSON 深拷贝同时剥离响应式代理），
 *   上传文件只记 assetId 与服务端返回的文件名。
 */
import { computed, onUnmounted, ref, toValue, watch, type MaybeRefOrGetter, type Ref, type WatchSource } from 'vue';
import { useAuthStore } from '@/stores/auth';
import { useToastStore } from '@/stores/toast';

const PREFIX = 'obh:draft:';
const TTL_MS = 7 * 24 * 60 * 60 * 1000;
const DEBOUNCE_MS = 600;

export interface DraftEntry<T> {
  savedAt: number;
  data: T;
}

export interface FormDraft<T> {
  /** 发现的本地暂存（不会自动覆盖当前表单）；视图据此渲染恢复提示条。 */
  pending: Ref<DraftEntry<T> | null>;
  /** 是否可持久化（已登录）。 */
  active: Ref<boolean>;
  /** 取出暂存内容（保留磁盘条目，待恢复内容重新落盘），由视图应用到表单。 */
  takePending: () => T | null;
  /** 丢弃暂存。 */
  discardPending: () => void;
  /** 提交/保存/发布成功后清除暂存；抑制未决写入直到用户再次编辑。 */
  clear: () => void;
  /** 立即把防抖窗口内的编辑落盘（pagehide/卸载前自动调用，也可手动）。 */
  flush: () => void;
}

/** 每会话首次使用时清扫全部过期/损坏条目。 */
let swept = false;
function sweepExpired(): void {
  if (swept) return;
  swept = true;
  if (typeof localStorage === 'undefined') return;
  try {
    const keys: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (k?.startsWith(PREFIX)) keys.push(k);
    }
    for (const k of keys) {
      try {
        const raw = localStorage.getItem(k);
        const entry = raw ? (JSON.parse(raw) as { savedAt?: unknown }) : null;
        if (!entry || typeof entry.savedAt !== 'number' || Date.now() - entry.savedAt > TTL_MS) {
          localStorage.removeItem(k);
        }
      } catch {
        try { localStorage.removeItem(k); } catch { /* 忽略 */ }
      }
    }
  } catch {
    /* localStorage 不可用 */
  }
}

/**
 * @param scope    暂存范围（可为 getter，路由参数切换时自动重读对应暂存）
 * @param snapshot 表单快照（只返回可 JSON 序列化的值）
 * @param sources  监听源，变化后防抖保存
 * @param options.enabled 返回 false 时跳过保存（如表单未脏、已提交成功）
 */
export function useFormDraft<T>(
  scope: MaybeRefOrGetter<string>,
  snapshot: () => T,
  sources: WatchSource | WatchSource[],
  options: { enabled?: () => boolean } = {},
): FormDraft<T> {
  const auth = useAuthStore();
  const toast = useToastStore();
  const pending = ref<DraftEntry<T> | null>(null) as Ref<DraftEntry<T> | null>;
  const active = computed(() => !!(auth.user?.id ?? auth.user?.login));

  let timer: ReturnType<typeof setTimeout> | undefined;
  /* 调度时快照的存储键：账号/scope 在防抖窗口内变化时，旧键的写入一律作废，
     绝不把旧账号内容写进新账号键（账号监听是异步刷新，必须靠键比对兜底）。 */
  let scheduledKey: string | null = null;
  let lastSavedJson = '';
  let warnShown = false;
  /** clear() 后抑制写入，直到用户再次编辑（schedule 被触发）。 */
  let suppressed = false;

  function userKey(): string | null {
    const uid = auth.user?.id ?? auth.user?.login;
    return uid ? `${PREFIX}${uid}:${toValue(scope)}` : null;
  }

  function readPending(): void {
    pending.value = null;
    lastSavedJson = '';
    const k = userKey();
    if (!k || typeof localStorage === 'undefined') return;
    try {
      const raw = localStorage.getItem(k);
      if (!raw) return;
      const entry = JSON.parse(raw) as DraftEntry<T>;
      if (typeof entry?.savedAt !== 'number' || Date.now() - entry.savedAt > TTL_MS) {
        localStorage.removeItem(k);
        return;
      }
      lastSavedJson = JSON.stringify(entry.data);
      pending.value = entry;
    } catch {
      try { localStorage.removeItem(k); } catch { /* 忽略 */ }
    }
  }

  function saveNow(scheduledFor?: string | null): void {
    if (suppressed) return;
    /* 恢复提示未决：不覆盖用户尚未决定去留的旧暂存。 */
    if (pending.value) return;
    if (options.enabled && !options.enabled()) return;
    const k = userKey();
    /* 调度后账号/scope 已变：作废本次写入 */
    if (scheduledFor !== undefined && scheduledFor !== k) return;
    if (!k || typeof localStorage === 'undefined') return;
    let dataJson: string;
    let data: T;
    try {
      dataJson = JSON.stringify(snapshot());
      /* 深拷贝落盘：剥离响应式代理；File 等不可序列化内容在此被挡下。 */
      data = JSON.parse(dataJson) as T;
    } catch {
      return;
    }
    if (dataJson === lastSavedJson) return;
    try {
      const entry: DraftEntry<T> = { savedAt: Date.now(), data };
      localStorage.setItem(k, JSON.stringify(entry));
      lastSavedJson = dataJson;
    } catch {
      if (!warnShown) {
        warnShown = true;
        toast.push('info', '本地暂存失败（浏览器存储不可用或已满），编辑不受影响；请及时保存到服务器。');
      }
    }
  }

  function schedule(): void {
    /* 用户再次编辑：解除 clear() 的抑制。 */
    suppressed = false;
    scheduledKey = userKey();
    if (timer) clearTimeout(timer);
    const k = scheduledKey;
    timer = setTimeout(() => saveNow(k), DEBOUNCE_MS);
  }

  function flush(): void {
    if (!timer) return;
    clearTimeout(timer);
    timer = undefined;
    const k = scheduledKey;
    saveNow(k);
  }

  const onPageHide = (): void => flush();

  watch(sources, schedule, { deep: true });
  watch(() => toValue(scope), () => {
    if (timer) { clearTimeout(timer); timer = undefined; }
    suppressed = false;
    readPending();
  });
  /* 账号切换：取消旧账号未执行的防抖写入（绝不把旧账号内容写进新账号键），按新账号重读。 */
  watch(() => auth.user?.id ?? auth.user?.login, () => {
    if (timer) { clearTimeout(timer); timer = undefined; }
    suppressed = false;
    readPending();
  });

  if (typeof window !== 'undefined') {
    /* 刷新/关闭前落盘最后 600ms 内的输入（pagehide 比 beforeunload 可靠）。 */
    window.addEventListener('pagehide', onPageHide);
  }

  onUnmounted(() => {
    if (typeof window !== 'undefined') window.removeEventListener('pagehide', onPageHide);
    /* 离开前把最后一次防抖窗口内的编辑落盘（clear() 后 suppressed 时不写）。 */
    flush();
  });

  function removeEntry(): void {
    const k = userKey();
    if (k && typeof localStorage !== 'undefined') {
      try { localStorage.removeItem(k); } catch { /* 忽略 */ }
    }
    lastSavedJson = '';
  }

  function takePending(): T | null {
    const entry = pending.value;
    pending.value = null;
    /* 保留磁盘条目：恢复的内容经防抖重新落盘前刷新不丢失；
       lastSavedJson 保持为条目内容，恢复相同内容不会触发无意义重写。 */
    return entry?.data ?? null;
  }

  function discardPending(): void {
    pending.value = null;
    removeEntry();
  }

  function clear(): void {
    if (timer) { clearTimeout(timer); timer = undefined; }
    suppressed = true;
    pending.value = null;
    removeEntry();
  }

  sweepExpired();
  readPending();

  return { pending, active, takePending, discardPending, clear, flush };
}
