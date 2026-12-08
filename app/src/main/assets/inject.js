(function () {
  if (window.__sbInit) return;
  window.__sbInit = 1;

  var RX = /ok\.ru\/(videoembed|video|live)\/\d+|drive\.google\.com\/file|docs\.google\.com\/file|youtube\.com\/(embed|watch)|youtube-nocookie\.com\/embed|youtu\.be\/|dailymotion\.com\/(embed|video)|player\.vimeo\.com\/video|\.m3u8|\.mp4(\?|$)|streamtape|voe\.sx|filemoon|dood|mixdrop|uqload|streamwish|vidhide|mp4upload|vidmoly|vk\.com\/video_ext/i;

  function T() { try { SB.touch(); } catch (e) {} }
  document.addEventListener('click', T, true);
  document.addEventListener('touchend', T, true);
  document.addEventListener('keyup', T, true);

  function place(f) {
    var d = f.__sbov;
    if (!d) return;
    var w = f.offsetWidth, h = f.offsetHeight;
    d.style.left = f.offsetLeft + 'px';
    d.style.top = f.offsetTop + 'px';
    d.style.width = (w || 320) + 'px';
    d.style.height = (h || 180) + 'px';
    d.style.display = (w || h) ? 'flex' : 'none';
  }

  // Cada reproductor incrustado se apaga y se cubre con un botón que abre ExoPlayer
  function handle(f) {
    var s = f.getAttribute('src') || f.getAttribute('data-src') || f.getAttribute('data-lazy-src') || '';
    if (!s || s === 'about:blank' || !RX.test(s)) { place(f); return; }
    f.setAttribute('data-sbsrc', s);
    if (f.getAttribute('src')) f.setAttribute('src', 'about:blank');
    try { SB.frame(s); } catch (e) {}
    if (!f.__sbov) {
      var p = f.parentNode;
      if (!p) return;
      if (getComputedStyle(p).position === 'static') p.style.position = 'relative';
      var d = document.createElement('div');
      d.className = 'sb-ov';
      d.innerHTML = '<div class="sb-pl">&#9654;</div><div class="sb-tx">Ver en ExoPlayer</div>';
      d.addEventListener('click', function (e) {
        e.preventDefault(); e.stopPropagation();
        try { SB.play(f.getAttribute('data-sbsrc')); } catch (x) {}
      }, true);
      p.appendChild(d);
      f.__sbov = d;
    }
    place(f);
  }

  function scan() { document.querySelectorAll('iframe').forEach(handle); }

  var st = document.createElement('style');
  st.textContent =
    '.sb-ov{position:absolute;z-index:99999;background:rgba(5,12,24,.85);flex-direction:column;align-items:center;justify-content:center;cursor:pointer;border-radius:8px;border:2px solid #D4AF37;box-sizing:border-box}' +
    '.sb-pl{width:64px;height:64px;border-radius:50%;background:#D4AF37;color:#0B1626;font-size:30px;line-height:64px;text-align:center;padding-left:4px;box-sizing:border-box}' +
    '.sb-tx{color:#fff;font:600 15px sans-serif;margin-top:10px}';
  (document.head || document.documentElement).appendChild(st);

  new MutationObserver(function (ms) {
    for (var i = 0; i < ms.length; i++) {
      var m = ms[i];
      if (m.type === 'attributes') {
        if (m.target.tagName === 'IFRAME') handle(m.target);
      } else {
        for (var j = 0; j < m.addedNodes.length; j++) {
          var n = m.addedNodes[j];
          if (n.tagName === 'IFRAME') handle(n);
          else if (n.querySelectorAll) n.querySelectorAll('iframe').forEach(handle);
        }
      }
    }
  }).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['src', 'data-src'] });

  // Videos HTML5 directos dentro de la página
  document.addEventListener('play', function (e) {
    var v = e.target;
    if (v && v.tagName === 'VIDEO') {
      var s = v.currentSrc || v.src;
      if (s && s.indexOf('blob:') !== 0) { v.pause(); try { SB.play(s); } catch (x) {} }
    }
  }, true);

  // ---- Quitar el menú superior del sitio y el botón "Ayuda" ----
  function hide(e) { if (e && !e.__sbh) { e.__sbh = 1; e.style.setProperty('display', 'none', 'important'); } }

  function clean() {
    var links = document.querySelectorAll('a');
    for (var i = 0; i < links.length; i++) {
      var t = (links[i].textContent || '').trim().toUpperCase();
      if (t !== 'PORTADA' && t !== 'DEVOCIONALES' && t !== 'ENSEÑANZAS') continue;
      var el = links[i], best = null;
      while (el && el !== document.body && el !== document.documentElement) {
        var r = el.getBoundingClientRect();
        if (r.top + window.scrollY > 400) break;          // solo el menú de arriba, no el pie de página
        if (r.height >= 260) break;
        if (r.height > 0) best = el;
        el = el.parentElement;
      }
      hide(best);
    }
    var all = document.querySelectorAll('body *');
    for (var j = 0; j < all.length; j++) {
      var e = all[j];
      if (e.__sbh || e.className === 'sb-ov') continue;
      var cs = getComputedStyle(e);
      if (cs.position !== 'fixed' && cs.position !== 'sticky') continue;
      var b = e.getBoundingClientRect();
      var tx = (e.innerText || '').trim();
      var chatFrame = e.tagName === 'IFRAME' && /chat|widget|tawk|tidio|crisp|jivo|messenger/i.test((e.src || '') + (e.id || '') + (e.title || ''));
      if (chatFrame || (/^(ayuda|help|chat|soporte)/i.test(tx) && b.width < 420 && b.height < 220)) hide(e);
      else if (b.top < 5 && /PORTADA/.test(tx)) hide(e);   // menú fijo arriba
    }
  }

  [0, 800, 2000, 4000, 7000, 12000, 20000].forEach(function (ms) { setTimeout(clean, ms); });

  scan();
  setInterval(scan, 1500);
})();
