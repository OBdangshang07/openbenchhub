<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { createRequestGate } from '@/lib/reqseq';
import { idempotencyKey } from '@/lib/client';
import { describeError } from '@/lib/errors';
import { formatDateTime } from '@/lib/format';
import { deleteDiscussion, listDiscussions, postDiscussion } from '@/lib/api/discussions';
import type { DiscussionComment } from '@/lib/types';
import { useAuthStore } from '@/stores/auth';
import { BDialog, BPager } from '@/components/bureau';

const props = withDefaults(defineProps<{ slug: string; versionId?: string; versionNumber?: string; active?: boolean }>(), { active: true });
const auth = useAuthStore(); const route = useRoute();
const comments = ref<DiscussionComment[]>([]); const page = ref(0); const pages = ref(0); const total = ref(0);
const loading = ref(false); const loaded = ref(false); const error = ref<unknown>(null); const mutationError = ref<unknown>(null);
const body = ref(''); const replyTo = ref<DiscussionComment | null>(null); const editor = ref<HTMLTextAreaElement | null>(null);
const deleting = ref<DiscussionComment | null>(null); const busy = ref(false); const posted = ref(false);
const gate = createRequestGate(); let mutationEpoch = 0; let pending: { signature: string; key: string } | null = null;
const loginLink = computed(() => ({ name: 'login', query: { redirect: route.fullPath } }));
const length = computed(() => body.value.length);
async function load() {
  const seq = gate.next(); loading.value = true; error.value = null;
  try {
    const result = await listDiscussions(props.slug, { page: page.value, size: 20 });
    if (!gate.isCurrent(seq)) return;
    comments.value = result?.items ?? []; pages.value = result?.totalPages ?? 0; total.value = result?.totalElements ?? 0; loaded.value = true;
  } catch (ex) { if (gate.isCurrent(seq)) error.value = ex; }
  finally { if (gate.isCurrent(seq)) loading.value = false; }
}
watch([() => props.slug, () => auth.user?.id], () => {
  gate.invalidate(); ++mutationEpoch; comments.value = []; loaded.value = false; page.value = 0; pages.value = 0; total.value = 0;
  body.value = ''; replyTo.value = null; deleting.value = null; busy.value = false; pending = null; posted.value = false; mutationError.value = null;
  if (props.active) void load();
}, { immediate: true });
watch(() => props.active, (active) => { if (active && !loaded.value) void load(); });
onUnmounted(() => { gate.invalidate(); ++mutationEpoch; });
async function setPage(value: number) { page.value = value; await load(); }
function reply(comment: DiscussionComment) {
  if (busy.value || comment.status !== 'VISIBLE') return;
  replyTo.value = comment; posted.value = false; editor.value?.focus(); editor.value?.scrollIntoView({ block: 'center', behavior: 'smooth' });
}
async function send() {
  if (busy.value || !auth.isAuthenticated || !body.value.trim() || length.value > 2000) return;
  const epoch = mutationEpoch; const slug = props.slug;
  const input = { body: body.value.trim(), versionId: props.versionId, replyToId: replyTo.value?.id };
  const signature = JSON.stringify({ slug, input });
  if (pending?.signature !== signature) pending = { signature, key: idempotencyKey() };
  busy.value = true; mutationError.value = null; posted.value = false;
  try {
    await postDiscussion(slug, input, pending.key);
    if (epoch !== mutationEpoch) return;
    body.value = ''; replyTo.value = null; pending = null; posted.value = true; page.value = 0; await load();
  } catch (ex) { if (epoch === mutationEpoch) mutationError.value = ex; }
  finally { if (epoch === mutationEpoch) busy.value = false; }
}
async function remove() {
  if (!deleting.value?.id || busy.value) return;
  const epoch = mutationEpoch; const id = deleting.value.id; busy.value = true; mutationError.value = null;
  try {
    await deleteDiscussion(id);
    if (epoch !== mutationEpoch) return;
    deleting.value = null; if (replyTo.value?.id === id) replyTo.value = null; await load();
  } catch (ex) { if (epoch === mutationEpoch) mutationError.value = ex; }
  finally { if (epoch === mutationEpoch) busy.value = false; }
}
</script>

<template>
  <section class="discussion-panel" aria-label="基准讨论">
    <div class="discussion-heading"><h3>基准讨论</h3><span class="prov">最新优先 · {{ total }} 条记录</span></div>
    <p class="prov">此基准的各版本共用讨论区。可以交流测试方法、作品效果和改进建议。</p>
    <form v-if="auth.isAuthenticated" class="discussion-editor" @submit.prevent="send">
      <div v-if="replyTo" class="reply-context"><span>回复 {{ replyTo.authorDisplayName }}</span><button type="button" class="btn sm" :disabled="busy" @click="replyTo = null">取消回复</button></div>
      <label for="benchmark-discussion-body">发表评论</label>
      <textarea id="benchmark-discussion-body" ref="editor" v-model="body" maxlength="2000" rows="4" :disabled="busy" placeholder="写下你的观点或问题，支持纯文本。" />
      <div class="editor-foot"><span class="prov">{{ length }} / 2000<template v-if="versionNumber"> · 当前版本 v{{ versionNumber }}</template></span><button type="submit" class="btn seal" :disabled="busy || !body.trim()">{{ busy ? '处理中…' : '发表评论' }}</button></div>
    </form>
    <p v-else class="notice"><RouterLink :to="loginLink">登录后发表评论</RouterLink>，未登录也可以查看公开讨论。</p>
    <p v-if="posted" class="notice" role="status">评论已发表。</p>
    <p v-if="mutationError && !deleting" class="err" role="alert">{{ describeError(mutationError) }}</p>
    <p v-if="loading" role="status">正在加载讨论…</p>
    <div v-else-if="error" class="notice" role="alert">{{ describeError(error) }} <button type="button" class="btn sm" @click="load">重新加载</button></div>
    <p v-else-if="loaded && !comments.length" class="empty-discussion">还没有讨论，欢迎发表第一条评论。</p>
    <ol v-else class="comment-list">
      <li v-for="comment in comments" :key="comment.id" class="comment">
        <template v-if="comment.status === 'DELETED'"><p class="prov">此评论已删除</p></template>
        <template v-else>
          <div class="comment-head"><strong>{{ comment.authorDisplayName }}</strong><span v-if="comment.benchmarkUploader" class="author-mark">基准上传者</span><time class="prov">{{ formatDateTime(comment.createdAt) }}</time><span v-if="comment.versionNumber" class="prov">v{{ comment.versionNumber }}</span></div>
          <blockquote v-if="comment.reply"><template v-if="comment.reply.deleted">回复的评论已删除</template><template v-else><strong>回复 {{ comment.reply.authorDisplayName }}</strong><p>{{ comment.reply.body }}</p></template></blockquote>
          <p class="comment-body">{{ comment.body }}</p>
          <div class="comment-actions"><button v-if="auth.isAuthenticated" type="button" class="btn sm" :disabled="busy" @click="reply(comment)">回复</button><button v-if="comment.canDelete" type="button" class="btn sm" :disabled="busy" @click="deleting = comment">删除</button></div>
        </template>
      </li>
    </ol>
    <BPager v-if="pages > 1" :page="page" :has-more="page + 1 < pages" :loading="loading || busy" @update:page="setPage" />
    <BDialog v-if="deleting" title="删除评论" :busy="busy" danger @close="deleting = null">
      删除后评论正文将不再展示，已有回复会保留。
      <p v-if="mutationError" class="err" role="alert">{{ describeError(mutationError) }}</p>
      <template #foot><button type="button" class="btn" :disabled="busy" @click="deleting = null">取消</button><button type="button" class="btn seal" :disabled="busy" @click="remove">确认删除</button></template>
    </BDialog>
  </section>
</template>

<style scoped>
.discussion-panel { min-width:0; }
.discussion-heading,.comment-head,.editor-foot,.reply-context { display:flex; flex-wrap:wrap; align-items:center; gap:10px; }
.discussion-heading { justify-content:space-between; }
.discussion-editor { margin:18px 0; padding:16px; border:1px solid var(--hairline-dark); background:var(--card); }
.discussion-editor label { display:block; margin:8px 0; font-weight:600; }
textarea { box-sizing:border-box; width:100%; min-width:0; resize:vertical; padding:12px; color:var(--ink); background:var(--paper); border:1px solid var(--hairline-dark); font:inherit; font-size:16px; }
.editor-foot { justify-content:space-between; margin-top:10px; }
.comment-list { margin:20px 0; padding:0; list-style:none; }
.comment { padding:18px 0; border-top:1px solid var(--hairline-dark); overflow-wrap:anywhere; }
.comment-body,blockquote p { white-space:pre-wrap; overflow-wrap:anywhere; margin:12px 0; }
.author-mark { font-size:var(--text-small); color:var(--seal); }
blockquote { border-left:2px solid var(--hairline-dark); margin:12px 0; padding:8px 12px; background:var(--card); font-size:var(--text-small); overflow-wrap:anywhere; }
blockquote p { margin:6px 0 0; }
.comment-actions { display:flex; flex-wrap:wrap; gap:10px; }
.empty-discussion { padding:24px 0; }
@media(max-width:760px) { .discussion-editor { padding:12px; } .comment-head { gap:8px; } .editor-foot .btn { min-height:44px; } }
</style>
