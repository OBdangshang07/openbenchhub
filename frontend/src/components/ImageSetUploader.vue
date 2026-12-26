<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { ApiError } from '@/lib/client';
import { cancelImageUpload, completeImageUpload, createImageUpload, getImageUpload, imageCapabilities, putImagePart, type ImageUpload } from '@/lib/api/images';
import { useAuthStore } from '@/stores/auth';
import type { AssetView } from '@/lib/types';

const props = withDefaults(defineProps<{ purpose: 'RESOURCE' | 'SUBMISSION'; contextKey?: string; disabled?: boolean }>(), { contextKey: '', disabled: false });
const emit = defineEmits<{ complete: [asset: AssetView]; busy: [busy: boolean]; reset: [] }>();
const auth = useAuthStore();
const selected = ref<File[]>([]); const upload = ref<ImageUpload | null>(null); const busy = ref(false); const message = ref(''); const error = ref('');
const caps = ref<Awaited<ReturnType<typeof imageCapabilities>>>();
let controller: AbortController | null = null; let generation = 0;
const storageKey = computed(() => `obh-images:${auth.user?.id ?? 'anonymous'}:${props.purpose}:${props.contextKey}`);
const percent = computed(() => Math.min(100, Math.round(100 * (upload.value?.uploadedBytes ?? 0) / Math.max(1, upload.value?.totalBytes ?? 1))));
const label = computed(() => ({ UPLOADING: '上传中', QUEUED: '等待处理', PROCESSING: '正在校验图片并生成预览', READY: '图片集已就绪', FAILED: '处理失败', EXPIRED: '上传已过期', CANCELED: '已取消' }[upload.value?.status ?? ''] ?? '尚未上传'));
const size = (bytes: number) => `${(bytes / 1024 / 1024).toFixed(1)} MiB`;
function pending(b: boolean) { busy.value = b; emit('busy', b); }
function remember(id: string) { localStorage.setItem(storageKey.value, JSON.stringify({ id })); }
function forget() { localStorage.removeItem(storageKey.value); }
watch(storageKey, async () => {
  const seq=++generation; controller?.abort(); pending(false); upload.value=null; selected.value=[];
  try {
    const capability=await imageCapabilities(); if(seq!==generation)return; caps.value=capability;
    let saved: {id?:string}|null;
    try { saved=JSON.parse(localStorage.getItem(storageKey.value)??'null'); } catch { forget();return; }
    if(saved?.id) {const restored=await getImageUpload(saved.id);if(seq!==generation)return;upload.value=restored??null;}
    if (upload.value?.status === 'READY') { if(upload.value.asset)emit('complete',upload.value.asset);else error.value='原图片集已删除，请重新选择文件。'; forget(); }
  } catch(ex) { if(seq!==generation)return;if(ex instanceof ApiError&&ex.isNotFound)forget();else error.value='暂时无法恢复上传状态，记录已保留，请稍后继续。'; }
},{immediate:true});
function choose(files: File[]) { if (busy.value || props.disabled) return; selected.value = files.sort((a,b)=>(a.webkitRelativePath||a.name).localeCompare(b.webkitRelativePath||b.name)); error.value = ''; message.value = `${files.length} 个文件 · ${size(files.reduce((n, f) => n + f.size, 0))}`; }
function input(event: Event) { choose(Array.from((event.target as HTMLInputElement).files ?? [])); }
const over = ref(false); let depth = 0;
function enter() { depth += 1; over.value = true; }
function leave() { depth = Math.max(0, depth - 1); if (!depth) over.value = false; }
function drop(event: DragEvent) { depth = 0; over.value = false; choose(Array.from(event.dataTransfer?.files ?? [])); }
const fingerprint = (f: File) => ({ filename: f.webkitRelativePath || f.name, sizeBytes: f.size });
async function start() {
  if (busy.value || props.disabled) return; error.value = ''; const seq = ++generation; controller = new AbortController(); pending(true);
  try {
    let current = upload.value;
    if (!current || ['READY', 'FAILED', 'CANCELED', 'EXPIRED'].includes(current.status ?? '')) {
      if (!selected.value.length) throw new Error('请选择图片、文件夹或 ZIP。');
      emit('reset'); current = await createImageUpload({ purpose: props.purpose, files: selected.value.map(fingerprint) }, crypto.randomUUID()) ?? null;
      if (!current?.id) throw new Error('无法创建上传会话'); upload.value = current; remember(current.id);
    } else current = await getImageUpload(current.id!, controller.signal) ?? null;
    if (!current?.id) throw new Error('上传会话不存在');
    const id = current.id;
    if (current.status === 'UPLOADING') {
      if (!selected.value.length) throw new Error('请重新选择原来的图片或 ZIP，已完成分片会保留。');
      if (JSON.stringify(selected.value.map(fingerprint)) !== JSON.stringify(current.files?.map(f => ({ filename: f.filename, sizeBytes: f.sizeBytes })))) throw new Error('文件与原上传不同，请选择同一批文件，或取消旧上传。');
      const chunk = current.chunkBytes ?? 8 * 1024 * 1024;
      const known = new Map(current.parts?.map(p => [`${p.fileIndex}:${p.partNumber}`, p.sha256]));
      const jobs: { file: number; part: number; blob: Blob }[] = [];
      for (let f = 0; f < selected.value.length; f++) for (let p = 0; p * chunk < selected.value[f]!.size; p++) jobs.push({ file: f, part: p, blob: selected.value[f]!.slice(p * chunk, (p + 1) * chunk) });
      let next = 0; let completed = current.uploadedBytes ?? 0;
      await Promise.all(Array.from({ length: Math.min(1, jobs.length) }, async () => {
        while (next < jobs.length) {
          if (controller?.signal.aborted || seq !== generation) throw new DOMException('已暂停', 'AbortError');
          const job = jobs[next++]!; const old = known.get(`${job.file}:${job.part}`);
          if (old) { const digest = Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', await job.blob.arrayBuffer()))).map(b => b.toString(16).padStart(2, '0')).join(''); if (digest !== old) throw new Error('原文件已改变，请取消旧上传后重新上传。'); continue; }
          let result: ImageUpload | undefined;
          for (let attempt = 0; attempt < 6; attempt++) {
            try { result = await putImagePart(id, job.file, job.part, job.blob, controller!.signal, caps.value?.storage === 'S3'); break; }
            catch (ex) { if (controller!.signal.aborted || attempt === 5 || (ex as { status?: number }).status && (ex as { status: number }).status < 500 && (ex as { status: number }).status !== 429) throw ex; await new Promise(resolve => setTimeout(resolve, Math.min(5000, 1000 * (attempt + 1)))); }
          }
          if (seq !== generation) return; completed += job.blob.size; upload.value = { ...result!, uploadedBytes: completed };
        }
      }));
      current = await completeImageUpload(id) ?? null; upload.value = current;
    }
    while (current && ['QUEUED', 'PROCESSING'].includes(current.status ?? '')) {
      await new Promise(resolve => setTimeout(resolve, 1500)); if (controller.signal.aborted || seq !== generation) throw new DOMException('已暂停', 'AbortError');
      current = await getImageUpload(id, controller.signal) ?? null; upload.value = current;
    }
    if (current?.status !== 'READY' || !current.asset) throw new Error(current?.error ?? '图片集处理未完成，请重试。');
    if (seq !== generation) return; emit('complete', current.asset); forget(); selected.value = [];
  } catch (ex) { if (seq === generation) error.value = (ex as Error).name === 'AbortError' ? '已暂停；可以继续上传。' : (ex as Error).message; controller?.abort(); }
  finally { if (seq === generation) pending(false); }
}
function pause() { controller?.abort(); }
async function cancel() { if (!upload.value?.id) return; pause(); ++generation; pending(false); try { await cancelImageUpload(upload.value.id); upload.value = null; forget(); selected.value = []; error.value = ''; } catch (ex) { error.value = (ex as Error).message; } }
onBeforeUnmount(() => { ++generation; controller?.abort(); emit('busy', false); });
</script>

<template>
  <div class="image-upload" :class="{ over, busy }" @dragenter.prevent="enter" @dragleave="leave" @dragover.prevent @drop.prevent="drop">
    <p class="iu-lead"><span class="iu-icon" aria-hidden="true"></span>{{ over ? '松开即可加入图片集' : '拖入图片，或选择图片、文件夹、ZIP。原图完整保留。' }}</p>
    <p class="hint">ZIP 中的非图片不会展示，但仍会保留在可下载的原包中。请勿将标准答案或私人文件放进公开图片集。</p>
    <div class="image-actions">
      <label class="btn">选择图片 / ZIP<input type="file" multiple accept="image/png,image/jpeg,image/webp,.zip" :disabled="busy || disabled" @change="input"></label>
      <label class="btn">选择文件夹<input type="file" multiple webkitdirectory :disabled="busy || disabled" @change="input"></label>
    </div>
    <p class="hint">图片集最多 {{ size(caps?.maxSetBytes ?? 536870912) }} · 单图 {{ size(caps?.maxImageBytes ?? 26214400) }} · 最多 {{ caps?.maxImages ?? 500 }} 张</p>
    <p v-if="caps && !caps.enabled" class="notice">图片处理服务尚未启用，请联系管理员。</p>
    <p v-if="message" class="hint">{{ message }}</p>
    <div v-if="upload" class="iu-progress" aria-live="polite"><progress :value="percent" max="100" :aria-label="`图片集上传进度 ${percent}%`"></progress><p class="mono">{{ label }} · {{ percent }}%</p></div>
    <p v-if="upload?.asset?.imageSet" class="iu-ready">{{ upload.asset.imageSet.imageCount }} 张图片已就绪。</p>
    <p v-if="error" class="err" role="alert">{{ error }}</p>
    <div class="image-actions">
      <button v-if="!busy" type="button" class="btn seal" :disabled="disabled || !caps?.enabled" @click="start">{{ upload && upload.status !== 'READY' ? '继续上传 / 检查进度' : '上传图片集' }}</button>
      <button v-if="busy" type="button" class="btn" @click="pause">暂停</button>
      <button v-if="upload && upload.status !== 'READY'" type="button" class="btn" :disabled="upload.status === 'PROCESSING'" @click="cancel">取消上传</button>
    </div>
  </div>
</template>
<style scoped>
.image-upload { position: relative; padding:18px 18px 12px; border:1.5px dashed var(--hairline-dark); background: var(--paper); min-width:0; overflow-wrap:anywhere; transition: border-color var(--dur-fast), background var(--dur-fast); }
.image-upload.over { border-color: var(--seal); background: var(--seal-soft); }
.image-upload.busy { border-style: solid; }
.iu-lead { display: flex; align-items: center; gap: 10px; font-weight: 600; }
.iu-icon { flex: none; width: 26px; height: 20px; border: 1.5px solid var(--seal); border-radius: 2px; position: relative; }
.iu-icon::before { content: ""; position: absolute; left: 4px; right: 4px; bottom: 3px; height: 8px; background: linear-gradient(135deg, transparent 50%, var(--seal) 50%) left / 50% 100% no-repeat, linear-gradient(-135deg, transparent 50%, var(--ink-3) 50%) right / 50% 100% no-repeat; }
.image-upload.over .iu-icon { animation: seal-press 420ms var(--ease-press); }
.image-actions { display:flex; flex-wrap:wrap; gap:10px; margin:10px 0; }
label.btn { cursor:pointer; position:relative; } label input { position:absolute; inset:0; opacity:0; width:100%; cursor:pointer; }
label.btn:focus-within { outline: 2px solid var(--seal); outline-offset: 2px; }
.iu-progress progress { width:100%; height: 8px; appearance: none; border: 1px solid var(--hairline-dark); background: var(--paper-2); accent-color:var(--seal); }
.iu-progress progress::-webkit-progress-bar { background: var(--paper-2); }
.iu-progress progress::-webkit-progress-value { background: var(--seal); transition: width .3s ease; }
.iu-progress progress::-moz-progress-bar { background: var(--seal); }
.iu-ready { color: var(--olive); font-weight: 600; animation: ink-rise var(--dur-slow) var(--ease-out-emphasis); }
p { margin:8px 0; }
</style>
