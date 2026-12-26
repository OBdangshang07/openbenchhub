// @vitest-environment jsdom
/**
 * 重构控件的键盘与语义：签页（tablist）、分段选择（radiogroup）、菜单按钮（menu）、权重分配（slider）。
 */
import { afterEach, describe, expect, it } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { defineComponent, h, ref } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import BTabs from '@/components/bureau/BTabs.vue';
import BSegmented from '@/components/bureau/BSegmented.vue';
import BMenu from '@/components/bureau/BMenu.vue';
import BMenuItem from '@/components/bureau/BMenuItem.vue';
import BWeightSplitter from '@/components/bureau/BWeightSplitter.vue';
import BPager from '@/components/bureau/BPager.vue';

let wrapper: VueWrapper | undefined;
afterEach(() => { wrapper?.unmount(); wrapper = undefined; document.body.innerHTML = ''; });

describe('BTabs', () => {
  const tabs = [{ key: 'a', label: '甲' }, { key: 'b', label: '乙', count: 3 }, { key: 'c', label: '丙', disabled: true }, { key: 'd', label: '丁' }];
  it('tablist 语义：仅当前项可 Tab 聚焦，aria-controls 指向面板', () => {
    wrapper = mount(BTabs, { props: { tabs, modelValue: 'b', idBase: 'x' }, attachTo: document.body });
    const all = wrapper.findAll('[role="tab"]');
    expect(wrapper.find('[role="tablist"]').exists()).toBe(true);
    expect(all.map((t) => t.attributes('tabindex'))).toEqual(['-1', '0', '-1', '-1']);
    expect(all[1]!.attributes('aria-selected')).toBe('true');
    expect(all[1]!.attributes('aria-controls')).toBe('x-panel-b');
    expect(all[1]!.text()).toContain('3');
  });
  it('方向键跳过禁用项并循环，Home/End 到首尾', async () => {
    const model = ref('b');
    const Host = defineComponent(() => () => h(BTabs, { tabs, modelValue: model.value, 'onUpdate:modelValue': (v: string) => { model.value = v; } }));
    wrapper = mount(Host, { attachTo: document.body });
    const list = wrapper.get('[role="tablist"]');
    await list.trigger('keydown', { key: 'ArrowRight' });
    expect(model.value).toBe('d');
    await list.trigger('keydown', { key: 'ArrowRight' });
    expect(model.value).toBe('a');
    await list.trigger('keydown', { key: 'End' });
    expect(model.value).toBe('d');
    await list.trigger('keydown', { key: 'Home' });
    expect(model.value).toBe('a');
    await list.trigger('keydown', { key: 'ArrowLeft' });
    expect(model.value).toBe('d');
  });
});

describe('BSegmented', () => {
  it('radiogroup：方向键改变选择并同步 aria-checked', async () => {
    const model = ref('x');
    const opts = [{ value: 'x', label: '一' }, { value: 'y', label: '二' }, { value: 'z', label: '三' }];
    const Host = defineComponent(() => () => h(BSegmented, { options: opts, modelValue: model.value, label: '测试', 'onUpdate:modelValue': (v: string) => { model.value = v; } }));
    wrapper = mount(Host, { attachTo: document.body });
    const group = wrapper.get('[role="radiogroup"]');
    expect(group.attributes('aria-label')).toBe('测试');
    await group.trigger('keydown', { key: 'ArrowLeft' });
    expect(model.value).toBe('z');
    await flushPromises();
    expect(wrapper.get('[data-value="z"]').attributes('aria-checked')).toBe('true');
    await wrapper.get('[data-value="y"]').trigger('click');
    expect(model.value).toBe('y');
  });
  it('禁用时不响应', async () => {
    const model = ref('x');
    const Host = defineComponent(() => () => h(BSegmented, { options: [{ value: 'x', label: '一' }, { value: 'y', label: '二' }], modelValue: model.value, label: 't', disabled: true, 'onUpdate:modelValue': (v: string) => { model.value = v; } }));
    wrapper = mount(Host, { attachTo: document.body });
    await wrapper.get('[role="radiogroup"]').trigger('keydown', { key: 'ArrowRight' });
    expect(model.value).toBe('x');
  });
});

describe('BMenu', () => {
  it('打开聚焦首项，↓/↑ 循环，Escape 关闭并把焦点还给按钮，选择后关闭', async () => {
    setActivePinia(createPinia());
    let picked = '';
    const Host = defineComponent(() => () => h(BMenu, { label: '更多' }, {
      button: () => '更多',
      default: () => [
        h(BMenuItem, { onSelect: () => { picked = 'a'; } }, () => '甲'),
        h(BMenuItem, { onSelect: () => { picked = 'b'; } }, () => '乙'),
      ],
    }));
    wrapper = mount(Host, { attachTo: document.body });
    const button = wrapper.get('button[aria-haspopup="menu"]');
    await button.trigger('click');
    await flushPromises();
    expect(button.attributes('aria-expanded')).toBe('true');
    const items = wrapper.findAll('[role="menuitem"]');
    expect(document.activeElement).toBe(items[0]!.element);
    const panel = wrapper.get('[role="menu"]');
    await panel.trigger('keydown', { key: 'ArrowDown' });
    expect(document.activeElement).toBe(items[1]!.element);
    await panel.trigger('keydown', { key: 'ArrowDown' });
    expect(document.activeElement).toBe(items[0]!.element);
    await panel.trigger('keydown', { key: 'Escape' });
    expect(button.attributes('aria-expanded')).toBe('false');
    expect(document.activeElement).toBe(button.element);
    await button.trigger('keydown', { key: 'ArrowUp' });
    await flushPromises();
    expect(document.activeElement).toBe(wrapper.findAll('[role="menuitem"]')[1]!.element);
    await wrapper.findAll('[role="menuitem"]')[1]!.trigger('click');
    expect(picked).toBe('b');
    expect(button.attributes('aria-expanded')).toBe('false');
  });
});

describe('BWeightSplitter', () => {
  function host(initial: number[]) {
    const model = ref(initial);
    const Host = defineComponent(() => () => h(BWeightSplitter, { modelValue: model.value, labels: ['正确性', '表达', '完整'], 'onUpdate:modelValue': (v: number[]) => { model.value = v; } }));
    wrapper = mount(Host, { attachTo: document.body });
    return model;
  }
  it('每条分界是 slider，方向键转移 1 分、Shift 转移 5 分，总和保持 100', async () => {
    const model = host([40, 30, 30]);
    const handles = wrapper!.findAll('[role="slider"]');
    expect(handles).toHaveLength(2);
    expect(handles[0]!.attributes('aria-valuenow')).toBe('40');
    expect(handles[0]!.attributes('aria-valuetext')).toContain('正确性 40 分');
    await handles[0]!.trigger('keydown', { key: 'ArrowRight' });
    expect(model.value).toEqual([41, 29, 30]);
    await handles[1]!.trigger('keydown', { key: 'ArrowLeft', shiftKey: true });
    expect(model.value).toEqual([41, 24, 35]);
    expect(model.value.reduce((a, b) => a + b, 0)).toBe(100);
  });
  it('总和不为 100 时提示并可按比例调整', async () => {
    const model = host([10, 10, 20]);
    expect(wrapper!.text()).toContain('合计 40 / 100');
    expect(wrapper!.text()).toContain('未分配 60');
    const fix = wrapper!.findAll('button').find((b) => b.text().includes('按比例调整为 100'))!;
    await fix.trigger('click');
    expect(model.value).toEqual([25, 25, 50]);
  });
  it('相对权重模式：显示占比、不出现未分配，拖动保持每项 ≥ 1，可换算为百分制', async () => {
    const model = ref([3, 2]);
    const Host = defineComponent(() => () => h(BWeightSplitter, { modelValue: model.value, labels: ['数学', '写作'], relative: true, min: 1, 'onUpdate:modelValue': (v: number[]) => { model.value = v; } }));
    wrapper = mount(Host, { attachTo: document.body });
    expect(wrapper.text()).toContain('60%');
    expect(wrapper.text()).toContain('40%');
    expect(wrapper.text()).not.toContain('未分配');
    const handle = wrapper.get('[role="slider"]');
    expect(handle.attributes('aria-valuetext')).toContain('数学 权重 3（60%）');
    await handle.trigger('keydown', { key: 'ArrowRight', shiftKey: true });
    expect(model.value).toEqual([4, 1]);
    await wrapper.findAll('button').find((b) => b.text().includes('换算为百分制'))!.trigger('click');
    expect(model.value).toEqual([80, 20]);
    expect(wrapper.text()).not.toContain('换算为百分制');
  });
});

describe('BPager', () => {
  it('单页不渲染；多页渲染页码并标记当前页', async () => {
    wrapper = mount(BPager, { props: { page: 0, hasMore: false, total: 1 } });
    expect(wrapper.find('nav').exists()).toBe(false);
    wrapper.unmount();
    wrapper = mount(BPager, { props: { page: 2, hasMore: true, total: 9 } });
    expect(wrapper.get('[aria-current="page"]').text()).toBe('3');
    await wrapper.findAll('.pager-num').find((b) => b.text() === '4')!.trigger('click');
    expect(wrapper.emitted('update:page')?.[0]).toEqual([3]);
  });
});
