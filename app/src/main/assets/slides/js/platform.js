// D Gallery supplies only the selected MediaStore items.
const Platform = {
  kind: 'android', isTouch: true,
  resolveUrl: item => '/media/' + item.id,
  keepAwake: enabled => Gallery.awake(enabled),
  full: false,
  isFullscreen() { return this.full; },
  onFullscreenChange(fn) { this.notify = fn; },
  setFullscreen(on) {
    this.full = on;
    Gallery.fullscreen(on);
    this.notify(on);
  }
};
