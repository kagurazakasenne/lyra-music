(function () {
  try {
    var saved = localStorage.getItem('lyra.theme');
    var theme = saved === 'dark' || saved === 'light'
      ? saved
      : (window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light');
    document.documentElement.dataset.theme = theme;
    var meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute('content', theme === 'dark' ? '#0E0E10' : '#F5F5F7');
  } catch (e) {
    document.documentElement.dataset.theme = 'light';
  }
})();
