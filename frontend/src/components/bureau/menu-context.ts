import type { InjectionKey } from 'vue';

/** BMenu 向菜单项提供的关闭函数（关闭并把焦点还给菜单按钮）。 */
export const MENU_CLOSE: InjectionKey<() => void> = Symbol('b-menu-close');
