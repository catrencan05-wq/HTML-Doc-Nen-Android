/* HTML TTS Nền — injected before the original lesson scripts.
 * Works best for ChatGPT Essays files with .sentence and .en elements.
 * The native Android service owns the full reading queue: never rely on
 * speechSynthesis.onend in a hidden/suspended WebView to advance a sentence.
 */
(function () {
  'use strict';
  if (!window.AndroidReader || window.__NativeReader) return;
  const android = window.AndroidReader;
  const browserSynth = window.speechSynthesis;
  let utterance = null;
  let paused = false;
  let nativePlaying = false;
  let nativeQueue = false;
  let selected = 0;
  let lastRows = [];
  let addButtonsPending = false;
  let currentFirstRow = null;
  let singleStarted = false;
  const tag = 'NATIVE_TTS_BACKGROUND';
  // Supports .entry (legacy history essays), .sentence (modern essays), and generic bilingual cards.

  function clean(s) { return String(s || '').replace(/\s+/g, ' ').trim(); }
  function isVisible(el) {
    if (!el || !el.isConnected) return false;
    let node = el;
    while (node && node !== document.documentElement) {
      if (node.nodeType === 1) {
        const style = window.getComputedStyle(node);
        if (style.display === 'none' || style.visibility === 'hidden') return false;
      }
      node = node.parentElement;
    }
    return true;
  }
  function getEnglishText(card) {
    const node = card.querySelector('.en, .english, .english-text, .en-text, .source-text, .chinese, .zh, [lang="en"], [lang="zh"], [data-lang="en"], [data-lang="zh"]');
    return clean(node ? node.textContent : (card.matches('p,li') ? card.textContent : ''));
  }
  function detectRows() {
    const patterns = [
      '.sentence', '.entry', '.sentence-card', '.sentence-row', '.bilingual-sentence',
      '.pair', '.line-item', '.line', '.segment', '.paragraph-item'
    ];
    for (const p of patterns) {
      const nodes = Array.from(document.querySelectorAll(p)).filter(isVisible);
      const meaningful = nodes.filter(node => !!getEnglishText(node));
      if (meaningful.length > 0) return meaningful;
    }
    const direct = Array.from(document.querySelectorAll(
      '.en, .english, .english-text, .en-text, .source-text, .zh, .chinese, p[lang="en"], p[lang="zh"]'
    )).filter(isVisible);
    if (direct.length > 0) return direct.filter(el => clean(el.textContent));
    return Array.from(document.querySelectorAll('article p, main p'))
      .filter(isVisible).filter(p => clean(p.textContent).length > 10);
  }
  function textFromRow(card) {
    return getEnglishText(card) || clean(card.textContent);
  }
  function locateSelected(rows) {
    if (rows.length && currentFirstRow && rows[0] !== currentFirstRow) selected = 0;
    const marked = rows.findIndex(r => r.classList.contains('chosen') || r.classList.contains('native-chosen'));
    if (marked >= 0) return marked;
    if (window.selectedLine !== undefined && Number.isInteger(window.selectedLine))
      return Math.max(0, Math.min(rows.length - 1, window.selectedLine));
    return Math.max(0, Math.min(rows.length - 1, selected));
  }
  function title() {
    return clean(document.querySelector('#heading, .chapter h2, article h1, h1')?.textContent || document.title).slice(0, 110);
  }
  function clearBrowserVoiceIfNeeded() {
    utterance = null;
    nativeQueue = true;
    paused = false;
  }
  function startAt(index, single) {
    const rows = detectRows();
    const texts = rows.map(textFromRow).filter(Boolean);
    if (!texts.length) { alert('Không tìm được câu tiếng Anh trong trang đang mở. Hãy chọn bài trước.'); return; }
    // Avoid using JSON payloads large enough to exceed Android Binder limits.
    const json = JSON.stringify(texts);
    if (json.length > 600000) { alert('Bài quá dài để phát một lượt. Hãy chia thành bài nhỏ hơn.'); return; }
    const offset = Math.max(0, Math.min(texts.length - 1, Math.floor(index) || 0));
    lastRows = rows;
    selected = offset;
    clearBrowserVoiceIfNeeded();
    const loopOne = !!document.querySelector('#loopLine.active, [data-loop-one="true"]');
    const loopBook = !!document.querySelector('#loopAll.active, [data-loop-all="true"]');
    android.queue(json, offset, !!single, title(), loopOne, loopBook);
    highlight(offset, true);
    if (typeof window.hidePanel === 'function') try { window.hidePanel(); } catch (_) {}
  }
  function highlight(index, scroll) {
    lastRows = detectRows();
    const found = lastRows[index];
    document.querySelectorAll('.native-reading').forEach(el => el.classList.remove('native-reading'));
    if (found) {
      found.classList.add('native-reading');
      if (scroll && document.visibilityState === 'visible') {
        const scroller = found.closest('.sentence, .entry, .sentence-card, .pair, .line, .line-item') || found;
        scroller.scrollIntoView({block: 'center', behavior: 'smooth'});
      }
    }
    const progress = document.getElementById('progress');
    if (progress) progress.textContent = 'Android đang đọc câu ' + (index + 1) + '/' + lastRows.length + ' · Tắt màn hình vẫn tự chuyển câu';
  }
  const app = window.__NativeReader = {
    readFromSelection: () => { const rows = detectRows(); if (rows.length) startAt(locateSelected(rows), false); else alert('Không tìm được câu để đọc.'); },
    startAt: (i, single) => startAt(i, !!single),
    onNative: function (event) {
      if (!event) return;
      nativePlaying = !!event.playing;
      paused = !!event.paused;
      const type = event.type;
      if (event.single) {
        if (type === 'position' && utterance && !singleStarted && typeof utterance.onstart === 'function') {
          singleStarted = true;
          try { utterance.onstart(new Event('start')); } catch (_) { }
        }
        if (type === 'end') {
          const u = utterance; utterance = null;
          if (u && typeof u.onend === 'function') try { u.onend(new Event('end')); } catch (_) { }
        }
        if (type === 'error' && utterance && typeof utterance.onerror === 'function') {
          try { utterance.onerror({error: event.message || 'native-tts-error'}); } catch (_) { }
          utterance = null;
        }
      } else if (type === 'position' || type === 'snapshot') {
        if (event.total > 0) { nativeQueue = true; highlight(event.index, true); }
      }
      if (type === 'end' || type === 'stop') nativeQueue = false;
    }
  };

  // Preserve browser SpeechSynthesisUtterance and the device voice list,
  // but reroute its speak() calls through the same Android TTS service.
  // The dedicated Android reading queue below is what ensures the next
  // sentence is scheduled even after WebView JS has been backgrounded.
  const synthShim = {
    onvoiceschanged: null,
    getVoices: () => browserSynth ? browserSynth.getVoices() : [],
    get speaking() { return nativePlaying && !paused; },
    get pending() { return false; },
    get paused() { return paused; },
    speak: function (u) {
      utterance = u;
      singleStarted = false;
      nativeQueue = false;
      paused = false;
      if (u && typeof u.text === 'string') android.say(u.text);
    },
    cancel: function () { utterance = null; nativePlaying = false; android.stop(); },
    pause: function () { android.pause(); paused = true; },
    resume: function () { android.resume(); paused = false; }
  };
  try {
    Object.defineProperty(window, 'speechSynthesis', { configurable: true, value: synthShim });
    if (browserSynth) {
      browserSynth.addEventListener('voiceschanged', () => {
        if (typeof synthShim.onvoiceschanged === 'function') synthShim.onvoiceschanged();
      });
    }
  } catch (_) {
    // Native foreground controls still work even if a future WebView disallows this override.
  }

  function chooseSentence(card) {
    const rows = detectRows();
    const i = rows.indexOf(card);
    if (i < 0) return;
    selected = i;
    document.querySelectorAll('.native-chosen').forEach(el => el.classList.remove('native-chosen'));
    card.classList.add('native-chosen');
  }
  function intercept(event) {
    const target = event.target;
    if (!(target instanceof Element)) return;
    const btn = target.closest('button');
    if (btn && (['playAll', 'playNext', 'play', 'stop', 'pause', 'next', 'prev'].includes(btn.id) || btn.classList.contains('continue-btn'))) {
      event.preventDefault(); event.stopImmediatePropagation();
      if (btn.id === 'playAll') startAt(0, false);
      else if (btn.id === 'playNext' || btn.id === 'play') {
        const rows=detectRows();
        if (btn.id === 'play' && paused && nativeQueue) android.resume();
        else startAt(locateSelected(rows), false);
      }
      else if (btn.id === 'stop') { utterance = null; android.stop(); }
      else if (btn.id === 'pause') { if (paused) android.resume(); else android.pause(); }
      else if (btn.id === 'next' || btn.id === 'prev') {
        const rows=detectRows();
        startAt(Math.max(0,Math.min(rows.length-1,locateSelected(rows)+(btn.id==='next'?1:-1))), false);
      }
      else if (btn.classList.contains('continue-btn')) {
        const card=btn.closest('.sentence, .entry, .sentence-card, .line, .pair, .line-item');
        const rows=detectRows(); startAt(Math.max(0, rows.indexOf(card)), false);
      }
      return;
    }
    if (btn && btn.classList.contains('native-start-here')) {
      event.preventDefault(); event.stopImmediatePropagation();
      const card=btn.closest('.sentence, .entry, .sentence-card, .line, .pair, .line-item');
      const rows=detectRows();
      startAt(Math.max(0, rows.indexOf(card)), false);
      return;
    }
    const card = target.closest('.sentence, .entry, .sentence-card, .line, .line-item, .pair');
    if (card && !target.closest('.word')) {
      chooseSentence(card);
      // Legacy history pages attach their own click-to-play handler to .entry.
      // Intercept it to avoid replacing the native background queue with browser speech.
      if (card.classList.contains('entry')) {
        event.preventDefault(); event.stopImmediatePropagation();
        startAt(Math.max(0, detectRows().indexOf(card)), true);
      }
    }
  }
  document.addEventListener('click', intercept, true);
  document.addEventListener('click', function (event) {
    const el = event.target;
    if (!(el instanceof Element)) return;
    const b = el.closest('button');
    if (b && (b.id === 'loopLine' || b.id === 'loopAll' || b.id === 'repeat') && android.repeats) {
      // Original HTML handler toggles button.active on the target before bubble.
      if (b.id === 'repeat') {
        const label=b.textContent||'';
        android.repeats(label.includes('Lặp câu'), label.includes('Lặp bài'));
      } else android.repeats(!!document.querySelector('#loopLine.active'), !!document.querySelector('#loopAll.active'));
    }
  }, false);
  document.addEventListener('input', function(event) {
    if (event.target && event.target.id === 'rate' && android.setSpeed)
      android.setSpeed(Number(event.target.value));
    if (event.target && event.target.id === 'seek') {
      const rows=detectRows();
      selected=Math.max(0,Math.min(rows.length-1,Math.round(Number(event.target.value)/100*(rows.length-1))));
      const picked=rows[selected]; if(picked) chooseSentence(picked);
      event.stopImmediatePropagation();
    }
  }, true);
  document.addEventListener('change', function(event) {
    if (event.target && event.target.id === 'speed' && android.setSpeed) {
      android.setSpeed(Number(event.target.value));
      event.stopImmediatePropagation();
    }
  }, true);
  function installButtons() {
    if (!document.body) return;
    if (!document.getElementById('native-background-style')) {
      const style=document.createElement('style'); style.id='native-background-style';
      style.textContent='.native-reading{outline:3px solid #5193db!important;outline-offset:-2px;}' +
        '.native-chosen{border-left:5px solid #248b7f!important;}' +
        '.native-start-here{margin:6px 0 4px 5px;font-size:12px!important;padding:5px 8px!important;}' +
        '#voices, label[for="voices"] {display:none!important}';
      document.head.appendChild(style);
    }
    // For other HTML lessons, add a "start in background from here" control
    // even if they originally had no dedicated continue button.
    const rows=detectRows();
    if (rows.length && rows[0] !== currentFirstRow) {
      selected = 0; currentFirstRow = rows[0]; lastRows = rows;
    }
    const oldEngine=document.querySelector('#engine');
    if (oldEngine && oldEngine.querySelector('option[value="system"]')) {
      oldEngine.value='system';
      const legacyAudio=oldEngine.querySelector('option[value="media"]');
      if (legacyAudio) {legacyAudio.disabled=true; legacyAudio.hidden=true;}
    }
    rows.forEach((card) => {
      if (card.querySelector('.continue-btn, .native-start-here')) return;
      if (!card.matches('.sentence, .entry, .sentence-card, .line, .line-item, .pair')) return;
      const button=document.createElement('button'); button.type='button';
      button.className='native-start-here'; button.textContent='▶ Nghe nền từ đây';
      card.appendChild(button);
    });
  }
  function soonInstall() {
    if (addButtonsPending) return;
    addButtonsPending = true;
    requestAnimationFrame(() => { addButtonsPending=false; installButtons(); });
  }
  document.addEventListener('DOMContentLoaded', () => {
    installButtons();
    new MutationObserver(soonInstall).observe(document.body, {childList: true, subtree: true});
  });
})();
