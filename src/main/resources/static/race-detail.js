(() => {
  'use strict';
  const dialog = document.getElementById('race-modal');
  const modalBody = document.getElementById('race-modal-body');
  let request, returnFocus, popup, activeTrigger, hideTimer;

  function removeHistory() {
    clearTimeout(hideTimer);
    if (activeTrigger) {
      activeTrigger.setAttribute('aria-expanded', 'false');
      activeTrigger.removeAttribute('aria-controls');
    }
    popup?.remove();
    popup = null;
    activeTrigger = null;
  }
  function scheduleHide() { clearTimeout(hideTimer); hideTimer = setTimeout(removeHistory, 220); }
  function showHistory(trigger) {
    if (activeTrigger === trigger) { clearTimeout(hideTimer); return; }
    removeHistory();
    const template = trigger.parentElement.querySelector('.race-history-template');
    if (!template) return;
    const host = trigger.closest('dialog') || document.body;
    popup = document.createElement('div');
    popup.className = 'race-history-popover' + (trigger.classList.contains('race-score-trigger') ? ' race-score-popover' : '');
    popup.setAttribute('role', 'region');
    popup.setAttribute('aria-label', trigger.dataset.popoverLabel || '過去走履歴');
    popup.id = 'race-detail-popover';
    popup.tabIndex = 0;
    popup.append(template.content.cloneNode(true));
    host.append(popup);
    activeTrigger = trigger;
    trigger.setAttribute('aria-expanded','true');
    trigger.setAttribute('aria-controls',popup.id);
    const rect = trigger.getBoundingClientRect();
    const bounds = host === document.body ? {left:0,top:0,right:window.innerWidth,bottom:window.innerHeight} : host.getBoundingClientRect();
    const minLeft = Math.max(8, bounds.left + 8);
    const maxRight = Math.min(window.innerWidth - 8, bounds.right - 8);
    const barBottom = host === document.body ? 0 : (host.querySelector(".race-modal-bar")?.getBoundingClientRect().bottom || 0);
    const minTop = Math.max(8, bounds.top + 8, barBottom + 4);
    const maxBottom = Math.min(window.innerHeight - 8, bounds.bottom - 8);
    popup.style.maxWidth = Math.max(1, maxRight - minLeft) + 'px';
    popup.style.maxHeight = Math.max(1, Math.min(400, maxBottom - minTop, window.innerHeight * .7)) + 'px';
    const width = popup.offsetWidth;
    const height = popup.offsetHeight;
    const left = Math.max(minLeft, Math.min(rect.left, maxRight - width));
    const below = rect.bottom + 6;
    const top = below + height <= maxBottom ? below : Math.max(minTop,Math.min(rect.top - height - 6,maxBottom-height));
    popup.style.left = left + 'px';
    popup.style.top = top + 'px';
    popup.addEventListener('pointerenter', () => clearTimeout(hideTimer));
    popup.addEventListener('pointerleave', scheduleHide);
    popup.addEventListener('focusin', () => clearTimeout(hideTimer));
    popup.addEventListener('focusout', e => {
      if (!popup?.contains(e.relatedTarget) && e.relatedTarget !== activeTrigger) scheduleHide();
    });
  }
  function initializeHistory(root) {
    root.querySelectorAll('.race-history-trigger').forEach(trigger => {
      if (trigger.dataset.historyReady) return;
      trigger.dataset.historyReady = 'true';
      trigger.setAttribute('aria-expanded','false');
      trigger.addEventListener('pointerenter', e => { if (e.pointerType !== 'touch') showHistory(trigger); });
      trigger.addEventListener('pointerleave', e => { if (e.pointerType !== 'touch') scheduleHide(); });
      trigger.addEventListener('focus', () => { if (trigger.matches(':focus-visible') || window.matchMedia('(hover: hover)').matches) showHistory(trigger); });
      trigger.addEventListener('blur', e => {
        if (!popup?.contains(e.relatedTarget)) scheduleHide();
      });
      // Touch and keyboard activation also reveal the same details.
      trigger.addEventListener('click', () => {
        showHistory(trigger);
        if (popup) popup.focus({preventScroll:true});
      });
    });
  }

  function sortRows(button) {
    const key = button.dataset.sort;
    if (!['number','score','finish','speed','averageSpeed','prediction','odds'].includes(key)) return;
    const table = button.closest('[data-race-sort-table]');
    const header = button.closest('th');
    const direction = header.getAttribute('aria-sort') === 'ascending' ? 'descending' : 'ascending';
    const tbody = table.tBodies[0];
    const rows = [...tbody.rows];
    function value(row) {
      const raw = row.dataset[key];
      if (raw == null || raw.trim() === '') return null;
      const n = Number(raw);
      return Number.isFinite(n) ? n : null;
    }
    rows.sort((a,b) => {
      const x=value(a), y=value(b);
      if (x===null && y===null) return 0;
      if (x===null) return 1;
      if (y===null) return -1;
      return direction==='ascending' ? x-y : y-x;
    });
    table.querySelectorAll('th[aria-sort]').forEach(th => {
      th.setAttribute('aria-sort','none');
      th.querySelector('span').textContent='↕';
    });
    header.setAttribute('aria-sort',direction);
    button.querySelector('span').textContent=direction==='ascending'?'▲':'▼';
    removeHistory();
    tbody.append(...rows);
  }
  document.addEventListener('click', e => {
    const sort = e.target.closest('.sort-column');
    if (sort) sortRows(sort);
    else if (popup && !popup.contains(e.target) && !e.target.closest('.race-history-trigger')) removeHistory();
  });
  document.addEventListener('keydown', e => {
    if (e.key==='Escape' && popup) {
      e.preventDefault(); e.stopPropagation();
      const trigger=activeTrigger; removeHistory();
      if (trigger) { trigger.focus({preventScroll:true}); removeHistory(); }
    }
  }, true);
  window.addEventListener('resize',removeHistory);
  document.addEventListener('scroll', e => {
    if (popup && e.target!==popup && !popup.contains(e.target)) removeHistory();
  },true);
  initializeHistory(document);

  if (!dialog || typeof dialog.showModal !== 'function') return;
  const close = dialog.querySelector('.race-modal-close');
  close.addEventListener('click', () => dialog.close());
  dialog.addEventListener('click', e => { if (e.target===dialog) dialog.close(); });
  dialog.addEventListener('close', () => {
    request?.abort();
    request=null;
    removeHistory();
    modalBody.replaceChildren();
    document.body.classList.remove('race-modal-open');
    returnFocus?.focus({preventScroll:true});
  });
  document.addEventListener('click', async e => {
    const link=e.target.closest('.race-detail-link');
    if (!link || e.defaultPrevented || e.button!==0 || e.ctrlKey || e.metaKey || e.shiftKey || e.altKey) return;
    e.preventDefault();
    request?.abort();
    returnFocus=link;
    const controller=new AbortController();
    request=controller;
    modalBody.innerHTML='<p class="muted" role="status">レース詳細を読み込み中…</p>';
    if (!dialog.open) dialog.showModal();
    document.body.classList.add('race-modal-open');
    const url=new URL(link.href,location.href);
    url.searchParams.set('fragment','true');
    try {
      const response=await fetch(url,{signal:controller.signal,headers:{Accept:'text/html'}});
      if (!response.ok) throw new Error('HTTP '+response.status);
      const html=await response.text();
      if (request!==controller || !dialog.open) return;
      modalBody.innerHTML=html;
      initializeHistory(modalBody);
      modalBody.scrollTop=0;
    } catch(error) {
      if (controller.signal.aborted || request!==controller) return;
      modalBody.replaceChildren();
      const message=document.createElement('p');
      message.textContent='詳細の取得に失敗しました。再度お試しください。';
      const fallback=document.createElement('a');
      fallback.href=link.href; fallback.textContent='詳細ページを開く';
      modalBody.append(message,fallback);
    }
  });
})();
