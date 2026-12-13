// Evidence for "no main-thread task longer than 200 ms": records every long task (>50 ms).
export const perf = { maxLongTaskMs: 0, longTasks: 0, over200: 0 };
declare global { interface Window { __perf: typeof perf } }
window.__perf = perf;
try {
  new PerformanceObserver((list) => {
    for (const e of list.getEntries()) {
      perf.longTasks++;
      perf.maxLongTaskMs = Math.max(perf.maxLongTaskMs, e.duration);
      if (e.duration > 200) perf.over200++;
    }
  }).observe({ type: 'longtask', buffered: true });
} catch { /* longtask not supported (Firefox): use the browser profiler */ }
