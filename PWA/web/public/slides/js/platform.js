// The player asks for a playlist and for the address of each file: here both come from the page that
// opened it (web/src/screens/Slides.tsx). In the Android app the same file talks to the native side.
const Gallery = { exit: () => parent.closeSlides() };
const Platform = {
  kind: 'web', isTouch: matchMedia('(pointer: coarse)').matches,
  resolveUrl: (item) => item.url,
  lock: null,
  async keepAwake(on) {
    try {
      if (on) this.lock = await navigator.wakeLock.request('screen');
      else { await this.lock?.release(); this.lock = null; }
    } catch { /* not available: the screen turns off as usual */ }
  },
  isFullscreen: () => parent.document.fullscreenElement != null,
  onFullscreenChange(fn) { parent.document.addEventListener('fullscreenchange', () => fn(this.isFullscreen())); },
  setFullscreen(on) {
    if (on === this.isFullscreen()) return;
    // iPhone has no full screen for web pages: installed from Safari it already is.
    if (on) parent.document.documentElement.requestFullscreen?.().catch(() => {});
    else parent.document.exitFullscreen?.().catch(() => {});
  },
};
const network = window.fetch;
window.fetch = (url, init) => (url === '/playlist' ? Promise.resolve(new Response(JSON.stringify(parent.playlist))) : network(url, init));
