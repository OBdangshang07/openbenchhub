// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount } from '@vue/test-utils';
import { createPinia, setActivePinia } from 'pinia';
import SubmissionMetadataEditor from '@/components/SubmissionMetadataEditor.vue';
import type { SubmissionView } from '@/lib/types';

const api = vi.hoisted(() => ({ single: vi.fn(), batch: vi.fn(), history: vi.fn() }));
vi.mock('@/lib/api/submissions', () => ({ updateModelMetadata: api.single, batchModelMetadata: api.batch, modelMetadataHistory: api.history }));
vi.mock('@/components/ModelPicker.vue', () => ({ default: { props: ['name', 'modelId', 'inputId'], emits: ['update:name', 'update:modelId'], template: '<input :id="inputId" :value="name" @input="$emit(\'update:name\', $event.target.value)">' } }));
const work = (id: string): SubmissionView => ({ id, status: 'SEALED', run: { model: null }, modelMetadata: {
  revision: 1, model: null, modelStatus: 'PENDING', reasoningStatus: 'PENDING', modelSource: 'AGENT', reasoningSource: 'AGENT', pending: true, canEdit: true,
} });
beforeEach(() => { setActivePinia(createPinia()); vi.clearAllMocks(); api.single.mockResolvedValue({}); api.batch.mockResolvedValue([]); api.history.mockResolvedValue([]); });

describe('uploader model metadata', () => {
  it('allows explicit unknown without creating a fabricated model name', async () => {
    const wrapper = mount(SubmissionMetadataEditor, { props: { submissions: [work('a')], alwaysOpen: true } });
    await wrapper.get('form').trigger('submit'); await flushPromises();
    expect(api.single).toHaveBeenCalledWith('a', { revision: 1, change: { modelStatus: 'UNKNOWN', model: null, modelIdentityId: null, reasoningStatus: 'UNKNOWN', reasoningEffort: null, note: null } });
    expect(wrapper.emitted('saved')).toHaveLength(1); wrapper.unmount();
  });
  it('batch edits only explicitly selected fields with each original revision', async () => {
    const wrapper = mount(SubmissionMetadataEditor, { props: { submissions: [work('a'), work('b')], alwaysOpen: true } });
    expect(wrapper.get('button[type=submit]').attributes('disabled')).toBeDefined();
    await wrapper.findAll('input[type=checkbox]')[1]!.setValue(true);
    await wrapper.get('select[aria-label="推理强度状态"]').setValue('NOT_OFFERED');
    await wrapper.get('form').trigger('submit'); await flushPromises();
    expect(api.batch).toHaveBeenCalledWith({ targets: [{ id: 'a', revision: 1 }, { id: 'b', revision: 1 }], change: { reasoningStatus: 'NOT_OFFERED', reasoningEffort: null, note: null } });
    expect(api.single).not.toHaveBeenCalled(); wrapper.unmount();
  });
  it('preserves entered information after a conflict and offers refresh', async () => {
    api.single.mockRejectedValueOnce(new Error('Changed revision'));
    const wrapper = mount(SubmissionMetadataEditor, { props: { submissions: [work('a')], alwaysOpen: true } });
    await wrapper.get('form').trigger('submit'); await flushPromises();
    expect(wrapper.emitted('saved')).toBeUndefined();
    const refresh = wrapper.findAll('button').find(button => button.text() === '刷新信息')!;
    await refresh.trigger('click'); expect(wrapper.emitted('refresh')).toHaveLength(1); wrapper.unmount();
  });
});
