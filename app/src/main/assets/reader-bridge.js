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
  let nativeLoopOne = false, nativeLoopAll = false;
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
  // Extract only the source language. Chinese lessons often put pinyin
  // *inside* each written word, so textContent alone is incorrect.
  function sourceText(node) {
    if (!node) return '';
    const clone=node.cloneNode(true);
    clone.querySelectorAll('.py, .pinyin, .wpinyin, .pysyl, .phonetic, .ipa, .vi, .vi-line, .vi-head, .vietnamese, .meaning, .translation, rt, ruby rt, button, .native-start-here, .snum, .meta').forEach(el => el.remove());
    return clean(clone.textContent);
  }
  function getEnglishText(card) {
    // The rich lesson heading contains a separate .han span per character;
    // read the whole title rather than the first character only.
    if (card.matches('#mainLessonTitle,.playable-title,.chapter-title-speaking')) return sourceText(card);
    const selector='.en, .english, .english-text, .en-text, .source-text, .zhrow, .zh-line, .zh-head, .zh, .chinese, .hanzi, .han, [lang="en"], [lang="zh"], [data-lang="en"], [data-lang="zh"]';
    const source=card.matches(selector) ? card : card.querySelector(selector);
    if (source) return sourceText(source);
    if (card.matches('p,li,#mainLessonTitle,.playable-title')) return sourceText(card);
    return '';
  }
  function detectRows() {
    if (document.querySelector('.chapter-title-speaking#i0') &&
        document.querySelector('.reading .sentence')) {
      const all=[document.querySelector('.chapter-title-speaking#i0'),
                   ...document.querySelectorAll('.reading .sentence')];
      const rows=all.filter(isVisible).filter(el=>!!getEnglishText(el));
      if(rows.length)return rows;
    }
    // The environment lesson renders headings and sentence cards dynamically;
    // collect in *document order*, not grouped by selector type.
    if (document.querySelector('.sentence-card') &&
        document.querySelector('.section-title,.subsection-title')) {
      const all=Array.from(document.querySelectorAll(
        '#mainLessonTitle,.section-title,.subsection-title,.sentence-card'));
      const rows=all.filter(isVisible).filter(el=>!!getEnglishText(el));
      if (rows.length) return rows;
    }
    const patterns = [
      '.sentence', '.entry', '.sentence-group', '.sentence-card',
      '.card', '.sentence-row', '.bilingual-sentence', '.pair',
      '.line-item', '.line', '.segment', '.paragraph-item'
    ];
    for (const pattern of patterns) {
      const nodes=Array.from(document.querySelectorAll(pattern)).filter(isVisible);
      const meaningful=nodes.filter(node=>!!getEnglishText(node));
      if (meaningful.length) return meaningful;
    }
    const direct=Array.from(document.querySelectorAll(
      '.en, .english, .english-text, .en-text, .source-text, .zh, .chinese, .zh-line, p[lang="en"], p[lang="zh"]'
    )).filter(isVisible).filter(el=>!!sourceText(el));
    if (direct.length) return direct;
    return Array.from(document.querySelectorAll('article p, main p'))
      .filter(isVisible).filter(p=>sourceText(p).length>10);
  }
  function textFromRow(card) { return getEnglishText(card) || sourceText(card); }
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
  function cueMs(value) {
    const n = Number(value);
    return Number.isFinite(n) && n >= 0 ? Math.round(n * 1000) : -1;
  }
  function originalChapter() {
    let i=0;
    try { if (typeof chapter !== 'undefined') i=Number(chapter); } catch (_) {}
    const count=android.originalAudioCount ? Number(android.originalAudioCount()) : 0;
    return Number.isInteger(i) && i>=0 && i<count ? i : 0;
  }
  function buildOriginalCues(rows) {
    const cues=rows.map(row=>({
      start: row.dataset?.start!=null ? cueMs(row.dataset.start):-1,
      end: row.dataset?.end!=null ? cueMs(row.dataset.end):-1
    }));
    if(cues.some(v=>v.start>=0))return cues;
    let source=null;
    try {
      if(typeof BOOK!=='undefined'&&Array.isArray(BOOK)&&BOOK[originalChapter()]?.items)
        source=BOOK[originalChapter()].items;
    }catch(_){}
    try {if(!source&&typeof ITEMS!=='undefined'&&Array.isArray(ITEMS))source=ITEMS;}catch(_){}
    try {if(!source&&typeof data!=='undefined'&&Array.isArray(data))source=data;}catch(_){}
    try {if(!source&&typeof timeline!=='undefined'&&Array.isArray(timeline))source=timeline;}catch(_){}
    try {if(!source&&typeof items!=='undefined'&&Array.isArray(items))source=items;}catch(_){}
    if(source){
      rows.forEach((row,i)=>{
        const domIndex=/^i(\d+)$/.exec(row.id||'');
        const index=domIndex&&source[Number(domIndex[1])]?Number(domIndex[1]):
          row.dataset?.i!=null&&source[Number(row.dataset.i)]?Number(row.dataset.i):i;
        const e=source[index];
        if(Array.isArray(e))cues[i]={start:cueMs(e[0]),end:cueMs(e[1])};
        else if(e&&typeof e==='object')cues[i]={
          start:cueMs(e.start??e.speechStart),
          end:cueMs(e.end??e.speechEnd)
        };
      });
    }
    return cues;
  }
  function useOriginal() {
    try { return !!(android.hasEmbeddedAudio && android.hasEmbeddedAudio() &&
                 android.playOriginal && android.originalAudioCount() > 0); }
    catch (_) { return false; }
  }
  function startAt(index, single) {
    const rows = detectRows();
    const texts = rows.map(textFromRow).filter(Boolean);
    if (!texts.length) {
      if (useOriginal()) {
        // Source file is confirmed to have a recording, even if its sentence
        // DOM is nonstandard. Play the full original track rather than fail.
        nativeQueue = true;
        android.playOriginal(originalChapter(), '[]', 0, false, title(), false, false);
        return;
      }
      alert('Không tìm thấy câu để đọc và không có bản ghi âm gốc.');
      return;
    }
    // Avoid using JSON payloads large enough to exceed Android Binder limits.
    const json = JSON.stringify(texts);
    if (json.length > 600000) { alert('Bài quá dài để phát một lượt. Hãy chia thành bài nhỏ hơn.'); return; }
    const offset = Math.max(0, Math.min(texts.length - 1, Math.floor(index) || 0));
    lastRows = rows;
    selected = offset;
    clearBrowserVoiceIfNeeded();
    const repeatMode=document.querySelector('#repeatSelect,#repeat')?.value;
    const loopOne=nativeLoopOne||repeatMode==='one'||!!document.querySelector('#loopLine.active, [data-loop-one="true"]');
    const loopBook=nativeLoopAll||repeatMode==='all'||!!document.querySelector('#loopAll.active, [data-loop-all="true"]');
    if (useOriginal()) {
      const cues = buildOriginalCues(rows);
      // The original audio stays in the Android media service, not a hidden
      // HTML audio element that can be suspended when the phone locks.
      android.playOriginal(originalChapter(), JSON.stringify(cues), offset, !!single,
                          title(), loopOne, loopBook);
    } else android.queue(json, offset, !!single, title(), loopOne, loopBook);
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
        const scroller = found.closest('.sentence,.entry,.sentence-group,.sentence-card,.card,.section-title,.subsection-title,.pair,.line,.line-item') || found;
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
      if (event.mode === 'original') {
        if (type === 'position' || type === 'snapshot' || type === 'media_progress') {
          nativeQueue = true;
          const shown = document.querySelector('.native-reading');
          const rows = detectRows();
          if (type !== 'media_progress' || shown !== rows[event.index]) highlight(event.index, true);
          const progress = document.getElementById('progress');
          if (progress && event.durationMs > 0)
            progress.textContent = '🎧 Tiếng gốc ' +
              Math.floor((event.ms||0)/1000) + 's / ' +
              Math.floor(event.durationMs/1000) + 's · Nghe nền Android';
        }
        if(type==='media_progress') {
          try {
            if(typeof ITEMS!=='undefined'&&Array.isArray(ITEMS)) {
              const it=ITEMS[event.index],times=it?.charTimes;
              if(Array.isArray(times)&&times.length) {
                const t=(Number(event.ms)||0)/1000;
                let ci=-1;
                times.forEach((v,i)=>{if(Number(v)<=t)ci=i;});
                const row=detectRows()[event.index];
                if(row) {
                  const target=row.querySelector('.cu[data-ci="'+ci+'"]');
                  row.querySelectorAll('.cu.lit').forEach(n=>{if(n!==target)n.classList.remove('lit');});
                  if(target)target.classList.add('lit');
                }
              }
            }
          }catch(_){}
        }
        if (type === 'end' || type === 'stop') nativeQueue = false;
        if (type === 'error') {
          // If Android cannot decode the embedded recording, use the
          // established native TTS queue rather than playing nothing.
          const rows = detectRows();
          const content = rows.map(textFromRow).filter(Boolean);
          if (content.length && JSON.stringify(content).length < 600000)
            android.queue(JSON.stringify(content),Math.min(selected,content.length-1),
                          false,title(),false,false);
        }
        return;
      }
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
    const target=event.target;
    if(!(target instanceof Element))return;
    const btn=target.closest('button');
    const inline=btn?(btn.getAttribute('onclick')||''):'';
    const id=btn?.id||'';
    const action=btn&&(
      ['playAll','playNext','playFrom','playOne','play','playBtn',
       'pause','stop','stopBtn','prev','next','back','forward',
       'repeatBtn','repOne','repAll','repeatOne','repeatAll'].includes(id)
      ||btn.classList.contains('playone')
      ||btn.classList.contains('speak-sentence')
      ||btn.classList.contains('continue-btn')
      ||btn.classList.contains('native-start-here')
      ||/^(?:togglePlay|stopPlay|nextSentence|prevSentence)\s*\(/.test(inline)
    );
    if(action){
      event.preventDefault();event.stopImmediatePropagation();
      const rows=detectRows();if(!rows.length)return;
      const nearest=btn.closest('.sentence,.entry,.sentence-group,.sentence-card,.card,.line,.pair,.line-item,.section-title,.subsection-title');
      const position=nearest?rows.indexOf(nearest):-1;
      if(btn.classList.contains('continue-btn')||btn.classList.contains('native-start-here'))
        startAt(Math.max(0,position),false);
      else if(btn.classList.contains('playone')||btn.classList.contains('speak-sentence'))
        startAt(Math.max(0,position),true);
      else if(id==='playAll')startAt(0,false);
      else if(id==='playOne')startAt(locateSelected(rows),true);
      else if(['playNext','playFrom','play','playBtn'].includes(id)||/^togglePlay\s*\(/.test(inline)){
        if(paused&&nativeQueue)android.resume();
        else startAt(locateSelected(rows),false);
      }else if(id==='pause'){
        if(paused)android.resume();else android.pause();
      }else if(['stop','stopBtn'].includes(id)||/^stopPlay\s*\(/.test(inline)){
        utterance=null;nativeQueue=false;android.stop();
      }else if(id==='back'||id==='forward'){
        if(useOriginal()&&android.jumpOriginalMs)
          android.jumpOriginalMs(id==='back'?-5000:5000);
        else startAt(Math.max(0,Math.min(rows.length-1,locateSelected(rows)+(id==='back'?-1:1))),false);
      }else if(id==='prev'||id==='next'||/^(?:nextSentence|prevSentence)\s*\(/.test(inline)){
        const move=(id==='next'||/^nextSentence\s*\(/.test(inline))?1:-1;
        startAt(Math.max(0,Math.min(rows.length-1,locateSelected(rows)+move)),false);
      }else if(['repeatBtn','repOne','repAll','repeatOne','repeatAll'].includes(id)){
        const one=['repOne','repeatOne'].includes(id);
        if(one){nativeLoopOne=!nativeLoopOne;if(nativeLoopOne)nativeLoopAll=false;}
        else{nativeLoopAll=!nativeLoopAll;if(nativeLoopAll)nativeLoopOne=false;}
        btn.classList.toggle('active',one?nativeLoopOne:nativeLoopAll);
        btn.textContent=(one?'🔁 Lặp câu: ':'🔂 Lặp bài: ')+((one?nativeLoopOne:nativeLoopAll)?'Bật':'Tắt');
        if(android.repeats)android.repeats(nativeLoopOne,nativeLoopAll);
      }
      return;
    }
    const card=target.closest('.sentence,.entry,.sentence-group,.sentence-card,.card,.line,.line-item,.pair,.section-title,.subsection-title,#mainLessonTitle,.chapter-title-speaking');
    if(!card||target.closest('.word,.wgroup,.cu,.pysyl,.dict,.dictionary,#dictionary,#popup,#dict'))return;
    chooseSentence(card);
    if(card.matches('.entry,.sentence-group,.card,.sentence-card,.section-title,.subsection-title,#mainLessonTitle,.chapter-title-speaking')){
      event.preventDefault();event.stopImmediatePropagation();
      const index=detectRows().indexOf(card);
      if(index>=0)startAt(index,true);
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
    if(event.target && event.target.id==='seek'){
      if(useOriginal()&&android.seekOriginalMs)
        android.seekOriginalMs(Math.round(Number(event.target.value)*1000));
      else{
        const rows=detectRows();
        selected=Math.max(0,Math.min(rows.length-1,Math.round(Number(event.target.value)/Number(event.target.max||100)*(rows.length-1))));
        const picked=rows[selected];if(picked)chooseSentence(picked);
      }
      event.stopImmediatePropagation();
    }
  }, true);
  document.addEventListener('change', function(event) {
    if (event.target && event.target.id === 'speed' && android.setSpeed) {
      android.setSpeed(Number(event.target.value));
      event.stopImmediatePropagation();
    }
  }, true);
  document.addEventListener('change', function(event) {
    if ((event.target?.id==='repeatSelect'||event.target?.id==='repeat') && android.repeats) {
      const mode=event.target.value;
      nativeLoopOne=mode==='one';nativeLoopAll=mode==='all';
      android.repeats(nativeLoopOne,nativeLoopAll);
      event.stopImmediatePropagation();
    }
    if (event.target?.id==='rateSelect' && android.setSpeed) {
      android.setSpeed(Number(event.target.value));
      event.stopImmediatePropagation();
    }
  },true);
  function installButtons() {
    if (!document.body) return;
    if (!document.getElementById('native-background-style')) {
      const style=document.createElement('style');style.id='native-background-style';
      style.textContent='.native-reading{outline:3px solid #5193db!important;outline-offset:-2px;}' +
        '.native-chosen{border-left:5px solid #248b7f!important;}' +
        '.native-start-here{margin:6px 0 4px 5px;font-size:12px!important;padding:5px 8px!important;}' +
        '#voices,label[for="voices"]{display:none!important}';
      document.head.appendChild(style);
    }
    const rows=detectRows();
    if (rows.length && rows[0]!==currentFirstRow) {
      selected=0;currentFirstRow=rows[0];lastRows=rows;
    }
    const oldEngine=document.querySelector('#engine');
    if(oldEngine && oldEngine.querySelector('option[value="system"]')) {
      oldEngine.value = useOriginal() ? 'media' : 'system';
      const media=oldEngine.querySelector('option[value="media"]');
      if(media){media.disabled=!useOriginal();media.hidden=!useOriginal();}
    }
    rows.forEach(card=>{
      if(card.querySelector('.continue-btn,.native-start-here'))return;
      if(!card.matches('.sentence,.entry,.sentence-group,.sentence-card,.card,.line,.line-item,.pair,.section-title,.subsection-title'))return;
      const btn=document.createElement('button');btn.type='button';
      btn.className='native-start-here';btn.textContent='▶ Nghe nền từ đây';
      card.appendChild(btn);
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
