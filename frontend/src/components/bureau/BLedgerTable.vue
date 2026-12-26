<script setup lang="ts">
// 计量记录表格。用法：
// <BLedgerTable>
//   <template #head><tr><th>作品 ID</th>…</tr></template>
//   <tr><td>…</td></tr>
// </BLedgerTable>
// 小屏（≤760px）默认转为带字段名的纵向卡片：表头文字按列注入 td 的
// data-label，由 mobile.css 渲染；跨列行（colspan）不打标签。
// 真正的矩阵表（多模型多指标榜单）加 class="matrix" 保留局部横滚。
import { onMounted, onUpdated, ref } from 'vue';

const root = ref<HTMLElement | null>(null);

function labelCells(): void {
  const table = root.value?.querySelector('table');
  if (!table) return;
  const heads = [...(table.tHead?.rows[0]?.cells ?? [])].map((th) => th.textContent?.trim() ?? '');
  [...table.tBodies].flatMap((body) => [...body.rows]).forEach((tr) => {
    [...tr.cells].forEach((cell, i) => {
      if (cell.hasAttribute('colspan')) {
        cell.removeAttribute('data-label');
        return;
      }
      const label = heads[i] ?? '';
      if (label && cell.getAttribute('data-label') !== label) cell.setAttribute('data-label', label);
      if (!label) cell.removeAttribute('data-label');
    });
  });
}

onMounted(labelCells);
onUpdated(labelCells);
</script>

<template>
  <div ref="root" class="ledger-scroll" tabindex="0" role="region" aria-label="数据记录">
  <table class="ledger-table">
    <thead><slot name="head" /></thead>
    <tbody><slot /></tbody>
  </table>
  </div>
</template>
