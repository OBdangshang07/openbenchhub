<script setup lang="ts">
/**
 * 审计日志：GET /admin/audit?page=0（数组，每页 50 条，按时间倒序）。
 * 记录列：时间 / 操作者 / 动作 / 对象 / 详情（note，JSON 折叠展开）。
 * 接口不分页对象，「后页」以本页满 50 条为据。
 */
import { onMounted, onUnmounted, ref } from 'vue';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { adminAudit } from '@/lib/api/admin';
import type { AuditEvent } from '@/lib/types';
import { formatDateTime } from '@/lib/format';
import { BEmptyPlate, BErrorPlate, BIdCell, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BPager } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';

const items = ref<AuditEvent[]>([]);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const page = ref(0);
/** 本页满 50 条则或还有后页 */
const hasMore = ref(false);

const PAGE_SIZE = 50;
const roleActions: Record<string, string> = { ADMIN_APPOINTED: '任命管理员', ADMIN_REVOKED: '取消管理员', SUPER_ADMIN_MIGRATED: '原始管理员升级为超级管理员', SUPER_ADMIN_BOOTSTRAPPED: '创建超级管理员' };
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await adminAudit({ page: page.value });
    if (!gate.isCurrent(seq)) return;
    items.value = res ?? [];
    hasMore.value = items.value.length >= PAGE_SIZE;
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    items.value = [];
    hasMore.value = false;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

onMounted(() => void load());

function goto(p: number): void {
  page.value = p;
  void load();
}

/** 详情折叠：note 若是 JSON 则格式化展示，否则原文。 */
function prettyNote(note: string | undefined): string {
  if (!note) return '—';
  try {
    return JSON.stringify(JSON.parse(note), null, 2);
  } catch {
    return note;
  }
}
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader compact eyebrow="管理后台 · 审计日志" title="审计日志" />

      <div class="notice">
        凡管理提交，皆在此留痕：时间、操作者、动作、对象、备注。按时间倒序，每页五十条。
      </div>

      <BLoadingPlate v-if="loading" />

      <BErrorPlate v-else-if="error" :error="error" @retry="load" />

      <BEmptyPlate v-else-if="items.length === 0" title="暂无数据" detail="此页无审计记录。" />

      <template v-else>
        <BLedgerTable>
          <template #head>
            <tr><th>时间</th><th>操作者</th><th>动作</th><th>对象</th><th>详情</th></tr>
          </template>
          <tr v-for="e in items" :key="e.id">
            <td class="mono" style="font-size:var(--text-meta);white-space:nowrap">{{ formatDateTime(e.createdAt) }}</td>
            <td class="mono" style="font-size:var(--text-meta)"><BIdCell v-if="e.actorId" :id="e.actorId" /><template v-else>—</template></td>
            <td style="font-size:var(--text-meta)">{{ roleActions[e.action ?? ''] ?? e.action }}</td>
            <td class="mono" style="font-size:var(--text-meta)"><BIdCell v-if="e.subjectId" :id="e.subjectId" /><template v-else>—</template></td>
            <td style="max-width:320px">
              <details v-if="e.note">
                <summary class="mono" style="font-size:var(--text-meta);color:var(--ink-3);cursor:pointer">查看详情</summary>
                <pre class="audit-note">{{ prettyNote(e.note) }}</pre>
              </details>
              <span v-else class="mono" style="font-size:var(--text-meta);color:var(--ink-3)">—</span>
            </td>
          </tr>
        </BLedgerTable>

        <BPager :page="page" :has-more="hasMore" :loading="loading" @update:page="goto" />
      </template>
    </AdminLayout>
  </BPage>
</template>

<style scoped>
.audit-note {
  margin-top: 6px; background: var(--paper-2); border: 1px solid var(--hairline);
  padding: 8px 10px; font-family: var(--mono); font-size:var(--text-meta); color: var(--ink-2);
  white-space: pre-wrap; word-break: break-all; max-width: 320px;
}
</style>
