/**
 * 首页滚动叙事导演 —— GSAP ScrollTrigger 集中管理。
 * 原则：动画只表达「进入」，不劫持滚动（不再 pin、不把纵向滚动转成横移）；每段只播一次。
 * 降级：prefers-reduced-motion → 完全不动画（静态版完整可用）；
 * 窄屏（≤760px）→ 只保留卷首淡入与入口卡交错。
 * 返回清理函数，组件卸载时必须调用（ctx.revert 还原一切内联样式与 trigger）。
 * 首屏 AI 图标墨场（AIInkMorph）管理自身生命周期，这里不触碰它。
 */
import gsap from 'gsap';
import { ScrollTrigger } from 'gsap/ScrollTrigger';

export function setupScrollNarrative(): () => void {
  const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  if (reduce) return () => {};

  gsap.registerPlugin(ScrollTrigger);
  const narrow = window.matchMedia('(max-width: 760px)').matches;

  const ctx = gsap.context(() => {
    /* ---- 序幕 · 落印：入场时间轴（加载即播，非滚动驱动） ---- */
    const tl = gsap.timeline({ defaults: { ease: 'power3.out' } });
    tl.fromTo('[data-seal-title]',
      { autoAlpha: 0, y: 28, clipPath: 'inset(0 0 100% 0)' },
      { autoAlpha: 1, y: 0, clipPath: 'inset(0 0 -10% 0)', duration: 1.1 })
      .fromTo('[data-seal-item]',
        { autoAlpha: 0, y: 18 },
        { autoAlpha: 1, y: 0, duration: .7, stagger: .12 }, '-=.5');

    /* ---- 各卷卷首：进入视口时淡入一次 ---- */
    gsap.utils.toArray<HTMLElement>('.act-head').forEach((head) => {
      gsap.fromTo(head, { autoAlpha: 0, y: 24 }, {
        autoAlpha: 1, y: 0, duration: .8, ease: 'power3.out',
        scrollTrigger: { trigger: head, start: 'top 88%', once: true },
      });
    });

    /* ---- 卷一 · 刻度尺：随滚动刻出主线；原则卡错峰进入一次 ---- */
    const ruler = document.querySelector('[data-ruler-line]');
    if (ruler && !narrow) {
      gsap.fromTo(ruler, { scaleX: 0, transformOrigin: 'left center' }, {
        scaleX: 1, ease: 'none',
        scrollTrigger: { trigger: '.act-measure', start: 'top 75%', end: 'center 55%', scrub: .6 },
      });
      gsap.fromTo('[data-measure-item]', { autoAlpha: 0, y: 26 }, {
        autoAlpha: 1, y: 0, duration: .7, stagger: .14, ease: 'power3.out',
        scrollTrigger: { trigger: '.measure-principles', start: 'top 85%', once: true },
      });
    }

    /* ---- 卷三 · 装置盘面入场 ---- */
    const rig = document.querySelector('[data-scale-stage]');
    if (rig) {
      gsap.fromTo(rig, { autoAlpha: 0, y: 32 }, {
        autoAlpha: 1, y: 0, duration: .9, ease: 'power3.out',
        scrollTrigger: { trigger: rig, start: 'top 85%', once: true },
      });
    }

    /* ---- 终卷 · 入口卡交错入场 ---- */
    gsap.fromTo('[data-finale-card]', { autoAlpha: 0, y: 30 }, {
      autoAlpha: 1, y: 0, duration: .7, stagger: .1, ease: 'power3.out',
      scrollTrigger: { trigger: '.finale-grid', start: 'top 88%', once: true },
    });
  });

  /* 异步内容就绪后重新测量触发位置 */
  const refresh = (): void => ScrollTrigger.refresh();
  window.addEventListener('load', refresh);
  document.fonts?.ready.then(refresh).catch(() => {});
  const late = window.setTimeout(refresh, 2000);

  return () => {
    window.clearTimeout(late);
    window.removeEventListener('load', refresh);
    ctx.revert();
  };
}
