// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import ModelPicker from '@/components/ModelPicker.vue';
const { search } = vi.hoisted(() => ({ search: vi.fn() }));
vi.mock('@/lib/api/modelIdentities', () => ({ listModelIdentities: search }));
const model = { id: 'model-1', displayName: 'GPT-6.1 Sol', manufacturer: 'OpenAI', status: 'CONFIRMED' };
function setup() {
  let wrapper: VueWrapper;
  wrapper = mount(ModelPicker, { props: { name: '', modelId: null,
    'onUpdate:name': (name: string) => { void wrapper.setProps({ name }); },
    'onUpdate:modelId': (modelId: string | null) => { void wrapper.setProps({ modelId }); },
  } });
  return wrapper;
}
beforeEach(() => { vi.useFakeTimers(); search.mockReset().mockResolvedValue({ items: [model] }); });
afterEach(() => { vi.useRealTimers(); });
describe('single model input', () => {
  it('suggests while typing, links by keyboard and keeps the name when unlinked', async () => {
    const wrapper = setup(); const input = wrapper.get('input');
    await input.trigger('focus'); await input.setValue('GPT'); await vi.advanceTimersByTimeAsync(300); await flushPromises();
    expect(search).toHaveBeenCalledWith({ q: 'GPT', page: 0, size: 8 });
    expect(wrapper.findAll('input')).toHaveLength(1); expect(wrapper.text()).toContain('GPT-6.1 Sol');
    await input.trigger('keydown', { key: 'ArrowDown' }); await input.trigger('keydown', { key: 'Enter' }); await flushPromises();
    expect(wrapper.props('name')).toBe('GPT-6.1 Sol'); expect(wrapper.props('modelId')).toBe('model-1');
    await wrapper.get('.association button').trigger('click'); await flushPromises();
    expect(wrapper.props('modelId')).toBeNull(); expect(wrapper.props('name')).toBe('GPT-6.1 Sol');
    await input.setValue('Different'); await vi.advanceTimersByTimeAsync(300);
    expect(search).toHaveBeenLastCalledWith({ q: 'Different', page: 0, size: 8 }); wrapper.unmount();
  });
  it('does not associate a hand written name or a delayed search result', async () => {
    let resolve!: (value: unknown) => void;
    search.mockImplementationOnce(() => new Promise(r => { resolve = r; })).mockResolvedValueOnce({ items: [] });
    const wrapper = setup(); await wrapper.get('input').setValue('Old'); await vi.advanceTimersByTimeAsync(300);
    await wrapper.get('input').setValue('Custom model'); await vi.advanceTimersByTimeAsync(300);
    resolve({ items: [model] }); await flushPromises();
    expect(wrapper.findAll('[role="option"]')).toHaveLength(0); expect(wrapper.props('modelId')).toBeNull();
    await wrapper.get('.unlinked').trigger('click'); await flushPromises();
    expect(wrapper.props('name')).toBe('Custom model'); expect(wrapper.find('.dropdown').exists()).toBe(false); wrapper.unmount();
  });
  it('clears a selected identity on edits and discards results when locked', async () => {
    const wrapper = setup(); await wrapper.setProps({ name: model.displayName, modelId: model.id });
    await wrapper.get('input').setValue('Edited'); await flushPromises(); expect(wrapper.props('modelId')).toBeNull();
    await wrapper.setProps({ disabled: true }); await vi.advanceTimersByTimeAsync(300);
    expect(search).not.toHaveBeenCalled(); expect(wrapper.find('.dropdown').exists()).toBe(false); wrapper.unmount();
  });
});
